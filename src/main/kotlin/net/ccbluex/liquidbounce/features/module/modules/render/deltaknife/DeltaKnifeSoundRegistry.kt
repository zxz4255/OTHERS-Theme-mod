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

package net.ccbluex.liquidbounce.features.module.modules.render.deltaknife

import com.google.gson.JsonParser
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.misc.SelfDestruct
import net.ccbluex.liquidbounce.utils.client.clientIdentifier
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.Sound
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.client.sounds.WeighedSoundEvents
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.Resource
import net.minecraft.sounds.SoundEvent
import net.minecraft.util.valueproviders.ConstantFloat
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ThreadLocalRandom

/**
 * Sound registry and sequence-aware playback engine for Delta Force `w01` ("重塑") weapon audio.
 *
 * Registers all 42 `.ogg` clips bundled under `deltaknife/sounds/` into Minecraft's sound manager,
 * maps `e01..e09` events from `sounds-manifest.json`, and supports `stopOnSequenceExit` so long
 * inspect flourishes cut cleanly when interrupted by an attack or slot change.
 */
object DeltaKnifeSoundRegistry {

    private val sampleIds = listOf(
        "12594355", "27109986", "28713517", "50852621", "67285578", "90034841",
        "101511647", "111099195", "156684860", "157519691", "161530786", "176117739",
        "178663813", "194722098", "223531972", "284264266", "358360695", "362963834",
        "366142630", "411468536", "423247991", "493221831", "529978553", "546254177",
        "588895065", "643206015", "647973338", "650682461", "681761742", "682752630",
        "712753377", "715457670", "728712566", "778902871", "796461029", "878663802",
        "901559209", "904617270", "955540655", "994360941", "1016182300", "1054685119",
    )

    private val identifiers: Map<String, Identifier> = sampleIds.associateWith { sampleId ->
        clientIdentifier("deltaknife/$sampleId")
    }

    private val soundEvents: Map<String, SoundEvent> = identifiers.mapValues { (_, id) ->
        SoundEvent.createVariableRangeEvent(id)
    }

    private val eventSamples: Map<String, List<String>> by lazy {
        runCatching {
            val raw = LiquidBounce.resourceToString("deltaknife/w01/sounds-manifest.json")
            val root = JsonParser.parseString(raw).asJsonObject
            val eventsObj = root.getAsJsonObject("events") ?: return@runCatching emptyMap()
            val out = HashMap<String, List<String>>()
            for ((eventKey, elem) in eventsObj.entrySet()) {
                val arr = elem.asJsonObject.getAsJsonArray("sampleIds") ?: continue
                val list = ArrayList<String>(arr.size())
                for (item in arr) {
                    val idStr = item.asString
                    if (idStr in soundEvents) list.add(idStr)
                }
                if (list.isNotEmpty()) out[eventKey] = list
            }
            out
        }.onFailure { t ->
            logger.warn("Failed to parse deltaknife sounds-manifest.json", t)
        }.getOrDefault(emptyMap())
    }

    private val lastPickedSample = HashMap<String, String>(16)
    private val activeSequenceSounds = CopyOnWriteArrayList<SoundInstance>()

    @JvmStatic
    fun registerSounds(
        registry: MutableMap<Identifier, WeighedSoundEvents>,
        cache: MutableMap<Identifier, Resource>,
    ) {
        if (SelfDestruct.isDestructed) return

        for ((sampleId, location) in identifiers) {
            val sound = Sound(
                location,
                ConstantFloat.of(1.0f),
                ConstantFloat.of(1.0f),
                1,
                Sound.Type.FILE,
                false,
                false,
                16,
            )
            registry.putIfAbsent(location, WeighedSoundEvents(location, null).apply { addSound(sound) })
            cache.putIfAbsent(sound.path, Resource(mc.vanillaPackResources.fullResources()) {
                LiquidBounce.resource("deltaknife/sounds/$sampleId.ogg")
            })
        }
    }

    @JvmStatic
    fun unregisterSounds() {
        stopAll()
        val registry = mc.soundManager.registry
        for (location in identifiers.values) {
            registry.remove(location)
        }
    }

    fun playEvent(eventId: String, volume: Float, stopOnExit: Boolean) {
        if (SelfDestruct.isDestructed || volume <= 0.001f) return
        val samples = eventSamples[eventId] ?: return
        if (samples.isEmpty()) return

        val chosen = if (samples.size == 1) {
            samples[0]
        } else {
            val prev = lastPickedSample[eventId]
            var idx = ThreadLocalRandom.current().nextInt(samples.size)
            if (samples[idx] == prev) {
                idx = (idx + 1) % samples.size
            }
            samples[idx]
        }
        lastPickedSample[eventId] = chosen

        val soundEvent = soundEvents[chosen] ?: return
        val instance = SimpleSoundInstance.forUI(soundEvent, 1.0f, volume.coerceIn(0.0f, 2.0f))
        if (stopOnExit) {
            activeSequenceSounds.add(instance)
        }
        mc.soundManager.play(instance)
    }

    fun stopSequenceSounds() {
        if (activeSequenceSounds.isEmpty()) return
        val sm = mc.soundManager
        for (inst in activeSequenceSounds) {
            runCatching { sm.stop(inst) }
        }
        activeSequenceSounds.clear()
    }

    fun stopAll() {
        stopSequenceSounds()
    }
}
