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
package net.ccbluex.liquidbounce.features.module.modules.render.frostitemfx

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.item.isAxe
import net.ccbluex.liquidbounce.utils.item.isMiningTool
import net.ccbluex.liquidbounce.utils.item.isSpear
import net.ccbluex.liquidbounce.utils.item.isSword
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/**
 * First-person held-item frost material, pixel-hugging white staircase contour, Gaussian ice halo,
 * continuously gliding jagged lightning veins, 3D swept blade silk-veil slash ribbons, and 3D
 * volumetric billowing dry-ice plume — faithfully recreated from 100+ sequential cropped frames of `video3.mp4`.
 *
 * - Bare hands remain completely untouched (100% vanilla skin).
 * - All non-empty held items receive the cool slate-silver frosted finish, crisp 1px white contour,
 *   smooth Gaussian outer halo, and continuously scrolling sawtooth lightning veins.
 * - Eligible melee weapons (configurable via [vaporItems]) emit true 3D world-oriented billowing
 *   dry-ice mist along the blade & crossguard plus Catmull-Rom 3D swept silk slash ribbons.
 */
object ModuleFrostItemFX : ClientModule("FrostItemFX", ModuleCategories.RENDER) {

    enum class VaporItemFilter(override val tag: String) : Tagged {
        MELEE_WEAPONS("MeleeWeapons"),
        SWORDS_ONLY("SwordsOnly"),
        TOOLS_AND_WEAPONS("ToolsAndWeapons"),
        ALL_HELD_ITEMS("AllHeldItems"),
    }

    val vaporItems by enumChoice("VaporItems", VaporItemFilter.MELEE_WEAPONS)
    val intensity by float("Intensity", 1.0f, 0.2f..1.6f)
    val fillStrength by float("FillStrength", 0.94f, 0.0f..1.0f)
    val rimStrength by float("RimStrength", 1.0f, 0.0f..1.6f)
    val rimWidth by float("RimWidth", 1.15f, 0.8f..3.0f)
    val haloStrength by float("HaloStrength", 0.96f, 0.0f..1.6f)
    val haloRadius by float("HaloRadius", 1.0f, 0.4f..2.0f)
    val lightningStrength by float("LightningStrength", 1.0f, 0.0f..1.8f)
    val lightningSpeed by float("LightningSpeed", 1.0f, 0.1f..3.0f)
    val vaporStrength by float("VaporStrength", 1.05f, 0.0f..1.8f)
    val ribbonStrength by float("RibbonStrength", 1.08f, 0.0f..1.8f)
    val vaporRiseSpeed by float("VaporRiseSpeed", 1.0f, 0.2f..2.5f)
    val vaporCurl by float("VaporCurl", 1.0f, 0.1f..2.5f)
    val fillColor by color("FillColor", Color4b(118, 119, 128, 255))
    val glowColor by color("GlowColor", Color4b(238, 246, 255, 255))

    fun shouldEmitVapor(stack: ItemStack): Boolean {
        if (stack.isEmpty) return false
        return when (vaporItems) {
            VaporItemFilter.SWORDS_ONLY -> stack.isSword
            VaporItemFilter.MELEE_WEAPONS ->
                stack.isSword || stack.isAxe || stack.isSpear || stack.`is`(Items.TRIDENT) || stack.`is`(Items.MACE)
            VaporItemFilter.TOOLS_AND_WEAPONS ->
                stack.isSword || stack.isSpear || stack.isMiningTool || stack.`is`(Items.TRIDENT) || stack.`is`(Items.MACE)
            VaporItemFilter.ALL_HELD_ITEMS -> true
        }
    }

    override fun onDisabled() {
        FrostItemFxRenderer.close()
    }
}
