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

import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 1:1 port of Krs `Ballistics`.
 */
object KrsBallistics {

    const val ARROW_GRAVITY = 0.05
    const val THROWABLE_GRAVITY = 0.03
    const val AIR_DRAG = 0.99
    private const val MAX_FLIGHT_TICKS = 120
    private const val SEARCH_STEPS = 24
    private const val PREDICTION_PASSES = 4

    data class Solution(
        val yaw: Float,
        val pitch: Float,
        val flightTicks: Int,
        val aimPoint: Vec3,
    )

    fun aim(
        eye: Vec3,
        target: Entity,
        speed: Double,
        gravity: Double,
        gravityFirst: Boolean,
        predict: Boolean,
    ): Solution {
        val center = target.boundingBox.center
        val velocity = Vec3(
            target.x - target.xo,
            if (target.onGround()) 0.0 else target.y - target.yo,
            target.z - target.zo,
        )
        var aim = center
        var pitch = 0f
        var flightTicks = 0
        for (pass in 0 until PREDICTION_PASSES) {
            aim = if (predict) center.add(velocity.scale(flightTicks.toDouble())) else center
            val solution = solvePitch(speed, gravity, gravityFirst, hypot(aim.x - eye.x, aim.z - eye.z), aim.y - eye.y)
            pitch = solution[0]
            flightTicks = solution[1].toInt()
            if (!predict) break
        }

        val yaw = (Mth.atan2(aim.z - eye.z, aim.x - eye.x) * Mth.RAD_TO_DEG).toFloat() - 90f
        return Solution(yaw, pitch, flightTicks, aim)
    }

    fun solvePitch(
        speed: Double,
        gravity: Double,
        gravityFirst: Boolean,
        horizontal: Double,
        height: Double,
    ): FloatArray {
        var low = -89.0
        var high = 45.0
        var best = floatArrayOf(-45f, 0f)
        var bestError = Double.MAX_VALUE
        for (step in 0 until SEARCH_STEPS) {
            val elevation = (low + high) / 2.0
            val result = heightAt(speed, gravity, gravityFirst, elevation, horizontal)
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

    private fun heightAt(
        speed: Double,
        gravity: Double,
        gravityFirst: Boolean,
        elevationDegrees: Double,
        horizontal: Double,
    ): DoubleArray {
        val radians = Math.toRadians(elevationDegrees)
        var vx = cos(radians) * speed
        var vy = sin(radians) * speed
        var x = 0.0
        var y = 0.0
        for (tick in 1..MAX_FLIGHT_TICKS) {
            if (gravityFirst) {
                vy = (vy - gravity) * AIR_DRAG
                vx *= AIR_DRAG
            }

            val nextX = x + vx
            val nextY = y + vy
            if (nextX >= horizontal) {
                val fraction = if (vx <= 1.0E-6) 0.0 else (horizontal - x) / vx
                return doubleArrayOf(y + vy * fraction, tick.toDouble())
            }
            x = nextX
            y = nextY

            if (!gravityFirst) {
                vx *= AIR_DRAG
                vy = vy * AIR_DRAG - gravity
            }
            if (vx < 1.0E-3) break
        }
        return doubleArrayOf(-1.0E9, MAX_FLIGHT_TICKS.toDouble())
    }
}
