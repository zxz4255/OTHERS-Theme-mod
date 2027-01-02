@file:Suppress("TooManyFunctions", "MagicNumber", "LongMethod", "CyclomaticComplexMethod")

package net.ccbluex.liquidbounce.ui.jellonext

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.realmsclient.RealmsMainScreen
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleClickGui
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen
import net.ccbluex.liquidbounce.features.module.modules.render.jellonext.ModuleJelloNextHud
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.titlescreen.LiquidBounceAltManagerScreen
import net.ccbluex.liquidbounce.ui.titlescreen.LiquidBounceMultiplayerScreen
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.options.OptionsScreen
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.Mth
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 reproduction of Jello-Next's `AetherisMainMenuScreen`:
 * - Continuous full-bleed anime wallpaper (`bocchi_pink`, `nijika_vending`, `ryo_balcony`, `kessoku_band` + custom `.png/.jpg/.gif`)
 *   with smooth crossfade, cursor parallax, and unified hover zoom
 * - Diagonal split seam (`seamTopX = 0.542w` -> `seamBotX = 0.458w`) with dynamic Morandi polygon masks,
 *   3-layer glowing angled ribbon divider, and 3-ring center node
 * - `SINGLE PLAYER` (`0.245w`) & `MULTI PLAYER` (`0.755w`) in `Jello Helvetica Light` (`+2.6px` tracking + whisper-soft drop shadow)
 * - Collapsible bottom Figure-2 Dynamic Island dock with perched `band/standby_0.gif` + rising `Background Presets` drawer
 */
object JelloNextMainMenuRenderer {

    private var lastFrameNs = 0L
    private var openProgress = 0.0f
    private var leftHover = 0.0f
    private var rightHover = 0.0f
    private var parallaxX = 0.0f
    private var parallaxY = 0.0f
    private var dockExpand = 1.0f
    private var dockHoverLift = 0.0f
    private var presetsOpen = false
    private var presetsAnim = 0.0f

    private data class DockButton(
        val id: String,
        val label: String,
        var x: Float = 0f,
        var y: Float = 0f,
        var w: Float = 0f,
        var h: Float = 0f,
        var hover: Float = 0f,
    ) {
        fun contains(mx: Float, my: Float): Boolean = mx >= x && mx <= x + w && my >= y && my <= y + h
    }

    private val dockButtons = listOf(
        DockButton("clickgui", "ClickGUI"),
        DockButton("alts", "Alts"),
        DockButton("options", "Options"),
        DockButton("realms", "Realms"),
        DockButton("presets", "Presets"),
        DockButton("import", "+ BG"),
        DockButton("palette", "Palette"),
        DockButton("style", "Layout"),
        DockButton("quit", "Exit"),
    )

    private class PresetCardHit(val index: Int, val x: Float, val y: Float, val w: Float, val h: Float) {
        fun contains(mx: Float, my: Float): Boolean = mx >= x && mx <= x + w && my >= y && my <= y + h
    }
    private val presetHits = ArrayList<PresetCardHit>()
    private var lastDrawerBounds = floatArrayOf(0f, 0f, 0f, 0f)
    private var lastDockBounds = floatArrayOf(0f, 0f, 0f, 0f)

    fun onOpen() {
        openProgress = 0.0f
        dockExpand = 1.0f
        lastFrameNs = System.nanoTime()
        JelloNextAssetManager.ensureAllPresetsLoaded()
        JelloNextAssetManager.ensureStandeesLoaded()
        JelloNextAssetManager.getOrLoadGif("jello/island/band/standby_0.gif")
    }

    fun render(screen: Screen, ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        ModuleJelloNextHud.syncThemeGlobals()
        JelloNextAssetManager.pumpUploads(8)

        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.08f)
        lastFrameNs = now
        openProgress = min(1.0f, openProgress + dt * 2.4f)
        val openEase = JelloNextPalette.fluentEase(openProgress)

        val sw = screen.width.coerceAtLeast(1).toFloat()
        val sh = screen.height.coerceAtLeast(1).toFloat()
        val mx = mouseX.toFloat()
        val my = mouseY.toFloat()

        // Smooth cursor parallax
        val normMx = ((mx / sw) - 0.5f) * 2.0f
        val normMy = ((my / sh) - 0.5f) * 2.0f
        parallaxX = JelloNextPalette.approach(parallaxX, normMx, 5.5f, dt)
        parallaxY = JelloNextPalette.approach(parallaxY, normMy, 5.5f, dt)

        // Diagonal split seam geometry
        val seamTopX = sw * 0.542f + (rightHover - leftHover) * 14.0f
        val seamBotX = sw * 0.458f + (rightHover - leftHover) * 14.0f
        val seamAtMouseY = Mth.lerp((my / sh).coerceIn(0f, 1f), seamTopX, seamBotX)

        // Bottom dock & drawer hover detection (always expanded for instant touch & desktop click!)
        layoutDockGeometry(sw, sh, 1.0f)
        val inDock = mx >= lastDockBounds[0] - 8f && mx <= lastDockBounds[0] + lastDockBounds[2] + 8f &&
            my >= lastDockBounds[1] - 32f && my <= lastDockBounds[1] + lastDockBounds[3] + 8f
        val inDrawer = presetsAnim > 0.05f &&
            mx >= lastDrawerBounds[0] && mx <= lastDrawerBounds[0] + lastDrawerBounds[2] &&
            my >= lastDrawerBounds[1] && my <= lastDrawerBounds[1] + lastDrawerBounds[3]
        dockExpand = 1.0f
        dockHoverLift = JelloNextPalette.approach(dockHoverLift, if (inDock || presetsOpen || inDrawer) 1.0f else 0.0f, 11.0f, dt)
        presetsAnim = JelloNextPalette.approach(presetsAnim, if (presetsOpen) 1.0f else 0.0f, 14.0f, dt)

        val overUiChrome = inDock || inDrawer || presetsOpen
        val hoverLeftHalf = !overUiChrome && mx < seamAtMouseY
        val hoverRightHalf = !overUiChrome && mx >= seamAtMouseY
        leftHover = JelloNextPalette.approach(leftHover, if (hoverLeftHalf) 1.0f else 0.0f, 7.5f, dt)
        rightHover = JelloNextPalette.approach(rightHover, if (hoverRightHalf) 1.0f else 0.0f, 7.5f, dt)

        val activePreset = JelloNextAssetManager.activePreset()
        JelloNextAssetManager.ensurePresetLoaded(activePreset)
        val crossfade = JelloNextAssetManager.stepWallpaperCrossfade()
        val prevPreset = JelloNextAssetManager.previousPreset()

        // Bind blurred wallpaper TextureSetup so dock & drawer frosted glass refract the live wallpaper!
        val prevOverride = JelloNextPalette.customBackdropOverride
        JelloNextPalette.customBackdropOverride = activePreset.blurredTex?.textureSetup
        try {
            // 1. Continuous Full-Bleed Wallpaper with Parallax, Crossfade & Unified Hover Zoom
            val zoom = 1.045f + max(leftHover, rightHover) * 0.024f + (1.0f - openEase) * 0.04f
            val panX = -parallaxX * 12.0f
            val panY = -parallaxY * 8.0f
            UiDraw.fillBox(ctx, 0f, 0f, sw, sh, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 1.0f))

            if (prevPreset != null && crossfade < 0.999f) {
                drawWallpaperCover(ctx, prevPreset, sw, sh, zoom, panX, panY, 1.0f)
            }
            drawWallpaperCover(ctx, activePreset, sw, sh, zoom, panX, panY, crossfade)

            // 2. Dynamic Polygon Masks for Left & Right Diagonal Split Halves
            val themeCols = activePreset.colors
            val leftDimAlpha = Mth.lerp(leftHover, 0.36f, 0.14f) + rightHover * 0.14f
            val rightDimAlpha = Mth.lerp(rightHover, 0.36f, 0.14f) + leftHover * 0.14f

            JelloNextPalette.drawFilledPolygon(
                ctx,
                floatArrayOf(0f, 0f, seamTopX, 0f, seamBotX, sh, 0f, sh),
                JelloNextPalette.rgba(themeCols.shadowTintRgb, leftDimAlpha.coerceIn(0.06f, 0.62f)),
            )
            JelloNextPalette.drawFilledPolygon(
                ctx,
                floatArrayOf(seamTopX, 0f, sw, 0f, sw, sh, seamBotX, sh),
                JelloNextPalette.rgba(themeCols.shadowTintRgb, rightDimAlpha.coerceIn(0.06f, 0.62f)),
            )

            // Subtle top & bottom cinema vignette
            val vigTop = JelloNextPalette.rgba(0x06070A, 0.42f)
            val vigZero = 0x0006070A
            UiDraw.fillCssBox(ctx, 0f, 0f, sw, sh * 0.22f, 0f, 0f, 0f, 0f, vigTop, vigTop, vigZero, vigZero)
            UiDraw.fillCssBox(ctx, 0f, sh * 0.76f, sw, sh * 0.24f, 0f, 0f, 0f, 0f, vigZero, vigZero, vigTop, vigTop)

            // 3. 3-Layer Glowing Diagonal Ribbon Divider + 3-Ring Center Node
            val accentRgb = JelloNextPalette.primary()
            UiDraw.drawLineSegment(ctx, seamTopX, 0f, seamBotX, sh, 6.5f, JelloNextPalette.rgba(accentRgb, 0.10f * openEase))
            UiDraw.drawLineSegment(ctx, seamTopX, 0f, seamBotX, sh, 2.6f, JelloNextPalette.rgba(accentRgb, 0.24f * openEase))
            UiDraw.drawLineSegment(ctx, seamTopX, 0f, seamBotX, sh, 1.15f, JelloNextPalette.rgba(0xFFFFFF, 0.58f * openEase))

            val midNodeX = (seamTopX + seamBotX) * 0.5f
            val midNodeY = sh * 0.5f
            val pulse = 0.88f + 0.12f * sin((now / 1_000_000_000.0) * 2.5).toFloat()
            JelloNextPalette.drawRadialGlow(ctx, midNodeX, midNodeY, 22f * pulse, 22f * pulse, accentRgb, 0.26f * openEase)
            JelloNextPalette.drawCircleOutline(ctx, midNodeX, midNodeY, 11.5f * pulse, 1.1f, JelloNextPalette.rgba(accentRgb, 0.42f * openEase))
            JelloNextPalette.drawCircleOutline(ctx, midNodeX, midNodeY, 6.8f, 1.2f, JelloNextPalette.rgba(0xFFFFFF, 0.68f * openEase))
            JelloNextPalette.drawFilledCircle(ctx, midNodeX, midNodeY, 2.8f, JelloNextPalette.rgba(0xFFFFFF, 0.94f * openEase))

            // 4.Editorial Split Labels: SINGLE PLAYER & MULTI PLAYER in Helvetica Neue Light (+2.6px tracking)
            drawSplitLabel(
                ctx,
                "SINGLE PLAYER",
                "Local Worlds & Sandbox",
                sw * 0.245f,
                sh * 0.50f,
                leftHover,
                openEase,
            )
            drawSplitLabel(
                ctx,
                "MULTI PLAYER",
                "Servers & Competitive",
                sw * 0.755f,
                sh * 0.50f,
                rightHover,
                openEase,
            )

            // Subtle top-left brand & version whisper
            drawTopBrandWhisper(ctx, openEase)

            // 5. Rising Background Presets Frosted-Glass Drawer (when toggled)
            if (presetsAnim > 0.01f) {
                drawPresetsDrawer(ctx, sw, sh, mx, my, presetsAnim)
            } else {
                presetHits.clear()
                lastDrawerBounds.fill(0f)
            }

            // 6. Bottom Collapsible Figure-2 Dynamic Island Dock + Perched Animated Bocchi GIF
            drawBottomDynamicDock(ctx, sw, sh, mx, my, dt, openEase)
        } finally {
            JelloNextPalette.customBackdropOverride = prevOverride
        }
    }

    private fun drawWallpaperCover(
        ctx: GuiGraphicsExtractor,
        preset: JelloNextAssetManager.BackgroundPreset,
        sw: Float,
        sh: Float,
        zoom: Float,
        panX: Float,
        panY: Float,
        alpha: Float,
    ) {
        val tex = if (preset.isAnimated) preset.animatedGif?.currentFrame() else preset.fullTex
        if (tex == null || alpha <= 0.005f) return

        val scale = max(sw / max(1, tex.width), sh / max(1, tex.height)) * zoom
        val dw = tex.width * scale
        val dh = tex.height * scale
        val dx = (sw - dw) * 0.5f + panX
        val dy = (sh - dh) * 0.5f + panY
        UiDraw.drawTextureRect(ctx, tex.id, dx, dy, dw, dh, JelloNextPalette.rgba(0xFFFFFF, alpha))
    }

    private fun drawSplitLabel(
        ctx: GuiGraphicsExtractor,
        title: String,
        subtitle: String,
        cx: Float,
        cy: Float,
        hover: Float,
        openEase: Float,
    ) {
        val lift = -hover * 4.5f + (1.0f - openEase) * 10.0f
        val fontSize = 23.0f + hover * 1.4f
        val tracking = 2.6f

        // Measure tracked width
        var totalW = 0f
        for (i in title.indices) {
            val ch = title[i].toString()
            totalW += JelloNextPalette.measureText(JelloNextPalette.FontRole.HELVETICA_LIGHT, ch, customSize = fontSize)
            if (i < title.lastIndex) totalW += tracking
        }

        val alpha = (0.82f + 0.18f * hover) * openEase
        val shadowCol = JelloNextPalette.rgba(0x000000, 0.42f * alpha)
        val mainCol = JelloNextPalette.rgba(0xF8FAFD, alpha)

        var curX = cx - totalW * 0.5f
        val drawY = cy + lift
        for (chChar in title) {
            val ch = chChar.toString()
            val cw = JelloNextPalette.measureText(JelloNextPalette.FontRole.HELVETICA_LIGHT, ch, customSize = fontSize)
            // Whisper-soft +1.5px editorial drop shadow
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.HELVETICA_LIGHT, ch,
                curX, drawY + 1.5f, shadowCol, alignX = -1, alignY = 0, customSize = fontSize,
            )
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.HELVETICA_LIGHT, ch,
                curX, drawY, mainCol, alignX = -1, alignY = 0, customSize = fontSize,
            )
            curX += cw + tracking
        }

        // Subtitle & expanding GPU fluid underline bar
        val subAlpha = (0.38f + 0.48f * hover) * openEase
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.LABEL_SM, subtitle,
            cx, drawY + 20.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, subAlpha),
            alignX = 0, alignY = 0,
        )

        val lineW = Mth.lerp(hover, 28.0f, totalW * 0.68f)
        val lineH = Mth.lerp(hover, 1.5f, 2.8f)
        JelloNextPalette.drawSmokePill(
            ctx, cx - lineW * 0.5f, drawY + 31.0f, lineW, lineH, lineH * 0.5f,
            JelloNextPalette.primary(), (0.45f + 0.50f * hover) * openEase, seed = cx * 0.01f,
        )
    }

    private fun drawTopBrandWhisper(ctx: GuiGraphicsExtractor, openEase: Float) {
        val x = 18.0f
        val y = 16.0f
        BocchiVectorIcons.drawCharacterEmblem(ctx, x + 7f, y + 7f, 14f, JelloNextAssetManager.resolveStandeeCharacter(), 0.88f * openEase)
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.ISLAND_ART, "Jello",
            x + 20f, y + 7f, JelloNextPalette.rgba(0xF6F8FC, 0.92f * openEase),
            alignX = -1, alignY = 0, shadow = true,
        )
        val ver = "Next · ${LiquidBounce.clientVersion}"
        val jw = JelloNextPalette.measureText(JelloNextPalette.FontRole.ISLAND_ART, "Jello")
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.LABEL_SM, ver,
            x + 20f + jw + 7f, y + 7.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.72f * openEase),
            alignX = -1, alignY = 0,
        )
    }

    private fun layoutDockGeometry(sw: Float, sh: Float, openEase: Float): Float {
        var rawTotalW = 24.0f
        val rawWidths = FloatArray(dockButtons.size)
        for (i in dockButtons.indices) {
            val btn = dockButtons[i]
            val labelText = if (btn.id == "palette") JelloNextPalette.activePalette().displayName else btn.label
            val bw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, labelText) + 16.0f
            rawWidths[i] = bw
            rawTotalW += bw + (if (i == 3) 12.0f else if (i < dockButtons.lastIndex) 4.0f else 0.0f)
        }
        val fitScale = min(1.0f, (sw - 20.0f).coerceAtLeast(160.0f) / max(1f, rawTotalW))
        val pillW = rawTotalW * fitScale
        val pillH = 38.0f * fitScale.coerceAtLeast(0.82f)
        val cx = sw * 0.5f
        val pillY = (sh - 48.0f - dockHoverLift * 2.5f) + (1.0f - openEase) * 14.0f
        val pillX = cx - pillW * 0.5f

        lastDockBounds[0] = pillX
        lastDockBounds[1] = pillY
        lastDockBounds[2] = pillW
        lastDockBounds[3] = pillH

        var curX = pillX + 12.0f * fitScale
        val btnH = 26.0f * fitScale.coerceAtLeast(0.82f)
        val btnY = pillY + (pillH - btnH) * 0.5f
        for (i in dockButtons.indices) {
            val btn = dockButtons[i]
            btn.x = curX
            btn.y = btnY
            btn.w = rawWidths[i] * fitScale
            btn.h = btnH
            curX += btn.w + (if (i == 3) 12.0f else 4.0f) * fitScale
        }
        return fitScale
    }

    private fun drawBottomDynamicDock(
        ctx: GuiGraphicsExtractor,
        sw: Float,
        sh: Float,
        mx: Float,
        my: Float,
        dt: Float,
        openEase: Float,
    ) {
        val fitScale = layoutDockGeometry(sw, sh, openEase)
        val pillX = lastDockBounds[0]
        val pillY = lastDockBounds[1]
        val pillW = lastDockBounds[2]
        val pillH = lastDockBounds[3]
        val cx = sw * 0.5f

        val clip = JelloNextAssetManager.getOrLoadGif("jello/island/band/standby_0.gif")
        val glowRgb = clip?.dominantRgb ?: floatArrayOf(0.86f, 0.72f, 0.78f)
        val timeSec = (System.nanoTime() % 3_600_000_000_000L) / 1_000_000_000.0f
        val breath = 0.85f + 0.15f * sin(timeSec * 2.4f)

        // Perched animated Bocchi/Kessoku GIF standing atop the bottom capsule (100% proportional aspect ratio!)
        val frameTex = clip?.currentFrame()
        if (frameTex != null) {
            val fit = JelloNextAssetManager.fitSize(clip.width, clip.height, 108.0f * fitScale, 38.0f * fitScale.coerceAtLeast(0.82f))
            val drawW = fit[0]
            val drawH = fit[1]
            val bobY = sin(timeSec * 2.8f) * 0.9f
            val gifCy = pillY - drawH * 0.5f + 5.0f + bobY
            JelloNextPalette.drawPerspective3DTexture(
                ctx, frameTex.id, cx, gifCy, drawW, drawH,
                0f, 0f, 1f, 1f, openEase,
            )
        }

        // Figure-2 Smoked-Glass Stadium Capsule with exterior-cutout shadow
        JelloNextPalette.drawFigure2GlassPill(
            ctx, pillX, pillY, pillW, pillH, cx,
            glowRgb, breath, morphFlash = 0f, alpha = openEase,
        )

        val contentAlpha = openEase.coerceIn(0.05f, 1f)
        val sx1 = (pillX + 3f).toInt()
        val sy1 = (pillY + 2f).toInt()
        val sx2 = max(sx1 + 1, (pillX + pillW - 3f).toInt())
        val sy2 = max(sy1 + 1, (pillY + pillH - 2f).toInt())
        ctx.enableScissor(sx1, sy1, sx2, sy2)

        for (i in dockButtons.indices) {
            val btn = dockButtons[i]
            val hovered = btn.contains(mx, my)
            btn.hover = JelloNextPalette.approach(btn.hover, if (hovered) 1.0f else 0.0f, 14.0f, dt)
            val isActive = (btn.id == "presets" && presetsOpen) || btn.id == "clickgui"

            if (isActive || btn.hover > 0.02f) {
                val baseActiveA = if (btn.id == "presets" && presetsOpen) 0.95f else if (btn.id == "clickgui") 0.42f else 0.0f
                val a = max(btn.hover * 0.88f, baseActiveA) * contentAlpha
                JelloNextPalette.drawSmokePill(ctx, btn.x, btn.y, btn.w, btn.h, btn.h * 0.5f, JelloNextPalette.primary(), a, i * 0.29f, textSafe = true)
            }

            val labelText = if (btn.id == "palette") JelloNextPalette.activePalette().displayName else btn.label
            val textCol = if (btn.id == "quit") {
                JelloNextPalette.lerpRgba(0xE8B4B8, 0xFFFFFF, btn.hover, contentAlpha)
            } else {
                JelloNextPalette.lerpRgba(JelloNextPalette.ON_SURFACE_VARIANT, 0xFFFFFF, max(btn.hover, if (isActive) 0.92f else 0f), contentAlpha)
            }
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_SM, labelText,
                btn.x + btn.w * 0.5f, btn.y + btn.h * 0.5f, textCol,
                alignX = 0, alignY = 0,
                customSize = if (fitScale < 0.94f) 11.0f * fitScale.coerceAtLeast(0.76f) else -1f,
            )

            if (i == 3) {
                val sepX = btn.x + btn.w + 5.5f * fitScale
                UiDraw.fillBox(ctx, sepX, pillY + 10.0f, 1.0f, pillH - 20.0f, JelloNextPalette.rgba(JelloNextPalette.OUTLINE_VARIANT, 0.55f * contentAlpha))
            }
        }
        ctx.disableScissor()
    }

    private fun drawPresetsDrawer(ctx: GuiGraphicsExtractor, sw: Float, sh: Float, mx: Float, my: Float, anim: Float) {
        val ease = JelloNextPalette.easeOutBackSoft(anim)
        val presets = JelloNextAssetManager.presets
        val cols = min(4, max(1, presets.size))
        val rows = (presets.size + cols - 1) / cols
        val thumbW = 104.0f
        val thumbH = 60.0f
        val gap = 10.0f
        val drawerW = cols * thumbW + (cols - 1) * gap + 28.0f
        val drawerH = 34.0f + rows * (thumbH + 20.0f) + 12.0f
        val dx = (sw - drawerW) * 0.5f
        val dy = sh - 64.0f - drawerH + (1.0f - ease) * 18.0f

        lastDrawerBounds[0] = dx
        lastDrawerBounds[1] = dy
        lastDrawerBounds[2] = drawerW
        lastDrawerBounds[3] = drawerH

        JelloNextPalette.drawAcrylicPanel(
            ctx, dx, dy, drawerW, drawerH, JelloNextPalette.RADIUS_MD,
            JelloNextPalette.surface(), 0.72f * anim, 0.52f * anim, useBlur = true,
        )

        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.TITLE_SM, "Background Presets",
            dx + 14.0f, dy + 17.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.95f * anim),
            alignX = -1, alignY = 0,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.LABEL_SM, "${presets.size} scenes",
            dx + drawerW - 14.0f, dy + 17.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.78f * anim),
            alignX = 1, alignY = 0,
        )

        presetHits.clear()
        for (i in presets.indices) {
            val p = presets[i]
            JelloNextAssetManager.ensurePresetLoaded(p)
            val col = i % cols
            val row = i / cols
            val cx = dx + 14.0f + col * (thumbW + gap)
            val cy = dy + 34.0f + row * (thumbH + 20.0f)
            presetHits.add(PresetCardHit(i, cx, cy, thumbW, thumbH + 16.0f))

            val selected = i == JelloNextAssetManager.activePresetIndex()
            val hovered = mx >= cx && mx <= cx + thumbW && my >= cy && my <= cy + thumbH + 16.0f

            if (selected) {
                JelloNextPalette.drawAlignedBloom(ctx, cx - 1f, cy - 1f, thumbW + 2f, thumbH + 2f, 8f, JelloNextPalette.primary(), 0.55f * anim)
            }

            val thumb = p.thumbTex
            if (thumb != null) {
                UiDraw.drawRoundedTexture(ctx, thumb.id, cx, cy, thumbW, thumbH, 7.0f, argb = JelloNextPalette.rgba(0xFFFFFF, anim))
            } else {
                UiDraw.fillBox(ctx, cx, cy, thumbW, thumbH, JelloNextPalette.rgba(JelloNextPalette.surfaceHigh(), 0.85f * anim), radius = 7.0f)
            }

            if (selected || hovered) {
                val ringCol = if (selected) JelloNextPalette.rgba(JelloNextPalette.primary(), 0.95f * anim)
                else JelloNextPalette.rgba(0xFFFFFF, 0.45f * anim)
                JelloNextPalette.strokeBox(ctx, cx, cy, thumbW, thumbH, if (selected) 1.6f else 1.0f, ringCol, radius = 7.0f)
            }

            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_SM, p.displayName,
                cx + thumbW * 0.5f, cy + thumbH + 9.5f,
                JelloNextPalette.rgba(if (selected) JelloNextPalette.primary() else JelloNextPalette.ON_SURFACE_VARIANT, 0.92f * anim),
                alignX = 0, alignY = 0,
            )
        }
    }

    fun mouseClicked(screen: Screen, mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button != InputConstants.MOUSE_BUTTON_LEFT) return false
        val mx = mouseX.toFloat()
        val my = mouseY.toFloat()
        val sw = screen.width.coerceAtLeast(1).toFloat()
        val sh = screen.height.coerceAtLeast(1).toFloat()

        // Deterministic layout so touch/first-frame clicks always hit exact button bounds!
        layoutDockGeometry(sw, sh, JelloNextPalette.fluentEase(openProgress.coerceAtLeast(1.0f)))

        // 1. Check Presets drawer cards first
        if (presetsOpen) {
            for (hit in presetHits) {
                if (hit.contains(mx, my)) {
                    playClick()
                    JelloNextAssetManager.selectPreset(hit.index)
                    return true
                }
            }
        }

        // 2. Check Bottom Dynamic Dock buttons (expanded vertically by 4px for comfortable touch target)
        for (btn in dockButtons) {
            if (mx >= btn.x - 2f && mx <= btn.x + btn.w + 2f && my >= btn.y - 5f && my <= btn.y + btn.h + 5f) {
                playClick()
                when (btn.id) {
                    "clickgui" -> mc.gui.setScreen(ModuleClickGui.createActiveClickGuiScreen())
                    "realms" -> mc.gui.setScreen(RealmsMainScreen(screen))
                    "options" -> mc.gui.setScreen(OptionsScreen(screen, mc.options))
                    "alts" -> mc.gui.setScreen(LiquidBounceAltManagerScreen(screen))
                    "presets" -> presetsOpen = !presetsOpen
                    "import" -> JelloNextAssetManager.openWallpaperImporter()
                    "palette" -> {
                        val choices = ModuleJelloNextHud.PaletteChoice.entries
                        val next = choices[(choices.indexOf(ModuleJelloNextHud.colorPalette) + 1) % choices.size]
                        ModuleJelloNextHud.colorPalette = next
                        ModuleJelloNextHud.syncThemeGlobals()
                    }
                    "style" -> {
                        presetsOpen = false
                        val all = ModuleTitleScreen.LayoutStyle.entries
                        val cur = all.indexOf(ModuleTitleScreen.layoutStyle)
                        ModuleTitleScreen.layoutStyle = all[(cur + 1) % all.size]
                    }
                    "quit" -> mc.stop()
                }
                return true
            }
        }
        if (mx >= lastDockBounds[0] && mx <= lastDockBounds[0] + lastDockBounds[2] &&
            my >= lastDockBounds[1] && my <= lastDockBounds[1] + lastDockBounds[3]
        ) {
            return true
        }

        // Close presets drawer if clicked outside
        if (presetsOpen) {
            val inDrawer = mx >= lastDrawerBounds[0] && mx <= lastDrawerBounds[0] + lastDrawerBounds[2] &&
                my >= lastDrawerBounds[1] && my <= lastDrawerBounds[1] + lastDrawerBounds[3]
            if (!inDrawer) {
                presetsOpen = false
                return true
            }
        }

        // 3. Diagonal Split Click: Left = Singleplayer, Right = Multiplayer
        val seamTopX = sw * 0.542f + (rightHover - leftHover) * 14.0f
        val seamBotX = sw * 0.458f + (rightHover - leftHover) * 14.0f
        val seamAtY = Mth.lerp((my / sh).coerceIn(0f, 1f), seamTopX, seamBotX)
        playClick()
        if (mx < seamAtY) {
            mc.gui.setScreen(SelectWorldScreen(screen))
        } else {
            mc.gui.setScreen(LiquidBounceMultiplayerScreen(screen))
        }
        return true
    }

    private fun playClick() {
        runCatching {
            mc.soundManager.play(
                net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f)
            )
        }
    }
}
