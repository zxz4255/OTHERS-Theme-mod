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
package net.ccbluex.liquidbounce.features.module.modules.render.fogblur

import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories

/**
 * 100% faithful port of NeoRaven's `FogBlurModule` (`Fog Blur` / `雾化模糊`).
 *
 * Depth-reconstructed, player-centred radial Dual-Kawase blur fog (`onyx_fog_down`,
 * `onyx_fog_up`, `onyx_fog_composite`) with Onyx `Theme.scheme().primary` & `tertiary`
 * client color gradient tinting and optional zoom bypass.
 */
object ModuleFogBlur : ClientModule(
    name = "FogBlur",
    category = ModuleCategories.RENDER,
    aliases = listOf("Fog Blur", "NeoRavenFogBlur", "雾化模糊"),
) {

    val distance by float("Distance", 24.0f, 4.0f..256.0f, "m")
    val fade by float("Fade", 48.0f, 4.0f..256.0f, "m")
    val clientColor by boolean("ClientColor", true)
    val tint by float("Tint", 0.50f, 0.05f..0.95f)
        .visibleWhen { clientColor }
    val disableOnZoom by boolean("DisableOnZoom", true)

    override val tag: String
        get() = "${distance.toInt()} m"

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        FogBlurRenderer.reset()
    }

    override fun onEnabled() {
        FogBlurRenderer.reset()
    }

    override fun onDisabled() {
        FogBlurRenderer.closeResources()
    }

}
