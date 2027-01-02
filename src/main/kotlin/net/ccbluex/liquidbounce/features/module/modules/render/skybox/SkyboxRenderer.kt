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
@file:Suppress("MagicNumber")

package net.ccbluex.liquidbounce.features.module.modules.render.skybox

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.gpuDevice
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.write
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import org.joml.Matrix4f
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.function.Supplier
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * MC 26.3 RenderPearl procedural FBM cloud sky renderer (`onyx_sky.vsh` / `onyx_sky.fsh`).
 *
 * Losslessly optimized:
 * - Replaces the 6,912-vertex (82.9 KB, 2,304-triangle) UV sphere mesh with a 3-vertex (36-byte, 1-triangle)
 *   fullscreen inverse-VP ray pass, eliminating vertex transformation overhead and zenith/nadir sliver-triangle
 *   quad overshading while producing exact analytical world-space view rays at every pixel.
 * - Precomputes Y-axis cloud rotation `sin`/`cos`, FBM octave normalization `invWeightSum`, and cloud drift
 *   vectors once per frame on the CPU instead of per fragment.
 * - Releases the scaled offscreen FBO whenever running at 100% native resolution.
 */
object SkyboxRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} Skybox"
    private const val VERTEX_COUNT = 3
    private const val RETRY_COOLDOWN_NANOS = 2_000_000_000L

    private val scaledTarget = LazyRenderTargetHolder("$LABEL Scaled", useDepth = false)
    private var scaledTargetAllocated = false
    private var uboRing: MappableRingBuffer? = null
    private var rayTriVbo: GpuBuffer? = null
    private var retryAfterNanos = 0L
    private val startNanos = System.nanoTime()

    private val vpMatrix = Matrix4f()
    private val invVpMatrix = Matrix4f()

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }

    fun reset() {
        retryAfterNanos = 0L
    }

    @JvmStatic
    fun closeResources() {
        scaledTarget.close()
        scaledTargetAllocated = false
        uboRing?.close()
        uboRing = null
        rayTriVbo?.close()
        rayTriVbo = null
        retryAfterNanos = 0L
    }

    private fun elapsedSeconds(): Float = ((System.nanoTime() - startNanos) * 1.0e-9).toFloat()

    private fun ensureRayTriBuffer(): GpuBuffer {
        rayTriVbo?.let { return it }

        // Fullscreen clip-space triangle at z_ndc = 0.5 (constant positive W in both Reversed-Z and [-1, 1])
        val byteSize = VERTEX_COUNT * 12
        val buf = ByteBuffer.allocateDirect(byteSize).order(ByteOrder.nativeOrder())
        buf.putFloat(-1.0f).putFloat(-1.0f).putFloat(0.5f)
        buf.putFloat( 3.0f).putFloat(-1.0f).putFloat(0.5f)
        buf.putFloat(-1.0f).putFloat( 3.0f).putFloat(0.5f)
        buf.flip()

        val gpuBuf = gpuDevice.createBuffer(
            Supplier { "$LABEL Fullscreen Ray VBO" },
            GpuBuffer.USAGE_VERTEX or GpuBuffer.USAGE_COPY_DST,
            byteSize.toLong(),
        )
        gpuBuf.slice().write(buf)
        rayTriVbo = gpuBuf
        return gpuBuf
    }

    private var renderScheduled = false

    @JvmStatic
    fun filterVanillaShouldRenderSky(vanillaShouldRenderSky: Boolean): Boolean {
        renderScheduled = false
        if (!vanillaShouldRenderSky || !ModuleSkybox.running) {
            return vanillaShouldRenderSky
        }
        if (System.nanoTime() < retryAfterNanos) {
            return vanillaShouldRenderSky
        }
        val level = mc.level ?: return vanillaShouldRenderSky
        if (mc.player == null || level.dimensionType().hasCeiling()) {
            return vanillaShouldRenderSky
        }
        renderScheduled = true
        return false
    }

    @JvmStatic
    fun renderScheduledPass() {
        if (!renderScheduled) return
        renderScheduled = false
        render()
    }

    @JvmStatic
    fun render(): Boolean {
        if (!ModuleSkybox.running) return false
        if (System.nanoTime() < retryAfterNanos) return false
        val level = mc.level ?: return false
        if (mc.player == null || level.dimensionType().hasCeiling()) return false

        val mainTarget = mc.gameRenderer.mainRenderTarget()
        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW < 2 || fullH < 2 || mainTarget.colorTextureView == null) return false

        return try {
            val cameraState = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
            vpMatrix.set(cameraState.projectionMatrix).mul(cameraState.viewRotationMatrix)
            vpMatrix.invert(invVpMatrix)

            val ring = uboRing ?: ClientUniformDefine.SKYBOX.createRingBuffer(
                Supplier { "$LABEL UBO" }
            ).also { uboRing = it }
            ring.rotate()
            val uboSlice = ring.currentBuffer().slice()

            val elapsed = elapsedSeconds()
            val speed = max(0.01f, ModuleSkybox.animationSpeed)
            val t = elapsed * speed
            val rotation = t * 0.012f
            val cr = cos(rotation)
            val sr = sin(rotation)
            val octaves = ModuleSkybox.quality.octaves.coerceIn(1, 6)
            val invWeightSum = 1.0f / (1.0f - 0.5f.pow(octaves))
            val col = ModuleSkybox.color
            val r = col.r / 255.0f
            val g = col.g / 255.0f
            val b = col.b / 255.0f
            val t05 = t * 0.05f

            uboSlice.writeStd140 {
                putVec4(invVpMatrix.m00(), invVpMatrix.m01(), invVpMatrix.m02(), invVpMatrix.m03())
                putVec4(invVpMatrix.m10(), invVpMatrix.m11(), invVpMatrix.m12(), invVpMatrix.m13())
                putVec4(invVpMatrix.m20(), invVpMatrix.m21(), invVpMatrix.m22(), invVpMatrix.m23())
                putVec4(invVpMatrix.m30(), invVpMatrix.m31(), invVpMatrix.m32(), invVpMatrix.m33())
                putVec4(r, g, b, octaves.toFloat())
                putVec4(t * 0.06f, t * 0.02f, 0.0f, invWeightSum)
                putVec4(1.7f + t05, 9.2f + t05, 3.3f + t05, cr)
                putVec4(r * 0.4f + 0.6f, g * 0.4f + 0.6f, b * 0.4f + 0.6f, sr)
            }

            val vboSlice = ensureRayTriBuffer().slice()
            val resScale = ModuleSkybox.resolutionFraction()

            if (resScale < 0.999f) {
                val sw = max(2, (fullW * resScale).roundToInt())
                val sh = max(2, (fullH * resScale).roundToInt())
                val offscreen = scaledTarget.initAndGet(sw, sh)
                scaledTargetAllocated = true
                drawSkyPass(offscreen, vboSlice, uboSlice)
                val scaledView = offscreen.colorTextureView ?: return false
                mainTarget.createRenderPass({ "$LABEL Blit" }, useDepthAttachment = false).use { pass ->
                    pass.setPipeline(ClientRenderPipelines.Skybox.Blit)
                    pass.setUniform("texture0", scaledView, linearSampler)
                    pass.draw(3, 1, 0, 0)
                }
            } else {
                if (scaledTargetAllocated) {
                    scaledTarget.close()
                    scaledTargetAllocated = false
                }
                drawSkyPass(mainTarget, vboSlice, uboSlice)
            }
            true
        } catch (t: Throwable) {
            retryAfterNanos = System.nanoTime() + RETRY_COOLDOWN_NANOS
            logger.warn("SkyboxRenderer pass failed; retrying in 2s", t)
            false
        }
    }

    private fun drawSkyPass(
        target: RenderTarget,
        vboSlice: GpuBufferSlice,
        uboSlice: GpuBufferSlice,
    ) {
        target.createRenderPass({ "$LABEL Dome" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.Skybox.Dome)
            pass.setUniform(ClientUniformDefine.SKYBOX.uboName, uboSlice)
            pass.setVertexBuffer(0, vboSlice)
            pass.draw(VERTEX_COUNT, 1, 0, 0)
        }
    }
}
