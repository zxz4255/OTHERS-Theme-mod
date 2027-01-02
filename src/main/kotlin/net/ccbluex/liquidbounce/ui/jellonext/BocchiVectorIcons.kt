@file:Suppress("MagicNumber", "LongParameterList")

package net.ccbluex.liquidbounce.ui.jellonext

import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.minecraft.client.gui.GuiGraphicsExtractor
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 1:1 reproduction of Jello-Next's `BocchiVectorIcons`:
 * animated resolution-independent Kessoku Band character emblems, floating musical dust motes,
 * Les Paul Guitar Pick slider thumbs, and Bocchi twin-cube toggle inlays.
 */
object BocchiVectorIcons {

    private val ORIGIN_NS = System.nanoTime()

    private const val BOCCHI_BLUE = 0x8FAFC4
    private const val BOCCHI_YELLOW = 0xCBB98A
    private const val NIJIKA_GOLD = 0xCEBC8B
    private const val RYO_SLATE = 0x8EA5C7
    private const val KITA_ROSE = 0xC9959D

    private fun elapsedSec(): Float = (System.nanoTime() - ORIGIN_NS) / 1_000_000_000.0f

    fun drawCharacterEmblem(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        size: Float,
        ch: JelloNextAssetManager.Character?,
        alpha: Float,
    ) {
        if (alpha <= 0.01f || size <= 2.0f) return
        val target = ch ?: JelloNextAssetManager.Character.BOCCHI
        val t = elapsedSec()
        when (target) {
            JelloNextAssetManager.Character.BOCCHI -> drawBocchiHairpinEmblem(ctx, cx, cy, size, t, alpha)
            JelloNextAssetManager.Character.NIJIKA -> drawNijikaDoritoEmblem(ctx, cx, cy, size, t, alpha)
            JelloNextAssetManager.Character.RYO -> drawRyoHairpinEmblem(ctx, cx, cy, size, t, alpha)
            JelloNextAssetManager.Character.KITA -> drawKitaStarPickEmblem(ctx, cx, cy, size, t, alpha)
        }
    }

    private fun drawBocchiHairpinEmblem(ctx: GuiGraphicsExtractor, cx: Float, cy: Float, size: Float, t: Float, alpha: Float) {
        val cube = size * 0.42f
        val gap = size * 0.11f
        val r = max(1.5f, cube * 0.28f)
        val bobTop = sin(t * 2.3f) * (size * 0.045f)
        val bobBot = sin(t * 2.3f + 1.15f) * (size * 0.045f)
        val tiltTop = sin(t * 1.65f) * 5.0f
        val tiltBot = sin(t * 1.65f + 1.4f) * -4.5f

        UiDraw.fillBox(
            ctx,
            cx - size * 0.30f,
            cy - 0.75f,
            size * 0.60f,
            1.5f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.24f * alpha),
            radius = 0.75f,
        )

        drawRotatedRoundedCube(ctx, cx - size * 0.04f, cy - (cube * 0.5f + gap * 0.5f) + bobTop, cube, r, tiltTop, BOCCHI_BLUE, alpha)
        drawRotatedRoundedCube(ctx, cx + size * 0.05f, cy + (cube * 0.5f + gap * 0.5f) + bobBot, cube, r, tiltBot, BOCCHI_YELLOW, alpha)
    }

    private fun drawRotatedRoundedCube(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        size: Float,
        radius: Float,
        angleDeg: Float,
        rgb: Int,
        alpha: Float,
    ) {
        ctx.pose().withPush {
            translate(cx, cy)
            rotate(Math.toRadians(angleDeg.toDouble()).toFloat())
            UiDraw.fillBox(ctx, -size * 0.5f, -size * 0.5f + 1.0f, size, size, JelloNextPalette.rgba(0x000000, 0.22f * alpha), radius = radius)
            UiDraw.fillBox(ctx, -size * 0.5f, -size * 0.5f, size, size, JelloNextPalette.rgba(rgb, 0.94f * alpha), radius = radius)
            val sp = max(1.5f, size * 0.22f)
            UiDraw.fillBox(ctx, -size * 0.30f, -size * 0.30f, sp, sp, JelloNextPalette.rgba(0xFFFFFF, 0.42f * alpha), radius = sp * 0.5f)
        }
    }

    private fun drawNijikaDoritoEmblem(ctx: GuiGraphicsExtractor, cx: Float, cy: Float, size: Float, t: Float, alpha: Float) {
        val bob = sin(t * 2.6f) * (size * 0.05f)
        val tilt = sin(t * 1.9f) * 6.5f
        val r = size * 0.38f

        ctx.pose().withPush {
            translate(cx, cy - size * 0.04f + bob)
            rotate(Math.toRadians(tilt.toDouble()).toFloat())
            JelloNextPalette.drawFilledPolygon(
                ctx,
                floatArrayOf(0f, -r * 1.05f, r * 0.92f, r * 0.72f, -r * 0.92f, r * 0.72f),
                JelloNextPalette.rgba(NIJIKA_GOLD, 0.94f * alpha),
            )
            JelloNextPalette.drawFilledPolygon(
                ctx,
                floatArrayOf(0f, -r * 0.55f, r * 0.36f, r * 0.22f, -r * 0.36f, r * 0.22f),
                JelloNextPalette.rgba(0xFFFFFF, 0.28f * alpha),
            )
        }

        val pulse = 0.75f + 0.25f * sin(t * 4.2f)
        val dw = size * 0.32f * pulse
        UiDraw.fillBox(ctx, cx - dw * 0.5f, cy + size * 0.34f, dw, 1.6f, JelloNextPalette.rgba(NIJIKA_GOLD, 0.55f * alpha), radius = 0.8f)
    }

    private fun drawRyoHairpinEmblem(ctx: GuiGraphicsExtractor, cx: Float, cy: Float, size: Float, t: Float, alpha: Float) {
        val sway = sin(t * 1.8f) * 5.0f
        val barW = size * 0.64f
        val barH = max(2.2f, size * 0.16f)
        val gap = size * 0.26f

        ctx.pose().withPush {
            translate(cx, cy)
            rotate(Math.toRadians((-18.0f + sway).toDouble()).toFloat())
            UiDraw.fillBox(ctx, -barW * 0.5f, -gap * 0.5f - barH * 0.5f, barW, barH, JelloNextPalette.rgba(RYO_SLATE, 0.94f * alpha), radius = barH * 0.5f)
            UiDraw.fillBox(ctx, -barW * 0.42f, gap * 0.5f - barH * 0.5f, barW * 0.84f, barH, JelloNextPalette.rgba(RYO_SLATE, 0.72f * alpha), radius = barH * 0.5f)
            val d = max(2.6f, size * 0.16f)
            UiDraw.fillBox(ctx, barW * 0.24f, -d * 0.5f, d, d, JelloNextPalette.rgba(BOCCHI_YELLOW, 0.90f * alpha), radius = d * 0.5f)
        }
    }

    private fun drawKitaStarPickEmblem(ctx: GuiGraphicsExtractor, cx: Float, cy: Float, size: Float, t: Float, alpha: Float) {
        val pulse = 0.90f + 0.10f * sin(t * 2.8f)
        val rot = sin(t * 1.4f) * 10.0f
        val rOuter = size * 0.44f * pulse
        val rInner = rOuter * 0.34f

        ctx.pose().withPush {
            translate(cx, cy)
            rotate(Math.toRadians(rot.toDouble()).toFloat())
            drawFourPointStar(ctx, 0f, 0f, rOuter, rInner, KITA_ROSE, 0.94f * alpha)
            drawFourPointStar(ctx, 0f, 0f, rOuter * 0.48f, rInner * 0.48f, 0xFFFFFF, 0.36f * alpha)
        }
    }

    fun drawFloatingNoteMote(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        scale: Float,
        variant: Int,
        rgb: Int,
        alpha: Float,
    ) {
        if (alpha <= 0.01f) return
        val col = JelloNextPalette.rgba(rgb, alpha)
        when (Math.floorMod(variant, 3)) {
            0 -> {
                val head = 3.6f * scale
                UiDraw.fillBox(ctx, cx - head * 0.5f, cy + 2.0f * scale, head, head * 0.82f, col, radius = head * 0.41f)
                UiDraw.fillBox(ctx, cx + head * 0.22f, cy - 5.2f * scale, 1.15f * scale, 7.6f * scale, col, radius = 0.55f * scale)
                UiDraw.fillBox(ctx, cx + head * 0.22f, cy - 5.2f * scale, 3.6f * scale, 1.35f * scale, col, radius = 0.6f * scale)
            }
            1 -> drawFourPointStar(ctx, cx, cy, 3.8f * scale, 1.25f * scale, rgb, alpha)
            else -> {
                val c = 2.6f * scale
                UiDraw.fillBox(ctx, cx - c * 0.55f, cy - c - 0.5f, c, c, JelloNextPalette.rgba(BOCCHI_BLUE, alpha), radius = 0.7f)
                UiDraw.fillBox(ctx, cx - c * 0.35f, cy + 0.5f, c, c, JelloNextPalette.rgba(BOCCHI_YELLOW, alpha), radius = 0.7f)
            }
        }
    }

    fun drawGuitarPickThumb(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        radius: Float,
        tiltDeg: Float,
        outerRgb: Int,
        innerRgb: Int,
        alpha: Float,
    ) {
        ctx.pose().withPush {
            translate(cx, cy)
            rotate(Math.toRadians(tiltDeg.toDouble()).toFloat())
            UiDraw.fillBox(ctx, -radius, -radius + 1.3f, radius * 2.0f, radius * 2.0f, JelloNextPalette.rgba(0x000000, 0.30f * alpha), radius = radius * 0.78f)
            UiDraw.fillBox(ctx, -radius, -radius, radius * 2.0f, radius * 2.0f, JelloNextPalette.rgba(outerRgb, alpha), radius = radius * 0.64f)
            val sq = max(2.6f, radius * 0.44f)
            UiDraw.fillBox(ctx, -sq - 0.6f, -sq * 0.5f, sq, sq, JelloNextPalette.rgba(BOCCHI_BLUE, 0.92f * alpha), radius = 0.9f)
            UiDraw.fillBox(ctx, 0.6f, -sq * 0.5f, sq, sq, JelloNextPalette.rgba(BOCCHI_YELLOW, 0.92f * alpha), radius = 0.9f)
        }
    }

    fun drawToggleHairpinInlay(ctx: GuiGraphicsExtractor, cx: Float, cy: Float, size: Float, progress: Float, alpha: Float) {
        if (progress <= 0.15f) return
        val a = ((progress - 0.15f) / 0.85f).coerceIn(0f, 1f) * alpha
        val sq = size * 0.25f
        val gap = size * 0.08f
        ctx.pose().withPush {
            translate(cx, cy)
            rotate(Math.toRadians(((1.0f - progress) * -70.0f).toDouble()).toFloat())
            UiDraw.fillBox(ctx, -sq * 0.55f, -sq - gap * 0.5f, sq, sq, JelloNextPalette.rgba(BOCCHI_BLUE, 0.95f * a), radius = 0.9f)
            UiDraw.fillBox(ctx, -sq * 0.45f, gap * 0.5f, sq, sq, JelloNextPalette.rgba(BOCCHI_YELLOW, 0.95f * a), radius = 0.9f)
        }
    }

    private fun drawFourPointStar(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        outerR: Float,
        innerR: Float,
        rgb: Int,
        alpha: Float,
    ) {
        val col = JelloNextPalette.rgba(rgb, alpha)
        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = ctx.getBounds(cx - outerR - 1f, cy - outerR - 1f, cx + outerR + 1f, cy + outerR + 1f),
        ) { pose ->
            for (i in 0 until 8) {
                val a0 = (Math.PI * 0.25) * i - Math.PI * 0.5
                val a1 = (Math.PI * 0.25) * (i + 1) - Math.PI * 0.5
                val r0 = if (i % 2 == 0) outerR else innerR
                val r1 = if ((i + 1) % 2 == 0) outerR else innerR
                addVertexWith2DPose(pose, cx, cy).setColor(col)
                addVertexWith2DPose(pose, cx + cos(a0).toFloat() * r0, cy + sin(a0).toFloat() * r0).setColor(col)
                addVertexWith2DPose(pose, cx + cos(a1).toFloat() * r1, cy + sin(a1).toFloat() * r1).setColor(col)
            }
        }
    }
}
