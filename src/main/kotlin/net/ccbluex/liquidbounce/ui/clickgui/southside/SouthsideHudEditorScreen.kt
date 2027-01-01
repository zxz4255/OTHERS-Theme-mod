/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Native port of OneConfig's HudGui interactive drag/snap/scale editor for SouthsideHUD.
 */
package net.ccbluex.liquidbounce.ui.clickgui.southside

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.features.module.modules.render.southside.ModuleSouthsideHud
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import kotlin.math.abs
import kotlin.math.max

/**
 * Interactive Southside `Edit HUD` screen:
 * - Drag any enabled HUD widget with edge & screen-center snapping guidelines
 * - Drag bottom-right corner handle to scale independently (0.4x..3.0x)
 * - Right-click widget to toggle lock; press R to reset layout
 * - ESC or Done returns to SouthsideClickGuiScreen
 */
class SouthsideHudEditorScreen(private val returnTo: Screen? = null) : Screen(Component.literal("Southside HUD Editor")) {

    private var selected: ModuleSouthsideHud.HudRect? = null
    private var dragging: ModuleSouthsideHud.HudRect? = null
    private var scaling: ModuleSouthsideHud.HudRect? = null
    private var grabOffX = 0f
    private var grabOffY = 0f
    private var lastDragMouseX = 0f
    private var lastDragMouseY = 0f
    private var scaleStartMouseX = 0f
    private var scaleStartVal = 1f
    private var snapLineX: Float? = null
    private var snapLineY: Float? = null

    private companion object {
        const val SNAP_DIST = 6f
        const val HANDLE_SIZE = 8f
        const val HIT_PAD = 4f
    }

    override fun isPauseScreen(): Boolean = false

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        graphics.fill(0, 0, width, height, 0x66000000)
    }

    private fun elementBounds(el: ModuleSouthsideHud.HudRect): FloatArray {
        val sw = width.toFloat()
        val sh = height.toFloat()
        val ew = max(32f, el.lastW)
        val eh = max(18f, el.lastH)
        val ex = el.getX().coerceIn(0f, max(0f, sw - ew))
        val ey = el.getY().coerceIn(0f, max(0f, sh - eh))
        if (abs(ex - el.getX()) > 0.5f && dragging !== el) el.setX(ex)
        if (abs(ey - el.getY()) > 0.5f && dragging !== el) el.setY(ey)
        return floatArrayOf(ex, ey, ew, eh)
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        val sw = width.toFloat()
        val sh = height.toFloat()

        // Ensure Southside HUD is rendered in example mode so all widgets are visible
        ModuleSouthsideHud.renderAll(graphics, example = true)

        // Subtle alignment grid overlay while editing
        snapLineX?.let { sx ->
            UiDraw.fillBox(graphics, sx - 0.5f, 0f, 1f, sh, ARGB.color(220, 255, 255, 255))
        }
        snapLineY?.let { sy ->
            UiDraw.fillBox(graphics, 0f, sy - 0.5f, sw, 1f, ARGB.color(220, 255, 255, 255))
        }

        for (el in ModuleSouthsideHud.hudElements) {
            if (!el.isEnabled()) continue
            val b = elementBounds(el)
            val ex = b[0]
            val ey = b[1]
            val ew = b[2]
            val eh = b[3]
            val isSel = selected === el
            val hovered = mouseX.toFloat() in (ex - HIT_PAD)..(ex + ew + HIT_PAD) &&
                mouseY.toFloat() in (ey - HIT_PAD)..(ey + eh + HIT_PAD)

            if (isSel || dragging === el) {
                UiDraw.fillBox(graphics, ex, ey, ew, eh, ARGB.color(56, 0, 128, 128))
            } else if (hovered) {
                UiDraw.fillBox(graphics, ex, ey, ew, eh, ARGB.color(32, 255, 255, 255))
            }
            if (el.locked) {
                UiDraw.fillBox(graphics, ex, ey, ew, eh, ARGB.color(52, 238, 36, 36))
            }
            val borderCol = when {
                el.locked -> ARGB.color(230, 255, 90, 90)
                isSel || dragging === el -> SouthsideTheme.PRIMARY_400
                else -> ARGB.color(200, 255, 255, 255)
            }
            UiDraw.fillBox(graphics, ex, ey, ew, eh, 0, borderColor = borderCol, borderWidth = 1f)

            // Label badge
            val lbl = if (el.locked) "${el.displayName} [LOCK]" else String.format("%s (%.1fx)", el.displayName, el.getScale())
            UiDraw.drawText(graphics, lbl, ex + 2f, max(2f, ey - 10f), 7.5f, -1, UiFontWeight.MEDIUM, shadow = true)

            // Bottom-right scale handle
            val hx = ex + ew - HANDLE_SIZE
            val hy = ey + eh - HANDLE_SIZE
            UiDraw.fillBox(graphics, hx, hy, HANDLE_SIZE, HANDLE_SIZE, if (scaling === el) SouthsideTheme.PRIMARY_500 else -1, radius = 1.5f)
        }

        // Top toolbar
        val barW = 280f
        val barH = 26f
        val bx = (sw - barW) * 0.5f
        val by = 8f
        UiDraw.fillBox(graphics, bx, by, barW, barH, SouthsideTheme.GRAY_800_95, radius = 8f,
            borderColor = SouthsideTheme.GRAY_600, borderWidth = 1f)
        UiDraw.drawText(graphics, "Southside HUD Editor  •  Drag / Resize  •  R-Click Lock", bx + 10f, by + 8.5f, 7.8f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)

        // Done button (bottom center)
        val dw = 84f; val dh = 24f
        val dx = (sw - dw) * 0.5f; val dy = sh - dh - 14f
        val dHover = mouseX.toFloat() in dx..(dx + dw) && mouseY.toFloat() in dy..(dy + dh)
        UiDraw.fillBox(graphics, dx, dy, dw, dh, if (dHover) SouthsideTheme.PRIMARY_500 else SouthsideTheme.PRIMARY_600, radius = 7f)
        val tw = UiDraw.measureText("Done", 9.5f, UiFontWeight.SEMIBOLD)
        UiDraw.drawText(graphics, "Done", dx + (dw - tw) * 0.5f, dy + 7f, 9.5f, -1, UiFontWeight.SEMIBOLD, false)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = event.x().toFloat()
        val my = event.y().toFloat()
        val btn = event.button()
        val sw = width.toFloat(); val sh = height.toFloat()

        // Done button
        val dw = 84f; val dh = 24f
        val dx = (sw - dw) * 0.5f; val dy = sh - dh - 14f
        if (btn == 0 && mx in dx..(dx + dw) && my in dy..(dy + dh)) {
            closeEditor()
            return true
        }

        // Hit-test widgets top-down with a slight padding tolerance for smaller widgets & touch input
        for (el in ModuleSouthsideHud.hudElements.asReversed()) {
            if (!el.isEnabled()) continue
            val b = elementBounds(el)
            val ex = b[0]; val ey = b[1]
            val ew = b[2]; val eh = b[3]
            if (mx in (ex - HIT_PAD)..(ex + ew + HIT_PAD) && my in (ey - HIT_PAD)..(ey + eh + HIT_PAD)) {
                selected = el
                if (btn == 1) {
                    el.locked = !el.locked
                    return true
                }
                if (btn == 0 && !el.locked) {
                    val onHandle = mx >= ex + ew - HANDLE_SIZE - 4f && my >= ey + eh - HANDLE_SIZE - 4f
                    if (onHandle) {
                        scaling = el
                        scaleStartMouseX = mx
                        scaleStartVal = el.getScale()
                    } else {
                        dragging = el
                        grabOffX = mx - ex
                        grabOffY = my - ey
                        lastDragMouseX = mx
                        lastDragMouseY = my
                    }
                    // Explicitly mark MC Screen dragging state so MouseHandler always dispatches mouseDragged
                    isDragging = true
                }
                return true
            }
        }
        selected = null
        dragging = null
        scaling = null
        isDragging = false
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val mxRaw = event.x().toFloat()
        val myRaw = event.y().toFloat()
        val mx = if (mxRaw.isFinite() && (mxRaw != 0f || myRaw != 0f)) mxRaw else lastDragMouseX + dx.toFloat()
        val my = if (myRaw.isFinite() && (mxRaw != 0f || myRaw != 0f)) myRaw else lastDragMouseY + dy.toFloat()
        lastDragMouseX = mx
        lastDragMouseY = my

        val sw = width.toFloat(); val sh = height.toFloat()

        scaling?.let { el ->
            val baseW = max(24f, el.lastW / max(0.2f, el.getScale()))
            val delta = (mx - scaleStartMouseX) / baseW
            el.setScale((scaleStartVal + delta).coerceIn(0.4f, 3.0f))
            return true
        }

        dragging?.let { el ->
            val ew = max(32f, el.lastW)
            val eh = max(18f, el.lastH)
            var nx = (mx - grabOffX).coerceIn(0f, max(0f, sw - ew))
            var ny = (my - grabOffY).coerceIn(0f, max(0f, sh - eh))
            snapLineX = null
            snapLineY = null

            val cx = nx + ew * 0.5f
            val cy = ny + eh * 0.5f
            when {
                abs(nx) < SNAP_DIST -> { nx = 0f; snapLineX = 0f }
                abs(nx + ew - sw) < SNAP_DIST -> { nx = max(0f, sw - ew); snapLineX = sw }
                abs(cx - sw * 0.5f) < SNAP_DIST -> { nx = max(0f, sw * 0.5f - ew * 0.5f); snapLineX = sw * 0.5f }
            }
            when {
                abs(ny) < SNAP_DIST -> { ny = 0f; snapLineY = 0f }
                abs(ny + eh - sh) < SNAP_DIST -> { ny = max(0f, sh - eh); snapLineY = sh }
                abs(cy - sh * 0.5f) < SNAP_DIST -> { ny = max(0f, sh * 0.5f - eh * 0.5f); snapLineY = sh * 0.5f }
            }
            el.setX(nx)
            el.setY(ny)
            return true
        }
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        dragging = null
        scaling = null
        snapLineX = null
        snapLineY = null
        isDragging = false
        return super.mouseReleased(event)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            closeEditor()
            return true
        }
        if (event.key() == InputConstants.KEY_R) {
            ModuleSouthsideHud.WatermarkGroup.apply { x = 8f; y = 8f; scale = 1f }
            ModuleSouthsideHud.ArrayListGroup.apply { x = max(10f, width - 120f); y = 6f; scale = 1f }
            ModuleSouthsideHud.TargetHudGroup.apply { x = width * 0.5f + 20f; y = height * 0.5f; scale = 1f }
            ModuleSouthsideHud.PotionGroup.apply { x = 8f; y = 140f; scale = 1f }
            ModuleSouthsideHud.ScoreboardGroup.apply { x = max(10f, width - 130f); y = 160f; scale = 1f }
            ModuleSouthsideHud.InventoryGroup.apply { x = 8f; y = 240f; scale = 1f }
            ModuleSouthsideHud.ItemHudGroup.apply { x = 8f; y = 330f; scale = 1f }
            ModuleSouthsideHud.NotificationsGroup.apply { x = max(10f, width - 165f); y = max(10f, height - 60f); scale = 1f }
            return true
        }
        return super.keyPressed(event)
    }

    private fun closeEditor() {
        isDragging = false
        mc.gui.setScreen(returnTo)
    }
}
