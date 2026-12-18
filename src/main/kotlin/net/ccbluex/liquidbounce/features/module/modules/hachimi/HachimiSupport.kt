/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi (https://github.com/GzSakura1338/OpenHachimi) for MC 26.3 / RenderPearl.
 */
@file:Suppress("TooManyFunctions", "LongParameterList", "MagicNumber", "ReturnCount")

package net.ccbluex.liquidbounce.features.module.modules.hachimi

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.misc.FriendManager
import net.ccbluex.liquidbounce.render.drawBox
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.renderEnvironment
import net.ccbluex.liquidbounce.render.withPositionRelativeToCamera
import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.aiming.RotationTarget
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.client.interaction
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.client.network
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.client.world
import net.ccbluex.liquidbounce.utils.item.getEnchantment
import net.ccbluex.liquidbounce.utils.kotlin.Priority
import net.ccbluex.liquidbounce.utils.render.WorldToScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.tags.FluidTags
import net.minecraft.util.Mth
import net.minecraft.world.Difficulty
import net.minecraft.world.InteractionHand
import net.minecraft.world.damagesource.CombatRules
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.animal.Animal
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.entity.monster.Shulker
import net.minecraft.world.entity.player.Input
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.block.AnvilBlock
import net.minecraft.world.level.block.BaseEntityBlock
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ButtonBlock
import net.minecraft.world.level.block.CartographyTableBlock
import net.minecraft.world.level.block.CraftingTableBlock
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.FenceGateBlock
import net.minecraft.world.level.block.GrindstoneBlock
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.level.block.LoomBlock
import net.minecraft.world.level.block.NoteBlock
import net.minecraft.world.level.block.RespawnAnchorBlock
import net.minecraft.world.level.block.SmithingTableBlock
import net.minecraft.world.level.block.StonecutterBlock
import net.minecraft.world.level.block.TrapDoorBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
// Shared OpenHachimi Enums
// ---------------------------------------------------------------------------

enum class HachimiSwapAction(override val tag: String) : Tagged {
    SCREEN("Screen"),
    HOTBAR("Hotbar"),
    PICK("Pick"),
}

enum class HachimiSwapMode(override val tag: String) : Tagged {
    OFF("Off"),
    NORMAL("Normal"),
    SILENT("Silent"),
}

enum class HachimiSwingMode(override val tag: String) : Tagged {
    BOTH("Both"),
    MAINHAND("Mainhand"),
    OFFHAND("Offhand"),
    PACKET("Packet"),
    NONE("None"),
}

enum class HachimiBoxMode(override val tag: String) : Tagged {
    BOTH("Both"),
    FILL("Fill"),
    OUTLINE("Outline"),
    NONE("None"),
}

enum class HachimiSelectionMode(override val tag: String) : Tagged {
    ALL("All"),
    WHITELIST("Whitelist"),
    BLACKLIST("Blacklist"),
}

enum class HachimiRenderStyle(override val tag: String) : Tagged {
    SLIDER("Slider"),
    FADE("Fade"),
    OFF("Off"),
}

enum class HachimiTimingMode(override val tag: String) : Tagged {
    VANILLA("Vanilla"),
    SEQUENTIAL("Sequential"),
}

enum class HachimiCenterMode(override val tag: String) : Tagged {
    NEVER("Never"),
    ON_ACTIVATE("OnActivate"),
    ALWAYS("Always"),
}

enum class HachimiExtendMode(override val tag: String) : Tagged {
    DISABLE("Disable"),
    ALWAYS("Always"),
    MINING("Mining"),
}

enum class HachimiTargetSort(override val tag: String) : Tagged {
    LOWEST_DISTANCE("LowestDistance"),
    HIGHEST_DISTANCE("HighestDistance"),
    LOWEST_HEALTH("LowestHealth"),
    HIGHEST_HEALTH("HighestHealth"),
    CLOSEST_ANGLE("ClosestAngle"),
}

enum class HachimiEasing(override val tag: String) : Tagged {
    LINEAR("Linear"),
    QUAD_IN("QuadIn"),
    QUAD_OUT("QuadOut"),
    QUAD_IN_OUT("QuadInOut"),
    CUBIC_OUT("CubicOut"),
    QUART_OUT("QuartOut"),
    QUINT_OUT("QuintOut"),
    SINE_OUT("SineOut"),
    EXPO_OUT("ExpoOut"),
    CIRC_OUT("CircOut");

    fun apply(raw: Double): Double {
        val x = raw.coerceIn(0.0, 1.0)
        return when (this) {
            LINEAR -> x
            QUAD_IN -> x * x
            QUAD_OUT -> 1.0 - (1.0 - x) * (1.0 - x)
            QUAD_IN_OUT -> if (x < 0.5) 2.0 * x * x else 1.0 - (-2.0 * x + 2.0).pow(2.0) / 2.0
            CUBIC_OUT -> 1.0 - (1.0 - x).pow(3.0)
            QUART_OUT -> 1.0 - (1.0 - x).pow(4.0)
            QUINT_OUT -> 1.0 - (1.0 - x).pow(5.0)
            SINE_OUT -> sin(x * PI * 0.5)
            EXPO_OUT -> if (x >= 1.0) 1.0 else 1.0 - 2.0.pow(-10.0 * x)
            CIRC_OUT -> sqrt(max(0.0, 1.0 - (x - 1.0).pow(2.0)))
        }
    }
}

// ---------------------------------------------------------------------------
// Async Executor
// ---------------------------------------------------------------------------

object HachimiExecutor {
    private val pool: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Hachimi-Calc").apply { isDaemon = true }
    }

    fun submit(task: () -> Unit) {
        pool.execute {
            try {
                task()
            } catch (_: Throwable) {
                // Swallow concurrent world snapshot races from client chunk updates
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Shared Break & Totem-Pop Tracker (OpenHachimi BreakManager)
// ---------------------------------------------------------------------------

object HachimiTracker : EventListener {

    data class BreakEntry(
        val breakerId: Int,
        val pos: BlockPos,
        val stage: Int,
        val startedMs: Long,
        val updatedMs: Long,
    )

    private val activeBreaks = ConcurrentHashMap<Long, BreakEntry>()
    private val lastTotemPopMs = ConcurrentHashMap<UUID, Long>()
    private val lastDamageTickMs = ConcurrentHashMap<Int, Long>()

    @Volatile
    var lastSwapMs: Long = 0L

    @Volatile
    var lastTeleportMs: Long = 0L

    @Volatile
    var lastServerX: Double = Double.NaN

    @Volatile
    var lastServerY: Double = Double.NaN

    @Volatile
    var lastServerZ: Double = Double.NaN

    override val running: Boolean get() = true

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (event.origin == TransferOrigin.OUTGOING) {
            when (val out = event.packet) {
                is ServerboundSetCarriedItemPacket -> {
                    lastSwapMs = System.currentTimeMillis()
                }
                is ServerboundMovePlayerPacket -> {
                    if (out.hasPosition()) {
                        lastServerX = out.getX(lastServerX)
                        lastServerY = out.getY(lastServerY)
                        lastServerZ = out.getZ(lastServerZ)
                    }
                }
            }
            return@handler
        }

        val now = System.currentTimeMillis()
        when (val pkt = event.packet) {
            is ClientboundPlayerPositionPacket -> {
                lastTeleportMs = now
            }

            is ClientboundBlockDestructionPacket -> {
                val key = pkt.pos.asLong()
                val progress = pkt.progress
                if (progress !in 0..9) {
                    val cur = activeBreaks[key]
                    if (cur != null && cur.breakerId == pkt.id) {
                        activeBreaks.remove(key)
                    }
                } else {
                    val prev = activeBreaks[key]
                    val started = if (prev != null && prev.breakerId == pkt.id && progress >= prev.stage) {
                        prev.startedMs
                    } else {
                        now
                    }
                    activeBreaks[key] = BreakEntry(pkt.id, pkt.pos.immutable(), progress, started, now)
                }
            }

            is ClientboundEntityEventPacket -> {
                val level = mc.level ?: return@handler
                val entity = pkt.getEntity(level) ?: return@handler
                when (pkt.eventId.toInt()) {
                    35 -> lastTotemPopMs[entity.uuid] = now // Totem of Undying pop
                    2 -> lastDamageTickMs[entity.id] = now  // Hurt animation
                }
            }
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val now = System.currentTimeMillis()
        val level = mc.level
        val iter = activeBreaks.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next().value
            if (now - e.updatedMs > 4000L || (level != null && level.getBlockState(e.pos).isAir)) {
                iter.remove()
            }
        }
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        activeBreaks.clear()
        lastTotemPopMs.clear()
        lastDamageTickMs.clear()
        lastServerX = Double.NaN
        lastServerY = Double.NaN
        lastServerZ = Double.NaN
    }

    /** Exact OpenHachimi `AntiCheatManager.Uh(ms)`. */
    fun passedSinceTeleport(windowMs: Long): Boolean {
        return System.currentTimeMillis() - lastTeleportMs >= windowMs
    }

    fun serverX(): Double = if (lastServerX.isNaN()) mc.player?.x ?: 0.0 else lastServerX
    fun serverY(): Double = if (lastServerY.isNaN()) mc.player?.y ?: 0.0 else lastServerY
    fun serverZ(): Double = if (lastServerZ.isNaN()) mc.player?.z ?: 0.0 else lastServerZ

    fun isEnemyMining(pos: BlockPos, selfId: Int = mc.player?.id ?: -1): Boolean {
        val e = activeBreaks[pos.asLong()] ?: return false
        return e.breakerId != selfId && System.currentTimeMillis() - e.updatedMs <= 3000L
    }

    fun isAnyMining(pos: BlockPos, includeSelfSpeedMine: Boolean = true): Boolean {
        if (includeSelfSpeedMine && ModuleSpeedMine.isMining(pos)) return true
        val e = activeBreaks[pos.asLong()] ?: return false
        return System.currentTimeMillis() - e.updatedMs <= 3000L
    }

    /** Approximate 0..1 progress of either SpeedMine or enemy ClientboundBlockDestructionPacket. */
    fun getMiningProgress(pos: BlockPos): Float {
        var best = 0f
        if (ModuleSpeedMine.isPrimaryMining(pos)) {
            best = max(best, ModuleSpeedMine.primaryProgress)
        }
        if (ModuleSpeedMine.isSecondaryMining(pos)) {
            best = max(best, ModuleSpeedMine.secondaryProgress)
        }
        val e = activeBreaks[pos.asLong()]
        if (e != null && System.currentTimeMillis() - e.updatedMs <= 3000L) {
            best = max(best, (e.stage + 1) / 10f)
        }
        return best.coerceIn(0f, 1.5f)
    }

    fun poppedWithin(entity: Entity, windowMs: Long): Boolean {
        val t = lastTotemPopMs[entity.uuid] ?: return false
        return System.currentTimeMillis() - t <= windowMs
    }

    fun canTakeDamageTick(entity: LivingEntity): Boolean {
        if (entity.hurtTime <= 1) return true
        val t = lastDamageTickMs[entity.id] ?: return entity.hurtTime <= 2
        return System.currentTimeMillis() - t >= 450L
    }

    fun ensureInitialized() {
        // Accessing the singleton initializes and registers all event handlers via EventListener.
    }
}

// ---------------------------------------------------------------------------
// Rotations & Timing Utilities
// ---------------------------------------------------------------------------

object HachimiRotation {

    fun compute(from: Vec3, to: Vec3): Rotation {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val dz = to.z - from.z
        val horiz = hypot(dx, dz)
        val yaw = (Math.toDegrees(atan2(dz, dx)) - 90.0).toFloat()
        val pitch = (-Math.toDegrees(atan2(dy, horiz))).toFloat().coerceIn(-90f, 90f)
        return Rotation(Mth.wrapDegrees(yaw), pitch)
    }

    fun angleDiff(a: Float, b: Float): Float = Mth.wrapDegrees(b - a)

    fun stepYaw(current: Rotation, target: Rotation, maxStepDeg: Float): Pair<Rotation, Boolean> {
        if (maxStepDeg >= 180f) return target to true
        val dy = angleDiff(current.yaw, target.yaw)
        val step = maxStepDeg.coerceAtLeast(1f)
        return if (abs(dy) <= step) {
            target to true
        } else {
            val nextYaw = Mth.wrapDegrees(current.yaw + dy.coerceIn(-step, step))
            val ratio = (step / abs(dy)).coerceIn(0f, 1f)
            val nextPitch = (current.pitch + (target.pitch - current.pitch) * ratio).coerceIn(-90f, 90f)
            Rotation(nextYaw, nextPitch) to false
        }
    }

    fun serverYawPitch(): Rotation {
        val sr = RotationManager.serverRotation
        return Rotation(sr.yaw, sr.pitch)
    }

    fun applyNormal(rot: Rotation, provider: EventListener, priority: Priority = Priority.IMPORTANT_FOR_PLAYER_LIFE) {
        RotationManager.setRotationTarget(
            RotationTarget(rotation = rot, ticksUntilReset = 1),
            priority,
            provider,
        )
    }

    fun sendPacketRot(rot: Rotation) {
        network.send(
            ServerboundMovePlayerPacket.Rot(
                rot.yaw,
                rot.pitch,
                player.onGround(),
                player.horizontalCollision,
            ),
        )
    }

    fun sendGrimFull(rot: Rotation) {
        network.send(
            ServerboundMovePlayerPacket.PosRot(
                player.x,
                player.y,
                player.z,
                rot.yaw,
                rot.pitch,
                player.onGround(),
                player.horizontalCollision,
            ),
        )
    }

    fun restoreGrim() {
        val back = RotationManager.currentRotation ?: Rotation(player.yRot, player.xRot)
        sendGrimFull(back)
    }

    /** Exact OpenHachimi `MovementTracker.Mj(yaw, pitch)` using last sent server position. */
    fun sendGrimFullAtServerPos(rot: Rotation) {
        network.send(
            ServerboundMovePlayerPacket.PosRot(
                HachimiTracker.serverX(),
                HachimiTracker.serverY(),
                HachimiTracker.serverZ(),
                rot.yaw,
                rot.pitch,
                player.onGround(),
                player.horizontalCollision,
            ),
        )
    }

    /** Exact OpenHachimi `MovementTracker.Mk()` restoring last server yaw/pitch at last server pos. */
    fun restoreGrimAtServerPos() {
        val sr = serverYawPitch()
        sendGrimFullAtServerPos(sr)
    }

    fun centerPlayer() {
        val cx = floor(player.x) + 0.5
        val cz = floor(player.z) + 0.5
        if (abs(player.x - cx) < 0.05 && abs(player.z - cz) < 0.05) return
        player.setPos(cx, player.y, cz)
        player.setDeltaMovement(0.0, player.deltaMovement.y, 0.0)
        network.send(
            ServerboundMovePlayerPacket.Pos(
                cx,
                player.y,
                cz,
                player.onGround(),
                player.horizontalCollision,
            ),
        )
    }

    fun getPingMs(): Int {
        val info = network.getPlayerInfo(player.uuid) ?: return 0
        return info.latency
    }
}

// ---------------------------------------------------------------------------
// Inventory & Silent Swapping
// ---------------------------------------------------------------------------

object HachimiInventory {

    /** Converts Player Inventory slot (0..8 hotbar, 9..35 main) to InventoryMenu slot id. */
    fun toMenuSlot(invSlot: Int): Int = if (invSlot in 0..8) invSlot + 36 else invSlot

    fun findItem(item: Item, hotbarOnly: Boolean): Int {
        val inv = player.inventory
        val limit = if (hotbarOnly) 9 else 36
        val selected = inv.getSelectedSlot()
        if (selected in 0..8 && inv.getItem(selected).item == item) return selected
        for (i in 0 until limit) {
            if (inv.getItem(i).item == item) return i
        }
        return -1
    }

    fun findBlock(allowed: Set<Block>, hotbarOnly: Boolean): Int {
        val inv = player.inventory
        val limit = if (hotbarOnly) 9 else 36
        val selected = inv.getSelectedSlot()
        if (selected in 0..8) {
            val st = inv.getItem(selected)
            if (st.item is BlockItem && (st.item as BlockItem).block in allowed) return selected
        }
        for (i in 0 until limit) {
            val st = inv.getItem(i)
            val bi = st.item as? BlockItem ?: continue
            if (bi.block in allowed) return i
        }
        return -1
    }

    fun findNonItemHotbar(excluded: Item): Int {
        val inv = player.inventory
        val selected = inv.getSelectedSlot()
        if (selected in 0..8 && inv.getItem(selected).item != excluded) return selected
        for (i in 0 until 9) {
            if (inv.getItem(i).item != excluded) return i
        }
        return -1
    }

    fun findNonItem(excluded: Item, hotbarOnly: Boolean): Int {
        val inv = player.inventory
        val selected = inv.getSelectedSlot()
        if (selected in 0..8 && inv.getItem(selected).item != excluded) return selected
        val limit = if (hotbarOnly) 9 else 36
        for (i in 0 until limit) {
            if (inv.getItem(i).item != excluded) return i
        }
        return -1
    }

    fun holdingItem(item: Item): InteractionHand? = when {
        player.mainHandItem.item == item -> InteractionHand.MAIN_HAND
        player.offhandItem.item == item -> InteractionHand.OFF_HAND
        else -> null
    }

    fun isHotbarOnly(action: HachimiSwapAction): Boolean = action == HachimiSwapAction.HOTBAR

    inline fun <T> withSlot(
        slot: Int,
        action: HachimiSwapAction,
        silent: Boolean,
        block: () -> T,
    ): T {
        val inv = player.inventory
        val prev = inv.getSelectedSlot()
        if (slot < 0 || slot == prev) {
            return block()
        }

        if (slot in 0..8 && action == HachimiSwapAction.HOTBAR) {
            if (silent) {
                network.send(ServerboundSetCarriedItemPacket(slot))
                HachimiTracker.lastSwapMs = System.currentTimeMillis()
                try {
                    return block()
                } finally {
                    network.send(ServerboundSetCarriedItemPacket(prev))
                }
            } else {
                inv.setSelectedSlot(slot)
                network.send(ServerboundSetCarriedItemPacket(slot))
                HachimiTracker.lastSwapMs = System.currentTimeMillis()
                return block()
            }
        }

        // For SCREEN or PICK (or non-hotbar slot in 9..35):
        // Note: MC 1.21.4+ replaced ServerboundPickItemPacket(slot) with block/entity pick;
        // ContainerInput.SWAP cleanly swaps any main/hotbar slot with the current hotbar slot.
        if (slot in 0..8 && !silent) {
            inv.setSelectedSlot(slot)
            network.send(ServerboundSetCarriedItemPacket(slot))
            HachimiTracker.lastSwapMs = System.currentTimeMillis()
            return block()
        }

        val menu = player.inventoryMenu
        val menuSlot = toMenuSlot(slot)
        interaction.handleContainerInput(menu.containerId, menuSlot, prev, ContainerInput.SWAP, player)
        HachimiTracker.lastSwapMs = System.currentTimeMillis()
        return try {
            block()
        } finally {
            if (silent) {
                interaction.handleContainerInput(menu.containerId, menuSlot, prev, ContainerInput.SWAP, player)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Block Placement, Swing, Breaking & BFS Support
// ---------------------------------------------------------------------------

object HachimiBlock {

    /** OpenHachimi BoxUtils.b cardinal order: NORTH, WEST, EAST, SOUTH. */
    @JvmField
    val CARDINALS: Array<Direction> = arrayOf(
        Direction.NORTH,
        Direction.WEST,
        Direction.EAST,
        Direction.SOUTH,
    )

    fun swing(mode: HachimiSwingMode, defaultHand: InteractionHand = InteractionHand.MAIN_HAND, punch: Boolean = true) {
        when (mode) {
            HachimiSwingMode.NONE -> return
            HachimiSwingMode.PACKET -> {
                if (punch) network.send(ServerboundPunchPacket.INSTANCE)
            }
            HachimiSwingMode.MAINHAND -> doSwing(InteractionHand.MAIN_HAND, punch)
            HachimiSwingMode.OFFHAND -> doSwing(InteractionHand.OFF_HAND, punch)
            HachimiSwingMode.BOTH -> doSwing(defaultHand, punch)
        }
    }

    private fun doSwing(hand: InteractionHand, punch: Boolean) {
        val stack = player.getItemInHand(hand)
        val anim = if (punch) stack.attackAnimation else stack.interactAnimation
        player.swing(hand, anim, false)
        if (punch) {
            network.send(ServerboundPunchPacket.INSTANCE)
        }
    }

    fun isInteractive(block: Block): Boolean =
        block is BaseEntityBlock ||
            block is CraftingTableBlock ||
            block is AnvilBlock ||
            block is BedBlock ||
            block is DoorBlock ||
            block is TrapDoorBlock ||
            block is FenceGateBlock ||
            block is ButtonBlock ||
            block is LeverBlock ||
            block is NoteBlock ||
            block is RespawnAnchorBlock ||
            block is GrindstoneBlock ||
            block is LoomBlock ||
            block is CartographyTableBlock ||
            block is SmithingTableBlock ||
            block is StonecutterBlock ||
            block == Blocks.ENDER_CHEST ||
            block == Blocks.BEACON ||
            block == Blocks.ENCHANTING_TABLE ||
            block == Blocks.BREWING_STAND

    fun isReplaceable(level: ClientLevel, pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return state.isAir || state.canBeReplaced()
    }

    fun isSolidSupport(level: ClientLevel, pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return !state.isAir && !state.canBeReplaced() && !state.getShape(level, pos).isEmpty
    }

    /** Finds a neighbor (clickPos, face) to place a block into [pos]. */
    fun findPlaceHit(level: ClientLevel, pos: BlockPos, airPlace: Boolean): Pair<BlockPos, Direction>? {
        val eye = player.eyePosition
        var best: Pair<BlockPos, Direction>? = null
        var bestDist = Double.MAX_VALUE
        for (dir in Direction.entries) {
            val neighbor = pos.relative(dir)
            if (!isSolidSupport(level, neighbor)) continue
            val face = dir.opposite
            val hitVec = Vec3(
                neighbor.x + 0.5 + face.stepX * 0.5,
                neighbor.y + 0.5 + face.stepY * 0.5,
                neighbor.z + 0.5 + face.stepZ * 0.5,
            )
            val d = eye.distanceToSqr(hitVec)
            if (d < bestDist) {
                bestDist = d
                best = neighbor to face
            }
        }
        if (best != null) return best
        return if (airPlace) pos to Direction.DOWN else null
    }

    fun findSupportChain(
        level: ClientLevel,
        target: BlockPos,
        maxDepth: Int,
        range: Double,
        airPlace: Boolean,
    ): List<BlockPos> {
        if (!isReplaceable(level, target)) return emptyList()
        val eye = player.eyePosition
        val rangeSq = range * range
        if (eye.distanceToSqr(Vec3.atCenterOf(target)) > rangeSq) return emptyList()
        if (findPlaceHit(level, target, airPlace) != null) return listOf(target)
        if (maxDepth <= 0) return emptyList()

        val visited = HashSet<BlockPos>()
        val parent = HashMap<BlockPos, BlockPos>()
        val depthMap = HashMap<BlockPos, Int>()
        val queue = ArrayDeque<BlockPos>()
        visited.add(target)
        depthMap[target] = 0
        queue.add(target)

        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val d = depthMap[cur] ?: 0
            if (d >= maxDepth) continue
            for (dir in Direction.entries) {
                val nxt = cur.relative(dir)
                if (!visited.add(nxt)) continue
                if (!level.isInWorldBounds(nxt)) continue
                if (!isReplaceable(level, nxt)) continue
                if (eye.distanceToSqr(Vec3.atCenterOf(nxt)) > rangeSq) continue
                parent[nxt] = cur
                depthMap[nxt] = d + 1
                if (findPlaceHit(level, nxt, false) != null && !isBlockedByLiving(level, nxt)) {
                    // Build order: nxt -> ... -> target
                    val chain = ArrayList<BlockPos>()
                    var node: BlockPos? = nxt
                    while (node != null) {
                        chain.add(node)
                        node = parent[node]
                    }
                    return chain
                }
                queue.add(nxt)
            }
        }
        return emptyList()
    }

    fun isBlockedByLiving(level: ClientLevel, pos: BlockPos): Boolean {
        val box = AABB(pos)
        for (entity in level.entitiesForRendering()) {
            if (!entity.isAlive || entity.isSpectator) continue
            if (entity is LivingEntity && entity.boundingBox.intersects(box)) return true
        }
        return false
    }

    fun isBlockedByAnyEntity(level: ClientLevel, pos: BlockPos, ignoreCrystals: Boolean = false): Boolean {
        val box = AABB(pos)
        for (entity in level.entitiesForRendering()) {
            if (!entity.isAlive || entity.isSpectator) continue
            if (!entity.blocksBuilding) continue
            if (ignoreCrystals && entity is EndCrystal) continue
            if (entity.boundingBox.intersects(box)) return true
        }
        return false
    }

    fun placeBlock(
        pos: BlockPos,
        slot: Int,
        swapAction: HachimiSwapAction,
        rotate: Boolean,
        airPlace: Boolean,
        swingMode: HachimiSwingMode = HachimiSwingMode.BOTH,
        silent: Boolean = true,
        grimRotate: Boolean = false,
        provider: EventListener? = null,
        overrideRotation: Rotation? = null,
        hand: InteractionHand = InteractionHand.MAIN_HAND,
    ): Boolean {
        val level = mc.level ?: return false
        if (!isReplaceable(level, pos)) return false
        val (clickPos, face) = findPlaceHit(level, pos, airPlace) ?: return false
        val hitVec = Vec3(
            clickPos.x + 0.5 + face.stepX * 0.5,
            clickPos.y + 0.5 + face.stepY * 0.5,
            clickPos.z + 0.5 + face.stepZ * 0.5,
        )
        val rot = overrideRotation ?: HachimiRotation.compute(player.eyePosition, hitVec)
        val needSneak = isInteractive(level.getBlockState(clickPos).block) && !player.isShiftKeyDown

        if (rotate || overrideRotation != null) {
            if (grimRotate) {
                HachimiRotation.sendGrimFull(rot)
            } else {
                HachimiRotation.sendPacketRot(rot)
                if (provider != null) HachimiRotation.applyNormal(rot, provider)
            }
        }

        if (needSneak) {
            sendSneakPacket(true)
        }

        val hit = BlockHitResult(hitVec, face, clickPos, false)
        val doInteract = {
            interaction.startPrediction(level) { sequence ->
                ServerboundUseItemOnPacket(hand, hit, sequence)
            }
            swing(swingMode, hand, punch = false)
        }

        if (hand == InteractionHand.OFF_HAND) {
            doInteract()
        } else {
            HachimiInventory.withSlot(slot, swapAction, silent) {
                doInteract()
            }
        }

        if (needSneak) {
            sendSneakPacket(false)
        }
        if ((rotate || overrideRotation != null) && grimRotate) {
            HachimiRotation.restoreGrim()
        }
        return true
    }

    fun sendSneakPacket(sneak: Boolean) {
        val cur = player.input.keyPresses
        network.send(
            ServerboundPlayerInputPacket(
                Input(cur.forward, cur.backward, cur.left, cur.right, cur.jump, sneak, cur.sprint),
            ),
        )
    }

    fun attackCrystal(
        crystal: EndCrystal,
        rotate: Boolean,
        swingMode: HachimiSwingMode = HachimiSwingMode.BOTH,
        grimRotate: Boolean = false,
        provider: EventListener? = null,
    ) {
        if (rotate) {
            val rot = HachimiRotation.compute(player.eyePosition, crystal.boundingBox.center)
            if (grimRotate) {
                HachimiRotation.sendGrimFull(rot)
            } else {
                HachimiRotation.sendPacketRot(rot)
                if (provider != null) HachimiRotation.applyNormal(rot, provider)
            }
        }
        network.send(ServerboundAttackPacket(crystal.id))
        swing(swingMode, InteractionHand.MAIN_HAND, punch = true)
        if (rotate && grimRotate) {
            HachimiRotation.restoreGrim()
        }
    }

    /** Exact OpenHachimi `BlockUtils.a_` blast-resistant block set. */
    private val BLAST_RESISTANT_BLOCKS: Set<Block> = setOf(
        Blocks.OBSIDIAN,
        Blocks.CRYING_OBSIDIAN,
        Blocks.ANCIENT_DEBRIS,
        Blocks.NETHERITE_BLOCK,
        Blocks.RESPAWN_ANCHOR,
        Blocks.ANVIL,
        Blocks.ENCHANTING_TABLE,
        Blocks.ENDER_CHEST,
        Blocks.BEACON,
    )

    fun isBlastResistant(level: ClientLevel, pos: BlockPos): Boolean =
        level.getBlockState(pos).block in BLAST_RESISTANT_BLOCKS

    /** Exact OpenHachimi `BlockUtils.TO` / `TP` (non-air with hardness -1 or 100). */
    fun isUnbreakableExact(level: ClientLevel, pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        if (state.isAir) return false
        val hardness = state.getDestroySpeed(level, pos)
        return hardness == -1.0f || hardness == 100.0f
    }

    fun isUnbreakable(level: ClientLevel, pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return state.isAir || state.getDestroySpeed(level, pos) < 0f
    }

    /** Exact OpenHachimi/vanilla per-tick break delta for [stack] on [state] at [pos]. */
    fun calcBreakDelta(
        level: ClientLevel,
        state: BlockState,
        pos: BlockPos,
        stack: ItemStack,
        checkGround: Boolean = true,
        checkFly: Boolean = true,
    ): Float {
        val hardness = state.getDestroySpeed(level, pos)
        if (hardness < 0f) return 0f
        if (hardness == 0f) return 1f

        val harvestable = !state.requiresCorrectToolForDrops() || stack.isCorrectToolForDrops(state)
        var speed = stack.getDestroySpeed(state)
        if (speed > 1f) {
            val eff = stack.getEnchantment(Enchantments.EFFICIENCY)
            if (eff > 0 && !stack.isEmpty) {
                speed += (eff * eff + 1).toFloat()
            }
        }

        val haste = player.getEffect(MobEffects.HASTE)
        if (haste != null) {
            speed *= 1f + (haste.amplifier + 1) * 0.2f
        }
        val fatigue = player.getEffect(MobEffects.MINING_FATIGUE)
        if (fatigue != null) {
            speed *= when (fatigue.amplifier) {
                0 -> 0.3f
                1 -> 0.09f
                2 -> 0.0027f
                else -> 0.00081f
            }
        }

        if (player.isEyeInFluid(FluidTags.WATER)) {
            val head = player.getItemBySlot(EquipmentSlot.HEAD)
            if (head.getEnchantment(Enchantments.AQUA_AFFINITY) <= 0) {
                speed *= 0.2f
            }
        }

        if (checkGround && !player.onGround()) {
            speed *= 0.2f
        }
        if (checkFly && player.abilities.flying) {
            speed *= 0.2f
        }

        val divisor = if (harvestable) 30f else 100f
        return (speed / hardness / divisor).coerceAtLeast(0f)
    }

    fun findBestToolSlot(level: ClientLevel, state: BlockState, pos: BlockPos, hotbarOnly: Boolean): Int {
        val inv = player.inventory
        val limit = if (hotbarOnly) 9 else 36
        var bestSlot = inv.getSelectedSlot()
        var bestDelta = calcBreakDelta(level, state, pos, inv.getItem(bestSlot), checkGround = false, checkFly = false)
        for (i in 0 until limit) {
            val st = inv.getItem(i)
            val d = calcBreakDelta(level, state, pos, st, checkGround = false, checkFly = false)
            if (d > bestDelta + 1e-6f) {
                bestDelta = d
                bestSlot = i
            }
        }
        return bestSlot
    }

    fun matchesSelection(
        block: Block,
        mode: HachimiSelectionMode,
        whitelist: Set<Block>,
        blacklist: Set<Block>,
    ): Boolean = when (mode) {
        HachimiSelectionMode.ALL -> true
        HachimiSelectionMode.WHITELIST -> block in whitelist
        HachimiSelectionMode.BLACKLIST -> block !in blacklist
    }

    fun estimateBreakTicks(delta: Float): Int {
        if (delta <= 1e-6f) return Int.MAX_VALUE
        return ceil(1.0 / delta.toDouble()).toInt()
    }
}

// ---------------------------------------------------------------------------
// Vanilla 3D Explosion Exposure & Damage Calculation (OpenHachimi Vec3dEntityUtils)
// ---------------------------------------------------------------------------

object HachimiDamage {

    private val ARMOR_SLOTS = arrayOf(
        EquipmentSlot.HEAD,
        EquipmentSlot.CHEST,
        EquipmentSlot.LEGS,
        EquipmentSlot.FEET,
    )

    fun extrapolateBox(entity: Entity, ticks: Int, level: ClientLevel): AABB {
        val base = entity.boundingBox
        if (ticks <= 0) return base
        var vx = entity.x - entity.xOld
        var vy = entity.y - entity.yOld
        var vz = entity.z - entity.zOld
        if (vx == 0.0 && vy == 0.0 && vz == 0.0) {
            val dm = entity.deltaMovement
            vx = dm.x
            vy = if (entity.onGround()) 0.0 else dm.y
            vz = dm.z
        }
        var cur = base
        for (i in 0 until ticks) {
            val nextX = cur.move(vx, 0.0, 0.0)
            if (!collidesSolid(level, nextX)) cur = nextX else vx = 0.0
            val nextZ = cur.move(0.0, 0.0, vz)
            if (!collidesSolid(level, nextZ)) cur = nextZ else vz = 0.0
            val nextY = cur.move(0.0, vy, 0.0)
            if (!collidesSolid(level, nextY)) {
                cur = nextY
                vy = (vy - 0.08) * 0.98
            } else {
                vy = 0.0
            }
        }
        return cur
    }

    private fun collidesSolid(level: ClientLevel, box: AABB): Boolean {
        val minX = floor(box.minX + 1e-4).toInt()
        val maxX = floor(box.maxX - 1e-4).toInt()
        val minY = floor(box.minY + 1e-4).toInt()
        val maxY = floor(box.maxY - 1e-4).toInt()
        val minZ = floor(box.minZ + 1e-4).toInt()
        val maxZ = floor(box.maxZ - 1e-4).toInt()
        val cursor = BlockPos.MutableBlockPos()
        for (x in minX..maxX) {
            for (y in minY..maxY) {
                for (z in minZ..maxZ) {
                    cursor.set(x, y, z)
                    val st = level.getBlockState(cursor)
                    if (st.isAir) continue
                    val shape = st.getCollisionShape(level, cursor)
                    if (!shape.isEmpty && shape.bounds().move(x.toDouble(), y.toDouble(), z.toDouble()).intersects(box)) {
                        return true
                    }
                }
            }
        }
        return false
    }

    fun canSee(level: ClientLevel, from: Vec3, to: Vec3, ignorePos: BlockPos? = null): Boolean {
        val hit = raycastBlocks(level, from, to, ignorePos, ignoreTerrain = false, virtualObsidian = null)
        return hit == HitResult.Type.MISS
    }

    private fun raycastBlocks(
        level: ClientLevel,
        from: Vec3,
        to: Vec3,
        ignorePos: BlockPos?,
        ignoreTerrain: Boolean,
        virtualObsidian: BlockPos?,
    ): HitResult.Type {
        return BlockGetter.traverseBlocks(
            from,
            to,
            Unit,
            { _, pos ->
                if (ignorePos != null && pos == ignorePos) return@traverseBlocks null
                if (virtualObsidian != null && pos == virtualObsidian) {
                    val shape = Blocks.OBSIDIAN.defaultBlockState().getShape(level, pos)
                    if (shape.clip(from, to, pos) != null) return@traverseBlocks HitResult.Type.BLOCK
                    return@traverseBlocks null
                }
                val state = level.getBlockState(pos)
                if (state.isAir) return@traverseBlocks null
                if (ignoreTerrain && state.block.explosionResistance < 600f) return@traverseBlocks null
                val shape = state.getCollisionShape(level, pos)
                if (shape.isEmpty) return@traverseBlocks null
                if (shape.clip(from, to, pos) != null) HitResult.Type.BLOCK else null
            },
            { HitResult.Type.MISS },
        )
    }

    fun calcExposure(
        level: ClientLevel,
        source: Vec3,
        box: AABB,
        ignorePos: BlockPos? = null,
        blockDestruction: Boolean = false,
        virtualObsidian: BlockPos? = null,
    ): Float {
        val dx = box.xsize
        val dy = box.ysize
        val dz = box.zsize
        val stepX = 1.0 / (dx * 2.0 + 1.0)
        val stepY = 1.0 / (dy * 2.0 + 1.0)
        val stepZ = 1.0 / (dz * 2.0 + 1.0)
        if (stepX < 0.0 || stepY < 0.0 || stepZ < 0.0) return 0f

        val offsetX = (1.0 - floor(1.0 / stepX) * stepX) * 0.5
        val offsetZ = (1.0 - floor(1.0 / stepZ) * stepZ) * 0.5

        var visible = 0
        var total = 0
        var rx = 0.0
        while (rx <= 1.0 + 1e-6) {
            var ry = 0.0
            while (ry <= 1.0 + 1e-6) {
                var rz = 0.0
                while (rz <= 1.0 + 1e-6) {
                    val px = Mth.lerp(rx.coerceAtMost(1.0), box.minX, box.maxX) + offsetX
                    val py = Mth.lerp(ry.coerceAtMost(1.0), box.minY, box.maxY)
                    val pz = Mth.lerp(rz.coerceAtMost(1.0), box.minZ, box.maxZ) + offsetZ
                    if (raycastBlocks(level, Vec3(px, py, pz), source, ignorePos, blockDestruction, virtualObsidian) == HitResult.Type.MISS) {
                        visible++
                    }
                    total++
                    rz += stepZ
                }
                ry += stepY
            }
            rx += stepX
        }
        return if (total == 0) 0f else visible.toFloat() / total.toFloat()
    }

    /**
     * Explosion damage calculation matching vanilla & OpenHachimi:
     * - Crystal: [power] = 6f (diameter = 12f)
     * - Respawn Anchor: [power] = 5f -> diameter 10f (OpenHachimi passes 10f as double-radius!)
     */
    fun explosionDamage(
        level: ClientLevel,
        explosionPos: Vec3,
        diameter: Float,
        target: LivingEntity,
        targetBox: AABB = target.boundingBox,
        assumeBestArmor: Boolean = false,
        blockDestruction: Boolean = false,
        ignorePos: BlockPos? = null,
        virtualObsidian: BlockPos? = null,
    ): Float {
        if (!target.isAlive) return 0f
        if (target is Player && (target.isCreative || target.isSpectator)) return 0f
        if (level.difficulty == Difficulty.PEACEFUL && target is Player) return 0f

        val center = Vec3(
            (targetBox.minX + targetBox.maxX) * 0.5,
            targetBox.minY,
            (targetBox.minZ + targetBox.maxZ) * 0.5,
        )
        val distRatio = center.distanceTo(explosionPos) / diameter.toDouble()
        if (distRatio > 1.0) return 0f

        val exposure = calcExposure(level, explosionPos, targetBox, ignorePos, blockDestruction, virtualObsidian)
        val impact = (1.0 - distRatio) * exposure.toDouble()
        var damage = floor((impact * impact + impact) / 2.0 * 7.0 * diameter.toDouble() + 1.0).toFloat()

        if (target is Player) {
            damage = when (level.difficulty) {
                Difficulty.PEACEFUL -> 0f
                Difficulty.EASY -> min(damage / 2f + 1f, damage)
                Difficulty.NORMAL -> damage
                Difficulty.HARD -> damage * 1.5f
            }
        }
        if (damage <= 0f) return 0f

        val source = level.damageSources().explosion(null)
        val armor = if (assumeBestArmor) 20f else target.armorValue.toFloat()
        val toughness = if (assumeBestArmor) {
            12f
        } else {
            target.getAttributeValue(Attributes.ARMOR_TOUGHNESS).toFloat()
        }
        damage = CombatRules.getDamageAfterAbsorb(target, damage, source, armor, toughness)

        val res = target.getEffect(MobEffects.RESISTANCE)
        if (res != null) {
            damage *= max(0f, 1f - (res.amplifier + 1) * 0.2f)
        }
        if (damage <= 0f) return 0f

        var epf = 0
        if (assumeBestArmor) {
            epf = 20 // legs BlastProt IV (8) + 3x Prot IV (12) = 20
        } else {
            for (slot in ARMOR_SLOTS) {
                val stack = target.getItemBySlot(slot)
                if (stack.isEmpty) continue
                epf += stack.getEnchantment(Enchantments.PROTECTION)
                epf += stack.getEnchantment(Enchantments.BLAST_PROTECTION) * 2
            }
        }
        if (epf > 0) {
            damage = CombatRules.getDamageAfterMagicAbsorb(damage, min(epf, 20).toFloat())
        }
        return max(0f, damage)
    }

    fun crystalDamage(
        level: ClientLevel,
        crystalPos: Vec3,
        target: LivingEntity,
        targetBox: AABB = target.boundingBox,
        assumeBestArmor: Boolean = false,
        blockDestruction: Boolean = false,
        ignorePos: BlockPos? = null,
        virtualObsidian: BlockPos? = null,
    ): Float = explosionDamage(
        level = level,
        explosionPos = crystalPos,
        diameter = 12f,
        target = target,
        targetBox = targetBox,
        assumeBestArmor = assumeBestArmor,
        blockDestruction = blockDestruction,
        ignorePos = ignorePos,
        virtualObsidian = virtualObsidian,
    )

    fun anchorDamage(
        level: ClientLevel,
        anchorPos: BlockPos,
        target: LivingEntity,
        targetBox: AABB = target.boundingBox,
        assumeBestArmor: Boolean = false,
        blockDestruction: Boolean = false,
    ): Float = explosionDamage(
        level = level,
        explosionPos = Vec3.atCenterOf(anchorPos),
        diameter = 10f,
        target = target,
        targetBox = targetBox,
        assumeBestArmor = assumeBestArmor,
        blockDestruction = blockDestruction,
        ignorePos = anchorPos,
    )

    fun totalHealth(entity: LivingEntity): Float = entity.health + entity.absorptionAmount

    fun isNaked(playerEntity: Player): Boolean {
        for (slot in ARMOR_SLOTS) {
            if (!playerEntity.getItemBySlot(slot).isEmpty) return false
        }
        return true
    }

    fun hasLowArmor(entity: LivingEntity, thresholdPercent: Int): Boolean {
        if (thresholdPercent <= 0) return false
        for (slot in ARMOR_SLOTS) {
            val st = entity.getItemBySlot(slot)
            if (st.isEmpty || !st.isDamageableItem || st.maxDamage <= 0) continue
            val pct = ((st.maxDamage - st.damageValue) * 100f / st.maxDamage.toFloat())
            if (pct <= thresholdPercent) return true
        }
        return false
    }

    fun isValidTarget(
        entity: Entity,
        self: Player,
        range: Double,
        players: Boolean,
        monsters: Boolean,
        neutrals: Boolean,
        animals: Boolean,
        shulkers: Boolean = false,
        ignoreNakeds: Boolean = false,
    ): Boolean {
        if (entity === self || entity !is LivingEntity) return false
        if (!entity.isAlive || entity.isSpectator) return false
        if (entity.distanceToSqr(self) > range * range) return false
        return when (entity) {
            is Player -> {
                if (!players) false
                else if (entity.isCreative || FriendManager.isFriend(entity)) false
                else !(ignoreNakeds && isNaked(entity))
            }
            is Shulker -> shulkers || monsters
            is NeutralMob -> neutrals
            is Monster -> monsters
            is Animal -> animals
            else -> false
        }
    }

    fun sortTargets(targets: List<LivingEntity>, self: Player, mode: HachimiTargetSort): List<LivingEntity> {
        val eye = self.eyePosition
        val selfYaw = self.yRot
        return when (mode) {
            HachimiTargetSort.LOWEST_DISTANCE -> targets.sortedBy { it.distanceToSqr(self) }
            HachimiTargetSort.HIGHEST_DISTANCE -> targets.sortedByDescending { it.distanceToSqr(self) }
            HachimiTargetSort.LOWEST_HEALTH -> targets.sortedBy { totalHealth(it) }
            HachimiTargetSort.HIGHEST_HEALTH -> targets.sortedByDescending { totalHealth(it) }
            HachimiTargetSort.CLOSEST_ANGLE -> targets.sortedBy {
                abs(HachimiRotation.angleDiff(selfYaw, HachimiRotation.compute(eye, it.boundingBox.center).yaw))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Rendering Helpers (Slider / Fade / Eased Box / 2D Damage Overlay)
// ---------------------------------------------------------------------------

object HachimiRender {

    data class FadeEntry(
        val pos: BlockPos,
        val createdMs: Long,
        var targetDamage: Float = 0f,
        var selfDamage: Float = 0f,
    )

    class SliderState {
        var curMinX = 0.0
        var curMinY = 0.0
        var curMinZ = 0.0
        var initialized = false
        var lastActiveMs = 0L
        var alpha = 0f
        var lastPos: BlockPos? = null

        fun reset() {
            initialized = false
            alpha = 0f
            lastPos = null
            lastActiveMs = 0L
        }

        fun update(target: BlockPos?, sliderSpeed: Float, startFade: Float, fadeSpeed: Float, dtSec: Float): AABB? {
            val now = System.currentTimeMillis()
            if (target != null) {
                lastPos = target
                lastActiveMs = now
                if (!initialized) {
                    curMinX = target.x.toDouble()
                    curMinY = target.y.toDouble()
                    curMinZ = target.z.toDouble()
                    initialized = true
                } else {
                    val lerp = (sliderSpeed * dtSec * 20f).coerceIn(0.02f, 1f).toDouble()
                    curMinX = Mth.lerp(lerp, curMinX, target.x.toDouble())
                    curMinY = Mth.lerp(lerp, curMinY, target.y.toDouble())
                    curMinZ = Mth.lerp(lerp, curMinZ, target.z.toDouble())
                }
                alpha = min(1f, alpha + max(0.05f, startFade) * dtSec * 20f)
            } else {
                alpha = max(0f, alpha - max(0.02f, fadeSpeed) * dtSec * 10f)
                if (alpha <= 0.01f) {
                    initialized = false
                    lastPos = null
                    return null
                }
            }
            if (!initialized || alpha <= 0.01f) return null
            return AABB(curMinX, curMinY, curMinZ, curMinX + 1.0, curMinY + 1.0, curMinZ + 1.0)
        }
    }

    fun drawStyledBox(
        event: WorldRenderEvent,
        box: AABB,
        mode: HachimiBoxMode,
        sideColor: Color4b,
        lineColor: Color4b,
        alphaScale: Float = 1f,
    ) {
        if (mode == HachimiBoxMode.NONE || alphaScale <= 0.01f) return
        val s = alphaScale.coerceIn(0f, 1f)
        val fill = if (mode == HachimiBoxMode.BOTH || mode == HachimiBoxMode.FILL) {
            sideColor.alpha((sideColor.a * s).toInt().coerceIn(0, 255))
        } else {
            null
        }
        val outline = if (mode == HachimiBoxMode.BOTH || mode == HachimiBoxMode.OUTLINE) {
            lineColor.alpha((lineColor.a * s).toInt().coerceIn(0, 255))
        } else {
            null
        }
        val dx = box.maxX - box.minX
        val dy = box.maxY - box.minY
        val dz = box.maxZ - box.minZ
        event.renderEnvironment {
            withPositionRelativeToCamera(box.minX, box.minY, box.minZ) {
                drawBox(AABB(0.0, 0.0, 0.0, dx, dy, dz), fill, outline)
            }
        }
    }

    fun scaleBoxFromCenter(box: AABB, scale: Double): AABB {
        val s = scale.coerceIn(0.01, 1.0)
        val cx = (box.minX + box.maxX) * 0.5
        val cy = (box.minY + box.maxY) * 0.5
        val cz = (box.minZ + box.maxZ) * 0.5
        val hx = (box.maxX - box.minX) * 0.5 * s
        val hy = (box.maxY - box.minY) * 0.5 * s
        val hz = (box.maxZ - box.minZ) * 0.5 * s
        return AABB(cx - hx, cy - hy, cz - hz, cx + hx, cy + hy, cz + hz)
    }

    fun drawWorldText(event: OverlayRenderEvent, worldPos: Vec3, lines: List<String>, color: Color4b = Color4b.WHITE) {
        if (lines.isEmpty()) return
        val screen = WorldToScreen.calculateScreenPos(worldPos) ?: return
        val font = mc.font
        val totalH = lines.size * (font.lineHeight + 1)
        var y = screen.y.toInt() - totalH / 2
        for (line in lines) {
            val w = font.width(line)
            event.context.text(font, line, screen.x.toInt() - w / 2, y, color.argb)
            y += font.lineHeight + 1
        }
    }
}
