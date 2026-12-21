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
package net.ccbluex.liquidbounce.features.module.modules.render.frostitemfx

import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.blaze3d.vertex.PoseStack
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.mesh.MeshDraw
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.toMeshDraw
import net.ccbluex.liquidbounce.utils.render.begin
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.world.InteractionHand
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Zero-GC-allocation 3D world-oriented vapor simulation & mesh builder for [ModuleFrostItemFX]:
 *   1. Extracts exact live 3D weapon coordinates (`hilt`, `tip`, `guardLeft`, `guardRight`) directly
 *      from [ItemStackRenderState.visitExtents] + [PoseStack] (automatically respects vanilla swings,
 *      1.7 sword-block animations, view-bobbing, custom `ModuleAnimations`, and left/right handedness).
 *   2. Generates Catmull-Rom / Hermite sub-stepped 3D swept silk-veil slash ribbons per hand so fast
 *      PvP slashes form seamless curved arches anchored in 3D space (`video3.mp4` frames #103..#120).
 *   3. Simulates 3D buoyant + divergence-free curl-advected dry-ice mist puffs & crossguard wisp tufts
 *      rising continuously off the blade & quillons even while stationary (`video3.mp4` frames #001..#030).
 */
internal object FrostVaporEngine {

    private const val MAX_EXTENT_SAMPLES = 512
    private const val MAX_RIBBON_NODES = 96
    private const val MAX_PUFFS = 280
    private const val TRANSLATIONAL_SLIP = 0.22f

    private val meshBuilderScratch = ByteBufferBuilder(0x40000)

    // Pre-allocated extent scratch arrays (zero per-frame heap allocation):
    private val extX = FloatArray(MAX_EXTENT_SAMPLES)
    private val extY = FloatArray(MAX_EXTENT_SAMPLES)
    private val extZ = FloatArray(MAX_EXTENT_SAMPLES)
    private var extCount = 0
    private val poseMatScratch = Matrix4f()
    private val vecScratch = Vector3f()

    private class HandBladeState(val handSeed: Float) {
        var submittedThisFrame = false
        var curHiltX = 0f; var curHiltY = 0f; var curHiltZ = 0f
        var curTipX = 0f;  var curTipY = 0f;  var curTipZ = 0f
        var curGuardLX = 0f; var curGuardLY = 0f; var curGuardLZ = 0f
        var curGuardRX = 0f; var curGuardRY = 0f; var curGuardRZ = 0f

        var hasPrevPose = false
        var prevHiltX = 0f; var prevHiltY = 0f; var prevHiltZ = 0f
        var prevTipX = 0f;  var prevTipY = 0f;  var prevTipZ = 0f
        var prevVelHiltX = 0f; var prevVelHiltY = 0f; var prevVelHiltZ = 0f
        var prevVelTipX = 0f;  var prevVelTipY = 0f;  var prevVelTipZ = 0f

        var smoothedSwing = 0f
        var arcU = 0f
        var emitCarryBlade = 0f
        var emitCarryGuard = 0f

        // Ordered ring buffer of active 3D ribbon cross-sections (oldest at head .. newest at tail):
        val rBaseX = FloatArray(MAX_RIBBON_NODES)
        val rBaseY = FloatArray(MAX_RIBBON_NODES)
        val rBaseZ = FloatArray(MAX_RIBBON_NODES)
        val rTipX = FloatArray(MAX_RIBBON_NODES)
        val rTipY = FloatArray(MAX_RIBBON_NODES)
        val rTipZ = FloatArray(MAX_RIBBON_NODES)
        val rVelBX = FloatArray(MAX_RIBBON_NODES)
        val rVelBY = FloatArray(MAX_RIBBON_NODES)
        val rVelBZ = FloatArray(MAX_RIBBON_NODES)
        val rVelTX = FloatArray(MAX_RIBBON_NODES)
        val rVelTY = FloatArray(MAX_RIBBON_NODES)
        val rVelTZ = FloatArray(MAX_RIBBON_NODES)
        val rAge = FloatArray(MAX_RIBBON_NODES)
        val rMaxAge = FloatArray(MAX_RIBBON_NODES)
        val rSwing = FloatArray(MAX_RIBBON_NODES)
        val rU = FloatArray(MAX_RIBBON_NODES)
        val rBreak = BooleanArray(MAX_RIBBON_NODES)
        var rHead = 0
        var rCount = 0

        fun reset() {
            submittedThisFrame = false
            hasPrevPose = false
            smoothedSwing = 0f
            arcU = 0f
            emitCarryBlade = 0f
            emitCarryGuard = 0f
            rHead = 0
            rCount = 0
        }

        fun pushRibbonSlice(
            bx: Float, by: Float, bz: Float,
            tx: Float, ty: Float, tz: Float,
            vbx: Float, vby: Float, vbz: Float,
            vtx: Float, vty: Float, vtz: Float,
            maxAge: Float, swing: Float, u: Float, chainBreak: Boolean,
        ) {
            val idx = if (rCount < MAX_RIBBON_NODES) {
                val slot = (rHead + rCount) % MAX_RIBBON_NODES
                rCount++
                slot
            } else {
                val slot = rHead
                rHead = (rHead + 1) % MAX_RIBBON_NODES
                slot
            }
            rBaseX[idx] = bx; rBaseY[idx] = by; rBaseZ[idx] = bz
            rTipX[idx] = tx;  rTipY[idx] = ty;  rTipZ[idx] = tz
            rVelBX[idx] = vbx; rVelBY[idx] = vby; rVelBZ[idx] = vbz
            rVelTX[idx] = vtx; rVelTY[idx] = vty; rVelTZ[idx] = vtz
            rAge[idx] = 0f
            rMaxAge[idx] = maxAge
            rSwing[idx] = swing
            rU[idx] = u
            rBreak[idx] = chainBreak
        }
    }

    private val hands = arrayOf(HandBladeState(0.17f), HandBladeState(0.73f))

    // Pre-allocated 3D volumetric puff SOA pool:
    private val pActive = BooleanArray(MAX_PUFFS)
    private val pX = FloatArray(MAX_PUFFS)
    private val pY = FloatArray(MAX_PUFFS)
    private val pZ = FloatArray(MAX_PUFFS)
    private val pVX = FloatArray(MAX_PUFFS)
    private val pVY = FloatArray(MAX_PUFFS)
    private val pVZ = FloatArray(MAX_PUFFS)
    private val pAge = FloatArray(MAX_PUFFS)
    private val pMaxAge = FloatArray(MAX_PUFFS)
    private val pSize0 = FloatArray(MAX_PUFFS)
    private val pSize1 = FloatArray(MAX_PUFFS)
    private val pRot = FloatArray(MAX_PUFFS)
    private val pRotVel = FloatArray(MAX_PUFFS)
    private val pSeed = FloatArray(MAX_PUFFS)
    private val pCloudMode = FloatArray(MAX_PUFFS)
    private val pAlphaGain = FloatArray(MAX_PUFFS)
    private var puffCursor = 0
    var activePuffCount = 0
        private set

    // Reusable depth-sort arrays for back-to-front puff rendering:
    private val sortIndices = IntArray(MAX_PUFFS)
    private val sortDepths = FloatArray(MAX_PUFFS)

    private var hasLastCamPos = false
    private var lastCamX = 0.0
    private var lastCamY = 0.0
    private var lastCamZ = 0.0
    private var rngState = 0x5DEECE66DL

    private fun nextFloat(): Float {
        rngState = rngState * 6364136223846793005L + 1442695040888963407L
        return ((rngState ushr 40).toInt() and 0xFFFFFF).toFloat() / 16777216f
    }

    fun beginFrame() {
        hands[0].submittedThisFrame = false
        hands[1].submittedThisFrame = false
    }

    fun hasActiveGeometry(): Boolean =
        activePuffCount > 0 || hands[0].rCount > 1 || hands[1].rCount > 1 ||
            hands[0].submittedThisFrame || hands[1].submittedThisFrame

    fun reset() {
        hands[0].reset()
        hands[1].reset()
        pActive.fill(false)
        activePuffCount = 0
        hasLastCamPos = false
        meshBuilderScratch.clear()
    }

    fun close() {
        reset()
        runCatching { meshBuilderScratch.close() }
    }

    /**
     * Extracts exact world-oriented camera-relative 3D coordinates of the weapon's hilt, tip,
     * and crossguard quillons directly from MC 26.3's [ItemStackRenderState.visitExtents].
     */
    fun recordWeaponPose(
        itemRenderState: ItemStackRenderState,
        poseStack: PoseStack,
        hand: InteractionHand,
    ) {
        val state = hands[if (hand == InteractionHand.MAIN_HAND) 0 else 1]
        poseMatScratch.set(poseStack.last().pose())

        // Hand grip pivot in world-oriented camera-relative space:
        val gripX = poseMatScratch.m30()
        val gripY = poseMatScratch.m31()
        val gripZ = poseMatScratch.m32()

        extCount = 0
        itemRenderState.visitExtents { v ->
            if (extCount < MAX_EXTENT_SAMPLES) {
                vecScratch.set(v).mulPosition(poseMatScratch)
                extX[extCount] = vecScratch.x
                extY[extCount] = vecScratch.y
                extZ[extCount] = vecScratch.z
                extCount++
            }
        }

        if (extCount >= 4) {
            // 1. Tip is the baked quad vertex maximizing squared distance from the hand grip pivot:
            var maxDist2 = -1f
            var tipX = gripX
            var tipY = gripY
            var tipZ = gripZ
            for (i in 0 until extCount) {
                val dx = extX[i] - gripX
                val dy = extY[i] - gripY
                val dz = extZ[i] - gripZ
                val d2 = dx * dx + dy * dy + dz * dz
                if (d2 > maxDist2) {
                    maxDist2 = d2
                    tipX = extX[i]
                    tipY = extY[i]
                    tipZ = extZ[i]
                }
            }

            val axisLen = sqrt(max(maxDist2, 1e-6f))
            val ux = (tipX - gripX) / axisLen
            val uy = (tipY - gripY) / axisLen
            val uz = (tipZ - gripZ) / axisLen

            // 2. Project all vertices along u_blade to find exact pommel/hilt minimum & crossguard width:
            var minS = 0f
            var maxS = axisLen
            for (i in 0 until extCount) {
                val s = (extX[i] - gripX) * ux + (extY[i] - gripY) * uy + (extZ[i] - gripZ) * uz
                if (s < minS) minS = s
                if (s > maxS) maxS = s
            }
            val span = max(maxS - minS, 0.15f)
            val hiltS = minS * 0.45f
            val hiltX = gripX + ux * hiltS
            val hiltY = gripY + uy * hiltS
            val hiltZ = gripZ + uz * hiltS

            // Orthonormal transverse vector in the crossguard plane:
            var refX = 0f; var refY = 1f; var refZX = 0f
            if (abs(uy) > 0.9f) {
                refX = 1f; refY = 0f
            }
            var perpX = uy * refZX - uz * refY
            var perpY = uz * refX - ux * refZX
            var perpZ = ux * refY - uy * refX
            val pLen = sqrt(max(perpX * perpX + perpY * perpY + perpZ * perpZ, 1e-6f))
            perpX /= pLen; perpY /= pLen; perpZ /= pLen

            // Find widest transverse vertices near the crossguard band (s near grip):
            var maxPerpDist2 = -1f
            var guardDirX = perpX; var guardDirY = perpY; var guardDirZ = perpZ
            val guardBand = span * 0.24f
            for (i in 0 until extCount) {
                val dx = extX[i] - gripX
                val dy = extY[i] - gripY
                val dz = extZ[i] - gripZ
                val s = dx * ux + dy * uy + dz * uz
                if (abs(s) <= guardBand) {
                    val rx = dx - ux * s
                    val ry = dy - uy * s
                    val rz = dz - uz * s
                    val rd2 = rx * rx + ry * ry + rz * rz
                    if (rd2 > maxPerpDist2) {
                        maxPerpDist2 = rd2
                        guardDirX = rx; guardDirY = ry; guardDirZ = rz
                    }
                }
            }
            val gHalf = if (maxPerpDist2 > 1e-4f) sqrt(maxPerpDist2) else span * 0.18f
            val gNorm = sqrt(max(guardDirX * guardDirX + guardDirY * guardDirY + guardDirZ * guardDirZ, 1e-6f))
            guardDirX = guardDirX / gNorm * gHalf
            guardDirY = guardDirY / gNorm * gHalf
            guardDirZ = guardDirZ / gNorm * gHalf

            state.curHiltX = hiltX; state.curHiltY = hiltY; state.curHiltZ = hiltZ
            state.curTipX = tipX;   state.curTipY = tipY;   state.curTipZ = tipZ
            state.curGuardLX = gripX + guardDirX
            state.curGuardLY = gripY + guardDirY
            state.curGuardLZ = gripZ + guardDirZ
            state.curGuardRX = gripX - guardDirX
            state.curGuardRY = gripY - guardDirY
            state.curGuardRZ = gripZ - guardDirZ
        } else {
            // Fallback for SpecialModelRenderer items (e.g. custom 3D trident):
            vecScratch.set(0f, -0.15f, 0f).mulPosition(poseMatScratch)
            state.curHiltX = vecScratch.x; state.curHiltY = vecScratch.y; state.curHiltZ = vecScratch.z
            vecScratch.set(0f, 0.62f, -0.15f).mulPosition(poseMatScratch)
            state.curTipX = vecScratch.x; state.curTipY = vecScratch.y; state.curTipZ = vecScratch.z
            vecScratch.set(-0.14f, 0.05f, 0f).mulPosition(poseMatScratch)
            state.curGuardLX = vecScratch.x; state.curGuardLY = vecScratch.y; state.curGuardLZ = vecScratch.z
            vecScratch.set(0.14f, 0.05f, 0f).mulPosition(poseMatScratch)
            state.curGuardRX = vecScratch.x; state.curGuardRY = vecScratch.y; state.curGuardRZ = vecScratch.z
        }

        state.submittedThisFrame = true
    }

    @JvmRecord
    data class VaporFrameMeshes(
        val ribbonMesh: MeshDraw?,
        val puffMesh: MeshDraw?,
    )

    fun stepAndBuildMeshes(
        camPos: Vec3,
        viewRotMat: Matrix4f,
        dtRaw: Float,
        timeSec: Float,
    ): VaporFrameMeshes {
        val dt = dtRaw.coerceIn(0.001f, 0.065f)
        val riseMult = ModuleFrostItemFX.vaporRiseSpeed.coerceIn(0.2f, 2.5f)
        val curlMult = ModuleFrostItemFX.vaporCurl.coerceIn(0.1f, 2.5f)

        // Compute world-space player translation delta for subtle aerodynamic wind slip:
        var slipX = 0f
        var slipY = 0f
        var slipZ = 0f
        if (hasLastCamPos) {
            val dx = (camPos.x - lastCamX).toFloat()
            val dy = (camPos.y - lastCamY).toFloat()
            val dz = (camPos.z - lastCamZ).toFloat()
            val moveDist2 = dx * dx + dy * dy + dz * dz
            if (moveDist2 > 16f) {
                // Player teleported / respawned — cleanly reset old world trails
                reset()
            } else {
                slipX = (-dx * TRANSLATIONAL_SLIP).coerceIn(-0.12f, 0.12f)
                slipY = (-dy * (TRANSLATIONAL_SLIP * 0.75f)).coerceIn(-0.10f, 0.10f)
                slipZ = (-dz * TRANSLATIONAL_SLIP).coerceIn(-0.12f, 0.12f)
            }
        }
        lastCamX = camPos.x
        lastCamY = camPos.y
        lastCamZ = camPos.z
        hasLastCamPos = true

        // Extract orthonormal camera basis in world-oriented space from JOML column-major viewRotMat:
        val camRightX = viewRotMat.m00(); val camRightY = viewRotMat.m10(); val camRightZ = viewRotMat.m20()
        val camUpX = viewRotMat.m01();    val camUpY = viewRotMat.m11();    val camUpZ = viewRotMat.m21()
        val camFwdX = -viewRotMat.m02();  val camFwdY = -viewRotMat.m12();  val camFwdZ = -viewRotMat.m22()

        // 1. Advect existing 3D ribbons & 3D puffs, then emit new slices & puffs from live weapon poses:
        for (hIdx in 0..1) {
            val h = hands[hIdx]
            stepHandRibbon(h, dt, timeSec, riseMult, curlMult, slipX, slipY, slipZ)
            if (h.submittedThisFrame) {
                emitFromHand(
                    h, dt, riseMult,
                    camRightX, camRightY, camRightZ,
                    camUpX, camUpY, camUpZ,
                )
            } else {
                h.hasPrevPose = false
            }
        }

        stepPuffs(dt, timeSec, riseMult, curlMult, slipX, slipY, slipZ)

        // 2. Build GPU MeshDraws for active 3D ribbons and depth-sorted 3D puffs:
        val ribbonMesh = if (ModuleFrostItemFX.ribbonStrength > 0.005f) buildRibbonMesh() else null
        val puffMesh = if (ModuleFrostItemFX.vaporStrength > 0.005f) {
            buildPuffMesh(camRightX, camRightY, camRightZ, camUpX, camUpY, camUpZ, camFwdX, camFwdY, camFwdZ)
        } else {
            null
        }

        return VaporFrameMeshes(ribbonMesh, puffMesh)
    }

    private fun stepHandRibbon(
        h: HandBladeState,
        dt: Float,
        timeSec: Float,
        riseMult: Float,
        curlMult: Float,
        slipX: Float, slipY: Float, slipZ: Float,
    ) {
        if (h.rCount == 0) return

        val drag = (1f - 2.6f * dt).coerceIn(0.75f, 0.999f)
        val buoyY = 0.44f * riseMult * dt

        var writeCount = 0
        val oldCount = h.rCount
        val oldHead = h.rHead

        for (i in 0 until oldCount) {
            val slot = (oldHead + i) % MAX_RIBBON_NODES
            val newAge = h.rAge[slot] + dt
            val maxA = h.rMaxAge[slot]
            if (newAge >= maxA) continue

            // 3D curl turbulence gently billows older ribbon slices into curling smoke sheets:
            val ageFrac = newAge / maxA
            val cx = curlX(h.rTipX[slot] * 3.1f, h.rTipY[slot] * 3.1f - timeSec * 0.85f, h.rTipZ[slot] * 3.1f)
            val cy = curlY(h.rTipX[slot] * 3.1f, h.rTipY[slot] * 3.1f - timeSec * 0.85f, h.rTipZ[slot] * 3.1f)
            val cz = curlZ(h.rTipX[slot] * 3.1f, h.rTipY[slot] * 3.1f - timeSec * 0.85f, h.rTipZ[slot] * 3.1f)
            val curlStep = 0.22f * curlMult * (0.35f + 0.85f * ageFrac) * dt

            h.rVelBX[slot] *= drag
            h.rVelBY[slot] = h.rVelBY[slot] * drag + buoyY * 0.72f
            h.rVelBZ[slot] *= drag

            h.rVelTX[slot] *= drag
            h.rVelTY[slot] = h.rVelTY[slot] * drag + buoyY * 1.08f
            h.rVelTZ[slot] *= drag

            h.rBaseX[slot] += slipX + h.rVelBX[slot] * dt + cx * curlStep * 0.6f
            h.rBaseY[slot] += slipY + h.rVelBY[slot] * dt + cy * curlStep * 0.6f
            h.rBaseZ[slot] += slipZ + h.rVelBZ[slot] * dt + cz * curlStep * 0.6f

            h.rTipX[slot] += slipX + h.rVelTX[slot] * dt + cx * curlStep
            h.rTipY[slot] += slipY + h.rVelTY[slot] * dt + cy * curlStep
            h.rTipZ[slot] += slipZ + h.rVelTZ[slot] * dt + cz * curlStep
            h.rAge[slot] = newAge

            val dst = (oldHead + writeCount) % MAX_RIBBON_NODES
            if (dst != slot) {
                h.rBaseX[dst] = h.rBaseX[slot]; h.rBaseY[dst] = h.rBaseY[slot]; h.rBaseZ[dst] = h.rBaseZ[slot]
                h.rTipX[dst] = h.rTipX[slot];   h.rTipY[dst] = h.rTipY[slot];   h.rTipZ[dst] = h.rTipZ[slot]
                h.rVelBX[dst] = h.rVelBX[slot]; h.rVelBY[dst] = h.rVelBY[slot]; h.rVelBZ[dst] = h.rVelBZ[slot]
                h.rVelTX[dst] = h.rVelTX[slot]; h.rVelTY[dst] = h.rVelTY[slot]; h.rVelTZ[dst] = h.rVelTZ[slot]
                h.rAge[dst] = h.rAge[slot]
                h.rMaxAge[dst] = h.rMaxAge[slot]
                h.rSwing[dst] = h.rSwing[slot]
                h.rU[dst] = h.rU[slot]
                h.rBreak[dst] = if (writeCount == 0) true else h.rBreak[slot]
            } else if (writeCount == 0) {
                h.rBreak[dst] = true
            }
            writeCount++
        }
        h.rCount = writeCount
    }

    private fun emitFromHand(
        h: HandBladeState,
        dt: Float,
        riseMult: Float,
        camRightX: Float, camRightY: Float, camRightZ: Float,
        camUpX: Float, camUpY: Float, camUpZ: Float,
    ) {
        val bx = h.curHiltX; val by = h.curHiltY; val bz = h.curHiltZ
        val tx = h.curTipX;  val ty = h.curTipY;  val tz = h.curTipZ

        // Determine outward lateral sign (right-hand weapon fans slightly up-right, left-hand fans up-left):
        val midX = (bx + tx) * 0.5f
        val midY = (by + ty) * 0.5f
        val midZ = (bz + tz) * 0.5f
        val rightProj = midX * camRightX + midY * camRightY + midZ * camRightZ
        val sideSign = if (rightProj >= 0f) 1f else -1f
        val outDriftX = camRightX * sideSign * 0.14f * riseMult + camUpX * 0.10f * riseMult
        val outDriftY = 0.36f * riseMult + camUpY * 0.14f * riseMult
        val outDriftZ = camRightZ * sideSign * 0.14f * riseMult + camUpZ * 0.10f * riseMult

        if (!h.hasPrevPose) {
            h.prevHiltX = bx; h.prevHiltY = by; h.prevHiltZ = bz
            h.prevTipX = tx;  h.prevTipY = ty;  h.prevTipZ = tz
            h.prevVelHiltX = 0f; h.prevVelHiltY = 0f; h.prevVelHiltZ = 0f
            h.prevVelTipX = 0f;  h.prevVelTipY = 0f;  h.prevVelTipZ = 0f
            h.hasPrevPose = true
            h.pushRibbonSlice(
                bx, by, bz, tx, ty, tz,
                outDriftX * 0.6f, outDriftY * 0.7f, outDriftZ * 0.6f,
                outDriftX, outDriftY * 1.15f, outDriftZ,
                maxAge = 0.52f, swing = 0.25f, u = h.arcU, chainBreak = true,
            )
        } else {
            val dTipX = tx - h.prevTipX
            val dTipY = ty - h.prevTipY
            val dTipZ = tz - h.prevTipZ
            val dBaseX = bx - h.prevHiltX
            val dBaseY = by - h.prevHiltY
            val dBaseZ = bz - h.prevHiltZ
            val tipDist = sqrt(dTipX * dTipX + dTipY * dTipY + dTipZ * dTipZ)

            // If pose jumped excessively (> 1.35m, e.g. sudden item swap), start a fresh ribbon segment:
            if (tipDist > 1.35f) {
                h.prevHiltX = bx; h.prevHiltY = by; h.prevHiltZ = bz
                h.prevTipX = tx;  h.prevTipY = ty;  h.prevTipZ = tz
                h.prevVelHiltX = 0f; h.prevVelHiltY = 0f; h.prevVelHiltZ = 0f
                h.prevVelTipX = 0f;  h.prevVelTipY = 0f;  h.prevVelTipZ = 0f
                h.pushRibbonSlice(
                    bx, by, bz, tx, ty, tz,
                    outDriftX * 0.6f, outDriftY * 0.7f, outDriftZ * 0.6f,
                    outDriftX, outDriftY * 1.15f, outDriftZ,
                    maxAge = 0.52f, swing = 0.30f, u = h.arcU, chainBreak = true,
                )
            } else {
                val tipSpeed = tipDist / dt
                val targetSwing = ((tipSpeed - 0.25f) / 3.4f).coerceIn(0f, 1f)
                h.smoothedSwing += (targetSwing - h.smoothedSwing) * min(1f, dt * 22f)
                val swing = max(targetSwing * 0.75f + h.smoothedSwing * 0.25f, 0.24f).coerceIn(0.24f, 1f)

                val curVelBX = dBaseX / dt; val curVelBY = dBaseY / dt; val curVelBZ = dBaseZ / dt
                val curVelTX = dTipX / dt;  val curVelTY = dTipY / dt;  val curVelTZ = dTipZ / dt

                // Subdivide large single-frame slashes via cubic Hermite spline (up to 12 smooth sub-slices!):
                val subSteps = ceil(tipDist / 0.022f).toInt().coerceIn(1, 12)
                for (step in 1..subSteps) {
                    val f = step.toFloat() / subSteps.toFloat()
                    val sx = hermite(h.prevHiltX, h.prevVelHiltX * dt, bx, curVelBX * dt, f)
                    val sy = hermite(h.prevHiltY, h.prevVelHiltY * dt, by, curVelBY * dt, f)
                    val sz = hermite(h.prevHiltZ, h.prevVelHiltZ * dt, bz, curVelBZ * dt, f)

                    val ex = hermite(h.prevTipX, h.prevVelTipX * dt, tx, curVelTX * dt, f)
                    val ey = hermite(h.prevTipY, h.prevVelTipY * dt, ty, curVelTY * dt, f)
                    val ez = hermite(h.prevTipZ, h.prevVelTipZ * dt, tz, curVelTZ * dt, f)

                    h.arcU += max(tipDist / subSteps * 2.6f, dt * 0.85f / subSteps)

                    // Carry subtle fraction of swing velocity so ribbon gracefully billows outward after slash:
                    val carry = 0.08f
                    val vbx = outDriftX * 0.65f + curVelBX * carry * 0.5f
                    val vby = outDriftY * 0.78f + curVelBY * carry * 0.5f
                    val vbz = outDriftZ * 0.65f + curVelBZ * carry * 0.5f
                    val vtx = outDriftX + curVelTX * carry
                    val vty = outDriftY * 1.12f + curVelTY * carry
                    val vtz = outDriftZ + curVelTZ * carry

                    val sliceLife = (0.50f - 0.06f * swing).coerceIn(0.38f, 0.56f)
                    h.pushRibbonSlice(
                        sx, sy, sz, ex, ey, ez,
                        vbx, vby, vbz, vtx, vty, vtz,
                        maxAge = sliceLife, swing = swing, u = h.arcU, chainBreak = false,
                    )

                    // During fast slashes, also shed airy smoke wisps along the sub-stepped curve!
                    if (targetSwing > 0.35f && (step % 2 == 0)) {
                        val sRand = 0.35f + 0.63f * nextFloat()
                        val px = sx + (ex - sx) * sRand
                        val py = sy + (ey - sy) * sRand
                        val pz = sz + (ez - sz) * sRand
                        spawnPuff(
                            px, py, pz,
                            vx = vtx * 1.1f + (nextFloat() - 0.5f) * 0.22f,
                            vy = vty * 0.95f + 0.18f * nextFloat(),
                            vz = vtz * 1.1f + (nextFloat() - 0.5f) * 0.22f,
                            size0 = 0.065f + 0.045f * nextFloat(),
                            size1 = 0.22f + 0.14f * nextFloat(),
                            maxAge = 0.52f + 0.32f * nextFloat(),
                            cloudMode = 0.55f + 0.40f * nextFloat(),
                            alphaGain = 0.62f * targetSwing,
                        )
                    }
                }

                h.prevHiltX = bx; h.prevHiltY = by; h.prevHiltZ = bz
                h.prevTipX = tx;  h.prevTipY = ty;  h.prevTipZ = tz
                h.prevVelHiltX = curVelBX; h.prevVelHiltY = curVelBY; h.prevVelHiltZ = curVelBZ
                h.prevVelTipX = curVelTX;  h.prevVelTipY = curVelTY;  h.prevVelTipZ = curVelTZ
            }
        }

        // Continuous stationary & moving emission of 3D billowing puffs along BOTH sides of blade + crossguard:
        val bladeRate = 165f * (1f + h.smoothedSwing * 0.55f)
        h.emitCarryBlade = min(h.emitCarryBlade + bladeRate * dt, 16f)
        while (h.emitCarryBlade >= 1f) {
            h.emitCarryBlade -= 1f
            val s = 0.02f + 0.96f * nextFloat()
            val sideSpread = (nextFloat() - 0.46f) * 0.085f
            val px = bx + (tx - bx) * s + camRightX * sideSpread + (nextFloat() - 0.5f) * 0.022f
            val py = by + (ty - by) * s + camUpY * (nextFloat() - 0.5f) * 0.032f
            val pz = bz + (tz - bz) * s + camRightZ * sideSpread + (nextFloat() - 0.5f) * 0.022f

            val isUpperCloud = nextFloat() > 0.40f
            if (isUpperCloud) {
                // Volumetric cottony dry-ice cloud rising high to top of viewport (video3.mp4 #001..#030):
                spawnPuff(
                    px, py, pz,
                    vx = outDriftX * (0.85f + 0.65f * nextFloat()) + (nextFloat() - 0.5f) * 0.16f,
                    vy = (0.44f + 0.34f * nextFloat()) * riseMult,
                    vz = outDriftZ * (0.85f + 0.65f * nextFloat()) + (nextFloat() - 0.5f) * 0.16f,
                    size0 = 0.095f + 0.052f * nextFloat(),
                    size1 = 0.33f + 0.19f * nextFloat(),
                    maxAge = 0.82f + 0.48f * nextFloat(),
                    cloudMode = 0.72f + 0.28f * nextFloat(),
                    alphaGain = 0.80f,
                )
            } else {
                // Crisp near-blade flame-tongue wisp wrapping BOTH sides of blade & crossguard:
                spawnPuff(
                    px, py, pz,
                    vx = outDriftX * 0.55f + (nextFloat() - 0.5f) * 0.13f,
                    vy = (0.26f + 0.22f * nextFloat()) * riseMult,
                    vz = outDriftZ * 0.55f + (nextFloat() - 0.5f) * 0.13f,
                    size0 = 0.058f + 0.036f * nextFloat(),
                    size1 = 0.185f + 0.095f * nextFloat(),
                    maxAge = 0.40f + 0.28f * nextFloat(),
                    cloudMode = 0.05f + 0.30f * nextFloat(),
                    alphaGain = 0.90f,
                )
            }
        }

        // Crossguard quillon tuft emission (restores the curling wisps on BOTH guard tips in Tile 2 & Tile 3!):
        h.emitCarryGuard = min(h.emitCarryGuard + 52f * dt, 6f)
        while (h.emitCarryGuard >= 1f) {
            h.emitCarryGuard -= 1f
            val gT = nextFloat()
            val gx = h.curGuardLX + (h.curGuardRX - h.curGuardLX) * gT
            val gy = h.curGuardLY + (h.curGuardRY - h.curGuardLY) * gT
            val gz = h.curGuardLZ + (h.curGuardRZ - h.curGuardLZ) * gT
            spawnPuff(
                gx, gy, gz,
                vx = outDriftX * 0.58f + (nextFloat() - 0.5f) * 0.13f,
                vy = (0.30f + 0.24f * nextFloat()) * riseMult,
                vz = outDriftZ * 0.58f + (nextFloat() - 0.5f) * 0.13f,
                size0 = 0.062f + 0.032f * nextFloat(),
                size1 = 0.205f + 0.095f * nextFloat(),
                maxAge = 0.48f + 0.30f * nextFloat(),
                cloudMode = 0.16f + 0.32f * nextFloat(),
                alphaGain = 0.86f,
            )
        }
    }

    private fun spawnPuff(
        x: Float, y: Float, z: Float,
        vx: Float, vy: Float, vz: Float,
        size0: Float, size1: Float,
        maxAge: Float, cloudMode: Float, alphaGain: Float,
    ) {
        var slot = -1
        for (attempt in 0 until MAX_PUFFS) {
            val idx = (puffCursor + attempt) % MAX_PUFFS
            if (!pActive[idx]) {
                slot = idx
                puffCursor = (idx + 1) % MAX_PUFFS
                break
            }
        }
        if (slot == -1) {
            slot = puffCursor
            puffCursor = (puffCursor + 1) % MAX_PUFFS
        } else {
            activePuffCount++
        }

        pActive[slot] = true
        pX[slot] = x; pY[slot] = y; pZ[slot] = z
        pVX[slot] = vx; pVY[slot] = vy; pVZ[slot] = vz
        pAge[slot] = 0f
        pMaxAge[slot] = maxAge
        pSize0[slot] = size0
        pSize1[slot] = size1
        pRot[slot] = nextFloat() * 6.2831855f
        pRotVel[slot] = (nextFloat() - 0.5f) * 1.65f
        pSeed[slot] = nextFloat()
        pCloudMode[slot] = cloudMode
        pAlphaGain[slot] = alphaGain
    }

    private fun stepPuffs(
        dt: Float,
        timeSec: Float,
        riseMult: Float,
        curlMult: Float,
        slipX: Float, slipY: Float, slipZ: Float,
    ) {
        if (activePuffCount == 0) return

        val drag = (1f - 1.55f * dt).coerceIn(0.80f, 0.999f)
        val buoyAccelY = 0.42f * riseMult * dt
        var alive = 0

        for (i in 0 until MAX_PUFFS) {
            if (!pActive[i]) continue
            val newAge = pAge[i] + dt
            val maxA = pMaxAge[i]
            if (newAge >= maxA) {
                pActive[i] = false
                continue
            }

            val ageFrac = newAge / maxA
            val px = pX[i]; val py = pY[i]; val pz = pZ[i]
            val cFreq = 3.4f
            val cx = curlX(px * cFreq, py * cFreq - timeSec * 0.92f, pz * cFreq)
            val cy = curlY(px * cFreq, py * cFreq - timeSec * 0.92f, pz * cFreq)
            val cz = curlZ(px * cFreq, py * cFreq - timeSec * 0.92f, pz * cFreq)
            val cAmp = 0.28f * curlMult * (0.30f + 0.85f * ageFrac)

            pVX[i] = pVX[i] * drag + cx * cAmp * dt * 2.4f
            pVY[i] = pVY[i] * drag + buoyAccelY + cy * cAmp * dt * 1.8f
            pVZ[i] = pVZ[i] * drag + cz * cAmp * dt * 2.4f

            pX[i] = px + slipX + pVX[i] * dt + cx * cAmp * dt * 0.5f
            pY[i] = py + slipY + pVY[i] * dt + cy * cAmp * dt * 0.4f
            pZ[i] = pz + slipZ + pVZ[i] * dt + cz * cAmp * dt * 0.5f
            pRot[i] += pRotVel[i] * dt
            pAge[i] = newAge
            alive++
        }
        activePuffCount = alive
    }

    private fun buildRibbonMesh(): MeshDraw? {
        val totalSegments = max(0, hands[0].rCount - 1) + max(0, hands[1].rCount - 1)
        if (totalSegments == 0) return null

        val pipeline = ClientRenderPipelines.FrostItemFX.VaporRibbon
        meshBuilderScratch.clear()
        val buf = meshBuilderScratch.begin(pipeline)
        var emittedQuads = 0

        for (hIdx in 0..1) {
            val h = hands[hIdx]
            if (h.rCount < 2) continue
            val seedByte = (h.handSeed * 255f).toInt().coerceIn(0, 255)

            for (i in 0 until h.rCount - 1) {
                val s0 = (h.rHead + i) % MAX_RIBBON_NODES
                val s1 = (h.rHead + i + 1) % MAX_RIBBON_NODES
                if (h.rBreak[s1]) continue

                val a0 = (h.rAge[s0] / h.rMaxAge[s0]).coerceIn(0f, 1f)
                val a1 = (h.rAge[s1] / h.rMaxAge[s1]).coerceIn(0f, 1f)

                val env0 = ribbonEnvelope(a0, h.rSwing[s0], i == 0)
                val env1 = ribbonEnvelope(a1, h.rSwing[s1], false)
                if (env0 <= 0.004f && env1 <= 0.004f) continue

                val r0 = (a0 * 255f).toInt().coerceIn(0, 255)
                val g0 = (h.rSwing[s0] * 255f).toInt().coerceIn(0, 255)
                val al0 = (env0 * 255f).toInt().coerceIn(0, 255)

                val r1 = (a1 * 255f).toInt().coerceIn(0, 255)
                val g1 = (h.rSwing[s1] * 255f).toInt().coerceIn(0, 255)
                val al1 = (env1 * 255f).toInt().coerceIn(0, 255)

                // Subdivide across blade span into 2 strips (s: 0 -> 0.55 -> 1.0) for smooth perspective interpolation:
                val m0x = h.rBaseX[s0] + (h.rTipX[s0] - h.rBaseX[s0]) * 0.58f
                val m0y = h.rBaseY[s0] + (h.rTipY[s0] - h.rBaseY[s0]) * 0.58f
                val m0z = h.rBaseZ[s0] + (h.rTipZ[s0] - h.rBaseZ[s0]) * 0.58f

                val m1x = h.rBaseX[s1] + (h.rTipX[s1] - h.rBaseX[s1]) * 0.58f
                val m1y = h.rBaseY[s1] + (h.rTipY[s1] - h.rBaseY[s1]) * 0.58f
                val m1z = h.rBaseZ[s1] + (h.rTipZ[s1] - h.rBaseZ[s1]) * 0.58f

                val u0 = h.rU[s0]
                val u1 = h.rU[s1]

                // Inner sheet quad (0.0 -> 0.58):
                buf.addVertex(h.rBaseX[s0], h.rBaseY[s0], h.rBaseZ[s0]).setUv(0f, u0).setColor(r0, g0, seedByte, al0)
                buf.addVertex(m0x, m0y, m0z).setUv(0.58f, u0).setColor(r0, g0, seedByte, al0)
                buf.addVertex(m1x, m1y, m1z).setUv(0.58f, u1).setColor(r1, g1, seedByte, al1)
                buf.addVertex(h.rBaseX[s1], h.rBaseY[s1], h.rBaseZ[s1]).setUv(0f, u1).setColor(r1, g1, seedByte, al1)

                // Outer tip-crest silk quad (0.58 -> 1.0):
                buf.addVertex(m0x, m0y, m0z).setUv(0.58f, u0).setColor(r0, g0, seedByte, al0)
                buf.addVertex(h.rTipX[s0], h.rTipY[s0], h.rTipZ[s0]).setUv(1f, u0).setColor(r0, g0, seedByte, al0)
                buf.addVertex(h.rTipX[s1], h.rTipY[s1], h.rTipZ[s1]).setUv(1f, u1).setColor(r1, g1, seedByte, al1)
                buf.addVertex(m1x, m1y, m1z).setUv(0.58f, u1).setColor(r1, g1, seedByte, al1)
                emittedQuads += 2
            }
        }

        if (emittedQuads == 0) {
            meshBuilderScratch.clear()
            return null
        }

        val meshData = buf.build() ?: run {
            meshBuilderScratch.clear()
            return null
        }
        return meshData.use { it.toMeshDraw(pipeline) }.also {
            meshBuilderScratch.clear()
        }
    }

    private fun buildPuffMesh(
        camRightX: Float, camRightY: Float, camRightZ: Float,
        camUpX: Float, camUpY: Float, camUpZ: Float,
        camFwdX: Float, camFwdY: Float, camFwdZ: Float,
    ): MeshDraw? {
        if (activePuffCount == 0) return null

        var count = 0
        for (i in 0 until MAX_PUFFS) {
            if (!pActive[i]) continue
            val depth = pX[i] * camFwdX + pY[i] * camFwdY + pZ[i] * camFwdZ
            if (depth < -0.25f) continue // Behind camera clip guard
            sortIndices[count] = i
            sortDepths[count] = depth
            count++
        }
        if (count == 0) return null

        // Insertion sort farthest-to-nearest (optimal & allocation-free for <= 280 elements):
        for (i in 1 until count) {
            val keyIdx = sortIndices[i]
            val keyDepth = sortDepths[i]
            var j = i - 1
            while (j >= 0 && sortDepths[j] < keyDepth) {
                sortIndices[j + 1] = sortIndices[j]
                sortDepths[j + 1] = sortDepths[j]
                j--
            }
            sortIndices[j + 1] = keyIdx
            sortDepths[j + 1] = keyDepth
        }

        val pipeline = ClientRenderPipelines.FrostItemFX.VaporPuff
        meshBuilderScratch.clear()
        val buf = meshBuilderScratch.begin(pipeline)
        var emitted = 0

        for (sIdx in 0 until count) {
            val i = sortIndices[sIdx]
            val ageFrac = (pAge[i] / pMaxAge[i]).coerceIn(0f, 1f)
            val fadeIn = smoothstep(0f, 0.12f, ageFrac)
            val fadeOut = 1f - smoothstep(0.32f, 1f, ageFrac)
            val alpha = (fadeIn * fadeOut * pAlphaGain[i]).coerceIn(0f, 1f)
            if (alpha <= 0.005f) continue

            // Smooth sub-linear growth curve as dry-ice cloud expands upward:
            val grow = 1f - (1f - ageFrac) * (1f - ageFrac)
            val radius = pSize0[i] + (pSize1[i] - pSize0[i]) * grow

            val c = cos(pRot[i]) * radius
            val s = sin(pRot[i]) * radius

            val axX = camRightX * c + camUpX * s
            val axY = camRightY * c + camUpY * s
            val axZ = camRightZ * c + camUpZ * s

            val ayX = -camRightX * s + camUpX * c
            val ayY = -camRightY * s + camUpY * c
            val ayZ = -camRightZ * s + camUpZ * c

            val cx = pX[i]; val cy = pY[i]; val cz = pZ[i]
            val rByte = (pSeed[i] * 255f).toInt().coerceIn(0, 255)
            val gByte = (pCloudMode[i] * 255f).toInt().coerceIn(0, 255)
            val bByte = (ageFrac * 255f).toInt().coerceIn(0, 255)
            val aByte = (alpha * 255f).toInt().coerceIn(0, 255)

            buf.addVertex(cx - axX - ayX, cy - axY - ayY, cz - axZ - ayZ).setUv(0f, 0f).setColor(rByte, gByte, bByte, aByte)
            buf.addVertex(cx + axX - ayX, cy + axY - ayY, cz + axZ - ayZ).setUv(1f, 0f).setColor(rByte, gByte, bByte, aByte)
            buf.addVertex(cx + axX + ayX, cy + axY + ayY, cz + axZ + ayZ).setUv(1f, 1f).setColor(rByte, gByte, bByte, aByte)
            buf.addVertex(cx - axX + ayX, cy - axY + ayY, cz - axZ + ayZ).setUv(0f, 1f).setColor(rByte, gByte, bByte, aByte)
            emitted++
        }

        if (emitted == 0) {
            meshBuilderScratch.clear()
            return null
        }

        val meshData = buf.build() ?: run {
            meshBuilderScratch.clear()
            return null
        }
        return meshData.use { it.toMeshDraw(pipeline) }.also {
            meshBuilderScratch.clear()
        }
    }

    private fun ribbonEnvelope(ageFrac: Float, swing: Float, isTailEnd: Boolean): Float {
        if (isTailEnd) return 0f
        val fadeOut = (1f - ageFrac) * (1f - smoothstep(0.45f, 1f, ageFrac))
        val swingGain = 0.34f + 0.66f * swing
        return (fadeOut * swingGain).coerceIn(0f, 1f)
    }

    private fun hermite(p0: Float, m0: Float, p1: Float, m1: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        val h00 = 2f * t3 - 3f * t2 + 1f
        val h10 = t3 - 2f * t2 + t
        val h01 = -2f * t3 + 3f * t2
        val h11 = t3 - t2
        return h00 * p0 + h10 * m0 + h01 * p1 + h11 * m1
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / max(edge1 - edge0, 1e-6f)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    // Fast analytic divergence-free 3D trigonometric-hash curl field (zero allocations, smooth eddies):
    private fun potA(x: Float, y: Float, z: Float): Float =
        sin(x * 1.7f + cos(y * 1.9f + z * 1.3f)) * 0.55f + cos(y * 2.3f - sin(z * 2.1f + x * 1.5f)) * 0.45f

    private fun potB(x: Float, y: Float, z: Float): Float =
        sin(y * 1.8f + cos(z * 1.6f - x * 1.4f)) * 0.55f + cos(z * 2.2f + sin(x * 2.0f + y * 1.6f)) * 0.45f

    private fun potC(x: Float, y: Float, z: Float): Float =
        sin(z * 1.9f + cos(x * 1.7f + y * 1.5f)) * 0.55f + cos(x * 2.1f - sin(y * 2.2f - z * 1.4f)) * 0.45f

    private fun curlX(x: Float, y: Float, z: Float): Float {
        val e = 0.12f
        val dCy = (potC(x, y + e, z) - potC(x, y - e, z)) / (2f * e)
        val dBz = (potB(x, y, z + e) - potB(x, y, z - e)) / (2f * e)
        return dCy - dBz
    }

    private fun curlY(x: Float, y: Float, z: Float): Float {
        val e = 0.12f
        val dAz = (potA(x, y, z + e) - potA(x, y, z - e)) / (2f * e)
        val dCx = (potC(x + e, y, z) - potC(x - e, y, z)) / (2f * e)
        return dAz - dCx
    }

    private fun curlZ(x: Float, y: Float, z: Float): Float {
        val e = 0.12f
        val dBx = (potB(x + e, y, z) - potB(x - e, y, z)) / (2f * e)
        val dAy = (potA(x, y + e, z) - potA(x, y - e, z)) / (2f * e)
        return dBx - dAy
    }
}
