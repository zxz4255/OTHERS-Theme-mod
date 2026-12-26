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

import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b

/**
 * Pharos Light FX (`Pharos高光散光与战斗光效`) — 100% Replication of `pharos1.mp4`.
 *
 * Combines:
 * 1. 4-Level Dual-Kawase Soft Highlight Dispersion (`柔和高光散光`) + Volumetric Sky Godrays + Pastel Violet-Pink Atmosphere
 * 2. Smoothly Tilted (`~18°`) Rounded-Corner 4-Bracket `[ ]` Target Lock Reticle with Hit Recoil
 * 3. Chest-Centered Radial Hit Impact Highlight Glare + Luminous Soft Pearl Micro-Sparks + Frozen 3D Pose Holographic Afterimage
 * 4. Expanding Ground Jump Wave (Incandescent `#FFFFFF` Core + Concave Lavender Bowl + Wide Dispersion Skirt)
 */
object ModulePharosLightFX : ClientModule(
    "PharosLightFX",
    ModuleCategories.RENDER,
    aliases = listOf("PharosGlow", "PharosBloom", "PharosFX", "PharosCombatFX")
) {

    // --- Soft Highlight Dispersion (`柔和高光散光`) & Atmosphere ---
    val bloomStrength by float("BloomStrength", 1.18f, 0.0f..2.5f)
    val glareSpread by float("GlareSpread", 1.85f, 0.6f..3.2f, "x")
    val bloomThreshold by float("BloomThreshold", 0.72f, 0.2f..1.2f)
    val godrays by float("Godrays", 0.58f, 0.0f..1.5f)
    val atmosphere by float("Atmosphere", 0.52f, 0.0f..1.0f)
    val vignette by float("Vignette", 0.30f, 0.0f..1.0f)

    val primaryColor by color("PrimaryColor", Color4b(206, 146, 255, 255))
    val accentColor by color("AccentColor", Color4b(248, 162, 236, 255))

    // --- Tilted Rounded 4-Corner `[ ]` Target Lock Reticle ---
    val targetReticle by boolean("TargetReticle", true)
    val reticleSize by float("ReticleSize", 0.86f, 0.4f..1.8f, "m").visibleWhen { targetReticle }
    val reticleThroughWalls by boolean("ReticleThroughWalls", true).visibleWhen { targetReticle }
    val reticleRange by float("ReticleRange", 10.0f, 3.0f..24.0f, "m").visibleWhen { targetReticle }

    // --- Hit FX (Radial Soft Impact Glare + Luminous Motes + 3D Pose Holographic Afterimage) ---
    val hitImpactGlare by boolean("HitImpactGlare", true)
    val hitAfterimage by boolean("HitAfterimage", true)
    val hitSparks by boolean("HitSparks", true)
    val sparkCount by int("SparkCount", 14, 4..32).visibleWhen { hitSparks }
    val sparkScale by float("SparkScale", 0.24f, 0.08f..0.60f, "m").visibleWhen { hitSparks }

    // --- Expanding Ground Jump Wave ---
    val jumpWave by boolean("JumpWave", true)
    val jumpWaveRadius by float("JumpWaveRadius", 2.30f, 0.8f..4.5f, "m").visibleWhen { jumpWave }
    val jumpWaveDuration by float("JumpWaveDuration", 0.82f, 0.35f..1.8f, "s").visibleWhen { jumpWave }

    override fun onDisabled() {
        PharosLightFXRenderer.resetIfAllInactive()
        super.onDisabled()
    }
}
