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
package net.ccbluex.liquidbounce.features.module.modules.render.astronaut

import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.EntityHealthUpdateEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.minecraft.world.entity.LivingEntity

/**
 * Pixel-level reproduction of `video5.mp4`'s hit & combat effects (`暗黑打击特效`):
 *   - Velocity-stretched 3D incandescent white capsule sparks with air drag, gravity,
 *     and real block-surface multi-bounce floor scatter (`frame_1698..1712`, `frame_1818`, `frame_3766`),
 *   - Central impact corona flash at hit point (`frame_1698`),
 *   - Target electric hurt lightning crackles (`frame_1698`),
 *   - Expanding luminous white Gaussian ground shockwave ring on hit & player jump (`frame_1701`, `frame_3004`).
 */
object ModuleAstronautHitFX : ClientModule(
    name = "AstronautHitFX",
    category = ModuleCategories.RENDER,
    aliases = listOf("Video5HitFX", "StreakHitParticles", "AstronautHit", "暗黑打击特效", "原视频打击特效"),
) {

    val particleCount by int("ParticleCount", 95, 20..220)
    val burstSpeed by float("BurstSpeed", 1.0f, 0.3f..2.5f, "x")
    val velocityStretch by float("VelocityStretch", 1.0f, 0.2f..2.5f, "x")
    val sparkScale by float("SparkScale", 1.0f, 0.4f..2.5f, "x")
    val haloBloom by float("HaloBloom", 1.0f, 0.2f..2.5f, "x")
    val gravity by float("Gravity", 17.5f, 4.0f..32.0f)
    val bounceRestitution by float("Bounce", 0.60f, 0.1f..0.92f)
    val lifetime by float("Lifetime", 1.45f, 0.4f..3.0f, "s")
    val killMultiplier by float("KillMultiplier", 1.75f, 1.0f..3.0f, "x")

    val color by color("Color", Color4b(244, 248, 255, 255))

    val impactFlash by boolean("ImpactFlash", true)
    val electricArcs by boolean("ElectricArcs", true)
    val groundRing by boolean("GroundRing", true)
    val jumpCircles by boolean("JumpCircles", true)

    private var wasPlayerOnGround = true

    override val tag: String
        get() = "${particleCount}"

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        AstronautHitFXRenderer.reset()
        wasPlayerOnGround = true
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        val level = mc.level ?: return@handler
        val target = event.entity as? LivingEntity ?: return@handler
        if (!target.level().isClientSide || target.level() !== level) return@handler
        if (mc.isSameThread) {
            AstronautHitFXRenderer.onEntityStruck(target, isKill = false)
        } else {
            mc.execute { AstronautHitFXRenderer.onEntityStruck(target, isKill = false) }
        }
    }

    @Suppress("unused")
    private val healthHandler = handler<EntityHealthUpdateEvent> { event ->
        val level = mc.level ?: return@handler
        val target = event.entity
        if (!target.level().isClientSide || target.level() !== level) return@handler
        val player = mc.player ?: return@handler
        if (target === player) return@handler
        if (event.new < event.old && target.distanceToSqr(player) <= 64.0) {
            val isKill = event.new <= 0.0f
            if (mc.isSameThread) {
                AstronautHitFXRenderer.onEntityStruck(target, isKill = isKill)
            } else {
                mc.execute { AstronautHitFXRenderer.onEntityStruck(target, isKill = isKill) }
            }
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val player = mc.player ?: return@handler
        val level = mc.level ?: return@handler

        // Detect hurtTime spike on nearby entities (covers arrows/sweeps/server-confirmed hits)
        for (ent in level.entitiesForRendering()) {
            if (ent is LivingEntity && ent !== player && ent.hurtTime == 9 && ent.distanceToSqr(player) <= 36.0) {
                AstronautHitFXRenderer.onEntityStruck(ent, isKill = !ent.isAlive || ent.health <= 0f)
            }
        }

        // Player jump circle matching video5.mp4 (`Jump Circles` glowing white ring)
        val onGround = player.onGround()
        if (jumpCircles && wasPlayerOnGround && !onGround && player.deltaMovement.y > 0.20) {
            AstronautHitFXRenderer.spawnGroundRing(player.x, player.y, player.z, maxRadius = 2.05f, duration = 0.72f)
        }
        wasPlayerOnGround = onGround
    }

    override fun onEnabled() {
        AstronautHitFXRenderer.reset()
    }

    override fun onDisabled() {
        AstronautHitFXRenderer.closeResources()
    }

}
