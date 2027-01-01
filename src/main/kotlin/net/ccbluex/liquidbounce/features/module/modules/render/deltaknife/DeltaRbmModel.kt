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

package net.ccbluex.liquidbounce.features.module.modules.render.deltaknife

import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.pipeline.IndexType
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.utils.client.gpuDevice
import net.ccbluex.liquidbounce.utils.render.write
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.function.Supplier
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Loader, tangent-frame builder, GPU static buffer uploader, and third-person CPU skinner
 * for BlockDelta `RBM1` skeletal weapon meshes (`first_person.bin` & `world.bin`).
 */
class DeltaRbmModel private constructor(
    val bones: Array<Bone>,
    val primitives: Array<Primitive>,
) {
    class Bone(
        val name: String,
        val parent: Int,
        val bindTrs: FloatArray, // 10 floats: tx,ty,tz, qx,qy,qz,qw, sx,sy,sz
        val inverseBind: Matrix4f,
    )

    class Primitive(
        val material: String,
        val vertexCount: Int,
        val indexCount: Int,
        val basePos: FloatArray,     // vertexCount * 3
        val baseNorm: FloatArray,    // vertexCount * 3
        val tangents: FloatArray,    // vertexCount * 4 (tx, ty, tz, handedness)
        val uvs: FloatArray,         // vertexCount * 2
        val joints: ShortArray,      // vertexCount * 4
        val weights: FloatArray,     // vertexCount * 4
        val indices: IntArray,       // indexCount
    ) {
        val isScreenMaterial: Boolean = material.equals("screen", ignoreCase = true)
        val skinnedPos = basePos.copyOf()
        val skinnedNorm = baseNorm.copyOf()

        // Fast-path single-bone joint table when every vertex has <= 1 active bone weight (true for 100% of w01!)
        val singleBoneJoints: ShortArray? = run {
            val single = ShortArray(vertexCount)
            var allSingle = true
            for (v in 0 until vertexCount) {
                val p4 = v * 4
                var activeSlot = -1
                var count = 0
                for (k in 0..3) {
                    if (weights[p4 + k] > 1.0e-5f) {
                        activeSlot = k
                        count++
                    }
                }
                if (count > 1) {
                    allSingle = false
                    break
                }
                single[v] = if (activeSlot >= 0) joints[p4 + activeSlot] else 0
            }
            if (allSingle) single else null
        }

        var gpuVbo: GpuBuffer? = null
        var gpuIbo: GpuBuffer? = null
        val indexType: IndexType = if (vertexCount <= 65535) IndexType.SHORT else IndexType.INT

        fun ensureGpuBuffers(labelPrefix: String): Pair<GpuBuffer, GpuBuffer> {
            val existingV = gpuVbo
            val existingI = gpuIbo
            if (existingV != null && existingI != null) {
                return existingV to existingI
            }

            // Pure IEEE-754 float vertex stride = 84 bytes matching ClientVertexFormats.DELTA_KNIFE:
            //   Position (3 * float = 12B)
            //   UV0      (2 * float = 8B)
            //   Normal   (4 * float = 16B)
            //   Tangent  (4 * float = 16B)
            //   BoneIdx01(2 * float = 8B)
            //   BoneIdx23(2 * float = 8B)
            //   BoneW    (4 * float = 16B)
            val vBytes = vertexCount * 84
            val vBuf = ByteBuffer.allocateDirect(vBytes).order(ByteOrder.nativeOrder())

            for (v in 0 until vertexCount) {
                val p3 = v * 3
                val p2 = v * 2
                val p4 = v * 4

                vBuf.putFloat(basePos[p3])
                vBuf.putFloat(basePos[p3 + 1])
                vBuf.putFloat(basePos[p3 + 2])

                vBuf.putFloat(uvs[p2])
                vBuf.putFloat(uvs[p2 + 1])

                vBuf.putFloat(baseNorm[p3])
                vBuf.putFloat(baseNorm[p3 + 1])
                vBuf.putFloat(baseNorm[p3 + 2])
                vBuf.putFloat(tangents[p4 + 3])

                vBuf.putFloat(tangents[p4])
                vBuf.putFloat(tangents[p4 + 1])
                vBuf.putFloat(tangents[p4 + 2])
                vBuf.putFloat(tangents[p4 + 3])

                vBuf.putFloat((joints[p4].toInt() and 0xFFFF).toFloat())
                vBuf.putFloat((joints[p4 + 1].toInt() and 0xFFFF).toFloat())
                vBuf.putFloat((joints[p4 + 2].toInt() and 0xFFFF).toFloat())
                vBuf.putFloat((joints[p4 + 3].toInt() and 0xFFFF).toFloat())

                // Normalized bone weights summing to 1.0
                val w0 = weights[p4].coerceAtLeast(0f)
                val w1 = weights[p4 + 1].coerceAtLeast(0f)
                val w2 = weights[p4 + 2].coerceAtLeast(0f)
                val w3 = weights[p4 + 3].coerceAtLeast(0f)
                val sum = w0 + w1 + w2 + w3
                if (sum <= 1.0e-5f) {
                    vBuf.putFloat(1.0f)
                    vBuf.putFloat(0.0f)
                    vBuf.putFloat(0.0f)
                    vBuf.putFloat(0.0f)
                } else {
                    val inv = 1.0f / sum
                    vBuf.putFloat(w0 * inv)
                    vBuf.putFloat(w1 * inv)
                    vBuf.putFloat(w2 * inv)
                    vBuf.putFloat(w3 * inv)
                }
            }
            vBuf.flip()

            val useShort = indexType == IndexType.SHORT
            val iBytes = indexCount * if (useShort) 2 else 4
            val iBuf = ByteBuffer.allocateDirect(iBytes).order(ByteOrder.nativeOrder())
            if (useShort) {
                for (idx in indices) {
                    iBuf.putShort(idx.toShort())
                }
            } else {
                for (idx in indices) {
                    iBuf.putInt(idx)
                }
            }
            iBuf.flip()

            val createdV = gpuDevice.createBuffer(
                Supplier { "$labelPrefix/$material VBO" },
                GpuBuffer.USAGE_VERTEX or GpuBuffer.USAGE_COPY_DST,
                vBytes.toLong(),
            )
            createdV.slice().write(vBuf)

            val createdI = gpuDevice.createBuffer(
                Supplier { "$labelPrefix/$material IBO" },
                GpuBuffer.USAGE_INDEX or GpuBuffer.USAGE_COPY_DST,
                iBytes.toLong(),
            )
            createdI.slice().write(iBuf)

            gpuVbo = createdV
            gpuIbo = createdI
            return createdV to createdI
        }

        fun closeGpu() {
            gpuVbo?.close()
            gpuVbo = null
            gpuIbo?.close()
            gpuIbo = null
        }
    }

    val opaquePrimitives: Array<Primitive> = primitives.filter { !it.isScreenMaterial }.toTypedArray()
    val screenPrimitives: Array<Primitive> = primitives.filter { it.isScreenMaterial }.toTypedArray()

    private val localMats = Array(bones.size) { Matrix4f() }
    private val worldMats = Array(bones.size) { Matrix4f() }
    val skinMats = Array(bones.size) { Matrix4f() }
    var lastEvaluatedTrs: FloatArray? = null
        private set
    private var isRestPoseCpuSkinned: Boolean = true
    private var lastCpuSkinClipName: String? = null
    private var lastCpuSkinFrameKey: Long = Long.MIN_VALUE
    private val tmpPos = Vector3f()
    private val tmpQuat = Quaternionf()
    private val tmpScale = Vector3f()

    /**
     * Evaluates `skinMats[0..boneCount-1]` for hardware GPU skinning (first-person).
     */
    fun evaluateSkinMatrices(animTrs: FloatArray?) {
        lastEvaluatedTrs = animTrs
        val bc = bones.size
        if (animTrs == null || animTrs.size < bc * 10) {
            for (i in 0 until bc) {
                skinMats[i].identity()
            }
            return
        }

        for (i in 0 until bc) {
            val o = i * 10
            tmpPos.set(animTrs[o], animTrs[o + 1], animTrs[o + 2])
            tmpQuat.set(animTrs[o + 3], animTrs[o + 4], animTrs[o + 5], animTrs[o + 6]).normalize()
            tmpScale.set(animTrs[o + 7], animTrs[o + 8], animTrs[o + 9])
            localMats[i].translationRotateScale(tmpPos, tmpQuat, tmpScale)
            val par = bones[i].parent
            if (par in 0 until i) {
                worldMats[par].mul(localMats[i], worldMats[i])
            } else {
                worldMats[i].set(localMats[i])
            }
            worldMats[i].mul(bones[i].inverseBind, skinMats[i])
        }
    }

    /**
     * Evaluates bone matrices and skins `skinnedPos` / `skinnedNorm` on CPU (used for lightweight
     * third-person `world.bin` submission via `SubmitNodeCollector`).
     */
    fun skinCpu(animTrs: FloatArray?, clipCacheName: String? = null, frameCacheKey: Long = Long.MIN_VALUE) {
        val bc = bones.size
        if (animTrs == null || animTrs.size < bc * 10) {
            if (!isRestPoseCpuSkinned) {
                for (prim in primitives) {
                    System.arraycopy(prim.basePos, 0, prim.skinnedPos, 0, prim.basePos.size)
                    System.arraycopy(prim.baseNorm, 0, prim.skinnedNorm, 0, prim.baseNorm.size)
                }
                isRestPoseCpuSkinned = true
                lastCpuSkinClipName = null
                lastCpuSkinFrameKey = Long.MIN_VALUE
            }
            return
        }
        if (clipCacheName != null && frameCacheKey != Long.MIN_VALUE &&
            !isRestPoseCpuSkinned && clipCacheName == lastCpuSkinClipName && frameCacheKey == lastCpuSkinFrameKey
        ) {
            return
        }
        evaluateSkinMatrices(animTrs)
        for (prim in primitives) {
            skinPrimitiveCpu(prim, skinMats, bc)
        }
        isRestPoseCpuSkinned = false
        lastCpuSkinClipName = clipCacheName
        lastCpuSkinFrameKey = frameCacheKey
    }

    fun closeGpu() {
        for (prim in primitives) {
            prim.closeGpu()
        }
    }

    companion object {
        private const val RBM1_MAGIC = 0x52424D31

        fun loadResource(resourcePath: String): DeltaRbmModel {
            DataInputStream(BufferedInputStream(LiquidBounce.resource(resourcePath), 65536)).use { input ->
                val magic = input.readInt()
                if (magic != RBM1_MAGIC) {
                    throw IOException("Invalid RBM1 magic in $resourcePath: 0x${Integer.toHexString(magic)}")
                }
                val boneCount = input.readInt()
                if (boneCount !in 1..64) throw IOException("Invalid RBM1 boneCount: $boneCount")

                val bones = Array(boneCount) {
                    val name = input.readUTF()
                    val parent = input.readInt()
                    val bindTrs = FloatArray(10) { input.readFloat() }
                    val invM = FloatArray(16) { input.readFloat() }
                    Bone(name, parent, bindTrs, Matrix4f().set(invM))
                }

                val primCount = input.readInt()
                if (primCount !in 1..32) throw IOException("Invalid RBM1 primCount: $primCount")

                val prims = Array(primCount) {
                    val mat = input.readUTF()
                    val vc = input.readInt()
                    val ic = input.readInt()
                    if (vc !in 1..350_000 || ic !in 3..1_500_000) {
                        throw IOException("Invalid RBM1 counts ($vc, $ic)")
                    }
                    val pos = FloatArray(vc * 3)
                    val norm = FloatArray(vc * 3)
                    val uvs = FloatArray(vc * 2)
                    val joints = ShortArray(vc * 4)
                    val weights = FloatArray(vc * 4)

                    for (v in 0 until vc) {
                        val p3 = v * 3
                        val p2 = v * 2
                        val p4 = v * 4
                        pos[p3] = input.readFloat()
                        pos[p3 + 1] = input.readFloat()
                        pos[p3 + 2] = input.readFloat()
                        norm[p3] = input.readFloat()
                        norm[p3 + 1] = input.readFloat()
                        norm[p3 + 2] = input.readFloat()
                        uvs[p2] = input.readFloat()
                        uvs[p2 + 1] = input.readFloat()
                        joints[p4] = input.readShort()
                        joints[p4 + 1] = input.readShort()
                        joints[p4 + 2] = input.readShort()
                        joints[p4 + 3] = input.readShort()
                        weights[p4] = input.readFloat()
                        weights[p4 + 1] = input.readFloat()
                        weights[p4 + 2] = input.readFloat()
                        weights[p4 + 3] = input.readFloat()
                    }

                    val indices = IntArray(ic) {
                        val idx = input.readInt()
                        if (idx < 0 || idx >= vc) throw IOException("RBM1 index out of bounds: $idx/$vc")
                        idx
                    }

                    val tangents = computeTangents(vc, pos, norm, uvs, indices)
                    Primitive(mat, vc, ic, pos, norm, tangents, uvs, joints, weights, indices)
                }

                return DeltaRbmModel(bones, prims)
            }
        }

        private fun computeTangents(
            vc: Int,
            pos: FloatArray,
            norm: FloatArray,
            uvs: FloatArray,
            indices: IntArray,
        ): FloatArray {
            val tan1 = FloatArray(vc * 3)
            val tan2 = FloatArray(vc * 3)
            var t = 0
            while (t + 2 < indices.size) {
                val i0 = indices[t]
                val i1 = indices[t + 1]
                val i2 = indices[t + 2]
                t += 3

                val x0 = pos[i0 * 3]; val y0 = pos[i0 * 3 + 1]; val z0 = pos[i0 * 3 + 2]
                val x1 = pos[i1 * 3]; val y1 = pos[i1 * 3 + 1]; val z1 = pos[i1 * 3 + 2]
                val x2 = pos[i2 * 3]; val y2 = pos[i2 * 3 + 1]; val z2 = pos[i2 * 3 + 2]

                val u0 = uvs[i0 * 2]; val v0 = uvs[i0 * 2 + 1]
                val u1 = uvs[i1 * 2]; val v1 = uvs[i1 * 2 + 1]
                val u2 = uvs[i2 * 2]; val v2 = uvs[i2 * 2 + 1]

                val dx1 = x1 - x0; val dy1 = y1 - y0; val dz1 = z1 - z0
                val dx2 = x2 - x0; val dy2 = y2 - y0; val dz2 = z2 - z0
                val du1 = u1 - u0; val dv1 = v1 - v0
                val du2 = u2 - u0; val dv2 = v2 - v0

                val det = du1 * dv2 - du2 * dv1
                if (kotlin.math.abs(det) < 1.0e-8f) continue
                val r = 1.0f / det

                val sx = (dv2 * dx1 - dv1 * dx2) * r
                val sy = (dv2 * dy1 - dv1 * dy2) * r
                val sz = (dv2 * dz1 - dv1 * dz2) * r

                val tx = (du1 * dx2 - du2 * dx1) * r
                val ty = (du1 * dy2 - du2 * dy1) * r
                val tz = (du1 * dz2 - du2 * dz1) * r

                tan1[i0 * 3] += sx; tan1[i0 * 3 + 1] += sy; tan1[i0 * 3 + 2] += sz
                tan1[i1 * 3] += sx; tan1[i1 * 3 + 1] += sy; tan1[i1 * 3 + 2] += sz
                tan1[i2 * 3] += sx; tan1[i2 * 3 + 1] += sy; tan1[i2 * 3 + 2] += sz

                tan2[i0 * 3] += tx; tan2[i0 * 3 + 1] += ty; tan2[i0 * 3 + 2] += tz
                tan2[i1 * 3] += tx; tan2[i1 * 3 + 1] += ty; tan2[i1 * 3 + 2] += tz
                tan2[i2 * 3] += tx; tan2[i2 * 3 + 1] += ty; tan2[i2 * 3 + 2] += tz
            }

            val out = FloatArray(vc * 4)
            for (v in 0 until vc) {
                val nx = norm[v * 3]; val ny = norm[v * 3 + 1]; val nz = norm[v * 3 + 2]
                var tx = tan1[v * 3]; var ty = tan1[v * 3 + 1]; var tz = tan1[v * 3 + 2]
                val ndt = nx * tx + ny * ty + nz * tz
                tx -= nx * ndt; ty -= ny * ndt; tz -= nz * ndt
                val len = sqrt(tx * tx + ty * ty + tz * tz)
                if (len > 1.0e-5f) {
                    val inv = 1.0f / len
                    tx *= inv; ty *= inv; tz *= inv
                    val cx = ny * tz - nz * ty
                    val cy = nz * tx - nx * tz
                    val cz = nx * ty - ny * tx
                    val handed = if (cx * tan2[v * 3] + cy * tan2[v * 3 + 1] + cz * tan2[v * 3 + 2] < 0f) -1f else 1f
                    out[v * 4] = tx
                    out[v * 4 + 1] = ty
                    out[v * 4 + 2] = tz
                    out[v * 4 + 3] = handed
                } else {
                    out[v * 4] = 1f
                    out[v * 4 + 1] = 0f
                    out[v * 4 + 2] = 0f
                    out[v * 4 + 3] = 1f
                }
            }
            return out
        }

        private fun skinPrimitiveCpu(prim: Primitive, skinMats: Array<Matrix4f>, boneCount: Int) {
            val vc = prim.vertexCount
            val bp = prim.basePos
            val bn = prim.baseNorm
            val sp = prim.skinnedPos
            val sn = prim.skinnedNorm

            val singleJoints = prim.singleBoneJoints
            if (singleJoints != null) {
                for (v in 0 until vc) {
                    val p3 = v * 3
                    val px = bp[p3]; val py = bp[p3 + 1]; val pz = bp[p3 + 2]
                    val nx = bn[p3]; val ny = bn[p3 + 1]; val nz = bn[p3 + 2]
                    val j = singleJoints[v].toInt() and 0xFFFF
                    if (j >= boneCount) {
                        sp[p3] = px; sp[p3 + 1] = py; sp[p3 + 2] = pz
                        sn[p3] = nx; sn[p3 + 1] = ny; sn[p3 + 2] = nz
                        continue
                    }
                    val m = skinMats[j]
                    sp[p3] = m.m00() * px + m.m10() * py + m.m20() * pz + m.m30()
                    sp[p3 + 1] = m.m01() * px + m.m11() * py + m.m21() * pz + m.m31()
                    sp[p3 + 2] = m.m02() * px + m.m12() * py + m.m22() * pz + m.m32()
                    val onx = m.m00() * nx + m.m10() * ny + m.m20() * nz
                    val ony = m.m01() * nx + m.m11() * ny + m.m21() * nz
                    val onz = m.m02() * nx + m.m12() * ny + m.m22() * nz
                    val nLen = sqrt(onx * onx + ony * ony + onz * onz)
                    if (nLen > 1.0e-6f) {
                        val inv = 1.0f / nLen
                        sn[p3] = onx * inv; sn[p3 + 1] = ony * inv; sn[p3 + 2] = onz * inv
                    } else {
                        sn[p3] = nx; sn[p3 + 1] = ny; sn[p3 + 2] = nz
                    }
                }
                return
            }

            val joints = prim.joints
            val weights = prim.weights

            for (v in 0 until vc) {
                val p3 = v * 3
                val p4 = v * 4
                val px = bp[p3]; val py = bp[p3 + 1]; val pz = bp[p3 + 2]
                val nx = bn[p3]; val ny = bn[p3 + 1]; val nz = bn[p3 + 2]

                var ox = 0f; var oy = 0f; var oz = 0f
                var onx = 0f; var ony = 0f; var onz = 0f
                var totalW = 0f

                for (k in 0..3) {
                    val w = weights[p4 + k]
                    if (w <= 1.0e-5f) continue
                    val j = joints[p4 + k].toInt() and 0xFFFF
                    if (j >= boneCount) continue
                    val m = skinMats[j]
                    ox += w * (m.m00() * px + m.m10() * py + m.m20() * pz + m.m30())
                    oy += w * (m.m01() * px + m.m11() * py + m.m21() * pz + m.m31())
                    oz += w * (m.m02() * px + m.m12() * py + m.m22() * pz + m.m32())
                    onx += w * (m.m00() * nx + m.m10() * ny + m.m20() * nz)
                    ony += w * (m.m01() * nx + m.m11() * ny + m.m21() * nz)
                    onz += w * (m.m02() * nx + m.m12() * ny + m.m22() * nz)
                    totalW += w
                }

                if (totalW <= 1.0e-5f) {
                    sp[p3] = px; sp[p3 + 1] = py; sp[p3 + 2] = pz
                    sn[p3] = nx; sn[p3 + 1] = ny; sn[p3 + 2] = nz
                } else {
                    sp[p3] = ox; sp[p3 + 1] = oy; sp[p3 + 2] = oz
                    val nLen = sqrt(onx * onx + ony * ony + onz * onz)
                    if (nLen > 1.0e-6f) {
                        val inv = 1.0f / nLen
                        sn[p3] = onx * inv; sn[p3 + 1] = ony * inv; sn[p3 + 2] = onz * inv
                    } else {
                        sn[p3] = nx; sn[p3 + 1] = ny; sn[p3 + 2] = nz
                    }
                }
            }
        }
    }
}
