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
 *
 * Ported from Matr1ze/NeoRaven `M3WavyShape` (Apache-2.0 / GPLv3), derived from the
 * AndroidX Material 3 circular wavy progress indicator specification:
 * https://github.com/Matr1ze/NeoRaven
 *
 * Rewritten to rasterize directly into Minecraft's `NativeImage` via exact analytical
 * SDF / capsule union with zero `java.awt.Graphics2D` dependency so it works identically
 * on desktop OpenGL, Vulkan, and PojavLauncher Android (GL4ES / Zink).
 */

package net.ccbluex.liquidbounce.features.module.modules.render.m3progress

import com.mojang.blaze3d.platform.NativeImage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometry and premultiplied-alpha analytical rasterizer for the Material 3 circular wavy
 * progress indicator inside a `48 x 48` logical coordinate space.
 *
 * All constants, base 2-circle cubic Bézier path, inward-displaced wave construction,
 * wavelength edge tapering, cap-shrinking near zero sweep, round-cap full-circle closure,
 * and cubic-Bézier easings match NeoRaven's `M3WavyShape` 1:1.
 */
internal class M3WavyShape(thickness: Double = DEFAULT_THICKNESS) {

    val thickness: Double = thickness.coerceIn(MIN_THICKNESS, MAX_THICKNESS)
    private val radius: Double = LOGICAL_SIZE * 0.5 - this.thickness * 0.5
    private val halfWidth: Double = this.thickness * 0.5
    private val base: MeasuredPath = buildBaseCircle(radius)

    private var cachedAmp: Double = Double.NaN
    private var cachedWave: MeasuredPath? = null

    // Reusable polyline buffers for the wavy active arc (avoids per-frame allocation)
    private var waveX = DoubleArray(300)
    private var waveY = DoubleArray(300)

    /**
     * Rasterizes the circular wavy indicator into [pixels] (`side x side`) using premultiplied
     * ABGR bytes ready for [com.mojang.renderpearl.api.pipeline.BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA].
     */
    fun rasterize(
        pixels: NativeImage,
        side: Int,
        seconds: Double,
        progress: Double,
        indeterminate: Boolean,
        amplitudeFraction: Double,
        primaryArgb: Int,
        secondaryContainerArgb: Int,
    ) {
        val rotDeg: Double
        val span: Double
        val effectiveAmpFrac: Double

        if (indeterminate) {
            val ms = ((seconds * 1000.0) % 6000.0 + 6000.0) % 6000.0
            rotDeg = 1080.0 * ms / 6000.0 +
                90.0 * standardEase((ms - 0.0) / 500.0) +
                90.0 * standardEase((ms - 1500.0) / 500.0) +
                90.0 * standardEase((ms - 3000.0) / 500.0) +
                90.0 * standardEase((ms - 4500.0) / 500.0)
            span = 0.10 + 0.77 * (
                standardEase(ms / 3000.0) -
                    standardEase((ms - 3000.0) / 3000.0)
                )
            effectiveAmpFrac = 1.0
        } else {
            rotDeg = 0.0
            span = progress.coerceIn(0.0, 1.0)
            effectiveAmpFrac = amplitudeFraction.coerceIn(0.0, 1.0)
        }

        val joinGap = min(GAP, thickness * 0.35)
        val gap = if (indeterminate) joinGap else joinGap * (span / 0.01).coerceIn(0.0, 1.0)
        val activeAmp = AMPLITUDE * effectiveAmpFrac

        // Prepare track primitive (flat circular arc or cap dot)
        val track = prepareArc(
            rawStart = span,
            rawSpan = 1.0 - span,
            gap = gap,
            amplitude = 0.0,
            active = false,
        )
        // Prepare active primitive (wavy or flat circular arc or cap dot)
        val active = prepareArc(
            rawStart = 0.0,
            rawSpan = span,
            gap = 0.0,
            amplitude = activeAmp,
            active = true,
        )

        val trackBaseA = ((secondaryContainerArgb ushr 24) and 0xFF) / 255.0
        val trackR = ((secondaryContainerArgb ushr 16) and 0xFF) / 255.0
        val trackG = ((secondaryContainerArgb ushr 8) and 0xFF) / 255.0
        val trackB = (secondaryContainerArgb and 0xFF) / 255.0

        val activeBaseA = ((primaryArgb ushr 24) and 0xFF) / 255.0
        val activeR = ((primaryArgb ushr 16) and 0xFF) / 255.0
        val activeG = ((primaryArgb ushr 8) and 0xFF) / 255.0
        val activeB = (primaryArgb and 0xFF) / 255.0

        val hasTrack = track.kind != ArcKind.NONE && trackBaseA > 1e-4
        val hasActive = active.kind != ArcKind.NONE && activeBaseA > 1e-4

        if (!hasTrack && !hasActive) {
            for (y in 0 until side) {
                for (x in 0 until side) {
                    pixels.setPixelABGR(x, y, 0)
                }
            }
            return
        }

        // 2-texel transparent perimeter guarantees full outer AA feather fades to exact 0 before CLAMP_TO_EDGE
        val innerSide = max(1, side - 4).toDouble()
        val scale = LOGICAL_SIZE / innerSide
        val halfOffset = side * 0.5
        val aaHalf = 0.55 * scale
        val invTwoAa = 1.0 / (2.0 * aaHalf)

        // Annulus early-reject bounds in rotated logical space
        val minRingR = max(0.0, radius - (if (active.kind == ArcKind.WAVY) 2.0 * activeAmp else 0.0) - halfWidth - aaHalf - 0.5)
        val maxRingR = radius + halfWidth + aaHalf + 0.5
        val minRingR2 = minRingR * minRingR
        val maxRingR2 = maxRingR * maxRingR

        // Rotation matrix matching Java2D `g.rotate(toRadians(rotDeg - 90))`
        // Inverse transform from screen-aligned logical (lx, ly) into arc-local (rx, ry):
        // rx =  lx * cosR + ly * sinR
        // ry = -lx * sinR + ly * cosR
        val rotRad = Math.toRadians(rotDeg - 90.0)
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)

        // Precompute polyline for wavy active arc if needed
        val wavySteps = active.wavySteps
        val wavySearchWin = if (active.kind == ArcKind.WAVY && wavySteps > 0) {
            val innerR = max(radius - 2.0 * activeAmp, 4.0)
            val angMargin = (halfWidth + aaHalf + 0.75) / innerR
            ceil(angMargin * wavySteps / max(active.sweep, 1e-4)).toInt().coerceIn(5, wavySteps)
        } else {
            0
        }

        val trackEndX0 = if (track.kind == ArcKind.FLAT && track.sweep < TAU) radius * cos(track.start) else 0.0
        val trackEndY0 = if (track.kind == ArcKind.FLAT && track.sweep < TAU) radius * sin(track.start) else 0.0
        val trackEndX1 = if (track.kind == ArcKind.FLAT && track.sweep < TAU) radius * cos(track.start + track.sweep) else 0.0
        val trackEndY1 = if (track.kind == ArcKind.FLAT && track.sweep < TAU) radius * sin(track.start + track.sweep) else 0.0

        val activeEndX0 = if (active.kind == ArcKind.FLAT && active.sweep < TAU) radius * cos(active.start) else 0.0
        val activeEndY0 = if (active.kind == ArcKind.FLAT && active.sweep < TAU) radius * sin(active.start) else 0.0
        val activeEndX1 = if (active.kind == ArcKind.FLAT && active.sweep < TAU) radius * cos(active.start + active.sweep) else 0.0
        val activeEndY1 = if (active.kind == ArcKind.FLAT && active.sweep < TAU) radius * sin(active.start + active.sweep) else 0.0

        for (py in 0 until side) {
            val ly = (py + 0.5 - halfOffset) * scale
            val ly2 = ly * ly
            if (ly2 > maxRingR2) {
                for (px in 0 until side) {
                    pixels.setPixelABGR(px, py, 0)
                }
                continue
            }
            val lySin = ly * sinR
            val lyCos = ly * cosR

            for (px in 0 until side) {
                val lx = (px + 0.5 - halfOffset) * scale
                val r2 = lx * lx + ly2
                if (r2 < minRingR2 || r2 > maxRingR2) {
                    pixels.setPixelABGR(px, py, 0)
                    continue
                }

                val rx = lx * cosR + lySin
                val ry = -lx * sinR + lyCos
                val r = sqrt(r2)
                var theta = atan2(ry, rx)
                if (theta < 0.0) theta += TAU

                var tCov = 0.0
                if (hasTrack) {
                    val td = when (track.kind) {
                        ArcKind.FLAT -> flatArcSdf(
                            rx, ry, r, theta,
                            track.start, track.sweep,
                            trackEndX0, trackEndY0, trackEndX1, trackEndY1,
                        )
                        ArcKind.DOT -> hypot(rx - track.dotX, ry - track.dotY) - track.dotR
                        else -> 1e9
                    }
                    tCov = coverageFromSdf(td, aaHalf, invTwoAa)
                }

                var aCov = 0.0
                if (hasActive) {
                    val ad = when (active.kind) {
                        ArcKind.FLAT -> flatArcSdf(
                            rx, ry, r, theta,
                            active.start, active.sweep,
                            activeEndX0, activeEndY0, activeEndX1, activeEndY1,
                        )
                        ArcKind.DOT -> hypot(rx - active.dotX, ry - active.dotY) - active.dotR
                        ArcKind.WAVY -> wavyArcSdf(
                            rx, ry, theta,
                            active.start, active.sweep,
                            wavySteps, wavySearchWin,
                        ) - halfWidth
                        else -> 1e9
                    }
                    aCov = coverageFromSdf(ad, aaHalf, invTwoAa)
                }

                if (tCov <= 0.0 && aCov <= 0.0) {
                    pixels.setPixelABGR(px, py, 0)
                    continue
                }

                // Premultiplied SrcOver: active over track
                val ta = trackBaseA * tCov
                val aa = activeBaseA * aCov
                val invAa = 1.0 - aa
                val outA = aa + ta * invAa
                val pa = (outA * 255.0).roundToInt().coerceIn(0, 255)
                if (pa == 0) {
                    pixels.setPixelABGR(px, py, 0)
                    continue
                }
                val outR = activeR * aa + trackR * ta * invAa
                val outG = activeG * aa + trackG * ta * invAa
                val outB = activeB * aa + trackB * ta * invAa
                val pr = (outR * 255.0).roundToInt().coerceIn(0, pa)
                val pg = (outG * 255.0).roundToInt().coerceIn(0, pa)
                val pb = (outB * 255.0).roundToInt().coerceIn(0, pa)
                pixels.setPixelABGR(px, py, (pa shl 24) or (pb shl 16) or (pg shl 8) or pr)
            }
        }
    }

    private fun flatArcSdf(
        rx: Double,
        ry: Double,
        r: Double,
        theta: Double,
        start: Double,
        sweep: Double,
        ex0: Double,
        ey0: Double,
        ex1: Double,
        ey1: Double,
    ): Double {
        if (sweep >= TAU) {
            return abs(r - radius) - halfWidth
        }
        val rel = modTau(theta - start)
        if (rel <= sweep) {
            return abs(r - radius) - halfWidth
        }
        val dx0 = rx - ex0
        val dy0 = ry - ey0
        val dx1 = rx - ex1
        val dy1 = ry - ey1
        val d2 = min(dx0 * dx0 + dy0 * dy0, dx1 * dx1 + dy1 * dy1)
        return sqrt(d2) - halfWidth
    }

    private fun wavyArcSdf(
        rx: Double,
        ry: Double,
        theta: Double,
        start: Double,
        sweep: Double,
        steps: Int,
        window: Int,
    ): Double {
        val wx = waveX
        val wy = waveY
        var minD2 = Double.POSITIVE_INFINITY

        val rel = modTau(theta - start)
        if (rel <= sweep) {
            val center = (rel / sweep * steps).roundToInt()
            val lo = max(0, center - window)
            val hi = min(steps - 1, center + window)
            for (i in lo..hi) {
                val d2 = segDistSq(rx, ry, wx[i], wy[i], wx[i + 1], wy[i + 1])
                if (d2 < minD2) minD2 = d2
            }
            // Guard tiny wrap-around gap when sweep is close to TAU (opposite cap may be closer)
            val gapAng = TAU - sweep
            if (gapAng >= 0.0 && gapAng < 0.6) {
                if (center <= window) {
                    val tailLo = max(hi + 1, steps - 1 - window)
                    for (i in tailLo until steps) {
                        val d2 = segDistSq(rx, ry, wx[i], wy[i], wx[i + 1], wy[i + 1])
                        if (d2 < minD2) minD2 = d2
                    }
                }
                if (center >= steps - 1 - window) {
                    val headHi = min(lo - 1, window)
                    for (i in 0..headHi) {
                        val d2 = segDistSq(rx, ry, wx[i], wy[i], wx[i + 1], wy[i + 1])
                        if (d2 < minD2) minD2 = d2
                    }
                }
            }
        }
        // Check wrap overlap when sweep > TAU
        val relWrap = rel + TAU
        if (relWrap <= sweep) {
            val center = (relWrap / sweep * steps).roundToInt()
            val lo = max(0, center - window)
            val hi = min(steps - 1, center + window)
            for (i in lo..hi) {
                val d2 = segDistSq(rx, ry, wx[i], wy[i], wx[i + 1], wy[i + 1])
                if (d2 < minD2) minD2 = d2
            }
        }
        // Always guard start & end caps when outside (or near) the open arc boundaries
        if (rel > sweep) {
            val endHi = min(steps - 1, window)
            for (i in 0..endHi) {
                val d2 = segDistSq(rx, ry, wx[i], wy[i], wx[i + 1], wy[i + 1])
                if (d2 < minD2) minD2 = d2
            }
            val tailLo = max(endHi + 1, steps - 1 - window)
            for (i in tailLo until steps) {
                val d2 = segDistSq(rx, ry, wx[i], wy[i], wx[i + 1], wy[i + 1])
                if (d2 < minD2) minD2 = d2
            }
        }
        return sqrt(minD2)
    }

    private fun prepareArc(
        rawStart: Double,
        rawSpan: Double,
        gap: Double,
        amplitude: Double,
        active: Boolean,
    ): PreparedArc {
        if (rawSpan <= 0.0 || radius <= 0.0) return EMPTY_ARC

        val capAngle = halfWidth / radius
        var start = rawStart
        var span = rawSpan

        // Round-cap full-circle closure (matches NeoRaven M3WavyShape verbatim)
        if (span >= 0.99) {
            val extra = (span - 0.99) / 0.01 * capAngle / PI
            span += extra
            if (!active) {
                start -= extra * 0.5
            }
        }

        val beginAngle = start * TAU + gap / radius
        val sweepAngle = span * TAU - 2.0 * gap / radius
        if (sweepAngle <= 1e-6) return EMPTY_ARC

        val wavy = amplitude > 1e-4
        if (sweepAngle < 2.0 * capAngle) {
            val ratio = (sweepAngle / (2.0 * capAngle)).coerceIn(0.0, 1.0)
            val midAngle = beginAngle + sweepAngle * 0.5
            val dotR = halfWidth * ratio
            if (dotR <= 1e-5) return EMPTY_ARC
            return if (wavy) {
                val w = getWave(amplitude)
                val dist = mod1(midAngle / TAU) * (w.length * 0.5)
                val px = w.xAtDist(dist)
                val py = w.yAtDist(dist)
                PreparedArc(ArcKind.DOT, 0.0, 0.0, px, py, dotR, 0)
            } else {
                PreparedArc(ArcKind.DOT, 0.0, 0.0, radius * cos(midAngle), radius * sin(midAngle), dotR, 0)
            }
        }

        val trimmedStart = beginAngle + capAngle
        val trimmedSweep = sweepAngle - 2.0 * capAngle
        if (trimmedSweep <= 1e-6) {
            val midAngle = beginAngle + sweepAngle * 0.5
            return PreparedArc(ArcKind.DOT, 0.0, 0.0, radius * cos(midAngle), radius * sin(midAngle), halfWidth, 0)
        }

        if (!wavy) {
            return PreparedArc(ArcKind.FLAT, trimmedStart, trimmedSweep, 0.0, 0.0, 0.0, 0)
        }

        val w = getWave(amplitude)
        val steps = max(2, ceil(trimmedSweep / TAU * 256.0).toInt())
        if (waveX.size <= steps) {
            waveX = DoubleArray(steps + 16)
            waveY = DoubleArray(steps + 16)
        }
        val halfWl = WAVELENGTH * 0.5
        val stepArcLen = (trimmedSweep / steps) * radius
        for (i in 0..steps) {
            val angle = trimmedStart + trimmedSweep * i / steps
            val edgeDist = min(i, steps - i) * stepArcLen
            val taper = smoothstep((edgeDist / halfWl).coerceIn(0.0, 1.0))
            val wr = radius + (w.radiusAtAngle(angle) - radius) * taper
            waveX[i] = wr * cos(angle)
            waveY[i] = wr * sin(angle)
        }
        return PreparedArc(ArcKind.WAVY, trimmedStart, trimmedSweep, 0.0, 0.0, 0.0, steps)
    }

    private fun getWave(amplitude: Double): MeasuredPath {
        val existing = cachedWave
        if (existing != null && abs(amplitude - cachedAmp) <= 1e-6) {
            return existing
        }
        val built = buildWavePath(amplitude)
        cachedAmp = amplitude
        cachedWave = built
        return built
    }

    /**
     * Exact port of `M3WavyShape.wave(amp)`: places alternating outer/inward-shifted anchors
     * along the 2-circle base path and connects them with cubic Bézier handles of length
     * `(wavelength / 2) * SMOOTHNESS` along each anchor's unit tangent.
     */
    private fun buildWavePath(amplitude: Double): MeasuredPath {
        val cycleCount = 2 * max(3, floor(base.length / WAVELENGTH / 2.0).toInt())
        val wl = base.length / cycleCount
        val count = cycleCount * 2
        val handle = wl * 0.5 * SMOOTHNESS

        val ax = DoubleArray(count)
        val ay = DoubleArray(count)
        val tx = DoubleArray(count)
        val ty = DoubleArray(count)

        val eps = 0.005
        for (i in 0 until count) {
            val d = wl * 0.5 * i
            var px = base.xAtDist(d)
            var py = base.yAtDist(d)
            val d0 = max(0.0, d - eps)
            val d1 = min(base.length, d + eps)
            var dx = base.xAtDist(d1) - base.xAtDist(d0)
            var dy = base.yAtDist(d1) - base.yAtDist(d0)
            val len = hypot(dx, dy)
            if (len > 1e-9) {
                dx /= len
                dy /= len
            } else {
                dx = 0.0
                dy = 1.0
            }
            // Odd anchors shift INWARD so outer wave crests remain <= radius inside 48x48
            if ((i and 1) == 1) {
                px -= dy * 2.0 * amplitude
                py += dx * 2.0 * amplitude
            }
            ax[i] = px
            ay[i] = py
            tx[i] = dx
            ty[i] = dy
        }

        val builder = PathFlattener(FLATTEN_TOLERANCE)
        builder.moveTo(ax[0], ay[0])
        for (i in 0 until count) {
            val next = (i + 1) % count
            builder.cubicTo(
                ax[i] + tx[i] * handle,
                ay[i] + ty[i] * handle,
                ax[next] - tx[next] * handle,
                ay[next] - ty[next] * handle,
                ax[next],
                ay[next],
            )
        }
        return builder.build()
    }

    private enum class ArcKind { NONE, DOT, FLAT, WAVY }

    private class PreparedArc(
        val kind: ArcKind,
        val start: Double,
        val sweep: Double,
        val dotX: Double,
        val dotY: Double,
        val dotR: Double,
        val wavySteps: Int,
    )

    private class MeasuredPath(
        val x: DoubleArray,
        val y: DoubleArray,
        val dist: DoubleArray,
        val angle: DoubleArray,
    ) {
        val count: Int = x.size
        val length: Double = if (count > 0) dist[count - 1] else 0.0

        fun xAtDist(d: Double): Double {
            if (count <= 1) return if (count == 1) x[0] else 0.0
            val clamped = d.coerceIn(0.0, length)
            val idx = lowerBound(dist, clamped)
            val next = min(idx + 1, count - 1)
            val span = dist[next] - dist[idx]
            val t = if (span > 1e-12) (clamped - dist[idx]) / span else 0.0
            return x[idx] + (x[next] - x[idx]) * t
        }

        fun yAtDist(d: Double): Double {
            if (count <= 1) return if (count == 1) y[0] else 0.0
            val clamped = d.coerceIn(0.0, length)
            val idx = lowerBound(dist, clamped)
            val next = min(idx + 1, count - 1)
            val span = dist[next] - dist[idx]
            val t = if (span > 1e-12) (clamped - dist[idx]) / span else 0.0
            return y[idx] + (y[next] - y[idx]) * t
        }

        fun radiusAtAngle(rawAngle: Double): Double {
            if (count <= 1) return if (count == 1) hypot(x[0], y[0]) else 0.0
            val a0 = angle[0]
            val totalAngle = angle[count - 1] - a0
            val target = if (totalAngle > 1e-9) {
                a0 + modTau(rawAngle - a0)
            } else {
                a0
            }
            val idx = lowerBound(angle, target)
            val next = min(idx + 1, count - 1)
            val span = angle[next] - angle[idx]
            val t = if (span > 1e-12) (target - angle[idx]) / span else 0.0
            val px = x[idx] + (x[next] - x[idx]) * t
            val py = y[idx] + (y[next] - y[idx]) * t
            return hypot(px, py)
        }

        private fun lowerBound(arr: DoubleArray, value: Double): Int {
            var lo = 0
            var hi = count - 2
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (arr[mid] <= value) lo = mid + 1 else hi = mid - 1
            }
            return (lo - 1).coerceIn(0, count - 2)
        }
    }

    /** Adaptive De Casteljau cubic Bézier flattener (replaces `java.awt.geom.FlatteningPathIterator`). */
    private class PathFlattener(tolerance: Double) {
        private val tolSq: Double = tolerance * tolerance
        private var xs = DoubleArray(1024)
        private var ys = DoubleArray(1024)
        private var size = 0

        fun moveTo(x: Double, y: Double) {
            append(x, y)
        }

        fun cubicTo(
            x1: Double, y1: Double,
            x2: Double, y2: Double,
            x3: Double, y3: Double,
        ) {
            if (size == 0) {
                append(x3, y3)
                return
            }
            flattenCubic(xs[size - 1], ys[size - 1], x1, y1, x2, y2, x3, y3, 0)
        }

        private fun flattenCubic(
            x0: Double, y0: Double,
            x1: Double, y1: Double,
            x2: Double, y2: Double,
            x3: Double, y3: Double,
            depth: Int,
        ) {
            if (depth >= MAX_SUBDIV_DEPTH || flatnessSq(x0, y0, x1, y1, x2, y2, x3, y3) <= tolSq) {
                append(x3, y3)
                return
            }
            val x01 = (x0 + x1) * 0.5
            val y01 = (y0 + y1) * 0.5
            val x12 = (x1 + x2) * 0.5
            val y12 = (y1 + y2) * 0.5
            val x23 = (x2 + x3) * 0.5
            val y23 = (y2 + y3) * 0.5
            val x012 = (x01 + x12) * 0.5
            val y012 = (y01 + y12) * 0.5
            val x123 = (x12 + x23) * 0.5
            val y123 = (y12 + y23) * 0.5
            val xm = (x012 + x123) * 0.5
            val ym = (y012 + y123) * 0.5
            flattenCubic(x0, y0, x01, y01, x012, y012, xm, ym, depth + 1)
            flattenCubic(xm, ym, x123, y123, x23, y23, x3, y3, depth + 1)
        }

        private fun flatnessSq(
            x0: Double, y0: Double,
            x1: Double, y1: Double,
            x2: Double, y2: Double,
            x3: Double, y3: Double,
        ): Double {
            val ux = 3.0 * x1 - 2.0 * x0 - x3
            val uy = 3.0 * y1 - 2.0 * y0 - y3
            val vx = 3.0 * x2 - 2.0 * x3 - x0
            val vy = 3.0 * y2 - 2.0 * y3 - y0
            return max(ux * ux + uy * uy, vx * vx + vy * vy) / 16.0
        }

        private fun append(x: Double, y: Double) {
            if (size >= xs.size) {
                xs = xs.copyOf(xs.size * 2)
                ys = ys.copyOf(ys.size * 2)
            }
            xs[size] = x
            ys[size] = y
            size++
        }

        fun build(): MeasuredPath {
            val xOut = xs.copyOf(size)
            val yOut = ys.copyOf(size)
            val dOut = DoubleArray(size)
            val aOut = DoubleArray(size)
            if (size > 0) {
                var accum = 0.0
                var prevA = atan2(yOut[0], xOut[0])
                if (prevA < 0.0) prevA += TAU
                var unwrapped = prevA
                aOut[0] = unwrapped
                for (i in 1 until size) {
                    accum += hypot(xOut[i] - xOut[i - 1], yOut[i] - yOut[i - 1])
                    dOut[i] = accum
                    var a = atan2(yOut[i], xOut[i])
                    if (a < 0.0) a += TAU
                    var delta = a - prevA
                    if (delta < -PI) delta += TAU
                    else if (delta > PI) delta -= TAU
                    unwrapped += delta
                    prevA = a
                    aOut[i] = unwrapped
                }
            }
            return MeasuredPath(xOut, yOut, dOut, aOut)
        }

        companion object {
            private const val MAX_SUBDIV_DEPTH = 12
        }
    }

    companion object {
        const val LOGICAL_SIZE = 48.0
        const val DEFAULT_THICKNESS = 4.0
        const val MIN_THICKNESS = 1.0
        const val MAX_THICKNESS = 8.0

        private const val GAP = 1.0
        private const val AMPLITUDE = 1.6
        private const val WAVELENGTH = 15.0
        private const val KAPPA = 0.5522848
        private const val SMOOTHNESS = 0.48
        private const val FLATTEN_TOLERANCE = 0.002
        private const val TAU = PI * 2.0

        private val EMPTY_ARC = PreparedArc(ArcKind.NONE, 0.0, 0.0, 0.0, 0.0, 0.0, 0)

        /** 2 concatenated circles (`2 x 4` cubic Béziers), matching NeoRaven `M3WavyShape`. */
        private fun buildBaseCircle(r: Double): MeasuredPath {
            val k = r * KAPPA
            val b = PathFlattener(FLATTEN_TOLERANCE)
            b.moveTo(r, 0.0)
            repeat(2) {
                b.cubicTo(r, k, k, r, 0.0, r)
                b.cubicTo(-k, r, -r, k, -r, 0.0)
                b.cubicTo(-r, -k, -k, -r, 0.0, -r)
                b.cubicTo(k, -r, r, -k, r, 0.0)
            }
            return b.build()
        }

        /** Material 3 Standard easing: `cubic-bezier(0.2, 0.0, 0.0, 1.0)`. */
        fun standardEase(t: Double): Double = cubicBezierEase(t, 0.2, 0.0, 0.0, 1.0)

        /** Material 3 Accelerate easing: `cubic-bezier(0.3, 0.0, 0.8, 0.2)`. */
        fun accelerateEase(t: Double): Double = cubicBezierEase(t, 0.3, 0.0, 0.8, 0.2)

        private fun cubicBezierEase(t: Double, x1: Double, y1: Double, x2: Double, y2: Double): Double {
            if (t <= 0.0) return 0.0
            if (t >= 1.0) return 1.0
            var lo = 0.0
            var hi = 1.0
            repeat(30) {
                val mid = (lo + hi) * 0.5
                val inv = 1.0 - mid
                val x = 3.0 * inv * inv * mid * x1 + 3.0 * inv * mid * mid * x2 + mid * mid * mid
                if (x < t) lo = mid else hi = mid
            }
            val u = (lo + hi) * 0.5
            val inv = 1.0 - u
            return 3.0 * inv * inv * u * y1 + 3.0 * inv * u * u * y2 + u * u * u
        }

        private fun smoothstep(t: Double): Double = t * t * (3.0 - 2.0 * t)

        private fun coverageFromSdf(dist: Double, aaHalf: Double, invTwoAa: Double): Double {
            if (dist >= aaHalf) return 0.0
            if (dist <= -aaHalf) return 1.0
            val u = (aaHalf - dist) * invTwoAa
            return u * u * (3.0 - 2.0 * u)
        }

        private fun segDistSq(
            px: Double, py: Double,
            ax: Double, ay: Double,
            bx: Double, by: Double,
        ): Double {
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq > 1e-12) {
                (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val ex = px - (ax + t * dx)
            val ey = py - (ay + t * dy)
            return ex * ex + ey * ey
        }

        private fun modTau(a: Double): Double {
            val m = a % TAU
            return if (m < 0.0) m + TAU else m
        }

        private fun mod1(v: Double): Double {
            val m = v % 1.0
            return if (m < 0.0) m + 1.0 else m
        }
    }
}
