/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi Phase (pw.hachimi.client.module.exploit.Phase)
 * for MC 26.3 / Fabric 0.19.5.
 */
@file:Suppress("MagicNumber", "ReturnCount", "TooManyFunctions")

package net.ccbluex.liquidbounce.features.module.modules.hachimi

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.EventState
import net.ccbluex.liquidbounce.event.events.BlockShapeEvent
import net.ccbluex.liquidbounce.event.events.PlayerNetworkMovementTickEvent
import net.ccbluex.liquidbounce.event.events.PlayerPushOutEvent
import net.ccbluex.liquidbounce.event.events.PlayerTickEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.player.ModuleBlink
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.client.interaction
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.client.network
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.client.world
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.decoration.painting.Painting
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.LadderBlock
import net.minecraft.world.level.block.ScaffoldingBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * OpenHachimi Phase (卡墙)
 *
 * Faithful 1:1 port of `pw.hachimi.client.module.exploit.Phase`:
 * - `Pearl`: corner-snapped ender pearl wall clipping with `GroundOnly` (ladder-safe),
 *   `WaitConfirm` (waits for server pearl cooldown), `Correct`, `DynamicPitch` (4-corner
 *   anchor distance solver with `Factor` & `ResistantOnly`), `SwapAction` (`Hotbar`/`Screen`/`Pick`),
 *   obstacle clearing (`Scaffolding` via [ModuleSpeedMine], `Crystal`, `ItemFrame` double-hit,
 *   `Painting`), silent Grim `PosRot` + sequenced `ServerboundUseItemPacket`, `Swing`, and
 *   `PearlPass` notification to [ModuleHachimiVelocity].
 * - `Clip`: exact corner micro-clip (`±0.20000000009497754` / `±0.2000000000949811`) then auto-disable.
 * - `Normal`: sneak-triggered collision removal above feet + horizontal bounding-box stepping.
 * - `Sand`: full noClip + vertical jump/sneak velocity (`±0.3`) while window focused.
 * - `Climb`: removes block collisions on horizontal contact / sneak / jumping into overhead blocks.
 */
object ModuleHachimiPhase : ClientModule(
    name = "HachimiPhase",
    category = ModuleCategories.HACHIMI,
    aliases = listOf("PearlPhase", "HachimiClip", "卡墙"),
) {

    enum class PhaseMode(override val tag: String) : Tagged {
        NORMAL("Normal"),
        SAND("Sand"),
        CLIMB("Climb"),
        PEARL("Pearl"),
        CLIP("Clip"),
    }

    /** Exact OpenHachimi `SwingMode` (`Normal`, `Packet`, `Render`, `None`). */
    enum class PhaseSwingMode(override val tag: String) : Tagged {
        NORMAL("Normal"),
        PACKET("Packet"),
        RENDER("Render"),
        NONE("None"),
    }

    private const val CLIP_OFFSET_X = 0.20000000009497754
    private const val CLIP_OFFSET_Z = 0.2000000000949811
    private val CORNER_SIGNS = intArrayOf(1, -1)

    private val mode by enumChoice("Mode", PhaseMode.PEARL)

    // Pearl mode settings
    private val groundOnly by boolean("GroundOnly", false)
        .visibleWhen { mode == PhaseMode.PEARL }
    private val waitConfirm by boolean("WaitConfirm", false)
        .visibleWhen { mode == PhaseMode.PEARL }
    private val pitch by int("Pitch", 85, 70..90)
        .visibleWhen { mode == PhaseMode.PEARL }
    private val correct by boolean("Correct", true)
        .visibleWhen { mode == PhaseMode.PEARL }
    private val dynamicPitch by boolean("DynamicPitch", true)
        .visibleWhen { mode == PhaseMode.PEARL && correct }
    private val factor by float("Factor", 0.3f, 0.0f..1.0f)
        .visibleWhen { mode == PhaseMode.PEARL && correct && dynamicPitch }
    private val resistantOnly by boolean("ResistantOnly", true)
        .visibleWhen { mode == PhaseMode.PEARL && correct && dynamicPitch }
    private val swapAction by enumChoice("SwapAction", HachimiSwapAction.HOTBAR)
        .visibleWhen { mode == PhaseMode.PEARL }
    private val breakObstacles by boolean("Break", true)
        .visibleWhen { mode == PhaseMode.PEARL }
    private val scaffolding by boolean("Scaffolding", true)
        .visibleWhen { mode == PhaseMode.PEARL && breakObstacles }
    private val priority by int("Priority", 7, 0..10)
        .visibleWhen { mode == PhaseMode.PEARL && breakObstacles && scaffolding }
    private val crystal by boolean("Crystal", true)
        .visibleWhen { mode == PhaseMode.PEARL && breakObstacles }
    private val itemFrame by boolean("ItemFrame", true)
        .visibleWhen { mode == PhaseMode.PEARL && breakObstacles }
    private val painting by boolean("Painting", true)
        .visibleWhen { mode == PhaseMode.PEARL && breakObstacles }
    private val rotate by boolean("Rotate", true)
        .visibleWhen { mode == PhaseMode.PEARL && breakObstacles }
    private val breakRange by float("BreakRange", 3.0f, 0.0f..6.0f)
        .visibleWhen { mode == PhaseMode.PEARL && breakObstacles }
    private val swing by enumChoice("Swing", PhaseSwingMode.NORMAL)
        .visibleWhen { mode == PhaseMode.PEARL }

    // Normal / Sand / Climb settings
    private val blocks by float("Blocks", 0.003f, 0.001f..10.0f)
        .visibleWhen { mode != PhaseMode.PEARL && mode != PhaseMode.CLIP }
    private val distance by float("Distance", 0.2f, 0.0f..10.0f)
        .visibleWhen { mode != PhaseMode.PEARL && mode != PhaseMode.CLIP }
    private val autoClip by boolean("AutoClip", true)
        .visibleWhen { mode != PhaseMode.PEARL && mode != PhaseMode.CLIP }

    override val tag: String
        get() = mode.tag

    /** Exact `Phase.awd()`. */
    override fun onEnabled() {
        HachimiTracker.ensureInitialized()
        if (!inGame) return
        if (autoClip && mode != PhaseMode.PEARL && mode != PhaseMode.CLIP) {
            val rad = Math.toRadians((player.yRot + 90.0f).toDouble())
            val cosYaw = cos(rad)
            val sinYaw = sin(rad)
            val dist = blocks.toDouble()
            player.setPos(
                player.x + dist * cosYaw,
                player.y,
                player.z + dist * sinYaw,
            )
        }
    }

    override fun onDisabled() {
        if (inGame && mode == PhaseMode.SAND) {
            player.noPhysics = false
        }
    }

    /** Exact `Phase.asg(TickEntitiesPreEvent)` (Pearl) & `Phase.onTickPre(PRE)` (Clip). */
    @Suppress("unused")
    private val tickHandler = handler<PlayerTickEvent> {
        if (!inGame) return@handler
        when (mode) {
            PhaseMode.PEARL -> tickPearl()
            PhaseMode.CLIP -> tickClip()
            else -> Unit
        }
    }

    private fun tickPearl() {
        val level = world
        val slot = if (player.mainHandItem.item == Items.ENDER_PEARL) {
            player.inventory.getSelectedSlot()
        } else {
            HachimiInventory.findItem(Items.ENDER_PEARL, hotbarOnly = HachimiInventory.isHotbarOnly(swapAction))
        }

        if (slot < 0 || player.cooldowns.isOnCooldown(Items.ENDER_PEARL.defaultInstance)) {
            enabled = false
            return
        }

        if (groundOnly && !player.onGround()) {
            if (level.getBlockState(player.blockPosition()).block !is LadderBlock) {
                return
            }
        }

        if (ModuleBlink.running) {
            return
        }

        if (breakObstacles) {
            if (scaffolding) {
                val feetPos = player.blockPosition()
                val headPos = feetPos.above()
                if (level.getBlockState(feetPos).block is ScaffoldingBlock) {
                    ModuleSpeedMine.mine(feetPos, priority = priority)
                    return
                }
                if (level.getBlockState(headPos).block is ScaffoldingBlock) {
                    ModuleSpeedMine.mine(headPos, priority = priority)
                    return
                }
            }

            val playerBox = player.boundingBox
            val blockBox = AABB(player.blockPosition())
            val range = breakRange.toDouble()

            for (entity in level.entitiesForRendering()) {
                when {
                    entity is EndCrystal && crystal -> {
                        if (entity.y < player.y && entity.boundingBox.intersects(playerBox)) {
                            attackObstacle(entity, range, rotate)
                        }
                    }

                    entity is ItemFrame && itemFrame -> {
                        if (entity.boundingBox.intersects(blockBox)) {
                            if (!entity.item.isEmpty) {
                                attackObstacle(entity, range, rotate)
                            }
                            attackObstacle(entity, range, rotate)
                        }
                    }

                    entity is Painting && painting -> {
                        if (entity.boundingBox.intersects(blockBox)) {
                            attackObstacle(entity, range, rotate)
                            return
                        }
                    }
                }
            }
        }

        val throwYaw = computePearlYaw()
        val throwPitch = computePearlPitch()

        HachimiInventory.withSlot(slot, swapAction, silent = true) {
            HachimiRotation.sendGrimFullAtServerPos(Rotation(throwYaw, throwPitch))
            interaction.startPrediction(level) { sequence ->
                ServerboundUseItemPacket(InteractionHand.MAIN_HAND, sequence, throwYaw, throwPitch)
            }
            HachimiRotation.restoreGrimAtServerPos()
        }

        performSwing(swing, InteractionHand.MAIN_HAND, punch = false)
        ModuleHachimiVelocity.markPearlPhase()

        if (!waitConfirm) {
            enabled = false
        }
    }

    /** Exact `Phase.onTickPre(PRE)` for `CLIP` mode. */
    private fun tickClip() {
        if (!player.onGround() || player.isPassenger) return
        val center = Vec3.atCenterOf(player.blockPosition())
        val signX = if (center.x - player.x > 0.0) -1 else 1
        val signZ = if (center.z - player.z > 0.0) -1 else 1
        val targetX = center.x + CLIP_OFFSET_X * signX
        val targetZ = center.z + CLIP_OFFSET_Z * signZ
        player.setPos(targetX, player.y, targetZ)
        enabled = false
    }

    /** Exact `Phase.onGetCollisionShape(GetCollisionShapeEvent)`. */
    @Suppress("unused")
    private val blockShapeHandler = handler<BlockShapeEvent> { event ->
        val p = mc.player ?: return@handler
        if (mc.level == null) return@handler

        when (mode) {
            PhaseMode.NORMAL -> {
                if (!event.shape.isEmpty
                    && event.shape.bounds().maxY + event.pos.y > p.boundingBox.minY
                    && p.isShiftKeyDown
                ) {
                    event.shape = Shapes.empty()
                }
            }

            PhaseMode.SAND -> {
                event.shape = Shapes.empty()
                if (mc.isSameThread) {
                    p.noPhysics = true
                }
            }

            PhaseMode.CLIMB -> {
                if (p.horizontalCollision) {
                    event.shape = Shapes.empty()
                }
                val keys = p.input.keyPresses
                if (keys.shift || (keys.jump && event.pos.y > p.y)) {
                    event.shape = Shapes.empty()
                }
            }

            else -> Unit
        }
    }

    /** Exact `Phase.onSendMovementPacketsTail(SendMovementPacketsTailEvent)`. */
    @Suppress("unused")
    private val movementTailHandler = handler<PlayerNetworkMovementTickEvent> { event ->
        if (event.state != EventState.POST || !inGame) return@handler
        when (mode) {
            PhaseMode.NORMAL -> {
                if (player.isShiftKeyDown && isInsideBlock()) {
                    val rad = Math.toRadians((player.yRot + 90.0f).toDouble())
                    val step = distance.toDouble()
                    player.setBoundingBox(
                        player.boundingBox.move(step * cos(rad), 0.0, step * sin(rad)),
                    )
                }
            }

            PhaseMode.SAND -> {
                var vy = 0.0
                if (mc.isWindowActive) {
                    val keys = player.input.keyPresses
                    if (keys.jump) vy += 0.3
                    if (keys.shift) vy -= 0.3
                }
                val cur = player.deltaMovement
                player.setDeltaMovement(cur.x, vy, cur.z)
                player.noPhysics = true
            }

            else -> Unit
        }
    }

    /** Exact `Phase.onPushOutOfBlocks(PushOutOfBlocksEvent)`. */
    @Suppress("unused")
    private val pushOutHandler = handler<PlayerPushOutEvent> { event ->
        event.cancelEvent()
    }

    /** Exact `Phase.asl()` — checks if player AABB intersects any solid-movement block cube. */
    fun isInsideBlock(): Boolean {
        val level = mc.level ?: return false
        val p = mc.player ?: return false
        val box = p.boundingBox
        val cursor = BlockPos.MutableBlockPos()
        val minX = floor(box.minX).toInt()
        val maxX = floor(box.maxX).toInt()
        val minY = floor(box.minY).toInt()
        val maxY = floor(box.maxY).toInt()
        val minZ = floor(box.minZ).toInt()
        val maxZ = floor(box.maxZ).toInt()

        for (bx in minX..maxX) {
            for (by in minY..maxY) {
                for (bz in minZ..maxZ) {
                    cursor.set(bx, by, bz)
                    val state = level.getBlockState(cursor)
                    if (!state.isAir && !state.getCollisionShape(level, cursor).isEmpty) {
                        val blockBox = AABB(
                            bx.toDouble(),
                            by.toDouble(),
                            bz.toDouble(),
                            bx + 1.0,
                            by + 1.0,
                            bz + 1.0,
                        )
                        if (box.intersects(blockBox)) {
                            return true
                        }
                    }
                }
            }
        }
        return false
    }

    /** Exact `Phase.asm()` — selects closest valid corner anchor around player's feet block. */
    private fun findDynamicAnchor(): Vec3 {
        val level = world
        val pos = player.blockPosition()
        val playerPos = player.position()
        val bottomCenter = Vec3.atBottomCenterOf(pos)
        val anchorDist = factor.toDouble()

        var bestAnchor = bottomCenter
        var bestDist = Double.MAX_VALUE

        for (dx in CORNER_SIGNS) {
            for (dz in CORNER_SIGNS) {
                val adjX = pos.offset(dx, 0, 0)
                val adjZ = pos.offset(0, 0, dz)
                val diag = pos.offset(dx, 0, dz)

                val valid = if (!resistantOnly) {
                    !level.getBlockState(adjX).isAir
                        || !level.getBlockState(adjZ).isAir
                        || !level.getBlockState(diag).isAir
                        || isResistantOrUnbreakable(adjX)
                        || isResistantOrUnbreakable(adjZ)
                        || isResistantOrUnbreakable(diag)
                } else {
                    isResistantOrUnbreakable(adjX)
                        || isResistantOrUnbreakable(adjZ)
                        || isResistantOrUnbreakable(diag)
                }

                if (!valid) continue

                val candidate = bottomCenter.add(dx * anchorDist, 0.0, dz * anchorDist)
                val d = candidate.distanceTo(playerPos)
                if (d < bestDist) {
                    bestDist = d
                    bestAnchor = candidate
                }
            }
        }

        return bestAnchor
    }

    /** Exact `Phase.asn(BlockPos)` (`BlockUtils.TR(pos) || BlockUtils.TP(pos)`). */
    private fun isResistantOrUnbreakable(pos: BlockPos): Boolean {
        val level = world
        return HachimiBlock.isBlastResistant(level, pos) || HachimiBlock.isUnbreakableExact(level, pos)
    }

    /** Exact `Phase.aso()`. */
    private fun computePearlYaw(): Float {
        if (!correct) {
            return player.yRot
        }
        if (dynamicPitch) {
            return computeExactYawPitch(findDynamicAnchor()).yaw
        }
        val center = Vec3.atCenterOf(player.blockPosition())
        return Mth.wrapDegrees(computeExactYawPitch(center).yaw - 180.0f)
    }

    /** Exact `Phase.asp()`. */
    private fun computePearlPitch(): Float {
        if (correct && dynamicPitch) {
            return computeExactYawPitch(findDynamicAnchor()).pitch
        }
        return pitch.toFloat()
    }

    /** Exact `RotationUtils.nM(Vec3d)` / `nL(eye, target)` (continuous relative yaw wrapping). */
    private fun computeExactYawPitch(target: Vec3): Rotation {
        val eye = player.eyePosition
        val dx = target.x - eye.x
        val dy = target.y - eye.y
        val dz = target.z - eye.z
        val horiz = sqrt(dx * dx + dz * dz)
        val rawYaw = Math.toDegrees(atan2(dz, dx)).toFloat() - 90.0f
        val rawPitch = (-Math.toDegrees(atan2(dy, horiz))).toFloat()
        val wrappedYaw = Mth.wrapDegrees(rawYaw - player.yRot) + player.yRot
        return Rotation(wrappedYaw, Mth.wrapDegrees(rawPitch))
    }

    /** Exact `PlacementUtils.Fp(Entity, double, boolean)` using closest point on entity AABB. */
    private fun attackObstacle(entity: Entity, maxRange: Double, shouldRotate: Boolean): Boolean {
        val eye = player.eyePosition
        val box = entity.boundingBox
        val closest = Vec3(
            eye.x.coerceIn(box.minX, box.maxX),
            eye.y.coerceIn(box.minY, box.maxY),
            eye.z.coerceIn(box.minZ, box.maxZ),
        )
        if (eye.distanceTo(closest) > maxRange) {
            return false
        }

        if (shouldRotate) {
            HachimiRotation.sendGrimFullAtServerPos(computeExactYawPitch(closest))
        }
        network.send(ServerboundAttackPacket(entity.id))
        player.resetAttackStrengthTicker()
        performSwing(PhaseSwingMode.NORMAL, InteractionHand.MAIN_HAND, punch = true)
        if (shouldRotate) {
            HachimiRotation.restoreGrimAtServerPos()
        }
        return true
    }

    private fun performSwing(swingMode: PhaseSwingMode, hand: InteractionHand, punch: Boolean) {
        when (swingMode) {
            PhaseSwingMode.NONE -> return
            PhaseSwingMode.PACKET -> {
                if (punch) {
                    network.send(ServerboundPunchPacket.INSTANCE)
                }
            }
            PhaseSwingMode.RENDER -> {
                val stack = player.getItemInHand(hand)
                val anim = if (punch) stack.attackAnimation else stack.interactAnimation
                player.swing(hand, anim, false)
            }
            PhaseSwingMode.NORMAL -> {
                val stack = player.getItemInHand(hand)
                val anim = if (punch) stack.attackAnimation else stack.interactAnimation
                player.swing(hand, anim, false)
                if (punch) {
                    network.send(ServerboundPunchPacket.INSTANCE)
                }
            }
        }
    }

}
