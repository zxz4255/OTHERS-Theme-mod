@file:Suppress("TooManyFunctions", "MagicNumber", "LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth")

package net.ccbluex.liquidbounce.features.module.modules.render.jellonext

import net.ccbluex.liquidbounce.config.types.group.ToggleableValueGroup
import net.ccbluex.liquidbounce.config.types.group.ValueGroup
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.combat.killaura.ModuleKillAura
import net.ccbluex.liquidbounce.features.module.modules.render.notifications.NotificationToggleSound
import net.ccbluex.liquidbounce.injection.mixins.minecraft.gui.MixinChatComponentAccessor
import net.ccbluex.liquidbounce.injection.mixins.minecraft.gui.MixinHudAccessor
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.jellonext.BocchiVectorIcons
import net.ccbluex.liquidbounce.ui.jellonext.JelloNextAssetManager
import net.ccbluex.liquidbounce.ui.jellonext.JelloNextDynamicIsland
import net.ccbluex.liquidbounce.ui.jellonext.JelloNextPalette
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.render.WorldToScreen
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.DisconnectedScreen
import net.minecraft.client.gui.screens.LevelLoadingScreen
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.numbers.NumberFormat
import net.minecraft.network.chat.numbers.StyledFormat
import net.minecraft.resources.Identifier
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffectUtil
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerScoreEntry
import net.minecraft.world.scores.PlayerTeam
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Complete 1:1 Jello-Next (`VisualThemeModule` + `AetherisHudRenderer` + `AetherisDynamicIsland`
 * + `TargetHudModule` + `AetherisCustomHudExtras`) HUD suite for LiquidBounce Nextgen MC 26.3.
 *
 * All panels feature exterior-cutout `MoonShadowRenderer` shadows (`shadowStrength = 0.65`, `radius = 14`, `offsetY = 1.5`),
 * subtle primary-tinted outer bloom, real Dual-Kawase blurred frosted glass (`ClickGuiGlassBackdrop`),
 * and 5-mode procedural GPU fluid smoke (`Smoke`, `Aurora Silk`, `Liquid Marble`, `Caustic Water`, `Velvet Mist`).
 */
object ModuleJelloNextHud : ClientModule("JelloNextHUD", ModuleCategories.RENDER, aliases = listOf("VisualTheme", "AetherisHUD")) {

    enum class PaletteChoice(override val tag: String, val palette: JelloNextPalette.ClientColorPalette) : Tagged {
        MIST_SLATE("Mist Slate", JelloNextPalette.ClientColorPalette.MIST_SLATE),
        SAGE_MOSS("Sage Moss", JelloNextPalette.ClientColorPalette.SAGE_MOSS),
        WARM_SAND("Warm Sand", JelloNextPalette.ClientColorPalette.WARM_SAND),
        DUSTY_ROSE("Dusty Rose", JelloNextPalette.ClientColorPalette.DUSTY_ROSE),
        ASH_LAVENDER("Ash Lavender", JelloNextPalette.ClientColorPalette.ASH_LAVENDER),
        TITANIUM_MONO("Titanium Mono", JelloNextPalette.ClientColorPalette.TITANIUM_MONO),
        WALLPAPER_AUTO("Wallpaper Auto", JelloNextPalette.ClientColorPalette.WALLPAPER_AUTO),
    }

    enum class FontChoice(override val tag: String, val family: JelloNextPalette.ClientFontFamily) : Tagged {
        GOOGLE_SANS("Google Sans", JelloNextPalette.ClientFontFamily.GOOGLE_SANS),
        INTER("Inter", JelloNextPalette.ClientFontFamily.INTER),
        SF_UI("SF UI", JelloNextPalette.ClientFontFamily.SF_UI),
        JAKARTA("Jakarta", JelloNextPalette.ClientFontFamily.PLUS_JAKARTA),
        ROBOTO("Roboto", JelloNextPalette.ClientFontFamily.ROBOTO),
    }

    enum class StandeeChoice(override val tag: String) : Tagged {
        AUTO("Auto"),
        BOCCHI("Bocchi"),
        NIJIKA("Nijika"),
        RYO("Ryo"),
        KITA("Kita"),
        OFF("Off"),
    }

    enum class FluidChoice(override val tag: String, val styleIdx: Int) : Tagged {
        SMOKE("Smoke", 0),
        AURORA_SILK("Aurora Silk", 1),
        LIQUID_MARBLE("Liquid Marble", 2),
        CAUSTIC_WATER("Caustic Water", 3),
        VELVET_MIST("Velvet Mist", 4),
    }

    enum class IslandStyleChoice(override val tag: String, val style: JelloNextDynamicIsland.IslandStyle) : Tagged {
        ALL_BOCCHI("All Bocchi", JelloNextDynamicIsland.IslandStyle.ALL_BOCCHI),
        KESSOKU_BAND("Kessoku Band", JelloNextDynamicIsland.IslandStyle.KESSOKU_BAND),
        CHIBI_ACTIONS("Chibi Actions", JelloNextDynamicIsland.IslandStyle.CHIBI_ACTIONS),
        CLASSIC_PILL("Classic Pill", JelloNextDynamicIsland.IslandStyle.CLASSIC_PILL),
    }

    enum class TargetStyleChoice(override val tag: String) : Tagged {
        JELLO_NEXT("Jello Next"),
        CLASSIC_JELLO("Classic Jello"),
    }

    enum class TargetPositionChoice(override val tag: String) : Tagged {
        FIXED("Fixed"),
        TARGET_SIDE("Target Side"),
        TARGET_ABOVE("Target Above"),
    }

    // -------------------------------------------------------------------------
    // Global Theme & Material Settings
    // -------------------------------------------------------------------------

    var colorPalette by enumChoice("ColorPalette", PaletteChoice.MIST_SLATE)
    var fontFamily by enumChoice("FontFamily", FontChoice.GOOGLE_SANS)
    var standee by enumChoice("Standee", StandeeChoice.AUTO)
    var standeeOpacity by float("StandeeOpacity", 0.90f, 0.15f..1.00f)

    private val hudScale by float("HudScale", 1.00f, 0.65f..1.50f)
    private val hudBgColor by color("HudBgColor", Color4b(0x13, 0x17, 0x20, 0xFF))
    private val hudBgAlpha by float("HudBgAlpha", 0.56f, 0.15f..0.95f)
    private val blurStrength by float("BlurStrength", 12.0f, 0.0f..24.0f)

    private object SmokeGroup : ValueGroup("FluidMaterial") {
        val fluidStyle by enumChoice("Style", FluidChoice.SMOKE)
        val highlightColor by color("HighlightColor", Color4b(0xF4, 0xF6, 0xFA, 0xFF))
        val highlightMix by float("HighlightMix", 0.55f, 0.0f..1.0f)
        val saturation by float("Saturation", 1.00f, 0.25f..1.75f)
        val speed by float("Speed", 1.00f, 0.15f..2.50f)
    }

    private object ShadowGroup : ToggleableValueGroup(this, "Shadow", true) {
        val strength by float("Strength", 0.65f, 0.0f..1.50f)
        val radius by float("Radius", 14.0f, 3.0f..32.0f)
        val offsetY by float("OffsetY", 1.5f, -6.0f..10.0f)
    }

    private object BloomGroup : ToggleableValueGroup(this, "Bloom", true) {
        val strength by float("Strength", 0.35f, 0.0f..1.25f)
        val radius by float("Radius", 16.0f, 4.0f..36.0f)
    }

    // -------------------------------------------------------------------------
    // HUD Cards & Interactive Dragging Positions
    // -------------------------------------------------------------------------

    object WatermarkGroup : ToggleableValueGroup(this, "DynamicIsland", true) {
        val islandStyle by enumChoice("Style", IslandStyleChoice.ALL_BOCCHI)
        val showLyrics by boolean("ShowLyrics", true)
        var offsetX by float("OffsetX", 0.0f, -800.0f..800.0f)
        var y by float("Y", 8.0f, 2.0f..600.0f)
    }

    object HotkeysGroup : ToggleableValueGroup(this, "Hotkeys", true) {
        val showRenderModules by boolean("ShowRenderModules", false)
        var x by float("X", -1.0f, -1.0f..1920.0f)
        var y by float("Y", 14.0f, 2.0f..1000.0f)
    }

    object EffectHudGroup : ToggleableValueGroup(this, "EffectHUD", true) {
        var x by float("X", 14.0f, 2.0f..1920.0f)
        var y by float("Y", 132.0f, 2.0f..1000.0f)
    }

    object ArmorHudGroup : ToggleableValueGroup(this, "ArmorHUD", true) {
        var x by float("X", -1.0f, -1.0f..1920.0f)
        var y by float("Y", -1.0f, -1.0f..1000.0f)
    }

    object TargetHudGroup : ToggleableValueGroup(this, "TargetHUD", true) {
        val style by enumChoice("Style", TargetStyleChoice.JELLO_NEXT)
        val position by enumChoice("Position", TargetPositionChoice.FIXED)
        var x by float("X", -1.0f, -1.0f..1920.0f)
        var y by float("Y", -1.0f, -1.0f..1000.0f)
    }

    object ScoreboardGroup : ToggleableValueGroup(this, "Scoreboard", true) {
        val hideNumbers by boolean("HideNumbers", true)
        var x by float("X", -1.0f, -1.0f..1920.0f)
        var y by float("Y", -1.0f, -1.0f..1000.0f)
    }

    object CustomChatGroup : ToggleableValueGroup(this, "CustomChat", false) {
        val compactLines by int("CompactLines", 5, 3..12)
        var x by float("X", 12.0f, 2.0f..1200.0f)
        var bottomOffset by float("BottomOffset", 42.0f, 24.0f..360.0f)
    }

    object NotificationsGroup : ToggleableValueGroup(this, "Notifications", true) {
        val toggleSound by boolean("ToggleSound", true)
        val soundVolume by float("SoundVolume", 0.60f, 0.05f..1.0f)
    }

    private val hideBossBar by boolean("HideBossBar", false)

    init {
        tree(SmokeGroup)
        tree(ShadowGroup)
        tree(BloomGroup)
        tree(WatermarkGroup)
        tree(HotkeysGroup)
        tree(EffectHudGroup)
        tree(ArmorHudGroup)
        tree(TargetHudGroup)
        tree(ScoreboardGroup)
        tree(CustomChatGroup)
        tree(NotificationsGroup)
    }

    @JvmStatic
    fun shouldSuppressVanillaScoreboard(): Boolean = running && ScoreboardGroup.enabled

    @JvmStatic
    fun shouldSuppressVanillaEffects(): Boolean = running && EffectHudGroup.enabled

    @JvmStatic
    fun shouldSuppressVanillaBossBar(): Boolean = running && hideBossBar

    @JvmStatic
    fun shouldSuppressVanillaChat(): Boolean = running && CustomChatGroup.enabled

    fun syncThemeGlobals() {
        JelloNextPalette.setActivePalette(colorPalette.palette, animate = true)
        JelloNextPalette.activeFontFamily = fontFamily.family
        JelloNextPalette.standeeMode = standee.tag
        JelloNextPalette.standeeOpacity = standeeOpacity
        JelloNextPalette.hudBgRgb = hudBgColor.argb and 0x00FFFFFF
        JelloNextPalette.hudBgAlpha = hudBgAlpha
        JelloNextPalette.hudBlurStrength = blurStrength
        JelloNextPalette.fluidStyleIndex = SmokeGroup.fluidStyle.styleIdx
        JelloNextPalette.smokeHighlightRgb = SmokeGroup.highlightColor.argb and 0x00FFFFFF
        JelloNextPalette.smokeHighlightMix = SmokeGroup.highlightMix
        JelloNextPalette.smokeSaturation = SmokeGroup.saturation
        JelloNextPalette.smokeSpeed = SmokeGroup.speed
        JelloNextPalette.shadowEnabled = ShadowGroup.enabled
        JelloNextPalette.shadowStrength = ShadowGroup.strength
        JelloNextPalette.shadowRadius = ShadowGroup.radius
        JelloNextPalette.shadowOffsetY = ShadowGroup.offsetY
        JelloNextPalette.bloomEnabled = BloomGroup.enabled
        JelloNextPalette.bloomStrength = BloomGroup.strength
        JelloNextPalette.bloomRadius = BloomGroup.radius
    }

    fun resetPositions() {
        WatermarkGroup.offsetX = 0f
        WatermarkGroup.y = 8f
        HotkeysGroup.x = -1f
        HotkeysGroup.y = 14f
        EffectHudGroup.x = 14f
        EffectHudGroup.y = 132f
        ArmorHudGroup.x = -1f
        ArmorHudGroup.y = -1f
        TargetHudGroup.x = -1f
        TargetHudGroup.y = -1f
        ScoreboardGroup.x = -1f
        ScoreboardGroup.y = -1f
        CustomChatGroup.x = 12f
        CustomChatGroup.bottomOffset = 42f
    }

    // -------------------------------------------------------------------------
    // Runtime Animation & Drag State
    // -------------------------------------------------------------------------

    private var lastFrameNs = 0L
    private val hotkeyAnim = HashMap<String, Float>()
    private val effectBarAnim = HashMap<String, Float>()
    private val sbScratch = ArrayList<PlayerScoreEntry>(16)

    // TargetHUD state
    private var trackedTarget: LivingEntity? = null
    private var lastTargetSeenMs = 0L
    private var targetVis = 0f
    private var targetHpAnim = 1f
    private var targetLagAnim = 1f
    private var lastWorldScreenX = -1f
    private var lastWorldScreenY = -1f

    // Smart 2-Row Notification state (Row A = Info/Alert, Row B = Grouped Module Toggles)
    private class AlertRowState(
        var title: String = "",
        var body: String = "",
        var isWarning: Boolean = false,
        var expiresMs: Long = 0L,
        var vis: Float = 0f,
    )

    private class GroupedToggleRowState(
        val names: LinkedHashSet<String> = LinkedHashSet(),
        var enabledState: Boolean = true,
        var expiresMs: Long = 0L,
        var vis: Float = 0f,
    )

    private val alertRow = AlertRowState()
    private val toggleRow = GroupedToggleRowState()

    // Interactive ChatScreen dragging
    private data class DragBox(val id: String, var x: Float = 0f, var y: Float = 0f, var w: Float = 0f, var h: Float = 0f)
    private val dragBoxes = linkedMapOf(
        "island" to DragBox("island"),
        "hotkeys" to DragBox("hotkeys"),
        "effects" to DragBox("effects"),
        "armor" to DragBox("armor"),
        "target" to DragBox("target"),
        "scoreboard" to DragBox("scoreboard"),
    )
    private var activeDragId: String? = null
    private var dragGrabDx = 0f
    private var dragGrabDy = 0f
    private var wasMouseDown = false

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        if (!running) return@handler
        val ent = event.entity
        if (ent is LivingEntity && ent !== mc.player && ent.isAlive) {
            trackedTarget = ent
            lastTargetSeenMs = System.currentTimeMillis()
        }
    }

    @Suppress("unused")
    private val notifHandler = handler<NotificationEvent> { event ->
        if (!running || !NotificationsGroup.enabled) return@handler
        val now = System.currentTimeMillis()
        val isToggle = event.severity == NotificationEvent.Severity.ENABLED ||
            event.severity == NotificationEvent.Severity.DISABLED

        if (isToggle) {
            if (NotificationsGroup.toggleSound) {
                NotificationToggleSound.playForEvent(event, NotificationsGroup.soundVolume)
            }
            val modName = event.message.ifBlank { event.title }.trim()
            val en = event.severity == NotificationEvent.Severity.ENABLED
            if (toggleRow.vis < 0.08f || toggleRow.enabledState != en || now >= toggleRow.expiresMs) {
                toggleRow.names.clear()
            }
            toggleRow.enabledState = en
            toggleRow.names.add(modName)
            while (toggleRow.names.size > 4) {
                val first = toggleRow.names.first()
                toggleRow.names.remove(first)
            }
            toggleRow.expiresMs = now + 2200L
        } else {
            alertRow.title = event.title.ifBlank { "Jello" }
            alertRow.body = event.message
            alertRow.isWarning = event.severity == NotificationEvent.Severity.ERROR
            alertRow.expiresMs = now + 2800L
        }
    }

    @Suppress("unused")
    private val overlayHandler = handler<OverlayRenderEvent> { event ->
        if (!running) return@handler
        if (mc.gui.overlay() != null || mc.gui.hud.isHidden) return@handler
        val screen = mc.gui.screen()
        if (screen is DisconnectedScreen || screen is LevelLoadingScreen) return@handler
        renderHud(event.context)
    }

    private fun renderHud(ctx: GuiGraphicsExtractor) {
        syncThemeGlobals()
        JelloNextAssetManager.pumpUploads(6)

        val nowNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((nowNs - lastFrameNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.08f)
        lastFrameNs = nowNs

        val s = hudScale.coerceIn(0.65f, 1.50f)
        val sw = mc.window.guiScaledWidth.toFloat() / s
        val sh = mc.window.guiScaledHeight.toFloat() / s
        val inChatEdit = mc.gui.screen() is ChatScreen

        handleInteractiveDrag(s, sw, sh, inChatEdit)

        ctx.pose().withPush {
            scale(s, s)

            if (WatermarkGroup.enabled) {
                val cx = (sw * 0.5f + WatermarkGroup.offsetX).coerceIn(90f, sw - 90f)
                val bounds = JelloNextDynamicIsland.render(
                    ctx,
                    cx,
                    WatermarkGroup.y.coerceIn(2f, sh - 48f),
                    WatermarkGroup.islandStyle.style,
                    WatermarkGroup.showLyrics,
                    dt,
                )
                dragBoxes.getValue("island").apply {
                    x = bounds[0]; y = bounds[1]; w = bounds[2]; h = bounds[3]
                }
            }

            if (HotkeysGroup.enabled) renderHotkeys(ctx, sw, sh, dt, inChatEdit)
            if (EffectHudGroup.enabled) renderEffectHud(ctx, sw, sh, dt, inChatEdit)
            if (ArmorHudGroup.enabled) renderArmorHud(ctx, sw, sh, dt, inChatEdit)
            if (ScoreboardGroup.enabled) renderScoreboard(ctx, sw, sh, inChatEdit)
            if (TargetHudGroup.enabled) renderTargetHud(ctx, sw, sh, dt, inChatEdit)
            if (CustomChatGroup.enabled) renderCustomChat(ctx, sw, sh)
            if (NotificationsGroup.enabled) renderSmartNotifications(ctx, sw, sh, dt)

            if (inChatEdit) {
                drawDragGuides(ctx)
            }
        }
    }

    private fun handleInteractiveDrag(scale: Float, sw: Float, sh: Float, inChatEdit: Boolean) {
        if (!inChatEdit) {
            activeDragId = null
            wasMouseDown = false
            return
        }
        val win = mc.window
        val mx = (mc.mouseHandler.xpos() * win.guiScaledWidth.toDouble() / max(1, win.screenWidth)).toFloat() / scale
        val my = (mc.mouseHandler.ypos() * win.guiScaledHeight.toDouble() / max(1, win.screenHeight)).toFloat() / scale
        val down = mc.mouseHandler.isLeftPressed

        if (down && !wasMouseDown) {
            for ((id, box) in dragBoxes) {
                if (box.w > 2f && box.h > 2f && mx >= box.x && mx <= box.x + box.w && my >= box.y && my <= box.y + box.h) {
                    activeDragId = id
                    dragGrabDx = mx - box.x
                    dragGrabDy = my - box.y
                    break
                }
            }
        } else if (down && activeDragId != null) {
            val box = dragBoxes[activeDragId]
            if (box != null) {
                val nx = (mx - dragGrabDx).coerceIn(4f, max(4f, sw - box.w - 4f))
                val ny = (my - dragGrabDy).coerceIn(2f, max(2f, sh - box.h - 4f))
                when (activeDragId) {
                    "island" -> {
                        WatermarkGroup.offsetX = (nx + box.w * 0.5f) - sw * 0.5f
                        WatermarkGroup.y = ny
                    }
                    "hotkeys" -> { HotkeysGroup.x = nx; HotkeysGroup.y = ny }
                    "effects" -> { EffectHudGroup.x = nx; EffectHudGroup.y = ny }
                    "armor" -> { ArmorHudGroup.x = nx; ArmorHudGroup.y = ny }
                    "target" -> { TargetHudGroup.x = nx; TargetHudGroup.y = ny }
                    "scoreboard" -> { ScoreboardGroup.x = nx; ScoreboardGroup.y = ny }
                }
            }
        } else if (!down) {
            activeDragId = null
        }
        wasMouseDown = down
    }

    private fun drawDragGuides(ctx: GuiGraphicsExtractor) {
        for ((id, box) in dragBoxes) {
            if (box.w <= 2f || box.h <= 2f) continue
            val active = id == activeDragId
            val col = if (active) JelloNextPalette.rgba(JelloNextPalette.primary(), 0.72f)
            else JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.26f)
            JelloNextPalette.strokeBox(ctx, box.x - 2f, box.y - 2f, box.w + 4f, box.h + 4f, 1.0f, col, radius = 8f)
        }
    }

    // =========================================================================
    // 1. Adaptive Capsule Hotkeys / Module List HUD
    // =========================================================================

    private fun renderHotkeys(ctx: GuiGraphicsExtractor, sw: Float, sh: Float, dt: Float, preview: Boolean) {
        val allModules = ModuleManager.filter { mod ->
            mod !== this && (!mod.category.tag.equals("Render", ignoreCase = true) || HotkeysGroup.showRenderModules || mod.running)
        }
        val visibleRows = ArrayList<Pair<ClientModule, Float>>()
        for (mod in allModules) {
            val target = if (mod.running) 1.0f else 0.0f
            val prev = hotkeyAnim[mod.name] ?: target
            val next = JelloNextPalette.approach(prev, target, 14.0f, dt)
            if (next <= 0.01f && !mod.running) {
                hotkeyAnim.remove(mod.name)
            } else {
                hotkeyAnim[mod.name] = next
                if (HotkeysGroup.showRenderModules || mod.category != ModuleCategories.RENDER) {
                    visibleRows.add(mod to next)
                }
            }
        }

        visibleRows.sortByDescending { (mod, _) ->
            JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_LG, mod.name)
        }

        val anchorRight = HotkeysGroup.x < 0f || HotkeysGroup.x > sw * 0.5f
        val topY = HotkeysGroup.y.coerceIn(6f, sh - 40f)
        val headerText = "Hotkeys"
        val headerW = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, headerText) + 28.0f
        val headerH = 20.0f

        var maxRowW = headerW
        for ((mod, _) in visibleRows) {
            val nw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_LG, mod.name) + 18.0f
            maxRowW = max(maxRowW, 26.0f + 4.0f + nw)
        }

        val baseX = if (HotkeysGroup.x < 0f) (sw - maxRowW - 14.0f) else HotkeysGroup.x.coerceIn(6f, max(6f, sw - maxRowW - 6f))
        val headerX = if (anchorRight) baseX + maxRowW - headerW else baseX

        // Top "Hotkeys" capsule
        JelloNextPalette.drawAcrylicPanel(
            ctx, headerX, topY, headerW, headerH, headerH * 0.5f,
            JelloNextPalette.hudBgRgb, JelloNextPalette.hudBgAlpha, 0.32f, useBlur = true,
        )
        BocchiVectorIcons.drawCharacterEmblem(
            ctx, headerX + 10.5f, topY + headerH * 0.5f, 10.5f,
            JelloNextAssetManager.resolveStandeeCharacter(), 0.92f,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.LABEL_SM, headerText,
            headerX + 19.0f, topY + headerH * 0.5f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.92f),
            alignX = -1, alignY = 0,
        )

        var curY = topY + headerH + 4.5f
        for ((mod, anim) in visibleRows) {
            val ease = JelloNextPalette.easeOutBackSoft(anim)
            val rowH = 20.0f
            val nameW = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_LG, mod.name) + 16.0f
            val toggleW = 26.0f
            val gap = 4.0f
            val totalW = toggleW + gap + nameW
            val slideOffset = (1.0f - anim) * (if (anchorRight) 16.0f else -16.0f)
            val rowX = (if (anchorRight) baseX + maxRowW - totalW else baseX) + slideOffset

            val toggleX = if (anchorRight) rowX + nameW + gap else rowX
            val pillX = if (anchorRight) rowX else rowX + toggleW + gap

            // Content-hugging module name capsule
            JelloNextPalette.drawAcrylicPanel(
                ctx, pillX, curY, nameW, rowH, rowH * 0.5f,
                JelloNextPalette.hudBgRgb, JelloNextPalette.hudBgAlpha * anim, 0.28f * anim, useBlur = true,
            )
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_LG, mod.name,
                pillX + nameW * 0.5f, curY + rowH * 0.5f,
                JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.94f * anim),
                alignX = 0, alignY = 0,
            )

            // Mini [26x18] switch-thumb capsule
            val ty = curY + 1.0f
            val th = 18.0f
            UiDraw.fillBox(ctx, toggleX, ty, toggleW, th, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.80f * anim), radius = th * 0.5f)
            JelloNextPalette.drawSmokePill(ctx, toggleX, ty, toggleW, th, th * 0.5f, JelloNextPalette.primary(), 0.90f * anim, curY * 0.02f)
            val knob = 12.0f
            val kx = toggleX + 3.0f + anim * (toggleW - knob - 6.0f)
            UiDraw.fillBox(ctx, kx, ty + (th - knob) * 0.5f, knob, knob, JelloNextPalette.rgba(0xFFFFFF, 0.95f * anim), radius = 4.0f)

            curY += (rowH + 3.5f) * ease.coerceAtLeast(0.15f)
        }

        dragBoxes.getValue("hotkeys").apply {
            x = baseX; y = topY; w = maxRowW; h = max(headerH, curY - topY)
        }
    }

    // =========================================================================
    // 2. Left-Side Frosted-Glass Effect HUD (1:1 Handoff from Dynamic Island)
    // =========================================================================

    private fun renderEffectHud(ctx: GuiGraphicsExtractor, sw: Float, sh: Float, dt: Float, preview: Boolean) {
        val player = mc.player
        val activeEffects: List<MobEffectInstance> = player?.activeEffects
            ?.filter { !JelloNextDynamicIsland.isEffectShowingInIsland(it.effect) }
            ?.sortedByDescending { it.duration }
            ?: emptyList()

        if (activeEffects.isEmpty() && !preview) {
            dragBoxes.getValue("effects").apply { w = 0f; h = 0f }
            return
        }

        val count = if (activeEffects.isEmpty()) 2 else min(6, activeEffects.size)
        val cardW = 148.0f
        val cardH = 24.0f + count * 28.0f + 4.0f
        val x = EffectHudGroup.x.coerceIn(4f, max(4f, sw - cardW - 4f))
        val y = EffectHudGroup.y.coerceIn(4f, max(4f, sh - cardH - 4f))

        JelloNextPalette.drawAcrylicPanel(
            ctx, x, y, cardW, cardH, JelloNextPalette.RADIUS_CARD,
            JelloNextPalette.hudBgRgb, JelloNextPalette.hudBgAlpha, 0.36f, useBlur = true,
        )

        // Header row
        BocchiVectorIcons.drawCharacterEmblem(ctx, x + 13f, y + 12.5f, 11f, JelloNextAssetManager.resolveStandeeCharacter(), 0.92f)
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.LABEL_SM, "Effects",
            x + 23f, y + 12.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.90f),
            alignX = -1, alignY = 0,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.MONO_SM, "${activeEffects.size}",
            x + cardW - 10f, y + 12.5f, JelloNextPalette.rgba(JelloNextPalette.primary(), 0.88f),
            alignX = 1, alignY = 0,
        )

        var ry = y + 24.0f
        if (activeEffects.isEmpty()) {
            val demo = arrayOf(Triple("Speed II", "1:42", 0.72f), Triple("Regeneration", "0:28", 0.46f))
            for ((name, dur, ratio) in demo) {
                drawEffectRow(ctx, x + 8f, ry, cardW - 16f, name, dur, ratio, JelloNextPalette.primary(), 0.85f)
                ry += 28.0f
            }
        } else {
            for (i in 0 until count) {
                val inst = activeEffects[i]
                val nameBase = inst.effect.value().displayName.string
                val amp = if (inst.amplifier > 0) " ${inst.amplifier + 1}" else ""
                val durStr = if (inst.isInfiniteDuration) "∞" else MobEffectUtil.formatDuration(inst, 1.0f, 20.0f).string
                val rawRatio = if (inst.isInfiniteDuration) 1.0f else (inst.duration / 1200.0f).coerceIn(0.06f, 1.0f)
                val key = inst.effect.registeredName
                val animR = JelloNextPalette.approach(effectBarAnim[key] ?: rawRatio, rawRatio, 8.0f, dt)
                effectBarAnim[key] = animR
                val rawCol = inst.effect.value().color
                val harmonized = JelloNextPalette.lerpRgba(rawCol, JelloNextPalette.primary(), 0.42f, 1.0f) and 0x00FFFFFF
                drawEffectRow(ctx, x + 8f, ry, cardW - 16f, nameBase + amp, durStr, animR, harmonized, 1.0f)
                ry += 28.0f
            }
        }

        dragBoxes.getValue("effects").apply { this.x = x; this.y = y; w = cardW; h = cardH }
    }

    private fun drawEffectRow(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        title: String,
        dur: String,
        ratio: Float,
        rgb: Int,
        alpha: Float,
    ) {
        val tile = 21.0f
        UiDraw.fillBox(ctx, x, y + 1f, tile, tile, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.76f * alpha), radius = 6.0f)
        val cx = x + tile * 0.5f
        val cy = y + 1f + tile * 0.5f
        JelloNextPalette.drawCircleOutline(ctx, cx, cy + 1.8f, 4.8f, 1.25f, JelloNextPalette.rgba(rgb, 0.94f * alpha))
        UiDraw.fillBox(ctx, cx - 2.0f, cy - 5.5f, 4.0f, 2.8f, JelloNextPalette.rgba(rgb, 0.90f * alpha), radius = 0.9f)

        val tx = x + tile + 7.0f
        val barW = w - (tile + 7.0f)
        val clipped = JelloNextPalette.ellipsize(JelloNextPalette.FontRole.LABEL_SM, title, barW - 32f)
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.LABEL_SM, clipped,
            tx, y + 6.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.94f * alpha),
            alignX = -1, alignY = 0,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.MONO_SM, dur,
            x + w, y + 6.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.84f * alpha),
            alignX = 1, alignY = 0,
        )
        UiDraw.fillBox(ctx, tx, y + 16.0f, barW, 4.5f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.82f * alpha), radius = 2.25f)
        JelloNextPalette.drawSmokePill(ctx, tx, y + 16.0f, max(4.5f, barW * ratio), 4.5f, 2.25f, rgb, 0.94f * alpha, y * 0.03f)
    }

    // =========================================================================
    // 3. Right-Side Frosted-Glass Armor HUD
    // =========================================================================

    private val ARMOR_SLOTS = arrayOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    private val ARMOR_NAMES = arrayOf("Helmet", "Chestplate", "Leggings", "Boots")

    private fun renderArmorHud(ctx: GuiGraphicsExtractor, sw: Float, sh: Float, dt: Float, preview: Boolean) {
        val player = mc.player ?: return
        val stacks = ARMOR_SLOTS.map { player.getItemBySlot(it) }
        val equipped = stacks.count { !it.isEmpty }
        if (equipped == 0 && !preview) {
            dragBoxes.getValue("armor").apply { w = 0f; h = 0f }
            return
        }

        val cardW = 136.0f
        val cardH = 24.0f + 4 * 24.0f + 4.0f
        val defaultX = sw - cardW - 14.0f
        val defaultY = sh - cardH - 56.0f
        val x = (if (ArmorHudGroup.x < 0f) defaultX else ArmorHudGroup.x).coerceIn(4f, max(4f, sw - cardW - 4f))
        val y = (if (ArmorHudGroup.y < 0f) defaultY else ArmorHudGroup.y).coerceIn(4f, max(4f, sh - cardH - 4f))

        JelloNextPalette.drawAcrylicPanel(
            ctx, x, y, cardW, cardH, JelloNextPalette.RADIUS_CARD,
            JelloNextPalette.hudBgRgb, JelloNextPalette.hudBgAlpha, 0.36f, useBlur = true,
        )

        BocchiVectorIcons.drawGuitarPickThumb(ctx, x + 13f, y + 12.5f, 4.8f, 12f, JelloNextPalette.sliderRing(), JelloNextPalette.ON_SURFACE, 0.92f)
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.LABEL_SM, "Armor",
            x + 23f, y + 12.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.90f),
            alignX = -1, alignY = 0,
        )
        JelloNextPalette.drawText(
            ctx, JelloNextPalette.FontRole.MONO_SM, "$equipped/4",
            x + cardW - 10f, y + 12.5f, JelloNextPalette.rgba(JelloNextPalette.primary(), 0.88f),
            alignX = 1, alignY = 0,
        )

        var ry = y + 24.0f
        for (i in 0 until 4) {
            val st = stacks[i]
            val tile = 19.0f
            UiDraw.fillBox(ctx, x + 8f, ry + 1f, tile, tile, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.76f), radius = 5.5f)
            if (!st.isEmpty) {
                ctx.pose().withPush {
                    translate(x + 8f + (tile - 16f) * 0.5f, ry + 1f + (tile - 16f) * 0.5f)
                    ctx.item(st, 0, 0)
                }
            } else {
                JelloNextPalette.drawCircleOutline(
                    ctx, x + 8f + tile * 0.5f, ry + 1f + tile * 0.5f, 4.2f, 1.1f,
                    JelloNextPalette.rgba(JelloNextPalette.OUTLINE_VARIANT, 0.55f),
                )
            }

            val tx = x + 8f + tile + 7.0f
            val barW = cardW - 16f - tile - 7.0f
            val ratio = if (st.isEmpty) 0f else if (!st.isDamageableItem) 1f else {
                ((st.maxDamage - st.damageValue).toFloat() / max(1, st.maxDamage).toFloat()).coerceIn(0f, 1f)
            }
            val pctText = if (st.isEmpty) "—" else "${(ratio * 100f).roundToInt()}%"
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_SM, ARMOR_NAMES[i],
                tx, ry + 6.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, if (st.isEmpty) 0.42f else 0.92f),
                alignX = -1, alignY = 0,
            )
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.MONO_SM, pctText,
                x + cardW - 8f, ry + 6.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, if (st.isEmpty) 0.40f else 0.86f),
                alignX = 1, alignY = 0,
            )
            UiDraw.fillBox(ctx, tx, ry + 14.5f, barW, 4.0f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.80f), radius = 2.0f)
            if (ratio > 0.01f) {
                val barCol = if (ratio < 0.25f) JelloNextPalette.STATUS_CAUTION else JelloNextPalette.primary()
                JelloNextPalette.drawSmokePill(ctx, tx, ry + 14.5f, max(4.0f, barW * ratio), 4.0f, 2.0f, barCol, 0.94f, i * 0.37f)
            }
            ry += 24.0f
        }

        dragBoxes.getValue("armor").apply { this.x = x; this.y = y; w = cardW; h = cardH }
    }

    // =========================================================================
    // 4. Jello-Next TargetHUD (Fixed / Target Side / Target Above)
    // =========================================================================

    private fun skinOf(e: LivingEntity): Identifier = when (e) {
        is AbstractClientPlayer -> e.skin.body().texturePath()
        is Player -> DefaultPlayerSkin.get(e.uuid).body().texturePath()
        else -> DefaultPlayerSkin.getDefaultTexture()
    }

    private fun resolveLiveTarget(now: Long, preview: Boolean): LivingEntity? {
        val auraTarget = when {
            net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.ModuleKrsKillAura.running ->
                net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.ModuleKrsKillAura.closestEntity
            ModuleKillAura.running -> ModuleKillAura.targetTracker.target
            else -> null
        }
        if (auraTarget != null && auraTarget.isAlive) {
            trackedTarget = auraTarget
            lastTargetSeenMs = now
            return auraTarget
        }
        val hit = mc.hitResult
        if (hit is EntityHitResult) {
            val ent = hit.entity
            if (ent is LivingEntity && ent !== mc.player && ent.isAlive) {
                trackedTarget = ent
                lastTargetSeenMs = now
                return ent
            }
        }
        val prev = trackedTarget
        if (prev != null && prev.isAlive && now - lastTargetSeenMs < 2000L) {
            return prev
        }
        return if (preview) mc.player else null
    }

    private fun renderTargetHud(ctx: GuiGraphicsExtractor, sw: Float, sh: Float, dt: Float, preview: Boolean) {
        val now = System.currentTimeMillis()
        val live = resolveLiveTarget(now, preview)
        targetVis = JelloNextPalette.approach(targetVis, if (live != null) 1.0f else 0.0f, 13.0f, dt)
        val ent = live ?: trackedTarget ?: mc.player
        if (targetVis <= 0.01f || ent == null) {
            dragBoxes.getValue("target").apply { w = 0f; h = 0f }
            return
        }

        val classic = TargetHudGroup.style == TargetStyleChoice.CLASSIC_JELLO
        val cardW = if (classic) 158.0f else 184.0f
        val cardH = if (classic) 50.0f else 54.0f

        var x = if (TargetHudGroup.x < 0f) (sw * 0.5f + 18.0f) else TargetHudGroup.x
        var y = if (TargetHudGroup.y < 0f) (sh * 0.5f + 16.0f) else TargetHudGroup.y

        if (TargetHudGroup.position != TargetPositionChoice.FIXED && ent !== mc.player) {
            val anchorY = if (TargetHudGroup.position == TargetPositionChoice.TARGET_ABOVE) ent.bbHeight + 0.35 else ent.bbHeight * 0.62
            val proj = WorldToScreen.calculateScreenPos(Vec3(ent.x, ent.y + anchorY, ent.z))
            if (proj != null) {
                val s = hudScale.coerceIn(0.65f, 1.50f)
                val px = (proj.x.toFloat() / s)
                val py = (proj.y.toFloat() / s)
                lastWorldScreenX = if (lastWorldScreenX < 0f) px else JelloNextPalette.approach(lastWorldScreenX, px, 18f, dt)
                lastWorldScreenY = if (lastWorldScreenY < 0f) py else JelloNextPalette.approach(lastWorldScreenY, py, 18f, dt)
                if (TargetHudGroup.position == TargetPositionChoice.TARGET_ABOVE) {
                    x = lastWorldScreenX - cardW * 0.5f
                    y = lastWorldScreenY - cardH - 8.0f
                } else {
                    x = lastWorldScreenX + 22.0f
                    y = lastWorldScreenY - cardH * 0.5f
                }
            }
        }
        x = x.coerceIn(6f, max(6f, sw - cardW - 6f))
        y = y.coerceIn(6f, max(6f, sh - cardH - 6f))

        val hp = (ent.health + ent.absorptionAmount).coerceAtLeast(0f)
        val maxHp = max(1f, ent.maxHealth + ent.absorptionAmount)
        val ratio = (hp / maxHp).coerceIn(0f, 1f)
        targetHpAnim = JelloNextPalette.approach(targetHpAnim, ratio, 12.0f, dt)
        targetLagAnim = JelloNextPalette.approach(targetLagAnim, targetHpAnim, 4.2f, dt)

        val popScale = 0.92f + 0.08f * JelloNextPalette.easeOutBackSoft(targetVis)
        val hurtFrac = (ent.hurtTime / 10.0f).coerceIn(0f, 1f)

        ctx.pose().withPush {
            translate(x + cardW * 0.5f, y + cardH * 0.5f)
            scale(popScale, popScale)
            translate(-(x + cardW * 0.5f), -(y + cardH * 0.5f))

            JelloNextPalette.drawAcrylicPanel(
                ctx, x, y, cardW, cardH, JelloNextPalette.RADIUS_CARD + 1f,
                JelloNextPalette.hudBgRgb, JelloNextPalette.hudBgAlpha * targetVis,
                0.42f * targetVis, useBlur = true,
            )

            // Rounded player head avatar with hurt-flash tint & scale
            val headSize = 36.0f * (1.0f - 0.07f * hurtFrac)
            val hx = x + 9.0f + (36.0f - headSize) * 0.5f
            val hy = y + (cardH - headSize) * 0.5f
            UiDraw.drawPlayerFaceRounded(ctx, skinOf(ent), hx, hy, headSize, 8.0f)
            if (hurtFrac > 0.02f) {
                UiDraw.fillBox(ctx, hx, hy, headSize, headSize, JelloNextPalette.rgba(0xFF4A4A, 0.36f * hurtFrac * targetVis), radius = 8.0f)
            }

            // Name & HP readout
            val tx = x + 52.0f
            val armorReserve = if (classic) 8.0f else 34.0f
            val barW = cardW - 52.0f - armorReserve - 8.0f
            val name = JelloNextPalette.ellipsize(JelloNextPalette.FontRole.TITLE_SM, ent.name.string, barW)
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.TITLE_SM, name,
                tx, y + 15.0f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.96f * targetVis),
                alignX = -1, alignY = 0,
            )

            val hpStr = String.format(Locale.ROOT, "%.1f HP · %d%%", hp, (ratio * 100f).roundToInt())
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.MONO_SM, hpStr,
                tx, y + 28.5f, JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.86f * targetVis),
                alignX = -1, alignY = 0,
            )

            // Trailing damage bar + GPU fluid smoke HP bar
            val barY = y + 38.5f
            val barH = 6.0f
            UiDraw.fillBox(ctx, tx, barY, barW, barH, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.84f * targetVis), radius = 3.0f)
            if (targetLagAnim > targetHpAnim + 0.01f) {
                UiDraw.fillBox(
                    ctx, tx, barY, max(barH, barW * targetLagAnim), barH,
                    JelloNextPalette.rgba(0xFFFFFF, 0.34f * targetVis), radius = 3.0f,
                )
            }
            if (targetHpAnim > 0.01f) {
                JelloNextPalette.drawSmokePill(
                    ctx, tx, barY, max(barH, barW * targetHpAnim), barH, 3.0f,
                    JelloNextPalette.primary(), 0.96f * targetVis, ent.id * 0.13f,
                )
            }

            // 2x2 Compact Equipped Armor Grid on the right (Jello Next style)
            if (!classic) {
                val gx = x + cardW - 36.0f
                val gy = y + (cardH - 30.0f) * 0.5f
                for (i in 0 until 4) {
                    val col = i % 2
                    val row = i / 2
                    val sx = gx + col * 15.0f
                    val sy = gy + row * 15.0f
                    UiDraw.fillBox(ctx, sx, sy, 13.5f, 13.5f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.72f * targetVis), radius = 3.5f)
                    val st: ItemStack = ent.getItemBySlot(ARMOR_SLOTS[i])
                    if (!st.isEmpty) {
                        ctx.pose().withPush {
                            translate(sx + 0.75f, sy + 0.75f)
                            scale(0.75f, 0.75f)
                            ctx.item(st, 0, 0)
                        }
                    }
                }
            }
        }

        if (TargetHudGroup.position == TargetPositionChoice.FIXED) {
            dragBoxes.getValue("target").apply { this.x = x; this.y = y; w = cardW; h = cardH }
        } else {
            dragBoxes.getValue("target").apply { w = 0f; h = 0f }
        }
    }

    // =========================================================================
    // 5. Moon-Style Frosted-Glass Scoreboard
    // =========================================================================

    private fun renderScoreboard(ctx: GuiGraphicsExtractor, sw: Float, sh: Float, preview: Boolean) {
        val level = mc.level ?: return
        val player = mc.player ?: return
        val sb = level.scoreboard
        val obj = sb.getPlayersTeam(player.scoreboardName)?.color?.orElse(null)?.let { sb.getDisplayObjective(it.displaySlot()) }
            ?: sb.getDisplayObjective(DisplaySlot.SIDEBAR)

        val titleComp: Component
        val entries: List<Pair<Component, Component?>>
        if (obj == null) {
            if (!preview) {
                dragBoxes.getValue("scoreboard").apply { w = 0f; h = 0f }
                return
            }
            titleComp = Component.literal("Jello Network")
            entries = listOf(
                Component.literal("Rank: §bMorandi") to if (ScoreboardGroup.hideNumbers) null else Component.literal("3"),
                Component.literal("Coins: §e12,480") to if (ScoreboardGroup.hideNumbers) null else Component.literal("2"),
                Component.literal("jello.next") to if (ScoreboardGroup.hideNumbers) null else Component.literal("1"),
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
                    if (ScoreboardGroup.hideNumbers) null else e.formatValue(nf)
            }
        }

        val padX = 9.0f
        var maxTextW = mc.font.width(titleComp).toFloat()
        for ((nc, sc) in entries) {
            val rw = mc.font.width(nc) + (if (sc != null) 8 + mc.font.width(sc) else 0)
            maxTextW = max(maxTextW, rw.toFloat())
        }

        val cardW = max(108.0f, maxTextW + padX * 2.0f)
        val headerH = 20.0f
        val rowH = 11.0f
        val cardH = headerH + max(1, entries.size) * rowH + 7.0f

        val defaultX = sw - cardW - 14.0f
        val defaultY = sh * 0.44f - cardH * 0.5f
        val x = (if (ScoreboardGroup.x < 0f) defaultX else ScoreboardGroup.x).coerceIn(4f, max(4f, sw - cardW - 4f))
        val y = (if (ScoreboardGroup.y < 0f) defaultY else ScoreboardGroup.y).coerceIn(4f, max(4f, sh - cardH - 4f))

        JelloNextPalette.drawAcrylicPanel(
            ctx, x, y, cardW, cardH, JelloNextPalette.RADIUS_CARD,
            JelloNextPalette.hudBgRgb, JelloNextPalette.hudBgAlpha, 0.36f, useBlur = true,
        )

        // Subtle accent bar under title
        val tw = mc.font.width(titleComp)
        ctx.text(mc.font, titleComp, (x + (cardW - tw) * 0.5f).roundToInt(), (y + 6.0f).roundToInt(), 0xFFF3F5F8.toInt(), true)
        UiDraw.fillBox(
            ctx, x + 10f, y + headerH - 1.5f, cardW - 20f, 1.0f,
            JelloNextPalette.rgba(JelloNextPalette.primary(), 0.24f), radius = 0.5f,
        )

        var ry = y + headerH + 2.5f
        for ((nc, sc) in entries) {
            ctx.text(mc.font, nc, (x + padX).roundToInt(), ry.roundToInt(), 0xFFE6E8EC.toInt(), false)
            if (sc != null) {
                val sw2 = mc.font.width(sc)
                ctx.text(mc.font, sc, (x + cardW - padX - sw2).roundToInt(), ry.roundToInt(), JelloNextPalette.rgba(JelloNextPalette.primary(), 0.90f), false)
            }
            ry += rowH
        }

        dragBoxes.getValue("scoreboard").apply { this.x = x; this.y = y; w = cardW; h = cardH }
    }

    // =========================================================================
    // 6. Moon-Style Frosted-Glass Custom Chat
    // =========================================================================

    private fun renderCustomChat(ctx: GuiGraphicsExtractor, sw: Float, sh: Float) {
        val chatComp = mc.gui.hud.chat
        val accessor = chatComp as MixinChatComponentAccessor
        val trimmed = accessor.trimmedMessages
        val focused = mc.gui.screen() is ChatScreen
        val scrollPos = accessor.chatScrollbarPos
        val maxLines = if (focused) accessor.invokeGetLinesPerPage() else CustomChatGroup.compactLines
        val tickCount = mc.gui.hud.guiTicks

        val visible = ArrayList<Pair<net.minecraft.client.multiplayer.chat.GuiMessage.Line, Float>>()
        for (i in scrollPos until min(trimmed.size, scrollPos + maxLines)) {
            val line = trimmed[i]
            val age = tickCount - line.addedTime()
            if (focused || age < 200) {
                val alpha = if (focused) 1.0f else ((200 - age) / 20.0f).coerceIn(0f, 1f)
                if (alpha > 0.02f) visible.add(line to alpha)
            }
        }
        if (visible.isEmpty() && !focused) return

        val chatW = min(328.0f, accessor.invokeGetWidth().toFloat() + 18.0f)
        val lineH = 11.0f
        val count = max(1, visible.size)
        val cardH = count * lineH + 12.0f
        val x = CustomChatGroup.x.coerceIn(4f, max(4f, sw - chatW - 4f))
        val y = (sh - CustomChatGroup.bottomOffset - cardH).coerceIn(4f, max(4f, sh - cardH - 4f))

        JelloNextPalette.drawAcrylicPanel(
            ctx, x, y, chatW, cardH, JelloNextPalette.RADIUS_CARD,
            JelloNextPalette.hudBgRgb, JelloNextPalette.hudBgAlpha * (if (focused) 1.05f else 0.90f),
            0.34f, useBlur = true,
        )

        // Draw oldest at top -> newest at bottom
        var ry = y + 6.5f
        for (idx in visible.indices.reversed()) {
            val (line, a) = visible[idx]
            val age = (tickCount - line.addedTime()).coerceAtLeast(0)
            val slide = if (age < 8) (1.0f - age / 8.0f) * -6.0f else 0.0f
            val argb = JelloNextPalette.rgba(0xF1F3F7, a)
            ctx.text(mc.font, line.content(), (x + 9.0f + slide).roundToInt(), ry.roundToInt(), argb, true)
            ry += lineH
        }
    }

    // =========================================================================
    // 7. Smart 2-Row Bottom-Right Notifications (Grouped Module Toggles + Alerts)
    // =========================================================================

    private fun renderSmartNotifications(ctx: GuiGraphicsExtractor, sw: Float, sh: Float, dt: Float) {
        val now = System.currentTimeMillis()
        alertRow.vis = JelloNextPalette.approach(alertRow.vis, if (now < alertRow.expiresMs) 1.0f else 0.0f, 13.0f, dt)
        toggleRow.vis = JelloNextPalette.approach(toggleRow.vis, if (now < toggleRow.expiresMs && toggleRow.names.isNotEmpty()) 1.0f else 0.0f, 14.0f, dt)

        var bottomY = sh - 16.0f
        val rightEdge = sw - 14.0f

        // Row B (bottom): Smart Grouped Module Toggle Pill (e.g. "[Icon] KillAura / Velocity  [enabled]")
        if (toggleRow.vis > 0.01f && toggleRow.names.isNotEmpty()) {
            val joined = toggleRow.names.joinToString(" / ")
            val stateWord = if (toggleRow.enabledState) "enabled" else "disabled"
            val nameW = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_LG, joined)
            val badgeW = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, stateWord) + 14.0f
            val pillH = 26.0f
            val pillW = 28.0f + nameW + 8.0f + badgeW + 6.0f
            val slideX = (1.0f - JelloNextPalette.easeOutBackSoft(toggleRow.vis)) * 28.0f
            val px = rightEdge - pillW + slideX
            val py = bottomY - pillH

            JelloNextPalette.drawAcrylicPanel(
                ctx, px, py, pillW, pillH, pillH * 0.5f,
                JelloNextPalette.hudBgRgb, JelloNextPalette.hudBgAlpha * toggleRow.vis,
                0.38f * toggleRow.vis, useBlur = true,
            )

            BocchiVectorIcons.drawCharacterEmblem(
                ctx, px + 14.0f, py + pillH * 0.5f, 12.0f,
                JelloNextAssetManager.resolveStandeeCharacter(), toggleRow.vis,
            )
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_LG, joined,
                px + 25.0f, py + pillH * 0.5f,
                JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.95f * toggleRow.vis),
                alignX = -1, alignY = 0,
            )

            val bx = px + pillW - badgeW - 4.0f
            val by = py + 4.0f
            val bh = pillH - 8.0f
            val accent = if (toggleRow.enabledState) JelloNextPalette.statusActive() else JelloNextPalette.STATUS_CAUTION
            JelloNextPalette.drawSmokePill(ctx, bx, by, badgeW, bh, bh * 0.5f, accent, 0.94f * toggleRow.vis, 0.31f, textSafe = true)
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_SM, stateWord,
                bx + badgeW * 0.5f, by + bh * 0.5f,
                JelloNextPalette.rgba(0xFFFFFF, 0.96f * toggleRow.vis),
                alignX = 0, alignY = 0,
            )

            bottomY = py - 6.0f
        }

        // Row A (above): Compact Info / Warning Alert Pill
        if (alertRow.vis > 0.01f) {
            val text = if (alertRow.body.isNotBlank()) "${alertRow.title} · ${alertRow.body}" else alertRow.title
            val clipped = JelloNextPalette.ellipsize(JelloNextPalette.FontRole.LABEL_SM, text, 240f)
            val tw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, clipped)
            val pillH = 24.0f
            val pillW = 24.0f + tw + 12.0f
            val slideX = (1.0f - JelloNextPalette.easeOutBackSoft(alertRow.vis)) * 28.0f
            val px = rightEdge - pillW + slideX
            val py = bottomY - pillH

            JelloNextPalette.drawAcrylicPanel(
                ctx, px, py, pillW, pillH, pillH * 0.5f,
                JelloNextPalette.hudBgRgb, JelloNextPalette.hudBgAlpha * alertRow.vis,
                0.34f * alertRow.vis, useBlur = true,
            )
            val dotRgb = if (alertRow.isWarning) JelloNextPalette.STATUS_CAUTION else JelloNextPalette.primary()
            JelloNextPalette.drawFilledCircle(ctx, px + 12.0f, py + pillH * 0.5f, 3.5f, JelloNextPalette.rgba(dotRgb, 0.95f * alertRow.vis))
            JelloNextPalette.drawText(
                ctx, JelloNextPalette.FontRole.LABEL_SM, clipped,
                px + 21.0f, py + pillH * 0.5f,
                JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alertRow.vis),
                alignX = -1, alignY = 0,
            )
        }
    }
}
