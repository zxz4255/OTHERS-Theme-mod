/*
 * Faithful 100% Kotlin port of EdMoonlight-NextGen AutoGapple.java.
 * Adapted to LiquidBounce Nextgen (Minecraft 26.3).
 */
package net.ccbluex.liquidbounce.features.module.modules.combat.edmoonlight

import net.ccbluex.liquidbounce.additions.realSelectedSlot
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.EventState
import net.ccbluex.liquidbounce.event.events.MovementInputEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.PlayerNetworkMovementTickEvent
import net.ccbluex.liquidbounce.event.events.PlayerUseMultiplier
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.combat.killaura.ModuleKillAura
import net.ccbluex.liquidbounce.features.module.modules.world.scaffold.ModuleScaffold
import net.ccbluex.liquidbounce.utils.client.Chronometer
import net.ccbluex.liquidbounce.utils.client.chat
import net.ccbluex.liquidbounce.utils.movement.DirectionalInput
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientboundExplodePacket
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundChatPacket
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.network.protocol.handshake.ClientIntentionPacket
import net.minecraft.network.protocol.login.ServerboundHelloPacket
import net.minecraft.network.protocol.login.ServerboundKeyPacket
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket
import net.minecraft.network.protocol.status.ServerboundStatusRequestPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 100% faithful port of EdMoonlight-NextGen's AutoGapple (Packet & Instant modes).
 */
@Suppress("TooManyFunctions", "MagicNumber")
object ModuleEdAutoGapple : ClientModule(
    "EdAutoGapple",
    ModuleCategories.COMBAT,
    aliases = listOf("MoonlightGapple", "EdGapple"),
) {
    enum class Mode(override val tag: String) : Tagged {
        PACKET("Packet"),
        INSTANT("Instant"),
    }

    private val mode by enumChoice("Mode", Mode.PACKET)
    private val delay by int("Delay", 50, 0..1000, "ms")
    private val health by float("Health", 15.0f, 0.0f..40.0f, "HP")

    // Instant mode settings
    private val includeOtherFood by boolean("Include Other Food", false)
        .visibleWhen { !isPacketMode() }
    private val minHunger by int("Min Hunger", 12, 1..20)
        .visibleWhen { !isPacketMode() && includeOtherFood }
    private val afterBlock by boolean("After Block", false)
        .visibleWhen { !isPacketMode() }
    private val noRegen by boolean("No Regeneration", false)
        .visibleWhen { !isPacketMode() }

    // Shared
    private val noAbsorption by boolean("Stop When Absorption", false)

    // Packet mode settings
    private val smartMode by boolean("Smart Mode", false)
        .visibleWhen { isPacketMode() }
    private val useCount by int("Use Count", 5, 3..10, "ticks")
        .visibleWhen { isPacketMode() && !smartMode }
    private val stopMove by boolean("Stop Move When Eating", false)
        .visibleWhen { isPacketMode() }
    val alwaysAttack by boolean("Always Attack", false)
        .visibleWhen { isPacketMode() }
    private val autoClose by boolean("Close When No Golden Apple", true)
    private val lagWhenInAir by boolean("Lag When In Air", false)
        .visibleWhen { isPacketMode() }
    private val invalidC03 by boolean("Send Invalid C03", false)
        .visibleWhen { isPacketMode() }
    val attrRefresh by boolean("ArmorBreaker Attr Refresh", false)
        .visibleWhen { isPacketMode() && alwaysAttack }
    private val attrRefreshCount by int("Attr Refresh Per Cycle", 2, 1..4)
        .visibleWhen { isPacketMode() && alwaysAttack && attrRefresh }
    private val critFreeze by boolean("Crit Freeze", true)
        .visibleWhen { isPacketMode() && alwaysAttack }
    private val critFreezeWait by int("Crit Freeze Max Wait", 10, 1..20, "ticks")
        .visibleWhen { isPacketMode() && alwaysAttack && critFreeze }
    private val aimFreeze by boolean("Aim Freeze", true)
        .visibleWhen { isPacketMode() && alwaysAttack }
    private val aimFreezeWait by int("Aim Freeze Max Wait", 4, 1..10, "ticks")
        .visibleWhen { isPacketMode() && alwaysAttack && aimFreeze }
    private val pauseOnScaffold by boolean("Pause While Bridging", true)
        .visibleWhen { isPacketMode() }
    private val showProgressBar by boolean("Progress Bar", true)
    private val debugChat by boolean("Debug", false)

    private const val CRIT_FREEZE_URGENT_HP = 8.0f
    private const val AIM_FREEZE_MARGIN = 0.15
    private const val ATTR_FREEZE_MAX_WAIT = 2
    private const val SETBACK_COOLDOWN_TICKS = 10
    private const val ATTR_REFRESH_TIMER_SAFE = 3

    // Sentinel marking tick boundary inside queue (never sent on wire)
    private val TICK_MARKER = Any()

    @Volatile var queueNextClick = false

    private val timer = Chronometer()
    @Volatile var eating = false
        private set
    private var movingPackets = 0
    private var slot = -1
    private val queue = LinkedBlockingQueue<Any>()
    private var needSkip = false
    private var velocityLifted = false
    private var skipTicks = 0
    @Volatile private var setbackPending = false
    private var setbackCooldown = 0
    private var attackedCheck = false
    private var endCheck = false
    private var eatFinishTicks = 0
    private var eatStartTime = 0L
    private var lastYaw = 0f
    private var lastPitch = 0f
    private var movedThisTick = false
    private var passMoveThisTick = false
    private var attacksAfterMove: MutableList<Packet<*>>? = null

    private var critWaitTicks = 0
    private var lastCritWait = -1
    private var aimWaitTicks = 0
    private var lastAimWait = -1
    private var attrWaitTicks = 0
    private var lastAttrWait = -1
    private var freezeWaitingFlag = false

    private var reachBuffer = 0.0
    private var reachBufferTick = -1

    private fun isPacketMode(): Boolean = mode == Mode.PACKET

    override fun onEnabled() {
        EdMoonlightBootstrap.ensureInitialized()
        queue.clear()
        endCheck = true
        slot = -1
        needSkip = false
        velocityLifted = false
        skipTicks = 0
        setbackPending = false
        setbackCooldown = 0
        movingPackets = 0
        eating = false
        eatFinishTicks = 0
        passMoveThisTick = false
        attacksAfterMove = null
        critWaitTicks = 0
        aimWaitTicks = 0
        attrWaitTicks = 0
        freezeWaitingFlag = false
        timer.reset()
    }

    override fun onDisabled() {
        eating = false
        eatFinishTicks = 0
        release(false)
    }

    fun shouldQueueWeaponSwap(): Boolean = running && eating && !alwaysAttack
    fun freezesAttr(): Boolean = running && eating && alwaysAttack
    fun freezeMoveThisTick(): Boolean = passMoveThisTick
    fun freezeWaiting(): Boolean = running && freezeWaitingFlag
    fun burstsMovePackets(): Boolean = running
    fun isEatBurstNear(ticks: Int = 4): Boolean = eating && movingPackets >= 32 - ticks
    fun isEatJustFinished(): Boolean = eatFinishTicks > 0

    fun attrRefreshMax(): Int = if (freezesAttr() && attrRefresh) attrRefreshCount else 0

    fun canRefreshAttr(): Boolean =
        attrRefreshMax() > 0 && movingPackets in 1..ATTR_REFRESH_TIMER_SAFE && queue.isNotEmpty()

    fun refreshAttr(): Boolean {
        if (!canRefreshAttr()) return false
        while (queue.isNotEmpty()) {
            val item = queue.poll() ?: break
            if (item === TICK_MARKER) continue
            val pkt = item as Packet<*>
            sendSilentlyAndTrack(pkt)
            if (pkt is ServerboundMovePlayerPacket) {
                movingPackets = max(0, movingPackets - 1)
                return true
            }
        }
        return false
    }

    fun prepareDirectAttack(target: Entity?): Boolean {
        val p = mc.player ?: return true
        val hit = !freezesAttr() || target == null || serverCanHit(target)
        if (hit) {
            if (reachBufferTick != p.tickCount) {
                reachBufferTick = p.tickCount
                reachBuffer = max(0.0, reachBuffer - 0.25)
            }
            return true
        }
        if (reachBuffer > 0.0 || serverReachDistance(target) > 3.0) {
            return false
        }
        reachBuffer = 1.0
        if (debugChat) chat("Direct attack off aim (server rotation frozen), further misses held", this)
        return true
    }

    private fun grimTargetBox(target: Entity): AABB {
        val box = target.boundingBox
        val prev = box.move(target.xo - target.x, target.yo - target.y, target.zo - target.z)
        val merged = box.minmax(prev)
        val expand = 0.0005 + if (EdProtocol.isLegacy18()) 0.1 else 0.0002
        return merged.inflate(expand, expand, expand)
    }

    private fun grimEyeHeights(): DoubleArray =
        if (EdProtocol.isModern19Plus()) doubleArrayOf(0.4, 1.27, 1.62) else doubleArrayOf(1.54, 1.62)

    private fun serverCanHit(target: Entity): Boolean {
        val rot = EdWireState.lastSentRotation() ?: return true
        return rayHits(rot, EdWireState.claimedFeet(), grimTargetBox(target), grimEyeHeights())
    }

    private fun rayHits(rot: FloatArray, feet: Vec3, box: AABB, eyes: DoubleArray): Boolean {
        val look = EdPlayerUtil.getLookVector(rot[0], rot[1])
        for (eye in eyes) {
            val eyePos = Vec3(feet.x, feet.y + eye, feet.z)
            if (box.contains(eyePos)) return true
            val end = eyePos.add(look.x * 6.0, look.y * 6.0, look.z * 6.0)
            val intercept = box.clip(eyePos, end)
            if (intercept.isPresent && eyePos.distanceTo(intercept.get()) <= 3.0) return true
        }
        return false
    }

    private fun serverReachDistance(target: Entity): Double {
        val feet = EdWireState.claimedFeet()
        val box = grimTargetBox(target)
        var best = Double.MAX_VALUE
        for (eye in grimEyeHeights()) {
            val ey = feet.y + eye
            val dx = feet.x - max(box.minX, min(feet.x, box.maxX))
            val dy = ey - max(box.minY, min(ey, box.maxY))
            val dz = feet.z - max(box.minZ, min(feet.z, box.maxZ))
            best = min(best, sqrt(dx * dx + dy * dy + dz * dz))
        }
        return best
    }

    @Suppress("unused")
    private val motionHandler = handler<PlayerNetworkMovementTickEvent> { event ->
        val p = mc.player ?: return@handler
        val gm = mc.gameMode ?: return@handler

        if (!isPacketMode()) {
            if (eating || queue.isNotEmpty()) {
                eating = false
                release(false)
            }
            if (event.state == EventState.PRE) instantTick()
            return@handler
        }

        if (event.state == EventState.POST) {
            passMoveThisTick = false
            attacksAfterMove?.let { deferred ->
                attacksAfterMove = null
                sendDeferredAttacks(deferred)
            }
            if (eating) {
                if (!movedThisTick) {
                    movingPackets++
                    queue.add(ServerboundMovePlayerPacket.StatusOnly(p.onGround(), p.horizontalCollision))
                }
                queue.add(TICK_MARKER)
            }
            return@handler
        }

        // PRE
        movedThisTick = false
        freezeWaitingFlag = false
        if (!p.isAlive) {
            eating = false
            queue.clear()
            movingPackets = 0
            endCheck = true
            return@handler
        }
        if (eatFinishTicks > 0) eatFinishTicks--
        if (setbackPending) abortForSetback()
        if (setbackCooldown > 0) {
            setbackCooldown--
            if (eating) {
                eating = false
                release(false)
            }
            return@handler
        }

        if (needSkip) {
            if (!p.onGround()) {
                velocityLifted = true
                skipTicks = 0
            } else if (velocityLifted || ++skipTicks > 5) {
                needSkip = false
                velocityLifted = false
                skipTicks = 0
            }
        }

        if (!gm.playerMode.isSurvival || !timer.hasElapsed(delay.toLong())) {
            if (eating) {
                eating = false
                release(false)
            }
            return@handler
        }

        val target = if (ModuleKillAura.running) ModuleKillAura.targetTracker.target else null
        slot = findGAppleHotbar()
        if (slot == -1 && autoClose && !hasGappleInInventory()) {
            enabled = false
            return@handler
        }

        val hp = p.health
        val wantEat = (hp < health || (eating && movingPackets > 0 && hp < p.maxHealth)) &&
            !(noAbsorption && !(eating && movingPackets > 0) && p.absorptionAmount > 0.0f)

        if (wantEat && pauseOnScaffold && ModuleScaffold.running) {
            if (eating) {
                eating = false
                release(false)
                if (debugChat) chat("Eat aborted: bridging", this)
            }
            return@handler
        }

        if (!wantEat) {
            critWaitTicks = 0
            aimWaitTicks = 0
            attrWaitTicks = 0
        }

        if (slot != -1 && wantEat && (!eating || endCheck) &&
            (waitCritFreeze(hp, target) || waitAimFreeze(hp, target) || waitAttrFreeze(hp, target))
        ) {
            if (eating) {
                eating = false
                release(false)
            }
            freezeWaitingFlag = true
            if (alwaysAttack && ModuleEdArmorBreaker.running) {
                ModuleEdArmorBreaker.beforeAttrFreeze(true)
            }
            return@handler
        }

        if (slot != -1 && wantEat) {
            if (!eating) eatStartTime = System.currentTimeMillis()
            if (!eating || endCheck) {
                lastCritWait = critWaitTicks
                critWaitTicks = 0
                lastAimWait = aimWaitTicks
                aimWaitTicks = 0
                lastAttrWait = attrWaitTicks
                attrWaitTicks = 0
            }
            eating = true
            if (movingPackets >= 32) {
                val curSlot = p.inventory.realSelectedSlot
                if (slot != curSlot) {
                    sendSilentlyAndTrack(ServerboundSetCarriedItemPacket(slot))
                }
                sendSilentlyAndTrack(EdPlayerUtil.useItemPacket(InteractionHand.MAIN_HAND))
                if (EdProtocol.isModern19Plus()) {
                    sendSilentlyAndTrack(EdPlayerUtil.useItemPacket(InteractionHand.OFF_HAND))
                }
                val deferredAttacks = release(true)
                if (slot != curSlot) {
                    sendSilentlyAndTrack(ServerboundSetCarriedItemPacket(curSlot))
                    if (freezesAttr() && ModuleEdArmorBreaker.running) {
                        ModuleEdArmorBreaker.beforeAttrFreeze(false)
                    }
                    passMoveThisTick = true
                    attacksAfterMove = deferredAttacks
                } else {
                    sendDeferredAttacks(deferredAttacks)
                }
                val held = p.mainHandItem
                if (EdInventory.isSword(held)) {
                    if (!EdProtocol.isModern19Plus()) {
                        EdPlayerUtil.sendViaC08(noEvent = true)
                    } else {
                        sendSilentlyAndTrack(EdPlayerUtil.useItemPacket(InteractionHand.MAIN_HAND))
                    }
                }
                if (debugChat) {
                    chat(
                        "Ate gapple in ${System.currentTimeMillis() - eatStartTime}ms" +
                            (if (lastCritWait > 0) " (crit wait ${lastCritWait}t)" else "") +
                            (if (lastAimWait > 0) " (aim wait ${lastAimWait}t)" else "") +
                            (if (lastAttrWait > 0) " (attr wait ${lastAttrWait}t)" else ""),
                        this,
                    )
                }
                eatStartTime = System.currentTimeMillis()
                eatFinishTicks = 3
                timer.reset()
            } else if (endCheck || shouldFlushBatch(target)) {
                if (target != null && target.hurtTime == 0) attackedCheck = true
                if (invalidC03 && !endCheck) return@handler
                endCheck = false
                if (freezesAttr() && queue.isNotEmpty() && ModuleEdArmorBreaker.running) {
                    ModuleEdArmorBreaker.beforeAttrFreeze(true)
                }
                while (queue.isNotEmpty()) {
                    val item = queue.poll() ?: break
                    if (item === TICK_MARKER) break
                    val pkt = item as Packet<*>
                    if (pkt is ServerboundMovePlayerPacket) movingPackets = max(0, movingPackets - 1)
                    sendSilentlyAndTrack(pkt)
                }
            } else {
                attackedCheck = false
            }
        } else if (eating) {
            eating = false
            release(false)
        }
    }

    private fun shouldFlushBatch(target: LivingEntity?): Boolean {
        val p = mc.player ?: return false
        return if (smartMode) {
            val targetCount = if (ModuleKillAura.running) ModuleKillAura.targetTracker.targets().count() else 0
            (targetCount <= 1 && target != null && target.hurtTime <= 1 && !attackedCheck) ||
                (targetCount > 1 && p.tickCount % 10 == 0)
        } else {
            p.tickCount % useCount == 0
        }
    }

    private fun waitCritFreeze(hp: Float, target: LivingEntity?): Boolean {
        if (!alwaysAttack || !critFreeze || target == null || hp < CRIT_FREEZE_URGENT_HP ||
            !ModuleEdArmorBreaker.running || critWaitTicks >= critFreezeWait || freezeCrit()
        ) return false
        critWaitTicks++
        return true
    }

    private fun waitAimFreeze(hp: Float, target: LivingEntity?): Boolean {
        if (!alwaysAttack || !aimFreeze || target == null || hp < CRIT_FREEZE_URGENT_HP ||
            aimWaitTicks >= aimFreezeWait || serverReachDistance(target) > 3.0 || freezeAimHits(target)
        ) return false
        aimWaitTicks++
        return true
    }

    private fun waitAttrFreeze(hp: Float, target: LivingEntity?): Boolean {
        if (!alwaysAttack || target == null || hp < CRIT_FREEZE_URGENT_HP ||
            !ModuleEdArmorBreaker.running || attrWaitTicks >= ATTR_FREEZE_MAX_WAIT ||
            ModuleEdArmorBreaker.attrFreezeReady()
        ) return false
        attrWaitTicks++
        return true
    }

    private fun freezeAimHits(target: Entity): Boolean {
        val p = mc.player ?: return true
        var rot = EdWireState.lastSentRotation()
        var feet = EdWireState.claimedFeet()
        if (eating) {
            for (item in queue) {
                if (item === TICK_MARKER) break
                val pkt = item as? ServerboundMovePlayerPacket ?: continue
                if (pkt.hasRot) rot = floatArrayOf(pkt.yRot, pkt.xRot)
                if (pkt.hasPos) feet = Vec3(pkt.x, pkt.y, pkt.z)
                break
            }
        }
        if (rot == null) return true
        val box = target.boundingBox.deflate(AIM_FREEZE_MARGIN, AIM_FREEZE_MARGIN, AIM_FREEZE_MARGIN)
        return rayHits(rot, feet, box, doubleArrayOf(p.eyeHeight.toDouble()))
    }

    private fun freezeCrit(): Boolean {
        val p = mc.player ?: return false
        if (eating) {
            for (item in queue) {
                if (item === TICK_MARKER) break
                if (item is ServerboundMovePlayerPacket) {
                    return ArmorBreakerServerModel.predictCritAfter(p, item)
                }
            }
        }
        return ArmorBreakerServerModel.predictCrit(p)
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (!isPacketMode()) return@handler
        val p = mc.player ?: return@handler
        val gm = mc.gameMode ?: return@handler
        if (!gm.playerMode.isSurvival) return@handler
        val packet = event.packet

        if (event.origin == TransferOrigin.OUTGOING) {
            if (event.isCancelled) return@handler
            if (packet is ClientIntentionPacket || packet is ServerboundHelloPacket ||
                packet is ServerboundStatusRequestPacket || packet is ServerboundPingRequestPacket ||
                packet is ServerboundKeyPacket || packet is ServerboundChatPacket
            ) return@handler

            if (eating && alwaysAttack && (
                    packet is ServerboundAttackPacket || packet is ServerboundPunchPacket ||
                        (packet is ServerboundPlayerActionPacket && packet.action == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM)
                    )
            ) return@handler

            if (eating &&
                packet !is ServerboundSetCarriedItemPacket &&
                !(packet is ServerboundContainerClickPacket && !queueNextClick) &&
                packet !is ServerboundClientCommandPacket &&
                packet !is ServerboundContainerClosePacket &&
                packet !is ServerboundChunkBatchReceivedPacket
            ) {
                if (packet is ServerboundMovePlayerPacket && passMoveThisTick) {
                    passMoveThisTick = false
                    movedThisTick = true
                    attacksAfterMove?.let { deferred ->
                        attacksAfterMove = null
                        event.cancelEvent()
                        sendSilentlyAndTrack(packet)
                        sendDeferredAttacks(deferred)
                    }
                    return@handler
                }

                if (packet is ServerboundMovePlayerPacket) {
                    movingPackets++
                    movedThisTick = true
                    if (shouldQueueWeaponSwap()) ArmorBreakerServerModel.onQueued(packet)
                    if (packet.hasRot) {
                        lastYaw = packet.yRot
                        lastPitch = packet.xRot
                    }
                } else if (invalidC03) {
                    return@handler
                }
                event.cancelEvent()
                queue.add(packet)
            }
        } else {
            if ((packet is ClientboundSetEntityMotionPacket && packet.id == p.id) ||
                (packet is ClientboundExplodePacket && packet.playerKnockback.filter { it.x != 0.0 || it.y != 0.0 || it.z != 0.0 }.isPresent)
            ) {
                needSkip = true
                velocityLifted = false
                skipTicks = 0
            } else if (packet is ClientboundPlayerPositionPacket && eating) {
                setbackPending = true
                eating = false
            }
        }
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        queue.clear()
        eating = false
        movingPackets = 0
        eatFinishTicks = 0
        endCheck = true
        needSkip = false
        attackedCheck = false
        passMoveThisTick = false
        attacksAfterMove = null
    }

    @Suppress("unused")
    private val slowDownHandler = handler<PlayerUseMultiplier> { event ->
        if (shouldSlow()) {
            event.forward = 0.0f
            event.sideways = 0.0f
        }
    }

    @Suppress("unused")
    private val inputHandler = handler<MovementInputEvent> { event ->
        val p = mc.player ?: return@handler
        if (eating && lagWhenInAir && !needSkip && !p.onGround()) {
            p.isSprinting = false
            p.setDeltaMovement(0.0, 0.0, 0.0)
        }
        if (shouldSlow() && stopMove) {
            event.directionalInput = DirectionalInput.NONE
        }
    }

    private fun abortForSetback() {
        setbackPending = false
        eating = false
        while (queue.isNotEmpty()) {
            val item = queue.poll() ?: break
            if (item === TICK_MARKER) continue
            val pkt = item as Packet<*>
            if (pkt !is ServerboundMovePlayerPacket && pkt !is ServerboundAttackPacket &&
                pkt !is ServerboundPunchPacket && pkt !is ServerboundUseItemPacket
            ) {
                sendSilentlyAndTrack(pkt)
            }
        }
        movingPackets = 0
        endCheck = true
        needSkip = false
        velocityLifted = false
        skipTicks = 0
        setbackCooldown = SETBACK_COOLDOWN_TICKS
        if (debugChat) chat("Setback while eating, eat aborted", this)
    }

    private fun release(burst: Boolean): MutableList<Packet<*>> {
        val deferred = ArrayList<Packet<*>>()
        val p = mc.player
        if (mc.connection != null) {
            var count = 0
            val airRelease = lagWhenInAir && p != null && !p.onGround()
            while (queue.isNotEmpty()) {
                val item = queue.poll() ?: break
                if (item === TICK_MARKER) continue
                val pkt = item as Packet<*>
                if (burst) {
                    if (pkt is ServerboundAttackPacket || pkt is ServerboundPunchPacket) {
                        deferred.add(pkt)
                        continue
                    }
                    if (pkt is ServerboundUseItemPacket) continue
                }
                val releaseUse = pkt is ServerboundPlayerActionPacket &&
                    pkt.action == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM
                if (!releaseUse && pkt !is ServerboundContainerClosePacket) {
                    if ((invalidC03 || airRelease) && pkt is ServerboundMovePlayerPacket && p != null) {
                        if (count == 0) {
                            sendSilentlyAndTrack(
                                ServerboundMovePlayerPacket.Rot(lastYaw, lastPitch, p.onGround(), p.horizontalCollision)
                            )
                        } else {
                            sendSilentlyAndTrack(
                                ServerboundMovePlayerPacket.StatusOnly(p.onGround(), p.horizontalCollision)
                            )
                        }
                        count++
                    } else if (!invalidC03) {
                        sendSilentlyAndTrack(pkt)
                    }
                }
            }
            endCheck = true
            movingPackets = 0
        }
        return deferred
    }

    private fun sendDeferredAttacks(deferred: List<Packet<*>>) {
        val lastAttack = LinkedHashMap<Int, ServerboundAttackPacket>()
        for (pkt in deferred) {
            if (pkt is ServerboundAttackPacket) {
                lastAttack.remove(pkt.entityId)
                lastAttack[pkt.entityId] = pkt
            }
        }
        val swingFirst = EdProtocol.isLegacy18()
        for (attack in lastAttack.values) {
            if (!EdAuraAttackGuard.allowReplay(attack)) continue
            if (swingFirst) {
                sendSilentlyAndTrack(ServerboundPunchPacket.INSTANCE)
                sendSilentlyAndTrack(attack)
            } else {
                sendSilentlyAndTrack(attack)
                sendSilentlyAndTrack(ServerboundPunchPacket.INSTANCE)
            }
        }
    }

    private fun shouldSlow(): Boolean {
        val p = mc.player ?: return false
        val gm = mc.gameMode ?: return false
        if (!isPacketMode() || findGAppleHotbar() == -1) return false
        if (eating) return true
        return setbackCooldown <= 0 && gm.playerMode.isSurvival &&
            timer.hasElapsed(delay.toLong()) && p.health < health
    }

    private fun findGAppleHotbar(): Int {
        val p = mc.player ?: return -1
        for (i in 0 until 9) {
            if (EdInventory.isGoldenApple(p.inventory.getItem(i))) return i
        }
        return -1
    }

    private fun hasGappleInInventory(): Boolean {
        val p = mc.player ?: return false
        for (i in 0 until 36) {
            if (EdInventory.isGoldenApple(p.inventory.getItem(i))) return true
        }
        return false
    }

    @Suppress("unused")
    private val renderHandler = handler<OverlayRenderEvent> { event ->
        if (!showProgressBar || !isPacketMode() || !eating) return@handler
        val ctx = event.context
        val width = 140
        val x = ctx.guiWidth() / 2 - width / 2
        val y = ctx.guiHeight() / 2 + 48
        val clamped = min(32, movingPackets)
        val progress = (clamped / 32.0f).coerceIn(0f, 1f)
        val filled = (width * progress).toInt()
        ctx.fill(x - 2, y - 2, x + width + 2, y + 9, 0x80000000.toInt())
        ctx.fill(x, y, x + width, y + 7, 0x90141820.toInt())
        if (filled > 0) ctx.fill(x, y, x + filled, y + 7, 0xFFFFB830.toInt())
        ctx.text(mc.font, "$clamped/32", x + width + 5, y, -1, false)
    }

    private fun blockedByEffects(): Boolean {
        val p = mc.player ?: return false
        return (noRegen && p.hasEffect(MobEffects.REGENERATION)) ||
            (noAbsorption && p.absorptionAmount > 0.0f)
    }

    private fun instantTick() {
        val p = mc.player ?: return
        val gm = mc.gameMode ?: return
        if (!p.isAlive || !gm.playerMode.isSurvival || !timer.hasElapsed(delay.toLong())) return
        val gapple = findGAppleHotbar()
        if (gapple == -1 && autoClose && !hasGappleInInventory()) {
            enabled = false
            return
        }
        if (gapple != -1 && p.health < health && !blockedByEffects()) {
            instantUse(gapple, "gapple")
            timer.reset()
            return
        }
        if (includeOtherFood && p.foodData.foodLevel < minHunger) {
            val food = findOtherFoodHotbar()
            if (food != -1) {
                instantUse(food, "food")
                timer.reset()
            }
        }
    }

    private fun findOtherFoodHotbar(): Int {
        val p = mc.player ?: return -1
        var best = -1
        var bestSat = -1.0f
        for (i in 0 until 9) {
            val stack = p.inventory.getItem(i)
            if (stack.isEmpty || EdInventory.isGoldenApple(stack)) continue
            val food = stack.get(DataComponents.FOOD) ?: continue
            if (food.saturation > bestSat) {
                bestSat = food.saturation
                best = i
            }
        }
        return best
    }

    private fun instantUse(gappleSlot: Int, what: String) {
        val p = mc.player ?: return
        val current = p.inventory.realSelectedSlot
        if (gappleSlot != current) {
            sendSilentlyAndTrack(ServerboundSetCarriedItemPacket(gappleSlot))
        }
        sendSilentlyAndTrack(EdPlayerUtil.useItemPacket(InteractionHand.MAIN_HAND))
        if (EdProtocol.isModern19Plus()) {
            sendSilentlyAndTrack(EdPlayerUtil.useItemPacket(InteractionHand.OFF_HAND))
        }
        val onGround = p.onGround()
        val collision = p.horizontalCollision
        repeat(32) {
            sendSilentlyAndTrack(ServerboundMovePlayerPacket.StatusOnly(onGround, collision))
        }
        if (gappleSlot != current) {
            sendSilentlyAndTrack(ServerboundSetCarriedItemPacket(current))
        }
        sendSilentlyAndTrack(ServerboundMovePlayerPacket.StatusOnly(onGround, collision))
        val held = p.mainHandItem
        if (afterBlock && EdInventory.isSword(held)) {
            if (!EdProtocol.isModern19Plus()) {
                EdPlayerUtil.sendViaC08(noEvent = true)
            } else {
                sendSilentlyAndTrack(EdPlayerUtil.useItemPacket(InteractionHand.MAIN_HAND))
            }
        }
        if (debugChat) chat("[Instant] ate $what from slot $gappleSlot, hp=${p.health}, food=${p.foodData.foodLevel}", this)
    }
}
