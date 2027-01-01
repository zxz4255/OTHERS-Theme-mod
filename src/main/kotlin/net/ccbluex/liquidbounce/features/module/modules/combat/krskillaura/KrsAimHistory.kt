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

import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.event.events.PlayerTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.util.Mth
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 1:1 port of Krs `AimHistory` for Undetectable Rotating recorded human flick replay.
 */
object KrsAimHistory : EventListener {

    const val REQUIRED_FLICKS = 10
    private const val MIN_DEGREES_PER_TICK = 5f
    private const val MAX_FLICK_TICKS = 20

    private val flicks = arrayOfNulls<Flick>(REQUIRED_FLICKS)
    private var flickWriteIndex = 0
    var recordedFlickCount = 0
        private set

    private val currentStepYaws = FloatArray(MAX_FLICK_TICKS)
    private val currentStepPitches = FloatArray(MAX_FLICK_TICKS)
    private var currentLength = 0
    private var hasLastRotation = false
    private var lastYaw = 0f
    private var lastPitch = 0f

    fun init() {
        // Ensures event registration.
    }

    fun hasEnoughHistory(): Boolean = recordedFlickCount >= REQUIRED_FLICKS

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        resetCurrentFlick()
    }

    @Suppress("unused")
    private val playerTickHandler = handler<PlayerTickEvent> {
        val player = mc.player
        if (player == null || mc.level == null) {
            resetCurrentFlick()
            return@handler
        }

        if (mc.gui.screen() != null || RotationManager.currentRotation != null || ModuleKrsKillAura.isControllingRotation) {
            resetCurrentFlick()
            return@handler
        }

        val yaw = player.yRot
        val pitch = player.xRot
        if (!hasLastRotation) {
            hasLastRotation = true
            lastYaw = yaw
            lastPitch = pitch
            return@handler
        }

        val dy = Mth.wrapDegrees(yaw - lastYaw)
        val dp = pitch - lastPitch
        lastYaw = yaw
        lastPitch = pitch

        val speed = hypot(dy, dp)
        if (speed >= MIN_DEGREES_PER_TICK) {
            if (currentLength < MAX_FLICK_TICKS) {
                currentStepYaws[currentLength] = dy
                currentStepPitches[currentLength] = dp
                currentLength++
            }
            if (currentLength >= MAX_FLICK_TICKS) {
                finishCurrentFlick()
            }
        } else if (currentLength > 0) {
            finishCurrentFlick()
        }
    }

    fun createPlan(
        startYaw: Float,
        startPitch: Float,
        targetYaw: Float,
        targetPitch: Float,
        normalizer: (yaw: Float, pitch: Float, refYaw: Float, refPitch: Float) -> FloatArray,
    ): Plan? {
        if (!hasEnoughHistory()) return null

        val totalDeltaYaw = Mth.wrapDegrees(targetYaw - startYaw)
        val totalDeltaPitch = Mth.clamp(targetPitch, -90f, 90f) - startPitch
        if (hypot(totalDeltaYaw, totalDeltaPitch) < 1.0e-3f) return null

        val flick = flicks[ThreadLocalRandom.current().nextInt(recordedFlickCount)] ?: return null
        val n = flick.normYaws.size
        if (n <= 0) return null

        val planYaws = FloatArray(n)
        val planPitches = FloatArray(n)
        var curYaw = startYaw
        var curPitch = startPitch
        var accumNormYaw = 0f
        var accumNormPitch = 0f

        for (i in 0 until n) {
            accumNormYaw += flick.normYaws[i]
            accumNormPitch += flick.normPitches[i]
            val desiredYaw = if (i == n - 1) targetYaw else startYaw + totalDeltaYaw * accumNormYaw
            val desiredPitch = if (i == n - 1) {
                Mth.clamp(targetPitch, -90f, 90f)
            } else {
                Mth.clamp(startPitch + totalDeltaPitch * accumNormPitch, -90f, 90f)
            }
            val norm = normalizer(desiredYaw, desiredPitch, curYaw, curPitch)
            curYaw = norm[0]
            curPitch = norm[1]
            planYaws[i] = curYaw
            planPitches[i] = curPitch
        }

        return Plan(planYaws, planPitches)
    }

    private fun finishCurrentFlick() {
        val len = currentLength
        currentLength = 0
        if (len <= 0) return

        var sumYaw = 0f
        var sumPitch = 0f
        var absSumYaw = 0f
        var absSumPitch = 0f
        for (i in 0 until len) {
            sumYaw += currentStepYaws[i]
            sumPitch += currentStepPitches[i]
            absSumYaw += abs(currentStepYaws[i])
            absSumPitch += abs(currentStepPitches[i])
        }

        if (hypot(sumYaw, sumPitch) < MIN_DEGREES_PER_TICK) return

        val normYaws = FloatArray(len)
        val normPitches = FloatArray(len)
        for (i in 0 until len) {
            normYaws[i] = when {
                abs(sumYaw) >= 1.0f -> currentStepYaws[i] / sumYaw
                absSumYaw > 1.0e-4f -> abs(currentStepYaws[i]) / absSumYaw
                else -> 1.0f / len
            }
            normPitches[i] = when {
                abs(sumPitch) >= 1.0f -> currentStepPitches[i] / sumPitch
                absSumPitch > 1.0e-4f -> abs(currentStepPitches[i]) / absSumPitch
                else -> 1.0f / len
            }
        }

        flicks[flickWriteIndex] = Flick(normYaws, normPitches)
        flickWriteIndex = (flickWriteIndex + 1) % REQUIRED_FLICKS
        if (recordedFlickCount < REQUIRED_FLICKS) {
            recordedFlickCount++
        }
    }

    private fun resetCurrentFlick() {
        currentLength = 0
        hasLastRotation = false
    }

    private class Flick(
        val normYaws: FloatArray,
        val normPitches: FloatArray,
    )

    class Plan(
        private val yaws: FloatArray,
        private val pitches: FloatArray,
    ) {
        private var index = 0

        fun hasNext(): Boolean = index < yaws.size

        fun next(): FloatArray {
            val out = floatArrayOf(yaws[index], pitches[index])
            index++
            return out
        }
    }
}
