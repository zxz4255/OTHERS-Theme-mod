/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class SonnetMgContext(
    val target: SonnetAnimatedGraphics,
    val variant: Int,
    val radius: Double,
    val width: Double,
    val height: Double,
    val seed: Long,
    val primary: Int,
    val secondary: Int,
) {
    /** Positive integer modulo helper avoiding Kotlin signed negative remainders. */
    fun mod(n: Int): Int = SonnetRandom.posMod(seed, n)
    fun modOff(offset: Long, n: Int): Int = SonnetRandom.posMod(seed + offset, n)
}

/**
 * Spatial 3D extruded prism helpers, viewport bleed math, core `geoVariant` `0..23`,
 * all 8 background HUD frame variants (`0..7`), and all 8 `fixedGeo` compositions (`0..7`)
 * with analytical Liang-Barsky diagonal hatch clipping (zero stencil masks required).
 */
object SonnetMgCore {

    const val GEO_VARIANT_COUNT = 100
    const val BACKGROUND_MG_VARIANT_COUNT = 8
    const val FIXED_GEO_VARIANT_COUNT = 8
    const val THEMED_GEO_VARIANT_START = 24
    const val OPEN_GEO_VARIANT_START = 36
    const val EXTENDED_GEO_VARIANT_START = 48

    private val UPRIGHT_CORE_VARIANTS = setOf(6, 8, 9, 14, 15, 16, 17, 20, 22, 23)

    fun resolveBleedX(width: Double, radius: Double): Double = max(radius * 0.92, width * 0.64)
    fun resolveBleedY(height: Double, radius: Double): Double = max(radius * 0.92, height * 0.64)

    fun resolveGeoVariant(seed: Long): Int = SonnetRandom.posMod(seed, GEO_VARIANT_COUNT)

    private fun resolveSubVariant(seed: Long, count: Int): Int {
        val cycle = floor(seed.toDouble() / GEO_VARIANT_COUNT).toLong()
        return SonnetRandom.posMod(cycle, count)
    }

    fun resolveMoleculeVariant(seed: Long): Int = resolveSubVariant(seed, 3)
    fun resolveHudRotationQuarterTurns(seed: Long): Int = resolveSubVariant(seed, 4)

    fun resolveBackgroundMgVariant(seed: Long): Int =
        SonnetRandom.posMod(SonnetRandom.mixSeed(seed, 0x9e3779b9L), BACKGROUND_MG_VARIANT_COUNT)

    fun resolveFixedGeoVariant(seed: Long): Int =
        SonnetRandom.posMod(SonnetRandom.mixSeed(seed, 0x85ebca6bL), FIXED_GEO_VARIANT_COUNT)

    fun resolveGeoRotation(variant: Int, seed: Long): Double {
        val keepsUpright = variant in UPRIGHT_CORE_VARIANTS || variant >= THEMED_GEO_VARIANT_START
        return when {
            !keepsUpright -> SonnetRandom.posMod(seed * 13L, 360) * (PI / 180.0)
            variant == 8 -> resolveHudRotationQuarterTurns(seed) * (PI * 0.5)
            else -> 0.0
        }
    }

    /** Master dispatcher covering all 100 `geoVariant`s (`0..99`). */
    fun drawShotGeo(ctx: SonnetMgContext) {
        when (ctx.variant) {
            in 0..23 -> drawCoreVariant(ctx)
            in THEMED_GEO_VARIANT_START until OPEN_GEO_VARIANT_START -> SonnetMgThemed.drawThemed(ctx)
            in OPEN_GEO_VARIANT_START until EXTENDED_GEO_VARIANT_START -> SonnetMgThemed.drawOpen(ctx)
            in EXTENDED_GEO_VARIANT_START until GEO_VARIANT_COUNT -> SonnetMgExtended.drawExtended(ctx)
            else -> drawCoreVariant(ctx.copy(variant = 0))
        }
    }

    // --------------------------------------------------- spatial prism recipes

    private fun tracePoly(t: SonnetAnimatedGraphics, pts: Array<DoubleArray>): SonnetAnimatedGraphics {
        t.moveTo(pts[0][0], pts[0][1])
        for (i in 1 until pts.size) t.lineTo(pts[i][0], pts[i][1])
        return t.lineTo(pts[0][0], pts[0][1])
    }

    private fun drawFace(t: SonnetAnimatedGraphics, pts: Array<DoubleArray>, color: Int, alpha: Double) {
        tracePoly(t, pts).fill(color, alpha)
    }

    fun drawSolidCuboid(
        t: SonnetAnimatedGraphics,
        x: Double, y: Double, w: Double, h: Double,
        dx: Double, dy: Double, color: Int, alpha: Double,
    ) {
        val l = x - w * 0.5; val r = x + w * 0.5
        val tp = y - h * 0.5; val bt = y + h * 0.5
        val front = arrayOf(doubleArrayOf(l, tp), doubleArrayOf(r, tp), doubleArrayOf(r, bt), doubleArrayOf(l, bt))
        val topFace = arrayOf(doubleArrayOf(l, tp), doubleArrayOf(l + dx, tp + dy), doubleArrayOf(r + dx, tp + dy), doubleArrayOf(r, tp))
        val sideFace = arrayOf(doubleArrayOf(r, tp), doubleArrayOf(r + dx, tp + dy), doubleArrayOf(r + dx, bt + dy), doubleArrayOf(r, bt))
        drawFace(t, topFace, color, alpha * 0.42)
        drawFace(t, sideFace, color, alpha * 0.68)
        drawFace(t, front, color, alpha * 0.24)
    }

    private fun drawExtrudedPolygon(
        t: SonnetAnimatedGraphics,
        front: Array<DoubleArray>,
        dx: Double, dy: Double, color: Int, alpha: Double,
    ) {
        val back = Array(front.size) { doubleArrayOf(front[it][0] + dx, front[it][1] + dy) }
        for (i in front.indices) {
            val n = (i + 1) % front.size
            drawFace(t, arrayOf(front[i], back[i], back[n], front[n]), color, alpha * (0.34 + (i % 3) * 0.12))
        }
        drawFace(t, front, color, alpha * 0.22)
    }

    fun drawTriangularPrism(
        t: SonnetAnimatedGraphics, x: Double, y: Double, w: Double, h: Double,
        dx: Double, dy: Double, color: Int, alpha: Double,
    ) = drawExtrudedPolygon(
        t,
        arrayOf(doubleArrayOf(x, y - h * 0.5), doubleArrayOf(x + w * 0.5, y + h * 0.5), doubleArrayOf(x - w * 0.5, y + h * 0.5)),
        dx, dy, color, alpha,
    )

    fun drawHexagonalPrism(
        t: SonnetAnimatedGraphics, x: Double, y: Double, w: Double, h: Double,
        dx: Double, dy: Double, color: Int, alpha: Double,
    ) = drawExtrudedPolygon(
        t,
        arrayOf(
            doubleArrayOf(x - w * 0.25, y - h * 0.5),
            doubleArrayOf(x + w * 0.25, y - h * 0.5),
            doubleArrayOf(x + w * 0.5, y),
            doubleArrayOf(x + w * 0.25, y + h * 0.5),
            doubleArrayOf(x - w * 0.25, y + h * 0.5),
            doubleArrayOf(x - w * 0.5, y),
        ),
        dx, dy, color, alpha,
    )

    fun drawTrapezoidPrism(
        t: SonnetAnimatedGraphics, x: Double, y: Double, topW: Double, botW: Double, h: Double,
        dx: Double, dy: Double, color: Int, alpha: Double,
    ) = drawExtrudedPolygon(
        t,
        arrayOf(
            doubleArrayOf(x - topW * 0.5, y - h * 0.5),
            doubleArrayOf(x + topW * 0.5, y - h * 0.5),
            doubleArrayOf(x + botW * 0.5, y + h * 0.5),
            doubleArrayOf(x - botW * 0.5, y + h * 0.5),
        ),
        dx, dy, color, alpha,
    )

    // --------------------------------------------------- geoVariants 0..23

    private fun drawCoreVariant(ctx: SonnetMgContext) {
        val g = ctx.target
        val radius = ctx.radius
        val width = ctx.width
        val height = ctx.height
        val seed = ctx.seed
        val primary = ctx.primary
        val secondary = ctx.secondary
        val dir = if (ctx.mod(2) == 0) 1.0 else -1.0

        when (ctx.variant) {
            0 -> {
                // Huge circular frame with sunburst
                g.circle(0.0, 0.0, radius * 0.6).stroke(primary, 6.0, 0.8)
                g.circle(0.0, 0.0, radius * 0.58).stroke(primary, 2.0, 0.4)
                for (i in 0 until 32) {
                    val ang = (i / 32.0) * PI * 2.0
                    val r1 = radius * (0.3 + (i % 3) * 0.05)
                    val r2 = radius * 0.55
                    g.moveTo(cos(ang) * r1, sin(ang) * r1)
                        .lineTo(cos(ang) * r2, sin(ang) * r2)
                        .stroke(primary, 1.0, 0.2 + (i % 2) * 0.1)
                }
            }
            1 -> {
                // Nested Diamonds
                val r = radius * 0.7
                g.moveTo(0.0, -r).lineTo(r, 0.0).lineTo(0.0, r).lineTo(-r, 0.0).lineTo(0.0, -r).stroke(primary, 6.0, 0.8)
                g.moveTo(0.0, -r * 0.96).lineTo(r * 0.96, 0.0).lineTo(0.0, r * 0.96).lineTo(-r * 0.96, 0.0).lineTo(0.0, -r * 0.96).stroke(primary, 2.0, 0.4)
                g.moveTo(0.0, -r * 0.4).lineTo(r * 0.4, 0.0).lineTo(0.0, r * 0.4).lineTo(-r * 0.4, 0.0).lineTo(0.0, -r * 0.4).stroke(primary, 1.0, 0.6)
                g.moveTo(-r, 0.0).lineTo(r, 0.0).stroke(primary, 1.0, 0.3)
                g.moveTo(0.0, -r).lineTo(0.0, r).stroke(primary, 1.0, 0.3)
            }
            2 -> {
                // Tech Hexagon Grid
                fun drawHex(x: Double, y: Double, r: Double, w: Double, a: Double) {
                    g.moveTo(x, y - r)
                    for (j in 1..6) g.lineTo(x + r * sin(j * PI / 3.0), y - r * cos(j * PI / 3.0))
                    g.stroke(primary, w, a)
                }
                drawHex(0.0, 0.0, radius * 0.6, 6.0, 0.8)
                drawHex(0.0, 0.0, radius * 0.57, 2.0, 0.4)
                drawHex(0.0, 0.0, radius * 0.25, 1.0, 0.5)
                for (j in 0 until 6) {
                    val ang = j * PI / 3.0 - PI / 6.0
                    g.moveTo(cos(ang) * radius * 0.25, sin(ang) * radius * 0.25)
                        .lineTo(cos(ang) * radius * 0.57, sin(ang) * radius * 0.57)
                        .stroke(primary, 2.0, 0.4)
                }
            }
            3 -> {
                // Organic Molecules (3 independent sub-variants)
                val molVariant = resolveMoleculeVariant(seed)
                if (molVariant == 0) {
                    val hexR = radius * 0.22
                    fun drawBenzene(cx: Double, cy: Double, sc: Double, rot: Double = 0.0) {
                        val r = hexR * sc
                        g.moveTo(cx + r * sin(rot), cy - r * cos(rot))
                        for (j in 1..6) g.lineTo(cx + r * sin(j * PI / 3.0 + rot), cy - r * cos(j * PI / 3.0 + rot))
                        g.stroke(primary, 3.0, 0.8)
                        var j = 0
                        while (j < 6) {
                            val ir = r * 0.82
                            g.moveTo(cx + ir * sin(j * PI / 3.0 + rot), cy - ir * cos(j * PI / 3.0 + rot))
                                .lineTo(cx + ir * sin((j + 1) * PI / 3.0 + rot), cy - ir * cos((j + 1) * PI / 3.0 + rot))
                                .stroke(primary, 2.0, 0.5)
                            j += 2
                        }
                    }
                    val rMain = hexR * 1.2
                    drawBenzene(0.0, 0.0, 1.2)
                    val dx = sin(PI / 3.0) * rMain * 2.0
                    drawBenzene(dx, 0.0, 1.2)
                    drawBenzene(-sin(PI / 6.0) * dx, -cos(PI / 6.0) * dx, 1.2)
                    g.moveTo(0.0, rMain).lineTo(0.0, rMain + radius * 0.2).lineTo(radius * 0.15, rMain + radius * 0.35).stroke(primary, 2.0, 0.6)
                } else if (molVariant == 1) {
                    val hexR = radius * 0.22
                    val sq3 = sqrt(3.0)
                    g.moveTo(0.0, -hexR)
                    for (j in 1..6) g.lineTo(hexR * sin(j * PI / 3.0), -hexR * cos(j * PI / 3.0))
                    g.stroke(primary, 3.0, 0.8)
                    g.moveTo(hexR * 0.8 * sin(PI / 3.0), -hexR * 0.8 * cos(PI / 3.0))
                        .lineTo(hexR * 0.8 * sin(2 * PI / 3.0), -hexR * 0.8 * cos(2 * PI / 3.0)).stroke(primary, 2.0, 0.5)
                    g.moveTo(hexR * 0.8 * sin(4 * PI / 3.0), -hexR * 0.8 * cos(4 * PI / 3.0))
                        .lineTo(hexR * 0.8 * sin(5 * PI / 3.0), -hexR * 0.8 * cos(5 * PI / 3.0)).stroke(primary, 2.0, 0.5)
                    val px1 = hexR * sq3 * 0.5; val py1 = -hexR * 0.5
                    val px2 = hexR * sq3 * 0.5; val py2 = hexR * 0.5
                    val pentMidX = px1 + hexR * 1.2
                    g.moveTo(px1, py1).lineTo(px1 + hexR * 0.8, py1 - hexR * 0.1).lineTo(pentMidX, 0.0)
                        .lineTo(px2 + hexR * 0.8, py2 + hexR * 0.1).lineTo(px2, py2).stroke(primary, 3.0, 0.8)
                    fun branch(sx: Double, sy: Double, ang: Double, len: Double, node: Boolean) {
                        val ex = sx + cos(ang) * len; val ey = sy + sin(ang) * len
                        g.moveTo(sx, sy).lineTo(ex, ey).stroke(primary, 2.0, 0.6)
                        if (node) g.circle(ex, ey, 6.0).stroke(primary, 2.0, 0.8)
                    }
                    branch(0.0, -hexR, -PI / 2.0, radius * 0.15, true)
                    branch(-hexR * sq3 * 0.5, hexR * 0.5, PI * 0.8, radius * 0.2, true)
                    branch(-hexR * sq3 * 0.5, -hexR * 0.5, -PI * 0.8, radius * 0.15, false)
                    branch(pentMidX, 0.0, 0.0, radius * 0.18, false)
                    branch(pentMidX + radius * 0.18, 0.0, PI / 4.0, radius * 0.1, true)
                } else {
                    val segLen = radius * 0.18
                    val steps = 7
                    val startX = -segLen * (steps * 0.5) * cos(PI / 6.0)
                    val px = DoubleArray(steps + 1)
                    val py = DoubleArray(steps + 1)
                    px[0] = startX; py[0] = 0.0
                    for (i in 0 until steps) {
                        px[i + 1] = px[i] + segLen * cos(PI / 6.0)
                        py[i + 1] = (if (i % 2 == 0) 1.0 else -1.0) * segLen * sin(PI / 6.0)
                    }
                    g.moveTo(px[0], py[0])
                    for (i in 1..steps) g.lineTo(px[i], py[i])
                    g.stroke(primary, 3.0, 0.8)
                    val nx = -sin(PI / 6.0) * 6.0; val ny = cos(PI / 6.0) * 6.0
                    g.moveTo(px[1] + nx, py[1] + ny).lineTo(px[2] + nx, py[2] + ny).stroke(primary, 2.0, 0.5)
                    for (i in 1 until steps) {
                        val ang = if (i % 2 == 0) PI / 2.0 else -PI / 2.0
                        val bx = px[i]; val by = py[i] + sin(ang) * segLen * 0.6
                        g.moveTo(px[i], py[i]).lineTo(bx, by).stroke(primary, 2.0, 0.5)
                        if (i % 2 != 0) {
                            g.circle(bx, by, 5.0).stroke(primary, 2.0, 0.8)
                        } else {
                            g.moveTo(bx, by).lineTo(bx + segLen * 0.5, by - segLen * 0.3).stroke(primary, 2.0, 0.5)
                        }
                    }
                }
            }
            4 -> {
                // Atomic electron orbitals
                val ellR = radius * 0.7
                for (i in 0 until 3) {
                    val ang = i * PI / 3.0
                    val ca = cos(ang); val sa = sin(ang)
                    val steps = 60
                    for (j in 0..steps) {
                        val t = j * PI * 2.0 / steps
                        val ex = cos(t) * ellR; val ey = sin(t) * ellR * 0.18
                        val rx = ex * ca - ey * sa; val ry = ex * sa + ey * ca
                        if (j == 0) g.moveTo(rx, ry) else g.lineTo(rx, ry)
                    }
                    g.stroke(primary, 1.0, 0.3)
                }
                g.circle(0.0, 0.0, radius * 0.05).fill(primary, 0.8)
            }
            5 -> {
                // Planet with Rings & Orbits
                val planetR = radius * 0.25
                g.circle(0.0, 0.0, planetR).fill(primary, 0.15).stroke(primary, 2.0, 0.8)
                g.moveTo(-planetR * 0.7, -planetR * 0.5).quadraticCurveTo(0.0, -planetR * 0.2, planetR * 0.7, -planetR * 0.5).stroke(primary, 1.0, 0.4)
                g.moveTo(-planetR * 0.9, 0.0).quadraticCurveTo(0.0, planetR * 0.3, planetR * 0.9, 0.0).stroke(primary, 1.0, 0.4)
                val ringRx = radius * 0.6; val ringRy = radius * 0.15
                val ang = PI / 6.0; val ca = cos(ang); val sa = sin(ang)
                fun tiltedEllipse(rx: Double, ry: Double, w: Double, a: Double) {
                    for (j in 0..60) {
                        val t = j * PI * 2.0 / 60.0
                        val ex = cos(t) * rx; val ey = sin(t) * ry
                        val rxp = ex * ca - ey * sa; val ryp = ex * sa + ey * ca
                        if (j == 0) g.moveTo(rxp, ryp) else g.lineTo(rxp, ryp)
                    }
                    g.stroke(primary, w, a)
                }
                tiltedEllipse(ringRx, ringRy, 4.0, 0.5)
                tiltedEllipse(ringRx * 1.1, ringRy * 1.15, 1.0, 0.3)
                tiltedEllipse(ringRx * 1.25, ringRy * 1.3, 2.0, 0.2)
                g.circle(0.0, 0.0, radius * 0.7).stroke(primary, 1.0, 0.2)
                g.circle(cos(PI / 4.0) * radius * 0.7, sin(PI / 4.0) * radius * 0.7, 8.0).fill(primary, 0.6)
            }
            6 -> {
                // Wireframe Mountains
                val bx = resolveBleedX(width, radius); val by = resolveBleedY(height, radius)
                val w = bx * 1.08; val h = radius * 0.8; val baseY = radius * 0.2
                g.circle(0.0, baseY - h * 0.6, radius * 0.3).stroke(primary, 2.0, 0.4)
                for (i in 0 until 5) {
                    val y = baseY - h * 0.6 + i * 15.0
                    g.moveTo(-bx, y).lineTo(bx, y).stroke(primary, 1.0, 0.3)
                }
                val peaks = 7
                for (layer in 0 until 3) {
                    val lw = w * (1.0 + layer * 0.2); val lh = h * (0.5 + layer * 0.25)
                    g.moveTo(-lw * 0.5, baseY)
                    for (i in 1 until peaks) {
                        val px = -lw * 0.5 + (lw / peaks) * i
                        val py = baseY - lh * (0.3 + 0.7 * abs(sin((seed + layer * 11L + i * 7L).toDouble())))
                        g.lineTo(px, py)
                    }
                    g.lineTo(lw * 0.5, baseY).stroke(primary, (3 - layer).toDouble(), 0.6 - layer * 0.15)
                }
                g.moveTo(-w, baseY).lineTo(w, baseY).stroke(primary, 4.0, 0.8)
                for (i in 0 until 5) {
                    val gy = baseY + i.toDouble().pow(1.5) * 12.0
                    g.moveTo(-w, gy).lineTo(w, gy).stroke(primary, 1.0, 0.4 - i * 0.08)
                }
                for (i in -4..4) {
                    g.moveTo(i * radius * 0.2, baseY).lineTo(i * bx * 0.32, by).stroke(primary, 1.0, 0.3)
                }
            }
            7 -> {
                // Radar / Concentric Target
                for (i in 1..6) {
                    g.circle(0.0, 0.0, radius * 0.15 * i).stroke(primary, if (i % 2 == 0) 2.0 else 1.0, 0.2 + (i % 3) * 0.1)
                }
                g.moveTo(-radius * 0.9, 0.0).lineTo(radius * 0.9, 0.0).stroke(primary, 1.0, 0.4)
                g.moveTo(0.0, -radius * 0.9).lineTo(0.0, radius * 0.9).stroke(primary, 1.0, 0.4)
                g.moveTo(0.0, 0.0).arc(0.0, 0.0, radius * 0.75, 0.0, PI / 4.0).lineTo(0.0, 0.0)
                    .fill(primary, 0.1).stroke(primary, 2.0, 0.5)
                val rOuter = radius * 0.8
                for (i in 0 until 72) {
                    val ang = (i / 72.0) * PI * 2.0
                    val len = when { i % 18 == 0 -> 20.0; i % 6 == 0 -> 10.0; else -> 5.0 }
                    g.moveTo(cos(ang) * rOuter, sin(ang) * rOuter)
                        .lineTo(cos(ang) * (rOuter + len), sin(ang) * (rOuter + len))
                        .stroke(primary, 1.0, 0.4)
                }
                val la = ctx.mod(360) * PI / 180.0
                val lx = cos(la) * radius * 0.45; val ly = sin(la) * radius * 0.45
                g.rect(lx - 15.0, ly - 15.0, 30.0, 30.0).stroke(primary, 2.0, 0.8)
                g.moveTo(lx, ly - 20.0).lineTo(lx, ly + 20.0).stroke(primary, 1.0, 0.6)
                g.moveTo(lx - 20.0, ly).lineTo(lx + 20.0, ly).stroke(primary, 1.0, 0.6)
            }
            8 -> {
                // Technical HUD Decorative Frame
                val fw = radius * 0.85; val fh = radius * 0.65; val bs = radius * 0.15
                fun bracket(cx: Double, cy: Double, sx: Double, sy: Double) {
                    g.moveTo(cx - sx * bs, cy).lineTo(cx, cy).lineTo(cx, cy - sy * bs).stroke(primary, 3.0, 0.7)
                    g.moveTo(cx - sx * bs * 0.8, cy - sy * 8.0).lineTo(cx - sx * 8.0, cy - sy * 8.0)
                        .lineTo(cx - sx * 8.0, cy - sy * bs * 0.8).stroke(primary, 1.0, 0.4)
                }
                bracket(-fw, -fh, -1.0, -1.0); bracket(fw, -fh, 1.0, -1.0)
                bracket(-fw, fh, -1.0, 1.0); bracket(fw, fh, 1.0, 1.0)
                var x = -fw + 20.0
                var tickIdx = 0
                while (x < fw - 20.0) {
                    val len = if (tickIdx % 3 == 0) 12.0 else 6.0
                    g.moveTo(x, -fh).lineTo(x, -fh - len).stroke(primary, 1.0, 0.5)
                    g.moveTo(x, fh).lineTo(x, fh + len).stroke(primary, 1.0, 0.5)
                    x += 20.0; tickIdx++
                }
                g.circle(0.0, 0.0, radius * 0.1).stroke(primary, 2.0, 0.4)
                g.moveTo(-radius * 0.15, 0.0).lineTo(radius * 0.15, 0.0).stroke(primary, 1.0, 0.4)
                g.moveTo(0.0, -radius * 0.15).lineTo(0.0, radius * 0.15).stroke(primary, 1.0, 0.4)
                g.rect(-fw, -fh + 20.0, 10.0, 40.0).fill(primary, 0.5)
                g.rect(-fw, -fh + 65.0, 10.0, 15.0).fill(primary, 0.3)
                g.rect(fw - 10.0, fh - 60.0, 10.0, 40.0).fill(primary, 0.5)
            }
            9 -> {
                // Isometric 3D Cubes
                fun drawCube(cx: Double, cy: Double, size: Double, alpha: Double) {
                    val dy = size * 0.5; val dx = size * 0.866
                    g.moveTo(cx, cy - size).lineTo(cx + dx, cy - dy).lineTo(cx, cy).lineTo(cx - dx, cy - dy).lineTo(cx, cy - size)
                        .fill(primary, alpha * 0.15).stroke(primary, 2.0, alpha * 0.8)
                    g.moveTo(cx, cy).lineTo(cx + dx, cy - dy).lineTo(cx + dx, cy + size - dy).lineTo(cx, cy + size).lineTo(cx, cy)
                        .fill(primary, alpha * 0.3).stroke(primary, 2.0, alpha * 0.8)
                    g.moveTo(cx, cy).lineTo(cx - dx, cy - dy).lineTo(cx - dx, cy + size - dy).lineTo(cx, cy + size).lineTo(cx, cy)
                        .fill(primary, alpha * 0.05).stroke(primary, 2.0, alpha * 0.8)
                }
                drawCube(0.0, 0.0, radius * 0.35, 0.8)
                drawCube(radius * 0.4, -radius * 0.15, radius * 0.2, 0.5)
                drawCube(-radius * 0.45, radius * 0.25, radius * 0.25, 0.6)
                drawCube(0.0, radius * 0.45, radius * 0.15, 0.4)
                g.moveTo(0.0, 0.0).lineTo(radius * 0.4, -radius * 0.15).stroke(primary, 1.0, 0.3)
                g.moveTo(0.0, 0.0).lineTo(-radius * 0.45, radius * 0.25).stroke(primary, 1.0, 0.3)
            }
            10 -> {
                // Constellation Network
                g.circle(0.0, 0.0, radius * 0.75).stroke(primary, 1.0, 0.2)
                g.circle(0.0, 0.0, radius * 0.73).stroke(primary, 2.0, 0.1)
                val nx = DoubleArray(18); val ny = DoubleArray(18)
                for (i in 0 until 18) {
                    val r = radius * (0.1 + SonnetRandom.posMod(seed * 17L + i * 23L, 65) / 100.0)
                    val ang = SonnetRandom.posMod(seed * 11L + i * 37L, 360) * PI / 180.0
                    nx[i] = cos(ang) * r; ny[i] = sin(ang) * r
                }
                for (i in 0 until 18) {
                    g.circle(nx[i], ny[i], 3.0).fill(primary, 0.7)
                    g.circle(nx[i], ny[i], 6.0).stroke(primary, 1.0, 0.3)
                    for (j in i + 1 until 18) {
                        val d = hypot(nx[i] - nx[j], ny[i] - ny[j])
                        if (d < radius * 0.45) {
                            g.moveTo(nx[i], ny[i]).lineTo(nx[j], ny[j]).stroke(primary, 1.0, 0.4 * (1.0 - d / (radius * 0.45)))
                        }
                    }
                }
            }
            11 -> {
                // Moon and Lunar Phases
                val moonR = radius * 0.4
                g.moveTo(0.0, -moonR).arc(0.0, 0.0, moonR, -PI * 0.5, PI * 0.5, false)
                    .quadraticCurveTo(-moonR * 0.4, 0.0, 0.0, -moonR).fill(primary, 0.8)
                g.circle(0.0, 0.0, moonR).stroke(primary, 1.0, 0.3)
                val orbitR = radius * 0.65
                g.circle(0.0, 0.0, orbitR).stroke(primary, 1.0, 0.2)
                for (i in 0 until 8) {
                    val ang = (i / 8.0) * PI * 2.0 - PI * 0.5
                    val mx = cos(ang) * orbitR; val my = sin(ang) * orbitR
                    g.circle(mx, my, 8.0).stroke(primary, 1.0, 0.5)
                    when {
                        i == 4 -> g.circle(mx, my, 6.0).fill(primary, 0.8)
                        i != 0 -> g.moveTo(mx, my - 6.0).arc(mx, my, 6.0, -PI * 0.5, PI * 0.5, i > 4).lineTo(mx, my - 6.0).fill(primary, 0.5)
                    }
                }
                fun star(sx: Double, sy: Double, sr: Double) {
                    g.moveTo(sx, sy - sr).lineTo(sx + sr * 0.2, sy - sr * 0.2)
                        .lineTo(sx + sr, sy).lineTo(sx + sr * 0.2, sy + sr * 0.2)
                        .lineTo(sx, sy + sr).lineTo(sx - sr * 0.2, sy + sr * 0.2)
                        .lineTo(sx - sr, sy).lineTo(sx - sr * 0.2, sy - sr * 0.2).fill(primary, 0.7)
                }
                star(-radius * 0.4, -radius * 0.5, 12.0)
                star(radius * 0.5, -radius * 0.3, 8.0)
                star(-radius * 0.2, radius * 0.5, 15.0)
            }
            12 -> {
                // Geometric Lotus
                val petalLen = radius * 0.5
                fun petal(ang: Double, len: Double, w: Double, a: Double) {
                    val ex = cos(ang) * len; val ey = sin(ang) * len; val cd = len * 0.5
                    g.moveTo(0.0, 0.0)
                        .quadraticCurveTo(cos(ang - w) * cd, sin(ang - w) * cd, ex, ey)
                        .quadraticCurveTo(cos(ang + w) * cd, sin(ang + w) * cd, 0.0, 0.0)
                        .stroke(primary, 1.0, a)
                    if (a > 0.5) g.fill(primary, a * 0.2)
                }
                for (layer in 0 until 4) {
                    val petals = 8 + layer * 4
                    val cLen = petalLen * (1.0 - layer * 0.2)
                    val cW = 0.3 - layer * 0.05
                    val off = layer * (PI / petals)
                    for (i in 0 until petals) petal((i.toDouble() / petals) * PI * 2.0 + off, cLen, cW, 0.8 - layer * 0.15)
                }
                g.circle(0.0, 0.0, radius * 0.08).stroke(primary, 2.0, 0.8)
                g.circle(0.0, 0.0, radius * 0.03).fill(primary, 0.9)
                val stemR = radius * 0.65
                for (i in 0 until 3) {
                    val sa = (i / 3.0) * PI * 2.0
                    g.moveTo(cos(sa) * stemR, sin(sa) * stemR)
                        .bezierCurveTo(
                            cos(sa + 1.0) * stemR * 1.2, sin(sa + 1.0) * stemR * 1.2,
                            cos(sa + 2.0) * stemR * 0.8, sin(sa + 2.0) * stemR * 0.8,
                            cos(sa + 3.0) * stemR, sin(sa + 3.0) * stemR,
                        ).stroke(primary, 1.0, 0.4)
                    g.circle(cos(sa + 1.5) * stemR * 1.05, sin(sa + 1.5) * stemR * 1.05, 4.0).fill(primary, 0.6)
                }
            }
            13 -> {
                // Seed of Life
                val sr = radius * 0.25
                g.circle(0.0, 0.0, sr).stroke(primary, 1.5, 0.35)
                for (i in 0 until 6) {
                    val ang = (i / 6.0) * PI * 2.0
                    g.circle(cos(ang) * sr, sin(ang) * sr, sr).stroke(primary, 1.5, 0.2)
                }
                for (i in 0 until 12) {
                    val ang = (i / 12.0) * PI * 2.0
                    val dist = if (i % 2 == 0) sr * 2.0 else sr * sqrt(3.0)
                    g.circle(cos(ang) * dist, sin(ang) * dist, sr).stroke(secondary, 1.0, 0.1)
                }
                g.circle(0.0, 0.0, sr * 3.0).stroke(primary, 1.5, 0.2)
                g.circle(0.0, 0.0, sr * 3.1).stroke(secondary, 1.0, 0.08)
                for (i in 0 until 12) {
                    val ang = (i / 12.0) * PI * 2.0
                    g.moveTo(cos(ang) * sr * 0.5, sin(ang) * sr * 0.5).lineTo(cos(ang) * sr * 3.0, sin(ang) * sr * 3.0)
                        .stroke(secondary, 1.0, 0.05)
                }
            }
            14 -> {
                // Translucent architectural monoliths
                drawSolidCuboid(g, radius * 0.18 * dir, radius * 0.03, radius * 0.62, radius * 0.7, radius * 0.22 * dir, -radius * 0.16, primary, 0.34)
                drawSolidCuboid(g, -radius * 0.48 * dir, radius * 0.24, radius * 0.28, radius * 0.38, radius * 0.12 * dir, -radius * 0.09, primary, 0.24)
                drawSolidCuboid(g, radius * 0.55 * dir, -radius * 0.3, radius * 0.2, radius * 0.26, radius * 0.09 * dir, -radius * 0.07, primary, 0.2)
            }
            15 -> {
                // Floating triangular prisms
                drawTriangularPrism(g, -radius * 0.12 * dir, radius * 0.02, radius * 0.72, radius * 0.68, radius * 0.18 * dir, -radius * 0.13, primary, 0.34)
                drawTriangularPrism(g, radius * 0.48 * dir, radius * 0.26, radius * 0.28, radius * 0.25, -radius * 0.08 * dir, -radius * 0.06, primary, 0.22)
                drawTriangularPrism(g, -radius * 0.5 * dir, -radius * 0.3, radius * 0.2, radius * 0.18, radius * 0.06 * dir, -radius * 0.05, primary, 0.18)
            }
            16 -> {
                // Faceted hexagonal solids
                drawHexagonalPrism(g, radius * 0.12 * dir, 0.0, radius * 0.68, radius * 0.72, radius * 0.2 * dir, -radius * 0.14, primary, 0.32)
                drawHexagonalPrism(g, -radius * 0.48 * dir, radius * 0.27, radius * 0.25, radius * 0.28, radius * 0.07 * dir, -radius * 0.05, primary, 0.2)
                drawHexagonalPrism(g, radius * 0.52 * dir, -radius * 0.3, radius * 0.18, radius * 0.2, -radius * 0.06 * dir, -radius * 0.045, primary, 0.17)
            }
            17 -> {
                // Trapezoid prisms & plinths
                drawTrapezoidPrism(g, radius * 0.12 * dir, radius * 0.04, radius * 0.3, radius * 0.68, radius * 0.62, radius * 0.18 * dir, -radius * 0.13, primary, 0.34)
                drawTrapezoidPrism(g, -radius * 0.42 * dir, radius * 0.28, radius * 0.2, radius * 0.38, radius * 0.22, radius * 0.08 * dir, -radius * 0.06, primary, 0.21)
                drawTrapezoidPrism(g, radius * 0.5 * dir, -radius * 0.3, radius * 0.2, radius * 0.12, radius * 0.22, -radius * 0.06 * dir, -radius * 0.05, primary, 0.18)
            }
            18 -> {
                // Contour Atlas
                val steps = 48
                for (ring in 0 until 8) {
                    val baseR = radius * (0.16 + ring * 0.075)
                    for (step in 0..steps) {
                        val ang = (step.toDouble() / steps) * PI * 2.0
                        val ripple = sin(ang * 3.0 + seed * 0.07 + ring) * radius * 0.018 +
                            cos(ang * 5.0 - seed * 0.03 + ring * 0.7) * radius * 0.012
                        val x = cos(ang) * (baseR + ripple) + sin(ring * 1.7) * radius * 0.055
                        val y = sin(ang) * (baseR + ripple) * 0.72 + cos(ring * 1.3) * radius * 0.035
                        if (step == 0) g.moveTo(x, y) else g.lineTo(x, y)
                    }
                    g.stroke(if (ring % 3 == 0) secondary else primary, if (ring % 3 == 0) 2.0 else 1.0, 0.2 + ring * 0.045)
                }
                g.moveTo(-radius * 0.78, radius * 0.52).lineTo(-radius * 0.58, radius * 0.52)
                    .lineTo(-radius * 0.58, radius * 0.46).lineTo(-radius * 0.38, radius * 0.46)
                    .stroke(primary, 3.0, 0.64)
            }
            19 -> {
                // Radial Wave
                val bars = 64
                for (idx in 0 until bars) {
                    val ang = (idx.toDouble() / bars) * PI * 2.0
                    val sig = 0.5 + 0.5 * sin(idx * 1.83 + seed * 0.11)
                    val inner = radius * (0.29 + sig * 0.035)
                    val outer = radius * (0.43 + sig * 0.21)
                    g.moveTo(cos(ang) * inner, sin(ang) * inner).lineTo(cos(ang) * outer, sin(ang) * outer)
                        .stroke(if (idx % 8 == 0) secondary else primary, if (idx % 8 == 0) 3.0 else 1.0, if (idx % 2 == 0) 0.58 else 0.32)
                }
                g.circle(0.0, 0.0, radius * 0.24).stroke(primary, 5.0, 0.7)
                g.circle(0.0, 0.0, radius * 0.68).stroke(secondary, 1.0, 0.18)
                g.circle(0.0, 0.0, radius * 0.72).stroke(primary, 2.0, 0.12)
            }
            20 -> {
                // Transit Blueprint
                val bx = resolveBleedX(width, radius)
                val routes = arrayOf(
                    arrayOf(-0.72 to -0.38, -0.38 to -0.38, -0.38 to 0.08, 0.08 to 0.08, 0.08 to 0.52, 0.68 to 0.52),
                    arrayOf(-0.62 to 0.58, -0.62 to 0.24, -0.14 to 0.24, -0.14 to -0.52, 0.5 to -0.52, 0.5 to -0.2, 0.74 to -0.2),
                    arrayOf(-0.78 to -0.06, -0.5 to -0.06, -0.5 to -0.62, 0.24 to -0.62, 0.24 to 0.3, 0.72 to 0.3),
                )
                routes.forEachIndexed { rIdx, route ->
                    g.moveTo(-bx * dir, route.first().second * radius)
                    for ((rx, ry) in route) g.lineTo(rx * radius * dir, ry * radius)
                    g.lineTo(bx * dir, route.last().second * radius)
                    g.stroke(if (rIdx == 1) secondary else primary, if (rIdx == 0) 5.0 else 2.0, 0.34 + rIdx * 0.12)
                    route.forEachIndexed { pIdx, (rx, ry) ->
                        if (pIdx == 0 || pIdx == route.lastIndex || (pIdx + rIdx) % 2 == 0) {
                            val px = rx * radius * dir; val py = ry * radius
                            g.circle(px, py, if (pIdx == 0) 10.0 else 6.0).fill(if (pIdx % 2 == 0) primary else secondary, 0.72)
                            g.circle(px, py, if (pIdx == 0) 16.0 else 11.0).stroke(primary, 1.0, 0.36)
                        }
                    }
                }
            }
            21 -> {
                // Chronograph
                val rings = doubleArrayOf(0.2, 0.38, 0.62)
                rings.forEachIndexed { idx, sc ->
                    g.circle(0.0, 0.0, radius * sc).stroke(if (idx == 1) secondary else primary, if (idx == 2) 4.0 else 2.0, 0.3 + idx * 0.13)
                }
                for (tick in 0 until 48) {
                    val ang = (tick / 48.0) * PI * 2.0
                    val outer = radius * 0.72
                    val inner = outer - radius * (if (tick % 4 == 0) 0.11 else 0.045)
                    g.moveTo(cos(ang) * inner, sin(ang) * inner).lineTo(cos(ang) * outer, sin(ang) * outer)
                        .stroke(if (tick % 4 == 0) secondary else primary, if (tick % 4 == 0) 3.0 else 1.0, 0.5)
                }
                val ha = (ctx.mod(60) / 60.0) * PI * 2.0 - PI * 0.5
                val sa = (SonnetRandom.posMod(seed * 7L, 60) / 60.0) * PI * 2.0 - PI * 0.5
                g.moveTo(-cos(ha) * radius * 0.12, -sin(ha) * radius * 0.12).lineTo(cos(ha) * radius * 0.55, sin(ha) * radius * 0.55).stroke(primary, 6.0, 0.74)
                g.moveTo(0.0, 0.0).lineTo(cos(sa) * radius * 0.65, sin(sa) * radius * 0.65).stroke(secondary, 2.0, 0.72)
                g.circle(0.0, 0.0, radius * 0.055).fill(primary, 0.85)
            }
            22 -> {
                // Folded Ribbons
                val bx = resolveBleedX(width, radius); val by = resolveBleedY(height, radius)
                for (band in 0 until 5) {
                    val y = (-0.5 + band * 0.25) * radius
                    val off = (if (band % 2 == 0) 1.0 else -1.0) * dir
                    g.moveTo(-bx, y)
                        .bezierCurveTo(-radius * 0.38, y - radius * 0.28 * off, radius * 0.18, y + radius * 0.28 * off, bx, y)
                        .stroke(if (band % 2 == 0) primary else secondary, if (band == 2) 12.0 else 5.0, 0.24 + band * 0.08)
                    val y2 = y + radius * 0.055
                    g.moveTo(-bx, y2)
                        .bezierCurveTo(-radius * 0.38, y2 - radius * 0.28 * off, radius * 0.18, y2 + radius * 0.28 * off, bx, y2)
                        .stroke(primary, 1.0, 0.3)
                }
                g.moveTo(-radius * 0.34, -by).lineTo(-radius * 0.34, -radius * 0.18).stroke(primary, 2.0, 0.18)
                g.moveTo(radius * 0.34, radius * 0.18).lineTo(radius * 0.34, by).stroke(primary, 2.0, 0.18)
            }
            23 -> {
                // Halftone Poster
                val spacing = radius * 0.17
                val bx = resolveBleedX(width, radius); val by = resolveBleedY(height, radius)
                val cols = ceil((bx * 2.0) / spacing).toInt() + 2
                val rows = ceil((by * 2.0) / spacing).toInt() + 2
                for (row in 0 until rows) {
                    for (col in 0 until cols) {
                        val x = (col - (cols - 1) * 0.5) * spacing
                        val y = (row - (rows - 1) * 0.5) * spacing
                        val dist = hypot(x, y) / radius
                        val pulse = 0.5 + 0.5 * sin(col * 0.9 + row * 1.4 + seed * 0.08)
                        val dotR = radius * (0.009 + max(0.0, 0.72 - dist) * 0.034 + pulse * 0.012)
                        g.circle(x, y, dotR).fill(if ((row + col) % 5 == 0) secondary else primary, 0.24 + pulse * 0.5)
                    }
                }
                g.moveTo(-bx, -by * 0.72).lineTo(bx, -by * 0.72).stroke(secondary, 2.0, 0.28)
                g.moveTo(-bx * 0.58, -by).lineTo(-bx * 0.58, by).stroke(primary, 1.0, 0.2)
            }
        }
    }

    // --------------------------------------------------- 8 HUD variants (0..7)

    private fun drawCross(t: SonnetAnimatedGraphics, x: Double, y: Double, s: Double, color: Int, alpha: Double = 0.5) {
        t.moveTo(x - s, y - s).lineTo(x + s, y + s).stroke(color, 1.0, alpha)
        t.moveTo(x + s, y - s).lineTo(x - s, y + s).stroke(color, 1.0, alpha)
    }

    fun drawBackgroundMgHud(
        t: SonnetAnimatedGraphics,
        variant: Int,
        width: Double,
        height: Double,
        seed: Long,
        primary: Int,
        secondary: Int,
    ) {
        val hw = width * 0.5; val hh = height * 0.5
        val mx = width * 0.05; val my = height * 0.05
        val left = -hw + mx; val right = hw - mx
        val top = -hh + my; val bottom = hh - my
        val v = ((variant % BACKGROUND_MG_VARIANT_COUNT) + BACKGROUND_MG_VARIANT_COUNT) % BACKGROUND_MG_VARIANT_COUNT

        when (v) {
            1 -> {
                // corner-brackets
                val arm = kotlin.math.min(hw, hh) * 0.08
                val inset = 6.0
                val corners = arrayOf(
                    doubleArrayOf(left, top, 1.0, 1.0),
                    doubleArrayOf(right, top, -1.0, 1.0),
                    doubleArrayOf(left, bottom, 1.0, -1.0),
                    doubleArrayOf(right, bottom, -1.0, -1.0),
                )
                corners.forEachIndexed { idx, c ->
                    val cx = c[0]; val cy = c[1]; val sx = c[2]; val sy = c[3]
                    t.moveTo(cx + sx * arm, cy).lineTo(cx, cy).lineTo(cx, cy + sy * arm).stroke(primary, 2.0, 0.55)
                    t.moveTo(cx + sx * (arm + inset), cy + sy * inset).lineTo(cx + sx * inset, cy + sy * inset)
                        .lineTo(cx + sx * inset, cy + sy * (arm + inset)).stroke(primary, 1.0, 0.25)
                    if (idx % 2 == 0) t.rect(cx + sx * arm * 0.4 - 2.0, cy + sy * arm * 0.4 - 2.0, 4.0, 4.0).fill(secondary, 0.6)
                }
                val rulerY = bottom + inset
                t.moveTo(left + arm + 12.0, rulerY).lineTo(right - arm - 12.0, rulerY).stroke(primary, 1.0, 0.3)
                val ticks = 24
                val span = (hw - mx - arm - 12.0) * 2.0
                for (i in 0..ticks) {
                    val x = left + arm + 12.0 + (span * i) / ticks
                    val long = i % 6 == 0
                    t.moveTo(x, rulerY).lineTo(x, rulerY - (if (long) 8.0 else 4.0)).stroke(if (long) secondary else primary, 1.0, if (long) 0.55 else 0.3)
                }
                val sOff = SonnetRandom.posMod(seed, 7).toDouble()
                for (i in 0 until 5) {
                    val y = top + arm + 14.0 + i * ((hh - my - arm - 14.0) * 2.0) / 5.0
                    t.circle(left - 4.0, y, 1.5).fill(primary, 0.35)
                    t.circle(right + 4.0, y + sOff, 1.5).fill(primary, 0.35)
                }
            }
            2 -> {
                // marquee-strips
                for (d in intArrayOf(-1, 1)) {
                    val y = d * (hh - my)
                    t.moveTo(left, y).lineTo(right, y).stroke(primary, 2.0, 0.45)
                    t.moveTo(left, y + d * 6.0).lineTo(right, y + d * 6.0).stroke(primary, 1.0, 0.2)
                    t.rect(left, y - 3.0, 14.0, 6.0).fill(secondary, 0.55)
                    t.rect(right - 14.0, y - 3.0, 14.0, 6.0).fill(secondary, 0.55)
                    for (i in 1 until 18) {
                        if (i % 3 == 0) {
                            val x = left + ((right - left) * i) / 18.0
                            t.moveTo(x, y).lineTo(x, y + d * 6.0).stroke(primary, 1.0, 0.35)
                        }
                    }
                }
                drawCross(t, 0.0, top, 4.0, primary, 0.5)
                t.moveTo(-6.0, bottom - 14.0).lineTo(0.0, bottom - 8.0).lineTo(6.0, bottom - 14.0).stroke(secondary, 1.0, 0.6)
            }
            3 -> {
                // diagonal-corners
                val corner = kotlin.math.min(hw, hh) * 0.12
                val corners = arrayOf(
                    doubleArrayOf(left, top, 1.0, 1.0),
                    doubleArrayOf(right, top, -1.0, 1.0),
                    doubleArrayOf(left, bottom, 1.0, -1.0),
                    doubleArrayOf(right, bottom, -1.0, -1.0),
                )
                corners.forEachIndexed { idx, c ->
                    val cx = c[0]; val cy = c[1]; val sx = c[2]; val sy = c[3]
                    t.moveTo(cx + sx * corner, cy).lineTo(cx, cy).lineTo(cx, cy + sy * corner).lineTo(cx + sx * corner, cy).stroke(primary, 1.5, 0.5)
                    t.moveTo(cx + sx * corner * 0.55, cy).lineTo(cx, cy + sy * corner * 0.55).stroke(if (idx % 2 == 0) secondary else primary, 1.0, 0.4)
                    t.moveTo(cx + sx * corner * 0.3, cy).lineTo(cx, cy + sy * corner * 0.3).stroke(primary, 1.0, 0.25)
                }
                val barY = bottom - 12.0
                t.moveTo(left + corner + 10.0, barY).lineTo(right - corner - 10.0, barY).stroke(primary, 1.0, 0.3)
                for (i in 0 until 5) {
                    val x = left + corner + 30.0 + i * 26.0
                    val s = if (i == 2) 5.0 else 3.0
                    t.moveTo(x, barY - s).lineTo(x + s, barY).lineTo(x, barY + s).lineTo(x - s, barY).lineTo(x, barY - s)
                        .stroke(if (i == 2) secondary else primary, 1.0, 0.55)
                }
            }
            4 -> {
                // dotted-columns
                val rows = 14
                for (i in 0 until rows) {
                    val y = top + 10.0 + i * ((hh - my - 10.0) * 2.0) / (rows - 1)
                    val strong = i % 4 == 0
                    val col = if (strong) secondary else primary
                    val r = if (strong) 2.4 else 1.4
                    val a = if (strong) 0.6 else 0.3
                    t.circle(left, y, r).fill(col, a)
                    t.circle(right, y, r).fill(col, a)
                }
                t.moveTo(-18.0, 0.0).lineTo(18.0, 0.0).stroke(primary, 1.0, 0.22)
                t.moveTo(0.0, -18.0).lineTo(0.0, 18.0).stroke(primary, 1.0, 0.22)
                t.circle(0.0, 0.0, 6.0).stroke(primary, 1.0, 0.3)
                val barY = bottom - 8.0
                t.moveTo(left + 16.0, barY).lineTo(right - 16.0, barY).stroke(primary, 1.0, 0.3)
                drawCross(t, left + 8.0, barY, 3.0, primary, 0.5)
                drawCross(t, right - 8.0, barY, 3.0, primary, 0.5)
            }
            5 -> {
                // double-frame
                val gapX = (right - left) * 0.18
                val gapY = (bottom - top) * 0.22
                val cx = (left + right) * 0.5; val cy = (top + bottom) * 0.5
                t.moveTo(left, top).lineTo(cx - gapX * 0.5, top).stroke(primary, 2.0, 0.45)
                t.moveTo(cx + gapX * 0.5, top).lineTo(right, top).stroke(primary, 2.0, 0.45)
                t.moveTo(left, bottom).lineTo(cx - gapX * 0.5, bottom).stroke(primary, 2.0, 0.45)
                t.moveTo(cx + gapX * 0.5, bottom).lineTo(right, bottom).stroke(primary, 2.0, 0.45)
                t.moveTo(left, top).lineTo(left, cy - gapY * 0.5).stroke(primary, 2.0, 0.45)
                t.moveTo(left, cy + gapY * 0.5).lineTo(left, bottom).stroke(primary, 2.0, 0.45)
                t.moveTo(right, top).lineTo(right, cy - gapY * 0.5).stroke(primary, 2.0, 0.45)
                t.moveTo(right, cy + gapY * 0.5).lineTo(right, bottom).stroke(primary, 2.0, 0.45)
                val inset = 7.0
                t.rect(left + inset, top + inset, right - left - inset * 2.0, bottom - top - inset * 2.0).stroke(primary, 1.0, 0.18)
                val pts = arrayOf(left to top, right to top, left to bottom, right to bottom)
                pts.forEachIndexed { idx, (x, y) ->
                    t.rect(x - 3.0, y - 3.0, 6.0, 6.0).fill(if (idx % 2 == 0) secondary else primary, 0.6)
                }
                t.moveTo(cx - 5.0, top).lineTo(cx + 5.0, top).stroke(secondary, 3.0, 0.5)
                t.moveTo(cx - 5.0, bottom).lineTo(cx + 5.0, bottom).stroke(secondary, 3.0, 0.5)
            }
            6 -> {
                // ruler-frame
                val xTicks = 32; val yTicks = 18
                for (i in 0..xTicks) {
                    val x = left + ((right - left) * i) / xTicks
                    val major = i % 8 == 0; val mid = i % 4 == 0
                    val len = if (major) 12.0 else if (mid) 7.0 else 4.0
                    val col = if (major) secondary else primary
                    val a = if (major) 0.55 else 0.32
                    t.moveTo(x, top).lineTo(x, top + len).stroke(col, 1.0, a)
                    t.moveTo(x, bottom).lineTo(x, bottom - len).stroke(col, 1.0, a)
                }
                for (i in 0..yTicks) {
                    val y = top + ((bottom - top) * i) / yTicks
                    val major = i % 6 == 0
                    val len = if (major) 12.0 else if (i % 3 == 0) 7.0 else 4.0
                    val col = if (major) secondary else primary
                    val a = if (major) 0.55 else 0.32
                    t.moveTo(left, y).lineTo(left + len, y).stroke(col, 1.0, a)
                    t.moveTo(right, y).lineTo(right - len, y).stroke(col, 1.0, a)
                }
                t.circle(0.0, 0.0, 10.0).stroke(primary, 1.0, 0.25)
                t.circle(0.0, 0.0, 3.0).fill(secondary, 0.4)
            }
            7 -> {
                // arc-gauge
                val arcR = kotlin.math.min(hw, hh) * 0.11
                fun arcFrom(cx: Double, cy: Double, r: Double, st: Double, en: Double) =
                    t.moveTo(cx + cos(st) * r, cy + sin(st) * r).arc(cx, cy, r, st, en)
                val corners = arrayOf(
                    doubleArrayOf(left, top, 0.0, PI * 0.5),
                    doubleArrayOf(right, top, PI * 0.5, PI),
                    doubleArrayOf(right, bottom, PI, PI * 1.5),
                    doubleArrayOf(left, bottom, PI * 1.5, PI * 2.0),
                )
                corners.forEachIndexed { idx, c ->
                    arcFrom(c[0], c[1], arcR, c[2], c[3]).stroke(primary, 2.0, 0.5)
                    arcFrom(c[0], c[1], arcR * 0.72, c[2], c[3]).stroke(primary, 1.0, 0.25)
                    val mid = (c[2] + c[3]) * 0.5
                    t.circle(c[0] + cos(mid) * arcR, c[1] + sin(mid) * arcR, 2.0).fill(if (idx % 2 == 0) secondary else primary, 0.6)
                }
                t.circle(0.0, top, 2.0).fill(primary, 0.45)
                t.circle(left, 0.0, 2.0).fill(primary, 0.45)
                t.circle(right, 0.0, 2.0).fill(primary, 0.45)
                val gaugeY = bottom + arcR * 0.4
                val gaugeR = kotlin.math.min(hw, hh) * 0.16
                arcFrom(0.0, gaugeY, gaugeR, PI, PI * 2.0).stroke(primary, 1.5, 0.4)
                for (i in 0..8) {
                    val ang = PI + (i / 8.0) * PI
                    t.moveTo(cos(ang) * (gaugeR - 5.0), gaugeY + sin(ang) * (gaugeR - 5.0))
                        .lineTo(cos(ang) * gaugeR, gaugeY + sin(ang) * gaugeR)
                        .stroke(if (i % 4 == 0) secondary else primary, 1.0, 0.45)
                }
                val needle = PI + (SonnetRandom.posMod(seed, 100) / 100.0) * PI
                t.moveTo(0.0, gaugeY).lineTo(cos(needle) * (gaugeR - 8.0), gaugeY + sin(needle) * (gaugeR - 8.0)).stroke(secondary, 2.0, 0.6)
                t.circle(0.0, gaugeY, 2.5).fill(primary, 0.7)
            }
            else -> {
                // classic-cross (0)
                val s = 4.0
                drawCross(t, left, top, s, primary, 0.4)
                drawCross(t, right, top, s, primary, 0.4)
                drawCross(t, left, bottom, s, primary, 0.4)
                drawCross(t, right, bottom, s, primary, 0.4)
                for (i in 0 until 8) drawCross(t, left, top + i * 20.0 + 30.0, 3.0, primary, 0.3)
                val barY = bottom - 10.0
                t.moveTo(left + 20.0, barY).lineTo(right - 20.0, barY).stroke(primary, 1.0, 0.3)
                drawCross(t, left + 10.0, barY, 3.0, primary, 0.5)
                drawCross(t, left + 30.0, barY, 3.0, primary, 0.5)
                drawCross(t, right - 10.0, barY, 3.0, primary, 0.5)
                t.circle(0.0, barY, 2.0).fill(secondary, 0.8)
            }
        }
    }

    // --------------------------------------------------- 8 fixedGeo (0..7)

    private fun buildHatching(
        seed: Long, primary: Int,
        x: Double, y: Double, w: Double, h: Double, spacing: Double,
    ): SonnetAnimatedGraphics {
        val hatch = SonnetAnimatedGraphics(seed xor 0x48415443L)
        var i = -w
        while (i < w + h) {
            hatch.addClippedLine(x + i, y, x + i + h, y + h, x, y, w, h)
                .stroke(primary, 1.0, 0.15)
            i += spacing
        }
        return hatch
    }

    fun buildFixedGeo(
        variant: Int,
        radius: Double,
        seed: Long,
        primary: Int,
        secondary: Int,
    ): List<SonnetAnimatedGraphics> {
        val geo = SonnetAnimatedGraphics(seed xor 0x46495844L)
        val parts = ArrayList<SonnetAnimatedGraphics>(2)
        parts.add(geo)
        val accent = if (SonnetRandom.posMod(seed, 2) == 0) secondary else primary
        val dir = if (SonnetRandom.posMod(seed, 2) == 0) 1.0 else -1.0
        val r = radius
        fun addHatch(x: Double, y: Double, w: Double, h: Double, spacing: Double = 6.0) {
            parts.add(buildHatching(seed + parts.size * 31L, primary, x, y, w, h, spacing))
        }

        when (((variant % FIXED_GEO_VARIANT_COUNT) + FIXED_GEO_VARIANT_COUNT) % FIXED_GEO_VARIANT_COUNT) {
            1 -> {
                geo.rect(-r * 0.34, -r * 0.28, r * 0.12, r * 0.56).fill(accent, 0.65)
                geo.rect(-r * 0.34 + r * 0.035, -r * 0.28 + r * 0.035, r * 0.05, r * 0.49).fill(primary, 0.35)
                geo.rect(r * 0.06, -r * 0.34, r * 0.28, r * 0.68).stroke(primary, 2.0, 0.6)
                geo.rect(r * 0.06 + r * 0.04, -r * 0.34 + r * 0.04, r * 0.2, r * 0.6).stroke(primary, 1.0, 0.3)
                addHatch(-r * 0.14, -r * 0.2, r * 0.12, r * 0.4, 5.0)
            }
            2 -> {
                geo.circle(-r * 0.2, r * 0.12, r * 0.15).fill(accent, 0.7)
                geo.circle(-r * 0.2, r * 0.12, r * 0.06).fill(primary, 0.5)
                geo.circle(r * 0.14, -r * 0.06, r * 0.3).stroke(primary, 2.0, 0.6)
                geo.circle(r * 0.14, -r * 0.06, r * 0.22).stroke(primary, 1.0, 0.3)
                addHatch(r * 0.02, -r * 0.14, r * 0.24, r * 0.16, 5.0)
            }
            3 -> {
                val dr = r * 0.3; val cx = -r * 0.08 * dir
                geo.moveTo(cx, -dr).lineTo(cx + dr, 0.0).lineTo(cx, dr).lineTo(cx - dr, 0.0).lineTo(cx, -dr).stroke(primary, 2.0, 0.6)
                geo.moveTo(cx, -dr * 0.7).lineTo(cx + dr * 0.7, 0.0).lineTo(cx, dr * 0.7).lineTo(cx - dr * 0.7, 0.0).lineTo(cx, -dr * 0.7).stroke(primary, 1.0, 0.3)
                val sr = r * 0.11; val sx = r * 0.3 * dir; val sy = -r * 0.2
                geo.moveTo(sx, sy - sr).lineTo(sx + sr, sy).lineTo(sx, sy + sr).lineTo(sx - sr, sy).lineTo(sx, sy - sr).fill(accent, 0.7)
                addHatch(sx - sr * 0.8, r * 0.16, sr * 1.6, sr * 1.2, 4.0)
            }
            4 -> {
                geo.rect(-r * 0.36 * dir - r * 0.2, -r * 0.26, r * 0.56, r * 0.09).fill(accent, 0.7)
                geo.rect(-r * 0.28, -r * 0.06, r * 0.56, r * 0.16).stroke(primary, 2.0, 0.6)
                geo.rect(-r * 0.2 * dir, r * 0.2, r * 0.4, r * 0.045).fill(primary, 0.5)
                addHatch(r * 0.26 * dir, -r * 0.3, r * 0.12, r * 0.6, 5.0)
            }
            5 -> {
                val arm = r * 0.24; val thick = r * 0.07
                val x1 = -r * 0.3 * dir; val y1 = -r * 0.24
                geo.rect(x1 - (if (dir < 0.0) arm else 0.0), y1, arm, thick).fill(accent, 0.7)
                geo.rect(if (dir < 0.0) x1 - arm else x1, y1, thick, arm).fill(accent, 0.7)
                val x2 = r * 0.3 * dir; val y2 = r * 0.24
                geo.rect(if (dir < 0.0) x2 else x2 - arm, y2 - thick, arm, thick).fill(primary, 0.55)
                geo.rect(if (dir < 0.0) x2 + arm - thick else x2 - thick, y2 - arm, thick, arm).fill(primary, 0.55)
                geo.rect(-r * 0.13, -r * 0.13, r * 0.26, r * 0.26).stroke(primary, 2.0, 0.6)
                addHatch(-r * 0.09 * dir, r * 0.02, r * 0.16, r * 0.1, 4.0)
            }
            6 -> {
                val wx = -r * 0.14 * dir
                geo.moveTo(wx, -r * 0.3).lineTo(wx + r * 0.24, r * 0.02).lineTo(wx - r * 0.24, r * 0.02).lineTo(wx, -r * 0.3).fill(accent, 0.6)
                val hx = r * 0.16 * dir
                geo.moveTo(hx, r * 0.3).lineTo(hx + r * 0.24, -r * 0.02).lineTo(hx - r * 0.24, -r * 0.02).lineTo(hx, r * 0.3).stroke(primary, 2.0, 0.6)
                geo.moveTo(hx, r * 0.2).lineTo(hx + r * 0.15, 0.0).lineTo(hx - r * 0.15, 0.0).lineTo(hx, r * 0.2).stroke(primary, 1.0, 0.3)
                addHatch(-r * 0.3 * dir - r * 0.05, r * 0.1, r * 0.2, r * 0.18, 5.0)
            }
            7 -> {
                val cx = (SonnetRandom.posMod(seed, 3) - 1) * r * 0.08
                val arm = r * 0.17; val thick = r * 0.075
                geo.rect(cx - arm, -thick * 0.5, arm * 2.0, thick).fill(accent, 0.7)
                geo.rect(cx - thick * 0.5, -arm, thick, arm * 2.0).fill(accent, 0.7)
                geo.circle(cx, 0.0, r * 0.3).stroke(primary, 2.0, 0.6)
                geo.circle(cx, 0.0, r * 0.36).stroke(primary, 1.0, 0.25)
                addHatch(cx + r * 0.18, r * 0.14, r * 0.16, r * 0.16, 4.0)
            }
            else -> {
                geo.rect(-r * 0.4, -r * 0.2, r * 0.6, r * 0.15).fill(primary, 0.7)
                geo.rect(-r * 0.1, r * 0.1, r * 0.5, r * 0.3).stroke(primary, 2.0, 0.6)
                addHatch(-r * 0.3, -r * 0.4, r * 0.4, r * 0.25)
            }
        }
        return parts
    }
}
