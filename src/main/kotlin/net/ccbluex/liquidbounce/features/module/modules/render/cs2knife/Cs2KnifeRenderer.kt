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

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import net.ccbluex.liquidbounce.utils.client.logger
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.HumanoidArm
import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f
import java.util.EnumMap

data class LoadedCs2Knife(
    val type: Cs2KnifeType,
    val model: Cs2BedrockModel,
    val animations: Cs2AnimationSet,
)

object Cs2KnifeRenderer {
    private const val INV_16 = 1.0f / 16.0f
    private const val DEG_TO_RAD = (Math.PI / 180.0).toFloat()
    private const val SKIN_TEX_SIZE = 64.0f
    private const val SLEEVE_INFLATE_PX = 0.25f
    private const val WHITE_ARGB = -1

    private val cache = EnumMap<Cs2KnifeType, LoadedCs2Knife>(Cs2KnifeType::class.java)
    private val failedTypes = HashSet<Cs2KnifeType>()

    // Scratch objects used strictly on the render thread during pose evaluation
    private val tmpPos = Vector3f()
    private val tmpRot = Vector3f()
    private val tmpScale = Vector3f()
    private val tmpLocal = Matrix4f()
    private val tmpCamInv = Matrix4f()

    fun getOrLoad(type: Cs2KnifeType): LoadedCs2Knife? {
        cache[type]?.let { return it }
        if (type in failedTypes) return null
        return runCatching {
            val model = Cs2BedrockModel.load(type.geoResourcePath)
            val anims = Cs2AnimationSet.load(type.animationResourcePath, model)
            LoadedCs2Knife(type, model, anims).also { cache[type] = it }
        }.onFailure { err ->
            failedTypes.add(type)
            logger.error("[CS2Knife] Failed to load assets for ${type.id}", err)
        }.getOrNull()
    }

    /**
     * Renders the full first-person CS2 knife + animated player skin arms using exact TACZ
     * `idle_view` camera framing, linear + Catmull-Rom bone keyframes, and deferred-safe geometry submission.
     */
    fun renderFirstPerson(
        loaded: LoadedCs2Knife,
        stateMachine: Cs2KnifeStateMachine,
        knifeTexture: Identifier,
        skinTexture: Identifier,
        isSlimSkin: Boolean,
        showHands: Boolean,
        showRightSleeve: Boolean,
        showLeftSleeve: Boolean,
        playerInvisible: Boolean,
        leftHanded: Boolean,
        swayXDeg: Float,
        swayYDeg: Float,
        offsetX: Float,
        offsetY: Float,
        offsetZ: Float,
        viewmodelScale: Float,
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        lightCoords: Int,
    ) {
        val model = loaded.model
        val bones = model.bones
        val boneCount = bones.size

        // Evaluate full hierarchical world matrices in camera-ready GL space
        val worldMats = Array(boneCount) { Matrix4f() }
        for (i in 0 until boneCount) {
            val bone = bones[i]
            stateMachine.sampleBone(i, tmpPos, tmpRot, tmpScale)

            val px = bone.pivotX * INV_16
            val py = bone.pivotY * INV_16
            val pz = bone.pivotZ * INV_16

            val rx = -(bone.restRotX + tmpRot.x) * DEG_TO_RAD
            val ry = -(bone.restRotY + tmpRot.y) * DEG_TO_RAD
            val rz = +(bone.restRotZ + tmpRot.z) * DEG_TO_RAD

            tmpLocal.identity()
                .translate(px, py, pz)
                .translate(-tmpPos.x * INV_16, tmpPos.y * INV_16, tmpPos.z * INV_16)
                .rotateZ(rz)
                .rotateY(ry)
                .rotateX(rx)
                .scale(tmpScale.x, tmpScale.y, tmpScale.z)
                .translate(-px, -py, -pz)

            if (bone.parentIndex >= 0) {
                worldMats[bone.parentIndex].mul(tmpLocal, worldMats[i])
            } else {
                worldMats[i].set(tmpLocal)
            }
        }

        // Compute inverse `idle_view` camera anchor (exact TACZ FirstPersonRenderGunEvent framing)
        val ivIdx = model.idleViewBoneIndex
        if (ivIdx >= 0) {
            val iv = bones[ivIdx]
            tmpCamInv.set(worldMats[ivIdx])
                .translate(iv.pivotX * INV_16, iv.pivotY * INV_16, iv.pivotZ * INV_16)
                .invert()
        } else {
            tmpCamInv.identity()
        }

        // Optional subtle camera bone animation (used by karambit inspect zoom)
        val camIdx = model.cameraBoneIndex
        if (camIdx >= 0) {
            stateMachine.sampleBone(camIdx, tmpPos, tmpRot, tmpScale)
            if (tmpPos.lengthSquared() > 1e-6f) {
                tmpCamInv.translate(tmpPos.x * INV_16, -tmpPos.y * INV_16, -tmpPos.z * INV_16)
            }
        }

        // Snapshot camera-relative bone matrices + normal matrices for deferred SubmitNodeCollector execution
        val finalMats = Array(boneCount) { i ->
            Matrix4f(tmpCamInv).mul(worldMats[i])
        }
        val finalNorms = Array(boneCount) { i ->
            safeNormalMatrix(finalMats[i])
        }

        poseStack.pushPose()
        // Subtle vanilla first-person view sway
        poseStack.rotateDegrees(Axis.XP, swayXDeg)
        poseStack.rotateDegrees(Axis.YP, swayYDeg)
        // User viewmodel offsets & scale
        if (offsetX != 0f || offsetY != 0f || offsetZ != 0f) {
            poseStack.translate(if (leftHanded) -offsetX else offsetX, offsetY, offsetZ)
        }
        if (leftHanded) {
            poseStack.scale(-viewmodelScale, viewmodelScale, viewmodelScale)
        } else if (viewmodelScale != 1.0f) {
            poseStack.scale(viewmodelScale, viewmodelScale, viewmodelScale)
        }

        // 1. Submit all knife weapon bones in 1 batched custom geometry call
        collector.submitCustomGeometry(poseStack, RenderTypes.entityCutout(knifeTexture)) { pose, buffer ->
            val v = Vector3f()
            val n = Vector3f()
            for (i in 0 until boneCount) {
                val bone = bones[i]
                if (bone.isNonRenderHelper || bone.isRightArm || bone.isLeftArm) continue
                val quads = bone.quads
                if (quads.isEmpty()) continue
                val m = finalMats[i]
                val nm = finalNorms[i]
                for (q in quads) {
                    emitTransformedQuad(pose, buffer, m, nm, q, lightCoords, leftHanded, v, n)
                }
            }
        }

        // 2. Submit both animated Minecraft player skin arms (+ outer sleeves) in 1 batched call
        if (showHands && !playerInvisible) {
            collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(skinTexture)) { pose, buffer ->
                val v = Vector3f()
                val n = Vector3f()
                for (i in 0 until boneCount) {
                    val bone = bones[i]
                    if (!bone.isRightArm && !bone.isLeftArm) continue
                    val box = bone.armBox ?: continue
                    val m = finalMats[i]
                    val nm = finalNorms[i]
                    val isRight = bone.isRightArm
                    val drawSleeve = if (isRight) showRightSleeve else showLeftSleeve
                    emitPlayerSkinArm(
                        pose, buffer, m, nm, box,
                        isRightArm = isRight,
                        isSlim = isSlimSkin,
                        drawSleeve = drawSleeve,
                        lightCoords = lightCoords,
                        reverseWinding = leftHanded,
                        v = v, n = n,
                    )
                }
            }
        }

        poseStack.popPose()
    }

    /**
     * Renders the CS2 knife in third-person view inside `ItemInHandLayer.submitArmWithItem`,
     * applying the exact `display/melee/<knife>.json` thirdperson transform and `thirdperson_hand` anchor.
     */
    fun renderThirdPerson(
        loaded: LoadedCs2Knife,
        knifeTexture: Identifier,
        arm: HumanoidArm,
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        lightCoords: Int,
    ) {
        val model = loaded.model
        val bones = model.bones
        val boneCount = bones.size

        // Evaluate rest pose matrices (no first-person arm offset animation)
        val worldMats = Array(boneCount) { Matrix4f() }
        for (i in 0 until boneCount) {
            val bone = bones[i]
            val px = bone.pivotX * INV_16
            val py = bone.pivotY * INV_16
            val pz = bone.pivotZ * INV_16
            tmpLocal.identity()
                .translate(px, py, pz)
                .rotateZ(bone.restRotZ * DEG_TO_RAD)
                .rotateY(-bone.restRotY * DEG_TO_RAD)
                .rotateX(-bone.restRotX * DEG_TO_RAD)
                .translate(-px, -py, -pz)
            if (bone.parentIndex >= 0) {
                worldMats[bone.parentIndex].mul(tmpLocal, worldMats[i])
            } else {
                worldMats[i].set(tmpLocal)
            }
        }

        // Shift model so `thirdperson_hand` pivot sits at origin
        val tp = model.thirdPersonHandPivot
        val anchorInv = Matrix4f().translate(-tp.x, -tp.y, -tp.z)
        val finalMats = Array(boneCount) { i -> Matrix4f(anchorInv).mul(worldMats[i]) }
        val finalNorms = Array(boneCount) { i -> safeNormalMatrix(finalMats[i]) }

        val isLeft = arm == HumanoidArm.LEFT
        val isDual = loaded.type.hasDualHands

        poseStack.pushPose()
        // Exact display/melee/*.json `thirdperson_righthand` / `thirdperson_lefthand`:
        // translation: [0, 0, 1] (right) / [0, 0, 2] (left), rotation: [90, 0, 0], scale: [0.7, 0.7, 0.7]
        poseStack.translate(0f, 0f, (if (isLeft) 2f else 1f) * INV_16)
        poseStack.rotateDegrees(Axis.XP, 90f)
        poseStack.scale(0.7f, 0.7f, 0.7f)

        collector.submitCustomGeometry(poseStack, RenderTypes.entityCutout(knifeTexture)) { pose, buffer ->
            val v = Vector3f()
            val n = Vector3f()
            for (i in 0 until boneCount) {
                val bone = bones[i]
                if (bone.isNonRenderHelper || bone.isRightArm || bone.isLeftArm) continue
                // For Shadow Daggers (`push`), show right dagger in right hand and left dagger in left hand
                if (isDual) {
                    if (isLeft && !bone.isLeftWeaponSubtree) continue
                    if (!isLeft && bone.isLeftWeaponSubtree) continue
                }
                val quads = bone.quads
                if (quads.isEmpty()) continue
                val m = finalMats[i]
                val nm = finalNorms[i]
                for (q in quads) {
                    emitTransformedQuad(pose, buffer, m, nm, q, lightCoords, false, v, n)
                }
            }
        }

        poseStack.popPose()
    }

    private fun safeNormalMatrix(m: Matrix4f): Matrix3f {
        val nm = Matrix3f(m)
        val det = nm.determinant()
        return if (kotlin.math.abs(det) > 1e-8f) {
            nm.invert().transpose()
        } else {
            nm.identity()
        }
    }

    private fun emitTransformedQuad(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        mat: Matrix4f,
        normMat: Matrix3f,
        q: BedrockQuad,
        lightCoords: Int,
        reverseWinding: Boolean,
        v: Vector3f,
        n: Vector3f,
    ) {
        n.set(q.nx, q.ny, q.nz)
        normMat.transform(n)
        if (n.lengthSquared() > 1e-8f) n.normalize() else n.set(0f, 1f, 0f)
        val nx = n.x
        val ny = n.y
        val nz = n.z

        if (!reverseWinding) {
            emitVert(pose, buffer, mat, q.x0, q.y0, q.z0, q.u0, q.v0, nx, ny, nz, lightCoords, v)
            emitVert(pose, buffer, mat, q.x1, q.y1, q.z1, q.u1, q.v1, nx, ny, nz, lightCoords, v)
            emitVert(pose, buffer, mat, q.x2, q.y2, q.z2, q.u2, q.v2, nx, ny, nz, lightCoords, v)
            emitVert(pose, buffer, mat, q.x3, q.y3, q.z3, q.u3, q.v3, nx, ny, nz, lightCoords, v)
        } else {
            emitVert(pose, buffer, mat, q.x0, q.y0, q.z0, q.u0, q.v0, nx, ny, nz, lightCoords, v)
            emitVert(pose, buffer, mat, q.x3, q.y3, q.z3, q.u3, q.v3, nx, ny, nz, lightCoords, v)
            emitVert(pose, buffer, mat, q.x2, q.y2, q.z2, q.u2, q.v2, nx, ny, nz, lightCoords, v)
            emitVert(pose, buffer, mat, q.x1, q.y1, q.z1, q.u1, q.v1, nx, ny, nz, lightCoords, v)
        }
    }

    private fun emitVert(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        mat: Matrix4f,
        lx: Float, ly: Float, lz: Float,
        u: Float, vTex: Float,
        nx: Float, ny: Float, nz: Float,
        lightCoords: Int,
        v: Vector3f,
    ) {
        v.set(lx, ly, lz)
        mat.transformPosition(v)
        buffer.addVertex(pose, v.x, v.y, v.z)
            .setColor(WHITE_ARGB)
            .setUv(u, vTex)
            .setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(lightCoords)
            .setNormal(pose, nx, ny, nz)
    }

    /**
     * Emits an authentic Minecraft 64x64 player skin arm (inner skin + optional +0.25px outer sleeve layer)
     * aligned to the TACZ `righthand_pos` / `lefthand_pos` arm cube with the wrist/hand at `yMax`
     * (gripping the knife) and the shoulder at `yMin`.
     */
    private fun emitPlayerSkinArm(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        mat: Matrix4f,
        normMat: Matrix3f,
        box: BedrockArmBox,
        isRightArm: Boolean,
        isSlim: Boolean,
        drawSleeve: Boolean,
        lightCoords: Int,
        reverseWinding: Boolean,
        v: Vector3f,
        n: Vector3f,
    ) {
        val armW = if (isSlim) 3f else 4f
        val armH = box.sizeY
        val armD = box.sizeZ
        val centerBx = box.originX + box.sizeX * 0.5f
        val bx0 = centerBx - armW * 0.5f
        val bx1 = centerBx + armW * 0.5f
        val by0 = box.originY
        val by1 = box.originY + armH
        val bz0 = box.originZ
        val bz1 = box.originZ + armD

        // Inner skin layer
        val baseU = if (isRightArm) 40f else 32f
        val baseV = if (isRightArm) 16f else 48f
        emitSkinArmCuboid(
            pose, buffer, mat, normMat,
            bx0, by0, bz0, bx1, by1, bz1,
            inflate = 0f,
            texU = baseU, texV = baseV,
            wPx = armW, hPx = 12f, dPx = 4f,
            lightCoords = lightCoords,
            reverseWinding = reverseWinding,
            v = v, n = n,
        )

        // Outer sleeve layer (+0.25px inflate matching PlayerModel)
        if (drawSleeve) {
            val sleeveU = if (isRightArm) 40f else 48f
            val sleeveV = if (isRightArm) 32f else 48f
            emitSkinArmCuboid(
                pose, buffer, mat, normMat,
                bx0, by0, bz0, bx1, by1, bz1,
                inflate = SLEEVE_INFLATE_PX,
                texU = sleeveU, texV = sleeveV,
                wPx = armW, hPx = 12f, dPx = 4f,
                lightCoords = lightCoords,
                reverseWinding = reverseWinding,
                v = v, n = n,
            )
        }
    }

    private fun emitSkinArmCuboid(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        mat: Matrix4f,
        normMat: Matrix3f,
        bx0: Float, by0: Float, bz0: Float,
        bx1: Float, by1: Float, bz1: Float,
        inflate: Float,
        texU: Float, texV: Float,
        wPx: Float, hPx: Float, dPx: Float,
        lightCoords: Int,
        reverseWinding: Boolean,
        v: Vector3f,
        n: Vector3f,
    ) {
        // Convert Bedrock bounds to GL block coordinates
        val x0 = -(bx1 + inflate) * INV_16
        val x1 = -(bx0 - inflate) * INV_16
        val y0 = (by0 - inflate) * INV_16
        val y1 = (by1 + inflate) * INV_16
        val z0 = (bz0 - inflate) * INV_16
        val z1 = (bz1 + inflate) * INV_16

        fun u(px: Float) = (texU + px) / SKIN_TEX_SIZE
        fun tv(px: Float) = (texV + px) / SKIN_TEX_SIZE

        // In MC player skin layout:
        //   vTop    = tv(dPx)         -> SHOULDER -> maps to y0
        //   vBottom = tv(dPx + hPx)   -> WRIST    -> maps to y1
        val vShoulder = tv(dPx)
        val vWrist = tv(dPx + hPx)

        fun face(
            ax: Float, ay: Float, az: Float, uA: Float, vA: Float,
            bx: Float, by: Float, bz: Float, uB: Float, vB: Float,
            cx: Float, cy: Float, cz: Float, uC: Float, vC: Float,
            dx: Float, dy: Float, dz: Float, uD: Float, vD: Float,
            nx: Float, ny: Float, nz: Float,
        ) {
            n.set(nx, ny, nz)
            normMat.transform(n)
            if (n.lengthSquared() > 1e-8f) n.normalize() else n.set(0f, 1f, 0f)
            val tnx = n.x; val tny = n.y; val tnz = n.z
            if (!reverseWinding) {
                emitVert(pose, buffer, mat, ax, ay, az, uA, vA, tnx, tny, tnz, lightCoords, v)
                emitVert(pose, buffer, mat, bx, by, bz, uB, vB, tnx, tny, tnz, lightCoords, v)
                emitVert(pose, buffer, mat, cx, cy, cz, uC, vC, tnx, tny, tnz, lightCoords, v)
                emitVert(pose, buffer, mat, dx, dy, dz, uD, vD, tnx, tny, tnz, lightCoords, v)
            } else {
                emitVert(pose, buffer, mat, ax, ay, az, uA, vA, tnx, tny, tnz, lightCoords, v)
                emitVert(pose, buffer, mat, dx, dy, dz, uD, vD, tnx, tny, tnz, lightCoords, v)
                emitVert(pose, buffer, mat, cx, cy, cz, uC, vC, tnx, tny, tnz, lightCoords, v)
                emitVert(pose, buffer, mat, bx, by, bz, uB, vB, tnx, tny, tnz, lightCoords, v)
            }
        }

        // NORTH (-Z, front of arm): [d, d] size [w, h]
        face(
            x1, y1, z0, u(dPx), vWrist,
            x1, y0, z0, u(dPx), vShoulder,
            x0, y0, z0, u(dPx + wPx), vShoulder,
            x0, y1, z0, u(dPx + wPx), vWrist,
            0f, 0f, -1f
        )
        // SOUTH (+Z, back of arm): [d + w + d, d] size [w, h]
        face(
            x0, y1, z1, u(dPx + wPx + dPx), vWrist,
            x0, y0, z1, u(dPx + wPx + dPx), vShoulder,
            x1, y0, z1, u(dPx + wPx + dPx + wPx), vShoulder,
            x1, y1, z1, u(dPx + wPx + dPx + wPx), vWrist,
            0f, 0f, 1f
        )
        // EAST (+X in GL): [0, d] size [d, h]
        face(
            x1, y1, z1, u(0f), vWrist,
            x1, y0, z1, u(0f), vShoulder,
            x1, y0, z0, u(dPx), vShoulder,
            x1, y1, z0, u(dPx), vWrist,
            1f, 0f, 0f
        )
        // WEST (-X in GL): [d + w, d] size [d, h]
        face(
            x0, y1, z0, u(dPx + wPx), vWrist,
            x0, y0, z0, u(dPx + wPx), vShoulder,
            x0, y0, z1, u(dPx + wPx + dPx), vShoulder,
            x0, y1, z1, u(dPx + wPx + dPx), vWrist,
            -1f, 0f, 0f
        )
        // UP (+Y = WRIST/HAND END CAP): [d + w, 0] size [w, d]
        face(
            x0, y1, z0, u(dPx + wPx + wPx), tv(dPx),
            x0, y1, z1, u(dPx + wPx + wPx), tv(0f),
            x1, y1, z1, u(dPx + wPx), tv(0f),
            x1, y1, z0, u(dPx + wPx), tv(dPx),
            0f, 1f, 0f
        )
        // DOWN (-Y = SHOULDER END CAP): [d, 0] size [w, d]
        face(
            x0, y0, z1, u(dPx + wPx), tv(dPx),
            x0, y0, z0, u(dPx + wPx), tv(0f),
            x1, y0, z0, u(dPx), tv(0f),
            x1, y0, z1, u(dPx), tv(dPx),
            0f, -1f, 0f
        )
    }
}
