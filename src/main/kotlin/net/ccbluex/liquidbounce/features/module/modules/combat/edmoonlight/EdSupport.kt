/*
 * Faithful Kotlin port of EdMoonlight-NextGen shared combat helpers.
 * Adapted to LiquidBounce Nextgen (Minecraft 26.3).
 */
package net.ccbluex.liquidbounce.features.module.modules.combat.edmoonlight

import net.ccbluex.liquidbounce.additions.realSelectedSlot
import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.utils.kotlin.EventPriorityConvention
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.misc.FriendManager
import net.ccbluex.liquidbounce.features.module.modules.combat.killaura.ModuleKillAura
import net.ccbluex.liquidbounce.features.module.modules.misc.antibot.ModuleAntiBot
import net.ccbluex.liquidbounce.utils.combat.shouldBeAttacked
import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.client.interaction
import net.ccbluex.liquidbounce.utils.client.isOlderThanOrEqual1_8
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.client.network
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.client.world
import net.ccbluex.liquidbounce.utils.combat.EntityTaggingManager
import net.ccbluex.liquidbounce.utils.item.getEnchantment
import net.ccbluex.liquidbounce.utils.item.isAxe
import net.ccbluex.liquidbounce.utils.item.isPickaxe
import net.ccbluex.liquidbounce.utils.item.isShovel
import net.ccbluex.liquidbounce.utils.item.isSword
import net.ccbluex.liquidbounce.utils.network.sendPacketSilently
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundInteractPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.resources.ResourceKey
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.animal.Animal
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Tracks the last actually-dispatched feet position, rotation, and selected slot
 * across normal and silent packets (mirrors EdMoonlight GrimPlaceComponent / AuraAttackGuard wire tracking).
 */
object EdWireState : EventListener {
    @Volatile var hasPos: Boolean = false
    @Volatile var x: Double = 0.0
    @Volatile var y: Double = 0.0
    @Volatile var z: Double = 0.0
    @Volatile var hasRot: Boolean = false
    @Volatile var yaw: Float = 0f
    @Volatile var pitch: Float = 0f
    @Volatile var slot: Int = -1
    @Volatile var connectionRef: Any? = null

    fun claimedFeet(): Vec3 {
        val p = mc.player
        return if (hasPos && connectionRef === mc.connection) {
            Vec3(x, y, z)
        } else if (p != null) {
            p.position()
        } else {
            Vec3.ZERO
        }
    }

    fun lastSentRotation(): FloatArray? {
        return if (hasRot && connectionRef === mc.connection) {
            floatArrayOf(yaw, pitch)
        } else {
            null
        }
    }

    fun onDispatch(packet: Packet<*>) {
        val conn = mc.connection
        if (connectionRef !== conn) {
            connectionRef = conn
            hasPos = false
            hasRot = false
            slot = -1
        }
        when (packet) {
            is ServerboundMovePlayerPacket -> {
                if (packet.hasPos) {
                    x = packet.x
                    y = packet.y
                    z = packet.z
                    hasPos = true
                }
                if (packet.hasRot) {
                    yaw = packet.yRot
                    pitch = packet.xRot
                    hasRot = true
                }
            }
            is ServerboundSetCarriedItemPacket -> {
                slot = packet.slot
            }
        }
    }

    @Suppress("unused")
    private val packetMonitor = handler<PacketEvent>(priority = EventPriorityConvention.READ_FINAL_STATE) { event ->
        if (event.origin != TransferOrigin.OUTGOING) return@handler
        val packet = event.packet
        ArmorBreakerServerModel.onWire(packet)
        if (!event.isCancelled) {
            onDispatch(packet)
        }
    }
}

/**
 * Independent outgoing packet blink queue matching EdMoonlight's BlinkComponent.
 */
object EdBlink : EventListener {
    @Volatile var blinking: Boolean = false
    @Volatile var dispatchFlag: Boolean = false
    val packets: ConcurrentLinkedQueue<Packet<*>> = ConcurrentLinkedQueue()

    fun dispatch() {
        dispatchFlag = true
        blinking = false
        flush()
    }

    fun flush() {
        while (true) {
            val pkt = packets.poll() ?: break
            sendSilentlyAndTrack(pkt)
        }
        dispatchFlag = false
    }

    fun clear() {
        blinking = false
        dispatchFlag = false
        packets.clear()
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent>(priority = 500) { event ->
        if (event.origin != TransferOrigin.OUTGOING || event.isCancelled) return@handler
        if (blinking) {
            val p = event.packet
            if (p is ServerboundMovePlayerPacket ||
                p is ServerboundAttackPacket ||
                p is ServerboundInteractPacket ||
                p is ServerboundPunchPacket ||
                p is ServerboundUseItemPacket ||
                p is ServerboundSetCarriedItemPacket
            ) {
                packets.add(p)
                event.cancelEvent()
            }
        } else if (dispatchFlag && packets.isNotEmpty() && event.packet is ServerboundMovePlayerPacket) {
            flush()
        }
    }
}

/**
 * Tracks the visual spoofed item for EdArmorBreaker Switch Mode = Spoof.
 */
object EdSpoofSlot {
    @Volatile var visualOverride: ItemStack? = null
        private set

    fun setVisualOverride(stack: ItemStack?) {
        visualOverride = stack
    }

    fun clearVisualOverride() {
        visualOverride = null
    }
}

/**
 * Sends a packet bypassing PacketEvent while updating EdWireState and ArmorBreakerServerModel.
 */
fun sendSilentlyAndTrack(packet: Packet<*>) {
    EdWireState.onDispatch(packet)
    ArmorBreakerServerModel.onWire(packet)
    sendPacketSilently(packet)
}

object EdProtocol {
    fun isLegacy18(): Boolean = isOlderThanOrEqual1_8
    fun isModern19Plus(): Boolean = !isOlderThanOrEqual1_8
    fun isLegacyServer(): Boolean {
        if (mc.hasSingleplayerServer() || mc.connection == null) return false
        return isOlderThanOrEqual1_8
    }
}

object EdInventory {
    fun isSword(stack: ItemStack?): Boolean = stack != null && !stack.isEmpty && stack.isSword
    fun isAxe(stack: ItemStack?): Boolean = stack != null && !stack.isEmpty && stack.isAxe
    fun isPickaxe(stack: ItemStack?): Boolean = stack != null && !stack.isEmpty && stack.isPickaxe
    fun isShovel(stack: ItemStack?): Boolean = stack != null && !stack.isEmpty && stack.isShovel

    fun isArmor(stack: ItemStack?): Boolean {
        if (stack == null || stack.isEmpty) return false
        val path = BuiltInRegistries.ITEM.getKey(stack.item).path
        return path.endsWith("_helmet") || path.endsWith("_chestplate") ||
            path.endsWith("_leggings") || path.endsWith("_boots")
    }

    fun isGoldenApple(stack: ItemStack?): Boolean {
        if (stack == null || stack.isEmpty) return false
        return stack.`is`(Items.GOLDEN_APPLE) || stack.`is`(Items.ENCHANTED_GOLDEN_APPLE)
    }

    fun isRightClickableItem(stack: ItemStack?): Boolean {
        if (stack == null || stack.isEmpty) return false
        if (isSword(stack)) return false
        if (stack.has(DataComponents.FOOD) || stack.has(DataComponents.POTION_CONTENTS)) return true
        val item = stack.item
        return item is BlockItem || item === Items.BOW || item === Items.CROSSBOW ||
            item === Items.ENDER_PEARL || item === Items.SNOWBALL || item === Items.EGG ||
            item === Items.FISHING_ROD || item === Items.BUCKET || item === Items.WATER_BUCKET ||
            item === Items.LAVA_BUCKET || item === Items.FLINT_AND_STEEL || item === Items.TRIDENT ||
            item === Items.SHIELD
    }

    fun enchantLevel(key: ResourceKey<Enchantment>, stack: ItemStack?): Int {
        if (stack == null || stack.isEmpty) return 0
        return stack.getEnchantment(key)
    }

    fun sharpness(stack: ItemStack?): Int = enchantLevel(Enchantments.SHARPNESS, stack)
    fun smite(stack: ItemStack?): Int = enchantLevel(Enchantments.SMITE, stack)
    fun baneOfArthropods(stack: ItemStack?): Int = enchantLevel(Enchantments.BANE_OF_ARTHROPODS, stack)
    fun unbreaking(stack: ItemStack?): Int = enchantLevel(Enchantments.UNBREAKING, stack)

    fun equipment(entity: LivingEntity, slotIndex1To4: Int): ItemStack {
        return when (slotIndex1To4) {
            1 -> entity.getItemBySlot(EquipmentSlot.FEET)
            2 -> entity.getItemBySlot(EquipmentSlot.LEGS)
            3 -> entity.getItemBySlot(EquipmentSlot.CHEST)
            4 -> entity.getItemBySlot(EquipmentSlot.HEAD)
            else -> ItemStack.EMPTY
        }
    }

    fun swapSlot(containerSlot: Int, hotbarSlot: Int) {
        val p = mc.player ?: return
        val gm = mc.gameMode ?: return
        gm.handleContainerInput(p.inventoryMenu.containerId, containerSlot, hotbarSlot, ContainerInput.SWAP, p)
    }
}

object EdLegacyCombat {
    fun isSwordBlocking(entity: LivingEntity, stack: ItemStack?): Boolean {
        if (!EdProtocol.isLegacyServer() || !entity.isUsingItem || !EdInventory.isSword(stack)) return false
        return if (entity.usedItemHand == InteractionHand.MAIN_HAND) {
            EdInventory.isSword(entity.useItem)
        } else {
            entity.useItem.`is`(Items.SHIELD) && EdInventory.isSword(entity.mainHandItem)
        }
    }
}

object EdPlayerUtil {
    fun distanceToBox(entity: Entity): Double {
        val p = mc.player ?: return Double.MAX_VALUE
        val eyes = p.getEyePosition(1.0f)
        val box = entity.boundingBox
        val cx = Mth.clamp(eyes.x, box.minX, box.maxX)
        val cy = Mth.clamp(eyes.y, box.minY, box.maxY)
        val cz = Mth.clamp(eyes.z, box.minZ, box.maxZ)
        return sqrt((eyes.x - cx).pow(2) + (eyes.y - cy).pow(2) + (eyes.z - cz).pow(2))
    }

    fun calculatePerfectRangeToEntity(entity: Entity): Double {
        val p = mc.player ?: return Double.MAX_VALUE
        val eyes = p.getEyePosition(1.0f)
        val box = entity.boundingBox
        val nearest = EdRotationUtil.nearestPointBB(eyes, box)
        return eyes.distanceTo(nearest)
    }

    fun isInTeam(entity: Entity): Boolean {
        val p = mc.player ?: return false
        if (p.isAlliedTo(entity)) return true
        val tag = EntityTaggingManager.getTag(entity)
        return tag.targetingInfo.isFriend
    }

    fun isFriend(entity: Entity): Boolean = FriendManager.isFriend(entity)
    fun isBot(entity: Entity): Boolean = entity is Player && ModuleAntiBot.isBot(entity)
    fun isMob(entity: Entity): Boolean = entity is Enemy || (entity is Mob && entity !is Animal)
    fun isAnimal(entity: Entity): Boolean = entity is Animal

    fun pingMs(): Int {
        val p = mc.player ?: return -1
        val conn = mc.connection ?: return -1
        return conn.getPlayerInfo(p.uuid)?.latency ?: -1
    }

    fun useItemPacket(hand: InteractionHand, yaw: Float = mc.player?.yRot ?: 0f, pitch: Float = mc.player?.xRot ?: 0f): ServerboundUseItemPacket {
        return ServerboundUseItemPacket(hand, 0, yaw, pitch)
    }

    fun sendViaC08(noEvent: Boolean = false) {
        val p = mc.player ?: return
        val main = ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.yRot, p.xRot)
        val off = ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, p.yRot, p.xRot)
        if (noEvent) {
            sendSilentlyAndTrack(main)
            sendSilentlyAndTrack(off)
        } else {
            mc.connection?.send(main)
            mc.connection?.send(off)
        }
    }

    fun getLookVector(yaw: Float, pitch: Float): Vec3 = Entity.calculateViewVector(pitch, yaw)
}

/**
 * Exact Kotlin port of EdMoonlight's CombatRaycast.java.
 */
object EdCombatRaycast {
    private val HORIZONTAL = doubleArrayOf(0.5, 0.15, 0.85)
    private val HEIGHTS = doubleArrayOf(0.5, 0.75, 0.25, 0.9, 0.1, 0.625, 0.375, 0.975, 0.025)

    fun clampToBox(box: AABB, point: Vec3): Vec3 {
        val inset = min(0.025, min(box.xsize, min(box.ysize, box.zsize)) * 0.1)
        return Vec3(
            Mth.clamp(point.x, box.minX + inset, box.maxX - inset),
            Mth.clamp(point.y, box.minY + inset, box.maxY - inset),
            Mth.clamp(point.z, box.minZ + inset, box.maxZ - inset),
        )
    }

    fun canReachPoint(target: Entity?, point: Vec3?, range: Double, throughWalls: Boolean): Boolean =
        target != null && canReachPoint(target.boundingBox, point, range, throughWalls)

    fun canReachPoint(box: AABB?, point: Vec3?, range: Double, throughWalls: Boolean): Boolean {
        val p = mc.player ?: return false
        if (mc.level == null || box == null || point == null || !(range > 0.0)) return false
        val eyes = p.getEyePosition(1.0f)
        val entry = if (box.contains(eyes)) eyes else box.clip(eyes, point).orElse(null) ?: return false
        return eyes.distanceToSqr(entry) <= range * range + 1.0E-7 && (throughWalls || clearTo(eyes, entry))
    }

    fun findVisiblePoint(target: Entity?, preferred: Vec3?, attackRange: Double, searchRange: Double): Vec3? =
        if (target == null) null else findVisiblePoint(target.boundingBox, preferred, attackRange, searchRange)

    fun findVisiblePoint(box: AABB?, preferred: Vec3?, attackRange: Double, searchRange: Double): Vec3? {
        val p = mc.player ?: return null
        if (mc.level == null || box == null) return null
        var fallback: Vec3? = null
        val eyes = p.getEyePosition(1.0f)
        val nearest = EdRotationUtil.nearestPointBB(eyes, box)
        val canBeInAttackRange = eyes.distanceToSqr(nearest) <= attackRange * attackRange + 1.0E-7
        var point = clampToBox(box, preferred ?: box.center)
        if (canReachPoint(box, point, searchRange, false)) {
            if (!canBeInAttackRange || entryInRange(box, point, attackRange)) return point
            fallback = point
        }
        point = clampToBox(box, nearest)
        if (canReachPoint(box, point, searchRange, false)) {
            if (!canBeInAttackRange || entryInRange(box, point, attackRange)) return point
            if (fallback == null) fallback = point
        }
        for (x in HORIZONTAL) {
            for (z in HORIZONTAL) {
                for (y in HEIGHTS) {
                    point = Vec3(
                        Mth.lerp(x, box.minX, box.maxX),
                        Mth.lerp(y, box.minY, box.maxY),
                        Mth.lerp(z, box.minZ, box.maxZ),
                    )
                    if (canReachPoint(box, point, searchRange, false)) {
                        if (!canBeInAttackRange || entryInRange(box, point, attackRange)) return point
                        if (fallback == null) fallback = point
                    }
                }
            }
        }
        return fallback
    }

    private fun entryInRange(box: AABB, point: Vec3, range: Double): Boolean {
        val p = mc.player ?: return false
        val eyes = p.getEyePosition(1.0f)
        val entry = if (box.contains(eyes)) eyes else box.clip(eyes, point).orElse(null) ?: return false
        return eyes.distanceToSqr(entry) <= range * range + 1.0E-7
    }

    fun hitsTarget(target: Entity?, rotations: FloatArray?, range: Double, throughWalls: Boolean): Boolean {
        val p = mc.player ?: return false
        return hitsTarget(target, p.getEyePosition(1.0f), rotations, range, throughWalls)
    }

    fun hitsTarget(target: Entity?, eyes: Vec3?, rotations: FloatArray?, range: Double, throughWalls: Boolean): Boolean =
        target != null && hitsTarget(target.boundingBox, eyes, rotations, range, throughWalls)

    fun hitsTarget(box: AABB?, rotations: FloatArray?, range: Double, throughWalls: Boolean): Boolean {
        val p = mc.player ?: return false
        return hitsTarget(box, p.getEyePosition(1.0f), rotations, range, throughWalls)
    }

    fun hitsTarget(box: AABB?, eyes: Vec3?, rotations: FloatArray?, range: Double, throughWalls: Boolean): Boolean {
        val p = mc.player ?: return false
        if (mc.level == null || box == null || eyes == null || rotations == null || rotations.size < 2 ||
            !rotations[0].isFinite() || !rotations[1].isFinite() || !(range > 0.0)
        ) {
            return false
        }
        val end = eyes.add(Entity.calculateViewVector(rotations[1], rotations[0]).scale(range))
        val entry = if (box.contains(eyes)) eyes else box.clip(eyes, end).orElse(null) ?: return false
        return throughWalls || clearTo(eyes, entry)
    }

    fun clearTo(eyes: Vec3, entry: Vec3): Boolean {
        val lvl = mc.level ?: return false
        val p = mc.player ?: return false
        val block = lvl.clip(ClipContext(eyes, entry, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p))
        return block.type == HitResult.Type.MISS ||
            eyes.distanceToSqr(block.location) + 1.0E-7 >= eyes.distanceToSqr(entry)
    }
}

/**
 * Exact Kotlin port of EdMoonlight's AuraAttackGuard.java.
 */
object EdAuraAttackGuard {
    private data class Origin(
        val generation: Long,
        val entityId: Int,
        val uuid: java.util.UUID,
        val held: ItemStack,
    )

    data class Context(val target: LivingEntity)

    private class PacketKey(packet: Packet<*>, queue: ReferenceQueue<Packet<*>>?) : WeakReference<Packet<*>>(packet, queue) {
        private val hash = System.identityHashCode(packet)
        override fun hashCode(): Int = hash
        override fun equals(other: Any?): Boolean =
            this === other || (other is PacketKey && this.get() != null && this.get() === other.get())
    }

    private val collected = ReferenceQueue<Packet<*>>()
    private val origins = HashMap<PacketKey, Origin>()
    private val active = ThreadLocal<Context?>()

    class Scope(private val previous: Context?) : AutoCloseable {
        override fun close() {
            if (previous == null) active.remove() else active.set(previous)
        }
    }

    fun begin(target: LivingEntity): Scope {
        val prev = active.get()
        if (ModuleKillAura.running) active.set(Context(target))
        return Scope(prev)
    }

    fun isAuraAttack(target: Entity?): Boolean {
        val ctx = active.get()
        return ctx != null && ctx.target === target
    }

    fun trackCurrent(packet: Packet<*>) {
        val ctx = active.get() ?: return
        if (packet is ServerboundPunchPacket ||
            (packet is ServerboundAttackPacket && packet.entityId == ctx.target.id)
        ) {
            track(packet, ctx.target)
        }
    }

    @Synchronized
    fun track(packet: Packet<*>, target: LivingEntity) {
        val p = mc.player ?: return
        expunge()
        origins.putIfAbsent(
            PacketKey(packet, collected),
            Origin(0, target.id, target.uuid, p.mainHandItem.copy()),
        )
    }

    fun allowReplay(packet: Packet<*>): Boolean {
        if (packet !is ServerboundAttackPacket && packet !is ServerboundPunchPacket) return true
        val origin: Origin
        synchronized(this) {
            expunge()
            origin = origins[PacketKey(packet, null)] ?: return true
        }
        val p = mc.player ?: return false
        val lvl = mc.level ?: return false
        if (!mc.isSameThread || !ModuleKillAura.running) {
            return false
        }
        val entity = lvl.getEntity(origin.entityId) as? LivingEntity ?: return false
        if (origin.uuid != entity.uuid || entity !== ModuleKillAura.targetTracker.target ||
            !entity.shouldBeAttacked() ||
            !ItemStack.isSameItemSameComponents(origin.held, p.mainHandItem)
        ) {
            return false
        }
        if (ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating) {
            return true
        }
        if (!EdWireState.hasPos || !EdWireState.hasRot || EdWireState.connectionRef !== mc.connection ||
            EdWireState.slot != p.inventory.realSelectedSlot
        ) {
            return false
        }
        val eyes = Vec3(EdWireState.x, EdWireState.y + p.eyeHeight, EdWireState.z)
        val facing = floatArrayOf(EdWireState.yaw, EdWireState.pitch)
        val pending = floatArrayOf(
            RotationManager.currentRotation?.yaw ?: p.yRot,
            RotationManager.currentRotation?.pitch ?: p.xRot,
        )
        val atkRange = ModuleKillAura.range.interactionRange.toDouble()
        val wallRange = min(atkRange, ModuleKillAura.range.interactionThroughWallsRange.toDouble())
        return EdCombatRaycast.hitsTarget(entity, eyes, facing, atkRange, false) ||
            EdCombatRaycast.hitsTarget(entity, eyes, pending, atkRange, false) ||
            (wallRange > 0.0 &&
                (EdCombatRaycast.hitsTarget(entity, eyes, facing, wallRange, true) ||
                    EdCombatRaycast.hitsTarget(entity, eyes, pending, wallRange, true)))
    }

    private fun expunge() {
        while (true) {
            val key = collected.poll() as? PacketKey ?: break
            origins.remove(key)
        }
    }
}

/**
 * Exact 1.8 / 1.9+ swing+attack packet ordering matching AttackOrder.
 */
object EdAttackOrder {
    fun sendFixedAttack(target: LivingEntity, noEvent: Boolean = false) {
        val p = mc.player ?: return
        val swingFirst = EdProtocol.isLegacy18()
        if (noEvent) {
            val swingPkt = ServerboundPunchPacket.INSTANCE
            val attackPkt = ServerboundAttackPacket(target.id)
            if (swingFirst) {
                EdAuraAttackGuard.trackCurrent(swingPkt)
                sendSilentlyAndTrack(swingPkt)
                p.swing(InteractionHand.MAIN_HAND, p.mainHandItem.attackAnimation, false)
                EdAuraAttackGuard.trackCurrent(attackPkt)
                sendSilentlyAndTrack(attackPkt)
            } else {
                EdAuraAttackGuard.trackCurrent(attackPkt)
                sendSilentlyAndTrack(attackPkt)
                EdAuraAttackGuard.trackCurrent(swingPkt)
                sendSilentlyAndTrack(swingPkt)
                p.swing(InteractionHand.MAIN_HAND, p.mainHandItem.attackAnimation, false)
            }
            p.attack(target)
        } else {
            val gm = mc.gameMode ?: return
            if (swingFirst) {
                p.swing(InteractionHand.MAIN_HAND, p.mainHandItem.attackAnimation, true)
                gm.attack(p, target)
            } else {
                gm.attack(p, target)
                p.swing(InteractionHand.MAIN_HAND, p.mainHandItem.attackAnimation, true)
            }
        }
    }
}

/**
 * Rotation & smoothing utilities matching EdMoonlight's RotationUtil.
 */
object EdRotationUtil {
    val smoothModes = arrayOf(
        "Linear",
        "Bezier",
        "EaseOut",
        "EaseIn",
        "EaseInOut",
        "Sigmoid",
        "Exponential",
        "Elastic",
        "CubicBezier",
        "Instant",
    )

    fun serverRotationArray(): FloatArray {
        val sr = RotationManager.serverRotation
        return floatArrayOf(sr.yaw, sr.pitch)
    }

    fun getRotations(point: Vec3): FloatArray {
        val p = mc.player ?: return floatArrayOf(0f, 0f)
        val eye = p.getEyePosition(1.0f)
        val dx = point.x - eye.x
        val dy = point.y - eye.y
        val dz = point.z - eye.z
        val dist = hypot(dx, dz)
        val yaw = (Math.toDegrees(atan2(dz, dx)) - 90.0).toFloat()
        val pitch = (-Math.toDegrees(atan2(dy, dist))).toFloat()
        return floatArrayOf(yaw, Mth.clamp(pitch, -90f, 90f))
    }

    fun nearestPointBB(eyes: Vec3, box: AABB): Vec3 = Vec3(
        Mth.clamp(eyes.x, box.minX, box.maxX),
        Mth.clamp(eyes.y, box.minY, box.maxY),
        Mth.clamp(eyes.z, box.minZ, box.maxZ),
    )

    fun getBestHitVec(entity: Entity): Vec3 {
        val p = mc.player ?: return entity.boundingBox.center
        return nearestPointBB(p.getEyePosition(1.0f), entity.boundingBox)
    }

    fun heuristics(entity: Entity, base: Vec3): Vec3 {
        val box = entity.boundingBox
        val cx = (box.minX + box.maxX) * 0.5
        val cz = (box.minZ + box.maxZ) * 0.5
        return Vec3(
            Mth.lerp(0.35, base.x, cx),
            Mth.clamp(base.y, box.minY + box.ysize * 0.15, box.maxY - box.ysize * 0.15),
            Mth.lerp(0.35, base.z, cz),
        )
    }

    fun rotationDifference(entity: Entity): Double {
        val p = mc.player ?: return 180.0
        val target = getRotations(entity.boundingBox.center)
        val dYaw = abs(Mth.wrapDegrees(target[0] - p.yRot)).toDouble()
        val dPitch = abs(target[1] - p.xRot).toDouble()
        return hypot(dYaw, dPitch)
    }

    fun distanceFromYaw(entity: Entity): Double {
        val p = mc.player ?: return 180.0
        val target = getRotations(entity.boundingBox.center)
        return abs(Mth.wrapDegrees(target[0] - p.yRot)).toDouble()
    }

    fun sensitivityStep(): Double {
        val f = mc.options.sensitivity().get() * 0.6 + 0.2
        return f * f * f * 8.0 * 0.15
    }

    fun applySensitivityCounts(baseline: Float, counts: Int): Float {
        val step = sensitivityStep().toFloat()
        return baseline + counts * step
    }

    fun applyGCDFix(baseline: FloatArray, desired: FloatArray): FloatArray {
        val step = sensitivityStep().toFloat()
        if (step <= 0f || !step.isFinite()) return desired
        val dYaw = Mth.wrapDegrees(desired[0] - baseline[0])
        val dPitch = desired[1] - baseline[1]
        val fixedYaw = baseline[0] + (dYaw / step).roundToInt() * step
        val fixedPitch = Mth.clamp(baseline[1] + (dPitch / step).roundToInt() * step, -90f, 90f)
        return floatArrayOf(fixedYaw, fixedPitch)
    }

    private fun bezier(t: Double, p0: Float, p1: Float, p2: Float, p3: Float, p4: Float, p5: Float, p6: Float, p7: Float): Double {
        val pts = doubleArrayOf(
            p0.toDouble(), p1.toDouble(), p2.toDouble(), p3.toDouble(),
            p4.toDouble(), p5.toDouble(), p6.toDouble(), p7.toDouble(),
        )
        // De Casteljau evaluation for degree 7 Bezier curve
        val buf = pts.copyOf()
        for (r in 1 until buf.size) {
            for (i in 0 until buf.size - r) {
                buf[i] = (1.0 - t) * buf[i] + t * buf[i + 1]
            }
        }
        return buf[0].coerceIn(0.05, 1.0)
    }

    @Suppress("LongParameterList")
    fun smoothStep(
        baseline: FloatArray,
        target: FloatArray,
        mode: String,
        minYawSpeed: Float,
        maxYawSpeed: Float,
        minPitchSpeed: Float,
        maxPitchSpeed: Float,
        p0: Float, p1: Float, p2: Float, p3: Float, p4: Float, p5: Float, p6: Float, p7: Float,
        elasticity: Float,
        dampingFactor: Float,
        rng: java.util.Random,
    ): FloatArray {
        val dYaw = Mth.wrapDegrees(target[0] - baseline[0])
        val dPitch = target[1] - baseline[1]
        val dist = hypot(dYaw, dPitch).coerceAtLeast(1e-4f)
        val norm = (dist / 180f).coerceIn(0f, 1f).toDouble()

        val factor = when (mode) {
            "Instant" -> 1.0
            "Bezier", "CubicBezier" -> bezier(norm, p0, p1, p2, p3, p4, p5, p6, p7)
            "EaseOut" -> 1.0 - (1.0 - norm).pow(2.0)
            "EaseIn" -> norm * norm
            "EaseInOut" -> if (norm < 0.5) 2.0 * norm * norm else 1.0 - (-2.0 * norm + 2.0).pow(2.0) / 2.0
            "Sigmoid" -> 1.0 / (1.0 + kotlin.math.exp(-8.0 * (norm - 0.5)))
            "Exponential" -> 1.0 - kotlin.math.exp(-4.0 * norm)
            "Elastic" -> {
                val c = (elasticity.toDouble()).coerceIn(0.05, 1.0)
                val d = (dampingFactor.toDouble()).coerceIn(0.05, 1.0)
                (1.0 - kotlin.math.exp(-5.0 * d * norm) * cos(norm * PI * (1.0 + c * 2.0))).coerceIn(0.05, 1.15)
            }
            else -> 1.0
        }.toFloat()

        val yawCap = minYawSpeed + rng.nextFloat() * max(0f, maxYawSpeed - minYawSpeed)
        val pitchCap = minPitchSpeed + rng.nextFloat() * max(0f, maxPitchSpeed - minPitchSpeed)
        val stepYaw = Mth.clamp(dYaw * factor, -yawCap, yawCap)
        val stepPitch = Mth.clamp(dPitch * factor, -pitchCap, pitchCap)
        val next = floatArrayOf(baseline[0] + stepYaw, Mth.clamp(baseline[1] + stepPitch, -90f, 90f))
        return applyGCDFix(baseline, next)
    }

    fun rotationObject(rot: FloatArray): Rotation = Rotation(rot[0], Mth.clamp(rot[1], -90f, 90f), isNormalized = true)
}

/**
 * Helper to ensure listeners are registered once with EventManager.
 */
object EdMoonlightBootstrap {
    @Volatile private var initialized = false
    fun ensureInitialized() {
        if (initialized) return
        initialized = true
        // Touch singleton listeners so their event handlers are active
        EdWireState
        EdBlink
    }
}
