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

import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.util.Util
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Native Wandering Earth I / II / III narration-style Title Screen overlay.
 *
 * Visual language drawn directly from the films' FUI / caption card system (ZERO humans):
 * - Classic 4px crimson vertical bar (`#E11919`) countdown card (WE2 narration layout)
 * - UEG / Navigator ISS header & UTC/Beijing mission clock
 * - Animated `550W` <-> `MOSS` flip emblem & live quantum telemetry footer
 * - Sharp corner-ticked rectangular FUI navigation controls
 * - WE3-GRID modular index & clickable 4-scene background selector:
 *     01: Earth En Route to Alpha Centauri
 *     02: Jupiter Gravity Crisis
 *     03: MOSS / 550W Optical Core
 *     04: 550A & Black Hole Horizon (WE3-GRID)
 */
object WanderingEarthTitleOverlay {

    data class Rect(val x: Float, val y: Float, val w: Float, val h: Float) {
        fun contains(px: Float, py: Float): Boolean = px >= x && px <= x + w && py >= y && py <= y + h
    }

    data class NavButton(
        val id: String,
        val labelCn: String,
        val labelEn: String,
        val accentRed: Boolean = false,
        val action: () -> Unit,
    )

    private data class CountdownTarget(
        val titleCn: String,
        val titleEnLine1: String,
        val titleEnLine2Prefix: String,
        val targetDateTime: LocalDateTime,
    )

    private val SCENE_LABELS = arrayOf(
        "01 / 量子苏醒 · 550W (00:00)",
        "02 / 集结与倒计时 · COUNTDOWN (00:10)",
        "03 / 太空电梯与方舟 · ARK STATION (00:20)",
        "04 / 行星发动机点火 · IGNITION (00:52)",
        "05 / 地球启航 · 2500 YEARS (01:36)",
    )

    private val SCENE_TELEMETRY = arrayOf(
        "第一幕 00:00 · 550W 量子核心自检上线 · 全球监测雷达阵列全频段扫描",
        "第二幕 00:10 · 黎明天际线与地下城集结 · 全球联合同步倒计时归零",
        "第三幕 00:20 · 太空电梯全推力点火 · 穿越大气层对接轨道环与方舟空间站",
        "第四幕 00:52 · 10,000 座重聚变行星发动机蓝焰齐燃 · 光柱刺穿苍穹",
        "第五幕 01:36 · 地球正式脱离太阳系 · 两千五百年流浪航程 · 航向半人马座 α",
    )

    private val COUNTDOWN_TARGETS = listOf(
        CountdownTarget(
            titleCn = "距《流浪地球3》上映",
            titleEnLine1 = "THE WANDERING EARTH III",
            titleEnLine2Prefix = "IN",
            targetDateTime = LocalDateTime.of(2027, 2, 6, 0, 0),
        ),
        CountdownTarget(
            titleCn = "距木星引力危机",
            titleEnLine1 = "JUPITER GRAVITY CRISIS",
            titleEnLine2Prefix = "IN",
            targetDateTime = LocalDateTime.of(2075, 2, 15, 0, 0),
        ),
        CountdownTarget(
            titleCn = "距太阳氦闪",
            titleEnLine1 = "THE SOLAR HELIUM FLASH",
            titleEnLine2Prefix = "IN",
            targetDateTime = LocalDateTime.of(2078, 1, 1, 0, 0),
        ),
        CountdownTarget(
            titleCn = "距抵达比邻星",
            titleEnLine1 = "ARRIVAL AT ALPHA CENTAURI",
            titleEnLine2Prefix = "IN",
            targetDateTime = LocalDateTime.of(2500, 1, 1, 0, 0),
        ),
    )

    private val CLOCK_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy.MM.dd  HH:mm:ss")
    private val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

    // Brand colors matched to Wandering Earth I / II / III official UI & posters
    private const val COLOR_CRIMSON = 0xFFE11919.toInt()
    private const val COLOR_CRIMSON_SOFT = 0x44E11919
    private const val COLOR_WE3_RED = 0xFFD93317.toInt()
    private const val COLOR_WE3_CYAN = 0xFF1DA1B4.toInt()
    private const val COLOR_WHITE = 0xFFF4F6F8.toInt()
    private const val COLOR_MUTED = 0xFF9FB0BC.toInt()
    private const val COLOR_DIM = 0xFF6B7C88.toInt()
    private const val COLOR_RULE = 0x38DCEBF2
    private const val COLOR_BTN_BG = 0x8A081016.toInt()
    private const val COLOR_BTN_HOVER = 0xC4101C24.toInt()

    private var targetIndex = 0
    private val btnHover = HashMap<String, Float>()
    private val btnRects = HashMap<String, Rect>()
    private val sceneRects = Array(5) { Rect(0f, 0f, 0f, 0f) }
    private var countdownRect = Rect(0f, 0f, 0f, 0f)
    private var layoutToggleRect = Rect(0f, 0f, 0f, 0f)
    private var bgToggleRect = Rect(0f, 0f, 0f, 0f)
    private var basicModeRect = Rect(0f, 0f, 0f, 0f)

    fun render(
        ctx: GuiGraphicsExtractor,
        virtualW: Float,
        virtualH: Float,
        vx: Float,
        vy: Float,
        dt: Float,
        accountName: String,
        buttons: List<NavButton>,
    ) {
        val marginX = 76f
        val nowMs = Util.getMillis()
        val nowSec = nowMs * 0.001f
        val activeScene = TitleBackgroundRenderer.currentWeScene()

        // Subtle outer cinema frame rules (top & bottom hairline)
        UiDraw.fillBox(ctx, marginX, 44f, virtualW - marginX * 2f, 1f, COLOR_RULE)
        UiDraw.fillBox(ctx, marginX, virtualH - 84f, virtualW - marginX * 2f, 1f, COLOR_RULE)

        // 1) Top-left: UEG Emblem + Navigator ISS Header + Live Mission Clock
        renderTopLeftHeader(ctx, marginX, 58f, accountName)

        // 2) Top-right: WE3-GRID 5x7 indicator + Utility actions
        renderTopRightBar(ctx, virtualW - marginX, 58f, vx, vy, nowSec, activeScene)

        // 3) Hero Narration Countdown Card (WE2 iconic 4px crimson vertical rule layout)
        renderCountdownCard(ctx, marginX, 210f, nowSec)

        // 4) Sharp corner-tick FUI navigation stack
        var by = 456f
        val bw = 396f
        val bh = 64f
        val gap = 14f
        for (btn in buttons) {
            val rect = Rect(marginX, by, bw, bh)
            btnRects[btn.id] = rect
            val hovered = rect.contains(vx, vy)
            val prev = btnHover[btn.id] ?: 0f
            val target = if (hovered) 1f else 0f
            val next = prev + ((target - prev) * (dt * 12f).coerceIn(0f, 1f))
            btnHover[btn.id] = next
            drawFuiButton(ctx, rect, btn, next)
            by += bh + gap
        }

        // 5) Right-edge subtle orbital reticle / 550W <-> MOSS flip emblem
        renderRightTelemetryEmblem(ctx, virtualW - marginX - 240f, virtualH - 220f, nowSec, activeScene)

        // 6) Bottom telemetry narration line + clickable 4-scene selector bar
        renderBottomBar(ctx, marginX, virtualW, virtualH - 72f, vx, vy, activeScene, nowSec)
    }

    private fun renderTopLeftHeader(ctx: GuiGraphicsExtractor, x: Float, y: Float, accountName: String) {
        // Minimal South-Pole UEG emblem square
        UiDraw.fillBox(ctx, x, y + 4f, 42f, 42f, 0xCC0A141C.toInt(), borderColor = COLOR_WE3_CYAN, borderWidth = 1f)
        UiDraw.fillBox(ctx, x + 11f, y + 15f, 20f, 20f, 0x00000000, radius = 10f, borderColor = COLOR_WHITE, borderWidth = 1.6f)
        UiDraw.fillBox(ctx, x + 19f, y + 23f, 4f, 4f, COLOR_CRIMSON, radius = 2f)

        val tx = x + 58f
        UiDraw.drawText(ctx, "联合政府  UEG  ·  领航员号国际空间站", tx, y + 4f, 19f, COLOR_WHITE, UiFontWeight.SEMIBOLD)
        val clock = LocalDateTime.now(SHANGHAI_ZONE).format(CLOCK_FMT)
        val bgMode = WanderingEarthVideoBackground.sourceLabel()
        UiDraw.drawText(ctx, "NAVIGATOR ISS  |  BEIJING $clock  |  $bgMode  |  OPERATOR: $accountName", tx, y + 29f, 13.5f, COLOR_MUTED, UiFontWeight.REGULAR)
    }

    private fun renderTopRightBar(
        ctx: GuiGraphicsExtractor,
        rightX: Float,
        y: Float,
        vx: Float,
        vy: Float,
        nowSec: Float,
        activeScene: Int,
    ) {
        // Compact WE3-GRID 5x3 module matrix
        val cell = 6f
        val gap = 2f
        val gx = rightX - (5 * cell + 4 * gap)
        val gy = y + 6f
        val pulseIdx = ((nowSec * 1.4f).toInt() + activeScene * 3) % 15
        for (r in 0 until 3) {
            for (c in 0 until 5) {
                val idx = r * 5 + c
                val col = when {
                    idx == pulseIdx -> COLOR_WE3_RED
                    idx == (pulseIdx + 5) % 15 -> COLOR_WE3_CYAN
                    else -> 0x339FB0BC
                }
                UiDraw.fillBox(ctx, gx + c * (cell + gap), gy + r * (cell + gap), cell, cell, col)
            }
        }
        UiDraw.drawText(ctx, "WE3-GRID", gx - 88f, y + 8f, 13f, COLOR_MUTED, UiFontWeight.MEDIUM)

        // Subtle clickable utility pills below the grid
        val uy = y + 42f
        val pBasic = Rect(rightX - 88f, uy, 88f, 28f)
        val pBg = Rect(pBasic.x - 10f - 88f, uy, 88f, 28f)
        val pLayout = Rect(pBg.x - 10f - 88f, uy, 88f, 28f)
        basicModeRect = pBasic
        bgToggleRect = pBg
        layoutToggleRect = pLayout
        drawUtilPill(ctx, pBasic, "基础菜单", vx, vy)
        drawUtilPill(ctx, pBg, "切换背景", vx, vy)
        drawUtilPill(ctx, pLayout, "切换布局", vx, vy)
    }

    private fun drawUtilPill(ctx: GuiGraphicsExtractor, rect: Rect, lbl: String, vx: Float, vy: Float) {
        val hov = rect.contains(vx, vy)
        UiDraw.fillBox(
            ctx, rect.x, rect.y, rect.w, rect.h,
            if (hov) COLOR_BTN_HOVER else COLOR_BTN_BG,
            borderColor = if (hov) COLOR_WE3_CYAN else COLOR_RULE,
            borderWidth = 1f,
        )
        val tw = UiDraw.measureText(lbl, 13f, UiFontWeight.MEDIUM)
        UiDraw.drawText(ctx, lbl, rect.x + (rect.w - tw) * 0.5f, rect.y + 7f, 13f, if (hov) COLOR_WHITE else COLOR_MUTED, UiFontWeight.MEDIUM)
    }

    private fun renderCountdownCard(ctx: GuiGraphicsExtractor, x: Float, y: Float, nowSec: Float) {
        val target = COUNTDOWN_TARGETS[targetIndex]
        val now = LocalDateTime.now(SHANGHAI_ZONE)
        val dur = Duration.between(now, target.targetDateTime)
        val secs = dur.seconds.coerceAtLeast(0L)
        val days = secs / 86_400L
        val hrs = (secs % 86_400L) / 3_600L
        val mins = (secs % 3_600L) / 60L
        val s = secs % 60L

        // Top eyebrow label
        UiDraw.drawText(ctx, "流浪地球计划 · PLANETARY TELEMETRY  (点击切换倒计时目标)", x, y - 28f, 13.5f, COLOR_MUTED, UiFontWeight.REGULAR)

        // Headline row ("距《流浪地球3》上映")
        UiDraw.drawText(ctx, target.titleCn, x, y, 42f, COLOR_WHITE, UiFontWeight.BOLD)

        // Classic 4px crimson vertical bar (exact WE2 caption card geometry!)
        val barY = y + 58f
        val barPulse = 0.85f + 0.15f * sin(nowSec * 3.0f)
        UiDraw.fillBox(ctx, x, barY, 5f, 118f, COLOR_CRIMSON)
        UiDraw.fillBox(ctx, x - 3f, barY, 11f, 118f, (((barPulse * 38f).toInt()) shl 24) or 0xE11919)

        val bx = x + 20f
        UiDraw.drawText(ctx, "还剩", bx, barY + 24f, 34f, COLOR_WHITE, UiFontWeight.BOLD)
        val numStr = days.toString()
        val numW = UiDraw.measureText(numStr, 96f, UiFontWeight.BOLD)
        UiDraw.drawText(ctx, numStr, bx + 84f, barY - 12f, 96f, COLOR_CRIMSON, UiFontWeight.BOLD)
        UiDraw.drawText(ctx, "天", bx + 92f + numW, barY + 24f, 34f, COLOR_WHITE, UiFontWeight.BOLD)

        val hms = String.format("%02d:%02d:%02d", hrs, mins, s)
        UiDraw.drawText(ctx, target.titleEnLine1, bx, barY + 78f, 18f, COLOR_WHITE, UiFontWeight.SEMIBOLD)
        UiDraw.drawText(ctx, "${target.titleEnLine2Prefix} $days DAYS  ·  $hms  UTC+8", bx, barY + 101f, 15.5f, COLOR_MUTED, UiFontWeight.MEDIUM)

        countdownRect = Rect(x - 6f, y - 32f, 540f, 218f)
    }

    private fun drawFuiButton(ctx: GuiGraphicsExtractor, rect: Rect, btn: NavButton, hover: Float) {
        val accent = if (btn.accentRed) COLOR_CRIMSON else COLOR_WE3_CYAN
        val fill = if (hover > 0.01f) COLOR_BTN_HOVER else COLOR_BTN_BG
        UiDraw.fillBox(ctx, rect.x, rect.y, rect.w, rect.h, fill, borderColor = if (hover > 0.1f) accent else COLOR_RULE, borderWidth = 1f)

        // Horizontal sweep fill on hover
        if (hover > 0.01f) {
            val sweepW = rect.w * hover
            val sweepCol = if (btn.accentRed) 0x2AE11919 else 0x281DA1B4
            UiDraw.fillBox(ctx, rect.x, rect.y, sweepW, rect.h, sweepCol)
            UiDraw.fillBox(ctx, rect.x, rect.y, 3.5f, rect.h, accent)
        } else {
            UiDraw.fillBox(ctx, rect.x, rect.y, 2.5f, rect.h, 0x88DCEBF2.toInt())
        }

        // Sharp outer corner ticks
        val tk = 8f
        val tc = if (hover > 0.1f) accent else 0xAAFFFFFF.toInt()
        UiDraw.fillBox(ctx, rect.x + rect.w - tk, rect.y, tk, 1.5f, tc)
        UiDraw.fillBox(ctx, rect.x + rect.w - 1.5f, rect.y, 1.5f, tk, tc)
        UiDraw.fillBox(ctx, rect.x + rect.w - tk, rect.y + rect.h - 1.5f, tk, 1.5f, tc)
        UiDraw.fillBox(ctx, rect.x + rect.w - 1.5f, rect.y + rect.h - tk, 1.5f, tk, tc)

        val textShift = hover * 8f
        UiDraw.drawText(ctx, btn.labelCn, rect.x + 22f + textShift, rect.y + 11f, 22f, COLOR_WHITE, UiFontWeight.SEMIBOLD)
        UiDraw.drawText(ctx, btn.labelEn, rect.x + 22f + textShift, rect.y + 38f, 12.5f, if (hover > 0.2f) accent else COLOR_MUTED, UiFontWeight.MEDIUM)
    }

    private fun renderRightTelemetryEmblem(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        nowSec: Float,
        activeScene: Int,
    ) {
        // Iconic 550W <-> MOSS periodic flip label
        val flipPhase = sin(nowSec * 0.65f)
        val isMoss = flipPhase < 0f
        val scaleAlpha = abs(cos(nowSec * 0.65f)).coerceIn(0.25f, 1f)
        val txt = if (isMoss) "MOSS" else "550W"
        val txtCol = (((scaleAlpha * 255f).toInt()) shl 24) or (if (isMoss) 0xE11919 else 0xF4F6F8)

        UiDraw.drawText(ctx, txt, x + 120f, y, 36f, txtCol, UiFontWeight.BOLD)
        UiDraw.fillBox(ctx, x + 120f, y + 40f, 36f, 2.5f, COLOR_CRIMSON)
        UiDraw.fillBox(ctx, x + 158f, y + 40f, 76f, 2.5f, 0x66F4F6F8)

        val label = if (activeScene == 0) "OPTICAL CORE ONLINE" else "QUANTUM VOL. 8192"
        UiDraw.drawText(ctx, label, x + 120f, y + 52f, 12.5f, COLOR_DIM, UiFontWeight.MEDIUM)
    }

    private fun renderBottomBar(
        ctx: GuiGraphicsExtractor,
        x: Float,
        virtualW: Float,
        y: Float,
        vx: Float,
        vy: Float,
        activeScene: Int,
        nowSec: Float,
    ) {
        val statusDot = if ((nowSec * 2f).toInt() % 2 == 0) COLOR_CRIMSON else COLOR_CRIMSON_SOFT
        UiDraw.fillBox(ctx, x, y + 10f, 8f, 8f, statusDot, radius = 4f)
        val safeIdx = activeScene.coerceIn(0, SCENE_TELEMETRY.lastIndex)
        UiDraw.drawText(ctx, SCENE_TELEMETRY[safeIdx], x + 18f, y + 5f, 15f, COLOR_MUTED, UiFontWeight.MEDIUM)

        // Clickable Act 01..05 pills on bottom-right synced to WanderingEarth_Master_Edit.mp4
        val pw = 104f
        val gap = 7f
        val totalW = 5 * pw + 4 * gap
        var sx = virtualW - x - totalW
        for (i in 0 until 5) {
            val rect = Rect(sx, y, pw, 28f)
            sceneRects[i] = rect
            val active = i == safeIdx
            val hov = rect.contains(vx, vy)
            UiDraw.fillBox(
                ctx, rect.x, rect.y, rect.w, rect.h,
                if (active) 0xCC160808.toInt() else if (hov) COLOR_BTN_HOVER else COLOR_BTN_BG,
                borderColor = if (active) COLOR_CRIMSON else if (hov) COLOR_WE3_CYAN else COLOR_RULE,
                borderWidth = 1f,
            )
            val shortLbl = when (i) {
                0 -> "01 550W"
                1 -> "02 倒计时"
                2 -> "03 太空电梯"
                3 -> "04 发动机"
                else -> "05 启航"
            }
            val tw = UiDraw.measureText(shortLbl, 12.5f, UiFontWeight.MEDIUM)
            UiDraw.drawText(
                ctx, shortLbl,
                rect.x + (rect.w - tw) * 0.5f, rect.y + 7f, 12.5f,
                if (active) COLOR_WHITE else COLOR_MUTED,
                UiFontWeight.MEDIUM,
            )
            sx += pw + gap
        }

        // Subtle scene caption above pills
        val caption = SCENE_LABELS[safeIdx]
        val cw = UiDraw.measureText(caption, 12.5f, UiFontWeight.MEDIUM)
        UiDraw.drawText(ctx, caption, virtualW - x - cw, y - 24f, 12.5f, COLOR_DIM, UiFontWeight.MEDIUM)
    }

    fun handleClick(
        vx: Float,
        vy: Float,
        buttons: List<NavButton>,
        onToggleLayout: () -> Unit,
        onCycleBackground: () -> Unit,
        onBasicMode: () -> Unit,
        onToast: (String) -> Unit,
    ): Boolean {
        if (countdownRect.contains(vx, vy)) {
            targetIndex = (targetIndex + 1) % COUNTDOWN_TARGETS.size
            onToast("倒计时目标：${COUNTDOWN_TARGETS[targetIndex].titleCn}")
            return true
        }
        if (layoutToggleRect.contains(vx, vy)) {
            onToggleLayout()
            return true
        }
        if (bgToggleRect.contains(vx, vy)) {
            onCycleBackground()
            return true
        }
        if (basicModeRect.contains(vx, vy)) {
            onBasicMode()
            return true
        }
        for (i in 0 until 5) {
            if (sceneRects[i].contains(vx, vy)) {
                TitleBackgroundRenderer.selectWeScene(i)
                onToast(SCENE_LABELS[i])
                return true
            }
        }
        for (btn in buttons) {
            val r = btnRects[btn.id] ?: continue
            if (r.contains(vx, vy)) {
                btn.action.invoke()
                return true
            }
        }
        return false
    }
}
