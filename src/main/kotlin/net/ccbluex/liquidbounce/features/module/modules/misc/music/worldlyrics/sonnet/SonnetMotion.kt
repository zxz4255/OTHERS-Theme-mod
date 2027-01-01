/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pure absolute-time easing, camera motion paths, temporal focus smoothing,
 * camera tracking, glow strength gating, and monochrome scene/shot transitions.
 */
object SonnetMotion {

    const val CAMERA_BREATH_MAX_OFFSET = 0.006
    const val CAMERA_BREATH_MAX_SCALE = 0.002
    const val CAMERA_BREATH_MAX_ROTATION = 0.0015

    private val CAMERA_SMOOTHING_OFFSETS = doubleArrayOf(-1.0, -0.5, 0.0, 0.5, 1.0)
    private val CAMERA_SMOOTHING_WEIGHTS = doubleArrayOf(1.0, 4.0, 6.0, 4.0, 1.0)

    val IDLE_TRANSITION_FRAME = SonnetSceneTransitionFrame(
        x = 0.0,
        y = 0.0,
        scale = 1.0,
        rotation = 0.0,
        alpha = 1.0,
        blur = 0.0,
        glitch = 0.0,
        glitchSeed = 0.0,
    )

    fun clamp01(value: Double): Double = when {
        value <= 0.0 -> 0.0
        value >= 1.0 -> 1.0
        else -> value
    }

    fun clamp(value: Double, minVal: Double, maxVal: Double): Double =
        min(maxVal, max(minVal, value))

    private fun cubicCoordinate(p1: Double, p2: Double, t: Double): Double {
        val inv = 1.0 - t
        return 3.0 * inv * inv * t * p1 + 3.0 * inv * t * t * p2 + t * t * t
    }

    /** CSS-style cubic-bezier timing solved via 12-step bisection. */
    fun resolveCubicBezier(x1: Double, y1: Double, x2: Double, y2: Double, value: Double): Double {
        val target = clamp01(value)
        if (target == 0.0 || target == 1.0) return target
        var low = 0.0
        var high = 1.0
        var param = target
        repeat(12) {
            val x = cubicCoordinate(x1, x2, param)
            if (x < target) low = param else high = param
            param = (low + high) * 0.5
        }
        return cubicCoordinate(y1, y2, param)
    }

    fun easeInOut(value: Double): Double = resolveCubicBezier(0.65, 0.0, 0.35, 1.0, value)

    fun easeEnter(value: Double): Double = resolveCubicBezier(0.22, 1.0, 0.36, 1.0, value)

    fun easeExpoOut(value: Double): Double {
        val v = clamp01(value)
        return if (v >= 1.0) 1.0 else 1.0 - 2.0.pow(-10.0 * v)
    }

    fun easeElasticOut(value: Double): Double {
        val v = clamp01(value)
        if (v == 0.0) return 0.0
        if (v == 1.0) return 1.0
        val p = 0.3
        return 2.0.pow(-10.0 * v) * sin((v - p / 4.0) * (2.0 * PI) / p) + 1.0
    }

    fun easeOutCubic(value: Double): Double {
        val v = clamp01(value)
        val inv = 1.0 - v
        return 1.0 - inv * inv * inv
    }

    fun easeInCubic(value: Double): Double {
        val v = clamp01(value)
        return v * v * v
    }

    fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
        if (edge1 == edge0) return if (x < edge0) 0.0 else 1.0
        val t = clamp01((x - edge0) / (edge1 - edge0))
        return t * t * (3.0 - 2.0 * t)
    }

    fun animationScale(theme: SonnetTheme): Double = when (theme.animationIntensity) {
        SonnetAnimationIntensity.CALM -> 0.65
        SonnetAnimationIntensity.CHAOTIC -> 1.35
        SonnetAnimationIntensity.NORMAL -> 1.0
    }

    fun shotProgress(shot: SonnetShot, time: Double): Double =
        clamp01((time - shot.startTime) / max(shot.endTime - shot.startTime, 0.001))

    fun segmentProgress(startTime: Double, endTime: Double, time: Double): Double =
        easeExpoOut(clamp01((time - startTime) / max(endTime - startTime, 0.08)))

    fun segmentDepth(role: SonnetSegmentRole, randA: Double, randB: Double): Double {
        if (role != SonnetSegmentRole.DECORATION) return 0.0
        return if (randA > 0.5) 0.5 + randB * 0.8 else -0.5 - randB * 0.8
    }

    fun segmentNormalOffset(
        role: SonnetSegmentRole,
        layoutDirection: SonnetLayoutDirection,
        rotation: Double,
        fontSize: Double,
        randomValue: Double,
    ): SonnetPoint2D {
        if (role != SonnetSegmentRole.SUPPORT) return SonnetPoint2D(0.0, 0.0)
        val distance = (clamp01(randomValue) * 2.0 - 1.0) * fontSize * 0.3
        val normalAngle = rotation + (if (layoutDirection == SonnetLayoutDirection.VERTICAL) 0.0 else PI / 2.0)
        return SonnetPoint2D(cos(normalAngle) * distance, sin(normalAngle) * distance)
    }

    /** Edge-preserving 5-tap binomial temporal smoothing independent of frame rate. */
    fun smoothedCameraFocus(
        time: Double,
        startTime: Double,
        endTime: Double,
        smoothingWindow: Double = 0.12,
        maxBlendDistance: Double = 96.0,
        sampleFocus: (Double) -> SonnetPoint2D,
    ): SonnetPoint2D {
        val safeStart = min(startTime, endTime)
        val safeEnd = max(startTime, endTime)
        val radius = max(0.0, smoothingWindow)
        if (radius == 0.0 || safeStart == safeEnd) {
            return sampleFocus(clamp(time, safeStart, safeEnd))
        }
        val xs = DoubleArray(5)
        val ys = DoubleArray(5)
        for (i in 0 until 5) {
            val st = clamp(time + CAMERA_SMOOTHING_OFFSETS[i] * radius, safeStart, safeEnd)
            val pt = sampleFocus(st)
            xs[i] = pt.x
            ys[i] = pt.y
        }
        val cx = xs[2]
        val cy = ys[2]
        val maxDistSq = max(0.0, maxBlendDistance).let { it * it }
        var sumX = 0.0
        var sumY = 0.0
        var totalW = 0.0
        for (i in 0 until 5) {
            val dx = xs[i] - cx
            val dy = ys[i] - cy
            if (dx * dx + dy * dy > maxDistSq) continue
            val w = CAMERA_SMOOTHING_WEIGHTS[i]
            sumX += xs[i] * w
            sumY += ys[i] * w
            totalW += w
        }
        return if (totalW > 0.0) SonnetPoint2D(sumX / totalW, sumY / totalW) else SonnetPoint2D(cx, cy)
    }

    /** Normalized Gaussian focus weights via log-sum-exp for stability across silent gaps. */
    fun focusWeights(
        ranges: List<SonnetFocusTimeRange>,
        time: Double,
        sigma: Double = 0.35,
        out: DoubleArray = DoubleArray(ranges.size),
    ): DoubleArray {
        if (ranges.isEmpty()) return out
        val safeSigma = max(0.001, sigma)
        val denom = 2.0 * safeSigma * safeSigma
        var maxLog = Double.NEGATIVE_INFINITY
        for (i in ranges.indices) {
            val r = ranges[i]
            val s = min(r.startTime, r.endTime)
            val e = max(r.startTime, r.endTime)
            val dist = when {
                time < s -> s - time
                time > e -> time - e
                else -> 0.0
            }
            val lw = -(dist * dist) / denom
            out[i] = lw
            if (lw > maxLog) maxLog = lw
        }
        var total = 0.0
        for (i in ranges.indices) {
            val w = exp(out[i] - maxLog)
            out[i] = w
            total += w
        }
        if (total > 0.0) {
            for (i in ranges.indices) out[i] /= total
        }
        return out
    }

    fun shotPathProgress(kind: SonnetShotKind, progress: Double): Double {
        val linear = clamp01(progress)
        if (kind == SonnetShotKind.TRACKING_RIBBON ||
            kind == SonnetShotKind.FRAGMENT_COLLAGE ||
            kind == SonnetShotKind.QUIET_TABLEAU ||
            kind == SonnetShotKind.POSTER_BLOCKS
        ) {
            return linear * 0.55 + easeInOut(linear) * 0.45
        }
        if (linear < 0.18) return easeExpoOut(linear / 0.18) * 0.22
        if (linear < 0.78) return 0.22 + ((linear - 0.18) / 0.6) * 0.56
        val settle = (linear - 0.78) / 0.22
        return 0.78 + (1.0 - (1.0 - settle) * (1.0 - settle)) * 0.22
    }

    fun shotMotionFrame(kind: SonnetShotKind, progress: Double): SonnetShotMotionFrame {
        val linear = clamp01(progress)
        val eased = shotPathProgress(kind, linear)
        return when (kind) {
            SonnetShotKind.EDITORIAL_COLUMN -> SonnetShotMotionFrame(
                x = -0.055 + eased * 0.095,
                y = 0.025 - eased * 0.04,
                scale = 0.98 + eased * 0.07,
                rotation = -0.006 + eased * 0.01,
            )
            SonnetShotKind.TYPE_IMPACT -> SonnetShotMotionFrame(
                x = -0.035 + eased * 0.07,
                y = 0.018 - eased * 0.028,
                scale = 1.0 + (1.0 - easeExpoOut(min(linear / 0.18, 1.0))) * 0.22 + eased * 0.08,
                rotation = -0.01 + eased * 0.016,
            )
            SonnetShotKind.FRAGMENT_COLLAGE -> SonnetShotMotionFrame(
                x = -0.045 + eased * 0.085,
                y = 0.028 - sin(eased * PI) * 0.055,
                scale = 0.97 + eased * 0.09,
                rotation = -0.014 + eased * 0.028,
            )
            SonnetShotKind.TRACKING_RIBBON -> SonnetShotMotionFrame(
                x = -0.16 + eased * 0.28,
                y = 0.05 - eased * 0.085,
                scale = 0.98 + eased * 0.07,
                rotation = 0.008 - eased * 0.014,
            )
            SonnetShotKind.MASK_REVEAL -> SonnetShotMotionFrame(
                x = 0.035 - eased * 0.065,
                y = 0.1 - eased * 0.135,
                scale = 0.96 + eased * 0.12,
                rotation = -0.006 + eased * 0.009,
            )
            SonnetShotKind.POSTER_BLOCKS -> SonnetShotMotionFrame(
                x = -0.012 + eased * 0.024,
                y = 0.008 - eased * 0.016,
                scale = 0.99 + eased * 0.025,
                rotation = -0.0015 + eased * 0.003,
            )
            SonnetShotKind.QUIET_TABLEAU -> SonnetShotMotionFrame(
                x = -0.022 + eased * 0.04,
                y = 0.014 - eased * 0.025,
                scale = 1.0 + eased * 0.028,
                rotation = -0.002 + eased * 0.003,
            )
        }
    }

    fun cameraBreath(time: Double, phase: Double = 0.0): SonnetShotMotionFrame {
        val tau = time * PI * 2.0
        return SonnetShotMotionFrame(
            x = (sin(tau * 0.13 + phase) * 0.65 + sin(tau * 0.31 + phase * 1.7) * 0.35) * CAMERA_BREATH_MAX_OFFSET,
            y = (cos(tau * 0.11 + phase * 2.3) * 0.65 + sin(tau * 0.29 + phase * 0.9) * 0.35) * CAMERA_BREATH_MAX_OFFSET,
            scale = sin(tau * 0.09 + phase * 1.3) * CAMERA_BREATH_MAX_SCALE,
            rotation = sin(tau * 0.07 + phase * 2.9) * CAMERA_BREATH_MAX_ROTATION,
        )
    }

    fun breathWeight(time: Double, revealDoneTime: Double, rampDuration: Double = 1.2): Double {
        if (rampDuration <= 0.0) return if (time >= revealDoneTime) 1.0 else 0.0
        return easeInOut(clamp01((time - revealDoneTime) / rampDuration))
    }

    fun timelineShake(time: Double, intensity: Double): SonnetShotMotionFrame {
        if (intensity <= 0.0) return SonnetShotMotionFrame(0.0, 0.0, 0.0, 0.0)
        val sx = sin(time * 123.456) * cos(time * 789.123)
        val sy = cos(time * 345.678) * sin(time * 901.234)
        val sr = sin(time * 567.890)
        return SonnetShotMotionFrame(sx * 0.02 * intensity, sy * 0.02 * intensity, 0.0, sr * 0.005 * intensity)
    }

    /**
     * Suppresses dark muddy halos; fades smoothly over HSV value [110..160].
     */
    fun resolveGlowColorStrength(rgb: Int): Double {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        val value = max(r, max(g, b)).toDouble()
        val p = clamp01((value - 110.0) / 50.0)
        return p * p * (3.0 - 2.0 * p)
    }

    /** Scales RGB brightness without shifting hue. */
    fun dimRgb(rgb: Int, multiplier: Double): Int {
        val r = (((rgb shr 16) and 0xFF) * multiplier).toInt().coerceIn(0, 255)
        val g = (((rgb shr 8) and 0xFF) * multiplier).toInt().coerceIn(0, 255)
        val b = ((rgb and 0xFF) * multiplier).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    /** Interpolates linear channel values between two 0xRRGGBB colors. */
    fun mixRgb(from: Int, to: Int, amount: Double): Int {
        val t = clamp01(amount)
        val r = (((from shr 16) and 0xFF) + (((to shr 16) and 0xFF) - ((from shr 16) and 0xFF)) * t).toInt().coerceIn(0, 255)
        val g = (((from shr 8) and 0xFF) + (((to shr 8) and 0xFF) - ((from shr 8) and 0xFF)) * t).toInt().coerceIn(0, 255)
        val b = ((from and 0xFF) + ((to and 0xFF) - (from and 0xFF)) * t).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    // ------------------------------------------------------------- transitions

    private val TRANSITION_KINDS = SonnetTransitionKind.entries

    private fun resolveBoundaryKind(seed: Long, boundaryIndex: Int): SonnetTransitionKind {
        val mixed = (seed.toUInt() xor ((boundaryIndex + 1).toUInt() * 0x9e3779b1u)).toLong()
        return TRANSITION_KINDS[(mixed % TRANSITION_KINDS.size.toLong()).toInt()]
    }

    fun resolveTransitionEffectFrame(
        kind: SonnetTransitionKind,
        isExit: Boolean,
        progress: Double,
        seed: Long,
    ): SonnetSceneTransitionFrame {
        val linear = clamp01(progress)
        val eased = easeInOut(linear)
        val amount = if (isExit) eased else 1.0 - eased

        return when (kind) {
            SonnetTransitionKind.FAST_BLUR -> SonnetSceneTransitionFrame(
                x = 0.0,
                y = 0.0,
                scale = 1.0,
                rotation = 0.0,
                alpha = if (isExit) 1.0 - amount else 1.0 - amount * 0.82,
                blur = amount * 14.0,
                glitch = 0.0,
                glitchSeed = 0.0,
            )
            SonnetTransitionKind.MONO_GLITCH -> {
                val step = floor(linear * 14.0)
                SonnetSceneTransitionFrame(
                    x = 0.0,
                    y = 0.0,
                    scale = 1.0,
                    rotation = 0.0,
                    alpha = if (isExit && linear > 0.86) 1.0 - (linear - 0.86) / 0.14 else 1.0,
                    blur = 0.0,
                    glitch = amount,
                    glitchSeed = seed.toDouble() * 0.0001 + step * 0.173,
                )
            }
            SonnetTransitionKind.CAMERA_PULL -> SonnetSceneTransitionFrame(
                x = 0.0,
                y = 0.0,
                scale = 1.0,
                rotation = 0.0,
                alpha = if (isExit) 1.0 - amount else 1.0 - amount * 0.72,
                blur = 0.0,
                glitch = 0.0,
                glitchSeed = 0.0,
            )
        }
    }

    fun resolveExitTransitionFrame(
        paragraph: SonnetParagraph,
        time: Double,
        enabled: Boolean,
        seed: Long,
    ): SonnetSceneTransitionFrame {
        val t = paragraph.transitionOut ?: return IDLE_TRANSITION_FRAME
        if (!enabled || time < t.startTime) return IDLE_TRANSITION_FRAME
        val progress = (time - t.startTime) / max(t.endTime - t.startTime, 0.001)
        return resolveTransitionEffectFrame(t.kind, isExit = true, progress = progress, seed = seed)
    }

    fun resolveEnterTransitionFrame(
        kind: SonnetTransitionKind?,
        timeSinceStart: Double,
        duration: Double,
        enabled: Boolean,
        seed: Long,
    ): SonnetSceneTransitionFrame {
        if (!enabled || kind == null || timeSinceStart < 0.0 || timeSinceStart > duration) {
            return IDLE_TRANSITION_FRAME
        }
        return resolveTransitionEffectFrame(kind, isExit = false, progress = timeSinceStart / max(duration, 0.001), seed = seed)
    }

    fun resolveShotTransitionFrame(
        shots: List<SonnetShot>,
        activeShotIndex: Int,
        time: Double,
        enabled: Boolean,
        seed: Long,
    ): SonnetSceneTransitionFrame {
        if (!enabled || shots.size < 2) return IDLE_TRANSITION_FRAME
        val current = shots.getOrNull(activeShotIndex) ?: return IDLE_TRANSITION_FRAME

        if (activeShotIndex > 0) {
            val previous = shots[activeShotIndex - 1]
            val duration = min(0.24, max(0.14, (current.startTime - previous.startTime) * 0.18))
            if (time <= current.startTime + duration) {
                return resolveEnterTransitionFrame(
                    resolveBoundaryKind(seed, activeShotIndex - 1),
                    time - current.startTime,
                    duration,
                    enabled = true,
                    seed = seed + activeShotIndex.toLong() * 97L,
                )
            }
        }

        val next = shots.getOrNull(activeShotIndex + 1) ?: return IDLE_TRANSITION_FRAME
        val duration = min(0.24, max(0.14, (next.startTime - current.startTime) * 0.18))
        val transitionStart = next.startTime - duration
        if (time < transitionStart) return IDLE_TRANSITION_FRAME
        return resolveTransitionEffectFrame(
            resolveBoundaryKind(seed, activeShotIndex),
            isExit = true,
            progress = (time - transitionStart) / duration,
            seed = seed + (activeShotIndex + 1).toLong() * 97L,
        )
    }

    /** End-credits poster timing: lyric defocus (0..1.25s), poster entrance (0.38..1.93s). */
    fun resolveCreditsFrame(time: Double, finalLyricEndTime: Double): SonnetCreditsFrame {
        val elapsed = time - finalLyricEndTime
        if (elapsed <= 0.0) {
            return SonnetCreditsFrame(
                active = false,
                lyricAlpha = 1.0,
                lyricBlur = 0.0,
                posterAlpha = 0.0,
                posterOffsetY = 0.04,
                posterScale = 0.965,
            )
        }
        val lyricExit = easeInOut(clamp01(elapsed / 1.25))
        val posterEnter = easeInOut(clamp01((elapsed - 0.38) / 1.55))
        return SonnetCreditsFrame(
            active = true,
            lyricAlpha = 1.0 - lyricExit,
            lyricBlur = lyricExit * 18.0,
            posterAlpha = posterEnter,
            posterOffsetY = (1.0 - posterEnter) * 0.04,
            posterScale = 0.965 + posterEnter * 0.035,
        )
    }

    /** Interpolates camera focus across a single segment's tracking glyphs. */
    fun segmentCameraFocus(
        baseXs: DoubleArray,
        baseYs: DoubleArray,
        startTimes: DoubleArray,
        time: Double,
        trackingFactor: Double = 0.5,
    ): SonnetPoint2D {
        val n = baseXs.size
        if (n == 0) return SonnetPoint2D(0.0, 0.0)
        val segCx = (baseXs[0] + baseXs[n - 1]) * 0.5
        val segCy = (baseYs[0] + baseYs[n - 1]) * 0.5
        fun apply(ex: Double, ey: Double) = SonnetPoint2D(
            segCx + (ex - segCx) * trackingFactor,
            segCy + (ey - segCy) * trackingFactor,
        )
        if (time <= startTimes[0]) return apply(baseXs[0], baseYs[0])
        if (time >= startTimes[n - 1]) return apply(baseXs[n - 1], baseYs[n - 1])
        for (i in 0 until n - 1) {
            val t0 = startTimes[i]
            val t1 = startTimes[i + 1]
            if (time < t0 || time > t1) continue
            val p = (time - t0) / max(0.001, t1 - t0)
            return apply(
                baseXs[i] + (baseXs[i + 1] - baseXs[i]) * p,
                baseYs[i] + (baseYs[i + 1] - baseYs[i]) * p,
            )
        }
        return apply(baseXs[0], baseYs[0])
    }
}
