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

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.platform.NativeImage
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiTextEditState
import net.ccbluex.liquidbounce.utils.client.openVfpProtocolSelection
import net.ccbluex.liquidbounce.utils.client.protocolVersion
import net.ccbluex.liquidbounce.utils.client.usesViaFabricPlus
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ConnectScreen
import net.minecraft.client.gui.screens.DirectJoinServerScreen
import net.minecraft.client.gui.screens.ManageServerScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.multiplayer.ServerData
import net.minecraft.client.multiplayer.ServerList
import net.minecraft.client.multiplayer.ServerStatusPinger
import net.minecraft.client.multiplayer.resolver.ServerAddress
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.network.EventLoopGroupHolder
import net.minecraft.util.Util
import java.util.Arrays
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Reusable, 100% native live multiplayer Server Browser component shared by:
 * - [LiquidBounceTitleScreen] (embedded directly on the right side in 3D Card Mode!)
 * - [LiquidBounceMultiplayerScreen] (full-screen reproduction of Web LiquidBounce's `Multiplayer.svelte`)
 *
 * Handles `ServerList`, asynchronous `ServerStatusPinger`, cached `DynamicTexture` favicons,
 * live search filtering, "Online only" filter toggle, smooth kinetic scrolling,
 * Play / Edit / Remove / Add / Direct Connect / Refresh, and double-click to join.
 */
class NativeServerBrowser(
    private val hostScreen: Screen,
    private val compactMode: Boolean,
    private val onOpenFullScreen: (() -> Unit)? = null,
    private val onToast: ((String) -> Unit)? = null,
) {
    private val mc: Minecraft
        get() = Minecraft.getInstance()

    private val pinger = ServerStatusPinger()
    private var serverList: ServerList = ServerList(mc)
    private val pingExecutor = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "LB-ServerPinger").apply { isDaemon = true }
    }

    private data class IconEntry(
        val id: Identifier,
        val bytesHash: Int,
        val bytesCopy: ByteArray,
    )

    private val iconCache = HashMap<String, IconEntry>()
    private var nextIconSerial = 0

    // Interactive state
    val searchState = UiTextEditState(initialText = "")
    var onlineOnly: Boolean = false
        private set

    private var selectedIndex: Int = -1
    private var lastClickIndex: Int = -1
    private var lastClickTimeMs: Long = 0L

    private var scrollY: Float = 0f
    private var targetScrollY: Float = 0f
    private var maxScrollY: Float = 0f

    private var rowHoverAnim = HashMap<Int, Float>()
    private var onlineSwitchAnim: Float = 0f
    private var actionHover = FloatArray(5) // Add, Direct, Refresh, Via, Expand/Back
    private var listLoadedAtMs: Long = Util.getMillis()

    // Cached local hit-rects (in panel-local coordinates 0..panelW, 0..panelH)
    private data class Rect(val x: Float, val y: Float, val w: Float, val h: Float) {
        fun contains(px: Float, py: Float): Boolean = px >= x && px <= x + w && py >= y && py <= y + h
    }

    private data class RowHit(
        val listIdx: Int,
        val data: ServerData,
        val rowRect: Rect,
        val playRect: Rect,
        val editRect: Rect,
        val removeRect: Rect,
    )

    private var searchRect = Rect(0f, 0f, 0f, 0f)
    private var onlineToggleRect = Rect(0f, 0f, 0f, 0f)
    private var listViewportRect = Rect(0f, 0f, 0f, 0f)
    private var actionRects = Array(5) { Rect(0f, 0f, 0f, 0f) }
    private val visibleRowHits = ArrayList<RowHit>()

    private var editingServer: ServerData? = null
    private var editingIndex: Int = -1
    private var pendingDirectServer: ServerData? = null

    init {
        reloadAndPing()
    }

    fun reloadAndPing() {
        pinger.removeAll()
        serverList = ServerList(mc).apply { load() }
        listLoadedAtMs = Util.getMillis()
        selectedIndex = -1
        scrollY = 0f
        targetScrollY = 0f
        rowHoverAnim.clear()

        for (i in 0 until serverList.size()) {
            val data = serverList.get(i)
            pingServerAsync(data)
        }
    }

    private fun pingServerAsync(data: ServerData) {
        data.setState(ServerData.State.PINGING)
        data.motd = Component.literal("Pinging...")
        data.status = Component.empty()
        data.ping = -1L

        pingExecutor.submit {
            try {
                pinger.pingServer(
                    data,
                    { mc.execute { serverList.save() } },
                    { /* pong handled by ServerData state */ },
                    EventLoopGroupHolder.remote(mc.options.useNativeTransport()),
                )
            } catch (_: Throwable) {
                data.setState(ServerData.State.UNREACHABLE)
                data.motd = Component.literal("Can't connect to server")
            }
        }
    }

    fun tick() {
        pinger.tick()
    }

    fun dispose() {
        pinger.removeAll()
        pingExecutor.shutdownNow()
        val texMgr = mc.textureManager
        for (entry in iconCache.values) {
            runCatching { texMgr.release(entry.id) }
        }
        iconCache.clear()
    }

    private fun filteredServers(): List<Pair<Int, ServerData>> {
        val query = searchState.text.trim().lowercase()
        val out = ArrayList<Pair<Int, ServerData>>(serverList.size())
        for (i in 0 until serverList.size()) {
            val data = serverList.get(i)
            if (onlineOnly && data.state() != ServerData.State.SUCCESSFUL) {
                continue
            }
            if (query.isNotEmpty()) {
                val matchName = data.name.lowercase().contains(query)
                val matchIp = data.ip.lowercase().contains(query)
                if (!matchName && !matchIp) continue
            }
            out.add(i to data)
        }
        return out
    }

    fun joinServer(data: ServerData) {
        pinger.removeAll()
        val address = ServerAddress.parseString(data.ip)
        ConnectScreen.startConnecting(hostScreen, mc, address, data, false, null)
    }

    fun openAddServer() {
        val fresh = ServerData("Minecraft Server", "", ServerData.Type.OTHER)
        editingServer = fresh
        editingIndex = -1
        mc.gui.setScreen(
            ManageServerScreen(
                hostScreen,
                Component.literal("Add Server"),
                { confirmed ->
                    if (confirmed) {
                        val target = editingServer
                        if (target != null && target.ip.isNotBlank()) {
                            serverList.add(target, false)
                            serverList.save()
                            pingServerAsync(target)
                            onToast?.invoke("Added ${target.name}")
                        }
                    }
                    mc.gui.setScreen(hostScreen)
                },
                fresh,
            )
        )
    }

    fun openEditServer(index: Int, existing: ServerData) {
        val copy = ServerData(existing.name, existing.ip, ServerData.Type.OTHER)
        copy.copyFrom(existing)
        editingServer = copy
        editingIndex = index
        mc.gui.setScreen(
            ManageServerScreen(
                hostScreen,
                Component.literal("Edit Server"),
                { confirmed ->
                    if (confirmed) {
                        val updated = editingServer
                        if (updated != null && editingIndex in 0 until serverList.size()) {
                            serverList.replace(editingIndex, updated)
                            serverList.save()
                            pingServerAsync(updated)
                            onToast?.invoke("Updated ${updated.name}")
                        }
                    }
                    mc.gui.setScreen(hostScreen)
                },
                copy,
            )
        )
    }

    fun openDirectConnect() {
        val direct = ServerData("Direct Connect", "", ServerData.Type.OTHER)
        pendingDirectServer = direct
        mc.gui.setScreen(
            DirectJoinServerScreen(
                hostScreen,
                { confirmed ->
                    val target = pendingDirectServer
                    if (confirmed && target != null && target.ip.isNotBlank()) {
                        joinServer(target)
                    } else {
                        mc.gui.setScreen(hostScreen)
                    }
                },
                direct,
            )
        )
    }

    fun removeServer(data: ServerData) {
        serverList.remove(data)
        serverList.save()
        selectedIndex = -1
        onToast?.invoke("Removed ${data.name}")
    }

    /**
     * Renders the complete interactive Server Browser in panel-local coordinates `(0..w, 0..h)`.
     * Works identically inside a flat full-screen Multiplayer screen OR inside a 3D-tilted right-side panel!
     */
    fun render(
        ctx: GuiGraphicsExtractor,
        w: Float,
        h: Float,
        localMouseX: Float,
        localMouseY: Float,
        dt: Float,
        alpha: Float = 1f,
        drawPanelBackground: Boolean = true,
        footerBackAction: Boolean = false,
    ) {
        val accentRgb = ModuleTitleScreen.accentColor.argb and 0x00FFFFFF
        val accentFull = TitleCard3DRenderer.withAlpha(accentRgb, alpha)
        val pad = if (compactMode) 22f else 28f

        // Smooth scroll interpolation
        scrollY += (targetScrollY - scrollY) * (dt * 14f).coerceIn(0f, 1f)
        onlineSwitchAnim = LiquidBounceMenuScreen.moveTowards(
            onlineSwitchAnim,
            if (onlineOnly) 1f else 0f,
            dt * 10f,
        )

        if (drawPanelBackground) {
            UiDraw.fillBox(
                ctx,
                x = 0f, y = 0f, w = w, h = h,
                color = TitleCard3DRenderer.withAlpha(0x000000, 0.68f * alpha),
                radius = 6f,
                borderColor = TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.14f * alpha),
                borderWidth = 1.2f,
            )
        }

        // ---- 1) Top Header + Option Bar (Search + Online Only switch) ----
        var cursorY = pad
        if (compactMode) {
            UiDraw.drawText(
                ctx,
                text = "MULTIPLAYER SERVERS",
                x = pad,
                y = cursorY,
                fontSizePx = 22f,
                argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
                weight = UiFontWeight.BOLD,
            )
            val countBadge = "${serverList.size()} servers"
            val badgeW = UiDraw.measureText(countBadge, 14f, UiFontWeight.MEDIUM) + 20f
            UiDraw.fillBox(
                ctx,
                x = w - pad - badgeW, y = cursorY + 1f, w = badgeW, h = 26f,
                color = TitleCard3DRenderer.withAlpha(accentRgb, 0.28f * alpha),
                radius = 13f,
                borderColor = TitleCard3DRenderer.withAlpha(accentRgb, 0.65f * alpha),
                borderWidth = 1f,
            )
            UiDraw.drawText(
                ctx,
                text = countBadge,
                x = w - pad - badgeW + 10f,
                y = cursorY + 6f,
                fontSizePx = 14f,
                argb = TitleCard3DRenderer.withAlpha(0xE8F1FF, alpha),
                weight = UiFontWeight.MEDIUM,
            )
            cursorY += 38f
        }

        val barH = if (compactMode) 44f else 54f
        val toggleW = if (compactMode) 172f else 196f
        val searchW = (w - pad * 2f - toggleW - 14f).coerceAtLeast(120f)
        searchRect = Rect(pad, cursorY, searchW, barH)
        onlineToggleRect = Rect(pad + searchW + 14f, cursorY, toggleW, barH)

        // Search input box
        val searchFocused = searchState.focused
        UiDraw.fillBox(
            ctx,
            x = searchRect.x, y = searchRect.y, w = searchRect.w, h = searchRect.h,
            color = TitleCard3DRenderer.withAlpha(0x000000, if (searchFocused) 0.72f * alpha else 0.48f * alpha),
            radius = 5f,
            borderColor = if (searchFocused) accentFull else TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.16f * alpha),
            borderWidth = if (searchFocused) 1.8f else 1.1f,
        )
        TitleVectorIcons.draw(
            ctx,
            TitleVectorIcons.Icon.SEARCH,
            searchRect.x + 22f,
            searchRect.y + barH * 0.5f,
            18f,
            TitleCard3DRenderer.withAlpha(if (searchFocused) accentRgb else 0xC8D0DF, alpha),
        )
        UiDraw.drawTextFieldContent(
            ctx = ctx,
            state = searchState,
            x = searchRect.x + 38f,
            y = searchRect.y,
            w = searchRect.w - 44f,
            h = barH,
            fontSizePx = if (compactMode) 17f else 19f,
            textColor = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
            placeholder = "Search servers by name or IP...",
            placeholderColor = TitleCard3DRenderer.withAlpha(0xA6B0C2, alpha),
            weight = UiFontWeight.REGULAR,
            paddingX = 6f,
        )

        // "Online only" switch pill (matching Multiplayer.svelte)
        val toggleHovered = onlineToggleRect.contains(localMouseX, localMouseY)
        UiDraw.fillBox(
            ctx,
            x = onlineToggleRect.x, y = onlineToggleRect.y, w = onlineToggleRect.w, h = onlineToggleRect.h,
            color = TitleCard3DRenderer.withAlpha(0x000000, if (toggleHovered) 0.62f * alpha else 0.48f * alpha),
            radius = 5f,
            borderColor = TitleCard3DRenderer.withAlpha(
                if (onlineOnly) accentRgb else 0xFFFFFF,
                if (onlineOnly) 0.75f * alpha else 0.14f * alpha,
            ),
            borderWidth = 1.2f,
        )
        val swW = 36f
        val swH = 20f
        val swX = onlineToggleRect.x + 14f
        val swY = onlineToggleRect.y + (barH - swH) * 0.5f
        val swTrackColor = TitleCard3DRenderer.lerpColor(
            TitleCard3DRenderer.withAlpha(0x555E70, 0.85f * alpha),
            accentFull,
            onlineSwitchAnim,
        )
        UiDraw.fillBox(ctx, swX, swY, swW, swH, swTrackColor, radius = swH * 0.5f)
        val knobX = swX + 3f + (swW - swH) * onlineSwitchAnim
        UiDraw.fillBox(
            ctx,
            knobX, swY + 3f, swH - 6f, swH - 6f,
            TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
            radius = (swH - 6f) * 0.5f,
        )
        UiDraw.drawText(
            ctx,
            text = "Online only",
            x = swX + swW + 12f,
            y = onlineToggleRect.y + (barH - UiDraw.lineHeight(16f, UiFontWeight.MEDIUM)) * 0.5f,
            fontSizePx = 16f,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
            weight = UiFontWeight.MEDIUM,
        )

        cursorY += barH + 16f

        // ---- 2) Scrollable Server List ----
        val footerH = if (compactMode) 48f else 58f
        val listBottomY = h - pad - footerH - 18f
        val listH = (listBottomY - cursorY).coerceAtLeast(80f)
        listViewportRect = Rect(pad, cursorY, w - pad * 2f, listH)

        // Inner list backdrop (matching MenuList.svelte 68% black container, cleanly separated from footer)
        UiDraw.fillBox(
            ctx,
            x = listViewportRect.x, y = listViewportRect.y,
            w = listViewportRect.w, h = listViewportRect.h,
            color = TitleCard3DRenderer.withAlpha(0x000000, if (compactMode) 0.42f * alpha else 0.58f * alpha),
            radius = 8f,
            borderColor = TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.08f * alpha),
            borderWidth = 1f,
        )

        val entries = filteredServers()
        val rowH = if (compactMode) 88f else 104f
        val rowGap = if (compactMode) 10f else 12f
        val innerPad = if (compactMode) 12f else 18f
        val totalContentH = if (entries.isEmpty()) 0f else entries.size * rowH + (entries.size - 1) * rowGap + innerPad * 2f
        maxScrollY = max(0f, totalContentH - listViewportRect.h)
        targetScrollY = targetScrollY.coerceIn(0f, maxScrollY)
        scrollY = scrollY.coerceIn(0f, maxScrollY)

        visibleRowHits.clear()
        val elapsedListSec = ((Util.getMillis() - listLoadedAtMs).coerceAtLeast(0L)) * 0.001f

        UiDraw.withCssScissor(
            ctx,
            listViewportRect.x,
            listViewportRect.y,
            listViewportRect.w,
            listViewportRect.h,
        ) {
            if (entries.isEmpty()) {
                val emptyMsg = if (serverList.size() == 0) {
                    "No servers yet — click Add or Direct to play!"
                } else {
                    "No matching servers found."
                }
                val emptyW = UiDraw.measureText(emptyMsg, 19f, UiFontWeight.MEDIUM)
                UiDraw.drawText(
                    ctx,
                    text = emptyMsg,
                    x = listViewportRect.x + (listViewportRect.w - emptyW) * 0.5f,
                    y = listViewportRect.y + listViewportRect.h * 0.46f,
                    fontSizePx = 19f,
                    argb = TitleCard3DRenderer.withAlpha(0xB8C2D4, alpha),
                    weight = UiFontWeight.MEDIUM,
                )
            } else {
                val itemW = listViewportRect.w - innerPad * 2f - if (maxScrollY > 1f) 10f else 0f
                entries.forEachIndexed { visibleIdx, (listIdx, data) ->
                    val stagger = LiquidBounceMenuScreen.easeOutCubic(
                        ((elapsedListSec - visibleIdx * 0.025f) / 0.20f).coerceIn(0f, 1f)
                    )
                    val slideX = (1f - stagger) * 32f
                    val ry = listViewportRect.y + innerPad + visibleIdx * (rowH + rowGap) - scrollY
                    if (ry + rowH < listViewportRect.y - 4f || ry > listViewportRect.y + listViewportRect.h + 4f) {
                        return@forEachIndexed
                    }

                    val rx = listViewportRect.x + innerPad + slideX
                    val rowRect = Rect(rx, ry, itemW, rowH)
                    val inViewport = listViewportRect.contains(localMouseX, localMouseY)
                    val hovered = inViewport && rowRect.contains(localMouseX, localMouseY)
                    val prevH = rowHoverAnim[listIdx] ?: 0f
                    val nextH = LiquidBounceMenuScreen.moveTowards(prevH, if (hovered) 1f else 0f, dt * 11f)
                    rowHoverAnim[listIdx] = nextH

                    val rowAlpha = alpha * stagger
                    val isSelected = selectedIndex == listIdx
                    val baseBg = if (isSelected) {
                        TitleCard3DRenderer.withAlpha(accentRgb, 0.34f * rowAlpha)
                    } else {
                        TitleCard3DRenderer.withAlpha(0x000000, 0.44f * rowAlpha)
                    }
                    val rowBg = TitleCard3DRenderer.lerpColor(
                        baseBg,
                        TitleCard3DRenderer.withAlpha(accentRgb, 0.92f * rowAlpha),
                        nextH,
                    )
                    UiDraw.fillBox(
                        ctx,
                        x = rx, y = ry, w = itemW, h = rowH,
                        color = rowBg,
                        radius = 5f,
                        borderColor = TitleCard3DRenderer.withAlpha(
                            if (isSelected || hovered) 0xFFFFFF else 0xFFFFFF,
                            (if (isSelected) 0.35f else 0.08f + nextH * 0.25f) * rowAlpha,
                        ),
                        borderWidth = 1f,
                    )

                    // Server circular favicon (60x60 compact / 68x68 full)
                    val iconSize = if (compactMode) 56f else 68f
                    val iconX = rx + 16f
                    val iconY = ry + (rowH - iconSize) * 0.5f
                    drawServerIcon(ctx, data, iconX, iconY, iconSize, rowAlpha)

                    // Ping pill badge overlapping top-right of icon (matching MenuListItem.svelte)
                    drawPingBadge(ctx, data, iconX + iconSize - 24f, iconY - 4f, rowAlpha)

                    // Right-side action buttons: Play (always visible), Edit & Remove (fade in on hover)
                    val btnSize = if (compactMode) 36f else 42f
                    val btnY = ry + (rowH - btnSize) * 0.5f
                    val playRect = Rect(rx + itemW - btnSize - 14f, btnY, btnSize, btnSize)
                    val editRect = Rect(playRect.x - btnSize - 8f, btnY, btnSize, btnSize)
                    val removeRect = Rect(editRect.x - btnSize - 8f, btnY, btnSize, btnSize)
                    visibleRowHits.add(RowHit(listIdx, data, rowRect, playRect, editRect, removeRect))

                    val textLeft = iconX + iconSize + 18f
                    val buttonsReserve = if (nextH > 0.1f) btnSize * 3f + 42f else btnSize + 28f
                    val textMaxW = (itemW - (textLeft - rx) - buttonsReserve).coerceAtLeast(80f)

                    // Title + Player count & Version tags
                    val titleFont = if (compactMode) 18f else 20f
                    val titleY = ry + if (compactMode) 14f else 18f
                    val titleStr = UiDraw.ellipsize(data.name, textMaxW * 0.58f, titleFont, UiFontWeight.SEMIBOLD)
                    val titleW = UiDraw.drawText(
                        ctx,
                        text = titleStr,
                        x = textLeft,
                        y = titleY,
                        fontSizePx = titleFont,
                        argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, rowAlpha),
                        weight = UiFontWeight.SEMIBOLD,
                    )

                    // Tags inline next to title (matching MenuListItemTag.svelte)
                    var tagX = textLeft + titleW + 10f
                    val tagRightLimit = textLeft + textMaxW
                    val playersObj = data.players
                    if (playersObj != null && data.state() == ServerData.State.SUCCESSFUL) {
                        val playerTag = "${playersObj.online()}/${playersObj.max()} Players"
                        tagX += drawTagPill(ctx, playerTag, tagX, titleY + 1f, tagRightLimit, nextH, rowAlpha) + 6f
                    }
                    val verStr = data.version.string
                    if (verStr.isNotBlank() && tagX + 40f < tagRightLimit) {
                        drawTagPill(ctx, verStr, tagX, titleY + 1f, tagRightLimit, nextH, rowAlpha)
                    }

                    // MOTD line (supports full MC Component formatting; dims slightly when idle, crisp white on hover)
                    val motdFont = if (compactMode) 14.5f else 16.5f
                    val motdY = titleY + if (compactMode) 28f else 33f
                    val motdColor = TitleCard3DRenderer.lerpColor(
                        TitleCard3DRenderer.withAlpha(0xD3D3D3, rowAlpha),
                        TitleCard3DRenderer.withAlpha(0xFFFFFF, rowAlpha),
                        nextH,
                    )
                    UiDraw.withCssScissor(ctx, textLeft, motdY - 2f, textMaxW, rowH - (motdY - ry) - 4f) {
                        val motdComp = data.motd
                        if (motdComp != null && motdComp.string.isNotBlank()) {
                            UiDraw.drawComponent(ctx, motdComp, textLeft, motdY, motdFont, motdColor, UiFontWeight.REGULAR)
                        } else {
                            UiDraw.drawText(ctx, data.ip, textLeft, motdY, motdFont, motdColor, UiFontWeight.REGULAR)
                        }
                    }

                    // Row action buttons (Remove, Edit on hover; Play always visible)
                    if (nextH > 0.05f) {
                        drawMiniRowButton(
                            ctx, removeRect, TitleVectorIcons.Icon.TRASH,
                            hovered = inViewport && removeRect.contains(localMouseX, localMouseY),
                            alpha = rowAlpha * nextH,
                            danger = true,
                        )
                        drawMiniRowButton(
                            ctx, editRect, TitleVectorIcons.Icon.EDIT,
                            hovered = inViewport && editRect.contains(localMouseX, localMouseY),
                            alpha = rowAlpha * nextH,
                            danger = false,
                        )
                    }
                    drawMiniRowButton(
                        ctx, playRect, TitleVectorIcons.Icon.PLAY,
                        hovered = inViewport && playRect.contains(localMouseX, localMouseY),
                        alpha = rowAlpha,
                        danger = false,
                        emphasized = true,
                    )
                }
            }

            // Sleek scrollbar indicator
            if (maxScrollY > 1f) {
                val trackX = listViewportRect.x + listViewportRect.w - 8f
                val trackY = listViewportRect.y + 8f
                val trackH = listViewportRect.h - 16f
                val thumbH = (trackH * (listViewportRect.h / totalContentH)).coerceIn(32f, trackH)
                val thumbY = trackY + (trackH - thumbH) * (scrollY / maxScrollY)
                UiDraw.fillBox(ctx, trackX, trackY, 4f, trackH, TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.10f * alpha), radius = 2f)
                UiDraw.fillBox(ctx, trackX, thumbY, 4f, thumbH, TitleCard3DRenderer.withAlpha(accentRgb, 0.85f * alpha), radius = 2f)
            }
        }

        // ---- 3) Bottom Action Bar (Add, Direct, Refresh, Via + Fullscreen/Back on right) ----
        val footerY = h - pad - footerH
        val rawViaLabel = if (usesViaFabricPlus) "Via: ${protocolVersion.name}" else "Via"
        val labels = arrayOf(
            "Add",
            "Direct",
            "Refresh",
            rawViaLabel,
            if (footerBackAction) "Back" else "Full Screen",
        )
        val icons = arrayOf(
            TitleVectorIcons.Icon.PLUS,
            TitleVectorIcons.Icon.DIRECT,
            TitleVectorIcons.Icon.REFRESH,
            TitleVectorIcons.Icon.PROXYMANAGER,
            if (footerBackAction) TitleVectorIcons.Icon.BACK else TitleVectorIcons.Icon.EXPAND,
        )

        val btnFont = if (compactMode) 15f else 18.5f
        val baseBtnPad = if (compactMode) 22f else 36f
        val gap = if (compactMode) 8f else 12f
        val hasRightBtn = footerBackAction || onOpenFullScreen != null
        val rightBtnW = if (hasRightBtn) {
            footerH + UiDraw.measureText(labels[4], btnFont, UiFontWeight.MEDIUM) + baseBtnPad
        } else {
            0f
        }
        val availLeftW = ((w - pad * 2f) - rightBtnW - (if (hasRightBtn) gap + 6f else 0f)).coerceAtLeast(240f)

        // Compute responsive widths so the 4 left buttons NEVER collide with the right-aligned button
        val naturalWidths = FloatArray(4) { i ->
            footerH + UiDraw.measureText(labels[i], btnFont, UiFontWeight.MEDIUM) + baseBtnPad
        }
        val totalNaturalLeft = naturalWidths.sum() + gap * 3f
        val finalWidths = FloatArray(4)
        val displayLabels = Array(4) { labels[it] }
        if (totalNaturalLeft <= availLeftW) {
            for (i in 0 until 4) finalWidths[i] = naturalWidths[i]
        } else {
            // First tighten horizontal padding evenly; if still tight, ellipsize the Via label
            val tightPad = if (compactMode) 12f else 18f
            val tightWidths = FloatArray(4) { i ->
                footerH + UiDraw.measureText(labels[i], btnFont, UiFontWeight.MEDIUM) + tightPad
            }
            val totalTight = tightWidths.sum() + gap * 3f
            if (totalTight <= availLeftW) {
                for (i in 0 until 4) finalWidths[i] = tightWidths[i]
            } else {
                val fixedFirst3 = tightWidths[0] + tightWidths[1] + tightWidths[2] + gap * 3f
                val maxViaW = (availLeftW - fixedFirst3).coerceAtLeast(footerH + 42f)
                if (fixedFirst3 + maxViaW <= availLeftW + 1f) {
                    finalWidths[0] = tightWidths[0]
                    finalWidths[1] = tightWidths[1]
                    finalWidths[2] = tightWidths[2]
                    finalWidths[3] = maxViaW
                    val maxViaTextW = (maxViaW - footerH - 10f).coerceAtLeast(24f)
                    displayLabels[3] = UiDraw.ellipsize(labels[3], maxViaTextW, btnFont, UiFontWeight.MEDIUM)
                } else {
                    val scale = ((availLeftW - gap * 3f) / tightWidths.sum()).coerceAtLeast(0.55f)
                    for (i in 0 until 4) {
                        finalWidths[i] = (tightWidths[i] * scale).coerceAtLeast(footerH + 24f)
                        val maxTW = (finalWidths[i] - footerH - 8f).coerceAtLeast(16f)
                        displayLabels[i] = UiDraw.ellipsize(labels[i], maxTW, btnFont, UiFontWeight.MEDIUM)
                    }
                }
            }
        }

        var bx = pad
        for (i in 0 until 4) {
            val bw = finalWidths[i]
            val r = Rect(bx, footerY, bw, footerH)
            actionRects[i] = r
            val isHov = r.contains(localMouseX, localMouseY)
            actionHover[i] = LiquidBounceMenuScreen.moveTowards(actionHover[i], if (isHov) 1f else 0f, dt * 10f)
            drawCompactFooterButton(ctx, r, icons[i], displayLabels[i], btnFont, actionHover[i], accentRgb, alpha)
            bx += bw + gap
        }

        // Right-aligned button (Back on full screen, or Full Screen when embedded on Title Screen)
        if (hasRightBtn) {
            val r = Rect(w - pad - rightBtnW, footerY, rightBtnW, footerH)
            actionRects[4] = r
            val isHov = r.contains(localMouseX, localMouseY)
            actionHover[4] = LiquidBounceMenuScreen.moveTowards(actionHover[4], if (isHov) 1f else 0f, dt * 10f)
            drawCompactFooterButton(ctx, r, icons[4], labels[4], btnFont, actionHover[4], accentRgb, alpha)
        } else {
            actionRects[4] = Rect(0f, 0f, 0f, 0f)
        }
    }

    private fun drawCompactFooterButton(
        ctx: GuiGraphicsExtractor,
        rect: Rect,
        icon: TitleVectorIcons.Icon,
        label: String,
        fontSize: Float,
        hoverProgress: Float,
        accentRgb: Int,
        alpha: Float,
    ) {
        val sweep = LiquidBounceMenuScreen.easeOutCubic(hoverProgress.coerceIn(0f, 1f))
        val iconW = rect.h
        UiDraw.fillBox(ctx, rect.x, rect.y, rect.w, rect.h, TitleCard3DRenderer.withAlpha(0x000000, 0.54f * alpha), radius = 5f)
        if (sweep > 0.005f) {
            val sw = (rect.w - iconW) * sweep
            UiDraw.fillCssBox(
                ctx,
                x = rect.x + iconW, y = rect.y, w = sw, h = rect.h,
                rTL = 0f, rTR = if (sweep > 0.94f) 5f else 0f, rBR = if (sweep > 0.94f) 5f else 0f, rBL = 0f,
                cTL = TitleCard3DRenderer.withAlpha(accentRgb, 0.92f * alpha),
            )
        }
        UiDraw.fillCssBox(
            ctx,
            x = rect.x, y = rect.y, w = iconW, h = rect.h,
            rTL = 5f, rTR = 0f, rBR = 0f, rBL = 5f,
            cTL = TitleCard3DRenderer.withAlpha(accentRgb, 0.96f * alpha),
        )
        TitleVectorIcons.draw(ctx, icon, rect.x + iconW * 0.5f, rect.y + rect.h * 0.5f, rect.h * 0.44f, TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha))
        val textPad = (rect.w - iconW - UiDraw.measureText(label, fontSize, UiFontWeight.MEDIUM)) * 0.5f
        UiDraw.drawText(
            ctx,
            text = label,
            x = rect.x + iconW + textPad,
            y = rect.y + (rect.h - UiDraw.lineHeight(fontSize, UiFontWeight.MEDIUM)) * 0.5f,
            fontSizePx = fontSize,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
            weight = UiFontWeight.MEDIUM,
        )
    }

    private fun drawTagPill(
        ctx: GuiGraphicsExtractor,
        text: String,
        x: Float,
        y: Float,
        maxRight: Float,
        rowHover: Float,
        alpha: Float,
    ): Float {
        val tw = UiDraw.measureText(text, 12.5f, UiFontWeight.MEDIUM)
        val pw = tw + 16f
        if (x + pw > maxRight) return 0f
        val bg = TitleCard3DRenderer.lerpColor(
            TitleCard3DRenderer.withAlpha(0x000000, 0.55f * alpha),
            TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.92f * alpha),
            rowHover,
        )
        val fg = TitleCard3DRenderer.lerpColor(
            TitleCard3DRenderer.withAlpha(0xE8EEF8, alpha),
            TitleCard3DRenderer.withAlpha(0x101828, alpha),
            rowHover,
        )
        UiDraw.fillBox(ctx, x, y, pw, 22f, bg, radius = 11f)
        UiDraw.drawText(ctx, text, x + 8f, y + 4f, 12.5f, fg, UiFontWeight.MEDIUM)
        return pw
    }

    private fun drawMiniRowButton(
        ctx: GuiGraphicsExtractor,
        rect: Rect,
        icon: TitleVectorIcons.Icon,
        hovered: Boolean,
        alpha: Float,
        danger: Boolean,
        emphasized: Boolean = false,
    ) {
        val bg = when {
            hovered && danger -> TitleCard3DRenderer.withAlpha(LiquidBounceMenuScreen.COLOR_ERROR, 0.95f * alpha)
            hovered -> TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.95f * alpha)
            emphasized -> TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.22f * alpha)
            else -> TitleCard3DRenderer.withAlpha(0x000000, 0.36f * alpha)
        }
        val fg = if (hovered && !danger) {
            TitleCard3DRenderer.withAlpha(ModuleTitleScreen.accentColor.argb, alpha)
        } else {
            TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha)
        }
        UiDraw.fillBox(ctx, rect.x, rect.y, rect.w, rect.h, bg, radius = 6f)
        TitleVectorIcons.draw(ctx, icon, rect.x + rect.w * 0.5f, rect.y + rect.h * 0.5f, rect.h * 0.46f, fg)
    }

    private fun drawPingBadge(
        ctx: GuiGraphicsExtractor,
        data: ServerData,
        x: Float,
        y: Float,
        alpha: Float,
    ) {
        val (label, color) = when (data.state()) {
            ServerData.State.SUCCESSFUL -> {
                val ms = data.ping.coerceAtLeast(0L)
                val col = when {
                    ms <= 50L -> LiquidBounceMenuScreen.COLOR_PING_GOOD
                    ms <= 100L -> LiquidBounceMenuScreen.COLOR_PING_MED
                    else -> LiquidBounceMenuScreen.COLOR_PING_BAD
                }
                "${ms}ms" to col
            }
            ServerData.State.PINGING -> "..." to 0x5C7CFA
            ServerData.State.INCOMPATIBLE -> "VER" to LiquidBounceMenuScreen.COLOR_PING_MED
            else -> "OFF" to LiquidBounceMenuScreen.COLOR_PING_BAD
        }
        val tw = UiDraw.measureText(label, 11.5f, UiFontWeight.BOLD)
        val pw = (tw + 12f).coerceAtLeast(32f)
        UiDraw.fillBox(ctx, x, y, pw, 20f, TitleCard3DRenderer.withAlpha(color, 0.96f * alpha), radius = 10f)
        UiDraw.drawText(
            ctx,
            text = label,
            x = x + (pw - tw) * 0.5f,
            y = y + 3.5f,
            fontSizePx = 11.5f,
            argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
            weight = UiFontWeight.BOLD,
        )
    }

    private fun drawServerIcon(
        ctx: GuiGraphicsExtractor,
        data: ServerData,
        x: Float,
        y: Float,
        size: Float,
        alpha: Float,
    ) {
        val id = resolveIconTexture(data)
        if (id != null) {
            UiDraw.drawRoundedTexture(
                ctx = ctx,
                id = id,
                x = x, y = y, w = size, h = size,
                radius = size * 0.5f,
                argb = TitleCard3DRenderer.withAlpha(0xFFFFFF, alpha),
                pixelated = true,
            )
        } else {
            UiDraw.fillBox(
                ctx,
                x, y, size, size,
                TitleCard3DRenderer.withAlpha(0x1C2538, 0.92f * alpha),
                radius = size * 0.5f,
                borderColor = TitleCard3DRenderer.withAlpha(0xFFFFFF, 0.16f * alpha),
                borderWidth = 1.2f,
            )
            TitleVectorIcons.draw(
                ctx,
                TitleVectorIcons.Icon.SERVER,
                x + size * 0.5f,
                y + size * 0.5f,
                size * 0.46f,
                TitleCard3DRenderer.withAlpha(0x9BB4E8, alpha),
            )
        }
    }

    private fun resolveIconTexture(data: ServerData): Identifier? {
        val bytes = data.iconBytes ?: return null
        if (bytes.isEmpty()) return null
        val key = data.ip
        val hash = Arrays.hashCode(bytes)
        val existing = iconCache[key]
        if (existing != null && existing.bytesHash == hash && Arrays.equals(existing.bytesCopy, bytes)) {
            return existing.id
        }
        return runCatching {
            val image = NativeImage.read(bytes)
            val serial = nextIconSerial++
            val id = Identifier.fromNamespaceAndPath("liquidbounce", "dynamic/title_server_icon_$serial")
            val tex = DynamicTexture({ "lb_title_server_icon_$serial" }, image)
            existing?.let { runCatching { mc.textureManager.release(it.id) } }
            mc.textureManager.register(id, tex)
            iconCache[key] = IconEntry(id, hash, bytes.copyOf())
            id
        }.getOrNull()
    }

    // ---- Input Handling (all coordinates in panel-local 0..w, 0..h space) ----

    fun mouseClicked(
        localX: Float,
        localY: Float,
        button: Int,
        doubleClick: Boolean,
        onBack: (() -> Unit)? = null,
    ): Boolean {
        if (button != InputConstants.MOUSE_BUTTON_LEFT) return false

        // Search box click
        if (searchRect.contains(localX, localY)) {
            searchState.onMouseDown(
                localX - (searchRect.x + 44f),
                if (compactMode) 17f else 19f,
                UiFontWeight.REGULAR,
            )
            return true
        } else {
            searchState.unfocus(commit = false)
        }

        // Online only toggle
        if (onlineToggleRect.contains(localX, localY)) {
            onlineOnly = !onlineOnly
            targetScrollY = 0f
            return true
        }

        // Footer action buttons
        if (actionRects[0].contains(localX, localY)) {
            openAddServer()
            return true
        }
        if (actionRects[1].contains(localX, localY)) {
            openDirectConnect()
            return true
        }
        if (actionRects[2].contains(localX, localY)) {
            reloadAndPing()
            onToast?.invoke("Refreshing server list...")
            return true
        }
        if (actionRects[3].contains(localX, localY)) {
            if (usesViaFabricPlus) {
                openVfpProtocolSelection()
            } else {
                onToast?.invoke("ViaFabricPlus is not installed")
            }
            return true
        }
        if (actionRects[4].contains(localX, localY)) {
            if (onBack != null) {
                onBack.invoke()
            } else {
                onOpenFullScreen?.invoke()
            }
            return true
        }

        // Server list rows
        if (listViewportRect.contains(localX, localY)) {
            for (hit in visibleRowHits) {
                if (!hit.rowRect.contains(localX, localY)) continue

                if (hit.playRect.contains(localX, localY)) {
                    joinServer(hit.data)
                    return true
                }
                if (hit.editRect.contains(localX, localY)) {
                    openEditServer(hit.listIdx, hit.data)
                    return true
                }
                if (hit.removeRect.contains(localX, localY)) {
                    removeServer(hit.data)
                    return true
                }

                val now = Util.getMillis()
                val isDouble = doubleClick || (lastClickIndex == hit.listIdx && (now - lastClickTimeMs) < 380L)
                selectedIndex = hit.listIdx
                lastClickIndex = hit.listIdx
                lastClickTimeMs = now
                if (isDouble) {
                    joinServer(hit.data)
                }
                return true
            }
        }

        return false
    }

    fun mouseDragged(localX: Float) {
        if (searchState.focused) {
            searchState.onMouseDrag(
                localX - (searchRect.x + 44f),
                if (compactMode) 17f else 19f,
                UiFontWeight.REGULAR,
            )
        }
    }

    fun mouseReleased() {
        searchState.onMouseUp()
    }

    fun mouseScrolled(localX: Float, localY: Float, verticalAmount: Double): Boolean {
        if (!listViewportRect.contains(localX, localY)) return false
        targetScrollY = (targetScrollY - (verticalAmount.toFloat() * 58f)).coerceIn(0f, maxScrollY)
        return true
    }

    fun keyPressed(event: KeyEvent): Boolean {
        return searchState.keyPressed(event)
    }

    fun charTyped(event: CharacterEvent): Boolean {
        return searchState.charTyped(event)
    }
}
