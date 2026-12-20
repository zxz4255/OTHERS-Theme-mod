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

import com.google.gson.JsonParser
import net.ccbluex.liquidbounce.LiquidBounce
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Decoders and keyframe evaluators for BlockDelta `w01` ("重塑") animation tracks:
 * - `RBA1` (`animations.bin` & `third_person_animations.bin` skeletal bone TRS tracks)
 * - `RBH2` (`hands.bin` 5-matrix first-person weapon + wrist + forearm tracks)
 * - `RBC1` (`camera.bin` camera motion tracks)
 * - `playback.json` (`soundMarkers` & `weaponSequence` shader curves)
 */
object DeltaAnimationSet {

    class BoneClip(
        val name: String,
        fps: Float,
        frameCount: Int,
        val data: FloatArray,
    ) {
        val fps: Float = if (fps > 0f) fps else 60f
        val frameCount: Int = max(1, frameCount)
        val duration: Float = if (this.frameCount > 1) (this.frameCount - 1) / this.fps else 0f
    }

    class BoneTrackSet(
        val boneCount: Int,
        val clips: Map<String, BoneClip>,
    ) {
        fun getClip(name: String): BoneClip? = clips[name]

        fun sample(clip: BoneClip?, timeSec: Double, loop: Boolean, outTrs: FloatArray) {
            if (clip == null || clip.frameCount <= 0) return
            val bc = boneCount
            val last = clip.frameCount - 1
            if (last == 0) {
                System.arraycopy(clip.data, 0, outTrs, 0, bc * 10)
                return
            }
            var fp = timeSec * clip.fps
            fp = if (loop) {
                val m = fp % clip.frameCount
                if (m < 0.0) m + clip.frameCount else m
            } else {
                fp.coerceIn(0.0, last.toDouble())
            }
            val f0 = floor(fp).toInt()
            val f1 = if (loop) (f0 + 1) % clip.frameCount else min(f0 + 1, last)
            val t = (fp - f0).toFloat()
            val inv = 1.0f - t
            val off0 = f0 * bc * 10
            val off1 = f1 * bc * 10

            for (b in 0 until bc) {
                val o = b * 10
                val oa = off0 + o
                val ob = off1 + o
                outTrs[o] = clip.data[oa] * inv + clip.data[ob] * t
                outTrs[o + 1] = clip.data[oa + 1] * inv + clip.data[ob + 1] * t
                outTrs[o + 2] = clip.data[oa + 2] * inv + clip.data[ob + 2] * t

                val ax = clip.data[oa + 3]; val ay = clip.data[oa + 4]; val az = clip.data[oa + 5]; val aw = clip.data[oa + 6]
                var bx = clip.data[ob + 3]; var by = clip.data[ob + 4]; var bz = clip.data[ob + 5]; var bw = clip.data[ob + 6]
                if (ax * bx + ay * by + az * bz + aw * bw < 0f) {
                    bx = -bx; by = -by; bz = -bz; bw = -bw
                }
                var qx = ax * inv + bx * t
                var qy = ay * inv + by * t
                var qz = az * inv + bz * t
                var qw = aw * inv + bw * t
                val len = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
                if (len > 1.0e-6f) {
                    val rl = 1.0f / len
                    qx *= rl; qy *= rl; qz *= rl; qw *= rl
                } else {
                    qx = 0f; qy = 0f; qz = 0f; qw = 1f
                }
                outTrs[o + 3] = qx
                outTrs[o + 4] = qy
                outTrs[o + 5] = qz
                outTrs[o + 6] = qw
                outTrs[o + 7] = clip.data[oa + 7] * inv + clip.data[ob + 7] * t
                outTrs[o + 8] = clip.data[oa + 8] * inv + clip.data[ob + 8] * t
                outTrs[o + 9] = clip.data[oa + 9] * inv + clip.data[ob + 9] * t
            }
        }

        companion object {
            private const val RBA1_MAGIC = 0x52424131

            fun loadResource(resourcePath: String): BoneTrackSet {
                DataInputStream(BufferedInputStream(LiquidBounce.resource(resourcePath), 65536)).use { input ->
                    val magic = input.readInt()
                    if (magic != RBA1_MAGIC) {
                        throw IOException("Invalid RBA1 magic in $resourcePath: 0x${Integer.toHexString(magic)}")
                    }
                    val boneCount = input.readInt()
                    val clipCount = input.readInt()
                    val map = HashMap<String, BoneClip>(max(8, clipCount * 2))
                    repeat(clipCount) {
                        val name = input.readUTF()
                        val fps = input.readFloat()
                        val frames = input.readInt()
                        val floats = frames * boneCount * 10
                        val data = FloatArray(floats) { input.readFloat() }
                        map[name] = BoneClip(name, fps, frames, data)
                    }
                    return BoneTrackSet(boneCount, map)
                }
            }
        }
    }

    class HandPose {
        val knife = Matrix4f()
        val rightWrist = Matrix4f()
        val leftWrist = Matrix4f()
        val rightForearm = Matrix4f()
        val leftForearm = Matrix4f()
    }

    class HandClip(
        val name: String,
        fps: Float,
        frameCount: Int,
        val data: FloatArray, // frame * 80 floats
    ) {
        val fps: Float = if (fps > 0f) fps else 60f
        val frameCount: Int = max(1, frameCount)
        val duration: Float = if (this.frameCount > 1) (this.frameCount - 1) / this.fps else 0f
    }

    class HandTrackSet(val clips: Map<String, HandClip>) {
        private val scratchMa = Matrix4f()
        private val scratchMb = Matrix4f()
        private val scratchTa = Vector3f()
        private val scratchTb = Vector3f()
        private val scratchSa = Vector3f()
        private val scratchSb = Vector3f()
        private val scratchQa = Quaternionf()
        private val scratchQb = Quaternionf()

        fun getClip(name: String): HandClip? = clips[name]

        fun sample(clip: HandClip?, timeSec: Double, loop: Boolean, out: HandPose) {
            if (clip == null || clip.frameCount <= 0) return
            val last = clip.frameCount - 1
            var fp = timeSec * clip.fps
            fp = if (loop) {
                val m = fp % clip.frameCount
                if (m < 0.0) m + clip.frameCount else m
            } else {
                fp.coerceIn(0.0, last.toDouble())
            }
            val f0 = floor(fp).toInt()
            val f1 = if (loop) (f0 + 1) % clip.frameCount else min(f0 + 1, last)
            val t = (fp - f0).toFloat()
            val off0 = f0 * 80
            val off1 = f1 * 80
            lerpMat(clip.data, off0, off1, t, out.knife)
            lerpMat(clip.data, off0 + 16, off1 + 16, t, out.rightWrist)
            lerpMat(clip.data, off0 + 32, off1 + 32, t, out.leftWrist)
            lerpMat(clip.data, off0 + 48, off1 + 48, t, out.rightForearm)
            lerpMat(clip.data, off0 + 64, off1 + 64, t, out.leftForearm)
        }

        fun blend(a: HandPose, b: HandPose, alpha: Float, out: HandPose) {
            val k = alpha.coerceIn(0f, 1f)
            blendMat(a.knife, b.knife, k, out.knife)
            blendMat(a.rightWrist, b.rightWrist, k, out.rightWrist)
            blendMat(a.leftWrist, b.leftWrist, k, out.leftWrist)
            blendMat(a.rightForearm, b.rightForearm, k, out.rightForearm)
            blendMat(a.leftForearm, b.leftForearm, k, out.leftForearm)
        }

        private fun lerpMat(data: FloatArray, offA: Int, offB: Int, t: Float, out: Matrix4f) {
            scratchMa.set(data, offA)
            if (t <= 0.0001f || offA == offB) {
                out.set(scratchMa)
                return
            }
            scratchMb.set(data, offB)
            blendMat(scratchMa, scratchMb, t, out)
        }

        private fun blendMat(a: Matrix4f, b: Matrix4f, t: Float, out: Matrix4f) {
            a.getTranslation(scratchTa)
            b.getTranslation(scratchTb)
            a.getScale(scratchSa)
            b.getScale(scratchSb)
            a.getNormalizedRotation(scratchQa)
            b.getNormalizedRotation(scratchQb)
            scratchTa.lerp(scratchTb, t)
            scratchSa.lerp(scratchSb, t)
            scratchQa.slerp(scratchQb, t)
            out.translationRotateScale(scratchTa, scratchQa, scratchSa)
        }

        companion object {
            private const val RBH2_MAGIC = 0x52424832

            fun loadResource(resourcePath: String): HandTrackSet {
                DataInputStream(BufferedInputStream(LiquidBounce.resource(resourcePath), 65536)).use { input ->
                    val magic = input.readInt()
                    if (magic != RBH2_MAGIC) {
                        throw IOException("Invalid RBH2 magic in $resourcePath: 0x${Integer.toHexString(magic)}")
                    }
                    val clipCount = input.readInt()
                    val map = HashMap<String, HandClip>(max(16, clipCount * 2))
                    repeat(clipCount) {
                        val name = input.readUTF()
                        val fps = input.readFloat()
                        val frames = input.readInt()
                        val data = FloatArray(frames * 80) { input.readFloat() }
                        map[name] = HandClip(name, fps, frames, data)
                    }
                    return HandTrackSet(map)
                }
            }
        }
    }

    class CameraClip(
        val name: String,
        fps: Float,
        frameCount: Int,
        val data: FloatArray, // frame * 7 floats (tx, ty, tz, qx, qy, qz, qw)
    ) {
        val fps: Float = if (fps > 0f) fps else 60f
        val frameCount: Int = max(1, frameCount)
    }

    class CameraTrackSet(val clips: Map<String, CameraClip>) {
        private val qBase = Quaternionf()
        private val qInvBase = Quaternionf()
        private val qA = Quaternionf()
        private val qB = Quaternionf()

        /**
         * Samples the camera rotation delta relative to frame 0 of the clip (`inv(q0) * q(t)`),
         * scaled by [strength], so `idle` causes zero resting camera tilt while `inspect` and
         * `attack1..3` deliver authentic cinematic micro-shake.
         */
        fun sampleRelativeRotation(clipName: String, timeSec: Double, loop: Boolean, strength: Float, out: Quaternionf) {
            out.identity()
            if (strength <= 0.001f) return
            val clip = clips[clipName] ?: return
            if (clip.frameCount <= 1) return

            qBase.set(clip.data[3], clip.data[4], clip.data[5], clip.data[6]).normalize()
            qInvBase.set(qBase).conjugate()

            val last = clip.frameCount - 1
            var fp = timeSec * clip.fps
            fp = if (loop) {
                val m = fp % clip.frameCount
                if (m < 0.0) m + clip.frameCount else m
            } else {
                fp.coerceIn(0.0, last.toDouble())
            }
            val f0 = floor(fp).toInt()
            val f1 = if (loop) (f0 + 1) % clip.frameCount else min(f0 + 1, last)
            val t = (fp - f0).toFloat()
            val o0 = f0 * 7
            val o1 = f1 * 7
            qA.set(clip.data[o0 + 3], clip.data[o0 + 4], clip.data[o0 + 5], clip.data[o0 + 6]).normalize()
            qB.set(clip.data[o1 + 3], clip.data[o1 + 4], clip.data[o1 + 5], clip.data[o1 + 6]).normalize()
            qA.slerp(qB, t)

            qInvBase.mul(qA, qB).normalize()
            out.identity().slerp(qB, strength.coerceIn(0f, 1.5f))
        }

        companion object {
            private const val RBC1_MAGIC = 0x52424331

            fun loadResource(resourcePath: String): CameraTrackSet {
                DataInputStream(BufferedInputStream(LiquidBounce.resource(resourcePath), 32768)).use { input ->
                    val magic = input.readInt()
                    if (magic != RBC1_MAGIC) {
                        throw IOException("Invalid RBC1 magic in $resourcePath: 0x${Integer.toHexString(magic)}")
                    }
                    val clipCount = input.readInt()
                    val map = HashMap<String, CameraClip>(max(16, clipCount * 2))
                    repeat(clipCount) {
                        val name = input.readUTF()
                        val fps = input.readFloat()
                        val frames = input.readInt()
                        val data = FloatArray(frames * 7) { input.readFloat() }
                        map[name] = CameraClip(name, fps, frames, data)
                    }
                    return CameraTrackSet(map)
                }
            }
        }
    }

    data class SoundMarker(
        val eventId: String,
        val startSec: Float,
        val stopOnExit: Boolean,
    )

    class FloatCurve(
        private val times: FloatArray,
        private val values: FloatArray,
        private val constantStep: BooleanArray,
    ) {
        fun sample(timeSec: Float, fallback: Float): Float {
            if (times.isEmpty()) return fallback
            if (timeSec <= times[0] || times.size == 1) return values[0]
            val last = times.lastIndex
            if (timeSec >= times[last]) return values[last]
            var lo = 0
            var hi = last
            while (hi - lo > 1) {
                val mid = (lo + hi) ushr 1
                if (times[mid] <= timeSec) lo = mid else hi = mid
            }
            if (constantStep[lo]) return values[lo]
            val dt = times[hi] - times[lo]
            if (dt <= 1.0e-6f) return values[hi]
            val k = ((timeSec - times[lo]) / dt).coerceIn(0f, 1f)
            return values[lo] + (values[hi] - values[lo]) * k
        }
    }

    class ClipPlaybackData(
        val soundMarkers: List<SoundMarker>,
        val weaponCurves: Map<String, FloatCurve>,
    ) {
        fun sampleCurve(name: String, timeSec: Float, fallback: Float): Float =
            weaponCurves[name]?.sample(timeSec, fallback) ?: fallback
    }

    class PlaybackMetadata(
        val specialEquipProbability: Float,
        val clips: Map<String, ClipPlaybackData>,
    ) {
        companion object {
            fun loadResource(resourcePath: String): PlaybackMetadata {
                val raw = LiquidBounce.resourceToString(resourcePath)
                val root = JsonParser.parseString(raw).asJsonObject
                val specialProb = root.getAsJsonObject("userOverride")
                    ?.get("specialEquipProbability")?.takeIf { !it.isJsonNull }?.asFloat ?: 0.30f

                val clipsMap = HashMap<String, ClipPlaybackData>()
                val clipsObj = root.getAsJsonObject("clips")
                if (clipsObj != null) {
                    for ((clipName, clipElem) in clipsObj.entrySet()) {
                        val cObj = clipElem.asJsonObject
                        val markers = ArrayList<SoundMarker>()
                        cObj.getAsJsonArray("soundMarkers")?.forEach { mElem ->
                            val m = mElem.asJsonObject
                            val ev = m.get("event")?.takeIf { !it.isJsonNull }?.asString ?: return@forEach
                            val st = m.get("start")?.takeIf { !it.isJsonNull }?.asFloat ?: 0f
                            val stop = m.get("stopOnSequenceExit")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                            markers.add(SoundMarker(ev, st, stop))
                        }
                        markers.sortBy { it.startSec }

                        val curvesMap = HashMap<String, FloatCurve>()
                        cObj.getAsJsonObject("weaponSequence")?.getAsJsonArray("curves")?.forEach { curveElem ->
                            val co = curveElem.asJsonObject
                            val cName = co.get("name")?.asString ?: return@forEach
                            val keysArr = co.getAsJsonArray("keys") ?: return@forEach
                            val n = keysArr.size()
                            if (n > 0) {
                                val times = FloatArray(n)
                                val vals = FloatArray(n)
                                val constStep = BooleanArray(n)
                                for (i in 0 until n) {
                                    val ko = keysArr[i].asJsonObject
                                    times[i] = ko.get("time")?.asFloat ?: 0f
                                    vals[i] = ko.get("value")?.asFloat ?: 0f
                                    val interp = ko.get("interpolation")?.takeIf { !it.isJsonNull }?.asString ?: ""
                                    constStep[i] = interp.contains("Constant", ignoreCase = true)
                                }
                                curvesMap[cName] = FloatCurve(times, vals, constStep)
                            }
                        }

                        clipsMap[clipName] = ClipPlaybackData(markers, curvesMap)
                    }
                }

                return PlaybackMetadata(specialProb, clipsMap)
            }
        }
    }
}
