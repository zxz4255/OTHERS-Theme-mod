/*
 * Faithful Kotlin port of EdMoonlight-NextGen ArmorBreaker engine suite:
 *   - ArmorBreakerLadder
 *   - ArmorBreakerGrimReach
 *   - ArmorBreakerServerModel
 *   - ArmorBreakerPlanner
 *   - ArmorBreakerBurst
 *   - ArmorBreakerCalib
 * Adapted to LiquidBounce Nextgen (Minecraft 26.3).
 */
package net.ccbluex.liquidbounce.features.module.modules.combat.edmoonlight

import net.ccbluex.liquidbounce.features.module.modules.movement.ModuleNoJumpDelay
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.monster.Endermite
import net.minecraft.world.entity.monster.Silverfish
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton
import net.minecraft.world.entity.monster.spider.Spider
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.ShearsItem
import net.minecraft.world.item.component.ItemAttributeModifiers
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.VoxelShape
import java.lang.reflect.Field
import java.util.Arrays
import java.util.Collections
import java.util.Objects
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

// =========================================================================
// 1. ArmorBreakerLadder
// =========================================================================
class ArmorBreakerLadder {
    val slots = IntArray(36)
    val scores = FloatArray(36)
    var size = 0

    fun build(
        inventory: Inventory,
        includeAxe: Boolean,
        keepEqual: Boolean,
        onlyDiamondAxe: Boolean,
        minSharpness: Float,
        serverKey: Boolean = false,
    ) {
        size = 0
        for (i in 0 until 36) {
            val stack = inventory.getItem(i)
            if (stack.isEmpty) continue
            if (EdInventory.isSword(stack)) {
                offer(i, if (serverKey) serverDamage(stack) else ModuleEdArmorBreaker.calculateWeaponScore(stack), keepEqual)
            }
            if (EdInventory.isAxe(stack) &&
                includeAxe &&
                (!onlyDiamondAxe || stack.`is`(Items.DIAMOND_AXE)) &&
                EdInventory.sharpness(stack) >= minSharpness
            ) {
                val score = if (serverKey) {
                    serverDamage(stack)
                } else {
                    legacyMaterialDamage(stack) + EdInventory.sharpness(stack) * 1.25f + 100.0f
                }
                offer(i, score, keepEqual)
            }
        }
        // Stable insertion sort ascending
        for (i in 1 until size) {
            val key = scores[i]
            val slot = slots[i]
            var j = i - 1
            while (j >= 0 && scores[j].compareTo(key) > 0) {
                scores[j + 1] = scores[j]
                slots[j + 1] = slots[j]
                j--
            }
            scores[j + 1] = key
            slots[j + 1] = slot
        }
    }

    private fun offer(slot: Int, score: Float, keepEqual: Boolean) {
        if (!keepEqual) {
            val bits = java.lang.Float.floatToIntBits(score)
            for (k in 0 until size) {
                if (java.lang.Float.floatToIntBits(scores[k]) == bits) return
            }
        }
        scores[size] = score
        slots[size] = slot
        size++
    }

    fun keepTop(n: Int) {
        if (n > 0 && size > n) {
            val from = size - n
            System.arraycopy(slots, from, slots, 0, n)
            System.arraycopy(scores, from, scores, 0, n)
            size = n
        }
    }

    fun removeAxes(inventory: Inventory) {
        var w = 0
        for (r in 0 until size) {
            val stack = inventory.getItem(slots[r])
            if (!EdInventory.isAxe(stack)) {
                slots[w] = slots[r]
                scores[w] = scores[r]
                w++
            }
        }
        size = w
    }

    fun containsStack(inventory: Inventory, held: ItemStack?): Boolean {
        for (k in 0 until size) {
            if (inventory.getItem(slots[k]) === held) return true
        }
        return false
    }

    companion object {
        fun serverDamage(stack: ItemStack?): Float =
            itemAttr(stack) + EdInventory.sharpness(stack) * 1.25f

        fun itemAttr(stack: ItemStack?): Float {
            if (stack == null || stack.isEmpty) return 1.0f
            val modifiers: ItemAttributeModifiers? = stack.get(DataComponents.ATTRIBUTE_MODIFIERS)
            val defaults: ItemAttributeModifiers? = stack.item.components().get(DataComponents.ATTRIBUTE_MODIFIERS)
            val itemMod: Float = if (!Objects.equals(modifiers, defaults)) {
                var sum = 0.0f
                if (modifiers != null) {
                    for (entry in modifiers.modifiers()) {
                        val mod = entry.modifier()
                        if (entry.slot().test(EquipmentSlot.MAINHAND) &&
                            entry.attribute() == Attributes.ATTACK_DAMAGE &&
                            mod.operation() == AttributeModifier.Operation.ADD_VALUE
                        ) {
                            sum += mod.amount().toFloat()
                        }
                    }
                }
                sum
            } else if (EdInventory.isSword(stack)) {
                4.0f + legacyMaterialDamage(stack)
            } else if (EdInventory.isAxe(stack)) {
                3.0f + legacyMaterialDamage(stack)
            } else if (EdInventory.isPickaxe(stack)) {
                2.0f + legacyMaterialDamage(stack)
            } else if (EdInventory.isShovel(stack)) {
                1.0f + legacyMaterialDamage(stack)
            } else {
                0.0f
            }
            return 1.0f + itemMod
        }

        fun legacyMaterialDamage(stack: ItemStack): Float {
            val name = BuiltInRegistries.ITEM.getKey(stack.item).path
            return when {
                name.startsWith("stone_") -> 1.0f
                name.startsWith("iron_") -> 2.0f
                name.startsWith("diamond_") || name.startsWith("netherite_") -> 3.0f
                else -> 0.0f
            }
        }

        fun isCandidate(stack: ItemStack?, includeAxe: Boolean, onlyDiamondAxe: Boolean, minSharpness: Float): Boolean {
            if (stack == null || stack.isEmpty) return false
            if (EdInventory.isSword(stack)) return true
            return EdInventory.isAxe(stack) &&
                includeAxe &&
                (!onlyDiamondAxe || stack.`is`(Items.DIAMOND_AXE)) &&
                EdInventory.sharpness(stack) >= minSharpness
        }

        fun isDipItem(stack: ItemStack?): Boolean {
            if (stack == null || stack.isEmpty) return false
            val item = stack.item
            if (EdInventory.isSword(stack) || EdInventory.isAxe(stack)) return false
            return item is BlockItem || EdInventory.isPickaxe(stack) || EdInventory.isShovel(stack) ||
                item is ShearsItem || item.javaClass == Item::class.java
        }
    }
}

// =========================================================================
// 2. ArmorBreakerGrimReach
// =========================================================================
object ArmorBreakerGrimReach {
    private var hasPos = false
    private var x = 0.0
    private var y = 0.0
    private var z = 0.0
    private var hasRot = false
    private var yaw = 0f
    private var pitch = 0f
    private var lastYaw = 0f
    private var lastPitch = 0f
    var buffer = 0.0
    private var pending: LivingEntity? = null
    private var px = 0.0
    private var py = 0.0
    private var pz = 0.0

    var dbgAttacks = 0
    var dbgCancel = 0
    var dbgMiss = 0

    fun reset() {
        hasPos = false
        hasRot = false
        buffer = 0.0
        pending = null
    }

    private fun modern(): Boolean = EdProtocol.isModern19Plus()

    fun onFlying(f: ServerboundMovePlayerPacket) {
        if (f.hasRot) {
            if (hasRot) {
                lastYaw = yaw
                lastPitch = pitch
            } else {
                lastYaw = f.yRot
                lastPitch = f.xRot
            }
            yaw = f.yRot
            pitch = f.xRot
            hasRot = true
        }
        val pend = pending
        if (pend != null) {
            val hit = !hasRot || hits(pend, px, py, pz, yaw, pitch) || hits(pend, px, py, pz, lastYaw, pitch) ||
                (modern() && hits(pend, px, py, pz, lastYaw, lastPitch))
            if (hit) {
                buffer = max(0.0, buffer - 0.25)
            } else {
                buffer = 1.0
                dbgMiss++
            }
            pending = null
        }
        if (f.hasPos) {
            x = f.x
            y = f.y
            z = f.z
            hasPos = true
        }
    }

    fun onAttack(target: LivingEntity): Int {
        if (!hasPos) return 0
        dbgAttacks++
        val cancel: Boolean
        if (buffer != 0.0) {
            val hit = !hasRot || hits(target, x, y, z, yaw, pitch)
            cancel = !hit
            buffer = if (hit) max(0.0, buffer - 0.25) else 1.0
        } else {
            cancel = minReach(target, x, y, z) > 3.0
        }
        if (pending == null || pending !== target) {
            pending = target
            px = x
            py = y
            pz = z
        }
        if (cancel) dbgCancel++
        return if (cancel) 1 else 0
    }

    fun aimNow(target: LivingEntity): Boolean = !hasPos || !hasRot || hits(target, x, y, z, yaw, pitch)

    private fun eyes(): DoubleArray = if (modern()) doubleArrayOf(1.62, 1.54) else doubleArrayOf(1.62, 1.62 - 0.08)

    private fun boxes(target: LivingEntity): Array<AABB> {
        val e = if (modern()) 0.03 else 0.1
        val client = target.boundingBox.inflate(e, e, e)
        val serverPos = target.position()
        val hw = target.bbWidth / 2.0 + e
        val server = AABB(serverPos.x - hw, serverPos.y - e, serverPos.z - hw, serverPos.x + hw, serverPos.y + target.bbHeight + e, serverPos.z + hw)
        return arrayOf(client, server)
    }

    private fun hits(target: LivingEntity, fx: Double, fy: Double, fz: Double, yw: Float, pt: Float): Boolean {
        val look = EdPlayerUtil.getLookVector(yw, pt)
        val bs = boxes(target)
        for (eye in eyes()) {
            val eyePos = Vec3(fx, fy + eye, fz)
            val end = eyePos.add(look.x * 6.0, look.y * 6.0, look.z * 6.0)
            for (b in bs) {
                if (b.contains(eyePos)) return true
                val hit = b.clip(eyePos, end)
                if (hit.isPresent && eyePos.distanceTo(hit.get()) <= 3.0) return true
            }
        }
        return false
    }

    private fun minReach(target: LivingEntity, fx: Double, fy: Double, fz: Double): Double {
        var best = Double.MAX_VALUE
        for (eye in eyes()) {
            val ey = fy + eye
            for (b in boxes(target)) {
                val dx = fx - max(b.minX, min(fx, b.maxX))
                val dy = ey - max(b.minY, min(ey, b.maxY))
                val dz = fz - max(b.minZ, min(fz, b.maxZ))
                best = min(best, sqrt(dx * dx + dy * dy + dz * dz))
            }
        }
        return best
    }
}

// =========================================================================
// 3. ArmorBreakerServerModel
// =========================================================================
object ArmorBreakerServerModel {
    @Volatile private var wireItemAttr = Float.NaN
    @Volatile private var serverOnGround = true
    @Volatile private var serverFallDistance = 0.0f
    @Volatile private var lastY = Double.NaN
    @Volatile private var lastX = 0.0
    @Volatile private var lastZ = 0.0
    @Volatile private var wireSlot = -1
    @Volatile private var queuing = false

    private val queued: MutableSet<Packet<*>> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))
    val wireHits: ConcurrentLinkedQueue<FloatArray> = ConcurrentLinkedQueue()

    var nextOwn = false
    @Volatile var wireTick = 0
    @Volatile var blockOwed = false

    private val jumpTriggerField: Field? = runCatching {
        Player::class.java.getDeclaredField("jumpTriggerTime").apply { isAccessible = true }
    }.getOrNull()

    private fun jumpTriggerTime(player: LocalPlayer): Int = runCatching {
        jumpTriggerField?.getInt(player) ?: 0
    }.getOrDefault(0)

    fun wireHeld(player: LocalPlayer): ItemStack {
        val s = wireSlot
        return if (s in 0..8) player.inventory.getItem(s) else player.mainHandItem
    }

    fun onQueued(packet: Packet<*>) {
        if (packet is ServerboundMovePlayerPacket) {
            queuing = true
            onWire(packet)
            queuing = false
            queued.add(packet)
        }
    }

    private fun onWireAttack(c02: ServerboundAttackPacket) {
        val player = mc.player ?: return
        if (wireHits.size > 64) return
        val e = player.level().getEntity(c02.entityId) as? LivingEntity ?: return
        val attr = serverAttr(player)
        val crit = predictCrit(player)
        val amount = predictAmount(attr, crit, wireHeld(player), e)
        ArmorBreakerGrimReach.onAttack(e)
        wireHits.add(floatArrayOf(e.id.toFloat(), amount, if (nextOwn) 1.0f else 0.0f, wireTick.toFloat()))
        nextOwn = false
    }

    fun onWire(packet: Packet<*>) {
        if (packet is ServerboundMovePlayerPacket && !queuing) {
            ArmorBreakerGrimReach.onFlying(packet)
        }
        if (packet is ServerboundAttackPacket) {
            onWireAttack(packet)
            return
        }
        if (packet is ServerboundUseItemPacket) {
            blockOwed = false
            return
        }
        if (packet is ServerboundSetCarriedItemPacket) {
            wireSlot = packet.slot
            return
        }
        if (packet !is ServerboundMovePlayerPacket || queued.remove(packet)) return
        val player = mc.player ?: return
        wireItemAttr = ArmorBreakerLadder.itemAttr(wireHeld(player))
        val ground = packet.onGround
        val fromY = if (lastY.isNaN()) (if (packet.hasPos) packet.y else player.y) else lastY
        val srvDy = if (packet.hasPos && !lastY.isNaN()) packet.y - lastY else 0.0
        val sm = srvStep(srvMotionY, fromY, srvGroundTop, serverOnGround, ground, srvDy, srvJumpV)
        srvMotionY = sm
        synchronized(srvHist) {
            srvHist[srvHistN % srvHist.size] = sm
            srvHistN++
        }
        if (packet.hasPos) {
            val y = packet.y
            val dy = if (lastY.isNaN()) 0.0 else y - lastY
            lastY = y
            lastX = packet.x
            lastZ = packet.z
            if (ground) {
                serverFallDistance = 0.0f
            } else if (dy < 0.0 && dy > -10.0) {
                serverFallDistance = (serverFallDistance - dy).toFloat()
            }
        } else if (ground) {
            serverFallDistance = 0.0f
        }
        serverOnGround = ground
    }

    fun wireAttr(): Float = wireItemAttr
    fun lastGround(): Boolean = serverOnGround

    @Volatile private var srvMotionY = -0.0784
    @Volatile private var srvGroundTop = Double.NaN
    @Volatile private var srvJumpV = 0.42
    private val srvHist = DoubleArray(8)
    private var srvHistN = 0
    @Volatile var kbBack = 2

    private fun srvStep(m0: Double, fromY: Double, groundTop: Double, prevGround: Boolean, ground: Boolean, dy: Double, jumpV: Double): Double {
        var m = if (abs(m0) < 0.005) 0.0 else m0
        if (m < 0.0 && !groundTop.isNaN() && fromY + m <= groundTop + 1.0E-7) {
            m = 0.0
        }
        m = (m - 0.08) * 0.98
        if (prevGround && !ground && dy > 0.0) {
            m = jumpV
        }
        return m
    }

    private fun kbVyFrom(m: Double): Double = min(0.4, m / 2.0 + 0.4)

    fun refreshPacket(): ServerboundMovePlayerPacket {
        val hc = mc.player?.horizontalCollision ?: false
        return if (lastY.isNaN()) {
            ServerboundMovePlayerPacket.StatusOnly(serverOnGround, hc)
        } else {
            ServerboundMovePlayerPacket.Pos(lastX, lastY, lastZ, serverOnGround, hc)
        }
    }

    fun setCritState(want: Boolean): Boolean {
        if (lastY.isNaN()) return false
        val hc = mc.player?.horizontalCollision ?: false
        if (want) {
            sendSilentlyAndTrack(ServerboundMovePlayerPacket.Pos(lastX, lastY + 0.0625, lastZ, false, hc))
            sendSilentlyAndTrack(ServerboundMovePlayerPacket.Pos(lastX, lastY, lastZ, false, hc))
        } else {
            sendSilentlyAndTrack(ServerboundMovePlayerPacket.Pos(lastX, lastY, lastZ, true, hc))
        }
        return true
    }

    fun predictCritAfter(player: LocalPlayer, c03: ServerboundMovePlayerPacket): Boolean {
        val ground = c03.onGround
        var fd = serverFallDistance
        if (ground) {
            fd = 0.0f
        } else if (c03.hasPos && !lastY.isNaN()) {
            val dy = c03.y - lastY
            if (dy < 0.0 && dy > -10.0) fd = (fd - dy).toFloat()
        }
        return fd > 0.0f && !ground && !player.onClimbable() && !player.isInWater &&
            !player.hasEffect(MobEffects.BLINDNESS) && player.vehicle == null
    }

    fun wireCritState(): Boolean = serverFallDistance > 0.0f && !serverOnGround

    fun reset() {
        queued.clear()
        wireItemAttr = Float.NaN
        wireSlot = -1
        serverOnGround = true
        serverFallDistance = 0.0f
        lastY = Double.NaN
        blockOwed = false
        ArmorBreakerGrimReach.reset()
        resetKnockback()
    }

    fun predictCrit(player: LocalPlayer): Boolean =
        serverFallDistance > 0.0f && !serverOnGround && !player.onClimbable() && !player.isInWater &&
            !player.hasEffect(MobEffects.BLINDNESS) && player.vehicle == null

    private var landedTick = -1000
    private var lastOnGround = true
    private var bhop = false

    fun trackJump(player: LocalPlayer) {
        val ground = player.onGround()
        if (ground && !lastOnGround) {
            landedTick = player.tickCount
        } else if (!ground && lastOnGround) {
            bhop = player.tickCount - landedTick <= 2
        } else if (ground && player.tickCount - landedTick > 2) {
            bhop = false
        }
        lastOnGround = ground
        kbPreTick = player.tickCount
        val box = player.boundingBox
        var top = Double.NaN
        for (shape in player.level().getBlockCollisions(player, box.expandTowards(0.0, -4.0, 0.0))) {
            val shapeTop = shape.max(Direction.Axis.Y)
            if (shapeTop <= box.minY + 1.0E-7 && (top.isNaN() || shapeTop > top)) {
                top = shapeTop
            }
        }
        srvGroundTop = top
        val boost = player.getEffect(MobEffects.JUMP_BOOST)
        srvJumpV = 0.42 + if (boost == null) 0.0 else (boost.amplifier + 1) * 0.1
    }

    private var kbTick = -1000
    private var kbInterval = 0
    private var kbVy = 0.0
    @Volatile private var kbHurtNanos = 0L
    private var kbPending = false
    private var kbPreTick = -1000
    var dbgKb = 0
    var dbgKbOnTime = 0

    fun onSelfHurtPacket() {
        kbHurtNanos = System.nanoTime()
    }

    private fun hurtSignal(): Boolean {
        val t = kbHurtNanos
        return t != 0L && System.nanoTime() - t < 150_000_000L
    }

    fun onSelfVelocity() {
        if (hurtSignal()) {
            kbHurtNanos = 0L
            kbPending = true
        }
    }

    fun trackKnockback(player: LocalPlayer) {
        if (!kbPending) return
        kbPending = false
        val now = player.tickCount
        dbgKb++
        if (kbInterval > 0 && kbTick + 10 == now) dbgKbOnTime++
        val gap = now - kbTick
        kbInterval = if (gap in 10..16) gap else 0
        kbTick = now
        kbVy = player.deltaMovement.y
    }

    fun nextKnockback(now: Int): Int {
        if (kbInterval == 0) return -1
        var next = kbTick + 10
        if (next <= now) {
            if (now - next >= 2) return -1
            next = now + 1
        }
        return next
    }

    fun resetKnockback() {
        kbTick = -1000
        kbInterval = 0
        kbPending = false
        kbHurtNanos = 0L
    }

    private class SrvCtx(val hist: DoubleArray, val pending: Boolean, val lastY: Double, val ground: Boolean, val back: Int)

    private fun srvStepClip(m0: Double, fromY: Double, clip: (Double, Double) -> Double, prevGround: Boolean, ground: Boolean, dy: Double, jumpV: Double): Double {
        var m = if (abs(m0) < 0.005) 0.0 else m0
        if (m < 0.0 && clip(fromY, m) != m) m = 0.0
        m = (m - 0.08) * 0.98
        if (prevGround && !ground && dy > 0.0) m = jumpV
        return m
    }

    fun forecastCrit(
        player: LocalPlayer,
        moved: Boolean,
        firstCrit: Boolean,
        out: BooleanArray,
        len: Int,
        kb: Boolean,
        stepShift: Int,
    ): Int {
        out[0] = firstCrit
        if (player.onClimbable() || player.isInWater || player.hasEffect(MobEffects.BLINDNESS) ||
            player.vehicle != null || player.abilities.flying
        ) {
            for (k in 1 until len) out[k] = false
            return len
        }
        val box = player.boundingBox
        val boxes = ArrayList<VoxelShape>()
        player.level().getBlockCollisions(player, box.expandTowards(0.0, 3.0, 0.0).expandTowards(0.0, -4.0, 0.0)).forEach(boxes::add)
        val y0 = player.y
        val clip: (Double, Double) -> Double = { yy, dy0 ->
            var dy = dy0
            val b = box.move(0.0, yy - y0, 0.0)
            for (i in 0 until boxes.size) {
                dy = boxes[i].collide(Direction.Axis.Y, b, dy)
            }
            dy
        }
        val held = player.input.keyPresses.jump
        val noDelay = ModuleNoJumpDelay.running
        val boost = player.getEffect(MobEffects.JUMP_BOOST)
        val jumpV = 0.42 + if (boost == null) 0.0 else (boost.amplifier + 1) * 0.1
        val now = player.tickCount
        val packetTime = now == kbPreTick && !moved && stepShift == 0
        if (!moved && stepShift == 0 && !packetTime) trackKnockback(player)
        val next = if (kb) nextKnockback(now) else -1
        var kbStep = if (next < 0) -1 else next - now + 1 - stepShift
        if (kb && packetTime && (kbPending || hurtSignal())) kbStep = 1

        val hist: DoubleArray
        synchronized(srvHist) {
            val n = min(srvHistN, srvHist.size)
            hist = DoubleArray(n)
            for (i in 0 until n) hist[i] = srvHist[(srvHistN - n + i) % srvHist.size]
        }
        val srv = SrvCtx(hist, moved || stepShift == 1, if (lastY.isNaN()) y0 else lastY, serverOnGround, kbBack)

        var y = y0
        var vy = player.deltaMovement.y
        var fd = if (player.onGround()) 0.0f else player.fallDistance.toFloat()
        var ground = player.onGround()
        var jt = if (noDelay) 0 else jumpTriggerTime(player)
        val mSeq = DoubleArray(srv.hist.size + len + 2)
        var mn = 0
        for (v in srv.hist) mSeq[mn++] = v
        var sm = if (mn > 0) mSeq[mn - 1] else -0.0784
        var sy = srv.lastY
        var sg = srv.ground
        if (srv.pending) {
            sm = srvStepClip(sm, sy, clip, sg, ground, y - sy, jumpV)
            sg = ground
            sy = y
            mSeq[mn++] = sm
        }

        for (k in 1 until len) {
            if (k == 1 && moved) {
                out[k] = !ground && fd > 0.0f
                continue
            }
            if (kbStep > 0 && k >= kbStep && (k - kbStep) % 10 == 0) {
                vy = if (mn > 0) kbVyFrom(mSeq[max(0, mn - 1 - srv.back)]) else kbVy
            }
            if (jt > 0) jt--
            if (abs(vy) < 0.005) vy = 0.0
            if (held) {
                if (ground && jt == 0) {
                    vy = jumpV
                    jt = if (noDelay) 0 else 10
                }
            } else {
                jt = 0
                if (ground && bhop) vy = jumpV
            }
            val dy = clip(y, vy)
            val hit = dy != vy
            ground = hit && vy < 0.0
            y += dy
            if (ground) fd = 0.0f else if (dy < 0.0) fd = (fd - dy).toFloat()
            if (hit) vy = 0.0
            vy = (vy - 0.08) * 0.98
            out[k] = !ground && fd > 0.0f
            sm = srvStepClip(sm, sy, clip, sg, ground, y - sy, jumpV)
            sg = ground
            sy = y
            mSeq[mn++] = sm
        }
        return len
    }

    fun predictNextCrit(player: LocalPlayer, moved: Boolean): Boolean {
        if (player.onClimbable() || player.isInWater || player.hasEffect(MobEffects.BLINDNESS) || player.vehicle != null) {
            return false
        }
        if (moved) return player.fallDistance > 0.0 && !player.onGround()
        val dy = player.deltaMovement.y
        if (dy < 0.0 && player.level().getBlockCollisions(player, player.boundingBox.expandTowards(0.0, dy, 0.0)).iterator().hasNext()) {
            return false
        }
        val fd = if (player.onGround()) 0.0 else player.fallDistance
        return (if (dy < 0.0) fd - dy else fd) > 0.0
    }

    fun serverAttr(player: LocalPlayer): Float {
        val item = if (wireItemAttr.isNaN()) ArmorBreakerLadder.itemAttr(player.mainHandItem) else wireItemAttr
        return withPotions(player, item)
    }

    fun withPotions(player: LocalPlayer, base: Float): Float {
        val weakness = player.getEffect(MobEffects.WEAKNESS)
        val strength = player.getEffect(MobEffects.STRENGTH)
        return withPotions(base, weakness?.amplifier ?: -1, strength?.amplifier ?: -1)
    }

    fun withPotions(base: Float, weaknessAmp: Int, strengthAmp: Int): Float {
        var v = base.toDouble()
        if (weaknessAmp >= 0) v += -0.5 * (weaknessAmp + 1)
        if (strengthAmp >= 0) v *= 1.0 + 1.3 * (strengthAmp + 1)
        return max(0.0, min(2048.0, v)).toFloat()
    }

    fun predictAmount(attr: Float, crit: Boolean, weapon: ItemStack?, target: LivingEntity?): Float {
        var bonus = EdInventory.sharpness(weapon) * 1.25f
        if (target is Zombie || target is AbstractSkeleton || target is WitherBoss) {
            bonus += EdInventory.smite(weapon) * 2.5f
        } else if (target is Spider || target is Silverfish || target is Endermite) {
            bonus += EdInventory.baneOfArthropods(weapon) * 2.5f
        }
        return (if (crit && attr > 0.0f) attr * 1.5f else attr) + bonus
    }
}

// =========================================================================
// 4. ArmorBreakerPlanner (20-tick rolling DP)
// =========================================================================
class ArmorBreakerPlanner {
    companion object {
        const val MAX_ITEMS = 36
        private const val UNSET = Int.MIN_VALUE
        private const val CRIT_RUN = 3
        private val WEIGHT = IntArray(64).also { arr ->
            var w = 10000.0
            for (t in arr.indices) {
                arr[t] = w.roundToLong().toInt()
                w *= 0.95
            }
        }

        fun amount(a: Float, crit: Boolean, b: Float): Float =
            (if (crit && a > 0.0f) a * 1.5f else a) + b
    }

    val attr = FloatArray(MAX_ITEMS)
    val bonus = FloatArray(MAX_ITEMS)
    val sword = BooleanArray(MAX_ITEMS)
    var n = 0
    var interval = 10
    var horizon = 20
    var hitGap = 1
    var critNow = false
    var critNext = false
    val critPlan = BooleanArray(64)
    var critPlanLen = 0
    var allowSkip = false
    var skipMargin = 0.04
    var blocking = false
    var frozen = false
    var refreshMax = 0
    var refreshLeft = 0
    var edgeRisk = 0.0

    var predicted = 0.0f
    var accepted = false
    var skip = false
    var refresh = false

    private val attrs = FloatArray(MAX_ITEMS + 1)
    private var attrCount = 0
    private val srcIds = IntArray(MAX_ITEMS + 1)
    private var srcCount = 0
    private var vals = FloatArray(64)
    private var valCount = 0
    private var memoV = IntArray(0)
    private var stampV = IntArray(0)
    private var memoW = IntArray(0)
    private var stampW = IntArray(0)
    private var stamp = 0
    private var curAttrId = 0
    private var dimS = 0
    private var dimG = 0
    private var dimR = 1

    fun clear() {
        n = 0
    }

    fun add(itemAttr: Float, itemBonus: Float, isSword: Boolean) {
        if (n >= MAX_ITEMS) return
        attr[n] = itemAttr
        bonus[n] = itemBonus
        sword[n] = isSword
        n++
    }

    private fun loss(d: Float): Int {
        val x = if (blocking) (1.0f + d) * 0.5f else d
        return max(1, (x / 4.0f).toInt())
    }

    private fun critAt(t: Int): Boolean {
        if (critPlanLen > 0) return t < critPlanLen && critPlan[t]
        return if (t == 0) critNow else t <= CRIT_RUN && critNext
    }

    fun prepare(curAttr: Float, ld: Float) {
        attrCount = 0
        srcCount = 0
        var anySword = false
        for (i in 0 until n) anySword = anySword || sword[i]
        for (i in 0 until n) {
            if (!anySword || sword[i]) {
                val id = attrId(attr[i], true)
                var dup = false
                for (k in 0 until srcCount) dup = dup || (srcIds[k] == id)
                if (!dup) srcIds[srcCount++] = id
            }
        }
        curAttrId = attrId(curAttr, true)

        val cap = 1 + attrCount * 2 * max(1, n)
        if (vals.size < cap) vals = FloatArray(cap)
        valCount = 0
        vals[valCount++] = ld
        for (a in 0 until attrCount) {
            for (i in 0 until n) {
                vals[valCount++] = amount(attrs[a], false, bonus[i])
                vals[valCount++] = amount(attrs[a], true, bonus[i])
            }
        }
        Arrays.sort(vals, 0, valCount)
        var w = 0
        for (i in 0 until valCount) {
            if (w == 0 || vals[w - 1].compareTo(vals[i]) != 0) vals[w++] = vals[i]
        }
        valCount = w
        dimS = interval + 1
        dimG = max(1, hitGap) + 1
        dimR = if (frozen) max(0, refreshMax) + 1 else 1
        val sizeV = (horizon + 1) * attrCount * dimR * dimS * (valCount + 1) * dimG
        if (memoV.size < sizeV) {
            memoV = IntArray(sizeV)
            stampV = IntArray(sizeV)
        }
        if (memoW.size < sizeV) {
            memoW = IntArray(sizeV)
            stampW = IntArray(sizeV)
        }
        if (++stamp == UNSET) {
            Arrays.fill(stampV, 0)
            Arrays.fill(stampW, 0)
            stamp = 1
        }
    }

    private fun attrId(a: Float, insert: Boolean): Int {
        for (k in 0 until attrCount) {
            if (attrs[k].compareTo(a) == 0) return k
        }
        if (!insert) return -1
        attrs[attrCount] = a
        return attrCount++
    }

    private fun valId(v: Float): Int {
        val i = Arrays.binarySearch(vals, 0, valCount, v)
        return if (i >= 0) i else 0
    }

    private fun gapCap(): Int = dimG - 1
    private fun open(g: Int): Boolean = g >= gapCap()
    private fun nextGap(g: Int): Int = min(g + 1, gapCap())
    private fun gapOf(sinceAccept: Int): Int = min(max(sinceAccept, 0), gapCap())
    private fun clampR(r: Int): Int = max(0, min(r, dimR - 1))
    private fun curX(): Int = curAttrId * dimR + (if (frozen) clampR(refreshLeft) else 0)
    private fun isEdge(s: Int): Boolean = edgeRisk > 0.0 && s == interval - 1

    private fun edgeMix(r: Int, t: Int, a: Int, v: Float): Int {
        val early = loss(v) * WEIGHT[t] + stage(t + 1, 1, valId(v), nextGap(0), a * dimR + dimR - 1)
        return ((1.0 - edgeRisk) * r + edgeRisk * early).roundToLong().toInt()
    }

    private fun value(t: Int, x: Int, s: Int, vi: Int, g: Int): Int {
        if (t >= horizon) return 0
        val a = x / dimR
        val key = (((t * attrCount * dimR + x) * dimS + s) * (valCount + 1) + vi) * dimG + g
        if (stampV[key] == stamp) return memoV[key]

        val fresh = s >= interval
        val ld = if (fresh) 0.0f else vals[vi]
        val crit = critAt(t)
        val idle = stage(t + 1, min(s + 1, interval), vi, nextGap(g), x)
        var best = idle
        if (open(g)) {
            val edge = isEdge(s)
            for (i in 0 until n) {
                val v = amount(attrs[a], crit, bonus[i])
                var r = if (fresh || v > ld) {
                    val gain = if (fresh) loss(v) else loss(v - ld)
                    val ns = if (fresh) 1 else min(s + 1, interval)
                    val nx = if (fresh) a * dimR + dimR - 1 else x
                    gain * WEIGHT[t] + stage(t + 1, ns, valId(v), nextGap(0), nx)
                } else if (edge) {
                    idle
                } else {
                    continue
                }
                if (edge) r = edgeMix(r, t, a, v)
                if (r > best) best = r
            }
        }
        stampV[key] = stamp
        memoV[key] = best
        return best
    }

    private fun stage(t: Int, s: Int, vi0: Int, g: Int, x0: Int): Int {
        if (t >= horizon) return 0
        val vi = if (s >= interval) valCount else vi0
        val x = if (frozen) x0 else 0
        val key = (((t * attrCount * dimR + x) * dimS + s) * (valCount + 1) + vi) * dimG + g
        if (stampW[key] == stamp) return memoW[key]

        var best: Int
        if (frozen) {
            best = value(t, x, s, vi, g)
            val a = x / dimR
            val r = x % dimR
            if (r > 0) {
                for (k in 0 until srcCount) {
                    if (srcIds[k] != a) {
                        best = max(best, value(t, srcIds[k] * dimR + r - 1, s, vi, g))
                    }
                }
            }
        } else if (srcCount == 0) {
            best = value(t, curAttrId * dimR, s, vi, g)
        } else {
            best = 0
            for (k in 0 until srcCount) {
                best = max(best, value(t, srcIds[k] * dimR, s, vi, g))
            }
        }
        stampW[key] = stamp
        memoW[key] = best
        return best
    }

    fun pickHit(held: Int, ld: Float, since: Int, sinceAccept: Int, forced: Boolean): Int {
        val s = min(max(since, 0), interval)
        val g = gapOf(sinceAccept)
        val fresh = s >= interval
        val openNow = open(g)
        val vi = if (fresh) valCount else valId(ld)
        val ns0 = min(s + 1, interval)
        var pick = -1
        val skipOption = forced && allowSkip && fresh && openNow
        val x0 = curX()
        val skipScore = stage(1, ns0, vi, nextGap(g), x0).toDouble()
        var bestScore = if (!forced) skipScore else Double.NEGATIVE_INFINITY
        predicted = 0.0f
        accepted = false
        val a = attrs[curAttrId]
        val crit0 = critAt(0)
        for (i in 0 until n) {
            val v = amount(a, crit0, bonus[i])
            val gain: Int
            var r: Int
            if (openNow && (fresh || v > ld)) {
                gain = if (fresh) loss(v) else loss(v - ld)
                val nx = if (fresh) curAttrId * dimR + dimR - 1 else x0
                r = gain * WEIGHT[0] + stage(1, if (fresh) 1 else ns0, valId(v), nextGap(0), nx)
            } else {
                gain = 0
                r = stage(1, ns0, vi, nextGap(g), x0)
            }
            if (openNow && isEdge(s)) r = edgeMix(r, 0, curAttrId, v)
            val score = r -
                (if (i != held) 0.4 else 0.0) -
                (if (sword[i]) 0.0 else 0.2) +
                (if (gain > 0) 0.3 + min(v, 99.0f) * 0.0001 else 0.0) -
                (if (!openNow && (fresh || v > ld)) 0.1 + min(v, 99.0f) * 0.001 else 0.0)
            if (score > bestScore) {
                bestScore = score
                pick = i
                predicted = v
                accepted = gain > 0
            }
        }
        skip = false
        if (skipOption && pick >= 0 && skipScore > bestScore * (1.0 + skipMargin)) {
            skip = true
            predicted = 0.0f
            accepted = false
            return -1
        }
        return pick
    }

    fun pickStage(held: Int, ld: Float, since: Int, sinceAccept: Int): Int {
        refresh = false
        if (srcCount == 0 || (frozen && refreshLeft <= 0)) return -1
        val s = min(max(since, 0), interval)
        val vi = if (s >= interval) valCount else valId(ld)
        val g = gapOf(sinceAccept)
        var anySword = false
        for (i in 0 until n) anySword = anySword || sword[i]

        var pick = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (j in 0 until n) {
            if (anySword && !sword[j]) continue
            val id = attrId(attr[j], false)
            val x = if (!frozen) {
                id * dimR
            } else if (id == curAttrId) {
                curX()
            } else {
                id * dimR + clampR(refreshLeft) - 1
            }
            val score = value(0, x, s, vi, g) -
                (if (j != held) 0.4 else 0.0) +
                min(attr[j], 99.0f) * 0.001 -
                (if (frozen && id != curAttrId) 0.5 else 0.0)
            if (score > bestScore) {
                bestScore = score
                pick = j
            }
        }
        if (frozen) {
            if (pick < 0 || attrId(attr[pick], false) == curAttrId) return -1
            refresh = true
        }
        return pick
    }
}

// =========================================================================
// 5. ArmorBreakerBurst (same-tick multi-hit O(n²) DP)
// =========================================================================
class ArmorBreakerBurst {
    companion object {
        private const val MAX = 64
        private fun armorLoss(d0: Float, blocking: Boolean): Int {
            val d = if (blocking) (1.0f + d0) * 0.5f else d0
            return max(1, (d / 4.0f).toInt())
        }
        private fun isWeapon(s: ItemStack?): Boolean = EdInventory.isSword(s) || EdInventory.isAxe(s)
    }

    private val attrSlot = IntArray(MAX)
    private val bonusSlot = IntArray(MAX)
    private val amount = FloatArray(MAX)
    private val critFlag = BooleanArray(MAX)
    var spoofCrit = false
    private var size = 0

    private val path = IntArray(MAX)
    private var pathLen = 0
    private val dpArmor = IntArray(MAX)
    private val dpPrev = IntArray(MAX)

    var last = 0.0f
    var freshTick = -1000
    var target: LivingEntity? = null
    var plannedHits = 0
    var plannedArmor = 0

    fun plan(player: LocalPlayer, target: LivingEntity, crit: Boolean, fresh: Boolean, floor: Float, fixedAttr: Float = Float.NaN): Int {
        size = 0
        val inv = player.inventory.nonEquipmentItems
        val blocking = target is Player && target.isBlocking
        if (!fixedAttr.isNaN()) {
            val a = ArmorBreakerServerModel.withPotions(player, fixedAttr)
            for (b in 0 until 36) {
                if (!isWeapon(inv[b]) || seenBonus(inv, b)) continue
                val v = ArmorBreakerServerModel.predictAmount(a, crit, inv[b], target)
                if (v > floor && v > 0.0f && size < MAX) insert(-1, b, v, crit)
            }
            return solve(fresh, floor, blocking)
        }
        for (a in 0 until 36) {
            if (!isWeapon(inv[a]) || seenAttr(inv, a)) continue
            val aVal = ArmorBreakerServerModel.withPotions(player, ArmorBreakerLadder.itemAttr(inv[a]))
            for (b in 0 until 36) {
                if (!isWeapon(inv[b]) || seenBonus(inv, b)) continue
                for (c in 0..1) {
                    val wantCrit = if (spoofCrit) c == 1 else crit
                    if (!spoofCrit && c == 1) break
                    val v = ArmorBreakerServerModel.predictAmount(aVal, wantCrit, inv[b], target)
                    if (v > floor && v > 0.0f && size < MAX) insert(a, b, v, wantCrit)
                }
            }
        }
        return solve(fresh, floor, blocking)
    }

    private fun seenAttr(inv: List<ItemStack>, a: Int): Boolean {
        val v = ArmorBreakerLadder.itemAttr(inv[a])
        for (i in 0 until a) {
            if (isWeapon(inv[i]) && ArmorBreakerLadder.itemAttr(inv[i]) == v) return true
        }
        return false
    }

    private fun seenBonus(inv: List<ItemStack>, b: Int): Boolean {
        val v = EdInventory.sharpness(inv[b])
        for (i in 0 until b) {
            if (isWeapon(inv[i]) && EdInventory.sharpness(inv[i]) == v) return true
        }
        return false
    }

    private fun insert(a: Int, b: Int, v: Float, wantCrit: Boolean) {
        var i = size - 1
        while (i >= 0 && amount[i] > v) i--
        if (i >= 0 && amount[i] == v) return
        val at = i + 1
        System.arraycopy(amount, at, amount, at + 1, size - at)
        System.arraycopy(attrSlot, at, attrSlot, at + 1, size - at)
        System.arraycopy(bonusSlot, at, bonusSlot, at + 1, size - at)
        System.arraycopy(critFlag, at, critFlag, at + 1, size - at)
        critFlag[at] = wantCrit
        amount[at] = v
        attrSlot[at] = a
        bonusSlot[at] = b
        size++
    }

    private fun solve(fresh: Boolean, floor: Float, blocking: Boolean): Int {
        pathLen = 0
        if (size == 0) return 0
        var end = -1
        for (i in 0 until size) {
            dpArmor[i] = armorLoss(if (fresh) amount[i] else amount[i] - floor, blocking)
            dpPrev[i] = -1
            for (j in 0 until i) {
                val v = dpArmor[j] + armorLoss(amount[i] - amount[j], blocking)
                if (v > dpArmor[i]) {
                    dpArmor[i] = v
                    dpPrev[i] = j
                }
            }
            if (end < 0 || dpArmor[i] >= dpArmor[end]) end = i
        }
        var k = end
        while (k >= 0) {
            path[pathLen++] = k
            k = dpPrev[k]
        }
        var l = 0
        var r = pathLen - 1
        while (l < r) {
            val t = path[l]
            path[l] = path[r]
            path[r] = t
            l++
            r--
        }
        plannedHits = pathLen
        plannedArmor = dpArmor[end]
        return pathLen
    }

    fun execute(target: LivingEntity, refresh: Int) {
        val p = mc.player ?: return
        val inv = p.inventory.nonEquipmentItems
        val attrStack = arrayOfNulls<ItemStack>(pathLen)
        val bonusStack = arrayOfNulls<ItemStack>(pathLen)
        val keepAttr = BooleanArray(pathLen)
        for (k in 0 until pathLen) {
            val a = attrSlot[path[k]]
            keepAttr[k] = a < 0
            attrStack[k] = if (a < 0) null else inv[a]
            bonusStack[k] = inv[bonusSlot[path[k]]]
        }
        val posRefresh = refresh == ArmorBreakerCalib.POSITION
        for (k in 0 until pathLen) {
            val wantAttr = ArmorBreakerLadder.itemAttr(attrStack[k])
            val wantCrit = critFlag[path[k]]
            val needAttr = !keepAttr[k] && ArmorBreakerServerModel.wireAttr() != wantAttr
            val needCrit = spoofCrit && ArmorBreakerServerModel.wireCritState() != wantCrit
            if (needAttr || needCrit) {
                if (!keepAttr[k]) hold(attrStack[k])
                if (!spoofCrit || !ArmorBreakerServerModel.setCritState(wantCrit)) {
                    val pkt = if (posRefresh) {
                        ArmorBreakerServerModel.refreshPacket()
                    } else {
                        ServerboundMovePlayerPacket.StatusOnly(ArmorBreakerServerModel.lastGround(), p.horizontalCollision)
                    }
                    sendSilentlyAndTrack(pkt)
                }
            }
            hold(bonusStack[k])
            if (k < pathLen - 1) {
                sendSilentlyAndTrack(ServerboundAttackPacket(target.id))
            }
        }
        last = amount[path[pathLen - 1]]
    }

    private fun hold(stack: ItemStack?) {
        val p = mc.player ?: return
        val inv = p.inventory.nonEquipmentItems
        val cur = p.inventory.selectedSlot
        if (inv[cur] === stack) return
        for (i in 0 until 36) {
            if (inv[i] === stack) {
                val containerSlot = if (i < 9) i + 36 else i
                EdInventory.swapSlot(containerSlot, cur)
                ModuleEdArmorBreaker.markSwapped()
                return
            }
        }
    }

    fun reset() {
        last = 0.0f
        freshTick = -1000
        target = null
    }
}

// =========================================================================
// 6. ArmorBreakerCalib
// =========================================================================
class ArmorBreakerCalib {
    companion object {
        const val POSITION = 0
        const val FLYING = 1
        const val NONE = 2
        val NAMES = arrayOf("Position", "Flying", "None")
        private const val ARMS = 3
        private const val EXPLORE_CYCLES = 6
        private const val REEXPLORE_CYCLES = 120

        fun keepSum(target: LivingEntity): Double {
            var s = 0.0
            for (i in 1..4) {
                val armor = EdInventory.equipment(target, i)
                if (!armor.isEmpty && armor.isDamageableItem && EdInventory.isArmor(armor)) {
                    val l = EdInventory.unbreaking(armor)
                    s += if (l <= 0) 1.0 else 0.6 + 0.4 / (l + 1)
                }
            }
            return s
        }
    }

    private val cycles = IntArray(ARMS)
    private val actual = DoubleArray(ARMS)
    private val expected = DoubleArray(ARMS)
    private var locked = -1
    private var sinceLock = 0
    private var curArm = -1
    private var curExpected = 0.0
    private var curBase = -1
    private var curPieces = 0
    private var curStartTick = 0
    private var curTarget: LivingEntity? = null
    private var lastPieces = 0

    fun choose(manual: Int): Int {
        if (manual >= 0) return manual
        if (locked >= 0 && sinceLock < REEXPLORE_CYCLES) return locked
        if (locked >= 0) resetStats()
        var arm = 0
        for (i in 1 until ARMS) {
            if (cycles[i] < cycles[arm]) arm = i
        }
        return arm
    }

    private fun armorSum(target: LivingEntity): Int {
        var sum = 0
        var pieces = 0
        for (i in 1..4) {
            val armor = EdInventory.equipment(target, i)
            if (!armor.isEmpty && armor.isDamageableItem) {
                sum += armor.damageValue
                pieces++
            }
        }
        lastPieces = pieces
        return if (pieces == 0) -1 else sum
    }

    fun onFresh(target: LivingEntity, arm: Int, plannedPerPiece: Int, tick: Int, maxCycleTicks: Int): String? {
        var msg: String? = null
        val now = armorSum(target)
        if (curArm >= 0 && target === curTarget && now >= 0 && curBase >= 0 &&
            lastPieces == curPieces && now >= curBase && tick - curStartTick <= maxCycleTicks
        ) {
            msg = record(curArm, now - curBase, curExpected)
        }
        curArm = arm
        curTarget = target
        curBase = now
        curPieces = lastPieces
        curStartTick = tick
        curExpected = plannedPerPiece * keepSum(target)
        return msg
    }

    fun onMid(target: LivingEntity, plannedPerPiece: Int) {
        if (target === curTarget && curArm >= 0) {
            curExpected += plannedPerPiece * keepSum(target)
        }
    }

    private fun record(arm: Int, act: Int, exp: Double): String? {
        cycles[arm]++
        actual[arm] += act
        expected[arm] += exp
        if (locked >= 0) {
            sinceLock++
            return null
        }
        for (i in 0 until ARMS) {
            if (cycles[i] < EXPLORE_CYCLES) return null
        }
        var best = 0
        for (i in 1 until ARMS) {
            if (actual[i] / cycles[i] > actual[best] / cycles[best]) best = i
        }
        locked = best
        sinceLock = 0
        return summary()
    }

    fun summary(): String {
        val sb = StringBuilder("AB calib")
        for (i in 0 until ARMS) {
            val avgAct = if (cycles[i] == 0) 0.0 else actual[i] / cycles[i]
            val avgExp = if (cycles[i] == 0) 0.0 else expected[i] / cycles[i]
            sb.append(" | ${NAMES[i]} ${cycles[i]} cyc %.2f/%.2f".format(avgAct, avgExp))
        }
        if (locked >= 0) sb.append(" -> lock ${NAMES[locked]}")
        return sb.toString()
    }

    private fun resetStats() {
        Arrays.fill(cycles, 0)
        Arrays.fill(actual, 0.0)
        Arrays.fill(expected, 0.0)
        locked = -1
        sinceLock = 0
    }

    fun dropCycle() {
        curArm = -1
        curTarget = null
        curBase = -1
    }

    fun reset() {
        dropCycle()
        resetStats()
    }
}
