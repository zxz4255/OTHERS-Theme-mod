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

package net.ccbluex.liquidbounce.features.module.modules.render.rainreflection

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.misc.SelfDestruct.isDestructed
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.utils.client.inGame

/**
 * Screen-Space Depth-Raytraced Rain Reflections (`NeoRaven` / `OpenOnyx` architecture).
 *
 * Traces the rendered scene depth & color buffers at half resolution over a `112x112`
 * outdoor rain-exposure heightmap with world-locked puddle basins, raindrop ripples,
 * player footfall wave rings, and depth-slope bilateral upsampling.
 */
object ModuleRainReflections : ClientModule(
    name = "RainReflections",
    category = ModuleCategories.RENDER,
    aliases = listOf("PuddleReflections", "WetGround", "PlanarReflections"),
) {

    enum class ReflectionQuality(override val tag: String) : Tagged {
        CLASSIC("Classic"),
        CINEMATIC_SSR("CinematicSSR"),
    }

    val quality by enumChoice("Quality", ReflectionQuality.CINEMATIC_SSR)
    val alwaysWet by boolean("AlwaysWet", false)
    val intensity by float("Intensity", 1.0f, 0.2f..2.0f, "x")

    override val running: Boolean
        get() = super.running && inGame && !isDestructed

    override fun onEnabled() {
        RainReflectionRenderer.reset()
    }

    override fun onDisabled() {
        RainReflectionRenderer.closeResources()
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (!running) return@handler
        val level = mc.level
        if (quality == ReflectionQuality.CLASSIC || level == null || level.dimensionType().hasCeiling()) {
            RainReflectionRenderer.clearSurface()
            return@handler
        }
        if (!mc.isPaused) {
            RainReflectionRenderer.tickSurface(level)
        }
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        RainReflectionRenderer.invalidateCache()
    }
}
