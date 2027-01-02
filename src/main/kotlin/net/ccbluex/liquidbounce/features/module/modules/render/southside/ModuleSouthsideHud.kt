/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Complete 100% native port of SouthsideNextGen's HUD system (no web/CEF, no desktop nanovg natives).
 */
package net.ccbluex.liquidbounce.features.module.modules.render.southside

import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.config.types.group.ToggleableValueGroup
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.combat.killaura.ModuleKillAura
import net.ccbluex.liquidbounce.features.module.modules.render.moonlightarraylist.MoonlightColorUtil
import net.ccbluex.liquidbounce.features.module.modules.render.notifications.NotificationToggleSound
import net.ccbluex.liquidbounce.injection.mixins.minecraft.gui.MixinHudAccessor
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.ui.common.UiAnimation
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.item.isSword
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.Hud
import net.minecraft.client.gui.screens.DisconnectedScreen
import net.minecraft.client.gui.screens.LevelLoadingScreen
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.numbers.NumberFormat
import net.minecraft.network.chat.numbers.StyledFormat
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.world.effect.MobEffectUtil
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerScoreEntry
import net.minecraft.world.scores.PlayerTeam
import java.awt.Color
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Full SouthsideNextGen HUD suite implemented natively with `GuiGraphicsExtractor` + `UiDraw`.
 * Exposes persistent draggable/scalable element entries for Southside ClickGUI's interactive `Edit HUD`.
 */
object ModuleSouthsideHud : ClientModule("SouthsideHUD", ModuleCategories.RENDER) {

    val SOUTHSIDE_LOGO: Identifier = LiquidBounce.identifier("textures/southside/logo.png")
    val SOUTHSIDE_WATERMARK: Identifier = LiquidBounce.identifier("textures/southside/watermark.png")

    enum class WatermarkStyle(override val tag: String) : Tagged {
        SOUTHSIDE("Southside"),
        SIGMA_JELLO("SigmaJello"),
        RETRO("Retro"),
        OLD("Old"),
    }

    enum class WatermarkSubtitle(override val tag: String) : Tagged {
        NONE("None"),
        FPS("FPS"),
        PLAYER("Player"),
        PLAYTIME("Playtime"),
        PING("Ping"),
        AUTO_SWITCH("Auto Switch"),
    }

    enum class ArrayListStyle(override val tag: String) : Tagged {
        SOUTHSIDE("Southside"),
        SIGMA_JELLO("SigmaJello"),
        SIMPLE("Simple"),
    }

    enum class ArrayListFont(override val tag: String, val family: String?, val weight: UiFontWeight) : Tagged {
        WQY("Default", "WQY", UiFontWeight.REGULAR),
        INTER("Inter", "Inter Regular", UiFontWeight.REGULAR),
        JELLO_LIGHT("Jello-Light", "Jello Light", UiFontWeight.REGULAR),
        VANILLA("Vanilla", null, UiFontWeight.REGULAR),
    }

    enum class ArrayListColor(override val tag: String) : Tagged {
        RAINBOW("Rainbow"),
        LIGHT_RAINBOW("LightRainbow"),
        ASTOLFO("Astolfo"),
        CUSTOM("Custom"),
        WEIRD("Weird"),
        VALENTINE("Valentine"),
    }

    enum class TargetHudStyle(override val tag: String) : Tagged {
        VANILLA("Vanilla"),
        RETRO("Retro"),
        MODERN_VANILLA("ModernVanilla"),
        OLD("Old"),
        PLUS("Plus"),
        MYAU("Myau"),
        NEW("New"),
        SOUTHSIDE("Southside"),
        SIMPLE("Simple"),
    }

    enum class PotionStyle(override val tag: String) : Tagged {
        SOUTHSIDE("Southside"),
        SIMPLE("Simple"),
    }

    enum class ScoreboardStyle(override val tag: String) : Tagged {
        MODERN("Modern"),
        SIMPLE("Simple"),
        VANILLA("Vanilla"),
    }

    enum class InventoryStyle(override val tag: String) : Tagged {
        MODERN("Modern"),
        SIMPLE("Simple"),
    }

    // Theme (shared Southside skyRainbow)
    val themeColorSpeed by int("ThemeColorSpeed", 18, 1..54)

    fun skyColor(offset: Int = 0): Int {
        val angle = ((System.currentTimeMillis() / max(1, themeColorSpeed) + offset) % 360L).toInt()
        val hue = (angle % 360) / 360f
        return Color.HSBtoRGB(if (hue < 0.5f) -hue else hue, 0.5f, 1.0f) or 0xFF000000.toInt()
    }

    // HUD Element Descriptor used by Southside HUD Editor
    class HudRect(
        val id: String,
        val displayName: String,
        val getX: () -> Float,
        val setX: (Float) -> Unit,
        val getY: () -> Float,
        val setY: (Float) -> Unit,
        val getScale: () -> Float,
        val setScale: (Float) -> Unit,
        val isEnabled: () -> Boolean,
        var lastW: Float = 100f,
        var lastH: Float = 30f,
        var locked: Boolean = false,
    )

    // -------------------------------------------------------------------------
    // 1. Watermark
    // -------------------------------------------------------------------------
    object WatermarkGroup : ToggleableValueGroup(ModuleSouthsideHud, "Watermark", enabled = true) {
        val style by enumChoice("Style", WatermarkStyle.SOUTHSIDE)
        val clientName by text("ClientName", "Southside")
        val subtitle by enumChoice("Subtitle", WatermarkSubtitle.FPS)
        val glow by boolean("BackgroundGlow", true)
        var x by float("X", 8f, 0f..4000f)
        var y by float("Y", 8f, 0f..4000f)
        var scale by float("Scale", 1.0f, 0.4f..3.0f, "x")
    }

    // -------------------------------------------------------------------------
    // 2. ArrayList
    // -------------------------------------------------------------------------
    object ArrayListGroup : ToggleableValueGroup(ModuleSouthsideHud, "ArrayList", enabled = true) {
        val style by enumChoice("Style", ArrayListStyle.SOUTHSIDE)
        val noRender by boolean("NoRender", true)
        val onlyBind by boolean("OnlyBind", false)
        val removeShadow by boolean("RemoveShadow", false)
        val showSuffix by boolean("ShowSuffix", true)
        val background by boolean("Background", true)
        val round by boolean("RoundBackground", true)
        val font by enumChoice("Font", ArrayListFont.WQY)
        val colorMode by enumChoice("Color", ArrayListColor.RAINBOW)
        val customColor1 by color("CustomColorA", Color4b.WHITE)
        val customColor2 by color("CustomColorB", Color4b(140, 200, 255, 255))
        val customSpeed by float("CustomSpeed", 10f, 5f..20f)
        var x by float("X", 600f, 0f..4000f)
        var y by float("Y", 6f, 0f..4000f)
        var scale by float("Scale", 1.0f, 0.4f..3.0f, "x")
    }

    // -------------------------------------------------------------------------
    // 3. TargetHUD (all 9 Southside styles)
    // -------------------------------------------------------------------------
    object TargetHudGroup : ToggleableValueGroup(ModuleSouthsideHud, "TargetHUD", enabled = true) {
        val style by enumChoice("Style", TargetHudStyle.VANILLA)
        val multipleTargets by boolean("MultipleTargets", true)
        var x by float("X", 300f, 0f..4000f)
        var y by float("Y", 220f, 0f..4000f)
        var scale by float("Scale", 1.0f, 0.4f..3.0f, "x")
    }

    // -------------------------------------------------------------------------
    // 4. Potion Effects
    // -------------------------------------------------------------------------
    object PotionGroup : ToggleableValueGroup(ModuleSouthsideHud, "Potions", enabled = true) {
        val style by enumChoice("Style", PotionStyle.SOUTHSIDE)
        var x by float("X", 8f, 0f..4000f)
        var y by float("Y", 140f, 0f..4000f)
        var scale by float("Scale", 1.0f, 0.4f..3.0f, "x")
    }

    // -------------------------------------------------------------------------
    // 5. Scoreboard
    // -------------------------------------------------------------------------
    object ScoreboardGroup : ToggleableValueGroup(ModuleSouthsideHud, "Scoreboard", enabled = true) {
        val style by enumChoice("Style", ScoreboardStyle.MODERN)
        val noScore by boolean("NoScore", true)
        var x by float("X", 540f, 0f..4000f)
        var y by float("Y", 160f, 0f..4000f)
        var scale by float("Scale", 1.0f, 0.4f..3.0f, "x")
    }

    // -------------------------------------------------------------------------
    // 6. InventoryHUD
    // -------------------------------------------------------------------------
    object InventoryGroup : ToggleableValueGroup(ModuleSouthsideHud, "Inventory", enabled = false) {
        val style by enumChoice("Style", InventoryStyle.MODERN)
        val showBackground by boolean("Background", true)
        val bgAlpha by int("BgAlpha", 120, 0..255)
        val showTitle by boolean("ShowTitle", true)
        val bindToTab by boolean("BindToTab", false)
        var x by float("X", 8f, 0f..4000f)
        var y by float("Y", 240f, 0f..4000f)
        var scale by float("Scale", 1.0f, 0.4f..3.0f, "x")
    }

    // -------------------------------------------------------------------------
    // 7. ItemHUD
    // -------------------------------------------------------------------------
    object ItemHudGroup : ToggleableValueGroup(ModuleSouthsideHud, "ItemHUD", enabled = false) {
        val showDiamond by boolean("Diamond", true)
        val showEmerald by boolean("Emerald", true)
        val showIron by boolean("IronIngot", true)
        val showGold by boolean("GoldIngot", true)
        val showStew by boolean("MushroomStew", true)
        val showBlocks by boolean("ScaffoldBlocks", true)
        val showGodItems by boolean("GodItems", false)
        val hideZero by boolean("HideZeroCount", false)
        var x by float("X", 8f, 0f..4000f)
        var y by float("Y", 330f, 0f..4000f)
        var scale by float("Scale", 1.0f, 0.4f..3.0f, "x")
    }

    // -------------------------------------------------------------------------
    // 8. Notifications (wired to NotificationToggleSound!)
    // -------------------------------------------------------------------------
    object NotificationsGroup : ToggleableValueGroup(ModuleSouthsideHud, "Notifications", enabled = true) {
        val toggleSound by boolean("ToggleSound", true)
        val toggleSoundVolume by float("ToggleSoundVolume", 0.6f, 0f..1f)
        val durationSec by float("Duration", 3.0f, 1.0f..6.0f, "s")
        var x by float("X", 500f, 0f..4000f)
        var y by float("Y", 300f, 0f..4000f)
        var scale by float("Scale", 1.0f, 0.4f..3.0f, "x")
    }

    // -------------------------------------------------------------------------
    // 9. Bottom-right Info
    // -------------------------------------------------------------------------
    object InfoGroup : ToggleableValueGroup(ModuleSouthsideHud, "Info", enabled = true) {
        val userName by text("UserName", "Player")
    }

    init {
        tree(WatermarkGroup)
        tree(ArrayListGroup)
        tree(TargetHudGroup)
        tree(PotionGroup)
        tree(ScoreboardGroup)
        tree(InventoryGroup)
        tree(ItemHudGroup)
        tree(NotificationsGroup)
        tree(InfoGroup)
    }

    val hudElements: List<HudRect> = listOf(
        HudRect("watermark", "Watermark",
            { WatermarkGroup.x }, { WatermarkGroup.x = it },
            { WatermarkGroup.y }, { WatermarkGroup.y = it },
            { WatermarkGroup.scale }, { WatermarkGroup.scale = it },
            { WatermarkGroup.enabled }),
        HudRect("arraylist", "ArrayList",
            { ArrayListGroup.x }, { ArrayListGroup.x = it },
            { ArrayListGroup.y }, { ArrayListGroup.y = it },
            { ArrayListGroup.scale }, { ArrayListGroup.scale = it },
            { ArrayListGroup.enabled }),
        HudRect("targethud", "TargetHUD",
            { TargetHudGroup.x }, { TargetHudGroup.x = it },
            { TargetHudGroup.y }, { TargetHudGroup.y = it },
            { TargetHudGroup.scale }, { TargetHudGroup.scale = it },
            { TargetHudGroup.enabled }),
        HudRect("potions", "Potions",
            { PotionGroup.x }, { PotionGroup.x = it },
            { PotionGroup.y }, { PotionGroup.y = it },
            { PotionGroup.scale }, { PotionGroup.scale = it },
            { PotionGroup.enabled }),
        HudRect("scoreboard", "Scoreboard",
            { ScoreboardGroup.x }, { ScoreboardGroup.x = it },
            { ScoreboardGroup.y }, { ScoreboardGroup.y = it },
            { ScoreboardGroup.scale }, { ScoreboardGroup.scale = it },
            { ScoreboardGroup.enabled }),
        HudRect("inventory", "Inventory",
            { InventoryGroup.x }, { InventoryGroup.x = it },
            { InventoryGroup.y }, { InventoryGroup.y = it },
            { InventoryGroup.scale }, { InventoryGroup.scale = it },
            { InventoryGroup.enabled }),
        HudRect("items", "ItemHUD",
            { ItemHudGroup.x }, { ItemHudGroup.x = it },
            { ItemHudGroup.y }, { ItemHudGroup.y = it },
            { ItemHudGroup.scale }, { ItemHudGroup.scale = it },
            { ItemHudGroup.enabled }),
        HudRect("notifications", "Notifications",
            { NotificationsGroup.x }, { NotificationsGroup.x = it },
            { NotificationsGroup.y }, { NotificationsGroup.y = it },
            { NotificationsGroup.scale }, { NotificationsGroup.scale = it },
            { NotificationsGroup.enabled }),
    )

    private fun rectById(id: String): HudRect = hudElements.first { it.id == id }

    // Runtime state
    private val startTimeMs = System.currentTimeMillis()
    private var lastFrameNanos = 0L
    private var wmCurrentW = 120f
    private var autoSubMode = 1
    private var lastAutoSwitchMs = 0L
    private var isSubFading = false
    private var prevSubText = ""
    private var subAlpha = 1f

    private class ArrAnim(var x: Float = 40f, var y: Float = 0f, var jelloScale: Float = 0f)
    private val arrAnims = IdentityHashMap<ClientModule, ArrAnim>()

    private class PotAnim(var y: Float = 0f, var maxDur: Int = 1)
    private val potAnims = HashMap<String, PotAnim>()

    private class TargetState(
        val entity: LivingEntity,
        var lastSeenMs: Long,
        var y: Float = 0f,
        var hpAnim: Float = 1f,
        var accentAnim: Float = 0f,
        var blockMask: Long = 0L,
    )
    private val targets = LinkedHashMap<Int, TargetState>()
    private var southsideIndicatorY = -60f

    private class NotifEntry(
        val title: String,
        var subtitle: String,
        var severity: NotificationEvent.Severity,
        var createdMs: Long,
        var slideX: Float = 1f,
        var alpha: Float = 0f,
    )
    private val notifList = CopyOnWriteArrayList<NotifEntry>()
    private val sbScratch = ArrayList<PlayerScoreEntry>(16)

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        if (!running) return@handler
        val ent = event.entity
        if (ent is LivingEntity && ent !== mc.player && ent.isAlive) {
            val now = System.currentTimeMillis()
            val st = targets.getOrPut(ent.id) { TargetState(ent, now, hpAnim = (ent.health / max(1f, ent.maxHealth)).coerceIn(0f, 1f)) }
            st.lastSeenMs = now
        }
    }

    @Suppress("unused")
    private val notifHandler = handler<NotificationEvent> { event ->
        if (!running || !NotificationsGroup.enabled) return@handler
        val isToggle = event.severity == NotificationEvent.Severity.ENABLED ||
            event.severity == NotificationEvent.Severity.DISABLED
        if (isToggle && NotificationsGroup.toggleSound) {
            NotificationToggleSound.playForEvent(event, NotificationsGroup.toggleSoundVolume)
        }
        val now = System.currentTimeMillis()
        val title = if (isToggle && event.message.isNotBlank()) event.message else event.title
        val sub = when (event.severity) {
            NotificationEvent.Severity.ENABLED -> UiLocalization.text("Enabled", "已开启")
            NotificationEvent.Severity.DISABLED -> UiLocalization.text("Disabled", "已关闭")
            else -> event.message
        }
        if (isToggle) {
            val existing = notifList.find {
                (it.severity == NotificationEvent.Severity.ENABLED || it.severity == NotificationEvent.Severity.DISABLED) &&
                    it.title.equals(title, ignoreCase = true)
            }
            if (existing != null) {
                existing.subtitle = sub
                existing.severity = event.severity
                existing.createdMs = now
                notifList.remove(existing)
                notifList.add(0, existing)
                return@handler
            }
        }
        notifList.add(0, NotifEntry(title, sub, event.severity, now))
        while (notifList.size > 6) notifList.removeAt(notifList.lastIndex)
    }

    @Suppress("unused")
    private val renderHandler = handler<OverlayRenderEvent> { event ->
        if (!running) return@handler
        if (mc.gui.overlay() != null || mc.gui.hud.isHidden) return@handler
        val screen = mc.gui.screen()
        if (screen is DisconnectedScreen || screen is LevelLoadingScreen) return@handler
        renderAll(event.context, example = false)
    }

    fun renderAll(ctx: GuiGraphicsExtractor, example: Boolean) {
        val nowNs = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0.016f else ((nowNs - lastFrameNanos) / 1e9).toFloat().coerceIn(0.001f, 0.08f)
        lastFrameNanos = nowNs

        val sw = mc.window.guiScaledWidth.toFloat()
        val sh = mc.window.guiScaledHeight.toFloat()

        // Clamp default right-side elements cleanly within the current screen bounds
        if (ArrayListGroup.x == 600f || ArrayListGroup.x > sw - 20f) {
            ArrayListGroup.x = (sw - rectById("arraylist").lastW - 6f).coerceAtLeast(10f)
        }
        if (ScoreboardGroup.x > sw - 20f) ScoreboardGroup.x = (sw - 130f).coerceAtLeast(10f)
        if (NotificationsGroup.x > sw - 20f) NotificationsGroup.x = (sw - 170f).coerceAtLeast(10f)

        if (WatermarkGroup.enabled) renderWatermark(ctx, dt)
        if (ArrayListGroup.enabled) renderArrayList(ctx, dt, sw)
        if (TargetHudGroup.enabled) renderTargetHud(ctx, dt, example)
        if (PotionGroup.enabled) renderPotions(ctx, dt, example)
        if (ScoreboardGroup.enabled) renderScoreboard(ctx, example)
        if (InventoryGroup.enabled) renderInventory(ctx, sw, sh, example)
        if (ItemHudGroup.enabled) renderItemHud(ctx, example)
        if (NotificationsGroup.enabled) renderNotifications(ctx, dt, example)

        if (InfoGroup.enabled) {
            val u = InfoGroup.userName.ifBlank { "Player" }
            val uw = UiDraw.measureText(u, 9.5f, UiFontWeight.REGULAR, customFamily = "WQY")
            val uh = UiDraw.lineHeight(9.5f, UiFontWeight.REGULAR, customFamily = "WQY")
            UiDraw.drawText(ctx, u, sw - uw - 4f, sh - uh - 2f, 9.5f, 0xFFFFFFFF.toInt(),
                UiFontWeight.REGULAR, shadow = true, customFamily = "WQY")
        }
    }

    private fun subtitleText(mode: Int): String = when (mode) {
        1 -> "${mc.fps} FPS"
        2 -> mc.player?.name?.string ?: "Player"
        3 -> {
            val s = (System.currentTimeMillis() - startTimeMs) / 1000L
            String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600L, (s % 3600L) / 60L, s % 60L)
        }
        4 -> {
            val p = mc.player
            val lat = p?.let { mc.connection?.getPlayerInfo(it.uuid)?.latency } ?: 0
            "$lat ms"
        }
        5 -> "Southside NextGen"
        else -> ""
    }

    private fun currentWatermarkSubtitle(): String {
        if (WatermarkGroup.subtitle == WatermarkSubtitle.AUTO_SWITCH) {
            val now = System.currentTimeMillis()
            if (now - lastAutoSwitchMs > 3000L && !isSubFading) {
                prevSubText = subtitleText(autoSubMode)
                autoSubMode = if (autoSubMode >= 4) 1 else autoSubMode + 1
                isSubFading = true
                lastAutoSwitchMs = now
            }
            if (isSubFading) {
                val ft = now - lastAutoSwitchMs
                return when {
                    ft < 300L -> {
                        val t = ft / 300f
                        subAlpha = 1f - if (t < 0.5f) 4 * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
                        prevSubText
                    }
                    ft < 600L -> {
                        val t = (ft - 300f) / 300f
                        subAlpha = if (t < 0.5f) 4 * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
                        subtitleText(autoSubMode)
                    }
                    else -> {
                        isSubFading = false
                        subAlpha = 1f
                        lastAutoSwitchMs = now
                        subtitleText(autoSubMode)
                    }
                }
            }
            return subtitleText(autoSubMode)
        }
        subAlpha = 1f
        return subtitleText(WatermarkGroup.subtitle.ordinal)
    }

    // -------------------------------------------------------------------------
    // Watermark (all 4 Southside styles)
    // -------------------------------------------------------------------------
    private fun renderWatermark(ctx: GuiGraphicsExtractor, dt: Float) {
        val x = WatermarkGroup.x
        val y = WatermarkGroup.y
        val s = WatermarkGroup.scale.coerceIn(0.4f, 3.0f)
        val rect = rectById("watermark")
        val clientName = WatermarkGroup.clientName.trim().ifEmpty { "Southside" }

        when (WatermarkGroup.style) {
            WatermarkStyle.SOUTHSIDE -> {
                val sub = currentWatermarkSubtitle()
                val full = if (sub.isEmpty()) "$clientName NextGen" else "$clientName NextGen · $sub"
                val textPx = 9.8f * s
                val targetW = UiDraw.measureText(full, textPx, UiFontWeight.SEMIBOLD) + 28.5f * s
                wmCurrentW = UiAnimation.expLerp(wmCurrentW, targetW, 14f, dt)
                val h = 18.5f * s
                rect.lastW = wmCurrentW; rect.lastH = h
                UiDraw.fillBox(
                    ctx, x, y, wmCurrentW, h,
                    ARGB.color(180, 129, 129, 129),
                    radius = 5f * s,
                    shadowColor = if (WatermarkGroup.glow) ARGB.color(180, 167, 166, 166) else 0,
                    shadowBlur = if (WatermarkGroup.glow) 10f * s else 0f,
                )
                // Exact real icon_white.svg (15x15 scaled)
                UiDraw.drawTextureRect(ctx, SOUTHSIDE_LOGO, x + 4.5f * s, y + 1.75f * s, 15f * s, 15f * s, 0xFFFFFFFF.toInt())
                UiDraw.drawText(
                    ctx, full, x + 22f * s, y + (h - textPx) * 0.5f - 0.25f * s,
                    textPx, ARGB.color((255f * subAlpha).roundToInt(), 255, 255, 255),
                    UiFontWeight.SEMIBOLD, shadow = false,
                )
            }
            WatermarkStyle.SIGMA_JELLO -> {
                val w = 85f * s; val h = 52f * s
                rect.lastW = w; rect.lastH = h
                UiDraw.drawTextureRect(ctx, SOUTHSIDE_WATERMARK, x, y, w, h, 0xFFFFFFFF.toInt())
            }
            WatermarkStyle.RETRO -> {
                val nameW = UiDraw.measureText(clientName, 14f * s, UiFontWeight.SEMIBOLD)
                val w = max(132f * s, 50f * s + nameW)
                val h = 42f * s
                val leftW = 36f * s
                val rad = 7f * s
                rect.lastW = w; rect.lastH = h
                UiDraw.fillCssBox(ctx, x + leftW, y, w - leftW, h, 0f, rad, rad, 0f, ARGB.color(127, 0, 0, 0))
                UiDraw.fillCssBox(ctx, x, y, leftW, h, rad, 0f, 0f, rad, 0xFFFFFFFF.toInt())
                UiDraw.drawTextureRect(ctx, SOUTHSIDE_LOGO, x + (leftW - 26f * s) * 0.5f, y + (h - 26f * s) * 0.5f, 26f * s, 26f * s, 0xFF000000.toInt())
                UiDraw.drawText(ctx, clientName, x + leftW + 7f * s, y + 9f * s, 14f * s, 0xFFFFFFFF.toInt(), UiFontWeight.SEMIBOLD, false)
                UiDraw.drawText(ctx, "Next Generation", x + leftW + 7f * s, y + 25f * s, 9f * s, 0xFFC8C8C8.toInt(), UiFontWeight.REGULAR, false)
            }
            WatermarkStyle.OLD -> {
                val main = "$clientName   "
                val sub = "nextgen"
                val mw = UiDraw.measureText(main, 15f * s, UiFontWeight.SEMIBOLD)
                val sw = UiDraw.measureText(sub, 10.5f * s, UiFontWeight.REGULAR)
                val pad = 6f * s
                val w = mw + sw + pad * 2f
                val h = 15f * s + pad * 2f
                rect.lastW = w; rect.lastH = h
                UiDraw.fillBox(ctx, x, y, w, h, ARGB.color(100, 0, 0, 0), radius = 6f * s,
                    shadowColor = ARGB.color(80, 0, 0, 0), shadowBlur = 8f * s)
                UiDraw.drawText(ctx, main, x + pad, y + pad, 15f * s, skyColor(0), UiFontWeight.SEMIBOLD, false)
                UiDraw.drawText(ctx, sub, x + pad + mw, y + pad + 4f * s, 10.5f * s, 0xFFEEEEEE.toInt(), UiFontWeight.REGULAR, false)
            }
        }
    }

    // -------------------------------------------------------------------------
    // ArrayList (all 3 Southside styles: Southside, SigmaJello, Simple)
    // -------------------------------------------------------------------------
    private fun arrShouldDisplay(m: ClientModule): Boolean {
        if (!m.enabled || m.hidden) return false
        if (ArrayListGroup.noRender && m.category == ModuleCategories.RENDER) return false
        if (ArrayListGroup.onlyBind && m.bind.boundKey.value <= 0) return false
        return true
    }

    private fun arrText(m: ClientModule): String {
        if (!ArrayListGroup.showSuffix) return m.name
        val t = m.tag?.replace(Regex("§."), "")?.trim().orEmpty()
        return if (t.isEmpty()) m.name else "${m.name} $t"
    }

    private fun arrColor(maybeY: Float): Int = when (ArrayListGroup.colorMode) {
        ArrayListColor.CUSTOM -> MoonlightColorUtil.gradientOffset(
            ArrayListGroup.customColor1.argb, ArrayListGroup.customColor2.argb,
            abs(System.currentTimeMillis() / 100.0 * ArrayListGroup.customSpeed) / 100.0 + maybeY / 50.0
        )
        ArrayListColor.RAINBOW -> Color.HSBtoRGB(
            (((System.currentTimeMillis() / 10.0 * ArrayListGroup.customSpeed + maybeY * 30.0) % 6000.0) / 6000.0).toFloat(),
            0.85f, 1f
        ) or 0xFF000000.toInt()
        ArrayListColor.LIGHT_RAINBOW -> Color.HSBtoRGB(
            (((System.currentTimeMillis() / 10.0 * ArrayListGroup.customSpeed + maybeY * 30.0) % 6000.0) / 6000.0).toFloat(),
            0.55f, 1f
        ) or 0xFF000000.toInt()
        ArrayListColor.ASTOLFO -> MoonlightColorUtil.gradientOffset(0xFFFF3CEA.toInt(), 0xFF1BB3FF.toInt(),
            abs(System.currentTimeMillis() / 100.0 * ArrayListGroup.customSpeed) / 100.0 + maybeY / 50.0)
        ArrayListColor.WEIRD -> MoonlightColorUtil.gradientOffset(0xFFFFB041.toInt(), 0xFF83FF5A.toInt(),
            abs(System.currentTimeMillis() / 100.0 * ArrayListGroup.customSpeed) / 100.0 + maybeY / 50.0)
        ArrayListColor.VALENTINE -> MoonlightColorUtil.gradientOffset(0xFFFF69B4.toInt(), 0xFFFFD1DC.toInt(),
            abs(System.currentTimeMillis() / 100.0 * ArrayListGroup.customSpeed) / 100.0 + maybeY / 50.0)
    }

    private fun renderArrayList(ctx: GuiGraphicsExtractor, dt: Float, sw: Float) {
        val rect = rectById("arraylist")
        val s = ArrayListGroup.scale.coerceIn(0.4f, 3.0f)
        val x = ArrayListGroup.x
        val y = ArrayListGroup.y
        val f = ArrayListGroup.font
        val px = 6.5f * s

        fun measure(text: String): Float =
            if (f.family == null) mc.font.width(text) * (px / 9f)
            else UiDraw.measureText(text, px, f.weight, customFamily = f.family)

        fun drawTxt(text: String, tx: Float, ty: Float, col: Int) {
            if (f.family == null) {
                val sc = px / 9f
                ctx.pose().pushMatrix()
                ctx.pose().translate(tx, ty)
                ctx.pose().scale(sc, sc)
                ctx.text(mc.font, text, 0, 0, col, !ArrayListGroup.removeShadow)
                ctx.pose().popMatrix()
            } else {
                UiDraw.drawText(ctx, text, tx, ty, px, col, f.weight, shadow = !ArrayListGroup.removeShadow, customFamily = f.family)
            }
        }

        val enabled = ModuleManager.filter { arrShouldDisplay(it) }.sortedByDescending { measure(arrText(it)) }
        when (ArrayListGroup.style) {
            ArrayListStyle.SOUTHSIDE -> {
                val rowH = px + 3f * s
                val rightSide = x + rect.lastW * 0.5f > sw * 0.5f
                val anchorRight = if (rightSide) min(sw - 4f, x + rect.lastW) else x
                var curY = 0f
                var maxW = 40f * s
                val size = enabled.size
                for ((i, m) in enabled.withIndex()) {
                    val a = arrAnims.getOrPut(m) { ArrAnim() }
                    a.x = UiAnimation.expLerp(a.x, 0f, 16f, dt)
                    a.y = UiAnimation.expLerp(a.y, curY, 16f, dt)
                    val full = arrText(m)
                    val tw = measure(full)
                    val w = tw + 4.8f * s
                    maxW = max(maxW, w)
                    val rx = if (rightSide) anchorRight - w + a.x else x - a.x
                    val ry = y + a.y

                    if (ArrayListGroup.background) {
                        var rTL = 0f; var rTR = 0f; var rBR = 0f; var rBL = 0f
                        if (ArrayListGroup.round) {
                            val rad = 3f * s
                            if (size == 1) { rTL = rad; rTR = rad; rBR = rad; rBL = rad } else {
                                val nextW = if (i < size - 1) measure(arrText(enabled[i + 1])) + 4.8f * s else 0f
                                if (rightSide) {
                                    if (i == 0) { rTL = rad; rTR = rad }
                                    if (i == size - 1) { rBR = rad; rBL = rad } else rBL = min(rad, max(0f, w - nextW))
                                } else {
                                    if (i == 0) { rTL = rad; rTR = rad }
                                    if (i == size - 1) { rBR = rad; rBL = rad } else rBR = min(rad, max(0f, w - nextW))
                                }
                            }
                        }
                        UiDraw.fillCssBox(ctx, rx, ry, w, rowH, rTL, rTR, rBR, rBL, ARGB.color(100, 32, 32, 32))
                    }
                    val col = arrColor(ry + rowH * 0.5f)
                    val nw = measure(m.name)
                    val ty = ry + (rowH - px) * 0.5f - 0.3f * s
                    drawTxt(m.name, rx + 2.4f * s, ty, col)
                    val suf = full.removePrefix(m.name)
                    if (suf.isNotEmpty()) drawTxt(suf, rx + 2.4f * s + nw, ty, 0xFFCFCFCF.toInt())
                    curY += rowH
                }
                rect.lastW = maxW; rect.lastH = max(18f * s, curY)
            }
            ArrayListStyle.SIGMA_JELLO -> {
                val jPx = 11f * s
                val rowH = jPx + 2f * s
                var curY = y
                var maxW = 50f * s
                val rightAnchor = x + rect.lastW
                for (m in enabled) {
                    val a = arrAnims.getOrPut(m) { ArrAnim() }
                    a.jelloScale = UiAnimation.expLerp(a.jelloScale, 1f, 12f, dt)
                    val w = UiDraw.measureText(m.name, jPx, UiFontWeight.REGULAR, customFamily = "Jello Light")
                    maxW = max(maxW, w)
                    val tx = rightAnchor - w
                    UiDraw.fillBox(ctx, tx - 3f, curY - 1f, w + 6f, jPx + 2f, ARGB.color(26, 255, 255, 255),
                        radius = jPx * 0.5f, shadowColor = ARGB.color(75, 255, 255, 255), shadowBlur = 6f * s)
                    UiDraw.drawText(ctx, m.name, tx, curY, jPx, 0xF2FFFFFF.toInt(), UiFontWeight.REGULAR, shadow = false, customFamily = "Jello Light")
                    curY += rowH
                }
                rect.lastW = maxW; rect.lastH = max(18f * s, curY - y)
            }
            ArrayListStyle.SIMPLE -> {
                var curY = y
                var maxW = 40f * s
                for (m in enabled) {
                    val tw = mc.font.width(m.name) * s
                    maxW = max(maxW, tw)
                    ctx.pose().pushMatrix()
                    ctx.pose().translate(x, curY)
                    ctx.pose().scale(s, s)
                    ctx.text(mc.font, m.name, 0, 0, -1, true)
                    ctx.pose().popMatrix()
                    curY += 9f * s
                }
                rect.lastW = maxW; rect.lastH = max(18f * s, curY - y)
            }
        }
    }

    // -------------------------------------------------------------------------
    // TargetHUD — ALL 9 Southside styles restored natively!
    // -------------------------------------------------------------------------
    private fun skinOf(e: LivingEntity): Identifier = when (e) {
        is AbstractClientPlayer -> e.skin.body().texturePath()
        is Player -> DefaultPlayerSkin.get(e.uuid).body().texturePath()
        else -> DefaultPlayerSkin.getDefaultTexture()
    }

    private fun renderTargetHud(ctx: GuiGraphicsExtractor, dt: Float, example: Boolean) {
        val now = System.currentTimeMillis()
        val rect = rectById("targethud")
        val s = TargetHudGroup.scale.coerceIn(0.4f, 3.0f)
        val x = TargetHudGroup.x
        val y = TargetHudGroup.y

        val auraTarget = when {
            net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.ModuleKrsKillAura.running ->
                net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.ModuleKrsKillAura.closestEntity
            ModuleKillAura.running -> ModuleKillAura.targetTracker.target
            else -> null
        }
        if (auraTarget != null && auraTarget.isAlive) {
            val st = targets.getOrPut(auraTarget.id) { TargetState(auraTarget, now) }
            st.lastSeenMs = now
        }
        targets.entries.removeIf { !it.value.entity.isAlive || now - it.value.lastSeenMs > 5000L }

        val activeList: List<TargetState> = if (targets.isEmpty()) {
            if (example && mc.player != null) listOf(TargetState(mc.player!!, now)) else emptyList()
        } else {
            val list = targets.values.filter { TargetHudGroup.multipleTargets || it.entity === auraTarget }
            if (list.isEmpty() && example && mc.player != null) listOf(TargetState(mc.player!!, now)) else list
        }

        val stStyle = TargetHudGroup.style
        val baseW = when (stStyle) {
            TargetHudStyle.VANILLA, TargetHudStyle.RETRO -> 158f
            TargetHudStyle.MODERN_VANILLA, TargetHudStyle.MYAU -> 148f
            TargetHudStyle.SIMPLE -> 146f
            TargetHudStyle.OLD, TargetHudStyle.PLUS -> 160f
            TargetHudStyle.NEW -> 170f
            TargetHudStyle.SOUTHSIDE -> 126f
        } * s
        val baseH = when (stStyle) {
            TargetHudStyle.VANILLA -> 44f
            TargetHudStyle.RETRO -> 50f
            TargetHudStyle.MODERN_VANILLA, TargetHudStyle.OLD, TargetHudStyle.PLUS, TargetHudStyle.MYAU -> 38f
            TargetHudStyle.SIMPLE -> 42f
            TargetHudStyle.NEW -> 54f
            TargetHudStyle.SOUTHSIDE -> 44f
        } * s
        rect.lastW = baseW; rect.lastH = baseH
        if (activeList.isEmpty()) return

        var ty = 0f
        var indTarget = -60f
        for (st in activeList) {
            val e = st.entity
            val hp = e.health.coerceAtLeast(0f)
            val maxHp = max(1f, e.maxHealth)
            val pct = (hp / maxHp).coerceIn(0f, 1f)
            st.hpAnim = UiAnimation.expLerp(st.hpAnim, pct, 10f, dt)
            val isMain = e === auraTarget
            st.accentAnim = UiAnimation.expLerp(st.accentAnim, if (isMain) 1f else 0f, 12f, dt)
            val exiting = !example && now - st.lastSeenMs > 1500L
            st.y = UiAnimation.expLerp(st.y, if (exiting) -45f * s else ty, 12f, dt)
            if (isMain) indTarget = st.y
            if (e.isBlocking) st.blockMask = (st.blockMask shl 1) or 1L else st.blockMask = st.blockMask shl 1
            val blockPct = java.lang.Long.bitCount(st.blockMask and 0xFFFFFL) * 5
            val cy = y + st.y
            val name = e.name.string
            val skin = skinOf(e)

            when (stStyle) {
                TargetHudStyle.VANILLA -> {
                    val rad = 7.5f * s
                    UiDraw.fillBox(ctx, x, cy, baseW, baseH, ARGB.color(191, 34, 35, 38), radius = rad)
                    UiDraw.withCssScissor(ctx, x, cy, baseW * st.hpAnim, baseH) {
                        UiDraw.fillBox(ctx, x, cy, baseW, baseH, ARGB.color(30, 255, 255, 255), radius = rad)
                    }
                    if (st.accentAnim > 0.02f) {
                        UiDraw.fillBox(ctx, x, cy, 3.6f * s, baseH, ARGB.color((255 * st.accentAnim).roundToInt(), 255, 255, 255), radius = 2f * s,
                            shadowColor = ARGB.color((160 * st.accentAnim).roundToInt(), 255, 255, 255), shadowBlur = 7f * s)
                    }
                    UiDraw.drawPlayerFaceRounded(ctx, skin, x + 13f * s, cy + (baseH - 25.5f * s) * 0.5f, 25.5f * s, 5.5f * s)
                    UiDraw.drawText(ctx, name, x + 46f * s, cy + 10.5f * s, 11f * s, -1, UiFontWeight.SEMIBOLD, false)
                    UiDraw.drawText(ctx, String.format(Locale.ROOT, "Health: %.1f", hp), x + 46f * s, cy + 26f * s, 7.2f * s, 0xFFE2E2E2.toInt(), UiFontWeight.REGULAR, false)
                }
                TargetHudStyle.RETRO -> {
                    val rad = 7.5f * s
                    val fillW = baseW * st.hpAnim
                    val extra = String.format(Locale.ROOT, "Health: %.1f / %.1f", hp, maxHp)
                    UiDraw.withCssScissor(ctx, x + fillW, cy, baseW - fillW, baseH) {
                        UiDraw.fillBox(ctx, x, cy, baseW, baseH, ARGB.color(191, 34, 35, 38), radius = rad)
                        UiDraw.drawText(ctx, name, x + 48f * s, cy + 12f * s, 11.5f * s, -1, UiFontWeight.SEMIBOLD, false)
                        UiDraw.drawText(ctx, extra, x + 48f * s, cy + 28f * s, 8.5f * s, -1, UiFontWeight.REGULAR, false)
                    }
                    UiDraw.withCssScissor(ctx, x, cy, fillW, baseH) {
                        UiDraw.fillBox(ctx, x, cy, baseW, baseH, ARGB.color(200, 255, 255, 255), radius = rad)
                        UiDraw.drawText(ctx, name, x + 48f * s, cy + 12f * s, 11.5f * s, 0xFF000000.toInt(), UiFontWeight.SEMIBOLD, false)
                        UiDraw.drawText(ctx, extra, x + 48f * s, cy + 28f * s, 8.5f * s, 0xFF000000.toInt(), UiFontWeight.REGULAR, false)
                    }
                    UiDraw.drawPlayerFaceRounded(ctx, skin, x + 10f * s, cy + (baseH - 32f * s) * 0.5f, 32f * s, 3f * s)
                }
                TargetHudStyle.MODERN_VANILLA, TargetHudStyle.MYAU -> {
                    val rad = if (stStyle == TargetHudStyle.MODERN_VANILLA) 7f * s else 0f
                    UiDraw.fillBox(ctx, x, cy, baseW, baseH, ARGB.color(115, 20, 20, 20), radius = rad,
                        borderColor = ARGB.color(55, 255, 255, 255), borderWidth = 1f * s)
                    UiDraw.drawPlayerFaceRounded(ctx, skin, x + 6f * s, cy + 6f * s, 26f * s, if (rad > 0f) 4f * s else 0f)
                    UiDraw.drawText(ctx, name, x + 38f * s, cy + 8f * s, 9f * s, -1, UiFontWeight.REGULAR, false)
                    val bx = x + 38f * s; val by = cy + 24f * s; val bw = baseW - 46f * s; val bh = 5.5f * s
                    UiDraw.fillBox(ctx, bx, by, bw, bh, ARGB.color(90, 0, 0, 0), radius = if (rad > 0f) bh * 0.5f else 0f)
                    val hCol = Color.HSBtoRGB(pct / 3f, 1f, 1f) or 0xFF000000.toInt()
                    UiDraw.fillBox(ctx, bx, by, bw * st.hpAnim, bh, hCol, radius = if (rad > 0f) bh * 0.5f else 0f)
                }
                TargetHudStyle.OLD -> {
                    val txt = String.format(Locale.ROOT, "%s %.1f HP", name, hp)
                    val tw = UiDraw.measureText(txt, 14f * s, UiFontWeight.SEMIBOLD)
                    val w = tw + 16f * s
                    UiDraw.fillBox(ctx, x, cy, w, baseH, ARGB.color(105, 0, 0, 0), radius = 7f * s,
                        shadowColor = ARGB.color(85, 0, 0, 0), shadowBlur = 8f * s)
                    UiDraw.drawText(ctx, txt, x + 8f * s, cy + (baseH - 14f * s) * 0.5f, 14f * s, skyColor(0), UiFontWeight.SEMIBOLD, false)
                }
                TargetHudStyle.PLUS -> {
                    val txt = String.format(Locale.ROOT, "%s %.1f HP", name, hp)
                    val tw = UiDraw.measureText(txt, 11.5f * s, UiFontWeight.SEMIBOLD)
                    val w = max(baseW, tw + 44f * s)
                    UiDraw.fillBox(ctx, x, cy, w, baseH, ARGB.color(105, 0, 0, 0), radius = 7f * s,
                        shadowColor = ARGB.color(85, 0, 0, 0), shadowBlur = 8f * s)
                    UiDraw.drawPlayerFaceRounded(ctx, skin, x + 6f * s, cy + 5f * s, 28f * s, 4f * s)
                    UiDraw.drawText(ctx, txt, x + 39f * s, cy + 6f * s, 11.5f * s, skyColor(0), UiFontWeight.SEMIBOLD, false)
                    val bw = w - 45f * s
                    UiDraw.fillBox(ctx, x + 39f * s, cy + baseH - 11f * s, bw, 5.5f * s, ARGB.color(80, 0, 0, 0), radius = 2.75f * s)
                    val hCol = Color.HSBtoRGB(pct / 3f, 1f, 1f) or 0xFF000000.toInt()
                    UiDraw.fillBox(ctx, x + 39f * s, cy + baseH - 11f * s, bw * st.hpAnim, 5.5f * s, hCol, radius = 2.75f * s)
                }
                TargetHudStyle.NEW -> {
                    val rad = 10f * s; val pad = 10f * s
                    UiDraw.fillBox(ctx, x, cy, baseW, baseH, ARGB.color(120, 8, 9, 14), radius = rad,
                        borderColor = ARGB.color(50, 255, 255, 255), borderWidth = 1f * s)
                    UiDraw.drawText(ctx, name, x + pad, cy + pad, 11f * s, -1, UiFontWeight.SEMIBOLD, false)
                    val pctTxt = "${(st.hpAnim * 100f).roundToInt()}%"
                    val pw = UiDraw.measureText(pctTxt, 9.5f * s, UiFontWeight.SEMIBOLD)
                    UiDraw.drawText(ctx, pctTxt, x + baseW - pad - pw, cy + pad + 1f * s, 9.5f * s, -1, UiFontWeight.SEMIBOLD, false)
                    val bw = baseW - pad * 2f; val bh = 6f * s; val by = cy + baseH - pad - bh
                    UiDraw.fillBox(ctx, x + pad, by, bw, bh, ARGB.color(180, 18, 20, 28), radius = bh * 0.5f)
                    UiDraw.fillBox(ctx, x + pad, by, bw * st.hpAnim, bh, 0xFF7094FF.toInt(), radius = bh * 0.5f)
                    UiDraw.fillBox(ctx, x + pad, by, bw, bh * 0.5f, ARGB.color(26, 255, 255, 255), radius = bh * 0.5f)
                }
                TargetHudStyle.SOUTHSIDE -> {
                    val mainH = 29f * s; val gap = 2f * s; val infoH = 13f * s; val rad = 3f * s
                    UiDraw.fillBox(ctx, x, cy, baseW, mainH, ARGB.color(150, 0, 0, 0), radius = rad,
                        shadowColor = ARGB.color(55, 15, 15, 30), shadowBlur = 8f * s)
                    UiDraw.fillBox(ctx, x, cy + mainH + gap, baseW, infoH, ARGB.color(150, 0, 0, 0), radius = rad,
                        shadowColor = ARGB.color(45, 15, 15, 30), shadowBlur = 6f * s)
                    UiDraw.drawPlayerFaceRounded(ctx, skin, x + 5f * s, cy + 2.5f * s, 24f * s, 2f * s)
                    val contentX = x + 34f * s
                    val maxNW = baseW - 40f * s
                    val disp = UiDraw.ellipsize(name, maxNW, 8.5f * s, UiFontWeight.SEMIBOLD)
                    UiDraw.drawText(ctx, disp, contentX, cy + 6f * s, 8.5f * s, -1, UiFontWeight.SEMIBOLD, false)
                    val barY = cy + 20f * s; val bh = 2.5f * s
                    UiDraw.fillBox(ctx, contentX, barY, maxNW, bh, ARGB.color(200, 40, 40, 40), radius = bh * 0.5f)
                    if (st.hpAnim > 0.02f) {
                        UiDraw.fillBox(ctx, contentX, barY, maxNW * st.hpAnim, bh, -1, radius = bh * 0.5f,
                            shadowColor = ARGB.color(65, 120, 160, 255), shadowBlur = 4f * s)
                    }
                    UiDraw.drawText(ctx, String.format(Locale.ROOT, "HP: %.1f  Block: %d%%", hp, blockPct),
                        x + 6f * s, cy + mainH + gap + 2.5f * s, 7.2f * s, 0xFFDDDDDD.toInt(), UiFontWeight.REGULAR, false)
                }
                TargetHudStyle.SIMPLE -> {
                    UiDraw.fillBox(ctx, x, cy, baseW, baseH, ARGB.color(180, 0, 0, 0))
                    UiDraw.drawPlayerFaceRounded(ctx, skin, x + 5f * s, cy + 5f * s, 32f * s, 0f)
                    UiDraw.drawText(ctx, name, x + 43f * s, cy + 7f * s, 9.5f * s, -1, UiFontWeight.SEMIBOLD, false)
                    UiDraw.drawText(ctx, String.format(Locale.ROOT, "%.1f HP", hp), x + 43f * s, cy + 20f * s, 8f * s, 0xFFB4B4B4.toInt(), UiFontWeight.REGULAR, false)
                    val bw = baseW - 50f * s
                    UiDraw.fillBox(ctx, x + 43f * s, cy + baseH - 10f * s, bw, 3f * s, ARGB.color(35, 255, 255, 255))
                    UiDraw.fillBox(ctx, x + 43f * s, cy + baseH - 10f * s, bw * st.hpAnim, 3f * s, ARGB.color(220, 255, 255, 255))
                }
            }
            if (!exiting) ty += baseH + 6f * s
        }
        if (stStyle == TargetHudStyle.SOUTHSIDE) {
            southsideIndicatorY = UiAnimation.expLerp(southsideIndicatorY, indTarget, 14f, dt)
            if (southsideIndicatorY > -40f * s) {
                UiDraw.fillBox(ctx, x - 4.5f * s, y + southsideIndicatorY + 4f * s, 2f * s, baseH - 8f * s, -1, radius = 1f * s)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Potion HUD — inverted white-to-black scissor progress bars + MC sprites
    // -------------------------------------------------------------------------
    private fun renderPotions(ctx: GuiGraphicsExtractor, dt: Float, example: Boolean) {
        val player = mc.player ?: return
        val level = mc.level ?: return
        val rect = rectById("potions")
        val s = PotionGroup.scale.coerceIn(0.4f, 3.0f)
        val x = PotionGroup.x
        val y = PotionGroup.y
        val w = 138f * s
        val rowH = 33.5f * s
        val effects = player.activeEffects.toList()
        rect.lastW = w
        rect.lastH = max(rowH, effects.size * (rowH + 1f * s))
        if (effects.isEmpty()) {
            if (example) {
                UiDraw.fillBox(ctx, x, y, w, rowH, ARGB.color(115, 0, 0, 0), radius = 5f * s)
                UiDraw.drawText(ctx, "Speed II", x + 28f * s, y + 6f * s, 9.5f * s, -1, UiFontWeight.SEMIBOLD, false)
                UiDraw.drawText(ctx, "1:24", x + w - 26f * s, y + 17f * s, 8f * s, 0xFFE0E0E0.toInt(), UiFontWeight.REGULAR, false)
            }
            return
        }

        val isSimple = PotionGroup.style == PotionStyle.SIMPLE
        val rad = 5f * s
        var curY = 0f
        for ((i, inst) in effects.withIndex()) {
            val key = inst.effect.value().descriptionId
            val anim = potAnims.getOrPut(key) { PotAnim(curY, max(1, inst.duration)) }
            if (inst.duration > anim.maxDur) anim.maxDur = inst.duration
            anim.y = UiAnimation.expLerp(anim.y, curY, 12f, dt)
            val py = y + anim.y
            val pct = (inst.duration.toFloat() / max(1, anim.maxDur).toFloat()).coerceIn(0f, 1f)
            val label = inst.effect.value().displayName.string + (if (inst.amplifier > 0) " ${inst.amplifier + 1}" else "")
            val dur = MobEffectUtil.formatDuration(inst, 1f, level.tickRateManager().tickrate()).string
            val dw = UiDraw.measureText(dur, 7.5f * s, UiFontWeight.REGULAR)

            if (isSimple) {
                UiDraw.fillBox(ctx, x, py, w, rowH, ARGB.color(130, 0, 0, 0), radius = rad)
                UiDraw.drawText(ctx, label, x + 28f * s, py + 6f * s, 9.5f * s, -1, UiFontWeight.SEMIBOLD, false)
                UiDraw.drawText(ctx, dur, x + w - dw - 5f * s, py + 17f * s, 7.5f * s, 0xFFDDDDDD.toInt(), UiFontWeight.REGULAR, false)
            } else {
                val rTop = if (i == 0 || effects.size == 1) rad else 0f
                val rBot = if (i == effects.size - 1 || effects.size == 1) rad else 0f
                val barW = w * pct
                UiDraw.withCssScissor(ctx, x + barW, py, w - barW, rowH) {
                    UiDraw.fillCssBox(ctx, x, py, w, rowH, rTop, rTop, rBot, rBot, ARGB.color(77, 0, 0, 0))
                    UiDraw.drawText(ctx, label, x + 29f * s, py + 7f * s, 10.2f * s, -1, UiFontWeight.SEMIBOLD, false)
                    UiDraw.drawText(ctx, dur, x + w - dw - 6f * s, py + 19f * s, 8f * s, -1, UiFontWeight.REGULAR, false)
                }
                UiDraw.withCssScissor(ctx, x, py, barW, rowH) {
                    UiDraw.fillCssBox(ctx, x, py, w, rowH, rTop, rTop, rBot, rBot, ARGB.color(135, 255, 255, 255))
                    UiDraw.drawText(ctx, label, x + 29f * s, py + 7f * s, 10.2f * s, 0xFF000000.toInt(), UiFontWeight.SEMIBOLD, false)
                    UiDraw.drawText(ctx, dur, x + w - dw - 6f * s, py + 19f * s, 8f * s, 0xFF000000.toInt(), UiFontWeight.REGULAR, false)
                }
            }
            ctx.pose().pushMatrix()
            ctx.pose().translate(x + 5f * s, py + (rowH - 18f * s) * 0.5f)
            ctx.pose().scale(s, s)
            ctx.blitSprite(RenderPipelines.GUI_TEXTURED, Hud.getMobEffectSprite(inst.effect), 0, 0, 18, 18)
            ctx.pose().popMatrix()
            curY += rowH + 1f * s
        }
    }

    // -------------------------------------------------------------------------
    // Scoreboard — Modern / Simple / Vanilla
    // -------------------------------------------------------------------------
    private fun renderScoreboard(ctx: GuiGraphicsExtractor, example: Boolean) {
        val level = mc.level ?: return
        val player = mc.player ?: return
        val rect = rectById("scoreboard")
        val s = ScoreboardGroup.scale.coerceIn(0.4f, 3.0f)
        val x = ScoreboardGroup.x
        val y = ScoreboardGroup.y

        val sb = level.scoreboard
        val obj = sb.getPlayersTeam(player.scoreboardName)?.color?.orElse(null)?.let { sb.getDisplayObjective(it.displaySlot()) }
            ?: sb.getDisplayObjective(DisplaySlot.SIDEBAR)
        val titleComp: Component
        val entries: List<Pair<Component, Component?>>
        if (obj == null) {
            if (!example) return
            titleComp = Component.literal("Scoreboard")
            entries = listOf(
                Component.literal("Player 1") to if (ScoreboardGroup.noScore) null else Component.literal("12"),
                Component.literal("Player 2") to if (ScoreboardGroup.noScore) null else Component.literal("7"),
                Component.literal("Player 3") to if (ScoreboardGroup.noScore) null else Component.literal("3"),
            )
        } else {
            val nf: NumberFormat = obj.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT)
            sbScratch.clear()
            for (e in sb.listPlayerScores(obj)) if (!e.isHidden) sbScratch.add(e)
            sbScratch.sortWith(MixinHudAccessor.getScoreboardEntryComparator())
            titleComp = obj.displayName
            entries = sbScratch.take(15).map { e ->
                val pTeam = sb.getPlayersTeam(e.owner())
                PlayerTeam.formatNameForTeam(pTeam, e.ownerName()) to
                    if (ScoreboardGroup.noScore) null else e.formatValue(nf)
            }
        }

        val pad = 5f
        val titleH = if (ScoreboardGroup.style == ScoreboardStyle.VANILLA) 9f else 15f
        val rowH = 9f
        val colonW = mc.font.width(": ")
        var maxW = mc.font.width(titleComp)
        for ((n, sc) in entries) {
            val rw = mc.font.width(n) + (sc?.let { colonW + mc.font.width(it) } ?: 0)
            maxW = max(maxW, rw)
        }
        val baseW = maxW + pad * 2f
        val baseH = titleH + (if (entries.isEmpty()) rowH else entries.size * rowH) + pad * 1.4f
        rect.lastW = baseW * s; rect.lastH = baseH * s

        when (ScoreboardGroup.style) {
            ScoreboardStyle.MODERN -> {
                val r = 5f * s
                UiDraw.fillBox(ctx, x, y, baseW * s, baseH * s, ARGB.color(76, 0, 0, 0), radius = r)
                UiDraw.fillCssBox(ctx, x, y, baseW * s, titleH * s, r, r, 0f, 0f, ARGB.color(102, 0, 0, 0))
            }
            ScoreboardStyle.SIMPLE -> {
                UiDraw.fillBox(ctx, x, y, baseW * s, baseH * s, 0xB4000000.toInt())
                UiDraw.fillBox(ctx, x, y, baseW * s, titleH * s, 0x20FFFFFF)
            }
            ScoreboardStyle.VANILLA -> {
                UiDraw.fillBox(ctx, x, y, baseW * s, baseH * s, 0x50000000)
                UiDraw.fillBox(ctx, x, y, baseW * s, titleH * s, 0x60303030)
            }
        }

        ctx.pose().pushMatrix()
        ctx.pose().translate(x, y)
        ctx.pose().scale(s, s)
        val tw = mc.font.width(titleComp)
        ctx.text(mc.font, titleComp, ((baseW - tw) * 0.5f).roundToInt(), if (ScoreboardGroup.style == ScoreboardStyle.VANILLA) 1 else 4, -1, false)
        var ry = (titleH + 3f).roundToInt()
        for ((nameC, scoreC) in entries) {
            ctx.text(mc.font, nameC, pad.roundToInt(), ry, -1, false)
            if (scoreC != null) {
                val sw = mc.font.width(scoreC)
                val sx = (pad + maxW - sw).roundToInt()
                ctx.text(mc.font, ": ", sx - colonW, ry, -1, false)
                ctx.text(mc.font, scoreC, sx, ry, -1, false)
            }
            ry += rowH.roundToInt()
        }
        ctx.pose().popMatrix()
    }

    // -------------------------------------------------------------------------
    // InventoryHUD — Modern & Simple
    // -------------------------------------------------------------------------
    private fun renderInventory(ctx: GuiGraphicsExtractor, sw: Float, sh: Float, example: Boolean) {
        val player = mc.player ?: return
        val rect = rectById("inventory")
        val s = InventoryGroup.scale.coerceIn(0.4f, 3.0f)
        val isSimple = InventoryGroup.style == InventoryStyle.SIMPLE
        val titleH = if (!isSimple && InventoryGroup.showTitle) 12 else 0
        val contentW = 168
        val contentH = 8 + titleH + 54 - 2
        val w = contentW * s; val h = contentH * s
        rect.lastW = w; rect.lastH = h
        var x = InventoryGroup.x; var y = InventoryGroup.y
        if (!example && InventoryGroup.bindToTab) {
            if (!mc.options.keyPlayerList.isDown) return
            x = (sw - w) * 0.5f
            y = sh * 0.5f + 10f
        }

        ctx.pose().pushMatrix()
        ctx.pose().translate(x, y)
        ctx.pose().scale(s, s)
        if (isSimple) {
            UiDraw.fillBox(ctx, 0f, 0f, contentW.toFloat(), contentH.toFloat(), 0xB4000000.toInt())
        } else if (InventoryGroup.showBackground) {
            val a = InventoryGroup.bgAlpha.coerceIn(0, 255)
            UiDraw.fillBox(ctx, 0f, 0f, contentW.toFloat(), contentH.toFloat(), ARGB.color(a, 20, 20, 20))
            if (InventoryGroup.showTitle) {
                UiDraw.fillBox(ctx, 0f, 0f, contentW.toFloat(), 12f, ARGB.color(min(255, a + 30), 30, 30, 30))
                ctx.text(mc.font, "Inventory", 4, 2, -1, false)
            }
        }
        val items = player.inventory.nonEquipmentItems
        for (row in 0 until 3) {
            for (col in 0 until 9) {
                val sx = 4 + col * 18
                val sy = 4 + titleH + row * 18
                UiDraw.fillBox(ctx, sx.toFloat(), sy.toFloat(), 16f, 16f, 0x40000000)
                val stack = items[9 + row * 9 + col]
                if (!stack.isEmpty) {
                    UiDraw.drawItemStackView(ctx, stack, sx.toFloat(), sy.toFloat(), sizePx = 16f)
                }
            }
        }
        ctx.pose().popMatrix()
    }

    // -------------------------------------------------------------------------
    // ItemHUD — Resource tracker panel
    // -------------------------------------------------------------------------
    private fun countItem(item: Item, example: Boolean): Int {
        if (example) return 64
        val p = mc.player ?: return 0
        var t = 0
        val items = p.inventory.nonEquipmentItems
        for (i in 0 until items.size) {
            val st = items[i]
            if (!st.isEmpty && st.item == item) t += st.count
        }
        if (!p.offhandItem.isEmpty && p.offhandItem.item == item) t += p.offhandItem.count
        return t
    }

    private fun countBlocks(example: Boolean): Int {
        if (example) return 128
        val p = mc.player ?: return 0
        var t = 0
        val items = p.inventory.nonEquipmentItems
        for (i in 0 until items.size) {
            val st = items[i]
            if (!st.isEmpty && st.item is BlockItem) t += st.count
        }
        if (!p.offhandItem.isEmpty && p.offhandItem.item is BlockItem) t += p.offhandItem.count
        return t
    }

    private fun renderItemHud(ctx: GuiGraphicsExtractor, example: Boolean) {
        val rect = rectById("items")
        val s = ItemHudGroup.scale.coerceIn(0.4f, 3.0f)
        val entries = ArrayList<Triple<ItemStack, String, Int>>()
        fun push(stack: ItemStack, label: String, count: Int) {
            if (example || !ItemHudGroup.hideZero || count > 0) entries.add(Triple(stack, label, count))
        }
        if (ItemHudGroup.showDiamond) push(ItemStack(Items.DIAMOND), "Diamond", countItem(Items.DIAMOND, example))
        if (ItemHudGroup.showEmerald) push(ItemStack(Items.EMERALD), "Emerald", countItem(Items.EMERALD, example))
        if (ItemHudGroup.showIron) push(ItemStack(Items.IRON_INGOT), "Iron", countItem(Items.IRON_INGOT, example))
        if (ItemHudGroup.showGold) push(ItemStack(Items.GOLD_INGOT), "Gold", countItem(Items.GOLD_INGOT, example))
        if (ItemHudGroup.showStew) push(ItemStack(Items.MUSHROOM_STEW), "Stew", countItem(Items.MUSHROOM_STEW, example))
        if (ItemHudGroup.showBlocks) push(ItemStack(Items.OAK_PLANKS), "Blocks", countBlocks(example))
        if (ItemHudGroup.showGodItems) {
            push(ItemStack(Items.GOLDEN_AXE), "God Axe", countItem(Items.GOLDEN_AXE, example))
            push(ItemStack(Items.MACE), "Mace", countItem(Items.MACE, example))
            push(ItemStack(Items.ENCHANTED_GOLDEN_APPLE), "E-GApple", countItem(Items.ENCHANTED_GOLDEN_APPLE, example))
            push(ItemStack(Items.END_CRYSTAL), "Crystal", countItem(Items.END_CRYSTAL, example))
        }
        if (entries.isEmpty()) return

        var maxNameW = 36
        var maxCntW = 16
        for ((_, name, cnt) in entries) {
            maxNameW = max(maxNameW, mc.font.width(name))
            maxCntW = max(maxCntW, mc.font.width(cnt.toString()))
        }
        val baseW = 5 + 16 + 6 + maxNameW + 10 + maxCntW + 5
        val baseH = 10 + entries.size * 20
        rect.lastW = baseW * s; rect.lastH = baseH * s

        ctx.pose().pushMatrix()
        ctx.pose().translate(ItemHudGroup.x, ItemHudGroup.y)
        ctx.pose().scale(s, s)
        UiDraw.fillBox(ctx, 0f, 0f, baseW.toFloat(), baseH.toFloat(), 0x66000000)
        for ((i, e) in entries.withIndex()) {
            val ry = 5 + i * 20
            UiDraw.drawItemStackView(ctx, e.first, 5f, (ry + 2).toFloat(), sizePx = 16f)
            ctx.text(mc.font, e.second, 27, ry + 5, -1, false)
            val ct = e.third.toString()
            ctx.text(mc.font, ct, baseW - 5 - mc.font.width(ct), ry + 5, 0xFFFFE080.toInt(), false)
        }
        ctx.pose().popMatrix()
    }

    // -------------------------------------------------------------------------
    // Southside Notifications (uses NotificationToggleSound!)
    // -------------------------------------------------------------------------
    private fun renderNotifications(ctx: GuiGraphicsExtractor, dt: Float, example: Boolean) {
        val rect = rectById("notifications")
        val s = NotificationsGroup.scale.coerceIn(0.4f, 3.0f)
        val x = NotificationsGroup.x
        val y = NotificationsGroup.y
        val cardW = 152f * s
        val cardH = 34f * s
        rect.lastW = cardW; rect.lastH = cardH

        val now = System.currentTimeMillis()
        val lifeMs = (NotificationsGroup.durationSec * 1000f).toLong()
        notifList.removeIf { now - it.createdMs > lifeMs + 350L }

        if (notifList.isEmpty()) {
            if (example) {
                UiDraw.fillBox(ctx, x, y, cardW, cardH, ARGB.color(205, 21, 22, 23), radius = 8f * s,
                    borderColor = ARGB.color(65, 73, 79, 92), borderWidth = 1f * s)
                UiDraw.fillBox(ctx, x + 7f * s, y + 7f * s, 3f * s, cardH - 14f * s, 0xFF1967FF.toInt(), radius = 1.5f * s)
                UiDraw.drawText(ctx, "KillAura", x + 15f * s, y + 6f * s, 9.5f * s, -1, UiFontWeight.SEMIBOLD, false)
                UiDraw.drawText(ctx, "Enabled", x + 15f * s, y + 19f * s, 7.8f * s, 0xFFA6B4CC.toInt(), UiFontWeight.REGULAR, false)
            }
            return
        }

        for ((i, n) in notifList.withIndex()) {
            val age = now - n.createdMs
            val exiting = age > lifeMs
            n.slideX = UiAnimation.expLerp(n.slideX, if (exiting) 1f else 0f, 12f, dt)
            n.alpha = UiAnimation.expLerp(n.alpha, if (exiting) 0f else 1f, 14f, dt)
            val cy = y - i * (cardH + 5f * s)
            val cx = x + n.slideX * 36f * s
            val a = n.alpha.coerceIn(0f, 1f)
            val accent = when (n.severity) {
                NotificationEvent.Severity.ENABLED -> 0xFF039855.toInt()
                NotificationEvent.Severity.DISABLED -> 0xFFD92020.toInt()
                NotificationEvent.Severity.ERROR -> 0xFFD92020.toInt()
                else -> 0xFF1967FF.toInt()
            }
            UiDraw.fillBox(ctx, cx, cy, cardW, cardH, ARGB.color((215f * a).roundToInt(), 21, 22, 23), radius = 8f * s,
                borderColor = ARGB.color((95f * a).roundToInt(), 73, 79, 92), borderWidth = 1f * s)
            UiDraw.fillBox(ctx, cx + 6f * s, cy + 7f * s, 3f * s, cardH - 14f * s,
                ARGB.color((255f * a).roundToInt(), (accent shr 16) and 0xFF, (accent shr 8) and 0xFF, accent and 0xFF), radius = 1.5f * s)
            UiDraw.drawText(ctx, n.title, cx + 14f * s, cy + 6f * s, 9.5f * s, ARGB.color((255f * a).roundToInt(), 255, 255, 255), UiFontWeight.SEMIBOLD, false)
            UiDraw.drawText(ctx, n.subtitle, cx + 14f * s, cy + 19f * s, 7.8f * s, ARGB.color((200f * a).roundToInt(), 200, 206, 218), UiFontWeight.REGULAR, false)
            val rem = (1f - age.toFloat() / max(1L, lifeMs).toFloat()).coerceIn(0f, 1f)
            UiDraw.fillBox(ctx, cx + 6f * s, cy + cardH - 3f * s, (cardW - 12f * s) * rem, 1.8f * s,
                ARGB.color((220f * a).roundToInt(), (accent shr 16) and 0xFF, (accent shr 8) and 0xFF, accent and 0xFF), radius = 1f * s)
        }
    }
}
