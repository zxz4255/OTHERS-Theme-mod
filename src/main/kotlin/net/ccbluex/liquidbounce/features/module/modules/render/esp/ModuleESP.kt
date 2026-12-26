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
package net.ccbluex.liquidbounce.features.module.modules.render.esp

import net.ccbluex.fastutil.enumSetAllOf
import net.ccbluex.fastutil.enumSetOf
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.features.misc.FriendManager
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.render.esp.modes.Esp2DMode
import net.ccbluex.liquidbounce.features.module.modules.render.esp.modes.EspBoxMode
import net.ccbluex.liquidbounce.features.module.modules.render.esp.modes.EspGlowMode
import net.ccbluex.liquidbounce.features.module.modules.render.esp.modes.EspLegacy2DMode
import net.ccbluex.liquidbounce.features.module.modules.render.esp.modes.EspMode
import net.ccbluex.liquidbounce.render.GenericDistanceHSBColorMode
import net.ccbluex.liquidbounce.render.GenericEntityHealthColorMode
import net.ccbluex.liquidbounce.render.GenericRainbowColorMode
import net.ccbluex.liquidbounce.render.GenericStaticColorMode
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.combat.EntityTaggingManager
import net.ccbluex.liquidbounce.utils.combat.Targets
import net.ccbluex.liquidbounce.utils.combat.shouldBeShown
import net.ccbluex.liquidbounce.utils.entity.cameraDistanceSq
import net.ccbluex.liquidbounce.utils.math.sq
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player

/**
 * ESP module
 *
 * Allows you to see targets through walls.
 */
object ModuleESP : ClientModule(
    name = "ESP",
    category = ModuleCategories.RENDER,
    aliases = listOf("PlayerESP"),
) {

    override val baseKey: String
        get() = "${ConfigSystem.KEY_PREFIX}.module.esp"

    val modes = choices("Mode", EspGlowMode, arrayOf(
        EspBoxMode,
        Esp2DMode,
        EspLegacy2DMode,
//        EspOutlineMode,
        EspGlowMode
    ))

    val entities by multiEnumChoice(
        "Entities",
        default = enumSetOf(
            Targets.PLAYERS,
            Targets.FRIENDS,
            Targets.HOSTILE,
            Targets.ANGERABLE,
            Targets.WATER_CREATURE,
            Targets.PASSIVE,
            Targets.INVISIBLE,
        ),
        choices = enumSetAllOf(),
    ).onChanged { _ ->
        refreshBoxModes()
    }

    val throughWalls by boolean("ThroughWalls", true)

    private val colorModes = choices("ColorMode", 2) {
        arrayOf(
            GenericDistanceHSBColorMode.entity(it),
            GenericEntityHealthColorMode(it),
            GenericStaticColorMode(it, Color4b(214, 168, 255, 255)),
            GenericRainbowColorMode(it)
        )
    }
    private val invisibleColor by color("Invisible", Color4b.ORANGE)
    private val friendColor by color("Friends", Color4b.GREEN)

    internal val maximumDistance by float("MaximumDistance", 128F, 1F..512F).onChanged { _ ->
        refreshBoxModes()
    }

    private fun refreshBoxModes() {
        val active = modes.activeMode as? EspMode.BoxBased ?: return
        if (active.running && inGame) {
            active.refreshPrepared()
        }
    }

    fun shouldRenderEntity(entity: Entity?): Boolean {
        return entity is LivingEntity &&
            entity.shouldBeShown(entities) &&
            entity.position().cameraDistanceSq() <= maximumDistance.sq()
    }

    fun shouldBypassOcclusion(entity: Entity?): Boolean {
        return EspGlowMode.running && throughWalls && shouldRenderEntity(entity)
    }

    fun getColor(entity: LivingEntity): Color4b {
        if (entity.hurtTime > 0) {
            if (EspGlowMode.running && EspGlowMode.pharosGlow) {
                val hurtFrac = (entity.hurtTime.coerceIn(0, 10) / 10.0)
                val base = colorModes.activeMode.getColor(entity)
                return base.interpolateTo(Color4b(255, 196, 248, 255), (0.45 + 0.55 * hurtFrac).coerceIn(0.0, 1.0))
            }
            return Color4b.RED
        }

        if (entity.isInvisible) {
            return invisibleColor
        }

        if (entity is Player) {
            if (FriendManager.isFriend(entity) && friendColor.a > 0) {
                return friendColor
            }

            EntityTaggingManager.getTag(entity).color?.let { return it }
        }

        return colorModes.activeMode.getColor(entity)
    }

    /**
     * Check if the entity requires true sight to be shown with the current ESP mode
     */
    fun requiresTrueSight(entity: LivingEntity) =
        modes.activeMode.requiresTrueSight && shouldRenderEntity(entity)

}
