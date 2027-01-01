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

import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiIcons
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.util.Util
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Shared native Menu Shell reproducing Web LiquidBounce's `Menu.svelte`, `Header.svelte`,
 * `AnimatedLogo.svelte`, `Account.svelte`, `IconTextButton.svelte`, and `IconButton.svelte`.
 *
 * Renders inside a responsive 1920x1080 virtual canvas scaled uniformly to fill any window size.
 */
abstract class LiquidBounceMenuScreen(title: Component) : Screen(title) {

    protected val mc: Minecraft
        get() = Minecraft.getInstance()

    protected var openedAtMs: Long = Util.getMillis()
    protected var lastFrameMs: Long = Util.getMillis()
    protected var dtSec: Float = 1f / 60f

    // Virtual 1920x1080 layout metrics
    protected var virtualScale: Float = 1f
    protected var originX: Float = 0f
    protected var originY: Float = 0f
    protected var virtualW: Float = VIRTUAL_W
    protected var virtualH: Float = VIRTUAL_H

    // Transient toast feedback banner (e.g. "Copied username", "Switched to Flux Blob")
    private var toastText: String = ""
    private var toastUntilMs: Long = 0L

    // Account quick-action hover states
    private var accountHover: Float = 0f
    private var copyHover: Float = 0f
    private var lastAccountCardRect = RectF(0f, 0f, 0f, 0f)
    private var lastAccountCopyRect = RectF(0f, 0f, 0f, 0f)

    protected data class RectF(val x: Float, val y: Float, val w: Float, val h: Float) {
        fun contains(px: Float, py: Float): Boolean = px >= x && px <= x + w && py >= y && py <= y + h
    }

    override fun init() {
        super.init()
        openedAtMs = Util.getMillis()
        lastFrameMs = openedAtMs
        updateVirtualMetrics()
    }

    protected fun updateVirtualMetrics() {
        val sw = width.coerceAtLeast(1).toFloat()
        val sh = height.coerceAtLeast(1).toFloat()
        // Scale uniformly relative to the 1920x1080 reference layout, while spanning the
        // FULL viewport (originX = 0, originY = 0) so left/right/bottom elements align flush
        // to the real screen edges on ultrawide and mobile aspect ratios just like Menu.svelte.
        virtualScale = min(sw / VIRTUAL_W, sh / VIRTUAL_H).coerceAtLeast(0.25f)
        virtualW = sw / virtualScale
        virtualH = sh / virtualScale
        originX = 0f
        originY = 0f
    }

    protected fun toVirtualX(screenX: Double): Float = (screenX.toFloat() / virtualScale) - originX
    protected fun toVirtualY(screenY: Double): Float = (screenY.toFloat() / virtualScale) - originY

    protected fun accentRgb(): Int = ModuleTitleScreen.accentColor.argb and 0x00FFFFFF
    protected fun accentArgb(alpha: Float = 1f): Int = TitleCard3DRenderer.withAlpha(accentRgb(), alpha)

    protected fun showToast(message: String, durationMs: Long = 2200L) {
        toastText = message
        toastUntilMs = Util.getMillis() + durationMs
    }

    protected fun stepDeltaTime(): Float {
        val now = Util.getMillis()
        dtSec = ((now - lastFrameMs) * 0.001f).coerceIn(0.001f, 0.05f)
        lastFrameMs = now
        return dtSec
    }

    protected fun elapsedSinceOpenSec(): Float = ((Util.getMillis() - openedAtMs).coerceAtLeast(0L)) * 0.001f

    /**
     * Skip vanilla spinning panorama whenever a custom GLSL shader background is active
     * (drawn directly to `mainRenderTarget` in `MixinGameRenderer` right before `GuiRenderer.render()`).
     */
    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        if (!TitleBackgroundRenderer.shouldUseShaderBackground()) {
            super.extractBackground(graphics, mouseX, mouseY, a)
        }
    }

    /**
     * Draws the authentic LiquidBounce Header:
     * - Left: Animated LiquidBounce Logo with shimmering glowing "Bounce" badge
     * - Right: Account Widget (68% black, 488px wide, 68x68 circular avatar, username, online status)
     */
    protected fun renderHeader(
        ctx: GuiGraphicsExtractor,
        vx: Float,
        vy: Float,
        showAccount: Boolean = true,
    ) {
        val nowSec = Util.getMillis() * 0.001f
        val flyProgress = easeOutCubic(((elapsedSinceOpenSec() - 0.02f) / 0.24f).coerceIn(0f, 1f))
        val slideY = (1f - flyProgress) * -22f
        val alpha = flyProgress

        // 1) Official LiquidBounce Logo (top-left, 50px margin matching Web Menu.svelte / Header.svelte: 261.263 x 98)
        val logoX = MARGIN_X
        val logoY = MARGIN_Y + slideY
        val logoW = 261.263f
        val logoH = 98f

        val pulse = 0.5f + 0.5f * sin(nowSec * 2.2f)
        val accent = accentRgb()
        val badgeTint = TitleCard3DRenderer.lerpColor(
            TitleCard3DRenderer.withAlpha(accent, alpha),
            TitleCard3DRenderer.withAlpha(0x6FA8FF, alpha),
            pulse * 0.35f,
        )
        UiDraw.drawTextureRect(
            ctx = ctx,
            id = UiIcons.WATERMARK_BADGE,
            x = logoX,
            y = logoY,
            w = logoW,
            h = logoH,
            argb = badgeTint,
            pixelated = false,
        )
        UiDraw.drawTextureRect(
            ctx = ctx,
            id = UiIcons.WATERMARK_FG,
            x = logoX,
            y = logoY,
            w = logoW,
            h = logoH,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
            pixelated = false,
        )

        // 2) Account Widget (top-right, matching Account.svelte: 488px wide, 68% black, 68x68 avatar)
        if (showAccount) {
            val accW = 488f
            val accH = 98f
            val accX = virtualW - MARGIN_X - accW
            val accY = MARGIN_Y + slideY
            lastAccountCardRect = RectF(accX, accY, accW, accH)

            val accHovered = lastAccountCardRect.contains(vx, vy)
            accountHover = moveTowards(accountHover, if (accHovered) 1f else 0f, dtSec * 8f)

            val bgAlpha = (0.68f + accountHover * 0.12f) * alpha
            UiDraw.fillBox(
                ctx,
                x = accX, y = accY, w = accW, h = accH,
                color = TitleCard3DRenderer.withAlpha(0x000000, bgAlpha),
                radius = 5f,
                borderColor = TitleCard3DRenderer.withAlpha(
                    if (accHovered) accent else 0xFFFFFF,
                    (0.14f + accountHover * 0.45f) * alpha,
                ),
                borderWidth = 1.4f,
            )

            val user = mc.user
            val username = user.name

            // 68x68 circular avatar (resolves active player's real Mojang skin or built-in default skin)
            val avatarSize = 68f
            val avatarX = accX + 18f
            val avatarY = accY + 15f
            UiDraw.fillBox(
                ctx,
                x = avatarX - 2f, y = avatarY - 2f,
                w = avatarSize + 4f, h = avatarSize + 4f,
                color = accentArgb(0.85f * alpha),
                radius = (avatarSize + 4f) * 0.5f,
            )
            val skinTex = UiDraw.resolveAccountSkinTexture(user.profileId, username)
            UiDraw.drawPlayerFaceRounded(
                ctx = ctx,
                skinTexture = skinTex,
                x = avatarX,
                y = avatarY,
                size = avatarSize,
                radius = avatarSize * 0.5f,
                argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
            )
            val activeService = net.ccbluex.liquidbounce.features.account.SessionWithService.getService(user)
            val serviceLabel = when (activeService) {
                net.ccbluex.liquidbounce.features.account.AccountService.MICROSOFT -> "Microsoft Account"
                net.ccbluex.liquidbounce.features.account.AccountService.COOKIE -> "Cookie Account"
                net.ccbluex.liquidbounce.features.account.AccountService.SESSION -> "Session Account"
                net.ccbluex.liquidbounce.features.account.AccountService.THEALTENING -> "Altening Account"
                net.ccbluex.liquidbounce.features.account.AccountService.CRACKED -> "Offline Account"
            }
            val serviceColor = when (activeService) {
                net.ccbluex.liquidbounce.features.account.AccountService.MICROSOFT -> COLOR_PREMIUM
                net.ccbluex.liquidbounce.features.account.AccountService.COOKIE -> 0xF59E0B
                net.ccbluex.liquidbounce.features.account.AccountService.SESSION -> 0x10B981
                net.ccbluex.liquidbounce.features.account.AccountService.THEALTENING -> 0xA855F7
                net.ccbluex.liquidbounce.features.account.AccountService.CRACKED -> COLOR_DIMMED
            }

            // Copy username button on right side of Account card
            val btnSize = 44f
            val copyX = accX + accW - btnSize - 18f
            val copyY = accY + (accH - btnSize) * 0.5f
            lastAccountCopyRect = RectF(copyX, copyY, btnSize, btnSize)
            val isCopyHover = lastAccountCopyRect.contains(vx, vy)
            copyHover = moveTowards(copyHover, if (isCopyHover) 1f else 0f, dtSec * 10f)

            val infoX = avatarX + avatarSize + 18f
            val displayName = UiDraw.ellipsize(username, accW - 180f, 22f, UiFontWeight.SEMIBOLD)
            UiDraw.drawText(
                ctx,
                text = displayName,
                x = infoX,
                y = accY + 22f,
                fontSizePx = 22f,
                argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
                weight = UiFontWeight.SEMIBOLD,
            )
            // Online dot + status text
            UiDraw.fillBox(
                ctx,
                x = infoX, y = accY + 58f,
                w = 9f, h = 9f,
                color = TitleCard3DRenderer.withAlpha(serviceColor, alpha),
                radius = 4.5f,
            )
            UiDraw.drawText(
                ctx,
                text = if (accHovered && !isCopyHover) "Click to open Alt Manager" else serviceLabel,
                x = infoX + 16f,
                y = accY + 51f,
                fontSizePx = 17f,
                argb = TitleCard3DRenderer.withAlpha(if (accHovered && !isCopyHover) 0xE2E8F0 else serviceColor, alpha),
                weight = UiFontWeight.MEDIUM,
            )

            UiDraw.fillBox(
                ctx,
                x = copyX, y = copyY, w = btnSize, h = btnSize,
                color = TitleCard3DRenderer.lerpColor(
                    TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.10f * alpha),
                    accentArgb(0.95f * alpha),
                    copyHover,
                ),
                radius = 6f,
            )
            TitleVectorIcons.draw(
                ctx,
                TitleVectorIcons.Icon.COPY,
                copyX + btnSize * 0.5f, copyY + btnSize * 0.5f,
                20f,
                TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
            )
        }
    }

    protected open fun onAccountCardClick() {
        mc.gui.setScreen(LiquidBounceAltManagerScreen(this))
    }

    protected fun handleHeaderClick(vx: Float, vy: Float): Boolean {
        if (lastAccountCopyRect.contains(vx, vy)) {
            mc.keyboardHandler.clipboard = mc.user.name
            showToast("Copied username: ${mc.user.name}")
            return true
        }
        if (lastAccountCardRect.contains(vx, vy)) {
            onAccountCardClick()
            return true
        }
        return false
    }

    /**
     * Renders the transient toast banner centered near the top of the screen.
     */
    protected fun renderToast(ctx: GuiGraphicsExtractor) {
        val now = Util.getMillis()
        if (toastText.isEmpty() || now >= toastUntilMs) return
        val remaining = (toastUntilMs - now).toFloat()
        val fade = (remaining / 350f).coerceIn(0f, 1f)
        val textW = UiDraw.measureText(toastText, 18f, UiFontWeight.MEDIUM)
        val boxW = textW + 44f
        val boxH = 44f
        val bx = (virtualW - boxW) * 0.5f
        val by = MARGIN_Y + 14f - (1f - fade) * 10f

        UiDraw.fillBox(
            ctx,
            x = bx, y = by, w = boxW, h = boxH,
            color = TitleCard3DRenderer.withAlpha(0x0B0F1A, 0.88f * fade),
            radius = 6f,
            borderColor = accentArgb(0.85f * fade),
            borderWidth = 1.5f,
            shadowColor = TitleCard3DRenderer.withAlpha(0x000000, 0.45f * fade),
            shadowBlur = 12f,
        )
        UiDraw.drawText(
            ctx,
            text = toastText,
            x = bx + 22f,
            y = by + 11f,
            fontSizePx = 18f,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, fade),
            weight = UiFontWeight.MEDIUM,
        )
    }

    /**
     * Authentic Web LiquidBounce `IconTextButton.svelte`:
     * - 58x58 `#4677FF` icon box on left
     * - 36% black label box with smooth left-to-right `#4677FF` sweep on hover
     * - 5px border radius, 20px medium label
     */
    protected fun drawIconTextButton(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        h: Float,
        icon: TitleVectorIcons.Icon,
        label: String,
        hoverProgress: Float,
        alpha: Float = 1f,
        accentOverride: Int? = null,
    ): Float {
        val textW = UiDraw.measureText(label, 20f, UiFontWeight.MEDIUM)
        val iconBoxW = h
        val labelPadX = 24f
        val totalW = iconBoxW + textW + labelPadX * 2f
        val accent = accentOverride ?: accentRgb()
        val sweep = easeOutCubic(hoverProgress.coerceIn(0f, 1f))

        // Base 52% black pill
        UiDraw.fillBox(
            ctx,
            x = x, y = y, w = totalW, h = h,
            color = TitleCard3DRenderer.withAlpha(0x000000, 0.52f * alpha),
            radius = 5f,
        )

        // Left-to-right accent sweep fill behind label
        if (sweep > 0.005f) {
            val sweepW = (totalW - iconBoxW) * sweep
            UiDraw.fillCssBox(
                ctx,
                x = x + iconBoxW, y = y, w = sweepW, h = h,
                rTL = 0f, rTR = if (sweep > 0.94f) 5f else 0f, rBR = if (sweep > 0.94f) 5f else 0f, rBL = 0f,
                cTL = TitleCard3DRenderer.withAlpha(accent, 0.92f * alpha),
            )
        }

        // Solid accent icon square on left (rounded left corners)
        UiDraw.fillCssBox(
            ctx,
            x = x, y = y, w = iconBoxW, h = h,
            rTL = 5f, rTR = 0f, rBR = 0f, rBL = 5f,
            cTL = TitleCard3DRenderer.withAlpha(accent, 0.96f * alpha),
        )

        TitleVectorIcons.draw(
            ctx,
            icon,
            x + iconBoxW * 0.5f,
            y + h * 0.5f,
            h * 0.44f,
            TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
        )

        UiDraw.drawText(
            ctx,
            text = label,
            x = x + iconBoxW + labelPadX,
            y = y + (h - UiDraw.lineHeight(20f, UiFontWeight.MEDIUM)) * 0.5f,
            fontSizePx = 20f,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
            weight = UiFontWeight.MEDIUM,
        )

        return totalW
    }

    protected fun measureIconTextButtonWidth(label: String, h: Float = 58f): Float {
        return h + UiDraw.measureText(label, 20f, UiFontWeight.MEDIUM) + 48f
    }

    /**
     * Authentic Web LiquidBounce `IconButton.svelte`:
     * - 58x58 icon square (52% black -> `#4677FF` on hover) with floating tooltip above on hover.
     */
    protected fun drawIconButton(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        size: Float,
        icon: TitleVectorIcons.Icon,
        tooltip: String,
        hoverProgress: Float,
        alpha: Float = 1f,
    ) {
        val hover = easeOutCubic(hoverProgress.coerceIn(0f, 1f))
        val bg = TitleCard3DRenderer.lerpColor(
            TitleCard3DRenderer.withAlpha(0x000000, 0.54f * alpha),
            accentArgb(0.96f * alpha),
            hover,
        )
        UiDraw.fillBox(ctx, x, y, size, size, bg, radius = 5f)
        TitleVectorIcons.draw(
            ctx,
            icon,
            x + size * 0.5f,
            y + size * 0.5f,
            size * 0.44f,
            TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
        )

        if (hover > 0.04f && tooltip.isNotEmpty()) {
            val tipW = UiDraw.measureText(tooltip, 15f, UiFontWeight.MEDIUM) + 22f
            val tipH = 30f
            val tipX = x + (size - tipW) * 0.5f
            val tipY = y - tipH - 10f - hover * 4f
            UiDraw.fillBox(
                ctx,
                x = tipX, y = tipY, w = tipW, h = tipH,
                color = accentArgb(0.95f * hover * alpha),
                radius = 5f,
            )
            UiDraw.drawText(
                ctx,
                text = tooltip,
                x = tipX + 11f,
                y = tipY + (tipH - UiDraw.lineHeight(15f, UiFontWeight.MEDIUM)) * 0.5f,
                fontSizePx = 15f,
                argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, hover * alpha),
                weight = UiFontWeight.MEDIUM,
            )
        }
    }

    companion object {
        const val VIRTUAL_W = 1920f
        const val VIRTUAL_H = 1080f
        const val MARGIN_X = 50f
        const val MARGIN_Y = 50f

        const val COLOR_DIMMED = 0xD3D3D3
        const val COLOR_PREMIUM = 0x67D24A
        const val COLOR_ERROR = 0xFC4130
        const val COLOR_PING_GOOD = 0x2DCC70
        const val COLOR_PING_MED = 0xF1C40F
        const val COLOR_PING_BAD = 0xE84C3D

        fun easeOutCubic(t: Float): Float {
            val x = 1f - t.coerceIn(0f, 1f)
            return 1f - x * x * x
        }

        fun easeOutQuint(t: Float): Float {
            val x = 1f - t.coerceIn(0f, 1f)
            return 1f - x.pow(5)
        }

        fun moveTowards(current: Float, target: Float, maxDelta: Float): Float {
            val diff = target - current
            return if (kotlin.math.abs(diff) <= maxDelta) target else current + kotlin.math.sign(diff) * maxDelta
        }
    }
}
