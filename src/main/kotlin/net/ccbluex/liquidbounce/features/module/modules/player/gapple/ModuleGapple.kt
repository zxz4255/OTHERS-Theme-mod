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
package net.ccbluex.liquidbounce.features.module.modules.player.gapple

import kotlinx.coroutines.awaitCancellation
import net.ccbluex.liquidbounce.additions.realSelectedSlot
import net.ccbluex.liquidbounce.event.EventManager
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.MovementInputEvent
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.utils.movement.DirectionalInput
import net.ccbluex.liquidbounce.utils.network.sendPacketSilently
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket
import net.minecraft.network.protocol.game.ServerboundChatPacket
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket
import net.minecraft.network.protocol.game.ServerboundInteractPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3

@Suppress("TooManyFunctions", "MagicNumber")
object ModuleGapple : ClientModule("Gapple", ModuleCategories.PLAYER) {

    private val health by float("Health", 20.0f, 0.0f..40.0f, "HP")
    private val sendDelay by int("SendDelay", 10, 1..10, "ticks")
    private val stuck by boolean("Stuck", false)
    private val stopMove by boolean("StopMove", false)
    private val noCancelC02 by boolean("NoCancelC02", false)
    private val noC02 by boolean("NoC02", false)
    private val autoGapple by boolean("AutoGapple", true)
    private val smartGapple by boolean("SmartGapple", false)
    private val maxSmartDelay by int("MaxSmartDelay", 55, 1..200)
    private val progressBar by boolean("ProgressBar", true)
    private val enchanted by boolean("Enchanted", true)

    private val packetQueue = ArrayDeque<Packet<*>>()
    private var queueing = false
    private var blinking = false
    private var appleSlot = -1
    private var c03s = 0
    private var syncedServerSlot = -1
    private var noAppleWarned = false
    private var smartCooldown = 0
    private var smartDelayTicks = 15
    private var lastHealth = 0.0f
    private var lastGappleTime = 0L
    private var suppressReleaseTicks = 0
    private var freezeX = 0.0
    private var freezeY = 0.0
    private var freezeZ = 0.0

    override suspend fun enabledEffect() {
        queueing = false
        blinking = false
        packetQueue.clear()
        appleSlot = -1
        c03s = 0
        syncedServerSlot = -1
        noAppleWarned = false
        smartCooldown = 0
        smartDelayTicks = 15
        lastHealth = 0.0f
        lastGappleTime = 0L
        suppressReleaseTicks = 0

        try {
            awaitCancellation()
        } finally {
            queueing = false
            runCatching { stopQueue(true) }
            suppressReleaseTicks = 0
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (suppressReleaseTicks > 0) {
            suppressReleaseTicks--
        }

        if (!player.isAlive || mc.level == null) {
            queueing = false
            stopQueue(false)
            return@handler
        }

        if (smartGapple && lastGappleTime != 0L && System.currentTimeMillis() - lastGappleTime > 20000L) {
            smartDelayTicks = 15
            lastHealth = 0.0f
            smartCooldown = 0
            lastGappleTime = 0L
        }

        if (player.health >= health) {
            queueing = false
            if (blinking) {
                stopQueue(true)
            }
            smartCooldown = 0
            lastHealth = 0.0f
            return@handler
        }

        if (!queueing && smartGapple && smartCooldown > 0) {
            smartCooldown--
            return@handler
        }

        if (!queueing) {
            if (smartGapple) {
                lastHealth = player.health
            }
            c03s = 0
            appleSlot = findGappleSlot()
        }

        if (appleSlot !in 0 until 9) {
            queueing = false
            stopQueue(false)
            if (!noAppleWarned) {
                EventManager.callEvent(
                    NotificationEvent(
                        "Gapple",
                        "Hotbar has no usable golden apple, module stays enabled",
                        NotificationEvent.Severity.INFO,
                    ),
                )
                noAppleWarned = true
            }
            return@handler
        }

        noAppleWarned = false
        if (queueing) {
            if (stuck) {
                freezePlayer()
            }
            if (!blinking) {
                startQueue()
            }
        } else {
            queueing = true
        }

        syncServerSlot()
        if (c03s >= 32) {
            finishEating()
            return@handler
        }

        if (blinking && player.tickCount % sendDelay == 0) {
            releaseOne()
        }
    }

    @Suppress("unused")
    private val movementHandler = handler<MovementInputEvent> { event ->
        if (queueing && stopMove) {
            event.directionalInput = DirectionalInput.NONE
        }
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (event.origin != TransferOrigin.OUTGOING || event.isCancelled) {
            return@handler
        }

        val packet = event.packet
        if (suppressReleaseTicks > 0 &&
            packet is ServerboundPlayerActionPacket &&
            packet.action == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM
        ) {
            event.cancelEvent()
            return@handler
        }

        if (!blinking) {
            return@handler
        }

        when {
            packet is ServerboundSetCarriedItemPacket -> {
                val realSlot = player.inventory.realSelectedSlot
                if (packet.slot != realSlot) {
                    event.cancelEvent()
                    syncServerSlot()
                } else {
                    syncedServerSlot = packet.slot
                }
            }

            packet is ServerboundContainerClickPacket ||
                packet is ServerboundContainerClosePacket ||
                packet is ServerboundUseItemPacket ||
                packet is ServerboundChatPacket ||
                packet is ServerboundChatCommandPacket ||
                packet is ServerboundChatCommandSignedPacket ||
                packet is ServerboundClientCommandPacket ||
                (packet is ServerboundPlayerActionPacket &&
                    packet.action == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM) -> {
                return@handler
            }

            isAttackPacket(packet) && noCancelC02 -> {
                syncServerSlot()
            }

            packet is ServerboundMovePlayerPacket -> {
                c03s++
                packetQueue.add(packet)
                event.cancelEvent()
            }

            else -> {
                packetQueue.add(packet)
                event.cancelEvent()
            }
        }
    }

    @Suppress("unused")
    private val renderHandler = handler<OverlayRenderEvent> { event ->
        if (!progressBar || (!queueing && smartCooldown <= 0)) {
            return@handler
        }

        val context = event.context
        val width = 140
        val x = context.guiWidth() / 2 - width / 2
        val y = context.guiHeight() / 2 + 60
        val progress = if (queueing) {
            (c03s / 32.0f).coerceIn(0.0f, 1.0f)
        } else {
            (smartCooldown.toFloat() / maxOf(smartDelayTicks, 1).toFloat()).coerceIn(0.0f, 1.0f)
        }
        val filled = (width * progress).toInt()
        val percent = "${(progress * 100).toInt()}%"
        val color = if (queueing) 0xFF4677FF.toInt() else 0xFFFFA000.toInt()

        context.fill(x - 3, y - 3, x + width + 3, y + 10, 0x50000000)
        context.fill(x - 2, y - 2, x + width + 2, y + 9, 0x2A000000)
        context.fill(x, y, x + width, y + 7, 0x96000000.toInt())
        if (filled > 0) {
            context.fill(x, y, x + filled, y + 7, color)
        }
        context.text(mc.font, percent, x + width + 5, y, -1, false)
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        queueing = false
        stopQueue(false)
        syncedServerSlot = -1
        smartCooldown = 0
        smartDelayTicks = 15
        lastHealth = 0.0f
        lastGappleTime = 0L
        suppressReleaseTicks = 0
    }

    private fun isAttackPacket(packet: Packet<*>): Boolean =
        packet is ServerboundAttackPacket ||
            packet is ServerboundPunchPacket ||
            packet is ServerboundInteractPacket

    private fun findGappleSlot(): Int {
        for (slot in 0 until 9) {
            if (player.inventory.getItem(slot).isGapple()) {
                return slot
            }
        }
        return -1
    }

    private fun startQueue() {
        packetQueue.clear()
        c03s = 0
        blinking = true
        syncedServerSlot = -1
        syncServerSlot()
        freezeX = player.x
        freezeY = player.y
        freezeZ = player.z
    }

    private fun syncServerSlot() {
        val slot = player.inventory.realSelectedSlot
        if (slot in 0 until 9 && slot != syncedServerSlot) {
            sendPacketSilently(ServerboundSetCarriedItemPacket(slot))
            syncedServerSlot = slot
        }
    }

    private fun flushQueuedAttacks() {
        if (packetQueue.isEmpty()) {
            return
        }

        val remaining = ArrayDeque<Packet<*>>()
        while (packetQueue.isNotEmpty()) {
            val packet = packetQueue.removeFirst()
            if (isAttackPacket(packet)) {
                if (noC02) {
                    continue
                }
                sendPacketSilently(packet)
            } else {
                remaining.add(packet)
            }
        }
        packetQueue.addAll(remaining)
    }

    private fun releaseOne() {
        val packet = packetQueue.removeFirstOrNull() ?: return
        if (packet is ServerboundMovePlayerPacket) {
            c03s = maxOf(0, c03s - 1)
        }
        sendPacketSilently(packet)
    }

    private fun stopQueue(release: Boolean) {
        blinking = false
        if (release) {
            while (packetQueue.isNotEmpty()) {
                val packet = packetQueue.removeFirst()
                if (noC02 && isAttackPacket(packet)) {
                    continue
                }
                if (packet is ServerboundMovePlayerPacket) {
                    c03s = maxOf(0, c03s - 1)
                }
                sendPacketSilently(packet)
            }
        } else {
            packetQueue.clear()
        }
        c03s = 0
        syncedServerSlot = -1
    }

    private fun finishEating() {
        val apple = appleSlot
        if (apple !in 0 until 9) {
            queueing = false
            stopQueue(true)
            return
        }

        val originalSlot = player.inventory.realSelectedSlot
        val restoreSlot = if (originalSlot in 0 until 9) originalSlot else 0

        syncServerSlot()
        flushQueuedAttacks()

        sendPacketSilently(ServerboundSetCarriedItemPacket(apple))
        syncedServerSlot = apple
        player.inventory.selectedSlot = apple

        mc.gameMode?.useItem(player, InteractionHand.MAIN_HAND)
        suppressReleaseTicks = 2
        player.stopUsingItem()

        queueing = false
        stopQueue(true)

        sendPacketSilently(ServerboundSetCarriedItemPacket(restoreSlot))
        syncedServerSlot = restoreSlot
        player.inventory.selectedSlot = restoreSlot
        lastGappleTime = System.currentTimeMillis()

        if (autoGapple) {
            if (smartGapple) {
                val currentHealth = player.health
                if (lastHealth > 0.0f) {
                    smartDelayTicks += if (currentHealth > lastHealth) 5 else -5
                    smartDelayTicks = smartDelayTicks.coerceIn(0, maxSmartDelay)
                }
                lastHealth = currentHealth
                smartCooldown = smartDelayTicks
            } else {
                c03s = 0
                appleSlot = findGappleSlot()
            }
        } else {
            enabled = false
        }
    }

    private fun freezePlayer() {
        player.deltaMovement = Vec3.ZERO
        player.setPos(freezeX, freezeY, freezeZ)
    }

    private fun ItemStack.isGapple(): Boolean =
        item == Items.GOLDEN_APPLE || (enchanted && item == Items.ENCHANTED_GOLDEN_APPLE)
}
