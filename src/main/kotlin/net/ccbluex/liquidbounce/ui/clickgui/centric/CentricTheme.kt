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
@file:Suppress("MagicNumber")

package net.ccbluex.liquidbounce.ui.clickgui.centric

import net.ccbluex.liquidbounce.features.module.modules.render.ModuleClickGui
import net.ccbluex.liquidbounce.ui.common.RiseThemeManager
import net.ccbluex.liquidbounce.utils.client.clientIdentifier
import net.minecraft.resources.Identifier
import kotlin.math.roundToInt

/**
 * Pixel-level metrics, live-adjustable color tokens, and supersampled icon registry for the
 * centered translucent frosted-glass ClickGUI (`Centric` style).
 */
object CentricTheme {

    // Exact outer panel geometry (`x=819..1581`, `y=307..773` at 2400x1080)
    const val PANEL_W = 763f
    const val PANEL_H = 467f
    const val PANEL_RADIUS = 10f
    const val SHADOW_SPREAD = 22f

    // Layout columns (`52 + 170 + 541 = 763`)
    const val RAIL_W = 52f
    const val SIDEBAR_X = RAIL_W
    const val SIDEBAR_W = 170f
    const val MAIN_X = RAIL_W + SIDEBAR_W
    const val MAIN_W = PANEL_W - MAIN_X

    // Header & search pill
    const val HEADER_H = 56f
    const val SEARCH_X = 598f
    const val SEARCH_Y = 14f
    const val SEARCH_W = 148f
    const val SEARCH_H = 28f
    const val SEARCH_R = 6f

    // Sidebar list geometry
    const val SIDEBAR_TITLE_X = 73f
    const val SIDEBAR_TITLE_Y = 20f
    const val MODULE_ROW_START_Y = 56f
    const val MODULE_ROW_PITCH = 46f
    const val MODULE_DOT_CX = 77f
    const val MODULE_DOT_D = 5.5f
    const val MODULE_LABEL_X = 89f

    // Rail icon geometry
    const val RAIL_ICON_CX = 26.5f
    const val RAIL_LOGO_CY = 25.5f
    const val RAIL_LOGO_SIZE = 15f
    const val RAIL_CAT_START_Y = 68f
    const val RAIL_CAT_STEP = 37f
    const val RAIL_ICON_SIZE = 14f
    const val RAIL_ACTIVE_BAR_X = 5f
    const val RAIL_ACTIVE_BAR_W = 2.6f
    const val RAIL_ACTIVE_BAR_H = 17f
    const val RAIL_UTIL_PALETTE_CY = 401f
    const val RAIL_UTIL_DOC_CY = 438f

    // Masonry 2-column content layout
    const val CONTENT_PAD_X = 16f
    const val CONTENT_PAD_TOP = 6f
    const val CONTENT_PAD_BOT = 14f
    const val COL_GAP = 16f
    const val COL_W = (MAIN_W - CONTENT_PAD_X * 2f - COL_GAP) * 0.5f // ~246.5f
    const val CARD_RADIUS = 7f
    const val CARD_PAD_X = 12f
    const val CARD_PAD_TOP = 10f
    const val CARD_PAD_BOT = 10f
    const val CARD_GAP_Y = 16f
    const val CARD_HEADER_H = 22f

    // Pixel-exact controls
    const val TOGGLE_W = 32f
    const val TOGGLE_H = 16f
    const val TOGGLE_KNOB_D = 11f
    const val TOGGLE_KNOB_INSET = 2.5f

    const val SLIDER_TRACK_H = 4f
    const val SLIDER_THUMB_D = 10f
    const val SLIDER_THUMB_HOVER_D = 11.5f

    const val CONTROL_PILL_H = 26f
    const val CONTROL_PILL_R = 6f
    const val ROW_H_TOGGLE = 30f
    const val ROW_H_TOGGLE_SUB = 38f
    const val ROW_H_SLIDER = 38f
    const val ROW_H_DROPDOWN = 34f
    const val ROW_H_KEYBIND = 34f

    private fun scaleRgb(argb: Int, factor: Float, alpha: Int = (argb ushr 24) and 0xFF): Int {
        val r = (((argb ushr 16) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        val g = (((argb ushr 8) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        val b = ((argb and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        return ((alpha and 0xFF) shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun brightenRgb(argb: Int, amount: Float, alpha: Int = 0xFF): Int {
        val r0 = (argb ushr 16) and 0xFF
        val g0 = (argb ushr 8) and 0xFF
        val b0 = argb and 0xFF
        val r = (r0 + (255 - r0) * amount).roundToInt().coerceIn(0, 255)
        val g = (g0 + (255 - g0) * amount).roundToInt().coerceIn(0, 255)
        val b = (b0 + (255 - b0) * amount).roundToInt().coerceIn(0, 255)
        return ((alpha and 0xFF) shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun withAlpha(argb: Int, alpha: Int): Int =
        ((alpha.coerceIn(0, 255)) shl 24) or (argb and 0x00FFFFFF)

    // Live-adjustable color palette driven by `ModuleClickGui` (and live Rise 6.9.95 wave/rainbow when synced)
    val ACCENT: Int
        get() = if (RiseThemeManager.syncWithPharos) {
            RiseThemeManager.activeTheme.accentArgb(0.0, 0.0, 0xFF)
        } else {
            withAlpha(ModuleClickGui.centricAccentColorValue.argb, 0xFF)
        }
    val ACCENT_BRIGHT: Int get() = brightenRgb(ACCENT, 0.14f, 0xFF)
    val ACCENT_DEEP: Int get() = scaleRgb(ACCENT, 0.84f, 0xFF)
    val ACCENT_TEXT: Int get() = brightenRgb(ACCENT, 0.08f, 0xFF)
    val ACCENT_GLOW_SOFT: Int
        get() = if (RiseThemeManager.syncWithPharos) {
            RiseThemeManager.activeTheme.secondArgb(0x44)
        } else {
            withAlpha(ModuleClickGui.centricGlowColorValue.argb, 0x44)
        }
    val GLOW_COLOR: Int
        get() = if (RiseThemeManager.syncWithPharos) {
            RiseThemeManager.activeTheme.secondArgb(0xFF)
        } else {
            withAlpha(ModuleClickGui.centricGlowColorValue.argb, 0xFF)
        }

    fun accentWithAlpha(alpha: Float): Int =
        withAlpha(ACCENT, (alpha.coerceIn(0f, 1f) * 255f).roundToInt())

    const val TEXT_TITLE = 0xFFF2F6F8.toInt()
    const val TEXT_PRIMARY = 0xFFE3E9ED.toInt()
    const val TEXT_MUTED = 0xFF8B98A1.toInt()
    const val TEXT_DIM = 0xFF69767E.toInt()
    const val TEXT_SEARCH_HINT = 0xFFE6ECEF.toInt()

    const val DOT_DISABLED = 0xFF636B70.toInt()
    const val ICON_INACTIVE = 0xFFD9DEE1.toInt()

    val PANEL_BASE: Int get() = withAlpha(ModuleClickGui.centricPanelColorValue.argb, 0xFF)
    val PANEL_FALLBACK_BG: Int
        get() = withAlpha(PANEL_BASE, (ModuleClickGui.centricOpacityValue * 255f).roundToInt().coerceIn(90, 255))
    val PANEL_RIM: Int
        get() = brightenRgb(ModuleClickGui.centricGlowColorValue.argb, 0.50f, 0x20)
    const val PANEL_SHADOW = 0xB802060A.toInt()

    val CARD_BG: Int get() = withAlpha(brightenRgb(PANEL_BASE, 0.05f), 0x22)
    val CARD_BORDER: Int get() = withAlpha(brightenRgb(PANEL_BASE, 0.14f), 0x10)

    val PILL_DARK_BG: Int get() = withAlpha(scaleRgb(PANEL_BASE, 0.72f), 0xD8)
    val PILL_DARK_HOVER: Int get() = withAlpha(brightenRgb(PANEL_BASE, 0.06f), 0xE6)
    const val PILL_BORDER = 0x00000000
    val PILL_FOCUS_BORDER: Int get() = withAlpha(ACCENT_BRIGHT, 0x99)

    val TOGGLE_OFF_BG: Int get() = brightenRgb(PANEL_BASE, 0.04f, 0xFF)
    val SLIDER_TRACK_BG: Int get() = brightenRgb(PANEL_BASE, 0.07f, 0xFF)
    const val KNOB_WHITE = 0xFFFFFFFF.toInt()
    const val KNOB_SHADOW = 0x44000000.toInt()

    const val DIVIDER_SUBTLE = 0x00000000
    val SCROLLBAR_THUMB: Int get() = withAlpha(brightenRgb(ACCENT, 0.45f), 0x48)

    val DROPDOWN_POPUP_BG: Int get() = withAlpha(scaleRgb(PANEL_BASE, 0.96f), 0xF5)
    val DROPDOWN_POPUP_BORDER: Int get() = brightenRgb(ModuleClickGui.centricGlowColorValue.argb, 0.52f, 0x26)
    val DROPDOWN_ITEM_HOVER: Int get() = withAlpha(ACCENT, 0x30)

    // 12 supersampled RGBA icons under `assets/liquidbounce/textures/ui/clickgui/centric/`
    val ICON_LOGO_PRISM: Identifier = clientIdentifier("textures/ui/clickgui/centric/logo_prism.png")
    val ICON_COMBAT: Identifier = clientIdentifier("textures/ui/clickgui/centric/cat_combat.png")
    val ICON_MOVEMENT: Identifier = clientIdentifier("textures/ui/clickgui/centric/cat_movement.png")
    val ICON_RENDER: Identifier = clientIdentifier("textures/ui/clickgui/centric/cat_render.png")
    val ICON_PLAYER: Identifier = clientIdentifier("textures/ui/clickgui/centric/cat_player.png")
    val ICON_MISC: Identifier = clientIdentifier("textures/ui/clickgui/centric/cat_misc.png")
    val ICON_WORLD: Identifier = clientIdentifier("textures/ui/clickgui/centric/cat_world.png")
    val ICON_PALETTE: Identifier = clientIdentifier("textures/ui/clickgui/centric/util_palette.png")
    val ICON_DOCUMENT: Identifier = clientIdentifier("textures/ui/clickgui/centric/util_document.png")
    val ICON_SEARCH: Identifier = clientIdentifier("textures/ui/clickgui/centric/icon_search.png")
    val ICON_RESET: Identifier = clientIdentifier("textures/ui/clickgui/centric/icon_reset.png")
    val ICON_CHEVRON_DOWN: Identifier = clientIdentifier("textures/ui/clickgui/centric/icon_chevron_down.png")
}
