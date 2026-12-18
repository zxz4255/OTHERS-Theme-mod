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
package net.ccbluex.liquidbounce.ui.common

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.utils.client.clientIdentifier
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.resources.Identifier

/**
 * Registry of all bundled UI and HUD icons rasterized from 043's theme assets.
 */
object UiIcons {

    // Watermark 2-layer logo
    val WATERMARK_FG: Identifier = clientIdentifier("textures/ui/hud/watermark_fg.png")
    val WATERMARK_BADGE: Identifier = clientIdentifier("textures/ui/hud/watermark_badge.png")

    // ClickGUI category & control icons
    val CATEGORY_CLIENT: Identifier = clientIdentifier("textures/ui/clickgui/icon-client.png")
    val CLIENT: Identifier = CATEGORY_CLIENT
    val CATEGORY_COMBAT: Identifier = clientIdentifier("textures/ui/clickgui/icon-combat.png")
    val CATEGORY_PLAYER: Identifier = clientIdentifier("textures/ui/clickgui/icon-player.png")
    val CATEGORY_MOVEMENT: Identifier = clientIdentifier("textures/ui/clickgui/icon-movement.png")
    val CATEGORY_RENDER: Identifier = clientIdentifier("textures/ui/clickgui/icon-render.png")
    val CATEGORY_WORLD: Identifier = clientIdentifier("textures/ui/clickgui/icon-world.png")
    val CATEGORY_MISC: Identifier = clientIdentifier("textures/ui/clickgui/icon-misc.png")
    val CATEGORY_EXPLOIT: Identifier = clientIdentifier("textures/ui/clickgui/icon-exploit.png")
    val CATEGORY_FUN: Identifier = clientIdentifier("textures/ui/clickgui/icon-fun.png")

    val CROSS: Identifier = clientIdentifier("textures/ui/clickgui/icon-cross.png")
    val DRAG: Identifier = clientIdentifier("textures/ui/clickgui/icon-drag.png")
    val OPEN_FILE: Identifier = clientIdentifier("textures/ui/clickgui/icon-open-file.png")
    val RESET: Identifier = clientIdentifier("textures/ui/clickgui/icon-reset.png")
    val SETTINGS_EXPAND: Identifier = clientIdentifier("textures/ui/clickgui/icon-settings-expand.png")
    val TICK: Identifier = clientIdentifier("textures/ui/clickgui/icon-tick.png")
    val TICK_CHECKED: Identifier = clientIdentifier("textures/ui/clickgui/icon-tick-checked.png")
    val LOCATE: Identifier = clientIdentifier("textures/ui/clickgui/icon-locate.png")
    val SEARCH: Identifier = clientIdentifier("textures/ui/clickgui/icon-search.png")

    // HUD Hotbar icons
    val HOTBAR_FOOD: Identifier = clientIdentifier("textures/ui/hud/hotbar/icon-food.png")
    val HOTBAR_HEART: Identifier = clientIdentifier("textures/ui/hud/hotbar/icon-heart.png")
    val HOTBAR_SHIELD: Identifier = clientIdentifier("textures/ui/hud/hotbar/icon-shield.png")

    // HUD KeyBinds icon
    val KEYBINDS: Identifier = clientIdentifier("textures/ui/hud/keybinds/icon-keybinds.png")

    // HUD Notification icons
    val NOTIFY_ERROR: Identifier = clientIdentifier("textures/ui/hud/notification/icon-error.png")
    val NOTIFY_INFO: Identifier = clientIdentifier("textures/ui/hud/notification/icon-info.png")
    val NOTIFY_SUCCESS: Identifier = clientIdentifier("textures/ui/hud/notification/icon-success.png")
    val NOTIFY_TOGGLE: Identifier = clientIdentifier("textures/ui/hud/notification/icon-toggle.png")

    // HUD TargetHud icons
    val TARGET_HEALTH: Identifier = clientIdentifier("textures/ui/hud/targethud/icon-health.png")
    val TARGET_ABSORPTION: Identifier = clientIdentifier("textures/ui/hud/targethud/icon-absorption.png")
    val TARGET_ARMOR: Identifier = clientIdentifier("textures/ui/hud/targethud/icon-armor.png")
    val TARGET_ARMOR_WHITE: Identifier = clientIdentifier("textures/ui/hud/targethud/icon-armor-white.png")
    val STEVE_FACE: Identifier = clientIdentifier("textures/ui/hud/targethud/steve.png")

    // Official LiquidBounce Menu & Title Screen icons (rasterized from src-theme/public/img/menu/*.svg)
    val MENU_SINGLEPLAYER: Identifier = clientIdentifier("textures/ui/menu/icon-singleplayer.png")
    val MENU_MULTIPLAYER: Identifier = clientIdentifier("textures/ui/menu/icon-multiplayer.png")
    val MENU_REALMS: Identifier = clientIdentifier("textures/ui/menu/icon-realms.png")
    val MENU_LIQUIDBOUNCE: Identifier = clientIdentifier("textures/ui/menu/icon-liquidbounce.png")
    val MENU_OPTIONS: Identifier = clientIdentifier("textures/ui/menu/icon-options.png")
    val MENU_PROXYMANAGER: Identifier = clientIdentifier("textures/ui/menu/icon-proxymanager.png")
    val MENU_CLICKGUI: Identifier = clientIdentifier("textures/ui/menu/icon-clickgui.png")
    val MENU_SCRIPTS: Identifier = clientIdentifier("textures/ui/menu/icon-scripts.png")
    val MENU_BACK_LARGE: Identifier = clientIdentifier("textures/ui/menu/icon-back-large.png")
    val MENU_BACK: Identifier = clientIdentifier("textures/ui/menu/icon-back.png")
    val MENU_EXIT: Identifier = clientIdentifier("textures/ui/menu/icon-exit.png")
    val MENU_EYE: Identifier = clientIdentifier("textures/ui/menu/icon-eye.png")
    val MENU_CHANGE_BACKGROUND: Identifier = clientIdentifier("textures/ui/menu/icon-change-background.png")
    val MENU_CUSTOMIZE: Identifier = clientIdentifier("textures/ui/menu/icon-customize.png")
    val MENU_NODEBB: Identifier = clientIdentifier("textures/ui/menu/icon-nodebb.png")
    val MENU_GITHUB: Identifier = clientIdentifier("textures/ui/menu/icon-github.png")
    val MENU_DISCORD: Identifier = clientIdentifier("textures/ui/menu/icon-discord.png")
    val MENU_TWITTER: Identifier = clientIdentifier("textures/ui/menu/icon-twitter.png")
    val MENU_YOUTUBE: Identifier = clientIdentifier("textures/ui/menu/icon-youtube.png")
    val MENU_LIQUIDBOUNCE_NET: Identifier = clientIdentifier("textures/ui/menu/icon-liquidbounce-net.png")
    val MENU_CLIPBOARD: Identifier = clientIdentifier("textures/ui/menu/icon-clipboard.png")
    val MENU_RANDOM: Identifier = clientIdentifier("textures/ui/menu/icon-random.png")
    val MENU_PEN: Identifier = clientIdentifier("textures/ui/menu/icon-pen.png")
    val MENU_PEN_2: Identifier = clientIdentifier("textures/ui/menu/icon-pen-2.png")
    val MENU_SEARCH: Identifier = clientIdentifier("textures/ui/menu/icon-search.png")
    val MENU_PLUS_CIRCLE: Identifier = clientIdentifier("textures/ui/menu/icon-plus-circle.png")
    val MENU_PLANE: Identifier = clientIdentifier("textures/ui/menu/icon-plane.png")
    val MENU_REFRESH: Identifier = clientIdentifier("textures/ui/menu/icon-refresh.png")
    val MENU_PLAY: Identifier = clientIdentifier("textures/ui/menu/icon-play.png")
    val MENU_TRASH: Identifier = clientIdentifier("textures/ui/menu/icon-trash.png")
    val MENU_SERVER: Identifier = clientIdentifier("textures/ui/menu/icon-server.png")
    val MENU_USER: Identifier = clientIdentifier("textures/ui/menu/icon-user.png")
    val MENU_STAR: Identifier = clientIdentifier("textures/ui/menu/icon-star.png")
    val MENU_CHECK: Identifier = clientIdentifier("textures/ui/menu/icon-check.png")
    val MENU_CLOSE: Identifier = clientIdentifier("textures/ui/menu/icon-close.png")
    val MENU_DISCONNECT: Identifier = clientIdentifier("textures/ui/menu/icon-disconnect.png")
    val MENU_INFO: Identifier = clientIdentifier("textures/ui/menu/icon-info.png")
    val MENU_LOCK: Identifier = clientIdentifier("textures/ui/menu/icon-lock.png")

    // HUD Taco frames (12 frames @ 70ms per frame)
    const val TACO_FRAME_COUNT = 12
    const val TACO_FRAME_DURATION_MS = 70L
    val TACO_FRAMES: List<Identifier> = (0 until TACO_FRAME_COUNT).map { idx ->
        clientIdentifier("textures/ui/hud/taco/frame_$idx.png")
    }

    fun tacoFrame(index: Int): Identifier = TACO_FRAMES[index.mod(TACO_FRAME_COUNT)]

    private val tabGuiCategoryIcons: Map<String, Identifier> = mapOf(
        "combat" to clientIdentifier("textures/ui/hud/tabgui/combat.png"),
        "player" to clientIdentifier("textures/ui/hud/tabgui/player.png"),
        "movement" to clientIdentifier("textures/ui/hud/tabgui/movement.png"),
        "render" to clientIdentifier("textures/ui/hud/tabgui/render.png"),
        "world" to clientIdentifier("textures/ui/hud/tabgui/world.png"),
        "misc" to clientIdentifier("textures/ui/hud/tabgui/misc.png"),
        "exploit" to clientIdentifier("textures/ui/hud/tabgui/exploit.png"),
        "fun" to clientIdentifier("textures/ui/hud/tabgui/fun.png"),
        "hachimi" to clientIdentifier("textures/ui/hud/tabgui/combat.png"),
    )

    private val clickGuiCategoryIcons: Map<String, Identifier> = mapOf(
        "combat" to CATEGORY_COMBAT,
        "player" to CATEGORY_PLAYER,
        "movement" to CATEGORY_MOVEMENT,
        "render" to CATEGORY_RENDER,
        "world" to CATEGORY_WORLD,
        "misc" to CATEGORY_MISC,
        "exploit" to CATEGORY_EXPLOIT,
        "fun" to CATEGORY_FUN,
        "hachimi" to CATEGORY_COMBAT,
        "client" to CATEGORY_CLIENT,
    )

    // Intrinsic SVG aspect ratios (width / height) so non-square icons never stretch
    private val intrinsicAspects: Map<Identifier, Float> = mapOf(
        CATEGORY_COMBAT to (17f / 15f),
        CATEGORY_MOVEMENT to (16f / 15f),
        CATEGORY_PLAYER to (14f / 15f),
        CATEGORY_RENDER to (15f / 9f),
        SETTINGS_EXPAND to (10.061f / 6.091f),
        TICK to (10f / 7.324f),
        TICK_CHECKED to (10f / 7.324f),
        DRAG to (9f / 15f),
        NOTIFY_ERROR to (14f / 12f),
        NOTIFY_INFO to (7f / 17f),
        NOTIFY_SUCCESS to (17f / 12f),
        NOTIFY_TOGGLE to (18f / 10f),
        TARGET_ARMOR to (8f / 9f),
        TARGET_ARMOR_WHITE to (8f / 9f),
        // Menu icon intrinsic aspect ratios (matching rasterized SVG PNGs)
        MENU_SINGLEPLAYER to (100f / 128f),
        MENU_BACK_LARGE to (128f / 125f),
        MENU_BACK to (128f / 125f),
        MENU_GITHUB to (128f / 125f),
        MENU_DISCORD to (128f / 97f),
        MENU_CLIPBOARD to (104f / 128f),
        MENU_PLANE to (128f / 120f),
        MENU_TRASH to (112f / 128f),
        MENU_USER to (113f / 128f),
        MENU_STAR to (128f / 122f),
        MENU_LOCK to (96f / 128f),
    )

    fun categoryIcon(categoryName: String): Identifier =
        clickGuiCategoryIcons[categoryName.lowercase()] ?: CATEGORY_CLIENT

    fun tabGuiIcon(categoryName: String): Identifier =
        tabGuiCategoryIcons[categoryName.lowercase()] ?: CATEGORY_CLIENT

    fun aspectRatio(id: Identifier): Float = intrinsicAspects[id] ?: 1f

    fun linearSetup(id: Identifier): TextureSetup? = runCatching {
        val tex = mc.textureManager.getTexture(id)
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
        TextureSetup.singleTexture(tex.textureView, sampler)
    }.getOrNull()

    fun nearestSetup(id: Identifier): TextureSetup? = runCatching {
        val tex = mc.textureManager.getTexture(id)
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
        TextureSetup.singleTexture(tex.textureView, sampler)
    }.getOrNull()
}
