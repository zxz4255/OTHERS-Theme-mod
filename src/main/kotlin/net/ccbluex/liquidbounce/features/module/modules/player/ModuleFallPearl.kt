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
package net.ccbluex.liquidbounce.features.module.modules.player

import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.events.RotationUpdateEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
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
import net.ccbluex.liquidbounce.utils.render.trajectory.TrajectoryInfoRenderer
import net.ccbluex.liquidbounce.utils.render.trajectory.TrajectoryType
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.EntityDimensions
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * FallPearl module (Auto Fall-Recovery Pearl / PearlClutch)
 *
 * When jumping or stepping off a block edge and falling downward, automatically rotates
 * and throws an ender pearl onto a safe block — prioritizing the block the player jumped
 * from before falling, and otherwise finding the best reachable safe block nearby.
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
    private val aimTolerance by float("AimTolerance", 3.0f, 0.5f..15.0f, "°")
    private val maxRotateTicks by int("MaxRotateTicks", 10, 1..30, "ticks")
    private val slotResetDelay by int("SlotResetDelay", 1, 0..20, "ticks")
    private val cooldown by int("Cooldown", 20, 1..100, "ticks")
    private val rearmOnGround by boolean("RearmOnGround", true)
    private val renderTarget by boolean("RenderTarget", true)
    private val notify by boolean("Notification", true)

    private val rotations = tree(RotationsValueGroup(this))

    private const val MAX_RECENT_SAFE_BLOCKS = 6
    private const val MAX_SIMULATED_TICKS = 90
    private const val MAX_FALLBACK_CANDIDATES = 28

    private data class RescuePlan(
        val blockPos: BlockPos,
        val aimPoint: Vec3,
        val rotation: Rotation,
        val isPreFallBlock: Boolean,
    )

    private val recentSafeBlocks = ArrayDeque<BlockPos>()
    private var peakAirY: Double = Double.NaN
    private var activePlan: RescuePlan? = null
    private var rotateTicks: Int = 0
    private var cooldownTicks: Int = 0
    private var thrownThisFall: Boolean = false
    private var lastHighlightedBlock: BlockPos? = null
    private var highlightTicks: Int = 0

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
        cooldownTicks = 0
        thrownThisFall = false
        lastHighlightedBlock = null
        highlightTicks = 0
    }

    @Suppress("unused")
    private val rotationHandler = handler<RotationUpdateEvent> {
        val plan = activePlan ?: return@handler
        // Recompute rotation dynamically from live player position while falling
        val refreshed = computeAndVerifyAim(plan.blockPos, plan.isPreFallBlock)
        val rot = refreshed?.rotation ?: plan.rotation
        if (refreshed != null) {
            activePlan = refreshed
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
        if (cooldownTicks > 0) {
            cooldownTicks--
        }
        if (highlightTicks > 0) {
            highlightTicks--
            if (highlightTicks == 0) {
                lastHighlightedBlock = null
            }
        }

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
            return@handler
        }

        if (exempt) {
            peakAirY = player.y
            activePlan = null
            currentTargetRotation = null
            rotateTicks = 0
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
            return@handler
        }

        // If we already have an active rescue plan, wait until rotation aligns (or maxRotateTicks) and throw!
        val currentPlan = activePlan
        if (currentPlan != null) {
            val refreshed = computeAndVerifyAim(currentPlan.blockPos, currentPlan.isPreFallBlock)
            val planToUse = refreshed ?: currentPlan
            activePlan = planToUse
            currentTargetRotation = planToUse.rotation
            rotateTicks++

            val angleDiff = RotationManager.serverRotation.directionAngleTo(planToUse.rotation)
            if (angleDiff <= aimTolerance || rotateTicks >= maxRotateTicks) {
                throwPearl(pearlSlot, planToUse)
            }
            return@handler
        }

        if (thrownThisFall || cooldownTicks > 0) {
            return@handler
        }

        // Trigger only when actually falling downward after leaving a block edge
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

        // 1) Prioritize the block(s) the player stood on before jumping off, then fallback to nearby blocks
        val plan = findRescuePlan() ?: return@handler
        activePlan = plan
        currentTargetRotation = plan.rotation
        lastHighlightedBlock = plan.blockPos
        highlightTicks = 40
        rotateTicks = 0

        // Immediately push rotation target so we don't lose a tick while falling
        RotationManager.setRotationTarget(
            rotations.toRotationTarget(plan.rotation),
            Priority.IMPORTANT_FOR_PLAYER_LIFE,
            this@ModuleFallPearl,
        )

        if (RotationManager.serverRotation.directionAngleTo(plan.rotation) <= aimTolerance) {
            throwPearl(pearlSlot, plan)
        }
    }

    @Suppress("unused")
    private val worldRenderHandler = handler<WorldRenderEvent> { event ->
        if (!renderTarget) return@handler
        val blockPos = activePlan?.blockPos ?: lastHighlightedBlock ?: return@handler

        event.renderEnvironment {
            val color = if (activePlan?.isPreFallBlock != false) {
                Color4b(0x46, 0x77, 0xFF, 0xFF)
            } else {
                Color4b(0x2D, 0xCC, 0x70, 0xFF)
            }
            withPositionRelativeToCamera(blockPos) {
                drawBox(FULL_BOX, color.with(a = 70), color.with(a = 220))
            }
        }
    }

    private fun throwPearl(slot: HotbarItemSlot, plan: RescuePlan) {
        useHotbarSlotOrOffhand(
            slot = slot,
            ticksUntilReset = slotResetDelay,
            yRot = plan.rotation.yaw,
            xRot = plan.rotation.pitch,
        )
        thrownThisFall = rearmOnGround
        cooldownTicks = cooldown
        lastHighlightedBlock = plan.blockPos
        highlightTicks = 40
        activePlan = null
        currentTargetRotation = null
        rotateTicks = 0

        if (notify) {
            val label = if (plan.isPreFallBlock) "pre-fall block" else "fallback block"
            notification(
                this.name,
                "Pearl thrown at $label (${plan.blockPos.x}, ${plan.blockPos.y}, ${plan.blockPos.z})",
                NotificationEvent.Severity.INFO,
            )
        }
    }

    /**
     * Records the exact solid block(s) beneath the player's feet while standing on ground,
     * including corner samples so standing on a block edge before jumping still captures it.
     */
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

    /**
     * Finds the best valid pearl target block:
     * 1. Prioritizes the pre-fall block(s) the player jumped off.
     * 2. Otherwise searches nearby safe solid blocks and picks the best reachable trajectory.
     */
    private fun findRescuePlan(): RescuePlan? {
        // Priority 1: Pre-fall block first, then recent safe blocks walked across before jumping
        for (preFallPos in recentSafeBlocks) {
            if (!isSafeLandingBlock(preFallPos)) continue
            val plan = computeAndVerifyAim(preFallPos, isPreFallBlock = true)
            if (plan != null) {
                return plan
            }
        }

        // Priority 2: Search nearby safe landing blocks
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

                    // Prefer closer blocks that are near or slightly above the player's current elevation
                    val heightPenalty = if (y < py - 2) (py - y) * 1.4 else abs(y - py) * 0.45
                    val score = dist + heightPenalty
                    candidates.add(ScoredCandidate(mutable.immutable(), score))
                    // Once we find the highest valid surface in this (x,z) column, skip blocks underneath it
                    break
                }
            }
        }

        candidates.sortBy { it.score }

        val limit = minOf(candidates.size, MAX_FALLBACK_CANDIDATES)
        for (i in 0 until limit) {
            val plan = computeAndVerifyAim(candidates[i].pos, isPreFallBlock = false)
            if (plan != null) {
                return plan
            }
        }

        return null
    }

    /**
     * Computes ballistic ender-pearl angles toward [blockPos] (trying top center first,
     * then the upper edge facing the player in case the player has already dropped below the ledge)
     * and simulates the trajectory to verify it actually hits a safe surface without being blocked.
     */
    private fun computeAndVerifyAim(blockPos: BlockPos, isPreFallBlock: Boolean): RescuePlan? {
        val topCenter = Vec3(blockPos.x + 0.5, blockPos.y + 1.0, blockPos.z + 0.5)

        // Compute an upper-rim aim point biased slightly toward the player for ledge saves
        val dx = player.x - topCenter.x
        val dz = player.z - topCenter.z
        val hLen = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001)
        val edgePoint = Vec3(
            blockPos.x + 0.5 + (dx / hLen) * 0.42,
            blockPos.y + 0.92,
            blockPos.z + 0.5 + (dz / hLen) * 0.42,
        )
        val sideUpperPoint = Vec3(
            blockPos.x + 0.5 + (dx / hLen) * 0.48,
            blockPos.y + 0.72,
            blockPos.z + 0.5 + (dz / hLen) * 0.48,
        )

        val aimPoints = arrayOf(topCenter, edgePoint, sideUpperPoint)
        val sourcePos = player.position()

        for (aimPoint in aimPoints) {
            val rot = SituationalProjectileAngleCalculator.calculateAngleFor(
                TrajectoryInfo.GENERIC,
                sourcePos = sourcePos,
                targetPosFunction = PositionExtrapolation.constant(aimPoint),
                targetShape = EntityDimensions.fixed(0.6f, 0.2f),
            ) ?: continue

            val simHit = TrajectoryInfoRenderer.getHypotheticalTrajectory(
                simulationOwner = player,
                trajectoryInfo = TrajectoryInfo.GENERIC,
                trajectoryType = TrajectoryType.EnderPearl,
                rotation = rot,
            ).runSimulation(MAX_SIMULATED_TICKS).hitResult ?: continue

            if (simHit.type != HitResult.Type.BLOCK || simHit !is BlockHitResult) continue

            val hitPos = simHit.blockPos
            val distToAim = simHit.location.distanceTo(aimPoint)

            // Accept if the pearl lands on/next to our target block OR lands on another verified safe block close to it
            val landsOnTarget = hitPos == blockPos || distToAim <= 1.75
            val landingBlock = if (simHit.direction.stepY > 0) hitPos else hitPos.relative(simHit.direction).below()
            val hitSafe = isSafeLandingBlock(hitPos) || isSafeLandingBlock(landingBlock)

            if (landsOnTarget && hitSafe) {
                return RescuePlan(
                    blockPos = blockPos,
                    aimPoint = aimPoint,
                    rotation = rot,
                    isPreFallBlock = isPreFallBlock,
                )
            }
        }

        return null
    }

    /**
     * Checks that [pos] has a sturdy top surface, is not hazardous, and has 2 blocks of clear headroom above.
     */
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
