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

package net.ccbluex.liquidbounce.features.module.modules.render.environmentfog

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
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.level.material.FogType
import org.joml.Matrix4f
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * Multi-pass Dual-Kawase blur pyramid + depth-reconstructed distance composite renderer
 * for [ModuleEnvironmentFog] (faithful port of Bestmyau / Onyx `onyx_fog_*`).
 */
object EnvironmentFogRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} EnvironmentFog"
    private const val MAX_PASSES = 5

    private val depthCopyTarget = LazyRenderTargetHolder("$LABEL DepthCopy", useDepth = true)
    private val downTargets = Array(MAX_PASSES) { i ->
        LazyRenderTargetHolder("$LABEL Down $i", useDepth = false)
    }
    private val upTargets = Array(MAX_PASSES) { i ->
        LazyRenderTargetHolder("$LABEL Up $i", useDepth = false)
    }

    // Dedicated triple-buffered UBO ring per pyramid stage so no uniform is overwritten mid-frame
    private var downRings: Array<MappableRingBuffer>? = null
    private var upRings: Array<MappableRingBuffer>? = null
    private var compositeRing: MappableRingBuffer? = null

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }
    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }

    private val invViewProjMat = Matrix4f()
    private val c1 = FloatArray(3)
    private val c2 = FloatArray(3)
    private val c3 = FloatArray(3)
    private val c4 = FloatArray(3)

    private fun ensureRings() {
        if (downRings == null) {
            downRings = Array(MAX_PASSES) { i ->
                ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(Supplier { "$LABEL Down UBO $i" })
            }
        }
        if (upRings == null) {
            upRings = Array(MAX_PASSES) { i ->
                ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(Supplier { "$LABEL Up UBO $i" })
            }
        }
        if (compositeRing == null) {
            compositeRing = ClientUniformDefine.ENVIRONMENT_FOG.createRingBuffer(Supplier { "$LABEL Composite UBO" })
        }
    }

    @JvmStatic
    fun render(cameraState: CameraRenderState, mainTarget: RenderTarget, partialTicks: Float) {
        if (!ModuleEnvironmentFog.running) {
            return
        }
        val localPlayer = mc.player ?: return
        if (mc.level == null) {
            return
        }
        if (mc.gameRenderer.mainCamera().fluidInCamera != FogType.NONE) {
            return
        }

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        val sceneColor = mainTarget.colorTextureView ?: return
        if (fullW <= 0 || fullH <= 0 || !mainTarget.hasDepth()) {
            return
        }

        ensureRings()
        val dRings = downRings ?: return
        val uRings = upRings ?: return
        val compRing = compositeRing ?: return

        // Snapshot main depth safely before sampling while blending onto mainTarget
        val depthCopy = depthCopyTarget.initAndGet(fullW, fullH)
        depthCopy.copyDepthFrom(mainTarget)
        val depthView = depthCopy.depthTextureView ?: return

        val passes = ModuleEnvironmentFog.blurPasses.coerceIn(1, MAX_PASSES)
        val kawaseOffset = ModuleEnvironmentFog.blurOffset.coerceIn(0.5f, 4.0f)

        // Pass 1..N: Dual-Kawase downsample chain (exact onyx_fog_down.fsh)
        var srcView: GpuTextureView = sceneColor
        var srcW = fullW
        var srcH = fullH
        val levelWidths = IntArray(passes)
        val levelHeights = IntArray(passes)

        for (i in 0 until passes) {
            val dstW = max(1, srcW / 2)
            val dstH = max(1, srcH / 2)
            levelWidths[i] = dstW
            levelHeights[i] = dstH

            val dstTarget = downTargets[i].initAndGet(dstW, dstH)
            val ring = dRings[i]
            ring.rotate()
            val slice = ring.currentBuffer().slice()
            slice.writeStd140 {
                putVec4(srcW.toFloat(), srcH.toFloat(), kawaseOffset, 0f)
            }

            dstTarget.createRenderPass({ "$LABEL Down $i" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Down)
                pass.setUniform("Sampler0", srcView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, slice)
                pass.draw(3, 1, 0, 0)
            }

            srcView = dstTarget.colorTextureView ?: return
            srcW = dstW
            srcH = dstH
        }

        // Pass N+1..2N-1: Dual-Kawase tent upsample chain ending at half-res (skipping the redundant
        // full-res 9-tap upsample since Composite samples the blurred fog with hardware bilinear filtering).
        for (i in passes - 1 downTo 1) {
            val dstW = levelWidths[i - 1]
            val dstH = levelHeights[i - 1]
            val dstTarget = upTargets[i].initAndGet(dstW, dstH)
            val ring = uRings[i]
            ring.rotate()
            val slice = ring.currentBuffer().slice()
            slice.writeStd140 {
                putVec4(srcW.toFloat(), srcH.toFloat(), kawaseOffset, 0f)
            }

            dstTarget.createRenderPass({ "$LABEL Up $i" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Up)
                pass.setUniform("Sampler0", srcView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, slice)
                pass.draw(3, 1, 0, 0)
            }

            srcView = dstTarget.colorTextureView ?: return
            srcW = dstW
            srcH = dstH
        }

        val blurredView = srcView

        // Reconstruct inverse(Proj * ViewRot) + MC 26.3 depth conventions
        val projMat = cameraState.projectionMatrix
        invViewProjMat.set(projMat).mul(cameraState.viewRotationMatrix).invert()

        val zeroToOne = abs(projMat.m22()) < 0.25f
        val clipZScale = if (zeroToOne) 1f else 2f
        val clipZBias = if (zeroToOne) 0f else -1f
        val reversedZ = if (projMat.m32() > 0f) 1f else 0f

        val camPos = cameraState.pos
        val px = Mth.lerp(partialTicks.toDouble(), localPlayer.xo, localPlayer.x)
        val py = Mth.lerp(partialTicks.toDouble(), localPlayer.yo, localPlayer.y)
        val pz = Mth.lerp(partialTicks.toDouble(), localPlayer.zo, localPlayer.z)

        resolveGradientColors()

        val startDist = ModuleEnvironmentFog.distance.coerceAtLeast(0f)
        val fadeWidth = ModuleEnvironmentFog.fade.coerceAtLeast(0.001f)
        val maxStrength = (ModuleEnvironmentFog.strength / 100f).coerceIn(0f, 1f)
        val tintMix = (ModuleEnvironmentFog.tintStrength / 100f).coerceIn(0f, 1f)
        val clientColorFlag = if (ModuleEnvironmentFog.colorTint && tintMix > 0.001f) 1f else 0f
        val fogSkyFlag = if (ModuleEnvironmentFog.fogSky) 1f else 0f

        compRing.rotate()
        val compSlice = compRing.currentBuffer().slice()
        compSlice.writeStd140 {
            putVec4(invViewProjMat.m00(), invViewProjMat.m01(), invViewProjMat.m02(), invViewProjMat.m03())
            putVec4(invViewProjMat.m10(), invViewProjMat.m11(), invViewProjMat.m12(), invViewProjMat.m13())
            putVec4(invViewProjMat.m20(), invViewProjMat.m21(), invViewProjMat.m22(), invViewProjMat.m23())
            putVec4(invViewProjMat.m30(), invViewProjMat.m31(), invViewProjMat.m32(), invViewProjMat.m33())
            putVec4((camPos.x - px).toFloat(), (camPos.y - py).toFloat(), (camPos.z - pz).toFloat(), maxStrength)
            putVec4(startDist, fadeWidth, tintMix, clientColorFlag)
            putVec4(clipZScale, clipZBias, reversedZ, fogSkyFlag)
            putVec4(c1[0], c1[1], c1[2], 1f)
            putVec4(c2[0], c2[1], c2[2], 1f)
            putVec4(c3[0], c3[1], c3[2], 1f)
            putVec4(c4[0], c4[1], c4[2], 1f)
        }

        // Final Pass: Alpha blend blurred (+ 4-corner dithered gradient tinted) fog onto sharp main scene
        mainTarget.createRenderPass({ "$LABEL Composite" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Composite)
            pass.setUniform("BlurSampler", blurredView, linearSampler)
            pass.setUniform("DepthSampler", depthView, nearestSampler)
            pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG.uboName, compSlice)
            pass.draw(3, 1, 0, 0)
        }
    }

    private fun resolveGradientColors() {
        when (ModuleEnvironmentFog.tintPreset) {
            ModuleEnvironmentFog.TintPreset.CUSTOM -> {
                setColor(c1, ModuleEnvironmentFog.colorBottomLeft.r, ModuleEnvironmentFog.colorBottomLeft.g, ModuleEnvironmentFog.colorBottomLeft.b)
                setColor(c2, ModuleEnvironmentFog.colorTopLeft.r, ModuleEnvironmentFog.colorTopLeft.g, ModuleEnvironmentFog.colorTopLeft.b)
                setColor(c3, ModuleEnvironmentFog.colorBottomRight.r, ModuleEnvironmentFog.colorBottomRight.g, ModuleEnvironmentFog.colorBottomRight.b)
                setColor(c4, ModuleEnvironmentFog.colorTopRight.r, ModuleEnvironmentFog.colorTopRight.g, ModuleEnvironmentFog.colorTopRight.b)
            }
            ModuleEnvironmentFog.TintPreset.CYAN_ICE -> {
                setColor(c1, 0x6E, 0xC8, 0xFF)
                setColor(c2, 0xA6, 0xE1, 0xFF)
                setColor(c3, 0x88, 0xB8, 0xFF)
                setColor(c4, 0xD2, 0xEE, 0xFF)
            }
            ModuleEnvironmentFog.TintPreset.LAVENDER -> {
                setColor(c1, 0x9C, 0x7A, 0xFF)
                setColor(c2, 0xD6, 0xB4, 0xFF)
                setColor(c3, 0x76, 0x9B, 0xFF)
                setColor(c4, 0xF0, 0xD8, 0xFF)
            }
            ModuleEnvironmentFog.TintPreset.SUNSET -> {
                setColor(c1, 0xFF, 0x8A, 0x66)
                setColor(c2, 0xFF, 0xC8, 0x96)
                setColor(c3, 0xD9, 0x6B, 0xA8)
                setColor(c4, 0xFF, 0xDF, 0xC4)
            }
            ModuleEnvironmentFog.TintPreset.RAINBOW -> {
                val baseHue = ((Util.getMillis() * 0.001) * ModuleEnvironmentFog.rainbowSpeed).toFloat()
                hsvToRgb(baseHue, 0.48f, 0.96f, c1)
                hsvToRgb(baseHue + 0.14f, 0.42f, 1.00f, c2)
                hsvToRgb(baseHue + 0.28f, 0.48f, 0.96f, c3)
                hsvToRgb(baseHue + 0.42f, 0.40f, 1.00f, c4)
            }
        }
    }

    private fun setColor(dst: FloatArray, r: Int, g: Int, b: Int) {
        dst[0] = (r and 0xFF) / 255f
        dst[1] = (g and 0xFF) / 255f
        dst[2] = (b and 0xFF) / 255f
    }

    private fun hsvToRgb(hue: Float, sat: Float, value: Float, dst: FloatArray) {
        val h = (hue - floor(hue)) * 6f
        val i = floor(h).toInt()
        val f = h - i
        val p = value * (1f - sat)
        val q = value * (1f - sat * f)
        val t = value * (1f - sat * (1f - f))
        when (i % 6) {
            0 -> { dst[0] = value; dst[1] = t; dst[2] = p }
            1 -> { dst[0] = q; dst[1] = value; dst[2] = p }
            2 -> { dst[0] = p; dst[1] = value; dst[2] = t }
            3 -> { dst[0] = p; dst[1] = q; dst[2] = value }
            4 -> { dst[0] = t; dst[1] = p; dst[2] = value }
            else -> { dst[0] = value; dst[1] = p; dst[2] = q }
        }
    }

    @JvmStatic
    fun closeResources() {
        depthCopyTarget.close()
        for (target in downTargets) {
            target.close()
        }
        for (target in upTargets) {
            target.close()
        }
        downRings?.forEach { it.close() }
        downRings = null
        upRings?.forEach { it.close() }
        upRings = null
        compositeRing?.close()
        compositeRing = null
    }

}
