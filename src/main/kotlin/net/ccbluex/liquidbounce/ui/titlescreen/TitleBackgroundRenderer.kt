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
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen.BackgroundStyle
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.buffers.CachedUniform
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.setPipeline
import net.minecraft.util.Util

/**
 * Draws the animated GLSL menu background shaders directly into `mainRenderTarget`
 * right before `GuiRenderer.render()` in `MixinGameRenderer`.
 *
 * Supports:
 * - Original LiquidBounce Nextgen Aurora + Parallax Mountains (`lb_aurora.fsh`)
 * - Flux-NG interactive mouse bubbles (`flux_blob.fsh`)
 * - Flux-NG volumetric swirling blob field (`flux_bubble.fsh`)
 */
object TitleBackgroundRenderer : MinecraftShortcuts {

    private val startTimeMs = Util.getMillis()

    private const val WE_SCENE_LEN_SEC = 18f
    private const val WE_SCENE_COUNT = 5

    @Volatile
    private var weStartOffsetMs: Long = 0L

    /** Jumps the Wandering Earth title background (Master Edit video or fallback shader) to act 0..4. */
    @JvmStatic
    fun selectWeScene(sceneIndex: Int) {
        val clamped = sceneIndex.coerceIn(0, WE_SCENE_COUNT - 1)
        WanderingEarthVideoBackground.selectAct(clamped)
        val shaderIdx = clamped.coerceIn(0, 3)
        val rawElapsedMs = (Util.getMillis() - startTimeMs).coerceAtLeast(0L)
        val desiredMs = (shaderIdx * WE_SCENE_LEN_SEC * 1000f).toLong() + 100L
        weStartOffsetMs = desiredMs - rawElapsedMs
    }

    /** Returns the currently displayed Wandering Earth act/scene index (0..4). */
    @JvmStatic
    fun currentWeScene(): Int {
        if (WanderingEarthVideoBackground.isUsingVideo()) {
            return WanderingEarthVideoBackground.currentActIndex()
        }
        val sec = weElapsedSec()
        val cycle = ((sec % (WE_SCENE_LEN_SEC * 4f)) + WE_SCENE_LEN_SEC * 4f) %
            (WE_SCENE_LEN_SEC * 4f)
        return (cycle / WE_SCENE_LEN_SEC).toInt().coerceIn(0, 3)
    }

    @JvmStatic
    fun weElapsedSec(): Float {
        if (WanderingEarthVideoBackground.isUsingVideo()) {
            return WanderingEarthVideoBackground.currentTimeSec()
        }
        val rawMs = (Util.getMillis() - startTimeMs + weStartOffsetMs).coerceAtLeast(0L)
        return (rawMs % 3_600_000L) * 0.001f
    }

    private data class BgUniform(
        val time: Float,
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

    fun shouldUseShaderBackground(): Boolean {
        if (mc.level != null) return false
        val screen = mc.gui.screen()
        if (screen !is LiquidBounceMenuScreen) return false
        return ModuleTitleScreen.backgroundStyle != BackgroundStyle.VANILLA
    }

    @JvmStatic
    fun renderIfNeeded(target: RenderTarget) {
        if (!shouldUseShaderBackground()) {
            WanderingEarthVideoBackground.pause()
            return
        }

        val isWe = ModuleTitleScreen.backgroundStyle == BackgroundStyle.WANDERING_EARTH
        if (!isWe) {
            WanderingEarthVideoBackground.pause()
        }

        val videoTex = if (isWe) WanderingEarthVideoBackground.getOrUpdateTexture() else null
        val pipeline = when (ModuleTitleScreen.backgroundStyle) {
            BackgroundStyle.AURORA -> ClientRenderPipelines.TitleScreenBg.Aurora
            BackgroundStyle.FLUX_BLOB -> ClientRenderPipelines.TitleScreenBg.FluxBlob
            BackgroundStyle.FLUX_BUBBLE -> ClientRenderPipelines.TitleScreenBg.FluxBubble
            BackgroundStyle.WANDERING_EARTH -> if (videoTex != null) {
                ClientRenderPipelines.TitleScreenBg.WanderingEarthVideo
            } else {
                ClientRenderPipelines.TitleScreenBg.WanderingEarth
            }
            BackgroundStyle.VANILLA -> return
        }

        val width = target.width.coerceAtLeast(1)
        val height = target.height.coerceAtLeast(1)
        val winW = mc.window.screenWidth.coerceAtLeast(1).toFloat()
        val winH = mc.window.screenHeight.coerceAtLeast(1).toFloat()

        // Convert mouse coordinates into bottom-left-origin framebuffer space for GLSL gl_FragCoord
        val mouseX = (mc.mouseHandler.xpos().toFloat() / winW) * width
        val mouseY = height - (mc.mouseHandler.ypos().toFloat() / winH) * height
        val elapsedSec = if (isWe) {
            weElapsedSec()
        } else {
            ((Util.getMillis() - startTimeMs) % 3_600_000L) * 0.001f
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
            if (videoTex != null) {
                pass.setUniform("VideoTex", videoTex.textureView, videoTex.sampler)
            }
            pass.setUniform(ClientUniformDefine.THEME_BACKGROUND.uboName, slice)
            pass.draw(3, 1, 0, 0)
        }
    }

    @JvmStatic
    fun closeResources() {
        WanderingEarthVideoBackground.closeResources()
        uniformBuffer.close()
    }
}
