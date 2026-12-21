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
@file:Suppress(
    "MagicNumber",
    "LongMethod",
    "LongParameterList",
    "TooManyFunctions",
    "CognitiveComplexMethod",
    "ComplexCondition",
)

package net.ccbluex.liquidbounce.features.module.modules.render.pharos

import net.ccbluex.fastutil.enumSetAllOf
import net.ccbluex.fastutil.enumSetOf
import net.ccbluex.liquidbounce.config.types.group.ToggleableValueGroup
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.BlockCountChangeEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.MouseButtonEvent
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.misc.FriendManager
import net.ccbluex.liquidbounce.features.misc.SelfDestruct.isDestructed
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.combat.killaura.ModuleKillAura
import net.ccbluex.liquidbounce.features.module.modules.misc.music.CoverCache
import net.ccbluex.liquidbounce.features.module.modules.misc.music.MusicIsland
import net.ccbluex.liquidbounce.features.module.modules.misc.music.MusicManager
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleFreeCam
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleFreeLook
import net.ccbluex.liquidbounce.features.module.modules.render.nametags.ModuleNametags
import net.ccbluex.liquidbounce.features.module.modules.render.samsara.ModuleSamsaraNametags
import net.ccbluex.liquidbounce.features.module.modules.world.scaffold.ModuleScaffold
import net.ccbluex.liquidbounce.injection.mixins.minecraft.gui.MixinHudAccessor
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.ui.clickgui.centric.CentricTheme
import net.ccbluex.liquidbounce.ui.common.UiAnimation
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.ui.common.UiPalette
import net.ccbluex.liquidbounce.ui.hud.HudComponentManager
import net.ccbluex.liquidbounce.ui.hud.HudComponentTweak
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.combat.EntityTaggingManager
import net.ccbluex.liquidbounce.utils.combat.EntityTargetClassification
import net.ccbluex.liquidbounce.utils.combat.Targets
import net.ccbluex.liquidbounce.utils.combat.shouldBeAttacked
import net.ccbluex.liquidbounce.utils.entity.cameraDistanceSq
import net.ccbluex.liquidbounce.utils.entity.interpolateCurrentPosition
import net.ccbluex.liquidbounce.utils.math.sq
import net.ccbluex.liquidbounce.utils.render.WorldToScreen
import net.minecraft.client.CameraType
import net.minecraft.client.MouseHandler
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.DisconnectedScreen
import net.minecraft.client.gui.screens.LevelLoadingScreen
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.network.chat.numbers.NumberFormat
import net.minecraft.network.chat.numbers.StyledFormat
import net.minecraft.util.ARGB
import net.minecraft.util.Mth
import net.minecraft.world.entity.AgeableMob
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.ambient.AmbientCreature
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.animal.allay.Allay
import net.minecraft.world.entity.animal.fish.WaterAnimal
import net.minecraft.world.entity.animal.golem.AbstractGolem
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.Vec3
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerScoreEntry
import net.minecraft.world.scores.PlayerTeam
import java.awt.Color
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pharos HUD Suite (100% faithful replication of `video2.mp4` & `video3.mp4`)
 *
 * Replicates all dynamic HUD components across 3 visual presets:
 * - **LiquidGlass** (`video2.mp4`): Frosted refracting liquid-glass pills with animated vertical glowing
 *   liquid-wave meniscus fills.
 * - **DarkGlass** (`video2.mp4`): Deep obsidian frosted cards with glowing circular potion countdown rings,
 *   sine-wave Scaffold counter, bold ArrayList with right accent bar, and circular notifications.
 * - **FrostGlass** (`video3.mp4`): 100% pixel-accurate frosted translucent glass suite — borderless ArrayList
 *   without accent bar, top-center frosted Music & Lyrics card, liquid-chrome sheen Potion pills,
 *   frosted Hotbar + Offhand + centered 6-slot Armor/Held Dock, compact TargetHUD with glowing white HP bar,
 *   sine-wave Blocks/BPS counter, stacked dual frosted Nametags (armor durability + Name/HP/W-L),
 *   radiant pure ice-white Player ESP aura, and crackling white lightning + rising ice-vapor held-item FX.
 */
object ModulePharosHud : ClientModule("PharosHUD", ModuleCategories.RENDER) {

    enum class Preset(override val tag: String) : Tagged {
        LIQUID_GLASS("LiquidGlass"),
        DARK_GLASS("DarkGlass"),
        FROST_GLASS("FrostGlass"),
    }

    /** Per-component style override; `FollowPreset` inherits the global `Preset`. */
    enum class ComponentStyle(override val tag: String) : Tagged {
        FOLLOW_PRESET("FollowPreset"),
        LIQUID_GLASS("LiquidGlass"),
        DARK_GLASS("DarkGlass"),
        FROST_GLASS("FrostGlass"),
    }

    private fun resolveStyle(choice: ComponentStyle, activePreset: Preset): Preset = when (choice) {
        ComponentStyle.FOLLOW_PRESET -> activePreset
        ComponentStyle.LIQUID_GLASS -> Preset.LIQUID_GLASS
        ComponentStyle.DARK_GLASS -> Preset.DARK_GLASS
        ComponentStyle.FROST_GLASS -> Preset.FROST_GLASS
    }

    val preset by enumChoice("Preset", Preset.LIQUID_GLASS)
    val replaceDefaultHud by boolean("ReplaceDefaultHud", true)
    private val glassBlur by float("GlassBlur", 1.25f, 0.35f..2.6f)
    val liquidFlowSpeed by float("LiquidFlowSpeed", 1.0f, 0.2f..3.0f, "x")
    val liquidFlowStrength by float("LiquidFlowStrength", 0.78f, 0.15f..1.0f)

    // =========================================================================
    // 1. Watermark
    // =========================================================================
    private object WatermarkGroup : ToggleableValueGroup(ModulePharosHud, "Watermark", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val brand by text("Brand", "Pharos")
        val showFps by boolean("ShowFPS", true)
        val showPing by boolean("ShowPing", true)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        val offsetX by float("OffsetX", 18f, 0f..400f)
        val offsetY by float("OffsetY", 16f, 0f..300f)
    }

    // =========================================================================
    // 2. ArrayList
    // =========================================================================
    private object ArrayListGroup : ToggleableValueGroup(ModulePharosHud, "ArrayList", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val showTags by boolean("ShowTags", true)
        val hideRender by boolean("HideRender", false)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        val offsetX by float("OffsetX", 16f, 0f..300f)
        val offsetY by float("OffsetY", 16f, 0f..300f)
    }

    // =========================================================================
    // 3. TargetHUD
    // =========================================================================
    private object TargetHudGroup : ToggleableValueGroup(ModulePharosHud, "TargetHUD", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val followTarget by boolean("FollowTarget", true)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        val offsetX by float("OffsetX", 34f, -400f..400f)
        val offsetY by float("OffsetY", 10f, -300f..300f)
        val previewWhenIdle by boolean("PreviewWhenIdle", false)
    }

    // =========================================================================
    // 4. Scaffold / Blocks Counter
    // =========================================================================
    private object BlocksGroup : ToggleableValueGroup(ModulePharosHud, "BlocksCounter", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val alwaysShow by boolean("AlwaysShow", false)
        val showWhenHoldingBlock by boolean("ShowWhenHoldingBlock", true)
        val maxStackRef by int("ReferenceMaxBlocks", 64, 16..256)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        val offsetY by float("OffsetY", 132f, 40f..400f)
    }

    // =========================================================================
    // 5. Potion Effects
    // =========================================================================
    private object PotionsGroup : ToggleableValueGroup(ModulePharosHud, "Potions", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        val offsetX by float("OffsetX", 18f, 0f..400f)
        val offsetY by float("OffsetY", 136f, 40f..600f)
    }

    // =========================================================================
    // 6. Notifications
    // =========================================================================
    private object NotificationsGroup : ToggleableValueGroup(ModulePharosHud, "Notifications", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val durationSec by float("Duration", 3.0f, 1.2f..6.0f, "s")
        val toggleSound by boolean("ToggleSound", true)
        val toggleSoundVolume by float("ToggleSoundVolume", 0.6f, 0f..1f)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        val offsetX by float("OffsetX", 20f, 0f..300f)
        val offsetY by float("OffsetY", 22f, 0f..300f)
    }

    // =========================================================================
    // 7. Armor & Held Item Dock
    // =========================================================================
    private object ArmorDockGroup : ToggleableValueGroup(ModulePharosHud, "ArmorDock", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val includeHeldItem by boolean("IncludeHeldItem", true)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        val offsetY by float("OffsetY", 104f, 40f..300f)
    }

    // =========================================================================
    // 8. Music & Lyrics Card
    // =========================================================================
    private object MusicCardGroup : ToggleableValueGroup(ModulePharosHud, "MusicCard", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val showLyrics by boolean("ShowLyrics", true)
        val showIdlePreview by boolean("ShowIdlePreview", false)
        val dragInChat by boolean("DragInChat", true)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        var posX by float("X", 50f, 0f..100f, "%")
        var posY by float("Y", 1.5f, 0f..100f, "%")
        var offsetX by float("OffsetX", 0f, -1200f..1200f)
        var offsetY by float("OffsetY", 0f, -800f..800f)
    }

    // =========================================================================
    // 9. Scoreboard
    // =========================================================================
    private object ScoreboardGroup : ToggleableValueGroup(ModulePharosHud, "Scoreboard", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val hideRedScores by boolean("HideRedScores", true)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        val offsetX by float("OffsetX", 16f, 0f..300f)
        val offsetY by float("OffsetY", 24f, -200f..300f)
    }

    // =========================================================================
    // 11. Frosted Glass Hotbar & Offhand Pill (video3.mp4 FrostGlass preset)
    // =========================================================================
    private object HotbarGroup : ToggleableValueGroup(ModulePharosHud, "Hotbar", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
        val offsetY by float("OffsetY", 8f, 0f..64f)
    }

    // =========================================================================
    // 12. Frosted Dual-Pill Entity Nametags (available across all presets)
    // =========================================================================
    private object NametagsGroup : ToggleableValueGroup(ModulePharosHud, "Nametags", enabled = true) {
        val style by enumChoice("Style", ComponentStyle.FOLLOW_PRESET)
        val entities by multiEnumChoice(
            "Entities",
            default = enumSetOf(
                Targets.SELF,
                Targets.PLAYERS,
                Targets.FRIENDS,
                Targets.HOSTILE,
                Targets.ANGERABLE,
                Targets.WATER_CREATURE,
                Targets.PASSIVE,
                Targets.INVISIBLE,
            ),
            choices = enumSetAllOf(),
            canBeNone = false,
        )
        val hideBots by boolean("HideBots", false)
        val overrideOtherNametags by boolean("OverrideOtherNametags", true)
        val scale by float("Scale", 1.0f, 0.50f..2.50f)
        val showEquipment by boolean("ShowEquipment", true)
        val showWinLoss by boolean("ShowWinLoss", true)
        val maxDistance by float("MaximumDistance", 96f, 8f..256f)
    }

    // =========================================================================
    // 13. Held-Item Frost Lightning & Rising Vapor FX (video3.mp4 FrostGlass)
    // =========================================================================
    private object HeldItemFxGroup : ToggleableValueGroup(ModulePharosHud, "HeldItemFX", enabled = true)

    init {
        tree(WatermarkGroup)
        tree(ArrayListGroup)
        tree(TargetHudGroup)
        tree(BlocksGroup)
        tree(PotionsGroup)
        tree(NotificationsGroup)
        tree(ArmorDockGroup)
        tree(MusicCardGroup)
        tree(ScoreboardGroup)
        tree(HotbarGroup)
        tree(NametagsGroup)
        tree(HeldItemFxGroup)
    }

    override val running: Boolean
        get() = super.running && inGame && !isDestructed

    /**
     * Explicit entity matcher for Pharos Nametags.
     * Unlike global `shouldBeShown()`, keeps `FakePlayer`, lobby NPCs, and server-flagged players
     * visible by default (`hideBots = false`) instead of silently hiding them when AntiBot is on,
     * and recovers cleanly if an older saved config persisted an empty `Entities` set.
     */
    private fun matchesPharosEntity(
        entity: LivingEntity,
        selected: Set<Targets>,
        hideBots: Boolean,
    ): Boolean {
        val localPlayer = mc.player ?: return false
        val targets = selected.ifEmpty {
            enumSetOf(Targets.SELF, Targets.PLAYERS, Targets.FRIENDS, Targets.HOSTILE, Targets.PASSIVE)
        }

        if (entity === localPlayer || entity.hasPassenger(localPlayer)) {
            return Targets.SELF in targets &&
                (mc.options.cameraType !== CameraType.FIRST_PERSON || ModuleFreeCam.enabled || ModuleFreeLook.enabled)
        }

        if (!(Targets.DEAD in targets || entity.isAlive)) return false
        if (Targets.INVISIBLE !in targets && entity.isInvisible) return false

        val info = EntityTaggingManager.getTag(entity).targetingInfo
        if (info.isFriend && Targets.FRIENDS !in targets) return false
        if (hideBots && info.classification === EntityTargetClassification.IGNORED) return false

        return when (entity) {
            is Player -> when {
                entity.isSleeping && Targets.SLEEPING !in targets -> false
                else -> Targets.PLAYERS in targets || (info.isFriend && Targets.FRIENDS in targets)
            }
            is WaterAnimal -> Targets.WATER_CREATURE in targets
            is AgeableMob, is Bat, is Allay -> Targets.PASSIVE in targets
            is ArmorStand -> Targets.ARMOR_STAND in targets
            is Monster, is Enemy -> Targets.HOSTILE in targets
            is NeutralMob -> Targets.ANGERABLE in targets
            is AbstractGolem, is AmbientCreature -> Targets.PASSIVE in targets
            else -> false
        }
    }

    @JvmStatic
    fun isLiquidStyleActive(): Boolean =
        running && (
            preset == Preset.LIQUID_GLASS ||
                WatermarkGroup.style == ComponentStyle.LIQUID_GLASS ||
                ArrayListGroup.style == ComponentStyle.LIQUID_GLASS ||
                TargetHudGroup.style == ComponentStyle.LIQUID_GLASS ||
                BlocksGroup.style == ComponentStyle.LIQUID_GLASS ||
                PotionsGroup.style == ComponentStyle.LIQUID_GLASS ||
                NotificationsGroup.style == ComponentStyle.LIQUID_GLASS ||
                ArmorDockGroup.style == ComponentStyle.LIQUID_GLASS ||
                MusicCardGroup.style == ComponentStyle.LIQUID_GLASS ||
                ScoreboardGroup.style == ComponentStyle.LIQUID_GLASS ||
                HotbarGroup.style == ComponentStyle.LIQUID_GLASS ||
                NametagsGroup.style == ComponentStyle.LIQUID_GLASS
            )

    @JvmStatic
    fun isMusicCardActive(): Boolean =
        running && MusicCardGroup.enabled

    @JvmStatic
    fun currentLiquidPhase(speedMult: Float = 1f, offset: Float = 0f): Float {
        val t = if (running) timeSec else (System.nanoTime() * 1e-9).toFloat()
        val raw = t * 0.42f * liquidFlowSpeed * speedMult + offset
        return ((raw % 1f) + 1f) % 1f
    }

    @JvmStatic
    fun isFrostHeldItemFxActive(): Boolean =
        running && preset == Preset.FROST_GLASS && HeldItemFxGroup.enabled

    @JvmStatic
    fun shouldOverrideOtherNametags(): Boolean =
        running && NametagsGroup.enabled && NametagsGroup.overrideOtherNametags

    @JvmStatic
    fun isNametagsActive(): Boolean =
        running && NametagsGroup.enabled && (
            NametagsGroup.overrideOtherNametags ||
                (!ModuleNametags.running && !ModuleSamsaraNametags.running)
            )

    @JvmStatic
    fun shouldRenderNametag(entity: Entity): Boolean {
        if (!isNametagsActive()) return false
        if (entity !is LivingEntity || entity.isRemoved) return false
        if (!matchesPharosEntity(entity, NametagsGroup.entities, NametagsGroup.hideBots)) return false
        return entity.position().cameraDistanceSq() <= NametagsGroup.maxDistance.sq()
    }

    @JvmStatic
    fun shouldSuppressVanillaNametag(entity: Entity): Boolean = shouldRenderNametag(entity)

    fun suppressesVanillaTweak(tweak: HudComponentTweak): Boolean {
        if (!running) return false
        return when (tweak) {
            HudComponentTweak.DISABLE_SCOREBOARD -> ScoreboardGroup.enabled
            HudComponentTweak.DISABLE_STATUS_EFFECT_OVERLAY -> PotionsGroup.enabled
            HudComponentTweak.TWEAK_HOTBAR ->
                HotbarGroup.enabled && (
                    resolveStyle(HotbarGroup.style, preset) != Preset.DARK_GLASS ||
                        HotbarGroup.style == ComponentStyle.DARK_GLASS
                    )
            else -> false
        }
    }

    // =========================================================================
    // Animation & Live State
    // =========================================================================
    private val dtTracker = UiAnimation.DeltaTracker()
    private var timeSec = 0f

    // ArrayList per-module animation entries (keeps exiting modules smoothly gliding out!)
    private class ArrayListEntry(
        val module: ClientModule,
        var nameStr: String = "",
        var rawTag: String? = null,
        var tagStr: String = "",
        var cachedFontSize: Float = -1f,
        var cachedChinese: Boolean = false,
        var nameW: Float = 0f,
        var tagW: Float = 0f,
        var totalW: Float = 0f,
        var slide: Float = 0f,
        var animY: Float = Float.NaN,
        var active: Boolean = false,
    )

    private class ScoreboardRow(
        var nameComp: net.minecraft.network.chat.Component = net.minecraft.network.chat.Component.empty(),
        var scoreComp: net.minecraft.network.chat.Component? = null,
        var scoreW: Float = 0f,
    )

    private val arrayRowWidthDescComparator = Comparator<ArrayListEntry> { a, b -> b.totalW.compareTo(a.totalW) }
    private val arrayEntries = LinkedHashMap<ClientModule, ArrayListEntry>(64)
    private val visibleArrayRows = ArrayList<ArrayListEntry>(64)
    private val scoreboardRowPool = Array(15) { ScoreboardRow() }
    private val scoreboardEntryScratch = ArrayList<PlayerScoreEntry>(32)
    private val nametagEquipScratch = ArrayList<ItemStack>(6)
    private var lastArrayListBottomY = 0f

    // Cached watermark strings & measured widths (avoid per-frame String formatting & font measurement)
    private var wmCachedFps = Int.MIN_VALUE
    private var wmCachedFpsText = ""
    private var wmCachedFpsW = 0f
    private var wmCachedPing = Int.MIN_VALUE
    private var wmCachedPingText = ""
    private var wmCachedPingW = 0f
    private var wmCachedBrand = ""
    private var wmCachedBrandW = 0f
    private var wmCachedSepW = -1f

    // TargetHUD state
    private var currentTarget: LivingEntity? = null
    private var lastTargetMs = 0L
    private var targetPopAnim = 0f
    private var targetHpAnim = 1f
    private var targetPrevHp = -1f
    private var targetSloshEnergy = 0f
    private var targetHurtShake = 0f
    private var targetScreenX = Float.NaN
    private var targetScreenY = Float.NaN

    // Scaffold / Blocks state
    private var scaffoldBlock: Block? = null
    private var scaffoldEventCount: Int? = null
    private var blocksPopAnim = 0f
    private var blocksFillAnim = 1f
    private var blocksSloshEnergy = 0f
    private var prevBlockCount = -1
    private var smoothedBps = 0f
    private var lastPlayerX = Double.NaN
    private var lastPlayerZ = Double.NaN

    // Potion animation & max-duration state
    private class PotionAnim(
        var slide: Float = 0f,
        var animY: Float = Float.NaN,
        var maxDurationTicks: Int = 1,
        var lastSeenFrame: Long = 0L,
    )

    private val potionAnims = HashMap<String, PotionAnim>(16)
    private var frameCounter = 0L

    // Notification state
    private class PharosNotification(
        var title: String,
        var subtitle: String,
        var severity: NotificationEvent.Severity,
        var createdMs: Long,
        var slideX: Float = 1f,
        var animY: Float = Float.NaN,
        var alpha: Float = 0f,
    )

    private val notifications = CopyOnWriteArrayList<PharosNotification>()

    // Music animation & screen drag state
    private var musicProgressAnim = 0f
    private var musicAlphaAnim = 0f
    private var lastLyricStr = ""
    private var lyricFadeAnim = 1f
    private var musicCardDragging = false
    private var musicCardDragOffX = 0f
    private var musicCardDragOffY = 0f
    private var lastMusicCardX = 0f
    private var lastMusicCardY = 0f
    private var lastMusicCardW = 356f
    private var lastMusicCardH = 88f

    // Scoreboard smooth size state
    private var sbAnimW = 0f
    private var sbAnimH = 0f

    // FrostGlass Hotbar smooth selected-slot slider
    private var hotbarSlotAnim = 0f

    override fun onDisabled() {
        arrayEntries.clear()
        potionAnims.clear()
        notifications.clear()
        currentTarget = null
        targetPopAnim = 0f
        blocksPopAnim = 0f
        musicCardDragging = false
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        currentTarget = null
        targetScreenX = Float.NaN
        targetScreenY = Float.NaN
        lastPlayerX = Double.NaN
        lastPlayerZ = Double.NaN
        potionAnims.clear()
        musicCardDragging = false
    }

    private fun hudMouseX(): Float =
        MouseHandler.getScaledXPos(mc.window, mc.mouseHandler.xpos()).toFloat() *
            HudComponentManager.WEB_HUD_BASE_SCALE

    private fun hudMouseY(): Float =
        MouseHandler.getScaledYPos(mc.window, mc.mouseHandler.ypos()).toFloat() *
            HudComponentManager.WEB_HUD_BASE_SCALE

    @Suppress("unused")
    private val musicCardMouseHandler = handler<MouseButtonEvent> { event ->
        if (!event.isLeftButton) return@handler
        if (!MusicCardGroup.enabled || !MusicCardGroup.dragInChat || mc.gui.screen() !is ChatScreen) {
            musicCardDragging = false
            return@handler
        }
        if (event.isPressed) {
            val mx = hudMouseX()
            val my = hudMouseY()
            if (mx in lastMusicCardX..(lastMusicCardX + lastMusicCardW) &&
                my in lastMusicCardY..(lastMusicCardY + lastMusicCardH)
            ) {
                musicCardDragging = true
                musicCardDragOffX = mx - lastMusicCardX
                musicCardDragOffY = my - lastMusicCardY
            }
        } else if (event.isReleased) {
            musicCardDragging = false
        }
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        val ent = event.entity
        if (ent is LivingEntity && ent != mc.player && ent.shouldBeAttacked()) {
            if (currentTarget !== ent) {
                targetPrevHp = ent.health + ent.absorptionAmount
            }
            currentTarget = ent
            lastTargetMs = System.currentTimeMillis()
            targetSloshEnergy = min(1.0f, targetSloshEnergy + 0.65f)
            targetHurtShake = 1.0f
        }
    }

    @Suppress("unused")
    private val blockCountHandler = handler<BlockCountChangeEvent> { event ->
        scaffoldBlock = event.nextBlock
        scaffoldEventCount = event.count
    }

    @Suppress("unused")
    private val notificationHandler = handler<NotificationEvent> { event ->
        if (!running || !NotificationsGroup.enabled) return@handler
        val now = System.currentTimeMillis()
        val isToggle = event.severity == NotificationEvent.Severity.ENABLED ||
            event.severity == NotificationEvent.Severity.DISABLED
        val cleanTitle = if (isToggle && event.message.isNotBlank()) event.message else event.title
        val cleanSubtitle = when (event.severity) {
            NotificationEvent.Severity.ENABLED -> UiLocalization.text("Enabled", "已开启")
            NotificationEvent.Severity.DISABLED -> UiLocalization.text("Disabled", "已关闭")
            else -> event.message
        }

        if (isToggle) {
            if (NotificationsGroup.toggleSound) {
                net.ccbluex.liquidbounce.features.module.modules.render.notifications.NotificationToggleSound
                    .playForEvent(event, NotificationsGroup.toggleSoundVolume)
            }
            val existing = notifications.find {
                (it.severity == NotificationEvent.Severity.ENABLED || it.severity == NotificationEvent.Severity.DISABLED) &&
                    it.title.equals(cleanTitle, ignoreCase = true)
            }
            if (existing != null) {
                existing.subtitle = cleanSubtitle
                existing.severity = event.severity
                existing.createdMs = now
                notifications.remove(existing)
                notifications.add(0, existing)
                return@handler
            }
        }

        notifications.add(
            0,
            PharosNotification(
                title = cleanTitle,
                subtitle = cleanSubtitle,
                severity = event.severity,
                createdMs = now,
            )
        )
        while (notifications.size > 7) {
            notifications.removeAt(notifications.lastIndex)
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val player = mc.player ?: return@handler
        if (!lastPlayerX.isNaN() && !lastPlayerZ.isNaN()) {
            val dist = hypot(player.x - lastPlayerX, player.z - lastPlayerZ).toFloat()
            val instantBps = (dist * 20f).coerceIn(0f, 30f)
            smoothedBps += (instantBps - smoothedBps) * 0.25f
        }
        lastPlayerX = player.x
        lastPlayerZ = player.z
    }

    @Suppress("unused")
    private val overlayRenderHandler = handler<OverlayRenderEvent> { event ->
        if (!running) return@handler
        if (mc.gui.overlay() != null || mc.gui.hud.isHidden) return@handler
        val screen = mc.gui.screen()
        if (screen is DisconnectedScreen || screen is LevelLoadingScreen) return@handler

        renderAll(event.context, event.tickDelta)
    }

    private inline fun withCardScale(
        ctx: GuiGraphicsExtractor,
        anchorX: Float,
        anchorY: Float,
        scale: Float,
        block: () -> Unit,
    ) {
        val s = scale.coerceIn(0.5f, 2.5f)
        if (abs(s - 1f) < 0.001f) {
            block()
            return
        }
        val prevScale = UiDraw.currentCanvasScale
        UiDraw.currentCanvasScale = prevScale * s
        ctx.pose().pushMatrix()
        ctx.pose().translate(anchorX, anchorY)
        ctx.pose().scale(s, s)
        ctx.pose().translate(-anchorX, -anchorY)
        try {
            block()
        } finally {
            ctx.pose().popMatrix()
            UiDraw.currentCanvasScale = prevScale
        }
    }

    private fun renderAll(ctx: GuiGraphicsExtractor, tickDelta: Float) {
        val dt = dtTracker.nextDeltaSeconds()
        timeSec += dt
        frameCounter++

        val guiW = mc.window.guiScaledWidth.toFloat()
        val guiH = mc.window.guiScaledHeight.toFloat()
        val hudW = guiW * HudComponentManager.WEB_HUD_BASE_SCALE
        val hudH = guiH * HudComponentManager.WEB_HUD_BASE_SCALE
        val cssToGui = 1f / HudComponentManager.WEB_HUD_BASE_SCALE // 0.5f

        val activePreset = preset
        PharosHudSurface.beginFrame(glassBlur)

        val prevScale = UiDraw.currentCanvasScale
        UiDraw.currentCanvasScale = prevScale * cssToGui
        ctx.pose().pushMatrix()
        ctx.pose().scale(cssToGui, cssToGui)

        try {
            // Each component resolves its own Style override or falls back to the global Preset,
            // and applies its own independent per-card scale around its natural anchor.
            if (isNametagsActive()) {
                renderFrostNametags(ctx, resolveStyle(NametagsGroup.style, activePreset), hudW, hudH, tickDelta)
            }
            if (WatermarkGroup.enabled) {
                withCardScale(ctx, WatermarkGroup.offsetX, WatermarkGroup.offsetY, WatermarkGroup.scale) {
                    renderWatermark(ctx, resolveStyle(WatermarkGroup.style, activePreset))
                }
            }
            if (ArrayListGroup.enabled) {
                withCardScale(ctx, hudW - ArrayListGroup.offsetX, ArrayListGroup.offsetY, ArrayListGroup.scale) {
                    renderArrayList(ctx, resolveStyle(ArrayListGroup.style, activePreset), hudW, dt)
                }
            } else {
                lastArrayListBottomY = 24f
            }
            if (ScoreboardGroup.enabled) {
                renderScoreboard(ctx, resolveStyle(ScoreboardGroup.style, activePreset), hudW, hudH, dt)
            }
            if (PotionsGroup.enabled) {
                withCardScale(ctx, PotionsGroup.offsetX, PotionsGroup.offsetY, PotionsGroup.scale) {
                    renderPotions(ctx, resolveStyle(PotionsGroup.style, activePreset), dt)
                }
            }
            if (MusicCardGroup.enabled) {
                renderMusicCard(ctx, resolveStyle(MusicCardGroup.style, activePreset), hudW, hudH, dt)
            }
            val hotbarStyle = resolveStyle(HotbarGroup.style, activePreset)
            if (HotbarGroup.enabled && (hotbarStyle != Preset.DARK_GLASS || HotbarGroup.style == ComponentStyle.DARK_GLASS)) {
                withCardScale(ctx, hudW * 0.5f, hudH - HotbarGroup.offsetY, HotbarGroup.scale) {
                    renderFrostHotbar(ctx, hotbarStyle, hudW, hudH, dt)
                }
            }
            if (ArmorDockGroup.enabled) {
                withCardScale(ctx, hudW * 0.5f, hudH - ArmorDockGroup.offsetY, ArmorDockGroup.scale) {
                    renderArmorDock(ctx, resolveStyle(ArmorDockGroup.style, activePreset), hudW, hudH)
                }
            }
            if (BlocksGroup.enabled) {
                withCardScale(ctx, hudW * 0.5f, hudH - BlocksGroup.offsetY, BlocksGroup.scale) {
                    renderBlocksCounter(ctx, resolveStyle(BlocksGroup.style, activePreset), hudW, hudH, dt)
                }
            }
            if (TargetHudGroup.enabled) {
                renderTargetHud(ctx, resolveStyle(TargetHudGroup.style, activePreset), hudW, hudH, tickDelta, dt)
            }
            if (NotificationsGroup.enabled) {
                withCardScale(ctx, hudW - NotificationsGroup.offsetX, hudH - NotificationsGroup.offsetY, NotificationsGroup.scale) {
                    renderNotifications(ctx, resolveStyle(NotificationsGroup.style, activePreset), hudW, hudH, dt)
                }
            }
        } finally {
            ctx.pose().popMatrix()
            UiDraw.currentCanvasScale = prevScale
            PharosHudSurface.endFrame()
        }
    }

    // =========================================================================
    // 1. WATERMARK (`Pharos | 169 fps | 37 ms`)
    // =========================================================================
    private fun renderWatermark(ctx: GuiGraphicsExtractor, style: Preset) {
        val fontSize = 20f
        val statSize = 17.5f
        val padX = 16f
        val iconSize = 22f
        val gap = 10f

        val brandStr = WatermarkGroup.brand.ifBlank { "Pharos" }
        if (brandStr != wmCachedBrand) {
            wmCachedBrand = brandStr
            wmCachedBrandW = UiDraw.measureText(brandStr, fontSize, UiFontWeight.SEMIBOLD)
        }
        val brandW = wmCachedBrandW

        if (wmCachedSepW < 0f) {
            wmCachedSepW = UiDraw.measureText("  |  ", statSize, UiFontWeight.REGULAR)
        }
        val sepW = wmCachedSepW

        val fpsText = if (WatermarkGroup.showFps) {
            val fps = mc.fps
            if (fps != wmCachedFps) {
                wmCachedFps = fps
                wmCachedFpsText = "$fps fps"
                wmCachedFpsW = UiDraw.measureText(wmCachedFpsText, statSize, UiFontWeight.MEDIUM)
            }
            wmCachedFpsText
        } else {
            null
        }
        val pingText = if (WatermarkGroup.showPing) {
            val pingMs = mc.player?.let { p -> mc.connection?.getPlayerInfo(p.uuid)?.latency ?: 0 } ?: 0
            if (pingMs != wmCachedPing) {
                wmCachedPing = pingMs
                wmCachedPingText = "$pingMs ms"
                wmCachedPingW = UiDraw.measureText(wmCachedPingText, statSize, UiFontWeight.MEDIUM)
            }
            wmCachedPingText
        } else {
            null
        }

        var contentW = iconSize + gap + brandW
        if (fpsText != null) contentW += sepW + wmCachedFpsW
        if (pingText != null) contentW += sepW + wmCachedPingW

        val pillW = padX * 2f + contentW
        val pillH = 44f
        val x = WatermarkGroup.offsetX
        val y = WatermarkGroup.offsetY
        val radius = 15f

        when (style) {
            Preset.LIQUID_GLASS -> {
                PharosHudSurface.drawLiquidGlassWaveCard(
                    ctx, x, y, pillW, pillH, radius,
                    fillRatio = 1.0f,
                    sloshAmp = liquidFlowStrength,
                    wavePhase01 = currentLiquidPhase(0.85f),
                    tintRgb = 0x1A2638,
                    opacity = 0.94f,
                    shadowSpread = 8f,
                )
            }
            Preset.DARK_GLASS -> {
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, x, y, pillW, pillH, radius,
                    opacity = 0.90f,
                    frostStrength = 0.72f,
                    rimStrength = 0.65f,
                    shadowSpread = 9f,
                )
            }
            Preset.FROST_GLASS -> {
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, x, y, pillW, pillH, radius = 14f,
                    opacity = 0.62f,
                    frostStrength = 0.56f,
                    rimStrength = 0.42f,
                    shadowSpread = 8f,
                )
            }
        }

        // Use Pharos ClickGUI's top-left prism logo (`logo_prism.png`) tinted to match the active card style.
        val logoTint = when (style) {
            Preset.FROST_GLASS -> 0xE8D8EEFF.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
        UiDraw.drawTextureRect(
            ctx,
            CentricTheme.ICON_LOGO_PRISM,
            x + padX,
            y + (pillH - iconSize) * 0.5f,
            iconSize,
            iconSize,
            logoTint,
        )

        var curX = x + padX + iconSize + gap
        val brandLh = UiDraw.lineHeight(fontSize, UiFontWeight.SEMIBOLD)
        val statLh = UiDraw.lineHeight(statSize, UiFontWeight.MEDIUM)

        UiDraw.drawText(
            ctx, brandStr, curX, y + (pillH - brandLh) * 0.5f - 0.5f,
            fontSize, 0xFFFFFFFF.toInt(), UiFontWeight.SEMIBOLD, shadow = style == Preset.LIQUID_GLASS,
        )
        curX += brandW

        val sepCol = if (style == Preset.LIQUID_GLASS) 0x88FFFFFF.toInt() else 0x66B8C2D4
        val statCol = if (style == Preset.LIQUID_GLASS) 0xE8F4FAFF.toInt() else 0xD8C6CEDD.toInt()

        if (fpsText != null) {
            curX += UiDraw.drawText(ctx, "  |  ", curX, y + (pillH - statLh) * 0.5f, statSize, sepCol, UiFontWeight.REGULAR)
            curX += UiDraw.drawText(ctx, fpsText, curX, y + (pillH - statLh) * 0.5f, statSize, statCol, UiFontWeight.MEDIUM)
        }
        if (pingText != null) {
            curX += UiDraw.drawText(ctx, "  |  ", curX, y + (pillH - statLh) * 0.5f, statSize, sepCol, UiFontWeight.REGULAR)
            UiDraw.drawText(ctx, pingText, curX, y + (pillH - statLh) * 0.5f, statSize, statCol, UiFontWeight.MEDIUM)
        }
    }

    // =========================================================================
    // 2. ARRAYLIST (Stepped Liquid-Glass / Crisp Dark-Glass + White Right Bar)
    // =========================================================================
    private fun renderArrayList(ctx: GuiGraphicsExtractor, style: Preset, hudW: Float, dt: Float) {
        val isLiquid = style == Preset.LIQUID_GLASS
        val isFrost = style == Preset.FROST_GLASS
        val fontSize = when {
            isFrost -> 16.5f
            isLiquid -> 17.5f
            else -> 18.5f
        }
        val rowH = when {
            isFrost -> 22f
            isLiquid -> 23.5f
            else -> 29f
        }
        val padLeft = if (isLiquid || isFrost) 8f else 11f
        val padRight = if (isLiquid || isFrost) 9f else 13f
        val (nameWeight, tagWeight) = when (style) {
            Preset.LIQUID_GLASS -> UiFontWeight.SEMIBOLD to UiFontWeight.MEDIUM
            Preset.DARK_GLASS -> UiFontWeight.BOLD to UiFontWeight.MEDIUM
            Preset.FROST_GLASS -> UiFontWeight.MEDIUM to UiFontWeight.REGULAR
        }
        val showTags = ArrayListGroup.showTags
        val hideRender = ArrayListGroup.hideRender
        val chinese = UiLocalization.isChinese

        for (entry in arrayEntries.values) {
            entry.active = false
        }

        for (m in ModuleManager) {
            if (!m.enabled || m.hidden) continue
            if (hideRender && m.category == ModuleCategories.RENDER) continue
            val entry = arrayEntries.getOrPut(m) { ArrayListEntry(m) }
            entry.active = true
            val fontOrLangChanged = entry.cachedFontSize != fontSize || entry.cachedChinese != chinese
            val rawTag = if (showTags) m.tag else null
            // Rebuild the formatted strings only when the font, language or tag actually changes.
            if (fontOrLangChanged) {
                entry.nameStr = UiLocalization.moduleName(m.name)
                entry.cachedFontSize = fontSize
                entry.cachedChinese = chinese
                entry.rawTag = rawTag
                val formattedTag = rawTag?.takeIf { it.isNotBlank() }?.let {
                    if (chinese) UiLocalization.displayName(it) else it
                }
                entry.tagStr = if (!formattedTag.isNullOrEmpty()) " $formattedTag" else ""
            } else if (entry.rawTag != rawTag) {
                entry.rawTag = rawTag
                val formattedTag = rawTag?.takeIf { it.isNotBlank() }?.let {
                    if (chinese) UiLocalization.displayName(it) else it
                }
                entry.tagStr = if (!formattedTag.isNullOrEmpty()) " $formattedTag" else ""
            }
            // Always re-measure widths every frame. UiDraw's width cache flushes once per second
            // so glyphs that were still rasterising (fallback advance) get re-measured, and the
            // measurement weight MUST match the weight actually drawn for the current preset.
            // Caching a stale or wrong-weight width keeps the row card out of sync with the text,
            // which is what caused the visible ArrayList misalignment.
            entry.nameW = UiDraw.measureText(entry.nameStr, fontSize, nameWeight)
            entry.tagW = if (entry.tagStr.isNotEmpty()) UiDraw.measureText(entry.tagStr, fontSize, tagWeight) else 0f
            entry.totalW = entry.nameW + entry.tagW
        }

        visibleArrayRows.clear()
        val iter = arrayEntries.values.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            val targetSlide = if (e.active) 1f else 0f
            e.slide = UiAnimation.expLerp(e.slide, targetSlide, 14f, dt)
            if (!e.active && e.slide < 0.015f) {
                iter.remove()
                continue
            }
            visibleArrayRows.add(e)
        }

        visibleArrayRows.sortWith(arrayRowWidthDescComparator)

        val rightEdge = hudW - ArrayListGroup.offsetX
        val startY = ArrayListGroup.offsetY
        val lh = UiDraw.lineHeight(fontSize, nameWeight)

        var activeIndex = 0
        for (i in visibleArrayRows.indices) {
            val e = visibleArrayRows[i]
            val targetY = startY + activeIndex * rowH
            if (e.active) activeIndex++
            e.animY = if (e.animY.isNaN()) targetY else UiAnimation.expLerp(e.animY, targetY, 15f, dt)

            val alpha = e.slide.coerceIn(0f, 1f)
            val rowW = padLeft + e.totalW + padRight
            val slideOffset = (1f - alpha) * (rowW + 24f)
            val rx = rightEdge - rowW + slideOffset
            val ry = e.animY

            when (style) {
                Preset.LIQUID_GLASS -> {
                    // Seamless borderless dynamic flowing liquid-glass ArrayList rows
                    PharosHudSurface.drawLiquidArrayRow(
                        ctx, rx, ry, rowW, rowH + 0.5f,
                        tintRgb = 0x182436,
                        opacity = 0.86f * alpha,
                        frostTintStrength = 0.82f,
                        rightSheenStrength = liquidFlowStrength.coerceAtLeast(0.45f),
                        wavePhase01 = currentLiquidPhase(0.95f),
                    )

                    val waveMix = 0.5f + 0.5f * sin(timeSec * 1.9f - i * 0.36f)
                    val nameCol = lerpRgb(0xFFA6C8F2.toInt(), 0xFF6688B4.toInt(), waveMix, alpha)
                    val tagCol = ARGB.color((alpha * 246f).toInt(), 240, 245, 252)
                    val ty = ry + (rowH - lh) * 0.5f
                    UiDraw.drawText(ctx, e.nameStr, rx + padLeft, ty, fontSize, nameCol, nameWeight, shadow = true)
                    if (e.tagStr.isNotEmpty()) {
                        UiDraw.drawText(ctx, e.tagStr, rx + padLeft + e.nameW, ty, fontSize, tagCol, tagWeight, shadow = true)
                    }
                }
                Preset.DARK_GLASS -> {
                    PharosHudSurface.drawDarkFrostedCard(
                        ctx, rx, ry, rowW, rowH + 0.5f,
                        radius = 4f,
                        opacity = 0.72f * alpha,
                        frostStrength = 0.76f,
                        rimStrength = 0.12f,
                        shadowSpread = 3f,
                    )
                    // Crisp glowing 2.5px pure-white continuous vertical right edge bar (exact p2_arraylist.png!)
                    val barGlow = ARGB.color((alpha * 62f).toInt(), 255, 255, 255)
                    val barCore = ARGB.color((alpha * 255f).toInt(), 255, 255, 255)
                    UiDraw.fillBox(ctx, rx + rowW - 5.5f, ry, 6.0f, rowH + 0.5f, barGlow)
                    UiDraw.fillBox(ctx, rx + rowW - 2.5f, ry, 2.5f, rowH + 0.5f, barCore)

                    val nameCol = ARGB.color((alpha * 255f).toInt(), 255, 255, 255)
                    val tagCol = ARGB.color((alpha * 235f).toInt(), 176, 182, 194)
                    val ty = ry + (rowH - lh) * 0.5f
                    UiDraw.drawText(ctx, e.nameStr, rx + padLeft, ty, fontSize, nameCol, nameWeight, shadow = true)
                    if (e.tagStr.isNotEmpty()) {
                        UiDraw.drawText(ctx, e.tagStr, rx + padLeft + e.nameW, ty, fontSize, tagCol, tagWeight, shadow = true)
                    }
                }
                Preset.FROST_GLASS -> {
                    // Exact video3.mp4 (`hud_arraylist_t27.png`): clean translucent dark-frosted stepped glass
                    // with NO right accent bar, crisp pure-white module name + muted cool-grey mode tag!
                    PharosHudSurface.drawLiquidArrayRow(
                        ctx, rx, ry, rowW, rowH + 0.5f,
                        tintRgb = 0x1E232C,
                        opacity = 0.58f * alpha,
                        frostTintStrength = 0.56f,
                        rightSheenStrength = 0.0f,
                    )

                    val nameCol = ARGB.color((alpha * 252f).toInt(), 248, 251, 255)
                    val tagCol = ARGB.color((alpha * 212f).toInt(), 188, 196, 208)
                    val ty = ry + (rowH - lh) * 0.5f
                    UiDraw.drawText(ctx, e.nameStr, rx + padLeft, ty, fontSize, nameCol, nameWeight, shadow = true)
                    if (e.tagStr.isNotEmpty()) {
                        UiDraw.drawText(ctx, e.tagStr, rx + padLeft + e.nameW, ty, fontSize, tagCol, tagWeight, shadow = true)
                    }
                }
            }
        }

        lastArrayListBottomY = startY + activeIndex * rowH * ArrayListGroup.scale.coerceIn(0.5f, 2.5f)
    }

    // =========================================================================
    // 3. TARGETHUD (Signature Liquid-Glass Wave / Dark Glass / Frost Glass)
    // =========================================================================
    private fun resolveActiveTarget(): LivingEntity? {
        val now = System.currentTimeMillis()
        val auraTarget = if (ModuleKillAura.running) ModuleKillAura.targetTracker.target else null
        if (auraTarget != null && auraTarget.isAlive) {
            if (currentTarget !== auraTarget) {
                targetPrevHp = auraTarget.health + auraTarget.absorptionAmount
            }
            currentTarget = auraTarget
            lastTargetMs = now
            return auraTarget
        }
        val cached = currentTarget
        if (cached != null && cached.isAlive && now - lastTargetMs <= 2000L) {
            return cached
        }
        if (TargetHudGroup.previewWhenIdle) {
            return mc.player
        }
        return null
    }

    private fun renderTargetHud(
        ctx: GuiGraphicsExtractor,
        style: Preset,
        hudW: Float,
        hudH: Float,
        tickDelta: Float,
        dt: Float,
    ) {
        val target = resolveActiveTarget()
        val showTarget = target != null
        targetPopAnim = UiAnimation.expLerp(targetPopAnim, if (showTarget) 1f else 0f, if (showTarget) 14f else 11f, dt)
        targetSloshEnergy = UiAnimation.expLerp(targetSloshEnergy, 0f, 3.4f, dt)
        targetHurtShake = UiAnimation.expLerp(targetHurtShake, 0f, 11f, dt)

        val entity = target ?: currentTarget ?: return
        if (targetPopAnim <= 0.015f) return

        val hp = entity.health.coerceAtLeast(0f)
        val absorption = entity.absorptionAmount.coerceAtLeast(0f)
        val totalHp = hp + absorption
        val maxHp = max(1f, entity.maxHealth + absorption)
        val hpRatio = (totalHp / maxHp).coerceIn(0f, 1f)

        if (targetPrevHp >= 0f && totalHp < targetPrevHp - 0.1f) {
            targetSloshEnergy = min(1.0f, targetSloshEnergy + 0.72f)
            targetHurtShake = 1.0f
        }
        targetPrevHp = totalHp

        targetHpAnim = UiAnimation.expLerp(targetHpAnim, hpRatio, 9.5f, dt)
        val activeSlosh = (0.24f + targetSloshEnergy * 0.76f + abs(hpRatio - targetHpAnim) * 2.2f).coerceIn(0.18f, 1.0f)

        val name = entity.name.string
        val hpText = formatOneDecimal(totalHp)
        val distMeters = mc.player?.let { p ->
            if (entity === p) 0.0f else p.distanceTo(entity)
        } ?: 0f
        val distText = "${formatOneDecimal(distMeters)} m"

        // Compute dimensions per preset
        val cardW: Float
        val cardH: Float
        when (style) {
            Preset.FROST_GLASS -> {
                val nameW = UiDraw.measureText(name, 19.5f, UiFontWeight.SEMIBOLD)
                val hpW = UiDraw.measureText(hpText, 18f, UiFontWeight.SEMIBOLD)
                cardW = max(246f, 16f + 46f + 14f + nameW + 22f + hpW + 18f)
                cardH = 70f
            }
            else -> {
                val nameW = UiDraw.measureText(name, 23f, UiFontWeight.SEMIBOLD)
                val subW = UiDraw.measureText("$hpText HP  ·  $distText", 16.5f, UiFontWeight.MEDIUM)
                cardW = max(238f, 18f + 56f + 16f + max(nameW, subW) + 24f)
                cardH = 88f
            }
        }

        // Compute position (FollowTarget 3D->2D projection beside target OR anchored offset)
        var destX = hudW * 0.5f + TargetHudGroup.offsetX
        var destY = hudH * 0.5f - cardH * 0.5f + TargetHudGroup.offsetY

        if (TargetHudGroup.followTarget && entity !== mc.player) {
            val ex = Mth.lerp(tickDelta.toDouble(), entity.xo, entity.x)
            val ey = Mth.lerp(tickDelta.toDouble(), entity.yo, entity.y) + entity.bbHeight * 0.56
            val ez = Mth.lerp(tickDelta.toDouble(), entity.zo, entity.z)
            val projected = WorldToScreen.calculateScreenPos(Vec3(ex, ey, ez))
            if (projected != null) {
                val sx = projected.x * HudComponentManager.WEB_HUD_BASE_SCALE + 42f
                val sy = projected.y * HudComponentManager.WEB_HUD_BASE_SCALE - cardH * 0.5f
                destX = sx.coerceIn(24f, hudW - cardW - 24f)
                destY = sy.coerceIn(24f, hudH - cardH - 24f)
            }
        }

        if (targetScreenX.isNaN()) {
            targetScreenX = destX
            targetScreenY = destY
        } else {
            targetScreenX = UiAnimation.expLerp(targetScreenX, destX, 16f, dt)
            targetScreenY = UiAnimation.expLerp(targetScreenY, destY, 16f, dt)
        }

        val alpha = targetPopAnim.coerceIn(0f, 1f)
        val cardScale = TargetHudGroup.scale.coerceIn(0.5f, 2.5f)
        val scalePop = (0.86f + 0.14f * alpha) * cardScale
        val cx = targetScreenX + cardW * 0.5f
        val cy = targetScreenY + cardH * 0.5f

        val prevTargetScale = UiDraw.currentCanvasScale
        UiDraw.currentCanvasScale = prevTargetScale * cardScale
        ctx.pose().pushMatrix()
        ctx.pose().translate(cx, cy)
        ctx.pose().scale(scalePop, scalePop)
        ctx.pose().translate(-cardW * 0.5f, -cardH * 0.5f)

        val skinTex = when (entity) {
            is AbstractClientPlayer -> entity.skin.body().texturePath()
            is Player -> DefaultPlayerSkin.get(entity.uuid).body().texturePath()
            else -> DefaultPlayerSkin.getDefaultTexture()
        }
        val hurtFactor = max((entity.hurtTime / 10f).coerceIn(0f, 1f), targetHurtShake * 0.45f)
        val shakeX = sin(timeSec * 52f) * targetHurtShake * 3.2f
        val faceTint = ARGB.color(
            (alpha * 255f).toInt(),
            255,
            (255f * (1f - 0.42f * hurtFactor)).toInt(),
            (255f * (1f - 0.42f * hurtFactor)).toInt(),
        )

        when (style) {
            Preset.LIQUID_GLASS -> {
                val radius = 22f
                PharosHudSurface.drawLiquidGlassWaveCard(
                    ctx, 0f, 0f, cardW, cardH, radius,
                    fillRatio = targetHpAnim,
                    sloshAmp = max(activeSlosh, liquidFlowStrength),
                    wavePhase01 = currentLiquidPhase(1.0f),
                    tintRgb = 0x162436,
                    opacity = alpha,
                    shadowSpread = 11f,
                )

                // Rounded-square player head avatar on left (`56x56`, radius `12px`)
                val avatarSz = 56f
                val ax = 16f + shakeX
                val ay = (cardH - avatarSz) * 0.5f
                drawPlayerFace(ctx, skinTex, ax, ay, avatarSz, 12f, faceTint)

                val tx = 16f + avatarSz + 16f
                val nameCol = ARGB.color((alpha * 255f).toInt(), 255, 255, 255)
                val hpCol = ARGB.color((alpha * 255f).toInt(), 250, 253, 255)
                val metaCol = ARGB.color((alpha * 200f).toInt(), 210, 222, 238)

                UiDraw.drawText(ctx, name, tx, 17f, 23f, nameCol, UiFontWeight.SEMIBOLD, shadow = true)
                var sx = tx
                sx += UiDraw.drawText(ctx, hpText, sx, 49f, 17.5f, hpCol, UiFontWeight.SEMIBOLD, shadow = true)
                sx += UiDraw.drawText(ctx, " HP  ·  ", sx, 50.5f, 15.5f, metaCol, UiFontWeight.REGULAR, shadow = true)
                UiDraw.drawText(ctx, distText, sx, 50f, 16.5f, hpCol, UiFontWeight.MEDIUM, shadow = true)
            }
            Preset.DARK_GLASS -> {
                val radius = 22f
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, 0f, 0f, cardW, cardH, radius,
                    opacity = 0.92f * alpha,
                    frostStrength = 0.70f,
                    rimStrength = 0.72f,
                    shadowSpread = 11f,
                )
                // Smooth dark-glass inner HP progress fill along bottom edge
                val barX = 16f
                val barW = cardW - 32f
                val barY = cardH - 11f
                UiDraw.fillBox(ctx, barX, barY, barW, 3.6f, ARGB.color((alpha * 48f).toInt(), 255, 255, 255), radius = 1.8f)
                UiDraw.fillBox(ctx, barX, barY, barW * targetHpAnim, 3.6f, ARGB.color((alpha * 235f).toInt(), 245, 249, 255), radius = 1.8f)

                // Traveling glowing white corner highlight arc
                PharosHudSurface.drawTravelingCornerArc(
                    ctx, 0f, 0f, cardW, cardH, radius,
                    angle01 = (timeSec * 0.22f) % 1f,
                    arcSpan01 = 0.20f,
                    strokeWidth01 = 0.34f,
                    argb = ARGB.color((alpha * 230f).toInt(), 255, 255, 255),
                )

                val avatarSz = 52f
                val ax = 16f + shakeX
                val ay = 14f
                drawPlayerFace(ctx, skinTex, ax, ay, avatarSz, 11f, faceTint)

                val tx = 16f + avatarSz + 15f
                val nameCol = ARGB.color((alpha * 255f).toInt(), 255, 255, 255)
                val metaCol = ARGB.color((alpha * 190f).toInt(), 190, 198, 214)

                UiDraw.drawText(ctx, name, tx, 15f, 22f, nameCol, UiFontWeight.SEMIBOLD)
                var sx = tx
                sx += UiDraw.drawText(ctx, hpText, sx, 44f, 17f, nameCol, UiFontWeight.SEMIBOLD)
                sx += UiDraw.drawText(ctx, " HP  ·  ", sx, 45.5f, 15f, metaCol, UiFontWeight.REGULAR)
                UiDraw.drawText(ctx, distText, sx, 45f, 16f, nameCol, UiFontWeight.MEDIUM)
            }
            Preset.FROST_GLASS -> {
                // Exact video3.mp4 (`targethud_top_t232.png` & `targethud_mid_t232.png`):
                // Compact translucent frosted glass pill, rounded player avatar with crisp white rim,
                // bold white target name + right-aligned numeric HP (`19.0`), glowing pure-white HP bar!
                val radius = 16f
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, 0f, 0f, cardW, cardH, radius,
                    opacity = 0.68f * alpha,
                    frostStrength = 0.54f,
                    rimStrength = 0.45f,
                    shadowSpread = 10f,
                )

                val avatarSz = 46f
                val ax = 14f + shakeX
                val ay = (cardH - avatarSz) * 0.5f
                UiDraw.fillBox(
                    ctx, ax - 1.2f, ay - 1.2f, avatarSz + 2.4f, avatarSz + 2.4f,
                    ARGB.color((alpha * 135f).toInt(), 255, 255, 255), radius = 11f,
                )
                drawPlayerFace(ctx, skinTex, ax, ay, avatarSz, 10f, faceTint)

                val tx = 14f + avatarSz + 14f
                val rightPad = 16f
                val nameCol = ARGB.color((alpha * 255f).toInt(), 252, 254, 255)
                val hpCol = ARGB.color((alpha * 240f).toInt(), 236, 242, 252)

                UiDraw.drawText(ctx, name, tx, 13f, 19.5f, nameCol, UiFontWeight.SEMIBOLD, shadow = true)
                val hpW = UiDraw.measureText(hpText, 18f, UiFontWeight.SEMIBOLD)
                UiDraw.drawText(ctx, hpText, cardW - rightPad - hpW, 14f, 18f, hpCol, UiFontWeight.SEMIBOLD, shadow = true)

                // Luminous pure-white/silver glowing HP bar
                val barW = cardW - tx - rightPad
                val barH = 6.5f
                val barY = cardH - 22f
                UiDraw.fillBox(ctx, tx, barY, barW, barH, ARGB.color((alpha * 58f).toInt(), 18, 22, 30), radius = 3.2f)
                val fillW = (barW * targetHpAnim).coerceAtLeast(if (targetHpAnim > 0.01f) 6f else 0f)
                if (fillW > 0f) {
                    UiDraw.fillBox(ctx, tx - 1f, barY - 1.5f, fillW + 2f, barH + 3f, ARGB.color((alpha * 68f).toInt(), 215, 232, 255), radius = 4.5f)
                    UiDraw.fillBox(ctx, tx, barY, fillW, barH, ARGB.color((alpha * 250f).toInt(), 250, 253, 255), radius = 3.2f)
                }
            }
        }

        ctx.pose().popMatrix()
        UiDraw.currentCanvasScale = prevTargetScale
    }

    private fun drawPlayerFace(
        ctx: GuiGraphicsExtractor,
        skinTex: net.minecraft.resources.Identifier,
        x: Float,
        y: Float,
        size: Float,
        radius: Float,
        tint: Int,
    ) {
        UiDraw.drawRoundedTexture(
            ctx, skinTex, x, y, size, size, radius,
            u0 = 8f / 64f, v0 = 8f / 64f, u1 = 16f / 64f, v1 = 16f / 64f, argb = tint,
        )
        UiDraw.drawRoundedTexture(
            ctx, skinTex, x, y, size, size, radius,
            u0 = 40f / 64f, v0 = 8f / 64f, u1 = 48f / 64f, v1 = 16f / 64f, argb = tint,
        )
    }

    // =========================================================================
    // 4. SCAFFOLD / BLOCKS COUNTER (Liquid Wave / Flowing Sine-Wave + Corner Arc)
    // =========================================================================
    private fun countInventoryBlocks(): Pair<Int, ItemStack?> {
        val player = mc.player ?: return 0 to null
        var total = 0
        var firstStack: ItemStack? = null
        val held = player.mainHandItem
        if (!held.isEmpty && held.item is BlockItem) {
            firstStack = held
        }
        val inv = player.inventory
        val items = inv.nonEquipmentItems
        for (i in 0 until items.size) {
            val st = items[i]
            if (!st.isEmpty && st.item is BlockItem) {
                total += st.count
                if (firstStack == null) firstStack = st
            }
        }
        return total to firstStack
    }

    private fun renderBlocksCounter(
        ctx: GuiGraphicsExtractor,
        style: Preset,
        hudW: Float,
        hudH: Float,
        dt: Float,
    ) {
        val player = mc.player ?: return
        val scaffoldOn = ModuleScaffold.running
        val holdingBlock = !player.mainHandItem.isEmpty && player.mainHandItem.item is BlockItem
        val shouldShow = BlocksGroup.alwaysShow || scaffoldOn || (BlocksGroup.showWhenHoldingBlock && holdingBlock)

        blocksPopAnim = UiAnimation.expLerp(blocksPopAnim, if (shouldShow) 1f else 0f, if (shouldShow) 14f else 10f, dt)
        blocksSloshEnergy = UiAnimation.expLerp(blocksSloshEnergy, 0f, 3.6f, dt)
        if (blocksPopAnim <= 0.015f) return

        val (invBlocks, invStack) = countInventoryBlocks()
        val count = if (scaffoldOn && scaffoldEventCount != null) scaffoldEventCount!! else invBlocks
        val iconStack = (if (scaffoldOn) scaffoldBlock?.asItem()?.defaultInstance?.takeIf { !it.isEmpty } else null) ?: invStack

        if (prevBlockCount >= 0 && count != prevBlockCount) {
            blocksSloshEnergy = min(1f, blocksSloshEnergy + 0.55f)
        }
        prevBlockCount = count

        val refMax = max(1, BlocksGroup.maxStackRef)
        val pctRatio = (count.toFloat() / refMax.toFloat()).coerceIn(0f, 1f)
        blocksFillAnim = UiAnimation.expLerp(blocksFillAnim, pctRatio, 10f, dt)
        val pctInt = (blocksFillAnim * 100f).toInt().coerceIn(0, 100)
        val bpsStr = "${formatOneDecimal(smoothedBps)} BPS"

        val alpha = blocksPopAnim.coerceIn(0f, 1f)
        val scalePop = 0.88f + 0.12f * alpha

        when (style) {
            Preset.LIQUID_GLASS -> {
                // Exact `p1_bottom_hud.png` (`20 Blocks` / `12.0 BPS · 50%` + block icon + liquid wave meniscus!)
                val cardW = 248f
                val cardH = 74f
                val cx = hudW * 0.5f
                val cy = hudH - BlocksGroup.offsetY - cardH * 0.5f

                ctx.pose().pushMatrix()
                ctx.pose().translate(cx, cy)
                ctx.pose().scale(scalePop, scalePop)
                ctx.pose().translate(-cardW * 0.5f, -cardH * 0.5f)

                PharosHudSurface.drawLiquidGlassWaveCard(
                    ctx, 0f, 0f, cardW, cardH,
                    radius = 18f,
                    fillRatio = blocksFillAnim,
                    sloshAmp = max((0.48f + blocksSloshEnergy * 0.50f).coerceIn(0.48f, 1f), liquidFlowStrength),
                    wavePhase01 = currentLiquidPhase(0.95f),
                    tintRgb = 0x182538,
                    opacity = alpha,
                    shadowSpread = 10f,
                )

                val iconSz = 38f
                if (iconStack != null && !iconStack.isEmpty) {
                    UiDraw.drawItemStackView(ctx, iconStack, 18f, (cardH - iconSz) * 0.5f, sizePx = iconSz, overrideCountText = "")
                }

                val tx = 68f
                val countStr = count.toString()
                val cw = UiDraw.drawText(ctx, countStr, tx, 13f, 24f, ARGB.color((alpha * 255f).toInt(), 255, 255, 255), UiFontWeight.BOLD, shadow = true)
                UiDraw.drawText(ctx, " Blocks", tx + cw, 17f, 18f, ARGB.color((alpha * 225f).toInt(), 228, 236, 248), UiFontWeight.MEDIUM, shadow = true)
                UiDraw.drawText(
                    ctx, "$bpsStr · $pctInt%", tx, 45f, 14.5f,
                    ARGB.color((alpha * 215f).toInt(), 218, 228, 244), UiFontWeight.MEDIUM, shadow = true,
                )

                ctx.pose().popMatrix()
            }
            Preset.DARK_GLASS -> {
                // Exact `f07` & `p2_target_a.png` (`Blocks` / `148`, `0.0 BPS` / `100% remaining`,
                // animated flowing sine-wave `~~~~` + traveling white corner arc!)
                val cardW = 286f
                val cardH = 92f
                val radius = 20f
                val cx = hudW * 0.5f
                val cy = hudH - BlocksGroup.offsetY - cardH * 0.5f

                ctx.pose().pushMatrix()
                ctx.pose().translate(cx, cy)
                ctx.pose().scale(scalePop, scalePop)
                ctx.pose().translate(-cardW * 0.5f, -cardH * 0.5f)

                PharosHudSurface.drawDarkFrostedCard(
                    ctx, 0f, 0f, cardW, cardH, radius,
                    opacity = 0.92f * alpha,
                    frostStrength = 0.74f,
                    rimStrength = 0.55f,
                    shadowSpread = 12f,
                )

                // Traveling luminous white corner arc around rounded perimeter!
                PharosHudSurface.drawTravelingCornerArc(
                    ctx, 0f, 0f, cardW, cardH, radius,
                    angle01 = (timeSec * 0.24f) % 1f,
                    arcSpan01 = 0.19f,
                    strokeWidth01 = 0.36f,
                    argb = ARGB.color((alpha * 245f).toInt(), 255, 255, 255),
                )

                val padX = 20f
                val titleCol = ARGB.color((alpha * 250f).toInt(), 252, 254, 255)
                val subCol = ARGB.color((alpha * 205f).toInt(), 202, 210, 224)

                UiDraw.drawText(ctx, UiLocalization.text("Blocks", "方块"), padX, 14f, 18f, titleCol, UiFontWeight.SEMIBOLD)
                val countStr = count.toString()
                val cw = UiDraw.measureText(countStr, 20f, UiFontWeight.BOLD)
                UiDraw.drawText(ctx, countStr, cardW - padX - cw, 13f, 20f, titleCol, UiFontWeight.BOLD)

                UiDraw.drawText(ctx, bpsStr, padX, 41f, 14.5f, subCol, UiFontWeight.MEDIUM)
                val remStr = "$pctInt% remaining"
                val rw = UiDraw.measureText(remStr, 13.5f, UiFontWeight.REGULAR)
                UiDraw.drawText(ctx, remStr, cardW - padX - rw, 42f, 13.5f, subCol, UiFontWeight.REGULAR)

                // Animated flowing sine-wave progress bar (`~~~~`) with glowing white tip dot
                PharosHudSurface.drawAnimatedSineWaveBar(
                    ctx,
                    x = padX,
                    y = cardH - 17f,
                    w = cardW - padX * 2f,
                    fillRatio = blocksFillAnim,
                    timeSec = timeSec,
                    amplitudePx = 3.0f,
                    alpha = alpha,
                    waveColorRgb = 0xFFFFFF,
                )

                ctx.pose().popMatrix()
            }
            Preset.FROST_GLASS -> {
                // Exact video3.mp4 (`crisp_combat_t55.png` & `crisp_esp_nt_t285.png`):
                // Sleek translucent frosted dark-glass card centered below crosshair:
                // Row 1: "Blocks" + count (`61`)
                // Row 2: "4.3 BPS" + "95% remaining"
                // Row 3: Animated glowing pure-white sine-wave curve (`~~~~`) + crisp white end dot (`•`)!
                val cardW = 286f
                val cardH = 86f
                val radius = 16f
                val cx = hudW * 0.5f
                val cy = hudH - BlocksGroup.offsetY - cardH * 0.5f

                ctx.pose().pushMatrix()
                ctx.pose().translate(cx, cy)
                ctx.pose().scale(scalePop, scalePop)
                ctx.pose().translate(-cardW * 0.5f, -cardH * 0.5f)

                PharosHudSurface.drawDarkFrostedCard(
                    ctx, 0f, 0f, cardW, cardH, radius,
                    opacity = 0.66f * alpha,
                    frostStrength = 0.52f,
                    rimStrength = 0.36f,
                    shadowSpread = 10f,
                )

                val padX = 18f
                val titleCol = ARGB.color((alpha * 255f).toInt(), 252, 254, 255)
                val subCol = ARGB.color((alpha * 220f).toInt(), 218, 224, 234)

                UiDraw.drawText(ctx, UiLocalization.text("Blocks", "方块"), padX, 11f, 17.5f, titleCol, UiFontWeight.SEMIBOLD, shadow = true)
                val countStr = count.toString()
                val cw = UiDraw.measureText(countStr, 18.5f, UiFontWeight.SEMIBOLD)
                UiDraw.drawText(ctx, countStr, cardW - padX - cw, 11f, 18.5f, titleCol, UiFontWeight.SEMIBOLD, shadow = true)

                UiDraw.drawText(ctx, bpsStr, padX, 35f, 14f, subCol, UiFontWeight.MEDIUM, shadow = true)
                val remStr = "$pctInt% remaining"
                val rw = UiDraw.measureText(remStr, 13.5f, UiFontWeight.MEDIUM)
                UiDraw.drawText(ctx, remStr, cardW - padX - rw, 35.5f, 13.5f, subCol, UiFontWeight.MEDIUM, shadow = true)

                val waveW = cardW - padX * 2f - 10f
                val waveY = cardH - 16f
                PharosHudSurface.drawAnimatedSineWaveBar(
                    ctx,
                    x = padX,
                    y = waveY,
                    w = waveW,
                    fillRatio = blocksFillAnim,
                    timeSec = timeSec,
                    amplitudePx = 3.2f,
                    alpha = alpha,
                    waveColorRgb = 0xFFFFFF,
                )
                // Crisp pure-white dot at the right end of the wave track (exact crisp_combat_t55.png!)
                UiDraw.fillBox(
                    ctx, cardW - padX - 4.5f, waveY - 2.2f, 4.5f, 4.5f,
                    ARGB.color((alpha * 245f).toInt(), 255, 255, 255), radius = 2.25f,
                )

                ctx.pose().popMatrix()
            }
        }
    }

    // =========================================================================
    // 5. POTION EFFECTS (Liquid Wave Pill / Dark Glowing Circular Countdown Rings)
    // =========================================================================
    private fun renderPotions(ctx: GuiGraphicsExtractor, style: Preset, dt: Float) {
        val effects = mc.player?.activeEffects?.toList().orEmpty()
        if (effects.isEmpty()) {
            potionAnims.clear()
            return
        }

        val x = PotionsGroup.offsetX
        val baseY = PotionsGroup.offsetY
        val pillH = 54f
        val gap = 10f

        for (idx in effects.indices) {
            val inst = effects[idx]
            val effect = inst.effect.value()
            val key = effect.descriptionId
            val anim = potionAnims.getOrPut(key) {
                PotionAnim(slide = 0f, animY = baseY + idx * (pillH + gap), maxDurationTicks = max(1, inst.duration))
            }
            anim.lastSeenFrame = frameCounter
            if (inst.duration > anim.maxDurationTicks) {
                anim.maxDurationTicks = inst.duration
            }
            anim.slide = UiAnimation.expLerp(anim.slide, 1f, 13f, dt)
            val targetY = baseY + idx * (pillH + gap)
            anim.animY = UiAnimation.expLerp(anim.animY, targetY, 14f, dt)

            val alpha = anim.slide.coerceIn(0f, 1f)
            val slideX = (1f - alpha) * -90f
            val px = x + slideX
            val py = anim.animY

            val rawName = UiLocalization.effectName(effect.displayName.string)
            val label = if (inst.amplifier > 0) "$rawName ${toRoman(inst.amplifier + 1)}" else rawName
            val infinite = inst.isInfiniteDuration || inst.duration < 0
            val durStr = if (infinite) "∞" else formatDuration(inst.duration)
            val progress = if (infinite) 1.0f else (inst.duration.toFloat() / max(1, anim.maxDurationTicks).toFloat()).coerceIn(0f, 1f)
            val effectRgb = effect.color and 0x00FFFFFF

            val nameW = UiDraw.measureText(label, 19f, UiFontWeight.SEMIBOLD)
            val durW = UiDraw.measureText(durStr, 17f, UiFontWeight.MEDIUM)

            when (style) {
                Preset.LIQUID_GLASS -> {
                    val pillW = max(176f, 20f + 26f + 14f + nameW + (if (infinite) 24f else 18f + durW + 18f))
                    PharosHudSurface.drawLiquidGlassWaveCard(
                        ctx, px, py, pillW, pillH,
                        radius = 15f,
                        fillRatio = if (infinite) 1.0f else progress,
                        sloshAmp = if (infinite) liquidFlowStrength else max(0.45f, liquidFlowStrength * 0.85f),
                        wavePhase01 = currentLiquidPhase(1.05f, idx * 0.2f),
                        tintRgb = 0x1C283C,
                        opacity = 0.94f * alpha,
                        shadowSpread = 8f,
                    )

                    val iconRgb = brightenForGlow(effectRgb)
                    val iconCol = ARGB.color((alpha * 245f).toInt(), (iconRgb shr 16) and 0xFF, (iconRgb shr 8) and 0xFF, iconRgb and 0xFF)
                    PharosHudSurface.drawWavyThreeBarIcon(ctx, px + 30f, py + pillH * 0.5f, 22f, timeSec + idx, iconCol)

                    val lh = UiDraw.lineHeight(19f, UiFontWeight.SEMIBOLD)
                    UiDraw.drawText(
                        ctx, label, px + 56f, py + (pillH - lh) * 0.5f,
                        19f, ARGB.color((alpha * 255f).toInt(), 255, 255, 255), UiFontWeight.SEMIBOLD, shadow = true,
                    )
                    if (!infinite) {
                        val dlh = UiDraw.lineHeight(16.5f, UiFontWeight.MEDIUM)
                        UiDraw.drawText(
                            ctx, durStr, px + pillW - 18f - durW, py + (pillH - dlh) * 0.5f,
                            16.5f, ARGB.color((alpha * 225f).toInt(), 226, 236, 248), UiFontWeight.MEDIUM, shadow = true,
                        )
                    }
                }
                Preset.DARK_GLASS -> {
                    // Exact `p2_potion_multi.png` (dark frosted pill + glowing colored circular countdown ring + ambient left glow!)
                    val pillW = max(214f, 18f + 34f + 16f + nameW + 22f + durW + 20f)
                    val glowRgb = brightenForGlow(effectRgb)
                    PharosHudSurface.drawDarkFrostedCard(
                        ctx, px, py, pillW, pillH,
                        radius = 15f,
                        opacity = 0.92f * alpha,
                        frostStrength = 0.74f,
                        leftGlowRgb = glowRgb,
                        leftGlowStrength = 0.85f,
                        rimStrength = 0.42f,
                        shadowSpread = 10f,
                    )

                    val ringArgb = ARGB.color((alpha * 255f).toInt(), (glowRgb shr 16) and 0xFF, (glowRgb shr 8) and 0xFF, glowRgb and 0xFF)
                    PharosHudSurface.drawGlowingRing(
                        ctx,
                        cx = px + 34f,
                        cy = py + pillH * 0.5f,
                        diameter = 34f,
                        startAngle01 = 0f,
                        sweep01 = progress,
                        thickness01 = 0.36f,
                        argb = ringArgb,
                        drawCenterDot = false,
                    )

                    val lh = UiDraw.lineHeight(19f, UiFontWeight.SEMIBOLD)
                    UiDraw.drawText(
                        ctx, label, px + 64f, py + (pillH - lh) * 0.5f,
                        19f, ARGB.color((alpha * 255f).toInt(), 255, 255, 255), UiFontWeight.SEMIBOLD,
                    )
                    val dlh = UiDraw.lineHeight(17f, UiFontWeight.MEDIUM)
                    UiDraw.drawText(
                        ctx, durStr, px + pillW - 18f - durW, py + (pillH - dlh) * 0.5f,
                        17f, ARGB.color((alpha * 225f).toInt(), 218, 224, 236), UiFontWeight.MEDIUM,
                    )
                }
                Preset.FROST_GLASS -> {
                    // Exact video3.mp4 (`hud_potions_t27.png`):
                    // Compact liquid-chrome frosted glass pill (`r = 14f`) with curved diagonal light refraction
                    // sheen, minimalist thin-stroke tinted icon on left, crisp pure-white name + Roman numeral!
                    val frostH = 44f
                    val fNameW = UiDraw.measureText(label, 17f, UiFontWeight.MEDIUM)
                    val pillW = max(136f, 14f + 22f + 10f + fNameW + 18f)
                    PharosHudSurface.drawLiquidGlassWaveCard(
                        ctx, px, py, pillW, frostH,
                        radius = 13f,
                        fillRatio = if (infinite) 0.55f else progress.coerceIn(0.18f, 0.88f),
                        sloshAmp = 0.24f,
                        wavePhase01 = (timeSec * 0.26f + idx * 0.31f) % 1f,
                        tintRgb = 0x262C36,
                        opacity = 0.78f * alpha,
                        shadowSpread = 7f,
                    )

                    val iconRgb = brightenForGlow(effectRgb)
                    val iconArgb = ARGB.color(
                        (alpha * 238f).toInt(),
                        min(255, ((iconRgb shr 16) and 0xFF) / 2 + 128),
                        min(255, ((iconRgb shr 8) and 0xFF) / 2 + 128),
                        min(255, (iconRgb and 0xFF) / 2 + 128),
                    )
                    PharosHudSurface.drawGlowingRing(
                        ctx,
                        cx = px + 24f,
                        cy = py + frostH * 0.5f,
                        diameter = 20f,
                        startAngle01 = 0f,
                        sweep01 = progress.coerceAtLeast(0.15f),
                        thickness01 = 0.28f,
                        argb = iconArgb,
                        drawCenterDot = true,
                    )

                    val lh = UiDraw.lineHeight(17f, UiFontWeight.MEDIUM)
                    UiDraw.drawText(
                        ctx, label, px + 44f, py + (frostH - lh) * 0.5f,
                        17f, ARGB.color((alpha * 252f).toInt(), 250, 252, 255), UiFontWeight.MEDIUM, shadow = true,
                    )
                }
            }
        }

        potionAnims.values.removeIf { it.lastSeenFrame != frameCounter }
    }

    // =========================================================================
    // 6. NOTIFICATIONS (Animated Pulsing Enabled Ring & Rotating Disabled Spinner)
    // =========================================================================
    private fun renderNotifications(
        ctx: GuiGraphicsExtractor,
        style: Preset,
        hudW: Float,
        hudH: Float,
        dt: Float,
    ) {
        if (notifications.isEmpty()) return
        val now = System.currentTimeMillis()
        val lifeMs = (NotificationsGroup.durationSec * 1000f).toLong()
        val fadeMs = 360L

        notifications.removeIf { now - it.createdMs > lifeMs + fadeMs }
        if (notifications.isEmpty()) return

        val cardH = if (style == Preset.LIQUID_GLASS) 62f else 68f
        val gap = 10f
        val baseX = hudW - NotificationsGroup.offsetX
        val baseBottomY = hudH - NotificationsGroup.offsetY

        for (i in notifications.indices) {
            val n = notifications[i]
            val age = now - n.createdMs
            val exiting = age > lifeMs
            val remRatio = (1f - age.toFloat() / max(1L, lifeMs).toFloat()).coerceIn(0f, 1f)
            val targetSlide = if (exiting) 1f else 0f
            val targetAlpha = if (exiting) 0f else 1f
            n.slideX = UiAnimation.expLerp(n.slideX, targetSlide, 13f, dt)
            n.alpha = UiAnimation.expLerp(n.alpha, targetAlpha, 14f, dt)

            val titleW = UiDraw.measureText(n.title, 19f, UiFontWeight.SEMIBOLD)
            val subW = UiDraw.measureText(n.subtitle, 15f, UiFontWeight.REGULAR)
            val cardW = max(218f, 20f + 34f + 16f + max(titleW, subW) + 32f)

            val targetY = baseBottomY - (i + 1) * cardH - i * gap
            n.animY = if (n.animY.isNaN()) targetY + 18f else UiAnimation.expLerp(n.animY, targetY, 14f, dt)

            val alpha = n.alpha.coerceIn(0f, 1f)
            if (alpha <= 0.015f) continue

            val nx = baseX - cardW + n.slideX * (cardW + 32f)
            val ny = n.animY
            val radius = 16f

            val ringRgb = when (n.severity) {
                NotificationEvent.Severity.ENABLED -> 0xFFFFFF
                NotificationEvent.Severity.DISABLED -> 0xE2E8F4
                NotificationEvent.Severity.SUCCESS -> 0x4CE88A
                NotificationEvent.Severity.ERROR -> 0xFF4F5E
                NotificationEvent.Severity.INFO -> 0x66B8FF
            }

            when (style) {
                Preset.LIQUID_GLASS -> {
                    PharosHudSurface.drawLiquidGlassWaveCard(
                        ctx, nx, ny, cardW, cardH, radius,
                        fillRatio = remRatio.coerceIn(0.02f, 0.98f),
                        sloshAmp = max(0.68f, liquidFlowStrength),
                        wavePhase01 = currentLiquidPhase(1.25f, i * 0.22f),
                        tintRgb = 0x1A2638,
                        opacity = 0.92f * alpha,
                        shadowSpread = 6f,
                    )
                }
                Preset.DARK_GLASS -> {
                    PharosHudSurface.drawDarkFrostedCard(
                        ctx, nx, ny, cardW, cardH, radius,
                        opacity = 0.92f * alpha,
                        frostStrength = 0.72f,
                        leftGlowRgb = ringRgb,
                        leftGlowStrength = 0.24f,
                        rimStrength = 0.65f,
                        shadowSpread = 10f,
                    )
                }
                Preset.FROST_GLASS -> {
                    PharosHudSurface.drawDarkFrostedCard(
                        ctx, nx, ny, cardW, cardH, radius = 15f,
                        opacity = 0.68f * alpha,
                        frostStrength = 0.54f,
                        rimStrength = 0.44f,
                        shadowSpread = 9f,
                    )
                }
            }

            // Left animated circular emblem matching `video2.mp4` (`k004_notif` & `k008_notif`)!
            val ringCol = ARGB.color((alpha * 250f).toInt(), (ringRgb shr 16) and 0xFF, (ringRgb shr 8) and 0xFF, ringRgb and 0xFF)
            val ringCx = nx + 34f
            val ringCy = ny + cardH * 0.5f

            when (n.severity) {
                NotificationEvent.Severity.ENABLED -> {
                    // Crisp luminous bullseye: glowing white ring + solid pulsing center dot
                    val pulse = 0.34f + 0.06f * sin(timeSec * 5.0f)
                    PharosHudSurface.drawGlowingRing(
                        ctx, ringCx, ringCy, diameter = 28f,
                        startAngle01 = 0f,
                        sweep01 = 1.0f,
                        thickness01 = pulse,
                        argb = ringCol,
                        drawCenterDot = true,
                    )
                }
                NotificationEvent.Severity.DISABLED -> {
                    // Exact `k004_notif.jpg`: TWO symmetric opposing 122-degree rotating arcs `( )`!
                    val rot = (timeSec * 0.72f) % 1f
                    PharosHudSurface.drawGlowingRing(
                        ctx, ringCx, ringCy, diameter = 28f,
                        startAngle01 = rot,
                        sweep01 = 0.34f,
                        thickness01 = 0.32f,
                        argb = ringCol,
                        drawCenterDot = false,
                    )
                    PharosHudSurface.drawGlowingRing(
                        ctx, ringCx, ringCy, diameter = 28f,
                        startAngle01 = (rot + 0.5f) % 1f,
                        sweep01 = 0.34f,
                        thickness01 = 0.32f,
                        argb = ringCol,
                        drawCenterDot = false,
                    )
                }
                else -> {
                    PharosHudSurface.drawGlowingRing(
                        ctx, ringCx, ringCy, diameter = 28f,
                        startAngle01 = 0f,
                        sweep01 = remRatio,
                        thickness01 = 0.34f,
                        argb = ringCol,
                        drawCenterDot = false,
                    )
                }
            }

            val tx = nx + 62f
            val titleY = ny + if (style == Preset.LIQUID_GLASS) 11f else 14f
            val subY = ny + if (style == Preset.LIQUID_GLASS) 35f else 39f
            UiDraw.drawText(ctx, n.title, tx, titleY, 19f, ARGB.color((alpha * 255f).toInt(), 255, 255, 255), UiFontWeight.SEMIBOLD, shadow = style == Preset.LIQUID_GLASS)
            UiDraw.drawText(ctx, n.subtitle, tx, subY, 14.5f, ARGB.color((alpha * 220f).toInt(), 210, 218, 232), UiFontWeight.REGULAR, shadow = style == Preset.LIQUID_GLASS)
        }
    }

    // =========================================================================
    // 7. ARMOR & HELD ITEM DOCK (Centered Compact Frosted Pill Above Hotbar)
    // =========================================================================
    private fun renderArmorDock(ctx: GuiGraphicsExtractor, style: Preset, hudW: Float, hudH: Float) {
        val player = mc.player ?: return
        val slots = ArrayList<ItemStack>(6)
        slots.add(player.getItemBySlot(EquipmentSlot.HEAD))
        slots.add(player.getItemBySlot(EquipmentSlot.CHEST))
        slots.add(player.getItemBySlot(EquipmentSlot.LEGS))
        slots.add(player.getItemBySlot(EquipmentSlot.FEET))
        if (ArmorDockGroup.includeHeldItem || style == Preset.FROST_GLASS) {
            val main = player.mainHandItem
            if (!main.isEmpty) slots.add(main)
        }
        if (style == Preset.FROST_GLASS) {
            val off = player.offhandItem
            if (!off.isEmpty) slots.add(off)
        }
        val visible = slots.filter { !it.isEmpty }
        if (visible.isEmpty()) return

        val isFrost = style == Preset.FROST_GLASS
        val itemSz = if (isFrost) 26f else 30f
        val itemGap = if (isFrost) 10f else 12f
        val padX = if (isFrost) 14f else 16f
        val dockW = padX * 2f + visible.size * itemSz + max(0, visible.size - 1) * itemGap
        val dockH = if (isFrost) 46f else 52f
        // FrostGlass (`hud_bottom_t27.png` & `crisp_esp_nt_t160.png`) centers the 6-slot dock right above armor/hearts!
        val x = if (isFrost) (hudW - dockW) * 0.5f else (hudW * 0.5f - 182f)
        val y = hudH - ArmorDockGroup.offsetY - dockH
        val radius = if (isFrost) 13f else 16f

        when (style) {
            Preset.LIQUID_GLASS -> {
                PharosHudSurface.drawLiquidGlassWaveCard(
                    ctx, x, y, dockW, dockH, radius,
                    fillRatio = 1.0f,
                    sloshAmp = liquidFlowStrength,
                    wavePhase01 = currentLiquidPhase(0.88f, 0.31f),
                    tintRgb = 0x1A2738,
                    opacity = 0.92f,
                    shadowSpread = 8f,
                )
            }
            Preset.DARK_GLASS -> {
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, x, y, dockW, dockH, radius,
                    opacity = 0.90f,
                    frostStrength = 0.72f,
                    rimStrength = 0.45f,
                    shadowSpread = 9f,
                )
            }
            Preset.FROST_GLASS -> {
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, x, y, dockW, dockH, radius,
                    opacity = 0.60f,
                    frostStrength = 0.50f,
                    rimStrength = 0.36f,
                    shadowSpread = 7f,
                )
            }
        }

        var ix = x + padX
        val iy = y + 7f
        for (stack in visible) {
            // Render clean item icon without duplicate built-in bar, then draw crisp Pharos durability bar right below
            val itemScale = itemSz / 16f
            ctx.pose().pushMatrix()
            ctx.pose().translate(ix, iy)
            ctx.pose().scale(itemScale, itemScale)
            ctx.item(stack, 0, 0)
            ctx.pose().popMatrix()

            val maxDmg = stack.maxDamage
            if (maxDmg > 0) {
                val remRatio = ((maxDmg - stack.damageValue).toFloat() / maxDmg.toFloat()).coerceIn(0f, 1f)
                val barW = itemSz - 2f
                val barH = 3.5f
                val bx = ix + 1f
                val by = y + dockH - 9f
                UiDraw.fillBox(ctx, bx, by, barW, barH, 0x80000000.toInt(), radius = 1.7f)
                val durCol = UiPalette.mapToColor(120f * remRatio)
                UiDraw.fillBox(ctx, bx, by, barW * remRatio, barH, durCol, radius = 1.7f)
            }
            ix += itemSz + itemGap
        }
    }

    // =========================================================================
    // 8. MUSIC & LYRICS CARD (Live ModuleMusic Cover + Progress + Synced Lyrics)
    // =========================================================================
    private fun renderMusicCard(ctx: GuiGraphicsExtractor, style: Preset, hudW: Float, hudH: Float, dt: Float) {
        val song = MusicManager.current
        val inChatDrag = MusicCardGroup.dragInChat && mc.gui.screen() is ChatScreen
        if (!inChatDrag) {
            musicCardDragging = false
        }
        val shouldShow = song != null || MusicCardGroup.showIdlePreview || inChatDrag
        musicAlphaAnim = UiAnimation.expLerp(musicAlphaAnim, if (shouldShow) 1f else 0f, 10f, dt)
        if (musicAlphaAnim <= 0.015f) return

        val title = song?.name?.ifBlank { "Now Playing" } ?: "Pharos Audio"
        val artist = song?.artist?.ifBlank { "LiquidBounce Music" } ?: "Ready to play"
        val posMs = if (song != null) MusicManager.positionMs().coerceAtLeast(0L) else 104_000L
        val durMs = if (song != null) MusicManager.durationMs().coerceAtLeast(1L) else 207_000L
        val targetProg = (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
        musicProgressAnim = UiAnimation.expLerp(musicProgressAnim, targetProg, 10f, dt)

        val liveLyric = if (MusicCardGroup.showLyrics) {
            if (song != null) MusicIsland.currentLyric() else "Playing in Liquid Glass HUD"
        } else {
            ""
        }
        if (liveLyric != lastLyricStr) {
            lastLyricStr = liveLyric
            lyricFadeAnim = 0f
        }
        lyricFadeAnim = UiAnimation.expLerp(lyricFadeAnim, 1f, 9f, dt)

        val hasLyric = liveLyric.isNotBlank()
        val cardW = 356f
        val cardH = if (hasLyric) 118f else 88f
        val cardScale = MusicCardGroup.scale.coerceIn(0.5f, 2.5f)
        val scaledW = cardW * cardScale
        val scaledH = cardH * cardScale
        val maxX = (hudW - scaledW).coerceAtLeast(0f)
        val maxY = (hudH - scaledH).coerceAtLeast(0f)

        if (inChatDrag && musicCardDragging) {
            val draggedX = (hudMouseX() - musicCardDragOffX).coerceIn(0f, maxX)
            val draggedY = (hudMouseY() - musicCardDragOffY).coerceIn(0f, maxY)
            MusicCardGroup.posX = if (maxX > 0.5f) ((draggedX / maxX) * 100f).coerceIn(0f, 100f) else 50f
            MusicCardGroup.posY = if (maxY > 0.5f) ((draggedY / maxY) * 100f).coerceIn(0f, 100f) else 0f
            MusicCardGroup.offsetX = 0f
            MusicCardGroup.offsetY = 0f
        }

        val scaledX = (maxX * (MusicCardGroup.posX / 100f) + MusicCardGroup.offsetX).coerceIn(0f, maxX)
        val scaledY = (maxY * (MusicCardGroup.posY / 100f) + MusicCardGroup.offsetY).coerceIn(0f, maxY)
        lastMusicCardX = scaledX
        lastMusicCardY = scaledY
        lastMusicCardW = scaledW
        lastMusicCardH = scaledH

        val x = scaledX + (scaledW - cardW) * 0.5f
        val y = scaledY + (scaledH - cardH) * 0.5f
        val musicAnchorX = scaledX + scaledW * 0.5f
        val musicAnchorY = scaledY + scaledH * 0.5f

        val radius = 18f
        val alpha = musicAlphaAnim.coerceIn(0f, 1f)
        withCardScale(ctx, musicAnchorX, musicAnchorY, cardScale) {

        when (style) {
            Preset.LIQUID_GLASS -> {
                // Full-coverage dynamic flowing liquid glass music & lyrics card!
                PharosHudSurface.drawLiquidGlassWaveCard(
                    ctx, x, y, cardW, cardH, radius,
                    fillRatio = 1.0f,
                    sloshAmp = liquidFlowStrength,
                    wavePhase01 = currentLiquidPhase(0.92f, 0.08f),
                    tintRgb = 0x1A283C,
                    opacity = 0.94f * alpha,
                    shadowSpread = 10f,
                )
            }
            Preset.DARK_GLASS -> {
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, x, y, cardW, cardH, radius,
                    opacity = 0.92f * alpha,
                    frostStrength = 0.72f,
                    rimStrength = 0.58f,
                    shadowSpread = 11f,
                )
            }
            Preset.FROST_GLASS -> {
                // Exact video3.mp4 (`hud_topcenter_t27.png` & `targethud_top_t232.png`):
                // Clean translucent frosted glass card (`r = 22f`) with crisp white perimeter sheen & soft shadow
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, x, y, cardW, cardH, radius = 22f,
                    opacity = 0.62f * alpha,
                    frostStrength = 0.52f,
                    rimStrength = 0.48f,
                    shadowSpread = 11f,
                )
            }
        }

        // Album cover artwork (`56x56` rounded square)
        val coverSz = 56f
        val coverX = x + 16f
        val coverY = y + 16f
        val coverId = song?.coverUrl?.takeIf { it.isNotBlank() }?.let { CoverCache.get(it, 12, 96) }
        if (coverId != null) {
            UiDraw.drawRoundedTexture(
                ctx, coverId, coverX, coverY, coverSz, coverSz, radius = 12f,
                argb = ARGB.color((alpha * 255f).toInt(), 255, 255, 255),
                pixelated = false,
            )
        } else {
            UiDraw.fillCssBox(
                ctx, coverX, coverY, coverSz, coverSz,
                12f, 12f, 12f, 12f,
                ARGB.color((alpha * 230f).toInt(), 42, 68, 108),
                ARGB.color((alpha * 230f).toInt(), 92, 134, 186),
                ARGB.color((alpha * 230f).toInt(), 28, 38, 62),
                ARGB.color((alpha * 230f).toInt(), 18, 24, 42),
            )
            PharosHudSurface.drawWavyThreeBarIcon(ctx, coverX + coverSz * 0.5f, coverY + coverSz * 0.5f, 22f, timeSec, ARGB.color((alpha * 235f).toInt(), 240, 248, 255))
        }

        val tx = coverX + coverSz + 14f
        val textMaxW = cardW - (tx - x) - 18f
        val clippedTitle = UiDraw.ellipsize(title, textMaxW, 18f, UiFontWeight.SEMIBOLD)
        val clippedArtist = UiDraw.ellipsize(artist, textMaxW, 14f, UiFontWeight.REGULAR)
        val timeText = "${formatMillis(posMs)} / ${formatMillis(durMs)}"

        UiDraw.drawText(ctx, clippedTitle, tx, y + 15f, 18f, ARGB.color((alpha * 255f).toInt(), 255, 255, 255), UiFontWeight.SEMIBOLD, shadow = true)
        UiDraw.drawText(ctx, clippedArtist, tx, y + 37f, 14f, ARGB.color((alpha * 205f).toInt(), 210, 220, 236), UiFontWeight.REGULAR)
        UiDraw.drawText(ctx, timeText, tx, y + 54f, 12.5f, ARGB.color((alpha * 185f).toInt(), 196, 208, 226), UiFontWeight.MONOSPACE)

        // Sleek glowing progress bar
        val barX = tx
        val barY = y + 73f
        val barW = textMaxW
        UiDraw.fillBox(ctx, barX, barY, barW, 3.2f, ARGB.color((alpha * 64f).toInt(), 255, 255, 255), radius = 1.6f)
        val progCol = when (style) {
            Preset.LIQUID_GLASS -> ARGB.color((alpha * 245f).toInt(), 156, 222, 255)
            Preset.DARK_GLASS -> ARGB.color((alpha * 245f).toInt(), 245, 250, 255)
            Preset.FROST_GLASS -> ARGB.color((alpha * 250f).toInt(), 184, 220, 255)
        }
        UiDraw.fillBox(ctx, barX, barY, barW * musicProgressAnim, 3.2f, progCol, radius = 1.6f)

        // Synced lyric line below
        if (hasLyric) {
            val lAlpha = (alpha * lyricFadeAnim).coerceIn(0f, 1f)
            val clippedLyric = UiDraw.ellipsize(liveLyric, cardW - 36f, 15.5f, UiFontWeight.MEDIUM)
            UiDraw.drawText(
                ctx, clippedLyric, x + 18f, y + 89f, 15.5f,
                ARGB.color((lAlpha * 245f).toInt(), 246, 250, 255),
                UiFontWeight.MEDIUM, shadow = true,
            )
        }

        if (inChatDrag) {
            val mx = hudMouseX()
            val my = hudMouseY()
            val hovered = mx in x..(x + cardW) && my in y..(y + cardH)
            if (musicCardDragging || hovered) {
                val outlineRadius = if (style == Preset.FROST_GLASS) 22f else radius
                val outlineAlpha = if (musicCardDragging) 215 else 135
                UiDraw.fillBox(
                    ctx = ctx,
                    x = x,
                    y = y,
                    w = cardW,
                    h = cardH,
                    color = 0,
                    radius = outlineRadius,
                    borderColor = ARGB.color((alpha * outlineAlpha).toInt(), 180, 226, 255),
                    borderWidth = 1.6f,
                )
            }
        }
        } // withCardScale
    }

    // =========================================================================
    // 9. SCOREBOARD (Matching Frosted Liquid/Dark Glass Sidebar Card)
    // =========================================================================
    private fun renderScoreboard(
        ctx: GuiGraphicsExtractor,
        style: Preset,
        hudW: Float,
        hudH: Float,
        dt: Float,
    ) {
        val level = mc.level ?: return
        val player = mc.player ?: return
        val sb = level.scoreboard
        val team = sb.getPlayersTeam(player.scoreboardName)
        val objective = team?.color?.orElse(null)?.let { sb.getDisplayObjective(it.displaySlot()) }
            ?: sb.getDisplayObjective(DisplaySlot.SIDEBAR)
            ?: return

        val numberFormat: NumberFormat = objective.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT)
        scoreboardEntryScratch.clear()
        for (e in sb.listPlayerScores(objective)) {
            if (!e.isHidden) scoreboardEntryScratch.add(e)
        }
        scoreboardEntryScratch.sortWith(MixinHudAccessor.getScoreboardEntryComparator())
        val rowCount = min(15, scoreboardEntryScratch.size)

        val fontSize = 16.5f
        val headerSize = 18f
        val rowH = 22f
        val padX = 14f
        val padY = 12f
        val showScores = !ScoreboardGroup.hideRedScores

        val headerComp = objective.displayName
        val headerW = UiDraw.measureComponent(headerComp, headerSize, UiFontWeight.BOLD)
        var maxContentW = max(130f, headerW)

        for (i in 0 until rowCount) {
            val entry = scoreboardEntryScratch[i]
            val pTeam = sb.getPlayersTeam(entry.owner())
            val nameComp = PlayerTeam.formatNameForTeam(pTeam, entry.ownerName())
            val scoreComp = if (showScores) entry.formatValue(numberFormat) else null
            val nw = UiDraw.measureComponent(nameComp, fontSize, UiFontWeight.MEDIUM)
            val sw = scoreComp?.let { UiDraw.measureComponent(it, fontSize, UiFontWeight.MEDIUM) } ?: 0f
            maxContentW = max(maxContentW, nw + if (scoreComp != null) sw + 14f else 0f)
            val row = scoreboardRowPool[i]
            row.nameComp = nameComp
            row.scoreComp = scoreComp
            row.scoreW = sw
        }

        val targetW = maxContentW + padX * 2f
        val targetH = padY * 2f + 26f + rowCount * rowH
        sbAnimW = if (sbAnimW <= 1f) targetW else UiAnimation.expLerp(sbAnimW, targetW, 12f, dt)
        sbAnimH = if (sbAnimH <= 1f) targetH else UiAnimation.expLerp(sbAnimH, targetH, 12f, dt)

        val x = hudW - ScoreboardGroup.offsetX - sbAnimW
        // Place cleanly below ArrayList (or centered vertically if ArrayList is short)
        val sbScale = ScoreboardGroup.scale.coerceIn(0.5f, 2.5f)
        val minY = max(lastArrayListBottomY + 18f, hudH * 0.5f - (sbAnimH * sbScale) * 0.5f)
        val y = (minY + ScoreboardGroup.offsetY).coerceIn(20f, max(20f, hudH - sbAnimH * sbScale - 120f))
        val radius = 14f

        withCardScale(ctx, hudW - ScoreboardGroup.offsetX, y, sbScale) {
        when (style) {
            Preset.LIQUID_GLASS -> {
                // Full-coverage dynamic flowing liquid glass scoreboard card!
                PharosHudSurface.drawLiquidGlassWaveCard(
                    ctx, x, y, sbAnimW, sbAnimH, radius,
                    fillRatio = 1.0f,
                    sloshAmp = liquidFlowStrength,
                    wavePhase01 = currentLiquidPhase(0.84f, 0.17f),
                    tintRgb = 0x162234,
                    opacity = 0.90f,
                    shadowSpread = 8f,
                )
            }
            Preset.DARK_GLASS -> {
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, x, y, sbAnimW, sbAnimH, radius,
                    opacity = 0.86f,
                    frostStrength = 0.72f,
                    rimStrength = 0.45f,
                    shadowSpread = 9f,
                )
            }
            Preset.FROST_GLASS -> {
                // Exact video3.mp4 (`mainhand_sword_t27.png`): clean frosted translucent glass rounded card
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, x, y, sbAnimW, sbAnimH, radius = 16f,
                    opacity = 0.58f,
                    frostStrength = 0.48f,
                    rimStrength = 0.36f,
                    shadowSpread = 9f,
                )
            }
        }

        // Centered scoreboard header
        UiDraw.drawComponent(
            ctx, headerComp,
            x + (sbAnimW - headerW) * 0.5f,
            y + padY,
            headerSize, 0xFFFFFFFF.toInt(), UiFontWeight.BOLD, shadow = true,
        )

        var ry = y + padY + 26f
        for (i in 0 until rowCount) {
            val row = scoreboardRowPool[i]
            UiDraw.drawComponent(ctx, row.nameComp, x + padX, ry, fontSize, 0xFFF4F7FC.toInt(), UiFontWeight.MEDIUM, shadow = true)
            val scoreComp = row.scoreComp
            if (scoreComp != null) {
                UiDraw.drawComponent(ctx, scoreComp, x + sbAnimW - padX - row.scoreW, ry, fontSize, 0xFFFF5E5E.toInt(), UiFontWeight.MEDIUM, shadow = true)
            }
            ry += rowH
        }
        } // withCardScale
    }

    // =========================================================================
    // 10. FROSTGLASS HOTBAR & OFFHAND PILL (video3.mp4 `hud_bottom_t27.png`)
    // =========================================================================
    private fun renderFrostHotbar(
        ctx: GuiGraphicsExtractor,
        style: Preset,
        hudW: Float,
        hudH: Float,
        dt: Float,
    ) {
        val player = mc.player ?: return
        val selectedSlot = player.inventory.selectedSlot.coerceIn(0, 8)
        hotbarSlotAnim = UiAnimation.expLerp(hotbarSlotAnim, selectedSlot.toFloat(), 18f, dt)

        val slotW = 40f
        val barW = slotW * 9f + 8f
        val barH = 44f
        val radius = 13f
        val barX = (hudW - barW) * 0.5f
        val barY = hudH - barH - HotbarGroup.offsetY

        if (style == Preset.LIQUID_GLASS) {
            PharosHudSurface.drawLiquidGlassWaveCard(
                ctx, barX, barY, barW, barH, radius,
                fillRatio = 1.0f,
                sloshAmp = liquidFlowStrength,
                wavePhase01 = currentLiquidPhase(0.90f, 0.42f),
                tintRgb = 0x18263A,
                opacity = 0.90f,
                shadowSpread = 8f,
            )
        } else {
            // Main 9-slot frosted translucent glass pill
            PharosHudSurface.drawDarkFrostedCard(
                ctx, barX, barY, barW, barH, radius,
                opacity = 0.62f,
                frostStrength = 0.52f,
                rimStrength = 0.40f,
                shadowSpread = 8f,
            )
        }

        // Smooth glowing active-slot highlight (`r = 10f`, crisp border)
        val selX = barX + 4f + hotbarSlotAnim * slotW
        UiDraw.fillBox(
            ctx, selX + 1.5f, barY + 2.5f, slotW - 3f, barH - 5f,
            color = if (style == Preset.LIQUID_GLASS) 0x52B8DCFF else 0x48FFFFFF,
            radius = 10f,
            borderColor = if (style == Preset.LIQUID_GLASS) 0xCCF0F8FF.toInt() else 0xAAFFFFFF.toInt(),
            borderWidth = 1.4f,
        )

        val items = player.inventory.nonEquipmentItems
        for (slot in 0..8) {
            val stack = if (slot < items.size) items[slot] else ItemStack.EMPTY
            if (!stack.isEmpty) {
                val ix = barX + 4f + slot * slotW + (slotW - 32f) * 0.5f
                val iy = barY + (barH - 32f) * 0.5f
                UiDraw.drawItemStackView(ctx, stack, ix, iy, sizePx = 32f)
            }
        }

        // Separate Offhand pill to the left
        val offhand = player.offhandItem
        if (!offhand.isEmpty) {
            val offW = 44f
            val offX = barX - offW - 14f
            if (style == Preset.LIQUID_GLASS) {
                PharosHudSurface.drawLiquidGlassWaveCard(
                    ctx, offX, barY, offW, barH, radius,
                    fillRatio = 1.0f,
                    sloshAmp = liquidFlowStrength,
                    wavePhase01 = currentLiquidPhase(0.90f, 0.58f),
                    tintRgb = 0x18263A,
                    opacity = 0.90f,
                    shadowSpread = 8f,
                )
            } else {
                PharosHudSurface.drawDarkFrostedCard(
                    ctx, offX, barY, offW, barH, radius,
                    opacity = 0.62f,
                    frostStrength = 0.52f,
                    rimStrength = 0.40f,
                    shadowSpread = 8f,
                )
            }
            UiDraw.drawItemStackView(
                ctx, offhand,
                offX + (offW - 32f) * 0.5f,
                barY + (barH - 32f) * 0.5f,
                sizePx = 32f,
            )
        }
    }

    // =========================================================================
    // 11. DUAL-PILL NAMETAGS (`LIQUID_GLASS` Dynamic Flowing & `FROST_GLASS` Translucent)
    // =========================================================================
    private fun renderFrostNametags(
        ctx: GuiGraphicsExtractor,
        style: Preset,
        hudW: Float,
        hudH: Float,
        tickDelta: Float,
    ) {
        val level = mc.level ?: return
        val localPlayer = mc.player ?: return
        val maxDistSq = NametagsGroup.maxDistance.sq()
        val localTotalHp = localPlayer.health + localPlayer.absorptionAmount

        val candidates = ArrayList<Pair<LivingEntity, Float>>()
        for (entity in level.entitiesForRendering()) {
            if (entity !is LivingEntity || entity.isRemoved) continue
            if (!matchesPharosEntity(entity, NametagsGroup.entities, NametagsGroup.hideBots)) continue
            val distSq = entity.position().cameraDistanceSq().toFloat()
            if (distSq > maxDistSq) continue
            candidates.add(entity to distSq)
        }
        if (candidates.isEmpty()) return

        // Paint farthest entities first so nearer nametags always sit cleanly on top
        candidates.sortByDescending { it.second }

        val tagScale = NametagsGroup.scale.coerceIn(0.50f, 2.50f)
        val nameFont = 16.5f
        val lh = UiDraw.lineHeight(nameFont, UiFontWeight.SEMIBOLD)
        val pillH = 26f
        val equipSlotSz = 22f
        val equipGap = 7f
        val equipPillH = 34f

        for ((target, _) in candidates) {
            val interp = target.interpolateCurrentPosition(tickDelta)
            val proj = WorldToScreen.calculateScreenPos(
                Vec3(interp.x, interp.y + target.bbHeight + 0.42, interp.z)
            ) ?: continue
            if (!proj.x.isFinite() || !proj.y.isFinite()) continue

            val sx = proj.x * HudComponentManager.WEB_HUD_BASE_SCALE
            val sy = proj.y * HudComponentManager.WEB_HUD_BASE_SCALE
            if (sx < -280f || sx > hudW + 280f || sy < -160f || sy > hudH + 160f) continue

            val nameStr = target.name.string.ifEmpty { target.displayName.string }
            val targetTotalHp = (target.health + target.absorptionAmount).coerceAtLeast(0f)
            val maxHp = max(1f, target.maxHealth + target.absorptionAmount)
            val hpRatio = (targetTotalHp / maxHp).coerceIn(0f, 1f)
            val hpIntStr = "${floor(targetTotalHp + 0.5f).toInt()}"
            val hpColor = when {
                hpRatio >= 0.72f -> 0xFF52EC74.toInt()
                hpRatio >= 0.38f -> 0xFFF5D248.toInt()
                else -> 0xFFFF5C5C.toInt()
            }

            // Pharos W / E / L indicator (green W when higher HP, yellow E when tied, red L when lower)
            val showWL = NametagsGroup.showWinLoss && target is Player && target !== localPlayer
            val hpDiff = localTotalHp - targetTotalHp
            val wlStr = when {
                hpDiff > 0.25f -> "W"
                hpDiff < -0.25f -> "L"
                else -> "E"
            }
            val wlColor = when {
                hpDiff > 0.25f -> 0xFF4CF068.toInt()
                hpDiff < -0.25f -> 0xFFFF5A5A.toInt()
                else -> 0xFFF5D248.toInt()
            }

            val padX = 10f
            val gapW = 7f
            val nameW = UiDraw.measureText(nameStr, nameFont, UiFontWeight.SEMIBOLD)
            val hpW = UiDraw.measureText(hpIntStr, nameFont, UiFontWeight.BOLD)
            val wlW = if (showWL) UiDraw.measureText(wlStr, nameFont, UiFontWeight.BOLD) + gapW else 0f
            val pillW = padX * 2f + nameW + gapW + hpW + wlW

            val prevUiScale = UiDraw.currentCanvasScale
            ctx.pose().pushMatrix()
            ctx.pose().translate(sx, sy)
            ctx.pose().scale(tagScale, tagScale)
            UiDraw.currentCanvasScale = prevUiScale * tagScale
            try {
                val px = -pillW * 0.5f
                val py = -pillH
                val entityPhaseOffset = (target.id and 0xFF) * 0.037f

                // Lower pill (Name + Color HP + Green W / Yellow E / Red L)
                if (style == Preset.LIQUID_GLASS) {
                    PharosHudSurface.drawLiquidGlassWaveCard(
                        ctx, px, py, pillW, pillH, radius = 9f,
                        fillRatio = 1.0f,
                        sloshAmp = liquidFlowStrength,
                        wavePhase01 = currentLiquidPhase(0.95f, entityPhaseOffset),
                        tintRgb = 0x18263A,
                        opacity = 0.90f,
                        shadowSpread = 6f,
                    )
                } else {
                    PharosHudSurface.drawDarkFrostedCard(
                        ctx, px, py, pillW, pillH, radius = 9f,
                        opacity = 0.66f,
                        frostStrength = 0.54f,
                        rimStrength = 0.38f,
                        shadowSpread = 6f,
                    )
                }

                var tx = px + padX
                val ty = py + (pillH - lh) * 0.5f
                tx += UiDraw.drawText(ctx, nameStr, tx, ty, nameFont, 0xFFF7FAFF.toInt(), UiFontWeight.SEMIBOLD, shadow = true)
                tx += gapW
                tx += UiDraw.drawText(ctx, hpIntStr, tx, ty, nameFont, hpColor, UiFontWeight.BOLD, shadow = true)
                if (showWL) {
                    tx += gapW
                    UiDraw.drawText(ctx, wlStr, tx, ty, nameFont, wlColor, UiFontWeight.BOLD, shadow = true)
                }

                // Upper equipment pill (Armor + Mainhand + Offhand + durability bars)
                if (NametagsGroup.showEquipment) {
                    val equip = nametagEquipScratch
                    equip.clear()
                    val head = target.getItemBySlot(EquipmentSlot.HEAD)
                    val chest = target.getItemBySlot(EquipmentSlot.CHEST)
                    val legs = target.getItemBySlot(EquipmentSlot.LEGS)
                    val feet = target.getItemBySlot(EquipmentSlot.FEET)
                    val main = target.mainHandItem
                    val off = target.offhandItem
                    if (!head.isEmpty) equip.add(head)
                    if (!chest.isEmpty) equip.add(chest)
                    if (!legs.isEmpty) equip.add(legs)
                    if (!feet.isEmpty) equip.add(feet)
                    if (!main.isEmpty) equip.add(main)
                    if (!off.isEmpty) equip.add(off)

                    if (equip.isNotEmpty()) {
                        val eqPadX = 8f
                        val eqW = eqPadX * 2f + equip.size * equipSlotSz + max(0, equip.size - 1) * equipGap
                        val eqX = -eqW * 0.5f
                        val eqY = py - equipPillH - 5f

                        if (style == Preset.LIQUID_GLASS) {
                            PharosHudSurface.drawLiquidGlassWaveCard(
                                ctx, eqX, eqY, eqW, equipPillH, radius = 8f,
                                fillRatio = 1.0f,
                                sloshAmp = liquidFlowStrength,
                                wavePhase01 = currentLiquidPhase(0.95f, entityPhaseOffset + 0.19f),
                                tintRgb = 0x18263A,
                                opacity = 0.88f,
                                shadowSpread = 5f,
                            )
                        } else {
                            PharosHudSurface.drawDarkFrostedCard(
                                ctx, eqX, eqY, eqW, equipPillH, radius = 8f,
                                opacity = 0.60f,
                                frostStrength = 0.50f,
                                rimStrength = 0.32f,
                                shadowSpread = 5f,
                            )
                        }

                        var ex = eqX + eqPadX
                        val ey = eqY + 3f
                        val itemScale = equipSlotSz / 16f
                        for (stack in equip) {
                            ctx.pose().pushMatrix()
                            ctx.pose().translate(ex, ey)
                            ctx.pose().scale(itemScale, itemScale)
                            ctx.item(stack, 0, 0)
                            ctx.pose().popMatrix()

                            val maxDmg = stack.maxDamage
                            if (maxDmg > 0) {
                                val remRatio = ((maxDmg - stack.damageValue).toFloat() / maxDmg.toFloat()).coerceIn(0f, 1f)
                                val bw = equipSlotSz - 2f
                                val bx = ex + 1f
                                val by = eqY + equipPillH - 5.5f
                                UiDraw.fillBox(ctx, bx, by, bw, 2.8f, 0x80000000.toInt(), radius = 1.4f)
                                UiDraw.fillBox(ctx, bx, by, bw * remRatio, 2.8f, UiPalette.mapToColor(120f * remRatio), radius = 1.4f)
                            }
                            ex += equipSlotSz + equipGap
                        }
                    }
                }
            } finally {
                ctx.pose().popMatrix()
                UiDraw.currentCanvasScale = prevUiScale
            }
        }
    }

    // =========================================================================
    // Formatting & Color Utilities
    // =========================================================================
    private fun formatOneDecimal(v: Float): String {
        val tenths = floor((v.coerceAtLeast(0f) * 10f) + 0.5f).toInt()
        return "${tenths / 10}.${tenths % 10}"
    }

    private fun formatDuration(ticks: Int): String {
        val totalSec = (ticks / 20).coerceAtLeast(0)
        val m = totalSec / 60
        val s = totalSec % 60
        return if (s < 10) "$m:0$s" else "$m:$s"
    }

    private fun formatMillis(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return if (s < 10L) "$m:0$s" else "$m:$s"
    }

    private fun toRoman(n: Int): String = when (n) {
        1 -> "I"
        2 -> "II"
        3 -> "III"
        4 -> "IV"
        5 -> "V"
        else -> n.toString()
    }

    private fun brightenForGlow(rgb: Int): Int {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        val hsb = Color.RGBtoHSB(r, g, b, null)
        return Color.HSBtoRGB(hsb[0], max(hsb[1], 0.72f), max(hsb[2], 0.92f)) and 0x00FFFFFF
    }

    private fun lerpRgb(argbA: Int, argbB: Int, t: Float, alpha: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val inv = 1f - k
        val r = (((argbA shr 16) and 0xFF) * inv + ((argbB shr 16) and 0xFF) * k).toInt()
        val g = (((argbA shr 8) and 0xFF) * inv + ((argbB shr 8) and 0xFF) * k).toInt()
        val b = ((argbA and 0xFF) * inv + (argbB and 0xFF) * k).toInt()
        return ARGB.color((alpha * 255f).toInt().coerceIn(0, 255), r, g, b)
    }
}
