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
@file:Suppress("TooManyFunctions", "MagicNumber", "LongParameterList", "LargeClass")

package net.ccbluex.liquidbounce.ui.vangogh

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.ui.clickgui.world3d.ProjectedPoint
import net.ccbluex.liquidbounce.ui.clickgui.world3d.Surface3D
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.resources.Identifier
import org.joml.Matrix3x2fc
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hardware perspective-correct 3D GPU oil-painting renderer + custom anti-aliased vector art
 * for the Van Gogh *Starry Night* ClickGUI (`vangogh_surface.vsh` / `vangogh_surface.fsh`).
 */
object VanGoghShaderDraw {

    const val MODE_CANVAS = 0
    const val MODE_CRESCENT = 1
    const val MODE_HALO_RING = 2
    const val MODE_TOGGLE = 3
    const val MODE_MEDALLION_ORB = 4
    const val MODE_BRUSH_PILL = 5

    private val ID_CANVAS: Identifier = LiquidBounce.identifier("textures/gui/vangogh/canvas.png")
    private val ID_FX_MASK: Identifier = LiquidBounce.identifier("textures/gui/vangogh/fx_mask.png")
    private val ID_CRESCENT: Identifier = LiquidBounce.identifier("textures/gui/vangogh/crescent.png")
    private val ID_CRESCENT_FX: Identifier = LiquidBounce.identifier("textures/gui/vangogh/crescent_fx.png")
    private val ID_HALO_RING: Identifier = LiquidBounce.identifier("textures/gui/vangogh/halo_ring.png")

    private val startNano: Long = System.nanoTime()

    fun currentTimeTicks(): Int {
        val sec = ((System.nanoTime() - startNano) * 1e-9) % 500.0
        return (sec * 60.0).roundToInt().coerceIn(0, 30000)
    }

    fun currentTimeSeconds(): Float = ((System.nanoTime() - startNano) * 1e-9).toFloat()

    private fun linearSampler() = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)

    fun canvasSetup(): TextureSetup? = runCatching {
        val t0 = mc.textureManager.getTexture(ID_CANVAS)
        val t1 = mc.textureManager.getTexture(ID_FX_MASK)
        val s = linearSampler()
        TextureSetup.doubleTexture(t0.textureView, s, t1.textureView, s)
    }.getOrNull()

    fun crescentSetup(): TextureSetup? = runCatching {
        val t0 = mc.textureManager.getTexture(ID_CRESCENT)
        val t1 = mc.textureManager.getTexture(ID_CRESCENT_FX)
        val s = linearSampler()
        TextureSetup.doubleTexture(t0.textureView, s, t1.textureView, s)
    }.getOrNull()

    fun haloRingSetup(): TextureSetup? = runCatching {
        val t0 = mc.textureManager.getTexture(ID_HALO_RING)
        val t1 = mc.textureManager.getTexture(ID_FX_MASK)
        val s = linearSampler()
        TextureSetup.doubleTexture(t0.textureView, s, t1.textureView, s)
    }.getOrNull()

    fun packColorState(wMidnight: Float, wIris: Float, stateOrNocturne: Float, alpha: Float): Int {
        val r = (wMidnight.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val g = (wIris.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val b = (stateOrNocturne.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun packTilt(tiltX: Float, tiltY: Float): Int {
        val tx = (((tiltX.coerceIn(-1f, 1f) + 1f) * 127.5f).roundToInt()).coerceIn(0, 255)
        val ty = (((tiltY.coerceIn(-1f, 1f) + 1f) * 127.5f).roundToInt()).coerceIn(0, 255)
        return (tx shl 8) or ty
    }

    fun withAlpha(rgb24: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (rgb24 and 0xFFFFFF)
    }

    /**
     * Emits a hardware perspective-correct 3D quad (`u/w, v/w, 1/w`) on [surface] spanning local rectangle
     * `[lx0..lx1] x [ly0..ly1]` (where `0..surface.width` x `0..surface.height` is the full surface).
     */
    fun drawPerspectiveSubQuad(
        ctx: GuiGraphicsExtractor,
        surface: Surface3D,
        setup: TextureSetup,
        lx0: Float,
        ly0: Float,
        lx1: Float,
        ly1: Float,
        mode: Int,
        fxFlags: Int,
        wMidnight: Float = VanGoghState.wMidnight,
        wIris: Float = VanGoghState.wIris,
        stateOrNocturne: Float = VanGoghState.nocturneWeight,
        alpha: Float = 1f,
        animCode: Int = 0,
    ) {
        if (alpha <= 0.003f || lx1 <= lx0 || ly1 <= ly0) return

        val p0 = surface.project(lx0, ly0)
        val p1 = surface.project(lx0, ly1)
        val p2 = surface.project(lx1, ly1)
        val p3 = surface.project(lx1, ly0)

        val minX = min(min(p0.sx, p1.sx), min(p2.sx, p3.sx)).toInt() - 2
        val maxX = max(max(p0.sx, p1.sx), max(p2.sx, p3.sx)).toInt() + 3
        val minY = min(min(p0.sy, p1.sy), min(p2.sy, p3.sy)).toInt() - 2
        val maxY = max(max(p0.sy, p1.sy), max(p2.sy, p3.sy)).toInt() + 3
        val rawBounds = ScreenRectangle(minX, minY, max(1, maxX - minX), max(1, maxY - minY))
        val clipped = ctx.scissorStack.peek()?.intersection(rawBounds) ?: rawBounds
        if (clipped.width <= 0 || clipped.height <= 0) return

        val packedColor = packColorState(wMidnight, wIris, stateOrNocturne, alpha)
        val ticks = currentTimeTicks()
        val modeAndFx = (mode and 7) or (fxFlags and 0x7FF8)
        val tiltPacked = packTilt(surface.normalTiltX, surface.axisV.z.coerceIn(-1f, 1f))

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.vanGoghSurface(),
            textureSetup = setup,
            bounds = clipped,
        ) { pose ->
            fun emit(pt: ProjectedPoint, u: Float, v: Float) {
                val invW = 1f / max(1f, pt.depthW)
                addVertexWith2DPose(pose, pt.sx, pt.sy)
                    .setUv(u * invW, v * invW)
                    .setColor(packedColor)
                    .setUv1(ticks, modeAndFx)
                    .setUv2(tiltPacked, animCode)
                    .setLineWidth(invW)
            }
            emit(p0, 0f, 0f)
            emit(p1, 0f, 1f)
            emit(p2, 1f, 1f)
            emit(p3, 1f, 0f)
        }
    }

    /**
     * Emits a 2D (or pose-transformed) Van Gogh procedural shader element (`Toggle`, `Medallion Orb`, `Brush Pill`).
     */
    fun drawShaderRect2D(
        ctx: GuiGraphicsExtractor,
        setup: TextureSetup,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        mode: Int,
        stateOrNocturne: Float,
        alpha: Float = 1f,
        wMidnight: Float = VanGoghState.wMidnight,
        wIris: Float = VanGoghState.wIris,
    ) {
        if (w <= 0.5f || h <= 0.5f || alpha <= 0.003f) return
        val bounds = ctx.getBounds(x - 2f, y - 2f, x + w + 2f, y + h + 2f)
        if (bounds.width <= 0 || bounds.height <= 0) return

        val packedColor = packColorState(wMidnight, wIris, stateOrNocturne, alpha)
        val ticks = currentTimeTicks()
        val modeAndFx = mode and 7

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.vanGoghSurface(),
            textureSetup = setup,
            bounds = bounds,
        ) { pose ->
            fun emit(px: Float, py: Float, u: Float, v: Float) {
                addVertexWith2DPose(pose, px, py)
                    .setUv(u, v)
                    .setColor(packedColor)
                    .setUv1(ticks, modeAndFx)
                    .setUv2(0x8080, 0)
                    .setLineWidth(1f)
            }
            emit(x, y, 0f, 0f)
            emit(x, y + h, 0f, 1f)
            emit(x + w, y + h, 1f, 1f)
            emit(x + w, y, 1f, 0f)
        }
    }

    // =========================================================================
    // Anti-Aliased Vector Geometry Helpers (batching into GUI.triangles(false))
    // =========================================================================

    private fun VertexConsumer.emitAaSegment(
        pose: Matrix3x2fc,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        halfWidth: Float,
        coreArgb: Int,
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        val len = hypot(dx, dy)
        if (len < 1e-3f) return
        val nx = -dy / len
        val ny = dx / len

        val fringeArgb = coreArgb and 0x00FFFFFF
        val aa = 0.72f
        val hwCore = max(0.18f, halfWidth - aa * 0.45f)
        val hwOut = halfWidth + aa * 0.75f

        val ex = (dx / len) * (halfWidth * 0.45f)
        val ey = (dy / len) * (halfWidth * 0.45f)
        val ax0 = x0 - ex
        val ay0 = y0 - ey
        val ax1 = x1 + ex
        val ay1 = y1 + ey

        fun quad(oxA: Float, oyA: Float, cA: Int, oxB: Float, oyB: Float, cB: Int) {
            addVertexWith2DPose(pose, ax0 + oxA, ay0 + oyA).setColor(cA)
            addVertexWith2DPose(pose, ax1 + oxA, ay1 + oyA).setColor(cA)
            addVertexWith2DPose(pose, ax1 + oxB, ay1 + oyB).setColor(cB)

            addVertexWith2DPose(pose, ax0 + oxA, ay0 + oyA).setColor(cA)
            addVertexWith2DPose(pose, ax1 + oxB, ay1 + oyB).setColor(cB)
            addVertexWith2DPose(pose, ax0 + oxB, ay0 + oyB).setColor(cB)
        }

        // Left AA feather, solid core, right AA feather
        quad(-nx * hwOut, -ny * hwOut, fringeArgb, -nx * hwCore, -ny * hwCore, coreArgb)
        quad(-nx * hwCore, -ny * hwCore, coreArgb, nx * hwCore, ny * hwCore, coreArgb)
        quad(nx * hwCore, ny * hwCore, coreArgb, nx * hwOut, ny * hwOut, fringeArgb)
    }

    private fun VertexConsumer.emitAaArc(
        pose: Matrix3x2fc,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        startRad: Float,
        endRad: Float,
        segments: Int,
        halfWidth: Float,
        argb: Int,
    ) {
        var px = cx + cos(startRad) * rx
        var py = cy + sin(startRad) * ry
        for (i in 1..segments) {
            val a = startRad + (endRad - startRad) * (i.toFloat() / segments.toFloat())
            val nx = cx + cos(a) * rx
            val ny = cy + sin(a) * ry
            emitAaSegment(pose, px, py, nx, ny, halfWidth, argb)
            px = nx
            py = ny
        }
    }

    private fun VertexConsumer.emitFilledDisk(
        pose: Matrix3x2fc,
        cx: Float,
        cy: Float,
        r: Float,
        argb: Int,
        segments: Int = 14,
    ) {
        val fringe = argb and 0x00FFFFFF
        val rCore = max(0.1f, r - 0.55f)
        val rOut = r + 0.65f
        for (i in 0 until segments) {
            val a0 = (i.toFloat() / segments) * (2f * PI.toFloat())
            val a1 = ((i + 1).toFloat() / segments) * (2f * PI.toFloat())
            val c0 = cos(a0)
            val s0 = sin(a0)
            val c1 = cos(a1)
            val s1 = sin(a1)

            addVertexWith2DPose(pose, cx, cy).setColor(argb)
            addVertexWith2DPose(pose, cx + c0 * rCore, cy + s0 * rCore).setColor(argb)
            addVertexWith2DPose(pose, cx + c1 * rCore, cy + s1 * rCore).setColor(argb)

            addVertexWith2DPose(pose, cx + c0 * rCore, cy + s0 * rCore).setColor(argb)
            addVertexWith2DPose(pose, cx + c0 * rOut, cy + s0 * rOut).setColor(fringe)
            addVertexWith2DPose(pose, cx + c1 * rOut, cy + s1 * rOut).setColor(fringe)

            addVertexWith2DPose(pose, cx + c0 * rCore, cy + s0 * rCore).setColor(argb)
            addVertexWith2DPose(pose, cx + c1 * rOut, cy + s1 * rOut).setColor(fringe)
            addVertexWith2DPose(pose, cx + c1 * rCore, cy + s1 * rCore).setColor(argb)
        }
    }

    /**
     * Draws one of the 7 Crescent Moon Dock Icons (`0..6`) centered at `(cx, cy)` with radius `size`.
     * 0: 🔍 Search, 1: ⊞ All, 2: 📈 Stats, 3: 🖼️ Scene, 4: 🌊 Motion, 5: 🎵 Audio, 6: 🎨 Palette.
     */
    fun drawDockIcon(
        ctx: GuiGraphicsExtractor,
        slot: Int,
        cx: Float,
        cy: Float,
        size: Float,
        argb: Int,
    ) {
        if ((argb ushr 24) == 0 || size <= 1f) return
        val bounds = ctx.getBounds(cx - size * 1.4f, cy - size * 1.4f, cx + size * 1.4f, cy + size * 1.4f)
        if (bounds.width <= 0 || bounds.height <= 0) return
        val sw = max(0.55f, size * 0.085f)

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = bounds,
        ) { pose ->
            when (slot) {
                0 -> { // 🔍 Magnifying glass
                    val r = size * 0.48f
                    emitAaArc(pose, cx - size * 0.12f, cy - size * 0.12f, r, r, 0f, 2f * PI.toFloat(), 18, sw, argb)
                    emitAaSegment(
                        pose,
                        cx + size * 0.22f, cy + size * 0.22f,
                        cx + size * 0.68f, cy + size * 0.68f,
                        sw * 1.15f, argb,
                    )
                }
                1 -> { // ⊞ 2x2 Gallery Squares
                    val g = size * 0.14f
                    val b = size * 0.58f
                    fun box(x0: Float, y0: Float, x1: Float, y1: Float) {
                        emitAaSegment(pose, x0, y0, x1, y0, sw, argb)
                        emitAaSegment(pose, x1, y0, x1, y1, sw, argb)
                        emitAaSegment(pose, x1, y1, x0, y1, sw, argb)
                        emitAaSegment(pose, x0, y1, x0, y0, sw, argb)
                    }
                    box(cx - b, cy - b, cx - g, cy - g)
                    box(cx + g, cy - b, cx + b, cy - g)
                    box(cx - b, cy + g, cx - g, cy + b)
                    box(cx + g, cy + g, cx + b, cy + b)
                }
                2 -> { // 📈 Rising Trend Polyline
                    val x0 = cx - size * 0.66f
                    val y0 = cy + size * 0.42f
                    val x1 = cx - size * 0.18f
                    val y1 = cy - size * 0.08f
                    val x2 = cx + size * 0.14f
                    val y2 = cy + size * 0.18f
                    val x3 = cx + size * 0.66f
                    val y3 = cy - size * 0.42f
                    emitAaSegment(pose, x0, y0, x1, y1, sw, argb)
                    emitAaSegment(pose, x1, y1, x2, y2, sw, argb)
                    emitAaSegment(pose, x2, y2, x3, y3, sw, argb)
                    emitAaSegment(pose, x3 - size * 0.30f, y3, x3, y3, sw, argb)
                    emitAaSegment(pose, x3, y3, x3, y3 + size * 0.30f, sw, argb)
                }
                3 -> { // 🖼️ Framed Starry Mountain Landscape
                    val w = size * 0.66f
                    val h = size * 0.52f
                    emitAaSegment(pose, cx - w, cy - h, cx + w, cy - h, sw, argb)
                    emitAaSegment(pose, cx + w, cy - h, cx + w, cy + h, sw, argb)
                    emitAaSegment(pose, cx + w, cy + h, cx - w, cy + h, sw, argb)
                    emitAaSegment(pose, cx - w, cy + h, cx - w, cy - h, sw, argb)
                    emitFilledDisk(pose, cx - w * 0.42f, cy - h * 0.36f, size * 0.13f, argb, 10)
                    emitAaSegment(pose, cx - w * 0.78f, cy + h * 0.78f, cx - w * 0.10f, cy + h * 0.04f, sw * 0.9f, argb)
                    emitAaSegment(pose, cx - w * 0.10f, cy + h * 0.04f, cx + w * 0.28f, cy + h * 0.48f, sw * 0.9f, argb)
                    emitAaSegment(pose, cx + w * 0.12f, cy + h * 0.32f, cx + w * 0.46f, cy - h * 0.12f, sw * 0.9f, argb)
                    emitAaSegment(pose, cx + w * 0.46f, cy - h * 0.12f, cx + w * 0.84f, cy + h * 0.78f, sw * 0.9f, argb)
                }
                4 -> { // 🌊 Double Flowing Impasto Waves
                    for (row in -1..1 step 2) {
                        val yBase = cy + row * size * 0.26f
                        var px = cx - size * 0.68f
                        var py = yBase
                        val steps = 14
                        for (i in 1..steps) {
                            val t = i.toFloat() / steps
                            val nx = cx - size * 0.68f + t * size * 1.36f
                            val ny = yBase + sin(t * 2f * PI.toFloat() - 0.5f) * size * 0.18f
                            emitAaSegment(pose, px, py, nx, ny, sw, argb)
                            px = nx
                            py = ny
                        }
                    }
                }
                5 -> { // 🎵 Beamed Eighth Notes
                    val lx = cx - size * 0.32f
                    val rx = cx + size * 0.34f
                    val topL = cy - size * 0.42f
                    val topR = cy - size * 0.56f
                    val botL = cy + size * 0.40f
                    val botR = cy + size * 0.28f
                    emitAaSegment(pose, lx + size * 0.12f, botL, lx + size * 0.12f, topL, sw, argb)
                    emitAaSegment(pose, rx + size * 0.12f, botR, rx + size * 0.12f, topR, sw, argb)
                    emitAaSegment(pose, lx + size * 0.12f, topL, rx + size * 0.12f, topR, sw * 1.3f, argb)
                    emitAaSegment(pose, lx + size * 0.12f, topL + size * 0.18f, rx + size * 0.12f, topR + size * 0.18f, sw * 0.9f, argb)
                    emitFilledDisk(pose, lx - size * 0.02f, botL + size * 0.04f, size * 0.18f, argb, 12)
                    emitFilledDisk(pose, rx - size * 0.02f, botR + size * 0.04f, size * 0.18f, argb, 12)
                }
                else -> { // 🎨 Artist Oil Palette
                    emitAaArc(pose, cx, cy, size * 0.66f, size * 0.56f, 0.35f, 2f * PI.toFloat() - 0.22f, 20, sw, argb)
                    emitAaArc(pose, cx + size * 0.34f, cy + size * 0.10f, size * 0.24f, size * 0.18f, -1.2f, 1.5f, 8, sw, argb)
                    emitFilledDisk(pose, cx - size * 0.26f, cy - size * 0.18f, size * 0.10f, argb, 8)
                    emitFilledDisk(pose, cx + size * 0.02f, cy - size * 0.28f, size * 0.10f, argb, 8)
                    emitFilledDisk(pose, cx - size * 0.30f, cy + size * 0.16f, size * 0.10f, argb, 8)
                }
            }
        }
    }

    /**
     * Draws one of the 4 Top-Right Utility Icons (`0..3`):
     * 0: 👁 Lashed Eye (Zen), 1: ⤡ 4-Corner Collapse/Expand, 2: ↺ Vortex Unfurl, 3: — Minimize.
     */
    fun drawUtilityIcon(
        ctx: GuiGraphicsExtractor,
        kind: Int,
        cx: Float,
        cy: Float,
        size: Float,
        argb: Int,
        toggled: Boolean = false,
    ) {
        if ((argb ushr 24) == 0 || size <= 1f) return
        val bounds = ctx.getBounds(cx - size * 1.4f, cy - size * 1.4f, cx + size * 1.4f, cy + size * 1.4f)
        if (bounds.width <= 0 || bounds.height <= 0) return
        val sw = max(0.55f, size * 0.088f)

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = bounds,
        ) { pose ->
            when (kind) {
                0 -> { // 👁 Lashed Almond Eye
                    emitAaArc(pose, cx, cy + size * 0.30f, size * 0.78f, size * 0.62f, -2.38f, -0.76f, 12, sw, argb)
                    emitAaArc(pose, cx, cy - size * 0.30f, size * 0.78f, size * 0.62f, 0.76f, 2.38f, 12, sw, argb)
                    emitFilledDisk(pose, cx, cy, size * 0.20f, argb, 12)
                    // Delicate top eyelashes matching detail_sheet.jpg!
                    emitAaSegment(pose, cx, cy - size * 0.36f, cx, cy - size * 0.60f, sw * 0.85f, argb)
                    emitAaSegment(pose, cx - size * 0.34f, cy - size * 0.27f, cx - size * 0.48f, cy - size * 0.48f, sw * 0.85f, argb)
                    emitAaSegment(pose, cx + size * 0.34f, cy - size * 0.27f, cx + size * 0.48f, cy - size * 0.48f, sw * 0.85f, argb)
                }
                1 -> { // ⤡ Four-corner Inward / Outward Arrows
                    for (sx in intArrayOf(-1, 1)) {
                        for (sy in intArrayOf(-1, 1)) {
                            val ox = cx + sx * size * 0.64f
                            val oy = cy + sy * size * 0.64f
                            val ix = cx + sx * size * 0.20f
                            val iy = cy + sy * size * 0.20f
                            emitAaSegment(pose, ox, oy, ix, iy, sw, argb)
                            if (!toggled) {
                                // Inward arrowheads
                                emitAaSegment(pose, ix, iy, ix + sx * size * 0.24f, iy, sw * 0.9f, argb)
                                emitAaSegment(pose, ix, iy, ix, iy + sy * size * 0.24f, sw * 0.9f, argb)
                            } else {
                                // Outward arrowheads
                                emitAaSegment(pose, ox, oy, ox - sx * size * 0.24f, oy, sw * 0.9f, argb)
                                emitAaSegment(pose, ox, oy, ox, oy - sy * size * 0.24f, sw * 0.9f, argb)
                            }
                        }
                    }
                }
                2 -> { // ↺ Counter-clockwise Arrow with Center Star Seed Dot
                    val r = size * 0.58f
                    emitAaArc(pose, cx, cy, r, r, -2.35f, 2.75f, 20, sw, argb)
                    val ax = cx + cos(-2.35f) * r
                    val ay = cy + sin(-2.35f) * r
                    emitAaSegment(pose, ax, ay, ax + size * 0.30f, ay - size * 0.04f, sw, argb)
                    emitAaSegment(pose, ax, ay, ax + size * 0.04f, ay + size * 0.30f, sw, argb)
                    emitFilledDisk(pose, cx, cy, size * 0.14f, argb, 8)
                }
                else -> { // — Clean Tapered Minimize Dash
                    emitAaSegment(pose, cx - size * 0.60f, cy, cx + size * 0.60f, cy, sw * 1.15f, argb)
                }
            }
        }
    }

    /**
     * Draws a filled (`★`) or outline (`☆`) 5-point star centered at `(cx, cy)`.
     */
    fun drawStar5(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        radius: Float,
        filled: Boolean,
        argb: Int,
    ) {
        if ((argb ushr 24) == 0 || radius <= 1f) return
        val bounds = ctx.getBounds(cx - radius * 1.35f, cy - radius * 1.35f, cx + radius * 1.35f, cy + radius * 1.35f)
        if (bounds.width <= 0 || bounds.height <= 0) return

        val innerR = radius * 0.42f
        val xs = FloatArray(10)
        val ys = FloatArray(10)
        for (i in 0 until 10) {
            val a = -PI.toFloat() * 0.5f + i * (PI.toFloat() / 5f)
            val r = if (i % 2 == 0) radius else innerR
            xs[i] = cx + cos(a) * r
            ys[i] = cy + sin(a) * r
        }

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = bounds,
        ) { pose ->
            if (filled) {
                for (i in 0 until 10) {
                    val ni = (i + 1) % 10
                    addVertexWith2DPose(pose, cx, cy).setColor(argb)
                    addVertexWith2DPose(pose, xs[i], ys[i]).setColor(argb)
                    addVertexWith2DPose(pose, xs[ni], ys[ni]).setColor(argb)
                }
            }
            val sw = if (filled) max(0.45f, radius * 0.08f) else max(0.52f, radius * 0.11f)
            for (i in 0 until 10) {
                val ni = (i + 1) % 10
                emitAaSegment(pose, xs[i], ys[i], xs[ni], ys[ni], sw, argb)
            }
        }
    }

    /**
     * Draws a 4-point diamond star sparkle (`✦`) used on the active page indicator & empty-search emblem.
     */
    fun drawSparkle4(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        radius: Float,
        argb: Int,
    ) {
        if ((argb ushr 24) == 0 || radius <= 0.6f) return
        val bounds = ctx.getBounds(cx - radius * 1.4f, cy - radius * 1.4f, cx + radius * 1.4f, cy + radius * 1.4f)
        if (bounds.width <= 0 || bounds.height <= 0) return
        val waist = radius * 0.24f

        val ptsX = floatArrayOf(cx, cx + waist, cx + radius, cx + waist, cx, cx - waist, cx - radius, cx - waist)
        val ptsY = floatArrayOf(cy - radius, cy - waist, cy, cy + waist, cy + radius, cy + waist, cy, cy - waist)

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = bounds,
        ) { pose ->
            for (i in 0 until 8) {
                val ni = (i + 1) % 8
                addVertexWith2DPose(pose, cx, cy).setColor(argb)
                addVertexWith2DPose(pose, ptsX[i], ptsY[i]).setColor(argb)
                addVertexWith2DPose(pose, ptsX[ni], ptsY[ni]).setColor(argb)
                emitAaSegment(pose, ptsX[i], ptsY[i], ptsX[ni], ptsY[ni], max(0.35f, radius * 0.08f), argb)
            }
        }
    }

    /**
     * Draws the bottom-left `⏻` Nocturne power icon, `🔊` Volume speaker icon, `×` clear button, or `^`/`v` chevron.
     */
    fun drawSmallChromeGlyph(
        ctx: GuiGraphicsExtractor,
        glyph: Char,
        cx: Float,
        cy: Float,
        size: Float,
        argb: Int,
    ) {
        if ((argb ushr 24) == 0 || size <= 0.8f) return
        val bounds = ctx.getBounds(cx - size * 1.5f, cy - size * 1.5f, cx + size * 1.5f, cy + size * 1.5f)
        if (bounds.width <= 0 || bounds.height <= 0) return
        val sw = max(0.52f, size * 0.105f)

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = bounds,
        ) { pose ->
            when (glyph) {
                'P' -> { // ⏻ Power icon
                    emitAaArc(pose, cx, cy + size * 0.08f, size * 0.62f, size * 0.62f, -0.92f, 4.06f, 18, sw, argb)
                    emitAaSegment(pose, cx, cy - size * 0.68f, cx, cy + size * 0.06f, sw * 1.05f, argb)
                }
                'S' -> { // 🔊 Speaker icon
                    emitAaSegment(pose, cx - size * 0.62f, cy - size * 0.22f, cx - size * 0.32f, cy - size * 0.22f, sw, argb)
                    emitAaSegment(pose, cx - size * 0.62f, cy - size * 0.22f, cx - size * 0.62f, cy + size * 0.22f, sw, argb)
                    emitAaSegment(pose, cx - size * 0.62f, cy + size * 0.22f, cx - size * 0.32f, cy + size * 0.22f, sw, argb)
                    emitAaSegment(pose, cx - size * 0.32f, cy - size * 0.22f, cx + size * 0.04f, cy - size * 0.54f, sw, argb)
                    emitAaSegment(pose, cx - size * 0.32f, cy + size * 0.22f, cx + size * 0.04f, cy + size * 0.54f, sw, argb)
                    emitAaSegment(pose, cx + size * 0.04f, cy - size * 0.54f, cx + size * 0.04f, cy + size * 0.54f, sw, argb)
                    emitAaArc(pose, cx + size * 0.10f, cy, size * 0.32f, size * 0.38f, -0.85f, 0.85f, 8, sw * 0.9f, argb)
                    emitAaArc(pose, cx + size * 0.14f, cy, size * 0.54f, size * 0.62f, -0.95f, 0.95f, 10, sw * 0.9f, argb)
                }
                'X' -> { // × Clear icon
                    val r = size * 0.48f
                    emitAaSegment(pose, cx - r, cy - r, cx + r, cy + r, sw, argb)
                    emitAaSegment(pose, cx + r, cy - r, cx - r, cy + r, sw, argb)
                }
                '^' -> {
                    emitAaSegment(pose, cx - size * 0.52f, cy + size * 0.24f, cx, cy - size * 0.28f, sw, argb)
                    emitAaSegment(pose, cx, cy - size * 0.28f, cx + size * 0.52f, cy + size * 0.24f, sw, argb)
                }
                'v' -> {
                    emitAaSegment(pose, cx - size * 0.52f, cy - size * 0.24f, cx, cy + size * 0.28f, sw, argb)
                    emitAaSegment(pose, cx, cy + size * 0.28f, cx + size * 0.52f, cy - size * 0.24f, sw, argb)
                }
                '.' -> {
                    emitFilledDisk(pose, cx, cy, size * 0.28f, argb, 10)
                }
            }
        }
    }

    /**
     * Draws the golden brushstroke Volume / Value Slider matching `🔊 Volume  ━━━━━●────  46%` in `detail_sheet.jpg`.
     */
    fun drawGoldenStarlightSlider(
        ctx: GuiGraphicsExtractor,
        x: Float,
        cy: Float,
        w: Float,
        ratio: Float,
        hover: Float,
        alpha: Float,
    ) {
        if (w <= 4f || alpha <= 0.01f) return
        val r = ratio.coerceIn(0f, 1f)
        val knobX = x + w * r
        val bounds = ctx.getBounds(x - 14f, cy - 14f, x + w + 14f, cy + 14f)
        if (bounds.width <= 0 || bounds.height <= 0) return

        val bgTrack = withAlpha(0x36548A, 0.42f * alpha)
        val goldMid = withAlpha(0xE9BE52, 0.88f * alpha)
        val goldBright = withAlpha(0xFFF3B8, 0.96f * alpha)
        val haloCol = withAlpha(0xFFD968, (0.28f + 0.20f * hover) * alpha)

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = bounds,
        ) { pose ->
            // Inactive right track
            emitAaSegment(pose, knobX, cy, x + w, cy, 1.05f, bgTrack)
            // Active golden tapered brushstroke left track
            if (knobX > x + 0.5f) {
                emitAaSegment(pose, x, cy, knobX, cy, 2.2f, withAlpha(0xD99B26, 0.34f * alpha))
                emitAaSegment(pose, x, cy, knobX, cy, 1.25f, goldMid)
            }
            // Radiant golden starlight knob + soft outer aura
            emitFilledDisk(pose, knobX, cy, 6.2f + hover * 1.4f, haloCol, 14)
            emitFilledDisk(pose, knobX, cy, 3.6f + hover * 0.5f, goldMid, 12)
            emitFilledDisk(pose, knobX, cy, 2.0f, goldBright, 10)
        }
    }

    /**
     * Draws the vertical tapered golden brushstroke scrollbar on the right of the grid (`detail_sheet.jpg`).
     */
    fun drawTaperedGoldenScrollbar(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        yTop: Float,
        trackH: Float,
        thumbRatio: Float,
        scrollProgress: Float,
        alpha: Float,
    ) {
        if (trackH <= 10f || alpha <= 0.01f) return
        val bounds = ctx.getBounds(cx - 8f, yTop - 6f, cx + 8f, yTop + trackH + 6f)
        if (bounds.width <= 0 || bounds.height <= 0) return

        val thumbH = max(24f, trackH * thumbRatio.coerceIn(0.18f, 1f))
        val thumbY = yTop + (trackH - thumbH) * scrollProgress.coerceIn(0f, 1f)

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = bounds,
        ) { pose ->
            // Subtle cobalt-silver guide spine
            emitAaSegment(pose, cx, yTop, cx, yTop + trackH, 0.7f, withAlpha(0x6D86B8, 0.26f * alpha))
            // Tapered golden impasto thumb (pointed ends, thicker middle)
            val midY = thumbY + thumbH * 0.5f
            emitAaSegment(pose, cx, thumbY, cx, midY, 1.35f, withAlpha(0xF6D374, 0.85f * alpha))
            emitAaSegment(pose, cx, midY, cx, thumbY + thumbH, 1.35f, withAlpha(0xF6D374, 0.85f * alpha))
            emitAaSegment(pose, cx, midY - thumbH * 0.24f, cx, midY + thumbH * 0.24f, 2.0f, withAlpha(0xFFF2BA, 0.65f * alpha))
        }
    }

    /**
     * Draws 3D-projected golden astronomical constellations across the upper-right deep sky when `Constellations` is ON.
     */
    fun drawConstellationsOnSurface(
        ctx: GuiGraphicsExtractor,
        surface: Surface3D,
        timeSec: Float,
        alpha: Float,
    ) {
        if (alpha <= 0.01f) return
        val bounds = surface.screenBounds(8f)
        val clipped = ctx.scissorStack.peek()?.intersection(bounds) ?: bounds
        if (clipped.width <= 0 || clipped.height <= 0) return

        // Normalized constellation star coordinates in the upper/mid-right night sky
        val stars = arrayOf(
            // Cassiopeia W-arc
            floatArrayOf(0.54f, 0.19f),
            floatArrayOf(0.585f, 0.235f),
            floatArrayOf(0.63f, 0.205f),
            floatArrayOf(0.675f, 0.255f),
            floatArrayOf(0.725f, 0.210f),
            // Northern Cross / Cygnus
            floatArrayOf(0.77f, 0.31f),
            floatArrayOf(0.82f, 0.26f),
            floatArrayOf(0.87f, 0.215f),
            floatArrayOf(0.79f, 0.22f),
            floatArrayOf(0.85f, 0.305f),
        )
        val links = arrayOf(
            intArrayOf(0, 1), intArrayOf(1, 2), intArrayOf(2, 3), intArrayOf(3, 4),
            intArrayOf(5, 6), intArrayOf(6, 7), intArrayOf(8, 6), intArrayOf(6, 9),
        )

        val proj = Array(stars.size) { i ->
            surface.project(stars[i][0] * surface.width, stars[i][1] * surface.height)
        }

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = clipped,
        ) { pose ->
            val lineCol = withAlpha(0xEAD28A, 0.32f * alpha)
            for (l in links) {
                val a = proj[l[0]]
                val b = proj[l[1]]
                emitAaSegment(pose, a.sx, a.sy, b.sx, b.sy, 0.65f, lineCol)
            }
            for (i in proj.indices) {
                val tw = 0.72f + 0.28f * sin(timeSec * 2.3f + i * 1.7f)
                emitFilledDisk(pose, proj[i].sx, proj[i].sy, 2.2f * tw, withAlpha(0xFFF3BA, 0.78f * alpha * tw), 8)
            }
        }
    }

    /**
     * Draws a Tapered Golden-Cobalt Brushstroke Comet Ribbon curving from `(fromX, fromY)` into `(toX, toY)`
     * during the `—` Minimize-to-Orb animation (`strip_portal.jpg` `47.3s–47.7s`!).
     */
    fun drawCometRibbon(
        ctx: GuiGraphicsExtractor,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        progress: Float, // 0 -> 1
        screenW: Int,
        screenH: Int,
    ) {
        if (progress <= 0.01f || progress >= 0.99f) return
        val bounds = ScreenRectangle(0, 0, max(1, screenW), max(1, screenH))
        val p = progress.coerceIn(0f, 1f)

        // Quadratic Bezier curve arching gracefully upward toward the Golden Star Orb!
        val ctrlX = (fromX + toX) * 0.5f - (toY - fromY) * 0.28f
        val ctrlY = min(fromY, toY) - 65f

        val tailStart = (p - 0.52f).coerceIn(0f, 1f)
        val headEnd = (p * 1.18f).coerceIn(0.05f, 1f)
        if (headEnd <= tailStart + 0.01f) return

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = bounds,
        ) { pose ->
            val steps = 24
            var prevX = 0f
            var prevY = 0f
            for (i in 0..steps) {
                val u = tailStart + (headEnd - tailStart) * (i.toFloat() / steps)
                val mu = 1f - u
                val bx = mu * mu * fromX + 2f * mu * u * ctrlX + u * u * toX
                val by = mu * mu * fromY + 2f * mu * u * ctrlY + u * u * toY
                if (i > 0) {
                    val along = i.toFloat() / steps
                    val widthProfile = sin(along * PI.toFloat()) * (1f - p * 0.45f)
                    val fade = (1f - abs(p - 0.5f) * 1.4f).coerceIn(0.2f, 1f)
                    emitAaSegment(pose, prevX, prevY, bx, by, max(1.2f, 16f * widthProfile), withAlpha(0x2352A8, 0.52f * fade))
                    emitAaSegment(pose, prevX, prevY, bx, by, max(0.8f, 7.5f * widthProfile), withAlpha(0xFFD96B, 0.85f * fade))
                    if (along > 0.65f) {
                        emitAaSegment(pose, prevX, prevY, bx, by, max(0.6f, 3.2f * widthProfile), withAlpha(0xFFFBE0, 0.92f * fade))
                    }
                }
                prevX = bx
                prevY = by
            }
        }
    }

    /**
     * Renders shooting stars, drifting stardust motes, and concentric oil-paint click ripples.
     */
    class SkyParticleSystem {
        private class Meteor(
            var u0: Float,
            var v0: Float,
            var vx: Float,
            var vy: Float,
            var age: Float,
            var life: Float,
        )

        private class Mote(
            var x: Float,
            var y: Float,
            var vx: Float,
            var vy: Float,
            var size: Float,
            var age: Float,
            var life: Float,
            var golden: Boolean,
        )

        private class Ripple(
            var x: Float,
            var y: Float,
            var age: Float,
            var life: Float,
        )

        private val meteors = ArrayList<Meteor>(8)
        private val motes = ArrayList<Mote>(96)
        private val ripples = ArrayList<Ripple>(12)
        private var meteorCooldown: Float = 0.6f
        private var rngSeed: Int = 0x5A17_9E3B

        private fun nextFloat(): Float {
            var x = rngSeed
            x = x xor (x shl 13)
            x = x xor (x ushr 17)
            x = x xor (x shl 5)
            rngSeed = x
            return ((x ushr 8) and 0xFFFFFF).toFloat() / 16777216f
        }

        fun spawnClickRipple(sx: Float, sy: Float) {
            if (!VanGoghState.toolRipples.enabled) return
            if (ripples.size >= 10) ripples.removeAt(0)
            ripples.add(Ripple(sx, sy, 0f, 0.72f))
            // Also burst 6 tiny golden stardust sparks
            for (i in 0 until 6) {
                val ang = (i.toFloat() / 6f) * 2f * PI.toFloat() + nextFloat() * 0.5f
                val spd = 18f + nextFloat() * 26f
                spawnMote(sx, sy, cos(ang) * spd, sin(ang) * spd, 2.2f, 0.55f, golden = true)
            }
        }

        fun spawnCursorStardust(sx: Float, sy: Float, dx: Float, dy: Float, force: Boolean = false) {
            if (!force && !VanGoghState.toolStardust.enabled) return
            val move = hypot(dx, dy)
            if (!force && move < 1.8f) return
            val count = if (force) 2 else 1
            for (i in 0 until count) {
                val jx = (nextFloat() - 0.5f) * 22f - dx * 0.25f
                val jy = (nextFloat() - 0.5f) * 22f - dy * 0.25f - 8f
                val life = if (VanGoghState.toolLongTails.enabled) 0.85f else 0.48f
                spawnMote(
                    sx + (nextFloat() - 0.5f) * 6f,
                    sy + (nextFloat() - 0.5f) * 6f,
                    jx,
                    jy,
                    1.6f + nextFloat() * 1.5f,
                    life,
                    golden = nextFloat() > 0.28f,
                )
            }
        }

        private fun spawnMote(x: Float, y: Float, vx: Float, vy: Float, size: Float, life: Float, golden: Boolean) {
            if (motes.size >= 96) motes.removeAt(0)
            motes.add(Mote(x, y, vx, vy, size, 0f, life, golden))
        }

        fun tickAndRender(
            ctx: GuiGraphicsExtractor,
            canvasSurface: Surface3D?,
            dt: Float,
            canvasAlpha: Float,
            screenW: Int,
            screenH: Int,
        ) {
            // 1. Spawn & advance shooting stars on the 3D canvas sky
            if (VanGoghState.toolShootingStars.enabled && canvasSurface != null && canvasAlpha > 0.15f) {
                meteorCooldown -= dt
                if (meteorCooldown <= 0f) {
                    meteorCooldown = 1.25f + nextFloat() * 2.1f
                    meteors.add(
                        Meteor(
                            u0 = 0.22f + nextFloat() * 0.58f,
                            v0 = 0.10f + nextFloat() * 0.26f,
                            vx = 0.26f + nextFloat() * 0.18f,
                            vy = 0.10f + nextFloat() * 0.11f,
                            age = 0f,
                            life = 0.78f + nextFloat() * 0.35f,
                        )
                    )
                }
            }

            val mit = meteors.iterator()
            while (mit.hasNext()) {
                val m = mit.next()
                m.age += dt
                if (m.age >= m.life) mit.remove()
            }

            val moIt = motes.iterator()
            while (moIt.hasNext()) {
                val p = moIt.next()
                p.age += dt
                p.x += p.vx * dt
                p.y += p.vy * dt
                p.vx *= (1f - dt * 2.4f).coerceAtLeast(0f)
                p.vy *= (1f - dt * 2.4f).coerceAtLeast(0f)
                if (p.age >= p.life) moIt.remove()
            }

            val rIt = ripples.iterator()
            while (rIt.hasNext()) {
                val r = rIt.next()
                r.age += dt
                if (r.age >= r.life) rIt.remove()
            }

            if (meteors.isEmpty() && motes.isEmpty() && ripples.isEmpty()) return
            val fullBounds = ScreenRectangle(0, 0, max(1, screenW), max(1, screenH))

            ctx.drawCustomElement(
                pipeline = ClientRenderPipelines.GUI.triangles(false),
                bounds = fullBounds,
            ) { pose ->
                // Shooting stars projected in true 3D onto the Starry Night sky!
                if (canvasSurface != null && canvasAlpha > 0.02f) {
                    val tailScale = if (VanGoghState.toolLongTails.enabled) 0.22f else 0.11f
                    for (m in meteors) {
                        val p = (m.age / m.life).coerceIn(0f, 1f)
                        val fade = sin(p * PI.toFloat()) * canvasAlpha
                        val hu = m.u0 + m.vx * m.age
                        val hv = m.v0 + m.vy * m.age
                        val tu = hu - m.vx * tailScale
                        val tv = hv - m.vy * tailScale
                        val head = canvasSurface.project(hu * canvasSurface.width, hv * canvasSurface.height)
                        val mid = canvasSurface.project(
                            (hu * 0.6f + tu * 0.4f) * canvasSurface.width,
                            (hv * 0.6f + tv * 0.4f) * canvasSurface.height,
                        )
                        val tail = canvasSurface.project(tu * canvasSurface.width, tv * canvasSurface.height)

                        emitAaSegment(pose, tail.sx, tail.sy, mid.sx, mid.sy, 0.85f, withAlpha(0x7DA8F8, 0.36f * fade))
                        emitAaSegment(pose, mid.sx, mid.sy, head.sx, head.sy, 1.55f, withAlpha(0xFFE690, 0.85f * fade))
                        emitFilledDisk(pose, head.sx, head.sy, 2.5f, withAlpha(0xFFFDF0, 0.95f * fade), 8)
                    }
                }

                // Stardust motes & Orb comet sparks
                for (m in motes) {
                    val p = (m.age / m.life).coerceIn(0f, 1f)
                    val a = (1f - p) * (1f - p)
                    val col = if (m.golden) 0xFFE382 else 0x8CB8FF
                    emitFilledDisk(pose, m.x, m.y, m.size * (1f - p * 0.4f), withAlpha(col, 0.82f * a), 8)
                }

                // Concentric impasto oil-paint click ripples
                for (r in ripples) {
                    val p = (r.age / r.life).coerceIn(0f, 1f)
                    val ease = 1f - (1f - p) * (1f - p)
                    val rad = 5f + ease * 26f
                    val a = (1f - p) * 0.68f
                    emitAaArc(pose, r.x, r.y, rad, rad, 0f, 2f * PI.toFloat(), 20, 1.05f * (1f - p * 0.5f), withAlpha(0xF6D36B, a))
                    if (p < 0.65f) {
                        emitAaArc(
                            pose, r.x, r.y, rad * 0.58f, rad * 0.58f, 0f, 2f * PI.toFloat(),
                            16, 0.75f, withAlpha(0x8BB5FF, (0.65f - p) * 0.7f),
                        )
                    }
                }
            }
        }
    }
}
