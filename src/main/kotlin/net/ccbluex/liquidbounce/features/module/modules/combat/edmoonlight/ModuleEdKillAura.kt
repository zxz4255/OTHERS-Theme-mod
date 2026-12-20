/*
 * Faithful 100% Kotlin port of EdMoonlight-NextGen KillAura.java.
 * Adapted to LiquidBounce Nextgen (Minecraft 26.3).
 */
package net.ccbluex.liquidbounce.features.module.modules.combat.edmoonlight

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.additions.realSelectedSlot
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.EventState
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.PlayerNetworkMovementTickEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.player.ModuleBlink
import net.ccbluex.liquidbounce.features.module.modules.player.ModuleReach
import net.ccbluex.liquidbounce.features.module.modules.world.fucker.ModuleFucker
import net.ccbluex.liquidbounce.features.module.modules.world.scaffold.ModuleScaffold
import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.aiming.RotationTarget
import net.ccbluex.liquidbounce.utils.aiming.features.MovementCorrection
import net.ccbluex.liquidbounce.utils.client.Chronometer
import net.ccbluex.liquidbounce.utils.client.chat
import net.ccbluex.liquidbounce.utils.kotlin.Priority
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.security.SecureRandom
import java.util.Random
import kotlin.math.abs
import kotlin.math.acos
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
 * 100% faithful port of EdMoonlight-NextGen's KillAura.
 */
@Suppress("TooManyFunctions", "MagicNumber", "LargeClass")
object ModuleEdKillAura : ClientModule(
    "EdKillAura",
    ModuleCategories.COMBAT,
    aliases = listOf("MoonlightKillAura", "EdAura"),
) {
    // ---- Enums ----
    enum class AuraMode(override val tag: String) : Tagged { SWITCH("Switch"), SINGLE("Single") }
    enum class RangeMode(override val tag: String) : Tagged {
        CLIENT("Client"), CLIENT_2("Client 2"), CLIENT_3("Client 3"), SERVER_TEST("Server Test"),
    }
    enum class TargetPriority(override val tag: String) : Tagged {
        RANGE("Range"), ARMOR("Armor"), HEALTH("Health"), HURT_TIME("Hurt Time"), FOV("FOV"),
    }
    enum class ShieldPolicy(override val tag: String) : Tagged {
        ATTACK("Attack"), SKIP("Skip"), WAIT("Wait"), AXE_ONLY("Axe Only"),
    }
    enum class ApsMode(override val tag: String) : Tagged {
        RANDOM("Random"), SECURE_RANDOM("Secure Random"), FULL_RANDOM("Full Random"),
    }
    enum class TargetFilter(override val tag: String) : Tagged {
        PLAYERS("Players"), MOBS("Mobs"), ANIMALS("Animals"), INVISIBLE("Invisible"), DEAD("Dead"),
    }
    enum class ExtraFilter(override val tag: String) : Tagged {
        TEAMS("Teams"), FRIENDS("Friends"),
    }
    enum class AimPosition(override val tag: String) : Tagged {
        HEAD("Head"), TORSO("Torso"), LEGS("Legs"), NEAREST("Nearest"), TEST("Test"),
    }
    enum class RetroRotMode(override val tag: String) : Tagged {
        OFF("Off"), BLOCKSMC("BlocksMC"), VULCAN("Vulcan"),
    }
    enum class SmoothMode(override val tag: String) : Tagged {
        LINEAR("Linear"), BEZIER("Bezier"), EASE_OUT("EaseOut"), EASE_IN("EaseIn"),
        EASE_IN_OUT("EaseInOut"), SIGMOID("Sigmoid"), EXPONENTIAL("Exponential"),
        ELASTIC("Elastic"), CUBIC_BEZIER("CubicBezier"), INSTANT("Instant"),
    }
    enum class RandomizeRotMode(override val tag: String) : Tagged {
        NOISE("Noise"), RANDOM("Random"), ADVANCED("Advanced"),
    }
    enum class RandomAddon(override val tag: String) : Tagged {
        SIN_COS("Sin Cos Random"), RANDOMIZE("Randomize"),
    }
    enum class Addon(override val tag: String) : Tagged {
        MOVEMENT_FIX("Movement Fix"), PERFECT_HIT("Perfect Hit"),
        RAY_CAST("Ray Cast"), HIT_SELECT("Hit Select"),
    }
    enum class MoveFixMode(override val tag: String) : Tagged {
        SILENT("Silent"), STRICT("Strict"),
    }
    enum class AutoBlockMode(override val tag: String) : Tagged {
        NONE("None"), FAKE("Fake"), VANILLA("Vanilla"), HYT("HYT"),
        NCP("NCP"), BLINK("Blink"), RELEASE("Release"), INTERACT("Interact"),
        BLOCKSMC_RETRO("BlocksMC (Retro)"),
    }

    // ---- General ----
    private val mode by enumChoice("Mode", AuraMode.SWITCH)
    private val switchDelay by float("SwitchDelay", 15.0f, 0.0f..20.0f)
        .visibleWhen { mode == AuraMode.SWITCH }
    private val rangeMode by enumChoice("Range Mode", RangeMode.CLIENT)
    private val priority by enumChoice("Priority", TargetPriority.HEALTH)
    private val fov by float("FOV", 180.0f, 1.0f..180.0f, "deg")
    private val shieldPolicy by enumChoice("Shield Policy", ShieldPolicy.SKIP)
    private val apsMode by enumChoice("APS Mode", ApsMode.RANDOM)
    private val weaponOnly by boolean("Weapon Only", true)
    private val clickOnly by boolean("Click Only", false)
    private val maxPerTick by int("Max Clicks Per Tick", 2, 1..5)
    private val minAps by float("Min Aps", 9.0f, 1.0f..20.0f)
    private val maxAps by float("Max Aps", 11.0f, 1.0f..20.0f)

    // ---- Targeting ----
    private val targetOption by multiEnumChoice(
        "Targets",
        setOf(TargetFilter.PLAYERS, TargetFilter.INVISIBLE),
    )
    private val filter by multiEnumChoice(
        "Filter",
        setOf(ExtraFilter.TEAMS, ExtraFilter.FRIENDS),
    )
    private val throughWalls by boolean("Through Walls", false)
    private val wallAttackRange by float("Wall Attack Range", 3.0f, 0.0f..6.0f)
        .visibleWhen { throughWalls }
    private val searchRange by float("Search Range", 6.0f, 2.0f..16.0f)

    // ---- Rotations ----
    private val customRotationSetting by boolean("Custom Rotation Setting", false)
    private val aimMode by enumChoice("Aim Position", AimPosition.NEAREST)
        .visibleWhen { customRotationSetting }
    private val inRange by boolean("Rotation In Range", false)
        .visibleWhen { customRotationSetting }
    private val minAimRange by float("Lowest Aim Range", 1.0f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && inRange }
    private val maxAimRange by float("Highest Aim Range", 1.0f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && inRange }
    private val heuristics by boolean("Heuristics", false)
        .visibleWhen { customRotationSetting }
    private val bruteforce by boolean("Bruteforce", true)
        .visibleWhen { customRotationSetting && throughWalls }
    private val smartVec by boolean("Smart Vec", true)
        .visibleWhen { customRotationSetting }
    private val smartRotation by boolean("Smart Rotation", true)
        .visibleWhen { customRotationSetting }
    private val smoothlyResetRotation by boolean("Smoothly Reset Rotation", true)
        .visibleWhen { customRotationSetting }
    private val rotationSpeed by float("Rotation Speed", 180.0f, 1.0f..180.0f)
        .visibleWhen { !customRotationSetting }
    private val retroRotations by enumChoice("Retro Rotation Mode", RetroRotMode.OFF)
        .visibleWhen { !customRotationSetting }

    // ---- Timing ----
    private val attackCooldown by boolean("Attack Cooldown", true)
    private val cooldownCharge by float("Cooldown Charge", 1.0f, 0.5f..1.0f)
        .visibleWhen { attackCooldown }
    private val ignoreWhenExitingRange by boolean("Ignore When Exiting Range", true)
        .visibleWhen { attackCooldown }
    private val pauseRotations by boolean("Pause Rotations", false)
    private val pauseRange by float("Pause Range", 0.5f, 0.1f..6.0f)
        .visibleWhen { pauseRotations }
    private val preSwingWithRotationRange by boolean("Pre Swing With Rotation Range", true)
    private val rotationRange by float("Rotation Range", 3.0f, 2.0f..16.0f)
    private val keepLength by int("Keep Length", 1, 0..20, "ticks")
    private val minYawRotSpeed by float("Min Yaw Rotation Speed", 45.0f, 1.0f..180.0f)
        .visibleWhen { customRotationSetting }
    private val minPitchRotSpeed by float("Min Pitch Rotation Speed", 45.0f, 1.0f..180.0f)
        .visibleWhen { customRotationSetting }
    private val maxYawRotSpeed by float("Max Yaw Rotation Speed", 90.0f, 1.0f..180.0f)
        .visibleWhen { customRotationSetting }
    private val maxPitchRotSpeed by float("Max Pitch Rotation Speed", 90.0f, 1.0f..180.0f)
        .visibleWhen { customRotationSetting }

    // ---- Style ----
    private val smoothMode by enumChoice("Rotation Smoothing", SmoothMode.LINEAR)
        .visibleWhen { customRotationSetting }
    private val elasticity by float("Elasticity", 0.3f, 0.1f..1.0f)
        .visibleWhen { customRotationSetting && smoothMode == SmoothMode.ELASTIC }
    private val dampingFactor by float("Damping Factor", 0.5f, 0.1f..1.0f)
        .visibleWhen { customRotationSetting && smoothMode == SmoothMode.ELASTIC }
    private val bezierP0 by float("Bezier P0", 0.0f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && (smoothMode == SmoothMode.BEZIER || smoothMode == SmoothMode.CUBIC_BEZIER) }
    private val bezierP1 by float("Bezier P1", 0.05f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && (smoothMode == SmoothMode.BEZIER || smoothMode == SmoothMode.CUBIC_BEZIER) }
    private val bezierP2 by float("Bezier P2", 0.2f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && (smoothMode == SmoothMode.BEZIER || smoothMode == SmoothMode.CUBIC_BEZIER) }
    private val bezierP3 by float("Bezier P3", 0.4f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && (smoothMode == SmoothMode.BEZIER || smoothMode == SmoothMode.CUBIC_BEZIER) }
    private val bezierP4 by float("Bezier P4", 0.6f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && (smoothMode == SmoothMode.BEZIER || smoothMode == SmoothMode.CUBIC_BEZIER) }
    private val bezierP5 by float("Bezier P5", 0.8f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && (smoothMode == SmoothMode.BEZIER || smoothMode == SmoothMode.CUBIC_BEZIER) }
    private val bezierP6 by float("Bezier P6", 0.95f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && (smoothMode == SmoothMode.BEZIER || smoothMode == SmoothMode.CUBIC_BEZIER) }
    private val bezierP7 by float("Bezier P7", 0.1f, 0.0f..1.0f)
        .visibleWhen { customRotationSetting && (smoothMode == SmoothMode.BEZIER || smoothMode == SmoothMode.CUBIC_BEZIER) }

    // ---- Humanize ----
    private val randomize by boolean("Randomize", true)
        .visibleWhen { customRotationSetting }
    private val randomizerot by enumChoice("Randomize Rotation", RandomizeRotMode.NOISE)
        .visibleWhen { customRotationSetting && randomize }
    private val noiseStrength by float("Noise Strength", 0.35f, 0.0f..2.0f)
        .visibleWhen { customRotationSetting && randomize && randomizerot == RandomizeRotMode.NOISE }
    private val yawStrength by float("YawStrength", 5.0f, 1.0f..35.0f)
        .visibleWhen { customRotationSetting && randomize && randomizerot == RandomizeRotMode.RANDOM }
    private val pitchStrength by float("PitchStrength", 5.0f, 1.0f..35.0f)
        .visibleWhen { customRotationSetting && randomize && randomizerot == RandomizeRotMode.RANDOM }
    private val rdadvanceaddons by multiEnumChoice("Random Addons", setOf(RandomAddon.SIN_COS))
        .visibleWhen { customRotationSetting && randomize && randomizerot == RandomizeRotMode.ADVANCED }
    private val frequency by float("SpeedSinCos", 1.5f, 0.0f..5.0f)
        .visibleWhen { customRotationSetting && randomize && randomizerot == RandomizeRotMode.ADVANCED && RandomAddon.SIN_COS in rdadvanceaddons }
    private val yStrengthAimPattern by float("YStrengthAmplitudeSinCos", 3.5f, 0.0f..15.0f)
        .visibleWhen { customRotationSetting && randomize && randomizerot == RandomizeRotMode.ADVANCED && RandomAddon.SIN_COS in rdadvanceaddons }
    private val xStrengthAimPattern by float("XStrengthAmplitudeSinCos", 3.5f, 0.0f..15.0f)
        .visibleWhen { customRotationSetting && randomize && randomizerot == RandomizeRotMode.ADVANCED && RandomAddon.SIN_COS in rdadvanceaddons }
    private val yawStrengthAddon by float("Yaw Strength Randomize", 5.0f, 1.0f..35.0f)
        .visibleWhen { customRotationSetting && randomize && randomizerot == RandomizeRotMode.ADVANCED && RandomAddon.RANDOMIZE in rdadvanceaddons }
    private val pitchStrengthAddon by float("Pitch Strength Randomize", 5.0f, 1.0f..35.0f)
        .visibleWhen { customRotationSetting && randomize && randomizerot == RandomizeRotMode.ADVANCED && RandomAddon.RANDOMIZE in rdadvanceaddons }

    // ---- Combat ----
    private val addons by multiEnumChoice("Addons", setOf(Addon.RAY_CAST))
    private val movementFix by enumChoice("Movement", MoveFixMode.SILENT)
        .visibleWhen { Addon.MOVEMENT_FIX in addons }
    private val onlyJumpStrict by boolean("Only Jump Strict", false)
        .visibleWhen { Addon.MOVEMENT_FIX in addons }
    private val hitSelectRange by float("Hit Select Range", 3.0f, 2.0f..6.0f)
        .visibleWhen { Addon.HIT_SELECT in addons }
    private val autoHitSel by boolean("Auto", false)
        .visibleWhen { Addon.HIT_SELECT in addons }
    private val sprintCheck by boolean("Sprint Check", false)
        .visibleWhen { Addon.HIT_SELECT in addons && autoHitSel }
    private val attackRange by float("Swing Range", 3.0f, 2.0f..6.0f)
    val blockRange by float("Block Range", 5.0f, 2.0f..16.0f)

    // ---- Advanced ----
    val autoBlock by enumChoice("Auto Block", AutoBlockMode.NONE)
    val interact by boolean("Interact", false)
        .visibleWhen { hasRealAutoBlock() }
    private val via by boolean("Via", false)
        .visibleWhen { hasRealAutoBlock() }
    private val slowdown by boolean("Slowdown", false)
        .visibleWhen { hasRealAutoBlock() }
    private val releaseBlockRate by int("Block Rate", 100, 1..100, "%")
        .visibleWhen { autoBlock == AutoBlockMode.RELEASE }
    private val blinkTick by int("Blink Tick", 3, 1..5)
        .visibleWhen { autoBlock == AutoBlockMode.BLINK }
    private val forceDisplayBlocking by boolean("Force Display Blocking", false)
    private val noScaffold by boolean("No Scaffold", false)
    private val noBlink by boolean("No Blink", false)
    private val noInventory by boolean("No Inventory", false)
    private val noBedNuker by boolean("No Bed Nuker", false)

    // ---- Public state ----
    val targets = ArrayList<LivingEntity>()
    @Volatile var target: LivingEntity? = null
    @Volatile var isBlocking = false
    @Volatile var renderBlocking = false
    var blinked = false
    var blinkTicks = 0
    var retroAsw = 0
    private var retroAttacks = 0
    private var retroRotTick = 0
    private var retroRotTarget: LivingEntity? = null

    private var modernBlockHand: InteractionHand? = null
    private var modernBlockStack: ItemStack = ItemStack.EMPTY
    private var blockKeyHeld = false

    private val switchTimer = Chronometer()
    private val perfectHitTimer = Chronometer()
    private val afterHitSelectTimer = Chronometer()
    private val blinkGuard = Chronometer()
    private var clicks = 0
    private var maxClicks = 0
    private var nextClickAt = 0L

    private var prevRotation: FloatArray? = null
    var rotation: FloatArray? = null
    private var currentVec: Vec3? = null
    private var aimEntity: LivingEntity? = null
    private var aimEntityPosition: Vec3? = null
    private var ednYawJitter = 0f
    private var ednPitchJitter = 0f
    private var yawRemainder = 0f
    private var pitchRemainder = 0f
    private var yawNoise = 0f
    private var pitchNoise = 0f
    private var noiseGoalYaw = 0f
    private var noiseGoalPitch = 0f
    private var noiseTicks = 0
    private var combatGeneration = 0L
    private var doHitSelect = false
    private var autoHitSelect = false

    private val aimPoints = HashMap<Int, Vec3?>()
    private val aimRandom = Random()
    private val retroRandom = Random()
    private val clickRandom = SecureRandom()

    override val tag: String get() = mode.tag

    fun attackGeneration(): Long = combatGeneration
    fun viaEnabled(): Boolean = via
    fun throughWallsEnabled(): Boolean = throughWalls
    fun wallAttackRangeValue(): Double = wallAttackRange.toDouble()
    fun hasRealAutoBlock(): Boolean = autoBlock != AutoBlockMode.NONE && autoBlock != AutoBlockMode.FAKE
    fun isFakeBlocking(): Boolean = running && autoBlock == AutoBlockMode.FAKE && shouldBlock() && isActivationAllowed()

    override fun onEnabled() {
        EdMoonlightBootstrap.ensureInitialized()
        clicks = 0
        nextClickAt = 0L
        resetAimState(true)
    }

    override fun onDisabled() {
        unblock()
        releaseBlockKey()
        retroAsw = 0
        retroAttacks = 0
        renderBlocking = false
        if (blinked) {
            EdBlink.dispatch()
            EdBlink.blinking = false
            blinked = false
        }
        target = null
        targets.clear()
        switchTimer.reset()
        resetAimState(true)
        blinkTicks = 0
    }

    @Suppress("unused")
    private val auraPacketHandler = handler<PacketEvent>(priority = -1000) { event ->
        if (event.origin == TransferOrigin.OUTGOING) {
            EdAuraAttackGuard.trackCurrent(event.packet)
            if (!EdAuraAttackGuard.allowReplay(event.packet)) {
                event.cancelEvent()
            }
        } else if (event.packet is ClientboundPlayerPositionPacket) {
            resetAimState(true)
            aimPoints.clear()
            clicks = 0
            nextClickAt = 0L
        }
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        isBlocking = false
        modernBlockHand = null
        modernBlockStack = ItemStack.EMPTY
        if (blinked) EdBlink.clear()
        target = null
        targets.clear()
        resetAimState(true)
    }

    @Suppress("unused")
    private val tickHandler = handler<PlayerNetworkMovementTickEvent> { event ->
        if (event.state != EventState.PRE) return@handler
        val p = mc.player ?: return@handler
        val lvl = mc.level ?: return@handler

        targets.clear()
        aimPoints.clear()
        if (!isActivationAllowed()) {
            pauseCombat()
            return@handler
        }
        if ((target == null || !shouldBlock()) && renderBlocking) {
            renderBlocking = false
        }

        // Blink watchdog
        if (blinked && EdBlink.blinking && blinkGuard.hasElapsed(1000L)) {
            EdBlink.dispatch()
            EdBlink.blinking = false
            blinked = false
            blinkTicks = 0
        }

        if (noBlink && ModuleBlink.running) return@handler

        val invOpen = mc.gui.screen() is AbstractContainerScreen<*>
        if ((noScaffold && ModuleScaffold.running || noInventory && invOpen || noBedNuker && ModuleFucker.running) &&
            target != null && blinked
        ) {
            EdBlink.dispatch()
            EdBlink.blinking = false
            blinked = false
        }

        collectTargets(lvl)
        if (targets.isEmpty()) {
            target = null
            resetAimState(true)
            unblock()
            releaseBlockKey()
            if (blinked) {
                EdBlink.dispatch()
                EdBlink.blinking = false
                blinked = false
            }
            clicks = 0
            nextClickAt = 0L
            blinkTicks = 0
            retroAsw = 0
            retroAttacks = 0
            retroRotTarget = null
            return@handler
        }

        val nextTarget = selectTarget()
        if (nextTarget !== target) resetAimState(false)
        target = nextTarget
        dropBlockIfNotNeeded()
        planClicks()

        val curTarget = target ?: return@handler
        if (p.isSpectator || p.isRemoved || (noScaffold && ModuleScaffold.running) ||
            (noInventory && invOpen) || (noBedNuker && ModuleFucker.running)
        ) return@handler

        // Auto HitSelect jump
        if (Addon.HIT_SELECT in addons && autoHitSel && shouldAttack() && curTarget.hurtTime < 6 &&
            !mc.options.keyJump.isDown && !inHazard() && p.onGround() && (!sprintCheck || p.isSprinting)
        ) {
            p.jumpFromGround()
            autoHitSelect = true
        } else {
            autoHitSelect = false
        }

        val maxAtk = getMaximumAttackRange()
        val swingRng = getSwingRange()
        val targetDist = EdPlayerUtil.distanceToBox(curTarget)

        if (targetDist < max(rotationRange.toDouble(), swingRng)) {
            if (!(pauseRotations && targetDist < pauseRange)) {
                val rot = calcToEntity(curTarget)
                rotation = rot
                prevRotation = rot
                RotationManager.setRotationTarget(
                    RotationTarget(
                        rotation = EdRotationUtil.rotationObject(rot),
                        entity = curTarget,
                        ticksUntilReset = max(1, keepLength),
                        movementCorrection = rotationCorrection(),
                    ),
                    Priority.IMPORTANT_FOR_USAGE_1,
                    this,
                )

                val preSwingRange = if (p.hasLineOfSight(curTarget)) maxAtk else if (throughWalls) wallReach() else 0.0
                val swingOnly = targetDist > maxAtk && targetDist <= swingRng
                if ((swingOnly || (preSwingWithRotationRange && targetDist <= max(rotationRange.toDouble(), swingRng) && targetDist > preSwingRange)) &&
                    !(ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating)
                ) {
                    maxClicks = clicks
                    repeat(maxClicks) {
                        p.swing(InteractionHand.MAIN_HAND, p.mainHandItem.attackAnimation, true)
                        clicks--
                    }
                }
            }
        }

        if (shouldBlock() || forceDisplayBlocking && isHoldingSword()) renderBlocking = true
        if (retroBlocksMCTick()) return@handler
        if (preTickBlock()) return@handler
        if (clicks <= 0) return@handler
        if ((isBlocking || autoBlock == AutoBlockMode.HYT) && preAttack()) return@handler

        val postBlock = hasRealAutoBlock() && (shouldBlock() || autoBlock == AutoBlockMode.HYT)
        if (shouldAttack()) {
            drainAttacks(clicks)
        }
        if (postBlock) {
            postAttack()
        }
    }

    private fun drainAttacks(limit: Int) {
        maxClicks = min(limit, clicks)
        for (i in 0 until maxClicks) {
            if (attack() == AttackResult.NOT_FACING) break
            clicks--
        }
    }

    private fun nextClickInterval(): Double {
        val lo = minAps.toDouble()
        val hi = max(lo, maxAps.toDouble())
        var aps = when (apsMode) {
            ApsMode.SECURE_RANDOM -> Mth.clamp(lo + (hi - lo) * clickRandom.nextDouble(), lo, hi)
            ApsMode.FULL_RANDOM -> {
                val a = lo * aimRandom.nextDouble()
                val b = hi * aimRandom.nextDouble()
                if (a > 1e-6) (b / a) * (min(a, b) + aimRandom.nextDouble() * abs(b - a)) else lo
            }
            ApsMode.RANDOM -> {
                val minI = lo.toInt()
                val maxI = hi.toInt()
                if (maxI > minI) (minI + aimRandom.nextInt(maxI - minI + 1)).toDouble() else lo
            }
        }
        if (!(aps >= 1.0) || aps.isInfinite()) aps = max(1.0, lo)
        return 1000.0 / min(aps, 20.0)
    }

    private fun planClicks() {
        val p = mc.player ?: return
        if (target == null || !shouldAttack()) {
            nextClickAt = 0L
            return
        }
        val now = System.currentTimeMillis()
        val cap = max(1, maxPerTick)
        if (attackCooldown && EdProtocol.isModern19Plus()) {
            val ready = p.getAttackStrengthScale(0.5f) >= cooldownCharge
            val justFilled = ready && p.getAttackStrengthScale(-0.5f) < cooldownCharge
            if (!ready) {
                clicks = if (ignoreWhenExitingRange && isExitingRange()) 1 else 0
                return
            }
            if (justFilled || now >= nextClickAt) {
                clicks = 1
                nextClickAt = now + nextClickInterval().toLong()
            }
            return
        }
        if (nextClickAt == 0L) nextClickAt = now
        while (now >= nextClickAt && clicks < cap) {
            clicks++
            nextClickAt += max(1.0, nextClickInterval()).toLong()
        }
        if (now >= nextClickAt) {
            nextClickAt = now + nextClickInterval().toLong()
        }
        clicks = min(clicks, cap)
    }

    private fun isExitingRange(): Boolean {
        val p = mc.player ?: return false
        val t = target ?: return false
        if (t.hurtTime > 7 || !shouldAttack()) return false
        val selfMove = p.position().subtract(p.xo, p.yo, p.zo)
        val targetMove = t.position().subtract(t.xo, t.yo, t.zo)
        val eyes = p.getEyePosition(1.0f).add(selfMove)
        val box = t.boundingBox.move(targetMove)
        val dx = Mth.clamp(eyes.x, box.minX, box.maxX) - eyes.x
        val dy = Mth.clamp(eyes.y, box.minY, box.maxY) - eyes.y
        val dz = Mth.clamp(eyes.z, box.minZ, box.maxZ) - eyes.z
        val visible = visibleAimPoint(t)
        val maxAtk = getMaximumAttackRange()
        val range = if (visible != null && EdCombatRaycast.canReachPoint(t, visible, maxAtk, false)) maxAtk
        else if (throughWalls) wallReach() else 0.0
        return sqrt(dx * dx + dy * dy + dz * dz) > range
    }

    private fun wouldShieldBlock(entity: LivingEntity): Boolean {
        val p = mc.player ?: return false
        if (entity !is Player || EdProtocol.isLegacy18()) return false
        val blockingWith = entity.itemBlockingWith ?: return false
        val blocks = blockingWith.get(DataComponents.BLOCKS_ATTACKS) ?: return false
        val view = Entity.calculateViewVector(0.0f, entity.yHeadRot)
        var to = p.position().subtract(entity.position())
        to = Vec3(to.x, 0.0, to.z).normalize()
        val angle = acos(Mth.clamp(to.dot(view), -1.0, 1.0))
        return blocks.resolveBlockedDamage(p.damageSources().playerAttack(p), 1.0f, angle) > 0.0f
    }

    private fun retroBlocksMCTick(): Boolean {
        val p = mc.player ?: return false
        val t = target ?: return false
        if (autoBlock != AutoBlockMode.BLOCKSMC_RETRO) return false
        if (!EdProtocol.isLegacyServer() || !shouldBlock() || (ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating)) {
            if (retroAsw != 0 || retroAttacks != 0) {
                retroAsw = 0
                retroAttacks = 0
                if (blinked) {
                    EdBlink.blinking = false
                    EdBlink.dispatch()
                    blinked = false
                }
                if (isBlocking && isHoldingSword()) unblock()
            }
            return false
        }
        retroAsw++
        when (retroAsw) {
            1 -> {
                val rng = if (EdBlink.blinking) getMaximumAttackRange() else 3.0
                var attacked = false
                val rotated = if (retroRotations == RetroRotMode.OFF) rotation != null else retroRotTick > 0
                if (rotated && EdPlayerUtil.distanceToBox(t) <= rng && shouldAttack() && attack() == AttackResult.SENT) {
                    mc.connection?.send(
                        net.minecraft.network.protocol.game.ServerboundInteractPacket(
                            t.id, InteractionHand.MAIN_HAND, Vec3.ZERO, p.isShiftKeyDown
                        )
                    )
                    retroAttacks++
                    attacked = true
                }
                if (!attacked) {
                    retroAttacks = 0
                    mc.connection?.send(ServerboundPunchPacket.INSTANCE)
                }
                sendBlockPackets(false)
                isBlocking = true
                EdBlink.blinking = false
                EdBlink.dispatch()
                blinked = false
            }
            2 -> {
                EdBlink.blinking = true
                blinked = true
                blinkGuard.reset()
                if (retroAttacks % 3 == 0) {
                    val slot = p.inventory.realSelectedSlot
                    mc.connection?.send(ServerboundSetCarriedItemPacket((slot + 2) % 8))
                    mc.connection?.send(ServerboundSetCarriedItemPacket(slot))
                    mc.connection?.send(EdPlayerUtil.useItemPacket(InteractionHand.MAIN_HAND))
                    retroAsw = 0
                } else {
                    unblock()
                }
            }
            else -> retroAsw = 0
        }
        return true
    }

    private fun preTickBlock(): Boolean {
        if (!EdProtocol.isLegacyServer()) return false
        if (autoBlock == AutoBlockMode.BLINK) {
            if (blinkTicks >= blinkTick) blinkTicks = 0
            blinkTicks++
            when (blinkTicks) {
                0 -> return true
                1 -> if (isBlocking) {
                    EdBlink.blinking = true
                    unblock()
                    blinked = true
                    return true
                }
                2 -> return false
            }
        }
        return false
    }

    private fun preAttack(): Boolean {
        if (!EdProtocol.isLegacyServer()) {
            unblock()
            return false
        }
        when (autoBlock) {
            AutoBlockMode.RELEASE -> {
                if (clicks + 1 == maxClicks && releaseBlockRate > 0 && aimRandom.nextInt(100) <= releaseBlockRate) {
                    block(interact)
                    isBlocking = true
                }
            }
            AutoBlockMode.INTERACT -> if (isBlocking) {
                unblock()
                return true
            }
            AutoBlockMode.HYT -> if (isBlocking) unblock()
            else -> {}
        }
        return false
    }

    private fun postAttack() {
        if (!EdProtocol.isLegacyServer()) {
            block(interact)
            return
        }
        when (autoBlock) {
            AutoBlockMode.VANILLA, AutoBlockMode.NCP -> block(interact)
            AutoBlockMode.INTERACT -> block(true)
            AutoBlockMode.HYT -> {
                val p = mc.player ?: return
                if (shouldBlock() && !EdInventory.isRightClickableItem(p.mainHandItem) &&
                    !(ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating)
                ) {
                    mc.options.keyUse.isDown = true
                    blockKeyHeld = true
                } else {
                    releaseBlockKey()
                }
            }
            AutoBlockMode.BLINK -> {
                block(true)
                EdBlink.dispatch()
                blinkGuard.reset()
            }
            else -> {}
        }
    }

    fun block(doInteract: Boolean = interact) {
        if (autoBlock == AutoBlockMode.FAKE || autoBlock == AutoBlockMode.NONE) return
        if (!EdProtocol.isLegacyServer()) {
            blockModern()
            return
        }
        val p = mc.player ?: return
        val t = target ?: return
        val held = p.mainHandItem
        if (EdInventory.isSword(held) && !EdInventory.isRightClickableItem(held)) {
            if (!isBlocking || autoBlock == AutoBlockMode.VANILLA) {
                val eatBypass = ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating && autoBlock == AutoBlockMode.VANILLA
                if (doInteract && !isBlocking) {
                    val pkt = net.minecraft.network.protocol.game.ServerboundInteractPacket(
                        t.id, InteractionHand.MAIN_HAND, Vec3.ZERO, p.isShiftKeyDown
                    )
                    if (eatBypass) sendSilentlyAndTrack(pkt) else mc.connection?.send(pkt)
                }
                if (eatBypass) {
                    sendBlockPackets(true)
                    isBlocking = true
                } else if (!(ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating)) {
                    sendBlockPackets(false)
                    isBlocking = true
                }
            }
        }
    }

    private fun sendBlockPackets(noEvent: Boolean) {
        if (!via) {
            val pkt = EdPlayerUtil.useItemPacket(InteractionHand.MAIN_HAND)
            if (noEvent) sendSilentlyAndTrack(pkt) else mc.connection?.send(pkt)
        } else if (EdProtocol.isModern19Plus()) {
            EdPlayerUtil.sendViaC08(noEvent)
        }
    }

    private fun modernBlockingHand(): InteractionHand? {
        val p = mc.player ?: return null
        if (p.isSpectator) return null
        for (hand in InteractionHand.entries) {
            val stack = p.getItemInHand(hand)
            if (!stack.isEmpty && stack.has(DataComponents.BLOCKS_ATTACKS) &&
                stack.getUseDuration(p) > 0 && !p.cooldowns.isOnCooldown(stack) &&
                (!p.isUsingItem || (p.usedItemHand == hand && p.useItem === stack))
            ) {
                return hand
            }
        }
        return null
    }

    private fun isUsingAuraBlock(): Boolean {
        val p = mc.player ?: return false
        val hand = modernBlockHand ?: return false
        return p.isUsingItem && p.usedItemHand == hand && p.useItem === modernBlockStack &&
            p.getItemInHand(hand) === modernBlockStack
    }

    private fun blockModern() {
        val p = mc.player ?: return
        val gm = mc.gameMode ?: return
        if (!shouldBlock()) {
            unblock()
            return
        }
        if (!isUsingAuraBlock()) {
            modernBlockHand = null
            modernBlockStack = ItemStack.EMPTY
            isBlocking = false
            releaseBlockKey()
            if (p.isUsingItem || (ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating)) return
            val hand = modernBlockingHand() ?: return
            gm.useItem(p, hand)
            if (!p.isUsingItem || p.usedItemHand != hand || p.useItem !== p.getItemInHand(hand)) return
            modernBlockHand = hand
            modernBlockStack = p.useItem
        }
        isBlocking = true
        mc.options.keyUse.isDown = true
        blockKeyHeld = true
    }

    private fun releaseBlockKey() {
        if (blockKeyHeld) {
            blockKeyHeld = false
            val key = mc.options.keyUse
            val code = key.defaultKey.value
            key.isDown = code in 1..511 && runCatching { InputConstants.isKeyDown(code) }.getOrDefault(false)
        }
    }

    private fun dropBlockIfNotNeeded() {
        if (autoBlock == AutoBlockMode.FAKE) {
            unblock()
            releaseBlockKey()
            if (blinked) {
                EdBlink.dispatch()
                EdBlink.blinking = false
                blinked = false
            }
            blinkTicks = 0
            retroAsw = 0
            retroAttacks = 0
            return
        }
        if (!EdProtocol.isLegacyServer()) {
            isBlocking = isUsingAuraBlock()
            if (!isBlocking || autoBlock == AutoBlockMode.NONE || !shouldBlock()) unblock()
            return
        }
        if (autoBlock == AutoBlockMode.HYT) {
            if (!shouldBlock()) releaseBlockKey()
            return
        }
        if (!isBlocking || (autoBlock != AutoBlockMode.NONE && shouldBlock())) return
        if (isHoldingSword()) unblock() else isBlocking = false
    }

    fun unblock() {
        val p = mc.player ?: run {
            isBlocking = false
            modernBlockHand = null
            modernBlockStack = ItemStack.EMPTY
            return
        }
        if (!EdProtocol.isLegacyServer() || modernBlockHand != null) {
            if (mc.gameMode != null && isUsingAuraBlock()) {
                mc.gameMode?.releaseUsingItem(p)
            }
            modernBlockHand = null
            modernBlockStack = ItemStack.EMPTY
            isBlocking = false
            releaseBlockKey()
            return
        }
        if (isBlocking) {
            if (autoBlock == AutoBlockMode.HYT) {
                val s = p.inventory.realSelectedSlot
                mc.connection?.send(ServerboundSetCarriedItemPacket((s + 1) % 8))
                mc.connection?.send(ServerboundSetCarriedItemPacket(s))
            } else {
                mc.connection?.send(
                    ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN
                    )
                )
            }
            isBlocking = false
        }
    }

    private fun rotationCorrection(): MovementCorrection {
        val p = mc.player
        if (Addon.MOVEMENT_FIX !in addons) return MovementCorrection.OFF
        return if (movementFix == MoveFixMode.STRICT || (onlyJumpStrict && p != null && !p.onGround())) {
            MovementCorrection.STRICT
        } else {
            MovementCorrection.SILENT
        }
    }

    enum class AttackResult { SENT, NOT_FACING, SKIPPED }

    fun attack(): AttackResult {
        val t = target ?: return AttackResult.SKIPPED
        if (!canAttackTarget(t)) return AttackResult.NOT_FACING
        if (!canAttack(t)) return AttackResult.SKIPPED
        if (autoBlock == AutoBlockMode.RELEASE) unblock()
        val direct = ModuleEdAutoGapple.running && ModuleEdAutoGapple.alwaysAttack && ModuleEdAutoGapple.eating
        val send = !ModuleEdAutoGapple.running || ModuleEdAutoGapple.prepareDirectAttack(t)
        if (direct && !send) return AttackResult.SKIPPED
        EdAuraAttackGuard.begin(t).use {
            EdAttackOrder.sendFixedAttack(t, noEvent = direct)
            perfectHitTimer.reset()
        }
        return AttackResult.SENT
    }

    private fun canAttack(entity: LivingEntity): Boolean {
        val p = mc.player ?: return false
        if (Addon.HIT_SELECT in addons) {
            val d = getDistanceToEntity(entity)
            if (p.hurtTime >= 5 && !autoHitSelect) {
                doHitSelect = false
            } else if (d < hitSelectRange) {
                doHitSelect = true
            }
            if (d > hitSelectRange) {
                doHitSelect = false
            } else if (afterHitSelectTimer.hasElapsed(900L)) {
                doHitSelect = false
                afterHitSelectTimer.reset()
            }
            if (!doHitSelect) return false
        }
        return Addon.PERFECT_HIT !in addons || entity.hurtTime <= 2 || perfectHitTimer.hasElapsed(900L)
    }

    fun isHoldingSword(): Boolean = EdInventory.isSword(mc.player?.mainHandItem)
    private fun inHazard(): Boolean {
        val p = mc.player ?: return false
        return p.isInLava || p.isOnFire || p.isInWater
    }

    private fun collectTargets(lvl: net.minecraft.client.multiplayer.ClientLevel) {
        val p = mc.player ?: return
        val range = max(searchRange.toDouble(), getMaximumAttackRange())
        val searchBox = p.boundingBox.inflate(range)
        for (entity in lvl.getEntities(p, searchBox) { it is LivingEntity }) {
            val e = entity as LivingEntity
            if (isValid(e) &&
                EdPlayerUtil.distanceToBox(e) <= range &&
                (fov == 180.0f || EdRotationUtil.rotationDifference(e) <= fov) &&
                (shieldPolicy != ShieldPolicy.SKIP || !wouldShieldBlock(e)) &&
                (throughWalls || visibleAimPoint(e) != null)
            ) {
                targets.add(e)
            }
        }
    }

    private fun selectTarget(): LivingEntity {
        val p = mc.player!!
        val order: Comparator<LivingEntity> = when (priority) {
            TargetPriority.ARMOR -> Comparator.comparingInt { it.armorValue }
            TargetPriority.RANGE -> Comparator.comparingDouble { p.distanceTo(it).toDouble() }
            TargetPriority.HURT_TIME -> Comparator.comparingInt { it.hurtTime }
            TargetPriority.FOV -> Comparator.comparingDouble { EdRotationUtil.distanceFromYaw(it) }
            TargetPriority.HEALTH -> Comparator.comparingDouble { it.health.toDouble() }
        }
        targets.sortWith(order.thenComparingInt { it.id })
        val reachable = targets.filter { canReachTarget(it) }
        val candidates = reachable.ifEmpty { targets }
        val cur = candidates.indexOf(target)
        if (cur < 0) {
            switchTimer.reset()
            return candidates.first()
        }
        if (mode == AuraMode.SWITCH && candidates.size > 1 && switchTimer.hasElapsed((switchDelay * 100.0f).toLong())) {
            switchTimer.reset()
            return candidates[(cur + 1) % candidates.size]
        }
        return target ?: candidates.first()
    }

    private fun getDistanceToEntity(entity: Entity): Double {
        val p = mc.player ?: return Double.MAX_VALUE
        return when (rangeMode) {
            RangeMode.CLIENT -> EdPlayerUtil.distanceToBox(entity)
            RangeMode.SERVER_TEST -> {
                val sp = entity.position()
                val border = if (EdProtocol.isLegacy18()) 0.1 else entity.pickRadius.toDouble()
                sp.add(0.0, p.eyeHeight.toDouble(), 0.0)
                    .distanceTo(Vec3(p.x + border, p.y, p.z + border))
            }
            RangeMode.CLIENT_2 -> entity.position().distanceTo(p.getEyePosition(1.0f))
            RangeMode.CLIENT_3 -> EdPlayerUtil.calculatePerfectRangeToEntity(entity)
        }
    }

    fun isValid(entity: Entity): Boolean {
        val p = mc.player ?: return false
        if (ExtraFilter.TEAMS in filter && EdPlayerUtil.isInTeam(entity)) return false
        if (entity !is LivingEntity || (TargetFilter.DEAD !in targetOption && !entity.isAlive) || entity === p) return false
        if ((TargetFilter.INVISIBLE in targetOption || !entity.isInvisible) &&
            TargetFilter.PLAYERS in targetOption && entity is Player
        ) {
            if (ExtraFilter.FRIENDS in filter && EdPlayerUtil.isFriend(entity)) return false
            return !EdPlayerUtil.isBot(entity)
        }
        return (TargetFilter.MOBS in targetOption && EdPlayerUtil.isMob(entity)) ||
            (TargetFilter.ANIMALS in targetOption && EdPlayerUtil.isAnimal(entity))
    }

    fun shouldAttack(): Boolean = isActivationAllowed() && canReachTarget(target)

    private fun canReachTarget(entity: LivingEntity?): Boolean {
        if (entity == null || !shieldAllowsAttack(entity)) return false
        val range = getMaximumAttackRange()
        val point = visibleAimPoint(entity)
        return (point != null && EdCombatRaycast.canReachPoint(entity, point, range, false)) ||
            (throughWalls && wallReach() > 0.0 && EdPlayerUtil.distanceToBox(entity) <= wallReach())
    }

    fun canAttackTarget(entity: LivingEntity?): Boolean {
        val p = mc.player ?: return false
        if (entity == null || mc.level == null || !isActivationAllowed() || !isValid(entity) ||
            (!EdProtocol.isLegacyServer() && p.isUsingItem && !isUsingAuraBlock()) ||
            !shieldAllowsAttack(entity)
        ) return false
        val range = getMaximumAttackRange()
        var facing = EdRotationUtil.serverRotationArray()
        if (ModuleEdAutoGapple.running && ModuleEdAutoGapple.eating && rotation != null) {
            facing = rotation!!
        }
        val pending = floatArrayOf(
            RotationManager.currentRotation?.yaw ?: p.yRot,
            RotationManager.currentRotation?.pitch ?: p.xRot,
        )
        if (EdCombatRaycast.hitsTarget(entity, facing, range, false) ||
            EdCombatRaycast.hitsTarget(entity, pending, range, false)
        ) return true
        if (!throughWalls) return false
        if (Addon.RAY_CAST in addons) {
            return EdCombatRaycast.hitsTarget(entity, facing, wallReach(), true) ||
                EdCombatRaycast.hitsTarget(entity, pending, wallReach(), true)
        }
        val vis = visibleAimPoint(entity)
        return (vis != null && EdCombatRaycast.canReachPoint(entity, vis, range, false)) ||
            (wallReach() > 0.0 && EdPlayerUtil.distanceToBox(entity) <= wallReach())
    }

    fun isActivationAllowed(): Boolean {
        val p = mc.player ?: return false
        if (p.isSpectator || !p.isAlive ||
            (!EdProtocol.isLegacyServer() && p.isUsingItem && !isUsingAuraBlock()) ||
            (noBlink && ModuleBlink.running) ||
            (noInventory && mc.gui.screen() is AbstractContainerScreen<*>) ||
            (noScaffold && ModuleScaffold.running) ||
            (noBedNuker && ModuleFucker.running)
        ) return false
        val held = p.mainHandItem
        if (held.has(DataComponents.PIERCING_WEAPON)) return false
        val weapon = EdInventory.isSword(held) || EdInventory.isAxe(held) ||
            held.`is`(Items.TRIDENT) || held.`is`(Items.MACE)
        return (!weaponOnly || weapon) &&
            (!clickOnly || (mc.isWindowActive && mc.gui.screen() == null && mc.options.keyAttack.isDown))
    }

    private fun shieldAllowsAttack(entity: LivingEntity): Boolean {
        val p = mc.player ?: return false
        return shieldPolicy == ShieldPolicy.ATTACK || !wouldShieldBlock(entity) ||
            (shieldPolicy == ShieldPolicy.AXE_ONLY && EdInventory.isAxe(p.mainHandItem))
    }

    private fun wallReach(): Double = min(getMaximumAttackRange(), wallAttackRange.toDouble())

    fun getMaximumAttackRange(): Double {
        val swingRng = attackRange.toDouble()
        val p = mc.player ?: return min(swingRng, 3.0)
        val hitRange = min(swingRng, p.entityInteractionRange())
        return if (ModuleReach.running) {
            max(hitRange, ModuleReach.entity.interactionRange.toDouble())
        } else {
            hitRange
        }
    }

    fun getSwingRange(): Double = max(attackRange.toDouble(), getMaximumAttackRange())

    fun shouldBlock(): Boolean {
        val t = target ?: return false
        if (mc.player == null) return false
        return EdPlayerUtil.distanceToBox(t) <= blockRange &&
            (autoBlock == AutoBlockMode.FAKE || EdProtocol.isLegacyServer() && isHoldingSword() ||
                !EdProtocol.isLegacyServer() && modernBlockingHand() != null)
    }

    private fun resetAimState(resetTurn: Boolean) {
        combatGeneration++
        aimEntity = null
        aimEntityPosition = null
        prevRotation = null
        rotation = null
        currentVec = null
        if (resetTurn) {
            ednYawJitter = 0f
            ednPitchJitter = 0f
        }
        yawNoise = 0f
        pitchNoise = 0f
        yawRemainder = 0f
        pitchRemainder = 0f
        noiseTicks = 0
    }

    private fun pauseCombat() {
        if (mc.player != null) {
            unblock()
            releaseBlockKey()
        } else {
            isBlocking = false
            modernBlockHand = null
            modernBlockStack = ItemStack.EMPTY
            blockKeyHeld = false
        }
        if (blinked) {
            EdBlink.dispatch()
            EdBlink.blinking = false
            blinked = false
        }
        target = null
        renderBlocking = false
        clicks = 0
        blinkTicks = 0
        nextClickAt = 0L
        resetAimState(true)
    }

    private fun preferredAimPoint(entity: LivingEntity): Vec3 {
        val p = mc.player!!
        val box = entity.boundingBox
        var point = when (aimMode) {
            AimPosition.HEAD -> entity.position().add(0.0, entity.eyeHeight.toDouble(), 0.0)
            AimPosition.TORSO -> entity.position().add(0.0, entity.bbHeight * 0.75, 0.0)
            AimPosition.LEGS -> entity.position().add(0.0, entity.bbHeight * 0.3, 0.0)
            AimPosition.TEST -> Vec3(entity.x, Mth.clamp(p.getEyePosition(1.0f).y, box.minY + 0.1, box.maxY - 0.1), entity.z)
            AimPosition.NEAREST -> EdRotationUtil.getBestHitVec(entity)
        }
        if (smartVec && aimEntity === entity && currentVec != null && aimEntityPosition != null) {
            point = currentVec!!.add(entity.position().subtract(aimEntityPosition!!))
        }
        if (heuristics) point = EdRotationUtil.heuristics(entity, point)
        if (inRange) {
            val lo = entity.y + entity.eyeHeight * min(minAimRange, maxAimRange)
            val hi = entity.y + entity.eyeHeight * max(minAimRange, maxAimRange)
            point = Vec3(point.x, Mth.clamp(point.y, lo, hi), point.z)
        }
        return EdCombatRaycast.clampToBox(box, point)
    }

    private fun visibleAimPoint(entity: LivingEntity): Vec3? {
        if (!aimPoints.containsKey(entity.id)) {
            val preferred = preferredAimPoint(entity)
            val sample = !throughWalls || bruteforce
            val atk = getMaximumAttackRange()
            val search = max(max(searchRange.toDouble(), rotationRange.toDouble()), atk)
            val point = if (sample) {
                EdCombatRaycast.findVisiblePoint(entity, preferred, atk, search)
            } else if (EdCombatRaycast.canReachPoint(entity, preferred, search, false)) {
                preferred
            } else null
            aimPoints[entity.id] = point
        }
        return aimPoints[entity.id]
    }

    private data class AimGeometry(val box: AABB, val point: Vec3)

    private fun aimGeometry(entity: LivingEntity, preferred: Vec3, range: Double): AimGeometry {
        val current = entity.boundingBox
        val fallback = AimGeometry(current, preferred)
        val dest = entity.position()
        if (!dest.x.isFinite() || !dest.y.isFinite() || !dest.z.isFinite()) return fallback
        val delta = dest.subtract(Vec3(entity.xo, entity.yo, entity.zo))
        if (delta.lengthSqr() < 1.0E-10) return fallback
        val latest = current.move(delta)
        if (!current.intersects(latest)) return fallback
        val common = current.intersect(latest)
        if (common.xsize <= 1.0E-6 || common.ysize <= 1.0E-6 || common.zsize <= 1.0E-6) return fallback
        var point = EdCombatRaycast.clampToBox(common, preferred.add(delta.scale(0.5)))
        if (!EdCombatRaycast.canReachPoint(common, point, range, throughWalls)) {
            point = EdCombatRaycast.findVisiblePoint(common, point, range, range) ?: return fallback
        }
        return AimGeometry(common, point)
    }

    private fun calcToEntity(entity: LivingEntity): FloatArray {
        if (!customRotationSetting && retroRotations != RetroRotMode.OFF) return retroRotation(entity)
        if (!customRotationSetting) return edlumenRotation(entity)

        var point = visibleAimPoint(entity) ?: preferredAimPoint(entity)
        val atk = getMaximumAttackRange()
        val range = if (EdCombatRaycast.canReachPoint(entity, point, atk, throughWalls)) atk
        else max(rotationRange.toDouble(), atk)
        val aim = aimGeometry(entity, point, range)
        point = aim.point
        currentVec = point
        aimEntity = entity
        aimEntityPosition = entity.position()

        val desired = EdRotationUtil.getRotations(point)
        val baseline = EdRotationUtil.serverRotationArray()
        desired[0] = baseline[0] + Mth.wrapDegrees(desired[0] - baseline[0])
        updateAimNoise()
        val varied = floatArrayOf(desired[0] + yawNoise, Mth.clamp(desired[1] + pitchNoise, -90f, 90f))
        var chosen = desired
        if (EdCombatRaycast.hitsTarget(aim.box, varied, range, throughWalls)) {
            chosen = varied
        } else {
            val pitchOnly = floatArrayOf(desired[0], varied[1])
            val yawOnly = floatArrayOf(varied[0], desired[1])
            if (EdCombatRaycast.hitsTarget(aim.box, pitchOnly, range, throughWalls)) chosen = pitchOnly
            else if (EdCombatRaycast.hitsTarget(aim.box, yawOnly, range, throughWalls)) chosen = yawOnly
        }
        if (!randomize && smartRotation && prevRotation != null &&
            EdCombatRaycast.hitsTarget(aim.box, prevRotation, range, throughWalls)
        ) {
            chosen = prevRotation!!.copyOf()
        }
        chosen[1] = Mth.clamp(chosen[1], -90f, 90f)
        return EdRotationUtil.smoothStep(
            baseline = baseline,
            target = chosen,
            mode = smoothMode.tag,
            minYawSpeed = minYawRotSpeed,
            maxYawSpeed = maxYawRotSpeed,
            minPitchSpeed = minPitchRotSpeed,
            maxPitchSpeed = maxPitchRotSpeed,
            p0 = bezierP0, p1 = bezierP1, p2 = bezierP2, p3 = bezierP3,
            p4 = bezierP4, p5 = bezierP5, p6 = bezierP6, p7 = bezierP7,
            elasticity = elasticity,
            dampingFactor = dampingFactor,
            rng = aimRandom,
        )
    }

    private fun retroRotation(e: LivingEntity): FloatArray {
        val p = mc.player!!
        if (e !== retroRotTarget) {
            retroRotTarget = e
            retroRotTick = -1
        }
        retroRotTick++
        val baseline = EdRotationUtil.serverRotationArray()
        val x = e.x + (e.x - e.xo) - p.x
        val y = e.y - 3.4 + e.eyeHeight - p.y + p.eyeHeight
        val z = e.z + (e.z - e.zo) - p.z
        val dist = hypot(x, z)
        val targetYaw = if (dist > 1.0E-7) Math.toDegrees(atan2(-x, z)).toFloat() else baseline[0]
        var targetPitch = (-Math.toDegrees(atan2(y, dist))).toFloat()
        if (retroRotations == RetroRotMode.VULCAN) {
            if (p.y < e.y) targetPitch = 0.05f
            if (e.y + 1.0 > p.y + p.eyeHeight) {
                targetPitch = (-Math.toDegrees(atan2(e.y - 3.3 + e.eyeHeight - p.y + 1.0, dist))).toFloat()
            }
        }
        var desired = floatArrayOf(baseline[0] + Mth.wrapDegrees(targetYaw - baseline[0]), Mth.clamp(targetPitch, -90f, 90f))
        var point = visibleAimPoint(e)
        val atk = getMaximumAttackRange()
        val range = if (point != null && EdCombatRaycast.canReachPoint(e, point, atk, throughWalls)) atk
        else max(rotationRange.toDouble(), atk)
        if (point == null) point = EdCombatRaycast.clampToBox(e.boundingBox, e.eyePosition)
        val aim = aimGeometry(e, point, range)
        if (!EdCombatRaycast.hitsTarget(aim.box, desired, range, throughWalls)) {
            desired = EdRotationUtil.getRotations(aim.point)
            desired[0] = baseline[0] + Mth.wrapDegrees(desired[0] - baseline[0])
        }
        val minF = -retroRandom.nextFloat() * 10.0f
        val maxF = retroRandom.nextFloat() * 5.0f
        val rf = minF + retroRandom.nextFloat() * (maxF - minF)
        val varied = floatArrayOf(desired[0], Mth.clamp(desired[1] - rf, -90f, 90f))
        if (EdCombatRaycast.hitsTarget(aim.box, varied, range, throughWalls)) desired = varied
        val limited = floatArrayOf(
            baseline[0] + Mth.clamp(Mth.wrapDegrees(desired[0] - baseline[0]), -rotationSpeed, rotationSpeed),
            Mth.clamp(baseline[1] + Mth.clamp(desired[1] - baseline[1], -rotationSpeed, rotationSpeed), -90f, 90f),
        )
        val result = quantizeVisibleRotation(aim.box, baseline, limited, range)
        if (abs(result[0] - baseline[0]) >= 40.0f) retroRotTick = -2
        return result
    }

    private fun edlumenRotation(entity: LivingEntity): FloatArray {
        val baseline = EdRotationUtil.serverRotationArray()
        val atk = getMaximumAttackRange()
        val aimRange = max(rotationRange.toDouble(), atk)
        var point = edlumenAimPoint(entity, aimRange)
        val range = if (EdCombatRaycast.canReachPoint(entity, point, atk, throughWalls)) atk else aimRange
        val aim = aimGeometry(entity, point, range)
        point = aim.point
        currentVec = point
        aimEntity = entity
        aimEntityPosition = entity.position()

        val raw = EdRotationUtil.getRotations(point)
        raw[0] = baseline[0] + Mth.wrapDegrees(raw[0] - baseline[0])
        raw[1] = Mth.clamp(raw[1], -90f, 90f)
        ednYawJitter += aimRandom.nextFloat() - 0.5f
        ednPitchJitter += (aimRandom.nextFloat() - 0.5f) * 2.0f
        var desired = floatArrayOf(raw[0] + ednYawJitter, Mth.clamp(raw[1] + ednPitchJitter, -90f, 90f))
        if (!EdCombatRaycast.hitsTarget(aim.box, desired, range, throughWalls)) {
            ednYawJitter = 0f
            ednPitchJitter = 0f
            desired = raw
        }
        val yawStep = Mth.clamp(Mth.wrapDegrees(desired[0] - baseline[0]), -rotationSpeed, rotationSpeed)
        val pitchStep = Mth.clamp(desired[1] - baseline[1], -rotationSpeed, rotationSpeed)
        val limited = floatArrayOf(baseline[0] + yawStep, Mth.clamp(baseline[1] + pitchStep, -90f, 90f))
        return quantizeVisibleRotation(aim.box, baseline, limited, range)
    }

    private fun edlumenAimPoint(entity: LivingEntity, range: Double): Vec3 {
        val p = mc.player!!
        val lvl = mc.level!!
        val eye = entity.eyePosition
        val aim = if (lvl.getBlockState(BlockPos.containing(eye)).`is`(Blocks.COBWEB)) {
            entity.position().add(0.0, entity.bbHeight * 0.3, 0.0)
        } else eye
        if (EdCombatRaycast.hitsTarget(entity, EdRotationUtil.getRotations(aim), range, throughWalls)) return aim
        val box = entity.boundingBox
        val from = p.eyePosition
        val x = Mth.clamp(from.x, box.minX + 0.05, box.maxX - 0.05)
        val z = Mth.clamp(from.z, box.minZ + 0.05, box.maxZ - 0.05)
        val h = box.maxY - box.minY
        for (frac in doubleArrayOf(0.75, 0.5, 0.3, 0.1)) {
            val y = box.minY + h * frac
            val near = Vec3(x, y, z)
            if (EdCombatRaycast.hitsTarget(entity, EdRotationUtil.getRotations(near), range, throughWalls)) return near
            val center = Vec3(entity.x, y, entity.z)
            if (EdCombatRaycast.hitsTarget(entity, EdRotationUtil.getRotations(center), range, throughWalls)) return center
        }
        return EdCombatRaycast.findVisiblePoint(entity, aim, getMaximumAttackRange(), range) ?: aim
    }

    private fun quantizeVisibleRotation(box: AABB, baseline: FloatArray, desired: FloatArray, range: Double): FloatArray {
        val input = floatArrayOf(desired[0] + yawRemainder, Mth.clamp(desired[1] + pitchRemainder, -90f, 90f))
        val quantized = EdRotationUtil.applyGCDFix(baseline, input)
        yawRemainder = Mth.wrapDegrees(input[0] - quantized[0])
        pitchRemainder = input[1] - quantized[1]
        if (!EdCombatRaycast.hitsTarget(box, desired, range, throughWalls) ||
            EdCombatRaycast.hitsTarget(box, quantized, range, throughWalls)
        ) return quantized
        val step = EdRotationUtil.sensitivityStep().toFloat()
        var best: FloatArray? = null
        var score = Double.POSITIVE_INFINITY
        val yawCounts = ((quantized[0] - baseline[0]) / step).roundToInt()
        val pitchCounts = ((quantized[1] - baseline[1]) / step).roundToInt()
        for (dy in -1..1) {
            for (dp in -1..1) {
                val cand = floatArrayOf(
                    EdRotationUtil.applySensitivityCounts(baseline[0], yawCounts + dy),
                    Mth.clamp(EdRotationUtil.applySensitivityCounts(baseline[1], pitchCounts + dp), -90f, 90f),
                )
                if (EdCombatRaycast.hitsTarget(box, cand, range, throughWalls)) {
                    val err = Mth.wrapDegrees(cand[0] - desired[0]).toDouble().pow(2.0) +
                        (cand[1] - desired[1]).toDouble().pow(2.0)
                    if (err < score) {
                        best = cand
                        score = err
                    }
                }
            }
        }
        if (best != null) {
            yawRemainder = 0f
            pitchRemainder = 0f
            return best
        }
        return if (EdCombatRaycast.hitsTarget(box, baseline, range, throughWalls)) baseline.copyOf() else quantized
    }

    private fun updateAimNoise() {
        if (!randomize) {
            yawNoise = 0f
            pitchNoise = 0f
            return
        }
        if (--noiseTicks <= 0) {
            noiseTicks = 4 + aimRandom.nextInt(7)
            var ys = noiseStrength
            var ps = ys * 0.65f
            if (randomizerot == RandomizeRotMode.RANDOM) {
                ys = yawStrength
                ps = pitchStrength
            } else if (randomizerot == RandomizeRotMode.ADVANCED) {
                ys = if (RandomAddon.RANDOMIZE in rdadvanceaddons) yawStrengthAddon else 0f
                ps = if (RandomAddon.RANDOMIZE in rdadvanceaddons) pitchStrengthAddon else 0f
            }
            noiseGoalYaw = (aimRandom.nextFloat() * 2.0f - 1.0f) * ys
            noiseGoalPitch = (aimRandom.nextFloat() * 2.0f - 1.0f) * ps
        }
        var yg = noiseGoalYaw
        var pg = noiseGoalPitch
        if (randomizerot == RandomizeRotMode.ADVANCED && RandomAddon.SIN_COS in rdadvanceaddons) {
            val phase = System.nanoTime() * 1.0E-9 * frequency
            yg += sin(phase).toFloat() * xStrengthAimPattern
            pg += cos(phase * 0.83).toFloat() * yStrengthAimPattern
        }
        yawNoise += (yg - yawNoise) * 0.22f
        pitchNoise += (pg - pitchNoise) * 0.22f
    }
}
