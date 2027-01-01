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
package net.ccbluex.liquidbounce.render

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.liquidbounce.api.core.AsyncLazy
import net.ccbluex.liquidbounce.features.addon.AddonApi
import net.ccbluex.liquidbounce.render.engine.font.FontGlyphPageManager
import net.ccbluex.liquidbounce.utils.client.clientLogger
import net.ccbluex.liquidbounce.utils.io.createFont
import net.minecraft.util.Util
import net.minecraft.util.Util.OS.LINUX
import net.minecraft.util.Util.OS.OSX
import net.minecraft.util.Util.OS.WINDOWS
import okio.Buffer
import java.awt.Font
import java.io.File
import java.io.InputStream

@AddonApi
object FontManager {

    private val logger = clientLogger("FontManager")

    /**
     * As fallback, we can use a common font that is available on all systems.
     */
    private val COMMON_FONT by AsyncLazy {
        runCatching {
            when (Util.getPlatform()) {
                WINDOWS -> systemFont("Segoe UI")
                OSX -> systemFont("Helvetica")
                LINUX -> systemFont("DejaVu Sans")
                else -> systemFont("Arial")
            }
        }.onFailure { throwable ->
            logger.error("Failed to load common font.", throwable)
        }.getOrNull() ?: systemFont("Arial")
    }

    /**
     * Default font for displaying CJK (Chinese, Japanese, Korean) characters.
     */
    private val CJK_FONT by AsyncLazy {
        runCatching {
            when (Util.getPlatform()) {
                WINDOWS -> systemFont("Microsoft YaHei")
                OSX -> systemFont("PingFang SC")
                LINUX -> systemFont("Noto Sans CJK")
                else -> null // No default CJK font available
            }
        }.onFailure { throwable ->
            logger.error("Failed to load CJK font.", throwable)
        }.getOrNull()
    }

    /**
     * Embedded Chinese fallback, used only for glyphs absent from the selected LB font.
     * No dependence on Android's installed AWT system fonts or the active resource pack.
     */
    private val BUNDLED_CJK_FONT by AsyncLazy {
        runCatching {
            val stream = FontManager::class.java.getResourceAsStream(
                "/assets/liquidbounce/fonts/music-cjk-fallback.ttf"
            )
            if (stream == null) {
                logger.warn("Bundled Music CJK fallback font not found in classpath")
                null
            } else {
                val font = stream.createFont().deriveFont(DEFAULT_FONT_SIZE)
                FontFace("Music CJK Fallback", DEFAULT_FONT_SIZE).also { face ->
                    face.fillDerivedStyles(font)
                    logger.info("Loaded bundled Music CJK fallback font")
                }
            }
        }.onFailure { throwable ->
            logger.error("Failed to load bundled Music CJK fallback font", throwable)
        }.getOrNull()
    }

    /**
     * All font faces that are known to the font manager.
     */
    internal val fontFaces = Object2ObjectOpenHashMap<String, FontFace>(8).apply {
        put(COMMON_FONT.name, COMMON_FONT)
    }

    private suspend fun addFontFace(fontFace: FontFace) = withContext(Dispatchers.Main) {
        if (fontFaces.put(fontFace.name, fontFace) != null) {
            logger.warn("FontFace ${fontFace.name} already exists, previous one has been replaced")
        }
    }

    /**
     * The active font renderer that all text rendering will be based on.
     *
     * TODO: Replaces this with Module-based Font Selection
     */
    @JvmStatic
    val FONT_RENDERER
        get() = defaultFontFace.renderer

    private val defaultFontFace
        get() = fontFace("Inter Regular") ?: COMMON_FONT

    /**
     * Since our font renderer does not support dynamic font size changes,
     * we will use 43 as the default font size.
     */
    const val DEFAULT_FONT_SIZE: Float = 43f

    private var _glyphManager: FontGlyphPageManager? = null
    /**
     * The glyph manager that is responsible for managing the glyph pages.
     */
    val glyphManager: FontGlyphPageManager
        get() = requireNotNull(_glyphManager) { "Glyph manager was not initialized yet!" }

    /**
     * Returns the font by the given name.
     */
    fun fontFace(name: String) = fontFaces[name]

    internal fun createGlyphManager() {
        _glyphManager?.close()
        val bundledCjk = BUNDLED_CJK_FONT
        val registered = ObjectOpenHashSet(fontFaces.values)
        if (bundledCjk != null) registered.add(bundledCjk)
        _glyphManager = FontGlyphPageManager(
            registeredFonts = registered,
            primaryFace = defaultFontFace,
            fallbackFonts = listOfNotNull(bundledCjk, COMMON_FONT, CJK_FONT),
        )
    }

    internal fun closeGlyphManager() {
        _glyphManager?.close()
        _glyphManager = null
    }

    /**
     * Rebuilds the glyph pages from the currently registered faces.
     *
     * The native ClickGUI registers its bundled Inter faces after the initial load, and the glyph
     * manager snapshots the face set when it is created, so the pages have to be rebuilt for the new
     * faces to be rasterised. Doing it through [createGlyphManager] keeps the primary/fallback
     * selection logic in one place instead of duplicating it here.
     */
    fun rebuildGlyphManager() = createGlyphManager()

    /**
     * Registers bundled Inter font weights and Monospace under deterministic names so the native
     * ClickGUI and HUD typography matches the 043 web theme on every platform.
     */
    internal suspend fun registerBundledUiFonts() {
        suspend fun loadBundledFont(resourcePath: String): Font? = runCatching {
            FontManager::class.java.getResourceAsStream(resourcePath)?.use { stream ->
                stream.createFont().deriveFont(DEFAULT_FONT_SIZE)
            }
        }.onFailure {
            logger.error("Failed to load bundled UI font $resourcePath", it)
        }.getOrNull()

        val regular = loadBundledFont("/assets/liquidbounce/fonts/Inter-Regular.ttf")
        val medium = loadBundledFont("/assets/liquidbounce/fonts/Inter-Medium.ttf")
        val semiBold = loadBundledFont("/assets/liquidbounce/fonts/Inter-SemiBold.ttf")
        val bold = loadBundledFont("/assets/liquidbounce/fonts/Inter-Bold.ttf")

        suspend fun registerFace(name: String, plainFont: Font?, boldFont: Font?) {
            val base = plainFont ?: return
            val b = boldFont ?: base.deriveFont(Font.BOLD, DEFAULT_FONT_SIZE)
            val face = FontFace(name, DEFAULT_FONT_SIZE)
            face.fillStyle(base, Font.PLAIN)
            face.fillStyle(b, Font.BOLD)
            face.fillStyle(base.deriveFont(Font.ITALIC, DEFAULT_FONT_SIZE), Font.ITALIC)
            face.fillStyle(b.deriveFont(Font.ITALIC, DEFAULT_FONT_SIZE), Font.BOLD or Font.ITALIC)
            addFontFace(face)
        }

        registerFace("Inter Regular", regular, bold ?: semiBold)
        registerFace("Inter Medium", medium ?: regular, bold ?: semiBold)
        registerFace("Inter SemiBold", semiBold ?: bold ?: medium, bold)
        registerFace("Inter Bold", bold ?: semiBold, bold ?: semiBold)

        // EdMoonlight & Southside authentic display fonts
        registerFace("Jello Light", loadBundledFont("/assets/liquidbounce/fonts/moonlight/jello_light.ttf"), null)
        registerFace("Lumen Regular", loadBundledFont("/assets/liquidbounce/fonts/moonlight/lumen_regular.ttf"), null)
        registerFace("WQY", loadBundledFont("/assets/liquidbounce/fonts/moonlight/wqy.ttf"), null)
        registerFace("Surge Arial", loadBundledFont("/assets/liquidbounce/fonts/moonlight/arialb.ttf"), null)
        registerFace("Exhibition", loadBundledFont("/assets/liquidbounce/fonts/moonlight/exhibition.ttf"), null)
        val psReg = loadBundledFont("/assets/liquidbounce/fonts/moonlight/productsans_regular.ttf")
        val psBold = loadBundledFont("/assets/liquidbounce/fonts/moonlight/productsans_bold.ttf")
        registerFace("Product Sans", psReg, psBold)
        registerFace("SFUI", loadBundledFont("/assets/liquidbounce/fonts/moonlight/sfui.ttf"), null)
        registerFace("Minecraft Regular", loadBundledFont("/assets/liquidbounce/fonts/oneconfig/minecraft_regular.ttf"), null)

        // Jello-Next (Aetheris) authentic typography families & artistic display faces
        val gsReg = loadBundledFont("/assets/sigma/font/GoogleSans-Regular.ttf")
        val gsMed = loadBundledFont("/assets/sigma/font/GoogleSans-Medium.ttf")
        val gsBold = loadBundledFont("/assets/sigma/font/GoogleSans-Bold.ttf")
        registerFace("Jello GoogleSans Regular", gsReg, gsBold)
        registerFace("Jello GoogleSans Medium", gsMed ?: gsReg, gsBold)
        registerFace("Jello GoogleSans Bold", gsBold ?: gsMed, gsBold)

        val jkReg = loadBundledFont("/assets/sigma/font/Jakarta-Regular.ttf")
        val jkMed = loadBundledFont("/assets/sigma/font/Jakarta-Medium.ttf")
        val jkBold = loadBundledFont("/assets/sigma/font/Jakarta-Bold.ttf")
        registerFace("Jello Jakarta Regular", jkReg, jkBold)
        registerFace("Jello Jakarta Medium", jkMed ?: jkReg, jkBold)
        registerFace("Jello Jakarta Bold", jkBold ?: jkMed, jkBold)

        val rbReg = loadBundledFont("/assets/sigma/font/Roboto-Regular.ttf")
        val rbMed = loadBundledFont("/assets/sigma/font/Roboto-Medium.ttf")
        val rbBold = loadBundledFont("/assets/sigma/font/Roboto-Bold.ttf")
        registerFace("Jello Roboto Regular", rbReg, rbBold)
        registerFace("Jello Roboto Medium", rbMed ?: rbReg, rbBold)
        registerFace("Jello Roboto Bold", rbBold ?: rbMed, rbBold)

        val sfReg = loadBundledFont("/assets/sigma/font/SF-UI-Display-Regular.ttf")
        val sfMed = loadBundledFont("/assets/sigma/font/SF-UI-Display-Medium.ttf")
        val sfBold = loadBundledFont("/assets/sigma/font/SF-UI-Display-Bold.ttf")
        registerFace("Jello SFUI Regular", sfReg, sfBold)
        registerFace("Jello SFUI Medium", sfMed ?: sfReg, sfBold)
        registerFace("Jello SFUI Bold", sfBold ?: sfMed, sfBold)

        registerFace("Jello Artistic", loadBundledFont("/assets/sigma/font/visual_next_artistic.ttf"), null)
        registerFace("Jello Helvetica Light", loadBundledFont("/assets/sigma/font/helvetica-neue-light.ttf"), null)

        // Van Gogh Starry Night 3D Impasto GUI calligraphic EB Garamond 12 Italic & Roman faces
        val vgItalic = loadBundledFont("/assets/liquidbounce/fonts/EBGaramond12-Italic.ttf")
        val vgRoman = loadBundledFont("/assets/liquidbounce/fonts/EBGaramond12-Regular.ttf")
        if (vgItalic != null) {
            val face = FontFace("VanGogh Serif", DEFAULT_FONT_SIZE)
            face.fillStyle(vgItalic, Font.PLAIN)
            face.fillStyle(vgRoman ?: vgItalic.deriveFont(Font.BOLD, DEFAULT_FONT_SIZE), Font.BOLD)
            face.fillStyle(vgItalic, Font.ITALIC)
            face.fillStyle(vgItalic.deriveFont(Font.BOLD, DEFAULT_FONT_SIZE), Font.BOLD or Font.ITALIC)
            addFontFace(face)
        }
        if (vgRoman != null) {
            val romanFace = FontFace("VanGogh Serif Roman", DEFAULT_FONT_SIZE)
            romanFace.fillStyle(vgRoman, Font.PLAIN)
            romanFace.fillStyle(vgRoman.deriveFont(Font.BOLD, DEFAULT_FONT_SIZE), Font.BOLD)
            romanFace.fillStyle(vgItalic ?: vgRoman.deriveFont(Font.ITALIC, DEFAULT_FONT_SIZE), Font.ITALIC)
            romanFace.fillStyle(
                (vgItalic ?: vgRoman).deriveFont(Font.BOLD, DEFAULT_FONT_SIZE),
                Font.BOLD or Font.ITALIC,
            )
            addFontFace(romanFace)
        }

        runCatching {
            addFontFace(systemFont("Monospace"))
        }.onFailure {
            logger.warn("Failed to register Monospace system font", it)
        }
    }

    internal suspend fun queueFontFromFile(file: File) {
        try {
            if (!file.exists()) {
                logger.warn("Font file ${file.absolutePath} does not exist.")
                return
            }

            if (!file.extension.equals("ttf", ignoreCase = true)) {
                logger.warn("Font file ${file.absolutePath} is not a TrueType font.")
                return
            }

            val source = FontFace.Source.LocalFile(file)
            if (loadedOrNull(source) != null) {
                logger.warn("Font file ${file.absolutePath} is already loaded.")
                return
            }

            val font = file.createFont().deriveFont(DEFAULT_FONT_SIZE)

            // Name will consist of the font name and family. This makes it possible
            // to select the different styles of the font.
            val fontFace = FontFace(font.name, DEFAULT_FONT_SIZE, source)
            fontFace.fillDerivedStyles(font)
            addFontFace(fontFace)
        } catch (e: Exception) {
            logger.warn("Failed to load font from file ${file.absolutePath}", e)
        }
    }

    /**
     * Read and close the [stream] as font
     */
    suspend fun queueFontFromStream(stream: InputStream): Boolean {
        val buffer = Buffer()
        stream.use(buffer::readFrom)
        return queueFontFromBuffer(buffer)
    }

    suspend fun queueFontFromBuffer(buffer: Buffer): Boolean {
        val source = FontFace.Source.InMemory(buffer.sha256())
        if (loadedOrNull(source) != null) {
            logger.info("Skipping a font that is already loaded.")
            return false
        }

        val font = buffer.inputStream().createFont().deriveFont(DEFAULT_FONT_SIZE)
        val fontFace = FontFace(font.name, DEFAULT_FONT_SIZE, source)
        fontFace.fillDerivedStyles(font)
        addFontFace(fontFace)
        return true
    }

    private suspend fun systemFont(name: String): FontFace {
        val source = FontFace.Source.System(name)
        // Skip loaded check to prevent class init error
        val fontFace = FontFace(name, DEFAULT_FONT_SIZE, source)

        for (style in 0..3) {
            val font = Font(name, style, DEFAULT_FONT_SIZE.toInt())
            fontFace.fillStyle(font, style)
        }

        return fontFace
    }

    private fun loadedOrNull(source: FontFace.Source): FontFace? =
        fontFaces.values.firstOrNull { it.source == source }

}
