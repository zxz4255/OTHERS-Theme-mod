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
@file:Suppress("MagicNumber", "LongMethod", "TooManyFunctions")

package net.ccbluex.liquidbounce.features.module.modules.render.rainreflection

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.gpuDevice
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.asView
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.levelgen.Heightmap
import org.joml.Matrix4f
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Modern OpenGL / RenderPearl dual-pass ground Screen-Space Reflection (SSR) engine.
 *
 * Replaces the legacy reflection pass completely with:
 * - Exact inverse-projection depth reconstruction (reversed-Z & standard-Z agnostic)
 * - 4-tap minimum-depth finite-difference plane normal (zero wall/entity bleed)
 * - Adaptive linear + binary-refinement ray march with interleaved gradient noise jitter
 * - `128x128` sky-exposure heightmap with direct `writeToTexture` upload & immediate `AlwaysWet` mirrors
 * - Half-resolution ray trace (`ssr_ground_reflect.fsh`) + full-res depth-aware bilateral composite
 *   (`ssr_ground_bilateral.fsh`)
 */
object RainReflectionRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} ModernSSR"
    private const val EXPOSURE_SIZE = 128
    private const val EXPOSURE_HALF = EXPOSURE_SIZE / 2
    private const val MAX_RIPPLES = 8
    private const val RIPPLE_LIFETIME_SEC = 2.2f

    private val sceneCopyTarget = LazyRenderTargetHolder("$LABEL SceneCopy", useDepth = false)
    private val halfReflectTarget = LazyRenderTargetHolder("$LABEL HalfReflect", useDepth = false)

    private var exposureImage: NativeImage? = null
    private var exposureTex: GpuTexture? = null
    private var exposureView: GpuTextureView? = null
    private var exposureOriginX = Int.MIN_VALUE
    private var exposureOriginZ = Int.MIN_VALUE
    private var exposureBaseY = 64.0
    private var exposureValid = false
    private var exposureDirty = true
    private var exposureRefreshTicks = 0

    private var traceUboRing: MappableRingBuffer? = null
    private var compositeUboRing: MappableRingBuffer? = null

    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }
    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }

    // Dynamic sky/fog colors updated from MixinSkyRenderer / MixinLevelRenderer
    private var skyR = 0.42f
    private var skyG = 0.56f
    private var skyB = 0.78f
    private var fogR = 0.58f
    private var fogG = 0.68f
    private var fogB = 0.80f

    // Wetness accumulation state & dynamic footfall ripples
    private var wetness = 0.0f
    private var disabledAfterError = false
    private val startNanos = System.nanoTime()
    private var lastFrameNanos = 0L

    private class Ripple(var x: Double = 0.0, var y: Double = 0.0, var z: Double = 0.0, var birthSec: Float = -100f)

    private val ripples = Array(MAX_RIPPLES) { Ripple() }
    private var nextRippleIdx = 0
    private var lastFootX = Double.NaN
    private var lastFootZ = Double.NaN
    private var footAccumDist = 0.0

    // Reusable matrix scratch buffers (render thread only)
    private val invProj = Matrix4f()
    private val viewRot = Matrix4f()
    private val invViewRot = Matrix4f()

    @JvmStatic
    fun updateSkyColor(r: Float, g: Float, b: Float) {
        skyR = r.coerceIn(0f, 1f)
        skyG = g.coerceIn(0f, 1f)
        skyB = b.coerceIn(0f, 1f)
    }

    @JvmStatic
    fun updateFogColor(r: Float, g: Float, b: Float) {
        fogR = r.coerceIn(0f, 1f)
        fogG = g.coerceIn(0f, 1f)
        fogB = b.coerceIn(0f, 1f)
    }

    fun reset() {
        disabledAfterError = false
        exposureDirty = true
        exposureValid = false
        exposureRefreshTicks = 0
        lastFrameNanos = 0L
        lastFootX = Double.NaN
        lastFootZ = Double.NaN
        footAccumDist = 0.0
        for (r in ripples) r.birthSec = -100f
    }

    fun clearSurface() {
        exposureValid = false
        exposureDirty = true
    }

    fun invalidateCache() {
        exposureOriginX = Int.MIN_VALUE
        exposureOriginZ = Int.MIN_VALUE
        exposureValid = false
        exposureDirty = true
        wetness = if (ModuleRainReflections.alwaysWet) 1.0f else 0.0f
        lastFootX = Double.NaN
        lastFootZ = Double.NaN
        for (r in ripples) r.birthSec = -100f
    }

    /**
     * Updates the `128x128` outdoor sky-exposure heightmap and spawns dynamic player footfall
     * splash ripples on tick boundaries.
     */
    fun tickSurface(level: ClientLevel) {
        val player = mc.player ?: return
        val nowSec = ((System.nanoTime() - startNanos) * 1.0e-9).toFloat()

        // Spawn expanding ripple rings as player walks/runs/lands on wet ground
        if (player.onGround()) {
            if (lastFootX.isNaN()) {
                lastFootX = player.x
                lastFootZ = player.z
            } else {
                val dx = player.x - lastFootX
                val dz = player.z - lastFootZ
                val step = hypot(dx, dz)
                if (step < 8.0) {
                    footAccumDist += step
                    if (footAccumDist >= 0.92) {
                        footAccumDist = 0.0
                        spawnRipple(player.x, player.y, player.z, nowSec)
                    }
                }
                lastFootX = player.x
                lastFootZ = player.z
            }
        } else {
            lastFootX = player.x
            lastFootZ = player.z
        }

        // Smooth wetness update (AlwaysWet holds full 1.0 mirror coat instantaneously)
        val rainAmt = level.getRainLevel(1.0f).coerceIn(0f, 1f)
        val targetWet = if (ModuleRainReflections.alwaysWet) 1.0f else rainAmt
        val rate = if (targetWet > wetness) 0.035f else 0.008f
        wetness = (wetness + (targetWet - wetness) * rate).coerceIn(0f, 1f)

        val originX = floor(player.x).toInt() - EXPOSURE_HALF
        val originZ = floor(player.z).toInt() - EXPOSURE_HALF
        val moved = abs(originX - exposureOriginX) >= 8 || abs(originZ - exposureOriginZ) >= 8
        exposureRefreshTicks++
        if (!exposureDirty && !moved && exposureRefreshTicks < 20) return
        exposureRefreshTicks = 0
        exposureDirty = false

        val img = exposureImage ?: NativeImage(EXPOSURE_SIZE, EXPOSURE_SIZE, false).also { exposureImage = it }
        exposureOriginX = originX
        exposureOriginZ = originZ
        exposureBaseY = floor(player.y)
        val baseLow = exposureBaseY - 48.0

        for (lz in 0 until EXPOSURE_SIZE) {
            val wz = originZ + lz
            val cz = wz shr 4
            for (lx in 0 until EXPOSURE_SIZE) {
                val wx = originX + lx
                val cx = wx shr 4
                val chunk = level.getChunk(cx, cz, ChunkStatus.FULL, false)
                if (chunk == null) {
                    img.setPixelABGR(lx, lz, 0x00000000)
                    continue
                }
                val topY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx and 15, wz and 15)
                val heightNorm = (((topY - baseLow) / 96.0).coerceIn(0.0, 1.0) * 255.0).roundToInt()
                val r = heightNorm.coerceIn(0, 255)
                val g = 255 // Open-sky column recorded directly by top heightmap
                val b = 255
                val a = 255
                val abgr = (a shl 24) or (b shl 16) or (g shl 8) or r
                img.setPixelABGR(lx, lz, abgr)
            }
        }

        val tex = exposureTex ?: gpuDevice.createTexture(
            Supplier { "$LABEL Exposure" },
            GpuTexture.USAGE_TEXTURE_BINDING or GpuTexture.USAGE_COPY_DST,
            GpuFormat.RGBA8_UNORM,
            EXPOSURE_SIZE,
            EXPOSURE_SIZE,
            1,
            1,
        ).also {
            exposureTex = it
            exposureView = it.asView()
        }
        gpuDevice.createCommandEncoder().writeToTexture(tex, img)
        exposureValid = true
    }

    private fun spawnRipple(x: Double, y: Double, z: Double, nowSec: Float) {
        val r = ripples[nextRippleIdx]
        r.x = x
        r.y = y
        r.z = z
        r.birthSec = nowSec
        nextRippleIdx = (nextRippleIdx + 1) % MAX_RIPPLES
    }

    @JvmStatic
    fun render(
        cameraState: CameraRenderState,
        projectionMatrix: Matrix4f,
        mainTarget: RenderTarget,
        partialTicks: Float,
    ) {
        if (disabledAfterError || !ModuleRainReflections.running) return
        val level = mc.level ?: return
        if (level.dimensionType().hasCeiling()) return

        val tracePipe = RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.RainReflection.Trace)
        val compPipe = RenderSystem.getCompiledPipelineNullable(ClientRenderPipelines.RainReflection.Composite)
        if (tracePipe == null || compPipe == null) return

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW < 4 || fullH < 4 || !mainTarget.hasDepth()) return
        val depthView = mainTarget.depthTextureView ?: return

        val nowNanos = System.nanoTime()
        val nowSec = ((nowNanos - startNanos) * 1.0e-9).toFloat()
        val dt = if (lastFrameNanos == 0L) 0.016f else ((nowNanos - lastFrameNanos) * 1.0e-9).toFloat().coerceIn(0f, 0.25f)
        lastFrameNanos = nowNanos

        val rainLevel = level.getRainLevel(partialTicks).coerceIn(0f, 1f)
        val alwaysWet = ModuleRainReflections.alwaysWet
        if (alwaysWet) {
            wetness = 1.0f
        } else {
            val rate = if (rainLevel > wetness) 0.35f else 0.08f
            wetness = (wetness + (rainLevel - wetness) * min(1f, dt * rate)).coerceIn(0f, 1f)
        }
        if (!alwaysWet && wetness <= 0.015f) return

        runCatching {
            val sceneCopy = sceneCopyTarget.initAndGetNoClear(fullW, fullH)
            sceneCopy.copyColorFrom(mainTarget)
            val sceneView = sceneCopy.colorTextureView ?: return

            val halfW = max(2, fullW / 2)
            val halfH = max(2, fullH / 2)
            val halfReflect = halfReflectTarget.initAndGetNoClear(halfW, halfH)
            val halfView = halfReflect.colorTextureView ?: return

            val expView = exposureView ?: sceneView

            // Exact projection & camera basis (handles MC 26.3 reversed-Z automatically!)
            invProj.set(projectionMatrix).invert()
            viewRot.set(cameraState.viewRotationMatrix)
            invViewRot.set(viewRot).invert()

            // Detect reversed-Z from projection matrix depth terms (MC 26.3 uses reversed-Z near=1, far=0)
            val reversedZ = projectionMatrix.m22() >= 0.0f
            val cinematic = ModuleRainReflections.quality == ModuleRainReflections.ReflectionQuality.CINEMATIC_SSR
            val stepCount = if (cinematic) 24f else 14f
            val binSteps = if (cinematic) 6f else 4f
            val maxRayDist = min(cameraState.depthFar * 0.65f, if (cinematic) 110f else 68f).coerceAtLeast(32f)

            val traceRing = traceUboRing ?: ClientUniformDefine.RAIN_REFLECTION_TRACE.createRingBuffer(
                Supplier { "$LABEL Trace UBO" }
            ).also { traceUboRing = it }
            val compRing = compositeUboRing ?: ClientUniformDefine.RAIN_REFLECTION_COMPOSITE.createRingBuffer(
                Supplier { "$LABEL Composite UBO" }
            ).also { compositeUboRing = it }

            traceRing.rotate()
            val traceSlice = traceRing.currentBuffer().slice()
            val camPos = cameraState.pos
            val expValidFlag = if (exposureValid && exposureTex != null) 1.0f else 0.0f

            traceSlice.writeStd140 {
                // uProj (4 vec4)
                putVec4(projectionMatrix.m00(), projectionMatrix.m01(), projectionMatrix.m02(), projectionMatrix.m03())
                putVec4(projectionMatrix.m10(), projectionMatrix.m11(), projectionMatrix.m12(), projectionMatrix.m13())
                putVec4(projectionMatrix.m20(), projectionMatrix.m21(), projectionMatrix.m22(), projectionMatrix.m23())
                putVec4(projectionMatrix.m30(), projectionMatrix.m31(), projectionMatrix.m32(), projectionMatrix.m33())
                // uInvProj (4 vec4)
                putVec4(invProj.m00(), invProj.m01(), invProj.m02(), invProj.m03())
                putVec4(invProj.m10(), invProj.m11(), invProj.m12(), invProj.m13())
                putVec4(invProj.m20(), invProj.m21(), invProj.m22(), invProj.m23())
                putVec4(invProj.m30(), invProj.m31(), invProj.m32(), invProj.m33())
                // uViewRot (4 vec4)
                putVec4(viewRot.m00(), viewRot.m01(), viewRot.m02(), viewRot.m03())
                putVec4(viewRot.m10(), viewRot.m11(), viewRot.m12(), viewRot.m13())
                putVec4(viewRot.m20(), viewRot.m21(), viewRot.m22(), viewRot.m23())
                putVec4(viewRot.m30(), viewRot.m31(), viewRot.m32(), viewRot.m33())
                // uInvViewRot (4 vec4)
                putVec4(invViewRot.m00(), invViewRot.m01(), invViewRot.m02(), invViewRot.m03())
                putVec4(invViewRot.m10(), invViewRot.m11(), invViewRot.m12(), invViewRot.m13())
                putVec4(invViewRot.m20(), invViewRot.m21(), invViewRot.m22(), invViewRot.m23())
                putVec4(invViewRot.m30(), invViewRot.m31(), invViewRot.m32(), invViewRot.m33())
                // uCameraPos
                putVec4(camPos.x.toFloat(), camPos.y.toFloat(), camPos.z.toFloat(), exposureBaseY.toFloat())
                // uTimeAndMode
                putVec4(nowSec, wetness, ModuleRainReflections.intensity, if (cinematic) 1.0f else 0.0f)
                // uResolution
                putVec4(fullW.toFloat(), fullH.toFloat(), 1.0f / fullW.toFloat(), 1.0f / fullH.toFloat())
                // uSkyColor (a = alwaysWetFlag)
                putVec4(skyR, skyG, skyB, if (alwaysWet) 1.0f else 0.0f)
                // uFogColor (a = rainLevel)
                putVec4(fogR, fogG, fogB, rainLevel)
                // uExposureBounds
                putVec4(exposureOriginX.toFloat(), exposureOriginZ.toFloat(), 1.0f / EXPOSURE_SIZE.toFloat(), expValidFlag)
                // uDepthConfig
                putVec4(if (reversedZ) 1.0f else 0.0f, maxRayDist, stepCount, binSteps)
                // uRipples[8]
                for (i in 0 until MAX_RIPPLES) {
                    val r = ripples[i]
                    val age = nowSec - r.birthSec
                    if (age in 0f..RIPPLE_LIFETIME_SEC) {
                        putVec4(r.x.toFloat(), r.y.toFloat(), r.z.toFloat(), age)
                    } else {
                        putVec4(0f, 0f, 0f, -1f)
                    }
                }
            }

            // Pass 1: Half-resolution depth-raytraced SSR + puddles + ripples
            halfReflect.createRenderPass({ "$LABEL Trace" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(tracePipe)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("ExposureSampler", expView, linearSampler)
                pass.setUniform(ClientUniformDefine.RAIN_REFLECTION_TRACE.uboName, traceSlice)
                pass.draw(3, 1, 0, 0)
            }

            compRing.rotate()
            val compSlice = compRing.currentBuffer().slice()
            val near = 0.05f
            val far = max(cameraState.depthFar, 64f)
            compSlice.writeStd140 {
                // uInvResAndBlur
                putVec4(1.0f / halfW.toFloat(), 1.0f / halfH.toFloat(), if (cinematic) 1.15f else 0.90f, 1.0f)
                // uDepthParams
                putVec4(near, far, if (reversedZ) 1.0f else 0.0f, 0.14f)
                // uCompositeParams
                putVec4(0.18f, 0.08f, 1.0f, 0.0f)
                // uTint (subtle crisp cool-rain reflectance balance)
                putVec4(0.95f, 0.98f, 1.03f, 1.0f)
            }

            // Pass 2: Full-resolution edge-preserving bilateral upsample + premultiplied composite
            mainTarget.createRenderPass({ "$LABEL Composite" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(compPipe)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform("ReflectionSampler", halfView, linearSampler)
                pass.setUniform(ClientUniformDefine.RAIN_REFLECTION_COMPOSITE.uboName, compSlice)
                pass.draw(3, 1, 0, 0)
            }
        }.onFailure { t ->
            disabledAfterError = true
            logger.warn("ModernSSR RainReflectionRenderer disabled after error", t)
        }
    }

    @JvmStatic
    fun closeResources() {
        sceneCopyTarget.close()
        halfReflectTarget.close()
        exposureView?.close(); exposureView = null
        exposureTex?.close(); exposureTex = null
        exposureImage?.close(); exposureImage = null
        traceUboRing?.close(); traceUboRing = null
        compositeUboRing?.close(); compositeUboRing = null
        exposureValid = false
        exposureDirty = true
    }
}
