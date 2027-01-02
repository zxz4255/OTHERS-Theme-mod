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

package net.ccbluex.liquidbounce.features.module.modules.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.interfaces.EntityRenderStateAddition
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.ItemEntityRenderer
import net.minecraft.client.renderer.entity.state.ItemEntityRenderState
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.phys.AABB
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * ItemPhysics (物品物理)
 *
 * Realistic dropped-item resting and airborne tumbling physics:
 * - Flat items (swords, tools, ingots, food, armor) tumble naturally through the air and settle flat
 *   on the ground with zero floating or bobbing.
 * - 3D blocks sit flush on surfaces (or lie tilted/flat if `FlatBlocks` is enabled).
 * - Water buoyancy adds a soft slow drift, bob, and pitch/roll sway while submerged.
 * - Deterministic per-entity yaw scatter keeps piles of dropped items looking organic.
 */
object ModuleItemPhysics : ClientModule(
    name = "ItemPhysics",
    category = ModuleCategories.RENDER,
    aliases = listOf("RealisticItems", "DroppedItemPhysics"),
) {
    val rotationSpeed by float("RotationSpeed", 1.25f, 0.2f..4.0f)
    val groundOffset by float("GroundOffset", 0.008f, -0.04f..0.12f)
    val scatterYaw by boolean("ScatterYaw", true)
    val flatBlocks by boolean("FlatBlocks", false)
    val waterFloat by boolean("WaterFloat", true)
    val bounceTilt by float("BounceTilt", 6.5f, 0f..22f, "deg")
    val stackSpread by boolean("StackSpread", true)

    private class PhysState(
        var pitch: Float,
        var roll: Float,
        var yaw: Float,
        var lastNanos: Long,
        var wasOnGround: Boolean,
        var settleTilt: Float,
        val dirX: Float,
        val dirZ: Float,
        val phase: Float,
    )

    private val states = WeakHashMap<ItemEntity, PhysState>(128)

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        synchronized(states) {
            states.clear()
        }
    }

    override fun onDisabled() {
        synchronized(states) {
            states.clear()
        }
    }

    private fun hashUnit(seed: Int): Float {
        var h = seed * -1640531527
        h = h xor (h ushr 16)
        h *= -2048144789
        h = h xor (h ushr 13)
        return ((h and 0xFFFF).toFloat() / 65535.0f) * 2.0f - 1.0f
    }

    private fun nearestQuarterTurn(deg: Float): Float {
        val k = kotlin.math.round((deg - 90f) / 180f)
        return 90f + k * 180f
    }

    private fun lerpAngle(from: Float, to: Float, alpha: Float): Float {
        return from + (to - from) * alpha.coerceIn(0f, 1f)
    }

    @JvmStatic
    fun submitPhysics(
        state: ItemEntityRenderState,
        poseStack: PoseStack,
        submitNodeCollector: SubmitNodeCollector,
        random: RandomSource,
        boundingBox: AABB,
    ) {
        val entity = (state as? EntityRenderStateAddition)?.`liquid_bounce$getEntity`() as? ItemEntity
        val isBlock = boundingBox.zsize > 0.0625
        val modelHalfZ = (boundingBox.zsize * 0.5).toFloat().coerceAtLeast(0.015f)
        val modelMinY = (-boundingBox.minY).toFloat()

        val nowNanos = System.nanoTime()
        val phys = if (entity != null) {
            synchronized(states) {
                states.getOrPut(entity) {
                    val id = entity.id
                    val yawInit = if (scatterYaw) hashUnit(id * 31 + state.seed) * 180f else 0f
                    val dx = if (hashUnit(id * 17 + 3) >= 0f) 1f else -1f
                    val dz = if (hashUnit(id * 29 + 7) >= 0f) 1f else -1f
                    val initialPitch = if (entity.onGround()) {
                        if (isBlock && !flatBlocks) 0f else 90f
                    } else {
                        hashUnit(id * 13 + 11) * 180f
                    }
                    PhysState(
                        pitch = initialPitch,
                        roll = 0f,
                        yaw = yawInit,
                        lastNanos = nowNanos,
                        wasOnGround = entity.onGround(),
                        settleTilt = hashUnit(id * 43 + 5) * bounceTilt,
                        dirX = dx,
                        dirZ = dz,
                        phase = (id * 0.73f) % 6.283185f,
                    )
                }
            }
        } else {
            null
        }

        val dt = if (phys != null) {
            val raw = (nowNanos - phys.lastNanos) / 1_000_000_000.0f
            phys.lastNanos = nowNanos
            raw.coerceIn(0f, 0.08f)
        } else {
            0f
        }

        val onGround = entity?.onGround() ?: true
        val inWater = entity?.isInWater ?: false
        val speed = if (entity != null) {
            val vx = entity.deltaMovement.x
            val vy = entity.deltaMovement.y
            val vz = entity.deltaMovement.z
            kotlin.math.sqrt(vx * vx + vy * vy + vz * vz).toFloat()
        } else {
            0f
        }

        val timeSec = (state.ageInTicks / 20.0f)

        var pitchDeg = 90f
        var rollDeg = 0f
        var yawDeg = if (scatterYaw) hashUnit(state.seed) * 180f else 0f
        var extraY = 0f

        if (phys != null) {
            if (inWater && waterFloat) {
                // Soft buoyancy bob and fluid wave tilt
                val wave = timeSec * 1.85f + phys.phase
                extraY = 0.055f + sin(wave) * 0.022f
                val targetPitch = (if (isBlock && !flatBlocks) 8f else 84f) + sin(wave * 0.85f) * 11f
                val targetRoll = cos(wave * 0.72f) * 9f
                val alpha = (dt * 4.5f).coerceIn(0f, 1f)
                phys.pitch = lerpAngle(phys.pitch, targetPitch, alpha)
                phys.roll = lerpAngle(phys.roll, targetRoll, alpha)
                phys.yaw += dt * 16f * phys.dirX
            } else if (!onGround) {
                // Airborne physical tumble proportional to velocity and RotationSpeed
                val spinBoost = (0.75f + speed * 4.2f).coerceIn(0.6f, 3.2f)
                val rate = rotationSpeed * 185f * spinBoost
                phys.pitch += dt * rate * phys.dirX
                phys.roll += dt * rate * 0.42f * phys.dirZ
                phys.yaw += dt * rate * 0.28f * phys.dirX
                phys.wasOnGround = false
            } else {
                // Smoothly damp and settle flat (or flush upright for 3D blocks unless FlatBlocks is on)
                val settleTarget = if (isBlock && !flatBlocks) 0f else nearestQuarterTurn(phys.pitch)
                val tiltTarget = if (isBlock && flatBlocks) phys.settleTilt else phys.settleTilt * 0.22f
                if (!phys.wasOnGround) {
                    // Refresh tiny natural landing imperfection when touching down
                    phys.settleTilt = hashUnit((entity?.id ?: 7) * 43 + state.seed) * bounceTilt
                    phys.wasOnGround = true
                }
                val alpha = (dt * 11.5f).coerceIn(0f, 1f)
                phys.pitch = lerpAngle(phys.pitch, settleTarget, alpha)
                phys.roll = lerpAngle(phys.roll, tiltTarget, alpha)
            }

            pitchDeg = phys.pitch
            rollDeg = phys.roll
            yawDeg = if (scatterYaw) phys.yaw else 0f
        } else if (isBlock && !flatBlocks) {
            pitchDeg = 0f
        }

        poseStack.pushPose()

        // Ground contact height: eliminate vanilla bob/hover and rest directly on block surface
        val baseLift = if (isBlock && !flatBlocks) {
            modelMinY + groundOffset
        } else {
            val flatLift = abs(sin(pitchDeg * Mth.DEG_TO_RAD)) * modelHalfZ
            val standLift = abs(cos(pitchDeg * Mth.DEG_TO_RAD)) * modelMinY
            (flatLift + standLift) + groundOffset
        }
        poseStack.translate(0.0f, baseLift + extraY, 0.0f)

        if (yawDeg != 0f) {
            poseStack.rotateDegrees(Axis.YP, yawDeg)
        }
        poseStack.rotateDegrees(Axis.XP, pitchDeg)
        if (abs(rollDeg) > 0.01f) {
            poseStack.rotateDegrees(Axis.ZP, rollDeg)
        }

        // Slight organic horizontal stagger for stacked items when lying flat
        if (stackSpread && state.count > 1 && !(isBlock && !flatBlocks)) {
            val shift = (hashUnit(state.seed * 7 + 1) * 0.012f)
            poseStack.translate(shift, -shift * 0.5f, 0.0f)
        }

        ItemEntityRenderer.submitMultipleFromCount(
            poseStack,
            submitNodeCollector,
            state.lightCoords,
            state,
            random,
            boundingBox,
        )
        poseStack.popPose()
    }
}
