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

package net.ccbluex.liquidbounce.features.module.modules.render.rainreflection

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.features.module.modules.render.rainreflection.ModuleRainReflections.SurfaceMode
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.utils.client.gpuDevice
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.begin
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.state.level.SkyRenderState
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.BlockTags
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.level.material.FogType
import org.joml.Matrix4f
import org.joml.Matrix4fc
import java.lang.reflect.Method
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Direct 3D World-Space Greedy-Meshed Planar Reflection Renderer (`雨天反射` / 水反).
 *
 * Completely replaces the fragile fullscreen `DepthSampler` normal-reconstruction SSR pipeline:
 * - **Zero `DepthSampler` / zero `copyDepthFrom`:** surfaces are built directly from loaded
 *   [LevelChunk] block & fluid geometry and occluded via Minecraft's native hardware depth test
 *   (`CompareOp.GREATER_THAN_OR_EQUAL, writeDepth = false`) on `mainTarget`.
 * - **2D greedy meshing + cached GPU vertex buffer:** contiguous coplanar water/ground/ice cells
 *   collapse into large horizontal quads (typically 85-95% reduction) and stay resident in a
 *   cached [GpuBuffer] across frames.
 * - **128x128 RGBA8 voxel-column + live entity map:** `R` encodes 0.5-block column top height,
 *   `GBA` encodes real block `MapColor` RGB (for seamless off-screen reflection fallback when tall
 *   trees or roofs rise above the viewport). Nearby living entities are stamped dynamically so
 *   players and mobs reflect right in puddles and lakes.
 * - **Single color copy (`copyColorFrom`):** identical proven pattern used by `HazeFilterRenderer`
 *   and `ClickGuiGlassBackdrop` across Vulkan, OpenGL, GL4ES, and MobileGLues on PojavLauncher.
 */
object RainReflectionRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} RainReflections"

    private const val VOXEL_MAP_SIZE = 128
    private const val VOXEL_MAP_CELLS = VOXEL_MAP_SIZE * VOXEL_MAP_SIZE
    private const val VOXEL_REFRESH_TICKS = 6L
    private const val MESH_REFRESH_TICKS = 6L
    private const val MAX_QUADS = 12_000
    private const val INITIAL_BUILDER_BYTES = 0x60000
    private const val RETRY_COOLDOWN_MS = 2000L

    private const val MAX_WALK_DOWN = 5
    private const val INDOOR_SCAN_DOWN = 10
    private const val INDOOR_SCAN_UP = 6
    private const val INDOOR_MAX_LAYERS_PER_COL = 2
    private const val WATER_UNDER_ROOF_DOWN = 10
    private const val WATER_UNDER_ROOF_UP = 4
    private const val MAX_STAMPED_ENTITIES = 24
    private const val TIME_WRAP_SECONDS = 3600.0

    private const val KIND_NONE: Byte = 0
    private const val KIND_GROUND: Byte = 1
    private const val KIND_ICE: Byte = 2
    private const val KIND_WATER: Byte = 3

    private val sceneCopyTarget = LazyRenderTargetHolder("$LABEL SceneCopy", useDepth = false)
    private var uniformRing: MappableRingBuffer? = null
    private var voxelTexture: DynamicTexture? = null
    private var byteBuilder: ByteBufferBuilder? = null

    private var cachedVertexBuffer: GpuBuffer? = null
    private var cachedVertexCount: Int = 0
    private var meshBaseX: Int = 0
    private var meshBaseY: Int = 0
    private var meshBaseZ: Int = 0

    private var meshLevel: ClientLevel? = null
    private var meshTick: Long = Long.MIN_VALUE
    private var meshCenterX: Int = Int.MIN_VALUE
    private var meshCenterY: Int = Int.MIN_VALUE
    private var meshCenterZ: Int = Int.MIN_VALUE
    private var meshRadius: Int = -1
    private var meshSurfaceMode: SurfaceMode = SurfaceMode.BOTH
    private var meshSkyExposed: Boolean = true
    private var meshCheckBiome: Boolean = false
    private var meshDirty: Boolean = true

    private var mapLevel: ClientLevel? = null
    private var mapTick: Long = Long.MIN_VALUE
    private var mapMinX: Int = Int.MIN_VALUE
    private var mapMinZ: Int = Int.MIN_VALUE
    private var mapBaseY: Int = 0
    private var mapDirty: Boolean = true
    private var lastEntityStampTick: Long = Long.MIN_VALUE
    private val baseVoxelPixels = IntArray(VOXEL_MAP_CELLS)
    private val dirtyEntityIndices = IntArray(512)
    private var dirtyEntityCount = 0

    // Reusable 2D grid buffers for fast zero-allocation greedy meshing
    private var gridSpan: Int = 0
    private var gridKey = IntArray(0)
    private var gridTopY = FloatArray(0)
    private var gridKind = ByteArray(0)
    private var gridVisited = BooleanArray(0)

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
    private var warnedUnavailable: Boolean = false

    // Lazy Iris shader-pack reflection probe (fails open on unknown signatures)
    private var irisChecked: Boolean = false
    private var irisGetInstance: Method? = null
    private var irisIsInUse: Method? = null

    fun reset() {
        nextRetryMs = 0L
        loggedError = false
        warnedUnavailable = false
        invalidateCache()
    }

    fun invalidateCache() {
        meshDirty = true
        meshTick = Long.MIN_VALUE
        mapDirty = true
        mapTick = Long.MIN_VALUE
    }

    fun dispose() {
        meshLevel = null
        mapLevel = null
        meshTick = Long.MIN_VALUE
        mapTick = Long.MIN_VALUE
        lastEntityStampTick = Long.MIN_VALUE
        dirtyEntityCount = 0
        meshDirty = true
        mapDirty = true
        cachedVertexBuffer?.close()
        cachedVertexBuffer = null
        cachedVertexCount = 0
        sceneCopyTarget.close()
        voxelTexture?.close()
        voxelTexture = null
        byteBuilder?.close()
        byteBuilder = null
    }

    @JvmStatic
    fun closeResources() {
        dispose()
        uniformRing?.close()
        uniformRing = null
    }

    private fun isSubmergedFog(fogType: FogType): Boolean =
        fogType == FogType.WATER || fogType == FogType.LAVA || fogType == FogType.POWDER_SNOW

    @JvmStatic
    fun render(
        cameraState: CameraRenderState,
        levelProjectionMatrix: Matrix4fc?,
        skyState: SkyRenderState?,
        mainTarget: RenderTarget,
        partialTicks: Float,
    ) {
        if (!ModuleRainReflections.running) {
            return
        }
        val nowMs = System.currentTimeMillis()
        if (nowMs < nextRetryMs) {
            return
        }
        val level = mc.level ?: return
        if (isSubmergedFog(cameraState.fogType) || isSubmergedFog(mc.gameRenderer.mainCamera().fluidInCamera)) {
            return
        }
        if (isIrisShaderPackActive()) {
            return
        }

        val surfaceMode = ModuleRainReflections.surface
        val pureGroundReflect = surfaceMode == SurfaceMode.GROUND_REFLECT
        val worldRain = if (pureGroundReflect) 0.0f else level.getRainLevel(partialTicks).coerceIn(0f, 1f)
        val allowGround = surfaceMode != SurfaceMode.WATER
        val allowWater = surfaceMode != SurfaceMode.GROUND && !pureGroundReflect
        val effectiveRain = if (pureGroundReflect) {
            // Ground-only no-rain mode: always active in clear weather with zero rain overcast.
            1.0f
        } else if (ModuleRainReflections.onlyWhileRaining) {
            worldRain
        } else {
            if (worldRain < 0.01f) 1.0f else worldRain.coerceIn(0.45f, 1.0f)
        }
        // In `Ground` mode with `OnlyWhileRaining`, skip when dry.
        // `GroundReflect` is always active (no rain needed); `Both`/`Water` keep water reflective.
        if (effectiveRain <= 0.01f && !allowWater) {
            return
        }
        val activeSurfaceMode = when {
            effectiveRain <= 0.01f && allowWater -> SurfaceMode.WATER
            else -> surfaceMode
        }

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW < 2 || fullH < 2 || mainTarget.colorTextureView == null || !mainTarget.hasDepth()) {
            return
        }

        val pipeline = ClientRenderPipelines.RainReflection.Surface
        val compiled = RenderSystem.getCompiledPipelineNullable(pipeline)
        if (compiled == null) {
            if (!warnedUnavailable) {
                warnedUnavailable = true
                logger.warn(
                    "[RainReflections] Surface pipeline unavailable; retrying in {}ms.",
                    RETRY_COOLDOWN_MS,
                )
            }
            nextRetryMs = nowMs + RETRY_COOLDOWN_MS
            return
        }
        warnedUnavailable = false

        val proj = levelProjectionMatrix ?: cameraState.projectionMatrix
        viewProjMat.set(proj).mul(cameraState.viewRotationMatrix)

        val camX = cameraState.pos.x
        val camY = cameraState.pos.y
        val camZ = cameraState.pos.z
        val hasSkyLight = level.dimensionType().hasSkyLight()
        // Automatically relax SkyExposedOnly & CheckBiome inside skylight-less dimensions
        // AND in pure GroundReflect (no-rain) mode so every floor block reflects continuously.
        val effectiveSkyExposed = !pureGroundReflect && ModuleRainReflections.skyExposedOnly && hasSkyLight
        val checkBiome = !pureGroundReflect && ModuleRainReflections.checkBiome && hasSkyLight
        val radius = ModuleRainReflections.radius.coerceIn(16, 56)

        try {
            updateSurfaceMesh(
                level = level,
                camX = camX,
                camY = camY,
                camZ = camZ,
                radius = radius,
                mode = activeSurfaceMode,
                skyExposedOnly = effectiveSkyExposed,
                checkBiome = checkBiome,
            )

            val vbo = cachedVertexBuffer
            val vCount = cachedVertexCount
            if (vbo == null || vCount < 3) {
                return
            }

            val voxTex = ensureVoxelTexture()
            updateVoxelMap(level, voxTex, camX, camY, camZ, cameraState.isFirstPerson)
            val voxView = voxTex.textureView

            // Snapshot sharp world color into a separate texture before drawing onto mainTarget
            // (zero read/write feedback hazard on Vulkan & OpenGL, zero DepthSampler needed).
            val sceneCopy = sceneCopyTarget.initAndGet(fullW, fullH)
            sceneCopy.copyColorFrom(mainTarget)
            val sceneView = sceneCopy.colorTextureView ?: return

            val ring = ensureRing()
            ring.rotate()
            val uboSlice = ring.currentBuffer().slice()

            val skyVec = skyState?.skyColor
            val skyR = (skyVec?.x() ?: 0.46f).coerceIn(0.02f, 1.5f)
            val skyG = (skyVec?.y() ?: 0.62f).coerceIn(0.02f, 1.5f)
            val skyB = (skyVec?.z() ?: 0.88f).coerceIn(0.02f, 1.5f)

            val fogVec = cameraState.fogData.color
            val fogR = fogVec.x().coerceIn(0.02f, 1.5f)
            val fogG = fogVec.y().coerceIn(0.02f, 1.5f)
            val fogB = fogVec.z().coerceIn(0.02f, 1.5f)

            // Exact MC 26.3 SkyRenderer celestial direction: Ry(-90) * Rx(angle) * (0, 1, 0) = (-sin, cos, 0)
            val sunAngle = skyState?.sunAngle ?: 0.35f
            val moonAngle = skyState?.moonAngle ?: (sunAngle + Math.PI.toFloat())
            val sunX = -sin(sunAngle)
            val sunY = cos(sunAngle)
            val moonX = -sin(moonAngle)
            val moonY = cos(moonAngle)
            val rainBright = (skyState?.rainBrightness ?: (1.0f - worldRain * 0.8f)).coerceIn(0f, 1f)
            val sunVis = if (hasSkyLight) Mth.clamp((sunY + 0.08f) * 4.0f, 0f, 1f) * rainBright else 0f
            val moonVis = if (hasSkyLight) Mth.clamp((moonY + 0.08f) * 4.0f, 0f, 1f) * rainBright * 0.85f else 0f

            val elapsedSec = (((System.nanoTime() - startTimeNs) * 1.0e-9) % TIME_WRAP_SECONDS).toFloat()
            val strength = ModuleRainReflections.strength.coerceIn(0.2f, 2.5f)
            val puddles = if (allowGround) ModuleRainReflections.puddles.coerceIn(0.0f, 2.0f) else 0.0f
            val rippleFlag = if (ModuleRainReflections.ripples && !pureGroundReflect) 1.0f else 0.0f
            val waveAmt = if (pureGroundReflect) 0.0f else ModuleRainReflections.waveStrength.coerceIn(0.0f, 2.0f)
            val cloudFlag = if (ModuleRainReflections.skyClouds) 1.0f else 0.0f
            val nearRadius = ModuleRainReflections.nearRadius.coerceIn(0.0f, 12.0f)
            val nearFadeWidth = 1.25f
            val nearMinFresnel = ModuleRainReflections.nearReflection.coerceIn(0.0f, 1.0f)
            val nearSceneFill = ModuleRainReflections.nearSceneFill.coerceIn(0.0f, 1.0f)
            val pureFlag = if (pureGroundReflect) 1.0f else 0.0f

            val playerPos = mc.player?.getPosition(partialTicks)
            val playerRelX = if (playerPos != null) (playerPos.x - camX).toFloat() else 0.0f
            val playerRelY = if (playerPos != null) (playerPos.y - camY).toFloat() else 0.0f
            val playerRelZ = if (playerPos != null) (playerPos.z - camZ).toFloat() else 0.0f

            uboSlice.writeStd140 {
                // uVp0..uVp3: columns of (proj * viewRot)
                putVec4(viewProjMat.m00(), viewProjMat.m01(), viewProjMat.m02(), viewProjMat.m03())
                putVec4(viewProjMat.m10(), viewProjMat.m11(), viewProjMat.m12(), viewProjMat.m13())
                putVec4(viewProjMat.m20(), viewProjMat.m21(), viewProjMat.m22(), viewProjMat.m23())
                putVec4(viewProjMat.m30(), viewProjMat.m31(), viewProjMat.m32(), viewProjMat.m33())
                // uMeshOffset
                putVec4(
                    (meshBaseX - camX).toFloat(),
                    (meshBaseY - camY).toFloat(),
                    (meshBaseZ - camZ).toFloat(),
                    radius.toFloat(),
                )
                // uMapInfo
                putVec4(
                    (camX - mapMinX).toFloat(),
                    camY.toFloat(),
                    (camZ - mapMinZ).toFloat(),
                    VOXEL_MAP_SIZE.toFloat(),
                )
                // uMapMeta
                putVec4(mapBaseY.toFloat(), 1.0f / fullW.toFloat(), 1.0f / fullH.toFloat(), elapsedSec)
                // uSkyColor
                putVec4(skyR, skyG, skyB, effectiveRain)
                // uHorizonColor
                putVec4(fogR, fogG, fogB, worldRain)
                // uSunDir
                putVec4(sunX, sunY, 0.0f, sunVis)
                // uMoonDir
                putVec4(moonX, moonY, 0.0f, moonVis)
                // uTuning
                putVec4(strength, puddles, rippleFlag, waveAmt)
                // uStyle
                putVec4(0.95f, cloudFlag, 1.15f, if (hasSkyLight) 1.0f else 0.0f)
                // uNearParams: nearRadius, nearFadeWidth, nearMinFresnel, pureReflectFlag
                putVec4(nearRadius, nearFadeWidth, nearMinFresnel, pureFlag)
                // uPlayerRel: player feet relative to camera (for 1st & 3rd person), w = nearSceneFill
                putVec4(playerRelX, playerRelY, playerRelZ, nearSceneFill)
            }

            // Single hardware-depth-tested pass over greedy-merged 3D water & wet-ground quads!
            mainTarget.createRenderPass({ "$LABEL Surface" }, useDepthAttachment = true).use { pass ->
                pass.setPipeline(compiled)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("VoxelMapSampler", voxView, nearestSampler)
                pass.setUniform(ClientUniformDefine.RAIN_REFLECTION.uboName, uboSlice)
                pass.setVertexBuffer(0, vbo.slice())
                pass.draw(vCount, 1, 0, 0)
            }

            loggedError = false
        } catch (error: RuntimeException) {
            nextRetryMs = nowMs + RETRY_COOLDOWN_MS
            dispose()
            if (!loggedError) {
                loggedError = true
                logger.error("[RainReflections] Render error; retrying in {}ms.", RETRY_COOLDOWN_MS, error)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Greedy-meshed 3D surface extraction (zero per-frame chunk scans)
    // -------------------------------------------------------------------------

    @Suppress("LongParameterList")
    private fun updateSurfaceMesh(
        level: ClientLevel,
        camX: Double,
        camY: Double,
        camZ: Double,
        radius: Int,
        mode: SurfaceMode,
        skyExposedOnly: Boolean,
        checkBiome: Boolean,
    ) {
        val cx = Mth.floor(camX)
        val cy = Mth.floor(camY)
        val cz = Mth.floor(camZ)
        val tick = level.gameTime

        val movedFar = abs(cx - meshCenterX) >= 3 || abs(cz - meshCenterZ) >= 3 ||
            (!skyExposedOnly && abs(cy - meshCenterY) >= 2)
        val timeExpired = tick < meshTick || (tick - meshTick) >= MESH_REFRESH_TICKS

        if (!meshDirty &&
            level === meshLevel &&
            radius == meshRadius &&
            mode == meshSurfaceMode &&
            skyExposedOnly == meshSkyExposed &&
            checkBiome == meshCheckBiome &&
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
        meshSurfaceMode = mode
        meshSkyExposed = skyExposedOnly
        meshCheckBiome = checkBiome
        meshDirty = false

        val includeWater = mode != SurfaceMode.GROUND && mode != SurfaceMode.GROUND_REFLECT
        val includeGround = mode != SurfaceMode.WATER
        val span = radius * 2 + 1
        ensureGridCapacity(span)

        val originX = cx - radius
        val originZ = cz - radius
        val uvOriginX = originX and 1023.inv()
        val uvOriginZ = originZ and 1023.inv()

        val minY = level.minY
        val maxY = level.maxY
        val seaLevel = level.seaLevel
        val chunkSource = level.chunkSource
        val radiusSq = (radius + 1) * (radius + 1)

        val builderStorage = ensureByteBuilder()
        builderStorage.clear()
        val vc = builderStorage.begin(ClientRenderPipelines.RainReflection.Surface)
        var emittedQuads = 0

        val baseX = cx
        val baseY = cy
        val baseZ = cz
        meshBaseX = baseX
        meshBaseY = baseY
        meshBaseZ = baseZ

        if (skyExposedOnly) {
            // Primary sky-exposed layer (plus optional under-roof water scan inside same chunk loop)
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

                    // 1) Inspect top sky-exposed MOTION_BLOCKING / WORLD_SURFACE block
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
                            if (includeWater && isExposedWaterTop(chunk, wx, hy, wz, maxY)) {
                                // Check if a genuine full-cube / full-footprint flat top covers the fluid top
                                val shape = state.getCollisionShape(level, mutablePos)
                                if (!shape.isEmpty && isWideFlatTop(level, mutablePos, state, shape) && shape.max(Direction.Axis.Y) >= 0.96) {
                                    if (includeGround && (!checkBiome || canRainAt(level, wx, hy + 1, wz, seaLevel))) {
                                        colKind = if (state.`is`(BlockTags.ICE)) KIND_ICE else KIND_GROUND
                                        colTopY = hy + shape.max(Direction.Axis.Y).toFloat()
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
                        if (!fluid.isEmpty || state.`is`(BlockTags.LEAVES)) {
                            // Stop at lava or leaf canopies so under-tree ground remains dry
                            break
                        }
                        val shape = state.getCollisionShape(level, mutablePos)
                        if (shape.isEmpty) {
                            // Walk past thin plants, flowers, carpets, rails, single snow layers, torches
                            hy--
                            steps++
                            continue
                        }
                        if (includeGround && isReflectableGround(level, mutablePos, state, shape)) {
                            if (!checkBiome || canRainAt(level, wx, hy + 1, wz, seaLevel)) {
                                colKind = if (state.`is`(BlockTags.ICE)) KIND_ICE else KIND_GROUND
                                colTopY = hy + shape.max(Direction.Axis.Y).toFloat()
                                colBlockY = hy
                            }
                        }
                        break
                    }

                    // 2) Real water remains reflective even under bridges, overhangs, and indoors!
                    if (colKind == KIND_NONE && includeWater) {
                        val scanTop = min(maxY - 1, cy + WATER_UNDER_ROOF_UP)
                        val scanBot = max(minY, cy - WATER_UNDER_ROOF_DOWN)
                        for (wy in scanTop downTo scanBot) {
                            mutablePos.set(wx, wy, wz)
                            val st = chunk.getBlockState(mutablePos)
                            val fl = st.fluidState
                            if (isWaterFluid(fl) && isExposedWaterTop(chunk, wx, wy, wz, maxY)) {
                                colKind = KIND_WATER
                                colTopY = wy + fl.getHeight(level, mutablePos).coerceIn(0.12f, 0.96f)
                                colBlockY = wy
                                break
                            }
                        }
                    }

                    if (colKind != KIND_NONE && colTopY <= camY + 0.12) {
                        abovePos.set(wx, min(maxY - 1, colBlockY + 1), wz)
                        val skyBucket = (level.getBrightness(LightLayer.SKY, abovePos) * 5 + 7) / 15 // 0..5
                        val blockBucket = (level.getBrightness(LightLayer.BLOCK, abovePos) * 5 + 7) / 15 // 0..5
                        val qY = ((colTopY - minY) * 16.0f).roundToInt().coerceIn(0, 0x7FFF)
                        val idx = rowOff + gx
                        gridKind[idx] = colKind
                        gridTopY[idx] = colTopY
                        // Pack (kind[2], skyBucket[3], blockBucket[3], qY[15], valid[1])
                        gridKey[idx] = 1 or (qY shl 1) or (blockBucket shl 16) or (skyBucket shl 19) or (colKind.toInt() shl 22)
                    }
                }
            }

            // Soften ground edge cells touching dry/unexposed cells (keeps roof eaves smooth)
            for (gz in 1 until span - 1) {
                val row = gz * span
                for (gx in 1 until span - 1) {
                    val idx = row + gx
                    if (gridKind[idx] == KIND_GROUND) {
                        val dryAdj = gridKind[idx - 1] == KIND_NONE ||
                            gridKind[idx + 1] == KIND_NONE ||
                            gridKind[idx - span] == KIND_NONE ||
                            gridKind[idx + span] == KIND_NONE
                        if (dryAdj) {
                            gridKey[idx] = gridKey[idx] or (1 shl 24)
                        }
                    }
                }
            }

            emittedQuads += emitGreedyGrid(vc, span, originX, originZ, uvOriginX, uvOriginZ, baseX, baseY, baseZ, MAX_QUADS)
        } else {
            // Indoor / cave / Nether / End multi-layer scan around camera elevation
            val yTop = min(maxY - 1, cy + INDOOR_SCAN_UP)
            val yBot = max(minY, cy - INDOOR_SCAN_DOWN)
            // Keep pass count light by greedy-merging slice by slice around player feet
            var cachedChunkX = Int.MIN_VALUE
            var cachedChunkZ = Int.MIN_VALUE
            var cachedChunk: LevelChunk? = null

            val layerCount = ByteArray(span * span)
            for (wy in yTop downTo yBot) {
                if (emittedQuads >= MAX_QUADS) break
                if (wy > camY + 0.12) continue
                var anyInSlice = false
                gridKey.fill(0)
                gridVisited.fill(false)

                for (gz in 0 until span) {
                    val wz = originZ + gz
                    val dz = wz - cz
                    val rowOff = gz * span
                    val chunkZ = wz shr 4

                    for (gx in 0 until span) {
                        val idx = rowOff + gx
                        if (layerCount[idx] >= INDOOR_MAX_LAYERS_PER_COL) continue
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

                        mutablePos.set(wx, wy, wz)
                        val state = chunk.getBlockState(mutablePos)
                        if (state.isAir) continue

                        val fluid = state.fluidState
                        var colKind = KIND_NONE
                        var colTopY = 0f

                        if (isWaterFluid(fluid)) {
                            if (includeWater && isExposedWaterTop(chunk, wx, wy, wz, maxY)) {
                                colKind = KIND_WATER
                                colTopY = wy + fluid.getHeight(level, mutablePos).coerceIn(0.12f, 0.96f)
                            }
                        } else if (fluid.isEmpty && includeGround && !state.`is`(BlockTags.LEAVES)) {
                            abovePos.set(wx, min(maxY - 1, wy + 1), wz)
                            val above = chunk.getBlockState(abovePos)
                            if (above.isAir || (!above.isSolidRender() && above.fluidState.isEmpty &&
                                    above.getCollisionShape(level, abovePos).isEmpty)
                            ) {
                                val shape = state.getCollisionShape(level, mutablePos)
                                if (!shape.isEmpty && isReflectableGround(level, mutablePos, state, shape)) {
                                    colKind = if (state.`is`(BlockTags.ICE)) KIND_ICE else KIND_GROUND
                                    colTopY = wy + shape.max(Direction.Axis.Y).toFloat()
                                }
                            }
                        }

                        if (colKind != KIND_NONE && colTopY <= camY + 0.12) {
                            abovePos.set(wx, min(maxY - 1, wy + 1), wz)
                            val skyBucket = (level.getBrightness(LightLayer.SKY, abovePos) * 5 + 7) / 15
                            val blockBucket = (level.getBrightness(LightLayer.BLOCK, abovePos) * 5 + 7) / 15
                            val qY = ((colTopY - minY) * 16.0f).roundToInt().coerceIn(0, 0x7FFF)
                            gridTopY[idx] = colTopY
                            gridKey[idx] = 1 or (qY shl 1) or (blockBucket shl 16) or (skyBucket shl 19) or (colKind.toInt() shl 22)
                            layerCount[idx] = (layerCount[idx] + 1).toByte()
                            anyInSlice = true
                        }
                    }
                }

                if (anyInSlice) {
                    emittedQuads += emitGreedyGrid(
                        vc, span, originX, originZ, uvOriginX, uvOriginZ, baseX, baseY, baseZ,
                        MAX_QUADS - emittedQuads,
                    )
                }
            }
        }

        // Upload cached GPU vertex buffer (VulkanGpuBuffer.close automatically queues deferred destroy)
        cachedVertexBuffer?.close()
        cachedVertexBuffer = null
        cachedVertexCount = 0

        if (emittedQuads > 0) {
            val meshData = vc.build()
            if (meshData != null) {
                meshData.use { built ->
                    val vb = built.vertexBuffer()
                    if (vb.remaining() > 0) {
                        cachedVertexBuffer = gpuDevice.createBuffer(
                            { "$LABEL Mesh (${emittedQuads}q)" },
                            GpuBuffer.USAGE_VERTEX,
                            vb,
                        )
                        cachedVertexCount = emittedQuads * 6
                    }
                }
            }
        }
        builderStorage.clear()
    }

    @Suppress("LongParameterList")
    private fun emitGreedyGrid(
        vc: com.mojang.blaze3d.vertex.VertexConsumer,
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

                // Expand width along +X
                var w = 1
                while (gx + w < span) {
                    val nIdx = rowOff + gx + w
                    if (gridKey[nIdx] != key || gridVisited[nIdx]) break
                    w++
                }

                // Expand height along +Z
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

                // Mark merged rectangle visited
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
                val isDryEdge = ((key ushr 24) and 0x1) != 0

                val rByte = when (kind) {
                    KIND_WATER -> 255
                    KIND_ICE -> 128
                    else -> 0
                }
                val gByte = (skyBucket * 255 / 5).coerceIn(0, 255)
                val bByte = (blockBucket * 255 / 5).coerceIn(0, 255)
                val aByte = if (isDryEdge) 168 else 255

                val wx0 = originX + gx
                val wz0 = originZ + gz
                val wx1 = wx0 + w
                val wz1 = wz0 + h

                val x0 = (wx0 - baseX).toFloat()
                val x1 = (wx1 - baseX).toFloat()
                val z0 = (wz0 - baseZ).toFloat()
                val z1 = (wz1 - baseZ).toFloat()
                val y = topY - baseY.toFloat()

                val u0 = (wx0 - uvOriginX).toFloat()
                val u1 = (wx1 - uvOriginX).toFloat()
                val v0 = (wz0 - uvOriginZ).toFloat()
                val v1 = (wz1 - uvOriginZ).toFloat()

                // Emit 2 triangles (6 vertices) -> zero index buffer & zero sortQuads overhead
                vc.addVertex(x0, y, z0).setUv(u0, v0).setColor(rByte, gByte, bByte, aByte)
                vc.addVertex(x0, y, z1).setUv(u0, v1).setColor(rByte, gByte, bByte, aByte)
                vc.addVertex(x1, y, z1).setUv(u1, v1).setColor(rByte, gByte, bByte, aByte)

                vc.addVertex(x0, y, z0).setUv(u0, v0).setColor(rByte, gByte, bByte, aByte)
                vc.addVertex(x1, y, z1).setUv(u1, v1).setColor(rByte, gByte, bByte, aByte)
                vc.addVertex(x1, y, z0).setUv(u1, v0).setColor(rByte, gByte, bByte, aByte)

                count++
                if (count >= budget) return count
                gx += w
            }
        }
        return count
    }

    private fun isWaterFluid(fluid: net.minecraft.world.level.material.FluidState): Boolean {
        val type = fluid.type
        return type === Fluids.WATER || type === Fluids.FLOWING_WATER
    }

    private fun isExposedWaterTop(chunk: LevelChunk, wx: Int, wy: Int, wz: Int, maxY: Int): Boolean {
        if (wy + 1 >= maxY) return true
        abovePos.set(wx, wy + 1, wz)
        val above = chunk.getBlockState(abovePos)
        if (isWaterFluid(above.fluidState)) return false
        return !above.isSolidRender()
    }

    /**
     * Returns true ONLY for genuinely full solid cubes (`1x1x1`) or single-AABB full-footprint
     * flat horizontal slabs (bottom `0..0.5`, top `0.5..1.0`, double `0..1.0`).
     * Rejects stairs, fences, walls, gates, trapdoors, doors, panes, bars, chests, cauldrons,
     * hoppers, anvils, carpets, beds, snow layers, and other partial/stepped blocks that
     * otherwise emit floating flat/vertical paper-sheet quads.
     */
    private fun isWideFlatTop(
        level: ClientLevel,
        pos: BlockPos,
        state: BlockState,
        shape: net.minecraft.world.phys.shapes.VoxelShape,
    ): Boolean {
        if (shape.isEmpty) return false
        if (state.isCollisionShapeFullBlock(level, pos)) return true
        val aabbs = shape.toAabbs()
        if (aabbs.size != 1) return false
        val b = aabbs[0]
        return b.minX <= 0.01 && b.maxX >= 0.99 &&
            b.minZ <= 0.01 && b.maxZ >= 0.99 &&
            (b.maxY - b.minY) >= 0.45 &&
            b.maxY >= 0.48
    }

    private fun isReflectableGround(
        level: ClientLevel,
        pos: BlockPos,
        state: BlockState,
        shape: net.minecraft.world.phys.shapes.VoxelShape,
    ): Boolean {
        if (state.`is`(BlockTags.FENCES) ||
            state.`is`(BlockTags.FENCE_GATES) ||
            state.`is`(BlockTags.WALLS) ||
            state.`is`(BlockTags.DOORS) ||
            state.`is`(BlockTags.TRAPDOORS) ||
            state.`is`(BlockTags.STAIRS) ||
            state.`is`(BlockTags.CLIMBABLE) ||
            state.`is`(BlockTags.SAPLINGS) ||
            state.`is`(BlockTags.FLOWERS) ||
            state.`is`(BlockTags.WOOL_CARPETS) ||
            state.`is`(BlockTags.PRESSURE_PLATES) ||
            state.`is`(BlockTags.ALL_SIGNS) ||
            state.`is`(BlockTags.BANNERS) ||
            state.`is`(BlockTags.BEDS) ||
            state.`is`(BlockTags.LEAVES) ||
            state.`is`(BlockTags.CAMPFIRES) ||
            state.`is`(BlockTags.CANDLES) ||
            state.`is`(BlockTags.RAILS) ||
            state.`is`(BlockTags.BUTTONS) ||
            state.`is`(BlockTags.CROPS) ||
            state.`is`(BlockTags.SHULKER_BOXES) ||
            state.`is`(BlockTags.ANVIL) ||
            state.`is`(BlockTags.CAULDRONS)
        ) {
            return false
        }
        return isWideFlatTop(level, pos, state, shape)
    }

    private fun canRainAt(level: ClientLevel, wx: Int, wy: Int, wz: Int, seaLevel: Int): Boolean {
        abovePos.set(wx, wy, wz)
        val biome = level.getBiome(abovePos).value()
        return biome.getPrecipitationAt(abovePos, seaLevel) == Biome.Precipitation.RAIN
    }

    // -------------------------------------------------------------------------
    // 128x128 RGBA8 world voxel-column height + MapColor (+ live entity) map
    // -------------------------------------------------------------------------

    private fun updateVoxelMap(
        level: ClientLevel,
        tex: DynamicTexture,
        camX: Double,
        camY: Double,
        camZ: Double,
        isFirstPerson: Boolean,
    ) {
        val pixels = tex.pixels ?: return
        // Strictly chunk-aligned (-64 = -4 * 16) so every 16x16 loop tile (cx..cx+15, cz..cz+15)
        // maps 1:1 to a single LevelChunk without wrapping x & 15 into the wrong neighbor chunk!
        val newMinX = (Mth.floor(camX) and 15.inv()) - 64
        val newMinZ = (Mth.floor(camZ) and 15.inv()) - 64
        val newBaseY = Mth.clamp(Mth.floor(camY) - 32, level.minY - 4, level.maxY - 32)
        val tick = level.gameTime

        val needStaticRebuild = mapDirty ||
            level !== mapLevel ||
            newMinX != mapMinX ||
            newMinZ != mapMinZ ||
            abs(newBaseY - mapBaseY) >= 8 ||
            tick < mapTick ||
            (tick - mapTick) >= VOXEL_REFRESH_TICKS

        var needUpload = false

        if (needStaticRebuild) {
            mapLevel = level
            mapTick = tick
            mapMinX = newMinX
            mapMinZ = newMinZ
            mapBaseY = newBaseY
            mapDirty = false
            dirtyEntityCount = 0

            val chunkSource = level.chunkSource
            val minY = level.minY
            val maxY = level.maxY
            val camBlockY = Mth.clamp(Mth.floor(camY), minY, maxY - 1)
            val underCeiling = !level.dimensionType().hasSkyLight() ||
                level.getBrightness(LightLayer.SKY, BlockPos(Mth.floor(camX), camBlockY, Mth.floor(camZ))) < 12

            var cz = 0
            while (cz < VOXEL_MAP_SIZE) {
                var cx = 0
                while (cx < VOXEL_MAP_SIZE) {
                    val chunk = chunkSource.getChunk((newMinX + cx) shr 4, (newMinZ + cz) shr 4, ChunkStatus.FULL, false)
                    val empty = chunk == null || chunk.isEmpty
                    for (z in cz until cz + 16) {
                        val wz = newMinZ + z
                        val row = z * VOXEL_MAP_SIZE
                        for (x in cx until cx + 16) {
                            val packed = if (empty) {
                                0
                            } else {
                                sampleColumnPacked(
                                    level, chunk!!, newMinX + x, wz, minY, maxY, newBaseY, camBlockY, underCeiling,
                                )
                            }
                            baseVoxelPixels[row + x] = packed
                            pixels.setPixelABGR(x, z, packed)
                        }
                    }
                    cx += 16
                }
                cz += 16
            }
            needUpload = true
        }

        // Dynamically stamp nearby living entities (players & mobs) so they cast live reflections!
        val stampEntities = ModuleRainReflections.reflectEntities
        if (stampEntities && (needStaticRebuild || tick != lastEntityStampTick)) {
            lastEntityStampTick = tick
            // Restore previously stamped cells first
            for (i in 0 until dirtyEntityCount) {
                val cell = dirtyEntityIndices[i]
                val ex = cell and (VOXEL_MAP_SIZE - 1)
                val ez = cell ushr 7
                pixels.setPixelABGR(ex, ez, baseVoxelPixels[cell])
                needUpload = true
            }
            dirtyEntityCount = 0

            val localPlayer = mc.player
            val curMinX = mapMinX
            val curMinZ = mapMinZ
            val curBaseY = mapBaseY
            var stamped = 0

            for (entity in level.entitiesForRendering()) {
                if (stamped >= MAX_STAMPED_ENTITIES) break
                if (entity !is LivingEntity) continue
                if (isFirstPerson && entity === localPlayer) continue
                val dx = entity.x - camX
                val dz = entity.z - camZ
                if (dx * dx + dz * dz > 38.0 * 38.0) continue

                val bb = entity.boundingBox
                val hEnc = (((bb.maxY - curBaseY) * 2.0).roundToInt()).coerceIn(1, 255)
                val x0 = Mth.clamp(floor(bb.minX).toInt() - curMinX, 0, VOXEL_MAP_SIZE - 1)
                val x1 = Mth.clamp(floor(bb.maxX).toInt() - curMinX, 0, VOXEL_MAP_SIZE - 1)
                val z0 = Mth.clamp(floor(bb.minZ).toInt() - curMinZ, 0, VOXEL_MAP_SIZE - 1)
                val z1 = Mth.clamp(floor(bb.maxZ).toInt() - curMinZ, 0, VOXEL_MAP_SIZE - 1)

                // Soft neutral fallback tone if entity rises above top of screen
                val fallbackPacked = (0x88 shl 24) or (0x84 shl 16) or (0x8A shl 8) or hEnc
                var touched = false
                for (ez in z0..z1) {
                    val row = ez * VOXEL_MAP_SIZE
                    for (ex in x0..x1) {
                        val cell = row + ex
                        val baseH = baseVoxelPixels[cell] and 0xFF
                        if (hEnc > baseH && dirtyEntityCount < dirtyEntityIndices.size) {
                            pixels.setPixelABGR(ex, ez, fallbackPacked)
                            dirtyEntityIndices[dirtyEntityCount++] = cell
                            touched = true
                            needUpload = true
                        }
                    }
                }
                if (touched) stamped++
            }
        } else if (!stampEntities && dirtyEntityCount > 0) {
            for (i in 0 until dirtyEntityCount) {
                val cell = dirtyEntityIndices[i]
                pixels.setPixelABGR(cell and (VOXEL_MAP_SIZE - 1), cell ushr 7, baseVoxelPixels[cell])
            }
            dirtyEntityCount = 0
            needUpload = true
        }

        if (needUpload) {
            tex.upload()
        }
    }

    @Suppress("LongParameterList")
    private fun sampleColumnPacked(
        level: ClientLevel,
        chunk: LevelChunk,
        wx: Int,
        wz: Int,
        minY: Int,
        maxY: Int,
        baseY: Int,
        camBlockY: Int,
        underCeiling: Boolean,
    ): Int {
        var topY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz)
        if (topY < minY || topY >= maxY) return 0

        // When inside a roofed room, cave, Nether, or under a bridge, skip overhead ceiling layers
        // if eye height in this column is open air so reflections travel cleanly to actual walls/pillars.
        if (underCeiling && topY > camBlockY + 1) {
            mutablePos.set(wx, camBlockY, wz)
            val eyeState = chunk.getBlockState(mutablePos)
            if (eyeState.isAir || (!eyeState.isSolidRender() && eyeState.getCollisionShape(level, mutablePos).isEmpty)) {
                val floorBot = max(minY, camBlockY - 12)
                var foundY = minY - 1
                for (wy in camBlockY - 1 downTo floorBot) {
                    mutablePos.set(wx, wy, wz)
                    val st = chunk.getBlockState(mutablePos)
                    if (!st.isAir && (!st.fluidState.isEmpty || !st.getCollisionShape(level, mutablePos).isEmpty)) {
                        foundY = wy
                        break
                    }
                }
                if (foundY < minY) return 0
                topY = foundY
            }
        }

        mutablePos.set(wx, topY, wz)
        val state = chunk.getBlockState(mutablePos)
        if (state.isAir) return 0

        val fluid = state.fluidState
        val surfaceTop = if (!fluid.isEmpty) {
            topY + fluid.getOwnHeight().toDouble()
        } else {
            // Skip non-full partial blocks (fences, panes, signs, grass, stairs, thin plates)
            // so the voxel heightmap never stamps phantom vertical wall columns.
            val colShape = state.getCollisionShape(level, mutablePos)
            if (colShape.isEmpty || !isReflectableGround(level, mutablePos, state, colShape)) return 0
            topY + colShape.max(Direction.Axis.Y)
        }

        val hEnc = ((surfaceTop - baseY) * 2.0).roundToInt().coerceIn(1, 255)
        val rgb = state.getMapColor(level, mutablePos).col
        var mr = (rgb ushr 16) and 0xFF
        var mg = (rgb ushr 8) and 0xFF
        var mb = rgb and 0xFF
        // Prevent MapColor.NONE (0x000000) or near-black blocks from painting dark patches
        // around the player on off-screen fallback; also keep alpha byte >= 1 so GL4ES/Vulkan
        // drivers never zero-out RGB when sampling RGBA8.
        if (mr + mg + mb < 96) {
            mr = max(mr, 0x6E)
            mg = max(mg, 0x76)
            mb = max(mb, 0x82)
        } else if (mb == 0) {
            mb = 1
        }
        // Little-endian ABGR -> RGBA8 bytes: R = hEnc, G = mr, B = mg, A = mb
        return (mb shl 24) or (mg shl 16) or (mr shl 8) or hEnc
    }

    // -------------------------------------------------------------------------
    // Resource helpers
    // -------------------------------------------------------------------------

    private fun ensureGridCapacity(span: Int) {
        if (gridSpan == span) return
        gridSpan = span
        val total = span * span
        gridKey = IntArray(total)
        gridTopY = FloatArray(total)
        gridKind = ByteArray(total)
        gridVisited = BooleanArray(total)
    }

    private fun ensureByteBuilder(): ByteBufferBuilder {
        var b = byteBuilder
        if (b == null) {
            b = ByteBufferBuilder(INITIAL_BUILDER_BYTES)
            byteBuilder = b
        }
        return b
    }

    private fun ensureRing(): MappableRingBuffer {
        var ring = uniformRing
        if (ring == null) {
            ring = ClientUniformDefine.RAIN_REFLECTION.createRingBuffer(Supplier { "$LABEL UBO" })
            uniformRing = ring
        }
        return ring
    }

    private fun ensureVoxelTexture(): DynamicTexture {
        var tex = voxelTexture
        if (tex == null) {
            tex = DynamicTexture(Supplier { "$LABEL VoxelMap" }, VOXEL_MAP_SIZE, VOXEL_MAP_SIZE, true)
            voxelTexture = tex
            mapDirty = true
        }
        return tex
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
                    val cls = Class.forName(className, false, RainReflectionRenderer::class.java.classLoader)
                    irisGetInstance = cls.getMethod("getInstance")
                    irisIsInUse = cls.getMethod("isShaderPackInUse")
                    break
                } catch (_: Throwable) {
                    // Fail open if Iris is not installed or uses a different API version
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
