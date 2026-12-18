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

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.ccbluex.liquidbounce.LiquidBounce
import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import kotlin.math.abs

/**
 * Pre-baked quad in bone-local OpenGL right-handed camera space (+X right, +Y up, -Z forward, units = blocks).
 */
class BedrockQuad(
    val x0: Float, val y0: Float, val z0: Float, val u0: Float, val v0: Float,
    val x1: Float, val y1: Float, val z1: Float, val u1: Float, val v1: Float,
    val x2: Float, val y2: Float, val z2: Float, val u2: Float, val v2: Float,
    val x3: Float, val y3: Float, val z3: Float, val u3: Float, val v3: Float,
    val nx: Float, val ny: Float, val nz: Float,
)

/**
 * Arm cube bounds in Bedrock pixel space, used to generate accurate player-skin arms
 * (`wide` 4px Classic or `slim` 3px Alex + outer sleeve layer) attached to `righthand_pos` / `lefthand_pos`.
 */
data class BedrockArmBox(
    val originX: Float,
    val originY: Float,
    val originZ: Float,
    val sizeX: Float,
    val sizeY: Float,
    val sizeZ: Float,
)

class BedrockBone(
    val index: Int,
    val name: String,
    val parentIndex: Int,
    /** Bone pivot in GL space (pixels, X already negated: [-px, py, pz]). */
    val pivotX: Float,
    val pivotY: Float,
    val pivotZ: Float,
    /** Rest rotation in Bedrock degrees [rx, ry, rz]. */
    val restRotX: Float,
    val restRotY: Float,
    val restRotZ: Float,
    val quads: Array<BedrockQuad>,
    val isRightArm: Boolean,
    val isLeftArm: Boolean,
    val isNonRenderHelper: Boolean,
    val armBox: BedrockArmBox?,
    val isLeftWeaponSubtree: Boolean,
)

class Cs2BedrockModel(
    val texWidth: Float,
    val texHeight: Float,
    /** Topologically ordered so `parentIndex < index` for every bone. */
    val bones: Array<BedrockBone>,
    val boneIndexByName: Map<String, Int>,
    val idleViewBoneIndex: Int,
    val cameraBoneIndex: Int,
    val thirdPersonHandPivot: Vector3f,
) {
    companion object {
        private const val INV_16 = 1.0f / 16.0f
        private const val DEG_TO_RAD = (Math.PI / 180.0).toFloat()

        private val NON_RENDER_HELPERS = setOf(
            "camera",
            "view",
            "idle_view",
            "iron_view",
            "refit_view",
            "positioning",
            "ground",
            "thirdperson_hand",
            "fixed",
            "constraint",
        )

        fun load(resourcePath: String): Cs2BedrockModel {
            val rootObj = LiquidBounce.resource(resourcePath).use { stream ->
                InputStreamReader(stream, StandardCharsets.UTF_8).use { reader ->
                    JsonParser.parseReader(reader).asJsonObject
                }
            }
            val geo = rootObj.getAsJsonArray("minecraft:geometry")[0].asJsonObject
            val desc = geo.getAsJsonObject("description")
            val texW = desc.get("texture_width")?.asFloat ?: 64f
            val texH = desc.get("texture_height")?.asFloat ?: 64f

            val rawBones = geo.getAsJsonArray("bones")
            val rawByName = LinkedHashMap<String, JsonObject>(rawBones.size())
            for (elem in rawBones) {
                val obj = elem.asJsonObject
                val name = obj.get("name").asString
                rawByName[name] = obj
            }

            // Topological sort so parent always precedes child
            val orderedNames = ArrayList<String>(rawByName.size)
            val visited = HashSet<String>(rawByName.size)
            fun visit(name: String) {
                if (!visited.add(name)) return
                val obj = rawByName[name] ?: return
                val parent = obj.get("parent")?.asString
                if (parent != null && rawByName.containsKey(parent)) {
                    visit(parent)
                }
                orderedNames.add(name)
            }
            for (name in rawByName.keys) {
                visit(name)
            }

            val indexByName = HashMap<String, Int>(orderedNames.size)
            for ((i, name) in orderedNames.withIndex()) {
                indexByName[name] = i
            }

            val bonesList = ArrayList<BedrockBone>(orderedNames.size)
            for ((idx, name) in orderedNames.withIndex()) {
                val obj = rawByName.getValue(name)
                val parentName = obj.get("parent")?.asString
                val parentIdx = if (parentName != null) indexByName[parentName] ?: -1 else -1

                val pivot = readVec3(obj.get("pivot"), 0f, 0f, 0f)
                val rot = readVec3(obj.get("rotation"), 0f, 0f, 0f)

                val isRightArm = name == "righthand_pos"
                val isLeftArm = name == "lefthand_pos"
                val isHelper = name in NON_RENDER_HELPERS ||
                    (parentIdx >= 0 && bonesList[parentIdx].isNonRenderHelper)
                val isLeftWeaponSubtree = name == "knife_and_left" || name == "push_l" ||
                    (parentIdx >= 0 && bonesList[parentIdx].isLeftWeaponSubtree)

                var armBox: BedrockArmBox? = null
                val quadList = ArrayList<BedrockQuad>()

                val cubesArr = obj.getAsJsonArray("cubes")
                if (cubesArr != null) {
                    if (isRightArm || isLeftArm) {
                        if (cubesArr.size() > 0) {
                            val c0 = cubesArr[0].asJsonObject
                            val o = readVec3(c0.get("origin"), 0f, 0f, 0f)
                            val s = readVec3(c0.get("size"), 4f, 12f, 4f)
                            armBox = BedrockArmBox(o[0], o[1], o[2], s[0], s[1], s[2])
                        }
                    } else if (!isHelper) {
                        for (cElem in cubesArr) {
                            bakeCubeQuads(cElem.asJsonObject, texW, texH, quadList)
                        }
                    }
                }

                bonesList.add(
                    BedrockBone(
                        index = idx,
                        name = name,
                        parentIndex = parentIdx,
                        pivotX = -pivot[0],
                        pivotY = pivot[1],
                        pivotZ = pivot[2],
                        restRotX = rot[0],
                        restRotY = rot[1],
                        restRotZ = rot[2],
                        quads = quadList.toTypedArray(),
                        isRightArm = isRightArm,
                        isLeftArm = isLeftArm,
                        isNonRenderHelper = isHelper,
                        armBox = armBox,
                        isLeftWeaponSubtree = isLeftWeaponSubtree,
                    )
                )
            }

            val idleViewIdx = indexByName["idle_view"] ?: -1
            val cameraIdx = indexByName["camera"] ?: -1
            val tpIdx = indexByName["thirdperson_hand"] ?: -1
            val tpPivot = if (tpIdx >= 0) {
                val b = bonesList[tpIdx]
                Vector3f(b.pivotX * INV_16, b.pivotY * INV_16, b.pivotZ * INV_16)
            } else {
                Vector3f(0.01558f * INV_16, 6.125f * INV_16, -2.0625f * INV_16)
            }

            return Cs2BedrockModel(
                texWidth = texW,
                texHeight = texH,
                bones = bonesList.toTypedArray(),
                boneIndexByName = indexByName,
                idleViewBoneIndex = idleViewIdx,
                cameraBoneIndex = cameraIdx,
                thirdPersonHandPivot = tpPivot,
            )
        }

        private fun readVec3(elem: JsonElement?, dx: Float, dy: Float, dz: Float): FloatArray {
            if (elem == null || !elem.isJsonArray) return floatArrayOf(dx, dy, dz)
            val arr: JsonArray = elem.asJsonArray
            return floatArrayOf(
                if (arr.size() > 0) arr[0].asFloat else dx,
                if (arr.size() > 1) arr[1].asFloat else dy,
                if (arr.size() > 2) arr[2].asFloat else dz,
            )
        }

        /**
         * Bakes a Bedrock cube (with inflate + per-cube pivot/rotation + per-face UVs)
         * into bone-local GL quads (scaled by 1/16 to Minecraft block units).
         */
        private fun bakeCubeQuads(
            cube: JsonObject,
            texW: Float,
            texH: Float,
            out: MutableList<BedrockQuad>
        ) {
            val origin = readVec3(cube.get("origin"), 0f, 0f, 0f)
            val size = readVec3(cube.get("size"), 0f, 0f, 0f)
            val inflate = cube.get("inflate")?.asFloat ?: 0f

            val uvElem = cube.get("uv") ?: return
            if (!uvElem.isJsonObject) return
            val uvObj = uvElem.asJsonObject

            val bx0 = origin[0] - inflate
            val bx1 = origin[0] + size[0] + inflate
            val by0 = origin[1] - inflate
            val by1 = origin[1] + size[1] + inflate
            val bz0 = origin[2] - inflate
            val bz1 = origin[2] + size[2] + inflate

            // Convert Bedrock (bx, by, bz) -> GL (-bx, by, bz)
            val x0 = -bx1
            val x1 = -bx0
            val y0 = by0
            val y1 = by1
            val z0 = bz0
            val z1 = bz1

            val rotArr = readVec3(cube.get("rotation"), 0f, 0f, 0f)
            val hasCubeRot = abs(rotArr[0]) > 1e-5f || abs(rotArr[1]) > 1e-5f || abs(rotArr[2]) > 1e-5f
            val mat: Matrix4f?
            val normMat: Matrix3f?
            if (hasCubeRot) {
                val piv = readVec3(cube.get("pivot"), 0f, 0f, 0f)
                val gpx = -piv[0]
                val gpy = piv[1]
                val gpz = piv[2]
                mat = Matrix4f()
                    .translate(gpx, gpy, gpz)
                    .rotateZ(rotArr[2] * DEG_TO_RAD)
                    .rotateY(-rotArr[1] * DEG_TO_RAD)
                    .rotateX(-rotArr[0] * DEG_TO_RAD)
                    .translate(-gpx, -gpy, -gpz)
                normMat = Matrix3f(mat)
            } else {
                mat = null
                normMat = null
            }

            fun emitFace(
                faceName: String,
                ax: Float, ay: Float, az: Float,
                bx: Float, by: Float, bz: Float,
                cx: Float, cy: Float, cz: Float,
                dx: Float, dy: Float, dz: Float,
                nx: Float, ny: Float, nz: Float,
                uA: Float, vA: Float,
                uB: Float, vB: Float,
                uC: Float, vC: Float,
                uD: Float, vD: Float,
            ) {
                val v0 = Vector3f(ax, ay, az)
                val v1 = Vector3f(bx, by, bz)
                val v2 = Vector3f(cx, cy, cz)
                val v3 = Vector3f(dx, dy, dz)
                val n = Vector3f(nx, ny, nz)
                if (mat != null && normMat != null) {
                    mat.transformPosition(v0)
                    mat.transformPosition(v1)
                    mat.transformPosition(v2)
                    mat.transformPosition(v3)
                    normMat.transform(n).normalize()
                }
                // Guard against degenerate zero-area faces
                if (faceName.isEmpty()) return
                out.add(
                    BedrockQuad(
                        v0.x * INV_16, v0.y * INV_16, v0.z * INV_16, uA, vA,
                        v1.x * INV_16, v1.y * INV_16, v1.z * INV_16, uB, vB,
                        v2.x * INV_16, v2.y * INV_16, v2.z * INV_16, uC, vC,
                        v3.x * INV_16, v3.y * INV_16, v3.z * INV_16, uD, vD,
                        n.x, n.y, n.z,
                    )
                )
            }

            fun readFaceUv(faceName: String): FloatArray? {
                val fObj = uvObj.getAsJsonObject(faceName) ?: return null
                val uv = fObj.getAsJsonArray("uv") ?: return null
                val uvSize = fObj.getAsJsonArray("uv_size") ?: return null
                val uw = uvSize[0].asFloat
                val vh = uvSize[1].asFloat
                if (abs(uw) < 1e-6f || abs(vh) < 1e-6f) return null
                val u = uv[0].asFloat
                val v = uv[1].asFloat
                return floatArrayOf(u / texW, v / texH, (u + uw) / texW, (v + vh) / texH)
            }

            // NORTH (z = z0, normal 0, 0, -1)
            readFaceUv("north")?.let { (u0, v0, u1, v1) ->
                emitFace(
                    "north",
                    x1, y1, z0,
                    x1, y0, z0,
                    x0, y0, z0,
                    x0, y1, z0,
                    0f, 0f, -1f,
                    u0, v0, u0, v1, u1, v1, u1, v0
                )
            }
            // SOUTH (z = z1, normal 0, 0, +1)
            readFaceUv("south")?.let { (u0, v0, u1, v1) ->
                emitFace(
                    "south",
                    x0, y1, z1,
                    x0, y0, z1,
                    x1, y0, z1,
                    x1, y1, z1,
                    0f, 0f, 1f,
                    u0, v0, u0, v1, u1, v1, u1, v0
                )
            }
            // EAST (Bedrock bx = bx0 -> GL x = x1, normal +1, 0, 0)
            readFaceUv("east")?.let { (u0, v0, u1, v1) ->
                emitFace(
                    "east",
                    x1, y1, z1,
                    x1, y0, z1,
                    x1, y0, z0,
                    x1, y1, z0,
                    1f, 0f, 0f,
                    u0, v0, u0, v1, u1, v1, u1, v0
                )
            }
            // WEST (Bedrock bx = bx1 -> GL x = x0, normal -1, 0, 0)
            readFaceUv("west")?.let { (u0, v0, u1, v1) ->
                emitFace(
                    "west",
                    x0, y1, z0,
                    x0, y0, z0,
                    x0, y0, z1,
                    x0, y1, z1,
                    -1f, 0f, 0f,
                    u0, v0, u0, v1, u1, v1, u1, v0
                )
            }
            // UP (y = y1, normal 0, +1, 0)
            readFaceUv("up")?.let { (u0, v0, u1, v1) ->
                emitFace(
                    "up",
                    x0, y1, z0,
                    x0, y1, z1,
                    x1, y1, z1,
                    x1, y1, z0,
                    0f, 1f, 0f,
                    u1, v1, u1, v0, u0, v0, u0, v1
                )
            }
            // DOWN (y = y0, normal 0, -1, 0)
            readFaceUv("down")?.let { (u0, v0, u1, v1) ->
                emitFace(
                    "down",
                    x0, y0, z1,
                    x0, y0, z0,
                    x1, y0, z0,
                    x1, y0, z1,
                    0f, -1f, 0f,
                    u1, v1, u1, v0, u0, v0, u0, v1
                )
            }
        }
    }
}
