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
@file:Suppress("TooManyFunctions", "MagicNumber", "LongParameterList")

package net.ccbluex.liquidbounce.ui.vangogh

import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleClickGui
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.sounds.SoundEvents
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp

/**
 * Persistent state, canonical *Starry Night* tool registry, LiquidBounce module bridge,
 * 3-palette interpolator, live telemetry formatters, and gentle chime soundscape for
 * the Van Gogh 3D Impasto ClickGUI (`video梵高ui.mp4`).
 */
object VanGoghState {

    const val FONT_ITALIC = "VanGogh Serif"
    const val FONT_ROMAN = "VanGogh Serif Roman"

    // FX bitmask constants matching `vangogh_surface.fsh`
    const val FX_STARLIGHT = 1 shl 3
    const val FX_PARALLAX = 1 shl 4
    const val FX_PAINT_FLOW = 1 shl 5
    const val FX_TWINKLE = 1 shl 6
    const val FX_MOON_HALO = 1 shl 7
    const val FX_GOLD_SHEEN = 1 shl 8
    const val FX_VILLAGE_LIGHTS = 1 shl 9
    const val FX_DEEP_SKY = 1 shl 10
    const val FX_CLOUD_SWIRL = 1 shl 11
    const val FX_RIPPLES = 1 shl 12
    const val FX_MOON_ARC = 1 shl 13
    const val FX_BRUSH_LIGHT = 1 shl 14

    enum class Palette(val displayName: String, val zhName: String) {
        STARRY_COBALT("Starry Cobalt", "星夜钴蓝"),
        MIDNIGHT_CYPRESS("Midnight Cypress", "午夜丝柏"),
        IRIS_TWILIGHT("Iris Twilight", "鸢尾暮紫"),
    }

    enum class Tab(val dockSlot: Int, val title: String) {
        ALL(1, "All"),
        STATS(2, "Stats"),
        SCENE(3, "Scene"),
        MOTION(4, "Motion"),
        AUDIO(5, "Audio"),
    }

    class BuiltInTool(
        val id: String,
        val label: String,
        val zhLabel: String,
        val tab: Tab,
        var enabled: Boolean,
        var favorite: Boolean,
    )

    sealed class GridEntry {
        abstract val key: String
        abstract val displayLabel: String
        abstract val searchTokens: String
        abstract var isEnabled: Boolean
        abstract var isFavorite: Boolean
        open val clientModule: ClientModule? get() = null

        class BuiltIn(val tool: BuiltInTool) : GridEntry() {
            override val key: String get() = "vg:${tool.id}"
            override val displayLabel: String
                get() = if (UiLocalization.isChinese) tool.zhLabel else tool.label
            override val searchTokens: String
                get() = "${tool.label.lowercase(Locale.ROOT)} ${tool.zhLabel.lowercase(Locale.ROOT)}"
            override var isEnabled: Boolean
                get() = tool.enabled
                set(value) {
                    tool.enabled = value
                }
            override var isFavorite: Boolean
                get() = tool.favorite
                set(value) {
                    tool.favorite = value
                }
        }

        class ModuleEntry(val mod: ClientModule) : GridEntry() {
            override val key: String get() = "mod:${mod.name}"
            override val displayLabel: String
                get() = if (UiLocalization.isChinese) UiLocalization.moduleName(mod.name) else mod.name
            override val searchTokens: String
                get() = buildString {
                    val lowerName = mod.name.lowercase(Locale.ROOT)
                    append(lowerName).append(' ')
                    append(lowerName.replace(" ", "")).append(' ')
                    append(UiLocalization.moduleName(mod.name).lowercase(Locale.ROOT)).append(' ')
                    for (a in mod.aliases) {
                        val la = a.lowercase(Locale.ROOT)
                        append(la).append(' ')
                        append(la.replace(" ", "")).append(' ')
                    }
                    if (mod === ModuleClickGui) {
                        append("clickgui click gui 点击界面 功能菜单 界面 ")
                    }
                }
            override var isEnabled: Boolean
                get() = mod.running
                set(value) {
                    mod.enabled = value
                }
            override var isFavorite: Boolean
                get() = mod.name in favoriteModules
                set(value) {
                    if (value) favoriteModules.add(mod.name) else favoriteModules.remove(mod.name)
                }
            override val clientModule: ClientModule get() = mod
        }
    }

    // --- Canonical 32 tools matching video梵高ui.mp4 1:1 ---
    private val toolsById = LinkedHashMap<String, BuiltInTool>()

    private fun reg(id: String, label: String, zh: String, tab: Tab, on: Boolean, fav: Boolean): BuiltInTool {
        val t = BuiltInTool(id, label, zh, tab, on, fav)
        toolsById[id] = t
        return t
    }

    // Tab 2: Stats / HUD (8 items)
    val toolFrameRate = reg("frame_rate", "Frame Rate", "帧率", Tab.STATS, on = false, fav = true)
    val toolPlayTime = reg("play_time", "Play Time", "游玩时长", Tab.STATS, on = false, fav = false)
    val toolLocalTime = reg("local_time", "Local Time", "本地时间", Tab.STATS, on = false, fav = false)
    val toolFrameTime = reg("frame_time", "Frame Time", "帧耗时", Tab.STATS, on = false, fav = false)
    val toolFrameGraph = reg("frame_graph", "Frame Graph", "帧率曲线", Tab.STATS, on = false, fav = false)
    val toolCoordinates = reg("coordinates", "Coordinates", "坐标", Tab.STATS, on = false, fav = false)
    val toolTapCounter = reg("tap_counter", "Tap Counter", "点击计数", Tab.STATS, on = false, fav = false)
    val toolToday = reg("today", "Today", "今日日期", Tab.STATS, on = false, fav = false)

    // Tab 3: Scene / Sky (8 items)
    val toolStarlight = reg("starlight", "Starlight", "星光", Tab.SCENE, on = true, fav = true)
    val toolParallax = reg("parallax", "Parallax", "3D视差", Tab.SCENE, on = true, fav = false)
    val toolShootingStars = reg("shooting_stars", "Shooting Stars", "流星", Tab.SCENE, on = false, fav = true)
    val toolConstellations = reg("constellations", "Constellations", "星座连线", Tab.SCENE, on = false, fav = false)
    val toolMoonHalo = reg("moon_halo", "Moon Halo", "月晕", Tab.SCENE, on = true, fav = false)
    val toolGoldSheen = reg("gold_sheen", "Gold Sheen", "金箔光泽", Tab.SCENE, on = true, fav = false)
    val toolVillageLights = reg("village_lights", "Village Lights", "村落灯火", Tab.SCENE, on = true, fav = false)
    val toolDeepSky = reg("deep_sky", "Deep Sky", "深邃夜空", Tab.SCENE, on = true, fav = false)

    // Tab 4: Motion / Brush FX (8 items)
    val toolPaintFlow = reg("paint_flow", "Paint Flow", "油画笔触流动", Tab.MOTION, on = true, fav = true)
    val toolStardust = reg("stardust", "Stardust", "星尘尾迹", Tab.MOTION, on = false, fav = false)
    val toolRipples = reg("ripples", "Ripples", "涟漪", Tab.MOTION, on = true, fav = false)
    val toolTwinkle = reg("twinkle", "Twinkle", "星辰闪烁", Tab.MOTION, on = true, fav = false)
    val toolBrushLight = reg("brush_light", "Brush Light", "笔触流光", Tab.MOTION, on = true, fav = false)
    val toolLongTails = reg("long_tails", "Long Tails", "长彗尾", Tab.MOTION, on = true, fav = false)
    val toolMoonArc = reg("moon_arc", "Moon Arc", "新月弧光", Tab.MOTION, on = true, fav = false)
    val toolCloudSwirl = reg("cloud_swirl", "Cloud Swirl", "星云漩涡", Tab.MOTION, on = true, fav = false)

    // Tab 5: Audio / Ambience (8 items)
    val toolChimes = reg("chimes", "Chimes", "风铃音效", Tab.AUDIO, on = false, fav = false)
    val toolNightBreeze = reg("night_breeze", "Night Breeze", "夜风", Tab.AUDIO, on = false, fav = false)
    val toolDistantBells = reg("distant_bells", "Distant Bells", "远钟", Tab.AUDIO, on = false, fav = false)
    val toolSoftRain = reg("soft_rain", "Soft Rain", "微雨", Tab.AUDIO, on = false, fav = false)
    val toolEcho = reg("echo", "Echo", "空灵回声", Tab.AUDIO, on = false, fav = false)
    val toolLowOctave = reg("low_octave", "Low Octave", "低八度", Tab.AUDIO, on = false, fav = false)
    val toolStereo = reg("stereo", "Stereo", "立体声", Tab.AUDIO, on = true, fav = false)
    val toolMute = reg("mute", "Mute", "静音", Tab.AUDIO, on = false, fav = false)

    /**
     * Exact 15 row-major items on `All` (`⊞`) Page 1 matching frame `00:00.40` of `video梵高ui.mp4`:
     * Col 1: Starlight, Play Time, Stardust, Frame Time, Tap Counter
     * Col 2: Frame Rate, Shooting Stars, Chimes, Frame Graph, Today
     * Col 3: Parallax, Paint Flow, Local Time, Coordinates, Constellations
     */
    val allPage1Tools: List<BuiltInTool> = listOf(
        toolStarlight, toolFrameRate, toolParallax,
        toolPlayTime, toolShootingStars, toolPaintFlow,
        toolStardust, toolChimes, toolLocalTime,
        toolFrameTime, toolFrameGraph, toolCoordinates,
        toolTapCounter, toolToday, toolConstellations,
    )

    private val favoriteModules = HashSet<String>()

    // --- Persistent UI & Theme State ---
    var activeTab: Tab = Tab.ALL
    var activePalette: Palette = Palette.STARRY_COBALT
    var wMidnight: Float = 0f
    var wIris: Float = 0f

    var nocturneEnabled: Boolean = false
    var nocturneWeight: Float = 0f

    var favoritesOnly: Boolean = false
    var dockCollapsed: Boolean = false
    var zenMode: Boolean = false
    var minimizedToOrb: Boolean = false

    // Default 46% volume matching `46%` in video梵高ui.mp4!
    var audioVolume: Float = 0.46f

    // Window & Minimized Orb positions (normalized or virtual offsets)
    var windowOffsetX: Float = 0f
    var windowOffsetY: Float = 0f
    var orbInitialized: Boolean = false
    var orbNormX: Float = 0.61f
    var orbNormY: Float = 0.14f

    // Telemetry state
    private val sessionStartMs: Long = System.currentTimeMillis()
    var tapCount: Int = 0
    val frameMsHistory = FloatArray(48) { 16.6f }
    private var frameHistoryIdx: Int = 0
    var smoothedFrameMs: Float = 16.6f
    private var lastAmbientMs: Long = 0L

    private val timeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

    fun recordFrameDelta(dtSeconds: Float) {
        val ms = (dtSeconds * 1000f).coerceIn(0.5f, 200f)
        smoothedFrameMs += (ms - smoothedFrameMs) * 0.12f
        frameMsHistory[frameHistoryIdx] = ms
        frameHistoryIdx = (frameHistoryIdx + 1) % frameMsHistory.size

        // Smooth 0.6s exponential approach for 3-way palette weights & Nocturne dimming
        val targetMid = if (activePalette == Palette.MIDNIGHT_CYPRESS) 1f else 0f
        val targetIris = if (activePalette == Palette.IRIS_TWILIGHT) 1f else 0f
        val kPal = 1f - exp(-dtSeconds * 5.2f)
        wMidnight += (targetMid - wMidnight) * kPal
        wIris += (targetIris - wIris) * kPal
        if (abs(wMidnight - targetMid) < 0.001f) wMidnight = targetMid
        if (abs(wIris - targetIris) < 0.001f) wIris = targetIris

        val targetNoc = if (nocturneEnabled) 1f else 0f
        val kNoc = 1f - exp(-dtSeconds * 5.5f)
        nocturneWeight += (targetNoc - nocturneWeight) * kNoc
        if (abs(nocturneWeight - targetNoc) < 0.001f) nocturneWeight = targetNoc

        tickAmbientSoundscape()
    }

    fun cyclePalette() {
        activePalette = when (activePalette) {
            Palette.STARRY_COBALT -> Palette.MIDNIGHT_CYPRESS
            Palette.MIDNIGHT_CYPRESS -> Palette.IRIS_TWILIGHT
            Palette.IRIS_TWILIGHT -> Palette.STARRY_COBALT
        }
        playChime(pitchBase = 1.18f)
    }

    fun computeFxFlags(): Int {
        var f = 0
        if (toolStarlight.enabled) f = f or FX_STARLIGHT
        if (toolParallax.enabled) f = f or FX_PARALLAX
        if (toolPaintFlow.enabled) f = f or FX_PAINT_FLOW
        if (toolTwinkle.enabled) f = f or FX_TWINKLE
        if (toolMoonHalo.enabled) f = f or FX_MOON_HALO
        if (toolGoldSheen.enabled) f = f or FX_GOLD_SHEEN
        if (toolVillageLights.enabled) f = f or FX_VILLAGE_LIGHTS
        if (toolDeepSky.enabled) f = f or FX_DEEP_SKY
        if (toolCloudSwirl.enabled) f = f or FX_CLOUD_SWIRL
        if (toolRipples.enabled) f = f or FX_RIPPLES
        if (toolMoonArc.enabled) f = f or FX_MOON_ARC
        if (toolBrushLight.enabled) f = f or FX_BRUSH_LIGHT
        return f
    }

    /**
     * Returns `true` when [text] contains CJK ideographs, fullwidth forms, or any non-Latin glyph
     * absent from `EBGaramond12-Italic.ttf` so we seamlessly render the run through metric-matched
     * `Inter Medium` + `MiSans Medium` (`Music CJK Fallback`) without vertical baseline tearing or
     * oversized glyph overflow.
     */
    fun containsNonGaramondGlyph(text: String): Boolean {
        var i = 0
        val len = text.length
        while (i < len) {
            val cp = text.codePointAt(i)
            if (cp > 0x024F &&
                cp != 0x2022 && cp != 0x2026 &&
                cp != 0x2013 && cp != 0x2014 &&
                cp != 0x2018 && cp != 0x2019 &&
                cp != 0x201C && cp != 0x201D
            ) {
                return true
            }
            i += Character.charCount(cp)
        }
        return false
    }

    fun measureText(text: String, fontSize: Float): Float {
        if (text.isEmpty() || fontSize <= 0f) return 0f
        return if (containsNonGaramondGlyph(text)) {
            UiDraw.measureText(text, fontSize * 0.78f, weight = UiFontWeight.MEDIUM, customFamily = null)
        } else {
            UiDraw.measureText(text, fontSize, customFamily = FONT_ITALIC)
        }
    }

    fun drawText(
        ctx: GuiGraphicsExtractor,
        text: String,
        x: Float,
        y: Float,
        fontSize: Float,
        argb: Int,
        shadow: Boolean = false,
        underline: Boolean = false,
    ): Float {
        if (text.isEmpty() || fontSize <= 0f) return 0f
        return if (containsNonGaramondGlyph(text)) {
            UiDraw.drawText(
                ctx = ctx,
                text = text,
                x = x,
                y = y + fontSize * 0.03f,
                fontSizePx = fontSize * 0.78f,
                argb = argb,
                weight = UiFontWeight.MEDIUM,
                shadow = shadow,
                underline = underline,
                customFamily = null,
            )
        } else {
            UiDraw.drawText(
                ctx = ctx,
                text = text,
                x = x,
                y = y,
                fontSizePx = fontSize,
                argb = argb,
                shadow = shadow,
                underline = underline,
                customFamily = FONT_ITALIC,
            )
        }
    }

    fun fitText(text: String, maxWidth: Float, fontSize: Float): String {
        if (text.isEmpty() || maxWidth <= 2f) return ""
        if (measureText(text, fontSize) <= maxWidth) return text
        val ell = "..."
        val ellW = measureText(ell, fontSize)
        var cpCount = text.codePointCount(0, text.length)
        while (cpCount > 1) {
            cpCount--
            val endIdx = text.offsetByCodePoints(0, cpCount)
            val sub = text.substring(0, endIdx)
            if (measureText(sub, fontSize) + ellW <= maxWidth) {
                return sub + ell
            }
        }
        val firstEnd = text.offsetByCodePoints(0, 1.coerceAtMost(text.length))
        return text.substring(0, firstEnd)
    }

    fun entriesFor(tab: Tab, searchQuery: String): List<GridEntry> {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        val qCompact = q.replace(" ", "")
        val allModules = ModuleManager
            .sortedBy { it.name.lowercase(Locale.ROOT) }

        val rawList: List<GridEntry> = if (q.isNotEmpty()) {
            val builtIns = toolsById.values.map { GridEntry.BuiltIn(it) }
            val mods = allModules.map { GridEntry.ModuleEntry(it) }
            (builtIns + mods)
                .filter { entry ->
                    entry.searchTokens.contains(q) ||
                        (qCompact.isNotEmpty() && entry.searchTokens.contains(qCompact))
                }
                .sortedWith(
                    compareBy<GridEntry> { entry ->
                        val dispLower = entry.displayLabel.lowercase(Locale.ROOT)
                        val modLower = entry.clientModule?.name?.lowercase(Locale.ROOT) ?: dispLower
                        when {
                            modLower == q || modLower == qCompact || dispLower == q -> 0
                            modLower.startsWith(q) || modLower.startsWith(qCompact) || dispLower.startsWith(q) -> 1
                            else -> 2
                        }
                    }.thenBy { it.displayLabel.lowercase(Locale.ROOT) }
                )
        } else {
            when (tab) {
                Tab.ALL -> {
                    val p1 = allPage1Tools.map { GridEntry.BuiltIn(it) }
                    val restBuiltIn = toolsById.values
                        .filter { it !in allPage1Tools }
                        .map { GridEntry.BuiltIn(it) }
                    val mods = allModules.map { GridEntry.ModuleEntry(it) }
                    p1 + restBuiltIn + mods
                }
                Tab.STATS -> {
                    val b = toolsById.values.filter { it.tab == Tab.STATS }.map { GridEntry.BuiltIn(it) }
                    val m = allModules.filter {
                        it.category == ModuleCategories.COMBAT || it.category == ModuleCategories.MOVEMENT
                    }.map { GridEntry.ModuleEntry(it) }
                    b + m
                }
                Tab.SCENE -> {
                    val b = toolsById.values.filter { it.tab == Tab.SCENE }.map { GridEntry.BuiltIn(it) }
                    val m = allModules.filter {
                        it.category == ModuleCategories.RENDER
                    }.map { GridEntry.ModuleEntry(it) }
                    b + m
                }
                Tab.MOTION -> {
                    val b = toolsById.values.filter { it.tab == Tab.MOTION }.map { GridEntry.BuiltIn(it) }
                    val m = allModules.filter {
                        it.category == ModuleCategories.PLAYER || it.category == ModuleCategories.WORLD
                    }.map { GridEntry.ModuleEntry(it) }
                    b + m
                }
                Tab.AUDIO -> {
                    val b = toolsById.values.filter { it.tab == Tab.AUDIO }.map { GridEntry.BuiltIn(it) }
                    val m = allModules.filter {
                        it.category != ModuleCategories.COMBAT &&
                            it.category != ModuleCategories.MOVEMENT &&
                            it.category != ModuleCategories.RENDER &&
                            it.category != ModuleCategories.PLAYER &&
                            it.category != ModuleCategories.WORLD
                    }.map { GridEntry.ModuleEntry(it) }
                    b + m
                }
            }
        }

        return if (favoritesOnly) rawList.filter { it.isFavorite } else rawList
    }

    fun activeTelemetryLines(): List<Pair<String, String>> {
        val zh = UiLocalization.isChinese
        val out = ArrayList<Pair<String, String>>(8)
        if (toolFrameRate.enabled) {
            val fps = mc.fps.let { if (it > 0) it else (1000f / smoothedFrameMs.coerceAtLeast(1f)).toInt() }
            out.add((if (zh) toolFrameRate.zhLabel else "Frame Rate") to "$fps fps")
        }
        if (toolFrameTime.enabled) {
            out.add((if (zh) toolFrameTime.zhLabel else "Frame Time") to String.format(Locale.ROOT, "%.1f ms", smoothedFrameMs))
        }
        if (toolPlayTime.enabled) {
            val totalSec = ((System.currentTimeMillis() - sessionStartMs) / 1000L).coerceAtLeast(0L)
            val mins = totalSec / 60L
            val secs = totalSec % 60L
            out.add((if (zh) toolPlayTime.zhLabel else "Play Time") to String.format(Locale.ROOT, "%02d:%02d", mins, secs))
        }
        if (toolLocalTime.enabled) {
            out.add((if (zh) toolLocalTime.zhLabel else "Local Time") to LocalTime.now().format(timeFormatter))
        }
        if (toolCoordinates.enabled) {
            val p = mc.player
            val coord = if (p != null) {
                String.format(Locale.ROOT, "%.0f, %.0f, %.0f", p.x, p.y, p.z)
            } else {
                if (zh) "圣雷米 43.79N" else "Saint-Remy 43.79N"
            }
            out.add((if (zh) toolCoordinates.zhLabel else "Coordinates") to coord)
        }
        if (toolTapCounter.enabled) {
            out.add((if (zh) "点击" else "Taps") to tapCount.toString())
        }
        if (toolToday.enabled) {
            out.add((if (zh) toolToday.zhLabel else "Today") to LocalDate.now().format(dateFormatter))
        }
        return out
    }

    fun playChime(pitchBase: Float = 1.0f) {
        if (toolMute.enabled || audioVolume <= 0.01f) return
        val vol = (audioVolume * 0.42f).coerceIn(0f, 1f)
        val octaveMul = if (toolLowOctave.enabled) 0.68f else 1.0f
        val finalPitch = (pitchBase * octaveMul).coerceIn(0.5f, 2.0f)
        runCatching {
            val event = if (toolDistantBells.enabled && !toolChimes.enabled) {
                SoundEvents.BELL_RESONATE
            } else {
                SoundEvents.AMETHYST_BLOCK_CHIME
            }
            mc.soundManager.play(SimpleSoundInstance.forUI(event, finalPitch, vol))
            if (toolEcho.enabled) {
                mc.soundManager.play(SimpleSoundInstance.forUI(event, finalPitch * 1.12f, vol * 0.36f))
            }
        }
    }

    private fun tickAmbientSoundscape() {
        if (toolMute.enabled || audioVolume <= 0.02f) return
        val anyAmbient = toolDistantBells.enabled || toolSoftRain.enabled || toolNightBreeze.enabled
        if (!anyAmbient) return
        val now = System.currentTimeMillis()
        if (now - lastAmbientMs < 4200L) return
        lastAmbientMs = now
        val vol = (audioVolume * 0.16f).coerceIn(0f, 0.5f)
        val oct = if (toolLowOctave.enabled) 0.65f else 0.92f
        runCatching {
            when {
                toolDistantBells.enabled ->
                    mc.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.BELL_RESONATE, 0.78f * oct, vol))
                toolSoftRain.enabled ->
                    mc.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.WEATHER_RAIN, 0.85f * oct, vol * 0.7f))
                toolNightBreeze.enabled ->
                    mc.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 0.62f * oct, vol))
            }
        }
    }
}
