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
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.util.Util
import java.util.function.Supplier
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Dual-scale separable hardware-bilinear Gaussian bloom + true-color self-illumination renderer
 * for [ModuleEntityEmission].
 *
 * Pipeline (zero cost when no entities are tagged this frame):
 * 1. Capture `entityOutlineTarget` into `maskTarget`; if foreign outline consumers coexist
 *    (GlowESP, Pharos, ESP GlowMode, ItemESP, etc.), strip ONLY key `(247, 5, 249)` so vanilla
 *    Sobel / other renderers run untouched.
 * 2. Snapshot `mainTarget` into `sceneTarget` via `copyColorFrom` to sample real entity RGB colors.
 * 3. Extract half-res premultiplied emissive mask (`extract.frag`).
 * 4. Near tight Gaussian blur at half-res (`blur.frag` H + V).
 * 5. Downsample blurred near buffer -> quarter-res (`downsample.frag`) and apply wide atmospheric
 *    Gaussian blur (`blur.frag` H + V).
 * 6. Additive ACES-softened composite onto `mainTarget` (`composite.frag`) with empty-pixel early-out.
 */
object EntityEmissionRenderer {

    private const val LABEL = "EntityEmission"
    private const val PIPELINE_RETRY_MS = 1_500L
    private const val NEAR_SIGMA_SCALE = 0.34f
    private const val WIDE_SIGMA_SCALE = 0.38f

    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }
    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }

    private var maskTarget: TextureTarget? = null
    private var sceneTarget: TextureTarget? = null
    private var halfA: TextureTarget? = null
    private var halfB: TextureTarget? = null
    private var quarterA: TextureTarget? = null
    private var quarterB: TextureTarget? = null

    private var extractRing: MappableRingBuffer? = null
    private var nearHRing: MappableRingBuffer? = null
    private var nearVRing: MappableRingBuffer? = null
    private var downRing: MappableRingBuffer? = null
    private var wideHRing: MappableRingBuffer? = null
    private var wideVRing: MappableRingBuffer? = null
    private var compRing: MappableRingBuffer? = null

    private var maskReady = false
    private var maskFullW = 0
    private var maskFullH = 0
    private var suppressVanillaBlitThisFrame = false
    private var startTimeMs = Util.getMillis()

    private var pipelineRetryAtMs = 0L
    private var pipelineFailLogged = false

    private class FoldedKernel {
        var cachedRadius = Float.NaN
        var pairCount = 3
        var w0 = 0.25f
        val off = FloatArray(5)
        val w = FloatArray(5)
        private val raw = FloatArray(11)

        fun update(radiusPx: Float, sigmaScale: Float, resDivisor: Float) {
            val clamped = radiusPx.coerceIn(2f, 36f)
            if (!cachedRadius.isNaN() && abs(clamped - cachedRadius) < 1e-3f) return
            cachedRadius = clamped

            val sigma = max(0.50f, clamped * resDivisor * sigmaScale)
            val rMax = min(10, max(1, ceil(sigma * 2.8f).toInt()))
            val invTwoSigSq = -0.5 / (sigma.toDouble() * sigma.toDouble())

            var total = 1.0
            raw[0] = 1.0f
            for (k in 1..rMax) {
                val wt = exp(k * k * invTwoSigSq)
                raw[k] = wt.toFloat()
                total += 2.0 * wt
            }
            val invTotal = (1.0 / total).toFloat()
            w0 = raw[0] * invTotal
            for (k in 1..rMax) {
                raw[k] *= invTotal
            }

            var p = 0
            var k = 1
            while (k <= rMax && p < 5) {
                if (k + 1 <= rMax) {
                    val wk = raw[k]
                    val wk1 = raw[k + 1]
                    val wSum = wk + wk1
                    w[p] = wSum
                    off[p] = if (wSum > 1e-7f) (k * wk + (k + 1) * wk1) / wSum else k.toFloat()
                    k += 2
                } else {
                    w[p] = raw[k]
                    off[p] = k.toFloat()
                    k += 1
                }
                p++
            }
            pairCount = p
            while (p < 5) {
                off[p] = 0f
                w[p] = 0f
                p++
            }
        }
    }

    private val nearKernel = FoldedKernel()
    private val wideKernel = FoldedKernel()

    private fun ensureTarget(current: TextureTarget?, name: String, width: Int, height: Int): TextureTarget {
        if (current == null) {
            return TextureTarget(name, width, height, GpuFormat.RGBA8_UNORM, null)
        }
        if (current.width != width || current.height != height) {
            current.resize(width, height)
        }
        return current
    }

    private fun ensureRings() {
        if (extractRing == null) {
            extractRing = ClientUniformDefine.ENTITY_EMISSION.createRingBuffer(Supplier { "$LABEL Extract UBO" })
            nearHRing = ClientUniformDefine.ENTITY_EMISSION.createRingBuffer(Supplier { "$LABEL NearH UBO" })
            nearVRing = ClientUniformDefine.ENTITY_EMISSION.createRingBuffer(Supplier { "$LABEL NearV UBO" })
            downRing = ClientUniformDefine.ENTITY_EMISSION.createRingBuffer(Supplier { "$LABEL Down UBO" })
            wideHRing = ClientUniformDefine.ENTITY_EMISSION.createRingBuffer(Supplier { "$LABEL WideH UBO" })
            wideVRing = ClientUniformDefine.ENTITY_EMISSION.createRingBuffer(Supplier { "$LABEL WideV UBO" })
            compRing = ClientUniformDefine.ENTITY_EMISSION.createRingBuffer(Supplier { "$LABEL Comp UBO" })
        }
    }

    private fun hasOtherActiveOutlineConsumer(): Boolean =
        (ModuleGlowESP.running && ModuleGlowESP.halo) ||
            EspGlowMode.running ||
            ModuleItemESP.GlowMode.running ||
            ModuleStorageESP.GlowMode.running ||
            (ModuleTNTTimer.running && ModuleTNTTimer.esp) ||
            ModulePharosHud.running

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

    private fun writeUbo(
        ring: MappableRingBuffer,
        invSrcW: Float,
        invSrcH: Float,
        intensity: Float,
        timeSec: Float,
        tintR: Float,
        tintG: Float,
        tintB: Float,
        selfColorMix: Float,
        coreBrightness: Float,
        rimGlow: Float,
        softness: Float,
        warmth: Float,
        nearGain: Float,
        outerGain: Float,
        pulseMul: Float,
        lumaThreshold: Float,
        dirX: Float,
        dirY: Float,
        kernel: FoldedKernel,
    ): GpuBufferSlice {
        ring.rotate()
        val slice = ring.currentBuffer().slice()
        slice.writeStd140 {
            putVec4(invSrcW, invSrcH, intensity, timeSec)
            putVec4(tintR, tintG, tintB, selfColorMix)
            putVec4(coreBrightness, rimGlow, softness, warmth)
            putVec4(nearGain, outerGain, pulseMul, lumaThreshold)
            putVec4(dirX, dirY, kernel.pairCount.toFloat(), kernel.w0)
            putVec4(kernel.off[0], kernel.w[0], kernel.off[1], kernel.w[1])
            putVec4(kernel.off[2], kernel.w[2], kernel.off[3], kernel.w[3])
            putVec4(kernel.off[4], kernel.w[4], 0f, 0f)
        }
        return slice
    }

    @JvmStatic
    fun invalidateMask() {
        maskReady = false
        suppressVanillaBlitThisFrame = false
    }

    @JvmStatic
    fun shouldSuppressVanillaBlit(): Boolean = suppressVanillaBlitThisFrame

    @JvmStatic
    fun captureMask(outline: RenderTarget, frameHasOutline: Boolean) {
        maskReady = false
        suppressVanillaBlitThisFrame = false

        val flags = ModuleEntityEmission.consumeFrameFlags()
        val hasOurs = (flags and ModuleEntityEmission.FLAG_HAS_OURS) != 0
        val hasForeign = (flags and ModuleEntityEmission.FLAG_HAS_FOREIGN) != 0 || hasOtherActiveOutlineConsumer()

        if (!hasOurs ||
            !ModuleEntityEmission.running ||
            ModuleEntityEmission.intensity <= 0.001f ||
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
            val removePipe = tryAcquirePipeline(ClientRenderPipelines.EntityEmissionRemoveMask)
            val source = mask.colorTextureView
            if (removePipe != null && source != null) {
                outline.createRenderPass({ "$LABEL RemoveMask" }, useDepthAttachment = false).use { pass ->
                    pass.setPipeline(removePipe)
                    pass.setUniform("InSampler", source, nearestSampler)
                    pass.draw(3, 1, 0, 0)
                }
            }
        } else {
            suppressVanillaBlitThisFrame = true
        }

        maskReady = true
    }

    @JvmStatic
    fun render(mainTarget: RenderTarget): Boolean {
        if (!maskReady || !ModuleEntityEmission.running || ModuleEntityEmission.intensity <= 0.001f) {
            maskReady = false
            return false
        }
        maskReady = false

        val mask = maskTarget ?: return false
        val maskView = mask.colorTextureView ?: return false
        val w = mainTarget.width
        val h = mainTarget.height
        if (w <= 0 || h <= 0 || mainTarget.colorTexture == null || maskFullW != w || maskFullH != h) {
            return false
        }

        val extractPipe = tryAcquirePipeline(ClientRenderPipelines.EntityEmissionExtract) ?: return false
        val blurPipe = tryAcquirePipeline(ClientRenderPipelines.EntityEmissionBlur) ?: return false
        val downPipe = tryAcquirePipeline(ClientRenderPipelines.EntityEmissionDownsample) ?: return false
        val compPipe = tryAcquirePipeline(ClientRenderPipelines.EntityEmissionComposite) ?: return false
        pipelineFailLogged = false

        // Snapshot the lit scene color so the entity radiates its true skin/armor/enchant hue
        val scene = ensureTarget(sceneTarget, "$LABEL Scene", w, h)
        sceneTarget = scene
        scene.copyColorFrom(mainTarget)
        val sceneView = scene.colorTextureView ?: return false

        val halfW = max((w + 1) ushr 1, 1)
        val halfH = max((h + 1) ushr 1, 1)
        val quarterW = max((halfW + 1) ushr 1, 1)
        val quarterH = max((halfH + 1) ushr 1, 1)

        val hA = ensureTarget(halfA, "$LABEL HalfA", halfW, halfH).also { halfA = it }
        val hB = ensureTarget(halfB, "$LABEL HalfB", halfW, halfH).also { halfB = it }
        val qA = ensureTarget(quarterA, "$LABEL QuarterA", quarterW, quarterH).also { quarterA = it }
        val qB = ensureTarget(quarterB, "$LABEL QuarterB", quarterW, quarterH).also { quarterB = it }

        val hAView = hA.colorTextureView ?: return false
        val hBView = hB.colorTextureView ?: return false
        val qAView = qA.colorTextureView ?: return false
        val qBView = qB.colorTextureView ?: return false

        ensureRings()
        val exR = extractRing ?: return false
        val nhR = nearHRing ?: return false
        val nvR = nearVRing ?: return false
        val dR = downRing ?: return false
        val whR = wideHRing ?: return false
        val wvR = wideVRing ?: return false
        val cR = compRing ?: return false

        val tint = ModuleEntityEmission.effectiveTintColor
        val tintR = (tint.r and 0xFF) / 255f
        val tintG = (tint.g and 0xFF) / 255f
        val tintB = (tint.b and 0xFF) / 255f
        val selfMix = ModuleEntityEmission.selfColorMix.coerceIn(0f, 1f)
        val intensity = ModuleEntityEmission.intensity.coerceIn(0f, 2.5f)
        val core = ModuleEntityEmission.coreBrightness.coerceIn(0f, 1.5f)
        val rim = ModuleEntityEmission.rimGlow.coerceIn(0f, 1.8f)
        val softness = ModuleEntityEmission.softness.coerceIn(0.35f, 2.6f)
        val warmth = ModuleEntityEmission.warmth.coerceIn(-1f, 1f)
        val lumaThr = ModuleEntityEmission.lumaThreshold.coerceIn(0f, 0.85f)
        val timeSec = ((Util.getMillis() - startTimeMs) % 600_000L) / 1000.0f
        val pulseMul = if (ModuleEntityEmission.pulse) {
            val wave = sin(timeSec.toDouble() * ModuleEntityEmission.pulseSpeed * 2.0 * PI).toFloat()
            1.0f + wave * ModuleEntityEmission.pulseDepth.coerceIn(0f, 0.6f)
        } else {
            1.0f
        }

        nearKernel.update(ModuleEntityEmission.innerRadius, NEAR_SIGMA_SCALE, 0.5f)
        wideKernel.update(ModuleEntityEmission.outerRadius, WIDE_SIGMA_SCALE, 0.25f)

        val invSrcW = 1f / w
        val invSrcH = 1f / h
        val invHalfW = 1f / halfW
        val invHalfH = 1f / halfH
        val invQuarterW = 1f / quarterW
        val invQuarterH = 1f / quarterH

        // Pass 1: Extract half-res real-color emissive map -> hA
        val exSlice = writeUbo(
            exR, invSrcW, invSrcH, intensity, timeSec,
            tintR, tintG, tintB, selfMix, core, rim, softness, warmth,
            0.78f, 0.58f, pulseMul, lumaThr, 0f, 0f, nearKernel,
        )
        hA.createRenderPass({ "$LABEL Extract" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(extractPipe)
            pass.setUniform("outlineTex", maskView, nearestSampler)
            pass.setUniform("sceneTex", sceneView, nearestSampler)
            pass.setUniform(ClientUniformDefine.ENTITY_EMISSION.uboName, exSlice)
            pass.draw(3, 1, 0, 0)
        }

        // Pass 2: Near tight blur H (hA -> hB)
        val nhSlice = writeUbo(
            nhR, invSrcW, invSrcH, intensity, timeSec,
            tintR, tintG, tintB, selfMix, core, rim, softness, warmth,
            0.78f, 0.58f, pulseMul, lumaThr, invHalfW, 0f, nearKernel,
        )
        hB.createRenderPass({ "$LABEL NearBlurH" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(blurPipe)
            pass.setUniform("blurSrc", hAView, linearSampler)
            pass.setUniform(ClientUniformDefine.ENTITY_EMISSION.uboName, nhSlice)
            pass.draw(3, 1, 0, 0)
        }

        // Pass 3: Near tight blur V (hB -> hA)
        val nvSlice = writeUbo(
            nvR, invSrcW, invSrcH, intensity, timeSec,
            tintR, tintG, tintB, selfMix, core, rim, softness, warmth,
            0.78f, 0.58f, pulseMul, lumaThr, 0f, invHalfH, nearKernel,
        )
        hA.createRenderPass({ "$LABEL NearBlurV" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(blurPipe)
            pass.setUniform("blurSrc", hBView, linearSampler)
            pass.setUniform(ClientUniformDefine.ENTITY_EMISSION.uboName, nvSlice)
            pass.draw(3, 1, 0, 0)
        }

        // Pass 4: Downsample half-res near bloom -> quarter-res qA
        val dSlice = writeUbo(
            dR, invHalfW, invHalfH, intensity, timeSec,
            tintR, tintG, tintB, selfMix, core, rim, softness, warmth,
            0.78f, 0.58f, pulseMul, lumaThr, 0f, 0f, wideKernel,
        )
        qA.createRenderPass({ "$LABEL Downsample" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(downPipe)
            pass.setUniform("srcTex", hAView, linearSampler)
            pass.setUniform(ClientUniformDefine.ENTITY_EMISSION.uboName, dSlice)
            pass.draw(3, 1, 0, 0)
        }

        // Pass 5: Wide atmospheric blur H (qA -> qB)
        val whSlice = writeUbo(
            whR, invSrcW, invSrcH, intensity, timeSec,
            tintR, tintG, tintB, selfMix, core, rim, softness, warmth,
            0.78f, 0.58f, pulseMul, lumaThr, invQuarterW, 0f, wideKernel,
        )
        qB.createRenderPass({ "$LABEL WideBlurH" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(blurPipe)
            pass.setUniform("blurSrc", qAView, linearSampler)
            pass.setUniform(ClientUniformDefine.ENTITY_EMISSION.uboName, whSlice)
            pass.draw(3, 1, 0, 0)
        }

        // Pass 6: Wide atmospheric blur V (qB -> qA)
        val wvSlice = writeUbo(
            wvR, invSrcW, invSrcH, intensity, timeSec,
            tintR, tintG, tintB, selfMix, core, rim, softness, warmth,
            0.78f, 0.58f, pulseMul, lumaThr, 0f, invQuarterH, wideKernel,
        )
        qA.createRenderPass({ "$LABEL WideBlurV" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(blurPipe)
            pass.setUniform("blurSrc", qBView, linearSampler)
            pass.setUniform(ClientUniformDefine.ENTITY_EMISSION.uboName, wvSlice)
            pass.draw(3, 1, 0, 0)
        }

        // Pass 7: Additive ACES-rolled dual-scale self-emission composite -> mainTarget
        val cSlice = writeUbo(
            cR, invSrcW, invSrcH, intensity, timeSec,
            tintR, tintG, tintB, selfMix, core, rim, softness, warmth,
            0.78f, 0.58f, pulseMul, lumaThr, 0f, 0f, nearKernel,
        )
        mainTarget.createRenderPass({ "$LABEL Composite" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(compPipe)
            pass.setUniform("nearBloom", hAView, linearSampler)
            pass.setUniform("wideBloom", qAView, linearSampler)
            pass.setUniform("outlineTex", maskView, nearestSampler)
            pass.setUniform("sceneTex", sceneView, nearestSampler)
            pass.setUniform(ClientUniformDefine.ENTITY_EMISSION.uboName, cSlice)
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
        nearKernel.cachedRadius = Float.NaN
        wideKernel.cachedRadius = Float.NaN

        maskTarget?.destroyBuffers(); maskTarget = null
        sceneTarget?.destroyBuffers(); sceneTarget = null
        halfA?.destroyBuffers(); halfA = null
        halfB?.destroyBuffers(); halfB = null
        quarterA?.destroyBuffers(); quarterA = null
        quarterB?.destroyBuffers(); quarterB = null

        extractRing?.close(); extractRing = null
        nearHRing?.close(); nearHRing = null
        nearVRing?.close(); nearVRing = null
        downRing?.close(); downRing = null
        wideHRing?.close(); wideHRing = null
        wideVRing?.close(); wideVRing = null
        compRing?.close(); compRing = null
    }
}
