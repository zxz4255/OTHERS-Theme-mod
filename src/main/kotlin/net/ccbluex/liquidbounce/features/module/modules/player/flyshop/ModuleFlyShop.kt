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
package net.ccbluex.liquidbounce.features.module.modules.player.flyshop

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.additions.grabWithoutClosingScreen
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.KeyboardKeyEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AnvilScreen
import net.minecraft.client.gui.screens.inventory.BeaconScreen
import net.minecraft.client.gui.screens.inventory.BlastFurnaceScreen
import net.minecraft.client.gui.screens.inventory.BrewingStandScreen
import net.minecraft.client.gui.screens.inventory.CartographyTableScreen
import net.minecraft.client.gui.screens.inventory.ContainerScreen
import net.minecraft.client.gui.screens.inventory.CraftingScreen
import net.minecraft.client.gui.screens.inventory.DispenserScreen
import net.minecraft.client.gui.screens.inventory.EnchantmentScreen
import net.minecraft.client.gui.screens.inventory.FurnaceScreen
import net.minecraft.client.gui.screens.inventory.HopperScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.gui.screens.inventory.LoomScreen
import net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen
import net.minecraft.client.gui.screens.inventory.SmokerScreen
import net.minecraft.client.gui.screens.inventory.StonecutterScreen
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.PlayerEnderChestContainer
import net.minecraft.world.level.block.entity.BarrelBlockEntity

object ModuleFlyShop : ClientModule("FlyShop", ModuleCategories.PLAYER) {

    private val playerInventory by boolean("PlayerInventory", true)
    private val chest by boolean("Chest", true)
    private val barrel by boolean("Barrel", true)
    private val enderChest by boolean("EnderChest", true)
    private val shulker by boolean("ShulkerBox", true)
    private val furnace by boolean("Furnace", true)
    private val smoker by boolean("Smoker", true)
    private val blastFurnace by boolean("BlastFurnace", true)
    private val hopper by boolean("Hopper", true)
    private val dispenser by boolean("Dispenser", true)
    private val crafting by boolean("CraftingTable", true)
    private val anvil by boolean("Anvil", true)
    private val enchanting by boolean("Enchanting", true)
    private val brewing by boolean("BrewingStand", true)
    private val cartography by boolean("CartographyTable", true)
    private val loom by boolean("Loom", true)
    private val stonecutter by boolean("Stonecutter", true)
    private val beacon by boolean("Beacon", true)
    private val reopenKey by bind("ReopenKey")

    private var hiddenScreen: AbstractContainerScreen<*>? = null
    private var shown = false

    internal val retainedScreenOrNull: AbstractContainerScreen<*>?
        get() = hiddenScreen

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val player = mc.player ?: return@handler
        val screen = mc.gui.screen()

        if (screen !is AbstractContainerScreen<*> || !isTargetScreen(screen)) {
            hiddenScreen = null
            shown = false
            return@handler
        }

        if (player.containerMenu !== screen.menu) {
            hiddenScreen = null
            shown = false
            return@handler
        }

        if (hiddenScreen !== screen) {
            hiddenScreen = screen
            shown = false
        }

        if (!shown && !mc.mouseHandler.isMouseGrabbed) {
            mc.mouseHandler.grabWithoutClosingScreen()
        }
    }

    @Suppress("unused")
    private val reopenHandler = handler<KeyboardKeyEvent> { event ->
        if (!reopenKey.matchesKeyPress(event)) {
            return@handler
        }

        val screen = mc.gui.screen() as? AbstractContainerScreen<*> ?: return@handler
        if (!isTargetScreen(screen) || mc.player?.containerMenu !== screen.menu) {
            return@handler
        }

        hiddenScreen = screen
        shown = !shown
        if (shown) {
            mc.mouseHandler.releaseMouse()
        } else if (!mc.mouseHandler.isMouseGrabbed) {
            mc.mouseHandler.grabWithoutClosingScreen()
        }
    }

    override fun onDisabled() {
        hiddenScreen = null
        shown = false
    }

    fun shouldHide(screen: Screen?): Boolean {
        if (!enabled || screen !is AbstractContainerScreen<*>) {
            return false
        }

        if (screen === hiddenScreen && shown) {
            return false
        }

        return isTargetScreen(screen)
    }

    fun allowsGameInput(screen: Screen?): Boolean = shouldHide(screen)

    @Suppress("unused")
    private val hotbarKeyHandler = handler<KeyboardKeyEvent> { event ->
        if (!event.isPressed) {
            return@handler
        }

        val screen = mc.gui.screen() ?: return@handler
        if (!shouldHide(screen)) {
            return@handler
        }

        val index = event.key.value - InputConstants.KEY_1
        if (index in 0 until 9) {
            mc.player?.inventory?.selectedSlot = index
        }
    }

    private fun isTargetScreen(screen: AbstractContainerScreen<*>): Boolean =
        isStorageScreen(screen) || isCraftingScreen(screen) || isUtilityScreen(screen)

    private fun isStorageScreen(screen: AbstractContainerScreen<*>): Boolean = when (screen) {
        is InventoryScreen -> playerInventory
        is ShulkerBoxScreen -> shulker
        is ContainerScreen -> isChestEnabled(screen)
        is HopperScreen -> hopper
        is DispenserScreen -> dispenser
        else -> false
    }

    private fun isCraftingScreen(screen: AbstractContainerScreen<*>): Boolean = when (screen) {
        is CraftingScreen -> crafting
        is AnvilScreen -> anvil
        is EnchantmentScreen -> enchanting
        is BrewingStandScreen -> brewing
        is CartographyTableScreen -> cartography
        is LoomScreen -> loom
        is StonecutterScreen -> stonecutter
        else -> false
    }

    private fun isUtilityScreen(screen: AbstractContainerScreen<*>): Boolean = when (screen) {
        is FurnaceScreen -> furnace
        is SmokerScreen -> smoker
        is BlastFurnaceScreen -> blastFurnace
        is BeaconScreen -> beacon
        else -> false
    }

    private fun isChestEnabled(screen: ContainerScreen): Boolean {
        val menu = screen.menu as? ChestMenu ?: return chest
        return when (menu.container) {
            is PlayerEnderChestContainer -> enderChest
            is BarrelBlockEntity -> barrel
            else -> chest
        }
    }
}
