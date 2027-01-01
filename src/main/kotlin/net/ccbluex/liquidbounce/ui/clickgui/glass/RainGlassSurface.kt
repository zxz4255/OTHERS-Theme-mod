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
@file:Suppress(
    "LongParameterList",
    "ReturnCount",
    "MagicNumber",
    "MaxLineLength",
)

package net.ccbluex.liquidbounce.ui.clickgui.glass

import net.ccbluex.liquidbounce.render.copyPosePooled
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.gui.element.CssBoxGuiElementRenderState
import net.ccbluex.liquidbounce.render.gui.element.RainGlassGuiElementRenderState
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.render.TextureSetup
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * High-level emitter for the Frosted Rain-on-Glass material (`rain_glass.vsh` / `rain_glass.fsh`).
 *
 * Combines a 4-pass Gaussian blurred frosted backdrop (`Sampler0`) with a native-resolution sharp
 * world snapshot (`Sampler1`) to render crystal-clear refractive water beads, gravity-sliding
 * pear-shaped raindrops, round trailing micro-droplets, and soft vertical condensation wipe trails.
 */
object RainGlassSurface {

    private var lastClockNanos: Long = System.nanoTime()
    private var accumulatedTimeSec: Double = 12.0

    /**
     * Smooth monotonic animation clock that continues gliding even when singleplayer is paused
     * and never jumps when the user adjusts rain speed.
     */
    fun currentTimeSeconds(speed: Float): Float {
        val now = System.nanoTime()
        val dt = ((now - lastClockNanos) * 1e-9).coerceIn(0.0, 0.1)
        lastClockNanos = now
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0f, 3f) else 1f
        accumulatedTimeSec = (accumulatedTimeSec + dt * safeSpeed.toDouble()) % 43200.0
        return accumulatedTimeSec.toFloat()
    }

    @JvmOverloads
    fun draw(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        rTL: Float,
        rTR: Float,
        rBR: Float,
        rBL: Float,
        cTL: Int,
        cTR: Int,
        cBR: Int,
        cBL: Int,
        layerOpacity: Float,
        refraction: Float = 1.05f,
        rainDensity: Float = 0.95f,
        rainSpeed: Float = 1.0f,
        dropletScale: Float = 1.0f,
        rimColor: Int = 0x3CFFFFFF,
        rimWidth: Float = 1.0f,
        shadowColor: Int = 0x48000000,
        shadowSpread: Float = 10f,
        blurStrength: Float = 1.35f,
        vibrance: Float = 1.04f,
        setup: TextureSetup? = null,
        luminousMode: Boolean = false,
    ) {
        if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite() ||
            w <= 0.5f || h <= 0.5f || !layerOpacity.isFinite() || layerOpacity <= 0.004f
        ) {
            return
        }

        val fade = layerOpacity.coerceIn(0f, 1f)
        val maxR = min(w, h) * 0.5f
        fun safeR(v: Float) = if (v.isFinite()) v.coerceIn(0f, min(maxR, 63.5f)) else 0f
        val tl = safeR(rTL)
        val tr = safeR(rTR)
        val br = safeR(rBR)
        val bl = safeR(rBL)

        // Ensure we have BOTH Sampler0 (blurred) and Sampler1 (sharp) bound.
        val resolvedSetup = if (setup != null && setup.texure0() != null && setup.texure1() != null) {
            setup
        } else {
            ClickGuiGlassBackdrop.requestWithSharp(blurStrength, vibrance)
        }

        val scaledRim = scaleAlpha(rimColor, fade)
        val scaledShadow = scaleAlpha(shadowColor, fade)
        val safeSpread = if (shadowSpread.isFinite()) shadowSpread.coerceIn(0f, 28f) else 0f
        val safeRimW = if (rimWidth.isFinite()) rimWidth.coerceIn(0f, 3f) else 1f
        val pad = if ((scaledShadow ushr 24) != 0 && safeSpread > 0.05f) safeSpread * 2.4f + 4f else 0f
        val bounds = ctx.getBounds(x - pad, y - pad, x + w + pad, y + h + pad)

        if (resolvedSetup != null) {
            // Normalize card tint: calm cool-slate for GaussianRainGlass, brighter luminous veil for LightPollutionRainGlass.
            val tTL = normalizeFrostTint(cTL, luminousMode)
            val tTR = normalizeFrostTint(cTR, luminousMode)
            val tBR = normalizeFrostTint(cBR, luminousMode)
            val tBL = normalizeFrostTint(cBL, luminousMode)

            val safeRefract = if (refraction.isFinite()) refraction.coerceIn(0f, 2.0f) else 1.05f
            val safeDensity = if (rainDensity.isFinite()) rainDensity.coerceIn(0f, 1.5f) else 0.95f
            val safeDropScale = if (dropletScale.isFinite()) dropletScale.coerceIn(0.5f, 1.8f) else 1.0f

            ctx.guiRenderState.addGuiElement(
                RainGlassGuiElementRenderState(
                    x, y, x + w, y + h,
                    tl, tr, br, bl,
                    tTL, tTR, tBR, tBL,
                    fade,
                    currentTimeSeconds(rainSpeed),
                    safeDensity,
                    safeRefract,
                    safeDropScale,
                    scaledRim,
                    safeRimW,
                    scaledShadow,
                    safeSpread,
                    resolvedSetup,
                    ctx.copyPosePooled(),
                    ctx.scissorStack.peek(),
                    bounds,
                )
            )
        } else {
            val fbAlpha = (0.54f * fade * 255f).roundToInt().coerceIn(0, 255)
            val fb = (fbAlpha shl 24) or 0x363A44
            ctx.guiRenderState.addGuiElement(
                CssBoxGuiElementRenderState(
                    x, y, x + w, y + h,
                    tl, tr, br, bl,
                    fb, fb, fb, fb,
                    scaledRim, safeRimW,
                    scaledShadow, safeSpread,
                    ctx.copyPosePooled(),
                    ctx.scissorStack.peek(),
                    bounds,
                )
            )
        }
    }

    /**
     * Softens excessive solid tint opacity so the frosted glass blur and crystal-clear raindrops
     * remain vividly legible without turning milky or opaque.
     */
    private fun normalizeFrostTint(argb: Int, luminousMode: Boolean): Int {
        val a = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        if (luminousMode) {
            // Luminous frosted light-pollution glass tone so raindrops glisten brightly inside the 099 white-bloom aura
            val nr = ((r * 0.35f) + (182f * 0.65f)).roundToInt().coerceIn(0, 255)
            val ng = ((g * 0.35f) + (192f * 0.65f)).roundToInt().coerceIn(0, 255)
            val nb = ((b * 0.35f) + (210f * 0.65f)).roundToInt().coerceIn(0, 255)
            val na = (a * 0.56f).roundToInt().coerceIn(34, 86)
            return (na shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        // Blend mildly toward neutral cool dark slate (34, 38, 46) and cap tint alpha around 0.36
        val nr = ((r * 0.45f) + (34f * 0.55f)).roundToInt().coerceIn(0, 255)
        val ng = ((g * 0.45f) + (38f * 0.55f)).roundToInt().coerceIn(0, 255)
        val nb = ((b * 0.45f) + (46f * 0.55f)).roundToInt().coerceIn(0, 255)
        val na = (a * 0.72f).roundToInt().coerceIn(48, 108)
        return (na shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    private fun scaleAlpha(argb: Int, scale: Float): Int {
        val baseA = (argb ushr 24) and 0xFF
        if (baseA == 0 || scale <= 0f) return 0
        val outA = (baseA * scale).roundToInt().coerceIn(0, 255)
        return (outA shl 24) or (argb and 0x00FFFFFF)
    }
}
