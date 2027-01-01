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
@file:Suppress("MagicNumber", "LongParameterList")

package net.ccbluex.liquidbounce.features.module.modules.render.deltaknife

import org.joml.Quaternionf
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.max
import kotlin.math.min

/**
 * Loaded runtime bundle for Delta Force `w01` ("重塑").
 */
class LoadedDeltaWeapon(
    val firstPersonModel: DeltaRbmModel,
    val worldModel: DeltaRbmModel,
    val fpBoneTracks: DeltaAnimationSet.BoneTrackSet,
    val tpBoneTracks: DeltaAnimationSet.BoneTrackSet,
    val handTracks: DeltaAnimationSet.HandTrackSet,
    val cameraTracks: DeltaAnimationSet.CameraTrackSet,
    val playback: DeltaAnimationSet.PlaybackMetadata,
) {
    val fpTrsScratch = FloatArray(firstPersonModel.bones.size * 10)
    val tpTrsScratch = FloatArray(worldModel.bones.size * 10)
}

/**
 * Action, combo, locomotion, sound-cue, and shader-curve state machine for `ModuleDeltaKnife`.
 */
class DeltaKnifeStateMachine {

    companion object {
        private const val BLEND_SECONDS = 0.14
        private val LOOPING_CLIPS = setOf("idle", "walk", "run", "sprint", "swim_idle", "swim_move")
    }

    var currentClip: String = "idle"
        private set
    private var clipStartSec: Double = nowSec()

    private var prevClip: String? = null
    private var prevClipElapsedSec: Double = 0.0
    private var blendStartSec: Double = 0.0

    private var comboStep: Int = 0
    private var lastAttackSec: Double = Double.NEGATIVE_INFINITY
    private var lastSoundClip: String = ""
    private var lastSoundCursorSec: Double = -1.0

    private val currHandPose = DeltaAnimationSet.HandPose()
    private val prevHandPose = DeltaAnimationSet.HandPose()
    private val blendedHandPose = DeltaAnimationSet.HandPose()

    val cameraDeltaRotation = Quaternionf()

    // Evaluated shader curves from `playback.json` (`weaponSequence`)
    var energyPatternStrength: Float = 0.20f
        private set
    var screenEmissiveStrength: Float = 2.0f
        private set
    var scanProgress: Float = 0.0f
        private set

    fun isActionClipActive(): Boolean = currentClip !in LOOPING_CLIPS

    fun reset() {
        currentClip = "idle"
        prevClip = null
        comboStep = 0
        lastAttackSec = Double.NEGATIVE_INFINITY
        lastSoundClip = ""
        lastSoundCursorSec = -1.0
        cameraDeltaRotation.identity()
        energyPatternStrength = 0.20f
        screenEmissiveStrength = 2.0f
        scanProgress = 0.0f
        DeltaKnifeSoundRegistry.stopAll()
    }

    fun triggerEquip(
        weapon: LoadedDeltaWeapon,
        specialChance: Float,
        alwaysSpecial: Boolean,
        playSounds: Boolean,
        volume: Float,
    ) {
        val now = nowSec()
        comboStep = 0
        DeltaKnifeSoundRegistry.stopSequenceSounds()

        val useSpecial = alwaysSpecial || ThreadLocalRandom.current().nextFloat() < specialChance.coerceIn(0f, 1f)
        var target = if (useSpecial && weapon.handTracks.getClip("equip_special") != null) {
            "equip_special"
        } else {
            "equip"
        }
        if (weapon.handTracks.getClip(target) == null) {
            target = "idle"
        }

        prevClip = null
        currentClip = target
        clipStartSec = now
        blendStartSec = now
        lastSoundClip = ""
        lastSoundCursorSec = -0.001
        tickSounds(weapon, playSounds, volume, 1.0f)
    }

    fun triggerAttack(
        weapon: LoadedDeltaWeapon,
        maxCps: Int,
        playSounds: Boolean,
        volume: Float,
    ) {
        val now = nowSec()
        val minInterval = 1.0 / max(1, maxCps).toDouble()
        if (now - lastAttackSec < minInterval) return

        if (now - lastAttackSec > 1.35) {
            comboStep = 0
        }
        comboStep = (comboStep % 3) + 1
        var candidate = "attack$comboStep"
        if (weapon.handTracks.getClip(candidate) == null) {
            candidate = "attack1"
            comboStep = 1
        }
        lastAttackSec = now
        transitionTo(candidate, now)
        tickSounds(weapon, playSounds, volume, 1.0f)
    }

    fun triggerInspect(
        weapon: LoadedDeltaWeapon,
        playSounds: Boolean,
        volume: Float,
    ) {
        // Respect `playback.json`: blocked during equip / attack, allowed during idle / locomotion / inspect
        if (currentClip.startsWith("attack") || currentClip.startsWith("equip")) return
        if (weapon.handTracks.getClip("inspect") == null) return
        val now = nowSec()
        transitionTo("inspect", now)
        tickSounds(weapon, playSounds, volume, 1.0f)
    }

    private fun transitionTo(nextClip: String, now: Double) {
        DeltaKnifeSoundRegistry.stopSequenceSounds()
        prevClip = currentClip
        prevClipElapsedSec = now - clipStartSec
        currentClip = nextClip
        clipStartSec = now
        blendStartSec = now
        lastSoundClip = ""
        lastSoundCursorSec = -0.001
    }

    fun evaluate(
        weapon: LoadedDeltaWeapon,
        speed: Float,
        playSounds: Boolean,
        volume: Float,
        locomotionAnim: Boolean,
        horizontalSpeed: Float,
        sprinting: Boolean,
        inWater: Boolean,
        cameraMotionStrength: Float,
    ): DeltaAnimationSet.HandPose {
        val now = nowSec()
        val spd = speed.coerceIn(0.25f, 3.0f)
        var elapsed = max(0.0, (now - clipStartSec) * spd)

        val desiredLoop = resolveLocomotionClip(weapon, locomotionAnim, horizontalSpeed, sprinting, inWater)
        var activeClipObj = weapon.handTracks.getClip(currentClip)
        var isLoop = currentClip in LOOPING_CLIPS

        if (activeClipObj == null) {
            currentClip = desiredLoop
            activeClipObj = weapon.handTracks.getClip(desiredLoop) ?: weapon.handTracks.getClip("idle")
            isLoop = true
            elapsed = 0.0
        } else if (!isLoop && elapsed >= activeClipObj.duration) {
            transitionTo(desiredLoop, now)
            activeClipObj = weapon.handTracks.getClip(desiredLoop) ?: weapon.handTracks.getClip("idle")
            isLoop = true
            elapsed = 0.0
        } else if (isLoop && currentClip != desiredLoop) {
            transitionTo(desiredLoop, now)
            activeClipObj = weapon.handTracks.getClip(desiredLoop) ?: weapon.handTracks.getClip("idle")
            isLoop = true
            elapsed = 0.0
        }

        // Fire frame-accurate sound markers
        tickSounds(weapon, playSounds, volume, spd)

        // Sample current hand + weapon matrix pose
        weapon.handTracks.sample(activeClipObj, elapsed, isLoop, currHandPose)

        val blendAlpha = if (prevClip != null) {
            min(1.0, (now - blendStartSec) / BLEND_SECONDS).toFloat()
        } else {
            1.0f
        }

        val outPose = if (blendAlpha < 0.999f && prevClip != null) {
            val prevObj = weapon.handTracks.getClip(prevClip!!)
            if (prevObj != null) {
                val prevLoop = prevClip in LOOPING_CLIPS
                val prevTime = (prevClipElapsedSec + (now - blendStartSec)) * spd
                weapon.handTracks.sample(prevObj, prevTime, prevLoop, prevHandPose)
                weapon.handTracks.blend(prevHandPose, currHandPose, blendAlpha, blendedHandPose)
                blendedHandPose
            } else {
                prevClip = null
                currHandPose
            }
        } else {
            prevClip = null
            currHandPose
        }

        // Sample first-person skeletal bones (`animations.bin` + `third_person_animations.bin` fallback for `equip_special`)
        val fpBoneClip = weapon.fpBoneTracks.getClip(currentClip)
            ?: weapon.tpBoneTracks.getClip(currentClip)
            ?: weapon.fpBoneTracks.getClip("idle")
        if (fpBoneClip != null && weapon.firstPersonModel.bones.size == weapon.fpBoneTracks.boneCount) {
            val loopBones = fpBoneClip.name == "idle"
            weapon.fpBoneTracks.sample(fpBoneClip, elapsed, loopBones, weapon.fpTrsScratch)
            weapon.firstPersonModel.evaluateSkinMatrices(weapon.fpTrsScratch)
        } else {
            weapon.firstPersonModel.evaluateSkinMatrices(null)
        }

        // Sample `playback.json` `weaponSequence` curves (`EnergyIntensity_Pattern`, `ScreenEmissiveStr`, `ScanManualProgress`)
        val tFloat = elapsed.toFloat()
        val pbClip = weapon.playback.clips[currentClip] ?: weapon.playback.clips["idle"]
        val rawEnergyPattern = pbClip?.sampleCurve("EnergyIntensity_Pattern", tFloat, 3.0f) ?: 3.0f
        // Map [0 .. 50] cleanly into shader intensity [0.0 .. 1.45] (resting 3.0 -> ~0.22, inspect peak 50.0 -> 1.45)
        energyPatternStrength = if (rawEnergyPattern <= 0.01f) {
            0.0f
        } else {
            (0.14f + (rawEnergyPattern / 50.0f) * 1.31f).coerceIn(0.0f, 1.65f)
        }
        screenEmissiveStrength = pbClip?.sampleCurve("ScreenEmissiveStr", tFloat, 2.0f) ?: 2.0f
        scanProgress = pbClip?.sampleCurve("ScanManualProgress", tFloat, 0.0f) ?: 0.0f

        // Sample relative camera rotation delta (`RBC1` `camera.bin`)
        weapon.cameraTracks.sampleRelativeRotation(currentClip, elapsed, isLoop, cameraMotionStrength, cameraDeltaRotation)

        return outPose
    }

    fun currentElapsedSeconds(speed: Float): Double =
        max(0.0, (nowSec() - clipStartSec) * speed.coerceIn(0.25f, 3.0f))

    private fun resolveLocomotionClip(
        weapon: LoadedDeltaWeapon,
        locomotionAnim: Boolean,
        horizontalSpeed: Float,
        sprinting: Boolean,
        inWater: Boolean,
    ): String {
        if (!locomotionAnim) return "idle"
        val candidate = when {
            inWater && horizontalSpeed > 0.03f -> "swim_move"
            inWater -> "swim_idle"
            sprinting && horizontalSpeed > 0.10f -> "sprint"
            horizontalSpeed > 0.14f -> "run"
            horizontalSpeed > 0.025f -> "walk"
            else -> "idle"
        }
        return if (weapon.handTracks.getClip(candidate) != null) candidate else "idle"
    }

    private fun tickSounds(
        weapon: LoadedDeltaWeapon,
        playSounds: Boolean,
        volume: Float,
        speed: Float,
    ) {
        if (!playSounds || volume <= 0.001f) return
        val clip = currentClip
        val elapsed = max(0.0, (nowSec() - clipStartSec) * speed)
        if (clip != lastSoundClip) {
            lastSoundClip = clip
            lastSoundCursorSec = -0.001
        }
        val markers = weapon.playback.clips[clip]?.soundMarkers
        if (!markers.isNullOrEmpty()) {
            for (m in markers) {
                if (m.startSec > lastSoundCursorSec && m.startSec <= elapsed) {
                    DeltaKnifeSoundRegistry.playEvent(m.eventId, volume, m.stopOnExit)
                }
            }
        }
        lastSoundCursorSec = elapsed
    }

    private fun nowSec(): Double = System.nanoTime() * 1.0e-9
}
