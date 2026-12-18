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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 100% faithful MC 26.3 RenderPearl port of NeoRaven / OpenOnyx's `SkyboxRenderer`.
 *
 * Builds the exact `24 x 48` spherical triangle dome of radius `16.0f` centered on the camera
 * (rotation-only view matrix so the procedural sky pattern stays world-locked), evaluates
 * `onyx_sky.fsh` either directly into `mainRenderTarget` or into a fractional-resolution
 * offscreen target (`Resolution 25%..100%`) with bilinear blit, and cancels vanilla sky rendering.
 */
object SkyboxRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} Skybox"
    private const val RADIUS = 16.0f
    private const val RINGS = 24
    private const val SEGMENTS = 48
    private const val VERTEX_COUNT = RINGS * SEGMENTS * 6

    private val scaledTarget = LazyRenderTargetHolder("$LABEL Scaled", useDepth = false)
    private var uboRing: MappableRingBuffer? = null
    private var domeVbo: GpuBuffer? = null
    private var failed = false
    private val startNanos = System.nanoTime()

    private val vpMatrix = Matrix4f()

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }

    fun reset() {
        failed = false
    }

    @JvmStatic
    fun closeResources() {
        scaledTarget.close()
        uboRing?.close()
        uboRing = null
        domeVbo?.close()
        domeVbo = null
        failed = false
    }

    private fun elapsedSeconds(): Float = ((System.nanoTime() - startNanos) * 1.0e-9).toFloat()

    private fun ensureDomeBuffer(): GpuBuffer {
        domeVbo?.let { return it }

        val byteSize = VERTEX_COUNT * 12
        val buf = ByteBuffer.allocateDirect(byteSize).order(ByteOrder.nativeOrder())

        fun emitVertex(nx: Float, ny: Float, nz: Float) {
            buf.putFloat(nx * RADIUS)
            buf.putFloat(ny * RADIUS)
            buf.putFloat(nz * RADIUS)
        }

        for (ring in 0 until RINGS) {
            val theta0 = (PI * ring / RINGS - PI * 0.5).toFloat()
            val theta1 = (PI * (ring + 1) / RINGS - PI * 0.5).toFloat()
            val y0 = sin(theta0)
            val r0 = cos(theta0)
            val y1 = sin(theta1)
            val r1 = cos(theta1)
            for (segment in 0 until SEGMENTS) {
                val phi0 = (PI * 2.0 * segment / SEGMENTS).toFloat()
                val phi1 = (PI * 2.0 * (segment + 1) / SEGMENTS).toFloat()
                val c0 = cos(phi0)
                val s0 = sin(phi0)
                val c1 = cos(phi1)
                val s1 = sin(phi1)

                emitVertex(r0 * c0, y0, r0 * s0)
                emitVertex(r1 * c0, y1, r1 * s0)
                emitVertex(r1 * c1, y1, r1 * s1)

                emitVertex(r0 * c0, y0, r0 * s0)
                emitVertex(r1 * c1, y1, r1 * s1)
                emitVertex(r0 * c1, y0, r0 * s1)
            }
        }
        buf.flip()

        val gpuBuf = gpuDevice.createBuffer(
            Supplier { "$LABEL Dome VBO" },
            GpuBuffer.USAGE_VERTEX or GpuBuffer.USAGE_COPY_DST,
            byteSize.toLong(),
        )
        gpuBuf.slice().write(buf)
        domeVbo = gpuBuf
        return gpuBuf
    }

    private var renderScheduled = false

    /**
     * Called from `MixinGameRenderer` on `LevelRenderer.render(..., shouldRenderSky, ...)`.
     * When vanilla wants to render the sky (`vanillaShouldRenderSky == true`) and `ModuleSkybox`
     * is active in an open-sky dimension, schedules our custom sky dome pass and suppresses
     * vanilla's sky pass.
     */
    @JvmStatic
    fun filterVanillaShouldRenderSky(vanillaShouldRenderSky: Boolean): Boolean {
        renderScheduled = false
        if (!vanillaShouldRenderSky || failed || !ModuleSkybox.running) {
            return vanillaShouldRenderSky
        }
        val level = mc.level ?: return vanillaShouldRenderSky
        if (mc.player == null || level.dimensionType().hasCeiling()) {
            return vanillaShouldRenderSky
        }
        renderScheduled = true
        return false
    }

    /**
     * Called from `MixinLevelRenderer` immediately after `clearColorAndDepthTextures` clears `mainTarget`,
     * drawing the procedural sky dome before `addMainPass` renders terrain, entities, and weather.
     */
    @JvmStatic
    fun renderScheduledPass() {
        if (!renderScheduled) return
        renderScheduled = false
        render()
    }

    @JvmStatic
    fun render(): Boolean {
        if (failed || !ModuleSkybox.running) return false
        val level = mc.level ?: return false
        if (mc.player == null || level.dimensionType().hasCeiling()) return false

        val mainTarget = mc.gameRenderer.mainRenderTarget()
        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW < 2 || fullH < 2 || mainTarget.colorTextureView == null) return false

        return try {
            val cameraState = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
            vpMatrix.set(cameraState.projectionMatrix).mul(cameraState.viewRotationMatrix)

            val ring = uboRing ?: ClientUniformDefine.SKYBOX.createRingBuffer(
                Supplier { "$LABEL UBO" }
            ).also { uboRing = it }
            ring.rotate()
            val uboSlice = ring.currentBuffer().slice()

            val col = ModuleSkybox.color
            val r = col.r / 255.0f
            val g = col.g / 255.0f
            val b = col.b / 255.0f
            val elapsed = elapsedSeconds()

            uboSlice.writeStd140 {
                putVec4(vpMatrix.m00(), vpMatrix.m01(), vpMatrix.m02(), vpMatrix.m03())
                putVec4(vpMatrix.m10(), vpMatrix.m11(), vpMatrix.m12(), vpMatrix.m13())
                putVec4(vpMatrix.m20(), vpMatrix.m21(), vpMatrix.m22(), vpMatrix.m23())
                putVec4(vpMatrix.m30(), vpMatrix.m31(), vpMatrix.m32(), vpMatrix.m33())
                putVec4(r, g, b, elapsed)
                putVec4(
                    ModuleSkybox.quality.octaves.toFloat(),
                    0.0f,
                    ModuleSkybox.animationSpeed,
                    0.0f,
                )
                putVec4(
                    ModuleSkybox.scale,
                    ModuleSkybox.intensityFraction(),
                    0.0f,
                    0.0f,
                )
                putVec4(0.0f, 0.0f, 0.0f, 0.0f)
            }

            val vboSlice = ensureDomeBuffer().slice()
            val resScale = ModuleSkybox.resolutionFraction()

            if (resScale < 0.999f) {
                val sw = max(2, (fullW * resScale).roundToInt())
                val sh = max(2, (fullH * resScale).roundToInt())
                val offscreen = scaledTarget.initAndGet(sw, sh)
                drawDomePass(offscreen, vboSlice, uboSlice)
                val scaledView = offscreen.colorTextureView ?: return false
                mainTarget.createRenderPass({ "$LABEL Blit" }, useDepthAttachment = false).use { pass ->
                    pass.setPipeline(ClientRenderPipelines.Skybox.Blit)
                    pass.setUniform("texture0", scaledView, linearSampler)
                    pass.draw(3, 1, 0, 0)
                }
            } else {
                drawDomePass(mainTarget, vboSlice, uboSlice)
            }
            true
        } catch (t: Throwable) {
            failed = true
            closeResources()
            logger.warn("SkyboxRenderer disabled after error", t)
            false
        }
    }

    private fun drawDomePass(
        target: RenderTarget,
        vboSlice: com.mojang.renderpearl.api.buffers.GpuBufferSlice,
        uboSlice: com.mojang.renderpearl.api.buffers.GpuBufferSlice,
    ) {
        target.createRenderPass({ "$LABEL Dome" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.Skybox.Dome)
            pass.setUniform(ClientUniformDefine.SKYBOX.uboName, uboSlice)
            pass.setVertexBuffer(0, vboSlice)
            pass.draw(VERTEX_COUNT, 1, 0, 0)
        }
    }
}
