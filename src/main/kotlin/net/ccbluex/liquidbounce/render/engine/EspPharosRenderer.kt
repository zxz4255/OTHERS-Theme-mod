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
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleItemESP
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleStorageESP
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTNTTimer
import net.ccbluex.liquidbounce.features.module.modules.render.esp.ModuleESP
import net.ccbluex.liquidbounce.features.module.modules.render.esp.modes.EspGlowMode
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import org.joml.Vector4f
import java.util.Optional

/**
 * Pharos ESP Multi-Pass Soft Highlight Glare Renderer (`pharos1.mp4` 100% Match).
 *
 * Pipeline:
 * 1. `EspPharosExtract`: extracts silhouette contours, internal 3D limb/weapon edges, and soft body aura.
 * 2. 4-Level Dual-Kawase Downsample (`1/2 -> 1/4 -> 1/8 -> 1/16`) + 3-Level 8-Tap Tent Upsample (`1/8 -> 1/4 -> 1/2`)
 *    for wide, zero-ringing optical highlight dispersion (`柔和高光散光`).
 * 3. `EspPharosGlow`: composites translucent pastel lavender-white fill + `#FFF4FF` contour + soft shoulder glare.
 */
object EspPharosRenderer : AutoCloseable {

    private val capturedMaskTarget = LazyRenderTargetHolder("LB PharosESP Mask", useDepth = false)
    private val extractTarget = LazyRenderTargetHolder("LB PharosESP Extract", useDepth = false)
    private val downHalf = LazyRenderTargetHolder("LB PharosESP Down 1/2", useDepth = false)
    private val downQuarter = LazyRenderTargetHolder("LB PharosESP Down 1/4", useDepth = false)
    private val downEighth = LazyRenderTargetHolder("LB PharosESP Down 1/8", useDepth = false)
    private val downSixteenth = LazyRenderTargetHolder("LB PharosESP Down 1/16", useDepth = false)
    private val upEighth = LazyRenderTargetHolder("LB PharosESP Up 1/8", useDepth = false)
    private val upQuarter = LazyRenderTargetHolder("LB PharosESP Up 1/4", useDepth = false)
    private val upHalf = LazyRenderTargetHolder("LB PharosESP Up 1/2", useDepth = false)

    private var glowUboRing: MappableRingBuffer? = null
    private var kawaseRings: Array<MappableRingBuffer>? = null

    private var maskReady = false
    private var suppressVanillaBlitThisFrame = false

    private fun hasVanillaOutlineConsumer(): Boolean =
        ModuleItemESP.GlowMode.running ||
            ModuleStorageESP.GlowMode.running ||
            (ModuleTNTTimer.running && ModuleTNTTimer.esp)

    @JvmStatic
    fun invalidateMask() {
        maskReady = false
        suppressVanillaBlitThisFrame = false
    }

    @JvmStatic
    fun captureMask(outline: RenderTarget, frameHasOutline: Boolean) {
        maskReady = false
        suppressVanillaBlitThisFrame = false

        if (!ModuleESP.running ||
            !EspGlowMode.running ||
            !EspGlowMode.pharosGlow ||
            !frameHasOutline ||
            outline.width <= 2 ||
            outline.height <= 2 ||
            outline.colorTexture == null
        ) {
            return
        }

        val mask = capturedMaskTarget.initAndGetNoClear(outline.width, outline.height)
        mask.copyColorFrom(outline)
        maskReady = true
        suppressVanillaBlitThisFrame = !hasVanillaOutlineConsumer()
    }

    @JvmStatic
    fun render(target: RenderTarget): Boolean {
        if (!maskReady || !ModuleESP.running || !EspGlowMode.running || !EspGlowMode.pharosGlow) {
            maskReady = false
            return false
        }
        maskReady = false
        val mask = capturedMaskTarget.get() ?: return false
        render(
            target = target,
            maskTarget = mask,
            fillAlpha = EspGlowMode.fillAlpha,
            outlineWidth = EspGlowMode.outlineWidth,
            glareSpread = EspGlowMode.glareSpread,
            bloomStrength = EspGlowMode.bloomStrength,
            internalEdgeStrength = EspGlowMode.limbContour,
            rimColor = EspGlowMode.rimColor,
            glowColor = EspGlowMode.glowColor,
        )
        return true
    }

    @JvmStatic
    fun shouldSuppressVanillaBlit(): Boolean {
        val suppress = suppressVanillaBlitThisFrame
        suppressVanillaBlitThisFrame = false
        return suppress
    }

    @JvmStatic
    fun closeResources() {
        close()
    }

    private fun ensureRings() {
        if (glowUboRing == null) {
            glowUboRing = ClientUniformDefine.ESP_PHAROS_GLOW.createRingBuffer { "LB PharosESP Glow UBO" }
        }
        if (kawaseRings == null) {
            kawaseRings = Array(7) { idx ->
                ClientUniformDefine.KAWASE_BLUR_PASS.createRingBuffer { "LB PharosESP Kawase $idx UBO" }
            }
        }
    }

    private fun runKawasePass(
        src: RenderTarget,
        dst: RenderTarget,
        spread: Float,
        upsample: Boolean,
        ring: MappableRingBuffer,
        passLabel: String,
    ) {
        val srcView = src.colorTextureView ?: return
        val linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)

        ring.rotate()
        val passSlice = ring.currentBuffer().slice()
        passSlice.writeStd140 {
            putVec4(
                src.width.coerceAtLeast(1).toFloat(),
                src.height.coerceAtLeast(1).toFloat(),
                spread,
                0.0f,
            )
        }

        dst.createRenderPass(
            { passLabel },
            useDepthAttachment = false,
        ).use { pass ->
            pass.setPipeline(
                if (upsample) ClientRenderPipelines.KawaseBlur.Up else ClientRenderPipelines.KawaseBlur.Down
            )
            pass.setUniform("Sampler0", srcView, linearSampler)
            pass.setUniform(ClientUniformDefine.KAWASE_BLUR_PASS.uboName, passSlice)
            pass.draw(3, 1, 0, 0)
        }
    }

    @JvmStatic
    fun render(
        target: RenderTarget,
        maskTarget: RenderTarget,
        fillAlpha: Float,
        outlineWidth: Float,
        glareSpread: Float,
        bloomStrength: Float,
        internalEdgeStrength: Float,
        rimColor: Color4b,
        glowColor: Color4b,
    ) {
        val width = maskTarget.width
        val height = maskTarget.height
        if (width <= 2 || height <= 2) return

        val maskView = maskTarget.colorTextureView ?: return
        ensureRings()
        val glowRing = glowUboRing ?: return
        val kRings = kawaseRings ?: return

        val w2 = (width / 2).coerceAtLeast(2)
        val h2 = (height / 2).coerceAtLeast(2)
        val w4 = (width / 4).coerceAtLeast(2)
        val h4 = (height / 4).coerceAtLeast(2)
        val w8 = (width / 8).coerceAtLeast(2)
        val h8 = (height / 8).coerceAtLeast(2)
        val w16 = (width / 16).coerceAtLeast(2)
        val h16 = (height / 16).coerceAtLeast(2)

        val extract = extractTarget.initAndGetNoClear(width, height)
        val d2 = downHalf.initAndGetNoClear(w2, h2)
        val d4 = downQuarter.initAndGetNoClear(w4, h4)
        val d8 = downEighth.initAndGetNoClear(w8, h8)
        val d16 = downSixteenth.initAndGetNoClear(w16, h16)
        val u8 = upEighth.initAndGetNoClear(w8, h8)
        val u4 = upQuarter.initAndGetNoClear(w4, h4)
        val u2 = upHalf.initAndGetNoClear(w2, h2)

        val linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)

        glowRing.rotate()
        val uboSlice = glowRing.currentBuffer().slice()
        uboSlice.writeStd140 {
            putVec4(
                1.0f / width.toFloat(),
                1.0f / height.toFloat(),
                fillAlpha.coerceIn(0.0f, 0.92f),
                bloomStrength.coerceIn(0.0f, 3.0f),
            )
            putVec4(
                (rimColor.r and 0xFF) / 255.0f,
                (rimColor.g and 0xFF) / 255.0f,
                (rimColor.b and 0xFF) / 255.0f,
                outlineWidth.coerceIn(1.0f, 5.0f),
            )
            putVec4(
                (glowColor.r and 0xFF) / 255.0f,
                (glowColor.g and 0xFF) / 255.0f,
                (glowColor.b and 0xFF) / 255.0f,
                internalEdgeStrength.coerceIn(0.0f, 1.5f),
            )
        }

        // 1. Seed extraction at full resolution
        extract.createRenderPass(
            { "LB PharosESP Extract" },
            Optional.of(Vector4f(0f, 0f, 0f, 0f)),
            useDepthAttachment = false,
        ).use { pass ->
            pass.setPipeline(ClientRenderPipelines.EspPharosExtract)
            pass.setUniform("outlineTex", maskView, linearSampler)
            pass.setUniform(ClientUniformDefine.ESP_PHAROS_GLOW.uboName, uboSlice)
            pass.draw(3, 1, 0, 0)
        }

        // 2. 4-Level Dual-Kawase Soft Highlight Dispersion Pyramid (`柔和高光散光`)
        val downSpread = glareSpread.coerceIn(0.5f, 3.5f)
        val upSpread = (downSpread * 0.92f).coerceAtLeast(0.5f)

        runKawasePass(extract, d2, downSpread, upsample = false, kRings[0], "LB PharosESP Down 1/2")
        runKawasePass(d2, d4, downSpread, upsample = false, kRings[1], "LB PharosESP Down 1/4")
        runKawasePass(d4, d8, downSpread, upsample = false, kRings[2], "LB PharosESP Down 1/8")
        runKawasePass(d8, d16, downSpread, upsample = false, kRings[3], "LB PharosESP Down 1/16")

        runKawasePass(d16, u8, upSpread, upsample = true, kRings[4], "LB PharosESP Up 1/8")
        runKawasePass(u8, u4, upSpread, upsample = true, kRings[5], "LB PharosESP Up 1/4")
        runKawasePass(u4, u2, upSpread, upsample = true, kRings[6], "LB PharosESP Up 1/2")

        val nearBloomView = u2.colorTextureView ?: return
        val wideBloomView = u4.colorTextureView ?: return

        // 3. Final composite onto `target`
        target.createRenderPass(
            { "LB PharosESP Composite" },
            useDepthAttachment = false,
        ).use { pass ->
            pass.setPipeline(ClientRenderPipelines.EspPharosGlow)
            pass.setUniform("outlineTex", maskView, linearSampler)
            pass.setUniform("nearBloomTex", nearBloomView, linearSampler)
            pass.setUniform("wideBloomTex", wideBloomView, linearSampler)
            pass.setUniform(ClientUniformDefine.ESP_PHAROS_GLOW.uboName, uboSlice)
            pass.draw(3, 1, 0, 0)
        }
    }

    override fun close() {
        maskReady = false
        suppressVanillaBlitThisFrame = false
        capturedMaskTarget.close()
        extractTarget.close()
        downHalf.close()
        downQuarter.close()
        downEighth.close()
        downSixteenth.close()
        upEighth.close()
        upQuarter.close()
        upHalf.close()
        glowUboRing?.close(); glowUboRing = null
        kawaseRings?.forEach { it.close() }; kawaseRings = null
    }
}
