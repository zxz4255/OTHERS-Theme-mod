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

package net.ccbluex.liquidbounce.features.module.modules.render.killeffect

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.EntityHealthUpdateEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldEntityRemoveEvent
import net.ccbluex.liquidbounce.event.events.WorldFeatureSubmitEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.utils.render.isCustom
import net.ccbluex.liquidbounce.utils.render.setPosition
import net.ccbluex.liquidbounce.utils.render.setRotation
import net.ccbluex.liquidbounce.utils.world.nextLocalEntityId
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.core.Registry
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * HePixel / Hypixel "Squid Missile" Kill Effect (击杀鱿鱼升空特效)
 *
 * Spawns an authentic vanilla Minecraft [Squid] (or [GlowSquid]) at the eliminated target's
 * location that spins and rockets vertically into the sky at full display refresh rate, trailing
 * water splash droplets, firework rocket sparks, and squid ink before popping in a crisp burst at
 * its apex.
 *
 * Rendered purely client-side through [WorldFeatureSubmitEvent] without inserting entities into
 * [ClientLevel]'s entity lookup map, guaranteeing zero crosshair raycast obstruction and zero
 * anticheat interaction packets on minigame servers (HePixel / HeyPixel / Hypixel).
 */
object ModuleKillEffect : ClientModule(
    "KillEffect",
    ModuleCategories.RENDER,
    aliases = listOf("SquidKillEffect", "KillEffects", "SquidMissile"),
) {

    enum class SquidVariant(override val tag: String) : Tagged {
        SQUID("Squid"),
        GLOW_SQUID("GlowSquid"),
        RANDOM("Random"),
    }

    enum class MotionCurve(override val tag: String) : Tagged {
        LINEAR("Linear"),
        EASE_OUT("EaseOut"),
        ACCELERATE("Accelerate"),
    }

    private val variant by enumChoice("Variant", SquidVariant.SQUID)
    private val motionCurve by enumChoice("MotionCurve", MotionCurve.LINEAR)
    private val riseHeight by float("RiseHeight", 7.5f, 3.0f..16.0f, "m")
    private val duration by float("Duration", 1.35f, 0.5f..3.5f, "s")
    private val spinSpeed by float("SpinSpeed", 380f, 0f..1080f, "deg/s")
    private val squidScale by float("SquidScale", 1.0f, 0.5f..2.5f)
    private val squidPulse by boolean("SquidPulse", true)
    private val fullBright by boolean("FullBright", false)
    private val trailParticles by boolean("TrailParticles", true)
    private val finaleBurst by boolean("FinaleBurst", true)
    private val playSound by boolean("PlaySound", true)
    private val soundVolume by float("SoundVolume", 0.85f, 0.1f..1.5f)
    private val playersOnly by boolean("PlayersOnly", false)

    private const val MAX_ACTIVE_SQUIDS = 16
    private const val TRACK_TIMEOUT_MS = 5_000L
    private const val DESPAWN_KILL_WINDOW_MS = 3_500L
    private const val SPECTATOR_KILL_WINDOW_MS = 2_200L
    private const val KILL_DEDUP_COOLDOWN_MS = 1_500L
    private const val MAX_DESPAWN_DISTANCE_SQ = 34.0 * 34.0
    private const val INSTANT_RESPAWN_TELEPORT_SQ = 28.0 * 28.0

    private class TrackedTarget(
        val entityId: Int,
        val uuid: UUID,
        val isPlayer: Boolean,
        @Volatile var lastX: Double,
        @Volatile var lastY: Double,
        @Volatile var lastZ: Double,
        @Volatile var lastHitAtMs: Long,
    )

    private data class PendingKillSpawn(
        val x: Double,
        val y: Double,
        val z: Double,
    )

    private class RisingSquidInstance(
        val entity: LivingEntity,
        val isGlow: Boolean,
        val originX: Double,
        val originY: Double,
        val originZ: Double,
        val createdAtNs: Long,
        val durationSec: Float,
        val targetHeight: Float,
        val initialYaw: Float,
        var lastTrailTick: Int = -1,
    )

    private val trackedTargets = ConcurrentHashMap<Int, TrackedTarget>(16)
    private val recentKillDedupe = ConcurrentHashMap<UUID, Long>(16)
    private val pendingKillSpawns = ConcurrentLinkedQueue<PendingKillSpawn>()
    // Strictly accessed on the main client thread (mc.isSameThread == true)
    private val activeSquids = ArrayList<RisingSquidInstance>(MAX_ACTIVE_SQUIDS)

    // Lazy vanilla registry lookups (100% immune to static field renames)
    private val squidEntityType: EntityType<*>? by lazy {
        BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.tryParse("minecraft:squid"))
    }
    private val glowSquidEntityType: EntityType<*>? by lazy {
        BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.tryParse("minecraft:glow_squid"))
    }

    private val soundSquidSquirt: SoundEvent? by lazy {
        BuiltInRegistries.SOUND_EVENT.getValue(Identifier.tryParse("minecraft:entity.squid.squirt"))
    }
    private val soundFireworkLaunch: SoundEvent? by lazy {
        BuiltInRegistries.SOUND_EVENT.getValue(Identifier.tryParse("minecraft:entity.firework_rocket.launch"))
    }
    private val soundFireworkBlast: SoundEvent? by lazy {
        BuiltInRegistries.SOUND_EVENT.getValue(Identifier.tryParse("minecraft:entity.firework_rocket.blast"))
    }
    private val soundSquidAmbient: SoundEvent? by lazy {
        BuiltInRegistries.SOUND_EVENT.getValue(Identifier.tryParse("minecraft:entity.squid.ambient"))
    }

    private val particleSplash: ParticleOptions by lazy {
        resolveSimpleParticle("minecraft:splash") ?: ParticleTypes.FALLING_WATER
    }
    private val particleFirework: ParticleOptions by lazy {
        resolveSimpleParticle("minecraft:firework") ?: ParticleTypes.CRIT
    }
    private val particleCloud: ParticleOptions by lazy {
        resolveSimpleParticle("minecraft:cloud") ?: ParticleTypes.SMOKE
    }
    private val particleBubblePop: ParticleOptions by lazy {
        resolveSimpleParticle("minecraft:bubble_pop") ?: ParticleTypes.FALLING_WATER
    }
    private val particleSquidInk: ParticleOptions by lazy {
        resolveSimpleParticle("minecraft:squid_ink") ?: ParticleTypes.SMOKE
    }
    private val particleGlowSquidInk: ParticleOptions by lazy {
        resolveSimpleParticle("minecraft:glow_squid_ink") ?: ParticleTypes.ENCHANTED_HIT
    }

    private fun resolveSimpleParticle(id: String): ParticleOptions? {
        val parsedRegistryId = Identifier.tryParse("minecraft:particle_type") ?: return null
        val parsedParticleId = Identifier.tryParse(id) ?: return null
        @Suppress("UNCHECKED_CAST")
        val particleRegistry = BuiltInRegistries.REGISTRY.getValue(parsedRegistryId) as? Registry<Any> ?: return null
        return particleRegistry.getValue(parsedParticleId) as? ParticleOptions
    }

    override fun onDisabled() {
        clearState()
    }

    private fun clearState() {
        trackedTargets.clear()
        recentKillDedupe.clear()
        pendingKillSpawns.clear()
        if (mc.isSameThread) {
            activeSquids.clear()
        } else {
            mc.execute { activeSquids.clear() }
        }
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        clearState()
    }

    private fun isEligibleVictim(entity: Entity): Boolean {
        val localPlayer = mc.player ?: return false
        if (entity !is LivingEntity || entity === localPlayer) return false
        if (playersOnly && entity !is Player) return false
        return true
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        if (event.isCancelled) return@handler
        val clientLevel = mc.level ?: return@handler
        val target = event.entity
        if (!target.level().isClientSide || target.level() !== clientLevel) return@handler
        if (!isEligibleVictim(target)) return@handler
        val living = target as LivingEntity

        val now = System.currentTimeMillis()
        val existing = trackedTargets[living.id]
        if (existing != null) {
            existing.lastX = living.x
            existing.lastY = living.y
            existing.lastZ = living.z
            existing.lastHitAtMs = now
        } else {
            trackedTargets[living.id] = TrackedTarget(
                entityId = living.id,
                uuid = living.uuid,
                isPlayer = living is Player,
                lastX = living.x,
                lastY = living.y,
                lastZ = living.z,
                lastHitAtMs = now,
            )
        }
    }

    @Suppress("unused")
    private val healthUpdateHandler = handler<EntityHealthUpdateEvent> { event ->
        if (event.new > 0.0f) return@handler
        val clientLevel = mc.level ?: return@handler
        val victim = event.entity
        if (!victim.level().isClientSide || victim.level() !== clientLevel) return@handler
        if (!isEligibleVictim(victim)) return@handler

        val now = System.currentTimeMillis()
        val tracked = trackedTargets.remove(victim.id)
        if (tracked != null && now - tracked.lastHitAtMs <= TRACK_TIMEOUT_MS) {
            triggerKillAt(victim.uuid, victim.x, victim.y, victim.z, now)
        }
    }

    @Suppress("unused")
    private val entityRemoveHandler = handler<WorldEntityRemoveEvent> { event ->
        val clientLevel = mc.level ?: return@handler
        val localPlayer = mc.player ?: return@handler
        if (!event.entity.level().isClientSide || event.entity.level() !== clientLevel) return@handler
        val tracked = trackedTargets.remove(event.entity.id) ?: return@handler
        val now = System.currentTimeMillis()

        val reason = event.reason
        if (reason == Entity.RemovalReason.UNLOADED_TO_CHUNK ||
            reason == Entity.RemovalReason.UNLOADED_WITH_PLAYER ||
            reason == Entity.RemovalReason.CHANGED_DIMENSION
        ) {
            return@handler
        }

        val elapsed = now - tracked.lastHitAtMs
        if (reason == Entity.RemovalReason.KILLED && elapsed <= TRACK_TIMEOUT_MS) {
            triggerKillAt(tracked.uuid, tracked.lastX, tracked.lastY, tracked.lastZ, now)
            return@handler
        }

        // HePixel / Hypixel BedWars & SkyWars: plugins frequently discard/despawn eliminated players
        // immediately on fatal hit instead of sending a 0-HP packet.
        if (!localPlayer.isDeadOrDying && elapsed <= DESPAWN_KILL_WINDOW_MS) {
            val dx = tracked.lastX - localPlayer.x
            val dy = tracked.lastY - localPlayer.y
            val dz = tracked.lastZ - localPlayer.z
            if (dx * dx + dy * dy + dz * dz <= MAX_DESPAWN_DISTANCE_SQ) {
                triggerKillAt(tracked.uuid, tracked.lastX, tracked.lastY, tracked.lastZ, now)
            }
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val level = mc.level ?: run {
            pendingKillSpawns.clear()
            activeSquids.clear()
            return@handler
        }
        drainPendingKills()

        val nowMs = System.currentTimeMillis()
        val nowNs = System.nanoTime()

        // Prune expired kill deduplication entries
        if (recentKillDedupe.isNotEmpty()) {
            recentKillDedupe.entries.removeIf { nowMs - it.value > KILL_DEDUP_COOLDOWN_MS }
        }

        // Update tracked combat targets & detect minigame death/spectator/respawn transitions
        if (trackedTargets.isNotEmpty()) {
            val iterator = trackedTargets.entries.iterator()
            while (iterator.hasNext()) {
                val tracked = iterator.next().value
                val elapsed = nowMs - tracked.lastHitAtMs
                if (elapsed > TRACK_TIMEOUT_MS) {
                    iterator.remove()
                    continue
                }

                val live = level.getEntity(tracked.entityId) as? LivingEntity
                if (live == null) {
                    iterator.remove()
                    continue
                }

                if (!live.isAlive || live.isDeadOrDying) {
                    val kx = live.x
                    val ky = live.y
                    val kz = live.z
                    iterator.remove()
                    triggerKillAt(tracked.uuid, kx, ky, kz, nowMs)
                    continue
                }

                // HePixel / Hypixel instant spectator mode or respawn-island teleport on elimination
                if (tracked.isPlayer && elapsed <= SPECTATOR_KILL_WINDOW_MS) {
                    if (live.isSpectator) {
                        val kx = tracked.lastX
                        val ky = tracked.lastY
                        val kz = tracked.lastZ
                        iterator.remove()
                        triggerKillAt(tracked.uuid, kx, ky, kz, nowMs)
                        continue
                    }

                    val stepDx = live.x - tracked.lastX
                    val stepDy = live.y - tracked.lastY
                    val stepDz = live.z - tracked.lastZ
                    if (stepDx * stepDx + stepDy * stepDy + stepDz * stepDz >= INSTANT_RESPAWN_TELEPORT_SQ) {
                        val kx = tracked.lastX
                        val ky = tracked.lastY
                        val kz = tracked.lastZ
                        iterator.remove()
                        triggerKillAt(tracked.uuid, kx, ky, kz, nowMs)
                        continue
                    }
                }

                tracked.lastX = live.x
                tracked.lastY = live.y
                tracked.lastZ = live.z
            }
        }

        // Advance active rising squids, emit Hypixel/HePixel rocket trail particles & apex finale burst
        if (activeSquids.isNotEmpty()) {
            val squidIter = activeSquids.iterator()
            while (squidIter.hasNext()) {
                val inst = squidIter.next()
                if (inst.entity.level() !== level) {
                    squidIter.remove()
                    continue
                }

                val ageSec = ((nowNs - inst.createdAtNs) * 1.0e-9f).coerceAtLeast(0f)
                val progress = (ageSec / inst.durationSec).coerceIn(0f, 1f)
                val curY = inst.originY + inst.targetHeight * applyCurve(progress)

                if (ageSec >= inst.durationSec) {
                    onSquidApexPop(level, inst.originX, curY, inst.originZ, inst.isGlow)
                    squidIter.remove()
                    continue
                }

                val tickIndex = (ageSec * 20f).toInt()
                if (trailParticles && tickIndex != inst.lastTrailTick) {
                    inst.lastTrailTick = tickIndex
                    emitAscentTrail(level, inst.originX, curY, inst.originZ, inst.isGlow)
                }
            }
        }
    }

    private fun triggerKillAt(uuid: UUID, x: Double, y: Double, z: Double, nowMs: Long) {
        if (mc.level == null) return
        var duplicate = false
        recentKillDedupe.compute(uuid) { _, prev ->
            if (prev != null && nowMs - prev < KILL_DEDUP_COOLDOWN_MS) {
                duplicate = true
                prev
            } else {
                nowMs
            }
        }
        if (duplicate) return

        // Never instantiate ClientLevel entities, add particles, or play sounds off the main client thread:
        // Entity.<init> / addParticle / playLocalSound read ClientLevel.random (LegacyRandomSource guarded by ThreadingDetector).
        pendingKillSpawns.offer(PendingKillSpawn(x, y, z))
        if (mc.isSameThread) {
            drainPendingKills()
        } else {
            mc.execute { drainPendingKills() }
        }
    }

    private fun drainPendingKills() {
        if (!mc.isSameThread) return
        if (!running) {
            pendingKillSpawns.clear()
            return
        }
        val level = mc.level
        if (level == null) {
            pendingKillSpawns.clear()
            return
        }
        while (true) {
            val pending = pendingKillSpawns.poll() ?: break
            spawnSquidMissile(level, pending.x, pending.y, pending.z)
        }
    }

    private fun spawnSquidMissile(level: ClientLevel, x: Double, y: Double, z: Double) {
        if (!mc.isSameThread) {
            pendingKillSpawns.offer(PendingKillSpawn(x, y, z))
            mc.execute { drainPendingKills() }
            return
        }
        val useGlow = when (variant) {
            SquidVariant.SQUID -> false
            SquidVariant.GLOW_SQUID -> true
            SquidVariant.RANDOM -> Random.nextBoolean()
        }

        val chosenType = if (useGlow) {
            glowSquidEntityType ?: squidEntityType
        } else {
            squidEntityType ?: glowSquidEntityType
        } ?: return

        val created = chosenType.create(level, EntitySpawnReason.COMMAND) as? LivingEntity ?: return
        val spawnY = y + 0.35
        val startYaw = Random.nextFloat() * 360f

        created.id = level.nextLocalEntityId()
        created.setUUID(UUID.randomUUID())
        created.isSilent = true
        created.isNoGravity = true
        created.noPhysics = true
        created.setPos(x, spawnY, z)
        created.xo = x
        created.yo = spawnY
        created.zo = z
        created.xOld = x
        created.yOld = spawnY
        created.zOld = z
        created.yRot = startYaw
        created.yRotO = startYaw
        created.xRot = 0f
        created.xRotO = 0f
        created.yBodyRot = startYaw
        created.yBodyRotO = startYaw
        created.yHeadRot = startYaw
        created.yHeadRotO = startYaw

        while (activeSquids.size >= MAX_ACTIVE_SQUIDS) {
            activeSquids.removeAt(0)
        }

        activeSquids.add(
            RisingSquidInstance(
                entity = created,
                isGlow = useGlow && glowSquidEntityType != null,
                originX = x,
                originY = spawnY,
                originZ = z,
                createdAtNs = System.nanoTime(),
                durationSec = duration.coerceIn(0.5f, 3.5f),
                targetHeight = riseHeight.coerceIn(3.0f, 16.0f),
                initialYaw = startYaw,
            )
        )

        // Initial launch splash ring & classic Squid Missile launch audio
        if (trailParticles) {
            val inkParticle = if (useGlow) particleGlowSquidInk else particleSquidInk
            for (i in 0 until 10) {
                val angle = (i.toDouble() / 10.0) * (Math.PI * 2.0)
                val speed = 0.14 + Random.nextDouble() * 0.08
                val vx = cos(angle) * speed
                val vz = sin(angle) * speed
                level.addParticle(particleSplash, x, spawnY + 0.15, z, vx, 0.18, vz)
                if (i % 2 == 0) {
                    level.addParticle(inkParticle, x, spawnY + 0.25, z, vx * 0.45, 0.06, vz * 0.45)
                }
            }
        }

        if (playSound) {
            val vol = soundVolume.coerceIn(0.1f, 1.5f)
            soundSquidSquirt?.let { squirt ->
                level.playLocalSound(x, spawnY, z, squirt, SoundSource.PLAYERS, vol, 1.05f, false)
            }
            soundFireworkLaunch?.let { launch ->
                level.playLocalSound(x, spawnY, z, launch, SoundSource.PLAYERS, vol * 0.9f, 1.12f, false)
            }
        }
    }

    private fun emitAscentTrail(level: ClientLevel, x: Double, curY: Double, z: Double, isGlow: Boolean) {
        val tailY = curY - 0.12
        // Hypixel / HePixel signature white firework spark stream directly beneath the tentacles
        for (i in 0 until 2) {
            val jitterX = (Random.nextDouble() - 0.5) * 0.28
            val jitterZ = (Random.nextDouble() - 0.5) * 0.28
            level.addParticle(
                particleFirework,
                x + jitterX,
                tailY,
                z + jitterZ,
                jitterX * 0.08,
                -0.12 - Random.nextDouble() * 0.06,
                jitterZ * 0.08,
            )
        }

        // Water splash droplets & bubble pop / ink mist
        for (i in 0 until 3) {
            val ox = (Random.nextDouble() - 0.5) * 0.42
            val oz = (Random.nextDouble() - 0.5) * 0.42
            level.addParticle(particleSplash, x + ox, tailY + 0.1, z + oz, ox * 0.15, -0.05, oz * 0.15)
        }
        level.addParticle(
            particleBubblePop,
            x + (Random.nextDouble() - 0.5) * 0.32,
            tailY,
            z + (Random.nextDouble() - 0.5) * 0.32,
            0.0,
            -0.06,
            0.0,
        )
        if (isGlow) {
            level.addParticle(
                particleGlowSquidInk,
                x + (Random.nextDouble() - 0.5) * 0.24,
                tailY + 0.08,
                z + (Random.nextDouble() - 0.5) * 0.24,
                0.0,
                -0.04,
                0.0,
            )
        }
    }

    private fun onSquidApexPop(level: ClientLevel, x: Double, apexY: Double, z: Double, isGlow: Boolean) {
        if (finaleBurst) {
            val centerY = apexY + 0.45
            val inkParticle = if (isGlow) particleGlowSquidInk else particleSquidInk
            for (i in 0 until 18) {
                val theta = Random.nextDouble() * (Math.PI * 2.0)
                val phi = (Random.nextDouble() - 0.5) * Math.PI
                val speed = 0.16 + Random.nextDouble() * 0.22
                val vx = cos(theta) * cos(phi) * speed
                val vy = sin(phi) * speed + 0.06
                val vz = sin(theta) * cos(phi) * speed
                level.addParticle(particleFirework, x, centerY, z, vx, vy, vz)
                level.addParticle(particleSplash, x, centerY, z, vx * 1.2, vy * 0.9, vz * 1.2)
                if (i % 2 == 0) {
                    level.addParticle(particleCloud, x, centerY, z, vx * 0.55, vy * 0.55, vz * 0.55)
                }
                if (i % 3 == 0) {
                    level.addParticle(inkParticle, x, centerY, z, vx * 0.45, vy * 0.45, vz * 0.45)
                }
            }
        }

        if (playSound) {
            val vol = soundVolume.coerceIn(0.1f, 1.5f)
            soundFireworkBlast?.let { blast ->
                level.playLocalSound(x, apexY, z, blast, SoundSource.PLAYERS, vol * 0.95f, 1.18f, false)
            }
            soundSquidAmbient?.let { amb ->
                level.playLocalSound(x, apexY, z, amb, SoundSource.PLAYERS, vol * 0.75f, 1.35f, false)
            }
        }
    }

    private fun applyCurve(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        return when (motionCurve) {
            MotionCurve.LINEAR -> clamped
            MotionCurve.EASE_OUT -> {
                val inv = 1f - clamped
                1f - inv * inv * (1f + 0.6f * clamped)
            }
            MotionCurve.ACCELERATE -> 0.35f * clamped + 0.65f * clamped * clamped
        }
    }

    @Suppress("unused")
    private val renderSubmitHandler = handler<WorldFeatureSubmitEvent> { event ->
        if (activeSquids.isEmpty()) return@handler
        val level = mc.level ?: return@handler
        val cameraState = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
        val nowNs = System.nanoTime()
        val partialTicks = mc.deltaTracker.getGameTimeDeltaPartialTick(false)

        for (i in 0 until activeSquids.size) {
            val inst = activeSquids[i]
            val squid = inst.entity
            if (squid.level() !== level) continue

            val ageSec = ((nowNs - inst.createdAtNs) * 1.0e-9f).coerceAtLeast(0f)
            if (ageSec >= inst.durationSec) continue

            val progress = (ageSec / inst.durationSec).coerceIn(0f, 1f)
            val curX = inst.originX
            val curY = inst.originY + inst.targetHeight * applyCurve(progress)
            val curZ = inst.originZ
            val curYaw = (inst.initialYaw + ageSec * spinSpeed) % 360f

            // Synchronize entity coordinates & yaw so vanilla SquidRenderer samples accurate world light
            squid.setPos(curX, curY, curZ)
            squid.xo = curX
            squid.yo = curY
            squid.zo = curZ
            squid.xOld = curX
            squid.yOld = curY
            squid.zOld = curZ
            squid.yRot = curYaw
            squid.yRotO = curYaw
            squid.yBodyRot = curYaw
            squid.yBodyRotO = curYaw
            squid.yHeadRot = curYaw
            squid.yHeadRotO = curYaw

            // Smooth pop-in (first 8%), apex stretch-pop (final 8%), and optional squid propulsion pulse
            val popEnvelope = when {
                progress < 0.08f -> {
                    val u = progress / 0.08f
                    0.35f + 0.65f * (1f - (1f - u) * (1f - u))
                }
                progress > 0.92f -> {
                    val u = (progress - 0.92f) / 0.08f
                    1f + 0.22f * u
                }
                else -> 1f
            }

            val baseScale = squidScale * popEnvelope
            val pulseWave = if (squidPulse) sin(ageSec * 15.0f) else 0f
            val scaleXZ = baseScale * (1f + 0.065f * pulseWave)
            val scaleY = baseScale * (1f - 0.055f * pulseWave)

            try {
                val entityRenderer = mc.entityRenderDispatcher.getRenderer(squid)
                val rs = entityRenderer.createRenderState(squid, partialTicks)
                rs.isCustom = true
                rs.nameTag = null
                rs.setPosition(Vec3(curX, curY, curZ))
                if (fullBright || inst.isGlow) {
                    rs.lightCoords = LightCoordsUtil.FULL_BRIGHT
                }
                if (rs is LivingEntityRenderState) {
                    rs.setRotation(0f, curYaw)
                }

                val dx = curX - cameraState.pos.x
                val dy = curY - cameraState.pos.y
                val dz = curZ - cameraState.pos.z

                event.poseStack.withPush {
                    translate(dx, dy, dz)
                    scale(scaleXZ, scaleY, scaleXZ)
                    mc.entityRenderDispatcher.submit(
                        rs,
                        cameraState,
                        0.0,
                        0.0,
                        0.0,
                        this,
                        event.submitNodeStorage,
                    )
                }
            } catch (_: Throwable) {
                // Safeguard against custom resourcepack model anomalies
            }
        }
    }
}
