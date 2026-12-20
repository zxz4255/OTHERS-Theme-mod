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
import com.mojang.renderpearl.api.textures.AddressMode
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
import net.ccbluex.liquidbounce.utils.render.asTexture
import net.ccbluex.liquidbounce.utils.render.readNativeImage
import net.ccbluex.liquidbounce.utils.render.write
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.texture.DynamicTexture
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
 * MC 26.3 RenderPearl sky dome renderer supporting both:
 * - `TokyoShinjuku`: seamless 2048x1024 equirectangular panorama (`tokyo_shinjuku.png`) shaded by
 *   `tokyo_sky.fsh` with PojavLauncher-safe `REPEAT(U) / CLAMP_TO_EDGE(V)` linear non-mipmapped sampling.
 * - `Clouds`: NeoRaven / OpenOnyx procedural FBM cloud dome (`onyx_sky.fsh`).
 */
object SkyboxRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} Skybox"
    private const val TOKYO_RESOURCE_PATH = "skybox/tokyo_shinjuku.png"
    private const val RADIUS = 16.0f
    private const val RINGS = 24
    private const val SEGMENTS = 48
    private const val VERTEX_COUNT = RINGS * SEGMENTS * 6
    private const val RETRY_COOLDOWN_NANOS = 2_000_000_000L

    private val scaledTarget = LazyRenderTargetHolder("$LABEL Scaled", useDepth = false)
    private var uboRing: MappableRingBuffer? = null
    private var domeVbo: GpuBuffer? = null
    private var tokyoTexture: DynamicTexture? = null
    private var tokyoLoadFailed = false
    private var retryAfterNanos = 0L
    private val startNanos = System.nanoTime()

    private val vpMatrix = Matrix4f()

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }

    // Wrap horizontally around 360° equator, clamp vertically at zenith/nadir poles, no mipmaps to avoid atan seam
    private val equirectSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getSampler(
            AddressMode.REPEAT,
            AddressMode.CLAMP_TO_EDGE,
            FilterMode.LINEAR,
            FilterMode.LINEAR,
            false,
        )
    }

    fun reset() {
        retryAfterNanos = 0L
        tokyoLoadFailed = false
    }

    @JvmStatic
    fun closeResources() {
        scaledTarget.close()
        uboRing?.close()
        uboRing = null
        domeVbo?.close()
        domeVbo = null
        tokyoTexture?.close()
        tokyoTexture = null
        tokyoLoadFailed = false
        retryAfterNanos = 0L
    }

    private fun elapsedSeconds(): Float = ((System.nanoTime() - startNanos) * 1.0e-9).toFloat()

    private fun ensureTokyoTexture(): DynamicTexture? {
        tokyoTexture?.let { return it }
        if (tokyoLoadFailed) return null

        return try {
            val image = LiquidBounce.resource(TOKYO_RESOURCE_PATH).use { it.readNativeImage() }
            image.asTexture { "$LABEL Tokyo Shinjuku" }.also {
                tokyoTexture = it
                logger.info("Loaded Tokyo Shinjuku skybox texture (${image.width}x${image.height})")
            }
        } catch (t: Throwable) {
            tokyoLoadFailed = true
            logger.warn("Failed to load $TOKYO_RESOURCE_PATH; falling back to Clouds skybox", t)
            null
        }
    }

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

            val ring = uboRing ?: ClientUniformDefine.SKYBOX.createRingBuffer(
                Supplier { "$LABEL UBO" }
            ).also { uboRing = it }
            ring.rotate()
            val uboSlice = ring.currentBuffer().slice()

            val elapsed = elapsedSeconds()
            val useTokyo = ModuleSkybox.preset == ModuleSkybox.SkyPreset.TOKYO_SHINJUKU
            val tokyoTex = if (useTokyo) ensureTokyoTexture() else null
            val activeTokyoView = if (useTokyo) tokyoTex?.textureView else null

            if (activeTokyoView != null) {
                val tint = ModuleSkybox.tokyoTint
                val yawRad = Math.toRadians(ModuleSkybox.tokyoRotation.toDouble()).toFloat()
                uboSlice.writeStd140 {
                    putVec4(vpMatrix.m00(), vpMatrix.m01(), vpMatrix.m02(), vpMatrix.m03())
                    putVec4(vpMatrix.m10(), vpMatrix.m11(), vpMatrix.m12(), vpMatrix.m13())
                    putVec4(vpMatrix.m20(), vpMatrix.m21(), vpMatrix.m22(), vpMatrix.m23())
                    putVec4(vpMatrix.m30(), vpMatrix.m31(), vpMatrix.m32(), vpMatrix.m33())
                    putVec4(tint.r / 255.0f, tint.g / 255.0f, tint.b / 255.0f, elapsed)
                    putVec4(
                        ModuleSkybox.quality.octaves.toFloat(),
                        1.0f,
                        ModuleSkybox.animationSpeed,
                        yawRad,
                    )
                    putVec4(
                        ModuleSkybox.tokyoBrightness,
                        ModuleSkybox.tokyoAtmosphere,
                        ModuleSkybox.tokyoSaturation,
                        ModuleSkybox.tokyoFogHaze,
                    )
                    putVec4(0.48f, 0.42f, 0.62f, ModuleSkybox.tokyoTintStrength)
                }
            } else {
                val col = ModuleSkybox.color
                uboSlice.writeStd140 {
                    putVec4(vpMatrix.m00(), vpMatrix.m01(), vpMatrix.m02(), vpMatrix.m03())
                    putVec4(vpMatrix.m10(), vpMatrix.m11(), vpMatrix.m12(), vpMatrix.m13())
                    putVec4(vpMatrix.m20(), vpMatrix.m21(), vpMatrix.m22(), vpMatrix.m23())
                    putVec4(vpMatrix.m30(), vpMatrix.m31(), vpMatrix.m32(), vpMatrix.m33())
                    putVec4(col.r / 255.0f, col.g / 255.0f, col.b / 255.0f, elapsed)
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
            }

            val vboSlice = ensureDomeBuffer().slice()
            val resScale = ModuleSkybox.resolutionFraction()

            if (resScale < 0.999f) {
                val sw = max(2, (fullW * resScale).roundToInt())
                val sh = max(2, (fullH * resScale).roundToInt())
                val offscreen = scaledTarget.initAndGet(sw, sh)
                drawDomePass(offscreen, vboSlice, uboSlice, activeTokyoView)
                val scaledView = offscreen.colorTextureView ?: return false
                mainTarget.createRenderPass({ "$LABEL Blit" }, useDepthAttachment = false).use { pass ->
                    pass.setPipeline(ClientRenderPipelines.Skybox.Blit)
                    pass.setUniform("texture0", scaledView, linearSampler)
                    pass.draw(3, 1, 0, 0)
                }
            } else {
                drawDomePass(mainTarget, vboSlice, uboSlice, activeTokyoView)
            }
            true
        } catch (t: Throwable) {
            retryAfterNanos = System.nanoTime() + RETRY_COOLDOWN_NANOS
            logger.warn("SkyboxRenderer pass failed; retrying in 2s", t)
            false
        }
    }

    private fun drawDomePass(
        target: RenderTarget,
        vboSlice: com.mojang.renderpearl.api.buffers.GpuBufferSlice,
        uboSlice: com.mojang.renderpearl.api.buffers.GpuBufferSlice,
        tokyoView: com.mojang.renderpearl.api.textures.GpuTextureView?,
    ) {
        target.createRenderPass({ "$LABEL Dome" }, useDepthAttachment = false).use { pass ->
            if (tokyoView != null) {
                pass.setPipeline(ClientRenderPipelines.Skybox.TokyoDome)
                pass.setUniform(ClientUniformDefine.SKYBOX.uboName, uboSlice)
                pass.setUniform("TokyoSkyTex", tokyoView, equirectSampler)
            } else {
                pass.setPipeline(ClientRenderPipelines.Skybox.Dome)
                pass.setUniform(ClientUniformDefine.SKYBOX.uboName, uboSlice)
            }
            pass.setVertexBuffer(0, vboSlice)
            pass.draw(VERTEX_COUNT, 1, 0, 0)
        }
    }
}
