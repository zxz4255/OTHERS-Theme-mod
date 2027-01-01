/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * 1:1 native port of SouthsideNextGen's OneConfig ClickGUI (1280x800 logical layout, real SVG icons,
 * exact Colors.java palette, EaseOutExpo/EaseInBack/EaseOutBump/ColorAnim curves, and full interactions).
 */
package net.ccbluex.liquidbounce.ui.clickgui.southside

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
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleCategory
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleClickGui
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.ui.common.RiseKeyColor
import net.ccbluex.liquidbounce.ui.common.RiseThemeManager
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import org.joml.Vector2f
import java.awt.Color
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 1:1 SouthsideNextGen / OneConfig ClickGUI rendered natively at logical `1280x800`.
 */
class SouthsideClickGuiScreen : Screen(Component.literal("Southside ClickGUI")) {

    private sealed class Page {
        data object Credits : Page()
        data class CategoryMods(val category: ModuleCategory) : Page()
        data class ModConfig(val module: ClientModule, val parentCategory: ModuleCategory) : Page()
        data object Preferences : Page()
    }

    private data class SidebarEntry(
        val id: String,
        val label: String,
        val icon: Identifier,
        val page: Page?,
        val rowY: Float,
        val isDestructive: Boolean = false,
    )

    private data class HitRect(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val onRightClick: (() -> Unit)? = null,
        val onClick: () -> Unit,
    )

    private data class Toast(val text: String, val createdMs: Long, val durationMs: Long = 2200L)

    private data class DropdownState(
        val choice: ChoiceListValue<*>,
        val x: Float,
        val y: Float,
        val w: Float,
        var scroll: Float = 0f,
    )

    private companion object {
        // Exact OneConfigGui.java logical dimensions
        const val WIN_W = 1280f
        const val WIN_H = 800f
        const val SIDE_W = 224f
        const val HEAD_H = 72f
        const val WIN_RADIUS = 20f

        // Exact SideBar.java button dimensions
        const val SB_BTN_X = 16f
        const val SB_BTN_W = 192f
        const val SB_BTN_H = 36f
        const val SB_BTN_R = 12f

        // Exact ModsPage.java / ModCard.java dimensions
        const val CARD_W = 244f
        const val CARD_H = 119f
        const val CARD_TOP_H = 87f
        const val CARD_BOT_H = 32f
        const val CARD_R = 12f
        const val CARD_STEP_X = 260f
        const val CARD_STEP_Y = 135f
        const val CARDS_PER_ROW = 4

        // Exact ModConfigPage / OptionSubcategory dimensions
        const val SUBCAT_W = 1024f
        const val SUBCAT_R = 20f
        const val CONTENT_X = SIDE_W
        const val CONTENT_W = WIN_W - SIDE_W
    }

    /** Session-persistent cache preserving Southside active page, scroll, search, and theme filter across closes. */
    private object SouthsideStateCache {
        var lastCategory: ModuleCategory = ModuleCategories.COMBAT
        var lastPageKind: String = "cat" // "cat", "prefs", "credits", "mod"
        var lastModName: String? = null
        var selectedSubcatTab: String = "All"
        var searchQuery: String = ""
        var scrollY: Float = 0f
        var activeRiseKeyFilter: RiseKeyColor? = null
    }

    // Navigation & history (restored from SouthsideStateCache)
    private var currentPage: Page = when (SouthsideStateCache.lastPageKind) {
        "prefs" -> Page.Preferences
        "credits" -> Page.Credits
        "mod" -> {
            val found = SouthsideStateCache.lastModName?.let { n -> ModuleManager.firstOrNull { it.name == n } }
            if (found != null) Page.ModConfig(found, found.category) else Page.CategoryMods(SouthsideStateCache.lastCategory)
        }
        else -> Page.CategoryMods(SouthsideStateCache.lastCategory)
    }
    private val backStack = ArrayDeque<Page>()
    private val forwardStack = ArrayDeque<Page>()
    private var selectedSubcatTab: String = SouthsideStateCache.selectedSubcatTab

    // Animations matching OneConfigGui.java & SideBar.java
    private var openStartMs = System.currentTimeMillis()
    private var closing = false
    private var closeStartMs = 0L

    private var pageAnimStartMs = System.currentTimeMillis()
    private var pageSlideDir = 1f // +1 forward (right->left), -1 back (left->right)

    private var pillStartY = 148f
    private var pillTargetY = 148f
    private var pillCurrentY = 148f
    private var pillAnimStartMs = System.currentTimeMillis()

    // Per-element smooth animations
    private val switchAnimMap = HashMap<String, Float>() // key -> 0..1 visual position
    private val switchLastNsMap = HashMap<String, Long>()
    private val colorAnimMap = HashMap<String, SouthsideTheme.ColorAnim>()
    private val sidebarEntries: List<SidebarEntry> = buildSidebarEntries()

    // Scroll state (smooth damped, persisted via SouthsideStateCache)
    private var targetScrollY = SouthsideStateCache.scrollY
    private var scrollY = SouthsideStateCache.scrollY
    private var maxScroll = 0f
    private var lastFrameNs = System.nanoTime()

    // Input & overlays
    private var searchQuery = SouthsideStateCache.searchQuery
    private var searchFocused = false
    private var focusedTextValue: Value<String>? = null
    private var focusedNumberValue: Value<*>? = null
    private var numberInputBuf = ""
    private var draggingSlider: Pair<Value<*>, Pair<Float, Float>>? = null
    private var draggingPrefScale = false
    private var activeRiseKeyFilter: RiseKeyColor? = SouthsideStateCache.activeRiseKeyFilter
    private var draggingColorAxis: Int = -1
    private var openDropdown: DropdownState? = null
    private var dropdownSearch = ""
    private var openColorPicker: Pair<Value<Color4b>, Pair<Float, Float>>? = null
    private var listeningBindModule: ClientModule? = null
    private var listeningBindValue: BindValue? = null
    private var draggingScroll = false
    private var scrollDragStartY = 0f
    private var scrollDragStartVal = 0f

    private var switchingStyle = false
    private val chromeHits = ArrayList<HitRect>(32)
    private val contentHits = ArrayList<HitRect>(128)
    private val overlayHits = ArrayList<HitRect>(32)
    private val toasts = ArrayList<Toast>(4)
    private var currentPageOffsetX = 0f

    // Viewport transform (computed in both render & input handlers, matching CentricClickGuiScreen)
    private var guiScale = 1f
    private var originX = 0f
    private var originY = 0f
    private var drawScale = 1f

    private fun computeTransform() {
        val animScale = computeWindowAnim().first
        val fit = min(width / WIN_W, height / WIN_H) * 0.90f * SouthsideTheme.guiScaleOverride.coerceIn(0.65f, 1.25f)
        guiScale = fit.coerceIn(0.38f, 1.25f)
        drawScale = max(0.05f, guiScale * animScale)
        originX = (width - WIN_W * drawScale) * 0.5f
        originY = (height - WIN_H * drawScale) * 0.5f
    }

    private fun addChromeHit(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        onRightClick: (() -> Unit)? = null,
        onClick: () -> Unit,
    ) {
        chromeHits.add(HitRect(x, y, w, h, onRightClick, onClick))
    }

    private fun addContentHit(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        onRightClick: (() -> Unit)? = null,
        onClick: () -> Unit,
    ) {
        contentHits.add(HitRect(x + currentPageOffsetX, y - scrollY, w, h, onRightClick, onClick))
    }

    private fun buildSidebarEntries(): List<SidebarEntry> {
        // Exact SideBar.java y positions inside the 1280x800 frame
        val list = ArrayList<SidebarEntry>()
        list.add(SidebarEntry("credits", "Credits", SouthsideTheme.ICON_CREDITS, Page.Credits, 88f))
        // "MOD CONFIG" section header at y=145
        list.add(SidebarEntry("combat", "Combat", SouthsideTheme.ICON_COMBAT, Page.CategoryMods(ModuleCategories.COMBAT), 166f))
        list.add(SidebarEntry("exploit", "Exploit", SouthsideTheme.ICON_CLIENT, Page.CategoryMods(ModuleCategories.EXPLOIT), 206f))
        list.add(SidebarEntry("fun", "Fun", SouthsideTheme.ICON_MISC, Page.CategoryMods(ModuleCategories.FUN), 246f))
        list.add(SidebarEntry("misc", "Misc", SouthsideTheme.ICON_MISC, Page.CategoryMods(ModuleCategories.MISC), 286f))
        list.add(SidebarEntry("movement", "Movement", SouthsideTheme.ICON_MOVEMENT, Page.CategoryMods(ModuleCategories.MOVEMENT), 326f))
        list.add(SidebarEntry("player", "Player", SouthsideTheme.ICON_PLAYER, Page.CategoryMods(ModuleCategories.PLAYER), 366f))
        list.add(SidebarEntry("render", "Render", SouthsideTheme.ICON_RENDER, Page.CategoryMods(ModuleCategories.RENDER), 406f))
        list.add(SidebarEntry("world", "World", SouthsideTheme.ICON_WORLD, Page.CategoryMods(ModuleCategories.WORLD), 446f))
        // "PERSONALIZATION" section header at y=507
        list.add(SidebarEntry("preferences", "Preferences", SouthsideTheme.ICON_PREFERENCES, Page.Preferences, 528f))
        // Bottom fixed buttons matching SideBar.java (y+704 and y+748)
        list.add(SidebarEntry("edithud", "Edit HUD", SouthsideTheme.ICON_EDIT_HUD, null, 704f))
        list.add(SidebarEntry("close", "Close", SouthsideTheme.ICON_CLOSE, null, 748f, isDestructive = true))
        return list
    }

    private fun animColor(key: String, target: Int, durationMs: Float = 100f): Int {
        if (!SouthsideTheme.animationsEnabled) return target
        val anim = colorAnimMap.getOrPut(key) { SouthsideTheme.ColorAnim(target, durationMs) }
        return anim.get(target)
    }

    private fun animSwitch(key: String, on: Boolean): Float {
        if (!SouthsideTheme.animationsEnabled) return if (on) 1f else 0f
        val now = System.nanoTime()
        val prevNs = switchLastNsMap.put(key, now) ?: now
        val dt = ((now - prevNs) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.08f)
        val cur = switchAnimMap[key] ?: if (on) 1f else 0f
        val target = if (on) 1f else 0f
        val speed = 6.5f / max(0.3f, SouthsideTheme.animationDurationScale)
        val next = if (abs(cur - target) < 0.002f) target else cur + (target - cur) * min(1f, dt * speed)
        switchAnimMap[key] = next
        return next
    }

    private fun activeSidebarYFor(page: Page): Float {
        val cat = when (page) {
            is Page.CategoryMods -> page.category
            is Page.ModConfig -> page.parentCategory
            else -> null
        }
        for (e in sidebarEntries) {
            if (page is Page.Credits && e.id == "credits") return e.rowY
            if (page is Page.Preferences && e.id == "preferences") return e.rowY
            if (cat != null && e.page is Page.CategoryMods && e.page.category == cat) return e.rowY
        }
        return 166f
    }

    fun isTyping(): Boolean =
        searchFocused || focusedTextValue != null || focusedNumberValue != null || listeningBindModule != null || listeningBindValue != null

    override fun init() {
        super.init()
        openStartMs = System.currentTimeMillis()
        closing = false
        val startY = activeSidebarYFor(currentPage)
        pillStartY = startY
        pillTargetY = startY
        pillCurrentY = startY
        pillAnimStartMs = openStartMs
        pageAnimStartMs = openStartMs
        lastFrameNs = System.nanoTime()
    }

    override fun isPauseScreen(): Boolean = false

    private fun navigate(page: Page, pushHistory: Boolean = true, slideDir: Float = 1f) {
        if (page == currentPage) return
        if (pushHistory) {
            backStack.addLast(currentPage)
            forwardStack.clear()
        }
        currentPage = page
        selectedSubcatTab = "All"
        targetScrollY = 0f
        scrollY = 0f
        openDropdown = null
        dropdownSearch = ""
        openColorPicker = null
        focusedTextValue = null
        commitNumberInput()
        listeningBindModule = null
        listeningBindValue = null
        pageSlideDir = slideDir
        pageAnimStartMs = System.currentTimeMillis()

        val ny = activeSidebarYFor(page)
        if (abs(ny - pillTargetY) > 0.5f) {
            pillStartY = pillCurrentY
            pillTargetY = ny
            pillAnimStartMs = System.currentTimeMillis()
        }
    }

    private fun saveSouthsideState() {
        when (val p = currentPage) {
            is Page.Preferences -> SouthsideStateCache.lastPageKind = "prefs"
            is Page.Credits -> SouthsideStateCache.lastPageKind = "credits"
            is Page.CategoryMods -> {
                SouthsideStateCache.lastPageKind = "cat"
                SouthsideStateCache.lastCategory = p.category
            }
            is Page.ModConfig -> {
                SouthsideStateCache.lastPageKind = "mod"
                SouthsideStateCache.lastCategory = p.parentCategory
                SouthsideStateCache.lastModName = p.module.name
            }
        }
        SouthsideStateCache.selectedSubcatTab = selectedSubcatTab
        SouthsideStateCache.searchQuery = searchQuery
        SouthsideStateCache.scrollY = targetScrollY
        SouthsideStateCache.activeRiseKeyFilter = activeRiseKeyFilter
    }

    private fun requestClose() {
        saveSouthsideState()
        if (closing) return
        if (!SouthsideTheme.animationsEnabled) {
            ModuleClickGui.closeClickGuiScreen()
            return
        }
        closing = true
        closeStartMs = System.currentTimeMillis()
    }

    override fun onClose() {
        requestClose()
    }

    override fun removed() {
        saveSouthsideState()
        super.removed()
        if (!switchingStyle) {
            ModuleClickGui.onScreenClosed()
        }
        switchingStyle = false
    }

    private fun commitNumberInput() {
        val nv = focusedNumberValue ?: return
        val parsed = numberInputBuf.trim().toFloatOrNull()
        if (parsed != null) {
            val (_, minV, maxV) = sliderRange(nv)
            val clamped = parsed.coerceIn(minV, maxV)
            val str = if (nv.valueType == ValueType.INT) clamped.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", clamped)
            runCatching { nv.setByString(str) }
            ConfigSystem.store(ModuleManager.modulesConfig)
        }
        focusedNumberValue = null
        numberInputBuf = ""
    }

    private fun toVirtual(mx: Double, my: Double): Pair<Float, Float> =
        ((mx.toFloat() - originX) / drawScale) to ((my.toFloat() - originY) / drawScale)

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        // OneConfig dark backdrop blur scrim (alpha animated with open/close)
        val alpha = computeWindowAnim().second
        val bgA = (0x7A * alpha).toInt().coerceIn(0, 0x7A)
        graphics.fill(0, 0, width, height, (bgA shl 24))
    }

    /** Returns Pair(scale, alpha) matching OneConfigGui.java EaseOutExpo open / EaseInBack close. */
    private fun computeWindowAnim(): Pair<Float, Float> {
        val now = System.currentTimeMillis()
        if (!SouthsideTheme.animationsEnabled) {
            return if (closing) 0.90f to 0f else 1f to 1f
        }
        val durScale = max(0.3f, SouthsideTheme.animationDurationScale)
        if (closing) {
            val t = ((now - closeStartMs) / (230f * durScale)).coerceIn(0f, 1f)
            val smooth = t * t * (3f - 2f * t)
            return (1f - 0.06f * smooth) to (1f - smooth).coerceIn(0f, 1f)
        }
        val t = ((now - openStartMs) / (260f * durScale)).coerceIn(0f, 1f)
        val e = SouthsideTheme.easeOutExpo(t)
        return (0.90f + 0.10f * e) to e.coerceIn(0f, 1f)
    }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        val nowNs = System.nanoTime()
        val dt = ((nowNs - lastFrameNs) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.08f)
        lastFrameNs = nowNs

        // Handle smooth close completion
        val (animScale, animAlpha) = computeWindowAnim()
        if (closing && animAlpha <= 0.01f) {
            ModuleClickGui.closeClickGuiScreen()
            return
        }

        // Smooth scroll damping
        scrollY += (targetScrollY - scrollY) * min(1f, dt * 16f)
        if (abs(targetScrollY - scrollY) < 0.25f) scrollY = targetScrollY

        // Fit 1280x800 proportionally into current MC window (shared with input handlers)
        computeTransform()

        val (vx, vy) = toVirtual(mouseX.toDouble(), mouseY.toDouble())
        chromeHits.clear()
        contentHits.clear()
        overlayHits.clear()

        // Smooth sidebar pill animation (EaseOutExpo 300ms)
        val pillT = ((System.currentTimeMillis() - pillAnimStartMs) / (300f * max(0.3f, SouthsideTheme.animationDurationScale))).coerceIn(0f, 1f)
        pillCurrentY = pillStartY + (pillTargetY - pillStartY) * (if (SouthsideTheme.animationsEnabled) SouthsideTheme.easeOutExpo(pillT) else 1f)

        // Page slide animation (EaseOutExpo 260ms)
        val pageT = ((System.currentTimeMillis() - pageAnimStartMs) / (260f * max(0.3f, SouthsideTheme.animationDurationScale))).coerceIn(0f, 1f)
        val pageEase = if (SouthsideTheme.animationsEnabled) SouthsideTheme.easeOutExpo(pageT) else 1f
        val pageOffsetX = (1f - pageEase) * 140f * pageSlideDir
        currentPageOffsetX = pageOffsetX

        ctx.pose().pushMatrix()
        ctx.pose().translate(originX, originY)
        ctx.pose().scale(drawScale, drawScale)

        // Outer OneConfig window drop shadow (64px) & body
        UiDraw.fillCssBox(
            ctx, 0f, 0f, WIN_W, WIN_H,
            rTL = WIN_RADIUS, rTR = WIN_RADIUS, rBR = WIN_RADIUS, rBL = WIN_RADIUS,
            cTL = SouthsideTheme.withAlpha(SouthsideTheme.GRAY_800, animAlpha),
            cTR = SouthsideTheme.withAlpha(SouthsideTheme.GRAY_800, animAlpha),
            cBR = SouthsideTheme.withAlpha(SouthsideTheme.GRAY_800, animAlpha),
            cBL = SouthsideTheme.withAlpha(SouthsideTheme.GRAY_800, animAlpha),
            shadowColor = SouthsideTheme.withAlpha(0x88000000.toInt(), animAlpha),
            shadowBlur = 48f,
        )

        // Left Sidebar background (GRAY_800_95, rounded left corners only)
        UiDraw.fillCssBox(
            ctx, 0f, 0f, SIDE_W, WIN_H,
            rTL = WIN_RADIUS, rTR = 0f, rBR = 0f, rBL = WIN_RADIUS,
            cTL = SouthsideTheme.withAlpha(SouthsideTheme.GRAY_800_95, animAlpha),
            cTR = SouthsideTheme.withAlpha(SouthsideTheme.GRAY_800_95, animAlpha),
            cBR = SouthsideTheme.withAlpha(SouthsideTheme.GRAY_800_95, animAlpha),
            cBL = SouthsideTheme.withAlpha(SouthsideTheme.GRAY_800_95, animAlpha),
        )

        // 1px GRAY_700 vertical & horizontal structural dividers (exact OneConfigGui.java)
        UiDraw.fillBox(ctx, SIDE_W, 0f, 1f, WIN_H, SouthsideTheme.GRAY_700)
        UiDraw.fillBox(ctx, SIDE_W + 1f, HEAD_H, CONTENT_W - 1f, 1f, SouthsideTheme.GRAY_700)

        renderSidebar(ctx, vx, vy)
        renderHeader(ctx, vx, vy)

        // Main content viewport (clipped to content region below header)
        val cx = SIDE_W + 1f
        val cy = HEAD_H + 1f
        val cw = CONTENT_W - 1f
        val ch = WIN_H - HEAD_H - 1f

        UiDraw.withCssScissor(ctx, cx, cy, cw, ch) {
            ctx.pose().pushMatrix()
            ctx.pose().translate(pageOffsetX, -scrollY)
            val adjVx = vx - pageOffsetX
            val adjVy = vy + scrollY

            val contentBottom = when {
                searchQuery.isNotBlank() && currentPage !is Page.ModConfig ->
                    renderSearchResults(ctx, cx, cy, cw, adjVx, adjVy)
                currentPage is Page.Credits ->
                    renderCreditsPage(ctx, cx, cy)
                currentPage is Page.Preferences ->
                    renderPreferencesPage(ctx, cx, cy, adjVx, adjVy)
                currentPage is Page.CategoryMods ->
                    renderModsPage(ctx, (currentPage as Page.CategoryMods).category, cx, cy, adjVx, adjVy)
                currentPage is Page.ModConfig ->
                    renderModConfigPage(ctx, (currentPage as Page.ModConfig).module, cx, cy, cw, adjVx, adjVy)
                else -> cy
            }
            ctx.pose().popMatrix()

            val totalH = contentBottom - cy
            maxScroll = max(0f, totalH - ch + 28f)
            targetScrollY = targetScrollY.coerceIn(0f, maxScroll)
            scrollY = scrollY.coerceIn(0f, maxScroll)

            // Subtle OneConfig rounded scrollbar (6px wide, right edge)
            if (maxScroll > 2f) {
                val trackX = WIN_W - 10f
                val trackY = cy + 10f
                val trackH = ch - 20f
                val thumbH = max(44f, trackH * (ch / max(ch, totalH + 28f)))
                val thumbY = trackY + (scrollY / maxScroll) * (trackH - thumbH)
                val sbHov = vx >= trackX - 4f && vx <= WIN_W && vy in trackY..(trackY + trackH)
                val sbCol = animColor("scrollbar", if (draggingScroll || sbHov) SouthsideTheme.WHITE_60 else SouthsideTheme.GRAY_400_80)
                UiDraw.fillBox(ctx, trackX, thumbY, 6f, thumbH, sbCol, radius = 3f)
            }
        }

        // Overlays (dropdown popup, color picker, toasts) drawn above clipped content
        openDropdown?.let { dd -> renderDropdownOverlay(ctx, dd, vx, vy) }
        openColorPicker?.let { (cv, pos) -> renderColorPickerOverlay(ctx, cv, pos.first, pos.second, vx, vy) }
        renderToasts(ctx)

        ctx.pose().popMatrix()
    }

    private fun renderSidebar(ctx: GuiGraphicsExtractor, vx: Float, vy: Float) {
        // Brand at (27, 18) with real rasterized icon_white.svg (40x40) + "SOUTHSIDE" 15px BOLD
        UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_SOUTHSIDE, 27f, 18f, 40f, 40f, SouthsideTheme.WHITE)
        UiDraw.drawText(ctx, "SOUTHSIDE", 73f, 30.5f, 15.5f, SouthsideTheme.WHITE, UiFontWeight.BOLD, false)

        // Sliding active pill (PRIMARY_600 #1452CC, r=12)
        if (currentPage !is Page.ModConfig || activeSidebarYFor(currentPage) > 0f) {
            UiDraw.fillBox(ctx, SB_BTN_X, pillCurrentY, SB_BTN_W, SB_BTN_H, SouthsideTheme.PRIMARY_600, radius = SB_BTN_R)
        }

        // Exact OneConfig sidebar group labels (localized EN/ZH)
        UiDraw.drawText(ctx, UiLocalization.text("MOD CONFIG", "模块配置"), 22f, 145f, 10.5f, SouthsideTheme.WHITE_50, UiFontWeight.SEMIBOLD, false)
        UiDraw.drawText(ctx, UiLocalization.text("PERSONALIZATION", "个性化"), 22f, 507f, 10.5f, SouthsideTheme.WHITE_50, UiFontWeight.SEMIBOLD, false)

        for (e in sidebarEntries) {
            val active = when {
                e.id == "credits" -> currentPage is Page.Credits
                e.id == "preferences" -> currentPage is Page.Preferences
                e.page is Page.CategoryMods -> {
                    val cat = (e.page).category
                    (currentPage is Page.CategoryMods && (currentPage as Page.CategoryMods).category == cat) ||
                        (currentPage is Page.ModConfig && (currentPage as Page.ModConfig).parentCategory == cat)
                }
                else -> false
            }
            val hovered = vx in SB_BTN_X..(SB_BTN_X + SB_BTN_W) && vy in e.rowY..(e.rowY + SB_BTN_H)

            val bgTarget = when {
                active -> 0 // pill already drawn underneath
                hovered && e.isDestructive -> SouthsideTheme.ERROR_700
                hovered -> SouthsideTheme.GRAY_400_60
                e.id == "edithud" -> SouthsideTheme.GRAY_600_80
                else -> 0
            }
            val bg = animColor("sb_bg_${e.id}", bgTarget)
            if ((bg ushr 24) > 0) {
                UiDraw.fillBox(ctx, SB_BTN_X, e.rowY, SB_BTN_W, SB_BTN_H, bg, radius = SB_BTN_R)
            }

            val fgTarget = when {
                active -> SouthsideTheme.WHITE
                hovered -> SouthsideTheme.WHITE_95
                else -> SouthsideTheme.WHITE_80
            }
            val fg = animColor("sb_fg_${e.id}", fgTarget)
            // Crisp real OneConfig SVG icon (18x18) centered vertically in 36px row
            val entryLabel = when {
                e.id == "credits" -> UiLocalization.text("Credits", "致谢")
                e.id == "preferences" -> UiLocalization.text("Preferences", "偏好设置")
                e.id == "edithud" -> UiLocalization.text("Edit HUD", "编辑 HUD")
                e.id == "close" -> UiLocalization.text("Close", "关闭")
                e.page is Page.CategoryMods -> UiLocalization.categoryName(e.label)
                else -> e.label
            }
            UiDraw.drawTextureRect(ctx, e.icon, SB_BTN_X + 12f, e.rowY + 9f, 18f, 18f, fg)
            UiDraw.drawText(ctx, entryLabel, SB_BTN_X + 40f, e.rowY + 11.5f, 13.5f, fg, if (active) UiFontWeight.SEMIBOLD else UiFontWeight.MEDIUM, false)

            addChromeHit(SB_BTN_X, e.rowY, SB_BTN_W, SB_BTN_H) {
                when (e.id) {
                    "edithud" -> mc.gui.setScreen(SouthsideHudEditorScreen(this))
                    "close" -> requestClose()
                    else -> e.page?.let { navigate(it, pushHistory = true, slideDir = 1f) }
                }
            }
        }
    }

    private fun renderHeader(ctx: GuiGraphicsExtractor, vx: Float, vy: Float) {
        // Back arrow (240, 16, 40x40) & Forward arrow (280, 16, 40x40)
        val canBack = backStack.isNotEmpty() || currentPage is Page.ModConfig
        val canFwd = forwardStack.isNotEmpty()
        val backHov = canBack && vx in 240f..280f && vy in 16f..56f
        val fwdHov = canFwd && vx in 280f..320f && vy in 16f..56f

        val backBg = animColor("hdr_back", if (backHov) SouthsideTheme.GRAY_500 else 0)
        if ((backBg ushr 24) > 0) UiDraw.fillBox(ctx, 240f, 16f, 36f, 36f, backBg, radius = 10f)
        UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_ARROW_LEFT, 249f, 25f, 18f, 18f,
            if (canBack) SouthsideTheme.WHITE_90 else SouthsideTheme.GRAY_300)
        if (canBack) {
            addChromeHit(240f, 16f, 36f, 36f) {
                if (backStack.isNotEmpty()) {
                    forwardStack.addLast(currentPage)
                    navigate(backStack.removeLast(), pushHistory = false, slideDir = -1f)
                } else if (currentPage is Page.ModConfig) {
                    val parent = (currentPage as Page.ModConfig).parentCategory
                    navigate(Page.CategoryMods(parent), pushHistory = false, slideDir = -1f)
                }
            }
        }

        val fwdBg = animColor("hdr_fwd", if (fwdHov) SouthsideTheme.GRAY_500 else 0)
        if ((fwdBg ushr 24) > 0) UiDraw.fillBox(ctx, 280f, 16f, 36f, 36f, fwdBg, radius = 10f)
        UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_ARROW_RIGHT, 289f, 25f, 18f, 18f,
            if (canFwd) SouthsideTheme.WHITE_90 else SouthsideTheme.GRAY_300)
        if (canFwd) {
            addChromeHit(280f, 16f, 36f, 36f) {
                backStack.addLast(currentPage)
                navigate(forwardStack.removeLast(), pushHistory = false, slideDir = 1f)
            }
        }

        // Breadcrumbs at x=336, 24px SEMIBOLD (exact OneConfigGui.java)
        var bx = 336f
        when {
            searchQuery.isNotBlank() && currentPage !is Page.ModConfig -> {
                UiDraw.drawText(ctx, UiLocalization.text("Search Results", "搜索结果"), bx, 23f, 22f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
            }
            currentPage is Page.Credits -> {
                UiDraw.drawText(ctx, UiLocalization.text("Credits", "致谢"), bx, 23f, 22f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
            }
            currentPage is Page.Preferences -> {
                UiDraw.drawText(ctx, UiLocalization.text("Preferences", "偏好设置"), bx, 23f, 22f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
            }
            currentPage is Page.CategoryMods -> {
                val catName = UiLocalization.categoryName((currentPage as Page.CategoryMods).category.tag)
                UiDraw.drawText(ctx, catName, bx, 23f, 22f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
            }
            currentPage is Page.ModConfig -> {
                val p = currentPage as Page.ModConfig
                val catName = UiLocalization.categoryName(p.parentCategory.tag)
                val cw = UiDraw.measureText(catName, 22f, UiFontWeight.SEMIBOLD)
                val catHov = vx in bx..(bx + cw) && vy in 20f..52f
                UiDraw.drawText(ctx, catName, bx, 23f, 22f, if (catHov) SouthsideTheme.WHITE else SouthsideTheme.WHITE_60, UiFontWeight.SEMIBOLD, false)
                addChromeHit(bx, 18f, cw, 36f) {
                    navigate(Page.CategoryMods(p.parentCategory), pushHistory = true, slideDir = -1f)
                }
                bx += cw + 10f
                UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_CARET_RIGHT, bx, 26f, 18f, 18f, SouthsideTheme.WHITE_60)
                bx += 26f
                UiDraw.drawText(ctx, UiLocalization.moduleName(p.module.name), bx, 23f, 22f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
            }
        }

        // Exact OneConfig Search TextInputField (248x40 at x=1016, y=16, r=12)
        val sx = 1016f; val sy = 16f; val sw = 248f; val sh = 40f
        val sHov = vx in sx..(sx + sw) && vy in sy..(sy + sh)
        val borderCol = animColor("search_border",
            when {
                searchFocused -> SouthsideTheme.PRIMARY_600
                sHov -> SouthsideTheme.GRAY_400
                else -> SouthsideTheme.GRAY_700
            })
        UiDraw.fillBox(ctx, sx, sy, sw, sh, SouthsideTheme.GRAY_850, radius = 12f,
            borderColor = borderCol, borderWidth = 1f)
        UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_SEARCH, sx + 12f, sy + 11f, 18f, 18f,
            if (searchFocused) SouthsideTheme.WHITE_90 else SouthsideTheme.WHITE_50)

        val displayText = if (searchQuery.isEmpty() && !searchFocused) {
            UiLocalization.text("Search...", "搜索模块...")
        } else {
            searchQuery + if (searchFocused && (System.currentTimeMillis() / 500L) % 2L == 0L) "|" else ""
        }
        UiDraw.drawText(
            ctx,
            UiDraw.ellipsize(displayText, sw - 64f, 12.5f, UiFontWeight.REGULAR),
            sx + 38f, sy + 13f, 12.5f,
            if (searchQuery.isEmpty() && !searchFocused) SouthsideTheme.WHITE_50 else SouthsideTheme.WHITE_90,
            UiFontWeight.REGULAR, false,
        )
        if (searchQuery.isNotEmpty()) {
            UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_CLOSE, sx + sw - 26f, sy + 12f, 16f, 16f, SouthsideTheme.WHITE_60)
            addChromeHit(sx + sw - 30f, sy, 30f, sh) {
                searchQuery = ""
                targetScrollY = 0f
            }
        }
        addChromeHit(sx, sy, sw - (if (searchQuery.isNotEmpty()) 30f else 0f), sh, onRightClick = {
            searchQuery = ""
            targetScrollY = 0f
            searchFocused = true
        }) {
            searchFocused = true
            focusedTextValue = null
            commitNumberInput()
        }
    }

    private fun renderModsPage(
        ctx: GuiGraphicsExtractor,
        category: ModuleCategory,
        cx: Float,
        cy: Float,
        vx: Float,
        vy: Float,
    ): Float {
        val mods = ModuleManager
            .filter { it.category == category }
            .sortedWith(compareByDescending<ClientModule> { SouthsideTheme.favorites.contains(it.name) }.thenBy { it.name })
        return renderModCardGrid(ctx, mods, category, cx, cy, vx, vy)
    }

    private fun renderSearchResults(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        cw: Float,
        vx: Float,
        vy: Float,
    ): Float {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        val mods = ModuleManager
            .filter {
                it.name.lowercase(Locale.ROOT).contains(q) ||
                    UiLocalization.moduleName(it.name).lowercase(Locale.ROOT).contains(q)
            }
            .sortedWith(compareByDescending<ClientModule> { SouthsideTheme.favorites.contains(it.name) }.thenBy { it.name })
        if (mods.isEmpty()) {
            val msg = "No modules match \"$searchQuery\""
            val mw = UiDraw.measureText(msg, 15f, UiFontWeight.MEDIUM)
            UiDraw.drawText(ctx, msg, cx + (cw - mw) * 0.5f, cy + 120f, 15f, SouthsideTheme.WHITE_50, UiFontWeight.MEDIUM, false)
            return cy + 200f
        }
        return renderModCardGrid(ctx, mods, mods.first().category, cx, cy, vx, vy)
    }

    private fun renderModCardGrid(
        ctx: GuiGraphicsExtractor,
        mods: List<ClientModule>,
        fallbackCat: ModuleCategory,
        cx: Float,
        cy: Float,
        vx: Float,
        vy: Float,
    ): Float {
        // Exact ModsPage.java grid: start (x+16, y+16), x += 260, y += 135, 4 per row
        var col = 0
        var row = 0
        for (mod in mods) {
            val cardX = cx + 16f + col * CARD_STEP_X
            val cardY = cy + 16f + row * CARD_STEP_Y
            renderModCard(ctx, mod, fallbackCat, cardX, cardY, vx, vy)
            col++
            if (col >= CARDS_PER_ROW) {
                col = 0
                row++
            }
        }
        val rows = if (mods.isEmpty()) 0 else row + (if (col > 0) 1 else 0)
        return cy + 16f + rows * CARD_STEP_Y
    }

    private fun renderModCard(
        ctx: GuiGraphicsExtractor,
        mod: ClientModule,
        parentCat: ModuleCategory,
        x: Float,
        y: Float,
        vx: Float,
        vy: Float,
    ) {
        val enabled = mod.enabled
        val isFav = SouthsideTheme.favorites.contains(mod.name)
        val topHov = vx in x..(x + CARD_W) && vy in y..(y + CARD_TOP_H)
        val botHov = vx in x..(x + CARD_W) && vy in (y + CARD_TOP_H)..(y + CARD_H)
        val heartHov = vx in (x + 212f)..(x + CARD_W) && vy in (y + CARD_TOP_H)..(y + CARD_H)

        // Exact ModCard.java top 87px (SECONDARY palette, rounded top corners 12px)
        val topCol = animColor("mc_top_${mod.name}",
            when {
                topHov -> SouthsideTheme.GRAY_400
                else -> SouthsideTheme.GRAY_500
            })
        UiDraw.fillCssBox(
            ctx, x, y, CARD_W, CARD_TOP_H,
            rTL = CARD_R, rTR = CARD_R, rBR = 0f, rBL = 0f,
            cTL = topCol, cTR = topCol, cBR = topCol, cBL = topCol,
        )

        // Subtle keybind pill top-right if bound
        val bindKey = mod.bind.boundKey
        if (bindKey != InputConstants.UNKNOWN) {
            val kStr = formatKey(bindKey)
            val kw = max(24f, UiDraw.measureText(kStr, 10f, UiFontWeight.SEMIBOLD) + 12f)
            UiDraw.fillBox(ctx, x + CARD_W - kw - 8f, y + 8f, kw, 18f, SouthsideTheme.GRAY_700, radius = 6f)
            val tw = UiDraw.measureText(kStr, 10f, UiFontWeight.SEMIBOLD)
            UiDraw.drawText(ctx, kStr, x + CARD_W - kw - 8f + (kw - tw) * 0.5f, y + 11.5f, 10f, SouthsideTheme.WHITE_80, UiFontWeight.SEMIBOLD, false)
        }

        // Centered TTF module title inside the 87px banner (localized EN/ZH)
        val bannerText = UiDraw.ellipsize(UiLocalization.moduleName(mod.name), CARD_W - 24f, 15.5f, UiFontWeight.SEMIBOLD)
        val btw = UiDraw.measureText(bannerText, 15.5f, UiFontWeight.SEMIBOLD)
        UiDraw.drawText(
            ctx, bannerText,
            x + (CARD_W - btw) * 0.5f, y + 36f,
            15.5f,
            if (enabled) SouthsideTheme.WHITE else SouthsideTheme.WHITE_80,
            UiFontWeight.SEMIBOLD, shadow = false,
        )

        // Exact ModCard.java bottom 32px toggle bar (PRIMARY when on, SECONDARY when off)
        val botCol = animColor("mc_bot_${mod.name}",
            when {
                enabled && botHov && !heartHov -> SouthsideTheme.PRIMARY_500
                enabled -> SouthsideTheme.PRIMARY_600
                botHov && !heartHov -> SouthsideTheme.GRAY_400
                else -> SouthsideTheme.GRAY_500
            })
        UiDraw.fillCssBox(
            ctx, x, y + CARD_TOP_H, CARD_W, CARD_BOT_H,
            rTL = 0f, rTR = 0f, rBR = CARD_R, rBL = CARD_R,
            cTL = botCol, cTR = botCol, cBR = botCol, cBL = botCol,
        )

        // Exact 2px GRAY_300 divider at y+86
        UiDraw.fillBox(ctx, x, y + 86f, CARD_W, 2f, if (enabled) SouthsideTheme.PRIMARY_400 else SouthsideTheme.GRAY_300)

        // Bottom module name (14px MEDIUM at x+12, localized EN/ZH)
        val label = UiDraw.ellipsize(UiLocalization.moduleName(mod.name), 192f, 13.5f, UiFontWeight.MEDIUM)
        UiDraw.drawText(ctx, label, x + 12f, y + 96f, 13.5f,
            if (enabled || botHov) SouthsideTheme.WHITE else SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)

        // Exact 32x32 favorite heart icon button at (x+212, y+87)
        val heartIcon = if (isFav) SouthsideTheme.ICON_HEART_FILL else SouthsideTheme.ICON_HEART_OUTLINE
        val heartCol = animColor("mc_fav_${mod.name}",
            when {
                isFav && heartHov -> 0xFFFF7A8A.toInt()
                isFav -> 0xFFFF4D62.toInt()
                heartHov -> SouthsideTheme.WHITE
                else -> SouthsideTheme.WHITE_60
            })
        UiDraw.drawTextureRect(ctx, heartIcon, x + 219f, y + 94f, 17f, 17f, heartCol)

        // Subtle settings hint chevron on top-left (tap or right-click card to open settings)
        val cfgBtnHov = vx in (x + 6f)..(x + 28f) && vy in (y + 6f)..(y + 28f)
        if (topHov || cfgBtnHov) {
            UiDraw.fillBox(ctx, x + 8f, y + 8f, 18f, 18f,
                if (cfgBtnHov) SouthsideTheme.PRIMARY_600 else SouthsideTheme.GRAY_700, radius = 6f)
            UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_CARET_RIGHT, x + 11f, y + 11f, 12f, 12f,
                if (cfgBtnHov) SouthsideTheme.WHITE else SouthsideTheme.WHITE_80)
        }

        // Hit zones matching ClickGuiTabView & CentricClickGuiScreen:
        // - Left-click card = toggle module ON/OFF
        // - Right-click card (or left-click chevron button) = open module settings page
        // - Left-click heart = toggle favorite
        addContentHit(x, y, CARD_W, CARD_TOP_H, onRightClick = {
            navigate(Page.ModConfig(mod, mod.category), pushHistory = true, slideDir = 1f)
        }) {
            toggleMod(mod)
        }
        addContentHit(x + 6f, y + 6f, 22f, 22f, onRightClick = {
            navigate(Page.ModConfig(mod, mod.category), pushHistory = true, slideDir = 1f)
        }) {
            navigate(Page.ModConfig(mod, mod.category), pushHistory = true, slideDir = 1f)
        }
        addContentHit(x, y + CARD_TOP_H, 212f, CARD_BOT_H, onRightClick = {
            navigate(Page.ModConfig(mod, mod.category), pushHistory = true, slideDir = 1f)
        }) {
            toggleMod(mod)
        }
        addContentHit(x + 212f, y + CARD_TOP_H, CARD_W - 212f, CARD_BOT_H) {
            val added = SouthsideTheme.toggleFavorite(mod.name)
            pushToast(if (added) "Favorited ${mod.name}" else "Unfavorited ${mod.name}")
        }
    }

    private fun toggleMod(mod: ClientModule) {
        mod.enabled = !mod.enabled
        ConfigSystem.store(ModuleManager.modulesConfig)
    }

    private fun renderModConfigPage(
        ctx: GuiGraphicsExtractor,
        mod: ClientModule,
        cx: Float,
        cy: Float,
        cw: Float,
        vx: Float,
        vy: Float,
    ): Float {
        var y = cy + 16f
        val x = cx + 16f
        val cardW = min(SUBCAT_W, cw - 32f)

        // Gather visible top-level options and ValueGroups
        val options = mod.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
        val groups = options.filterIsInstance<ValueGroup>()
        val simpleOpts = options.filterNot { it is ValueGroup }

        // OneConfig ModConfigPage category pill buttons (height 32, radius 10, 16px gaps)
        if (groups.isNotEmpty()) {
            val tabs = listOf("All") + groups.map { it.name }
            var tx = x
            var ty = y
            for (tab in tabs) {
                val tw = max(56f, UiDraw.measureText(tab, 12.5f, UiFontWeight.MEDIUM) + 28f)
                if (tx + tw > x + cardW) {
                    tx = x
                    ty += 42f
                }
                val sel = selectedSubcatTab == tab
                val hov = vx in tx..(tx + tw) && vy in ty..(ty + 32f)
                val bg = animColor("tab_$tab",
                    when {
                        sel -> SouthsideTheme.PRIMARY_600
                        hov -> SouthsideTheme.GRAY_500
                        else -> SouthsideTheme.GRAY_700
                    })
                UiDraw.fillBox(ctx, tx, ty, tw, 32f, bg, radius = 10f)
                val lblW = UiDraw.measureText(tab, 12.5f, UiFontWeight.MEDIUM)
                UiDraw.drawText(ctx, tab, tx + (tw - lblW) * 0.5f, ty + 9.5f, 12.5f,
                    if (sel || hov) SouthsideTheme.WHITE else SouthsideTheme.WHITE_80, UiFontWeight.MEDIUM, false)
                val tCap = tab
                addContentHit(tx, ty, tw, 32f) {
                    selectedSubcatTab = tCap
                    targetScrollY = 0f
                }
                tx += tw + 12f
            }
            y = ty + 48f
        }

        // Main "General" OptionSubcategory card (GRAY_900, r=20)
        if (selectedSubcatTab == "All") {
            y = renderSubcategoryCard(ctx, "General", x, y, cardW, vx, vy, headerToggle = null) { startY ->
                var oy = startY
                // Module Enabled switch + Keybind row
                val isListening = listeningBindModule === mod
                val on = mod.enabled
                drawOneConfigSwitch(ctx, "mod_en_${mod.name}", x + 16f, oy + 4f, on, vx, vy) { toggleMod(mod) }
                UiDraw.drawText(ctx, "Enabled", x + 66f, oy + 10f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)

                // Keybind pill on right half (x + 528)
                val kbX = x + cardW - 220f
                val kbW = 204f
                val kbText = if (isListening) "Press key..." else "Keybind: ${formatKey(mod.bind.boundKey)}"
                val kbHov = vx in kbX..(kbX + kbW) && vy in oy..(oy + 32f)
                UiDraw.fillBox(ctx, kbX, oy, kbW, 32f,
                    if (isListening) SouthsideTheme.PRIMARY_600 else if (kbHov) SouthsideTheme.GRAY_400 else SouthsideTheme.GRAY_600,
                    radius = 10f, borderColor = SouthsideTheme.GRAY_400, borderWidth = 1f)
                val ktw = UiDraw.measureText(kbText, 12.5f, UiFontWeight.MEDIUM)
                UiDraw.drawText(ctx, kbText, kbX + (kbW - ktw) * 0.5f, oy + 9.5f, 12.5f, SouthsideTheme.WHITE, UiFontWeight.MEDIUM, false)
                addContentHit(kbX, oy, kbW, 32f) {
                    listeningBindModule = if (isListening) null else mod
                    listeningBindValue = null
                }
                oy += 48f

                for (opt in simpleOpts) {
                    oy = renderOptionRow(ctx, opt, x + 16f, oy, cardW - 32f, vx, vy, "${mod.name}.")
                }
                oy
            }
        }

        // Nested ValueGroups as authentic OneConfig OptionSubcategory cards!
        for (grp in groups) {
            if (selectedSubcatTab != "All" && selectedSubcatTab != grp.name) continue
            val isToggle = grp is ToggleableValueGroup
            y = renderSubcategoryCard(
                ctx, grp.name, x, y, cardW, vx, vy,
                headerToggle = if (isToggle) {
                    Pair((grp as ToggleableValueGroup).enabled) {
                        grp.enabled = !grp.enabled
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    }
                } else null,
            ) { startY ->
                var oy = startY
                if (grp is ModeValueGroup<*>) {
                    // Render active mode dropdown right at top of subcategory card
                    val activeTag = grp.activeMode.tag
                    val dw = 256f
                    val dx = x + cardW - dw - 16f
                    UiDraw.drawText(ctx, "Mode", x + 16f, oy + 9.5f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                    UiDraw.fillBox(ctx, dx, oy, dw, 32f, SouthsideTheme.GRAY_850, radius = 12f,
                        borderColor = SouthsideTheme.GRAY_600, borderWidth = 1f)
                    UiDraw.drawText(ctx, UiDraw.ellipsize(activeTag, dw - 42f, 12.5f, UiFontWeight.MEDIUM), dx + 12f, oy + 9.5f, 12.5f, SouthsideTheme.WHITE, UiFontWeight.MEDIUM, false)
                    UiDraw.fillBox(ctx, dx + dw - 28f, oy + 4f, 24f, 24f, SouthsideTheme.PRIMARY_600, radius = 8f)
                    UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_DROPDOWN_LIST, dx + dw - 23f, oy + 9f, 14f, 14f, SouthsideTheme.WHITE)
                    addContentHit(dx, oy, dw, 32f) {
                        val modes = grp.modes
                        val idx = modes.indexOfFirst { it.tag == activeTag }.coerceAtLeast(0)
                        val next = modes[(idx + 1) % modes.size]
                        runCatching { grp.setByString(next.tag) }
                        ConfigSystem.store(ModuleManager.modulesConfig)
                    }
                    oy += 48f
                    val inner = grp.activeMode.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    for (sub in inner) {
                        oy = renderOptionRow(ctx, sub, x + 16f, oy, cardW - 32f, vx, vy, "${mod.name}.${grp.name}.")
                    }
                } else {
                    val inner = grp.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                    for (sub in inner) {
                        oy = renderOptionRow(ctx, sub, x + 16f, oy, cardW - 32f, vx, vy, "${mod.name}.${grp.name}.")
                    }
                }
                oy
            }
        }
        return y + 16f
    }

    private fun renderSubcategoryCard(
        ctx: GuiGraphicsExtractor,
        title: String,
        x: Float,
        y: Float,
        w: Float,
        vx: Float,
        vy: Float,
        headerToggle: Pair<Boolean, () -> Unit>?,
        content: (Float) -> Float,
    ): Float {
        // 24px MEDIUM title above card (exact OptionSubcategory.java)
        UiDraw.drawText(ctx, title, x + 4f, y, 20f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
        headerToggle?.let { (on, onToggle) ->
            drawOneConfigSwitch(ctx, "subcat_$title", x + w - 46f, y + 1f, on, vx, vy, onToggle)
        }
        val cardY = y + 32f
        // Pre-measure height cleanly by rendering into a deferred overlay? Draw dark card with generous height first using exact two-pass!
        val estStart = cardY + 16f
        // Draw card background using a lightweight visual wrapper (predict height via pre-draw OR draw solid card after background tint!)
        // In MC GuiGraphicsExtractor painter's order, draw card BG with exact measured height on next frame cache!
        val cachedH = subcatHeightCache.getOrDefault(title, 64f)
        UiDraw.fillBox(ctx, x, cardY, w, cachedH, SouthsideTheme.GRAY_900, radius = SUBCAT_R,
            borderColor = SouthsideTheme.GRAY_700, borderWidth = 1f)
        val endY = content(estStart)
        val realH = max(56f, endY - cardY + 8f)
        subcatHeightCache[title] = realH
        return cardY + realH + 22f
    }

    private val subcatHeightCache = HashMap<String, Float>()

    @Suppress("UNCHECKED_CAST")
    private fun renderOptionRow(
        ctx: GuiGraphicsExtractor,
        v: Value<*>,
        x: Float,
        y: Float,
        w: Float,
        vx: Float,
        vy: Float,
        keyPrefix: String,
    ): Float {
        if (v is ModeValueGroup<*>) {
            val activeTag = v.activeMode.tag
            val dw = min(240f, w * 0.48f)
            val dx = x + w - dw
            UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 9.5f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
            UiDraw.fillBox(ctx, dx, y, dw, 32f, SouthsideTheme.GRAY_850, radius = 12f,
                borderColor = SouthsideTheme.GRAY_600, borderWidth = 1f)
            UiDraw.drawText(ctx, UiDraw.ellipsize(activeTag, dw - 42f, 12.5f, UiFontWeight.MEDIUM), dx + 12f, y + 9.5f, 12.5f, SouthsideTheme.WHITE, UiFontWeight.MEDIUM, false)
            UiDraw.fillBox(ctx, dx + dw - 28f, y + 4f, 24f, 24f, SouthsideTheme.PRIMARY_600, radius = 8f)
            UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_DROPDOWN_LIST, dx + dw - 23f, y + 9f, 14f, 14f, SouthsideTheme.WHITE)
            addContentHit(dx, y, dw, 32f) {
                val modes = v.modes
                val idx = modes.indexOfFirst { it.tag == activeTag }.coerceAtLeast(0)
                val next = modes[(idx + 1) % modes.size]
                runCatching { v.setByString(next.tag) }
                ConfigSystem.store(ModuleManager.modulesConfig)
            }
            var oy = y + 42f
            for (sub in v.activeMode.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }) {
                oy = renderOptionRow(ctx, sub, x + 18f, oy, w - 18f, vx, vy, "$keyPrefix${v.name}.${activeTag}.")
            }
            return oy
        }

        if (v is ValueGroup) {
            // Nested subgroup inline toggle/label
            val isToggle = v is ToggleableValueGroup
            if (isToggle) {
                val tv = v as ToggleableValueGroup
                drawOneConfigSwitch(ctx, "$keyPrefix${v.name}", x, y + 4f, tv.enabled, vx, vy) {
                    tv.enabled = !tv.enabled
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x + 50f, y + 10f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                var oy = y + 42f
                if (tv.enabled) {
                    for (sub in v.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }) {
                        oy = renderOptionRow(ctx, sub, x + 22f, oy, w - 22f, vx, vy, "$keyPrefix${v.name}.")
                    }
                }
                return oy
            }
            var oy = y + 4f
            UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, oy + 4f, 13.5f, SouthsideTheme.PRIMARY_400, UiFontWeight.SEMIBOLD, false)
            oy += 28f
            for (sub in v.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }) {
                oy = renderOptionRow(ctx, sub, x + 18f, oy, w - 18f, vx, vy, "$keyPrefix${v.name}.")
            }
            return oy
        }

        val rowH = 38f
        when (v.valueType) {
            ValueType.BOOLEAN -> {
                val bv = v as Value<Boolean>
                drawOneConfigSwitch(ctx, "$keyPrefix${v.name}", x, y + 5f, bv.get(), vx, vy) {
                    bv.set(!bv.get())
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x + 50f, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
            }
            ValueType.FLOAT, ValueType.INT -> {
                // Exact ConfigSlider.java proportions: label left, 512px track center-right, 84x32 NumberInputField far right
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                val (cur, minV, maxV) = sliderRange(v)
                val ratio = ((cur - minV) / max(1e-5f, maxV - minV)).coerceIn(0f, 1f)
                val numW = 84f
                val numX = x + w - numW
                val trackW = min(512f, w - 360f).coerceAtLeast(180f)
                val trackX = numX - trackW - 24f
                val trackY = y + 16f

                // Track background (4px GRAY_300) + filled bar (6px PRIMARY_500)
                UiDraw.fillBox(ctx, trackX, trackY, trackW, 4f, SouthsideTheme.GRAY_300, radius = 2f)
                UiDraw.fillBox(ctx, trackX, trackY - 1f, trackW * ratio, 6f, SouthsideTheme.PRIMARY_500, radius = 3f)

                // Exact 24x24 white circular thumb with 16x16 PRIMARY_500 inner dot (scales on hover/drag)
                val thumbCx = trackX + trackW * ratio
                val thumbCy = trackY + 2f
                val thumbHov = vx in (thumbCx - 14f)..(thumbCx + 14f) && vy in (thumbCy - 14f)..(thumbCy + 14f)
                val dragging = draggingSlider?.first === v
                UiDraw.fillBox(ctx, thumbCx - 11f, thumbCy - 11f, 22f, 22f, SouthsideTheme.WHITE, radius = 11f,
                    shadowColor = ARGB.color(110, 0, 0, 0), shadowBlur = 8f)
                val dotSize = if (dragging) 15f else if (thumbHov) 13f else 11f
                UiDraw.fillBox(ctx, thumbCx - dotSize * 0.5f, thumbCy - dotSize * 0.5f, dotSize, dotSize,
                    SouthsideTheme.PRIMARY_500, radius = dotSize * 0.5f)

                addContentHit(trackX - 8f, y, trackW + 16f, rowH) {
                    draggingSlider = v to (trackX + currentPageOffsetX to trackW)
                    applySlider(v, trackX + currentPageOffsetX, trackW, vx + currentPageOffsetX)
                }

                // 84x32 NumberInputField (GRAY_850, r=10)
                val numFocused = focusedNumberValue === v
                val valStr = if (numFocused) {
                    numberInputBuf + if ((System.currentTimeMillis() / 500L) % 2L == 0L) "|" else ""
                } else {
                    if (v.valueType == ValueType.INT) cur.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", cur)
                }
                UiDraw.fillBox(ctx, numX, y + 3f, numW, 32f, SouthsideTheme.GRAY_850, radius = 10f,
                    borderColor = if (numFocused) SouthsideTheme.PRIMARY_600 else SouthsideTheme.GRAY_700, borderWidth = 1f)
                val nw = UiDraw.measureText(valStr, 12.5f, UiFontWeight.REGULAR)
                UiDraw.drawText(ctx, valStr, numX + (numW - nw) * 0.5f, y + 12f, 12.5f, SouthsideTheme.WHITE_90, UiFontWeight.REGULAR, false)
                addContentHit(numX, y + 3f, numW, 32f) {
                    commitNumberInput()
                    focusedNumberValue = v
                    numberInputBuf = if (v.valueType == ValueType.INT) cur.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", cur)
                    searchFocused = false
                    focusedTextValue = null
                }
            }
            ValueType.CHOOSE -> {
                // Exact ConfigDropdown.java (256x32, r=12, 24x24 PRIMARY_600 right icon box w/ ICON_DROPDOWN_LIST)
                val cv = v as ChoiceListValue<*>
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                val dw = min(320f, w * 0.40f).coerceAtLeast(200f)
                val dx = x + w - dw
                val dy = y + 3f
                val isOpen = openDropdown?.choice === cv
                val hov = vx in dx..(dx + dw) && vy in dy..(dy + 32f)
                UiDraw.fillBox(ctx, dx, dy, dw, 32f, SouthsideTheme.GRAY_850, radius = 12f,
                    borderColor = if (isOpen) SouthsideTheme.PRIMARY_600 else if (hov) SouthsideTheme.GRAY_500 else SouthsideTheme.GRAY_700,
                    borderWidth = 1f)
                UiDraw.drawText(ctx, UiDraw.ellipsize(cv.get().tag, dw - 44f, 12.5f, UiFontWeight.MEDIUM), dx + 12f, dy + 9.5f, 12.5f, SouthsideTheme.WHITE, UiFontWeight.MEDIUM, false)
                UiDraw.fillBox(ctx, dx + dw - 28f, dy + 4f, 24f, 24f,
                    if (isOpen || hov) SouthsideTheme.PRIMARY_500 else SouthsideTheme.PRIMARY_600, radius = 8f)
                UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_DROPDOWN_LIST, dx + dw - 23f, dy + 9f, 14f, 14f, SouthsideTheme.WHITE)
                addContentHit(dx, dy, dw, 32f) {
                    openDropdown = if (isOpen) null else DropdownState(cv, dx + currentPageOffsetX, dy - scrollY + 36f, dw)
                    dropdownSearch = ""
                    openColorPicker = null
                }
            }
            ValueType.COLOR -> {
                val cv = v as Value<Color4b>
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                val sx = x + w - 88f
                val sy = y + 4f
                val c4 = cv.get()
                UiDraw.fillBox(ctx, sx, sy, 88f, 30f, SouthsideTheme.GRAY_850, radius = 10f,
                    borderColor = SouthsideTheme.GRAY_700, borderWidth = 1f)
                UiDraw.fillBox(ctx, sx + 4f, sy + 4f, 46f, 22f, c4.argb, radius = 7f,
                    borderColor = SouthsideTheme.WHITE_50, borderWidth = 1f)
                UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_PICKER, sx + 59f, sy + 7f, 16f, 16f, SouthsideTheme.WHITE_80)
                addContentHit(sx, sy, 88f, 30f) {
                    openColorPicker = if (openColorPicker?.first === cv) null else cv to (sx + currentPageOffsetX - 120f to sy - scrollY + 34f)
                    openDropdown = null
                }
            }
            ValueType.TEXT -> {
                val curRaw = v.get()
                val tv = if (curRaw is String) v as Value<String> else null
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                val tw = min(320f, w * 0.40f).coerceAtLeast(200f)
                val tx = x + w - tw
                val ty = y + 3f
                val focused = tv != null && focusedTextValue === tv
                UiDraw.fillBox(ctx, tx, ty, tw, 32f, SouthsideTheme.GRAY_850, radius = 12f,
                    borderColor = if (focused) SouthsideTheme.PRIMARY_600 else SouthsideTheme.GRAY_700, borderWidth = 1f)
                val valStr = when (curRaw) {
                    is String -> curRaw
                    is Regex -> curRaw.pattern
                    null -> ""
                    else -> curRaw.toString()
                }
                val show = valStr + if (focused && (System.currentTimeMillis() / 500L) % 2L == 0L) "|" else ""
                UiDraw.drawText(ctx, UiDraw.ellipsize(show, tw - 20f, 12.5f, UiFontWeight.REGULAR), tx + 12f, ty + 9.5f, 12.5f, SouthsideTheme.WHITE_90, UiFontWeight.REGULAR, false)
                if (tv != null) {
                    addContentHit(tx, ty, tw, 32f) {
                        commitNumberInput()
                        focusedTextValue = tv
                        searchFocused = false
                    }
                }
            }
            ValueType.BIND -> {
                val bv = v as BindValue
                val listening = listeningBindValue === bv
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                val txt = if (listening) "Press key..." else formatKey(bv.get().boundKey)
                val kw = max(92f, UiDraw.measureText(txt, 12.5f, UiFontWeight.MEDIUM) + 24f)
                val kx = x + w - kw
                UiDraw.fillBox(ctx, kx, y + 3f, kw, 32f,
                    if (listening) SouthsideTheme.PRIMARY_600 else SouthsideTheme.GRAY_600, radius = 10f)
                val ttw = UiDraw.measureText(txt, 12.5f, UiFontWeight.MEDIUM)
                UiDraw.drawText(ctx, txt, kx + (kw - ttw) * 0.5f, y + 12f, 12.5f, SouthsideTheme.WHITE, UiFontWeight.MEDIUM, false)
                addContentHit(kx, y + 3f, kw, 32f) {
                    listeningBindValue = if (listening) null else bv
                    listeningBindModule = null
                }
            }
            ValueType.MULTI_CHOOSE -> {
                val mv = v as MultiChoiceListValue<*>
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                val activeCount = (mv.get() as Set<*>).size
                val txt = "$activeCount / ${mv.choices.size} selected"
                val tw = UiDraw.measureText(txt, 12.5f, UiFontWeight.MEDIUM)
                UiDraw.fillBox(ctx, x + w - tw - 24f, y + 5f, tw + 24f, 28f, SouthsideTheme.GRAY_700, radius = 8f)
                UiDraw.drawText(ctx, txt, x + w - tw - 12f, y + 12f, 12.5f, SouthsideTheme.PRIMARY_400, UiFontWeight.MEDIUM, false)
            }
            ValueType.FILE -> {
                val fv = v as FileValue
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                val raw = fv.get().path
                val empty = raw.isBlank() || fv.absoluteFile == ConfigSystem.rootFolder
                val label = if (empty) UiLocalization.text("Choose file...", "选择文件...") else fv.absoluteFile.name
                val resetW = 54f
                val resetX = x + w - resetW
                val pickW = min(220f, w * 0.44f)
                val pickX = resetX - pickW - 8f
                UiDraw.fillBox(ctx, pickX, y + 3f, pickW, 32f, SouthsideTheme.GRAY_850, radius = 10f,
                    borderColor = SouthsideTheme.GRAY_600, borderWidth = 1f)
                UiDraw.drawText(ctx, UiDraw.ellipsize(label, pickW - 20f, 12.5f, UiFontWeight.MEDIUM),
                    pickX + 10f, y + 10f, 12.5f, if (empty) SouthsideTheme.WHITE_60 else SouthsideTheme.WHITE, UiFontWeight.MEDIUM, false)
                addContentHit(pickX, y + 3f, pickW, 32f) {
                    fv.selectWithFallback()
                }
                UiDraw.fillBox(ctx, resetX, y + 3f, resetW, 32f, SouthsideTheme.GRAY_700, radius = 10f)
                val rw = UiDraw.measureText("Reset", 11.5f, UiFontWeight.MEDIUM)
                UiDraw.drawText(ctx, "Reset", resetX + (resetW - rw) * 0.5f, y + 10.5f, 11.5f, SouthsideTheme.WHITE_80, UiFontWeight.MEDIUM, false)
                addContentHit(resetX, y + 3f, resetW, 32f) {
                    fv.restore()
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
            }
            ValueType.VECTOR2_F -> {
                val vecVal = v as Value<Vector2f>
                val cur = vecVal.get()
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                val txt = String.format(Locale.ROOT, "%.2f × %.2f", cur.x, cur.y)
                val minusX = x + w - 186f
                val plusX = x + w - 34f
                UiDraw.fillBox(ctx, minusX, y + 5f, 28f, 28f, SouthsideTheme.GRAY_700, radius = 8f)
                UiDraw.drawText(ctx, "-", minusX + 10.5f, y + 10.5f, 13f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
                addContentHit(minusX, y + 5f, 28f, 28f) {
                    val nx = (cur.x - 0.1f).coerceAtLeast(0.1f)
                    val ny = (cur.y - 0.1f).coerceAtLeast(0.1f)
                    vecVal.set(Vector2f(nx, ny))
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
                val tw = UiDraw.measureText(txt, 12.5f, UiFontWeight.MEDIUM)
                UiDraw.drawText(ctx, txt, minusX + 34f + (114f - tw) * 0.5f, y + 11.5f, 12.5f, SouthsideTheme.WHITE, UiFontWeight.MEDIUM, false)
                UiDraw.fillBox(ctx, plusX, y + 5f, 28f, 28f, SouthsideTheme.PRIMARY_600, radius = 8f)
                UiDraw.drawText(ctx, "+", plusX + 9.5f, y + 10.5f, 13f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
                addContentHit(plusX, y + 5f, 28f, 28f) {
                    vecVal.set(Vector2f(cur.x + 0.1f, cur.y + 0.1f))
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
            }
            else -> {
                UiDraw.drawText(ctx, UiLocalization.displayName(v.name), x, y + 11f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
                val s = UiDraw.ellipsize(v.get().toString(), 260f, 12.5f, UiFontWeight.REGULAR)
                val sw = UiDraw.measureText(s, 12.5f, UiFontWeight.REGULAR)
                UiDraw.drawText(ctx, s, x + w - sw, y + 12f, 12.5f, SouthsideTheme.WHITE_60, UiFontWeight.REGULAR, false)
            }
        }
        return y + rowH + 6f
    }

    /** Exact ConfigSwitch.java: 42x24 pill (r=12), 18x18 white knob sliding 18px with EaseOutBump. */
    private fun drawOneConfigSwitch(
        ctx: GuiGraphicsExtractor,
        animKey: String,
        x: Float,
        y: Float,
        on: Boolean,
        vx: Float,
        vy: Float,
        onClick: () -> Unit,
    ) {
        val w = 42f; val h = 24f
        val p = animSwitch(animKey, on)
        val easedP = if (SouthsideTheme.animationsEnabled) {
            if (on) SouthsideTheme.easeOutBump(p).coerceIn(0f, 1.06f) else p
        } else p
        val hov = vx in x..(x + w) && vy in y..(y + h)
        val offCol = if (hov) SouthsideTheme.GRAY_400 else SouthsideTheme.GRAY_500
        val onCol = if (hov) SouthsideTheme.PRIMARY_500 else SouthsideTheme.PRIMARY_600
        val bg = SouthsideTheme.lerpColor(offCol, onCol, p)
        UiDraw.fillBox(ctx, x, y, w, h, bg, radius = 12f)
        val knobX = x + 3f + 18f * easedP
        UiDraw.fillBox(ctx, knobX, y + 3f, 18f, 18f, SouthsideTheme.WHITE, radius = 9f,
            shadowColor = ARGB.color(80, 0, 0, 0), shadowBlur = 4f)
        addContentHit(x - 4f, y - 4f, w + 8f, h + 8f) { onClick() }
    }

    private fun renderCreditsPage(ctx: GuiGraphicsExtractor, cx: Float, cy: Float): Float {
        // Exact CreditsPage.java port with real 110x110 Southside icon!
        val x = cx + 28f
        var y = cy + 20f
        UiDraw.drawTextureRect(ctx, SouthsideTheme.ICON_SOUTHSIDE, x, y, 104f, 104f, SouthsideTheme.WHITE)
        y += 120f
        UiDraw.drawText(ctx, "Southside NextGen / OneConfig UI", x, y, 24f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
        y += 30f
        UiDraw.drawText(ctx, " - 花花派对 & SouthsideNG Team — OneConfig Fabric Compatibility Layer", x, y, 12.5f, SouthsideTheme.WHITE_80, UiFontWeight.REGULAR, false)
        y += 42f
        UiDraw.drawText(ctx, "版权说明 / License", x, y, 22f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
        y += 30f
        val lic = listOf(
            " - OneConfig is open-source under LGPL at https://github.com/Polyfrost/OneConfig.",
            " - SouthsideNG visual assets, icons, and layout specs faithfully ported natively.",
            " - Native MC 26.3 rendering without CEF or desktop NanoVG native binaries.",
        )
        for (line in lic) {
            UiDraw.drawText(ctx, line, x, y, 12.5f, SouthsideTheme.WHITE_80, UiFontWeight.REGULAR, false)
            y += 19f
        }
        y += 32f
        UiDraw.drawText(ctx, "OneConfig Developers", x, y, 22f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
        y += 30f
        val devs = listOf(
            " - Wyvest - OG Team - Gradle, NanoVGHelper, VCAL, Utilities, GUI Frontend",
            " - Caledonian - Designer",
            " - nextdaydelivery - OG Team - GUI Frontend, NanoVGHelper, Utilities",
            " - Pauline - Utilities",
            " - DeDiamondPro - OG Team - Config Backend, GUI Frontend, HUD",
            " - xtrm - Multiversion support, GUI Frontend",
            " - MoonTidez - OG Team - Designer",
        )
        for (line in devs) {
            UiDraw.drawText(ctx, line, x, y, 12.5f, SouthsideTheme.WHITE_80, UiFontWeight.REGULAR, false)
            y += 19f
        }
        y += 28f
        UiDraw.drawText(ctx, "Libraries", x, y, 22f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
        y += 30f
        for (line in listOf(
            " - NanoVG (memononen) - Vector UI design basis",
            " - https://easings.net/ - Easing curve specifications",
        )) {
            UiDraw.drawText(ctx, line, x, y, 12.5f, SouthsideTheme.WHITE_80, UiFontWeight.REGULAR, false)
            y += 19f
        }
        return y + 40f
    }

    private fun renderPreferencesPage(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        vx: Float,
        vy: Float,
    ): Float {
        val x = cx + 16f
        val cardW = SUBCAT_W
        val endPrefY = renderSubcategoryCard(ctx, UiLocalization.text("GUI Preferences", "界面偏好"), x, cy + 16f, cardW, vx, vy, headerToggle = null) { startY ->
            var oy = startY
            drawOneConfigSwitch(ctx, "pref_anim", x + 16f, oy + 4f, SouthsideTheme.animationsEnabled, vx, vy) {
                SouthsideTheme.animationsEnabled = !SouthsideTheme.animationsEnabled
            }
            UiDraw.drawText(ctx, UiLocalization.text("GUI Animations (EaseOutExpo / EaseOutBump)", "界面动画"), x + 66f, oy + 10f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
            oy += 48f

            // Scale slider (0.65..1.25)
            UiDraw.drawText(ctx, UiLocalization.text("GUI Scale Override", "界面缩放比例"), x + 16f, oy + 10f, 14f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
            val ratio = ((SouthsideTheme.guiScaleOverride - 0.65f) / 0.60f).coerceIn(0f, 1f)
            val trackX = x + cardW - 380f
            val trackW = 260f
            UiDraw.fillBox(ctx, trackX, oy + 16f, trackW, 4f, SouthsideTheme.GRAY_300, radius = 2f)
            UiDraw.fillBox(ctx, trackX, oy + 15f, trackW * ratio, 6f, SouthsideTheme.PRIMARY_500, radius = 3f)
            UiDraw.fillBox(ctx, trackX + trackW * ratio - 11f, oy + 7f, 22f, 22f, SouthsideTheme.WHITE, radius = 11f)
            UiDraw.fillBox(ctx, trackX + trackW * ratio - 6f, oy + 12f, 12f, 12f, SouthsideTheme.PRIMARY_500, radius = 6f)
            UiDraw.drawText(ctx, String.format(Locale.ROOT, "%.2fx", SouthsideTheme.guiScaleOverride), trackX + trackW + 16f, oy + 11f, 13f, SouthsideTheme.WHITE_80, UiFontWeight.MEDIUM, false)
            addContentHit(trackX - 8f, oy, trackW + 16f, 36f) {
                draggingPrefScale = true
                val t = ((vx - trackX) / trackW).coerceIn(0f, 1f)
                SouthsideTheme.guiScaleOverride = 0.65f + t * 0.60f
            }
            oy += 52f

            // Quick switch back to default ClickGUI
            val btnW = 220f
            val bx = x + 16f
            val bHov = vx in bx..(bx + btnW) && vy in oy..(oy + 36f)
            UiDraw.fillBox(ctx, bx, oy, btnW, 36f, if (bHov) SouthsideTheme.PRIMARY_500 else SouthsideTheme.PRIMARY_600, radius = 10f)
            val txt = UiLocalization.text("Switch to Default ClickGUI", "切换至默认界面")
            val tw = UiDraw.measureText(txt, 13f, UiFontWeight.SEMIBOLD)
            UiDraw.drawText(ctx, txt, bx + (btnW - tw) * 0.5f, oy + 11.5f, 13f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
            addContentHit(bx, oy, btnW, 36f) {
                switchingStyle = true
                ModuleClickGui.cycleStyleFromWorld3d()
                ModuleClickGui.invalidate()
            }
            oy + 48f
        }

        // Complete Preset Theme Picker Card (all 39 themes + 10 KeyColor filters, localized EN/ZH)
        return renderSubcategoryCard(
            ctx,
            "${UiLocalization.text("Preset Themes", "预设配色")}  -  ${RiseThemeManager.activeTheme.tag}",
            x,
            endPrefY + 18f,
            cardW,
            vx,
            vy,
            headerToggle = null,
        ) { startY ->
            var oy = startY + 2f
            val innerX = x + 16f
            val innerW = cardW - 32f
            val now = System.currentTimeMillis()
            val activeTheme = RiseThemeManager.activeTheme

            // Filter row: All pill + 10 KeyColor circular dots
            var fx = innerX
            val allSel = activeRiseKeyFilter == null
            val allW = 46f
            val allH = 26f
            val allHov = vx in fx..(fx + allW) && vy in oy..(oy + allH)
            UiDraw.fillBox(
                ctx, fx, oy, allW, allH,
                if (allSel) SouthsideTheme.PRIMARY_500 else if (allHov) SouthsideTheme.GRAY_400 else SouthsideTheme.GRAY_500,
                radius = 13f,
                borderColor = if (allSel) SouthsideTheme.WHITE else SouthsideTheme.GRAY_300,
                borderWidth = 1f,
            )
            val allTw = UiDraw.measureText("All", 12f, UiFontWeight.SEMIBOLD)
            UiDraw.drawText(ctx, "All", fx + (allW - allTw) * 0.5f, oy + 7.5f, 12f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false)
            addContentHit(fx, oy, allW, allH) {
                activeRiseKeyFilter = null
            }
            fx += allW + 14f

            for (kc in RiseKeyColor.entries) {
                val dotR = 10f
                val dcx = fx + dotR
                val dcy = oy + allH * 0.5f
                val sel = activeRiseKeyFilter == kc
                val hov = vx in (dcx - 13f)..(dcx + 13f) && vy in (dcy - 13f)..(dcy + 13f)
                if (sel || hov) {
                    UiDraw.fillBox(
                        ctx, dcx - dotR - 3.5f, dcy - dotR - 3.5f, (dotR + 3.5f) * 2f, (dotR + 3.5f) * 2f,
                        SouthsideTheme.GRAY_400,
                        radius = dotR + 3.5f,
                        borderColor = if (sel) SouthsideTheme.WHITE else SouthsideTheme.WHITE_60,
                        borderWidth = if (sel) 1.5f else 1f,
                    )
                }
                UiDraw.fillBox(ctx, dcx - dotR, dcy - dotR, dotR * 2f, dotR * 2f, kc.argb, radius = dotR)
                addContentHit(dcx - 13f, dcy - 13f, 26f, 26f) {
                    activeRiseKeyFilter = if (activeRiseKeyFilter == kc) null else kc
                }
                fx += 30f
            }

            // Reset to default OneConfig blue button on the far right
            val rstW = 128f
            val rstX = innerX + innerW - rstW
            val rstHov = vx in rstX..(rstX + rstW) && vy in oy..(oy + allH)
            UiDraw.fillBox(
                ctx, rstX, oy, rstW, allH,
                if (!RiseThemeManager.syncWithSouthside) SouthsideTheme.GRAY_400 else if (rstHov) SouthsideTheme.GRAY_400 else SouthsideTheme.GRAY_500,
                radius = 10f,
                borderColor = if (!RiseThemeManager.syncWithSouthside) SouthsideTheme.PRIMARY_400 else SouthsideTheme.GRAY_300,
                borderWidth = 1f,
            )
            val rstTxt = UiLocalization.text("OneConfig Blue", "恢复默认蓝")
            val rstTw = UiDraw.measureText(rstTxt, 11.5f, UiFontWeight.MEDIUM)
            UiDraw.drawText(ctx, rstTxt, rstX + (rstW - rstTw) * 0.5f, oy + 7.5f, 11.5f, SouthsideTheme.WHITE_90, UiFontWeight.MEDIUM, false)
            addContentHit(rstX, oy, rstW, allH) {
                RiseThemeManager.syncWithSouthside = false
            }

            oy += 42f

            // 5-column gradient swatch grid matching Rise's acq.java theme picker
            val themes = RiseThemeManager.filterBy(activeRiseKeyFilter)
            val cols = 5
            val gap = 12f
            val cellW = (innerW - gap * (cols - 1)) / cols
            val cellH = 56f
            for ((idx, theme) in themes.withIndex()) {
                val col = idx % cols
                val row = idx / cols
                val tx = innerX + col * (cellW + gap)
                val ty = oy + row * (cellH + gap)
                val sel = RiseThemeManager.syncWithSouthside && activeTheme == theme
                val hov = vx in tx..(tx + cellW) && vy in ty..(ty + cellH)
                val c1 = if (theme.isRainbow) (0xFF shl 24) or theme.firstRgb(now) else (0xFF shl 24) or theme.previewStartRgb()
                val cMid = if (theme.isRainbow) (0xFF shl 24) or theme.secondRgb(now) else (0xFF shl 24) or theme.previewMidRgb()
                val c2 = if (theme.isRainbow) (0xFF shl 24) or theme.thirdRgb(now) else (0xFF shl 24) or theme.previewEndRgb()
                UiDraw.fillCssBox(
                    ctx, tx, ty, cellW, cellH,
                    rTL = 10f, rTR = 10f, rBR = 10f, rBL = 10f,
                    cTL = c1, cTR = cMid, cBR = c2, cBL = cMid,
                    borderColor = when {
                        sel -> SouthsideTheme.WHITE
                        hov -> SouthsideTheme.WHITE_80
                        else -> ARGB.color(60, 255, 255, 255)
                    },
                    borderWidth = if (sel) 2.2f else if (hov) 1.4f else 0.8f,
                )
                UiDraw.fillCssBox(
                    ctx, tx, ty + cellH - 22f, cellW, 22f,
                    rTL = 0f, rTR = 0f, rBR = 10f, rBL = 10f,
                    cTL = ARGB.color(95, 0, 0, 0), cTR = ARGB.color(95, 0, 0, 0),
                    cBR = ARGB.color(178, 0, 0, 0), cBL = ARGB.color(178, 0, 0, 0),
                )
                val tw = UiDraw.measureText(theme.tag, 12f, UiFontWeight.SEMIBOLD)
                UiDraw.drawText(
                    ctx, theme.tag,
                    tx + (cellW - tw) * 0.5f, ty + cellH - 16.5f,
                    12f, SouthsideTheme.WHITE, UiFontWeight.SEMIBOLD, false,
                )
                addContentHit(tx, ty, cellW, cellH) {
                    ModuleClickGui.applyRiseTheme(theme)
                    ConfigSystem.store(ModuleManager.modulesConfig)
                }
            }
            val rows = ((themes.size + cols - 1) / cols).coerceAtLeast(1)
            oy + rows * cellH + (rows - 1) * gap + 12f
        }
    }

    private fun renderDropdownOverlay(ctx: GuiGraphicsExtractor, dd: DropdownState, vx: Float, vy: Float) {
        val choices = dd.choice.choices.toList()
        val rowH = 32f
        val maxVis = min(10, choices.size)
        val h = maxVis * rowH + 8f
        val dy = if (dd.y + h > WIN_H - 12f) dd.y - h - 40f else dd.y
        UiDraw.fillBox(ctx, dd.x, dy, dd.w, h, SouthsideTheme.GRAY_700, radius = 12f,
            borderColor = SouthsideTheme.WHITE_50, borderWidth = 1f,
            shadowColor = ARGB.color(160, 0, 0, 0), shadowBlur = 20f)
        val activeTag = dd.choice.get().tag
        UiDraw.withCssScissor(ctx, dd.x + 2f, dy + 2f, dd.w - 4f, h - 4f) {
            for ((i, c) in choices.withIndex()) {
                val ry = dy + 4f + i * rowH - dd.scroll
                if (ry + rowH < dy || ry > dy + h) continue
                val hov = vx in dd.x..(dd.x + dd.w) && vy in ry..(ry + rowH)
                val sel = c.tag == activeTag
                if (sel || hov) {
                    UiDraw.fillBox(ctx, dd.x + 4f, ry, dd.w - 8f, rowH - 2f,
                        if (sel) SouthsideTheme.PRIMARY_600 else SouthsideTheme.GRAY_500, radius = 8f)
                }
                UiDraw.drawText(ctx, c.tag, dd.x + 12f, ry + 9f, 12.5f, SouthsideTheme.WHITE,
                    if (sel) UiFontWeight.SEMIBOLD else UiFontWeight.REGULAR, false)
                overlayHits.add(HitRect(dd.x, ry, dd.w, rowH) {
                    runCatching { dd.choice.setByString(c.tag) }
                    ConfigSystem.store(ModuleManager.modulesConfig)
                    openDropdown = null
                })
            }
        }
    }

    private fun renderColorPickerOverlay(ctx: GuiGraphicsExtractor, cv: Value<Color4b>, x: Float, y: Float, vx: Float, vy: Float) {
        val w = 216f; val h = 186f
        val px = x.coerceIn(SIDE_W + 10f, WIN_W - w - 12f)
        val py = if (y + h > WIN_H - 12f) y - h - 40f else y
        val c4 = cv.get()
        val hsb = Color.RGBtoHSB(c4.r, c4.g, c4.b, null)
        UiDraw.fillBox(ctx, px, py, w, h, SouthsideTheme.GRAY_700, radius = 12f,
            borderColor = SouthsideTheme.WHITE_50, borderWidth = 1f,
            shadowColor = ARGB.color(170, 0, 0, 0), shadowBlur = 22f)
        val svX = px + 12f; val svY = py + 12f; val svW = w - 24f; val svH = 116f
        UiDraw.drawSvPickerSquare(ctx, svX, svY, svW, svH, hsb[0])
        UiDraw.fillBox(ctx, svX + hsb[1] * svW - 5f, svY + (1f - hsb[2]) * svH - 5f, 10f, 10f, -1, radius = 5f,
            borderColor = 0xFF000000.toInt(), borderWidth = 1f)
        val hueY = svY + svH + 12f
        UiDraw.drawHueBar(ctx, svX, hueY, svW, 14f)
        UiDraw.fillBox(ctx, svX + hsb[0] * svW - 3f, hueY - 2f, 6f, 18f, -1, radius = 2f)
        val hex = String.format("#%02X%02X%02X  A:%d", c4.r, c4.g, c4.b, c4.a)
        UiDraw.drawText(ctx, hex, svX, hueY + 22f, 11.5f, SouthsideTheme.WHITE_90, UiFontWeight.MONOSPACE, false)
        overlayHits.add(HitRect(svX, svY, svW, svH) {
            draggingColorAxis = 1
            applyColorPick(cv, svX, svY, svW, svH, vx, vy)
        })
        overlayHits.add(HitRect(svX, hueY, svW, 16f) {
            draggingColorAxis = 0
            applyColorPick(cv, svX, svY, svW, svH, vx, vy)
        })
    }

    private fun applyColorPick(cv: Value<Color4b>, svX: Float, svY: Float, svW: Float, svH: Float, vx: Float, vy: Float) {
        val c4 = cv.get()
        val hsb = Color.RGBtoHSB(c4.r, c4.g, c4.b, null)
        if (draggingColorAxis == 0) {
            hsb[0] = ((vx - svX) / svW).coerceIn(0f, 1f)
        } else {
            hsb[1] = ((vx - svX) / svW).coerceIn(0f, 1f)
            hsb[2] = (1f - (vy - svY) / svH).coerceIn(0f, 1f)
        }
        val rgb = Color.HSBtoRGB(hsb[0], hsb[1], hsb[2])
        cv.set(Color4b((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, c4.a))
        ConfigSystem.store(ModuleManager.modulesConfig)
    }

    private fun renderToasts(ctx: GuiGraphicsExtractor) {
        val now = System.currentTimeMillis()
        toasts.removeIf { now - it.createdMs > it.durationMs }
        var ty = WIN_H - 52f
        for (t in toasts.asReversed()) {
            val age = (now - t.createdMs).toFloat()
            val alpha = when {
                age < 150f -> age / 150f
                age > t.durationMs - 300f -> (t.durationMs - age) / 300f
                else -> 1f
            }.coerceIn(0f, 1f)
            val tw = UiDraw.measureText(t.text, 12.5f, UiFontWeight.MEDIUM) + 28f
            val tx = WIN_W - tw - 20f
            UiDraw.fillBox(ctx, tx, ty, tw, 34f, SouthsideTheme.withAlpha(SouthsideTheme.GRAY_700, alpha), radius = 10f,
                borderColor = SouthsideTheme.withAlpha(SouthsideTheme.PRIMARY_500, alpha * 0.7f), borderWidth = 1f)
            UiDraw.drawText(ctx, t.text, tx + 14f, ty + 10.5f, 12.5f, SouthsideTheme.withAlpha(SouthsideTheme.WHITE, alpha), UiFontWeight.MEDIUM, false)
            ty -= 42f
        }
    }

    private fun pushToast(text: String) {
        toasts.add(Toast(text, System.currentTimeMillis()))
        if (toasts.size > 4) toasts.removeAt(0)
    }

    @Suppress("UNCHECKED_CAST")
    private fun sliderRange(v: Value<*>): Triple<Float, Float, Float> {
        val rv = v as? RangedValue<*> ?: return Triple(0f, 0f, 1f)
        val start = (rv.range.start as Number).toFloat()
        val end = (rv.range.endInclusive as Number).toFloat()
        val cur = (v.get() as Number).toFloat()
        return Triple(cur, start, end)
    }

    private fun applySlider(v: Value<*>, trackX: Float, trackW: Float, vx: Float) {
        val (_, minV, maxV) = sliderRange(v)
        val t = ((vx - trackX) / max(1f, trackW)).coerceIn(0f, 1f)
        val raw = minV + t * (maxV - minV)
        val str = if (v.valueType == ValueType.INT) raw.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", raw)
        runCatching { v.setByString(str) }
        ConfigSystem.store(ModuleManager.modulesConfig)
    }

    private fun formatKey(key: InputConstants.Key): String =
        if (key == InputConstants.UNKNOWN) "NONE"
        else key.displayName.string.uppercase(Locale.ROOT).take(10)

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        computeTransform()
        val (vx, vy) = toVirtual(event.x(), event.y())
        val btn = event.button()
        val isLeft = btn == InputConstants.MOUSE_BUTTON_LEFT
        val isRight = btn == InputConstants.MOUSE_BUTTON_RIGHT

        // 0. Keybind mouse capture — exact CentricClickGuiScreen behavior:
        //    left-click cancels cleanly WITHOUT binding MOUSE_BUTTON_LEFT!
        if (listeningBindModule != null || listeningBindValue != null) {
            if (!isLeft) {
                val mKey = InputConstants.Type.MOUSE.getOrCreate(btn)
                listeningBindModule?.let { it.bindValue.set(it.bind.copy(boundKey = mKey)) }
                listeningBindValue?.let { it.set(it.get().copy(boundKey = mKey)) }
                ConfigSystem.store(ModuleManager.modulesConfig)
            }
            listeningBindModule = null
            listeningBindValue = null
            return true
        }

        // 1. Open dropdown / color picker overlays capture clicks first
        //    (click outside closes AND consumes, matching CentricClickGuiScreen!)
        if (openDropdown != null || openColorPicker != null) {
            for (h in overlayHits.asReversed()) {
                if (vx in h.x..(h.x + h.w) && vy in h.y..(h.y + h.h)) {
                    if (isLeft) h.onClick()
                    return true
                }
            }
            openDropdown = null
            openColorPicker = null
            return true
        }

        // 2. Click outside the 1280x800 frame closes cleanly
        if (vx < 0f || vx > WIN_W || vy < 0f || vy > WIN_H) {
            if (isLeft) requestClose()
            return true
        }

        // 3. Unfocus text/number inputs before routing click (re-focused below if clicked inside one)
        searchFocused = false
        focusedTextValue = null
        commitNumberInput()

        // 4. Chrome (sidebar & header) — ALWAYS clickable regardless of scroll
        for (h in chromeHits.asReversed()) {
            if (vx in h.x..(h.x + h.w) && vy in h.y..(h.y + h.h)) {
                if (isRight && h.onRightClick != null) {
                    h.onRightClick.invoke()
                } else if (isLeft) {
                    h.onClick()
                }
                return true
            }
        }

        // 5. Scrollbar drag
        if (isLeft && maxScroll > 2f && vx >= WIN_W - 14f && vy >= HEAD_H && vy <= WIN_H) {
            draggingScroll = true
            scrollDragStartY = vy
            scrollDragStartVal = targetScrollY
            return true
        }

        // 6. Content hits — strictly clipped to visible viewport (cx..cx+cw, cy..cy+ch)
        val cx = SIDE_W + 1f
        val cy = HEAD_H + 1f
        if (vx in cx..WIN_W && vy in cy..WIN_H) {
            for (h in contentHits.asReversed()) {
                if (vx in h.x..(h.x + h.w) && vy in h.y..(h.y + h.h)) {
                    if (isRight && h.onRightClick != null) {
                        h.onRightClick.invoke()
                    } else if (isLeft) {
                        h.onClick()
                    }
                    return true
                }
            }
        }

        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        computeTransform()
        val (vx, vy) = toVirtual(event.x(), event.y())
        val isLeft = event.button() == InputConstants.MOUSE_BUTTON_LEFT
        if (draggingScroll && maxScroll > 2f && isLeft) {
            val ch = WIN_H - HEAD_H - 20f
            val delta = ((vy - scrollDragStartY) / max(1f, ch)) * (maxScroll + ch)
            targetScrollY = (scrollDragStartVal + delta).coerceIn(0f, maxScroll)
            return true
        }
        if (draggingPrefScale && isLeft) {
            val trackX = SIDE_W + 1f + 16f + SUBCAT_W - 380f
            val t = ((vx - trackX) / 260f).coerceIn(0f, 1f)
            SouthsideTheme.guiScaleOverride = 0.65f + t * 0.60f
            return true
        }
        draggingSlider?.let { (v, track) ->
            if (isLeft) {
                applySlider(v, track.first, track.second, vx)
                return true
            }
        }
        openColorPicker?.let { (cv, pos) ->
            if (draggingColorAxis >= 0 && isLeft) {
                val px = pos.first.coerceIn(SIDE_W + 10f, WIN_W - 228f)
                val py = if (pos.second + 186f > WIN_H - 12f) pos.second - 226f else pos.second
                applyColorPick(cv, px + 12f, py + 12f, 192f, 116f, vx, vy)
                return true
            }
        }
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        draggingSlider = null
        draggingPrefScale = false
        draggingColorAxis = -1
        draggingScroll = false
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        computeTransform()
        val (vx, vy) = toVirtual(mouseX, mouseY)
        openDropdown?.let { dd ->
            val maxDdScroll = max(0f, dd.choice.choices.size * 32f - 320f)
            dd.scroll = (dd.scroll - scrollY.toFloat() * 28f).coerceIn(0f, maxDdScroll)
            return true
        }
        if (vx > SIDE_W && vy > HEAD_H) {
            targetScrollY = (targetScrollY - scrollY.toFloat() * 48f).coerceIn(0f, maxScroll)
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
                InputConstants.KEY_RETURN -> commitNumberInput()
                InputConstants.KEY_ESCAPE -> { focusedNumberValue = null; numberInputBuf = "" }
            }
            return true
        }
        if (searchFocused) {
            when (key) {
                InputConstants.KEY_BACKSPACE -> if (searchQuery.isNotEmpty()) searchQuery = searchQuery.dropLast(1)
                InputConstants.KEY_ESCAPE, InputConstants.KEY_RETURN -> searchFocused = false
            }
            return true
        }
        focusedTextValue?.let { tv ->
            when (key) {
                InputConstants.KEY_BACKSPACE -> if (tv.get().isNotEmpty()) tv.set(tv.get().dropLast(1))
                InputConstants.KEY_ESCAPE, InputConstants.KEY_RETURN -> {
                    ConfigSystem.store(ModuleManager.modulesConfig)
                    focusedTextValue = null
                }
            }
            return true
        }
        if (key == InputConstants.KEY_ESCAPE) {
            if (openDropdown != null || openColorPicker != null) {
                openDropdown = null
                openColorPicker = null
                return true
            }
            requestClose()
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (!event.isAllowedChatCharacter()) return super.charTyped(event)
        val ch = event.codepointAsString()
        if (focusedNumberValue != null) {
            if (ch.all { it.isDigit() || it == '.' || it == '-' }) numberInputBuf += ch
            return true
        }
        if (searchFocused) {
            searchQuery += ch
            targetScrollY = 0f
            return true
        }
        focusedTextValue?.let { tv ->
            tv.set(tv.get() + ch)
            return true
        }
        return super.charTyped(event)
    }
}
