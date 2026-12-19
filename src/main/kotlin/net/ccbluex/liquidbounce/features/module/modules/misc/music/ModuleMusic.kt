package net.ccbluex.liquidbounce.features.module.modules.misc.music

import net.ccbluex.liquidbounce.event.events.ClientShutdownEvent
import net.ccbluex.liquidbounce.event.events.MouseButtonEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldFeatureSubmitEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.WorldLyrics
import net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet.SonnetOuterFrameMode
import net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet.SonnetTuning
import net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet.SonnetWorldLyrics
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.hud.Island
import net.ccbluex.liquidbounce.utils.client.mc
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.MouseHandler
import kotlin.math.roundToInt

/**
 * The NetEase Cloud Music player.
 *
 * <p>Ported from NeoRaven's music package: a full player window with a nav rail, recommendations, the
 * user's playlists, search, word-by-word lyrics and a QR login, plus the compact island card that
 * lives on the HUD and morphs into the window.</p>
 *
 * <p>Settings layout</p>
 * <ul>
 *   <li>`Island`: the HUD card — visibility, size, position, HUD scale, lyric-or-title row, and the
 *       key that opens the window.</li>
 *   <li>`Playback`: the stream level and the volume the player starts with; everything else (repeat,
 *       shuffle, lyric scale, cover tint) is written to `config/liquidbounce/music/music.txt` by the
 *       manager, exactly like the reference did.</li>
 * </ul>
 */
object ModuleMusic : ClientModule(
    "Music",
    ModuleCategories.MISC,
    bind = InputConstants.KEY_M,
    state = false,
    aliases = listOf("MusicPlayer", "Netease", "网易云"),
    hide = true,
) {

    override val running: Boolean get() = enabled

    /**
     * The window key is ours, not a toggle.
     *
     * <p>Without this, [net.ccbluex.liquidbounce.features.module.ModuleManager] would treat `M` as a
     * module bind and switch the player on/off instead of opening the window (and the very first press
     * — while the module is still off — could not open anything, because LB only dispatches a module's
     * handlers while it is running).</p>
     */
    override val externalBind: Boolean get() = true

    // ---------------------------------------------------------------- settings

    private val volumeSetting = float("Volume", 0.8F, 0.0F..1.0F, "%")

    // 094: MusicScreen has one quiet-glass layout. Old PanelLayout/PanelSurface config keys are ignored.

    private val streamLevelSetting = enumChoice("StreamLevel", StreamLevel.EXHIGH)

    enum class BiliSubtitleLang(
        override val tag: String,
        val code: String,
        val labelZh: String,
    ) : net.ccbluex.liquidbounce.config.types.list.Tagged {
        AUTO("Auto", "auto", "智能自动"),
        AI_ZH("AiZh", "ai-zh", "AI中文"),
        AI_EN("AiEn", "ai-en", "AI英文"),
        AI_JA("AiJa", "ai-ja", "AI日文"),
        ZH("Zh", "zh", "中文CC"),
        JA("Ja", "ja", "日文CC"),
        EN("En", "en", "英文CC"),
        KO("Ko", "ko", "韩文CC"),
        ORIGINAL("Original", "original", "原文优先"),
        OFF("Off", "off", "关闭字幕");

        companion object {
            fun fromCode(raw: String): BiliSubtitleLang {
                val clean = raw.trim().lowercase()
                return entries.firstOrNull {
                    it.code.equals(clean, ignoreCase = true) || it.tag.equals(clean, ignoreCase = true)
                } ?: AUTO
            }
        }
    }

    private val biliSubtitleLangSetting = enumChoice("BiliSubtitleLang", BiliSubtitleLang.AUTO).onChanged {
        MusicManager.clearManualBiliTrackOverride()
        MusicManager.reloadLyricsForCurrent()
    }
    private val biliDualSubtitleSetting = boolean("BiliDualSubtitle", true).onChanged {
        MusicManager.reloadLyricsForCurrent()
    }

    internal fun biliSubtitleLangEnum(): BiliSubtitleLang = biliSubtitleLangSetting.get()
    internal fun biliSubtitleLang(): String = biliSubtitleLangSetting.get().code
    internal fun biliDualSubtitle(): Boolean = biliDualSubtitleSetting.get()

    internal fun setBiliDualSubtitle(enabled: Boolean) {
        biliDualSubtitleSetting.set(enabled)
    }

    internal fun setBiliSubtitleLang(value: String) {
        val target = BiliSubtitleLang.fromCode(value)
        biliSubtitleLangSetting.set(target)
    }

    enum class StreamLevel(override val tag: String, val value: String) : net.ccbluex.liquidbounce.config.types.list.Tagged {
        STANDARD("Standard", "standard"),
        HIGHER("Higher", "higher"),
        EXHIGH("ExHigh", "exhigh"),
        LOSSLESS("Lossless", "lossless"),
    }

    private object IslandGroup : net.ccbluex.liquidbounce.config.types.group.ValueGroup("Island") {
        val showIsland = boolean("ShowIsland", true)
        val islandSize = float("IslandSize", 1.0F, 0.5F..2.0F)
        val islandScale = float("IslandScale", 1.0F, 0.5F..2.0F)
        val positionX = float("IslandX", 50.0F, 0.0F..100.0F, "%")
        val positionY = float("IslandY", 0.0F, 0.0F..100.0F, "%")
        val islandLyric = boolean("IslandLyric", true)
        val openKey = int("OpenKey", InputConstants.KEY_M, 0..400)
    }

    enum class WorldPreset(override val tag: String) : net.ccbluex.liquidbounce.config.types.list.Tagged {
        SCATTER("Scatter") {
            override val tagAliases: List<String> get() = listOf("Classic", "Light", "Luminous")
        },
        CADENZA("Cadenza"),
        DIORAMA("Diorama"),
        PARTITA("Partita") {
            override val tagAliases: List<String> get() = listOf("Pulse")
        },
        PENDOLO("Pendolo"),
        SONNET("Sonnet") {
            override val tagAliases: List<String> get() = listOf("商籁", "Folia")
        },
    }

    enum class ScreenPreset(override val tag: String) : net.ccbluex.liquidbounce.config.types.list.Tagged {
        CASCADE("Cascade") {
            override val tagAliases: List<String> get() = listOf("Float", "Stack")
        },
        DUAL("Dual") {
            override val tagAliases: List<String> get() = listOf("Card")
        },
        KARAOKE("Karaoke"),
        EDITORIAL("Editorial"),
    }

    /** How the lyric colour setting is applied. */
    enum class LyricColorMode(override val tag: String) : net.ccbluex.liquidbounce.config.types.list.Tagged {
        /** Keep the hand-tuned colour of each preset. */
        PRESET("Preset"),

        /** Use the custom colour for every lyric, the way a plain colour picker behaves. */
        SOLID("Solid"),

        /** Tint the preset's palette towards the custom colour, keeping its highlights. */
        BLEND("Blend"),
    }

    private object WorldLyricsGroup : net.ccbluex.liquidbounce.config.types.group.ValueGroup("WorldLyrics") {
        val show = boolean("Enabled", true)
        val preset = enumChoice("Preset", WorldPreset.SCATTER)
        val distance = float("Distance", 10.5F, 2.0F..80.0F)
        val size = float("Scale", 1.0F, 0.15F..16.0F)
        val spread = float("Spread", 34.0F, 0.0F..80.0F)
        val split = boolean("SplitLines", true)

        // ------------------------------------------------------------- colours
        val colorMode = enumChoice("ColorMode", LyricColorMode.BLEND)
        val color = color("Color", Color4b(255, 255, 255, 255))
        /** Colour of the currently sung line, when it differs from [color]. */
        val activeColor = color("ActiveColor", Color4b(168, 199, 250, 255))
        /** Converts the active line to [activeColor] instead of dimming the rest. */
        val activeHighlight = boolean("ActiveHighlight", true)
        /** Darkens/pales the lines above and below the active one. */
        val inactiveDim = float("InactiveDim", 0.35F, 0.0F..0.9F)
        val shadow = float("Shadow", 1.0F, 0.0F..3.0F)

        object SonnetGroup : net.ccbluex.liquidbounce.config.types.group.ValueGroup("Sonnet") {
            val stageScale = float("StageScale", 1.0F, 0.2F..8.0F)
            val cameraIntensity = float("CameraIntensity", 1.0F, 0.0F..2.0F)
            val typographyMotion = float("TypographyMotion", 1.0F, 0.0F..2.0F)
            val mgDensity = float("MgDensity", 1.0F, 0.0F..2.0F)
            val smartBeat = boolean("SmartBeat", true)
            val showOnlyText = boolean("ShowOnlyText", false)
            val showGuide = boolean("ShowGuide", true)
            val showBackgroundMg = boolean("ShowBackgroundMg", true)
            val showFixedGeo = boolean("ShowFixedGeo", true)
            val showGiantDecorativeText = boolean("ShowGiantDecorativeText", true)
            val showBackgroundDecor = boolean("ShowBackgroundDecor", true)
            val enableTransitions = boolean("EnableTransitions", true)
            val outerFrameMode = enumChoice("OuterFrameMode", SonnetOuterFrameMode.FULL)
            val backdrop = boolean("Backdrop", false)
            val translation = boolean("Translation", true)
            val endCredits = boolean("EndCredits", true)
            val depthParallax = float("DepthParallax", 1.0F, 0.0F..2.0F)
            val postProcessEnabled = boolean("PostProcess", false)
            val postProcessGrain = float("PostGrain", 0.2F, 0.0F..1.0F)
            val postProcessContrast = float("PostContrast", 0.0F, -0.5F..0.8F)
            val postProcessRgbShift = float("PostRgbShift", 0.0F, 0.0F..1.0F)
            val postProcessHalftone = float("PostHalftone", 0.0F, 0.0F..1.0F)
            val postProcessVignette = float("PostVignette", 0.85F, 0.0F..1.0F)
            val postProcessLensDistortion = float("PostLensDistortion", 0.3F, 0.0F..1.0F)
            val postProcessLensDispersion = float("PostLensDispersion", 0.6F, 0.0F..1.0F)

            fun snapshot(): SonnetTuning = SonnetTuning(
                stageScale = stageScale.get(),
                cameraIntensity = cameraIntensity.get(),
                typographyMotion = typographyMotion.get(),
                mgDensity = mgDensity.get(),
                smartBeat = smartBeat.get(),
                showOnlyText = showOnlyText.get(),
                showGuide = showGuide.get(),
                showBackgroundMg = showBackgroundMg.get(),
                showFixedGeo = showFixedGeo.get(),
                showGiantDecorativeText = showGiantDecorativeText.get(),
                showBackgroundDecor = showBackgroundDecor.get(),
                enableTransitions = enableTransitions.get(),
                outerFrameMode = outerFrameMode.get(),
                backdrop = backdrop.get(),
                translation = translation.get(),
                endCredits = endCredits.get(),
                depthParallax = depthParallax.get(),
                postProcessEnabled = postProcessEnabled.get(),
                postProcessGrain = postProcessGrain.get(),
                postProcessContrast = postProcessContrast.get(),
                postProcessRgbShift = postProcessRgbShift.get(),
                postProcessHalftone = postProcessHalftone.get(),
                postProcessVignette = postProcessVignette.get(),
                postProcessLensDistortion = postProcessLensDistortion.get(),
                postProcessLensDispersion = postProcessLensDispersion.get(),
            )
        }

        init {
            tree(SonnetGroup)
        }
    }

    private object ScreenLyricsGroup : net.ccbluex.liquidbounce.config.types.group.ValueGroup("ScreenLyrics") {
        val show = boolean("Enabled", false)
        val preset = enumChoice("Preset", ScreenPreset.CASCADE)
        val x = float("X", 50f, 0f..100f, "%")
        val y = float("Y", 78f, 0f..100f, "%")
        val scale = float("Scale", 1f, 0.2f..6.0f)
        val translation = boolean("Translation", true)

        // ------------------------------------------------------------- colours
        val colorMode = enumChoice("ColorMode", LyricColorMode.PRESET)
        val color = color("Color", Color4b(248, 248, 255, 255))
        val translationColor = color("TranslationColor", Color4b(181, 188, 208, 255))
        /** Active word/syllable sweep colour. */
        val accent = color("Accent", Color4b(145, 218, 245, 255))
        val background = color("Background", Color4b(28, 38, 54, 0))
        val shadow = float("Shadow", 1.0F, 0.0F..3.0F)
    }

    // ------------------------------------------------------ colour accessors
    //
    // Read by WorldLyrics and ScreenLyrics on the render thread; kept here so both overlays and the
    // player window agree on what "the lyric colour" means.

    fun worldLyricColorMode(): LyricColorMode = WorldLyricsGroup.colorMode.get()

    fun worldLyricEnabled(): Boolean = WorldLyricsGroup.show.get()

    fun setWorldLyricEnabled(value: Boolean) {
        WorldLyricsGroup.show.set(value)
        net.ccbluex.liquidbounce.config.ConfigSystem.store(
            net.ccbluex.liquidbounce.features.module.ModuleManager.modulesConfig,
        )
    }

    fun worldLyricPreset(): WorldPreset = WorldLyricsGroup.preset.get()

    fun setWorldLyricPreset(preset: WorldPreset) {
        WorldLyricsGroup.preset.set(preset)
        net.ccbluex.liquidbounce.config.ConfigSystem.store(
            net.ccbluex.liquidbounce.features.module.ModuleManager.modulesConfig,
        )
    }

    fun worldLyricScale(): Float = WorldLyricsGroup.size.get()

    fun setWorldLyricScale(value: Float) {
        val clamped = if (value.isFinite()) value.coerceIn(0.15F, 16.0F) else 1.0F
        WorldLyricsGroup.size.set(clamped)
        net.ccbluex.liquidbounce.config.ConfigSystem.store(
            net.ccbluex.liquidbounce.features.module.ModuleManager.modulesConfig,
        )
    }

    fun worldLyricColor(): Color4b = WorldLyricsGroup.color.get()

    fun worldLyricActiveColor(): Color4b = WorldLyricsGroup.activeColor.get()

    fun worldLyricActiveHighlight(): Boolean = WorldLyricsGroup.activeHighlight.get()

    fun worldLyricInactiveDim(): Float = WorldLyricsGroup.inactiveDim.get()

    fun worldLyricShadow(): Float = WorldLyricsGroup.shadow.get()

    fun screenLyricColorMode(): LyricColorMode = ScreenLyricsGroup.colorMode.get()

    fun screenLyricColor(): Color4b = ScreenLyricsGroup.color.get()

    fun screenLyricTranslationColor(): Color4b = ScreenLyricsGroup.translationColor.get()

    fun screenLyricAccent(): Color4b = ScreenLyricsGroup.accent.get()

    fun screenLyricBackground(): Color4b = ScreenLyricsGroup.background.get()

    fun screenLyricShadow(): Float = ScreenLyricsGroup.shadow.get()

    /**
     * Resolves the colour of one lyric.
     *
     * @param presetColor the palette colour the current preset would use
     * @param active whether this is the line being sung right now
     * @param dim multiplier applied for inactive lines (world lyrics only)
     */
    fun resolveLyricColor(
        mode: LyricColorMode,
        presetColor: Int,
        custom: Color4b,
        active: Boolean,
        activeColor: Color4b,
        activeHighlight: Boolean,
        dim: Float,
    ): Int {
        var rgb = presetColor and 0xFFFFFF
        rgb = when (mode) {
            LyricColorMode.PRESET -> rgb
            LyricColorMode.SOLID -> custom.argb and 0xFFFFFF
            LyricColorMode.BLEND -> blendRgb(rgb, custom.argb and 0xFFFFFF, 0.55F)
        }
        if (activeHighlight && active) {
            rgb = when (mode) {
                LyricColorMode.PRESET -> blendRgb(rgb, activeColor.argb and 0xFFFFFF, 0.85F)
                LyricColorMode.SOLID -> blendRgb(rgb, activeColor.argb and 0xFFFFFF, 0.45F)
                LyricColorMode.BLEND -> blendRgb(rgb, activeColor.argb and 0xFFFFFF, 0.70F)
            }
        } else if (!active && dim > 0.0F) {
            // Pushing towards black keeps the hue; pushing towards grey would wash the colour out.
            rgb = scaleRgb(rgb, (1.0F - dim.coerceIn(0.0F, 0.9F)))
        }
        return rgb
    }

    /** Linear per-channel blend of two 0xRRGGBB colours. */
    fun blendRgb(from: Int, to: Int, t: Float): Int {
        val k = t.coerceIn(0.0F, 1.0F)
        val r = (((from shr 16) and 0xFF) * (1.0F - k) + ((to shr 16) and 0xFF) * k).roundToInt()
        val g = (((from shr 8) and 0xFF) * (1.0F - k) + ((to shr 8) and 0xFF) * k).roundToInt()
        val b = (((from and 0xFF) * (1.0F - k) + (to and 0xFF) * k)).roundToInt()
        return (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    }

    private fun scaleRgb(rgb: Int, factor: Float): Int {
        val f = factor.coerceIn(0.0F, 1.0F)
        val r = (((rgb shr 16) and 0xFF) * f).roundToInt().coerceIn(0, 255)
        val g = (((rgb shr 8) and 0xFF) * f).roundToInt().coerceIn(0, 255)
        val b = ((rgb and 0xFF) * f).roundToInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    init {
        treeAll(IslandGroup)
        treeAll(WorldLyricsGroup)
        treeAll(ScreenLyricsGroup)
    }

    private val worldLyricsRender = handler<WorldFeatureSubmitEvent> { event ->
        if (WorldLyricsGroup.show.get() && WorldLyricsGroup.preset.get() != WorldPreset.SONNET) {
            WorldLyrics.render(event, WorldLyrics.Options(
                WorldLyricsGroup.distance.get(), WorldLyricsGroup.size.get(),
                WorldLyricsGroup.spread.get(),
                WorldLyricsGroup.split.get(), WorldLyricsGroup.preset.get(),
                WorldLyricsGroup.colorMode.get(), WorldLyricsGroup.color.get().argb,
                WorldLyricsGroup.activeColor.get().argb, WorldLyricsGroup.activeHighlight.get(),
                WorldLyricsGroup.inactiveDim.get(), WorldLyricsGroup.shadow.get(),
            ))
        } else {
            WorldLyrics.clear()
        }
    }

    private val sonnetLyricsRender = handler<WorldRenderEvent> { event ->
        if (WorldLyricsGroup.show.get() && WorldLyricsGroup.preset.get() == WorldPreset.SONNET) {
            SonnetWorldLyrics.render(
                event = event,
                distance = WorldLyricsGroup.distance.get(),
                size = WorldLyricsGroup.size.get(),
                colorMode = WorldLyricsGroup.colorMode.get(),
                customColorArgb = WorldLyricsGroup.color.get().argb,
                activeColorArgb = WorldLyricsGroup.activeColor.get().argb,
                activeHighlight = WorldLyricsGroup.activeHighlight.get(),
                shadow = WorldLyricsGroup.shadow.get(),
                tuning = WorldLyricsGroup.SonnetGroup.snapshot(),
            )
        } else {
            SonnetWorldLyrics.clear()
        }
    }

    fun islandSize(): Float = IslandGroup.islandSize.get()

    fun islandScale(): Float = IslandGroup.islandScale.get()

    fun islandPositionX(): Float = IslandGroup.positionX.get()

    fun islandPositionY(): Float = IslandGroup.positionY.get()

    fun islandShowsLyric(): Boolean = IslandGroup.islandLyric.get()

    fun islandPillActive(): Boolean = IslandGroup.showIsland.get()

    /** Same persistent setting as ClickGUI; opening the window must never change it. */
    fun setIslandVisible(value: Boolean) {
        IslandGroup.showIsland.set(value)
        if (!value) Island.reset()
        net.ccbluex.liquidbounce.config.ConfigSystem.store(
            net.ccbluex.liquidbounce.features.module.ModuleManager.modulesConfig,
        )
    }


    private fun openKey(): Int = IslandGroup.openKey.get()

    // ---------------------------------------------------------------- lifecycle

    override fun onEnabled() {
        MusicManager.boot()
        MusicManager.setVolume(volumeSetting.get())
        MusicManager.setStreamLevel(streamLevelSetting.get().value)
    }

    override fun onDisabled() {
        WorldLyrics.clear()
        SonnetWorldLyrics.clear()
        ScreenLyrics.clear()
        MusicManager.saveSettings()
    }

    // ------------------------------------------------------------------ handlers

    /**
     * Draws the island card over the HUD. Hidden while the player window (or any other screen) is up,
     * and while the client's own HUD is hidden — the same rule the reference applied to `GuiChat`.
     */
    private val overlay = handler<OverlayRenderEvent> { event ->
        if (!enabled || mc.gui.hud.isHidden) return@handler
        if (mc.gui.screen() != null) return@handler
        if (!net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud.isMusicCardActive()) {
            Island.render(event.context)
        }
        if (ScreenLyricsGroup.show.get()) {
            ScreenLyrics.render(event.context, ScreenLyricsGroup.preset.get(),
                ScreenLyricsGroup.x.get(), ScreenLyricsGroup.y.get(), ScreenLyricsGroup.scale.get(),
                ScreenLyricsGroup.translation.get())
        } else ScreenLyrics.clear()
    }

    /**
     * Clicks on the island: artwork opens the window, the transport row plays, seeks and skips.
     *
     * <p>26.3's `MouseButtonEvent` carries no cursor position, so the GUI coordinates come from the
     * window's mouse handler, converted with the same helpers the client's own HUD modules use.</p>
     */
    private val mouse = handler<MouseButtonEvent> { event ->
        if (!enabled || !event.isLeftClick) return@handler
        if (mc.gui.screen() != null) return@handler
        Island.musicClick(scaledMouseX().toFloat(), scaledMouseY().toFloat())
    }

    private fun scaledMouseX(): Double = MouseHandler.getScaledXPos(mc.window, mc.mouseHandler.xpos())

    private fun scaledMouseY(): Double = MouseHandler.getScaledYPos(mc.window, mc.mouseHandler.ypos())

    /**
     * Whether a key press should open the window.
     *
     * <p>`KeyboardKeyEvent.scanCode` is the SDL scancode and is what every other bind in the client
     * compares against (`InputBind.matchesKey`); `keyCode` is the SDL keycode and would never match a
     * scancode, which is why the previous comparison silently never fired.</p>
     */
    fun matchesWindowKey(scanCode: Int): Boolean = scanCode == openKey() || scanCode == InputConstants.KEY_M

    /** The configured window key, as an SDL scancode. */
    fun windowKey(): Int = openKey()

    /** Keeps [MusicHotkeys] initialised from client start — see the note on that object. */
    @Suppress("unused")
    private val hotkeys = MusicHotkeys

    private val shutdown = handler<ClientShutdownEvent> {
        SonnetWorldLyrics.releaseGpu()
        MusicManager.shutdown()
    }

    /**
     * Dimension changes and respawns rebuild Minecraft's sound library.
     *
     * <p>The player's own streaming channel is released by the game at that moment. Keeping the track
     * and letting the audio worker re-attach its channel is what turns a "playback stopped, press play
     * again" into a short wait; the router has no handler for this event yet, so the module owns it.</p>
     */
    @Suppress("unused")
    private val worldChange = handler<WorldChangeEvent> {
        SonnetWorldLyrics.clear()
        MusicManager.onWorldReload()
    }

    /* ------------------------------------------------- across-the-client API */

    /**
     * `.music` / `.monet` — opens the player window.
     *
     * <p>The command runs while the chat screen still holds the input lock, so the screen switch is
     * queued on the client thread instead of happening inside the command body.</p>
     */
    fun requestOpen() {
        if (!enabled) enabled = true
        logger.info("[Music] window requested (screen={})", mc.gui.screen())
        mc.execute { MusicIsland.openScreen() }
    }

    /**
     * Transport surface for `.music pause|next|previous|stop`.
     *
     * <p>A thin facade over [MusicManager]: the reference exposed these on its player object, while the
     * port splits queue handling (the manager) and audio output (the engine). Callers should not care
     * which one owns what.</p>
     */
    object Transport {
        fun togglePause() = MusicManager.togglePlay()
        fun next() = MusicManager.next()
        fun previous() = MusicManager.previous()
        fun stop() = MusicManager.engine.stop()
    }

    val engine: Transport get() = Transport

    /** Called from `LiquidBounce.shutdownClient`; releases the audio line so the JVM can exit. */
    fun close() = MusicManager.shutdown()
}
