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

package net.ccbluex.liquidbounce.features.module.modules.render.environmentfog

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b

/**
 * Environment Fog (`环境雾`) — faithful port of Bestmyau / Onyx's Dual-Kawase depth-blur
 * distance fog (`onyx_fog_down`, `onyx_fog_up`, `onyx_fog_composite`).
 *
 * Keeps a crisp clear horizontal circle of radius [distance] around the player, smoothly
 * transitioning over [fade] blocks into a multi-pass Dual-Kawase blurred scene optionally
 * tinted by a 4-corner dithered screen gradient.
 */
object ModuleEnvironmentFog : ClientModule(
    name = "EnvironmentFog",
    category = ModuleCategories.RENDER,
    aliases = listOf("BlurFog", "OnyxFog", "MyauFog", "DepthFog", "环境雾"),
) {

    enum class TintPreset(override val tag: String) : Tagged {
        CUSTOM("Custom"),
        CYAN_ICE("CyanIce"),
        LAVENDER("Lavender"),
        SUNSET("Sunset"),
        RAINBOW("Rainbow"),
    }

    val distance by float("Distance", 14.0f, 0.0f..128.0f, "m")
    val fade by float("Fade", 28.0f, 1.0f..128.0f, "m")
    val blurPasses by int("BlurPasses", 3, 1..5)
    val blurOffset by float("BlurOffset", 2.0f, 0.5f..4.0f)
    val strength by int("Strength", 100, 10..100, "%")
    val fogSky by boolean("FogSky", true)

    val colorTint by boolean("ColorTint", true)
    val tintStrength by int("TintStrength", 32, 0..100, "%")
        .visibleWhen { colorTint }
    val tintPreset by enumChoice("TintPreset", TintPreset.CYAN_ICE)
        .visibleWhen { colorTint }

    val colorBottomLeft by color("ColorBottomLeft", Color4b(0x6E, 0xC8, 0xFF, 0xFF))
        .visibleWhen { colorTint && tintPreset == TintPreset.CUSTOM }
    val colorTopLeft by color("ColorTopLeft", Color4b(0xA6, 0xE1, 0xFF, 0xFF))
        .visibleWhen { colorTint && tintPreset == TintPreset.CUSTOM }
    val colorBottomRight by color("ColorBottomRight", Color4b(0x88, 0xB8, 0xFF, 0xFF))
        .visibleWhen { colorTint && tintPreset == TintPreset.CUSTOM }
    val colorTopRight by color("ColorTopRight", Color4b(0xD2, 0xEE, 0xFF, 0xFF))
        .visibleWhen { colorTint && tintPreset == TintPreset.CUSTOM }

    val rainbowSpeed by float("RainbowSpeed", 0.12f, 0.02f..1.0f)
        .visibleWhen { colorTint && tintPreset == TintPreset.RAINBOW }

    override val tag: String
        get() = "${distance.toInt()}m"

    override fun onDisabled() {
        EnvironmentFogRenderer.closeResources()
        super.onDisabled()
    }

}
