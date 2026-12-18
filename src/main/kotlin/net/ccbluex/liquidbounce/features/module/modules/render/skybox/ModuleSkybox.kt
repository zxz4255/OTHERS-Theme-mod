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

package net.ccbluex.liquidbounce.features.module.modules.render.skybox

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.misc.SelfDestruct.isDestructed
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.inGame

/**
 * Replaces the vanilla sky with a procedural direction-locked Cloud shader dome (`onyx_sky.fsh`),
 * featuring multi-octave noise quality and optional fractional-resolution rendering with linear upscaling.
 */
object ModuleSkybox : ClientModule("Skybox", ModuleCategories.RENDER) {

    enum class SkyPreset(override val tag: String, val id: Int) : Tagged {
        CLOUDS("Clouds", 0),
    }

    enum class SkyQuality(override val tag: String, val octaves: Int) : Tagged {
        FAST("Fast", 3),
        BALANCED("Balanced", 4),
        DETAILED("Detailed", 6),
    }

    val preset by enumChoice("Preset", SkyPreset.CLOUDS)
    // Exact NeoRaven default `-9335297` (`0xFF718DFF`)
    val color by color("Color", Color4b(0x71, 0x8D, 0xFF, 0xFF))
    val animationSpeed by float("AnimationSpeed", 1.0f, 0.1f..5.0f, "x")
    val scale by float("Scale", 5.0f, 1.0f..20.0f, "x")
    val intensity by float("Intensity", 1.0f, 0.1f..5.0f, "%")
    val quality by enumChoice("Quality", SkyQuality.BALANCED)
    val resolution by int("Resolution", 50, 25..100, "%")

    override val running: Boolean
        get() = super.running && inGame && !isDestructed

    fun intensityFraction(): Float = intensity / 100.0f

    fun resolutionFraction(): Float = (resolution / 100.0f).coerceIn(0.25f, 1.0f)

    override fun onEnabled() {
        SkyboxRenderer.reset()
    }

    override fun onDisabled() {
        SkyboxRenderer.closeResources()
    }
}
