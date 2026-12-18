/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi SpeedMine (`BlockPosBoxMultitask` + `BlockPosPlayerHelper`).
 */
@file:Suppress("TooManyFunctions", "MagicNumber", "ReturnCount", "LongMethod", "CyclomaticComplexMethod")

package net.ccbluex.liquidbounce.features.module.modules.hachimi

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.BlockAttackEvent
import net.ccbluex.liquidbounce.event.events.BlockShapeEvent
import net.ccbluex.liquidbounce.event.events.CancelBlockBreakingEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.player.ModuleBlink
import net.ccbluex.liquidbounce.injection.mixins.minecraft.network.MixinMultiPlayerGameModeAccessor
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.client.interaction
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.client.network
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.client.world
import net.ccbluex.liquidbounce.utils.collection.blockSortedSetOf
import net.ccbluex.liquidbounce.utils.input.isPressed
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * OpenHachimi SpeedMine (包挖)
 *
 * Dual-slot packet mining (`DoubleBreak`), Grim disabler/new-disabler/strict/time bypasses,
 * `InstantMine` re-break, `Hold`/`Manual` finish gating, `Desync` (`SetAir`/`Normal`),
 * `NoCollision` via [BlockShapeEvent], and auto ender-chest keybind support.
 */
object ModuleSpeedMine : ClientModule(
    name = "SpeedMine",
    category = ModuleCategories.HACHIMI,
    aliases = listOf("HachimiMine", "包挖"),
) {

    enum class MineMode(override val tag: String) : Tagged {
        DAMAGE("Damage"),
        PACKET("Packet"),
    }

    enum class GrimMode(override val tag: String) : Tagged {
        DISABLER("Disabler"),
        NEW_DISABLER("NewDisabler"),
        STRICT("Strict"),
        TIME("Time"),
        NONE("None"),
    }

    enum class DesyncMode(override val tag: String) : Tagged {
        NONE("None"),
        NORMAL("Normal"),
        SET_AIR("SetAir"),
    }

    data class MineTask(
        val pos: BlockPos,
        val direction: Direction,
        val speed: Float,
        val priority: Int,
        val secondary: Boolean,
        var progress: Float = 0f,
        var maxDelta: Float = 0f,
        var startMs: Long = System.currentTimeMillis(),
        var lastStopMs: Long = 0L,
        var finished: Boolean = false,
        var started: Boolean = false,
        var instantArmed: Boolean = false,
        var retryCooldown: Int = 0,
        var holdCounter: Int = 0,
        var mineTicks: Int = 0,
        var attempts: Int = 0,
    )

    private val mode by enumChoice("Mode", MineMode.PACKET)
    private val speed by float("Speed", 0.99f, 0.0f, 2.0f)

    // Damage mode settings
    private val noDelay by boolean("NoDelay", true).visibleWhen { mode == MineMode.DAMAGE }
    private val noReset by boolean("NoReset", true).visibleWhen { mode == MineMode.DAMAGE }
    private val noAbort by boolean("NoAbort", true).visibleWhen { mode == MineMode.DAMAGE }

    // Packet mode settings
    private val range by float("Range", 5.0f, 1.0f, 7.0f).visibleWhen { mode == MineMode.PACKET }
    private val swingMode by enumChoice("Swing", HachimiSwingMode.BOTH).visibleWhen { mode == MineMode.PACKET }
    private val defaultPriority by int("Priority", 8, 0, 10).visibleWhen { mode == MineMode.PACKET }
    private val selection by enumChoice("Selection", HachimiSelectionMode.ALL).visibleWhen { mode == MineMode.PACKET }
    private val whitelist by blocks(
        "Whitelist",
        blockSortedSetOf(Blocks.OBSIDIAN, Blocks.ENDER_CHEST),
    ).visibleWhen { mode == MineMode.PACKET && selection == HachimiSelectionMode.WHITELIST }
    private val blacklist by blocks(
        "Blacklist",
        blockSortedSetOf(Blocks.FIRE),
    ).visibleWhen { mode == MineMode.PACKET && selection == HachimiSelectionMode.BLACKLIST }

    private val swapAction by enumChoice("SwapAction", HachimiSwapAction.HOTBAR).visibleWhen { mode == MineMode.PACKET }
    private val hold by boolean("Hold", false).visibleWhen { mode == MineMode.PACKET }
    private val manual by boolean("Manual", false).visibleWhen { mode == MineMode.PACKET }
    private val holdTicks by int("HoldTicks", 2, 0, 20).visibleWhen { mode == MineMode.PACKET && hold }
    private val instantMine by boolean("InstantMine", false).visibleWhen { mode == MineMode.PACKET }
    private val retryTicks by int("RetryTicks", 10, 0, 40).visibleWhen { mode == MineMode.PACKET }
    private val doubleBreak by boolean("DoubleBreak", true).visibleWhen { mode == MineMode.PACKET }
    private val miningTicks by int("MiningTicks", 10, 0, 40).visibleWhen { mode == MineMode.PACKET }
    private val autoSwitch by boolean("AutoSwitch", true).visibleWhen { mode == MineMode.PACKET }
    private val startRotate by boolean("StartRotate", true).visibleWhen { mode == MineMode.PACKET }
    private val endRotate by boolean("EndRotate", false).visibleWhen { mode == MineMode.PACKET }
    private val mineAir by boolean("MineAir", true).visibleWhen { mode == MineMode.PACKET }
    private val checkGround by boolean("CheckGround", false).visibleWhen { mode == MineMode.PACKET }
    private val checkFly by boolean("CheckFly", true).visibleWhen { mode == MineMode.PACKET }
    private val grimMode by enumChoice("Grim", GrimMode.NONE).visibleWhen { mode == MineMode.PACKET }
    private val desyncMode by enumChoice("Desync", DesyncMode.NONE).visibleWhen { mode == MineMode.PACKET }
    private val noCollision by boolean("NoCollision", false).visibleWhen { mode == MineMode.PACKET }
    private val ignoreBroken by boolean("IgnoreBroken", false).visibleWhen { mode == MineMode.PACKET }
    private val strictCheck by boolean("StrictCheck", false).visibleWhen { mode == MineMode.PACKET }
    private val onlyOnGround by boolean("OnlyOnGround", false).visibleWhen { mode == MineMode.PACKET }
    private val pauseOnFlying by boolean("PauseOnFlying", false).visibleWhen { mode == MineMode.PACKET }
    private val pauseInFluid by boolean("PauseInFluid", false).visibleWhen { mode == MineMode.PACKET }
    private val multitask by boolean("Multitask", true).visibleWhen { mode == MineMode.PACKET }

    // Keybinds & EnderChest farm helper
    private val pauseKey by key("Pause", InputConstants.UNKNOWN).visibleWhen { mode == MineMode.PACKET }
    private val cancelKey by key("Cancel", InputConstants.UNKNOWN).visibleWhen { mode == MineMode.PACKET }
    private val enderChestKey by key("EnderChest", InputConstants.UNKNOWN).visibleWhen { mode == MineMode.PACKET }
    private val placeRange by float("PlaceRange", 4.5f, 1.0f, 6.0f).visibleWhen { mode == MineMode.PACKET }
    private val placeRotate by boolean("PlaceRotate", true).visibleWhen { mode == MineMode.PACKET }
    private val placeSwap by enumChoice("PlaceSwap", HachimiSwapAction.HOTBAR).visibleWhen { mode == MineMode.PACKET }

    // Render settings
    private val render by boolean("Render", true)
    private val boxMode by enumChoice("BoxMode", HachimiBoxMode.BOTH).visibleWhen { render }
    private val startSide by color("StartSide", Color4b(255, 0, 0, 80)).visibleWhen { render }
    private val endSide by color("EndSide", Color4b(0, 255, 0, 80)).visibleWhen { render }
    private val startLine by color("StartLine", Color4b(255, 0, 0, 180)).visibleWhen { render }
    private val endLine by color("EndLine", Color4b(0, 255, 0, 180)).visibleWhen { render }
    private val easing by enumChoice("Easing", HachimiEasing.CIRC_OUT).visibleWhen { render }
    private val blockOutline by boolean("BlockOutline", true).visibleWhen { render }
    private val boxAnimation by boolean("BoxAnimation", true).visibleWhen { render }

    @Volatile
    private var primary: MineTask? = null

    @Volatile
    private var secondary: MineTask? = null

    private var lastGrimStopMs: Long = 0L
    private var lastDamagePos: BlockPos? = null
    private var enderChestPos: BlockPos? = null
    private var lastEnderKeyDown = false
    private var lastCancelKeyDown = false

    val primaryPos: BlockPos? get() = primary?.pos
    val secondaryPos: BlockPos? get() = secondary?.pos
    val primaryProgress: Float get() = primary?.progress ?: 0f
    val secondaryProgress: Float get() = secondary?.progress ?: 0f

    fun isPrimaryMining(pos: BlockPos): Boolean = primary?.pos == pos
    fun isSecondaryMining(pos: BlockPos): Boolean = secondary?.pos == pos
    fun isMining(pos: BlockPos): Boolean = primary?.pos == pos || secondary?.pos == pos
    fun hasActiveTask(): Boolean = primary != null || secondary != null

    override val tag: String?
        get() {
            if (mode == MineMode.DAMAGE) {
                val p = if (inGame) interaction.destroyProgress else 0f
                return if (p > 0f) "${(p.coerceIn(0f, 1f) * 100f).toInt()}%" else null
            }
            val t = primary ?: secondary ?: return null
            val pct = (min(t.progress / max(0.01f, t.speed), 1f) * 100f).toInt().coerceIn(0, 100)
            return "$pct%"
        }

    override fun onEnabled() {
        HachimiTracker.ensureInitialized()
        resetTasks()
    }

    override fun onDisabled() {
        resetTasks()
    }

    private fun resetTasks() {
        primary = null
        secondary = null
        lastDamagePos = null
        enderChestPos = null
        lastEnderKeyDown = false
        lastCancelKeyDown = false
    }

    /**
     * Public API used by [ModuleAntiCrawl] and other Hachimi modules to queue a block break.
     */
    fun mine(
        pos: BlockPos,
        priority: Int = defaultPriority,
        direction: Direction = Direction.UP,
        force: Boolean = false,
    ): Boolean {
        if (!running || !inGame) return false
        val level = world
        val imm = pos.immutable()
        if (!force && !canQueue(level, imm)) return false

        val curPrimary = primary
        if (curPrimary != null && curPrimary.pos == imm) return true
        val curSecondary = secondary
        if (curSecondary != null && curSecondary.pos == imm) return true

        if (curPrimary != null && !force && priority < curPrimary.priority) {
            return false
        }

        // In DoubleBreak, promote existing primary into secondary slot if secondary is free
        if (doubleBreak && curPrimary != null && secondary == null && !curPrimary.finished && !curPrimary.instantArmed) {
            val promoted = curPrimary.copy(speed = 1.0f, secondary = true)
            secondary = promoted
            // Ensure STOP is sent so Grim/vanilla double-break registers secondary completion
            sendStopPacket(promoted.pos, promoted.direction, silentTool = false)
        }

        val task = MineTask(
            pos = imm,
            direction = direction,
            speed = speed.coerceAtLeast(0.05f),
            priority = priority,
            secondary = false,
        )
        primary = task
        startPacketTask(level, task)
        return true
    }

    private fun canQueue(level: ClientLevel, pos: BlockPos): Boolean {
        if (!level.isInWorldBounds(pos)) return false
        val state = level.getBlockState(pos)
        if (!mineAir && state.isAir) return false
        if (!state.isAir && state.getDestroySpeed(level, pos) < 0f) return false
        if (player.eyePosition.distanceToSqr(Vec3.atCenterOf(pos)) > range * range) return false
        if (!state.isAir && !HachimiBlock.matchesSelection(state.block, selection, whitelist, blacklist)) return false
        return true
    }

    private fun isKeyPressedSafe(key: InputConstants.Key): Boolean =
        key != InputConstants.UNKNOWN && mc.gui.screen() == null && key.isPressed

    @Suppress("unused")
    private val blockAttackHandler = handler<BlockAttackEvent> { event ->
        if (!inGame || mode != MineMode.PACKET) return@handler
        val pos = event.pos.immutable()
        val state = world.getBlockState(pos)
        if (state.isAir || state.getDestroySpeed(world, pos) < 0f) return@handler
        if (!HachimiBlock.matchesSelection(state.block, selection, whitelist, blacklist)) return@handler
        if (player.abilities.instabuild) return@handler

        event.cancelEvent()
        val hitDir = (mc.hitResult as? net.minecraft.world.phys.BlockHitResult)?.direction ?: Direction.UP
        if (primary?.pos == pos) {
            if (primary?.instantArmed == true || (primary?.progress ?: 0f) >= (primary?.speed ?: 1f)) {
                tryFinishTask(world, primary!!, fromManualClick = true)
            }
            return@handler
        }
        mine(pos, defaultPriority, hitDir, force = true)
    }

    @Suppress("unused")
    private val cancelBreakHandler = handler<CancelBlockBreakingEvent> { event ->
        if (mode == MineMode.DAMAGE && noAbort) {
            event.cancelEvent()
        }
    }

    @Suppress("unused")
    private val blockShapeHandler = handler<BlockShapeEvent> { event ->
        if (mode != MineMode.PACKET || !noCollision) return@handler
        if (primary?.pos == event.pos || secondary?.pos == event.pos) {
            event.shape = Shapes.empty()
        }
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        resetTasks()
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (!inGame || mode != MineMode.PACKET) return@handler
        if (event.origin == TransferOrigin.INCOMING) {
            val pkt = event.packet
            if (pkt is ClientboundBlockUpdatePacket) {
                val p = pkt.pos
                val newState = pkt.blockState
                val pri = primary
                if (pri != null && pri.pos == p) {
                    if (newState.isAir && !instantMine && !ignoreBroken) {
                        pri.finished = true
                        primary = null
                    } else if (!newState.isAir && pri.instantArmed) {
                        pri.retryCooldown = 0
                    }
                }
                val sec = secondary
                if (sec != null && sec.pos == p && newState.isAir) {
                    secondary = null
                }
            }
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (!inGame) return@handler
        val level = world

        if (mode == MineMode.DAMAGE) {
            handleDamageMode()
            return@handler
        }

        // Cancel keybind
        val cancelDown = isKeyPressedSafe(cancelKey)
        if (cancelDown && !lastCancelKeyDown) {
            cancelActiveTasks()
        }
        lastCancelKeyDown = cancelDown

        // EnderChest helper keybind
        val ecDown = isKeyPressedSafe(enderChestKey)
        if (ecDown && !lastEnderKeyDown) {
            triggerEnderChestMine(level)
        }
        lastEnderKeyDown = ecDown
        if (enderChestPos != null && isKeyPressedSafe(enderChestKey)) {
            tickEnderChestLoop(level)
        } else if (!ecDown) {
            enderChestPos = null
        }

        // Pause checks
        if (isKeyPressedSafe(pauseKey)) return@handler
        if (onlyOnGround && !player.onGround()) return@handler
        if (pauseOnFlying && player.abilities.flying) return@handler
        if (pauseInFluid && (player.isInWater || player.isInLava)) return@handler
        if (!multitask && player.isUsingItem) return@handler

        // Tick secondary DoubleBreak task first
        secondary?.let { sec ->
            if (!tickTask(level, sec)) {
                secondary = null
            }
        }

        // Tick primary task
        primary?.let { pri ->
            if (!tickTask(level, pri)) {
                primary = null
            }
        }
    }

    private fun handleDamageMode() {
        if (noDelay) {
            interaction.destroyDelay = 0
        }
        val curPos = (interaction as MixinMultiPlayerGameModeAccessor).`liquid_bounce$getDestroyBlockPos`()
        if (noReset && lastDamagePos != null && curPos != lastDamagePos && interaction.isDestroying) {
            // Keep existing destroyProgress across minor re-targets if still aiming at same block
            lastDamagePos = curPos
        } else {
            lastDamagePos = curPos
        }
        if (interaction.isDestroying && interaction.destroyProgress >= speed.coerceIn(0.05f, 1.0f)) {
            interaction.destroyProgress = 1.0f
            interaction.destroyBlock(curPos)
        }
    }

    private fun cancelActiveTasks() {
        primary?.let {
            network.send(
                ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK,
                    it.pos,
                    it.direction,
                ),
            )
        }
        primary = null
        secondary = null
    }

    private fun triggerEnderChestMine(level: ClientLevel) {
        val base = player.blockPosition()
        val candidates = ArrayList<BlockPos>()
        for (dir in HachimiBlock.CARDINALS) {
            candidates.add(base.relative(dir))
            candidates.add(base.relative(dir).above())
        }
        // Prefer an already-placed ender chest first
        val existing = candidates.firstOrNull {
            level.getBlockState(it).block == Blocks.ENDER_CHEST &&
                player.eyePosition.distanceToSqr(Vec3.atCenterOf(it)) <= placeRange * placeRange
        }
        if (existing != null) {
            enderChestPos = existing.immutable()
            mine(existing, defaultPriority + 1, Direction.UP, force = true)
            return
        }
        // Otherwise place one within placeRange
        val slot = HachimiInventory.findItem(Items.ENDER_CHEST, HachimiInventory.isHotbarOnly(placeSwap))
        if (slot < 0) return
        val target = candidates.firstOrNull {
            HachimiBlock.isReplaceable(level, it) &&
                !HachimiBlock.isBlockedByAnyEntity(level, it) &&
                HachimiBlock.findPlaceHit(level, it, false) != null &&
                player.eyePosition.distanceToSqr(Vec3.atCenterOf(it)) <= placeRange * placeRange
        } ?: return

        if (HachimiBlock.placeBlock(
                pos = target,
                slot = slot,
                swapAction = placeSwap,
                rotate = placeRotate,
                airPlace = false,
                swingMode = swingMode,
                provider = this,
            )
        ) {
            enderChestPos = target.immutable()
            mine(target, defaultPriority + 1, Direction.UP, force = true)
        }
    }

    private fun tickEnderChestLoop(level: ClientLevel) {
        val pos = enderChestPos ?: return
        if (player.eyePosition.distanceToSqr(Vec3.atCenterOf(pos)) > placeRange * placeRange) {
            enderChestPos = null
            return
        }
        val state = level.getBlockState(pos)
        if (state.isAir) {
            val slot = HachimiInventory.findItem(Items.ENDER_CHEST, HachimiInventory.isHotbarOnly(placeSwap))
            if (slot >= 0 && !HachimiBlock.isBlockedByAnyEntity(level, pos)) {
                HachimiBlock.placeBlock(pos, slot, placeSwap, placeRotate, false, swingMode, provider = this)
            }
        } else if (state.block == Blocks.ENDER_CHEST && primary?.pos != pos) {
            mine(pos, defaultPriority + 1, Direction.UP, force = true)
        }
    }

    private fun startPacketTask(level: ClientLevel, task: MineTask) {
        val state = level.getBlockState(task.pos)
        val hotbarOnly = HachimiInventory.isHotbarOnly(swapAction)
        val bestSlot = if (autoSwitch) HachimiBlock.findBestToolSlot(level, state, task.pos, hotbarOnly) else player.inventory.getSelectedSlot()
        val tool = player.inventory.getItem(bestSlot)
        val delta = HachimiBlock.calcBreakDelta(level, state, task.pos, tool, checkGround, checkFly)
        task.maxDelta = max(task.maxDelta, delta)
        task.startMs = System.currentTimeMillis()
        task.started = true
        task.progress = 0f

        if (startRotate) {
            val rot = HachimiRotation.compute(player.eyePosition, Vec3.atCenterOf(task.pos))
            HachimiRotation.sendPacketRot(rot)
            HachimiRotation.applyNormal(rot, this)
        }

        when (grimMode) {
            GrimMode.DISABLER -> {
                network.send(
                    ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
                        task.pos,
                        task.direction,
                    ),
                )
            }
            GrimMode.NEW_DISABLER -> {
                network.send(
                    ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                        BlockPos(0, -999, 0),
                        Direction.UP,
                    ),
                )
            }
            else -> Unit
        }

        interaction.startPrediction(level) { seq ->
            ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                task.pos,
                task.direction,
                seq,
            )
        }
        HachimiBlock.swing(swingMode, InteractionHand.MAIN_HAND, punch = true)

        // Instant break (hardness == 0 or instamine)
        if (!state.isAir && delta >= task.speed) {
            task.progress = task.speed
            tryFinishTask(level, task, fromManualClick = false)
        }
    }

    private fun tickTask(level: ClientLevel, task: MineTask): Boolean {
        val eye = player.eyePosition
        if (eye.distanceToSqr(Vec3.atCenterOf(task.pos)) > range * range) {
            if (strictCheck) {
                network.send(
                    ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK,
                        task.pos,
                        task.direction,
                    ),
                )
            }
            return false
        }

        val state = level.getBlockState(task.pos)
        if (state.isAir) {
            if (task.secondary) return false
            if (instantMine && task.instantArmed) {
                task.progress = task.speed
                return true
            }
            if (!mineAir && !ignoreBroken) return false
            if (task.finished && !instantMine) return false
            task.progress = task.speed
            return true
        }

        if (state.getDestroySpeed(level, task.pos) < 0f) {
            return false
        }

        // Skip finishing AutoAnchor's active anchor position so we don't break our own anchor
        if (ModuleAutoAnchor.running && ModuleAutoAnchor.activePos == task.pos) {
            return true
        }

        val hotbarOnly = HachimiInventory.isHotbarOnly(swapAction)
        val bestSlot = if (autoSwitch) {
            HachimiBlock.findBestToolSlot(level, state, task.pos, hotbarOnly)
        } else {
            player.inventory.getSelectedSlot()
        }
        val tool = player.inventory.getItem(bestSlot)
        val delta = HachimiBlock.calcBreakDelta(level, state, task.pos, tool, checkGround, checkFly)
        if (delta > task.maxDelta) task.maxDelta = delta

        // Advance progress
        if (!task.instantArmed) {
            task.progress = min(task.progress + delta, max(task.speed, 1.0f))
            task.mineTicks++
        } else {
            task.progress = task.speed
            if (task.retryCooldown > 0) {
                task.retryCooldown--
                return true
            }
            tryFinishTask(level, task, fromManualClick = false)
            task.retryCooldown = max(1, retryTicks)
            return true
        }

        val ready = isTaskReady(task)
        if (!ready) return true

        // Hold gating
        if (hold && task.holdCounter < holdTicks) {
            task.holdCounter++
            return true
        }

        // Manual gating: wait for player click on primary
        if (manual && !task.secondary) {
            return true
        }

        // Pause finish while blinking if strict
        if (strictCheck && ModuleBlink.running) return true

        if (task.retryCooldown > 0) {
            task.retryCooldown--
            return true
        }

        val sent = tryFinishTask(level, task, fromManualClick = false)
        if (sent) {
            if (task.secondary) {
                return false
            }
            if (instantMine) {
                task.instantArmed = true
                task.retryCooldown = max(1, retryTicks)
                return true
            }
            task.attempts++
            if (task.attempts >= 1 && miningTicks > 0 && task.retryCooldown == 0) {
                task.retryCooldown = max(1, retryTicks)
            }
            if (task.attempts > 3 && !ignoreBroken) {
                return false
            }
        }
        return true
    }

    private fun isTaskReady(task: MineTask): Boolean {
        val now = System.currentTimeMillis()
        // Grim Strict / Time / NewDisabler 280ms post-STOP cooldown
        if (grimMode == GrimMode.STRICT || grimMode == GrimMode.TIME || grimMode == GrimMode.NEW_DISABLER) {
            if (now - lastGrimStopMs < 280L) return false
        }
        if (grimMode == GrimMode.STRICT || grimMode == GrimMode.TIME) {
            val md = task.maxDelta
            if (md <= 1e-6f) return false
            val expectedMs = ceil(1.0 / md.toDouble()).toLong() * 50L
            val elapsed = now - task.startMs
            return expectedMs - elapsed < 25L
        }
        return task.progress >= task.speed
    }

    private fun tryFinishTask(level: ClientLevel, task: MineTask, fromManualClick: Boolean): Boolean {
        val state = level.getBlockState(task.pos)
        if (state.isAir && !mineAir && !fromManualClick) return false
        if (ModuleAutoAnchor.running && ModuleAutoAnchor.activePos == task.pos) return false

        val now = System.currentTimeMillis()
        if (grimMode == GrimMode.STRICT || grimMode == GrimMode.TIME || grimMode == GrimMode.NEW_DISABLER) {
            if (now - lastGrimStopMs < 280L) return false
        }

        if (endRotate) {
            val rot = HachimiRotation.compute(player.eyePosition, Vec3.atCenterOf(task.pos))
            HachimiRotation.sendPacketRot(rot)
            HachimiRotation.applyNormal(rot, this)
        }

        sendStopPacket(task.pos, task.direction, silentTool = autoSwitch)
        task.lastStopMs = now
        lastGrimStopMs = now
        task.finished = true

        when (desyncMode) {
            DesyncMode.NONE -> Unit
            DesyncMode.NORMAL -> {
                if (task.secondary || !instantMine) {
                    interaction.destroyBlock(task.pos)
                }
            }
            DesyncMode.SET_AIR -> {
                level.removeBlock(task.pos, false)
            }
        }
        return true
    }

    private fun sendStopPacket(pos: BlockPos, direction: Direction, silentTool: Boolean) {
        val level = world
        val state = level.getBlockState(pos)
        val hotbarOnly = HachimiInventory.isHotbarOnly(swapAction)
        val slot = if (silentTool && !state.isAir) {
            HachimiBlock.findBestToolSlot(level, state, pos, hotbarOnly)
        } else {
            player.inventory.getSelectedSlot()
        }

        HachimiInventory.withSlot(slot, swapAction, silent = true) {
            interaction.startPrediction(level) { seq ->
                ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
                    pos,
                    direction,
                    seq,
                )
            }
            HachimiBlock.swing(swingMode, InteractionHand.MAIN_HAND, punch = true)
        }
    }

    @Suppress("unused")
    private val renderHandler = handler<WorldRenderEvent> { event ->
        if (!render || !inGame || mode != MineMode.PACKET) return@handler
        val level = world
        secondary?.let { drawMineTask(event, level, it) }
        primary?.let { drawMineTask(event, level, it) }
    }

    private fun drawMineTask(event: WorldRenderEvent, level: ClientLevel, task: MineTask) {
        val state = level.getBlockState(task.pos)
        val raw = if (task.instantArmed) 1.0 else (task.progress / max(0.01f, task.speed)).toDouble().coerceIn(0.0, 1.0)
        val eased = easing.apply(raw)
        val side = startSide.interpolateTo(endSide, eased)
        val line = startLine.interpolateTo(endLine, eased)

        val baseBox = if (blockOutline && !state.isAir) {
            val shape = state.getShape(level, task.pos)
            if (shape.isEmpty) AABB(task.pos) else shape.bounds().move(task.pos)
        } else {
            AABB(task.pos)
        }
        val box = if (boxAnimation) {
            HachimiRender.scaleBoxFromCenter(baseBox, 0.12 + 0.88 * eased)
        } else {
            baseBox
        }
        HachimiRender.drawStyledBox(event, box, boxMode, side, line)
    }
}
