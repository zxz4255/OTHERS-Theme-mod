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

package net.ccbluex.liquidbounce.features.module.modules.render.icevaporblade

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.Projection
import net.minecraft.client.renderer.SubmitNodeStorage
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.world.item.ItemStack
import org.joml.Matrix4f
import org.joml.Vector4f
import org.joml.Vector4fc
import java.util.Optional
import java.util.OptionalDouble
import java.util.function.Supplier
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Brand-new from-scratch 4-pass GPU renderer for [ModuleIceVaporBlade] ("水汽剑"):
 * - Clean per-item first-person capture using dedicated [SubmitNodeStorage] buckets so empty
 *   bare hands never trigger effects, offhand items (e.g. golden apple) & bows get the crisp
 *   white outline + ice-white glow halo + jagged lightning arcs, and ONLY matching swords emit
 *   the full-coverage billowing volumetric fluid smoke & swept swing wakes.
 * - Single-wield fast path: when only a sword is held (no offhand item), skips the second
 *   offscreen render pass and shares [itemTarget] as both ItemCapture and SwordCapture.
 * - Android/GL4ES/Vulkan safe: `RGBA8_UNORM` textures, `vec4`-only `std140` UBOs, GLSL 330
 *   `GL_ARB_separate_shader_objects`, zero read-write feedback hazards, zero scene color copy.
 */
object IceVaporBladeRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} IceVaporBlade"
    private val CLEAR_TRANSPARENT: Optional<Vector4fc> = Optional.of(Vector4f(0f, 0f, 0f, 0f))
    private val CLEAR_BLACK_OPAQUE: Optional<Vector4fc> = Optional.of(Vector4f(0f, 0f, 0f, 1f))
    private val CLEAR_DEPTH_ZERO: OptionalDouble = OptionalDouble.of(0.0)

    private val itemTarget = LazyRenderTargetHolder("$LABEL ItemCapture", useDepth = true)
    private val swordTarget = LazyRenderTargetHolder("$LABEL SwordCapture", useDepth = true)
    private val blurHTarget = LazyRenderTargetHolder("$LABEL BlurH", useDepth = false)
    private val blurVTarget = LazyRenderTargetHolder("$LABEL BlurV", useDepth = false)
    private val smokeTargets = arrayOf(
        LazyRenderTargetHolder("$LABEL Smoke 0", useDepth = false),
        LazyRenderTargetHolder("$LABEL Smoke 1", useDepth = false),
    )

    // Single blur UBO ring is enough (H and V passes are sequential, same layout).
    private var blurRing: MappableRingBuffer? = null
    private var mainRing: MappableRingBuffer? = null

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }
    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }

    // Separate per-frame capture queues (drained cleanly before vanilla prepareFrame)
    private var itemStorage = SubmitNodeStorage()
    private var swordStorage = SubmitNodeStorage()
    private var collectingFrame = false
    private var queuedItemCount = 0
    private var queuedSwordCount = 0
    private var swordSharesItemCapture = false

    private var capturedThisFrame = false
    private var capturedHasItem = false
    private var capturedHasSword = false

    // Camera & hand projection matrices cached at renderItemInHand HEAD
    private val cachedViewRot = Matrix4f()
    private val cachedHudProj = Matrix4f()
    private val scratchMvp = Matrix4f()
    private val scratchClip = Vector4f()
    private val cornerU = FloatArray(8)
    private val cornerV = FloatArray(8)

    // Projected 2D sword axis in screenquad UV (0..1, y=0 bottom)
    private var hasBladePose = false
    private var hiltU = 0.72f
    private var hiltV = 0.08f
    private var tipU = 0.90f
    private var tipV = 0.62f

    private var hasPrevBladePose = false
    private var prevHiltU = 0.72f
    private var prevHiltV = 0.08f
    private var prevTipU = 0.90f
    private var prevTipV = 0.62f

    // Subtle camera angular inertia for smoke plumes
    private var hasPrevAngles = false
    private var prevYaw = 0f
    private var prevPitch = 0f
    private var camShiftX = 0f
    private var camShiftY = 0f

    // Ping-pong simulation state & redundant-clear skip flags
    private var smokePingIndex = 0
    private var hasPrevSmoke = false
    private var lastSimW = 0
    private var lastSimH = 0
    private var lastBlurW = 0
    private var lastBlurH = 0
    private var lastItemW = 0
    private var lastItemH = 0
    private var itemTargetZeroed = false
    private var blurVZeroed = false
    private var smokeZeroedIdx = -1
    private var smokeTailFrames = 0
    private var simTimeSec = 0.0
    private var lastFrameNanos = 0L

    private var warnedUnavailable = false

    fun resetSimulation() {
        hasPrevSmoke = false
        hasPrevBladePose = false
        hasPrevAngles = false
        smokeTailFrames = 0
        lastSimW = 0
        lastSimH = 0
        lastBlurW = 0
        lastBlurH = 0
        lastItemW = 0
        lastItemH = 0
        itemTargetZeroed = false
        blurVZeroed = false
        smokeZeroedIdx = -1
        lastFrameNanos = 0L
        warnedUnavailable = false
        capturedThisFrame = false
        capturedHasItem = false
        capturedHasSword = false
        collectingFrame = false
        if (queuedItemCount > 0) {
            itemStorage = SubmitNodeStorage()
            queuedItemCount = 0
        }
        if (queuedSwordCount > 0) {
            swordStorage = SubmitNodeStorage()
            queuedSwordCount = 0
        }
    }

    @JvmStatic
    fun closeResources() {
        resetSimulation()
        itemTarget.close()
        swordTarget.close()
        blurHTarget.close()
        blurVTarget.close()
        smokeTargets[0].close()
        smokeTargets[1].close()
        blurRing?.close()
        blurRing = null
        mainRing?.close()
        mainRing = null
    }

    /**
     * Called at `GameRenderer.renderItemInHand` HEAD to prepare clean per-item capture queues
     * and snapshot the active hand perspective matrix & camera orientation.
     */
    @JvmStatic
    fun beginFrame(cameraState: CameraRenderState, hudProjection: Projection) {
        // Drop any un-drained submissions from an earlier frame that returned early
        if (queuedItemCount > 0) {
            itemStorage = SubmitNodeStorage()
            queuedItemCount = 0
        }
        if (queuedSwordCount > 0) {
            swordStorage = SubmitNodeStorage()
            queuedSwordCount = 0
        }
        swordSharesItemCapture = false
        capturedThisFrame = false
        capturedHasItem = false
        capturedHasSword = false
        hasBladePose = false

        if (!ModuleIceVaporBlade.running) {
            collectingFrame = false
            return
        }

        collectingFrame = true
        cachedViewRot.set(cameraState.viewRotationMatrix)
        hudProjection.getMatrix(cachedHudProj)

        val yaw = cameraState.yRot
        val pitch = cameraState.xRot
        if (hasPrevAngles) {
            var dYaw = (yaw - prevYaw) % 360f
            if (dYaw > 180f) dYaw -= 360f
            if (dYaw < -180f) dYaw += 360f
            val dPitch = pitch - prevPitch
            // Subtle opposite inertia drift so wisps curl naturally when turning, clamped safely
            camShiftX = (dYaw * 0.0014f).coerceIn(-0.025f, 0.025f)
            camShiftY = (-dPitch * 0.0014f).coerceIn(-0.025f, 0.025f)
        } else {
            camShiftX = 0f
            camShiftY = 0f
            hasPrevAngles = true
        }
        prevYaw = yaw
        prevPitch = pitch
    }

    /**
     * Called from `MixinFirstPersonHandsAndItems` around `ItemStackRenderState.submit` inside
     * `submitArmWithItem`. Records held items cleanly without touching bare hands.
     */
    @JvmStatic
    fun onSubmitFirstPersonItem(
        renderState: ItemStackRenderState,
        poseStack: PoseStack,
        itemStack: ItemStack,
        lightCoords: Int,
        overlayCoords: Int,
    ) {
        if (!collectingFrame || itemStack.isEmpty || !ModuleIceVaporBlade.running) {
            return
        }
        val wantVapor = ModuleIceVaporBlade.wantsVapor(itemStack)
        val wantAccent = wantVapor || ModuleIceVaporBlade.wantsAccent(itemStack)
        if (!wantAccent) {
            return
        }

        renderState.submit(poseStack, itemStorage, lightCoords, overlayCoords, 0)
        queuedItemCount++

        if (wantVapor) {
            renderState.submit(poseStack, swordStorage, lightCoords, overlayCoords, 0)
            queuedSwordCount++
            if (!hasBladePose) {
                extractBladeScreenAxis(renderState, poseStack)
            }
        }
    }

    /**
     * MUST be called BEFORE vanilla `FeatureRenderDispatcher.prepareFrame(handAndScreenSubmitNodeStorage)`
     * because `FeatureRenderDispatcher` reuses a single `PreparedFrame` instance that throws if
     * opened twice simultaneously.
     */
    @JvmStatic
    fun capture(dispatcher: FeatureRenderDispatcher, mainTarget: RenderTarget) {
        collectingFrame = false
        if (!ModuleIceVaporBlade.running) {
            discardQueued()
            return
        }

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW < 2 || fullH < 2) {
            discardQueued()
            return
        }

        val hasItems = queuedItemCount > 0
        val hasSwords = queuedSwordCount > 0

        if (!hasItems && (!hasPrevSmoke || smokeTailFrames <= 0)) {
            discardQueued()
            hasPrevBladePose = false
            return
        }

        val blurP = RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.IceVaporBlade.Blur)
        val simP = RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.IceVaporBlade.Sim)
        val compP = RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.IceVaporBlade.Composite)
        if (blurP == null || simP == null || compP == null) {
            if (!warnedUnavailable) {
                warnedUnavailable = true
                logger.warn(
                    "[IceVaporBlade] Render pipeline unavailable (blur={}, sim={}, composite={}).",
                    blurP != null,
                    simP != null,
                    compP != null,
                )
            }
            discardQueued()
            return
        }

        // Single-wield fast path: when every queued item is a sword, render only once!
        swordSharesItemCapture = hasItems && hasSwords && queuedItemCount == queuedSwordCount

        // Use initAndGetNoClear: the render pass below performs the single authoritative clear.
        val iTarget = itemTarget.initAndGetNoClear(fullW, fullH)
        if (fullW != lastItemW || fullH != lastItemH) {
            lastItemW = fullW
            lastItemH = fullH
            itemTargetZeroed = false
        }
        if (hasItems) {
            itemTargetZeroed = false
            dispatcher.prepareFrame(itemStorage).use { itemFrame ->
                iTarget.createRenderPass(
                    { "$LABEL ItemCapture" },
                    clearColor = CLEAR_TRANSPARENT,
                    clearDepth = CLEAR_DEPTH_ZERO,
                ).use { pass ->
                    if (!itemFrame.isEmpty) {
                        RenderSystem.bindDefaultUniforms(pass)
                        FeatureRenderDispatcher.renderAllFeatures(pass, itemFrame)
                    }
                }
            }
            queuedItemCount = 0
        } else if (!itemTargetZeroed) {
            // Clear itemTarget once to transparent while residual sword smoke fades out
            iTarget.createRenderPass(
                { "$LABEL ItemClear" },
                clearColor = CLEAR_TRANSPARENT,
                clearDepth = CLEAR_DEPTH_ZERO,
            ).close()
            itemTargetZeroed = true
        }

        if (swordSharesItemCapture) {
            // Drop the redundant duplicate swordStorage without running a second prepareFrame
            swordStorage = SubmitNodeStorage()
            queuedSwordCount = 0
        } else if (hasSwords) {
            val sTarget = swordTarget.initAndGetNoClear(fullW, fullH)
            dispatcher.prepareFrame(swordStorage).use { swordFrame ->
                sTarget.createRenderPass(
                    { "$LABEL SwordCapture" },
                    clearColor = CLEAR_TRANSPARENT,
                    clearDepth = CLEAR_DEPTH_ZERO,
                ).use { pass ->
                    if (!swordFrame.isEmpty) {
                        RenderSystem.bindDefaultUniforms(pass)
                        FeatureRenderDispatcher.renderAllFeatures(pass, swordFrame)
                    }
                }
            }
            queuedSwordCount = 0
        } else if (queuedSwordCount > 0) {
            swordStorage = SubmitNodeStorage()
            queuedSwordCount = 0
        }

        capturedHasItem = hasItems
        capturedHasSword = hasSwords
        capturedThisFrame = true
    }

    /**
     * Runs the 2-pass separable Gaussian halo/direction field, half-res ping-pong curl fluid
     * smoke step, and full-res 4-layer premultiplied composite onto [mainTarget].
     */
    @JvmStatic
    fun compositeIfNeeded(mainTarget: RenderTarget) {
        if (!capturedThisFrame) {
            return
        }
        capturedThisFrame = false

        if (!ModuleIceVaporBlade.running) {
            return
        }

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW < 2 || fullH < 2) {
            return
        }

        val iTarget = itemTarget.get() ?: return
        val itemView = iTarget.colorTextureView ?: return
        val swordView = when {
            !capturedHasSword -> itemView // masked off by hasSword == 0.0 inside shaders
            swordSharesItemCapture -> itemView
            else -> swordTarget.get()?.colorTextureView ?: itemView
        }

        val nowNanos = System.nanoTime()
        val dtSec = if (lastFrameNanos == 0L) {
            1.0f / 60.0f
        } else {
            ((nowNanos - lastFrameNanos) * 1e-9).toFloat().coerceIn(0.001f, 0.05f)
        }
        lastFrameNanos = nowNanos
        simTimeSec += dtSec.toDouble()
        // Wrap time gently after 1 hour to maintain float32 precision in shader noise/sin
        if (simTimeSec > 3600.0) {
            simTimeSec -= 3600.0
        }

        val scale = ModuleIceVaporBlade.quality.scale
        val simW = max(64, (fullW * scale).roundToInt())
        val simH = max(64, (fullH * scale).roundToInt())
        if (simW != lastSimW || simH != lastSimH) {
            hasPrevSmoke = false
            smokeZeroedIdx = -1
            lastSimW = simW
            lastSimH = simH
        }

        val blurW = max(64, (fullW + 1) / 2)
        val blurH = max(64, (fullH + 1) / 2)
        if (blurW != lastBlurW || blurH != lastBlurH) {
            blurVZeroed = false
            lastBlurW = blurW
            lastBlurH = blurH
        }
        val blurVT = blurVTarget.initAndGetNoClear(blurW, blurH)
        val blurVView = blurVT.colorTextureView ?: return

        ensureMainRing()
        val mRing = mainRing ?: return

        val hasSwordF = if (capturedHasSword) 1.0f else 0.0f
        val sharesCaptureF = if (swordSharesItemCapture) 1.0f else 0.0f

        if (capturedHasItem) {
            ensureBlurRing()
            val bRing = blurRing ?: return
            val blurHT = blurHTarget.initAndGetNoClear(blurW, blurH)
            val blurHView = blurHT.colorTextureView ?: return

            val dpi = max(fullH / 1080.0f, 0.65f)
            val wideRadiusPx = 28.0f * dpi   // 4-tap span (~16.5px effective sigma at 1080p -> ~32px halo)
            val tightRadiusPx = 9.0f * dpi   // tight inner rim glow

            // Pass 1: Horizontal separable Gaussian halo + sword soft distance field (overwrites 100%)
            bRing.rotate()
            val hSlice = bRing.currentBuffer().slice()
            hSlice.writeStd140 {
                putVec4(1.0f / fullW.toFloat(), 0.0f, wideRadiusPx, tightRadiusPx)
                putVec4(0.0f, hasSwordF, sharesCaptureF, 0.0f)
            }
            blurHT.createRenderPass({ "$LABEL BlurH" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.IceVaporBlade.Blur)
                pass.setUniform("SrcItemTex", itemView, linearSampler)
                pass.setUniform("SrcSwordTex", swordView, linearSampler)
                pass.setUniform(ClientUniformDefine.ICE_VAPOR_BLUR.uboName, hSlice)
                pass.draw(3, 1, 0, 0)
            }

            // Pass 2: Vertical separable Gaussian halo + sword soft distance field (overwrites 100%)
            bRing.rotate()
            val vSlice = bRing.currentBuffer().slice()
            vSlice.writeStd140 {
                putVec4(0.0f, 1.0f / fullH.toFloat(), wideRadiusPx, tightRadiusPx)
                putVec4(1.0f, hasSwordF, sharesCaptureF, 0.0f)
            }
            blurVT.createRenderPass({ "$LABEL BlurV" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.IceVaporBlade.Blur)
                pass.setUniform("SrcItemTex", blurHView, linearSampler)
                pass.setUniform("SrcSwordTex", blurHView, linearSampler)
                pass.setUniform(ClientUniformDefine.ICE_VAPOR_BLUR.uboName, vSlice)
                pass.draw(3, 1, 0, 0)
            }
            blurVZeroed = false
        } else if (!blurVZeroed) {
            // Empty hand during residual smoke fade-out: skip both Gaussian passes cleanly!
            blurVT.createRenderPass(
                { "$LABEL BlurClear" },
                clearColor = CLEAR_TRANSPARENT,
                useDepthAttachment = false,
            ).close()
            blurVZeroed = true
        }

        // Compute blade swing speed for curved swept-blade wake emission
        val aspect = fullW.toFloat() / fullH.toFloat()
        val pHiltU: Float
        val pHiltV: Float
        val pTipU: Float
        val pTipV: Float
        val swingSpeed: Float
        if (capturedHasSword && hasBladePose) {
            if (hasPrevBladePose) {
                pHiltU = prevHiltU
                pHiltV = prevHiltV
                pTipU = prevTipU
                pTipV = prevTipV
                val tipDelta = hypot((tipU - prevTipU) * aspect, tipV - prevTipV)
                val hiltDelta = hypot((hiltU - prevHiltU) * aspect, hiltV - prevHiltV)
                // Ignore teleport-like slot switches (> 0.65 screen height jump in one frame)
                swingSpeed = if (tipDelta > 0.65f) 0f else max(tipDelta, hiltDelta * 0.6f)
            } else {
                pHiltU = hiltU
                pHiltV = hiltV
                pTipU = tipU
                pTipV = tipV
                swingSpeed = 0f
            }
            prevHiltU = hiltU
            prevHiltV = hiltV
            prevTipU = tipU
            prevTipV = tipV
            hasPrevBladePose = true
        } else {
            pHiltU = hiltU
            pHiltV = hiltV
            pTipU = tipU
            pTipV = tipV
            swingSpeed = 0f
            hasPrevBladePose = false
        }

        // Prepare ping-pong smoke render targets without redundant fullscreen clears.
        // Fast path: when no sword/tail is active and the read smoke target is already zeroed,
        // skip all smoke target init/ping-pong work (common accent-only steady state).
        val readIdx = smokePingIndex
        val existingPrev = smokeTargets[readIdx].get()
        val prevSmokeOk = existingPrev != null && existingPrev.width == simW && existingPrev.height == simH
        if (!prevSmokeOk) {
            hasPrevSmoke = false
            smokeZeroedIdx = -1
        }

        val runSmoke = capturedHasSword || (hasPrevSmoke && smokeTailFrames > 0)
        if (capturedHasSword) {
            smokeTailFrames = 36
        } else if (smokeTailFrames > 0) {
            smokeTailFrames--
        }

        val shadow = ModuleIceVaporBlade.shadowColor
        val crest = ModuleIceVaporBlade.crestColor
        val glow = ModuleIceVaporBlade.glowColor

        mRing.rotate()
        val mainSlice = mRing.currentBuffer().slice()
        mainSlice.writeStd140 {
            // uScreen
            putVec4(fullW.toFloat(), fullH.toFloat(), simW.toFloat(), simH.toFloat())
            // uTimeAndDt
            putVec4(simTimeSec.toFloat(), dtSec, camShiftX, camShiftY)
            // uBladeNow
            putVec4(hiltU, hiltV, tipU, tipV)
            // uBladePrev
            putVec4(pHiltU, pHiltV, pTipU, pTipV)
            // uBladeFlags
            putVec4(
                hasSwordF,
                if (capturedHasSword && hasBladePose) 1.0f else 0.0f,
                swingSpeed,
                if (hasPrevSmoke) 1.0f else 0.0f,
            )
            // uSmokeParams
            putVec4(
                ModuleIceVaporBlade.vaporDensity.coerceIn(0f, 2f),
                ModuleIceVaporBlade.plumeHeight.coerceIn(0.4f, 2f),
                ModuleIceVaporBlade.flowSpeed.coerceIn(0.1f, 3f),
                ModuleIceVaporBlade.swingWake.coerceIn(0f, 2f),
            )
            // uAccentParams
            putVec4(
                ModuleIceVaporBlade.outlineWidth.coerceIn(0f, 4f),
                ModuleIceVaporBlade.haloStrength.coerceIn(0f, 2f),
                ModuleIceVaporBlade.lightning.coerceIn(0f, 2f),
                ModuleIceVaporBlade.lightningRate.coerceIn(0.1f, 3f),
            )
            // uVaporShadow
            putVec4(shadow.r / 255.0f, shadow.g / 255.0f, shadow.b / 255.0f, 1.0f)
            // uVaporCrest
            putVec4(crest.r / 255.0f, crest.g / 255.0f, crest.b / 255.0f, 1.0f)
            // uGlowColor (a = sharesCapture flag: 1.0 when SwordCapture === ItemCapture)
            putVec4(glow.r / 255.0f, glow.g / 255.0f, glow.b / 255.0f, sharesCaptureF)
        }

        // Pass 3: Curl-advected volumetric fluid smoke simulation (sword-only + smooth tail fade)
        val activeSmokeView = if (runSmoke) {
            val prevSmokeTarget = if (prevSmokeOk) existingPrev!! else smokeTargets[readIdx].initAndGetNoClear(simW, simH)
            val prevSmokeView = prevSmokeTarget.colorTextureView ?: return
            val writeIdx = 1 - readIdx
            val nextSmokeTarget = smokeTargets[writeIdx].initAndGetNoClear(simW, simH)
            val nextSmokeView = nextSmokeTarget.colorTextureView ?: return
            nextSmokeTarget.createRenderPass({ "$LABEL Sim" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.IceVaporBlade.Sim)
                pass.setUniform("PrevSmoke", prevSmokeView, linearSampler)
                pass.setUniform("SwordCapture", swordView, linearSampler)
                pass.setUniform("HaloField", blurVView, linearSampler)
                pass.setUniform(ClientUniformDefine.ICE_VAPOR_BLADE.uboName, mainSlice)
                pass.draw(3, 1, 0, 0)
            }
            smokePingIndex = writeIdx
            if (smokeZeroedIdx == writeIdx) smokeZeroedIdx = -1
            hasPrevSmoke = smokeTailFrames > 0
            nextSmokeView
        } else if (prevSmokeOk && smokeZeroedIdx == readIdx) {
            // Current read target is already cleared black — zero GPU pass/alloc needed.
            existingPrev!!.colorTextureView ?: return
        } else {
            // No smoke needed: ensure a single zeroed target (avoid initing the unused read target).
            val writeIdx = 1 - readIdx
            val nextSmokeTarget = smokeTargets[writeIdx].initAndGetNoClear(simW, simH)
            nextSmokeTarget.createRenderPass(
                { "$LABEL SmokeClear" },
                clearColor = CLEAR_BLACK_OPAQUE,
                useDepthAttachment = false,
            ).close()
            smokePingIndex = writeIdx
            smokeZeroedIdx = writeIdx
            hasPrevSmoke = false
            nextSmokeTarget.colorTextureView ?: return
        }

        // Pass 4: Full-res 4-layer premultiplied composite onto mainTarget
        mainTarget.createRenderPass({ "$LABEL Composite" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.IceVaporBlade.Composite)
            pass.setUniform("ItemCapture", itemView, nearestSampler)
            pass.setUniform("SwordCapture", swordView, nearestSampler)
            pass.setUniform("HaloField", blurVView, linearSampler)
            pass.setUniform("SmokeTex", activeSmokeView, linearSampler)
            pass.setUniform(ClientUniformDefine.ICE_VAPOR_BLADE.uboName, mainSlice)
            pass.draw(3, 1, 0, 0)
        }
    }

    /**
     * Projects the sword item's model bounding box diagonal through `hudProj * viewRot * pose`
     * to compute exact 2D screen-space `(hiltUV, tipUV)` for blade gradient & swept swing wakes.
     */
    private fun extractBladeScreenAxis(renderState: ItemStackRenderState, poseStack: PoseStack) {
        val box = renderState.modelBoundingBox
        val spanX = box.maxX - box.minX
        val spanY = box.maxY - box.minY
        val spanZ = box.maxZ - box.minZ
        val minX: Float
        val maxX: Float
        val minY: Float
        val maxY: Float
        val midZ: Float
        if (spanX + spanY + spanZ > 0.02) {
            minX = box.minX.toFloat()
            maxX = box.maxX.toFloat()
            minY = box.minY.toFloat()
            maxY = box.maxY.toFloat()
            midZ = ((box.minZ + box.maxZ) * 0.5).toFloat()
        } else {
            minX = -0.38f
            maxX = 0.38f
            minY = -0.38f
            maxY = 0.38f
            midZ = 0.0f
        }

        // In MC 26.3 renderItemInHand, modelView = viewRot and poseStack begins with viewRot^-1.
        scratchMvp.set(cachedHudProj).mul(cachedViewRot).mul(poseStack.last().pose())

        // Project all 8 AABB corners and pick the longest 2D screen-space diagonal
        // (robust across left/right hand, XY/YZ/XZ 3D custom sword models, and display transforms).
        val minZ: Float
        val maxZ: Float
        if (spanX + spanY + spanZ > 0.02) {
            minZ = box.minZ.toFloat()
            maxZ = box.maxZ.toFloat()
        } else {
            minZ = midZ
            maxZ = midZ
        }
        var validCount = 0
        for (i in 0 until 8) {
            val px = if ((i and 1) == 0) minX else maxX
            val py = if ((i and 2) == 0) minY else maxY
            val pz = if ((i and 4) == 0) minZ else maxZ
            scratchClip.set(px, py, pz, 1.0f).mul(scratchMvp)
            val w = scratchClip.w
            if (w <= 1e-4f) continue
            cornerU[validCount] = (scratchClip.x / w) * 0.5f + 0.5f
            cornerV[validCount] = (scratchClip.y / w) * 0.5f + 0.5f
            validCount++
        }
        if (validCount < 2) {
            return
        }

        var bestDistSq = -1f
        var hu = cornerU[0]
        var hv = cornerV[0]
        var tu = cornerU[1]
        var tv = cornerV[1]
        for (i in 0 until validCount) {
            for (j in i + 1 until validCount) {
                val du = cornerU[j] - cornerU[i]
                val dv = cornerV[j] - cornerV[i]
                val dSq = du * du + dv * dv
                if (dSq > bestDistSq) {
                    bestDistSq = dSq
                    hu = cornerU[i]
                    hv = cornerV[i]
                    tu = cornerU[j]
                    tv = cornerV[j]
                }
            }
        }

        // Preserve consistent hilt->tip orientation across frames during rapid downward swings
        if (hasPrevBladePose) {
            val dot = (tu - hu) * (prevTipU - prevHiltU) + (tv - hv) * (prevTipV - prevHiltV)
            if (dot < 0f) {
                val su = hu; val sv = hv
                hu = tu; hv = tv
                tu = su; tv = sv
            }
        } else if (tv < hv) {
            val su = hu; val sv = hv
            hu = tu; hv = tv
            tu = su; tv = sv
        }

        if (hypot(tu - hu, tv - hv) < 0.02f) {
            return
        }

        hiltU = hu
        hiltV = hv
        tipU = tu
        tipV = tv
        hasBladePose = true
    }

    private fun discardQueued() {
        if (queuedItemCount > 0) {
            itemStorage = SubmitNodeStorage()
            queuedItemCount = 0
        }
        if (queuedSwordCount > 0) {
            swordStorage = SubmitNodeStorage()
            queuedSwordCount = 0
        }
    }

    private fun ensureBlurRing() {
        if (blurRing == null) {
            blurRing = ClientUniformDefine.ICE_VAPOR_BLUR.createRingBuffer(Supplier { "$LABEL Blur UBO" })
        }
    }

    private fun ensureMainRing() {
        if (mainRing == null) {
            mainRing = ClientUniformDefine.ICE_VAPOR_BLADE.createRingBuffer(Supplier { "$LABEL Main UBO" })
        }
    }
}
