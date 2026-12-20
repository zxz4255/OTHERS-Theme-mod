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

package net.ccbluex.liquidbounce.ui.titlescreen

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuSampler
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen.BackgroundStyle
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.buffers.CachedUniform
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.asTexture
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.util.Util
import kotlin.math.abs

/**
 * Draws the animated GLSL menu background shaders directly into `mainRenderTarget`
 * right before `GuiRenderer.render()` in `MixinGameRenderer`.
 *
 * Supports:
 * - **Wandering Earth** (`wandering_earth.fsh`): 1080p HD deep-space Earth hurtling forward with
 *   cyan plasma comet tail on the outer Title Screen, smoothly zooming straight into a continuously
 *   firing Planetary Engine close-up when entering the `LiquidBounce` submenu, `Singleplayer`,
 *   or `Multiplayer`!
 * - Original LiquidBounce Nextgen Aurora + Parallax Mountains (`lb_aurora.fsh`)
 * - Flux-NG interactive mouse bubbles (`flux_blob.fsh`)
 * - Flux-NG volumetric swirling blob field (`flux_bubble.fsh`)
 */
object TitleBackgroundRenderer : MinecraftShortcuts {

    private const val EARTH_TEX_PATH = "/assets/liquidbounce/textures/titlescreen/wandering_earth_space.png"
    private const val ENGINE_TEX_PATH = "/assets/liquidbounce/textures/titlescreen/wandering_earth_engine.png"

    private val startTimeMs = Util.getMillis()
    private var lastFrameMs = startTimeMs
    private var currentZoom = 0f
    private var speedBoost = 0f

    private var earthTexture: DynamicTexture? = null
    private var engineTexture: DynamicTexture? = null
    private var texturesAttempted = false
    private var linearSampler: GpuSampler? = null

    private data class BgUniform(
        val time: Float,
        val mouseX: Float,
        val mouseY: Float,
        val resW: Float,
        val resH: Float,
    )

    private data class WanderingEarthUniform(
        val time: Float,
        val zoom: Float,
        val speedBoost: Float,
        val aspect: Float,
        val mouseX: Float,
        val mouseY: Float,
        val resW: Float,
        val resH: Float,
    )

    private val uniformBuffer = CachedUniform<BgUniform>(ClientUniformDefine.THEME_BACKGROUND) { u ->
        putFloat(u.time)
        putVec2(u.mouseX, u.mouseY)
        putVec2(u.resW, u.resH)
    }

    private val wanderingEarthUniform = CachedUniform<WanderingEarthUniform>(ClientUniformDefine.WANDERING_EARTH) { u ->
        putVec4(u.time, u.zoom, u.speedBoost, u.aspect)
        putVec4(u.mouseX, u.mouseY, u.resW, u.resH)
    }

    private fun isSupportedScreen(screen: Screen?): Boolean {
        if (screen is LiquidBounceMenuScreen) return true
        return screen is SelectWorldScreen && ModuleTitleScreen.backgroundStyle == BackgroundStyle.WANDERING_EARTH
    }

    /**
     * Zoom straight into the firing Planetary Engine close-up ONLY when inside:
     * - LiquidBounce submenu (`LiquidBounceTitleScreen.isInSubMenu == true`)
     * - Singleplayer (`SelectWorldScreen`)
     * - Multiplayer (`LiquidBounceMultiplayerScreen`)
     */
    private fun desiredZoom(screen: Screen?): Float = when (screen) {
        is LiquidBounceTitleScreen -> if (screen.isInSubMenu) 1.0f else 0.0f
        is SelectWorldScreen -> 1.0f
        is LiquidBounceMultiplayerScreen -> 1.0f
        else -> 0.0f
    }

    fun shouldUseShaderBackground(): Boolean {
        if (mc.level != null) return false
        if (ModuleTitleScreen.backgroundStyle == BackgroundStyle.VANILLA) return false
        return isSupportedScreen(mc.gui.screen())
    }

    private fun ensureTexturesLoaded(): Boolean {
        if (texturesAttempted) {
            return earthTexture != null && engineTexture != null
        }
        texturesAttempted = true
        return try {
            earthTexture = loadTexture(EARTH_TEX_PATH, "Wandering Earth Space 1080p")
            engineTexture = loadTexture(ENGINE_TEX_PATH, "Wandering Earth Engine 1080p")
            linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            earthTexture != null && engineTexture != null
        } catch (e: Exception) {
            logger.error("Failed to load Wandering Earth 1080p textures", e)
            false
        }
    }

    private fun loadTexture(resourcePath: String, label: String): DynamicTexture? {
        val stream = TitleBackgroundRenderer::class.java.getResourceAsStream(resourcePath) ?: run {
            logger.warn("Missing Wandering Earth texture resource: $resourcePath")
            return null
        }
        return stream.use { s ->
            NativeImage.read(s).asTexture(label)
        }
    }

    private fun updateZoomState(screen: Screen?, nowMs: Long) {
        val dt = ((nowMs - lastFrameMs).coerceIn(1L, 100L)) * 0.001f
        lastFrameMs = nowMs
        val target = desiredZoom(screen)
        val speed = if (target > currentZoom) 1.08f else 1.25f
        val delta = target - currentZoom
        val step = speed * dt
        currentZoom = if (abs(delta) <= step) target else currentZoom + (if (delta > 0f) step else -step)
        val targetBoost = (abs(delta) * 2.2f).coerceIn(0f, 1f)
        speedBoost += (targetBoost - speedBoost) * (dt * 6f).coerceIn(0f, 1f)
    }

    @JvmStatic
    fun renderIfNeeded(target: RenderTarget) {
        if (!shouldUseShaderBackground()) {
            return
        }

        val nowMs = Util.getMillis()
        val screen = mc.gui.screen()
        val width = target.width.coerceAtLeast(1)
        val height = target.height.coerceAtLeast(1)
        val winW = mc.window.screenWidth.coerceAtLeast(1).toFloat()
        val winH = mc.window.screenHeight.coerceAtLeast(1).toFloat()

        // Convert mouse coordinates into bottom-left-origin framebuffer space for GLSL gl_FragCoord
        val mouseX = (mc.mouseHandler.xpos().toFloat() / winW) * width
        val mouseY = height - (mc.mouseHandler.ypos().toFloat() / winH) * height
        val elapsedSec = ((nowMs - startTimeMs) % 3_600_000L) * 0.001f

        if (ModuleTitleScreen.backgroundStyle == BackgroundStyle.WANDERING_EARTH && ensureTexturesLoaded()) {
            updateZoomState(screen, nowMs)
            val earthTex = earthTexture!!
            val engineTex = engineTexture!!
            val sampler = linearSampler!!

            val slice = wanderingEarthUniform.get(
                WanderingEarthUniform(
                    time = elapsedSec,
                    zoom = currentZoom,
                    speedBoost = speedBoost,
                    aspect = width.toFloat() / height.toFloat(),
                    mouseX = mouseX,
                    mouseY = mouseY,
                    resW = width.toFloat(),
                    resH = height.toFloat(),
                )
            )

            target.createRenderPass({ "Wandering Earth Title Background" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.TitleScreenBg.WanderingEarth)
                pass.setUniform("earthTex", earthTex.textureView, sampler)
                pass.setUniform("engineTex", engineTex.textureView, sampler)
                pass.setUniform(ClientUniformDefine.WANDERING_EARTH.uboName, slice)
                pass.draw(3, 1, 0, 0)
            }
            return
        }

        val pipeline = when (ModuleTitleScreen.backgroundStyle) {
            BackgroundStyle.WANDERING_EARTH,
            BackgroundStyle.AURORA -> ClientRenderPipelines.TitleScreenBg.Aurora
            BackgroundStyle.FLUX_BLOB -> ClientRenderPipelines.TitleScreenBg.FluxBlob
            BackgroundStyle.FLUX_BUBBLE -> ClientRenderPipelines.TitleScreenBg.FluxBubble
            BackgroundStyle.VANILLA -> return
        }

        val slice = uniformBuffer.get(
            BgUniform(
                time = elapsedSec,
                mouseX = mouseX,
                mouseY = mouseY,
                resW = width.toFloat(),
                resH = height.toFloat(),
            )
        )

        target.createRenderPass({ "LiquidBounce Title Background" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(pipeline)
            pass.setUniform(ClientUniformDefine.THEME_BACKGROUND.uboName, slice)
            pass.draw(3, 1, 0, 0)
        }
    }

    @JvmStatic
    fun closeResources() {
        uniformBuffer.close()
        wanderingEarthUniform.close()
        earthTexture?.close()
        engineTexture?.close()
        earthTexture = null
        engineTexture = null
        texturesAttempted = false
    }
}
