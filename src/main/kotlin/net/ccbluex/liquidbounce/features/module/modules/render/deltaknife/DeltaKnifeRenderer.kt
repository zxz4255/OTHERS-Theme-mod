/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LiquidBounce is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LiquidBounce. If not, see <https://www.gnu.org/licenses/>.
 */
@file:Suppress("MagicNumber", "LongParameterList", "LongMethod", "TooManyFunctions")

package net.ccbluex.liquidbounce.features.module.modules.render.deltaknife

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.utils.client.clientIdentifier
import net.ccbluex.liquidbounce.utils.client.gpuDevice
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.asView
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.Projection
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.HumanoidArm
import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.Optional
import java.util.OptionalDouble
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Hardware-skinned 5-sampler PBR + Cyber-Screen renderer & articulated Minecraft player arm
 * retargeter for Delta Force `w01` ("重塑") melee weapon (`ModuleDeltaKnife`).
 */
object DeltaKnifeRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} DeltaKnife"
    private const val ASSET_ROOT = "deltaknife/w01"
    private const val INV_16 = 1.0f / 16.0f
    private const val SKIN_TEX_SIZE = 64.0f
    private const val SLEEVE_INFLATE_PX = 0.25f
    private const val WHITE_ARGB = -1
    private const val FULL_BRIGHT = 0xF000F0

    // `effects.json` exact cyber-cyan energy color `[0.231094, 0.953953, 1.0]`
    private const val ENERGY_R = 0.231094f
    private const val ENERGY_G = 0.953953f
    private const val ENERGY_B = 1.000000f

    private var cachedWeapon: LoadedDeltaWeapon? = null
    private var loadFailed = false

    private class GpuTexPair(val texture: GpuTexture, val view: GpuTextureView) {
        fun close() {
            view.close()
            texture.close()
        }
    }

    private var bladeGpu: GpuTexPair? = null
    private var screenGpu: GpuTexPair? = null
    private var mraGpu: GpuTexPair? = null
    private var normalGpu: GpuTexPair? = null
    private var maskGpu: GpuTexPair? = null
    private var patternGpu: GpuTexPair? = null

    private val tpBladeId: Identifier = clientIdentifier("deltaknife/w01/blade_tp")
    private val tpScreenId: Identifier = clientIdentifier("deltaknife/w01/screen_tp")
    private var tpTexturesRegistered = false
    private var customPassFailed = false
    private var pbrTexturesFailed = false

    private var bladeUboRing: MappableRingBuffer? = null
    private var screenUboRing: MappableRingBuffer? = null

    private val linearClampSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }
    private val linearRepeatSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR)
    }

    // Per-frame cached hand projection & view rotation from `GameRenderer.renderItemInHand` HEAD
    private val cachedViewRot = Matrix4f()
    private val cachedHudProj = Matrix4f()
    private val pendingModelView = Matrix4f()
    private var pendingFirstPerson = false
    private var pendingWorldLight = 1.0f
    private var pendingGlint = 0.0f
    private var pendingMetallic = true
    private var pendingEnergy = true
    private var pendingIridescence = 1.0f
    private var pendingEnergyPatternStr = 0.22f
    private var pendingScreenEmissiveStr = 2.0f
    private var pendingScanProgress = 0.0f

    private val startNanos = System.nanoTime()

    // Scratch math objects (render thread only)
    private val scratchWristPos = Vector3f()
    private val scratchForearmPos = Vector3f()
    private val scratchArmDir = Vector3f()
    private val scratchSide = Vector3f()
    private val scratchZ = Vector3f()
    private val scratchStart = Vector3f()
    private val scratchRotMat = Matrix4f()
    private val scratchQuat = Quaternionf()
    private val scratchRightArmUpper = Matrix4f()
    private val scratchRightArmLower = Matrix4f()
    private val scratchLeftArmUpper = Matrix4f()
    private val scratchLeftArmLower = Matrix4f()
    private val scratchRightNorm = Matrix3f()
    private val scratchLeftNorm = Matrix3f()
    private val armVertScratch = Vector3f()
    private val armNormScratch = Vector3f()

    fun getOrLoadWeapon(): LoadedDeltaWeapon? {
        cachedWeapon?.let { return it }
        if (loadFailed) return null

        return runCatching {
            val fpModel = DeltaRbmModel.loadResource("$ASSET_ROOT/first_person.bin")
            val worldModel = DeltaRbmModel.loadResource("$ASSET_ROOT/world.bin")
            val fpAnims = DeltaAnimationSet.BoneTrackSet.loadResource("$ASSET_ROOT/animations.bin")
            val tpAnims = DeltaAnimationSet.BoneTrackSet.loadResource("$ASSET_ROOT/third_person_animations.bin")
            val handTracks = DeltaAnimationSet.HandTrackSet.loadResource("$ASSET_ROOT/hands.bin")
            val camTracks = DeltaAnimationSet.CameraTrackSet.loadResource("$ASSET_ROOT/camera.bin")
            val playback = DeltaAnimationSet.PlaybackMetadata.loadResource("$ASSET_ROOT/playback.json")
            LoadedDeltaWeapon(fpModel, worldModel, fpAnims, tpAnims, handTracks, camTracks, playback).also {
                cachedWeapon = it
            }
        }.onFailure { t ->
            loadFailed = true
            logger.error("Failed to load bundled DeltaKnife w01 assets", t)
        }.getOrNull()
    }

    @JvmStatic
    fun beginFrame(cameraState: CameraRenderState, hudProjection: Projection) {
        pendingFirstPerson = false
        if (!ModuleDeltaKnife.running) return
        cachedViewRot.set(cameraState.viewRotationMatrix)
        hudProjection.getMatrix(cachedHudProj)
    }

    @JvmStatic
    fun closeResources() {
        pendingFirstPerson = false
        cachedWeapon?.firstPersonModel?.closeGpu()
        cachedWeapon?.worldModel?.closeGpu()
        bladeGpu?.close(); bladeGpu = null
        screenGpu?.close(); screenGpu = null
        mraGpu?.close(); mraGpu = null
        normalGpu?.close(); normalGpu = null
        maskGpu?.close(); maskGpu = null
        patternGpu?.close(); patternGpu = null
        bladeUboRing?.close(); bladeUboRing = null
        screenUboRing?.close(); screenUboRing = null
        tpTexturesRegistered = false
        customPassFailed = false
        pbrTexturesFailed = false
    }

    private fun ensureFallbackTextures(): Boolean {
        if (tpTexturesRegistered) return true
        return runCatching {
            if (!tpTexturesRegistered) {
                val bladeImg = LiquidBounce.resource("$ASSET_ROOT/textures/blade.png").use { NativeImage.read(it) }
                mc.textureManager.register(tpBladeId, DynamicTexture({ "$LABEL TP blade" }, bladeImg))
                val screenImg = LiquidBounce.resource("$ASSET_ROOT/textures/screen02.png").use { NativeImage.read(it) }
                mc.textureManager.register(tpScreenId, DynamicTexture({ "$LABEL TP screen02" }, screenImg))
                tpTexturesRegistered = true
            }
            true
        }.onFailure { t ->
            logger.error("Failed to register DeltaKnife w01 fallback textures", t)
        }.getOrDefault(false)
    }

    private fun ensureGpuTextures(): Boolean {
        if (pbrTexturesFailed) return false
        if (bladeGpu != null && screenGpu != null && mraGpu != null &&
            normalGpu != null && maskGpu != null && patternGpu != null
        ) {
            return true
        }
        return runCatching {
            if (bladeGpu == null) bladeGpu = loadGpuTexture("$ASSET_ROOT/textures/blade.png", "blade", if (tpTexturesRegistered) null else tpBladeId)
            if (screenGpu == null) screenGpu = loadGpuTexture("$ASSET_ROOT/textures/screen02.png", "screen02", if (tpTexturesRegistered) null else tpScreenId)
            if (mraGpu == null) mraGpu = loadGpuTexture("$ASSET_ROOT/textures/mra.png", "mra", null)
            if (normalGpu == null) normalGpu = loadGpuTexture("$ASSET_ROOT/textures/normal.png", "normal", null)
            if (maskGpu == null) maskGpu = loadGpuTexture("$ASSET_ROOT/textures/special_mask.png", "special_mask", null)
            if (patternGpu == null) patternGpu = loadGpuTexture("$ASSET_ROOT/textures/energy_pattern.png", "energy_pattern", null)
            tpTexturesRegistered = true
            true
        }.onFailure { t ->
            pbrTexturesFailed = true
            customPassFailed = true
            logger.error("Failed to upload DeltaKnife w01 PBR GPU textures; falling back to vanilla cutout/translucent", t)
        }.getOrDefault(false)
    }

    private fun ensureThirdPersonTextures(): Boolean = ensureFallbackTextures()

    private fun loadGpuTexture(resourcePath: String, shortName: String, registerId: Identifier?): GpuTexPair {
        val img = LiquidBounce.resource(resourcePath).use { NativeImage.read(it) }
        val tex = gpuDevice.createTexture(
            Supplier { "$LABEL $shortName" },
            GpuTexture.USAGE_TEXTURE_BINDING or GpuTexture.USAGE_COPY_DST,
            GpuFormat.RGBA8_UNORM,
            img.width,
            img.height,
            1,
            1,
        )
        // Direct driver upload avoids allocating 69 MB of transient staging memory in one frame.
        gpuDevice.createCommandEncoder().writeToTexture(tex, img)
        val view = tex.asView()
        if (registerId != null) {
            // DynamicTexture takes ownership of `img` and closes it when released
            val dyn = DynamicTexture({ "$LABEL TP $shortName" }, img)
            mc.textureManager.register(registerId, dyn)
        } else {
            img.close()
        }
        return GpuTexPair(tex, view)
    }

    /**
     * Submits the 2-segment articulated Minecraft player skin arms to [collector] and queues
     * the hardware-skinned 5-sampler PBR weapon draw for [renderFirstPersonPass].
     */
    fun recordFirstPersonAndSubmitArms(
        weapon: LoadedDeltaWeapon,
        handPose: DeltaAnimationSet.HandPose,
        stateMachine: DeltaKnifeStateMachine,
        skinTexture: Identifier,
        isSlimSkin: Boolean,
        showHands: Boolean,
        showLeftArm: Boolean,
        showRightSleeve: Boolean,
        showLeftSleeve: Boolean,
        playerInvisible: Boolean,
        leftHanded: Boolean,
        swayXDeg: Float,
        swayYDeg: Float,
        offsetX: Float,
        offsetY: Float,
        offsetZ: Float,
        weaponScale: Float,
        handScale: Float,
        metallic: Boolean,
        cyberEnergy: Boolean,
        iridescence: Float,
        glintStrength: Float,
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        lightCoords: Int,
    ) {
        poseStack.pushPose()
        try {
            // Apply subtle view sway + optional camera motion from `camera.bin`
            poseStack.rotateDegrees(Axis.XP, swayXDeg)
            poseStack.rotateDegrees(Axis.YP, swayYDeg)
            poseStack.mulPose(scratchRotMat.rotation(stateMachine.cameraDeltaRotation))

            if (offsetX != 0f || offsetY != 0f || offsetZ != 0f) {
                poseStack.translate(if (leftHanded) -offsetX else offsetX, offsetY, offsetZ)
            }

            // BlockDelta RBH2 -> OpenGL view-space basis (`S = diag(-1, 1, -1)` has det = +1; `leftHanded` mirrors X)
            val sx = if (leftHanded) 1.0f else -1.0f
            poseStack.scale(sx, 1.0f, -1.0f)

            // 1. Record exact weapon model-view matrix (`cachedViewRot * poseStack * handPose.knife * scale(weaponScale)`)
            pendingModelView.set(cachedViewRot)
                .mul(poseStack.last().pose())
                .mul(handPose.knife)
                .scale(weaponScale, weaponScale, weaponScale)

            val blockL = LightCoordsUtil.block(lightCoords) / 15.0f
            val skyL = LightCoordsUtil.sky(lightCoords) / 15.0f
            pendingWorldLight = max(blockL, skyL).coerceIn(0.15f, 1.0f)
            pendingGlint = glintStrength
            pendingMetallic = metallic
            pendingEnergy = cyberEnergy
            pendingIridescence = iridescence
            pendingEnergyPatternStr = stateMachine.energyPatternStrength
            pendingScreenEmissiveStr = stateMachine.screenEmissiveStrength
            pendingScanProgress = stateMachine.scanProgress
            pendingFirstPerson = true

            // 2. If the custom 5-sampler PBR pass failed or isn't compiled on this driver,
            // fall back cleanly to CPU-skinned vanilla RenderTypes so the w01 knife is ALWAYS visible!
            val compiledBladeReady = !customPassFailed &&
                RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.DeltaKnife.BladeOpaque) != null &&
                RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.DeltaKnife.ScreenTranslucent) != null
            if (!compiledBladeReady) {
                pendingFirstPerson = false
                submitFirstPersonFallback(
                    weapon = weapon,
                    handPose = handPose,
                    weaponScale = weaponScale,
                    leftHanded = leftHanded,
                    poseStack = poseStack,
                    collector = collector,
                    lightCoords = lightCoords,
                )
            }

            // 3. Submit articulated two-segment Minecraft player skin arms (`ForeArm` + `Wrist/Hand` + `Sleeve`)
            if (showHands && !playerInvisible) {
                buildArmSegments(handPose.rightWrist, handPose.rightForearm, true, handScale, scratchRightArmUpper, scratchRightArmLower)
                scratchRightArmUpper.get3x3(scratchRightNorm)

                val drawLeft = showLeftArm
                if (drawLeft) {
                    buildArmSegments(handPose.leftWrist, handPose.leftForearm, false, handScale, scratchLeftArmUpper, scratchLeftArmLower)
                    scratchLeftArmUpper.get3x3(scratchLeftNorm)
                }

                val reverseWinding = leftHanded
                collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(skinTexture)) { pose, buffer ->
                    val v = armVertScratch
                    val n = armNormScratch

                    // Right Arm (upper forearm + lower wrist/palm + outer sleeve)
                    emitSegmentedSkinArmHalf(
                        pose, buffer, scratchRightArmUpper, scratchRightNorm,
                        isRightArm = true, isSlim = isSlimSkin, lowerHalf = false,
                        drawSleeve = showRightSleeve, lightCoords = lightCoords,
                        reverseWinding = reverseWinding, v = v, n = n,
                    )
                    emitSegmentedSkinArmHalf(
                        pose, buffer, scratchRightArmLower, scratchRightNorm,
                        isRightArm = true, isSlim = isSlimSkin, lowerHalf = true,
                        drawSleeve = showRightSleeve, lightCoords = lightCoords,
                        reverseWinding = reverseWinding, v = v, n = n,
                    )

                    // Left Arm (supports dual-hand inspect / equip flourishes!)
                    if (drawLeft) {
                        emitSegmentedSkinArmHalf(
                            pose, buffer, scratchLeftArmUpper, scratchLeftNorm,
                            isRightArm = false, isSlim = isSlimSkin, lowerHalf = false,
                            drawSleeve = showLeftSleeve, lightCoords = lightCoords,
                            reverseWinding = reverseWinding, v = v, n = n,
                        )
                        emitSegmentedSkinArmHalf(
                            pose, buffer, scratchLeftArmLower, scratchLeftNorm,
                            isRightArm = false, isSlim = isSlimSkin, lowerHalf = true,
                            drawSleeve = showLeftSleeve, lightCoords = lightCoords,
                            reverseWinding = reverseWinding, v = v, n = n,
                        )
                    }
                }
            }
        } finally {
            poseStack.popPose()
        }
    }

    private fun submitFirstPersonFallback(
        weapon: LoadedDeltaWeapon,
        handPose: DeltaAnimationSet.HandPose,
        weaponScale: Float,
        leftHanded: Boolean,
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        lightCoords: Int,
    ) {
        if (!ensureFallbackTextures()) return
        val animTrs = weapon.firstPersonModel.lastEvaluatedTrs
        weapon.firstPersonModel.skinCpu(animTrs)
        val timeSec = ((System.nanoTime() - startNanos) * 1.0e-9).toFloat()

        poseStack.pushPose()
        try {
            poseStack.mulPose(handPose.knife)
            poseStack.scale(weaponScale, weaponScale, weaponScale)
            for (prim in weapon.firstPersonModel.primitives) {
                val isScreen = prim.material.equals("screen", ignoreCase = true)
                val renderType = if (isScreen) {
                    RenderTypes.entityTranslucent(tpScreenId)
                } else {
                    RenderTypes.entityCutout(tpBladeId)
                }
                val vScroll = if (isScreen) (timeSec * -0.50f) % 1.0f else 0.0f
                val light = if (isScreen) FULL_BRIGHT else lightCoords
                val reverse = leftHanded

                collector.submitCustomGeometry(poseStack, renderType) { pose, buffer ->
                    val sp = prim.skinnedPos
                    val sn = prim.skinnedNorm
                    val uvs = prim.uvs
                    val idx = prim.indices
                    var t = 0
                    while (t + 2 < idx.size) {
                        val i0 = idx[t]
                        val i1 = if (reverse) idx[t + 2] else idx[t + 1]
                        val i2 = if (reverse) idx[t + 1] else idx[t + 2]
                        t += 3
                        emitTpVertex(pose, buffer, sp, sn, uvs, i0, vScroll, light)
                        emitTpVertex(pose, buffer, sp, sn, uvs, i1, vScroll, light)
                        emitTpVertex(pose, buffer, sp, sn, uvs, i2, vScroll, light)
                        emitTpVertex(pose, buffer, sp, sn, uvs, i2, vScroll, light)
                    }
                }
            }
        } finally {
            poseStack.popPose()
        }
    }

    /**
     * Executes the custom 5-sampler PBR + Iridescence + Energy Veins + Scanline + Scrolling Cyber-Screen
     * GPU draw pass directly into [mainTarget] using MC 26.3's exact hand [depthTextureView] (handling
     * `consistentDepthRequired` / `hud3DTarget` properly) at `GameRenderer.renderItemInHand` `RETURN`.
     */
    @JvmStatic
    @JvmOverloads
    fun renderFirstPersonPass(mainTarget: RenderTarget, depthTextureView: GpuTextureView? = null) {
        if (!pendingFirstPerson) return
        pendingFirstPerson = false

        if (customPassFailed || !ModuleDeltaKnife.running) return
        val weapon = cachedWeapon ?: return
        val colorView = mainTarget.colorTextureView ?: return
        val effectiveDepth = depthTextureView ?: mainTarget.depthTextureView ?: return

        val bladePipe = RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.DeltaKnife.BladeOpaque)
        val screenPipe = RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.DeltaKnife.ScreenTranslucent)
        if (bladePipe == null || screenPipe == null) {
            return
        }
        if (!ensureGpuTextures()) return

        val bladeView = bladeGpu?.view ?: return
        val screenView = screenGpu?.view ?: return
        val mraView = mraGpu?.view ?: return
        val normalView = normalGpu?.view ?: return
        val maskView = maskGpu?.view ?: return
        val patternView = patternGpu?.view ?: return

        runCatching {
            val bRing = bladeUboRing ?: ClientUniformDefine.DELTA_KNIFE.createRingBuffer(
                Supplier { "$LABEL Blade UBO" }
            ).also { bladeUboRing = it }
            val sRing = screenUboRing ?: ClientUniformDefine.DELTA_KNIFE.createRingBuffer(
                Supplier { "$LABEL Screen UBO" }
            ).also { screenUboRing = it }

            val timeSec = ((System.nanoTime() - startNanos) * 1.0e-9).toFloat()
            val skinMats = weapon.firstPersonModel.skinMats

            bRing.rotate()
            val bladeUbo = bRing.currentBuffer().slice()
            writeDeltaKnifeUbo(bladeUbo, timeSec, isScreenPass = false, skinMats = skinMats)

            sRing.rotate()
            val screenUbo = sRing.currentBuffer().slice()
            writeDeltaKnifeUbo(screenUbo, timeSec, isScreenPass = true, skinMats = skinMats)

            val fpModel = weapon.firstPersonModel
            val opaquePrims = fpModel.opaquePrimitives
            val screenPrims = fpModel.screenPrimitives

            gpuDevice.createCommandEncoder().createRenderPass(
                Supplier { "$LABEL FirstPerson" },
                colorView,
                Optional.empty(),
                effectiveDepth,
                OptionalDouble.empty(),
            ).use { pass ->
                // Pass 0: Opaque depth-writing PBR metallic blade
                if (opaquePrims.isNotEmpty()) {
                    pass.setPipeline(bladePipe)
                    pass.setUniform("BaseSampler", bladeView, linearClampSampler)
                    pass.setUniform("MraSampler", mraView, linearClampSampler)
                    pass.setUniform("NormalSampler", normalView, linearClampSampler)
                    pass.setUniform("MaskSampler", maskView, linearClampSampler)
                    pass.setUniform("PatternSampler", patternView, linearRepeatSampler)
                    pass.setUniform(ClientUniformDefine.DELTA_KNIFE.uboName, bladeUbo)
                    for (prim in opaquePrims) {
                        val (vbo, ibo) = prim.ensureGpuBuffers("$LABEL FP")
                        pass.setVertexBuffer(0, vbo.slice())
                        pass.setIndexBuffer(ibo, prim.indexType)
                        pass.drawIndexed(prim.indexCount, 1, 0, 0, 0)
                    }
                }

                // Pass 1: Translucent emissive scrolling cyber-HUD screen
                if (screenPrims.isNotEmpty()) {
                    pass.setPipeline(screenPipe)
                    pass.setUniform("BaseSampler", screenView, linearRepeatSampler)
                    pass.setUniform("MraSampler", mraView, linearClampSampler)
                    pass.setUniform("NormalSampler", normalView, linearClampSampler)
                    pass.setUniform("MaskSampler", maskView, linearClampSampler)
                    pass.setUniform("PatternSampler", patternView, linearRepeatSampler)
                    pass.setUniform(ClientUniformDefine.DELTA_KNIFE.uboName, screenUbo)
                    for (prim in screenPrims) {
                        val (vbo, ibo) = prim.ensureGpuBuffers("$LABEL FP")
                        pass.setVertexBuffer(0, vbo.slice())
                        pass.setIndexBuffer(ibo, prim.indexType)
                        pass.drawIndexed(prim.indexCount, 1, 0, 0, 0)
                    }
                }
            }
        }.onFailure { t ->
            customPassFailed = true
            logger.warn("DeltaKnife custom PBR first-person pass failed; switching to CPU-skinned fallback", t)
        }
    }

    private fun writeDeltaKnifeUbo(
        slice: com.mojang.renderpearl.api.buffers.GpuBufferSlice,
        timeSec: Float,
        isScreenPass: Boolean,
        skinMats: Array<Matrix4f>,
    ) {
        slice.writeStd140 {
            putVec4(cachedHudProj.m00(), cachedHudProj.m01(), cachedHudProj.m02(), cachedHudProj.m03())
            putVec4(cachedHudProj.m10(), cachedHudProj.m11(), cachedHudProj.m12(), cachedHudProj.m13())
            putVec4(cachedHudProj.m20(), cachedHudProj.m21(), cachedHudProj.m22(), cachedHudProj.m23())
            putVec4(cachedHudProj.m30(), cachedHudProj.m31(), cachedHudProj.m32(), cachedHudProj.m33())

            putVec4(pendingModelView.m00(), pendingModelView.m01(), pendingModelView.m02(), pendingModelView.m03())
            putVec4(pendingModelView.m10(), pendingModelView.m11(), pendingModelView.m12(), pendingModelView.m13())
            putVec4(pendingModelView.m20(), pendingModelView.m21(), pendingModelView.m22(), pendingModelView.m23())
            putVec4(pendingModelView.m30(), pendingModelView.m31(), pendingModelView.m32(), pendingModelView.m33())

            putVec4(timeSec, pendingWorldLight, 0.08f, pendingGlint)
            putVec4(
                if (isScreenPass) 1.0f else 0.0f,
                if (pendingMetallic) 1.0f else 0.0f,
                if (pendingEnergy) 1.0f else 0.0f,
                pendingScanProgress,
            )
            putVec4(ENERGY_R, ENERGY_G, ENERGY_B, pendingEnergyPatternStr)
            putVec4(pendingScreenEmissiveStr, -0.50f, pendingIridescence, 1.0f)

            for (b in 0 until 8) {
                if (b < skinMats.size) {
                    val m = skinMats[b]
                    putVec4(m.m00(), m.m01(), m.m02(), m.m03())
                    putVec4(m.m10(), m.m11(), m.m12(), m.m13())
                    putVec4(m.m20(), m.m21(), m.m22(), m.m23())
                    putVec4(m.m30(), m.m31(), m.m32(), m.m33())
                } else {
                    putVec4(1f, 0f, 0f, 0f)
                    putVec4(0f, 1f, 0f, 0f)
                    putVec4(0f, 0f, 1f, 0f)
                    putVec4(0f, 0f, 0f, 1f)
                }
            }
        }
    }

    /**
     * Renders `world.bin` in third-person (`ItemInHandLayer.submitArmWithItem`) and inventory paperdoll,
     * skinning animated bones (`equip_special` / `inspect`) and emitting both `blade` and scrolling
     * fullbright `screen` submeshes!
     */
    fun renderThirdPerson(
        weapon: LoadedDeltaWeapon,
        clipName: String,
        elapsedSec: Double,
        weaponScale: Float,
        arm: HumanoidArm,
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        lightCoords: Int,
    ) {
        if (!ensureThirdPersonTextures()) return

        val tpClip = weapon.tpBoneTracks.getClip(clipName)
            ?: weapon.fpBoneTracks.getClip(clipName)
            ?: weapon.fpBoneTracks.getClip("idle")
        if (tpClip != null && weapon.worldModel.bones.size == tpClip.data.size / (tpClip.frameCount * 10)) {
            val frameKey = if (tpClip.frameCount <= 1) 0L else (elapsedSec * 1024.0).toLong()
            weapon.tpBoneTracks.sample(tpClip, elapsedSec, tpClip.name == "idle", weapon.tpTrsScratch)
            weapon.worldModel.skinCpu(weapon.tpTrsScratch, tpClip.name, frameKey)
        } else {
            weapon.worldModel.skinCpu(null)
        }

        val timeSec = ((System.nanoTime() - startNanos) * 1.0e-9).toFloat()

        poseStack.pushPose()
        try {
            // Vanilla `ItemInHandLayer` already applied `arm.translateAndRotate * Rx(-90°) * Ry(180°) * T(±1/16, 0.125, -0.625)`.
            // Nudge grip onto palm axis and apply weaponScale (`mirror X` for left-arm third-person).
            poseStack.translate(0.0f, -0.04f, 0.0f)
            val sx = if (arm == HumanoidArm.LEFT) -weaponScale else weaponScale
            poseStack.scale(sx, weaponScale, weaponScale)

            for (prim in weapon.worldModel.primitives) {
                val isScreen = prim.isScreenMaterial
                val renderType = if (isScreen) {
                    RenderTypes.entityTranslucent(tpScreenId)
                } else {
                    RenderTypes.entityCutout(tpBladeId)
                }
                val vScroll = if (isScreen) (timeSec * -0.50f) % 1.0f else 0.0f
                val light = if (isScreen) FULL_BRIGHT else lightCoords
                val reverse = (arm == HumanoidArm.LEFT)

                collector.submitCustomGeometry(poseStack, renderType) { pose, buffer ->
                    val sp = prim.skinnedPos
                    val sn = prim.skinnedNorm
                    val uvs = prim.uvs
                    val idx = prim.indices
                    var t = 0
                    while (t + 2 < idx.size) {
                        val i0 = idx[t]
                        val i1 = if (reverse) idx[t + 2] else idx[t + 1]
                        val i2 = if (reverse) idx[t + 1] else idx[t + 2]
                        t += 3

                        emitTpVertex(pose, buffer, sp, sn, uvs, i0, vScroll, light)
                        emitTpVertex(pose, buffer, sp, sn, uvs, i1, vScroll, light)
                        emitTpVertex(pose, buffer, sp, sn, uvs, i2, vScroll, light)
                        // Degenerate 4th vertex turns triangle into a valid RenderTypes quad
                        emitTpVertex(pose, buffer, sp, sn, uvs, i2, vScroll, light)
                    }
                }
            }
        } finally {
            poseStack.popPose()
        }
    }

    private fun emitTpVertex(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        pos: FloatArray,
        norm: FloatArray,
        uvs: FloatArray,
        vi: Int,
        vScroll: Float,
        light: Int,
    ) {
        val p3 = vi * 3
        val p2 = vi * 2
        val rawV = uvs[p2 + 1] + vScroll
        val wrappedV = if (vScroll != 0.0f) ((rawV % 1.0f) + 1.0f) % 1.0f else rawV
        buffer.addVertex(pose, pos[p3], pos[p3 + 1], pos[p3 + 2])
            .setColor(WHITE_ARGB)
            .setUv(uvs[p2], wrappedV)
            .setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(light)
            .setNormal(pose, norm[p3], norm[p3 + 1], norm[p3 + 2])
    }

    /**
     * Exact port of `FirstPersonWeaponRenderer.buildFirstPersonArmMatrix`:
     * aligns the upper (`0..0.375`) and lower (`0.375..0.75`) sliced player arm segments along
     * `forearmPos -> wristPos` with twist hint extracted from `wristMat`'s local X axis.
     */
    private fun buildArmSegments(
        wristMat: Matrix4f,
        forearmMat: Matrix4f,
        isRight: Boolean,
        scale: Float,
        outUpper: Matrix4f,
        outLower: Matrix4f,
    ) {
        wristMat.getTranslation(scratchWristPos)
        forearmMat.getTranslation(scratchForearmPos)

        scratchArmDir.set(scratchWristPos).sub(scratchForearmPos)
        var rawLen = scratchArmDir.length()
        if (rawLen < 1.0e-4f) {
            scratchArmDir.set(0f, 0f, 1f)
            rawLen = 0.25f
        } else {
            scratchArmDir.mul(1.0f / rawLen)
        }

        scratchSide.set(wristMat.m00(), wristMat.m01(), wristMat.m02())
        if (!isRight) scratchSide.negate()
        val dot = scratchSide.dot(scratchArmDir)
        scratchSide.fma(-dot, scratchArmDir)
        if (scratchSide.lengthSquared() < 1.0e-4f) {
            if (abs(scratchArmDir.x) < 0.9f) {
                scratchSide.set(1f, 0f, 0f).fma(-scratchArmDir.x, scratchArmDir)
            } else {
                scratchSide.set(0f, 0f, 1f).fma(-scratchArmDir.z, scratchArmDir)
            }
        }
        scratchSide.normalize()

        scratchZ.set(scratchSide).cross(scratchArmDir).normalize()
        scratchRotMat.set(
            scratchSide.x, scratchSide.y, scratchSide.z, 0f,
            scratchArmDir.x, scratchArmDir.y, scratchArmDir.z, 0f,
            scratchZ.x, scratchZ.y, scratchZ.z, 0f,
            0f, 0f, 0f, 1f,
        )
        scratchRotMat.getNormalizedRotation(scratchQuat)

        val thickness = 0.72f * scale
        val lengthScale = min(1.25f, max(0.55f, rawLen / 0.55f)) * scale
        val totalArmLen = 0.75f * lengthScale
        scratchStart.set(scratchWristPos).fma(-(totalArmLen - 0.055f * scale), scratchArmDir)

        outUpper.translationRotateScale(
            scratchStart.x, scratchStart.y, scratchStart.z,
            scratchQuat.x, scratchQuat.y, scratchQuat.z, scratchQuat.w,
            thickness, lengthScale, thickness,
        )
        outLower.set(outUpper).translate(0f, 0.375f, 0f)
    }

    /**
     * Emits either the upper (`0..6px` -> `y in [0..0.375]`) or lower (`6..12px` -> `y in [0..0.375]`)
     * half of a 64x64 Minecraft player skin arm (inner skin + optional `+0.25px` outer sleeve).
     */
    private fun emitSegmentedSkinArmHalf(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        mat: Matrix4f,
        normMat: Matrix3f,
        isRightArm: Boolean,
        isSlim: Boolean,
        lowerHalf: Boolean,
        drawSleeve: Boolean,
        lightCoords: Int,
        reverseWinding: Boolean,
        v: Vector3f,
        n: Vector3f,
    ) {
        val armW = if (isSlim) 3.0f else 4.0f
        val baseU = if (isRightArm) 40.0f else 32.0f
        val baseV = if (isRightArm) 16.0f else 48.0f

        emitArmHalfCuboid(
            pose, buffer, mat, normMat,
            wPx = armW, dPx = 4.0f, inflatePx = 0.0f,
            texU = baseU, texV = baseV, lowerHalf = lowerHalf,
            lightCoords = lightCoords, reverseWinding = reverseWinding,
            v = v, n = n,
        )

        if (drawSleeve) {
            val sleeveU = if (isRightArm) 40.0f else 48.0f
            val sleeveV = if (isRightArm) 32.0f else 48.0f
            emitArmHalfCuboid(
                pose, buffer, mat, normMat,
                wPx = armW, dPx = 4.0f, inflatePx = SLEEVE_INFLATE_PX,
                texU = sleeveU, texV = sleeveV, lowerHalf = lowerHalf,
                lightCoords = lightCoords, reverseWinding = reverseWinding,
                v = v, n = n,
            )
        }
    }

    private fun emitArmHalfCuboid(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        mat: Matrix4f,
        normMat: Matrix3f,
        wPx: Float,
        dPx: Float,
        inflatePx: Float,
        texU: Float,
        texV: Float,
        lowerHalf: Boolean,
        lightCoords: Int,
        reverseWinding: Boolean,
        v: Vector3f,
        n: Vector3f,
    ) {
        val halfW = (wPx * 0.5f + inflatePx) * INV_16
        val halfD = (dPx * 0.5f + inflatePx) * INV_16
        val x0 = -halfW
        val x1 = halfW
        val z0 = -halfD
        val z1 = halfD
        val y0 = if (!lowerHalf) -inflatePx * INV_16 else 0.0f
        val y1 = 0.375f + (if (lowerHalf) inflatePx * INV_16 else 0.0f)

        fun u(px: Float) = (texU + px) / SKIN_TEX_SIZE
        fun tv(px: Float) = (texV + px) / SKIN_TEX_SIZE

        val vTop = tv(dPx + if (lowerHalf) 6.0f else 0.0f)
        val vBot = tv(dPx + if (lowerHalf) 12.0f else 6.0f)

        fun face(
            ax: Float, ay: Float, az: Float, uA: Float, vA: Float,
            bx: Float, by: Float, bz: Float, uB: Float, vB: Float,
            cx: Float, cy: Float, cz: Float, uC: Float, vC: Float,
            dx: Float, dy: Float, dz: Float, uD: Float, vD: Float,
            nx: Float, ny: Float, nz: Float,
        ) {
            n.set(nx, ny, nz)
            normMat.transform(n)
            if (n.lengthSquared() > 1.0e-8f) n.normalize() else n.set(0f, 1f, 0f)
            val tnx = n.x; val tny = n.y; val tnz = n.z
            if (!reverseWinding) {
                emitArmVert(pose, buffer, mat, ax, ay, az, uA, vA, tnx, tny, tnz, lightCoords, v)
                emitArmVert(pose, buffer, mat, bx, by, bz, uB, vB, tnx, tny, tnz, lightCoords, v)
                emitArmVert(pose, buffer, mat, cx, cy, cz, uC, vC, tnx, tny, tnz, lightCoords, v)
                emitArmVert(pose, buffer, mat, dx, dy, dz, uD, vD, tnx, tny, tnz, lightCoords, v)
            } else {
                emitArmVert(pose, buffer, mat, ax, ay, az, uA, vA, tnx, tny, tnz, lightCoords, v)
                emitArmVert(pose, buffer, mat, dx, dy, dz, uD, vD, tnx, tny, tnz, lightCoords, v)
                emitArmVert(pose, buffer, mat, cx, cy, cz, uC, vC, tnx, tny, tnz, lightCoords, v)
                emitArmVert(pose, buffer, mat, bx, by, bz, uB, vB, tnx, tny, tnz, lightCoords, v)
            }
        }

        // NORTH (-Z, front of arm)
        face(
            x1, y1, z0, u(dPx), vBot,
            x1, y0, z0, u(dPx), vTop,
            x0, y0, z0, u(dPx + wPx), vTop,
            x0, y1, z0, u(dPx + wPx), vBot,
            0f, 0f, -1f,
        )
        // SOUTH (+Z, back of arm)
        face(
            x0, y1, z1, u(dPx + wPx + dPx), vBot,
            x0, y0, z1, u(dPx + wPx + dPx), vTop,
            x1, y0, z1, u(dPx + wPx + dPx + wPx), vTop,
            x1, y1, z1, u(dPx + wPx + dPx + wPx), vBot,
            0f, 0f, 1f,
        )
        // EAST (+X)
        face(
            x1, y1, z1, u(0f), vBot,
            x1, y0, z1, u(0f), vTop,
            x1, y0, z0, u(dPx), vTop,
            x1, y1, z0, u(dPx), vBot,
            1f, 0f, 0f,
        )
        // WEST (-X)
        face(
            x0, y1, z0, u(dPx + wPx), vBot,
            x0, y0, z0, u(dPx + wPx), vTop,
            x0, y0, z1, u(dPx + wPx + dPx), vTop,
            x0, y1, z1, u(dPx + wPx + dPx), vBot,
            -1f, 0f, 0f,
        )
        // Wrist/palm end cap (+Y on lowerHalf only)
        if (lowerHalf) {
            face(
                x0, y1, z0, u(dPx + wPx + wPx), tv(dPx),
                x0, y1, z1, u(dPx + wPx + wPx), tv(0f),
                x1, y1, z1, u(dPx + wPx), tv(0f),
                x1, y1, z0, u(dPx + wPx), tv(dPx),
                0f, 1f, 0f,
            )
        } else {
            // Shoulder end cap (-Y on upperHalf only)
            face(
                x0, y0, z1, u(dPx + wPx), tv(dPx),
                x0, y0, z0, u(dPx + wPx), tv(0f),
                x1, y0, z0, u(dPx), tv(0f),
                x1, y0, z1, u(dPx), tv(dPx),
                0f, -1f, 0f,
            )
        }
    }

    private fun emitArmVert(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        mat: Matrix4f,
        lx: Float,
        ly: Float,
        lz: Float,
        u: Float,
        vTex: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        lightCoords: Int,
        v: Vector3f,
    ) {
        v.set(lx, ly, lz)
        mat.transformPosition(v)
        buffer.addVertex(pose, v.x, v.y, v.z)
            .setColor(WHITE_ARGB)
            .setUv(u, vTex)
            .setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(lightCoords)
            .setNormal(pose, nx, ny, nz)
    }
}
