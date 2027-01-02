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
package net.ccbluex.liquidbounce.features.module.modules.render.camerashake

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.util.Mth
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Realistic, physically modeled first-person camera shake (`第一人称镜头摇晃`).
 *
 * Combines:
 * - Organic multi-octave respiratory & handheld Perlin micro-sway,
 * - Asymmetric biomechanical footstep gait (figure-8 head bob, hip/neck roll & heel-strike nod),
 * - Second-order spring-damper yaw/pitch turn banking & strafe leaning,
 * - Physical impulses for landing knee-compression, jump lift, melee swing recoil & hurt trauma.
 *
 * Purely view-matrix visual (`PoseStack` on `renderLevel` & `renderItemInHand`); never alters
 * server rotations, raycasts, or combat aiming.
 */
object ModuleCameraShake : ClientModule(
    name = "CameraShake",
    category = ModuleCategories.RENDER,
    aliases = listOf("FirstPersonShake", "Bodycam", "RealisticCamera", "镜头摇晃", "第一人称摇晃"),
) {

    enum class StylePreset(
        override val tag: String,
        val breathMul: Float,
        val noiseMul: Float,
        val stepMul: Float,
        val turnMul: Float,
        val impactMul: Float,
        val freqMul: Float,
    ) : Tagged {
        REALISTIC("Realistic", 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f),
        BODYCAM("Bodycam", 1.15f, 1.85f, 1.35f, 1.45f, 1.40f, 1.22f),
        CINEMATIC("Cinematic", 1.25f, 0.85f, 0.72f, 1.20f, 0.80f, 0.72f),
        SUBTLE("Subtle", 0.55f, 0.45f, 0.55f, 0.60f, 0.55f, 0.95f),
    }

    val preset by enumChoice("Preset", StylePreset.REALISTIC)
    val masterIntensity by float("Intensity", 100f, 0f..250f, "%")
    val rotationStrength by float("RotationShake", 100f, 0f..200f, "%")
    val positionStrength by float("PositionShake", 100f, 0f..200f, "%")

    val breathing by float("Breathing", 100f, 0f..200f, "%")
    val handheldNoise by float("HandheldNoise", 75f, 0f..200f, "%")
    val footstepShake by float("FootstepShake", 100f, 0f..250f, "%")
    val sprintMultiplier by float("SprintMultiplier", 1.45f, 1.0f..2.5f, "x")
    val sneakMultiplier by float("SneakMultiplier", 0.45f, 0.1f..1.0f, "x")

    val turnRoll by float("TurnRoll", 100f, 0f..250f, "%")
    val strafeTilt by float("StrafeTilt", 100f, 0f..250f, "%")
    val landingImpact by float("LandingImpact", 115f, 0f..250f, "%")
    val jumpImpulse by float("JumpImpulse", 90f, 0f..200f, "%")
    val attackRecoil by float("AttackRecoil", 85f, 0f..200f, "%")
    val damageTrauma by float("DamageTrauma", 100f, 0f..250f, "%")

    val smoothness by float("Smoothness", 11.0f, 2.0f..24.0f)
    val replaceVanillaBob by boolean("ReplaceVanillaBob", true)
    val onlyFirstPerson by boolean("OnlyFirstPerson", true)
    val affectHand by boolean("AffectHand", true)
    val handFollowScale by float("HandFollowScale", 65f, 0f..150f, "%")
        .visibleWhen { affectHand }

    override val tag: String
        get() = preset.tag

    // --- Frame-rate independent continuous state ---
    private var lastFrameNs = 0L
    private var elapsedSec = 0.0
    private var gaitPhase = 0.0
    private var smoothSpeed = 0f
    private var smoothStrafe = 0f

    // Previous look angles for angular velocity banking
    private var hasPrevLook = false
    private var prevYaw = 0f
    private var prevPitch = 0f
    private var smoothYawVel = 0f
    private var smoothPitchVel = 0f

    // Second-order spring-damper states (position & velocity) for organic physical rebounds
    private var landingDipPos = 0f
    private var landingDipVel = 0f
    private var pitchImpulsePos = 0f
    private var pitchImpulseVel = 0f
    private var rollImpulsePos = 0f
    private var rollImpulseVel = 0f
    private var trauma = 0f

    // Tick-tracked airborne velocity for authentic landing knee-compression
    private var wasOnGround = true
    private var minAirborneVy = 0.0
    private var lastHurtTime = 0
    private var lastSwingTick = false

    // Cached current-frame output so renderItemInHand reuses exact synchronized motion
    private var frameTx = 0f
    private var frameTy = 0f
    private var frameTz = 0f
    private var framePitch = 0f
    private var frameYaw = 0f
    private var frameRoll = 0f
    private var frameActive = false

    override fun onEnabled() {
        resetState()
    }

    override fun onDisabled() {
        resetState()
    }

    private fun resetState() {
        lastFrameNs = 0L
        hasPrevLook = false
        smoothSpeed = 0f
        smoothStrafe = 0f
        smoothYawVel = 0f
        smoothPitchVel = 0f
        landingDipPos = 0f
        landingDipVel = 0f
        pitchImpulsePos = 0f
        pitchImpulseVel = 0f
        rollImpulsePos = 0f
        rollImpulseVel = 0f
        trauma = 0f
        frameActive = false
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        resetState()
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> {
        triggerAttackImpulse(1.0f)
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val player = mc.player ?: return@handler
        val vy = player.deltaMovement.y
        val onGround = player.onGround()

        if (!onGround) {
            if (vy < minAirborneVy) {
                minAirborneVy = vy
            }
            if (wasOnGround && vy > 0.22) {
                // Jump takeoff upward lift + slight backward head nod
                val jScale = (jumpImpulse / 100f) * preset.impactMul * (masterIntensity / 100f)
                landingDipVel += 0.55f * jScale
                pitchImpulseVel -= 14.0f * jScale
            }
        } else if (!wasOnGround) {
            // Touchdown impact proportional to downward terminal speed
            val impactSpeed = (-minAirborneVy).toFloat().coerceIn(0.08f, 1.65f)
            if (impactSpeed > 0.10f) {
                val lScale = (landingImpact / 100f) * preset.impactMul * (masterIntensity / 100f)
                val strength = Mth.clamp((impactSpeed - 0.08f) * 1.15f, 0f, 1.8f) * lScale
                landingDipVel -= 1.55f * strength
                pitchImpulseVel += 28.0f * strength
                rollImpulseVel += (if ((elapsedSec * 10.0).toInt() % 2 == 0) 1f else -1f) * 10.5f * strength
                trauma = min(1.0f, trauma + 0.24f * strength)
            }
            minAirborneVy = 0.0
        }
        wasOnGround = onGround
        if (onGround) minAirborneVy = 0.0

        // Detect melee swing edge even when swinging in air (MC 26.3 SwingState API)
        val currentlySwinging = player.isSwinging
        val swingAnim = player.getSwingAnimation(0.0f)
        val swinging = currentlySwinging && swingAnim <= 0.16f
        if (swinging && !lastSwingTick) {
            triggerAttackImpulse(0.62f)
        }
        lastSwingTick = swinging

        // Detect hurt trauma edge
        if (player.hurtTime > lastHurtTime && player.hurtTime >= 8) {
            val dScale = (damageTrauma / 100f) * preset.impactMul * (masterIntensity / 100f)
            trauma = min(1.25f, trauma + 0.65f * dScale)
            val sign = if (cos(elapsedSec * 17.3) >= 0.0) 1f else -1f
            rollImpulseVel += sign * 34.0f * dScale
            pitchImpulseVel -= 22.0f * dScale
        }
        lastHurtTime = player.hurtTime
    }

    private fun triggerAttackImpulse(scale: Float) {
        val aScale = (attackRecoil / 100f) * preset.impactMul * (masterIntensity / 100f) * scale
        if (aScale <= 0.001f) return
        val side = if (sin(elapsedSec * 13.7) >= 0.0) 1f else -1f
        pitchImpulseVel += 13.5f * aScale
        rollImpulseVel += side * 11.0f * aScale
        trauma = min(1.0f, trauma + 0.12f * aScale)
    }

    @JvmStatic
    fun shouldSuppressVanillaBob(): Boolean =
        running && replaceVanillaBob && (!onlyFirstPerson || mc.options.cameraType.isFirstPerson)

    @JvmStatic
    fun applyToWorld(cameraState: CameraRenderState, bobStack: PoseStack) {
        frameActive = false
        if (!running || masterIntensity <= 0.01f) return
        val player = mc.player ?: return
        if (mc.isPaused) return
        if (onlyFirstPerson && !mc.options.cameraType.isFirstPerson) return
        if (player.isSleeping || player.isSpectator) return

        val nowNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) {
            1.0f / 60.0f
        } else {
            ((nowNs - lastFrameNs) * 1.0e-9f).coerceIn(0.0005f, 0.08f)
        }
        lastFrameNs = nowNs

        val style = preset
        elapsedSec += dt.toDouble() * style.freqMul
        val t = elapsedSec

        val master = masterIntensity / 100f
        val rotMul = (rotationStrength / 100f) * master
        val posMul = (positionStrength / 100f) * master
        val resp = smoothness.coerceIn(2f, 24f)
        val alpha = 1.0f - exp(-resp * dt)

        // 1) Horizontal movement & strafe smoothing
        val vx = player.deltaMovement.x
        val vz = player.deltaMovement.z
        val horizSpeed = hypot(vx, vz).toFloat()
        val groundFactor = if (player.onGround() && !player.isInWater && !player.isFallFlying) 1.0f else 0.18f
        val targetSpeed = (horizSpeed * 20.0f).coerceIn(0f, 9.5f) * groundFactor
        smoothSpeed += (targetSpeed - smoothSpeed) * alpha

        val yawRad = Math.toRadians(player.yRot.toDouble())
        val rightX = -cos(yawRad)
        val rightZ = -sin(yawRad)
        val localRightSpeed = (vx * rightX + vz * rightZ).toFloat() * 20.0f
        smoothStrafe += (localRightSpeed.coerceIn(-7f, 7f) - smoothStrafe) * alpha

        // 2) Continuous look angular velocity for organic turn-banking
        val curYaw = cameraState.entityRenderState.let { player.getViewYRot(cameraState.cameraEntityPartialTicks) }
        val curPitch = player.getViewXRot(cameraState.cameraEntityPartialTicks)
        if (!hasPrevLook) {
            prevYaw = curYaw
            prevPitch = curPitch
            hasPrevLook = true
        }
        val dYaw = Mth.wrapDegrees(curYaw - prevYaw)
        val dPitch = curPitch - prevPitch
        prevYaw = curYaw
        prevPitch = curPitch

        val instYawVel = (dYaw / maxOf(dt, 0.004f)).coerceIn(-520f, 520f)
        val instPitchVel = (dPitch / maxOf(dt, 0.004f)).coerceIn(-420f, 420f)
        val turnAlpha = 1.0f - exp(-resp * 1.15f * dt)
        smoothYawVel += (instYawVel - smoothYawVel) * turnAlpha
        smoothPitchVel += (instPitchVel - smoothPitchVel) * turnAlpha

        // 3) Advance second-order spring-dampers for landing, recoil & trauma
        val omega = 15.5f
        val zeta = 0.62f
        landingDipVel += (-omega * omega * landingDipPos - 2f * zeta * omega * landingDipVel) * dt
        landingDipPos = (landingDipPos + landingDipVel * dt).coerceIn(-0.28f, 0.20f)

        val rotOmega = 18.0f
        val rotZeta = 0.58f
        pitchImpulseVel += (-rotOmega * rotOmega * pitchImpulsePos - 2f * rotZeta * rotOmega * pitchImpulseVel) * dt
        pitchImpulsePos = (pitchImpulsePos + pitchImpulseVel * dt).coerceIn(-12f, 12f)

        rollImpulseVel += (-rotOmega * rotOmega * rollImpulsePos - 2f * rotZeta * rotOmega * rollImpulseVel) * dt
        rollImpulsePos = (rollImpulsePos + rollImpulseVel * dt).coerceIn(-14f, 14f)

        trauma = (trauma - dt * 2.35f).coerceAtLeast(0f)
        val traumaSq = trauma * trauma

        // 4) Breathing + continuous handheld 3-octave Perlin sway
        val breathScale = (breathing / 100f) * style.breathMul
        val breathPitch = (sin(t * 1.55) * 0.26 + sin(t * 0.78 + 1.1) * 0.11).toFloat() * breathScale
        val breathRoll = (cos(t * 1.12 + 0.6) * 0.16).toFloat() * breathScale
        val breathY = (sin(t * 1.55) * 0.0045).toFloat() * breathScale

        val noiseScale = (handheldNoise / 100f) * style.noiseMul * (1.0f + smoothSpeed * 0.14f)
        val nx = fbm1D(t * 1.35 + 11.3)
        val ny = fbm1D(t * 1.48 + 37.9)
        val nz = fbm1D(t * 1.18 + 73.1)
        val handPitch = ny * 0.42f * noiseScale
        val handYaw = nx * 0.36f * noiseScale
        val handRoll = nz * 0.55f * noiseScale

        // High-frequency trauma shake on damage / heavy impacts
        val trPitch = if (traumaSq > 0.0001f) fbm1D(t * 22.0 + 5.1) * 4.2f * traumaSq else 0f
        val trYaw = if (traumaSq > 0.0001f) fbm1D(t * 20.5 + 19.7) * 3.6f * traumaSq else 0f
        val trRoll = if (traumaSq > 0.0001f) fbm1D(t * 24.0 + 41.3) * 6.5f * traumaSq else 0f

        // 5) Biomechanical asymmetric footstep stride (figure-8 + heel strike)
        val stanceMul = when {
            player.isCrouching -> sneakMultiplier
            player.isSprinting -> sprintMultiplier
            else -> 1.0f
        }
        val stepNorm = (smoothSpeed / 4.32f).coerceIn(0f, 1.65f)
        val strideFreq = (1.65 + smoothSpeed * 0.46) * (if (player.isCrouching) 0.76 else 1.0)
        gaitPhase += dt.toDouble() * strideFreq * Math.PI * 2.0

        val stepAmp = (footstepShake / 100f) * style.stepMul * stepNorm * stanceMul
        // Left/right hip sway at 1x stride, vertical bounce & heel-strike nod at 2x stride
        val s1 = sin(gaitPhase).toFloat()
        val c1 = cos(gaitPhase).toFloat()
        val s2 = sin(gaitPhase * 2.0 - 0.35).toFloat()
        val heelStrike = maxOf(0f, -cos(gaitPhase * 2.0).toFloat())

        val stepX = s1 * 0.032f * stepAmp
        val stepY = (-abs(c1) * 0.038f - heelStrike * 0.012f) * stepAmp
        val stepPitch = (s2 * 0.68f + heelStrike * 0.52f) * stepAmp
        val stepYaw = c1 * 0.38f * stepAmp
        val stepRoll = s1 * 1.35f * stepAmp

        // 6) Turn banking & strafe tilt
        val turnBankRoll = (-smoothYawVel * 0.0085f).coerceIn(-3.8f, 3.8f) * (turnRoll / 100f) * style.turnMul
        val turnBankPitch = (smoothPitchVel * 0.0032f).coerceIn(-1.6f, 1.6f) * (turnRoll / 100f) * style.turnMul
        val strafeRoll = (-smoothStrafe * 0.36f).coerceIn(-2.8f, 2.8f) * (strafeTilt / 100f) * style.turnMul

        // 7) Combine final camera offsets
        frameTx = (stepX + nx * 0.004f * noiseScale) * posMul
        frameTy = (breathY + stepY + landingDipPos) * posMul
        frameTz = (abs(s1) * 0.008f * stepAmp) * posMul

        framePitch = (breathPitch + handPitch + stepPitch + turnBankPitch + pitchImpulsePos + trPitch) * rotMul
        frameYaw = (handYaw + stepYaw + trYaw) * rotMul
        frameRoll = (breathRoll + handRoll + stepRoll + turnBankRoll + strafeRoll + rollImpulsePos + trRoll) * rotMul
        frameActive = true

        bobStack.translate(frameTx, frameTy, frameTz)
        bobStack.rotateDegrees(Axis.ZP, frameRoll)
        bobStack.rotateDegrees(Axis.XP, framePitch)
        bobStack.rotateDegrees(Axis.YP, frameYaw)
    }

    @JvmStatic
    fun applyToHand(poseStack: PoseStack) {
        if (!frameActive || !affectHand) return
        val k = (handFollowScale / 100f).coerceIn(0f, 1.5f)
        if (k <= 0.001f) return
        poseStack.translate(frameTx * 0.55f * k, frameTy * 0.62f * k, frameTz * 0.45f * k)
        poseStack.rotateDegrees(Axis.ZP, frameRoll * 0.52f * k)
        poseStack.rotateDegrees(Axis.XP, framePitch * 0.48f * k)
        poseStack.rotateDegrees(Axis.YP, frameYaw * 0.50f * k)
    }

    private fun hash1(n: Int): Float {
        var x = n
        x = (x shl 13) xor x
        val m = (x * (x * x * 15731 + 789221) + 1376312589) and 0x7fffffff
        return 1.0f - m / 1073741824.0f
    }

    private fun valueNoise1D(x: Double): Float {
        val xi = Mth.floor(x)
        val f = (x - xi).toFloat()
        val u = f * f * (3.0f - 2.0f * f)
        return Mth.lerp(u, hash1(xi), hash1(xi + 1))
    }

    private fun fbm1D(x: Double): Float =
        valueNoise1D(x) * 0.58f + valueNoise1D(x * 2.13 + 17.7) * 0.29f + valueNoise1D(x * 4.31 + 53.2) * 0.13f

}
