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
package net.ccbluex.liquidbounce.features.module.modules.render.groundreflection

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.features.module.modules.render.groundreflection.ModuleGroundReflection.ReflectionMode
import net.ccbluex.liquidbounce.render.CachedMeshStorage
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.gpuDevice
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.asView
import net.ccbluex.liquidbounce.utils.render.begin
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.BlockTags
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.level.material.FogType
import net.minecraft.world.phys.shapes.BooleanOp
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import org.joml.Matrix4f
import org.joml.Matrix4fc
import java.lang.reflect.Method
import java.util.function.Supplier
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hardware-depth greedy-meshed planar ground reflection renderer (`地面反射` — Version 1 fixed).
 *
 * Architecture & PojavLauncher / MobileGLues / GL4ES / Vulkan guarantees:
 * 1. Pure `RGBA8_UNORM` textures (`SceneSampler` + `256x256` 3D sub-block `WorldMapSampler`) paired with
 *    native hardware depth testing (`CompareOp.GREATER_THAN_OR_EQUAL` / `LESS_THAN_OR_EQUAL`, `writeDepth = false`)
 *    on `mainTarget` — zero `copyDepthFrom` and zero depth-texture sampler hazards (`0%` empty-render risk).
 * 2. Zero `MapColor` fallback — `WorldMapSampler` packs exact `1/16`-block (`0.0625m`) `[botY, topY]` vertical
 *    bounds + sub-block horizontal `halfWidth` so side/grazing angles never produce green-yellow voxel blocks,
 *    and arches/slabs/walls reflect at true sub-block dimensions.
 * 3. Scene-derived soft-knee highlight-compressed sky/environment reflection — eliminates icy blue-white
 *    floor bloom (`蓝白泛光`) and automatically matches `MonochromeWorld`, `DomainExpansion`, `Skybox`, & night.
 * 4. Yaw-oriented articulated humanoid multi-ellipsoid silhouette intersection (head + slim torso + swinging
 *    arms & legs) — eliminates rectangular 3D AABB box reflections (`身体的反射也是方框`).
 * 5. Exact sub-block `VoxelShape` stair tread emission + strict non-floor block filtering (`非完整方块` fix).
 */
object GroundReflectionRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} GroundReflection"

    private const val WORLD_MAP_SIZE = 256
    private const val WORLD_MAP_HALF = WORLD_MAP_SIZE / 2
    private const val MAP_BASE_Y_OFFSET = 64

    private const val MESH_REFRESH_TICKS = 12L
    private const val MAX_QUADS = 18_000
    private const val RETRY_COOLDOWN_MS = 2000L
    private const val SURFACE_DEPTH_BIAS_Y = 0.0018f

    private const val MAX_WALK_DOWN = 10
    private const val INDOOR_SCAN_DOWN = 10
    private const val INDOOR_SCAN_UP = 4
    private const val INDOOR_MAX_RADIUS = 40
    private const val MAX_ENTITIES = 6
    private const val TIME_WRAP_SECONDS = 3600.0
    private const val DEG_TO_RAD = (PI / 180.0).toFloat()

    private const val KIND_NONE: Byte = 0
    private const val KIND_GROUND: Byte = 1
    private const val KIND_ICE: Byte = 2
    private const val KIND_WATER: Byte = 3

    private val sceneCopyTarget = LazyRenderTargetHolder("$LABEL SceneCopy", useDepth = false)
    private var worldMapImage: NativeImage? = null
    private var worldMapTexture: GpuTexture? = null
    private var worldMapView: GpuTextureView? = null

    private var uniformRing: MappableRingBuffer? = null
    private var meshStorage: CachedMeshStorage? = null

    private var meshBaseX: Int = 0
    private var meshBaseY: Int = 0
    private var meshBaseZ: Int = 0

    private var mapOriginX: Int = 0
    private var mapOriginZ: Int = 0
    private var mapBaseY: Int = 0

    private var meshLevel: ClientLevel? = null
    private var meshTick: Long = Long.MIN_VALUE
    private var meshCenterX: Int = Int.MIN_VALUE
    private var meshCenterY: Int = Int.MIN_VALUE
    private var meshCenterZ: Int = Int.MIN_VALUE
    private var meshRadius: Int = -1
    private var meshDirty: Boolean = true

    // Reusable 2D grid buffers for zero-allocation greedy meshing
    private var gridSpan: Int = 0
    private var gridKey = IntArray(0)
    private var gridTopY = FloatArray(0)
    private var gridKind = ByteArray(0)
    private var gridVisited = BooleanArray(0)
    private var outdoorTopBlockY = IntArray(0)
    private var outdoorTopFloatY = FloatArray(0)

    // Preallocated articulated entity arrays (active when EntityReflections == true)
    private val entDistSq = DoubleArray(MAX_ENTITIES)
    private val entFootX = FloatArray(MAX_ENTITIES)
    private val entFootY = FloatArray(MAX_ENTITIES)
    private val entFootZ = FloatArray(MAX_ENTITIES)
    private val entYawRad = FloatArray(MAX_ENTITIES)
    private val entWidth = FloatArray(MAX_ENTITIES)
    private val entHeight = FloatArray(MAX_ENTITIES)
    private val entLimbSwing = FloatArray(MAX_ENTITIES)
    private val entKindFlag = FloatArray(MAX_ENTITIES)

    private val viewProjMat = Matrix4f()
    private val mutablePos = BlockPos.MutableBlockPos()
    private val abovePos = BlockPos.MutableBlockPos()

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }
    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }

    private var startTimeNs: Long = System.nanoTime()
    private var nextRetryMs: Long = 0L
    private var loggedError: Boolean = false

    private var irisChecked: Boolean = false
    private var irisGetInstance: Method? = null
    private var irisIsInUse: Method? = null

    @JvmStatic
    fun requiresConsistentWorldDepth(): Boolean = ModuleGroundReflection.running

    @JvmStatic
    fun reset() {
        nextRetryMs = 0L
        loggedError = false
        meshDirty = true
        meshTick = Long.MIN_VALUE
        meshStorage?.clearStates()
        meshStorage?.clearBuffers()
    }

    @JvmStatic
    fun dispose() {
        reset()
        meshLevel = null
        runCatching { meshStorage?.close() }
        meshStorage = null
        runCatching { sceneCopyTarget.close() }
        runCatching { worldMapView?.close() }
        worldMapView = null
        runCatching { worldMapTexture?.close() }
        worldMapTexture = null
        runCatching { worldMapImage?.close() }
        worldMapImage = null
    }

    @JvmStatic
    fun closeResources() {
        dispose()
        runCatching { uniformRing?.close() }
        uniformRing = null
    }

    private fun isSubmergedFog(fogType: FogType): Boolean =
        fogType == FogType.WATER || fogType == FogType.LAVA || fogType == FogType.POWDER_SNOW

    @JvmStatic
    @JvmOverloads
    fun render(
        cameraState: CameraRenderState,
        levelProjectionMatrix: Matrix4fc? = null,
        mainTarget: RenderTarget,
        partialTicks: Float = 1.0f,
    ) {
        if (!ModuleGroundReflection.running) return
        val nowMs = System.currentTimeMillis()
        if (nowMs < nextRetryMs) return

        val level = mc.level ?: return
        if (isSubmergedFog(cameraState.fogType) || isSubmergedFog(mc.gameRenderer.mainCamera().fluidInCamera)) {
            return
        }
        if (isIrisShaderPackActive()) return

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW < 2 || fullH < 2 || mainTarget.colorTextureView == null || mainTarget.depthTextureView == null) {
            return
        }

        val proj = cameraState.projectionMatrix
        val viewRot = cameraState.viewRotationMatrix
        viewProjMat.set(proj).mul(viewRot)
        val reversedZ = if (proj.m32() > 0f) 1f else 0f

        val camX = cameraState.pos.x
        val camY = cameraState.pos.y
        val camZ = cameraState.pos.z
        val hasSkyLight = level.dimensionType().hasSkyLight() && !level.dimensionType().hasCeiling()
        val radius = ModuleGroundReflection.radius.coerceIn(16, 72)
        val isRainwater = ModuleGroundReflection.mode == ReflectionMode.RAINWATER
        val worldRain = level.getRainLevel(partialTicks).coerceIn(0f, 1f)

        try {
            val storage = ensureMeshStorage()
            val mapView = ensureWorldMapResources()
            updateSurfaceAndWorldMap(storage, level, camX, camY, camZ, radius, hasSkyLight)
            if (!storage.isReady) return

            val sceneCopy = sceneCopyTarget.initAndGetNoClear(fullW, fullH)
            sceneCopy.copyColorFrom(mainTarget)
            val sceneView = sceneCopy.colorTextureView ?: return

            val entityCount = if (ModuleGroundReflection.entityReflections) {
                collectReflectedEntities(level, camX, camY, camZ, radius.toDouble(), partialTicks)
            } else {
                0
            }

            val ring = ensureRing()
            ring.rotate()
            val uboSlice = ring.currentBuffer().slice()

            val elapsedSec = (((System.nanoTime() - startTimeNs) * 1.0e-9) % TIME_WRAP_SECONDS).toFloat()
            val strength = ModuleGroundReflection.reflectStrength.coerceIn(0.05f, 1.25f)
            val roughness = ModuleGroundReflection.roughness.coerceIn(0.0f, 1.0f)
            val fresnel = ModuleGroundReflection.fresnelBoost.coerceIn(0.0f, 1.0f)
            val puddleCov = ModuleGroundReflection.puddleCoverage.coerceIn(0.05f, 0.95f)
            val puddleScale = ModuleGroundReflection.puddleScale.coerceIn(0.06f, 0.80f)
            val puddleSoft = ModuleGroundReflection.puddleEdgeSoftness.coerceIn(0.01f, 0.30f)
            val wetDark = ModuleGroundReflection.wetDarkening.coerceIn(0.0f, 0.55f)
            val rippleAmt = if (isRainwater) ModuleGroundReflection.rippleIntensity.coerceIn(0.0f, 1.5f) else 0.0f

            // Camera forward XZ (row 2 of orthogonal viewRotationMatrix is -forward)
            val fwdX = -viewRot.m02()
            val fwdZ = -viewRot.m22()

            uboSlice.writeStd140 {
                // 1..4: uVp0..uVp3
                putVec4(viewProjMat.m00(), viewProjMat.m01(), viewProjMat.m02(), viewProjMat.m03())
                putVec4(viewProjMat.m10(), viewProjMat.m11(), viewProjMat.m12(), viewProjMat.m13())
                putVec4(viewProjMat.m20(), viewProjMat.m21(), viewProjMat.m22(), viewProjMat.m23())
                putVec4(viewProjMat.m30(), viewProjMat.m31(), viewProjMat.m32(), viewProjMat.m33())
                // 5: uMeshOffset (xyz = meshBase - camPos, w = radius)
                putVec4(
                    (meshBaseX - camX).toFloat(),
                    (meshBaseY - camY).toFloat(),
                    (meshBaseZ - camZ).toFloat(),
                    radius.toFloat(),
                )
                // 6: uMapOrigin (x = camX - mapOriginX, y = mapBaseY - camY, z = camZ - mapOriginZ, w = timeSec)
                putVec4(
                    (camX - mapOriginX).toFloat(),
                    (mapBaseY - camY).toFloat(),
                    (camZ - mapOriginZ).toFloat(),
                    elapsedSec,
                )
                // 7: uOptics (x = 1/fullW, y = 1/fullH, z = reflectStrength, w = roughness)
                putVec4(1.0f / fullW.toFloat(), 1.0f / fullH.toFloat(), strength, roughness)
                // 8: uPuddleParams (x = fresnelBoost, y = isRainwaterMode, z = puddleCoverage, w = puddleScale)
                putVec4(fresnel, if (isRainwater) 1.0f else 0.0f, puddleCov, puddleScale)
                // 9: uRainParams (x = puddleEdgeSoftness, y = wetDarkening, z = rippleIntensity, w = entityCount)
                putVec4(puddleSoft, wetDark, rippleAmt, entityCount.toFloat())
                // 10: uEnvParams (x = hasSkyLight, y = worldRain, z = fwdX, w = fwdZ)
                putVec4(if (hasSkyLight) 1.0f else 0.0f, worldRain, fwdX, fwdZ)
                // 11..22: 6 yaw-oriented articulated entity descriptors (2 vec4s each = 12 vec4s)
                for (i in 0 until MAX_ENTITIES) {
                    if (i < entityCount) {
                        putVec4(entFootX[i], entFootY[i], entFootZ[i], entYawRad[i])
                        putVec4(entWidth[i], entHeight[i], entLimbSwing[i], entKindFlag[i])
                    } else {
                        putVec4(0.0f, 0.0f, 0.0f, 0.0f)
                        putVec4(0.0f, 0.0f, 0.0f, 0.0f)
                    }
                }
            }

            val surfacePipeline = if (reversedZ > 0.5f) {
                ClientRenderPipelines.GroundReflection.Surface
            } else {
                ClientRenderPipelines.GroundReflection.SurfaceStdZ
            }

            mainTarget.createRenderPass({ "$LABEL Surface" }, useDepthAttachment = true).use { pass ->
                pass.setPipeline(surfacePipeline)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("WorldMapSampler", mapView, nearestSampler)
                pass.setUniform(ClientUniformDefine.GROUND_REFLECTION.uboName, uboSlice)
                storage.bindAndDraw(pass)
            }

            loggedError = false
        } catch (error: Throwable) {
            nextRetryMs = nowMs + RETRY_COOLDOWN_MS
            dispose()
            if (!loggedError) {
                loggedError = true
                logger.warn("GroundReflection render failed; retrying in ${RETRY_COOLDOWN_MS}ms", error)
            }
        }
    }

    private fun collectReflectedEntities(
        level: ClientLevel,
        camX: Double,
        camY: Double,
        camZ: Double,
        maxDist: Double,
        partialTicks: Float,
    ): Int {
        val maxDistSq = (maxDist + 5.0) * (maxDist + 5.0)
        var count = 0
        val localPlayer = mc.player
        val firstPerson = mc.options.cameraType.isFirstPerson

        for (entity in level.entitiesForRendering()) {
            if (entity !is LivingEntity || !entity.isAlive || entity.isInvisible) continue
            if (firstPerson && entity === localPlayer) continue

            val pos = entity.getPosition(partialTicks)
            val dx = pos.x - camX
            val dy = pos.y - camY
            val dz = pos.z - camZ
            val distSq = dx * dx + dy * dy + dz * dz
            if (distSq > maxDistSq) continue

            val bodyYawDeg = Mth.rotLerp(partialTicks, entity.yBodyRotO, entity.yBodyRot)
            val yawRad = bodyYawDeg * DEG_TO_RAD

            val walkPos = entity.walkAnimation.position(partialTicks)
            val walkSpd = entity.walkAnimation.speed(partialTicks).coerceIn(0f, 1.25f)
            val limbSwing = sin(walkPos * 0.6662f) * 0.55f * walkSpd

            val bbW = entity.bbWidth.coerceIn(0.25f, 3.5f)
            val bbH = entity.bbHeight.coerceIn(0.25f, 4.0f)
            val isHumanoid = entity is Player || entity is ArmorStand || (bbH >= 1.35f && bbW <= 0.88f)
            val kindFlag = when {
                isHumanoid && entity.isCrouching -> 1.5f
                isHumanoid -> 1.0f
                else -> 2.0f
            }

            var insertAt = count
            if (count < MAX_ENTITIES) {
                count++
            } else if (distSq < entDistSq[MAX_ENTITIES - 1]) {
                insertAt = MAX_ENTITIES - 1
            } else {
                continue
            }

            while (insertAt > 0 && distSq < entDistSq[insertAt - 1]) {
                entDistSq[insertAt] = entDistSq[insertAt - 1]
                entFootX[insertAt] = entFootX[insertAt - 1]
                entFootY[insertAt] = entFootY[insertAt - 1]
                entFootZ[insertAt] = entFootZ[insertAt - 1]
                entYawRad[insertAt] = entYawRad[insertAt - 1]
                entWidth[insertAt] = entWidth[insertAt - 1]
                entHeight[insertAt] = entHeight[insertAt - 1]
                entLimbSwing[insertAt] = entLimbSwing[insertAt - 1]
                entKindFlag[insertAt] = entKindFlag[insertAt - 1]
                insertAt--
            }

            entDistSq[insertAt] = distSq
            entFootX[insertAt] = dx.toFloat()
            entFootY[insertAt] = dy.toFloat()
            entFootZ[insertAt] = dz.toFloat()
            entYawRad[insertAt] = yawRad
            entWidth[insertAt] = bbW
            entHeight[insertAt] = bbH
            entLimbSwing[insertAt] = limbSwing
            entKindFlag[insertAt] = kindFlag
        }
        return count
    }

    // -------------------------------------------------------------------------
    // Greedy-meshed 3D horizontal floor + exact sub-block stair treads + 1/16-block WorldMap
    // -------------------------------------------------------------------------

    @Suppress("LongParameterList")
    private fun updateSurfaceAndWorldMap(
        storage: CachedMeshStorage,
        level: ClientLevel,
        camX: Double,
        camY: Double,
        camZ: Double,
        radius: Int,
        hasSkyLight: Boolean,
    ) {
        val cx = Mth.floor(camX)
        val cy = Mth.floor(camY)
        val cz = Mth.floor(camZ)
        val tick = level.gameTime

        val movedFar = abs(cx - meshCenterX) >= 3 || abs(cz - meshCenterZ) >= 3 || abs(cy - meshCenterY) >= 2
        val timeExpired = tick < meshTick || (tick - meshTick) >= MESH_REFRESH_TICKS

        if (!meshDirty &&
            level === meshLevel &&
            radius == meshRadius &&
            !movedFar &&
            !timeExpired
        ) {
            return
        }

        meshLevel = level
        meshTick = tick
        meshCenterX = cx
        meshCenterY = cy
        meshCenterZ = cz
        meshRadius = radius
        meshDirty = false

        val span = radius * 2 + 1
        ensureGridCapacity(span)

        val originX = cx - radius
        val originZ = cz - radius
        val uvOriginX = originX and 1023.inv()
        val uvOriginZ = originZ and 1023.inv()

        val minY = level.minY
        val maxY = level.maxY
        val chunkSource = level.chunkSource
        val radiusSq = (radius + 1) * (radius + 1)

        storage.clearStates()
        storage.byteBufferBuilder.clear()
        val vc = storage.byteBufferBuilder.begin(ClientRenderPipelines.GroundReflection.Surface)
        var emittedQuads = 0

        meshBaseX = cx
        meshBaseY = cy
        meshBaseZ = cz

        outdoorTopBlockY.fill(Int.MIN_VALUE)
        outdoorTopFloatY.fill(Float.NaN)

        // Pass A: Long-range sky-exposed terrain, slabs, stairs, & water layer
        if (hasSkyLight) {
            gridKey.fill(0)
            gridKind.fill(KIND_NONE)
            gridVisited.fill(false)

            var cachedChunkX = Int.MIN_VALUE
            var cachedChunkZ = Int.MIN_VALUE
            var cachedChunk: LevelChunk? = null

            for (gz in 0 until span) {
                val wz = originZ + gz
                val dz = wz - cz
                val rowOff = gz * span
                val chunkZ = wz shr 4

                for (gx in 0 until span) {
                    val wx = originX + gx
                    val dx = wx - cx
                    if (dx * dx + dz * dz > radiusSq) continue

                    val chunkX = wx shr 4
                    if (chunkX != cachedChunkX || chunkZ != cachedChunkZ) {
                        cachedChunkX = chunkX
                        cachedChunkZ = chunkZ
                        cachedChunk = chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)
                    }
                    val chunk = cachedChunk
                    if (chunk == null || chunk.isEmpty) continue

                    var colKind = KIND_NONE
                    var colTopY = 0f
                    var colBlockY = minY
                    var emittedStairInCol = false

                    var hy = max(
                        chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, wx, wz),
                        chunk.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz),
                    ).coerceAtMost(maxY - 1)

                    var steps = 0
                    while (hy >= minY && steps <= MAX_WALK_DOWN) {
                        mutablePos.set(wx, hy, wz)
                        val state = chunk.getBlockState(mutablePos)
                        if (state.isAir) {
                            hy--
                            continue
                        }
                        val fluid = state.fluidState
                        if (isWaterFluid(fluid)) {
                            if (isExposedWaterTop(level, chunk, wx, hy, wz, maxY)) {
                                val visShape = state.getShape(level, mutablePos)
                                val colShape = state.getCollisionShape(level, mutablePos)
                                if (!colShape.isEmpty && !visShape.isEmpty &&
                                    isTrueFlatTopSurface(state, colShape, visShape) &&
                                    visShape.max(Direction.Axis.Y) >= 0.99
                                ) {
                                    if (isClearAboveSurface(level, chunk, wx, hy, wz, maxY)) {
                                        colKind = if (isSmoothBlock(state)) KIND_ICE else KIND_GROUND
                                        colTopY = hy + visShape.max(Direction.Axis.Y).toFloat()
                                        colBlockY = hy
                                    }
                                } else {
                                    colKind = KIND_WATER
                                    colTopY = hy + fluid.getHeight(level, mutablePos).coerceIn(0.12f, 0.96f)
                                    colBlockY = hy
                                }
                            }
                            break
                        }
                        if (!fluid.isEmpty || state.`is`(BlockTags.LEAVES)) break

                        val visShape = state.getShape(level, mutablePos)
                        val colShape = state.getCollisionShape(level, mutablePos)
                        if (colShape.isEmpty) {
                            if (isFloorCoveringDecoration(state)) {
                                break
                            }
                            hy--
                            steps++
                            continue
                        }
                        if (visShape.isEmpty) break

                        if (isStepStairBlock(state, visShape)) {
                            if (emittedQuads < MAX_QUADS && isClearAboveSurface(level, chunk, wx, hy, wz, maxY)) {
                                abovePos.set(wx, min(maxY - 1, hy + 1), wz)
                                val skyB = (level.getBrightness(LightLayer.SKY, abovePos) * 5 + 7) / 15
                                val blkB = (level.getBrightness(LightLayer.BLOCK, abovePos) * 5 + 7) / 15
                                val added = emitStairTreads(
                                    vc, visShape, wx, hy, wz, camY,
                                    uvOriginX, uvOriginZ, cx, cy, cz,
                                    skyB, blkB, MAX_QUADS - emittedQuads,
                                )
                                if (added > 0) {
                                    emittedQuads += added
                                    val idx = rowOff + gx
                                    outdoorTopBlockY[idx] = hy
                                    outdoorTopFloatY[idx] = hy + 0.5f
                                    emittedStairInCol = true
                                }
                            }
                            break
                        }

                        if (isReflectableGround(state, colShape, visShape)) {
                            if (isClearAboveSurface(level, chunk, wx, hy, wz, maxY)) {
                                colKind = if (isSmoothBlock(state)) KIND_ICE else KIND_GROUND
                                colTopY = hy + visShape.max(Direction.Axis.Y).toFloat()
                                colBlockY = hy
                            }
                            break
                        }

                        // Non-full obstacle (wall, fence, chest, lantern, etc.): step down to expose floor beneath its base!
                        if (!isFloorCoveringDecoration(state) &&
                            !Block.isFaceFull(colShape.getFaceShape(Direction.DOWN), Direction.DOWN)
                        ) {
                            hy--
                            steps++
                            continue
                        }
                        break
                    }

                    if (!emittedStairInCol && colKind != KIND_NONE && colTopY <= camY - 0.04) {
                        abovePos.set(wx, min(maxY - 1, colBlockY + 1), wz)
                        val skyBucket = (level.getBrightness(LightLayer.SKY, abovePos) * 5 + 7) / 15
                        val blockBucket = (level.getBrightness(LightLayer.BLOCK, abovePos) * 5 + 7) / 15
                        val qY = ((colTopY - minY) * 16.0f).roundToInt().coerceIn(0, 0x7FFF)
                        val idx = rowOff + gx
                        gridKind[idx] = colKind
                        gridTopY[idx] = colTopY
                        outdoorTopBlockY[idx] = colBlockY
                        outdoorTopFloatY[idx] = colTopY
                        gridKey[idx] = 1 or (qY shl 1) or (blockBucket shl 16) or (skyBucket shl 19) or (colKind.toInt() shl 22)
                    }
                }
            }

            if (emittedQuads < MAX_QUADS) {
                emittedQuads += emitGreedyGrid(
                    vc, span, originX, originZ, uvOriginX, uvOriginZ, cx, cy, cz,
                    MAX_QUADS - emittedQuads,
                )
            }
        }

        // Pass B: Multi-layer indoor / under-overhang / cave / arena floor & stair scan around camera
        if (emittedQuads < MAX_QUADS) {
            val inRad = min(radius, INDOOR_MAX_RADIUS)
            val inRadSq = inRad * inRad
            val gxMin = max(0, radius - inRad)
            val gxMax = min(span - 1, radius + inRad)
            val yTop = min(maxY - 1, cy + INDOOR_SCAN_UP)
            val yBot = max(minY, cy - INDOOR_SCAN_DOWN)

            var cachedChunkX = Int.MIN_VALUE
            var cachedChunkZ = Int.MIN_VALUE
            var cachedChunk: LevelChunk? = null
            val layerCount = ByteArray(span * span)

            for (wy in yTop downTo yBot) {
                if (emittedQuads >= MAX_QUADS) break
                if (wy > camY) continue
                var anyInSlice = false
                gridKey.fill(0)
                gridVisited.fill(false)

                for (gz in gxMin..gxMax) {
                    val wz = originZ + gz
                    val dz = wz - cz
                    val rowOff = gz * span
                    val chunkZ = wz shr 4

                    for (gx in gxMin..gxMax) {
                        val idx = rowOff + gx
                        if (layerCount[idx] >= 2) continue
                        if (outdoorTopBlockY[idx] == wy) continue

                        val wx = originX + gx
                        val dx = wx - cx
                        if (dx * dx + dz * dz > inRadSq) continue

                        val chunkX = wx shr 4
                        if (chunkX != cachedChunkX || chunkZ != cachedChunkZ) {
                            cachedChunkX = chunkX
                            cachedChunkZ = chunkZ
                            cachedChunk = chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)
                        }
                        val chunk = cachedChunk
                        if (chunk == null || chunk.isEmpty) continue

                        mutablePos.set(wx, wy, wz)
                        val state = chunk.getBlockState(mutablePos)
                        if (state.isAir) continue

                        val fluid = state.fluidState
                        var colKind = KIND_NONE
                        var colTopY = 0f

                        if (isWaterFluid(fluid)) {
                            if (isExposedWaterTop(level, chunk, wx, wy, wz, maxY)) {
                                colKind = KIND_WATER
                                colTopY = wy + fluid.getHeight(level, mutablePos).coerceIn(0.12f, 0.96f)
                            }
                        } else if (fluid.isEmpty && !state.`is`(BlockTags.LEAVES)) {
                            if (isClearAboveSurface(level, chunk, wx, wy, wz, maxY)) {
                                val visShape = state.getShape(level, mutablePos)
                                val colShape = state.getCollisionShape(level, mutablePos)
                                if (!colShape.isEmpty && !visShape.isEmpty) {
                                    if (isStepStairBlock(state, visShape)) {
                                        if (emittedQuads < MAX_QUADS) {
                                            abovePos.set(wx, min(maxY - 1, wy + 1), wz)
                                            val skyB = if (hasSkyLight) {
                                                (level.getBrightness(LightLayer.SKY, abovePos) * 5 + 7) / 15
                                            } else {
                                                0
                                            }
                                            val blkB = (level.getBrightness(LightLayer.BLOCK, abovePos) * 5 + 7) / 15
                                            val added = emitStairTreads(
                                                vc, visShape, wx, wy, wz, camY,
                                                uvOriginX, uvOriginZ, cx, cy, cz,
                                                skyB, blkB, MAX_QUADS - emittedQuads,
                                            )
                                            if (added > 0) {
                                                emittedQuads += added
                                                layerCount[idx] = (layerCount[idx] + 1).toByte()
                                                if (outdoorTopFloatY[idx].isNaN()) {
                                                    outdoorTopFloatY[idx] = wy + 0.5f
                                                }
                                            }
                                        }
                                        continue
                                    } else if (isReflectableGround(state, colShape, visShape)) {
                                        colKind = if (isSmoothBlock(state)) KIND_ICE else KIND_GROUND
                                        colTopY = wy + visShape.max(Direction.Axis.Y).toFloat()
                                    }
                                }
                            }
                        }

                        if (colKind != KIND_NONE && colTopY <= camY - 0.04) {
                            abovePos.set(wx, min(maxY - 1, wy + 1), wz)
                            val skyBucket = if (hasSkyLight) {
                                (level.getBrightness(LightLayer.SKY, abovePos) * 5 + 7) / 15
                            } else {
                                0
                            }
                            val blockBucket = (level.getBrightness(LightLayer.BLOCK, abovePos) * 5 + 7) / 15
                            val qY = ((colTopY - minY) * 16.0f).roundToInt().coerceIn(0, 0x7FFF)
                            gridTopY[idx] = colTopY
                            if (outdoorTopFloatY[idx].isNaN()) {
                                outdoorTopFloatY[idx] = colTopY
                            }
                            gridKey[idx] = 1 or (qY shl 1) or (blockBucket shl 16) or (skyBucket shl 19) or (colKind.toInt() shl 22)
                            layerCount[idx] = (layerCount[idx] + 1).toByte()
                            anyInSlice = true
                        }
                    }
                }

                if (anyInSlice && emittedQuads < MAX_QUADS) {
                    emittedQuads += emitGreedyGrid(
                        vc, span, originX, originZ, uvOriginX, uvOriginZ, cx, cy, cz,
                        MAX_QUADS - emittedQuads,
                    )
                }
            }
        }

        if (emittedQuads > 0) {
            vc.build()?.use { meshData ->
                storage.uploadAndSet(meshData, ClientRenderPipelines.GroundReflection.Surface)
            }
        } else {
            storage.clearBuffers()
        }
        storage.byteBufferBuilder.clear()

        // Update 256x256 1/16-block 3D sub-block WorldMapSampler (zero MapColor RGB!)
        updateWorldMapTexture(level, cx, cy, cz, radius, hasSkyLight)
    }

    /**
     * Populates the `256x256` `RGBA8_UNORM` geometry map centered on `(cx, cz)`:
     * - `R` + low nibble of `B` (`12 bits`): `topY16` in `1/16`-block (`0.0625m`) units above `mapBaseY`
     * - `G` + high nibble of `B` (`12 bits`): `botY16` in `1/16`-block (`0.0625m`) units above `mapBaseY`
     * - `A` (`8 bits`): `0` = empty air; `64..255` = sub-block horizontal `halfWidth` (`0.125..0.50`)
     */
    private fun updateWorldMapTexture(
        level: ClientLevel,
        cx: Int,
        cy: Int,
        cz: Int,
        radius: Int,
        hasSkyLight: Boolean,
    ) {
        val img = worldMapImage ?: return
        val tex = worldMapTexture ?: return

        val mOrigX = cx - WORLD_MAP_HALF
        val mOrigZ = cz - WORLD_MAP_HALF
        val mBaseY = max(level.minY, (cy - MAP_BASE_Y_OFFSET) and 3.inv())

        mapOriginX = mOrigX
        mapOriginZ = mOrigZ
        mapBaseY = mBaseY

        val minY = level.minY
        val maxY = level.maxY
        val chunkSource = level.chunkSource

        val mapRad = min(WORLD_MAP_HALF - 2, (radius * 1.35f).roundToInt() + 6)
        val mapRadSq = mapRad * mapRad

        // Detect low indoor ceiling and floor Y via 3x3 consensus so single beams, slabs, or jumps
        // never flip the entire 256x256 world map between seg1 and seg2 or chop off ceiling height.
        var ceilingCapY = min(maxY - 1, cy + 36)
        var camFloorY = (cy - 2).toFloat()
        run {
            var ceilHits = 0
            var maxCeilY = min(maxY - 1, cy + 36)
            var foundCeilMax = Int.MIN_VALUE
            val floorSamples = FloatArray(9)
            var floorCount = 0

            for (oz in -1..1) {
                val sz = cz + oz
                for (ox in -1..1) {
                    val sx = cx + ox
                    val sChunk = chunkSource.getChunk(sx shr 4, sz shr 4, ChunkStatus.FULL, false)
                    if (sChunk == null || sChunk.isEmpty) continue

                    for (ry in (cy + 1)..min(maxY - 1, cy + 16)) {
                        mutablePos.set(sx, ry, sz)
                        val st = sChunk.getBlockState(mutablePos)
                        if (!st.isAir && st.fluidState.isEmpty) {
                            val cs = st.getCollisionShape(level, mutablePos)
                            if (!cs.isEmpty && Block.isFaceFull(cs.getFaceShape(Direction.DOWN), Direction.DOWN)) {
                                ceilHits++
                                if (ry - 1 > foundCeilMax) {
                                    foundCeilMax = ry - 1
                                }
                                break
                            }
                        }
                    }
                    for (fy in cy downTo max(minY, cy - 14)) {
                        mutablePos.set(sx, fy, sz)
                        val st = sChunk.getBlockState(mutablePos)
                        if (!st.isAir) {
                            val vs = st.getShape(level, mutablePos)
                            val cs = st.getCollisionShape(level, mutablePos)
                            if (!cs.isEmpty && !vs.isEmpty) {
                                floorSamples[floorCount++] = fy + vs.max(Direction.Axis.Y).toFloat()
                                break
                            }
                        }
                    }
                }
            }

            if (ceilHits >= 6 && foundCeilMax > Int.MIN_VALUE) {
                ceilingCapY = min(maxCeilY, max(cy + 4, foundCeilMax))
            }
            if (floorCount > 0) {
                java.util.Arrays.sort(floorSamples, 0, floorCount)
                camFloorY = floorSamples[floorCount / 2]
            }
        }

        val yScanBottom = max(minY, cy - 16)
        var cachedChunkX = Int.MIN_VALUE
        var cachedChunkZ = Int.MIN_VALUE
        var cachedChunk: LevelChunk? = null

        for (mz in 0 until WORLD_MAP_SIZE) {
            val wz = mOrigZ + mz
            val dz = wz - cz
            val chunkZ = wz shr 4

            for (mx in 0 until WORLD_MAP_SIZE) {
                val wx = mOrigX + mx
                val dx = wx - cx
                if (dx * dx + dz * dz > mapRadSq) {
                    img.setPixelABGR(mx, mz, 0)
                    continue
                }

                val chunkX = wx shr 4
                if (chunkX != cachedChunkX || chunkZ != cachedChunkZ) {
                    cachedChunkX = chunkX
                    cachedChunkZ = chunkZ
                    cachedChunk = chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)
                }
                val chunk = cachedChunk
                if (chunk == null || chunk.isEmpty) {
                    img.setPixelABGR(mx, mz, 0)
                    continue
                }

                val surfCap = if (hasSkyLight) {
                    min(
                        maxY - 1,
                        max(
                            chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, wx, wz),
                            cy + 20,
                        ),
                    )
                } else {
                    ceilingCapY
                }
                val yTopLimit = min(surfCap, min(maxY - 1, max(ceilingCapY, cy + 4)))

                // Scan upward from yScanBottom to yTopLimit to capture the primary wall/pillar OR floating arch
                var seg1Bot = Float.NaN
                var seg1Top = Float.NaN
                var seg1Hw = 0.5f

                var seg2Bot = Float.NaN
                var seg2Top = Float.NaN
                var seg2Hw = 0.5f
                var gapAfterSeg1 = false

                for (wy in yScanBottom..yTopLimit) {
                    mutablePos.set(wx, wy, wz)
                    val state = chunk.getBlockState(mutablePos)
                    if (state.isAir || !state.fluidState.isEmpty) {
                        if (!seg1Top.isNaN()) gapAfterSeg1 = true
                        continue
                    }
                    if (isIgnoredInWorldMap(state)) {
                        if (!seg1Top.isNaN()) gapAfterSeg1 = true
                        continue
                    }
                    val vis = state.getShape(level, mutablePos)
                    if (vis.isEmpty) {
                        if (!seg1Top.isNaN()) gapAfterSeg1 = true
                        continue
                    }
                    val b = vis.bounds()
                    val spanX = (b.maxX - b.minX).toFloat()
                    val spanZ = (b.maxZ - b.minZ).toFloat()
                    val spanY = (b.maxY - b.minY).toFloat()
                    // Skip tiny decorations (torches, candles, buttons, flowers, carpets, snow layers < 3)
                    if (spanX * spanZ < 0.08f || spanY < 0.18f) {
                        if (!seg1Top.isNaN()) gapAfterSeg1 = true
                        continue
                    }

                    val blkBot = wy + b.minY.toFloat()
                    val blkTop = wy + b.maxY.toFloat()
                    val blkHw = (max(spanX, spanZ) * 0.5f).coerceIn(0.14f, 0.50f)

                    if (!gapAfterSeg1) {
                        if (seg1Bot.isNaN()) {
                            seg1Bot = blkBot
                            seg1Top = blkTop
                            seg1Hw = blkHw
                        } else if (blkBot <= seg1Top + 0.15f) {
                            seg1Top = max(seg1Top, blkTop)
                            // Use wall/pillar width of the upper portion above ground
                            if (wy >= cy - 2) {
                                seg1Hw = blkHw
                            }
                        } else {
                            gapAfterSeg1 = true
                            seg2Bot = blkBot
                            seg2Top = blkTop
                            seg2Hw = blkHw
                        }
                    } else {
                        if (seg2Bot.isNaN()) {
                            seg2Bot = blkBot
                            seg2Top = blkTop
                            seg2Hw = blkHw
                        } else if (blkBot <= seg2Top + 0.15f) {
                            seg2Top = max(seg2Top, blkTop)
                            seg2Hw = max(seg2Hw, blkHw)
                        }
                    }
                }

                // Choose elevated arch/overhang segment with hysteresis against the stabilized median floor Y
                // so walking onto slabs/stairs or jumping never flips columns across the whole map.
                var finalBot = seg1Bot
                var finalTop = seg1Top
                var finalHw = seg1Hw
                if (!seg2Top.isNaN() && (seg1Top.isNaN() || (seg1Top <= camFloorY + 0.85f && seg2Bot >= seg1Top + 1.4f))) {
                    finalBot = seg2Bot
                    finalTop = seg2Top
                    finalHw = seg2Hw
                }

                if (finalTop.isNaN() || finalTop <= mBaseY.toFloat()) {
                    img.setPixelABGR(mx, mz, 0)
                } else {
                    val top16 = ((finalTop - mBaseY.toFloat()) * 16.0f).roundToInt().coerceIn(0, 4095)
                    val bot16 = ((finalBot - mBaseY.toFloat()) * 16.0f).roundToInt().coerceIn(0, top16)
                    val rByte = top16 and 0xFF
                    val gByte = bot16 and 0xFF
                    val bByte = ((top16 ushr 8) and 0xF) or (((bot16 ushr 8) and 0xF) shl 4)
                    val aByte = (finalHw * 2.0f * 255.0f).roundToInt().coerceIn(64, 255)
                    val abgr = (aByte shl 24) or (bByte shl 16) or (gByte shl 8) or rByte
                    img.setPixelABGR(mx, mz, abgr)
                }
            }
        }

        gpuDevice.createCommandEncoder().writeToTexture(tex, img)
    }

    /**
     * Emits exact sub-block horizontal quads (`0.5 x 0.5` / `1.0 x 0.5`) for right-side-up stairs
     * (straight, inner-corner, and outer-corner) at both `y = 0.5` and `y = 1.0` treads with zero air overhang.
     */
    @Suppress("LongParameterList")
    private fun emitStairTreads(
        vc: VertexConsumer,
        visShape: VoxelShape,
        wx: Int,
        wy: Int,
        wz: Int,
        camY: Double,
        uvOriginX: Int,
        uvOriginZ: Int,
        baseX: Int,
        baseY: Int,
        baseZ: Int,
        skyBucket: Int,
        blockBucket: Int,
        budget: Int,
    ): Int {
        if (budget <= 0) return 0
        val boxes = visShape.toAabbs()
        if (boxes.isEmpty()) return 0

        fun quadTopAt(cxQ: Double, czQ: Double): Float {
            var top = 0f
            for (i in boxes.indices) {
                val b = boxes[i]
                if (cxQ > b.minX && cxQ < b.maxX && czQ > b.minZ && czQ < b.maxZ) {
                    if (b.maxY.toFloat() > top) {
                        top = b.maxY.toFloat()
                    }
                }
            }
            return top
        }

        val h00 = quadTopAt(0.25, 0.25)
        val h10 = quadTopAt(0.75, 0.25)
        val h01 = quadTopAt(0.25, 0.75)
        val h11 = quadTopAt(0.75, 0.75)

        val gByte = (skyBucket * 255 / 5).coerceIn(0, 255)
        val bByte = (blockBucket * 255 / 5).coerceIn(0, 255)
        var emitted = 0

        fun emitSubQuad(lx0: Float, lz0: Float, lx1: Float, lz1: Float, localH: Float) {
            if (emitted >= budget || localH < 0.25f) return
            val worldTopY = wy + localH
            if (worldTopY > camY - 0.04) return

            val x0 = (wx - baseX).toFloat() + lx0
            val x1 = (wx - baseX).toFloat() + lx1
            val z0 = (wz - baseZ).toFloat() + lz0
            val z1 = (wz - baseZ).toFloat() + lz1
            val y = (worldTopY - baseY.toFloat()) + SURFACE_DEPTH_BIAS_Y

            val u0 = (wx - uvOriginX).toFloat() + lx0
            val u1 = (wx - uvOriginX).toFloat() + lx1
            val v0 = (wz - uvOriginZ).toFloat() + lz0
            val v1 = (wz - uvOriginZ).toFloat() + lz1

            vc.addVertex(x0, y, z0).setUv(u0, v0).setColor(0, gByte, bByte, 255)
            vc.addVertex(x0, y, z1).setUv(u0, v1).setColor(0, gByte, bByte, 255)
            vc.addVertex(x1, y, z1).setUv(u1, v1).setColor(0, gByte, bByte, 255)
            vc.addVertex(x1, y, z0).setUv(u1, v0).setColor(0, gByte, bByte, 255)
            emitted++
        }

        // Merge entire 1x1 if all 4 quadrants match; else merge along X per half-row
        if (abs(h00 - h10) < 0.01f && abs(h01 - h11) < 0.01f && abs(h00 - h01) < 0.01f) {
            emitSubQuad(0.0f, 0.0f, 1.0f, 1.0f, h00)
        } else {
            if (abs(h00 - h10) < 0.01f) {
                emitSubQuad(0.0f, 0.0f, 1.0f, 0.5f, h00)
            } else {
                emitSubQuad(0.0f, 0.0f, 0.5f, 0.5f, h00)
                emitSubQuad(0.5f, 0.0f, 1.0f, 0.5f, h10)
            }
            if (abs(h01 - h11) < 0.01f) {
                emitSubQuad(0.0f, 0.5f, 1.0f, 1.0f, h01)
            } else {
                emitSubQuad(0.0f, 0.5f, 0.5f, 1.0f, h01)
                emitSubQuad(0.5f, 0.5f, 1.0f, 1.0f, h11)
            }
        }
        return emitted
    }

    @Suppress("LongParameterList")
    private fun emitGreedyGrid(
        vc: VertexConsumer,
        span: Int,
        originX: Int,
        originZ: Int,
        uvOriginX: Int,
        uvOriginZ: Int,
        baseX: Int,
        baseY: Int,
        baseZ: Int,
        budget: Int,
    ): Int {
        if (budget <= 0) return 0
        var count = 0

        for (gz in 0 until span) {
            val rowOff = gz * span
            var gx = 0
            while (gx < span) {
                val idx = rowOff + gx
                val key = gridKey[idx]
                if (key == 0 || gridVisited[idx]) {
                    gx++
                    continue
                }

                var w = 1
                while (gx + w < span) {
                    val nIdx = rowOff + gx + w
                    if (gridKey[nIdx] != key || gridVisited[nIdx]) break
                    w++
                }

                var h = 1
                outer@ while (gz + h < span) {
                    val nRow = (gz + h) * span + gx
                    for (kx in 0 until w) {
                        if (gridKey[nRow + kx] != key || gridVisited[nRow + kx]) {
                            break@outer
                        }
                    }
                    h++
                }

                for (kz in 0 until h) {
                    val mRow = (gz + kz) * span + gx
                    for (kx in 0 until w) {
                        gridVisited[mRow + kx] = true
                    }
                }

                val topY = gridTopY[idx]
                val blockBucket = (key ushr 16) and 0x7
                val skyBucket = (key ushr 19) and 0x7
                val kind = ((key ushr 22) and 0x3).toByte()

                val rByte = when (kind) {
                    KIND_WATER -> 255
                    KIND_ICE -> 128
                    else -> 0
                }
                val gByte = (skyBucket * 255 / 5).coerceIn(0, 255)
                val bByte = (blockBucket * 255 / 5).coerceIn(0, 255)
                val aByte = 255

                val wx0 = originX + gx
                val wz0 = originZ + gz
                val wx1 = wx0 + w
                val wz1 = wz0 + h

                val x0 = (wx0 - baseX).toFloat()
                val x1 = (wx1 - baseX).toFloat()
                val z0 = (wz0 - baseZ).toFloat()
                val z1 = (wz1 - baseZ).toFloat()
                val y = (topY - baseY.toFloat()) + SURFACE_DEPTH_BIAS_Y

                val u0 = (wx0 - uvOriginX).toFloat()
                val u1 = (wx1 - uvOriginX).toFloat()
                val v0 = (wz0 - uvOriginZ).toFloat()
                val v1 = (wz1 - uvOriginZ).toFloat()

                vc.addVertex(x0, y, z0).setUv(u0, v0).setColor(rByte, gByte, bByte, aByte)
                vc.addVertex(x0, y, z1).setUv(u0, v1).setColor(rByte, gByte, bByte, aByte)
                vc.addVertex(x1, y, z1).setUv(u1, v1).setColor(rByte, gByte, bByte, aByte)
                vc.addVertex(x1, y, z0).setUv(u1, v0).setColor(rByte, gByte, bByte, aByte)

                count++
                if (count >= budget) return count
                gx += w
            }
        }
        return count
    }

    private fun isWaterFluid(fluid: FluidState): Boolean {
        val type = fluid.type
        return type === Fluids.WATER || type === Fluids.FLOWING_WATER
    }

    private fun isSmoothBlock(state: BlockState): Boolean =
        state.`is`(BlockTags.ICE) || state.`is`(BlockTags.IMPERMEABLE)

    private fun isIgnoredInWorldMap(state: BlockState): Boolean =
        state.`is`(BlockTags.WOOL_CARPETS) ||
            state.`is`(BlockTags.RAILS) ||
            state.`is`(BlockTags.PRESSURE_PLATES) ||
            state.`is`(BlockTags.BUTTONS) ||
            state.`is`(BlockTags.FLOWERS) ||
            state.`is`(BlockTags.SAPLINGS) ||
            state.`is`(BlockTags.CROPS) ||
            state.`is`(BlockTags.BANNERS) ||
            state.`is`(BlockTags.ALL_SIGNS) ||
            state.`is`(BlockTags.CLIMBABLE) ||
            state.`is`(BlockTags.FIRE)

    private fun isFloorCoveringDecoration(state: BlockState): Boolean =
        state.`is`(BlockTags.WOOL_CARPETS) ||
            state.`is`(BlockTags.SNOW) ||
            state.`is`(BlockTags.RAILS) ||
            state.`is`(BlockTags.PRESSURE_PLATES) ||
            state.`is`(BlockTags.BEDS) ||
            state.`is`(BlockTags.TRAPDOORS)

    private fun isClearAboveSurface(
        level: ClientLevel,
        chunk: LevelChunk,
        wx: Int,
        wy: Int,
        wz: Int,
        maxY: Int,
    ): Boolean {
        if (wy + 1 >= maxY) return true
        abovePos.set(wx, wy + 1, wz)
        val above = chunk.getBlockState(abovePos)
        if (above.isAir) return true
        if (!above.fluidState.isEmpty) return false
        if (isFloorCoveringDecoration(above)) return false

        val visAbove = above.getShape(level, abovePos)
        val colAbove = above.getCollisionShape(level, abovePos)
        if (!visAbove.isEmpty && visAbove.min(Direction.Axis.Y) <= 0.01 && visAbove.max(Direction.Axis.Y) <= 0.16) {
            val b = visAbove.bounds()
            // Thin floor-hugging redstone repeaters, moss carpets, sculk veins, glow lichen
            if ((b.maxX - b.minX) >= 0.75 && (b.maxZ - b.minZ) >= 0.75) {
                return false
            }
        }
        if (colAbove.isEmpty) return true
        return !Block.isFaceFull(colAbove.getFaceShape(Direction.DOWN), Direction.DOWN)
    }

    private fun isExposedWaterTop(
        level: ClientLevel,
        chunk: LevelChunk,
        wx: Int,
        wy: Int,
        wz: Int,
        maxY: Int,
    ): Boolean {
        if (wy + 1 >= maxY) return true
        abovePos.set(wx, wy + 1, wz)
        val above = chunk.getBlockState(abovePos)
        if (isWaterFluid(above.fluidState)) return false
        if (above.isAir) return true
        val colAbove = above.getCollisionShape(level, abovePos)
        if (colAbove.isEmpty) return true
        return !Block.isFaceFull(colAbove.getFaceShape(Direction.DOWN), Direction.DOWN)
    }

    private fun isStepStairBlock(state: BlockState, visShape: VoxelShape): Boolean {
        if (!state.`is`(BlockTags.STAIRS) || visShape.isEmpty) return false
        return !Block.isFaceFull(visShape.getFaceShape(Direction.UP), Direction.UP)
    }

    /**
     * Accepts only genuinely flat, full `1x1` horizontal top faces (full blocks, slabs, upside-down
     * stairs, dirt paths, farmland, soul sand, full snow, enchanting tables, glass/ice blocks),
     * strictly rejecting chests, walls, fences, hoppers, cauldrons, anvils, lanterns, and partial snow.
     */
    private fun isTrueFlatTopSurface(
        state: BlockState,
        colShape: VoxelShape,
        visShape: VoxelShape,
    ): Boolean {
        if (colShape.isEmpty || visShape.isEmpty) return false
        val maxY = visShape.max(Direction.Axis.Y)
        if (colShape.max(Direction.Axis.Y) > 1.001) return false
        if (maxY >= 0.999) {
            return Block.isFaceFull(visShape.getFaceShape(Direction.UP), Direction.UP)
        }
        if (maxY < 0.49) return false
        if (state.`is`(BlockTags.STAIRS)) return false
        val b = visShape.bounds()
        if (b.minX > 0.001 || b.maxX < 0.999 || b.minZ > 0.001 || b.maxZ < 0.999) {
            return false
        }
        val slice = Shapes.box(0.015, maxY - 0.02, 0.015, 0.985, maxY - 0.001, 0.985)
        return !Shapes.joinIsNotEmpty(slice, visShape, BooleanOp.ONLY_FIRST)
    }

    private fun isReflectableGround(
        state: BlockState,
        colShape: VoxelShape,
        visShape: VoxelShape,
    ): Boolean {
        if (state.`is`(BlockTags.FENCES) ||
            state.`is`(BlockTags.FENCE_GATES) ||
            state.`is`(BlockTags.WALLS) ||
            state.`is`(BlockTags.DOORS) ||
            state.`is`(BlockTags.TRAPDOORS) ||
            state.`is`(BlockTags.WOOL_CARPETS) ||
            state.`is`(BlockTags.BEDS) ||
            state.`is`(BlockTags.RAILS) ||
            state.`is`(BlockTags.PRESSURE_PLATES) ||
            state.`is`(BlockTags.BUTTONS) ||
            state.`is`(BlockTags.CLIMBABLE) ||
            state.`is`(BlockTags.SAPLINGS) ||
            state.`is`(BlockTags.FLOWERS) ||
            state.`is`(BlockTags.CAMPFIRES) ||
            state.`is`(BlockTags.ANVIL) ||
            state.`is`(BlockTags.CAULDRONS) ||
            state.`is`(BlockTags.SHULKER_BOXES) ||
            state.`is`(BlockTags.ALL_SIGNS) ||
            state.`is`(BlockTags.BANNERS) ||
            state.`is`(BlockTags.CANDLES) ||
            state.`is`(BlockTags.FLOWER_POTS)
        ) {
            return false
        }
        return isTrueFlatTopSurface(state, colShape, visShape)
    }

    private fun ensureGridCapacity(span: Int) {
        if (gridSpan == span) return
        gridSpan = span
        val total = span * span
        gridKey = IntArray(total)
        gridTopY = FloatArray(total)
        gridKind = ByteArray(total)
        gridVisited = BooleanArray(total)
        outdoorTopBlockY = IntArray(total)
        outdoorTopFloatY = FloatArray(total)
    }

    private fun ensureWorldMapResources(): GpuTextureView {
        var view = worldMapView
        if (view != null && worldMapTexture != null && worldMapImage != null) {
            return view
        }
        runCatching { worldMapView?.close() }
        runCatching { worldMapTexture?.close() }
        runCatching { worldMapImage?.close() }

        val img = NativeImage(NativeImage.Format.RGBA, WORLD_MAP_SIZE, WORLD_MAP_SIZE, false)
        val tex = gpuDevice.createTexture(
            Supplier { "$LABEL WorldMap" },
            GpuTexture.USAGE_TEXTURE_BINDING or GpuTexture.USAGE_COPY_DST,
            GpuFormat.RGBA8_UNORM,
            WORLD_MAP_SIZE,
            WORLD_MAP_SIZE,
            1,
            1,
        )
        view = tex.asView()
        worldMapImage = img
        worldMapTexture = tex
        worldMapView = view
        return view
    }

    private fun ensureMeshStorage(): CachedMeshStorage {
        var s = meshStorage
        if (s == null) {
            s = CachedMeshStorage(LABEL)
            meshStorage = s
        }
        return s
    }

    private fun ensureRing(): MappableRingBuffer {
        var ring = uniformRing
        if (ring == null) {
            ring = ClientUniformDefine.GROUND_REFLECTION.createRingBuffer(Supplier { "$LABEL UBO" })
            uniformRing = ring
        }
        return ring
    }

    private fun isIrisShaderPackActive(): Boolean {
        if (!irisChecked) {
            irisChecked = true
            val candidates = arrayOf(
                "net.irisshaders.iris.api.v0.IrisApi",
                "net.coderbot.iris.api.v0.IrisApi",
            )
            for (className in candidates) {
                try {
                    val cls = Class.forName(className, false, GroundReflectionRenderer::class.java.classLoader)
                    irisGetInstance = cls.getMethod("getInstance")
                    irisIsInUse = cls.getMethod("isShaderPackInUse")
                    break
                } catch (_: Throwable) {
                    // Fail open when Iris is absent
                }
            }
        }
        val getInst = irisGetInstance ?: return false
        val inUse = irisIsInUse ?: return false
        return try {
            val api = getInst.invoke(null) ?: return false
            (inUse.invoke(api) as? Boolean) ?: false
        } catch (_: Throwable) {
            false
        }
    }
}
