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
package net.ccbluex.liquidbounce.features.module.modules.render.clusteredmist

import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b

/**
 * Clustered Flowing Mist (`聚流迷雾`):
 *
 * Continuously generates dispersed, randomly clustered 3D faux-volumetric mist banks
 * within 20 blocks of the player using analytical 3D ray-ellipsoid chord integration,
 * divergence-free 3D curl-flow advection, voxel wall repulsion + hardware depth clipping
 * (never clips through walls), and Dual-Kawase silk blur + background forward-scattering
 * with zero 2D billboard or texture/sprite artifacts.
 */
object ModuleClusteredMist : ClientModule(
    name = "ClusteredMist",
    category = ModuleCategories.RENDER,
    aliases = listOf("FlowingMist", "PocketFog", "MistClusters"),
) {

    val density by float("Density", 1.15f, 0.10f..3.00f)
    val color by color("Color", Color4b(214, 226, 242, 255))
    val highlightColor by color("HighlightColor", Color4b(240, 246, 255, 255))
    val range by float("Range", 20.0f, 8.0f..32.0f, "m")
    val clusterCount by int("Clusters", 16, 6..24)
    val clusterScale by float("ClusterScale", 1.0f, 0.5f..2.0f)
    val flowSpeed by float("FlowSpeed", 1.0f, 0.10f..3.00f)
    val turbulence by float("Turbulence", 0.78f, 0.0f..1.0f)
    val blurStrength by float("BlurStrength", 1.35f, 0.0f..3.0f)
    val sceneScatterBlur by float("SceneScatterBlur", 0.42f, 0.0f..1.0f)

    override fun onEnabled() {
        ClusteredMistRenderer.reset()
    }

    override fun onDisabled() {
        ClusteredMistRenderer.closeResources()
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        ClusteredMistRenderer.reset()
    }
}
