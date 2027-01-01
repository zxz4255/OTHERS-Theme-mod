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
package net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura

import net.ccbluex.liquidbounce.additions.realSelectedSlot
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.EventState
import net.ccbluex.liquidbounce.event.events.InputHandleEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.PlayerNetworkMovementTickEvent
import net.ccbluex.liquidbounce.event.events.PlayerTickEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.misc.FriendManager
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.misc.antibot.ModuleAntiBot
import net.ccbluex.liquidbounce.features.module.modules.movement.ModuleKrsTargetStrafe
import net.ccbluex.liquidbounce.features.module.modules.movement.noslow.ModuleNoSlow
import net.ccbluex.liquidbounce.injection.mixins.minecraft.client.MinecraftAccessor
import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.aiming.RotationTarget
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.aiming.features.MovementCorrection
import net.ccbluex.liquidbounce.utils.block.SwingMode
import net.ccbluex.liquidbounce.utils.client.SilentHotbar
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.combat.EntityTaggingManager
import net.ccbluex.liquidbounce.utils.combat.EntityTargetClassification
import net.ccbluex.liquidbounce.utils.kotlin.Priority
import net.ccbluex.liquidbounce.utils.network.sendPacketSilently
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket
import net.minecraft.network.protocol.game.ServerboundChatPacket
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket
import net.minecraft.network.protocol.game.ServerboundInteractPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemUseAnimation
import net.minecraft.world.item.ShieldItem
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.ArrayDeque
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 1:1 standalone port of Krs `KillAura` (`https://github.com/Aspw-w/Krs`), preserving 100% of Krs's target selection,
 * smart hitbox grid raycast, AimHistory recorded flick replay, GCD normalization, 4 APS modes, 3 Swing Order modes,
 * all 18 AutoBlock modes (including TimedBlockHandler Lag1-Lag4), Shield Breaker, Projectiles, A* / Wurst / Random TP,
 * multi-tick PendingTeleportSequence, and Krs PathLines visualizations.
 */
@Suppress("TooManyFunctions", "LargeClass", "CyclomaticComplexMethod", "MagicNumber")
object ModuleKrsKillAura : ClientModule(
    "KrsKillAura",
    ModuleCategories.COMBAT,
    aliases = listOf("KrsAura"),
) {

    enum class TargetModeChoice(override val tag: String) : Tagged {
        SINGLE("Single"),
        MULTI("Multi"),
    }

    enum class ApsModeChoice(override val tag: String) : Tagged {
        COOLDOWN("Cooldown"),
        RANDOMIZED_CPS("Randomized CPS"),
        HURT_MATH("Hurt Math"),
        NO_DELAY("No Delay"),
    }

    enum class SwingOrderChoice(override val tag: String) : Tagged {
        OLD_1_8("1.8"),
        MODERN_1_9("1.9.x"),
        NO_ORDER("No Order"),
    }

    enum class AutoBlockChoice(override val tag: String, val key: String) : Tagged {
        VANILLA("Vanilla", "vanilla"),
        BLINK1("Blink1", "blink1"),
        HYPIXEL_NCP("Hypixel NCP", "hypixel ncp"),
        LAG1("Lag1", "lag1"),
        LAG2("Lag2", "lag2"),
        LAG3("Lag3", "lag3"),
        LAG4("Lag4", "lag4"),
        SWAP("Swap", "swap"),
        LEGIT("Legit", "legit"),
        INTERACT1("Interact1", "interact1"),
        INTERACT2("Interact2", "interact2"),
        BASIC("Basic", "basic"),
        SPOOF("Spoof", "spoof"),
        DELAYED("Delayed", "delayed"),
        POST_ATTACK("Post Attack", "post attack"),
        OLD_1_8("1.8", "1.8"),
        OLD_1_8_FULL("1.8 Full", "1.8 full"),
        NO_ORDER("No Order", "no order"),
    }

    enum class PathFinderModeChoice(override val tag: String) : Tagged {
        RECONSTRUCT("Reconstruct"),
        LINEAR("Linear"),
    }

    // Core Targeting & Range Settings (100% Krs names, ranges & defaults)
    private val targetMode by enumChoice("TargetMode", TargetModeChoice.SINGLE)
    private val maxTargets by int("MaxTargets", 3, 2..10)
    private val targetRange by float("TargetRange", 4.0f, 0.0f..8.0f, "m")
    private val attackRange by float("AttackRange", 3.0f, 0.0f..6.0f, "m")

    // APS & Timing Settings
    private val apsMode by enumChoice("APSMode", ApsModeChoice.COOLDOWN)
    private val quickCooldown by boolean("QuickCooldown", true)
    private val maxCps by int("MaxCPS", 12, 1..20)
    private val minCps by int("MinCPS", 6, 1..20)
    private val swingOrderMode by enumChoice("SwingOrderMode", SwingOrderChoice.MODERN_1_9)

    // AutoBlock Settings
    private val autoBlockMode by enumChoice("AutoBlockMode", AutoBlockChoice.NO_ORDER)
    private val lagBlockTicks by int("LagBlockTicks", 1, 1..20)
    private val lagDelay by int("LagDelay", 150, 50..1000, "ms")

    // Rotation Settings
    private val rotations by boolean("Rotations", true)
    private val undetectableRotating by boolean("UndetectableRotating", false)
    private val maxRotationSpeed by float("MaxRotationSpeed", 60.0f, 1.0f..180.0f)
    private val minRotationSpeed by float("MinRotationSpeed", 40.0f, 1.0f..180.0f)
    private val noHitCheck by boolean("NoHitCheck", false)

    // Filtering, Swing, Prediction & Shield
    private val throughWalls by boolean("ThroughWalls", true)
    private val onlyPlayers by boolean("OnlyPlayers", false)
    private val visualSwing by boolean("VisualSwing", false)
    private val additionalParticles by boolean("AdditionalParticles", true)
    private val targetPrediction by boolean("TargetPrediction", true)
    private val targetPredictionLines by boolean("TargetPredictionLines", false)
    private val shieldBreaker by boolean("ShieldBreaker", false)

    // Projectiles
    private val projectiles by boolean("Projectiles", false)
    private val snowballsAndEggs by boolean("SnowballsAndEggs", true)
    private val fishingRod by boolean("FishingRod", true)
    private val bow by boolean("Bow", true)
    private val projectileRange by float("ProjectileRange", 20.0f, 6.0f..50.0f, "m")
    private val bowCharge by int("BowCharge", 6, 3..20, "ticks")

    // Teleportation (TP Reach / Wurst TP / Random TP)
    private val tpReach by boolean("TPReach", false)
    private val tpIgnoreVoidTargets by boolean("TPIgnoreVoidTargets", false)
    private val wurstTpReach by boolean("WurstTPReach", false)
    private val randomTp by boolean("RandomTP", false)
    private val wurstRandomTp by boolean("WurstRandomTP", false)
    private val tpExtendedReach by float("TPExtendedReach", 40.0f, 0.0f..200.0f, "m")
    private val adaptiveTpTicks by boolean("AdaptiveTPTicks", true)
    private val tpTicks by int("TPTicks", 0, 0..60, "tick")
    private val tpBack by boolean("TPBack", true)
    private val tpOnGroundPacket by boolean("TPOnGroundPacket", true)
    private val tpLines by boolean("TPLines", false)
    private val pathFinderMode by enumChoice("PathFinderMode", PathFinderModeChoice.RECONSTRUCT)
    private val linearSteps by int("LinearSteps", 5, 1..10)
    private val verticalPassThrough by boolean("VerticalPassThrough", false)
    private val maxVerticalRange by int("MaxVerticalRange", 5, 2..5)

    // Prefer Target ID
    private val preferTargetId by text("PreferTargetID", "1zun4")

    // Integrated Krs Target Strafe settings (synced with ModuleKrsTargetStrafe)
    private val targetStrafe by boolean("TargetStrafe", false)
    private val strafeDistance by float("StrafeDistance", 1.0f, 0.3f..8.0f, "m")
    private val strafeJumpOnly by boolean("StrafeJumpOnly", true)
    private val strafeTargetPrediction by boolean("StrafeTargetPrediction", true)
    private val strafeRing by boolean("StrafeRing", false)

    internal val targetStrafeEnabled: Boolean get() = targetStrafe
    internal val strafeDistanceValue: Float get() = strafeDistance
    internal val strafeJumpOnlyValue: Boolean get() = strafeJumpOnly
    internal val strafeTargetPredictionValue: Boolean get() = strafeTargetPrediction
    internal val strafeRingValue: Boolean get() = strafeRing

    // Constants from Krs KillAura
    private const val SMART_ROTATION_DIVISIONS = 32
    private const val RANDOM_TP_ATTEMPTS = 24
    private const val RANDOM_TP_COLLISION_MARGIN = 0.05
    private const val WURST_TP_MAX_SEGMENT = 9.5
    private const val WURST_TP_SWEEP_STEP = 0.25
    private const val WURST_TP_REACH_RADIUS_MARGIN = 0.25
    private const val WURST_TP_REACH_ANGLE_STEPS = 8
    private const val WURST_TP_REACH_ANGLE_STEP = PI / WURST_TP_REACH_ANGLE_STEPS
    private const val WURST_TP_MAX_DESTINATIONS = 8
    private val RANDOM_TP_VERTICAL_OFFSETS = intArrayOf(0, 1, -1, 2, -2)
    private val PREDICTION_LINE_KEY = Any()
    private val SHIELD_BREAKER_SLOT_OWNER = Any()

    // Runtime state
    @JvmStatic
    var closestEntity: LivingEntity? = null
        private set

    @JvmStatic
    var isBlocking: Boolean = false
        private set

    @JvmStatic
    var isControllingRotation: Boolean = false
        private set

    private val multiTargets = ArrayList<LivingEntity>()
    private var lastAttackTime = 0L
    private var randomDelay = 0
    private var abTick = 0
    private var blockTick = 0
    private var wasBlocking = false
    private var wasPacketBlocking = false
    private var wasBlinking = false
    private var heldLegacyBlock = false
    private var timedBlockActive = false
    private var appliedAimLeadYaw = 0f
    private var appliedAimLeadPitch = 0f
    private var managedYaw = Float.NaN
    private var managedPitch = Float.NaN
    private var activeFlickPlan: KrsAimHistory.Plan? = null
    private var flickPlanGoalYaw = Float.NaN
    private var flickPlanGoalPitch = Float.NaN
    private var pendingShieldRestoreTick = -1
    private var wurstHoldYActive = false
    private var wurstHoldYValue = 0.0

    private var pendingTeleportSequence: PendingTeleportSequence? = null
    private var sendingTeleportSequencePacket = false

    private val timedBlock = TimedBlockHandler()
    private val projectileController = KrsKillAuraProjectiles(
        rotationApplier = { yaw, pitch, speed, target ->
            stepAndSubmitRotation(yaw, pitch, speed, target, allowUndetectable = false)
        },
        rotationStopper = {
            clearManagedRotation()
        },
        currentRotationGetter = { player ->
            floatArrayOf(
                if (managedYaw.isFinite()) managedYaw else (RotationManager.currentRotation?.yaw ?: player.yRot),
                if (managedPitch.isFinite()) managedPitch else (RotationManager.currentRotation?.pitch ?: player.xRot),
            )
        },
        visualSwingSupplier = { false },
    )

    override val tag: String
        get() = targetMode.tag

    override fun onRegistration() {
        super.onRegistration()
        KrsPathLines.init()
        KrsAimHistory.init()
        KrsBlinkUtil.init()
    }

    override fun onEnabled() {
        resetRuntimeState(false)
    }

    override fun onDisabled() {
        cancelPendingTeleportSequence()
        projectileController.reset(true)
        restoreShieldBreakerSlot(true)
        if (wasBlocking || heldLegacyBlock || wasPacketBlocking) {
            resetPacketUnblocking()
        } else if (wasBlinking) {
            KrsBlinkUtil.sync(true, true)
            KrsBlinkUtil.stopBlink()
            wasBlinking = false
        }
        timedBlock.reset(autoBlockMode.key)
        clearManagedRotation()
        KrsPathLines.hide(this, PREDICTION_LINE_KEY)
        resetRuntimeState(true)
    }

    @JvmStatic
    fun isVisualBlockingActive(entity: LivingEntity?): Boolean {
        val player = mc.player ?: return false
        if (entity !== player || !running) return false
        return (isBlocking || wasBlocking || wasPacketBlocking || heldLegacyBlock || timedBlockActive) &&
            isSwordStack(player.mainHandItem)
    }

    @JvmStatic
    fun isSendingSpreadTeleportPacket(): Boolean =
        running && pendingTeleportSequence != null && sendingTeleportSequencePacket

    @JvmStatic
    fun shouldSuppressMovementDuringSpreadTeleport(): Boolean =
        running && pendingTeleportSequence != null && !sendingTeleportSequencePacket

    private fun resetRuntimeState(clearTarget: Boolean) {
        lastAttackTime = 0L
        randomDelay = 0
        abTick = 0
        blockTick = 0
        wasBlocking = false
        wasPacketBlocking = false
        wasBlinking = false
        heldLegacyBlock = false
        timedBlockActive = false
        isBlocking = false
        wurstHoldYActive = false
        clearAimLead()
        activeFlickPlan = null
        multiTargets.clear()
        if (clearTarget) {
            closestEntity = null
        }
    }

    private fun usesPacketTpReach(): Boolean = tpReach && !wurstTpReach
    private fun usesWurstTpReach(): Boolean = tpReach && wurstTpReach
    private fun usesPacketRandomTp(): Boolean = randomTp && !wurstRandomTp
    private fun usesWurstRandomTp(): Boolean = randomTp && wurstRandomTp

    private fun getRealTargetReach(): Double {
        return if (tpReach) max(targetRange.toDouble(), tpExtendedReach.toDouble()) else targetRange.toDouble()
    }

    private fun isSwordStack(stack: ItemStack): Boolean =
        !stack.isEmpty && stack.`is`(ItemTags.SWORDS)

    internal fun isEnemy(entity: Entity?, playersOnly: Boolean = this.onlyPlayers): Boolean {
        val player = mc.player ?: return false
        if (entity !is LivingEntity || entity === player || entity is ArmorStand) return false
        if (!entity.isAlive || entity.isDeadOrDying || entity.isRemoved || entity.isSpectator) return false
        if (playersOnly && entity !is Player) return false
        if (FriendManager.isFriend(entity)) return false
        if (ModuleAntiBot.isBot(entity)) return false
        val tagInfo = EntityTaggingManager.getTag(entity).targetingInfo
        if (tagInfo.isFriend || tagInfo.classification !== EntityTargetClassification.TARGET) return false
        return true
    }

    internal fun findNearestEnemy(maxRange: Double, playersOnly: Boolean): LivingEntity? {
        val player = mc.player ?: return null
        val level = mc.level ?: return null
        val eye = player.eyePosition
        val maxSq = maxRange * maxRange
        var best: LivingEntity? = null
        var bestSq = maxSq

        for (entity in level.entitiesForRendering()) {
            if (!isEnemy(entity, playersOnly)) continue
            val living = entity as LivingEntity
            val sq = living.boundingBox.distanceToSqr(eye)
            if (sq <= bestSq) {
                bestSq = sq
                best = living
            }
        }
        return best
    }

    private fun isPreferredTarget(entity: LivingEntity): Boolean {
        val pref = preferTargetId.trim()
        if (pref.isEmpty()) return false
        val name = if (entity is Player) entity.gameProfile.name else entity.name.string
        return name.equals(pref, ignoreCase = true)
    }

    private data class TargetCandidate(
        val entity: LivingEntity,
        val squaredDistance: Double,
        val preferred: Boolean,
    ) : Comparable<TargetCandidate> {
        override fun compareTo(other: TargetCandidate): Int {
            if (preferred != other.preferred) {
                return if (preferred) -1 else 1
            }
            val playerPriority = (entity is Player).compareTo(other.entity is Player)
            if (playerPriority != 0) {
                return -playerPriority
            }
            return squaredDistance.compareTo(other.squaredDistance)
        }
    }

    private fun collectTargets(player: LocalPlayer) {
        closestEntity = null
        multiTargets.clear()

        val level = mc.level ?: return
        val maxReach = getRealTargetReach()
        val maxReachSq = maxReach * maxReach
        val baseTargetSq = (targetRange.toDouble()) * (targetRange.toDouble())
        val eye = player.eyePosition
        val candidates = ArrayList<TargetCandidate>()

        for (entity in level.entitiesForRendering()) {
            if (!isEnemy(entity, onlyPlayers)) continue
            val living = entity as LivingEntity
            val distSq = living.boundingBox.distanceToSqr(eye)
            if (distSq > maxReachSq) continue

            if (!throughWalls && distSq <= baseTargetSq && !player.hasLineOfSight(living)) {
                continue
            }

            if (tpReach && tpIgnoreVoidTargets && distSq > baseTargetSq && KrsPathFinder.isFallingToVoid(living)) {
                continue
            }

            candidates.add(TargetCandidate(living, distSq, isPreferredTarget(living)))
        }

        if (candidates.isEmpty()) return
        candidates.sort()

        closestEntity = candidates[0].entity
        if (targetMode == TargetModeChoice.MULTI) {
            val limit = min(maxTargets, candidates.size)
            for (i in 0 until limit) {
                multiTargets.add(candidates[i].entity)
            }
        }
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        cancelPendingTeleportSequence()
        projectileController.reset(false)
        timedBlock.reset(autoBlockMode.key)
        if (wasBlinking) {
            KrsBlinkUtil.sync(false, false)
            KrsBlinkUtil.stopBlink()
            wasBlinking = false
        }
        clearManagedRotation()
        resetRuntimeState(true)
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (event.origin == TransferOrigin.INCOMING) {
            if (event.packet is ClientboundPlayerPositionPacket && pendingTeleportSequence != null) {
                cancelPendingTeleportSequence()
            }
            return@handler
        }

        if (event.origin == TransferOrigin.OUTGOING) {
            val mode = autoBlockMode.key
            if (TimedBlockHandler.isMode(mode)) {
                if (timedBlock.handleOutgoing(event.packet, mode, closestEntity != null)) {
                    event.cancelEvent()
                }
            }
        }
    }

    @Suppress("unused")
    private val inputHandleHandler = handler<InputHandleEvent> {
        timedBlock.releaseDuePackets()
        if (pendingTeleportSequence != null && mc.player != null) {
            // Suppress vanilla clicks during active multi-tick spread teleport
            mc.options.keyAttack.clickCount = 0
        }
    }

    @Suppress("unused")
    private val playerTickHandler = handler<PlayerTickEvent> {
        val player = mc.player ?: return@handler
        if (mc.level == null || mc.gameMode == null) return@handler

        timedBlock.releaseDuePackets()

        if (pendingShieldRestoreTick >= 0 && player.tickCount > pendingShieldRestoreTick) {
            restoreShieldBreakerSlot(false)
        }

        if (wurstHoldYActive) {
            val dm = player.deltaMovement
            if (dm.y < 0.0) {
                player.setDeltaMovement(dm.x, 0.0, dm.z)
            }
            wurstHoldYActive = false
        }
    }

    @Suppress("unused")
    private val motionHandler = handler<PlayerNetworkMovementTickEvent> { event ->
        val player = mc.player ?: return@handler
        val level = mc.level ?: return@handler
        if (mc.gameMode == null) return@handler

        if (event.state == EventState.POST) {
            val currentMode = autoBlockMode.key
            if (currentMode == "post attack" && closestEntity != null && wasBlocking) {
                val rot = currentEffectiveRotation(player)
                sendUseItemAutoBlock(rot[0], rot[1])
            }
            return@handler
        }

        // PRE motion
        timedBlock.releaseDuePackets()

        // Advance active spread-teleport sequence if running
        if (pendingTeleportSequence != null) {
            advancePendingTeleportSequence()
            return@handler
        }

        collectTargets(player)

        // Update Target Prediction Lines
        val primary = closestEntity
        if (targetPrediction && targetPredictionLines && primary != null) {
            val vx = primary.x - primary.xo
            val vy = if (primary.onGround()) 0.0 else primary.y - primary.yo
            val vz = primary.z - primary.zo
            if (vx * vx + vy * vy + vz * vz > 1.0E-4) {
                val pts = ArrayList<Vec3>(6)
                for (step in 1..6) {
                    pts.add(primary.position().add(vx * step, vy * step, vz * step))
                }
                KrsPathLines.show(this, PREDICTION_LINE_KEY, primary.position(), pts, KrsPathLines.KILL_AURA_PREDICTION)
            } else {
                KrsPathLines.hide(this, PREDICTION_LINE_KEY)
            }
        } else {
            KrsPathLines.hide(this, PREDICTION_LINE_KEY)
        }

        val rotSpeed = randomRotationSpeed()

        // Projectiles when no melee target is in attack range
        if (projectiles) {
            val usedProjectile = projectileController.tick(
                throwables = snowballsAndEggs,
                bow = bow,
                rod = fishingRod,
                range = projectileRange.toDouble(),
                chargeTicks = bowCharge,
                meleeReach = attackRange.toDouble(),
                onlyPlayers = onlyPlayers,
                throughWalls = throughWalls,
                rotationSpeed = rotSpeed,
            )
            if (usedProjectile) {
                if (closestEntity == null) {
                    closestEntity = projectileController.activeTarget
                }
                return@handler
            }
        } else {
            projectileController.reset(true)
        }

        val target = closestEntity
        val currentMode = autoBlockMode.key

        if (target == null) {
            handleNoTarget(currentMode)
            return@handler
        }

        val eye = player.eyePosition
        val targetDistSq = target.boundingBox.distanceToSqr(eye)
        val targetDist = sqrt(targetDistSq)
        val baseAttackReach = attackRange.toDouble()
        val baseAttackReachSq = baseAttackReach * baseAttackReach
        val maxAimReach = if (tpReach) getRealTargetReach() else max(targetRange.toDouble(), baseAttackReach)

        // Timed Lag1-Lag4 AutoBlock modes
        val isTimedLagMode = TimedBlockHandler.isMode(currentMode)
        if (isTimedLagMode) {
            val shouldTimedBlock = timedBlock.shouldBlock(true, targetDist, targetRange)
            timedBlockActive = shouldTimedBlock
            isBlocking = shouldTimedBlock
            timedBlock.tick(currentMode, shouldTimedBlock, lagBlockTicks, lagDelay)
        } else if (timedBlockActive) {
            timedBlock.onNoTarget(currentMode)
            timedBlockActive = false
        }

        // Aim / Smart Rotation
        var canHitAtRotation: Boolean
        if (rotations) {
            val hitConfirmed = faceSmartRotation(
                target = target,
                rotationSpeed = rotSpeed,
                maxRange = maxAimReach,
                ignoreBlocks = throughWalls || tpReach,
            )
            canHitAtRotation = noHitCheck || hitConfirmed || (tpReach && targetDistSq > baseAttackReachSq)
        } else {
            clearManagedRotation()
            canHitAtRotation = true
        }

        val curRot = currentEffectiveRotation(player)
        val yaw = curRot[0]
        val pitch = curRot[1]

        val autoBlock = isAutoBlockMode(currentMode)
        val legacyAutoBlock = isLegacyAutoBlockMode(currentMode)
        val fullLegacyAutoBlock = skipsLegacyUnblock(currentMode)
        val canBlockNow = canAutoBlock(currentMode, targetDist <= targetRange.toDouble())
        isBlocking = isTimedLagMode && timedBlockActive || (canBlockNow && (autoBlock || currentMode == "vanilla" || currentMode == "blink1"))

        if (wasBlocking) {
            blockTick++
            if (!canBlockNow) {
                resetAutoBlock()
            } else if (shouldFinishAutoBlock(currentMode, target)) {
                finishAutoBlock(currentMode, yaw, pitch)
            } else {
                playVisualSwing(target)
                return@handler
            }
        }

        var attackReady = isAttackReadyForCycle(target, currentMode)
        var shieldBreakOnly = false
        if (!attackReady && canBreakShield(target)) {
            attackReady = true
            shieldBreakOnly = true
        }

        val withinEffectiveAttackRange = if (tpReach) {
            targetDistSq <= getRealTargetReach() * getRealTargetReach()
        } else {
            targetDistSq <= baseAttackReachSq
        }

        if (!withinEffectiveAttackRange) {
            if (autoBlock && canBlockNow && (!legacyAutoBlock || fullLegacyAutoBlock || hasLegacyBlockWindow(target))) {
                startAutoBlock(currentMode, yaw, pitch, target, false)
            }
            playVisualSwing(target)
            return@handler
        }

        if (autoBlock && canBlockNow && (!attackReady || !canHitAtRotation) &&
            (!legacyAutoBlock || (!attackReady && (fullLegacyAutoBlock || hasLegacyBlockWindow(target))))
        ) {
            startAutoBlock(currentMode, yaw, pitch, target, false)
            playVisualSwing(target)
            return@handler
        }

        if (canHitAtRotation && attackReady) {
            consumeAttackCooldownTimer()
            abTick++

            when (currentMode) {
                "vanilla" -> {
                    if (player.offhandItem.item is ShieldItem) {
                        mc.connection?.send(ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, yaw, pitch))
                    } else if (isSwordStack(player.mainHandItem) && !wasPacketBlocking) {
                        mc.connection?.send(ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, yaw, pitch))
                    }
                }

                "blink1" -> {
                    if (isSwordStack(player.mainHandItem) && abTick >= 1) {
                        KrsBlinkUtil.doBlink()
                        mc.connection?.send(ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, yaw, pitch))
                        wasBlinking = true
                    }
                }
            }

            val attackTargets = ArrayList<LivingEntity>(if (targetMode == TargetModeChoice.MULTI) multiTargets.size else 1)
            if (targetMode == TargetModeChoice.MULTI && multiTargets.isNotEmpty()) {
                val maxReachSq = if (tpReach) getRealTargetReach() * getRealTargetReach() else baseAttackReachSq
                for (t in multiTargets) {
                    if (t.boundingBox.distanceToSqr(eye) <= maxReachSq) {
                        attackTargets.add(t)
                    }
                }
            } else {
                attackTargets.add(target)
            }

            if (shieldBreakOnly) {
                attackTargets.removeIf { !canBreakShield(it) }
            } else if (shieldBreaker) {
                attackTargets.sortBy { canBreakShield(it) }
            }

            if (attackTargets.isEmpty()) {
                playVisualSwing(target)
                return@handler
            }

            if (startSpreadTeleportSequence(
                    attackTargets = attackTargets,
                    baseAttackReachSquared = baseAttackReachSq,
                    autoBlockMode = currentMode,
                    yaw = yaw,
                    pitch = pitch,
                    blockTarget = target,
                    canAutoBlock = canBlockNow,
                )
            ) {
                return@handler
            }

            for (atkTarget in attackTargets) {
                val sqDist = atkTarget.boundingBox.distanceToSqr(player.eyePosition)
                val needsExtendedTp = sqDist > baseAttackReachSq
                attackToEntity(atkTarget, needsExtendedTp, currentMode)
            }

            finishAttackCycle(currentMode, yaw, pitch, target, canBlockNow)
        } else {
            playVisualSwing(target)
        }
    }

    private fun handleNoTarget(currentMode: String) {
        cancelPendingTeleportSequence()
        restoreShieldBreakerSlot(false)
        clearManagedRotation()

        if (wasBlocking || heldLegacyBlock || wasPacketBlocking) {
            resetPacketUnblocking()
        } else if (currentMode == "blink1" && wasBlinking) {
            KrsBlinkUtil.sync(true, true)
            KrsBlinkUtil.stopBlink()
        }

        lastAttackTime = 0L
        randomDelay = 0
        abTick = 0
        blockTick = 0
        closestEntity = null
        clearAimLead()
        multiTargets.clear()
        wasBlinking = false
        wasBlocking = false
        timedBlockActive = false
        timedBlock.onNoTarget(currentMode)
        isBlocking = false
    }

    // =========================================================================
    // Smart Hitbox Grid Rotation + AimLead + AimHistory + GCD Normalization
    // =========================================================================

    private data class SmartRotationTarget(
        val point: Vec3,
        val yaw: Float,
        val pitch: Float,
    )

    private fun clearAimLead() {
        appliedAimLeadYaw = 0f
        appliedAimLeadPitch = 0f
    }

    private fun randomRotationSpeed(): Float {
        val lo = min(minRotationSpeed, maxRotationSpeed)
        val hi = max(minRotationSpeed, maxRotationSpeed)
        return if (hi - lo <= 1.0E-4f) lo else ThreadLocalRandom.current().nextFloat(lo, hi)
    }

    private fun currentEffectiveRotation(player: LocalPlayer): FloatArray {
        val yaw = if (managedYaw.isFinite()) managedYaw else (RotationManager.currentRotation?.yaw ?: player.yRot)
        val pitch = if (managedPitch.isFinite()) managedPitch else (RotationManager.currentRotation?.pitch ?: player.xRot)
        return floatArrayOf(yaw, pitch)
    }

    private fun clearManagedRotation() {
        isControllingRotation = false
        managedYaw = Float.NaN
        managedPitch = Float.NaN
        activeFlickPlan = null
        flickPlanGoalYaw = Float.NaN
        flickPlanGoalPitch = Float.NaN
    }

    private fun normalizeKrsRotation(yaw: Float, pitch: Float, refYaw: Float, refPitch: Float): FloatArray {
        val sens = mc.options.sensitivity().get()
        val f = sens * 0.6 + 0.2
        val gcd = (f * f * f * 8.0 * 0.15).toFloat()
        if (gcd <= 1.0E-6f) {
            return floatArrayOf(yaw, Mth.clamp(pitch, -90f, 90f))
        }
        val dy = Mth.wrapDegrees(yaw - refYaw)
        val dp = Mth.clamp(pitch, -90f, 90f) - refPitch
        val snappedYaw = refYaw + (dy / gcd).roundToInt() * gcd
        val snappedPitch = Mth.clamp(refPitch + (dp / gcd).roundToInt() * gcd, -90f, 90f)
        return floatArrayOf(snappedYaw, snappedPitch)
    }

    private fun stepAndSubmitRotation(
        goalYaw: Float,
        goalPitch: Float,
        rotationSpeed: Float,
        target: LivingEntity?,
        allowUndetectable: Boolean,
    ) {
        val player = mc.player ?: return
        val cur = currentEffectiveRotation(player)
        val fromYaw = cur[0]
        val fromPitch = cur[1]

        var nextYaw: Float
        var nextPitch: Float

        if (allowUndetectable && undetectableRotating && KrsAimHistory.hasEnoughHistory()) {
            val goalMoved = !flickPlanGoalYaw.isFinite() ||
                hypot(Mth.wrapDegrees(goalYaw - flickPlanGoalYaw), goalPitch - flickPlanGoalPitch) > 6.0f
            if (activeFlickPlan == null || !activeFlickPlan!!.hasNext() || goalMoved) {
                flickPlanGoalYaw = goalYaw
                flickPlanGoalPitch = goalPitch
                activeFlickPlan = KrsAimHistory.createPlan(
                    fromYaw,
                    fromPitch,
                    goalYaw,
                    goalPitch,
                    ::normalizeKrsRotation,
                )
            }
            val plan = activeFlickPlan
            if (plan != null && plan.hasNext()) {
                val stepped = plan.next()
                nextYaw = stepped[0]
                nextPitch = stepped[1]
            } else {
                val norm = normalizeKrsRotation(goalYaw, goalPitch, fromYaw, fromPitch)
                nextYaw = norm[0]
                nextPitch = norm[1]
            }
        } else {
            activeFlickPlan = null
            val dy = Mth.wrapDegrees(goalYaw - fromYaw)
            val dp = Mth.clamp(goalPitch, -90f, 90f) - fromPitch
            val dist = hypot(dy, dp)
            if (dist <= rotationSpeed || rotationSpeed >= 180f) {
                val norm = normalizeKrsRotation(goalYaw, goalPitch, fromYaw, fromPitch)
                nextYaw = norm[0]
                nextPitch = norm[1]
            } else {
                val ratio = rotationSpeed / dist
                val norm = normalizeKrsRotation(fromYaw + dy * ratio, fromPitch + dp * ratio, fromYaw, fromPitch)
                nextYaw = norm[0]
                nextPitch = norm[1]
            }
        }

        managedYaw = nextYaw
        managedPitch = nextPitch
        isControllingRotation = true

        RotationManager.setRotationTarget(
            RotationTarget(
                rotation = Rotation(nextYaw, nextPitch, isNormalized = true),
                entity = target,
                processors = emptyList(),
                ticksUntilReset = 2,
                resetThreshold = 1.0f,
                considerInventory = false,
                movementCorrection = MovementCorrection.SILENT,
            ),
            Priority.IMPORTANT_FOR_USAGE_2,
            this,
        )
    }

    private fun faceSmartRotation(
        target: LivingEntity,
        rotationSpeed: Float,
        maxRange: Double,
        ignoreBlocks: Boolean,
    ): Boolean {
        val player = mc.player ?: return false
        val cur = currentEffectiveRotation(player)
        val baseYaw = Mth.wrapDegrees(cur[0] - appliedAimLeadYaw)
        val basePitch = Mth.clamp(cur[1] - appliedAimLeadPitch, -90f, 90f)
        clearAimLead()

        var smart = findSmartRotationTarget(target, maxRange, ignoreBlocks, baseYaw, basePitch)
        if (smart != null && targetPrediction) {
            smart = applyAimLead(target, smart, maxRange, ignoreBlocks)
        }

        if (smart == null) {
            val fallback = rotationToPoint(player.eyePosition, target.boundingBox.center)
            stepAndSubmitRotation(fallback[0], fallback[1], rotationSpeed, target, allowUndetectable = true)
            val updated = currentEffectiveRotation(player)
            return canHitEntityAtRotation(target, updated[0], updated[1], maxRange, ignoreBlocks)
        }

        stepAndSubmitRotation(smart.yaw, smart.pitch, rotationSpeed, target, allowUndetectable = true)
        val updated = currentEffectiveRotation(player)
        return canHitEntityAtRotation(target, updated[0], updated[1], maxRange, ignoreBlocks)
    }

    private fun findSmartRotationTarget(
        target: Entity,
        maxRange: Double,
        ignoreBlocks: Boolean,
        refYaw: Float,
        refPitch: Float,
    ): SmartRotationTarget? {
        val player = mc.player ?: return null
        val eye = player.eyePosition
        val box = target.boundingBox
        val maxRangeSq = maxRange * maxRange

        // 1. Center first
        val center = box.center
        evaluateSmartPoint(target, eye, center, maxRange, maxRangeSq, ignoreBlocks)?.let { return it }

        var best: SmartRotationTarget? = null
        var bestAngleSq = Double.MAX_VALUE

        fun consider(pt: Vec3) {
            val cand = evaluateSmartPoint(target, eye, pt, maxRange, maxRangeSq, ignoreBlocks) ?: return
            val dy = Mth.wrapDegrees(cand.yaw - refYaw).toDouble()
            val dp = (cand.pitch - refPitch).toDouble()
            val angSq = dy * dy + dp * dp
            if (angSq < bestAngleSq) {
                bestAngleSq = angSq
                best = cand
            }
        }

        // 2. 6 Face centers
        val cx = (box.minX + box.maxX) * 0.5
        val cy = (box.minY + box.maxY) * 0.5
        val cz = (box.minZ + box.maxZ) * 0.5
        consider(Vec3(box.minX, cy, cz))
        consider(Vec3(box.maxX, cy, cz))
        consider(Vec3(cx, box.minY, cz))
        consider(Vec3(cx, box.maxY, cz))
        consider(Vec3(cx, cy, box.minZ))
        consider(Vec3(cx, cy, box.maxZ))
        if (best != null) return best

        // 3. 1/32 face boundary grid
        val step = 1.0 / SMART_ROTATION_DIVISIONS
        var uIdx = 0
        while (uIdx <= SMART_ROTATION_DIVISIONS) {
            val u = uIdx * step
            val x = Mth.lerp(u, box.minX, box.maxX)
            val y = Mth.lerp(u, box.minY, box.maxY)
            var vIdx = 0
            while (vIdx <= SMART_ROTATION_DIVISIONS) {
                val v = vIdx * step
                val yv = Mth.lerp(v, box.minY, box.maxY)
                val zv = Mth.lerp(v, box.minZ, box.maxZ)
                consider(Vec3(box.minX, yv, zv))
                consider(Vec3(box.maxX, yv, zv))
                consider(Vec3(x, box.minY, zv))
                consider(Vec3(x, box.maxY, zv))
                consider(Vec3(x, y, box.minZ))
                consider(Vec3(x, y, box.maxZ))
                vIdx += 4
            }
            uIdx += 4
        }

        return best
    }

    private fun evaluateSmartPoint(
        target: Entity,
        eye: Vec3,
        point: Vec3,
        maxRange: Double,
        maxRangeSq: Double,
        ignoreBlocks: Boolean,
    ): SmartRotationTarget? {
        if (eye.distanceToSqr(point) > maxRangeSq) return null
        val rot = rotationToPoint(eye, point)
        if (!canHitEntityAtRotation(target, rot[0], rot[1], maxRange, ignoreBlocks)) return null
        return SmartRotationTarget(point, rot[0], rot[1])
    }

    private fun applyAimLead(
        target: Entity,
        base: SmartRotationTarget,
        maxRange: Double,
        ignoreBlocks: Boolean,
    ): SmartRotationTarget {
        val player = mc.player ?: return base
        val relVx = (target.x - target.xo) - (player.x - player.xo)
        val relVy = (if (target.onGround()) 0.0 else target.y - target.yo) - (if (player.onGround()) 0.0 else player.y - player.yo)
        val relVz = (target.z - target.zo) - (player.z - player.zo)
        if (relVx * relVx + relVy * relVy + relVz * relVz <= 1.0E-5) return base

        val ledPoint = base.point.add(relVx, relVy, relVz)
        val ledRot = rotationToPoint(player.eyePosition, ledPoint)
        if (canHitEntityAtRotation(target, ledRot[0], ledRot[1], maxRange, ignoreBlocks)) {
            appliedAimLeadYaw = Mth.wrapDegrees(ledRot[0] - base.yaw)
            appliedAimLeadPitch = ledRot[1] - base.pitch
            return SmartRotationTarget(ledPoint, ledRot[0], ledRot[1])
        }
        return base
    }

    private fun rotationToPoint(eye: Vec3, point: Vec3): FloatArray {
        val dx = point.x - eye.x
        val dy = point.y - eye.y
        val dz = point.z - eye.z
        val yaw = Mth.wrapDegrees((atan2(dz, dx) * Mth.RAD_TO_DEG).toFloat() - 90f)
        val pitch = Mth.clamp(-(atan2(dy, hypot(dx, dz)) * Mth.RAD_TO_DEG).toFloat(), -90f, 90f)
        return floatArrayOf(yaw, pitch)
    }

    private fun canHitEntityAtRotation(
        target: Entity,
        yaw: Float,
        pitch: Float,
        maxRange: Double,
        ignoreBlocks: Boolean,
    ): Boolean {
        val player = mc.player ?: return false
        val level = mc.level ?: return false
        val eye = player.eyePosition
        val look = getLookVecFromRotations(yaw, pitch)
        val end = eye.add(look.scale(maxRange))
        val box = target.boundingBox.inflate(max(0.0, target.pickRadius.toDouble()))

        val hitPos = if (box.contains(eye)) eye else box.clip(eye, end).orElse(null) ?: return false
        val entityDistSq = eye.distanceToSqr(hitPos)
        if (entityDistSq > maxRange * maxRange) return false

        if (!ignoreBlocks) {
            val blockHit = level.clip(ClipContext(eye, hitPos, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
            if (blockHit.type != HitResult.Type.MISS && eye.distanceToSqr(blockHit.location) < entityDistSq - 1.0E-4) {
                return false
            }
        }
        return true
    }

    // =========================================================================
    // Attack Timing, Shield Breaker, Swing Order & Particles
    // =========================================================================

    private fun isAttackReady(target: Entity): Boolean {
        val player = mc.player ?: return false
        return when (apsMode) {
            ApsModeChoice.COOLDOWN -> player.getAttackStrengthScale(0f) >= (if (quickCooldown) 0.8f else 1.0f)
            ApsModeChoice.RANDOMIZED_CPS -> lastAttackTime == 0L || System.currentTimeMillis() - lastAttackTime >= randomDelay
            ApsModeChoice.NO_DELAY -> true
            ApsModeChoice.HURT_MATH -> target is LivingEntity && target.hurtTime <= 5
        }
    }

    private fun isAttackReadyForCycle(target: Entity, currentAutoBlockMode: String): Boolean {
        if (currentAutoBlockMode == TimedBlockHandler.LAG_1 && !timedBlock.lag1AttackReady()) {
            return false
        }
        return isAttackReady(target)
    }

    private fun consumeAttackCooldownTimer() {
        if (apsMode == ApsModeChoice.RANDOMIZED_CPS) {
            lastAttackTime = System.currentTimeMillis()
            val lo = min(minCps, maxCps).coerceAtLeast(1)
            val hi = max(minCps, maxCps).coerceAtLeast(lo)
            val cps = ThreadLocalRandom.current().nextInt(lo, hi + 1)
            randomDelay = 1000 / cps
        }
    }

    private fun ticksUntilAttackReady(target: Entity): Int {
        val player = mc.player ?: return 100
        return when (apsMode) {
            ApsModeChoice.COOLDOWN -> {
                val threshold = if (quickCooldown) 0.8f else 1.0f
                for (ticks in 0 until 100) {
                    if (player.getAttackStrengthScale(ticks.toFloat()) >= threshold) return ticks
                }
                100
            }

            ApsModeChoice.RANDOMIZED_CPS -> {
                if (lastAttackTime == 0L) 0 else {
                    val remaining = lastAttackTime + randomDelay - System.currentTimeMillis()
                    if (remaining <= 0L) 0 else ((remaining + 49L) / 50L).toInt()
                }
            }

            ApsModeChoice.HURT_MATH -> if (target is LivingEntity) max(0, target.hurtTime - 5) else 0
            ApsModeChoice.NO_DELAY -> 0
        }
    }

    private fun hasLegacyBlockWindow(target: Entity): Boolean = ticksUntilAttackReady(target) >= 2

    private fun canBreakShield(target: Entity): Boolean {
        if (!shieldBreaker || target !is LivingEntity || !target.isBlocking) return false
        return findShieldBreakerSlot() != -1
    }

    private fun isShieldDisablingWeapon(stack: ItemStack): Boolean {
        if (stack.isEmpty) return false
        val weapon = stack.get(DataComponents.WEAPON) ?: return false
        return weapon.disableBlockingForSeconds() > 0.0f
    }

    private fun findShieldBreakerSlot(): Int {
        val player = mc.player ?: return -1
        val cur = SilentHotbar.serversideSlot
        if (cur in 0..8 && isShieldDisablingWeapon(player.inventory.getItem(cur))) return cur
        for (slot in 0..8) {
            if (isShieldDisablingWeapon(player.inventory.getItem(slot))) return slot
        }
        return -1
    }

    private fun applyShieldBreakerSlotIfNeeded(target: Entity): Boolean {
        val player = mc.player ?: return false
        if (!canBreakShield(target)) return false
        val breakerSlot = findShieldBreakerSlot()
        if (breakerSlot == -1 || breakerSlot == SilentHotbar.serversideSlot) return false
        SilentHotbar.selectSlotSilently(SHIELD_BREAKER_SLOT_OWNER, breakerSlot, 3)
        mc.gameMode?.ensureHasSentCarriedItem()
        pendingShieldRestoreTick = player.tickCount + 1
        return true
    }

    private fun restoreShieldBreakerSlot(force: Boolean) {
        if (SilentHotbar.isSlotModifiedBy(SHIELD_BREAKER_SLOT_OWNER)) {
            SilentHotbar.resetSlot(SHIELD_BREAKER_SLOT_OWNER)
            if (force || mc.player != null) {
                mc.gameMode?.ensureHasSentCarriedItem()
            }
        }
        pendingShieldRestoreTick = -1
    }

    private fun currentSwingOrder(): String =
        if (isLegacyAutoBlockMode(autoBlockMode.key)) "1.8" else swingOrderMode.tag.lowercase()

    private fun renderParticles(target: Entity) {
        val player = mc.player ?: return
        if (additionalParticles) {
            player.magicCrit(target)
            if (player.deltaMovement.y < -0.08) {
                player.crit(target)
            }
        }
    }

    private fun playVisualSwing(target: Entity) {
        if (!visualSwing) return
        SwingMode.HIDE_SERVER.swing(InteractionHand.MAIN_HAND)
        renderParticles(target)
    }

    private fun performDirectAttack(target: Entity, swingMode: String, localAttack: Boolean) {
        val player = mc.player ?: return
        val gm = mc.gameMode ?: return
        val switchedBreaker = applyShieldBreakerSlotIfNeeded(target)

        when (swingMode) {
            "1.8" -> {
                SwingMode.DO_NOT_HIDE.swing(InteractionHand.MAIN_HAND)
                if (localAttack) {
                    gm.ensureHasSentCarriedItem()
                    mc.connection?.send(ServerboundAttackPacket(target.id))
                    player.attack(target)
                    player.resetAttackStrengthTicker()
                } else {
                    mc.connection?.send(ServerboundAttackPacket(target.id))
                    player.resetAttackStrengthTicker()
                }
            }

            "1.9.x" -> {
                if (localAttack) {
                    gm.attack(player, target)
                } else {
                    mc.connection?.send(ServerboundAttackPacket(target.id))
                    player.resetAttackStrengthTicker()
                }
                SwingMode.DO_NOT_HIDE.swing(InteractionHand.MAIN_HAND)
            }

            else -> {
                // "no order" -> attack packet without swing packet, client-side visual only if VisualSwing
                if (localAttack) {
                    gm.attack(player, target)
                } else {
                    mc.connection?.send(ServerboundAttackPacket(target.id))
                    player.resetAttackStrengthTicker()
                }
                if (visualSwing) {
                    SwingMode.HIDE_SERVER.swing(InteractionHand.MAIN_HAND)
                }
            }
        }

        renderParticles(target)
        if (switchedBreaker && pendingShieldRestoreTick < player.tickCount) {
            restoreShieldBreakerSlot(false)
        }
    }

    private fun attackToEntity(target: Entity, needsExtendedTeleport: Boolean, currentAutoBlockMode: String) {
        val player = mc.player ?: return
        if (currentAutoBlockMode == TimedBlockHandler.LAG_1) {
            timedBlock.lag1Swing()
        }

        val swingMode = currentSwingOrder()

        // Handle Wurst TP / Instant Packet TP
        if (usesWurstRandomTp()) {
            val resolved = resolveRandomTeleport(player.position(), target, wurst = true)
            if (resolved != null) {
                executeWurstHop(player, resolved.arrivalPosition)
                performDirectAttack(target, swingMode, localAttack = true)
                return
            }
        }

        if (usesWurstTpReach() && needsExtendedTeleport) {
            val resolved = resolveWurstTpReach(player.position(), target)
            if (resolved != null) {
                executeWurstHop(player, resolved.arrivalPosition)
                val inRangeNow = target.boundingBox.distanceToSqr(player.eyePosition) <= attackRange.toDouble() * attackRange.toDouble()
                if (inRangeNow) {
                    performDirectAttack(target, swingMode, localAttack = true)
                }
                return
            }
            return
        }

        val usePacketTp = usesPacketRandomTp() || (usesPacketTpReach() && needsExtendedTeleport)
        if (usePacketTp) {
            val origin = player.position()
            var resolved = resolveTeleportPath(origin, target, usesPacketRandomTp())
            if (resolved == null && usesPacketRandomTp() && usesPacketTpReach() && needsExtendedTeleport) {
                resolved = resolveTeleportPath(origin, target, false)
            }

            if (resolved == null) {
                if (!needsExtendedTeleport) {
                    performDirectAttack(target, swingMode, localAttack = true)
                }
                return
            }

            val path = resolved.positions
            if (tpLines) {
                KrsPathLines.show(this, target, origin, path, KrsPathLines.KILL_AURA_TELEPORT)
            }

            val groundFlag = tpOnGroundPacket
            val horizCol = player.horizontalCollision
            for (pt in path) {
                sendTeleportMovePacket(pt, groundFlag, horizCol)
            }

            if (!tpBack) {
                player.setPos(resolved.arrivalPosition)
                performDirectAttack(target, swingMode, localAttack = true)
            } else {
                performDirectAttack(target, swingMode, localAttack = false)
                for (i in path.size - 1 downTo 0) {
                    sendTeleportMovePacket(path[i], groundFlag, horizCol)
                }
                sendTeleportMovePacket(origin, groundFlag, horizCol)
            }
            return
        }

        if (!needsExtendedTeleport) {
            performDirectAttack(target, swingMode, localAttack = true)
        }
    }

    private fun executeWurstHop(player: LocalPlayer, destination: Vec3) {
        if (tpLines) {
            KrsPathLines.show(this, player, player.position(), listOf(destination), KrsPathLines.KILL_AURA_TELEPORT)
        }
        player.setPos(destination)
        wurstHoldYActive = true
        wurstHoldYValue = destination.y
    }

    // =========================================================================
    // AutoBlock Engine (All 18 Krs Modes + TimedBlockHandler Lag1-Lag4)
    // =========================================================================

    private fun isAutoBlockMode(mode: String?): Boolean = when (mode) {
        "hypixel ncp", "swap", "legit", "interact1", "interact2", "basic", "spoof", "delayed", "post attack", "1.8", "1.8 full" -> true
        else -> false
    }

    private fun isLegacyAutoBlockMode(mode: String?): Boolean = mode == "1.8" || mode == "1.8 full"
    private fun skipsLegacyUnblock(mode: String?): Boolean = mode == "1.8 full"
    private fun usesBlink(mode: String?): Boolean = mode == "hypixel ncp"
    private fun usesItemInteractionMode(mode: String?): Boolean = mode == "basic" || mode == "interact2"

    private fun canAutoBlock(mode: String, targetVisible: Boolean): Boolean {
        val player = mc.player ?: return false
        if (!targetVisible) return false
        return if (usesItemInteractionMode(mode)) {
            findBlockableHand() != null
        } else {
            isSwordStack(player.mainHandItem)
        }
    }

    private fun startAutoBlock(mode: String, yaw: Float, pitch: Float, target: Entity?, attacked: Boolean): Boolean {
        val player = mc.player ?: return false
        if (wasBlocking) return false

        var blockHand = InteractionHand.MAIN_HAND
        if (usesItemInteractionMode(mode)) {
            if (player.isUsingItem) return false
            blockHand = findBlockableHand() ?: return false
        } else if (!isSwordStack(player.mainHandItem)) {
            return false
        }

        if (mode == "swap" && findSwordSlot(SilentHotbar.serversideSlot) == -1) {
            return false
        }
        if (mode == "post attack" && !attacked) {
            return false
        }

        when (mode) {
            "interact1" -> sendInteractAutoBlock(target, yaw, pitch)
            "basic" -> useItemStrictAutoBlock(blockHand)
            "interact2" -> interactWithFacingAutoBlock(yaw, pitch, blockHand)
            "1.8", "1.8 full" -> sendLegacyAutoBlock(yaw, pitch)
            "post attack" -> {
                // Sent in EventState.POST of PlayerNetworkMovementTickEvent
                syncSelectedSlot()
            }
            else -> sendUseItemAutoBlock(yaw, pitch)
        }

        if (mode == "spoof") {
            spoofAutoBlockSlot()
        }

        wasPacketBlocking = true
        wasBlocking = true
        heldLegacyBlock = false
        blockTick = 1

        if (usesBlink(mode)) {
            KrsBlinkUtil.doBlink()
            wasBlinking = true
        }
        return true
    }

    private fun shouldFinishAutoBlock(mode: String, target: Entity): Boolean {
        if (mode == "1.8 full") return isAttackReady(target)
        if (isLegacyAutoBlockMode(mode)) return blockTick >= 1 && ticksUntilAttackReady(target) <= 1
        val minTicks = if (mode == "delayed") 2 else 1
        return blockTick >= minTicks && isAttackReady(target)
    }

    private fun finishAutoBlock(mode: String, yaw: Float, pitch: Float) {
        if (!wasBlocking) {
            blockTick = 0
            return
        }

        when (mode) {
            "hypixel ncp" -> {
                if (ModuleNoSlow.running) {
                    spoofHypixelNoSlowSlot()
                }
                releaseAutoBlock()
            }

            "legit", "interact1", "basic", "interact2", "spoof", "delayed", "post attack", "1.8" -> {
                releaseAutoBlock()
            }

            "1.8 full" -> {
                clearAutoBlockState()
                heldLegacyBlock = true
            }

            "swap" -> {
                swapToAlternateSwordAndBlock(yaw, pitch)
                clearAutoBlockState()
            }

            else -> resetAutoBlock()
        }
    }

    private fun finishAttackCycle(autoBlockMode: String, yaw: Float, pitch: Float, blockTarget: Entity?, canAutoBlock: Boolean) {
        val player = mc.player ?: return
        when (autoBlockMode) {
            "vanilla" -> {
                if (player.offhandItem.item is ShieldItem) {
                    mc.connection?.send(ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, yaw, pitch))
                } else if (isSwordStack(player.mainHandItem) && wasPacketBlocking) {
                    mc.connection?.send(ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, yaw, pitch))
                }
                wasPacketBlocking = true
            }

            "blink1" -> {
                if (isSwordStack(player.mainHandItem) && abTick >= 1) {
                    KrsBlinkUtil.sync(true, true)
                    mc.connection?.send(ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, yaw, pitch))
                    KrsBlinkUtil.stopBlink()
                    wasBlinking = false
                    abTick = 0
                }
            }

            "hypixel ncp", "swap", "legit", "interact1", "basic", "interact2", "spoof", "delayed", "post attack", "1.8 full" -> {
                if (canAutoBlock) {
                    startAutoBlock(autoBlockMode, yaw, pitch, blockTarget, true)
                }
            }

            "1.8" -> {
                if (canAutoBlock && blockTarget != null && hasLegacyBlockWindow(blockTarget)) {
                    startAutoBlock(autoBlockMode, yaw, pitch, blockTarget, true)
                }
            }
        }
    }

    private fun sendUseItemAutoBlock(yaw: Float, pitch: Float) {
        syncSelectedSlot()
        sendSwordBlockPackets(yaw, pitch)
    }

    private fun sendInteractAutoBlock(target: Entity?, yaw: Float, pitch: Float) {
        syncSelectedSlot()
        if (target == null) {
            sendSwordBlockPackets(yaw, pitch)
            return
        }
        mc.connection?.send(
            ServerboundInteractPacket(
                target.id,
                InteractionHand.MAIN_HAND,
                interactionLocation(target, yaw, pitch),
                false,
            )
        )
        sendSwordBlockPackets(yaw, pitch)
    }

    private fun sendLegacyAutoBlock(yaw: Float, pitch: Float) {
        val player = mc.player ?: return
        val entityHit = rayTraceEntity(yaw, pitch, player.entityInteractionRange())
        if (entityHit != null) {
            val entity = entityHit.entity
            mc.connection?.send(
                ServerboundInteractPacket(
                    entity.id,
                    InteractionHand.MAIN_HAND,
                    entityHit.location.subtract(entity.position()),
                    player.isShiftKeyDown,
                )
            )
        }
        mc.connection?.send(ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, yaw, pitch))
    }

    private fun sendSwordBlockPackets(yaw: Float, pitch: Float) {
        mc.connection?.send(
            ServerboundUseItemOnPacket(
                InteractionHand.MAIN_HAND,
                BlockHitResult.miss(Vec3(-1.0, -1.0, -1.0), Direction.DOWN, BlockPos(-1, -1, -1)),
                0,
            )
        )
        mc.connection?.send(ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, yaw, pitch))
    }

    private fun interactWithFacingAutoBlock(yaw: Float, pitch: Float, blockHand: InteractionHand): Boolean {
        val player = mc.player ?: return false
        val level = mc.level ?: return false
        val reach = getRealTargetReach()
        val entityHit = rayTraceEntity(yaw, pitch, reach)
        if (entityHit != null && interactEntityLikeUseItem(entityHit, blockHand)) {
            return true
        }
        if (entityHit != null) {
            return useItemStrictAutoBlock(blockHand)
        }

        val eye = player.eyePosition
        val look = getLookVecFromRotations(yaw, pitch)
        val blockHit = level.clip(ClipContext(eye, eye.add(look.scale(reach)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
        if (blockHit.type != HitResult.Type.BLOCK) {
            return useItemStrictAutoBlock(blockHand)
        }
        return interactBlockLikeUseItem(blockHit, blockHand) || useItemStrictAutoBlock(blockHand)
    }

    private fun interactEntityLikeUseItem(hitResult: EntityHitResult, blockHand: InteractionHand): Boolean {
        val entity = hitResult.entity
        interactEntityLikeUseItemHand(entity, hitResult, InteractionHand.MAIN_HAND, blockHand)?.let { return it }
        val off = interactEntityLikeUseItemHand(entity, hitResult, InteractionHand.OFF_HAND, blockHand)
        return off == true
    }

    private fun interactEntityLikeUseItemHand(
        entity: Entity,
        hitResult: EntityHitResult,
        hand: InteractionHand,
        blockHand: InteractionHand,
    ): Boolean? {
        val player = mc.player ?: return false
        val gm = mc.gameMode ?: return false
        val res = gm.interact(player, entity, hitResult, hand)
        if (res.consumesAction()) return false
        return if (useItemAutoBlock(hand)) hand == blockHand else null
    }

    private fun interactBlockLikeUseItem(hitResult: BlockHitResult, blockHand: InteractionHand): Boolean {
        interactBlockLikeUseItemHand(hitResult, InteractionHand.MAIN_HAND, blockHand)?.let { return it }
        val off = interactBlockLikeUseItemHand(hitResult, InteractionHand.OFF_HAND, blockHand)
        return off == true
    }

    private fun interactBlockLikeUseItemHand(
        hitResult: BlockHitResult,
        hand: InteractionHand,
        blockHand: InteractionHand,
    ): Boolean? {
        val player = mc.player ?: return false
        val gm = mc.gameMode ?: return false
        val res = gm.useItemOn(player, hand, hitResult)
        if (res.consumesAction() || res == InteractionResult.FAIL) return false
        return if (useItemAutoBlock(hand)) hand == blockHand else null
    }

    private fun useItemStrictAutoBlock(blockHand: InteractionHand): Boolean {
        if (useItemAutoBlock(InteractionHand.MAIN_HAND)) {
            return blockHand == InteractionHand.MAIN_HAND
        }
        return useItemAutoBlock(InteractionHand.OFF_HAND) && blockHand == InteractionHand.OFF_HAND
    }

    private fun useItemAutoBlock(hand: InteractionHand): Boolean {
        val player = mc.player ?: return false
        val gm = mc.gameMode ?: return false
        return gm.useItem(player, hand).consumesAction()
    }

    private fun findBlockableHand(): InteractionHand? {
        val player = mc.player ?: return null
        if (isBlockableStack(player.mainHandItem)) return InteractionHand.MAIN_HAND
        return if (isBlockableStack(player.offhandItem)) InteractionHand.OFF_HAND else null
    }

    private fun isBlockableStack(stack: ItemStack): Boolean {
        val player = mc.player ?: return false
        val level = mc.level ?: return false
        return !stack.isEmpty &&
            (stack.useAnimation == ItemUseAnimation.BLOCK || isSwordStack(stack) || stack.item is ShieldItem) &&
            stack.isItemEnabled(level.enabledFeatures()) &&
            !player.cooldowns.isOnCooldown(stack)
    }

    private fun rayTraceEntity(yaw: Float, pitch: Float, reach: Double): EntityHitResult? {
        val player = mc.player ?: return null
        val level = mc.level ?: return null
        if (reach <= 0.0 || !reach.isFinite()) return null

        val eyePos = player.eyePosition
        val lookVec = getLookVecFromRotations(yaw, pitch)
        val endPos = eyePos.add(lookVec.scale(reach))
        val searchBox = player.boundingBox.expandTowards(lookVec.scale(reach)).inflate(1.0)
        var bestEntity: Entity? = null
        var bestHit: Vec3? = null
        var bestDist = reach * reach

        for (entity in level.entitiesForRendering()) {
            if (entity === player || !entity.isPickable || entity.isSpectator) continue
            val box = entity.boundingBox.inflate(max(0.0, entity.pickRadius.toDouble()))
            if (!searchBox.intersects(box)) continue
            val hit = if (box.contains(eyePos)) eyePos else box.clip(eyePos, endPos).orElse(null) ?: continue
            val dist = eyePos.distanceToSqr(hit)
            if (dist <= bestDist) {
                bestEntity = entity
                bestHit = hit
                bestDist = dist
            }
        }
        return if (bestEntity != null && bestHit != null) EntityHitResult(bestEntity, bestHit) else null
    }

    private fun syncSelectedSlot() {
        mc.connection?.send(ServerboundSetCarriedItemPacket(SilentHotbar.serversideSlot))
    }

    private fun interactionLocation(target: Entity, yaw: Float, pitch: Float): Vec3 {
        val fallback = target.boundingBox.center.subtract(target.position())
        val player = mc.player ?: return fallback
        val eyePos = player.eyePosition
        val lookVec = getLookVecFromRotations(yaw, pitch)
        return target.boundingBox
            .inflate(0.1)
            .clip(eyePos, eyePos.add(lookVec.scale(128.0)))
            .map { it.subtract(target.position()) }
            .orElse(fallback)
    }

    private fun getLookVecFromRotations(yaw: Float, pitch: Float): Vec3 {
        val yawRad = Math.toRadians(yaw.toDouble())
        val pitchRad = Math.toRadians(pitch.toDouble())
        val x = (-Mth.cos(pitchRad) * Mth.sin(yawRad)).toDouble()
        val y = (-Mth.sin(pitchRad)).toDouble()
        val z = (Mth.cos(pitchRad) * Mth.cos(yawRad)).toDouble()
        return Vec3(x, y, z).normalize()
    }

    private fun releaseAutoBlock() {
        releaseUsingItemPacketOrGameMode()
        clearAutoBlockState()
    }

    private fun clearAutoBlockState() {
        wasPacketBlocking = false
        wasBlocking = false
        blockTick = 0
        if (wasBlinking) {
            KrsBlinkUtil.sync(true, true)
            KrsBlinkUtil.stopBlink()
            wasBlinking = false
        }
    }

    private fun resetAutoBlock() {
        if (wasBlocking || heldLegacyBlock) {
            releaseUsingItemPacketOrGameMode()
        }
        heldLegacyBlock = false
        wasPacketBlocking = false
        wasBlocking = false
        blockTick = 0
        if (wasBlinking) {
            KrsBlinkUtil.sync(true, true)
            KrsBlinkUtil.stopBlink()
            wasBlinking = false
        }
    }

    private fun releaseUsingItemPacketOrGameMode() {
        val player = mc.player
        val gm = mc.gameMode
        if (player != null && gm != null && player.isUsingItem) {
            KrsItemUseHold.forceRelease {
                gm.releaseUsingItem(player)
            }
            return
        }
        mc.connection?.send(
            ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM,
                BlockPos.ZERO,
                Direction.DOWN,
            )
        )
    }

    private fun spoofHypixelNoSlowSlot() {
        val oldSlot = SilentHotbar.serversideSlot
        var spoofSlot = ThreadLocalRandom.current().nextInt(0, 9)
        if (spoofSlot == oldSlot) {
            spoofSlot = (oldSlot + 1) % 9
        }
        mc.connection?.send(ServerboundSetCarriedItemPacket(spoofSlot))
        mc.connection?.send(ServerboundSetCarriedItemPacket(oldSlot))
    }

    private fun spoofAutoBlockSlot() {
        val oldSlot = SilentHotbar.serversideSlot
        val spoofSlot = findEmptySlot(oldSlot)
        mc.connection?.send(ServerboundSetCarriedItemPacket(spoofSlot))
        mc.connection?.send(ServerboundSetCarriedItemPacket(oldSlot))
    }

    private fun swapToAlternateSwordAndBlock(yaw: Float, pitch: Float) {
        val swordSlot = findSwordSlot(SilentHotbar.serversideSlot)
        if (swordSlot == -1) return
        mc.connection?.send(ServerboundSetCarriedItemPacket(swordSlot))
        sendSwordBlockPackets(yaw, pitch)
    }

    private fun findEmptySlot(currentSlot: Int): Int {
        val player = mc.player ?: return Math.floorMod(currentSlot - 1, 9)
        for (i in 0..8) {
            if (i != currentSlot && player.inventory.getItem(i).isEmpty) return i
        }
        for (i in 0..8) {
            if (i != currentSlot) return i
        }
        return Math.floorMod(currentSlot - 1, 9)
    }

    private fun findSwordSlot(currentSlot: Int): Int {
        val player = mc.player ?: return -1
        for (i in 0..8) {
            if (i != currentSlot && isSwordStack(player.inventory.getItem(i))) return i
        }
        return -1
    }

    private fun resetPacketUnblocking() {
        if (wasBlocking || heldLegacyBlock) {
            resetAutoBlock()
            return
        }
        if (wasPacketBlocking) {
            val oldSlot = mc.player?.inventory?.realSelectedSlot ?: 0
            val altSlot = if (oldSlot == 0) oldSlot + 1 else oldSlot - 1
            mc.connection?.send(ServerboundSetCarriedItemPacket(altSlot))
            mc.connection?.send(ServerboundSetCarriedItemPacket(oldSlot))
            wasPacketBlocking = false
        }
    }

    // =========================================================================
    // Teleportation & Multi-Tick PendingTeleportSequence
    // =========================================================================

    private data class ResolvedTeleportPath(
        val arrivalPosition: Vec3,
        val positions: ArrayList<Vec3>,
    )

    private sealed interface TeleportStep
    private data class TeleportGoStep(
        val target: Entity,
        val preferRandom: Boolean,
        val requiresPath: Boolean,
        val plannedFrom: Vec3,
        val plannedPath: ArrayList<Vec3>?,
    ) : TeleportStep

    private data class TeleportMoveStep(val position: Vec3) : TeleportStep
    private data class TeleportAttackStep(
        val target: Entity,
        val moveClientToArrival: Boolean,
        val local: Boolean,
    ) : TeleportStep

    private data class TeleportReturnStep(val plannedCount: Int) : TeleportStep

    private class PendingTeleportSequence(
        val steps: ArrayList<TeleportStep>,
        var totalMovePackets: Int,
        val totalTicks: Int,
        val packetsPerTick: Int,
        val swingMode: String,
        val autoBlockMode: String,
        val yaw: Float,
        val pitch: Float,
        val blockTarget: Entity?,
        val canAutoBlock: Boolean,
        val onGround: Boolean,
        val horizontalCollision: Boolean,
        var lastSentPosition: Vec3?,
    ) {
        var elapsedTicks = 0
        var tickStartPackets = 0
        var sentMovePackets = 0
        var nextStep = 0
        var pathTarget: Entity? = null
        val sentPositions = ArrayList<Vec3>()
        var returnPath: ArrayList<Vec3>? = null
        var returnPathIndex = 0
    }

    private fun computeConfiguredPath(from: Vec3, to: Vec3): ArrayList<Vec3> =
        KrsPathFinder.computePath(
            topFrom = from,
            to = to,
            linearMode = pathFinderMode == PathFinderModeChoice.LINEAR,
            linearSteps = linearSteps,
            verticalPassThrough = verticalPassThrough,
            maxVerticalRange = maxVerticalRange,
        )

    private fun resolveTeleportPath(from: Vec3, target: Entity, preferRandom: Boolean): ResolvedTeleportPath? {
        if (preferRandom) {
            return resolveRandomTeleport(from, target, wurst = false)
        }

        val player = mc.player ?: return null
        val rawPath = computeConfiguredPath(from, target.position())
        if (rawPath.isEmpty()) return null

        val cleaned = ArrayList<Vec3>(rawPath.size)
        for (pt in rawPath) {
            if (!isSameExactPosition(from, pt)) {
                cleaned.add(pt)
            }
        }
        if (cleaned.isEmpty()) return null

        val arrival = cleaned.last()
        val eye = arrival.add(0.0, player.eyeHeight.toDouble(), 0.0)
        val reachSq = (attackRange.toDouble() + 0.5) * (attackRange.toDouble() + 0.5)
        if (target.boundingBox.distanceToSqr(eye) > reachSq) {
            return null
        }
        return ResolvedTeleportPath(arrival, cleaned)
    }

    private fun resolveReturnPath(from: Vec3?, to: Vec3): ArrayList<Vec3> {
        if (from == null) return arrayListOf(to)
        val computed = computeConfiguredPath(from, to)
        if (computed.isEmpty()) return arrayListOf(to)
        if (!isSameExactPosition(computed.last(), to)) {
            computed.add(to)
        }
        return computed
    }

    private fun resolveWurstTpReach(from: Vec3, target: Entity): ResolvedTeleportPath? {
        val player = mc.player ?: return null
        val attackReach = attackRange.toDouble()
        val attackReachSq = attackReach * attackReach
        val needsSight = !throughWalls

        val destinations = collectWurstReachDestinations(target, attackReach, attackReachSq, needsSight)
        var partialStep: Vec3? = null

        for (dest in destinations) {
            if (isClearTeleportSegment(from, dest)) {
                return ResolvedTeleportPath(dest, arrayListOf(dest))
            }
            val points = computeConfiguredPath(from, dest)
            val step = findWurstPathStep(from, points) ?: continue
            if (points.isNotEmpty() && points.last().distanceToSqr(dest) <= 1.0) {
                return ResolvedTeleportPath(step, arrayListOf(step))
            }
            if (partialStep == null) {
                partialStep = step
            }
        }

        if (partialStep == null) {
            partialStep = findWurstPathStep(from, computeConfiguredPath(from, target.position()))
        }
        val finalStep = partialStep ?: return null
        return ResolvedTeleportPath(finalStep, arrayListOf(finalStep))
    }

    private fun collectWurstReachDestinations(
        target: Entity,
        attackReach: Double,
        attackReachSq: Double,
        needsSight: Boolean,
    ): ArrayList<Vec3> {
        val destinations = ArrayList<Vec3>()
        val player = mc.player ?: return destinations
        val minRadius = (target.bbWidth + player.bbWidth) * 0.5 + RANDOM_TP_COLLISION_MARGIN
        val maxRadius = attackReach + target.bbWidth * 0.5 - RANDOM_TP_COLLISION_MARGIN
        if (maxRadius < minRadius) return destinations

        val outerRadius = max(minRadius, maxRadius - WURST_TP_REACH_RADIUS_MARGIN)
        val innerRadius = max(minRadius, (outerRadius + minRadius) * 0.5)
        val radii = if (outerRadius - innerRadius > 0.5) doubleArrayOf(outerRadius, innerRadius) else doubleArrayOf(outerRadius)
        val baseAngle = atan2(player.z - target.z, player.x - target.x)
        val baseY = Mth.floor(target.boundingBox.minY)
        val visited = HashSet<Long>()

        for (index in 0..WURST_TP_REACH_ANGLE_STEPS * 2) {
            val step = (index + 1) / 2
            val angle = baseAngle + (if (index % 2 == 0) step else -step) * WURST_TP_REACH_ANGLE_STEP
            for (radius in radii) {
                val bx = Mth.floor(target.x + cos(angle) * radius)
                val bz = Mth.floor(target.z + sin(angle) * radius)
                for (vo in RANDOM_TP_VERTICAL_OFFSETS) {
                    val blockPos = BlockPos(bx, baseY + vo, bz)
                    if (!visited.add(blockPos.asLong())) continue
                    val candidate = Vec3.atBottomCenterOf(blockPos)
                    if (!isValidRandomTeleportPosition(target, candidate, attackReachSq)) continue
                    if (needsSight && !canSeeTargetFrom(target, candidate.add(0.0, player.eyeHeight.toDouble(), 0.0))) continue
                    destinations.add(candidate)
                    if (destinations.size >= WURST_TP_MAX_DESTINATIONS) return destinations
                    break
                }
            }
        }
        return destinations
    }

    private fun canSeeTargetFrom(target: Entity, eyePos: Vec3): Boolean =
        isUnobstructed(eyePos, target.eyePosition) || isUnobstructed(eyePos, target.boundingBox.center)

    private fun isUnobstructed(from: Vec3, to: Vec3): Boolean {
        val level = mc.level ?: return false
        val player = mc.player ?: return false
        return level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type == HitResult.Type.MISS
    }

    private fun findWurstPathStep(from: Vec3, points: ArrayList<Vec3>?): Vec3? {
        if (points.isNullOrEmpty()) return null
        val firstStep = points.firstOrNull {
            !isSameExactPosition(from, it) && it.x.isFinite() && it.y.isFinite() && it.z.isFinite()
        } ?: return null

        for (i in points.size - 1 downTo 0) {
            val pt = points[i]
            if (pt === firstStep) break
            if (!isSameExactPosition(from, pt) && isClearTeleportSegment(from, pt)) {
                return pt
            }
        }
        return firstStep
    }

    private fun isClearTeleportSegment(from: Vec3, to: Vec3): Boolean {
        val player = mc.player ?: return false
        val level = mc.level ?: return false
        if (!to.x.isFinite() || !to.y.isFinite() || !to.z.isFinite()) return false

        val len = from.distanceTo(to)
        if (len > WURST_TP_MAX_SEGMENT) return false

        val baseBox = player.boundingBox.move(-player.x, -player.y, -player.z).deflate(1.0E-7)
        val steps = max(1, ceil(len / WURST_TP_SWEEP_STEP).toInt())
        for (s in 1..steps) {
            val pos = from.lerp(to, s.toDouble() / steps)
            if (!level.noCollision(player, baseBox.move(pos))) return false
        }
        return true
    }

    private fun resolveRandomTeleport(from: Vec3, target: Entity, wurst: Boolean): ResolvedTeleportPath? {
        val player = mc.player ?: return null
        if (mc.level == null) return null
        val attackReach = attackRange.toDouble()
        if (!attackReach.isFinite() || attackReach <= 0.0) return null

        val minRadius = (target.bbWidth + player.bbWidth) * 0.5 + RANDOM_TP_COLLISION_MARGIN
        val maxRadius = attackReach + target.bbWidth * 0.5 - RANDOM_TP_COLLISION_MARGIN
        if (maxRadius < minRadius) return null

        val minRadiusSq = minRadius * minRadius
        val maxRadiusSq = maxRadius * maxRadius
        val attackReachSq = attackReach * attackReach
        val baseY = Mth.floor(target.boundingBox.minY)
        val rng = ThreadLocalRandom.current()

        for (attempt in 0 until RANDOM_TP_ATTEMPTS) {
            val angle = rng.nextDouble(0.0, PI * 2.0)
            val radius = sqrt(rng.nextDouble(minRadiusSq, maxRadiusSq))
            val bx = Mth.floor(target.x + cos(angle) * radius)
            val bz = Mth.floor(target.z + sin(angle) * radius)
            val vStart = rng.nextInt(RANDOM_TP_VERTICAL_OFFSETS.size)

            for (idx in RANDOM_TP_VERTICAL_OFFSETS.indices) {
                val vo = RANDOM_TP_VERTICAL_OFFSETS[(vStart + idx) % RANDOM_TP_VERTICAL_OFFSETS.size]
                val candidate = Vec3.atBottomCenterOf(BlockPos(bx, baseY + vo, bz))
                if (isSameBlockPosition(from, candidate) || !isValidRandomTeleportPosition(target, candidate, attackReachSq)) {
                    continue
                }

                if (wurst) {
                    if (from.distanceToSqr(candidate) > WURST_TP_MAX_SEGMENT * WURST_TP_MAX_SEGMENT) continue
                    if (isClearTeleportSegment(from, candidate)) {
                        return ResolvedTeleportPath(candidate, arrayListOf(candidate))
                    }
                    continue
                }

                val paths = computeConfiguredPath(from, candidate)
                if (paths.isEmpty()) continue
                val arrival = paths.last()
                if (isSameBlockPosition(from, arrival) || !isValidRandomTeleportPosition(target, arrival, attackReachSq)) {
                    continue
                }
                return ResolvedTeleportPath(arrival, paths)
            }
        }
        return null
    }

    private fun isValidRandomTeleportPosition(target: Entity, position: Vec3, attackReachSq: Double): Boolean {
        val player = mc.player ?: return false
        val level = mc.level ?: return false
        if (!position.x.isFinite() || !position.y.isFinite() || !position.z.isFinite()) return false

        val bx = Mth.floor(position.x)
        val by = Mth.floor(position.y)
        val bz = Mth.floor(position.z)
        if (!KrsPathFinder.isValid(bx, by, bz, false)) return false

        val playerBox = player.boundingBox.move(
            position.x - player.x,
            position.y - player.y,
            position.z - player.z,
        ).deflate(1.0E-7)
        if (playerBox.intersects(target.boundingBox) || !level.noCollision(player, playerBox)) {
            return false
        }

        val eyePos = position.add(0.0, player.eyeHeight.toDouble(), 0.0)
        return target.boundingBox.distanceToSqr(eyePos) <= attackReachSq
    }

    private fun startSpreadTeleportSequence(
        attackTargets: List<LivingEntity>,
        baseAttackReachSquared: Double,
        autoBlockMode: String,
        yaw: Float,
        pitch: Float,
        blockTarget: Entity?,
        canAutoBlock: Boolean,
    ): Boolean {
        val player = mc.player ?: return false
        val adaptive = adaptiveTpTicks
        if ((!adaptive && tpTicks.coerceIn(0, 60) == 0) ||
            attackTargets.isEmpty() ||
            usesWurstRandomTp() ||
            (!usesPacketRandomTp() && !usesPacketTpReach())
        ) {
            return false
        }

        val returnAfterAttack = tpBack
        val steps = ArrayList<TeleportStep>()
        var simulatedPos = player.position()
        var simulatedEye = player.eyePosition
        val eyeHeight = player.eyeHeight.toDouble()
        var totalMovePackets = 0

        for (target in attackTargets) {
            val needsExtended = target.boundingBox.distanceToSqr(simulatedEye) >= baseAttackReachSquared
            val teleport = usesPacketRandomTp() || (usesPacketTpReach() && needsExtended)
            if (!teleport) {
                if (!needsExtended || !tpReach) {
                    steps.add(TeleportAttackStep(target, false, true))
                }
                continue
            }

            var resolved = resolveTeleportPath(simulatedPos, target, usesPacketRandomTp())
            if (resolved == null && usesPacketRandomTp() && usesPacketTpReach() && needsExtended) {
                resolved = resolveTeleportPath(simulatedPos, target, false)
            }
            if (resolved == null) {
                if (!needsExtended) {
                    steps.add(TeleportAttackStep(target, false, true))
                }
                continue
            }

            val paths = resolved.positions
            val arrival = resolved.arrivalPosition
            steps.add(TeleportGoStep(target, usesPacketRandomTp(), needsExtended, simulatedPos, paths))
            totalMovePackets += paths.size
            steps.add(TeleportAttackStep(target, !returnAfterAttack, false))

            if (returnAfterAttack) {
                steps.add(TeleportReturnStep(paths.size))
                totalMovePackets += paths.size
            } else {
                simulatedPos = arrival
                simulatedEye = arrival.add(0.0, eyeHeight, 0.0)
            }
        }

        if (totalMovePackets == 0) return false

        val packetsPerTick = if (adaptive) 1 else 0
        val totalTicks = if (adaptive) Int.MAX_VALUE else tpTicks.coerceIn(0, 60) + 1

        if (wasBlinking) {
            KrsBlinkUtil.sync(true, true)
        }

        pendingTeleportSequence = PendingTeleportSequence(
            steps = steps,
            totalMovePackets = totalMovePackets,
            totalTicks = totalTicks,
            packetsPerTick = packetsPerTick,
            swingMode = currentSwingOrder(),
            autoBlockMode = autoBlockMode,
            yaw = yaw,
            pitch = pitch,
            blockTarget = blockTarget,
            canAutoBlock = canAutoBlock,
            onGround = tpOnGroundPacket,
            horizontalCollision = player.horizontalCollision,
            lastSentPosition = player.position(),
        )
        advancePendingTeleportSequence()
        return true
    }

    private fun advancePendingTeleportSequence() {
        val sequence = pendingTeleportSequence ?: return
        val player = mc.player ?: return
        if (mc.gameMode == null) return

        sequence.elapsedTicks = min(sequence.elapsedTicks + 1, sequence.totalTicks)
        sequence.tickStartPackets = sequence.sentMovePackets
        var movePacketTarget = movePacketTarget(sequence)

        while (sequence.nextStep < sequence.steps.size) {
            when (val step = sequence.steps[sequence.nextStep]) {
                is TeleportGoStep -> {
                    expandGoStep(sequence, step)
                    movePacketTarget = movePacketTarget(sequence)
                    continue
                }

                is TeleportReturnStep -> {
                    if (!advanceLiveReturn(sequence, movePacketTarget)) break
                    movePacketTarget = movePacketTarget(sequence)
                    continue
                }

                is TeleportMoveStep -> {
                    if (sequence.sentMovePackets >= movePacketTarget && !isLastSequenceTick(sequence)) break
                    sendTeleportMovePacket(step.position, sequence.onGround, sequence.horizontalCollision)
                    sequence.lastSentPosition = step.position
                    sequence.sentPositions.add(step.position)
                    sequence.sentMovePackets++
                }

                is TeleportAttackStep -> {
                    if (step.moveClientToArrival && sequence.lastSentPosition != null) {
                        player.setPos(sequence.lastSentPosition!!)
                        sequence.sentPositions.clear()
                    }
                    val local = step.local &&
                        (sequence.lastSentPosition == null || isSameExactPosition(sequence.lastSentPosition!!, player.position()))
                    performDirectAttack(step.target, sequence.swingMode, local)
                }
            }
            sequence.nextStep++
        }

        if (sequence.nextStep < sequence.steps.size) return

        if (tpBack) {
            val cur = player.position()
            if (sequence.lastSentPosition == null || !isSameExactPosition(sequence.lastSentPosition!!, cur)) {
                sendTeleportMovePacket(cur, sequence.onGround, player.horizontalCollision)
            }
        }

        pendingTeleportSequence = null
        finishAttackCycle(
            sequence.autoBlockMode,
            sequence.yaw,
            sequence.pitch,
            sequence.blockTarget,
            sequence.canAutoBlock,
        )
    }

    private fun expandGoStep(sequence: PendingTeleportSequence, goStep: TeleportGoStep) {
        val player = mc.player ?: return
        val from = sequence.lastSentPosition ?: player.position()
        var path = goStep.plannedPath
        val plannedCount = path?.size ?: 0

        if (!isSameExactPosition(from, goStep.plannedFrom)) {
            var resolved = resolveTeleportPath(from, goStep.target, goStep.preferRandom)
            if (resolved == null && goStep.preferRandom && goStep.requiresPath) {
                resolved = resolveTeleportPath(from, goStep.target, false)
            }
            path = resolved?.positions
        }

        sequence.steps.removeAt(sequence.nextStep)
        if (path.isNullOrEmpty()) {
            sequence.totalMovePackets = max(0, sequence.totalMovePackets - plannedCount)
            if (goStep.requiresPath) {
                while (sequence.nextStep < sequence.steps.size &&
                    (sequence.steps[sequence.nextStep] is TeleportAttackStep || sequence.steps[sequence.nextStep] is TeleportReturnStep)
                ) {
                    val removed = sequence.steps.removeAt(sequence.nextStep)
                    if (removed is TeleportReturnStep) {
                        sequence.totalMovePackets = max(0, sequence.totalMovePackets - removed.plannedCount)
                    }
                }
            } else if (sequence.nextStep + 1 < sequence.steps.size && sequence.steps[sequence.nextStep + 1] is TeleportReturnStep) {
                val removed = sequence.steps.removeAt(sequence.nextStep + 1) as TeleportReturnStep
                sequence.totalMovePackets = max(0, sequence.totalMovePackets - removed.plannedCount)
            }
            return
        }

        sequence.pathTarget = goStep.target
        if (tpLines) {
            KrsPathLines.show(this, goStep.target, from, path, KrsPathLines.KILL_AURA_TELEPORT)
        }
        sequence.totalMovePackets += path.size - plannedCount
        for (i in path.indices) {
            sequence.steps.add(sequence.nextStep + i, TeleportMoveStep(path[i]))
        }
    }

    private fun advanceLiveReturn(sequence: PendingTeleportSequence, movePacketTarget: Int): Boolean {
        val player = mc.player ?: return true
        val current = player.position()
        val lastTick = isLastSequenceTick(sequence)

        if (sequence.returnPath == null) {
            val lastSent = sequence.lastSentPosition
            if (lastSent == null || isSameExactPosition(lastSent, current)) {
                sequence.steps.removeAt(sequence.nextStep)
                return true
            }

            val path = ArrayList<Vec3>()
            var prev = lastSent
            for (pt in resolveReturnPath(lastSent, current)) {
                if (isSameExactPosition(prev, pt)) continue
                path.add(pt)
                prev = pt
            }
            if (path.isEmpty()) {
                sequence.steps.removeAt(sequence.nextStep)
                return true
            }
            sequence.returnPath = path
            sequence.returnPathIndex = 0
        }

        val returnPath = sequence.returnPath ?: return true
        while (sequence.returnPathIndex < returnPath.size) {
            if (sequence.sentMovePackets >= movePacketTarget && !lastTick) {
                return false
            }
            val pt = returnPath[sequence.returnPathIndex++]
            sendTeleportMovePacket(pt, sequence.onGround, sequence.horizontalCollision)
            sequence.lastSentPosition = pt
            sequence.sentMovePackets++
        }

        sequence.returnPath = null
        sequence.returnPathIndex = 0
        sequence.sentPositions.clear()
        sequence.steps.removeAt(sequence.nextStep)
        return true
    }

    private fun movePacketTarget(sequence: PendingTeleportSequence): Int {
        if (sequence.packetsPerTick > 0) {
            return sequence.tickStartPackets + sequence.packetsPerTick
        }
        val total = max(sequence.totalMovePackets, sequence.sentMovePackets)
        return ((total.toLong() * sequence.elapsedTicks) / max(1, sequence.totalTicks)).toInt()
    }

    private fun isLastSequenceTick(sequence: PendingTeleportSequence): Boolean =
        sequence.packetsPerTick <= 0 && sequence.elapsedTicks >= sequence.totalTicks

    private fun cancelPendingTeleportSequence() {
        val sequence = pendingTeleportSequence ?: return
        try {
            val player = mc.player
            if (player != null && sequence.sentPositions.isNotEmpty()) {
                for (i in sequence.sentPositions.size - 1 downTo 0) {
                    sendTeleportMovePacket(sequence.sentPositions[i], sequence.onGround, sequence.horizontalCollision)
                }
                sendTeleportMovePacket(player.position(), sequence.onGround, player.horizontalCollision)
            }
        } finally {
            pendingTeleportSequence = null
            sendingTeleportSequencePacket = false
        }
    }

    private fun sendTeleportMovePacket(pos: Vec3, onGround: Boolean, horizontalCollision: Boolean) {
        sendingTeleportSequencePacket = true
        try {
            mc.connection?.send(
                ServerboundMovePlayerPacket.Pos(pos.x, pos.y, pos.z, onGround, horizontalCollision)
            )
        } finally {
            sendingTeleportSequencePacket = false
        }
    }

    private fun isSameExactPosition(a: Vec3?, b: Vec3?): Boolean {
        if (a == null || b == null) return false
        return a.distanceToSqr(b) <= 1.0E-8
    }

    private fun isSameBlockPosition(a: Vec3, b: Vec3): Boolean =
        Mth.floor(a.x) == Mth.floor(b.x) &&
            Mth.floor(a.y) == Mth.floor(b.y) &&
            Mth.floor(a.z) == Mth.floor(b.z)

    // =========================================================================
    // Krs TimedBlockHandler (Lag1, Lag2, Lag3, Lag4)
    // =========================================================================

    private class TimedBlockHandler {

        companion object {
            const val LAG_1 = "lag1"
            const val LAG_2 = "lag2"
            const val LAG_3 = "lag3"
            const val LAG_4 = "lag4"

            private const val LAG_3_BLOCK_MS = 150L
            private const val LAG_3_DELAY_MS = 200L
            private const val LAG_1_ATTACK_DELAY_MS = 100L

            fun isMode(mode: String?): Boolean =
                mode == LAG_1 || mode == LAG_2 || mode == LAG_3 || mode == LAG_4
        }

        private data class DelayedPacket(val packet: Packet<*>, val releaseTime: Long)

        private val delayedPackets = ArrayDeque<DelayedPacket>()
        private var autoBlocking = false
        private var blinking = false
        private var packetDelayActive = false
        private var delaying = false
        private var forcingUseKey = false
        private var delayMillis = 0L
        private var blockStartTime = 0L
        private var lastLag1Attack = 0L
        private var blockTickCounter = 0

        fun shouldBlock(hasTarget: Boolean, targetDistance: Double, blockRange: Float): Boolean {
            val player = mc.player ?: return false
            return hasTarget && targetDistance <= blockRange && player.mainHandItem.`is`(ItemTags.SWORDS)
        }

        fun tick(mode: String, shouldBlock: Boolean, lagBlockTicks: Int, lagDelayMillis: Int) {
            if (shouldBlock) {
                doAutoBlock(mode, lagBlockTicks, lagDelayMillis)
            } else {
                unblock(mode)
            }
            applyUseKey(mode, shouldBlock)
        }

        fun onNoTarget(mode: String) {
            flushDelay()
            packetDelayActive = false
            unblock(mode)
            applyUseKey(mode, false)
        }

        fun reset(mode: String) {
            onNoTarget(mode)
            lastLag1Attack = 0L
        }

        fun lag1AttackReady(): Boolean {
            val now = System.currentTimeMillis()
            if (now - lastLag1Attack < LAG_1_ATTACK_DELAY_MS) return false
            lastLag1Attack = now
            return true
        }

        fun lag1Swing() {
            SwingMode.HIDE_SERVER.swing(InteractionHand.MAIN_HAND)
        }

        private fun doAutoBlock(mode: String, lagBlockTicks: Int, lagDelayMillis: Int) {
            val player = mc.player ?: return
            val gm = mc.gameMode ?: return

            when (mode) {
                LAG_1 -> {
                    if (!autoBlocking) {
                        mc.options.keyUse.isDown = true
                        autoBlocking = true
                    }
                }

                LAG_2 -> {
                    if (blockTickCounter == 1) {
                        blockTickCounter = 0
                        return
                    }
                    if (player.isInWater || player.isInLava) {
                        unblock(mode)
                        return
                    }
                    (mc as MinecraftAccessor).callStartUseItem()
                    stopBlink()
                    KrsBlinkUtil.doBlink()
                    blinking = true
                    autoBlocking = true
                    blockTickCounter++
                }

                LAG_3 -> {
                    if (packetDelayActive) {
                        if (delaying) return
                        packetDelayActive = false
                        autoBlocking = false
                    }
                    if (!autoBlocking) {
                        (mc as MinecraftAccessor).callStartUseItem()
                        autoBlocking = true
                        blockStartTime = System.currentTimeMillis()
                        return
                    }
                    if (System.currentTimeMillis() - blockStartTime < LAG_3_BLOCK_MS) return
                    KrsItemUseHold.forceRelease {
                        gm.releaseUsingItem(player)
                    }
                    autoBlocking = false
                    startDelay(LAG_3_DELAY_MS)
                    packetDelayActive = true
                }

                LAG_4 -> {
                    if (packetDelayActive) {
                        unblock(mode)
                        if (blockTickCounter >= lagDelayMillis / 50.0) {
                            mc.options.keyUse.isDown = true
                            autoBlocking = true
                            flushDelay()
                            packetDelayActive = false
                            blockTickCounter = 0
                            return
                        }
                        blockTickCounter++
                        return
                    }
                    if (blockTickCounter < lagBlockTicks) {
                        if (!autoBlocking) {
                            mc.options.keyUse.isDown = true
                            autoBlocking = true
                        }
                        blockTickCounter++
                        return
                    }
                    unblock(mode)
                    startDelay(lagDelayMillis.toLong())
                    packetDelayActive = true
                    blockTickCounter = 0
                }
            }
        }

        private fun unblock(mode: String) {
            val player = mc.player
            if (autoBlocking && player != null && player.mainHandItem.`is`(ItemTags.SWORDS)) {
                if (mode == LAG_1 || mode == LAG_2 || mode == LAG_4) {
                    mc.options.keyUse.isDown = false
                } else {
                    mc.gameMode?.let { gm ->
                        KrsItemUseHold.forceRelease { gm.releaseUsingItem(player) }
                    }
                }
            }
            if (!packetDelayActive) {
                blockTickCounter = 0
            }
            autoBlocking = false
            if (blinking) {
                stopBlink()
                blinking = false
            }
        }

        private fun applyUseKey(mode: String, shouldBlock: Boolean) {
            val press = shouldBlock &&
                (mode != LAG_4 || blockTickCounter != 1) &&
                !(mode == LAG_4 && packetDelayActive)
            if (press) {
                mc.options.keyUse.isDown = true
                forcingUseKey = true
            } else if (forcingUseKey) {
                mc.options.keyUse.isDown = false
                forcingUseKey = false
            }
        }

        private fun stopBlink() {
            if (!KrsBlinkUtil.blinking) return
            KrsBlinkUtil.sync(true, true)
            KrsBlinkUtil.stopBlink()
        }

        fun handleOutgoing(packet: Packet<*>, mode: String, hasTarget: Boolean): Boolean {
            if (mode == LAG_3 &&
                (packet is ServerboundAttackPacket || packet is ServerboundInteractPacket) &&
                packetDelayActive
            ) {
                flushDelay()
                packetDelayActive = false
                return false
            }

            if (!delaying) return false

            if (packet is ServerboundAttackPacket ||
                packet is ServerboundInteractPacket ||
                packet is ServerboundContainerClickPacket ||
                packet is ServerboundContainerClosePacket ||
                packet is ServerboundChatPacket ||
                packet is ServerboundChatCommandPacket
            ) {
                return false
            }

            if ((packet is ServerboundPlayerActionPacket || packet is ServerboundUseItemOnPacket) &&
                !hasTarget &&
                mode != LAG_4
            ) {
                flushDelay()
                packetDelayActive = false
                return false
            }

            delayedPackets.addLast(DelayedPacket(packet, System.currentTimeMillis() + delayMillis))
            return true
        }

        fun releaseDuePackets() {
            if (!delaying) return
            val now = System.currentTimeMillis()
            while (delayedPackets.isNotEmpty() && delayedPackets.peekFirst().releaseTime <= now) {
                sendPacketSilently(delayedPackets.pollFirst().packet)
            }
            if (delayedPackets.isEmpty()) {
                delaying = false
            }
        }

        private fun startDelay(millis: Long) {
            if (delaying) return
            delayedPackets.clear()
            delayMillis = millis
            delaying = true
        }

        fun flushDelay() {
            if (!delaying) return
            delaying = false
            while (delayedPackets.isNotEmpty()) {
                sendPacketSilently(delayedPackets.pollFirst().packet)
            }
        }
    }
}
