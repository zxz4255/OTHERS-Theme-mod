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
package net.ccbluex.liquidbounce.features.module.modules.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.EntityHealthUpdateEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomMesh
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.renderEnvironment
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.util.ARGB
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LeavesBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.levelgen.Heightmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Spider Lily (彼岸花)
 *
 * Blankets exposed solid ground blocks around the player with a living 3D meadow of procedural
 * spider lilies (*Lycoris radiata*) featuring recurved 6-petal corollas, upturned sweeping stamens,
 * traveling breeze ripples, footstep parting, and dynamic combat blood-dyeing (white flowers bloom
 * crimson around hit and kill sites).
 */
@Suppress("MagicNumber", "LongMethod", "LongParameterList", "TooManyFunctions")
object ModuleSpiderLily : ClientModule("SpiderLily", ModuleCategories.RENDER) {

    enum class ColorMode(override val tag: String) : Tagged {
        BLOOD_DYE("BloodDye"),
        PURE_WHITE("PureWhite"),
        PURE_RED("PureRed"),
        MIXED("Mixed"),
    }

    private val colorMode by enumChoice("ColorMode", ColorMode.BLOOD_DYE)
    private val range by int("Range", 16, 6..28, "blocks")
    private val verticalRange by int("VerticalRange", 6, 3..12, "blocks")
    private val density by int("Density", 3, 1..4)
    private val scale by float("Scale", 1.0f, 0.6f..1.6f, "x")
    private val windSpeed by float("WindSpeed", 1.35f, 0.0f..3.5f)
    private val windStrength by float("WindStrength", 1.0f, 0.0f..2.5f)
    private val footParting by boolean("FootParting", true)
    private val hitDyeRadius by float("HitDyeRadius", 4.6f, 1.5f..10.0f, "m")
    private val killDyeRadius by float("KillDyeRadius", 8.8f, 3.0f..16.0f, "m")
    private val dyeDuration by float("DyeDuration", 20.0f, 4.0f..60.0f, "s")
    private val fadeBack by boolean("FadeBack", true)
    private val floatingPetals by boolean("FloatingPetals", true)
    private val allowLeaves by boolean("GrowOnLeaves", false)
    private val whiteColor by color("WhiteColor", Color4b(248, 250, 255, 255))
    private val crimsonColor by color("CrimsonColor", Color4b(236, 22, 46, 255))
    private val stemColor by color("StemColor", Color4b(54, 140, 62, 255))

    private const val MAX_BLOOD_ZONES = 28
    private const val MAX_FLOATING_PETALS = 96
    private const val TWO_PI = (PI * 2.0).toFloat()

    // Precomputed unit directions for 6 petals (every 60 deg) and 6 stamens (offset 30 deg)
    private val PETAL_COS = FloatArray(6) { i -> cos(i * (PI / 3.0)).toFloat() }
    private val PETAL_SIN = FloatArray(6) { i -> sin(i * (PI / 3.0)).toFloat() }
    private val STAMEN_COS = FloatArray(6) { i -> cos(i * (PI / 3.0) + PI / 6.0).toFloat() }
    private val STAMEN_SIN = FloatArray(6) { i -> sin(i * (PI / 3.0) + PI / 6.0).toFloat() }

    private class Stalk(
        val ox: Float,
        val oz: Float,
        val height: Float,
        val radius: Float,
        val swBase: Float,
        val swTop: Float,
        val yawCos: Float,
        val yawSin: Float,
        val leanX: Float,
        val leanZ: Float,
        val phase: Float,
        val windWaveBase: Float,
        val windZBase: Float,
        val patchNoise: Float,
        val dyeThreshold: Float,
        val mixRed: Boolean,
        val petalDx: FloatArray,
        val petalDz: FloatArray,
        val stamenDx: FloatArray,
        val stamenDz: FloatArray,
    )

    private class BlockCluster(
        val bx: Int,
        val by: Int,
        val bz: Int,
        val topY: Float,
        val lightFactor: Float,
        val stalks: Array<Stalk>,
    )

    private class BloodZone(
        val x: Double,
        val y: Double,
        val z: Double,
        val maxRadius: Float,
        val spreadSpeed: Float,
        val createdSec: Double,
        val intensity: Float,
    )

    private class DriftingPetal(
        var x: Double,
        var y: Double,
        var z: Double,
        var vx: Double,
        var vy: Double,
        var vz: Double,
        var rot: Float,
        var rotSpeed: Float,
        var size: Float,
        var ageSec: Float,
        var maxAgeSec: Float,
        var crimson: Float,
    )

    private val blockClusters = Long2ObjectOpenHashMap<BlockCluster>(2048)
    private val clusterSnapshot = ArrayList<BlockCluster>(2048)
    private val bloodZones = ArrayList<BloodZone>(MAX_BLOOD_ZONES)
    private val driftingPetals = ArrayList<DriftingPetal>(MAX_FLOATING_PETALS)
    private val trackedHealth = Int2FloatOpenHashMap(64)

    // Reusable scan cursors & per-frame flattened blood-zone SOA arrays (zero per-frame allocations)
    private val scanPos = BlockPos.MutableBlockPos()
    private val scanAbovePos = BlockPos.MutableBlockPos()
    private val bzX = FloatArray(MAX_BLOOD_ZONES)
    private val bzY = FloatArray(MAX_BLOOD_ZONES)
    private val bzZ = FloatArray(MAX_BLOOD_ZONES)
    private val bzRadSq = FloatArray(MAX_BLOOD_ZONES)
    private val bzInvRad = FloatArray(MAX_BLOOD_ZONES)
    private val bzFade = FloatArray(MAX_BLOOD_ZONES)
    private val bzInt = FloatArray(MAX_BLOOD_ZONES)
    private var bzCount = 0
    private var bzMinX = 0f
    private var bzMaxX = 0f
    private var bzMinY = 0f
    private var bzMaxY = 0f
    private var bzMinZ = 0f
    private var bzMaxZ = 0f

    private var lastScanCenterX = Int.MIN_VALUE
    private var lastScanCenterY = Int.MIN_VALUE
    private var lastScanCenterZ = Int.MIN_VALUE
    private var lastScanRange = -1
    private var lastScanVRange = -1
    private var lastScanDensity = -1
    private var lastScanAllowLeaves = false
    private var ticksSinceRefresh = 0
    private var lastFrameNanos = 0L
    private var simTimeSec = 0.0

    override fun onEnabled() {
        resetCache()
        lastFrameNanos = System.nanoTime()
    }

    override fun onDisabled() {
        resetCache()
        bloodZones.clear()
        driftingPetals.clear()
        trackedHealth.clear()
    }

    private fun resetCache() {
        blockClusters.clear()
        clusterSnapshot.clear()
        lastScanCenterX = Int.MIN_VALUE
        lastScanCenterY = Int.MIN_VALUE
        lastScanCenterZ = Int.MIN_VALUE
        ticksSinceRefresh = 0
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        resetCache()
        bloodZones.clear()
        driftingPetals.clear()
        trackedHealth.clear()
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        if (!running) return@handler
        val target = event.entity
        if (target is LivingEntity && target != mc.player) {
            spawnBloodZone(target.x, target.y, target.z, isKill = false)
        }
    }

    @Suppress("unused")
    private val healthUpdateHandler = handler<EntityHealthUpdateEvent> { event ->
        if (!running) return@handler
        val ent = event.entity
        if (ent == mc.player) return@handler
        if (event.new < event.old - 0.1f) {
            val killed = event.new <= 0.01f
            spawnBloodZone(ent.x, ent.y, ent.z, isKill = killed)
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val level = mc.level ?: return@handler
        val player = mc.player ?: return@handler

        // Track nearby combat damage & deaths even when attacks originate from projectiles/other players
        val px = player.x
        val py = player.y
        val pz = player.z
        val checkDistSq = (range + 8).toDouble().let { it * it }

        for (entity in level.entitiesForRendering()) {
            if (entity !is LivingEntity || entity == player) continue
            val dx = entity.x - px
            val dz = entity.z - pz
            if (dx * dx + dz * dz > checkDistSq) continue

            val id = entity.id
            val hp = entity.health
            val prev = if (trackedHealth.containsKey(id)) trackedHealth.get(id) else hp
            if (hp <= 0.0f && prev > 0.0f) {
                spawnBloodZone(entity.x, entity.y, entity.z, isKill = true)
            } else if ((hp < prev - 0.15f) || (entity.hurtTime == entity.hurtDuration && entity.hurtDuration > 0)) {
                spawnBloodZone(entity.x, entity.y, entity.z, isKill = false)
            }
            trackedHealth.put(id, hp)
        }
        if (trackedHealth.size > 256) {
            trackedHealth.clear()
        }

        // Refresh ground block clusters cleanly when player moves or every 8 ticks
        val cx = Mth.floor(px)
        val cy = Mth.floor(py)
        val cz = Mth.floor(pz)
        ticksSinceRefresh++

        val moved = absInt(cx - lastScanCenterX) >= 2 ||
            absInt(cy - lastScanCenterY) >= 2 ||
            absInt(cz - lastScanCenterZ) >= 2
        val settingsChanged = range != lastScanRange ||
            verticalRange != lastScanVRange ||
            density != lastScanDensity ||
            allowLeaves != lastScanAllowLeaves

        if (moved || settingsChanged || ticksSinceRefresh >= 10) {
            ticksSinceRefresh = 0
            refreshSurfaceCache(cx, cy, cz, settingsChanged)
        }

        // Spawn gentle ambient floating petals above the meadow
        if (floatingPetals && driftingPetals.size < MAX_FLOATING_PETALS && blockClusters.isNotEmpty()) {
            val spawns = if (bloodZones.isNotEmpty()) 2 else 1
            repeat(spawns) {
                if (driftingPetals.size < MAX_FLOATING_PETALS && Math.random() < 0.42) {
                    val angle = Math.random() * TWO_PI
                    val dist = 1.5 + Math.random() * min(12.0, range * 0.75)
                    val sx = px + cos(angle) * dist
                    val sz = pz + sin(angle) * dist
                    val sy = py + 0.35 + Math.random() * 1.6
                    val crimson = when (colorMode) {
                        ColorMode.PURE_RED -> 1f
                        ColorMode.PURE_WHITE -> 0f
                        ColorMode.MIXED -> if (Math.random() < 0.5) 1f else 0f
                        ColorMode.BLOOD_DYE -> computeBloodInfluenceScalar(sx, py, sz, 0.5f)
                    }
                    driftingPetals.add(
                        DriftingPetal(
                            x = sx,
                            y = sy,
                            z = sz,
                            vx = (0.28 + Math.random() * 0.32) * max(0.3f, windStrength),
                            vy = 0.14 + Math.random() * 0.24,
                            vz = (Math.random() - 0.5) * 0.25,
                            rot = (Math.random() * TWO_PI).toFloat(),
                            rotSpeed = ((Math.random() - 0.5) * 3.8).toFloat(),
                            size = (0.045 + Math.random() * 0.035).toFloat() * scale,
                            ageSec = 0f,
                            maxAgeSec = (2.8 + Math.random() * 2.6).toFloat(),
                            crimson = crimson,
                        )
                    )
                }
            }
        }
    }

    private fun spawnBloodZone(x: Double, y: Double, z: Double, isKill: Boolean) {
        val now = simTimeSec
        val targetRadius = if (isKill) killDyeRadius else hitDyeRadius
        val speed = if (isKill) 11.5f else 9.0f

        // Coalesce rapid repeated hits in the same spot so zone cap stays rich across the battlefield
        for (i in bloodZones.indices) {
            val z0 = bloodZones[i]
            val dx = z0.x - x
            val dy = z0.y - y
            val dz = z0.z - z
            if (dx * dx + dy * dy + dz * dz < 1.35 && !isKill && z0.maxRadius <= targetRadius + 0.2f) {
                bloodZones[i] = BloodZone(x, y, z, max(z0.maxRadius, targetRadius), speed, now, 1.0f)
                emitCombatPetalBurst(x, y, z, count = 4)
                return
            }
        }

        if (bloodZones.size >= MAX_BLOOD_ZONES) {
            bloodZones.removeAt(0)
        }
        bloodZones.add(
            BloodZone(
                x = x,
                y = y,
                z = z,
                maxRadius = targetRadius,
                spreadSpeed = speed,
                createdSec = now,
                intensity = if (isKill) 1.25f else 1.0f,
            )
        )
        emitCombatPetalBurst(x, y, z, count = if (isKill) 18 else 6)
    }

    private fun emitCombatPetalBurst(x: Double, y: Double, z: Double, count: Int) {
        if (!floatingPetals) return
        repeat(count) {
            if (driftingPetals.size >= MAX_FLOATING_PETALS) {
                driftingPetals.removeAt(0)
            }
            val a = Math.random() * TWO_PI
            val sp = 0.4 + Math.random() * 1.4
            driftingPetals.add(
                DriftingPetal(
                    x = x + (Math.random() - 0.5) * 0.9,
                    y = y + 0.18 + Math.random() * 0.65,
                    z = z + (Math.random() - 0.5) * 0.9,
                    vx = cos(a) * sp * 0.55,
                    vy = 0.45 + Math.random() * 0.85,
                    vz = sin(a) * sp * 0.55,
                    rot = (Math.random() * TWO_PI).toFloat(),
                    rotSpeed = ((Math.random() - 0.5) * 6.5).toFloat(),
                    size = (0.055 + Math.random() * 0.045).toFloat() * scale,
                    ageSec = 0f,
                    maxAgeSec = (2.0 + Math.random() * 2.2).toFloat(),
                    crimson = if (colorMode == ColorMode.PURE_WHITE) 0f else 1f,
                )
            )
        }
    }

    private fun refreshSurfaceCache(cx: Int, cy: Int, cz: Int, clearAll: Boolean) {
        val level = mc.level ?: return
        var dirty = false
        if (clearAll && blockClusters.isNotEmpty()) {
            blockClusters.clear()
            dirty = true
        }

        val r = range
        val rSq = r * r
        val evictRSq = (r + 2) * (r + 2)
        val vr = verticalRange
        val minY = max(level.minY, cy - vr)
        val maxY = min(level.maxY - 1, cy + vr)
        val chunkSource = level.chunkSource
        val pos = scanPos
        val abovePos = scanAbovePos

        var cachedChunkX = Int.MIN_VALUE
        var cachedChunkZ = Int.MIN_VALUE
        var cachedChunk: LevelChunk? = null

        // Pass 1: Evict out-of-range or invalidated existing clusters (~500-2000 entries vs ~80k scan cells)
        if (!clearAll && blockClusters.isNotEmpty()) {
            val iter = blockClusters.long2ObjectEntrySet().fastIterator()
            while (iter.hasNext()) {
                val c = iter.next().value
                val dx = c.bx - cx
                val dy = c.by - cy
                val dz = c.bz - cz
                if (dx * dx + dz * dz > evictRSq || absInt(dy) > vr + 2) {
                    iter.remove()
                    dirty = true
                    continue
                }
                val chunkX = c.bx shr 4
                val chunkZ = c.bz shr 4
                if (chunkX != cachedChunkX || chunkZ != cachedChunkZ) {
                    cachedChunkX = chunkX
                    cachedChunkZ = chunkZ
                    cachedChunk = chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)
                }
                val chunk = cachedChunk
                if (chunk == null || chunk.isEmpty) {
                    iter.remove()
                    dirty = true
                    continue
                }
                abovePos.set(c.bx, c.by + 1, c.bz)
                if (!isOpenAirAbove(chunk.getBlockState(abovePos))) {
                    iter.remove()
                    dirty = true
                    continue
                }
                pos.set(c.bx, c.by, c.bz)
                if (!isEligibleGround(level, pos, chunk.getBlockState(pos))) {
                    iter.remove()
                    dirty = true
                }
            }
        }

        // Pass 2: Chunk-ordered, heightmap-clamped, top-down scan reusing aboveState across Y steps
        // (cuts getBlockState lookups >50%, skips sky air & buried stone isFaceSturdy, 0 remove lookups).
        val stalksPerBlock = density
        val minChunkX = (cx - r) shr 4
        val maxChunkX = (cx + r) shr 4
        val minChunkZ = (cz - r) shr 4
        val maxChunkZ = (cz + r) shr 4

        for (chunkX in minChunkX..maxChunkX) {
            val xStart = max(cx - r, chunkX shl 4)
            val xEnd = min(cx + r, (chunkX shl 4) + 15)
            for (chunkZ in minChunkZ..maxChunkZ) {
                val chunk = chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)
                if (chunk == null || chunk.isEmpty) continue

                val zStart = max(cz - r, chunkZ shl 4)
                val zEnd = min(cz + r, (chunkZ shl 4) + 15)
                for (x in xStart..xEnd) {
                    val dx = x - cx
                    val dxSq = dx * dx
                    for (z in zStart..zEnd) {
                        val dz = z - cz
                        if (dxSq + dz * dz > rSq) continue

                        val colMaxY = min(maxY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) + 1)
                        if (colMaxY < minY) continue

                        abovePos.set(x, colMaxY + 1, z)
                        var aboveOpen = isOpenAirAbove(chunk.getBlockState(abovePos))

                        for (y in colMaxY downTo minY) {
                            pos.set(x, y, z)
                            val state = chunk.getBlockState(pos)
                            if (aboveOpen && isEligibleGround(level, pos, state)) {
                                val key = pos.asLong()
                                if (!blockClusters.containsKey(key)) {
                                    val topOffset = resolveTopOffset(level, pos, state)
                                    if (topOffset > 0.05f) {
                                        abovePos.set(x, y + 1, z)
                                        val blockLight = level.getBrightness(LightLayer.BLOCK, abovePos)
                                        val skyLight = level.getBrightness(LightLayer.SKY, abovePos)
                                        val combined = max(blockLight, skyLight).coerceIn(4, 15)
                                        val lightFactor = 0.58f + (combined / 15f) * 0.42f

                                        blockClusters.put(
                                            key,
                                            BlockCluster(
                                                bx = x,
                                                by = y,
                                                bz = z,
                                                topY = y.toFloat() + topOffset,
                                                lightFactor = lightFactor,
                                                stalks = generateStalksForBlock(x, y, z, stalksPerBlock),
                                            )
                                        )
                                        dirty = true
                                    }
                                }
                                aboveOpen = false
                            } else {
                                aboveOpen = isOpenAirAbove(state)
                            }
                        }
                    }
                }
            }
        }

        if (dirty) {
            clusterSnapshot.clear()
            clusterSnapshot.ensureCapacity(blockClusters.size)
            val snapIter = blockClusters.long2ObjectEntrySet().fastIterator()
            while (snapIter.hasNext()) {
                clusterSnapshot.add(snapIter.next().value)
            }
        }

        lastScanCenterX = cx
        lastScanCenterY = cy
        lastScanCenterZ = cz
        lastScanRange = r
        lastScanVRange = vr
        lastScanDensity = stalksPerBlock
        lastScanAllowLeaves = allowLeaves
    }

    private fun isEligibleGround(
        level: net.minecraft.world.level.Level,
        pos: BlockPos,
        state: BlockState,
    ): Boolean {
        if (state.isAir || !state.fluidState.isEmpty) return false
        val block = state.block
        if (!allowLeaves && block is LeavesBlock) return false
        if (block == Blocks.BARRIER || block == Blocks.LIGHT || block == Blocks.STRUCTURE_VOID) return false
        return state.isFaceSturdy(level, pos, Direction.UP)
    }

    private fun isOpenAirAbove(aboveState: BlockState): Boolean {
        if (!aboveState.fluidState.isEmpty) return false
        return aboveState.isAir || aboveState.canBeReplaced()
    }

    private fun resolveTopOffset(
        level: net.minecraft.world.level.Level,
        pos: BlockPos,
        state: BlockState,
    ): Float {
        val shape = state.getCollisionShape(level, pos)
        if (shape.isEmpty) return 1.0f
        return shape.max(Direction.Axis.Y).toFloat().coerceIn(0.0f, 1.0f)
    }

    private fun generateStalksForBlock(bx: Int, by: Int, bz: Int, count: Int): Array<Stalk> {
        var seed = mixHash(bx.toLong() * 73856093L xor by.toLong() * 19349663L xor bz.toLong() * 83492791L)
        return Array(count) { idx ->
            seed = mixHash(seed + idx * 0x9E3779B97F4A7C15UL.toLong())
            val r0 = hashFloat(seed)
            seed = mixHash(seed + 17L)
            val r1 = hashFloat(seed)
            seed = mixHash(seed + 31L)
            val r2 = hashFloat(seed)
            seed = mixHash(seed + 47L)
            val r3 = hashFloat(seed)
            seed = mixHash(seed + 61L)
            val r4 = hashFloat(seed)
            seed = mixHash(seed + 79L)
            val r5 = hashFloat(seed)

            // Stratified sub-cell placement so stalks spread naturally without clumping
            val cellX = if (count >= 2) (idx and 1) * 0.44f else 0.0f
            val cellZ = if (count >= 3) ((idx shr 1) and 1) * 0.44f else 0.0f
            val span = if (count >= 2) 0.38f else 0.76f
            val ox = (0.09f + cellX + r0 * span).coerceIn(0.08f, 0.92f)
            val oz = (0.09f + cellZ + r1 * span).coerceIn(0.08f, 0.92f)

            val height = 0.34f + r2 * 0.25f
            val radius = 0.155f + r3 * 0.065f
            val swBase = 0.015f * (radius / 0.18f)
            val yaw = r4 * TWO_PI
            val yawCos = cos(yaw)
            val yawSin = sin(yaw)
            val leanAngle = r5 * TWO_PI
            val leanMag = 0.025f + r2 * 0.045f

            val wxD = bx.toDouble() + ox.toDouble()
            val wzD = bz.toDouble() + oz.toDouble()
            val twoPiD = PI * 2.0
            val windWaveBase = ((wxD * 0.44 + wzD * 0.31) % twoPiD).toFloat()
            val windZBase = ((wxD * 0.33 - wzD * 0.41) % twoPiD).toFloat()
            val patchNoise = 0.5f +
                0.28f * sin(wxD * 0.85 + wzD * 0.62).toFloat() +
                0.22f * cos(wxD * 1.41 - wzD * 1.18).toFloat()

            val petalDx = FloatArray(6) { p -> PETAL_COS[p] * yawCos - PETAL_SIN[p] * yawSin }
            val petalDz = FloatArray(6) { p -> PETAL_COS[p] * yawSin + PETAL_SIN[p] * yawCos }
            val stamenDx = FloatArray(6) { s -> STAMEN_COS[s] * yawCos - STAMEN_SIN[s] * yawSin }
            val stamenDz = FloatArray(6) { s -> STAMEN_COS[s] * yawSin + STAMEN_SIN[s] * yawCos }

            Stalk(
                ox = ox,
                oz = oz,
                height = height,
                radius = radius,
                swBase = swBase,
                swTop = swBase * 0.65f,
                yawCos = yawCos,
                yawSin = yawSin,
                leanX = cos(leanAngle) * leanMag,
                leanZ = sin(leanAngle) * leanMag,
                phase = r0 * TWO_PI,
                windWaveBase = windWaveBase,
                windZBase = windZBase,
                patchNoise = patchNoise,
                dyeThreshold = r5,
                mixRed = r3 > 0.48f,
                petalDx = petalDx,
                petalDz = petalDz,
                stamenDx = stamenDx,
                stamenDz = stamenDz,
            )
        }
    }

    @Suppress("unused")
    private val renderHandler = handler<WorldRenderEvent> { event ->
        val player = mc.player ?: return@handler
        val nowNanos = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0.016f else ((nowNanos - lastFrameNanos) * 1e-9).toFloat().coerceIn(0.001f, 0.08f)
        lastFrameNanos = nowNanos
        simTimeSec += dt.toDouble()

        pruneBloodZones()
        updateDriftingPetals(dt)

        if (clusterSnapshot.isEmpty() && driftingPetals.isEmpty()) return@handler

        val camPos = event.camera.position()
        val camX = camPos.x
        val camY = camPos.y
        val camZ = camPos.z
        val lookVec = event.camera.forwardVector()
        val lookX = lookVec.x()
        val lookY = lookVec.y()
        val lookZ = lookVec.z()

        val playerRelX = (Mth.lerp(event.partialTicks.toDouble(), player.xo, player.x) - camX).toFloat()
        val playerRelY = (Mth.lerp(event.partialTicks.toDouble(), player.yo, player.y) - camY).toFloat()
        val playerRelZ = (Mth.lerp(event.partialTicks.toDouble(), player.zo, player.z) - camZ).toFloat()

        val maxDist = range.toFloat() + 1.5f
        val maxDistSq = maxDist * maxDist
        val fadeStart = max(4f, maxDist - 4.0f)
        val fadeStartSq = fadeStart * fadeStart
        val fadeInv = 1f / max(0.5f, maxDist - fadeStart)
        val timeF = simTimeSec.toFloat()
        val wSpeed = windSpeed
        val wStr = windStrength
        val scl = scale
        val doFootPart = footParting
        val mode = colorMode

        // Hoist per-frame wind phase terms out of the per-stalk loop
        val waveTime = timeF * wSpeed * 1.9f
        val zWaveTime = timeF * wSpeed * 1.5f
        val microTime = timeF * (1.7f + wSpeed * 0.9f)
        val waveAmpX = 0.062f * wStr
        val microAmpX = 0.018f * wStr
        val waveAmpZ = 0.048f * wStr
        val microAmpZ = 0.015f * wStr

        val whiteBase = whiteColor
        val crimsonBase = crimsonColor
        val stemBase = stemColor

        // Prepare camera-relative SOA blood-zone snapshot + global AABB once per frame
        bzCount = 0
        if (mode == ColorMode.BLOOD_DYE && bloodZones.isNotEmpty()) {
            val now = simTimeSec
            val holdSec = dyeDuration.toDouble()
            val fadeBackEnabled = fadeBack
            var minBx = Float.POSITIVE_INFINITY
            var maxBx = Float.NEGATIVE_INFINITY
            var minBy = Float.POSITIVE_INFINITY
            var maxBy = Float.NEGATIVE_INFINITY
            var minBz = Float.POSITIVE_INFINITY
            var maxBz = Float.NEGATIVE_INFINITY
            for (bi in bloodZones.indices) {
                val z = bloodZones[bi]
                val age = (now - z.createdSec).toFloat().coerceAtLeast(0f)
                val timeFade = if (!fadeBackEnabled || age <= holdSec) {
                    1f
                } else {
                    (1.0 - (age - holdSec) / 5.0).toFloat().coerceIn(0f, 1f)
                }
                if (timeFade <= 0.001f) continue
                val curRad = min(z.maxRadius, 0.65f + age * z.spreadSpeed)
                val zrx = (z.x - camX).toFloat()
                val zry = (z.y - camY).toFloat()
                val zrz = (z.z - camZ).toFloat()
                val idx = bzCount++
                bzX[idx] = zrx
                bzY[idx] = zry
                bzZ[idx] = zrz
                bzRadSq[idx] = curRad * curRad
                bzInvRad[idx] = 1f / max(0.25f, curRad)
                bzFade[idx] = timeFade
                bzInt[idx] = z.intensity * 1.45f
                if (zrx - curRad < minBx) minBx = zrx - curRad
                if (zrx + curRad > maxBx) maxBx = zrx + curRad
                val ySpan = curRad * 1.54f // matches dy * 0.65f scaling
                if (zry - ySpan < minBy) minBy = zry - ySpan
                if (zry + ySpan > maxBy) maxBy = zry + ySpan
                if (zrz - curRad < minBz) minBz = zrz - curRad
                if (zrz + curRad > maxBz) maxBz = zrz + curRad
            }
            bzMinX = minBx - 1.0f
            bzMaxX = maxBx + 1.0f
            bzMinY = minBy - 0.5f
            bzMaxY = maxBy + 0.5f
            bzMinZ = minBz - 1.0f
            bzMaxZ = maxBz + 1.0f
        }
        val activeBloodZones = bzCount

        event.renderEnvironment {
            drawCustomMesh(ClientRenderPipelines.triangles(noDepthTest = false)) { pose ->
                val count = clusterSnapshot.size
                for (ci in 0 until count) {
                    val cluster = clusterSnapshot[ci]
                    val cBaseX = (cluster.bx - camX).toFloat()
                    val cRelY = (cluster.topY.toDouble() - camY).toFloat()
                    val cBaseZ = (cluster.bz - camZ).toFloat()
                    val rx = cBaseX + 0.5f
                    val rz = cBaseZ + 0.5f
                    val distSq = rx * rx + cRelY * cRelY + rz * rz
                    if (distSq > maxDistSq) continue

                    // Single sqrt reused for both frustum cone cull and distance fade
                    var dist = -1f
                    if (distSq > 6.25f) {
                        dist = sqrt(distSq)
                        val dot = (rx * lookX + cRelY * lookY + rz * lookZ) / dist
                        if (dot < -0.18f) continue
                    }

                    val distAlpha = if (distSq <= fadeStartSq) {
                        1f
                    } else {
                        if (dist < 0f) dist = sqrt(distSq)
                        ((maxDist - dist) * fadeInv).coerceIn(0f, 1f)
                    }
                    if (distAlpha <= 0.02f) continue

                    val lod = when {
                        distSq < 110.25f -> 0  // 10.5^2
                        distSq < 380.25f -> 1  // 19.5^2
                        else -> 2
                    }

                    val light = cluster.lightFactor
                    val coreMul = (1.06f * light).coerceAtMost(1.15f)
                    val midMul = 0.96f * light
                    val stamenMul = 0.98f * light
                    val tipAlpha = distAlpha * 0.95f
                    val stamenAlpha = distAlpha * 0.92f

                    // Hoist shared stem colors once per cluster (instead of per stalk)
                    val stemRootCol = tintColor(stemBase, 0.58f * light, distAlpha)
                    val stemMidCol = tintColor(stemBase, 0.86f * light, distAlpha)
                    val stemTopCol = tintColor(stemBase, 1.06f * light, distAlpha)

                    // Coarse blood-zone AABB reject at cluster granularity
                    val clusterInBlood = activeBloodZones > 0 &&
                        rx >= bzMinX && rx <= bzMaxX &&
                        cRelY >= bzMinY && cRelY <= bzMaxY &&
                        rz >= bzMinZ && rz <= bzMaxZ

                    // Precompute pure-white / pure-red endpoint palettes once per cluster
                    val needWhite = mode == ColorMode.PURE_WHITE || mode == ColorMode.MIXED || mode == ColorMode.BLOOD_DYE
                    val needRed = mode == ColorMode.PURE_RED || mode == ColorMode.MIXED || clusterInBlood
                    var wCore = 0; var wMid = 0; var wTip = 0; var wStamen = 0; var wAnther = 0
                    if (needWhite) {
                        wCore = blendPetalColor(whiteBase, crimsonBase, 0f, coreMul, distAlpha)
                        wMid = blendPetalColor(whiteBase, crimsonBase, 0f, midMul, distAlpha)
                        wTip = blendPetalColor(whiteBase, crimsonBase, 0f, 0.86f * light, tipAlpha)
                        wStamen = blendStamenColor(whiteBase, crimsonBase, 0f, stamenMul, stamenAlpha)
                        wAnther = blendAntherColor(0f, light, distAlpha)
                    }
                    var rCore = 0; var rMid = 0; var rTip = 0; var rStamen = 0; var rAnther = 0
                    if (needRed) {
                        rCore = blendPetalColor(whiteBase, crimsonBase, 1f, coreMul, distAlpha)
                        rMid = blendPetalColor(whiteBase, crimsonBase, 1f, midMul, distAlpha)
                        rTip = blendPetalColor(whiteBase, crimsonBase, 1f, 0.72f * light, tipAlpha)
                        rStamen = blendStamenColor(whiteBase, crimsonBase, 1f, stamenMul, stamenAlpha)
                        rAnther = blendAntherColor(1f, light, distAlpha)
                    }

                    // Coarse foot-parting check at cluster granularity (~99.5% of clusters skip per-stalk test)
                    val checkFoot = doFootPart &&
                        (cRelY - playerRelY) > -0.7f && (cRelY - playerRelY) < 1.2f &&
                        abs(rx - playerRelX) < 1.5f && abs(rz - playerRelZ) < 1.5f

                    val stalks = cluster.stalks
                    for (i in stalks.indices) {
                        val stalk = stalks[i]
                        val sbx = cBaseX + stalk.ox
                        val sbz = cBaseZ + stalk.oz

                        // Traveling wind wave + per-stalk flutter via 65536-entry Mth trig LUT
                        val wave = Mth.sin((stalk.windWaveBase - waveTime).toDouble())
                        val zWave = Mth.cos((stalk.windZBase + zWaveTime).toDouble())
                        val micro = Mth.sin((microTime + stalk.phase).toDouble())
                        var swayX = stalk.leanX + wave * waveAmpX + micro * microAmpX
                        var swayZ = stalk.leanZ + zWave * waveAmpZ + micro * microAmpZ

                        if (checkFoot) {
                            val pdx = sbx - playerRelX
                            val pdz = sbz - playerRelZ
                            val pDistSq = pdx * pdx + pdz * pdz
                            if (pDistSq > 0.0004f && pDistSq < 0.78f) {
                                val pDist = sqrt(pDistSq)
                                val push = (1f - pDist / 0.88f) * 0.24f / pDist
                                swayX += pdx * push
                                swayZ += pdz * push
                            }
                        }

                        val coreCol: Int
                        val midCol: Int
                        val tipCol: Int
                        val stamenBaseCol: Int
                        val antherCol: Int
                        val dye = when (mode) {
                            ColorMode.PURE_WHITE -> 0f
                            ColorMode.PURE_RED -> 1f
                            ColorMode.MIXED -> if (stalk.mixRed) 1f else 0f
                            ColorMode.BLOOD_DYE -> if (clusterInBlood) {
                                computeBloodInfluenceFast(sbx, cRelY, sbz, stalk.patchNoise, stalk.dyeThreshold)
                            } else {
                                0f
                            }
                        }
                        if (dye <= 0f) {
                            coreCol = wCore; midCol = wMid; tipCol = wTip; stamenBaseCol = wStamen; antherCol = wAnther
                        } else if (dye >= 1f) {
                            coreCol = rCore; midCol = rMid; tipCol = rTip; stamenBaseCol = rStamen; antherCol = rAnther
                        } else {
                            coreCol = blendPetalColor(whiteBase, crimsonBase, dye, coreMul, distAlpha)
                            midCol = blendPetalColor(whiteBase, crimsonBase, dye, midMul, distAlpha)
                            tipCol = blendPetalColor(whiteBase, crimsonBase, dye, (if (dye > 0.3f) 0.72f else 0.86f) * light, tipAlpha)
                            stamenBaseCol = blendStamenColor(whiteBase, crimsonBase, dye, stamenMul, stamenAlpha)
                            antherCol = blendAntherColor(dye, light, distAlpha)
                        }

                        emitSpiderLily(
                            pose = pose,
                            bx = sbx,
                            by = cRelY,
                            bz = sbz,
                            stalk = stalk,
                            scl = scl,
                            swayX = swayX * scl,
                            swayZ = swayZ * scl,
                            lod = lod,
                            stemRootCol = stemRootCol,
                            stemMidCol = stemMidCol,
                            stemTopCol = stemTopCol,
                            coreCol = coreCol,
                            midCol = midCol,
                            tipCol = tipCol,
                            stamenBaseCol = stamenBaseCol,
                            antherCol = antherCol,
                        )
                    }
                }

                // Render floating wind-carried spider lily petals
                if (floatingPetals && driftingPetals.isNotEmpty()) {
                    for (i in driftingPetals.indices) {
                        val p = driftingPetals[i]
                        val lifeRatio = (p.ageSec / p.maxAgeSec).coerceIn(0f, 1f)
                        val pAlpha = sin(lifeRatio * PI.toFloat()).coerceIn(0f, 1f) * 0.92f
                        if (pAlpha <= 0.02f) continue

                        val px = (p.x - camPos.x).toFloat()
                        val py = (p.y - camPos.y).toFloat()
                        val pz = (p.z - camPos.z).toFloat()

                        val col = blendPetalColor(whiteBase, crimsonBase, p.crimson, 1.0f, pAlpha)
                        val tipCol = blendPetalColor(whiteBase, crimsonBase, p.crimson, 0.82f, pAlpha * 0.75f)
                        val c = cos(p.rot)
                        val s = sin(p.rot)
                        val len = p.size * 2.2f
                        val w = p.size * 0.58f

                        val ax = px - c * len * 0.5f
                        val ay = py - s * len * 0.25f
                        val az = pz - s * len * 0.5f

                        val bx = px + c * len * 0.5f
                        val by = py + s * len * 0.25f
                        val bz = pz + s * len * 0.5f

                        val nx = -s * w
                        val ny = c * w * 0.65f
                        val nz = c * w

                        // Slender diamond petal
                        tri(pose, ax, ay, az, col, px + nx, py + ny, pz + nz, col, bx, by, bz, tipCol)
                        tri(pose, ax, ay, az, col, bx, by, bz, tipCol, px - nx, py - ny, pz - nz, col)
                    }
                }
            }
        }
    }

    private fun pruneBloodZones() {
        val now = simTimeSec
        val totalLife = dyeDuration.toDouble() + 5.0
        var i = bloodZones.size - 1
        while (i >= 0) {
            if (fadeBack && now - bloodZones[i].createdSec > totalLife) {
                bloodZones.removeAt(i)
            }
            i--
        }
    }

    private fun updateDriftingPetals(dt: Float) {
        if (driftingPetals.isEmpty()) return
        val timeF = simTimeSec.toFloat()
        val t31 = timeF * 3.1f
        val t25 = timeF * 2.5f
        val dragY = exp(-0.55 * dt)
        val gravY = 0.04 * dt
        val dtD = dt.toDouble()
        var i = driftingPetals.size - 1
        while (i >= 0) {
            val p = driftingPetals[i]
            p.ageSec += dt
            if (p.ageSec >= p.maxAgeSec) {
                val last = driftingPetals.size - 1
                if (i != last) driftingPetals[i] = driftingPetals[last]
                driftingPetals.removeAt(last)
            } else {
                val flutterX = Mth.sin((t31 + p.rot).toDouble()) * 0.18
                val flutterZ = Mth.cos((t25 + p.rot).toDouble()) * 0.14
                p.x += (p.vx + flutterX) * dtD
                p.y += p.vy * dtD
                p.z += (p.vz + flutterZ) * dtD
                p.vy = p.vy * dragY + gravY
                p.rot += p.rotSpeed * dt
            }
            i--
        }
    }

    private fun computeBloodInfluenceFast(
        relX: Float,
        relY: Float,
        relZ: Float,
        patchNoise: Float,
        stalkThreshold: Float,
    ): Float {
        val noiseTerm = patchNoise * 0.42f - stalkThreshold * 0.58f
        var best = 0f
        for (i in 0 until bzCount) {
            val dx = relX - bzX[i]
            val dy = (relY - bzY[i]) * 0.65f
            val dz = relZ - bzZ[i]
            val distSq = dx * dx + dy * dy + dz * dz
            if (distSq > bzRadSq[i]) continue

            val radial = 1f - sqrt(distSq) * bzInvRad[i]
            val raw = (radial * bzInt[i] + noiseTerm) * bzFade[i]
            val v = smoothstep(0.08f, 0.52f, raw)
            if (v > best) {
                best = v
                if (best >= 0.995f) return 1f
            }
        }
        return best
    }

    private fun computeBloodInfluenceScalar(wx: Double, wy: Double, wz: Double, stalkThreshold: Float): Float {
        if (bloodZones.isEmpty()) return 0f
        val now = simTimeSec
        val holdSec = dyeDuration.toDouble()
        val fadeSec = 5.0

        val patchNoise = 0.5f + 0.28f * sin(wx * 0.85 + wz * 0.62).toFloat() +
            0.22f * cos(wx * 1.41 - wz * 1.18).toFloat()

        var best = 0f
        for (i in bloodZones.indices) {
            val z = bloodZones[i]
            val age = (now - z.createdSec).toFloat().coerceAtLeast(0f)
            val currentRadius = min(z.maxRadius, 0.65f + age * z.spreadSpeed)

            val dx = (wx - z.x).toFloat()
            val dy = (wy - z.y).toFloat() * 0.65f
            val dz = (wz - z.z).toFloat()
            val distSq = dx * dx + dy * dy + dz * dz
            if (distSq > currentRadius * currentRadius) continue

            val radial = 1f - (sqrt(distSq) / max(0.25f, currentRadius))
            val timeFade = if (!fadeBack || age <= holdSec) {
                1f
            } else {
                (1.0 - (age - holdSec) / fadeSec).toFloat().coerceIn(0f, 1f)
            }

            val raw = (radial * 1.45f * z.intensity + patchNoise * 0.42f - stalkThreshold * 0.58f) * timeFade
            val v = smoothstep(0.08f, 0.52f, raw)
            if (v > best) {
                best = v
                if (best >= 0.995f) return 1f
            }
        }
        return best
    }

    /**
     * Emits a complete 3D botanical Spider Lily (*Lycoris radiata*) in camera-relative coordinates
     * using pre-rotated petal/stamen direction arrays and cluster-hoisted palette colors.
     */
    private fun VertexConsumer.emitSpiderLily(
        pose: PoseStack.Pose,
        bx: Float,
        by: Float,
        bz: Float,
        stalk: Stalk,
        scl: Float,
        swayX: Float,
        swayZ: Float,
        lod: Int,
        stemRootCol: Int,
        stemMidCol: Int,
        stemTopCol: Int,
        coreCol: Int,
        midCol: Int,
        tipCol: Int,
        stamenBaseCol: Int,
        antherCol: Int,
    ) {
        val height = stalk.height * scl
        val radius = stalk.radius * scl
        val swBase = stalk.swBase * scl
        val swTop = stalk.swTop * scl
        val yawCos = stalk.yawCos
        val yawSin = stalk.yawSin

        // Stem base -> mid -> crown
        val topX = bx + swayX
        val topY = by + height
        val topZ = bz + swayZ

        val ox0 = yawCos * swBase
        val oz0 = yawSin * swBase
        val ox1 = yawCos * swTop
        val oz1 = yawSin * swTop

        // Two crossed stem ribbons for crisp 3D volume from every angle
        if (lod <= 1) {
            val midX = bx + swayX * 0.34f
            val midY = by + height * 0.52f
            val midZ = bz + swayZ * 0.34f
            emitStemRibbon(pose, bx, by, bz, midX, midY, midZ, topX, topY, topZ, ox0, oz0, ox1, oz1, stemRootCol, stemMidCol, stemTopCol)
            emitStemRibbon(pose, bx, by, bz, midX, midY, midZ, topX, topY, topZ, -oz0, ox0, -oz1, ox1, stemRootCol, stemMidCol, stemTopCol)
        } else {
            // Far LOD: single-segment crossed stem
            quad(
                pose,
                bx - ox0, by, bz - oz0, stemRootCol,
                bx + ox0, by, bz + oz0, stemRootCol,
                topX + ox1, topY, topZ + oz1, stemTopCol,
                topX - ox1, topY, topZ - oz1, stemTopCol,
            )
        }

        val pDxArr = stalk.petalDx
        val pDzArr = stalk.petalDz
        val petalCount = if (lod == 2) 4 else 6

        if (lod == 0) {
            // Precompute shared petal radial constants once per stalk
            val r1 = radius * 0.34f
            val w1 = radius * 0.145f
            val r2 = radius * 0.74f
            val w2 = radius * 0.130f
            val r3 = radius * 1.06f
            val y1Base = radius * 0.30f
            val y2Base = radius * 0.14f
            val y3Base = -radius * 0.19f

            for (p in 0 until 6) {
                val dx = pDxArr[p]
                val dz = pDzArr[p]
                val tx1 = -dz * w1
                val tz1 = dx * w1
                val tx2 = -dz * w2
                val tz2 = dx * w2
                val altLift = if ((p and 1) == 0) 1.08f else 0.90f

                val p1x = topX + dx * r1
                val p1y = topY + y1Base * altLift
                val p1z = topZ + dz * r1

                val p2x = topX + dx * r2
                val p2y = topY + y2Base * altLift
                val p2z = topZ + dz * r2

                val p3x = topX + dx * r3
                val p3y = topY + y3Base * altLift
                val p3z = topZ + dz * r3

                tri(
                    pose,
                    topX, topY, topZ, coreCol,
                    p1x - tx1, p1y, p1z - tz1, coreCol,
                    p1x + tx1, p1y, p1z + tz1, coreCol,
                )
                quad(
                    pose,
                    p1x - tx1, p1y, p1z - tz1, coreCol,
                    p1x + tx1, p1y, p1z + tz1, coreCol,
                    p2x + tx2, p2y, p2z + tz2, midCol,
                    p2x - tx2, p2y, p2z - tz2, midCol,
                )
                tri(
                    pose,
                    p2x - tx2, p2y, p2z - tz2, midCol,
                    p2x + tx2, p2y, p2z + tz2, midCol,
                    p3x, p3y, p3z, tipCol,
                )
            }
        } else {
            val r1 = radius * 0.52f
            val w1 = radius * 0.14f
            val r2 = radius * 1.02f
            val y1Base = radius * 0.22f
            val y2Base = -radius * 0.14f

            for (p in 0 until petalCount) {
                val idx = if (lod == 2) (p * 3) % 6 else p
                val dx = pDxArr[idx]
                val dz = pDzArr[idx]
                val tx1 = -dz * w1
                val tz1 = dx * w1
                val altLift = if ((p and 1) == 0) 1.08f else 0.90f

                val p1x = topX + dx * r1
                val p1y = topY + y1Base * altLift
                val p1z = topZ + dz * r1
                val p2x = topX + dx * r2
                val p2y = topY + y2Base * altLift
                val p2z = topZ + dz * r2

                tri(
                    pose,
                    topX, topY, topZ, coreCol,
                    p1x - tx1, p1y, p1z - tz1, midCol,
                    p1x + tx1, p1y, p1z + tz1, midCol,
                )
                tri(
                    pose,
                    p1x - tx1, p1y, p1z - tz1, midCol,
                    p1x + tx1, p1y, p1z + tz1, midCol,
                    p2x, p2y, p2z, tipCol,
                )
            }
        }

        // Signature sweeping upturned stamens extending past the petals!
        if (lod <= 1) {
            val sDxArr = stalk.stamenDx
            val sDzArr = stalk.stamenDz
            val stamenStep = if (lod == 0) 1 else 2
            val filW = radius * 0.026f
            val tipW = radius * 0.015f
            val baseY = topY + radius * 0.04f
            val midY = topY + radius * 0.36f
            val bead = radius * 0.036f
            val beadY = bead * 1.15f
            val beadFwd = bead * 0.7f

            for (s in 0 until 6 step stamenStep) {
                val dx = sDxArr[s]
                val dz = sDzArr[s]
                val even = (s and 1) == 0

                val reach = radius * (if (even) 1.54f else 1.38f)
                val mReach = reach * 0.56f
                val m1x = topX + dx * mReach
                val m1z = topZ + dz * mReach

                val tipX = topX + dx * reach
                val tipY = topY + radius * (if (even) 0.88f else 0.74f)
                val tipZ = topZ + dz * reach

                val ftx = -dz * filW
                val ftz = dx * filW
                val ttx = -dz * tipW
                val ttz = dx * tipW

                quad(
                    pose,
                    topX - ftx, baseY, topZ - ftz, stamenBaseCol,
                    topX + ftx, baseY, topZ + ftz, stamenBaseCol,
                    m1x + ttx, midY, m1z + ttz, stamenBaseCol,
                    m1x - ttx, midY, m1z - ttz, stamenBaseCol,
                )
                tri(
                    pose,
                    m1x - ttx, midY, m1z - ttz, stamenBaseCol,
                    m1x + ttx, midY, m1z + ttz, stamenBaseCol,
                    tipX, tipY, tipZ, antherCol,
                )

                if (lod == 0) {
                    val btx = -dz * bead
                    val btz = dx * bead
                    tri(
                        pose,
                        tipX - btx, tipY, tipZ - btz, antherCol,
                        tipX + btx, tipY, tipZ + btz, antherCol,
                        tipX + dx * beadFwd, tipY + beadY, tipZ + dz * beadFwd, antherCol,
                    )
                }
            }
        }
    }

    private fun VertexConsumer.emitStemRibbon(
        pose: PoseStack.Pose,
        bx: Float, by: Float, bz: Float,
        mx: Float, my: Float, mz: Float,
        tx: Float, ty: Float, tz: Float,
        ox0: Float, oz0: Float,
        ox1: Float, oz1: Float,
        c0: Int, c1: Int, c2: Int,
    ) {
        val oxM = (ox0 + ox1) * 0.5f
        val ozM = (oz0 + oz1) * 0.5f
        quad(
            pose,
            bx - ox0, by, bz - oz0, c0,
            bx + ox0, by, bz + oz0, c0,
            mx + oxM, my, mz + ozM, c1,
            mx - oxM, my, mz - ozM, c1,
        )
        quad(
            pose,
            mx - oxM, my, mz - ozM, c1,
            mx + oxM, my, mz + ozM, c1,
            tx + ox1, ty, tz + oz1, c2,
            tx - ox1, ty, tz - oz1, c2,
        )
    }

    private fun VertexConsumer.tri(
        pose: PoseStack.Pose,
        x0: Float, y0: Float, z0: Float, c0: Int,
        x1: Float, y1: Float, z1: Float, c1: Int,
        x2: Float, y2: Float, z2: Float, c2: Int,
    ) {
        addVertex(pose, x0, y0, z0).setColor(c0)
        addVertex(pose, x1, y1, z1).setColor(c1)
        addVertex(pose, x2, y2, z2).setColor(c2)
    }

    private fun VertexConsumer.quad(
        pose: PoseStack.Pose,
        x0: Float, y0: Float, z0: Float, c0: Int,
        x1: Float, y1: Float, z1: Float, c1: Int,
        x2: Float, y2: Float, z2: Float, c2: Int,
        x3: Float, y3: Float, z3: Float, c3: Int,
    ) {
        addVertex(pose, x0, y0, z0).setColor(c0)
        addVertex(pose, x1, y1, z1).setColor(c1)
        addVertex(pose, x2, y2, z2).setColor(c2)

        addVertex(pose, x0, y0, z0).setColor(c0)
        addVertex(pose, x2, y2, z2).setColor(c2)
        addVertex(pose, x3, y3, z3).setColor(c3)
    }

    private fun tintColor(base: Color4b, mul: Float, alpha: Float): Int {
        val a = (base.a * alpha).toInt().coerceIn(0, 255)
        val r = (base.r * mul).toInt().coerceIn(0, 255)
        val g = (base.g * mul).toInt().coerceIn(0, 255)
        val b = (base.b * mul).toInt().coerceIn(0, 255)
        return ARGB.color(a, r, g, b)
    }

    private fun blendPetalColor(w: Color4b, c: Color4b, dye: Float, mul: Float, alpha: Float): Int {
        val inv = 1f - dye
        val r = ((w.r * inv + c.r * dye) * mul).toInt().coerceIn(0, 255)
        val g = ((w.g * inv + c.g * dye) * mul).toInt().coerceIn(0, 255)
        val b = ((w.b * inv + c.b * dye) * mul).toInt().coerceIn(0, 255)
        val a = (255f * alpha).toInt().coerceIn(0, 255)
        return ARGB.color(a, r, g, b)
    }

    private fun blendStamenColor(w: Color4b, c: Color4b, dye: Float, mul: Float, alpha: Float): Int {
        val inv = 1f - dye
        val r = ((w.r * inv + min(255f, c.r * 1.15f) * dye) * mul).toInt().coerceIn(0, 255)
        val g = ((w.g * inv + min(255f, c.g * 2.1f + 35f) * dye) * mul).toInt().coerceIn(0, 255)
        val b = ((w.b * inv + min(255f, c.b * 1.6f + 30f) * dye) * mul).toInt().coerceIn(0, 255)
        val a = (255f * alpha).toInt().coerceIn(0, 255)
        return ARGB.color(a, r, g, b)
    }

    private fun blendAntherColor(dye: Float, light: Float, alpha: Float): Int {
        val inv = 1f - dye
        val r = ((255f * inv + 255f * dye) * light).toInt().coerceIn(0, 255)
        val g = ((246f * inv + 132f * dye) * light).toInt().coerceIn(0, 255)
        val b = ((216f * inv + 148f * dye) * light).toInt().coerceIn(0, 255)
        val a = (255f * alpha).toInt().coerceIn(0, 255)
        return ARGB.color(a, r, g, b)
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun absInt(v: Int): Int = if (v < 0) -v else v

    private fun mixHash(z0: Long): Long {
        var z = z0 + 0x9E3779B97F4A7C15UL.toLong()
        z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
        z = (z xor (z ushr 27)) * 0x94D049BB133111EBUL.toLong()
        return z xor (z ushr 31)
    }

    private fun hashFloat(h: Long): Float = ((h ushr 40) and 0xFFFFFFL).toFloat() / 16777216.0f
}
