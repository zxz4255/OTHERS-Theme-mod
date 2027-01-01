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

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Pose
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.level.block.BarrierBlock
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CactusBlock
import net.minecraft.world.level.block.CarpetBlock
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.EndPortalBlock
import net.minecraft.world.level.block.EndPortalFrameBlock
import net.minecraft.world.level.block.EnderChestBlock
import net.minecraft.world.level.block.FenceBlock
import net.minecraft.world.level.block.FenceGateBlock
import net.minecraft.world.level.block.IronBarsBlock
import net.minecraft.world.level.block.LadderBlock
import net.minecraft.world.level.block.LeavesBlock
import net.minecraft.world.level.block.PowderSnowBlock
import net.minecraft.world.level.block.SkullBlock
import net.minecraft.world.level.block.SlabBlock
import net.minecraft.world.level.block.SnowLayerBlock
import net.minecraft.world.level.block.StainedGlassBlock
import net.minecraft.world.level.block.StairBlock
import net.minecraft.world.level.block.SweetBerryBushBlock
import net.minecraft.world.level.block.TintedGlassBlock
import net.minecraft.world.level.block.TrapDoorBlock
import net.minecraft.world.level.block.WallBlock
import net.minecraft.world.level.block.WebBlock
import net.minecraft.world.level.block.piston.MovingPistonBlock
import net.minecraft.world.level.block.piston.PistonBaseBlock
import net.minecraft.world.level.block.piston.PistonHeadBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import java.util.ArrayDeque
import java.util.Collections
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 1:1 port of Krs `MainPathFinder`, `PathFinder`, `PathHub`, `LinearPathFinder`, `Teleportation.resolveSpreadTicks`,
 * and `EntityExtension.isFallingToVoid`.
 */
object KrsPathFinder {

    private const val BOX_EPSILON = 1.0E-7
    private const val MAX_SCAN_NODES = 32
    internal const val MAX_DASH_DISTANCE_SQUARED = 5.0 * 5.0

    private const val MIN_NODES = 400
    private const val MAX_NODES = 6000
    private const val MAX_TICK_NODES = 8000
    private const val MAX_ENCLOSURE_NODES = 512
    private const val HOP_COST = 2.0
    private const val PRECISE_WEIGHT = 2.0
    private const val GREEDY_WEIGHT = 5.0

    private val DIRECTIONS = arrayOf(
        Direction.EAST,
        Direction.WEST,
        Direction.SOUTH,
        Direction.NORTH,
        Direction.UP,
        Direction.DOWN,
    )

    private const val NOT_PASSABLE: Byte = 1
    private const val PASSABLE: Byte = 2
    private val passableCache = Long2ByteOpenHashMap()
    private val collisionCache = Long2ObjectOpenHashMap<Array<AABB>>()
    private val standingCache = Long2DoubleOpenHashMap()
    private val NO_BOXES = emptyArray<AABB>()
    private var cacheLevel: Any? = null
    private var cachePlayer: Any? = null
    private var cacheTick = Long.MIN_VALUE
    private var tickNodes = 0

    fun resolveSpreadTicks(adaptive: Boolean, fixedTicks: Int, pathCount: Int): Int {
        if (!adaptive) {
            return fixedTicks.coerceIn(0, 60)
        }
        return max(1, pathCount - 1)
    }

    fun isFallingToVoid(entity: Entity, offsetX: Double = 0.0, offsetY: Double = 0.0, offsetZ: Double = 0.0): Boolean {
        val level = mc.level ?: return false
        val box = entity.boundingBox.move(offsetX, offsetY, offsetZ)
        val minY = level.minY
        if (box.minY < minY) return true

        val probeBox = AABB(
            box.minX,
            minY.toDouble(),
            box.minZ,
            box.maxX,
            box.maxY,
            box.maxZ,
        )
        return level.getBlockCollisions(entity, probeBox).none { !it.isEmpty }
    }

    fun standingBox(feet: Vec3): AABB? {
        val player = mc.player ?: return null
        val dimensions = player.getDimensions(Pose.STANDING)
        val halfWidth = dimensions.width() / 2.0 - BOX_EPSILON
        val height = dimensions.height() - BOX_EPSILON * 2.0
        return AABB(
            feet.x - halfWidth,
            feet.y + BOX_EPSILON,
            feet.z - halfWidth,
            feet.x + halfWidth,
            feet.y + BOX_EPSILON + height,
            feet.z + halfWidth,
        )
    }

    fun isValid(x: Int, y: Int, z: Int, checkGround: Boolean): Boolean {
        if (mc.level == null) return false
        val pos = BlockPos.MutableBlockPos(x, y, z)
        if (isObstructed(pos) || isObstructed(pos.setY(y + 1))) {
            return false
        }
        pos.setY(y - 1)
        return (!checkGround || isNotPassable(pos)) && canWalkOn(pos)
    }

    private fun isObstructed(block: BlockPos): Boolean {
        val level = mc.level ?: return true
        return isNotPassable(block) && level.getBlockState(block).block !is LadderBlock
    }

    private fun useCache(): Boolean {
        val level = mc.level ?: return false
        val player = mc.player ?: return false
        if (!mc.isSameThread) return false

        val tick = player.tickCount.toLong()
        if (cacheLevel !== level || cachePlayer !== player || cacheTick != tick) {
            passableCache.clear()
            collisionCache.clear()
            standingCache.clear()
            cacheLevel = level
            cachePlayer = player
            cacheTick = tick
            tickNodes = 0
        }
        return true
    }

    fun isNotPassable(block: BlockPos): Boolean {
        if (mc.level == null) return true
        if (!useCache()) return computeNotPassable(block)

        val key = block.asLong()
        val cached = passableCache.get(key)
        if (cached.toInt() != 0) {
            return cached == NOT_PASSABLE
        }

        val notPassable = computeNotPassable(block)
        passableCache.put(key, if (notPassable) NOT_PASSABLE else PASSABLE)
        return notPassable
    }

    fun collisionBoxes(x: Int, y: Int, z: Int): Array<AABB> {
        if (mc.level == null) return NO_BOXES
        if (!useCache()) return computeCollisionBoxes(x, y, z)

        val key = BlockPos.asLong(x, y, z)
        var cached = collisionCache.get(key)
        if (cached == null) {
            cached = computeCollisionBoxes(x, y, z)
            collisionCache.put(key, cached)
        }
        return cached
    }

    private fun computeCollisionBoxes(x: Int, y: Int, z: Int): Array<AABB> {
        val level = mc.level ?: return NO_BOXES
        if (!level.hasChunk(x shr 4, z shr 4)) {
            return arrayOf(AABB(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0))
        }

        val pos = BlockPos(x, y, z)
        val state = level.getBlockState(pos)
        if (state.isAir) return NO_BOXES

        val block = state.block
        if (block is WebBlock || block is EndPortalBlock ||
            block is CactusBlock || block is MovingPistonBlock ||
            block is SweetBerryBushBlock || block is PowderSnowBlock ||
            block is DoorBlock
        ) {
            return arrayOf(AABB(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0))
        }

        val context = mc.player?.let { CollisionContext.of(it) } ?: CollisionContext.empty()
        val shape = state.getCollisionShape(level, pos, context)
        if (shape.isEmpty) return NO_BOXES

        val boxes = shape.toAabbs()
        return Array(boxes.size) { idx -> boxes[idx].move(x.toDouble(), y.toDouble(), z.toDouble()) }
    }

    fun collides(box: AABB): Boolean {
        val minX = Mth.floor(box.minX)
        val maxX = Mth.floor(box.maxX)
        val minY = Mth.floor(box.minY) - 1
        val maxY = Mth.floor(box.maxY)
        val minZ = Mth.floor(box.minZ)
        val maxZ = Mth.floor(box.maxZ)

        for (x in minX..maxX) {
            for (z in minZ..maxZ) {
                for (y in minY..maxY) {
                    for (solid in collisionBoxes(x, y, z)) {
                        if (solid.intersects(box)) return true
                    }
                }
            }
        }
        return false
    }

    fun standingHeight(x: Int, y: Int, z: Int): Double {
        if (mc.level == null || mc.player == null) return Double.NaN
        if (!useCache()) return computeStandingHeight(x, y, z)

        val key = BlockPos.asLong(x, y, z)
        if (standingCache.containsKey(key)) {
            return standingCache.get(key)
        }
        val height = computeStandingHeight(x, y, z)
        standingCache.put(key, height)
        return height
    }

    private fun computeStandingHeight(x: Int, y: Int, z: Int): Double {
        if (fits(x + 0.5, y.toDouble(), z + 0.5)) {
            return y.toDouble()
        }

        var top = y.toDouble()
        for (solid in collisionBoxes(x, y, z)) {
            if (solid.maxY > top) {
                top = solid.maxY
            }
        }

        if (top > y && top < y + 1.0 && fits(x + 0.5, top, z + 0.5)) {
            return top
        }
        return Double.NaN
    }

    private fun fits(x: Double, y: Double, z: Double): Boolean {
        val level = mc.level ?: return false
        val box = standingBox(Vec3(x, y, z)) ?: return false
        return level.worldBorder.isWithinBounds(box) && !collides(box)
    }

    private fun computeNotPassable(block: BlockPos): Boolean {
        val level = mc.level ?: return true
        val state = level.getBlockState(block)
        val b = state.block

        return b is AbstractSkullBlock ||
            b is SnowLayerBlock ||
            b === Blocks.GRASS_BLOCK ||
            b === Blocks.MYCELIUM ||
            b === Blocks.PODZOL ||
            b is DoorBlock ||
            b is LeavesBlock ||
            b is SlabBlock ||
            b is StairBlock ||
            b is CactusBlock ||
            b is ChestBlock ||
            b is EnderChestBlock ||
            b is SkullBlock ||
            b is IronBarsBlock ||
            b is FenceBlock ||
            b is WallBlock ||
            b is TintedGlassBlock ||
            b is StainedGlassBlock ||
            b is PistonBaseBlock ||
            b is MovingPistonBlock ||
            b is PistonHeadBlock ||
            b is TrapDoorBlock ||
            b is EndPortalFrameBlock ||
            b is EndPortalBlock ||
            b is BedBlock ||
            b is WebBlock ||
            b is BarrierBlock ||
            b is LadderBlock ||
            b is CarpetBlock ||
            b.defaultBlockState().isRedstoneConductor(level, block) ||
            !state.getCollisionShape(level, block).isEmpty
    }

    private fun canWalkOn(block: BlockPos): Boolean {
        val level = mc.level ?: return false
        val b = level.getBlockState(block).block
        return b !is FenceBlock && b !is FenceGateBlock && b !is WallBlock && b !== Blocks.BARRIER
    }

    fun isClearSegment(from: Vec3?, to: Vec3?): Boolean {
        val level = mc.level ?: return false
        if (mc.player == null || !isFinite(from) || !isFinite(to)) return false
        val f = from!!
        val t = to!!

        val startBox = standingBox(f) ?: return false
        if (!level.worldBorder.isWithinBounds(startBox.move(t.subtract(f)))) {
            return false
        }

        val dx = t.x - f.x
        val dy = t.y - f.y
        val dz = t.z - f.z

        if (!sweepClear(startBox, dx, dy, dz)) return false

        var movingAxes = 0
        if (dx != 0.0) movingAxes++
        if (dy != 0.0) movingAxes++
        if (dz != 0.0) movingAxes++
        if (movingAxes <= 1) return true

        var box = startBox
        if (dy != 0.0) {
            if (!sweepClear(box, 0.0, dy, 0.0)) return false
            box = box.move(0.0, dy, 0.0)
        }

        if (abs(dx) < abs(dz)) {
            if (dz != 0.0) {
                if (!sweepClear(box, 0.0, 0.0, dz)) return false
                box = box.move(0.0, 0.0, dz)
            }
            return dx == 0.0 || sweepClear(box, dx, 0.0, 0.0)
        }

        if (dx != 0.0) {
            if (!sweepClear(box, dx, 0.0, 0.0)) return false
            box = box.move(dx, 0.0, 0.0)
        }
        return dz == 0.0 || sweepClear(box, 0.0, 0.0, dz)
    }

    private fun sweepClear(startBox: AABB, dx: Double, dy: Double, dz: Double): Boolean {
        val endBox = startBox.move(dx, dy, dz)
        val swept = startBox.minmax(endBox)
        val minX = Mth.floor(swept.minX)
        val maxX = Mth.floor(swept.maxX)
        val minY = Mth.floor(swept.minY) - 1
        val maxY = Mth.floor(swept.maxY)
        val minZ = Mth.floor(swept.minZ)
        val maxZ = Mth.floor(swept.maxZ)

        for (x in minX..maxX) {
            for (z in minZ..maxZ) {
                for (y in minY..maxY) {
                    for (solid in collisionBoxes(x, y, z)) {
                        if (!solid.intersects(swept)) continue
                        if (startBox.intersects(solid)) {
                            if (endBox.intersects(solid)) return false
                            continue
                        }
                        if (sweepHits(startBox, dx, dy, dz, solid)) return false
                    }
                }
            }
        }
        return true
    }

    private fun sweepHits(box: AABB, dx: Double, dy: Double, dz: Double, solid: AABB): Boolean {
        var enter = 0.0
        var exit = 1.0

        if (dx == 0.0) {
            if (box.minX >= solid.maxX || box.maxX <= solid.minX) return false
        } else {
            val a = (solid.minX - box.maxX) / dx
            val b = (solid.maxX - box.minX) / dx
            enter = max(enter, min(a, b))
            exit = min(exit, max(a, b))
            if (enter >= exit) return false
        }

        if (dy == 0.0) {
            if (box.minY >= solid.maxY || box.maxY <= solid.minY) return false
        } else {
            val a = (solid.minY - box.maxY) / dy
            val b = (solid.maxY - box.minY) / dy
            enter = max(enter, min(a, b))
            exit = min(exit, max(a, b))
            if (enter >= exit) return false
        }

        if (dz == 0.0) {
            return box.minZ < solid.maxZ && box.maxZ > solid.minZ
        }

        val a = (solid.minZ - box.maxZ) / dz
        val b = (solid.maxZ - box.minZ) / dz
        enter = max(enter, min(a, b))
        exit = min(exit, max(a, b))
        return enter < exit
    }

    internal fun isConnected(from: Vec3, to: Vec3): Boolean =
        isClearSegment(from, to) || findClearCorner(from, to) != null

    private fun appendConnection(path: ArrayList<Vec3>, from: Vec3, to: Vec3): Boolean {
        if (isClearSegment(from, to)) {
            path.add(to)
            return true
        }
        val corner = findClearCorner(from, to) ?: return false
        path.add(corner)
        path.add(to)
        return true
    }

    private fun findClearCorner(from: Vec3, to: Vec3): Vec3? {
        if (from.y != to.y) {
            val verticalFirst = Vec3(from.x, to.y, from.z)
            if (isClearCorner(from, verticalFirst, to)) return verticalFirst

            val horizontalFirst = Vec3(to.x, from.y, to.z)
            if (isClearCorner(from, horizontalFirst, to)) return horizontalFirst
        }

        if (from.x != to.x && from.z != to.z) {
            val xFirst = Vec3(to.x, from.y, from.z)
            if (isClearCorner(from, xFirst, to)) return xFirst

            val zFirst = Vec3(from.x, from.y, to.z)
            if (isClearCorner(from, zFirst, to)) return zFirst
        }
        return null
    }

    private fun isClearCorner(from: Vec3, corner: Vec3, to: Vec3): Boolean =
        isClearSegment(from, corner) && isClearSegment(corner, to)

    private fun getVerticalPassThroughPath(from: Vec3, to: Vec3, maxVerticalRange: Int): ArrayList<Vec3>? {
        val fromX = floor(from.x).toInt()
        val fromZ = floor(from.z).toInt()
        val toX = floor(to.x).toInt()
        val toZ = floor(to.z).toInt()
        val yDistance = abs(to.y - from.y)

        if (fromX != toX || fromZ != toZ || yDistance <= 0.0 || yDistance > maxVerticalRange) {
            return null
        }

        val path = ArrayList<Vec3>()
        val steps = max(1, ceil(yDistance).toInt())
        for (i in 1..steps) {
            val progress = i.toDouble() / steps
            path.add(Vec3(from.x, from.y + (to.y - from.y) * progress, from.z))
        }
        return path
    }

    fun computePath(
        topFrom: Vec3,
        to: Vec3,
        linearMode: Boolean = false,
        linearSteps: Int = 5,
        verticalPassThrough: Boolean = false,
        maxVerticalRange: Int = 5,
    ): ArrayList<Vec3> {
        if (!isFinite(topFrom) || !isFinite(to) || mc.level == null) {
            return ArrayList()
        }

        if (linearMode) {
            return computeLinearPaths(
                BlockPos(floor(topFrom.x).toInt(), floor(topFrom.y).toInt(), floor(topFrom.z).toInt()),
                BlockPos(floor(to.x).toInt(), floor(to.y).toInt(), floor(to.z).toInt()),
                linearSteps,
                4,
            )
        }

        if (verticalPassThrough) {
            getVerticalPassThroughPath(topFrom, to, maxVerticalRange)?.let { return it }
        }

        return computeReconstructPath(topFrom, to)
    }

    private fun computeLinearPaths(startPos: BlockPos, endPos: BlockPos, blockPerStep: Int, maxSteps: Int): ArrayList<Vec3> {
        val path = ArrayList<Vec3>()
        if (mc.player == null || blockPerStep <= 0 || maxSteps <= 0) return path

        val dx = (endPos.x - startPos.x).toDouble()
        val dy = (endPos.y - startPos.y).toDouble()
        val dz = (endPos.z - startPos.z).toDouble()
        val totalDistance = sqrt(dx * dx + dy * dy + dz * dz)
        if (!totalDistance.isFinite() || totalDistance == 0.0) return path

        val totalSteps = min(ceil(totalDistance / blockPerStep).toInt(), maxSteps)
        for (i in 1..totalSteps) {
            val t = i.toDouble() / totalSteps
            path.add(Vec3(startPos.x + t * dx, startPos.y + t * dy, startPos.z + t * dz))
        }
        return path
    }

    private fun resolveStandable(target: Vec3): Vec3 {
        if (isClearSegment(target, target)) return target

        val blockX = Mth.floor(target.x)
        val blockY = Mth.floor(target.y)
        val blockZ = Mth.floor(target.z)
        val centered = Vec3(blockX + 0.5, target.y, blockZ + 0.5)
        if (isClearSegment(centered, centered)) return centered

        val feet = standingHeight(blockX, blockY, blockZ)
        return if (feet.isNaN()) target else Vec3(centered.x, feet, centered.z)
    }

    private fun computeReconstructPath(topFrom: Vec3, target: Vec3): ArrayList<Vec3> {
        val to = resolveStandable(target)
        val path = ArrayList<Vec3>()
        path.add(topFrom)

        if (topFrom.distanceToSqr(to) <= MAX_DASH_DISTANCE_SQUARED && isClearSegment(topFrom, to)) {
            path.add(to)
            return path
        }

        val finder = AStarInstance(topFrom, to)
        finder.compute()

        val nodes = finder.path
        if (nodes.isEmpty()) return path

        val last = nodes.size - 1
        var current = topFrom
        var index = 0

        while (index < last) {
            if (current.distanceToSqr(to) <= MAX_DASH_DISTANCE_SQUARED && isClearSegment(current, to)) {
                path.add(to)
                return path
            }

            var reached = -1
            for (candidate in min(last, index + MAX_SCAN_NODES) downTo index + 1) {
                val point = nodes[candidate]
                if (current.distanceToSqr(point) <= MAX_DASH_DISTANCE_SQUARED && isClearSegment(current, point)) {
                    reached = candidate
                    break
                }
            }

            if (reached == -1) {
                reached = index + 1
                if (!appendConnection(path, current, nodes[reached])) {
                    return path
                }
            } else {
                path.add(nodes[reached])
            }

            current = nodes[reached]
            index = reached
        }

        val remaining = current.distanceToSqr(to)
        if (remaining > 1.0E-12 && remaining <= MAX_DASH_DISTANCE_SQUARED) {
            appendConnection(path, current, to)
        }

        return path
    }

    private fun isFinite(vec: Vec3?): Boolean =
        vec != null && vec.x.isFinite() && vec.y.isFinite() && vec.z.isFinite()

    private class PathHub(
        val loc: Vec3,
        val parentPathHub: PathHub?,
        val neighbourPathHub: PathHub?,
        val sqDist: Double,
        val currentCost: Double,
        val score: Double,
        val sequence: Long,
    ) : Comparable<PathHub> {
        var closed: Boolean = false

        fun getPathway(): ArrayList<Vec3> {
            val pathway = ArrayList<Vec3>()
            var hub: PathHub? = this
            while (hub != null) {
                pathway.add(hub.loc)
                hub = hub.parentPathHub
            }
            Collections.reverse(pathway)
            return pathway
        }

        override fun compareTo(other: PathHub): Int {
            val cmp = score.compareTo(other.score)
            return if (cmp != 0) cmp else sequence.compareTo(other.sequence)
        }
    }

    private class AStarInstance(
        private val startExact: Vec3,
        private val endExact: Vec3,
    ) {
        private val startVec3Path = Vec3(floor(startExact.x), floor(startExact.y), floor(startExact.z))
        private val endVec3Path = Vec3(floor(endExact.x), floor(endExact.y), floor(endExact.z))
        private val workingPathHubList = PriorityQueue<PathHub>()
        private val pathHubByLocation = Long2ObjectOpenHashMap<PathHub>()
        var path = ArrayList<Vec3>()
            private set
        private var nextSequence = 0L
        private var targetStandable = false
        private var heuristicWeight = PRECISE_WEIGHT

        fun compute() {
            path.clear()
            if (mc.level == null || mc.player == null || !isFinite(startExact) || !isFinite(endExact)) return

            useCache()
            targetStandable = isClearSegment(endExact, endExact)

            val budget = if (tickNodes < MAX_TICK_NODES) MIN_NODES else MIN_NODES / 2
            if (search(PRECISE_WEIGHT, budget) ||
                workingPathHubList.isEmpty() ||
                tickNodes >= MAX_TICK_NODES ||
                (targetStandable && isTargetEnclosed())
            ) {
                return
            }

            search(GREEDY_WEIGHT, min(MAX_TICK_NODES - tickNodes, MAX_NODES))
        }

        private fun search(weight: Double, maxNodes: Int): Boolean {
            workingPathHubList.clear()
            pathHubByLocation.clear()
            nextSequence = 0L
            heuristicWeight = weight

            var closestHub = putHub(blockKey(startVec3Path), startExact, null, null, 0.0)
            var expanded = 0

            while (expanded < maxNodes && workingPathHubList.isNotEmpty()) {
                val pathHub = workingPathHubList.poll()
                val loc = pathHub.loc
                val key = blockKey(loc)
                if (pathHubByLocation.get(key) !== pathHub) continue

                val parent = pathHub.parentPathHub
                val neighbour = pathHub.neighbourPathHub
                if (parent !== neighbour && parent != null && neighbour != null && !isClearSegment(parent.loc, loc)) {
                    putHub(key, loc, neighbour, neighbour, stepCost(neighbour, loc))
                    continue
                }

                pathHub.closed = true
                expanded++
                tickNodes++

                if (pathHub.sqDist < closestHub.sqDist) {
                    closestHub = pathHub
                }

                if (isArrival(loc)) {
                    path = pathHub.getPathway()
                    return true
                }

                expand(pathHub)
            }

            path = closestHub.getPathway()
            return false
        }

        private fun isArrival(loc: Vec3): Boolean {
            if (targetStandable &&
                loc.distanceToSqr(endExact) <= MAX_DASH_DISTANCE_SQUARED &&
                isClearSegment(loc, endExact)
            ) {
                return true
            }

            val dx = floor(loc.x) - endVec3Path.x
            val dy = floor(loc.y) - endVec3Path.y
            val dz = floor(loc.z) - endVec3Path.z
            return dx * dx + dy * dy + dz * dz <= 1.0 &&
                (!targetStandable || isConnected(loc, endExact))
        }

        private fun expand(pathHub: PathHub) {
            val from = pathHub.loc
            val parent = pathHub.parentPathHub

            for (direction in DIRECTIONS) {
                val loc = neighbour(from, direction) ?: continue
                val key = blockKey(loc)
                val known = pathHubByLocation.get(key)
                if (known != null && known.closed) continue

                val dash = parent != null && parent.loc.distanceToSqr(loc) <= MAX_DASH_DISTANCE_SQUARED
                val anchor = if (dash) parent!! else pathHub
                val cost = stepCost(anchor, loc)
                if ((known != null && known.currentCost <= cost) || !isConnected(from, loc)) continue

                putHub(key, loc, anchor, pathHub, cost)
            }
        }

        private fun isTargetEnclosed(): Boolean {
            val visited = LongOpenHashSet()
            val pending = ArrayDeque<Vec3>()
            visited.add(blockKey(endExact))
            pending.add(endExact)

            while (pending.isNotEmpty()) {
                if (visited.size > MAX_ENCLOSURE_NODES) return false
                val to = pending.poll()
                for (direction in DIRECTIONS) {
                    val loc = neighbour(to, direction) ?: continue
                    val lk = blockKey(loc)
                    if (visited.contains(lk) || !isConnected(loc, to)) continue
                    if (pathHubByLocation.containsKey(lk)) return false
                    visited.add(lk)
                    pending.add(loc)
                }
            }
            return true
        }

        private fun neighbour(from: Vec3, direction: Direction): Vec3? {
            val blockX = Mth.floor(from.x) + direction.stepX
            val blockY = Mth.floor(from.y) + direction.stepY
            val blockZ = Mth.floor(from.z) + direction.stepZ
            val feet = standingHeight(blockX, blockY, blockZ)
            return if (feet.isNaN()) null else Vec3(blockX + 0.5, feet, blockZ + 0.5)
        }

        private fun stepCost(from: PathHub, to: Vec3): Double =
            from.currentCost + from.loc.distanceTo(to) + HOP_COST

        private fun putHub(
            key: Long,
            loc: Vec3,
            parent: PathHub?,
            neighbour: PathHub?,
            cost: Double,
        ): PathHub {
            val sqDist = loc.distanceToSqr(endExact)
            val score = cost + sqrt(sqDist) * heuristicWeight
            val hub = PathHub(loc, parent, neighbour, sqDist, cost, score, nextSequence++)
            workingPathHubList.add(hub)
            pathHubByLocation.put(key, hub)
            return hub
        }

        private fun blockKey(loc: Vec3): Long =
            BlockPos.asLong(Mth.floor(loc.x), Mth.floor(loc.y), Mth.floor(loc.z))
    }
}
