/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Ported from xiaozhuhou233/Jello-Next NEW Aetheris (孤独摇滚 / Bocchi the Rock) Fluent Acrylic HUD suite.
 */
package net.ccbluex.liquidbounce.features.module.modules.render.jello

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.KeyboardKeyEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.ui.jello.JelloHudRenderer

/**
 * Full NEW Jello-Next (Aetheris / 孤独摇滚) Fluent Acrylic HUD suite + curated Morandi palettes,
 * Bocchi the Rock Dynamic Island & character standees, and global real-time Shadow & Bloom controls.
 */
object ModuleJelloHud : ClientModule("JelloHUD", ModuleCategories.RENDER, state = false) {

    enum class MorandiPalette(
        override val tag: String,
        @JvmField val primary: Int,
        @JvmField val primaryContainer: Int,
        @JvmField val surface: Int,
        @JvmField val surfaceLowest: Int,
        @JvmField val statusActive: Int,
    ) : Tagged {
        DUSTY_ROSE("DustyRose", 0xD3B8BF, 0x9E828A, 0x161314, 0x100E0F, 0x93A69A),
        MIST_SLATE("MistSlate", 0xB9C8D7, 0x8392A1, 0x131416, 0x0E0F10, 0x7E9F8B),
        SAGE_MOSS("SageMoss", 0xAFC4B5, 0x7E9687, 0x131514, 0x0E100F, 0x8BA896),
        WARM_SAND("WarmSand", 0xD6C3B0, 0xA38D79, 0x161413, 0x100F0E, 0x99A88E),
        ASH_LAVENDER("AshLavender", 0xC1BBD6, 0x8B84A3, 0x141317, 0x0F0E11, 0x8EA89D),
        TITANIUM_MONO("TitaniumMono", 0xD4D6D9, 0x989B9F, 0x131314, 0x0E0E0F, 0xA8B0AC),
    }

    enum class IslandTheme(override val tag: String) : Tagged {
        ALL_BOCCHI("AllBocchi"),
        KESSOKU_BAND("KessokuBand"),
        CHIBI_ACTIONS("ChibiActions"),
        CLASSIC_PILL("ClassicPill"),
    }

    enum class StandeeMode(override val tag: String) : Tagged {
        BOCCHI("Bocchi"),
        NIJIKA("Nijika"),
        RYO("Ryo"),
        KITA("Kita"),
        OFF("Off"),
    }

    enum class ActiveModsSize(override val tag: String) : Tagged {
        NORMAL("Normal"),
        SMALL("Small"),
        TINY("Tiny"),
    }

    // Theme & 孤独摇滚 Character controls
    val palette by enumChoice("Palette", MorandiPalette.DUSTY_ROSE)
    val islandTheme by enumChoice("IslandStyle", IslandTheme.ALL_BOCCHI)
    val standee by enumChoice("Standee", StandeeMode.BOCCHI)
    val standeeOpacity by float("StandeeAlpha", 0.85f, 0.2f..1.0f)

    // Individual Aetheris HUD panels
    val dynamicIsland by boolean("DynamicIsland", true)
    val watermark by boolean("Watermark", true)
    val activeMods by boolean("ModuleList", true)
    val activeModsSize by enumChoice("ModuleListSize", ActiveModsSize.NORMAL)
    val activeModsAnimations by boolean("ModuleListAnim", true)
    val excludeRender by boolean("ExcludeRender", true)
    val effectHud by boolean("EffectHUD", true)
    val armorHud by boolean("ArmorHUD", true)
    val notifications by boolean("Notifications", true)
    val targetHud by boolean("TargetHUD", true)
    val keyStrokes by boolean("KeyStrokes", false)
    val coords by boolean("Coords", false)
    val miniMap by boolean("MiniMap", false)

    // Global glass, scale & real-time Shadow & Bloom controls
    val hudScale by float("HUDScale", 1.0f, 0.5f..1.8f)
    val hudBgAlpha by float("HUDBgAlpha", 0.62f, 0.15f..0.95f)
    val shadowEnabled by boolean("Shadow", true)
    val shadowStrength by float("ShadowStrength", 0.72f, 0.0f..2.0f)
    val shadowRadius by float("ShadowRadius", 16.0f, 4.0f..36.0f)
    val shadowOffsetY by float("ShadowOffsetY", 1.5f, -10.0f..10.0f)
    val bloomEnabled by boolean("Bloom", true)
    val bloomStrength by float("BloomStrength", 0.35f, 0.0f..1.5f)
    val bloomRadius by float("BloomRadius", 16.0f, 2.0f..40.0f)

    @Suppress("unused")
    private val renderHandler = handler<OverlayRenderEvent> { event ->
        if (mc.player == null || mc.level == null) return@handler
        JelloHudRenderer.render(event.context, event.tickDelta)
    }

    @Suppress("unused")
    private val keyHandler = handler<KeyboardKeyEvent> { event ->
        if (event.action == InputConstants.PRESS && mc.gui.screen() == null) {
            JelloHudRenderer.onKey(event.keyCode)
        }
    }
}
