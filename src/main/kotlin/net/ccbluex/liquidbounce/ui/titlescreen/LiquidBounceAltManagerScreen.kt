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
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.event.EventManager
import net.ccbluex.liquidbounce.event.events.AccountManagerAdditionResultEvent
import net.ccbluex.liquidbounce.event.events.AccountManagerLoginResultEvent
import net.ccbluex.liquidbounce.event.events.AccountManagerRemovalResultEvent
import net.ccbluex.liquidbounce.features.account.AccountManager
import net.ccbluex.liquidbounce.features.account.AccountService
import net.ccbluex.liquidbounce.features.account.CookieAccount
import net.ccbluex.liquidbounce.features.account.CrackedAccount
import net.ccbluex.liquidbounce.features.account.MinecraftAccount
import net.ccbluex.liquidbounce.features.account.SessionWithService
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiTextEditState
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.PreeditEvent
import net.minecraft.network.chat.Component
import net.minecraft.util.Util
import java.net.URI
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Native LiquidBounce Alt Manager accessible directly from the main title screen.
 *
 * Supports three login methods:
 * 1. Offline / Cracked accounts (custom or random username, optional online UUID/skin lookup)
 * 2. Microsoft official accounts (Device Code flow with browser launch, Refresh/Access Token, Email + Password)
 * 3. Cookie login (Netscape `cookies.txt`, JSON cookie array, or raw HTTP `Cookie` header)
 */
class LiquidBounceAltManagerScreen(
    private val parent: Screen,
) : LiquidBounceMenuScreen(Component.literal("Alt Manager")) {

    private enum class LoginTab(val label: String, val badgeColor: Int) {
        OFFLINE("Offline", 0x94A3B8),
        MICROSOFT("Microsoft", 0x38BDF8),
        COOKIE("Cookie", 0xF59E0B),
    }

    private data class AccountRowHit(
        val index: Int,
        val rowRect: RectF,
        val favRect: RectF,
        val loginRect: RectF,
        val deleteRect: RectF,
    )

    private var activeTab: LoginTab = LoginTab.OFFLINE
    private var selectedIndex: Int = -1
    private var listScrollY: Float = 0f
    private var maxListScrollY: Float = 0f
    private var offlineUseOnlineUuid: Boolean = false

    // Multiline-safe raw cookie buffer (Netscape cookies.txt / JSON / raw header)
    @Volatile
    private var rawCookieBuffer: String = ""

    // Async status state
    @Volatile
    private var busy: Boolean = false

    @Volatile
    private var statusMessage: String = "Select a saved account or sign in using Offline, Microsoft, or Cookie."

    @Volatile
    private var statusColorRgb: Int = 0x94A3B8

    @Volatile
    private var deviceCodeUrl: String? = null

    private var listenerActive: Boolean = false
    private val eventCloseables = ArrayList<AutoCloseable>()
    private val eventListener = object : EventListener {
        override val running: Boolean
            get() = listenerActive
    }

    // Text fields (all powered by UiTextEditState for IME/CJK/selection/Ctrl+V support)
    private val offlineNameState = UiTextEditState(initialText = "", maxLength = 16)
    private val tokenState = UiTextEditState(initialText = "", maxLength = 16384)
    private val msEmailState = UiTextEditState(initialText = "", maxLength = 256)
    private val msPasswordState = UiTextEditState(initialText = "", maxLength = 256)
    private val cookieInputState = UiTextEditState(initialText = "", maxLength = 65536)

    // Cached hit-test rectangles (rebuilt every render frame in virtual coordinates)
    private var listViewportRect = RectF(0f, 0f, 0f, 0f)
    private val rowHits = ArrayList<AccountRowHit>()
    private val tabRects = Array(LoginTab.entries.size) { RectF(0f, 0f, 0f, 0f) }

    private var backBtnRect = RectF(0f, 0f, 0f, 0f)
    private var restoreBtnRect = RectF(0f, 0f, 0f, 0f)
    private var randomQuickBtnRect = RectF(0f, 0f, 0f, 0f)

    // Offline tab rects
    private var offlineFieldRect = RectF(0f, 0f, 0f, 0f)
    private var offlineOnlineToggleRect = RectF(0f, 0f, 0f, 0f)
    private var offlineRandomRect = RectF(0f, 0f, 0f, 0f)
    private var offlineLoginBtnRect = RectF(0f, 0f, 0f, 0f)
    private var offlineAddBtnRect = RectF(0f, 0f, 0f, 0f)

    // Microsoft tab rects
    private var msDeviceStartRect = RectF(0f, 0f, 0f, 0f)
    private var msDeviceOpenRect = RectF(0f, 0f, 0f, 0f)
    private var msDeviceCopyRect = RectF(0f, 0f, 0f, 0f)
    private var msTokenFieldRect = RectF(0f, 0f, 0f, 0f)
    private var msTokenPasteRect = RectF(0f, 0f, 0f, 0f)
    private var msTokenAddLoginRect = RectF(0f, 0f, 0f, 0f)
    private var msTokenLoginOnlyRect = RectF(0f, 0f, 0f, 0f)
    private var msEmailFieldRect = RectF(0f, 0f, 0f, 0f)
    private var msPassFieldRect = RectF(0f, 0f, 0f, 0f)
    private var msCredsSignInRect = RectF(0f, 0f, 0f, 0f)

    // Cookie tab rects
    private var cookieFieldRect = RectF(0f, 0f, 0f, 0f)
    private var cookiePasteRect = RectF(0f, 0f, 0f, 0f)
    private var cookieClearRect = RectF(0f, 0f, 0f, 0f)
    private var cookieAddLoginRect = RectF(0f, 0f, 0f, 0f)
    private var cookieAddOnlyRect = RectF(0f, 0f, 0f, 0f)

    private var backHover = 0f
    private var lastClickedRow = -1
    private var lastClickedRowAtMs = 0L

    private fun allTextStates(): List<UiTextEditState> = listOf(
        offlineNameState,
        tokenState,
        msEmailState,
        msPasswordState,
        cookieInputState,
    )

    private fun activeTextState(): UiTextEditState? = allTextStates().firstOrNull { it.focused }

    fun isTyping(): Boolean = activeTextState() != null

    override fun init() {
        super.init()
        listenerActive = true
        eventCloseables.clear()

        eventCloseables += eventListener.on(AccountManagerLoginResultEvent::class.java) { ev ->
            busy = false
            val err = ev.error
            if (err != null) {
                setStatus("Login failed: $err", COLOR_ERROR)
                showToast("Login failed")
            } else {
                val name = ev.username ?: mc.user.name
                setStatus("Logged in as $name", COLOR_SUCCESS)
                showToast("Switched to $name")
            }
        }

        eventCloseables += eventListener.on(AccountManagerAdditionResultEvent::class.java) { ev ->
            busy = false
            val err = ev.error
            if (err != null) {
                setStatus("Error: $err", COLOR_ERROR)
                showToast("Account action failed")
            } else {
                val name = ev.username ?: "account"
                setStatus("Account ready: $name", COLOR_SUCCESS)
                showToast("Added $name")
            }
        }

        eventCloseables += eventListener.on(AccountManagerRemovalResultEvent::class.java) { ev ->
            setStatus("Removed account: ${ev.username}", 0x94A3B8)
            showToast("Removed ${ev.username}")
        }

        if (offlineNameState.text.isEmpty()) {
            offlineNameState.setTextExternal(generateRandomUsername())
        }
        tokenState.onCommit = { triggerSessionLogin(addToList = true) }
        offlineNameState.onCommit = { triggerOfflineLogin(addToList = false) }
        msPasswordState.onCommit = { triggerMicrosoftCredsLogin() }
        cookieInputState.onChanged = { newText ->
            // Direct typing keeps rawCookieBuffer in sync unless the user pasted a multiline cookie
            if (rawCookieBuffer.indexOf('\n') < 0 && rawCookieBuffer.indexOf('\t') < 0) {
                rawCookieBuffer = newText
            }
        }
    }

    override fun removed() {
        listenerActive = false
        for (c in eventCloseables) {
            runCatching { c.close() }
        }
        eventCloseables.clear()
        EventManager.unregisterEventHandler(eventListener)
        super.removed()
    }

    override fun onClose() {
        mc.gui.setScreen(parent)
    }

    private fun setStatus(msg: String, colorRgb: Int) {
        statusMessage = msg
        statusColorRgb = colorRgb
    }

    private fun focusOnly(target: UiTextEditState?) {
        for (s in allTextStates()) {
            if (s === target) {
                s.focus()
            } else {
                s.unfocus(commit = false)
            }
        }
    }

    // =========================================================================
    // ACTIONS
    // =========================================================================

    private fun generateRandomUsername(): String {
        val prefixes = arrayOf("Sky", "Nova", "Aero", "Zero", "Byte", "Flux", "Lux", "Vex", "Kite", "Ion", "Zen", "Ark")
        val prefix = prefixes[Random.nextInt(prefixes.size)]
        val num = Random.nextInt(100, 9999)
        return "$prefix$num".take(16)
    }

    private fun triggerOfflineLogin(addToList: Boolean) {
        val name = offlineNameState.text.trim()
        if (name.isEmpty()) {
            setStatus("Username cannot be empty.", COLOR_ERROR)
            return
        }
        if (name.length > 16) {
            setStatus("Username must be at most 16 characters.", COLOR_ERROR)
            return
        }
        val online = offlineUseOnlineUuid
        busy = true
        setStatus("Signing in offline as $name...", accentRgb())
        thread(name = "alt-offline-login", isDaemon = true) {
            runCatching {
                if (addToList) {
                    val existingIdx = AccountManager.accounts.indexOfFirst {
                        it.service == AccountService.CRACKED && it.username.equals(name, ignoreCase = true)
                    }
                    val acc = if (existingIdx >= 0) {
                        AccountManager.accounts[existingIdx]
                    } else {
                        CrackedAccount(name, online).also {
                            it.refresh()
                            AccountManager.accounts.add(it)
                            ConfigSystem.store(AccountManager)
                        }
                    }
                    AccountManager.loginDirectAccount(acc)
                } else {
                    AccountManager.loginCrackedAccount(name, online)
                }
            }.onFailure {
                busy = false
                setStatus("Offline login failed: ${it.message}", COLOR_ERROR)
            }
        }
    }

    private fun triggerOfflineAddOnly() {
        val name = offlineNameState.text.trim()
        if (name.isEmpty()) {
            setStatus("Username cannot be empty.", COLOR_ERROR)
            return
        }
        val online = offlineUseOnlineUuid
        busy = true
        setStatus("Adding offline account $name...", accentRgb())
        thread(name = "alt-offline-add", isDaemon = true) {
            AccountManager.newCrackedAccount(name, online)
        }
    }

    private fun triggerMicrosoftDeviceCode() {
        busy = true
        setStatus("Requesting Microsoft device code...", COLOR_MICROSOFT)
        thread(name = "alt-ms-device-code", isDaemon = true) {
            AccountManager.newMicrosoftAccountViaDeviceCode { url ->
                deviceCodeUrl = url
                busy = false
                setStatus("Device code ready — open browser & authorize, then wait automatically.", COLOR_MICROSOFT)
                runCatching { mc.execute { mc.keyboardHandler.clipboard = url } }
                runCatching { Blaze3D.openUri(URI(url)) }
            }
        }
    }

    private fun triggerSessionLogin(addToList: Boolean) {
        val token = tokenState.text.trim()
        if (token.isEmpty()) {
            setStatus("Paste a Microsoft refresh token (M.C...) or Minecraft JWT first.", COLOR_ERROR)
            return
        }
        busy = true
        setStatus("Authenticating token...", COLOR_MICROSOFT)
        thread(name = "alt-token-login", isDaemon = true) {
            runCatching {
                if (addToList) {
                    AccountManager.newSessionAccount(token)
                    val matched = AccountManager.accounts.lastOrNull()
                    if (matched != null && matched.profile != null) {
                        AccountManager.loginDirectAccount(matched)
                    }
                } else {
                    AccountManager.loginSessionAccount(token)
                }
            }.onFailure {
                busy = false
                setStatus("Token login failed: ${it.message}", COLOR_ERROR)
            }
        }
    }

    private fun triggerMicrosoftCredsLogin() {
        val email = msEmailState.text.trim()
        val pass = msPasswordState.text
        if (email.isEmpty() || pass.isEmpty()) {
            setStatus("Enter both Microsoft email and password.", COLOR_ERROR)
            return
        }
        busy = true
        setStatus("Signing in with Microsoft credentials (no 2FA)...", COLOR_MICROSOFT)
        AccountManager.newMicrosoftAccountViaCredentials(email, pass)
    }

    private fun pasteCookiesFromClipboard() {
        val clip = mc.keyboardHandler.clipboard.orEmpty().trim()
        if (clip.isEmpty()) {
            setStatus("Clipboard is empty.", COLOR_ERROR)
            return
        }
        rawCookieBuffer = clip
        cookieInputState.setTextExternal(describeCookiePayload(clip))
        setStatus("Loaded ${describeCookiePayload(clip)} from clipboard.", COLOR_COOKIE)
        showToast("Cookies pasted")
    }

    private fun describeCookiePayload(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("[")) {
            val count = Regex("\"name\"\\s*:").findAll(trimmed).count()
            return "JSON cookies ($count entries)"
        }
        val netscapeCount = trimmed.lineSequence().count { line ->
            val t = line.trim().removePrefix("#HttpOnly_")
            t.isNotEmpty() && !t.startsWith("#") && t.split('\t').size >= 7
        }
        if (netscapeCount > 0) {
            return "Netscape cookies.txt ($netscapeCount cookies)"
        }
        val pairs = trimmed.removePrefix("Cookie:").removePrefix("cookie:")
            .split(';').count { it.contains('=') }
        return if (pairs > 0) "Cookie header ($pairs pairs)" else trimmed.take(48)
    }

    private fun triggerCookieLogin(loginAfter: Boolean) {
        val payload = rawCookieBuffer.ifBlank { cookieInputState.text }.trim()
        if (payload.isEmpty()) {
            setStatus("Paste exported cookies first (Netscape cookies.txt, JSON array, or a=b; c=d).", COLOR_ERROR)
            return
        }
        busy = true
        setStatus("Exchanging Microsoft cookies via Xbox Live SISU...", COLOR_COOKIE)
        thread(name = "alt-cookie-login", isDaemon = true) {
            AccountManager.newCookieAccount(payload, loginAfter = loginAfter)
        }
    }

    private fun loginSavedAccount(index: Int) {
        val acc = AccountManager.accounts.getOrNull(index) ?: return
        selectedIndex = index
        busy = true
        setStatus("Logging into ${acc.username} (${acc.service.tag})...", accentRgb())
        thread(name = "alt-saved-login", isDaemon = true) {
            AccountManager.loginAccount(index)
        }
    }

    private fun removeSavedAccount(index: Int) {
        if (index !in AccountManager.accounts.indices) return
        AccountManager.removeAccount(index)
        if (selectedIndex == index) selectedIndex = -1
        else if (selectedIndex > index) selectedIndex--
    }

    private fun toggleFavorite(index: Int) {
        val acc = AccountManager.accounts.getOrNull(index) ?: return
        if (acc.favorite) {
            AccountManager.unfavoriteAccount(index)
        } else {
            AccountManager.favoriteAccount(index)
        }
    }

    // =========================================================================
    // RENDERING
    // =========================================================================

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        updateVirtualMetrics()
        val dt = stepDeltaTime()
        val vx = toVirtualX(mouseX.toDouble())
        val vy = toVirtualY(mouseY.toDouble())

        val matrix = ctx.pose()
        matrix.pushMatrix()
        matrix.scale(virtualScale, virtualScale)

        renderHeader(ctx, vx, vy, showAccount = true)

        val contentX = MARGIN_X
        val contentW = virtualW - MARGIN_X * 2f
        val topBarY = 186f
        val bottomStatusH = 54f
        val bottomStatusY = virtualH - MARGIN_Y - bottomStatusH
        val bodyY = topBarY + 66f
        val bodyH = (bottomStatusY - 18f - bodyY).coerceAtLeast(320f)

        renderTopControls(ctx, contentX, topBarY, contentW, vx, vy, dt)

        val gap = 26f
        val leftW = (contentW * 0.56f).coerceAtLeast(560f)
        val rightX = contentX + leftW + gap
        val rightW = (contentW - leftW - gap).coerceAtLeast(420f)

        renderSavedAccountsPanel(ctx, contentX, bodyY, leftW, bodyH, vx, vy)
        renderLoginPanel(ctx, rightX, bodyY, rightW, bodyH, vx, vy)
        renderStatusBar(ctx, contentX, bottomStatusY, contentW, bottomStatusH)

        renderToast(ctx)
        matrix.popMatrix()
    }

    private fun renderTopControls(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        vx: Float,
        vy: Float,
        dt: Float,
    ) {
        // Title & active account summary
        UiDraw.drawText(
            ctx,
            text = "Alt Manager",
            x = x,
            y = y + 4f,
            fontSizePx = 32f,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.98f),
            weight = UiFontWeight.BOLD,
        )
        val activeService = SessionWithService.getService(mc.user)
        val summary = "${AccountManager.accounts.size} saved  •  Active: ${mc.user.name} (${activeService.tag})"
        UiDraw.drawText(
            ctx,
            text = summary,
            x = x + 216f,
            y = y + 16f,
            fontSizePx = 18f,
            argb = TitleCard3DRenderer.withAlpha(0xCBD5E1, 0.85f),
            weight = UiFontWeight.REGULAR,
        )

        // Right-aligned quick action buttons
        val btnH = 48f
        val backW = 140f
        val restoreW = 178f
        val randomW = 196f

        backBtnRect = RectF(x + w - backW, y + 4f, backW, btnH)
        restoreBtnRect = RectF(backBtnRect.x - 12f - restoreW, y + 4f, restoreW, btnH)
        randomQuickBtnRect = RectF(restoreBtnRect.x - 12f - randomW, y + 4f, randomW, btnH)

        val backHovered = backBtnRect.contains(vx, vy)
        backHover = moveTowards(backHover, if (backHovered) 1f else 0f, dt * 10f)

        drawActionButton(ctx, randomQuickBtnRect, "Random Offline", vx, vy, 0x94A3B8, outlineOnly = true)
        drawActionButton(ctx, restoreBtnRect, "Restore Initial", vx, vy, 0x38BDF8, outlineOnly = true)
        drawActionButton(ctx, backBtnRect, "Back (ESC)", vx, vy, accentRgb(), outlineOnly = false)
    }

    private fun renderSavedAccountsPanel(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        vx: Float,
        vy: Float,
    ) {
        drawPanelCard(ctx, x, y, w, h)

        // Header
        UiDraw.drawText(
            ctx,
            text = "Saved Accounts",
            x = x + 24f,
            y = y + 18f,
            fontSizePx = 22f,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.96f),
            weight = UiFontWeight.SEMIBOLD,
        )
        UiDraw.drawText(
            ctx,
            text = "Double-click to login",
            x = x + w - 200f,
            y = y + 22f,
            fontSizePx = 15f,
            argb = TitleCard3DRenderer.withAlpha(0x94A3B8, 0.85f),
            weight = UiFontWeight.REGULAR,
        )

        val listX = x + 18f
        val listY = y + 58f
        val listW = w - 36f
        val listH = h - 74f
        listViewportRect = RectF(listX, listY, listW, listH)
        rowHits.clear()

        val accounts = AccountManager.accounts
        val rowH = 74f
        val rowGap = 10f
        val totalContentH = if (accounts.isEmpty()) 0f else accounts.size * rowH + (accounts.size - 1) * rowGap
        maxListScrollY = (totalContentH - listH).coerceAtLeast(0f)
        listScrollY = listScrollY.coerceIn(0f, maxListScrollY)

        if (accounts.isEmpty()) {
            UiDraw.drawText(
                ctx,
                text = "No saved accounts yet.",
                x = listX + 20f,
                y = listY + listH * 0.42f,
                fontSizePx = 20f,
                argb = TitleCard3DRenderer.withAlpha(0xCBD5E1, 0.72f),
                weight = UiFontWeight.MEDIUM,
            )
            UiDraw.drawText(
                ctx,
                text = "Use the Offline, Microsoft, or Cookie panel on the right to add one.",
                x = listX + 20f,
                y = listY + listH * 0.42f + 32f,
                fontSizePx = 16f,
                argb = TitleCard3DRenderer.withAlpha(0x94A3B8, 0.65f),
                weight = UiFontWeight.REGULAR,
            )
            return
        }

        val activeName = mc.user.name
        UiDraw.withCssScissor(ctx, listX, listY, listW, listH) {
            var ry = listY - listScrollY
            for (i in accounts.indices) {
                val acc = accounts[i]
                val rowRect = RectF(listX, ry, listW - (if (maxListScrollY > 0f) 10f else 0f), rowH)
                if (ry + rowH >= listY - 4f && ry <= listY + listH + 4f) {
                    val isCurrent = acc.username.equals(activeName, ignoreCase = true)
                    val isSelected = i == selectedIndex
                    val isHover = listViewportRect.contains(vx, vy) && rowRect.contains(vx, vy)
                    drawAccountRow(ctx, i, acc, rowRect, isCurrent, isSelected, isHover, vx, vy)
                }
                ry += rowH + rowGap
            }
        }

        // Scrollbar indicator
        if (maxListScrollY > 0f) {
            val trackX = listX + listW - 5f
            val thumbH = ((listH / totalContentH) * listH).coerceIn(36f, listH)
            val thumbY = listY + (listScrollY / maxListScrollY) * (listH - thumbH)
            UiDraw.fillBox(ctx, trackX, listY, 4f, listH, TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.08f), radius = 2f)
            UiDraw.fillBox(ctx, trackX, thumbY, 4f, thumbH, accentArgb(0.75f), radius = 2f)
        }
    }

    private fun drawAccountRow(
        ctx: GuiGraphicsExtractor,
        index: Int,
        acc: MinecraftAccount,
        rect: RectF,
        isCurrent: Boolean,
        isSelected: Boolean,
        isHover: Boolean,
        vx: Float,
        vy: Float,
    ) {
        val bgColor = when {
            isCurrent -> TitleCard3DRenderer.withAlpha(0x10B981, 0.16f)
            isSelected -> TitleCard3DRenderer.withAlpha(accentRgb(), 0.20f)
            isHover -> TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.09f)
            else -> TitleCard3DRenderer.withAlpha(0x000000, 0.34f)
        }
        val borderColor = when {
            isCurrent -> TitleCard3DRenderer.withAlpha(0x34D399, 0.65f)
            isSelected -> accentArgb(0.8f)
            isHover -> TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.22f)
            else -> TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.08f)
        }

        UiDraw.fillBox(ctx, rect.x, rect.y, rect.w, rect.h, bgColor, radius = 6f, borderColor = borderColor, borderWidth = 1.2f)

        // Rounded avatar
        val avSize = 48f
        val avX = rect.x + 14f
        val avY = rect.y + (rect.h - avSize) * 0.5f
        val svcColor = serviceColor(acc.service)
        UiDraw.fillBox(
            ctx,
            avX - 1.5f, avY - 1.5f, avSize + 3f, avSize + 3f,
            TitleCard3DRenderer.withAlpha(svcColor, 0.85f),
            radius = (avSize + 3f) * 0.5f,
        )
        val accSkin = UiDraw.resolveAccountSkinTexture(acc.profile?.id, acc.username)
        UiDraw.drawPlayerFaceRounded(ctx, accSkin, avX, avY, avSize, avSize * 0.5f)

        // Username & badges
        val infoX = avX + avSize + 14f
        val displayName = acc.username.ifBlank { "(Unknown)" }
        UiDraw.drawText(
            ctx,
            text = UiDraw.ellipsize(displayName, rect.w - 300f, 20f, UiFontWeight.SEMIBOLD),
            x = infoX,
            y = rect.y + 14f,
            fontSizePx = 20f,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.98f),
            weight = UiFontWeight.SEMIBOLD,
        )

        // Service badge pill
        val svcLabel = serviceBadgeLabel(acc.service)
        val badgeW = UiDraw.measureText(svcLabel, 12.5f, UiFontWeight.BOLD) + 18f
        UiDraw.fillBox(
            ctx,
            x = infoX, y = rect.y + 42f, w = badgeW, h = 21f,
            color = TitleCard3DRenderer.withAlpha(svcColor, 0.22f),
            radius = 4f,
            borderColor = TitleCard3DRenderer.withAlpha(svcColor, 0.55f),
            borderWidth = 1f,
        )
        UiDraw.drawText(
            ctx,
            text = svcLabel,
            x = infoX + 9f,
            y = rect.y + 45f,
            fontSizePx = 12.5f,
            argb = TitleCard3DRenderer.withAlpha(svcColor, 1f),
            weight = UiFontWeight.BOLD,
        )

        if (isCurrent) {
            val activeX = infoX + badgeW + 10f
            UiDraw.fillBox(
                ctx,
                x = activeX, y = rect.y + 42f, w = 68f, h = 21f,
                color = TitleCard3DRenderer.withAlpha(0x10B981, 0.24f),
                radius = 4f,
            )
            UiDraw.drawText(
                ctx,
                text = "ACTIVE",
                x = activeX + 10f,
                y = rect.y + 45f,
                fontSizePx = 12f,
                argb = TitleCard3DRenderer.withAlpha(0x34D399, 1f),
                weight = UiFontWeight.BOLD,
            )
        }

        // Right-side action buttons: Favorite, Login, Delete
        val btnH = 38f
        val by = rect.y + (rect.h - btnH) * 0.5f
        val delRect = RectF(rect.x + rect.w - 14f - 38f, by, 38f, btnH)
        val loginRect = RectF(delRect.x - 8f - 82f, by, 82f, btnH)
        val favRect = RectF(loginRect.x - 8f - 38f, by, 38f, btnH)

        // Favorite star
        val favHover = listViewportRect.contains(vx, vy) && favRect.contains(vx, vy)
        UiDraw.fillBox(
            ctx, favRect.x, favRect.y, favRect.w, favRect.h,
            TitleCard3DRenderer.withAlpha(
                if (acc.favorite) 0xF59E0B else 0xFFFFFF,
                if (acc.favorite) 0.25f else if (favHover) 0.16f else 0.07f,
            ),
            radius = 5f,
        )
        TitleVectorIcons.draw(
            ctx, TitleVectorIcons.Icon.STAR,
            favRect.x + favRect.w * 0.5f, favRect.y + favRect.h * 0.5f, 18f,
            TitleCard3DRenderer.withAlpha(if (acc.favorite) 0xFBBF24 else 0xCBD5E1, 0.95f),
        )

        // Login button
        drawActionButton(ctx, loginRect, "Login", vx, vy, if (isCurrent) 0x10B981 else accentRgb(), outlineOnly = !isHover && !isSelected)

        // Delete trash
        val delHover = listViewportRect.contains(vx, vy) && delRect.contains(vx, vy)
        UiDraw.fillBox(
            ctx, delRect.x, delRect.y, delRect.w, delRect.h,
            TitleCard3DRenderer.withAlpha(0xEF4444, if (delHover) 0.85f else 0.18f),
            radius = 5f,
        )
        TitleVectorIcons.draw(
            ctx, TitleVectorIcons.Icon.TRASH,
            delRect.x + delRect.w * 0.5f, delRect.y + delRect.h * 0.5f, 17f,
            TitleCard3DRenderer.withAlpha(0xFFFFFF, if (delHover) 1f else 0.85f),
        )

        rowHits.add(AccountRowHit(index, rect, favRect, loginRect, delRect))
    }

    private fun renderLoginPanel(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        vx: Float,
        vy: Float,
    ) {
        drawPanelCard(ctx, x, y, w, h)

        // 3-tab bar: Offline | Microsoft | Cookie
        val pad = 20f
        val tabGap = 10f
        val tabW = (w - pad * 2f - tabGap * (LoginTab.entries.size - 1)) / LoginTab.entries.size
        val tabY = y + 18f
        val tabH = 44f
        for (i in LoginTab.entries.indices) {
            val tab = LoginTab.entries[i]
            val rect = RectF(x + pad + i * (tabW + tabGap), tabY, tabW, tabH)
            tabRects[i] = rect
            val selected = tab == activeTab
            val hover = rect.contains(vx, vy)
            val fill = when {
                selected -> TitleCard3DRenderer.withAlpha(tab.badgeColor, 0.28f)
                hover -> TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.10f)
                else -> TitleCard3DRenderer.withAlpha(0x000000, 0.35f)
            }
            val border = when {
                selected -> TitleCard3DRenderer.withAlpha(tab.badgeColor, 0.90f)
                else -> TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.10f)
            }
            UiDraw.fillBox(ctx, rect.x, rect.y, rect.w, rect.h, fill, radius = 6f, borderColor = border, borderWidth = 1.4f)
            val tw = UiDraw.measureText(tab.label, 17f, if (selected) UiFontWeight.SEMIBOLD else UiFontWeight.MEDIUM)
            UiDraw.drawText(
                ctx, tab.label,
                rect.x + (rect.w - tw) * 0.5f,
                rect.y + 11f,
                17f,
                TitleCard3DRenderer.withAlpha(if (selected) 0xFFFFFF else 0xCBD5E1, 0.96f),
                if (selected) UiFontWeight.SEMIBOLD else UiFontWeight.MEDIUM,
            )
        }

        val innerX = x + pad
        val innerY = tabY + tabH + 22f
        val innerW = w - pad * 2f

        when (activeTab) {
            LoginTab.OFFLINE -> renderOfflineTab(ctx, innerX, innerY, innerW, vx, vy)
            LoginTab.MICROSOFT -> renderMicrosoftTab(ctx, innerX, innerY, innerW, vx, vy)
            LoginTab.COOKIE -> renderCookieTab(ctx, innerX, innerY, innerW, vx, vy)
        }
    }

    private fun renderOfflineTab(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, vx: Float, vy: Float) {
        UiDraw.drawText(ctx, "Offline / Cracked Login", x, y, 22f, TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.96f), UiFontWeight.SEMIBOLD)
        UiDraw.drawText(
            ctx,
            "Sign in with any username (1–16 chars). No password or authentication server required.",
            x, y + 32f, 15f,
            TitleCard3DRenderer.withAlpha(0x94A3B8, 0.88f),
            UiFontWeight.REGULAR,
        )

        var cy = y + 72f
        UiDraw.drawText(ctx, "USERNAME", x, cy, 13f, TitleCard3DRenderer.withAlpha(0xCBD5E1, 0.78f), UiFontWeight.BOLD)
        cy += 22f
        val randW = 112f
        offlineFieldRect = RectF(x, cy, w - randW - 10f, 48f)
        offlineRandomRect = RectF(offlineFieldRect.x + offlineFieldRect.w + 10f, cy, randW, 48f)
        drawTextField(ctx, offlineFieldRect, offlineNameState, "Enter username...")
        drawActionButton(ctx, offlineRandomRect, "Random", vx, vy, 0x94A3B8, outlineOnly = true)

        cy += 64f
        offlineOnlineToggleRect = RectF(x, cy, 290f, 38f)
        val toggleHover = offlineOnlineToggleRect.contains(vx, vy)
        UiDraw.fillBox(
            ctx, offlineOnlineToggleRect.x, offlineOnlineToggleRect.y, offlineOnlineToggleRect.w, offlineOnlineToggleRect.h,
            TitleCard3DRenderer.withAlpha(if (offlineUseOnlineUuid) accentRgb() else 0x000000, if (offlineUseOnlineUuid) 0.25f else 0.35f),
            radius = 5f,
            borderColor = TitleCard3DRenderer.withAlpha(if (offlineUseOnlineUuid) accentRgb() else 0xFFFFFF, if (toggleHover) 0.65f else 0.2f),
            borderWidth = 1.2f,
        )
        UiDraw.fillBox(
            ctx, x + 12f, cy + 10f, 18f, 18f,
            TitleCard3DRenderer.withAlpha(if (offlineUseOnlineUuid) accentRgb() else 0xFFFFFF, if (offlineUseOnlineUuid) 1f else 0.2f),
            radius = 4f,
        )
        UiDraw.drawText(ctx, "Resolve Online UUID & Skin", x + 40f, cy + 9f, 15.5f, TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.92f), UiFontWeight.MEDIUM)

        cy += 58f
        val btnW = (w - 14f) * 0.5f
        offlineLoginBtnRect = RectF(x, cy, btnW, 48f)
        offlineAddBtnRect = RectF(x + btnW + 14f, cy, btnW, 48f)
        drawActionButton(ctx, offlineLoginBtnRect, "Login Now", vx, vy, accentRgb(), outlineOnly = false)
        drawActionButton(ctx, offlineAddBtnRect, "Add to List", vx, vy, 0x94A3B8, outlineOnly = true)
    }

    private fun renderMicrosoftTab(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, vx: Float, vy: Float) {
        var cy = y

        // Section 1: Device Code Flow (Recommended)
        UiDraw.drawText(ctx, "1. Device Code Login (Recommended • Supports 2FA)", x, cy, 17f, TitleCard3DRenderer.withAlpha(0x38BDF8, 0.98f), UiFontWeight.SEMIBOLD)
        cy += 28f
        val url = deviceCodeUrl
        msDeviceStartRect = RectF(x, cy, if (url != null) w * 0.52f else w, 44f)
        drawActionButton(
            ctx, msDeviceStartRect,
            if (url != null) "Waiting for Browser..." else "Start Microsoft Device Code",
            vx, vy, COLOR_MICROSOFT, outlineOnly = false,
        )
        if (url != null) {
            val remW = w - msDeviceStartRect.w - 10f
            val half = (remW - 8f) * 0.5f
            msDeviceOpenRect = RectF(msDeviceStartRect.x + msDeviceStartRect.w + 10f, cy, half, 44f)
            msDeviceCopyRect = RectF(msDeviceOpenRect.x + half + 8f, cy, half, 44f)
            drawActionButton(ctx, msDeviceOpenRect, "Open", vx, vy, 0x10B981, outlineOnly = false)
            drawActionButton(ctx, msDeviceCopyRect, "Copy", vx, vy, 0x94A3B8, outlineOnly = true)
            cy += 50f
            UiDraw.drawText(ctx, UiDraw.ellipsize(url, w, 13.5f, UiFontWeight.REGULAR), x, cy, 13.5f, TitleCard3DRenderer.withAlpha(0x7DD3FC, 0.9f), UiFontWeight.REGULAR)
            cy += 24f
        } else {
            msDeviceOpenRect = RectF(0f, 0f, 0f, 0f)
            msDeviceCopyRect = RectF(0f, 0f, 0f, 0f)
            cy += 56f
        }

        // Divider
        UiDraw.fillBox(ctx, x, cy, w, 1f, TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.12f), radius = 0f)
        cy += 16f

        // Section 2: Refresh Token / Session Token
        UiDraw.drawText(ctx, "2. Refresh Token (M.C...) or Minecraft JWT", x, cy, 17f, TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.94f), UiFontWeight.SEMIBOLD)
        cy += 28f
        val pasteW = 92f
        msTokenFieldRect = RectF(x, cy, w - pasteW - 10f, 44f)
        msTokenPasteRect = RectF(msTokenFieldRect.x + msTokenFieldRect.w + 10f, cy, pasteW, 44f)
        drawTextField(ctx, msTokenFieldRect, tokenState, "M.C... or eyJ...")
        drawActionButton(ctx, msTokenPasteRect, "Paste", vx, vy, 0x38BDF8, outlineOnly = true)
        cy += 54f
        val tokBtnW = (w - 12f) * 0.5f
        msTokenAddLoginRect = RectF(x, cy, tokBtnW, 42f)
        msTokenLoginOnlyRect = RectF(x + tokBtnW + 12f, cy, tokBtnW, 42f)
        drawActionButton(ctx, msTokenAddLoginRect, "Add & Login", vx, vy, COLOR_MICROSOFT, outlineOnly = false)
        drawActionButton(ctx, msTokenLoginOnlyRect, "Login Only", vx, vy, 0x94A3B8, outlineOnly = true)
        cy += 58f

        // Divider
        UiDraw.fillBox(ctx, x, cy, w, 1f, TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.12f), radius = 0f)
        cy += 16f

        // Section 3: Email & Password (No 2FA)
        UiDraw.drawText(ctx, "3. Email & Password (No 2FA Only)", x, cy, 17f, TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.94f), UiFontWeight.SEMIBOLD)
        cy += 28f
        msEmailFieldRect = RectF(x, cy, w, 42f)
        drawTextField(ctx, msEmailFieldRect, msEmailState, "Microsoft email...")
        cy += 50f
        msPassFieldRect = RectF(x, cy, w, 42f)
        drawTextField(ctx, msPassFieldRect, msPasswordState, "Password...", maskPassword = true)
        cy += 52f
        msCredsSignInRect = RectF(x, cy, w, 42f)
        drawActionButton(ctx, msCredsSignInRect, "Sign In with Microsoft", vx, vy, accentRgb(), outlineOnly = true)
    }

    private fun renderCookieTab(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, vx: Float, vy: Float) {
        UiDraw.drawText(ctx, "Microsoft Cookie Login", x, y, 22f, TitleCard3DRenderer.withAlpha(0xFBBF24, 0.98f), UiFontWeight.SEMIBOLD)
        UiDraw.drawText(
            ctx,
            "Supports Netscape cookies.txt, JSON cookie array, or raw HTTP Cookie header.",
            x, y + 32f, 15f,
            TitleCard3DRenderer.withAlpha(0x94A3B8, 0.90f),
            UiFontWeight.REGULAR,
        )
        UiDraw.drawText(
            ctx,
            "Uses Xbox Live SISU → XSTS → Minecraft Services to authenticate securely.",
            x, y + 54f, 14f,
            TitleCard3DRenderer.withAlpha(0xCBD5E1, 0.65f),
            UiFontWeight.REGULAR,
        )

        var cy = y + 92f
        UiDraw.drawText(ctx, "COOKIE PAYLOAD", x, cy, 13f, TitleCard3DRenderer.withAlpha(0xCBD5E1, 0.78f), UiFontWeight.BOLD)
        cy += 22f
        cookieFieldRect = RectF(x, cy, w, 58f)
        drawTextField(ctx, cookieFieldRect, cookieInputState, "Click Paste Clipboard or type name=value; ...")

        cy += 72f
        val utilW = (w - 12f) * 0.5f
        cookiePasteRect = RectF(x, cy, utilW, 44f)
        cookieClearRect = RectF(x + utilW + 12f, cy, utilW, 44f)
        drawActionButton(ctx, cookiePasteRect, "Paste Clipboard", vx, vy, COLOR_COOKIE, outlineOnly = false)
        drawActionButton(ctx, cookieClearRect, "Clear", vx, vy, 0x94A3B8, outlineOnly = true)

        cy += 60f
        if (rawCookieBuffer.isNotBlank()) {
            val info = "Ready: ${describeCookiePayload(rawCookieBuffer)} (${rawCookieBuffer.length} chars)"
            UiDraw.fillBox(
                ctx, x, cy, w, 38f,
                TitleCard3DRenderer.withAlpha(COLOR_COOKIE, 0.14f),
                radius = 5f,
                borderColor = TitleCard3DRenderer.withAlpha(COLOR_COOKIE, 0.45f),
                borderWidth = 1f,
            )
            UiDraw.drawText(ctx, info, x + 14f, cy + 9f, 14.5f, TitleCard3DRenderer.withAlpha(0xFDE68A, 0.96f), UiFontWeight.MEDIUM)
            cy += 52f
        } else {
            cy += 10f
        }

        val btnW = (w - 12f) * 0.5f
        cookieAddLoginRect = RectF(x, cy, btnW, 48f)
        cookieAddOnlyRect = RectF(x + btnW + 12f, cy, btnW, 48f)
        drawActionButton(ctx, cookieAddLoginRect, "Add & Login", vx, vy, accentRgb(), outlineOnly = false)
        drawActionButton(ctx, cookieAddOnlyRect, "Add Only", vx, vy, COLOR_COOKIE, outlineOnly = true)
    }

    private fun renderStatusBar(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, h: Float) {
        UiDraw.fillBox(
            ctx, x, y, w, h,
            TitleCard3DRenderer.withAlpha(0x090D16, 0.78f),
            radius = 6f,
            borderColor = TitleCard3DRenderer.withAlpha(statusColorRgb, if (busy) 0.78f else 0.35f),
            borderWidth = 1.3f,
        )

        val pulse = if (busy) (0.55f + 0.45f * abs(sin(Util.getMillis() * 0.006))) .toFloat() else 1f
        UiDraw.fillBox(
            ctx, x + 20f, y + (h - 10f) * 0.5f, 10f, 10f,
            TitleCard3DRenderer.withAlpha(statusColorRgb, pulse),
            radius = 5f,
        )
        UiDraw.drawText(
            ctx,
            text = UiDraw.ellipsize(statusMessage, w - 190f, 16.5f, UiFontWeight.MEDIUM),
            x = x + 42f,
            y = y + (h - 20f) * 0.5f,
            fontSizePx = 16.5f,
            argb = TitleCard3DRenderer.withAlpha(0xF1F5F9, 0.96f),
            weight = UiFontWeight.MEDIUM,
        )
        UiDraw.drawText(
            ctx,
            text = "ESC • Back",
            x = x + w - 110f,
            y = y + (h - 17f) * 0.5f,
            fontSizePx = 14.5f,
            argb = TitleCard3DRenderer.withAlpha(0x94A3B8, 0.8f),
            weight = UiFontWeight.REGULAR,
        )
    }

    private fun drawPanelCard(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, h: Float) {
        UiDraw.fillBox(
            ctx, x, y, w, h,
            TitleCard3DRenderer.withAlpha(0x080C15, 0.74f),
            radius = 8f,
            borderColor = TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.13f),
            borderWidth = 1.3f,
            shadowColor = TitleCard3DRenderer.withAlpha(0x000000, 0.42f),
            shadowBlur = 18f,
        )
    }

    private fun drawTextField(
        ctx: GuiGraphicsExtractor,
        rect: RectF,
        state: UiTextEditState,
        placeholder: String,
        maskPassword: Boolean = false,
    ) {
        val focused = state.focused
        UiDraw.fillBox(
            ctx, rect.x, rect.y, rect.w, rect.h,
            TitleCard3DRenderer.withAlpha(0x000000, if (focused) 0.62f else 0.45f),
            radius = 6f,
            borderColor = TitleCard3DRenderer.withAlpha(if (focused) accentRgb() else 0xFFFFFF, if (focused) 0.90f else 0.16f),
            borderWidth = if (focused) 1.6f else 1.2f,
        )
        if (maskPassword && state.text.isNotEmpty()) {
            val masked = "•".repeat(state.text.length)
            UiDraw.drawText(
                ctx, masked, rect.x + 12f, rect.y + (rect.h - 19f) * 0.5f,
                16.5f, TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.96f), UiFontWeight.REGULAR,
            )
            return
        }
        UiDraw.drawTextFieldContent(
            ctx = ctx,
            state = state,
            x = rect.x + 6f,
            y = rect.y,
            w = rect.w - 12f,
            h = rect.h,
            fontSizePx = 16f,
            textColor = TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.96f),
            placeholder = placeholder,
            placeholderColor = TitleCard3DRenderer.withAlpha(0x94A3B8, 0.72f),
            weight = UiFontWeight.REGULAR,
            paddingX = 8f,
        )
    }

    private fun drawActionButton(
        ctx: GuiGraphicsExtractor,
        rect: RectF,
        label: String,
        vx: Float,
        vy: Float,
        colorRgb: Int,
        outlineOnly: Boolean,
    ) {
        val hover = rect.contains(vx, vy)
        val fillAlpha = when {
            outlineOnly && hover -> 0.28f
            outlineOnly -> 0.10f
            hover -> 0.98f
            else -> 0.84f
        }
        UiDraw.fillBox(
            ctx, rect.x, rect.y, rect.w, rect.h,
            TitleCard3DRenderer.withAlpha(colorRgb, fillAlpha),
            radius = 6f,
            borderColor = TitleCard3DRenderer.withAlpha(colorRgb, if (hover) 0.95f else if (outlineOnly) 0.55f else 0.70f),
            borderWidth = 1.2f,
        )
        val tw = UiDraw.measureText(label, 15.5f, UiFontWeight.SEMIBOLD)
        UiDraw.drawText(
            ctx,
            text = label,
            x = rect.x + (rect.w - tw) * 0.5f,
            y = rect.y + (rect.h - 19f) * 0.5f,
            fontSizePx = 15.5f,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.98f),
            weight = UiFontWeight.SEMIBOLD,
        )
    }

    // =========================================================================
    // INPUT EVENTS
    // =========================================================================

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        updateVirtualMetrics()
        val vx = toVirtualX(event.x())
        val vy = toVirtualY(event.y())
        val isLeft = event.button() == InputConstants.MOUSE_BUTTON_LEFT

        if (isLeft && handleHeaderClick(vx, vy)) {
            return true
        }
        if (!isLeft) return super.mouseClicked(event, doubleClick)

        // Top controls
        if (backBtnRect.contains(vx, vy)) {
            onClose()
            return true
        }
        if (restoreBtnRect.contains(vx, vy)) {
            AccountManager.restoreInitial()
            return true
        }
        if (randomQuickBtnRect.contains(vx, vy)) {
            val rnd = generateRandomUsername()
            offlineNameState.setTextExternal(rnd)
            triggerOfflineLogin(addToList = false)
            return true
        }

        // Saved accounts list interactions
        if (listViewportRect.contains(vx, vy)) {
            for (hit in rowHits) {
                if (hit.favRect.contains(vx, vy)) {
                    toggleFavorite(hit.index)
                    return true
                }
                if (hit.loginRect.contains(vx, vy)) {
                    loginSavedAccount(hit.index)
                    return true
                }
                if (hit.deleteRect.contains(vx, vy)) {
                    removeSavedAccount(hit.index)
                    return true
                }
                if (hit.rowRect.contains(vx, vy)) {
                    val now = Util.getMillis()
                    if (doubleClick || (lastClickedRow == hit.index && now - lastClickedRowAtMs < 380L)) {
                        loginSavedAccount(hit.index)
                    } else {
                        selectedIndex = hit.index
                    }
                    lastClickedRow = hit.index
                    lastClickedRowAtMs = now
                    focusOnly(null)
                    return true
                }
            }
        }

        // Login panel tabs
        for (i in LoginTab.entries.indices) {
            if (tabRects[i].contains(vx, vy)) {
                activeTab = LoginTab.entries[i]
                focusOnly(null)
                return true
            }
        }

        // Active tab widgets
        when (activeTab) {
            LoginTab.OFFLINE -> {
                if (offlineFieldRect.contains(vx, vy)) {
                    focusOnly(offlineNameState)
                    offlineNameState.onMouseDown(vx - offlineFieldRect.x - 14f, 16f, UiFontWeight.REGULAR)
                    return true
                }
                if (offlineRandomRect.contains(vx, vy)) {
                    offlineNameState.setTextExternal(generateRandomUsername())
                    return true
                }
                if (offlineOnlineToggleRect.contains(vx, vy)) {
                    offlineUseOnlineUuid = !offlineUseOnlineUuid
                    return true
                }
                if (offlineLoginBtnRect.contains(vx, vy)) {
                    triggerOfflineLogin(addToList = false)
                    return true
                }
                if (offlineAddBtnRect.contains(vx, vy)) {
                    triggerOfflineAddOnly()
                    return true
                }
            }

            LoginTab.MICROSOFT -> {
                if (msDeviceStartRect.contains(vx, vy)) {
                    triggerMicrosoftDeviceCode()
                    return true
                }
                val url = deviceCodeUrl
                if (url != null && msDeviceOpenRect.contains(vx, vy)) {
                    runCatching { Blaze3D.openUri(URI(url)) }
                    showToast("Opened Microsoft login")
                    return true
                }
                if (url != null && msDeviceCopyRect.contains(vx, vy)) {
                    mc.keyboardHandler.clipboard = url
                    showToast("Copied device code URL")
                    return true
                }
                if (msTokenFieldRect.contains(vx, vy)) {
                    focusOnly(tokenState)
                    tokenState.onMouseDown(vx - msTokenFieldRect.x - 14f, 16f, UiFontWeight.REGULAR)
                    return true
                }
                if (msTokenPasteRect.contains(vx, vy)) {
                    val clip = mc.keyboardHandler.clipboard.orEmpty().trim()
                    if (clip.isNotEmpty()) {
                        tokenState.setTextExternal(clip)
                        showToast("Token pasted")
                    }
                    return true
                }
                if (msTokenAddLoginRect.contains(vx, vy)) {
                    triggerSessionLogin(addToList = true)
                    return true
                }
                if (msTokenLoginOnlyRect.contains(vx, vy)) {
                    triggerSessionLogin(addToList = false)
                    return true
                }
                if (msEmailFieldRect.contains(vx, vy)) {
                    focusOnly(msEmailState)
                    msEmailState.onMouseDown(vx - msEmailFieldRect.x - 14f, 16f, UiFontWeight.REGULAR)
                    return true
                }
                if (msPassFieldRect.contains(vx, vy)) {
                    focusOnly(msPasswordState)
                    msPasswordState.onMouseDown(vx - msPassFieldRect.x - 14f, 16f, UiFontWeight.REGULAR)
                    return true
                }
                if (msCredsSignInRect.contains(vx, vy)) {
                    triggerMicrosoftCredsLogin()
                    return true
                }
            }

            LoginTab.COOKIE -> {
                if (cookieFieldRect.contains(vx, vy)) {
                    focusOnly(cookieInputState)
                    cookieInputState.onMouseDown(vx - cookieFieldRect.x - 14f, 16f, UiFontWeight.REGULAR)
                    return true
                }
                if (cookiePasteRect.contains(vx, vy)) {
                    pasteCookiesFromClipboard()
                    return true
                }
                if (cookieClearRect.contains(vx, vy)) {
                    rawCookieBuffer = ""
                    cookieInputState.setTextExternal("")
                    setStatus("Cookie buffer cleared.", 0x94A3B8)
                    return true
                }
                if (cookieAddLoginRect.contains(vx, vy)) {
                    triggerCookieLogin(loginAfter = true)
                    return true
                }
                if (cookieAddOnlyRect.contains(vx, vy)) {
                    triggerCookieLogin(loginAfter = false)
                    return true
                }
            }
        }

        focusOnly(null)
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        for (s in allTextStates()) s.onMouseUp()
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        updateVirtualMetrics()
        val vx = toVirtualX(mouseX)
        val vy = toVirtualY(mouseY)
        if (listViewportRect.contains(vx, vy) && maxListScrollY > 0f) {
            listScrollY = (listScrollY - verticalAmount.toFloat() * 48f).coerceIn(0f, maxListScrollY)
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            if (activeTextState() != null) {
                focusOnly(null)
            } else {
                onClose()
            }
            return true
        }

        // Intercept Ctrl+V on Cookie tab so multiline Netscape cookies.txt keeps newlines & tabs intact!
        val active = activeTextState()
        if (active === cookieInputState &&
            event.key() == InputConstants.KEY_V &&
            event.hasControlDownWithQuirk()
        ) {
            pasteCookiesFromClipboard()
            return true
        }

        if (active != null && active.keyPressed(event)) {
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val active = activeTextState()
        if (active != null && active.charTyped(event)) {
            return true
        }
        return super.charTyped(event)
    }

    override fun preeditUpdated(event: PreeditEvent?): Boolean {
        val active = activeTextState()
        if (active != null && active.preeditUpdated(event)) {
            return true
        }
        return super.preeditUpdated(event)
    }

    override fun onAccountCardClick() {
        // Already inside Alt Manager; refresh toast gently
        showToast("Already in Alt Manager")
    }

    private fun serviceColor(service: AccountService): Int = when (service) {
        AccountService.MICROSOFT -> COLOR_MICROSOFT
        AccountService.COOKIE -> COLOR_COOKIE
        AccountService.SESSION -> 0x10B981
        AccountService.THEALTENING -> 0xA855F7
        AccountService.CRACKED -> 0x94A3B8
    }

    private fun serviceBadgeLabel(service: AccountService): String = when (service) {
        AccountService.MICROSOFT -> "MICROSOFT"
        AccountService.COOKIE -> "COOKIE"
        AccountService.SESSION -> "SESSION"
        AccountService.THEALTENING -> "ALTENING"
        AccountService.CRACKED -> "OFFLINE"
    }

    companion object {
        private const val COLOR_MICROSOFT = 0x38BDF8
        private const val COLOR_COOKIE = 0xF59E0B
        private const val COLOR_SUCCESS = 0x34D399
        private const val COLOR_ERROR = 0xF87171
    }
}
