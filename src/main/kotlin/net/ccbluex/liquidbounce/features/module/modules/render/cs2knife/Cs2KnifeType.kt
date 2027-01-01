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

package net.ccbluex.liquidbounce.features.module.modules.render.cs2knife

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.utils.client.clientIdentifier
import net.minecraft.resources.Identifier

enum class Cs2KnifeMachineKind {
    DEFAULT,
    BUTTERFLY,
    CSS,
    SKELETON,
    TALON
}

enum class Cs2M9Skin(override val tag: String, val textureFile: String) : Tagged {
    DEFAULT("Default", "m9_uv.png"),
    PURPLE("Purple", "m9_purple_uv.png"),
    ALT("Alt", "m9_alt_uv.png");

    val textureId: Identifier = clientIdentifier("textures/cs2knife/$textureFile")
}

enum class Cs2KnifeType(
    override val tag: String,
    val id: String,
    val machineKind: Cs2KnifeMachineKind,
    val hasDualHands: Boolean = false
) : Tagged {
    BAYONET("Bayonet", "bayonet", Cs2KnifeMachineKind.DEFAULT),
    BUTTERFLY("Butterfly", "butterfly", Cs2KnifeMachineKind.BUTTERFLY),
    CSS("ClassicKnife", "css", Cs2KnifeMachineKind.CSS),
    KARAMBIT("Karambit", "karambit", Cs2KnifeMachineKind.DEFAULT),
    M9("M9Bayonet", "m9", Cs2KnifeMachineKind.DEFAULT),
    PUSH("ShadowDaggers", "push", Cs2KnifeMachineKind.DEFAULT, hasDualHands = true),
    SKELETON("Skeleton", "skeleton", Cs2KnifeMachineKind.SKELETON),
    STILETTO("Stiletto", "stiletto", Cs2KnifeMachineKind.DEFAULT),
    TACTICAL("Huntsman", "tactical", Cs2KnifeMachineKind.DEFAULT),
    TALON("Talon", "talon", Cs2KnifeMachineKind.TALON);

    val geoResourcePath: String = "cs2knife/geo/${id}_geo.json"
    val animationResourcePath: String = "cs2knife/animations/$id.animation.json"
    val defaultTextureId: Identifier = clientIdentifier("textures/cs2knife/${id}_uv.png")

    fun resolveTexture(m9Skin: Cs2M9Skin): Identifier =
        if (this == M9) m9Skin.textureId else defaultTextureId
}
