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
@file:Suppress("LongMethod", "CognitiveComplexMethod")

package net.ccbluex.liquidbounce.ui.hud.components

import net.ccbluex.liquidbounce.config.types.ValueType
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.ClosedCaptionDirection
import net.ccbluex.liquidbounce.event.events.ClosedCaptionEntry
import net.ccbluex.liquidbounce.event.events.ClosedCaptionsEvent
import net.ccbluex.liquidbounce.event.events.OverlayMessageEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.modules.combat.ModuleSwordBlock
import net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud
import net.ccbluex.liquidbounce.injection.mixins.minecraft.gui.MixinHudAccessor
import net.ccbluex.liquidbounce.ui.common.UiAnimation
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiIcons
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.ui.common.UiPalette
import net.ccbluex.liquidbounce.ui.hud.HudComponent
import net.ccbluex.liquidbounce.ui.hud.HudComponentTweak
import net.ccbluex.liquidbounce.ui.hud.HudSize
import net.ccbluex.liquidbounce.utils.inventory.EnderChestInventoryTracker
import net.ccbluex.liquidbounce.utils.render.Alignment
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.Hud
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.numbers.NumberFormat
import net.minecraft.network.chat.numbers.StyledFormat
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerScoreEntry
import net.minecraft.world.scores.PlayerTeam
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 10. Hotbar (`HotBar.svelte` + `Status.svelte`: 9x45px slots, offhand at -65px, status bars, held tooltip & actionbar)
 */
class HotbarHudComponent : HudComponent(
    name = "Hotbar",
    enabledByDefault = false,
    defaultAlignment = Alignment(Alignment.ScreenAxisX.CENTER_TRANSLATED, 0, Alignment.ScreenAxisY.BOTTOM, 15),
    componentDescription = "Replaces the vanilla hotbar and status display.",
    tweaks = arrayOf(
        HudComponentTweak.TWEAK_HOTBAR,
        HudComponentTweak.DISABLE_STATUS_BAR,
        HudComponentTweak.DISABLE_EXP_BAR,
        HudComponentTweak.DISABLE_HELD_ITEM_TOOL_TIP,
        HudComponentTweak.DISABLE_OVERLAY_MESSAGE,
        HudComponentTweak.DISABLE_LOCATOR_BAR,
    ),
) {
    private var lastPlayerId = Int.MIN_VALUE
    private var lastSelectedSlot = -1
    private var heldItemText: Component? = null
    private var heldItemShownMs = 0L
    private var overlayText: Component? = null
    private var overlayShownMs = 0L
    private var maxSeenAbsorption = 0f
    private var sliderAnimX = 0f
    private var sliderInitialized = false

    @Suppress("unused")
    private val overlayMsgHandler = handler<OverlayMessageEvent> { event ->
        overlayText = event.text
        overlayShownMs = System.currentTimeMillis()
    }

    override fun renderHud(
        ctx: GuiGraphicsExtractor,
        tickDelta: Float,
        dtSeconds: Float,
        hudWidth: Float,
        hudHeight: Float,
        inEditor: Boolean,
    ): HudSize {
        val p = mc.player ?: return HudSize(405f, 95f)
        val gm = mc.gameMode?.playerMode ?: GameType.SURVIVAL
        if (gm == GameType.SPECTATOR && !inEditor) return HudSize(0f, 0f)

        val slotSize = 45f
        val barWidth = slotSize * 9f // 405f
        val barH = 20f
        val rowGap = 5f
        val pairColGap = 25f
        val halfW = (barWidth - pairColGap) * 0.5f

        val now = System.currentTimeMillis()
        val selectedSlot = p.inventory.selectedSlot.coerceIn(0, 8)
        val items = p.inventory.nonEquipmentItems
        val selectedStack = items.getOrNull(selectedSlot) ?: p.mainHandItem
        val targetSliderX = selectedSlot * slotSize
        if (p.id != lastPlayerId) {
            lastPlayerId = p.id
            lastSelectedSlot = selectedSlot
            heldItemText = null
            overlayText = null
            maxSeenAbsorption = 0f
            sliderAnimX = targetSliderX
            sliderInitialized = true
        } else if (selectedSlot != lastSelectedSlot) {
            lastSelectedSlot = selectedSlot
            if (!selectedStack.isEmpty) {
                heldItemText = selectedStack.hoverName
                heldItemShownMs = now
            } else {
                heldItemText = null
            }
        }

        val absorption = p.absorptionAmount.coerceAtLeast(0f)
        if (absorption <= 0f) maxSeenAbsorption = 0f
        if (absorption > maxSeenAbsorption) maxSeenAbsorption = absorption

        // Pre-compute exact total height BEFORE rendering so bottom-anchored hotbar never hops by 1 frame
        val ovComp = overlayText
        val heldComp = heldItemText
        val showOverlay = ovComp != null && now - overlayShownMs < 3200L
        val showHeld = heldComp != null && now - heldItemShownMs < 2200L
        val hasArmorOrAir = p.armorValue > 0 || p.airSupply < p.maxAirSupply
        val isSurvivalLike = gm != GameType.CREATIVE && gm != GameType.SPECTATOR
        val hasAbsorption = isSurvivalLike && absorption > 0f
        val hasXp = p.experienceLevel > 0 || p.experienceProgress > 0f

        val overlayH = if (showOverlay) UiDraw.lineHeight(14f, UiFontWeight.MEDIUM) + 12f else 0f
        val heldLh = if (showHeld) UiDraw.lineHeight(14f, UiFontWeight.MEDIUM) else 0f
        val heldTw = if (heldComp != null && now - heldItemShownMs < 2200L) {
            UiDraw.measureComponent(heldComp, 14f, UiFontWeight.MEDIUM)
        } else {
            0f
        }
        val heldPillH = if (showHeld) heldLh + 10f else 0f
        val heldRowH = if (showHeld) heldPillH + 10f else 0f
        val armorRowH = if (hasArmorOrAir) barH + rowGap else 0f
        val absRowH = if (hasAbsorption) barH + rowGap else 0f
        val survivalRowH = if (isSurvivalLike) barH + rowGap else 0f
        val xpRowH = if (hasXp) barH + rowGap else 0f
        val slotsY = overlayH + heldRowH + armorRowH + absRowH + survivalRowH + xpRowH
        val totalHeight = slotsY + slotSize

        // Zero-frame vertical anchor compensation against stale `lastHudY` set prior to `renderHud`,
        // plus integer GUI-pixel alignment so 16x16 hotbar/offhand items never jitter on sub-pixels.
        val rawDy = if (!inEditor && alignment.verticalAlignment == Alignment.ScreenAxisY.BOTTOM) {
            (hudHeight - totalHeight - alignment.verticalOffset.toFloat()) - lastHudY
        } else {
            0f
        }
        val targetY = lastHudY + rawDy
        val snappedTargetY = kotlin.math.round(targetY * 0.5f) * 2f
        val dy = snappedTargetY - lastHudY
        val dx = if (!inEditor) (kotlin.math.round((lastHudX + 6.5f) * 0.5f) * 2f - 6.5f) - lastHudX else 0f
        val pushCompensate = kotlin.math.abs(dy) > 0.01f || kotlin.math.abs(dx) > 0.01f
        if (pushCompensate) {
            ctx.pose().pushMatrix()
            ctx.pose().translate(dx, dy)
        }

        var cursorY = 0f
        if (showOverlay && ovComp != null) {
            val fade = (1f - ((now - overlayShownMs - 3000L) / 200f).coerceIn(0f, 1f))
            val tw = UiDraw.measureComponent(ovComp, 14f, UiFontWeight.MEDIUM)
            UiDraw.drawComponent(
                ctx, ovComp,
                (barWidth - tw) * 0.5f, cursorY,
                14f, UiPalette.withAlphaFactor(UiPalette.TEXT_COLOR, fade), UiFontWeight.MEDIUM,
            )
            cursorY += overlayH
        }

        if (showHeld && heldComp != null) {
            val fade = (1f - ((now - heldItemShownMs - 2000L) / 200f).coerceIn(0f, 1f))
            val pillW = heldTw + 16f
            val pillX = (barWidth - pillW) * 0.5f
            UiDraw.fillBox(ctx, pillX, cursorY, pillW, heldPillH, UiPalette.withAlphaFactor(UiPalette.surface(0.68f), fade), radius = 5f)
            ctx.nextStratum()
            UiDraw.drawComponent(
                ctx, heldComp,
                pillX + 8f, cursorY + 5f,
                14f, UiPalette.withAlphaFactor(UiPalette.TEXT_COLOR, fade), UiFontWeight.MEDIUM,
            )
            cursorY += heldRowH
        }

        if (hasArmorOrAir) {
            if (p.armorValue > 0) {
                drawStatusBar(ctx, 0f, cursorY, halfW, barH, p.armorValue.toFloat(), 20f, UiPalette.HOTBAR_ARMOR_COLOR, false, null, UiIcons.HOTBAR_SHIELD)
            }
            if (p.airSupply < p.maxAirSupply) {
                drawStatusBar(ctx, halfW + pairColGap, cursorY, halfW, barH, p.airSupply.coerceAtLeast(0).toFloat(), max(1, p.maxAirSupply).toFloat(), UiPalette.HOTBAR_AIR_COLOR, true, null, null)
            }
            cursorY += armorRowH
        }

        if (hasAbsorption) {
            drawStatusBar(ctx, 0f, cursorY, halfW, barH, absorption, max(1f, maxSeenAbsorption), UiPalette.HOTBAR_ABSORPTION_COLOR, false, null, null)
            cursorY += absRowH
        }

        if (isSurvivalLike) {
            drawStatusBar(ctx, 0f, cursorY, halfW, barH, p.health.coerceAtLeast(0f), max(1f, p.maxHealth), UiPalette.HOTBAR_HEALTH_COLOR, false, null, UiIcons.HOTBAR_HEART)
            drawStatusBar(ctx, halfW + pairColGap, cursorY, halfW, barH, p.foodData.foodLevel.toFloat(), 20f, UiPalette.HOTBAR_HUNGER_COLOR, true, null, UiIcons.HOTBAR_FOOD)
            cursorY += survivalRowH
        }

        if (hasXp) {
            drawStatusBar(ctx, 0f, cursorY, barWidth, barH, p.experienceProgress * 100f, 100f, UiPalette.HOTBAR_EXPERIENCE_COLOR, false, p.experienceLevel.toString(), null)
            cursorY += xpRowH
        }

        // Prevent double-drawing a second overlapping hotbar when ModulePharosHud owns TWEAK_HOTBAR
        val pharosOwnsHotbar = !inEditor && ModulePharosHud.suppressesVanillaTweak(HudComponentTweak.TWEAK_HOTBAR)
        if (!pharosOwnsHotbar) {
            // Main 9-slot hotbar row
            UiDraw.fillBox(ctx, 0f, slotsY, barWidth, slotSize, UiPalette.surface(0.68f), radius = 5f)
            ctx.nextStratum()

            val clampedDt = dtSeconds.coerceIn(0f, 0.1f)
            if (!sliderInitialized || !sliderAnimX.isFinite()) {
                sliderAnimX = targetSliderX
                sliderInitialized = true
            } else {
                sliderAnimX = UiAnimation.expLerp(sliderAnimX, targetSliderX, 22f, clampedDt)
                    .coerceIn(0f, slotSize * 8f)
            }
            UiDraw.fillBox(
                ctx, sliderAnimX + 1.5f, slotsY + 1.5f, slotSize - 3f, slotSize - 3f,
                UiPalette.withAlphaFactor(UiPalette.accent(1f), 0.16f), radius = 5f,
                borderColor = UiPalette.accent(1f), borderWidth = 2f,
            )

            // Offhand slot (`left: -65px; bottom: 0; width: 45px; height: 45px`)
            val offhand = p.offhandItem
            val hideOffhand = ModuleSwordBlock.shouldHideOffhand() && ModuleSwordBlock.hideShieldSlot
            val drawOffhand = !offhand.isEmpty && !hideOffhand
            if (drawOffhand) {
                UiDraw.fillBox(ctx, -65f, slotsY, slotSize, slotSize, UiPalette.surface(0.68f), radius = 5f)
            }

            // Advance GUI stratum so 3D/2D item models and stack decorations always render cleanly above all slot cards
            ctx.nextStratum()

            for (slot in 0 until Inventory.SELECTION_SIZE) {
                val stack = items.getOrNull(slot) ?: ItemStack.EMPTY
                if (!stack.isEmpty) {
                    drawHotbarSlotStack(ctx, p, stack, slot * slotSize, slotsY, slotSize, tickDelta, slot + 1)
                }
            }

            if (drawOffhand) {
                drawHotbarSlotStack(ctx, p, offhand, -65f, slotsY, slotSize, tickDelta, 10)
            }
        }

        if (pushCompensate) {
            ctx.pose().popMatrix()
        }

        return HudSize(barWidth, totalHeight)
    }

    private fun drawStatusBar(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        value: Float,
        maxVal: Float,
        fillArgb: Int,
        alignRight: Boolean,
        label: String?,
        icon: Identifier?,
    ) {
        UiDraw.fillBox(ctx, x, y, w, h, UiPalette.surface(0.68f), radius = 5f)
        ctx.nextStratum()
        val ratio = (value / max(0.001f, maxVal)).coerceIn(0f, 1f)
        if (ratio > 0.002f) {
            val fw = (w * ratio).coerceIn(2f, w)
            val fx = if (alignRight) (x + w - fw) else x
            val fillR = min(5f, min(fw, h) * 0.5f)
            UiDraw.fillBox(ctx, fx, y, fw, h, fillArgb, radius = fillR)
        }
        if (icon != null) {
            val ix = if (alignRight) (x + w - 5f - 12f) else (x + 5f)
            UiDraw.drawIcon(ctx, icon, ix, y + (h - 12f) * 0.5f, 12f, 12f, UiPalette.TEXT_COLOR)
        }
        if (label != null) {
            val lw = UiDraw.measureText(label, 13f, UiFontWeight.MEDIUM)
            val lh = UiDraw.lineHeight(13f, UiFontWeight.MEDIUM)
            val lx = if (alignRight) (x + 5f) else (x + w - 5f - lw)
            UiDraw.drawText(ctx, label, lx, y + (h - lh) * 0.5f, 13f, UiPalette.TEXT_COLOR, UiFontWeight.MEDIUM)
        }
    }

    private fun drawHotbarSlotStack(
        ctx: GuiGraphicsExtractor,
        player: Player,
        stack: ItemStack,
        slotX: Float,
        slotY: Float,
        slotSize: Float,
        partialTick: Float,
        seed: Int,
    ) {
        // 16x16 MC GUI item scaled by 2f = 32x32 HUD CSS px, centered in 45x45 slot -> +6.5f
        val itemBox = 32f
        val ox = slotX + (slotSize - itemBox) * 0.5f
        val oy = slotY + (slotSize - itemBox) * 0.5f

        ctx.pose().pushMatrix()
        ctx.pose().translate(ox, oy)
        ctx.pose().scale(2f, 2f)

        val pop = (stack.popTime.toFloat() - partialTick).coerceIn(0f, 5f)
        if (pop > 0f) {
            val squeeze = 1f + pop / 5f
            ctx.pose().pushMatrix()
            ctx.pose().translate(8f, 12f)
            ctx.pose().scale(1f / squeeze, (squeeze + 1f) * 0.5f)
            ctx.pose().translate(-8f, -12f)
            ctx.item(player, stack, 0, 0, seed)
            ctx.pose().popMatrix()
        } else {
            ctx.item(player, stack, 0, 0, seed)
        }
        ctx.itemDecorations(mc.font, stack, 0, 0)
        ctx.pose().popMatrix()
    }
}

/**
 * 11. Effects (`Effects.svelte`: active potion effects with 16x16 sprite, amplifier, and monospace duration)
 */
class EffectsHudComponent : HudComponent(
    name = "Effects",
    enabledByDefault = true,
    defaultAlignment = Alignment(Alignment.ScreenAxisX.RIGHT, 15, Alignment.ScreenAxisY.BOTTOM, 15),
    componentDescription = "Shows your active status effects.",
    tweaks = arrayOf(HudComponentTweak.DISABLE_STATUS_EFFECT_OVERLAY),
) {
    private fun formatDuration(ticks: Int): String {
        if (ticks < 0) return "*:*"
        val totalSeconds = floor(ticks / 20.0).toInt().coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        // Manual formatting: `String.format` per effect per frame was a measurable allocation hotspot.
        return if (seconds < 10) "$minutes:0$seconds" else "$minutes:$seconds"
    }

    override fun renderHud(
        ctx: GuiGraphicsExtractor,
        tickDelta: Float,
        dtSeconds: Float,
        hudWidth: Float,
        hudHeight: Float,
        inEditor: Boolean,
    ): HudSize {
        val effects = mc.player?.activeEffects?.toList().orEmpty()
        if (effects.isEmpty()) {
            if (inEditor) {
                val w = 156f
                val h = 28f
                UiDraw.fillBox(ctx, 0f, 0f, w, h, UiPalette.surface(0.50f), radius = 5f)
                UiDraw.drawText(ctx, UiLocalization.text("Speed 2", "速度 2"), 8f, 5f, 14f, UiPalette.TEXT_COLOR, UiFontWeight.MEDIUM)
                UiDraw.drawText(ctx, "1:30", w - 36f, 6.5f, 12f, UiPalette.TEXT_COLOR, UiFontWeight.MONOSPACE)
                return HudSize(w, h)
            }
            return HudSize(150f, 28f)
        }

        data class EffectRow(
            val sprite: Identifier,
            val name: String,
            val amp: String,
            val dur: String,
            val rowW: Float,
        )

        val rows = effects.map { inst ->
            val sprite = Hud.getMobEffectSprite(inst.effect)
            val name = UiLocalization.effectName(inst.effect.value().displayName.string)
            val amp = (inst.amplifier + 1).toString()
            val dur = formatDuration(inst.duration)
            val nw = UiDraw.measureText("$name  ", 14f, UiFontWeight.MEDIUM)
            val aw = UiDraw.measureText(amp, 14f, UiFontWeight.MEDIUM)
            val dw = UiDraw.measureText(dur, 12f, UiFontWeight.MONOSPACE)
            EffectRow(sprite, name, amp, dur, 12f + 16f + 8f + nw + aw + 12f + dw)
        }

        val boxW = rows.maxOf { it.rowW }
        val rowH = 20f
        val gap = 4f
        val boxH = 8f + rows.size * rowH + max(0, rows.size - 1) * gap

        UiDraw.fillBox(ctx, 0f, 0f, boxW, boxH, UiPalette.surface(0.50f), radius = 5f)

        rows.forEachIndexed { idx, r ->
            val ry = 4f + idx * (rowH + gap)
            ctx.pose().pushMatrix()
            ctx.pose().translate(6f, ry + 2f)
            ctx.blitSprite(RenderPipelines.GUI_TEXTURED, r.sprite, 0, 0, 16, 16)
            ctx.pose().popMatrix()

            val tx = 30f
            val nw = UiDraw.drawText(ctx, "${r.name}  ", tx, ry + 1f, 14f, UiPalette.TEXT_COLOR, UiFontWeight.MEDIUM)
            UiDraw.drawText(ctx, r.amp, tx + nw, ry + 1f, 14f, UiPalette.ERROR_COLOR, UiFontWeight.MEDIUM)

            val dw = UiDraw.measureText(r.dur, 12f, UiFontWeight.MONOSPACE)
            UiDraw.drawText(ctx, r.dur, boxW - 6f - dw, ry + 2.5f, 12f, UiPalette.TEXT_COLOR, UiFontWeight.MONOSPACE)
        }

        return HudSize(boxW, boxH)
    }
}

/**
 * 12. Scoreboard (`Scoreboard.svelte`: vanilla sidebar with `Show` multi-choice + regex replace)
 */
class ScoreboardHudComponent : HudComponent(
    name = "Scoreboard",
    enabledByDefault = true,
    defaultAlignment = Alignment(Alignment.ScreenAxisX.LEFT, 15, Alignment.ScreenAxisY.CENTER_TRANSLATED, 0),
    componentDescription = "Displays the current server scoreboard.",
    tweaks = arrayOf(HudComponentTweak.DISABLE_SCOREBOARD),
) {
    enum class ShowPart(override val tag: String) : Tagged {
        HEADER("Header"),
        NAME("Name"),
        SCORE("Score"),
    }

    private val show = multiEnumChoice("Show", ShowPart.entries, canBeNone = false)
    private val replaceRegex by text("ReplaceRegex", "")
    private val replaceWith by text("ReplaceWith", "")

    private var cachedPatternStr = ""
    private var cachedRegex: Regex? = null

    private fun currentRegex(): Regex? {
        val raw = replaceRegex
        if (raw.isEmpty()) return null
        if (raw == cachedPatternStr) return cachedRegex
        cachedPatternStr = raw
        cachedRegex = runCatching { Regex(raw) }.getOrNull()
        return cachedRegex
    }

    private class SbRow(
        val nameComp: Component,
        val nameStrOverride: String?,
        val scoreComp: Component,
        val scoreStrOverride: String?,
        val scoreW: Float,
    )

    private class SbLayout(
        val objective: Any,
        val headerComp: Component,
        val headerOverride: String?,
        val headerW: Float,
        val rows: List<SbRow>,
        val maxRowW: Float,
        val flags: Int,
        val regexKey: String,
        val replKey: String,
        val builtAt: Long,
    )

    private var sbLayout: SbLayout? = null

    @Suppress("LongParameterList")
    private fun sidebarLayout(
        sb: net.minecraft.world.scores.Scoreboard,
        objective: net.minecraft.world.scores.Objective,
        regex: Regex?,
        repl: String,
        showHeader: Boolean,
        showName: Boolean,
        showScore: Boolean,
    ): SbLayout {
        val now = System.nanoTime()
        val flags = (if (showHeader) 1 else 0) or (if (showName) 2 else 0) or (if (showScore) 4 else 0)
        val regexKey = if (regex == null) "" else cachedPatternStr
        sbLayout?.let { l ->
            if (l.objective === objective && l.flags == flags && l.regexKey == regexKey && l.replKey == repl &&
                now - l.builtAt < 50_000_000L
            ) {
                return l
            }
        }

        val numberFormat: NumberFormat = objective.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT)
        val entries = sb.listPlayerScores(objective)
            .filter { !it.isHidden }
            .sortedWith(MixinHudAccessor.getScoreboardEntryComparator())
            .take(15)

        val headerComp = objective.displayName
        val headerOverride = regex?.let { headerComp.string.replace(it, repl) }
        val headerW = if (headerOverride != null) {
            UiDraw.measureText(headerOverride, 14f, UiFontWeight.MEDIUM)
        } else {
            UiDraw.measureComponent(headerComp, 14f, UiFontWeight.MEDIUM)
        }

        var maxRowW = 80f
        if (showHeader) maxRowW = max(maxRowW, headerW + 20f)
        val rows = ArrayList<SbRow>(entries.size)
        for (entry: PlayerScoreEntry in entries) {
            val pTeam = sb.getPlayersTeam(entry.owner())
            val decoratedName = PlayerTeam.formatNameForTeam(pTeam, entry.ownerName())
            val formattedScore = entry.formatValue(numberFormat)
            val nameOverride = regex?.let { decoratedName.string.replace(it, repl) }
            val scoreOverride = regex?.let { formattedScore.string.replace(it, repl) }
            val nameW = if (nameOverride != null) {
                UiDraw.measureText(nameOverride, 14f)
            } else {
                UiDraw.measureComponent(decoratedName, 14f)
            }
            val scoreW = if (scoreOverride != null) {
                UiDraw.measureText(scoreOverride, 14f)
            } else {
                UiDraw.measureComponent(formattedScore, 14f)
            }
            val nw = if (showName) nameW else 0f
            val sw = if (showScore) scoreW else 0f
            val gap = if (showName && showScore) 15f else 0f
            maxRowW = max(maxRowW, nw + gap + sw + 20f)
            rows.add(SbRow(decoratedName, nameOverride, formattedScore, scoreOverride, scoreW))
        }

        return SbLayout(
            objective, headerComp, headerOverride, headerW, rows, maxRowW,
            flags, regexKey, repl, now,
        ).also { sbLayout = it }
    }

    override fun renderHud(
        ctx: GuiGraphicsExtractor,
        tickDelta: Float,
        dtSeconds: Float,
        hudWidth: Float,
        hudHeight: Float,
        inEditor: Boolean,
    ): HudSize {
        val level = mc.level ?: return HudSize(150f, 90f)
        val sb = level.scoreboard
        val team = mc.player?.let { sb.getPlayersTeam(it.scoreboardName) }
        val objective = team?.color?.orElse(null)?.let { sb.getDisplayObjective(it.displaySlot()) }
            ?: sb.getDisplayObjective(DisplaySlot.SIDEBAR)

        if (objective == null) {
            if (inEditor) {
                val w = 150f
                val h = 72f
                UiDraw.fillCssBox(ctx, 0f, 0f, w, 28f, 5f, 5f, 0f, 0f, UiPalette.surface(0.68f))
                val sbTitle = UiLocalization.text("Scoreboard", "计分板")
                val stw = UiDraw.measureText(sbTitle, 14f, UiFontWeight.SEMIBOLD)
                UiDraw.drawText(ctx, sbTitle, (w - stw) * 0.5f, 5f, 14f, UiPalette.TEXT_COLOR, UiFontWeight.SEMIBOLD)
                UiDraw.fillCssBox(ctx, 0f, 28f, w, 44f, 0f, 0f, 5f, 5f, UiPalette.surface(0.50f))
                UiDraw.drawText(ctx, UiLocalization.text("Player", "玩家"), 10f, 36f, 14f, UiPalette.TEXT_COLOR)
                UiDraw.drawText(ctx, "1", w - 18f, 36f, 14f, UiPalette.ERROR_COLOR)
                return HudSize(w, h)
            }
            return HudSize(150f, 72f)
        }

        val showSet = show.get()
        val showHeader = ShowPart.HEADER in showSet
        val showName = ShowPart.NAME in showSet
        val showScore = ShowPart.SCORE in showSet

        // Rows, regex replacements and text widths are rebuilt at most every 50 ms (one game tick) instead of
        // every frame: scoreboard updates arrive via packets on the tick, so the output is visually identical.
        val regex = currentRegex()
        val repl = replaceWith
        val layout = sidebarLayout(sb, objective, regex, repl, showHeader, showName, showScore)
        val headerComp = layout.headerComp
        val headerOverride = layout.headerOverride
        val rows = layout.rows
        val maxRowW = layout.maxRowW

        val lh = UiDraw.lineHeight(14f, UiFontWeight.REGULAR)
        val headerH = if (showHeader) (lh + 14f) else 0f
        val rowStep = max(14f, lh)
        val bodyH = 20f + rows.size * rowStep
        val totalH = headerH + bodyH

        val pharosLiquid = net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud.isLiquidStyleActive()
        if (pharosLiquid) {
            net.ccbluex.liquidbounce.features.module.modules.render.pharos.PharosHudSurface.drawLiquidGlassWaveCard(
                ctx, 0f, 0f, maxRowW, totalH, radius = 9f,
                fillRatio = 1.0f,
                sloshAmp = net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud.liquidFlowStrength,
                wavePhase01 = net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud.currentLiquidPhase(0.84f, 0.17f),
                tintRgb = 0x162234,
                opacity = 0.90f,
                shadowSpread = 7f,
            )
            if (showHeader) {
                val hx = (maxRowW - layout.headerW) * 0.5f
                if (headerOverride != null) {
                    UiDraw.drawText(ctx, headerOverride, hx, 7f, 14f, UiPalette.TEXT_COLOR, UiFontWeight.MEDIUM, shadow = true)
                } else {
                    UiDraw.drawComponent(ctx, headerComp, hx, 7f, 14f, UiPalette.TEXT_COLOR, UiFontWeight.MEDIUM, shadow = true)
                }
            }
        } else {
            if (showHeader) {
                UiDraw.fillCssBox(ctx, 0f, 0f, maxRowW, headerH, 5f, 5f, 0f, 0f, UiPalette.surface(0.68f))
                val hx = (maxRowW - layout.headerW) * 0.5f
                if (headerOverride != null) {
                    UiDraw.drawText(ctx, headerOverride, hx, 7f, 14f, UiPalette.TEXT_COLOR, UiFontWeight.MEDIUM)
                } else {
                    UiDraw.drawComponent(ctx, headerComp, hx, 7f, 14f, UiPalette.TEXT_COLOR, UiFontWeight.MEDIUM)
                }
            }

            val rTop = if (showHeader) 0f else 5f
            UiDraw.fillCssBox(ctx, 0f, headerH, maxRowW, bodyH, rTop, rTop, 5f, 5f, UiPalette.surface(0.50f))
        }

        for (idx in rows.indices) {
            val r = rows[idx]
            val ry = headerH + 10f + idx * rowStep
            if (showName) {
                if (r.nameStrOverride != null) {
                    UiDraw.drawText(ctx, r.nameStrOverride, 10f, ry, 14f, UiPalette.TEXT_COLOR)
                } else {
                    UiDraw.drawComponent(ctx, r.nameComp, 10f, ry, 14f, UiPalette.TEXT_COLOR)
                }
            }
            if (showScore) {
                val sw = r.scoreW
                if (r.scoreStrOverride != null) {
                    UiDraw.drawText(ctx, r.scoreStrOverride, maxRowW - 10f - sw, ry, 14f, UiPalette.ERROR_COLOR)
                } else {
                    UiDraw.drawComponent(ctx, r.scoreComp, maxRowW - 10f - sw, ry, 14f, UiPalette.ERROR_COLOR)
                }
            }
        }

        return HudSize(maxRowW, totalH)
    }
}

/**
 * 13. ClosedCaptions (`ClosedCaptions.svelte`: vanilla subtitle stream captured by `SubtitleOverlayCapture`)
 */
class ClosedCaptionsHudComponent : HudComponent(
    name = "ClosedCaptions",
    enabledByDefault = false,
    defaultAlignment = Alignment(Alignment.ScreenAxisX.RIGHT, 2, Alignment.ScreenAxisY.BOTTOM, 40),
    componentDescription = "Displays Minecraft's closed captions (Settings -> Accessibility Settings -> Closed Captions).",
    tweaks = arrayOf(HudComponentTweak.DISABLE_SUBTITLE_OVERLAY),
) {
    @Volatile
    private var entries: List<ClosedCaptionEntry> = emptyList()

    @Suppress("unused")
    private val captionsHandler = handler<ClosedCaptionsEvent> { event ->
        entries = event.entries.toList()
    }

    override fun renderHud(
        ctx: GuiGraphicsExtractor,
        tickDelta: Float,
        dtSeconds: Float,
        hudWidth: Float,
        hudHeight: Float,
        inEditor: Boolean,
    ): HudSize {
        val current = entries
        if (current.isEmpty()) {
            if (inEditor) {
                val w = 148f
                val h = 24f
                UiDraw.fillBox(ctx, 0f, 0f, w, h, UiPalette.surface(0.68f), radius = 2f)
                UiDraw.drawText(ctx, UiLocalization.text("< Footsteps >", "< 脚步声 >"), 12f, 3f, 14f, UiPalette.TEXT_COLOR, UiFontWeight.MEDIUM)
                return HudSize(w, h)
            }
            return HudSize(148f, 24f)
        }

        val arrowW = UiDraw.measureText("<", 14f, UiFontWeight.BOLD)
        val lh = UiDraw.lineHeight(14f, UiFontWeight.MEDIUM)
        val rowH = lh + 4f
        val gap = 2f

        val widths = current.map { e ->
            12f + arrowW * 2f + 8f + UiDraw.measureComponent(e.text, 14f, UiFontWeight.MEDIUM)
        }
        val maxW = widths.maxOrNull() ?: 120f
        val totalH = current.size * rowH + max(0, current.size - 1) * gap

        // `flex-direction: column-reverse; align-items: flex-end;`
        current.forEachIndexed { idx, entry ->
            val rw = widths[idx]
            val rx = maxW - rw
            val ry = totalH - (idx + 1) * rowH - idx * gap
            UiDraw.fillBox(ctx, rx, ry, rw, rowH, entry.backgroundColor, radius = 2f)

            if (entry.direction == ClosedCaptionDirection.LEFT) {
                UiDraw.drawText(ctx, "<", rx + 6f, ry + 2f, 14f, entry.textColor, UiFontWeight.BOLD)
            }
            UiDraw.drawComponent(ctx, entry.text, rx + 6f + arrowW + 4f, ry + 2f, 14f, entry.textColor, UiFontWeight.MEDIUM)
            if (entry.direction == ClosedCaptionDirection.RIGHT) {
                UiDraw.drawText(ctx, ">", rx + rw - 6f - arrowW, ry + 2f, 14f, entry.textColor, UiFontWeight.BOLD)
            }
        }

        return HudSize(maxW, totalH)
    }
}

/**
 * Shared grid renderer for `GenericPlayerInventory.svelte` (`ArmorItems`, `Inventory`, `CraftingInventory`,
 * `EnderChestInventory`, `InventoryStatistics`).
 */
internal object InventoryGridDrawer {
    fun drawGrid(
        ctx: GuiGraphicsExtractor,
        stacks: List<ItemStack>,
        rowLength: Int,
        gapPx: Float,
        backgroundArgb: Int,
        showZeroCounts: Boolean = false,
    ): HudSize {
        val cols = max(1, rowLength)
        val count = max(1, stacks.size)
        val rows = ceil(count.toDouble() / cols.toDouble()).toInt().coerceAtLeast(1)
        val cellSize = 32f
        val pad = 4f
        val totalW = pad * 2f + cols * cellSize + max(0, cols - 1) * gapPx
        val totalH = pad * 2f + rows * cellSize + max(0, rows - 1) * gapPx

        if ((backgroundArgb ushr 24) != 0) {
            UiDraw.fillBox(ctx, 0f, 0f, totalW, totalH, backgroundArgb, radius = 5f)
        }

        val font = net.ccbluex.liquidbounce.utils.client.mc.font
        stacks.forEachIndexed { index, stack ->
            val c = index % cols
            val r = index / cols
            val cx = pad + c * (cellSize + gapPx)
            val cy = pad + r * (cellSize + gapPx)
            if (!stack.isEmpty) {
                ctx.pose().pushMatrix()
                ctx.pose().translate(cx, cy)
                ctx.pose().scale(2f, 2f)
                ctx.item(stack, 0, 0)
                if (showZeroCounts && stack.count <= 1) {
                    val label = if (stack.count <= 0) "0" else stack.count.toString()
                    ctx.itemDecorations(font, stack, 0, 0, label)
                } else {
                    ctx.itemDecorations(font, stack, 0, 0)
                }
                ctx.pose().popMatrix()
            }
        }

        return HudSize(totalW, totalH)
    }
}

/**
 * 14. ArmorItems (`armoritems.json` + `GenericPlayerInventory.svelte`)
 */
class ArmorItemsHudComponent : HudComponent(
    name = "ArmorItems",
    enabledByDefault = false,
    defaultAlignment = Alignment(Alignment.ScreenAxisX.CENTER_TRANSLATED, 240, Alignment.ScreenAxisY.BOTTOM, 15),
    componentDescription = "Displays your equipped armor.",
) {
    enum class LayoutMode(override val tag: String) : Tagged {
        VERTICAL("Vertical"),
        HORIZONTAL("Horizontal"),
    }

    private val layout by enumChoice("Layout", LayoutMode.VERTICAL)

    override fun renderHud(
        ctx: GuiGraphicsExtractor,
        tickDelta: Float,
        dtSeconds: Float,
        hudWidth: Float,
        hudHeight: Float,
        inEditor: Boolean,
    ): HudSize {
        val p = mc.player
        val stacks = if (p != null) {
            listOf(
                p.getItemBySlot(EquipmentSlot.HEAD),
                p.getItemBySlot(EquipmentSlot.CHEST),
                p.getItemBySlot(EquipmentSlot.LEGS),
                p.getItemBySlot(EquipmentSlot.FEET),
            )
        } else {
            List(4) { ItemStack.EMPTY }
        }
        val rowLen = if (layout == LayoutMode.HORIZONTAL) 4 else 1
        val pharosLiquid = net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud.isLiquidStyleActive()
        if (pharosLiquid) {
            val cols = minOf(rowLen, stacks.size)
            val rows = (stacks.size + rowLen - 1) / rowLen
            val gridW = cols * 32f + max(0, cols - 1) * 4f + 12f
            val gridH = rows * 32f + max(0, rows - 1) * 4f + 12f
            net.ccbluex.liquidbounce.features.module.modules.render.pharos.PharosHudSurface.drawLiquidGlassWaveCard(
                ctx, 0f, 0f, gridW, gridH, radius = 9f,
                fillRatio = 1.0f,
                sloshAmp = net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud.liquidFlowStrength,
                wavePhase01 = net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud.currentLiquidPhase(0.88f, 0.31f),
                tintRgb = 0x1A2738,
                opacity = 0.90f,
                shadowSpread = 7f,
            )
            ctx.pose().pushMatrix()
            ctx.pose().translate(6f, 6f)
            InventoryGridDrawer.drawGrid(ctx, stacks, rowLen, gapPx = 4f, backgroundArgb = 0)
            ctx.pose().popMatrix()
            return HudSize(gridW, gridH)
        }
        return InventoryGridDrawer.drawGrid(ctx, stacks, rowLen, gapPx = 2f, backgroundArgb = 0)
    }
}

/**
 * 15. Inventory (`inventory.json`: main 9x3 player inventory `slots 9..35`)
 */
class InventoryHudComponent : HudComponent(
    name = "Inventory",
    enabledByDefault = false,
    defaultAlignment = Alignment(Alignment.ScreenAxisX.RIGHT, 35, Alignment.ScreenAxisY.BOTTOM, 35),
    componentDescription = "Displays your main inventory contents.",
) {
    override fun renderHud(
        ctx: GuiGraphicsExtractor,
        tickDelta: Float,
        dtSeconds: Float,
        hudWidth: Float,
        hudHeight: Float,
        inEditor: Boolean,
    ): HudSize {
        val nonEquip = mc.player?.inventory?.nonEquipmentItems
        val stacks = if (nonEquip != null && nonEquip.size >= 36) {
            nonEquip.subList(9, 36)
        } else {
            List(27) { ItemStack.EMPTY }
        }
        return InventoryGridDrawer.drawGrid(ctx, stacks, rowLength = 9, gapPx = 8f, backgroundArgb = UiPalette.surface(0.50f))
    }
}

/**
 * 16. CraftingInventory (`craftinginventory.json`: 2x2 player crafting grid)
 */
class CraftingInventoryHudComponent : HudComponent(
    name = "CraftingInventory",
    enabledByDefault = false,
    defaultAlignment = Alignment(Alignment.ScreenAxisX.RIGHT, 35, Alignment.ScreenAxisY.BOTTOM, 305),
    componentDescription = "Displays the contents of your crafting grid.",
) {
    override fun renderHud(
        ctx: GuiGraphicsExtractor,
        tickDelta: Float,
        dtSeconds: Float,
        hudWidth: Float,
        hudHeight: Float,
        inEditor: Boolean,
    ): HudSize {
        val craft = mc.player?.inventoryMenu?.craftSlots?.items
        val stacks = if (craft != null && craft.isNotEmpty()) craft.toList() else List(4) { ItemStack.EMPTY }
        return InventoryGridDrawer.drawGrid(ctx, stacks, rowLength = 2, gapPx = 8f, backgroundArgb = UiPalette.surface(0.50f))
    }
}

/**
 * 17. EnderChestInventory (`enderchestinventory.json`: 9x3 tracked Ender Chest contents)
 */
class EnderChestInventoryHudComponent : HudComponent(
    name = "EnderChestInventory",
    enabledByDefault = false,
    defaultAlignment = Alignment(Alignment.ScreenAxisX.RIGHT, 35, Alignment.ScreenAxisY.BOTTOM, 170),
    componentDescription = "Displays your Ender Chest contents.",
) {
    override fun renderHud(
        ctx: GuiGraphicsExtractor,
        tickDelta: Float,
        dtSeconds: Float,
        hudWidth: Float,
        hudHeight: Float,
        inEditor: Boolean,
    ): HudSize {
        return InventoryGridDrawer.drawGrid(
            ctx,
            EnderChestInventoryTracker.stacks,
            rowLength = 9,
            gapPx = 8f,
            backgroundArgb = UiPalette.surface(0.50f),
        )
    }
}

/**
 * 18. InventoryStatistics (`inventorystatistics.json` + `InventoryStatistics.svelte`)
 */
class InventoryStatisticsHudComponent : HudComponent(
    name = "InventoryStatistics",
    enabledByDefault = false,
    defaultAlignment = Alignment(Alignment.ScreenAxisX.CENTER_TRANSLATED, 220, Alignment.ScreenAxisY.BOTTOM, 15),
    componentDescription = "Tracks configured items in your inventory.",
) {
    private val trackedItems = registryList(
        "Items",
        LinkedHashSet(
            listOf(
                Items.EMERALD,
                Items.DIAMOND,
                Items.GOLD_INGOT,
                Items.IRON_INGOT,
                Items.COPPER_INGOT,
            )
        ),
        ValueType.ITEM,
    )
    private val showEmpty by boolean("ShowEmpty", true)
    private val rowLength by int("RowLength", 1, 1..9)

    override fun renderHud(
        ctx: GuiGraphicsExtractor,
        tickDelta: Float,
        dtSeconds: Float,
        hudWidth: Float,
        hudHeight: Float,
        inEditor: Boolean,
    ): HudSize {
        val selected: Set<Item> = trackedItems.get()
        if (selected.isEmpty()) return HudSize(40f, 40f)

        val inv = mc.player?.inventory?.nonEquipmentItems.orEmpty()
        val totals = HashMap<Item, Int>(selected.size * 2)
        for (stack in inv) {
            if (!stack.isEmpty && stack.item in selected) {
                totals[stack.item] = (totals[stack.item] ?: 0) + stack.count
            }
        }

        val displayStacks = ArrayList<ItemStack>(selected.size)
        for (item in selected) {
            val total = totals[item] ?: 0
            if (total > 0 || showEmpty) {
                val st = ItemStack(item, max(1, total))
                // Store real 0-flag via count if >0, else render "0" decoration
                displayStacks.add(if (total == 0) ItemStack(item, 1) else st)
            }
        }

        if (displayStacks.isEmpty()) {
            return if (inEditor) InventoryGridDrawer.drawGrid(ctx, listOf(ItemStack(Items.DIAMOND, 1)), 1, 2f, 0) else HudSize(40f, 40f)
        }

        val cols = max(1, rowLength)
        val rows = ceil(displayStacks.size.toDouble() / cols.toDouble()).toInt().coerceAtLeast(1)
        val cell = 32f
        val gap = 2f
        val pad = 4f
        val totalW = pad * 2f + cols * cell + max(0, cols - 1) * gap
        val totalH = pad * 2f + rows * cell + max(0, rows - 1) * gap

        val selectedList = selected.filter { (totals[it] ?: 0) > 0 || showEmpty }
        selectedList.forEachIndexed { idx, item ->
            val count = totals[item] ?: 0
            val c = idx % cols
            val r = idx / cols
            val cx = pad + c * (cell + gap)
            val cy = pad + r * (cell + gap)
            val st = ItemStack(item, 1)
            ctx.pose().pushMatrix()
            ctx.pose().translate(cx, cy)
            ctx.pose().scale(2f, 2f)
            ctx.item(st, 0, 0)
            ctx.itemDecorations(mc.font, st, 0, 0, count.toString())
            ctx.pose().popMatrix()
        }

        return HudSize(totalW, totalH)
    }
}
