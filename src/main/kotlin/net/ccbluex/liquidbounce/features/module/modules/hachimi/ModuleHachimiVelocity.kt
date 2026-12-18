/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi Velocity (pw.hachimi.client.module.movement.Velocity)
 * for MC 26.3 / Fabric 0.19.5.
 */
@file:Suppress("MagicNumber", "ReturnCount", "TooManyFunctions")

package net.ccbluex.liquidbounce.features.module.modules.hachimi

import net.ccbluex.liquidbounce.common.ShapeFlag
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.FluidPushEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.PlayerPostTickEvent
import net.ccbluex.liquidbounce.event.events.PlayerPushOutEvent
import net.ccbluex.liquidbounce.event.events.PlayerTickEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.movement.NoPushBy
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.client.network
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.client.world
import net.ccbluex.liquidbounce.utils.kotlin.Priority
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket
import net.minecraft.network.protocol.game.ClientboundExplodePacket
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.phys.AABB
import java.text.DecimalFormat
import java.util.Random
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * OpenHachimi Velocity (反击退)
 *
 * Faithful 1:1 port of `pw.hachimi.client.module.movement.Velocity`:
 * - `Normal`: percentage horizontal/vertical knockback & explosion scaling or full cancel / zero-reset.
 * - `Grim`: wall-phased / GrimPacket (3x3x3-4 adjacent full-cube STOP_DESTROY_BLOCK + PosRot resync)
 *   / static-ground knockback & explosion cancellation with `LagPause` teleport cooldown and
 *   `PearlPass` synergy with [ModuleHachimiPhase].
 * - `OnlyPhased`: restricts cancellation to wall-phased (or head-trapped / on-ground) states with
 *   optional `NoRotation` (89° pitch lock).
 * - `NoPush-*`: Entities, Blocks, Liquids, and FishingRod hooks (including status-31 packet cancel).
 *
 * Note: LiquidBounce's `MixinConnection` already unwraps `ClientboundBundlePacket` and emits an
 * individual incoming `PacketEvent` for each sub-packet, matching OpenHachimi's bundle filtering.
 */
object ModuleHachimiVelocity : ClientModule(
    name = "HachimiVelocity",
    category = ModuleCategories.HACHIMI,
    aliases = listOf("HachimiKB", "HachimiAntiKB", "反击退"),
) {

    enum class VelocityMode(override val tag: String) : Tagged {
        NORMAL("Normal"),
        GRIM("Grim"),
    }

    private val SCAN_OFFSETS = intArrayOf(1, 0, -1)
    private val CORNER_OFFSETS = doubleArrayOf(0.3, -0.3)
    private val HORIZONTAL_DIRS = arrayOf(Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH)
    private const val BOX_EXPAND = 0.001

    private val percentFormat = DecimalFormat("0.#")
    private val soundRandom = Random()

    private val knockback by boolean("Knockback", true)
    private val explosion by boolean("Explosion", true)
    private val mode by enumChoice("Mode", VelocityMode.NORMAL)

    private val horizontal by float("Horizontal", 0.0f, 0.0f..100.0f, "%")
        .visibleWhen { mode == VelocityMode.NORMAL }
    private val vertical by float("Vertical", 0.0f, 0.0f..100.0f, "%")
        .visibleWhen { mode == VelocityMode.NORMAL }
    private val resetVelocity by boolean("ResetVelocity", false)
        .visibleWhen { (horizontal == 0.0f && vertical == 0.0f) || mode == VelocityMode.GRIM }

    private val staticSetting by boolean("Static", true)
        .visibleWhen { mode == VelocityMode.GRIM }
    private val grimPacket by boolean("GrimPacket", false)
        .visibleWhen { mode == VelocityMode.GRIM }
    private val allowLag by boolean("AllowLag", false)
        .visibleWhen { mode == VelocityMode.GRIM && grimPacket }
    private val lagPause by int("LagPause", 50, 0..200)
        .visibleWhen { mode == VelocityMode.GRIM }
    private val pearlPass by int("PearlPass", 100, 0..500)
        .visibleWhen { mode == VelocityMode.GRIM }

    private val onlyPhased by boolean("OnlyPhased", false)
    private val groundOnly by boolean("GroundOnly", false)
        .visibleWhen { onlyPhased }
    private val trapped by boolean("Trapped", false)
        .visibleWhen { onlyPhased }
    private val noRotation by boolean("NoRotation", false)
        .visibleWhen { onlyPhased }

    private val noPushEntities by boolean("NoPush-Entities", true)
    private val noPushBlocks by boolean("NoPush-Blocks", true)
    private val noPushLiquids by boolean("NoPush-Liquids", true)
    private val noPushFishhook by boolean("NoPush-Fishhook", true)

    // Matches OpenHachimi `w` (pending Grim resync), `x` (pushed out of block on last post-tick),
    // and `stopwatch` (reset by Phase when throwing an ender pearl).
    private var pendingGrimCancel = false
    private var pushedOutThisTick = false

    @Volatile
    private var lastPearlPhaseNs = Long.MIN_VALUE

    override val tag: String
        get() = if (mode == VelocityMode.NORMAL) {
            "H:${percentFormat.format(horizontal)}%, V:${percentFormat.format(vertical)}%"
        } else {
            mode.tag
        }

    /** Called by [ModuleHachimiPhase] immediately after throwing an ender pearl (exact `stopwatch.afr`). */
    fun markPearlPhase() {
        lastPearlPhaseNs = System.nanoTime()
    }

    private fun pearlPassExpired(): Boolean {
        val ts = lastPearlPhaseNs
        if (ts == Long.MIN_VALUE) return true
        val elapsedMs = (System.nanoTime() - ts) / 1_000_000L
        return elapsedMs > pearlPass.toLong()
    }

    /** Hooked into [net.ccbluex.liquidbounce.features.module.modules.movement.ModuleNoPush.canPush]. */
    @JvmStatic
    fun blocksPush(by: NoPushBy): Boolean {
        if (!running) return false
        return when (by) {
            NoPushBy.ENTITIES -> noPushEntities
            NoPushBy.BLOCKS -> noPushBlocks
            NoPushBy.LIQUIDS -> noPushLiquids
            NoPushBy.FISHING_ROD -> noPushFishhook
            NoPushBy.SINKING -> false
        }
    }

    /** Exact `Velocity.amY()` / `amZ()` — checks real block collisions intersecting player bounding box. */
    fun isPhased(): Boolean {
        val p = mc.player ?: return false
        val level = mc.level ?: return false
        return isEntityPhased(level, p, p.boundingBox)
    }

    fun isEntityPhased(level: ClientLevel, entity: Entity, box: AABB): Boolean {
        val prev = ShapeFlag.noShapeChange
        ShapeFlag.noShapeChange = true
        return try {
            for (shape in level.getBlockCollisions(entity, box)) {
                if (!shape.isEmpty) {
                    return true
                }
            }
            false
        } finally {
            ShapeFlag.noShapeChange = prev
        }
    }

    /** Exact `Velocity.anr()`. */
    fun isStatic(): Boolean {
        val p = mc.player ?: return false
        val v = p.deltaMovement
        return v.x == 0.0 && p.onGround() && v.z == 0.0
    }

    override fun onEnabled() {
        HachimiTracker.ensureInitialized()
        pendingGrimCancel = false
        pushedOutThisTick = false
    }

    override fun onDisabled() {
        if (pendingGrimCancel) {
            if (inGame && mode == VelocityMode.GRIM) {
                sendGrimResync()
            }
            pendingGrimCancel = false
        }
        pushedOutThisTick = false
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        pendingGrimCancel = false
        pushedOutThisTick = false
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (event.origin != TransferOrigin.INCOMING || !inGame) return@handler
        val level = mc.level ?: return@handler

        when (val pkt = event.packet) {
            is ClientboundSetEntityMotionPacket -> {
                if (handleVelocityPacket(pkt)) {
                    event.cancelEvent()
                }
            }

            is ClientboundExplodePacket -> {
                if (handleExplosionPacket(pkt)) {
                    if (pkt.playSound) {
                        val center = pkt.center
                        val sound = SoundEvents.GENERIC_EXPLODE.value()
                        mc.execute {
                            val curLevel = mc.level ?: return@execute
                            val pitch = (1.0f + (soundRandom.nextFloat() - soundRandom.nextFloat()) * 0.2f) * 0.7f
                            curLevel.playLocalSound(
                                center.x,
                                center.y,
                                center.z,
                                sound,
                                SoundSource.BLOCKS,
                                4.0f,
                                pitch,
                                false,
                            )
                        }
                    }
                    event.cancelEvent()
                }
            }

            is ClientboundEntityEventPacket -> {
                if (pkt.eventId.toInt() == 31 && noPushFishhook) {
                    val entity = pkt.getEntity(level)
                    if (entity is FishingHook && entity.hookedIn == player) {
                        event.cancelEvent()
                    }
                }
            }
        }
    }

    /** Exact `Velocity.ana(ExplosionS2CPacket)`. Returns `true` to cancel the packet. */
    private fun handleExplosionPacket(packet: ClientboundExplodePacket): Boolean {
        if (!explosion) return false
        val kb = packet.playerKnockback.orElse(null) ?: return false

        if (kb.x == 0.0 && kb.z == 0.0 && (kb.y == 0.0 || (kb.y < 0.0 && player.onGround()))) {
            return false
        }
        if (onlyPhased && !isPhased()) {
            return false
        }

        return when (mode) {
            VelocityMode.NORMAL -> {
                if (horizontal == 0.0f && vertical == 0.0f) {
                    true
                } else {
                    val hScale = horizontal / 100.0
                    val vScale = vertical / 100.0
                    kb.x *= hScale
                    kb.y *= vScale
                    kb.z *= hScale
                    false
                }
            }

            VelocityMode.GRIM -> {
                if (!HachimiTracker.passedSinceTeleport(lagPause.toLong())) {
                    return false
                }
                if (isPhased() || findGrimBlock() != null || (staticSetting && isStatic())) {
                    if (!pushedOutThisTick) {
                        pendingGrimCancel = true
                    }
                    true
                } else {
                    false
                }
            }
        }
    }

    /** Exact `Velocity.anb(EntityVelocityUpdateS2CPacket)`. Returns `true` to cancel the packet. */
    private fun handleVelocityPacket(packet: ClientboundSetEntityMotionPacket): Boolean {
        if (!knockback) return false
        if (packet.id != player.id) return false

        val mv = packet.movement
        if (mv.x == 0.0 && mv.z == 0.0 && (mv.y == 0.0 || (mv.y < 0.0 && player.onGround()))) {
            return !resetVelocity
        }

        if (onlyPhased) {
            if (!isPhased() && (!trapped || !isHeadTrapped())) {
                return false
            }
            if (groundOnly && !player.onGround()) {
                return false
            }
        }

        return when (mode) {
            VelocityMode.NORMAL -> {
                if (horizontal != 0.0f || vertical != 0.0f) {
                    val hScale = horizontal / 100.0
                    val vScale = vertical / 100.0
                    mv.x *= hScale
                    mv.y *= vScale
                    mv.z *= hScale
                    false
                } else if (!resetVelocity) {
                    true
                } else {
                    mv.x = 0.0
                    mv.y = 0.0
                    mv.z = 0.0
                    false
                }
            }

            VelocityMode.GRIM -> {
                if (!HachimiTracker.passedSinceTeleport(lagPause.toLong()) && pearlPassExpired()) {
                    return false
                }
                if (isPhased() || findGrimBlock() != null || (staticSetting && isStatic())) {
                    if (!pushedOutThisTick) {
                        pendingGrimCancel = true
                    }
                    if (resetVelocity) {
                        mv.x = 0.0
                        mv.y = 0.0
                        mv.z = 0.0
                        false
                    } else {
                        true
                    }
                } else {
                    false
                }
            }
        }
    }

    /** Exact `Velocity.and(TickEntitiesPreEvent)`. */
    @Suppress("unused")
    private val preTickHandler = handler<PlayerTickEvent> {
        if (!inGame) return@handler

        if (onlyPhased && noRotation && isPhased()) {
            val sr = HachimiRotation.serverYawPitch()
            HachimiRotation.applyNormal(Rotation(sr.yaw, 89.0f), this, Priority.IMPORTANT_FOR_PLAYER_LIFE)
        }

        if (pendingGrimCancel) {
            if (mode == VelocityMode.GRIM && grimPacket) {
                sendGrimResync()
            }
            pendingGrimCancel = false
        }
    }

    /** Exact `Velocity.onTickPre(POST)` — 4-corner vanilla suffocation push-out check. */
    @Suppress("unused")
    private val postTickHandler = handler<PlayerPostTickEvent> {
        if (!inGame) return@handler
        pushedOutThisTick = false
        val half = player.bbWidth * 0.35
        checkPushOut(player.x - half, player.z + half)
        checkPushOut(player.x - half, player.z - half)
        checkPushOut(player.x + half, player.z - half)
        checkPushOut(player.x + half, player.z + half)
    }

    @Suppress("unused")
    private val pushOutHandler = handler<PlayerPushOutEvent> { event ->
        if (noPushBlocks) {
            event.cancelEvent()
        }
    }

    @Suppress("unused")
    private val fluidPushHandler = handler<FluidPushEvent> { event ->
        if (noPushLiquids) {
            event.cancelEvent()
        }
    }

    private fun sendGrimResync() {
        val sr = HachimiRotation.serverYawPitch()
        network.send(
            ServerboundMovePlayerPacket.PosRot(
                player.x,
                player.y,
                player.z,
                sr.yaw,
                sr.pitch,
                player.onGround(),
                player.horizontalCollision,
            ),
        )
        val pos = findGrimBlock()
        if (pos != null) {
            network.send(
                ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
                    pos,
                    player.direction.opposite,
                ),
            )
        }
    }

    /** Exact `Velocity.ani()` / `anj()` / `ank()`. */
    private fun findGrimBlock(): BlockPos? {
        if (!grimPacket) return null
        val level = world
        val expanded = player.boundingBox.inflate(BOX_EXPAND)
        val base = BlockPos.MutableBlockPos()
        val probe = BlockPos.MutableBlockPos()
        val minDy = if (allowLag) -1 else 0

        for (dx in CORNER_OFFSETS) {
            for (dz in CORNER_OFFSETS) {
                base.set(player.x + dx, player.y, player.z + dz)
                for (dy in minDy..2) {
                    for (ox in SCAN_OFFSETS) {
                        for (oz in SCAN_OFFSETS) {
                            probe.set(base.x + ox, base.y + dy, base.z + oz)
                            if (isValidGrimBlock(level, probe, expanded)) {
                                return probe.immutable()
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    private fun isValidGrimBlock(level: ClientLevel, pos: BlockPos, box: AABB): Boolean {
        val state = level.getBlockState(pos)
        if (state.isAir) return false
        if (!AABB(pos).intersects(box)) return false
        return state.isCollisionShapeFullBlock(level, pos) && !HachimiBlock.isUnbreakableExact(level, pos)
    }

    /** Exact `Velocity.anl()` / `anm()` / `ann()` / `ano()` / `ans()`. */
    private fun isHeadTrapped(): Boolean {
        val level = world
        val crawling = player.isVisuallyCrawling || player.boundingBox.ysize < 1.2
        val pos = player.blockPosition()
        val headOffset = if (crawling) 1 else 2
        if (level.getBlockState(pos.above(headOffset)).canBeReplaced()) {
            return false
        }
        val ring = getSurroundRing(player)
        return ring.none { neighbor ->
            val checkPos = if (crawling) neighbor else neighbor.above()
            level.getBlockState(checkPos).canBeReplaced()
        }
    }

    private fun getSurroundRing(target: Player): List<BlockPos> {
        val baseY = target.y.roundToInt()
        val box = target.boundingBox
        val occupied = ArrayList<BlockPos>(4)
        val minX = floor(box.minX).toInt()
        val maxX = ceil(box.maxX).toInt()
        val minZ = floor(box.minZ).toInt()
        val maxZ = ceil(box.maxZ).toInt()
        for (bx in minX until maxX) {
            for (bz in minZ until maxZ) {
                occupied.add(BlockPos(bx, baseY, bz))
            }
        }

        val ring = ArrayList<BlockPos>(8)
        for (cell in occupied) {
            for (dir in Direction.entries) {
                if (dir.axis.isHorizontal) {
                    val adj = cell.relative(dir)
                    if (adj !in ring && adj !in occupied) {
                        ring.add(adj)
                    }
                }
            }
        }
        return ring
    }

    /** Exact `Velocity.anp(x, z)` / `anq(BlockPos)` (vanilla `moveTowardsClosestSpace` probe). */
    private fun checkPushOut(x: Double, z: Double) {
        val pos = BlockPos.containing(x, player.y, z)
        if (!suffocatesAt(pos)) return

        val fracX = x - pos.x
        val fracZ = z - pos.z
        var bestDir: Direction? = null
        var bestDist = Double.MAX_VALUE

        for (dir in HORIZONTAL_DIRS) {
            val axisCoord = dir.axis.choose(fracX, 0.0, fracZ)
            val dist = if (dir.axisDirection == Direction.AxisDirection.POSITIVE) {
                1.0 - axisCoord
            } else {
                axisCoord
            }
            if (dist < bestDist && !suffocatesAt(pos.relative(dir))) {
                bestDist = dist
                bestDir = dir
            }
        }

        if (bestDir != null) {
            pushedOutThisTick = true
        }
    }

    private fun suffocatesAt(pos: BlockPos): Boolean {
        val box = player.boundingBox
        val testArea = AABB(
            pos.x.toDouble(),
            box.minY,
            pos.z.toDouble(),
            pos.x + 1.0,
            box.maxY,
            pos.z + 1.0,
        ).deflate(1.0E-7)
        val prev = ShapeFlag.noShapeChange
        ShapeFlag.noShapeChange = true
        return try {
            world.collidesWithSuffocatingBlock(player, testArea)
        } finally {
            ShapeFlag.noShapeChange = prev
        }
    }

}
