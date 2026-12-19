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
 *
 * Ported from Matr1ze/NeoRaven `StrengthTimerModule` (GPLv3):
 * https://github.com/Matr1ze/NeoRaven
 */

package net.ccbluex.liquidbounce.features.module.modules.render.m3progress

import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.material.Theme
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.Anim
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.Ease
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.Typeface
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.UI
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.world.effect.MobEffects
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Strength Timer (`力量计时`) — centered Material 3 circular wavy countdown ring driven by
 * the player's active Strength potion effect, with an optional centered `m:ss` dark pill.
 *
 * Ported from NeoRaven's `StrengthTimerModule` (`M3WavyProgress` + `M3WavyShape`) with a pure
 * `NativeImage` / `DynamicTexture` analytical SDF renderer (zero `java.awt.Graphics2D`,
 * compatible with desktop GL, Vulkan, and PojavLauncher Android).
 */
object ModuleStrengthTimer : ClientModule(
    name = "StrengthTimer",
    category = ModuleCategories.RENDER,
    aliases = listOf("Strength", "StrengthRing", "力量计时"),
) {

    val size by float("Size", 64.0f, 32.0f..128.0f, "px")
    val thickness by float("Thickness", 4.0f, 1.0f..8.0f)
    val showTime by boolean("ShowTime", true)
    val followTheme by boolean("FollowTheme", true)
    val primaryColor by color("PrimaryColor", Color4b(0x67, 0x50, 0xA4, 255))
    val trackColor by color("TrackColor", Color4b(0xE8, 0xDE, 0xF8, 255))
    val offsetX by float("OffsetX", 0.0f, -300.0f..300.0f, "px")
    val offsetY by float("OffsetY", 0.0f, -200.0f..200.0f, "px")
    val preview by boolean("Preview", false)

    // Register the always-running overlay layer so disable fade-out completes smoothly
    @Suppress("unused")
    val layer: StrengthTimerLayer = StrengthTimerLayer

    override fun onDisabled() {
        // Keep last state briefly while StrengthTimerLayer animates the fade-out to 0
    }
}

/**
 * Standalone [EventListener] mirroring `TargetHudLayer` so the M3 wavy ring completes its
 * smooth disable / effect-expiry fade-out instead of vanishing abruptly when the module stops.
 */
object StrengthTimerLayer : EventListener {

    private const val PILL_BG_RGB = 0x00080C14
    private const val PILL_BG_ALPHA = 0xF0
    private const val FADE_IN_MS = 220.0f
    private const val FADE_OUT_MS = 160.0f
    private const val PREVIEW_CYCLE_SECONDS = 12.0
    private const val PREVIEW_TOTAL_SECONDS = 45.0

    private val ring = M3WavyProgress(
        initialSize = 64.0,
        initialThickness = 4.0,
    )
    private val revealAnim = Anim(0.0f)

    private var lastAnimNanos: Long = 0L
    private var previewEpochNanos: Long = 0L
    private var wasPreview: Boolean = false

    private var totalTicks: Int = 0
    private var remainingTicks: Int = 0
    private var lastAmplifier: Int = Int.MIN_VALUE
    private var lastLabel: String = ""
    private var hasEverShown: Boolean = false

    private fun resetEffectState() {
        totalTicks = 0
        remainingTicks = 0
        lastAmplifier = Int.MIN_VALUE
        wasPreview = false
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        resetEffectState()
        lastLabel = ""
        hasEverShown = false
        revealAnim.set(0.0f)
        lastAnimNanos = 0L
        previewEpochNanos = 0L
        ring.release()
    }

    @Suppress("unused")
    private val overlayRenderHandler = handler<OverlayRenderEvent> { event ->
        ring.tickDeferredRelease()

        val player = mc.player
        val level = mc.level
        if (player == null || level == null || mc.gui.hud.isHidden || mc.gui.overlay() != null) {
            lastAnimNanos = 0L
            if (player == null || level == null) {
                resetEffectState()
                revealAnim.set(0.0f)
                ring.release()
            }
            return@handler
        }

        val now = System.nanoTime()
        val deltaMs = if (lastAnimNanos == 0L) {
            0.0f
        } else {
            ((now - lastAnimNanos) / 1_000_000.0f).coerceIn(0.0f, 100.0f)
        }
        lastAnimNanos = now

        val moduleOn = ModuleStrengthTimer.enabled
        val effect = if (moduleOn) player.getEffect(MobEffects.STRENGTH) else null
        val effectActive = effect != null && (effect.isInfiniteDuration || effect.duration > 0)
        val previewActive = moduleOn && !effectActive && ModuleStrengthTimer.preview
        val shouldShow = effectActive || previewActive

        if (effectActive && effect != null) {
            wasPreview = false
            hasEverShown = true
            if (effect.isInfiniteDuration) {
                totalTicks = 1
                remainingTicks = 1
                lastAmplifier = effect.amplifier
                ring.setProgress(1.0, animate = true)
                lastLabel = "\u221E"
            } else {
                val ticks = effect.duration
                val amp = effect.amplifier
                if (totalTicks <= 0 || lastAmplifier != amp) {
                    totalTicks = ticks
                    ring.setProgress(1.0, animate = false)
                } else if (ticks - remainingTicks >= max(40, totalTicks / 10)) {
                    // Potion refreshed (duration jumped up significantly); let spring refill smoothly
                    totalTicks = ticks
                } else {
                    totalTicks = max(totalTicks, ticks)
                }
                remainingTicks = ticks
                lastAmplifier = amp

                val pt = event.tickDelta.coerceIn(0.0f, 1.0f).toDouble()
                val frac = max(0.0, remainingTicks - pt) / max(1, totalTicks).toDouble()
                ring.setProgress(frac, animate = true)
                lastLabel = formatSeconds(ceil(remainingTicks / 20.0).toInt().coerceAtLeast(0))
            }
        } else if (previewActive) {
            hasEverShown = true
            if (!wasPreview || previewEpochNanos == 0L) {
                previewEpochNanos = now
                wasPreview = true
                ring.setProgress(0.68, animate = false)
            }
            val elapsed = ((now - previewEpochNanos) / 1.0e9) % PREVIEW_CYCLE_SECONDS
            val frac = (1.0 - elapsed / PREVIEW_CYCLE_SECONDS).coerceIn(0.0, 1.0)
            // Snap cleanly back to 1.0 when restarting the loop
            ring.setProgress(frac, animate = elapsed > 0.15)
            val secs = ceil(frac * PREVIEW_TOTAL_SECONDS).toInt().coerceAtLeast(0)
            lastLabel = formatSeconds(secs)
        } else {
            resetEffectState()
        }

        if (shouldShow) {
            revealAnim.to(1.0f, FADE_IN_MS, Ease.EMPHASIZED_DECELERATE)
        } else {
            revealAnim.to(0.0f, FADE_OUT_MS, Ease.DECELERATE)
        }
        revealAnim.update(deltaMs)

        val reveal = revealAnim.value().coerceIn(0.0f, 1.0f)
        if (reveal <= 0.002f || !hasEverShown) {
            if (!shouldShow) {
                ring.release()
                hasEverShown = false
            }
            return@handler
        }

        val ctx = event.context
        val screenW = ctx.guiWidth().toFloat()
        val screenH = ctx.guiHeight().toFloat()
        val maxSide = max(16.0f, min(screenW, screenH) - 16.0f)
        val baseSide = ModuleStrengthTimer.size.coerceIn(16.0f, maxSide)
        val revealScale = 0.92f + 0.08f * reveal
        val drawSide = baseSide * revealScale

        val cx = screenW * 0.5f + ModuleStrengthTimer.offsetX
        val cy = screenH * 0.5f + ModuleStrengthTimer.offsetY

        val basePrimary: Int
        val baseSecondary: Int
        if (ModuleStrengthTimer.followTheme) {
            val scheme = Theme.scheme()
            basePrimary = scheme.primary
            baseSecondary = scheme.secondaryContainer
        } else {
            basePrimary = ModuleStrengthTimer.primaryColor.argb
            baseSecondary = ModuleStrengthTimer.trackColor.argb
        }

        ring.size = baseSide.toDouble()
        ring.setThickness(ModuleStrengthTimer.thickness.toDouble())
        ring.setColors(
            primaryArgb = scaleAlpha(basePrimary, reveal),
            secondaryContainerArgb = scaleAlpha(baseSecondary, reveal),
        )
        ring.draw(ctx, cx, cy, drawSide)

        if (ModuleStrengthTimer.showTime && lastLabel.isNotEmpty()) {
            val textScale = min(1.0f, baseSide / 64.0f) * revealScale
            val pillAlpha = (PILL_BG_ALPHA * reveal).roundToInt().coerceIn(0, 255)
            val fgAlpha = (255.0f * reveal).roundToInt().coerceIn(0, 255)
            if (pillAlpha > 0 || fgAlpha > 0) {
                val ui = UI(ctx)
                ui.begin()
                try {
                    ui.translate(cx, cy)
                    ui.scale(textScale, 0.0f, 0.0f)
                    val w = Typeface.BODY_MEDIUM.width(lastLabel)
                    ui.rounded(
                        x = -w * 0.5f - 4.0f,
                        y = -8.0f,
                        w = w + 8.0f,
                        h = 16.0f,
                        radius = 6.0f,
                        color = (pillAlpha shl 24) or PILL_BG_RGB,
                    )
                    ui.text(
                        style = Typeface.BODY_MEDIUM,
                        text = lastLabel,
                        x = 0.0f,
                        y = 0.0f,
                        color = (fgAlpha shl 24) or 0x00FFFFFF,
                        align = UI.ALIGN_CENTER,
                    )
                } finally {
                    ui.end()
                }
            }
        }
    }

    private fun formatSeconds(totalSeconds: Int): String {
        val m = totalSeconds / 60
        val s = totalSeconds % 60
        return String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    private fun scaleAlpha(argb: Int, factor: Float): Int {
        val origA = (argb ushr 24) and 0xFF
        val scaledA = (origA * factor).roundToInt().coerceIn(0, 255)
        return (scaledA shl 24) or (argb and 0x00FFFFFF)
    }
}
