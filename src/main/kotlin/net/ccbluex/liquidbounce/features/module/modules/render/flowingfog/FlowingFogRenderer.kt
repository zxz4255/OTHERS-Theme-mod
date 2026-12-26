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
package net.ccbluex.liquidbounce.features.module.modules.render.flowingfog

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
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
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.util.Mth
import net.minecraft.util.Util
import org.joml.Matrix4f
import org.joml.Matrix4fc
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * High-performance, silky, strictly depth-occluded (`绝不穿墙`) Volumetric Flowing Fog renderer:
 * 1. Direct `mainTarget.depthTextureView` binding across `useDepthAttachment = false` passes
 *    (eliminates full-screen depth blit bandwidth & VRAM while avoiding MobileGLues depth-copy format faults).
 * 2. `0.38x` low-resolution 8-step stratified C2 volumetric raymarch with analytical trigonometric curl warp
 *    (cuts 3D noise evaluations by >3x and low-res pixel count by 42% with even softer cloud wisps).
 * 3. Scalar 3-op linear-Z reconstruction (`proj32 / (zNdc + proj22)`) + max 2 rotated bilateral blur passes
 *    and early-out `2x2` texel-snapped Joint-Bilateral Bilinear Upsample (eliminates ~60M `mat4 * vec4` ops).
 */
object FlowingFogRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} FlowingFog"
    private const val MAX_BLUR_PASSES = 2
    private const val LOW_RES_SCALE = 0.38f

    private val fogTargetA = LazyRenderTargetHolder("$LABEL Low A", useDepth = false)
    private val fogTargetB = LazyRenderTargetHolder("$LABEL Low B", useDepth = false)

    private var marchRing: MappableRingBuffer? = null
    private var blurRings: Array<MappableRingBuffer>? = null
    private var upsampleRing: MappableRingBuffer? = null

    private val viewProjMat = Matrix4f()
    private val invViewProjMat = Matrix4f()
    private val startMs = Util.getMillis()

    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }

    @JvmStatic
    fun requiresConsistentWorldDepth(): Boolean = ModuleFlowingFog.running

    private fun ensureRings() {
        if (marchRing == null) {
            marchRing = ClientUniformDefine.FLOWING_FOG.createRingBuffer(Supplier { "$LABEL March UBO" })
            blurRings = Array(MAX_BLUR_PASSES) { i ->
                ClientUniformDefine.FLOWING_FOG.createRingBuffer(Supplier { "$LABEL Blur UBO $i" })
            }
            upsampleRing = ClientUniformDefine.FLOWING_FOG.createRingBuffer(Supplier { "$LABEL Upsample UBO" })
        }
    }

    @JvmStatic
    fun render(
        cameraState: CameraRenderState,
        projectionMatrix: Matrix4fc,
        mainTarget: RenderTarget,
        partialTicks: Float,
    ) {
        if (!ModuleFlowingFog.running) return
        val player = mc.player ?: return
        if (mc.level == null) return

        val width = mainTarget.width
        val height = mainTarget.height
        val depthView = mainTarget.depthTextureView ?: return
        if (width < 4 || height < 4 || mainTarget.colorTextureView == null) {
            return
        }

        if (ModuleFlowingFog.density <= 0.001f) return

        try {
            ensureRings()
            val mRing = marchRing ?: return
            val bRings = blurRings ?: return
            val uRing = upsampleRing ?: return

            val lowW = max(2, (width * LOW_RES_SCALE).roundToInt())
            val lowH = max(2, (height * LOW_RES_SCALE).roundToInt())
            var curTarget = fogTargetA.initAndGetNoClear(lowW, lowH)

            val proj = cameraState.projectionMatrix
            viewProjMat.set(proj).mul(cameraState.viewRotationMatrix)
            invViewProjMat.set(viewProjMat).invert()

            val proj22 = proj.m22()
            val proj32 = proj.m32()
            val zeroToOne = abs(proj22) < 0.25f
            val clipZScale = if (zeroToOne) 1f else 2f
            val clipZBias = if (zeroToOne) 0f else -1f
            val reversedZ = if (proj32 > 0f) 1f else 0f

            val camPos = cameraState.pos
            val playerBaseY = Mth.lerp(partialTicks.toDouble(), player.yo, player.y).toFloat()
            val timeSec = ((Util.getMillis() - startMs) % 3_600_000L) * 0.001f

            val blur01 = (ModuleFlowingFog.blur * 0.01f).coerceIn(0f, 1f)
            val softness01 = (ModuleFlowingFog.softness * 0.01f).coerceIn(0f, 1f)

            val (nr, ng, nb, fr, fg, fb) = resolveColors()
            val lowWf = lowW.toFloat()
            val lowHf = lowH.toFloat()

            fun writeUbo(ring: MappableRingBuffer, signedBlurRadiusPx: Float): GpuBufferSlice {
                ring.rotate()
                val slice = ring.currentBuffer().slice()
                slice.writeStd140 {
                    // 1..4: uInvVp0..uInvVp3
                    putVec4(invViewProjMat.m00(), invViewProjMat.m01(), invViewProjMat.m02(), invViewProjMat.m03())
                    putVec4(invViewProjMat.m10(), invViewProjMat.m11(), invViewProjMat.m12(), invViewProjMat.m13())
                    putVec4(invViewProjMat.m20(), invViewProjMat.m21(), invViewProjMat.m22(), invViewProjMat.m23())
                    putVec4(invViewProjMat.m30(), invViewProjMat.m31(), invViewProjMat.m32(), invViewProjMat.m33())
                    // 5: uCamPosAndTime
                    putVec4(camPos.x.toFloat(), camPos.y.toFloat(), camPos.z.toFloat(), timeSec)
                    // 6: uFogRange
                    putVec4(
                        ModuleFlowingFog.startDistance,
                        ModuleFlowingFog.maxRange,
                        ModuleFlowingFog.density,
                        ModuleFlowingFog.clumpiness,
                    )
                    // 7: uHeightAndWind
                    putVec4(
                        playerBaseY,
                        ModuleFlowingFog.heightFalloff,
                        ModuleFlowingFog.windSpeed,
                        ModuleFlowingFog.noiseScale,
                    )
                    // 8: uDepthParams
                    putVec4(clipZScale, clipZBias, reversedZ, ModuleFlowingFog.skyFogCap)
                    // 9: uColorNear (w = lowW)
                    putVec4(nr, ng, nb, lowWf)
                    // 10: uColorFar (w = lowH)
                    putVec4(fr, fg, fb, lowHf)
                    // 11: uBlurParams (x = signedBlurRadiusPx, y = softness01, z = proj22, w = proj32)
                    putVec4(signedBlurRadiusPx, softness01, proj22, proj32)
                }
                return slice
            }

            // Pass 1: 0.38x resolution 8-step stratified C2 volumetric raymarch
            val marchSlice = writeUbo(mRing, 0f)
            curTarget.createRenderPass({ "$LABEL March" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.FlowingFog.March)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform(ClientUniformDefine.FLOWING_FOG.uboName, marchSlice)
                pass.draw(3, 1, 0, 0)
            }

            // Pass 2: Max 2-pass Texel-Snapped Joint-Bilateral Spatial Blur (axis cross -> rotated diagonal)
            val passCount = when {
                blur01 <= 0.02f -> 0
                blur01 <= 0.48f -> 1
                else -> 2
            }
            val baseRadius = (0.70f + blur01 * 2.15f) * (0.85f + 0.30f * softness01)

            for (p in 0 until passCount) {
                val srcView = curTarget.colorTextureView ?: return
                val nextTarget = if (curTarget === fogTargetA.get()) {
                    fogTargetB.initAndGetNoClear(lowW, lowH)
                } else {
                    fogTargetA.initAndGetNoClear(lowW, lowH)
                }
                // Positive radius = axis cross + diagonals; negative radius = rotated 26.5-deg kernel
                val signedRadius = if (p == 0) baseRadius else -(baseRadius * 1.55f)
                val blurSlice = writeUbo(bRings[p], signedRadius)
                nextTarget.createRenderPass({ "$LABEL Blur $p" }, useDepthAttachment = false).use { pass ->
                    pass.setPipeline(ClientRenderPipelines.FlowingFog.Blur)
                    pass.setUniform("FogSampler", srcView, nearestSampler)
                    pass.setUniform("DepthSampler", depthView, nearestSampler)
                    pass.setUniform(ClientUniformDefine.FLOWING_FOG.uboName, blurSlice)
                    pass.draw(3, 1, 0, 0)
                }
                curTarget = nextTarget
            }

            val finalLowView = curTarget.colorTextureView ?: return

            // Pass 3: Full-resolution early-out 2x2 Joint-Bilateral Bilinear Upsample onto mainTarget
            val upSlice = writeUbo(uRing, baseRadius)
            mainTarget.createRenderPass({ "$LABEL BilateralUpsample" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.FlowingFog.Upsample)
                pass.setUniform("FogLowSampler", finalLowView, nearestSampler)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform(ClientUniformDefine.FLOWING_FOG.uboName, upSlice)
                pass.draw(3, 1, 0, 0)
            }
        } catch (t: Throwable) {
            logger.warn("[FlowingFog] Render error", t)
        }
    }

    private data class SixFloats(
        val nr: Float, val ng: Float, val nb: Float,
        val fr: Float, val fg: Float, val fb: Float,
    )

    private fun resolveColors(): SixFloats = when (ModuleFlowingFog.preset) {
        ModuleFlowingFog.FogPreset.MISTY_WHITE ->
            SixFloats(0.93f, 0.96f, 1.00f, 0.72f, 0.80f, 0.94f)
        ModuleFlowingFog.FogPreset.VIOLET_PHAROS ->
            SixFloats(0.86f, 0.70f, 1.00f, 0.58f, 0.38f, 0.88f)
        ModuleFlowingFog.FogPreset.EMERALD_ABYSS ->
            SixFloats(0.62f, 0.98f, 0.82f, 0.16f, 0.58f, 0.44f)
        ModuleFlowingFog.FogPreset.MOONLIT_CYAN ->
            SixFloats(0.72f, 0.92f, 1.00f, 0.34f, 0.62f, 0.92f)
        ModuleFlowingFog.FogPreset.CUSTOM -> {
            val n = ModuleFlowingFog.customNearColor
            val f = ModuleFlowingFog.customFarColor
            SixFloats(
                (n.r and 0xFF) / 255f, (n.g and 0xFF) / 255f, (n.b and 0xFF) / 255f,
                (f.r and 0xFF) / 255f, (f.g and 0xFF) / 255f, (f.b and 0xFF) / 255f,
            )
        }
    }

    @JvmStatic
    fun closeResources() {
        fogTargetA.close()
        fogTargetB.close()
        marchRing?.close(); marchRing = null
        blurRings?.forEach { it.close() }; blurRings = null
        upsampleRing?.close(); upsampleRing = null
    }
}
