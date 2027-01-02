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
package net.ccbluex.liquidbounce.features.module.modules.movement

import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.utils.client.notification
import net.ccbluex.liquidbounce.utils.math.allEmpty
import net.ccbluex.liquidbounce.utils.math.toFixed
import kotlin.math.max

/**
 * AutoFreeze module
 *
 * Automatically enables [ModuleFreeze] when the player falls [fallDistance] blocks in air.
 */
object ModuleAutoFreeze : ClientModule(
    "AutoFreeze",
    ModuleCategories.MOVEMENT,
    aliases = listOf("FallFreeze", "VoidFreeze"),
    disableOnQuit = true,
) {

    private val fallDistance by float("FallDistance", 3.0f, 0.5f..30.0f, "blocks")
    private val minFallSpeed by float("MinFallSpeed", 0.05f, 0.0f..1.5f)
    private val onlyVoid by boolean("OnlyVoid", false)
    private val voidLevel by int("VoidLevel", 0, -256..64)
    private val ignoreFlying by boolean("IgnoreFlying", true)
    private val rearmOnGround by boolean("RearmOnGround", true)
    private val autoDisableOnGround by boolean("AutoDisableOnGround", false)
    private val cooldown by int("Cooldown", 10, 0..100, "ticks")
    private val notify by boolean("Notification", true)

    private var peakAirY: Double = Double.NaN
    private var triggeredThisFall: Boolean = false
    private var enabledByAutoFreeze: Boolean = false
    private var prevFreezeEnabled: Boolean = false
    private var cooldownTicks: Int = 0

    override fun onEnabled() {
        resetState()
        super.onEnabled()
    }

    override fun onDisabled() {
        resetState()
        super.onDisabled()
    }

    private fun resetState() {
        peakAirY = Double.NaN
        triggeredThisFall = false
        enabledByAutoFreeze = false
        prevFreezeEnabled = ModuleFreeze.enabled
        cooldownTicks = 0
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val freezeNow = ModuleFreeze.enabled
        if (prevFreezeEnabled && !freezeNow) {
            // Freeze was turned off (manually or by its own DisableOn condition)
            enabledByAutoFreeze = false
            cooldownTicks = cooldown
        }
        prevFreezeEnabled = freezeNow

        if (cooldownTicks > 0) {
            cooldownTicks--
        }

        val exempt = ignoreFlying && (
            player.abilities.flying ||
                player.isFallFlying ||
                player.isInLiquid ||
                player.onClimbable() ||
                player.isPassenger ||
                player.isSpectator
            )

        if (player.onGround() || exempt) {
            peakAirY = player.y
            triggeredThisFall = false
            if (autoDisableOnGround && enabledByAutoFreeze && ModuleFreeze.enabled) {
                ModuleFreeze.enabled = false
                enabledByAutoFreeze = false
            }
            return@handler
        }

        if (peakAirY.isNaN() || player.y > peakAirY) {
            peakAirY = player.y
        }

        if (freezeNow || triggeredThisFall || cooldownTicks > 0) {
            return@handler
        }

        if (player.deltaMovement.y > -minFallSpeed.toDouble()) {
            return@handler
        }

        val droppedBlocks = max(peakAirY - player.y, player.fallDistance)
        if (droppedBlocks < fallDistance.toDouble()) {
            return@handler
        }

        if (onlyVoid && !isOverVoid()) {
            return@handler
        }

        ModuleFreeze.enabled = true
        prevFreezeEnabled = true
        enabledByAutoFreeze = true
        triggeredThisFall = rearmOnGround
        cooldownTicks = cooldown

        if (notify) {
            notification(
                this.name,
                "Frozen after falling ${droppedBlocks.toFixed(1)} blocks",
                NotificationEvent.Severity.INFO,
            )
        }
    }

    private fun isOverVoid(): Boolean {
        val minCheckY = minOf(world.minY, voidLevel).toDouble()
        val checkBox = player.boundingBox.setMinY(minCheckY)
        return world.getBlockCollisions(player, checkBox).allEmpty()
    }
}
