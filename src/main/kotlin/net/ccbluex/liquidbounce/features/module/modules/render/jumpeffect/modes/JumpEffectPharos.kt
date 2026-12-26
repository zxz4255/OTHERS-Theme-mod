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
package net.ccbluex.liquidbounce.features.module.modules.render.jumpeffect.modes

import net.ccbluex.liquidbounce.features.module.modules.render.jumpeffect.JumpEffectMode
import net.ccbluex.liquidbounce.features.module.modules.render.pharos.PharosLightFXRenderer
import net.ccbluex.liquidbounce.render.WorldRenderEnvironment
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.minecraft.world.phys.Vec3

/**
 * `pharos1.mp4` 100% Soft Highlight Glare (`柔和高光散光`) Jump Wave Mode:
 * Spawns an expanding incandescent `#FFFFFF` ground shockwave with concave inward pastel-lavender
 * glow bowl, wide outward dispersion skirt, soft-particle Reversed-Z depth feathering, and 4-level
 * Dual-Kawase optical highlight glare via [PharosLightFXRenderer].
 */
internal object JumpEffectPharos : JumpEffectMode("Pharos") {

    val glareIntensity by float("GlareIntensity", 1.25f, 0.2f..2.5f)
    val primaryColor by color("PrimaryColor", Color4b(206, 146, 255, 255))
    val accentColor by color("AccentColor", Color4b(248, 162, 236, 255))

    fun onJump(pos: Vec3) {
        val durationSec = (lifetime.last.coerceIn(5, 80) / 20.0f).coerceIn(0.35f, 3.0f)
        val targetRadius = endRadius.endInclusive.coerceAtLeast(0.6f)
        PharosLightFXRenderer.spawnExternalJumpWave(
            x = pos.x,
            y = pos.y,
            z = pos.z,
            maxRadius = targetRadius,
            durationSec = durationSec,
            glareScale = glareIntensity,
            primaryColor = primaryColor,
            accentColor = accentColor,
            respectDepth = canBeCovered,
        )
    }

    override fun WorldRenderEnvironment.drawJumpEffect(progress: Float, age: Float) {
        // Rendered by PharosLightFXRenderer with 4-level Dual-Kawase soft highlight dispersion (`柔和高光散光`).
    }
}
