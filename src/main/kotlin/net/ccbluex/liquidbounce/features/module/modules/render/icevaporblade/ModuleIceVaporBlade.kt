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

package net.ccbluex.liquidbounce.features.module.modules.render.icevaporblade

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.minecraft.tags.ItemTags
import net.minecraft.world.item.ItemStack

/**
 * Ice Vapor Blade (`水汽剑`) — written completely from scratch to faithfully render:
 * 1. Crisp ~1.3px pure-white voxel-exact silhouette outline on held items,
 * 2. Soft wide (~30-34px) luminous cool ice-white outer glow halo,
 * 3. Full-coverage rising curl-advected fluid smoke covering the ENTIRE sword body
 *    (zero interior cutout) with cool silver-slate shadow folds, milky ice-white crests,
 *    billowing crossguard/flank plumes, and curved sweeping swing wakes,
 * 4. Razor-thin (~1.1px) animated branching jagged white polyline lightning arcs clipped
 *    inside held-item silhouettes (swords, bows, and offhand items; never on bare hands).
 */
object ModuleIceVaporBlade : ClientModule(
    name = "IceVaporBlade",
    category = ModuleCategories.RENDER,
    aliases = listOf("VaporBlade", "水汽剑", "冰气剑"),
) {

    enum class VaporTarget(override val tag: String) : Tagged {
        SWORDS("Swords"),
        WEAPONS("Weapons"),
        ALL_ITEMS("AllItems"),
    }

    enum class Quality(override val tag: String, val scale: Float) : Tagged {
        HIGH("High", 0.75f),
        BALANCED("Balanced", 0.50f),
        PERFORMANCE("Performance", 0.34f),
    }

    val vaporTarget by enumChoice("VaporTarget", VaporTarget.SWORDS)
    val accentAllItems by boolean("AccentAllItems", true)
    val quality by enumChoice("Quality", Quality.BALANCED)

    val vaporDensity by float("VaporDensity", 1.0f, 0.0f..1.8f)
    val plumeHeight by float("PlumeHeight", 1.0f, 0.4f..1.8f)
    val flowSpeed by float("FlowSpeed", 1.0f, 0.25f..2.5f)
    val swingWake by float("SwingWake", 1.0f, 0.0f..2.0f)

    val outlineWidth by float("OutlineWidth", 1.3f, 0.0f..3.0f)
    val haloStrength by float("HaloStrength", 1.0f, 0.0f..2.0f)
    val lightning by float("Lightning", 1.0f, 0.0f..2.0f)
    val lightningRate by float("LightningRate", 1.0f, 0.25f..2.5f)

    val crestColor by color("CrestColor", Color4b(245, 251, 255, 255))
    val shadowColor by color("ShadowColor", Color4b(176, 191, 209, 255))
    val glowColor by color("GlowColor", Color4b(217, 245, 255, 255))

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        IceVaporBladeRenderer.resetSimulation()
    }

    override fun onEnabled() {
        IceVaporBladeRenderer.resetSimulation()
    }

    override fun onDisabled() {
        IceVaporBladeRenderer.resetSimulation()
    }

    fun wantsVapor(stack: ItemStack): Boolean {
        if (stack.isEmpty) return false
        return when (vaporTarget) {
            VaporTarget.SWORDS -> stack.`is`(ItemTags.SWORDS)
            VaporTarget.WEAPONS -> stack.`is`(ItemTags.SWORDS) ||
                stack.`is`(ItemTags.AXES) ||
                stack.`is`(ItemTags.TRIDENT_ENCHANTABLE) ||
                stack.`is`(ItemTags.MACE_ENCHANTABLE)
            VaporTarget.ALL_ITEMS -> true
        }
    }

    fun wantsAccent(stack: ItemStack): Boolean {
        if (stack.isEmpty) return false
        return accentAllItems || wantsVapor(stack)
    }
}
