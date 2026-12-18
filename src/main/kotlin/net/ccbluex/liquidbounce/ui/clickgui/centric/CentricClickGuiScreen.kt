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
import net.ccbluex.liquidbounce.render.copyPosePooled
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.gui.element.CentricPanelGuiElementRenderState
import net.ccbluex.liquidbounce.ui.clickgui.TabbedClickGuiScreen
import net.ccbluex.liquidbounce.ui.clickgui.glass.ClickGuiGlassBackdrop
import net.ccbluex.liquidbounce.ui.common.UiAnimation
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.ui.common.UiPalette
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.input.InputBind
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 100% pixel-faithful centered translucent teal-navy ClickGUI screen.
 *
 * Matches every measured detail from lossless `2400x1080` reference screenshots:
 * - Centered `763x467` frosted glass slab (`centric_panel.fsh`) with `R=10` SDF corners,
 *   multi-layer ambient outer drop shadow, and dual-source cyan-teal glow
 * - Left icon rail (`52px`) with folded prism logo, animated vertical cyan indicator pill,
 *   6 category icons (Shield, Running Shoe, Eye, User, Gamepad, 2x2 Grid), Palette, Document
 * - Independently scrollable module sidebar (`170px`, `46px` pitch, status dots, live `Search Results`)
 * - Header with module title, muted inline description, and interactive `Search · Ctrl+F` pill
 * - Balanced 2-column masonry setting cards with reset arrows (`↻`), stadium toggles (`32x16`),
 *   tabular cyan sliders (`4px` track / `10px` knob), dual-handle range sliders, floating frosted
 *   dropdown overlays, and interactive `Bind` card (`Key` + `Hold`)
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
            override val title = "Bind"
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

    private data class SliderDrag(
        val value: RangedValue<*>,
        val trackX: Float,
        val trackW: Float,
        val isUpper: Boolean,
        val isRange: Boolean,
    )

    private data class HitRect(val x: Float, val y: Float, val w: Float, val h: Float) {
        fun contains(mx: Float, my: Float) = mx >= x && mx <= x + w && my >= y && my <= y + h
    }

    // Active navigation state
    private var activeRailIdx = 0
    private var themePanelActive = false
    private var selectedModule: ClientModule? = null

    // Search bar interactive state
    private var searchFocused = false
    private var searchText = ""
    private var searchBlinkMs = System.currentTimeMillis()

    // Scroll states
    private var sidebarScroll = 0f
    private var sidebarScrollTarget = 0f
    private var sidebarContentH = 0f
    private var mainScroll = 0f
    private var mainScrollTarget = 0f
    private var mainContentH = 0f

    // Smooth animation state
    private var lastFrameNanos = System.nanoTime()
    private var openAnim = 0f
    private var indicatorYAnim = CentricTheme.RAIL_CAT_START_Y
    private val toggleAnims = HashMap<String, Float>()
    private val moduleDotAnims = HashMap<String, Float>()
    private val resetSpinAnims = HashMap<String, Float>()

    // Active interactive widgets
    private var openDropdown: OpenDropdown? = null
    private var activeSliderDrag: SliderDrag? = null
    private var listeningBindModule: ClientModule? = null
    private var listeningBindValue: BindValue? = null

    // Hit maps rebuilt every render pass (in panel-local reference coordinates)
    private val hitRailTabs = ArrayList<Pair<HitRect, Int>>()
    private var hitPaletteBtn = HitRect(0f, 0f, 0f, 0f)
    private var hitDocBtn = HitRect(0f, 0f, 0f, 0f)
    private var hitLogoBtn = HitRect(0f, 0f, 0f, 0f)
    private var hitSearchPill = HitRect(0f, 0f, 0f, 0f)
    private var hitSearchClear = HitRect(0f, 0f, 0f, 0f)
    private val hitModuleRows = ArrayList<Triple<HitRect, HitRect, ClientModule>>() // rowRect, dotRect, module
    private val hitResetBtns = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitToggles = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitSliders = ArrayList<Pair<HitRect, SliderDrag>>()
    private val hitDropdowns = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitBindButtons = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitChips = ArrayList<Pair<HitRect, () -> Unit>>()
    private val hitColors = ArrayList<Pair<HitRect, () -> Unit>>()

    // Last computed screen-to-panel transform
    private var panelScale = 0.5f
    private var panelScreenX = 0f
    private var panelScreenY = 0f

    init {
        val defaultMods = modulesForActiveView()
        selectedModule = defaultMods.firstOrNull { it.name.equals("AimAssist", ignoreCase = true) }
            ?: defaultMods.firstOrNull()
    }

    fun isTyping(): Boolean = searchFocused || listeningBindModule != null || listeningBindValue != null

    private fun computePanelTransform() {
        val desiredScale = 0.5f * ModuleClickGui.scaleValue
        val maxFitW = (width - 24f) / CentricTheme.PANEL_W
        val maxFitH = (height - 24f) / CentricTheme.PANEL_H
        panelScale = min(desiredScale, min(maxFitW, maxFitH)).coerceIn(0.28f, 1.25f)
        val drawW = CentricTheme.PANEL_W * panelScale
        val drawH = CentricTheme.PANEL_H * panelScale
        panelScreenX = (width - drawW) * 0.5f
        panelScreenY = (height - drawH) * 0.5f
    }

    private fun toLocalX(screenX: Double): Float = ((screenX.toFloat() - panelScreenX) / panelScale)
    private fun toLocalY(screenY: Double): Float = ((screenY.toFloat() - panelScreenY) / panelScale)

    private fun modulesForActiveView(): List<ClientModule> {
        val query = searchText.trim()
        if (query.isNotEmpty()) {
            return ModuleManager
                .filter { mod ->
                    UiLocalization.matchesQuery(query, mod.name) ||
                        mod.aliases.any { UiLocalization.matchesQuery(query, it) }
                }
                .sortedWith(compareBy<ClientModule> { !it.name.startsWith(query, ignoreCase = true) }.thenBy { it.name.lowercase(Locale.ROOT) })
        }
        val tab = railTabs[activeRailIdx.coerceIn(0, railTabs.lastIndex)]
        return ModuleManager
            .filter { it.category in tab.categories }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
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

        cards.add(SettingCard.BindCard(module))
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

        openAnim = UiAnimation.expLerp(openAnim, 1f, 16f, dt)
        computePanelTransform()

        // Smooth scroll inertia
        val maxSideScroll = max(0f, sidebarContentH - (CentricTheme.PANEL_H - CentricTheme.MODULE_ROW_START_Y - 10f))
        sidebarScrollTarget = sidebarScrollTarget.coerceIn(0f, maxSideScroll)
        sidebarScroll = UiAnimation.expLerp(sidebarScroll, sidebarScrollTarget, 18f, dt)

        val maxMainScroll = max(0f, mainContentH - (CentricTheme.PANEL_H - CentricTheme.HEADER_H - 12f))
        mainScrollTarget = mainScrollTarget.coerceIn(0f, maxMainScroll)
        mainScroll = UiAnimation.expLerp(mainScroll, mainScrollTarget, 18f, dt)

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
            val next = (cur + dt * 4.2f)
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
        hitDropdowns.clear()
        hitBindButtons.clear()
        hitChips.clear()
        hitColors.clear()

        // Subtle screen vignette glaze matching screenshots
        UiDraw.currentCanvasScale = 1f
        UiDraw.fillBox(graphics, 0f, 0f, width.toFloat(), height.toFloat(), 0x1A02060A)

        val lmx = toLocalX(mouseX.toDouble())
        val lmy = toLocalY(mouseY.toDouble())

        // Gentle open zoom-fade (0.96 -> 1.0)
        val effScale = panelScale * (0.96f + 0.04f * openAnim)
        val effX = (width - CentricTheme.PANEL_W * effScale) * 0.5f
        val effY = (height - CentricTheme.PANEL_H * effScale) * 0.5f

        UiDraw.currentCanvasScale = effScale
        graphics.pose().pushMatrix()
        graphics.pose().translate(effX, effY)
        graphics.pose().scale(effScale, effScale)

        try {
            // 1. Custom GLSL frosted teal-navy panel (`centric_panel.fsh`) with outer drop shadow & bevel rim
            if (glassSetup != null) {
                val pad = CentricTheme.SHADOW_SPREAD * 2.6f + 6f
                graphics.guiRenderState.addGuiElement(
                    CentricPanelGuiElementRenderState(
                        0f, 0f, CentricTheme.PANEL_W, CentricTheme.PANEL_H,
                        CentricTheme.PANEL_RADIUS,
                        0xFFFFFFFF.toInt(),
                        0.92f * openAnim,
                        0.52f,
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

            // Pane separation uses pure shader tonal gradient (`centric_panel.fsh`), no hard vertical lines.

            // 2. Render Left Icon Rail
            renderRail(graphics, lmx, lmy)

            // 3. Render Module Sidebar (or Search Results)
            val viewMods = modulesForActiveView()
            if (selectedModule == null && viewMods.isNotEmpty() && !themePanelActive) {
                selectedModule = viewMods.first()
            }
            renderSidebar(graphics, viewMods, lmx, lmy, dt)

            // 4. Render Main Content Header + Interactive Search Pill
            val activeMod = if (themePanelActive) ModuleClickGui else (selectedModule ?: viewMods.firstOrNull())
            renderHeader(graphics, activeMod, lmx, lmy)

            // 5. Render Balanced 2-Column Masonry Cards
            if (activeMod != null) {
                renderMasonryBody(graphics, activeMod, lmx, lmy, dt)
            }

            // 6. Floating frosted Dropdown overlay above all cards
            openDropdown?.let { dd ->
                renderDropdownOverlay(graphics, dd, lmx, lmy)
            }
        } finally {
            graphics.pose().popMatrix()
            UiDraw.currentCanvasScale = 1f
        }
    }

    private fun renderRail(ctx: GuiGraphicsExtractor, mx: Float, my: Float) {
        // Brand prism logo at top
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
            val isActive = !themePanelActive && activeRailIdx == idx && searchText.isBlank()
            val hovered = hit.contains(mx, my)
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

        // Bottom Utility #1: Palette (Theme / Global ClickGUI Settings)
        val palHit = HitRect(CentricTheme.RAIL_ICON_CX - 16f, CentricTheme.RAIL_UTIL_PALETTE_CY - 15f, 32f, 30f)
        hitPaletteBtn = palHit
        val palTint = when {
            themePanelActive -> CentricTheme.ACCENT_BRIGHT
            palHit.contains(mx, my) -> 0xFFFFFFFF.toInt()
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
        UiDraw.drawTextureRect(
            ctx, CentricTheme.ICON_DOCUMENT,
            CentricTheme.RAIL_ICON_CX - CentricTheme.RAIL_ICON_SIZE * 0.5f,
            CentricTheme.RAIL_UTIL_DOC_CY - CentricTheme.RAIL_ICON_SIZE * 0.5f,
            CentricTheme.RAIL_ICON_SIZE, CentricTheme.RAIL_ICON_SIZE,
            if (docHit.contains(mx, my)) 0xFFFFFFFF.toInt() else CentricTheme.ICON_INACTIVE,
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
            searchText.isNotBlank() -> UiLocalization.text("Search Results", "搜索结果")
            themePanelActive -> UiLocalization.text("Theme", "界面主题")
            else -> UiLocalization.categoryName(railTabs[activeRailIdx].title)
        }
        UiDraw.drawText(ctx, headerTitle, CentricTheme.SIDEBAR_TITLE_X, CentricTheme.SIDEBAR_TITLE_Y, 13.8f, CentricTheme.TEXT_TITLE, UiFontWeight.SEMIBOLD)

        val clipTop = CentricTheme.MODULE_ROW_START_Y - 4f
        val clipH = CentricTheme.PANEL_H - clipTop - 6f
        sidebarContentH = max(0f, mods.size * CentricTheme.MODULE_ROW_PITCH)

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
                    if (cy < clipTop - 30f || cy > clipTop + clipH + 30f) return@forEachIndexed

                    val rowHit = HitRect(CentricTheme.SIDEBAR_X + 6f, cy - 17f, CentricTheme.SIDEBAR_W - 12f, 34f)
                    val dotHit = HitRect(CentricTheme.MODULE_DOT_CX - 10f, cy - 12f, 20f, 24f)
                    hitModuleRows.add(Triple(rowHit, dotHit, mod))

                    val anim = UiAnimation.expLerp(moduleDotAnims[mod.name] ?: if (mod.enabled) 1f else 0f, if (mod.enabled) 1f else 0f, 16f, dt)
                    moduleDotAnims[mod.name] = anim

                    val hovered = rowHit.contains(mx, my) && my >= clipTop && my <= clipTop + clipH
                    val selected = !themePanelActive && selectedModule === mod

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
                        selected && mod.enabled -> 0xFF28BFE0.toInt()
                        selected -> 0xFFD9E3E8.toInt()
                        hovered && mod.enabled -> 0xFF22B6D1.toInt()
                        hovered -> 0xFFC2CDD3.toInt()
                        else -> lerpColor(CentricTheme.TEXT_MUTED, CentricTheme.ACCENT_TEXT, anim)
                    }
                    val label = UiDraw.ellipsize(UiLocalization.moduleName(mod.name), CentricTheme.SIDEBAR_W - 44f, 10.8f, UiFontWeight.MEDIUM)
                    UiDraw.drawText(ctx, label, CentricTheme.MODULE_LABEL_X, cy - 5.6f, 10.8f, baseLabelCol, UiFontWeight.MEDIUM)
                }
            }
        }

        // Subtle sidebar scrollbar (shown only when hovering sidebar and scrollable)
        val maxSide = max(0f, sidebarContentH - clipH)
        if (maxSide > 1f && mx >= CentricTheme.SIDEBAR_X && mx <= CentricTheme.MAIN_X) {
            val thumbH = max(24f, clipH * (clipH / sidebarContentH))
            val thumbY = clipTop + (sidebarScroll / maxSide) * (clipH - thumbH)
            UiDraw.fillBox(ctx, CentricTheme.MAIN_X - 4f, thumbY, 2.2f, thumbH, CentricTheme.SCROLLBAR_THUMB, radius = 1.1f)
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

        // Muted inline subtitle description (matching `Configure this client feature.` / module description!)
        val descRaw = if (themePanelActive) {
            UiLocalization.text("Customize glass optics, scale, and language.", "调整毛玻璃材质、缩放与语言。")
        } else {
            runCatching { mod?.description?.get() }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: UiLocalization.text("Configure this client feature.", "配置此模块参数。")
        }
        val descMaxW = (CentricTheme.SEARCH_X - 16f) - (titleX + titleW + 10f)
        if (descMaxW > 40f) {
            val desc = UiDraw.ellipsize(descRaw, descMaxW, 9.4f, UiFontWeight.REGULAR)
            UiDraw.drawText(ctx, desc, titleX + titleW + 10f, titleY + 3.2f, 9.4f, CentricTheme.TEXT_MUTED, UiFontWeight.REGULAR)
        }

        // Interactive Search Pill (`Search · Ctrl+F` / live query + blinking caret!)
        val sHit = HitRect(CentricTheme.SEARCH_X, CentricTheme.SEARCH_Y, CentricTheme.SEARCH_W, CentricTheme.SEARCH_H)
        hitSearchPill = sHit
        val bg = when {
            searchFocused -> CentricTheme.PILL_DARK_HOVER
            sHit.contains(mx, my) -> CentricTheme.PILL_DARK_HOVER
            else -> CentricTheme.PILL_DARK_BG
        }
        val border = if (searchFocused) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER
        UiDraw.fillBox(ctx, sHit.x, sHit.y, sHit.w, sHit.h, bg, radius = CentricTheme.SEARCH_R, borderColor = border, borderWidth = 1f)

        // Magnifying glass icon inside search pill
        UiDraw.drawTextureRect(
            ctx, CentricTheme.ICON_SEARCH,
            sHit.x + 11f, sHit.y + (sHit.h - 10.5f) * 0.5f, 10.5f, 10.5f,
            if (searchFocused || searchText.isNotEmpty()) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_SEARCH_HINT,
        )

        val textX = sHit.x + 28f
        val textY = sHit.y + 8.5f
        val hasQuery = searchText.isNotEmpty()
        val displayStr = if (hasQuery) {
            UiDraw.ellipsize(searchText, sHit.w - (if (hasQuery) 48f else 36f), 10.2f, UiFontWeight.MEDIUM)
        } else {
            UiLocalization.text("Search · Ctrl+F", "搜索 · Ctrl+F")
        }
        UiDraw.drawText(
            ctx, displayStr, textX, textY, 10.2f,
            if (hasQuery) CentricTheme.TEXT_TITLE else CentricTheme.TEXT_SEARCH_HINT,
            UiFontWeight.MEDIUM,
        )

        // Blinking caret when focused
        if (searchFocused && ((System.currentTimeMillis() - searchBlinkMs) / 530L) % 2L == 0L) {
            val caretX = textX + (if (hasQuery) UiDraw.measureText(displayStr, 10.2f, UiFontWeight.MEDIUM) + 1.5f else 0f)
            UiDraw.fillBox(ctx, caretX, sHit.y + 7f, 1.2f, sHit.h - 14f, CentricTheme.ACCENT_BRIGHT)
        }

        // Tiny clear `×` pill button when query non-empty
        if (hasQuery) {
            val cHit = HitRect(sHit.x + sHit.w - 22f, sHit.y + 4f, 18f, sHit.h - 8f)
            hitSearchClear = cHit
            UiDraw.drawText(ctx, "×", cHit.x + 5f, cHit.y + 3f, 12f, if (cHit.contains(mx, my)) CentricTheme.TEXT_TITLE else CentricTheme.TEXT_MUTED, UiFontWeight.MEDIUM)
        } else {
            hitSearchClear = HitRect(-100f, -100f, 0f, 0f)
        }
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

        val colX0 = CentricTheme.MAIN_X + CentricTheme.CONTENT_PAD_X
        val colX1 = colX0 + CentricTheme.COL_W + CentricTheme.COL_GAP
        var colY0 = CentricTheme.CONTENT_PAD_TOP
        var colY1 = CentricTheme.CONTENT_PAD_TOP

        // Distribute cards cleanly into balanced 2-column masonry (shorter column first)
        data class PlacedCard(val card: SettingCard, val x: Float, val y: Float, val h: Float)
        val placed = ArrayList<PlacedCard>(cards.size)
        for (card in cards) {
            val h = measureCardHeight(card)
            if (colY0 <= colY1) {
                placed.add(PlacedCard(card, colX0, colY0, h))
                colY0 += h + CentricTheme.CARD_GAP_Y
            } else {
                placed.add(PlacedCard(card, colX1, colY1, h))
                colY1 += h + CentricTheme.CARD_GAP_Y
            }
        }
        mainContentH = max(colY0, colY1) - CentricTheme.CARD_GAP_Y + CentricTheme.CONTENT_PAD_BOT

        UiDraw.withCssScissor(ctx, CentricTheme.MAIN_X, clipTop, CentricTheme.MAIN_W, clipH) {
            for (pc in placed) {
                val drawY = clipTop + pc.y - mainScroll
                if (drawY + pc.h < clipTop - 8f || drawY > clipTop + clipH + 8f) continue
                renderCard(ctx, pc.card, pc.x, drawY, CentricTheme.COL_W, pc.h, mx, my, dt, clipTop, clipTop + clipH)
            }
        }

        // Subtle main pane scrollbar
        val maxMain = max(0f, mainContentH - clipH)
        if (maxMain > 1f && mx >= CentricTheme.MAIN_X) {
            val thumbH = max(28f, clipH * (clipH / mainContentH))
            val thumbY = clipTop + (mainScroll / maxMain) * (clipH - thumbH)
            UiDraw.fillBox(ctx, CentricTheme.PANEL_W - 6f, thumbY, 2.5f, thumbH, CentricTheme.SCROLLBAR_THUMB, radius = 1.25f)
        }
    }

    private fun measureCardHeight(card: SettingCard): Float {
        if (card is SettingCard.BindCard) {
            return CentricTheme.CARD_PAD_TOP + CentricTheme.CARD_HEADER_H + CentricTheme.ROW_H_KEYBIND + CentricTheme.ROW_H_TOGGLE_SUB + CentricTheme.CARD_PAD_BOT
        }
        val gc = card as SettingCard.GroupCard
        var h = CentricTheme.CARD_PAD_TOP + CentricTheme.CARD_HEADER_H + CentricTheme.CARD_PAD_BOT
        if (gc.toggleGroup != null) h += CentricTheme.ROW_H_TOGGLE
        if (gc.modeGroup != null) h += CentricTheme.ROW_H_DROPDOWN
        for (v in gc.values) {
            h += when (v.valueType) {
                ValueType.BOOLEAN -> CentricTheme.ROW_H_TOGGLE
                ValueType.INT, ValueType.FLOAT, ValueType.INT_RANGE, ValueType.FLOAT_RANGE -> CentricTheme.ROW_H_SLIDER
                ValueType.CHOOSE -> CentricTheme.ROW_H_DROPDOWN
                ValueType.BIND -> CentricTheme.ROW_H_KEYBIND
                ValueType.MULTI_CHOOSE -> CentricTheme.ROW_H_DROPDOWN
                ValueType.COLOR -> CentricTheme.ROW_H_TOGGLE
                else -> 26f
            }
        }
        return h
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
        // Ultra-subtle frosted step container matching `z4_antivoid_hdr.png`
        UiDraw.fillBox(ctx, x, y, w, h, CentricTheme.CARD_BG, radius = CentricTheme.CARD_RADIUS, borderColor = CentricTheme.CARD_BORDER, borderWidth = 0.6f)

        val ix = x + CentricTheme.CARD_PAD_X
        val iw = w - CentricTheme.CARD_PAD_X * 2f

        // Card header title + reset icon `↻`
        UiDraw.drawText(ctx, card.title, ix, y + CentricTheme.CARD_PAD_TOP + 2f, 9.6f, CentricTheme.TEXT_MUTED, UiFontWeight.MEDIUM)
        val rHit = HitRect(x + w - CentricTheme.CARD_PAD_X - 16f, y + CentricTheme.CARD_PAD_TOP - 2f, 18f, 18f)
        if (my in clipTop..clipBot && openDropdown == null) {
            hitResetBtns.add(rHit to {
                card.onReset()
                resetSpinAnims[card.id] = 0f
                ConfigSystem.store(ModuleManager.modulesConfig)
            })
        }
        val spin = resetSpinAnims[card.id] ?: 0f
        ctx.pose().pushMatrix()
        val rcx = rHit.x + 9f
        val rcy = rHit.y + 9f
        ctx.pose().translate(rcx, rcy)
        if (spin > 0f) ctx.pose().rotate(spin * Math.PI.toFloat() * 2f)
        UiDraw.drawTextureRect(
            ctx, CentricTheme.ICON_RESET,
            -5.2f, -5.2f, 10.4f, 10.4f,
            if (rHit.contains(mx, my)) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_DIM,
        )
        ctx.pose().popMatrix()

        var cy = y + CentricTheme.CARD_PAD_TOP + CentricTheme.CARD_HEADER_H
        val canHit = my in clipTop..clipBot && openDropdown == null

        if (card is SettingCard.BindCard) {
            val mod = card.module
            // Key pill row (`Key` + `Unbound` / key label)
            UiDraw.drawText(ctx, UiLocalization.text("Key", "按键"), ix, cy + 8.5f, 10.8f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
            val listening = listeningBindModule === mod
            val keyName = if (listening) "..." else formatBindKey(mod.bind.boundKey)
            val pillW = min(132f, iw * 0.58f)
            val pillX = x + w - CentricTheme.CARD_PAD_X - pillW
            val pillHit = HitRect(pillX, cy + 2f, pillW, CentricTheme.CONTROL_PILL_H)
            if (canHit) hitBindButtons.add(pillHit to {
                listeningBindValue = null
                listeningBindModule = if (listening) null else mod
            })
            UiDraw.fillBox(
                ctx, pillHit.x, pillHit.y, pillHit.w, pillHit.h,
                if (pillHit.contains(mx, my)) CentricTheme.PILL_DARK_HOVER else CentricTheme.PILL_DARK_BG,
                radius = CentricTheme.CONTROL_PILL_R,
                borderColor = if (listening) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER,
                borderWidth = 1f,
            )
            val kw = UiDraw.measureText(keyName, 10.2f, UiFontWeight.MEDIUM)
            UiDraw.drawText(
                ctx, keyName, pillHit.x + (pillHit.w - kw) * 0.5f, pillHit.y + 7.5f, 10.2f,
                if (listening) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM,
            )
            cy += CentricTheme.ROW_H_KEYBIND

            // Hold toggle row (`Hold` + muted `Press to toggle` sublabel)
            val isHold = mod.bind.action == InputBind.BindAction.HOLD
            UiDraw.drawText(ctx, UiLocalization.text("Hold", "按住模式"), ix, cy + 4f, 10.8f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
            UiDraw.drawText(ctx, UiLocalization.text("Press to toggle", "默认按下切换"), ix, cy + 18f, 8.6f, CentricTheme.TEXT_DIM, UiFontWeight.REGULAR)
            drawToggleSwitch(ctx, "hold:${mod.name}", x + w - CentricTheme.CARD_PAD_X - CentricTheme.TOGGLE_W, cy + 6f, isHold, dt)
            if (canHit) hitToggles.add(HitRect(ix, cy, iw, CentricTheme.ROW_H_TOGGLE_SUB) to {
                val nextAction = if (isHold) InputBind.BindAction.TOGGLE else InputBind.BindAction.HOLD
                mod.bindValue.set(mod.bind.copy(action = nextAction))
                ConfigSystem.store(ModuleManager.modulesConfig)
            })
            return
        }

        val gc = card as SettingCard.GroupCard

        gc.toggleGroup?.let { tg ->
            UiDraw.drawText(ctx, UiLocalization.text("Enabled", "启用"), ix, cy + 7.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
            drawToggleSwitch(ctx, "tg:${gc.id}", x + w - CentricTheme.CARD_PAD_X - CentricTheme.TOGGLE_W, cy + 6f, tg.enabled, dt)
            if (canHit) hitToggles.add(HitRect(ix, cy, iw, CentricTheme.ROW_H_TOGGLE) to {
                tg.enabled = !tg.enabled
                ConfigSystem.store(ModuleManager.modulesConfig)
            })
            cy += CentricTheme.ROW_H_TOGGLE
        }

        gc.modeGroup?.let { mg ->
            val modeTags = mg.modes.map { it.tag }
            val modeNames = modeTags.map { UiLocalization.displayName(it) }
            val activeName = UiLocalization.displayName(mg.activeMode.tag)
            drawDropdownRow(ctx, "mg:${gc.id}", UiLocalization.text("Mode", "模式"), activeName, modeNames, ix, cy, iw, mx, my, canHit) { chosenIdx ->
                mg.setByString(modeTags[chosenIdx])
                ConfigSystem.store(ModuleManager.modulesConfig)
            }
            cy += CentricTheme.ROW_H_DROPDOWN
        }

        for (v in gc.values) {
            val label = UiLocalization.displayName(v.name)
            when (v.valueType) {
                ValueType.BOOLEAN -> {
                    @Suppress("UNCHECKED_CAST")
                    val bv = v as Value<Boolean>
                    UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw - 42f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 7.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
                    drawToggleSwitch(ctx, "${gc.id}:${v.name}", x + w - CentricTheme.CARD_PAD_X - CentricTheme.TOGGLE_W, cy + 6f, bv.get(), dt)
                    if (canHit) hitToggles.add(HitRect(ix, cy, iw, CentricTheme.ROW_H_TOGGLE) to {
                        bv.set(!bv.get())
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    })
                    cy += CentricTheme.ROW_H_TOGGLE
                }

                ValueType.INT, ValueType.FLOAT -> {
                    val rv = v as RangedValue<*>
                    drawSingleSliderRow(ctx, label, rv, ix, cy, iw, mx, my, canHit)
                    cy += CentricTheme.ROW_H_SLIDER
                }

                ValueType.INT_RANGE, ValueType.FLOAT_RANGE -> {
                    val rv = v as RangedValue<*>
                    drawRangeSliderRow(ctx, label, rv, ix, cy, iw, mx, my, canHit)
                    cy += CentricTheme.ROW_H_SLIDER
                }

                ValueType.CHOOSE -> {
                    @Suppress("UNCHECKED_CAST")
                    val cv = v as ChoiceListValue<Tagged>
                    val list = cv.choices.toList()
                    val names = list.map { UiLocalization.displayName(it.tag) }
                    val cur = UiLocalization.displayName(cv.get().tag)
                    drawDropdownRow(ctx, "${gc.id}:${v.name}", label, cur, names, ix, cy, iw, mx, my, canHit) { idx ->
                        cv.set(list[idx])
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    }
                    cy += CentricTheme.ROW_H_DROPDOWN
                }

                ValueType.MULTI_CHOOSE -> {
                    @Suppress("UNCHECKED_CAST")
                    val mv = v as MultiChoiceListValue<Tagged>
                    val summary = "${mv.get().size}/${mv.choices.size}"
                    val pillW = 68f
                    val pillX = x + w - CentricTheme.CARD_PAD_X - pillW
                    UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw - pillW - 8f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 8.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
                    val pHit = HitRect(pillX, cy + 3f, pillW, 24f)
                    UiDraw.fillBox(ctx, pHit.x, pHit.y, pHit.w, pHit.h, CentricTheme.PILL_DARK_BG, radius = CentricTheme.CONTROL_PILL_R, borderColor = CentricTheme.PILL_BORDER, borderWidth = 1f)
                    UiDraw.drawText(ctx, summary, pHit.x + 10f, pHit.y + 6.5f, 10f, CentricTheme.ACCENT_TEXT, UiFontWeight.MEDIUM)
                    if (canHit) hitChips.add(pHit to {
                        val all = mv.choices.toList()
                        val cur = mv.get()
                        if (cur.size == all.size && !mv.canBeNone && all.isNotEmpty()) mv.set(mutableSetOf(all.first()))
                        else mv.set(all.toMutableSet())
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    })
                    cy += CentricTheme.ROW_H_DROPDOWN
                }

                ValueType.COLOR -> {
                    UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw - 36f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 7.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
                    val cVal = (v.get() as? net.ccbluex.liquidbounce.render.engine.type.Color4b)?.argb ?: CentricTheme.ACCENT
                    val swHit = HitRect(x + w - CentricTheme.CARD_PAD_X - 24f, cy + 6f, 24f, 16f)
                    UiDraw.fillBox(ctx, swHit.x, swHit.y, swHit.w, swHit.h, cVal, radius = 4f, borderColor = 0x26FFFFFF, borderWidth = 1f)
                    if (canHit) hitColors.add(swHit to { /* reserved for HSV overlay */ })
                    cy += CentricTheme.ROW_H_TOGGLE
                }

                ValueType.BIND -> {
                    val bv = v as BindValue
                    val listening = listeningBindValue === bv
                    val kText = if (listening) "..." else formatBindKey(bv.get().boundKey)
                    UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw - 92f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 8.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
                    val pillHit = HitRect(x + w - CentricTheme.CARD_PAD_X - 88f, cy + 2f, 88f, CentricTheme.CONTROL_PILL_H)
                    if (canHit) hitBindButtons.add(pillHit to {
                        listeningBindModule = null
                        listeningBindValue = if (listening) null else bv
                    })
                    UiDraw.fillBox(ctx, pillHit.x, pillHit.y, pillHit.w, pillHit.h, CentricTheme.PILL_DARK_BG, radius = CentricTheme.CONTROL_PILL_R, borderColor = if (listening) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER, borderWidth = 1f)
                    val kw = UiDraw.measureText(kText, 10f, UiFontWeight.MEDIUM)
                    UiDraw.drawText(ctx, kText, pillHit.x + (pillHit.w - kw) * 0.5f, pillHit.y + 7.5f, 10f, if (listening) CentricTheme.ACCENT_BRIGHT else CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
                    cy += CentricTheme.ROW_H_KEYBIND
                }

                else -> {
                    val txt = v.get().toString()
                    UiDraw.drawText(ctx, UiDraw.ellipsize("$label: $txt", iw, 9.6f, UiFontWeight.REGULAR), ix, cy + 6f, 9.6f, CentricTheme.TEXT_MUTED, UiFontWeight.REGULAR)
                    cy += 26f
                }
            }
        }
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

        // Soft inner contact shadow under white circular knob (`z4_toggles_full.png`)
        UiDraw.fillBox(ctx, knobX - 0.5f, knobY + 0.6f, CentricTheme.TOGGLE_KNOB_D + 0.5f, CentricTheme.TOGGLE_KNOB_D + 0.5f, CentricTheme.KNOB_SHADOW, radius = CentricTheme.TOGGLE_KNOB_D * 0.5f)
        UiDraw.fillBox(ctx, knobX, knobY, CentricTheme.TOGGLE_KNOB_D, CentricTheme.TOGGLE_KNOB_D, CentricTheme.KNOB_WHITE, radius = CentricTheme.TOGGLE_KNOB_D * 0.5f)
        return HitRect(x, y, CentricTheme.TOGGLE_W, CentricTheme.TOGGLE_H)
    }

    private fun drawSingleSliderRow(
        ctx: GuiGraphicsExtractor,
        label: String,
        rv: RangedValue<*>,
        ix: Float,
        cy: Float,
        iw: Float,
        mx: Float,
        my: Float,
        canHit: Boolean,
    ) {
        val bounds = numericBounds(rv.range)
        val cur = (rv.get() as Number).toDouble()
        val frac = ((cur - bounds.first) / max(1e-9, bounds.second - bounds.first)).toFloat().coerceIn(0f, 1f)
        val valStr = if (rv.valueType == ValueType.INT) "${cur.roundToInt()}${rv.suffix}" else String.format(Locale.ROOT, "%.2f%s", cur, rv.suffix)

        UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw - 54f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 4f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
        val vw = UiDraw.measureText(valStr, 10.2f, UiFontWeight.MEDIUM)
        UiDraw.drawText(ctx, valStr, ix + iw - vw, cy + 4f, 10.2f, CentricTheme.ACCENT_TEXT, UiFontWeight.MEDIUM)

        val ty = cy + 24f
        val hit = HitRect(ix - 4f, ty - 9f, iw + 8f, 22f)
        val active = activeSliderDrag?.value === rv || (canHit && hit.contains(mx, my))
        if (canHit) {
            hitSliders.add(hit to SliderDrag(rv, ix, iw, isUpper = true, isRange = false))
        }

        // Unfilled track
        UiDraw.fillBox(ctx, ix, ty, iw, CentricTheme.SLIDER_TRACK_H, CentricTheme.SLIDER_TRACK_BG, radius = CentricTheme.SLIDER_TRACK_H * 0.5f)
        // Cyan filled bar (`#097e94 -> #14a9c4`)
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
        // Crisp white circular thumb
        val d = if (active) CentricTheme.SLIDER_THUMB_HOVER_D else CentricTheme.SLIDER_THUMB_D
        val tx = ix + iw * frac - d * 0.5f
        val thumbY = ty + (CentricTheme.SLIDER_TRACK_H - d) * 0.5f
        UiDraw.fillBox(ctx, tx - 0.5f, thumbY + 0.6f, d + 1f, d + 1f, CentricTheme.KNOB_SHADOW, radius = d * 0.5f)
        UiDraw.fillBox(ctx, tx, thumbY, d, d, CentricTheme.KNOB_WHITE, radius = d * 0.5f)
    }

    private fun drawRangeSliderRow(
        ctx: GuiGraphicsExtractor,
        label: String,
        rv: RangedValue<*>,
        ix: Float,
        cy: Float,
        iw: Float,
        mx: Float,
        my: Float,
        canHit: Boolean,
    ) {
        val bounds = numericBounds(rv.range)
        val rangeVal = rv.get() as ClosedRange<*>
        val lo = (rangeVal.start as Number).toDouble()
        val hi = (rangeVal.endInclusive as Number).toDouble()
        val denom = max(1e-9, bounds.second - bounds.first)
        val f0 = ((lo - bounds.first) / denom).toFloat().coerceIn(0f, 1f)
        val f1 = ((hi - bounds.first) / denom).toFloat().coerceIn(0f, 1f)
        val valStr = if (rv.valueType == ValueType.INT_RANGE) {
            "${lo.roundToInt()} ~ ${hi.roundToInt()}"
        } else {
            String.format(Locale.ROOT, "%.1f ~ %.1f", lo, hi)
        }

        UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw - 66f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 4f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
        val vw = UiDraw.measureText(valStr, 10f, UiFontWeight.MEDIUM)
        UiDraw.drawText(ctx, valStr, ix + iw - vw, cy + 4f, 10f, CentricTheme.ACCENT_TEXT, UiFontWeight.MEDIUM)

        val ty = cy + 24f
        val hit = HitRect(ix - 4f, ty - 9f, iw + 8f, 22f)
        if (canHit) {
            val pickUpper = abs(mx - (ix + iw * f1)) <= abs(mx - (ix + iw * f0))
            hitSliders.add(hit to SliderDrag(rv, ix, iw, isUpper = pickUpper, isRange = true))
        }

        UiDraw.fillBox(ctx, ix, ty, iw, CentricTheme.SLIDER_TRACK_H, CentricTheme.SLIDER_TRACK_BG, radius = CentricTheme.SLIDER_TRACK_H * 0.5f)
        val x0 = ix + iw * f0
        val spanW = max(CentricTheme.SLIDER_TRACK_H, iw * (f1 - f0))
        UiDraw.fillBox(ctx, x0, ty, spanW, CentricTheme.SLIDER_TRACK_H, CentricTheme.ACCENT, radius = CentricTheme.SLIDER_TRACK_H * 0.5f)

        for (fx in floatArrayOf(f0, f1)) {
            val d = CentricTheme.SLIDER_THUMB_D
            val tx = ix + iw * fx - d * 0.5f
            val thumbY = ty + (CentricTheme.SLIDER_TRACK_H - d) * 0.5f
            UiDraw.fillBox(ctx, tx, thumbY, d, d, CentricTheme.KNOB_WHITE, radius = d * 0.5f)
        }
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
        canHit: Boolean,
        onSelect: (Int) -> Unit,
    ) {
        UiDraw.drawText(ctx, UiDraw.ellipsize(label, iw * 0.42f, 10.6f, UiFontWeight.MEDIUM), ix, cy + 8.5f, 10.6f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)
        val pillW = min(132f, iw * 0.56f)
        val pillX = ix + iw - pillW
        val pillHit = HitRect(pillX, cy + 2f, pillW, CentricTheme.CONTROL_PILL_H)
        val isOpen = openDropdown?.key == key
        val bg = if (isOpen || pillHit.contains(mx, my)) CentricTheme.PILL_DARK_HOVER else CentricTheme.PILL_DARK_BG
        val border = if (isOpen) CentricTheme.PILL_FOCUS_BORDER else CentricTheme.PILL_BORDER
        UiDraw.fillBox(ctx, pillHit.x, pillHit.y, pillHit.w, pillHit.h, bg, radius = CentricTheme.CONTROL_PILL_R, borderColor = border, borderWidth = 1f)

        val txt = UiDraw.ellipsize(current, pillW - 28f, 10.2f, UiFontWeight.MEDIUM)
        UiDraw.drawText(ctx, txt, pillHit.x + 10f, pillHit.y + 7.5f, 10.2f, CentricTheme.TEXT_PRIMARY, UiFontWeight.MEDIUM)

        // Chevron `⌄` (rotates 180° cleanly when open!)
        ctx.pose().pushMatrix()
        ctx.pose().translate(pillHit.x + pillHit.w - 13f, pillHit.y + pillHit.h * 0.5f)
        if (isOpen) ctx.pose().rotate(Math.PI.toFloat())
        UiDraw.drawTextureRect(ctx, CentricTheme.ICON_CHEVRON_DOWN, -4.5f, -4.5f, 9f, 9f, CentricTheme.TEXT_PRIMARY)
        ctx.pose().popMatrix()

        if (canHit || isOpen) {
            hitDropdowns.add(pillHit to {
                openDropdown = if (isOpen) {
                    null
                } else {
                    OpenDropdown(key, pillHit.x, pillHit.y + pillHit.h + 4f, pillHit.w, options, current, onSelect)
                }
            })
        }
    }

    private fun renderDropdownOverlay(ctx: GuiGraphicsExtractor, dd: OpenDropdown, mx: Float, my: Float) {
        val itemH = 24f
        val maxH = min(dd.options.size * itemH + 8f, 180f)
        val drawY = if (dd.y + maxH > CentricTheme.PANEL_H - 6f) dd.y - CentricTheme.CONTROL_PILL_H - 8f - maxH else dd.y
        UiDraw.fillBox(
            ctx, dd.x, drawY, dd.width, maxH,
            CentricTheme.DROPDOWN_POPUP_BG,
            radius = 7f,
            borderColor = CentricTheme.DROPDOWN_POPUP_BORDER,
            borderWidth = 1f,
            shadowColor = 0xAA02060A.toInt(),
            shadowBlur = 12f,
        )
        UiDraw.withCssScissor(ctx, dd.x, drawY + 2f, dd.width, maxH - 4f) {
            dd.options.forEachIndexed { idx, opt ->
                val oy = drawY + 4f + idx * itemH - dd.scroll
                val hovered = mx >= dd.x + 3f && mx <= dd.x + dd.width - 3f && my >= oy && my <= oy + itemH
                val active = opt == dd.current
                if (hovered) {
                    UiDraw.fillBox(ctx, dd.x + 4f, oy + 1f, dd.width - 8f, itemH - 2f, CentricTheme.DROPDOWN_ITEM_HOVER, radius = 4f)
                }
                val col = when {
                    active -> CentricTheme.ACCENT_BRIGHT
                    hovered -> CentricTheme.TEXT_TITLE
                    else -> CentricTheme.TEXT_PRIMARY
                }
                UiDraw.drawText(ctx, UiDraw.ellipsize(opt, dd.width - 20f, 10f, UiFontWeight.MEDIUM), dd.x + 10f, oy + 6.5f, 10f, col, UiFontWeight.MEDIUM)
            }
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = toLocalX(event.x())
        val my = toLocalY(event.y())
        val btn = event.button()

        // Active keybind mouse capture
        if (listeningBindModule != null || listeningBindValue != null) {
            val key = InputConstants.Type.MOUSE.getOrCreate(btn)
            listeningBindModule?.let { it.bindValue.set(it.bind.copy(boundKey = key)) }
            listeningBindValue?.let { it.set(it.get().copy(boundKey = key)) }
            listeningBindModule = null
            listeningBindValue = null
            ConfigSystem.store(ModuleManager.modulesConfig)
            return true
        }

        // Open dropdown captures clicks first
        openDropdown?.let { dd ->
            val itemH = 24f
            val maxH = min(dd.options.size * itemH + 8f, 180f)
            val drawY = if (dd.y + maxH > CentricTheme.PANEL_H - 6f) dd.y - CentricTheme.CONTROL_PILL_H - 8f - maxH else dd.y
            if (mx >= dd.x && mx <= dd.x + dd.width && my >= drawY && my <= drawY + maxH) {
                val idx = ((my - drawY - 4f + dd.scroll) / itemH).toInt()
                if (idx in dd.options.indices) {
                    dd.onSelect(idx)
                }
                openDropdown = null
                return true
            }
            openDropdown = null
        }

        // Click outside search pill blurs it
        if (hitSearchClear.contains(mx, my) && searchText.isNotEmpty()) {
            searchText = ""
            sidebarScrollTarget = 0f
            return true
        }
        if (hitSearchPill.contains(mx, my)) {
            searchFocused = true
            searchBlinkMs = System.currentTimeMillis()
            return true
        }
        searchFocused = false

        // Rail clicks
        if (hitLogoBtn.contains(mx, my)) {
            searchText = ""
            themePanelActive = false
            activeRailIdx = 0
            mainScrollTarget = 0f
            return true
        }
        for ((r, idx) in hitRailTabs) {
            if (r.contains(mx, my)) {
                searchText = ""
                themePanelActive = false
                activeRailIdx = idx
                sidebarScrollTarget = 0f
                mainScrollTarget = 0f
                selectedModule = modulesForActiveView().firstOrNull()
                return true
            }
        }
        if (hitPaletteBtn.contains(mx, my)) {
            themePanelActive = !themePanelActive
            mainScrollTarget = 0f
            return true
        }
        if (hitDocBtn.contains(mx, my)) {
            mc.gui.setScreen(TabbedClickGuiScreen(initialTab = 1))
            return true
        }

        // Module sidebar rows (click dot OR right-click toggles; left-click selects!)
        for ((rowR, dotR, mod) in hitModuleRows) {
            if (dotR.contains(mx, my) || (rowR.contains(mx, my) && btn == 1)) {
                mod.enabled = !mod.enabled
                ConfigSystem.store(ModuleManager.modulesConfig)
                return true
            }
            if (rowR.contains(mx, my) && btn == 0) {
                themePanelActive = false
                selectedModule = mod
                mainScrollTarget = 0f
                return true
            }
        }

        // Settings controls
        for ((r, action) in hitResetBtns) if (r.contains(mx, my)) { action(); return true }
        for ((r, action) in hitDropdowns) if (r.contains(mx, my)) { action(); return true }
        for ((r, action) in hitBindButtons) if (r.contains(mx, my)) { action(); return true }
        for ((r, action) in hitToggles) if (r.contains(mx, my)) { action(); return true }
        for ((r, action) in hitChips) if (r.contains(mx, my)) { action(); return true }
        for ((r, action) in hitColors) if (r.contains(mx, my)) { action(); return true }
        for ((r, drag) in hitSliders) {
            if (r.contains(mx, my)) {
                activeSliderDrag = drag
                applySliderAt(drag, mx, shiftHeld = false)
                return true
            }
        }

        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        activeSliderDrag?.let { drag ->
            applySliderAt(drag, toLocalX(event.x()), shiftHeld = event.hasShiftDown())
            return true
        }
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (activeSliderDrag != null) {
            activeSliderDrag = null
            ConfigSystem.store(ModuleManager.modulesConfig)
            return true
        }
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val mx = toLocalX(x)
        val delta = (-scrollY * 32.0).toFloat()
        openDropdown?.let { dd ->
            val maxS = max(0f, dd.options.size * 24f + 8f - 180f)
            dd.scroll = (dd.scroll + delta).coerceIn(0f, maxS)
            return true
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

        // Active keybind capture
        if (listeningBindModule != null || listeningBindValue != null) {
            val bound = if (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_DELETE || key == InputConstants.KEY_BACKSPACE) {
                InputConstants.UNKNOWN
            } else {
                InputConstants.Type.KEYBOARD.getOrCreate(key)
            }
            listeningBindModule?.let { it.bindValue.set(it.bind.copy(boundKey = bound)) }
            listeningBindValue?.let { it.set(it.get().copy(boundKey = bound)) }
            listeningBindModule = null
            listeningBindValue = null
            ConfigSystem.store(ModuleManager.modulesConfig)
            return true
        }

        // Ctrl+F focuses Search pill immediately!
        if (key == InputConstants.KEY_F && event.hasControlDownWithQuirk()) {
            searchFocused = true
            searchBlinkMs = System.currentTimeMillis()
            return true
        }

        if (searchFocused) {
            when (key) {
                InputConstants.KEY_ESCAPE -> {
                    if (searchText.isNotEmpty()) searchText = ""
                    else searchFocused = false
                    return true
                }
                InputConstants.KEY_BACKSPACE -> {
                    if (searchText.isNotEmpty()) {
                        searchText = searchText.dropLast(1)
                        sidebarScrollTarget = 0f
                    }
                    return true
                }
                InputConstants.KEY_RETURN -> {
                    val first = modulesForActiveView().firstOrNull()
                    if (first != null) {
                        themePanelActive = false
                        selectedModule = first
                        mainScrollTarget = 0f
                    }
                    searchFocused = false
                    return true
                }
            }
            return true
        }

        if (key == InputConstants.KEY_ESCAPE) {
            if (openDropdown != null) {
                openDropdown = null
                return true
            }
            if (searchText.isNotEmpty()) {
                searchText = ""
                return true
            }
            onClose()
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (!searchFocused) return super.charTyped(event)
        val cp = event.codepoint()
        if (cp >= 32 && cp != 127) {
            searchText += String(Character.toChars(cp))
            searchBlinkMs = System.currentTimeMillis()
            sidebarScrollTarget = 0f
            return true
        }
        return false
    }

    override fun removed() {
        ConfigSystem.store(ModuleManager.modulesConfig)
        ModuleClickGui.onScreenClosed()
        super.removed()
    }

    @Suppress("UNCHECKED_CAST")
    private fun applySliderAt(drag: SliderDrag, localX: Float, shiftHeld: Boolean) {
        val raw = ((localX - drag.trackX) / max(1f, drag.trackW)).coerceIn(0f, 1f)
        val bounds = numericBounds(drag.value.range)
        val stepVal = bounds.first + (bounds.second - bounds.first) * raw
        val rv = drag.value
        when (rv.valueType) {
            ValueType.INT -> (rv as RangedValue<Int>).set(stepVal.roundToInt().coerceIn(bounds.first.roundToInt(), bounds.second.roundToInt()))
            ValueType.FLOAT -> {
                val snapped = if (shiftHeld) (stepVal * 100.0).roundToInt() / 100.0 else (stepVal * 20.0).roundToInt() / 20.0
                (rv as RangedValue<Float>).set(snapped.toFloat().coerceIn(bounds.first.toFloat(), bounds.second.toFloat()))
            }
            ValueType.INT_RANGE -> {
                val cur = rv.get() as IntRange
                val n = stepVal.roundToInt().coerceIn(bounds.first.roundToInt(), bounds.second.roundToInt())
                val next = if (drag.isUpper) cur.first..max(cur.first, n) else min(n, cur.last)..cur.last
                (rv as RangedValue<IntRange>).set(next)
            }
            ValueType.FLOAT_RANGE -> {
                val cur = rv.get() as ClosedFloatingPointRange<Float>
                val n = ((stepVal * 10.0).roundToInt() / 10.0).toFloat().coerceIn(bounds.first.toFloat(), bounds.second.toFloat())
                val next = if (drag.isUpper) cur.start..max(cur.start, n) else min(n, cur.endInclusive)..cur.endInclusive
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
            key.displayName.string.uppercase(Locale.ROOT)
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
        return (UiPalette.packArgb(
            (aa + (ba - aa) * k).roundToInt(),
            (ar + (br - ar) * k).roundToInt(),
            (ag + (bg - ag) * k).roundToInt(),
            (ab + (bb - ab) * k).roundToInt(),
        ))
    }
}
