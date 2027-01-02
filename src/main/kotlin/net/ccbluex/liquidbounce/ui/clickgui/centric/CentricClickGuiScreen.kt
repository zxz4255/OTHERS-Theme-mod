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
@file:Suppress("MagicNumber", "LongMethod", "TooManyFunctions", "CognitiveComplexMethod", "CyclomaticComplexMethod")

package net.ccbluex.liquidbounce.ui.clickgui.centric

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.config.types.BindValue
import net.ccbluex.liquidbounce.config.types.RangedValue
import net.ccbluex.liquidbounce.config.types.Value
import net.ccbluex.liquidbounce.config.types.ValueType
import net.ccbluex.liquidbounce.config.types.group.ModeValueGroup
import net.ccbluex.liquidbounce.config.types.group.ToggleableValueGroup
import net.ccbluex.liquidbounce.config.types.group.ValueGroup
import net.ccbluex.liquidbounce.config.types.list.ChoiceListValue
import net.ccbluex.liquidbounce.config.types.list.MultiChoiceListValue
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleCategory
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleClickGui
import net.ccbluex.liquidbounce.ui.common.RiseKeyColor
import net.ccbluex.liquidbounce.ui.common.RiseTheme
import net.ccbluex.liquidbounce.ui.common.RiseThemeManager
import net.ccbluex.liquidbounce.render.copyPosePooled
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.gui.element.CentricPanelGuiElementRenderState
import net.ccbluex.liquidbounce.ui.clickgui.ClickGuiLayoutStore
import net.ccbluex.liquidbounce.ui.clickgui.TabbedClickGuiScreen
import net.ccbluex.liquidbounce.ui.clickgui.glass.ClickGuiGlassBackdrop
import net.ccbluex.liquidbounce.ui.clickgui.setting.SettingNode
import net.ccbluex.liquidbounce.ui.clickgui.setting.SettingOverlayManager
import net.ccbluex.liquidbounce.ui.clickgui.setting.SettingRenderer
import net.ccbluex.liquidbounce.ui.clickgui.setting.TextSettingCodec
import net.ccbluex.liquidbounce.ui.common.UiAnimation
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.ui.common.UiPalette
import net.ccbluex.liquidbounce.ui.common.UiTextEditState
import net.ccbluex.liquidbounce.ui.common.UiTextUtils
import net.ccbluex.liquidbounce.ui.common.UiTooltipManager
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.input.InputBind
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.PreeditEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import java.awt.Color
import java.text.Collator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 100% pixel-faithful centered translucent teal-navy Pharos / Centric ClickGUI screen,
 * with full desktop + Android PojavLauncher touchscreen interaction parity across all
 * 23 `ValueType`s, nested subgroups, inline numeric/hex/text editors, IME input, and
 * touch/scrollbar scrolling matching the other ClickGUI styles.
 */
class CentricClickGuiScreen : Screen(Component.literal("ClickGUI")) {

    private data class RailTab(
        val id: String,
        val title: String,
        val icon: Identifier,
        val categories: List<ModuleCategory>,
    )

    private val railTabs = listOf(
        RailTab("combat", "Combat", CentricTheme.ICON_COMBAT, listOf(ModuleCategories.COMBAT)),
        RailTab("movement", "Movement", CentricTheme.ICON_MOVEMENT, listOf(ModuleCategories.MOVEMENT)),
        RailTab("render", "Render", CentricTheme.ICON_RENDER, listOf(ModuleCategories.RENDER)),
        RailTab("player", "Player", CentricTheme.ICON_PLAYER, listOf(ModuleCategories.PLAYER)),
        RailTab(
            "misc",
            "Misc",
            CentricTheme.ICON_MISC,
            listOf(ModuleCategories.MISC, ModuleCategories.EXPLOIT, ModuleCategories.FUN),
        ),
        RailTab("world", "World", CentricTheme.ICON_WORLD, listOf(ModuleCategories.WORLD)),
    )

    private sealed interface SettingCard {
        val id: String
        val title: String
        val values: List<Value<*>>
        val onReset: () -> Unit

        class GroupCard(
            override val id: String,
            override val title: String,
            override val values: List<Value<*>>,
            override val onReset: () -> Unit,
            val toggleGroup: ToggleableValueGroup? = null,
            val modeGroup: ModeValueGroup<*>? = null,
        ) : SettingCard

        class BindCard(
            val module: ClientModule,
        ) : SettingCard {
            override val id = "bind:${module.name}"
            override val title = UiLocalization.text("Bind", "快捷键")
            override val values = emptyList<Value<*>>()
            override val onReset = {
                module.bindValue.set(InputBind.UNBOUND)
            }
        }
    }

    private class OpenDropdown(
        val key: String,
        val x: Float,
        val y: Float,
        val width: Float,
        val options: List<String>,
        val current: String,
        val onSelect: (Int) -> Unit,
        var scroll: Float = 0f,
    )

    private class OpenColorPicker(
        val key: String,
        val label: String,
        val value: Value<Color4b>,
        val anchorX: Float,
        val anchorY: Float,
        var hue: Float,
        var sat: Float,
        var bri: Float,
        var alpha: Float,
    ) {
        val hexEditor = UiTextEditState(
            initialText = formatHex(value.get()),
            maxLength = 9,
            onChanged = { raw -> tryApplyHex(raw) },
            onCommit = { raw -> tryApplyHex(raw) },
        )

        fun apply() {
            val rgb = Color.HSBtoRGB(hue.coerceIn(0f, 1f), sat.coerceIn(0f, 1f), bri.coerceIn(0f, 1f))
            val r = (rgb ushr 16) and 0xFF
            val g = (rgb ushr 8) and 0xFF
            val b = rgb and 0xFF
            val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val next = Color4b(r, g, b, a)
            value.set(next)
            hexEditor.setTextExternal(formatHex(next))
        }

        fun tryApplyHex(raw: String) {
            val clean = raw.trim().removePrefix("#")
            if (clean.length != 6 && clean.length != 8) return
            val parsed = clean.toLongOrNull(16) ?: return
            val c = if (clean.length == 6) {
                Color4b(
                    ((parsed ushr 16) and 0xFF).toInt(),
                    ((parsed ushr 8) and 0xFF).toInt(),
                    (parsed and 0xFF).toInt(),
                    (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255),
                )
            } else {
                Color4b(
                    ((parsed ushr 16) and 0xFF).toInt(),
                    ((parsed ushr 8) and 0xFF).toInt(),
                    (parsed and 0xFF).toInt(),
                    ((parsed ushr 24) and 0xFF).toInt(),
                )
            }
            val hsb = Color.RGBtoHSB(c.r, c.g, c.b, null)
            hue = hsb[0]
            sat = hsb[1]
            bri = hsb[2]
            alpha = c.a / 255f
            value.set(c)
        }

        fun currentArgb(): Int {
            val rgb = Color.HSBtoRGB(hue.coerceIn(0f, 1f), sat.coerceIn(0f, 1f), bri.coerceIn(0f, 1f))
            val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            return (a shl 24) or (rgb and 0x00FFFFFF)
        }

        companion object {
            fun formatHex(c: Color4b): String =
                String.format(Locale.ROOT, "#%02X%02X%02X%02X", c.a, c.r, c.g, c.b)
        }
    }

    private data class SliderDrag(
        val value: RangedValue<*>,
        val trackX: Float,
        val trackW: Float,
        var isUpper: Boolean,
        val isRange: Boolean,
    )

    private data class HitRect(val x: Float, val y: Float, val w: Float, val h: Float) {
        fun contains(mx: Float, my: Float) = mx >= x && mx <= x + w && my >= y && my <= y + h
    }

    private data class ModuleRowHit(
        val rowRect: HitRect,
        val chevronRect: HitRect,
        val module: ClientModule,
        val hasSettings: Boolean,
    )

    private data class TextEditorEntry(
        val rect: HitRect,
        val editor: UiTextEditState,
        val fontSize: Float,
        val weight: UiFontWeight,
        val padX: Float,
    )

    private data class DelegatedNodeHit(
        val rect: HitRect,
        val node: SettingNode,
    )

    /** Session-persistent cache preserving Pharos layout, selection, scrolls, and filters across closes. */
    private object CentricStateCache {
        var activeRailIdx = 0
        var themePanelActive = false
        var activeRiseKeyFilter: RiseKeyColor? = null
        var selectedModuleName: String? = null
        var searchText = ""
        var sidebarScroll = 0f
        var mainScroll = 0f
        val expandedMultiChoose = HashSet<String>()
    }

    private data class ClickRipple(
        val x: Float,
        val y: Float,
        var progress: Float = 0f,
    )

    // Active navigation state (persisted via CentricStateCache)
    private var activeRailIdx = CentricStateCache.activeRailIdx
    private var themePanelActive = CentricStateCache.themePanelActive
    private var activeRiseKeyFilter: RiseKeyColor? = CentricStateCache.activeRiseKeyFilter
    private var selectedModule: ClientModule? = null
    private var searchHighlightIdx = 0
    private val zhCollator: Collator = Collator.getInstance(Locale.CHINA)

    // Unified IME-aware search editor matching TabbedClickGuiScreen / ClickGuiTabView
    private val searchEditor = UiTextEditState(
        initialText = CentricStateCache.searchText,
        maxLength = 128,
        onChanged = {
            CentricStateCache.searchText = it
            searchHighlightIdx = 0
            sidebarScrollTarget = 0f
        },
    )

    // Cached text editors for ValueType.TEXT settings & inline slider numeric editing
    private val textSettingEditors = HashMap<String, UiTextEditState>()
    private var activeInlineNumericKey: String? = null
    private var activeInlineNumericEditor: UiTextEditState? = null
    private val expandedMultiChoose get() = CentricStateCache.expandedMultiChoose

    // Smooth open/close + click ripple animations
    private var closing = false
    private var closeAnim = 0f
    private val clickRipples = ArrayList<ClickRipple>()

    // Scroll states + touch/mouse drag-scrolling + scrollbar thumb dragging
    private var sidebarScroll = 0f
    private var sidebarScrollTarget = 0f
    private var sidebarContentH = 0f
    private var draggingSidebarScrollbar = false
    private var sidebarScrollbarGrabOffsetY = 0f
    private var sidebarDragCandidate = false
    private var sidebarDragScrolling = false
    private var sidebarDragStartY = 0f
    private var sidebarDragStartScroll = 0f
    private var pendingSidebarAction: (() -> Unit)? = null

    private var mainScroll = 0f
    private var mainScrollTarget = 0f
    private var mainContentH = 0f
    private var draggingMainScrollbar = false
    private var mainScrollbarGrabOffsetY = 0f
    private var mainDragCandidate = false
    private var mainDragScrolling = false
    private var mainDragStartY = 0f
    private var mainDragStartScroll = 0f
    private var pendingMainAction: (() -> Unit)? = null

    private var dropdownDragCandidate = false
    private var dropdownDragScrolling = false
    private var dropdownDragStartY = 0f
    private var dropdownDragStartScroll = 0f
    private var pendingDropdownOptionIdx: Int = -1

    private var activeDelegatedNode: SettingNode? = null

    // Smooth animation state
    private var lastFrameNanos = System.nanoTime()
    private var openAnim = 0f
    private var indicatorYAnim = CentricTheme.RAIL_CAT_START_Y
    private val toggleAnims = HashMap<String, Float>()
    private val moduleDotAnims = HashMap<String, Float>()
    private val resetSpinAnims = HashMap<String, Float>()

    // Active interactive widgets
    private var openDropdown: OpenDropdown? = null
    private var openColorPicker: OpenColorPicker? = null
    private var activeColorChannel = -1 // 0=SV square, 1=Hue, 2=Alpha
    private var activeSliderDrag: SliderDrag? = null
    private var listeningBindModule: ClientModule? = null
    private var listeningBindValue: BindValue? = null
    private var listeningKeyValue: Value<InputConstants.Key>? = null

    // Hit maps rebuilt every render pass (in panel-local reference coordinates)
    private val hitRailTabs = ArrayList<Pair<HitRect, Int>>()
    private var hitPaletteBtn = HitRect(0f, 0f, 0f, 0f)
    private var hitDocBtn = HitRect(0f, 0f, 0f, 0f)
    private var hitLogoBtn = HitRect(0f, 0f, 0f, 0f)
    private var hitSearchPill = HitRect(0f, 0f, 0f, 0f)
    private var hitSearchClear = HitRect(0f, 0f, 0f, 0f)
    private val hitModuleRows = ArrayList<ModuleRowHit>()
    private val hitResetBtns = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitToggles = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitSliders = ArrayList<Pair<HitRect, SliderDrag>>()
    private val hitSliderRightReset = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitInlineNumbers = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitDropdowns = ArrayList<Triple<HitRect, () -> Unit, () -> Unit>>() // rect, leftOpen, rightCycle
    private val hitBindButtons = ArrayList<Triple<HitRect, () -> Unit, () -> Unit>>() // rect, leftListen, rightClear
    private val hitChips = ArrayList<Triple<HitRect, () -> Unit, (() -> Unit)?>>() // rect, leftClick, rightClick
    private val hitColors = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitTextEditors = ArrayList<TextEditorEntry>()
    private val hitDelegatedNodes = ArrayList<DelegatedNodeHit>()

    // Exact rendered screen-to-panel transform (matches openAnim zoom 1:1!)
    private var panelScale = 0.5f
    private var activeScale = 0.5f
    private var activeOriginX = 0f
    private var activeOriginY = 0f

    init {
        ClickGuiLayoutStore.ensureLoaded()
        SettingRenderer.prepareForOpen()
        val defaultMods = modulesForActiveView()
        val savedName = CentricStateCache.selectedModuleName
        selectedModule = (if (savedName != null) defaultMods.firstOrNull { it.name == savedName } else null)
            ?: defaultMods.firstOrNull { it.name.equals("AimAssist", ignoreCase = true) }
            ?: defaultMods.firstOrNull()
        sidebarScroll = CentricStateCache.sidebarScroll
        sidebarScrollTarget = CentricStateCache.sidebarScroll
        mainScroll = CentricStateCache.mainScroll
        mainScrollTarget = CentricStateCache.mainScroll
    }

    private fun saveCentricState() {
        CentricStateCache.activeRailIdx = activeRailIdx
        CentricStateCache.themePanelActive = themePanelActive
        CentricStateCache.activeRiseKeyFilter = activeRiseKeyFilter
        CentricStateCache.selectedModuleName = selectedModule?.name
        CentricStateCache.searchText = searchEditor.text
        CentricStateCache.sidebarScroll = sidebarScrollTarget
        CentricStateCache.mainScroll = mainScrollTarget
    }

    override fun onClose() {
        if (!closing) {
            saveCentricState()
            closing = true
            closeAnim = 0f
        }
    }

    override fun init() {
        super.init()
        if (ModuleClickGui.searchBarAutoFocusValue && SettingOverlayManager.activeTextInput == null) {
            SettingOverlayManager.focusTextInput(searchEditor, selectAll = false)
        }
        SettingOverlayManager.syncNativeTextInputFocus(this)
    }

    fun isTyping(): Boolean =
        SettingOverlayManager.isCapturingKeyboard ||
            searchEditor.focused ||
            listeningBindModule != null ||
            listeningBindValue != null ||
            listeningKeyValue != null

    private fun computePanelTransform() {
        val desiredScale = 0.5f * ModuleClickGui.scaleValue
        val maxFitW = (width - 24f) / CentricTheme.PANEL_W
        val maxFitH = (height - 24f) / CentricTheme.PANEL_H
        panelScale = min(desiredScale, min(maxFitW, maxFitH)).coerceIn(0.28f, 1.25f)
        activeScale = panelScale * (0.96f + 0.04f * openAnim)
        activeOriginX = (width - CentricTheme.PANEL_W * activeScale) * 0.5f
        activeOriginY = (height - CentricTheme.PANEL_H * activeScale) * 0.5f
    }

    private fun toLocalX(screenX: Double): Float = ((screenX.toFloat() - activeOriginX) / max(0.05f, activeScale))
    private fun toLocalY(screenY: Double): Float = ((screenY.toFloat() - activeOriginY) / max(0.05f, activeScale))

    private fun matchesAcronym(queryLower: String, rawCamelName: String): Boolean {
        if (queryLower.length < 2) return false
        val initials = buildString {
            rawCamelName.forEachIndexed { i, c ->
                if (i == 0 || c.isUpperCase() || c.isDigit()) {
                    append(c.lowercaseChar())
                }
            }
        }
        return initials.contains(queryLower)
    }

    private fun sortModulesLocalized(mods: List<ClientModule>): List<ClientModule> {
        return if (UiLocalization.isChinese) {
            mods.sortedWith { a, b ->
                val za = UiLocalization.moduleName(a.name)
                val zb = UiLocalization.moduleName(b.name)
                val cmp = zhCollator.compare(za, zb)
                if (cmp != 0) cmp else a.name.compareTo(b.name, ignoreCase = true)
            }
        } else {
            mods.sortedWith { a, b ->
                val ea = UiTextUtils.formatEnglishName(a.name)
                val eb = UiTextUtils.formatEnglishName(b.name)
                val cmp = String.CASE_INSENSITIVE_ORDER.compare(ea, eb)
                if (cmp != 0) cmp else a.name.compareTo(b.name, ignoreCase = true)
            }
        }
    }

    private fun modulesForActiveView(): List<ClientModule> {
        val query = searchEditor.text.trim()
        if (query.isNotEmpty()) {
            val qLower = query.lowercase(Locale.ROOT)
            return ModuleManager
                .filter { mod ->
                    UiLocalization.matchesQuery(query, mod.name) ||
                        matchesAcronym(qLower, mod.name) ||
                        mod.aliases.any { UiLocalization.matchesQuery(query, it) }
                }
                .sortedWith(
                    compareBy<ClientModule> {
                        !it.name.startsWith(query, ignoreCase = true) &&
                            !UiLocalization.moduleName(it.name).startsWith(query, ignoreCase = true)
                    }.thenBy { it.name.lowercase(Locale.ROOT) }
                )
        }
        val tab = railTabs[activeRailIdx.coerceIn(0, railTabs.lastIndex)]
        return sortModulesLocalized(ModuleManager.filter { it.category in tab.categories })
    }

    private fun moduleHasConfigurableSettings(module: ClientModule): Boolean {
        return module.inner.any { v ->
            !v.notAnOption &&
                v !== module.bindValue &&
                v !== module.enabledValue &&
                !v.name.equals("Hidden", ignoreCase = true) &&
                v.visibleCondition.asBoolean
        } || !module.disableActivation
    }

    private fun selectModuleForInspection(mod: ClientModule) {
        themePanelActive = false
        openDropdown = null
        openColorPicker = null
        SettingOverlayManager.closeDropdown()
        activeInlineNumericKey = null
        selectedModule = mod
        mainScrollTarget = 0f
        mainScroll = 0f
    }

    private fun buildCardsFor(module: ClientModule): List<SettingCard> {
        val cards = ArrayList<SettingCard>()
        val looseValues = ArrayList<Value<*>>()

        for (v in module.inner) {
            if (v.notAnOption || v === module.bindValue || v === module.enabledValue || v.name.equals("Hidden", ignoreCase = true)) continue
            if (!v.visibleCondition.asBoolean) continue
            when (v) {
                is ToggleableValueGroup -> {
                    val sub = v.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    cards.add(
                        SettingCard.GroupCard(
                            id = "${module.name}:${v.name}",
                            title = UiLocalization.displayName(v.name),
                            values = sub,
                            toggleGroup = v,
                            onReset = { v.restore() },
                        )
                    )
                }
                is ModeValueGroup<*> -> {
                    val sub = v.activeMode.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    cards.add(
                        SettingCard.GroupCard(
                            id = "${module.name}:${v.name}",
                            title = UiLocalization.displayName(v.name),
                            values = sub,
                            modeGroup = v,
                            onReset = { v.restore() },
                        )
                    )
                }
                is ValueGroup -> {
                    val sub = v.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    if (sub.isNotEmpty()) {
                        cards.add(
                            SettingCard.GroupCard(
                                id = "${module.name}:${v.name}",
                                title = UiLocalization.displayName(v.name),
                                values = sub,
                                onReset = { v.restore() },
                            )
                        )
                    }
                }
                else -> looseValues.add(v)
            }
        }

        if (looseValues.isNotEmpty()) {
            cards.add(
                0,
                SettingCard.GroupCard(
                    id = "${module.name}:General",
                    title = UiLocalization.text("General", "通用设置"),
                    values = looseValues,
                    onReset = { looseValues.forEach { it.restore() } },
                )
            )
        }

        if (!module.disableActivation) {
            cards.add(SettingCard.BindCard(module))
        }
        return cards
    }

    override fun isPauseScreen(): Boolean = false

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        // Rendered directly over the live world through `centric_panel.fsh` frosted glass shader.
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        val now = System.nanoTime()
        val dt = ((now - lastFrameNanos) * 1.0e-9).toFloat().coerceIn(0.001f, 0.05f)
        lastFrameNanos = now

        if (closing) {
            closeAnim = (closeAnim + dt / 0.19f).coerceIn(0f, 1f)
            val smooth = closeAnim * closeAnim * (3f - 2f * closeAnim)
            openAnim = (1f - smooth).coerceAtLeast(0f)
            if (closeAnim >= 1f) {
                ModuleClickGui.closeClickGuiScreen()
                return
            }
        } else {
            openAnim = UiAnimation.expLerp(openAnim, 1f, 16f, dt)
        }
        computePanelTransform()

        // Smooth scroll inertia
        val sideClipTop = CentricTheme.MODULE_ROW_START_Y - 4f
        val sideClipH = CentricTheme.PANEL_H - sideClipTop - 6f
        val maxSideScroll = max(0f, sidebarContentH - sideClipH)
        sidebarScrollTarget = sidebarScrollTarget.coerceIn(0f, maxSideScroll)
        sidebarScroll = if (draggingSidebarScrollbar || sidebarDragScrolling) {
            sidebarScrollTarget
        } else {
            UiAnimation.expLerp(sidebarScroll, sidebarScrollTarget, 18f, dt).coerceIn(0f, maxSideScroll)
        }

        val mainClipTop = CentricTheme.HEADER_H
        val mainClipH = CentricTheme.PANEL_H - mainClipTop - 6f
        val maxMainScroll = max(0f, mainContentH - mainClipH)
        mainScrollTarget = mainScrollTarget.coerceIn(0f, maxMainScroll)
        mainScroll = if (draggingMainScrollbar || mainDragScrolling) {
            mainScrollTarget
        } else {
            UiAnimation.expLerp(mainScroll, mainScrollTarget, 18f, dt).coerceIn(0f, maxMainScroll)
        }

        // Smooth indicator pill travel
        val targetIndY = if (themePanelActive) {
            CentricTheme.RAIL_UTIL_PALETTE_CY
        } else {
            CentricTheme.RAIL_CAT_START_Y + activeRailIdx * CentricTheme.RAIL_CAT_STEP
        }
        indicatorYAnim = UiAnimation.expLerp(indicatorYAnim, targetIndY, 20f, dt)

        // Step reset icon spins
        val spinKeys = resetSpinAnims.keys.toList()
        for (k in spinKeys) {
            val cur = resetSpinAnims[k] ?: 0f
            val next = cur + dt * 4.2f
            if (next >= 1f) resetSpinAnims.remove(k) else resetSpinAnims[k] = next
        }

        // Request live blurred world backdrop (matches day/night glass translucency!)
        val glassSetup = ClickGuiGlassBackdrop.request(blurStrength = 1.65f, vibrance = 1.04f)

        // Clear per-frame hit registries
        hitRailTabs.clear()
        hitModuleRows.clear()
        hitResetBtns.clear()
        hitToggles.clear()
        hitSliders.clear()
        hitSliderRightReset.clear()
        hitInlineNumbers.clear()
        hitDropdowns.clear()
        hitBindButtons.clear()
        hitChips.clear()
        hitColors.clear()
        hitTextEditors.clear()
        hitDelegatedNodes.clear()

        UiTooltipManager.beginFrame()

        // Subtle screen vignette glaze matching screenshots
        UiDraw.currentCanvasScale = 1f
        UiDraw.fillBox(graphics, 0f, 0f, width.toFloat(), height.toFloat(), 0x1A02060A)

        val lmx = toLocalX(mouseX.toDouble())
        val lmy = toLocalY(mouseY.toDouble())
        val hasPopupOpen = openDropdown != null || openColorPicker != null || SettingOverlayManager.hasOpenDropdown
        val bgMx = if (hasPopupOpen) -10000f else lmx
        val bgMy = if (hasPopupOpen) -10000f else lmy

        UiDraw.currentCanvasScale = activeScale
        graphics.pose().pushMatrix()
        graphics.pose().translate(activeOriginX, activeOriginY)
        graphics.pose().scale(activeScale, activeScale)

        try {
            // 1. Custom GLSL frosted live-color-adjustable glass panel (`centric_panel.fsh`)
            if (glassSetup != null) {
                val pad = CentricTheme.SHADOW_SPREAD * 2.6f + 6f
                graphics.guiRenderState.addGuiElement(
                    CentricPanelGuiElementRenderState(
                        0f, 0f, CentricTheme.PANEL_W, CentricTheme.PANEL_H,
                        CentricTheme.PANEL_RADIUS,
                        CentricTheme.PANEL_BASE,
                        ModuleClickGui.centricOpacityValue * openAnim,
                        ModuleClickGui.centricWorldBleedValue,
                        CentricTheme.GLOW_COLOR,
                        ModuleClickGui.centricGlowStrengthValue,
                        CentricTheme.PANEL_RIM,
                        1.0f,
                        CentricTheme.PANEL_SHADOW,
                        CentricTheme.SHADOW_SPREAD,
                        glassSetup,
                        graphics.copyPosePooled(),
                        graphics.scissorStack.peek(),
                        graphics.getBounds(-pad, -pad, CentricTheme.PANEL_W + pad, CentricTheme.PANEL_H + pad),
                    )
                )
            } else {
                UiDraw.fillBox(
                    graphics, 0f, 0f, CentricTheme.PANEL_W, CentricTheme.PANEL_H,
                    CentricTheme.PANEL_FALLBACK_BG,
                    radius = CentricTheme.PANEL_RADIUS,
                    borderColor = CentricTheme.PANEL_RIM,
                    borderWidth = 1f,
                    shadowColor = CentricTheme.PANEL_SHADOW,
                    shadowBlur = 18f,
                )
            }

            // 2. Render Left Icon Rail
            renderRail(graphics, bgMx, bgMy)

            // 3. Render Module Sidebar (or Search Results)
            val viewMods = modulesForActiveView()
            if (selectedModule == null && viewMods.isNotEmpty() && !themePanelActive) {
                selectedModule = viewMods.first()
            }
            renderSidebar(graphics, viewMods, bgMx, bgMy, dt)

            // 4. Render Main Content Header + Interactive Search Pill
            val activeMod = if (themePanelActive) ModuleClickGui else (selectedModule ?: viewMods.firstOrNull())
            renderHeader(graphics, activeMod, bgMx, bgMy)

            // 5. Render Balanced 2-Column Masonry Cards
            if (activeMod != null) {
                renderMasonryBody(graphics, activeMod, bgMx, bgMy, dt)
            }

            // 5.5 Tactile click ripple animations (clipped cleanly inside panel bounds)
            if (clickRipples.isNotEmpty()) {
                UiDraw.withCssScissor(graphics, 0f, 0f, CentricTheme.PANEL_W, CentricTheme.PANEL_H) {
                    val it = clickRipples.iterator()
                    while (it.hasNext()) {
                        val rip = it.next()
                        rip.progress += dt / 0.34f
                        if (rip.progress >= 1f) {
                            it.remove()
                            continue
                        }
                        val ease = 1f - (1f - rip.progress) * (1f - rip.progress) * (1f - rip.progress)
                        val r = 6f + ease * 32f
                        val a = (1f - rip.progress) * 0.24f
                        UiDraw.fillBox(
                            graphics,
                            rip.x - r, rip.y - r, r * 2f, r * 2f,
                            CentricTheme.accentWithAlpha(a),
                            radius = r,
                        )
                    }
                }
            }

            // 6. Floating frosted overlays above all cards
            SettingOverlayManager.renderDropdownOverlay(
                graphics, lmx, lmy, CentricTheme.PANEL_W, CentricTheme.PANEL_H, dt
            )
            openDropdown?.let { dd ->
                renderDropdownOverlay(graphics, dd, lmx, lmy)
            }
            openColorPicker?.let { cp ->
                renderColorPickerOverlay(graphics, cp, lmx, lmy)
            }
            UiTooltipManager.render(graphics, CentricTheme.PANEL_W, CentricTheme.PANEL_H)
        } finally {
            graphics.pose().popMatrix()
            UiDraw.currentCanvasScale = 1f
        }
    }

    private fun renderRail(ctx: GuiGraphicsExtractor, mx: Float, my: Float) {
        val logoR = HitRect(
            CentricTheme.RAIL_ICON_CX - 14f, CentricTheme.RAIL_LOGO_CY - 14f, 28f, 28f
        )
        hitLogoBtn = logoR
        UiDraw.drawTextureRect(
            ctx, CentricTheme.ICON_LOGO_PRISM,
            CentricTheme.RAIL_ICON_CX - CentricTheme.RAIL_LOGO_SIZE * 0.5f,
            CentricTheme.RAIL_LOGO_CY - CentricTheme.RAIL_LOGO_SIZE * 0.5f,
            CentricTheme.RAIL_LOGO_SIZE, CentricTheme.RAIL_LOGO_SIZE,
            0xFFFFFFFF.toInt(),
        )

        // Glowing cyan vertical active indicator pill on left panel edge
        UiDraw.fillBox(
            ctx,
            CentricTheme.RAIL_ACTIVE_BAR_X - 1f,
            indicatorYAnim - CentricTheme.RAIL_ACTIVE_BAR_H * 0.5f - 1f,
            CentricTheme.RAIL_ACTIVE_BAR_W + 2f,
            CentricTheme.RAIL_ACTIVE_BAR_H + 2f,
            CentricTheme.ACCENT_GLOW_SOFT,
            radius = 2.5f,
        )
        UiDraw.fillBox(
            ctx,
            CentricTheme.RAIL_ACTIVE_BAR_X,
            indicatorYAnim - CentricTheme.RAIL_ACTIVE_BAR_H * 0.5f,
            CentricTheme.RAIL_ACTIVE_BAR_W,
            CentricTheme.RAIL_ACTIVE_BAR_H,
            CentricTheme.ACCENT_BRIGHT,
            radius = CentricTheme.RAIL_ACTIVE_BAR_W * 0.5f,
        )

        // 6 Category icons
        railTabs.forEachIndexed { idx, tab ->
            val cy = CentricTheme.RAIL_CAT_START_Y + idx * CentricTheme.RAIL_CAT_STEP
            val hit = HitRect(CentricTheme.RAIL_ICON_CX - 16f, cy - 15f, 32f, 30f)
            hitRailTabs.add(hit to idx)
            val isActive = !themePanelActive && activeRailIdx == idx && searchEditor.text.isBlank()
            val hovered = hit.contains(mx, my)
            if (hovered) {
                UiTooltipManager.request(
                    UiLocalization.categoryName(tab.title),
                    hit.x + hit.w + 4f,
                    cy,
                    hit.x,
                    CentricTheme.PANEL_W,
                )
            }
            val tint = when {
                isActive -> CentricTheme.ACCENT_BRIGHT
                hovered -> 0xFFFFFFFF.toInt()
                else -> CentricTheme.ICON_INACTIVE
            }
            UiDraw.drawTextureRect(
                ctx, tab.icon,
                CentricTheme.RAIL_ICON_CX - CentricTheme.RAIL_ICON_SIZE * 0.5f,
                cy - CentricTheme.RAIL_ICON_SIZE * 0.5f,
                CentricTheme.RAIL_ICON_SIZE, CentricTheme.RAIL_ICON_SIZE,
                tint,
            )
        }

        // Bottom Utility #1: Palette (Theme / Right-click: Global Settings)
        val palHit = HitRect(CentricTheme.RAIL_ICON_CX - 16f, CentricTheme.RAIL_UTIL_PALETTE_CY - 15f, 32f, 30f)
        hitPaletteBtn = palHit
        val palHovered = palHit.contains(mx, my)
        if (palHovered) {
            UiTooltipManager.request(
                UiLocalization.text("ClickGUI Style & Theme (Right-click: Global Settings)", "界面样式与主题（右键打开全局设置）"),
                palHit.x + palHit.w + 4f,
                CentricTheme.RAIL_UTIL_PALETTE_CY,
                palHit.x,
                CentricTheme.PANEL_W,
            )
        }
        val palTint = when {
            themePanelActive -> CentricTheme.ACCENT_BRIGHT
            palHovered -> 0xFFFFFFFF.toInt()
            else -> CentricTheme.ICON_INACTIVE
        }
        UiDraw.drawTextureRect(
            ctx, CentricTheme.ICON_PALETTE,
            CentricTheme.RAIL_ICON_CX - CentricTheme.RAIL_ICON_SIZE * 0.5f,
            CentricTheme.RAIL_UTIL_PALETTE_CY - CentricTheme.RAIL_ICON_SIZE * 0.5f,
            CentricTheme.RAIL_ICON_SIZE, CentricTheme.RAIL_ICON_SIZE,
            palTint,
        )

        // Bottom Utility #2: Document (HUD Editor)
        val docHit = HitRect(CentricTheme.RAIL_ICON_CX - 16f, CentricTheme.RAIL_UTIL_DOC_CY - 15f, 32f, 30f)
        hitDocBtn = docHit
        val docHovered = docHit.contains(mx, my)
        if (docHovered) {
            UiTooltipManager.request(
                UiLocalization.text("HUD Editor", "HUD 编辑器"),
                docHit.x + docHit.w + 4f,
                CentricTheme.RAIL_UTIL_DOC_CY,
                docHit.x,
                CentricTheme.PANEL_W,
            )
        }
        UiDraw.drawTextureRect(
            ctx, CentricTheme.ICON_DOCUMENT,
            CentricTheme.RAIL_ICON_CX - CentricTheme.RAIL_ICON_SIZE * 0.5f,
            CentricTheme.RAIL_UTIL_DOC_CY - CentricTheme.RAIL_ICON_SIZE * 0.5f,
            CentricTheme.RAIL_ICON_SIZE, CentricTheme.RAIL_ICON_SIZE,
            if (docHovered) 0xFFFFFFFF.toInt() else CentricTheme.ICON_INACTIVE,
        )
    }

    private fun renderSidebar(
        ctx: GuiGraphicsExtractor,
        mods: List<ClientModule>,
        mx: Float,
        my: Float,
        dt: Float,
    ) {
        val headerTitle = when {
            searchEditor.text.isNotBlank() -> UiLocalization.text("Search Results", "搜索结果")
            themePanelActive -> UiLocalization.text("Theme", "界面主题")
            else -> UiLocalization.categoryName(railTabs[activeRailIdx].title)
        }
        UiDraw.drawText(
            ctx, headerTitle,
            CentricTheme.SIDEBAR_TITLE_X, CentricTheme.SIDEBAR_TITLE_Y,
            13.8f, CentricTheme.TEXT_TITLE, UiFontWeight.SEMIBOLD,
        )

        val clipTop = CentricTheme.MODULE_ROW_START_Y - 4f
        val clipH = CentricTheme.PANEL_H - clipTop - 6f
        val clipBot = clipTop + clipH
        sidebarContentH = max(0f, mods.size * CentricTheme.MODULE_ROW_PITCH)
        val hasQuery = searchEditor.text.isNotBlank()
        if (mods.isNotEmpty()) {
            searchHighlightIdx = searchHighlightIdx.coerceIn(0, mods.lastIndex)
        }

        UiDraw.withCssScissor(ctx, CentricTheme.SIDEBAR_X, clipTop, CentricTheme.SIDEBAR_W, clipH) {
            if (mods.isEmpty()) {
                UiDraw.drawText(
                    ctx,
                    UiLocalization.text("No matching modules", "未找到匹配模块"),
                    CentricTheme.SIDEBAR_TITLE_X,
                    CentricTheme.MODULE_ROW_START_Y + 12f,
                    10.2f,
                    CentricTheme.TEXT_MUTED,
                    UiFontWeight.REGULAR,
                )
            } else {
                mods.forEachIndexed { idx, mod ->
                    val cy = CentricTheme.MODULE_ROW_START_Y + idx * CentricTheme.MODULE_ROW_PITCH + 19f - sidebarScroll
                    if (cy < clipTop - 30f || cy > clipBot + 30f) return@forEachIndexed

                    val rawTop = cy - 17f
                    val rawBot = cy + 17f
                    val visTop = max(clipTop, rawTop)
                    val visBot = min(clipBot, rawBot)
                    val hasSettings = moduleHasConfigurableSettings(mod)
                    if (visBot - visTop >= 6f) {
                        val rowHit = HitRect(CentricTheme.SIDEBAR_X + 4f, visTop, CentricTheme.SIDEBAR_W - 10f, visBot - visTop)
                        val chevHit = HitRect(CentricTheme.MAIN_X - 30f, visTop, 26f, visBot - visTop)
                        hitModuleRows.add(ModuleRowHit(rowHit, chevHit, mod, hasSettings))
                    }

                    val anim = UiAnimation.expLerp(
                        moduleDotAnims[mod.name] ?: if (mod.enabled) 1f else 0f,
                        if (mod.enabled) 1f else 0f,
                        16f,
                        dt,
                    )
                    moduleDotAnims[mod.name] = anim

                    val hovered = mx >= CentricTheme.SIDEBAR_X + 4f && mx <= CentricTheme.MAIN_X - 6f &&
                        my >= max(clipTop, rawTop) && my <= min(clipBot, rawBot)
                    val selected = (!themePanelActive && selectedModule === mod) ||
                        (hasQuery && searchEditor.focused && idx == searchHighlightIdx)

                    if (selected || hovered) {
                        val pillCol = if (selected) CentricTheme.accentWithAlpha(0.14f) else 0x12FFFFFF
                        UiDraw.fillBox(
                            ctx,
                            CentricTheme.SIDEBAR_X + 6f,
                            cy - 14f,
                            CentricTheme.SIDEBAR_W - 14f,
                            28f,
                            pillCol,
                            radius = 5f,
                        )
                    }

                    // Status dot (glowing cyan when enabled, cool muted gray when disabled)
                    val dotCol = lerpColor(CentricTheme.DOT_DISABLED, CentricTheme.ACCENT_BRIGHT, anim)
                    if (anim > 0.05f) {
                        val glowCol = (((anim * 75f).roundToInt().coerceIn(0, 255)) shl 24) or (CentricTheme.ACCENT and 0x00FFFFFF)
                        UiDraw.fillBox(ctx, CentricTheme.MODULE_DOT_CX - 4.8f, cy - 4.8f, 9.6f, 9.6f, glowCol, radius = 4.8f)
                    }
                    UiDraw.fillBox(
                        ctx,
                        CentricTheme.MODULE_DOT_CX - CentricTheme.MODULE_DOT_D * 0.5f,
                        cy - CentricTheme.MODULE_DOT_D * 0.5f,
                        CentricTheme.MODULE_DOT_D,
                        CentricTheme.MODULE_DOT_D,
                        dotCol,
                        radius = CentricTheme.MODULE_DOT_D * 0.5f,
                    )

                    val baseLabelCol = when {
                        selected && mod.enabled -> CentricTheme.ACCENT_BRIGHT
                        selected -> 0xFFD9E3E8.toInt()
                        hovered && mod.enabled -> CentricTheme.ACCENT_TEXT
                        hovered -> 0xFFC2CDD3.toInt()
                        else -> lerpColor(CentricTheme.TEXT_MUTED, CentricTheme.ACCENT_TEXT, anim)
                    }
                    val label = UiDraw.ellipsize(
                        UiLocalization.moduleName(mod.name),
                        CentricTheme.SIDEBAR_W - (if (hasSettings) 56f else 42f),
                        10.8f,
                        UiFontWeight.MEDIUM,
                    )
                    UiDraw.drawText(ctx, label, CentricTheme.MODULE_LABEL_X, cy - 5.6f, 10.8f, baseLabelCol, UiFontWeight.MEDIUM)

                    // Right-side settings chevron `›` for effortless touchscreen + mouse module inspection!
                    if (hasSettings) {
                        val chevHover = hovered && mx >= CentricTheme.MAIN_X - 30f
                        val chevCol = when {
                            !themePanelActive && selectedModule === mod -> CentricTheme.ACCENT_BRIGHT
                            chevHover -> CentricTheme.TEXT_TITLE
                            hovered -> CentricTheme.TEXT_MUTED
                            else -> 0x6669767E
                        }
                        ctx.pose().pushMatrix()
                        ctx.pose().translate(CentricTheme.MAIN_X - 17f, cy)
                        ctx.pose().rotate(-Math.PI.toFloat() * 0.5f)
                        UiDraw.drawTextureRect(ctx, CentricTheme.ICON_CHEVRON_DOWN, -4f, -4f, 8f, 8f, chevCol)
                        ctx.pose().popMatrix()
                    }
                }
            }
        }

        // Draggable sidebar scrollbar
        val maxSide = max(0f, sidebarContentH - clipH)
        if (maxSide > 1f) {
            val sbHover = draggingSidebarScrollbar ||
                (mx in (CentricTheme.MAIN_X - 9f)..CentricTheme.MAIN_X && my in clipTop..clipBot)
            val thumbH = max(24f, clipH * (clipH / sidebarContentH))
            val thumbY = clipTop + (sidebarScroll / maxSide) * (clipH - thumbH)
            UiDraw.fillBox(
                ctx,
                CentricTheme.MAIN_X - 4.5f,
                thumbY,
                if (sbHover) 3.2f else 2.2f,
                thumbH,
                if (sbHover) CentricTheme.ACCENT_BRIGHT else CentricTheme.SCROLLBAR_THUMB,
                radius = 1.5f,
            )
        }
    }

    private fun renderHeader(ctx: GuiGraphicsExtractor, mod: ClientModule?, mx: Float, my: Float) {
        val title = if (themePanelActive) {
            UiLocalization.text("ClickGUI & Theme", "界面与主题设置")
        } else {
            mod?.let { UiLocalization.moduleName(it.name) } ?: ""
        }
        val titleX = CentricTheme.MAIN_X + CentricTheme.CONTENT_PAD_X
        val titleY = 20f
        UiDraw.drawText(ctx, title, titleX, titleY, 14.2f, CentricTheme.TEXT_TITLE, UiFontWeight.SEMIBOLD)
        val titleW = UiDraw.measureText(title, 14.2f, UiFontWeight.SEMIBOLD)

        val descRaw = if (themePanelActive) {
            UiLocalization.text("Customize ClickGUI style, colors, glass optics, scale, and language.", "切换 ClickGUI 样式，调整颜色、毛玻璃材质、缩放与语言。")
        } else {
            runCatching { mod?.description?.get() }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("liquidbounce.") }
                ?: UiLocalization.text("Configure this client feature.", "配置此模块参数。")
        }
        val descMaxW = (CentricTheme.SEARCH_X - 16f) - (titleX + titleW + 10f)
        if (descMaxW > 40f) {
            val desc = UiDraw.ellipsize(descRaw, descMaxW, 9.4f, UiFontWeight.REGULAR)
            UiDraw.drawText(ctx, desc, titleX + titleW + 10f, titleY + 3.2f, 9.4f, CentricTheme.TEXT_MUTED, UiFontWeight.REGULAR)
        }

        // Interactive IME-enabled Search Pill (`Search · Ctrl+F`)
        val sHit = HitRect(CentricTheme.SEARCH_X, CentricTheme.SEARCH_Y, CentricTheme.SEARCH_W, CentricTheme.SEARCH_H)
        hitSearchPill = sHit
        val isSearchFocused = searchEditor.focused
        val hasQuery = searchEditor.text.isNotEmpty()
        val bg = if (isSearchFocused || sHit.contains(mx, my)) CentricTheme.PILL_DARK_HOVER else CentricTheme.PILL_DARK_BG
        val border = if (isSearchFocused) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER
        UiDraw.fillBox(ctx, sHit.x, sHit.y, sHit.w, sHit.h, bg, radius = CentricTheme.SEARCH_R, borderColor = border, borderWidth = 1f)

        UiDraw.drawTextureRect(
            ctx, CentricTheme.ICON_SEARCH,
            sHit.x + 10f, sHit.y + (sHit.h - 10.5f) * 0.5f, 10.5f, 10.5f,
            if (isSearchFocused || hasQuery) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_SEARCH_HINT,
        )

        val fieldX = sHit.x + 24f
        val fieldW = sHit.w - (if (hasQuery) 44f else 28f)
        UiDraw.drawTextFieldContent(
            ctx = ctx,
            state = searchEditor,
            x = fieldX,
            y = sHit.y,
            w = fieldW,
            h = sHit.h,
            fontSizePx = 10.2f,
            textColor = CentricTheme.TEXT_TITLE,
            placeholder = UiLocalization.text("Search · Ctrl+F", "搜索 · Ctrl+F"),
            placeholderColor = CentricTheme.TEXT_SEARCH_HINT,
            weight = UiFontWeight.MEDIUM,
            paddingX = 3f,
        )

        if (hasQuery) {
            val cHit = HitRect(sHit.x + sHit.w - 21f, sHit.y + 4f, 17f, sHit.h - 8f)
            hitSearchClear = cHit
            UiDraw.drawText(
                ctx, "×", cHit.x + 4.5f, cHit.y + 2.5f, 12f,
                if (cHit.contains(mx, my)) CentricTheme.TEXT_TITLE else CentricTheme.TEXT_MUTED,
                UiFontWeight.MEDIUM,
            )
        } else {
            hitSearchClear = HitRect(-100f, -100f, 0f, 0f)
        }
    }

    private fun isDelegatedValueType(vt: ValueType): Boolean = when (vt) {
        ValueType.FILE,
        ValueType.VECTOR3_I,
        ValueType.VECTOR3_D,
        ValueType.VECTOR2_F,
        ValueType.CURVE,
        ValueType.MUTABLE_LIST,
        ValueType.NAMED_ITEM_LIST,
        ValueType.REGISTRY_LIST,
        ValueType.REGISTRY_MUTABLE_LIST,
        -> true
        else -> false
    }

    private fun measureMultiChooseChipsHeight(mv: MultiChoiceListValue<*>, innerW: Float): Float {
        if (mv.isOrderSensitive) {
            return mv.choices.size * 22f + 4f
        }
        var curX = 0f
        var rows = 1
        val gapX = 5f
        for (choice in mv.choices) {
            val label = UiLocalization.displayName(choice.tag)
            val cw = min(innerW, UiDraw.measureText(label, 9.6f, UiFontWeight.MEDIUM) + 14f)
            if (curX > 0f && curX + cw > innerW) {
                rows++
                curX = cw + gapX
            } else {
                curX += cw + gapX
            }
        }
        return rows * 23f + 4f
    }

    private fun measureValueListHeight(values: List<Value<*>>, cardId: String, innerW: Float, dt: Float): Float {
        var h = 0f
        for (v in values) {
            if (v.notAnOption || !v.visibleCondition.asBoolean) continue
            val vKey = "$cardId:${v.name}"
            h += when (v.valueType) {
                ValueType.BOOLEAN -> CentricTheme.ROW_H_TOGGLE
                ValueType.INT, ValueType.FLOAT, ValueType.INT_RANGE, ValueType.FLOAT_RANGE -> CentricTheme.ROW_H_SLIDER
                ValueType.CHOOSE -> CentricTheme.ROW_H_DROPDOWN
                ValueType.MULTI_CHOOSE -> {
                    val mv = v as MultiChoiceListValue<*>
                    CentricTheme.ROW_H_DROPDOWN + if (vKey in expandedMultiChoose) {
                        measureMultiChooseChipsHeight(mv, innerW)
                    } else {
                        0f
                    }
                }
                ValueType.COLOR -> CentricTheme.ROW_H_TOGGLE
                ValueType.BIND, ValueType.KEY -> CentricTheme.ROW_H_KEYBIND
                ValueType.TEXT -> if (TextSettingCodec.supports(v)) 36f else 26f
                ValueType.TOGGLEABLE -> {
                    val tg = v as ToggleableValueGroup
                    val sub = tg.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    CentricTheme.ROW_H_TOGGLE + if (tg.enabled && sub.isNotEmpty()) {
                        measureValueListHeight(sub, vKey, innerW - 8f, dt) + 4f
                    } else {
                        0f
                    }
                }
                ValueType.CHOICE -> {
                    val mg = v as ModeValueGroup<*>
                    val sub = mg.activeMode.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    CentricTheme.ROW_H_DROPDOWN + if (sub.isNotEmpty()) {
                        measureValueListHeight(sub, "$vKey:${mg.activeMode.tag}", innerW - 8f, dt) + 4f
                    } else {
                        0f
                    }
                }
                ValueType.CONFIGURABLE -> {
                    val vg = v as ValueGroup
                    val sub = vg.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    if (sub.isEmpty()) 0f else 20f + measureValueListHeight(sub, vKey, innerW - 8f, dt) + 4f
                }
                else -> if (isDelegatedValueType(v.valueType)) {
                    val node = SettingRenderer.nodeFor(v)
                    node.stepAnimations(dt)
                    node.measureHeight(innerW) + 6f
                } else {
                    26f
                }
            }
        }
        return h
    }

    private fun measureCardHeight(card: SettingCard, dt: Float): Float {
        if (card is SettingCard.BindCard) {
            return CentricTheme.CARD_PAD_TOP + CentricTheme.CARD_HEADER_H +
                CentricTheme.ROW_H_KEYBIND + CentricTheme.ROW_H_TOGGLE_SUB + CentricTheme.CARD_PAD_BOT
        }
        val gc = card as SettingCard.GroupCard
        val innerW = CentricTheme.COL_W - CentricTheme.CARD_PAD_X * 2f
        var h = CentricTheme.CARD_PAD_TOP + CentricTheme.CARD_HEADER_H + CentricTheme.CARD_PAD_BOT
        if (gc.toggleGroup != null) h += CentricTheme.ROW_H_TOGGLE
        if (gc.modeGroup != null) h += CentricTheme.ROW_H_DROPDOWN
        val showValues = gc.toggleGroup == null || gc.toggleGroup.enabled
        if (showValues) {
            h += measureValueListHeight(gc.values, gc.id, innerW, dt)
        }
        return h
    }

    private fun renderMasonryBody(
        ctx: GuiGraphicsExtractor,
        mod: ClientModule,
        mx: Float,
        my: Float,
        dt: Float,
    ) {
        val cards = buildCardsFor(mod)
        val clipTop = CentricTheme.HEADER_H
        val clipH = CentricTheme.PANEL_H - clipTop - 6f
        val clipBot = clipTop + clipH

        val colX0 = CentricTheme.MAIN_X + CentricTheme.CONTENT_PAD_X
        val colX1 = colX0 + CentricTheme.COL_W + CentricTheme.COL_GAP
        val fullCardW = CentricTheme.COL_W * 2f + CentricTheme.COL_GAP
        val galleryH = if (themePanelActive) measureRiseGalleryHeight() else 0f
        var colY0 = CentricTheme.CONTENT_PAD_TOP + if (themePanelActive) galleryH + CentricTheme.CARD_GAP_Y else 0f
        var colY1 = colY0

        data class PlacedCard(val card: SettingCard, val x: Float, val y: Float, val h: Float)
        val placed = ArrayList<PlacedCard>(cards.size)
        for (card in cards) {
            val h = measureCardHeight(card, dt)
            if (colY0 <= colY1) {
                placed.add(PlacedCard(card, colX0, colY0, h))
                colY0 += h + CentricTheme.CARD_GAP_Y
            } else {
                placed.add(PlacedCard(card, colX1, colY1, h))
                colY1 += h + CentricTheme.CARD_GAP_Y
            }
        }
        mainContentH = if (placed.isEmpty()) {
            0f
        } else {
            max(colY0, colY1) - CentricTheme.CARD_GAP_Y + CentricTheme.CONTENT_PAD_BOT
        }

        UiDraw.withCssScissor(ctx, CentricTheme.MAIN_X, clipTop, CentricTheme.MAIN_W, clipH) {
            if (themePanelActive) {
                val galleryDrawY = clipTop + CentricTheme.CONTENT_PAD_TOP - mainScroll
                if (galleryDrawY + galleryH >= clipTop - 8f && galleryDrawY <= clipBot + 8f) {
                    renderRiseThemeGalleryCard(ctx, colX0, galleryDrawY, fullCardW, galleryH, mx, my, clipTop, clipBot)
                }
            }
            if (placed.isEmpty() && !themePanelActive) {
                val emptyTxt = UiLocalization.text("No configurable settings for this module.", "该模块暂无可调参数。")
                val ew = UiDraw.measureText(emptyTxt, 11f, UiFontWeight.MEDIUM)
                UiDraw.drawText(
                    ctx, emptyTxt,
                    CentricTheme.MAIN_X + (CentricTheme.MAIN_W - ew) * 0.5f,
                    clipTop + clipH * 0.42f,
                    11f, CentricTheme.TEXT_MUTED, UiFontWeight.MEDIUM,
                )
            } else {
                for (pc in placed) {
                    val drawY = clipTop + pc.y - mainScroll
                    if (drawY + pc.h < clipTop - 8f || drawY > clipBot + 8f) continue
                    renderCard(ctx, pc.card, pc.x, drawY, CentricTheme.COL_W, pc.h, mx, my, dt, clipTop, clipBot)
                }
            }
        }

        // Draggable main pane scrollbar
        val maxMain = max(0f, mainContentH - clipH)
        if (maxMain > 1f) {
            val sbHover = draggingMainScrollbar ||
                (mx in (CentricTheme.PANEL_W - 10f)..CentricTheme.PANEL_W && my in clipTop..clipBot)
            val thumbH = max(28f, clipH * (clipH / mainContentH))
            val thumbY = clipTop + (mainScroll / maxMain) * (clipH - thumbH)
            UiDraw.fillBox(
                ctx,
                CentricTheme.PANEL_W - 6f,
                thumbY,
                if (sbHover) 3.5f else 2.5f,
                thumbH,
                if (sbHover) CentricTheme.ACCENT_BRIGHT else CentricTheme.SCROLLBAR_THUMB,
                radius = 1.5f,
            )
        }
    }

    private fun measureRiseGalleryHeight(): Float {
        val themes = RiseThemeManager.filterBy(activeRiseKeyFilter)
        val cols = 4
        val rows = ((themes.size + cols - 1) / cols).coerceAtLeast(1)
        val swatchH = 34f
        val rowGap = 6f
        // header (24) + key color filter row (24) + grid + bottom pad (12)
        return 24f + 24f + rows * swatchH + (rows - 1) * rowGap + 16f
    }

    private fun renderRiseThemeGalleryCard(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        mx: Float,
        my: Float,
        clipTop: Float,
        clipBot: Float,
    ) {
        val pad = CentricTheme.CARD_PAD_X
        val innerX = x + pad
        val innerW = w - pad * 2f

        UiDraw.fillBox(
            ctx, x, y, w, h,
            CentricTheme.CARD_BG,
            radius = CentricTheme.CARD_RADIUS,
            borderColor = CentricTheme.CARD_BORDER,
            borderWidth = 1f,
        )

        val now = System.currentTimeMillis()
        val activeTheme = RiseThemeManager.activeTheme
        UiDraw.drawText(
            ctx,
            UiLocalization.text("Preset Themes", "预设配色"),
            innerX, y + 10f, 10.5f, CentricTheme.TEXT_TITLE, UiFontWeight.SEMIBOLD,
        )
        val badgeTxt = activeTheme.tag
        val bw = UiDraw.measureText(badgeTxt, 8.8f, UiFontWeight.SEMIBOLD)
        UiDraw.drawText(
            ctx, badgeTxt,
            innerX + innerW - bw, y + 10.5f, 8.8f,
            activeTheme.accentArgb(0.0, 0.0, 255, now),
            UiFontWeight.SEMIBOLD,
        )

        // Filter row: All pill + all 10 Rise KeyColors circles
        var fx = innerX
        val fy = y + 29f
        val allSel = activeRiseKeyFilter == null
        val allW = 28f
        val allH = 16f
        val allHov = mx in fx..(fx + allW) && my in fy..(fy + allH) && my in clipTop..clipBot
        UiDraw.fillBox(
            ctx, fx, fy, allW, allH,
            if (allSel) CentricTheme.ACCENT_DEEP else if (allHov) 0x33FFFFFF else 0x1AFFFFFF,
            radius = 8f,
            borderColor = if (allSel) CentricTheme.ACCENT_BRIGHT else 0x26FFFFFF,
            borderWidth = 0.8f,
        )
        val allTw = UiDraw.measureText("All", 7.8f, UiFontWeight.SEMIBOLD)
        UiDraw.drawText(ctx, "All", fx + (allW - allTw) * 0.5f, fy + 4.2f, 7.8f, if (allSel) 0xFFFFFFFF.toInt() else CentricTheme.TEXT_MUTED, UiFontWeight.SEMIBOLD)
        clampHitToClip(HitRect(fx, fy, allW, allH), clipTop, clipBot)?.let { r ->
            hitChips.add(Triple(r, {
                activeRiseKeyFilter = null
                mainScrollTarget = 0f
            }, null))
        }
        fx += allW + 8f

        for (kc in RiseKeyColor.entries) {
            val dotR = 6.2f
            val cx = fx + dotR
            val cy = fy + 8f
            val sel = activeRiseKeyFilter == kc
            val hov = mx in (cx - 8f)..(cx + 8f) && my in (cy - 8f)..(cy + 8f) && my in clipTop..clipBot
            if (sel || hov) {
                UiDraw.fillBox(
                    ctx, cx - dotR - 2.2f, cy - dotR - 2.2f, (dotR + 2.2f) * 2f, (dotR + 2.2f) * 2f,
                    0x28FFFFFF,
                    radius = dotR + 2.2f,
                    borderColor = if (sel) 0xFFFFFFFF.toInt() else 0x66FFFFFF,
                    borderWidth = if (sel) 1.2f else 0.7f,
                )
            }
            UiDraw.fillBox(ctx, cx - dotR, cy - dotR, dotR * 2f, dotR * 2f, kc.argb, radius = dotR)
            if (hov) {
                UiTooltipManager.request(kc.label, cx + 10f, cy, cx - 10f)
            }
            clampHitToClip(HitRect(cx - 8f, cy - 8f, 16f, 16f), clipTop, clipBot)?.let { r ->
                hitChips.add(Triple(r, {
                    activeRiseKeyFilter = if (activeRiseKeyFilter == kc) null else kc
                    mainScrollTarget = 0f
                }, null))
            }
            fx += 19f
        }

        // 4-column grid of rounded gradient theme cards
        val themes = RiseThemeManager.filterBy(activeRiseKeyFilter)
        val cols = 4
        val gap = 6f
        val cellW = (innerW - gap * (cols - 1)) / cols
        val cellH = 34f
        val gridY0 = y + 54f
        for ((idx, theme) in themes.withIndex()) {
            val col = idx % cols
            val row = idx / cols
            val cx = innerX + col * (cellW + gap)
            val cy = gridY0 + row * (cellH + gap)
            if (cy + cellH < clipTop - 2f || cy > clipBot + 2f) continue

            val sel = activeTheme == theme && RiseThemeManager.syncWithPharos
            val hov = mx in cx..(cx + cellW) && my in cy..(cy + cellH) && my in clipTop..clipBot
            val c1 = if (theme.isRainbow) (0xFF shl 24) or theme.firstRgb(now) else (0xFF shl 24) or theme.previewStartRgb()
            val cMid = if (theme.isRainbow) (0xFF shl 24) or theme.secondRgb(now) else (0xFF shl 24) or theme.previewMidRgb()
            val c2 = if (theme.isRainbow) (0xFF shl 24) or theme.thirdRgb(now) else (0xFF shl 24) or theme.previewEndRgb()

            // Gradient swatch top band
            UiDraw.fillCssBox(
                ctx, cx, cy, cellW, cellH,
                rTL = 7f, rTR = 7f, rBR = 7f, rBL = 7f,
                cTL = c1, cTR = cMid, cBR = c2, cBL = cMid,
                borderColor = when {
                    sel -> 0xFFFFFFFF.toInt()
                    hov -> 0xCCFFFFFF.toInt()
                    else -> 0x33FFFFFF
                },
                borderWidth = if (sel) 1.6f else if (hov) 1.0f else 0.6f,
            )
            // Soft bottom scrim for legible theme label
            UiDraw.fillCssBox(
                ctx, cx, cy + cellH - 14f, cellW, 14f,
                rTL = 0f, rTR = 0f, rBR = 7f, rBL = 7f,
                cTL = 0x55000000, cTR = 0x55000000, cBR = 0xA8000000.toInt(), cBL = 0xA8000000.toInt(),
            )
            val label = theme.tag
            val tw = UiDraw.measureText(label, 7.6f, UiFontWeight.SEMIBOLD)
            val tx = cx + ((cellW - tw) * 0.5f).coerceAtLeast(3f)
            UiDraw.drawText(ctx, label, tx, cy + cellH - 10.5f, 7.6f, 0xFFFFFFFF.toInt(), UiFontWeight.SEMIBOLD)

            clampHitToClip(HitRect(cx, cy, cellW, cellH), clipTop, clipBot)?.let { r ->
                hitChips.add(Triple(r, {
                    ModuleClickGui.applyRiseTheme(theme)
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }, null))
            }
        }
    }

    private fun clampHitToClip(r: HitRect, clipTop: Float, clipBot: Float): HitRect? {
        val top = max(clipTop, r.y)
        val bot = min(clipBot, r.y + r.h)
        return if (bot - top >= 4f) HitRect(r.x, top, r.w, bot - top) else null
    }

    private fun maybeRequestValueTooltip(v: Value<*>, x: Float, y: Float, w: Float, h: Float, mx: Float, my: Float, canHit: Boolean) {
        if (!canHit) return
        if (mx in x..(x + w) && my in y..(y + h)) {
            val desc = runCatching { v.description.get() }.getOrNull()
            if (!desc.isNullOrBlank() && !desc.startsWith("liquidbounce.")) {
                UiTooltipManager.request(desc, x + w, y + h * 0.5f, x, CentricTheme.PANEL_W)
            }
        }
    }

    private fun renderCard(
        ctx: GuiGraphicsExtractor,
        card: SettingCard,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        mx: Float,
        my: Float,
        dt: Float,
        clipTop: Float,
        clipBot: Float,
    ) {
        UiDraw.fillBox(
            ctx, x, y, w, h,
            CentricTheme.CARD_BG,
            radius = CentricTheme.CARD_RADIUS,
            borderColor = CentricTheme.CARD_BORDER,
            borderWidth = 0.6f,
        )

        val ix = x + CentricTheme.CARD_PAD_X
        val iw = w - CentricTheme.CARD_PAD_X * 2f
        val popupFree = openDropdown == null && openColorPicker == null && !SettingOverlayManager.hasOpenDropdown

        // Card header title + reset icon `↻`
        UiDraw.drawText(ctx, card.title, ix, y + CentricTheme.CARD_PAD_TOP + 2f, 9.6f, CentricTheme.TEXT_MUTED, UiFontWeight.MEDIUM)
        val rHitRaw = HitRect(x + w - CentricTheme.CARD_PAD_X - 16f, y + CentricTheme.CARD_PAD_TOP - 2f, 18f, 18f)
        if (popupFree) {
            clampHitToClip(rHitRaw, clipTop, clipBot)?.let { clamped ->
                hitResetBtns.add(clamped to {
                    card.onReset()
                    resetSpinAnims[card.id] = 0f
                    ConfigSystem.store(ModuleManager.modulesConfig)
                })
            }
        }
        val spin = resetSpinAnims[card.id] ?: 0f
        ctx.pose().pushMatrix()
        val rcx = rHitRaw.x + 9f
        val rcy = rHitRaw.y + 9f
        ctx.pose().translate(rcx, rcy)
        if (spin > 0f) ctx.pose().rotate(spin * Math.PI.toFloat() * 2f)
        UiDraw.drawTextureRect(
            ctx, CentricTheme.ICON_RESET,
            -5.2f, -5.2f, 10.4f, 10.4f,
            if (popupFree && my in clipTop..clipBot && rHitRaw.contains(mx, my)) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_DIM,
        )
        ctx.pose().popMatrix()

        var cy = y + CentricTheme.CARD_PAD_TOP + CentricTheme.CARD_HEADER_H

        if (card is SettingCard.BindCard) {
            val mod = card.module
            UiDraw.drawText(ctx, UiLocalization.text("Key", "按键"), ix, cy + 8.5f, 10.8f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
            val listening = listeningBindModule === mod
            val keyName = if (listening) UiLocalization.text("Press key...", "请按键...") else formatBindKey(mod.bind.boundKey)
            val pillW = min(132f, iw * 0.58f)
            val pillX = x + w - CentricTheme.CARD_PAD_X - pillW
            val pillRaw = HitRect(pillX, cy + 2f, pillW, CentricTheme.CONTROL_PILL_H)
            val pillHov = popupFree && my in clipTop..clipBot && pillRaw.contains(mx, my)
            if (popupFree) {
                clampHitToClip(pillRaw, clipTop, clipBot)?.let { clamped ->
                    hitBindButtons.add(
                        Triple(
                            clamped,
                            {
                                clearAllBindCaptures()
                                listeningBindModule = if (listening) null else mod
                            },
                            {
                                clearAllBindCaptures()
                                mod.bindValue.set(InputBind.UNBOUND)
                                ConfigSystem.store(ModuleManager.modulesConfig)
                            },
                        )
                    )
                }
            }
            UiDraw.fillBox(
                ctx, pillRaw.x, pillRaw.y, pillRaw.w, pillRaw.h,
                if (pillHov) CentricTheme.PILL_DARK_HOVER else CentricTheme.PILL_DARK_BG,
                radius = CentricTheme.CONTROL_PILL_R,
                borderColor = if (listening) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER,
                borderWidth = 1f,
            )
            val clippedKey = UiDraw.ellipsize(keyName, pillRaw.w - 12f, 10f, UiFontWeight.MEDIUM)
            val kw = UiDraw.measureText(clippedKey, 10f, UiFontWeight.MEDIUM)
            UiDraw.drawText(
                ctx, clippedKey, pillRaw.x + (pillRaw.w - kw) * 0.5f, pillRaw.y + 7.5f, 10f,
                if (listening) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
            )
            cy += CentricTheme.ROW_H_KEYBIND

            val isHold = mod.bind.action == InputBind.BindAction.HOLD
            UiDraw.drawText(ctx, UiLocalization.text("Hold", "按住模式"), ix, cy + 4f, 10.8f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
            UiDraw.drawText(ctx, UiLocalization.text("Press to toggle", "默认按下切换"), ix, cy + 18f, 8.6f, CentricTheme.TEXT_DIM, UiFontWeight.REGULAR)
            drawToggleSwitch(ctx, "hold:${mod.name}", x + w - CentricTheme.CARD_PAD_X - CentricTheme.TOGGLE_W, cy + 6f, isHold, dt)
            if (popupFree) {
                clampHitToClip(HitRect(ix, cy, iw, CentricTheme.ROW_H_TOGGLE_SUB), clipTop, clipBot)?.let { clamped ->
                    hitToggles.add(clamped to {
                        val nextAction = if (isHold) InputBind.BindAction.TOGGLE else InputBind.BindAction.HOLD
                        mod.bindValue.set(mod.bind.copy(action = nextAction))
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    })
                }
            }
            return
        }

        val gc = card as SettingCard.GroupCard

        gc.toggleGroup?.let { tg ->
            UiDraw.drawText(ctx, UiLocalization.text("Enabled", "启用"), ix, cy + 7.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
            drawToggleSwitch(ctx, "tg:${gc.id}", x + w - CentricTheme.CARD_PAD_X - CentricTheme.TOGGLE_W, cy + 6f, tg.enabled, dt)
            if (popupFree) {
                clampHitToClip(HitRect(ix, cy, iw, CentricTheme.ROW_H_TOGGLE), clipTop, clipBot)?.let { clamped ->
                    hitToggles.add(clamped to {
                        tg.enabled = !tg.enabled
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    })
                }
            }
            cy += CentricTheme.ROW_H_TOGGLE
        }

        gc.modeGroup?.let { mg ->
            val modeTags = mg.modes.map { it.tag }
            val modeNames = modeTags.map { UiLocalization.displayName(it) }
            val activeTag = mg.activeMode.tag
            val activeName = UiLocalization.displayName(activeTag)
            drawDropdownRow(
                ctx = ctx,
                key = "mg:${gc.id}",
                label = UiLocalization.text("Mode", "模式"),
                current = activeName,
                options = modeNames,
                ix = ix,
                cy = cy,
                iw = iw,
                mx = mx,
                my = my,
                popupFree = popupFree,
                clipTop = clipTop,
                clipBot = clipBot,
                onSelect = { chosenIdx ->
                    mg.setByString(modeTags[chosenIdx])
                    ConfigSystem.store(ModuleManager.modulesConfig)
                },
                onRightCycle = {
                    if (modeTags.isNotEmpty()) {
                        val nextIdx = (modeTags.indexOf(activeTag) + 1).mod(modeTags.size)
                        mg.setByString(modeTags[nextIdx])
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    }
                },
            )
            cy += CentricTheme.ROW_H_DROPDOWN
        }

        if (gc.toggleGroup == null || gc.toggleGroup.enabled) {
            renderValueList(ctx, gc.values, gc.id, ix, cy, iw, mx, my, dt, popupFree, clipTop, clipBot)
        }
    }

    private fun renderValueList(
        ctx: GuiGraphicsExtractor,
        values: List<Value<*>>,
        scopeId: String,
        ix: Float,
        startY: Float,
        iw: Float,
        mx: Float,
        my: Float,
        dt: Float,
        popupFree: Boolean,
        clipTop: Float,
        clipBot: Float,
    ): Float {
        var cy = startY
        for (v in values) {
            if (v.notAnOption || !v.visibleCondition.asBoolean) continue
            val vKey = "$scopeId:${v.name}"
            val label = UiLocalization.displayName(v.name)
            val rowHovAllowed = popupFree && my in clipTop..clipBot

            when (v.valueType) {
                ValueType.BOOLEAN -> {
                    @Suppress("UNCHECKED_CAST")
                    val bv = v as Value<Boolean>
                    UiDraw.drawText(
                        ctx, UiDraw.ellipsize(label, iw - 40f, 10.6f, UiFontWeight.MEDIUM),
                        ix, cy + 7.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
                    )
                    drawToggleSwitch(ctx, vKey, ix + iw - CentricTheme.TOGGLE_W, cy + 6f, bv.get(), dt)
                    maybeRequestValueTooltip(v, ix, cy, iw, CentricTheme.ROW_H_TOGGLE, mx, my, rowHovAllowed)
                    if (popupFree) {
                        clampHitToClip(HitRect(ix, cy, iw, CentricTheme.ROW_H_TOGGLE), clipTop, clipBot)?.let { clamped ->
                            hitToggles.add(clamped to {
                                bv.set(!bv.get())
                                ConfigSystem.store(ModuleManager.modulesConfig)
                            })
                        }
                    }
                    cy += CentricTheme.ROW_H_TOGGLE
                }

                ValueType.INT, ValueType.FLOAT -> {
                    val rv = v as RangedValue<*>
                    drawSingleSliderRow(ctx, vKey, label, rv, ix, cy, iw, mx, my, popupFree, clipTop, clipBot)
                    cy += CentricTheme.ROW_H_SLIDER
                }

                ValueType.INT_RANGE, ValueType.FLOAT_RANGE -> {
                    val rv = v as RangedValue<*>
                    drawRangeSliderRow(ctx, vKey, label, rv, ix, cy, iw, mx, my, popupFree, clipTop, clipBot)
                    cy += CentricTheme.ROW_H_SLIDER
                }

                ValueType.CHOOSE -> {
                    @Suppress("UNCHECKED_CAST")
                    val cv = v as ChoiceListValue<Tagged>
                    val list = cv.choices.toList()
                    val names = list.map { UiLocalization.displayName(it.tag) }
                    val curTag = cv.get()
                    val cur = UiLocalization.displayName(curTag.tag)
                    maybeRequestValueTooltip(v, ix, cy, iw, CentricTheme.ROW_H_DROPDOWN, mx, my, rowHovAllowed)
                    drawDropdownRow(
                        ctx = ctx,
                        key = vKey,
                        label = label,
                        current = cur,
                        options = names,
                        ix = ix,
                        cy = cy,
                        iw = iw,
                        mx = mx,
                        my = my,
                        popupFree = popupFree,
                        clipTop = clipTop,
                        clipBot = clipBot,
                        onSelect = { idx ->
                            cv.set(list[idx])
                            ConfigSystem.store(ModuleManager.modulesConfig)
                        },
                        onRightCycle = {
                            if (list.isNotEmpty()) {
                                val nextIdx = (list.indexOf(curTag) + 1).mod(list.size)
                                cv.set(list[nextIdx])
                                ConfigSystem.store(ModuleManager.modulesConfig)
                            }
                        },
                    )
                    cy += CentricTheme.ROW_H_DROPDOWN
                }

                ValueType.MULTI_CHOOSE -> {
                    @Suppress("UNCHECKED_CAST")
                    val mv = v as MultiChoiceListValue<Tagged>
                    cy = drawMultiChooseRow(ctx, vKey, label, mv, ix, cy, iw, mx, my, popupFree, clipTop, clipBot)
                }

                ValueType.COLOR -> {
                    @Suppress("UNCHECKED_CAST")
                    val cv = v as Value<Color4b>
                    UiDraw.drawText(
                        ctx, UiDraw.ellipsize(label, iw - 74f, 10.6f, UiFontWeight.MEDIUM),
                        ix, cy + 7.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
                    )
                    val curColor = cv.get()
                    val cVal = curColor.argb
                    val hexTxt = String.format(Locale.ROOT, "#%02X%02X%02X", curColor.r, curColor.g, curColor.b)
                    val hw = UiDraw.measureText(hexTxt, 8.8f, UiFontWeight.MEDIUM)
                    UiDraw.drawText(ctx, hexTxt, ix + iw - 30f - hw, cy + 9f, 8.8f, CentricTheme.TEXT_MUTED, UiFontWeight.MEDIUM)
                    val swHitRaw = HitRect(ix + iw - 24f, cy + 6f, 24f, 16f)
                    UiDraw.drawAlphaCheckerBar(ctx, swHitRaw.x, swHitRaw.y, swHitRaw.w, swHitRaw.h, cVal)
                    UiDraw.fillBox(ctx, swHitRaw.x, swHitRaw.y, swHitRaw.w, swHitRaw.h, cVal, radius = 4f, borderColor = 0x38FFFFFF, borderWidth = 1f)
                    maybeRequestValueTooltip(v, ix, cy, iw, CentricTheme.ROW_H_TOGGLE, mx, my, rowHovAllowed)
                    if (popupFree) {
                        clampHitToClip(HitRect(ix + iw - 76f, cy + 2f, 76f, CentricTheme.ROW_H_TOGGLE - 4f), clipTop, clipBot)?.let { clamped ->
                            hitColors.add(clamped to {
                                val hsb = Color.RGBtoHSB(curColor.r, curColor.g, curColor.b, null)
                                openDropdown = null
                                SettingOverlayManager.closeDropdown()
                                openColorPicker = if (openColorPicker?.key == vKey) {
                                    null
                                } else {
                                    OpenColorPicker(
                                        key = vKey,
                                        label = label,
                                        value = cv,
                                        anchorX = swHitRaw.x + swHitRaw.w,
                                        anchorY = swHitRaw.y + swHitRaw.h + 4f,
                                        hue = hsb[0],
                                        sat = hsb[1],
                                        bri = hsb[2],
                                        alpha = curColor.a / 255f,
                                    )
                                }
                            })
                        }
                    }
                    cy += CentricTheme.ROW_H_TOGGLE
                }

                ValueType.BIND -> {
                    val bv = v as BindValue
                    val listening = listeningBindValue === bv
                    val kText = if (listening) UiLocalization.text("Press key...", "请按键...") else formatBindKey(bv.get().boundKey)
                    UiDraw.drawText(
                        ctx, UiDraw.ellipsize(label, iw - 92f, 10.6f, UiFontWeight.MEDIUM),
                        ix, cy + 8.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
                    )
                    val pillRaw = HitRect(ix + iw - 88f, cy + 2f, 88f, CentricTheme.CONTROL_PILL_H)
                    val hov = rowHovAllowed && pillRaw.contains(mx, my)
                    if (popupFree) {
                        clampHitToClip(pillRaw, clipTop, clipBot)?.let { clamped ->
                            hitBindButtons.add(
                                Triple(
                                    clamped,
                                    {
                                        clearAllBindCaptures()
                                        listeningBindValue = if (listening) null else bv
                                    },
                                    {
                                        clearAllBindCaptures()
                                        bv.set(InputBind.UNBOUND)
                                        ConfigSystem.store(ModuleManager.modulesConfig)
                                    },
                                )
                            )
                        }
                    }
                    UiDraw.fillBox(
                        ctx, pillRaw.x, pillRaw.y, pillRaw.w, pillRaw.h,
                        if (hov) CentricTheme.PILL_DARK_HOVER else CentricTheme.PILL_DARK_BG,
                        radius = CentricTheme.CONTROL_PILL_R,
                        borderColor = if (listening) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER,
                        borderWidth = 1f,
                    )
                    val ck = UiDraw.ellipsize(kText, pillRaw.w - 10f, 10f, UiFontWeight.MEDIUM)
                    val kw = UiDraw.measureText(ck, 10f, UiFontWeight.MEDIUM)
                    UiDraw.drawText(
                        ctx, ck, pillRaw.x + (pillRaw.w - kw) * 0.5f, pillRaw.y + 7.5f, 10f,
                        if (listening) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
                    )
                    cy += CentricTheme.ROW_H_KEYBIND
                }

                ValueType.KEY -> {
                    @Suppress("UNCHECKED_CAST")
                    val kv = v as Value<InputConstants.Key>
                    val listening = listeningKeyValue === kv
                    val kText = if (listening) UiLocalization.text("Press key...", "请按键...") else formatBindKey(kv.get())
                    UiDraw.drawText(
                        ctx, UiDraw.ellipsize(label, iw - 92f, 10.6f, UiFontWeight.MEDIUM),
                        ix, cy + 8.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
                    )
                    val pillRaw = HitRect(ix + iw - 88f, cy + 2f, 88f, CentricTheme.CONTROL_PILL_H)
                    val hov = rowHovAllowed && pillRaw.contains(mx, my)
                    if (popupFree) {
                        clampHitToClip(pillRaw, clipTop, clipBot)?.let { clamped ->
                            hitBindButtons.add(
                                Triple(
                                    clamped,
                                    {
                                        clearAllBindCaptures()
                                        listeningKeyValue = if (listening) null else kv
                                    },
                                    {
                                        clearAllBindCaptures()
                                        kv.set(InputConstants.UNKNOWN)
                                        ConfigSystem.store(ModuleManager.modulesConfig)
                                    },
                                )
                            )
                        }
                    }
                    UiDraw.fillBox(
                        ctx, pillRaw.x, pillRaw.y, pillRaw.w, pillRaw.h,
                        if (hov) CentricTheme.PILL_DARK_HOVER else CentricTheme.PILL_DARK_BG,
                        radius = CentricTheme.CONTROL_PILL_R,
                        borderColor = if (listening) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER,
                        borderWidth = 1f,
                    )
                    val ck = UiDraw.ellipsize(kText, pillRaw.w - 10f, 10f, UiFontWeight.MEDIUM)
                    val kw = UiDraw.measureText(ck, 10f, UiFontWeight.MEDIUM)
                    UiDraw.drawText(
                        ctx, ck, pillRaw.x + (pillRaw.w - kw) * 0.5f, pillRaw.y + 7.5f, 10f,
                        if (listening) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
                    )
                    cy += CentricTheme.ROW_H_KEYBIND
                }

                ValueType.TEXT -> {
                    if (TextSettingCodec.supports(v)) {
                        val curStr = TextSettingCodec.text(v)
                        val editor = textSettingEditors.getOrPut(vKey) {
                            UiTextEditState(
                                initialText = curStr,
                                maxLength = 512,
                                onChanged = { next ->
                                    if (TextSettingCodec.apply(v, next)) {
                                        ConfigSystem.store(ModuleManager.modulesConfig)
                                    }
                                },
                                onCommit = { next ->
                                    if (TextSettingCodec.apply(v, next)) {
                                        ConfigSystem.store(ModuleManager.modulesConfig)
                                    }
                                },
                            )
                        }
                        editor.setTextExternal(curStr)
                        val labelMaxW = iw * 0.42f
                        UiDraw.drawText(
                            ctx, UiDraw.ellipsize(label, labelMaxW, 10.4f, UiFontWeight.MEDIUM),
                            ix, cy + 10.5f, 10.4f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
                        )
                        val boxW = iw * 0.56f
                        val boxX = ix + iw - boxW
                        val boxRaw = HitRect(boxX, cy + 4f, boxW, 26f)
                        val focused = editor.focused
                        val hov = rowHovAllowed && boxRaw.contains(mx, my)
                        UiDraw.fillBox(
                            ctx, boxRaw.x, boxRaw.y, boxRaw.w, boxRaw.h,
                            if (focused || hov) CentricTheme.PILL_DARK_HOVER else CentricTheme.PILL_DARK_BG,
                            radius = CentricTheme.CONTROL_PILL_R,
                            borderColor = if (focused) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER,
                            borderWidth = 1f,
                        )
                        UiDraw.drawTextFieldContent(
                            ctx = ctx,
                            state = editor,
                            x = boxRaw.x,
                            y = boxRaw.y,
                            w = boxRaw.w,
                            h = boxRaw.h,
                            fontSizePx = 10f,
                            textColor = CentricTheme.TEXT_PRIMARY,
                            placeholder = UiLocalization.text("Empty", "空"),
                            placeholderColor = CentricTheme.TEXT_DIM,
                            weight = UiFontWeight.REGULAR,
                            paddingX = 7f,
                        )
                        if (popupFree) {
                            clampHitToClip(boxRaw, clipTop, clipBot)?.let { clamped ->
                                hitTextEditors.add(TextEditorEntry(clamped, editor, 10f, UiFontWeight.REGULAR, 7f))
                            }
                        }
                        cy += 36f
                    } else {
                        val txt = v.get().toString()
                        UiDraw.drawText(ctx, UiDraw.ellipsize("$label: $txt", iw, 9.6f, UiFontWeight.REGULAR), ix, cy + 6f, 9.6f, CentricTheme.TEXT_MUTED, UiFontWeight.REGULAR)
                        cy += 26f
                    }
                }

                ValueType.TOGGLEABLE -> {
                    val tg = v as ToggleableValueGroup
                    UiDraw.drawText(
                        ctx, UiDraw.ellipsize(label, iw - 40f, 10.6f, UiFontWeight.SEMIBOLD),
                        ix, cy + 7.5f, 10.6f, CentricTheme.TEXT_TITLE, UiFontWeight.SEMIBOLD,
                    )
                    drawToggleSwitch(ctx, vKey, ix + iw - CentricTheme.TOGGLE_W, cy + 6f, tg.enabled, dt)
                    if (popupFree) {
                        clampHitToClip(HitRect(ix, cy, iw, CentricTheme.ROW_H_TOGGLE), clipTop, clipBot)?.let { clamped ->
                            hitToggles.add(clamped to {
                                tg.enabled = !tg.enabled
                                ConfigSystem.store(ModuleManager.modulesConfig)
                            })
                        }
                    }
                    cy += CentricTheme.ROW_H_TOGGLE
                    val sub = tg.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    if (tg.enabled && sub.isNotEmpty()) {
                        val subStart = cy
                        cy = renderValueList(ctx, sub, vKey, ix + 8f, cy, iw - 8f, mx, my, dt, popupFree, clipTop, clipBot)
                        UiDraw.fillBox(ctx, ix + 2f, subStart + 2f, 1.5f, max(4f, cy - subStart - 4f), CentricTheme.ACCENT_GLOW_SOFT, radius = 0.75f)
                        cy += 4f
                    }
                }

                ValueType.CHOICE -> {
                    val mg = v as ModeValueGroup<*>
                    val modeTags = mg.modes.map { it.tag }
                    val modeNames = modeTags.map { UiLocalization.displayName(it) }
                    val activeTag = mg.activeMode.tag
                    val activeName = UiLocalization.displayName(activeTag)
                    drawDropdownRow(
                        ctx = ctx,
                        key = vKey,
                        label = label,
                        current = activeName,
                        options = modeNames,
                        ix = ix,
                        cy = cy,
                        iw = iw,
                        mx = mx,
                        my = my,
                        popupFree = popupFree,
                        clipTop = clipTop,
                        clipBot = clipBot,
                        onSelect = { idx ->
                            mg.setByString(modeTags[idx])
                            ConfigSystem.store(ModuleManager.modulesConfig)
                        },
                        onRightCycle = {
                            if (modeTags.isNotEmpty()) {
                                val nextIdx = (modeTags.indexOf(activeTag) + 1).mod(modeTags.size)
                                mg.setByString(modeTags[nextIdx])
                                ConfigSystem.store(ModuleManager.modulesConfig)
                            }
                        },
                    )
                    cy += CentricTheme.ROW_H_DROPDOWN
                    val sub = mg.activeMode.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    if (sub.isNotEmpty()) {
                        val subStart = cy
                        cy = renderValueList(ctx, sub, "$vKey:$activeTag", ix + 8f, cy, iw - 8f, mx, my, dt, popupFree, clipTop, clipBot)
                        UiDraw.fillBox(ctx, ix + 2f, subStart + 2f, 1.5f, max(4f, cy - subStart - 4f), CentricTheme.ACCENT_GLOW_SOFT, radius = 0.75f)
                        cy += 4f
                    }
                }

                ValueType.CONFIGURABLE -> {
                    val vg = v as ValueGroup
                    val sub = vg.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    if (sub.isNotEmpty()) {
                        UiDraw.drawText(ctx, label, ix, cy + 4f, 9.6f, CentricTheme.ACCENT_TEXT, UiFontWeight.SEMIBOLD)
                        cy += 20f
                        val subStart = cy
                        cy = renderValueList(ctx, sub, vKey, ix + 8f, cy, iw - 8f, mx, my, dt, popupFree, clipTop, clipBot)
                        UiDraw.fillBox(ctx, ix + 2f, subStart + 2f, 1.5f, max(4f, cy - subStart - 4f), CentricTheme.ACCENT_GLOW_SOFT, radius = 0.75f)
                        cy += 4f
                    }
                }

                else -> {
                    if (isDelegatedValueType(v.valueType)) {
                        val node = SettingRenderer.nodeFor(v)
                        val nodeMx = if (rowHovAllowed) mx else -10000f
                        val nodeMy = if (rowHovAllowed) my else -10000f
                        val renderedH = node.render(ctx, ix, cy + 2f, iw, nodeMx, nodeMy, dt, CentricTheme.PANEL_W)
                        if (popupFree) {
                            clampHitToClip(HitRect(ix, cy + 2f, iw, renderedH), clipTop, clipBot)?.let { clamped ->
                                hitDelegatedNodes.add(DelegatedNodeHit(clamped, node))
                            }
                        }
                        cy += renderedH + 6f
                    } else {
                        val txt = v.get().toString()
                        UiDraw.drawText(ctx, UiDraw.ellipsize("$label: $txt", iw, 9.6f, UiFontWeight.REGULAR), ix, cy + 6f, 9.6f, CentricTheme.TEXT_MUTED, UiFontWeight.REGULAR)
                        cy += 26f
                    }
                }
            }
        }
        return cy
    }

    private fun drawMultiChooseRow(
        ctx: GuiGraphicsExtractor,
        key: String,
        label: String,
        mv: MultiChoiceListValue<Tagged>,
        ix: Float,
        cy: Float,
        iw: Float,
        mx: Float,
        my: Float,
        popupFree: Boolean,
        clipTop: Float,
        clipBot: Float,
    ): Float {
        val activeSet = mv.get()
        val isOpen = key in expandedMultiChoose
        val summary = "${activeSet.size}/${mv.choices.size}"
        val pillW = 74f
        val pillX = ix + iw - pillW
        UiDraw.drawText(
            ctx, UiDraw.ellipsize(label, iw - pillW - 8f, 10.6f, UiFontWeight.MEDIUM),
            ix, cy + 8.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
        )
        val pHitRaw = HitRect(pillX, cy + 3f, pillW, 24f)
        val hov = popupFree && my in clipTop..clipBot && pHitRaw.contains(mx, my)
        UiDraw.fillBox(
            ctx, pHitRaw.x, pHitRaw.y, pHitRaw.w, pHitRaw.h,
            if (isOpen || hov) CentricTheme.PILL_DARK_HOVER else CentricTheme.PILL_DARK_BG,
            radius = CentricTheme.CONTROL_PILL_R,
            borderColor = if (isOpen) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER,
            borderWidth = 1f,
        )
        UiDraw.drawText(ctx, summary, pHitRaw.x + 10f, pHitRaw.y + 6.5f, 10f, CentricTheme.ACCENT_TEXT, UiFontWeight.MEDIUM)

        ctx.pose().pushMatrix()
        ctx.pose().translate(pHitRaw.x + pHitRaw.w - 12f, pHitRaw.y + pHitRaw.h * 0.5f)
        if (isOpen) ctx.pose().rotate(Math.PI.toFloat())
        UiDraw.drawTextureRect(ctx, CentricTheme.ICON_CHEVRON_DOWN, -4f, -4f, 8f, 8f, CentricTheme.TEXT_PRIMARY)
        ctx.pose().popMatrix()

        if (popupFree) {
            clampHitToClip(HitRect(ix, cy + 1f, iw, CentricTheme.ROW_H_DROPDOWN - 2f), clipTop, clipBot)?.let { clamped ->
                hitChips.add(
                    Triple(
                        clamped,
                        {
                            if (isOpen) expandedMultiChoose.remove(key) else expandedMultiChoose.add(key)
                        },
                        {
                            val all = mv.choices.toList()
                            if (activeSet.size == all.size) {
                                if (mv.canBeNone) mv.set(mutableSetOf())
                                else if (all.isNotEmpty()) mv.set(mutableSetOf(all.first()))
                            } else {
                                mv.set(all.toMutableSet())
                            }
                            ConfigSystem.store(ModuleManager.modulesConfig)
                        },
                    )
                )
            }
        }

        var nextY = cy + CentricTheme.ROW_H_DROPDOWN
        if (!isOpen) return nextY

        if (mv.isOrderSensitive) {
            val ordered = ArrayList<Tagged>(mv.choices.size)
            ordered.addAll(activeSet)
            for (c in mv.choices) if (c !in activeSet) ordered.add(c)
            ordered.forEachIndexed { idx, choice ->
                val ry = nextY + idx * 22f
                val selected = choice in activeSet
                val rRaw = HitRect(ix, ry, iw, 20f)
                val cHov = popupFree && my in clipTop..clipBot && rRaw.contains(mx, my)
                val bg = when {
                    selected -> CentricTheme.accentWithAlpha(0.24f)
                    cHov -> CentricTheme.PILL_DARK_HOVER
                    else -> CentricTheme.PILL_DARK_BG
                }
                UiDraw.fillBox(
                    ctx, rRaw.x, rRaw.y, rRaw.w, rRaw.h, bg, radius = 4f,
                    borderColor = if (selected) CentricTheme.PILL_FOCUS_BORDER else 0x18FFFFFF,
                    borderWidth = 1f,
                )
                val prefix = if (selected) "${activeSet.indexOf(choice) + 1}. " else ""
                val cLabel = UiDraw.ellipsize("$prefix${UiLocalization.displayName(choice.tag)}", iw - 16f, 9.6f, UiFontWeight.MEDIUM)
                UiDraw.drawText(
                    ctx, cLabel, rRaw.x + 8f, rRaw.y + 4.5f, 9.6f,
                    if (selected) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_PRIMARY,
                    UiFontWeight.MEDIUM,
                )
                if (popupFree) {
                    clampHitToClip(rRaw, clipTop, clipBot)?.let { clamped ->
                        hitChips.add(
                            Triple(
                                clamped,
                                {
                                    toggleSingleMultiChoice(mv, choice)
                                },
                                null,
                            )
                        )
                    }
                }
            }
            nextY += mv.choices.size * 22f + 4f
        } else {
            var cx = ix
            var rowY = nextY
            val gapX = 5f
            val gapY = 4f
            for (choice in mv.choices) {
                val cLabel = UiLocalization.displayName(choice.tag)
                val chipW = min(iw, UiDraw.measureText(cLabel, 9.6f, UiFontWeight.MEDIUM) + 14f)
                if (cx > ix && cx + chipW > ix + iw) {
                    cx = ix
                    rowY += 19f + gapY
                }
                val selected = choice in activeSet
                val cRaw = HitRect(cx, rowY, chipW, 19f)
                val cHov = popupFree && my in clipTop..clipBot && cRaw.contains(mx, my)
                val bg = when {
                    selected -> CentricTheme.accentWithAlpha(0.24f)
                    cHov -> CentricTheme.PILL_DARK_HOVER
                    else -> CentricTheme.PILL_DARK_BG
                }
                UiDraw.fillBox(
                    ctx, cRaw.x, cRaw.y, cRaw.w, cRaw.h, bg, radius = 4.5f,
                    borderColor = if (selected) CentricTheme.PILL_FOCUS_BORDER else 0x18FFFFFF,
                    borderWidth = 1f,
                )
                val clipped = UiDraw.ellipsize(cLabel, chipW - 8f, 9.6f, UiFontWeight.MEDIUM)
                val tw = UiDraw.measureText(clipped, 9.6f, UiFontWeight.MEDIUM)
                UiDraw.drawText(
                    ctx, clipped,
                    cRaw.x + (chipW - tw) * 0.5f,
                    cRaw.y + 4.2f,
                    9.6f,
                    when {
                        selected -> CentricTheme.ACCENT_BRIGHT
                        cHov -> CentricTheme.TEXT_TITLE
                        else -> CentricTheme.TEXT_MUTED
                    },
                    UiFontWeight.MEDIUM,
                )
                if (popupFree) {
                    clampHitToClip(cRaw, clipTop, clipBot)?.let { clamped ->
                        hitChips.add(
                            Triple(
                                clamped,
                                {
                                    toggleSingleMultiChoice(mv, choice)
                                },
                                null,
                            )
                        )
                    }
                }
                cx += chipW + gapX
            }
            nextY = rowY + 19f + 4f
        }

        return nextY
    }

    private fun toggleSingleMultiChoice(mv: MultiChoiceListValue<Tagged>, choice: Tagged) {
        val next = LinkedHashSet(mv.get())
        if (choice in next) {
            if (next.size > 1 || mv.canBeNone) {
                next.remove(choice)
            }
        } else {
            next.add(choice)
        }
        mv.set(next)
        ConfigSystem.store(ModuleManager.modulesConfig)
    }

    private fun drawToggleSwitch(
        ctx: GuiGraphicsExtractor,
        key: String,
        x: Float,
        y: Float,
        enabled: Boolean,
        dt: Float,
    ): HitRect {
        val anim = UiAnimation.expLerp(toggleAnims[key] ?: if (enabled) 1f else 0f, if (enabled) 1f else 0f, 18f, dt)
        toggleAnims[key] = anim

        val trackCol = lerpColor(CentricTheme.TOGGLE_OFF_BG, CentricTheme.ACCENT, anim)
        UiDraw.fillBox(ctx, x, y, CentricTheme.TOGGLE_W, CentricTheme.TOGGLE_H, trackCol, radius = CentricTheme.TOGGLE_H * 0.5f, borderColor = 0, borderWidth = 0f)

        val travel = CentricTheme.TOGGLE_W - CentricTheme.TOGGLE_KNOB_D - CentricTheme.TOGGLE_KNOB_INSET * 2f
        val knobX = x + CentricTheme.TOGGLE_KNOB_INSET + travel * anim
        val knobY = y + (CentricTheme.TOGGLE_H - CentricTheme.TOGGLE_KNOB_D) * 0.5f

        UiDraw.fillBox(ctx, knobX - 0.5f, knobY + 0.6f, CentricTheme.TOGGLE_KNOB_D + 0.5f, CentricTheme.TOGGLE_KNOB_D + 0.5f, CentricTheme.KNOB_SHADOW, radius = CentricTheme.TOGGLE_KNOB_D * 0.5f)
        UiDraw.fillBox(ctx, knobX, knobY, CentricTheme.TOGGLE_KNOB_D, CentricTheme.TOGGLE_KNOB_D, CentricTheme.KNOB_WHITE, radius = CentricTheme.TOGGLE_KNOB_D * 0.5f)
        return HitRect(x, y, CentricTheme.TOGGLE_W, CentricTheme.TOGGLE_H)
    }

    private fun formatSliderNum(n: Double, isInt: Boolean): String {
        return if (isInt) {
            n.roundToInt().toString()
        } else {
            String.format(Locale.ROOT, "%.3f", n).trimEnd('0').trimEnd('.')
        }
    }

    private fun drawSingleSliderRow(
        ctx: GuiGraphicsExtractor,
        key: String,
        label: String,
        rv: RangedValue<*>,
        ix: Float,
        cy: Float,
        iw: Float,
        mx: Float,
        my: Float,
        popupFree: Boolean,
        clipTop: Float,
        clipBot: Float,
    ) {
        val isInt = rv.valueType == ValueType.INT
        val bounds = numericBounds(rv.range)
        val cur = (rv.get() as Number).toDouble()
        val frac = ((cur - bounds.first) / max(1e-9, bounds.second - bounds.first)).toFloat().coerceIn(0f, 1f)
        val numText = formatSliderNum(cur, isInt)
        val valStr = "$numText${rv.suffix}"

        UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw - 58f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 4f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)

        val inlineEditor = activeInlineNumericEditor
        if (activeInlineNumericKey == key && inlineEditor != null && inlineEditor.focused) {
            val boxW = max(48f, UiDraw.measureText(inlineEditor.text, 10f, UiFontWeight.MEDIUM) + 16f)
            val boxRaw = HitRect(ix + iw - boxW, cy + 1f, boxW, 17f)
            UiDraw.fillBox(ctx, boxRaw.x, boxRaw.y, boxRaw.w, boxRaw.h, CentricTheme.PILL_DARK_HOVER, radius = 4f, borderColor = CentricTheme.PILL_FOCUS_BORDER, borderWidth = 1f)
            UiDraw.drawTextFieldContent(ctx, inlineEditor, boxRaw.x, boxRaw.y, boxRaw.w, boxRaw.h, fontSizePx = 10f, textColor = CentricTheme.TEXT_TITLE, weight = UiFontWeight.MEDIUM, paddingX = 4f)
            if (popupFree) {
                clampHitToClip(boxRaw, clipTop, clipBot)?.let { clamped ->
                    hitTextEditors.add(TextEditorEntry(clamped, inlineEditor, 10f, UiFontWeight.MEDIUM, 4f))
                }
            }
        } else {
            val vw = UiDraw.measureText(valStr, 10.2f, UiFontWeight.MEDIUM)
            val numHitRaw = HitRect(ix + iw - max(36f, vw + 8f), cy, max(36f, vw + 8f), 17f)
            val numHov = popupFree && my in clipTop..clipBot && numHitRaw.contains(mx, my)
            UiDraw.drawText(
                ctx, valStr, ix + iw - vw, cy + 4f, 10.2f,
                if (numHov) CentricTheme.ACCENT_BRIGHT else CentricTheme.ACCENT_TEXT,
                UiFontWeight.MEDIUM,
            )
            if (popupFree) {
                clampHitToClip(numHitRaw, clipTop, clipBot)?.let { clamped ->
                    hitInlineNumbers.add(clamped to {
                        openInlineSingleSliderEditor(key, rv, isInt, numText)
                    })
                }
            }
        }

        val ty = cy + 24f
        val hitRaw = HitRect(ix - 4f, ty - 9f, iw + 8f, 22f)
        val canHover = popupFree && my in clipTop..clipBot
        val active = activeSliderDrag?.value === rv || (canHover && hitRaw.contains(mx, my))
        maybeRequestValueTooltip(rv, ix, cy, iw, 18f, mx, my, canHover)
        if (popupFree) {
            clampHitToClip(hitRaw, clipTop, clipBot)?.let { clamped ->
                hitSliders.add(clamped to SliderDrag(rv, ix, iw, isUpper = true, isRange = false))
                hitSliderRightReset.add(clamped to {
                    rv.restore()
                    ConfigSystem.store(ModuleManager.modulesConfig)
                })
            }
        }

        UiDraw.fillBox(ctx, ix, ty, iw, CentricTheme.SLIDER_TRACK_H, CentricTheme.SLIDER_TRACK_BG, radius = CentricTheme.SLIDER_TRACK_H * 0.5f)
        val fillW = max(0f, iw * frac)
        if (fillW > 1f) {
            UiDraw.fillCssBox(
                ctx, ix, ty, fillW, CentricTheme.SLIDER_TRACK_H,
                CentricTheme.SLIDER_TRACK_H * 0.5f, CentricTheme.SLIDER_TRACK_H * 0.5f,
                CentricTheme.SLIDER_TRACK_H * 0.5f, CentricTheme.SLIDER_TRACK_H * 0.5f,
                CentricTheme.ACCENT_DEEP, CentricTheme.ACCENT_BRIGHT,
                CentricTheme.ACCENT_BRIGHT, CentricTheme.ACCENT_DEEP,
            )
        }
        val d = if (active) CentricTheme.SLIDER_THUMB_HOVER_D else CentricTheme.SLIDER_THUMB_D
        val tx = ix + iw * frac - d * 0.5f
        val thumbY = ty + (CentricTheme.SLIDER_TRACK_H - d) * 0.5f
        UiDraw.fillBox(ctx, tx - 0.5f, thumbY + 0.6f, d + 1f, d + 1f, CentricTheme.KNOB_SHADOW, radius = d * 0.5f)
        UiDraw.fillBox(ctx, tx, thumbY, d, d, CentricTheme.KNOB_WHITE, radius = d * 0.5f)
    }

    @Suppress("UNCHECKED_CAST")
    private fun openInlineSingleSliderEditor(key: String, rv: RangedValue<*>, isInt: Boolean, initial: String) {
        val bounds = numericBounds(rv.range)
        val ed = UiTextEditState(
            initialText = initial,
            numericOnly = true,
            allowFloat = !isInt,
            maxLength = 20,
            onCommit = { raw ->
                val parsed = raw.trim().toDoubleOrNull()
                if (parsed != null) {
                    val clamped = parsed.coerceIn(bounds.first, bounds.second)
                    if (isInt) {
                        (rv as RangedValue<Int>).set(clamped.roundToInt().coerceIn(bounds.first.roundToInt(), bounds.second.roundToInt()))
                    } else {
                        (rv as RangedValue<Float>).set(clamped.toFloat().coerceIn(bounds.first.toFloat(), bounds.second.toFloat()))
                    }
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
                if (activeInlineNumericKey == key) activeInlineNumericKey = null
            },
            onCancel = {
                if (activeInlineNumericKey == key) activeInlineNumericKey = null
            },
        )
        activeInlineNumericKey = key
        activeInlineNumericEditor = ed
        SettingOverlayManager.focusTextInput(ed, selectAll = true)
    }

    private fun drawRangeSliderRow(
        ctx: GuiGraphicsExtractor,
        key: String,
        label: String,
        rv: RangedValue<*>,
        ix: Float,
        cy: Float,
        iw: Float,
        mx: Float,
        my: Float,
        popupFree: Boolean,
        clipTop: Float,
        clipBot: Float,
    ) {
        val isInt = rv.valueType == ValueType.INT_RANGE
        val bounds = numericBounds(rv.range)
        val rangeVal = rv.get() as ClosedRange<*>
        val lo = (rangeVal.start as Number).toDouble()
        val hi = (rangeVal.endInclusive as Number).toDouble()
        val denom = max(1e-9, bounds.second - bounds.first)
        val f0 = ((lo - bounds.first) / denom).toFloat().coerceIn(0f, 1f)
        val f1 = ((hi - bounds.first) / denom).toFloat().coerceIn(0f, 1f)
        val loTxt = formatSliderNum(lo, isInt)
        val hiTxt = formatSliderNum(hi, isInt)
        val valStr = "$loTxt ~ $hiTxt"

        UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw - 72f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 4f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)

        val inlineEditor = activeInlineNumericEditor
        val editingLo = activeInlineNumericKey == "$key:lo"
        val editingHi = activeInlineNumericKey == "$key:hi"
        if ((editingLo || editingHi) && inlineEditor != null && inlineEditor.focused) {
            val boxW = max(52f, UiDraw.measureText(inlineEditor.text, 10f, UiFontWeight.MEDIUM) + 16f)
            val boxRaw = HitRect(ix + iw - boxW, cy + 1f, boxW, 17f)
            UiDraw.fillBox(ctx, boxRaw.x, boxRaw.y, boxRaw.w, boxRaw.h, CentricTheme.PILL_DARK_HOVER, radius = 4f, borderColor = CentricTheme.PILL_FOCUS_BORDER, borderWidth = 1f)
            UiDraw.drawTextFieldContent(ctx, inlineEditor, boxRaw.x, boxRaw.y, boxRaw.w, boxRaw.h, fontSizePx = 10f, textColor = CentricTheme.TEXT_TITLE, weight = UiFontWeight.MEDIUM, paddingX = 4f)
            if (popupFree) {
                clampHitToClip(boxRaw, clipTop, clipBot)?.let { clamped ->
                    hitTextEditors.add(TextEditorEntry(clamped, inlineEditor, 10f, UiFontWeight.MEDIUM, 4f))
                }
            }
        } else {
            val vw = UiDraw.measureText(valStr, 10f, UiFontWeight.MEDIUM)
            val loW = UiDraw.measureText(loTxt, 10f, UiFontWeight.MEDIUM)
            val textX = ix + iw - vw
            UiDraw.drawText(ctx, valStr, textX, cy + 4f, 10f, CentricTheme.ACCENT_TEXT, UiFontWeight.MEDIUM)
            if (popupFree) {
                val midSplit = textX + loW + 8f
                clampHitToClip(HitRect(textX - 4f, cy, midSplit - (textX - 4f), 17f), clipTop, clipBot)?.let { clamped ->
                    hitInlineNumbers.add(clamped to { openInlineRangeSliderEditor("$key:lo", rv, isInt, editUpper = false, initial = loTxt) })
                }
                clampHitToClip(HitRect(midSplit, cy, (ix + iw + 4f) - midSplit, 17f), clipTop, clipBot)?.let { clamped ->
                    hitInlineNumbers.add(clamped to { openInlineRangeSliderEditor("$key:hi", rv, isInt, editUpper = true, initial = hiTxt) })
                }
            }
        }

        val ty = cy + 24f
        val hitRaw = HitRect(ix - 4f, ty - 9f, iw + 8f, 22f)
        val canHover = popupFree && my in clipTop..clipBot
        maybeRequestValueTooltip(rv, ix, cy, iw, 18f, mx, my, canHover)
        if (popupFree) {
            clampHitToClip(hitRaw, clipTop, clipBot)?.let { clamped ->
                hitSliders.add(clamped to SliderDrag(rv, ix, iw, isUpper = true, isRange = true))
                hitSliderRightReset.add(clamped to {
                    rv.restore()
                    ConfigSystem.store(ModuleManager.modulesConfig)
                })
            }
        }

        UiDraw.fillBox(ctx, ix, ty, iw, CentricTheme.SLIDER_TRACK_H, CentricTheme.SLIDER_TRACK_BG, radius = CentricTheme.SLIDER_TRACK_H * 0.5f)
        val x0 = ix + iw * f0
        val spanW = max(CentricTheme.SLIDER_TRACK_H, iw * (f1 - f0))
        UiDraw.fillBox(ctx, x0, ty, spanW, CentricTheme.SLIDER_TRACK_H, CentricTheme.ACCENT, radius = CentricTheme.SLIDER_TRACK_H * 0.5f)

        for (fx in floatArrayOf(f0, f1)) {
            val d = if (activeSliderDrag?.value === rv) CentricTheme.SLIDER_THUMB_HOVER_D else CentricTheme.SLIDER_THUMB_D
            val tx = ix + iw * fx - d * 0.5f
            val thumbY = ty + (CentricTheme.SLIDER_TRACK_H - d) * 0.5f
            UiDraw.fillBox(ctx, tx - 0.5f, thumbY + 0.6f, d + 1f, d + 1f, CentricTheme.KNOB_SHADOW, radius = d * 0.5f)
            UiDraw.fillBox(ctx, tx, thumbY, d, d, CentricTheme.KNOB_WHITE, radius = d * 0.5f)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun openInlineRangeSliderEditor(key: String, rv: RangedValue<*>, isInt: Boolean, editUpper: Boolean, initial: String) {
        val bounds = numericBounds(rv.range)
        val ed = UiTextEditState(
            initialText = initial,
            numericOnly = true,
            allowFloat = !isInt,
            maxLength = 20,
            onCommit = { raw ->
                val parsed = raw.trim().toDoubleOrNull()
                if (parsed != null) {
                    val cur = rv.get() as ClosedRange<*>
                    val lo = (cur.start as Number).toDouble()
                    val hi = (cur.endInclusive as Number).toDouble()
                    val n = parsed.coerceIn(bounds.first, bounds.second)
                    val nextLo = if (editUpper) min(lo, n) else n
                    val nextHi = if (editUpper) n else max(hi, n)
                    val a = min(nextLo, nextHi)
                    val b = max(nextLo, nextHi)
                    if (isInt) {
                        (rv as RangedValue<IntRange>).set(a.roundToInt()..b.roundToInt())
                    } else {
                        (rv as RangedValue<ClosedFloatingPointRange<Float>>).set(a.toFloat()..b.toFloat())
                    }
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
                if (activeInlineNumericKey == key) activeInlineNumericKey = null
            },
            onCancel = {
                if (activeInlineNumericKey == key) activeInlineNumericKey = null
            },
        )
        activeInlineNumericKey = key
        activeInlineNumericEditor = ed
        SettingOverlayManager.focusTextInput(ed, selectAll = true)
    }

    private fun drawDropdownRow(
        ctx: GuiGraphicsExtractor,
        key: String,
        label: String,
        current: String,
        options: List<String>,
        ix: Float,
        cy: Float,
        iw: Float,
        mx: Float,
        my: Float,
        popupFree: Boolean,
        clipTop: Float,
        clipBot: Float,
        onSelect: (Int) -> Unit,
        onRightCycle: () -> Unit,
    ) {
        UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw * 0.42f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 8.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
        val pillW = min(132f, iw * 0.56f)
        val pillX = ix + iw - pillW
        val pillRaw = HitRect(pillX, cy + 2f, pillW, CentricTheme.CONTROL_PILL_H)
        val isOpen = openDropdown?.key == key
        val hov = popupFree && my in clipTop..clipBot && pillRaw.contains(mx, my)
        val bg = if (isOpen || hov) CentricTheme.PILL_DARK_HOVER else CentricTheme.PILL_DARK_BG
        val border = if (isOpen) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER
        UiDraw.fillBox(ctx, pillRaw.x, pillRaw.y, pillRaw.w, pillRaw.h, bg, radius = CentricTheme.CONTROL_PILL_R, borderColor = border, borderWidth = 1f)

        val txt = UiDraw.ellipsize(current, pillW - 28f, 10.2f, UiFontWeight.MEDIUM)
        UiDraw.drawText(ctx, txt, pillRaw.x + 10f, pillRaw.y + 7.5f, 10.2f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)

        ctx.pose().pushMatrix()
        ctx.pose().translate(pillRaw.x + pillRaw.w - 13f, pillRaw.y + pillRaw.h * 0.5f)
        if (isOpen) ctx.pose().rotate(Math.PI.toFloat())
        UiDraw.drawTextureRect(ctx, CentricTheme.ICON_CHEVRON_DOWN, -4.5f, -4.5f, 9f, 9f, CentricTheme.TEXT_PRIMARY)
        ctx.pose().popMatrix()

        if (popupFree || isOpen) {
            clampHitToClip(pillRaw, clipTop, clipBot)?.let { clamped ->
                hitDropdowns.add(
                    Triple(
                        clamped,
                        {
                            openColorPicker = null
                            SettingOverlayManager.closeDropdown()
                            openDropdown = if (isOpen) {
                                null
                            } else {
                                OpenDropdown(key, pillRaw.x, pillRaw.y + pillRaw.h + 4f, pillRaw.w, options, current, onSelect)
                            }
                        },
                        onRightCycle,
                    )
                )
            }
        }
    }

    private fun dropdownBox(dd: OpenDropdown): HitRect {
        val itemH = 24f
        val maxH = min(dd.options.size * itemH + 8f, 180f)
        val drawY = if (dd.y + maxH > CentricTheme.PANEL_H - 6f) {
            (dd.y - CentricTheme.CONTROL_PILL_H - 8f - maxH).coerceAtLeast(6f)
        } else {
            dd.y
        }
        return HitRect(dd.x, drawY, dd.width, maxH)
    }

    private fun renderDropdownOverlay(ctx: GuiGraphicsExtractor, dd: OpenDropdown, mx: Float, my: Float) {
        val itemH = 24f
        val box = dropdownBox(dd)
        UiDraw.fillBox(
            ctx, box.x, box.y, box.w, box.h,
            CentricTheme.DROPDOWN_POPUP_BG,
            radius = 7f,
            borderColor = CentricTheme.DROPDOWN_POPUP_BORDER,
            borderWidth = 1f,
            shadowColor = 0xAA02060A.toInt(),
            shadowBlur = 12f,
        )
        UiDraw.withCssScissor(ctx, box.x, box.y + 2f, box.w, box.h - 4f) {
            dd.options.forEachIndexed { idx, opt ->
                val oy = box.y + 4f + idx * itemH - dd.scroll
                if (oy + itemH < box.y || oy > box.y + box.h) return@forEachIndexed
                val hovered = mx >= box.x + 3f && mx <= box.x + box.w - 3f && my >= max(box.y, oy) && my <= min(box.y + box.h, oy + itemH)
                val active = opt == dd.current
                if (hovered) {
                    UiDraw.fillBox(ctx, box.x + 4f, oy + 1f, box.w - 8f, itemH - 2f, CentricTheme.DROPDOWN_ITEM_HOVER, radius = 4f)
                }
                val col = when {
                    active -> CentricTheme.ACCENT_BRIGHT
                    hovered -> CentricTheme.TEXT_TITLE
                    else -> CentricTheme.TEXT_PRIMARY
                }
                UiDraw.drawText(ctx, UiDraw.ellipsize(opt, box.w - 20f, 10f, UiFontWeight.MEDIUM), box.x + 10f, oy + 6.5f, 10f, col, UiFontWeight.MEDIUM)
            }
        }
    }

    private val colorPresets = intArrayOf(
        0xFF4677FF.toInt(), // Modern Blue
        0xFFF4B8C6.toInt(), // Gaussian Rose
        0xFFF4F7FF.toInt(), // Frost White
        0xFF0E95AD.toInt(), // Pharos Teal
        0xFF10B981.toInt(), // Emerald
        0xFF8B5CF6.toInt(), // Amethyst
        0xFFF59E0B.toInt(), // Amber Gold
        0xFFEF4444.toInt(), // Crimson Red
    )

    private fun colorPickerBox(cp: OpenColorPicker): HitRect {
        val w = 204f
        val h = 200f
        val x = (cp.anchorX - w).coerceIn(CentricTheme.MAIN_X + 6f, CentricTheme.PANEL_W - w - 8f)
        val y = if (cp.anchorY + h > CentricTheme.PANEL_H - 8f) {
            (cp.anchorY - 24f - h).coerceAtLeast(8f)
        } else {
            cp.anchorY
        }
        return HitRect(x, y, w, h)
    }

    private fun renderColorPickerOverlay(ctx: GuiGraphicsExtractor, cp: OpenColorPicker, mx: Float, my: Float) {
        val box = colorPickerBox(cp)
        UiDraw.fillBox(
            ctx, box.x, box.y, box.w, box.h,
            UiPalette.dropdownBg,
            radius = 8f,
            borderColor = UiPalette.dropdownBorder,
            borderWidth = 1f,
            shadowColor = UiPalette.black(0.62f),
            shadowBlur = 14f,
        )

        val ix = box.x + 10f
        val iw = box.w - 20f
        val argb = cp.currentArgb()
        cp.hexEditor.setTextExternal(OpenColorPicker.formatHex(cp.value.get()))

        // Header swatch + label + interactive hex editor + close button
        UiDraw.drawAlphaCheckerBar(ctx, ix, box.y + 8f, 18f, 15f, argb)
        UiDraw.fillBox(ctx, ix, box.y + 8f, 18f, 15f, argb, radius = 3f, borderColor = UiPalette.white(0.35f), borderWidth = 0.8f)
        UiDraw.drawText(ctx, UiDraw.ellipsize(cp.label, iw - 108f, 9.4f, UiFontWeight.SEMIBOLD), ix + 23f, box.y + 10f, 9.4f, UiPalette.TEXT_COLOR, UiFontWeight.SEMIBOLD)

        val hexBoxW = 64f
        val hexBoxX = box.x + box.w - 24f - hexBoxW
        UiDraw.fillBox(
            ctx, hexBoxX, box.y + 8f, hexBoxW, 15f,
            UiPalette.inputBg, radius = 3f,
            borderColor = if (cp.hexEditor.focused) UiPalette.accent(1f) else UiPalette.inputBorder,
            borderWidth = 0.9f,
        )
        UiDraw.drawTextFieldContent(
            ctx, cp.hexEditor, hexBoxX, box.y + 8f, hexBoxW, 15f,
            fontSizePx = 7.8f, textColor = UiPalette.TEXT_COLOR, weight = UiFontWeight.MONOSPACE, paddingX = 3.5f,
        )

        val closeX = box.x + box.w - 19f
        val closeHov = mx >= closeX && mx <= closeX + 16f && my >= box.y + 6f && my <= box.y + 24f
        UiDraw.drawText(
            ctx, "×", closeX + 2f, box.y + 7f, 12f,
            if (closeHov) UiPalette.TEXT_COLOR else UiPalette.TEXT_DIMMED_COLOR,
            UiFontWeight.MEDIUM,
        )

        // 2D Saturation-Value picker square
        val svY = box.y + 30f
        val svH = 98f
        UiDraw.drawSvPickerSquare(ctx, ix, svY, iw, svH, cp.hue, radius = 4f)
        val thumbX = ix + cp.sat * iw
        val thumbY = svY + (1f - cp.bri) * svH
        val opaqueRgb = (0xFF shl 24) or (Color.HSBtoRGB(cp.hue, cp.sat, cp.bri) and 0x00FFFFFF)
        UiDraw.fillBox(ctx, thumbX - 5f, thumbY - 5f, 10f, 10f, opaqueRgb, radius = 5f, borderColor = UiPalette.TEXT_COLOR, borderWidth = 1.5f)

        // Hue rainbow strip
        val barH = 10f
        val hueY = svY + svH + 9f
        UiDraw.drawHueBar(ctx, ix, hueY, iw, barH)
        val hueRgb = (0xFF shl 24) or (Color.HSBtoRGB(cp.hue, 1f, 1f) and 0x00FFFFFF)
        UiDraw.fillBox(ctx, ix + cp.hue * iw - 5f, hueY - 1f, 10f, barH + 2f, hueRgb, radius = 5f, borderColor = UiPalette.TEXT_COLOR, borderWidth = 1.5f)

        // Alpha checker strip
        val alphaY = hueY + barH + 9f
        UiDraw.drawAlphaCheckerBar(ctx, ix, alphaY, iw, barH, argb)
        UiDraw.fillBox(ctx, ix + cp.alpha * iw - 5f, alphaY - 1f, 10f, barH + 2f, argb, radius = 5f, borderColor = UiPalette.TEXT_COLOR, borderWidth = 1.5f)

        // 8 quick-select presets matching all ClickGUI styles
        val py = alphaY + barH + 12f
        val sw = 16f
        val gap = (iw - sw * colorPresets.size) / (colorPresets.size - 1)
        colorPresets.forEachIndexed { i, pCol ->
            val sx = ix + i * (sw + gap)
            val hov = mx >= sx && mx <= sx + sw && my >= py && my <= py + sw
            UiDraw.fillBox(
                ctx, sx, py, sw, sw, pCol,
                radius = 4f,
                borderColor = if (hov) UiPalette.TEXT_COLOR else UiPalette.white(0.28f),
                borderWidth = if (hov) 1.5f else 0.8f,
            )
        }
    }

    private fun applyColorChannelAt(cp: OpenColorPicker, channel: Int, mx: Float, my: Float) {
        val box = colorPickerBox(cp)
        val ix = box.x + 10f
        val iw = box.w - 20f
        val svY = box.y + 30f
        val svH = 98f
        when (channel) {
            0 -> {
                cp.sat = ((mx - ix) / max(1f, iw)).coerceIn(0f, 1f)
                cp.bri = (1f - (my - svY) / svH).coerceIn(0f, 1f)
            }
            1 -> cp.hue = ((mx - ix) / max(1f, iw)).coerceIn(0f, 1f)
            2 -> cp.alpha = ((mx - ix) / max(1f, iw)).coerceIn(0f, 1f)
        }
        cp.apply()
    }

    private fun clearAllBindCaptures() {
        listeningBindModule = null
        listeningBindValue = null
        listeningKeyValue = null
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = toLocalX(event.x())
        val my = toLocalY(event.y())
        val btn = event.button()
        val shiftHeld = event.hasShiftDown()

        // 0. Delegated SettingOverlayManager key/mouse capture
        if (SettingOverlayManager.handleMouseCapture(btn)) {
            SettingOverlayManager.syncNativeTextInputFocus(this)
            return true
        }

        // 0b. Pharos keybind mouse capture — left-click cancels cleanly WITHOUT binding MOUSE_BUTTON_LEFT!
        if (listeningBindModule != null || listeningBindValue != null || listeningKeyValue != null) {
            if (btn != InputConstants.MOUSE_BUTTON_LEFT) {
                val key = InputConstants.Type.MOUSE.getOrCreate(btn)
                listeningBindModule?.let { it.bindValue.set(it.bind.copy(boundKey = key)) }
                listeningBindValue?.let { it.set(it.get().copy(boundKey = key)) }
                listeningKeyValue?.set(key)
                ConfigSystem.store(ModuleManager.modulesConfig)
            }
            clearAllBindCaptures()
            return true
        }

        // 1. Delegated SettingOverlayManager dropdown portal
        if (SettingOverlayManager.hasOpenDropdown) {
            if (SettingOverlayManager.handleDropdownMouseClick(mx, my, btn, CentricTheme.PANEL_W, CentricTheme.PANEL_H)) {
                ConfigSystem.store(ModuleManager.modulesConfig)
                return true
            }
            SettingOverlayManager.closeDropdown()
            return true
        }

        // 2. Open Color Picker captures clicks first (click outside closes & consumes!)
        openColorPicker?.let { cp ->
            val box = colorPickerBox(cp)
            val closeX = box.x + box.w - 20f
            if (mx >= closeX && mx <= closeX + 16f && my >= box.y + 6f && my <= box.y + 24f) {
                if (cp.hexEditor.focused) SettingOverlayManager.clearTextInputFocus(commit = true, screen = this)
                openColorPicker = null
                activeColorChannel = -1
                ConfigSystem.store(ModuleManager.modulesConfig)
                return true
            }
            if (box.contains(mx, my)) {
                val hexBoxW = 64f
                val hexBoxX = box.x + box.w - 24f - hexBoxW
                val hexRect = HitRect(hexBoxX, box.y + 8f, hexBoxW, 15f)
                if (btn == InputConstants.MOUSE_BUTTON_LEFT && hexRect.contains(mx, my)) {
                    SettingOverlayManager.focusTextInput(cp.hexEditor, selectAll = true)
                    cp.hexEditor.onMouseDown(mx - (hexBoxX + 3.5f), 7.8f, UiFontWeight.MONOSPACE, shiftHeld)
                    return true
                }
                if (cp.hexEditor.focused) {
                    SettingOverlayManager.clearTextInputFocus(commit = true, screen = this)
                }
                if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
                    val ix = box.x + 10f
                    val iw = box.w - 20f
                    val svY = box.y + 30f
                    val svH = 98f
                    val hueY = svY + svH + 9f
                    val alphaY = hueY + 19f
                    if (mx >= ix - 2f && mx <= ix + iw + 2f && my >= svY - 2f && my <= svY + svH + 2f) {
                        activeColorChannel = 0
                        applyColorChannelAt(cp, 0, mx, my)
                        return true
                    }
                    if (mx >= ix - 4f && mx <= ix + iw + 4f && my >= hueY - 4f && my <= hueY + 14f) {
                        activeColorChannel = 1
                        applyColorChannelAt(cp, 1, mx, my)
                        return true
                    }
                    if (mx >= ix - 4f && mx <= ix + iw + 4f && my >= alphaY - 4f && my <= alphaY + 14f) {
                        activeColorChannel = 2
                        applyColorChannelAt(cp, 2, mx, my)
                        return true
                    }
                    val py = alphaY + 22f
                    val sw = 16f
                    val gap = (iw - sw * colorPresets.size) / (colorPresets.size - 1)
                    colorPresets.forEachIndexed { i, pCol ->
                        val sx = ix + i * (sw + gap)
                        if (mx >= sx && mx <= sx + sw && my >= py && my <= py + sw) {
                            val hsb = Color.RGBtoHSB((pCol ushr 16) and 0xFF, (pCol ushr 8) and 0xFF, pCol and 0xFF, null)
                            cp.hue = hsb[0]; cp.sat = hsb[1]; cp.bri = hsb[2]
                            cp.apply()
                            ConfigSystem.store(ModuleManager.modulesConfig)
                            return true
                        }
                    }
                }
                return true
            }
            if (cp.hexEditor.focused) SettingOverlayManager.clearTextInputFocus(commit = true, screen = this)
            openColorPicker = null
            activeColorChannel = -1
            ConfigSystem.store(ModuleManager.modulesConfig)
            return true
        }

        // 3. Open Dropdown captures clicks & vertical touch-drag scrolling (click outside closes & consumes!)
        openDropdown?.let { dd ->
            val itemH = 24f
            val box = dropdownBox(dd)
            if (box.contains(mx, my)) {
                if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
                    val idx = ((my - box.y - 4f + dd.scroll) / itemH).toInt()
                    val maxS = max(0f, dd.options.size * itemH + 8f - box.h)
                    if (maxS > 1f) {
                        dropdownDragCandidate = true
                        dropdownDragScrolling = false
                        dropdownDragStartY = my
                        dropdownDragStartScroll = dd.scroll
                        pendingDropdownOptionIdx = idx
                    } else {
                        if (idx in dd.options.indices) dd.onSelect(idx)
                        openDropdown = null
                    }
                }
                return true
            }
            openDropdown = null
            return true
        }

        // Unfocus any active text editor before routing click (re-focused below if clicked inside one)
        val wasInlineKey = activeInlineNumericKey
        SettingOverlayManager.clearTextInputFocus(commit = true, screen = this)
        if (wasInlineKey != null) activeInlineNumericKey = null

        // 4. Search pill & clear button
        if (hitSearchClear.contains(mx, my) && searchEditor.text.isNotEmpty()) {
            if (btn == InputConstants.MOUSE_BUTTON_LEFT || btn == InputConstants.MOUSE_BUTTON_RIGHT) {
                searchEditor.forceText("")
                searchEditor.onChanged?.invoke("")
                SettingOverlayManager.focusTextInput(searchEditor, selectAll = false)
                SettingOverlayManager.syncNativeTextInputFocus(this)
            }
            return true
        }
        if (hitSearchPill.contains(mx, my)) {
            if (btn == InputConstants.MOUSE_BUTTON_RIGHT) {
                searchEditor.forceText("")
                searchEditor.onChanged?.invoke("")
                SettingOverlayManager.focusTextInput(searchEditor, selectAll = false)
            } else if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
                SettingOverlayManager.focusTextInput(searchEditor, selectAll = false)
                searchEditor.onMouseDown(mx - (hitSearchPill.x + 27f), 10.2f, UiFontWeight.MEDIUM, shiftHeld)
            }
            SettingOverlayManager.syncNativeTextInputFocus(this)
            return true
        }

        if (mx in 0f..CentricTheme.PANEL_W && my in 0f..CentricTheme.PANEL_H) {
            if (clickRipples.size > 6) clickRipples.removeAt(0)
            clickRipples.add(ClickRipple(mx, my))
        }

        // 5. Left icon rail clicks
        if (btn == InputConstants.MOUSE_BUTTON_LEFT && hitLogoBtn.contains(mx, my)) {
            searchEditor.forceText("")
            themePanelActive = false
            activeRailIdx = 0
            sidebarScrollTarget = 0f
            mainScrollTarget = 0f
            return true
        }
        for ((r, idx) in hitRailTabs) {
            if (r.contains(mx, my)) {
                if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
                    searchEditor.forceText("")
                    themePanelActive = false
                    activeRailIdx = idx
                    sidebarScrollTarget = 0f
                    sidebarScroll = 0f
                    mainScrollTarget = 0f
                    mainScroll = 0f
                    selectedModule = modulesForActiveView().firstOrNull()
                }
                return true
            }
        }
        if (hitPaletteBtn.contains(mx, my)) {
            if (btn == InputConstants.MOUSE_BUTTON_RIGHT) {
                mc.gui.setScreen(TabbedClickGuiScreen(initialTab = 2))
            } else if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
                themePanelActive = !themePanelActive
                mainScrollTarget = 0f
                mainScroll = 0f
            }
            return true
        }
        if (btn == InputConstants.MOUSE_BUTTON_LEFT && hitDocBtn.contains(mx, my)) {
            mc.gui.setScreen(TabbedClickGuiScreen(initialTab = 1))
            return true
        }

        // 6. Sidebar scrollbar thumb drag + touch/mouse vertical swipe scrolling + module rows
        val sideClipTop = CentricTheme.MODULE_ROW_START_Y - 4f
        val sideClipH = CentricTheme.PANEL_H - sideClipTop - 6f
        val maxSideScroll = max(0f, sidebarContentH - sideClipH)
        if (btn == InputConstants.MOUSE_BUTTON_LEFT &&
            maxSideScroll > 1f &&
            mx in (CentricTheme.MAIN_X - 9f)..CentricTheme.MAIN_X &&
            my in sideClipTop..(sideClipTop + sideClipH)
        ) {
            val thumbH = max(24f, sideClipH * (sideClipH / sidebarContentH))
            val thumbY = sideClipTop + (sidebarScroll / maxSideScroll) * max(0f, sideClipH - thumbH)
            draggingSidebarScrollbar = true
            if (my in thumbY..(thumbY + thumbH)) {
                sidebarScrollbarGrabOffsetY = my - thumbY
            } else {
                sidebarScrollbarGrabOffsetY = thumbH * 0.5f
                val ratio = ((my - sideClipTop - sidebarScrollbarGrabOffsetY) / max(1f, sideClipH - thumbH)).coerceIn(0f, 1f)
                sidebarScrollTarget = ratio * maxSideScroll
                sidebarScroll = sidebarScrollTarget
            }
            return true
        }

        for (rowHit in hitModuleRows) {
            if (!rowHit.rowRect.contains(mx, my)) continue
            val mod = rowHit.module
            if (btn == InputConstants.MOUSE_BUTTON_RIGHT) {
                selectModuleForInspection(mod)
                return true
            }
            if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
                val inspectClick = rowHit.chevronRect.contains(mx, my) || mod.disableActivation || shiftHeld
                val clickAction: () -> Unit = if (inspectClick) {
                    { selectModuleForInspection(mod) }
                } else {
                    {
                        mod.enabled = !mod.enabled
                        if (selectedModule == null) selectedModule = mod
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    }
                }
                if (maxSideScroll > 1f) {
                    sidebarDragCandidate = true
                    sidebarDragScrolling = false
                    sidebarDragStartY = my
                    sidebarDragStartScroll = sidebarScroll
                    pendingSidebarAction = clickAction
                } else {
                    clickAction()
                }
                return true
            }
        }

        if (btn == InputConstants.MOUSE_BUTTON_LEFT &&
            maxSideScroll > 1f &&
            mx in CentricTheme.SIDEBAR_X..CentricTheme.MAIN_X &&
            my in sideClipTop..(sideClipTop + sideClipH)
        ) {
            sidebarDragCandidate = true
            sidebarDragScrolling = false
            sidebarDragStartY = my
            sidebarDragStartScroll = sidebarScroll
            pendingSidebarAction = null
            return true
        }

        // 7. Main pane scrollbar drag
        val mainClipTop = CentricTheme.HEADER_H
        val mainClipH = CentricTheme.PANEL_H - mainClipTop - 6f
        val maxMainScroll = max(0f, mainContentH - mainClipH)
        if (btn == InputConstants.MOUSE_BUTTON_LEFT &&
            maxMainScroll > 1f &&
            mx in (CentricTheme.PANEL_W - 10f)..CentricTheme.PANEL_W &&
            my in mainClipTop..(mainClipTop + mainClipH)
        ) {
            val thumbH = max(28f, mainClipH * (mainClipH / mainContentH))
            val thumbY = mainClipTop + (mainScroll / maxMainScroll) * max(0f, mainClipH - thumbH)
            draggingMainScrollbar = true
            if (my in thumbY..(thumbY + thumbH)) {
                mainScrollbarGrabOffsetY = my - thumbY
            } else {
                mainScrollbarGrabOffsetY = thumbH * 0.5f
                val ratio = ((my - mainClipTop - mainScrollbarGrabOffsetY) / max(1f, mainClipH - thumbH)).coerceIn(0f, 1f)
                mainScrollTarget = ratio * maxMainScroll
                mainScroll = mainScrollTarget
            }
            return true
        }

        // 8. Immediate horizontal/text/delegated widgets inside main masonry cards
        if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
            for (te in hitTextEditors) {
                if (te.rect.contains(mx, my)) {
                    SettingOverlayManager.focusTextInput(te.editor, selectAll = false)
                    te.editor.onMouseDown(mx - (te.rect.x + te.padX), te.fontSize, te.weight, shiftHeld)
                    SettingOverlayManager.syncNativeTextInputFocus(this)
                    return true
                }
            }
            for ((r, action) in hitInlineNumbers) {
                if (r.contains(mx, my)) {
                    action()
                    SettingOverlayManager.syncNativeTextInputFocus(this)
                    return true
                }
            }
            for ((r, drag) in hitSliders) {
                if (r.contains(mx, my)) {
                    if (drag.isRange) {
                        val bounds = numericBounds(drag.value.range)
                        val cur = drag.value.get() as ClosedRange<*>
                        val denom = max(1e-9, bounds.second - bounds.first)
                        val xLo = drag.trackX + drag.trackW * (((cur.start as Number).toDouble() - bounds.first) / denom).toFloat().coerceIn(0f, 1f)
                        val xHi = drag.trackX + drag.trackW * (((cur.endInclusive as Number).toDouble() - bounds.first) / denom).toFloat().coerceIn(0f, 1f)
                        val dLo = abs(mx - xLo)
                        val dHi = abs(mx - xHi)
                        drag.isUpper = if (abs(dLo - dHi) < 2f) mx >= xHi else dHi <= dLo
                    }
                    activeSliderDrag = drag
                    applySliderAt(drag, mx, shiftHeld = shiftHeld)
                    return true
                }
            }
        } else if (btn == InputConstants.MOUSE_BUTTON_RIGHT) {
            for ((r, resetAction) in hitSliderRightReset) {
                if (r.contains(mx, my)) {
                    resetAction()
                    return true
                }
            }
        }

        // Delegated specialized SettingNodes (RegistryList, Curve, Vector, File, MutableList, etc.)
        for (dn in hitDelegatedNodes) {
            if (dn.rect.contains(mx, my)) {
                if (dn.node.mouseClicked(mx, my, btn, shiftHeld)) {
                    activeDelegatedNode = dn.node
                    SettingOverlayManager.syncNativeTextInputFocus(this)
                    ConfigSystem.store(ModuleManager.modulesConfig)
                    return true
                }
            }
        }

        // Clickable card controls (support touch vertical swipe-to-scroll when main pane overflows!)
        fun runOrDeferMainClick(action: () -> Unit): Boolean {
            if (btn == InputConstants.MOUSE_BUTTON_LEFT && maxMainScroll > 1f) {
                mainDragCandidate = true
                mainDragScrolling = false
                mainDragStartY = my
                mainDragStartScroll = mainScroll
                pendingMainAction = action
            } else {
                action()
            }
            return true
        }

        if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
            for ((r, action) in hitResetBtns) if (r.contains(mx, my)) return runOrDeferMainClick(action)
            for ((r, leftOpen, _) in hitDropdowns) if (r.contains(mx, my)) return runOrDeferMainClick(leftOpen)
            for ((r, leftListen, _) in hitBindButtons) if (r.contains(mx, my)) return runOrDeferMainClick(leftListen)
            for ((r, action) in hitToggles) if (r.contains(mx, my)) return runOrDeferMainClick(action)
            for ((r, leftClick, _) in hitChips) if (r.contains(mx, my)) return runOrDeferMainClick(leftClick)
            for ((r, action) in hitColors) if (r.contains(mx, my)) return runOrDeferMainClick(action)
        } else if (btn == InputConstants.MOUSE_BUTTON_RIGHT) {
            for ((r, _, rightCycle) in hitDropdowns) if (r.contains(mx, my)) { rightCycle(); return true }
            for ((r, _, rightClear) in hitBindButtons) if (r.contains(mx, my)) { rightClear(); return true }
            for ((r, _, rightClick) in hitChips) if (r.contains(mx, my) && rightClick != null) { rightClick(); return true }
        }

        // Empty area inside main masonry pane -> start vertical touch/mouse drag scroll
        if (btn == InputConstants.MOUSE_BUTTON_LEFT &&
            maxMainScroll > 1f &&
            mx in CentricTheme.MAIN_X..CentricTheme.PANEL_W &&
            my in mainClipTop..(mainClipTop + mainClipH)
        ) {
            mainDragCandidate = true
            mainDragScrolling = false
            mainDragStartY = my
            mainDragStartScroll = mainScroll
            pendingMainAction = null
            return true
        }

        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val mx = toLocalX(event.x())
        val my = toLocalY(event.y())
        val btn = event.button()

        val cp = openColorPicker
        if (cp != null) {
            if (cp.hexEditor.focused && btn == InputConstants.MOUSE_BUTTON_LEFT) {
                val box = colorPickerBox(cp)
                val hexBoxX = box.x + box.w - 24f - 64f
                cp.hexEditor.onMouseDrag(mx - (hexBoxX + 3.5f), 7.8f, UiFontWeight.MONOSPACE)
                return true
            }
            if (activeColorChannel >= 0) {
                applyColorChannelAt(cp, activeColorChannel, mx, my)
                return true
            }
        }

        if (dropdownDragCandidate && btn == InputConstants.MOUSE_BUTTON_LEFT) {
            val dd = openDropdown
            if (dd != null) {
                val dragDy = my - dropdownDragStartY
                if (!dropdownDragScrolling && abs(dragDy) > 4f) {
                    dropdownDragScrolling = true
                    pendingDropdownOptionIdx = -1
                }
                if (dropdownDragScrolling) {
                    val box = dropdownBox(dd)
                    val maxS = max(0f, dd.options.size * 24f + 8f - box.h)
                    dd.scroll = (dropdownDragStartScroll - dragDy).coerceIn(0f, maxS)
                    return true
                }
            }
        }

        if (searchEditor.focused && btn == InputConstants.MOUSE_BUTTON_LEFT) {
            searchEditor.onMouseDrag(mx - (hitSearchPill.x + 27f), 10.2f, UiFontWeight.MEDIUM)
            return true
        }

        for (te in hitTextEditors) {
            if (te.editor.focused && btn == InputConstants.MOUSE_BUTTON_LEFT) {
                te.editor.onMouseDrag(mx - (te.rect.x + te.padX), te.fontSize, te.weight)
                return true
            }
        }

        activeSliderDrag?.let { drag ->
            applySliderAt(drag, mx, shiftHeld = event.hasShiftDown())
            return true
        }

        activeDelegatedNode?.let { node ->
            if (node.mouseDragged(mx, my, btn)) {
                ConfigSystem.store(ModuleManager.modulesConfig)
                return true
            }
        }

        if (draggingSidebarScrollbar && btn == InputConstants.MOUSE_BUTTON_LEFT) {
            val clipTop = CentricTheme.MODULE_ROW_START_Y - 4f
            val clipH = CentricTheme.PANEL_H - clipTop - 6f
            val maxSide = max(0f, sidebarContentH - clipH)
            if (maxSide > 0f && clipH > 1f) {
                val thumbH = max(24f, clipH * (clipH / sidebarContentH))
                val ratio = ((my - clipTop - sidebarScrollbarGrabOffsetY) / max(1f, clipH - thumbH)).coerceIn(0f, 1f)
                sidebarScrollTarget = ratio * maxSide
                sidebarScroll = sidebarScrollTarget
            }
            return true
        }

        if (sidebarDragCandidate && btn == InputConstants.MOUSE_BUTTON_LEFT) {
            val dragDy = my - sidebarDragStartY
            if (!sidebarDragScrolling && abs(dragDy) > 5f) {
                sidebarDragScrolling = true
                pendingSidebarAction = null
            }
            if (sidebarDragScrolling) {
                val clipTop = CentricTheme.MODULE_ROW_START_Y - 4f
                val clipH = CentricTheme.PANEL_H - clipTop - 6f
                val maxSide = max(0f, sidebarContentH - clipH)
                sidebarScrollTarget = (sidebarDragStartScroll - dragDy).coerceIn(0f, maxSide)
                sidebarScroll = sidebarScrollTarget
                return true
            }
        }

        if (draggingMainScrollbar && btn == InputConstants.MOUSE_BUTTON_LEFT) {
            val clipTop = CentricTheme.HEADER_H
            val clipH = CentricTheme.PANEL_H - clipTop - 6f
            val maxMain = max(0f, mainContentH - clipH)
            if (maxMain > 0f && clipH > 1f) {
                val thumbH = max(28f, clipH * (clipH / mainContentH))
                val ratio = ((my - clipTop - mainScrollbarGrabOffsetY) / max(1f, clipH - thumbH)).coerceIn(0f, 1f)
                mainScrollTarget = ratio * maxMain
                mainScroll = mainScrollTarget
            }
            return true
        }

        if (mainDragCandidate && btn == InputConstants.MOUSE_BUTTON_LEFT) {
            val dragDy = my - mainDragStartY
            if (!mainDragScrolling && abs(dragDy) > 5f) {
                mainDragScrolling = true
                pendingMainAction = null
            }
            if (mainDragScrolling) {
                val clipTop = CentricTheme.HEADER_H
                val clipH = CentricTheme.PANEL_H - clipTop - 6f
                val maxMain = max(0f, mainContentH - clipH)
                mainScrollTarget = (mainDragStartScroll - dragDy).coerceIn(0f, maxMain)
                mainScroll = mainScrollTarget
                return true
            }
        }

        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        val mx = toLocalX(event.x())
        val my = toLocalY(event.y())
        val btn = event.button()

        searchEditor.onMouseUp()
        openColorPicker?.hexEditor?.onMouseUp()
        for (te in hitTextEditors) te.editor.onMouseUp()

        if (activeColorChannel >= 0) {
            activeColorChannel = -1
            ConfigSystem.store(ModuleManager.modulesConfig)
        }
        if (activeSliderDrag != null) {
            activeSliderDrag = null
            ConfigSystem.store(ModuleManager.modulesConfig)
        }
        activeDelegatedNode?.let { node ->
            node.mouseReleased(mx, my, btn)
            activeDelegatedNode = null
            ConfigSystem.store(ModuleManager.modulesConfig)
        }

        if (dropdownDragCandidate) {
            if (!dropdownDragScrolling && btn == InputConstants.MOUSE_BUTTON_LEFT) {
                val dd = openDropdown
                if (dd != null && pendingDropdownOptionIdx in dd.options.indices) {
                    dd.onSelect(pendingDropdownOptionIdx)
                }
                openDropdown = null
            }
            dropdownDragCandidate = false
            dropdownDragScrolling = false
            pendingDropdownOptionIdx = -1
            return true
        }

        draggingSidebarScrollbar = false
        if (sidebarDragCandidate) {
            val act = pendingSidebarAction
            if (!sidebarDragScrolling && act != null && btn == InputConstants.MOUSE_BUTTON_LEFT) {
                act()
            }
            sidebarDragCandidate = false
            sidebarDragScrolling = false
            pendingSidebarAction = null
        }

        draggingMainScrollbar = false
        if (mainDragCandidate) {
            val act = pendingMainAction
            if (!mainDragScrolling && act != null && btn == InputConstants.MOUSE_BUTTON_LEFT) {
                act()
            }
            mainDragCandidate = false
            mainDragScrolling = false
            pendingMainAction = null
        }

        return super.mouseReleased(event)
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val mx = toLocalX(x)
        val my = toLocalY(y)
        val delta = (-scrollY * 32.0).toFloat()

        if (SettingOverlayManager.hasOpenDropdown &&
            SettingOverlayManager.handleDropdownScroll(mx, my, scrollY, CentricTheme.PANEL_W, CentricTheme.PANEL_H)
        ) {
            return true
        }

        openDropdown?.let { dd ->
            val box = dropdownBox(dd)
            val maxS = max(0f, dd.options.size * 24f + 8f - box.h)
            dd.scroll = (dd.scroll + delta).coerceIn(0f, maxS)
            return true
        }

        for (dn in hitDelegatedNodes) {
            if (dn.rect.contains(mx, my) && dn.node.mouseScrolled(mx, my, scrollY)) {
                return true
            }
        }

        if (mx in CentricTheme.SIDEBAR_X..CentricTheme.MAIN_X) {
            sidebarScrollTarget += delta
            return true
        }
        if (mx in CentricTheme.MAIN_X..CentricTheme.PANEL_W) {
            mainScrollTarget += delta
            return true
        }
        return super.mouseScrolled(x, y, scrollX, scrollY)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()

        // 1. Delegated SettingOverlayManager keybind capture
        if (SettingOverlayManager.activeKeyCapture != null) {
            val handled = SettingOverlayManager.handleKeyPressed(event)
            SettingOverlayManager.syncNativeTextInputFocus(this)
            return handled
        }

        // 2. Pharos keybind / key-setting capture (ESC / Delete / Backspace unbinds cleanly)
        if (listeningBindModule != null || listeningBindValue != null || listeningKeyValue != null) {
            val bound = if (
                key == InputConstants.KEY_ESCAPE ||
                key == InputConstants.KEY_DELETE ||
                key == InputConstants.KEY_BACKSPACE
            ) {
                InputConstants.UNKNOWN
            } else {
                InputConstants.Type.KEYBOARD.getOrCreate(key)
            }
            listeningBindModule?.let { it.bindValue.set(it.bind.copy(boundKey = bound)) }
            listeningBindValue?.let { it.set(it.get().copy(boundKey = bound)) }
            listeningKeyValue?.set(bound)
            clearAllBindCaptures()
            ConfigSystem.store(ModuleManager.modulesConfig)
            return true
        }

        // 3. Ctrl+F focuses Search pill immediately!
        if (key == InputConstants.KEY_F && event.hasControlDownWithQuirk()) {
            SettingOverlayManager.focusTextInput(searchEditor, selectAll = true)
            SettingOverlayManager.syncNativeTextInputFocus(this)
            return true
        }

        // 4. Search result Up/Down/Enter navigation when search bar is focused
        if (searchEditor.focused && searchEditor.text.isNotBlank()) {
            val mods = modulesForActiveView()
            if (mods.isNotEmpty()) {
                when (key) {
                    InputConstants.KEY_DOWN -> {
                        searchHighlightIdx = (searchHighlightIdx + 1).mod(mods.size)
                        selectModuleForInspection(mods[searchHighlightIdx])
                        return true
                    }
                    InputConstants.KEY_UP -> {
                        searchHighlightIdx = (searchHighlightIdx - 1).mod(mods.size)
                        selectModuleForInspection(mods[searchHighlightIdx])
                        return true
                    }
                    InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                        val picked = mods[searchHighlightIdx.coerceIn(0, mods.lastIndex)]
                        selectModuleForInspection(picked)
                        SettingOverlayManager.clearTextInputFocus(commit = true, screen = this)
                        return true
                    }
                }
            }
        }

        // 5. ESC closes popups -> unfocuses text editor / clears search -> closes ClickGUI
        if (key == InputConstants.KEY_ESCAPE) {
            if (SettingOverlayManager.hasOpenDropdown) {
                SettingOverlayManager.closeDropdown()
                return true
            }
            if (openColorPicker != null) {
                if (openColorPicker?.hexEditor?.focused == true) {
                    SettingOverlayManager.clearTextInputFocus(commit = true, screen = this)
                    return true
                }
                openColorPicker = null
                activeColorChannel = -1
                ConfigSystem.store(ModuleManager.modulesConfig)
                return true
            }
            if (openDropdown != null) {
                openDropdown = null
                return true
            }
            if (SettingOverlayManager.activeTextInput != null) {
                if (searchEditor.focused && searchEditor.text.isNotEmpty()) {
                    searchEditor.forceText("")
                    searchEditor.onChanged?.invoke("")
                    return true
                }
                activeInlineNumericKey = null
                SettingOverlayManager.clearTextInputFocus(commit = false, screen = this)
                return true
            }
            if (searchEditor.text.isNotEmpty()) {
                searchEditor.forceText("")
                searchEditor.onChanged?.invoke("")
                return true
            }
            onClose()
            return true
        }

        // 6. Focused text field editing (Search, TextSetting, Slider inline number, Color hex)
        if (SettingOverlayManager.handleKeyPressed(event)) {
            SettingOverlayManager.syncNativeTextInputFocus(this)
            return true
        }

        return super.keyPressed(event)
    }

    override fun keyReleased(event: KeyEvent): Boolean {
        if (SettingOverlayManager.handleKeyReleased(event)) {
            return true
        }
        return super.keyReleased(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (SettingOverlayManager.handleCharTyped(event)) {
            return true
        }
        return super.charTyped(event)
    }

    override fun preeditUpdated(event: PreeditEvent?): Boolean {
        if (SettingOverlayManager.handlePreeditUpdated(event)) {
            return true
        }
        return super.preeditUpdated(event)
    }

    override fun removed() {
        saveCentricState()
        clearAllBindCaptures()
        SettingOverlayManager.clearTextInputFocus(commit = true, screen = this)
        SettingOverlayManager.resetAll()
        mc.onTextInputFocusChange(this, false)
        ConfigSystem.store(ModuleManager.modulesConfig)
        ModuleClickGui.onScreenClosed()
        super.removed()
    }

    @Suppress("UNCHECKED_CAST")
    private fun applySliderAt(drag: SliderDrag, localX: Float, shiftHeld: Boolean) {
        val raw = ((localX - drag.trackX) / max(1f, drag.trackW)).coerceIn(0f, 1f)
        val bounds = numericBounds(drag.value.range)
        val span = bounds.second - bounds.first
        val stepVal = bounds.first + span * raw
        val rv = drag.value
        val precision = if (shiftHeld || span <= 0.5) 1000.0 else 100.0

        when (rv.valueType) {
            ValueType.INT -> {
                (rv as RangedValue<Int>).set(
                    stepVal.roundToInt().coerceIn(bounds.first.roundToInt(), bounds.second.roundToInt())
                )
            }
            ValueType.FLOAT -> {
                val snapped = (stepVal * precision).roundToInt() / precision
                (rv as RangedValue<Float>).set(
                    snapped.toFloat().coerceIn(bounds.first.toFloat(), bounds.second.toFloat())
                )
            }
            ValueType.INT_RANGE -> {
                val cur = rv.get() as IntRange
                val n = stepVal.roundToInt().coerceIn(bounds.first.roundToInt(), bounds.second.roundToInt())
                val next = if (drag.isUpper) {
                    if (n < cur.first) {
                        drag.isUpper = false
                        n..cur.first
                    } else {
                        cur.first..n
                    }
                } else {
                    if (n > cur.last) {
                        drag.isUpper = true
                        cur.last..n
                    } else {
                        n..cur.last
                    }
                }
                (rv as RangedValue<IntRange>).set(next)
            }
            ValueType.FLOAT_RANGE -> {
                val cur = rv.get() as ClosedFloatingPointRange<Float>
                val n = ((stepVal * precision).roundToInt() / precision)
                    .toFloat()
                    .coerceIn(bounds.first.toFloat(), bounds.second.toFloat())
                val next = if (drag.isUpper) {
                    if (n < cur.start) {
                        drag.isUpper = false
                        n..cur.start
                    } else {
                        cur.start..n
                    }
                } else {
                    if (n > cur.endInclusive) {
                        drag.isUpper = true
                        cur.endInclusive..n
                    } else {
                        n..cur.endInclusive
                    }
                }
                (rv as RangedValue<ClosedFloatingPointRange<Float>>).set(next)
            }
            else -> {}
        }
    }

    private fun numericBounds(range: ClosedRange<*>): Pair<Double, Double> =
        (range.start as Number).toDouble() to (range.endInclusive as Number).toDouble()

    private fun formatBindKey(key: InputConstants.Key): String =
        if (key == InputConstants.UNKNOWN || key.value <= 0) {
            UiLocalization.text("Unbound", "未绑定")
        } else {
            UiTextUtils.formatKeyName(key).uppercase(Locale.ROOT)
        }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val aa = ((a ushr 24) and 0xFF)
        val ar = ((a ushr 16) and 0xFF)
        val ag = ((a ushr 8) and 0xFF)
        val ab = (a and 0xFF)
        val ba = ((b ushr 24) and 0xFF)
        val br = ((b ushr 16) and 0xFF)
        val bg = ((b ushr 8) and 0xFF)
        val bb = (b and 0xFF)
        return UiPalette.packArgb(
            (aa + (ba - aa) * k).roundToInt(),
            (ar + (br - ar) * k).roundToInt(),
            (ag + (bg - ag) * k).roundToInt(),
            (ab + (bb - ab) * k).roundToInt(),
        )
    }
}
