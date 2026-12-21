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
package net.ccbluex.liquidbounce.features.module.modules.render.astronaut

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.utils.render.begin
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.bindAndDraw
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.toMeshDraw
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.chunk.status.ChunkStatus
import org.joml.Matrix4f
import java.util.Random
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * High-performance 3D simulation & GPU capsule/ring renderer for [ModuleAstronautHitFX],
 * reproducing `video5.mp4`'s stretched glowing white hit bursts, floor-bouncing droplets,
 * central impact flash, electric hurt crackles, and expanding ground shockwave rings.
 */
object AstronautHitFXRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} AstronautHitFX"
    private const val MAX_SPARKS = 1800
    private const val MAX_FLASHES = 24
    private const val MAX_RINGS = 32
    private const val MAX_ARCS = 48

    // Spark SoA arrays (zero per-frame GC pressure)
    private val sx = DoubleArray(MAX_SPARKS)
    private val sy = DoubleArray(MAX_SPARKS)
    private val sz = DoubleArray(MAX_SPARKS)
    private val svx = DoubleArray(MAX_SPARKS)
    private val svy = DoubleArray(MAX_SPARKS)
    private val svz = DoubleArray(MAX_SPARKS)
    private val sAge = FloatArray(MAX_SPARKS)
    private val sMaxAge = FloatArray(MAX_SPARKS)
    private val sRadius = FloatArray(MAX_SPARKS)
    private val sBounces = IntArray(MAX_SPARKS)
    private val sAlive = BooleanArray(MAX_SPARKS)
    private var sparkCursor = 0

    // Central impact corona flashes
    private val fx = DoubleArray(MAX_FLASHES)
    private val fy = DoubleArray(MAX_FLASHES)
    private val fz = DoubleArray(MAX_FLASHES)
    private val fAge = FloatArray(MAX_FLASHES)
    private val fMaxAge = FloatArray(MAX_FLASHES)
    private val fScale = FloatArray(MAX_FLASHES)
    private val fAlive = BooleanArray(MAX_FLASHES)
    private var flashCursor = 0

    // Expanding ground shockwave rings
    private val rx = DoubleArray(MAX_RINGS)
    private val ry = DoubleArray(MAX_RINGS)
    private val rz = DoubleArray(MAX_RINGS)
    private val rAge = FloatArray(MAX_RINGS)
    private val rMaxAge = FloatArray(MAX_RINGS)
    private val rMaxRad = FloatArray(MAX_RINGS)
    private val rAlive = BooleanArray(MAX_RINGS)
    private var ringCursor = 0

    // Electric hurt lightning arcs (6-node polylines rendered as glowing thin capsules)
    private const val ARC_NODES = 6
    private val arcPtsX = FloatArray(MAX_ARCS * ARC_NODES)
    private val arcPtsY = FloatArray(MAX_ARCS * ARC_NODES)
    private val arcPtsZ = FloatArray(MAX_ARCS * ARC_NODES)
    private val arcEntityId = IntArray(MAX_ARCS)
    private val arcAge = FloatArray(MAX_ARCS)
    private val arcMaxAge = FloatArray(MAX_ARCS)
    private val arcAlive = BooleanArray(MAX_ARCS)
    private var arcCursor = 0

    private val lastHitMsByEntity = Int2LongOpenHashMap()
    private val rng = Random()
    private val mutablePos = BlockPos.MutableBlockPos()

    private var capsuleRing: MappableRingBuffer? = null
    private var ringUbo: MappableRingBuffer? = null
    private var capsuleBuilder: ByteBufferBuilder? = null
    private var ringBuilder: ByteBufferBuilder? = null

    private var lastFrameNs = 0L
    private val viewProjMat = Matrix4f()
    private val invViewMat = Matrix4f()

    fun reset() {
        sAlive.fill(false)
        fAlive.fill(false)
        rAlive.fill(false)
        arcAlive.fill(false)
        lastHitMsByEntity.clear()
        lastFrameNs = 0L
    }

    @JvmStatic
    fun closeResources() {
        reset()
        capsuleRing?.close(); capsuleRing = null
        ringUbo?.close(); ringUbo = null
        capsuleBuilder?.close(); capsuleBuilder = null
        ringBuilder?.close(); ringBuilder = null
    }

    private fun ensureGpuResources() {
        if (capsuleRing == null) {
            capsuleRing = ClientUniformDefine.ASTRONAUT_HIT.createRingBuffer(Supplier { "$LABEL Capsule UBO" })
        }
        if (ringUbo == null) {
            ringUbo = ClientUniformDefine.ASTRONAUT_HIT.createRingBuffer(Supplier { "$LABEL Ring UBO" })
        }
        if (capsuleBuilder == null) {
            capsuleBuilder = ByteBufferBuilder(256 * 1024)
        }
        if (ringBuilder == null) {
            ringBuilder = ByteBufferBuilder(16 * 1024)
        }
    }

    fun onEntityStruck(target: LivingEntity, isKill: Boolean) {
        if (!ModuleAstronautHitFX.running) return
        val nowMs = System.currentTimeMillis()
        val prevMs = lastHitMsByEntity.getOrDefault(target.id, 0L)
        if (!isKill && nowMs - prevMs < 85L) return
        lastHitMsByEntity.put(target.id, nowMs)

        val hitX = target.x
        val hitY = target.y + target.bbHeight * 0.56
        val hitZ = target.z

        val countMul = if (isKill) ModuleAstronautHitFX.killMultiplier else 1.0f
        val totalSparks = (ModuleAstronautHitFX.particleCount * countMul).roundToInt().coerceIn(12, 400)
        val speedScale = ModuleAstronautHitFX.burstSpeed.toDouble() * (if (isKill) 1.22 else 1.0)
        val baseLife = ModuleAstronautHitFX.lifetime
        val scaleMul = ModuleAstronautHitFX.sparkScale

        for (i in 0 until totalSparks) {
            val slot = sparkCursor
            sparkCursor = (sparkCursor + 1) % MAX_SPARKS

            // Uniform sphere + upward fountain bias matching frame_1700..1712 & frame_3766
            val u = rng.nextDouble() * 2.0 - 1.0
            val theta = rng.nextDouble() * Math.PI * 2.0
            val horiz = sqrt(max(0.0, 1.0 - u * u))
            val dirX = horiz * cos(theta)
            val dirZ = horiz * sin(theta)
            val dirY = u * 0.85 + 0.28

            val speed = (5.8 + rng.nextDouble() * 11.4) * speedScale
            val jitterR = 0.16 * target.bbWidth
            sx[slot] = hitX + (rng.nextDouble() - 0.5) * jitterR
            sy[slot] = hitY + (rng.nextDouble() - 0.5) * (target.bbHeight * 0.36)
            sz[slot] = hitZ + (rng.nextDouble() - 0.5) * jitterR
            svx[slot] = dirX * speed
            svy[slot] = dirY * speed + rng.nextDouble() * 2.4
            svz[slot] = dirZ * speed
            sAge[slot] = 0.0f
            sMaxAge[slot] = baseLife * (0.68f + rng.nextFloat() * 0.56f)
            sRadius[slot] = (0.068f + rng.nextFloat() * 0.058f) * scaleMul
            sBounces[slot] = 0
            sAlive[slot] = true
        }

        if (ModuleAstronautHitFX.impactFlash) {
            val fs = flashCursor
            flashCursor = (flashCursor + 1) % MAX_FLASHES
            fx[fs] = hitX
            fy[fs] = hitY
            fz[fs] = hitZ
            fAge[fs] = 0.0f
            fMaxAge[fs] = if (isKill) 0.22f else 0.15f
            fScale[fs] = (if (isKill) 1.35f else 0.92f) * scaleMul
            fAlive[fs] = true
        }

        if (ModuleAstronautHitFX.electricArcs) {
            val arcCount = if (isKill) 7 else 4
            val hw = max(0.28f, target.bbWidth * 0.58f)
            val h = max(0.8f, target.bbHeight)
            for (a in 0 until arcCount) {
                val aslot = arcCursor
                arcCursor = (arcCursor + 1) % MAX_ARCS
                val baseOff = aslot * ARC_NODES
                var ax = (rng.nextFloat() * 2f - 1f) * hw
                var ay = rng.nextFloat() * h * 0.85f + h * 0.08f
                var az = (rng.nextFloat() * 2f - 1f) * hw
                for (n in 0 until ARC_NODES) {
                    arcPtsX[baseOff + n] = ax
                    arcPtsY[baseOff + n] = ay
                    arcPtsZ[baseOff + n] = az
                    ax = (ax + (rng.nextFloat() * 2f - 1f) * 0.28f).coerceIn(-hw * 1.25f, hw * 1.25f)
                    ay = (ay + (rng.nextFloat() * 2f - 0.7f) * 0.26f).coerceIn(0.05f, h * 1.05f)
                    az = (az + (rng.nextFloat() * 2f - 1f) * 0.28f).coerceIn(-hw * 1.25f, hw * 1.25f)
                }
                arcEntityId[aslot] = target.id
                arcAge[aslot] = 0.0f
                arcMaxAge[aslot] = 0.22f + rng.nextFloat() * 0.08f
                arcAlive[aslot] = true
            }
        }

        if (ModuleAstronautHitFX.groundRing) {
            spawnGroundRing(hitX, target.y, hitZ, maxRadius = if (isKill) 2.65f else 1.95f, duration = 0.68f)
        }
    }

    fun spawnGroundRing(worldX: Double, worldY: Double, worldZ: Double, maxRadius: Float, duration: Float) {
        val level = mc.level ?: return
        val groundY = resolveFloorTopY(level, worldX, worldY, worldZ)
        val rs = ringCursor
        ringCursor = (ringCursor + 1) % MAX_RINGS
        rx[rs] = worldX
        ry[rs] = groundY + 0.022
        rz[rs] = worldZ
        rAge[rs] = 0.0f
        rMaxAge[rs] = duration
        rMaxRad[rs] = maxRadius
        rAlive[rs] = true
    }

    @JvmStatic
    fun render(
        cameraState: CameraRenderState,
        projectionMatrix: Matrix4f,
        mainTarget: RenderTarget,
        partialTicks: Float,
    ) {
        if (!ModuleAstronautHitFX.running) return
        val level = mc.level ?: return
        if (mc.player == null) return

        val nowNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) {
            1.0f / 60.0f
        } else if (mc.isPaused) {
            0.0f
        } else {
            ((nowNs - lastFrameNs) * 1.0e-9f).coerceIn(0.0f, 0.06f)
        }
        lastFrameNs = nowNs

        if (dt > 0.0f) {
            stepSparks(level, dt)
            stepFlashesAndRings(dt)
        }

        try {
            ensureGpuResources()
            val cRing = capsuleRing ?: return
            val rRing = ringUbo ?: return
            val cBuilder = capsuleBuilder ?: return
            val rBuilder = ringBuilder ?: return

            val viewRot = cameraState.viewRotationMatrix
            viewProjMat.set(projectionMatrix).mul(viewRot)
            invViewMat.set(viewRot).invert()

            val camPos = cameraState.pos
            val camX = camPos.x
            val camY = camPos.y
            val camZ = camPos.z

            val camRightX = invViewMat.m00(); val camRightY = invViewMat.m01(); val camRightZ = invViewMat.m02()
            val camUpX = invViewMat.m10(); val camUpY = invViewMat.m11(); val camUpZ = invViewMat.m12()

            val col = ModuleAstronautHitFX.color
            val cr = (col.r and 0xFF) / 255.0f
            val cg = (col.g and 0xFF) / 255.0f
            val cb = (col.b and 0xFF) / 255.0f
            val stretchMul = ModuleAstronautHitFX.velocityStretch

            // 1) Build expanding ground shockwave rings
            rBuilder.clear()
            val rVc = rBuilder.begin(ClientRenderPipelines.Astronaut.HitRing)
            var ringQuads = 0
            for (i in 0 until MAX_RINGS) {
                if (!rAlive[i]) continue
                val t = (rAge[i] / rMaxAge[i]).coerceIn(0f, 1f)
                val ease = 1.0f - (1.0f - t) * (1.0f - t) * (1.0f - t)
                val rad = 0.14f + (rMaxRad[i] - 0.14f) * ease
                val alpha = (1.0f - t) * (1.0f - t * 0.65f) * 1.15f
                if (alpha <= 0.004f) continue

                val cx = (rx[i] - camX).toFloat()
                val cy = (ry[i] - camY).toFloat()
                val cz = (rz[i] - camZ).toFloat()

                rVc.addVertex(cx - rad, cy, cz - rad).setUv(0f, 0f).setColor(cr, cg, cb, alpha)
                rVc.addVertex(cx + rad, cy, cz - rad).setUv(1f, 0f).setColor(cr, cg, cb, alpha)
                rVc.addVertex(cx + rad, cy, cz + rad).setUv(1f, 1f).setColor(cr, cg, cb, alpha)
                rVc.addVertex(cx - rad, cy, cz + rad).setUv(0f, 1f).setColor(cr, cg, cb, alpha)
                ringQuads++
            }

            if (ringQuads > 0) {
                rRing.rotate()
                val rSlice = rRing.currentBuffer().slice()
                rSlice.writeStd140 {
                    putVec4(viewProjMat.m00(), viewProjMat.m01(), viewProjMat.m02(), viewProjMat.m03())
                    putVec4(viewProjMat.m10(), viewProjMat.m11(), viewProjMat.m12(), viewProjMat.m13())
                    putVec4(viewProjMat.m20(), viewProjMat.m21(), viewProjMat.m22(), viewProjMat.m23())
                    putVec4(viewProjMat.m30(), viewProjMat.m31(), viewProjMat.m32(), viewProjMat.m33())
                    putVec4(1.0f, 1.0f, 1.0f, 0.0f)
                }
                rVc.build()?.use { meshData ->
                    val meshDraw = meshData.toMeshDraw(ClientRenderPipelines.Astronaut.HitRing)
                    mainTarget.createRenderPass({ "$LABEL Rings" }, useDepthAttachment = true).use { pass ->
                        pass.setPipeline(ClientRenderPipelines.Astronaut.HitRing)
                        pass.setUniform(ClientUniformDefine.ASTRONAUT_HIT.uboName, rSlice)
                        pass.bindAndDraw(meshDraw)
                    }
                }
            }

            // 2) Build velocity-stretched 3D capsule sparks + impact flashes + electric arcs
            cBuilder.clear()
            val cVc = cBuilder.begin(ClientRenderPipelines.Astronaut.HitCapsule)
            var capQuads = 0

            for (i in 0 until MAX_SPARKS) {
                if (!sAlive[i]) continue
                val lifeFrac = (sAge[i] / sMaxAge[i]).coerceIn(0f, 1f)
                val fadeIn = Mth.clamp(sAge[i] / 0.025f, 0.25f, 1.0f)
                val fadeOut = (1.0f - lifeFrac) * (1.0f - lifeFrac * 0.45f)
                val alpha = fadeIn * fadeOut
                if (alpha <= 0.005f) continue

                val px = (sx[i] - camX).toFloat()
                val py = (sy[i] - camY).toFloat()
                val pz = (sz[i] - camZ).toFloat()
                val distSq = px * px + py * py + pz * pz
                if (distSq > 64.0f * 64.0f || distSq < 0.015f) continue

                val vx = svx[i].toFloat()
                val vy = svy[i].toFloat()
                val vz = svz[i].toFloat()
                val speed = sqrt(vx * vx + vy * vy + vz * vz)

                val rad = sRadius[i] * (0.62f + 0.38f * (1.0f - lifeFrac))
                // Project velocity perpendicular to view ray so capsules never foreshorten into invisible slivers
                val invDist = 1.0f / sqrt(distSq)
                val viewX = px * invDist
                val viewY = py * invDist
                val viewZ = pz * invDist

                val vDot = vx * viewX + vy * viewY + vz * viewZ
                var tangX = vx - viewX * vDot
                var tangY = vy - viewY * vDot
                var tangZ = vz - viewZ * vDot
                val tangLen = sqrt(tangX * tangX + tangY * tangY + tangZ * tangZ)

                val axisX: Float
                val axisY: Float
                val axisZ: Float
                val halfSegWorld: Float
                if (tangLen > 0.08f) {
                    axisX = tangX / tangLen
                    axisY = tangY / tangLen
                    axisZ = tangZ / tangLen
                    halfSegWorld = min(rad * 11.5f, (tangLen * 0.036f + speed * 0.012f) * stretchMul)
                } else {
                    axisX = camUpX
                    axisY = camUpY
                    axisZ = camUpZ
                    halfSegWorld = rad * 0.35f
                }

                // Width vector = normalize(cross(view, axis))
                var sideX = viewY * axisZ - viewZ * axisY
                var sideY = viewZ * axisX - viewX * axisZ
                var sideZ = viewX * axisY - viewY * axisX
                val sLen = sqrt(sideX * sideX + sideY * sideY + sideZ * sideZ)
                if (sLen > 1e-4f) {
                    sideX /= sLen; sideY /= sLen; sideZ /= sLen
                } else {
                    sideX = camRightX; sideY = camRightY; sideZ = camRightZ
                }

                val halfSegNorm = (halfSegWorld / max(rad, 0.005f)).coerceIn(0.0f, 14.0f)
                val totalHalfY = rad + halfSegWorld
                val uvY = 1.0f + halfSegNorm

                val wx = sideX * rad; val wy = sideY * rad; val wz = sideZ * rad
                val lx = axisX * totalHalfY; val ly = axisY * totalHalfY; val lz = axisZ * totalHalfY

                cVc.addVertex(px - wx - lx, py - wy - ly, pz - wz - lz).setUv(-1f, -uvY).setColor(cr, cg, cb, alpha)
                cVc.addVertex(px + wx - lx, py + wy - ly, pz + wz - lz).setUv(1f, -uvY).setColor(cr, cg, cb, alpha)
                cVc.addVertex(px + wx + lx, py + wy + ly, pz + wz + lz).setUv(1f, uvY).setColor(cr, cg, cb, alpha)
                cVc.addVertex(px - wx + lx, py - wy + ly, pz - wz + lz).setUv(-1f, uvY).setColor(cr, cg, cb, alpha)
                capQuads++
            }

            // Central incandescent impact flashes (frame_1698, frame_1700)
            for (i in 0 until MAX_FLASHES) {
                if (!fAlive[i]) continue
                val t = (fAge[i] / fMaxAge[i]).coerceIn(0f, 1f)
                val alpha = (1.0f - t) * (1.0f - t) * 1.35f
                if (alpha <= 0.005f) continue

                val px = (fx[i] - camX).toFloat()
                val py = (fy[i] - camY).toFloat()
                val pz = (fz[i] - camZ).toFloat()
                val rad = fScale[i] * (0.55f + 0.85f * t)

                val wx = camRightX * rad; val wy = camRightY * rad; val wz = camRightZ * rad
                val ux = camUpX * rad; val uy = camUpY * rad; val uz = camUpZ * rad

                cVc.addVertex(px - wx - ux, py - wy - uy, pz - wz - uz).setUv(-1f, -1f).setColor(cr, cg, cb, alpha)
                cVc.addVertex(px + wx - ux, py + wy - uy, pz + wz - uz).setUv(1f, -1f).setColor(cr, cg, cb, alpha)
                cVc.addVertex(px + wx + ux, py + wy + uy, pz + wz + uz).setUv(1f, 1f).setColor(cr, cg, cb, alpha)
                cVc.addVertex(px - wx + ux, py - wy + uy, pz - wz + uz).setUv(-1f, 1f).setColor(cr, cg, cb, alpha)
                capQuads++
            }

            // Target electric hurt crackles (frame_1698)
            for (i in 0 until MAX_ARCS) {
                if (!arcAlive[i]) continue
                val ent = level.getEntity(arcEntityId[i]) ?: run { arcAlive[i] = false; continue }
                val t = (arcAge[i] / arcMaxAge[i]).coerceIn(0f, 1f)
                val flicker = if (((arcAge[i] * 55f).toInt() and 1) == 0) 1.0f else 0.72f
                val alpha = (1.0f - t) * flicker * 0.95f
                if (alpha <= 0.01f) continue

                val ex = (ent.xo + (ent.x - ent.xo) * partialTicks - camX).toFloat()
                val ey = (ent.yo + (ent.y - ent.yo) * partialTicks - camY).toFloat()
                val ez = (ent.zo + (ent.z - ent.zo) * partialTicks - camZ).toFloat()
                val baseOff = i * ARC_NODES
                val segRad = 0.036f

                for (n in 0 until ARC_NODES - 1) {
                    val x0 = ex + arcPtsX[baseOff + n]
                    val y0 = ey + arcPtsY[baseOff + n]
                    val z0 = ez + arcPtsZ[baseOff + n]
                    val x1 = ex + arcPtsX[baseOff + n + 1]
                    val y1 = ey + arcPtsY[baseOff + n + 1]
                    val z1 = ez + arcPtsZ[baseOff + n + 1]

                    val mx = (x0 + x1) * 0.5f
                    val my = (y0 + y1) * 0.5f
                    val mz = (z0 + z1) * 0.5f
                    val dx = x1 - x0
                    val dy = y1 - y0
                    val dz = z1 - z0
                    val segLen = sqrt(dx * dx + dy * dy + dz * dz)
                    if (segLen < 0.01f) continue

                    val ax = dx / segLen; val ay = dy / segLen; val az = dz / segLen
                    var sxv = my * az - mz * ay
                    var syv = mz * ax - mx * az
                    var szv = mx * ay - my * ax
                    val sl = sqrt(sxv * sxv + syv * syv + szv * szv)
                    if (sl < 1e-4f) continue
                    sxv = (sxv / sl) * segRad; syv = (syv / sl) * segRad; szv = (szv / sl) * segRad

                    val halfSeg = segLen * 0.5f
                    val totHalf = halfSeg + segRad
                    val lx = ax * totHalf; val ly = ay * totHalf; val lz = az * totHalf
                    val uvY = 1.0f + halfSeg / segRad

                    cVc.addVertex(mx - sxv - lx, my - syv - ly, mz - szv - lz).setUv(-1f, -uvY).setColor(cr, cg, cb, alpha)
                    cVc.addVertex(mx + sxv - lx, my + syv - ly, mz + szv - lz).setUv(1f, -uvY).setColor(cr, cg, cb, alpha)
                    cVc.addVertex(mx + sxv + lx, my + syv + ly, mz + szv + lz).setUv(1f, uvY).setColor(cr, cg, cb, alpha)
                    cVc.addVertex(mx - sxv + lx, my - syv + ly, mz - szv + lz).setUv(-1f, uvY).setColor(cr, cg, cb, alpha)
                    capQuads++
                }
            }

            if (capQuads > 0) {
                val haloGain = 0.72f * ModuleAstronautHitFX.haloBloom
                cRing.rotate()
                val cSlice = cRing.currentBuffer().slice()
                cSlice.writeStd140 {
                    putVec4(viewProjMat.m00(), viewProjMat.m01(), viewProjMat.m02(), viewProjMat.m03())
                    putVec4(viewProjMat.m10(), viewProjMat.m11(), viewProjMat.m12(), viewProjMat.m13())
                    putVec4(viewProjMat.m20(), viewProjMat.m21(), viewProjMat.m22(), viewProjMat.m23())
                    putVec4(viewProjMat.m30(), viewProjMat.m31(), viewProjMat.m32(), viewProjMat.m33())
                    putVec4(1.35f, haloGain, 2.15f, 0.0f)
                }
                cVc.build()?.use { meshData ->
                    val meshDraw = meshData.toMeshDraw(ClientRenderPipelines.Astronaut.HitCapsule)
                    mainTarget.createRenderPass({ "$LABEL Capsules" }, useDepthAttachment = true).use { pass ->
                        pass.setPipeline(ClientRenderPipelines.Astronaut.HitCapsule)
                        pass.setUniform(ClientUniformDefine.ASTRONAUT_HIT.uboName, cSlice)
                        pass.bindAndDraw(meshDraw)
                    }
                }
            }
        } catch (t: Throwable) {
            logger.warn("[AstronautHitFX] Render error", t)
        }
    }

    private fun stepSparks(level: ClientLevel, dt: Float) {
        val grav = ModuleAstronautHitFX.gravity.toDouble()
        val bounce = ModuleAstronautHitFX.bounceRestitution.toDouble()
        val airDrag = exp(-3.25 * dt.toDouble())
        val dtD = dt.toDouble()

        for (i in 0 until MAX_SPARKS) {
            if (!sAlive[i]) continue
            sAge[i] += dt
            if (sAge[i] >= sMaxAge[i]) {
                sAlive[i] = false
                continue
            }

            // Apply drag & gravity
            svx[i] *= airDrag
            svz[i] *= airDrag
            svy[i] = svy[i] * exp(-1.15 * dtD) - grav * dtD

            val curX = sx[i]
            val curY = sy[i]
            val curZ = sz[i]
            var nextX = curX + svx[i] * dtD
            var nextY = curY + svy[i] * dtD
            var nextZ = curZ + svz[i] * dtD

            // World block collision & elastic floor scatter (frame_1818, frame_3766)
            val bx = Mth.floor(nextX)
            val by = Mth.floor(nextY - 0.04)
            val bz = Mth.floor(nextZ)
            val chunk = level.chunkSource.getChunk(bx shr 4, bz shr 4, ChunkStatus.FULL, false)
            if (chunk != null && !chunk.isEmpty && by in level.minY until level.maxY) {
                mutablePos.set(bx, by, bz)
                val st = chunk.getBlockState(mutablePos)
                if (!st.isAir) {
                    val shape = st.getCollisionShape(level, mutablePos)
                    if (!shape.isEmpty) {
                        val topY = by + shape.max(Direction.Axis.Y)
                        if (curY >= topY - 0.08 && nextY <= topY + 0.03 && svy[i] < 0.0) {
                            nextY = topY + 0.032
                            val rest = bounce * (0.82 + rng.nextDouble() * 0.30)
                            svy[i] = -svy[i] * rest
                            if (svy[i] < 0.85 && sBounces[i] >= 3) {
                                svy[i] = 0.0
                            }
                            svx[i] = svx[i] * 0.84 + (rng.nextDouble() - 0.5) * 0.85
                            svz[i] = svz[i] * 0.84 + (rng.nextDouble() - 0.5) * 0.85
                            sBounces[i]++
                        } else {
                            // Horizontal wall bounce
                            val prevBx = Mth.floor(curX)
                            val prevBz = Mth.floor(curZ)
                            if (bx != prevBx) {
                                nextX = curX
                                svx[i] = -svx[i] * bounce * 0.72
                            }
                            if (bz != prevBz) {
                                nextZ = curZ
                                svz[i] = -svz[i] * bounce * 0.72
                            }
                        }
                    }
                }
            }

            sx[i] = nextX
            sy[i] = nextY
            sz[i] = nextZ
        }
    }

    private fun stepFlashesAndRings(dt: Float) {
        for (i in 0 until MAX_FLASHES) {
            if (!fAlive[i]) continue
            fAge[i] += dt
            if (fAge[i] >= fMaxAge[i]) fAlive[i] = false
        }
        for (i in 0 until MAX_RINGS) {
            if (!rAlive[i]) continue
            rAge[i] += dt
            if (rAge[i] >= rMaxAge[i]) rAlive[i] = false
        }
        for (i in 0 until MAX_ARCS) {
            if (!arcAlive[i]) continue
            arcAge[i] += dt
            if (arcAge[i] >= arcMaxAge[i]) arcAlive[i] = false
        }
    }

    private fun resolveFloorTopY(level: ClientLevel, x: Double, refY: Double, z: Double): Double {
        val bx = Mth.floor(x)
        val bz = Mth.floor(z)
        val startY = Mth.floor(refY + 0.35)
        for (wy in startY downTo max(level.minY, startY - 6)) {
            mutablePos.set(bx, wy, bz)
            val st = level.getBlockState(mutablePos)
            if (st.isAir) continue
            val shape = st.getCollisionShape(level, mutablePos)
            if (!shape.isEmpty) {
                return wy + shape.max(Direction.Axis.Y)
            }
        }
        return refY
    }

}
