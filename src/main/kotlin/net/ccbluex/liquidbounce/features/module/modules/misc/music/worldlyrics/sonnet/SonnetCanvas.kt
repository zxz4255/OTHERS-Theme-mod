/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.vertex.BufferBuilder
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.mojang.renderpearl.api.pipeline.RenderPipeline
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientTesselator
import net.ccbluex.liquidbounce.render.bindDefaultUniforms
import net.ccbluex.liquidbounce.render.bindDynamicTransformsUniform
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.getDynamicTransformsUniform
import net.ccbluex.liquidbounce.render.mesh.MeshDraw
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.bindAndDraw
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.render.setUniform
import net.ccbluex.liquidbounce.render.setupRenderTypeScissor
import org.joml.Matrix4f
import java.util.function.Supplier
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

enum class SonnetBlendMode {
    ALPHA,
    ADDITIVE,
}

enum class SonnetDrawMode {
    ENTER,
    EXIT,
}

/**
 * Exact painter's-order 2D vector + glyph canvas projected onto a 3D billboard quad plane.
 *
 * Submits all geometry in a **single** MC 26.3 [RenderPass] using sequential quad indexing
 * (never calling `sortQuads`, so overlapping layers at `z = 0` render in strict FIFO order)
 * with zero custom GLSL shaders (OpenGL 3.3 / Vulkan 1.2 / PojavLauncher safe).
 *
 * Supports a full 2D affine matrix stack, hierarchical alpha, anti-aliased polylines,
 * concave ear-clipping polygon fills, radial lens distortion, analytical 14+58-band
 * mono-glitch slicing, and contrast modulation.
 */
class SonnetCanvas {

    companion object {
        const val STAGE_W = 1920.0
        const val STAGE_H = 1080.0
        private const val HALF_W = STAGE_W * 0.5
        private const val HALF_H = STAGE_H * 0.5
        private const val MAX_STACK = 48
        private const val MIN_STROKE_PX = 0.85
        private val PASS_LABEL = Supplier { "Sonnet World Lyrics" }
    }

    // 2D affine matrix stack: x' = a*x + c*y + tx; y' = b*x + d*y + ty
    private val ma = DoubleArray(MAX_STACK)
    private val mb = DoubleArray(MAX_STACK)
    private val mc = DoubleArray(MAX_STACK)
    private val md = DoubleArray(MAX_STACK)
    private val mtx = DoubleArray(MAX_STACK)
    private val mty = DoubleArray(MAX_STACK)
    private val mAlpha = DoubleArray(MAX_STACK)
    private var top = 0

    // World billboard mapping: stage (x, y) in [0..STAGE_W, 0..STAGE_H] (origin top-left, +y down)
    private val worldMatrix = Matrix4f()
    private var worldScale = 1f
    private var zBiasStep = 0f
    private var currentZ = 0f

    // Global per-frame warp / color modulation
    var lensDistortion = 0.0
    var contrast = 0.0
    var glitchStrength = 0.0
    var glitchSeed = 0.0
    var clipToStage = false
    private var activeBlend = SonnetBlendMode.ALPHA
    private var maskClipEnabled = false
    private var maskX0 = 0.0
    private var maskY0 = 0.0
    private var maskX1 = STAGE_W
    private var maskY1 = STAGE_H

    // FIFO sub-batches split only when switching between ALPHA and ADDITIVE pipelines.
    private class SubBatch(val blend: SonnetBlendMode, val pipeline: RenderPipeline, val builder: BufferBuilder, var quadCount: Int = 0)

    private val allocators = ArrayList<ByteBufferBuilder>(8)
    private val batches = ArrayList<SubBatch>(16)
    private var currentBatch: SubBatch? = null

    fun begin(poseMatrix: Matrix4f, worldWidthBlocks: Float) {
        worldMatrix.set(poseMatrix)
        worldScale = worldWidthBlocks / STAGE_W.toFloat()
        zBiasStep = 0.0000015f
        currentZ = 0f

        top = 0
        ma[0] = 1.0; mb[0] = 0.0; mc[0] = 0.0; md[0] = 1.0
        mtx[0] = 0.0; mty[0] = 0.0; mAlpha[0] = 1.0

        lensDistortion = 0.0
        contrast = 0.0
        glitchStrength = 0.0
        glitchSeed = 0.0
        clipToStage = false
        maskClipEnabled = false
        activeBlend = SonnetBlendMode.ALPHA

        batches.clear()
        currentBatch = null
        SonnetAtlas.beginFrame()
    }

    fun setBlendMode(mode: SonnetBlendMode) {
        activeBlend = mode
    }

    inline fun withBlend(mode: SonnetBlendMode, block: () -> Unit) {
        val prev = currentBlendMode()
        setBlendMode(mode)
        block()
        setBlendMode(prev)
    }

    fun currentBlendMode(): SonnetBlendMode = activeBlend

    fun setStageClipRect(x0: Double, y0: Double, x1: Double, y1: Double) {
        maskClipEnabled = true
        maskX0 = min(x0, x1)
        maskY0 = min(y0, y1)
        maskX1 = max(x0, x1)
        maskY1 = max(y0, y1)
    }

    fun clearStageClipRect() {
        maskClipEnabled = false
    }

    fun push() {
        if (top + 1 >= MAX_STACK) return
        val n = top + 1
        ma[n] = ma[top]; mb[n] = mb[top]; mc[n] = mc[top]; md[n] = md[top]
        mtx[n] = mtx[top]; mty[n] = mty[top]; mAlpha[n] = mAlpha[top]
        top = n
    }

    fun pop() {
        if (top > 0) top--
    }

    fun multiplyAlpha(a: Double) {
        mAlpha[top] *= a.coerceIn(0.0, 1.0)
    }

    fun currentAlpha(): Double = mAlpha[top]

    fun translate(x: Double, y: Double) {
        val a = ma[top]; val b = mb[top]; val c = mc[top]; val d = md[top]
        mtx[top] += a * x + c * y
        mty[top] += b * x + d * y
    }

    fun scale(sx: Double, sy: Double = sx) {
        ma[top] *= sx; mb[top] *= sx
        mc[top] *= sy; md[top] *= sy
    }

    fun rotate(radians: Double) {
        if (abs(radians) < 1e-7) return
        val cs = cos(radians)
        val sn = sin(radians)
        val a = ma[top]; val b = mb[top]; val c = mc[top]; val d = md[top]
        ma[top] = a * cs + c * sn
        mb[top] = b * cs + d * sn
        mc[top] = -a * sn + c * cs
        md[top] = -b * sn + d * cs
    }

    fun skewX(radians: Double) {
        if (abs(radians) < 1e-7) return
        val t = kotlin.math.tan(radians)
        mc[top] += ma[top] * t
        md[top] += mb[top] * t
    }

    fun transformX(x: Double, y: Double): Double = ma[top] * x + mc[top] * y + mtx[top]
    fun transformY(x: Double, y: Double): Double = mb[top] * x + md[top] * y + mty[top]

    private fun currentScaleApprox(): Double {
        val sx = hypot(ma[top], mb[top])
        val sy = hypot(mc[top], md[top])
        return max(0.01, (sx + sy) * 0.5)
    }

    private fun acquireBuilder(): BufferBuilder {
        val cur = currentBatch
        if (cur != null && cur.blend == activeBlend) {
            cur.quadCount++
            return cur.builder
        }
        val pipeline = when (activeBlend) {
            SonnetBlendMode.ALPHA -> ClientRenderPipelines.texQuads(noDepthTest = true)
            SonnetBlendMode.ADDITIVE -> ClientRenderPipelines.Music.SonnetAdditiveQuads
        }
        val builder = ClientTesselator.begin(pipeline, allocators)
        val sub = SubBatch(activeBlend, pipeline, builder, quadCount = 1)
        batches.add(sub)
        currentBatch = sub
        return builder
    }

    private fun hashGlitch(n: Double): Double {
        val s = sin(n) * 43758.5453123
        return s - floor(s)
    }

    private fun sampleGlitchBand(stageY: Double): Pair<Double, Double> {
        if (glitchStrength <= 0.001) return 0.0 to 0.0
        val v = (stageY / STAGE_H).coerceIn(0.0, 1.0)
        val bucket = floor(glitchSeed * 12.0)
        val band = floor(v * 14.0)
        val fineBand = floor(v * 58.0)
        val tearChance = hashGlitch(band * 17.3 + bucket * 31.7)
        val fineChance = hashGlitch(fineBand * 7.1 + bucket * 53.3)
        val tear = if (tearChance > 0.62) 1.0 else if (fineChance > 0.88) 0.55 else 0.0
        if (tear <= 0.0) return 0.0 to 0.0
        val dir = (hashGlitch(band * 41.1 + fineBand * 3.7 + bucket * 13.9) - 0.5) * 2.0
        val shiftPx = dir * tear * glitchStrength * 0.045 * STAGE_W
        return shiftPx to (tear * glitchStrength)
    }

    private fun packColor(rgb: Int, alpha: Double, brightnessBoost: Double = 1.0): Int {
        val a = (alpha.coerceIn(0.0, 1.0) * 255.0).roundToInt().coerceIn(0, 255)
        var r = ((rgb ushr 16) and 0xFF) / 255.0
        var g = ((rgb ushr 8) and 0xFF) / 255.0
        var b = (rgb and 0xFF) / 255.0
        if (brightnessBoost != 1.0) {
            r *= brightnessBoost
            g *= brightnessBoost
            b *= brightnessBoost
        }
        if (abs(contrast) > 0.001) {
            val k = 1.0 + contrast * 0.78
            r = (r - 0.5) * k + 0.5
            g = (g - 0.5) * k + 0.5
            b = (b - 0.5) * k + 0.5
        }
        val ri = (r.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        val gi = (g.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        val bi = (b.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        return (a shl 24) or (ri shl 16) or (gi shl 8) or bi
    }

    private fun emitVertex(b: BufferBuilder, sx: Double, sy: Double, u: Float, v: Float, argb: Int, z: Float) {
        var px = sx
        var py = sy
        if (abs(lensDistortion) > 0.001) {
            val nx = (px - HALF_W) / HALF_W
            val ny = (py - HALF_H) / HALF_H
            val r2 = nx * nx + ny * ny
            val warp = 1.0 + lensDistortion * 0.14 * r2
            px = HALF_W + nx * warp * HALF_W
            py = HALF_H + ny * warp * HALF_H
        }
        // Center billboard around origin, +X right, +Y up in MC world space.
        val wx = (px - HALF_W).toFloat() * worldScale
        val wy = (HALF_H - py).toFloat() * worldScale
        b.addVertex(worldMatrix, wx, wy, z)
            .setUv(u, v)
            .setColor(argb)
    }

    /** Emits one stage-space textured quad (already transformed by current matrix). */
    fun emitStageQuad(
        x0: Double, y0: Double, u0: Float, v0: Float,
        x1: Double, y1: Double, u1: Float, v1: Float,
        x2: Double, y2: Double, u2: Float, v2: Float,
        x3: Double, y3: Double, u3: Float, v3: Float,
        rgb: Int,
        alpha: Double,
    ) {
        if (alpha <= 0.002) return
        val minX = min(min(x0, x1), min(x2, x3))
        val maxX = max(max(x0, x1), max(x2, x3))
        val minY = min(min(y0, y1), min(y2, y3))
        val maxY = max(max(y0, y1), max(y2, y3))

        if (clipToStage && (maxX < -60.0 || minX > STAGE_W + 60.0 || maxY < -60.0 || minY > STAGE_H + 60.0)) return
        if (maskClipEnabled && (maxX < maskX0 || minX > maskX1 || maxY < maskY0 || minY > maskY1)) return

        var gx = 0.0
        var lift = 1.0
        if (glitchStrength > 0.001) {
            val midY = (minY + maxY) * 0.5
            val (shift, tear) = sampleGlitchBand(midY)
            gx = shift
            lift = 1.0 + tear * 0.42
        }

        val argb = packColor(rgb, alpha, lift)
        val b = acquireBuilder()
        val z = currentZ
        currentZ += zBiasStep

        emitVertex(b, x0 + gx, y0, u0, v0, argb, z)
        emitVertex(b, x1 + gx, y1, u1, v1, argb, z)
        emitVertex(b, x2 + gx, y2, u2, v2, argb, z)
        emitVertex(b, x3 + gx, y3, u3, v3, argb, z)
    }

    /** Emits a local-space solid-colored quad. */
    fun fillQuad(
        x0: Double, y0: Double,
        x1: Double, y1: Double,
        x2: Double, y2: Double,
        x3: Double, y3: Double,
        rgb: Int,
        alpha: Double = 1.0,
    ) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002) return
        val wu = SonnetAtlas.WHITE_U
        val wv = SonnetAtlas.WHITE_V
        emitStageQuad(
            transformX(x0, y0), transformY(x0, y0), wu, wv,
            transformX(x1, y1), transformY(x1, y1), wu, wv,
            transformX(x2, y2), transformY(x2, y2), wu, wv,
            transformX(x3, y3), transformY(x3, y3), wu, wv,
            rgb, ea,
        )
    }

    /** Emits a local-space solid-colored triangle (degenerate quad with p3 = p2). */
    fun fillTri(
        x0: Double, y0: Double,
        x1: Double, y1: Double,
        x2: Double, y2: Double,
        rgb: Int,
        alpha: Double = 1.0,
    ) {
        fillQuad(x0, y0, x1, y1, x2, y2, x2, y2, rgb, alpha)
    }

    /** Emits a local-space axis-aligned filled rectangle (with optional stage-axis clipping). */
    fun fillRect(x: Double, y: Double, w: Double, h: Double, rgb: Int, alpha: Double = 1.0) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002 || abs(w) < 1e-4 || abs(h) < 1e-4) return
        val rx0 = min(x, x + w)
        val ry0 = min(y, y + h)
        val rx1 = max(x, x + w)
        val ry1 = max(y, y + h)
        fillQuad(rx0, ry0, rx0, ry1, rx1, ry1, rx1, ry0, rgb, alpha)
    }

    /** Emits a clipped stage-space textured rectangle (used for vignette, grain, halftone, frames). */
    fun fillStageTexturedRect(
        x0: Double, y0: Double, x1: Double, y1: Double,
        u0: Float, v0: Float, u1: Float, v1: Float,
        rgb: Int,
        alpha: Double,
    ) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002) return
        emitStageQuad(
            x0, y0, u0, v0,
            x0, y1, u0, v1,
            x1, y1, u1, v1,
            x1, y0, u1, v0,
            rgb, ea,
        )
    }

    /** Draws a local-space stroked rectangle outline. */
    fun strokeRect(x: Double, y: Double, w: Double, h: Double, width: Double, rgb: Int, alpha: Double = 1.0) {
        val pts = doubleArrayOf(x, y, x + w, y, x + w, y + h, x, y + h)
        strokePolyline(pts, 4, closed = true, width = width, rgb = rgb, alpha = alpha)
    }

    /** Draws a smooth anti-aliased line segment between two local points. */
    fun strokeLine(
        x0: Double, y0: Double, x1: Double, y1: Double,
        width: Double, rgb: Int, alpha: Double = 1.0,
    ) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002 || width <= 0.0) return
        val sx0 = transformX(x0, y0)
        val sy0 = transformY(x0, y0)
        val sx1 = transformX(x1, y1)
        val sy1 = transformY(x1, y1)
        val dx = sx1 - sx0
        val dy = sy1 - sy0
        val len = hypot(dx, dy)
        if (len < 1e-4) return
        val sc = currentScaleApprox()
        val effW = max(MIN_STROKE_PX, width * sc)
        // Slight alpha attenuation for sub-pixel hairlines prevents aliasing shimmer.
        val hairlineFade = min(1.0, (width * sc) / MIN_STROKE_PX)
        val half = effW * 0.5 + 0.65
        val nx = (-dy / len) * half
        val ny = (dx / len) * half
        emitStageQuad(
            sx0 - nx, sy0 - ny, SonnetAtlas.STROKE_U0, SonnetAtlas.STROKE_V0,
            sx0 + nx, sy0 + ny, SonnetAtlas.STROKE_U0, SonnetAtlas.STROKE_V1,
            sx1 + nx, sy1 + ny, SonnetAtlas.STROKE_U1, SonnetAtlas.STROKE_V1,
            sx1 - nx, sy1 - ny, SonnetAtlas.STROKE_U1, SonnetAtlas.STROKE_V0,
            rgb, ea * hairlineFade,
        )
    }

    /** Draws a connected anti-aliased polyline with miter clamping (falls back cleanly to bevel). */
    fun strokePolyline(
        coords: DoubleArray,
        pointCount: Int,
        closed: Boolean,
        width: Double,
        rgb: Int,
        alpha: Double = 1.0,
    ) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002 || pointCount < 2 || width <= 0.0) return
        val sc = currentScaleApprox()
        val effW = max(MIN_STROKE_PX, width * sc)
        val hairlineFade = min(1.0, (width * sc) / MIN_STROKE_PX)
        val half = effW * 0.5 + 0.6
        val finalAlpha = ea * hairlineFade
        val u0 = SonnetAtlas.STROKE_U0
        val u1 = SonnetAtlas.STROKE_U1
        val v0 = SonnetAtlas.STROKE_V0
        val v1 = SonnetAtlas.STROKE_V1

        val sx = DoubleArray(pointCount)
        val sy = DoubleArray(pointCount)
        for (i in 0 until pointCount) {
            val lx = coords[i * 2]
            val ly = coords[i * 2 + 1]
            sx[i] = transformX(lx, ly)
            sy[i] = transformY(lx, ly)
        }

        val segCount = if (closed) pointCount else pointCount - 1
        for (i in 0 until segCount) {
            val j = (i + 1) % pointCount
            val dx = sx[j] - sx[i]
            val dy = sy[j] - sy[i]
            val len = hypot(dx, dy)
            if (len < 1e-4) continue
            val ux = dx / len
            val uy = dy / len
            val nx = -uy * half
            val ny = ux * half

            // Extend endpoints subtly for crisp round-like joins when angles are acute.
            val ext = min(half * 0.42, len * 0.5)
            val ax = sx[i] - if (i > 0 || closed) ux * ext else 0.0
            val ay = sy[i] - if (i > 0 || closed) uy * ext else 0.0
            val bx = sx[j] + if (i < segCount - 1 || closed) ux * ext else 0.0
            val by = sy[j] + if (i < segCount - 1 || closed) uy * ext else 0.0

            emitStageQuad(
                ax - nx, ay - ny, u0, v0,
                ax + nx, ay + ny, u0, v1,
                bx + nx, by + ny, u1, v1,
                bx - nx, by - ny, u1, v0,
                rgb, finalAlpha,
            )
        }
    }

    /** Fills a circle centered at `(cx, cy)` with adaptive tessellation. */
    fun fillCircle(cx: Double, cy: Double, radius: Double, rgb: Int, alpha: Double = 1.0, segments: Int = 0) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002 || radius <= 0.05) return
        val sc = currentScaleApprox()
        val segs = if (segments > 0) segments else ceil(clamp(radius * sc * 0.45, 10.0, 56.0)).toInt()
        val scx = transformX(cx, cy)
        val scy = transformY(cx, cy)
        val wu = SonnetAtlas.WHITE_U
        val wv = SonnetAtlas.WHITE_V
        val step = (PI * 2.0) / segs
        var i = 0
        while (i < segs) {
            val a0 = i * step
            val a1 = (i + 1) * step
            val a2 = min(segs, i + 2) * step
            val p0x = transformX(cx + cos(a0) * radius, cy + sin(a0) * radius)
            val p0y = transformY(cx + cos(a0) * radius, cy + sin(a0) * radius)
            val p1x = transformX(cx + cos(a1) * radius, cy + sin(a1) * radius)
            val p1y = transformY(cx + cos(a1) * radius, cy + sin(a1) * radius)
            val p2x = transformX(cx + cos(a2) * radius, cy + sin(a2) * radius)
            val p2y = transformY(cx + cos(a2) * radius, cy + sin(a2) * radius)
            // Pack 2 radial fan triangles into 1 quad! (Halves vertex count.)
            emitStageQuad(
                scx, scy, wu, wv,
                p0x, p0y, wu, wv,
                p1x, p1y, wu, wv,
                p2x, p2y, wu, wv,
                rgb, ea,
            )
            i += 2
        }
    }

    /** Strokes a circular arc or full circle. */
    fun strokeArc(
        cx: Double, cy: Double, radius: Double,
        startAngle: Double, endAngle: Double,
        width: Double, rgb: Int, alpha: Double = 1.0,
        anticlockwise: Boolean = false,
    ) {
        if (alpha * mAlpha[top] <= 0.002 || radius <= 0.05 || width <= 0.0) return
        var sweep = endAngle - startAngle
        if (anticlockwise) {
            if (sweep > 0.0) sweep -= PI * 2.0
        } else {
            if (sweep < 0.0) sweep += PI * 2.0
        }
        val absSweep = abs(sweep)
        if (absSweep < 1e-5) return
        val closed = abs(absSweep - PI * 2.0) < 1e-3
        val sc = currentScaleApprox()
        val segs = max(4, ceil(absSweep * clamp(radius * sc * 0.14, 3.0, 14.0)).toInt()).coerceAtMost(96)
        val count = if (closed) segs else segs + 1
        val pts = DoubleArray(count * 2)
        for (i in 0 until count) {
            val t = i.toDouble() / segs
            val ang = startAngle + sweep * t
            pts[i * 2] = cx + cos(ang) * radius
            pts[i * 2 + 1] = cy + sin(ang) * radius
        }
        strokePolyline(pts, count, closed = closed, width = width, rgb = rgb, alpha = alpha)
    }

    /** Draws a soft Gaussian radial glow disc using the reserved procedural sprite. */
    fun drawGlowDisc(cx: Double, cy: Double, radius: Double, rgb: Int, alpha: Double) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002 || radius <= 0.1) return
        emitStageQuad(
            transformX(cx - radius, cy - radius), transformY(cx - radius, cy - radius), SonnetAtlas.GLOW_U0, SonnetAtlas.GLOW_V0,
            transformX(cx - radius, cy + radius), transformY(cx - radius, cy + radius), SonnetAtlas.GLOW_U0, SonnetAtlas.GLOW_V1,
            transformX(cx + radius, cy + radius), transformY(cx + radius, cy + radius), SonnetAtlas.GLOW_U1, SonnetAtlas.GLOW_V1,
            transformX(cx + radius, cy - radius), transformY(cx + radius, cy - radius), SonnetAtlas.GLOW_U1, SonnetAtlas.GLOW_V0,
            rgb, ea,
        )
    }

    /**
     * Fills an arbitrary simple polygon (convex OR concave) via robust ear-clipping triangulation.
     * Falls back cleanly to a centroid fan for self-intersecting/degenerate paths.
     */
    fun fillPolygon(coords: DoubleArray, pointCount: Int, rgb: Int, alpha: Double = 1.0) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002 || pointCount < 3) return
        // Deduplicate closing vertex if equal to start.
        var n = pointCount
        while (n > 2 && hypot(coords[(n - 1) * 2] - coords[0], coords[(n - 1) * 2 + 1] - coords[1]) < 1e-4) {
            n--
        }
        if (n < 3) return
        if (n == 3) {
            fillTri(coords[0], coords[1], coords[2], coords[3], coords[4], coords[5], rgb, alpha)
            return
        }
        if (n == 4) {
            fillQuad(coords[0], coords[1], coords[2], coords[3], coords[4], coords[5], coords[6], coords[7], rgb, alpha)
            return
        }

        // Compute signed area to orient indices CCW.
        var area2 = 0.0
        for (i in 0 until n) {
            val j = (i + 1) % n
            area2 += coords[i * 2] * coords[j * 2 + 1] - coords[j * 2] * coords[i * 2 + 1]
        }
        if (abs(area2) < 1e-5) return

        val idx = IntArray(n) { if (area2 > 0.0) it else n - 1 - it }
        var rem = n
        var guard = 0
        val maxGuard = n * n * 2

        while (rem > 3 && guard < maxGuard) {
            var clipped = false
            for (k in 0 until rem) {
                guard++
                val iPrev = idx[(k + rem - 1) % rem]
                val iCurr = idx[k]
                val iNext = idx[(k + 1) % rem]
                val ax = coords[iPrev * 2]; val ay = coords[iPrev * 2 + 1]
                val bx = coords[iCurr * 2]; val by = coords[iCurr * 2 + 1]
                val cx = coords[iNext * 2]; val cy = coords[iNext * 2 + 1]
                val cross = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
                if (cross <= 1e-6) continue

                var containsAny = false
                for (m in 0 until rem) {
                    val im = idx[m]
                    if (im == iPrev || im == iCurr || im == iNext) continue
                    if (pointInTriangle(coords[im * 2], coords[im * 2 + 1], ax, ay, bx, by, cx, cy)) {
                        containsAny = true
                        break
                    }
                }
                if (!containsAny) {
                    fillTri(ax, ay, bx, by, cx, cy, rgb, alpha)
                    for (s in k until rem - 1) idx[s] = idx[s + 1]
                    rem--
                    clipped = true
                    break
                }
            }
            if (!clipped) {
                // Degenerate/self-intersecting fallback: simple triangle fan from idx[0].
                val a = idx[0]
                for (k in 1 until rem - 1) {
                    val b = idx[k]
                    val c = idx[k + 1]
                    fillTri(
                        coords[a * 2], coords[a * 2 + 1],
                        coords[b * 2], coords[b * 2 + 1],
                        coords[c * 2], coords[c * 2 + 1],
                        rgb, alpha,
                    )
                }
                return
            }
        }
        if (rem == 3) {
            fillTri(
                coords[idx[0] * 2], coords[idx[0] * 2 + 1],
                coords[idx[1] * 2], coords[idx[1] * 2 + 1],
                coords[idx[2] * 2], coords[idx[2] * 2 + 1],
                rgb, alpha,
            )
        }
    }

    private fun pointInTriangle(
        px: Double, py: Double,
        ax: Double, ay: Double,
        bx: Double, by: Double,
        cx: Double, cy: Double,
    ): Boolean {
        val d1 = (px - bx) * (ay - by) - (ax - bx) * (py - by)
        val d2 = (px - cx) * (by - cy) - (bx - cx) * (py - cy)
        val d3 = (px - ax) * (cy - ay) - (cx - ax) * (py - ay)
        val hasNeg = (d1 < -1e-6) || (d2 < -1e-6) || (d3 < -1e-6)
        val hasPos = (d1 > 1e-6) || (d2 > 1e-6) || (d3 > 1e-6)
        return !(hasNeg && hasPos)
    }

    /** Draws a single grapheme centered at `(x, y)` in local coordinates. */
    fun drawGlyphCentered(
        grapheme: String,
        x: Double,
        y: Double,
        fontSize: Double,
        style: SonnetGlyphStyle,
        rgb: Int,
        alpha: Double = 1.0,
    ) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002 || fontSize <= 0.2) return
        val reg = SonnetAtlas.getGlyph(grapheme, style)
        if (reg.isEmpty) return
        val gx0 = x + reg.normOffX * fontSize
        val gy0 = y + reg.normOffY * fontSize
        val gx1 = gx0 + reg.normWidth * fontSize
        val gy1 = gy0 + reg.normHeight * fontSize
        emitStageQuad(
            transformX(gx0, gy0), transformY(gx0, gy0), reg.u0, reg.v0,
            transformX(gx0, gy1), transformY(gx0, gy1), reg.u0, reg.v1,
            transformX(gx1, gy1), transformY(gx1, gy1), reg.u1, reg.v1,
            transformX(gx1, gy0), transformY(gx1, gy0), reg.u1, reg.v0,
            rgb, ea,
        )
    }

    /**
     * Draws a full string with `anchorX` (`0.0` left, `0.5` center, `1.0` right),
     * `anchorY` (`0.5` vertical middle), and optional `letterSpacing` (in pixels).
     */
    fun drawText(
        text: String,
        x: Double,
        y: Double,
        fontSize: Double,
        style: SonnetGlyphStyle,
        rgb: Int,
        alpha: Double = 1.0,
        anchorX: Double = 0.5,
        anchorY: Double = 0.5,
        letterSpacing: Double = 0.0,
    ) {
        val ea = alpha * mAlpha[top]
        if (ea <= 0.002 || text.isEmpty() || fontSize <= 0.2) return
        val graphemes = SonnetProgramCompiler.splitGraphemes(text)
        if (graphemes.isEmpty()) return
        val regions = Array(graphemes.size) { SonnetAtlas.getGlyph(graphemes[it], style) }
        var totalW = 0.0
        for (i in regions.indices) {
            totalW += regions[i].normAdvance * fontSize
            if (i + 1 < regions.size) totalW += letterSpacing
        }
        val yAdj = (0.5 - anchorY) * fontSize
        var cursor = x - totalW * anchorX
        for (i in regions.indices) {
            val reg = regions[i]
            val adv = reg.normAdvance * fontSize
            if (!reg.isEmpty) {
                val cx = cursor + adv * 0.5
                val cy = y + yAdj
                val gx0 = cx + reg.normOffX * fontSize
                val gy0 = cy + reg.normOffY * fontSize
                val gx1 = gx0 + reg.normWidth * fontSize
                val gy1 = gy0 + reg.normHeight * fontSize
                emitStageQuad(
                    transformX(gx0, gy0), transformY(gx0, gy0), reg.u0, reg.v0,
                    transformX(gx0, gy1), transformY(gx0, gy1), reg.u0, reg.v1,
                    transformX(gx1, gy1), transformY(gx1, gy1), reg.u1, reg.v1,
                    transformX(gx1, gy0), transformY(gx1, gy0), reg.u1, reg.v0,
                    rgb, ea,
                )
            }
            cursor += adv + letterSpacing
        }
    }

    /** Multi-tap bokeh draw wrapper used for `fast-blur` transitions & `outroBlur`. */
    inline fun drawBlurred(blurPx: Double, crossinline draw: (offsetAlpha: Double) -> Unit) {
        if (blurPx <= 0.6) {
            draw(1.0)
            return
        }
        val radius = min(22.0, blurPx * 0.65)
        val taps = 6
        val perTap = 0.56 / taps
        // Center anchor slightly softened
        draw(0.44)
        for (i in 0 until taps) {
            val ang = i * (PI * 2.0 / taps) + 0.35
            push()
            translate(cos(ang) * radius, sin(ang) * radius)
            draw(perTap)
            pop()
        }
    }

    /**
     * Uploads all accumulated sub-batches and executes them in **strict FIFO painter's order**
     * inside a single MC 26.3 [RenderPass], guaranteeing buffer recycling even on exceptions.
     */
    fun flush(renderTarget: RenderTarget) {
        try {
            if (batches.isEmpty()) return
            val tex = SonnetAtlas.flushAndGetTexture() ?: return

            val prepared = ArrayList<Pair<RenderPipeline, MeshDraw>>(batches.size)
            for (sub in batches) {
                if (sub.quadCount == 0) continue
                val meshData = sub.builder.build() ?: continue
                meshData.use { data ->
                    val vf = sub.pipeline.getVertexFormatBinding(0) ?: return@use
                    val vSlice = MeshDraw.DefaultUploader.upload(vf, data.vertexBuffer())
                    val indexCount = data.drawState().indexCount
                    if (indexCount > 0) {
                        val draw = MeshDraw(
                            vSlice,
                            MeshDraw.MeshIndexBinding.Sequential(PrimitiveTopology.QUADS),
                            indexCount,
                        )
                        prepared.add(sub.pipeline to draw)
                    }
                }
            }

            if (prepared.isEmpty()) return

            val dynamicTransforms = getDynamicTransformsUniform()
            renderTarget.createRenderPass(PASS_LABEL).use { pass ->
                pass.setupRenderTypeScissor()
                pass.bindDefaultUniforms()
                pass.bindDynamicTransformsUniform(dynamicTransforms)
                var boundPipeline: RenderPipeline? = null
                for ((pipeline, draw) in prepared) {
                    if (pipeline !== boundPipeline) {
                        pass.setPipeline(pipeline)
                        pass.setUniform("Sampler0", tex)
                        boundPipeline = pipeline
                    }
                    pass.bindAndDraw(draw)
                }
            }
        } finally {
            batches.clear()
            currentBatch = null
            ClientTesselator.recycleAll(allocators)
            allocators.clear()
        }
    }

    private fun clamp(v: Double, lo: Double, hi: Double): Double = max(lo, min(hi, v))
}

/**
 * Drop-in Kotlin port of PixiJS `SonnetAnimatedGraphics` (`sonnetAnimatedGraphics.ts`).
 *
 * Records all 9 vector commands (`moveTo`, `lineTo`, `bezierCurveTo`, `quadraticCurveTo`,
 * `arc`, `circle`, `rect`, `fill`, `stroke`) — including `.fill(...).stroke(...)` chains
 * via `lastPath` retention — and replays them with exact golden-ratio staggered stroke
 * draw-in, left-to-right rect wipe, seeded circle start-angle jitter, and exit retraction.
 */
class SonnetAnimatedGraphics(private val seed: Long = 0L) {

    companion object {
        private const val GOLDEN = 0.6180339887498949
        private const val STROKE_SPAN = 0.50
        private const val STROKE_SLIDE = 0.50
        private const val FILL_SPAN = 0.44
        private const val FILL_SLIDE = 0.56
    }

    private sealed class PathCmd {
        class MoveTo(val x: Double, val y: Double) : PathCmd()
        class LineTo(val x: Double, val y: Double) : PathCmd()
        class QuadTo(val cx: Double, val cy: Double, val x: Double, val y: Double) : PathCmd()
        class BezierTo(val cx1: Double, val cy1: Double, val cx2: Double, val cy2: Double, val x: Double, val y: Double) : PathCmd()
        class Arc(val x: Double, val y: Double, val r: Double, val start: Double, val end: Double, val acw: Boolean) : PathCmd()
        class Circle(val x: Double, val y: Double, val r: Double) : PathCmd()
        class Rect(val x: Double, val y: Double, val w: Double, val h: Double) : PathCmd()
    }

    private sealed class RecordedOp {
        class StrokeOp(
            val cmds: List<PathCmd>,
            val color: Int,
            val width: Double,
            val alpha: Double,
            val rectHint: PathCmd.Rect?,
            val polyHint: Boolean,
        ) : RecordedOp()

        class FillOp(
            val cmds: List<PathCmd>,
            val color: Int,
            val alpha: Double,
            val rectHint: PathCmd.Rect?,
        ) : RecordedOp()
    }

    private var currentPath = ArrayList<PathCmd>()
    private var lastPath: List<PathCmd> = emptyList()
    private val ops = ArrayList<RecordedOp>()

    private val strokeIndices = ArrayList<Int>()
    private val fillIndices = ArrayList<Int>()

    fun clear() {
        currentPath.clear()
        lastPath = emptyList()
        ops.clear()
        strokeIndices.clear()
        fillIndices.clear()
    }

    fun moveTo(x: Double, y: Double): SonnetAnimatedGraphics {
        currentPath.add(PathCmd.MoveTo(x, y))
        return this
    }

    fun lineTo(x: Double, y: Double): SonnetAnimatedGraphics {
        currentPath.add(PathCmd.LineTo(x, y))
        return this
    }

    fun quadraticCurveTo(cx: Double, cy: Double, x: Double, y: Double): SonnetAnimatedGraphics {
        currentPath.add(PathCmd.QuadTo(cx, cy, x, y))
        return this
    }

    fun bezierCurveTo(cx1: Double, cy1: Double, cx2: Double, cy2: Double, x: Double, y: Double): SonnetAnimatedGraphics {
        currentPath.add(PathCmd.BezierTo(cx1, cy1, cx2, cy2, x, y))
        return this
    }

    fun arc(x: Double, y: Double, r: Double, start: Double, end: Double, anticlockwise: Boolean = false): SonnetAnimatedGraphics {
        currentPath.add(PathCmd.Arc(x, y, r, start, end, anticlockwise))
        return this
    }

    fun circle(x: Double, y: Double, r: Double): SonnetAnimatedGraphics {
        currentPath.add(PathCmd.Circle(x, y, r))
        return this
    }

    fun rect(x: Double, y: Double, w: Double, h: Double): SonnetAnimatedGraphics {
        currentPath.add(PathCmd.Rect(x, y, w, h))
        return this
    }

    /** Convenience for diagonal hatching clipped analytically against `[rx, ry, rx+rw, ry+rh]`. */
    fun addClippedLine(
        x0: Double, y0: Double, x1: Double, y1: Double,
        rx: Double, ry: Double, rw: Double, rh: Double,
    ): SonnetAnimatedGraphics {
        // Liang-Barsky clip
        val dx = x1 - x0
        val dy = y1 - y0
        var t0 = 0.0
        var t1 = 1.0
        val p = doubleArrayOf(-dx, dx, -dy, dy)
        val q = doubleArrayOf(x0 - rx, rx + rw - x0, y0 - ry, ry + rh - y0)
        for (i in 0 until 4) {
            if (abs(p[i]) < 1e-9) {
                if (q[i] < 0.0) return this
            } else {
                val r = q[i] / p[i]
                if (p[i] < 0.0) {
                    if (r > t1) return this
                    if (r > t0) t0 = r
                } else {
                    if (r < t0) return this
                    if (r < t1) t1 = r
                }
            }
        }
        if (t1 >= t0) {
            moveTo(x0 + t0 * dx, y0 + t0 * dy)
            lineTo(x0 + t1 * dx, y0 + t1 * dy)
        }
        return this
    }

    fun stroke(color: Int, width: Double = 1.0, alpha: Double = 1.0): SonnetAnimatedGraphics {
        val active = if (currentPath.isNotEmpty()) currentPath.toList() else lastPath
        if (active.isEmpty()) return this
        val rHint = active.singleOrNull() as? PathCmd.Rect
        strokeIndices.add(ops.size)
        ops.add(RecordedOp.StrokeOp(active, color, width, alpha, rHint, polyHint = false))
        lastPath = active
        currentPath = ArrayList()
        return this
    }

    fun fill(color: Int, alpha: Double = 1.0): SonnetAnimatedGraphics {
        val active = if (currentPath.isNotEmpty()) currentPath.toList() else lastPath
        if (active.isEmpty()) return this
        val rHint = active.singleOrNull() as? PathCmd.Rect
        fillIndices.add(ops.size)
        ops.add(RecordedOp.FillOp(active, color, alpha, rHint))
        lastPath = active
        currentPath = ArrayList()
        return this
    }

    fun isEmpty(): Boolean = ops.isEmpty()

    /** Renders all recorded operations at normalized progress `p in [0..1]`. */
    fun render(
        canvas: SonnetCanvas,
        progress: Double,
        mode: SonnetDrawMode = SonnetDrawMode.ENTER,
        alphaScale: Double = 1.0,
    ) {
        if (ops.isEmpty() || alphaScale <= 0.002) return
        val clamped = SonnetMotion.clamp01(progress)
        if (mode == SonnetDrawMode.ENTER && clamped <= 0.0005) return
        if (mode == SonnetDrawMode.EXIT && clamped >= 0.9995) return

        val phase = SonnetRandom.hash01(seed, 0x517cc1b7)
        val totalStrokes = max(1, strokeIndices.size)
        val totalFills = max(1, fillIndices.size)
        var sOrd = 0
        var fOrd = 0

        for (opIdx in ops.indices) {
            when (val op = ops[opIdx]) {
                is RecordedOp.StrokeOp -> {
                    val slot = if (totalStrokes <= 1) 0.0 else ((sOrd * GOLDEN + phase) % 1.0)
                    val start = slot * STROKE_SLIDE
                    val localT = SonnetMotion.clamp01((clamped - start) / STROKE_SPAN)
                    val eased = if (mode == SonnetDrawMode.ENTER) {
                        SonnetMotion.easeOutCubic(localT)
                    } else {
                        1.0 - SonnetMotion.easeInCubic(localT)
                    }
                    if (eased > 0.001) {
                        val a = op.alpha * alphaScale
                        if (mode == SonnetDrawMode.EXIT) {
                            renderStrokePath(canvas, op.cmds, op.color, op.width, a, trimStart = 1.0 - eased, trimEnd = 1.0, opIdx = opIdx)
                        } else {
                            renderStrokePath(canvas, op.cmds, op.color, op.width, a, trimStart = 0.0, trimEnd = eased, opIdx = opIdx)
                        }
                    }
                    sOrd++
                }
                is RecordedOp.FillOp -> {
                    val slot = if (totalFills <= 1) 0.0 else ((fOrd * GOLDEN + phase + 0.27) % 1.0)
                    val start = slot * FILL_SLIDE
                    val localT = SonnetMotion.clamp01((clamped - start) / FILL_SPAN)
                    val eased = if (mode == SonnetDrawMode.ENTER) {
                        SonnetMotion.easeOutCubic(localT)
                    } else {
                        1.0 - SonnetMotion.easeInCubic(localT)
                    }
                    if (eased > 0.001) {
                        val a = op.alpha * alphaScale
                        if (op.rectHint != null) {
                            val r = op.rectHint
                            if (mode == SonnetDrawMode.ENTER) {
                                canvas.fillRect(r.x, r.y, r.w * eased, r.h, op.color, a * min(1.0, eased * 1.4))
                            } else {
                                val off = r.w * (1.0 - eased)
                                canvas.fillRect(r.x + off, r.y, r.w * eased, r.h, op.color, a * min(1.0, eased * 1.4))
                            }
                        } else {
                            renderFillPath(canvas, op.cmds, op.color, a * eased)
                        }
                    }
                    fOrd++
                }
            }
        }
    }

    private fun renderStrokePath(
        canvas: SonnetCanvas,
        cmds: List<PathCmd>,
        color: Int,
        width: Double,
        alpha: Double,
        trimStart: Double,
        trimEnd: Double,
        opIdx: Int,
    ) {
        if (trimEnd <= trimStart + 1e-4) return
        // Convert path into discrete subpaths, then stroke trimmed range `[trimStart, trimEnd]` of each subpath.
        val subpaths = buildSubpaths(cmds, opIdx)
        for (sp in subpaths) {
            if (sp.count < 2) continue
            if (trimStart <= 0.001 && trimEnd >= 0.999) {
                canvas.strokePolyline(sp.pts, sp.count, closed = sp.closed, width = width, rgb = color, alpha = alpha)
                continue
            }
            val n = if (sp.closed) sp.count + 1 else sp.count
            val cum = DoubleArray(n)
            var total = 0.0
            for (i in 1 until n) {
                val p0 = (i - 1) % sp.count
                val p1 = i % sp.count
                total += hypot(sp.pts[p1 * 2] - sp.pts[p0 * 2], sp.pts[p1 * 2 + 1] - sp.pts[p0 * 2 + 1])
                cum[i] = total
            }
            if (total < 1e-4) continue
            val d0 = total * trimStart
            val d1 = total * trimEnd
            val out = DoubleArray((n + 2) * 2)
            var outCount = 0
            for (i in 1 until n) {
                val s0 = cum[i - 1]
                val s1 = cum[i]
                if (s1 < d0 || s0 > d1) continue
                val segLen = max(1e-6, s1 - s0)
                val p0 = (i - 1) % sp.count
                val p1 = i % sp.count
                val x0 = sp.pts[p0 * 2]; val y0 = sp.pts[p0 * 2 + 1]
                val x1 = sp.pts[p1 * 2]; val y1 = sp.pts[p1 * 2 + 1]
                val ta = ((d0 - s0) / segLen).coerceIn(0.0, 1.0)
                val tb = ((d1 - s0) / segLen).coerceIn(0.0, 1.0)
                val ax = x0 + (x1 - x0) * ta
                val ay = y0 + (y1 - y0) * ta
                val bx = x0 + (x1 - x0) * tb
                val by = y0 + (y1 - y0) * tb
                if (outCount == 0) {
                    out[0] = ax; out[1] = ay; outCount = 1
                }
                out[outCount * 2] = bx; out[outCount * 2 + 1] = by; outCount++
            }
            if (outCount >= 2) {
                canvas.strokePolyline(out, outCount, closed = false, width = width, rgb = color, alpha = alpha)
            }
        }
    }

    private fun renderFillPath(canvas: SonnetCanvas, cmds: List<PathCmd>, color: Int, alpha: Double) {
        // Fast path for single circle or single rect
        if (cmds.size == 1) {
            when (val c = cmds[0]) {
                is PathCmd.Circle -> {
                    canvas.fillCircle(c.x, c.y, c.r, color, alpha)
                    return
                }
                is PathCmd.Rect -> {
                    canvas.fillRect(c.x, c.y, c.w, c.h, color, alpha)
                    return
                }
                else -> {}
            }
        }
        val subpaths = buildSubpaths(cmds, 0)
        for (sp in subpaths) {
            if (sp.count >= 3) {
                canvas.fillPolygon(sp.pts, sp.count, color, alpha)
            }
        }
    }

    private class Subpath(val pts: DoubleArray, val count: Int, val closed: Boolean)

    private fun buildSubpaths(cmds: List<PathCmd>, opIdx: Int): List<Subpath> {
        val result = ArrayList<Subpath>(4)
        var buf = DoubleArray(32)
        var count = 0
        var curX = 0.0
        var curY = 0.0

        fun addPt(x: Double, y: Double) {
            if ((count + 1) * 2 > buf.size) buf = buf.copyOf(buf.size * 2)
            buf[count * 2] = x
            buf[count * 2 + 1] = y
            count++
            curX = x
            curY = y
        }

        fun flush(closed: Boolean = false) {
            if (count >= 2) {
                result.add(Subpath(buf.copyOf(count * 2), count, closed))
            }
            count = 0
        }

        for (cmdIdx in cmds.indices) {
            when (val c = cmds[cmdIdx]) {
                is PathCmd.MoveTo -> {
                    flush()
                    addPt(c.x, c.y)
                }
                is PathCmd.LineTo -> {
                    if (count == 0) addPt(curX, curY)
                    addPt(c.x, c.y)
                }
                is PathCmd.QuadTo -> {
                    val sx = curX; val sy = curY
                    if (count == 0) addPt(sx, sy)
                    val approx = hypot(c.cx - sx, c.cy - sy) + hypot(c.x - c.cx, c.y - c.cy)
                    val steps = ceil(approx / 10.0).toInt().coerceIn(8, 36)
                    for (i in 1..steps) {
                        val t = i.toDouble() / steps
                        val mt = 1.0 - t
                        addPt(
                            mt * mt * sx + 2.0 * mt * t * c.cx + t * t * c.x,
                            mt * mt * sy + 2.0 * mt * t * c.cy + t * t * c.y,
                        )
                    }
                }
                is PathCmd.BezierTo -> {
                    val sx = curX; val sy = curY
                    if (count == 0) addPt(sx, sy)
                    val approx = hypot(c.cx1 - sx, c.cy1 - sy) + hypot(c.cx2 - c.cx1, c.cy2 - c.cy1) + hypot(c.x - c.cx2, c.y - c.cy2)
                    val steps = ceil(approx / 10.0).toInt().coerceIn(10, 44)
                    for (i in 1..steps) {
                        val t = i.toDouble() / steps
                        val mt = 1.0 - t
                        val mt2 = mt * mt
                        val t2 = t * t
                        addPt(
                            mt2 * mt * sx + 3.0 * mt2 * t * c.cx1 + 3.0 * mt * t2 * c.cx2 + t2 * t * c.x,
                            mt2 * mt * sy + 3.0 * mt2 * t * c.cy1 + 3.0 * mt * t2 * c.cy2 + t2 * t * c.y,
                        )
                    }
                }
                is PathCmd.Arc -> {
                    var sweep = c.end - c.start
                    if (c.acw) {
                        if (sweep > 0.0) sweep -= PI * 2.0
                    } else {
                        if (sweep < 0.0) sweep += PI * 2.0
                    }
                    val steps = ceil(abs(sweep) * max(4.0, c.r * 0.12)).toInt().coerceIn(6, 64)
                    for (i in 0..steps) {
                        val ang = c.start + sweep * (i.toDouble() / steps)
                        addPt(c.x + cos(ang) * c.r, c.y + sin(ang) * c.r)
                    }
                }
                is PathCmd.Circle -> {
                    flush()
                    val startAng = SonnetRandom.hash01(seed, opIdx * 131 + cmdIdx * 17) * PI * 2.0
                    val steps = ceil(c.r * 0.42).toInt().coerceIn(14, 56)
                    val pts = DoubleArray(steps * 2)
                    for (i in 0 until steps) {
                        val ang = startAng + (PI * 2.0 * i) / steps
                        pts[i * 2] = c.x + cos(ang) * c.r
                        pts[i * 2 + 1] = c.y + sin(ang) * c.r
                    }
                    result.add(Subpath(pts, steps, closed = true))
                }
                is PathCmd.Rect -> {
                    flush()
                    val pts = doubleArrayOf(
                        c.x, c.y,
                        c.x + c.w, c.y,
                        c.x + c.w, c.y + c.h,
                        c.x, c.y + c.h,
                    )
                    result.add(Subpath(pts, 4, closed = true))
                }
            }
        }
        flush()
        return result
    }
}
