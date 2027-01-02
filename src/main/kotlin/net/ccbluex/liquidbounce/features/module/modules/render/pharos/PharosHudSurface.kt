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
@file:Suppress("MagicNumber", "LongParameterList", "TooManyFunctions")

package net.ccbluex.liquidbounce.features.module.modules.render.pharos

import com.mojang.blaze3d.vertex.VertexConsumer
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.copyPosePooled
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.gui.element.PharosHudGuiElementRenderState
import net.ccbluex.liquidbounce.ui.clickgui.glass.ClickGuiGlassBackdrop
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.util.ARGB
import org.joml.Matrix3x2f
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Hardware-accelerated GPU surface & animated vector toolkit for the Pharos HUD suite.
 *
 * Uses [ClickGuiGlassBackdrop] to capture and blur the live 3D scene once per frame, then
 * renders all cards, animated liquid-wave fills, glowing circular countdown rings, traveling
 * corner highlight arcs, and sine-wave progress bars in `pharos_hud.fsh`.
 */
object PharosHudSurface {

    private var frameBackdrop: TextureSetup? = null

    fun beginFrame(blurStrength: Float) {
        frameBackdrop = runCatching {
            ClickGuiGlassBackdrop.request(blurStrength.coerceIn(0.35f, 2.8f), vibrance = 1.04f)
        }.getOrNull()
    }

    fun ensureBackdrop(blurStrength: Float = 1.35f): TextureSetup? {
        frameBackdrop?.let { return it }
        return runCatching {
            ClickGuiGlassBackdrop.request(blurStrength.coerceIn(0.35f, 2.8f), vibrance = 1.04f)
        }.getOrNull()
    }

    fun endFrame() {
        frameBackdrop = null
    }

    private fun requireTextureSetup(): TextureSetup = frameBackdrop ?: TextureSetup.noTexture()

    private fun submit(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        pad: Float,
        radius: Float,
        paramA: Float,
        paramB: Float,
        paramC: Float,
        color: Int,
        mode: Int,
        textureSetup: TextureSetup = requireTextureSetup(),
    ) {
        if (w <= 0f || h <= 0f || (color ushr 24) == 0) return
        val p = max(pad, 0f)
        ctx.guiRenderState.addGuiElement(
            PharosHudGuiElementRenderState(
                x, y, x + w, y + h,
                p,
                radius,
                paramA.coerceIn(0f, 1f),
                paramB.coerceIn(0f, 1f),
                paramC.coerceIn(0f, 1f),
                color,
                mode,
                textureSetup,
                ctx.copyPosePooled(),
                ctx.scissorStack.peek(),
                ctx.getBounds(x - p, y - p, x + w + p, y + h + p),
            )
        )
    }

    /**
     * Draws a soft elevation shadow beneath a rounded card.
     */
    fun drawShadow(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        spread: Float = 9f,
        alpha: Float = 0.42f,
    ) {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        if (a <= 1) return
        val clampedSpread = spread.coerceIn(1f, 32f)
        submit(
            ctx = ctx,
            x = x, y = y, w = w, h = h,
            pad = clampedSpread * 1.9f + 2f,
            radius = radius,
            paramA = clampedSpread / 32f,
            paramB = 0f,
            paramC = 0f,
            color = ARGB.color(a, 4, 8, 16),
            mode = PharosHudGuiElementRenderState.MODE_SHADOW,
            textureSetup = TextureSetup.noTexture(),
        )
    }

    /**
     * Draws the signature `video2.mp4` soft luminous cool-pearl outer bloom halo around LiquidGlass cards.
     */
    fun drawLuminousHalo(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        fillRatio: Float = 1.0f,
        spread: Float = 20f,
        alpha: Float = 0.24f,
    ) {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        if (a <= 1) return
        val clampedSpread = spread.coerceIn(4f, 32f)
        submit(
            ctx = ctx,
            x = x, y = y, w = w, h = h,
            pad = clampedSpread * 1.45f + 4f,
            radius = radius,
            paramA = clampedSpread / 32f,
            paramB = 1.0f,
            paramC = fillRatio.coerceIn(0f, 1f),
            color = ARGB.color(a, 174, 194, 224),
            mode = PharosHudGuiElementRenderState.MODE_SHADOW,
            textureSetup = TextureSetup.noTexture(),
        )
    }

    /**
     * Renders the signature `video2.mp4` Liquid-Glass Wave container:
     * - Soft luminous cool-pearl ambient outer bloom halo
     * - Real blurred scene backdrop with curved bezel refraction & analytical fluid-chrome caustics
     * - Razor-sharp incandescent white liquid meniscus wave front at [fillRatio]
     * - Falls back gracefully to sleek frosted glass if the backdrop FBO is unavailable.
     */
    fun drawLiquidGlassWaveCard(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        fillRatio: Float,
        sloshAmp: Float,
        wavePhase01: Float,
        tintRgb: Int = 0x162234,
        opacity: Float = 1.0f,
        shadowSpread: Float = 9f,
    ) {
        val op = opacity.coerceIn(0f, 1f)
        if (op <= 0.01f || w <= 0f || h <= 0f) return

        if (shadowSpread > 0.5f) {
            val haloSpread = (shadowSpread * 2.1f).coerceIn(14f, 26f)
            drawLuminousHalo(ctx, x, y, w, h, radius, fillRatio, spread = haloSpread, alpha = 0.24f * op)
        }

        val setup = ensureBackdrop()
        if (setup == null) {
            val bg = ARGB.color((op * 172f).toInt(), (tintRgb shr 16) and 0xFF, (tintRgb shr 8) and 0xFF, tintRgb and 0xFF)
            val rim = ARGB.color((op * 110f).toInt(), 240, 248, 255)
            UiDraw.fillBox(ctx, x, y, w, h, bg, radius = radius, borderColor = rim, borderWidth = 1.2f)
            if (fillRatio in 0.01f..0.99f) {
                val fx = x + w * fillRatio
                UiDraw.drawLineSegment(ctx, fx, y + 2f, fx, y + h - 2f, 2f, ARGB.color((op * 235f).toInt(), 255, 255, 255))
            }
            return
        }

        val col = ARGB.color(
            (op * 255f).toInt().coerceIn(0, 255),
            (tintRgb shr 16) and 0xFF,
            (tintRgb shr 8) and 0xFF,
            tintRgb and 0xFF,
        )
        submit(
            ctx = ctx,
            x = x, y = y, w = w, h = h,
            pad = 1.5f,
            radius = radius,
            paramA = fillRatio.coerceIn(0f, 1f),
            paramB = sloshAmp.coerceIn(0f, 1f),
            paramC = ((wavePhase01 % 1f) + 1f) % 1f,
            color = col,
            mode = PharosHudGuiElementRenderState.MODE_LIQUID_WAVE,
            textureSetup = setup,
        )
    }

    /**
     * Renders a seamless borderless frosted-glass ArrayList strip (`video2.mp4` LiquidGlass ArrayList).
     * Stacked rows fuse continuously with zero horizontal seams or chunky borders.
     */
    fun drawLiquidArrayRow(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        tintRgb: Int = 0x162234,
        opacity: Float = 0.86f,
        frostTintStrength: Float = 0.85f,
        rightSheenStrength: Float = 0.85f,
        wavePhase01: Float = 0f,
    ) {
        val op = opacity.coerceIn(0f, 1f)
        if (op <= 0.01f || w <= 0f || h <= 0f) return

        val setup = ensureBackdrop()
        if (setup == null) {
            val bg = ARGB.color((op * 112f).toInt(), (tintRgb shr 16) and 0xFF, (tintRgb shr 8) and 0xFF, tintRgb and 0xFF)
            UiDraw.fillBox(ctx, x, y, w, h, bg)
            return
        }

        val col = ARGB.color(
            (op * 255f).toInt().coerceIn(0, 255),
            (tintRgb shr 16) and 0xFF,
            (tintRgb shr 8) and 0xFF,
            tintRgb and 0xFF,
        )
        submit(
            ctx = ctx,
            x = x, y = y, w = w, h = h,
            pad = 0.5f,
            radius = 0f,
            paramA = frostTintStrength.coerceIn(0f, 1f),
            paramB = rightSheenStrength.coerceIn(0f, 1f),
            paramC = ((wavePhase01 % 1f) + 1f) % 1f,
            color = col,
            mode = PharosHudGuiElementRenderState.MODE_LIQUID_ARRAY_ROW,
            textureSetup = setup,
        )
    }

    /**
     * Renders the `video2.mp4` Dark Frosted Glass ("Black" preset) card with optional
     * colored ambient left glow (for Potion Pills / Notifications) and Fresnel rim.
     */
    fun drawDarkFrostedCard(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        opacity: Float = 0.92f,
        frostStrength: Float = 0.72f,
        leftGlowRgb: Int = 0xFFFFFF,
        leftGlowStrength: Float = 0f,
        rimStrength: Float = 0.65f,
        shadowSpread: Float = 10f,
    ) {
        val op = opacity.coerceIn(0f, 1f)
        if (op <= 0.01f || w <= 0f || h <= 0f) return

        if (shadowSpread > 0.5f) {
            drawShadow(ctx, x, y, w, h, radius, shadowSpread, alpha = 0.48f * op)
        }

        val setup = frameBackdrop
        if (setup == null) {
            val bg = ARGB.color((op * 212f).toInt(), 14, 16, 22)
            val rim = ARGB.color((op * 75f).toInt(), 230, 238, 255)
            UiDraw.fillBox(ctx, x, y, w, h, bg, radius = radius, borderColor = rim, borderWidth = 1f)
            return
        }

        val col = ARGB.color(
            (op * 255f).toInt().coerceIn(0, 255),
            (leftGlowRgb shr 16) and 0xFF,
            (leftGlowRgb shr 8) and 0xFF,
            leftGlowRgb and 0xFF,
        )
        submit(
            ctx = ctx,
            x = x, y = y, w = w, h = h,
            pad = 1.5f,
            radius = radius,
            paramA = frostStrength.coerceIn(0f, 1f),
            paramB = leftGlowStrength.coerceIn(0f, 1f),
            paramC = rimStrength.coerceIn(0f, 1f),
            color = col,
            mode = PharosHudGuiElementRenderState.MODE_DARK_GLASS,
            textureSetup = setup,
        )
    }

    /**
     * Renders the signature traveling luminous highlight arc gliding smoothly along a card's
     * rounded corners/perimeter (seen on the DarkGlass Blocks & TargetHUD cards).
     */
    fun drawTravelingCornerArc(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        angle01: Float,
        arcSpan01: Float = 0.24f,
        strokeWidth01: Float = 0.36f,
        argb: Int = 0xF2FFFFFF.toInt(),
    ) {
        if ((argb ushr 24) == 0 || w <= 0f || h <= 0f) return
        submit(
            ctx = ctx,
            x = x, y = y, w = w, h = h,
            pad = 7f,
            radius = radius,
            paramA = ((angle01 % 1f) + 1f) % 1f,
            paramB = arcSpan01.coerceIn(0.05f, 0.95f),
            paramC = strokeWidth01.coerceIn(0.05f, 1f),
            color = argb,
            mode = PharosHudGuiElementRenderState.MODE_CORNER_ARC,
            textureSetup = TextureSetup.noTexture(),
        )
    }

    /**
     * Renders an anti-aliased glowing circular progress ring, rotating spinner arc, or
     * concentric pulsing Enabled indicator (exact match to Potions & Notifications in `video2.mp4`).
     */
    fun drawGlowingRing(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        diameter: Float,
        startAngle01: Float,
        sweep01: Float,
        thickness01: Float = 0.42f,
        argb: Int,
        drawCenterDot: Boolean = false,
    ) {
        if (diameter <= 2f || (argb ushr 24) == 0) return
        val r = diameter * 0.5f
        val thickBits = (thickness01.coerceIn(0f, 1f) * 127f).toInt().coerceIn(0, 127)
        val packedC = (if (drawCenterDot) 128 else 0) or thickBits
        submit(
            ctx = ctx,
            x = cx - r,
            y = cy - r,
            w = diameter,
            h = diameter,
            pad = 4f,
            radius = r,
            paramA = ((startAngle01 % 1f) + 1f) % 1f,
            paramB = sweep01.coerceIn(0f, 1f),
            paramC = packedC / 255f,
            color = argb,
            mode = PharosHudGuiElementRenderState.MODE_GLOWING_RING,
            textureSetup = TextureSetup.noTexture(),
        )
    }

    private fun VertexConsumer.emitSegment(
        pose: Matrix3x2f,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        halfThick: Float,
        argb: Int,
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        val len = hypot(dx, dy)
        if (len < 0.001f) return
        val scale = halfThick / len
        val nx = -dy * scale
        val ny = dx * scale
        emitQuadWithNormal(pose, x0, y0, x1, y1, nx, ny, argb)
    }

    private fun VertexConsumer.emitQuadWithNormal(
        pose: Matrix3x2f,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        nx: Float,
        ny: Float,
        argb: Int,
    ) {
        addVertexWith2DPose(pose, x0 + nx, y0 + ny).setColor(argb)
        addVertexWith2DPose(pose, x0 - nx, y0 - ny).setColor(argb)
        addVertexWith2DPose(pose, x1 - nx, y1 - ny).setColor(argb)

        addVertexWith2DPose(pose, x0 + nx, y0 + ny).setColor(argb)
        addVertexWith2DPose(pose, x1 - nx, y1 - ny).setColor(argb)
        addVertexWith2DPose(pose, x1 + nx, y1 + ny).setColor(argb)
    }

    /**
     * Draws the exact `video2.mp4` DarkGlass Blocks Counter animated flowing sine-wave
     * progress curve (`~~~~`) with glowing white tip dot over a subtle recessed baseline.
     *
     * Batches all glow + core line segments (up to 112) into ONE GUI element with zero array
     * allocations and shared per-segment normal calculation (bit-identical geometry & order).
     */
    fun drawAnimatedSineWaveBar(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        fillRatio: Float,
        timeSec: Float,
        amplitudePx: Float = 2.6f,
        alpha: Float = 1f,
        waveColorRgb: Int = 0xFFFFFF,
    ) {
        if (w <= 4f || alpha <= 0.01f) return
        val ratio = fillRatio.coerceIn(0f, 1f)
        val trackCol = ARGB.color((alpha * 54f).toInt(), 210, 218, 232)
        UiDraw.fillBox(ctx, x, y - 0.85f, w, 1.7f, trackCol, radius = 0.85f)

        val fillW = w * ratio
        val r = (waveColorRgb shr 16) and 0xFF
        val g = (waveColorRgb shr 8) and 0xFF
        val b = waveColorRgb and 0xFF

        if (fillW > 2f) {
            val steps = max(14, (fillW / 4.5f).toInt().coerceAtMost(56))
            val dx = fillW / steps
            val freq = 0.21f
            val speed = timeSec * 5.2f
            val ratioScale = 0.72f + 0.28f * ratio
            val invSteps = 1f / steps

            val glowCol = ARGB.color((alpha * 68f).toInt(), r, g, b)
            val coreCol = ARGB.color((alpha * 238f).toInt(), r, g, b)
            val hasGlow = (glowCol ushr 24) != 0
            val hasCore = (coreCol ushr 24) != 0

            val padY = amplitudePx + 2.5f
            if (hasGlow || hasCore) {
                ctx.drawCustomElement(
                    pipeline = ClientRenderPipelines.GUI.triangles(false),
                    bounds = ctx.getBounds(x - 2.5f, y - padY, x + fillW + 2.5f, y + padY),
                ) { pose ->
                    var prevX = x
                    var prevY = y + sin(x * freq - speed) * amplitudePx * 0.25f
                    for (i in 1..steps) {
                        val t = i * invSteps
                        val offX = i * dx
                        val curX = x + offX
                        val env = min(1f, t * 4.5f) * ratioScale
                        val curY = y + sin(offX * freq - speed) * amplitudePx * env

                        val sdx = curX - prevX
                        val sdy = curY - prevY
                        val len = hypot(sdx, sdy)
                        if (len >= 0.001f) {
                            val invLen = 1f / len
                            val ux = -sdy * invLen
                            val uy = sdx * invLen
                            if (hasGlow) {
                                emitQuadWithNormal(pose, prevX, prevY, curX, curY, ux * 1.8f, uy * 1.8f, glowCol)
                            }
                            if (hasCore) {
                                emitQuadWithNormal(pose, prevX, prevY, curX, curY, ux * 0.825f, uy * 0.825f, coreCol)
                            }
                        }
                        prevX = curX
                        prevY = curY
                    }
                }
            }

            // Luminous tip dot at the leading wave crest (exact last vertex coordinate)
            val tipX = x + steps * dx
            val tipY = y + sin(steps * dx * freq - speed) * amplitudePx * ratioScale
            val tipHalo = ARGB.color((alpha * 105f).toInt(), r, g, b)
            val tipCore = ARGB.color((alpha * 255f).toInt(), 255, 255, 255)
            UiDraw.fillBox(ctx, tipX - 3.6f, tipY - 3.6f, 7.2f, 7.2f, tipHalo, radius = 3.6f)
            UiDraw.fillBox(ctx, tipX - 1.9f, tipY - 1.9f, 3.8f, 3.8f, tipCore, radius = 1.9f)
        } else {
            // Empty state: crisp glowing dot at right end just like p2_target_a ("0 / 0% remaining")
            val dotX = x + w - 2f
            val dotCol = ARGB.color((alpha * 225f).toInt(), 255, 255, 255)
            UiDraw.fillBox(ctx, dotX - 1.8f, y - 1.8f, 3.6f, 3.6f, dotCol, radius = 1.8f)
        }
    }

    /**
     * Draws the animated 3-bar wavy potion icon from `video2.mp4` Preset 1 (`Saturation` pill).
     * Batches all 30 segments into a single GUI element with zero array allocations.
     */
    fun drawWavyThreeBarIcon(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        size: Float,
        timeSec: Float,
        argb: Int,
    ) {
        if ((argb ushr 24) == 0) return
        val halfW = size * 0.44f
        val fullW = halfW * 2f
        val spacing = size * 0.27f
        val segs = 10
        val invSegs = 1f / segs
        val amp = size * 0.09f
        val pad = amp + 1.5f

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = ctx.getBounds(cx - halfW - 1.5f, cy - spacing - pad, cx + halfW + 1.5f, cy + spacing + pad),
        ) { pose ->
            val phaseStep = PI.toFloat() * 1.8f
            for (row in -1..1) {
                val baseY = cy + row * spacing
                val phase = timeSec * 4.2f + row * 0.85f
                var px = cx - halfW
                var py = baseY + sin(phase) * amp
                for (i in 1..segs) {
                    val u = i * invSegs
                    val nx = cx - halfW + u * fullW
                    val ny = baseY + sin(u * phaseStep + phase) * amp
                    emitSegment(pose, px, py, nx, ny, 1.0f, argb)
                    px = nx
                    py = ny
                }
            }
        }
    }

    /**
     * Draws the crisp stylized geometric `P` watermark emblem from `video2.mp4` (`p2_watermark_potion`).
     * Batches all 5 stroke segments into a single GUI element.
     */
    fun drawPharosEmblem(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        size: Float,
        argb: Int,
    ) {
        if ((argb ushr 24) == 0) return
        val s = size
        val halfStroke = max(2.2f, s * 0.16f) * 0.5f
        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = ctx.getBounds(x, y, x + s, y + s),
        ) { pose ->
            emitSegment(pose, x + s * 0.22f, y + s * 0.15f, x + s * 0.22f, y + s * 0.86f, halfStroke, argb)
            emitSegment(pose, x + s * 0.20f, y + s * 0.18f, x + s * 0.72f, y + s * 0.18f, halfStroke, argb)
            emitSegment(pose, x + s * 0.70f, y + s * 0.18f, x + s * 0.84f, y + s * 0.36f, halfStroke, argb)
            emitSegment(pose, x + s * 0.84f, y + s * 0.36f, x + s * 0.70f, y + s * 0.56f, halfStroke, argb)
            emitSegment(pose, x + s * 0.70f, y + s * 0.56f, x + s * 0.22f, y + s * 0.56f, halfStroke, argb)
        }
        // Subtle glowing inner accent dot
        val dot = s * 0.16f
        UiDraw.fillBox(ctx, x + s * 0.44f, y + s * 0.30f, dot, dot, argb, radius = dot * 0.5f)
    }

    /**
     * Renders the `pharos1.mp4` (`VioletPharos`) dark obsidian-violet frosted glass card (`#1A1428`)
     * with subtle lavender-violet perimeter rim & soft ambient shadow.
     */
    fun drawVioletPharosCard(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        opacity: Float = 0.68f,
        violetGlowStrength: Float = 0.24f,
        rimStrength: Float = 0.46f,
        shadowSpread: Float = 8f,
    ) {
        val op = opacity.coerceIn(0f, 1f)
        if (op <= 0.01f || w <= 0f || h <= 0f) return

        if (shadowSpread > 0.5f) {
            drawShadow(ctx, x, y, w, h, radius, shadowSpread, alpha = 0.44f * op)
        }

        val setup = frameBackdrop
        if (setup != null) {
            val col = ARGB.color((op * 255f).toInt().coerceIn(0, 255), 168, 112, 248)
            submit(
                ctx = ctx,
                x = x, y = y, w = w, h = h,
                pad = 1.5f,
                radius = radius,
                paramA = 0.64f,
                paramB = violetGlowStrength.coerceIn(0f, 1f),
                paramC = rimStrength.coerceIn(0f, 1f),
                color = col,
                mode = PharosHudGuiElementRenderState.MODE_DARK_GLASS,
                textureSetup = setup,
            )
            // Subtle dark-violet tint veil matching pharos1.mp4 (#1C152A)
            UiDraw.fillBox(
                ctx, x, y, w, h,
                ARGB.color((op * 96f).toInt(), 28, 20, 44),
                radius = radius,
                borderColor = ARGB.color((op * 78f * rimStrength * 2f).toInt().coerceIn(0, 160), 208, 174, 255),
                borderWidth = 1.0f,
            )
        } else {
            UiDraw.fillBox(
                ctx, x, y, w, h,
                ARGB.color((op * 204f).toInt(), 24, 18, 38),
                radius = radius,
                borderColor = ARGB.color((op * 92f).toInt(), 202, 166, 255),
                borderWidth = 1.0f,
            )
        }
    }

    /**
     * Draws the `pharos1.mp4` (`combat_60s.png`) crimson-red segmented tactical circular radar reticle
     * around peripheral / off-axis enemies.
     */
    fun drawTacticalRadarReticle(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        diameter: Float,
        rotPhase01: Float,
        alpha: Float,
    ) {
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.02f) return
        val crimsonGlow = ARGB.color((a * 110f).toInt(), 255, 42, 68)
        val crimsonCore = ARGB.color((a * 238f).toInt(), 255, 56, 78)

        // Outer 3-arc segmented tactical ring
        for (seg in 0 until 3) {
            val start = (rotPhase01 + seg / 3f) % 1f
            drawGlowingRing(
                ctx, cx, cy, diameter = diameter,
                startAngle01 = start,
                sweep01 = 0.21f,
                thickness01 = 0.28f,
                argb = crimsonCore,
                drawCenterDot = false,
            )
        }
        // Counter-rotating inner bracket arcs + soft center lock dot
        for (seg in 0 until 2) {
            val start = ((1f - rotPhase01 * 1.3f) + seg * 0.5f + 1f) % 1f
            drawGlowingRing(
                ctx, cx, cy, diameter = diameter * 0.58f,
                startAngle01 = start,
                sweep01 = 0.30f,
                thickness01 = 0.32f,
                argb = crimsonGlow,
                drawCenterDot = seg == 0,
            )
        }
    }
}
