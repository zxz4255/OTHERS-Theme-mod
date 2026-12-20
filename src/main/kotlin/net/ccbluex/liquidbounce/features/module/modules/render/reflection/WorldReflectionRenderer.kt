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
package net.ccbluex.liquidbounce.features.module.modules.render.reflection

import com.mojang.blaze3d.pipeline.RenderTarget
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
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.core.BlockPos
import net.minecraft.world.level.LightLayer
import org.joml.Matrix4f
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Post-world Screen-Space Reflection (SSR) renderer for [ModuleReflection].
 *
 * Executes at the end of `MixinGameRenderer.hookWorldRender` (after world terrain, entities,
 * outlines, 3D overlays, and atmospheric fog, and strictly before first-person hand & 2D GUI):
 * 1. Preserves intact world depth via [requiresConsistentWorldDepth] in `MixinGameRenderer`.
 * 2. Snapshots `mainTarget` color & depth into dedicated copy targets (zero read/write feedback
 *    hazard across OpenGL 4, Vulkan, Zink, Angle, and MobileGLues/Pojav).
 * 3. Builds a Dual-Kawase blurred half-res scene pyramid for physically-based contact-hardening
 *    roughness (crisp reflections at player feet / tree bases, soft diffusion further away).
 * 4. Executes perspective-correct screen-space ray tracing + 6-step binary refinement + continuous
 *    world-synced atmospheric sky-dome fallback directly onto `mainTarget`.
 */
object WorldReflectionRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} WorldReflection"
    private const val KAWASE_OFFSET = 2.0f
    private const val RETRY_COOLDOWN_NANOS = 2_000_000_000L
    private const val WORLD_WRAP_SECTOR = 16384.0

    private val sceneCopyTarget = LazyRenderTargetHolder("$LABEL SceneCopy", useDepth = false)
    private val depthCopyTarget = LazyRenderTargetHolder("$LABEL DepthCopy", useDepth = true)
    private val halfDownTarget = LazyRenderTargetHolder("$LABEL HalfDown", useDepth = false)
    private val quarterTarget = LazyRenderTargetHolder("$LABEL Quarter", useDepth = false)
    private val halfUpTarget = LazyRenderTargetHolder("$LABEL HalfUp", useDepth = false)

    private var downHalfRing: MappableRingBuffer? = null
    private var downQuarterRing: MappableRingBuffer? = null
    private var upHalfRing: MappableRingBuffer? = null
    private var compositeRing: MappableRingBuffer? = null

    private val viewProjMat = Matrix4f()
    private val invViewProjMat = Matrix4f()
    private val lightCursor = BlockPos.MutableBlockPos()

    private var startEpochNanos = 0L
    private var lastFrameNanos = 0L
    private var smoothedSkyBrightness = 0.90f
    private var retryAfterNanos = 0L

    private fun ensureRings() {
        if (downHalfRing == null) {
            downHalfRing = ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(
                Supplier { "$LABEL DownHalf UBO" }
            )
        }
        if (downQuarterRing == null) {
            downQuarterRing = ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(
                Supplier { "$LABEL DownQuarter UBO" }
            )
        }
        if (upHalfRing == null) {
            upHalfRing = ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(
                Supplier { "$LABEL UpHalf UBO" }
            )
        }
        if (compositeRing == null) {
            compositeRing = ClientUniformDefine.WORLD_REFLECTION.createRingBuffer(
                Supplier { "$LABEL Composite UBO" }
            )
        }
    }

    /**
     * Ensures `LevelRenderer.render(..., consistentDepthRequired)` preserves the world depth
     * attachment rather than clearing it during gizmo/outline passes.
     */
    @JvmStatic
    fun requiresConsistentWorldDepth(): Boolean =
        ModuleReflection.running && ModuleReflection.strength > 0.001f

    @JvmStatic
    fun reset() {
        startEpochNanos = 0L
        lastFrameNanos = 0L
        smoothedSkyBrightness = 0.90f
        retryAfterNanos = 0L
    }

    @JvmStatic
    fun dispose() {
        reset()
        runCatching { sceneCopyTarget.close() }
        runCatching { depthCopyTarget.close() }
        runCatching { halfDownTarget.close() }
        runCatching { quarterTarget.close() }
        runCatching { halfUpTarget.close() }
    }

    @JvmStatic
    fun closeResources() {
        dispose()
        runCatching { downHalfRing?.close() }
        downHalfRing = null
        runCatching { downQuarterRing?.close() }
        downQuarterRing = null
        runCatching { upHalfRing?.close() }
        upHalfRing = null
        runCatching { compositeRing?.close() }
        compositeRing = null
    }

    @JvmStatic
    fun render(cameraState: CameraRenderState, mainTarget: RenderTarget) {
        if (!ModuleReflection.running) return
        val strength = ModuleReflection.strength.coerceIn(0f, 1f)
        if (strength <= 0.001f) return

        val level = mc.level ?: return
        val player = mc.player ?: return

        val nowNanos = System.nanoTime()
        if (nowNanos < retryAfterNanos) return

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW < 2 || fullH < 2) return
        if (mainTarget.colorTextureView == null || mainTarget.depthTextureView == null) return

        try {
            if (startEpochNanos == 0L) {
                startEpochNanos = nowNanos
                lastFrameNanos = nowNanos
            }
            val dtSec = ((nowNanos - lastFrameNanos).coerceIn(0L, 250_000_000L)) * 1e-9f
            lastFrameNanos = nowNanos
            val elapsedSec = ((nowNanos - startEpochNanos) * 1e-9).toFloat()

            updateAmbientBrightness(level, player, dtSec)

            ensureRings()
            val dhRing = downHalfRing ?: return
            val dqRing = downQuarterRing ?: return
            val uhRing = upHalfRing ?: return
            val compRing = compositeRing ?: return

            val linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            val nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)

            // Snapshot sharp scene color & depth safely before writing back to mainTarget
            val sceneCopy = sceneCopyTarget.initAndGetNoClear(fullW, fullH)
            sceneCopy.copyColorFrom(mainTarget)
            val sceneView = sceneCopy.colorTextureView ?: return

            val depthCopy = depthCopyTarget.initAndGetNoClear(fullW, fullH)
            depthCopy.copyDepthFrom(mainTarget)
            val depthView = depthCopy.depthTextureView ?: return

            val hw = max(1, fullW / 2)
            val hh = max(1, fullH / 2)
            val qw = max(1, hw / 2)
            val qh = max(1, hh / 2)

            // Pass 1: Dual-Kawase downsample (sceneCopy -> halfDown)
            val halfDown = halfDownTarget.initAndGetNoClear(hw, hh)
            dhRing.rotate()
            val dhSlice = dhRing.currentBuffer().slice()
            dhSlice.writeStd140 {
                putVec4(fullW.toFloat(), fullH.toFloat(), KAWASE_OFFSET, 0f)
            }
            halfDown.createRenderPass({ "$LABEL Down Half" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Down)
                pass.setUniform("Sampler0", sceneView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, dhSlice)
                pass.draw(3, 1, 0, 0)
            }
            val halfDownView = halfDown.colorTextureView ?: return

            // Pass 2: Dual-Kawase downsample (halfDown -> quarter)
            val quarter = quarterTarget.initAndGetNoClear(qw, qh)
            dqRing.rotate()
            val dqSlice = dqRing.currentBuffer().slice()
            dqSlice.writeStd140 {
                putVec4(hw.toFloat(), hh.toFloat(), KAWASE_OFFSET, 0f)
            }
            quarter.createRenderPass({ "$LABEL Down Quarter" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Down)
                pass.setUniform("Sampler0", halfDownView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, dqSlice)
                pass.draw(3, 1, 0, 0)
            }
            val quarterView = quarter.colorTextureView ?: return

            // Pass 3: Dual-Kawase 8-tap tent upsample (quarter -> halfUp)
            val halfUp = halfUpTarget.initAndGetNoClear(hw, hh)
            uhRing.rotate()
            val uhSlice = uhRing.currentBuffer().slice()
            uhSlice.writeStd140 {
                putVec4(qw.toFloat(), qh.toFloat(), KAWASE_OFFSET, 0f)
            }
            halfUp.createRenderPass({ "$LABEL Up Half" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Up)
                pass.setUniform("Sampler0", quarterView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, uhSlice)
                pass.draw(3, 1, 0, 0)
            }
            val blurView = halfUp.colorTextureView ?: return

            // Matrices & projection depth conventions (Reversed-Z [0,1], Reversed-Z [-1,1], Std-Z [-1,1])
            val projMat = cameraState.projectionMatrix
            val viewRot = cameraState.viewRotationMatrix
            viewProjMat.set(projMat).mul(viewRot)
            invViewProjMat.set(viewProjMat).invert()

            val proj22 = projMat.m22()
            val proj32 = projMat.m32()
            val zeroToOne = abs(proj22) < 0.25f
            val clipZScale = if (zeroToOne) 1f else 2f
            val clipZBias = if (zeroToOne) 0f else -1f
            val reversedZ = if (proj32 > 0f) 1f else 0f

            // Exact camera forward unit vector (-Z_view in world-oriented camera space)
            var fwdX = -viewRot.m02()
            var fwdY = -viewRot.m12()
            var fwdZ = -viewRot.m22()
            val fwdLen = sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ)
            if (fwdLen > 1e-5f) {
                val invLen = 1f / fwdLen
                fwdX *= invLen
                fwdY *= invLen
                fwdZ *= invLen
            } else {
                fwdX = 0f
                fwdY = 0f
                fwdZ = -1f
            }

            // Sector-wrapped camera position keeps world-locked ripple coordinates precision-safe
            // even millions of blocks from origin while having zero seam inside [-8192, +8192].
            val camPos = cameraState.pos
            val wrapCamX = wrapSectorCoord(camPos.x)
            val wrapCamY = wrapSectorCoord(camPos.y)
            val wrapCamZ = wrapSectorCoord(camPos.z)

            val tint = ModuleReflection.tintColor
            val tintR = tint.r / 255f
            val tintG = tint.g / 255f
            val tintB = tint.b / 255f

            compRing.rotate()
            val compSlice = compRing.currentBuffer().slice()
            compSlice.writeStd140 {
                // uViewProj0..3 (4 vec4s)
                putVec4(viewProjMat.m00(), viewProjMat.m01(), viewProjMat.m02(), viewProjMat.m03())
                putVec4(viewProjMat.m10(), viewProjMat.m11(), viewProjMat.m12(), viewProjMat.m13())
                putVec4(viewProjMat.m20(), viewProjMat.m21(), viewProjMat.m22(), viewProjMat.m23())
                putVec4(viewProjMat.m30(), viewProjMat.m31(), viewProjMat.m32(), viewProjMat.m33())
                // uInvViewProj0..3 (4 vec4s)
                putVec4(invViewProjMat.m00(), invViewProjMat.m01(), invViewProjMat.m02(), invViewProjMat.m03())
                putVec4(invViewProjMat.m10(), invViewProjMat.m11(), invViewProjMat.m12(), invViewProjMat.m13())
                putVec4(invViewProjMat.m20(), invViewProjMat.m21(), invViewProjMat.m22(), invViewProjMat.m23())
                putVec4(invViewProjMat.m30(), invViewProjMat.m31(), invViewProjMat.m32(), invViewProjMat.m33())
                // uCamForward (vec4)
                putVec4(fwdX, fwdY, fwdZ, elapsedSec)
                // uCamWorldWrap (vec4)
                putVec4(wrapCamX, wrapCamY, wrapCamZ, ModuleReflection.style.shaderId)
                // uResolution (vec4)
                putVec4(1f / fullW.toFloat(), 1f / fullH.toFloat(), fullW.toFloat(), fullH.toFloat())
                // uDepthParams (vec4)
                putVec4(clipZScale, clipZBias, reversedZ, if (ModuleReflection.reflectSky) 1f else 0f)
                // uReflectParams (vec4)
                putVec4(
                    strength,
                    ModuleReflection.fresnel.coerceIn(0f, 1f),
                    ModuleReflection.roughness.coerceIn(0f, 1f),
                    ModuleReflection.slopeLimit.coerceIn(0f, 0.95f),
                )
                // uRippleParams (vec4)
                putVec4(
                    ModuleReflection.ripple.coerceIn(0f, 1f),
                    ModuleReflection.rippleScale.coerceIn(0.5f, 12f),
                    ModuleReflection.waveSpeed.coerceIn(0f, 3f),
                    ModuleReflection.maxDistance.coerceIn(8f, 128f),
                )
                // uQualityTint (vec4)
                putVec4(
                    ModuleReflection.quality.maxSteps,
                    ModuleReflection.tintStrength.coerceIn(0f, 1f),
                    smoothedSkyBrightness,
                    proj22,
                )
                // uTintColor (vec4)
                putVec4(tintR, tintG, tintB, proj32)
            }

            // Pass 4: Composite SSR onto mainTarget
            mainTarget.createRenderPass({ "$LABEL Composite" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.WorldReflection.Composite)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("BlurSampler", blurView, linearSampler)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform(ClientUniformDefine.WORLD_REFLECTION.uboName, compSlice)
                pass.draw(3, 1, 0, 0)
            }
        } catch (error: Exception) {
            retryAfterNanos = nowNanos + RETRY_COOLDOWN_NANOS
            logger.warn("[Reflection] Render failed; retrying in 2s", error)
        } catch (error: LinkageError) {
            retryAfterNanos = nowNanos + RETRY_COOLDOWN_NANOS
            logger.warn("[Reflection] Graphics API unavailable; retrying in 2s", error)
        }
    }

    private fun wrapSectorCoord(coord: Double): Float {
        val sector = floor((coord + WORLD_WRAP_SECTOR * 0.5) / WORLD_WRAP_SECTOR) * WORLD_WRAP_SECTOR
        return (coord - sector).toFloat()
    }

    private fun updateAmbientBrightness(level: ClientLevel, player: LocalPlayer, dtSec: Float) {
        val bx = floor(player.x).toInt()
        val by = floor(player.eyeY).toInt()
        val bz = floor(player.z).toInt()

        val hasSky = level.dimensionType().hasSkyLight()
        val skyRaw = when {
            by > level.maxY -> if (hasSky) 15 else 0
            by < level.minY -> 0
            else -> {
                lightCursor.set(bx, by, bz)
                level.getBrightness(LightLayer.SKY, lightCursor)
            }
        }
        val blockRaw = if (by in level.minY..level.maxY) {
            lightCursor.set(bx, by, bz)
            level.getBrightness(LightLayer.BLOCK, lightCursor)
        } else {
            0
        }

        val skyNorm = skyRaw / 15f
        val blockNorm = blockRaw / 15f
        val targetBrightness = max(0.36f, skyNorm * 0.88f + blockNorm * 0.34f).coerceIn(0.36f, 1.05f)
        val alpha = (1.0 - exp((-dtSec * 4.0).toDouble())).toFloat().coerceIn(0.02f, 1.0f)
        smoothedSkyBrightness += (targetBrightness - smoothedSkyBrightness) * alpha
    }
}
