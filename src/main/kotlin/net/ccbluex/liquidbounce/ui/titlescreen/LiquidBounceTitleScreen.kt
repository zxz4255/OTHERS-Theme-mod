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

import com.mojang.blaze3d.Blaze3D
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.realmsclient.RealmsMainScreen
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen.LayoutStyle
import net.ccbluex.liquidbounce.ui.clickgui.TabbedClickGuiScreen
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.gui.screens.options.OptionsScreen
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.util.Util
import java.net.URI

/**
 * 100% natively rendered LiquidBounce Nextgen Title Screen.
 *
 * Features two seamlessly switchable styles:
 * 1. **Classic Mode** (`LayoutStyle.CLASSIC`): Faithful reproduction of Web LiquidBounce's `Title.svelte`
 *    (staggered fly-in `MainButton` stack, `#4677FF` horizontal sweep fill, circular inverting icons,
 *    nested `Realms` `ChildButton`, `LiquidBounce` submenu with `Esc` return, bottom `IconTextButton`s,
 *    and bottom-right social `IconButton`s with tooltips).
 * 2. **3D Cards Mode** (`LayoutStyle.CARDS_3D`): Outward-tilted 3D perspective cards with extruded 3D
 *    thickness walls, dynamic shadows, spring pop-out hover animation, cursor specular glass sheen,
 *    AND an embedded live interactive 3D Server Browser filling the spacious right side of the screen
 *    (searchable, scrollable, clickable, editable, and directly joinable!).
 */
class LiquidBounceTitleScreen : LiquidBounceMenuScreen(Component.literal("LiquidBounce Title Screen")) {

    private data class MenuEntry(
        val id: String,
        val title: String,
        val subtitle: String,
        val icon: TitleVectorIcons.Icon,
        val hasChildRealms: Boolean = false,
        val action: () -> Unit,
    )

    private data class SocialEntry(
        val label: String,
        val icon: TitleVectorIcons.Icon,
        val url: String,
    )

    private var regularButtons: List<MenuEntry> = emptyList()
    private var subMenuButtons: List<MenuEntry> = emptyList()
    private var inSubMenu: Boolean = false
    private var subMenuChangedAtMs: Long = Util.getMillis()
    private var modeSwitchedAtMs: Long = Util.getMillis()

    private val mainHover = HashMap<String, Float>()
    private var realmsHover: Float = 0f
    private val cardPopAnim = HashMap<String, Float>()
    private val cardCursorU = HashMap<String, Float>()
    private val cardCursorV = HashMap<String, Float>()

    private val bottomLeftHover = FloatArray(4) // Exit, 3D Cards toggle, Background toggle, Basic Mode
    private val socialHover = FloatArray(6)

    // Cached interactive geometry for hit testing
    private val classicMainRects = HashMap<String, RectF>()
    private var classicRealmsRect = RectF(0f, 0f, 0f, 0f)
    private val projectedMainCards = HashMap<String, TitleCard3DRenderer.ProjectedCard3D>()
    private var projectedRealmsRectLocal = RectF(0f, 0f, 0f, 0f)
    private var projectedServerPanel: TitleCard3DRenderer.ProjectedCard3D? = null
    private var serverPanelHoverAnim: Float = 0f
    private var serverPanelCursorU: Float = 0.5f
    private var serverPanelCursorV: Float = 0.5f

    private val bottomLeftRects = Array(4) { RectF(0f, 0f, 0f, 0f) }
    private val socialRects = Array(6) { RectF(0f, 0f, 0f, 0f) }

    // Live embedded right-side server browser (active in 3D Cards mode!)
    private var embeddedBrowser: NativeServerBrowser? = null

    private val socials = listOf(
        SocialEntry("Forum", TitleVectorIcons.Icon.FORUM, "https://forums.ccbluex.net/"),
        SocialEntry("GitHub", TitleVectorIcons.Icon.GITHUB, "https://github.com/CCBlueX/LiquidBounce"),
        SocialEntry("Discord", TitleVectorIcons.Icon.DISCORD, "https://liquidbounce.net/discord"),
        SocialEntry("Twitter", TitleVectorIcons.Icon.TWITTER, "https://twitter.com/ccbluex"),
        SocialEntry("YouTube", TitleVectorIcons.Icon.YOUTUBE, "https://youtube.com/ccbluex"),
        SocialEntry("liquidbounce.net", TitleVectorIcons.Icon.WEBSITE, "https://liquidbounce.net/"),
    )

    override fun init() {
        super.init()
        regularButtons = listOf(
            MenuEntry(
                id = "singleplayer",
                title = "Singleplayer",
                subtitle = "Local worlds & survival",
                icon = TitleVectorIcons.Icon.SINGLEPLAYER,
                action = { mc.gui.setScreen(SelectWorldScreen(this)) },
            ),
            MenuEntry(
                id = "multiplayer",
                title = "Multiplayer",
                subtitle = "Play online with friends",
                icon = TitleVectorIcons.Icon.MULTIPLAYER,
                hasChildRealms = true,
                action = { mc.gui.setScreen(LiquidBounceMultiplayerScreen(this)) },
            ),
            MenuEntry(
                id = "liquidbounce",
                title = "LiquidBounce",
                subtitle = "ClickGUI, themes & layout",
                icon = TitleVectorIcons.Icon.LIQUIDBOUNCE,
                action = { switchSubMenu(true) },
            ),
            MenuEntry(
                id = "options",
                title = "Options",
                subtitle = "Video, audio & controls",
                icon = TitleVectorIcons.Icon.OPTIONS,
                action = { mc.gui.setScreen(OptionsScreen(this, mc.options)) },
            ),
        )

        subMenuButtons = listOf(
            MenuEntry(
                id = "clickgui",
                title = "Click GUI",
                subtitle = "Configure client modules",
                icon = TitleVectorIcons.Icon.CLICKGUI,
                action = { mc.gui.setScreen(TabbedClickGuiScreen()) },
            ),
            MenuEntry(
                id = "toggle_3d",
                title = "Switch Layout Style",
                subtitle = "Classic / 3D Cards",
                icon = TitleVectorIcons.Icon.CARDS_3D,
                action = {
                    val next = ModuleTitleScreen.toggleLayoutStyle()
                    modeSwitchedAtMs = Util.getMillis()
                    ensureModeHelpers()
                    showToast(layoutToastMessage(next))
                },
            ),
            MenuEntry(
                id = "cycle_bg",
                title = "Background Style",
                subtitle = "Aurora / Flux Blob / Flux Bubble / Vanilla",
                icon = TitleVectorIcons.Icon.SHADER,
                action = {
                    val bg = ModuleTitleScreen.cycleBackground()
                    showToast("Background: ${bg.label}")
                },
            ),
            MenuEntry(
                id = "back",
                title = "Back",
                subtitle = "Return to main menu",
                icon = TitleVectorIcons.Icon.BACK_LARGE,
                action = { switchSubMenu(false) },
            ),
        )

        ensureModeHelpers()
    }

    private fun layoutToastMessage(style: LayoutStyle): String = when (style) {
        LayoutStyle.CLASSIC -> "Classic LiquidBounce Mode"
        LayoutStyle.CARDS_3D -> "3D Card Mode + Live Server Browser"
        LayoutStyle.WANDERING_EARTH -> "Wandering Earth Narration Mode"
    }

    private fun ensureModeHelpers() {
        ensureEmbeddedBrowserIfNeeded()
    }

    private fun ensureEmbeddedBrowserIfNeeded() {
        if (ModuleTitleScreen.layoutStyle == LayoutStyle.CARDS_3D && embeddedBrowser == null) {
            embeddedBrowser = NativeServerBrowser(
                hostScreen = this,
                compactMode = true,
                onOpenFullScreen = { mc.gui.setScreen(LiquidBounceMultiplayerScreen(this)) },
                onToast = { showToast(it) },
            )
        }
    }

    private fun switchSubMenu(open: Boolean) {
        if (inSubMenu == open) return
        inSubMenu = open
        subMenuChangedAtMs = Util.getMillis()
    }

    override fun tick() {
        super.tick()
        if (ModuleTitleScreen.layoutStyle == LayoutStyle.CARDS_3D) {
            ensureEmbeddedBrowserIfNeeded()
            embeddedBrowser?.tick()
        }
    }

    override fun removed() {
        super.removed()
        embeddedBrowser?.dispose()
        embeddedBrowser = null
    }

    override fun shouldCloseOnEsc(): Boolean = false

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        updateVirtualMetrics()
        val dt = stepDeltaTime()
        val vx = toVirtualX(mouseX.toDouble())
        val vy = toVirtualY(mouseY.toDouble())
        val is3DMode = ModuleTitleScreen.layoutStyle == LayoutStyle.CARDS_3D
        val isWeMode = ModuleTitleScreen.layoutStyle == LayoutStyle.WANDERING_EARTH

        ensureModeHelpers()

        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.scale(virtualScale, virtualScale)
            pose.translate(originX, originY)

            if (isWeMode) {
                WanderingEarthTitleOverlay.render(
                    ctx = graphics,
                    virtualW = virtualW,
                    virtualH = virtualH,
                    vx = vx,
                    vy = vy,
                    dt = dt,
                    accountName = mc.user.name,
                    buttons = wanderingEarthButtons(),
                )
            } else {
                // 1) Shared Header (Animated LiquidBounce Logo + Account Card)
                renderHeader(graphics, vx, vy, showAccount = true)

                // 2) Main Navigation Stack (Classic 2D OR Outward-Tilted 3D Cards + Live Right-Side Server Browser)
                val entries = if (inSubMenu) subMenuButtons else regularButtons
                if (is3DMode) {
                    render3DCardsLayout(graphics, entries, vx, vy, dt)
                } else {
                    renderClassicLayout(graphics, entries, vx, vy, dt)
                }

                // 3) Bottom Bar (Additional buttons on left, Social icon links on right)
                renderBottomBar(graphics, vx, vy, dt)
            }

            // 4) Toast Banner
            renderToast(graphics)
        } finally {
            pose.popMatrix()
        }
    }

    private fun wanderingEarthButtons(): List<WanderingEarthTitleOverlay.NavButton> = listOf(
        WanderingEarthTitleOverlay.NavButton("singleplayer", "单人游戏", "SINGLEPLAYER") {
            mc.gui.setScreen(SelectWorldScreen(this))
        },
        WanderingEarthTitleOverlay.NavButton("multiplayer", "多人游戏", "MULTIPLAYER") {
            mc.gui.setScreen(LiquidBounceMultiplayerScreen(this))
        },
        WanderingEarthTitleOverlay.NavButton("realms", "领域的世界", "REALMS") {
            mc.gui.setScreen(RealmsMainScreen(this))
        },
        WanderingEarthTitleOverlay.NavButton("clickgui", "模块与界面", "LIQUIDBOUNCE · CLICKGUI") {
            mc.gui.setScreen(TabbedClickGuiScreen())
        },
        WanderingEarthTitleOverlay.NavButton("options", "选项设置", "OPTIONS") {
            mc.gui.setScreen(OptionsScreen(this, mc.options))
        },
        WanderingEarthTitleOverlay.NavButton("quit", "退出游戏", "QUIT CLIENT", accentRed = true) {
            mc.stop()
        },
    )

    // =========================================================================
    // CLASSIC MODE — 100% Authentic Web LiquidBounce Title.svelte Reproduction
    // =========================================================================

    private fun renderClassicLayout(
        ctx: GuiGraphicsExtractor,
        entries: List<MenuEntry>,
        vx: Float,
        vy: Float,
        dt: Float,
    ) {
        classicMainRects.clear()
        classicRealmsRect = RectF(0f, 0f, 0f, 0f)
        projectedMainCards.clear()
        projectedServerPanel = null

        val btnW = 590f
        val btnH = 140f
        val gap = 25f
        val totalH = entries.size * btnH + (entries.size - 1) * gap
        val startX = MARGIN_X
        // Align directly below the 98px Header + 60px gap (matching Menu.svelte / Header.svelte / Title.svelte),
        // keeping clearance above the bottom bar on every aspect ratio.
        val headerBottom = MARGIN_Y + 98f + 56f
        val maxStartY = (virtualH - MARGIN_Y - 58f - 28f - totalH).coerceAtLeast(headerBottom)
        val startY = headerBottom.coerceAtMost(maxStartY)

        val elapsedMenuSec = ((Util.getMillis() - maxOf(openedAtMs, subMenuChangedAtMs, modeSwitchedAtMs)).coerceAtLeast(0L)) * 0.001f
        val accent = accentRgb()

        entries.forEachIndexed { idx, entry ->
            val fly = easeOutCubic(((elapsedMenuSec - idx * 0.025f) / 0.18f).coerceIn(0f, 1f))
            val slideX = (1f - fly) * -44f
            val bx = startX + slideX
            val by = startY + idx * (btnH + gap)

            val rect = RectF(bx, by, btnW, btnH)
            classicMainRects[entry.id] = rect

            val hovered = rect.contains(vx, vy)
            val prevH = mainHover[entry.id] ?: 0f
            val hAnim = moveTowards(prevH, if (hovered) 1f else 0f, dt * 7.5f)
            mainHover[entry.id] = hAnim
            val sweep = easeOutQuint(hAnim)

            // 68% black base card (radius 5px matching MainButton.svelte)
            UiDraw.fillBox(
                ctx,
                x = bx, y = by, w = btnW, h = btnH,
                color = TitleCard3DRenderer.withAlpha(0x000000, 0.68f * fly),
                radius = 5f,
            )

            // Smooth horizontal 0 -> 100% #4677FF hover sweep fill
            if (sweep > 0.004f) {
                val sw = btnW * sweep
                UiDraw.fillCssBox(
                    ctx,
                    x = bx, y = by, w = sw, h = btnH,
                    rTL = 5f, rTR = if (sweep > 0.96f) 5f else 0f, rBR = if (sweep > 0.96f) 5f else 0f, rBL = 5f,
                    cTL = TitleCard3DRenderer.withAlpha(accent, 0.96f * fly),
                )
            }

            // 90x90 circular icon badge on left (inverts #4677FF -> white on hover!)
            val circleSize = 90f
            val circleX = bx + 35f
            val circleY = by + (btnH - circleSize) * 0.5f
            val circleBg = TitleCard3DRenderer.lerpColor(
                TitleCard3DRenderer.withAlpha(accent, fly),
                TitleCard3DRenderer.withAlpha(0xFFFFFF, fly),
                sweep,
            )
            val iconFg = TitleCard3DRenderer.lerpColor(
                TitleCard3DRenderer.withAlpha(0xFFFFFF, fly),
                TitleCard3DRenderer.withAlpha(accent, fly),
                sweep,
            )
            UiDraw.fillBox(ctx, circleX, circleY, circleSize, circleSize, circleBg, radius = circleSize * 0.5f)
            TitleVectorIcons.draw(ctx, entry.icon, circleX + circleSize * 0.5f, circleY + circleSize * 0.5f, 40f, iconFg)

            // 26px semibold title
            val titleX = circleX + circleSize + 30f
            UiDraw.drawText(
                ctx,
                text = entry.title,
                x = titleX,
                y = by + (btnH - UiDraw.lineHeight(26f, UiFontWeight.SEMIBOLD)) * 0.5f,
                fontSizePx = 26f,
                argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, fly),
                weight = UiFontWeight.SEMIBOLD,
            )

            // Embedded Realms ChildButton inside Multiplayer row (matching ChildButton.svelte!)
            if (entry.hasChildRealms) {
                val childW = 136f
                val childH = 54f
                val childX = bx + btnW - childW - 28f
                val childY = by + (btnH - childH) * 0.5f
                classicRealmsRect = RectF(childX, childY, childW, childH)

                val childHovered = classicRealmsRect.contains(vx, vy)
                realmsHover = moveTowards(realmsHover, if (childHovered) 1f else 0f, dt * 10f)

                val inverted = maxOf(sweep, realmsHover * 0.45f)
                val childBg = TitleCard3DRenderer.lerpColor(
                    TitleCard3DRenderer.withAlpha(accent, 0.96f * fly),
                    TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.98f * fly),
                    inverted,
                )
                val childFg = TitleCard3DRenderer.lerpColor(
                    TitleCard3DRenderer.withAlpha(0xFFFFFF, fly),
                    TitleCard3DRenderer.withAlpha(accent, fly),
                    inverted,
                )
                UiDraw.fillBox(ctx, childX, childY, childW, childH, childBg, radius = 5f)
                TitleVectorIcons.draw(ctx, TitleVectorIcons.Icon.REALMS, childX + 26f, childY + childH * 0.5f, 22f, childFg)
                UiDraw.drawText(
                    ctx,
                    text = "Realms",
                    x = childX + 46f,
                    y = childY + (childH - UiDraw.lineHeight(18f, UiFontWeight.SEMIBOLD)) * 0.5f,
                    fontSizePx = 18f,
                    argb = childFg,
                    weight = UiFontWeight.SEMIBOLD,
                )
            }
        }
    }

    // =========================================================================
    // 3D CARDS MODE — Outward-Tilted 3D Perspective Cards + Live Server Browser
    // =========================================================================

    private fun render3DCardsLayout(
        ctx: GuiGraphicsExtractor,
        entries: List<MenuEntry>,
        vx: Float,
        vy: Float,
        dt: Float,
    ) {
        classicMainRects.clear()
        classicRealmsRect = RectF(0f, 0f, 0f, 0f)
        projectedMainCards.clear()

        val accent = accentRgb()
        val baseTilt = ModuleTitleScreen.cardTiltAngle
        val thickness = ModuleTitleScreen.cardExtrusion
        val perspective = ModuleTitleScreen.cardPerspective
        val maxPop = ModuleTitleScreen.cardHoverPop
        val parallax = ModuleTitleScreen.cardMouseParallax

        // Global camera center matches the real full viewport center for clean symmetric cockpit perspective
        val camX = virtualW * 0.5f
        val camY = virtualH * 0.50f

        val elapsedModeSec = ((Util.getMillis() - maxOf(openedAtMs, subMenuChangedAtMs, modeSwitchedAtMs)).coerceAtLeast(0L)) * 0.001f

        // ---- A) Left Column: Outward-Tilted 3D Navigation Cards (aligned flush with Header logo on left) ----
        val cardW = 540f
        val cardH = 138f
        val cardGap = 28f
        val totalLeftH = entries.size * cardH + (entries.size - 1) * cardGap
        val leftBaseX = MARGIN_X
        val headerBottom = MARGIN_Y + 98f + 54f
        val maxLeftY = (virtualH - MARGIN_Y - 58f - 28f - totalLeftH).coerceAtLeast(headerBottom)
        val leftBaseY = ((virtualH - totalLeftH) * 0.5f).coerceIn(headerBottom, maxLeftY)

        entries.forEachIndexed { idx, entry ->
            val fly = easeOutCubic(((elapsedModeSec - idx * 0.035f) / 0.24f).coerceIn(0f, 1f))
            val slideX = (1f - fly) * -70f
            val baseX = leftBaseX + slideX
            val baseY = leftBaseY + idx * (cardH + cardGap)

            val prevPop = cardPopAnim[entry.id] ?: 0f
            val prevH = mainHover[entry.id] ?: 0f
            val curU = cardCursorU[entry.id] ?: 0.5f
            val curV = cardCursorV[entry.id] ?: 0.5f

            // Subtle outward yaw tilt (capped cleanly so cards stay crisp and never over-skewed)
            val effectiveTilt = (baseTilt * 0.65f).coerceIn(0f, 10f)
            val microYaw = ((curU - 0.5f) * -4.0f) * prevH * parallax
            val microPitch = ((curV - 0.5f) * 3.5f) * prevH * parallax + (idx - 1.5f) * -0.45f
            val yawDeg = effectiveTilt - prevPop * 3.0f + microYaw
            val popZ = prevPop * maxPop + (1f - fly) * -60f

            val projected = TitleCard3DRenderer.project(
                x = baseX, y = baseY, w = cardW, h = cardH,
                yawDeg = yawDeg,
                pitchDeg = microPitch,
                popZ = popZ,
                thickness = thickness,
                perspective = perspective,
                camX = camX, camY = camY,
            )
            projectedMainCards[entry.id] = projected

            val localPt = projected.unprojectToLocal(vx, vy)
            val hovered = localPt != null
            if (localPt != null) {
                cardCursorU[entry.id] = (localPt.x / cardW).coerceIn(0f, 1f)
                cardCursorV[entry.id] = (localPt.y / cardH).coerceIn(0f, 1f)
            }

            val nextH = moveTowards(prevH, if (hovered) 1f else 0f, dt * 8.5f)
            val nextPop = prevPop + ((if (hovered) 1f else 0f) - prevPop) * (dt * 11f).coerceIn(0f, 1f)
            mainHover[entry.id] = nextH
            cardPopAnim[entry.id] = nextPop
            val sweep = easeOutQuint(nextH)

            // Draw true 3D extruded prism body, shadow, hover sweep & cursor specular sheen
            TitleCard3DRenderer.drawCardShell(
                ctx = ctx,
                card = projected,
                baseBgColor = TitleCard3DRenderer.withAlpha(0x0B0F1A, 0.78f * fly),
                accentColor = accent,
                hoverProgress = sweep,
                cursorLocalU = cardCursorU[entry.id] ?: 0.5f,
                cursorLocalV = cardCursorV[entry.id] ?: 0.5f,
                borderAlpha = 0.26f * fly,
            )

            // Draw native card content tilted in 3D space with exact Matrix3x2f transform!
            TitleCard3DRenderer.withCardContentTransform(ctx, projected) {
                val circleSize = 84f
                val circleX = 30f
                val circleY = (cardH - circleSize) * 0.5f
                val circleBg = TitleCard3DRenderer.lerpColor(
                    TitleCard3DRenderer.withAlpha(accent, fly),
                    TitleCard3DRenderer.withAlpha(0xFFFFFF, fly),
                    sweep,
                )
                val iconFg = TitleCard3DRenderer.lerpColor(
                    TitleCard3DRenderer.withAlpha(0xFFFFFF, fly),
                    TitleCard3DRenderer.withAlpha(accent, fly),
                    sweep,
                )
                UiDraw.fillBox(ctx, circleX, circleY, circleSize, circleSize, circleBg, radius = circleSize * 0.5f)
                TitleVectorIcons.draw(ctx, entry.icon, circleX + circleSize * 0.5f, circleY + circleSize * 0.5f, 38f, iconFg)

                val textX = circleX + circleSize + 24f
                UiDraw.drawText(
                    ctx,
                    text = entry.title,
                    x = textX,
                    y = 35f,
                    fontSizePx = 27f,
                    argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, fly),
                    weight = UiFontWeight.BOLD,
                )
                UiDraw.drawText(
                    ctx,
                    text = entry.subtitle,
                    x = textX,
                    y = 73f,
                    fontSizePx = 16f,
                    argb = TitleCard3DRenderer.lerpColor(
                        TitleCard3DRenderer.withAlpha(0xB8C5DC, fly),
                        TitleCard3DRenderer.withAlpha(0xEEF4FF, fly),
                        sweep,
                    ),
                    weight = UiFontWeight.REGULAR,
                )

                // Embedded Realms pill button inside the 3D Multiplayer card
                if (entry.hasChildRealms) {
                    val rw = 122f
                    val rh = 46f
                    val rx = cardW - rw - 24f
                    val ry = (cardH - rh) * 0.5f
                    projectedRealmsRectLocal = RectF(rx, ry, rw, rh)
                    val childHov = localPt != null && projectedRealmsRectLocal.contains(localPt.x, localPt.y)
                    realmsHover = moveTowards(realmsHover, if (childHov) 1f else 0f, dt * 10f)

                    val inv = maxOf(sweep, realmsHover * 0.5f)
                    val cBg = TitleCard3DRenderer.lerpColor(
                        TitleCard3DRenderer.withAlpha(accent, 0.94f * fly),
                        TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.98f * fly),
                        inv,
                    )
                    val cFg = TitleCard3DRenderer.lerpColor(
                        TitleCard3DRenderer.withAlpha(0xFFFFFF, fly),
                        TitleCard3DRenderer.withAlpha(accent, fly),
                        inv,
                    )
                    UiDraw.fillBox(ctx, rx, ry, rw, rh, cBg, radius = 6f)
                    TitleVectorIcons.draw(ctx, TitleVectorIcons.Icon.REALMS, rx + 22f, ry + rh * 0.5f, 19f, cFg)
                    UiDraw.drawText(
                        ctx,
                        text = "Realms",
                        x = rx + 40f,
                        y = ry + (rh - UiDraw.lineHeight(16f, UiFontWeight.SEMIBOLD)) * 0.5f,
                        fontSizePx = 16f,
                        argb = cFg,
                        weight = UiFontWeight.SEMIBOLD,
                    )
                }
            }
        }

        // ---- B) Right Side: Spacious Symmetrical Outward-Tilted 3D Live Interactive Server Browser! ----
        val panelFly = easeOutCubic(((elapsedModeSec - 0.06f) / 0.28f).coerceIn(0f, 1f))
        val panelY = MARGIN_Y + 98f + 54f
        val panelH = (virtualH - panelY - MARGIN_Y - 58f - 28f).coerceAtLeast(480f)
        val availPanelW = (virtualW - MARGIN_X * 2f - cardW - 72f).coerceAtLeast(620f)
        val panelW = availPanelW.coerceAtMost(1220f)
        val panelX = virtualW - MARGIN_X - panelW + (1f - panelFly) * 70f

        // Subtle symmetrical outward yaw (-yaw) so the right-side Server Browser stays crisp & effortless to read
        val panelTiltDeg = -(baseTilt * 0.35f).coerceIn(0f, 5.5f)
        val panelMicroYaw = ((serverPanelCursorU - 0.5f) * -1.8f) * serverPanelHoverAnim * parallax
        val panelMicroPitch = ((serverPanelCursorV - 0.5f) * 1.5f) * serverPanelHoverAnim * parallax
        val panelPopZ = serverPanelHoverAnim * (maxPop * 0.28f) + (1f - panelFly) * -50f

        val panel3D = TitleCard3DRenderer.project(
            x = panelX, y = panelY, w = panelW, h = panelH,
            yawDeg = panelTiltDeg + panelMicroYaw,
            pitchDeg = panelMicroPitch,
            popZ = panelPopZ,
            thickness = thickness * 1.15f,
            perspective = perspective * 1.15f,
            camX = camX, camY = camY,
        )
        projectedServerPanel = panel3D

        val panelLocalPt = panel3D.unprojectToLocal(vx, vy)
        val panelHovered = panelLocalPt != null
        if (panelLocalPt != null) {
            serverPanelCursorU = (panelLocalPt.x / panelW).coerceIn(0f, 1f)
            serverPanelCursorV = (panelLocalPt.y / panelH).coerceIn(0f, 1f)
        }
        serverPanelHoverAnim = moveTowards(serverPanelHoverAnim, if (panelHovered) 1f else 0f, dt * 6f)

        // Draw 3D extruded glass prism frame for the right-side Server Browser
        TitleCard3DRenderer.drawCardShell(
            ctx = ctx,
            card = panel3D,
            baseBgColor = TitleCard3DRenderer.withAlpha(0x0A0E19, 0.78f * panelFly),
            accentColor = accent,
            hoverProgress = 0f, // Keep panel readable without washing over server list
            cursorLocalU = serverPanelCursorU,
            cursorLocalV = serverPanelCursorV,
            borderAlpha = (0.24f + serverPanelHoverAnim * 0.22f) * panelFly,
        )

        // Render the live interactive NativeServerBrowser directly inside the 3D tilted panel!
        TitleCard3DRenderer.withCardContentTransform(ctx, panel3D) {
            embeddedBrowser?.render(
                ctx = ctx,
                w = panelW,
                h = panelH,
                localMouseX = panelLocalPt?.x ?: -9999f,
                localMouseY = panelLocalPt?.y ?: -9999f,
                dt = dt,
                alpha = panelFly,
                drawPanelBackground = false,
                footerBackAction = false,
            )
        }
    }

    // =========================================================================
    // BOTTOM BAR — Authentic Web LiquidBounce Additional & Social Buttons
    // =========================================================================

    private fun renderBottomBar(ctx: GuiGraphicsExtractor, vx: Float, vy: Float, dt: Float) {
        val fly = easeOutCubic(((elapsedSinceOpenSec() - 0.05f) / 0.22f).coerceIn(0f, 1f))
        val slideY = (1f - fly) * 24f
        val barH = 58f
        val barY = virtualH - MARGIN_Y - barH + slideY

        val is3D = ModuleTitleScreen.layoutStyle == LayoutStyle.CARDS_3D
        val leftItems = arrayOf(
            Triple(TitleVectorIcons.Icon.EXIT, "Exit", null as Int?),
            Triple(
                TitleVectorIcons.Icon.CARDS_3D,
                if (is3D) "Classic" else "3D Cards",
                if (is3D) 0x38BDF8 else null,
            ),
            Triple(
                TitleVectorIcons.Icon.SHADER,
                "BG: ${ModuleTitleScreen.backgroundStyle.label}",
                null,
            ),
            Triple(TitleVectorIcons.Icon.EYE, "Basic Mode", null),
        )

        var lx = MARGIN_X
        for (i in leftItems.indices) {
            val (icon, label, overrideAccent) = leftItems[i]
            val bw = measureIconTextButtonWidth(label, barH)
            val rect = RectF(lx, barY, bw, barH)
            bottomLeftRects[i] = rect
            val hovered = rect.contains(vx, vy)
            bottomLeftHover[i] = moveTowards(bottomLeftHover[i], if (hovered) 1f else 0f, dt * 9f)
            drawIconTextButton(ctx, lx, barY, barH, icon, label, bottomLeftHover[i], fly, overrideAccent)
            lx += bw + 16f
        }

        // Bottom-right social IconButtons (matching Title.svelte)
        val iconSize = 58f
        val iconGap = 14f
        val totalSocialW = socials.size * iconSize + (socials.size - 1) * iconGap
        var sx = virtualW - MARGIN_X - totalSocialW
        for (i in socials.indices) {
            val social = socials[i]
            val rect = RectF(sx, barY, iconSize, iconSize)
            socialRects[i] = rect
            val hovered = rect.contains(vx, vy)
            socialHover[i] = moveTowards(socialHover[i], if (hovered) 1f else 0f, dt * 10f)
            drawIconButton(ctx, sx, barY, iconSize, social.icon, social.label, socialHover[i], fly)
            sx += iconSize + iconGap
        }
    }

    // =========================================================================
    // INPUT EVENTS (Unified for Classic + 3D Cards + Live Right-Side Browser)
    // =========================================================================

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        updateVirtualMetrics()
        val vx = toVirtualX(event.x())
        val vy = toVirtualY(event.y())
        val isLeftClick = event.button() == InputConstants.MOUSE_BUTTON_LEFT

        if (ModuleTitleScreen.layoutStyle == LayoutStyle.WANDERING_EARTH && isLeftClick) {
            if (WanderingEarthTitleOverlay.handleClick(
                    vx = vx,
                    vy = vy,
                    buttons = wanderingEarthButtons(),
                    onToggleLayout = {
                        val next = ModuleTitleScreen.toggleLayoutStyle()
                        modeSwitchedAtMs = Util.getMillis()
                        ensureModeHelpers()
                        showToast(layoutToastMessage(next))
                    },
                    onCycleBackground = {
                        val bg = ModuleTitleScreen.cycleBackground()
                        showToast("Background: ${bg.label}")
                    },
                    onBasicMode = {
                        ModuleTitleScreen.basicModeOverride = true
                        mc.gui.setScreen(TitleScreen(false))
                    },
                    onToast = { msg -> showToast(msg) },
                )
            ) {
                return true
            }
            return super.mouseClicked(event, doubleClick)
        }

        if (isLeftClick && handleHeaderClick(vx, vy)) {
            return true
        }

        val entries = if (inSubMenu) subMenuButtons else regularButtons
        val is3D = ModuleTitleScreen.layoutStyle == LayoutStyle.CARDS_3D

        if (is3D) {
            // 1) Check live interactive right-side 3D Server Browser first
            val panel = projectedServerPanel
            if (panel != null) {
                val localPt = panel.unprojectToLocal(vx, vy)
                if (localPt != null) {
                    if (embeddedBrowser?.mouseClicked(localPt.x, localPt.y, event.button(), doubleClick) == true) {
                        return true
                    }
                } else {
                    embeddedBrowser?.searchState?.unfocus(commit = false)
                }
            }

            // 2) Check outward-tilted 3D left navigation cards
            if (isLeftClick) {
                for (entry in entries) {
                    val card = projectedMainCards[entry.id] ?: continue
                    val localPt = card.unprojectToLocal(vx, vy) ?: continue
                    if (entry.hasChildRealms && projectedRealmsRectLocal.contains(localPt.x, localPt.y)) {
                        mc.gui.setScreen(RealmsMainScreen(this))
                        return true
                    }
                    entry.action.invoke()
                    return true
                }
            }
        } else if (isLeftClick) {
            // Classic Mode hit-testing
            if (!inSubMenu && classicRealmsRect.contains(vx, vy)) {
                mc.gui.setScreen(RealmsMainScreen(this))
                return true
            }
            for (entry in entries) {
                val rect = classicMainRects[entry.id] ?: continue
                if (rect.contains(vx, vy)) {
                    entry.action.invoke()
                    return true
                }
            }
        }

        // Bottom-left bar buttons
        if (isLeftClick) {
            if (bottomLeftRects[0].contains(vx, vy)) {
                mc.stop()
                return true
            }
            if (bottomLeftRects[1].contains(vx, vy)) {
                val next = ModuleTitleScreen.toggleLayoutStyle()
                modeSwitchedAtMs = Util.getMillis()
                ensureModeHelpers()
                showToast(layoutToastMessage(next))
                return true
            }
            if (bottomLeftRects[2].contains(vx, vy)) {
                val bg = ModuleTitleScreen.cycleBackground()
                showToast("Background: ${bg.label}")
                return true
            }
            if (bottomLeftRects[3].contains(vx, vy)) {
                ModuleTitleScreen.basicModeOverride = true
                mc.gui.setScreen(TitleScreen(false))
                return true
            }

            // Bottom-right social links
            for (i in socials.indices) {
                if (socialRects[i].contains(vx, vy)) {
                    runCatching { Blaze3D.openUri(URI(socials[i].url)) }
                    showToast("Opening ${socials[i].label}...")
                    return true
                }
            }
        }

        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        updateVirtualMetrics()
        val panel = projectedServerPanel
        if (ModuleTitleScreen.layoutStyle == LayoutStyle.CARDS_3D && panel != null) {
            val localPt = panel.unprojectToLocal(toVirtualX(event.x()), toVirtualY(event.y()))
            if (localPt != null) {
                embeddedBrowser?.mouseDragged(localPt.x)
            }
        }
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        embeddedBrowser?.mouseReleased()
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        updateVirtualMetrics()
        val panel = projectedServerPanel
        if (ModuleTitleScreen.layoutStyle == LayoutStyle.CARDS_3D && panel != null) {
            val localPt = panel.unprojectToLocal(toVirtualX(mouseX), toVirtualY(mouseY))
            if (localPt != null && embeddedBrowser?.mouseScrolled(localPt.x, localPt.y, verticalAmount) == true) {
                return true
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (ModuleTitleScreen.layoutStyle == LayoutStyle.CARDS_3D) {
            if (embeddedBrowser?.keyPressed(event) == true) {
                return true
            }
        }
        if (event.key() == InputConstants.KEY_ESCAPE && inSubMenu) {
            switchSubMenu(false)
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (ModuleTitleScreen.layoutStyle == LayoutStyle.CARDS_3D) {
            if (embeddedBrowser?.charTyped(event) == true) {
                return true
            }
        }
        return super.charTyped(event)
    }
}
