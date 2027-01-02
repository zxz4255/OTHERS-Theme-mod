package net.ccbluex.liquidbounce.features.module.modules.render.playermotion

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.render.copyPosePooled
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.gui.element.JelloNextGuiElementRenderState
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.jellonext.JelloNextPalette
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.PreeditEvent
import net.minecraft.network.chat.Component
import net.minecraft.util.StringUtil
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * 1:1 reproduction of Jello-Next's `PlayerMotionScreen`:
 * searchable 169-emote catalog on the left + 8-sector radial wheel editor on the right,
 * plus right-click / Play button preview.
 */
class PlayerMotionScreen : Screen(Component.literal("PlayerMotion")) {

    companion object {
        private const val ROW_HEIGHT = 28
        private const val ACCENT = 0xFF29A6FF.toInt()
        private const val CARD_BG = 0xF8F5F6F8.toInt()
    }

    private var panelX = 0
    private var panelY = 0
    private var panelW = 0
    private var panelH = 0
    private var leftW = 0

    private var searchX = 0
    private var searchY = 0
    private var searchW = 0
    private var searchH = 30

    private var listX = 0
    private var listY = 0
    private var listW = 0
    private var listH = 0
    private var visibleRows = 1

    private var wheelCx = 0f
    private var wheelCy = 0f
    private var wheelR = 110f

    private var clearX = 0
    private var clearY = 0
    private var clearW = 90
    private var clearH = 30

    private var playX = 0
    private var playY = 0
    private var playW = 90
    private var playH = 30

    private var doneX = 0
    private var doneY = 0
    private var doneW = 90
    private var doneH = 30

    private var query = ""
    private var preeditText = ""
    private var searchFocused = true
    private var textInputRegistered = false
    private var scrollRow = 0
    private var selectedSlot = 0
    private val filtered = ArrayList<EmoteDefinition>()

    /**
     * MC 26.3 SDL3 text-input anchor: SDL3 only delivers `charTyped` and IME `preeditUpdated`
     * while an active focused [GuiEventListener] returning `capturesInput() == true` is registered
     * via `mc.onTextInputFocusChange(textAnchor, true)`.
     */
    private val textAnchor = object : GuiEventListener {
        override fun setFocused(focused: Boolean) {}
        override fun isFocused(): Boolean = true
        override fun capturesInput(): Boolean = true
    }

    fun isTyping(): Boolean = searchFocused

    private fun syncTextInputFocus(active: Boolean) {
        searchFocused = active
        if (!active) preeditText = ""
        if (textInputRegistered != active) {
            textInputRegistered = active
            mc.onTextInputFocusChange(textAnchor, active)
        }
    }

    override fun init() {
        super.init()
        PlayerMotionStorage.INSTANCE.ensureLoaded()
        layoutPanel()
        textInputRegistered = false
        syncTextInputFocus(searchFocused)
    }

    override fun removed() {
        if (textInputRegistered) {
            textInputRegistered = false
            mc.onTextInputFocusChange(textAnchor, false)
        }
        preeditText = ""
        super.removed()
    }

    override fun isPauseScreen(): Boolean = false

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        // Rendered inside extractRenderState for exact backdrop control
    }

    private fun layoutPanel() {
        panelW = (width - 80).coerceIn(620, 900)
        panelH = (height - 80).coerceIn(360, 560)
        panelX = (width - panelW) / 2
        panelY = (height - panelH) / 2
        leftW = (panelW * 0.52f).roundToInt()

        searchX = panelX + 24
        searchY = panelY + 84
        searchW = leftW - 48
        searchH = 30

        listX = searchX
        listY = searchY + searchH + 12
        listW = searchW
        listH = panelY + panelH - 24 - listY
        visibleRows = max(1, listH / ROW_HEIGHT)

        wheelCx = (panelX + leftW + (panelW - leftW) / 2).toFloat()
        wheelCy = (panelY + 84 + (panelH - 84 - 64) / 2).toFloat()
        wheelR = min((panelW - leftW) * 0.36f, (panelH - 190) * 0.42f).coerceIn(80f, 175f)

        val totalBtnW = 90 * 3 + 16
        val startBtnX = (wheelCx - totalBtnW / 2f).roundToInt()
        clearX = startBtnX
        clearY = panelY + panelH - 56
        clearW = 90
        clearH = 30

        playX = startBtnX + 98
        playY = clearY
        playW = 90
        playH = 30

        doneX = startBtnX + 196
        doneY = clearY
        doneW = 90
        doneH = 30
    }

    private fun rebuildFiltered() {
        filtered.clear()
        val q = query.trim().lowercase(Locale.ROOT)
        for (e in PlayerMotionLibrary.INSTANCE.emotes()) {
            if (q.isEmpty() ||
                e.name.lowercase(Locale.ROOT).contains(q) ||
                e.displayName.lowercase(Locale.ROOT).contains(q) ||
                e.author.lowercase(Locale.ROOT).contains(q)
            ) {
                filtered.add(e)
            }
        }
        val maxScroll = max(0, filtered.size - visibleRows)
        scrollRow = scrollRow.coerceIn(0, maxScroll)
    }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        layoutPanel()
        rebuildFiltered()

        val dark = 0xE60E1116.toInt()
        val muted = 0x800E1116.toInt()

        UiDraw.fillBox(ctx, 0f, 0f, width.toFloat(), height.toFloat(), 0x80000000.toInt())

        // Exterior-cutout MoonShadowRenderer drop shadow + Jello light card
        val spread = 24f
        val offY = 7f
        val pad = spread * 2.2f
        ctx.guiRenderState.addGuiElement(
            JelloNextGuiElementRenderState.shadow(
                panelX.toFloat(),
                panelY.toFloat(),
                panelW.toFloat(),
                panelH.toFloat(),
                12.0f,
                spread,
                offY,
                0xFF05070B.toInt(),
                0.55f,
                false,
                ctx.copyPosePooled(),
                ctx.scissorStack.peek(),
                ctx.getBounds(
                    panelX - pad,
                    panelY - pad,
                    panelX + panelW + pad,
                    panelY + panelH + pad + offY,
                ),
            )
        )
        UiDraw.fillBox(ctx, panelX.toFloat(), panelY.toFloat(), panelW.toFloat(), panelH.toFloat(), CARD_BG, radius = 12f)

        UiDraw.drawText(ctx, "PlayerMotion", panelX + 24f, panelY + 18f, 26f, dark, weight = UiFontWeight.MEDIUM)
        UiDraw.drawText(
            ctx,
            "Click a wheel slot, then click an emote to assign it (right-click to preview). Hold [${ModulePlayerMotion.wheelKey.boundKey.displayName.string}] in game.",
            panelX + 26f,
            panelY + 56f,
            10.5f,
            muted,
            weight = UiFontWeight.REGULAR,
        )

        // Search field
        UiDraw.fillBox(ctx, searchX.toFloat(), searchY.toFloat(), searchW.toFloat(), searchH.toFloat(), if (searchFocused) 0x24000000 else 0x1A000000, radius = 8f)
        if (searchFocused) {
            JelloNextPalette.strokeBox(ctx, searchX.toFloat(), searchY.toFloat(), searchW.toFloat(), searchH.toFloat(), 1.2f, ACCENT, radius = 8f)
        }
        val caret = if (searchFocused && (System.currentTimeMillis() / 500L) % 2L == 0L) "|" else ""
        val displayQuery = query + preeditText
        val searchLabel = if (displayQuery.isEmpty() && !searchFocused) {
            "Search 169 Lunar emotes..."
        } else if (displayQuery.isEmpty()) {
            caret.ifEmpty { "Search 169 Lunar emotes..." }
        } else {
            displayQuery + caret
        }
        val isPlaceholder = displayQuery.isEmpty() && searchLabel != "|"
        UiDraw.drawText(
            ctx,
            searchLabel,
            searchX + 10f,
            searchY + 9f,
            12f,
            if (isPlaceholder) muted else dark,
            weight = UiFontWeight.REGULAR,
        )

        // Emote catalog rows
        val slots = PlayerMotionStorage.INSTANCE.slots
        val rows = min(visibleRows, max(0, filtered.size - scrollRow))
        for (r in 0 until rows) {
            val emote = filtered[scrollRow + r]
            val ry = listY + r * ROW_HEIGHT
            val hover = inside(mouseX, mouseY, listX, ry, listW, ROW_HEIGHT - 2)
            if (hover) {
                UiDraw.fillBox(ctx, listX.toFloat(), ry.toFloat(), listW.toFloat(), (ROW_HEIGHT - 2).toFloat(), 0x1A000000, radius = 6f)
            }
            val assignedSlot = slots.indexOfFirst { it == emote.id }
            val textColor = if (assignedSlot >= 0) ACCENT else dark
            val clipped = UiDraw.ellipsize(emote.displayName, listW - 88f, 12f, UiFontWeight.REGULAR)
            UiDraw.drawText(ctx, clipped, listX + 10f, ry + 7f, 12f, textColor, weight = if (assignedSlot >= 0) UiFontWeight.MEDIUM else UiFontWeight.REGULAR)

            val tag = when {
                assignedSlot >= 0 -> "Slot ${assignedSlot + 1}"
                emote.looping -> "LOOP"
                else -> ""
            }
            if (tag.isNotEmpty()) {
                val tagColor = if (assignedSlot >= 0) ACCENT else muted
                val tw = UiDraw.measureText(tag, 9.5f, UiFontWeight.MEDIUM)
                UiDraw.drawText(ctx, tag, listX + listW - tw - 10f, ry + 8f, 9.5f, tagColor, weight = UiFontWeight.MEDIUM)
            }
        }
        if (filtered.isEmpty()) {
            UiDraw.drawText(ctx, "No emotes found", listX + 10f, listY + 8f, 12f, muted, weight = UiFontWeight.REGULAR)
        }

        // Scrollbar indicator
        if (filtered.size > visibleRows) {
            val trackH = listH.toFloat()
            val thumbH = max(18f, trackH * (visibleRows.toFloat() / filtered.size.toFloat()))
            val maxScroll = max(1, filtered.size - visibleRows)
            val thumbY = listY + (trackH - thumbH) * (scrollRow.toFloat() / maxScroll.toFloat())
            UiDraw.fillBox(ctx, (listX + listW + 4).toFloat(), listY.toFloat(), 3f, trackH, 0x14000000, radius = 1.5f)
            UiDraw.fillBox(ctx, (listX + listW + 4).toFloat(), thumbY, 3f, thumbH, 0x48000000, radius = 1.5f)
        }

        // 8-slot interactive wheel preview
        val step = 360f / PlayerMotionStorage.MAX_SLOTS
        for (i in 0 until PlayerMotionStorage.MAX_SLOTS) {
            val selected = i == selectedSlot
            val a0 = i * step - step * 0.5f + 1.8f
            val a1 = i * step + step * 0.5f - 1.8f
            val fill = if (selected) 0x3829A6FF else 0x1E000000
            val rim = if (selected) ACCENT else 0x36000000
            ModulePlayerMotion.drawRingSector(ctx, wheelCx, wheelCy, 22f, wheelR, a0, a1, fill, rim)

            val rad = Math.toRadians((i * step).toDouble())
            val px = wheelCx + sin(rad).toFloat() * wheelR * 0.62f
            val py = wheelCy - cos(rad).toFloat() * wheelR * 0.62f
            val emote = PlayerMotionLibrary.INSTANCE.byId(slots[i])
            val maxW = (2.0f * Math.PI.toFloat() * wheelR * 0.62f / PlayerMotionStorage.MAX_SLOTS) + 8f
            val label = UiDraw.ellipsize(emote?.displayName ?: "Empty", maxW, 9.5f, UiFontWeight.MEDIUM)
            val lw = UiDraw.measureText(label, 9.5f, UiFontWeight.MEDIUM)
            val lh = UiDraw.lineHeight(9.5f, UiFontWeight.MEDIUM)
            val col = when {
                emote == null -> muted
                selected -> ACCENT
                else -> dark
            }
            UiDraw.drawText(ctx, label, px - lw * 0.5f, py - lh * 0.5f, 9.5f, col, weight = if (selected) UiFontWeight.SEMIBOLD else UiFontWeight.MEDIUM)
        }

        val slotEmote = PlayerMotionLibrary.INSTANCE.byId(PlayerMotionStorage.INSTANCE.getSlot(selectedSlot))
        val slotCaption = "Editing slot ${selectedSlot + 1}" + (if (slotEmote != null) " · ${slotEmote.name}" else " (empty)")
        val cw = UiDraw.measureText(slotCaption, 10f, UiFontWeight.REGULAR)
        UiDraw.drawText(ctx, slotCaption, wheelCx - cw * 0.5f, wheelCy + wheelR + 10f, 10f, muted, weight = UiFontWeight.REGULAR)

        drawButton(ctx, clearX, clearY, clearW, clearH, "Clear Slot", 0xBF0E1116.toInt(), inside(mouseX, mouseY, clearX, clearY, clearW, clearH))
        drawButton(ctx, playX, playY, playW, playH, "Preview", 0xFF1F7ACC.toInt(), inside(mouseX, mouseY, playX, playY, playW, playH))
        drawButton(ctx, doneX, doneY, doneW, doneH, "Done", ACCENT, inside(mouseX, mouseY, doneX, doneY, doneW, doneH))
    }

    private fun drawButton(ctx: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, label: String, color: Int, hovered: Boolean) {
        val fill = if (hovered) ModulePlayerMotion.mulAlpha(color, 0.88f) else color
        UiDraw.fillBox(ctx, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), fill, radius = 8f)
        val tw = UiDraw.measureText(label, 12f, UiFontWeight.MEDIUM)
        val lh = UiDraw.lineHeight(12f, UiFontWeight.MEDIUM)
        UiDraw.drawText(ctx, label, x + (w - tw) * 0.5f, y + (h - lh) * 0.5f, 12f, 0xFFF5F6F8.toInt(), weight = UiFontWeight.MEDIUM)
    }

    private fun inside(px: Int, py: Int, x: Int, y: Int, w: Int, h: Int): Boolean {
        return px >= x && px <= x + w && py >= y && py <= y + h
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = event.x().roundToInt()
        val my = event.y().roundToInt()
        val btn = event.button()

        if (inside(mx, my, searchX, searchY, searchW, searchH)) {
            if (btn == InputConstants.MOUSE_BUTTON_RIGHT) {
                query = ""
                preeditText = ""
                scrollRow = 0
            }
            syncTextInputFocus(true)
            return true
        }

        if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
            if (inside(mx, my, doneX, doneY, doneW, doneH)) {
                mc.gui.setScreen(null)
                return true
            }
            if (inside(mx, my, clearX, clearY, clearW, clearH)) {
                PlayerMotionStorage.INSTANCE.clearSlot(selectedSlot)
                return true
            }
            if (inside(mx, my, playX, playY, playW, playH)) {
                val id = PlayerMotionStorage.INSTANCE.getSlot(selectedSlot)
                val emote = PlayerMotionLibrary.INSTANCE.byId(id)
                if (emote != null) {
                    if (!ModulePlayerMotion.enabled) ModulePlayerMotion.enabled = true
                    ModulePlayerMotion.play(emote)
                    mc.gui.setScreen(null)
                }
                return true
            }

            val dx = mx - wheelCx
            val dy = my - wheelCy
            if (dx * dx + dy * dy <= wheelR * wheelR) {
                var angle = Math.toDegrees(atan2(dx.toDouble(), (-dy).toDouble())).toFloat()
                if (angle < 0f) angle += 360f
                selectedSlot = (angle / (360f / PlayerMotionStorage.MAX_SLOTS)).roundToInt() % PlayerMotionStorage.MAX_SLOTS
                return true
            }
        }

        if (inside(mx, my, listX, listY, listW, listH)) {
            rebuildFiltered()
            val row = scrollRow + (my - listY) / ROW_HEIGHT
            if (row in filtered.indices) {
                val chosen = filtered[row]
                if (btn == InputConstants.MOUSE_BUTTON_RIGHT || doubleClick) {
                    if (!ModulePlayerMotion.enabled) ModulePlayerMotion.enabled = true
                    ModulePlayerMotion.play(chosen)
                } else if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
                    PlayerMotionStorage.INSTANCE.setSlot(selectedSlot, chosen.id)
                }
                return true
            }
        }

        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (scrollY != 0.0) {
            scrollRow -= sign(scrollY).roundToInt() * 3
            rebuildFiltered()
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        when (event.key()) {
            InputConstants.KEY_ESCAPE -> {
                mc.gui.setScreen(null)
                return true
            }
            InputConstants.KEY_BACKSPACE -> {
                syncTextInputFocus(true)
                if (query.isNotEmpty()) {
                    query = query.dropLast(1)
                    scrollRow = 0
                }
                return true
            }
            InputConstants.KEY_V -> {
                if (event.hasControlDown()) {
                    syncTextInputFocus(true)
                    val clip = mc.keyboardHandler.clipboard.filter { StringUtil.isAllowedChatCharacter(it.code) }
                    if (clip.isNotEmpty()) {
                        query = (query + clip).take(28)
                        scrollRow = 0
                    }
                    return true
                }
            }
            InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                rebuildFiltered()
                if (filtered.isNotEmpty()) {
                    PlayerMotionStorage.INSTANCE.setSlot(selectedSlot, filtered[0].id)
                }
                return true
            }
        }
        return super.keyPressed(event)
    }

    override fun preeditUpdated(event: PreeditEvent?): Boolean {
        if (!searchFocused) return false
        preeditText = event?.fullText() ?: ""
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val cp = event.codepoint()
        if (StringUtil.isAllowedChatCharacter(cp) && query.length < 28) {
            syncTextInputFocus(true)
            preeditText = ""
            query = (query + event.codepointAsString()).take(28)
            scrollRow = 0
            return true
        }
        return super.charTyped(event)
    }
}
