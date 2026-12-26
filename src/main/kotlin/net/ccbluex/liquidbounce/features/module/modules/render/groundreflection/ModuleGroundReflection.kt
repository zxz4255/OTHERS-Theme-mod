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
package net.ccbluex.liquidbounce.features.module.modules.render.groundreflection

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories

/**
 * Hardware-depth planar ground reflection (`地面反射` — Version 1 baseline + issue fixes),
 * with `ReflectionOnly` (`仅反射`) and organic non-uniform `Rainwater` (`雨水模式`) puddles.
 *
 * Uses pure RGBA8 textures (`SceneSampler` + 1/16-block 3D `WorldMapSampler`) and hardware depth-tested
 * greedy world quads + exact sub-block stair treads (zero `copyDepthFrom` / depth-sampler driver hazards).
 */
object ModuleGroundReflection : ClientModule(
    "GroundReflection",
    ModuleCategories.RENDER,
    aliases = listOf("GroundReflect", "WaterReflection", "RainReflection", "Reflection"),
) {

    enum class ReflectionMode(override val tag: String) : Tagged {
        REFLECTION_ONLY("ReflectionOnly"),
        RAINWATER("Rainwater"),
    }

    val mode by enumChoice("Mode", ReflectionMode.REFLECTION_ONLY)
    val radius by int("Radius", 40, 16..72, "m")
    val reflectStrength by float("ReflectStrength", 0.62f, 0.05f..1.25f)
    val roughness by float("Roughness", 0.12f, 0.0f..1.0f)
    val fresnelBoost by float("FresnelBoost", 0.55f, 0.0f..1.0f)

    // Rainwater Mode (`雨水模式`) organic non-uniform puddle settings
    val puddleCoverage by float("PuddleCoverage", 0.48f, 0.05f..0.95f)
        .visibleWhen { mode == ReflectionMode.RAINWATER }
    val puddleScale by float("PuddleScale", 0.22f, 0.06f..0.80f)
        .visibleWhen { mode == ReflectionMode.RAINWATER }
    val puddleEdgeSoftness by float("PuddleEdgeSoftness", 0.08f, 0.01f..0.30f)
        .visibleWhen { mode == ReflectionMode.RAINWATER }
    val wetDarkening by float("WetDarkening", 0.20f, 0.0f..0.55f)
        .visibleWhen { mode == ReflectionMode.RAINWATER }
    val rippleIntensity by float("RippleIntensity", 0.42f, 0.0f..1.5f)
        .visibleWhen { mode == ReflectionMode.RAINWATER }

    val entityReflections by boolean("EntityReflections", true)

    override fun onDisabled() {
        GroundReflectionRenderer.reset()
        super.onDisabled()
    }
}
