/*
 * Faithful 100% Kotlin port of EdMoonlight-NextGen NewArmorBreaker.java.
 * Adapted to LiquidBounce Nextgen (Minecraft 26.3).
 */
package net.ccbluex.liquidbounce.features.module.modules.combat.edmoonlight

import net.ccbluex.liquidbounce.additions.realSelectedSlot
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.EventState
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.PlayerNetworkMovementTickEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.world.scaffold.ModuleScaffold
import net.ccbluex.liquidbounce.utils.client.chat
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ClientboundAnimatePacket
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 100% faithful port of EdMoonlight-NextGen's NewArmorBreaker (ArmorBreaker).
 */
@Suppress("TooManyFunctions", "MagicNumber", "LargeClass")
object ModuleEdArmorBreaker : ClientModule(
    "EdArmorBreaker",
    ModuleCategories.COMBAT,
    aliases = listOf("ArmorBreaker", "NewArmorBreaker", "MoonlightArmorBreaker"),
) {
    enum class SwitchMode(override val tag: String) : Tagged { SWITCH("Switch"), SPOOF("Spoof") }
    enum class TimingMode(override val tag: String) : Tagged { CLASSIC("Classic"), LAG_GUARD("Lag Guard"), AUTO("Auto") }
    enum class BurstRefresh(override val tag: String) : Tagged {
        AUTO("Auto"), POSITION("Position"), FLYING("Flying"), NONE("None"),
    }

    // ---- General ----
    private val switchMode by enumChoice("Switch Mode", SwitchMode.SWITCH)
    private val keepEqualScoreWeapons by boolean("Keep Equal Score Weapons", false)
    private val noGapple by boolean("No Auto Gapple", true)
    private val onlySwordWhenGapple by boolean("Only Sword When Gapple", false)
        .visibleWhen { noGapple }
    private val forceBlock by boolean("Switch Force Block", false)

    // ---- Targeting ----
    private val includeAxe by boolean("Include Axe", false)
    private val onlyDiamondAxe by boolean("Only Diamond Axe", false)
        .visibleWhen { includeAxe }
    private val blinkSwitchAxe by boolean("Blink Switch Axe", false)
        .visibleWhen { includeAxe }
    private val minSharpness by int("Min Sharpness", 5, 0..10)
        .visibleWhen { includeAxe }
    private val maxAxeHoldTicks by int("Max Axe Hold Ticks", 0, 0..20, "ticks")

    // ---- Timing ----
    private val smartRung by boolean("Smart Rung", true)
    private val preSwitch by boolean("Pre Switch", false)
    private val timingMode by enumChoice("Timing Mode", TimingMode.AUTO)
        .visibleWhen { !preSwitch }
    private val maxLadderSize by int("Max Ladder Size", 0, 0..9)
    private val autoLadderSize by boolean("Auto Ladder Size", true)
        .visibleWhen { maxLadderSize <= 0 }
    private val earlySwitchTick by int("Early Switch Tick", 1, 0..9)
        .visibleWhen { !includeAxe || smartRung }

    // ---- Checks ----
    private val burst by boolean("Burst", false)
    private val tickHit by boolean("Tick Hit", false)
    private val tickPlanner by boolean("Tick Hit Planner", true)
        .visibleWhen { tickHit }
    private val serverHitGap by int("Server Hit Gap", 1, 1..3)
        .visibleWhen { tickHit && tickPlanner }
    private val edgeRisk by int("Edge Risk", 15, 0..50, "%")
        .visibleWhen { tickHit && tickPlanner }
    private val critForecast by boolean("Crit Forecast", true)
        .visibleWhen { tickHit && tickPlanner }
    private val alignCrits by boolean("Align Crits", true)
        .visibleWhen { tickHit && tickPlanner && critForecast }
    private val knockbackForecast by boolean("Knockback Forecast", true)
        .visibleWhen { tickHit && tickPlanner && critForecast }
    private val climbNoKb by boolean("No Climb Knockback", true)
        .visibleWhen { tickHit }
    private val burstInterval by int("Burst Interval", 10, 10..13, "ticks")
        .visibleWhen { burst || tickHit }
    private val burstRefresh by enumChoice("Burst Refresh", BurstRefresh.AUTO)
        .visibleWhen { burst }
    private val debugChat by boolean("Debug", false)

    private const val LAG_GUARD_TICKS = 8
    private const val SPOOF_KEEP_TICKS = 10
    private const val PRE_IDLE_TICKS = 20

    private val planner = ArmorBreakerPlanner()
    private val burster = ArmorBreakerBurst()
    private val calib = ArmorBreakerCalib()
    private val ladder = ArmorBreakerLadder()
    private val protectionLadder = ArmorBreakerLadder()
    private val swordLadder = ArmorBreakerLadder()

    private var hurtTime = 0
    private var selectCount = 0
    private var spoofTicks = 0
    private var preTick = 0
    private var preFreshTick = 0
    private var preRung = 0
    private var preLastAttackTick = 0
    private var preTarget: Entity? = null
    private var axeSince = -1
    private var axeHoldLock = false
    private var lastAttackTick = -1000
    private var lastAttackGap = 1000
    private var ownBlink = false
    private var classicFreshTick = -1000
    private var classicTarget: Entity? = null
    private var gapEma = 0.0f
    private var autoStage = 0
    private var lastTarget: Entity? = null
    private var smartLast = 0.0f
    private var smartTarget: Entity? = null
    private var dbgPredicted = 0.0f
    private var dbgCrit = false
    private var dbgAction = ""
    private var dbgReason: String? = null

    private var burstWarned = false
    private var burstArm = ArmorBreakerCalib.POSITION
    private var burstConfirmed = false
    private var lastTargetHurt = 0
    private var verifyBase = -1
    private var verifyPlanned = 0
    private var verifyTick = 0

    private var thTarget: LivingEntity? = null
    private var thFreshTick = -1000
    private var thLast = 0.0f
    private var thSelfAttack = false
    private var thConfirmed = false
    private var thLastHurt = 0
    private var thAcceptTick = -1000
    private var thClimbHit = false
    private var kbStopped = false
    private var planSkip = false
    private var refreshUsed = 0
    private var refreshCycle = Int.MIN_VALUE
    private val thSaved = HashMap<Int, FloatArray>()
    private val thHitTicks = IntArray(16) { -1000 }
    private val thHitVals = FloatArray(16)
    private var thHitIdx = 0

    private var dbgCritPred = 0
    @Volatile private var dbgCritServer = 0
    @Volatile private var dbgCritTargetId = -1
    private var dbgCritTick = 0
    private var dbgBlockFix = 0
    private var dbgTarget: LivingEntity? = null
    private var dbgBaseDamage = -1
    private var dbgPieces = 0
    private var dbgStartTick = 0
    private var dbgAttacks = 0

    @Volatile private var swappedSlot = -1
    @Volatile private var swappedItem: Item? = null
    @Volatile private var lastSwapTime = 0L

    fun lastSwapTime(): Long = lastSwapTime

    fun markSwapped() {
        val p = mc.player ?: return
        lastSwapTime = System.currentTimeMillis()
        val held = p.mainHandItem
        swappedSlot = if (!held.isEmpty) p.inventory.realSelectedSlot else -1
        swappedItem = if (!held.isEmpty) held.item else null
    }

    private fun holdingSwapped(): Boolean {
        val p = mc.player ?: return false
        val held = p.mainHandItem
        return !held.isEmpty && swappedSlot == p.inventory.realSelectedSlot && held.item === swappedItem
    }

    override fun onEnabled() {
        EdMoonlightBootstrap.ensureInitialized()
        resetCombatState(false)
    }

    override fun onDisabled() {
        resetCombatState(true)
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        resetCombatState(false)
        ArmorBreakerServerModel.reset()
    }

    private fun resetCombatState(restoreSprint: Boolean) {
        hurtTime = 0
        selectCount = 0
        classicTarget = null
        classicFreshTick = -1000
        gapEma = 0.0f
        dbgTarget = null
        lastTarget = null
        preTarget = null
        axeSince = -1
        axeHoldLock = false
        ownBlink = false
        spoofTicks = 0
        smartTarget = null
        smartLast = 0.0f
        burster.reset()
        calib.reset()
        burstConfirmed = false
        lastTargetHurt = 0
        burstWarned = false
        if (restoreSprint && mc.player != null) climbKbRestore()
        kbStopped = false
        thReset()
        swappedSlot = -1
        swappedItem = null
        EdSpoofSlot.clearVisualOverride()
    }

    private fun thReset() {
        thTarget = null
        thFreshTick = -1000
        thLast = 0.0f
        thConfirmed = false
        thLastHurt = 0
        thAcceptTick = -1000
        thSaved.clear()
        thHitTicks.fill(-1000)
        ArmorBreakerServerModel.resetKnockback()
    }

    private fun swapClick(containerSlot: Int) {
        val p = mc.player ?: return
        ModuleEdAutoGapple.queueNextClick = ModuleEdAutoGapple.shouldQueueWeaponSwap()
        try {
            EdInventory.swapSlot(containerSlot, p.inventory.realSelectedSlot)
        } finally {
            ModuleEdAutoGapple.queueNextClick = false
        }
        markSwapped()
        ArmorBreakerServerModel.blockOwed = true
    }

    private fun rotateClick(ladderSlot: Int) {
        val p = mc.player ?: return
        if (p.inventory.getItem(ladderSlot) === p.mainHandItem) return
        swapClick(toContainerSlot(ladderSlot))
    }

    private fun toContainerSlot(slot: Int): Int = when {
        slot >= 36 -> 8 - (slot - 36)
        slot < 9 -> slot + 36
        else -> slot
    }

    private fun isLadderWeapon(stack: ItemStack?, swordOnly: Boolean): Boolean =
        ArmorBreakerLadder.isCandidate(stack, includeAxe && !swordOnly, onlyDiamondAxe, minSharpness.toFloat())

    private fun firstNonAxe(l: ArmorBreakerLadder): Int {
        val p = mc.player ?: return -1
        for (k in 0 until l.size) {
            if (!EdInventory.isAxe(p.inventory.getItem(l.slots[k]))) return k
        }
        return -1
    }

    private fun flushOwnBlink() {
        if ((ownBlink && EdBlink.blinking) || (EdBlink.dispatchFlag && EdBlink.packets.isNotEmpty())) {
            EdBlink.blinking = false
            EdBlink.flush()
        }
        ownBlink = false
    }

    private fun gappleSwordOnly(): Boolean = noGapple && onlySwordWhenGapple && ModuleEdAutoGapple.running
    private fun usePre(): Boolean = preSwitch || (timingMode == TimingMode.AUTO && autoStage == 2)
    private fun useLagGuard(): Boolean = !preSwitch && (timingMode == TimingMode.LAG_GUARD || (timingMode == TimingMode.AUTO && autoStage == 1))
    private fun useTickHit(): Boolean = tickHit && !burst
    private fun attrFrozen(): Boolean = ModuleEdAutoGapple.freezesAttr()

    private fun manualArm(): Int = when (burstRefresh) {
        BurstRefresh.POSITION -> ArmorBreakerCalib.POSITION
        BurstRefresh.FLYING -> ArmorBreakerCalib.FLYING
        BurstRefresh.NONE -> ArmorBreakerCalib.NONE
        BurstRefresh.AUTO -> -1
    }

    private fun tickHitReady(kaHit: Boolean = false): Boolean {
        val p = mc.player ?: return false
        val eating = ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating
        if (p.containerMenu !== p.inventoryMenu || EdBlink.blinking ||
            (eating && !attrFrozen() && !(kaHit && ModuleEdAutoGapple.shouldQueueWeaponSwap())) ||
            ModuleScaffold.running
        ) return false
        val held = p.mainHandItem
        return held.isEmpty || isLadderWeapon(held, gappleSwordOnly())
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        val p = mc.player ?: return@handler
        if (thSelfAttack) return@handler
        val targetEntity = event.entity
        lastAttackGap = preTick - lastAttackTick
        lastAttackTick = preTick
        lastTarget = targetEntity
        if (lastAttackGap in 1..PRE_IDLE_TICKS) {
            gapEma = if (gapEma <= 0.0f) lastAttackGap.toFloat() else gapEma * 0.8f + lastAttackGap * 0.2f
        }
        updateAutoStage()

        if (burst && targetEntity is LivingEntity && tryBurst(targetEntity)) return@handler

        if (useTickHit() && targetEntity is LivingEntity && tickHitReady(true)) {
            planSkip = false
            tickHitDecide(targetEntity, false)
            if (planSkip) {
                event.cancelEvent()
                planSkip = false
            } else {
                climbKbStop()
            }
            return@handler
        }

        if (targetEntity is LivingEntity) {
            hurtTime = if (targetEntity.hurtTime != 0) 10 - targetEntity.hurtTime else 0
        }

        val swordOnly = gappleSwordOnly()
        val pre = usePre() && !swordOnly
        val smart = !pre && smartRung
        if (smart && lastAttackGap == 0 && targetEntity === smartTarget) {
            // same tick second hit
        } else if (!pre && useLagGuard()) {
            val sinceFresh = preTick - classicFreshTick
            if (targetEntity !== classicTarget || sinceFresh >= 10 || (selectCount > hurtTime && sinceFresh >= LAG_GUARD_TICKS)) {
                selectCount = 0
            }
            classicTarget = targetEntity
        } else if (selectCount > hurtTime) {
            selectCount = 0
        }
        if (selectCount == 0) classicFreshTick = preTick

        if (pre) {
            onPreSwitchAttack(targetEntity)
            if (debugChat) debugAttack(targetEntity, "Pre", preRung)
            return@handler
        }

        axeHoldLock = false
        val held = p.mainHandItem
        val canBlink = blinkSwitchAxe && !ModuleEdAutoGapple.burstsMovePackets() && p.hurtTime != 9
        val l = buildSwordArr()
        if (swordOnly) l.removeAxes(p.inventory)
        if (l.size == 0) {
            debugReason("no weapon in inventory")
            return@handler
        } else if (l.size == 1) {
            debugReason("only 1 distinct weapon")
        } else {
            dbgReason = null
        }

        val heldAxeExcluded = swordOnly && EdInventory.isAxe(held)
        if (held.isEmpty || isLadderWeapon(held, swordOnly) || heldAxeExcluded) {
            spoofTicks = SPOOF_KEEP_TICKS
            if (canBlink && EdBlink.blinking) {
                EdBlink.dispatch()
                EdBlink.blinking = false
                ownBlink = false
            }
            if (smart) {
                smartRotate(l, targetEntity, canBlink)
            } else if (selectCount < l.size) {
                if (canBlink && selectCount == l.size - 1 && EdInventory.isAxe(p.inventory.getItem(l.slots[l.size - 1]))) {
                    EdBlink.blinking = true
                    ownBlink = true
                }
                rotateClick(l.slots[selectCount])
                selectCount++
            } else if (includeAxe || hurtTime > 9.0f - earlySwitchTick) {
                rotateClick(l.slots[0])
            }
            afterSwap(p.mainHandItem !== held, true)
        }
        if (debugChat) debugAttack(targetEntity, (if (useLagGuard()) "LagGuard" else "Classic") + if (smart) "+Smart" else "", selectCount)
    }

    @Suppress("unused")
    private val motionHandler = handler<PlayerNetworkMovementTickEvent> { event ->
        if (event.state != EventState.PRE) return@handler
        val p = mc.player ?: return@handler

        if (burst != burstWarned) {
            burstWarned = burst
            if (burstWarned) {
                chat("§cEdArmorBreaker Burst mode cannot work with GrimAC. Vanilla / no-AC servers only.", this)
            }
        }
        if (spoofTicks > 0) spoofTicks--
        ArmorBreakerServerModel.trackKnockback(p)
        ArmorBreakerServerModel.kbBack = max(1, min(3, (max(0, EdPlayerUtil.pingMs()) / 100.0f).roundToInt()))

        val kaCombat = ModuleEdKillAura.running && ModuleEdKillAura.target != null
        val inWindow = spoofTicks > 0 || kaCombat
        val best = bestSwordStack()
        val heldNow = p.mainHandItem
        val needsSpoof = holdingSwapped() && best != null && heldNow !== best
        if (switchMode == SwitchMode.SPOOF && inWindow && needsSpoof) {
            EdSpoofSlot.setVisualOverride(best)
        } else {
            EdSpoofSlot.clearVisualOverride()
        }
        if (!inWindow) {
            swappedSlot = -1
            swappedItem = null
        }
        if (EdInventory.isAxe(heldNow) && gappleSwordOnly() && ModuleEdAutoGapple.eating) {
            switchToBestSword()
        }

        // PRE motion logic
        climbKbRestore()
        if (usePre() && !useTickHit()) preSwitchTick()
        if (useTickHit()) tickHitTick()
        smartAxeBack()
        limitAxeHold()
        if (burst) burstTick()
        settleBlock()
        if (useTickHit()) debugCritTick()
        if (preTick - lastAttackTick > PRE_IDLE_TICKS) {
            lastTarget = null
            classicTarget = null
        }
        preTick++
        ArmorBreakerServerModel.wireTick = preTick
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (event.origin != TransferOrigin.INCOMING) return@handler
        val p = mc.player ?: return@handler
        when (val pkt = event.packet) {
            is ClientboundDamageEventPacket if pkt.entityId == p.id -> ArmorBreakerServerModel.onSelfHurtPacket()
            is ClientboundSetEntityMotionPacket if pkt.id == p.id -> ArmorBreakerServerModel.onSelfVelocity()
            is ClientboundAnimatePacket if debugChat && pkt.action == ClientboundAnimatePacket.CRITICAL_HIT && pkt.id == dbgCritTargetId -> dbgCritServer++
        }
    }

    private fun smartRotate(l: ArmorBreakerLadder, target: Entity, canBlink: Boolean) {
        val p = mc.player ?: return
        if (target !== smartTarget) {
            smartTarget = target
            selectCount = 0
        }
        val living = target as? LivingEntity
        val crit = ArmorBreakerServerModel.predictCrit(p)
        val attr = ArmorBreakerServerModel.serverAttr(p)
        val fresh = selectCount == 0
        val frozen = ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating && !ModuleEdAutoGapple.shouldQueueWeaponSwap()
        var pick = if (frozen && fresh) {
            froquietFreshPick(l, attr, crit, living)
        } else {
            smartPick(l, attr, crit, living, if (fresh) Float.NEGATIVE_INFINITY else smartLast)
        }
        if (pick >= 0) {
            smartLast = dbgPredicted
            selectCount++
            dbgAction = if (fresh) "fresh" else "climb"
        } else if (hurtTime > 9.0f - earlySwitchTick) {
            pick = smartPick(l, attr, crit, living, Float.NEGATIVE_INFINITY)
            dbgAction = "wrap"
        } else {
            pick = lowestSwordAttr(l)
            val held = p.mainHandItem
            if (pick >= 0 && !EdInventory.isAxe(held) &&
                (frozen || ArmorBreakerLadder.itemAttr(p.inventory.getItem(l.slots[pick])) == ArmorBreakerLadder.itemAttr(held))
            ) {
                pick = -1
            }
            dbgAction = "park"
        }
        dbgCrit = crit
        if (pick < 0) return
        val slot = l.slots[pick]
        if (canBlink && EdInventory.isAxe(p.inventory.getItem(slot)) && dbgAction != "park") {
            EdBlink.blinking = true
            ownBlink = true
        }
        rotateClick(slot)
    }

    private fun tryBurst(target: LivingEntity): Boolean {
        val p = mc.player ?: return false
        if (p.containerMenu !== p.inventoryMenu || EdBlink.blinking ||
            (ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating) ||
            (p.isUsingItem && !EdInventory.isSword(p.mainHandItem))
        ) return false
        val held = p.mainHandItem
        if (!held.isEmpty && !EdInventory.isSword(held) && !EdInventory.isAxe(held)) return false
        if (target !== burster.target) {
            burster.reset()
            burster.target = target
            calib.dropCycle()
        }
        val fresh = preTick - burster.freshTick >= burstInterval
        if (fresh) burstArm = calib.choose(manualArm())
        val crit = ArmorBreakerServerModel.predictCrit(p)
        burster.spoofCrit = !p.onClimbable() && !p.isInWater && !p.hasEffect(net.minecraft.world.effect.MobEffects.BLINDNESS) && p.vehicle == null
        var fixedAttr = Float.NaN
        if (burstArm == ArmorBreakerCalib.NONE) {
            fixedAttr = ArmorBreakerServerModel.wireAttr()
            if (fixedAttr.isNaN()) fixedAttr = ArmorBreakerLadder.itemAttr(held)
        }
        val hits = burster.plan(p, target, crit, fresh, if (fresh) 0.0f else burster.last, fixedAttr)
        if (hits > 0) {
            burster.execute(target, burstArm)
            if (fresh) {
                if (debugChat) {
                    verifyPlanned = burster.plannedArmor
                    verifyBase = armorDamage(target)
                    verifyTick = preTick
                }
                calib.onFresh(target, burstArm, burster.plannedArmor, preTick, burstInterval + 8)?.let {
                    if (debugChat) chat(it, this)
                }
                burster.freshTick = preTick
                burstConfirmed = false
            } else {
                calib.onMid(target, burster.plannedArmor)
            }
            spoofTicks = SPOOF_KEEP_TICKS
            afterSwap(p.mainHandItem !== held, true)
        }
        if (debugChat) {
            chat("AB burst t=$preTick ${if (fresh) "fresh" else "mid"} ${ArmorBreakerCalib.NAMES[burstArm]} hits=$hits armor=${if (hits > 0) burster.plannedArmor else 0}", this)
        }
        return true
    }

    fun beforeAttrFreeze(reblock: Boolean) {
        val p = mc.player ?: return
        if (p.containerMenu !== p.inventoryMenu) return
        val inCombat = thTarget != null || preTick - lastAttackTick <= PRE_IDLE_TICKS ||
            (ModuleEdKillAura.running && ModuleEdKillAura.target != null)
        if (!inCombat && !holdingSwapped()) return
        val held = p.mainHandItem
        if (!held.isEmpty && !isLadderWeapon(held, false)) return
        val best = bestFreezeSword()
        if (best < 0) return
        val bestAttr = ArmorBreakerLadder.itemAttr(p.inventory.getItem(best))
        if (!EdInventory.isAxe(held) && bestAttr == ArmorBreakerLadder.itemAttr(held)) return
        rotateClick(best)
        if (p.mainHandItem !== held) {
            spoofTicks = SPOOF_KEEP_TICKS
            if (reblock) afterSwap(true, false)
        }
    }

    fun attrFreezeReady(): Boolean {
        val p = mc.player ?: return true
        if (p.containerMenu !== p.inventoryMenu) return true
        val wire = ArmorBreakerServerModel.wireAttr()
        val best = bestFreezeSword()
        return wire.isNaN() || best < 0 || wire >= ArmorBreakerLadder.itemAttr(p.inventory.getItem(best))
    }

    private fun bestFreezeSword(): Int {
        val p = mc.player ?: return -1
        val l = buildSwordArr()
        var best = -1
        var bestAttr = 0.0f
        for (k in 0 until l.size) {
            val s = p.inventory.getItem(l.slots[k])
            if (s.isEmpty || EdInventory.isAxe(s)) continue
            val a = ArmorBreakerLadder.itemAttr(s)
            if (best < 0 || a > bestAttr) {
                best = l.slots[k]
                bestAttr = a
            }
        }
        return best
    }

    private fun thRecordHit(amount: Float, tick: Int = preTick) {
        thHitTicks[thHitIdx] = tick
        thHitVals[thHitIdx] = amount
        thHitIdx = (thHitIdx + 1) % thHitTicks.size
    }

    private fun thResync() {
        var cause = preTick - 1 - max(0, EdPlayerUtil.pingMs()) / 50
        var any = false
        var latestBefore = Int.MIN_VALUE
        for (k in thHitTicks.indices) {
            val t = thHitTicks[k]
            if (t in cause..preTick) any = true
            else if (t < cause && t >= cause - 3 && t > latestBefore) latestBefore = t
        }
        if (!any && latestBefore != Int.MIN_VALUE) cause = latestBefore
        var last = 0.0f
        for (k in thHitTicks.indices) {
            if (thHitTicks[k] >= cause && thHitVals[k] > last) last = thHitVals[k]
        }
        if (debugChat) chat("AB resync t=$preTick fresh $thFreshTick -> $cause last %.2f -> %.2f".format(thLast, last), this)
        thFreshTick = cause
        thLast = last
        thAcceptTick = preTick
    }

    private fun thSwitchTarget(target: LivingEntity) {
        thTarget?.let { old ->
            thSaved[old.id] = floatArrayOf(thFreshTick.toFloat(), thLast, if (thConfirmed) 1.0f else 0.0f, preTick.toFloat())
        }
        thSaved.values.removeIf { preTick - it[3].toInt() > PRE_IDLE_TICKS }
        val s = thSaved.remove(target.id)
        thTarget = target
        thLastHurt = target.hurtTime
        thHitTicks.fill(-1000)
        if (s != null) {
            thFreshTick = s[0].toInt()
            thLast = s[1]
            thConfirmed = s[2] > 0.0f
        } else if (target.hurtTime > 0) {
            thFreshTick = preTick - (10 - target.hurtTime) - max(0, EdPlayerUtil.pingMs()) / 50
            thLast = Float.MAX_VALUE
            thConfirmed = true
        } else {
            thFreshTick = -1000
            thLast = 0.0f
            thConfirmed = false
        }
    }

    private fun thSyncWireHits() {
        val gap = if (tickPlanner) serverHitGap else 1
        while (true) {
            val hit = ArmorBreakerServerModel.wireHits.poll() ?: break
            val t = thTarget ?: continue
            if (hit[0].toInt() != t.id) continue
            if (hit.size > 2 && hit[2] > 0.0f) continue
            val ht = if (hit.size > 3) min(hit[3].toInt(), preTick) else preTick
            thRecordHit(hit[1], ht)
            if (gap > 1 && ht - thAcceptTick < gap) continue
            if (ht - thFreshTick >= burstInterval) {
                thFreshTick = ht
                thLast = hit[1]
                thConfirmed = false
                thAcceptTick = ht
            } else if (hit[1] > thLast) {
                thLast = hit[1]
                thAcceptTick = ht
            }
        }
    }

    private fun tickHitDecide(target: LivingEntity, self: Boolean): Boolean {
        val p = mc.player ?: return false
        thClimbHit = false
        if (target !== thTarget) thSwitchTarget(target)
        thSyncWireHits()
        dbgCritTargetId = target.id
        val l = buildSwordArr()
        if (gappleSwordOnly()) l.removeAxes(p.inventory)
        if (l.size == 0) return false
        if (tickPlanner) return planDecide(l, target, self)

        val fresh = preTick - thFreshTick >= burstInterval
        val crit = ArmorBreakerServerModel.predictCrit(p)
        val nextCrit = ArmorBreakerServerModel.predictNextCrit(p, self)
        val attr = ArmorBreakerServerModel.serverAttr(p)
        val pick = thPick(l, attr, crit, nextCrit, target, if (fresh) Float.NEGATIVE_INFINITY else thLast)
        val before = p.mainHandItem
        if (pick >= 0) {
            rotateClick(l.slots[pick])
            if (!validatePlannedAttack(target, before)) return false
            thRecordHit(dbgPredicted)
            thClimbHit = !fresh
            thLast = dbgPredicted
            if (crit) dbgCritPred++
            if (fresh) {
                thFreshTick = preTick
                thConfirmed = false
            }
        } else if (self) {
            tickHitStage(l, target, nextCrit)
            if (p.mainHandItem !== before) {
                spoofTicks = SPOOF_KEEP_TICKS
                afterSwap(true, true)
            }
            return false
        } else {
            tickHitStage(l, target, nextCrit)
            if (!validatePlannedAttack(target, before)) return false
            val amt = ArmorBreakerServerModel.predictAmount(attr, crit, p.mainHandItem, target)
            thRecordHit(amt)
            if (amt > thLast) {
                thLast = amt
                if (crit) dbgCritPred++
            }
        }
        spoofTicks = SPOOF_KEEP_TICKS
        afterSwap(p.mainHandItem !== before, true)
        if (!self || pick >= 0) ArmorBreakerServerModel.nextOwn = true
        return pick >= 0
    }

    private fun loadPlanner(
        l: ArmorBreakerLadder,
        target: LivingEntity,
        attr: Float,
        critNow: Boolean,
        critNext: Boolean,
        moved: Boolean,
        staged: Boolean = false,
    ) {
        val p = mc.player ?: return
        planner.clear()
        for (k in 0 until l.size) {
            val s = p.inventory.getItem(l.slots[k])
            planner.add(
                ArmorBreakerServerModel.withPotions(p, ArmorBreakerLadder.itemAttr(s)),
                ArmorBreakerServerModel.predictAmount(0.0f, false, s, target),
                !EdInventory.isAxe(s),
            )
        }
        planner.interval = burstInterval
        planner.hitGap = if (tickPlanner) serverHitGap else 1
        planner.edgeRisk = edgeRisk / 100.0
        planner.critNow = critNow
        planner.critNext = critNext
        val frozen = attrFrozen()
        if (frozen) {
            val c = ArmorBreakerServerModel.predictCrit(p)
            for (k in 0 until planner.horizon) planner.critPlan[k] = c
            planner.critPlanLen = planner.horizon
        } else {
            planner.critPlanLen = if (critForecast) {
                ArmorBreakerServerModel.forecastCrit(p, moved, critNow, planner.critPlan, planner.horizon, knockbackForecast, if (staged) 1 else 0)
            } else 0
        }
        planner.allowSkip = !frozen && critForecast && alignCrits
        planner.frozen = frozen
        planner.refreshMax = if (frozen && ModuleEdAutoGapple.running && ModuleEdAutoGapple.canRefreshAttr()) {
            ModuleEdAutoGapple.attrRefreshMax()
        } else 0
        if (refreshCycle != thFreshTick) {
            refreshCycle = thFreshTick
            refreshUsed = 0
        }
        planner.refreshLeft = if (planner.refreshMax > 0 && ModuleEdAutoGapple.canRefreshAttr()) {
            max(0, planner.refreshMax - refreshUsed)
        } else 0
        planner.blocking = target is Player && target.isBlocking
        planner.prepare(attr, thLast)
    }

    private fun ladderIndexOfHeld(l: ArmorBreakerLadder): Int {
        val p = mc.player ?: return -1
        val held = p.mainHandItem
        for (k in 0 until l.size) {
            if (p.inventory.getItem(l.slots[k]) === held) return k
        }
        return -1
    }

    private fun planDecide(l: ArmorBreakerLadder, target: LivingEntity, self: Boolean): Boolean {
        val p = mc.player ?: return false
        val since = preTick - thFreshTick
        val fresh = since >= burstInterval
        val crit = ArmorBreakerServerModel.predictCrit(p)
        val nextCrit = ArmorBreakerServerModel.predictNextCrit(p, self)
        val attr = ArmorBreakerServerModel.serverAttr(p)
        loadPlanner(l, target, attr, crit, nextCrit, self)
        val pick = planner.pickHit(ladderIndexOfHeld(l), thLast, since, preTick - thAcceptTick, !self)
        planSkip = !self && planner.skip
        if (planSkip) return false
        val before = p.mainHandItem
        val accepted = pick >= 0 && planner.accepted
        thClimbHit = accepted && !fresh
        if (pick >= 0) {
            rotateClick(l.slots[pick])
            if (!validatePlannedAttack(target, before)) return false
            dbgPredicted = planner.predicted
            thRecordHit(planner.predicted)
            if (accepted) {
                thLast = planner.predicted
                thAcceptTick = preTick
                if (crit) dbgCritPred++
                if (fresh) {
                    thFreshTick = preTick
                    thConfirmed = false
                }
            }
        }
        if (p.mainHandItem !== before) {
            spoofTicks = SPOOF_KEEP_TICKS
            afterSwap(true, true)
        }
        if (!self || accepted) ArmorBreakerServerModel.nextOwn = true
        return accepted
    }

    private fun planStage(target: LivingEntity) {
        val p = mc.player ?: return
        if (attrFrozen()) {
            planRefresh(target)
            return
        }
        if (p.containerMenu !== p.inventoryMenu || !ModuleEdKillAura.running || ModuleEdKillAura.target !== target) {
            tickHitAxeBack(target)
            return
        }
        val l = buildSwordArr()
        if (gappleSwordOnly()) l.removeAxes(p.inventory)
        if (l.size == 0) return
        val nextCrit = ArmorBreakerServerModel.predictNextCrit(p, true)
        loadPlanner(l, target, ArmorBreakerServerModel.serverAttr(p), nextCrit, nextCrit, false, staged = true)
        val pick = planner.pickStage(ladderIndexOfHeld(l), thLast, preTick + 1 - thFreshTick, preTick + 1 - thAcceptTick)
        if (pick < 0) {
            tickHitAxeBack(target)
            return
        }
        val before = p.mainHandItem
        rotateClick(l.slots[pick])
        if (p.mainHandItem !== before) {
            spoofTicks = SPOOF_KEEP_TICKS
            afterSwap(true, false)
        }
    }

    private fun froquietHold(l: ArmorBreakerLadder, target: LivingEntity) {
        val p = mc.player ?: return
        val attr = ArmorBreakerServerModel.serverAttr(p)
        val crit = ArmorBreakerServerModel.predictCrit(p)
        val fresh = preTick + 1 - thFreshTick >= burstInterval
        val floor = if (fresh) Float.NEGATIVE_INFINITY else thLast
        var minIdx = -1
        var climbIdx = -1
        var minV = Float.MAX_VALUE
        var climbV = Float.MAX_VALUE
        for (k in 0 until l.size) {
            val s = p.inventory.getItem(l.slots[k])
            if (s.isEmpty || EdInventory.isAxe(s)) continue
            val v = ArmorBreakerServerModel.predictAmount(attr, crit, s, target)
            if (v < minV) {
                minV = v
                minIdx = k
            }
            if (v > floor && v < climbV) {
                climbV = v
                climbIdx = k
            }
        }
        val pick = if (climbIdx >= 0) climbIdx else minIdx
        val held = p.mainHandItem
        if (pick < 0 || (!held.isEmpty && !EdInventory.isAxe(held) &&
                ArmorBreakerServerModel.predictAmount(attr, crit, held, target) == (if (climbIdx >= 0) climbV else minV))
        ) {
            tickHitAxeBack(target)
            return
        }
        rotateClick(l.slots[pick])
        if (p.mainHandItem !== held) {
            spoofTicks = SPOOF_KEEP_TICKS
            afterSwap(true, false)
        }
    }

    private fun planRefresh(target: LivingEntity) {
        val p = mc.player ?: return
        if (p.containerMenu !== p.inventoryMenu || !ModuleEdKillAura.running || ModuleEdKillAura.target !== target) {
            tickHitAxeBack(target)
            return
        }
        val l = buildSwordArr()
        if (gappleSwordOnly()) l.removeAxes(p.inventory)
        if (l.size == 0) return
        if (!ModuleEdAutoGapple.running || ModuleEdAutoGapple.attrRefreshMax() <= 0) {
            froquietHold(l, target)
            return
        }
        loadPlanner(l, target, ArmorBreakerServerModel.serverAttr(p), false, false, false)
        val pick = planner.pickStage(ladderIndexOfHeld(l), thLast, preTick + 1 - thFreshTick, preTick + 1 - thAcceptTick)
        if (pick < 0 || !planner.refresh) {
            froquietHold(l, target)
            return
        }
        val before = p.mainHandItem
        rotateClick(l.slots[pick])
        if (p.mainHandItem !== before) {
            spoofTicks = SPOOF_KEEP_TICKS
            afterSwap(true, false)
        }
        if (ModuleEdAutoGapple.refreshAttr()) refreshUsed++
    }

    private fun thPick(l: ArmorBreakerLadder, attr: Float, crit: Boolean, nextCrit: Boolean, target: LivingEntity, floor: Float): Int {
        val pick = thPickInner(l, attr, crit, nextCrit, target, floor, false)
        return if (pick >= 0) pick else thPickInner(l, attr, crit, nextCrit, target, floor, true)
    }

    private fun thPickInner(l: ArmorBreakerLadder, attr: Float, crit: Boolean, nextCrit: Boolean, target: LivingEntity, floor: Float, allowAxe: Boolean): Int {
        val p = mc.player ?: return -1
        var best = -1
        var bestAmount = 0.0f
        var bestNext = 0.0f
        var bestAttr = 0.0f
        val frozen = attrFrozen()
        for (k in 0 until l.size) {
            val s = p.inventory.getItem(l.slots[k])
            if (s.isEmpty || (!allowAxe && EdInventory.isAxe(s))) continue
            val amt = ArmorBreakerServerModel.predictAmount(attr, crit, s, target)
            if (!(amt > floor)) continue
            val a = ArmorBreakerLadder.itemAttr(s)
            if (best >= 0 && amt > bestAmount) continue
            val next = if (frozen) thNextMin(l, attr, crit, amt, target)
            else thNextMin(l, ArmorBreakerServerModel.withPotions(p, a), nextCrit, amt, target)
            if (best < 0 || amt < bestAmount || next < bestNext || (next == bestNext && a > bestAttr)) {
                best = k
                bestAmount = amt
                bestNext = next
                bestAttr = a
            }
        }
        if (best >= 0) dbgPredicted = bestAmount
        return best
    }

    private fun thNextMin(l: ArmorBreakerLadder, attr: Float, crit: Boolean, floor: Float, target: LivingEntity): Float {
        val p = mc.player ?: return Float.POSITIVE_INFINITY
        var best = Float.POSITIVE_INFINITY
        for (b in 0 until l.size) {
            val s = p.inventory.getItem(l.slots[b])
            if (!s.isEmpty) {
                val v = ArmorBreakerServerModel.predictAmount(attr, crit, s, target)
                if (v > floor && v < best) best = v
            }
        }
        return best
    }

    private fun tickHitStage(l: ArmorBreakerLadder, target: LivingEntity, nextCrit: Boolean) {
        val p = mc.player ?: return
        if (attrFrozen()) {
            if (EdInventory.isAxe(p.mainHandItem)) {
                val best = bestFreezeSword()
                if (best >= 0) rotateClick(best)
            }
            return
        }
        val nextFresh = preTick + 1 - thFreshTick >= burstInterval
        var best = -1
        var bestAmount = 0.0f
        var bestAttr = 0.0f
        if (!nextFresh) {
            for (a in 0 until l.size) {
                val attrStack = p.inventory.getItem(l.slots[a])
                if (EdInventory.isAxe(attrStack)) continue
                val attr = ArmorBreakerServerModel.withPotions(p, ArmorBreakerLadder.itemAttr(attrStack))
                for (b in 0 until l.size) {
                    val bonusStack = p.inventory.getItem(l.slots[b])
                    if (bonusStack.isEmpty) continue
                    val amt = ArmorBreakerServerModel.predictAmount(attr, nextCrit, bonusStack, target)
                    if (amt > thLast && (best < 0 || amt < bestAmount || (amt == bestAmount && attr > bestAttr))) {
                        best = a
                        bestAmount = amt
                        bestAttr = attr
                    }
                }
            }
        }
        if (best < 0) best = lowestSwordAttr(l)
        val held = p.mainHandItem
        if (best >= 0 && (EdInventory.isAxe(held) || ArmorBreakerLadder.itemAttr(p.inventory.getItem(l.slots[best])) != ArmorBreakerLadder.itemAttr(held))) {
            rotateClick(l.slots[best])
        }
    }

    private fun tickHitAxeBack(target: LivingEntity) {
        val p = mc.player ?: return
        if (!EdInventory.isAxe(p.mainHandItem) || p.containerMenu !== p.inventoryMenu) return
        val l = buildSwordArr()
        val before = p.mainHandItem
        tickHitStage(l, target, ArmorBreakerServerModel.predictNextCrit(p, true))
        if (p.mainHandItem !== before) {
            spoofTicks = SPOOF_KEEP_TICKS
            afterSwap(true, false)
        }
    }

    private fun tickHitTick() {
        val p = mc.player ?: return
        ArmorBreakerServerModel.trackJump(p)
        ArmorBreakerServerModel.nextOwn = false
        thSyncWireHits()
        val t = thTarget
        if (t != null) {
            if (t.hurtTime > thLastHurt) {
                val since = preTick - thFreshTick
                if (since < 1 || since > 2 + max(0, EdPlayerUtil.pingMs()) / 50) thResync()
                thConfirmed = true
            }
            thLastHurt = t.hurtTime
            val since = preTick - thFreshTick
            val gappleQueue = ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating && !attrFrozen()
            if (!thConfirmed && !gappleQueue && since > 2 + max(0, EdPlayerUtil.pingMs()) / 50 && since < 10) {
                thFreshTick = -1000
                thLast = 0.0f
            }
            if (t.level() !== mc.level) {
                thReset()
            } else if (t.isRemoved) {
                thTarget = null
                thFreshTick = -1000
                thLast = 0.0f
                thConfirmed = false
            }
        }
        tickHitSelf()
        val cur = thTarget
        if (cur != null && tickHitReady(true)) {
            if ((attrFrozen() && ModuleEdAutoGapple.freezeMoveThisTick()) ||
                (ModuleEdAutoGapple.running && ModuleEdAutoGapple.freezeWaiting())
            ) {
                beforeAttrFreeze(true)
            } else if (tickPlanner) {
                planStage(cur)
            } else {
                tickHitAxeBack(cur)
            }
        }
    }

    private fun tickHitSelf() {
        val p = mc.player ?: return
        if (lastAttackTick == preTick || !ModuleEdKillAura.running) return
        val t = ModuleEdKillAura.target ?: return
        if (!tickHitReady() || (p.isUsingItem && !p.isBlocking) || !ModuleEdKillAura.canAttackTarget(t)) return
        EdAuraAttackGuard.begin(t).use {
            if (tickHitDecide(t, true)) {
                thSelfAttack = true
                climbKbStop()
                try {
                    EdAttackOrder.sendFixedAttack(t, noEvent = attrFrozen())
                } finally {
                    thSelfAttack = false
                    climbKbRestore()
                }
            }
        }
    }

    private fun validatePlannedAttack(target: LivingEntity, before: ItemStack): Boolean {
        val p = mc.player ?: return false
        if (ModuleEdKillAura.running && EdAuraAttackGuard.isAuraAttack(target) && !ModuleEdKillAura.canAttackTarget(target)) {
            planSkip = true
            thClimbHit = false
            afterSwap(p.mainHandItem !== before, true)
            return false
        }
        return true
    }

    private fun climbKbStop() {
        val p = mc.player ?: return
        if (!climbNoKb || !thClimbHit || kbStopped || !p.isSprinting) return
        val pkt = ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING)
        if (attrFrozen()) sendSilentlyAndTrack(pkt) else mc.connection?.send(pkt)
        kbStopped = true
    }

    private fun climbKbRestore() {
        val p = mc.player ?: return
        if (!kbStopped) return
        kbStopped = false
        val pkt = ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.START_SPRINTING)
        if (attrFrozen()) sendSilentlyAndTrack(pkt) else mc.connection?.send(pkt)
    }

    private fun smartAxeBack() {
        val p = mc.player ?: return
        if (lastAttackTick != preTick || usePre() || !smartRung || !EdInventory.isAxe(p.mainHandItem) ||
            p.containerMenu !== p.inventoryMenu || (useTickHit() && tickHitReady(true))
        ) return
        val l = buildSwordArr()
        if (!isLadderWeapon(p.mainHandItem, false)) return
        val k = lowestSwordAttr(l)
        if (k >= 0) {
            val before = p.mainHandItem
            rotateClick(l.slots[k])
            if (p.mainHandItem !== before) {
                spoofTicks = SPOOF_KEEP_TICKS
                afterSwap(true, false)
            }
        }
    }

    private fun limitAxeHold() {
        val p = mc.player ?: return
        val held = p.mainHandItem
        if (!EdInventory.isAxe(held)) {
            axeSince = -1
            return
        }
        val blockNow = kaWantsBlock() && holdingSwapped()
        if (!blockNow && maxAxeHoldTicks <= 0) {
            axeSince = -1
            return
        }
        if (axeSince < 0) axeSince = preTick
        if (!blockNow && preTick - axeSince + 1 <= maxAxeHoldTicks) return
        val inCombat = preTick - lastAttackTick <= PRE_IDLE_TICKS || (ModuleEdKillAura.running && ModuleEdKillAura.target != null)
        if (p.containerMenu !== p.inventoryMenu || (!inCombat && !holdingSwapped())) return
        val l = buildSwordArr()
        if (!isLadderWeapon(held, false)) {
            axeSince = -1
            return
        }
        val idx = firstNonAxe(l)
        if (idx < 0) return
        flushOwnBlink()
        swapClick(toContainerSlot(l.slots[idx]))
        afterSwap(p.mainHandItem !== held, false)
        if (EdInventory.isAxe(p.mainHandItem)) {
            axeSince = preTick
            return
        }
        axeSince = -1
        axeHoldLock = true
        spoofTicks = SPOOF_KEEP_TICKS
        if (switchMode == SwitchMode.SPOOF) EdSpoofSlot.setVisualOverride(bestSwordStack())
    }

    private fun kaWantsBlock(): Boolean {
        val t = ModuleEdKillAura.target ?: return false
        return ModuleEdKillAura.running &&
            ModuleEdKillAura.hasRealAutoBlock() &&
            EdPlayerUtil.distanceToBox(t) <= ModuleEdKillAura.blockRange
    }

    private fun afterSwap(changed: Boolean, attackPath: Boolean) {
        val kaManaged = ModuleEdKillAura.running &&
            ModuleEdKillAura.autoBlock != ModuleEdKillAura.AutoBlockMode.NONE &&
            ModuleEdKillAura.target != null
        if (!kaManaged) {
            if (forceBlock && ModuleEdKillAura.running && ModuleEdKillAura.target != null && ModuleEdKillAura.shouldBlock()) {
                if (ModuleEdKillAura.viaEnabled()) EdPlayerUtil.sendViaC08()
                else mc.connection?.send(EdPlayerUtil.useItemPacket(InteractionHand.MAIN_HAND))
            }
            return
        }
        if (!changed) return
        if (ModuleEdKillAura.autoBlock == ModuleEdKillAura.AutoBlockMode.HYT) return
        ModuleEdKillAura.isBlocking = false
        if (!attackPath &&
            ModuleEdKillAura.autoBlock != ModuleEdKillAura.AutoBlockMode.BLINK &&
            ModuleEdKillAura.autoBlock != ModuleEdKillAura.AutoBlockMode.RELEASE &&
            ModuleEdKillAura.shouldBlock()
        ) {
            ModuleEdKillAura.block(
                ModuleEdKillAura.autoBlock == ModuleEdKillAura.AutoBlockMode.INTERACT || ModuleEdKillAura.interact
            )
        }
    }

    private fun settleBlock() {
        if (!ArmorBreakerServerModel.blockOwed) return
        ArmorBreakerServerModel.blockOwed = false
        if (!ModuleEdKillAura.running || ModuleEdKillAura.target == null) return
        val ab = ModuleEdKillAura.autoBlock
        if ((ab != ModuleEdKillAura.AutoBlockMode.VANILLA && ab != ModuleEdKillAura.AutoBlockMode.NCP &&
                ab != ModuleEdKillAura.AutoBlockMode.INTERACT) || !ModuleEdKillAura.shouldBlock()
        ) return
        ModuleEdKillAura.isBlocking = false
        ModuleEdKillAura.block(ab == ModuleEdKillAura.AutoBlockMode.INTERACT || ModuleEdKillAura.interact)
        dbgBlockFix++
    }

    private fun onPreSwitchAttack(target: Entity) {
        if (target !== preTarget) {
            preTarget = target
            preFreshTick = preTick - 10
        }
        preLastAttackTick = preTick
        if (preTick - preFreshTick >= 10) {
            preFreshTick = preTick
            preRung = 1
            axeHoldLock = false
        } else {
            preRung++
        }
    }

    private fun preSwitchTick() {
        val p = mc.player ?: return
        if (preTarget == null || preTick - preLastAttackTick > PRE_IDLE_TICKS) {
            preTarget = null
            axeHoldLock = false
            return
        }
        if (gappleSwordOnly() || p.containerMenu !== p.inventoryMenu) return
        val l = buildSwordArr()
        if (l.size == 0) return
        val held = p.mainHandItem
        if (!held.isEmpty && !isLadderWeapon(held, false)) return
        val want = if (preTick + 1 - preFreshTick >= 10) 0 else min(preRung, l.size - 1)
        val wantStack = p.inventory.getItem(l.slots[want])
        if (wantStack === held) return
        if (EdInventory.isAxe(wantStack) && maxAxeHoldTicks > 0) {
            if (axeHoldLock || lastAttackGap > maxAxeHoldTicks) return
        }
        spoofTicks = SPOOF_KEEP_TICKS
        swapClick(toContainerSlot(l.slots[want]))
        afterSwap(p.mainHandItem !== held, false)
    }

    private fun burstTick() {
        val t = burster.target ?: return
        if (t.hurtTime > lastTargetHurt) burstConfirmed = true
        lastTargetHurt = t.hurtTime
        if (verifyBase >= 0 && preTick - verifyTick >= 3 + max(0, EdPlayerUtil.pingMs()) / 50) {
            val now = armorDamage(t)
            if (now >= 0 && debugChat) {
                chat("AB burst verify planned=$verifyPlanned actual=${now - verifyBase} (${ArmorBreakerCalib.NAMES[burstArm]})", this)
            }
            verifyBase = -1
        }
        val since = preTick - burster.freshTick
        val ping = max(0, EdPlayerUtil.pingMs())
        if (!burstConfirmed && since > 2 + ping / 50 && since < 10) {
            burster.freshTick = -1000
            burster.last = 0.0f
        }
        if (t.isRemoved || t.level() !== mc.level || preTick - lastAttackTick > PRE_IDLE_TICKS) {
            burster.reset()
            calib.dropCycle()
        }
    }

    private fun smartPick(l: ArmorBreakerLadder, attr: Float, crit: Boolean, target: LivingEntity?, floor: Float): Int {
        val p = mc.player ?: return -1
        var best = -1
        var bestAmount = 0.0f
        var bestAttr = 0.0f
        for (k in 0 until l.size) {
            val s = p.inventory.getItem(l.slots[k])
            if (s.isEmpty) continue
            val amt = ArmorBreakerServerModel.predictAmount(attr, crit, s, target)
            if (!(amt > floor)) continue
            val a = ArmorBreakerLadder.itemAttr(s)
            if (best < 0 || amt < bestAmount || (amt == bestAmount && a > bestAttr)) {
                best = k
                bestAmount = amt
                bestAttr = a
            }
        }
        if (best >= 0) dbgPredicted = bestAmount
        return best
    }

    private fun froquietFreshPick(l: ArmorBreakerLadder, attr: Float, crit: Boolean, target: LivingEntity?): Int {
        val p = mc.player ?: return -1
        val vals = FloatArray(l.size)
        var n = 0
        for (k in 0 until l.size) {
            val s = p.inventory.getItem(l.slots[k])
            if (!s.isEmpty) vals[n++] = ArmorBreakerServerModel.predictAmount(attr, crit, s, target)
        }
        vals.sort(0, n)
        var best = -1
        var bestLoss = -1
        var bestAmount = 0.0f
        for (k in 0 until l.size) {
            val s = p.inventory.getItem(l.slots[k])
            if (s.isEmpty) continue
            val v = ArmorBreakerServerModel.predictAmount(attr, crit, s, target)
            var loss = max(1, (v / 4.0f).toInt())
            var prev = v
            for (i in 0 until n) {
                if (vals[i] > prev) {
                    loss += max(1, ((vals[i] - prev) / 4.0f).toInt())
                    prev = vals[i]
                }
            }
            if (best < 0 || loss > bestLoss ||
                (loss == bestLoss && (v > bestAmount || (v == bestAmount && EdInventory.isAxe(p.inventory.getItem(l.slots[best])) && !EdInventory.isAxe(s))))
            ) {
                best = k
                bestLoss = loss
                bestAmount = v
            }
        }
        if (best >= 0) dbgPredicted = bestAmount
        return best
    }

    private fun lowestSwordAttr(l: ArmorBreakerLadder): Int {
        val p = mc.player ?: return -1
        var best = -1
        var bestAttr = 0.0f
        for (k in 0 until l.size) {
            val s = p.inventory.getItem(l.slots[k])
            if (s.isEmpty || EdInventory.isAxe(s)) continue
            val a = ArmorBreakerLadder.itemAttr(s)
            if (best < 0 || a < bestAttr) {
                best = k
                bestAttr = a
            }
        }
        return best
    }

    private fun updateAutoStage() {
        val ping = EdPlayerUtil.pingMs()
        if (ping < 0) return
        var stage = autoStage
        if (stage < 2 && ping >= 220) stage = 2
        else if (stage == 2 && ping < 180) stage = if (ping >= 90) 1 else 0
        else if (stage == 0 && ping >= 110) stage = 1
        else if (stage == 1 && ping < 90) stage = 0
        if (stage == 2 && includeAxe && blinkSwitchAxe) stage = 1
        if (stage != autoStage) {
            autoStage = stage
            selectCount = 0
            preTarget = null
        }
    }

    private fun debugReason(reason: String) {
        if (debugChat && reason != dbgReason) {
            dbgReason = reason
            chat("ArmorBreaker idle: $reason", this)
        }
    }

    private fun debugAttack(target: Entity, mode: String, rung: Int) {
        val hurt = (target as? LivingEntity)?.hurtTime ?: -1
        chat("AB t=$preTick gap=$lastAttackGap $mode rung=$rung/${ladder.size} hurt=$hurt ping=${EdPlayerUtil.pingMs()}", this)
    }

    private fun debugCritTick() {
        if (!debugChat || preTick - dbgCritTick < 40) return
        dbgCritTick = preTick
        if (dbgCritPred > 0 || dbgCritServer > 0) {
            chat("AB crit 2s: pred=$dbgCritPred srv=$dbgCritServer grim=${ArmorBreakerGrimReach.dbgCancel}/${ArmorBreakerGrimReach.dbgAttacks}", this)
        }
        ArmorBreakerGrimReach.dbgCancel = 0
        ArmorBreakerGrimReach.dbgAttacks = 0
        ArmorBreakerGrimReach.dbgMiss = 0
        dbgBlockFix = 0
        dbgCritPred = 0
        dbgCritServer = 0
    }

    private fun armorDamage(target: LivingEntity): Int {
        var best = -1
        for (i in 1..4) {
            val a = EdInventory.equipment(target, i)
            if (!a.isEmpty && a.isDamageableItem) best = max(best, a.damageValue)
        }
        return best
    }

    private fun buildSwordArr(): ArmorBreakerLadder {
        val p = mc.player ?: return ladder
        ladder.build(p.inventory, includeAxe, keepEqualScoreWeapons, onlyDiamondAxe, minSharpness.toFloat(), usePre() || smartRung)
        var limit = maxLadderSize
        if (limit <= 0 && autoLadderSize && gapEma > 0.0f && !useTickHit()) {
            limit = max(1, min(9, ceil(10.0f / gapEma - 0.05f).toInt()))
        }
        ladder.keepTop(limit)
        return ladder
    }

    private fun switchToBestSword() {
        val p = mc.player ?: return
        swordLadder.build(p.inventory, false, false, false, 0.0f, usePre() || smartRung)
        if (swordLadder.size == 0) return
        spoofTicks = SPOOF_KEEP_TICKS
        val before = p.mainHandItem
        swapClick(toContainerSlot(swordLadder.slots[swordLadder.size - 1]))
        afterSwap(p.mainHandItem !== before, false)
    }

    private fun bestSwordStack(): ItemStack? {
        val p = mc.player ?: return null
        var best: ItemStack? = null
        var bestScore = -1.0f
        for (i in 0 until 36) {
            val s = p.inventory.getItem(i)
            val score = calculateWeaponScore(s)
            if (score > bestScore) {
                bestScore = score
                best = s
            }
        }
        return best
    }

    fun calculateWeaponScore(stack: ItemStack?): Float {
        if (stack == null || !EdInventory.isSword(stack)) return -1.0f
        var dmg = 1.0f
        val mods = stack.get(DataComponents.ATTRIBUTE_MODIFIERS)
        if (mods != null) {
            for (entry in mods.modifiers()) {
                if (entry.attribute().`is`(Attributes.ATTACK_DAMAGE)) {
                    dmg += entry.modifier().amount().toFloat()
                }
            }
        }
        return dmg + EdInventory.sharpness(stack) * 1.25f
    }

    fun ladderSlots(): Set<Int> {
        val p = mc.player ?: return emptySet()
        protectionLadder.build(p.inventory, includeAxe, keepEqualScoreWeapons, onlyDiamondAxe, minSharpness.toFloat(), usePre() || smartRung)
        return (0 until protectionLadder.size).mapTo(HashSet()) { protectionLadder.slots[it] }
    }
}
