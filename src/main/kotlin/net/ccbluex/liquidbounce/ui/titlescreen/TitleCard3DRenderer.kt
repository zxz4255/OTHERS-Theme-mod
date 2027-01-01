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
 */

package net.ccbluex.liquidbounce.ui.titlescreen

import net.minecraft.client.gui.GuiGraphicsExtractor
import org.joml.Matrix3x2f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Clean affine-exact 3D tilted card projection & rendering engine for the Title Screen's 3D Card Mode.
 *
 * Uses exact parallel-3D projection so the card's 4 corners form an exact coplanar parallelogram
 * matching [Matrix3x2f] with 0.0px error at every corner — guaranteeing that icons, text, buttons,
 * search inputs, and server rows align 100% flush inside every 3D tilted card with zero overlap.
 *
 * Renders clean borderless, shadow-free translucent glass panels (no drop shadows, no progressive
 * shadow slabs, and no white edges).
 */
object TitleCard3DRenderer {

    data class Pt2(val x: Float, val y: Float)

    data class ProjectedCard3D(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val yawDeg: Float,
        val pitchDeg: Float,
        val popZ: Float,
        val frontTL: Pt2,
        val frontTR: Pt2,
        val frontBR: Pt2,
        val frontBL: Pt2,
    ) {
        /**
         * Exact convex-quad point-in-polygon hit test on the 3D projected front face.
         */
        fun contains(px: Float, py: Float): Boolean {
            return pointInQuad(px, py, frontTL, frontTR, frontBR, frontBL)
        }

        /**
         * Exact inverse affine transform from screen `(px, py)` back into card-local `(0..w, 0..h)`.
         */
        fun unprojectToLocal(px: Float, py: Float): Pt2? {
            val ux = frontTR.x - frontTL.x
            val uy = frontTR.y - frontTL.y
            val vx = frontBL.x - frontTL.x
            val vy = frontBL.y - frontTL.y
            val det = ux * vy - uy * vx
            if (abs(det) < 1e-5f) return null

            val dx = px - frontTL.x
            val dy = py - frontTL.y
            val u = (dx * vy - dy * vx) / det
            val v = (ux * dy - uy * dx) / det
            if (u < 0f || u > 1f || v < 0f || v > 1f) return null
            return Pt2(u * w, v * h)
        }

        /**
         * Maps normalized `(u, v) in [0..1]x[0..1]` onto the projected 3D front quad.
         */
        fun evalFront(u: Float, v: Float): Pt2 {
            return Pt2(
                frontTL.x + (frontTR.x - frontTL.x) * u + (frontBL.x - frontTL.x) * v,
                frontTL.y + (frontTR.y - frontTL.y) * u + (frontBL.y - frontTL.y) * v,
            )
        }

        /**
         * Builds the EXACT 2D affine [Matrix3x2f] that maps `(0,0)->frontTL`, `(w,0)->frontTR`,
         * `(0,h)->frontBL`, and `(w,h)->frontBR` with 0.000px error.
         */
        fun buildContentMatrix(out: Matrix3x2f = Matrix3x2f()): Matrix3x2f {
            val invW = 1f / w.coerceAtLeast(1f)
            val invH = 1f / h.coerceAtLeast(1f)
            val axX = (frontTR.x - frontTL.x) * invW
            val axY = (frontTR.y - frontTL.y) * invW
            val ayX = (frontBL.x - frontTL.x) * invH
            val ayY = (frontBL.y - frontTL.y) * invH
            return out.set(
                axX, axY,
                ayX, ayY,
                frontTL.x, frontTL.y,
            )
        }
    }

    /**
     * Projects a 2D card `(x, y, w, h)` into a clean affine-exact 3D tilted plane so card shells
     * and native UI content share the exact same 4 corner coordinates with zero drift or overlap.
     */
    fun project(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        yawDeg: Float,
        pitchDeg: Float,
        popZ: Float,
        thickness: Float,
        perspective: Float,
        camX: Float,
        camY: Float,
    ): ProjectedCard3D {
        val cx = x + w * 0.5f
        val cy = y + h * 0.5f
        val hw = w * 0.5f
        val hh = h * 0.5f

        val clampedYaw = yawDeg.coerceIn(-12f, 12f)
        val clampedPitch = pitchDeg.coerceIn(-4.5f, 4.5f)
        val yaw = (clampedYaw * PI / 180.0).toFloat()
        val pitch = (clampedPitch * PI / 180.0).toFloat()

        // Uniform Z hover scale keeps cards popping cleanly without warping edges out of alignment
        val zScale = (perspective / (perspective - popZ).coerceAtLeast(360f)).coerceIn(0.92f, 1.05f)

        // Subtle, refined affine 3D tilt basis vectors (clean shallow angle, crisp legibility)
        val axX = cos(yaw).coerceAtLeast(0.93f) * zScale
        val axY = sin(yaw) * 0.052f * zScale
        val ayX = -sin(pitch) * 0.025f * zScale
        val ayY = cos(pitch).coerceAtLeast(0.97f) * zScale

        fun evalLocal(lx: Float, ly: Float): Pt2 = Pt2(
            cx + lx * axX + ly * ayX,
            cy + lx * axY + ly * ayY,
        )

        return ProjectedCard3D(
            x = x, y = y, w = w, h = h,
            yawDeg = clampedYaw, pitchDeg = clampedPitch, popZ = popZ,
            frontTL = evalLocal(-hw, -hh),
            frontTR = evalLocal(hw, -hh),
            frontBR = evalLocal(hw, hh),
            frontBL = evalLocal(-hw, hh),
        )
    }

    /**
     * Renders a crisp, clean, borderless & shadow-free 3D tilted card body:
     * - No drop shadows
     * - No progressive layered shadow/extrusion walls
     * - No white border lines
     * Only the clean translucent tinted surface, smooth horizontal hover sweep, and subtle glass sheen.
     */
    fun drawCardShell(
        ctx: GuiGraphicsExtractor,
        card: ProjectedCard3D,
        baseBgColor: Int,
        accentColor: Int,
        hoverProgress: Float,
        cursorLocalU: Float = 0.5f,
        cursorLocalV: Float = 0.5f,
        borderAlpha: Float = 0.0f,
    ) {
        val hover = hoverProgress.coerceIn(0f, 1f)

        // 1) Clean translucent 3D tilted card surface (no shadows, no white borders)
        val nearShade = brightenColor(baseBgColor, 1.06f)
        val farShade = darkenColor(baseBgColor, 0.92f)
        val cTL = if (card.yawDeg >= 0f) nearShade else farShade
        val cTR = if (card.yawDeg >= 0f) farShade else nearShade
        val cBR = darkenColor(cTR, 0.96f)
        val cBL = darkenColor(cTL, 0.96f)

        TitleVectorIcons.fillQuad(
            ctx,
            card.frontTL.x, card.frontTL.y,
            card.frontTR.x, card.frontTR.y,
            card.frontBR.x, card.frontBR.y,
            card.frontBL.x, card.frontBL.y,
            cTL, cTR, cBR, cBL,
        )

        // 2) Horizontal LiquidBounce accent sweep fill clipped cleanly inside the 3D tilted quad
        if (hover > 0.005f) {
            val sTopR = card.evalFront(hover, 0f)
            val sBotR = card.evalFront(hover, 1f)
            val sweepNear = withAlpha(accentColor, 0.90f)
            val sweepFar = withAlpha(darkenColor(accentColor, 0.84f), 0.84f)
            TitleVectorIcons.fillQuad(
                ctx,
                card.frontTL.x, card.frontTL.y,
                sTopR.x, sTopR.y,
                sBotR.x, sBotR.y,
                card.frontBL.x, card.frontBL.y,
                sweepNear, sweepFar, sweepFar, sweepNear,
            )
        }

        // 3) Subtle interactive cursor sheen inside the card (no outer border or shadow)
        if (hover > 0.01f) {
            val sheenCenter = (0.18f + cursorLocalU * 0.64f).coerceIn(0.12f, 0.88f)
            val sheenHalfW = 0.22f
            val u0 = (sheenCenter - sheenHalfW).coerceIn(0f, 1f)
            val u1 = (sheenCenter + sheenHalfW).coerceIn(0f, 1f)
            val shTL = card.evalFront(u0, 0f)
            val shTR = card.evalFront(u1, 0f)
            val shBR = card.evalFront(u1, 1f)
            val shBL = card.evalFront(u0, 1f)
            val sheenAlpha = hover * 0.11f * (1.05f - abs(cursorLocalV - 0.5f) * 0.5f)
            TitleVectorIcons.fillQuad(
                ctx,
                shTL.x, shTL.y,
                shTR.x, shTR.y,
                shBR.x, shBR.y,
                shBL.x, shBL.y,
                withAlpha(0xFFFFFF, 0f),
                withAlpha(0xFFFFFF, sheenAlpha),
                withAlpha(0xFFFFFF, sheenAlpha * 0.35f),
                withAlpha(0xFFFFFF, 0f),
            )
        }
    }

    /**
     * Pushes the 3D card's exact affine [Matrix3x2f] onto `ctx.pose()` so any UI content drawn inside
     * [block] uses normal `(0..w, 0..h)` local coordinates while aligning 100% flush on the tilted card.
     */
    inline fun withCardContentTransform(
        ctx: GuiGraphicsExtractor,
        card: ProjectedCard3D,
        block: () -> Unit,
    ) {
        val mat = card.buildContentMatrix()
        val pose = ctx.pose()
        pose.pushMatrix()
        try {
            pose.mul(mat)
            block()
        } finally {
            pose.popMatrix()
        }
    }

    private fun pointInQuad(px: Float, py: Float, p0: Pt2, p1: Pt2, p2: Pt2, p3: Pt2): Boolean {
        val c0 = cross2d(p1.x - p0.x, p1.y - p0.y, px - p0.x, py - p0.y)
        val c1 = cross2d(p2.x - p1.x, p2.y - p1.y, px - p1.x, py - p1.y)
        val c2 = cross2d(p3.x - p2.x, p3.y - p2.y, px - p2.x, py - p2.y)
        val c3 = cross2d(p0.x - p3.x, p0.y - p3.y, px - p3.x, py - p3.y)
        val allPos = c0 >= 0f && c1 >= 0f && c2 >= 0f && c3 >= 0f
        val allNeg = c0 <= 0f && c1 <= 0f && c2 <= 0f && c3 <= 0f
        return allPos || allNeg
    }

    private fun cross2d(ax: Float, ay: Float, bx: Float, by: Float): Float = ax * by - ay * bx

    fun withAlpha(rgbOrArgb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        return (a shl 24) or (rgbOrArgb and 0x00FFFFFF)
    }

    fun lerpColor(c0: Int, c1: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val a0 = (c0 ushr 24) and 0xFF
        val r0 = (c0 ushr 16) and 0xFF
        val g0 = (c0 ushr 8) and 0xFF
        val b0 = c0 and 0xFF
        val a1 = (c1 ushr 24) and 0xFF
        val r1 = (c1 ushr 16) and 0xFF
        val g1 = (c1 ushr 8) and 0xFF
        val b1 = c1 and 0xFF
        val a = (a0 + (a1 - a0) * f).toInt().coerceIn(0, 255)
        val r = (r0 + (r1 - r0) * f).toInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * f).toInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * f).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun darkenColor(argb: Int, factor: Float): Int {
        val a = (argb ushr 24) and 0xFF
        val r = (((argb ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = (((argb ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((argb and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun brightenColor(argb: Int, factor: Float): Int {
        val a = (argb ushr 24) and 0xFF
        val r = (((argb ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = (((argb ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((argb and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}
