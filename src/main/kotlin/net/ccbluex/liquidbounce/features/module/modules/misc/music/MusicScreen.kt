package net.ccbluex.liquidbounce.features.module.modules.misc.music

import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.hud.Island
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.material.Material
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.material.Scheme
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.material.Theme
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.Anim
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.Blur
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.Ease
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.Spring
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.Typeface
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.UI
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.WavyProgressIndicator
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.client.mc
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.platform.NativeImage
import net.ccbluex.liquidbounce.utils.render.asTexture
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.PreeditEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 101: "Glass Archipelago" Music panel — four floating 098 Gaussian-glass panes (stage, dock, tabs,
 * deck) with nested glass tiles. Shared backend, account, queue, DSP and HUD semantics are retained.
 */
class MusicScreen : Screen(Component.literal("Music")) {

    private val manager = MusicManager
    private val lyricPanel = LyricPanel(this)
    private val hits = ArrayList<Hit>()
    private var clippingContentHits = false
    private var contentHitTop = 0f
    private val open = Anim(0.0F)
    private val scrim = Anim(0.0F)
    private val scroll = Spring(0.0F)
    private val hover = Spring(0.0F)
    private val railMotion = Spring(0.0F)
    private val providerMotion = Spring(0.0F)
    private val providerSlide = Anim(0.0F)
    private val searchTabMotion = Spring(0.0F)
    private var draggingProvider = false
    private var providerDragStartX = 0.0F
    private var providerDragMoved = false
    private var providerDragThumbX = 0.0F
    private var searchGridMode = false
    private val pageMotion = Anim(1.0F)
    private var lastAnimatedContent = ""
    private val trackMotion = Anim(1f)
    private val playingMotion = Anim(0f)
    private val qrMotion = Anim(0f)
    private var shownSong: Song? = null
    private var previousSong: Song? = null
    private var shownSongKey = ""
    private val switchAnimations = HashMap<String, Anim>()
    private var viperExpanded = false
    private var queueDrawerOpen = false
    private var queueDrawerPage = 0
    private val queueDrawerMotion = Anim(0f)
    private var queueExpanded = false
    private var queueDrag: QueueDragHit? = null
    private var queueDragTarget = -1
    private var activeLocalPlaylist: String? = null
    private var pendingDeletePlaylist: String? = null
    private var actionMessage = ""
    private var actionMessageUntil = 0L

    private var page = Page.HOME
    private var scheme: Scheme? = null
    private var coverSeed = 0
    private var paletteKey = ""
    private var paletteFrom: Scheme? = null
    private var paletteTarget: Scheme? = null
    private val paletteMotion = Anim(1f)
    private val controlAnimations = HashMap<String, Anim>()
    private var scale = 1.0F
    private var gx = 0.0F
    private var gy = 0.0F
    private var mouseX = 0.0F
    private var mouseY = 0.0F
    private var delta = 16.0F
    private var lastFrame = 0L
    private var initialized = false

    /** Diagnostics: the window logs its geometry once, and a failing frame only once. */
    private var loggedOpen = false
    private val renderFailed = java.util.concurrent.atomic.AtomicBoolean(false)
    private var closing = false
    private var closeCommitted = false
    private var returnMini = false
    private var endpointMini = false
    private var islandBounds = floatArrayOf(0.0F, 0.0F, 0.0F, 0.0F)
    private var closingBounds = floatArrayOf(0.0F, 0.0F, 0.0F, 0.0F)
    private var drawX = 0.0F
    private var drawY = 0.0F
    private var drawScale = 1.0F
    private var shellX = 0.0F
    private var shellY = 0.0F
    private var shellW = 0.0F
    private var shellH = 0.0F
    private var contentHeight = 0.0F
    private var contentScrollable = false
    private var contentViewportHeight = CT_H
    private var lastMouseX = 0.0F
    private var lastMouseY = 0.0F

    private val searchBuffer = SearchTextBuffer()
    private val searchText: String get() = searchBuffer.text
    private var searchFocused = false
    private var searchTypedAt = 0L

    private var draggingProgress = false
    private var progressPreview = -1.0F
    private var draggingVolume = false
    private var unmutedVolume = .8f
    private var draggingSlider: SliderHit? = null

    private var playlistOpen = false
    private var lyricOpen = false
    private var qrOpen = false

    init {
        manager.boot()
    }

    fun scheme(): Scheme = scheme ?: Theme.scheme()

    fun delta(): Float = delta

    fun lyricTranslation(): Boolean = true

    /** Whether the pointer is inside the given local rectangle (used by the lyric panel). */
    internal fun mouseIn(x: Float, y: Float, w: Float, h: Float): Boolean =
        mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h

    internal fun setLyricOpen(value: Boolean) {
        lyricOpen = value
        if (value) {
            focusSearch(false)
            lyricPanel.reset()
        }
    }

    // -------------------------------------------------------------- lifecycle

    override fun init() {
        scale = fitScale()
        lastFrame = System.nanoTime()
        if (!initialized) {
            islandBounds = Island.measure(width.toFloat(), height.toFloat())
            endpointMini = islandBounds[3] / islandBounds[2] > 0.3F && MusicIsland.hasTrack()
            open.set(0.0F)
            open.to(1.0F, OPEN_MS, Ease.LINEAR)
            scrim.set(0.0F)
            scrim.to(1.0F, 320.0F, Ease.STANDARD)
            initialized = true
        } else if (closing) {
            islandBounds = Island.measure(width.toFloat(), height.toFloat())
        }
        Blur.request()
        net.ccbluex.liquidbounce.ui.clickgui.glass.ClickGuiGlassBackdrop.retryOnOpen()
        railMotion.set(MusicPanelLayout.tab(0).x)
        providerMotion.set(providerSlotX(providerIndex(manager.provider)))
        searchTabMotion.set(CT_X + 11.0F)
        layout()
        if (!loggedOpen) {
            loggedOpen = true
            logger.info(
                "[Music] window init: {}x{} scale={} offset=({},{}) island={} mini={}",
                width, height, scale, gx, gy, islandBounds.toList(), endpointMini,
            )
        }
    }

    private fun fitScale(): Float {
        val fit = min(width * 0.92F / W, height * 0.92F / H)
        return max(0.1F, min(Theme.scale(), fit))
    }

    private fun layout() {
        val virtualWidth = width / scale
        val virtualHeight = height / scale
        gx = ((virtualWidth - W) / 2.0F).roundToInt().toFloat()
        gy = ((virtualHeight - H) / 2.0F).roundToInt().toFloat()
    }

    private fun frameStep() {
        val now = System.nanoTime()
        delta = min((now - lastFrame) / 1_000_000.0F, 100.0F)
        lastFrame = now
        open.update(delta)
        scrim.update(delta)
        hover.update(delta)
        railMotion.update(delta)
        if (!draggingProvider) {
            providerMotion.update(delta)
        }
        providerSlide.update(delta)
        searchTabMotion.update(delta)
        pageMotion.update(delta)
        val contentKey = "$page:$playlistOpen:$lyricOpen:${if (playlistOpen) manager.playlistTitle else ""}"
        if (contentKey != lastAnimatedContent) {
            lastAnimatedContent = contentKey
            pageMotion.set(0f)
            pageMotion.to(1f, 200f, Ease.STANDARD)
        }
        paletteMotion.update(delta)
        queueDrawerMotion.update(delta)
        trackMotion.update(delta)
        playingMotion.to(if (manager.isPlaying()) 1f else 0f, 170f, Ease.STANDARD)
        playingMotion.update(delta)
        qrMotion.to(if (qrOpen) 1f else 0f, 180f, Ease.STANDARD)
        qrMotion.update(delta)
        val nextSong = manager.current
        val nextKey = nextSong?.let { "${it.provider}:${it.id}:${it.providerHash}" }.orEmpty()
        if (nextKey != shownSongKey) {
            previousSong = shownSong
            shownSong = nextSong
            shownSongKey = nextKey
            trackMotion.set(0f)
            trackMotion.to(1f, 240f, Ease.STANDARD)
        }
        if (trackMotion.isDone()) previousSong = null
        controlAnimations.values.forEach { it.update(delta) }
        switchAnimations.values.forEach { it.update(delta) }
        MusicIsland.tick(delta)
        lyricPanel.tick(delta)
        tickSearch()
        tickScheme()
        scroll.update(delta)
        if (contentScrollable) {
            val max = max(0.0F, contentHeight - contentViewportHeight)
            if (scroll.target() > max) scroll.target(max)
            if (scroll.value() > max) scroll.set(max)
        } else if (scroll.value() != 0.0F) {
            scroll.set(0.0F)
        }
    }

    private fun tickSearch() {
        if (!searchFocused || searchBuffer.composition.isNotEmpty()) return
        if (System.currentTimeMillis() - searchTypedAt > 320L) {
            val query = searchText.trim()
            if (query != manager.searchQuery) {
                manager.search(query)
                page = Page.SEARCH
            }
        }
    }

    /** Smooth the complete role palette as the cover or surface style changes. */
    private fun tickScheme() {
        var seed = 0
        if (manager.coverTint()) manager.current?.let { seed = CoverCache.dominant(it.cover(300)) }
        if (seed == 0) seed = Theme.accent()
        coverSeed = seed
        // Accent changes remain restrained; the neutral glass and text hierarchy never switch style.
        seed = Material.mix(0xffa6c6bf.toInt(), seed, .28f)
        val key = "$seed:${manager.coverTint()}"
        if (paletteTarget == null || key != paletteKey) {
            paletteKey = key
            val next = Scheme.of(seed, .055f)
            paletteFrom = scheme ?: next
            paletteTarget = next
            paletteMotion.set(0f)
            paletteMotion.to(1f, 260f, Ease.STANDARD)
        }
        val start = paletteFrom
        val end = paletteTarget
        if (start != null && end != null) {
            scheme = if (paletteMotion.isDone()) end else Scheme.blend(start, end, paletteMotion.value(), false)
        }
    }

    // -------------------------------------------------------------- rendering

    override fun extractRenderState(ctx: GuiGraphicsExtractor, rawMouseX: Int, rawMouseY: Int, partialTick: Float) {
        val renderer = UI(ctx)
        renderer.begin()
        try {
            drawFrame(renderer, rawMouseX, rawMouseY)
        } catch (t: Throwable) {
            // A blank panel is impossible to diagnose from the outside; the first failure is logged
            // once with its stack trace, later frames stay quiet instead of spamming the log.
            if (renderFailed.compareAndSet(false, true)) {
                logger.warn("[Music] window render failed — the panel will stay empty", t)
            }
        } finally {
            renderer.end()
        }
    }

    private fun drawFrame(renderer: UI, rawMouseX: Int, rawMouseY: Int) {
        frameStep()
        if (closing && open.isDone()) {
            closeCommitted = true
            MusicIsland.returned()
            Island.returnFromMusic(returnMini)
            mc.gui.setScreen(null)
            return
        }
        updateMouse(rawMouseX, rawMouseY)
        hits.clear()
        contentHeight = 0.0F

        drawBackdrop(renderer)
        drawMorph(renderer)
    }

    // ---------------------------------------------------------- island morph

    /** 0 = the island endpoint, 1 = the full window; eased in both directions. */
    private fun morph(): Float {
        val progress = open.progress()
        val eased = (if (closing) CLOSE_CURVE else OPEN_CURVE).get(Material.clamp(progress, 0.0F, 1.0F))
        return if (closing) 1.0F - eased else eased
    }

    private fun drawMorph(renderer: UI) {
        val k = Material.clamp(morph(), 0.0F, 1.0F)
        // Close from wherever the window actually is, so closing mid-open never jumps.
        val targetX = if (closing) closingBounds[0] else gx * scale
        val targetY = if (closing) closingBounds[1] else gy * scale
        val targetW = if (closing) closingBounds[2] else W * scale
        val targetH = if (closing) closingBounds[3] else H * scale
        // ShowIsland=false uses a normal window fade, never a transient island/logo on open/close.
        val useIsland = ModuleMusic.islandPillActive()
        val geometryK = if (useIsland) k else 1f
        renderer.alphaPush(if (useIsland) 1f else k)
        shellX = islandBounds[0] + (targetX - islandBounds[0]) * geometryK
        shellY = islandBounds[1] + (targetY - islandBounds[1]) * geometryK
        shellW = islandBounds[2] + (targetW - islandBounds[2]) * geometryK
        shellH = islandBounds[3] + (targetH - islandBounds[3]) * geometryK
        val smallRadius = if (endpointMini) 24.0F * islandBounds[2] / MusicIsland.miniWidth() else islandBounds[3] / 2.0F
        val radius = smallRadius + (RADIUS * scale - smallRadius) * geometryK
        // The morph shell is only the island-to-window carrier: it cross-fades out while the floating
        // glass panes fade in, so the open window is the archipelago itself (no enclosing slab).
        val shellOpacity = 1.0F - Material.clamp((geometryK - 0.15F) / 0.65F, 0.0F, 1.0F)
        if (shellOpacity > 0.003F) {
            renderer.musicPanelCard(shellX, shellY, shellW, shellH, shellOpacity)
            renderer.rounded(shellX, shellY, shellW, shellH, radius,
                Material.withAlpha(0xff101619.toInt(), .36f * shellOpacity))
        }

        if (useIsland) drawMorphArtwork(renderer, k)
        drawMorphWindow(renderer, geometryK, radius)
        renderer.alphaPop()
    }

    /**
     * The island artwork the morph starts from. It rides inside the growing surface, is clipped by it
     * and never magnified past its own size, so the same continuous shape is shown in both directions
     * instead of a layer that pops in at a fixed size halfway through.
     */
    private fun drawMorphArtwork(renderer: UI, k: Float) {
        // Tablist's pill fade: the old island content is gone once the surface is a third open.
        val alpha = 1.0F - Material.clamp(k * 3.0F, 0.0F, 1.0F)
        if (alpha <= 0.003F) return
        // A 1.5 px bleed keeps the island's own outline ring identical to the HUD on the first and
        // last frame of the morph; the artwork is bounded to its own box anyway.
        renderer.scissorPush(shellX - 1.5F, shellY - 1.5F, max(0.0F, shellW + 3.0F), max(0.0F, shellH + 3.0F))
        if (endpointMini && MusicIsland.hasTrack()) {
            drawMorphArtworkBox(renderer, MusicIsland.miniWidth(), MusicIsland.miniHeight(), alpha, false)
        } else {
            drawMorphArtworkBox(renderer, Island.designWidth(), Island.designHeight(), alpha, true)
        }
        renderer.scissorPop()
    }

    private fun drawMorphArtworkBox(renderer: UI, designWidth: Float, designHeight: Float, alpha: Float, islandRow: Boolean) {
        if (designWidth < 1.0F || designHeight < 1.0F) return
        // Endpoint scale: never magnify the source artwork, so text stays crisp and the pill does not
        // blow up while the surface grows around it. Shrinking is allowed, so a closing window carries
        // the card into the island instead of cropping it.
        val endpoint = min(islandBounds[2] / designWidth, islandBounds[3] / designHeight)
        val fit = min(shellW / designWidth, shellH / designHeight)
        val factor = min(endpoint, fit)
        renderer.push()
        renderer.translate(
            shellX + (shellW - designWidth * factor) / 2.0F,
            shellY + (shellH - designHeight * factor) / 2.0F,
        )
        renderer.scale(factor, 0.0F, 0.0F)
        renderer.alphaPush(alpha)
        if (islandRow) {
            Island.snapshot(renderer, Theme.scheme(), true)
        } else {
            MusicIsland.draw(renderer, Theme.scheme(), designWidth, designHeight, 1.0F)
        }
        renderer.alphaPop()
        renderer.pop()
    }

    /**
     * The window content fades in on Tablist's own curve — a plain `(k - 0.15) / 0.65` ramp plus an
     * 8 px upward slide — and is read at its final layout size, so nothing is squashed while the
     * surface grows around it. Like the tab list, the content rides the surface: it is anchored to the
     * card's origin and clipped by it, then lands exactly on the final rect when k reaches 1.
     */
    private fun drawMorphWindow(renderer: UI, k: Float, radius: Float) {
        val alpha = Material.clamp((k - 0.15F) / 0.65F, 0.0F, 1.0F)
        if (alpha <= 0.003F) return
        val inset = radius * (1.0F - k) * 0.3F + 1.0F
        drawScale = scale
        drawX = gx * scale
        drawY = gy * scale
        renderer.scissorPush(
            shellX + inset, shellY + inset, max(0.0F, shellW - inset * 2.0F),
            max(0.0F, shellH - inset * 2.0F),
        )
        renderer.push()
        renderer.translate(shellX, shellY + (1.0F - k) * -8.0F)
        renderer.scale(drawScale, 0.0F, 0.0F)
        renderer.alphaPush(alpha)
        drawWindow(renderer)
        renderer.alphaPop()
        renderer.pop()
        renderer.scissorPop()
    }

    /** Called by the module's Escape hook, so Escape and programmatic closes share the morph. */
    fun deferClose(): Boolean {
        if (closeCommitted) return false
        if (!closing) {
            closingBounds = if (shellW > 0.0F) floatArrayOf(shellX, shellY, shellW, shellH) else islandBounds.copyOf()
            closing = true
            focusSearch(false)
            returnMini = ModuleMusic.islandPillActive() && MusicIsland.hasTrack()
            endpointMini = returnMini
            // Prime the HUD endpoint now, then measure it: the morph must land on the exact rect the
            // island will occupy on the next HUD frame.
            Island.returnFromMusic(returnMini)
            islandBounds = Island.measure(width.toFloat(), height.toFloat())
            open.to(0.0F, CLOSE_MS, Ease.LINEAR)
            scrim.to(0.0F, 220.0F, Ease.DECELERATE)
            draggingProgress = false
            draggingVolume = false
            draggingSlider = null
            queueDrag = null
            queueDragTarget = -1
            setQueueDrawer(false)
        }
        return true
    }

    private fun interactive(): Boolean = !closing && open.isDone()

    private fun drawBackdrop(renderer: UI) {
        val current = scheme()
        val sw = width.toFloat()
        val sh = height.toFloat()
        if (!inGame) {
            renderer.rect(0.0F, 0.0F, sw, sh, current.surface)
            drawWanderingEarthBg(renderer, 0f, 0f, sw, sh, 0xFFEDEFF5.toInt())
            renderer.rect(0.0F, 0.0F, sw, sh, 0x6A060A12)
            return
        }
        if (Theme.frost()) Blur.prepare()
        // Subtle Wandering Earth backdrop behind the Glass Archipelago panes so the panel never feels empty
        renderer.rect(0.0F, 0.0F, sw, sh, Theme.scrim(scrim.value()))
        drawWanderingEarthBg(renderer, 0f, 0f, sw, sh, Material.withAlpha(0xFFE6ECF7.toInt(), (0.50f * scrim.value()).coerceIn(0f, 0.58f)))
        renderer.rect(0.0F, 0.0F, sw, sh, Material.withAlpha(0xFF05080F.toInt(), (0.40f * scrim.value()).coerceIn(0f, 0.48f)))
    }

    private fun drawWanderingEarthBg(renderer: UI, x: Float, y: Float, w: Float, h: Float, tint: Int) {
        if (w <= 1f || h <= 1f) return
        val texId = ensureWanderingEarthBg() ?: return
        val bgRatio = 1600f / 1000f
        val dstRatio = w / h
        var u0 = 0f; var v0 = 0f; var u1 = 1f; var v1 = 1f
        if (dstRatio > bgRatio) {
            val crop = bgRatio / dstRatio
            v0 = (1f - crop) * 0.5f
            v1 = 1f - v0
        } else {
            val crop = dstRatio / bgRatio
            u0 = (1f - crop) * 0.5f
            u1 = 1f - u0
        }
        renderer.image(texId, x, y, w, h, u0, v0, u1, v1, tint)
    }

    private fun ensureWanderingEarthBg(): Identifier? {
        if (bgLoadAttempted) return bgTextureId
        bgLoadAttempted = true
        runCatching {
            val stream = MusicScreen::class.java.getResourceAsStream("/assets/liquidbounce/textures/music/wandering_earth_bg.png")
                ?: return null
            val tex = stream.use { NativeImage.read(it).asTexture("music_wandering_earth_bg") }
            mc.textureManager.register(WANDERING_EARTH_BG, tex)
            bgTextureId = WANDERING_EARTH_BG
        }.onFailure {
            logger.warn("[Music] Failed to load Wandering Earth backdrop", it)
        }
        return bgTextureId
    }

    /**
     * 101 "Glass Archipelago": four separate floating 098 Gaussian-glass panes — a vertical Now
     * Playing stage, a command dock, a tab strip and the content deck — instead of the old single
     * shell with a left rail, top header and bottom mini-bar. Every surface is the same quiet
     * Gaussian glass (no rim, no bloom); hierarchy comes only from veil density and spacing.
     */
    private fun drawWindow(renderer: UI) {
        val current = scheme()
        renderer.scissorPush(0.0F, 0.0F, W, H)
        drawStage(renderer, current)
        drawDock(renderer, current)
        drawTabs(renderer, current)
        glassPane(renderer, DECK_X, DECK_Y, DECK_W, DECK_H, .30f)
        renderer.alphaPush(pageMotion.value().coerceIn(0f, 1f))
        if (lyricOpen) {
            lyricPanel.draw(renderer, current, DECK_X, DECK_Y, DECK_W, DECK_H)
        } else if (playlistOpen) {
            drawPlaylist(renderer, current)
        } else {
            drawContent(renderer, current)
        }
        renderer.alphaPop()
        if (queueDrawerOpen || queueDrawerMotion.value() > 0.001f) drawQueueSheet(renderer, current)
        if (qrOpen || qrMotion.value() > .001f) {
            val before = hits.size
            renderer.alphaPush(qrMotion.value().coerceIn(0f, 1f))
            drawQrOverlay(renderer, current)
            renderer.alphaPop()
            // Keep the modal shield during fade-out, but never invoke an invisible login action.
            if (!qrOpen || qrMotion.value() < .8f) while (hits.size > before + 1) hits.removeAt(hits.lastIndex)
        }
        renderer.scissorPop()
    }

    /** One floating 098 Gaussian-glass pane plus a neutral veil that sets its depth. */
    private fun glassPane(renderer: UI, x: Float, y: Float, w: Float, h: Float, veil: Float) {
        if (w <= 0f || h <= 0f) return
        renderer.musicPanelCard(x, y, w, h)
        renderer.rounded(x, y, w, h, 3f, Material.withAlpha(GLASS_VEIL, veil.coerceIn(0f, 1f)))
    }

    /**
     * A lighter glass tile nested inside a pane (cards, rows, buttons). It re-samples the same
     * Gaussian backdrop with a thinner veil, so it reads as a raised sheet of the same glass.
     * Tiles scrolled out of the content viewport are culled.
     */
    private fun glassTile(renderer: UI, x: Float, y: Float, w: Float, h: Float, lift: Float = 0f, accent: Float = 0f) {
        if (w <= 0f || h <= 0f) return
        if (clippingContentHits && (y + h < contentHitTop - 6f || y > CT_Y + CT_H + 6f)) return
        val current = scheme()
        renderer.musicPanelCard(x, y, w, h)
        renderer.rounded(x, y, w, h, 3f, Material.withAlpha(GLASS_VEIL, (.17f - .07f * lift).coerceIn(0f, 1f)))
        if (lift > .001f) renderer.rounded(x, y, w, h, 3f, Material.withAlpha(current.onSurface, .045f * lift))
        if (accent > .001f) {
            renderer.rounded(x, y, w, h, 3f, Material.withAlpha(current.primary, .13f * accent))
            renderer.rounded(x, y + 6f, 2f, max(0f, h - 12f), 1f, Material.withAlpha(current.primary, accent))
        }
    }

    // ------------------------------------------------------------ stage pane

    /** The vertical Now Playing stage: cover, spectrum, wave progress, transport and utilities. */
    private fun drawStage(renderer: UI, current: Scheme) {
        glassPane(renderer, STAGE_X, STAGE_Y, STAGE_W, STAGE_H, .34f)
        renderer.icon(I_MUSIC, STAGE_X + 26f, STAGE_Y + 26f, 20f, current.primary)
        renderer.text(MusicTypeface.HEADLINE, "Music", STAGE_X + 42f, STAGE_Y + 26f, current.onSurface, UI.ALIGN_LEFT)
        renderer.text(MusicTypeface.CAPTION, "${greeting()} · ${manager.provider.label}",
            STAGE_X + STAGE_W - 20f, STAGE_Y + 26f, current.onSurfaceVariant, UI.ALIGN_RIGHT)

        val song = manager.current
        val trackMix = trackMotion.value().coerceIn(0f, 1f)
        if (previousSong != null && trackMix < .999f) {
            renderer.alphaPush(1f - trackMix)
            drawStageIdentity(renderer, current, previousSong, -8f * trackMix)
            renderer.alphaPop()
        }
        renderer.alphaPush(if (previousSong == null && song == null) 1f else trackMix)
        drawStageIdentity(renderer, current, song, (1f - trackMix) * 8f)
        renderer.alphaPop()

        // Cover = lyric toggle, with a quiet glass caption on hover.
        val coverOver = controlMotion("stage-cover", song != null && inside(COVER_X, COVER_Y, COVER_SIZE, COVER_SIZE))
        if (coverOver > .01f) {
            renderer.rounded(COVER_X, COVER_Y + COVER_SIZE - 38f, COVER_SIZE, 38f, 3f,
                Material.withAlpha(0xff000000.toInt(), .46f * coverOver))
            renderer.alphaPush(coverOver)
            renderer.icon(I_LYRICS, COVER_X + COVER_SIZE / 2f - 34f, COVER_Y + COVER_SIZE - 19f, 16f, 0xFFF2F3F7.toInt())
            renderer.text(MusicTypeface.LABEL, if (lyricOpen) "收起歌词" else "打开歌词",
                COVER_X + COVER_SIZE / 2f - 22f, COVER_Y + COVER_SIZE - 19f, 0xFFF2F3F7.toInt(), UI.ALIGN_LEFT)
            renderer.alphaPop()
        }
        hit(COVER_X, COVER_Y, COVER_SIZE, COVER_SIZE) {
            if (manager.current != null) setLyricOpen(!lyricOpen)
        }
        if (song?.provider == MusicProvider.BILIBILI) {
            val liveTracks = manager.availableBiliSubtitles()
            if (liveTracks.isNotEmpty()) {
                val activeLan = manager.activeBiliSubtitleLan()
                val curTrack = liveTracks.firstOrNull { it.lan == activeLan }
                val activeLangLabel = if (activeLan == "off" || curTrack == null) "字幕:关" else "字幕:${curTrack.shortLabel()}"
                val pillW = max(68f, MusicTypeface.CAPTION.width(activeLangLabel) + 16f).coerceAtMost(COVER_SIZE - 12f)
                val pillX = COVER_X + COVER_SIZE - pillW - 6f
                val pillY = COVER_Y + 6f
                val pillOver = controlMotion("stage-bili-lang", inside(pillX, pillY, pillW, 22f))
                renderer.rounded(pillX, pillY, pillW, 22f, 11f,
                    Material.withAlpha(0xFF0E1016.toInt(), 0.62f + 0.18f * pillOver))
                renderer.outline(pillX, pillY, pillW, 22f, 11f, 1f, Material.withAlpha(current.primary, 0.45f + 0.35f * pillOver))
                renderer.text(MusicTypeface.CAPTION, activeLangLabel, pillX + pillW * 0.5f, pillY + 11f, 0xFFF2F3F7.toInt(), UI.ALIGN_CENTER)
                hit(pillX, pillY, pillW, 22f) {
                    val order = liveTracks.map { it.lan } + "off"
                    val idxNow = order.indexOf(activeLan)
                    val nextLan = order[(idxNow + 1) % order.size]
                    if (nextLan == "off") {
                        ModuleMusic.setBiliSubtitleLang("off")
                        notice("B站字幕：已关闭")
                    } else {
                        if (ModuleMusic.biliSubtitleLangEnum() == ModuleMusic.BiliSubtitleLang.OFF) {
                            ModuleMusic.setBiliSubtitleLang("auto")
                        }
                        manager.selectBiliSubtitleTrack(nextLan)
                        val lbl = liveTracks.firstOrNull { it.lan == nextLan }?.shortLabel() ?: nextLan
                        notice("已切换字幕轨道：$lbl")
                    }
                }
            }
        }

        MusicSpectrumRenderer.draw(renderer, COVER_X, COVER_Y + COVER_SIZE + 20f, COVER_SIZE, 12f, current.primary, .85f)

        val favorite = song != null && manager.favoriteSelected(song)
        transportButton(renderer, current, if (favorite) I_FAVORITE else I_FAVORITE_BORDER,
            STAGE_X + STAGE_W - 34f, TITLE_Y + 10f, 30f) {
            manager.current?.let { manager.toggleFavorite(it) }
        }

        // Wave progress: the wave only moves while audio is playing.
        val duration = manager.durationMs()
        val progress = if (progressPreview >= 0f) progressPreview else
            if (duration > 0L) (manager.positionMs() / duration.toFloat()).coerceIn(0f, 1f) else 0f
        val waveStyle = WavyProgressIndicator.Style(
            22f, if (manager.isPlaying()) .85f else 0f, 22f,
            current.primary, Material.withAlpha(current.onSurface, .14f),
        )
        WavyProgressIndicator.drawLinear(renderer, TRACK_X, TRACK_Y - 5f, TRACK_W, 10f,
            if (song != null && duration > 0L) progress else 0f, waveStyle)
        if (song != null && duration > 0L) {
            val active = draggingProgress || inside(TRACK_X, TRACK_Y - 12f, TRACK_W, 24f)
            val focus = controlMotion("seek", active)
            if (focus > .01f) renderer.circle(TRACK_X + TRACK_W * progress, TRACK_Y, 3f + 2f * focus, current.primary)
            val rect = MusicPanelLayout.progressHit
            hits.add(ProgressHit(rect.x, rect.y, rect.w, rect.h, TRACK_X, TRACK_W))
        }
        val shownPosition = if (progressPreview >= 0f && duration > 0L) (duration * progressPreview).toLong() else manager.positionMs()
        renderer.text(MusicTypeface.CAPTION, clock(shownPosition), TRACK_X, TRACK_Y + 18f, current.onSurfaceVariant, UI.ALIGN_LEFT)
        renderer.text(MusicTypeface.CAPTION, clock(duration), TRACK_X + TRACK_W, TRACK_Y + 18f, current.onSurfaceVariant, UI.ALIGN_RIGHT)

        // Transport row.
        val ty = MusicPanelLayout.TRANSPORT_Y
        transportButton(renderer, current, I_SHUFFLE, STAGE_X + 36f, ty, 34f) { manager.toggleShuffle() }
        if (manager.shuffle()) renderer.circle(STAGE_X + 36f, ty + 19f, 1.6f, current.primary)
        transportButton(renderer, current, I_PREV, STAGE_X + 92f, ty, 40f) { manager.previous(); lyricPanel.reset() }
        val playX = STAGE_X + STAGE_W / 2f - 28f
        val playY = ty - 24f
        val over = controlMotion("play", inside(playX, playY, 56f, 48f))
        renderer.rounded(playX, playY, 56f, 48f, 3f, Material.mix(current.primary, current.onSurface, .10f * over))
        val playing = playingMotion.value().coerceIn(0f, 1f)
        if (playing < .999f) {
            renderer.alphaPush(1f - playing)
            renderer.icon(I_PLAY, playX + 28f, ty, 26f - 4f * playing, current.onPrimary)
            renderer.alphaPop()
        }
        if (playing > .001f) {
            renderer.alphaPush(playing)
            renderer.icon(I_PAUSE, playX + 28f, ty, 22f + 4f * playing, current.onPrimary)
            renderer.alphaPop()
        }
        hit(playX, playY, 56f, 48f) { manager.togglePlay() }
        transportButton(renderer, current, I_NEXT, STAGE_X + STAGE_W - 92f, ty, 40f) { manager.next(); lyricPanel.reset() }
        transportButton(renderer, current, if (manager.repeat() == MusicManager.Repeat.ONE) I_REPEAT_ONE else I_REPEAT,
            STAGE_X + STAGE_W - 36f, ty, 34f) { manager.cycleRepeat() }
        if (manager.repeat() != MusicManager.Repeat.OFF) renderer.circle(STAGE_X + STAGE_W - 36f, ty + 19f, 1.6f, current.primary)

        // Utility row: mute + volume, lyrics, queue.
        val uy = MusicPanelLayout.UTILITY_Y
        glassTile(renderer, STAGE_X + 14f, uy - 18f, STAGE_W - 28f, 36f)
        transportButton(renderer, current, if (manager.volume() <= .001f) I_VOLUME_OFF else I_VOLUME,
            STAGE_X + 34f, uy, 30f) {
            val value = manager.volume()
            if (value > .001f) { unmutedVolume = value; manager.setVolume(0f) }
            else manager.setVolume(unmutedVolume)
        }
        val volume = manager.volume().coerceIn(0f, 1f)
        renderer.rounded(VOLUME_X, VOLUME_Y - 1.5f, VOLUME_W, 3f, 1.5f, Material.withAlpha(current.onSurface, .14f))
        renderer.rounded(VOLUME_X, VOLUME_Y - 1.5f, VOLUME_W * volume, 3f, 1.5f, current.primary)
        val volumeFocus = controlMotion("volume", draggingVolume || inside(VOLUME_X, VOLUME_Y - 12f, VOLUME_W, 24f))
        renderer.circle(VOLUME_X + VOLUME_W * volume, VOLUME_Y, 3f + 1.5f * volumeFocus, current.primary)
        val vr = MusicPanelLayout.volumeHit
        hits.add(VolumeHit(vr.x, vr.y, vr.w, vr.h, VOLUME_X, VOLUME_W))
        renderer.text(MusicTypeface.CAPTION, "${(volume * 100).roundToInt()}%", VOLUME_X + VOLUME_W + 8f, VOLUME_Y,
            current.onSurfaceVariant, UI.ALIGN_LEFT)
        transportButton(renderer, current, I_LYRICS, STAGE_X + STAGE_W - 70f, uy, 30f) {
            if (manager.current != null) setLyricOpen(!lyricOpen)
        }
        if (lyricOpen) renderer.circle(STAGE_X + STAGE_W - 70f, uy + 13f, 1.6f, current.primary)
        transportButton(renderer, current, I_QUEUE, STAGE_X + STAGE_W - 36f, uy, 30f) { setQueueDrawer(!queueDrawerOpen) }
        if (queueDrawerOpen) renderer.circle(STAGE_X + STAGE_W - 36f, uy + 13f, 1.6f, current.primary)

        val issue = when {
            manager.isLoadingTrack() -> manager.loadMessage()
            manager.engine.isBuffering() -> "解码中…"
            manager.playbackError() != null -> manager.playbackError()
            manager.cloudFavoriteError != null -> manager.cloudFavoriteError
            manager.library.error != null -> manager.library.error
            System.currentTimeMillis() < actionMessageUntil -> actionMessage
            else -> manager.alternateSource()?.let { "换源：$it" }
        }
        if (!issue.isNullOrBlank()) {
            renderer.text(MusicTypeface.CAPTION,
                renderer.truncate(MusicTypeface.CAPTION, issue, STAGE_W - 40f), STAGE_X + 20f, STAGE_Y + STAGE_H - 18f,
                if (manager.playbackError() != null) current.error else current.onSurfaceVariant,
                UI.ALIGN_LEFT)
        }
        if (song == null) MusicSpectrumAnalyzer.suspend()
    }

    private fun drawStageIdentity(renderer: UI, current: Scheme, song: Song?, offset: Float) {
        renderer.rounded(COVER_X, COVER_Y, COVER_SIZE, COVER_SIZE, 3f, Material.withAlpha(current.surfaceContainerHigh, .55f))
        val cover = song?.let { CoverCache.get(it.cover(300), texRadius(300, COVER_SIZE, 3f), 300) }
        if (cover != null) {
            renderer.imageRounded(cover, COVER_X, COVER_Y, COVER_SIZE, COVER_SIZE, 3f, -1)
        } else {
            renderer.icon(I_MUSIC, COVER_X + COVER_SIZE / 2f, COVER_Y + COVER_SIZE / 2f, 46f,
                Material.withAlpha(current.onSurfaceVariant, .7f))
        }
        renderer.text(MusicTypeface.HEADLINE,
            renderer.truncate(MusicTypeface.HEADLINE, song?.name ?: "未播放", COVER_SIZE - 48f),
            COVER_X, TITLE_Y + offset, current.onSurface, UI.ALIGN_LEFT)
        val subtitle = song?.let { if (it.album.isBlank()) it.artist else "${it.artist}  ·  ${it.album}" }.orEmpty()
        if (subtitle.isNotEmpty()) {
            renderer.text(ROW_SUB,
                renderer.truncate(ROW_SUB, subtitle, COVER_SIZE - 48f),
                COVER_X, TITLE_Y + 21f + offset, current.onSurfaceVariant, UI.ALIGN_LEFT)
        }
    }

    // ------------------------------------------------------------- dock pane

    private fun providerIndex(provider: MusicProvider): Int =
        PROVIDERS.indexOf(provider).coerceAtLeast(0)

    private fun providerSlotX(index: Int): Float =
        PROVIDER_TRACK_X + PROVIDER_PAD + index.coerceIn(0, PROVIDERS.lastIndex) * PROVIDER_SEG_W

    private fun switchProvider(target: MusicProvider) {
        val oldIdx = providerIndex(manager.provider)
        val newIdx = providerIndex(target)
        providerMotion.target(providerSlotX(newIdx))
        if (manager.provider == target) return
        val dir = if (newIdx > oldIdx) 1f else -1f
        providerMotion.impulse(dir * 140f)
        providerSlide.set(dir * 20f)
        providerSlide.to(0f, 240f, Ease.EMPHASIZED)
        focusSearch(false)
        manager.setProvider(target)
        playlistOpen = false
        lyricOpen = false
        qrOpen = false
        manager.cancelQrLogin()
        setQueueDrawer(false)
        if (searchText.isNotBlank()) manager.search(searchText)
        scroll.set(0f)
    }

    private fun triggerQuickSearch(term: String) {
        val clean = term.trim()
        if (clean.isEmpty()) return
        searchBuffer.replace(clean)
        page = Page.SEARCH
        playlistOpen = false
        lyricOpen = false
        qrOpen = false
        focusSearch(false)
        manager.library.rememberSearch(clean)
        manager.search(clean, MusicManager.SearchKind.SONG)
        scroll.set(0f)
    }

    /** Command dock: interactive sliding 3-platform switch, IME search field, account and close. */
    private fun drawDock(renderer: UI, current: Scheme) {
        glassPane(renderer, DOCK_X, DOCK_Y, DOCK_W, DOCK_H, .30f)
        val labels = PROVIDER_LABELS
        val trackX = PROVIDER_TRACK_X
        val trackY = PROVIDER_TRACK_Y
        val trackW = PROVIDER_TRACK_W
        val trackH = PROVIDER_TRACK_H
        val segW = PROVIDER_SEG_W
        val thumbH = trackH - PROVIDER_PAD * 2f
        val thumbY = trackY + PROVIDER_PAD
        val minThumbX = trackX + PROVIDER_PAD
        val maxThumbX = minThumbX + (PROVIDERS.size - 1) * segW

        // Recessed sliding rail + subtle hairline border
        renderer.rounded(trackX, trackY, trackW, trackH, trackH / 2f, Material.withAlpha(0xff000000.toInt(), .30f))
        renderer.outline(trackX, trackY, trackW, trackH, trackH / 2f, 1f,
            Material.withAlpha(current.onSurface, if (draggingProvider) .18f else .09f))

        // Subtle vertical tick dividers between slots
        for (i in 1 until PROVIDERS.size) {
            val divX = minThumbX + i * segW
            renderer.rect(divX - 0.5f, trackY + 11f, 1f, trackH - 22f, Material.withAlpha(current.onSurface, .08f))
        }

        val activeIdx = providerIndex(manager.provider)
        val targetThumbX = providerSlotX(activeIdx)
        if (!draggingProvider) {
            providerMotion.target(targetThumbX)
        }
        val rawThumbX = if (draggingProvider) providerDragThumbX else providerMotion.value()
        val thumbX = Material.clamp(rawThumbX, minThumbX, maxThumbX)
        val thumbCenterFloat = (thumbX - minThumbX) / segW

        // Raised sliding capsule thumb (glass-tinted with active primary sheen + micro glow bar)
        val trackHover = controlMotion("provider-track", draggingProvider || inside(trackX, trackY, trackW, trackH))
        renderer.rounded(thumbX, thumbY, segW, thumbH, thumbH / 2f,
            Material.mix(Material.withAlpha(current.primary, .30f), Material.withAlpha(current.primary, .42f),
                if (draggingProvider) 1f else trackHover * 0.5f))
        renderer.outline(thumbX, thumbY, segW, thumbH, thumbH / 2f, 1.0f,
            Material.withAlpha(current.primary, if (draggingProvider) .78f else .52f))
        renderer.rounded(thumbX + 16f, thumbY + thumbH - 3.5f, segW - 32f, 2f, 1f, current.primary)

        for (i in PROVIDERS.indices) {
            val slotX = minThumbX + i * segW
            val proximity = (1f - abs(thumbCenterFloat - i)).coerceIn(0f, 1f)
            val hoverAmt = controlMotion("provider:$i", !draggingProvider && inside(slotX, trackY, segW, trackH))
            if (proximity < 0.5f && hoverAmt > .01f) {
                renderer.rounded(slotX + 1f, thumbY + 1f, segW - 2f, thumbH - 2f, (thumbH - 2f) / 2f,
                    Material.withAlpha(current.onSurface, .05f * hoverAmt))
            }
            val labelCol = Material.mix(current.onSurfaceVariant, current.onSurface, proximity)
            renderer.text(MusicTypeface.LABEL_TIGHT, labels[i], slotX + segW / 2f, trackY + trackH / 2f,
                labelCol, UI.ALIGN_CENTER)
        }
        hits.add(ProviderDragHit(trackX, trackY, trackW, trackH, minThumbX, segW))

        val searchX = trackX + trackW + 12f
        val searchY = DOCK_Y + 8f
        val searchH = 40f
        val avatarSize = 40f
        val closeSize = 36f
        val closeX = DOCK_X + DOCK_W - 12f - closeSize
        val avatarX = closeX - 10f - avatarSize
        val searchW = avatarX - 12f - searchX
        val focused = searchFocused
        glassTile(renderer, searchX, searchY, searchW, searchH, if (focused) 1f else controlMotion("search", inside(searchX, searchY, searchW, searchH)) * .6f)
        if (focused) renderer.rect(searchX + 10f, searchY + searchH - 2f, searchW - 20f, 2f, current.primary)
        renderer.icon(I_SEARCH, searchX + 20f, searchY + 20f, 17f, if (focused) current.primary else current.onSurfaceVariant)
        val composing = searchBuffer.composition
        val fullText = searchText + composing
        val availableWidth = max(0f, searchW - if (fullText.isEmpty()) 52f else 78f)
        var visibleStart = 0
        while (visibleStart < fullText.length && SEARCH.width(fullText.substring(visibleStart)) > availableWidth) {
            visibleStart = fullText.offsetByCodePoints(visibleStart, 1)
        }
        val shown = if (fullText.isEmpty()) "搜索" else fullText.substring(visibleStart)
        val textColor = if (fullText.isEmpty()) Material.withAlpha(current.onSurfaceVariant, .75f) else current.onSurface
        val textX = searchX + 38f
        renderer.text(SEARCH, renderer.truncate(SEARCH, shown, availableWidth), textX, searchY + 20f, textColor, UI.ALIGN_LEFT)
        if (focused) {
            // IME caretPosition is a UTF-16 offset in the preedit string, not a commit.
            val caretOffset = (searchText.length + searchBuffer.compositionCaret).coerceAtMost(fullText.length)
            val caretLocal = max(0, caretOffset - visibleStart)
            val caretX = textX + SEARCH.width(shown.take(caretLocal)) + 1f
            if (composing.isNotEmpty() || (System.currentTimeMillis() / 530L) % 2L == 0L) {
                renderer.rect(caretX, searchY + 12f, 1.6f, 16f, current.primary)
            }
            // Candidate windows need a GUI-space rectangle, not the music window's local coordinates.
            val cx = (drawX + caretX * drawScale).roundToInt()
            val cy = (drawY + (searchY + 12f) * drawScale).roundToInt()
            val bottom = (drawY + (searchY + 28f) * drawScale).roundToInt()
            mc.textInputManager().setTextInputArea(cx, cy, cx + 1, max(cy + 1, bottom))
        }
        hits.add(SearchHit(searchX, searchY, searchW, searchH))
        if (fullText.isNotEmpty()) {
            val clearX = searchX + searchW - 22f
            renderer.icon(I_CLOSE, clearX, searchY + 20f, 16f, current.onSurfaceVariant)
            hit(clearX - 17f, searchY + 4f, 34f, 32f) {
                searchBuffer.replace(""); manager.search(""); page = Page.SEARCH; scroll.set(0f)
                playlistOpen = false; lyricOpen = false
                focusSearch(true)
            }
        }

        val avatarY = DOCK_Y + 8f
        val profile = manager.profile
        renderer.rounded(avatarX, avatarY, avatarSize, avatarSize, avatarSize / 2f, Material.withAlpha(current.surfaceContainerHighest, .8f))
        val avatar = profile?.let { CoverCache.get(it.avatar(80), texRadius(80, avatarSize, avatarSize / 2f), 80) }
        if (avatar != null) {
            renderer.imageRounded(avatar, avatarX, avatarY, avatarSize, avatarSize, avatarSize / 2f, -1)
        } else {
            renderer.icon(I_PERSON, avatarX + avatarSize / 2f, avatarY + avatarSize / 2f, 20f, current.onSurfaceVariant)
        }
        if (profile != null && profile.vipType > 0) renderer.circle(avatarX + avatarSize - 5f, avatarY + 5f, 4f, 0xFFF5C542.toInt())
        hit(avatarX, avatarY, avatarSize, avatarSize) {
            page = Page.MINE
            playlistOpen = false
            lyricOpen = false
            qrOpen = false
            manager.cancelQrLogin()
            scroll.set(0f)
        }
        transportButton(renderer, current, "\ue5cf", closeX + closeSize / 2f, DOCK_Y + DOCK_H / 2f, closeSize) { deferClose() }
    }

    // -------------------------------------------------------------- tab strip

    private fun drawTabs(renderer: UI, current: Scheme) {
        glassPane(renderer, TABS_X, TABS_Y, TABS_W, TABS_H, .26f)
        val pages = arrayOf(Page.HOME, Page.SEARCH, Page.MINE, Page.SETTINGS)
        val icons = arrayOf(I_HOME, I_SEARCH, I_PERSON, I_SETTINGS)
        val labels = arrayOf("发现", "搜索", "我的", "设置")
        railMotion.target(MusicPanelLayout.tab(pages.indexOf(page).coerceAtLeast(0)).x)
        val first = MusicPanelLayout.tab(0)
        if (!playlistOpen && !lyricOpen) {
            renderer.rounded(railMotion.value(), first.y, first.w, first.h, 3f, Material.withAlpha(current.primary, .16f))
            renderer.rect(railMotion.value() + 18f, first.y + first.h - 2f, first.w - 36f, 2f, current.primary)
        }
        for (i in pages.indices) {
            val rect = MusicPanelLayout.tab(i)
            val selected = page == pages[i] && !playlistOpen && !lyricOpen
            val over = controlMotion("nav:$i", inside(rect.x, rect.y, rect.w, rect.h))
            if (!selected && over > .01f) renderer.rounded(rect.x, rect.y, rect.w, rect.h, 3f,
                Material.withAlpha(current.onSurface, .05f * over))
            val color = if (selected) current.onSurface else current.onSurfaceVariant
            renderer.icon(icons[i], rect.x + 24f, rect.y + rect.h / 2f, 16f, if (selected) current.primary else color)
            renderer.text(MusicTypeface.LABEL, labels[i], rect.x + 38f, rect.y + rect.h / 2f, color, UI.ALIGN_LEFT)
            hit(rect.x, rect.y, rect.w, rect.h) {
                page = pages[i]; playlistOpen = false; lyricOpen = false; qrOpen = false
                manager.cancelQrLogin(); setQueueDrawer(false); scroll.set(0f)
                focusSearch(pages[i] == Page.SEARCH)
            }
        }
        // Library quick chips (recent, local favourites, queue) live on the strip's right end.
        val names = arrayOf("最近播放", "本地收藏", "队列")
        val quickIcons = arrayOf("\ue889", I_FAVORITE_BORDER, I_QUEUE)
        val chipW = 72f
        for (i in names.indices) {
            val x = TABS_X + TABS_W - 8f - (names.size - i) * (chipW + 4f) + 4f
            val y = first.y
            val active = (i == 2 && queueDrawerOpen) ||
                (i < 2 && playlistOpen && manager.playlistTitle == names[i])
            val over = controlMotion("library:$i", inside(x, y, chipW, first.h))
            renderer.rounded(x, y, chipW, first.h, 3f,
                Material.withAlpha(if (active) current.primary else current.onSurface, if (active) .16f else .03f + .05f * over))
            renderer.icon(quickIcons[i], x + 15f, y + first.h / 2f, 14f, if (active) current.primary else current.onSurfaceVariant)
            renderer.text(MusicTypeface.CAPTION, names[i], x + 27f, y + first.h / 2f,
                if (active) current.onSurface else current.onSurfaceVariant, UI.ALIGN_LEFT)
            hit(x, y, chipW, first.h) {
                focusSearch(false)
                if (i == 2) setQueueDrawer(!queueDrawerOpen) else {
                    page = Page.MINE; lyricOpen = false; qrOpen = false
                    manager.openLocalPlaylist(names[i], if (i == 0) manager.library.listeningHistory() else manager.library.favoriteSongs())
                    playlistOpen = true; scroll.set(0f)
                }
            }
        }
    }

    // ------------------------------------------------------------------ pages

    private fun drawContent(renderer: UI, current: Scheme) {
        renderer.scissorPush(CT_X, CT_Y, CT_W, CT_H)
        val slideX = providerSlide.value()
        val hasSlide = abs(slideX) > 0.15f
        if (hasSlide) {
            renderer.push()
            renderer.translate(slideX, 0f)
        }
        val start = CT_Y - scroll.value() + (1f - pageMotion.value()) * 8f
        var y = start
        clippingContentHits = true
        contentHitTop = CT_Y
        try {
            y = when (page) {
                Page.HOME -> drawHome(renderer, current, y)
                Page.SEARCH -> drawSearchPage(renderer, current, y)
                Page.MINE -> drawMine(renderer, current, y)
                Page.SETTINGS -> drawSettings(renderer, current, y)
            }
        } finally {
            clippingContentHits = false
        }
        if (hasSlide) {
            renderer.pop()
        }
        contentHeight = y - start + 12.0F
        contentViewportHeight = CT_H
        contentScrollable = contentHeight > contentViewportHeight
        renderer.scissorPop()
    }

    private fun shimmerAlpha(seed: Int): Float {
        val phase = (System.currentTimeMillis() % 1800L) / 1800.0 * Math.PI * 2.0 + seed * 0.48
        return 0.045f + 0.040f * (0.5f + 0.5f * sin(phase).toFloat())
    }

    private fun drawPlayingBars(renderer: UI, cx: Float, cy: Float, color: Int) {
        val t = (System.currentTimeMillis() % 1200L) / 1200.0 * Math.PI * 2.0
        val h0 = 4.5f + 6.5f * (0.5f + 0.5f * sin(t).toFloat())
        val h1 = 4.5f + 6.5f * (0.5f + 0.5f * sin(t + 2.1).toFloat())
        val h2 = 4.5f + 6.5f * (0.5f + 0.5f * sin(t + 4.2).toFloat())
        renderer.rounded(cx - 5.5f, cy + 5.5f - h0, 2.4f, h0, 1.2f, color)
        renderer.rounded(cx - 1.2f, cy + 5.5f - h1, 2.4f, h1, 1.2f, color)
        renderer.rounded(cx + 3.1f, cy + 5.5f - h2, 2.4f, h2, 1.2f, color)
    }

    private fun drawStatStrip(renderer: UI, current: Scheme, y: Float): Float {
        val library = manager.library
        val recent = library.listeningHistory()
        val favs = library.favoriteSongs()
        val queueSize = manager.queueView().songs.size
        val localCount = if (manager.provider == MusicProvider.KUGOU) manager.importedSongs().size else library.playlistNames().size
        val fourthLabel = if (manager.provider == MusicProvider.KUGOU) "本地解密" else "本地歌单"
        val fourthIcon = if (manager.provider == MusicProvider.KUGOU) I_MUSIC else I_ADD

        val titles = arrayOf("最近播放", "本地收藏", "播放队列", fourthLabel)
        val counts = arrayOf(recent.size.toString(), favs.size.toString(), queueSize.toString(), localCount.toString())
        val icons = arrayOf("\ue889", I_FAVORITE, I_QUEUE, fourthIcon)
        val gap = 10f
        val tileW = (CT_W - 16f - gap * 3f) / 4f
        val tileH = 54f
        for (i in 0..3) {
            val tx = CT_X + 8f + i * (tileW + gap)
            val over = controlMotion("home-kpi:$i", inside(tx, y, tileW, tileH))
            glassTile(renderer, tx, y, tileW, tileH, over, if (i == 2 && queueDrawerOpen) 1f else 0f)
            renderer.rounded(tx + 10f, y + 13f, 28f, 28f, 3f, Material.withAlpha(current.primary, .14f + .08f * over))
            renderer.icon(icons[i], tx + 24f, y + 27f, 15f, current.primary)
            renderer.text(MusicTypeface.HEADLINE, counts[i], tx + 46f, y + 19f, current.onSurface, UI.ALIGN_LEFT)
            renderer.text(MusicTypeface.CAPTION, titles[i], tx + 46f, y + 36f, current.onSurfaceVariant, UI.ALIGN_LEFT)
            hit(tx, y, tileW, tileH) {
                when (i) {
                    0 -> {
                        manager.openLocalPlaylist("最近播放", library.listeningHistory())
                        playlistOpen = true; lyricOpen = false; scroll.set(0f)
                    }
                    1 -> {
                        manager.openLocalPlaylist("本地收藏", library.favoriteSongs())
                        playlistOpen = true; lyricOpen = false; scroll.set(0f)
                    }
                    2 -> setQueueDrawer(!queueDrawerOpen)
                    else -> {
                        if (manager.provider == MusicProvider.KUGOU) {
                            manager.openLocalPlaylist("本地解密音频", manager.importedSongs())
                            playlistOpen = true; lyricOpen = false; scroll.set(0f)
                        } else {
                            page = Page.MINE; playlistOpen = false; lyricOpen = false; scroll.set(0f)
                        }
                    }
                }
            }
        }
        return y + tileH + 14f
    }

    private fun drawHotTagsRow(renderer: UI, current: Scheme, tags: Array<String>, startY: Float): Float {
        var x = CT_X + 8f
        var y = startY
        val maxX = CT_X + CT_W - 8f
        val chipH = 26f
        val gap = 7f
        for (tag in tags) {
            val w = MusicTypeface.LABEL.width(tag) + 24f
            if (x + w > maxX && x > CT_X + 8f) {
                x = CT_X + 8f
                y += chipH + gap
            }
            val over = controlMotion("hot-tag:${manager.provider}:$tag", inside(x, y, w, chipH))
            glassTile(renderer, x, y, w, chipH, over)
            renderer.outline(x, y, w, chipH, 3f, 1f,
                Material.withAlpha(if (over > 0.2f) current.primary else current.onSurface, .09f + .24f * over))
            renderer.text(MusicTypeface.LABEL_TIGHT, tag, x + w / 2f, y + chipH / 2f,
                Material.mix(current.onSurfaceVariant, current.onSurface, 0.35f + 0.65f * over), UI.ALIGN_CENTER)
            hit(x, y, w, chipH) { triggerQuickSearch(tag) }
            x += w + gap
        }
        return y + chipH + 14f
    }

    private fun drawMiniSongGrid(renderer: UI, current: Scheme, songs: List<Song>, startY: Float, maxItems: Int, keyPrefix: String): Float {
        val shown = if (songs.size > maxItems) songs.subList(0, maxItems) else songs
        if (shown.isEmpty()) return startY
        val gap = 10f
        val cols = 2
        val cardW = (CT_W - 16f - gap) / cols
        val cardH = 56f
        val playing = manager.current
        for (i in shown.indices) {
            val song = shown[i]
            val col = i % cols
            val row = i / cols
            val cx = CT_X + 8f + col * (cardW + gap)
            val cy = startY + row * (cardH + gap)
            if (cy + cardH < CT_Y - 8f || cy > CT_Y + CT_H + 8f) continue
            val isCurrent = playing != null && playing.sameTrack(song) && manager.isPlaying()
            val over = controlMotion("$keyPrefix:$i:${song.id}", inside(cx, cy, cardW, cardH))
            glassTile(renderer, cx, cy, cardW, cardH, over, if (isCurrent) 1f else 0f)
            val coverSize = 42f
            val coverX = cx + 7f
            val coverY = cy + 7f
            val cover = CoverCache.get(song.cover(120), texRadius(120, coverSize, 3f), 120)
            if (cover != null) {
                renderer.imageRounded(cover, coverX, coverY, coverSize, coverSize, 3f, -1)
            } else {
                renderer.rounded(coverX, coverY, coverSize, coverSize, 3f, Material.withAlpha(current.primaryContainer, 0.45f))
                renderer.icon(I_MUSIC, coverX + coverSize / 2f, coverY + coverSize / 2f, 17f, Material.withAlpha(current.onPrimaryContainer, 0.85f))
            }
            if (over > .05f || isCurrent) {
                renderer.rounded(coverX, coverY, coverSize, coverSize, 3f,
                    Material.withAlpha(0xff000000.toInt(), if (isCurrent) .42f else .38f * over))
                if (isCurrent) {
                    drawPlayingBars(renderer, coverX + coverSize / 2f, coverY + coverSize / 2f, current.primary)
                } else {
                    renderer.alphaPush(over)
                    renderer.icon(I_PLAY, coverX + coverSize / 2f, coverY + coverSize / 2f, 18f, 0xFFFFFFFF.toInt())
                    renderer.alphaPop()
                }
            }
            val textX = coverX + coverSize + 10f
            val textMaxW = cardW - (coverSize + 68f)
            renderer.text(CARD_TITLE, renderer.truncate(CARD_TITLE, song.name, textMaxW),
                textX, cy + 20f, if (isCurrent) current.primary else current.onSurface, UI.ALIGN_LEFT)
            renderer.text(MusicTypeface.CAPTION, renderer.truncate(MusicTypeface.CAPTION, song.artist, textMaxW),
                textX, cy + 37f, current.onSurfaceVariant, UI.ALIGN_LEFT)

            val liked = manager.favoriteSelected(song)
            val rightX = cx + cardW - 12f
            if (over > 0.15f || liked) {
                val heartX = cx + cardW - 22f
                renderer.icon(if (liked) I_FAVORITE else I_FAVORITE_BORDER, heartX, cy + cardH / 2f, 16f,
                    if (liked) current.primary else current.onSurfaceVariant)
                hit(heartX - 13f, cy + 12f, 26f, 32f) {
                    manager.toggleFavorite(song)
                    notice("收藏已更新")
                }
            } else {
                renderer.text(MusicTypeface.CAPTION, duration(song.durationMs), rightX, cy + cardH / 2f,
                    Material.withAlpha(current.onSurfaceVariant, .75f), UI.ALIGN_RIGHT)
            }
            hit(cx, cy, cardW - if (over > 0.15f || liked) 36f else 0f, cardH) {
                manager.play(song, songs)
                lyricPanel.reset()
            }
        }
        val rows = (shown.size + cols - 1) / cols
        return startY + rows * (cardH + gap) + 4f
    }

    private fun drawPlaylistSkeleton(renderer: UI, current: Scheme, y: Float, columns: Int, count: Int): Float {
        val gap = 12f
        val available = CT_W - 16f
        val cardW = (available - gap * (columns - 1)) / columns
        val cardH = cardW + 34f
        val rows = (count + columns - 1) / columns
        for (i in 0 until count) {
            val col = i % columns
            val row = i / columns
            val x = CT_X + 8f + col * (cardW + gap)
            val cy = y + row * (cardH + gap)
            if (cy + cardH < CT_Y || cy > CT_Y + CT_H) continue
            val pulse = shimmerAlpha(i)
            glassTile(renderer, x, cy, cardW, cardH)
            renderer.rounded(x + 6f, cy + 6f, cardW - 12f, cardW - 12f, 3f, Material.withAlpha(current.onSurface, pulse))
            renderer.rounded(x + 8f, cy + cardW + 5f, (cardW - 16f) * 0.78f, 9f, 2f, Material.withAlpha(current.onSurface, pulse * 1.15f))
            renderer.rounded(x + 8f, cy + cardW + 19f, (cardW - 16f) * 0.42f, 7f, 2f, Material.withAlpha(current.onSurface, pulse * 0.85f))
        }
        return y + rows * (cardH + gap)
    }

    private fun drawHome(renderer: UI, current: Scheme, startY: Float): Float {
        var y = startY
        // Header: crisp greeting + live platform status pill + refresh trigger
        renderer.text(DISPLAY, greeting(), CT_X + 8.0F, y + 18.0F, current.onSurface, UI.ALIGN_LEFT)
        val badgeText = manager.provider.label
        val badgeW = MusicTypeface.CAPTION.width(badgeText) + 18f
        val badgeX = CT_X + 18f + DISPLAY.width(greeting())
        renderer.rounded(badgeX, y + 8f, badgeW, 20f, 10f, Material.withAlpha(current.primary, .18f))
        renderer.text(MusicTypeface.CAPTION, badgeText, badgeX + badgeW / 2f, y + 18f, current.primary, UI.ALIGN_CENTER)

        if (manager.provider != MusicProvider.BILIBILI) {
            val refX = CT_X + CT_W - 40f
            val refOver = controlMotion("home-refresh", inside(refX, y + 2f, 32f, 32f))
            glassTile(renderer, refX, y + 2f, 32f, 32f, refOver)
            renderer.icon(I_REFRESH, refX + 16f, y + 18f, 16f, if (manager.homeLoading()) current.primary else current.onSurfaceVariant)
            hit(refX, y + 2f, 32f, 32f) { manager.loadHome() }
        }
        y += 42.0F

        // 4 interactive glass stat tiles
        y = drawStatStrip(renderer, current, y)

        val library = manager.library
        val recent = library.listeningHistory()
        val favs = library.favoriteSongs()

        if (manager.provider == MusicProvider.BILIBILI) {
            val liveTracks = manager.availableBiliSubtitles()
            if (liveTracks.isNotEmpty() && manager.current?.provider == MusicProvider.BILIBILI) {
                val labels = liveTracks.map { it.shortLabel() } + "关闭字幕"
                val codes = liveTracks.map { it.lan } + "off"
                val activeSel = if (ModuleMusic.biliSubtitleLangEnum() == ModuleMusic.BiliSubtitleLang.OFF) "off" else manager.activeBiliSubtitleLan()
                y = chipRow(
                    renderer, current, "当前视频可用字幕（动态检测）",
                    labels.toTypedArray(),
                    codes.toTypedArray(),
                    arrayOf(activeSel),
                    y,
                ) { lan ->
                    if (lan == "off") {
                        ModuleMusic.setBiliSubtitleLang("off")
                        notice("B站字幕：已关闭")
                    } else {
                        if (ModuleMusic.biliSubtitleLangEnum() == ModuleMusic.BiliSubtitleLang.OFF) {
                            ModuleMusic.setBiliSubtitleLang("auto")
                        }
                        manager.selectBiliSubtitleTrack(lan)
                        val doc = liveTracks.firstOrNull { it.lan == lan }?.shortLabel() ?: lan
                        notice("已切换字幕轨道：$doc")
                    }
                }
                y += 6f
            }

            y = section(renderer, current, "热门分类", y)
            val cats = arrayOf("音乐现场", "Vocaloid", "翻唱", "BGM", "乐器演奏", "日系", "电音", "国风")
            val gap = 10f
            val cols = 4
            val cw = (CT_W - 16f - gap * (cols - 1)) / cols
            val ch = 54f
            for (i in cats.indices) {
                val col = i % cols
                val row = i / cols
                val cx = CT_X + 8f + col * (cw + gap)
                val cy = y + row * (ch + gap)
                val over = controlMotion("bili-cat:$i", inside(cx, cy, cw, ch))
                glassTile(renderer, cx, cy, cw, ch, over)
                renderer.rounded(cx + 10f, cy + 14f, 26f, 26f, 3f, Material.withAlpha(current.primary, .14f + .10f * over))
                renderer.icon(if (i % 2 == 0) I_MUSIC else I_SEARCH, cx + 23f, cy + 27f, 14f, current.primary)
                renderer.text(MusicTypeface.LABEL, cats[i], cx + 44f, cy + ch / 2f, current.onSurface, UI.ALIGN_LEFT)
                hit(cx, cy, cw, ch) { triggerQuickSearch(cats[i]) }
            }
            y += 2 * (ch + gap) + 6f

            val history = library.searchHistory()
            if (history.isNotEmpty()) {
                y = section(renderer, current, "最近搜索", y)
                y = drawHotTagsRow(renderer, current, history.take(10).toTypedArray(), y)
            }
            if (recent.isNotEmpty()) {
                y = section(renderer, current, "最近播放", y)
                y = drawMiniSongGrid(renderer, current, recent, y, 6, "bili-recent")
            }
            if (favs.isNotEmpty()) {
                y = section(renderer, current, "本地收藏", y)
                y = drawMiniSongGrid(renderer, current, favs, y, 4, "bili-fav")
            }
            return y
        }

        // Instant discovery genre/mood tags (zero intro copy)
        val tags = if (manager.provider == MusicProvider.KUGOU) HOT_TAGS_KUGOU else HOT_TAGS_NETEASE
        y = drawHotTagsRow(renderer, current, tags, y)

        // Continue listening recent tracks (immediately fills viewport with covers when available)
        if (recent.isNotEmpty()) {
            y = section(renderer, current, "继续播放", y)
            y = drawMiniSongGrid(renderer, current, recent, y, 4, "home-recent")
        }

        // Recommended playlists or sleek animated skeleton cards / action tiles
        y = section(renderer, current, if (manager.provider == MusicProvider.KUGOU) "酷狗热门" else "推荐歌单", y)
        val home = manager.home
        if (home.isEmpty()) {
            if (manager.homeLoading()) {
                y = drawPlaylistSkeleton(renderer, current, y, 4, 8)
            } else {
                val gap = 10f
                val cardW = (CT_W - 16f - gap * 2f) / 3f
                val cardH = 62f
                val actLabels = arrayOf("刷新推荐", "搜索音乐", if (manager.profile == null) "扫码登录" else "我的歌单")
                val actIcons = arrayOf(I_REFRESH, I_SEARCH, I_PERSON)
                for (i in 0..2) {
                    val ax = CT_X + 8f + i * (cardW + gap)
                    val over = controlMotion("home-empty:$i", inside(ax, y, cardW, cardH))
                    glassTile(renderer, ax, y, cardW, cardH, over)
                    renderer.rounded(ax + 12f, y + 15f, 32f, 32f, 3f, Material.withAlpha(current.primary, .16f))
                    renderer.icon(actIcons[i], ax + 28f, y + 31f, 17f, current.primary)
                    renderer.text(MusicTypeface.HEADLINE, actLabels[i], ax + 54f, y + cardH / 2f, current.onSurface, UI.ALIGN_LEFT)
                    hit(ax, y, cardW, cardH) {
                        when (i) {
                            0 -> manager.loadHome()
                            1 -> { page = Page.SEARCH; focusSearch(true); scroll.set(0f) }
                            else -> {
                                if (manager.profile == null && manager.provider == MusicProvider.NETEASE) {
                                    manager.cancelQrLogin(); qrOpen = true; manager.startQrLogin(false)
                                } else {
                                    page = Page.MINE; scroll.set(0f)
                                }
                            }
                        }
                    }
                }
                y += cardH + 14f
            }
        } else {
            y = grid(renderer, current, home, y, 4, true)
        }

        val mine = manager.myPlaylists
        if (mine.isNotEmpty()) {
            y += 6f
            y = section(renderer, current, "我的歌单", y)
            y = grid(renderer, current, mine, y, 4, true)
        }
        if (favs.isNotEmpty()) {
            y += 6f
            y = section(renderer, current, "本地收藏", y)
            y = drawMiniSongGrid(renderer, current, favs, y, 4, "home-fav")
        }
        return y
    }

    private fun greeting(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            hour < 5 -> "夜深了"
            hour < 11 -> "早上好"
            hour < 14 -> "中午好"
            hour < 18 -> "下午好"
            else -> "晚上好"
        }
    }

    private fun section(renderer: UI, current: Scheme, title: String, y: Float): Float {
        renderer.rounded(CT_X + 8.0F, y + 7.0F, 3.0F, 14.0F, 1.5F, current.primary)
        renderer.text(MusicTypeface.HEADLINE, title, CT_X + 18.0F, y + 14.0F, current.onSurface, UI.ALIGN_LEFT)
        renderer.rect(CT_X + 26.0F + MusicTypeface.HEADLINE.width(title), y + 14.0F,
            max(0.0F, CT_W - 42.0F - MusicTypeface.HEADLINE.width(title)), 1.0F,
            Material.withAlpha(current.onSurface, 0.07F))
        return y + 34.0F
    }

    private fun grid(renderer: UI, current: Scheme, playlists: List<Playlist>, y: Float, columns: Int, withTitle: Boolean): Float {
        val gap = 12.0F
        val available = CT_W - 16.0F
        val cardW = (available - gap * (columns - 1)) / columns
        val cardH = cardW + (if (withTitle) 40.0F else 0.0F)
        val rows = (playlists.size + columns - 1) / columns
        for (i in playlists.indices) {
            val playlist = playlists[i]
            val column = i % columns
            val row = i / columns
            val x = CT_X + 8.0F + column * (cardW + gap)
            val cy = y + row * (cardH + gap)
            if (cy + cardH < CT_Y || cy > CT_Y + CT_H) continue
            val over = controlMotion("playlist:${playlist.provider}:${playlist.providerKey}:${playlist.id}", inside(x, cy, cardW, cardH))
            // Each playlist is its own raised glass sheet; hover lifts it and nudges the cover up.
            glassTile(renderer, x, cy, cardW, cardH, over)
            val lift = 2.0F * over
            val cover = CoverCache.get(playlist.cover(220), texRadius(220, cardW - 12.0F, 3.0F), 220)
            if (cover != null) {
                renderer.imageRounded(cover, x + 6.0F, cy + 6.0F - lift, cardW - 12.0F, cardW - 12.0F, 3.0F, -1)
            } else {
                renderer.rounded(x + 6.0F, cy + 6.0F - lift, cardW - 12.0F, cardW - 12.0F, 3.0F, Material.withAlpha(current.primaryContainer, 0.45F))
                renderer.icon(I_MUSIC, x + cardW / 2.0F, cy + cardW / 2.0F - lift, 22.0F, Material.withAlpha(current.onPrimaryContainer, 0.8F))
            }
            if (playlist.trackCount > 0) {
                val badge = "${playlist.trackCount}"
                val bw = MusicTypeface.MICRO.width(badge) + 10f
                renderer.rounded(x + cardW - 10f - bw, cy + 10f - lift, bw, 16f, 2f,
                    Material.withAlpha(0xff000000.toInt(), .54f))
                renderer.text(MusicTypeface.MICRO, badge, x + cardW - 10f - bw / 2f, cy + 18f - lift,
                    0xFFF2F5FA.toInt(), UI.ALIGN_CENTER)
            }
            if (over > .01f) {
                renderer.alphaPush(over)
                renderer.circle(x + cardW - 22.0F, cy + cardW - 22.0F - lift, 13.0F, current.primary)
                renderer.icon(I_PLAY, x + cardW - 22.0F, cy + cardW - 22.0F - lift, 16.0F, current.onPrimary)
                renderer.alphaPop()
            }
            renderer.text(CARD_TITLE, renderer.truncate(CARD_TITLE, playlist.name, cardW - 16.0F), x + 8.0F, cy + cardW + 4.0F, current.onSurface, UI.ALIGN_LEFT)
            renderer.text(MusicTypeface.CAPTION, "${playlist.trackCount} 首", x + 8.0F, cy + cardW + 22.0F, Material.withAlpha(current.onSurfaceVariant, 0.82F), UI.ALIGN_LEFT)
            hit(x, cy, cardW, cardH) {
                manager.openPlaylist(playlist)
                playlistOpen = true
                lyricOpen = false
                scroll.set(0.0F)
            }
        }
        return y + rows * (cardH + gap)
    }

    private fun drawSearchSkeleton(renderer: UI, current: Scheme, startY: Float): Float {
        var y = startY
        // Top match card placeholder
        val p0 = shimmerAlpha(0)
        glassTile(renderer, CT_X + 8f, y, CT_W - 16f, 88f)
        renderer.rounded(CT_X + 18f, y + 10f, 68f, 68f, 3f, Material.withAlpha(current.onSurface, p0))
        renderer.rounded(CT_X + 98f, y + 22f, 190f, 14f, 2f, Material.withAlpha(current.onSurface, p0 * 1.2f))
        renderer.rounded(CT_X + 98f, y + 46f, 130f, 10f, 2f, Material.withAlpha(current.onSurface, p0 * 0.85f))
        y += 100f
        for (i in 0..4) {
            val p = shimmerAlpha(i + 1)
            glassTile(renderer, CT_X + 8f, y, CT_W - 16f, 52f)
            renderer.rounded(CT_X + 42f, y + 6f, 40f, 40f, 3f, Material.withAlpha(current.onSurface, p))
            renderer.rounded(CT_X + 94f, y + 14f, 160f + (i % 3) * 36f, 11f, 2f, Material.withAlpha(current.onSurface, p * 1.15f))
            renderer.rounded(CT_X + 94f, y + 32f, 110f, 8f, 2f, Material.withAlpha(current.onSurface, p * 0.8f))
            y += 58f
        }
        return y
    }

    private fun drawTopMatchCard(renderer: UI, current: Scheme, song: Song, allSongs: List<Song>, y: Float): Float {
        val cardX = CT_X + 8f
        val cardW = CT_W - 16f
        val cardH = 92f
        val playing = manager.current
        val isCurrent = playing != null && playing.sameTrack(song) && manager.isPlaying()
        val over = controlMotion("search-top:${song.id}", inside(cardX, y, cardW, cardH))
        glassTile(renderer, cardX, y, cardW, cardH, over, if (isCurrent) 1f else 0.45f)
        renderer.rounded(cardX, y, cardW, cardH, 3f, Material.withAlpha(current.primary, .06f + .04f * over))

        val coverSize = 72f
        val coverX = cardX + 10f
        val coverY = y + 10f
        val cover = CoverCache.get(song.cover(180), texRadius(180, coverSize, 3f), 180)
        if (cover != null) {
            renderer.imageRounded(cover, coverX, coverY, coverSize, coverSize, 3f, -1)
        } else {
            renderer.rounded(coverX, coverY, coverSize, coverSize, 3f, Material.withAlpha(current.primaryContainer, 0.50f))
            renderer.icon(I_MUSIC, coverX + coverSize / 2f, coverY + coverSize / 2f, 28f, current.onPrimaryContainer)
        }
        if (over > .05f || isCurrent) {
            renderer.rounded(coverX, coverY, coverSize, coverSize, 3f,
                Material.withAlpha(0xff000000.toInt(), if (isCurrent) .42f else .35f * over))
            if (isCurrent) {
                drawPlayingBars(renderer, coverX + coverSize / 2f, coverY + coverSize / 2f, current.primary)
            } else {
                renderer.alphaPush(over)
                renderer.icon(I_PLAY, coverX + coverSize / 2f, coverY + coverSize / 2f, 26f, 0xFFFFFFFF.toInt())
                renderer.alphaPop()
            }
        }

        val infoX = coverX + coverSize + 14f
        val infoMaxW = cardW - (coverSize + 210f)
        // Small tag badge
        val tagLabel = "最佳匹配"
        val tagW = MusicTypeface.MICRO.width(tagLabel) + 12f
        renderer.rounded(infoX, y + 13f, tagW, 16f, 2f, Material.withAlpha(current.primary, .22f))
        renderer.text(MusicTypeface.MICRO, tagLabel, infoX + tagW / 2f, y + 21f, current.primary, UI.ALIGN_CENTER)
        val durStr = duration(song.durationMs)
        renderer.text(MusicTypeface.CAPTION, "${song.provider.label}  ·  $durStr",
            infoX + tagW + 8f, y + 21f, current.onSurfaceVariant, UI.ALIGN_LEFT)

        renderer.text(MusicTypeface.HEADLINE_LARGE, renderer.truncate(MusicTypeface.HEADLINE_LARGE, song.name, infoMaxW),
            infoX, y + 46f, if (isCurrent) current.primary else current.onSurface, UI.ALIGN_LEFT)
        val meta = if (song.album.isBlank()) song.artist else "${song.artist}  ·  ${song.album}"
        renderer.text(ROW_SUB, renderer.truncate(ROW_SUB, meta, infoMaxW),
            infoX, y + 70f, current.onSurfaceVariant, UI.ALIGN_LEFT)

        // Action cluster on right
        val playW = 68f
        val playH = 32f
        val playX = cardX + cardW - 14f - playW
        val playY = y + (cardH - playH) / 2f
        val playOver = controlMotion("search-top-play", inside(playX, playY, playW, playH))
        renderer.rounded(playX, playY, playW, playH, 3f, Material.mix(current.primary, current.onSurface, .12f * playOver))
        renderer.icon(if (isCurrent) I_PAUSE else I_PLAY, playX + 20f, playY + playH / 2f, 16f, current.onPrimary)
        renderer.text(MusicTypeface.LABEL, if (isCurrent) "暂停" else "播放", playX + 32f, playY + playH / 2f, current.onPrimary, UI.ALIGN_LEFT)

        val addX = playX - 24f
        val heartX = addX - 32f
        val nextX = heartX - 32f
        val iconY = y + cardH / 2f
        val liked = manager.favoriteSelected(song)

        val nextOver = controlMotion("top-next", inside(nextX - 14f, iconY - 14f, 28f, 28f))
        if (nextOver > .01f) renderer.rounded(nextX - 14f, iconY - 14f, 28f, 28f, 3f, Material.withAlpha(current.onSurface, .08f * nextOver))
        renderer.icon(I_QUEUE, nextX, iconY, 17f, current.onSurfaceVariant)

        val heartOver = controlMotion("top-heart", inside(heartX - 14f, iconY - 14f, 28f, 28f))
        if (heartOver > .01f) renderer.rounded(heartX - 14f, iconY - 14f, 28f, 28f, 3f, Material.withAlpha(current.onSurface, .08f * heartOver))
        renderer.icon(if (liked) I_FAVORITE else I_FAVORITE_BORDER, heartX, iconY, 17f, if (liked) current.primary else current.onSurfaceVariant)

        val addOver = controlMotion("top-add", inside(addX - 14f, iconY - 14f, 28f, 28f))
        if (addOver > .01f) renderer.rounded(addX - 14f, iconY - 14f, 28f, 28f, 3f, Material.withAlpha(current.onSurface, .08f * addOver))
        renderer.icon(I_ADD, addX, iconY, 17f, current.onSurfaceVariant)

        hit(cardX, y, nextX - 16f - cardX, cardH) {
            manager.library.rememberSearch(searchText)
            manager.play(song, allSongs)
            lyricPanel.reset()
        }
        hit(playX, playY, playW, playH) {
            if (isCurrent) {
                manager.togglePlay()
            } else {
                manager.library.rememberSearch(searchText)
                manager.play(song, allSongs)
                lyricPanel.reset()
            }
        }
        hit(nextX - 14f, iconY - 14f, 28f, 28f) {
            manager.queueNext(song)
            notice("已加入下一首")
        }
        hit(heartX - 14f, iconY - 14f, 28f, 28f) {
            manager.toggleFavorite(song)
            notice("收藏已更新")
        }
        hit(addX - 14f, iconY - 14f, 28f, 28f) {
            addSongToLocalPlaylist(song)
        }
        return y + cardH + 12f
    }

    private fun drawSearchResultRows(renderer: UI, current: Scheme, songs: List<Song>, allSongs: List<Song>, startIndex: Int, startY: Float): Float {
        var y = startY
        val rowPitch = 58f
        val rowH = 52f
        val playing = manager.current
        for (i in songs.indices) {
            val song = songs[i]
            val rowY = y + i * rowPitch
            if (rowY + rowPitch < CT_Y - 8f || rowY > CT_Y + CT_H + 8f) continue
            val isCurrent = playing != null && playing.sameTrack(song) && manager.isPlaying()
            val hovered = inside(CT_X + 8f, rowY, CT_W - 16f, rowH)
            val over = controlMotion("sr-row:$i:${song.id}", hovered)
            glassTile(renderer, CT_X + 8f, rowY, CT_W - 16f, rowH,
                if (isCurrent) max(over, 0.35f) else over * 0.9f, if (isCurrent) 1f else 0f)

            val numX = CT_X + 26f
            val midY = rowY + rowH / 2f
            if (isCurrent) {
                drawPlayingBars(renderer, numX, midY, current.primary)
            } else {
                renderer.text(MusicTypeface.CAPTION, (startIndex + i + 1).toString(), numX, midY,
                    Material.withAlpha(current.onSurfaceVariant, .62f), UI.ALIGN_CENTER)
            }

            val coverSize = 40f
            val coverX = CT_X + 44f
            val coverY = rowY + (rowH - coverSize) / 2f
            val cover = CoverCache.get(song.cover(120), texRadius(120, coverSize, 3f), 120)
            if (cover != null) {
                renderer.imageRounded(cover, coverX, coverY, coverSize, coverSize, 3f, -1)
            } else {
                renderer.rounded(coverX, coverY, coverSize, coverSize, 3f, Material.withAlpha(current.primaryContainer, 0.45f))
                renderer.icon(I_MUSIC, coverX + coverSize / 2f, coverY + coverSize / 2f, 16f, current.onPrimaryContainer)
            }
            if (over > .05f && !isCurrent) {
                renderer.rounded(coverX, coverY, coverSize, coverSize, 3f, Material.withAlpha(0xff000000.toInt(), .42f * over))
                renderer.alphaPush(over)
                renderer.icon(I_PLAY, coverX + coverSize / 2f, coverY + coverSize / 2f, 17f, 0xFFFFFFFF.toInt())
                renderer.alphaPop()
            }

            val textX = coverX + coverSize + 12f
            val textW = CT_W - 266f
            renderer.text(ROW, renderer.truncate(ROW, song.name, textW),
                textX, rowY + 18f, if (isCurrent) current.primary else current.onSurface, UI.ALIGN_LEFT)
            val sub = if (song.album.isBlank()) song.artist else "${song.artist}  ·  ${song.album}"
            renderer.text(MusicTypeface.CAPTION, renderer.truncate(MusicTypeface.CAPTION, sub, textW),
                textX, rowY + 35f, current.onSurfaceVariant, UI.ALIGN_LEFT)

            val durX = CT_X + CT_W - 20f
            renderer.text(MusicTypeface.CAPTION, duration(song.durationMs), durX, midY,
                Material.withAlpha(current.onSurfaceVariant, .82f), UI.ALIGN_RIGHT)

            val addX = CT_X + CT_W - 68f
            val heartX = CT_X + CT_W - 98f
            val queueX = CT_X + CT_W - 128f
            val liked = manager.favoriteSelected(song)

            renderer.icon(I_QUEUE, queueX, midY, 16f, Material.withAlpha(current.onSurfaceVariant, .45f + .55f * over))
            renderer.icon(if (liked) I_FAVORITE else I_FAVORITE_BORDER, heartX, midY, 16f,
                if (liked) current.primary else Material.withAlpha(current.onSurfaceVariant, .45f + .55f * over))
            renderer.icon(I_ADD, addX, midY, 16f, Material.withAlpha(current.onSurfaceVariant, .45f + .55f * over))

            hit(CT_X + 8f, rowY, queueX - 14f - (CT_X + 8f), rowH) {
                manager.library.rememberSearch(searchText)
                manager.play(song, allSongs)
                lyricPanel.reset()
            }
            hit(queueX - 13f, rowY + 10f, 26f, rowH - 20f) {
                manager.queueNext(song)
                notice("已加入下一首")
            }
            hit(heartX - 13f, rowY + 10f, 26f, rowH - 20f) {
                manager.toggleFavorite(song)
                notice("收藏已更新")
            }
            hit(addX - 13f, rowY + 10f, 26f, rowH - 20f) {
                addSongToLocalPlaylist(song)
            }
        }
        return y + songs.size * rowPitch
    }

    private fun drawSearchResultCards(renderer: UI, current: Scheme, songs: List<Song>, allSongs: List<Song>, startY: Float): Float {
        val gap = 10f
        val cols = 2
        val cardW = (CT_W - 16f - gap) / cols
        val cardH = 64f
        val playing = manager.current
        for (i in songs.indices) {
            val song = songs[i]
            val col = i % cols
            val row = i / cols
            val cx = CT_X + 8f + col * (cardW + gap)
            val cy = startY + row * (cardH + gap)
            if (cy + cardH < CT_Y - 8f || cy > CT_Y + CT_H + 8f) continue
            val isCurrent = playing != null && playing.sameTrack(song) && manager.isPlaying()
            val over = controlMotion("sr-card:$i:${song.id}", inside(cx, cy, cardW, cardH))
            glassTile(renderer, cx, cy, cardW, cardH, over, if (isCurrent) 1f else 0f)

            val coverSize = 48f
            val coverX = cx + 8f
            val coverY = cy + 8f
            val cover = CoverCache.get(song.cover(120), texRadius(120, coverSize, 3f), 120)
            if (cover != null) {
                renderer.imageRounded(cover, coverX, coverY, coverSize, coverSize, 3f, -1)
            } else {
                renderer.rounded(coverX, coverY, coverSize, coverSize, 3f, Material.withAlpha(current.primaryContainer, 0.45f))
                renderer.icon(I_MUSIC, coverX + coverSize / 2f, coverY + coverSize / 2f, 18f, current.onPrimaryContainer)
            }
            if (over > .05f || isCurrent) {
                renderer.rounded(coverX, coverY, coverSize, coverSize, 3f,
                    Material.withAlpha(0xff000000.toInt(), if (isCurrent) .42f else .38f * over))
                if (isCurrent) {
                    drawPlayingBars(renderer, coverX + coverSize / 2f, coverY + coverSize / 2f, current.primary)
                } else {
                    renderer.alphaPush(over)
                    renderer.icon(I_PLAY, coverX + coverSize / 2f, coverY + coverSize / 2f, 20f, 0xFFFFFFFF.toInt())
                    renderer.alphaPop()
                }
            }

            val tx = coverX + coverSize + 10f
            val maxW = cardW - (coverSize + 72f)
            renderer.text(CARD_TITLE, renderer.truncate(CARD_TITLE, song.name, maxW),
                tx, cy + 20f, if (isCurrent) current.primary else current.onSurface, UI.ALIGN_LEFT)
            renderer.text(MusicTypeface.CAPTION, renderer.truncate(MusicTypeface.CAPTION, song.artist, maxW),
                tx, cy + 37f, current.onSurfaceVariant, UI.ALIGN_LEFT)
            renderer.text(MusicTypeface.MICRO, duration(song.durationMs),
                tx, cy + 51f, Material.withAlpha(current.onSurfaceVariant, .68f), UI.ALIGN_LEFT)

            val heartX = cx + cardW - 20f
            val queueX = cx + cardW - 44f
            val liked = manager.favoriteSelected(song)
            if (over > .1f) {
                renderer.icon(I_QUEUE, queueX, cy + cardH / 2f, 15f, current.onSurfaceVariant)
                hit(queueX - 11f, cy + 16f, 22f, 32f) {
                    manager.queueNext(song)
                    notice("已加入下一首")
                }
            }
            renderer.icon(if (liked) I_FAVORITE else I_FAVORITE_BORDER, heartX, cy + cardH / 2f, 16f,
                if (liked) current.primary else Material.withAlpha(current.onSurfaceVariant, .40f + .60f * over))
            hit(heartX - 12f, cy + 16f, 24f, 32f) {
                manager.toggleFavorite(song)
                notice("收藏已更新")
            }
            hit(cx, cy, cardW - if (over > .1f) 56f else 32f, cardH) {
                manager.library.rememberSearch(searchText)
                manager.play(song, allSongs)
                lyricPanel.reset()
            }
        }
        val rows = (songs.size + cols - 1) / cols
        return startY + rows * (cardH + gap)
    }

    private fun addSongToLocalPlaylist(song: Song) {
        val names = manager.library.playlistNames()
        val target = activeLocalPlaylist?.takeIf { it in names } ?: names.firstOrNull() ?: manager.library.createPlaylist()
        activeLocalPlaylist = target
        val wasAdded = manager.library.isInPlaylist(target, song)
        manager.library.togglePlaylistSong(target, song)
        manager.refreshLocalPlaylist()
        notice((if (wasAdded) "已移出 " else "已加入 ") + target)
    }

    private fun drawSearchPage(renderer: UI, current: Scheme, startY: Float): Float {
        var y = startY
        val query = manager.searchQuery
        if (searchText.isBlank()) {
            val tags = when (manager.provider) {
                MusicProvider.BILIBILI -> HOT_TAGS_BILIBILI
                MusicProvider.KUGOU -> HOT_TAGS_KUGOU
                else -> HOT_TAGS_NETEASE
            }
            y = section(renderer, current, "热门搜索", y)
            y = drawHotTagsRow(renderer, current, tags, y)

            val history = manager.library.searchHistory()
            if (history.isNotEmpty()) {
                val secY = y
                y = section(renderer, current, "搜索历史", y)
                button(renderer, current, "清空", CT_X + CT_W - 68f, secY + 1f, 60f, 26f, false) {
                    manager.library.clearSearches()
                }
                val gap = 8f
                val cols = 2
                val cw = (CT_W - 16f - gap) / cols
                val ch = 34f
                for (i in history.indices) {
                    val term = history[i]
                    val col = i % cols
                    val row = i / cols
                    val hx = CT_X + 8f + col * (cw + gap)
                    val hy = y + row * (ch + gap)
                    if (hy + ch < CT_Y || hy > CT_Y + CT_H) continue
                    val over = controlMotion("history:$term", inside(hx, hy, cw, ch))
                    glassTile(renderer, hx, hy, cw, ch, over)
                    renderer.icon("\ue889", hx + 16f, hy + ch / 2f, 14f, current.onSurfaceVariant)
                    renderer.text(MusicTypeface.BODY, renderer.truncate(MusicTypeface.BODY, term, cw - 62f),
                        hx + 30f, hy + ch / 2f, current.onSurface, UI.ALIGN_LEFT)
                    hit(hx, hy, cw - 30f, ch) { triggerQuickSearch(term) }
                    renderer.icon(I_CLOSE, hx + cw - 16f, hy + ch / 2f, 13f,
                        Material.withAlpha(current.onSurfaceVariant, .45f + .55f * over))
                    hit(hx + cw - 28f, hy, 28f, ch) { manager.library.removeSearch(term) }
                }
                val rows = (history.size + cols - 1) / cols
                y += rows * (ch + gap) + 10f
            }

            val recent = manager.library.listeningHistory()
            if (recent.isNotEmpty()) {
                y = section(renderer, current, "最近播放", y)
                y = drawMiniSongGrid(renderer, current, recent, y, 6, "search-recent")
            }
            return y
        }

        val mode = manager.searchKind
        val isBili = manager.provider == MusicProvider.BILIBILI
        val barH = 34f
        val segX = CT_X + 8f
        val segW = 68f
        val segCount = if (isBili) 1 else 2
        val railW = segW * segCount + 6f
        renderer.rounded(segX, y, railW, barH, barH / 2f, Material.withAlpha(0xff000000.toInt(), .26f))
        renderer.outline(segX, y, railW, barH, barH / 2f, 1f, Material.withAlpha(current.onSurface, .09f))
        val targetTabX = segX + 3f + (if (!isBili && mode == MusicManager.SearchKind.PLAYLIST) segW else 0f)
        searchTabMotion.target(targetTabX)
        val thumbX = Material.clamp(searchTabMotion.value(), segX + 3f, segX + 3f + (segCount - 1) * segW)
        renderer.rounded(thumbX, y + 3f, segW, barH - 6f, (barH - 6f) / 2f, Material.withAlpha(current.primary, .28f))
        renderer.outline(thumbX, y + 3f, segW, barH - 6f, (barH - 6f) / 2f, 1f, Material.withAlpha(current.primary, .52f))

        if (isBili) {
            renderer.text(MusicTypeface.LABEL, "视频", segX + 3f + segW / 2f, y + barH / 2f, current.onSurface, UI.ALIGN_CENTER)
            hit(segX, y, railW, barH) {
                if (mode != MusicManager.SearchKind.SONG) {
                    manager.search(searchText, MusicManager.SearchKind.SONG); scroll.set(0f)
                }
            }
        } else {
            val tabLabels = arrayOf("单曲", "歌单")
            val tabKinds = arrayOf(MusicManager.SearchKind.SONG, MusicManager.SearchKind.PLAYLIST)
            for (i in 0..1) {
                val tx = segX + 3f + i * segW
                val active = mode == tabKinds[i]
                renderer.text(MusicTypeface.LABEL, tabLabels[i], tx + segW / 2f, y + barH / 2f,
                    if (active) current.onSurface else current.onSurfaceVariant, UI.ALIGN_CENTER)
                hit(tx, y, segW, barH) {
                    if (mode != tabKinds[i]) {
                        manager.search(searchText, tabKinds[i]); scroll.set(0f)
                    }
                }
            }
        }

        val pending = query != searchText.trim()
        val results = manager.searchResults
        val playlists = manager.playlistSearchResults
        val totalCount = if (mode == MusicManager.SearchKind.PLAYLIST) playlists.size else results.size
        if (!pending && !manager.searching() && manager.searchError() == null) {
            val countLabel = "$totalCount"
            val pillW = MusicTypeface.CAPTION.width(countLabel) + 18f
            val pillX = segX + railW + 10f
            renderer.rounded(pillX, y + 6f, pillW, 22f, 11f, Material.withAlpha(current.primary, .15f))
            renderer.text(MusicTypeface.CAPTION, countLabel, pillX + pillW / 2f, y + 17f, current.primary, UI.ALIGN_CENTER)
        }

        // Right toolbar: Play All + List/Card view switch (for song/video results)
        if (!pending && !manager.searching() && manager.searchError() == null && mode == MusicManager.SearchKind.SONG && results.isNotEmpty()) {
            val togW = 60f
            val togX = CT_X + CT_W - 8f - togW
            renderer.rounded(togX, y + 2f, togW, 30f, 3f, Material.withAlpha(0xff000000.toInt(), .24f))
            val activeBgX = if (searchGridMode) togX + 30f else togX + 2f
            renderer.rounded(activeBgX, y + 4f, 28f, 26f, 2.5f, Material.withAlpha(current.primary, .26f))
            // Geometric list icon (left half)
            val lx = togX + 10f
            val lCol = if (!searchGridMode) current.primary else current.onSurfaceVariant
            renderer.rounded(lx, y + 11f, 12f, 2f, 1f, lCol)
            renderer.rounded(lx, y + 16f, 12f, 2f, 1f, lCol)
            renderer.rounded(lx, y + 21f, 9f, 2f, 1f, lCol)
            // Geometric 2x2 grid icon (right half)
            val gx2 = togX + 39f
            val gCol = if (searchGridMode) current.primary else current.onSurfaceVariant
            renderer.rounded(gx2, y + 11f, 4.5f, 4.5f, 1f, gCol)
            renderer.rounded(gx2 + 6.5f, y + 11f, 4.5f, 4.5f, 1f, gCol)
            renderer.rounded(gx2, y + 17.5f, 4.5f, 4.5f, 1f, gCol)
            renderer.rounded(gx2 + 6.5f, y + 17.5f, 4.5f, 4.5f, 1f, gCol)
            hit(togX, y + 2f, 30f, 30f) { searchGridMode = false }
            hit(togX + 30f, y + 2f, 30f, 30f) { searchGridMode = true }

            button(renderer, current, "播放全部", togX - 88f, y + 2f, 80f, 30f, true) {
                manager.library.rememberSearch(searchText)
                manager.play(results.first(), results)
                lyricPanel.reset()
            }
        }

        y += barH + 12f

        if (pending || manager.searching()) {
            return drawSearchSkeleton(renderer, current, y)
        }
        val error = manager.searchError()
        if (error != null) {
            glassTile(renderer, CT_X + 8f, y, CT_W - 16f, 52f)
            renderer.text(MusicTypeface.BODY, renderer.truncate(MusicTypeface.BODY, error, CT_W - 120f),
                CT_X + 20f, y + 26f, current.error, UI.ALIGN_LEFT)
            button(renderer, current, "重试", CT_X + CT_W - 84f, y + 10f, 66f, 32f, false) { manager.search(searchText) }
            return y + 64f
        }
        if (mode == MusicManager.SearchKind.PLAYLIST) {
            if (playlists.isEmpty()) {
                glassTile(renderer, CT_X + 8f, y, CT_W - 16f, 64f)
                renderer.text(MusicTypeface.BODY, "无匹配歌单", CT_X + CT_W / 2f, y + 32f, current.onSurfaceVariant, UI.ALIGN_CENTER)
                return y + 76f
            }
            return grid(renderer, current, playlists, y, 4, true)
        }
        if (results.isEmpty()) {
            glassTile(renderer, CT_X + 8f, y, CT_W - 16f, 64f)
            renderer.text(MusicTypeface.BODY, "无匹配结果", CT_X + CT_W / 2f, y + 32f, current.onSurfaceVariant, UI.ALIGN_CENTER)
            return y + 76f
        }

        // Top Match Spotlight Card + remainder in List or 2-Column Glass Card Grid
        y = drawTopMatchCard(renderer, current, results.first(), results, y)
        if (results.size <= 1) return y
        val rest = results.subList(1, results.size)
        return if (searchGridMode) {
            drawSearchResultCards(renderer, current, rest, results, y)
        } else {
            drawSearchResultRows(renderer, current, rest, results, 1, y)
        }
    }

    private fun drawMine(renderer: UI, current: Scheme, startY: Float): Float {
        var y = startY
        val profile = manager.profile
        val library = manager.library
        val queue = manager.queueView()
        if (manager.provider == MusicProvider.KUGOU) {
            y = section(renderer, current, "酷狗账号", y)
            button(renderer, current, "标准版扫码", CT_X + 8f, y, 132f, 36f, false) { openKugouQr(false) }
            button(renderer, current, "概念版扫码", CT_X + 150f, y, 132f, 36f, true) { openKugouQr(true) }
            val tag = if (profile == null) "未登录" else if (KugouClient.conceptSession) "概念版" else "标准版"
            renderer.text(MusicTypeface.CAPTION, tag, CT_X + 296f, y + 18f, current.onSurfaceVariant, UI.ALIGN_LEFT)
            y += 48f
        }
        y = section(renderer, current, "播放队列", y)
        val queueButtonY = y
        button(renderer, current, (if (queueExpanded) "收起队列  " else "展开队列  ") + queue.songs.size,
            CT_X + 8.0F, queueButtonY, 180.0F, 36.0F, false) { queueExpanded = !queueExpanded }
        y += 46.0F
        if (queueExpanded) {
            y = drawQueue(renderer, current, queue, y)
        }
        y = section(renderer, current, "本地音乐库", y)
        val topY = y
        button(renderer, current, "最近播放  ${library.listeningHistory().size}", CT_X + 8.0F, topY, 150.0F, 36.0F, false) {
            manager.openLocalPlaylist("最近播放", library.listeningHistory()); playlistOpen = true; scroll.set(0.0F)
        }
        button(renderer, current, "本地收藏  ${library.favoriteSongs().size}", CT_X + 168.0F, topY, 150.0F, 36.0F, false) {
            manager.openLocalPlaylist("本地收藏", library.favoriteSongs()); playlistOpen = true; scroll.set(0.0F)
        }
        button(renderer, current, "新建歌单", CT_X + 328.0F, topY, 132.0F, 36.0F, false) {
            val name = library.createPlaylist(); activeLocalPlaylist = name
            manager.openLocalPlaylist(name, library.playlistSongs(name)); playlistOpen = true; scroll.set(0.0F)
        }
        y += 46.0F
        for (name in library.playlistNames()) {
            val rowY = y
            glassTile(renderer, CT_X + 8.0F, rowY + 1.0F, CT_W - 16.0F, 34.0F,
                controlMotion("local-playlist:$name", inside(CT_X + 8.0F, rowY, CT_W - 16.0F, 36.0F)),
                if (activeLocalPlaylist == name) 1f else 0f)
            renderer.text(MusicTypeface.BODY, "$name  ·  ${library.playlistSongs(name).size} 首", CT_X + 16.0F, rowY + 18.0F, current.onSurface, UI.ALIGN_LEFT)
            hit(CT_X + 8.0F, rowY, CT_W - 76.0F, 36.0F) {
                activeLocalPlaylist = name; manager.openLocalPlaylist(name, library.playlistSongs(name)); playlistOpen = true; scroll.set(0.0F)
            }
            if (pendingDeletePlaylist == name) {
                renderer.text(MusicTypeface.CAPTION, "确认删除", CT_X + CT_W - 22.0F, rowY + 18.0F, current.error, UI.ALIGN_RIGHT)
            } else {
                renderer.icon(I_CLOSE, CT_X + CT_W - 28.0F, rowY + 18.0F, 16.0F, current.onSurfaceVariant)
            }
            hit(CT_X + CT_W - 86.0F, rowY, 76.0F, 36.0F) {
                if (pendingDeletePlaylist == name) {
                    library.deletePlaylist(name); if (activeLocalPlaylist == name) activeLocalPlaylist = null
                    pendingDeletePlaylist = null
                } else pendingDeletePlaylist = name
            }
            y += 38.0F
        }
        library.error?.let {
            renderer.text(MusicTypeface.CAPTION, renderer.truncate(MusicTypeface.CAPTION, it, CT_W - 16.0F), CT_X + 8.0F, y + 12.0F, current.error, UI.ALIGN_LEFT)
            y += 26.0F
        }
        y += 12.0F
        if (manager.provider == MusicProvider.BILIBILI) {
            val favs = library.favoriteSongs()
            if (favs.isNotEmpty()) {
                y = section(renderer, current, "本地收藏", y)
                y = drawMiniSongGrid(renderer, current, favs, y, 6, "mine-bili-fav")
            }
            return y
        }
        if (profile == null) {
            val cardH = 92.0F
            glassTile(renderer, CT_X + 8.0F, y, CT_W - 16.0F, cardH)
            renderer.text(MusicTypeface.HEADLINE_LARGE, "登录${manager.provider.label}", CT_X + 24.0F, y + 28.0F, current.onSurface, UI.ALIGN_LEFT)
            button(renderer, current, if (manager.provider == MusicProvider.KUGOU) "标准版扫码" else "扫码登录", CT_X + 24.0F, y + 48.0F, 132.0F, 32.0F, true) {
                if (manager.provider == MusicProvider.KUGOU) openKugouQr(false)
                else { manager.cancelQrLogin(); qrOpen = true; manager.startQrLogin(false) }
            }
            if (manager.provider == MusicProvider.KUGOU) {
                button(renderer, current, "概念版扫码", CT_X + 168.0F, y + 48.0F, 132.0F, 32.0F, false) {
                    openKugouQr(true)
                }
            }
            y += cardH + 12.0F
            if (manager.myPlaylists.isNotEmpty()) {
                y = section(renderer, current, "我的歌单", y)
                y = grid(renderer, current, manager.myPlaylists, y, 4, true)
            }
            return y
        }

        glassTile(renderer, CT_X + 8.0F, y, CT_W - 16.0F, 92.0F)
        val avatar = CoverCache.get(profile.avatar(160), texRadius(160, 56.0F, 28.0F), 160)
        if (avatar != null) {
            renderer.imageRounded(avatar, CT_X + 24.0F, y + 18.0F, 56.0F, 56.0F, 28.0F, -1)
        } else {
            renderer.circle(CT_X + 52.0F, y + 46.0F, 28.0F, Material.withAlpha(current.primaryContainer, 0.8F))
            renderer.icon(I_PERSON, CT_X + 52.0F, y + 46.0F, 22.0F, current.onPrimaryContainer)
        }
        renderer.text(MusicTypeface.HEADLINE_LARGE, renderer.truncate(MusicTypeface.HEADLINE_LARGE, profile.nickname, 320.0F), CT_X + 96.0F, y + 36.0F, current.onSurface, UI.ALIGN_LEFT)
        renderer.text(
            MusicTypeface.BODY, if (manager.provider == MusicProvider.KUGOU) (if (KugouClient.conceptSession) "酷狗概念版" else "酷狗标准版") else if (profile.vipType > 0) "VIP" else manager.provider.label, CT_X + 96.0F, y + 60.0F,
            if (profile.vipType > 0) Material.withAlpha(0xFFF5C542.toInt(), 1.0F) else current.onSurfaceVariant,
            UI.ALIGN_LEFT,
        )
        button(renderer, current, "退出登录", CT_X + CT_W - 130.0F, y + 28.0F, 106.0F, 36.0F, false) {
            manager.logout()
        }
        y += 104.0F
        if (manager.provider == MusicProvider.KUGOU) {
            return y
        }
        y = section(renderer, current, "网易云歌单", y)
        manager.cloudFavoriteError?.let {
            renderer.text(MusicTypeface.CAPTION, renderer.truncate(MusicTypeface.CAPTION, it, CT_W - 140.0F), CT_X + 8.0F, y + 16.0F, current.error, UI.ALIGN_LEFT)
            button(renderer, current, "重试加载", CT_X + CT_W - 112.0F, y, 96.0F, 32.0F, false) { manager.loadMyPlaylists() }
            y += 40.0F
        }
        val mine = manager.myPlaylists
        if (mine.isEmpty()) {
            renderer.text(
                MusicTypeface.BODY, if (manager.myPlaylistsLoading()) "正在加载…" else "暂无歌单",
                CT_X + 8.0F, y + 12.0F, current.onSurfaceVariant, UI.ALIGN_LEFT,
            )
            return y + 40.0F
        }
        return grid(renderer, current, mine, y, 4, true)
    }

    private fun drawQueue(renderer: UI, current: Scheme, view: MusicManager.QueueView, startY: Float): Float {
        if (view.songs.isEmpty()) {
            renderer.text(MusicTypeface.BODY, "队列为空", CT_X + 8f, startY + 18f, current.onSurfaceVariant, UI.ALIGN_LEFT)
            return startY + 42f
        }
        for (i in view.songs.indices) {
            val y = startY + i * 42f
            if (y + 42f < CT_Y || y > CT_Y + CT_H) continue
            val active = i == view.cursor
            if (active || inside(CT_X + 8f, y, CT_W - 16f, 38f))
                glassTile(renderer, CT_X + 8f, y, CT_W - 16f, 38f, if (active) 0f else 1f, if (active) 1f else 0f)
            val drag = queueDrag
            if (drag != null && drag.revision == view.revision && queueDragTarget == i)
                renderer.rect(CT_X + 8f, y, CT_W - 16f, 2f, current.primary)
            renderer.icon("\ue25d", CT_X + 22f, y + 19f, 16f, current.onSurfaceVariant)
            val clipTop = max(y + 3f, CT_Y)
            val clipBottom = min(y + 35f, CT_Y + CT_H)
            if (clipBottom > clipTop) hits.add(QueueDragHit(CT_X + 8f, clipTop, 28f,
                clipBottom - clipTop, i, view.revision, view.songs.size, startY))
            val song = view.songs[i]
            val label = "${i + 1}. ${song.name}  ·  ${song.artist}"
            renderer.text(MusicTypeface.BODY, renderer.truncate(MusicTypeface.BODY, label, CT_W - 190f),
                CT_X + 43f, y + 19f, if (active) current.primary else current.onSurface, UI.ALIGN_LEFT)
            hit(CT_X + 38f, y, CT_W - 174f, 38f) {
                if (manager.queuePlay(i, view.revision)) lyricPanel.reset() else notice("队列已变化，请重试")
            }
            val up = CT_X + CT_W - 108f
            val down = CT_X + CT_W - 72f
            val remove = CT_X + CT_W - 36f
            renderer.icon("\ue5d8", up, y + 19f, 18f, if (i > 0) current.onSurfaceVariant else Material.withAlpha(current.onSurfaceVariant, .3f))
            renderer.icon("\ue5db", down, y + 19f, 18f, if (i + 1 < view.songs.size) current.onSurfaceVariant else Material.withAlpha(current.onSurfaceVariant, .3f))
            renderer.icon(I_CLOSE, remove, y + 19f, 17f, if (active) Material.withAlpha(current.onSurfaceVariant, .3f) else current.onSurfaceVariant)
            hit(up - 16f, y + 3f, 32f, 32f) { if (i > 0 && !manager.queueMove(i, -1, view.revision)) notice("队列已变化，请重试") }
            hit(down - 16f, y + 3f, 32f, 32f) { if (i + 1 < view.songs.size && !manager.queueMove(i, 1, view.revision)) notice("队列已变化，请重试") }
            hit(remove - 16f, y + 3f, 32f, 32f) { if (!active && !manager.queueRemove(i, view.revision)) notice("队列已变化，请重试") }
        }
        return startY + view.songs.size * 42f
    }

    private fun setQueueDrawer(value: Boolean) {
        queueDrawerOpen = value
        if (value) { queueDrawerPage = 0; focusSearch(false) }
        queueDrawerMotion.to(if (value) 1f else 0f, 200f, Ease.STANDARD)
    }

    /**
     * The queue is a glass sheet that slides over the Now Playing stage (the stage "flips" into the
     * queue), paged by [MusicPanelLayout.QUEUE_PAGE]. Clicking outside the sheet dismisses it; drag
     * sorting remains available in My Music.
     */
    private fun drawQueueSheet(renderer: UI, current: Scheme) {
        val alpha = queueDrawerMotion.value().coerceIn(0f, 1f)
        if (alpha <= 0.001f) return
        val view = manager.queueView()
        val per = MusicPanelLayout.QUEUE_PAGE
        val pageCount = max(1, (view.songs.size + per - 1) / per)
        queueDrawerPage = queueDrawerPage.coerceIn(0, pageCount - 1)
        val enabled = queueDrawerOpen && alpha > .90f
        // Block all underlying controls while either opening or closing; outside click closes.
        hit(0f, 0f, W, H) { if (enabled) setQueueDrawer(false) }
        renderer.alphaPush(alpha)
        renderer.rect(0f, 0f, W, H, Material.withAlpha(0xff000000.toInt(), .20f))
        val x = STAGE_X
        val y = STAGE_Y + (1f - alpha) * 24f
        val w = STAGE_W
        val h = STAGE_H
        hit(x, y, w, h) { }
        glassPane(renderer, x, y, w, h, .50f)
        renderer.icon(I_QUEUE, x + 26f, y + 28f, 18f, current.primary)
        renderer.text(MusicTypeface.HEADLINE, "播放队列", x + 42f, y + 28f, current.onSurface, UI.ALIGN_LEFT)
        renderer.text(MusicTypeface.CAPTION, "${view.songs.size} 首", x + 42f + MusicTypeface.HEADLINE.width("播放队列") + 8f,
            y + 29f, current.onSurfaceVariant, UI.ALIGN_LEFT)
        transportButton(renderer, current, I_CLOSE, x + w - 30f, y + 28f, 32f) { if (enabled) setQueueDrawer(false) }
        renderer.rect(x + 18f, y + 50f, w - 36f, 1f, Material.withAlpha(current.onSurface, .08f))
        if (view.songs.isEmpty()) {
            renderer.text(MusicTypeface.BODY, "队列为空", x + w / 2f, y + h / 2f, current.onSurfaceVariant, UI.ALIGN_CENTER)
        }
        val from = queueDrawerPage * per
        val endExclusive = min(view.songs.size, from + per)
        for (i in from until endExclusive) {
            val top = y + 72f + (i - from) * 44f
            val active = i == view.cursor
            val hovered = inside(x + 10f, top, w - 20f, 40f)
            if (active || hovered) glassTile(renderer, x + 10f, top, w - 20f, 40f,
                if (hovered) 1f else 0f, if (active) 1f else 0f)
            val song = view.songs[i]
            renderer.text(MusicTypeface.CAPTION, (i + 1).toString(), x + 30f, top + 20f,
                if (active) current.primary else Material.withAlpha(current.onSurfaceVariant, .7f), UI.ALIGN_CENTER)
            renderer.text(MusicTypeface.LABEL, renderer.truncate(MusicTypeface.LABEL, song.name, w - 160f),
                x + 46f, top + 13f, if (active) current.primary else current.onSurface, UI.ALIGN_LEFT)
            renderer.text(MusicTypeface.CAPTION, renderer.truncate(MusicTypeface.CAPTION, song.artist, w - 160f),
                x + 46f, top + 29f, current.onSurfaceVariant, UI.ALIGN_LEFT)
            val upX = x + w - 86f
            val downX = x + w - 58f
            val removeX = x + w - 30f
            renderer.icon("\ue5d8", upX, top + 20f, 16f, if (i > 0) current.onSurfaceVariant else Material.withAlpha(current.onSurfaceVariant, .3f))
            renderer.icon("\ue5db", downX, top + 20f, 16f, if (i + 1 < view.songs.size) current.onSurfaceVariant else Material.withAlpha(current.onSurfaceVariant, .3f))
            renderer.icon(I_CLOSE, removeX, top + 20f, 16f,
                if (active) Material.withAlpha(current.onSurfaceVariant, .3f) else current.onSurfaceVariant)
            if (enabled) {
                hit(x + 10f, top, w - 112f, 40f) { if (manager.queuePlay(i, view.revision)) lyricPanel.reset() else notice("队列已变化") }
                hit(upX - 14f, top + 4f, 28f, 32f) { if (i > 0 && !manager.queueMove(i, -1, view.revision)) notice("队列已变化") }
                hit(downX - 14f, top + 4f, 28f, 32f) { if (i + 1 < view.songs.size && !manager.queueMove(i, 1, view.revision)) notice("队列已变化") }
                hit(removeX - 14f, top + 4f, 28f, 32f) { if (!active && !manager.queueRemove(i, view.revision)) notice("队列已变化") }
            }
        }
        val footY = y + h - 26f
        renderer.text(MusicTypeface.CAPTION, "${queueDrawerPage + 1} / $pageCount", x + w / 2f, footY, current.onSurfaceVariant, UI.ALIGN_CENTER)
        transportButton(renderer, current, "\ue5cb", x + 30f, footY, 32f) { if (enabled) queueDrawerPage = max(0, queueDrawerPage - 1) }
        transportButton(renderer, current, "\ue5cc", x + w - 30f, footY, 32f) { if (enabled) queueDrawerPage = min(pageCount - 1, queueDrawerPage + 1) }
        renderer.alphaPop()
    }

    private fun drawSettings(renderer: UI, current: Scheme, startY: Float): Float {
        var y = startY
        y = switchRow(renderer, current, "音乐 Island", "", y, ModuleMusic.islandPillActive()) {
            ModuleMusic.setIslandVisible(it)
        }
        y = settingRowHeader(renderer, current, "平台", y)
        y = chipRow(renderer, current, "当前平台", arrayOf("网易云", "酷狗", "B站"),
            arrayOf("NETEASE", "KUGOU", "BILIBILI"), arrayOf(manager.provider.name), y) { value ->
            switchProvider(MusicProvider.valueOf(value))
        }
        if (manager.provider == MusicProvider.KUGOU) {
            y = settingRowHeader(renderer, current, "酷狗版本", y)
            button(renderer, current, "标准版扫码", CT_X + 8f, y + 4f, 132f, 36f, false) { openKugouQr(false) }
            button(renderer, current, "概念版扫码", CT_X + 150f, y + 4f, 132f, 36f, true) { openKugouQr(true) }
            renderer.text(MusicTypeface.CAPTION,
                if (manager.profile == null) "未登录" else if (KugouClient.conceptSession) "概念版" else "标准版",
                CT_X + 296f, y + 22f, current.onSurfaceVariant, UI.ALIGN_LEFT)
            y += 48f
        }
        y = settingRowHeader(renderer, current, "本地解密", y)
        button(renderer, current, if (manager.kggImporting) "解密中…" else "扫描解密", CT_X + 8f, y + 4f, 140f, 36f, false) {
            manager.importKggFiles()
        }
        button(renderer, current, "已解密歌曲", CT_X + 158f, y + 4f, 140f, 36f, false) {
            manager.openLocalPlaylist("本地解密音频", manager.importedSongs())
            page = Page.MINE
            playlistOpen = true; lyricOpen = false; qrOpen = false; scroll.set(0f)
        }
        y += 48f
        if (manager.kggImportStatus.isNotBlank()) {
            renderer.text(MusicTypeface.CAPTION, renderer.truncate(MusicTypeface.CAPTION, manager.kggImportStatus, CT_W - 24f),
                CT_X + 8f, y + 10f, current.onSurfaceVariant, UI.ALIGN_LEFT)
            y += 24f
        }
        y = settingRowHeader(renderer, current, "播放", y)
        button(renderer, current, "重试播放", CT_X + 8f, y + 4f, 132f, 36f, false) {
            manager.retryPlayback(); notice("已重试")
        }
        button(renderer, current, "清缓存重试", CT_X + 150f, y + 4f, 132f, 36f, false) {
            manager.retryPlayback(true); notice("已清缓存")
        }
        y += 48f
        y = sliderRow(renderer, current, "音量", (manager.volume() * 100.0F).roundToInt().toString() + "%", y, manager.volume(), 0.0F, 1.0F) {
            manager.setVolume(it)
        }
        y = chipRow(
            renderer, current, "音质", arrayOf("标准", "较高", "极高", "无损"),
            arrayOf("standard", "higher", "exhigh", "lossless"), arrayOf(manager.streamLevel()), y,
        ) { manager.setStreamLevel(it) }
        y = settingRowHeader(renderer, current, "音效", y)
        y = switchRow(renderer, current, "ViPER", "", y, manager.viperSettings().enabled) {
            manager.setViperSettings(manager.viperSettings().copy(enabled = it))
        }
        button(renderer, current, if (viperExpanded) "收起 ViPER" else "展开 ViPER",
            CT_X + 12f, y + 4f, 140f, 36f, false) { viperExpanded = !viperExpanded }
        renderer.text(MusicTypeface.CAPTION,
            renderer.truncate(MusicTypeface.CAPTION, manager.viperStatus(), CT_W - 180f),
            CT_X + 164f, y + 22f, current.onSurfaceVariant, UI.ALIGN_LEFT)
        y += 48f
        if (viperExpanded) y = drawViperSettings(renderer, current, y)
        y = settingRowHeader(renderer, current, "基础音调", y)
        y = switchRow(renderer, current, "三段音调", "", y, manager.toneSettings().enabled) {
            manager.setToneSettings(manager.toneSettings().copy(enabled = it))
        }
        val tone = manager.toneSettings()
        val tonePreset = if (!tone.enabled) "" else when {
            tone.low == 0f && tone.mid == 0f && tone.high == 0f -> "FLAT"
            tone.low == 5f && tone.mid == 0f && tone.high == 0f -> "BASS"
            tone.low == -2f && tone.mid == 3f && tone.high == 1f -> "VOICE"
            tone.low == 0f && tone.mid == 0f && tone.high == 4f -> "BRIGHT"
            else -> ""
        }
        y = chipRow(renderer, current, "预设", arrayOf("平坦", "低音", "人声", "明亮"),
            arrayOf("FLAT", "BASS", "VOICE", "BRIGHT"), arrayOf(tonePreset), y) { preset ->
            val old = manager.toneSettings()
            val next = when (preset) {
                "BASS" -> old.copy(enabled = true, low = 5f, mid = 0f, high = 0f)
                "VOICE" -> old.copy(enabled = true, low = -2f, mid = 3f, high = 1f)
                "BRIGHT" -> old.copy(enabled = true, low = 0f, mid = 0f, high = 4f)
                else -> old.copy(enabled = true, low = 0f, mid = 0f, high = 0f)
            }
            manager.setToneSettings(next)
        }
        y = sliderRow(renderer, current, "低频", String.format("%+.1f dB", tone.low), y, (tone.low + 9f) / 18f, 0f, 1f) {
            manager.setToneSettings(manager.toneSettings().copy(low = it * 18f - 9f))
        }
        y = sliderRow(renderer, current, "中频", String.format("%+.1f dB", tone.mid), y, (tone.mid + 9f) / 18f, 0f, 1f) {
            manager.setToneSettings(manager.toneSettings().copy(mid = it * 18f - 9f))
        }
        y = sliderRow(renderer, current, "高频", String.format("%+.1f dB", tone.high), y, (tone.high + 9f) / 18f, 0f, 1f) {
            manager.setToneSettings(manager.toneSettings().copy(high = it * 18f - 9f))
        }
        y = settingRowHeader(renderer, current, "外观与歌词", y)
        y = switchRow(renderer, current, "封面取色", "", y, manager.coverTint()) { manager.setCoverTint(it) }
        val wScale = ModuleMusic.worldLyricScale()
        y = switchRow(renderer, current, "世界歌词", "", y, ModuleMusic.worldLyricEnabled()) {
            ModuleMusic.setWorldLyricEnabled(it)
        }
        y = chipRow(
            renderer, current, "世界歌词样式",
            arrayOf("Scatter", "Cadenza", "Diorama", "Partita", "Pendolo"),
            arrayOf("SCATTER", "CADENZA", "DIORAMA", "PARTITA", "PENDOLO"),
            arrayOf(ModuleMusic.worldLyricPreset().name), y,
        ) { value ->
            ModuleMusic.setWorldLyricPreset(ModuleMusic.WorldPreset.valueOf(value))
        }
        y = switchRow(renderer, current, "屏幕 2D 歌词", "", y, ModuleMusic.screenLyricEnabled()) {
            ModuleMusic.setScreenLyricEnabled(it)
        }
        y = chipRow(
            renderer, current, "2D 歌词样式",
            arrayOf("Cascade", "Dual", "Karaoke", "Editorial", "Sonnet 商籁"),
            arrayOf("CASCADE", "DUAL", "KARAOKE", "EDITORIAL", "SONNET"),
            arrayOf(ModuleMusic.screenLyricPreset().name), y,
        ) { value ->
            ModuleMusic.setScreenLyricPreset(ModuleMusic.ScreenPreset.valueOf(value))
        }
        y = sliderRow(renderer, current, "世界歌词大小", String.format("%.2fx", wScale), y,
            ((wScale - 0.15F) / 15.85F).coerceIn(0.0F, 1.0F), 0.0F, 1.0F) {
            ModuleMusic.setWorldLyricScale(0.15F + it * 15.85F)
        }
        val gScale = manager.lyricScale()
        y = sliderRow(renderer, current, "全局歌词字号", String.format("%.0f%%", gScale * 100.0F), y,
            ((gScale - 0.25F) / 4.75F).coerceIn(0.0F, 1.0F), 0.0F, 1.0F) {
            manager.setLyricScale(0.25F + it * 4.75F)
        }
        y = switchRow(renderer, current, "歌词动效", "", y, manager.lyricAnimation()) { manager.setLyricAnimation(it) }
        y = switchRow(renderer, current, "B站双语对照字幕", "外语主字幕自动附带中文字幕翻译", y, ModuleMusic.biliDualSubtitle()) {
            ModuleMusic.setBiliDualSubtitle(it)
        }
        val settingsLiveTracks = manager.availableBiliSubtitles()
        if (settingsLiveTracks.isNotEmpty() && manager.current?.provider == MusicProvider.BILIBILI) {
            val labels = settingsLiveTracks.map { it.shortLabel() } + "关闭字幕"
            val codes = settingsLiveTracks.map { it.lan } + "off"
            val activeSel = if (ModuleMusic.biliSubtitleLangEnum() == ModuleMusic.BiliSubtitleLang.OFF) "off" else manager.activeBiliSubtitleLan()
            y = chipRow(
                renderer, current, "当前视频可用字幕（动态检测）",
                labels.toTypedArray(),
                codes.toTypedArray(),
                arrayOf(activeSel),
                y,
            ) { lan ->
                if (lan == "off") {
                    ModuleMusic.setBiliSubtitleLang("off")
                    notice("B站字幕：已关闭")
                } else {
                    if (ModuleMusic.biliSubtitleLangEnum() == ModuleMusic.BiliSubtitleLang.OFF) {
                        ModuleMusic.setBiliSubtitleLang("auto")
                    }
                    manager.selectBiliSubtitleTrack(lan)
                    val doc = settingsLiveTracks.firstOrNull { it.lan == lan }?.shortLabel() ?: lan
                    notice("已切换字幕轨道：$doc")
                }
            }
        }
        if (manager.provider != MusicProvider.BILIBILI) {
            y = settingRowHeader(renderer, current, "账号", y)
            val logged = manager.profile != null
            button(renderer, current, if (logged) "退出登录" else "扫码登录", CT_X + 8.0F, y + 6.0F, 132.0F, 38.0F, !logged) {
                if (manager.profile != null) {
                    manager.logout()
                } else if (manager.provider == MusicProvider.KUGOU) {
                    page = Page.MINE; scroll.set(0f); qrOpen = false
                } else {
                    qrOpen = true
                    manager.cancelQrLogin()
                    manager.startQrLogin()
                }
            }
            renderer.text(
                MusicTypeface.BODY,
                if (logged) manager.profile!!.nickname else "未登录",
                CT_X + 156.0F, y + 25.0F, current.onSurfaceVariant, UI.ALIGN_LEFT,
            )
            y += 56.0F
        }
        return y + 12.0F
    }

    private fun drawViperSettings(renderer: UI, current: Scheme, startY: Float): Float {
        var y = startY
        val v = manager.viperSettings()
        y = switchRow(renderer, current, "ViPER Bass", "低频增强", y, v.bass) {
            manager.setViperSettings(manager.viperSettings().copy(bass = it))
        }
        y = chipRow(renderer, current, "低频模式", arrayOf("自然", "纯净", "超低音"),
            arrayOf("0", "1", "2"), arrayOf(v.bassMode.toString()), y) {
            manager.setViperSettings(manager.viperSettings().copy(bassMode = it.toInt()))
        }
        y = sliderRow(renderer, current, "低频频率", "${v.bassFrequency} Hz", y,
            (v.bassFrequency - 15f) / 135f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(bassFrequency = (15f + it * 135f).roundToInt()))
        }
        y = sliderRow(renderer, current, "低频增益", String.format("%.1f", v.bassGain), y,
            (v.bassGain - 0.5f) / 9.5f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(bassGain = 0.5f + it * 9.5f))
        }
        y = switchRow(renderer, current, "ViPER Clarity", "清晰度增强", y, v.clarity) {
            manager.setViperSettings(manager.viperSettings().copy(clarity = it))
        }
        y = chipRow(renderer, current, "清晰度模式", arrayOf("自然", "Ozone", "XHiFi"),
            arrayOf("0", "1", "2"), arrayOf(v.clarityMode.toString()), y) {
            manager.setViperSettings(manager.viperSettings().copy(clarityMode = it.toInt()))
        }
        y = sliderRow(renderer, current, "清晰度增益", String.format("%.1f", v.clarityGain), y,
            v.clarityGain / 4.5f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(clarityGain = it * 4.5f))
        }
        y = switchRow(renderer, current, "ViPER 十段均衡器", "低于 44.1 kHz 自动旁路", y, v.eq) {
            manager.setViperSettings(manager.viperSettings().copy(eq = it))
        }
        y = chipRow(renderer, current, "均衡器预设", arrayOf("平坦", "低音", "人声", "明亮"),
            arrayOf("FLAT", "BASS", "VOICE", "BRIGHT"), emptyArray(), y) { preset ->
            val bands = when (preset) {
                "BASS" -> listOf(5f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f)
                "VOICE" -> listOf(-2f, -1f, 0f, 1f, 2f, 3f, 3f, 2f, 0f, 0f)
                "BRIGHT" -> listOf(0f, 0f, 0f, 0f, 0f, 1f, 2f, 3f, 4f, 4f)
                else -> List(10) { 0f }
            }
            manager.setViperSettings(manager.viperSettings().copy(eq = true, bands = bands))
        }
        val frequencies = arrayOf("31 Hz", "62 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")
        for (i in frequencies.indices) {
            val db = v.bands[i]
            y = sliderRow(renderer, current, frequencies[i], String.format("%+.1f dB", db), y,
                (db + 12f) / 24f, 0f, 1f) { fraction ->
                val old = manager.viperSettings()
                val bands = old.bands.toMutableList()
                bands[i] = fraction * 24f - 12f
                manager.setViperSettings(old.copy(bands = bands))
            }
        }
        y = switchRow(renderer, current, "ViPER 混响", "房间混响", y, v.reverb) {
            manager.setViperSettings(manager.viperSettings().copy(reverb = it))
        }
        y = sliderRow(renderer, current, "混响强度", "${(v.reverbWet * 100f).roundToInt()}%", y,
            v.reverbWet, 0f, 1f) { manager.setViperSettings(manager.viperSettings().copy(reverbWet = it)) }
        y = switchRow(renderer, current, "ViPER Cure", "耳机交叉馈送", y, v.cure) {
            manager.setViperSettings(manager.viperSettings().copy(cure = it))
        }
        y = chipRow(renderer, current, "交叉馈送强度", arrayOf("轻", "中", "强"),
            arrayOf("0", "1", "2"), arrayOf(v.curePreset.toString()), y) {
            manager.setViperSettings(manager.viperSettings().copy(curePreset = it.toInt()))
        }
        y = switchRow(renderer, current, "电子管模拟", "ViPER Tube Simulator", y, v.tube) {
            manager.setViperSettings(manager.viperSettings().copy(tube = it))
        }
        y = settingRowHeader(renderer, current, "更多 ViPER 效果", y)
        y = switchRow(renderer, current, "自动增益", "固定最大增益 2 倍", y, v.agc) {
            manager.setViperSettings(manager.viperSettings().copy(agc = it))
        }
        y = sliderRow(renderer, current, "自动增益强度", String.format("%.1f倍率", v.agcStrength), y,
            (v.agcStrength - 0.5f) / 2.5f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(agcStrength = 0.5f + it * 2.5f))
        }
        y = switchRow(renderer, current, "LUFS 响度控制", "目标响度与增益上限", y, v.lufs) {
            manager.setViperSettings(manager.viperSettings().copy(lufs = it))
        }
        y = sliderRow(renderer, current, "LUFS 目标", String.format("%.1f LUFS", v.lufsTarget), y,
            (v.lufsTarget - -24f) / 16.0f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(lufsTarget = -24f + it * 16.0f))
        }
        y = switchRow(renderer, current, "频谱扩展", "参考频率超过奈奎斯特频率时旁路", y, v.spectrum) {
            manager.setViperSettings(manager.viperSettings().copy(spectrum = it))
        }
        y = sliderRow(renderer, current, "激励强度", String.format("%.1f", v.spectrumExciter), y,
            (v.spectrumExciter - 0f) / 6.0f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(spectrumExciter = 0f + it * 6.0f))
        }
        y = sliderRow(renderer, current, "频谱参考频率", "${v.spectrumFrequency} Hz", y,
            (v.spectrumFrequency - 2200f) / 6000f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(spectrumFrequency = (2200f + it * 6000f).roundToInt()))
        }
        y = switchRow(renderer, current, "场环绕", "Muonium Field Surround", y, v.field) {
            manager.setViperSettings(manager.viperSettings().copy(field = it))
        }
        y = sliderRow(renderer, current, "环绕宽度", String.format("%.1f", v.fieldWidth), y,
            (v.fieldWidth - 0f) / 8.0f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(fieldWidth = 0f + it * 8.0f))
        }
        y = switchRow(renderer, current, "差分环绕", "Muonium Differential Surround", y, v.diff) {
            manager.setViperSettings(manager.viperSettings().copy(diff = it))
        }
        y = sliderRow(renderer, current, "差分延迟", String.format("%.1f ms", v.diffDelay), y,
            (v.diffDelay - 1f) / 19.0f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(diffDelay = 1f + it * 19.0f))
        }
        y = switchRow(renderer, current, "立体声宽度", "三频段使用同一个宽度", y, v.stereo) {
            manager.setViperSettings(manager.viperSettings().copy(stereo = it))
        }
        y = sliderRow(renderer, current, "声场宽度", String.format("%.1f%", v.stereoWidth), y,
            (v.stereoWidth - 0f) / 200.0f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(stereoWidth = 0f + it * 200.0f))
        }
        y = switchRow(renderer, current, "动态系统", "动态低频与音场", y, v.dynamic) {
            manager.setViperSettings(manager.viperSettings().copy(dynamic = it))
        }
        y = sliderRow(renderer, current, "动态强度", String.format("%.1f", v.dynamicStrength), y,
            (v.dynamicStrength - 1f) / 7.0f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(dynamicStrength = 1f + it * 7.0f))
        }
        y = switchRow(renderer, current, "模拟音效 AnalogX", "模拟处理", y, v.analog) {
            manager.setViperSettings(manager.viperSettings().copy(analog = it))
        }
        y = chipRow(renderer, current, "模拟模式", arrayOf("模式 0", "模式 1"),
            arrayOf("0", "1"), arrayOf(v.analogMode.toString()), y) {
            manager.setViperSettings(manager.viperSettings().copy(analogMode = it.toInt()))
        }
        y = switchRow(renderer, current, "扬声器校正", "Speaker Correction", y, v.speaker) {
            manager.setViperSettings(manager.viperSettings().copy(speaker = it))
        }
        y = switchRow(renderer, current, "耳机环绕 VHE", "仅 44.1/48 kHz；可能增加延迟", y, v.headphone) {
            manager.setViperSettings(manager.viperSettings().copy(headphone = it))
        }
        y = sliderRow(renderer, current, "耳机环绕级别", v.headphoneQuality.toString(), y,
            v.headphoneQuality / 4f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(headphoneQuality = (it * 4f).roundToInt()))
        }
        y = switchRow(renderer, current, "JamesDSP 混响", "可与 ViPER 混响叠加，建议二选一", y, v.jdsp) {
            manager.setViperSettings(manager.viperSettings().copy(jdsp = it))
        }
        val jdspNames = com.muoniumplayer.core.jdsp.JdspReverb.PRESET_NAMES
        y = sliderRow(renderer, current, "JamesDSP 预设", jdspNames[v.jdspPreset], y,
            v.jdspPreset / 18f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(jdspPreset = (it * 18f).roundToInt()))
        }
        y = settingRowHeader(renderer, current, "ViPER 输出", y)
        y = sliderRow(renderer, current, "限幅阈值", String.format("%.2f", v.limiterThreshold), y,
            (v.limiterThreshold - 0.3f) / 0.7f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(limiterThreshold = 0.3f + it * 0.7f))
        }
        y = sliderRow(renderer, current, "左右声道平衡", String.format("%+.2f", v.channelPan), y,
            (v.channelPan + 1f) / 2f, 0f, 1f) {
            manager.setViperSettings(manager.viperSettings().copy(channelPan = it * 2f - 1f))
        }
        return y
    }

    private fun settingRowHeader(renderer: UI, current: Scheme, title: String, y: Float): Float {
        renderer.rounded(CT_X + 8.0F, y + 6.0F, 3.0F, 12.0F, 1.5F, current.primary)
        renderer.text(MusicTypeface.LABEL, title, CT_X + 18.0F, y + 12.0F, Material.withAlpha(current.primary, 0.95F), UI.ALIGN_LEFT)
        return y + 30.0F
    }

    private fun drawPlaylist(renderer: UI, current: Scheme) {
        renderer.scissorPush(CT_X, CT_Y, CT_W, CT_H)
        var y = CT_Y + 2.0F
        val backOver = controlMotion("playlist-back", inside(CT_X + 4.0F, y, 40.0F, 40.0F))
        glassTile(renderer, CT_X + 6.0F, y + 2.0F, 36.0F, 36.0F, backOver)
        renderer.icon(I_BACK, CT_X + 24.0F, y + 20.0F, 17.0F, current.onSurface)
        hit(CT_X + 4.0F, y, 40.0F, 40.0F) {
            playlistOpen = false
            scroll.set(0.0F)
        }
        renderer.text(MusicTypeface.HEADLINE,
            renderer.truncate(MusicTypeface.HEADLINE, manager.playlistTitle, CT_W - 180.0F),
            CT_X + 54.0F, y + 12.0F, current.onSurface, UI.ALIGN_LEFT)
        renderer.text(
            MusicTypeface.CAPTION,
            renderer.truncate(MusicTypeface.CAPTION, manager.playlistError() ?: if (manager.playlistLoading()) "加载中…" else manager.playlistTracks.size.toString() + " 首", CT_W - 180.0F),
            CT_X + 54.0F, y + 30.0F, if (manager.playlistError() == null) current.onSurfaceVariant else current.error, UI.ALIGN_LEFT,
        )
        val tracks = manager.playlistTracks
        if (tracks.isNotEmpty()) {
            button(renderer, current, "播放全部", CT_X + CT_W - 112.0F, y + 4.0F, 100.0F, 32.0F, true) {
                manager.play(tracks.first(), tracks)
                lyricPanel.reset()
            }
        }
        y += 48.0F
        // The track list scrolls under a fixed header, so it gets its own clip: without it the first
        // row slid up through the back chip and the count.
        renderer.scissorPush(CT_X, y, CT_W, CT_Y + CT_H - y)
        val start = y - scroll.value()
        clippingContentHits = true
        contentHitTop = y
        val end = try {
            songList(renderer, current, manager.playlistTracks, start)
        } finally {
            clippingContentHits = false
        }
        renderer.scissorPop()
        contentHeight = end - start + 12.0F
        contentViewportHeight = max(0f, CT_Y + CT_H - y)
        contentScrollable = contentHeight > contentViewportHeight
        renderer.scissorPop()
    }

    private fun songList(renderer: UI, current: Scheme, songs: List<Song>, startY: Float): Float {
        var y = startY
        if (songs.isEmpty()) {
            renderer.text(
                MusicTypeface.BODY, if (manager.playlistLoading()) "正在加载曲目…" else "这里还没有歌曲",
                CT_X + 8.0F, y + 16.0F, current.onSurfaceVariant, UI.ALIGN_LEFT,
            )
            return y + 44.0F
        }
        val playing = manager.current
        for (i in songs.indices) {
            val song = songs[i]
            val rowY = y + i * ROW_PITCH
            // Cull rows outside the list viewport so a long playlist never requests every cover at once.
            if (rowY + ROW_PITCH < CT_Y - 8.0F || rowY > CT_Y + CT_H + 8.0F) continue
            val isCurrent = playing != null && playing.sameTrack(song) && manager.isPlaying()
            val hovered = inside(CT_X + 8.0F, rowY, CT_W - 16.0F, ROW_PITCH - 6.0F)
            val over = controlMotion("song-row:$i", hovered)
            if (over > .01f || isCurrent) {
                glassTile(renderer, CT_X + 8.0F, rowY, CT_W - 16.0F, ROW_PITCH - 6.0F, over, if (isCurrent) 1f else 0f)
            }
            renderer.text(MusicTypeface.CAPTION, (i + 1).toString(), CT_X + 28.0F, rowY + 29.0F,
                if (isCurrent) current.primary else Material.withAlpha(current.onSurfaceVariant, .65f), UI.ALIGN_CENTER)
            val cover = CoverCache.get(song.cover(120), texRadius(120, 44.0F, 3.0F), 120)
            val coverX = CT_X + 46.0F
            val coverY = rowY + 7.0F
            if (cover != null) {
                renderer.imageRounded(cover, coverX, coverY, 44.0F, 44.0F, 3.0F, -1)
            } else {
                renderer.rounded(coverX, coverY, 44.0F, 44.0F, 3.0F, Material.withAlpha(current.primaryContainer, 0.45F))
                renderer.icon(I_MUSIC, coverX + 22.0F, coverY + 22.0F, 18.0F, Material.withAlpha(current.onPrimaryContainer, 0.85F))
            }
            val titleColor = if (isCurrent) current.primary else current.onSurface
            renderer.text(ROW, renderer.truncate(ROW, song.name, CT_W - 290.0F), coverX + 58.0F, rowY + 21.0F, titleColor, UI.ALIGN_LEFT)
            renderer.text(
                ROW_SUB, renderer.truncate(ROW_SUB, song.artist + "  ·  " + song.album, CT_W - 290.0F),
                coverX + 58.0F, rowY + 39.0F, current.onSurfaceVariant, UI.ALIGN_LEFT,
            )
            renderer.text(
                MusicTypeface.CAPTION, duration(song.durationMs), CT_X + CT_W - 24.0F, rowY + 29.0F,
                Material.withAlpha(current.onSurfaceVariant, 0.85F), UI.ALIGN_RIGHT,
            )
            hit(CT_X + 8.0F, rowY, CT_W - 16.0F, ROW_PITCH - 6.0F) {
                if (page == Page.SEARCH && !playlistOpen) manager.library.rememberSearch(searchText)
                manager.play(song, songs)
                lyricPanel.reset()
            }
            val queueX = CT_X + CT_W - 133.0F
            renderer.icon(I_QUEUE, queueX, rowY + 29.0F, 18.0F, current.onSurfaceVariant)
            hit(queueX - 15.0F, rowY + 13.0F, 30.0F, 32.0F) {
                manager.queueNext(song)
                notice("已播放或安排下一首")
            }
            val heartX = CT_X + CT_W - 100.0F
            val addX = CT_X + CT_W - 67.0F
            val isLocalFavoriteView = playlistOpen && manager.playlistTitle == "本地收藏"
            val liked = if (isLocalFavoriteView) manager.library.isFavorite(song) else manager.favoriteSelected(song)
            renderer.icon(if (liked) I_FAVORITE else I_FAVORITE_BORDER, heartX, rowY + 29.0F, 18.0F,
                if (liked) current.primary else current.onSurfaceVariant)
            hit(heartX - 15.0F, rowY + 13.0F, 30.0F, 32.0F) {
                if (isLocalFavoriteView) { manager.library.toggleFavorite(song); manager.refreshLocalPlaylist(); notice("本地收藏已更新") }
                else {
                    manager.toggleFavorite(song)
                    notice(if (manager.provider == MusicProvider.KUGOU || song.provider != MusicProvider.NETEASE || manager.profile == null) "本地收藏已更新" else "正在请求网易云收藏")
                }
            }
            renderer.icon(I_ADD, addX, rowY + 29.0F, 18.0F, current.onSurfaceVariant)
            hit(addX - 15.0F, rowY + 13.0F, 30.0F, 32.0F) {
                val names = manager.library.playlistNames()
                val target = activeLocalPlaylist?.takeIf { it in names } ?: names.firstOrNull() ?: manager.library.createPlaylist()
                activeLocalPlaylist = target
                val wasAdded = manager.library.isInPlaylist(target, song)
                manager.library.togglePlaylistSong(target, song)
                manager.refreshLocalPlaylist()
                notice((if (wasAdded) "已从 " else "已加入 ") + target)
            }
        }
        y += songs.size * ROW_PITCH
        return y
    }

    private fun controlMotion(key: String, selected: Boolean): Float {
        if (controlAnimations.size > 256) controlAnimations.clear()
        val motion = controlAnimations.getOrPut(key) { Anim(0f) }
        motion.to(if (selected) 1f else 0f, 140f, Ease.STANDARD)
        return motion.value().coerceIn(0f, 1f)
    }

    private fun transportButton(renderer: UI, current: Scheme, icon: String, x: Float, y: Float, size: Float, action: () -> Unit) {
        val t = controlMotion("transport:$icon:$x", inside(x - size / 2f, y - size / 2f, size, size))
        renderer.rounded(x - size / 2f, y - size / 2f, size, size, 3f, Material.withAlpha(current.onSurface, .07f * t))
        renderer.icon(icon, x, y, size * 0.62F, current.onSurface)
        hit(x - size / 2.0F, y - size / 2.0F, size, size, action)
    }

    private fun openKugouQr(concept: Boolean) {
        manager.cancelQrLogin()
        qrOpen = true
        manager.startQrLogin(concept)
    }

    // ------------------------------------------------------------ QR overlay

    private fun drawQrOverlay(renderer: UI, current: Scheme) {
        // Modal shield comes after the base controls and before the modal's own buttons.
        hit(0f, 0f, W, H) { }
        renderer.rect(0.0F, 0.0F, W, H, Material.withAlpha(0x000000, 0.40F))
        val cardW = 340.0F
        val cardH = 420.0F
        val x = (W - cardW) / 2.0F
        val y = (H - cardH) / 2.0F
        glassPane(renderer, x, y, cardW, cardH, .58f)
        renderer.rect(x + 20.0F, y + 52.0F, cardW - 40.0F, 1.0F, Material.withAlpha(current.onSurface, 0.07F))
        renderer.text(MusicTypeface.HEADLINE_LARGE, if (manager.provider == MusicProvider.KUGOU)
            (if (manager.qrConcept) "酷狗概念版扫码" else "酷狗标准版扫码") else "扫码登录${manager.provider.label}", W / 2.0F, y + 30.0F, current.onSurface, UI.ALIGN_CENTER)
        renderer.circle(x + cardW - 28.0F, y + 26.0F, 14.0F, Material.withAlpha(current.onSurface, 0.08F))
        renderer.icon(I_CLOSE, x + cardW - 28.0F, y + 26.0F, 15.0F, current.onSurface)
        hit(x + cardW - 42.0F, y + 12.0F, 28.0F, 28.0F) {
            qrOpen = false
            manager.cancelQrLogin()
        }

        val qrSize = 220.0F
        val qrX = W / 2.0F - qrSize / 2.0F
        val qrY = y + 70.0F
        renderer.rounded(qrX - 10.0F, qrY - 10.0F, qrSize + 20.0F, qrSize + 20.0F, 3.0F, 0xFFFFFFFF.toInt())
        val matrix = manager.qrMatrix
        if (matrix != null && matrix.isNotEmpty()) {
            val modules = matrix.size
            val cell = qrSize / modules
            renderer.push()
            renderer.scissorPush(qrX, qrY, qrSize, qrSize)
            for (row in 0 until modules) {
                for (col in 0 until modules) {
                    if (matrix[row][col]) {
                        renderer.rect(qrX + col * cell, qrY + row * cell, cell + 0.4F, cell + 0.4F, 0xFF111111.toInt())
                    }
                }
            }
            renderer.scissorPop()
            renderer.pop()
        } else {
            renderer.text(
                MusicTypeface.BODY, "二维码生成中…", W / 2.0F, qrY + qrSize / 2.0F,
                Material.withAlpha(current.onSurfaceVariant, 0.9F), UI.ALIGN_CENTER,
            )
        }

        val status: String
        var color = current.onSurfaceVariant
        when (manager.qrState) {
            MusicManager.QrState.WAITING -> status = "等待扫码"
            MusicManager.QrState.SCANNED -> {
                status = "已扫码"
                color = current.primary
            }
            MusicManager.QrState.SUCCESS -> {
                status = "登录成功"
                color = current.primary
            }
            MusicManager.QrState.EXPIRED -> {
                status = "已过期"
                color = current.error
            }
            MusicManager.QrState.ERROR -> {
                status = manager.qrError() ?: "登录失败"
                color = current.error
            }
            else -> status = "获取中…"
        }
        renderer.text(MusicTypeface.BODY, status, W / 2.0F, qrY + qrSize + 32.0F, color, UI.ALIGN_CENTER)

        if (manager.qrState == MusicManager.QrState.EXPIRED || manager.qrState == MusicManager.QrState.ERROR) {
            button(renderer, current, "刷新二维码", W / 2.0F - 60.0F, y + cardH - 52.0F, 120.0F, 36.0F, true) {
                manager.startQrLogin(manager.qrConcept)
            }
        }
    }

    // ---------------------------------------------------------- small controls

    private fun button(renderer: UI, current: Scheme, label: String, x: Float, y: Float, w: Float, h: Float, filled: Boolean, action: () -> Unit) {
        val hovered = inside(x, y, w, h)
        // Use stable horizontal coordinates (scrolling changes y every frame).
        if (controlAnimations.size > 256) controlAnimations.clear()
        val motion = controlAnimations.getOrPut("button:$label:$x") { Anim(0f) }
        motion.to(if (hovered) 1f else 0f, 150f, Ease.STANDARD)
        val t = motion.value()
        if (filled) {
            renderer.rounded(x, y, w, h, 3f, Material.mix(current.primary, current.onPrimary, 0.10F * t))
        } else {
            glassTile(renderer, x, y, w, h, t)
        }
        renderer.text(MusicTypeface.LABEL_TIGHT, label, x + w / 2.0F, y + h / 2.0F, if (filled) current.onPrimary else current.onSurface, UI.ALIGN_CENTER)
        hit(x, y, w, h, action)
    }

    @Suppress("UNUSED_PARAMETER")
    private fun switchRow(renderer: UI, current: Scheme, title: String, description: String, y: Float, value: Boolean, setter: (Boolean) -> Unit): Float {
        val height = 44.0F
        val over = controlMotion("switch-row:$title", inside(CT_X + 8.0F, y + 2.0F, CT_W - 16.0F, height - 4.0F))
        glassTile(renderer, CT_X + 8.0F, y + 2.0F, CT_W - 16.0F, height - 4.0F, over)
        renderer.text(MusicTypeface.HEADLINE, title, CT_X + 20.0F, y + height / 2.0F, current.onSurface, UI.ALIGN_LEFT)
        val trackW = 38.0F
        val trackH = 22.0F
        val trackX = CT_X + CT_W - 26.0F - trackW
        val trackY = y + (height - trackH) / 2.0F
        val animation = switchAnimations.getOrPut(title) { Anim(if (value) 1.0F else 0.0F) }
        animation.to(if (value) 1.0F else 0.0F, 220.0F, Ease.STANDARD)
        val t = animation.value().coerceIn(0.0F, 1.0F)
        renderer.rounded(trackX, trackY, trackW, trackH, trackH / 2.0F,
            Material.mix(Material.withAlpha(0xff000000.toInt(), .30f), current.primary, t))
        if (t < 0.999F) renderer.outline(trackX, trackY, trackW, trackH, trackH / 2.0F, 1.2F,
            Material.withAlpha(current.onSurfaceVariant, .45f * (1.0F - t)))
        val centerX = trackX + trackH / 2.0F + (trackW - trackH) * t
        val radius = 6.0F + 2.5F * t
        renderer.circle(centerX, trackY + trackH / 2.0F, radius, Material.mix(current.onSurfaceVariant, current.onPrimary, t))
        hit(CT_X + 8.0F, y, CT_W - 16.0F, height) { setter(!value) }
        return y + height
    }

    private fun sliderRow(renderer: UI, current: Scheme, title: String, valueLabel: String, y: Float, value: Float, minValue: Float, maxValue: Float, setter: (Float) -> Unit): Float {
        val height = 52.0F
        renderer.text(MusicTypeface.HEADLINE, title, CT_X + 22.0F, y + 18.0F, current.onSurface, UI.ALIGN_LEFT)
        val pillW = MusicTypeface.CAPTION.width(valueLabel) + 16.0F
        renderer.rounded(CT_X + CT_W - 24.0F - pillW, y + 9.0F, pillW, 18.0F, 3.0F, Material.withAlpha(current.primary, .14f))
        renderer.text(MusicTypeface.CAPTION, valueLabel, CT_X + CT_W - 24.0F - pillW / 2.0F, y + 18.0F, current.onSurface, UI.ALIGN_CENTER)
        val trackX = CT_X + 22.0F
        val trackW = CT_W - 46.0F
        val trackY = y + 36.0F
        val progress = value.coerceIn(0.0F, 1.0F)
        val sliderMotion = controlAnimations.getOrPut("slider:$title") { Anim(progress) }
        sliderMotion.to(progress, 100f, Ease.STANDARD)
        val visual = sliderMotion.value().coerceIn(0f, 1f)
        val hoverMotion = controlAnimations.getOrPut("slider-hover:$title") { Anim(0f) }
        hoverMotion.to(if (inside(trackX, trackY - 12f, trackW, 28f)) 1f else 0f, 140f, Ease.STANDARD)
        renderer.rounded(trackX, trackY, trackW, 4.0F, 2.0F, Material.withAlpha(0xff000000.toInt(), .32f))
        renderer.rounded(trackX, trackY, max(4.0F, trackW * visual), 4.0F, 2.0F, current.primary)
        renderer.rounded(trackX + trackW * visual - 4.0F, trackY - 5.0F - hoverMotion.value(), 8.0F,
            14.0F + hoverMotion.value() * 2.0F, 3.0F, current.primary)
        val hitTop = max(y + 24.0F, CT_Y)
        val hitBottom = min(y + 50.0F, CT_Y + CT_H)
        if (hitBottom > hitTop) hits.add(SliderHit(trackX, hitTop, trackW, hitBottom - hitTop, minValue, maxValue, setter))
        return y + height
    }

    private fun chipRow(renderer: UI, current: Scheme, title: String, labels: Array<String>, values: Array<String>, selected: Array<String>, y: Float, setter: (String) -> Unit): Float {
        renderer.text(MusicTypeface.HEADLINE, title, CT_X + 20.0F, y + 18.0F, current.onSurface, UI.ALIGN_LEFT)
        var x = CT_X + 20.0F
        var chipY = y + 30.0F
        val maxX = CT_X + CT_W - 16.0F
        for (i in labels.indices) {
            val value = values[i]
            val chipW = MusicTypeface.LABEL.width(labels[i]) + 24.0F
            if (x + chipW > maxX && x > CT_X + 20.0F) {
                x = CT_X + 20.0F
                chipY += 32.0F
            }
            val active = selected.isNotEmpty() && value == selected[0]
            val hovered = inside(x, chipY, chipW, 26.0F)
            val state = controlAnimations.getOrPut("chip:$title:$value") { Anim(if (active) 1f else 0f) }
            val over = controlAnimations.getOrPut("chip-hover:$title:$value") { Anim(0f) }
            state.to(if (active) 1f else 0f, 180f, Ease.STANDARD)
            over.to(if (hovered) 1f else 0f, 140f, Ease.STANDARD)
            val t = state.value().coerceIn(0f, 1f)
            val idle = Material.withAlpha(current.onSurface, 0.04F + 0.06F * over.value())
            renderer.rounded(x, chipY, chipW, 26.0F, 3.0F, Material.mix(idle, current.secondaryContainer, t))
            if (t < 0.999f) renderer.outline(x, chipY, chipW, 26.0F, 3.0F, 1.0F, Material.withAlpha(current.outlineVariant, 1f - t))
            renderer.text(
                MusicTypeface.LABEL_TIGHT, labels[i], x + chipW / 2.0F, chipY + 13.0F,
                Material.mix(current.onSurfaceVariant, current.onSecondaryContainer, t), UI.ALIGN_CENTER,
            )
            hit(x, chipY, chipW, 26.0F) { setter(value) }
            x += chipW + 8.0F
        }
        return chipY + 34.0F
    }

    // ------------------------------------------------------------------ input

    private fun notice(message: String) {
        actionMessage = message
        actionMessageUntil = System.currentTimeMillis() + 2500L
    }

    private fun inside(x: Float, y: Float, w: Float, h: Float): Boolean =
        mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h

    private fun updateMouse(guiX: Int, guiY: Int) {
        mouseX = (guiX - drawX) / max(0.01F, drawScale)
        mouseY = (guiY - drawY) / max(0.01F, drawScale)
        lastMouseX = mouseX
        lastMouseY = mouseY
    }

    private fun toLocalX(guiX: Float): Float = guiX / scale - gx

    private fun toLocalY(guiY: Float): Float = guiY / scale - gy

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        if (!interactive()) return false
        updateMouse(click.x.toInt(), click.y.toInt())
        if (click.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        for (i in hits.indices.reversed()) {
            val hit = hits[i]
            if (!hit.contains(mouseX, mouseY)) continue
            if (hit is SearchHit) {
                if (!qrOpen) {
                    if (playlistOpen || lyricOpen || page != Page.SEARCH) {
                        playlistOpen = false; lyricOpen = false; page = Page.SEARCH; scroll.set(0.0F)
                    }
                    focusSearch(true)
                }
                return true
            }
            focusSearch(false)
            when (hit) {
                is ProviderDragHit -> {
                    draggingProvider = true
                    providerDragStartX = mouseX
                    providerDragMoved = false
                    val minX = hit.minThumbX
                    val maxX = minX + (PROVIDERS.size - 1) * hit.segW
                    providerDragThumbX = Material.clamp(providerMotion.value(), minX, maxX)
                }
                is ProgressHit -> {
                    draggingProgress = true
                    progressPreview = hit.fraction(mouseX)
                }
                is VolumeHit -> {
                    draggingVolume = true
                    manager.setVolume(hit.fraction(mouseX))
                }
                is SliderHit -> {
                    draggingSlider = hit
                    hit.apply(mouseX)
                }
                is QueueDragHit -> {
                    scroll.set(scroll.value())
                    queueDrag = hit
                    queueDragTarget = hit.index
                }
                else -> hit.action?.invoke()
            }
            return true
        }
        if (lyricOpen && lyricPanel.mouseClicked(mouseX, mouseY)) return true
        focusSearch(false)
        return false
    }

    override fun mouseReleased(click: MouseButtonEvent): Boolean {
        updateMouse(click.x.toInt(), click.y.toInt())
        if (draggingProvider) {
            val minX = PROVIDER_TRACK_X + PROVIDER_PAD
            val idx = if (providerDragMoved) {
                ((providerDragThumbX - minX) / PROVIDER_SEG_W).roundToInt().coerceIn(0, PROVIDERS.lastIndex)
            } else {
                ((mouseX - minX) / PROVIDER_SEG_W).toInt().coerceIn(0, PROVIDERS.lastIndex)
            }
            if (providerDragMoved) {
                providerMotion.set(providerDragThumbX)
            }
            draggingProvider = false
            providerDragMoved = false
            switchProvider(PROVIDERS[idx])
        }
        if (draggingProgress && progressPreview >= 0.0F) {
            val duration = manager.durationMs()
            if (duration > 0L) manager.seek((duration * progressPreview).toLong())
        }
        val drag = queueDrag
        if (drag != null && queueDragTarget >= 0 && mouseX in CT_X..(CT_X + CT_W) && mouseY in CT_Y..(CT_Y + CT_H)) {
            if (!manager.queueMoveTo(drag.index, queueDragTarget, drag.revision)) notice("队列已变化，请重试")
        }
        queueDrag = null
        queueDragTarget = -1
        draggingProgress = false
        draggingVolume = false
        draggingSlider = null
        progressPreview = -1.0F
        return false
    }

    override fun mouseDragged(click: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        updateMouse(click.x.toInt(), click.y.toInt())
        if (draggingProvider) {
            if (abs(mouseX - providerDragStartX) > 4.0f) {
                providerDragMoved = true
            }
            val minX = PROVIDER_TRACK_X + PROVIDER_PAD
            val maxX = minX + (PROVIDERS.size - 1) * PROVIDER_SEG_W
            providerDragThumbX = Material.clamp(mouseX - PROVIDER_SEG_W * 0.5f, minX, maxX)
            return true
        }
        val drag = queueDrag
        if (drag != null) {
            queueDragTarget = ((mouseY - drag.startY) / 42f).toInt().coerceIn(0, drag.count - 1)
        } else if (draggingProgress) {
            for (hit in hits) {
                if (hit is ProgressHit) {
                    progressPreview = hit.fraction(mouseX)
                    break
                }
            }
        } else if (draggingVolume) {
            for (hit in hits) {
                if (hit is VolumeHit) {
                    manager.setVolume(hit.fraction(mouseX))
                    break
                }
            }
        } else {
            draggingSlider?.apply(mouseX)
        }
        return false
    }

    override fun mouseScrolled(mx: Double, my: Double, horizontal: Double, vertical: Double): Boolean {
        if (!interactive()) return false
        updateMouse(mx.toInt(), my.toInt())
        if (vertical == 0.0) return false
        if (qrOpen || qrMotion.value() > .001f || queueDrag != null) return true
        if (inside(PROVIDER_TRACK_X, PROVIDER_TRACK_Y, PROVIDER_TRACK_W, PROVIDER_TRACK_H)) {
            val step = if (vertical > 0.0) -1 else 1
            val nextIdx = (providerIndex(manager.provider) + step).coerceIn(0, PROVIDERS.lastIndex)
            switchProvider(PROVIDERS[nextIdx])
            return true
        }
        if (queueDrawerOpen) {
            val per = MusicPanelLayout.QUEUE_PAGE
            val pages = max(1, (manager.queueView().songs.size + per - 1) / per)
            queueDrawerPage = (queueDrawerPage + if (vertical > 0.0) -1 else 1).coerceIn(0, pages - 1)
            return true
        }
        if (queueDrawerMotion.value() > 0.001f) return true
        if (lyricOpen) {
            // Wheel up scrolls the lyric view back towards the current line.
            if (vertical > 0.0 && mouseX > CT_X && mouseX < CT_X + CT_W) {
                lyricPanel.nudge(-1.0F)
            } else if (vertical < 0.0) {
                lyricPanel.nudge(1.0F)
            }
            return true
        }
        if (mouseX < CT_X || mouseX > CT_X + CT_W || mouseY < CT_Y || mouseY > CT_Y + CT_H) return false
        if (!contentScrollable) return false
        val max = max(0.0F, contentHeight - contentViewportHeight)
        val target = scroll.target() - vertical.toFloat() * 48.0F
        scroll.target(Material.clamp(target, 0.0F, max))
        return true
    }

    /**
     * In-window shortcuts.
     *
     * <p>26.3 runs on SDL: `KeyEvent.key` is an **SDL scancode** (`KEY_SPACE` = 44, `KEY_ESCAPE` = 41),
     * while `KeyEvent.keycode` is the SDL keycode (what the old GLFW numbers used to approximate).
     * The vanilla `InputWithModifiers` helpers are used where they exist, so nothing here depends on
     * either numbering by hand.</p>
     */
    override fun keyPressed(event: KeyEvent): Boolean {
        if (closing) return true
        // While the OS IME owns a composition, do not delete/search/close the committed text.
        if (searchFocused && searchBuffer.composition.isNotEmpty()) return true
        if (event.isEscape()) {
            when {
                searchFocused -> {
                    focusSearch(false)
                    return true
                }
                qrOpen -> {
                    qrOpen = false
                    manager.cancelQrLogin()
                    return true
                }
                queueDrawerOpen -> {
                    setQueueDrawer(false)
                    return true
                }
                lyricOpen -> {
                    lyricOpen = false
                    return true
                }
                playlistOpen -> {
                    playlistOpen = false
                    return true
                }
                else -> {
                    deferClose()
                    return true
                }
            }
        }
        if (!interactive()) return false
        if (qrOpen || qrMotion.value() > .001f || queueDrawerOpen || queueDrawerMotion.value() > 0.001f) return true
        if (searchFocused) {
            when {
                event.key == InputConstants.KEY_BACKSPACE -> {
                    if (searchBuffer.backspace()) {
                        searchTypedAt = System.currentTimeMillis()
                    }
                    return true
                }
                event.isConfirmation() -> {
                    manager.library.rememberSearch(searchText)
                    manager.search(searchText)
                    page = Page.SEARCH
                    return true
                }
                event.isPaste() -> {
                    val clipboard = mc.keyboardHandler.clipboard
                    if (searchBuffer.paste(clipboard)) {
                        searchTypedAt = System.currentTimeMillis()
                        page = Page.SEARCH
                    }
                    return true
                }
            }
            // While editing, never treat space/arrows or other keys as music shortcuts.
            // SDL delivers committed text separately via charTyped.
            return true
        }
        return when {
            event.key == InputConstants.KEY_SPACE || event.key == InputConstants.KEY_END -> {
                manager.togglePlay()
                true
            }
            event.isUp() -> {
                manager.setVolume(min(1.0F, manager.volume() + 0.05F))
                true
            }
            event.isDown() -> {
                manager.setVolume(max(0.0F, manager.volume() - 0.05F))
                true
            }
            event.isLeft() -> {
                manager.previous()
                true
            }
            event.isRight() -> {
                manager.next()
                true
            }
            event.key == InputConstants.KEY_PAGEDOWN -> {
                lyricOpen = !lyricOpen && manager.current != null
                lyricPanel.reset()
                true
            }
            else -> false
        }
    }

    /** Toggle SDL text input with the screen as the owner, just as EditBox does. */
    private fun focusSearch(focused: Boolean) {
        if (searchFocused == focused) return
        if (!focused && searchFocused) {
            if (searchText.isNotBlank()) manager.library.rememberSearch(searchText)
            // A fast click can blur the field before the 320ms debounce fires. Submit the
            // committed query now; otherwise the search page can remain waiting indefinitely.
            val committed = searchText.trim()
            if (committed != manager.searchQuery) manager.search(committed)
        }
        searchFocused = focused
        if (!focused) searchBuffer.updateComposition(null)
        // This starts/stops native text input and resubmits/clears the current IME preedit.
        mc.onTextInputFocusChange(this, focused)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (!interactive() || !searchFocused) return false
        if (!event.isAllowedChatCharacter()) return false
        if (searchBuffer.appendCodePoint(event.codepoint)) {
            searchTypedAt = System.currentTimeMillis()
            page = Page.SEARCH
        }
        return true
    }

    /** SDL preedit is transient; the later text-input event commits the selected characters. */
    override fun preeditUpdated(event: PreeditEvent?): Boolean {
        if (!searchFocused) {
            searchBuffer.updateComposition(null)
            return false
        }
        searchBuffer.updateComposition(event?.fullText(), event?.caretPosition() ?: 0)
        return true
    }

    override fun onClose() {
        if (deferClose()) {
            // The module's own close path keeps morphing; the screen is closed when it lands.
            return
        }
        super.onClose()
    }

    override fun removed() {
        focusSearch(false)
        Blur.request()
        manager.saveSettings()
    }

    // --------------------------------------------------------------- hit list

    private fun hit(x: Float, y: Float, w: Float, h: Float, action: () -> Unit) {
        if (!clippingContentHits) {
            hits.add(Hit(x, y, w, h, action))
            return
        }
        // Match scroll viewport: off-screen rows must not steal clicks from the header or player.
        val left = max(x, CT_X)
        val top = max(y, contentHitTop)
        val right = min(x + w, CT_X + CT_W)
        val bottom = min(y + h, CT_Y + CT_H)
        if (right > left && bottom > top) hits.add(Hit(left, top, right - left, bottom - top, action))
    }

    internal open class Hit(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val action: (() -> Unit)?,
    ) {
        fun contains(mx: Float, my: Float): Boolean = mx >= x && mx < x + w && my >= y && my < y + h
    }

    private class QueueDragHit(x: Float, y: Float, w: Float, h: Float,
                               val index: Int, val revision: Long, val count: Int, val startY: Float) :
        Hit(x, y, w, h, null)

    private class ProviderDragHit(
        x: Float, y: Float, w: Float, h: Float,
        val minThumbX: Float, val segW: Float,
    ) : Hit(x, y, w, h, null)

    private class SearchHit(x: Float, y: Float, w: Float, h: Float) : Hit(x, y, w, h, null)

    private class ProgressHit(x: Float, y: Float, w: Float, h: Float, private val trackX: Float, private val trackW: Float) :
        Hit(x, y, w, h, null) {
        fun fraction(mouseX: Float): Float = MusicPanelLayout.fraction(mouseX, trackX, trackW)
    }

    private class VolumeHit(x: Float, y: Float, w: Float, h: Float, private val startX: Float, private val trackWidth: Float) :
        Hit(x, y, w, h, null) {
        fun fraction(mouseX: Float): Float = MusicPanelLayout.fraction(mouseX, startX, trackWidth)
    }

    private class SliderHit(x: Float, y: Float, w: Float, h: Float, private val minValue: Float, private val maxValue: Float, private val setter: (Float) -> Unit) :
        Hit(x, y, w, h, null) {
        fun apply(mouseX: Float) {
            val t = Material.clamp((mouseX - x) / w, 0.0F, 1.0F)
            setter(minValue + (maxValue - minValue) * t)
        }
    }

    private enum class Page { HOME, SEARCH, MINE, SETTINGS }

    companion object {
        private val WANDERING_EARTH_BG = Identifier.fromNamespaceAndPath("liquidbounce", "textures/music/wandering_earth_bg.png")
        @Volatile private var bgLoadAttempted = false
        @Volatile private var bgTextureId: Identifier? = null

        private const val W = MusicPanelLayout.WIDTH
        private const val H = MusicPanelLayout.HEIGHT
        private const val RADIUS = MusicPanelLayout.RADIUS
        private const val STAGE_X = MusicPanelLayout.STAGE_X
        private const val STAGE_Y = MusicPanelLayout.STAGE_Y
        private const val STAGE_W = MusicPanelLayout.STAGE_W
        private const val STAGE_H = MusicPanelLayout.STAGE_H
        private const val COVER_X = MusicPanelLayout.COVER_X
        private const val COVER_Y = MusicPanelLayout.COVER_Y
        private const val COVER_SIZE = MusicPanelLayout.COVER_SIZE
        private const val TITLE_Y = MusicPanelLayout.TITLE_Y
        private const val TRACK_X = MusicPanelLayout.TRACK_X
        private const val TRACK_Y = MusicPanelLayout.TRACK_Y
        private const val TRACK_W = MusicPanelLayout.TRACK_W
        private const val VOLUME_X = MusicPanelLayout.VOLUME_X
        private const val VOLUME_Y = MusicPanelLayout.VOLUME_Y
        private const val VOLUME_W = MusicPanelLayout.VOLUME_W
        private const val DOCK_X = MusicPanelLayout.DOCK_X
        private const val DOCK_Y = MusicPanelLayout.DOCK_Y
        private const val DOCK_W = MusicPanelLayout.DOCK_W
        private const val DOCK_H = MusicPanelLayout.DOCK_H
        private const val TABS_X = MusicPanelLayout.TABS_X
        private const val TABS_Y = MusicPanelLayout.TABS_Y
        private const val TABS_W = MusicPanelLayout.TABS_W
        private const val TABS_H = MusicPanelLayout.TABS_H
        private const val DECK_X = MusicPanelLayout.DECK_X
        private const val DECK_Y = MusicPanelLayout.DECK_Y
        private const val DECK_W = MusicPanelLayout.DECK_W
        private const val DECK_H = MusicPanelLayout.DECK_H
        private const val CT_X = MusicPanelLayout.CONTENT_X
        private const val CT_Y = MusicPanelLayout.CONTENT_Y
        private const val CT_W = MusicPanelLayout.CONTENT_W
        private const val CT_H = MusicPanelLayout.CONTENT_H
        private const val ROW_PITCH = 64.0F

        private val PROVIDERS = arrayOf(MusicProvider.NETEASE, MusicProvider.KUGOU, MusicProvider.BILIBILI)
        private val PROVIDER_LABELS = arrayOf("网易云", "酷狗", "B站")
        private const val PROVIDER_PAD = 3.0F
        private const val PROVIDER_SEG_W = 66.0F
        private const val PROVIDER_TRACK_X = DOCK_X + 12.0F
        private const val PROVIDER_TRACK_Y = DOCK_Y + 10.0F
        private const val PROVIDER_TRACK_W = PROVIDER_SEG_W * 3.0F + PROVIDER_PAD * 2.0F
        private const val PROVIDER_TRACK_H = 36.0F

        private val HOT_TAGS_NETEASE = arrayOf("热门", "华语", "日系", "轻音乐", "电音", "欧美", "古风", "摇滚")
        private val HOT_TAGS_KUGOU = arrayOf("热歌", "华语", "DJ", "流行", "粤语", "治愈", "古风", "纯音乐")
        private val HOT_TAGS_BILIBILI = arrayOf("音乐现场", "Vocaloid", "翻唱", "BGM", "乐器演奏", "日系", "电音", "国风")

        private const val I_HOME = "\ue88a"
        private const val I_SEARCH = "\ue8b6"
        private const val I_PERSON = "\ue7fd"
        private const val I_SETTINGS = "\ue8b8"
        private const val I_PLAY = "\ue037"
        private const val I_PAUSE = "\ue034"
        private const val I_NEXT = "\ue044"
        private const val I_PREV = "\ue045"
        private const val I_REPEAT = "\ue040"
        private const val I_REPEAT_ONE = "\ue041"
        private const val I_SHUFFLE = "\ue043"
        private const val I_VOLUME = "\ue050"
        private const val I_VOLUME_OFF = "\ue04f"
        private const val I_CLOSE = "\ue5cd"
        private const val I_BACK = "\ue5c4"
        private const val I_REFRESH = "\ue5d5"
        private const val I_LYRICS = "\ue8d2"
        private const val I_MUSIC = "\ue405"
        private const val I_CHECK = "\ue5ca"
        private const val I_FAVORITE = "\ue87d"
        private const val I_FAVORITE_BORDER = "\ue87e"
        private const val I_ADD = "\ue145"
        private const val I_QUEUE = "\ue03b"

        /** Neutral veil laid over every 098 Gaussian-glass pane/tile to set its depth. */
        private val GLASS_VEIL: Int = 0xff0b1015.toInt()

        private val DISPLAY: Typeface.Style get() = MusicTypeface.DISPLAY
        private val SEARCH: Typeface.Style get() = MusicTypeface.SEARCH
        private val ROW: Typeface.Style get() = MusicTypeface.ROW
        private val ROW_SUB: Typeface.Style get() = MusicTypeface.ROW_SUB
        private val CARD_TITLE: Typeface.Style get() = MusicTypeface.CARD_TITLE

        /**
         * The Tablist expands the island surface with `Ease.EMPHASIZED` over 420 ms and fades its
         * content in with a small upward slide; the player window opens the same way so both gestures
         * feel like one interaction model. The matching collapse is Tablist's 280 ms `STANDARD`.
         */
        private val OPEN_CURVE = Ease.EMPHASIZED
        private val CLOSE_CURVE = Ease.STANDARD
        private const val OPEN_MS = 420.0F
        private const val CLOSE_MS = 280.0F


        /** Corner radius in the cached texture's own pixels, for the baked rounded mask. */
        private fun texRadius(imageSize: Int, displaySize: Float, displayRadius: Float): Int =
            if (displaySize <= 0.0F) 0 else (imageSize * displayRadius / displaySize).roundToInt()

        private fun duration(ms: Long): String {
            if (ms <= 0L) return "--:--"
            val seconds = ms / 1000L
            return String.format("%d:%02d", seconds / 60L, seconds % 60L)
        }

        /** `m:ss` for the transport clock, with a zero state instead of dashes. */
        private fun clock(ms: Long): String {
            val seconds = max(0L, ms) / 1000L
            return String.format("%d:%02d", seconds / 60L, seconds % 60L)
        }
    }
}
