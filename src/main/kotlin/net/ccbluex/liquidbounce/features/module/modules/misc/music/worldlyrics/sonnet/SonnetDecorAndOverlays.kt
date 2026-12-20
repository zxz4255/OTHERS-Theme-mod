/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Exact 1:1 ports of Sonnet's decorative and editorial overlay layers:
 * - 6 `backgroundDecor` arrangements x 10 particle shapes + 10 crisp vector theme icons
 * - 4 `frameDecor` unclosed animated corner-ornament frames (`0.4` seeded probability)
 * - 7 `textFixedGeo` behind-text print motifs (4 hollow + 3 solid)
 * - Rhythm-game lead-in `guides` (tapered star trail, weaving silk threads, HUD spline, burst shapes)
 * - 22-note D-minor 3/4 `La Folia` looping musical staff with playback cursor & `#` accidentals
 * - Asymmetric outer `frameOverlay` (`✦` star & partial perimeter marks)
 * - Editorial end-`credits` poster after final lyric
 * - Optional zero-shader `PostProcess` film grain, halftone dots, and radial vignette
 */
object SonnetDecorAndOverlays {

    private const val TAU = PI * 2.0
    const val BACKGROUND_DECOR_VARIANT_COUNT = 6
    const val FRAME_DECOR_PROBABILITY = 0.4
    const val FRAME_DECOR_VARIANTS = 4
    const val VECTOR_ICON_COUNT = 10

    // --------------------------------------------------- 1. BackgroundDecor (6 variants + 10 shapes + 10 vector icons)

    enum class DecorShape {
        SQUARE, DIAMOND, SPARKLE, PLUS, RING, TRIANGLE, HEXAGON, BAR, DOT, CHEVRON,
    }

    private val SHAPE_PALETTES = arrayOf(
        arrayOf(DecorShape.SQUARE, DecorShape.DIAMOND, DecorShape.SPARKLE),
        arrayOf(DecorShape.RING, DecorShape.HEXAGON, DecorShape.DOT),
        arrayOf(DecorShape.BAR, DecorShape.PLUS, DecorShape.SQUARE),
        arrayOf(DecorShape.TRIANGLE, DecorShape.DIAMOND, DecorShape.PLUS),
        arrayOf(DecorShape.DOT, DecorShape.RING, DecorShape.SPARKLE),
        arrayOf(DecorShape.CHEVRON, DecorShape.BAR, DecorShape.HEXAGON),
    )

    data class DecorParticle(
        val x: Double,
        val y: Double,
        val rotation: Double,
        val pSize: Double,
        val color: Int,
        val baseAlpha: Double,
        val shape: DecorShape,
        val iconIndex: Int, // -1 if geometric shape, 0..9 if vector theme icon
        val entryPhase: Double,
        val preferredDuration: Double,
        val phase: Double,
    )

    fun resolveBackgroundDecorVariant(seed: Long): Int =
        SonnetRandom.posMod(SonnetRandom.mixSeed(seed, 0xc2b2ae35L), BACKGROUND_DECOR_VARIANT_COUNT)

    private fun buildIconParticleIndices(iconCount: Int, particleCount: Int, seed: Long): IntArray {
        val out = IntArray(particleCount) { -1 }
        if (iconCount <= 0 || particleCount <= 0) return out
        val iconParticleCount = min(particleCount, max(ceil(particleCount / 4.0).toInt(), iconCount))
        var emitted = 0
        for (i in 0 until particleCount) {
            val prevBand = floor(i.toDouble() * iconParticleCount / particleCount).toInt()
            val curBand = floor((i + 1).toDouble() * iconParticleCount / particleCount).toInt()
            if (curBand != prevBand) {
                out[i] = SonnetRandom.posMod(seed + emitted.toLong(), iconCount)
                emitted++
            }
        }
        return out
    }

    fun buildBackgroundDecor(
        kind: SonnetShotKind,
        width: Double,
        height: Double,
        seed: Long,
        primary: Int,
        secondary: Int,
    ): List<DecorParticle> {
        val variant = resolveBackgroundDecorVariant(seed)
        val palette = SHAPE_PALETTES[variant]
        val count = if (kind == SonnetShotKind.TYPE_IMPACT) 24 else 12
        val iconSlots = buildIconParticleIndices(VECTOR_ICON_COUNT, count, seed)
        val totalIcons = iconSlots.count { it >= 0 }
        val hw = width * 0.5
        val hh = height * 0.5
        val radius = min(width, height)

        fun jitter(idx: Int, salt: Long, range: Double) = (SonnetRandom.hash01(seed, idx, salt) - 0.5) * range

        val out = ArrayList<DecorParticle>(count)
        var iconOrdinal = 0
        for (i in 0 until count) {
            val baseRot = SonnetRandom.hash01(seed, i, 11) * TAU
            val px: Double
            val py: Double
            val rot: Double
            when (variant) {
                1 -> {
                    val ring = i % 2
                    val rr = radius * (0.36 + ring * 0.26)
                    val ang = (i.toDouble() / count) * PI * 4.0 + jitter(i, 13, 0.35)
                    px = cos(ang) * rr; py = sin(ang) * rr * 0.86; rot = ang + PI * 0.5
                }
                2 -> {
                    val side = if (i % 2 == 0) -1.0 else 1.0
                    val t = (floor(i / 2.0) + 0.5) / max(1.0, floor(count / 2.0))
                    px = -hw + width * (0.06 + 0.88 * t) + jitter(i, 17, width * 0.03)
                    py = side * hh * 0.78 + jitter(i, 19, height * 0.05)
                    rot = if (side < 0.0) 0.0 else PI
                }
                3 -> {
                    val corner = i % 4
                    val sx = if (corner % 2 == 0) -1.0 else 1.0
                    val sy = if (corner < 2) -1.0 else 1.0
                    px = sx * hw * 0.68 + jitter(i, 23, width * 0.12)
                    py = sy * hh * 0.62 + jitter(i, 29, height * 0.12)
                    rot = baseRot
                }
                4 -> {
                    val cols = 6; val rows = 4
                    val col = i % cols; val row = (i / cols) % rows
                    px = -hw * 0.8 + (col.toDouble() / (cols - 1)) * hw * 1.6 + jitter(i, 31, width * 0.06)
                    py = -hh * 0.72 + (row.toDouble() / (rows - 1)) * hh * 1.44 + jitter(i, 37, height * 0.06)
                    rot = baseRot
                }
                5 -> {
                    val side = if (i % 2 == 0) -1.0 else 1.0
                    val t = (floor(i / 2.0) + 0.5) / max(1.0, ceil(count / 2.0))
                    px = side * hw * 0.74 + jitter(i, 41, width * 0.04)
                    py = -hh * 0.8 + t * hh * 1.6 + jitter(i, 43, height * 0.05)
                    rot = if (side < 0.0) PI else 0.0
                }
                else -> {
                    px = -hw + width * SonnetRandom.hash01(seed, i, 47)
                    py = -hh + height * SonnetRandom.hash01(seed, i, 53)
                    rot = baseRot
                }
            }

            val pSize = 4.0 + SonnetRandom.posMod(seed + i.toLong(), 12)
            val iconIdx = iconSlots[i]
            val color = if (i % 2 == 0) primary else secondary
            if (iconIdx >= 0) {
                val iconSeed = abs(seed + i * 17L)
                val ep = if (totalIcons <= 1) 0.12 else 0.04 + (iconOrdinal.toDouble() / (totalIcons - 1)) * 0.82
                iconOrdinal++
                out.add(
                    DecorParticle(
                        x = px, y = py, rotation = rot, pSize = pSize, color = color,
                        baseAlpha = 0.52, shape = DecorShape.SQUARE, iconIndex = iconIdx,
                        entryPhase = ep,
                        preferredDuration = 0.62 + (iconSeed % 4L) * 0.08,
                        phase = (iconSeed % 31L) * 0.2,
                    )
                )
            } else {
                out.add(
                    DecorParticle(
                        x = px, y = py, rotation = rot, pSize = pSize, color = color,
                        baseAlpha = 0.55 + SonnetRandom.hash01(seed, i, 59) * 0.3,
                        shape = palette[SonnetRandom.posMod(seed + i.toLong(), palette.size)],
                        iconIndex = -1, entryPhase = 0.0, preferredDuration = 0.5, phase = (i * 0.43),
                    )
                )
            }
        }
        return out
    }

    fun renderBackgroundDecor(
        canvas: SonnetCanvas,
        particles: List<DecorParticle>,
        time: Double,
        startTime: Double,
        endTime: Double,
        density: Double,
        onsetPopActive: Boolean,
        onsetK: Double,
        smoothedAudio: Double,
    ) {
        if (particles.isEmpty() || density <= 0.02) return
        val sceneDur = max(0.01, endTime - startTime)
        val elapsed = time - startTime
        val visibleCount = ceil(particles.size * density.coerceIn(0.0, 1.0)).toInt().coerceAtMost(particles.size)
        val onsetScale = if (onsetPopActive) SonnetBeatFx.resolveIconPopScale(onsetK) else 1.0

        for (i in 0 until visibleCount) {
            val pt = particles[i]
            canvas.push()
            canvas.translate(pt.x, pt.y)
            canvas.rotate(pt.rotation)

            if (pt.iconIndex >= 0) {
                val entryDur = min(max(0.01, pt.preferredDuration), min(max(0.08, sceneDur * 0.18), sceneDur))
                val entryDelay = SonnetMotion.clamp01(pt.entryPhase) * max(0.0, sceneDur - entryDur)
                val ep = SonnetMotion.clamp01((elapsed - entryDelay) / entryDur)
                val eased = 1.0 - (1.0 - ep).pow(3.0)
                if (eased > 0.01) {
                    val loopPulse = (sin(elapsed * PI * 0.7 + pt.phase) + 1.0) * 0.5
                    val audioScale = if (onsetPopActive) onsetScale else 1.0 + smoothedAudio * 0.42
                    val totalScale = (0.4 + 0.6 * eased) * audioScale * (1.0 + loopPulse * 0.025)
                    val alphaLift = if (onsetPopActive) 0.86 + onsetK * 0.24 else 0.72 + smoothedAudio * 0.38
                    val a = min(1.0, pt.baseAlpha * eased * alphaLift)
                    canvas.scale(totalScale)
                    drawVectorIcon(canvas, pt.iconIndex, pt.pSize * 2.55, pt.color, a)
                }
            } else {
                val rawFade = SonnetMotion.clamp01((elapsed - i * 0.025) / 0.45)
                val shapeFade = 1.0 - (1.0 - rawFade).pow(3.0)
                if (shapeFade > 0.01) {
                    drawDecorShape(canvas, pt.shape, pt.pSize, pt.color, pt.baseAlpha * shapeFade)
                }
            }
            canvas.pop()
        }
    }

    private fun drawDecorShape(c: SonnetCanvas, shape: DecorShape, s: Double, col: Int, a: Double) {
        when (shape) {
            DecorShape.DIAMOND -> c.fillQuad(0.0, -s, s, 0.0, 0.0, s, -s, 0.0, col, a * 0.85)
            DecorShape.SPARKLE -> {
                val r = s * 1.5; val m = s * 0.26
                val pts = doubleArrayOf(
                    0.0, -r, m, -m, r, 0.0, m, m,
                    0.0, r, -m, m, -r, 0.0, -m, -m,
                )
                c.fillPolygon(pts, 8, col, min(1.0, a * 1.15))
            }
            DecorShape.PLUS -> {
                val arm = s * 0.34
                c.fillRect(-s, -arm, s * 2.0, arm * 2.0, col, a * 0.9)
                c.fillRect(-arm, -s, arm * 2.0, s * 2.0, col, a * 0.9)
            }
            DecorShape.RING -> c.strokeArc(0.0, 0.0, s, 0.0, TAU, max(1.0, s * 0.22), col, a * 0.9)
            DecorShape.TRIANGLE -> c.fillTri(0.0, -s, s * 0.9, s * 0.7, -s * 0.9, s * 0.7, col, a * 0.85)
            DecorShape.HEXAGON -> {
                val pts = DoubleArray(12)
                for (j in 0 until 6) {
                    val ang = j * PI / 3.0
                    pts[j * 2] = sin(ang) * s; pts[j * 2 + 1] = -cos(ang) * s
                }
                c.strokePolyline(pts, 6, closed = true, width = max(1.0, s * 0.16), rgb = col, alpha = a)
            }
            DecorShape.BAR -> c.fillRect(-s, -s * 0.18, s * 2.0, s * 0.36, col, a * 0.85)
            DecorShape.DOT -> c.fillCircle(0.0, 0.0, s * 0.34, col, a)
            DecorShape.CHEVRON -> {
                val pts = doubleArrayOf(-s * 0.5, -s * 0.55, s * 0.35, 0.0, -s * 0.5, s * 0.55)
                c.strokePolyline(pts, 3, closed = false, width = max(1.5, s * 0.2), rgb = col, alpha = a)
            }
            DecorShape.SQUARE -> c.fillRect(-s * 0.5, -s * 0.5, s, s, col, a)
        }
    }

    /** 10 clean stroke-only Lucide-style vector theme icons (no external SVG files needed). */
    private fun drawVectorIcon(c: SonnetCanvas, idx: Int, r: Double, col: Int, a: Double) {
        val sw = max(1.4, r * 0.095)
        when (idx % VECTOR_ICON_COUNT) {
            0 -> {
                // Flower (6 petals + center ring)
                c.strokeArc(0.0, 0.0, r * 0.25, 0.0, TAU, sw, col, a)
                for (k in 0 until 6) {
                    val ang = k * PI / 3.0
                    c.strokeArc(cos(ang) * r * 0.52, sin(ang) * r * 0.52, r * 0.28, 0.0, TAU, sw, col, a * 0.9)
                }
            }
            1 -> {
                // Sparkles (4-point star + companion star)
                val pts = doubleArrayOf(0.0, -r * 0.85, r * 0.22, -r * 0.22, r * 0.85, 0.0, r * 0.22, r * 0.22, 0.0, r * 0.85, -r * 0.22, r * 0.22, -r * 0.85, 0.0, -r * 0.22, -r * 0.22)
                c.strokePolyline(pts, 8, closed = true, width = sw, rgb = col, alpha = a)
                c.strokeLine(r * 0.58, -r * 0.78, r * 0.58, -r * 0.42, sw * 0.8, col, a * 0.8)
                c.strokeLine(r * 0.40, -r * 0.60, r * 0.76, -r * 0.60, sw * 0.8, col, a * 0.8)
            }
            2 -> {
                // Music note (beamed eighth notes)
                c.strokeArc(-r * 0.42, r * 0.48, r * 0.22, 0.0, TAU, sw, col, a)
                c.strokeArc(r * 0.36, r * 0.34, r * 0.22, 0.0, TAU, sw, col, a)
                val stem = doubleArrayOf(-r * 0.20, r * 0.48, -r * 0.20, -r * 0.52, r * 0.58, -r * 0.68, r * 0.58, r * 0.34)
                c.strokePolyline(stem, 4, closed = false, width = sw, rgb = col, alpha = a)
            }
            3 -> {
                // Crescent Moon
                c.strokeArc(0.0, 0.0, r * 0.72, -PI * 0.35, PI * 0.85, sw, col, a)
                c.strokeArc(r * 0.32, -r * 0.22, r * 0.58, PI * 0.22, PI * 0.92, sw, col, a * 0.9)
            }
            4 -> {
                // Compass
                c.strokeArc(0.0, 0.0, r * 0.78, 0.0, TAU, sw, col, a)
                val needle = doubleArrayOf(r * 0.42, -r * 0.42, r * 0.14, r * 0.14, -r * 0.42, r * 0.42, -r * 0.14, -r * 0.14)
                c.strokePolyline(needle, 4, closed = true, width = sw, rgb = col, alpha = a)
            }
            5 -> {
                // Feather / Leaf
                c.strokeArc(-r * 0.05, r * 0.05, r * 0.72, -PI * 0.7, PI * 0.1, sw, col, a)
                c.strokeArc(r * 0.05, -r * 0.05, r * 0.72, PI * 0.3, PI * 1.1, sw, col, a)
                c.strokeLine(-r * 0.65, r * 0.65, r * 0.55, -r * 0.55, sw, col, a * 0.85)
            }
            6 -> {
                // Sun
                c.strokeArc(0.0, 0.0, r * 0.36, 0.0, TAU, sw, col, a)
                for (k in 0 until 8) {
                    val ang = k * PI / 4.0
                    c.strokeLine(cos(ang) * r * 0.56, sin(ang) * r * 0.56, cos(ang) * r * 0.82, sin(ang) * r * 0.82, sw, col, a)
                }
            }
            7 -> {
                // Gem / Faceted Crystal
                val outer = doubleArrayOf(-r * 0.48, -r * 0.58, r * 0.48, -r * 0.58, r * 0.80, -r * 0.08, 0.0, r * 0.76, -r * 0.80, -r * 0.08)
                c.strokePolyline(outer, 5, closed = true, width = sw, rgb = col, alpha = a)
                c.strokeLine(-r * 0.80, -r * 0.08, r * 0.80, -r * 0.08, sw * 0.8, col, a * 0.75)
                c.strokeLine(-r * 0.25, -r * 0.08, 0.0, r * 0.76, sw * 0.7, col, a * 0.65)
                c.strokeLine(r * 0.25, -r * 0.08, 0.0, r * 0.76, sw * 0.7, col, a * 0.65)
            }
            8 -> {
                // Hourglass
                c.strokeLine(-r * 0.55, -r * 0.75, r * 0.55, -r * 0.75, sw, col, a)
                c.strokeLine(-r * 0.55, r * 0.75, r * 0.55, r * 0.75, sw, col, a)
                val glass = doubleArrayOf(-r * 0.45, -r * 0.75, r * 0.45, r * 0.75, -r * 0.45, r * 0.75, r * 0.45, -r * 0.75)
                c.strokePolyline(glass, 4, closed = true, width = sw, rgb = col, alpha = a * 0.9)
            }
            else -> {
                // Orbit / Atom Ring
                c.strokeArc(0.0, 0.0, r * 0.22, 0.0, TAU, sw, col, a)
                c.strokeArc(0.0, 0.0, r * 0.74, -PI * 0.2, PI * 1.15, sw, col, a * 0.85)
                c.fillCircle(r * 0.64, -r * 0.38, r * 0.14, col, a)
            }
        }
    }

    // --------------------------------------------------- 2. FrameDecor (4 unclosed corner-ornament frames)

    data class FrameDecorPlan(
        val x: Double,
        val y: Double,
        val rotation: Double,
        val halfW: Double,
        val halfH: Double,
        val cornerGap: Double,
        val pad: Double,
        val strokeWidth: Double,
        val variant: Int,
        val color: Int,
        val startTime: Double,
        val endTime: Double,
    )

    fun buildFrameDecor(
        segment: SonnetSemanticSegment,
        placement: SonnetTypographyPlacement,
        theme: SonnetTheme,
        fontSize: Double,
        shotStartTime: Double,
        shotEndTime: Double,
        firstGlyphStartTime: Double,
    ): FrameDecorPlan? {
        if (placement.role == SonnetSegmentRole.DECORATION || segment.text == "♪") return null
        val hash = SonnetRandom.hashSeed("${segment.text}:${segment.startOffset}:${segment.endOffset}:frame-decor")
        val applied = (hash and 1023L) / 1024.0 < FRAME_DECOR_PROBABILITY
        if (!applied) return null
        val variant = ((hash ushr 10) % FRAME_DECOR_VARIANTS.toLong()).toInt()

        val qt = (placement.rotation / (PI * 0.5)).roundToInt()
        val oddQt = abs(placement.rotation - qt * PI * 0.5) < 1e-6 && abs(qt % 2) == 1
        val lw = if (oddQt) placement.measuredHeight else placement.measuredWidth
        val lh = if (oddQt) placement.measuredWidth else placement.measuredHeight
        val pad = SonnetMotion.clamp(fontSize * 0.22, 8.0, 20.0)
        val halfW = lw * 0.5 + pad
        val halfH = lh * 0.5 + pad
        val cornerGap = SonnetMotion.clamp(min(halfW, halfH) * (if (variant == 1) 0.42 else 0.3), 6.0, 30.0)
        val base = theme.primaryColor
        val dimColor = ((((base ushr 16) and 0xFF) * 0.55).roundToInt() shl 16) or
            ((((base ushr 8) and 0xFF) * 0.55).roundToInt() shl 8) or
            (((base and 0xFF) * 0.55).roundToInt())
        val growDur = SonnetTypography.resolveGlyphMotionDuration(shotStartTime, shotEndTime) * 1.25
        return FrameDecorPlan(
            x = placement.x, y = placement.y, rotation = placement.rotation,
            halfW = halfW, halfH = halfH, cornerGap = cornerGap, pad = pad,
            strokeWidth = SonnetMotion.clamp(fontSize * 0.03, 1.2, 2.2),
            variant = variant, color = dimColor,
            startTime = firstGlyphStartTime, endTime = firstGlyphStartTime + growDur,
        )
    }

    fun renderFrameDecor(c: SonnetCanvas, plan: FrameDecorPlan, time: Double, alphaScale: Double = 1.0) {
        val dur = max(0.001, plan.endTime - plan.startTime)
        val raw = SonnetMotion.clamp01((time - plan.startTime) / dur)
        val eased = SonnetMotion.easeExpoOut(raw)
        if (eased <= 0.005 || alphaScale <= 0.002) return

        val corners = arrayOf(
            doubleArrayOf(-plan.halfW, -plan.halfH, -1.0, -1.0),
            doubleArrayOf(plan.halfW, -plan.halfH, 1.0, -1.0),
            doubleArrayOf(plan.halfW, plan.halfH, 1.0, 1.0),
            doubleArrayOf(-plan.halfW, plan.halfH, -1.0, 1.0),
        )
        fun sideEnds(side: Int): DoubleArray {
            val f = corners[side]; val t = corners[(side + 1) % 4]
            val ix = if (t[0] == f[0]) 0.0 else plan.cornerGap * (if (t[0] > f[0]) 1.0 else -1.0)
            val iy = if (t[1] == f[1]) 0.0 else plan.cornerGap * (if (t[1] > f[1]) 1.0 else -1.0)
            return doubleArrayOf(f[0] + ix, f[1] + iy, t[0] - ix, t[1] - iy)
        }
        fun ornProg(cornerIdx: Int) = SonnetMotion.easeElasticOut(SonnetMotion.clamp01((eased - 0.35 - cornerIdx * 0.14) / 0.3))

        c.push()
        c.translate(plan.x, plan.y)
        c.rotate(plan.rotation)
        c.multiplyAlpha(alphaScale)

        val col = plan.color
        val sw = plan.strokeWidth
        val dashed = plan.variant == 3
        for (side in 0 until 4) {
            val sp = SonnetMotion.clamp01((eased - side * 0.2) / 0.4)
            if (sp <= 0.0) continue
            val e = sideEnds(side)
            val tx = e[0] + (e[2] - e[0]) * sp
            val ty = e[1] + (e[3] - e[1]) * sp
            if (!dashed) {
                c.strokeLine(e[0], e[1], tx, ty, sw, col, 0.85)
            } else {
                val len = hypot(e[2] - e[0], e[3] - e[1])
                if (len < 1.0) continue
                val ux = (e[2] - e[0]) / len; val uy = (e[3] - e[1]) / len
                val dash = SonnetMotion.clamp(plan.pad * 0.6, 5.0, 8.0)
                val gap = dash * 0.7
                val traced = len * sp
                var off = 0.0
                while (off + dash <= traced + 0.001) {
                    c.strokeLine(e[0] + ux * off, e[1] + uy * off, e[0] + ux * (off + dash), e[1] + uy * (off + dash), sw, col, 0.85)
                    off += dash + gap
                }
            }
        }

        when (plan.variant) {
            0 -> {
                val arm = SonnetMotion.clamp(plan.pad * 0.8, 5.0, 12.0)
                corners.forEachIndexed { idx, cn ->
                    val op = ornProg(idx); if (op <= 0.02) return@forEachIndexed
                    val ix = cn[0] + cn[2] * 3.0; val iy = cn[1] + cn[3] * 3.0
                    c.strokePolyline(doubleArrayOf(ix + cn[2] * arm * op, iy, ix, iy, ix, iy + cn[3] * arm * op), 3, false, sw, col, 0.9 * min(1.0, op))
                }
            }
            1 -> {
                val rad = SonnetMotion.clamp(plan.pad * 0.55, 4.0, 9.0)
                corners.forEachIndexed { idx, cn ->
                    val op = ornProg(idx); if (op <= 0.02) return@forEachIndexed
                    val petal = rad * 0.44 * op
                    c.fillCircle(cn[0] - rad, cn[1], petal, col, 0.8)
                    c.fillCircle(cn[0] + rad, cn[1], petal, col, 0.8)
                    c.fillCircle(cn[0], cn[1] - rad, petal, col, 0.8)
                    c.fillCircle(cn[0], cn[1] + rad, petal, col, 0.8)
                    c.fillCircle(cn[0], cn[1], rad * 0.3 * op, 0xFFFFFF, 0.5)
                }
            }
            2 -> {
                val arm = SonnetMotion.clamp(plan.pad, 6.0, 14.0)
                corners.forEachIndexed { idx, cn ->
                    val op = ornProg(idx); if (op <= 0.02) return@forEachIndexed
                    val ix = cn[0] + cn[2] * 2.5; val iy = cn[1] + cn[3] * 2.5
                    c.strokePolyline(doubleArrayOf(ix + cn[2] * arm * op, iy, ix, iy, ix, iy + cn[3] * arm * op), 3, false, sw * 1.4, col, 0.9)
                    c.strokePolyline(doubleArrayOf(ix + cn[2] * (arm * op + 4.0), iy + cn[3] * 4.0, ix + cn[2] * 4.0, iy + cn[3] * 4.0, ix + cn[2] * 4.0, iy + cn[3] * (arm * op + 4.0)), 3, false, sw * 0.8, col, 0.5)
                }
                val dm = SonnetMotion.clamp(plan.pad * 0.45, 3.5, 7.0)
                for (side in 0 until 4) {
                    val op = ornProg(side); if (op <= 0.02) continue
                    val e = sideEnds(side)
                    val mx = (e[0] + e[2]) * 0.5; val my = (e[1] + e[3]) * 0.5; val sz = dm * op
                    c.fillQuad(mx, my - sz, mx + sz, my, mx, my + sz, mx - sz, my, col, 0.85)
                }
            }
            else -> {
                val size = SonnetMotion.clamp(plan.pad * 0.65, 5.0, 11.0)
                val offset = 4.0
                val invSqrt2 = 0.7071067811865476
                corners.forEachIndexed { idx, cn ->
                    val op = ornProg(idx); if (op <= 0.02) return@forEachIndexed
                    val dx = cn[2] * invSqrt2; val dy = cn[3] * invSqrt2
                    val px = -dy; val py = dx
                    val bx = cn[0] + dx * offset; val by = cn[1] + dy * offset
                    val tx = cn[0] + dx * (offset + size * op); val ty = cn[1] + dy * (offset + size * op)
                    val half = size * 0.7 * op
                    c.fillTri(tx, ty, bx + px * half, by + py * half, bx - px * half, by - py * half, col, 0.85)
                    c.fillCircle(cn[0], cn[1], sw, col, 0.9)
                }
            }
        }
        c.pop()
    }

    // --------------------------------------------------- 3. TextFixedGeo (7 variants behind text)

    enum class TextFixedGeoVariant {
        STRAIGHT_FRAME, ROTATED_FRAME, ORBIT_CROSSHAIR, SPLIT_ARCHES,
        ORB_HATCH, MUSIC_STEPS, BENT_LINES,
    }

    data class TextFixedGeoItem(
        val x: Double,
        val y: Double,
        val width: Double,
        val height: Double,
        val fontSize: Double,
        val variant: TextFixedGeoVariant,
        val color: Int,
        val secondary: Int,
        val accent: Int,
        val alpha: Double,
        val isChorus: Boolean,
        val seedEven: Boolean,
        val startTime: Double,
        val settleTime: Double,
    )

    private val HOLLOW_TEXT_GEO = arrayOf(
        TextFixedGeoVariant.STRAIGHT_FRAME,
        TextFixedGeoVariant.ROTATED_FRAME,
        TextFixedGeoVariant.ORBIT_CROSSHAIR,
        TextFixedGeoVariant.SPLIT_ARCHES,
    )
    private val SOLID_TEXT_GEO = arrayOf(
        TextFixedGeoVariant.ORB_HATCH,
        TextFixedGeoVariant.MUSIC_STEPS,
        TextFixedGeoVariant.BENT_LINES,
    )

    fun buildTextFixedGeo(
        seed: Long,
        x: Double,
        y: Double,
        isChorus: Boolean,
        fontSize: Double,
        layoutWidth: Double,
        theme: SonnetTheme,
        startTime: Double,
        settleTime: Double,
    ): TextFixedGeoItem {
        val variant = if (isChorus) {
            val cs = SonnetRandom.posMod(seed, 10)
            if (cs < 9) {
                HOLLOW_TEXT_GEO[SonnetRandom.posMod(seed / 10L + cs, 4)]
            } else {
                SOLID_TEXT_GEO[SonnetRandom.posMod(seed / 10L, 3)]
            }
        } else {
            val lt = SonnetRandom.posMod(seed, 4)
            if (lt == 1 || lt == 2) {
                HOLLOW_TEXT_GEO[SonnetRandom.posMod(seed / 4L + lt, 4)]
            } else {
                SOLID_TEXT_GEO[SonnetRandom.posMod(seed / 4L, 3)]
            }
        }
        val even = SonnetRandom.posMod(seed, 2) == 0
        val color = if (even) theme.primaryColor else theme.secondaryColor
        val alpha = (if (isChorus) 0.4 else 0.25) + SonnetRandom.posMod(seed, 10) * 0.03
        val sc = if (isChorus) 1.5 + SonnetRandom.posMod(seed, 5) * 0.3 else 1.0
        val w = max(fontSize * 2.5 * sc, layoutWidth * 0.12 * sc)
        val h = max(fontSize * 1.8 * sc, layoutWidth * 0.08 * sc)
        return TextFixedGeoItem(x, y, w, h, fontSize, variant, color, theme.secondaryColor, theme.accentColor, alpha, isChorus, even, startTime, settleTime)
    }

    fun renderTextFixedGeo(c: SonnetCanvas, item: TextFixedGeoItem, revealAlpha: Double) {
        val a = item.alpha * revealAlpha
        if (a <= 0.002) return
        val w = item.width; val h = item.height
        c.push()
        c.translate(item.x, item.y)
        when (item.variant) {
            TextFixedGeoVariant.STRAIGHT_FRAME -> {
                c.strokeRect(-w * 0.5, -h * 0.5, w, h, max(1.5, item.fontSize * 0.02), item.color, a)
                if (item.isChorus && item.seedEven) {
                    c.strokeRect(-w * 0.6, -h * 0.6, w * 1.2, h * 1.2, 1.0, item.color, a * 0.5)
                }
            }
            TextFixedGeoVariant.ROTATED_FRAME -> {
                c.rotate(PI * 0.25)
                val fw = w * 0.8; val fh = h * 0.8
                c.strokeRect(-fw * 0.5, -fh * 0.5, fw, fh, max(1.5, item.fontSize * 0.02), item.color, a)
                if (item.isChorus && item.seedEven) {
                    c.strokeRect(-fw * 0.6, -fh * 0.6, fw * 1.2, fh * 1.2, 1.0, item.color, a * 0.5)
                }
            }
            TextFixedGeoVariant.ORBIT_CROSSHAIR -> {
                val r = min(w, h) * 0.46
                c.strokeArc(0.0, 0.0, r, 0.0, TAU, 1.5, item.color, a)
                c.strokeArc(-w * 0.17, 0.0, r * 0.72, 0.0, TAU, 1.0, item.secondary, a * 0.72)
                c.strokeArc(w * 0.17, 0.0, r * 0.72, 0.0, TAU, 1.0, item.secondary, a * 0.72)
                c.strokeLine(-w * 0.62, 0.0, w * 0.62, 0.0, 1.0, item.color, a * 0.64)
                c.strokeLine(0.0, -h * 0.62, 0.0, h * 0.62, 1.0, item.color, a * 0.64)
            }
            TextFixedGeoVariant.SPLIT_ARCHES -> {
                val hw = w * 0.46; val ar = min(w * 0.34, h * 0.52)
                intArrayOf(-1, 1).forEachIndexed { idx, d ->
                    val x = d * hw * 0.42
                    val c1 = if (idx == 0) item.color else item.secondary
                    val c2 = if (idx == 0) item.secondary else item.color
                    val r1 = ar * 0.72; val r2 = ar * 0.48
                    c.strokeLine(x - r1, h * 0.42, x - r1, 0.0, 1.5, c1, a)
                    c.strokeArc(x, 0.0, r1, PI, TAU, 1.5, c1, a)
                    c.strokeLine(x + r1, 0.0, x + r1, h * 0.42, 1.5, c1, a)
                    c.strokeLine(x - r2, h * 0.42, x - r2, 0.0, 1.0, c2, a * 0.58)
                    c.strokeArc(x, 0.0, r2, PI, TAU, 1.0, c2, a * 0.58)
                    c.strokeLine(x + r2, 0.0, x + r2, h * 0.42, 1.0, c2, a * 0.58)
                }
                c.strokeLine(-hw, h * 0.42, hw, h * 0.42, 2.0, item.color, a * 0.72)
            }
            TextFixedGeoVariant.MUSIC_STEPS -> {
                val hs = doubleArrayOf(0.24, 0.35, 0.2, 0.82, 0.3, 0.1, 0.23, 0.16)
                val sp = w / (hs.size + 1)
                hs.forEachIndexed { idx, hr ->
                    val x = -w * 0.5 + sp * (idx + 1)
                    val base = h * (0.12 - idx * 0.035)
                    val col = if (idx % 2 == 0) item.accent else item.secondary
                    c.strokeLine(x - sp * 0.12, base - h * hr * 0.5, x + sp * 0.12, base + h * hr * 0.5, max(2.0, h * 0.025), col, a * 0.52)
                }
            }
            TextFixedGeoVariant.BENT_LINES -> {
                for (idx in 0 until 5) {
                    val x = -w * 0.34 + idx * w * 0.17
                    val topY = -h * (0.42 - idx * 0.035)
                    val elbY = -h * (0.08 - idx * 0.025)
                    val botY = h * (0.35 + idx * 0.035)
                    val col = if (idx % 2 == 0) item.accent else item.secondary
                    c.strokePolyline(doubleArrayOf(x - w * 0.16, topY, x, elbY, x - w * 0.015, botY), 3, false, max(2.0, h * 0.022), col, a * 0.52)
                }
            }
            TextFixedGeoVariant.ORB_HATCH -> {
                val r = w * 0.5
                c.fillCircle(0.0, 0.0, r, item.color, a * 0.15)
                val sp = max(4.0, w * 0.05)
                var off = -r
                while (off < r) {
                    val lh = sqrt(max(0.0, r * r - off * off))
                    c.strokeLine(off + r * 0.4, -lh + r * 0.4, off + r * 0.4, lh + r * 0.4, 1.5, item.color, a * 0.6)
                    off += sp
                }
            }
        }
        c.pop()
    }

    // --------------------------------------------------- 4. Lead-in Guides (rhythm-game star trail + silk threads)

    data class GuideShape(val type: Int, val size: Double, val angle: Double, val speed: Double, val rotSpeed: Double)
    data class SilkTrail(
        val p0x: Double, val p0y: Double, val p1x: Double, val p1y: Double,
        val p2x: Double, val p2y: Double, val p3x: Double, val p3y: Double,
        val delay: Double,
    )
    data class RectSpline(val p0x: Double, val p0y: Double, val p1x: Double, val p1y: Double, val thickness: Double, val delay: Double, val duration: Double)

    data class GuidePlan(
        val x: Double,
        val y: Double,
        val startX: Double,
        val startY: Double,
        val isHero: Boolean,
        val color: Int,
        val strokeAlpha: Double,
        val startTime: Double,
        val endTime: Double,
        val shapes: List<GuideShape>,
        val trails: List<SilkTrail>,
        val spline: RectSpline?,
    )

    fun buildGuide(
        segment: SonnetSemanticSegment,
        placement: SonnetTypographyPlacement,
        theme: SonnetTheme,
        fontSize: Double,
        textStartTime: Double = segment.startTime,
    ): GuidePlan {
        val isHero = SonnetTypography.isEmphasisRole(placement.role)
        val fallbackDir = if (placement.timingPhase < 0.5) -1.0 else 1.0
        val startX = if (abs(placement.enterX) > 0.01) placement.enterX else fallbackDir * fontSize * 1.8
        val startY = if (abs(placement.enterY) > 0.01) placement.enterY else -fontSize * 0.9
        val color = if (isHero) theme.accentColor else theme.secondaryColor
        val leadDur = min(0.38, max(0.2, 0.18 + (segment.endTime - segment.startTime) * 0.1))

        val rng = SonnetRandom.Rng(SonnetRandom.hashSeed("${segment.text}:${segment.startOffset}:${placement.segmentIndex}:guide"))
        val numShapes = if (isHero) 6 else 3
        val shapes = List(numShapes) {
            GuideShape(
                type = rng.nextInt(4),
                size = (if (isHero) 3.0 else 1.5) + rng.next() * 3.5,
                angle = rng.next() * TAU,
                speed = (15.0 + rng.next() * 45.0) * (if (isHero) 1.0 else 0.7),
                rotSpeed = (rng.next() - 0.5) * 8.0,
            )
        }
        val trails = ArrayList<SilkTrail>(2)
        if (isHero || rng.next() > 0.4) {
            val d = if (rng.next() > 0.5) 1.0 else -1.0
            val yOff = (rng.next() - 0.5) * fontSize * 0.8
            trails.add(
                SilkTrail(
                    -d * fontSize * 2.5, yOff + fontSize * 1.5,
                    -d * fontSize * 0.8, yOff - fontSize * 2.0,
                    d * fontSize * 0.8, yOff + fontSize * 2.0,
                    d * fontSize * 2.5, yOff - fontSize * 1.5,
                    rng.next() * 0.15,
                )
            )
        }
        if (isHero || rng.next() > 0.6) {
            val d = if (rng.next() > 0.5) 1.0 else -1.0
            trails.add(
                SilkTrail(
                    -fontSize * 2.0, -d * fontSize * 1.8,
                    fontSize * 2.0, d * fontSize * 1.8,
                    -fontSize * 2.0, d * fontSize * 1.8,
                    fontSize * 2.0, -d * fontSize * 1.8,
                    rng.next() * 0.1,
                )
            )
        }
        val spline = if (rng.next() > 0.4) {
            val len = fontSize * (1.2 + rng.next() * 1.5)
            val thick = (if (isHero) 6.0 else 3.0) + rng.next() * 8.0
            val ang = (rng.next() - 0.5) * PI
            val rx = (rng.next() - 0.5) * fontSize * 1.2
            val ry = (rng.next() - 0.5) * fontSize * 1.2
            RectSpline(rx, ry, rx + cos(ang) * len, ry + sin(ang) * len, thick, rng.next() * 0.15, 0.25 + rng.next() * 0.2)
        } else null

        return GuidePlan(
            x = placement.x, y = placement.y,
            startX = startX, startY = startY,
            isHero = isHero, color = color,
            strokeAlpha = if (isHero) 0.82 else 0.55,
            startTime = textStartTime - leadDur,
            endTime = textStartTime + 0.65,
            shapes = shapes, trails = trails, spline = spline,
        )
    }

    private fun bezier(p0: Double, p1: Double, p2: Double, p3: Double, t: Double): Double {
        val mt = 1.0 - t
        return mt * mt * mt * p0 + 3.0 * mt * mt * t * p1 + 3.0 * mt * t * t * p2 + t * t * t * p3
    }

    fun renderGuide(c: SonnetCanvas, g: GuidePlan, time: Double, alphaScale: Double = 1.0) {
        if (time < g.startTime || time > g.endTime || alphaScale <= 0.002) return
        val progress = SonnetMotion.clamp01((time - g.startTime) / max(0.001, g.endTime - g.startTime))
        val drawProg = SonnetMotion.clamp01(progress / 0.35)
        val fadeOut = 1.0 - SonnetMotion.clamp01((progress - 0.4) / 0.3)
        val burstFade = 1.0 - SonnetMotion.clamp01((progress - 0.3) / 0.7)
        if (fadeOut <= 0.002 && burstFade <= 0.002) return

        c.push()
        c.translate(g.x, g.y)
        c.multiplyAlpha(alphaScale)

        val p0x = g.startX; val p0y = g.startY
        val p1x = g.startX * 0.6; val p1y = g.startY * 0.4
        val p2x = g.startX * 0.2; val p2y = g.startY * 0.1

        // Main tapered star lead-in trail
        if (drawProg > 0.0 && fadeOut > 0.002) {
            val steps = 16
            var px = p0x; var py = p0y
            for (i in 1..steps) {
                val frac = i.toDouble() / steps
                val t = frac * drawProg
                val nx = bezier(p0x, p1x, p2x, 0.0, t)
                val ny = bezier(p0y, p1y, p2y, 0.0, t)
                val intensity = frac * frac
                val sa = min(1.0, intensity * g.strokeAlpha * fadeOut * 1.6)
                val sw = (if (g.isHero) 2.5 else 1.5) + intensity * (if (g.isHero) 5.0 else 3.0)
                c.strokeLine(px, py, nx, ny, sw, g.color, sa)
                px = nx; py = ny
            }
            val hx = bezier(p0x, p1x, p2x, 0.0, drawProg)
            val hy = bezier(p0y, p1y, p2y, 0.0, drawProg)
            c.drawGlowDisc(hx, hy, if (g.isHero) 22.0 else 14.0, g.color, 0.62 * fadeOut)
            c.fillCircle(hx, hy, if (g.isHero) 4.5 else 3.0, 0xFFFFFF, fadeOut)
        }

        // Weaving rhythm-game silk thread tracks
        if (fadeOut > 0.002) {
            for (tr in g.trails) {
                val lp = (progress - tr.delay) / 0.55
                if (lp > 0.0 && lp < 1.3) {
                    val headT = min(1.0, lp)
                    val tailT = max(0.0, lp - 0.35)
                    if (headT > tailT) {
                        val steps = 20
                        var px = bezier(tr.p0x, tr.p1x, tr.p2x, tr.p3x, tailT)
                        var py = bezier(tr.p0y, tr.p1y, tr.p2y, tr.p3y, tailT)
                        for (i in 1..steps) {
                            val frac = i.toDouble() / steps
                            val st = tailT + frac * (headT - tailT)
                            val nx = bezier(tr.p0x, tr.p1x, tr.p2x, tr.p3x, st)
                            val ny = bezier(tr.p0y, tr.p1y, tr.p2y, tr.p3y, st)
                            val intensity = frac * frac
                            val a = intensity * g.strokeAlpha * fadeOut * 0.9
                            val sw = (if (g.isHero) 2.0 else 1.0) + intensity * (if (g.isHero) 5.0 else 2.5)
                            c.strokeLine(px, py, nx, ny, sw, g.color, a)
                            px = nx; py = ny
                        }
                    }
                    if (headT > 0.0 && headT < 1.0) {
                        val hx = bezier(tr.p0x, tr.p1x, tr.p2x, tr.p3x, headT)
                        val hy = bezier(tr.p0y, tr.p1y, tr.p2y, tr.p3y, headT)
                        c.drawGlowDisc(hx, hy, if (g.isHero) 12.0 else 7.0, g.color, 0.85 * fadeOut)
                        c.fillCircle(hx, hy, if (g.isHero) 2.5 else 1.5, 0xFFFFFF, fadeOut)
                        c.strokeArc(hx, hy, if (g.isHero) 20.0 else 12.0, 0.0, TAU, if (g.isHero) 2.0 else 1.0, g.color, 0.4 * fadeOut)
                    }
                }
            }

            // Growing/retracting rectangular HUD spline
            val sp = g.spline
            if (sp != null) {
                val lp = (progress - sp.delay) / sp.duration
                if (lp > 0.0 && lp < 1.3) {
                    val headT = SonnetMotion.clamp01(lp * 1.5)
                    val tailT = SonnetMotion.clamp01((lp - 0.3) * 1.5)
                    if (headT > tailT) {
                        val hx = sp.p0x + (sp.p1x - sp.p0x) * headT
                        val hy = sp.p0y + (sp.p1y - sp.p0y) * headT
                        val tx = sp.p0x + (sp.p1x - sp.p0x) * tailT
                        val ty = sp.p0y + (sp.p1y - sp.p0y) * tailT
                        c.strokeLine(tx, ty, hx, hy, sp.thickness, g.color, 0.36 * fadeOut)
                    }
                }
            }
        }

        // Radial arrival burst shapes (launch when trail hits target around progress = 0.25)
        if (progress > 0.22 && burstFade > 0.002) {
            val rawBt = SonnetMotion.clamp01((progress - 0.22) / 0.78)
            val bt = 1.0 - (1.0 - rawBt).pow(3.0)
            val sa = (if (g.isHero) 0.8 else 0.6) * burstFade
            for (sh in g.shapes) {
                val dist = sh.speed * bt
                c.push()
                c.translate(cos(sh.angle) * dist, sin(sh.angle) * dist)
                c.rotate(sh.rotSpeed * bt)
                val sz = sh.size * (1.0 - bt * 0.35)
                when (sh.type) {
                    0 -> c.fillCircle(0.0, 0.0, sz, g.color, sa)
                    1 -> c.fillRect(-sz, -sz, sz * 2.0, sz * 2.0, g.color, sa)
                    2 -> {
                        c.strokeLine(-sz, 0.0, sz, 0.0, 2.0, g.color, sa)
                        c.strokeLine(0.0, -sz, 0.0, sz, 2.0, g.color, sa)
                    }
                    else -> c.fillQuad(0.0, -sz, sz, 0.0, 0.0, sz, -sz, 0.0, g.color, sa)
                }
                c.pop()
            }
        }
        c.pop()
    }

    // --------------------------------------------------- 5. La Folia 22-note D-minor 3/4 musical staff

    private data class StaffNote(val staffStep: Int, val beats: Double, val startBeat: Double, val sharp: Boolean = false)

    private val LA_FOLIA_NOTES: List<StaffNote> = run {
        val raw = listOf(
            Triple(6, 1.0, false), Triple(6, 1.5, false), Triple(7, 0.5, false),
            Triple(5, 1.0, true), Triple(5, 1.0, true), Triple(5, 1.0, true),
            Triple(6, 1.0, false), Triple(6, 1.5, false), Triple(6, 0.5, false),
            Triple(7, 1.0, false), Triple(7, 1.0, false), Triple(7, 1.0, false),
            Triple(8, 1.0, false), Triple(8, 1.5, false), Triple(8, 0.5, false),
            Triple(7, 1.0, false), Triple(7, 1.0, false), Triple(7, 1.0, false),
            Triple(6, 1.0, false), Triple(6, 1.5, false), Triple(5, 0.5, true),
            Triple(6, 3.0, false),
        )
        var beat = 0.0
        raw.map { (step, dur, sh) ->
            StaffNote(step, dur, beat, sh).also { beat += dur }
        }
    }
    private val LA_FOLIA_TOTAL_BEATS = LA_FOLIA_NOTES.sumOf { it.beats } // 24.0 beats (8 bars of 3/4)
    private const val LA_FOLIA_CYCLE_SEC = 8.0

    fun renderLaFoliaStaff(
        c: SonnetCanvas,
        x: Double,
        y: Double,
        rotation: Double,
        width: Double,
        baseFontSize: Double,
        theme: SonnetTheme,
        time: Double,
        shotStartTime: Double,
        alpha: Double,
    ) {
        if (alpha <= 0.002) return
        val staffW = max(300.0, width * 0.6)
        val lineSp = baseFontSize * 0.25
        val totalH = lineSp * 4.0
        val hw = staffW * 0.5
        val hh = totalH * 0.5
        val playableW = staffW * 0.92
        val beatW = playableW / LA_FOLIA_TOTAL_BEATS
        val p = theme.primaryColor
        val acc = theme.accentColor

        c.push()
        c.translate(x, y)
        c.rotate(rotation)
        c.multiplyAlpha(alpha)

        // 5 staff lines
        for (i in 0 until 5) {
            val ly = -hh + i * lineSp
            c.strokeLine(-hw, ly, hw, ly, 2.0, p, 0.3)
        }
        // 3/4 bar lines (7 interior bars)
        for (bar in 1 until 8) {
            val bx = -playableW * 0.5 + beatW * bar * 3.0
            c.strokeLine(bx, -hh, bx, hh, 1.0, p, 0.16)
        }
        // Opening & closing double barlines
        c.strokeLine(-hw + 10.0, -hh, -hw + 10.0, hh, 4.0, p, 0.5)
        c.strokeLine(hw - 10.0, -hh, hw - 10.0, hh, 2.0, p, 0.5)
        c.strokeLine(hw - 4.0, -hh, hw - 4.0, hh, 6.0, p, 0.5)

        // Looping playback cursor
        val elapsed = (((time - shotStartTime) % LA_FOLIA_CYCLE_SEC) + LA_FOLIA_CYCLE_SEC) % LA_FOLIA_CYCLE_SEC
        val beatPos = (elapsed / LA_FOLIA_CYCLE_SEC) * LA_FOLIA_TOTAL_BEATS
        val cursorX = -playableW * 0.5 + beatW * beatPos
        c.strokeLine(cursorX, -hh - lineSp * 0.8, cursorX, hh + lineSp * 0.8, 1.5, acc, 0.34)
        c.drawGlowDisc(cursorX, 0.0, lineSp * 2.2, acc, 0.18)

        // 22 La Folia notes
        LA_FOLIA_NOTES.forEachIndexed { idx, note ->
            val active = beatPos >= note.startBeat && beatPos < note.startBeat + note.beats
            val pulse = if (active) (sin(elapsed * PI * 5.0 + idx * 0.4) + 1.0) * 0.5 else 0.0
            val nScale = if (active) 1.0 + pulse * 0.12 else 1.0
            val rx = lineSp * 0.42 * nScale
            val ry = lineSp * 0.29 * nScale
            val nx = -playableW * 0.5 + beatW * (note.startBeat + note.beats * 0.5)
            val ny = hh - note.staffStep * lineSp * 0.5
            val na = if (active) 0.78 + pulse * 0.16 else 0.28 + (idx % 3) * 0.03
            val stemDown = note.staffStep >= 6
            val stemX = nx + (if (stemDown) -rx else rx)
            val stemEndY = ny + (if (stemDown) lineSp * 3.1 else -lineSp * 3.1)

            // Filled ellipse notehead
            c.push()
            c.translate(nx, ny)
            c.scale(1.0, ry / max(0.01, rx))
            c.fillCircle(0.0, 0.0, rx, acc, na, segments = 14)
            c.pop()
            if (active) c.drawGlowDisc(nx, ny, rx * 2.8, acc, 0.28 * (0.5 + pulse * 0.5))

            // Stem
            val stemA = min(0.9, na + 0.08)
            c.strokeLine(stemX, ny, stemX, stemEndY, 1.6, p, stemA)

            // Eighth-note flag
            if (note.beats <= 0.5) {
                val fd = if (stemDown) -1.0 else 1.0
                val pts = DoubleArray(14)
                val cx = stemX + lineSp * 1.1; val cy = stemEndY + lineSp * 0.55 * fd
                val ex = stemX + lineSp * 0.1; val ey = stemEndY + lineSp * fd
                for (k in 0..6) {
                    val t = k / 6.0; val mt = 1.0 - t
                    pts[k * 2] = mt * mt * stemX + 2.0 * mt * t * cx + t * t * ex
                    pts[k * 2 + 1] = mt * mt * stemEndY + 2.0 * mt * t * cy + t * t * ey
                }
                c.strokePolyline(pts, 7, false, 1.6, p, stemA)
            }

            // Sharp (#) accidental
            if (note.sharp) {
                val sx = nx - rx * 2.3; val sh = lineSp * 1.15; val sha = min(0.86, na + 0.08)
                c.strokeLine(sx - lineSp * 0.16, ny - sh * 0.5, sx - lineSp * 0.16, ny + sh * 0.5, 1.2, p, sha)
                c.strokeLine(sx + lineSp * 0.16, ny - sh * 0.5, sx + lineSp * 0.16, ny + sh * 0.5, 1.2, p, sha)
                c.strokeLine(sx - lineSp * 0.34, ny - lineSp * 0.12, sx + lineSp * 0.34, ny - lineSp * 0.28, 1.2, p, sha)
                c.strokeLine(sx - lineSp * 0.34, ny + lineSp * 0.28, sx + lineSp * 0.34, ny + lineSp * 0.12, 1.2, p, sha)
            }
        }
        c.pop()
    }

    // --------------------------------------------------- 6. Outer Asymmetric FrameOverlay

    fun renderFrameOverlay(
        c: SonnetCanvas,
        width: Double,
        height: Double,
        tuning: SonnetTuning,
        theme: SonnetTheme,
        alphaScale: Double = 1.0,
    ) {
        if (tuning.showOnlyText || tuning.outerFrameMode == SonnetOuterFrameMode.NONE || alphaScale <= 0.002) return
        val px = max(30.0, width * 0.05)
        val py = max(30.0, height * 0.05)
        val p = theme.primaryColor
        val a = 0.5 * alphaScale

        // Top-Left cluster
        c.fillRect(px, py, 30.0, 4.0, p, 0.8 * alphaScale)
        c.strokeLine(px, py + 16.0, px, py + 120.0, 1.0, p, a)

        // Bottom-Right cluster
        c.fillRect(width - px - 4.0, height - py - 16.0, 4.0, 16.0, p, 0.8 * alphaScale)
        c.strokeLine(width - px - 160.0, height - py, width - px - 20.0, height - py, 1.0, p, a)
        c.strokeLine(width - px, height - py - 180.0, width - px, height - py - 30.0, 1.0, p, a)

        // Top-Right cross
        val cx = width - px; val cy = py + 20.0
        c.strokeLine(cx - 6.0, cy, cx + 6.0, cy, 1.0, p, 0.8 * alphaScale)
        c.strokeLine(cx, cy - 6.0, cx, cy + 6.0, 1.0, p, 0.8 * alphaScale)

        // Bottom-Left diamond
        c.fillQuad(px, height - py - 4.0, px + 4.0, height - py, px, height - py + 4.0, px - 4.0, height - py, p, 0.7 * alphaScale)

        // Four-point typographic star ✦ drawn crisply in vector (works on every font!)
        val sx = width - px - 14.0; val sy = height - py; val sr = 6.2; val sm = 1.6
        val star = doubleArrayOf(
            sx, sy - sr, sx + sm, sy - sm, sx + sr, sy, sx + sm, sy + sm,
            sx, sy + sr, sx - sm, sy + sm, sx - sr, sy, sx - sm, sy - sm,
        )
        c.fillPolygon(star, 8, p, 0.65 * alphaScale)
    }

    // --------------------------------------------------- 7. End-Credits Poster

    fun renderCreditsPoster(
        c: SonnetCanvas,
        width: Double,
        height: Double,
        theme: SonnetTheme,
        title: String,
        artist: String,
        album: String,
        fontScale: Double,
        frame: SonnetCreditsFrame,
    ) {
        if (!frame.active || frame.posterAlpha <= 0.002) return
        val t = title.trim(); val ar = artist.trim(); val al = album.trim()
        if (t.isEmpty() && ar.isEmpty() && al.isEmpty()) return

        val left = max(38.0, width * 0.105)
        val right = max(38.0, width * 0.09)
        val contentW = max(220.0, width - left - right)
        val titleSize = SonnetMotion.clamp(width * 0.082 * fontScale, 42.0, 114.0)
        val detailSize = SonnetMotion.clamp(width * 0.018 * fontScale, 15.0, 27.0)

        c.push()
        c.translate(width * 0.5, height * 0.5 + frame.posterOffsetY * height)
        c.scale(frame.posterScale)
        c.translate(-width * 0.5, -height * 0.5)
        c.multiplyAlpha(frame.posterAlpha)

        // Structural editorial bars
        c.fillRect(left, height * 0.155, max(42.0, width * 0.075), 5.0, theme.accentColor, 0.95)
        c.fillRect(left, height * 0.155, 2.0, height * 0.57, theme.primaryColor, 0.22)
        c.fillRect(width - right - 8.0, height * 0.225, 8.0, height * 0.34, theme.secondaryColor, 0.32)
        c.strokeLine(left, height * 0.79, width - right, height * 0.79, 1.0, theme.primaryColor, 0.36)

        if (ar.isNotEmpty()) {
            c.drawText(
                ar.uppercase(),
                left + 20.0, height * 0.215,
                detailSize, SonnetGlyphStyle.MONO, theme.accentColor, 0.92,
                anchorX = 0.0, anchorY = 0.5, letterSpacing = max(2.0, detailSize * 0.18),
            )
        }
        if (t.isNotEmpty()) {
            val wrapped = wrapLines(t, titleSize, contentW * 0.88, isHeavy = true)
            val lineStep = titleSize * 1.04
            wrapped.take(3).forEachIndexed { idx, line ->
                c.drawText(
                    line,
                    left + 16.0, height * 0.335 + idx * lineStep,
                    titleSize, SonnetGlyphStyle.HEAVY, theme.primaryColor, 0.98,
                    anchorX = 0.0, anchorY = 0.5,
                )
            }
        }
        if (al.isNotEmpty()) {
            c.drawText(
                "— $al",
                left + 18.0, height * 0.835,
                detailSize * 0.92, SonnetGlyphStyle.REGULAR, theme.secondaryColor, 0.84,
                anchorX = 0.0, anchorY = 0.5, letterSpacing = max(1.0, detailSize * 0.1),
            )
        }
        c.pop()
    }

    private fun wrapLines(text: String, fontSize: Double, maxWidth: Double, isHeavy: Boolean): List<String> {
        val graphemes = SonnetProgramCompiler.splitGraphemes(text)
        val lines = ArrayList<String>(3)
        val cur = StringBuilder()
        var curW = 0.0
        for (g in graphemes) {
            val gw = SonnetAtlas.measureText(g, fontSize, isHeavy)
            if (cur.isNotEmpty() && curW + gw > maxWidth) {
                lines.add(cur.toString().trimEnd())
                cur.setLength(0)
                curW = 0.0
                if (g.isBlank()) continue
            }
            cur.append(g)
            curW += gw
        }
        if (cur.isNotEmpty()) lines.add(cur.toString().trimEnd())
        return lines
    }

    // --------------------------------------------------- 8. Zero-Shader Optional PostProcess Overlay

    fun renderPostProcessOverlay(
        c: SonnetCanvas,
        width: Double,
        height: Double,
        tuning: SonnetTuning,
        theme: SonnetTheme,
        time: Double,
        alphaScale: Double = 1.0,
    ) {
        if (!tuning.postProcessEnabled || alphaScale <= 0.002) return

        // Soft radial print vignette around stage edges
        if (tuning.postProcessVignette > 0.01) {
            c.fillStageTexturedRect(
                0.0, 0.0, width, height,
                SonnetAtlas.VIGNETTE_U0, SonnetAtlas.VIGNETTE_V0, SonnetAtlas.VIGNETTE_U1, SonnetAtlas.VIGNETTE_V1,
                theme.backgroundColor,
                tuning.postProcessVignette.toDouble().coerceIn(0.0, 1.0) * 0.36 * alphaScale,
            )
        }

        // Animated tiled monochrome film grain (4x3 coarse UV patches shifted at 15fps)
        if (tuning.postProcessGrain > 0.01) {
            val bucket = floor(time * 15.0).toInt()
            val tileW = 240.0; val tileH = 240.0
            val grainA = tuning.postProcessGrain.toDouble().coerceIn(0.0, 1.0) * 0.11 * alphaScale
            var y = 0.0; var row = 0
            while (y < height) {
                var x = 0.0; var col = 0
                while (x < width) {
                    val flipU = ((row + col + bucket) and 1) != 0
                    val flipV = ((row * 3 + col + bucket) and 2) != 0
                    val u0 = if (flipU) SonnetAtlas.GRAIN_U1 else SonnetAtlas.GRAIN_U0
                    val u1 = if (flipU) SonnetAtlas.GRAIN_U0 else SonnetAtlas.GRAIN_U1
                    val v0 = if (flipV) SonnetAtlas.GRAIN_V1 else SonnetAtlas.GRAIN_V0
                    val v1 = if (flipV) SonnetAtlas.GRAIN_V0 else SonnetAtlas.GRAIN_V1
                    val tint = if (((row + col + bucket) and 3) == 0) theme.primaryColor else theme.backgroundColor
                    c.fillStageTexturedRect(x, y, min(width, x + tileW), min(height, y + tileH), u0, v0, u1, v1, tint, grainA)
                    x += tileW; col++
                }
                y += tileH; row++
            }
        }

        // Optional print halftone dot screen overlay
        if (tuning.postProcessHalftone > 0.01) {
            val tile = 192.0
            val htA = tuning.postProcessHalftone.toDouble().coerceIn(0.0, 1.0) * 0.14 * alphaScale
            var y = 0.0
            while (y < height) {
                var x = 0.0
                while (x < width) {
                    c.fillStageTexturedRect(
                        x, y, min(width, x + tile), min(height, y + tile),
                        SonnetAtlas.HALFTONE_U0, SonnetAtlas.HALFTONE_V0, SonnetAtlas.HALFTONE_U1, SonnetAtlas.HALFTONE_V1,
                        theme.primaryColor, htA,
                    )
                    x += tile
                }
                y += tile
            }
        }
    }
}
