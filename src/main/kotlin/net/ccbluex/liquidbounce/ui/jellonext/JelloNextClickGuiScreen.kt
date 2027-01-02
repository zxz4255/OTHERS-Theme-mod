@file:Suppress("TooManyFunctions", "MagicNumber", "LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth", "LargeClass")

package net.ccbluex.liquidbounce.ui.jellonext

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.config.types.BindValue
import net.ccbluex.liquidbounce.config.types.FileValue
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
import net.ccbluex.liquidbounce.features.module.modules.render.jellonext.ModuleJelloNextHud
import net.ccbluex.liquidbounce.features.module.modules.render.playermotion.PlayerMotionScreen
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.ui.clickgui.TabbedClickGuiScreen
import net.ccbluex.liquidbounce.ui.clickgui.glass.ClickGuiGlassBackdrop
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.gui.narration.NarratableEntry
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.PreeditEvent
import net.minecraft.network.chat.Component
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.Mth
import java.awt.Color
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 reproduction of Jello-Next's `AetherisClickGuiScreen` for LiquidBounce Nextgen MC 26.3:
 * - `920x548` borderless Win11 Fluent Acrylic shell with exterior-cutout `MoonShadowRenderer` shadow & bloom
 * - `176px` Left Navigation Rail with `30x30` Bocchi chibi GIF badge, sliding active-tab capsule,
 *   elastic twin-cube Bocchi hairpin worm indicator, and Live2D-style feathered Kessoku Band character bust + rising musical motes
 * - `62px` Top Header with category vector icon, expanding Win11 pill searchbar, and pulsing `Save` pill
 * - 2-Column Masonry Module Cards with `drawGlassToggle`, collapsible setting groups, 2D gliding mode capsules,
 *   `drawFluentSlider` (guitar-pick thumb + sinusoidal string pluck), and floating `276x224` Acrylic Color Picker Popover
 * - Dedicated `Config & Theme` tab with 7-palette Morandi swatch grid, Quick Tools (`Lunar Emotes`, `Jello Reflection`, etc.), and live Theme settings
 */
class JelloNextClickGuiScreen : Screen(Component.literal("Jello-Next ClickGUI")) {

    companion object {
        private const val SHELL_W = 920.0f
        private const val SHELL_H = 548.0f
        private const val RAIL_W = 176.0f
        private const val HEADER_H = 62.0f

        private var savedTabIndex = 0
        private val savedScrollByTab = HashMap<Int, Float>()
        private val expandedModules = HashSet<String>()
        private val collapsedGroups = HashSet<String>()
    }

    private data class NavTab(
        val id: String,
        val label: String,
        val category: ModuleCategory?,
    )

    private val tabs: List<NavTab> = buildList {
        val preferredOrder = listOf(
            ModuleCategories.COMBAT,
            ModuleCategories.MOVEMENT,
            ModuleCategories.PLAYER,
            ModuleCategories.RENDER,
            ModuleCategories.WORLD,
            ModuleCategories.EXPLOIT,
            ModuleCategories.MISC,
            ModuleCategories.FUN,
        )
        val ordered = preferredOrder + ModuleCategories.entries.filter { it !in preferredOrder }
        for (cat in ordered) {
            if (ModuleManager.any { it.category == cat }) {
                add(NavTab(cat.tag.lowercase(Locale.ROOT), cat.tag, cat))
            }
        }
        add(NavTab("config", "Theme & Config", null))
    }

    private var activeTab = savedTabIndex.coerceIn(0, max(0, tabs.lastIndex))
    private var openProgress = 0.0f
    private var lastFrameNs = 0L

    // Rail sliding animations
    private var activeTabVisY = -1.0f
    private var wormTopY = -1.0f
    private var wormBotY = -1.0f
    private var standeeParallaxX = 0.0f
    private var standeeParallaxY = 0.0f

    // Header & Search state
    private var searchFocused = false
    private var searchFocusAnim = 0.0f
    private var searchQuery = ""
    private var preeditText = ""
    private var savePulse = 0.0f
    private var textInputRegistered = false

    // Scroll state
    private var scrollTarget = savedScrollByTab[activeTab] ?: 0.0f
    private var scrollCurrent = scrollTarget
    private var maxScroll = 0.0f
    private var draggingScrollbar = false

    // Per-widget animation caches
    private val toggleAnims = HashMap<String, Float>()
    private val chevronAnims = HashMap<String, Float>()
    private val sliderHoverAnims = IdentityHashMap<Value<*>, Float>()
    private val sliderPluckAnims = IdentityHashMap<Value<*>, Float>()
    private val choiceGlideRects = IdentityHashMap<Any, FloatArray>() // [x, y, w]

    // Interactive dragging / editing state
    private data class ActiveSliderDrag(
        val value: Value<*>,
        val trackX: Float,
        val trackW: Float,
        val rangeEndHandle: Boolean = false,
    )
    private var activeSlider: ActiveSliderDrag? = null

    private var listeningBindModule: ClientModule? = null
    private var listeningBindValue: BindValue? = null
    private var focusedTextValue: Value<*>? = null
    private var focusedTextBuf: String = ""
    private var focusedNumberValue: Value<*>? = null
    private var numberInputBuf: String = ""

    // Floating Win11 Acrylic Color Picker Popover (276 x 224)
    private class ColorPopoverState(
        val value: Value<Color4b>,
        val anchorX: Float,
        val anchorY: Float,
        var openAnim: Float = 0.0f,
    )
    private var colorPopover: ColorPopoverState? = null
    private var draggingColorMode = -1 // 0 = SV, 1 = Hue, 2 = Alpha

    // Viewport transform
    private var uiScale = 1.0f
    private var shellX = 0.0f
    private var shellY = 0.0f

    private class HitRegion(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val button: Int = -1, // -1 = any, 0 = left, 1 = right
        val onClick: (Int, Float, Float) -> Unit,
    ) {
        fun contains(px: Float, py: Float): Boolean = px >= x && px <= x + w && py >= y && py <= y + h
    }

    private val chromeHits = ArrayList<HitRegion>(64)
    private val contentHits = ArrayList<HitRegion>(256)
    private val popoverHits = ArrayList<HitRegion>(24)

    fun isTyping(): Boolean =
        searchFocused || focusedTextValue != null || focusedNumberValue != null ||
            listeningBindModule != null || listeningBindValue != null

    private val textAnchor = object : GuiEventListener, NarratableEntry {
        override fun setFocused(focused: Boolean) {}
        override fun isFocused(): Boolean =
            searchFocused || focusedTextValue != null || focusedNumberValue != null
        override fun capturesInput(): Boolean = isFocused
        override fun narrationPriority(): NarratableEntry.NarrationPriority = NarratableEntry.NarrationPriority.NONE
        override fun updateNarration(output: NarrationElementOutput) {}
    }

    private fun syncTextInputFocus() {
        val want = searchFocused || focusedTextValue != null || focusedNumberValue != null
        if (!want) {
            preeditText = ""
        }
        if (want != textInputRegistered) {
            textInputRegistered = want
            mc.onTextInputFocusChange(textAnchor, want)
        }
    }

    override fun init() {
        super.init()
        addWidget(textAnchor)
        openProgress = 0.0f
        lastFrameNs = System.nanoTime()
        ClickGuiGlassBackdrop.retryOnOpen()
        JelloNextAssetManager.ensureStandeesLoaded()
        JelloNextAssetManager.getOrLoadGif("jello/island/chibi/standby_0.gif")
        syncTextInputFocus()
    }

    override fun removed() {
        searchFocused = false
        focusedTextValue = null
        focusedTextBuf = ""
        focusedNumberValue = null
        preeditText = ""
        if (textInputRegistered) {
            textInputRegistered = false
            mc.onTextInputFocusChange(textAnchor, false)
        }
        super.removed()
    }

    override fun isPauseScreen(): Boolean = false

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        // Intentional no-op: we render a clean Morandi scrim + GPU Dual-Kawase blurred acrylic shell!
    }

    private fun Value<*>.isUiVisible(): Boolean = !notAnOption && visibleCondition.asBoolean

    private fun updateMetrics() {
        val sw = width.coerceAtLeast(1).toFloat()
        val sh = height.coerceAtLeast(1).toFloat()
        val userScale = ModuleClickGui.scaleValue
        val fit = min((sw - 24.0f) / SHELL_W, (sh - 24.0f) / SHELL_H).coerceAtMost(1.25f)
        uiScale = min(userScale, fit).coerceIn(0.45f, 1.35f)
        val vw = sw / uiScale
        val vh = sh / uiScale
        shellX = (vw - SHELL_W) * 0.5f
        shellY = (vh - SHELL_H) * 0.5f
    }

    private fun toVirtualX(sx: Double): Float {
        val rawX = sx.toFloat() / max(0.25f, uiScale)
        val openEase = JelloNextPalette.easeOutBackSoft(openProgress.coerceIn(0f, 1f))
        val popScale = max(0.5f, 0.94f + 0.06f * openEase)
        val cx = shellX + SHELL_W * 0.5f
        return cx + (rawX - cx) / popScale
    }

    private fun toVirtualY(sy: Double): Float {
        val rawY = sy.toFloat() / max(0.25f, uiScale)
        val openEase = JelloNextPalette.easeOutBackSoft(openProgress.coerceIn(0f, 1f))
        val popScale = max(0.5f, 0.94f + 0.06f * openEase)
        val settleY = (1.0f - openEase) * 14.0f
        val cy = shellY + SHELL_H * 0.5f
        return cy + (rawY - (cy + settleY)) / popScale
    }

    private fun enableLocalScissor(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, h: Float) {
        val x1 = x.toInt()
        val y1 = y.toInt()
        val x2 = max(x1 + 1, (x + max(1.0f, w)).toInt())
        val y2 = max(y1 + 1, (y + max(1.0f, h)).toInt())
        ctx.enableScissor(x1, y1, x2, y2)
    }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        ModuleJelloNextHud.syncThemeGlobals()
        JelloNextAssetManager.pumpUploads(8)
        updateMetrics()

        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.08f)
        lastFrameNs = now

        openProgress = min(1.0f, openProgress + dt * 4.4f)
        val openEase = JelloNextPalette.easeOutBackSoft(openProgress)
        val alpha = openProgress.coerceIn(0f, 1f)

        savePulse = max(0f, savePulse - dt * 2.2f)
        searchFocusAnim = JelloNextPalette.approach(searchFocusAnim, if (searchFocused || searchQuery.isNotEmpty()) 1f else 0f, 12f, dt)
        scrollTarget = scrollTarget.coerceIn(0f, maxScroll)
        scrollCurrent = JelloNextPalette.approach(scrollCurrent, scrollTarget, 16.0f, dt)
        savedScrollByTab[activeTab] = scrollTarget

        // Decay guitar-string pluck vibrations
        val pluckIt = sliderPluckAnims.entries.iterator()
        while (pluckIt.hasNext()) {
            val e = pluckIt.next()
            val next = e.value * kotlin.math.exp(-4.5f * dt)
            if (next < 0.01f) pluckIt.remove() else e.setValue(next)
        }

        val vx = toVirtualX(mouseX.toDouble())
        val vy = toVirtualY(mouseY.toDouble())

        // Subtle dark Morandi backdrop veil behind shell
        UiDraw.fillBox(ctx, 0f, 0f, width.toFloat(), height.toFloat(), JelloNextPalette.rgba(0x06080C, 0.32f * alpha))

        chromeHits.clear()
        contentHits.clear()
        popoverHits.clear()

        val popScale = 0.94f + 0.06f * openEase
        val settleY = (1.0f - openEase) * 14.0f

        ctx.pose().withPush {
            scale(uiScale, uiScale)
            translate(shellX + SHELL_W * 0.5f, shellY + SHELL_H * 0.5f + settleY)
            scale(popScale, popScale)
            translate(-(shellX + SHELL_W * 0.5f), -(shellY + SHELL_H * 0.5f))

            // 1. Main 920x548 Borderless Win11 Fluent Acrylic Shell (exterior-cutout shadow + bloom + live blur!)
            JelloNextPalette.drawAcrylicPanel(
                ctx,
                shellX,
                shellY,
                SHELL_W,
                SHELL_H,
                JelloNextPalette.RADIUS_MD,
                JelloNextPalette.surface(),
                0.52f * alpha,
                shadowAlpha = 0.50f * alpha,
                useBlur = true,
                panelVisibility = alpha,
            )

            // 2. 176px Left Navigation Rail
            renderLeftNavigationRail(ctx, vx, vy, dt, alpha)

            // 3. 62px Top Acrylic Header (Category Icon + Title + Expanding Search Pill + Save Pill)
            renderTopHeader(ctx, vx, vy, dt, alpha)

            // 4. Scrollable Content Area (2-Column Module Cards OR Config & Theme Tab)
            renderScrollableBody(ctx, vx, vy, dt, alpha)

            // 5. Floating 276x224 Win11 Acrylic Color Picker Popover (above all cards!)
            renderColorPopover(ctx, vx, vy, dt, alpha)
        }
    }

    // =========================================================================
    // Left Navigation Rail + Integrated Live2D-Style Character Bust
    // =========================================================================

    private fun renderLeftNavigationRail(ctx: GuiGraphicsExtractor, vx: Float, vy: Float, dt: Float, alpha: Float) {
        val rx = shellX
        val ry = shellY

        UiDraw.fillCssBox(
            ctx,
            rx,
            ry,
            RAIL_W,
            SHELL_H,
            JelloNextPalette.RADIUS_MD,
            0f,
            0f,
            JelloNextPalette.RADIUS_MD,
            JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.46f * alpha),
        )

        enableLocalScissor(ctx, rx, ry, RAIL_W, SHELL_H)

        // Integrated Live2D-style feathered character bust in lower navigation rail (drawn behind tabs!)
        drawSidebarIntegratedStandee(ctx, rx, ry, RAIL_W, SHELL_H, vx, vy, dt, alpha)

        // Top Brand Header: 30x30 Smoked-Glass Chibi GIF Badge + "Jello" Artistic Title
        val badgeX = rx + 14.0f
        val badgeY = ry + 15.0f
        val badgeS = 30.0f
        UiDraw.fillBox(ctx, badgeX, badgeY, badgeS, badgeS, JelloNextPalette.rgba(JelloNextPalette.surfaceHigh(), 0.72f * alpha), radius = 9.0f)
        val chibiClip = JelloNextAssetManager.getOrLoadGif("jello/island/chibi/standby_0.gif")
        val chibiTex = chibiClip?.currentFrame()
        if (chibiTex != null) {
            val fit = JelloNextAssetManager.fitRect(badgeX + 2f, badgeY + 2f, badgeS - 4f, badgeS - 4f, chibiClip.width, chibiClip.height)
            UiDraw.drawRoundedTexture(ctx, chibiTex.id, fit[0], fit[1], fit[2], fit[3], 6.0f, argb = JelloNextPalette.rgba(0xFFFFFF, alpha))
        } else {
            BocchiVectorIcons.drawCharacterEmblem(ctx, badgeX + badgeS * 0.5f, badgeY + badgeS * 0.5f, 18f, JelloNextAssetManager.resolveStandeeCharacter(), alpha)
        }

        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.ISLAND_ART, "Jello",
            badgeX + badgeS + 10.0f, badgeY + 10.0f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.96f * alpha),
            alignX = -1, alignY = 0,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.MONO_SM, "Next · 26.3",
            badgeX + badgeS + 10.0f, badgeY + 22.5f,
            JelloNextPalette.rgba(JelloNextPalette.primary(), 0.80f * alpha),
            alignX = -1, alignY = 0,
        )

        // Category Tabs + Sliding Active Capsule + Twin-Cube Bocchi Hairpin Worm
        val tabStartY = ry + 62.0f
        val tabH = 34.0f
        val tabGap = 4.0f
        val tabX = rx + 10.0f
        val tabW = RAIL_W - 20.0f

        val activeRowY = if (activeTab == tabs.lastIndex) {
            ry + SHELL_H - 48.0f
        } else {
            tabStartY + activeTab * (tabH + tabGap)
        }

        if (activeTabVisY < 0f) {
            activeTabVisY = activeRowY
            wormTopY = activeRowY + 8f
            wormBotY = activeRowY + tabH - 8f
        } else {
            activeTabVisY = JelloNextPalette.approach(activeTabVisY, activeRowY, 16.0f, dt)
            val movingDown = activeRowY > wormTopY
            wormTopY = JelloNextPalette.approach(wormTopY, activeRowY + 8f, if (movingDown) 12f else 22f, dt)
            wormBotY = JelloNextPalette.approach(wormBotY, activeRowY + tabH - 8f, if (movingDown) 22f else 12f, dt)
        }

        // Sliding Active Tab Capsule
        UiDraw.fillBox(
            ctx, tabX, activeTabVisY, tabW, tabH,
            JelloNextPalette.rgba(JelloNextPalette.surfaceHigh(), 0.78f * alpha),
            radius = 9.0f,
        )
        JelloNextPalette.drawSmokePill(
            ctx, tabX, activeTabVisY, tabW, tabH, 9.0f,
            JelloNextPalette.primary(), 0.22f * alpha, seed = 0.17f,
        )

        // Elastic Twin-Cube Bocchi Hairpin Worm Indicator on Left Edge
        val wormSpan = max(12.0f, wormBotY - wormTopY)
        val cubeS = 5.2f
        UiDraw.fillBox(ctx, tabX + 3.5f, wormTopY, cubeS, wormSpan * 0.46f, JelloNextPalette.rgba(0x8FAFC4, 0.96f * alpha), radius = 1.8f)
        UiDraw.fillBox(ctx, tabX + 3.5f, wormBotY - wormSpan * 0.46f, cubeS, wormSpan * 0.46f, JelloNextPalette.rgba(0xCBB98A, 0.96f * alpha), radius = 1.8f)

        for (i in tabs.indices) {
            val tab = tabs[i]
            val ty = if (i == tabs.lastIndex) (ry + SHELL_H - 48.0f) else (tabStartY + i * (tabH + tabGap))
            val selected = i == activeTab && searchQuery.isBlank()
            val hovered = vx >= tabX && vx <= tabX + tabW && vy >= ty && vy <= ty + tabH

            if (hovered && !selected) {
                UiDraw.fillBox(ctx, tabX, ty, tabW, tabH, JelloNextPalette.rgba(0xFFFFFF, 0.05f * alpha), radius = 9.0f)
            }

            val iconCol = if (selected) JelloNextPalette.rgba(JelloNextPalette.primary(), 0.98f * alpha)
            else JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, (if (hovered) 0.92f else 0.72f) * alpha)
            drawCategoryIcon(ctx, tab.id, tabX + 21.0f, ty + tabH * 0.5f, iconCol)

            val textCol = if (selected) JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.98f * alpha)
            else JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, (if (hovered) 0.94f else 0.78f) * alpha)
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_LG, tab.label,
                tabX + 36.0f, ty + tabH * 0.5f, textCol,
                alignX = -1, alignY = 0,
            )

            chromeHits.add(HitRegion(tabX, ty, tabW, tabH, 0) { _, _, _ ->
                if (activeTab != i || searchQuery.isNotBlank()) {
                    playClick()
                    searchQuery = ""
                    searchFocused = false
                    activeTab = i
                    savedTabIndex = i
                    scrollTarget = savedScrollByTab[i] ?: 0f
                    scrollCurrent = scrollTarget
                    colorPopover = null
                }
            })
        }

        ctx.disableScissor()
    }

    private fun drawSidebarIntegratedStandee(
        ctx: GuiGraphicsExtractor,
        rx: Float,
        ry: Float,
        rw: Float,
        rh: Float,
        vx: Float,
        vy: Float,
        dt: Float,
        alpha: Float,
    ) {
        val ch = JelloNextAssetManager.resolveStandeeCharacter() ?: return
        val textures = JelloNextAssetManager.getStandee(ch) ?: return
        val bust = textures.featheredBust
        val standeeAlpha = (JelloNextPalette.standeeOpacity * 0.58f * alpha).coerceIn(0f, 0.92f)
        if (standeeAlpha <= 0.01f) return

        val timeSec = (System.nanoTime() % 3_600_000_000_000L) / 1_000_000_000.0f
        val normX = ((vx - (rx + rw * 0.5f)) / 260.0f).coerceIn(-1f, 1f)
        val normY = ((vy - (ry + rh * 0.75f)) / 260.0f).coerceIn(-1f, 1f)
        standeeParallaxX = JelloNextPalette.approach(standeeParallaxX, normX, 4.5f, dt)
        standeeParallaxY = JelloNextPalette.approach(standeeParallaxY, normY, 4.5f, dt)

        val breathY = 1.0f + 0.016f * sin(timeSec * 1.9f)
        val swayDeg = sin(timeSec * 1.15f) * 1.25f + standeeParallaxX * 1.4f
        val drawW = 166.0f
        val drawH = drawW * (bust.height.toFloat() / max(1, bust.width).toFloat())
        val cx = rx + rw * 0.52f + standeeParallaxX * 3.5f
        val cy = ry + rh - drawH * 0.44f - 34.0f + standeeParallaxY * 2.5f

        // Soft ambient character aura behind bust
        JelloNextPalette.drawRadialGlow(ctx, cx, cy, 68f, 76f, JelloNextPalette.primary(), 0.14f * alpha)

        ctx.pose().withPush {
            translate(cx, cy + drawH * 0.35f)
            rotate(Math.toRadians(swayDeg.toDouble()).toFloat())
            scale(1.0f, breathY)
            translate(-cx, -(cy + drawH * 0.35f))
            UiDraw.drawTextureRect(
                ctx,
                bust.id,
                cx - drawW * 0.5f,
                cy - drawH * 0.5f,
                drawW,
                drawH,
                JelloNextPalette.rgba(0xFFFFFF, standeeAlpha),
            )
        }

        // 6 Rising Musical Eighth-Note / Sparkle / Twin-Cube Dust Motes
        for (m in 0 until 6) {
            val phase = (timeSec * (0.22f + m * 0.04f) + m * 0.17f) % 1.0f
            val mx = rx + 22.0f + ((m * 27) % 130) + sin(timeSec * 1.6f + m) * 5.5f
            val my = (ry + rh - 52.0f) - phase * 145.0f
            val moteAlpha = sin(phase * Math.PI).toFloat() * 0.44f * alpha
            BocchiVectorIcons.drawFloatingNoteMote(ctx, mx, my, 0.85f + (m % 2) * 0.2f, m, JelloNextPalette.primary(), moteAlpha)
        }
    }

    private fun drawCategoryIcon(ctx: GuiGraphicsExtractor, id: String, cx: Float, cy: Float, argb: Int) {
        when (id) {
            "combat" -> {
                UiDraw.drawLineSegment(ctx, cx - 4.5f, cy + 4.5f, cx + 4.5f, cy - 4.5f, 1.4f, argb)
                UiDraw.drawLineSegment(ctx, cx - 2.5f, cy + 0.5f, cx + 1.5f, cy + 4.5f, 1.3f, argb)
                JelloNextPalette.drawFilledCircle(ctx, cx + 4.5f, cy - 4.5f, 1.2f, argb)
            }
            "movement" -> {
                JelloNextPalette.drawVectorStroke(ctx, floatArrayOf(cx - 5f, cy + 2f, cx, cy - 3.5f, cx + 5f, cy + 2f), false, 1.4f, argb)
                JelloNextPalette.drawVectorStroke(ctx, floatArrayOf(cx - 3f, cy + 5f, cx, cy + 1.5f, cx + 3f, cy + 5f), false, 1.3f, argb)
            }
            "player" -> {
                JelloNextPalette.drawCircleOutline(ctx, cx, cy - 2.5f, 2.6f, 1.3f, argb)
                JelloNextPalette.drawVectorStroke(ctx, floatArrayOf(cx - 4.8f, cy + 5f, cx - 3.2f, cy + 1.8f, cx + 3.2f, cy + 1.8f, cx + 4.8f, cy + 5f), false, 1.3f, argb)
            }
            "render" -> {
                JelloNextPalette.drawCircleOutline(ctx, cx, cy, 4.6f, 1.3f, argb)
                JelloNextPalette.drawFilledCircle(ctx, cx, cy, 1.8f, argb)
            }
            "world" -> {
                JelloNextPalette.drawCircleOutline(ctx, cx, cy, 5.0f, 1.3f, argb)
                UiDraw.drawLineSegment(ctx, cx - 5f, cy, cx + 5f, cy, 1.1f, argb)
                UiDraw.drawLineSegment(ctx, cx, cy - 5f, cx, cy + 5f, 1.1f, argb)
            }
            "exploit" -> {
                JelloNextPalette.drawVectorStroke(ctx, floatArrayOf(cx + 1f, cy - 5.5f, cx - 3.5f, cy + 0.5f, cx + 0.5f, cy + 0.5f, cx - 1f, cy + 5.5f, cx + 3.5f, cy - 0.5f, cx - 0.5f, cy - 0.5f), true, 1.25f, argb)
            }
            "config" -> {
                BocchiVectorIcons.drawGuitarPickThumb(ctx, cx, cy, 5.2f, 10f, JelloNextPalette.sliderRing(), JelloNextPalette.ON_SURFACE, ((argb ushr 24) and 0xFF) / 255f)
            }
            else -> {
                UiDraw.fillBox(ctx, cx - 4.2f, cy - 4.2f, 3.5f, 3.5f, argb, radius = 1.0f)
                UiDraw.fillBox(ctx, cx + 0.7f, cy - 4.2f, 3.5f, 3.5f, argb, radius = 1.0f)
                UiDraw.fillBox(ctx, cx - 4.2f, cy + 0.7f, 3.5f, 3.5f, argb, radius = 1.0f)
                UiDraw.fillBox(ctx, cx + 0.7f, cy + 0.7f, 3.5f, 3.5f, argb, radius = 1.0f)
            }
        }
    }

    // =========================================================================
    // Top 62px Acrylic Header
    // =========================================================================

    private fun renderTopHeader(ctx: GuiGraphicsExtractor, vx: Float, vy: Float, dt: Float, alpha: Float) {
        val hx = shellX + RAIL_W
        val hy = shellY
        val hw = SHELL_W - RAIL_W

        val tab = tabs[activeTab.coerceIn(0, tabs.lastIndex)]
        val isSearching = searchQuery.isNotBlank()
        val titleText = if (isSearching) "Search Results" else tab.label

        drawCategoryIcon(ctx, if (isSearching) "misc" else tab.id, hx + 26.0f, hy + HEADER_H * 0.5f, JelloNextPalette.rgba(JelloNextPalette.primary(), 0.95f * alpha))
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.HEADLINE_MD, titleText,
            hx + 40.0f, hy + HEADER_H * 0.5f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.98f * alpha),
            alignX = -1, alignY = 0,
        )

        if (!isSearching && tab.category != null) {
            val catMods = ModuleManager.filter { it.category == tab.category }
            val activeCnt = catMods.count { it.enabled }
            val countLabel = "$activeCnt / ${catMods.size} active"
            val titleW = JelloNextPalette.measureText(JelloNextPalette.FontRole.HEADLINE_MD, titleText)
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_SM, countLabel,
                hx + 40.0f + titleW + 10.0f, hy + HEADER_H * 0.5f + 1.0f,
                JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.68f * alpha),
                alignX = -1, alignY = 0,
            )
        }

        val btnY = hy + (HEADER_H - 30.0f) * 0.5f

        // Close Button ('×') on far right for touchscreens & mouse
        val closeS = 30.0f
        val closeX = hx + hw - closeS - 14.0f
        val closeHov = vx >= closeX && vx <= closeX + closeS && vy >= btnY && vy <= btnY + closeS
        UiDraw.fillBox(
            ctx, closeX, btnY, closeS, closeS,
            JelloNextPalette.rgba(if (closeHov) 0x9E4B56 else JelloNextPalette.surfaceContainer(), (if (closeHov) 0.90f else 0.80f) * alpha),
            radius = closeS * 0.5f,
        )
        val cxMid = closeX + closeS * 0.5f
        val cyMid = btnY + closeS * 0.5f
        val xCol = JelloNextPalette.rgba(if (closeHov) 0xFFFFFF else JelloNextPalette.ON_SURFACE, 0.92f * alpha)
        UiDraw.drawLineSegment(ctx, cxMid - 4f, cyMid - 4f, cxMid + 4f, cyMid + 4f, 1.4f, xCol)
        UiDraw.drawLineSegment(ctx, cxMid + 4f, cyMid - 4f, cxMid - 4f, cyMid + 4f, 1.4f, xCol)
        chromeHits.add(HitRegion(closeX, btnY, closeS, closeS, 0) { _, _, _ ->
            playClick()
            onClose()
        })

        // Save Config Pill
        val saveW = 58.0f
        val saveH = 30.0f
        val saveX = closeX - saveW - 6.0f
        val saveY = btnY
        val saveHov = vx >= saveX && vx <= saveX + saveW && vy >= saveY && vy <= saveY + saveH
        UiDraw.fillBox(ctx, saveX, saveY, saveW, saveH, JelloNextPalette.rgba(JelloNextPalette.surfaceContainer(), 0.84f * alpha), radius = saveH * 0.5f)
        if (saveHov || savePulse > 0.01f) {
            JelloNextPalette.drawSmokePill(ctx, saveX, saveY, saveW, saveH, saveH * 0.5f, JelloNextPalette.statusActive(), max(if (saveHov) 0.55f else 0f, savePulse) * alpha, 0.42f, textSafe = true)
        }
        val saveLabel = if (savePulse > 0.25f) "Saved" else "Save"
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.LABEL_LG, saveLabel,
            saveX + saveW * 0.5f, saveY + saveH * 0.5f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.95f * alpha),
            alignX = 0, alignY = 0,
        )
        chromeHits.add(HitRegion(saveX, saveY, saveW, saveH, 0) { _, _, _ ->
            playClick()
            runCatching { ConfigSystem.storeAll() }
            savePulse = 1.0f
        })

        // HUD Editor Quick Pill
        val hudW = 46.0f
        val hudX = saveX - hudW - 6.0f
        val hudHov = vx >= hudX && vx <= hudX + hudW && vy >= btnY && vy <= btnY + 30.0f
        UiDraw.fillBox(ctx, hudX, btnY, hudW, 30.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceContainer(), 0.82f * alpha), radius = 15.0f)
        if (hudHov) {
            JelloNextPalette.drawSmokePill(ctx, hudX, btnY, hudW, 30.0f, 15.0f, JelloNextPalette.primary(), 0.65f * alpha, 0.19f, textSafe = true)
        }
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.LABEL_SM, "HUD",
            hudX + hudW * 0.5f, btnY + 15.0f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
            alignX = 0, alignY = 0,
        )
        chromeHits.add(HitRegion(hudX, btnY, hudW, 30.0f, 0) { _, _, _ ->
            playClick()
            mc.gui.setScreen(TabbedClickGuiScreen(initialTab = 1))
        })

        // Expanding Win11 Pill Searchbar
        val searchW = Mth.lerp(searchFocusAnim, 162.0f, 214.0f)
        val searchH = 30.0f
        val searchX = hudX - searchW - 8.0f
        val searchY = btnY
        UiDraw.fillBox(
            ctx, searchX, searchY, searchW, searchH,
            JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), (0.76f + 0.16f * searchFocusAnim) * alpha),
            radius = searchH * 0.5f,
        )
        if (searchFocusAnim > 0.02f) {
            JelloNextPalette.strokeBox(ctx, searchX, searchY, searchW, searchH, 1.0f, JelloNextPalette.rgba(JelloNextPalette.primary(), 0.55f * searchFocusAnim * alpha), radius = searchH * 0.5f)
        }

        // Magnifying glass vector icon
        JelloNextPalette.drawCircleOutline(ctx, searchX + 13.5f, searchY + 14.0f, 4.0f, 1.25f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.80f * alpha))
        UiDraw.drawLineSegment(ctx, searchX + 16.5f, searchY + 17.0f, searchX + 19.5f, searchY + 20.0f, 1.3f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.80f * alpha))

        val cursor = if (searchFocused && (System.currentTimeMillis() / 500L) % 2L == 0L) "|" else ""
        val composedQuery = if (searchFocused && preeditText.isNotEmpty()) searchQuery + preeditText else searchQuery
        val displaySearch = if (composedQuery.isEmpty() && !searchFocused) "Search modules..." else (composedQuery + cursor)
        val searchCol = if (composedQuery.isEmpty() && !searchFocused) JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.56f * alpha)
        else JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.95f * alpha)
        val clippedSearch = JelloNextPalette.ellipsize(JelloNextPalette.FontRole.BODY_MD, displaySearch, searchW - 44.0f)
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.BODY_MD, clippedSearch,
            searchX + 26.0f, searchY + searchH * 0.5f, searchCol,
            alignX = -1, alignY = 0,
        )

        if (searchQuery.isNotEmpty()) {
            val cx = searchX + searchW - 14.0f
            val cy = searchY + searchH * 0.5f
            UiDraw.drawLineSegment(ctx, cx - 3f, cy - 3f, cx + 3f, cy + 3f, 1.3f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.85f * alpha))
            UiDraw.drawLineSegment(ctx, cx + 3f, cy - 3f, cx - 3f, cy + 3f, 1.3f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.85f * alpha))
            chromeHits.add(HitRegion(cx - 8f, cy - 8f, 16f, 16f, 0) { _, _, _ ->
                searchQuery = ""
                preeditText = ""
            })
        }

        chromeHits.add(HitRegion(searchX, searchY, searchW - 22f, searchH, 0) { _, _, _ ->
            commitNumberInput()
            searchFocused = true
            focusedTextValue = null
            preeditText = ""
            syncTextInputFocus()
        })

        // Subtle horizontal divider beneath header
        UiDraw.fillBox(ctx, hx + 18f, hy + HEADER_H - 1.0f, hw - 36f, 1.0f, JelloNextPalette.rgba(JelloNextPalette.OUTLINE_VARIANT, 0.32f * alpha))
    }

    // =========================================================================
    // Scrollable 2-Column Masonry Body & Config Tab
    // =========================================================================

    private fun activeSearchQuery(): String =
        if (searchFocused && preeditText.isNotEmpty()) searchQuery + preeditText else searchQuery

    private fun renderScrollableBody(ctx: GuiGraphicsExtractor, vx: Float, vy: Float, dt: Float, alpha: Float) {
        val bx = shellX + RAIL_W + 18.0f
        val by = shellY + HEADER_H + 12.0f
        val bw = SHELL_W - RAIL_W - 36.0f
        val bh = SHELL_H - HEADER_H - 22.0f

        val tab = tabs[activeTab.coerceIn(0, tabs.lastIndex)]
        val curSearch = activeSearchQuery()

        enableLocalScissor(ctx, shellX + RAIL_W + 2f, shellY + HEADER_H + 1f, SHELL_W - RAIL_W - 4f, SHELL_H - HEADER_H - 5f)

        val totalContentH = if (curSearch.isBlank() && tab.category == null) {
            renderConfigAndThemeTab(ctx, bx, by - scrollCurrent, bw, vx, vy, dt, alpha)
        } else {
            renderModuleMasonryGrid(ctx, bx, by - scrollCurrent, bw, tab, vx, vy, dt, alpha)
        }

        maxScroll = max(0.0f, totalContentH - bh + 18.0f)
        ctx.disableScissor()

        // Slim Win11 Acrylic Scrollbar on right edge when scrollable
        if (maxScroll > 4.0f) {
            val trackX = shellX + SHELL_W - 8.5f
            val trackY = by + 2.0f
            val trackH = bh - 6.0f
            val thumbH = max(28.0f, trackH * (bh / (bh + maxScroll)))
            val thumbY = trackY + (scrollCurrent / maxScroll).coerceIn(0f, 1f) * (trackH - thumbH)
            UiDraw.fillBox(ctx, trackX, trackY, 3.2f, trackH, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.45f * alpha), radius = 1.6f)
            UiDraw.fillBox(ctx, trackX, thumbY, 3.2f, thumbH, JelloNextPalette.rgba(JelloNextPalette.primary(), 0.72f * alpha), radius = 1.6f)
            chromeHits.add(HitRegion(trackX - 5f, trackY, 12f, trackH, 0) { _, _, clickY ->
                draggingScrollbar = true
                val t = ((clickY - trackY - thumbH * 0.5f) / max(1f, trackH - thumbH)).coerceIn(0f, 1f)
                scrollTarget = t * maxScroll
            })
        }
    }

    private fun renderModuleMasonryGrid(
        ctx: GuiGraphicsExtractor,
        bx: Float,
        startY: Float,
        bw: Float,
        tab: NavTab,
        vx: Float,
        vy: Float,
        dt: Float,
        alpha: Float,
    ): Float {
        val q = activeSearchQuery().trim().lowercase(Locale.ROOT)
        val modules = ArrayList<Pair<ClientModule, String?>>()

        for (mod in ModuleManager) {
            if (q.isEmpty()) {
                if (mod.category == tab.category) modules.add(mod to null)
            } else {
                val disp = UiLocalization.displayName(mod.name)
                if (mod.name.lowercase(Locale.ROOT).contains(q) || disp.lowercase(Locale.ROOT).contains(q) ||
                    mod.aliases.any { it.lowercase(Locale.ROOT).contains(q) }
                ) {
                    modules.add(mod to null)
                } else {
                    val matchedSetting = mod.inner.firstOrNull { v ->
                        v.name.lowercase(Locale.ROOT).contains(q) || UiLocalization.displayName(v.name).lowercase(Locale.ROOT).contains(q)
                    }
                    if (matchedSetting != null) {
                        modules.add(mod to matchedSetting.name)
                    }
                }
            }
        }

        if (modules.isEmpty()) {
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.TITLE_SM, "No matching modules found",
                bx + bw * 0.5f, startY + 80.0f,
                JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.72f * alpha),
                alignX = 0, alignY = 0,
            )
            return 160.0f
        }

        val colGap = 12.0f
        val colW = (bw - colGap) * 0.5f
        var col0Y = startY
        var col1Y = startY

        for ((mod, matchTag) in modules) {
            val useCol0 = col0Y <= col1Y
            val cx = if (useCol0) bx else (bx + colW + colGap)
            val cy = if (useCol0) col0Y else col1Y
            val cardH = renderModuleCard(ctx, mod, matchTag, cx, cy, colW, vx, vy, dt, alpha)
            if (useCol0) col0Y += cardH + 10.0f else col1Y += cardH + 10.0f
        }

        return max(col0Y, col1Y) - startY
    }

    private fun renderModuleCard(
        ctx: GuiGraphicsExtractor,
        mod: ClientModule,
        matchTag: String?,
        x: Float,
        y: Float,
        w: Float,
        vx: Float,
        vy: Float,
        dt: Float,
        alpha: Float,
    ): Float {
        val visibleValues = mod.inner.filter { v ->
            v.name != "Bind" && v.name != "Hidden" && v.isUiVisible()
        }
        val hasSettings = visibleValues.isNotEmpty()
        val expanded = hasSettings && (mod.name in expandedModules || matchTag != null)

        val settingsH = if (expanded) measureValueListHeight(mod.name, visibleValues, w - 24.0f) + 10.0f else 0.0f
        val headerH = 44.0f
        val cardH = headerH + settingsH

        val viewTop = shellY + HEADER_H - 40.0f
        val viewBot = shellY + SHELL_H + 40.0f
        if (y + cardH < viewTop || y > viewBot) {
            return cardH
        }

        val modOn = mod.enabled

        // Elevated Morandi Acrylic Module Card (with subtle exterior-cutout shadow!)
        JelloNextPalette.drawAcrylicPanel(
            ctx,
            x,
            y,
            w,
            cardH,
            JelloNextPalette.RADIUS_CARD + 2f,
            JelloNextPalette.surfaceContainer(),
            (if (modOn) 0.64f else 0.50f) * alpha,
            shadowAlpha = 0.18f * alpha,
            useBlur = false,
            panelVisibility = alpha,
        )

        // Module Toggle Animation (tracks mod.enabled so Main Menu & conditional modules respond instantly!)
        val toggleKey = "mod:${mod.name}"
        val toggleProg = JelloNextPalette.approach(toggleAnims[toggleKey] ?: (if (modOn) 1f else 0f), if (modOn) 1f else 0f, 15f, dt)
        toggleAnims[toggleKey] = toggleProg

        val toggleX = x + w - 44.0f - 12.0f
        val toggleY = y + (headerH - 22.0f) * 0.5f
        JelloNextPalette.drawGlassToggle(ctx, toggleX, toggleY, toggleProg, alpha)

        // Expand/Collapse Chevron (28x32 dedicated left-click/touch button!)
        val chevCx = toggleX - 15.0f
        if (hasSettings) {
            val chevProg = JelloNextPalette.approach(chevronAnims[toggleKey] ?: (if (expanded) 1f else 0f), if (expanded) 1f else 0f, 14f, dt)
            chevronAnims[toggleKey] = chevProg
            val chevHov = vx >= chevCx - 13f && vx <= chevCx + 13f && vy >= y + 5f && vy <= y + headerH - 5f
            if (chevHov || expanded) {
                UiDraw.fillBox(
                    ctx, chevCx - 11f, y + (headerH - 22f) * 0.5f, 22f, 22f,
                    JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), (if (chevHov) 0.72f else 0.45f) * alpha),
                    radius = 6.5f,
                )
            }
            drawChevron(ctx, chevCx, y + headerH * 0.5f, chevProg, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.88f * alpha))
            contentHits.add(HitRegion(chevCx - 14f, y + 3f, 28f, headerH - 6f, -1) { _, _, _ ->
                playClick()
                if (!expandedModules.add(mod.name)) expandedModules.remove(mod.name)
            })
        }

        // Interactive Keybind Chip
        val listening = listeningBindModule === mod
        val boundKey = mod.bind.boundKey
        val keyLabel = when {
            listening -> "..."
            boundKey == InputConstants.UNKNOWN -> "Bind"
            else -> boundKey.displayName.string.uppercase(Locale.ROOT).take(6)
        }
        val keyChipW = max(32.0f, JelloNextPalette.measureText(JelloNextPalette.FontRole.MONO_SM, keyLabel) + 12.0f)
        val keyChipH = 18.0f
        val chevronSpace = if (hasSettings) 26.0f else 0.0f
        val keyChipX = toggleX - chevronSpace - keyChipW - 8.0f
        val keyChipY = y + (headerH - keyChipH) * 0.5f
        val hasRealBind = boundKey != InputConstants.UNKNOWN || listening
        UiDraw.fillBox(
            ctx, keyChipX, keyChipY, keyChipW, keyChipH,
            JelloNextPalette.rgba(if (listening) JelloNextPalette.primary() else JelloNextPalette.surfaceLowest(), (if (hasRealBind) 0.82f else 0.52f) * alpha),
            radius = 5.5f,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.MONO_SM, keyLabel,
            keyChipX + keyChipW * 0.5f, keyChipY + keyChipH * 0.5f,
            JelloNextPalette.rgba(if (listening) JelloNextPalette.onPrimary() else JelloNextPalette.ON_SURFACE_VARIANT, (if (hasRealBind) 0.95f else 0.58f) * alpha),
            alignX = 0, alignY = 0,
        )
        contentHits.add(HitRegion(keyChipX, keyChipY, keyChipW, keyChipH, 0) { _, _, _ ->
            playClick()
            listeningBindModule = if (listening) null else mod
            listeningBindValue = null
        })

        // Module Display Name + Search Match Tag
        val maxTitleW = (keyChipX - (x + 14.0f) - 6.0f).coerceAtLeast(48.0f)
        val modTitle = JelloNextPalette.ellipsize(JelloNextPalette.FontRole.TITLE_SM, UiLocalization.displayName(mod.name), maxTitleW)
        val titleY = if (matchTag != null) y + 15.5f else y + headerH * 0.5f
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.TITLE_SM, modTitle,
            x + 14.0f, titleY,
            JelloNextPalette.rgba(if (modOn) JelloNextPalette.ON_SURFACE else JelloNextPalette.ON_SURFACE_VARIANT, 0.96f * alpha),
            alignX = -1, alignY = 0,
        )
        if (matchTag != null) {
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.MONO_SM, "↳ $matchTag",
                x + 14.0f, y + 30.0f,
                JelloNextPalette.rgba(JelloNextPalette.primary(), 0.85f * alpha),
                alignX = -1, alignY = 0,
            )
        }

        // Toggle switch & card header click regions
        contentHits.add(HitRegion(toggleX - 2f, toggleY - 3f, 48f, 28f, 0) { _, _, _ ->
            playClick()
            handleModuleToggle(mod, hasSettings)
        })
        contentHits.add(HitRegion(x, y, w, headerH, -1) { btn, _, _ ->
            if (btn == 1) {
                if (hasSettings) {
                    playClick()
                    if (!expandedModules.add(mod.name)) expandedModules.remove(mod.name)
                }
            } else if (btn == 0) {
                playClick()
                handleModuleToggle(mod, hasSettings)
            }
        })

        // Expanded Settings Body
        if (expanded) {
            UiDraw.fillBox(ctx, x + 12f, y + headerH - 0.5f, w - 24f, 1.0f, JelloNextPalette.rgba(JelloNextPalette.OUTLINE_VARIANT, 0.30f * alpha))
            renderValueList(ctx, mod.name, visibleValues, x + 12.0f, y + headerH + 6.0f, w - 24.0f, vx, vy, dt, alpha)
        }

        return cardH
    }

    // =========================================================================
    // Recursive Setting Layout & Renderer (All Nextgen Value Types!)
    // =========================================================================

    private fun measureValueListHeight(prefix: String, values: List<Value<*>>, w: Float): Float {
        var h = 0.0f
        for (v in values) {
            if (!v.isUiVisible()) continue
            h += measureSingleValueHeight(prefix, v, w) + 5.0f
        }
        return max(0f, h - 5.0f)
    }

    private fun measureSingleValueHeight(prefix: String, v: Value<*>, w: Float): Float {
        val groupKey = "$prefix/${v.name}"
        return when (v) {
            is ToggleableValueGroup -> {
                val collapsed = groupKey in collapsedGroups
                val children = v.inner.filter { it.name != "Enabled" && it.isUiVisible() }
                if (!v.enabled || collapsed || children.isEmpty()) 28.0f
                else 28.0f + 6.0f + measureValueListHeight(groupKey, children, w - 12.0f) + 6.0f
            }
            is ModeValueGroup<*> -> {
                val collapsed = groupKey in collapsedGroups
                val rows = measureCapsuleRows(v.modes.map { it.tag }, w - 12.0f)
                val activeChildren = v.activeMode.inner.filter { it.isUiVisible() }
                val childH = if (!collapsed && activeChildren.isNotEmpty()) 6.0f + measureValueListHeight("$groupKey/${v.activeMode.tag}", activeChildren, w - 12.0f) else 0.0f
                24.0f + rows * 24.0f + childH + 6.0f
            }
            is ValueGroup -> {
                val collapsed = groupKey in collapsedGroups
                val children = v.inner.filter { it.isUiVisible() }
                if (collapsed || children.isEmpty()) 24.0f
                else 24.0f + 5.0f + measureValueListHeight(groupKey, children, w - 12.0f) + 5.0f
            }
            else -> when (v.valueType) {
                ValueType.BOOLEAN -> 26.0f
                ValueType.FLOAT, ValueType.INT -> 36.0f
                ValueType.FLOAT_RANGE, ValueType.INT_RANGE -> 52.0f
                ValueType.CHOOSE -> {
                    val cv = v as? ChoiceListValue<*>
                    val rows = if (cv != null) measureCapsuleRows(cv.choices.map { it.tag }, w) else 1
                    20.0f + rows * 24.0f
                }
                ValueType.MULTI_CHOOSE -> {
                    val mv = v as? MultiChoiceListValue<*>
                    val rows = if (mv != null) measureCapsuleRows(mv.choices.map { it.tag }, w) else 1
                    20.0f + rows * 24.0f
                }
                ValueType.COLOR, ValueType.TEXT, ValueType.BIND, ValueType.FILE -> 28.0f
                else -> 26.0f
            }
        }
    }

    private fun measureCapsuleRows(labels: List<String>, maxW: Float): Int {
        if (labels.isEmpty()) return 1
        var rows = 1
        var curX = 0f
        for (lbl in labels) {
            val pw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, lbl) + 14.0f
            if (curX > 0f && curX + pw > maxW) {
                rows++
                curX = pw + 4.0f
            } else {
                curX += pw + 4.0f
            }
        }
        return rows
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderValueList(
        ctx: GuiGraphicsExtractor,
        prefix: String,
        values: List<Value<*>>,
        x: Float,
        startY: Float,
        w: Float,
        vx: Float,
        vy: Float,
        dt: Float,
        alpha: Float,
    ): Float {
        var curY = startY
        for (v in values) {
            if (!v.isUiVisible()) continue
            val groupKey = "$prefix/${v.name}"
            val itemH = measureSingleValueHeight(prefix, v, w)

            when (v) {
                is ToggleableValueGroup -> {
                    val collapsed = groupKey in collapsedGroups
                    UiDraw.fillBox(ctx, x, curY, w, itemH, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.42f * alpha), radius = 8.0f)
                    val chev = JelloNextPalette.approach(chevronAnims[groupKey] ?: (if (!collapsed && v.enabled) 1f else 0f), if (!collapsed && v.enabled) 1f else 0f, 14f, dt)
                    chevronAnims[groupKey] = chev
                    drawChevron(ctx, x + 10.0f, curY + 14.0f, chev, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.78f * alpha))
                    JelloNextPalette.drawText(
                        ctx, JelloNextPalette.FontRole.LABEL_LG, UiLocalization.displayName(v.name),
                        x + 20.0f, curY + 14.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.94f * alpha),
                        alignX = -1, alignY = 0,
                    )

                    val tProg = JelloNextPalette.approach(toggleAnims[groupKey] ?: (if (v.enabled) 1f else 0f), if (v.enabled) 1f else 0f, 15f, dt)
                    toggleAnims[groupKey] = tProg
                    ctx.pose().withPush {
                        translate(x + w - 40.0f, curY + 4.5f)
                        scale(0.84f, 0.84f)
                        JelloNextPalette.drawGlassToggle(ctx, 0f, 0f, tProg, alpha)
                    }
                    contentHits.add(HitRegion(x + w - 44f, curY, 44f, 28f, 0) { _, _, _ ->
                        playClick()
                        v.enabled = !v.enabled
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    })
                    contentHits.add(HitRegion(x, curY, w - 46f, 28f, 0) { _, _, _ ->
                        playClick()
                        if (!collapsedGroups.add(groupKey)) collapsedGroups.remove(groupKey)
                    })

                    val children = v.inner.filter { it.name != "Enabled" && it.isUiVisible() }
                    if (v.enabled && !collapsed && children.isNotEmpty()) {
                        renderValueList(ctx, groupKey, children, x + 6.0f, curY + 34.0f, w - 12.0f, vx, vy, dt, alpha)
                    }
                }

                is ModeValueGroup<*> -> {
                    val collapsed = groupKey in collapsedGroups
                    UiDraw.fillBox(ctx, x, curY, w, itemH, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.42f * alpha), radius = 8.0f)
                    JelloNextPalette.drawText(
                        ctx, JelloNextPalette.FontRole.LABEL_LG, UiLocalization.displayName(v.name),
                        x + 8.0f, curY + 12.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                        alignX = -1, alignY = 0,
                    )
                    val modeNames = v.modes.map { it.tag }
                    val activeIdx = v.modes.indexOf(v.activeMode).coerceAtLeast(0)
                    val pillsBottom = renderGlidingCapsules(ctx, v, modeNames, activeIdx, x + 6.0f, curY + 23.0f, w - 12.0f, dt, alpha) { pickedIdx ->
                        val picked = v.modes[pickedIdx]
                        runCatching { v.setByString(picked.tag) }
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    }
                    val activeChildren = v.activeMode.inner.filter { it.isUiVisible() }
                    if (!collapsed && activeChildren.isNotEmpty()) {
                        renderValueList(ctx, "$groupKey/${v.activeMode.tag}", activeChildren, x + 6.0f, pillsBottom + 5.0f, w - 12.0f, vx, vy, dt, alpha)
                    }
                }

                is ValueGroup -> {
                    val collapsed = groupKey in collapsedGroups
                    UiDraw.fillBox(ctx, x, curY, w, itemH, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.36f * alpha), radius = 8.0f)
                    val chev = JelloNextPalette.approach(chevronAnims[groupKey] ?: (if (!collapsed) 1f else 0f), if (!collapsed) 1f else 0f, 14f, dt)
                    chevronAnims[groupKey] = chev
                    drawChevron(ctx, x + 10.0f, curY + 12.0f, chev, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.78f * alpha))
                    JelloNextPalette.drawText(
                        ctx, JelloNextPalette.FontRole.LABEL_LG, UiLocalization.displayName(v.name),
                        x + 20.0f, curY + 12.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.90f * alpha),
                        alignX = -1, alignY = 0,
                    )
                    contentHits.add(HitRegion(x, curY, w, 24f, 0) { _, _, _ ->
                        playClick()
                        if (!collapsedGroups.add(groupKey)) collapsedGroups.remove(groupKey)
                    })
                    val children = v.inner.filter { it.isUiVisible() }
                    if (!collapsed && children.isNotEmpty()) {
                        renderValueList(ctx, groupKey, children, x + 6.0f, curY + 29.0f, w - 12.0f, vx, vy, dt, alpha)
                    }
                }

                else -> renderLeafSetting(ctx, groupKey, v, x, curY, w, itemH, vx, vy, dt, alpha)
            }

            curY += itemH + 5.0f
        }
        return curY - startY
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderLeafSetting(
        ctx: GuiGraphicsExtractor,
        key: String,
        v: Value<*>,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        vx: Float,
        vy: Float,
        dt: Float,
        alpha: Float,
    ) {
        val label = UiLocalization.displayName(v.name)
        when (v.valueType) {
            ValueType.BOOLEAN -> {
                val bv = v as? Value<Boolean>
                val cur = (bv?.get() as? Boolean) ?: false
                val p = JelloNextPalette.approach(toggleAnims[key] ?: (if (cur) 1f else 0f), if (cur) 1f else 0f, 15f, dt)
                toggleAnims[key] = p
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, JelloNextPalette.ellipsize(JelloNextPalette.FontRole.BODY_MD, label, w - 52f),
                    x + 2f, y + h * 0.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                ctx.pose().withPush {
                    translate(x + w - 40.0f, y + (h - 19.0f) * 0.5f)
                    scale(0.86f, 0.86f)
                    JelloNextPalette.drawGlassToggle(ctx, 0f, 0f, p, alpha)
                }
                if (bv != null) {
                    contentHits.add(HitRegion(x, y, w, h, 0) { _, _, _ ->
                        playClick()
                        val nowVal = (bv.get() as? Boolean) ?: false
                        bv.set(!nowVal)
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    })
                }
            }

            ValueType.FLOAT, ValueType.INT -> {
                val (cur, minV, maxV) = sliderTriple(v)
                val ratio = ((cur - minV) / max(1e-5f, maxV - minV)).coerceIn(0f, 1f)
                val numFocused = focusedNumberValue === v
                val valStr = if (numFocused) {
                    numberInputBuf + (if ((System.currentTimeMillis() / 500L) % 2L == 0L) "|" else "")
                } else if (v.valueType == ValueType.INT) {
                    cur.roundToInt().toString()
                } else {
                    String.format(Locale.ROOT, "%.2f", cur)
                }

                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, JelloNextPalette.ellipsize(JelloNextPalette.FontRole.BODY_MD, label, w - 56f),
                    x + 2f, y + 9.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                val vwMeasure = JelloNextPalette.measureText(JelloNextPalette.FontRole.MONO_SM, valStr) + 10f
                if (numFocused) {
                    UiDraw.fillBox(ctx, x + w - vwMeasure, y + 1.5f, vwMeasure, 15f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.85f * alpha), radius = 4.5f)
                }
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.MONO_SM, valStr,
                    x + w - 2f, y + 9.0f, JelloNextPalette.rgba(JelloNextPalette.primary(), 0.95f * alpha),
                    alignX = 1, alignY = 0,
                )
                contentHits.add(HitRegion(x + w - max(36f, vwMeasure), y, max(36f, vwMeasure), 17f, 0) { _, _, _ ->
                    commitNumberInput()
                    focusedNumberValue = v
                    numberInputBuf = if (v.valueType == ValueType.INT) cur.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", cur)
                    searchFocused = false
                })

                val trackX = x + 4.0f
                val trackW = w - 8.0f
                val trackTop = y + 17.0f
                val hovered = (vx >= trackX - 6f && vx <= trackX + trackW + 6f && vy >= trackTop && vy <= trackTop + 18f) || activeSlider?.value === v
                val hovAnim = JelloNextPalette.approach(sliderHoverAnims[v] ?: 0f, if (hovered) 1f else 0f, 14f, dt)
                sliderHoverAnims[v] = hovAnim
                val pluck = sliderPluckAnims[v] ?: 0f

                JelloNextPalette.drawFluentSlider(ctx, trackX, trackTop, trackW, ratio, hovAnim, pluck, alpha)
                contentHits.add(HitRegion(trackX - 6f, trackTop - 2f, trackW + 12f, 20f, 0) { _, cx, _ ->
                    activeSlider = ActiveSliderDrag(v, trackX, trackW, false)
                    applySingleSlider(v, trackX, trackW, cx)
                })
            }

            ValueType.FLOAT_RANGE, ValueType.INT_RANGE -> {
                val (curStart, curEnd, minV, maxV) = rangeQuad(v)
                val r0 = ((curStart - minV) / max(1e-5f, maxV - minV)).coerceIn(0f, 1f)
                val r1 = ((curEnd - minV) / max(1e-5f, maxV - minV)).coerceIn(0f, 1f)
                val valStr = if (v.valueType == ValueType.INT_RANGE) {
                    "${curStart.roundToInt()} .. ${curEnd.roundToInt()}"
                } else {
                    String.format(Locale.ROOT, "%.2f .. %.2f", curStart, curEnd)
                }

                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, label,
                    x + 2f, y + 9.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.MONO_SM, valStr,
                    x + w - 2f, y + 9.0f, JelloNextPalette.rgba(JelloNextPalette.primary(), 0.92f * alpha),
                    alignX = 1, alignY = 0,
                )
                val trackX = x + 4.0f
                val trackW = w - 8.0f
                val pluck = sliderPluckAnims[v] ?: 0f
                JelloNextPalette.drawFluentSlider(ctx, trackX, y + 17.0f, trackW, r0, 0f, pluck, alpha)
                JelloNextPalette.drawFluentSlider(ctx, trackX, y + 33.0f, trackW, r1, 0f, pluck, alpha)
                contentHits.add(HitRegion(trackX - 6f, y + 16f, trackW + 12f, 16f, 0) { _, cx, _ ->
                    activeSlider = ActiveSliderDrag(v, trackX, trackW, rangeEndHandle = false)
                    applyRangeSlider(v, trackX, trackW, cx, endHandle = false)
                })
                contentHits.add(HitRegion(trackX - 6f, y + 32f, trackW + 12f, 18f, 0) { _, cx, _ ->
                    activeSlider = ActiveSliderDrag(v, trackX, trackW, rangeEndHandle = true)
                    applyRangeSlider(v, trackX, trackW, cx, endHandle = true)
                })
            }

            ValueType.CHOOSE -> {
                val cv = v as? ChoiceListValue<*> ?: return
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, label,
                    x + 2f, y + 9.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                val choiceList = cv.choices.toList()
                val tags = choiceList.map { it.tag }
                val activeIdx = choiceList.indexOfFirst { it == cv.get() }.coerceAtLeast(0)
                renderGlidingCapsules(ctx, cv, tags, activeIdx, x, y + 19.0f, w, dt, alpha) { pickedIdx ->
                    val picked = choiceList[pickedIdx]
                    runCatching { cv.setByString(picked.tag) }
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
            }

            ValueType.MULTI_CHOOSE -> {
                val mv = v as? MultiChoiceListValue<Tagged> ?: return
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, label,
                    x + 2f, y + 9.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                var px = x
                var py = y + 19.0f
                val activeSet = mv.get()
                for (choice in mv.choices) {
                    val pw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, choice.tag) + 14.0f
                    if (px > x && px + pw > x + w) {
                        px = x
                        py += 24.0f
                    }
                    val on = choice in activeSet
                    UiDraw.fillBox(ctx, px, py, pw, 20.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.76f * alpha), radius = 10.0f)
                    if (on) {
                        JelloNextPalette.drawSmokePill(ctx, px, py, pw, 20.0f, 10.0f, JelloNextPalette.primary(), 0.90f * alpha, py * 0.02f, textSafe = true)
                    }
                    JelloNextPalette.drawText(
                        ctx, JelloNextPalette.FontRole.LABEL_SM, choice.tag,
                        px + pw * 0.5f, py + 10.0f,
                        JelloNextPalette.rgba(if (on) 0xFFFFFF else JelloNextPalette.ON_SURFACE_VARIANT, 0.92f * alpha),
                        alignX = 0, alignY = 0,
                    )
                    val hitX = px
                    val hitY = py
                    contentHits.add(HitRegion(hitX, hitY, pw, 20.0f, 0) { _, _, _ ->
                        playClick()
                        mv.toggle(choice)
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    })
                    px += pw + 4.0f
                }
            }

            ValueType.COLOR -> {
                val cv = v as? Value<Color4b> ?: return
                val c4 = (cv.get() as? Color4b) ?: return
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, label,
                    x + 2f, y + h * 0.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                val hex = String.format(Locale.ROOT, "#%02X%02X%02X", c4.r, c4.g, c4.b)
                val pillW = JelloNextPalette.measureText(JelloNextPalette.FontRole.MONO_SM, hex) + 28.0f
                val pillX = x + w - pillW
                val pillY = y + (h - 21.0f) * 0.5f
                UiDraw.fillBox(ctx, pillX, pillY, pillW, 21.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.82f * alpha), radius = 10.5f)
                UiDraw.fillBox(ctx, pillX + 4.5f, pillY + 4.5f, 12.0f, 12.0f, c4.argb, radius = 6.0f)
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.MONO_SM, hex,
                    pillX + 20.0f, pillY + 10.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.90f * alpha),
                    alignX = -1, alignY = 0,
                )
                contentHits.add(HitRegion(pillX, pillY, pillW, 21.0f, 0) { _, _, _ ->
                    playClick()
                    colorPopover = if (colorPopover?.value === cv) null else ColorPopoverState(cv, pillX, pillY + 24.0f)
                })
            }

            ValueType.TEXT -> {
                // Supports both `Value<String>` and `Value<Regex>` (both share `ValueType.TEXT`) without ClassCastException!
                val focused = focusedTextValue === v
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, JelloNextPalette.ellipsize(JelloNextPalette.FontRole.BODY_MD, label, w * 0.42f),
                    x + 2f, y + h * 0.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                val boxW = w * 0.54f
                val boxX = x + w - boxW
                val boxY = y + (h - 21.0f) * 0.5f
                UiDraw.fillBox(ctx, boxX, boxY, boxW, 21.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.84f * alpha), radius = 6.5f)
                if (focused) {
                    JelloNextPalette.strokeBox(ctx, boxX, boxY, boxW, 21.0f, 1.0f, JelloNextPalette.rgba(JelloNextPalette.primary(), 0.72f * alpha), radius = 6.5f)
                }
                val baseVal = if (focused) focusedTextBuf else readTextValue(v)
                val composedTv = if (focused && preeditText.isNotEmpty()) baseVal + preeditText else baseVal
                val txt = composedTv + (if (focused && (System.currentTimeMillis() / 500L) % 2L == 0L) "|" else "")
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, JelloNextPalette.ellipsize(JelloNextPalette.FontRole.BODY_MD, txt, boxW - 12f),
                    boxX + 6.0f, boxY + 10.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                contentHits.add(HitRegion(boxX, boxY, boxW, 21.0f, 0) { _, _, _ ->
                    commitNumberInput()
                    focusedTextValue = v
                    focusedTextBuf = readTextValue(v)
                    searchFocused = false
                    preeditText = ""
                    syncTextInputFocus()
                })
            }

            ValueType.BIND -> {
                val bv = v as? BindValue ?: return
                val listening = listeningBindValue === bv
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, label,
                    x + 2f, y + h * 0.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                val bk = bv.get().boundKey
                val txt = if (listening) "Press key..." else if (bk == InputConstants.UNKNOWN) "NONE" else bk.displayName.string.uppercase(Locale.ROOT).take(8)
                val pw = max(44.0f, JelloNextPalette.measureText(JelloNextPalette.FontRole.MONO_SM, txt) + 14.0f)
                val px = x + w - pw
                val py = y + (h - 20.0f) * 0.5f
                UiDraw.fillBox(ctx, px, py, pw, 20.0f, JelloNextPalette.rgba(if (listening) JelloNextPalette.primary() else JelloNextPalette.surfaceLowest(), 0.84f * alpha), radius = 6.5f)
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.MONO_SM, txt,
                    px + pw * 0.5f, py + 10.0f,
                    JelloNextPalette.rgba(if (listening) JelloNextPalette.onPrimary() else JelloNextPalette.ON_SURFACE_VARIANT, 0.94f * alpha),
                    alignX = 0, alignY = 0,
                )
                contentHits.add(HitRegion(px, py, pw, 20.0f, 0) { _, _, _ ->
                    playClick()
                    listeningBindValue = if (listening) null else bv
                    listeningBindModule = null
                })
            }

            ValueType.FILE -> {
                val fv = v as? FileValue ?: return
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, JelloNextPalette.ellipsize(JelloNextPalette.FontRole.BODY_MD, label, w * 0.40f),
                    x + 2f, y + h * 0.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = -1, alignY = 0,
                )
                val raw = fv.get().path
                val empty = raw.isBlank() || fv.absoluteFile == ConfigSystem.rootFolder
                val fileLabel = if (empty) "Choose..." else fv.absoluteFile.name.take(14)
                val resetW = 38.0f
                val resetX = x + w - resetW
                val pickW = min(104.0f, w * 0.42f)
                val pickX = resetX - pickW - 4.0f
                val py = y + (h - 20.0f) * 0.5f
                UiDraw.fillBox(ctx, pickX, py, pickW, 20.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.84f * alpha), radius = 6.5f)
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.LABEL_SM, JelloNextPalette.ellipsize(JelloNextPalette.FontRole.LABEL_SM, fileLabel, pickW - 10f),
                    pickX + pickW * 0.5f, py + 10.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.90f * alpha),
                    alignX = 0, alignY = 0,
                )
                UiDraw.fillBox(ctx, resetX, py, resetW, 20.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.68f * alpha), radius = 6.5f)
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.LABEL_SM, "Reset",
                    resetX + resetW * 0.5f, py + 10.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.82f * alpha),
                    alignX = 0, alignY = 0,
                )
                contentHits.add(HitRegion(pickX, py, pickW, 20.0f, 0) { _, _, _ ->
                    playClick()
                    fv.selectWithFallback()
                })
                contentHits.add(HitRegion(resetX, py, resetW, 20.0f, 0) { _, _, _ ->
                    playClick()
                    fv.restore()
                    ConfigSystem.store(ModuleManager.modulesConfig)
                })
            }

            else -> {
                JelloNextPalette.drawText(
                    ctx, JelloNextPalette.FontRole.BODY_MD, "$label: ${v.get()}",
                    x + 2f, y + h * 0.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.80f * alpha),
                    alignX = -1, alignY = 0,
                )
            }
        }
    }

    private fun renderGlidingCapsules(
        ctx: GuiGraphicsExtractor,
        ownerKey: Any,
        labels: List<String>,
        activeIdx: Int,
        x: Float,
        startY: Float,
        maxW: Float,
        dt: Float,
        alpha: Float,
        onSelect: (Int) -> Unit,
    ): Float {
        var px = x
        var py = startY
        val positions = ArrayList<FloatArray>(labels.size)
        for (lbl in labels) {
            val pw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, lbl) + 14.0f
            if (px > x && px + pw > x + maxW) {
                px = x
                py += 24.0f
            }
            UiDraw.fillBox(ctx, px, py, pw, 20.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.72f * alpha), radius = 10.0f)
            positions.add(floatArrayOf(px, py, pw))
            px += pw + 4.0f
        }

        if (activeIdx in positions.indices) {
            val target = positions[activeIdx]
            val anim = choiceGlideRects.getOrPut(ownerKey) { floatArrayOf(target[0], target[1], target[2]) }
            anim[0] = JelloNextPalette.approach(anim[0], target[0], 18.0f, dt)
            anim[1] = JelloNextPalette.approach(anim[1], target[1], 18.0f, dt)
            anim[2] = JelloNextPalette.approach(anim[2], target[2], 18.0f, dt)
            JelloNextPalette.drawSmokePill(ctx, anim[0], anim[1], anim[2], 20.0f, 10.0f, JelloNextPalette.primary(), 0.92f * alpha, anim[1] * 0.02f, textSafe = true)
            // Subtle guitar-string accent line along bottom of active capsule
            UiDraw.fillBox(ctx, anim[0] + 6f, anim[1] + 18.2f, max(4f, anim[2] - 12f), 1.2f, JelloNextPalette.rgba(0xFFFFFF, 0.55f * alpha), radius = 0.6f)
        }

        for (i in labels.indices) {
            val pos = positions[i]
            val selected = i == activeIdx
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_SM, labels[i],
                pos[0] + pos[2] * 0.5f, pos[1] + 10.0f,
                JelloNextPalette.rgba(if (selected) 0xFFFFFF else JelloNextPalette.ON_SURFACE_VARIANT, 0.94f * alpha),
                alignX = 0, alignY = 0,
            )
            val idx = i
            contentHits.add(HitRegion(pos[0], pos[1], pos[2], 20.0f, 0) { _, _, _ ->
                if (idx != activeIdx) {
                    playClick()
                    onSelect(idx)
                }
            })
        }
        return py + 20.0f
    }

    private fun drawChevron(ctx: GuiGraphicsExtractor, cx: Float, cy: Float, openProg: Float, argb: Int) {
        ctx.pose().withPush {
            translate(cx, cy)
            rotate(Math.toRadians((openProg * 180.0).toDouble()).toFloat())
            JelloNextPalette.drawVectorStroke(ctx, floatArrayOf(-3.5f, -1.5f, 0f, 2.0f, 3.5f, -1.5f), false, 1.35f, argb)
        }
    }

    // =========================================================================
    // Dedicated Theme & Config Tab (Morandi Swatch Grid + Quick Tools + Theme)
    // =========================================================================

    private fun renderConfigAndThemeTab(
        ctx: GuiGraphicsExtractor,
        bx: Float,
        startY: Float,
        bw: Float,
        vx: Float,
        vy: Float,
        dt: Float,
        alpha: Float,
    ): Float {
        val colGap = 12.0f
        val colW = (bw - colGap) * 0.5f

        // Left Column Card 1: 7-Palette Morandi Color Swatch Grid
        val palettes = ModuleJelloNextHud.PaletteChoice.entries
        val palRows = (palettes.size + 1) / 2
        val palCardH = 38.0f + palRows * 46.0f + 8.0f
        JelloNextPalette.drawAcrylicPanel(
            ctx, bx, startY, colW, palCardH, JelloNextPalette.RADIUS_CARD + 2f,
            JelloNextPalette.surfaceContainer(), 0.56f * alpha, 0.18f * alpha, useBlur = false, panelVisibility = alpha,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.TITLE_SM, "Morandi Color Palettes",
            bx + 14.0f, startY + 19.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.96f * alpha),
            alignX = -1, alignY = 0,
        )

        val tileGap = 8.0f
        val tileW = (colW - 24.0f - tileGap) * 0.5f
        for (i in palettes.indices) {
            val choice = palettes[i]
            val tokens = JelloNextPalette.previewTokensFor(choice.palette)
            val tx = bx + 12.0f + (i % 2) * (tileW + tileGap)
            val ty = startY + 36.0f + (i / 2) * 46.0f
            val selected = ModuleJelloNextHud.colorPalette == choice

            UiDraw.fillBox(ctx, tx, ty, tileW, 40.0f, JelloNextPalette.rgba(tokens.surface, 0.88f * alpha), radius = 8.5f)
            if (selected) {
                JelloNextPalette.strokeBox(ctx, tx, ty, tileW, 40.0f, 1.4f, JelloNextPalette.rgba(tokens.primary, 0.95f * alpha), radius = 8.5f)
            }
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_SM, choice.tag,
                tx + 8.0f, ty + 12.0f, JelloNextPalette.rgba(0xF2F4F8, 0.94f * alpha),
                alignX = -1, alignY = 0,
            )
            for (sIdx in 0 until min(6, tokens.presetSwatches.size)) {
                val dotRgb = tokens.presetSwatches[sIdx]
                UiDraw.fillBox(ctx, tx + 8.0f + sIdx * 13.5f, ty + 23.0f, 10.0f, 10.0f, JelloNextPalette.rgba(dotRgb, 0.96f * alpha), radius = 5.0f)
            }
            contentHits.add(HitRegion(tx, ty, tileW, 40.0f, 0) { _, _, _ ->
                playClick()
                ModuleJelloNextHud.colorPalette = choice
                ModuleJelloNextHud.syncThemeGlobals()
                ConfigSystem.store(ModuleManager.modulesConfig)
            })
        }

        // Left Column Card 2: Quick Tools (Lunar Emotes, JelloNext HUD, Global Settings, Wallpaper)
        val quickActions = listOf(
            Triple("Lunar Emotes (PlayerMotion)", "Open Radial Wheel") {
                mc.gui.setScreen(PlayerMotionScreen())
            },
            Triple("Jello-Next Dynamic HUD", if (ModuleJelloNextHud.enabled) "Active ✓" else "Disabled") {
                ModuleJelloNextHud.enabled = !ModuleJelloNextHud.enabled
                ConfigSystem.store(ModuleManager.modulesConfig)
            },
            Triple("HUD Layout & Global Settings", "Open Editor") {
                mc.gui.setScreen(TabbedClickGuiScreen(initialTab = 2))
            },
            Triple("Cycle Wallpaper & Reset HUD", JelloNextAssetManager.activePreset().displayName) {
                JelloNextAssetManager.cycleNextPreset()
                ModuleJelloNextHud.resetPositions()
            },
        )

        val toolsY = startY + palCardH + 12.0f
        val toolsCardH = 36.0f + quickActions.size * 29.0f + 5.0f
        JelloNextPalette.drawAcrylicPanel(
            ctx, bx, toolsY, colW, toolsCardH, JelloNextPalette.RADIUS_CARD + 2f,
            JelloNextPalette.surfaceContainer(), 0.56f * alpha, 0.18f * alpha, useBlur = false, panelVisibility = alpha,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.TITLE_SM, "Jello-Next Suite & Quick Tools",
            bx + 14.0f, toolsY + 19.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.96f * alpha),
            alignX = -1, alignY = 0,
        )

        var qy = toolsY + 36.0f
        for ((title, badge, action) in quickActions) {
            UiDraw.fillBox(ctx, bx + 12f, qy, colW - 24f, 26.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.72f * alpha), radius = 8.0f)
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.BODY_MD, title,
                bx + 20f, qy + 13.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                alignX = -1, alignY = 0,
            )
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_SM, badge,
                bx + colW - 20f, qy + 13.0f, JelloNextPalette.rgba(JelloNextPalette.primary(), 0.92f * alpha),
                alignX = 1, alignY = 0,
            )
            val hitY = qy
            contentHits.add(HitRegion(bx + 12f, hitY, colW - 24f, 26.0f, 0) { _, _, _ ->
                playClick()
                action()
            })
            qy += 29.0f
        }

        // Right Column: Live JelloNextHUD Theme & Material Settings Card
        val rx = bx + colW + colGap
        val themeValues = ModuleJelloNextHud.inner.filter {
            it.name != "Bind" && it.name != "Hidden" && it.isUiVisible()
        }
        val rightBodyH = measureValueListHeight("ThemeCfg", themeValues, colW - 24.0f)
        val rightCardH = 40.0f + rightBodyH + 14.0f
        JelloNextPalette.drawAcrylicPanel(
            ctx, rx, startY, colW, rightCardH, JelloNextPalette.RADIUS_CARD + 2f,
            JelloNextPalette.surfaceContainer(), 0.56f * alpha, 0.18f * alpha, useBlur = false, panelVisibility = alpha,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.TITLE_SM, "Visual Theme & HUD Material",
            rx + 14.0f, startY + 20.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.96f * alpha),
            alignX = -1, alignY = 0,
        )
        renderValueList(ctx, "ThemeCfg", themeValues, rx + 12.0f, startY + 38.0f, colW - 24.0f, vx, vy, dt, alpha)

        return max(palCardH + 12.0f + toolsCardH, rightCardH)
    }

    // =========================================================================
    // Floating 276x224 Win11 Acrylic Color Picker Popover
    // =========================================================================

    private fun renderColorPopover(ctx: GuiGraphicsExtractor, vx: Float, vy: Float, dt: Float, alpha: Float) {
        val pop = colorPopover ?: return
        pop.openAnim = JelloNextPalette.approach(pop.openAnim, 1.0f, 16.0f, dt)
        val a = pop.openAnim * alpha
        val pw = 276.0f
        val ph = 224.0f
        val px = pop.anchorX.coerceIn(shellX + 12f, shellX + SHELL_W - pw - 12f)
        val py = pop.anchorY.coerceIn(shellY + HEADER_H + 6f, shellY + SHELL_H - ph - 12f)

        JelloNextPalette.drawAcrylicPanel(
            ctx, px, py, pw, ph, JelloNextPalette.RADIUS_MD,
            JelloNextPalette.surfaceHigh(), 0.92f * a, shadowAlpha = 0.55f * a, useBlur = true, panelVisibility = a,
        )

        val c4 = pop.value.get()
        val hsb = Color.RGBtoHSB(c4.r, c4.g, c4.b, null)

        // Row 1: 6 Active Morandi Palette Swatches for 1-click harmonizing!
        val swatches = JelloNextPalette.presetSwatches()
        for (i in swatches.indices) {
            val sx = px + 14.0f + i * 24.0f
            val sy = py + 12.0f
            val rgb = swatches[i]
            UiDraw.fillBox(ctx, sx, sy, 18.0f, 18.0f, JelloNextPalette.rgba(rgb, a), radius = 9.0f)
            popoverHits.add(HitRegion(sx, sy, 18.0f, 18.0f, 0) { _, _, _ ->
                playClick()
                pop.value.set(Color4b((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, c4.a))
                ConfigSystem.store(ModuleManager.modulesConfig)
            })
        }

        // Close 'x' button on top-right of popover
        val closeX = px + pw - 22.0f
        val closeY = py + 14.0f
        UiDraw.drawLineSegment(ctx, closeX, closeY, closeX + 8f, closeY + 8f, 1.4f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.85f * a))
        UiDraw.drawLineSegment(ctx, closeX + 8f, closeY, closeX, closeY + 8f, 1.4f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.85f * a))
        popoverHits.add(HitRegion(closeX - 4f, closeY - 4f, 16f, 16f, 0) { _, _, _ ->
            colorPopover = null
        })

        // 2D Saturation-Brightness Square
        val svX = px + 14.0f
        val svY = py + 38.0f
        val svW = pw - 28.0f
        val svH = 112.0f
        UiDraw.drawSvPickerSquare(ctx, svX, svY, svW, svH, hsb[0])
        val knobX = svX + hsb[1] * svW
        val knobY = svY + (1.0f - hsb[2]) * svH
        UiDraw.fillBox(ctx, knobX - 5f, knobY - 5f, 10f, 10f, JelloNextPalette.rgba(0xFFFFFF, a), radius = 5f)
        JelloNextPalette.strokeBox(ctx, knobX - 5f, knobY - 5f, 10f, 10f, 1.2f, JelloNextPalette.rgba(0x000000, 0.7f * a), radius = 5f)
        popoverHits.add(HitRegion(svX, svY, svW, svH, 0) { _, cx, cy ->
            draggingColorMode = 0
            applyColorPopoverDrag(pop.value, svX, svY, svW, svH, cx, cy)
        })

        // Hue Bar
        val hueY = svY + svH + 10.0f
        UiDraw.drawHueBar(ctx, svX, hueY, svW, 10.0f)
        UiDraw.fillBox(ctx, svX + hsb[0] * svW - 2.5f, hueY - 2f, 5.0f, 14.0f, JelloNextPalette.rgba(0xFFFFFF, a), radius = 2.5f)
        popoverHits.add(HitRegion(svX, hueY - 3f, svW, 16.0f, 0) { _, cx, cy ->
            draggingColorMode = 1
            applyColorPopoverDrag(pop.value, svX, svY, svW, svH, cx, cy)
        })

        // Opacity Slider
        val alphaY = hueY + 18.0f
        val alphaRatio = (c4.a / 255.0f).coerceIn(0f, 1f)
        UiDraw.fillBox(ctx, svX, alphaY, svW, 8.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.85f * a), radius = 4.0f)
        JelloNextPalette.drawSmokePill(ctx, svX, alphaY, max(8f, svW * alphaRatio), 8.0f, 4.0f, (c4.r shl 16) or (c4.g shl 8) or c4.b, 0.95f * a, 0.19f)
        UiDraw.fillBox(ctx, svX + alphaRatio * svW - 3f, alphaY - 2f, 6.0f, 12.0f, JelloNextPalette.rgba(0xFFFFFF, a), radius = 3.0f)
        popoverHits.add(HitRegion(svX, alphaY - 3f, svW, 14.0f, 0) { _, cx, cy ->
            draggingColorMode = 2
            applyColorPopoverDrag(pop.value, svX, svY, svW, svH, cx, cy)
        })

        // Footer: Hex + Opacity Readout
        val footer = String.format(Locale.ROOT, "#%02X%02X%02X · %d%%", c4.r, c4.g, c4.b, (alphaRatio * 100f).roundToInt())
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.MONO_SM, footer,
            svX, py + ph - 12.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.90f * a),
            alignX = -1, alignY = 0,
        )

        // Swallow clicks anywhere inside popover so underlying cards don't trigger!
        popoverHits.add(HitRegion(px, py, pw, ph, -1) { _, _, _ -> })
    }

    private fun applyColorPopoverDrag(cv: Value<Color4b>, svX: Float, svY: Float, svW: Float, svH: Float, cx: Float, cy: Float) {
        val c4 = cv.get()
        val hsb = Color.RGBtoHSB(c4.r, c4.g, c4.b, null)
        var newA = c4.a
        when (draggingColorMode) {
            0 -> {
                hsb[1] = ((cx - svX) / svW).coerceIn(0f, 1f)
                hsb[2] = (1.0f - (cy - svY) / svH).coerceIn(0f, 1f)
            }
            1 -> hsb[0] = ((cx - svX) / svW).coerceIn(0f, 1f)
            2 -> newA = (((cx - svX) / svW).coerceIn(0f, 1f) * 255.0f).roundToInt().coerceIn(0, 255)
        }
        val rgb = Color.HSBtoRGB(hsb[0], hsb[1], hsb[2])
        cv.set(Color4b((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, newA))
        ConfigSystem.store(ModuleManager.modulesConfig)
    }

    // =========================================================================
    // Slider & Input Helpers
    // =========================================================================

    private fun readTextValue(v: Value<*>): String = when (val raw = v.get()) {
        is String -> raw
        is Regex -> raw.pattern
        null -> ""
        else -> raw.toString()
    }

    @Suppress("UNCHECKED_CAST")
    private fun writeTextValue(v: Value<*>, next: String) {
        focusedTextBuf = next
        runCatching {
            when (val cur = v.get()) {
                is String -> {
                    (v as Value<String>).set(next)
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
                is Regex -> {
                    val compiled = Regex(next, cur.options)
                    if (cur.pattern != compiled.pattern || cur.options != compiled.options) {
                        (v as Value<Regex>).set(compiled)
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    }
                }
                else -> {
                    v.setByString(next)
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
            }
        }
    }

    private fun dropLastCodePoint(s: String): String {
        if (s.isEmpty()) return ""
        return runCatching {
            val cp = s.codePointCount(0, s.length)
            if (cp <= 1) "" else s.substring(0, s.offsetByCodePoints(0, cp - 1))
        }.getOrElse { s.dropLast(1) }
    }

    private fun sliderTriple(v: Value<*>): Triple<Float, Float, Float> {
        val rv = v as? RangedValue<*> ?: return Triple(0f, 0f, 1f)
        val start = (rv.range.start as? Number)?.toFloat() ?: 0f
        val end = (rv.range.endInclusive as? Number)?.toFloat() ?: 1f
        val cur = (v.get() as? Number)?.toFloat() ?: start
        return Triple(cur, start, end)
    }

    private fun rangeQuad(v: Value<*>): FloatArray {
        val rv = v as? RangedValue<*> ?: return floatArrayOf(0f, 1f, 0f, 1f)
        val minV = (rv.range.start as? Number)?.toFloat() ?: 0f
        val maxV = (rv.range.endInclusive as? Number)?.toFloat() ?: 1f
        return when (val cur = v.get()) {
            is ClosedFloatingPointRange<*> -> floatArrayOf(
                (cur.start as? Number)?.toFloat() ?: minV,
                (cur.endInclusive as? Number)?.toFloat() ?: maxV,
                minV,
                maxV,
            )
            is IntRange -> floatArrayOf(cur.first.toFloat(), cur.last.toFloat(), minV, maxV)
            else -> floatArrayOf(minV, maxV, minV, maxV)
        }
    }

    private fun applySingleSlider(v: Value<*>, trackX: Float, trackW: Float, cx: Float) {
        val (_, minV, maxV) = sliderTriple(v)
        val t = ((cx - trackX) / max(1f, trackW)).coerceIn(0f, 1f)
        val raw = minV + t * (maxV - minV)
        val str = if (v.valueType == ValueType.INT) raw.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", raw)
        runCatching { v.setByString(str) }
        ConfigSystem.store(ModuleManager.modulesConfig)
    }

    private fun applyRangeSlider(v: Value<*>, trackX: Float, trackW: Float, cx: Float, endHandle: Boolean) {
        val q = rangeQuad(v)
        val t = ((cx - trackX) / max(1f, trackW)).coerceIn(0f, 1f)
        val raw = q[2] + t * (q[3] - q[2])
        val ns = if (!endHandle) min(raw, q[1]) else q[0]
        val ne = if (endHandle) max(raw, q[0]) else q[1]
        val str = if (v.valueType == ValueType.INT_RANGE) {
            "${ns.roundToInt()}..${ne.roundToInt()}"
        } else {
            String.format(Locale.ROOT, "%.2f..%.2f", ns, ne)
        }
        runCatching { v.setByString(str) }
        ConfigSystem.store(ModuleManager.modulesConfig)
    }

    private fun commitNumberInput() {
        val target = focusedNumberValue ?: return
        if (numberInputBuf.isNotBlank()) {
            runCatching { target.setByString(numberInputBuf.trim()) }
            ConfigSystem.store(ModuleManager.modulesConfig)
        }
        focusedNumberValue = null
        numberInputBuf = ""
    }

    // =========================================================================
    // Screen Input Overrides
    // =========================================================================

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        updateMetrics()
        val vx = toVirtualX(event.x())
        val vy = toVirtualY(event.y())
        val sdlBtn = event.button()
        // Normalize MC 26.3 SDL3 mouse button constants (LEFT=1, MIDDLE=2, RIGHT=3) to HitRegion convention (0=left, 1=right, 2=middle)
        val btn = when (sdlBtn) {
            InputConstants.MOUSE_BUTTON_LEFT -> 0
            InputConstants.MOUSE_BUTTON_RIGHT -> 1
            InputConstants.MOUSE_BUTTON_MIDDLE -> 2
            else -> -99
        }

        // Clear transient focus if clicking elsewhere
        searchFocused = false
        focusedTextValue = null
        focusedTextBuf = ""
        preeditText = ""
        if (focusedNumberValue != null) commitNumberInput()

        // 1. Popover hit regions first
        if (colorPopover != null) {
            var hitInside = false
            for (h in popoverHits) {
                if ((h.button == -1 || h.button == btn) && h.contains(vx, vy)) {
                    h.onClick(btn, vx, vy)
                    hitInside = true
                    break
                }
            }
            syncTextInputFocus()
            if (hitInside) return true
            colorPopover = null
            return true
        }

        // 2. Chrome (Rail + Header + Scrollbar)
        for (h in chromeHits) {
            if ((h.button == -1 || h.button == btn) && h.contains(vx, vy)) {
                h.onClick(btn, vx, vy)
                syncTextInputFocus()
                return true
            }
        }

        // 3. Scrollable Content Area (clipped to body bounds!)
        val bodyLeft = shellX + RAIL_W
        val bodyTop = shellY + HEADER_H
        if (vx >= bodyLeft && vx <= shellX + SHELL_W && vy >= bodyTop && vy <= shellY + SHELL_H) {
            for (h in contentHits) {
                if ((h.button == -1 || h.button == btn) && h.contains(vx, vy)) {
                    h.onClick(btn, vx, vy)
                    syncTextInputFocus()
                    return true
                }
            }
        }

        syncTextInputFocus()
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        updateMetrics()
        val vx = toVirtualX(event.x())
        val vy = toVirtualY(event.y())

        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            val pop = colorPopover
            if (pop != null && draggingColorMode >= 0) {
                val pw = 276.0f
                val ph = 224.0f
                val px = pop.anchorX.coerceIn(shellX + 12f, shellX + SHELL_W - pw - 12f)
                val py = pop.anchorY.coerceIn(shellY + HEADER_H + 6f, shellY + SHELL_H - ph - 12f)
                applyColorPopoverDrag(pop.value, px + 14f, py + 38f, pw - 28f, 112f, vx, vy)
                return true
            }

            val sl = activeSlider
            if (sl != null) {
                if (sl.value.valueType == ValueType.FLOAT_RANGE || sl.value.valueType == ValueType.INT_RANGE) {
                    applyRangeSlider(sl.value, sl.trackX, sl.trackW, vx, sl.rangeEndHandle)
                } else {
                    applySingleSlider(sl.value, sl.trackX, sl.trackW, vx)
                }
                return true
            }

            if (draggingScrollbar && maxScroll > 4f) {
                val trackY = shellY + HEADER_H + 14.0f
                val trackH = SHELL_H - HEADER_H - 28.0f
                val t = ((vy - trackY) / max(1f, trackH)).coerceIn(0f, 1f)
                scrollTarget = t * maxScroll
                return true
            }
        }

        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        activeSlider?.let { sl ->
            // Pluck the Les Paul guitar string on slider release!
            sliderPluckAnims[sl.value] = 1.0f
        }
        activeSlider = null
        draggingColorMode = -1
        draggingScrollbar = false
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (maxScroll > 2.0f && colorPopover == null) {
            scrollTarget = (scrollTarget - scrollY.toFloat() * 34.0f).coerceIn(0f, maxScroll)
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()

        if (listeningBindModule != null || listeningBindValue != null) {
            val bound = if (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_DELETE || key == InputConstants.KEY_BACKSPACE) {
                InputConstants.UNKNOWN
            } else {
                InputConstants.Type.KEYBOARD.getOrCreate(key)
            }
            listeningBindModule?.let { it.bindValue.set(it.bind.copy(boundKey = bound)) }
            listeningBindValue?.let { it.set(it.get().copy(boundKey = bound)) }
            ConfigSystem.store(ModuleManager.modulesConfig)
            listeningBindModule = null
            listeningBindValue = null
            return true
        }

        if (focusedNumberValue != null) {
            when (key) {
                InputConstants.KEY_BACKSPACE -> if (numberInputBuf.isNotEmpty()) numberInputBuf = numberInputBuf.dropLast(1)
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    commitNumberInput()
                    syncTextInputFocus()
                }
                InputConstants.KEY_ESCAPE -> {
                    focusedNumberValue = null
                    numberInputBuf = ""
                    syncTextInputFocus()
                }
            }
            return true
        }

        val tv = focusedTextValue
        if (tv != null) {
            when (key) {
                InputConstants.KEY_BACKSPACE -> {
                    if (preeditText.isEmpty() && focusedTextBuf.isNotEmpty()) {
                        writeTextValue(tv, dropLastCodePoint(focusedTextBuf))
                    }
                }
                InputConstants.KEY_V -> {
                    if (event.hasControlDown()) {
                        val clip = mc.keyboardHandler.clipboard.replace("\r", "").replace("\n", "")
                        if (clip.isNotEmpty()) {
                            writeTextValue(tv, focusedTextBuf + clip)
                        }
                    }
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER, InputConstants.KEY_ESCAPE -> {
                    focusedTextValue = null
                    focusedTextBuf = ""
                    preeditText = ""
                    syncTextInputFocus()
                }
            }
            return true
        }

        if (searchFocused) {
            when (key) {
                InputConstants.KEY_BACKSPACE -> {
                    if (preeditText.isEmpty() && searchQuery.isNotEmpty()) {
                        searchQuery = dropLastCodePoint(searchQuery)
                    }
                }
                InputConstants.KEY_V -> {
                    if (event.hasControlDown()) {
                        val clip = mc.keyboardHandler.clipboard.replace("\r", "").replace("\n", "")
                        if (clip.isNotEmpty()) {
                            searchQuery += clip
                            scrollTarget = 0f
                        }
                    }
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    searchFocused = false
                    preeditText = ""
                    syncTextInputFocus()
                }
                InputConstants.KEY_ESCAPE -> {
                    if (searchQuery.isNotEmpty() || preeditText.isNotEmpty()) {
                        searchQuery = ""
                        preeditText = ""
                    } else {
                        searchFocused = false
                        preeditText = ""
                        syncTextInputFocus()
                    }
                }
            }
            return true
        }

        if (key == InputConstants.KEY_ESCAPE && colorPopover != null) {
            colorPopover = null
            return true
        }

        return super.keyPressed(event)
    }

    override fun preeditUpdated(event: PreeditEvent?): Boolean {
        if (searchFocused || focusedTextValue != null) {
            preeditText = event?.fullText() ?: ""
            return true
        }
        return super.preeditUpdated(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val ch = event.codepointAsString()
        if (ch.isEmpty() || ch[0].code < 32 || ch[0].code == 127) {
            return super.charTyped(event)
        }

        if (focusedNumberValue != null) {
            if (ch.all { it.isDigit() || it == '.' || it == '-' }) {
                numberInputBuf += ch
            }
            return true
        }
        val tv = focusedTextValue
        if (tv != null) {
            preeditText = ""
            writeTextValue(tv, focusedTextBuf + ch)
            return true
        }
        if (searchFocused) {
            preeditText = ""
            searchQuery += ch
            scrollTarget = 0f
            return true
        }

        return super.charTyped(event)
    }

    private fun handleModuleToggle(mod: ClientModule, hasSettings: Boolean) {
        if (mod === ModuleClickGui) {
            if (hasSettings && !expandedModules.add(mod.name)) {
                expandedModules.remove(mod.name)
            }
            return
        }
        if (mod.disableActivation || mod.notActivatable) {
            mod.enabled = true
            mod.enabled = false
            return
        }
        mod.enabled = !mod.enabled
        ConfigSystem.store(ModuleManager.modulesConfig)
    }

    override fun onClose() {
        commitNumberInput()
        ModuleClickGui.closeClickGuiScreen()
    }

    private fun playClick() {
        runCatching {
            mc.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f))
        }
    }
}
