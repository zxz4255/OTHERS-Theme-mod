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

package net.ccbluex.liquidbounce.features.module.modules.render

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.misc.SelfDestruct
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b

/**
 * Controls the 100% natively rendered LiquidBounce Title Screen & Multiplayer UI system.
 *
 * Supports:
 * - Authentic Web LiquidBounce Classic layout & animations
 * - Outward-tilted 3D Perspective Card mode with an embedded live interactive right-side Server Browser
 * - Original LiquidBounce Aurora shader background, Flux Blob & Flux Bubble shader backgrounds, or Vanilla panorama
 */
object ModuleTitleScreen : ClientModule("TitleScreen", ModuleCategories.RENDER, state = true) {

    var layoutStyle by enumChoice("LayoutStyle", LayoutStyle.WANDERING_EARTH)
    var backgroundStyle by enumChoice("BackgroundStyle", BackgroundStyle.WANDERING_EARTH)
    val accentColor by color("AccentColor", Color4b(70, 119, 255, 255))

    val cardTiltAngle by float("CardTiltAngle", 24f, 8f..42f)
        .visibleWhen { layoutStyle == LayoutStyle.CARDS_3D }
    val cardExtrusion by float("CardExtrusion", 14f, 4f..28f)
        .visibleWhen { layoutStyle == LayoutStyle.CARDS_3D }
    val cardPerspective by float("CardPerspective", 1150f, 650f..2000f)
        .visibleWhen { layoutStyle == LayoutStyle.CARDS_3D }
    val cardHoverPop by float("CardHoverPop", 34f, 8f..72f)
        .visibleWhen { layoutStyle == LayoutStyle.CARDS_3D }
    val cardMouseParallax by float("CardMouseParallax", 1.0f, 0.0f..2.0f)
        .visibleWhen { layoutStyle == LayoutStyle.CARDS_3D }

    val replaceMultiplayer by boolean("ReplaceMultiplayer", true)

    /** Temporary runtime flag toggled by the "Basic Mode" button on the Title Screen. */
    @Volatile
    var basicModeOverride: Boolean = false

    /**
     * Note: [ClientModule.running] requires being in-game; the Title Screen runs outside a world,
     * so we check [enabled] and [SelfDestruct.isDestructed] directly.
     */
    val active: Boolean
        get() = enabled && !SelfDestruct.isDestructed && !basicModeOverride

    fun cycleBackground(): BackgroundStyle {
        val entries = BackgroundStyle.entries
        val next = entries[(backgroundStyle.ordinal + 1) % entries.size]
        backgroundStyle = next
        return next
    }

    fun toggleLayoutStyle(): LayoutStyle {
        val entries = LayoutStyle.entries
        val next = entries[(layoutStyle.ordinal + 1) % entries.size]
        layoutStyle = next
        return next
    }

    override fun onEnabled() {
        basicModeOverride = false
    }

    enum class LayoutStyle(override val tag: String) : Tagged {
        CLASSIC("Classic"),
        CARDS_3D("3DCards"),
        WANDERING_EARTH("WanderingEarth"),
    }

    enum class BackgroundStyle(override val tag: String, val label: String) : Tagged {
        AURORA("Aurora", "LB Aurora"),
        FLUX_BLOB("FluxBlob", "Flux Blob"),
        FLUX_BUBBLE("FluxBubble", "Flux Bubble"),
        WANDERING_EARTH("WanderingEarth", "Wandering Earth"),
        VANILLA("Vanilla", "Vanilla"),
    }
}
