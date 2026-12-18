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
 * Ported from Matr1ze/NeoRaven `M3MiningProgress` (Apache-2.0 / GPLv3):
 * https://github.com/Matr1ze/NeoRaven
 *
 * Zero `java.awt.Graphics2D` dependency: rasterizes the unrotated 3-layer ring
 * (`track -> 13-tap Gaussian glow -> active`) into a linear-clamped premultiplied
 * `DynamicTexture`, then performs the continuous 20 s/rev rotation on the GPU via
 * `GuiGraphicsExtractor.pose()`. Only re-rasterizes when shape, progress, or color
 * actually changes (throttled to 60 Hz).
 */

package net.ccbluex.liquidbounce.features.module.modules.render.m3progress

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawTexQuad
import net.ccbluex.liquidbounce.render.withPush
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.renderer.texture.DynamicTexture
import java.util.function.Supplier
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Rotating glowing Material 3 outline ring for block mining progress.
 *
 * Design space matches NeoRaven `M3MiningProgress` verbatim: `96 x 96`, center `(48, 48)`,
 * nominal radius `32`, stroke width `22 * 32 / 132`, billboard quad extent `size * 1.5`,
 * 13-tap separable Gaussian glow (`sigma = 14 * 32 / 132 / 2`), dark-theme track alpha `0.16`
 * and glow alpha `0.50`, composited `track -> glow -> active`.
 */
internal class M3MiningProgress {

    private var epochNanos: Long = 0L
    private var lastDrawNanos: Long = 0L
    private var lastUploadNanos: Long = 0L

    private var lastShape: Int = -1
    private var lastFractionQ: Int = -1
    private var lastColor: Int = 0
    private var lastDark: Boolean = true
    private var dirty: Boolean = true

    private var texture: DynamicTexture? = null
    private var pendingClose: DynamicTexture? = null

    // Reusable 96x96 glow buffers (zero per-frame heap churn)
    private val maskBuf = FloatArray(DESIGN_SIDE * DESIGN_SIDE)
    private val blurTmp = FloatArray(DESIGN_SIDE * DESIGN_SIDE)
    private val glowBuf = FloatArray(DESIGN_SIDE * DESIGN_SIDE)

    // Reusable scaled shape vertex arrays (257 points, centered at 0,0)
    private val scaledX = DoubleArray(MiningShapeGeometry.SAMPLES + 1)
    private val scaledY = DoubleArray(MiningShapeGeometry.SAMPLES + 1)
    private var loadedShapeIdx: Int = -1

    /**
     * Draws the glowing outline centered at `(centerX, centerY)` with ring diameter [size]
     * (the full quad including glow margin spans `size * 1.5`).
     */
    fun draw(
        ctx: GuiGraphicsExtractor,
        centerX: Float,
        centerY: Float,
        size: Float,
        shapeIndex: Int,
        fraction: Float,
        primaryArgb: Int,
        dark: Boolean = true,
    ) {
        flushPendingClose()

        val clampedFrac = fraction.coerceIn(0.0f, 1.0f)
        val colorAlpha = ((primaryArgb ushr 24) and 0xFF) / 255.0
        if (size <= 0.5f || colorAlpha <= 1e-4) return

        val now = System.nanoTime()
        if (epochNanos == 0L || now - lastDrawNanos > ROTATION_RESET_GAP_NANOS) {
            epochNanos = now
        }
        lastDrawNanos = now

        val safeShape = ((shapeIndex % MiningShapeGeometry.SHAPE_COUNT) + MiningShapeGeometry.SHAPE_COUNT) %
            MiningShapeGeometry.SHAPE_COUNT
        val fracQ = (clampedFrac * 1024.0f).roundToInt()

        val needsCreate = texture == null
        val stateChanged = dirty ||
            needsCreate ||
            safeShape != lastShape ||
            fracQ != lastFractionQ ||
            primaryArgb != lastColor ||
            dark != lastDark

        if (stateChanged && (needsCreate || now - lastUploadNanos >= UPLOAD_INTERVAL_NANOS)) {
            val tex = ensureTexture()
            val pixels = tex.pixels
            if (pixels != null) {
                rasterizeUnrotated(
                    pixels = pixels,
                    shapeIndex = safeShape,
                    fraction = clampedFrac.toDouble(),
                    primaryArgb = primaryArgb,
                    dark = dark,
                )
                tex.upload()
                lastUploadNanos = now
                lastShape = safeShape
                lastFractionQ = fracQ
                lastColor = primaryArgb
                lastDark = dark
                dirty = false
            }
        }

        val tex = texture ?: return
        val extent = size * 1.5f
        val halfExtent = extent * 0.5f
        // 20 seconds per clockwise revolution starting from 12 o'clock (baked at -PI/2)
        val rotRad = (((now - epochNanos) / 1.0e9) * TAU / REVOLUTION_SECONDS % TAU).toFloat()

        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
        val setup = TextureSetup.singleTexture(tex.textureView, sampler)

        ctx.pose().withPush {
            translate(centerX, centerY)
            rotate(rotRad)
            ctx.drawTexQuad(
                textureSetup = setup,
                x0 = -halfExtent,
                y0 = -halfExtent,
                x1 = halfExtent,
                y1 = halfExtent,
                u1 = 0f,
                v1 = 0f,
                u2 = 1f,
                v2 = 1f,
                argb = -1,
                pipeline = ClientRenderPipelines.GUI.PremultipliedTexture,
            )
        }
    }

    private fun rasterizeUnrotated(
        pixels: NativeImage,
        shapeIndex: Int,
        fraction: Double,
        primaryArgb: Int,
        dark: Boolean,
    ) {
        val table = MiningShapeGeometry.get(shapeIndex)
        if (loadedShapeIdx != shapeIndex) {
            for (i in 0..MiningShapeGeometry.SAMPLES) {
                scaledX[i] = table.unitX[i] * RING_RADIUS
                scaledY[i] = table.unitY[i] * RING_RADIUS
            }
            loadedShapeIdx = shapeIndex
        }

        // Determine active polyline endpoint via exact cumulative arc length
        val hasActive = fraction > 1.0e-4
        val fullActive = fraction >= 0.9999
        var activeFullSegs = 0
        var hasPartialSeg = false
        var endX = scaledX[0]
        var endY = scaledY[0]

        if (hasActive) {
            if (fullActive) {
                activeFullSegs = MiningShapeGeometry.SAMPLES
            } else {
                val targetLen = fraction * table.totalLength
                val cum = table.cumulative
                var lo = 0
                var hi = MiningShapeGeometry.SAMPLES - 1
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    if (cum[mid] <= targetLen) lo = mid + 1 else hi = mid - 1
                }
                val seg = (lo - 1).coerceIn(0, MiningShapeGeometry.SAMPLES - 1)
                activeFullSegs = seg
                val segLen = cum[seg + 1] - cum[seg]
                val t = if (segLen > 1e-12) ((targetLen - cum[seg]) / segLen).coerceIn(0.0, 1.0) else 0.0
                if (t > 1e-6) {
                    hasPartialSeg = true
                    endX = scaledX[seg] + (scaledX[seg + 1] - scaledX[seg]) * t
                    endY = scaledY[seg] + (scaledY[seg + 1] - scaledY[seg]) * t
                }
            }
        }

        val minStrokeR = max(0.0, table.minRadius * RING_RADIUS - HALF_STROKE - 1.5)
        val maxStrokeR = RING_RADIUS + HALF_STROKE + 1.5
        val minStrokeR2 = minStrokeR * minStrokeR
        val maxStrokeR2 = maxStrokeR * maxStrokeR

        // Step 1: Rasterize 96x96 active coverage mask & run 13-tap separable Gaussian blur
        if (hasActive) {
            val mAa = 0.55
            val mInv = 1.0 / (2.0 * mAa)
            for (y in 0 until DESIGN_SIDE) {
                val ly = (y + 0.5) - DESIGN_HALF
                val ly2 = ly * ly
                val row = y * DESIGN_SIDE
                if (ly2 > maxStrokeR2) {
                    for (x in 0 until DESIGN_SIDE) maskBuf[row + x] = 0f
                    continue
                }
                for (x in 0 until DESIGN_SIDE) {
                    val lx = (x + 0.5) - DESIGN_HALF
                    val r2 = lx * lx + ly2
                    if (r2 < minStrokeR2 || r2 > maxStrokeR2) {
                        maskBuf[row + x] = 0f
                        continue
                    }
                    val d = activeSdf(
                        lx, ly,
                        fullActive, activeFullSegs, hasPartialSeg, endX, endY,
                    )
                    maskBuf[row + x] = coverageFromSdf(d, mAa, mInv).toFloat()
                }
            }
            separableBlur96()
        }

        // Step 2: Rasterize crisp supersampled texture compositing track -> glow -> active
        val baseA = ((primaryArgb ushr 24) and 0xFF) / 255.0
        val rCol = ((primaryArgb ushr 16) and 0xFF) / 255.0
        val gCol = ((primaryArgb ushr 8) and 0xFF) / 255.0
        val bCol = (primaryArgb and 0xFF) / 255.0

        val trackAlpha = (if (dark) TRACK_ALPHA_DARK else TRACK_ALPHA_LIGHT) * baseA
        val glowAlpha = (if (dark) GLOW_ALPHA_DARK else GLOW_ALPHA_LIGHT) * baseA
        val activeAlpha = baseA

        val scale = DESIGN_SIDE.toDouble() / TEX_SIDE.toDouble()
        val aaHalf = 0.55 * scale
        val invTwoAa = 1.0 / (2.0 * aaHalf)

        val minGlowR = max(0.0, minStrokeR - BLUR_RADIUS - 1.0)
        val maxGlowR = maxStrokeR + BLUR_RADIUS + 1.0
        val minGlowR2 = minGlowR * minGlowR
        val maxGlowR2 = maxGlowR * maxGlowR

        for (py in 0 until TEX_SIDE) {
            val ly = (py + 0.5) * scale - DESIGN_HALF
            val ly2 = ly * ly
            if (ly2 > maxGlowR2) {
                for (px in 0 until TEX_SIDE) pixels.setPixelABGR(px, py, 0)
                continue
            }
            val gy = ly + DESIGN_HALF - 0.5

            for (px in 0 until TEX_SIDE) {
                val lx = (px + 0.5) * scale - DESIGN_HALF
                val r2 = lx * lx + ly2
                if (r2 < minGlowR2 || r2 > maxGlowR2) {
                    pixels.setPixelABGR(px, py, 0)
                    continue
                }

                val inStrokeBand = r2 >= minStrokeR2 && r2 <= maxStrokeR2
                val tCov: Double
                val aCov: Double
                if (inStrokeBand) {
                    val td = trackSdf(lx, ly)
                    tCov = coverageFromSdf(td, aaHalf, invTwoAa)
                    aCov = if (hasActive) {
                        if (fullActive) {
                            tCov
                        } else {
                            coverageFromSdf(
                                activeSdf(lx, ly, false, activeFullSegs, hasPartialSeg, endX, endY),
                                aaHalf,
                                invTwoAa,
                            )
                        }
                    } else {
                        0.0
                    }
                } else {
                    tCov = 0.0
                    aCov = 0.0
                }

                val gCov = if (hasActive) sampleGlowBilinear(lx + DESIGN_HALF - 0.5, gy) else 0.0
                if (tCov <= 0.0 && gCov <= 1e-4 && aCov <= 0.0) {
                    pixels.setPixelABGR(px, py, 0)
                    continue
                }

                // All 3 layers share the same RGB (primaryColor), so premultiplied SrcOver
                // reduces algebraically to chaining `a = srcA + dstA * (1 - srcA)`!
                var outA = trackAlpha * tCov
                val ga = glowAlpha * gCov
                outA = ga + outA * (1.0 - ga)
                val aa = activeAlpha * aCov
                outA = aa + outA * (1.0 - aa)

                val pa = (outA * 255.0).roundToInt().coerceIn(0, 255)
                if (pa == 0) {
                    pixels.setPixelABGR(px, py, 0)
                    continue
                }
                val pr = (rCol * outA * 255.0).roundToInt().coerceIn(0, pa)
                val pg = (gCol * outA * 255.0).roundToInt().coerceIn(0, pa)
                val pb = (bCol * outA * 255.0).roundToInt().coerceIn(0, pa)
                pixels.setPixelABGR(px, py, (pa shl 24) or (pb shl 16) or (pg shl 8) or pr)
            }
        }
    }

    /** Exact closed-loop capsule SDF using polar-angle sector lookup (`±24` segments). */
    private fun trackSdf(lx: Double, ly: Double): Double {
        val center = sectorIndex(lx, ly)
        var minD2 = Double.POSITIVE_INFINITY
        val mask = MiningShapeGeometry.SAMPLES - 1
        val sx = scaledX
        val sy = scaledY
        for (off in -SEARCH_WINDOW..SEARCH_WINDOW) {
            val i = (center + off) and mask
            val d2 = segDistSq(lx, ly, sx[i], sy[i], sx[i + 1], sy[i + 1])
            if (d2 < minD2) minD2 = d2
        }
        return sqrt(minD2) - HALF_STROKE
    }

    /** Exact active-arc capsule SDF with round start & end caps. */
    private fun activeSdf(
        lx: Double,
        ly: Double,
        fullActive: Boolean,
        fullSegs: Int,
        hasPartial: Boolean,
        endX: Double,
        endY: Double,
    ): Double {
        if (fullActive) return trackSdf(lx, ly)

        val sx = scaledX
        val sy = scaledY
        val center = sectorIndex(lx, ly)
        var minD2 = Double.POSITIVE_INFINITY
        val lastSegIdx = if (hasPartial) fullSegs else fullSegs - 1

        if (lastSegIdx < 0) {
            val dx = lx - sx[0]
            val dy = ly - sy[0]
            return sqrt(dx * dx + dy * dy) - HALF_STROKE
        }

        val mask = MiningShapeGeometry.SAMPLES - 1
        for (off in -SEARCH_WINDOW..SEARCH_WINDOW) {
            val i = (center + off) and mask
            if (i < fullSegs) {
                val d2 = segDistSq(lx, ly, sx[i], sy[i], sx[i + 1], sy[i + 1])
                if (d2 < minD2) minD2 = d2
            } else if (hasPartial && i == fullSegs) {
                val d2 = segDistSq(lx, ly, sx[fullSegs], sy[fullSegs], endX, endY)
                if (d2 < minD2) minD2 = d2
            }
        }

        // Fast exact distance fallback if pixel is slightly outside the polar sector of an endpoint
        if (minD2 == Double.POSITIVE_INFINITY) {
            val dx0 = lx - sx[0]
            val dy0 = ly - sy[0]
            val d0 = dx0 * dx0 + dy0 * dy0
            val dx1 = lx - endX
            val dy1 = ly - endY
            val d1 = dx1 * dx1 + dy1 * dy1
            minD2 = min(d0, d1)
        } else {
            // Also guarantee cap rounding at start (0) and tip (endX, endY)
            val dx0 = lx - sx[0]
            val dy0 = ly - sy[0]
            val d0 = dx0 * dx0 + dy0 * dy0
            if (d0 < minD2) minD2 = d0
            val dx1 = lx - endX
            val dy1 = ly - endY
            val d1 = dx1 * dx1 + dy1 * dy1
            if (d1 < minD2) minD2 = d1
        }
        return sqrt(minD2) - HALF_STROKE
    }

    /** Maps `(lx, ly)` to `[0, 255]` matching index 0 at 12 o'clock (`-PI / 2`), CW positive. */
    private fun sectorIndex(lx: Double, ly: Double): Int {
        var theta = atan2(ly, lx) + PI * 0.5
        if (theta < 0.0) theta += TAU
        else if (theta >= TAU) theta -= TAU
        return (theta * INV_TAU_SAMPLES).toInt() and (MiningShapeGeometry.SAMPLES - 1)
    }

    private fun separableBlur96() {
        val k = GAUSS_KERNEL
        // Horizontal pass: maskBuf -> blurTmp
        for (y in 0 until DESIGN_SIDE) {
            val row = y * DESIGN_SIDE
            for (x in 0 until DESIGN_SIDE) {
                var sum = 0f
                for (t in -BLUR_RADIUS..BLUR_RADIUS) {
                    val sx = (x + t).coerceIn(0, DESIGN_SIDE - 1)
                    sum += maskBuf[row + sx] * k[t + BLUR_RADIUS]
                }
                blurTmp[row + x] = sum
            }
        }
        // Vertical pass: blurTmp -> glowBuf
        for (y in 0 until DESIGN_SIDE) {
            val row = y * DESIGN_SIDE
            for (x in 0 until DESIGN_SIDE) {
                var sum = 0f
                for (t in -BLUR_RADIUS..BLUR_RADIUS) {
                    val sy = (y + t).coerceIn(0, DESIGN_SIDE - 1)
                    sum += blurTmp[sy * DESIGN_SIDE + x] * k[t + BLUR_RADIUS]
                }
                glowBuf[row + x] = sum
            }
        }
    }

    private fun sampleGlowBilinear(u: Double, v: Double): Double {
        val cu = u.coerceIn(0.0, (DESIGN_SIDE - 1).toDouble())
        val cv = v.coerceIn(0.0, (DESIGN_SIDE - 1).toDouble())
        val x0 = floor(cu).toInt()
        val y0 = floor(cv).toInt()
        val x1 = min(x0 + 1, DESIGN_SIDE - 1)
        val y1 = min(y0 + 1, DESIGN_SIDE - 1)
        val fx = cu - x0
        val fy = cv - y0
        val r0 = y0 * DESIGN_SIDE
        val r1 = y1 * DESIGN_SIDE
        val top = glowBuf[r0 + x0] + (glowBuf[r0 + x1] - glowBuf[r0 + x0]) * fx
        val bot = glowBuf[r1 + x0] + (glowBuf[r1 + x1] - glowBuf[r1 + x0]) * fx
        return top + (bot - top) * fy
    }

    private fun ensureTexture(): DynamicTexture {
        texture?.let { return it }
        val image = NativeImage(TEX_SIDE, TEX_SIDE, true)
        val created = object : DynamicTexture(Supplier { "M3MiningProgress ${TEX_SIDE}x${TEX_SIDE}" }, image) {
            init {
                sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            }
        }
        texture = created
        return created
    }

    private fun flushPendingClose() {
        val old = pendingClose ?: return
        pendingClose = null
        runCatching { old.close() }
    }

    fun resetRotation() {
        epochNanos = 0L
        lastDrawNanos = 0L
    }

    fun release() {
        flushPendingClose()
        val current = texture
        if (current != null) {
            texture = null
            pendingClose = current
        }
        resetRotation()
        lastUploadNanos = 0L
        dirty = true
    }

    fun tickDeferredRelease() {
        flushPendingClose()
    }

    companion object {
        private const val DESIGN_SIDE = 96
        private const val DESIGN_HALF = DESIGN_SIDE * 0.5
        private const val RING_RADIUS = 32.0
        private const val STROKE_WIDTH = 22.0 * RING_RADIUS / 132.0 // ~5.3333
        private const val HALF_STROKE = STROKE_WIDTH * 0.5
        private const val TEX_SIDE = 256

        private const val BLUR_RADIUS = 6
        private const val GLOW_SIGMA = 14.0 * RING_RADIUS / 132.0 / 2.0 // ~1.69697

        private const val TRACK_ALPHA_DARK = 0.16
        private const val TRACK_ALPHA_LIGHT = 0.13
        private const val GLOW_ALPHA_DARK = 0.50
        private const val GLOW_ALPHA_LIGHT = 0.38

        private const val REVOLUTION_SECONDS = 20.0
        private const val ROTATION_RESET_GAP_NANOS = 500_000_000L // 500 ms
        private const val UPLOAD_INTERVAL_NANOS = 16_666_667L // 60 Hz

        private const val TAU = PI * 2.0
        private const val INV_TAU_SAMPLES = MiningShapeGeometry.SAMPLES / TAU
        // ±24 of 256 sectors (±33.75°) gives exact Euclidean SDF across all 7 shapes incl. Oval/Cookie4
        private const val SEARCH_WINDOW = 24

        private val GAUSS_KERNEL: FloatArray = FloatArray(BLUR_RADIUS * 2 + 1).also { arr ->
            val inv2s2 = 1.0 / (2.0 * GLOW_SIGMA * GLOW_SIGMA)
            var sum = 0.0
            for (k in -BLUR_RADIUS..BLUR_RADIUS) {
                val w = exp(-(k * k) * inv2s2)
                arr[k + BLUR_RADIUS] = w.toFloat()
                sum += w
            }
            val inv = (1.0 / sum).toFloat()
            for (i in arr.indices) arr[i] *= inv
        }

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
    }
}
