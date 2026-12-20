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

package net.ccbluex.liquidbounce.features.module.modules.render.rainreflection

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories

/**
 * Rain & Water Reflections (`雨天反射` / 水反).
 *
 * Implemented via a DepthSampler-free **3D World-Space Greedy-Meshed Planar Reflection**
 * renderer: real horizontal surface quads are extracted directly from loaded chunks for both
 * water bodies and rain-slicked ground surfaces, hardware Z-tested against Minecraft's native
 * depth buffer, and shaded with a 128x128 voxel-column (+ live entity) raymarch projecting
 * crisp ripples and inverted reflections directly from `SceneSampler`, plus procedural sky,
 * drifting clouds, and sun/moon specular sparkle fallback.
 */
object ModuleRainReflections : ClientModule(
    name = "RainReflections",
    category = ModuleCategories.RENDER,
    aliases = listOf("RainReflection", "WaterReflection", "雨天反射", "水反"),
) {

    /** Which horizontal surfaces receive reflections (Water bodies, Wet ground puddles, or Both). */
    val surface by enumChoice("Surface", SurfaceMode.BOTH).onChanged {
        RainReflectionRenderer.invalidateCache()
    }

    /**
     * When disabled (default), renders wet puddles and reflections even in clear weather so
     * the effect is immediately visible. Enable to restrict ground wetness strictly to rain
     * (real water bodies continue to reflect in `Water` or `Both` mode).
     */
    val onlyWhileRaining by boolean("OnlyWhileRaining", false)

    /**
     * Restricts outdoor rain-puddle ground wetness to biomes with [net.minecraft.world.level.biome.Biome.Precipitation.RAIN].
     */
    val checkBiome by boolean("CheckBiome", false).onChanged {
        RainReflectionRenderer.invalidateCache()
    }

    /**
     * Keeps ground under roofs, caves, and tree canopies dry in skylight dimensions.
     * Real water bodies remain reflective even under bridges or indoors. Automatically relaxes
     * inside skylight-less dimensions (Nether / End).
     */
    val skyExposedOnly by boolean("SkyExposedOnly", true).onChanged {
        RainReflectionRenderer.invalidateCache()
    }

    /** Overall reflection & wet-ground intensity multiplier. */
    val strength by float("Strength", 1.05f, 0.2f..2.5f)

    /** Puddle coverage multiplier (0 = damp wet sheen only, 1.0 = natural pools, 2 = flooded). */
    val puddles by float("Puddles", 1.0f, 0.0f..2.0f)

    /** Enables animated concentric raindrop ripple rings and glints on puddles & water. */
    val ripples by boolean("Ripples", true)

    /** Capillary wave & ripple distortion intensity. */
    val waveStrength by float("WaveStrength", 1.0f, 0.0f..2.0f)

    /** Horizontal reflection mesh radius in blocks around the camera. */
    val radius by int("Radius", 32, 16..56).onChanged {
        RainReflectionRenderer.invalidateCache()
    }

    /**
     * Inner exclusion radius around the player's feet in blocks (`0` = full reflection right
     * underneath the player's boots; raise to keep a clear zone around your feet).
     */
    val nearRadius by float("NearRadius", 0.0f, 0.0f..12.0f)

    /**
     * Minimum Fresnel reflection strength when looking steeply downward at blocks right around
     * the player's feet (`0` = strict physical grazing Fresnel, `1` = full mirror straight down).
     */
    val nearReflection by float("NearReflection", 0.12f, 0.0f..1.0f)

    /**
     * Smoothly extends upper-screen real-scene reflections into steep near-foot angles.
     * Keep at `0.0` (default) to avoid circular sky-wash rings at the bottom of the screen.
     */
    val nearSceneFill by float("NearSceneFill", 0.0f, 0.0f..1.0f)

    /** Stamps nearby players & mobs into the voxel reflection heightmap for live mirror reflections. */
    val reflectEntities by boolean("ReflectEntities", true)

    /** Renders animated drifting sky clouds in open-sky reflections. */
    val skyClouds by boolean("SkyClouds", true)

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        RainReflectionRenderer.dispose()
    }

    override fun onEnabled() {
        RainReflectionRenderer.reset()
    }

    override fun onDisabled() {
        RainReflectionRenderer.dispose()
    }

    enum class SurfaceMode(override val tag: String) : Tagged {
        BOTH("Both"),
        WATER("Water"),
        GROUND("Ground"),
        GROUND_REFLECT("GroundReflect"),
    }
}
