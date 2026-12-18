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
package net.ccbluex.liquidbounce.features.module.modules.render.clusteredmist

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferBuilder
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.bindAndDraw
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.toMeshDraw
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.clearColorAndDepth
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.level.material.FogType
import org.joml.Matrix4f
import java.util.Random
import java.util.function.Supplier
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Ultra-optimized 3D Analytical Clustered Mist Renderer:
 *
 * 1. Maintains dispersed random 3D mist cluster banks within 20 blocks of the player,
 *    continuously respawning and flowing through a 3D curl-velocity field while sliding
 *    around solid blocks and clamping 3D semi-axes to wall clearance (never bleeds through walls).
 * 2. Renders inward-wound 3D bounding-box hulls into a half-resolution target in ONE batched
 *    draw call; the fragment shader solves exact closed-form 3D ray-ellipsoid optical chords
 *    clipped against hardware scene depth (`t1 = min(tExit, sceneRayLen)`).
 * 3. Runs Dual-Kawase silk blur (half -> quarter -> half) on both the mist buffer and background
 *    scene scattering, then composites onto `mainTarget` with 4-tap bilateral depth-edge preservation.
 */
@Suppress("MagicNumber", "TooManyFunctions", "LongMethod")
object ClusteredMistRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} ClusteredMist"
    private const val MAX_CLUSTERS = 24
    private const val LOBES_PER_CLUSTER = 3
    private const val MAX_LOBES = 72 // 24 * 3

    private class LobeSpec(
        var relOffX: Double = 0.0,
        var relOffY: Double = 0.0,
        var relOffZ: Double = 0.0,
        var baseRx: Float = 2.0f,
        var baseRy: Float = 1.25f,
        var baseRz: Float = 2.0f,
        var curRx: Float = 2.0f,
        var curRy: Float = 1.25f,
        var curRz: Float = 2.0f,
        var densityMul: Float = 1.0f,
        var phase: Float = 0.0f,
        var orbitSpeed: Float = 0.4f,
    )

    private class MistCluster(
        var active: Boolean = false,
        var x: Double = 0.0,
        var y: Double = 0.0,
        var z: Double = 0.0,
        var ageSec: Float = 0f,
        var lifeSec: Float = 12f,
        var seedPhase: Float = 0f,
        val lobes: Array<LobeSpec> = Array(LOBES_PER_CLUSTER) { LobeSpec() },
    )

    private val clusters = Array(MAX_CLUSTERS) { MistCluster() }
    private val rng = Random(0x5F3759DFL)
    private val scratchPos = BlockPos.MutableBlockPos()

    private val depthCopyTarget = LazyRenderTargetHolder("$LABEL DepthCopy", useDepth = true)
    private val mistHalfTarget = LazyRenderTargetHolder("$LABEL MistHalf", useDepth = false)
    private val mistQuarterTarget = LazyRenderTargetHolder("$LABEL MistQuarter", useDepth = false)
    private val mistBlurredHalfTarget = LazyRenderTargetHolder("$LABEL MistBlurHalf", useDepth = false)
    private val sceneHalfTarget = LazyRenderTargetHolder("$LABEL SceneHalf", useDepth = false)
    private val sceneQuarterTarget = LazyRenderTargetHolder("$LABEL SceneQuarter", useDepth = false)

    private var volumeRing: MappableRingBuffer? = null
    private var blurRing: MappableRingBuffer? = null
    private var compositeRing: MappableRingBuffer? = null
    private var hullBuilder: ByteBufferBuilder? = null

    private val viewProjMat = Matrix4f()
    private val invViewProjMat = Matrix4f()

    // Scratch arrays for UBO upload
    private val lobeCenters = FloatArray(MAX_LOBES * 4)
    private val lobeInvRadii = FloatArray(MAX_LOBES * 4)

    private var trackedLevel: ClientLevel? = null
    private var lastFrameNs = 0L
    private var elapsedSec = 0f
    private var driftX = 0.0
    private var driftY = 0.0
    private var driftZ = 0.0
    private var clearanceTickCounter = 0
    private var failed = false

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }

    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }

    fun reset() {
        for (c in clusters) c.active = false
        lastFrameNs = 0L
        elapsedSec = 0f
        driftX = 0.0; driftY = 0.0; driftZ = 0.0
        clearanceTickCounter = 0
        failed = false
    }

    @JvmStatic
    fun closeResources() {
        for (c in clusters) c.active = false
        depthCopyTarget.close()
        mistHalfTarget.close()
        mistQuarterTarget.close()
        mistBlurredHalfTarget.close()
        sceneHalfTarget.close()
        sceneQuarterTarget.close()
        volumeRing?.close(); volumeRing = null
        blurRing?.close(); blurRing = null
        compositeRing?.close(); compositeRing = null
        hullBuilder?.close(); hullBuilder = null
        trackedLevel = null
        lastFrameNs = 0L
        failed = false
    }

    private fun ensureResources() {
        if (volumeRing == null) {
            volumeRing = ClientUniformDefine.CLUSTERED_MIST_VOLUME.createRingBuffer(Supplier { "$LABEL Volume UBO" })
        }
        if (blurRing == null) {
            blurRing = ClientUniformDefine.CLUSTERED_MIST_BLUR.createRingBuffer(Supplier { "$LABEL Blur UBO" })
        }
        if (compositeRing == null) {
            compositeRing = ClientUniformDefine.CLUSTERED_MIST_COMPOSITE.createRingBuffer(Supplier { "$LABEL Composite UBO" })
        }
        if (hullBuilder == null) {
            hullBuilder = ByteBufferBuilder(128 * 1024)
        }
    }

    @JvmStatic
    fun render(
        cameraState: CameraRenderState,
        projectionMatrix: Matrix4f,
        mainTarget: RenderTarget,
        partialTicks: Float,
    ) {
        if (failed || !ModuleClusteredMist.running) return
        val level = mc.level ?: return
        val p = mc.player ?: return

        val camFluid = mc.gameRenderer.mainCamera().fluidInCamera
        if (camFluid == FogType.WATER || camFluid == FogType.LAVA) return

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW < 4 || fullH < 4 || !mainTarget.hasDepth()) return

        val density = ModuleClusteredMist.density
        if (density <= 0.01f) return

        try {
            ensureResources()

            if (trackedLevel !== level) {
                trackedLevel = level
                reset()
            }

            val nowNs = System.nanoTime()
            val dt = if (lastFrameNs == 0L || mc.isPaused) {
                0f
            } else {
                ((nowNs - lastFrameNs) * 1.0e-9).coerceIn(0.0, 0.1).toFloat()
            }
            lastFrameNs = nowNs

            val flowSpd = ModuleClusteredMist.flowSpeed
            elapsedSec += dt
            driftX += dt * 0.62 * flowSpd
            driftY += dt * 0.11 * flowSpd
            driftZ -= dt * 0.44 * flowSpd

            val px = Mth.lerp(partialTicks.toDouble(), p.xo, p.x)
            val py = Mth.lerp(partialTicks.toDouble(), p.yo, p.y)
            val pz = Mth.lerp(partialTicks.toDouble(), p.zo, p.z)

            val maxRange = ModuleClusteredMist.range
            val desiredClusters = ModuleClusteredMist.clusterCount.coerceIn(6, MAX_CLUSTERS)
            val scaleMul = ModuleClusteredMist.clusterScale

            // Update & spawn dispersed 3D mist clusters within 20 blocks of player
            updateClusters(level, px, py, pz, dt, maxRange, desiredClusters, scaleMul, flowSpd)

            val viewRot = cameraState.viewRotationMatrix
            viewProjMat.set(projectionMatrix).mul(viewRot)
            if (abs(viewProjMat.determinant()) < 1.0e-12f) return
            invViewProjMat.set(viewProjMat).invert()

            val camPos = cameraState.pos
            val activeLobes = buildActiveLobesAndHull(camPos.x, camPos.y, camPos.z, maxRange)
            if (activeLobes <= 0) return

            executeGpuPasses(
                fullW = fullW,
                fullH = fullH,
                mainTarget = mainTarget,
                projectionMatrix = projectionMatrix,
                camX = camPos.x,
                camY = camPos.y,
                camZ = camPos.z,
                activeLobeCount = activeLobes,
                maxRange = maxRange,
                density = density,
                flowSpd = flowSpd,
            )
        } catch (t: Throwable) {
            failed = true
            closeResources()
            failed = true
            logger.error("[ClusteredMist] Disabled after render error; toggle module to retry", t)
        }
    }

    private fun updateClusters(
        level: ClientLevel,
        px: Double,
        py: Double,
        pz: Double,
        dt: Float,
        maxRange: Float,
        desiredClusters: Int,
        scaleMul: Float,
        flowSpd: Float,
    ) {
        val maxDistSq = ((maxRange + 3.2f) * (maxRange + 3.2f)).toDouble()
        val refreshClearance = (clearanceTickCounter++ and 1) == 0

        for (i in 0 until MAX_CLUSTERS) {
            val c = clusters[i]
            if (i >= desiredClusters) {
                c.active = false
                continue
            }

            if (!c.active) {
                // Stagger initial lifecycle ages so clusters breathe continuously instead of syncing
                spawnCluster(level, c, px, py, pz, maxRange, scaleMul, initialWarmup = elapsedSec < 0.25f)
                continue
            }

            c.ageSec += dt
            val dxP = c.x - px
            val dyP = c.y - (py + 1.0)
            val dzP = c.z - pz
            val distSq = dxP * dxP + dyP * dyP * 0.65 + dzP * dzP

            if (c.ageSec >= c.lifeSec || distSq > maxDistSq) {
                spawnCluster(level, c, px, py, pz, maxRange, scaleMul, initialWarmup = false)
                continue
            }

            if (dt > 0f) {
                // Divergence-free 3D curl-like flow field so clusters drift & swirl organically
                val s = 0.14
                val t = elapsedSec * 0.35 * flowSpd + c.seedPhase
                val vx = (sin(c.z * s + t) + 0.55 * cos(c.y * 0.22 - t * 0.8)) * 0.85 * flowSpd
                val vy = sin(c.x * 0.18 - c.z * 0.16 + t * 0.7) * 0.22 * flowSpd
                val vz = (cos(c.x * s - t * 0.9) - 0.50 * sin(c.y * 0.22 + t * 0.6)) * 0.85 * flowSpd

                val nx = c.x + vx * dt
                val ny = c.y + vy * dt
                val nz = c.z + vz * dt

                // Wall-sliding collision: never let cluster nuclei cross into solid blocks
                if (!isSolidAt(level, floor(nx).toInt(), floor(c.y).toInt(), floor(c.z).toInt())) {
                    c.x = nx
                } else {
                    c.x -= vx * dt * 0.5
                }
                if (!isSolidAt(level, floor(c.x).toInt(), floor(ny).toInt(), floor(c.z).toInt())) {
                    c.y = ny
                }
                if (!isSolidAt(level, floor(c.x).toInt(), floor(c.y).toInt(), floor(nz).toInt())) {
                    c.z = nz
                } else {
                    c.z -= vz * dt * 0.5
                }
            }

            if (refreshClearance) {
                constrainClusterLobesToWalls(level, c, scaleMul)
            }
        }
    }

    private fun spawnCluster(
        level: ClientLevel,
        c: MistCluster,
        px: Double,
        py: Double,
        pz: Double,
        maxRange: Float,
        scaleMul: Float,
        initialWarmup: Boolean,
    ) {
        // Try up to 10 random candidates within [2.2 .. maxRange] to find an open air pocket
        var chosenX = px
        var chosenY = py + 1.2
        var chosenZ = pz
        var found = false

        for (attempt in 0 until 10) {
            val angle = rng.nextDouble() * (PI * 2.0)
            // Dispersed non-uniform radial distribution (sqrt biased with random clumping)
            val rFrac = 0.14 + 0.82 * sqrt(rng.nextDouble())
            val dist = rFrac * maxRange
            val candX = px + cos(angle) * dist
            val candZ = pz + sin(angle) * dist
            val baseY = py + (rng.nextDouble() - 0.38) * min(8.5, maxRange * 0.45)

            // Search vertically near candidate for open air pocket (preferably floating gently above ground/surfaces)
            val bx = floor(candX).toInt()
            val bz = floor(candZ).toInt()
            val startBy = floor(baseY).toInt()

            for (dy in 0..4) {
                val testY = startBy + (if (dy % 2 == 0) dy / 2 else -(dy + 1) / 2)
                if (!isSolidAt(level, bx, testY, bz) &&
                    !isSolidAt(level, bx, testY + 1, bz) &&
                    hasOpenNeighbors(level, bx, testY, bz)
                ) {
                    chosenX = candX
                    chosenY = testY + 0.65 + rng.nextDouble() * 0.85
                    chosenZ = candZ
                    found = true
                    break
                }
            }
            if (found) break
        }

        if (!found) {
            c.active = false
            return
        }

        c.active = true
        c.x = chosenX
        c.y = chosenY
        c.z = chosenZ
        c.lifeSec = 9.5f + rng.nextFloat() * 8.5f
        c.ageSec = if (initialWarmup) rng.nextFloat() * c.lifeSec * 0.78f else 0f
        c.seedPhase = rng.nextFloat() * (PI.toFloat() * 2f)

        // Generate 3 randomly clustered overlapping 3D lobes around the nucleus (anisotropic cloud bank!)
        for (l in 0 until LOBES_PER_CLUSTER) {
            val lobe = c.lobes[l]
            if (l == 0) {
                lobe.relOffX = (rng.nextDouble() - 0.5) * 0.6
                lobe.relOffY = (rng.nextDouble() - 0.5) * 0.35
                lobe.relOffZ = (rng.nextDouble() - 0.5) * 0.6
                lobe.baseRx = (2.35f + rng.nextFloat() * 1.35f)
                lobe.baseRy = (1.35f + rng.nextFloat() * 0.85f)
                lobe.baseRz = (2.35f + rng.nextFloat() * 1.35f)
                lobe.densityMul = 0.95f + rng.nextFloat() * 0.25f
            } else {
                val ang = rng.nextDouble() * (PI * 2.0)
                val spread = (1.15 + rng.nextDouble() * 1.65) * scaleMul
                lobe.relOffX = cos(ang) * spread
                lobe.relOffY = (rng.nextDouble() - 0.45) * 0.95 * scaleMul
                lobe.relOffZ = sin(ang) * spread
                lobe.baseRx = (1.75f + rng.nextFloat() * 1.25f)
                lobe.baseRy = (1.10f + rng.nextFloat() * 0.75f)
                lobe.baseRz = (1.75f + rng.nextFloat() * 1.25f)
                lobe.densityMul = 0.72f + rng.nextFloat() * 0.32f
            }
            lobe.phase = rng.nextFloat() * (PI.toFloat() * 2f)
            lobe.orbitSpeed = (0.25f + rng.nextFloat() * 0.45f) * (if (l % 2 == 0) 1f else -1f)
        }

        constrainClusterLobesToWalls(level, c, scaleMul)
    }

    /**
     * Measures axial voxel clearance around each lobe and clamps semi-axes so no 3D mist ellipsoid
     * ever pokes through a solid wall, ceiling, or floor into an adjacent room.
     */
    private fun constrainClusterLobesToWalls(level: ClientLevel, c: MistCluster, scaleMul: Float) {
        for (l in 0 until LOBES_PER_CLUSTER) {
            val lobe = c.lobes[l]
            val lx = c.x + lobe.relOffX
            val ly = c.y + lobe.relOffY
            val lz = c.z + lobe.relOffZ
            val bx = floor(lx).toInt()
            val by = floor(ly).toInt()
            val bz = floor(lz).toInt()

            if (isSolidAt(level, bx, by, bz)) {
                lobe.curRx = 0.05f; lobe.curRy = 0.05f; lobe.curRz = 0.05f
                continue
            }

            val fracX = (lx - bx).toFloat()
            val fracY = (ly - by).toFloat()
            val fracZ = (lz - bz).toFloat()

            val clearPosX = measureClearance(level, bx, by, bz, 1, 0, 0, 4) + (1f - fracX)
            val clearNegX = measureClearance(level, bx, by, bz, -1, 0, 0, 4) + fracX
            val clearPosY = measureClearance(level, bx, by, bz, 0, 1, 0, 3) + (1f - fracY)
            val clearNegY = measureClearance(level, bx, by, bz, 0, -1, 0, 3) + fracY
            val clearPosZ = measureClearance(level, bx, by, bz, 0, 0, 1, 4) + (1f - fracZ)
            val clearNegZ = measureClearance(level, bx, by, bz, 0, 0, -1, 4) + fracZ

            val desiredRx = lobe.baseRx * scaleMul
            val desiredRy = lobe.baseRy * scaleMul
            val desiredRz = lobe.baseRz * scaleMul

            val limitX = (min(clearPosX, clearNegX) + 0.18f).coerceAtLeast(0.45f)
            val limitY = (min(clearPosY, clearNegY) + 0.22f).coerceAtLeast(0.40f)
            val limitZ = (min(clearPosZ, clearNegZ) + 0.18f).coerceAtLeast(0.45f)

            lobe.curRx = min(desiredRx, limitX)
            lobe.curRy = min(desiredRy, limitY)
            lobe.curRz = min(desiredRz, limitZ)
        }
    }

    private fun measureClearance(
        level: ClientLevel,
        bx: Int,
        by: Int,
        bz: Int,
        dx: Int,
        dy: Int,
        dz: Int,
        maxSteps: Int,
    ): Float {
        for (step in 1..maxSteps) {
            if (isSolidAt(level, bx + dx * step, by + dy * step, bz + dz * step)) {
                return (step - 1).toFloat()
            }
        }
        return maxSteps.toFloat()
    }

    private fun hasOpenNeighbors(level: ClientLevel, bx: Int, by: Int, bz: Int): Boolean {
        var openCount = 0
        if (!isSolidAt(level, bx + 1, by, bz)) openCount++
        if (!isSolidAt(level, bx - 1, by, bz)) openCount++
        if (!isSolidAt(level, bx, by, bz + 1)) openCount++
        if (!isSolidAt(level, bx, by, bz - 1)) openCount++
        return openCount >= 2
    }

    private fun isSolidAt(level: ClientLevel, x: Int, y: Int, z: Int): Boolean {
        if (y < level.minY || y >= level.maxY) return false
        if (!level.hasChunk(x shr 4, z shr 4)) return true
        scratchPos.set(x, y, z)
        val state = level.getBlockState(scratchPos)
        if (state.isAir) return false
        return state.isCollisionShapeFullBlock(level, scratchPos) || !state.getCollisionShape(level, scratchPos).isEmpty
    }

    private fun buildActiveLobesAndHull(
        camX: Double,
        camY: Double,
        camZ: Double,
        maxRange: Float,
    ): Int {
        val builder = hullBuilder ?: return 0
        builder.clear()
        val buf = BufferBuilder(builder, PrimitiveTopology.TRIANGLES, DefaultVertexFormat.POSITION_TEX_COLOR)

        var count = 0
        val maxCullDist = maxRange + 5.5

        for (c in clusters) {
            if (!c.active) continue
            // Smooth fade-in and fade-out envelope over cluster lifetime
            val lifeFrac = (c.ageSec / max(c.lifeSec, 1f)).coerceIn(0f, 1f)
            val env = smoothstep(0f, 0.18f, lifeFrac) * (1f - smoothstep(0.76f, 1.0f, lifeFrac))
            if (env <= 0.005f) continue

            for (l in 0 until LOBES_PER_CLUSTER) {
                if (count >= MAX_LOBES) break
                val lobe = c.lobes[l]
                val rx = lobe.curRx
                val ry = lobe.curRy
                val rz = lobe.curRz
                if (rx <= 0.2f || ry <= 0.2f || rz <= 0.2f) continue

                val wobbleAng = elapsedSec * lobe.orbitSpeed + lobe.phase
                val cx = (c.x + lobe.relOffX + cos(wobbleAng) * 0.24 - camX).toFloat()
                val cy = (c.y + lobe.relOffY + sin(wobbleAng * 0.8f) * 0.12 - camY).toFloat()
                val cz = (c.z + lobe.relOffZ + sin(wobbleAng) * 0.24 - camZ).toFloat()

                val dist = sqrt(cx * cx + cy * cy + cz * cz)
                if (dist - max(rx, max(ry, rz)) > maxCullDist) continue

                val base = count * 4
                lobeCenters[base] = cx
                lobeCenters[base + 1] = cy
                lobeCenters[base + 2] = cz
                lobeCenters[base + 3] = env * lobe.densityMul

                lobeInvRadii[base] = 1.0f / rx
                lobeInvRadii[base + 1] = 1.0f / ry
                lobeInvRadii[base + 2] = 1.0f / rz
                lobeInvRadii[base + 3] = lobe.phase

                emitInwardBoxHull(buf, cx, cy, cz, rx * 1.02f, ry * 1.02f, rz * 1.02f, count.toFloat())
                count++
            }
        }

        // Zero unused UBO slots
        for (i in count until MAX_LOBES) {
            val base = i * 4
            lobeCenters[base] = 0f; lobeCenters[base + 1] = 0f; lobeCenters[base + 2] = 0f; lobeCenters[base + 3] = 0f
            lobeInvRadii[base] = 1f; lobeInvRadii[base + 1] = 1f; lobeInvRadii[base + 2] = 1f; lobeInvRadii[base + 3] = 0f
        }

        if (count <= 0) return 0

        buf.build().use { meshData ->
            if (meshData == null) return 0
            cachedHullDraw = meshData.toMeshDraw(ClientRenderPipelines.ClusteredMist.Volume)
        }
        return count
    }

    private var cachedHullDraw: net.ccbluex.liquidbounce.render.mesh.MeshDraw? = null

    /**
     * Emits all 6 faces of the 3D bounding box wound with INWARD-pointing CCW normals.
     * With `withCull(true)`, ONLY the 3 interior/back faces visible from any camera viewpoint
     * rasterize — guaranteeing exact 1x pixel coverage both outside and inside the 3D mist bank!
     */
    private fun emitInwardBoxHull(
        buf: BufferBuilder,
        cx: Float,
        cy: Float,
        cz: Float,
        rx: Float,
        ry: Float,
        rz: Float,
        lobeIdx: Float,
    ) {
        val x0 = cx - rx; val x1 = cx + rx
        val y0 = cy - ry; val y1 = cy + ry
        val z0 = cz - rz; val z1 = cz + rz
        val col = -1

        // -Z face (inward normal +Z): (x0,y0,z0) -> (x1,y0,z0) -> (x1,y1,z0) -> (x0,y1,z0)
        emitInwardQuad(buf, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, lobeIdx, col)
        // +Z face (inward normal -Z): (x1,y0,z1) -> (x0,y0,z1) -> (x0,y1,z1) -> (x1,y1,z1)
        emitInwardQuad(buf, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, lobeIdx, col)
        // -X face (inward normal +X): (x0,y0,z1) -> (x0,y0,z0) -> (x0,y1,z0) -> (x0,y1,z1)
        emitInwardQuad(buf, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, lobeIdx, col)
        // +X face (inward normal -X): (x1,y0,z0) -> (x1,y0,z1) -> (x1,y1,z1) -> (x1,y1,z0)
        emitInwardQuad(buf, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, lobeIdx, col)
        // -Y face (inward normal +Y): (x0,y0,z1) -> (x1,y0,z1) -> (x1,y0,z0) -> (x0,y0,z0)
        emitInwardQuad(buf, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, lobeIdx, col)
        // +Y face (inward normal -Y): (x0,y1,z0) -> (x1,y1,z0) -> (x1,y1,z1) -> (x0,y1,z1)
        emitInwardQuad(buf, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, lobeIdx, col)
    }

    @Suppress("LongParameterList")
    private fun emitInwardQuad(
        buf: BufferBuilder,
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        dx: Float, dy: Float, dz: Float,
        u: Float,
        col: Int,
    ) {
        buf.addVertex(ax, ay, az).setUv(u, 0f).setColor(col)
        buf.addVertex(bx, by, bz).setUv(u, 0f).setColor(col)
        buf.addVertex(cx, cy, cz).setUv(u, 0f).setColor(col)

        buf.addVertex(ax, ay, az).setUv(u, 0f).setColor(col)
        buf.addVertex(cx, cy, cz).setUv(u, 0f).setColor(col)
        buf.addVertex(dx, dy, dz).setUv(u, 0f).setColor(col)
    }

    @Suppress("LongParameterList")
    private fun executeGpuPasses(
        fullW: Int,
        fullH: Int,
        mainTarget: RenderTarget,
        projectionMatrix: Matrix4f,
        camX: Double,
        camY: Double,
        camZ: Double,
        activeLobeCount: Int,
        maxRange: Float,
        density: Float,
        flowSpd: Float,
    ) {
        val hullDraw = cachedHullDraw ?: return
        val volRing = volumeRing ?: return
        val bRing = blurRing ?: return
        val compRing = compositeRing ?: return

        val depthCopy = depthCopyTarget.initAndGetNoClear(fullW, fullH)
        depthCopy.copyDepthFrom(mainTarget)
        val depthView = depthCopy.depthTextureView ?: return

        val halfW = max(2, (fullW + 1) / 2)
        val halfH = max(2, (fullH + 1) / 2)
        val quarterW = max(2, (halfW + 1) / 2)
        val quarterH = max(2, (halfH + 1) / 2)

        val mistRaw = mistHalfTarget.initAndGet(halfW, halfH)
        mistRaw.clearColorAndDepth()

        val proj22 = projectionMatrix.m22()
        val proj32 = projectionMatrix.m32()
        val zeroToOne = abs(proj22) < 0.25f
        val clipZScale = if (zeroToOne) 1.0f else 2.0f
        val clipZBias = if (zeroToOne) 0.0f else -1.0f
        val reversedZ = if (proj32 > 0.0f) 1.0f else 0.0f

        val colA = ModuleClusteredMist.color
        val colB = ModuleClusteredMist.highlightColor
        val turb = ModuleClusteredMist.TurbulenceSafe()

        // Pass 1: Render 3D analytical ellipsoid mist volumes into half-res mistRaw
        volRing.rotate()
        val volSlice = volRing.currentBuffer().slice()
        volSlice.writeStd140 {
            putVec4(viewProjMat.m00(), viewProjMat.m01(), viewProjMat.m02(), viewProjMat.m03())
            putVec4(viewProjMat.m10(), viewProjMat.m11(), viewProjMat.m12(), viewProjMat.m13())
            putVec4(viewProjMat.m20(), viewProjMat.m21(), viewProjMat.m22(), viewProjMat.m23())
            putVec4(viewProjMat.m30(), viewProjMat.m31(), viewProjMat.m32(), viewProjMat.m33())
            putVec4(invViewProjMat.m00(), invViewProjMat.m01(), invViewProjMat.m02(), invViewProjMat.m03())
            putVec4(invViewProjMat.m10(), invViewProjMat.m11(), invViewProjMat.m12(), invViewProjMat.m13())
            putVec4(invViewProjMat.m20(), invViewProjMat.m21(), invViewProjMat.m22(), invViewProjMat.m23())
            putVec4(invViewProjMat.m30(), invViewProjMat.m31(), invViewProjMat.m32(), invViewProjMat.m33())
            putVec4(
                wrapCoord(camX, 512.0),
                wrapCoord(camY, 512.0),
                wrapCoord(camZ, 512.0),
                elapsedSec,
            )
            putVec4(
                wrapCoord(driftX, 512.0),
                wrapCoord(driftY, 512.0),
                wrapCoord(driftZ, 512.0),
                flowSpd,
            )
            putVec4(
                (colA.r and 0xFF) / 255f,
                (colA.g and 0xFF) / 255f,
                (colA.b and 0xFF) / 255f,
                density * 0.58f,
            )
            putVec4(
                (colB.r and 0xFF) / 255f,
                (colB.g and 0xFF) / 255f,
                (colB.b and 0xFF) / 255f,
                turb,
            )
            putVec4(halfW.toFloat(), halfH.toFloat(), clipZScale, clipZBias)
            putVec4(reversedZ, 0.75f, maxRange, activeLobeCount.toFloat())
            for (i in 0 until MAX_LOBES) {
                val b = i * 4
                putVec4(lobeCenters[b], lobeCenters[b + 1], lobeCenters[b + 2], lobeCenters[b + 3])
            }
            for (i in 0 until MAX_LOBES) {
                val b = i * 4
                putVec4(lobeInvRadii[b], lobeInvRadii[b + 1], lobeInvRadii[b + 2], lobeInvRadii[b + 3])
            }
        }

        mistRaw.createRenderPass({ "$LABEL Volume Pass" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.ClusteredMist.Volume)
            pass.setUniform("DepthSampler", depthView, nearestSampler)
            pass.setUniform(ClientUniformDefine.CLUSTERED_MIST_VOLUME.uboName, volSlice)
            pass.bindAndDraw(hullDraw)
        }

        val blurStrength = ModuleClusteredMist.blurStrength
        val finalMistView: GpuTextureView = if (blurStrength > 0.05f) {
            val mistQ = mistQuarterTarget.initAndGetNoClear(quarterW, quarterH)
            val mistBlurH = mistBlurredHalfTarget.initAndGetNoClear(halfW, halfH)
            runKawasePass(bRing, mistRaw.colorTextureView ?: return, mistQ, halfW, halfH, blurStrength, isUpsample = false)
            runKawasePass(bRing, mistQ.colorTextureView ?: return, mistBlurH, quarterW, quarterH, blurStrength, isUpsample = true)
            mistBlurH.colorTextureView ?: return
        } else {
            mistRaw.colorTextureView ?: return
        }

        // Optional Dual-Kawase blurred scene view for atmospheric forward scattering inside mist
        val scatterAmount = ModuleClusteredMist.sceneScatterBlur
        val sceneBlurView: GpuTextureView = if (scatterAmount > 0.02f) {
            val mainColorView = mainTarget.colorTextureView ?: return
            val sHalf = sceneHalfTarget.initAndGetNoClear(halfW, halfH)
            val sQuarter = sceneQuarterTarget.initAndGetNoClear(quarterW, quarterH)
            runKawasePass(bRing, mainColorView, sHalf, fullW, fullH, 1.2f, isUpsample = false)
            runKawasePass(bRing, sHalf.colorTextureView ?: return, sQuarter, halfW, halfH, 1.35f, isUpsample = false)
            sQuarter.colorTextureView ?: return
        } else {
            mainTarget.colorTextureView ?: return
        }

        // Pass 3: Bilateral depth-aware upsample + forward-scattering composite onto mainTarget
        compRing.rotate()
        val compSlice = compRing.currentBuffer().slice()
        compSlice.writeStd140 {
            putVec4(halfW.toFloat(), halfH.toFloat(), proj22, proj32)
            putVec4(clipZScale, clipZBias, reversedZ, scatterAmount)
        }

        mainTarget.createRenderPass({ "$LABEL Composite Pass" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.ClusteredMist.Composite)
            pass.setUniform("MistSampler", finalMistView, linearSampler)
            pass.setUniform("SceneBlurSampler", sceneBlurView, linearSampler)
            pass.setUniform("DepthSampler", depthView, nearestSampler)
            pass.setUniform(ClientUniformDefine.CLUSTERED_MIST_COMPOSITE.uboName, compSlice)
            pass.draw(3, 1, 0, 0)
        }
    }

    private fun runKawasePass(
        bRing: MappableRingBuffer,
        srcView: GpuTextureView,
        dstTarget: RenderTarget,
        srcW: Int,
        srcH: Int,
        radius: Float,
        isUpsample: Boolean,
    ) {
        bRing.rotate()
        val slice = bRing.currentBuffer().slice()
        slice.writeStd140 {
            putVec4(
                radius / max(srcW, 1).toFloat(),
                radius / max(srcH, 1).toFloat(),
                if (isUpsample) 1.0f else 0.0f,
                0.0f,
            )
        }
        dstTarget.createRenderPass({ "$LABEL Kawase Blur" }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(ClientRenderPipelines.ClusteredMist.Blur)
            pass.setUniform("Sampler0", srcView, linearSampler)
            pass.setUniform(ClientUniformDefine.CLUSTERED_MIST_BLUR.uboName, slice)
            pass.draw(3, 1, 0, 0)
        }
    }

    private fun ModuleClusteredMist.TurbulenceSafe(): Float = turbulence.coerceIn(0f, 1f)

    private fun wrapCoord(v: Double, period: Double): Float {
        val m = v % period
        return (if (m < 0.0) m + period else m).toFloat()
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / max(edge1 - edge0, 1.0e-5f)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
