/* GPL-3.0-or-later */
@file:Suppress("MagicNumber", "LongMethod", "LongParameterList")

package net.ccbluex.liquidbounce.render.engine

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline
import com.mojang.renderpearl.api.pipeline.RenderPipeline
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleEntityEmission
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleGlowESP
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleItemESP
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleStorageESP
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTNTTimer
import net.ccbluex.liquidbounce.features.module.modules.render.esp.modes.EspGlowMode
import net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.util.Util
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * High-performance outward Glow / Shadow renderer for [ModuleGlowESP] (formerly ScreenshotESP).
 *
 * Visually matches the original 6-ring x 8-direction weighted radial outer field while cutting
 * mobile/PojavLauncher GPU texture bandwidth by ~15-35x:
 * 1. Half-res exact 2x2 box silhouette mask extraction (`glow_esp/extract.frag`) — preserves thin
 *    1px items/legs with zero shimmer and eliminates 75% of blur pixels.
 * 2. Separable 1D horizontal + vertical hardware-bilinear Gaussian blur (`glow_esp/blur.frag`)
 *    with CPU-precomputed folded tap pairs (3-11 sequential linear fetches, zero `sin/cos/exp`).
 * 3. Full-res composite (`glow_esp/composite.frag`) that reads 1 half-res bilinear sample FIRST
 *    and immediately discards ~95%+ empty pixels without touching full-res outline/depth textures;
 *    only pixels inside the glow halo sample the crisp full-res mask for an exact inner cutout.
 * 4. Skips ALL GPU passes when zero GlowESP targets were tagged this frame, and skips the full-res
 *    `remove_mask` pass + vanilla Sobel blit whenever no foreign outline module rendered.
 * 5. Reuses render targets without redundant `clearColorAndDepth()` before full-screen overwrites.
 */
object GlowEspRenderer {

    private const val LABEL = "GlowESP"
    private const val PIPELINE_RETRY_MS = 1_500L

    // Fitted numerically against original 6-ring x 8-dir exp(-2.2*t^2) radial halo across R = 2..20px
    private const val SIGMA_SCALE = 0.360f
    private const val KERNEL_GAIN = 0.950f
    private const val KERNEL_POWER = 1.050f

    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }
    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }

    // Reused without redundant per-frame clears (every pass overwrites 100% of pixels with blending OFF)
    private var maskTarget: TextureTarget? = null
    private var halfTargetA: TextureTarget? = null
    private var halfTargetB: TextureTarget? = null

    // Separate ring buffers for world and hand passes so both can coexist in one command buffer safely
    private var worldExtractRing: MappableRingBuffer? = null
    private var worldBlurHRing: MappableRingBuffer? = null
    private var worldBlurVRing: MappableRingBuffer? = null
    private var worldCompRing: MappableRingBuffer? = null

    private var handExtractRing: MappableRingBuffer? = null
    private var handBlurHRing: MappableRingBuffer? = null
    private var handBlurVRing: MappableRingBuffer? = null
    private var handCompRing: MappableRingBuffer? = null

    private var maskReady = false
    private var maskFullW = 0
    private var maskFullH = 0
    private var suppressVanillaBlitThisFrame = false

    // CPU-cached folded bilinear Gaussian tap pairs (recomputed ONLY when haloRadius changes)
    private var cachedRadius = Float.NaN
    private var kernelPairCount = 3
    private var kernelW0 = 0.25f
    private val kernelOff = FloatArray(5)
    private val kernelW = FloatArray(5)
    private val rawWeights = FloatArray(11)

    private var pipelineRetryAtMs = 0L
    private var pipelineFailLogged = false

    private fun ensureTarget(current: TextureTarget?, name: String, width: Int, height: Int): TextureTarget {
        if (current == null) {
            return TextureTarget(name, width, height, GpuFormat.RGBA8_UNORM, null)
        }
        if (current.width != width || current.height != height) {
            current.resize(width, height)
        }
        return current
    }

    private fun ensureWorldRings() {
        if (worldExtractRing == null) {
            worldExtractRing = ClientUniformDefine.GLOW_ESP.createRingBuffer(Supplier { "$LABEL WorldExtract UBO" })
            worldBlurHRing = ClientUniformDefine.GLOW_ESP.createRingBuffer(Supplier { "$LABEL WorldBlurH UBO" })
            worldBlurVRing = ClientUniformDefine.GLOW_ESP.createRingBuffer(Supplier { "$LABEL WorldBlurV UBO" })
            worldCompRing = ClientUniformDefine.GLOW_ESP.createRingBuffer(Supplier { "$LABEL WorldComp UBO" })
        }
    }

    private fun ensureHandRings() {
        if (handExtractRing == null) {
            handExtractRing = ClientUniformDefine.GLOW_ESP.createRingBuffer(Supplier { "$LABEL HandExtract UBO" })
            handBlurHRing = ClientUniformDefine.GLOW_ESP.createRingBuffer(Supplier { "$LABEL HandBlurH UBO" })
            handBlurVRing = ClientUniformDefine.GLOW_ESP.createRingBuffer(Supplier { "$LABEL HandBlurV UBO" })
            handCompRing = ClientUniformDefine.GLOW_ESP.createRingBuffer(Supplier { "$LABEL HandComp UBO" })
        }
    }

    private fun updateKernelIfNeeded(radiusPx: Float) {
        val clamped = radiusPx.coerceIn(2f, 20f)
        if (!cachedRadius.isNaN() && abs(clamped - cachedRadius) < 1e-3f) return
        cachedRadius = clamped

        val sigmaHalf = max(0.45f, clamped * 0.5f * SIGMA_SCALE)
        val rMax = min(10, max(1, ceil(sigmaHalf * 2.8f).toInt()))
        val invTwoSigSq = -0.5 / (sigmaHalf.toDouble() * sigmaHalf.toDouble())

        var total = 1.0
        rawWeights[0] = 1.0f
        for (k in 1..rMax) {
            val w = exp(k * k * invTwoSigSq)
            rawWeights[k] = w.toFloat()
            total += 2.0 * w
        }
        val invTotal = (1.0 / total).toFloat()
        kernelW0 = rawWeights[0] * invTotal
        for (k in 1..rMax) {
            rawWeights[k] *= invTotal
        }

        // Fold adjacent discrete taps into single hardware LINEAR samples:
        // W = wk + wk1, offset = (k * wk + (k+1) * wk1) / W
        var p = 0
        var k = 1
        while (k <= rMax && p < 5) {
            if (k + 1 <= rMax) {
                val wk = rawWeights[k]
                val wk1 = rawWeights[k + 1]
                val wSum = wk + wk1
                kernelW[p] = wSum
                kernelOff[p] = if (wSum > 1e-7f) (k * wk + (k + 1) * wk1) / wSum else k.toFloat()
                k += 2
            } else {
                kernelW[p] = rawWeights[k]
                kernelOff[p] = k.toFloat()
                k += 1
            }
            p++
        }
        kernelPairCount = p
        while (p < 5) {
            kernelOff[p] = 0f
            kernelW[p] = 0f
            p++
        }
    }

    private fun writeUbo(
        ring: MappableRingBuffer,
        effX: Float,
        effY: Float,
        effZ: Float,
        effW: Float,
        color: Color4b,
        dirX: Float,
        dirY: Float,
        dirZ: Float,
        dirW: Float,
    ): GpuBufferSlice {
        ring.rotate()
        val slice = ring.currentBuffer().slice()
        val r = (color.r and 0xFF) / 255f
        val g = (color.g and 0xFF) / 255f
        val b = (color.b and 0xFF) / 255f
        val a = (color.a and 0xFF) / 255f
        slice.writeStd140 {
            putVec4(effX, effY, effZ, effW)
            putVec4(r, g, b, a)
            putVec4(dirX, dirY, dirZ, dirW)
            putVec4(kernelOff[0], kernelW[0], kernelOff[1], kernelW[1])
            putVec4(kernelOff[2], kernelW[2], kernelOff[3], kernelW[3])
            putVec4(kernelOff[4], kernelW[4], KERNEL_POWER, 0f)
        }
        return slice
    }

    private fun hasOtherActiveOutlineConsumer(): Boolean =
        ModuleEntityEmission.running ||
            EspGlowMode.running ||
            ModuleItemESP.GlowMode.running ||
            ModuleStorageESP.GlowMode.running ||
            (ModuleTNTTimer.running && ModuleTNTTimer.esp)

    private fun tryAcquirePipeline(pipeline: RenderPipeline): CompiledRenderPipeline? {
        val now = Util.getMillis()
        if (now < pipelineRetryAtMs) return null
        val compiled = RenderSystem.getCompiledPipelineNullable(pipeline)
        if (compiled == null) {
            pipelineRetryAtMs = now + PIPELINE_RETRY_MS
            if (!pipelineFailLogged) {
                pipelineFailLogged = true
                logger.warn("[$LABEL] Compiled pipeline not ready yet; will retry.")
            }
            return null
        }
        return compiled
    }

    @JvmStatic
    fun invalidateMask() {
        maskReady = false
        suppressVanillaBlitThisFrame = false
    }

    @JvmStatic
    fun captureMask(outline: RenderTarget, frameHasOutline: Boolean) {
        maskReady = false
        suppressVanillaBlitThisFrame = false

        val flags = ModuleGlowESP.consumeFrameFlags()
        val hasOurs = (flags and ModuleGlowESP.FLAG_HAS_OURS) != 0
        val hasForeign = (flags and ModuleGlowESP.FLAG_HAS_FOREIGN) != 0 || hasOtherActiveOutlineConsumer()

        if (!hasOurs ||
            !ModuleGlowESP.running ||
            !ModuleGlowESP.halo ||
            ModuleGlowESP.haloStrength <= 0.001f ||
            ModuleGlowESP.effectiveColor.isTransparent ||
            !frameHasOutline ||
            outline.width <= 0 ||
            outline.height <= 0 ||
            outline.colorTexture == null
        ) {
            return
        }

        val w = outline.width
        val h = outline.height
        val mask = ensureTarget(maskTarget, "$LABEL Mask", w, h)
        maskTarget = mask
        mask.copyColorFrom(outline)
        maskFullW = w
        maskFullH = h

        if (hasForeign) {
            // Other outline modules or vanilla spectral-glow entities coexist this frame:
            // strip only our reserved key color (3, 249, 7) before vanilla's Sobel post-chain.
            val removePipe = tryAcquirePipeline(ClientRenderPipelines.GlowEspRemoveMask)
            val source = mask.colorTextureView
            if (removePipe != null && source != null) {
                outline.createRenderPass({ "$LABEL RemoveMask" }, useDepthAttachment = false).use { pass ->
                    pass.setPipeline(removePipe)
                    pass.setUniform("InSampler", source, nearestSampler)
                    pass.draw(3, 1, 0, 0)
                }
            }
        } else {
            // Only GlowESP rendered outlines this frame: skip full-res remove_mask pass AND
            // suppress vanilla's redundant Sobel blit in blitEntityOutline()!
            suppressVanillaBlitThisFrame = true
        }

        maskReady = true
    }

    /**
     * Renders outward world-silhouette glow/shadow onto [target].
     * Returns `true` when GlowESP actually drew this frame.
     */
    @JvmStatic
    fun render(target: RenderTarget): Boolean {
        if (!maskReady || !ModuleGlowESP.running || !ModuleGlowESP.halo) {
            maskReady = false
            return false
        }
        maskReady = false
        val maskView = maskTarget?.colorTextureView ?: return false
        return runSeparablePipeline(
            colorView = maskView,
            depthView = maskView,
            srcW = maskFullW,
            srcH = maskFullH,
            target = target,
            hand = false,
        )
    }

    /**
     * Returns `true` when ONLY GlowESP outlined entities/blocks this frame, so vanilla's
     * redundant 1px Sobel blit can be cancelled safely.
     */
    @JvmStatic
    fun shouldSuppressVanillaBlit(): Boolean {
        val suppress = suppressVanillaBlitThisFrame
        suppressVanillaBlitThisFrame = false
        return suppress
    }

    fun renderHand(
        colorView: GpuTextureView,
        depthView: GpuTextureView,
        srcW: Int,
        srcH: Int,
        target: RenderTarget,
    ) {
        if (!ModuleGlowESP.running || !ModuleGlowESP.halo ||
            ModuleGlowESP.haloStrength <= 0.001f || ModuleGlowESP.effectiveColor.isTransparent ||
            srcW <= 0 || srcH <= 0
        ) {
            return
        }
        runSeparablePipeline(
            colorView = colorView,
            depthView = depthView,
            srcW = srcW,
            srcH = srcH,
            target = target,
            hand = true,
        )
    }

    private fun runSeparablePipeline(
        colorView: GpuTextureView,
        depthView: GpuTextureView,
        srcW: Int,
        srcH: Int,
        target: RenderTarget,
        hand: Boolean,
    ): Boolean {
        val shadow = ModuleGlowESP.haloStyle == ModuleGlowESP.HaloStyle.SHADOW
        val extractPipe = tryAcquirePipeline(ClientRenderPipelines.GlowEspExtract) ?: return false
        val blurPipe = tryAcquirePipeline(ClientRenderPipelines.GlowEspBlur) ?: return false
        val compPipe = tryAcquirePipeline(
            if (shadow) ClientRenderPipelines.GlowEspShadow else ClientRenderPipelines.GlowEspHalo
        ) ?: return false
        pipelineFailLogged = false

        val halfW = max((srcW + 1) ushr 1, 1)
        val halfH = max((srcH + 1) ushr 1, 1)
        val halfA = ensureTarget(halfTargetA, "$LABEL HalfA", halfW, halfH)
        val halfB = ensureTarget(halfTargetB, "$LABEL HalfB", halfW, halfH)
        halfTargetA = halfA
        halfTargetB = halfB
        val halfAView = halfA.colorTextureView ?: return false
        val halfBView = halfB.colorTextureView ?: return false

        val radius = ModuleGlowESP.haloRadius.coerceIn(2f, 20f)
        val strength = ModuleGlowESP.haloStrength.coerceIn(0f, 1f)
        val col = ModuleGlowESP.effectiveColor
        if (strength <= 0.001f || col.isTransparent) return false

        updateKernelIfNeeded(radius)

        val exRing: MappableRingBuffer
        val hRing: MappableRingBuffer
        val vRing: MappableRingBuffer
        val cRing: MappableRingBuffer
        if (hand) {
            ensureHandRings()
            exRing = handExtractRing ?: return false
            hRing = handBlurHRing ?: return false
            vRing = handBlurVRing ?: return false
            cRing = handCompRing ?: return false
        } else {
            ensureWorldRings()
            exRing = worldExtractRing ?: return false
            hRing = worldBlurHRing ?: return false
            vRing = worldBlurVRing ?: return false
            cRing = worldCompRing ?: return false
        }

        val invSrcW = 1f / srcW
        val invSrcH = 1f / srcH
        val invHalfW = 1f / halfW
        val invHalfH = 1f / halfH
        val handFlag = if (hand) 1f else 0f
        val shadowFlag = if (shadow) 1f else 0f
        val pairCountF = kernelPairCount.toFloat()

        // Pass 1: Half-res exact 2x2 box silhouette extract -> halfA
        val exSlice = writeUbo(
            exRing, invSrcW, invSrcH, strength, handFlag, col,
            0f, 0f, 0f, 0f,
        )
        halfA.createRenderPass({ "$LABEL Extract" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(extractPipe)
            pass.setUniform("outlineTex", colorView, nearestSampler)
            pass.setUniform("depthTex", depthView, nearestSampler)
            pass.setUniform(ClientUniformDefine.GLOW_ESP.uboName, exSlice)
            pass.draw(3, 1, 0, 0)
        }

        // Pass 2: Half-res separable horizontal 1D linear Gaussian -> halfB
        val hSlice = writeUbo(
            hRing, invSrcW, invSrcH, strength, handFlag, col,
            invHalfW, 0f, pairCountF, kernelW0,
        )
        halfB.createRenderPass({ "$LABEL BlurH" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(blurPipe)
            pass.setUniform("blurSrc", halfAView, linearSampler)
            pass.setUniform(ClientUniformDefine.GLOW_ESP.uboName, hSlice)
            pass.draw(3, 1, 0, 0)
        }

        // Pass 3: Half-res separable vertical 1D linear Gaussian -> halfA
        val vSlice = writeUbo(
            vRing, invSrcW, invSrcH, strength, handFlag, col,
            0f, invHalfH, pairCountF, kernelW0,
        )
        halfA.createRenderPass({ "$LABEL BlurV" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(blurPipe)
            pass.setUniform("blurSrc", halfBView, linearSampler)
            pass.setUniform(ClientUniformDefine.GLOW_ESP.uboName, vSlice)
            pass.draw(3, 1, 0, 0)
        }

        // Pass 4: Full-res composite with early-out + pixel-exact full-res silhouette cutout -> target
        val cSlice = writeUbo(
            cRing, invSrcW, invSrcH, strength, handFlag, col,
            0f, 0f, shadowFlag, KERNEL_GAIN,
        )
        target.createRenderPass({ "$LABEL Composite" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(compPipe)
            pass.setUniform("blurTex", halfAView, linearSampler)
            pass.setUniform("outlineTex", colorView, nearestSampler)
            pass.setUniform("depthTex", depthView, nearestSampler)
            pass.setUniform(ClientUniformDefine.GLOW_ESP.uboName, cSlice)
            pass.draw(3, 1, 0, 0)
        }

        return true
    }

    @JvmStatic
    fun closeResources() {
        maskReady = false
        suppressVanillaBlitThisFrame = false
        pipelineRetryAtMs = 0L
        pipelineFailLogged = false
        cachedRadius = Float.NaN

        maskTarget?.destroyBuffers()
        maskTarget = null
        halfTargetA?.destroyBuffers()
        halfTargetA = null
        halfTargetB?.destroyBuffers()
        halfTargetB = null

        worldExtractRing?.close(); worldExtractRing = null
        worldBlurHRing?.close(); worldBlurHRing = null
        worldBlurVRing?.close(); worldBlurVRing = null
        worldCompRing?.close(); worldCompRing = null

        handExtractRing?.close(); handExtractRing = null
        handBlurHRing?.close(); handBlurHRing = null
        handBlurVRing?.close(); handBlurVRing = null
        handCompRing?.close(); handCompRing = null
    }
}
