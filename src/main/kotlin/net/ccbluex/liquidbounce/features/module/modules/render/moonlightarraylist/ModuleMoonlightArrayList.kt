/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Complete 100% native port of EdMoonlight-NextGen's ArrayList module (all 11 styles).
 */
package net.ccbluex.liquidbounce.features.module.modules.render.moonlightarraylist

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleCategory
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.render.pharos.PharosHudSurface
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.ui.common.UiAnimation
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.DisconnectedScreen
import net.minecraft.client.gui.screens.LevelLoadingScreen
import net.minecraft.util.ARGB
import java.awt.Color
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * EdMoonlight-NextGen ArrayList with ALL 11 styles restored natively:
 * Grouped, Flow, Normal, Hot Key, Classic, Ink, Lumen, Edge, Surge, Modern, Jello.
 */
object ModuleMoonlightArrayList : ClientModule("MoonlightArrayList", ModuleCategories.RENDER) {

    enum class Style(override val tag: String) : Tagged {
        GROUPED("Grouped"),
        FLOW("Flow"),
        NORMAL("Normal"),
        HOT_KEY("Hot Key"),
        CLASSIC("Classic"),
        INK("Ink"),
        LUMEN("Lumen"),
        EDGE("Edge"),
        SURGE("Surge"),
        MODERN("Modern"),
        JELLO("Jello"),
    }

    enum class NormalAnim(override val tag: String) : Tagged {
        SCALE_IN("Scale In"),
        MOVE_IN("Move In"),
        SLIDE_IN("Slide In"),
    }

    enum class NormalBar(override val tag: String) : Tagged {
        NONE("None"),
        TOP("Top"),
        SIDE("Side"),
    }

    enum class NormalSuffix(override val tag: String) : Tagged {
        NONE("None"),
        SIMPLE("Simple"),
        BRACKET("Bracket"),
        DASH("Dash"),
    }

    enum class FontChoice(override val tag: String, val family: String?, val weight: UiFontWeight) : Tagged {
        INTER_BOLD("Bold", "Inter Bold", UiFontWeight.BOLD),
        INTER_SEMIBOLD("SemiBold", "Inter SemiBold", UiFontWeight.SEMIBOLD),
        INTER_MEDIUM("Medium", "Inter Medium", UiFontWeight.MEDIUM),
        INTER_REGULAR("Regular", "Inter Regular", UiFontWeight.REGULAR),
        SFUI("SFUI", "SFUI", UiFontWeight.REGULAR),
        PRODUCT_SANS("ProductSans", "Product Sans", UiFontWeight.REGULAR),
        WQY("WQY", "WQY", UiFontWeight.REGULAR),
        MINECRAFT("Minecraft", null, UiFontWeight.REGULAR),
    }

    enum class ThemeColorMode(override val tag: String) : Tagged {
        DYNAMIC("Dynamic"),
        CUSTOM("Custom"),
        FADE("Fade"),
        RAINBOW("Rainbow"),
        ASTOLFO("Astolfo"),
        NEVERLOSE("NeverLose"),
    }

    enum class HotKeyIconStyle(override val tag: String) : Tagged {
        CATEGORY("Category"),
        TOGGLE("Toggle"),
    }

    enum class BgColorMode(override val tag: String) : Tagged {
        DARK("Dark"),
        SYNCED("Synced"),
    }

    enum class InkStyle(override val tag: String) : Tagged {
        ACCENT_BAR("Accent Bar"),
        PILLS("Pills"),
        TEXT("Text"),
    }

    enum class InkColorMode(override val tag: String) : Tagged {
        ACCENT("Accent"),
        STATIC("Static"),
        FADE("Fade"),
        GRADIENT("Gradient"),
        RAINBOW("Rainbow"),
        CATEGORY("Category"),
    }

    enum class InkAnim(override val tag: String) : Tagged {
        SLIDE_FADE("Slide + Fade"),
        SLIDE("Slide"),
        FADE("Fade"),
        SCALE("Scale"),
    }

    enum class InkSort(override val tag: String) : Tagged {
        LONGEST("Longest"),
        SHORTEST("Shortest"),
        ALPHABETICAL("Alphabetical"),
    }

    enum class EdgeColorMode(override val tag: String) : Tagged {
        RAINBOW("Rainbow"),
        LIGHT_RAINBOW("Light Rainbow"),
        ASTOLFO("Astolfo"),
        CUSTOM("Custom"),
        WEIRD("Weird"),
        VALENTINE("Valentine"),
    }

    enum class SurgeColorMode(override val tag: String) : Tagged {
        STATIC("Static"),
        RAINBOW("Rainbow"),
        FADE("Fade"),
        BLEND("Blend"),
    }

    enum class SurgeSuffix(override val tag: String) : Tagged {
        SPACE("Space"),
        NONE("None"),
        DASH("Dash"),
        BRACKETS("Brackets"),
        PARENTHESIS("Parenthesis"),
    }

    enum class SurgeSuffixColor(override val tag: String) : Tagged {
        WHITE("White"),
        GREY("Grey"),
    }

    enum class JelloSize(override val tag: String, val px: Float) : Tagged {
        NORMAL("Normal", 20f),
        SMALL("Small", 18f),
        TINY("Tiny", 14f),
    }

    // Core settings
    private val style by enumChoice("Style", Style.GROUPED)
    private val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
    private val offsetX by float("OffsetX", 6f, 0f..300f, "px")
    private val offsetY by float("OffsetY", 6f, 0f..300f, "px")
    private val important by boolean("Important", false)
    private val background by boolean("Background", true)
    private val bgAlpha by int("BgAlpha", 130, 0..255)
    private val fontChoice by enumChoice("Font", FontChoice.INTER_SEMIBOLD)
    private val fontSize by float("FontSize", 9.5f, 6f..18f, "px")
    private val textHeight by float("TextHeight", 2.5f, 0f..10f, "px")
    private val rowPadding by float("PositionOffset", 0f, 0f..50f, "px")

    // Theme colors
    private val colorMode by enumChoice("ColorMode", ThemeColorMode.DYNAMIC)
    private val mainColor by color("MainColor", Color4b(128, 128, 255, 255))
    private val secondColor by color("SecondColor", Color4b(128, 255, 255, 255))
    private val colorSpeed by float("ColorSpeed", 2.0f, 0.5f..10.0f)

    // Normal style
    private val normalAnim by enumChoice("NormalAnim", NormalAnim.SLIDE_IN)
    private val normalBar by enumChoice("NormalBar", NormalBar.SIDE)
    private val normalSuffix by enumChoice("NormalSuffix", NormalSuffix.SIMPLE)

    // Hot Key style
    private val hotKeyIconStyle by enumChoice("IconStyle", HotKeyIconStyle.CATEGORY)
    private val hotKeyBgMode by enumChoice("HotKeyBgMode", BgColorMode.DARK)
    private val hotKeysDisplay by boolean("HotKeysDisplay", true)
    private val hotKeyCount by float("ArrayCount", 1.15f, 1.0f..2.2f)
    private val hotKeyRadius by float("HotKeyRadius", 3.0f, 0f..6f, "px")

    // Classic style
    private val classicHLine by boolean("ClassicHLine", true)
    private val classicItemHeight by float("ClassicItemHeight", 11.5f, 8f..18f, "px")
    private val classicBgAlpha by int("ClassicBgAlpha", 115, 0..255)

    // Ink style
    private val inkStyle by enumChoice("InkStyle", InkStyle.PILLS)
    private val inkColorMode by enumChoice("InkColorMode", InkColorMode.ACCENT)
    private val inkStaticColor by color("InkColor", Color4b(110, 175, 255, 255))
    private val inkSecondColor by color("InkSecondColor", Color4b(180, 115, 255, 255))
    private val inkOutline by boolean("InkOutline", true)
    private val inkTextShadow by boolean("InkTextShadow", true)
    private val inkLowercase by boolean("InkLowercase", false)
    private val inkAnim by enumChoice("InkAnim", InkAnim.SLIDE_FADE)
    private val inkSort by enumChoice("InkSort", InkSort.LONGEST)
    private val inkAnimSpeed by float("InkAnimSpeed", 10f, 2f..20f)
    private val inkRowSpacing by float("InkRowSpacing", 2.0f, 0f..6f, "px")

    // Lumen style
    private val lumenRainbow by boolean("LumenRainbow", true)
    private val lumenRainbowSpeed by float("LumenRainbowSpeed", 15f, 1f..20f)
    private val lumenRainbowOffset by float("LumenRainbowOffset", 12f, 0f..100f)

    // Edge style
    private val edgeColorMode by enumChoice("EdgeColorMode", EdgeColorMode.RAINBOW)
    private val edgeColor1 by color("EdgeColorA", Color4b(255, 110, 220, 255))
    private val edgeColor2 by color("EdgeColorB", Color4b(80, 210, 255, 255))
    private val edgeSpeed by float("EdgeSpeed", 10f, 5f..20f)
    private val edgeRound by boolean("EdgeRound", true)

    // Surge style
    private val surgeColorMode by enumChoice("SurgeColorMode", SurgeColorMode.FADE)
    private val surgeColor by color("SurgeColor", Color4b(255, 165, 20, 255))
    private val surgeSecondColor by color("SurgeSecondColor", Color4b(255, 85, 130, 255))
    private val surgeSpeed by float("SurgeSpeed", 2.5f, 0.5f..8.0f)
    private val surgeSuffix by enumChoice("SurgeSuffix", SurgeSuffix.SPACE)
    private val surgeSuffixColor by enumChoice("SurgeSuffixColor", SurgeSuffixColor.GREY)
    private val surgeGap by float("SurgeGap", 2.0f, 0f..8f, "px")
    private val surgeSideLine by boolean("SurgeSideLine", true)
    private val surgeTopLine by boolean("SurgeTopLine", true)
    private val surgeBlur by boolean("SurgeBlur", true)
    private val surgeOpacity by int("SurgeOpacity", 110, 0..255)
    private val surgeSmoothFont by boolean("SurgeSmoothFont", true)

    // Modern style
    private val modernRgb by boolean("ModernRGB", false)
    private val modernSpacing by float("ModernSpacing", 2.0f, 0f..8f, "px")

    // Jello style
    private val jelloSize by enumChoice("JelloSize", JelloSize.NORMAL)
    private val jelloAnimations by boolean("JelloAnimations", true)

    override val tag: String
        get() = style.tag

    // Animation state maps
    private class ModAnim {
        var progress = 0f
        var slideX = 0f
        var flowX = Float.NaN
        var flowY = Float.NaN
        var lumenVal = 0f
        var surgeY = 0f
        var modernAlpha = 0f
        var edgeX = 28f
        var edgeY = 0f
    }

    private val anims = IdentityHashMap<ClientModule, ModAnim>()
    private var groupWidths = HashMap<ModuleCategory, Float>()
    private var groupHeights = HashMap<ModuleCategory, Float>()
    private var lastNanos = 0L

    private fun nextDt(): Float {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0.016f else ((now - lastNanos) / 1e9).toFloat().coerceIn(0.001f, 0.08f)
        lastNanos = now
        return dt
    }

    private fun animOf(m: ClientModule): ModAnim = anims.getOrPut(m) {
        ModAnim().apply {
            val v = if (m.enabled) 1f else 0f
            progress = v
            lumenVal = if (m.enabled) 100f else 0f
            modernAlpha = v
            edgeX = if (m.enabled) 0f else 28f
        }
    }

    private fun themeColor(index: Int): Int {
        val c1 = mainColor.argb
        val c2 = secondColor.argb
        val ms = max(500L, (colorSpeed * 1000f).toLong())
        return when (colorMode) {
            ThemeColorMode.CUSTOM -> c1
            ThemeColorMode.FADE -> MoonlightColorUtil.fadeBetween(
                c1, c2, ((System.currentTimeMillis() + index * 100L) % ms).toFloat() / (ms * 0.5f)
            )
            ThemeColorMode.RAINBOW -> MoonlightColorUtil.rainbow(index, colorSpeed, 0.72f, 1f)
            ThemeColorMode.ASTOLFO -> MoonlightColorUtil.astolfoRainbow(index, 1f, 0.55f)
            ThemeColorMode.DYNAMIC -> MoonlightColorUtil.fadeBetween(
                c1, MoonlightColorUtil.darker(c1, 0.35f),
                ((System.currentTimeMillis() + ms + index * 100L) % ms).toFloat() / (ms * 0.5f)
            )
            ThemeColorMode.NEVERLOSE -> 0xFF39A0FF.toInt()
        }
    }

    private fun visibleModules(includeExiting: Boolean = true): List<ClientModule> {
        val list = ArrayList<ClientModule>()
        for (m in ModuleManager) {
            if (m.hidden) continue
            if (important && m.category == ModuleCategories.RENDER) continue
            val a = animOf(m)
            if (includeExiting) {
                if (m.enabled || a.progress > 0.01f || a.lumenVal > 0.5f || a.surgeY > 0.2f || a.modernAlpha > 0.01f) {
                    list.add(m)
                }
            } else if (m.enabled) {
                list.add(m)
            }
        }
        return list
    }

    private fun cleanTag(m: ClientModule): String {
        val raw = m.tag?.replace(Regex("§."), "")?.trim().orEmpty()
        return raw
    }

    private fun measureFont(text: String, px: Float, family: String?, weight: UiFontWeight): Float =
        if (family == null) {
            mc.font.width(text) * (px / 9f)
        } else {
            UiDraw.measureText(text, px, weight, customFamily = family)
        }

    private fun drawFont(
        ctx: GuiGraphicsExtractor,
        text: String,
        x: Float,
        y: Float,
        px: Float,
        color: Int,
        family: String?,
        weight: UiFontWeight,
        shadow: Boolean = true,
    ): Float {
        if ((color ushr 24) < 4) return 0f
        if (family == null) {
            val s = px / 9f
            ctx.pose().pushMatrix()
            ctx.pose().translate(x, y)
            ctx.pose().scale(s, s)
            ctx.text(mc.font, text, 0, 0, color, shadow)
            ctx.pose().popMatrix()
            return mc.font.width(text) * s
        }
        return UiDraw.drawText(ctx, text, x, y, px, color, weight, shadow = shadow, customFamily = family)
    }

    private fun splitCamelCase(name: String): String =
        name.replace(Regex("(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])"), " ")

    private fun suffixString(mode: NormalSuffix, m: ClientModule): String {
        val t = cleanTag(m)
        if (t.isEmpty() || mode == NormalSuffix.NONE) return ""
        return when (mode) {
            NormalSuffix.SIMPLE -> " $t"
            NormalSuffix.BRACKET -> " [$t]"
            NormalSuffix.DASH -> " - $t"
            NormalSuffix.NONE -> ""
        }
    }

    private fun surgeSuffixString(m: ClientModule): String {
        if (surgeSuffix == SurgeSuffix.NONE) return ""
        val t = cleanTag(m)
        if (t.isEmpty()) return ""
        return when (surgeSuffix) {
            SurgeSuffix.SPACE -> " $t"
            SurgeSuffix.DASH -> " - $t"
            SurgeSuffix.BRACKETS -> " ($t)"
            SurgeSuffix.PARENTHESIS -> " [$t]"
            SurgeSuffix.NONE -> ""
        }
    }

    @Suppress("unused")
    private val overlayHandler = handler<OverlayRenderEvent> { event ->
        if (!running) return@handler
        if (mc.gui.overlay() != null || mc.gui.hud.isHidden) return@handler
        val screen = mc.gui.screen()
        if (screen is DisconnectedScreen || screen is LevelLoadingScreen) return@handler

        val ctx = event.context
        val dt = nextDt()
        val sw = mc.window.guiScaledWidth.toFloat()
        val rightEdge = sw - offsetX
        val topEdge = offsetY
        val s = scale.coerceIn(0.5f, 2.5f)

        // Advance core progress smoothly for every module
        for (m in ModuleManager) {
            val a = animOf(m)
            val target = if (m.enabled) 1f else 0f
            a.progress = UiAnimation.expLerp(a.progress, target, if (style == Style.INK) inkAnimSpeed else 14f, dt)
            val lumenStep = max(10f, abs(a.lumenVal - target * 100f) * 40f) * 0.4f * dt
            a.lumenVal = if (a.lumenVal < target * 100f) min(target * 100f, a.lumenVal + lumenStep) else max(target * 100f, a.lumenVal - lumenStep)
            a.modernAlpha = if (a.modernAlpha < target) min(target, a.modernAlpha + dt * 5f) else max(target, a.modernAlpha - dt * 5f)
        }

        val prevScale = UiDraw.currentCanvasScale
        UiDraw.currentCanvasScale = prevScale * s
        ctx.pose().pushMatrix()
        ctx.pose().translate(rightEdge, topEdge)
        ctx.pose().scale(s, s)
        ctx.pose().translate(-rightEdge, -topEdge)

        if (style == Style.SURGE && surgeBlur || style == Style.GROUPED || style == Style.FLOW) {
            PharosHudSurface.beginFrame(1.1f)
        }

        try {
            when (style) {
                Style.GROUPED -> renderGrouped(ctx, rightEdge, topEdge, dt)
                Style.FLOW -> renderFlow(ctx, rightEdge, topEdge, dt)
                Style.NORMAL -> renderNormal(ctx, rightEdge, topEdge)
                Style.HOT_KEY -> renderHotKey(ctx, rightEdge, topEdge)
                Style.CLASSIC -> renderClassic(ctx, rightEdge, topEdge)
                Style.INK -> renderInk(ctx, rightEdge, topEdge)
                Style.LUMEN -> renderLumen(ctx, rightEdge, topEdge)
                Style.EDGE -> renderEdge(ctx, rightEdge, topEdge, dt)
                Style.SURGE -> renderSurge(ctx, rightEdge, topEdge, dt)
                Style.MODERN -> renderModern(ctx, rightEdge, topEdge)
                Style.JELLO -> renderJello(ctx, rightEdge, topEdge)
            }
        } finally {
            if (style == Style.SURGE && surgeBlur || style == Style.GROUPED || style == Style.FLOW) {
                PharosHudSurface.endFrame()
            }
            ctx.pose().popMatrix()
            UiDraw.currentCanvasScale = prevScale
        }
    }

    // -------------------------------------------------------------------------
    // 1. GROUPED — Category cards with tracked uppercase headers & count pills
    // -------------------------------------------------------------------------
    private fun renderGrouped(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float, dt: Float) {
        val grouped = LinkedHashMap<ModuleCategory, MutableList<ClientModule>>()
        for (m in visibleModules(true)) {
            grouped.getOrPut(m.category) { ArrayList() }.add(m)
        }
        val px = max(7.5f, fontSize * 0.92f)
        val headerPx = px * 0.78f
        val rowH = px + 4.5f
        val padX = 7f
        val padY = 5f
        var curY = topEdge

        var catIdx = 0
        for ((cat, mods) in grouped) {
            mods.sortByDescending { measureFont(it.name, px, "Inter Medium", UiFontWeight.MEDIUM) }
            val accent = MoonlightColorUtil.categoryColor(cat)
            val title = cat.tag.uppercase(Locale.ROOT)
            val countText = mods.count { it.enabled }.toString()
            var contentW = measureFont(title, headerPx, "Inter Bold", UiFontWeight.BOLD) +
                measureFont(countText, headerPx, "Inter Medium", UiFontWeight.MEDIUM) + 22f
            for (m in mods) {
                contentW = max(contentW, measureFont(m.name, px, "Inter Medium", UiFontWeight.MEDIUM) + 14f)
            }
            val targetW = contentW + padX * 2f
            val visibleSum = mods.sumOf { animOf(it).progress.toDouble() }.toFloat()
            val targetH = padY * 2f + headerPx + 5f + visibleSum * rowH
            val w = UiAnimation.expLerp(groupWidths[cat] ?: targetW, targetW, 14f, dt)
            val h = UiAnimation.expLerp(groupHeights[cat] ?: targetH, targetH, 14f, dt)
            groupWidths[cat] = w
            groupHeights[cat] = h
            if (h < 8f) continue

            val x = rightEdge - w
            val bg = ARGB.color(bgAlpha.coerceIn(25, 235), 14, 15, 20)
            UiDraw.fillBox(ctx, x, curY, w, h, bg, radius = 6f, borderColor = ARGB.color(42, 255, 255, 255), borderWidth = 0.75f,
                shadowColor = ARGB.color(85, 0, 0, 0), shadowBlur = 6f)

            // Uppercase header + count pill
            drawFont(ctx, title, x + padX, curY + padY, headerPx, MoonlightM3Color.withAlpha(accent, 0.95f), "Inter Bold", UiFontWeight.BOLD, false)
            val cw = measureFont(countText, headerPx, "Inter Medium", UiFontWeight.MEDIUM)
            UiDraw.fillBox(ctx, x + w - padX - cw - 6f, curY + padY - 1f, cw + 6f, headerPx + 2.5f,
                MoonlightM3Color.withAlpha(accent, 0.22f), radius = 3f)
            drawFont(ctx, countText, x + w - padX - cw - 3f, curY + padY, headerPx, 0xFFF2F5FA.toInt(), "Inter Medium", UiFontWeight.MEDIUM, false)

            var ry = curY + padY + headerPx + 5f
            for (m in mods) {
                val p = animOf(m).progress
                if (p <= 0.02f) continue
                val rh = rowH * p
                val textCol = MoonlightM3Color.withAlpha(0xFFF3F6FC.toInt(), p)
                val dotCol = MoonlightM3Color.withAlpha(accent, p)
                val slide = (1f - p) * 10f
                UiDraw.fillBox(ctx, x + w - padX - 3.5f + slide, ry + rh * 0.5f - 1.75f, 3.5f, 3.5f, dotCol, radius = 1.75f)
                val mw = measureFont(m.name, px, "Inter Medium", UiFontWeight.MEDIUM)
                drawFont(ctx, m.name, x + w - padX - 9f - mw + slide, ry + (rh - px) * 0.5f - 0.5f, px, textCol, "Inter Medium", UiFontWeight.MEDIUM, true)
                ry += rh
            }
            curY += h + 5f
            catIdx++
        }
    }

    // -------------------------------------------------------------------------
    // 2. FLOW — Wrapped rounded pills flowing right-to-left with smooth x/y glide
    // -------------------------------------------------------------------------
    private fun renderFlow(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float, dt: Float) {
        val px = max(7.5f, fontSize * 0.90f)
        val mods = visibleModules(true).sortedByDescending { measureFont(it.name, px, "Inter Medium", UiFontWeight.MEDIUM) }
        val maxLineW = 240f
        val gapX = 4f
        val gapY = 4f
        val pillH = px + 6f

        var curX = rightEdge
        var curY = topEdge
        var lineUsed = 0f

        for ((idx, m) in mods.withIndex()) {
            val a = animOf(m)
            val p = a.progress
            if (p <= 0.01f) continue
            val tw = measureFont(m.name, px, "Inter Medium", UiFontWeight.MEDIUM)
            val pw = tw + 16f
            if (lineUsed > 0f && lineUsed + gapX + pw > maxLineW) {
                curX = rightEdge
                curY += pillH + gapY
                lineUsed = 0f
            }
            val destX = curX - pw
            val destY = curY
            if (a.flowX.isNaN()) {
                a.flowX = destX + 18f
                a.flowY = destY
            } else {
                a.flowX = UiAnimation.expLerp(a.flowX, destX, 14f, dt)
                a.flowY = UiAnimation.expLerp(a.flowY, destY, 14f, dt)
            }
            val accent = if (colorMode == ThemeColorMode.DYNAMIC) MoonlightColorUtil.categoryColor(m.category) else themeColor(idx)
            val bg = ARGB.color((bgAlpha * p).roundToInt().coerceIn(0, 235), 16, 17, 24)
            val rx = a.flowX
            val ry = a.flowY
            UiDraw.fillBox(ctx, rx, ry, pw, pillH, bg, radius = pillH * 0.5f,
                borderColor = MoonlightM3Color.withAlpha(accent, 0.35f * p), borderWidth = 0.7f)
            UiDraw.fillBox(ctx, rx + 5f, ry + pillH * 0.5f - 2f, 4f, 4f, MoonlightM3Color.withAlpha(accent, p), radius = 2f)
            drawFont(ctx, m.name, rx + 11.5f, ry + (pillH - px) * 0.5f - 0.5f, px,
                MoonlightM3Color.withAlpha(0xFFFFFFFF.toInt(), p), "Inter Medium", UiFontWeight.MEDIUM, true)
            curX = destX - gapX
            lineUsed += pw + (if (lineUsed > 0f) gapX else 0f)
        }
    }

    // -------------------------------------------------------------------------
    // 3. NORMAL — Scale In / Move In / Slide In + Top/Side bar + BG + Suffix
    // -------------------------------------------------------------------------
    private fun renderNormal(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float) {
        val fam = fontChoice.family
        val wt = fontChoice.weight
        val px = fontSize
        val mods = visibleModules(true).sortedByDescending {
            measureFont(it.name + suffixString(normalSuffix, it), px, fam, wt)
        }
        val rowH = px + textHeight + 2f
        var y = topEdge + rowPadding * 0.25f

        for ((idx, m) in mods.withIndex()) {
            val p = animOf(m).progress
            if (p <= 0.01f) continue
            val nameStr = m.name
            val tagStr = suffixString(normalSuffix, m)
            val nameW = measureFont(nameStr, px, fam, wt)
            val fullW = nameW + if (tagStr.isNotEmpty()) measureFont(tagStr, px, fam, wt) else 0f
            val boxW = fullW + 6f + if (normalBar == NormalBar.SIDE) 2f else 0f
            val color = themeColor(idx)
            val xBase = rightEdge - boxW
            val slide = when (normalAnim) {
                NormalAnim.MOVE_IN, NormalAnim.SLIDE_IN -> (1f - MoonlightColorUtil.easeOutCubic(p)) * (boxW + 10f)
                NormalAnim.SCALE_IN -> 0f
            }
            val drawScale = if (normalAnim == NormalAnim.SCALE_IN) 0.72f + 0.28f * MoonlightColorUtil.easeOutBack(p) else 1f
            val rx = xBase + slide

            ctx.pose().pushMatrix()
            if (normalAnim == NormalAnim.SCALE_IN) {
                val ax = xBase + boxW * 0.5f
                val ay = y + rowH * 0.5f
                ctx.pose().translate(ax, ay)
                ctx.pose().scale(drawScale, drawScale)
                ctx.pose().translate(-ax, -ay)
            }
            if (background) {
                UiDraw.fillBox(ctx, rx, y, boxW, rowH, ARGB.color((bgAlpha * p).roundToInt().coerceIn(0, 255), 18, 18, 22))
            }
            if (normalBar == NormalBar.TOP && idx == 0) {
                UiDraw.fillBox(ctx, rx, y - 1f, boxW, 1.3f, MoonlightM3Color.withAlpha(color, p))
            }
            if (normalBar == NormalBar.SIDE) {
                UiDraw.fillBox(ctx, rx + boxW - 1.5f, y, 1.5f, rowH, MoonlightM3Color.withAlpha(color, p))
            }
            val ty = y + (rowH - px) * 0.5f - 0.5f
            drawFont(ctx, nameStr, rx + 3f, ty, px, MoonlightM3Color.withAlpha(color, p), fam, wt, true)
            if (tagStr.isNotEmpty()) {
                drawFont(ctx, tagStr, rx + 3f + nameW, ty, px, MoonlightM3Color.withAlpha(0xFFAAAAAA.toInt(), p), fam, wt, true)
            }
            ctx.pose().popMatrix()
            y += rowH * p
        }
    }

    // -------------------------------------------------------------------------
    // 4. HOT KEY — Floating HotKeys header + pill + detached square icon box
    // -------------------------------------------------------------------------
    private fun renderHotKey(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float) {
        val fam = fontChoice.family
        val wt = fontChoice.weight
        val px = fontSize
        val mods = visibleModules(true).sortedByDescending {
            measureFont(it.name + suffixString(normalSuffix, it), px, fam, wt)
        }
        val rowH = 13f
        val rad = hotKeyRadius
        var y = topEdge

        if (hotKeysDisplay) {
            val headerW = 88f
            val hx = rightEdge - headerW
            val bg = if (hotKeyBgMode == BgColorMode.DARK) ARGB.color(bgAlpha, 21, 21, 21) else MoonlightM3Color.swapAlpha(themeColor(0), bgAlpha / 255f)
            UiDraw.fillBox(ctx, hx, y, headerW, rowH, bg, radius = rad)
            UiDraw.fillBox(ctx, hx + 5f, y + 3.5f, 8f, 6f, MoonlightM3Color.withAlpha(themeColor(0), 0.9f), radius = 1.5f)
            drawFont(ctx, "HotKeys", hx + 16f, y + 2.5f, 8.5f, 0xFFFFFFFF.toInt(), "Inter SemiBold", UiFontWeight.SEMIBOLD, true)
            y += rowH + 3.5f
        }

        for ((idx, m) in mods.withIndex()) {
            val p = animOf(m).progress
            if (p <= 0.01f) continue
            val text = m.name + suffixString(normalSuffix, m)
            val tw = measureFont(text, px, fam, wt)
            val pillW = tw + 6f
            val iconBoxW = 13f
            val iconX = rightEdge - iconBoxW
            val pillX = iconX - 2f - pillW
            val color = themeColor(idx)
            val bg = if (hotKeyBgMode == BgColorMode.DARK) ARGB.color((bgAlpha * p).roundToInt(), 21, 21, 21)
            else MoonlightM3Color.swapAlpha(color, (bgAlpha / 255f) * p)

            ctx.pose().pushMatrix()
            val ax = rightEdge
            val ay = y + rowH * 0.5f
            ctx.pose().translate(ax, ay)
            ctx.pose().scale(p, p)
            ctx.pose().translate(-ax, -ay)

            UiDraw.fillBox(ctx, pillX, y, pillW, rowH, bg, radius = rad)
            UiDraw.fillBox(ctx, iconX, y, iconBoxW, rowH, bg, radius = rad)
            val dotCol = if (hotKeyIconStyle == HotKeyIconStyle.CATEGORY) MoonlightColorUtil.categoryColor(m.category) else color
            UiDraw.fillBox(ctx, iconX + 4.5f, y + 4.5f, 4f, 4f, MoonlightM3Color.withAlpha(dotCol, p), radius = 2f)
            drawFont(ctx, text, pillX + 3f, y + (rowH - px) * 0.5f - 0.5f, px, MoonlightM3Color.withAlpha(color, p), fam, wt, true)

            ctx.pose().popMatrix()
            y += rowH * hotKeyCount * p
        }
    }

    // -------------------------------------------------------------------------
    // 5. CLASSIC — Crisp rows with HLine, Item Height, BG alpha
    // -------------------------------------------------------------------------
    private fun renderClassic(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float) {
        val fam = fontChoice.family
        val wt = fontChoice.weight
        val px = fontSize
        val mods = visibleModules(true).sortedByDescending { measureFont(it.name, px, fam, wt) }
        val h = classicItemHeight
        var y = topEdge

        for ((idx, m) in mods.withIndex()) {
            val p = animOf(m).progress
            if (p <= 0.01f) continue
            val tagStr = cleanTag(m).let { if (it.isEmpty()) "" else " $it" }
            val nw = measureFont(m.name, px, fam, wt)
            val fullW = nw + if (tagStr.isNotEmpty()) measureFont(tagStr, px, fam, wt) else 0f
            val rowW = fullW + 6f
            val rx = rightEdge - rowW + (1f - p) * (rowW + 8f)
            val color = themeColor(idx)
            if (background) {
                UiDraw.fillBox(ctx, rx, y, rowW, h, ARGB.color((classicBgAlpha * p).roundToInt(), 0, 0, 0))
            }
            if (classicHLine) {
                UiDraw.fillBox(ctx, rx + rowW - 1.2f, y, 1.2f, h, MoonlightM3Color.withAlpha(color, p))
            }
            val ty = y + (h - px) * 0.5f - 0.5f
            drawFont(ctx, m.name, rx + 2.5f, ty, px, MoonlightM3Color.withAlpha(color, p), fam, wt, true)
            if (tagStr.isNotEmpty()) {
                drawFont(ctx, tagStr, rx + 2.5f + nw, ty, px, MoonlightM3Color.withAlpha(0xFFBBBBBB.toInt(), p), fam, wt, true)
            }
            y += h * p
        }
    }

    // -------------------------------------------------------------------------
    // 6. INK — Material 3 CIELAB Tonal Pills / Accent Bar / Text
    // -------------------------------------------------------------------------
    private fun renderInk(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float) {
        val fam = "Inter Medium"
        val px = 9.0f
        val mods = visibleModules(true).toMutableList()
        fun label(m: ClientModule): String {
            val s = m.name
            return if (inkLowercase) s.lowercase(Locale.ROOT) else s
        }
        when (inkSort) {
            InkSort.LONGEST -> mods.sortByDescending { measureFont(label(it), px, fam, UiFontWeight.MEDIUM) }
            InkSort.SHORTEST -> mods.sortBy { measureFont(label(it), px, fam, UiFontWeight.MEDIUM) }
            InkSort.ALPHABETICAL -> mods.sortBy { label(it) }
        }
        var y = topEdge
        val gap = inkRowSpacing
        val rowH = px + 4.5f

        for ((idx, m) in mods.withIndex()) {
            val p = animOf(m).progress
            if (p <= 0.01f) continue
            val lbl = label(m)
            val tw = measureFont(lbl, px, fam, UiFontWeight.MEDIUM)
            val pillW = tw + 11f
            val baseColor = when (inkColorMode) {
                InkColorMode.ACCENT -> themeColor(idx)
                InkColorMode.STATIC -> inkStaticColor.argb
                InkColorMode.FADE -> MoonlightColorUtil.fadeBetween(
                    inkStaticColor.argb, inkSecondColor.argb,
                    ((System.currentTimeMillis() + idx * 140L) % 2400L) / 1200f
                )
                InkColorMode.GRADIENT -> MoonlightColorUtil.gradientOffset(inkStaticColor.argb, inkSecondColor.argb, idx * 0.14)
                InkColorMode.RAINBOW -> MoonlightColorUtil.rainbow(idx, 3.5f, 0.7f, 1f)
                InkColorMode.CATEGORY -> MoonlightColorUtil.categoryColor(m.category)
            }
            val slide = if (inkAnim == InkAnim.SLIDE || inkAnim == InkAnim.SLIDE_FADE) (1f - MoonlightColorUtil.easeOutCubic(p)) * (pillW + 10f) else 0f
            val alpha = if (inkAnim == InkAnim.FADE || inkAnim == InkAnim.SLIDE_FADE) p else 1f
            val sc = if (inkAnim == InkAnim.SCALE) 0.78f + 0.22f * MoonlightColorUtil.easeOutBack(p) else 1f
            val rx = rightEdge - pillW + slide

            ctx.pose().pushMatrix()
            if (inkAnim == InkAnim.SCALE) {
                ctx.pose().translate(rx + pillW, y + rowH * 0.5f)
                ctx.pose().scale(sc, sc)
                ctx.pose().translate(-(rx + pillW), -(y + rowH * 0.5f))
            }
            when (inkStyle) {
                InkStyle.PILLS -> {
                    val container = MoonlightM3Color.withAlpha(MoonlightM3Color.primaryContainer(baseColor), 0.90f * alpha)
                    val onContainer = MoonlightM3Color.withAlpha(MoonlightM3Color.onPrimaryContainer(baseColor), alpha)
                    val outline = if (inkOutline) MoonlightM3Color.withAlpha(MoonlightM3Color.primary(baseColor), 0.45f * alpha) else 0
                    UiDraw.fillBox(ctx, rx, y, pillW, rowH, container, radius = rowH * 0.5f, borderColor = outline, borderWidth = if (inkOutline) 0.8f else 0f)
                    drawFont(ctx, lbl, rx + 5.5f, y + (rowH - px) * 0.5f - 0.5f, px, onContainer, fam, UiFontWeight.MEDIUM, inkTextShadow)
                }
                InkStyle.ACCENT_BAR -> {
                    UiDraw.fillBox(ctx, rx, y, pillW, rowH, MoonlightM3Color.withAlpha(MoonlightM3Color.SURFACE_CONTAINER_HIGH, 0.82f * alpha), radius = 3f)
                    UiDraw.fillBox(ctx, rx + pillW - 2f, y + 1.5f, 2f, rowH - 3f, MoonlightM3Color.withAlpha(MoonlightM3Color.primary(baseColor), alpha), radius = 1f)
                    drawFont(ctx, lbl, rx + 4.5f, y + (rowH - px) * 0.5f - 0.5f, px, MoonlightM3Color.withAlpha(MoonlightM3Color.ON_SURFACE, alpha), fam, UiFontWeight.MEDIUM, inkTextShadow)
                }
                InkStyle.TEXT -> {
                    drawFont(ctx, lbl, rx + 5.5f, y + (rowH - px) * 0.5f - 0.5f, px, MoonlightM3Color.withAlpha(MoonlightM3Color.primary(baseColor), alpha), fam, UiFontWeight.MEDIUM, inkTextShadow)
                }
            }
            ctx.pose().popMatrix()
            y += (rowH + gap) * p
        }
    }

    // -------------------------------------------------------------------------
    // 7. LUMEN — Lumen Regular font + exact SmoothAnimationTimer(100) slide
    // -------------------------------------------------------------------------
    private fun renderLumen(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float) {
        val fam = "Lumen Regular"
        val px = 9.0f
        fun disp(m: ClientModule): String {
            val t = cleanTag(m)
            return if (t.isEmpty()) m.name else "${m.name} §7$t"
        }
        val mods = visibleModules(true).sortedByDescending { measureFont(disp(it).replace(Regex("§."), ""), px, fam, UiFontWeight.REGULAR) }
        var h = 0f

        for (m in mods) {
            val value = animOf(m).lumenVal
            if (value <= 0.1f) continue
            val text = disp(m)
            val plain = text.replace(Regex("§."), "")
            val tw = measureFont(plain, px, fam, UiFontWeight.REGULAR)
            val rowH = value / 10f
            val slideX = tw * (value / 100f)
            val rx = rightEdge - slideX - 3f
            UiDraw.fillBox(ctx, rx, topEdge + h + 1f, tw + 3f, rowH, ARGB.color(100, 0, 0, 0))
            val alpha = (value / 100f).coerceIn(0f, 1f)
            if (alpha >= 0.05f) {
                val baseColor = if (lumenRainbow) {
                    val speedMs = max(1000f, (21f - lumenRainbowSpeed) * 1000f)
                    val hue = ((System.currentTimeMillis() + (-h * lumenRainbowOffset).toLong()) % speedMs.toLong()).toFloat() / speedMs
                    Color.HSBtoRGB(if (hue < 0f) hue + 1f else hue, 1f, 1f) or 0xFF000000.toInt()
                } else 0xFFFFFFFF.toInt()
                val col = MoonlightM3Color.swapAlpha(baseColor, min(1f, alpha + 0.03f))
                val nameW = drawFont(ctx, m.name, rx + 1f, topEdge + h + 0.5f, px, col, fam, UiFontWeight.REGULAR, true)
                val t = cleanTag(m)
                if (t.isNotEmpty()) {
                    drawFont(ctx, " $t", rx + 1f + nameW, topEdge + h + 0.5f, px, MoonlightM3Color.swapAlpha(0xFFAAAAAA.toInt(), alpha), fam, UiFontWeight.REGULAR, true)
                }
            }
            h += rowH
        }
    }

    // -------------------------------------------------------------------------
    // 8. EDGE — Southside smart varied-radius list + 6 color modes
    // -------------------------------------------------------------------------
    private fun renderEdge(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float, dt: Float) {
        val fam = "Inter Regular"
        val px = 8.5f
        val mods = visibleModules(true).sortedByDescending {
            measureFont(it.name + cleanTag(it).let { t -> if (t.isEmpty()) "" else " $t" }, px, fam, UiFontWeight.REGULAR)
        }
        val rowH = px + 3.5f
        var y = topEdge
        val size = mods.size

        for ((idx, m) in mods.withIndex()) {
            val a = animOf(m)
            a.edgeX = UiAnimation.expLerp(a.edgeX, if (m.enabled) 0f else 36f, 12f, dt)
            a.edgeY = UiAnimation.expLerp(a.edgeY, y, 14f, dt)
            if (!m.enabled && a.edgeX > 30f) continue
            val t = cleanTag(m)
            val fullText = if (t.isEmpty()) m.name else "${m.name} $t"
            val tw = measureFont(fullText, px, fam, UiFontWeight.REGULAR)
            val boxW = tw + 4.5f
            val rx = rightEdge - boxW + a.edgeX
            val ry = a.edgeY

            if (background) {
                var rTL = 0f; var rTR = 0f; var rBR = 0f; var rBL = 0f
                if (edgeRound) {
                    if (size == 1) {
                        rTL = 3f; rTR = 3f; rBR = 3f; rBL = 3f
                    } else {
                        val nextW = if (idx < size - 1) {
                            val nm = mods[idx + 1]
                            val nt = cleanTag(nm)
                            measureFont(if (nt.isEmpty()) nm.name else "${nm.name} $nt", px, fam, UiFontWeight.REGULAR) + 4.5f
                        } else 0f
                        if (idx == 0) { rTL = 3f; rTR = 3f; rBL = min(3f, max(0f, boxW - nextW)) }
                        if (idx == size - 1) { rBR = 3f; rBL = 3f }
                        else rBL = min(3f, max(0f, boxW - nextW))
                    }
                }
                UiDraw.fillCssBox(ctx, rx, ry, boxW, rowH, rTL, rTR, rBR, rBL, ARGB.color(100, 32, 32, 32))
            }
            val maybeY = ry + rowH * 0.5f
            val color = when (edgeColorMode) {
                EdgeColorMode.CUSTOM -> MoonlightColorUtil.gradientOffset(edgeColor1.argb, edgeColor2.argb,
                    abs(System.currentTimeMillis() / 100.0 * edgeSpeed) / 100.0 + maybeY / 50.0)
                EdgeColorMode.RAINBOW -> {
                    val hue = ((System.currentTimeMillis() / 10.0 * edgeSpeed + maybeY * 30.0) % 6000.0) / 6000.0
                    Color.HSBtoRGB(hue.toFloat(), 0.85f, 1f) or 0xFF000000.toInt()
                }
                EdgeColorMode.LIGHT_RAINBOW -> {
                    val hue = ((System.currentTimeMillis() / 10.0 * edgeSpeed + maybeY * 30.0) % 6000.0) / 6000.0
                    Color.HSBtoRGB(hue.toFloat(), 0.55f, 1f) or 0xFF000000.toInt()
                }
                EdgeColorMode.ASTOLFO -> MoonlightColorUtil.gradientOffset(0xFFFF3CEA.toInt(), 0xFF1BB3FF.toInt(),
                    abs(System.currentTimeMillis() / 100.0 * edgeSpeed) / 100.0 + maybeY / 50.0)
                EdgeColorMode.WEIRD -> MoonlightColorUtil.gradientOffset(0xFFFFB041.toInt(), 0xFF83FF5A.toInt(),
                    abs(System.currentTimeMillis() / 100.0 * edgeSpeed) / 100.0 + maybeY / 50.0)
                EdgeColorMode.VALENTINE -> MoonlightColorUtil.gradientOffset(0xFFFF69B4.toInt(), 0xFFFFD1DC.toInt(),
                    abs(System.currentTimeMillis() / 100.0 * edgeSpeed) / 100.0 + maybeY / 50.0)
            }
            val nw = drawFont(ctx, m.name, rx + 2.2f, ry + (rowH - px) * 0.5f - 0.5f, px, color, fam, UiFontWeight.REGULAR, true)
            if (t.isNotEmpty()) {
                drawFont(ctx, " $t", rx + 2.2f + nw, ry + (rowH - px) * 0.5f - 0.5f, px, 0xFFDDDDDD.toInt(), fam, UiFontWeight.REGULAR, true)
            }
            y += rowH
        }
    }

    // -------------------------------------------------------------------------
    // 9. SURGE — Blur backdrop + side/top line + scissor height wipe
    // -------------------------------------------------------------------------
    private fun renderSurge(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float, dt: Float) {
        val fam = if (surgeSmoothFont) "Surge Arial" else null
        val px = 9.0f
        val fontH = px + 1f
        val targetFullH = fontH + surgeGap
        val mods = visibleModules(true).sortedByDescending {
            measureFont(it.name + surgeSuffixString(it), px, fam, UiFontWeight.REGULAR)
        }
        var posY = topEdge
        var count = 0

        for (m in mods) {
            val a = animOf(m)
            val target = if (m.enabled) targetFullH else 0f
            val step = fontH * 9f * dt
            a.surgeY = if (a.surgeY < target) min(target, a.surgeY + step) else max(target, a.surgeY - step)
            val animY = a.surgeY
            if (!m.enabled && animY <= 0.1f) continue

            val sub = surgeSuffixString(m)
            val tw = measureFont(m.name + sub, px, fam, UiFontWeight.REGULAR)
            val width = tw + if (surgeSideLine) 4f else 2f
            val posX = rightEdge - width
            val topLineOff = if (surgeTopLine) 1f else 0f
            val color = when (surgeColorMode) {
                SurgeColorMode.STATIC -> surgeColor.argb
                SurgeColorMode.RAINBOW -> MoonlightColorUtil.rainbow(count, max(0.5f, surgeSpeed), 0.85f, 1f)
                SurgeColorMode.FADE -> MoonlightColorUtil.fadeBetween(
                    surgeColor.argb, MoonlightColorUtil.darker(surgeColor.argb, 0.45f),
                    ((System.currentTimeMillis() + count * 120L) % max(400L, (surgeSpeed * 1000f).toLong())).toFloat() / max(200f, surgeSpeed * 500f)
                )
                SurgeColorMode.BLEND -> MoonlightColorUtil.gradientOffset(surgeColor.argb, surgeSecondColor.argb,
                    (System.currentTimeMillis() / max(300.0, surgeSpeed * 1000.0)) + count * 0.12)
            }

            if (background) {
                if (surgeBlur) {
                    PharosHudSurface.drawDarkFrostedCard(ctx, posX - 1f, posY + topLineOff, width + 1f, animY, radius = 0f,
                        opacity = (surgeOpacity / 255f).coerceIn(0.05f, 0.9f), frostStrength = 0.42f, rimStrength = 0f, shadowSpread = 0f)
                } else {
                    UiDraw.fillBox(ctx, posX - 1f, posY + topLineOff, width + 1f, animY, ARGB.color(surgeOpacity, 0, 0, 0))
                }
            }
            if (surgeTopLine && count == 0) {
                UiDraw.fillBox(ctx, posX, posY, width, 1f, color)
            }
            if (surgeSideLine) {
                UiDraw.fillBox(ctx, rightEdge - 1f, posY, 1f, animY, color)
            }
            UiDraw.withCssScissor(ctx, posX - 1f, posY + topLineOff, width + 4f, animY) {
                val nw = drawFont(ctx, m.name, posX + 0.5f, posY + topLineOff + (animY - px) * 0.5f - 0.5f, px, color, fam, UiFontWeight.REGULAR, true)
                if (sub.isNotEmpty()) {
                    val subCol = if (surgeSuffixColor == SurgeSuffixColor.WHITE) 0xFFFFFFFF.toInt() else 0xFFAAAAAA.toInt()
                    drawFont(ctx, sub, posX + 0.5f + nw, posY + topLineOff + (animY - px) * 0.5f - 0.5f, px, subCol, fam, UiFontWeight.REGULAR, true)
                }
            }
            count++
            posY += animY
        }
    }

    // -------------------------------------------------------------------------
    // 10. MODERN — Exhibition font + camelCase split + 4s RGB wave
    // -------------------------------------------------------------------------
    private fun renderModern(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float) {
        val fam = "Exhibition"
        val px = 10.5f
        val mods = visibleModules(true).sortedByDescending {
            val t = cleanTag(it).let { s -> if (s.isEmpty()) "" else " $s" }
            measureFont(splitCamelCase(it.name) + t, px, fam, UiFontWeight.REGULAR)
        }
        val lineH = px + modernSpacing
        var y = topEdge

        for ((idx, m) in mods.withIndex()) {
            val raw = animOf(m).modernAlpha
            if (raw <= 0.01f) continue
            val alpha = MoonlightColorUtil.easeOutCubic(raw)
            val dispName = splitCamelCase(m.name)
            val tagStr = cleanTag(m).let { if (it.isEmpty()) "" else " $it" }
            val fullW = measureFont(dispName + tagStr, px, fam, UiFontWeight.REGULAR)
            val x = rightEdge - fullW + (1f - alpha) * (fullW + 18f)
            val col = if (modernRgb) {
                val phase = Math.floorMod(System.currentTimeMillis() - idx * 110L, 4000L)
                Color.HSBtoRGB(phase / 4000f, 1f, 1f) or 0xFF000000.toInt()
            } else themeColor(idx)
            val nw = drawFont(ctx, dispName, x, y, px, MoonlightM3Color.withAlpha(col, alpha), fam, UiFontWeight.REGULAR, true)
            if (tagStr.isNotEmpty()) {
                drawFont(ctx, tagStr, x + nw, y, px, MoonlightM3Color.withAlpha(0xFFAAAAAA.toInt(), alpha), fam, UiFontWeight.REGULAR, true)
            }
            y += lineH * alpha
        }
    }

    // -------------------------------------------------------------------------
    // 11. JELLO — Sigma 5 Jello ActiveMods (soft white text glow, no BG!)
    // -------------------------------------------------------------------------
    private fun renderJello(ctx: GuiGraphicsExtractor, rightEdge: Float, topEdge: Float) {
        val fam = "Jello Light"
        val px = jelloSize.px * 0.55f // tuned cleanly to GUI pixels
        val mods = visibleModules(true).sortedByDescending { measureFont(it.name, px, fam, UiFontWeight.REGULAR) }
        val lineH = px + 1.5f
        var y = topEdge

        for (m in mods) {
            val t = if (jelloAnimations) animOf(m).progress else if (m.enabled) 1f else 0f
            if (t <= 0.01f) continue
            val w = measureFont(m.name, px, fam, UiFontWeight.REGULAR)
            val sc = 0.86f + 0.14f * t
            val x = rightEdge - w
            val cy = y + px * 0.5f
            val glowAlpha = (0.36f * t * sqrt(min(1.2f, w * 2f / 63f))).coerceIn(0f, 0.5f)

            ctx.pose().pushMatrix()
            ctx.pose().translate(rightEdge - w * 0.5f, cy)
            ctx.pose().scale(sc, sc)
            ctx.pose().translate(-(rightEdge - w * 0.5f), -cy)

            // Soft luminous white text aura
            UiDraw.fillBox(ctx, x - 3f, y - 1.5f, w + 6f, px + 3f,
                ARGB.color((glowAlpha * 110f).roundToInt(), 255, 255, 255),
                radius = px * 0.5f,
                shadowColor = ARGB.color((glowAlpha * 180f).roundToInt(), 255, 255, 255),
                shadowBlur = 6.5f)
            drawFont(ctx, m.name, x, y, px, MoonlightM3Color.withAlpha(0xFFFFFFFF.toInt(), 0.95f * t), fam, UiFontWeight.REGULAR, false)

            ctx.pose().popMatrix()
            y += lineH * MoonlightColorUtil.easeInOutQuad(t)
        }
    }
}
