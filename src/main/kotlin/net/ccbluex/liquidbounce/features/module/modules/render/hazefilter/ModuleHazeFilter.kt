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

package net.ccbluex.liquidbounce.features.module.modules.render.hazefilter

import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories

/**
 * Haze Filter (`朦胧滤镜`) — faithful port of NeoRaven's post-processing haze filter
 * (`feat/haze-filter-v2`, `HazeFilterModule` / `HazeRenderer` / `onyx_haze.fsh`).
 *
 * Combines a 3-pass half/quarter-resolution Dual-Kawase blur chain with distance-driven
 * white veil, radial chromatic dispersion, soft focus, highlight bloom, veil desaturation,
 * overexposure gain/lift/shoulder tonemapping, bounded sky-light BFS terrain adaptation,
 * and an asymmetric eye-adaptation exit flash when stepping from indoors into daylight.
 */
object ModuleHazeFilter : ClientModule(
    name = "HazeFilter",
    category = ModuleCategories.RENDER,
    aliases = listOf("Haze Filter", "Haze", "OnyxHaze", "朦胧滤镜"),
) {

    val intensity by float("Intensity", 0.9f, 0.0f..1.0f)
    val dispersion by float("Dispersion", 0.85f, 0.0f..1.0f)
    val overexposure by float("Overexposure", 0.85f, 0.0f..1.0f)
    val softness by float("Softness", 0.85f, 0.0f..1.0f)
    val exitFlash by float("ExitFlash", 0.9f, 0.0f..1.0f)
    val terrainAdaptive by boolean("TerrainAdaptive", true)

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        HazeFilterRenderer.reset()
    }

    override fun onEnabled() {
        HazeFilterRenderer.reset()
    }

    override fun onDisabled() {
        HazeFilterRenderer.dispose()
    }

}
