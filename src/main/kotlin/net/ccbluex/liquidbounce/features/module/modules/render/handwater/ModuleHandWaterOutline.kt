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

package net.ccbluex.liquidbounce.features.module.modules.render.handwater

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b

/**
 * Hand Water / Pharos Sword Outline (`手中物品水体描边`):
 * - `PHAROS_SWORD` (default): 100% visual reproduction of video2.mp4 / Pharos held-sword outline —
 *   razor-sharp 1.5–2px glowing white silhouette contour, silky lavender-periwinkle outer bloom halo,
 *   translucent iridescent glaze, and crisp white crystalline Voronoi facet lines inside the blade.
 * - `WATER_AURORA`: Flowing Bestmyau / Onyx liquid aurora fill + outline.
 * - `OUTLINE_ONLY`: Crisp glowing outline only.
 */
object ModuleHandWaterOutline : ClientModule(
    name = "HandWaterOutline",
    category = ModuleCategories.RENDER,
    aliases = listOf("HandAurora", "HandOutline", "WaterOutline", "PharosSword", "SwordOutline", "手中物品水体描边"),
) {

    enum class StyleMode(override val tag: String) : Tagged {
        PHAROS_SWORD("PharosSword"),
        WATER_AURORA("WaterAurora"),
        OUTLINE_ONLY("OutlineOnly"),
    }

    val styleMode by enumChoice("Mode", StyleMode.PHAROS_SWORD)
    val outerOnly by boolean("OuterOnly", false)
    val onlyHoldingItem by boolean("OnlyHoldingItem", true)

    // Default lavender-periwinkle & crisp ice-white palette matching video2.mp4 (kf_016 / kf_072)
    val primaryColor by color("PrimaryColor", Color4b(0x8E, 0x98, 0xFF, 0xFF))
    val secondaryColor by color("SecondaryColor", Color4b(0xF6, 0xF8, 0xFF, 0xFF))
    val alpha by int("Alpha", 95, 10..100, "%")
    val fill by int("Fill", 32, 0..100, "%")
        .visibleWhen { styleMode != StyleMode.OUTLINE_ONLY }

    val outlineWidth by float("OutlineWidth", 1.8f, 0.5f..6.0f, "px")
    val glow by float("Glow", 1.15f, 0.0f..2.5f)
    val flowSpeed by float("FlowSpeed", 0.95f, 0.1f..5.0f)
    val flowScale by float("FlowScale", 1.65f, 1.0f..3.0f)

    val expandPadding by float("ExpandPadding", 0.0f, 0.0f..16.0f, "px")
    val smoothRadius by float("SmoothRadius", 8.5f, 1.0f..16.0f, "px")

    val trail by boolean("Trail", false)
    val trailDecay by float("TrailDecay", 0.78f, 0.40f..0.96f)
        .visibleWhen { trail }
    val trailStrength by int("TrailStrength", 52, 10..100, "%")
        .visibleWhen { trail }
    val trailColor by color("TrailColor", Color4b(0x9E, 0xA8, 0xFF, 0xFF))
        .visibleWhen { trail }

    override val tag: String
        get() = styleMode.tag

    fun shouldRender(): Boolean {
        if (!running || mc.level == null) {
            return false
        }
        val localPlayer = mc.player ?: return false
        if (!mc.options.cameraType.isFirstPerson) {
            return false
        }
        if (onlyHoldingItem && localPlayer.mainHandItem.isEmpty && localPlayer.offhandItem.isEmpty) {
            return false
        }
        return true
    }

    override fun onDisabled() {
        HandWaterOutlineRenderer.resetTrail()
        super.onDisabled()
    }

}
