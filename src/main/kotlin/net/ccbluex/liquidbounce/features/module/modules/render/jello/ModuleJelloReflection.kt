/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Ported from xiaozhuhou233/Jello-Next RainReflectionRenderer.
 */
package net.ccbluex.liquidbounce.features.module.modules.render.jello

import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories

/**
 * Jello-Next Rain Reflection module (SSR wet puddles + exposure heightmap + raindrop ripples),
 * rendered through Nextgen's RenderPearl post-process pipeline (no raw GL33C FBOs).
 */
object ModuleJelloReflection : ClientModule("JelloReflection", ModuleCategories.RENDER, state = false) {
    val alwaysWet by boolean("AlwaysWet", true)
    val strength by float("Strength", 0.95f, 0.1f..1.6f)
    val puddleScale by float("PuddleScale", 1.0f, 0.35f..2.5f)
    val rippleStrength by float("RippleStrength", 1.0f, 0.0f..2.5f)
    val maxDistance by float("MaxDistance", 46.0f, 16.0f..64.0f)

    override fun onDisabled() {
        JelloRainReflectionRenderer.closeResources()
    }
}
