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

package net.ccbluex.liquidbounce.render.engine

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleGlowESP
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleItemESP
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleStorageESP
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTNTTimer
import net.ccbluex.liquidbounce.features.module.modules.render.esp.modes.EspGlowMode
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.util.Util
import java.util.function.Supplier

/**
 * Captures vanilla's filled entity silhouette target right before edge-extraction and renders
 * the Pharos luminous Player ESP (translucent holographic fill + razor-sharp crisp contour +
 * silky 5-ring Gaussian outer bloom halo) in a single premultiplied shader pass.
 */
object EspPharosRenderer {

    private const val PIPELINE_RETRY_MS = 1_500L

    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }
    private val maskTarget = LazyRenderTargetHolder("EspPharos Mask", useDepth = false)
    private var uniformRing: MappableRingBuffer? = null
    private var maskReady = false
    private var pipelineRetryAtMs = 0L
    private var pipelineFailLogged = false

    private fun ensureRing(): MappableRingBuffer {
        var r = uniformRing
        if (r == null) {
            r = ClientUniformDefine.ESP_PHAROS_GLOW.createRingBuffer(Supplier { "EspPharos UBO" })
            uniformRing = r
        }
        return r
    }

    @JvmStatic
    fun invalidateMask() {
        maskReady = false
    }

    private fun isPharosGlowActive(): Boolean =
        EspGlowMode.running && EspGlowMode.pharosGlow

    @JvmStatic
    fun captureMask(outline: RenderTarget, frameHasOutline: Boolean) {
        maskReady = false
        if (!isPharosGlowActive() || !frameHasOutline ||
            outline.width <= 0 || outline.height <= 0 || outline.colorTexture == null
        ) {
            return
        }
        val mask = maskTarget.initAndGetNoClear(outline.width, outline.height)
        mask.copyColorFrom(outline)
        maskReady = true
    }

    /**
     * Renders Pharos silhouette glow onto [target]. Returns `true` when the pass actually executed.
     */
    @JvmStatic
    fun render(target: RenderTarget): Boolean {
        if (!maskReady || !isPharosGlowActive()) {
            maskReady = false
            return false
        }
        maskReady = false

        val now = Util.getMillis()
        if (now < pipelineRetryAtMs) return false
        val compiledPipeline = RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.EspPharosGlow)
        if (compiledPipeline == null) {
            pipelineRetryAtMs = now + PIPELINE_RETRY_MS
            if (!pipelineFailLogged) {
                pipelineFailLogged = true
                logger.warn("[EspPharos] Compiled pipeline not ready yet; will retry.")
            }
            return false
        }
        pipelineFailLogged = false

        val maskView = maskTarget.get()?.colorTextureView ?: return false

        val ring = ensureRing()
        ring.rotate()
        val slice = ring.currentBuffer().slice()
        val fillAlpha = EspGlowMode.fillAlpha
        val outlineWidth = EspGlowMode.outlineWidth
        val bloomRadius = EspGlowMode.bloomRadius
        val bloomStrength = EspGlowMode.bloomStrength
        val rim = EspGlowMode.rimColor

        slice.writeStd140 {
            putVec4(
                fillAlpha.coerceIn(0f, 0.95f),
                outlineWidth.coerceIn(0.6f, 5.0f),
                bloomRadius.coerceIn(1.5f, 24.0f),
                bloomStrength.coerceIn(0f, 2.0f),
            )
            putVec4(
                (rim.r and 0xFF) / 255f,
                (rim.g and 0xFF) / 255f,
                (rim.b and 0xFF) / 255f,
                (rim.a and 0xFF) / 255f,
            )
        }

        target.createRenderPass({ "EspPharos Glow" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(compiledPipeline)
            pass.setUniform("outlineTex", maskView, nearestSampler)
            pass.setUniform(ClientUniformDefine.ESP_PHAROS_GLOW.uboName, slice)
            pass.draw(3, 1, 0, 0)
        }
        return true
    }

    /**
     * Suppresses vanilla's hard 1px Sobel entity-outline blit only when no other glow consumer
     * needs it, avoiding doubled/jagged edges over Pharos's crisp white contour + smooth bloom.
     */
    @JvmStatic
    fun shouldSuppressVanillaBlit(): Boolean =
        !ModuleGlowESP.running &&
            !ModuleItemESP.GlowMode.running &&
            !ModuleStorageESP.GlowMode.running &&
            !(ModuleTNTTimer.running && ModuleTNTTimer.esp) &&
            !(EspGlowMode.running && !EspGlowMode.pharosGlow)

    @JvmStatic
    fun closeResources() {
        maskReady = false
        pipelineRetryAtMs = 0L
        pipelineFailLogged = false
        maskTarget.close()
        uniformRing?.close()
        uniformRing = null
    }
}
