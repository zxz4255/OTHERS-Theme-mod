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

import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.misc.SelfDestruct
import net.ccbluex.liquidbounce.utils.client.clientIdentifier
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.Sound
import net.minecraft.client.sounds.WeighedSoundEvents
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.Resource
import net.minecraft.sounds.SoundEvent
import net.minecraft.util.valueproviders.ConstantFloat

object Cs2KnifeSoundRegistry {

    private val soundNames = listOf(
        "bknife_draw01",
        "bknife_draw02",
        "bknife_look01_a",
        "bknife_look01_ab",
        "bknife_look01_b",
        "bknife_look02_a",
        "bknife_look02_ab",
        "bknife_look02_b",
        "bknife_look03_a",
        "bknife_look03_ab",
        "bknife_look03_b",
        "knife_deploy1",
        "knife_push_attack1_heavy_01",
        "knife_push_attack1_heavy_02",
        "knife_push_attack1_heavy_03",
        "knife_push_attack1_heavy_04",
        "knife_push_draw",
        "knife_push_lookat_end",
        "knife_push_lookat_start",
        "knife_slash1",
        "knife_slash2",
        "stilletto_draw_01",
        "stilletto_flip_01",
        "stilletto_flip_02",
        "stilletto_flip_03",
        "stilletto_flip_04",
    )

    private val identifiers: Map<String, Identifier> = soundNames.associateWith { name ->
        clientIdentifier("cs2knife/$name")
    }

    private val soundEvents: Map<String, SoundEvent> = identifiers.mapValues { (_, id) ->
        SoundEvent.createVariableRangeEvent(id)
    }

    @JvmStatic
    fun registerSounds(
        registry: MutableMap<Identifier, WeighedSoundEvents>,
        cache: MutableMap<Identifier, Resource>
    ) {
        if (SelfDestruct.isDestructed) {
            return
        }

        for ((name, location) in identifiers) {
            val sound = Sound(
                location,
                ConstantFloat.of(1.0f),
                ConstantFloat.of(1.0f),
                1,
                Sound.Type.FILE,
                false,
                false,
                16
            )

            registry.putIfAbsent(location, WeighedSoundEvents(location, null).apply { addSound(sound) })
            cache.putIfAbsent(sound.path, Resource(mc.vanillaPackResources.fullResources()) {
                LiquidBounce.resource("cs2knife/sounds/$name.ogg")
            })
        }
    }

    @JvmStatic
    fun unregisterSounds() {
        val registry = mc.soundManager.registry
        for (location in identifiers.values) {
            registry.remove(location)
        }
    }

    /**
     * Resolves a TACZ pack sound effect string (e.g. `cs2_wt:melee/knife/bknife_draw01`)
     * to its bundled short sound name (`bknife_draw01`).
     */
    fun normalizeSoundKey(rawEffect: String): String =
        rawEffect.substringAfterLast('/').substringAfterLast(':').trim()

    fun play(rawEffect: String, volume: Float, pitch: Float = 1.0f) {
        if (volume <= 0.001f || SelfDestruct.isDestructed) {
            return
        }
        val key = normalizeSoundKey(rawEffect)
        val event = soundEvents[key] ?: return
        runCatching {
            mc.soundManager.play(SimpleSoundInstance.forUI(event, pitch, volume))
        }
    }
}
