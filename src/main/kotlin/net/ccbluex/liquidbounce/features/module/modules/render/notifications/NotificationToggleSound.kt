/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 */
package net.ccbluex.liquidbounce.features.module.modules.render.notifications

import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.sounds.SoundEvent

/**
 * Shared deduplicated toggle sound player for all notification renderers
 * (LiquidBounce Notifications, Pharos HUD Notifications, HUD Notifications Component,
 * and Southside HUD Notifications), using the project's `notification_toggle_enable.ogg`
 * and `notification_toggle_disable.ogg`.
 */
object NotificationToggleSound {

    private val ENABLE_SOUND: SoundEvent = SoundEvent.createVariableRangeEvent(
        LiquidBounce.identifier("notification_toggle_enable")
    )
    private val DISABLE_SOUND: SoundEvent = SoundEvent.createVariableRangeEvent(
        LiquidBounce.identifier("notification_toggle_disable")
    )

    private const val DEDUP_WINDOW_NS = 45_000_000L // 45 ms

    @Volatile
    private var lastKey: String = ""

    @Volatile
    private var lastPlayNs: Long = 0L

    @JvmStatic
    fun playForEvent(event: NotificationEvent, volume: Float = 0.6f) {
        val enabled = when (event.severity) {
            NotificationEvent.Severity.ENABLED -> true
            NotificationEvent.Severity.DISABLED -> false
            else -> return
        }
        play(enabled, event.message, volume)
    }

    @JvmStatic
    fun play(enabled: Boolean, dedupTag: String, volume: Float = 0.6f) {
        val safeVolume = volume.coerceIn(0f, 1f)
        if (safeVolume <= 0f) return

        val key = "${if (enabled) 1 else 0}:$dedupTag"
        val now = System.nanoTime()
        synchronized(this) {
            if (key == lastKey && now - lastPlayNs < DEDUP_WINDOW_NS) {
                return
            }
            lastKey = key
            lastPlayNs = now
        }

        val sound = if (enabled) ENABLE_SOUND else DISABLE_SOUND
        mc.execute {
            runCatching {
                mc.soundManager.play(SimpleSoundInstance.forUI(sound, 1.0f, safeVolume))
            }.onFailure {
                logger.warn("Failed to play notification toggle sound", it)
            }
        }
    }
}
