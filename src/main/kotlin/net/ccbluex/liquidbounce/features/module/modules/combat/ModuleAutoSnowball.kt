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
@file:Suppress("MagicNumber")

package net.ccbluex.liquidbounce.features.module.modules.combat

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.RotationUpdateEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.event.tickHandler
import net.ccbluex.liquidbounce.event.waitTicks
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.movement.ModuleFreeze
import net.ccbluex.liquidbounce.features.module.modules.player.ModuleBlink
import net.ccbluex.liquidbounce.features.module.modules.world.scaffold.ModuleScaffold
import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.aiming.RotationsValueGroup
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.aiming.point.PointTracker
import net.ccbluex.liquidbounce.utils.aiming.projectiles.SituationalProjectileAngleCalculator
import net.ccbluex.liquidbounce.utils.block.SwingMode
import net.ccbluex.liquidbounce.utils.client.SilentHotbar
import net.ccbluex.liquidbounce.utils.combat.TargetPriority
import net.ccbluex.liquidbounce.utils.combat.TargetTracker
import net.ccbluex.liquidbounce.utils.entity.PositionExtrapolation
import net.ccbluex.liquidbounce.utils.entity.getActualHealth
import net.ccbluex.liquidbounce.utils.entity.rotation
import net.ccbluex.liquidbounce.utils.inventory.HotbarItemSlot
import net.ccbluex.liquidbounce.utils.inventory.InventoryManager
import net.ccbluex.liquidbounce.utils.inventory.Slots
import net.ccbluex.liquidbounce.utils.inventory.useHotbarSlotOrOffhand
import net.ccbluex.liquidbounce.utils.kotlin.Priority
import net.ccbluex.liquidbounce.utils.math.sq
import net.ccbluex.liquidbounce.utils.render.TargetRenderer
import net.ccbluex.liquidbounce.utils.render.trajectory.TrajectoryInfo
import net.ccbluex.liquidbounce.utils.render.trajectory.TrajectoryInfoRenderer
import net.ccbluex.liquidbounce.utils.render.trajectory.TrajectoryType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.Items
import net.minecraft.world.phys.HitResult
import kotlin.math.abs

/**
 * AutoSnowball module
 *
 * Automatically aims at entities with ballistic prediction and silently throws snowballs.
 * Supports silent rotation, silent hotbar switching, trajectory verification, and full tuning.
 */
object ModuleAutoSnowball : ClientModule(
    name = "AutoSnowball",
    category = ModuleCategories.COMBAT,
    aliases = listOf("SnowballAim", "AutoThrowSnowball"),
) {

    private val aimMode by enumChoice("AimMode", AimMode.PROJECTILE)
    private val range by floatRange("Range", 2.5f..28.0f, 1.0f..48.0f, "blocks")
    private val minTargetHealth by float("MinTargetHealth", 0.0f, 0.0f..40.0f)
    private val extraLeadTicks by float("ExtraLeadTicks", 0.0f, -2.0f..6.0f, "ticks")
    private val maxFov by float("MaxFOV", 180.0f, 10.0f..180.0f, "°")

    private val targetTracker = tree(TargetTracker(TargetPriority.DISTANCE))
    private val pointTracker = tree(PointTracker(this))
    private val rotations = tree(RotationsValueGroup(this))

    private val silentAim by boolean("Silent", true)
    private val aimTolerance by float("AimTolerance", 3.5f, 0.5f..15.0f, "°")
    private val verifyTrajectory by boolean("VerifyTrajectory", true)
    private val maxSimTicks by int("MaxSimTicks", 50, 10..100, "ticks")
    private val requireLineOfSight by boolean("LineOfSight", true)

    private val silentSwitch by boolean("SilentSwitch", true)
    private val allowOffhand by boolean("AllowOffhand", true)
    private val slotResetDelay by intRange("SlotResetDelay", 0..1, 0..15, "ticks")
    private val cooldown by intRange("Cooldown", 6..12, 1..40, "ticks")
    private val swingMode by enumChoice("SwingMode", SwingMode.DO_NOT_HIDE)

    private val onlyOnGround by boolean("OnlyOnGround", false)
    private val pauseWhileUsing by boolean("PauseWhileUsing", true)
    private val pauseDuringScaffold by boolean("PauseDuringScaffold", true)
    private val ignoreOpenInventory by boolean("IgnoreOpenInventory", false)

    init {
        tree(TargetRenderer(this, targetTracker))
    }

    private val snowballSlot: HotbarItemSlot?
        get() = if (silentSwitch) {
            if (allowOffhand) {
                Slots.OffhandWithHotbar.findSlot(Items.SNOWBALL)
            } else {
                Slots.Hotbar.findSlot(Items.SNOWBALL)
            }
        } else {
            when {
                player.mainHandItem.`is`(Items.SNOWBALL) -> Slots.Hotbar.find { it.isSelected && it.itemStack.`is`(Items.SNOWBALL) }
                allowOffhand && player.offhandItem.`is`(Items.SNOWBALL) -> HotbarItemSlot.OFFHAND
                else -> null
            }
        }

    private fun canOperate(): Boolean {
        if (player.isDeadOrDying || player.isSpectator) return false
        if (!ignoreOpenInventory && InventoryManager.isInventoryOpen) return false
        if (onlyOnGround && !player.onGround()) return false
        if (pauseWhileUsing && player.isUsingItem) return false
        if (pauseDuringScaffold && ModuleScaffold.running) return false
        if (ModuleBlink.running || ModuleFreeze.running) return false
        return snowballSlot != null
    }

    private fun isWithinFov(target: LivingEntity): Boolean {
        if (maxFov >= 179.9f) return true
        val lookRot = Rotation.lookingAt(target.eyePosition, player.eyePosition)
        val delta = player.rotation.rotationDeltaTo(lookRot)
        val angle = kotlin.math.sqrt(delta.deltaYaw * delta.deltaYaw + delta.deltaPitch * delta.deltaPitch)
        return angle <= maxFov
    }

    private fun computeRotation(target: LivingEntity): Rotation? = when (aimMode) {
        AimMode.LINEAR -> {
            val eyes = player.eyePosition
            val point = pointTracker.findPoint(eyes, target, 1)
            Rotation.lookingAt(point.pos, eyes)
        }
        AimMode.PROJECTILE -> {
            val baseExtrapolation = PositionExtrapolation.getBestForEntity(target)
            val predicted = if (abs(extraLeadTicks) > 0.01f) {
                PositionExtrapolation.constant(
                    baseExtrapolation.getPositionInTicks(extraLeadTicks.toDouble())
                )
            } else {
                baseExtrapolation
            }
            SituationalProjectileAngleCalculator.calculateAngleFor(
                projectileInfo = TrajectoryInfo.GENERIC,
                sourcePos = player.eyePosition,
                targetPosFunction = predicted,
                targetShape = target.dimensions,
            )
        }
    }

    private fun isTrajectoryClear(rotation: Rotation, target: LivingEntity): Boolean {
        if (!verifyTrajectory) return true
        val sim = TrajectoryInfoRenderer.getHypotheticalTrajectory(
            simulationOwner = player,
            trajectoryInfo = TrajectoryInfo.GENERIC,
            trajectoryType = TrajectoryType.Snowball,
            rotation = rotation,
        ).runSimulation(maxSimTicks)

        val hit = sim.hitResult ?: return true
        if (hit.type != HitResult.Type.BLOCK) return true

        val eye = player.eyePosition
        val blockDistSq = hit.location.distanceToSqr(eye)
        val targetDistSq = target.eyePosition.distanceToSqr(eye)
        // Allow throwing as long as the snowball doesn't slam into a wall well before reaching the target
        return blockDistSq + 1.5 >= targetDistSq * 0.85
    }

    @Suppress("unused")
    private val rotationUpdateHandler = handler<RotationUpdateEvent> {
        if (!canOperate()) {
            targetTracker.reset()
            return@handler
        }

        val minSq = range.start.sq()
        val maxSq = range.endInclusive.sq()

        val target = targetTracker.selectFirst { enemy ->
            player.distanceToSqr(enemy) in minSq..maxSq &&
                enemy.getActualHealth() >= minTargetHealth &&
                (!requireLineOfSight || player.hasLineOfSight(enemy)) &&
                isWithinFov(enemy)
        } ?: return@handler

        val rotation = computeRotation(target) ?: return@handler
        if (!isTrajectoryClear(rotation, target)) return@handler

        if (silentAim) {
            RotationManager.setRotationTarget(
                rotations.toRotationTarget(rotation, considerInventory = !ignoreOpenInventory),
                Priority.IMPORTANT_FOR_USAGE_1,
                this@ModuleAutoSnowball,
            )
        } else {
            player.yRot = rotation.yaw
            player.xRot = rotation.pitch
        }
    }

    @Suppress("unused")
    private val throwHandler = tickHandler {
        if (!canOperate()) return@tickHandler

        val slot = snowballSlot ?: return@tickHandler
        val target = targetTracker.target ?: return@tickHandler

        val minSq = range.start.sq()
        val maxSq = range.endInclusive.sq()
        if (player.distanceToSqr(target) !in minSq..maxSq) return@tickHandler
        if (requireLineOfSight && !player.hasLineOfSight(target)) return@tickHandler

        val rotation = computeRotation(target) ?: return@tickHandler
        if (!isTrajectoryClear(rotation, target)) return@tickHandler

        val activeRot = if (silentAim) RotationManager.serverRotation else player.rotation
        if (activeRot.directionAngleTo(rotation) > aimTolerance) {
            return@tickHandler
        }

        val result = useHotbarSlotOrOffhand(
            slot = slot,
            ticksUntilReset = slotResetDelay.random(),
            yRot = rotation.yaw,
            xRot = rotation.pitch,
            swingMode = swingMode,
        )
        if (result.consumesAction()) {
            waitTicks(cooldown.random())
        }
    }

    override fun onDisabled() {
        targetTracker.reset()
        SilentHotbar.resetSlot(this)
    }

    private enum class AimMode(override val tag: String) : Tagged {
        PROJECTILE("Projectile"),
        LINEAR("Linear"),
    }
}
