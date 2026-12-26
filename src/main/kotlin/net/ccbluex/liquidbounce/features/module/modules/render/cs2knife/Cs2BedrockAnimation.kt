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

package net.ccbluex.liquidbounce.features.module.modules.render.cs2knife

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.ccbluex.liquidbounce.LiquidBounce
import org.joml.Vector3f
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

enum class BedrockLoopMode {
    ONCE,
    LOOP,
    HOLD_ON_LAST_FRAME
}

class BedrockKeyframe(
    val time: Float,
    val preX: Float, val preY: Float, val preZ: Float,
    val postX: Float, val postY: Float, val postZ: Float,
    val catmullRom: Boolean,
)

class BedrockChannel(
    val keyframes: Array<BedrockKeyframe>
) {
    fun sample(time: Float, out: Vector3f) {
        val count = keyframes.size
        if (count == 0) return
        if (count == 1 || time <= keyframes[0].time) {
            val k = keyframes[0]
            out.set(k.postX, k.postY, k.postZ)
            return
        }
        val last = keyframes[count - 1]
        if (time >= last.time) {
            out.set(last.postX, last.postY, last.postZ)
            return
        }

        // Binary search for segment [i, i + 1] where keyframes[i].time <= time < keyframes[i + 1].time
        var lo = 0
        var hi = count - 1
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (keyframes[mid].time <= time) lo = mid else hi = mid
        }

        val k1 = keyframes[lo]
        val k2 = keyframes[lo + 1]
        val span = k2.time - k1.time
        val u = if (span > 1e-6f) ((time - k1.time) / span).coerceIn(0f, 1f) else 0f

        if (k1.catmullRom || k2.catmullRom) {
            val k0 = if (lo > 0) keyframes[lo - 1] else k1
            val k3 = if (lo + 2 < count) keyframes[lo + 2] else k2
            out.set(
                catmullRom(k0.postX, k1.postX, k2.preX, k3.preX, u),
                catmullRom(k0.postY, k1.postY, k2.preY, k3.preY, u),
                catmullRom(k0.postZ, k1.postZ, k2.preZ, k3.preZ, u),
            )
        } else {
            out.set(
                k1.postX + (k2.preX - k1.postX) * u,
                k1.postY + (k2.preY - k1.postY) * u,
                k1.postZ + (k2.preZ - k1.postZ) * u,
            )
        }
    }

    companion object {
        private fun catmullRom(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
            val t2 = t * t
            val t3 = t2 * t
            return 0.5f * (
                (2.0f * p1) +
                    (-p0 + p2) * t +
                    (2.0f * p0 - 5.0f * p1 + 4.0f * p2 - p3) * t2 +
                    (-p0 + 3.0f * p1 - 3.0f * p2 + p3) * t3
                )
        }
    }
}

class BedrockBoneAnimation(
    val position: BedrockChannel?,
    val rotation: BedrockChannel?,
    val scale: BedrockChannel?,
)

class BedrockSoundCue(
    val time: Float,
    val effects: List<String>,
)

class BedrockAnimationClip(
    val name: String,
    val length: Float,
    val loopMode: BedrockLoopMode,
    /** Indexed by `model.boneIndexByName`, null if this bone is not animated in this clip. */
    val boneAnimations: Array<BedrockBoneAnimation?>,
    val soundCues: List<BedrockSoundCue>,
)

class Cs2AnimationSet(
    val clips: Map<String, BedrockAnimationClip>
) {
    operator fun get(name: String): BedrockAnimationClip? = clips[name]

    companion object {
        fun load(resourcePath: String, model: Cs2BedrockModel): Cs2AnimationSet {
            val rootObj = LiquidBounce.resource(resourcePath).use { stream ->
                InputStreamReader(stream, StandardCharsets.UTF_8).use { reader ->
                    JsonParser.parseReader(reader).asJsonObject
                }
            }
            val animsObj = rootObj.getAsJsonObject("animations")
            val result = LinkedHashMap<String, BedrockAnimationClip>(animsObj.size())

            for ((clipName, clipElem) in animsObj.entrySet()) {
                val clipObj = clipElem.asJsonObject
                val loopMode = parseLoopMode(clipObj.get("loop"))
                var maxTime = clipObj.get("animation_length")?.asFloat ?: 0f

                val boneAnims = arrayOfNulls<BedrockBoneAnimation>(model.bones.size)
                val bonesObj = clipObj.getAsJsonObject("bones")
                if (bonesObj != null) {
                    for ((boneName, bElem) in bonesObj.entrySet()) {
                        val bIdx = model.boneIndexByName[boneName] ?: continue
                        val bObj = bElem.asJsonObject
                        val posCh = parseChannel(bObj.get("position"))
                        val rotCh = parseChannel(bObj.get("rotation"))
                        val sclCh = parseChannel(bObj.get("scale"))
                        if (posCh != null) {
                            maxTime = maxOf(maxTime, posCh.keyframes.last().time)
                        }
                        if (rotCh != null) {
                            maxTime = maxOf(maxTime, rotCh.keyframes.last().time)
                        }
                        if (sclCh != null) {
                            maxTime = maxOf(maxTime, sclCh.keyframes.last().time)
                        }
                        if (posCh != null || rotCh != null || sclCh != null) {
                            boneAnims[bIdx] = BedrockBoneAnimation(posCh, rotCh, sclCh)
                        }
                    }
                }

                val soundCues = ArrayList<BedrockSoundCue>()
                val soundsObj = clipObj.getAsJsonObject("sound_effects")
                if (soundsObj != null) {
                    for ((tKey, sElem) in soundsObj.entrySet()) {
                        val t = tKey.toFloatOrNull() ?: continue
                        val effects = parseSoundEffects(sElem)
                        if (effects.isNotEmpty()) {
                            soundCues.add(BedrockSoundCue(t, effects))
                            maxTime = maxOf(maxTime, t)
                        }
                    }
                    soundCues.sortBy { it.time }
                }

                val length = clipObj.get("animation_length")?.asFloat ?: maxTime
                result[clipName] = BedrockAnimationClip(
                    name = clipName,
                    length = length.coerceAtLeast(0f),
                    loopMode = loopMode,
                    boneAnimations = boneAnims,
                    soundCues = soundCues,
                )
            }

            return Cs2AnimationSet(result)
        }

        private fun parseLoopMode(elem: JsonElement?): BedrockLoopMode {
            if (elem == null || !elem.isJsonPrimitive) return BedrockLoopMode.ONCE
            val prim = elem.asJsonPrimitive
            if (prim.isBoolean) {
                return if (prim.asBoolean) BedrockLoopMode.LOOP else BedrockLoopMode.ONCE
            }
            if (prim.isString) {
                return when (prim.asString.lowercase()) {
                    "hold_on_last_frame" -> BedrockLoopMode.HOLD_ON_LAST_FRAME
                    "true", "loop" -> BedrockLoopMode.LOOP
                    else -> BedrockLoopMode.ONCE
                }
            }
            return BedrockLoopMode.ONCE
        }

        private fun parseSoundEffects(elem: JsonElement): List<String> {
            val out = ArrayList<String>(2)
            fun collect(e: JsonElement) {
                if (e.isJsonObject) {
                    val eff = e.asJsonObject.get("effect") ?: return
                    if (eff.isJsonPrimitive && eff.asJsonPrimitive.isString) {
                        val s = eff.asString.trim()
                        if (s.isNotEmpty()) out.add(s)
                    } else if (eff.isJsonArray) {
                        for (item in eff.asJsonArray) {
                            if (item.isJsonPrimitive && item.asJsonPrimitive.isString) {
                                val s = item.asString.trim()
                                if (s.isNotEmpty()) out.add(s)
                            }
                        }
                    }
                } else if (e.isJsonArray) {
                    for (item in e.asJsonArray) collect(item)
                }
            }
            collect(elem)
            return out
        }

        private fun parseChannel(elem: JsonElement?): BedrockChannel? {
            if (elem == null || elem.isJsonNull) return null

            // Constant scalar or constant [x, y, z]
            if (elem.isJsonPrimitive || elem.isJsonArray) {
                val v = parseVec3(elem) ?: return null
                return BedrockChannel(
                    arrayOf(BedrockKeyframe(0f, v[0], v[1], v[2], v[0], v[1], v[2], false))
                )
            }

            if (!elem.isJsonObject) return null
            val obj = elem.asJsonObject

            // Single-entry object with vector/post/pre (no timestamp keys)
            if (obj.has("post") || obj.has("pre") || obj.has("vector")) {
                val kf = parseKeyframeObj(0f, obj) ?: return null
                return BedrockChannel(arrayOf(kf))
            }

            val list = ArrayList<BedrockKeyframe>(obj.size())
            for ((timeStr, kfElem) in obj.entrySet()) {
                val time = timeStr.toFloatOrNull() ?: continue
                val kf = when {
                    kfElem.isJsonArray || kfElem.isJsonPrimitive -> {
                        val v = parseVec3(kfElem) ?: continue
                        BedrockKeyframe(time, v[0], v[1], v[2], v[0], v[1], v[2], false)
                    }
                    kfElem.isJsonObject -> parseKeyframeObj(time, kfElem.asJsonObject) ?: continue
                    else -> continue
                }
                list.add(kf)
            }
            if (list.isEmpty()) return null
            list.sortBy { it.time }
            return BedrockChannel(list.toTypedArray())
        }

        private fun parseKeyframeObj(time: Float, obj: JsonObject): BedrockKeyframe? {
            val postArr = parseVec3(obj.get("post")) ?: parseVec3(obj.get("vector"))
            val preArr = parseVec3(obj.get("pre"))
            val post = postArr ?: preArr ?: return null
            val pre = preArr ?: post
            val catmull = obj.get("lerp_mode")?.takeIf { it.isJsonPrimitive }?.asString
                ?.equals("catmullrom", ignoreCase = true) == true
            return BedrockKeyframe(
                time = time,
                preX = pre[0], preY = pre[1], preZ = pre[2],
                postX = post[0], postY = post[1], postZ = post[2],
                catmullRom = catmull,
            )
        }

        private fun parseVec3(elem: JsonElement?): FloatArray? {
            if (elem == null || elem.isJsonNull) return null
            if (elem.isJsonPrimitive) {
                val v = parseFloat(elem) ?: return null
                return floatArrayOf(v, v, v)
            }
            if (elem.isJsonArray) {
                val arr = elem.asJsonArray
                if (arr.size() == 0) return null
                val x = parseFloat(arr[0]) ?: 0f
                val y = if (arr.size() > 1) parseFloat(arr[1]) ?: x else x
                val z = if (arr.size() > 2) parseFloat(arr[2]) ?: x else x
                return floatArrayOf(x, y, z)
            }
            return null
        }

        private fun parseFloat(elem: JsonElement): Float? {
            if (!elem.isJsonPrimitive) return null
            val p = elem.asJsonPrimitive
            return when {
                p.isNumber -> p.asFloat
                p.isString -> p.asString.trim().toFloatOrNull()
                else -> null
            }
        }
    }
}
