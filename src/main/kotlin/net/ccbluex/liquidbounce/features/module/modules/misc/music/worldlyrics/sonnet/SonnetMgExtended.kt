/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Exact 1:1 port of all 52 extended themed open-frame shot MG backgrounds (`geoVariant` `48..99`):
 * - `48..57`: Celestial (spiral-galaxy, comet-trail, eclipse-corona, meteor-shower, orbit-satellites,
 *             aurora-ribbons, crescent-halo, nebula-veil, star-map, lunar-tide)
 * - `58..67`: Marine (wave-scrolls, nautilus, coral-branch, lighthouse-beam, compass-rose,
 *             sail-regatta, bubble-rise, tide-pools, seaweed-sway, deep-current)
 * - `68..75`: Music (sound-wave, vinyl-grooves, equalizer-bloom, note-arc,
 *             tuning-fork, piano-ribbon, metronome, staff-wave)
 * - `76..85`: Craft (origami-crane, paper-plane-trail, weave-band, knot-loop, stitch-sampler,
 *             folded-fan, ribbon-curl, patchwork-trio, dreamcatcher, tassel-drop)
 * - `86..99`: Kinetic (pendulum-wave, domino-arc, gear-cluster, circuit-delta, signal-tower,
 *             spiral-stair, waterfall-lines, pinwheel, ripple-drop, suspension-bridge,
 *             field-lines, prism-beam, echo-arcs, kite-string)
 */
object SonnetMgExtended {

    private const val TAU = PI * 2.0
    private val BLACK_KEYS = setOf(1, 3, 6, 8, 10)

    private fun h01(seed: Long, idx: Int, salt: Long): Double = SonnetRandom.hash01(seed, idx, salt)

    fun drawExtended(ctx: SonnetMgContext) {
        when (val local = ctx.variant - SonnetMgCore.EXTENDED_GEO_VARIANT_START) {
            in 0..9 -> drawCelestial(local, ctx)
            in 10..19 -> drawMarine(local - 10, ctx)
            in 20..27 -> drawMusic(local - 20, ctx)
            in 28..37 -> drawCraft(local - 28, ctx)
            in 38..51 -> drawKinetic(local - 38, ctx)
        }
    }

    // --------------------------------------------------- Celestial (48..57)

    private fun drawCelestial(idx: Int, ctx: SonnetMgContext) {
        val g = ctx.target; val r = ctx.radius; val s = ctx.seed
        val p = ctx.primary; val sec = ctx.secondary
        val dir = if (ctx.mod(2) == 0) 1.0 else -1.0

        when (idx) {
            0 -> {
                // 48: spiral-galaxy
                for (arm in 0 until 2) {
                    val off = arm * PI + h01(s, arm, 101) * 0.5
                    g.moveTo(cos(off) * r * 0.06, sin(off) * r * 0.05)
                    for (i in 1..56) {
                        val t = i / 56.0
                        val ang = off + t * PI * 3.1
                        val rr = r * (0.06 + t * 0.62)
                        g.lineTo(cos(ang) * rr, sin(ang) * rr * 0.72)
                    }
                    g.stroke(if (arm == 0) p else sec, 2.0, 0.5 - arm * 0.12)
                }
                g.circle(0.0, 0.0, r * 0.07).fill(p, 0.7)
                g.circle(0.0, 0.0, r * 0.12).stroke(p, 1.0, 0.3)
                for (i in 0 until 14) {
                    val ang = h01(s, i, 103) * TAU
                    val rr = r * (0.2 + h01(s, i, 107) * 0.55)
                    g.circle(cos(ang) * rr, sin(ang) * rr * 0.72, 1.4 + h01(s, i, 109) * 2.2)
                        .fill(if (i % 3 == 0) sec else p, 0.3 + h01(s, i, 113) * 0.35)
                }
            }
            1 -> {
                // 49: comet-trail
                val hx = r * 0.34 * dir; val hy = -r * 0.18
                for (tail in 0 until 3) {
                    val sp = (tail - 1) * r * 0.12
                    g.moveTo(hx - dir * r * 0.04, hy + sp * 0.3)
                        .bezierCurveTo(
                            hx - dir * r * 0.35, hy + sp,
                            hx - dir * r * 0.6, hy + r * 0.16 + sp,
                            hx - dir * r * (0.85 + tail * 0.06), hy + r * 0.3 + sp * 1.2,
                        )
                        .stroke(if (tail == 1) sec else p, (3 - tail).toDouble(), 0.55 - tail * 0.12)
                }
                g.circle(hx, hy, r * 0.09).fill(p, 0.75)
                g.circle(hx, hy, r * 0.14).stroke(p, 1.0, 0.35)
                for (i in 0 until 5) {
                    val x = (h01(s, i, 127) - 0.5) * r * 1.4
                    val y = r * (0.1 + h01(s, i, 131) * 0.5)
                    val sz = 2.5 + h01(s, i, 137) * 2.5
                    g.moveTo(x - sz, y).lineTo(x + sz, y).stroke(sec, 1.0, 0.45)
                    g.moveTo(x, y - sz).lineTo(x, y + sz).stroke(sec, 1.0, 0.45)
                }
            }
            2 -> {
                // 50: eclipse-corona
                val discR = r * 0.24
                g.circle(0.0, 0.0, discR).fill(p, 0.16).stroke(sec, 2.0, 0.65)
                g.circle(0.0, 0.0, discR * 1.14).stroke(p, 1.0, 0.25)
                for (i in 0 until 28) {
                    val ang = (i / 28.0) * TAU + h01(s, i, 139) * 0.08
                    val inn = discR * 1.2
                    val out = r * (if (i % 2 == 0) 0.6 else 0.42) * (0.85 + h01(s, i, 149) * 0.3)
                    g.moveTo(cos(ang) * inn, sin(ang) * inn).lineTo(cos(ang) * out, sin(ang) * out)
                        .stroke(if (i % 4 == 0) sec else p, if (i % 2 == 0) 2.0 else 1.0, 0.3 + (i % 3) * 0.1)
                }
            }
            3 -> {
                // 51: meteor-shower
                for (i in 0 until 8) {
                    val x = (h01(s, i, 151) - 0.5) * r * 1.5
                    val y = -r * 0.55 + h01(s, i, 157) * r * 0.9
                    val len = r * (0.2 + h01(s, i, 163) * 0.3)
                    val dx = dir * len; val dy = len * 0.55
                    g.moveTo(x, y).lineTo(x - dx, y - dy).stroke(p, 2.0, 0.55)
                    g.moveTo(x - dx * 0.15, y - dy * 0.15 + 3.0).lineTo(x - dx * 0.85, y - dy * 0.85 + 3.0).stroke(sec, 1.0, 0.3)
                    g.circle(x, y, 2.0 + h01(s, i, 167) * 2.0).fill(if (i % 2 == 0) sec else p, 0.7)
                }
            }
            4 -> {
                // 52: orbit-satellites
                for (ring in 0 until 3) {
                    val rr = r * (0.28 + ring * 0.18)
                    val gapStart = h01(s, ring, 173) * TAU
                    val segs = 3 + ring
                    for (sg in 0 until segs) {
                        val st = gapStart + (sg.toDouble() / segs) * TAU
                        g.arc(0.0, 0.0, rr, st, st + (TAU / segs) * 0.68)
                            .stroke(if (ring == 1) sec else p, if (ring == 0) 2.0 else 1.0, 0.35 + ring * 0.08)
                    }
                    val sa = h01(s, ring, 179) * TAU
                    val sx = cos(sa) * rr; val sy = sin(sa) * rr; val d = 5.0 + ring * 2.0
                    g.moveTo(sx, sy - d).lineTo(sx + d, sy).lineTo(sx, sy + d).lineTo(sx - d, sy).lineTo(sx, sy - d).fill(sec, 0.75)
                }
                g.circle(0.0, 0.0, r * 0.06).fill(p, 0.8)
            }
            5 -> {
                // 53: aurora-ribbons
                for (band in 0 until 4) {
                    val x0 = -r * 0.6 + band * r * 0.38 + (h01(s, band, 181) - 0.5) * r * 0.1
                    val sway = (if (band % 2 == 0) 1.0 else -1.0) * r * 0.2
                    g.moveTo(x0, -r * 0.75)
                        .bezierCurveTo(x0 + sway, -r * 0.35, x0 - sway, r * 0.1, x0 + sway * 0.6, r * 0.55)
                        .stroke(if (band % 2 == 0) p else sec, (7 - band).toDouble(), 0.16 + band * 0.05)
                    val x1 = x0 + r * 0.06
                    g.moveTo(x1, -r * 0.7)
                        .bezierCurveTo(x1 + sway, -r * 0.3, x1 - sway, r * 0.12, x1 + sway * 0.6, r * 0.5)
                        .stroke(p, 1.0, 0.3)
                }
                for (i in 0 until 8) {
                    g.circle((h01(s, i, 191) - 0.5) * r * 1.5, -r * 0.6 + h01(s, i, 193) * r * 0.5, 1.4).fill(sec, 0.5)
                }
            }
            6 -> {
                // 54: crescent-halo
                val moonR = r * 0.3; val cx = -r * 0.12; val cy = -r * 0.1
                g.moveTo(cx, cy - moonR).arc(cx, cy, moonR, -PI * 0.5, PI * 0.5, false)
                    .quadraticCurveTo(cx - moonR * 0.45, cy, cx, cy - moonR).fill(p, 0.55)
                g.circle(cx, cy, moonR * 1.35).stroke(sec, 1.0, 0.3)
                g.circle(cx, cy, moonR * 1.5).stroke(p, 1.0, 0.16)
                for (i in 0 until 3) {
                    val px = r * (0.18 + i * 0.16)
                    val topY = -r * 0.5 + h01(s, i, 197) * r * 0.1
                    val len = r * (0.14 + h01(s, i, 199) * 0.12)
                    g.moveTo(px, topY).lineTo(px, topY + len).stroke(p, 1.0, 0.4)
                    val sr = 4.0 + i; val sy = topY + len + sr
                    g.moveTo(px, sy - sr).lineTo(px + sr * 0.25, sy - sr * 0.25)
                        .lineTo(px + sr, sy).lineTo(px + sr * 0.25, sy + sr * 0.25)
                        .lineTo(px, sy + sr).lineTo(px - sr * 0.25, sy + sr * 0.25)
                        .lineTo(px - sr, sy).lineTo(px - sr * 0.25, sy - sr * 0.25)
                        .lineTo(px, sy - sr).stroke(sec, 1.0, 0.6)
                }
            }
            7 -> {
                // 55: nebula-veil
                for (blob in 0 until 4) {
                    val bx = (h01(s, blob, 211) - 0.5) * r * 0.5
                    val by = (h01(s, blob, 223) - 0.5) * r * 0.4
                    val br = r * (0.2 + blob * 0.1)
                    val wob = h01(s, blob, 227) * 0.6
                    g.moveTo(bx + br, by)
                        .bezierCurveTo(bx + br, by - br * (0.6 + wob * 0.3), bx + br * 0.5, by - br, bx, by - br * (0.9 - wob * 0.2))
                        .bezierCurveTo(bx - br * 0.6, by - br * 0.8, bx - br, by - br * 0.3, bx - br * (0.85 + wob * 0.2), by + br * 0.2)
                        .bezierCurveTo(bx - br * 0.7, by + br * 0.7, bx - br * 0.2, by + br, bx + br * 0.3, by + br * (0.8 + wob * 0.2))
                        .bezierCurveTo(bx + br * 0.8, by + br * 0.6, bx + br, by + br * 0.4, bx + br, by)
                        .stroke(if (blob % 2 == 0) p else sec, 1.5, 0.35 - blob * 0.04)
                    if (blob < 2) g.fill(p, 0.05)
                }
                for (i in 0 until 10) {
                    g.circle((h01(s, i, 229) - 0.5) * r * 1.2, (h01(s, i, 233) - 0.5) * r, 1.2 + h01(s, i, 239) * 1.8)
                        .fill(p, 0.25 + h01(s, i, 241) * 0.3)
                }
            }
            8 -> {
                // 56: star-map
                for (gx in 0 until 5) {
                    for (gy in 0 until 4) {
                        val x = -r * 0.6 + gx * r * 0.3; val y = -r * 0.45 + gy * r * 0.3
                        g.moveTo(x - 3.0, y).lineTo(x + 3.0, y).stroke(p, 1.0, 0.18)
                        g.moveTo(x, y - 3.0).lineTo(x, y + 3.0).stroke(p, 1.0, 0.18)
                    }
                }
                var px = 0.0; var py = 0.0
                for (i in 0 until 6) {
                    val x = -r * 0.5 + h01(s, i, 251) * r; val y = -r * 0.4 + h01(s, i, 257) * r * 0.8
                    if (i > 0) g.moveTo(px, py).lineTo(x, y).stroke(sec, 1.5, 0.55)
                    g.circle(x, y, 3.0).fill(p, 0.8)
                    g.circle(x, y, 6.5).stroke(p, 1.0, 0.3)
                    px = x; py = y
                }
            }
            9 -> {
                // 57: lunar-tide
                val mx = r * 0.28 * dir; val my = -r * 0.34
                g.circle(mx, my, r * 0.16).fill(p, 0.2).stroke(p, 2.0, 0.6)
                g.arc(mx, my, r * 0.24, PI * 0.2, PI * 0.8).stroke(sec, 1.0, 0.35)
                for (row in 0 until 4) {
                    val y = r * (0.05 + row * 0.14)
                    val arcs = 6 - row
                    for (i in 0 until arcs) {
                        val x = -r * 0.62 + i * r * 0.24 + (row % 2) * r * 0.12
                        g.arc(x, y, r * 0.09, PI, TAU).stroke(if (row % 2 == 0) p else sec, if (row == 0) 2.0 else 1.0, 0.45 - row * 0.07)
                    }
                }
            }
        }
    }

    // --------------------------------------------------- Marine (58..67)

    private fun drawMarine(idx: Int, ctx: SonnetMgContext) {
        val g = ctx.target; val r = ctx.radius; val s = ctx.seed
        val p = ctx.primary; val sec = ctx.secondary
        val dir = if (ctx.mod(2) == 0) 1.0 else -1.0
        val bx = SonnetMgCore.resolveBleedX(ctx.width, r)

        when (idx) {
            0 -> {
                // 58: wave-scrolls
                for (row in 0 until 4) {
                    val y = -r * 0.3 + row * r * 0.22
                    val cr = r * 0.1; val step = cr * 2.1
                    val count = ceil((bx * 2.0) / step).toInt()
                    for (i in 0 until count) {
                        val x = -bx + i * step + (row % 2) * cr
                        g.arc(x, y, cr, PI, TAU).stroke(if ((i + row) % 3 == 0) sec else p, if (row == 1) 2.0 else 1.0, 0.42 - row * 0.06)
                    }
                }
                for (i in 0 until 6) {
                    g.circle((h01(s, i, 263) - 0.5) * bx * 1.4, -r * 0.55 + h01(s, i, 269) * r * 0.25, 1.6).fill(sec, 0.4)
                }
            }
            1 -> {
                // 59: nautilus
                val turns = 2.6; val stAng = h01(s, 0, 271) * TAU
                g.moveTo(cos(stAng) * r * 0.04, sin(stAng) * r * 0.04)
                for (i in 1..90) {
                    val t = i / 90.0; val ang = stAng + t * turns * TAU; val rr = r * (0.04 + t * 0.5)
                    g.lineTo(cos(ang) * rr, sin(ang) * rr * 0.94)
                }
                g.stroke(p, 2.5, 0.65)
                for (i in 1..8) {
                    val t = i / 9.0; val ang = stAng + t * turns * TAU; val rr = r * (0.04 + t * 0.5)
                    g.moveTo(cos(ang) * rr * 0.55, sin(ang) * rr * 0.52).lineTo(cos(ang) * rr, sin(ang) * rr * 0.94).stroke(sec, 1.0, 0.35)
                }
                g.circle(0.0, 0.0, r * 0.05).stroke(p, 1.5, 0.5)
            }
            2 -> {
                // 60: coral-branch
                val baseX = -dir * r * 0.12
                fun fork(x: Double, y: Double, ang: Double, len: Double, w: Double, depth: Int, limb: Int) {
                    val ex = x + cos(ang) * len; val ey = y + sin(ang) * len
                    g.moveTo(x, y).quadraticCurveTo(x + cos(ang + 0.3) * len * 0.5, y + sin(ang + 0.3) * len * 0.5, ex, ey)
                        .stroke(if (depth == 0) sec else p, w, 0.6 - depth * 0.12)
                    g.circle(ex, ey, w * 0.9).fill(sec, 0.5)
                    if (depth < 2) {
                        val sp = 0.55 + h01(s, limb, 277) * 0.3
                        fork(ex, ey, ang - sp, len * 0.62, max(1.0, w - 1.0), depth + 1, limb * 2 + 1)
                        fork(ex, ey, ang + sp * 0.8, len * 0.68, max(1.0, w - 1.0), depth + 1, limb * 2 + 2)
                    }
                }
                fork(baseX, r * 0.62, -PI * 0.5, r * 0.34, 3.0, 0, 0)
                for (i in 0 until 5) {
                    g.circle(baseX + (h01(s, i, 281) - 0.5) * r * 0.9, r * (0.3 + h01(s, i, 283) * 0.3), 1.8).fill(p, 0.35)
                }
            }
            3 -> {
                // 61: lighthouse-beam
                val tx = -r * 0.3 * dir; val baseY = r * 0.42
                g.moveTo(tx - r * 0.09, baseY).lineTo(tx - r * 0.05, baseY - r * 0.42)
                    .lineTo(tx + r * 0.05, baseY - r * 0.42).lineTo(tx + r * 0.09, baseY).stroke(p, 2.0, 0.6)
                g.rect(tx - r * 0.07, baseY - r * 0.52, r * 0.14, r * 0.1).stroke(p, 1.5, 0.55)
                g.circle(tx, baseY - r * 0.47, r * 0.025).fill(sec, 0.9)
                for (beam in 0 until 2) {
                    val sp = r * (0.1 + beam * 0.12)
                    g.moveTo(tx, baseY - r * 0.47).lineTo(tx + dir * r * 0.85, baseY - r * 0.47 - sp).stroke(sec, 1.5, 0.4 - beam * 0.1)
                    g.moveTo(tx, baseY - r * 0.47).lineTo(tx + dir * r * 0.85, baseY - r * 0.47 + sp).stroke(sec, 1.5, 0.4 - beam * 0.1)
                }
                for (i in 0 until 5) {
                    g.arc(-r * 0.6 + i * r * 0.3, r * 0.56, r * 0.1, PI, TAU).stroke(p, 1.0, 0.35)
                }
            }
            4 -> {
                // 62: compass-rose
                val roseR = r * 0.42
                for (i in 0 until 8) {
                    val ang = (i / 8.0) * TAU - PI * 0.5
                    val long = i % 2 == 0
                    val len = if (long) roseR else roseR * 0.55
                    val hw = if (long) 0.09 else 0.06
                    val tx = cos(ang) * len; val ty = sin(ang) * len
                    val lx = cos(ang + hw) * roseR * 0.16; val ly = sin(ang + hw) * roseR * 0.16
                    val rx = cos(ang - hw) * roseR * 0.16; val ry = sin(ang - hw) * roseR * 0.16
                    g.moveTo(lx, ly).lineTo(tx, ty).lineTo(rx, ry).stroke(if (long) p else sec, if (long) 2.0 else 1.0, if (long) 0.65 else 0.45)
                    if (long && i % 4 == 0) g.fill(p, 0.1)
                }
                g.circle(0.0, 0.0, roseR * 0.14).stroke(p, 1.5, 0.6)
                g.circle(0.0, 0.0, roseR * 0.05).fill(sec, 0.8)
                val arcStart = h01(s, 0, 293) * TAU
                for (i in 0..24) {
                    val ang = arcStart + (i / 24.0) * PI * 1.2
                    val inn = roseR * 1.12; val out = inn + if (i % 6 == 0) 10.0 else 5.0
                    g.moveTo(cos(ang) * inn, sin(ang) * inn).lineTo(cos(ang) * out, sin(ang) * out).stroke(p, 1.0, 0.4)
                }
            }
            5 -> {
                // 63: sail-regatta
                for (boat in 0 until 3) {
                    val sc = 1.0 - boat * 0.24
                    val bpx = (boat - 1) * r * 0.44 + (h01(s, boat, 307) - 0.5) * r * 0.08
                    val bpy = r * (0.28 - boat * 0.12)
                    val mh = r * 0.34 * sc
                    g.moveTo(bpx, bpy).lineTo(bpx, bpy - mh).stroke(p, 2.0, 0.6)
                    g.moveTo(bpx, bpy - mh).quadraticCurveTo(bpx + r * 0.2 * sc, bpy - mh * 0.55, bpx, bpy - mh * 0.08)
                        .stroke(if (boat == 1) sec else p, 1.5, 0.55)
                    g.moveTo(bpx, bpy - mh * 0.92).lineTo(bpx - r * 0.13 * sc, bpy - mh * 0.1).lineTo(bpx, bpy - mh * 0.1).stroke(p, 1.0, 0.4)
                    g.moveTo(bpx - r * 0.15 * sc, bpy).quadraticCurveTo(bpx, bpy + r * 0.07 * sc, bpx + r * 0.15 * sc, bpy).stroke(p, 2.0, 0.55)
                }
                for (i in 0 until 7) {
                    val x = -r * 0.66 + i * r * 0.22; val y = r * (0.42 + (i % 2) * 0.05)
                    g.moveTo(x, y).lineTo(x + r * 0.1, y).stroke(sec, 1.0, 0.35)
                }
            }
            6 -> {
                // 64: bubble-rise
                for (col in 0 until 3) {
                    val x = (col - 1) * r * 0.34 + (h01(s, col, 311) - 0.5) * r * 0.12
                    val count = 5 + col
                    for (i in 0 until count) {
                        val t = i.toDouble() / count
                        val y = r * 0.55 - t * r * 1.05
                        val wob = (h01(s, col * 10 + i, 313) - 0.5) * r * 0.08
                        val br = r * (0.02 + t * 0.055)
                        g.circle(x + wob, y, br).stroke(if (i % 3 == 0) sec else p, 1.0, 0.35 + t * 0.35)
                        if (br > r * 0.05) g.arc(x + wob, y, br * 0.55, PI * 1.1, PI * 1.6).stroke(sec, 1.0, 0.5)
                    }
                }
            }
            7 -> {
                // 65: tide-pools
                for (pool in 0 until 4) {
                    val px = (h01(s, pool, 317) - 0.5) * r * 0.7
                    val py = (h01(s, pool, 331) - 0.2) * r * 0.5
                    val pr = r * (0.16 + h01(s, pool, 337) * 0.12)
                    g.moveTo(px + pr, py)
                        .bezierCurveTo(px + pr, py - pr * 0.7, px + pr * 0.4, py - pr, px, py - pr * 0.9)
                        .bezierCurveTo(px - pr * 0.7, py - pr * 0.8, px - pr, py - pr * 0.2, px - pr * 0.9, py + pr * 0.3)
                        .bezierCurveTo(px - pr * 0.6, py + pr * 0.8, px + pr * 0.2, py + pr, px + pr * 0.6, py + pr * 0.7)
                        .bezierCurveTo(px + pr * 0.95, py + pr * 0.5, px + pr, py + pr * 0.3, px + pr, py)
                        .stroke(if (pool % 2 == 0) p else sec, 1.5, 0.45)
                    for (peb in 0 until 3) {
                        g.circle(
                            px + (h01(s, pool * 4 + peb, 347) - 0.5) * pr,
                            py + (h01(s, pool * 4 + peb, 349) - 0.5) * pr * 0.7,
                            1.6 + peb,
                        ).fill(sec, 0.45)
                    }
                }
            }
            8 -> {
                // 66: seaweed-sway
                for (blade in 0 until 6) {
                    val x = -r * 0.55 + blade * r * 0.22 + (h01(s, blade, 353) - 0.5) * r * 0.06
                    val bh = r * (0.4 + h01(s, blade, 359) * 0.3)
                    val sway = (if (blade % 2 == 0) 1.0 else -1.0) * r * 0.12
                    g.moveTo(x, r * 0.62)
                        .bezierCurveTo(x + sway, r * 0.62 - bh * 0.4, x - sway, r * 0.62 - bh * 0.7, x + sway * 0.5, r * 0.62 - bh)
                        .stroke(if (blade % 2 == 0) p else sec, 2.0, 0.5 - blade * 0.03)
                    g.circle(x + sway * 0.5, r * 0.62 - bh, 2.0).fill(sec, 0.5)
                }
                for (i in 0 until 6) {
                    g.circle((h01(s, i, 367) - 0.5) * r * 1.1, -r * 0.5 + h01(s, i, 373) * r * 0.5, 1.4 + h01(s, i, 379) * 1.6)
                        .stroke(p, 1.0, 0.35)
                }
            }
            9 -> {
                // 67: deep-current
                for (line in 0 until 5) {
                    val y = -r * 0.4 + line * r * 0.2
                    val lift = (if (line % 2 == 0) 1.0 else -1.0) * r * 0.06
                    g.moveTo(-bx, y).bezierCurveTo(-r * 0.3, y + lift, r * 0.3, y - lift, bx, y)
                        .stroke(if (line == 2) sec else p, if (line == 2) 2.0 else 1.0, 0.32 + (line % 3) * 0.07)
                }
                for (i in 0 until 6) {
                    val x = (h01(s, i, 383) - 0.5) * r * 1.2
                    val y = -r * 0.3 + h01(s, i, 389) * r * 0.6
                    val sz = 5.0 + h01(s, i, 397) * 4.0
                    val flip = if (i % 2 == 0) 1.0 else -1.0
                    g.moveTo(x - sz * flip, y - sz * 0.5).lineTo(x, y).lineTo(x - sz * flip, y + sz * 0.5).stroke(sec, 1.5, 0.55)
                }
            }
        }
    }

    // --------------------------------------------------- Music (68..75)

    private fun drawMusic(idx: Int, ctx: SonnetMgContext) {
        val g = ctx.target; val r = ctx.radius; val s = ctx.seed
        val p = ctx.primary; val sec = ctx.secondary
        val bx = SonnetMgCore.resolveBleedX(ctx.width, r)

        when (idx) {
            0 -> {
                // 68: sound-wave
                for (mirror in intArrayOf(-1, 1)) {
                    g.moveTo(-bx, 0.0)
                    for (i in 1..72) {
                        val t = i / 72.0
                        val env = sin(t * PI) * (0.4 + 0.6 * h01(s, (t * 12.0).roundToInt(), 401))
                        g.lineTo(-bx + t * bx * 2.0, mirror * sin(t * TAU * 5.0 + s * 0.13) * r * 0.22 * env)
                    }
                    g.stroke(if (mirror < 0) p else sec, if (mirror < 0) 2.0 else 1.0, 0.55)
                }
                g.moveTo(-bx, 0.0).lineTo(bx, 0.0).stroke(p, 1.0, 0.18)
            }
            1 -> {
                // 69: vinyl-grooves
                for (gr in 0 until 7) {
                    val rr = r * (0.2 + gr * 0.08)
                    val gapAt = h01(s, gr, 409) * TAU
                    g.arc(0.0, 0.0, rr, gapAt, gapAt + TAU * 0.86)
                        .stroke(if (gr % 3 == 0) sec else p, if (gr % 3 == 0) 2.0 else 1.0, 0.3 + gr * 0.05)
                }
                g.circle(0.0, 0.0, r * 0.12).stroke(p, 2.0, 0.6)
                g.circle(0.0, 0.0, r * 0.03).fill(sec, 0.8)
                val px = r * 0.62; val py = -r * 0.52
                g.circle(px, py, r * 0.035).stroke(p, 2.0, 0.6)
                g.moveTo(px, py).lineTo(r * 0.18, -r * 0.1).stroke(p, 3.0, 0.5)
                g.circle(r * 0.18, -r * 0.1, 3.0).fill(sec, 0.8)
            }
            2 -> {
                // 70: equalizer-bloom
                val bars = 17
                for (i in 0 until bars) {
                    val t = i.toDouble() / (bars - 1)
                    val x = -r * 0.66 + t * r * 1.32
                    val arcY = r * 0.5 - sin(t * PI) * r * 0.12
                    val h = r * (0.08 + sin(t * PI) * 0.3 * (0.5 + h01(s, i, 419) * 0.8))
                    g.moveTo(x, arcY).lineTo(x, arcY - h).stroke(if (i % 4 == 0) sec else p, 3.0, 0.5 + sin(t * PI) * 0.25)
                    g.circle(x, arcY - h - 4.0, 1.6).fill(sec, 0.55)
                }
            }
            3 -> {
                // 71: note-arc
                val hr = r * 0.045
                val px = DoubleArray(5); val py = DoubleArray(5)
                for (i in 0 until 5) {
                    val t = i / 4.0
                    px[i] = -r * 0.55 + t * r * 1.1
                    py[i] = r * 0.22 - sin(t * PI * 0.9) * r * 0.34
                    val col = if (i == 2) sec else p
                    g.circle(px[i], py[i], hr).fill(col, 0.8)
                    g.moveTo(px[i] + hr, py[i]).lineTo(px[i] + hr, py[i] - r * 0.16).stroke(col, 2.0, 0.65)
                }
                g.moveTo(px[0] + hr, py[0] - r * 0.16)
                for (i in 1 until 5) g.lineTo(px[i] + hr, py[i] - r * 0.16)
                g.lineTo(px[4] + r * 0.12, py[4] - r * 0.13).stroke(p, 3.0, 0.5)
                g.moveTo(px[0] + hr, py[0] - r * 0.16)
                    .quadraticCurveTo(px[0] + r * 0.1, py[0] - r * 0.1, px[0] + r * 0.06, py[0] - r * 0.02)
                    .stroke(sec, 1.5, 0.5)
            }
            4 -> {
                // 72: tuning-fork
                val fx = (if (ctx.mod(2) == 0) -1.0 else 1.0) * r * 0.08
                val topY = -r * 0.4; val half = r * 0.05 + r * 0.05; val uY = r * 0.02
                g.moveTo(fx - half, topY).lineTo(fx - half, uY).stroke(p, 2.5, 0.65)
                g.moveTo(fx + half, topY).lineTo(fx + half, uY).stroke(p, 2.5, 0.65)
                g.arc(fx, uY, half, 0.0, PI).stroke(p, 2.5, 0.65)
                g.moveTo(fx, uY + half).lineTo(fx, r * 0.42).stroke(p, 3.0, 0.6)
                g.circle(fx, r * 0.46, r * 0.035).stroke(sec, 2.0, 0.6)
                for (side in intArrayOf(-1, 1)) {
                    for (ring in 0 until 3) {
                        val rr = r * (0.14 + ring * 0.1)
                        val cx = fx + side * r * 0.06; val cy = topY + r * 0.1
                        g.arc(cx, cy, rr, if (side < 0) PI * 0.6 else -PI * 0.4, if (side < 0) PI * 1.4 else PI * 0.4)
                            .stroke(if (ring == 1) sec else p, 1.5, 0.42 - ring * 0.1)
                    }
                }
            }
            5 -> {
                // 73: piano-ribbon
                g.moveTo(-bx, r * 0.18).bezierCurveTo(-r * 0.3, -r * 0.05, r * 0.3, r * 0.3, bx, r * 0.05).stroke(p, 1.0, 0.25)
                for (i in 0 until 12) {
                    val t = i / 11.0
                    val x = -r * 0.6 + t * r * 1.2
                    val baseY = r * 0.18 + sin(t * PI) * -r * 0.1 + t * -r * 0.06
                    val black = (i % 12) in BLACK_KEYS
                    val len = r * (if (black) 0.14 else 0.24)
                    g.moveTo(x, baseY).lineTo(x, baseY - len).stroke(if (black) sec else p, if (black) 4.0 else 3.0, if (black) 0.7 else 0.45)
                }
            }
            6 -> {
                // 74: metronome
                val baseY = r * 0.4; val topY = -r * 0.36
                g.moveTo(-r * 0.2, baseY).lineTo(-r * 0.06, topY).stroke(p, 2.0, 0.6)
                g.moveTo(r * 0.2, baseY).lineTo(r * 0.06, topY).stroke(p, 2.0, 0.6)
                g.moveTo(-r * 0.06, topY).lineTo(r * 0.06, topY).stroke(p, 2.0, 0.6)
                val tilt = (h01(s, 0, 431) - 0.5) * 0.9
                val pivY = r * 0.16
                val tipX = sin(tilt) * r * 0.5; val tipY = pivY - cos(tilt) * r * 0.5
                g.circle(0.0, pivY, r * 0.03).fill(sec, 0.85)
                g.moveTo(0.0, pivY).lineTo(tipX, tipY).stroke(sec, 2.0, 0.7)
                g.rect(tipX - 4.0, tipY - 4.0, 8.0, 8.0).fill(sec, 0.7)
                for (i in 0 until 3) {
                    g.arc(0.0, pivY, r * (0.24 + i * 0.12), -PI * 0.5 - 0.5 - i * 0.1, -PI * 0.5 + 0.5 + i * 0.1)
                        .stroke(p, 1.0, 0.3 - i * 0.06)
                }
            }
            7 -> {
                // 75: staff-wave
                for (line in 0 until 5) {
                    val y0 = -r * 0.16 + line * r * 0.08
                    val lift = (if (line % 2 == 0) 1.0 else -1.0) * r * 0.05
                    g.moveTo(-bx, y0).bezierCurveTo(-r * 0.3, y0 + lift, r * 0.3, y0 - lift, bx, y0)
                        .stroke(p, 1.0, 0.3 + if (line == 2) 0.15 else 0.0)
                }
                for (i in 0 until 4) {
                    val x = -r * 0.45 + i * r * 0.3 + (h01(s, i, 439) - 0.5) * r * 0.08
                    val y = -r * 0.16 + floor(h01(s, i, 443) * 5.0) * r * 0.08
                    val col = if (i % 2 == 0) sec else p
                    g.circle(x, y, r * 0.032).fill(col, 0.85)
                    g.moveTo(x + r * 0.032, y).lineTo(x + r * 0.032, y - r * 0.14).stroke(col, 1.5, 0.6)
                }
            }
        }
    }

    // --------------------------------------------------- Craft (76..85)

    private fun drawCraft(idx: Int, ctx: SonnetMgContext) {
        val g = ctx.target; val r = ctx.radius; val s = ctx.seed
        val p = ctx.primary; val sec = ctx.secondary
        val dir = if (ctx.mod(2) == 0) 1.0 else -1.0

        when (idx) {
            0 -> {
                // 76: origami-crane
                val sz = r * 0.34
                g.moveTo(0.0, -sz * 0.3).lineTo(dir * sz * 0.5, 0.0).lineTo(0.0, sz * 0.35).lineTo(-dir * sz * 0.5, 0.0).lineTo(0.0, -sz * 0.3).stroke(p, 2.0, 0.6)
                g.moveTo(0.0, -sz * 0.3).lineTo(-dir * sz * 0.15, -sz * 0.95).lineTo(dir * sz * 0.28, -sz * 0.1).stroke(p, 1.5, 0.5)
                g.moveTo(0.0, -sz * 0.3).lineTo(-dir * sz * 0.15, -sz * 0.95).lineTo(-dir * sz * 0.42, sz * 0.02).fill(p, 0.07)
                g.moveTo(dir * sz * 0.5, 0.0).lineTo(dir * sz * 0.78, -sz * 0.62).lineTo(dir * sz * 0.98, -sz * 0.5).stroke(sec, 1.5, 0.6)
                g.moveTo(-dir * sz * 0.5, 0.0).lineTo(-dir * sz * 0.85, -sz * 0.5).stroke(p, 1.5, 0.5)
                g.moveTo(0.0, -sz * 0.3).lineTo(0.0, sz * 0.35).stroke(sec, 1.0, 0.3)
                g.moveTo(-dir * sz * 0.5, 0.0).lineTo(dir * sz * 0.5, 0.0).stroke(sec, 1.0, 0.3)
            }
            1 -> {
                // 77: paper-plane-trail
                val px = r * 0.4 * dir; val py = -r * 0.28; val sz = r * 0.16
                g.moveTo(px + dir * sz, py).lineTo(px - dir * sz * 0.8, py - sz * 0.55).lineTo(px - dir * sz * 0.35, py).lineTo(px + dir * sz, py).stroke(p, 2.0, 0.65)
                g.moveTo(px + dir * sz, py).lineTo(px - dir * sz * 0.35, py).lineTo(px - dir * sz * 0.8, py + sz * 0.4).stroke(sec, 1.5, 0.5)
                for (seg in 0 until 3) {
                    val st = PI * (0.1 + seg * 0.55)
                    g.arc(px - dir * r * 0.35, py + r * 0.3, r * (0.34 + seg * 0.06), st, st + PI * 0.4)
                        .stroke(if (seg == 1) sec else p, 1.5, 0.45 - seg * 0.08)
                }
            }
            2 -> {
                // 78: weave-band
                val bandY = doubleArrayOf(-r * 0.12, r * 0.12)
                for (row in 0 until 2) {
                    val y = bandY[row]; val col = if (row == 0) p else sec
                    for (i in 0 until 7) {
                        val x0 = -r * 0.63 + i * r * 0.18
                        if ((i + row) % 2 == 0) {
                            g.moveTo(x0 + r * 0.02, y).lineTo(x0 + r * 0.16, y).stroke(col, 5.0, 0.4)
                        } else {
                            g.moveTo(x0 - r * 0.05, y).lineTo(x0 + r * 0.02, y).stroke(col, 5.0, 0.4)
                            g.moveTo(x0 + r * 0.16, y).lineTo(x0 + r * 0.23, y).stroke(col, 5.0, 0.4)
                        }
                    }
                }
                for (i in 0 until 7) {
                    val x = -r * 0.54 + i * r * 0.18
                    val overRow = i % 2; val y = bandY[overRow]
                    g.moveTo(x, y - r * 0.05).lineTo(x, y + r * 0.05).stroke(p, 6.0, 0.6)
                    val uy = bandY[1 - overRow]
                    g.moveTo(x, uy - r * 0.03).lineTo(x, uy + r * 0.03).stroke(sec, 2.0, 0.3)
                }
            }
            3 -> {
                // 79: knot-loop
                val sz = r * 0.34
                g.moveTo(0.0, 0.0).bezierCurveTo(-sz * 0.9, -sz * 0.9, -sz * 1.5, -sz * 0.2, -sz * 0.8, sz * 0.28).stroke(p, 3.0, 0.6)
                g.moveTo(-sz * 0.62, sz * 0.34).bezierCurveTo(-sz * 0.3, sz * 0.44, -sz * 0.12, sz * 0.2, 0.0, 0.0).stroke(p, 3.0, 0.6)
                g.moveTo(sz * 0.12, -sz * 0.08).bezierCurveTo(sz * 0.6, -sz * 0.6, sz * 1.4, -sz * 0.3, sz * 0.9, sz * 0.2).stroke(sec, 3.0, 0.6)
                g.moveTo(sz * 0.72, sz * 0.26).bezierCurveTo(sz * 0.4, sz * 0.4, sz * 0.05, sz * 0.14, -sz * 0.06, sz * 0.04).stroke(sec, 3.0, 0.6)
                g.moveTo(0.0, 0.0).bezierCurveTo(-sz * 0.2, sz * 0.5, -sz * 0.4, sz * 0.8, -sz * 0.3, sz * 1.1).stroke(p, 2.0, 0.4)
                g.moveTo(sz * 0.06, -sz * 0.02).bezierCurveTo(sz * 0.3, -sz * 0.5, sz * 0.5, -sz * 0.8, sz * 0.42, -sz * 1.05).stroke(sec, 2.0, 0.4)
            }
            4 -> {
                // 80: stitch-sampler
                for (row in 0 until 4) {
                    val y = -r * 0.36 + row * r * 0.24
                    val countD = 7.0 - abs(row - 1.5)
                    val count = ceil(countD).toInt()
                    for (i in 0 until count) {
                        val x = (i - (countD - 1.0) * 0.5) * r * 0.16 + (row % 2) * r * 0.08
                        val fade = 1.0 - abs(i - (countD - 1.0) * 0.5) / (countD * 0.5 + 0.5)
                        val sz = 4.0 + (row % 2)
                        val col = if ((i + row) % 3 == 0) sec else p
                        val al = 0.25 + fade * 0.4
                        g.moveTo(x - sz, y - sz).lineTo(x + sz, y + sz).stroke(col, 1.5, al)
                        g.moveTo(x + sz, y - sz).lineTo(x - sz, y + sz).stroke(col, 1.5, al)
                    }
                }
            }
            5 -> {
                // 81: folded-fan
                val pivY = r * 0.42; val ribs = 11; val sp = PI * 0.9
                for (i in 0 until ribs) {
                    val t = i.toDouble() / (ribs - 1)
                    val ang = -PI * 0.5 - sp * 0.5 + t * sp
                    val len = r * (0.5 + sin(t * PI) * 0.12)
                    g.moveTo(0.0, pivY).lineTo(cos(ang) * len, pivY + sin(ang) * len)
                        .stroke(if (i % 2 == 0) p else sec, if (i == 5) 2.5 else 1.5, 0.5)
                }
                g.arc(0.0, pivY, r * 0.5, -PI * 0.5 - sp * 0.5, -PI * 0.5 + sp * 0.5).stroke(p, 2.0, 0.45)
                g.arc(0.0, pivY, r * 0.58, -PI * 0.5 - sp * 0.5 + 0.06, -PI * 0.5 + sp * 0.5 - 0.06).stroke(sec, 1.0, 0.3)
                g.circle(0.0, pivY, r * 0.03).fill(sec, 0.8)
            }
            6 -> {
                // 82: ribbon-curl
                val cx = r * 0.15 * dir; val st = h01(s, 0, 449) * TAU
                for (echo in 0..1) {
                    val off = echo * r * 0.035
                    g.moveTo(cx + cos(st) * r * 0.06, -r * 0.1 + sin(st) * r * 0.06 + off)
                    for (i in 1..64) {
                        val t = i / 64.0; val ang = st + t * TAU * 2.4; val rr = r * (0.06 + t * 0.42)
                        g.lineTo(cx + cos(ang) * rr, -r * 0.1 + sin(ang) * rr * 0.8 + off)
                    }
                    g.stroke(if (echo == 0) p else sec, if (echo == 0) 3.0 else 1.0, if (echo == 0) 0.55 else 0.3)
                }
                val ea = st + TAU * 2.4
                val ex = cx + cos(ea) * r * 0.48; val ey = -r * 0.1 + sin(ea) * r * 0.38
                g.moveTo(ex, ey).quadraticCurveTo(ex + r * 0.1, ey - r * 0.12, ex + r * 0.16, ey - r * 0.04).stroke(p, 2.0, 0.5)
            }
            7 -> {
                // 83: patchwork-trio
                val cfgs = arrayOf(
                    doubleArrayOf(-r * 0.22, -r * 0.05, r * 0.3, 1.0),
                    doubleArrayOf(r * 0.18, -r * 0.12, r * 0.24, 0.0),
                    doubleArrayOf(r * 0.05, r * 0.2, r * 0.2, 1.0),
                )
                cfgs.forEachIndexed { ci, c ->
                    val x = c[0]; val y = c[1]; val sz = c[2]; val up = c[3] > 0.5
                    val topY = if (up) y - sz * 0.6 else y
                    val baseY = if (up) y + sz * 0.4 else y + sz
                    g.moveTo(x, topY).lineTo(x + sz * 0.55, baseY).lineTo(x - sz * 0.55, baseY).lineTo(x, topY)
                        .stroke(if (ci == 1) sec else p, 2.0, 0.55)
                    for (st in 1..3) {
                        val t = st / 4.0; val sy = topY + (baseY - topY) * t
                        val half = sz * 0.55 * (if (up) t else 1.0 - t)
                        g.moveTo(x - half, sy).lineTo(x + half, sy).stroke(if (ci == 1) p else sec, 1.0, 0.35)
                    }
                }
            }
            8 -> {
                // 84: dreamcatcher
                val ringR = r * 0.32; val cy = -r * 0.12
                g.circle(0.0, cy, ringR).stroke(p, 2.0, 0.6)
                val hx = r * 0.05; val hy = cy - r * 0.03
                for (i in 0 until 8) {
                    val ang = (i / 8.0) * TAU + 0.2
                    g.moveTo(cos(ang) * ringR * 0.92, cy + sin(ang) * ringR * 0.92).lineTo(hx, hy)
                        .stroke(if (i % 2 == 0) p else sec, 1.0, 0.4)
                }
                g.circle(hx, hy, r * 0.035).stroke(sec, 1.5, 0.6)
                for (i in -1..1) {
                    val sx = i * ringR * 0.55
                    val topY = cy + sqrt(max(0.0, ringR * ringR - sx * sx))
                    val len = r * (0.22 + (1 - abs(i)) * 0.12 + h01(s, i + 1, 457) * 0.06)
                    g.moveTo(sx, topY).lineTo(sx, topY + len).stroke(p, 1.0, 0.45)
                    val fy = topY + len
                    g.moveTo(sx, fy).lineTo(sx, fy + r * 0.12).stroke(sec, 1.5, 0.55)
                    for (b in 1..3) {
                        val by = fy + b * r * 0.03; val bl = r * 0.04 * (1.0 - b * 0.18)
                        g.moveTo(sx, by).lineTo(sx - bl, by + r * 0.02).stroke(sec, 1.0, 0.4)
                        g.moveTo(sx, by).lineTo(sx + bl, by + r * 0.02).stroke(sec, 1.0, 0.4)
                    }
                }
            }
            9 -> {
                // 85: tassel-drop
                val barY = -r * 0.4
                g.moveTo(-r * 0.3, barY).lineTo(r * 0.3, barY).stroke(p, 2.0, 0.4)
                for (i in 0 until 7) {
                    val x = -r * 0.27 + i * r * 0.09
                    val len = r * (0.3 + h01(s, i, 461) * 0.35)
                    val sway = (h01(s, i, 463) - 0.5) * r * 0.08
                    g.moveTo(x, barY).quadraticCurveTo(x + sway, barY + len * 0.6, x + sway * 0.6, barY + len)
                        .stroke(if (i % 2 == 0) p else sec, 1.5, 0.45)
                    g.circle(x + sway * 0.6, barY + len + 3.0, 2.5).fill(if (i % 3 == 0) sec else p, 0.6)
                }
            }
        }
    }

    // --------------------------------------------------- Kinetic (86..99)

    private fun drawKinetic(idx: Int, ctx: SonnetMgContext) {
        val g = ctx.target; val r = ctx.radius; val s = ctx.seed
        val p = ctx.primary; val sec = ctx.secondary
        val dir = if (ctx.mod(2) == 0) 1.0 else -1.0
        val bx = SonnetMgCore.resolveBleedX(ctx.width, r)

        when (idx) {
            0 -> {
                // 86: pendulum-wave
                val pivY = -r * 0.42
                for (i in 0 until 9) {
                    val x = -r * 0.5 + (i / 8.0) * r
                    val len = r * (0.4 + i * 0.035)
                    val swing = sin(i * 0.9 + s * 0.07) * 0.35
                    val bpx = x + sin(swing) * len; val bpy = pivY + cos(swing) * len
                    g.moveTo(x, pivY).lineTo(bpx, bpy).stroke(p, 1.0, 0.4)
                    g.circle(bpx, bpy, 3.5 + (i % 3)).fill(if (i % 2 == 0) sec else p, 0.7)
                }
                g.moveTo(-r * 0.58, pivY).lineTo(r * 0.58, pivY).stroke(p, 2.0, 0.35)
            }
            1 -> {
                // 87: domino-arc
                val arcR = r * 0.55; val dw = r * 0.035; val dh = r * 0.14
                for (i in 0 until 10) {
                    val t = i / 9.0
                    val ang = PI * 1.15 + t * PI * 0.7
                    val dpx = cos(ang) * arcR; val dpy = sin(ang) * arcR + r * 0.5
                    val tilt = t * 1.1 * dir
                    val cs = cos(tilt); val sn = sin(tilt)
                    fun cx(lx: Double, ly: Double) = dpx + lx * cs - ly * sn
                    fun cy(lx: Double, ly: Double) = dpy + lx * sn + ly * cs
                    g.moveTo(cx(-dw, 0.0), cy(-dw, 0.0))
                        .lineTo(cx(dw, 0.0), cy(dw, 0.0))
                        .lineTo(cx(dw, -dh * 2.0), cy(dw, -dh * 2.0))
                        .lineTo(cx(-dw, -dh * 2.0), cy(-dw, -dh * 2.0))
                        .lineTo(cx(-dw, 0.0), cy(-dw, 0.0))
                        .stroke(if (i % 3 == 0) sec else p, 1.5, 0.55)
                }
            }
            2 -> {
                // 88: gear-cluster
                val gears = arrayOf(
                    doubleArrayOf(0.0, 0.0, r * 0.26, 10.0),
                    doubleArrayOf(r * 0.42, -r * 0.2, r * 0.16, 8.0),
                    doubleArrayOf(-r * 0.4, r * 0.22, r * 0.13, 7.0),
                )
                gears.forEachIndexed { gi, gr ->
                    val gx = gr[0]; val gy = gr[1]; val rad = gr[2]; val teeth = gr[3].toInt()
                    val col = if (gi == 1) sec else p
                    g.circle(gx, gy, rad).stroke(col, 2.0, 0.55)
                    g.circle(gx, gy, rad * 0.3).stroke(col, 1.5, 0.45)
                    val off = h01(s, gi, 467) * TAU
                    for (t in 0 until teeth) {
                        val ang = off + (t.toDouble() / teeth) * TAU
                        g.moveTo(gx + cos(ang) * rad, gy + sin(ang) * rad)
                            .lineTo(gx + cos(ang) * rad * 1.18, gy + sin(ang) * rad * 1.18).stroke(col, 3.0, 0.5)
                    }
                }
            }
            3 -> {
                // 89: circuit-delta
                for (lane in 0 until 4) {
                    val y = -r * 0.36 + lane * r * 0.24
                    val bendX = -r * 0.3 + h01(s, lane, 479) * r * 0.6
                    val drop = (if (lane % 2 == 0) 1.0 else -1.0) * r * 0.08
                    g.moveTo(-bx, y).lineTo(bendX - abs(drop), y).lineTo(bendX, y + drop).lineTo(bx, y + drop)
                        .stroke(if (lane == 1) sec else p, 1.5, 0.45)
                    g.circle(bendX, y + drop, 3.0).fill(sec, 0.7)
                    g.circle(-bx * 0.55, y, 2.5).stroke(p, 1.0, 0.5)
                }
            }
            4 -> {
                // 90: signal-tower
                val baseY = r * 0.45; val topY = -r * 0.3
                g.moveTo(-r * 0.12, baseY).lineTo(0.0, topY).lineTo(r * 0.12, baseY).stroke(p, 2.0, 0.6)
                for (b in 1..3) {
                    val y = baseY - (baseY - topY) * (b / 4.0)
                    val half = r * 0.12 * (1.0 - b / 4.5)
                    g.moveTo(-half, y).lineTo(half, y - r * 0.06).stroke(p, 1.0, 0.4)
                }
                g.circle(0.0, topY, r * 0.03).fill(sec, 0.9)
                for (side in intArrayOf(-1, 1)) {
                    for (ring in 0 until 3) {
                        val rr = r * (0.12 + ring * 0.13)
                        g.arc(0.0, topY, rr, if (side < 0) PI * 0.75 else -PI * 0.25, if (side < 0) PI * 1.25 else PI * 0.25)
                            .stroke(if (ring == 1) sec else p, 1.5, 0.45 - ring * 0.1)
                    }
                }
            }
            5 -> {
                // 91: spiral-stair
                val stAng = h01(s, 0, 487) * TAU
                val tread = r * 0.09
                for (i in 0 until 12) {
                    val ang = stAng + i * 0.42
                    val rr = r * (0.14 + i * 0.04)
                    val x = cos(ang) * rr; val y = r * 0.4 - i * r * 0.055
                    val tx = x + cos(ang) * tread; val ty = y + sin(ang) * tread * 0.4
                    g.moveTo(x, y).lineTo(tx, ty).stroke(if (i % 3 == 0) sec else p, 2.0, 0.55)
                    g.moveTo(tx, ty).lineTo(tx, ty - r * 0.055).stroke(p, 1.0, 0.35)
                }
                g.moveTo(0.0, r * 0.45).lineTo(0.0, -r * 0.35).stroke(p, 2.0, 0.3)
            }
            6 -> {
                // 92: waterfall-lines
                for (i in 0 until 9) {
                    val x = -r * 0.5 + (i / 8.0) * r + (h01(s, i, 491) - 0.5) * r * 0.05
                    val topY = -r * 0.6 + h01(s, i, 499) * r * 0.15
                    val len = r * (0.55 + h01(s, i, 503) * 0.35)
                    g.moveTo(x, topY).lineTo(x, topY + len)
                        .stroke(if (i % 3 == 0) sec else p, if (i % 3 == 0) 2.0 else 1.0, 0.4 + (i % 3) * 0.08)
                }
                for (i in 0 until 5) {
                    g.arc(-r * 0.4 + i * r * 0.2, r * 0.5, r * 0.07, PI, TAU).stroke(sec, 1.0, 0.4)
                }
            }
            7 -> {
                // 93: pinwheel
                val hubR = r * 0.05; val baseOff = h01(s, 0, 509) * 0.5; val tipR = r * 0.5
                for (blade in 0 until 4) {
                    val ang = (blade / 4.0) * TAU + baseOff
                    val tx = cos(ang) * tipR; val ty = sin(ang) * tipR
                    val ea = ang + 0.7; val col = if (blade % 2 == 0) p else sec
                    g.moveTo(cos(ang) * hubR, sin(ang) * hubR).quadraticCurveTo(cos(ea) * tipR * 0.55, sin(ea) * tipR * 0.55, tx, ty).stroke(col, 2.0, 0.55)
                    g.moveTo(tx, ty).lineTo(cos(ang + 0.45) * tipR * 0.62, sin(ang + 0.45) * tipR * 0.62).stroke(col, 1.5, 0.4)
                }
                g.circle(0.0, 0.0, hubR).fill(sec, 0.8)
                g.circle(0.0, 0.0, r * 0.56).stroke(p, 1.0, 0.15)
            }
            8 -> {
                // 94: ripple-drop
                val dx = (h01(s, 0, 521) - 0.5) * r * 0.2
                g.moveTo(dx, -r * 0.52)
                    .bezierCurveTo(dx + r * 0.07, -r * 0.36, dx + r * 0.06, -r * 0.3, dx, -r * 0.27)
                    .bezierCurveTo(dx - r * 0.06, -r * 0.3, dx - r * 0.07, -r * 0.36, dx, -r * 0.52)
                    .stroke(sec, 2.0, 0.65)
                for (ring in 0 until 4) {
                    val rr = r * (0.14 + ring * 0.13)
                    val gapAt = h01(s, ring, 523) * TAU
                    g.arc(dx, r * 0.25, rr, gapAt, gapAt + TAU * 0.72)
                        .stroke(if (ring % 2 == 0) p else sec, if (ring == 0) 2.0 else 1.0, 0.5 - ring * 0.09)
                }
                g.moveTo(dx - r * 0.05, r * 0.2).lineTo(dx - r * 0.02, r * 0.12).stroke(p, 1.5, 0.5)
                g.moveTo(dx + r * 0.05, r * 0.2).lineTo(dx + r * 0.02, r * 0.12).stroke(p, 1.5, 0.5)
            }
            9 -> {
                // 95: suspension-bridge
                val deckY = r * 0.3; val tx = r * 0.34; val tt = -r * 0.28
                g.moveTo(-bx, deckY).lineTo(bx, deckY).stroke(p, 2.0, 0.5)
                for (side in intArrayOf(-1, 1)) {
                    val x = side * tx
                    g.moveTo(x - r * 0.03, deckY).lineTo(x - r * 0.03, tt).stroke(p, 2.0, 0.55)
                    g.moveTo(x + r * 0.03, deckY).lineTo(x + r * 0.03, tt).stroke(p, 2.0, 0.55)
                    g.moveTo(x - r * 0.04, tt + r * 0.08).lineTo(x + r * 0.04, tt + r * 0.08).stroke(sec, 1.5, 0.45)
                }
                g.moveTo(-bx, deckY - r * 0.1).quadraticCurveTo(-tx, tt - r * 0.06, -tx, tt).stroke(sec, 1.5, 0.5)
                g.moveTo(-tx, tt).quadraticCurveTo(0.0, deckY - r * 0.04, tx, tt).stroke(sec, 1.5, 0.5)
                g.moveTo(tx, tt).quadraticCurveTo(bx, deckY - r * 0.1, bx, deckY - r * 0.06).stroke(sec, 1.5, 0.5)
                for (i in 1 until 7) {
                    val t = i / 7.0; val x = -tx + t * tx * 2.0
                    val mt = 1.0 - t
                    val cy = mt * mt * tt + 2.0 * mt * t * (deckY - r * 0.04) + t * t * tt
                    g.moveTo(x, cy).lineTo(x, deckY).stroke(p, 1.0, 0.35)
                }
            }
            10 -> {
                // 96: field-lines
                val pg = r * 0.2
                for (loop in 0 until 4) {
                    val bulge = r * (0.2 + loop * 0.16)
                    for (mirror in intArrayOf(-1, 1)) {
                        g.moveTo(0.0, -pg)
                            .bezierCurveTo(mirror * bulge, -pg - r * 0.1, mirror * bulge, pg + r * 0.1, 0.0, pg)
                            .stroke(if (loop % 2 == 0) p else sec, if (loop == 0) 2.0 else 1.0, 0.5 - loop * 0.08)
                    }
                }
                g.circle(0.0, -pg, r * 0.04).fill(sec, 0.85)
                g.circle(0.0, pg, r * 0.04).fill(p, 0.85)
                g.moveTo(-r * 0.1, -pg).lineTo(r * 0.1, -pg).stroke(sec, 1.5, 0.5)
                g.moveTo(-r * 0.1, pg).lineTo(r * 0.1, pg).stroke(p, 1.5, 0.5)
            }
            11 -> {
                // 97: prism-beam
                val sz = r * 0.24; val topY = -sz * 0.7; val baseY = sz * 0.55
                g.moveTo(0.0, topY).lineTo(sz * 0.8, baseY).lineTo(-sz * 0.8, baseY).lineTo(0.0, topY)
                    .stroke(p, 2.0, 0.6).fill(p, 0.06)
                val ey = sz * 0.05
                g.moveTo(-bx, ey + r * 0.12).lineTo(-sz * 0.35, ey).stroke(sec, 2.5, 0.6)
                for (ray in 0 until 4) {
                    g.moveTo(sz * 0.4, ey - r * 0.05).lineTo(bx, -r * 0.1 + ray * r * 0.09)
                        .stroke(if (ray == 1) sec else p, 1.5, 0.45 - ray * 0.05)
                }
            }
            12 -> {
                // 98: echo-arcs
                for (hop in 0 until 5) {
                    val side = if (hop % 2 == 0) -1.0 else 1.0
                    val cx = side * r * 0.52; val cy = -r * 0.35 + hop * r * 0.18
                    val rr = r * (0.14 + hop * 0.045)
                    g.arc(cx, cy, rr, if (side < 0) -PI * 0.5 else PI * 0.5, if (side < 0) PI * 0.5 else PI * 1.5)
                        .stroke(if (hop % 2 == 0) p else sec, 2.0 - hop * 0.2, 0.55 - hop * 0.07)
                    g.circle(cx + (if (side < 0) rr else -rr) * 0.4, cy + rr * 0.6, 1.8).fill(sec, 0.5)
                }
            }
            13 -> {
                // 99: kite-string
                val kx = r * 0.22 * dir; val ky = -r * 0.3; val kw = r * 0.16; val kh = r * 0.22
                g.moveTo(kx, ky - kh).lineTo(kx + kw, ky).lineTo(kx, ky + kh).lineTo(kx - kw, ky).lineTo(kx, ky - kh)
                    .stroke(p, 2.0, 0.6).fill(p, 0.06)
                g.moveTo(kx, ky - kh).lineTo(kx, ky + kh).stroke(sec, 1.0, 0.4)
                g.moveTo(kx - kw, ky).lineTo(kx + kw, ky).stroke(sec, 1.0, 0.4)
                val bows = ArrayList<Pair<Double, Double>>(3)
                g.moveTo(kx, ky + kh)
                for (i in 1..24) {
                    val t = i / 24.0
                    val x = kx - t * r * 0.5 + sin(t * PI * 2.2) * r * 0.08
                    val y = ky + kh + t * r * 0.6
                    g.lineTo(x, y)
                    if (i == 7 || i == 13 || i == 19) bows.add(x to y)
                }
                g.stroke(p, 1.5, 0.5)
                val bs = r * 0.035
                for ((x, y) in bows) {
                    g.moveTo(x, y).lineTo(x - bs, y - bs).lineTo(x, y - bs * 0.3).lineTo(x + bs, y - bs).lineTo(x, y)
                        .stroke(sec, 1.0, 0.55)
                }
            }
        }
    }
}
