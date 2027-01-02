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

import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.event.events.PlayerJumpEvent
import net.ccbluex.liquidbounce.event.events.PlayerMoveEvent
import net.ccbluex.liquidbounce.event.events.PlayerTickEvent
import net.ccbluex.liquidbounce.event.events.PlayerVelocityStrafe
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.misc.SelfDestruct
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.combat.killaura.ModuleKillAura
import net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.KrsPathFinder
import net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.KrsPathLines
import net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.ModuleKrsKillAura
import net.ccbluex.liquidbounce.features.module.modules.movement.fly.ModuleFly
import net.ccbluex.liquidbounce.features.module.modules.movement.speed.ModuleSpeed
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MoverType
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 1:1 standalone port of Krs `TargetStrafe` (`targetstarft`), preserving every parameter, hysteresis band,
 * void/wall direction flip, collision binary-search, Speed/Fly integration, and glowing Strafe Ring.
 */
object ModuleKrsTargetStrafe : ClientModule(
    "KrsTargetStrafe",
    ModuleCategories.MOVEMENT,
    aliases = listOf("TargetStarft", "KrsStrafe"),
) {

    private const val RING_SEGMENTS = 48
    private const val APPROACH_ENTER_PADDING = 0.15
    private const val APPROACH_EXIT_PADDING = 0.15
    private const val MAX_APPROACH_WEIGHT = 0.65
    private const val MIN_DIRECTION_SPEED = 1.0E-4

    val strafeDistance by float("StrafeDistance", 1.0f, 0.3f..8.0f, "m")
    val strafeJumpOnly by boolean("StrafeJumpOnly", true)
    val strafeTargetPrediction by boolean("StrafeTargetPrediction", true)
    val strafeRing by boolean("StrafeRing", false)
    val requireSpeedOrFly by boolean("RequireSpeedOrFly", true)
    val fallbackToKillAura by boolean("FallbackToKillAura", true)

    private val RING_OWNER = Any()
    private val RING_KEY = Any()

    private var strafeDirection = 1
    private var lastTargetId = Int.MIN_VALUE
    private var approaching = false
    private var collidedLastTick = false
    private var overVoidLastTick = false

    override fun onRegistration() {
        super.onRegistration()
        KrsTargetStrafeHooks.init()
        KrsPathLines.init()
    }

    override fun onEnabled() {
        resetState()
    }

    override fun onDisabled() {
        if (!isKrsAuraStrafeActive()) {
            resetState()
            KrsPathLines.hide(RING_OWNER, RING_KEY)
        }
    }

    internal fun resetState() {
        strafeDirection = 1
        lastTargetId = Int.MIN_VALUE
        approaching = false
        collidedLastTick = false
        overVoidLastTick = false
    }

    private fun isKrsAuraStrafeActive(): Boolean =
        ModuleKrsKillAura.running && ModuleKrsKillAura.targetStrafeEnabled

    fun isActiveConfigEnabled(): Boolean =
        !SelfDestruct.isDestructed && (this.running || isKrsAuraStrafeActive())

    private val effectiveDistance: Double
        get() = (if (this.running) strafeDistance else ModuleKrsKillAura.strafeDistanceValue).toDouble().coerceAtLeast(0.3)

    private val effectiveJumpOnly: Boolean
        get() = if (this.running) strafeJumpOnly else ModuleKrsKillAura.strafeJumpOnlyValue

    private val effectiveTargetPrediction: Boolean
        get() = if (this.running) strafeTargetPrediction else ModuleKrsKillAura.strafeTargetPredictionValue

    private val effectiveStrafeRing: Boolean
        get() = if (this.running) strafeRing else ModuleKrsKillAura.strafeRingValue

    private val effectiveRequireSpeedOrFly: Boolean
        get() = if (this.running) requireSpeedOrFly else true

    fun resolveTarget(): LivingEntity? {
        if (ModuleKrsKillAura.running) {
            ModuleKrsKillAura.closestEntity?.let { if (it.isAlive && !it.isRemoved) return it }
        }
        if (this.running && fallbackToKillAura && ModuleKillAura.running) {
            ModuleKillAura.targetTracker.target?.let { if (it.isAlive && !it.isRemoved) return it }
        }
        return null
    }

    @JvmStatic
    fun targetStrafeHook(): Boolean {
        val player = mc.player ?: return false
        if (mc.level == null || !isActiveConfigEnabled()) return false

        if (effectiveRequireSpeedOrFly && !ModuleSpeed.running && !ModuleFly.running) {
            return false
        }

        if (effectiveJumpOnly && !mc.options.keyJump.isDown) {
            return false
        }

        if (player.isPassenger ||
            player.abilities.flying ||
            player.isInWater ||
            player.isInLava ||
            player.onClimbable()
        ) {
            return false
        }

        return resolveTarget() != null
    }

    @JvmStatic
    fun getDesiredMovementYaw(player: LocalPlayer): Float {
        val target = resolveTarget() ?: return player.yRot
        val dir = computeSteerUnit(player, target, hypot(player.deltaMovement.x, player.deltaMovement.z))
        if (hypot(dir[0], dir[1]) <= 1.0E-6) {
            return player.yRot
        }
        return Mth.wrapDegrees((atan2(dir[1], dir[0]) * Mth.RAD_TO_DEG).toFloat() - 90f)
    }

    @JvmStatic
    fun getCurrentMovementYaw(player: LocalPlayer): Float {
        val vx = player.deltaMovement.x
        val vz = player.deltaMovement.z
        if (hypot(vx, vz) >= MIN_DIRECTION_SPEED) {
            return Mth.wrapDegrees((atan2(vz, vx) * Mth.RAD_TO_DEG).toFloat() - 90f)
        }
        return getDesiredMovementYaw(player)
    }

    @JvmStatic
    fun steer(player: LocalPlayer, speed: Double, currentVx: Double, currentVz: Double): Vec3 {
        if (speed <= 0.0) {
            return Vec3.ZERO
        }
        val target = resolveTarget() ?: return Vec3(currentVx, 0.0, currentVz)
        val dir = computeSteerUnit(player, target, max(speed, hypot(currentVx, currentVz)))
        return Vec3(dir[0] * speed, 0.0, dir[1] * speed)
    }

    private fun computeTargetCenter(target: LivingEntity): Vec3 {
        return if (effectiveTargetPrediction) {
            Vec3(
                target.x + (target.x - target.xo),
                target.y,
                target.z + (target.z - target.zo),
            )
        } else {
            target.position()
        }
    }

    private fun computeSteerUnit(player: LocalPlayer, target: LivingEntity, lookaheadSpeed: Double): DoubleArray {
        if (target.id != lastTargetId) {
            lastTargetId = target.id
            val distInit = hypot(target.x - player.x, target.z - player.z)
            approaching = distInit > effectiveDistance + APPROACH_ENTER_PADDING
        }

        val center = computeTargetCenter(target)
        val radius = effectiveDistance

        var dir = computeRawUnit(player, center, radius, strafeDirection)
        val lookahead = max(0.45, lookaheadSpeed * 2.0)
        if (wouldCollideOrFall(player, dir[0] * lookahead, dir[1] * lookahead)) {
            val flipped = -strafeDirection
            val alt = computeRawUnit(player, center, radius, flipped)
            if (!wouldCollideOrFall(player, alt[0] * lookahead, alt[1] * lookahead)) {
                strafeDirection = flipped
                dir = alt
            }
        }
        return dir
    }

    private fun computeRawUnit(player: LocalPlayer, center: Vec3, radius: Double, direction: Int): DoubleArray {
        val rx = center.x - player.x
        val rz = center.z - player.z
        val dist = hypot(rx, rz)

        if (dist <= 1.0E-5) {
            val rad = Math.toRadians(player.yRot.toDouble())
            return doubleArrayOf(-sin(rad), cos(rad))
        }

        val ux = rx / dist
        val uz = rz / dist

        if (dist > radius + APPROACH_ENTER_PADDING) {
            approaching = true
        } else if (abs(dist - radius) <= APPROACH_EXIT_PADDING) {
            approaching = false
        }

        if (dist > radius * 2.2) {
            return doubleArrayOf(ux, uz)
        }

        val tx = -uz * direction
        val tz = ux * direction

        val radialBias = when {
            dist > radius + APPROACH_ENTER_PADDING || (approaching && dist > radius) -> {
                min(MAX_APPROACH_WEIGHT, (dist - radius) / max(radius, 0.35))
            }

            dist < radius - APPROACH_ENTER_PADDING -> {
                -min(MAX_APPROACH_WEIGHT, (radius - dist) / max(radius, 0.35))
            }

            else -> 0.0
        }

        val cx = tx * (1.0 - abs(radialBias)) + ux * radialBias
        val cz = tz * (1.0 - abs(radialBias)) + uz * radialBias
        val len = hypot(cx, cz)
        return if (len <= 1.0E-6) doubleArrayOf(tx, tz) else doubleArrayOf(cx / len, cz / len)
    }

    private fun wouldCollideOrFall(player: LocalPlayer, dx: Double, dz: Double): Boolean {
        val level = mc.level ?: return false
        val shifted = player.boundingBox.move(dx, 0.0, dz)
        if (!level.noCollision(player, shifted)) {
            return true
        }
        return KrsPathFinder.isFallingToVoid(player, dx, 0.0, dz)
    }

    internal fun preventHorizontalCollision(player: LocalPlayer, movement: Vec3): Vec3 {
        val level = mc.level ?: return movement
        if (hypot(movement.x, movement.z) <= 1.0E-6) return movement

        val baseBox = player.boundingBox
        val verticalMoved = baseBox.move(0.0, movement.y, 0.0)
        val checkBox = if (level.noCollision(player, verticalMoved)) verticalMoved else baseBox

        if (level.noCollision(player, checkBox.move(movement.x, 0.0, movement.z)) &&
            !KrsPathFinder.isFallingToVoid(player, movement.x, 0.0, movement.z)
        ) {
            return movement
        }

        var low = 0.0
        var high = 1.0
        for (i in 0 until 8) {
            val mid = (low + high) * 0.5
            val mx = movement.x * mid
            val mz = movement.z * mid
            val safe = level.noCollision(player, checkBox.move(mx, 0.0, mz)) &&
                !KrsPathFinder.isFallingToVoid(player, mx, 0.0, mz)
            if (safe) {
                low = mid
            } else {
                high = mid
            }
        }

        strafeDirection = -strafeDirection
        return Vec3(movement.x * low, movement.y, movement.z * low)
    }

    internal fun onTick() {
        if (!isActiveConfigEnabled()) {
            KrsPathLines.hide(RING_OWNER, RING_KEY)
            return
        }

        val player = mc.player
        if (player == null || mc.level == null) {
            resetState()
            KrsPathLines.hide(RING_OWNER, RING_KEY)
            return
        }

        val left = mc.options.keyLeft.isDown
        val right = mc.options.keyRight.isDown
        if (left && !right) {
            strafeDirection = 1
        } else if (right && !left) {
            strafeDirection = -1
        }

        if (targetStrafeHook()) {
            val collided = player.horizontalCollision
            if (collided && !collidedLastTick) {
                strafeDirection = -strafeDirection
            }
            collidedLastTick = collided

            val overVoid = KrsPathFinder.isFallingToVoid(player, player.deltaMovement.x, 0.0, player.deltaMovement.z)
            if (overVoid && !overVoidLastTick) {
                strafeDirection = -strafeDirection
            }
            overVoidLastTick = overVoid
        } else {
            collidedLastTick = false
            overVoidLastTick = false
        }

        val target = resolveTarget()
        if (effectiveStrafeRing && target != null) {
            val center = computeTargetCenter(target)
            val radius = effectiveDistance
            val ringPoints = ArrayList<Vec3>(RING_SEGMENTS + 1)
            val step = (PI * 2.0) / RING_SEGMENTS
            for (i in 0..RING_SEGMENTS) {
                val angle = i * step
                ringPoints.add(Vec3(center.x + cos(angle) * radius, target.y, center.z + sin(angle) * radius))
            }
            KrsPathLines.show(RING_OWNER, RING_KEY, null, ringPoints, KrsPathLines.TARGET_STRAFE)
        } else {
            KrsPathLines.hide(RING_OWNER, RING_KEY)
        }
    }

    private object KrsTargetStrafeHooks : EventListener {

        fun init() {
            // Registers listeners.
        }

        @Suppress("unused")
        private val worldHandler = handler<WorldChangeEvent> {
            resetState()
            KrsPathLines.hide(RING_OWNER, RING_KEY)
        }

        @Suppress("unused")
        private val tickHandler = handler<PlayerTickEvent> {
            onTick()
        }

        @Suppress("unused")
        private val velocityHandler = handler<PlayerVelocityStrafe> { event ->
            val player = mc.player ?: return@handler
            if (!targetStrafeHook()) return@handler

            val rawMag = hypot(event.movementInput.x, event.movementInput.z)
            val magnitude = if (rawMag <= 1.0E-4) 1.0 else min(1.0, rawMag)
            val steered = steer(
                player,
                event.speed.toDouble() * magnitude,
                player.deltaMovement.x,
                player.deltaMovement.z,
            )
            event.velocity = Vec3(steered.x, event.velocity.y, steered.z)
        }

        @Suppress("unused")
        private val jumpHandler = handler<PlayerJumpEvent> { event ->
            val player = mc.player ?: return@handler
            if (!targetStrafeHook()) return@handler
            event.yaw = getDesiredMovementYaw(player)
        }

        @Suppress("unused")
        private val moveHandler = handler<PlayerMoveEvent> { event ->
            val player = mc.player ?: return@handler
            if (event.type != MoverType.SELF || !targetStrafeHook()) return@handler
            event.movement = preventHorizontalCollision(player, event.movement)
        }
    }
}
