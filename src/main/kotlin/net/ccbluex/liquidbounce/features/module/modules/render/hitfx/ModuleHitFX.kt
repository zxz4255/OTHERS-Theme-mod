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
package net.ccbluex.liquidbounce.features.module.modules.render.hitfx

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleHitAfterimage
import net.ccbluex.liquidbounce.features.module.modules.render.pharos.PharosLightFXRenderer
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.block.Blocks

object ModuleHitFX : ClientModule("HitFX", ModuleCategories.RENDER) {

    enum class Particle(override val tag: String) : Tagged {
        PHAROS("Pharos"),
        BLOOD("Blood"),
        FIRE("Fire"),
        HEART("Heart"),
        WATER("Water"),
        SMOKE("Smoke"),
        MAGIC("Magic"),
        CRITS("Crits"),
    }

    private val particles by multiEnumChoice("Particle", Particle.PHAROS)
    private val particleAmount by intRange("ParticleAmount", 1..1, 1..20)
    private val pharosGlare by float("PharosGlare", 1.25f, 0.2f..2.5f).visibleWhen { Particle.PHAROS in particles }
    private val pharosAfterimage by boolean("PharosAfterimage", true).visibleWhen { Particle.PHAROS in particles }
    private val pharosColor by color("PharosColor", Color4b(208, 148, 255, 255)).visibleWhen { Particle.PHAROS in particles }

    private val otherSoundSet by multiEnumChoice("OtherSound", HitFXRegistry.POP)

    private val otherSound
        get() = otherSoundSet.randomOrNull()?.sounds?.randomOrNull()

    val selfSound
        get() = selfSoundSet.randomOrNull()?.sounds?.randomOrNull()

    private val selfSoundSet by multiEnumChoice("SelfSound", HitFXRegistry.BOYKISSER)

    private var lastTargetId: Int? = null
    private var lastAttackTimeMs: Long = 0L
    private var lastAttackTargetHurtTime: Int = 0
    private var lastTriggeredTargetId: Int = -1
    private var lastTriggeredAtMs: Long = 0L

    private val vanillaHitSounds = setOf(
        SoundEvents.ARROW_HIT_PLAYER,
        SoundEvents.PLAYER_ATTACK_NODAMAGE,
        SoundEvents.PLAYER_ATTACK_KNOCKBACK,
        SoundEvents.PLAYER_ATTACK_CRIT,
        SoundEvents.PLAYER_ATTACK_STRONG,
        SoundEvents.PLAYER_ATTACK_SWEEP,
        SoundEvents.PLAYER_ATTACK_WEAK,
        SoundEvents.SPEAR_HIT,
        SoundEvents.PLAYER_HURT,
    )

    @Suppress("unused")
    private val effectHandler = handler<PacketEvent> { event ->
        val packet = event.packet

        if (packet !is ClientboundSoundPacket) {
            return@handler
        }

        val source = packet.source
        val sound = packet.sound.value()

        if (source != SoundSource.PLAYERS && source != SoundSource.NEUTRAL && source != SoundSource.HOSTILE) {
            return@handler
        }

        if (sound !in vanillaHitSounds) {
            return@handler
        }

        val lastTarget = lastTargetId?.let { world.getEntity(it) as? LivingEntity } ?: return@handler
        if (!lastTarget.isAlive) {
            return@handler
        }

        val distanceToSq = lastTarget.distanceToSqr(packet.x, packet.y, packet.z)
        if (distanceToSq > 16.0) {
            return@handler
        }

        triggerHitEffectsOnce(lastTarget)
        otherSound?.let { snd ->
            mc.execute {
                world.playSeededSound(
                    player,
                    packet.x,
                    packet.y,
                    packet.z,
                    snd,
                    packet.source,
                    packet.volume,
                    packet.pitch,
                    packet.seed
                )
            }
            event.cancelEvent()
        }
        this.lastTargetId = null
    }

    /**
     * Fallback rising-`hurtTime` hit confirmation so Pharos Hit FX & 3D pose afterimage
     * also fire reliably on servers that suppress or customize vanilla hit sound packets.
     */
    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val id = lastTargetId ?: return@handler
        val now = System.currentTimeMillis()
        if (now - lastAttackTimeMs > 450L) {
            lastTargetId = null
            return@handler
        }
        val target = world.getEntity(id) as? LivingEntity ?: return@handler
        if (!target.isAlive) {
            lastTargetId = null
            return@handler
        }
        if (target.hurtTime > 0 && target.hurtTime > lastAttackTargetHurtTime) {
            triggerHitEffectsOnce(target)
            lastTargetId = null
        } else {
            lastAttackTargetHurtTime = target.hurtTime
        }
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        val target = event.entity

        if (target is LivingEntity) {
            if (!target.isAlive) {
                return@handler
            }

            this.lastTargetId = target.id
            this.lastAttackTimeMs = System.currentTimeMillis()
            this.lastAttackTargetHurtTime = target.hurtTime
        }
    }

    private fun triggerHitEffectsOnce(target: LivingEntity) {
        val now = System.currentTimeMillis()
        if (target.id == lastTriggeredTargetId && now - lastTriggeredAtMs < 75L) {
            return
        }
        lastTriggeredTargetId = target.id
        lastTriggeredAtMs = now
        playEffect(target)
    }

    private fun playEffect(target: LivingEntity) = mc.execute {
        val activeParticles = particles.ifEmpty { return@execute }

        if (Particle.PHAROS in activeParticles) {
            PharosLightFXRenderer.spawnExternalHitBurst(
                target = target,
                glareScale = pharosGlare,
                primaryColor = pharosColor,
            )
            if (pharosAfterimage) {
                ModuleHitAfterimage.triggerExternalPharosSnapshot(target)
            }
        }

        val vanillaChoices = activeParticles.filter { it != Particle.PHAROS }
        if (vanillaChoices.isEmpty()) {
            return@execute
        }

        repeat(particleAmount.random()) {
            when (vanillaChoices.random()) {
                Particle.PHAROS -> Unit
                Particle.BLOOD -> world.addDestroyBlockEffect(
                    target.blockPosition().above(1),
                    Blocks.REDSTONE_BLOCK.defaultBlockState()
                )
                Particle.FIRE -> mc.particleEngine.createTrackingEmitter(target, ParticleTypes.LAVA)
                Particle.HEART -> mc.particleEngine.createTrackingEmitter(target, ParticleTypes.HEART)
                Particle.WATER -> mc.particleEngine.createTrackingEmitter(target, ParticleTypes.FALLING_WATER)
                Particle.SMOKE -> mc.particleEngine.createTrackingEmitter(target, ParticleTypes.SMOKE)
                Particle.MAGIC -> mc.particleEngine.createTrackingEmitter(target, ParticleTypes.ENCHANTED_HIT)
                Particle.CRITS -> mc.particleEngine.createTrackingEmitter(target, ParticleTypes.CRIT)
            }
        }
    }

}
