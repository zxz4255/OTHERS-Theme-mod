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

package net.ccbluex.liquidbounce.features.module.modules.render.cs2knife

import org.joml.Vector3f
import kotlin.random.Random

/**
 * 100% faithful port of all 5 TACZ Lua melee state machines from `CS2 Knifes Pack v1.0.1`:
 * - `default_melee_state_machine.lua` (Bayonet, Karambit, M9, Shadow Daggers, Stiletto, Huntsman)
 * - `butterfly_melee_state_machine.lua` (Butterfly: random `draw`/`draw_1`, random `inspect`/`inspect_1`/`inspect_2`)
 * - `css_melee_state_machine.lua` (Classic Knife: alternating `static_idle` 13.72s / `static_idle_1` 3.96s)
 * - `skeleton_melee_state_machine.lua` (Skeleton: random `draw`/`draw_1`, random `inspect`/`inspect_1`)
 * - `talon_melee_state_machine.lua` (Talon: random `inspect`/`inspect_1`)
 */
class Cs2KnifeStateMachine {

    enum class State {
        IDLE,
        DRAW,
        INSPECT,
        MELEE
    }

    var knifeType: Cs2KnifeType = Cs2KnifeType.BUTTERFLY
        private set
    var state: State = State.IDLE
        private set

    var currentClip: BedrockAnimationClip? = null
        private set
    var currentTime: Float = 0f
        private set

    // Crossfade transition state (exact Lua blend times: 0.05s melee/draw, 0.2s idle/inspect)
    var blendFromClip: BedrockAnimationClip? = null
        private set
    var blendFromTime: Float = 0f
        private set
    var blendElapsed: Float = 0f
        private set
    var blendDuration: Float = 0f
        private set

    private var currentLoopOverride: BedrockLoopMode? = null
    private var leftAttackToggle: Boolean = false
    private var cssIdlePhase: Int = 0
    private var lastUpdateNanos: Long = 0L
    private var lastSoundCursor: Float = -1f

    // Reusable scratch vectors for zero-allocation sampling
    private val tmpPosA = Vector3f()
    private val tmpRotA = Vector3f()
    private val tmpSclA = Vector3f()
    private val tmpPosB = Vector3f()
    private val tmpRotB = Vector3f()
    private val tmpSclB = Vector3f()

    fun resetForKnife(type: Cs2KnifeType, animSet: Cs2AnimationSet, triggerDrawAnim: Boolean, soundEnabled: Boolean, soundVolume: Float) {
        knifeType = type
        leftAttackToggle = false
        cssIdlePhase = 0
        blendFromClip = null
        blendDuration = 0f
        blendElapsed = 0f
        lastUpdateNanos = System.nanoTime()
        if (triggerDrawAnim) {
            triggerDraw(animSet, soundEnabled, soundVolume)
        } else {
            enterIdle(animSet, blendSec = 0f, soundEnabled = false, soundVolume = 0f)
        }
    }

    fun triggerDraw(animSet: Cs2AnimationSet, soundEnabled: Boolean, soundVolume: Float) {
        val clipName = when (knifeType.machineKind) {
            Cs2KnifeMachineKind.BUTTERFLY,
            Cs2KnifeMachineKind.SKELETON -> {
                if (Random.nextBoolean() && animSet["draw_1"] != null) "draw_1" else "draw"
            }
            else -> "draw"
        }
        val clip = animSet[clipName] ?: animSet["draw"]
        if (clip != null) {
            state = State.DRAW
            startClip(clip, loopOverride = BedrockLoopMode.ONCE, blendSec = 0.05f, soundEnabled = soundEnabled, soundVolume = soundVolume)
        } else {
            enterIdle(animSet, blendSec = 0.1f, soundEnabled = soundEnabled, soundVolume = soundVolume)
        }
    }

    fun triggerInspect(animSet: Cs2AnimationSet, soundEnabled: Boolean, soundVolume: Float) {
        // Exact Lua rule: can inspect from idle or re-trigger inspect (never blocked mid-inspect!)
        val clipName = when (knifeType.machineKind) {
            Cs2KnifeMachineKind.BUTTERFLY -> {
                val choices = listOfNotNull(
                    "inspect".takeIf { animSet["inspect"] != null },
                    "inspect_1".takeIf { animSet["inspect_1"] != null },
                    "inspect_2".takeIf { animSet["inspect_2"] != null },
                )
                if (choices.isNotEmpty()) choices[Random.nextInt(choices.size)] else "inspect"
            }
            Cs2KnifeMachineKind.SKELETON,
            Cs2KnifeMachineKind.TALON -> {
                if (Random.nextBoolean() && animSet["inspect_1"] != null) "inspect_1" else "inspect"
            }
            else -> "inspect"
        }
        val clip = animSet[clipName] ?: animSet["inspect"] ?: return
        state = State.INSPECT
        // Use ONCE so inspect transitions cleanly back to static_idle upon completion
        // (even on `push` whose JSON marks `hold_on_last_frame`, holding for full duration then smoothly returning).
        startClip(clip, loopOverride = BedrockLoopMode.ONCE, blendSec = 0.2f, soundEnabled = soundEnabled, soundVolume = soundVolume)
    }

    fun triggerAttackLeft(animSet: Cs2AnimationSet, soundEnabled: Boolean, soundVolume: Float) {
        val primary = if (leftAttackToggle) "melee_2" else "melee_1"
        val fallback = if (leftAttackToggle) "melee_1" else "melee_2"
        leftAttackToggle = !leftAttackToggle
        val clip = animSet[primary] ?: animSet[fallback] ?: return
        state = State.MELEE
        startClip(clip, loopOverride = BedrockLoopMode.ONCE, blendSec = 0.05f, soundEnabled = soundEnabled, soundVolume = soundVolume)
    }

    fun triggerAttackRight(animSet: Cs2AnimationSet, soundEnabled: Boolean, soundVolume: Float) {
        val clip = animSet["melee_3"] ?: animSet["melee_1"] ?: return
        state = State.MELEE
        startClip(clip, loopOverride = BedrockLoopMode.ONCE, blendSec = 0.05f, soundEnabled = soundEnabled, soundVolume = soundVolume)
    }

    private fun enterIdle(animSet: Cs2AnimationSet, blendSec: Float, soundEnabled: Boolean, soundVolume: Float) {
        state = State.IDLE
        if (knifeType.machineKind == Cs2KnifeMachineKind.CSS) {
            val clipName = if (cssIdlePhase == 0) "static_idle" else "static_idle_1"
            val clip = animSet[clipName] ?: animSet["static_idle"] ?: return
            startClip(clip, loopOverride = BedrockLoopMode.ONCE, blendSec = blendSec, soundEnabled = soundEnabled, soundVolume = soundVolume)
        } else {
            val clip = animSet["static_idle"] ?: animSet["idle"] ?: return
            startClip(clip, loopOverride = BedrockLoopMode.LOOP, blendSec = blendSec, soundEnabled = soundEnabled, soundVolume = soundVolume)
        }
    }

    private fun startClip(
        clip: BedrockAnimationClip,
        loopOverride: BedrockLoopMode?,
        blendSec: Float,
        soundEnabled: Boolean,
        soundVolume: Float,
    ) {
        if (blendSec > 0.001f && currentClip != null) {
            blendFromClip = currentClip
            blendFromTime = currentTime
            blendDuration = blendSec
            blendElapsed = 0f
        } else {
            blendFromClip = null
            blendDuration = 0f
            blendElapsed = 0f
        }
        currentClip = clip
        currentTime = 0f
        currentLoopOverride = loopOverride
        lastSoundCursor = -1f
        lastUpdateNanos = System.nanoTime()

        // Trigger t == 0.0 sound cues immediately
        fireSoundCues(clip, -0.001f, 0.0f, soundEnabled, soundVolume)
        lastSoundCursor = 0.0f
    }

    fun update(animSet: Cs2AnimationSet, speed: Float, soundEnabled: Boolean, soundVolume: Float) {
        val now = System.nanoTime()
        if (lastUpdateNanos == 0L) {
            lastUpdateNanos = now
            return
        }
        val rawDt = (now - lastUpdateNanos) * 1e-9f
        lastUpdateNanos = now
        val dt = rawDt.coerceIn(0f, 0.05f) * speed.coerceIn(0.1f, 4.0f)

        val clip = currentClip
        if (clip == null) {
            enterIdle(animSet, blendSec = 0f, soundEnabled = soundEnabled, soundVolume = soundVolume)
            return
        }

        if (blendFromClip != null && blendDuration > 0f) {
            blendElapsed += rawDt.coerceIn(0f, 0.05f)
            if (blendElapsed >= blendDuration) {
                blendFromClip = null
                blendDuration = 0f
                blendElapsed = 0f
            }
        }

        val prevTime = currentTime
        val nextTime = prevTime + dt
        val length = clip.length
        val mode = currentLoopOverride ?: clip.loopMode

        if (length <= 1e-4f) {
            if (mode == BedrockLoopMode.ONCE && state != State.IDLE) {
                enterIdle(animSet, blendSec = 0.15f, soundEnabled = soundEnabled, soundVolume = soundVolume)
            }
            return
        }

        when (mode) {
            BedrockLoopMode.LOOP -> {
                if (nextTime >= length) {
                    fireSoundCues(clip, lastSoundCursor, length, soundEnabled, soundVolume)
                    val wrapped = nextTime % length
                    currentTime = wrapped
                    fireSoundCues(clip, -0.001f, wrapped, soundEnabled, soundVolume)
                    lastSoundCursor = wrapped
                } else {
                    currentTime = nextTime
                    fireSoundCues(clip, lastSoundCursor, nextTime, soundEnabled, soundVolume)
                    lastSoundCursor = nextTime
                }
            }
            BedrockLoopMode.HOLD_ON_LAST_FRAME -> {
                val clamped = nextTime.coerceAtMost(length)
                currentTime = clamped
                fireSoundCues(clip, lastSoundCursor, clamped, soundEnabled, soundVolume)
                lastSoundCursor = clamped
            }
            BedrockLoopMode.ONCE -> {
                if (nextTime >= length) {
                    fireSoundCues(clip, lastSoundCursor, length, soundEnabled, soundVolume)
                    lastSoundCursor = length
                    currentTime = length
                    if (state == State.IDLE && knifeType.machineKind == Cs2KnifeMachineKind.CSS) {
                        // Exact css_melee_state_machine.lua alternating static_idle <-> static_idle_1
                        cssIdlePhase = if (cssIdlePhase == 0) 1 else 0
                        enterIdle(animSet, blendSec = 0.2f, soundEnabled = soundEnabled, soundVolume = soundVolume)
                    } else {
                        enterIdle(animSet, blendSec = 0.2f, soundEnabled = soundEnabled, soundVolume = soundVolume)
                    }
                } else {
                    currentTime = nextTime
                    fireSoundCues(clip, lastSoundCursor, nextTime, soundEnabled, soundVolume)
                    lastSoundCursor = nextTime
                }
            }
        }
    }

    private fun fireSoundCues(
        clip: BedrockAnimationClip,
        fromExclusive: Float,
        toInclusive: Float,
        soundEnabled: Boolean,
        soundVolume: Float,
    ) {
        if (!soundEnabled || clip.soundCues.isEmpty()) return
        for (cue in clip.soundCues) {
            if (cue.time > fromExclusive && cue.time <= toInclusive) {
                for (eff in cue.effects) {
                    Cs2KnifeSoundRegistry.play(eff, soundVolume)
                }
            }
        }
    }

    /**
     * Samples the bone's animated `(position, rotation, scale)` at the current time,
     * smoothly crossfading from `blendFromClip` during transitions.
     */
    fun sampleBone(boneIndex: Int, outPos: Vector3f, outRot: Vector3f, outScale: Vector3f) {
        val cur = currentClip
        if (cur == null) {
            outPos.set(0f, 0f, 0f)
            outRot.set(0f, 0f, 0f)
            outScale.set(1f, 1f, 1f)
            return
        }

        sampleSingleClip(cur, currentTime, boneIndex, outPos, outRot, outScale)

        val from = blendFromClip
        if (from != null && blendDuration > 0.001f) {
            val alpha = (blendElapsed / blendDuration).coerceIn(0f, 1f)
            // Smoothstep easing for ultra-clean CS2 transitions
            val t = alpha * alpha * (3f - 2f * alpha)
            sampleSingleClip(from, blendFromTime, boneIndex, tmpPosB, tmpRotB, tmpSclB)
            outPos.set(
                tmpPosB.x + (outPos.x - tmpPosB.x) * t,
                tmpPosB.y + (outPos.y - tmpPosB.y) * t,
                tmpPosB.z + (outPos.z - tmpPosB.z) * t,
            )
            outRot.set(
                lerpAngleDeg(tmpRotB.x, outRot.x, t),
                lerpAngleDeg(tmpRotB.y, outRot.y, t),
                lerpAngleDeg(tmpRotB.z, outRot.z, t),
            )
            outScale.set(
                tmpSclB.x + (outScale.x - tmpSclB.x) * t,
                tmpSclB.y + (outScale.y - tmpSclB.y) * t,
                tmpSclB.z + (outScale.z - tmpSclB.z) * t,
            )
        }
    }

    private fun sampleSingleClip(
        clip: BedrockAnimationClip,
        time: Float,
        boneIndex: Int,
        outPos: Vector3f,
        outRot: Vector3f,
        outScale: Vector3f,
    ) {
        outPos.set(0f, 0f, 0f)
        outRot.set(0f, 0f, 0f)
        outScale.set(1f, 1f, 1f)
        if (boneIndex !in clip.boneAnimations.indices) return
        val anim = clip.boneAnimations[boneIndex] ?: return
        anim.position?.sample(time, outPos)
        anim.rotation?.sample(time, outRot)
        anim.scale?.sample(time, outScale)
    }

    companion object {
        private fun lerpAngleDeg(a: Float, b: Float, t: Float): Float {
            var diff = (b - a) % 360f
            if (diff > 180f) diff -= 360f
            if (diff < -180f) diff += 360f
            return a + diff * t
        }
    }
}
