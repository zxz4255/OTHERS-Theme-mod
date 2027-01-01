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
package net.ccbluex.liquidbounce.features.module.modules.render.flowingfog

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b

/**
 * Depth-Occluded Volumetric Flowing Fog (`流动云雾` — `不穿墙` / Zero Grain / Silky Spatial Blur):
 * - Half-resolution 12-step quintic C2 volumetric ray-integration pass
 * - Multi-pass rotated Joint-Bilateral Depth-Aware Spatial Blur (`Blur` / `模糊度`)
 * - Full-resolution 9-tap Joint-Bilateral Tent Upsample onto `mainTarget` (`Softness` / `柔和度`).
 */
object ModuleFlowingFog : ClientModule(
    name = "FlowingFog",
    category = ModuleCategories.RENDER,
    aliases = listOf("VolumetricFog", "WispyFog", "流动雾", "流动云雾", "不穿墙雾"),
) {

    enum class FogPreset(override val tag: String) : Tagged {
        MISTY_WHITE("MistyWhite"),
        VIOLET_PHAROS("VioletPharos"),
        EMERALD_ABYSS("EmeraldAbyss"),
        MOONLIT_CYAN("MoonlitCyan"),
        CUSTOM("Custom"),
    }

    val preset by enumChoice("Preset", FogPreset.MISTY_WHITE)
    val blur by float("Blur", 72f, 0f..100f, "%")
    val softness by float("Softness", 80f, 0f..100f, "%")
    val startDistance by float("StartDistance", 2.5f, 0.0f..24.0f, "m")
    val maxRange by float("MaxRange", 52.0f, 12.0f..128.0f, "m")
    val density by float("Density", 1.0f, 0.1f..3.0f, "x")
    val clumpiness by float("Clumpiness", 0.52f, 0.0f..1.0f)
    val windSpeed by float("WindSpeed", 1.0f, 0.0f..3.5f, "x")
    val noiseScale by float("NoiseScale", 0.075f, 0.03f..0.25f)
    val heightFalloff by float("HeightFalloff", 0.14f, 0.02f..0.5f)
    val skyFogCap by float("SkyFogCap", 0.32f, 0.0f..1.0f)

    val customNearColor by color("NearColor", Color4b(236, 242, 255, 255))
        .visibleWhen { preset == FogPreset.CUSTOM }
    val customFarColor by color("FarColor", Color4b(168, 188, 226, 255))
        .visibleWhen { preset == FogPreset.CUSTOM }

    override val tag: String
        get() = preset.tag

    override fun onDisabled() {
        FlowingFogRenderer.closeResources()
    }
}
