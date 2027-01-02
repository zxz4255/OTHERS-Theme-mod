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
package net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura

import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.client.SilentHotbar
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.BowItem
import net.minecraft.world.item.FishingRodItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 1:1 port of Krs `KillAuraProjectiles`.
 */
class KrsKillAuraProjectiles(
    private val rotationApplier: (yaw: Float, pitch: Float, speed: Float, target: LivingEntity?) -> Unit,
    private val rotationStopper: () -> Unit,
    private val currentRotationGetter: (LocalPlayer) -> FloatArray,
    private val visualSwingSupplier: () -> Boolean,
) {

    companion object {
        private const val THROW_INTERVAL_TICKS = 10
        private const val SHOT_INTERVAL_TICKS = 12
        private const val ROD_INTERVAL_TICKS = 20
        private const val AIM_TIMEOUT_TICKS = 20
        private const val ROD_TIMEOUT_TICKS = 25
        private const val ROD_MIN_FLIGHT_TICKS = 4
        private const val THROWABLE_SPEED = 1.5
        private const val THROWABLE_MAX_DISTANCE = 16.0
        private const val ROD_MAX_DISTANCE = 9.0
        private const val ROD_GRAVITY = 0.03
        private const val ROD_DRAG = 0.92
        private const val BOW_MIN_DISTANCE = 5.0
        private const val MELEE_MARGIN = 0.5
        private const val AIM_TOLERANCE = 1.5f
        private const val MIN_CHARGE_TICKS = 3
        private const val MAX_CHARGE_TICKS = 40
        private const val SEARCH_STEPS = 24
        private const val MAX_FLIGHT_TICKS = 80
    }

    private enum class Kind {
        THROWABLE,
        BOW,
        ROD,
    }

    private enum class Phase {
        IDLE,
        AIMING,
        CHARGING,
        FISHING,
    }

    private var phase = Phase.IDLE
    private var kind: Kind? = null
    var activeTarget: LivingEntity? = null
        private set
    private var itemSlot = -1
    private var hasSlotOverride = false
    private var swapTick = Int.MIN_VALUE
    private var phaseStartTick = 0
    private var alignedTicks = 0
    private var lastThrowTick = Int.MIN_VALUE / 2
    private var lastShotTick = Int.MIN_VALUE / 2
    private var lastRodTick = Int.MIN_VALUE / 2
    private var rotating = false

    fun tick(
        throwables: Boolean,
        bow: Boolean,
        rod: Boolean,
        range: Double,
        chargeTicks: Int,
        meleeReach: Double,
        onlyPlayers: Boolean,
        throughWalls: Boolean,
        rotationSpeed: Float,
    ): Boolean {
        val player = mc.player
        if (player == null || mc.gameMode == null || mc.level == null) {
            reset(false)
            return false
        }

        return when (phase) {
            Phase.AIMING -> continueAiming(player, range, meleeReach, onlyPlayers, rotationSpeed)
            Phase.CHARGING -> continueCharging(player, chargeTicks, range, meleeReach, onlyPlayers, rotationSpeed)
            Phase.FISHING -> continueFishing(player, range, meleeReach, onlyPlayers)
            Phase.IDLE -> startIfReady(
                player,
                throwables,
                bow,
                rod,
                range,
                meleeReach,
                onlyPlayers,
                throughWalls,
                rotationSpeed,
            )
        }
    }

    private fun startIfReady(
        player: LocalPlayer,
        throwables: Boolean,
        bow: Boolean,
        rod: Boolean,
        range: Double,
        meleeReach: Double,
        onlyPlayers: Boolean,
        throughWalls: Boolean,
        rotationSpeed: Float,
    ): Boolean {
        restoreSlot(false)
        if (hasSlotOverride) return false

        stopRotating()
        if ((!throwables && !bow && !rod) || player.isUsingItem || mc.gui.screen() != null) {
            return false
        }

        val candidate = ModuleKrsKillAura.findNearestEnemy(range, onlyPlayers) ?: return false
        if (hasMeleeTarget(player, meleeReach, onlyPlayers)) {
            return false
        }
        if (!throughWalls && !player.hasLineOfSight(candidate)) {
            return false
        }

        val distance = distanceTo(player, candidate)
        val now = player.tickCount
        val inventory = player.inventory

        if (rod && distance <= ROD_MAX_DISTANCE && now - lastRodTick >= ROD_INTERVAL_TICKS && player.fishing == null) {
            val slot = findSlot(inventory) { it.item is FishingRodItem }
            if (slot != -1) {
                return beginAiming(player, Kind.ROD, candidate, slot, rotationSpeed)
            }
        }

        if (throwables && candidate.hurtTime == 0 && distance <= THROWABLE_MAX_DISTANCE && now - lastThrowTick >= THROW_INTERVAL_TICKS) {
            val slot = findSlot(inventory) { isThrowable(it) }
            if (slot != -1) {
                return beginAiming(player, Kind.THROWABLE, candidate, slot, rotationSpeed)
            }
        }

        if (bow && distance >= BOW_MIN_DISTANCE && now - lastShotTick >= SHOT_INTERVAL_TICKS) {
            val slot = findSlot(inventory) { stack ->
                stack.item is BowItem && (player.abilities.instabuild || !player.getProjectile(stack).isEmpty)
            }
            if (slot != -1) {
                return beginAiming(player, Kind.BOW, candidate, slot, rotationSpeed)
            }
        }
        return false
    }

    private fun beginAiming(
        player: LocalPlayer,
        kind: Kind,
        candidate: LivingEntity,
        slot: Int,
        rotationSpeed: Float,
    ): Boolean {
        this.kind = kind
        this.activeTarget = candidate
        this.itemSlot = slot
        this.phase = Phase.AIMING
        this.phaseStartTick = player.tickCount
        this.alignedTicks = 0
        aim(player, rotationSpeed, 0)
        return true
    }

    private fun continueAiming(
        player: LocalPlayer,
        range: Double,
        meleeReach: Double,
        onlyPlayers: Boolean,
        rotationSpeed: Float,
    ): Boolean {
        val currentKind = kind
        if (currentKind == null ||
            !isValidTarget(player, range, onlyPlayers) ||
            hasMeleeTarget(player, meleeReach, onlyPlayers) ||
            player.tickCount - phaseStartTick > AIM_TIMEOUT_TICKS ||
            player.isUsingItem ||
            !isExpectedItem(currentKind, player.inventory.getItem(itemSlot))
        ) {
            abort()
            return false
        }

        val wanted = aim(player, rotationSpeed, if (currentKind == Kind.BOW) MIN_CHARGE_TICKS else 0)
        val curRot = currentRotationGetter(player)
        val aligned = abs(Mth.wrapDegrees(curRot[0] - wanted[0])) <= AIM_TOLERANCE &&
            abs(curRot[1] - wanted[1]) <= AIM_TOLERANCE
        alignedTicks = if (aligned) alignedTicks + 1 else 0
        if (alignedTicks < 2) {
            return true
        }

        selectSlot(player, itemSlot)
        when (currentKind) {
            Kind.THROWABLE -> {
                useItem(player)
                lastThrowTick = player.tickCount
                finish(player)
            }

            Kind.BOW -> {
                KrsItemUseHold.hold(this)
                useItem(player)
                if (!player.isUsingItem) {
                    KrsItemUseHold.release(this)
                    finish(player)
                    return false
                }
                phase = Phase.CHARGING
                phaseStartTick = player.tickCount
            }

            Kind.ROD -> {
                useItem(player)
                lastRodTick = player.tickCount
                phase = Phase.FISHING
                phaseStartTick = player.tickCount
            }
        }
        return true
    }

    private fun continueCharging(
        player: LocalPlayer,
        chargeTicks: Int,
        range: Double,
        meleeReach: Double,
        onlyPlayers: Boolean,
        rotationSpeed: Float,
    ): Boolean {
        if (hasSlotOverride) {
            SilentHotbar.selectSlotSilently(this, itemSlot, MAX_CHARGE_TICKS)
        }
        val stillCharging = player.isUsingItem &&
            player.useItem.item is BowItem &&
            SilentHotbar.serversideSlot == itemSlot
        if (!stillCharging || !isValidTarget(player, range, onlyPlayers)) {
            releaseBow(player, false)
            return false
        }

        val used = player.ticksUsingItem
        aim(player, rotationSpeed, used + 1)
        val meleeThreat = hasMeleeTarget(player, meleeReach, onlyPlayers)
        if (used >= max(MIN_CHARGE_TICKS, chargeTicks) ||
            (meleeThreat && used >= MIN_CHARGE_TICKS) ||
            used >= MAX_CHARGE_TICKS
        ) {
            releaseBow(player, true)
            return false
        }
        return true
    }

    private fun releaseBow(player: LocalPlayer, shot: Boolean) {
        KrsItemUseHold.release(this)
        val gm = mc.gameMode
        if (player.isUsingItem && gm != null) {
            KrsItemUseHold.forceRelease {
                gm.releaseUsingItem(player)
            }
        }
        if (shot) {
            lastShotTick = player.tickCount
        }
        finish(player)
    }

    private fun continueFishing(
        player: LocalPlayer,
        range: Double,
        meleeReach: Double,
        onlyPlayers: Boolean,
    ): Boolean {
        if (hasSlotOverride) {
            SilentHotbar.selectSlotSilently(this, itemSlot, ROD_TIMEOUT_TICKS + 4)
        }
        val hook = player.fishing
        val holdingRod = SilentHotbar.serversideSlot == itemSlot &&
            player.inventory.getItem(itemSlot).item is FishingRodItem
        val elapsed = player.tickCount - phaseStartTick
        if (!holdingRod) {
            finish(player)
            return false
        }

        val target = activeTarget
        val hooked = hook != null && target != null && hook.hookedIn === target
        val timedOut = elapsed > ROD_TIMEOUT_TICKS
        val landed = hook == null && elapsed > ROD_MIN_FLIGHT_TICKS
        val meleeThreat = hasMeleeTarget(player, meleeReach, onlyPlayers) && elapsed > ROD_MIN_FLIGHT_TICKS
        if (hooked || timedOut || landed || meleeThreat || !isValidTarget(player, range, onlyPlayers)) {
            if (hook != null) {
                useItem(player)
            }
            finish(player)
            return false
        }
        return true
    }

    private fun aim(player: LocalPlayer, rotationSpeed: Float, bowTicks: Int): FloatArray {
        val target = activeTarget ?: return floatArrayOf(player.yRot, player.xRot)
        val eye = player.eyePosition
        val yaw: Float
        val pitch: Float

        if (kind == Kind.ROD) {
            val center = target.boundingBox.center
            val velocity = Vec3(target.x - target.xo, 0.0, target.z - target.zo)
            var aimPoint = center
            var flight = 0
            var solvedPitch = 0f
            for (pass in 0 until 3) {
                aimPoint = center.add(velocity.scale(flight.toDouble()))
                val sol = solveRodPitch(hypot(aimPoint.x - eye.x, aimPoint.z - eye.z), aimPoint.y - eye.y)
                solvedPitch = sol[0]
                flight = sol[1].toInt()
            }
            pitch = solvedPitch
            yaw = (Mth.atan2(aimPoint.z - eye.z, aimPoint.x - eye.x) * Mth.RAD_TO_DEG).toFloat() - 90f
        } else {
            val throwable = kind == Kind.THROWABLE
            val speed = if (throwable) {
                THROWABLE_SPEED
            } else {
                max(0.3, BowItem.getPowerForTime(max(1, bowTicks)) * 3.0)
            }
            val origin = if (throwable) eye.subtract(0.0, 0.1, 0.0) else eye
            val solution = KrsBallistics.aim(
                origin,
                target,
                speed,
                if (throwable) KrsBallistics.THROWABLE_GRAVITY else KrsBallistics.ARROW_GRAVITY,
                throwable,
                true,
            )
            yaw = solution.yaw
            pitch = solution.pitch
        }

        rotationApplier(yaw, pitch, rotationSpeed, target)
        rotating = true
        return floatArrayOf(yaw, pitch)
    }

    private fun solveRodPitch(horizontal: Double, height: Double): FloatArray {
        var low = -75.0
        var high = 75.0
        var best = floatArrayOf(0f, 0f)
        var bestError = Double.MAX_VALUE
        for (step in 0 until SEARCH_STEPS) {
            val elevation = (low + high) / 2.0
            val result = rodHeightAt(elevation, horizontal)
            val error = abs(result[0] - height)
            if (error < bestError) {
                bestError = error
                best = floatArrayOf((-elevation).toFloat(), result[1].toFloat())
            }
            if (result[0] < height) {
                low = elevation
            } else {
                high = elevation
            }
        }
        return best
    }

    private fun rodHeightAt(elevationDegrees: Double, horizontal: Double): DoubleArray {
        val slope = tan(Math.toRadians(elevationDegrees)).coerceIn(-5.0, 5.0)
        val factor = 0.6 / sqrt(1.0 + slope * slope) + 0.5
        var vx = factor
        var vy = slope * factor
        var x = 0.0
        var y = 0.0
        for (tick in 1..MAX_FLIGHT_TICKS) {
            vy -= ROD_GRAVITY
            val nextX = x + vx
            val nextY = y + vy
            if (nextX >= horizontal) {
                val fraction = if (vx <= 1.0E-6) 0.0 else (horizontal - x) / vx
                return doubleArrayOf(y + vy * fraction, tick.toDouble())
            }
            x = nextX
            y = nextY
            vx *= ROD_DRAG
            vy *= ROD_DRAG
            if (vx < 1.0E-3) break
        }
        return doubleArrayOf(-1.0E9, MAX_FLIGHT_TICKS.toDouble())
    }

    private fun useItem(player: LocalPlayer) {
        val gm = mc.gameMode ?: return
        val savedYaw = player.yRot
        val savedPitch = player.xRot
        val managed = RotationManager.currentRotation
        if (managed != null) {
            player.yRot = managed.yaw
            player.xRot = managed.pitch
        }
        try {
            if (gm.useItem(player, InteractionHand.MAIN_HAND).consumesAction()) {
                KrsPlayerUtil.sendSwing(visualSwingSupplier(), InteractionHand.MAIN_HAND)
            }
        } finally {
            player.yRot = savedYaw
            player.xRot = savedPitch
        }
    }

    private fun isValidTarget(player: LocalPlayer, range: Double, onlyPlayers: Boolean): Boolean {
        val t = activeTarget ?: return false
        return ModuleKrsKillAura.isEnemy(t, onlyPlayers) && t.distanceToSqr(player) <= range * range
    }

    private fun isExpectedItem(kind: Kind, stack: ItemStack): Boolean = when (kind) {
        Kind.THROWABLE -> isThrowable(stack)
        Kind.BOW -> stack.item is BowItem
        Kind.ROD -> stack.item is FishingRodItem
    }

    private fun isThrowable(stack: ItemStack): Boolean =
        stack.`is`(Items.SNOWBALL) ||
            stack.`is`(Items.EGG) ||
            stack.`is`(Items.BLUE_EGG) ||
            stack.`is`(Items.BROWN_EGG)

    private fun hasMeleeTarget(player: LocalPlayer, meleeReach: Double, onlyPlayers: Boolean): Boolean {
        val reach = meleeReach + MELEE_MARGIN
        val nearest = ModuleKrsKillAura.findNearestEnemy(reach + 2.0, onlyPlayers) ?: return false
        return nearest.boundingBox.distanceToSqr(player.eyePosition) <= reach * reach
    }

    private fun distanceTo(player: LocalPlayer, entity: LivingEntity): Double =
        sqrt(entity.boundingBox.distanceToSqr(player.eyePosition))

    private fun finish(player: LocalPlayer) {
        phase = Phase.IDLE
        activeTarget = null
        swapTick = player.tickCount
    }

    private fun abort() {
        phase = Phase.IDLE
        activeTarget = null
        stopRotating()
    }

    private fun selectSlot(player: LocalPlayer, slot: Int) {
        if (SilentHotbar.serversideSlot != slot) {
            hasSlotOverride = true
            SilentHotbar.selectSlotSilently(this, slot, MAX_CHARGE_TICKS + 5)
            mc.gameMode?.ensureHasSentCarriedItem()
        }
        swapTick = player.tickCount
    }

    private fun restoreSlot(force: Boolean) {
        val player = mc.player
        if (!hasSlotOverride || player == null) {
            if (player == null) {
                SilentHotbar.resetSlot(this)
                hasSlotOverride = false
            }
            return
        }
        if (!force && player.tickCount <= swapTick) return

        SilentHotbar.resetSlot(this)
        mc.gameMode?.ensureHasSentCarriedItem()
        hasSlotOverride = false
        itemSlot = -1
    }

    private fun stopRotating() {
        if (rotating) {
            rotationStopper()
            rotating = false
        }
    }

    fun reset(restore: Boolean) {
        val player = mc.player
        if (phase == Phase.CHARGING && player != null) {
            releaseBow(player, false)
        }
        if (phase == Phase.FISHING && player != null && player.fishing != null && mc.gameMode != null) {
            useItem(player)
        }
        KrsItemUseHold.release(this)
        phase = Phase.IDLE
        activeTarget = null
        if (restore) {
            restoreSlot(true)
        } else {
            SilentHotbar.resetSlot(this)
            hasSlotOverride = false
        }
        stopRotating()
    }

    private inline fun findSlot(inventory: Inventory, matcher: (ItemStack) -> Boolean): Int {
        val cur = SilentHotbar.serversideSlot
        if (Inventory.isHotbarSlot(cur) && matcher(inventory.getItem(cur))) {
            return cur
        }
        for (slot in 0 until Inventory.getSelectionSize()) {
            if (matcher(inventory.getItem(slot))) {
                return slot
            }
        }
        return -1
    }
}
