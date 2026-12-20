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
package net.ccbluex.liquidbounce.features.module.modules.render.reflection

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b

/**
 * Post-world depth-reconstructed Screen-Space Reflection (`反射 / Reflection`).
 *
 * Renders rain-slicked ground, puddle, water, and mirror reflections onto upward-facing
 * horizontal world surfaces (`+Y` block tops, slabs, stairs, water, and ice) while keeping
 * vertical walls and 2D HUD/GUI untouched.
 */
object ModuleReflection : ClientModule(
    name = "Reflection",
    category = ModuleCategories.RENDER,
    aliases = listOf("SSR", "ScreenSpaceReflection", "WorldReflection", "GroundReflection", "反射", "地面反射"),
) {

    enum class ReflectionStyle(override val tag: String, val shaderId: Float) : Tagged {
        WET_GROUND("WetGround", 0f),
        MIRROR("Mirror", 1f),
        RAIN_PUDDLES("RainPuddles", 2f),
        WATER_RIPPLE("WaterRipple", 3f),
    }

    enum class ReflectionQuality(override val tag: String, val maxSteps: Float) : Tagged {
        LOW("Low", 32f),
        MEDIUM("Medium", 52f),
        HIGH("High", 72f),
    }

    val style by enumChoice("Style", ReflectionStyle.WET_GROUND)
    val quality by enumChoice("Quality", ReflectionQuality.HIGH)

    val strength by float("Strength", 0.74f, 0.05f..1.0f)
    val fresnel by float("Fresnel", 0.56f, 0.0f..1.0f)
    val roughness by float("Roughness", 0.26f, 0.0f..1.0f)

    val ripple by float("Ripple", 0.34f, 0.0f..1.0f)
    val rippleScale by float("RippleScale", 3.6f, 0.5f..12.0f)
    val waveSpeed by float("WaveSpeed", 0.35f, 0.0f..3.0f)

    val maxDistance by float("MaxDistance", 56f, 8f..128f, "m")
    val slopeLimit by float("SlopeLimit", 0.68f, 0.0f..0.95f)
    val reflectSky by boolean("ReflectSky", true)

    val tintStrength by float("TintStrength", 0.10f, 0.0f..1.0f)
    val tintColor by color("TintColor", Color4b(198, 214, 238, 255))

    override fun onEnabled() {
        WorldReflectionRenderer.reset()
    }

    override fun onDisabled() {
        WorldReflectionRenderer.dispose()
    }
}
