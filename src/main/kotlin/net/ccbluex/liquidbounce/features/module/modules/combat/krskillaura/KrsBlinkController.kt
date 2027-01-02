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
package net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura

import net.ccbluex.liquidbounce.additions.realSelectedSlot
import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.utils.client.SilentHotbar
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.kotlin.EventPriorityConvention.CRITICAL_MODIFICATION
import net.ccbluex.liquidbounce.utils.network.sendPacketSilently
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.phys.Vec3
import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap

/**
 * 1:1 port of Krs `BlinkUtil` packet buffering & flush semantics used by Krs `KillAura` AutoBlock & Lag modes.
 */
object KrsBlinkUtil : EventListener {

    private const val MAX_BUFFERED_PACKETS = 2048
    private val packets = ArrayDeque<Packet<*>>()
    private val flushLock = Any()

    private var resetPosition: Vec3? = null
    private var prevYMotion: Double? = null
    private var started = false

    @Volatile
    var limiter = false
        private set

    @Volatile
    var blinking = false
        private set

    fun init() {
        // Registers event handlers.
    }

    fun doBlink() {
        val player = mc.player ?: return
        blinking = true
        if (prevYMotion == null) {
            prevYMotion = player.deltaMovement.y
        }
        if (!started) {
            val box = player.boundingBox
            resetPosition = Vec3(player.x, box.minY, player.z)
            started = true
        }
    }

    @JvmOverloads
    fun sync(blinkSync: Boolean, noSyncResetPos: Boolean = true) {
        if (blinkSync) {
            synchronized(flushLock) {
                val pending = synchronized(packets) { drainPackets() }
                flushPackets(pending)
            }
            resetPosition = null
        } else {
            synchronized(flushLock) {
                val prevLimiter = limiter
                try {
                    limiter = true
                    synchronized(packets) { packets.clear() }
                } finally {
                    limiter = prevLimiter
                }
            }
            if (noSyncResetPos) {
                val player = mc.player
                val resetPos = resetPosition
                if (resetPos != null && player != null) {
                    player.setPos(resetPos)
                }
                val yMot = prevYMotion
                if (yMot != null && player != null) {
                    val dm = player.deltaMovement
                    player.setDeltaMovement(dm.x, yMot, dm.z)
                }
            }
        }
    }

    fun stopBlink() {
        synchronized(flushLock) {
            synchronized(packets) { packets.clear() }
        }
        resetPosition = null
        prevYMotion = null
        started = false
        blinking = false
    }

    private fun addPacket(packet: Packet<*>) {
        synchronized(flushLock) {
            var overflow: ArrayDeque<Packet<*>>? = null
            synchronized(packets) {
                packets.addLast(packet)
                if (packets.size >= MAX_BUFFERED_PACKETS) {
                    overflow = drainPackets()
                }
            }
            if (overflow != null) {
                flushPackets(overflow!!)
            }
        }
    }

    private fun drainPackets(): ArrayDeque<Packet<*>> {
        val drained = ArrayDeque<Packet<*>>(packets)
        packets.clear()
        return drained
    }

    private fun flushPackets(pending: ArrayDeque<Packet<*>>) {
        if (pending.isEmpty()) return
        val prevLimiter = limiter
        try {
            limiter = true
            while (pending.isNotEmpty()) {
                val packet = pending.removeFirst()
                try {
                    sendPacketSilently(packet)
                } catch (_: RuntimeException) {
                    pending.addFirst(packet)
                    while (pending.size > MAX_BUFFERED_PACKETS) {
                        pending.removeLast()
                    }
                    synchronized(packets) {
                        packets.addAll(pending)
                    }
                    return
                }
            }
        } finally {
            limiter = prevLimiter
        }
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        stopBlink()
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent>(priority = CRITICAL_MODIFICATION) { event ->
        if (event.origin != TransferOrigin.OUTGOING) return@handler
        if (mc.player == null || mc.level == null) return@handler

        val packet = event.packet

        if (ModuleKrsKillAura.isSendingSpreadTeleportPacket()) {
            return@handler
        }

        if (packet is ServerboundMovePlayerPacket && ModuleKrsKillAura.shouldSuppressMovementDuringSpreadTeleport()) {
            event.cancelEvent()
            return@handler
        }

        if (blinking && !limiter) {
            val shouldQueue = packet is ServerboundMovePlayerPacket.Pos ||
                packet is ServerboundMovePlayerPacket.Rot ||
                packet is ServerboundMovePlayerPacket.PosRot ||
                packet is ServerboundMovePlayerPacket.StatusOnly ||
                packet is ServerboundPlayerCommandPacket ||
                packet is ServerboundUseItemOnPacket ||
                packet is ServerboundPlayerActionPacket ||
                packet is ServerboundUseItemPacket

            if (shouldQueue) {
                event.cancelEvent()
                addPacket(packet)
            }
        }
    }
}

/**
 * 1:1 port of Krs `ItemUseHold` preventing `Minecraft.handleKeybinds` from releasing held use-items
 * while Krs KillAura AutoBlock (`Vanilla` / `Legit`) or Bow charging owns item use.
 */
object KrsItemUseHold {

    private val holders: MutableSet<Any> = Collections.newSetFromMap(IdentityHashMap())
    private var releasing = false

    @JvmStatic
    fun hold(owner: Any) {
        holders.add(owner)
    }

    @JvmStatic
    fun release(owner: Any) {
        holders.remove(owner)
    }

    @JvmStatic
    fun shouldBlockRelease(): Boolean = !releasing && holders.isNotEmpty()

    @JvmStatic
    fun forceRelease(block: () -> Unit) {
        releasing = true
        try {
            block()
        } finally {
            releasing = false
        }
    }
}

/**
 * 1:1 port of Krs `PlayerUtil` slot spoofing & swing helpers.
 */
object KrsPlayerUtil {

    private const val MAX_SPOOF_RELEASE_TICKS = 10
    private val SPOOF_OWNER = Any()

    fun sendSwing(visualSwing: Boolean, hand: InteractionHand = InteractionHand.MAIN_HAND) {
        val player = mc.player ?: return
        if (visualSwing) {
            mc.connection?.send(ServerboundPunchPacket.INSTANCE)
        } else {
            player.swing(hand, player.getItemInHand(hand).attackAnimation, false)
            mc.connection?.send(ServerboundPunchPacket.INSTANCE)
        }
    }

    fun selectHotbarSlotSpoofed(slot: Int) {
        val player = mc.player ?: return
        if (!Inventory.isHotbarSlot(slot)) return
        SilentHotbar.selectSlotSilently(SPOOF_OWNER, slot, MAX_SPOOF_RELEASE_TICKS)
        if (mc.gameMode != null) {
            mc.gameMode!!.ensureHasSentCarriedItem()
        } else {
            mc.connection?.send(ServerboundSetCarriedItemPacket(slot))
        }
    }

    fun restoreHotbarSlotSpoof() {
        val player = mc.player ?: return
        if (SilentHotbar.isSlotModifiedBy(SPOOF_OWNER)) {
            SilentHotbar.resetSlot(SPOOF_OWNER)
            if (mc.gameMode != null) {
                mc.gameMode!!.ensureHasSentCarriedItem()
            } else {
                mc.connection?.send(ServerboundSetCarriedItemPacket(player.inventory.realSelectedSlot))
            }
        }
    }

    fun isSlotSpoofed(): Boolean = SilentHotbar.isSlotModifiedBy(SPOOF_OWNER)
}
