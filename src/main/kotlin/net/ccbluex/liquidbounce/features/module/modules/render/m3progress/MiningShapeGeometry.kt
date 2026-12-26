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
 * Ported from Matr1ze/NeoRaven `MiningShapeGeometry` (Apache-2.0 / GPLv3):
 * https://github.com/Matr1ze/NeoRaven
 */

package net.ccbluex.liquidbounce.features.module.modules.render.m3progress

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The 7 Material 3 expressive gallery shapes used by [M3MiningProgress], parameterized by
 * polar angle (`SAMPLES = 256`), cyclically smoothed with `[1, 2, 3, 2, 1] / 9`, normalized
 * so the maximum radius is `1.0`, and indexed by cumulative arc length for uniform stroke
 * reveal.
 */
internal object MiningShapeGeometry {

    const val SAMPLES = 256
    const val SHAPE_COUNT = 7
    private const val TAU = PI * 2.0

    private val SMOOTH_PASSES = intArrayOf(3, 2, 5, 2, 3, 2, 1)

    class ShapeTable(
        val radii: DoubleArray,
        val unitX: DoubleArray,
        val unitY: DoubleArray,
        val cumulative: DoubleArray,
        val totalLength: Double,
        val minRadius: Double,
    )

    val tables: Array<ShapeTable> = Array(SHAPE_COUNT) { idx -> buildTable(idx) }

    fun get(styleIndex: Int): ShapeTable {
        val safe = ((styleIndex % SHAPE_COUNT) + SHAPE_COUNT) % SHAPE_COUNT
        return tables[safe]
    }

    private fun buildTable(shapeIndex: Int): ShapeTable {
        var r = DoubleArray(SAMPLES) { i ->
            val t = i.toDouble() / SAMPLES * TAU
            rawRadius(shapeIndex, t)
        }

        // Cyclic [1, 2, 3, 2, 1] / 9 smoothing (exact upstream pass counts)
        val tmp = DoubleArray(SAMPLES)
        repeat(SMOOTH_PASSES[shapeIndex]) {
            for (i in 0 until SAMPLES) {
                val rm2 = r[(i - 2 + SAMPLES) and (SAMPLES - 1)]
                val rm1 = r[(i - 1 + SAMPLES) and (SAMPLES - 1)]
                val r0 = r[i]
                val rp1 = r[(i + 1) and (SAMPLES - 1)]
                val rp2 = r[(i + 2) and (SAMPLES - 1)]
                tmp[i] = (rm2 + 2.0 * rm1 + 3.0 * r0 + 2.0 * rp1 + rp2) / 9.0
            }
            System.arraycopy(tmp, 0, r, 0, SAMPLES)
        }

        var maxR = 1e-9
        for (i in 0 until SAMPLES) {
            if (r[i] > maxR) maxR = r[i]
        }
        var minR = Double.POSITIVE_INFINITY
        val invMax = 1.0 / maxR
        for (i in 0 until SAMPLES) {
            r[i] *= invMax
            if (r[i] < minR) minR = r[i]
        }

        // Coordinates oriented with angle = -PI/2 (12 o'clock seam at index 0)
        val ux = DoubleArray(SAMPLES + 1)
        val uy = DoubleArray(SAMPLES + 1)
        for (i in 0 until SAMPLES) {
            val theta = i.toDouble() / SAMPLES * TAU - PI * 0.5
            ux[i] = r[i] * cos(theta)
            uy[i] = r[i] * sin(theta)
        }
        ux[SAMPLES] = ux[0]
        uy[SAMPLES] = uy[0]

        val cumulative = DoubleArray(SAMPLES + 1)
        var acc = 0.0
        for (i in 1..SAMPLES) {
            acc += hypot(ux[i] - ux[i - 1], uy[i] - uy[i - 1])
            cumulative[i] = acc
        }

        return ShapeTable(
            radii = r,
            unitX = ux,
            unitY = uy,
            cumulative = cumulative,
            totalLength = acc,
            minRadius = minR,
        )
    }

    private fun rawRadius(shapeIndex: Int, t: Double): Double = when (shapeIndex) {
        0 -> 1.0 + 0.15 * cos(8.0 * t) // SoftBurst
        1 -> 1.0 + 0.13 * cos(9.0 * t) // Cookie9
        2 -> poly(t, 5, -PI * 0.5) // Pentagon
        3 -> pill(t, 0.30, 0.70) // Pill
        4 -> poly(t, 12, -PI * 0.5) // Sunny
        5 -> 1.0 + 0.18 * cos(4.0 * t) // Cookie4
        6 -> { // Oval
            val ct = cos(t)
            val st = sin(t) / 0.72
            1.0 / sqrt(ct * ct + st * st)
        }
        else -> 1.0
    }

    private fun poly(t: Double, n: Int, rot: Double): Double {
        val sec = TAU / n
        var a = t - rot
        a -= floor(a / sec) * sec
        a -= sec * 0.5
        return cos(sec * 0.5) / cos(a)
    }

    private fun pill(t: Double, l: Double, r: Double): Double {
        val ca = abs(cos(t))
        val sa = abs(sin(t))
        return when {
            sa < 1.0e-6 -> l + r
            sa * l >= r * ca -> r / sa
            else -> l * ca + sqrt(max(0.0, r * r - l * l * sa * sa))
        }
    }
}
