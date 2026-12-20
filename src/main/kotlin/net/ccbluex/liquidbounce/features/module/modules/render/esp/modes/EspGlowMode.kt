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
package net.ccbluex.liquidbounce.features.module.modules.render.esp.modes

import net.ccbluex.liquidbounce.render.engine.type.Color4b

object EspGlowMode : EspMode("Glow", requiresTrueSight = true) {
    /**
     * Video2.mp4 / Pharos glowing lavender-white silhouette chams + razor-sharp white outline + soft bloom.
     */
    val pharosGlow by boolean("PharosGlow", true)
    val fillAlpha by float("FillAlpha", 0.42f, 0.0f..0.90f)
        .visibleWhen { pharosGlow }
    val outlineWidth by float("OutlineWidth", 1.8f, 0.8f..4.0f, "px")
        .visibleWhen { pharosGlow }
    val bloomRadius by float("BloomRadius", 10.5f, 2.0f..18.0f, "px")
        .visibleWhen { pharosGlow }
    val bloomStrength by float("BloomStrength", 0.85f, 0.0f..1.50f)
        .visibleWhen { pharosGlow }
    val rimColor by color("RimColor", Color4b(255, 255, 255, 255))
        .visibleWhen { pharosGlow }
}
