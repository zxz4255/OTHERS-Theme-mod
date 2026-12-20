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
@file:Suppress("MagicNumber")

package net.ccbluex.liquidbounce.features.module.modules.player

import net.ccbluex.liquidbounce.config.types.group.ToggleableValueGroup
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.RotationUpdateEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.world.scaffold.ModuleScaffold
import net.ccbluex.liquidbounce.render.FULL_BOX
import net.ccbluex.liquidbounce.render.drawBox
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.renderEnvironment
import net.ccbluex.liquidbounce.render.withPositionRelativeToCamera
import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.aiming.RotationsValueGroup
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.aiming.projectiles.SituationalProjectileAngleCalculator
import net.ccbluex.liquidbounce.utils.block.canStandOn
import net.ccbluex.liquidbounce.utils.block.state
import net.ccbluex.liquidbounce.utils.client.notification
import net.ccbluex.liquidbounce.utils.entity.PositionExtrapolation
import net.ccbluex.liquidbounce.utils.inventory.HotbarItemSlot
import net.ccbluex.liquidbounce.utils.inventory.Slots
import net.ccbluex.liquidbounce.utils.inventory.useHotbarSlotOrOffhand
import net.ccbluex.liquidbounce.utils.kotlin.Priority
import net.ccbluex.liquidbounce.utils.math.allEmpty
import net.ccbluex.liquidbounce.utils.render.trajectory.TrajectoryInfo
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.world.entity.EntityDimensions
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * FallPearl module (Smart Center-Landing PearlClutch + Edge-Fall Auto Scaffold)
 *
 * Optimizations:
 * - Uses accurate eye-position launch origin matching vanilla ThrowableProjectile physics.
 * - Scores landing spots strictly by TOP surface (`Direction.UP`) and proximity to exact block center
 *   `(x + 0.5, y + 1.0, z + 0.5)` instead of accepting loose side/edge hits.
 * - SmartTiming looks ahead along the player's falling trajectory to pick the optimal release tick
 *   that lands closest to the block center (while always guaranteeing a rescue throw before falling past safety).
 * - Monitors pearl landing via teleport packet / position check; if the player slips off the block edge
 *   and falls a second time, automatically enables `ModuleScaffold`!
 */
object ModuleFallPearl : ClientModule(
    "FallPearl",
    ModuleCategories.PLAYER,
    aliases = listOf("AutoFallPearl", "PearlClutch", "AutoPearlClutch", "EdgePearl", "VoidPearl"),
) {

    private val fallDistance by float("FallDistance", 2.0f, 0.5f..25.0f, "blocks")
    private val minGroundDistance by float("MinGroundDistance", 3.5f, 0.0f..32.0f, "blocks")
    private val minFallSpeed by float("MinFallSpeed", 0.08f, 0.0f..1.5f)
    private val onlyVoid by boolean("OnlyVoid", false)
    private val searchRadius by int("SearchRadius", 16, 4..32, "blocks")
    private val verticalSearchRange by int("VerticalRange", 12, 4..24, "blocks")

    // Smart timing & center precision
    private val smartTiming by boolean("SmartTiming", true)
    private val timingLookaheadTicks by int("LookaheadTicks", 6, 1..12, "ticks")
    private val centerTolerance by float("CenterTolerance", 0.28f, 0.08f..0.48f, "blocks")
    private val maxWaitTicks by int("MaxWaitTicks", 8, 1..20, "ticks")

    private val aimTolerance by float("AimTolerance", 3.0f, 0.5f..15.0f, "°")
    private val maxRotateTicks by int("MaxRotateTicks", 10, 1..30, "ticks")
    private val slotResetDelay by int("SlotResetDelay", 1, 0..20, "ticks")
    private val cooldown by int("Cooldown", 20, 1..100, "ticks")
    private val rearmOnGround by boolean("RearmOnGround", true)
    private val renderTarget by boolean("RenderTarget", true)
    private val notify by boolean("Notification", true)

    private object AutoScaffoldOnEdge : ToggleableValueGroup(this, "EdgeAutoScaffold", true) {
        val watchTicks by int("WatchTicks", 120, 20..240, "ticks")
        val graceTicks by int("GraceTicks", 35, 10..100, "ticks")
        val edgeFallThreshold by float("EdgeFallThreshold", 0.35f, 0.08f..2.0f, "blocks")
        val requireBlocks by boolean("RequireBlocks", true)
        val onlyVoid by boolean("OnlyVoid", false)
    }

    private val rotations = tree(RotationsValueGroup(this))

    init {
        tree(AutoScaffoldOnEdge)
    }

    private const val MAX_RECENT_SAFE_BLOCKS = 6
    private const val MAX_SIMULATED_TICKS = 90
    private const val MAX_FALLBACK_CANDIDATES = 28
    private const val PEARL_SPEED = 1.5
    private const val PEARL_DRAG = 0.99
    private const val PEARL_WATER_DRAG = 0.8
    private const val PEARL_GRAVITY = 0.03
    private const val PLAYER_GRAVITY = 0.08
    private const val PLAYER_AIR_DRAG = 0.98
    private const val DEG_TO_RAD = Math.PI / 180.0

    private data class RescuePlan(
        val blockPos: BlockPos,
        val aimPoint: Vec3,
        val hitLocation: Vec3,
        val hitTop: Boolean,
        val edgeDist: Double,
        val score: Double,
        val rotation: Rotation,
        val isPreFallBlock: Boolean,
    )

    private val recentSafeBlocks = ArrayDeque<BlockPos>()
    private var peakAirY: Double = Double.NaN
    private var activePlan: RescuePlan? = null
    private var rotateTicks: Int = 0
    private var waitForCenterTicks: Int = 0
    private var cooldownTicks: Int = 0
    private var thrownThisFall: Boolean = false
    private var lastHighlightedBlock: BlockPos? = null
    private var lastHitPoint: Vec3? = null
    private var highlightTicks: Int = 0

    // Post-throw edge-fall -> auto Scaffold monitoring state
    private var awaitingTeleport: Boolean = false
    private var awaitTicksLeft: Int = 0
    private var monitoringEdgeFall: Boolean = false
    private var edgeGraceTicksLeft: Int = 0
    private var landedY: Double = Double.NaN
    private var stableGroundTicks: Int = 0
    private var lastThrownBlock: BlockPos? = null
    private var lastPreThrowPos: Vec3? = null

    var currentTargetRotation: Rotation? = null
        private set

    private val enderPearlSlot: HotbarItemSlot?
        get() = Slots.OffhandWithHotbar.findSlot(Items.ENDER_PEARL)

    override fun onEnabled() {
        resetState()
        super.onEnabled()
    }

    override fun onDisabled() {
        resetState()
        super.onDisabled()
    }

    private fun resetState() {
        recentSafeBlocks.clear()
        peakAirY = Double.NaN
        activePlan = null
        currentTargetRotation = null
        rotateTicks = 0
        waitForCenterTicks = 0
        cooldownTicks = 0
        thrownThisFall = false
        lastHighlightedBlock = null
        lastHitPoint = null
        highlightTicks = 0
        clearEdgeWatch()
    }

    private fun clearEdgeWatch() {
        awaitingTeleport = false
        awaitTicksLeft = 0
        monitoringEdgeFall = false
        edgeGraceTicksLeft = 0
        landedY = Double.NaN
        stableGroundTicks = 0
        lastThrownBlock = null
        lastPreThrowPos = null
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (!awaitingTeleport) return@handler
        if (event.packet is ClientboundPlayerPositionPacket) {
            awaitingTeleport = false
            awaitTicksLeft = 0
            monitoringEdgeFall = true
            edgeGraceTicksLeft = AutoScaffoldOnEdge.graceTicks
            landedY = Double.NaN
            stableGroundTicks = 0
        }
    }

    @Suppress("unused")
    private val rotationHandler = handler<RotationUpdateEvent> {
        val plan = activePlan ?: return@handler
        val refreshed = computeAndVerifyAim(plan.blockPos, plan.isPreFallBlock, player.eyePosition, player.deltaMovement)
        val rot = refreshed?.rotation ?: plan.rotation
        if (refreshed != null) {
            activePlan = refreshed
            lastHitPoint = refreshed.hitLocation
        }
        currentTargetRotation = rot

        RotationManager.setRotationTarget(
            rotations.toRotationTarget(rot),
            Priority.IMPORTANT_FOR_PLAYER_LIFE,
            this@ModuleFallPearl,
        )
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (cooldownTicks > 0) cooldownTicks--
        if (highlightTicks > 0) {
            highlightTicks--
            if (highlightTicks == 0) {
                lastHighlightedBlock = null
                lastHitPoint = null
            }
        }

        // Handle post-pearl landing / edge-fall auto-Scaffold state machine first
        updateEdgeFallMonitor()

        val exempt = player.abilities.flying ||
            player.isFallFlying ||
            player.isInLiquid ||
            player.onClimbable() ||
            player.isPassenger ||
            player.isSpectator

        if (player.onGround()) {
            recordSupportingBlocks()
            peakAirY = player.y
            thrownThisFall = false
            activePlan = null
            currentTargetRotation = null
            rotateTicks = 0
            waitForCenterTicks = 0
            return@handler
        }

        if (exempt) {
            peakAirY = player.y
            activePlan = null
            currentTargetRotation = null
            rotateTicks = 0
            waitForCenterTicks = 0
            return@handler
        }

        if (peakAirY.isNaN() || player.y > peakAirY) {
            peakAirY = player.y
        }

        val pearlSlot = enderPearlSlot
        if (pearlSlot == null) {
            activePlan = null
            currentTargetRotation = null
            rotateTicks = 0
            waitForCenterTicks = 0
            return@handler
        }

        val currentPlan = activePlan
        if (currentPlan != null) {
            val refreshed = computeAndVerifyAim(
                currentPlan.blockPos,
                currentPlan.isPreFallBlock,
                player.eyePosition,
                player.deltaMovement,
            )
            val planToUse = refreshed ?: currentPlan
            activePlan = planToUse
            currentTargetRotation = planToUse.rotation
            lastHitPoint = planToUse.hitLocation
            rotateTicks++

            val angleDiff = RotationManager.serverRotation.directionAngleTo(planToUse.rotation)
            val aligned = angleDiff <= aimTolerance || rotateTicks >= maxRotateTicks
            if (aligned) {
                val shouldHoldForCenter = smartTiming &&
                    waitForCenterTicks < maxWaitTicks &&
                    (!planToUse.hitTop || planToUse.edgeDist > centerTolerance.toDouble()) &&
                    hasBetterFutureWindow(planToUse)

                if (shouldHoldForCenter) {
                    waitForCenterTicks++
                } else {
                    throwPearl(pearlSlot, planToUse)
                }
            }
            return@handler
        }

        if (thrownThisFall || cooldownTicks > 0) {
            return@handler
        }

        if (player.deltaMovement.y > -minFallSpeed.toDouble()) {
            return@handler
        }

        val droppedBlocks = max(peakAirY - player.y, player.fallDistance)
        if (droppedBlocks < fallDistance.toDouble()) {
            return@handler
        }

        if (onlyVoid) {
            if (!isOverVoid()) return@handler
        } else if (minGroundDistance > 0f && hasSafeGroundDirectlyBelow(minGroundDistance.toDouble())) {
            return@handler
        }

        val plan = findRescuePlan() ?: return@handler
        activePlan = plan
        currentTargetRotation = plan.rotation
        lastHighlightedBlock = plan.blockPos
        lastHitPoint = plan.hitLocation
        highlightTicks = 45
        rotateTicks = 0
        waitForCenterTicks = 0

        RotationManager.setRotationTarget(
            rotations.toRotationTarget(plan.rotation),
            Priority.IMPORTANT_FOR_PLAYER_LIFE,
            this@ModuleFallPearl,
        )

        if (RotationManager.serverRotation.directionAngleTo(plan.rotation) <= aimTolerance) {
            val shouldHoldForCenter = smartTiming &&
                (!plan.hitTop || plan.edgeDist > centerTolerance.toDouble()) &&
                hasBetterFutureWindow(plan)
            if (!shouldHoldForCenter) {
                throwPearl(pearlSlot, plan)
            } else {
                waitForCenterTicks = 1
            }
        }
    }

    private fun updateEdgeFallMonitor() {
        if (!AutoScaffoldOnEdge.enabled) {
            clearEdgeWatch()
            return
        }

        if (awaitingTeleport) {
            awaitTicksLeft--
            val prePos = lastPreThrowPos
            val movedFar = prePos != null && player.position().distanceToSqr(prePos) > 2.25
            val nearTarget = lastThrownBlock != null &&
                player.position().distanceToSqr(Vec3(lastThrownBlock!!.x + 0.5, lastThrownBlock!!.y + 1.0, lastThrownBlock!!.z + 0.5)) < 4.0

            if (movedFar && (nearTarget || player.onGround())) {
                awaitingTeleport = false
                awaitTicksLeft = 0
                monitoringEdgeFall = true
                edgeGraceTicksLeft = AutoScaffoldOnEdge.graceTicks
                landedY = if (player.onGround()) player.y else Double.NaN
                stableGroundTicks = 0
            } else if (awaitTicksLeft <= 0) {
                clearEdgeWatch()
            }
            return
        }

        if (!monitoringEdgeFall) return

        edgeGraceTicksLeft--
        if (player.onGround()) {
            if (landedY.isNaN()) landedY = player.y
            // If standing safely near block center for 10 consecutive ticks, stop watching
            val fracX = abs((player.x - floor(player.x)) - 0.5)
            val fracZ = abs((player.z - floor(player.z)) - 0.5)
            if (fracX <= 0.36 && fracZ <= 0.36) {
                stableGroundTicks++
                if (stableGroundTicks >= 10) {
                    clearEdgeWatch()
                    return
                }
            } else {
                stableGroundTicks = 0
            }
        } else {
            stableGroundTicks = 0
            val slippedOffEdge = (!landedY.isNaN() && player.y < landedY - AutoScaffoldOnEdge.edgeFallThreshold.toDouble()) ||
                (player.deltaMovement.y < -0.10 && !hasSafeGroundDirectlyBelow(2.2))
            if (slippedOffEdge) {
                val voidOk = !AutoScaffoldOnEdge.onlyVoid || isOverVoid()
                val blocksOk = !AutoScaffoldOnEdge.requireBlocks || ModuleScaffold.blockCount > 0
                if (voidOk && blocksOk && !ModuleScaffold.running) {
                    ModuleScaffold.enabled = true
                    if (notify) {
                        notification(
                            this.name,
                            "Edge fall detected after pearl landing — enabled Scaffold!",
                            NotificationEvent.Severity.INFO,
                        )
                    }
                }
                clearEdgeWatch()
                return
            }
        }

        if (edgeGraceTicksLeft <= 0) {
            clearEdgeWatch()
        }
    }

    @Suppress("unused")
    private val worldRenderHandler = handler<WorldRenderEvent> { event ->
        if (!renderTarget) return@handler
        val blockPos = activePlan?.blockPos ?: lastHighlightedBlock ?: return@handler

        event.renderEnvironment {
            val isCentered = activePlan?.let { it.hitTop && it.edgeDist <= centerTolerance.toDouble() } ?: false
            val color = when {
                isCentered -> Color4b(0x1E, 0xE6, 0x96, 0xFF)
                activePlan?.isPreFallBlock != false -> Color4b(0x46, 0x77, 0xFF, 0xFF)
                else -> Color4b(0x2D, 0xCC, 0x70, 0xFF)
            }
            withPositionRelativeToCamera(blockPos) {
                drawBox(FULL_BOX, color.with(a = 70), color.with(a = 220))
            }
            val hitPt = activePlan?.hitLocation ?: lastHitPoint
            if (hitPt != null) {
                val marker = AABB(-0.08, -0.04, -0.08, 0.08, 0.04, 0.08)
                val markerColor = if (isCentered) Color4b(0xFF, 0xE8, 0x4A, 0xFF) else Color4b(0xFF, 0x80, 0x38, 0xFF)
                withPositionRelativeToCamera(hitPt) {
                    drawBox(marker, markerColor.with(a = 150), markerColor.with(a = 255))
                }
            }
        }
    }

    private fun throwPearl(slot: HotbarItemSlot, plan: RescuePlan) {
        lastPreThrowPos = player.position()
        lastThrownBlock = plan.blockPos
        useHotbarSlotOrOffhand(
            slot = slot,
            ticksUntilReset = slotResetDelay,
            yRot = plan.rotation.yaw,
            xRot = plan.rotation.pitch,
        )
        thrownThisFall = rearmOnGround
        cooldownTicks = cooldown
        lastHighlightedBlock = plan.blockPos
        lastHitPoint = plan.hitLocation
        highlightTicks = 45
        activePlan = null
        currentTargetRotation = null
        rotateTicks = 0
        waitForCenterTicks = 0

        if (AutoScaffoldOnEdge.enabled) {
            awaitingTeleport = true
            awaitTicksLeft = AutoScaffoldOnEdge.watchTicks
            monitoringEdgeFall = false
            edgeGraceTicksLeft = 0
            landedY = Double.NaN
            stableGroundTicks = 0
        }

        if (notify) {
            val label = if (plan.isPreFallBlock) "pre-fall" else "fallback"
            val precision = if (plan.hitTop && plan.edgeDist <= centerTolerance.toDouble()) "center" else "edge"
            notification(
                this.name,
                "Pearl thrown -> $label $precision (${plan.blockPos.x}, ${plan.blockPos.y}, ${plan.blockPos.z})",
                NotificationEvent.Severity.INFO,
            )
        }
    }

    /**
     * Simulates the player's future falling eye position and velocity over `1..timingLookaheadTicks`
     * to check if waiting yields a strictly better top-center pearl landing.
     */
    private fun hasBetterFutureWindow(current: RescuePlan): Boolean {
        var eye = player.eyePosition
        var vel = player.deltaMovement
        val lookahead = timingLookaheadTicks.coerceIn(1, 12)
        val bestScoreThreshold = current.score - 0.14

        for (t in 1..lookahead) {
            eye = eye.add(vel)
            vel = Vec3(vel.x * 0.91, (vel.y - PLAYER_GRAVITY) * PLAYER_AIR_DRAG, vel.z * 0.91)

            // Never wait if we are about to hit bottom/void too deeply
            if (eye.y < world.minY + 4.0) return false

            val future = computeAndVerifyAim(current.blockPos, current.isPreFallBlock, eye, vel)
            if (future != null && future.hitTop && future.score < bestScoreThreshold) {
                return true
            }
        }
        return false
    }

    private fun recordSupportingBlocks() {
        val bb = player.boundingBox
        val yCheck = floor(player.y - 0.05).toInt()
        val samples = arrayOf(
            BlockPos(floor(player.x).toInt(), yCheck, floor(player.z).toInt()),
            BlockPos(floor(bb.minX).toInt(), yCheck, floor(bb.minZ).toInt()),
            BlockPos(floor(bb.maxX).toInt(), yCheck, floor(bb.minZ).toInt()),
            BlockPos(floor(bb.minX).toInt(), yCheck, floor(bb.maxZ).toInt()),
            BlockPos(floor(bb.maxX).toInt(), yCheck, floor(bb.maxZ).toInt()),
        )

        for (pos in samples) {
            if (isSafeLandingBlock(pos)) {
                pushRecentSafeBlock(pos)
                break
            }
        }
    }

    private fun pushRecentSafeBlock(pos: BlockPos) {
        if (recentSafeBlocks.firstOrNull() == pos) return
        recentSafeBlocks.remove(pos)
        recentSafeBlocks.addFirst(pos.immutable())
        while (recentSafeBlocks.size > MAX_RECENT_SAFE_BLOCKS) {
            recentSafeBlocks.removeLast()
        }
    }

    private fun findRescuePlan(): RescuePlan? {
        val eye = player.eyePosition
        val vel = player.deltaMovement

        // Priority 1: Pre-fall block(s), selecting the plan with the best top-center score
        var bestPreFall: RescuePlan? = null
        for (preFallPos in recentSafeBlocks) {
            if (!isSafeLandingBlock(preFallPos)) continue
            val plan = computeAndVerifyAim(preFallPos, isPreFallBlock = true, eye, vel) ?: continue
            if (bestPreFall == null || plan.score < bestPreFall.score) {
                bestPreFall = plan
                // Early return if we already found a clean dead-center hit on the most recent block
                if (plan.hitTop && plan.edgeDist <= centerTolerance.toDouble() * 0.75) {
                    return plan
                }
            }
        }
        if (bestPreFall != null) return bestPreFall

        // Priority 2: Nearby safe solid blocks
        val px = floor(player.x).toInt()
        val py = floor(player.y).toInt()
        val pz = floor(player.z).toInt()
        val r = searchRadius
        val rSq = r * r
        val minY = max(world.minY + 1, py - verticalSearchRange)
        val maxY = minOf(world.maxY - 2, py + verticalSearchRange)

        data class ScoredCandidate(val pos: BlockPos, val score: Double)
        val candidates = ArrayList<ScoredCandidate>(64)
        val mutable = BlockPos.MutableBlockPos()

        for (dx in -r..r) {
            val dxSq = dx * dx
            for (dz in -r..r) {
                val horizSq = dxSq + dz * dz
                if (horizSq > rSq || horizSq == 0) continue
                for (y in maxY downTo minY) {
                    mutable.set(px + dx, y, pz + dz)
                    if (!isSafeLandingBlock(mutable)) continue

                    val dist = sqrt(horizSq.toDouble() + (y - py) * (y - py).toDouble())
                    if (dist < 1.2) continue

                    val heightPenalty = if (y < py - 2) (py - y) * 1.4 else abs(y - py) * 0.45
                    candidates.add(ScoredCandidate(mutable.immutable(), dist + heightPenalty))
                    break
                }
            }
        }

        candidates.sortBy { it.score }

        var bestFallback: RescuePlan? = null
        val limit = minOf(candidates.size, MAX_FALLBACK_CANDIDATES)
        for (i in 0 until limit) {
            val plan = computeAndVerifyAim(candidates[i].pos, isPreFallBlock = false, eye, vel) ?: continue
            if (bestFallback == null || plan.score < bestFallback.score) {
                bestFallback = plan
                if (plan.hitTop && plan.edgeDist <= centerTolerance.toDouble() * 0.85) {
                    return plan
                }
            }
        }

        return bestFallback
    }

    /**
     * Evaluates candidate aim points on [blockPos], prioritizing exact top-center `(x+0.5, y+1.0, z+0.5)`
     * and scoring by surface direction (`UP` strongly preferred), distance from center, and flight ticks.
     */
    private fun computeAndVerifyAim(
        blockPos: BlockPos,
        isPreFallBlock: Boolean,
        launchEye: Vec3,
        playerVel: Vec3,
    ): RescuePlan? {
        val cx = blockPos.x + 0.5
        val cy = blockPos.y + 1.0
        val cz = blockPos.z + 0.5
        val topCenter = Vec3(cx, cy, cz)

        val dx = launchEye.x - cx
        val dz = launchEye.z - cz
        val hLen = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001)
        val nx = dx / hLen
        val nz = dz / hLen

        val aimPoints = arrayOf(
            topCenter,
            Vec3(cx - nx * 0.14, cy, cz - nz * 0.14), // Slightly beyond center for flat arcs
            Vec3(cx + nx * 0.18, cy, cz + nz * 0.18), // Slightly closer on top face
            Vec3(cx + nx * 0.36, blockPos.y + 0.96, cz + nz * 0.36),
            Vec3(cx + nx * 0.46, blockPos.y + 0.78, cz + nz * 0.46),
        )

        var best: RescuePlan? = null
        for (aimPoint in aimPoints) {
            val rot = SituationalProjectileAngleCalculator.calculateAngleFor(
                TrajectoryInfo.GENERIC,
                sourcePos = launchEye,
                targetPosFunction = PositionExtrapolation.constant(aimPoint),
                targetShape = EntityDimensions.fixed(0.45f, 0.16f),
            ) ?: continue

            val sim = simulatePearl(launchEye, playerVel, rot) ?: continue
            val simHit = sim.first
            val ticks = sim.second

            val hitPos = simHit.blockPos
            val hitTop = simHit.direction == Direction.UP
            val landingBlock = if (hitTop) hitPos else hitPos.relative(simHit.direction).below()
            val landsOnTarget = hitPos == blockPos || landingBlock == blockPos
            val distToCenter = hypot(simHit.location.x - cx, simHit.location.z - cz)

            if (!landsOnTarget && simHit.location.distanceTo(topCenter) > 1.35) continue
            if (!isSafeLandingBlock(hitPos) && !isSafeLandingBlock(landingBlock)) continue

            // Scoring: lower is better. Dead-center TOP surface wins decisively!
            val topPenalty = if (hitTop) 0.0 else 1.85
            val targetPenalty = if (hitPos == blockPos) 0.0 else 0.75
            val edgePenalty = distToCenter * 2.4
            val timePenalty = ticks * 0.015
            val totalScore = topPenalty + targetPenalty + edgePenalty + timePenalty

            if (best == null || totalScore < best.score) {
                best = RescuePlan(
                    blockPos = blockPos,
                    aimPoint = aimPoint,
                    hitLocation = simHit.location,
                    hitTop = hitTop,
                    edgeDist = distToCenter,
                    score = totalScore,
                    rotation = rot,
                    isPreFallBlock = isPreFallBlock,
                )
            }
        }
        return best
    }

    /**
     * Fast zero-garbage ballistic simulation matching vanilla MC `ThrownEnderpearl` launch & drag.
     */
    private fun simulatePearl(
        launchEye: Vec3,
        playerVel: Vec3,
        rotation: Rotation,
    ): Pair<BlockHitResult, Int>? {
        val yawRad = rotation.yaw * DEG_TO_RAD
        val pitchRad = rotation.pitch * DEG_TO_RAD

        var vx = -sin(yawRad) * cos(pitchRad) * PEARL_SPEED + playerVel.x
        var vy = -sin(pitchRad) * PEARL_SPEED + (if (player.onGround()) 0.0 else playerVel.y)
        var vz = cos(yawRad) * cos(pitchRad) * PEARL_SPEED + playerVel.z

        var px = launchEye.x
        var py = launchEye.y - 0.1
        var pz = launchEye.z
        val mutable = BlockPos.MutableBlockPos()

        for (tick in 1..MAX_SIMULATED_TICKS) {
            val from = Vec3(px, py, pz)
            val to = Vec3(px + vx, py + vy, pz + vz)
            val hit = world.clip(
                ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
            )
            if (hit.type == HitResult.Type.BLOCK) {
                return hit to tick
            }

            px = to.x
            py = to.y
            pz = to.z
            if (py < world.minY - 8.0) return null

            val state = world.getBlockState(mutable.set(px, py, pz))
            val drag = if (!state.fluidState.isEmpty) PEARL_WATER_DRAG else PEARL_DRAG
            vx *= drag
            vy = vy * drag - PEARL_GRAVITY
            vz *= drag
        }
        return null
    }

    private fun isSafeLandingBlock(pos: BlockPos): Boolean {
        val state = pos.state ?: return false
        if (state.isAir || !pos.canStandOn()) return false

        val block = state.block
        if (
            block == Blocks.LAVA ||
            block == Blocks.FIRE ||
            block == Blocks.SOUL_FIRE ||
            block == Blocks.MAGMA_BLOCK ||
            block == Blocks.CACTUS ||
            block == Blocks.SWEET_BERRY_BUSH ||
            block == Blocks.POWDER_SNOW
        ) {
            return false
        }

        val above1 = pos.above()
        val above2 = above1.above()
        val s1 = above1.state ?: return false
        val s2 = above2.state ?: return false

        if (!s1.getCollisionShape(world, above1).isEmpty || !s2.getCollisionShape(world, above2).isEmpty) {
            return false
        }
        if (s1.block == Blocks.LAVA || s1.block == Blocks.FIRE || s1.block == Blocks.SOUL_FIRE) {
            return false
        }
        if (s2.block == Blocks.LAVA || s2.block == Blocks.FIRE || s2.block == Blocks.SOUL_FIRE) {
            return false
        }

        return true
    }

    private fun isOverVoid(): Boolean {
        val checkBox = player.boundingBox.setMinY(world.minY.toDouble())
        return world.getBlockCollisions(player, checkBox).allEmpty()
    }

    private fun hasSafeGroundDirectlyBelow(distance: Double): Boolean {
        val minY = max(world.minY.toDouble(), player.y - distance)
        val checkBox = player.boundingBox.setMinY(minY)
        return !world.getBlockCollisions(player, checkBox).allEmpty()
    }
}
