/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Shared themed primitives plus exact 1:1 ports of all 12 themed shot MG backgrounds
 * (`geoVariant` `24..35`: Flora, Botanical, Architecture, Landscape) and all 12 airy
 * open-frame shot MG backgrounds (`geoVariant` `36..47`).
 */
object SonnetMgThemed {

    private const val TAU = PI * 2.0

    // --------------------------------------------------- shared primitives

    private fun tracePoly(t: SonnetAnimatedGraphics, pts: Array<Pair<Double, Double>>): SonnetAnimatedGraphics {
        pts.forEachIndexed { idx, (x, y) ->
            if (idx == 0) t.moveTo(x, y) else t.lineTo(x, y)
        }
        return t.lineTo(pts[0].first, pts[0].second)
    }

    fun fillPolygon(t: SonnetAnimatedGraphics, pts: Array<Pair<Double, Double>>, color: Int, alpha: Double) {
        tracePoly(t, pts).fill(color, alpha)
    }

    fun strokePolygon(t: SonnetAnimatedGraphics, pts: Array<Pair<Double, Double>>, color: Int, alpha: Double, width: Double = 1.5) {
        tracePoly(t, pts).stroke(color, width, alpha)
    }

    fun drawLeaf(
        t: SonnetAnimatedGraphics,
        x: Double, y: Double, length: Double, width: Double,
        angle: Double, color: Int, fillAlpha: Double,
    ) {
        val dx = cos(angle); val dy = sin(angle)
        val nx = -dy; val ny = dx
        val tipX = x + dx * length; val tipY = y + dy * length
        val c1x = x + dx * length * 0.45 + nx * width; val c1y = y + dy * length * 0.45 + ny * width
        val c2x = x + dx * length * 0.45 - nx * width; val c2y = y + dy * length * 0.45 - ny * width
        t.moveTo(x, y).quadraticCurveTo(c1x, c1y, tipX, tipY).quadraticCurveTo(c2x, c2y, x, y)
            .fill(color, fillAlpha)
        t.moveTo(x, y).quadraticCurveTo(c1x, c1y, tipX, tipY).quadraticCurveTo(c2x, c2y, x, y)
            .stroke(color, 1.5, min(0.8, fillAlpha * 3.2))
        t.moveTo(x, y).lineTo(tipX, tipY).stroke(color, 1.0, 0.32)
    }

    fun drawPetal(
        t: SonnetAnimatedGraphics,
        cx: Double, cy: Double, length: Double, width: Double,
        angle: Double, color: Int, fillAlpha: Double,
    ) = drawLeaf(t, cx, cy, length, width, angle, color, fillAlpha)

    private fun rotPt(x: Double, y: Double, ang: Double): Pair<Double, Double> =
        (x * cos(ang) - y * sin(ang)) to (x * sin(ang) + y * cos(ang))

    // --------------------------------------------------- themed 24..35

    fun drawThemed(ctx: SonnetMgContext) {
        val g = ctx.target
        val r = ctx.radius
        val w = ctx.width
        val h = ctx.height
        val primary = ctx.primary
        val secondary = ctx.secondary
        val dir = if (ctx.mod(2) == 0) 1.0 else -1.0
        val bx = SonnetMgCore.resolveBleedX(w, r)
        val by = SonnetMgCore.resolveBleedY(h, r)

        when (ctx.variant - SonnetMgCore.THEMED_GEO_VARIANT_START) {
            0 -> {
                // 24: camellia
                val turn = ctx.mod(12) * PI / 72.0
                for (ring in 0 until 3) {
                    val count = 7 + ring * 4
                    for (i in 0 until count) {
                        val ang = turn + (i.toDouble() / count) * TAU + ring * 0.12
                        drawPetal(g, 0.0, 0.0, r * (0.28 + ring * 0.15), r * (0.075 + ring * 0.018), ang, if (ring == 1) secondary else primary, 0.07 + ring * 0.045)
                    }
                }
                g.circle(0.0, 0.0, r * 0.1).fill(secondary, 0.22)
                g.circle(0.0, 0.0, r * 0.13).stroke(primary, 3.0, 0.68)
            }
            1 -> {
                // 25: tulip-field
                for (i in 0 until 7) {
                    val x = (-0.66 + i * 0.22) * r
                    val top = (-0.3 + ctx.modOff(i * 5L, 5) * 0.085) * r
                    g.moveTo(x, r * 0.68)
                        .bezierCurveTo(x + r * 0.04 * dir, r * 0.28, x - r * 0.05 * dir, top + r * 0.12, x, top)
                        .stroke(if (i % 2 != 0) secondary else primary, 2.0, 0.5)
                    drawLeaf(g, x, r * 0.24, r * 0.26, r * 0.055, if (i % 2 != 0) -2.7 else -0.45, primary, 0.1)
                    val bc = if (i % 3 == 0) secondary else primary
                    g.moveTo(x, top + r * 0.14)
                        .quadraticCurveTo(x - r * 0.18, top - r * 0.04, x - r * 0.11, top - r * 0.2)
                        .lineTo(x, top - r * 0.1).lineTo(x + r * 0.11, top - r * 0.2)
                        .quadraticCurveTo(x + r * 0.18, top - r * 0.04, x, top + r * 0.14)
                        .fill(bc, 0.12 + (i % 3) * 0.045)
                        .stroke(bc, 2.0, 0.65)
                }
            }
            2 -> {
                // 26: wildflower
                for (stem in 0 until 9) {
                    val x = (-0.72 + stem * 0.18) * r
                    val lean = (ctx.modOff(stem * 7L, 9) - 4) * r * 0.018
                    val fy = (-0.45 + ctx.modOff(stem * 3L, 6) * 0.08) * r
                    g.moveTo(x, r * 0.72).quadraticCurveTo(x - lean, r * 0.12, x + lean, fy)
                        .stroke(if (stem % 2 != 0) secondary else primary, 1.5, 0.42)
                    for (p in 0 until 5) {
                        val ang = (p / 5.0) * TAU - PI * 0.5
                        drawPetal(g, x + lean, fy, r * 0.105, r * 0.032, ang, if (stem % 3 != 0) primary else secondary, 0.1)
                    }
                    g.circle(x + lean, fy, r * 0.025).fill(secondary, 0.48)
                }
            }
            3 -> {
                // 27: fern
                val tilt = (if (ctx.mod(2) != 0) 1.0 else -1.0) * 0.18
                g.moveTo(-r * 0.12, r * 0.72)
                    .bezierCurveTo(-r * 0.04, r * 0.2, r * 0.12, -r * 0.24, r * 0.02, -r * 0.72)
                    .stroke(primary, 3.0, 0.62)
                for (i in 0 until 13) {
                    val ratio = i / 13.0
                    val x = -r * 0.12 + r * 0.14 * ratio
                    val y = r * (0.63 - ratio * 1.23)
                    val len = r * (0.3 - abs(ratio - 0.5) * 0.18)
                    drawLeaf(g, x, y, len, len * 0.22, PI + tilt - ratio * 0.25, if (i % 3 != 0) primary else secondary, 0.09 + ratio * 0.05)
                    drawLeaf(g, x, y, len, len * 0.22, -tilt + ratio * 0.25, if (i % 3 != 0) secondary else primary, 0.07 + ratio * 0.04)
                }
            }
            4 -> {
                // 28: ginkgo
                g.moveTo(-r * 0.72 * dir, r * 0.55)
                    .bezierCurveTo(-r * 0.25 * dir, r * 0.16, r * 0.08 * dir, -r * 0.12, r * 0.65 * dir, -r * 0.5)
                    .stroke(primary, 5.0, 0.38)
                for (i in 0 until 8) {
                    val ratio = i / 7.0
                    val x = (-0.58 + ratio * 1.12) * r * dir
                    val y = (0.4 - ratio * 0.78 + sin(i * 1.8) * 0.08) * r
                    val ang = -1.1 + (i % 3) * 0.7
                    val size = r * (0.13 + (i % 4) * 0.018)
                    g.moveTo(x, y).lineTo(x + cos(ang) * size * 0.7, y + sin(ang) * size * 0.7).stroke(secondary, 1.5, 0.42)
                    val cx = x + cos(ang) * size; val cy = y + sin(ang) * size
                    g.moveTo(cx, cy).arc(cx, cy, size, ang + PI * 0.1, ang + PI * 0.9).lineTo(cx, cy)
                        .fill(if (i % 2 != 0) primary else secondary, 0.09 + (i % 3) * 0.04)
                        .stroke(primary, 1.5, 0.58)
                }
            }
            5 -> {
                // 29: climbing-vine
                for (vine in 0 until 3) {
                    val off = (vine - 1) * r * 0.3
                    g.moveTo(off, r * 0.76)
                        .bezierCurveTo(off + r * 0.5 * dir, r * 0.38, off - r * 0.48 * dir, -r * 0.1, off + r * 0.22 * dir, -r * 0.76)
                        .stroke(if (vine == 1) secondary else primary, if (vine == 1) 3.0 else 1.5, 0.46)
                    for (leaf in 0 until 5) {
                        val ratio = (leaf + 1) / 6.0
                        val x = off + sin(ratio * PI * 4.0 + vine) * r * 0.16
                        val y = r * (0.7 - ratio * 1.36)
                        drawLeaf(g, x, y, r * 0.2, r * 0.055, if (leaf % 2 != 0) -0.25 else PI + 0.25, if (leaf % 2 != 0) secondary else primary, 0.08 + vine * 0.035)
                    }
                }
            }
            6 -> {
                // 30: greenhouse
                val shell = arrayOf(-r * 0.7 to r * 0.58, -r * 0.7 to -r * 0.12, 0.0 to -r * 0.62, r * 0.7 to -r * 0.12, r * 0.7 to r * 0.58)
                fillPolygon(g, shell, primary, 0.055)
                strokePolygon(g, shell, primary, 0.68, 3.0)
                g.moveTo(0.0, -r * 0.62).lineTo(0.0, r * 0.58).stroke(secondary, 2.0, 0.5)
                for (pane in -3..3) {
                    val x = pane * r * 0.18
                    g.moveTo(x, r * 0.58).lineTo(x * 0.38, -r * (0.58 - abs(pane) * 0.04))
                        .stroke(if (pane % 2 != 0) secondary else primary, 1.0, 0.32)
                }
                val doorX = r * 0.2 * dir
                g.rect(doorX - r * 0.13, r * 0.08, r * 0.26, r * 0.5).fill(secondary, 0.1).stroke(secondary, 2.0, 0.62)
                g.moveTo(-bx, r * 0.58).lineTo(-r * 0.7, r * 0.58).stroke(primary, 1.0, 0.3)
                g.moveTo(r * 0.7, r * 0.58).lineTo(bx, r * 0.58).stroke(primary, 1.0, 0.3)
            }
            7 -> {
                // 31: pagoda
                for (fl in 0 until 4) {
                    val y = r * (0.47 - fl * 0.27)
                    val hw = r * (0.5 - fl * 0.075)
                    val roof = arrayOf(-hw * 1.18 to y, -hw to y - r * 0.11, 0.0 to y - r * 0.19, hw to y - r * 0.11, hw * 1.18 to y)
                    val col = if (fl % 2 != 0) secondary else primary
                    fillPolygon(g, roof, col, 0.07 + fl * 0.025)
                    strokePolygon(g, roof, col, 0.58, 2.0)
                    g.rect(-hw * 0.68, y, hw * 1.36, r * 0.17).fill(primary, 0.035 + fl * 0.018).stroke(primary, 1.0, 0.36)
                }
                g.moveTo(0.0, -r * 0.62).lineTo(r * 0.035 * dir, -r * 0.78).stroke(secondary, 3.0, 0.65)
                g.moveTo(-bx, r * 0.64).lineTo(-r * 0.52, r * 0.64).stroke(secondary, 1.0, 0.22)
                g.moveTo(r * 0.52, r * 0.64).lineTo(bx, r * 0.64).stroke(secondary, 1.0, 0.22)
            }
            8 -> {
                // 32: city-facade
                val heights = doubleArrayOf(0.52, 0.88, 0.66, 1.08, 0.74, 0.94, 0.58)
                val bw = r * 0.205
                heights.forEachIndexed { idx, hr ->
                    val x = r * (-0.73 + idx * 0.24)
                    val bh = r * hr
                    val col = if (idx % 3 == 1) secondary else primary
                    g.rect(x, r * 0.62 - bh, bw, bh).fill(col, 0.045 + (idx % 3) * 0.035).stroke(col, if (idx == 3) 3.0 else 1.5, 0.5)
                    for (row in 0 until floor(hr * 6.0).toInt()) {
                        for (colIdx in 0 until 2) {
                            if (ctx.modOff((row + colIdx + idx).toLong(), 3) == 0) {
                                g.rect(x + r * (0.035 + colIdx * 0.085), r * 0.53 - bh + row * r * 0.13, r * 0.045, r * 0.055)
                                    .fill(if (colIdx != 0) secondary else primary, 0.2)
                            }
                        }
                    }
                }
                g.moveTo(-bx, r * 0.63).lineTo(bx, r * 0.63).stroke(primary, 4.0, 0.48)
            }
            9 -> {
                // 33: terraces
                for (band in 0 until 7) {
                    val y = r * (-0.5 + band * 0.16)
                    val amp = r * (0.09 + band * 0.012)
                    val col = if (band % 2 != 0) secondary else primary
                    g.moveTo(-bx, y)
                        .bezierCurveTo(-r * 0.35, y + amp * dir, r * 0.08, y - amp * dir, bx, y + amp * 0.35)
                        .lineTo(bx, y + r * 0.12)
                        .bezierCurveTo(r * 0.12, y + r * 0.04, -r * 0.3, y + r * 0.2, -bx, y + r * 0.12)
                        .fill(col, 0.025 + band * 0.018)
                    g.moveTo(-bx, y)
                        .bezierCurveTo(-r * 0.35, y + amp * dir, r * 0.08, y - amp * dir, bx, y + amp * 0.35)
                        .stroke(col, if (band % 3 == 0) 2.5 else 1.0, 0.34 + band * 0.04)
                }
            }
            10 -> {
                // 34: mountain-lake
                val shift = ((ctx.mod(7) - 3) / 3.0) * r * 0.04
                val back = arrayOf(-bx to r * 0.1, -r * 0.42 to -r * 0.46, -r * 0.14 to -r * 0.16, r * 0.22 to -r * 0.62, bx to r * 0.1)
                val front = arrayOf(-bx to r * 0.22, -r * 0.28 + shift to -r * 0.2, r * 0.06 to r * 0.05, r * 0.48 + shift to -r * 0.28, bx to r * 0.22)
                fillPolygon(g, back, secondary, 0.07); strokePolygon(g, back, secondary, 0.46, 1.5)
                fillPolygon(g, front, primary, 0.12); strokePolygon(g, front, primary, 0.66, 2.5)
                for (line in 0 until 7) {
                    val y = r * (0.28 + line * 0.07)
                    val inset = r * (0.08 + (line % 3) * 0.08)
                    g.moveTo(-bx + inset, y).lineTo(bx - inset, y).stroke(if (line % 2 != 0) secondary else primary, 1.0, 0.2 + line * 0.035)
                }
                g.circle(-r * 0.48, -r * 0.48, r * 0.1).fill(secondary, 0.14)
                g.circle(-r * 0.48, -r * 0.48, r * 0.13).stroke(secondary, 2.0, 0.5)
            }
            11 -> {
                // 35: coastal-cliff
                val cliff = arrayOf(-bx * dir to by, -r * 0.78 * dir to -r * 0.1, -r * 0.5 * dir to -r * 0.34, -r * 0.18 * dir to r * 0.08, r * 0.08 * dir to r * 0.58)
                fillPolygon(g, cliff, primary, 0.11); strokePolygon(g, cliff, primary, 0.62, 2.5)
                val tx = -r * 0.5 * dir
                g.rect(tx - r * 0.09, -r * 0.42, r * 0.18, r * 0.45).fill(secondary, 0.12).stroke(secondary, 2.0, 0.7)
                g.moveTo(tx - r * 0.14, -r * 0.42).lineTo(tx, -r * 0.56).lineTo(tx + r * 0.14, -r * 0.42)
                    .fill(secondary, 0.2)
                g.moveTo(tx - r * 0.14, -r * 0.42).lineTo(tx, -r * 0.56).lineTo(tx + r * 0.14, -r * 0.42).lineTo(tx - r * 0.14, -r * 0.42)
                    .stroke(secondary, 2.0, 0.72)
                for (wave in 0 until 6) {
                    val y = r * (0.14 + wave * 0.1)
                    g.moveTo(-r * 0.05 * dir, y).quadraticCurveTo(r * 0.35 * dir, y - r * 0.08, bx * dir, y)
                        .stroke(if (wave % 2 != 0) secondary else primary, if (wave % 3 == 0) 2.0 else 1.0, 0.26 + wave * 0.045)
                }
            }
        }
    }

    // --------------------------------------------------- open-frame 36..47

    fun drawOpen(ctx: SonnetMgContext) {
        val g = ctx.target
        val r = ctx.radius
        val w = ctx.width
        val h = ctx.height
        val seed = ctx.seed
        val primary = ctx.primary
        val secondary = ctx.secondary

        when (ctx.variant - SonnetMgCore.OPEN_GEO_VARIANT_START) {
            0 -> {
                // 36: open-arc-brackets
                val bx = w * 0.34; val by = h * 0.34; val arcR = r * 0.17
                val corners = arrayOf(
                    doubleArrayOf(-bx, -by, PI, PI * 1.5),
                    doubleArrayOf(bx, -by, -PI * 0.5, 0.0),
                    doubleArrayOf(bx, by, 0.0, PI * 0.5),
                    doubleArrayOf(-bx, by, PI * 0.5, PI),
                )
                corners.forEachIndexed { idx, c ->
                    g.arc(c[0], c[1], arcR, c[2], c[3]).stroke(if (idx % 2 != 0) secondary else primary, 3.0, 0.6)
                    g.arc(c[0], c[1], arcR * 0.72, c[2], c[3]).stroke(primary, 1.0, 0.3)
                    g.moveTo(c[0] - 5.0, c[1]).lineTo(c[0] + 5.0, c[1]).stroke(primary, 1.0, 0.5)
                    g.moveTo(c[0], c[1] - 5.0).lineTo(c[0], c[1] + 5.0).stroke(primary, 1.0, 0.5)
                }
                val da = ctx.mod(8) * TAU / 8.0
                g.circle(cos(da) * r * 0.5, sin(da) * r * 0.5, r * 0.02).fill(secondary, 0.7)
            }
            1 -> {
                // 37: dashed-orbits
                for (ring in 0 until 3) {
                    val rr = r * (0.32 + ring * 0.18)
                    val dashes = 12 + ring * 4
                    val off = seed * 0.13 + ring * 0.7
                    val span = (TAU / dashes) * 0.55
                    for (d in 0 until dashes) {
                        val st = off + (d.toDouble() / dashes) * TAU
                        g.arc(0.0, 0.0, rr, st, st + span).stroke(if (ring == 1) secondary else primary, if (ring == 1) 1.0 else 2.0, 0.28 + ring * 0.06)
                    }
                }
                val ma = seed * 0.31
                g.circle(cos(ma) * r * 0.68, sin(ma) * r * 0.68, r * 0.022).fill(primary, 0.75)
                g.circle(cos(ma + PI) * r * 0.5, sin(ma + PI) * r * 0.5, r * 0.016).fill(secondary, 0.6)
                g.circle(0.0, 0.0, r * 0.05).stroke(primary, 1.5, 0.5)
            }
            2 -> {
                // 38: open-fragments
                for (i in 0 until 5) {
                    val ang = (i / 5.0) * TAU + seed * 0.05
                    val dist = r * (0.42 + ctx.modOff(i * 7L, 30) / 100.0)
                    val cx = cos(ang) * dist; val cy = sin(ang) * dist * 0.8
                    val size = r * (0.07 + ctx.modOff(i * 13L, 20) / 200.0)
                    val rot = seed * 0.11 + i * 0.9
                    val pts = arrayOf(rotPt(-size, -size, rot), rotPt(size, -size, rot), rotPt(size, size, rot), rotPt(-size, size, rot))
                    g.moveTo(cx + pts[0].first, cy + pts[0].second)
                    for (p in 1 until pts.size) g.lineTo(cx + pts[p].first, cy + pts[p].second)
                    g.stroke(if (i % 2 != 0) secondary else primary, 2.0, 0.5)
                    if (i == ctx.mod(5)) g.circle(cx, cy, size * 0.28).fill(primary, 0.35)
                }
            }
            3 -> {
                // 39: horizon-bundles
                val bundles = arrayOf(-h * 0.28 to 1.0, h * 0.3 to -1.0)
                bundles.forEachIndexed { bi, (baseY, drift) ->
                    for (line in 0 until 3) {
                        val y = baseY + line * 10.0 * drift
                        val breakAt = w * ((ctx.modOff(line * 17L + bi * 31L, 40) + 30) / 100.0 - 0.5)
                        val gh = w * 0.045
                        val col = if (line == 1) secondary else primary
                        val lw = if (line == 1) 2.0 else 1.0
                        val al = 0.42 - line * 0.08
                        g.moveTo(-w * 0.4, y).lineTo(breakAt - gh, y).stroke(col, lw, al)
                        g.moveTo(breakAt + gh, y).lineTo(w * 0.4, y).stroke(col, lw, al)
                    }
                    g.moveTo(-w * 0.42, baseY).lineTo(-w * 0.42 + 6.0, baseY).stroke(primary, 1.0, 0.4)
                }
                g.rect(w * 0.36, -h * 0.28 - 3.0, w * 0.04, 6.0).fill(secondary, 0.5)
            }
            4 -> {
                // 40: semi-wreath
                val opening = ctx.mod(4) * (PI * 0.5) + PI / 8.0
                val span = TAU * 0.75
                val outer = r * 0.58; val inner = r * 0.5
                g.arc(0.0, 0.0, outer, opening, opening + span).stroke(primary, 2.5, 0.55)
                g.arc(0.0, 0.0, inner, opening, opening + span).stroke(secondary, 1.0, 0.3)
                for (i in 0 until 18) {
                    val ang = opening + (i / 18.0) * span
                    g.moveTo(cos(ang) * outer, sin(ang) * outer)
                        .lineTo(cos(ang) * (outer + r * 0.05), sin(ang) * (outer + r * 0.05))
                        .stroke(primary, 1.0, 0.4)
                    if (i % 6 == 0) g.circle(cos(ang) * inner, sin(ang) * inner, r * 0.016).fill(secondary, 0.6)
                }
            }
            5 -> {
                // 41: side-rulers
                for (side in intArrayOf(-1, 1)) {
                    val x = side * w * 0.36
                    g.moveTo(x, -h * 0.3).lineTo(x, h * 0.3).stroke(primary, 1.0, 0.35)
                    for (tick in 0 until 12) {
                        val y = -h * 0.3 + (tick / 11.0) * h * 0.6
                        val len = if (tick % 4 == 0) 18.0 else 9.0
                        g.moveTo(x, y).lineTo(x - side * len, y).stroke(if (tick % 4 == 0) secondary else primary, 1.0, 0.45)
                    }
                    val ay = -h * 0.3 + (ctx.modOff(if (side > 0) 5L else 0L, 11) / 11.0) * h * 0.6
                    g.rect(if (side > 0) x else x - 4.0, ay - 4.0, 4.0, 8.0).fill(secondary, 0.6)
                }
            }
            6 -> {
                // 42: diagonal-stream
                val ang = PI / 4.0 + ctx.mod(3) * (PI / 12.0)
                val dx = cos(ang); val dy = sin(ang); val nx = -dy; val ny = dx
                for (line in 0 until 7) {
                    val off = (line - 3) * r * 0.16
                    val len = r * (0.55 + ctx.modOff(line * 29L, 40) / 100.0)
                    val cx = nx * off; val cy = ny * off
                    g.moveTo(cx - dx * len, cy - dy * len).lineTo(cx + dx * len * 0.6, cy + dy * len * 0.6)
                        .stroke(if (line == 3) secondary else primary, if (line == 3) 2.0 else 1.0, 0.22 + line * 0.03)
                }
                doubleArrayOf(-r * 0.16, r * 0.16).forEachIndexed { idx, off ->
                    val cx = nx * off + dx * r * 0.1; val cy = ny * off + dy * r * 0.1
                    val sz = r * 0.07
                    val pts = arrayOf(rotPt(0.0, -sz, ang), rotPt(sz, 0.0, ang), rotPt(0.0, sz, ang), rotPt(-sz, 0.0, ang))
                    g.moveTo(cx + pts[0].first, cy + pts[0].second)
                    for (p in 1 until pts.size) g.lineTo(cx + pts[p].first, cy + pts[p].second)
                    g.stroke(primary, 1.5, 0.55)
                    if (idx == 0) g.circle(cx, cy, sz * 0.22).fill(secondary, 0.55)
                }
            }
            7 -> {
                // 43: corner-petal-spray
                val sign = if (ctx.mod(2) == 0) 1.0 else -1.0
                val corners = arrayOf(
                    doubleArrayOf(-sign * w * 0.28, -h * 0.26, atan2(1.0, sign)),
                    doubleArrayOf(sign * w * 0.28, h * 0.26, atan2(-1.0, -sign)),
                )
                corners.forEachIndexed { ci, c ->
                    for (p in 0 until 5) {
                        val spread = (p - 2) * 0.3
                        val ang = c[2] + spread
                        val len = r * (0.3 - abs(p - 2) * 0.045)
                        g.moveTo(c[0], c[1])
                            .quadraticCurveTo(c[0] + cos(ang + 0.35) * len * 0.55, c[1] + sin(ang + 0.35) * len * 0.55, c[0] + cos(ang) * len, c[1] + sin(ang) * len)
                            .stroke(if (p == 2) secondary else primary, if (p == 2) 2.0 else 1.0, 0.4)
                    }
                    if (ci == 0) g.circle(c[0], c[1], r * 0.02).fill(primary, 0.6)
                }
            }
            8 -> {
                // 44: dotted-windows
                val cols = 7; val rows = 5
                for (row in 0 until rows) {
                    for (col in 0 until cols) {
                        if (ctx.modOff((row * cols + col).toLong(), 5) == 0) continue
                        val x = (col - (cols - 1) * 0.5) * w * 0.11
                        val y = (row - (rows - 1) * 0.5) * h * 0.14
                        g.circle(x, y, 1.5).fill(primary, 0.35)
                    }
                }
                val arm = r * 0.1
                for (win in 0 until 3) {
                    val cx = (ctx.modOff(win * 2L, cols) - (cols - 1) * 0.5) * w * 0.11
                    val cy = (ctx.modOff(win * 3L + 1L, rows) - (rows - 1) * 0.5) * h * 0.14
                    val fx = if (ctx.modOff(win.toLong(), 2) == 0) 1.0 else -1.0
                    val fy = if (ctx.modOff(win * 2L, 2) == 0) 1.0 else -1.0
                    g.moveTo(cx + fx * arm, cy).lineTo(cx, cy).lineTo(cx, cy + fy * arm).stroke(secondary, 2.0, 0.6)
                }
            }
            9 -> {
                // 45: open-radar
                val span = TAU * 0.56
                for (ring in 0 until 3) {
                    val rr = r * (0.3 + ring * 0.18)
                    val st = seed * 0.1 + ring * 0.9
                    g.arc(0.0, 0.0, rr, st, st + span).stroke(if (ring == 1) secondary else primary, if (ring == 1) 2.0 else 1.0, 0.35 + ring * 0.06)
                }
                val sweep = seed * 0.07
                g.moveTo(0.0, 0.0).lineTo(cos(sweep) * r * 0.66, sin(sweep) * r * 0.66).stroke(primary, 1.5, 0.5)
                val la = sweep + 0.8
                val lx = cos(la) * r * 0.48; val ly = sin(la) * r * 0.48; val tk = r * 0.04
                g.moveTo(lx - tk * 2.0, ly - tk).lineTo(lx - tk * 2.0, ly - tk * 2.0).lineTo(lx - tk, ly - tk * 2.0).stroke(secondary, 1.5, 0.7)
                g.moveTo(lx + tk * 2.0, ly + tk).lineTo(lx + tk * 2.0, ly + tk * 2.0).lineTo(lx + tk, ly + tk * 2.0).stroke(secondary, 1.5, 0.7)
                g.circle(0.0, 0.0, r * 0.018).fill(primary, 0.8)
                g.circle(lx, ly, r * 0.014).fill(secondary, 0.7)
            }
            10 -> {
                // 46: brush-strokes
                for (st in 0 until 4) {
                    val horiz = st % 2 == 0
                    val along = (ctx.modOff(st * 23L, 50) / 100.0 - 0.25) * (if (horiz) w else h)
                    val across = (ctx.modOff(st * 41L, 60) / 100.0 - 0.3) * (if (horiz) h else w)
                    val len = r * (0.3 + ctx.modOff(st * 7L, 25) / 100.0)
                    val x1 = if (horiz) along - len else across; val y1 = if (horiz) across else along - len
                    val x2 = if (horiz) along + len else across; val y2 = if (horiz) across else along + len
                    g.moveTo(x1, y1).lineTo(x2, y2).stroke(if (st == 1) secondary else primary, r * 0.04, 0.22)
                    g.moveTo(x1, y1 + (if (horiz) r * 0.035 else 0.0))
                        .lineTo(if (horiz) x2 * 0.6 else x2, if (horiz) y2 + r * 0.035 else y2 * 0.6)
                        .stroke(primary, r * 0.012, 0.45)
                }
                val sz = r * 0.05; val ax = w * 0.3; val ay = -h * 0.3
                g.moveTo(ax - sz, ay - sz).lineTo(ax + sz, ay - sz).lineTo(ax + sz, ay + sz).stroke(secondary, 1.5, 0.6)
                g.rect(-ax - sz * 0.5, -ay - sz * 0.5, sz, sz).fill(primary, 0.4)
            }
            11 -> {
                // 47: stitch-corners
                val arm = r * 0.18; val dash = r * 0.03
                val corners = arrayOf(
                    doubleArrayOf(-w * 0.39, -h * 0.36, 1.0, 1.0),
                    doubleArrayOf(w * 0.39, -h * 0.36, -1.0, 1.0),
                    doubleArrayOf(w * 0.39, h * 0.36, -1.0, -1.0),
                    doubleArrayOf(-w * 0.39, h * 0.36, 1.0, -1.0),
                )
                corners.forEachIndexed { idx, c ->
                    val col = if (idx % 2 != 0) secondary else primary
                    var off = 0.0
                    while (off + dash <= arm) {
                        g.moveTo(c[0] + c[2] * off, c[1]).lineTo(c[0] + c[2] * (off + dash), c[1]).stroke(col, 2.0, 0.5)
                        g.moveTo(c[0], c[1] + c[3] * off).lineTo(c[0], c[1] + c[3] * (off + dash)).stroke(col, 2.0, 0.5)
                        off += dash * 2.0
                    }
                }
                val crossArm = r * 0.09
                var off = -crossArm
                while (off + dash * 0.6 <= crossArm) {
                    g.moveTo(off, 0.0).lineTo(off + dash * 0.6, 0.0).stroke(primary, 1.0, 0.4)
                    g.moveTo(0.0, off).lineTo(0.0, off + dash * 0.6).stroke(primary, 1.0, 0.4)
                    off += dash * 1.2
                }
                g.circle(0.0, 0.0, r * 0.012).fill(secondary, 0.7)
                val ac = corners[ctx.mod(corners.size)]
                g.circle(ac[0] + ac[2] * arm, ac[1], r * 0.014).fill(primary, 0.6)
            }
        }
    }
}
