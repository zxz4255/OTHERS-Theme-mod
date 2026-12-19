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
package net.ccbluex.liquidbounce.features.module.modules.render.monochromeworld

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.features.module.modules.render.monochromeworld.ModuleMonochromeWorld.MonochromeStyle
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import kotlin.math.abs
import kotlin.math.max

/**
 * Post-world monochrome & low-saturation renderer for [ModuleMonochromeWorld].
 *
 * - Snapshots both color and depth off [mainTarget] before writing back, guaranteeing zero
 *   read/write feedback hazards on Desktop OpenGL 4, Vulkan, Zink, Angle, and MobileGLues.
 * - Requests `consistentDepthRequired = true` on `LevelRenderer.render(...)` when active so
 *   block selection gizmos / hitboxes never wipe world depth prior to depth-aware grading.
 */
object MonochromeWorldRenderer {

    private const val RETRY_COOLDOWN_NANOS = 2_000_000_000L

    private val colorCopyTarget = LazyRenderTargetHolder("MonochromeWorld Color Copy", useDepth = false)
    private val depthCopyTarget = LazyRenderTargetHolder("MonochromeWorld Depth Copy", useDepth = true)
    private var uniformRing: MappableRingBuffer? = null

    @Volatile
    private var retryAfterNanos = 0L

    @JvmStatic
    fun requiresConsistentWorldDepth(): Boolean =
        ModuleMonochromeWorld.running && ModuleMonochromeWorld.coverage > 0.001f

    /**
     * Executes immediately after `LevelRenderer.render(...)` (before 3D ESP `WorldRenderEvent`,
     * first-person hand/item rendering, and 2D HUD) when [ModuleMonochromeWorld.affectHand] is `false`.
     */
    @JvmStatic
    fun renderWorldPass(cameraState: CameraRenderState, mainTarget: RenderTarget) {
        if (!ModuleMonochromeWorld.running || ModuleMonochromeWorld.affectHand) return
        executePass(cameraState, mainTarget)
    }

    /**
     * Executes at the end of `GameRenderer.render3dHud` (covering world blocks, world entities,
     * AND first-person hand/items in one unified pass while leaving 2D HUD/ClickGUI untouched)
     * when [ModuleMonochromeWorld.affectHand] is `true`.
     */
    @JvmStatic
    fun renderAfterHandPass(cameraState: CameraRenderState, mainTarget: RenderTarget) {
        if (!ModuleMonochromeWorld.running || !ModuleMonochromeWorld.affectHand) return
        executePass(cameraState, mainTarget)
    }

    private fun executePass(cameraState: CameraRenderState, mainTarget: RenderTarget) {
        if (mc.level == null || mc.player == null) return
        val coverage = ModuleMonochromeWorld.coverage.coerceIn(0f, 1f)
        if (coverage <= 0.001f) return

        val now = System.nanoTime()
        if (now < retryAfterNanos) return

        val width = mainTarget.width
        val height = mainTarget.height
        if (width < 2 || height < 2) return
        if (mainTarget.colorTextureView == null || mainTarget.depthTextureView == null) return

        try {
            val colorCopy = colorCopyTarget.initAndGetNoClear(width, height)
            colorCopy.copyColorFrom(mainTarget)
            val sceneView = colorCopy.colorTextureView ?: return

            val depthCopy = depthCopyTarget.initAndGetNoClear(width, height)
            depthCopy.copyDepthFrom(mainTarget)
            val depthView = depthCopy.depthTextureView ?: return

            val projMat = cameraState.projectionMatrix
            val proj22 = projMat.m22()
            val proj32 = projMat.m32()
            val zeroToOne = abs(proj22) < 0.25f
            val clipZScale = if (zeroToOne) 1f else 2f
            val clipZBias = if (zeroToOne) 0f else -1f
            val reversedZ = if (proj32 > 0f) 1f else 0f

            val chunks = mc.options.effectiveRenderDistance.takeIf { it > 0 }
                ?: mc.options.renderDistance().get()
            val farRange = max(32f, chunks * 16f * 0.85f)

            val style = ModuleMonochromeWorld.style
            val userSat = ModuleMonochromeWorld.saturation.coerceIn(0f, 0.5f)
            val baseContrast = ModuleMonochromeWorld.contrast.coerceIn(0.6f, 1.8f)

            var sR: Float; var sG: Float; var sB: Float; var toeLift: Float
            var hR: Float; var hG: Float; var hB: Float; var midBal: Float
            var effSat = userSat
            var effContrast = baseContrast

            when (style) {
                MonochromeStyle.COLD_NOIR -> {
                    sR = 16f / 255f; sG = 18f / 255f; sB = 22f / 255f; toeLift = 0.022f
                    hR = 244f / 255f; hG = 246f / 255f; hB = 250f / 255f; midBal = 0.50f
                }
                MonochromeStyle.PURE_BW -> {
                    sR = 10f / 255f; sG = 10f / 255f; sB = 10f / 255f; toeLift = 0.015f
                    hR = 248f / 255f; hG = 248f / 255f; hB = 248f / 255f; midBal = 0.50f
                    effSat = 0f
                }
                MonochromeStyle.INK_WASH -> {
                    sR = 26f / 255f; sG = 28f / 255f; sB = 31f / 255f; toeLift = 0.048f
                    hR = 238f / 255f; hG = 237f / 255f; hB = 232f / 255f; midBal = 0.53f
                    effSat = userSat * 0.65f
                    effContrast = (baseContrast * 0.94f).coerceIn(0.6f, 1.8f)
                }
                MonochromeStyle.SILVER_FILM -> {
                    sR = 12f / 255f; sG = 13f / 255f; sB = 15f / 255f; toeLift = 0.018f
                    hR = 250f / 255f; hG = 251f / 255f; hB = 253f / 255f; midBal = 0.48f
                    effSat = userSat * 0.50f
                    effContrast = (baseContrast * 1.07f).coerceIn(0.6f, 1.8f)
                }
                MonochromeStyle.CUSTOM -> {
                    val sc = ModuleMonochromeWorld.shadowColor
                    val hc = ModuleMonochromeWorld.highlightColor
                    sR = sc.r / 255f; sG = sc.g / 255f; sB = sc.b / 255f; toeLift = 0.022f
                    hR = hc.r / 255f; hG = hc.g / 255f; hB = hc.b / 255f; midBal = 0.50f
                }
            }

            val ring = uniformRing
                ?: ClientUniformDefine.MONOCHROME_WORLD.createRingBuffer().also { uniformRing = it }
            ring.rotate()
            val slice = ring.currentBuffer().slice()
            slice.writeStd140 {
                putVec4(1f / width.toFloat(), 1f / height.toFloat(), coverage, effSat)
                putVec4(
                    effContrast,
                    ModuleMonochromeWorld.brightness.coerceIn(-0.35f, 0.35f),
                    ModuleMonochromeWorld.clarity.coerceIn(0f, 1f),
                    ModuleMonochromeWorld.distanceWash.coerceIn(0f, 1f),
                )
                putVec4(clipZScale, clipZBias, reversedZ, proj22)
                putVec4(
                    proj32,
                    ModuleMonochromeWorld.skyCoverage.coerceIn(0f, 1f),
                    farRange,
                    ModuleMonochromeWorld.vignette.coerceIn(0f, 1f),
                )
                putVec4(sR, sG, sB, toeLift)
                putVec4(hR, hG, hB, midBal)
            }

            val linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            val nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
            mainTarget.createRenderPass({ "MonochromeWorld Composite" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.MonochromeWorld)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform(ClientUniformDefine.MONOCHROME_WORLD.uboName, slice)
                pass.draw(3, 1, 0, 0)
            }
        } catch (error: Exception) {
            retryAfterNanos = now + RETRY_COOLDOWN_NANOS
            logger.warn("[MonochromeWorld] Render failed; retrying in 2s", error)
        } catch (error: LinkageError) {
            retryAfterNanos = now + RETRY_COOLDOWN_NANOS
            logger.warn("[MonochromeWorld] Graphics API unavailable; retrying in 2s", error)
        }
    }

    @JvmStatic
    fun close() {
        runCatching { colorCopyTarget.close() }
        runCatching { depthCopyTarget.close() }
        runCatching { uniformRing?.close() }
        uniformRing = null
        retryAfterNanos = 0L
    }
}
