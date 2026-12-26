/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Ported from xiaozhuhou233/Jello-Next RainReflectionRenderer onto MC 26.3 RenderPearl.
 */
package net.ccbluex.liquidbounce.features.module.modules.render.jello

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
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
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.core.BlockPos
import net.minecraft.world.level.levelgen.Heightmap
import org.joml.Matrix4f
import org.joml.Vector3f
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * Android/Vulkan/OpenGL/GL4ES-safe RenderPearl implementation of Jello-Next's RainReflectionRenderer:
 * - 112x112 DynamicTexture exposure heightmap (refreshed every 10 ticks, zero raw glTexSubImage2D)
 * - Scene + Depth snapshot copies (zero read/write feedback hazard)
 * - Half-res SSR ray-march with puddle noise & raindrop ripples
 * - Depth-aware bilateral composite onto mainTarget
 */
object JelloRainReflectionRenderer : MinecraftShortcuts {
    private const val LABEL = "${LiquidBounce.CLIENT_NAME} JelloRain"
    private const val EXPOSURE_SIZE = 112
    private const val RETRY_COOLDOWN_MS = 2500L

    private val sceneCopyTarget = LazyRenderTargetHolder("$LABEL SceneCopy", useDepth = false)
    private val depthCopyTarget = LazyRenderTargetHolder("$LABEL DepthCopy", useDepth = true)
    private val halfReflTarget = LazyRenderTargetHolder("$LABEL HalfRefl", useDepth = false)

    private var reflRing: MappableRingBuffer? = null
    private var compRing: MappableRingBuffer? = null

    private var exposureTex: DynamicTexture? = null
    private var exposureImage: NativeImage? = null
    private var exposureOriginX = 0
    private var exposureOriginZ = 0
    private var lastExposureTick = -100L

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }
    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }

    private var nextRetryMs = 0L
    private var loggedError = false
    private val startNs = System.nanoTime()

    private val tmpMat = Matrix4f()
    private val tmpX = Vector3f()
    private val tmpY = Vector3f()
    private val tmpZ = Vector3f()

    @JvmStatic
    fun render(mainTarget: RenderTarget, cameraState: CameraRenderState, partialTick: Float) {
        if (!ModuleJelloReflection.running) return
        val level = mc.level ?: return
        val player = mc.player ?: return
        val nowMs = System.currentTimeMillis()
        if (nowMs < nextRetryMs) return

        val rainLevel = level.getRainLevel(partialTick)
        if (!ModuleJelloReflection.alwaysWet && rainLevel <= 0.01f) return

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW <= 0 || fullH <= 0 || mainTarget.colorTextureView == null || !mainTarget.hasDepth()) {
            return
        }

        try {
            ensureRings()
            val rRing = reflRing ?: return
            val cRing = compRing ?: return

            val expView = updateExposure(level, player.x, player.z) ?: return

            val sceneCopy = sceneCopyTarget.initAndGet(fullW, fullH)
            sceneCopy.copyColorFrom(mainTarget)
            val sceneView = sceneCopy.colorTextureView ?: return

            val depthCopy = depthCopyTarget.initAndGet(fullW, fullH)
            depthCopy.copyDepthFrom(mainTarget)
            val depthView = depthCopy.depthTextureView ?: return

            val hw = max(1, fullW / 2)
            val hh = max(1, fullH / 2)

            // Camera basis in MC 26.3: `cameraState.viewRotationMatrix` is world->view (R).
            // In JOML column-major storage (m{col}{row}), world +X/+Y/+Z expressed in view space
            // are COLUMNS 0, 1, 2 of R (fixing the inverted/transposed basis that killed v51/v52 reflections!).
            val viewRot = cameraState.viewRotationMatrix
            val wx0 = viewRot.m00(); val wx1 = viewRot.m01(); val wx2 = viewRot.m02()
            val wy0 = viewRot.m10(); val wy1 = viewRot.m11(); val wy2 = viewRot.m12()
            val wz0 = viewRot.m20(); val wz1 = viewRot.m21(); val wz2 = viewRot.m22()

            val proj = cameraState.projectionMatrix
            val proj00 = proj.m00()
            val proj11 = proj.m11()
            val proj20 = proj.m20()
            val proj21 = proj.m21()
            val proj22 = proj.m22()
            val proj32 = proj.m32()
            val zeroToOne = abs(proj22) < 0.25f
            val clipZScale = if (zeroToOne) 1.0f else 2.0f
            val clipZBias = if (zeroToOne) 0.0f else -1.0f
            val reversedZ = if (proj32 > 0.0f) 1.0f else 0.0f

            val camPos = cameraState.pos
            val expOffX = (camPos.x - exposureOriginX).toFloat()
            val expOffY = camPos.y.toFloat()
            val expOffZ = (camPos.z - exposureOriginZ).toFloat()
            val timeSec = ((System.nanoTime() - startNs) * 1.0e-9).toFloat()

            // Pass 1: Half-res SSR ray-march
            val halfRefl = halfReflTarget.initAndGet(hw, hh)
            rRing.rotate()
            val rSlice = rRing.currentBuffer().slice()
            rSlice.writeStd140 {
                putVec4(1f / fullW, 1f / fullH, proj22, proj32)
                putVec4(proj00, proj11, proj20, proj21)
                putVec4(clipZScale, clipZBias, reversedZ, ModuleJelloReflection.maxDistance)
                putVec4(expOffX, expOffY, expOffZ, EXPOSURE_SIZE.toFloat())
                putVec4(wx0, wx1, wx2, rainLevel)
                putVec4(wy0, wy1, wy2, timeSec)
                putVec4(wz0, wz1, wz2, ModuleJelloReflection.puddleScale)
                putVec4(0.68f, 0.78f, 0.94f, ModuleJelloReflection.strength)
                putVec4(
                    (((camPos.x % 1024.0) + 1024.0) % 1024.0).toFloat(),
                    (((camPos.z % 1024.0) + 1024.0) % 1024.0).toFloat(),
                    ModuleJelloReflection.rippleStrength,
                    if (ModuleJelloReflection.alwaysWet) 1.0f else 0.0f,
                )
            }
            halfRefl.createRenderPass({ "$LABEL Trace" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.JelloRain.Trace)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("ExposureSampler", expView, nearestSampler)
                pass.setUniform(ClientUniformDefine.JELLO_RAIN.uboName, rSlice)
                pass.draw(3, 1, 0, 0)
            }
            val halfView = halfRefl.colorTextureView ?: return

            // Pass 2: Bilateral depth-aware composite back onto mainTarget
            cRing.rotate()
            val cSlice = cRing.currentBuffer().slice()
            cSlice.writeStd140 {
                putVec4(1f / hw, 1f / hh, proj22, proj32)
                putVec4(clipZScale, clipZBias, reversedZ, 1.0f)
            }
            mainTarget.createRenderPass({ "$LABEL Composite" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.JelloRain.Composite)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("ReflectionSampler", halfView, linearSampler)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform(ClientUniformDefine.JELLO_RAIN_COMP.uboName, cSlice)
                pass.draw(3, 1, 0, 0)
            }
            loggedError = false
        } catch (t: Throwable) {
            nextRetryMs = nowMs + RETRY_COOLDOWN_MS
            if (!loggedError) {
                loggedError = true
                logger.error("JelloRainReflection render failed; pausing for ${RETRY_COOLDOWN_MS}ms", t)
            }
        }
    }

    private fun updateExposure(level: ClientLevel, px: Double, pz: Double): com.mojang.renderpearl.api.textures.GpuTextureView? {
        val tick = level.gameTime
        var tex = exposureTex
        var img = exposureImage
        if (tex == null || img == null) {
            img = NativeImage(EXPOSURE_SIZE, EXPOSURE_SIZE, false)
            tex = DynamicTexture(Supplier { "$LABEL Exposure" }, img)
            exposureImage = img
            exposureTex = tex
            lastExposureTick = -100L
        }
        val originX = floor(px).toInt() - EXPOSURE_SIZE / 2
        val originZ = floor(pz).toInt() - EXPOSURE_SIZE / 2
        if (tick - lastExposureTick >= 10L || originX != exposureOriginX || originZ != exposureOriginZ) {
            lastExposureTick = tick
            exposureOriginX = originX
            exposureOriginZ = originZ
            val pos = BlockPos.MutableBlockPos()
            for (z in 0 until EXPOSURE_SIZE) {
                for (x in 0 until EXPOSURE_SIZE) {
                    val wx = originX + x
                    val wz = originZ + z
                    val topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, wx, wz)
                    pos.set(wx, topY - 1, wz)
                    val state = level.getBlockState(pos)
                    val isWater = !state.fluidState.isEmpty
                    val normY = (((topY + 64f) / 384f).coerceIn(0f, 1f) * 255f).toInt()
                    val kind = if (isWater) 128 else 255
                    // ABGR format used by NativeImage.setPixelABGR
                    val abgr = (0xFF shl 24) or (0 shl 16) or (kind shl 8) or normY
                    img.setPixelABGR(x, z, abgr)
                }
            }
            tex.upload()
        }
        return tex.textureView
    }

    private fun ensureRings() {
        if (reflRing == null) {
            reflRing = ClientUniformDefine.JELLO_RAIN.createRingBuffer { "$LABEL Trace UBO" }
        }
        if (compRing == null) {
            compRing = ClientUniformDefine.JELLO_RAIN_COMP.createRingBuffer { "$LABEL Comp UBO" }
        }
    }

    @JvmStatic
    fun closeResources() {
        runCatching { sceneCopyTarget.close() }
        runCatching { depthCopyTarget.close() }
        runCatching { halfReflTarget.close() }
        runCatching { reflRing?.close() }
        runCatching { compRing?.close() }
        reflRing = null
        compRing = null
        runCatching { exposureTex?.close() }
        exposureTex = null
        exposureImage = null
        lastExposureTick = -100L
    }
}
