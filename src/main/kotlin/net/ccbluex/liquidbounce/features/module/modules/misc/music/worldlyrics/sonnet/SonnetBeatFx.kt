/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import net.ccbluex.liquidbounce.features.module.modules.misc.music.MusicManager
import net.ccbluex.liquidbounce.features.module.modules.misc.music.MusicSpectrumAnalyzer
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Real-time live-FFT adaptation of `sonnetBeatFx.ts` ("推镜裂光" / Smart Beat FX).
 *
 * Drives all 5 exact upstream envelopes from [MusicSpectrumAnalyzer]'s 48-band FFT:
 * - Camera zoom punch + alternating subtle tilt (`beatImpact`, tone-shaped `0.85..1.15` / `0.7..1.3`, barPos 3 halved tilt)
 * - Horizontal mono tear glitch (`downbeatImpact`, rate 24Hz)
 * - Halo glow flare (`downbeatImpact`, +`0.7` max)
 * - MG line flash alpha (`0.78 -> 1.0` driven by smoothed treble)
 * - Lyric segment onset icon pop (stateless 300ms exponential decay over `cues`)
 */
object SonnetBeatFx {

    const val ZOOM_PERCENT = 6.0
    const val ROTATION_DEG = 0.6
    const val DOWNBEAT_ZOOM_PERCENT = 5.0
    const val TEAR_MAX = 0.6
    const val TEAR_RATE_HZ = 24.0
    const val FLARE_MAX = 0.7
    const val ICON_POP = 0.4
    const val ICON_DECAY_MS = 300.0
    const val LINE_BASE_ALPHA = 0.78

    data class Frame(
        val active: Boolean,
        val zoom: Double,
        val rotation: Double,
        val tear: Double,
        val tearSeed: Double,
        val flare: Double,
        val lineLift: Double,
        val bass: Double,
        val vocal: Double,
        val power: Double,
        val treble: Double,
    )

    private val IDLE = Frame(false, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

    private var lastUpdateNs = 0L
    private var prevLow = 0.0
    private var prevMid = 0.0
    private var avgFlux = 0.04
    private var avgDownbeatFlux = 0.06
    private var beatEnv = 0.0
    private var downbeatEnv = 0.0
    private var smoothedTreble = 0.0
    private var smoothedAudioIcon = 0.0
    private var lastBeatSec = -10.0
    private var lastDownbeatSec = -10.0
    private var rotationSign = 1.0
    private var barPos = 0
    private var accentZoom = 1.0
    private var accentTilt = 1.0

    fun reset() {
        lastUpdateNs = 0L
        prevLow = 0.0
        prevMid = 0.0
        avgFlux = 0.04
        avgDownbeatFlux = 0.06
        beatEnv = 0.0
        downbeatEnv = 0.0
        smoothedTreble = 0.0
        smoothedAudioIcon = 0.0
        lastBeatSec = -10.0
        lastDownbeatSec = -10.0
        rotationSign = 1.0
        barPos = 0
        accentZoom = 1.0
        accentTilt = 1.0
    }

    fun sample(enabled: Boolean, strength: Double): Frame {
        val nowNs = System.nanoTime()
        val dt = if (lastUpdateNs == 0L) {
            0.016
        } else {
            ((nowNs - lastUpdateNs) / 1_000_000_000.0).coerceIn(0.001, 0.1)
        }
        lastUpdateNs = nowNs
        val wallSec = nowNs / 1_000_000_000.0

        val playing = MusicManager.isPlaying()
        val spec = if (playing) MusicSpectrumAnalyzer.requestFrame() else null

        var bass = 0.0
        var vocal = 0.0
        var treble = 0.0
        var power = 0.0
        if (spec != null && playing) {
            // 48-band logarithmic spectrum slices: low (0..7), vocal/mid (8..25), treble (26..47)
            for (i in 0..7) bass += spec.band(i).toDouble()
            bass /= 8.0
            for (i in 8..25) vocal += spec.band(i).toDouble()
            vocal /= 18.0
            for (i in 26..47) treble += spec.band(i).toDouble()
            treble /= 22.0
            power = bass * 0.45 + vocal * 0.35 + treble * 0.20
            bass = bass.coerceIn(0.0, 1.0)
            vocal = vocal.coerceIn(0.0, 1.0)
            treble = treble.coerceIn(0.0, 1.0)
            power = power.coerceIn(0.0, 1.0)
        }

        // Smooth non-beat icon audio breathing envelope (exact sonnetShotMg.ts constants)
        val audioEnergy = bass * 0.34 + vocal * 0.52 + power * 0.14
        val gated = max(0.0, (audioEnergy - 0.08) / 0.92)
        val targetIcon = min(1.0, Math.pow(gated, 0.68) * 1.35)
        val smoothK = if (targetIcon > smoothedAudioIcon) 0.34 else 0.16
        smoothedAudioIcon += (targetIcon - smoothedAudioIcon) * min(1.0, smoothK * (dt * 60.0))

        if (!enabled || strength <= 0.01) {
            beatEnv = 0.0
            downbeatEnv = 0.0
            smoothedTreble = 0.0
            return IDLE.copy(bass = bass, vocal = vocal, power = power, treble = treble)
        }

        // Exponential decay matched to ~159 BPM snappy punch
        beatEnv *= exp(-dt * 11.5)
        downbeatEnv *= exp(-dt * 6.8)

        val lowFlux = max(0.0, bass - prevLow)
        val midFlux = max(0.0, vocal - prevMid)
        prevLow = bass
        prevMid = vocal

        val totalFlux = lowFlux * 0.72 + midFlux * 0.28
        avgFlux += (totalFlux - avgFlux) * min(1.0, dt * 3.8)
        avgDownbeatFlux += (lowFlux - avgDownbeatFlux) * min(1.0, dt * 2.2)

        val hearing = playing && power > 0.035
        if (hearing) {
            val beatThreshold = max(0.045, avgFlux * 1.68)
            if (totalFlux > beatThreshold && (wallSec - lastBeatSec) >= 0.24) {
                val intensity = ((totalFlux / max(0.04, beatThreshold) - 0.85) * 0.85).coerceIn(0.35, 1.0)
                beatEnv = max(beatEnv, intensity)
                lastBeatSec = wallSec
                rotationSign = -rotationSign
                barPos = (barPos + 1) and 3

                val lowShare = bass / max(0.001, bass + treble)
                val highShare = 1.0 - lowShare
                accentZoom = 0.85 + 0.3 * lowShare
                accentTilt = (0.7 + 0.6 * highShare) * (if (barPos == 3) 0.5 else 1.0)

                val downThreshold = max(0.09, avgDownbeatFlux * 2.15)
                if ((lowFlux > downThreshold || barPos == 0 && bass > 0.42) && (wallSec - lastDownbeatSec) >= 0.92) {
                    val dInt = ((lowFlux / max(0.05, downThreshold)) * 0.78).coerceIn(0.45, 1.0)
                    downbeatEnv = max(downbeatEnv, dInt)
                    lastDownbeatSec = wallSec
                    barPos = 0
                }
            }
        }

        val trebleTarget = if (hearing) min(1.0, max(0.0, (treble - 0.04) / 0.35)) else 0.0
        val tSmooth = if (trebleTarget > smoothedTreble) 0.25 else 0.08
        smoothedTreble += (trebleTarget - smoothedTreble) * min(1.0, tSmooth * (dt * 60.0))

        val s = strength.coerceIn(0.0, 2.0)
        val k = beatEnv * s
        val d = downbeatEnv * s
        val zoom = 1.0 + (ZOOM_PERCENT / 100.0) * k * accentZoom + (DOWNBEAT_ZOOM_PERCENT / 100.0) * d
        val rotation = (ROTATION_DEG * PI / 180.0) * k * rotationSign * accentTilt
        val tear = if (d > 0.02) min(1.0, TEAR_MAX * d) else 0.0
        val tearSeed = (floor(wallSec * TEAR_RATE_HZ) % 997.0)
        val flare = min(1.0, FLARE_MAX * d)

        return Frame(
            active = hearing || beatEnv > 0.01 || downbeatEnv > 0.01 || smoothedTreble > 0.01,
            zoom = zoom,
            rotation = rotation,
            tear = tear,
            tearSeed = tearSeed,
            flare = flare,
            lineLift = smoothedTreble,
            bass = bass,
            vocal = vocal,
            power = power,
            treble = treble,
        )
    }

    fun currentSmoothedIconAudio(): Double = smoothedAudioIcon

    fun resolveLineFlashAlpha(lineLift: Double): Double =
        LINE_BASE_ALPHA + (1.0 - LINE_BASE_ALPHA) * lineLift.coerceIn(0.0, 1.0)

    /** Stateless lyric-segment onset pop envelope (`0..1`, 300ms exponential decay). */
    fun resolveIconOnsetPop(time: Double, cues: List<SonnetAnimationCue>): Double {
        var lastAt = Double.NEGATIVE_INFINITY
        for (i in cues.indices) {
            val at = cues[i].at
            if (at <= time && at > lastAt) lastAt = at
        }
        val elapsedMs = (time - lastAt) * 1000.0
        return if (elapsedMs >= 0.0 && elapsedMs.isFinite()) {
            exp(-elapsedMs / ICON_DECAY_MS * 2.3)
        } else {
            0.0
        }
    }

    fun resolveIconPopScale(k: Double): Double = 1.0 + ICON_POP * k * (1.15 - 0.15 * k)
}
