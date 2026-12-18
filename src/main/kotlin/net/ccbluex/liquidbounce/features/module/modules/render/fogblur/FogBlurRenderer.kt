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
package net.ccbluex.liquidbounce.features.module.modules.render.fogblur

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.material.Theme
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleZoom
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
import org.joml.Matrix4f
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.max

/**
 * 100% faithful port of NeoRaven's `FogBlurRenderer` (`onyx_fog_down`, `onyx_fog_up`, `onyx_fog_composite`).
 *
 * Exact 3-pass pyramid:
 *   1. `scene -> half` (`onyx_fog_down`, `OFFSET = 2.0`)
 *   2. `half -> quarter` (`onyx_fog_down`, `OFFSET = 2.0`)
 *   3. `quarter -> halfUp` (`onyx_fog_up`, `OFFSET = 2.0`)
 *   4. `halfUp -> mainTarget` (`onyx_fog_composite` with horizontal player distance & Onyx Theme primary/tertiary gradient)
 */
object FogBlurRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} FogBlur"
    private const val KAWASE_OFFSET = 2.0f

    private val depthCopyTarget = LazyRenderTargetHolder("$LABEL Depth", useDepth = true)
    private val halfDownTarget = LazyRenderTargetHolder("$LABEL HalfDown", useDepth = false)
    private val quarterTarget = LazyRenderTargetHolder("$LABEL Quarter", useDepth = false)
    private val halfUpTarget = LazyRenderTargetHolder("$LABEL HalfUp", useDepth = false)

    private var downHalfRing: MappableRingBuffer? = null
    private var downQuarterRing: MappableRingBuffer? = null
    private var upHalfRing: MappableRingBuffer? = null
    private var compositeRing: MappableRingBuffer? = null

    private var failed = false
    private val invViewProj = Matrix4f()

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }
    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }

    fun reset() {
        failed = false
    }

    @JvmStatic
    fun closeResources() {
        depthCopyTarget.close()
        halfDownTarget.close()
        quarterTarget.close()
        halfUpTarget.close()
        downHalfRing?.close(); downHalfRing = null
        downQuarterRing?.close(); downQuarterRing = null
        upHalfRing?.close(); upHalfRing = null
        compositeRing?.close(); compositeRing = null
        failed = false
    }

    private fun ensureRings() {
        if (downHalfRing == null) {
            downHalfRing = ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(Supplier { "$LABEL DownHalf UBO" })
        }
        if (downQuarterRing == null) {
            downQuarterRing = ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(Supplier { "$LABEL DownQuarter UBO" })
        }
        if (upHalfRing == null) {
            upHalfRing = ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(Supplier { "$LABEL UpHalf UBO" })
        }
        if (compositeRing == null) {
            compositeRing = ClientUniformDefine.ENVIRONMENT_FOG.createRingBuffer(Supplier { "$LABEL Composite UBO" })
        }
    }

    @JvmStatic
    fun render(
        cameraState: CameraRenderState,
        projectionMatrix: Matrix4f,
        mainTarget: RenderTarget,
        partialTicks: Float,
    ) {
        if (failed || !ModuleFogBlur.running) return
        if (ModuleFogBlur.disableOnZoom && ModuleZoom.running) return
        val player = mc.player ?: return
        if (mc.level == null) return

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        val sceneView = mainTarget.colorTextureView ?: return
        if (fullW <= 1 || fullH <= 1 || !mainTarget.hasDepth()) return

        try {
            ensureRings()
            val dhRing = downHalfRing ?: return
            val dqRing = downQuarterRing ?: return
            val uhRing = upHalfRing ?: return
            val compRing = compositeRing ?: return

            // Compute exact inverse(projection * viewRotation) matching NeoRaven's captured camera matrix
            invViewProj.set(projectionMatrix).mul(cameraState.viewRotationMatrix)
            if (abs(invViewProj.determinant()) < 1.0e-12f) return
            invViewProj.invert()

            val depthCopy = depthCopyTarget.initAndGet(fullW, fullH)
            depthCopy.copyDepthFrom(mainTarget)
            val depthView = depthCopy.depthTextureView ?: return

            val hw = max(1, fullW / 2)
            val hh = max(1, fullH / 2)
            val qw = max(1, hw / 2)
            val qh = max(1, hh / 2)

            // Pass 1: scene -> halfDown
            val halfDown = halfDownTarget.initAndGet(hw, hh)
            dhRing.rotate()
            val dhSlice = dhRing.currentBuffer().slice()
            dhSlice.writeStd140 {
                putVec4(fullW.toFloat(), fullH.toFloat(), KAWASE_OFFSET, 0.0f)
            }
            halfDown.createRenderPass({ "$LABEL Down Half" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Down)
                pass.setUniform("Sampler0", sceneView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, dhSlice)
                pass.draw(3, 1, 0, 0)
            }
            val halfDownView = halfDown.colorTextureView ?: return

            // Pass 2: halfDown -> quarter
            val quarter = quarterTarget.initAndGet(qw, qh)
            dqRing.rotate()
            val dqSlice = dqRing.currentBuffer().slice()
            dqSlice.writeStd140 {
                putVec4(hw.toFloat(), hh.toFloat(), KAWASE_OFFSET, 0.0f)
            }
            quarter.createRenderPass({ "$LABEL Down Quarter" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Down)
                pass.setUniform("Sampler0", halfDownView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, dqSlice)
                pass.draw(3, 1, 0, 0)
            }
            val quarterView = quarter.colorTextureView ?: return

            // Pass 3: quarter -> halfUp (tent filter)
            val halfUp = halfUpTarget.initAndGet(hw, hh)
            uhRing.rotate()
            val uhSlice = uhRing.currentBuffer().slice()
            uhSlice.writeStd140 {
                putVec4(qw.toFloat(), qh.toFloat(), KAWASE_OFFSET, 0.0f)
            }
            halfUp.createRenderPass({ "$LABEL Up Half" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Up)
                pass.setUniform("Sampler0", quarterView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, uhSlice)
                pass.draw(3, 1, 0, 0)
            }
            val blurView = halfUp.colorTextureView ?: return

            // Exact double-precision player-to-camera offset
            val px = Mth.lerp(partialTicks.toDouble(), player.xo, player.x)
            val py = Mth.lerp(partialTicks.toDouble(), player.yo, player.y)
            val pz = Mth.lerp(partialTicks.toDouble(), player.zo, player.z)
            val camPos = cameraState.pos
            val camMinusPlayerX = (camPos.x - px).toFloat()
            val camMinusPlayerY = (camPos.y - py).toFloat()
            val camMinusPlayerZ = (camPos.z - pz).toFloat()

            val proj22 = projectionMatrix.m22()
            val proj32 = projectionMatrix.m32()
            val zeroToOne = abs(proj22) < 0.25f
            val clipZScale = if (zeroToOne) 1.0f else 2.0f
            val clipZBias = if (zeroToOne) 0.0f else -1.0f
            val reversedZ = if (proj32 > 0.0f) 1.0f else 0.0f

            // Exact NeoRaven Onyx Theme primary/tertiary 4-corner colors
            val scheme = Theme.scheme()
            val primary = scheme.primary
            val tertiary = scheme.tertiary
            val pr = ((primary ushr 16) and 0xFF) / 255.0f
            val pg = ((primary ushr 8) and 0xFF) / 255.0f
            val pb = (primary and 0xFF) / 255.0f
            val tr = ((tertiary ushr 16) and 0xFF) / 255.0f
            val tg = ((tertiary ushr 8) and 0xFF) / 255.0f
            val tb = (tertiary and 0xFF) / 255.0f

            compRing.rotate()
            val compSlice = compRing.currentBuffer().slice()
            compSlice.writeStd140 {
                putVec4(invViewProj.m00(), invViewProj.m01(), invViewProj.m02(), invViewProj.m03())
                putVec4(invViewProj.m10(), invViewProj.m11(), invViewProj.m12(), invViewProj.m13())
                putVec4(invViewProj.m20(), invViewProj.m21(), invViewProj.m22(), invViewProj.m23())
                putVec4(invViewProj.m30(), invViewProj.m31(), invViewProj.m32(), invViewProj.m33())
                putVec4(camMinusPlayerX, camMinusPlayerY, camMinusPlayerZ, 1.0f)
                putVec4(
                    ModuleFogBlur.distance,
                    ModuleFogBlur.fade,
                    ModuleFogBlur.tint,
                    if (ModuleFogBlur.clientColor) 1.0f else 0.0f,
                )
                putVec4(clipZScale, clipZBias, reversedZ, 1.0f)
                putVec4(pr, pg, pb, 1.0f)
                putVec4(pr, pg, pb, 1.0f)
                putVec4(tr, tg, tb, 1.0f)
                putVec4(tr, tg, tb, 1.0f)
            }

            mainTarget.createRenderPass({ "$LABEL Composite" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Composite)
                pass.setUniform("BlurSampler", blurView, linearSampler)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG.uboName, compSlice)
                pass.draw(3, 1, 0, 0)
            }
        } catch (t: Throwable) {
            failed = true
            closeResources()
            failed = true
            logger.error("[FogBlur] Disabled after render failure; toggle module to retry", t)
        }
    }

}
