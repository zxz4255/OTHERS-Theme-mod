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
package net.ccbluex.liquidbounce.features.module.modules.render.pharos

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferBuilder
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTextureView
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap
import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.PlayerJumpEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleHitAfterimage
import net.ccbluex.liquidbounce.features.module.modules.render.esp.ModuleESP
import net.ccbluex.liquidbounce.features.module.modules.render.esp.modes.EspGlowMode
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.bindAndDraw
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.toMeshDraw
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.render.begin
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.CameraType
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import org.joml.Matrix4f
import org.joml.Matrix4fc
import org.joml.Quaternionf
import org.joml.Vector3f
import org.joml.Vector4f
import java.util.Optional
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Unified GPU Soft Highlight Glare (`柔和高光散光`) & 3D Combat/Jump FX Renderer (`pharos1.mp4` 100% Match).
 *
 * Shared across:
 * - [ModulePharosLightFX] (full atmospheric lighting + godrays + combat/jump FX)
 * - [net.ccbluex.liquidbounce.features.module.modules.render.jumpeffect.modes.JumpEffectPharos] (`JumpEffect` Pharos mode)
 * - [net.ccbluex.liquidbounce.features.module.modules.render.hitfx.ModuleHitFX] (`HitFX` Pharos particle)
 * - [EspGlowMode] (`ESP` Pharos target lock `[ ]` reticle)
 *
 * Architecture:
 * 1. Zero-allocation SoA particle/wave/burst pools (`FloatArray`).
 * 2. Offscreen `fxEmissionTarget` (`RGBA8_UNORM`, `useDepth = false`, HDR boost in `.a`) with analytical
 *    soft-particle Reversed-Z depth feathering against `mainTarget.depthTextureView` (zero `copyDepthFrom`).
 * 3. 4-Level Dual-Kawase Downsample (`1/2 -> 1/4 -> 1/8 -> 1/16`) + 3-Level 8-Tap Tent Upsample (`1/8 -> 1/4 -> 1/2`)
 *    composited with a silky `1.0 - exp(-x)` highlight shoulder.
 */
object PharosLightFXRenderer : EventListener {

    private const val MAX_SPARKS = 512
    private const val MAX_WAVES = 32
    private const val MAX_BURSTS = 32

    // --- SoA Soft Hit Motes / Micro-Glints (`Mode 1`) ---
    private val sparkX = FloatArray(MAX_SPARKS)
    private val sparkY = FloatArray(MAX_SPARKS)
    private val sparkZ = FloatArray(MAX_SPARKS)
    private val sparkVx = FloatArray(MAX_SPARKS)
    private val sparkVy = FloatArray(MAX_SPARKS)
    private val sparkVz = FloatArray(MAX_SPARKS)
    private val sparkAge = FloatArray(MAX_SPARKS)
    private val sparkMaxLife = FloatArray(MAX_SPARKS)
    private val sparkSize = FloatArray(MAX_SPARKS)
    private val sparkColorR = FloatArray(MAX_SPARKS)
    private val sparkColorG = FloatArray(MAX_SPARKS)
    private val sparkColorB = FloatArray(MAX_SPARKS)
    private var sparkCount = 0

    // --- SoA Expanding Ground Jump Waves (`Mode 2`) ---
    private val waveX = FloatArray(MAX_WAVES)
    private val waveY = FloatArray(MAX_WAVES)
    private val waveZ = FloatArray(MAX_WAVES)
    private val waveAge = FloatArray(MAX_WAVES)
    private val waveMaxLife = FloatArray(MAX_WAVES)
    private val waveMaxRadius = FloatArray(MAX_WAVES)
    private val waveGlare = FloatArray(MAX_WAVES)
    private val waveRespectDepth = BooleanArray(MAX_WAVES)
    private val waveColorR = FloatArray(MAX_WAVES)
    private val waveColorG = FloatArray(MAX_WAVES)
    private val waveColorB = FloatArray(MAX_WAVES)
    private var waveCount = 0

    // --- SoA Radial Chest Hit Impact Highlight Glare Flashes (`Mode 3`) ---
    private val burstX = FloatArray(MAX_BURSTS)
    private val burstY = FloatArray(MAX_BURSTS)
    private val burstZ = FloatArray(MAX_BURSTS)
    private val burstAge = FloatArray(MAX_BURSTS)
    private val burstMaxLife = FloatArray(MAX_BURSTS)
    private val burstStartRadius = FloatArray(MAX_BURSTS)
    private val burstEndRadius = FloatArray(MAX_BURSTS)
    private val burstGlare = FloatArray(MAX_BURSTS)
    private val burstColorR = FloatArray(MAX_BURSTS)
    private val burstColorG = FloatArray(MAX_BURSTS)
    private val burstColorB = FloatArray(MAX_BURSTS)
    private var burstCount = 0

    // --- Target Lock & Deduplication State ---
    private var lockedTargetId: Int = -1
    private var lockedAtNs: Long = 0L
    private var lastHitPulseNs: Long = 0L
    private var lastSimTimeNs: Long = 0L
    private val startTimeNs: Long = System.nanoTime()
    private val prevHurtTimes = Int2IntOpenHashMap()
    private val lastHitSpawnMsByEntity = Int2LongOpenHashMap()
    private var lastJumpSpawnMs: Long = 0L

    // --- GPU Render Targets ---
    private val sceneCopyTarget = LazyRenderTargetHolder("lb_pharos_scene_copy", useDepth = false)
    private val fxEmissionTarget = LazyRenderTargetHolder("lb_pharos_fx_emission", useDepth = false)
    private val downHalf = LazyRenderTargetHolder("lb_pharos_down_half", useDepth = false)
    private val downQuarter = LazyRenderTargetHolder("lb_pharos_down_quarter", useDepth = false)
    private val downEighth = LazyRenderTargetHolder("lb_pharos_down_eighth", useDepth = false)
    private val downSixteenth = LazyRenderTargetHolder("lb_pharos_down_sixteenth", useDepth = false)
    private val upEighth = LazyRenderTargetHolder("lb_pharos_up_eighth", useDepth = false)
    private val upQuarter = LazyRenderTargetHolder("lb_pharos_up_quarter", useDepth = false)
    private val upHalf = LazyRenderTargetHolder("lb_pharos_up_half", useDepth = false)

    // --- Ring Buffers & Reusable Scratch ---
    private var fxDepthRing: MappableRingBuffer? = null
    private var fxNoDepthRing: MappableRingBuffer? = null
    private var extractRing: MappableRingBuffer? = null
    private var kawaseRings: Array<MappableRingBuffer>? = null
    private var fxTargetDirty: Boolean = true
    private var fxTargetLastW: Int = 0
    private var fxTargetLastH: Int = 0

    private var depthQuadBuilder: ByteBufferBuilder? = null
    private var noDepthQuadBuilder: ByteBufferBuilder? = null

    private val viewRotMat = Matrix4f()
    private val vpMat = Matrix4f()
    private val camRight = Vector3f()
    private val camUp = Vector3f()
    private val invCamQuat = Quaternionf()
    private val tmpSunClip = Vector4f()

    private fun isEspReticleActive(): Boolean =
        ModuleESP.running && EspGlowMode.running && EspGlowMode.pharosGlow && EspGlowMode.targetReticle

    override val running: Boolean
        get() = ModulePharosLightFX.running ||
            waveCount > 0 ||
            burstCount > 0 ||
            sparkCount > 0 ||
            isEspReticleActive()

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        clearState()
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        val target = event.entity
        if (target is LivingEntity && target !== mc.player && target !is ArmorStand && target.isAlive) {
            lockedTargetId = target.id
            lockedAtNs = System.nanoTime()
            if (ModulePharosLightFX.running) {
                onPharosLightFXHit(target)
            }
        }
    }

    @Suppress("unused")
    private val jumpHandler = handler<PlayerJumpEvent> {
        if (!ModulePharosLightFX.running || !ModulePharosLightFX.jumpWave) return@handler
        val player = mc.player ?: return@handler
        spawnExternalJumpWave(
            x = player.x,
            y = player.y,
            z = player.z,
            maxRadius = ModulePharosLightFX.jumpWaveRadius,
            durationSec = ModulePharosLightFX.jumpWaveDuration,
            glareScale = 1.22f,
            primaryColor = ModulePharosLightFX.primaryColor,
            accentColor = ModulePharosLightFX.accentColor,
            respectDepth = true,
        )
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val level = mc.level ?: return@handler
        val player = mc.player ?: return@handler
        val trackReticleOrHit = ModulePharosLightFX.running || isEspReticleActive()
        if (!trackReticleOrHit) {
            prevHurtTimes.clear()
            return@handler
        }

        val maxDistSq = (ModulePharosLightFX.reticleRange * ModulePharosLightFX.reticleRange).toDouble()
        val trackDistSq = maxDistSq * 2.25

        for (entity in level.entitiesForRendering()) {
            if (entity !is LivingEntity || entity === player || entity is ArmorStand || !entity.isAlive) continue
            val distSq = entity.distanceToSqr(player)
            if (distSq > trackDistSq) continue

            val hurt = entity.hurtTime
            val prev = prevHurtTimes.put(entity.id, hurt)
            if (hurt > 0 && hurt > prev && distSq <= maxDistSq) {
                if (lockedTargetId == entity.id || lockedTargetId == -1) {
                    lockedTargetId = entity.id
                    lockedAtNs = System.nanoTime()
                }
                lastHitPulseNs = System.nanoTime()
                if (ModulePharosLightFX.running) {
                    onPharosLightFXHit(entity)
                }
            }
        }

        if (prevHurtTimes.size > 256) {
            prevHurtTimes.int2IntEntrySet().removeIf { level.getEntity(it.intKey) == null }
        }
        if (lastHitSpawnMsByEntity.size > 256) {
            lastHitSpawnMsByEntity.int2LongEntrySet().removeIf { level.getEntity(it.intKey) == null }
        }
    }

    private fun onPharosLightFXHit(target: LivingEntity) {
        spawnHitBurstInternal(
            target = target,
            spawnFlash = ModulePharosLightFX.hitImpactGlare,
            spawnSparks = ModulePharosLightFX.hitSparks,
            sparkCountReq = ModulePharosLightFX.sparkCount,
            sparkScaleBase = ModulePharosLightFX.sparkScale,
            glareScale = 1.25f,
            primaryColor = ModulePharosLightFX.primaryColor,
            accentColor = ModulePharosLightFX.accentColor,
        )
        if (ModulePharosLightFX.hitAfterimage) {
            ModuleHitAfterimage.triggerExternalPharosSnapshot(target)
        }
    }

    /**
     * Public entry point called by [net.ccbluex.liquidbounce.features.module.modules.render.hitfx.ModuleHitFX]
     * (`Particle.PHAROS`). Deduplicated per entity within 65ms so simultaneous modules never double-spawn.
     */
    fun spawnExternalHitBurst(
        target: LivingEntity,
        glareScale: Float,
        primaryColor: Color4b,
    ) {
        lockedTargetId = target.id
        lockedAtNs = System.nanoTime()
        lastHitPulseNs = lockedAtNs
        val accent = Color4b(250, 174, 240, 255)
        spawnHitBurstInternal(
            target = target,
            spawnFlash = true,
            spawnSparks = true,
            sparkCountReq = 14,
            sparkScaleBase = 0.24f,
            glareScale = glareScale,
            primaryColor = primaryColor,
            accentColor = accent,
        )
    }

    private fun spawnHitBurstInternal(
        target: LivingEntity,
        spawnFlash: Boolean,
        spawnSparks: Boolean,
        sparkCountReq: Int,
        sparkScaleBase: Float,
        glareScale: Float,
        primaryColor: Color4b,
        accentColor: Color4b,
    ) {
        val nowMs = System.currentTimeMillis()
        val prevMs = lastHitSpawnMsByEntity.get(target.id)
        if (prevMs != 0L && nowMs - prevMs < 65L) {
            return
        }
        lastHitSpawnMsByEntity.put(target.id, nowMs)
        lastHitPulseNs = System.nanoTime()

        val cx = target.x.toFloat()
        val cy = (target.y + target.bbHeight * 0.56).toFloat()
        val cz = target.z.toFloat()

        val pR = (primaryColor.r and 0xFF) / 255f
        val pG = (primaryColor.g and 0xFF) / 255f
        val pB = (primaryColor.b and 0xFF) / 255f
        val aR = (accentColor.r and 0xFF) / 255f
        val aG = (accentColor.g and 0xFF) / 255f
        val aB = (accentColor.b and 0xFF) / 255f

        if (spawnFlash) {
            val bIdx = if (burstCount < MAX_BURSTS) {
                burstCount++
            } else {
                0
            }
            burstX[bIdx] = cx
            burstY[bIdx] = cy
            burstZ[bIdx] = cz
            burstAge[bIdx] = 0f
            burstMaxLife[bIdx] = 0.26f
            burstStartRadius[bIdx] = (target.bbWidth * 0.55f).coerceIn(0.32f, 0.75f)
            burstEndRadius[bIdx] = (target.bbHeight * 0.72f).coerceIn(0.95f, 1.85f)
            burstGlare[bIdx] = glareScale.coerceIn(0.2f, 3.0f)
            burstColorR[bIdx] = (pR * 0.55f + aR * 0.45f).coerceIn(0f, 1f)
            burstColorG[bIdx] = (pG * 0.55f + aG * 0.45f).coerceIn(0f, 1f)
            burstColorB[bIdx] = (pB * 0.55f + aB * 0.45f).coerceIn(0f, 1f)
        }

        if (spawnSparks) {
            val count = sparkCountReq.coerceIn(2, 32)
            for (i in 0 until count) {
                if (sparkCount >= MAX_SPARKS) break
                val idx = sparkCount++

                val theta = Random.nextFloat() * (2.0f * PI.toFloat())
                val u = Random.nextFloat() * 2.0f - 1.0f
                val horiz = sqrt((1.0f - u * u).coerceAtLeast(0.0f))
                val speed = 1.9f + Random.nextFloat() * 3.4f

                sparkX[idx] = cx + (Random.nextFloat() - 0.5f) * target.bbWidth * 0.48f
                sparkY[idx] = cy + (Random.nextFloat() - 0.5f) * target.bbHeight * 0.40f
                sparkZ[idx] = cz + (Random.nextFloat() - 0.5f) * target.bbWidth * 0.48f

                sparkVx[idx] = cos(theta) * horiz * speed
                sparkVy[idx] = u * speed * 0.72f + 1.05f
                sparkVz[idx] = sin(theta) * horiz * speed

                sparkAge[idx] = 0.0f
                sparkMaxLife[idx] = 0.30f + Random.nextFloat() * 0.28f
                sparkSize[idx] = sparkScaleBase * (0.68f + Random.nextFloat() * 0.65f)

                val mixT = Random.nextFloat()
                val whiteLift = if (i % 3 == 0) 0.35f else 0.08f
                sparkColorR[idx] = Mth.lerp(whiteLift, pR + (aR - pR) * mixT, 1.0f)
                sparkColorG[idx] = Mth.lerp(whiteLift, pG + (aG - pG) * mixT, 0.96f)
                sparkColorB[idx] = Mth.lerp(whiteLift, pB + (aB - pB) * mixT, 1.0f)
            }
        }
    }

    /**
     * Spawns an expanding `pharos1.mp4` ground shockwave (`jump_seq_167s.jpg` & `jump_seq_76s.jpg`).
     * Deduplicated within 60ms so `JumpEffectPharos` and `ModulePharosLightFX` never double-spawn.
     */
    fun spawnExternalJumpWave(
        x: Double,
        y: Double,
        z: Double,
        maxRadius: Float,
        durationSec: Float,
        glareScale: Float,
        primaryColor: Color4b,
        accentColor: Color4b,
        respectDepth: Boolean,
    ) {
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastJumpSpawnMs < 60L) {
            return
        }
        lastJumpSpawnMs = nowMs

        val idx = if (waveCount < MAX_WAVES) {
            waveCount++
        } else {
            0
        }
        waveX[idx] = x.toFloat()
        waveY[idx] = (y + 0.028).toFloat()
        waveZ[idx] = z.toFloat()
        waveAge[idx] = 0.0f
        waveMaxLife[idx] = durationSec.coerceIn(0.30f, 3.0f)
        waveMaxRadius[idx] = maxRadius.coerceIn(0.6f, 5.0f)
        waveGlare[idx] = glareScale.coerceIn(0.2f, 3.0f)
        waveRespectDepth[idx] = respectDepth

        val pR = (primaryColor.r and 0xFF) / 255f
        val pG = (primaryColor.g and 0xFF) / 255f
        val pB = (primaryColor.b and 0xFF) / 255f
        val aR = (accentColor.r and 0xFF) / 255f
        val aG = (accentColor.g and 0xFF) / 255f
        val aB = (accentColor.b and 0xFF) / 255f
        waveColorR[idx] = (pR * 0.62f + aR * 0.38f).coerceIn(0f, 1f)
        waveColorG[idx] = (pG * 0.62f + aG * 0.38f).coerceIn(0f, 1f)
        waveColorB[idx] = (pB * 0.62f + aB * 0.38f).coerceIn(0f, 1f)
    }

    private fun stepSimulation(nowNs: Long) {
        val dt = if (lastSimTimeNs == 0L) {
            1.0f / 60.0f
        } else {
            ((nowNs - lastSimTimeNs).toDouble() * 1.0e-9).toFloat().coerceIn(0.0f, 0.1f)
        }
        lastSimTimeNs = nowNs
        if (dt <= 0.0f) return

        // Step soft sparks with silky aerodynamic drag
        val drag = 0.055f.pow(dt)
        var s = 0
        while (s < sparkCount) {
            val newAge = sparkAge[s] + dt
            if (newAge >= sparkMaxLife[s]) {
                val last = --sparkCount
                if (s != last) {
                    sparkX[s] = sparkX[last]; sparkY[s] = sparkY[last]; sparkZ[s] = sparkZ[last]
                    sparkVx[s] = sparkVx[last]; sparkVy[s] = sparkVy[last]; sparkVz[s] = sparkVz[last]
                    sparkAge[s] = sparkAge[last]; sparkMaxLife[s] = sparkMaxLife[last]
                    sparkSize[s] = sparkSize[last]
                    sparkColorR[s] = sparkColorR[last]; sparkColorG[s] = sparkColorG[last]; sparkColorB[s] = sparkColorB[last]
                }
                continue
            }
            sparkAge[s] = newAge
            sparkX[s] += sparkVx[s] * dt
            sparkY[s] += sparkVy[s] * dt
            sparkZ[s] += sparkVz[s] * dt
            sparkVx[s] *= drag
            sparkVy[s] = sparkVy[s] * drag - 1.85f * dt
            sparkVz[s] *= drag
            s++
        }

        // Step radial chest hit glare bursts
        var b = 0
        while (b < burstCount) {
            val newAge = burstAge[b] + dt
            if (newAge >= burstMaxLife[b]) {
                val last = --burstCount
                if (b != last) {
                    burstX[b] = burstX[last]; burstY[b] = burstY[last]; burstZ[b] = burstZ[last]
                    burstAge[b] = burstAge[last]; burstMaxLife[b] = burstMaxLife[last]
                    burstStartRadius[b] = burstStartRadius[last]; burstEndRadius[b] = burstEndRadius[last]
                    burstGlare[b] = burstGlare[last]
                    burstColorR[b] = burstColorR[last]; burstColorG[b] = burstColorG[last]; burstColorB[b] = burstColorB[last]
                }
                continue
            }
            burstAge[b] = newAge
            b++
        }

        // Step ground jump waves
        var w = 0
        while (w < waveCount) {
            val newAge = waveAge[w] + dt
            if (newAge >= waveMaxLife[w]) {
                val last = --waveCount
                if (w != last) {
                    waveX[w] = waveX[last]; waveY[w] = waveY[last]; waveZ[w] = waveZ[last]
                    waveAge[w] = waveAge[last]; waveMaxLife[w] = waveMaxLife[last]
                    waveMaxRadius[w] = waveMaxRadius[last]; waveGlare[w] = waveGlare[last]
                    waveRespectDepth[w] = waveRespectDepth[last]
                    waveColorR[w] = waveColorR[last]; waveColorG[w] = waveColorG[last]; waveColorB[w] = waveColorB[last]
                }
                continue
            }
            waveAge[w] = newAge
            w++
        }
    }

    private fun resolveTargetEntity(nowNs: Long): LivingEntity? {
        val wantReticle = (ModulePharosLightFX.running && ModulePharosLightFX.targetReticle) || isEspReticleActive()
        if (!wantReticle) return null

        val level = mc.level ?: return null
        val player = mc.player ?: return null
        val maxRange = if (ModulePharosLightFX.running) ModulePharosLightFX.reticleRange else 12.0f
        val maxDistSq = (maxRange * maxRange).toDouble()

        val crosshair = mc.crosshairPickEntity
        if (crosshair is LivingEntity && crosshair !== player && crosshair !is ArmorStand && crosshair.isAlive) {
            if (crosshair.distanceToSqr(player) <= maxDistSq) {
                lockedTargetId = crosshair.id
                lockedAtNs = nowNs
                return crosshair
            }
        }

        if (lockedTargetId != -1) {
            val ageSec = (nowNs - lockedAtNs).toDouble() * 1.0e-9
            if (ageSec <= 3.6) {
                val ent = level.getEntity(lockedTargetId)
                if (ent is LivingEntity && ent !== player && ent.isAlive && ent.distanceToSqr(player) <= maxDistSq) {
                    return ent
                }
            }
            lockedTargetId = -1
        }
        return null
    }

    @JvmStatic
    fun requiresConsistentWorldDepth(): Boolean = running

    @JvmStatic
    fun closeResources() {
        reset()
    }

    @JvmStatic
    fun render(
        cameraState: CameraRenderState,
        worldProjection: Matrix4fc,
        mainTarget: RenderTarget,
        partialTicks: Float,
    ) {
        if (mc.level == null || mc.player == null) return

        val nowNs = System.nanoTime()
        stepSimulation(nowNs)

        val targetEntity = resolveTargetEntity(nowNs)
        val lightModActive = ModulePharosLightFX.running
        val hasAny3dFx = waveCount > 0 || burstCount > 0 || sparkCount > 0 || targetEntity != null

        if (!lightModActive && !hasAny3dFx) {
            return
        }

        val fullW = mainTarget.width
        val fullH = mainTarget.height
        if (fullW <= 4 || fullH <= 4) return

        val depthView = mainTarget.depthTextureView ?: return

        val prim = if (lightModActive) ModulePharosLightFX.primaryColor else EspGlowMode.glowColor
        val acc = if (lightModActive) ModulePharosLightFX.accentColor else Color4b(248, 162, 236, 255)
        val fxGlareStrength = if (lightModActive) ModulePharosLightFX.bloomStrength.coerceAtLeast(0.85f) else 1.18f
        val worldBloomStrength = if (lightModActive) ModulePharosLightFX.bloomStrength else 0.0f
        val godrayStrength = if (lightModActive) ModulePharosLightFX.godrays else 0.0f
        val atmosphereStrength = if (lightModActive) ModulePharosLightFX.atmosphere else 0.0f
        val vignetteStrength = if (lightModActive) ModulePharosLightFX.vignette else 0.0f
        val spread = if (lightModActive) ModulePharosLightFX.glareSpread else 1.85f

        val hasAnyBloomInput = hasAny3dFx || worldBloomStrength > 0.001f || godrayStrength > 0.001f
        if (!hasAnyBloomInput && atmosphereStrength <= 0.001f && vignetteStrength <= 0.001f) {
            return
        }

        try {
            val fxTarget = fxEmissionTarget.initAndGetNoClear(fullW, fullH)
            if (fxTargetLastW != fullW || fxTargetLastH != fullH) {
                fxTargetLastW = fullW
                fxTargetLastH = fullH
                fxTargetDirty = true
            }

            if (hasAny3dFx || fxTargetDirty) {
                // Clear `fxEmissionTarget` only when 3D FX quads are active or once after becoming idle
                fxTarget.createRenderPass(
                    { "lb_pharos_fx_clear" },
                    Optional.of(Vector4f(0f, 0f, 0f, 0f)),
                    useDepthAttachment = false,
                ).use { /* hardware clear */ }
                fxTargetDirty = hasAny3dFx
            }

            val timeSec = ((nowNs - startTimeNs).toDouble() * 1.0e-9).toFloat()

            // Build exact camera-relative VP matrix matching CameraRenderState
            invCamQuat.set(cameraState.orientation).conjugate()
            viewRotMat.identity().rotate(invCamQuat)
            vpMat.set(worldProjection).mul(viewRotMat)

            cameraState.orientation.transform(1f, 0f, 0f, camRight)
            cameraState.orientation.transform(0f, 1f, 0f, camUp)

            val m22 = worldProjection.m22()
            val m32 = worldProjection.m32()
            val zeroToOne = abs(m22) < 0.25f
            val clipZScale = if (zeroToOne) 1.0f else 2.0f
            val clipZBias = if (zeroToOne) 0.0f else -1.0f
            val reversedZ = if (m32 > 0.0f) 1.0f else 0.0f

            if (hasAny3dFx) {
                render3DWorldQuads(
                    cameraState = cameraState,
                    fxTarget = fxTarget,
                    depthView = depthView,
                    targetEntity = targetEntity,
                    partialTicks = partialTicks,
                    timeSec = timeSec,
                    nowNs = nowNs,
                    invW = 1.0f / fullW.toFloat(),
                    invH = 1.0f / fullH.toFloat(),
                    m22 = m22,
                    m32 = m32,
                    clipZScale = clipZScale,
                    clipZBias = clipZBias,
                    reversedZ = reversedZ,
                )
            }

            val fxEmissionView = fxTarget.colorTextureView ?: return

            // --- 4-Level Dual-Kawase Soft Highlight Dispersion Pyramid (`柔和高光散光`) ---
            val w2 = (fullW / 2).coerceAtLeast(2)
            val h2 = (fullH / 2).coerceAtLeast(2)
            val w4 = (fullW / 4).coerceAtLeast(2)
            val h4 = (fullH / 4).coerceAtLeast(2)

            val sceneCopy = sceneCopyTarget.initAndGetNoClear(fullW, fullH)
            sceneCopy.copyColorFrom(mainTarget)
            val sceneView = sceneCopy.colorTextureView ?: return

            val u4 = upQuarter.initAndGetNoClear(w4, h4)
            val u2 = upHalf.initAndGetNoClear(w2, h2)

            val level = mc.level
            val dayFrac = ((level?.gameTime ?: 6000L) % 24000L).toFloat() / 24000.0f
            val sunAngle = dayFrac * (2.0f * PI.toFloat()) - (PI.toFloat() * 0.5f)
            val sunDirX = cos(sunAngle) * 0.85f
            val sunDirY = abs(sin(sunAngle)).coerceAtLeast(0.32f)
            val sunDirZ = -0.52f
            tmpSunClip.set(sunDirX * 100.0f, sunDirY * 100.0f, sunDirZ * 100.0f, 1.0f)
            vpMat.transform(tmpSunClip)
            val lightUvX: Float
            val lightUvY: Float
            if (tmpSunClip.w > 0.001f) {
                lightUvX = ((tmpSunClip.x / tmpSunClip.w) * 0.5f + 0.5f).coerceIn(-0.35f, 1.35f)
                lightUvY = ((tmpSunClip.y / tmpSunClip.w) * 0.5f + 0.5f).coerceIn(0.15f, 1.25f)
            } else {
                lightUvX = 0.52f
                lightUvY = 0.82f
            }

            // Encode `hasAny3dFx` in sign of `uBloomParams.z` (`0.0f` when entire bloom pyramid is skipped):
            //   > 0  -> 3D FX active (sample FxEmissionSampler + Kawase glare)
            //   < 0  -> 3D FX idle, world bloom/godrays active (skip FxEmissionSampler fetches, keep Kawase glare)
            //   == 0 -> no bloom/glare active at all (skip all 7 Kawase passes + bloom sampler fetches)
            val encodedGlare = when {
                !hasAnyBloomInput -> 0.0f
                hasAny3dFx -> fxGlareStrength.coerceAtLeast(1.0e-4f)
                else -> -fxGlareStrength.coerceAtLeast(1.0e-4f)
            }

            val lightRing = extractRing ?: ClientUniformDefine.PHAROS_LIGHT.createRingBuffer {
                "LB Pharos Light UBO"
            }.also { extractRing = it }
            lightRing.rotate()
            val lightSlice = lightRing.currentBuffer().slice()
            lightSlice.writeStd140 {
                putVec4(1.0f / fullW.toFloat(), 1.0f / fullH.toFloat(), fullW.toFloat() / fullH.toFloat(), timeSec)
                putVec4(ModulePharosLightFX.bloomThreshold, 0.36f, encodedGlare, worldBloomStrength)
                putVec4(lightUvX, lightUvY, godrayStrength, atmosphereStrength)
                putVec4((prim.r and 0xFF) / 255f, (prim.g and 0xFF) / 255f, (prim.b and 0xFF) / 255f, vignetteStrength)
                putVec4((acc.r and 0xFF) / 255f, (acc.g and 0xFF) / 255f, (acc.b and 0xFF) / 255f, reversedZ)
                putVec4(m22, m32, clipZScale, clipZBias)
            }

            val linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            val nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)

            if (hasAnyBloomInput) {
                val w8 = (fullW / 8).coerceAtLeast(2)
                val h8 = (fullH / 8).coerceAtLeast(2)
                val w16 = (fullW / 16).coerceAtLeast(2)
                val h16 = (fullH / 16).coerceAtLeast(2)

                val d2 = downHalf.initAndGetNoClear(w2, h2)
                val d4 = downQuarter.initAndGetNoClear(w4, h4)
                val d8 = downEighth.initAndGetNoClear(w8, h8)
                val d16 = downSixteenth.initAndGetNoClear(w16, h16)
                val u8 = upEighth.initAndGetNoClear(w8, h8)

                // Pass 1: Seed Extract (`1/1 -> 1/2`)
                d2.createRenderPass({ "lb_pharos_extract" }, useDepthAttachment = false).use { pass ->
                    pass.setPipeline(ClientRenderPipelines.PharosLight.BloomExtract)
                    pass.setUniform("SceneSampler", sceneView, linearSampler)
                    pass.setUniform("FxEmissionSampler", fxEmissionView, linearSampler)
                    pass.setUniform("DepthSampler", depthView, nearestSampler)
                    pass.setUniform(ClientUniformDefine.PHAROS_LIGHT.uboName, lightSlice)
                    pass.draw(3, 1, 0, 0)
                }

                // Passes 2..7: 4-Level Dual-Kawase Pyramid (`1/2 -> 1/4 -> 1/8 -> 1/16 -> 1/8 -> 1/4 -> 1/2`)
                val rings = kawaseRings ?: Array(6) { idx ->
                    ClientUniformDefine.KAWASE_BLUR_PASS.createRingBuffer { "LB Pharos Kawase $idx UBO" }
                }.also { kawaseRings = it }

                val downSpread = spread.coerceIn(0.5f, 3.5f)
                val upSpread = (downSpread * 0.92f).coerceAtLeast(0.5f)

                runKawase(d2, d4, w2, h2, downSpread, false, rings[0], linearSampler, "lb_pharos_down4")
                runKawase(d4, d8, w4, h4, downSpread, false, rings[1], linearSampler, "lb_pharos_down8")
                runKawase(d8, d16, w8, h8, downSpread, false, rings[2], linearSampler, "lb_pharos_down16")
                runKawase(d16, u8, w16, h16, upSpread, true, rings[3], linearSampler, "lb_pharos_up8")
                runKawase(u8, u4, w8, h8, upSpread, true, rings[4], linearSampler, "lb_pharos_up4")
                runKawase(u4, u2, w4, h4, upSpread, true, rings[5], linearSampler, "lb_pharos_up2")
            }

            val bloomNearView = u2.colorTextureView ?: return
            val bloomWideView = u4.colorTextureView ?: return

            // Pass 8: Final Soft Highlight Glare Composite onto `mainTarget`
            mainTarget.createRenderPass({ "lb_pharos_composite" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.PharosLight.Composite)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("FxEmissionSampler", fxEmissionView, linearSampler)
                pass.setUniform("BloomNearSampler", bloomNearView, linearSampler)
                pass.setUniform("BloomWideSampler", bloomWideView, linearSampler)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform(ClientUniformDefine.PHAROS_LIGHT.uboName, lightSlice)
                pass.draw(3, 1, 0, 0)
            }
        } catch (t: Throwable) {
            logger.warn("[PharosLightFX] Render error", t)
        }
    }

    private fun render3DWorldQuads(
        cameraState: CameraRenderState,
        fxTarget: RenderTarget,
        depthView: GpuTextureView,
        targetEntity: LivingEntity?,
        partialTicks: Float,
        timeSec: Float,
        nowNs: Long,
        invW: Float,
        invH: Float,
        m22: Float,
        m32: Float,
        clipZScale: Float,
        clipZBias: Float,
        reversedZ: Float,
    ) {
        val camX = cameraState.pos.x
        val camY = cameraState.pos.y
        val camZ = cameraState.pos.z

        val sinceHitSec = ((nowNs - lastHitPulseNs).toDouble() * 1.0e-9).toFloat()
        val hurtPulse = if (sinceHitSec in 0.0f..0.42f) {
            val u = 1.0f - sinceHitSec / 0.42f
            u * u
        } else {
            0.0f
        }

        val nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
        val throughWallReticle = if (ModulePharosLightFX.running) {
            ModulePharosLightFX.reticleThroughWalls
        } else {
            ModuleESP.throughWalls
        }

        // --- Batch 1: Soft-Particle Reversed-Z Depth-Occluded Quads (`depthTestMode = 1.0f`) ---
        val hasDepthBatch = waveCount > 0 || burstCount > 0 || sparkCount > 0 ||
            (targetEntity != null && !throughWallReticle)

        if (hasDepthBatch) {
            val dBuilder = depthQuadBuilder ?: ByteBufferBuilder(48 * 1024).also { depthQuadBuilder = it }
            val vc = dBuilder.begin(ClientRenderPipelines.PharosLight.FxQuad)

            // 1a. Expanding Ground Jump Waves (`Mode 2`, `UV0.x` in `[7..9]`)
            for (i in 0 until waveCount) {
                if (!waveRespectDepth[i]) continue
                vc.emitJumpWaveQuad(i, camX, camY, camZ)
            }

            // 1b. Radial Chest Hit Impact Highlight Glare Flashes (`Mode 3`, `UV0.x` in `[11..13]`)
            for (i in 0 until burstCount) {
                val t = (burstAge[i] / burstMaxLife[i]).coerceIn(0f, 1f)
                val easeOut = 1.0f - (1.0f - t) * (1.0f - t)
                val radius = Mth.lerp(easeOut, burstStartRadius[i], burstEndRadius[i])
                val fade = ((1.0f - t).pow(1.65f) * (burstGlare[i] * 0.85f).coerceAtMost(1.0f)).coerceIn(0f, 1f)
                if (fade <= 0.004f) continue

                val cx = (burstX[i].toDouble() - camX).toFloat()
                val cy = (burstY[i].toDouble() - camY).toFloat()
                val cz = (burstZ[i].toDouble() - camZ).toFloat()
                vc.emitBillboardQuad(cx, cy, cz, radius, 12.0f, burstColorR[i], burstColorG[i], burstColorB[i], fade)
            }

            // 1c. Soft-Core Luminous Hit Motes / Micro-Glints (`Mode 1`, `UV0.x` in `[3..5]`)
            for (i in 0 until sparkCount) {
                val t = (sparkAge[i] / sparkMaxLife[i]).coerceIn(0f, 1f)
                val fade = (1.0f - t) * (1.0f - t)
                val sz = sparkSize[i] * (0.45f + 0.55f * (1.0f - t * 0.5f))
                if (fade <= 0.005f || sz <= 0.005f) continue

                val sx = (sparkX[i].toDouble() - camX).toFloat()
                val sy = (sparkY[i].toDouble() - camY).toFloat()
                val szPos = (sparkZ[i].toDouble() - camZ).toFloat()
                vc.emitBillboardQuad(sx, sy, szPos, sz, 4.0f, sparkColorR[i], sparkColorG[i], sparkColorB[i], fade)
            }

            // 1d. Target Reticle if `throughWalls == false` (`Mode 0`, `UV0.x` in `[-1..1]`)
            if (targetEntity != null && !throughWallReticle) {
                vc.emitTargetReticleQuad(targetEntity, partialTicks, camX, camY, camZ)
            }

            vc.build()?.use { meshData ->
                val ring = fxDepthRing ?: ClientUniformDefine.PHAROS_FX_QUAD.createRingBuffer {
                    "LB Pharos FxQuad Depth UBO"
                }.also { fxDepthRing = it }
                ring.rotate()
                val slice = ring.currentBuffer().slice()
                writeFxQuadUbo(
                    slice = slice,
                    intensity = 1.28f,
                    timeSec = timeSec,
                    hurtPulse = hurtPulse,
                    invW = invW,
                    invH = invH,
                    m22 = m22,
                    m32 = m32,
                    clipZScale = clipZScale,
                    clipZBias = clipZBias,
                    reversedZ = reversedZ,
                    depthTestMode = 1.0f,
                )

                val draw = meshData.toMeshDraw(ClientRenderPipelines.PharosLight.FxQuad)
                fxTarget.createRenderPass({ "lb_pharos_fx_depth" }, useDepthAttachment = false).use { pass ->
                    pass.setPipeline(ClientRenderPipelines.PharosLight.FxQuad)
                    pass.setUniform("DepthSampler", depthView, nearestSampler)
                    pass.setUniform(ClientUniformDefine.PHAROS_FX_QUAD.uboName, slice)
                    pass.bindAndDraw(draw)
                }
            }
        }

        // --- Batch 2: Through-Wall Quads (`depthTestMode = 0.0f`) ---
        var hasNoDepthWave = false
        for (i in 0 until waveCount) {
            if (!waveRespectDepth[i]) {
                hasNoDepthWave = true
                break
            }
        }
        val hasThroughWallReticle = targetEntity != null && throughWallReticle
            && !(targetEntity === mc.player && mc.options.cameraType == CameraType.FIRST_PERSON)

        if (hasNoDepthWave || hasThroughWallReticle) {
            val ndBuilder = noDepthQuadBuilder ?: ByteBufferBuilder(8 * 1024).also { noDepthQuadBuilder = it }
            val vc = ndBuilder.begin(ClientRenderPipelines.PharosLight.FxQuad)

            for (i in 0 until waveCount) {
                if (waveRespectDepth[i]) continue
                vc.emitJumpWaveQuad(i, camX, camY, camZ)
            }
            if (hasThroughWallReticle && targetEntity != null) {
                vc.emitTargetReticleQuad(targetEntity, partialTicks, camX, camY, camZ)
            }

            vc.build()?.use { meshData ->
                val ring = fxNoDepthRing ?: ClientUniformDefine.PHAROS_FX_QUAD.createRingBuffer {
                    "LB Pharos FxQuad NoDepth UBO"
                }.also { fxNoDepthRing = it }
                ring.rotate()
                val slice = ring.currentBuffer().slice()
                writeFxQuadUbo(
                    slice = slice,
                    intensity = 1.26f,
                    timeSec = timeSec,
                    hurtPulse = hurtPulse,
                    invW = invW,
                    invH = invH,
                    m22 = m22,
                    m32 = m32,
                    clipZScale = clipZScale,
                    clipZBias = clipZBias,
                    reversedZ = reversedZ,
                    depthTestMode = 0.0f,
                )

                val draw = meshData.toMeshDraw(ClientRenderPipelines.PharosLight.FxQuad)
                fxTarget.createRenderPass({ "lb_pharos_fx_nodepth" }, useDepthAttachment = false).use { pass ->
                    pass.setPipeline(ClientRenderPipelines.PharosLight.FxQuad)
                    pass.setUniform("DepthSampler", depthView, nearestSampler)
                    pass.setUniform(ClientUniformDefine.PHAROS_FX_QUAD.uboName, slice)
                    pass.bindAndDraw(draw)
                }
            }
        }
    }

    private fun writeFxQuadUbo(
        slice: GpuBufferSlice,
        intensity: Float,
        timeSec: Float,
        hurtPulse: Float,
        invW: Float,
        invH: Float,
        m22: Float,
        m32: Float,
        clipZScale: Float,
        clipZBias: Float,
        reversedZ: Float,
        depthTestMode: Float,
    ) {
        slice.writeStd140 {
            putVec4(vpMat.m00(), vpMat.m01(), vpMat.m02(), vpMat.m03())
            putVec4(vpMat.m10(), vpMat.m11(), vpMat.m12(), vpMat.m13())
            putVec4(vpMat.m20(), vpMat.m21(), vpMat.m22(), vpMat.m23())
            putVec4(vpMat.m30(), vpMat.m31(), vpMat.m32(), vpMat.m33())
            putVec4(intensity, timeSec, 0.036f, hurtPulse)
            putVec4(invW, invH, m22, m32)
            putVec4(clipZScale, clipZBias, reversedZ, depthTestMode)
        }
    }

    private fun BufferBuilder.emitJumpWaveQuad(
        i: Int,
        camX: Double,
        camY: Double,
        camZ: Double,
    ) {
        val t = (waveAge[i] / waveMaxLife[i]).coerceIn(0f, 1f)
        // Smooth cubic ease-out matching `pharos1.mp4` (`jump_seq_167s.jpg` `f=5006..5028`)
        val invT = 1.0f - t
        val easeOut = 1.0f - invT * invT * invT
        val activeRingRadius = 0.26f + (waveMaxRadius[i] - 0.26f) * easeOut
        // Pad quad by `1 / 0.675 = 1.4815x` so wavefront sits at `rNorm = 0.675` and outer glare never clips!
        val quadHalfExtent = activeRingRadius * 1.4815f
        val fade = ((1.0f - t).pow(1.42f) * (waveGlare[i] * 0.82f).coerceAtMost(1.0f)).coerceIn(0f, 1f)
        if (fade <= 0.004f) return

        val wx = (waveX[i].toDouble() - camX).toFloat()
        val wy = (waveY[i].toDouble() - camY).toFloat()
        val wz = (waveZ[i].toDouble() - camZ).toFloat()
        val r = waveColorR[i]
        val g = waveColorG[i]
        val b = waveColorB[i]

        addVertex(wx - quadHalfExtent, wy, wz - quadHalfExtent).setUv(7.0f, -1.0f).setColor(r, g, b, fade)
        addVertex(wx + quadHalfExtent, wy, wz - quadHalfExtent).setUv(9.0f, -1.0f).setColor(r, g, b, fade)
        addVertex(wx + quadHalfExtent, wy, wz + quadHalfExtent).setUv(9.0f,  1.0f).setColor(r, g, b, fade)
        addVertex(wx - quadHalfExtent, wy, wz + quadHalfExtent).setUv(7.0f,  1.0f).setColor(r, g, b, fade)
    }

    private fun BufferBuilder.emitBillboardQuad(
        cx: Float,
        cy: Float,
        cz: Float,
        halfSize: Float,
        uvCenterOffset: Float,
        r: Float,
        g: Float,
        b: Float,
        a: Float,
    ) {
        val rx = camRight.x * halfSize
        val ry = camRight.y * halfSize
        val rz = camRight.z * halfSize
        val ux = camUp.x * halfSize
        val uy = camUp.y * halfSize
        val uz = camUp.z * halfSize

        val uMin = uvCenterOffset - 1.0f
        val uMax = uvCenterOffset + 1.0f

        addVertex(cx - rx - ux, cy - ry - uy, cz - rz - uz).setUv(uMin, -1.0f).setColor(r, g, b, a)
        addVertex(cx + rx - ux, cy + ry - uy, cz + rz - uz).setUv(uMax, -1.0f).setColor(r, g, b, a)
        addVertex(cx + rx + ux, cy + ry + uy, cz + rz + uz).setUv(uMax,  1.0f).setColor(r, g, b, a)
        addVertex(cx - rx + ux, cy - ry + uy, cz - rz + uz).setUv(uMin,  1.0f).setColor(r, g, b, a)
    }

    private fun BufferBuilder.emitTargetReticleQuad(
        ent: Entity,
        partialTicks: Float,
        camX: Double,
        camY: Double,
        camZ: Double,
    ) {
        if (ent === mc.player && mc.options.cameraType == CameraType.FIRST_PERSON) return
        val pt = partialTicks.toDouble()
        val ex = Mth.lerp(pt, ent.xo, ent.x) - camX
        val ey = Mth.lerp(pt, ent.yo, ent.y) + ent.bbHeight * 0.56 - camY
        val ez = Mth.lerp(pt, ent.zo, ent.z) - camZ

        val baseSize = if (ModulePharosLightFX.running) ModulePharosLightFX.reticleSize else 0.86f
        val halfSize = baseSize * (0.78f + ent.bbWidth * 0.35f)

        val prim = if (ModulePharosLightFX.running) ModulePharosLightFX.primaryColor else EspGlowMode.glowColor
        val acc = if (ModulePharosLightFX.running) ModulePharosLightFX.accentColor else Color4b(250, 178, 242, 255)
        val hurtFrac = if (ent is LivingEntity && ent.hurtTime > 0) ent.hurtTime / 10.0f else 0.0f
        val rCol = Mth.lerp(hurtFrac, (prim.r and 0xFF) / 255f, (acc.r and 0xFF) / 255f)
        val gCol = Mth.lerp(hurtFrac, (prim.g and 0xFF) / 255f, (acc.g and 0xFF) / 255f)
        val bCol = Mth.lerp(hurtFrac, (prim.b and 0xFF) / 255f, (acc.b and 0xFF) / 255f)

        emitBillboardQuad(ex.toFloat(), ey.toFloat(), ez.toFloat(), halfSize, 0.0f, rCol, gCol, bCol, 0.96f)
    }

    private fun runKawase(
        src: RenderTarget,
        dst: RenderTarget,
        srcW: Int,
        srcH: Int,
        spread: Float,
        upsample: Boolean,
        ring: MappableRingBuffer,
        linearSampler: GpuSampler,
        label: String,
    ) {
        val srcView = src.colorTextureView ?: return
        ring.rotate()
        val slice = ring.currentBuffer().slice()
        slice.writeStd140 {
            putVec4(srcW.coerceAtLeast(1).toFloat(), srcH.coerceAtLeast(1).toFloat(), spread, 0.0f)
        }
        val pipeline = if (upsample) ClientRenderPipelines.KawaseBlur.Up else ClientRenderPipelines.KawaseBlur.Down
        dst.createRenderPass({ label }, useDepthAttachment = false).use { pass ->
            pass.setPipeline(pipeline)
            pass.setUniform("Sampler0", srcView, linearSampler)
            pass.setUniform(ClientUniformDefine.KAWASE_BLUR_PASS.uboName, slice)
            pass.draw(3, 1, 0, 0)
        }
    }

    fun clearState() {
        sparkCount = 0
        waveCount = 0
        burstCount = 0
        lockedTargetId = -1
        lockedAtNs = 0L
        lastHitPulseNs = 0L
        lastSimTimeNs = 0L
        lastJumpSpawnMs = 0L
        prevHurtTimes.clear()
        lastHitSpawnMsByEntity.clear()
    }

    fun resetIfAllInactive() {
        if (!running) {
            reset()
        }
    }

    fun reset() {
        clearState()
        sceneCopyTarget.close()
        fxEmissionTarget.close()
        downHalf.close()
        downQuarter.close()
        downEighth.close()
        downSixteenth.close()
        upEighth.close()
        upQuarter.close()
        upHalf.close()
        fxDepthRing?.close(); fxDepthRing = null
        fxNoDepthRing?.close(); fxNoDepthRing = null
        extractRing?.close(); extractRing = null
        kawaseRings?.forEach { it.close() }; kawaseRings = null
        depthQuadBuilder?.close(); depthQuadBuilder = null
        noDepthQuadBuilder?.close(); noDepthQuadBuilder = null
        fxTargetDirty = true
        fxTargetLastW = 0
        fxTargetLastH = 0
    }
}
