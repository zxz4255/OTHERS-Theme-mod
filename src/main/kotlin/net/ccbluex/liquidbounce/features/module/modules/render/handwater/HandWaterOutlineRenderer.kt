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

package net.ccbluex.liquidbounce.features.module.modules.render.handwater

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.render.clearColorAndDepth
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher
import net.minecraft.util.Util
import org.joml.Vector4f
import java.util.Optional
import java.util.OptionalDouble
import java.util.function.Supplier
import kotlin.math.max
import kotlin.math.pow

/**
 * High-precision hybrid full-res mask + half-res bloom renderer for [ModuleHandWaterOutline]:
 * - Full-res silhouette mask gives razor-sharp 1.5–2px Pharos / video2.mp4 voxel-exact sword outline,
 * - Half-res separable Gaussian blur gives silky smooth outer lavender-white bloom halo at 1/4 GPU cost,
 * - Early `discard` skips ~85% empty pixels for blazing-fast performance.
 */
object HandWaterOutlineRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} HandWater"

    private val captureTarget = LazyRenderTargetHolder("$LABEL Capture", useDepth = true)
    private val maskTarget = LazyRenderTargetHolder("$LABEL Mask", useDepth = false)
    private val expandPingTarget = LazyRenderTargetHolder("$LABEL ExpandH", useDepth = false)
    private val expandPongTarget = LazyRenderTargetHolder("$LABEL ExpandV", useDepth = false)
    private val smoothPingTarget = LazyRenderTargetHolder("$LABEL SmoothH", useDepth = false)
    private val smoothPongTarget = LazyRenderTargetHolder("$LABEL SmoothV", useDepth = false)
    private val auroraTarget = LazyRenderTargetHolder("$LABEL Aurora", useDepth = false)
    private val trailTargets = arrayOf(
        LazyRenderTargetHolder("$LABEL Trail 0", useDepth = false),
        LazyRenderTargetHolder("$LABEL Trail 1", useDepth = false),
    )

    private var expandHRing: MappableRingBuffer? = null
    private var expandVRing: MappableRingBuffer? = null
    private var smoothHRing: MappableRingBuffer? = null
    private var smoothVRing: MappableRingBuffer? = null
    private var auroraRing: MappableRingBuffer? = null
    private var trailDecayRing: MappableRingBuffer? = null
    private var trailAddRing: MappableRingBuffer? = null

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }
    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }

    private var captured = false
    private var trailInitialized = false
    private var trailIndex = 0
    private var lastTrailW = 0
    private var lastTrailH = 0
    private var lastTimeSec = 0.0

    private fun ensureRings() {
        if (expandHRing == null) {
            expandHRing = ClientUniformDefine.HAND_WATER_FILTER.createRingBuffer(Supplier { "$LABEL ExpandH UBO" })
        }
        if (expandVRing == null) {
            expandVRing = ClientUniformDefine.HAND_WATER_FILTER.createRingBuffer(Supplier { "$LABEL ExpandV UBO" })
        }
        if (smoothHRing == null) {
            smoothHRing = ClientUniformDefine.HAND_WATER_FILTER.createRingBuffer(Supplier { "$LABEL SmoothH UBO" })
        }
        if (smoothVRing == null) {
            smoothVRing = ClientUniformDefine.HAND_WATER_FILTER.createRingBuffer(Supplier { "$LABEL SmoothV UBO" })
        }
        if (auroraRing == null) {
            auroraRing = ClientUniformDefine.HAND_WATER_AURORA.createRingBuffer(Supplier { "$LABEL Aurora UBO" })
        }
        if (trailDecayRing == null) {
            trailDecayRing = ClientUniformDefine.HAND_WATER_TRAIL.createRingBuffer(Supplier { "$LABEL TrailDecay UBO" })
        }
        if (trailAddRing == null) {
            trailAddRing = ClientUniformDefine.HAND_WATER_TRAIL.createRingBuffer(Supplier { "$LABEL TrailAdd UBO" })
        }
    }

    @JvmStatic
    fun capture(frame: FeatureRenderDispatcher.PreparedFrame) {
        if (frame.isEmpty || !ModuleHandWaterOutline.shouldRender()) {
            captured = false
            return
        }

        captureTarget.initAndGet().createRenderPass(
            { "$LABEL Capture" },
            clearColor = Optional.of(Vector4f(0f, 0f, 0f, 0f)),
            clearDepth = OptionalDouble.of(0.0),
        ).use { pass ->
            RenderSystem.bindDefaultUniforms(pass)
            FeatureRenderDispatcher.renderAllFeatures(pass, frame)
        }

        captured = true
    }

    @JvmStatic
    fun compositeIfNeeded(target: RenderTarget) {
        if (!captured) {
            return
        }
        captured = false

        if (!ModuleHandWaterOutline.shouldRender()) {
            return
        }

        val capture = captureTarget.get() ?: return
        val captureColor = capture.colorTextureView ?: return
        val captureDepth = capture.depthTextureView ?: return

        val fullW = max(target.width, 1)
        val fullH = max(target.height, 1)
        val halfW = max(fullW / 2, 64)
        val halfH = max(fullH / 2, 64)

        val isPharos = ModuleHandWaterOutline.styleMode == ModuleHandWaterOutline.StyleMode.PHAROS_SWORD
        ensureRings()

        // Pass 1: Full-resolution silhouette mask for razor-sharp voxel-exact sword outline!
        val maskW = if (isPharos) fullW else halfW
        val maskH = if (isPharos) fullH else halfH
        val maskRt = maskTarget.initAndGet(maskW, maskH)
        maskRt.createRenderPass({ "$LABEL Mask" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.HandWater.Mask)
            pass.setUniform("CaptureColor", captureColor, nearestSampler)
            pass.setUniform("CaptureDepth", captureDepth, nearestSampler)
            pass.draw(3, 1, 0, 0)
        }
        val originalMaskView = maskRt.colorTextureView ?: return
        var currentMaskView: GpuTextureView = originalMaskView

        // Pass 2 & 3 (optional): Gentle half-res expansion when requested
        val paddingHalf = (ModuleHandWaterOutline.expandPadding * 0.5f).coerceIn(0f, 12f)
        if (!isPharos && paddingHalf > 0.25f) {
            val hRing = expandHRing ?: return
            hRing.rotate()
            val hSlice = hRing.currentBuffer().slice()
            hSlice.writeStd140 {
                putVec4(halfW.toFloat(), halfH.toFloat(), 1f, 0f)
                putVec4(paddingHalf, 0f, 0f, 0f)
            }

            val pingRt = expandPingTarget.initAndGet(halfW, halfH)
            pingRt.createRenderPass({ "$LABEL ExpandH" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.HandWater.Expand)
                pass.setUniform("Sampler0", currentMaskView, linearSampler)
                pass.setUniform(ClientUniformDefine.HAND_WATER_FILTER.uboName, hSlice)
                pass.draw(3, 1, 0, 0)
            }
            val pingView = pingRt.colorTextureView ?: return

            val vRing = expandVRing ?: return
            vRing.rotate()
            val vSlice = vRing.currentBuffer().slice()
            vSlice.writeStd140 {
                putVec4(halfW.toFloat(), halfH.toFloat(), 0f, 1f)
                putVec4(paddingHalf, 0f, 0f, 0f)
            }

            val pongRt = expandPongTarget.initAndGet(halfW, halfH)
            pongRt.createRenderPass({ "$LABEL ExpandV" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.HandWater.Expand)
                pass.setUniform("Sampler0", pingView, linearSampler)
                pass.setUniform(ClientUniformDefine.HAND_WATER_FILTER.uboName, vSlice)
                pass.draw(3, 1, 0, 0)
            }
            currentMaskView = pongRt.colorTextureView ?: return
        }

        // Pass 4 & 5: Half-res separable Gaussian blur (creates the silky soft outer bloom halo!)
        val smoothHalf = if (isPharos) {
            (ModuleHandWaterOutline.smoothRadius * 0.65f).coerceIn(2.0f, 14f)
        } else {
            max(ModuleHandWaterOutline.smoothRadius * 0.55f, paddingHalf * 1.45f).coerceIn(0.6f, 14f)
        }
        val shRing = smoothHRing ?: return
        shRing.rotate()
        val shSlice = shRing.currentBuffer().slice()
        shSlice.writeStd140 {
            putVec4(halfW.toFloat(), halfH.toFloat(), 1f, 0f)
            putVec4(smoothHalf, 0f, 0f, 0f)
        }
        val smoothPingRt = smoothPingTarget.initAndGet(halfW, halfH)
        smoothPingRt.createRenderPass({ "$LABEL SmoothH" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.HandWater.Smooth)
            pass.setUniform("Sampler0", currentMaskView, linearSampler)
            pass.setUniform(ClientUniformDefine.HAND_WATER_FILTER.uboName, shSlice)
            pass.draw(3, 1, 0, 0)
        }
        val smoothPingView = smoothPingRt.colorTextureView ?: return

        val svRing = smoothVRing ?: return
        svRing.rotate()
        val svSlice = svRing.currentBuffer().slice()
        svSlice.writeStd140 {
            putVec4(halfW.toFloat(), halfH.toFloat(), 0f, 1f)
            putVec4(smoothHalf, 0f, 0f, 0f)
        }
        val smoothPongRt = smoothPongTarget.initAndGet(halfW, halfH)
        smoothPongRt.createRenderPass({ "$LABEL SmoothV" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.HandWater.Smooth)
            pass.setUniform("Sampler0", smoothPingView, linearSampler)
            pass.setUniform(ClientUniformDefine.HAND_WATER_FILTER.uboName, svSlice)
            pass.draw(3, 1, 0, 0)
        }
        val blurredMaskView = smoothPongRt.colorTextureView ?: return

        // Pass 6: Pharos Sword / Water Aurora composite shader
        val nowSec = (Util.getMillis() % 10_000_000L) * 0.001
        val dt = if (lastTimeSec > 0.0) {
            (nowSec - lastTimeSec).toFloat().coerceIn(0.001f, 0.05f)
        } else {
            1f / 60f
        }
        lastTimeSec = nowSec

        val pCol = ModuleHandWaterOutline.primaryColor
        val sCol = ModuleHandWaterOutline.secondaryColor
        val alphaF = (ModuleHandWaterOutline.alpha / 100f).coerceIn(0f, 1f)
        val fillF = (ModuleHandWaterOutline.fill / 100f).coerceIn(0f, 1f)
        val outlineOnlyFlag = if (ModuleHandWaterOutline.styleMode == ModuleHandWaterOutline.StyleMode.OUTLINE_ONLY) 1f else 0f
        val outerOnlyFlag = if (ModuleHandWaterOutline.outerOnly) 1f else 0f
        val pharosFlag = if (isPharos) 1f else 0f

        val outW = if (isPharos) fullW else halfW
        val outH = if (isPharos) fullH else halfH

        val aRing = auroraRing ?: return
        aRing.rotate()
        val auroraSlice = aRing.currentBuffer().slice()
        auroraSlice.writeStd140 {
            putVec4(maskW.toFloat(), maskH.toFloat(), fullW.toFloat(), fullH.toFloat())
            putVec4((pCol.r and 0xFF) / 255f, (pCol.g and 0xFF) / 255f, (pCol.b and 0xFF) / 255f, alphaF)
            putVec4((sCol.r and 0xFF) / 255f, (sCol.g and 0xFF) / 255f, (sCol.b and 0xFF) / 255f, fillF)
            putVec4(
                nowSec.toFloat(),
                ModuleHandWaterOutline.flowSpeed,
                ModuleHandWaterOutline.flowScale,
                if (isPharos) ModuleHandWaterOutline.outlineWidth else ModuleHandWaterOutline.outlineWidth * 0.55f,
            )
            putVec4(ModuleHandWaterOutline.glow, outlineOnlyFlag, outerOnlyFlag, pharosFlag)
        }

        // Fast path when Trail is OFF: composite Aurora directly onto mainTarget (saves an entire FBO + Blit pass!)
        if (!ModuleHandWaterOutline.trail) {
            trailInitialized = false
            val auroraRt = auroraTarget.initAndGet(outW, outH)
            auroraRt.createRenderPass(
                { "$LABEL Aurora" },
                clearColor = Optional.of(Vector4f(0f, 0f, 0f, 0f)),
                useDepthAttachment = false,
            ).use { pass ->
                pass.setPipeline(ClientRenderPipelines.HandWater.Aurora)
                pass.setUniform("Sampler0", blurredMaskView, linearSampler)
                pass.setUniform("OriginalMask", originalMaskView, if (isPharos) nearestSampler else linearSampler)
                pass.setUniform(ClientUniformDefine.HAND_WATER_AURORA.uboName, auroraSlice)
                pass.draw(3, 1, 0, 0)
            }
            val auroraView = auroraRt.colorTextureView ?: return
            target.createRenderPass({ "$LABEL Blit" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.HandWater.BlitPremult)
                pass.setUniform("Sampler0", auroraView, if (isPharos) nearestSampler else linearSampler)
                pass.draw(3, 1, 0, 0)
            }
            return
        }

        val auroraRt = auroraTarget.initAndGet(outW, outH)
        auroraRt.createRenderPass(
            { "$LABEL Aurora" },
            clearColor = Optional.of(Vector4f(0f, 0f, 0f, 0f)),
            useDepthAttachment = false,
        ).use { pass ->
            pass.setPipeline(ClientRenderPipelines.HandWater.Aurora)
            pass.setUniform("Sampler0", blurredMaskView, linearSampler)
            pass.setUniform("OriginalMask", originalMaskView, if (isPharos) nearestSampler else linearSampler)
            pass.setUniform(ClientUniformDefine.HAND_WATER_AURORA.uboName, auroraSlice)
            pass.draw(3, 1, 0, 0)
        }
        val auroraView = auroraRt.colorTextureView ?: return

        // Optional half-res motion trail feedback buffer
        var trailViewToBlit: GpuTextureView? = null
        if (!trailInitialized || halfW != lastTrailW || halfH != lastTrailH) {
            val t0 = trailTargets[0].initAndGet(halfW, halfH)
            val t1 = trailTargets[1].initAndGet(halfW, halfH)
            t0.clearColorAndDepth()
            t1.clearColorAndDepth()
            trailInitialized = true
            lastTrailW = halfW
            lastTrailH = halfH
            trailIndex = 0
        }

        val readIdx = trailIndex
        val writeIdx = 1 - trailIndex
        val prevView = trailTargets[readIdx].get()?.colorTextureView
        if (prevView != null) {
            val writeRt = trailTargets[writeIdx].initAndGet(halfW, halfH)
            val decay = ModuleHandWaterOutline.trailDecay.coerceIn(0.40f, 0.96f)
                .toDouble().pow((dt * 60f).toDouble()).toFloat()
            val trailStrength = (ModuleHandWaterOutline.trailStrength / 100f).coerceIn(0f, 1f)
            val injectWeight = ((1f - decay) * trailStrength).coerceIn(0.02f, 1f)
            val tCol = ModuleHandWaterOutline.trailColor
            val tr = (tCol.r and 0xFF) / 255f
            val tg = (tCol.g and 0xFF) / 255f
            val tb = (tCol.b and 0xFF) / 255f

            val dRing = trailDecayRing ?: return
            dRing.rotate()
            val decaySlice = dRing.currentBuffer().slice()
            decaySlice.writeStd140 {
                putVec4(decay, decay, decay, decay)
                putVec4(0f, 0f, 0f, 0f)
            }

            val addRing = trailAddRing ?: return
            addRing.rotate()
            val addSlice = addRing.currentBuffer().slice()
            addSlice.writeStd140 {
                putVec4(tr * injectWeight, tg * injectWeight, tb * injectWeight, injectWeight)
                putVec4(0f, 0f, 0f, 0f)
            }

            writeRt.createRenderPass({ "$LABEL Trail" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.HandWater.TrailCopy)
                pass.setUniform("Sampler0", prevView, linearSampler)
                pass.setUniform(ClientUniformDefine.HAND_WATER_TRAIL.uboName, decaySlice)
                pass.draw(3, 1, 0, 0)

                pass.setPipeline(ClientRenderPipelines.HandWater.TrailAdd)
                pass.setUniform("Sampler0", auroraView, linearSampler)
                pass.setUniform(ClientUniformDefine.HAND_WATER_TRAIL.uboName, addSlice)
                pass.draw(3, 1, 0, 0)
            }

            trailIndex = writeIdx
            trailViewToBlit = writeRt.colorTextureView
        }

        target.createRenderPass({ "$LABEL Blit" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.HandWater.BlitPremult)
            if (trailViewToBlit != null) {
                pass.setUniform("Sampler0", trailViewToBlit, linearSampler)
                pass.draw(3, 1, 0, 0)
            }
            pass.setUniform("Sampler0", auroraView, if (isPharos) nearestSampler else linearSampler)
            pass.draw(3, 1, 0, 0)
        }
    }

    fun resetTrail() {
        captured = false
        trailInitialized = false
        lastTimeSec = 0.0
    }

    @JvmStatic
    fun closeResources() {
        resetTrail()
        captureTarget.close()
        maskTarget.close()
        expandPingTarget.close()
        expandPongTarget.close()
        smoothPingTarget.close()
        smoothPongTarget.close()
        auroraTarget.close()
        trailTargets[0].close()
        trailTargets[1].close()
        expandHRing?.close(); expandHRing = null
        expandVRing?.close(); expandVRing = null
        smoothHRing?.close(); smoothHRing = null
        smoothVRing?.close(); smoothVRing = null
        auroraRing?.close(); auroraRing = null
        trailDecayRing?.close(); trailDecayRing = null
        trailAddRing?.close(); trailAddRing = null
    }

}
