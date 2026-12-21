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

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b

/**
 * Global low-saturation black-and-white color coverage for all world blocks, block entities,
 * and world entities (`黑白世界 / MonochromeWorld`).
 *
 * - Converts world blocks & entities into a high-clarity, low-saturation monochrome palette
 *   with panchromatic luminance separation, depth-aware entity/block silhouette relief, and
 *   monochrome distance horizon grading.
 * - Executes prior to 2D HUD / ClickGUI (and prior to 3D ESP overlays unless [affectHand] is enabled),
 *   keeping UI, HUD, and combat indicators crisp and readable.
 */
object ModuleMonochromeWorld : ClientModule(
    name = "MonochromeWorld",
    category = ModuleCategories.RENDER,
    aliases = listOf("Monochrome", "BlackAndWhite", "NoirWorld", "GrayscaleWorld", "黑白世界", "低饱和世界"),
) {

    enum class MonochromeStyle(override val tag: String) : Tagged {
        COLD_NOIR("ColdNoir"),
        PURE_BW("PureBW"),
        INK_WASH("InkWash"),
        SILVER_FILM("SilverFilm"),
        CUSTOM("Custom"),
    }

    val style by enumChoice("Style", MonochromeStyle.COLD_NOIR)
    val coverage by float("Coverage", 1.0f, 0.0f..1.0f)
    val saturation by float("Saturation", 0.08f, 0.0f..0.5f)
    val contrast by float("Contrast", 1.14f, 0.6f..1.8f)
    val brightness by float("Brightness", 0.0f, -0.35f..0.35f)
    val clarity by float("Clarity", 0.28f, 0.0f..1.0f)
    val distanceWash by float("DistanceWash", 0.24f, 0.0f..1.0f)
    val skyCoverage by float("SkyCoverage", 0.92f, 0.0f..1.0f)
    val vignette by float("Vignette", 0.18f, 0.0f..1.0f)
    val affectHand by boolean("AffectHand", false)
    val shadowColor by color("ShadowColor", Color4b(18, 20, 24, 255))
    val highlightColor by color("HighlightColor", Color4b(242, 245, 250, 255))

    override fun onDisabled() {
        MonochromeWorldRenderer.close()
    }
}
