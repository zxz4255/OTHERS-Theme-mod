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

package net.ccbluex.liquidbounce.features.module.modules.render.hazefilter

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.core.BlockPos
import net.minecraft.world.level.LightLayer
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Post-processing renderer for [ModuleHazeFilter] — 100% faithful port of NeoRaven's
 * `HazeRenderer.java` (`feat/haze-filter-v2` / commit `98ac3601`).
 *
 * Pipeline (executes immediately after [net.ccbluex.liquidbounce.features.module.modules.render.environmentfog.EnvironmentFogRenderer],
 * before first-person viewmodel & GUI):
 * 1. Snapshot sharp scene color & depth from `mainTarget` (zero read/write feedback hazard on OpenGL & Vulkan).
 * 2. Downsample `scene -> halfDown` (`max(1, w/2) x max(1, h/2)`) via exact Dual-Kawase 5-tap (`OFFSET = 2.0`).
 * 3. Downsample `halfDown -> quarter` (`max(1, hw/2) x max(1, hh/2)`) via exact Dual-Kawase 5-tap (`OFFSET = 2.0`).
 * 4. Upsample `quarter -> halfUp` (`hw x hh`) via exact Dual-Kawase 8-tap tent (`OFFSET = 2.0`).
 * 5. Composite `scene + halfUp + depth -> mainTarget` (opaque, no blend) using `haze_composite.fsh` (`onyx_haze.fsh`).
 */
object HazeFilterRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} HazeFilter"
    private const val KAWASE_OFFSET = 2.0f

    // Exact NeoRaven bounded BFS constants
    private const val SCAN_INTERVAL_MS = 120L
    private const val SCAN_RADIUS = 10
    private const val SCAN_WIDTH = SCAN_RADIUS * 2 + 1 // 21 (fits in 5 bits)
    private const val SCAN_UP = 7
    private const val SCAN_DOWN = 4
    private const val SCAN_HEIGHT = SCAN_DOWN + SCAN_UP + 1 // 12 (fits in 4 bits)
    private const val SCAN_NODES = 4500
    private const val ENCODE_SPACE = 1 shl 14 // 16384; max encoded = (20<<9)|(11<<5)|20 = 10612

    // Retry cooldown after any transient resize/GPU failure
    private const val RETRY_COOLDOWN_MS = 2000L

    private val DIR_X = intArrayOf(1, -1, 0, 0, 0, 0)
    private val DIR_Y = intArrayOf(0, 0, 1, -1, 0, 0)
    private val DIR_Z = intArrayOf(0, 0, 0, 0, 1, -1)

    private val sceneCopyTarget = LazyRenderTargetHolder("$LABEL SceneCopy", useDepth = false)
    private val depthCopyTarget = LazyRenderTargetHolder("$LABEL DepthCopy", useDepth = true)
    private val halfDownTarget = LazyRenderTargetHolder("$LABEL HalfDown", useDepth = false)
    private val quarterTarget = LazyRenderTargetHolder("$LABEL Quarter", useDepth = false)
    private val halfUpTarget = LazyRenderTargetHolder("$LABEL HalfUp", useDepth = false)

    // Dedicated triple-buffered UBO rings so no uniform slice is overwritten mid-frame
    private var downHalfRing: MappableRingBuffer? = null
    private var downQuarterRing: MappableRingBuffer? = null
    private var upHalfRing: MappableRingBuffer? = null
    private var compositeRing: MappableRingBuffer? = null

    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }
    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }

    // Reusable zero-allocation BFS buffers
    private val bfsQueue = IntArray(SCAN_NODES)
    private val bfsVisitedStamp = IntArray(ENCODE_SPACE)
    private var bfsStamp = 0
    private val cursor = BlockPos.MutableBlockPos()

    // Exact NeoRaven eye-adaptation & environment openness state
    private var previousNs = 0L
    private var lastScanMs = 0L
    private var scan = 1.0f
    private var env = 1.0f
    private var adapted = 1.0f
    private var flash = 0.0f

    private var nextRetryMs = 0L
    private var loggedError = false

    private fun ensureRings() {
        if (downHalfRing == null) {
            downHalfRing = ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(
                Supplier { "$LABEL DownHalf UBO" }
            )
        }
        if (downQuarterRing == null) {
            downQuarterRing = ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(
                Supplier { "$LABEL DownQuarter UBO" }
            )
        }
        if (upHalfRing == null) {
            upHalfRing = ClientUniformDefine.ENVIRONMENT_FOG_BLUR.createRingBuffer(
                Supplier { "$LABEL UpHalf UBO" }
            )
        }
        if (compositeRing == null) {
            compositeRing = ClientUniformDefine.HAZE_FILTER.createRingBuffer(
                Supplier { "$LABEL Composite UBO" }
            )
        }
    }

    @JvmStatic
    fun reset() {
        previousNs = 0L
        lastScanMs = 0L
        scan = 1.0f
        env = 1.0f
        adapted = 1.0f
        flash = 0.0f
        nextRetryMs = 0L
        loggedError = false
    }

    @JvmStatic
    fun dispose() {
        reset()
        sceneCopyTarget.close()
        depthCopyTarget.close()
        halfDownTarget.close()
        quarterTarget.close()
        halfUpTarget.close()
    }

    @JvmStatic
    fun closeResources() {
        dispose()
        downHalfRing?.close()
        downHalfRing = null
        downQuarterRing?.close()
        downQuarterRing = null
        upHalfRing?.close()
        upHalfRing = null
        compositeRing?.close()
        compositeRing = null
    }

    @JvmStatic
    fun render(cameraState: CameraRenderState, mainTarget: RenderTarget) {
        if (!ModuleHazeFilter.running) {
            return
        }
        val intensity = ModuleHazeFilter.intensity
        if (intensity <= 0.0f) {
            return
        }
        val level = mc.level ?: return
        val player = mc.player ?: return

        val nowMs = System.currentTimeMillis()
        if (nowMs < nextRetryMs) {
            return
        }

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW <= 0 || fullH <= 0 || mainTarget.colorTextureView == null || !mainTarget.hasDepth()) {
            return
        }

        try {
            updateEnvironment(level, player, nowMs)

            ensureRings()
            val dhRing = downHalfRing ?: return
            val dqRing = downQuarterRing ?: return
            val uhRing = upHalfRing ?: return
            val compRing = compositeRing ?: return

            // Copy sharp scene color & depth safely before reading them while writing back to mainTarget
            val sceneCopy = sceneCopyTarget.initAndGet(fullW, fullH)
            sceneCopy.copyColorFrom(mainTarget)
            val sceneView = sceneCopy.colorTextureView ?: return

            val depthCopy = depthCopyTarget.initAndGet(fullW, fullH)
            depthCopy.copyDepthFrom(mainTarget)
            val depthView = depthCopy.depthTextureView ?: return

            val hw = max(1, fullW / 2)
            val hh = max(1, fullH / 2)
            val qw = max(1, hw / 2)
            val qh = max(1, hh / 2)

            // Pass 1: Dual-Kawase downsample (scene -> halfDown)
            val halfDown = halfDownTarget.initAndGet(hw, hh)
            dhRing.rotate()
            val dhSlice = dhRing.currentBuffer().slice()
            dhSlice.writeStd140 {
                putVec4(fullW.toFloat(), fullH.toFloat(), KAWASE_OFFSET, 0.0f)
            }
            halfDown.createRenderPass({ "$LABEL Down Half" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Down)
                pass.setUniform("Sampler0", sceneView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, dhSlice)
                pass.draw(3, 1, 0, 0)
            }
            val halfDownView = halfDown.colorTextureView ?: return

            // Pass 2: Dual-Kawase downsample (halfDown -> quarter)
            val quarter = quarterTarget.initAndGet(qw, qh)
            dqRing.rotate()
            val dqSlice = dqRing.currentBuffer().slice()
            dqSlice.writeStd140 {
                putVec4(hw.toFloat(), hh.toFloat(), KAWASE_OFFSET, 0.0f)
            }
            quarter.createRenderPass({ "$LABEL Down Quarter" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Down)
                pass.setUniform("Sampler0", halfDownView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, dqSlice)
                pass.draw(3, 1, 0, 0)
            }
            val quarterView = quarter.colorTextureView ?: return

            // Pass 3: Dual-Kawase 8-tap tent upsample (quarter -> halfUp)
            val halfUp = halfUpTarget.initAndGet(hw, hh)
            uhRing.rotate()
            val uhSlice = uhRing.currentBuffer().slice()
            uhSlice.writeStd140 {
                putVec4(qw.toFloat(), qh.toFloat(), KAWASE_OFFSET, 0.0f)
            }
            halfUp.createRenderPass({ "$LABEL Up Half" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.EnvironmentFog.Up)
                pass.setUniform("Sampler0", quarterView, linearSampler)
                pass.setUniform(ClientUniformDefine.ENVIRONMENT_FOG_BLUR.uboName, uhSlice)
                pass.draw(3, 1, 0, 0)
            }
            val blurView = halfUp.colorTextureView ?: return

            // Depth linearization constants covering MC 26.3 Vulkan (Rev-Z [0,1]), OpenGL (Rev-Z [-1,1]),
            // GL4ES (Std-Z [-1,1]), and infinite Reversed-Z [0,1].
            val projMat = cameraState.projectionMatrix
            val proj22 = projMat.m22()
            val proj32 = projMat.m32()
            val zeroToOne = abs(proj22) < 0.25f
            val clipZScale = if (zeroToOne) 1.0f else 2.0f
            val clipZBias = if (zeroToOne) 0.0f else -1.0f
            val reversedZ = if (proj32 > 0.0f) 1.0f else 0.0f

            val chunks = mc.options.effectiveRenderDistance.takeIf { it > 0 }
                ?: mc.options.renderDistance().get()
            val range = max(32.0f, chunks * 16.0f * 0.8f)

            val adaptive = if (ModuleHazeFilter.terrainAdaptive) 1.0f else 0.0f
            val dispersion = ModuleHazeFilter.dispersion
            val overexposure = ModuleHazeFilter.overexposure
            val softness = ModuleHazeFilter.softness
            val exitFlash = ModuleHazeFilter.exitFlash

            compRing.rotate()
            val compSlice = compRing.currentBuffer().slice()
            compSlice.writeStd140 {
                putVec4(intensity, dispersion, overexposure, softness)
                putVec4(adaptive, env, range, flash)
                putVec4(exitFlash, clipZScale, clipZBias, reversedZ)
                putVec4(proj22, proj32, 0.0f, 0.0f)
            }

            // Pass 4: Exact onyx_haze.fsh composite directly onto mainTarget (blend disabled)
            mainTarget.createRenderPass({ "$LABEL Composite" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.HazeFilter.Composite)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("BlurSampler", blurView, linearSampler)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform(ClientUniformDefine.HAZE_FILTER.uboName, compSlice)
                pass.draw(3, 1, 0, 0)
            }

            loggedError = false
        } catch (t: Throwable) {
            nextRetryMs = nowMs + RETRY_COOLDOWN_MS
            if (!loggedError) {
                loggedError = true
                logger.error("HazeFilter render failed; pausing for ${RETRY_COOLDOWN_MS}ms", t)
            }
        }
    }

    private fun updateEnvironment(level: ClientLevel, player: LocalPlayer, nowMs: Long) {
        val nowNs = System.nanoTime()
        val dt = if (previousNs == 0L) {
            1.0 / 60.0
        } else {
            min(0.25, max(0.0, (nowNs - previousNs) * 1.0e-9))
        }
        previousNs = nowNs

        if (nowMs - lastScanMs >= SCAN_INTERVAL_MS || lastScanMs == 0L) {
            lastScanMs = nowMs
            scan = flood(level, player)
        }

        val ox = floor(player.x).toInt()
        val oy = floor(player.eyeY).toInt()
        val oz = floor(player.z).toInt()
        val eyeSkyRaw = when {
            oy > level.maxY -> if (level.dimensionType().hasSkyLight()) 15 else 0
            oy < level.minY -> 0
            else -> {
                cursor.set(ox, oy, oz)
                level.getBrightness(LightLayer.SKY, cursor)
            }
        }
        val eyeSky = eyeSkyRaw / 15.0f

        val target = (scan * 0.75f + eyeSky * 0.25f).coerceIn(0.0f, 1.0f)
        env = (env + (target - env) * (1.0 - exp(-dt / 0.25)).toFloat()).coerceIn(0.0f, 1.0f)

        val tau = if (env > adapted) 1.15 else 2.6
        adapted += (env - adapted) * (1.0 - exp(-dt / tau)).toFloat()
        flash = ((env - adapted) * 1.7f).coerceIn(0.0f, 1.0f)
    }

    private fun flood(level: ClientLevel, player: LocalPlayer): Float {
        val ox = floor(player.x).toInt()
        val oy = floor(player.eyeY).toInt()
        val oz = floor(player.z).toInt()
        val minY = level.minY
        val maxY = level.maxY
        val hasSky = level.dimensionType().hasSkyLight()

        var startDy = Int.MIN_VALUE
        for (dy in 0 downTo -3) {
            if (skyAt(level, ox, oy + dy, oz, minY, maxY, hasSky) >= 0) {
                startDy = dy
                break
            }
        }
        if (startDy == Int.MIN_VALUE) {
            return 0.0f
        }

        val stamp = nextVisitStamp()
        val startYi = startDy + SCAN_DOWN
        val startNode = encode(SCAN_RADIUS, startYi, SCAN_RADIUS)

        var head = 0
        var tail = 0
        bfsVisitedStamp[startNode] = stamp
        bfsQueue[tail++] = startNode

        var weighted = 0.0
        var weights = 0.0

        while (head < tail) {
            val node = bfsQueue[head++]
            val xi = node ushr 9
            val yi = (node ushr 5) and 0xF
            val zi = node and 0x1F

            val wx = ox + xi - SCAN_RADIUS
            val wy = oy + yi - SCAN_DOWN
            val wz = oz + zi - SCAN_RADIUS

            val sky = skyAt(level, wx, wy, wz, minY, maxY, hasSky)
            if (sky < 0) {
                continue
            }

            val dist = abs(xi - SCAN_RADIUS) + abs(yi - startYi) + abs(zi - SCAN_RADIUS)
            val weight = 1.0 / (1.0 + dist * 0.3)
            weighted += (sky / 15.0) * weight
            weights += weight

            for (d in 0 until 6) {
                val nxi = xi + DIR_X[d]
                val nyi = yi + DIR_Y[d]
                val nzi = zi + DIR_Z[d]
                if (nxi < 0 || nxi >= SCAN_WIDTH || nyi < 0 || nyi >= SCAN_HEIGHT || nzi < 0 || nzi >= SCAN_WIDTH) {
                    continue
                }
                val next = encode(nxi, nyi, nzi)
                if (bfsVisitedStamp[next] != stamp && tail < SCAN_NODES) {
                    bfsVisitedStamp[next] = stamp
                    bfsQueue[tail++] = next
                }
            }
        }

        return if (weights > 0.0) (weighted / weights).toFloat().coerceIn(0.0f, 1.0f) else 0.0f
    }

    private fun skyAt(
        level: ClientLevel,
        x: Int,
        y: Int,
        z: Int,
        minY: Int,
        maxY: Int,
        hasSky: Boolean,
    ): Int {
        if (y > maxY) {
            return if (hasSky) 15 else 0
        }
        if (y < minY) {
            return -1
        }
        cursor.set(x, y, z)
        val state = level.getBlockState(cursor)
        if (!state.isAir && !state.getCollisionShape(level, cursor).isEmpty) {
            return -1
        }
        return level.getBrightness(LightLayer.SKY, cursor)
    }

    private fun nextVisitStamp(): Int {
        if (bfsStamp == Int.MAX_VALUE) {
            bfsVisitedStamp.fill(0)
            bfsStamp = 0
        }
        return ++bfsStamp
    }

    private fun encode(xi: Int, yi: Int, zi: Int): Int = (xi shl 9) or (yi shl 5) or zi

}
