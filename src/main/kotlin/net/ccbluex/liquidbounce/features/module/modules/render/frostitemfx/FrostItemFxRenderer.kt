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
package net.ccbluex.liquidbounce.features.module.modules.render.frostitemfx

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.bindDynamicTransformsUniform
import net.ccbluex.liquidbounce.render.bindProjectionUniform
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.getDynamicTransformsUniform
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.bindAndDraw
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.Projection
import net.minecraft.client.renderer.SubmitNodeStorage
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import org.joml.Matrix4f
import org.joml.Vector4f
import org.joml.Vector4fc
import java.util.Optional
import java.util.OptionalDouble

/**
 * First-person held-item Frost + Lightning + 3D Swept Silk Ribbon + 3D Volumetric Plume renderer.
 *
 * Architecture calibrated 1:1 against 100+ consecutive cropped frames of `video3.mp4` + MC 26.3 sources:
 *   1. Isolates ONLY non-empty held items via [SubmitNodeStorage] + [FeatureRenderDispatcher] before
 *      vanilla's single `PreparedFrame` opens — bare hands are never captured or altered, and fullbright
 *      capture (`0x00F000F0`) keeps frosted items crisp even in pitch-black caves (`video3.mp4` t=113s).
 *   2. Captures vapor-eligible melee weapons into a separate [weaponCaptureTarget] so non-weapon items
 *      (Golden Apple, Armor, Bow) get pure matte slate + white staircase rim + scrolling lightning,
 *      while melee weapons also get internal dry-ice marbling + 3D vapor plumes & swept slash ribbons.
 *   3. Renders true 3D Catmull-Rom swept silk ribbons + 3D buoyant/curl-advected puffs into [vaporTarget].
 *   4. Computes a ring-free 2-pass separable 13-tap Gaussian halo at half resolution ([haloTarget]).
 *   5. Composites directly onto `mainTarget` via premultiplied blending (`ONE, ONE_MINUS_SRC_ALPHA`)
 *      with ZERO full-screen `mainTarget` texture copies.
 */
object FrostItemFxRenderer {

    private const val RETRY_COOLDOWN_NANOS = 2_000_000_000L
    private const val FULLBRIGHT_LIGHT = 0x00F000F0
    private val TRANSPARENT_CLEAR: Optional<Vector4fc> = Optional.of(Vector4f(0f, 0f, 0f, 0f))
    private val REVERSED_Z_CLEAR: OptionalDouble = OptionalDouble.of(0.0)

    private var allItemsStorage = SubmitNodeStorage()
    private var weaponItemsStorage = SubmitNodeStorage()

    private fun resetSubmitStorages() {
        val improved = runCatching { mc.gameRenderer.useImprovedTransparency() }.getOrDefault(false)
        allItemsStorage = SubmitNodeStorage().also {
            it.setUseImprovedTransparency(improved)
        }
        weaponItemsStorage = SubmitNodeStorage().also {
            it.setUseImprovedTransparency(improved)
        }
    }

    private val itemCaptureTarget = LazyRenderTargetHolder("FrostItemFX Item Capture", useDepth = true)
    private val weaponCaptureTarget = LazyRenderTargetHolder("FrostItemFX Weapon Capture", useDepth = true)
    private val vaporTarget = LazyRenderTargetHolder("FrostItemFX 3D Vapor", useDepth = false)
    private val haloTempTarget = LazyRenderTargetHolder("FrostItemFX Halo H", useDepth = false)
    private val haloTarget = LazyRenderTargetHolder("FrostItemFX Halo HV", useDepth = false)

    private var vapor3dRing: MappableRingBuffer? = null
    private var blurRingH: MappableRingBuffer? = null
    private var blurRingV: MappableRingBuffer? = null
    private var compositeRing: MappableRingBuffer? = null

    private val viewRotCopy = Matrix4f()
    private var frameActive = false
    private var firstPersonPassEntered = false
    private var submittedItemCount = 0
    private var submittedWeaponCount = 0
    private var capturedItemsThisFrame = false
    private var capturedWeaponsThisFrame = false

    private val startNanos = System.nanoTime()
    private var lastFrameNanos = System.nanoTime()
    private var lastYaw = Float.NaN
    private var lastPitch = Float.NaN
    private var lookOffsetX = 0f
    private var lookOffsetY = 0f

    @Volatile
    private var retryAfterNanos = 0L

    @JvmStatic
    fun beginHandFrame(cameraState: CameraRenderState, @Suppress("UNUSED_PARAMETER") hudProjection: Projection) {
        frameActive = false
        firstPersonPassEntered = false
        submittedItemCount = 0
        submittedWeaponCount = 0
        capturedItemsThisFrame = false
        capturedWeaponsThisFrame = false

        if (!ModuleFrostItemFX.running || mc.level == null || mc.player == null) {
            if (FrostVaporEngine.hasActiveGeometry()) {
                FrostVaporEngine.reset()
            }
            return
        }
        if (System.nanoTime() < retryAfterNanos) return

        val improved = runCatching { mc.gameRenderer.useImprovedTransparency() }.getOrDefault(false)
        if (allItemsStorage.submitsPerOrder.isNotEmpty() || weaponItemsStorage.submitsPerOrder.isNotEmpty()) {
            resetSubmitStorages()
        } else {
            allItemsStorage.setUseImprovedTransparency(improved)
            weaponItemsStorage.setUseImprovedTransparency(improved)
        }
        viewRotCopy.set(cameraState.viewRotationMatrix)
        FrostVaporEngine.beginFrame()
        frameActive = true
    }

    @JvmStatic
    fun onSubmitFirstPersonItem(
        itemRenderState: ItemStackRenderState,
        poseStack: PoseStack,
        itemStack: ItemStack,
        hand: InteractionHand,
        @Suppress("UNUSED_PARAMETER") lightCoords: Int,
        overlayCoords: Int,
    ) {
        if (!frameActive || itemStack.isEmpty || itemRenderState.isEmpty) return

        // Submit fullbright isolated copy so frosted item luminance never turns black in unlit rooms:
        itemRenderState.submit(poseStack, allItemsStorage, FULLBRIGHT_LIGHT, overlayCoords, 0)
        submittedItemCount++

        if (ModuleFrostItemFX.shouldEmitVapor(itemStack)) {
            itemRenderState.submit(poseStack, weaponItemsStorage, FULLBRIGHT_LIGHT, overlayCoords, 0)
            submittedWeaponCount++
            FrostVaporEngine.recordWeaponPose(itemRenderState, poseStack, hand)
        }
    }

    /**
     * Must execute inside `MixinGameRenderer.drawItemCharmsOnHandPrepareFrame` BEFORE vanilla opens
     * its single reusable `FeatureRenderDispatcher.PreparedFrame`.
     */
    @JvmStatic
    fun capturePreparedItems(dispatcher: FeatureRenderDispatcher, mainTarget: RenderTarget) {
        if (!frameActive) return
        firstPersonPassEntered = true
        val width = mainTarget.width
        val height = mainTarget.height
        if (width < 2 || height < 2) return

        try {
            if (submittedItemCount > 0) {
                val itemTarget = itemCaptureTarget.initAndGetNoClear(width, height)
                dispatcher.prepareFrame(allItemsStorage).use { prepared ->
                    if (!prepared.isEmpty) {
                        itemTarget.createRenderPass(
                            { "FrostItemFX Item Capture" },
                            clearColor = TRANSPARENT_CLEAR,
                            clearDepth = REVERSED_Z_CLEAR,
                            useDepthAttachment = true,
                        ).use { pass ->
                            RenderSystem.bindDefaultUniforms(pass)
                            FeatureRenderDispatcher.renderAllFeatures(pass, prepared)
                        }
                        capturedItemsThisFrame = true
                    }
                }
            }

            if (submittedWeaponCount > 0) {
                val weaponTarget = weaponCaptureTarget.initAndGetNoClear(width, height)
                dispatcher.prepareFrame(weaponItemsStorage).use { prepared ->
                    if (!prepared.isEmpty) {
                        weaponTarget.createRenderPass(
                            { "FrostItemFX Weapon Capture" },
                            clearColor = TRANSPARENT_CLEAR,
                            clearDepth = REVERSED_Z_CLEAR,
                            useDepthAttachment = true,
                        ).use { pass ->
                            RenderSystem.bindDefaultUniforms(pass)
                            FeatureRenderDispatcher.renderAllFeatures(pass, prepared)
                        }
                        capturedWeaponsThisFrame = true
                    }
                }
            }
        } catch (error: Exception) {
            resetSubmitStorages()
            retryAfterNanos = System.nanoTime() + RETRY_COOLDOWN_NANOS
            frameActive = false
            logger.warn("[FrostItemFX] Isolated item capture failed; retrying in 2s", error)
        } catch (error: LinkageError) {
            resetSubmitStorages()
            retryAfterNanos = System.nanoTime() + RETRY_COOLDOWN_NANOS
            frameActive = false
            logger.warn("[FrostItemFX] Graphics API unavailable; retrying in 2s", error)
        }
    }

    @JvmStatic
    fun afterHandRender(cameraState: CameraRenderState, mainTarget: RenderTarget) {
        val active = frameActive
        val inFirstPerson = firstPersonPassEntered
        frameActive = false
        firstPersonPassEntered = false
        if (!active || !ModuleFrostItemFX.running) return
        if (!inFirstPerson) {
            // Player switched to third-person (F5), F1 hidden HUD, sleeping, or spectator:
            if (FrostVaporEngine.hasActiveGeometry()) {
                FrostVaporEngine.reset()
            }
            return
        }

        val now = System.nanoTime()
        if (now < retryAfterNanos) return

        val width = mainTarget.width
        val height = mainTarget.height
        if (width < 2 || height < 2) return

        val dt = (((now - lastFrameNanos) * 1e-9).toFloat()).coerceIn(0.001f, 0.08f)
        lastFrameNanos = now
        val timeSec = ((now - startNanos) * 1e-9).toFloat()

        // Smooth camera-look offset gives subtle physical inertia to item lightning veins:
        val player = mc.player
        val yaw = player?.yRot ?: 0f
        val pitch = player?.xRot ?: 0f
        if (!lastYaw.isNaN() && !lastPitch.isNaN()) {
            var dY = yaw - lastYaw
            while (dY > 180f) dY -= 360f
            while (dY < -180f) dY += 360f
            val dP = pitch - lastPitch
            lookOffsetX = (lookOffsetX * 0.90f + dY * 0.0011f).coerceIn(-0.35f, 0.35f)
            lookOffsetY = (lookOffsetY * 0.90f - dP * 0.0010f).coerceIn(-0.35f, 0.35f)
        }
        lastYaw = yaw
        lastPitch = pitch

        val hasVaporWork = submittedWeaponCount > 0 || FrostVaporEngine.hasActiveGeometry()
        if (!capturedItemsThisFrame && !hasVaporWork) {
            return
        }

        try {
            // Ensure empty transparent targets exist when only residual 3D vapor is finishing fade-out
            // (e.g., right after switching from Sword to Bare Hand, matching video3.mp4 bridge_08!):
            val itemTarget = if (capturedItemsThisFrame) {
                itemCaptureTarget.get() ?: itemCaptureTarget.initAndGet(width, height)
            } else {
                itemCaptureTarget.initAndGet(width, height)
            }
            val weaponTarget = if (capturedWeaponsThisFrame) {
                weaponCaptureTarget.get() ?: weaponCaptureTarget.initAndGet(width, height)
            } else {
                weaponCaptureTarget.initAndGet(width, height)
            }

            val itemView = itemTarget.colorTextureView ?: return
            val weaponView = weaponTarget.colorTextureView ?: return

            // Step 3D world-oriented vapor physics & render 3D Swept Ribbon + 3D Plume Puffs into vaporTarget:
            val vapTarget = vaporTarget.initAndGetNoClear(width, height)
            val vapView = vapTarget.colorTextureView ?: return

            val vaporMeshes = if (hasVaporWork) {
                FrostVaporEngine.stepAndBuildMeshes(cameraState.pos, viewRotCopy, dt, timeSec)
            } else {
                FrostVaporEngine.VaporFrameMeshes(null, null)
            }

            val v3dRing = vapor3dRing ?: ClientUniformDefine.FROST_VAPOR_3D.createRingBuffer().also { vapor3dRing = it }
            v3dRing.rotate()
            val v3dSlice = v3dRing.currentBuffer().slice()
            v3dSlice.writeStd140 {
                putVec4(
                    timeSec,
                    ModuleFrostItemFX.ribbonStrength.coerceIn(0f, 2f),
                    ModuleFrostItemFX.vaporStrength.coerceIn(0f, 2f),
                    1.0f,
                )
                putVec4(1.18f, 1.25f, 1.0f, 0.0f)
            }

            val dynTransformsSlice = if (vaporMeshes.ribbonMesh != null || vaporMeshes.puffMesh != null) {
                getDynamicTransformsUniform(modelView = viewRotCopy)
            } else {
                null
            }

            vapTarget.createRenderPass(
                { "FrostItemFX 3D Vapor" },
                clearColor = TRANSPARENT_CLEAR,
                useDepthAttachment = false,
            ).use { pass ->
                if (dynTransformsSlice != null) {
                    if (vaporMeshes.ribbonMesh != null) {
                        pass.setPipeline(ClientRenderPipelines.FrostItemFX.VaporRibbon)
                        pass.bindProjectionUniform()
                        pass.bindDynamicTransformsUniform(dynTransformsSlice)
                        pass.setUniform(ClientUniformDefine.FROST_VAPOR_3D.uboName, v3dSlice)
                        pass.bindAndDraw(vaporMeshes.ribbonMesh)
                    }
                    if (vaporMeshes.puffMesh != null) {
                        pass.setPipeline(ClientRenderPipelines.FrostItemFX.VaporPuff)
                        pass.bindProjectionUniform()
                        pass.bindDynamicTransformsUniform(dynTransformsSlice)
                        pass.setUniform(ClientUniformDefine.FROST_VAPOR_3D.uboName, v3dSlice)
                        pass.bindAndDraw(vaporMeshes.puffMesh)
                    }
                }
            }

            // 2-pass separable 13-tap Gaussian halo blur at half-resolution (smooth ~24px radius, zero rings!):
            val halfW = (width / 2).coerceAtLeast(2)
            val halfH = (height / 2).coerceAtLeast(2)
            val hTemp = haloTempTarget.initAndGetNoClear(halfW, halfH)
            val hFinal = haloTarget.initAndGetNoClear(halfW, halfH)
            val hTempView = hTemp.colorTextureView ?: return
            val hFinalView = hFinal.colorTextureView ?: return

            val linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            val nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
            val haloRad = ModuleFrostItemFX.haloRadius.coerceIn(0.3f, 2.5f) * 1.35f

            val bRingH = blurRingH ?: ClientUniformDefine.FROST_ITEM_BLUR.createRingBuffer().also { blurRingH = it }
            bRingH.rotate()
            val bSliceH = bRingH.currentBuffer().slice()
            bSliceH.writeStd140 {
                putVec4(1f / halfW.toFloat(), 0f, 0f, haloRad)
                putVec4(0f, 0f, 0f, 0f)
            }

            hTemp.createRenderPass({ "FrostItemFX Halo Blur H" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.FrostItemFX.HaloBlur)
                pass.setUniform("PrimarySampler", itemView, linearSampler)
                pass.setUniform("SecondarySampler", weaponView, linearSampler)
                pass.setUniform("TertiarySampler", vapView, linearSampler)
                pass.setUniform(ClientUniformDefine.FROST_ITEM_BLUR.uboName, bSliceH)
                pass.draw(3, 1, 0, 0)
            }

            val bRingV = blurRingV ?: ClientUniformDefine.FROST_ITEM_BLUR.createRingBuffer().also { blurRingV = it }
            bRingV.rotate()
            val bSliceV = bRingV.currentBuffer().slice()
            bSliceV.writeStd140 {
                putVec4(0f, 1f / halfH.toFloat(), 1f, haloRad)
                putVec4(0f, 0f, 0f, 0f)
            }

            hFinal.createRenderPass({ "FrostItemFX Halo Blur V" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.FrostItemFX.HaloBlur)
                pass.setUniform("PrimarySampler", hTempView, linearSampler)
                pass.setUniform("SecondarySampler", hTempView, linearSampler)
                pass.setUniform("TertiarySampler", hTempView, linearSampler)
                pass.setUniform(ClientUniformDefine.FROST_ITEM_BLUR.uboName, bSliceV)
                pass.draw(3, 1, 0, 0)
            }

            // Final Premultiplied Composite Pass directly onto mainTarget (zero full-screen copies!):
            val cRing = compositeRing ?: ClientUniformDefine.FROST_ITEM_FX.createRingBuffer().also { compositeRing = it }
            cRing.rotate()
            val cSlice = cRing.currentBuffer().slice()
            val fill = ModuleFrostItemFX.fillColor
            val glow = ModuleFrostItemFX.glowColor
            cSlice.writeStd140 {
                putVec4(
                    1f / width.toFloat(),
                    1f / height.toFloat(),
                    timeSec,
                    ModuleFrostItemFX.intensity.coerceIn(0f, 1.6f),
                )
                putVec4(
                    ModuleFrostItemFX.fillStrength.coerceIn(0f, 1f),
                    ModuleFrostItemFX.rimStrength.coerceIn(0f, 2f),
                    ModuleFrostItemFX.lightningStrength.coerceIn(0f, 2f),
                    ModuleFrostItemFX.vaporStrength.coerceIn(0f, 2f),
                )
                putVec4(
                    fill.r / 255f,
                    fill.g / 255f,
                    fill.b / 255f,
                    ModuleFrostItemFX.rimWidth.coerceIn(0.8f, 3.2f),
                )
                putVec4(
                    glow.r / 255f,
                    glow.g / 255f,
                    glow.b / 255f,
                    ModuleFrostItemFX.lightningSpeed.coerceIn(0.1f, 3.0f),
                )
                putVec4(
                    lookOffsetX,
                    lookOffsetY,
                    ModuleFrostItemFX.haloStrength.coerceIn(0f, 2f),
                    0.46f,
                )
            }

            mainTarget.createRenderPass({ "FrostItemFX Composite" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.FrostItemFX.Composite)
                pass.setUniform("ItemCaptureSampler", itemView, nearestSampler)
                pass.setUniform("WeaponMaskSampler", weaponView, nearestSampler)
                pass.setUniform("VaporSampler", vapView, linearSampler)
                pass.setUniform("HaloSampler", hFinalView, linearSampler)
                pass.setUniform(ClientUniformDefine.FROST_ITEM_FX.uboName, cSlice)
                pass.draw(3, 1, 0, 0)
            }
        } catch (error: Exception) {
            retryAfterNanos = now + RETRY_COOLDOWN_NANOS
            logger.warn("[FrostItemFX] Render failed; retrying in 2s", error)
        } catch (error: LinkageError) {
            retryAfterNanos = now + RETRY_COOLDOWN_NANOS
            logger.warn("[FrostItemFX] Graphics API unavailable; retrying in 2s", error)
        }
    }

    @JvmStatic
    fun close() {
        frameActive = false
        submittedItemCount = 0
        submittedWeaponCount = 0
        capturedItemsThisFrame = false
        capturedWeaponsThisFrame = false
        resetSubmitStorages()
        FrostVaporEngine.reset()

        runCatching { itemCaptureTarget.close() }
        runCatching { weaponCaptureTarget.close() }
        runCatching { vaporTarget.close() }
        runCatching { haloTempTarget.close() }
        runCatching { haloTarget.close() }

        runCatching { vapor3dRing?.close() }
        runCatching { blurRingH?.close() }
        runCatching { blurRingV?.close() }
        runCatching { compositeRing?.close() }

        vapor3dRing = null
        blurRingH = null
        blurRingV = null
        compositeRing = null
        lastYaw = Float.NaN
        lastPitch = Float.NaN
        lookOffsetX = 0f
        lookOffsetY = 0f
        retryAfterNanos = 0L
    }
}
