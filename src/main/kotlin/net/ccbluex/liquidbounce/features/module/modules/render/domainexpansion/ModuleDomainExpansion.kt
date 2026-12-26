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
package net.ccbluex.liquidbounce.features.module.modules.render.domainexpansion

import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.minecraft.world.entity.LivingEntity

/**
 * Domain Expansion (`领域展开` — 1:1 reproduction of `other client.mp4` `oc_21.60s.jpg` & `oc_27.00s.jpg`):
 * - Deep obsidian-emerald spherical barrier dome enveloping exterior sky/distant world
 * - Interior entities & combat arena stay crisp, bright, and clearly visible ("保持内部实体明亮不发黑")
 * - Undulating mint-emerald sinusoidal equator wavefront ribbon & rising mist curtain
 * - Glowing 3D cubic block wireframe grid + concentric player/target combat ripples
 * - Orbiting & gently rising glowing mint-white square pixel motes
 * - Supports `TriggerOnHit` (`攻击命中身体自动展开`): automatically manifests the domain when hitting
 *   a target's body, sustains across consecutive combo hits, and smoothly collapses afterward.
 */
object ModuleDomainExpansion : ClientModule(
    name = "DomainExpansion",
    category = ModuleCategories.RENDER,
    aliases = listOf("DomainBarrier", "JJKDomain", "领域展开"),
) {

    val triggerOnHit by boolean("TriggerOnHit", true).onChanged { onHitMode ->
        if (running) {
            if (!onHitMode) {
                DomainExpansionRenderer.onDomainActivated()
            } else {
                DomainExpansionRenderer.onDormantStandby()
            }
        }
    }
    val hitDuration by float("HitDuration", 5.0f, 1.0f..20.0f, "s").visibleWhen { triggerOnHit }
    val collapseDuration by float("CollapseDuration", 0.75f, 0.2f..2.5f, "s").visibleWhen { triggerOnHit }
    val centerOnTarget by boolean("CenterOnTarget", false).visibleWhen { triggerOnHit }
    val livingOnly by boolean("LivingOnly", true).visibleWhen { triggerOnHit }

    val domainRadius by float("Radius", 28.0f, 10.0f..72.0f, "m")
    val expandDuration by float("ExpandDuration", 1.15f, 0.25f..3.0f, "s")
    val followPlayer by boolean("FollowPlayer", true)
    val domeDarkness by float("DomeDarkness", 0.93f, 0.4f..1.0f)
    val gridIntensity by float("BlockGrid", 1.0f, 0.0f..2.0f, "x")
    val rippleIntensity by float("GroundRipples", 1.0f, 0.0f..2.0f, "x")
    val moteCount by int("MoteCount", 220, 0..380)
    val moteSize by float("MoteSize", 1.0f, 0.4f..2.2f, "x")
    val accentColor by color("AccentColor", Color4b(88, 242, 176, 255))

    override val tag: String
        get() = if (triggerOnHit) {
            if (DomainExpansionRenderer.isEffectCurrentlyVisible()) "Hit ${domainRadius.toInt()}m" else "OnHit"
        } else {
            "${domainRadius.toInt()}m"
        }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        if (!triggerOnHit) return@handler
        val target = event.entity
        if (!target.isAlive || target === mc.player) return@handler
        if (livingOnly && target !is LivingEntity) return@handler
        DomainExpansionRenderer.onBodyHitTriggered(target)
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        DomainExpansionRenderer.onCastOriginReset()
    }

    override fun onEnabled() {
        if (triggerOnHit) {
            DomainExpansionRenderer.onDormantStandby()
        } else {
            DomainExpansionRenderer.onDomainActivated()
        }
    }

    override fun onDisabled() {
        DomainExpansionRenderer.closeResources()
    }
}
