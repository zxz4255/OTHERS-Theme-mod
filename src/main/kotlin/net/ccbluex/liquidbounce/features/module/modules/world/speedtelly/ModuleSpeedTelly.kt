/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Speed-Telly engine (`dev.sprintbridge.*`) ported 100% from `speed-telly-main`
 * (Apache License 2.0, Copyright DanielAtias — see META-INF/speed-telly/NOTICE).
 */
package net.ccbluex.liquidbounce.features.module.modules.world.speedtelly

import com.mojang.blaze3d.platform.InputConstants
import dev.sprintbridge.client.SprintBridge
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.KeyboardKeyEvent
import net.ccbluex.liquidbounce.event.events.MouseButtonEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories

/**
 * 100% full-functionality port of `speed-telly-main` (`SpeedTelly` / `极速神桥`).
 *
 * Preserves every single subsystem of upstream Speed-Telly:
 *   - 4BF Opening Ledge planner (`OpeningLedge` + `FlatStrokePlanner`),
 *   - Classic 5-block Speed Telly, Two-support Flat Speed, and Recovery strokes (`SpeedFinish`, `ClassicRebound`),
 *   - 4-Block Unbraked Speed (`4B speed` 6-block extension),
 *   - Chained 4-Block Flat Telly (`FlatBridge`, `FlatLine`),
 *   - Clutch & Head-Hitter (`ClutchFinish`, `FinishStroke`, `FinishView`),
 *   - Smart hotbar `BlockStackCycle` (40–60% stack switchover),
 *   - Intentional Miss Queue (`queueMiss`),
 *   - Full `OffsetProfile` (`.telly` import/export across all 6 groups & 45 axes), `PresetBook`,
 *     `SpeedTellyScreen`, `OffsetScreen`, and `PresetScreen`.
 */
object ModuleSpeedTelly : ClientModule(
    name = "SpeedTelly",
    category = ModuleCategories.WORLD,
    aliases = listOf("Telly", "TellyBridge", "SprintBridge", "极速神桥", "神桥"),
    disableOnQuit = true,
) {

    enum class ActivationMode(override val tag: String) : Tagged {
        MODULE_ACTIVE("ModuleActive"),
        ON_FORWARD("OnForward"),
        HOLD_KEY("HoldKey"),
    }

    enum class TellyMode(override val tag: String) : Tagged {
        CLASSIC_SPEED("ClassicSpeed"),
        FOUR_BLOCK_UNBRAKED("FourBlockSpeed"),
        FLAT_BRIDGE("Flat4BF"),
    }

    enum class TurnSide(override val tag: String, val right: Boolean) : Tagged {
        RIGHT("Right", true),
        LEFT("Left", false),
    }

    enum class OffsetStyle(override val tag: String, val centered: Boolean) : Tagged {
        CENTER("Center", true),
        SIDE("Side", false),
    }

    val activation by enumChoice("Activation", ActivationMode.MODULE_ACTIVE)
    val bridgeMode by enumChoice("Mode", TellyMode.CLASSIC_SPEED)

    private val turnSideSetting = enumChoice("PlaceTurn", TurnSide.RIGHT).onChanged {
        SprintBridge.setTurnRight(it.right)
    }
    private val offsetStyleSetting = enumChoice("Offsets", OffsetStyle.CENTER).onChanged {
        SprintBridge.setCentered(it.centered)
    }
    private val blockChangerSetting = boolean("BlocksChanger", true).onChanged {
        SprintBridge.setChangeBlocks(it)
    }
    private val placementTurnSetting = int("LastBlockTurn", 94, 0..100, "%").onChanged {
        SprintBridge.setPlacementTurnPublic(it)
    }

    val holdKey by key("HoldKey", InputConstants.KEY_B)
        .visibleWhen { activation == ActivationMode.HOLD_KEY }
    val unbraked4BKey by key("Unbraked4BKey", InputConstants.KEY_V)
    val flatsKey by key("FlatsKey", InputConstants.KEY_N)
    val clutchHHKey by key("ClutchHHKey", InputConstants.UNKNOWN)
    val toggleDirKey by key("ToggleDirectionKey", InputConstants.KEY_RBRACKET)
    val queueMissKey by key("QueueMissKey", InputConstants.KEY_J)
    val openSettingsKey by key("OpenPanelKey", InputConstants.KEY_RSHIFT)

    private val queueMissTrigger = boolean("QueueMissNow", false).onChanged {
        if (it) {
            SprintBridge.queueMiss()
            queueMissNowReset()
        }
    }

    private val openPanelTrigger = boolean("OpenOffsetsGui", false).onChanged {
        if (it) {
            SprintBridge.openSettingsScreen()
            openPanelReset()
        }
    }

    private var holdKeyDown = false
    private var unbrakedKeyDown = false
    private var flatsKeyDown = false
    private var clutchKeyDown = false

    private fun queueMissNowReset() {
        if (queueMissTrigger.get()) queueMissTrigger.set(false)
    }

    private fun openPanelReset() {
        if (openPanelTrigger.get()) openPanelTrigger.set(false)
    }

    override val tag: String
        get() = SprintBridge.activeStatusTag()

    override fun onEnabled() {
        SprintBridge.ensureLoaded()
        SprintBridge.setTurnRight(turnSideSetting.get().right)
        SprintBridge.setCentered(offsetStyleSetting.get().centered)
        SprintBridge.setChangeBlocks(blockChangerSetting.get())
        SprintBridge.setPlacementTurnPublic(placementTurnSetting.get())
        holdKeyDown = false
        unbrakedKeyDown = false
        flatsKeyDown = false
        clutchKeyDown = false
        SprintBridge.setModuleRunning(true)
        syncVirtualInputs()
    }

    override fun onDisabled() {
        holdKeyDown = false
        unbrakedKeyDown = false
        flatsKeyDown = false
        clutchKeyDown = false
        SprintBridge.setModuleRunning(false)
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        holdKeyDown = false
        unbrakedKeyDown = false
        flatsKeyDown = false
        clutchKeyDown = false
        if (running) {
            SprintBridge.setModuleRunning(false)
            SprintBridge.setModuleRunning(true)
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (mc.gui.screen() != null) {
            holdKeyDown = false
            unbrakedKeyDown = false
            flatsKeyDown = false
            clutchKeyDown = false
        }
        // Keep ClickGUI settings synced if user changed options inside SpeedTellyScreen
        val wantRight = SprintBridge.isTurnRight()
        if (turnSideSetting.get().right != wantRight) {
            turnSideSetting.set(if (wantRight) TurnSide.RIGHT else TurnSide.LEFT)
        }
        val wantCenter = SprintBridge.isCentered()
        if (offsetStyleSetting.get().centered != wantCenter) {
            offsetStyleSetting.set(if (wantCenter) OffsetStyle.CENTER else OffsetStyle.SIDE)
        }
        val wantBlocks = SprintBridge.isChangeBlocks()
        if (blockChangerSetting.get() != wantBlocks) {
            blockChangerSetting.set(wantBlocks)
        }
        val wantTurn = SprintBridge.getPlacementTurnAmount()
        if (placementTurnSetting.get() != wantTurn) {
            placementTurnSetting.set(wantTurn)
        }

        syncVirtualInputs()
    }

    @Suppress("unused")
    private val keyHandler = handler<KeyboardKeyEvent> { event ->
        handleInput(event.key, event.isPressed, event.screen != null || mc.gui.screen() != null)
    }

    @Suppress("unused")
    private val mouseHandler = handler<MouseButtonEvent> { event ->
        handleInput(event.key, event.isPressed, event.screen != null || mc.gui.screen() != null)
    }

    private fun handleInput(inputKey: InputConstants.Key, pressed: Boolean, inScreen: Boolean) {
        if (inputKey == InputConstants.UNKNOWN) return
        if (inScreen) {
            if (!pressed) {
                if (inputKey == holdKey) holdKeyDown = false
                if (inputKey == unbraked4BKey) unbrakedKeyDown = false
                if (inputKey == flatsKey) flatsKeyDown = false
                if (inputKey == clutchHHKey) clutchKeyDown = false
                syncVirtualInputs()
            }
            return
        }

        if (inputKey == holdKey) holdKeyDown = pressed
        if (inputKey == unbraked4BKey) unbrakedKeyDown = pressed
        if (inputKey == flatsKey) flatsKeyDown = pressed
        if (inputKey == clutchHHKey) clutchKeyDown = pressed

        if (pressed) {
            when (inputKey) {
                toggleDirKey -> {
                    val nextRight = !SprintBridge.isTurnRight()
                    SprintBridge.setTurnRight(nextRight)
                    turnSideSetting.set(if (nextRight) TurnSide.RIGHT else TurnSide.LEFT)
                }
                queueMissKey -> SprintBridge.queueMiss()
                openSettingsKey -> SprintBridge.openSettingsScreen()
            }
        }
        syncVirtualInputs()
    }

    @JvmStatic
    fun syncVirtualInputs() {
        if (!running) {
            SprintBridge.setModuleRunning(false)
            return
        }
        SprintBridge.setModuleRunning(true)

        val mainActive = when (activation) {
            ActivationMode.MODULE_ACTIVE -> true
            ActivationMode.ON_FORWARD -> SprintBridge.isPhysicalForwardDown()
            ActivationMode.HOLD_KEY -> holdKeyDown || holdKey == InputConstants.UNKNOWN
        }
        val flatActive = flatsKeyDown || (bridgeMode == TellyMode.FLAT_BRIDGE && mainActive)
        val fourActive = unbrakedKeyDown || (bridgeMode == TellyMode.FOUR_BLOCK_UNBRAKED && mainActive)

        SprintBridge.activate.setDown(mainActive)
        SprintBridge.flats.setDown(flatActive)
        SprintBridge.unbraked.setDown(fourActive)
        SprintBridge.clutchHH.setDown(clutchKeyDown)
    }

}
