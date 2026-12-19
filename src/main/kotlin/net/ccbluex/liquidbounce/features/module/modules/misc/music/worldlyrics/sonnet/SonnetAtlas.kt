/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.render.Typeface
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.font.FontRenderContext
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.util.function.Supplier
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class SonnetGlyphStyle {
    /** Weight ~700 bold crisp fill for support/HUD/subtitle glyphs. */
    REGULAR,
    /** Weight ~900 stroke-fattened extra-bold fill for hero / semi-hero glyphs. */
    HEAVY,
    /** True hollow vector stroke outline for giant decorative echoes & semi-hero ghosts. */
    OUTLINE,
    /** Separable 2-pass Gaussian blur halo for luminous drop-shadow & beat flares. */
    GLOW,
    /** Crisp technical monospace for HUD badges, timecodes, and credits. */
    MONO,
}

data class SonnetAtlasRegion(
    val u0: Float,
    val v0: Float,
    val u1: Float,
    val v1: Float,
    /** Logical bearing/size normalized to 1.0px fontSize (multiply by desired fontSize). */
    val normOffX: Float,
    val normOffY: Float,
    val normWidth: Float,
    val normHeight: Float,
    val normAdvance: Float,
    val isEmpty: Boolean = false,
)

/**
 * Unified 2048x2048 linear-filtered RGBA [DynamicTexture] atlas for the Sonnet visualizer.
 *
 * All pixels store `(alpha << 24) | 0x00FFFFFF` (straight-alpha white coverage) so bilinear
 * sampling never creates dark fringes on transparent glyph/AA edges. A single texture bind
 * covers procedural AA shapes, radial glow discs, film grain, halftone dots, vignette, and
 * all 5 glyph styles across CJK, Kana, Hangul, Latin, and musical symbols.
 */
object SonnetAtlas {

    const val ATLAS_SIZE = 2048
    private const val INV_SIZE = 1.0f / ATLAS_SIZE
    private const val PROCEDURAL_BAND_H = 76
    private const val RASTER_PX = 84f
    private const val GLOW_RASTER_PX = 52f
    private const val MONO_RASTER_PX = 42f
    private const val GLYPH_PAD = 4
    private const val GLOW_RADIUS = 9

    private val TEX_ID: Identifier = Identifier.fromNamespaceAndPath("liquidbounce", "music/sonnet_atlas")

    // Reserved procedural UV slots inside y = [0, PROCEDURAL_BAND_H).
    val WHITE_U = 8.0f * INV_SIZE
    val WHITE_V = 8.0f * INV_SIZE

    val STROKE_U0 = 24.0f * INV_SIZE
    val STROKE_U1 = 32.0f * INV_SIZE
    val STROKE_V0 = 2.5f * INV_SIZE
    val STROKE_V1 = 17.5f * INV_SIZE

    val GLOW_U0 = 40.5f * INV_SIZE
    val GLOW_V0 = 2.5f * INV_SIZE
    val GLOW_U1 = 103.5f * INV_SIZE
    val GLOW_V1 = 65.5f * INV_SIZE

    val GRAIN_U0 = 112.5f * INV_SIZE
    val GRAIN_V0 = 2.5f * INV_SIZE
    val GRAIN_U1 = 175.5f * INV_SIZE
    val GRAIN_V1 = 65.5f * INV_SIZE

    val HALFTONE_U0 = 184.5f * INV_SIZE
    val HALFTONE_V0 = 2.5f * INV_SIZE
    val HALFTONE_U1 = 247.5f * INV_SIZE
    val HALFTONE_V1 = 65.5f * INV_SIZE

    val VIGNETTE_U0 = 256.5f * INV_SIZE
    val VIGNETTE_V0 = 2.5f * INV_SIZE
    val VIGNETTE_U1 = 319.5f * INV_SIZE
    val VIGNETTE_V1 = 65.5f * INV_SIZE

    private var image: NativeImage? = null
    private var texture: DynamicTexture? = null
    private var dirty = false
    private var full = false
    private var penX = 2
    private var penY = PROCEDURAL_BAND_H
    private var rowH = 0
    private var frameResetPending = false

    private val glyphCache = HashMap<Long, SonnetAtlasRegion>(2048)
    private val multiCharCache = HashMap<String, SonnetAtlasRegion>(128)
    private val advanceCache = HashMap<String, Float>(2048)

    private val measureFrc = FontRenderContext(AffineTransform(), true, true)

    private val baseFont: Font by lazy { loadBundledFont() }
    private val fallbackSansFont: Font by lazy { Font(Font.SANS_SERIF, Font.BOLD, 16) }
    private val monoFont: Font by lazy { Font(Font.MONOSPACED, Font.BOLD, 16) }
    private val symbolFallbackFont: Font by lazy { Font(Font.SERIF, Font.PLAIN, 16) }

    private val regularRasterFont: Font by lazy { baseFont.deriveFont(Font.BOLD, RASTER_PX) }
    private val heavyRasterFont: Font by lazy { baseFont.deriveFont(Font.BOLD, RASTER_PX) }
    private val glowRasterFont: Font by lazy { baseFont.deriveFont(Font.BOLD, GLOW_RASTER_PX) }
    private val monoRasterFont: Font by lazy { monoFont.deriveFont(Font.BOLD, MONO_RASTER_PX) }

    private fun loadBundledFont(): Font {
        return try {
            val stream = SonnetAtlas::class.java.getResourceAsStream(Typeface.BUNDLED_FONT)
            if (stream != null) {
                stream.use { Font.createFont(Font.TRUETYPE_FONT, it) }
            } else {
                logger.warn("[Music/Sonnet] Bundled font missing at ${Typeface.BUNDLED_FONT}, using SansSerif")
                Font(Font.SANS_SERIF, Font.BOLD, 16)
            }
        } catch (t: Throwable) {
            logger.warn("[Music/Sonnet] Failed to load bundled font, falling back to SansSerif", t)
            Font(Font.SANS_SERIF, Font.BOLD, 16)
        }
    }

    private fun pickFontFor(text: String, style: SonnetGlyphStyle, sizePx: Float): Font {
        val preferred = when (style) {
            SonnetGlyphStyle.MONO -> if (sizePx == MONO_RASTER_PX) monoRasterFont else monoFont.deriveFont(Font.BOLD, sizePx)
            SonnetGlyphStyle.GLOW -> if (sizePx == GLOW_RASTER_PX) glowRasterFont else baseFont.deriveFont(Font.BOLD, sizePx)
            SonnetGlyphStyle.HEAVY -> if (sizePx == RASTER_PX) heavyRasterFont else baseFont.deriveFont(Font.BOLD, sizePx)
            else -> if (sizePx == RASTER_PX) regularRasterFont else baseFont.deriveFont(Font.BOLD, sizePx)
        }
        if (preferred.canDisplayUpTo(text) == -1) return preferred
        if (baseFont.canDisplayUpTo(text) == -1) return baseFont.deriveFont(Font.BOLD, sizePx)
        if (fallbackSansFont.canDisplayUpTo(text) == -1) return fallbackSansFont.deriveFont(Font.BOLD, sizePx)
        if (symbolFallbackFont.canDisplayUpTo(text) == -1) return symbolFallbackFont.deriveFont(Font.PLAIN, sizePx)
        return preferred
    }

    /** Ensures the GPU texture exists and flushes any pending full-atlas reset safely between frames. */
    fun beginFrame() {
        ensureTexture()
        if (frameResetPending) {
            clearGlyphShelf()
            frameResetPending = false
        }
    }

    /** Uploads any newly rasterized glyphs once per frame right before drawing. */
    fun flushAndGetTexture(): DynamicTexture? {
        val tex = ensureTexture()
        if (dirty && tex != null) {
            tex.upload()
            dirty = false
        }
        return tex
    }

    private fun ensureTexture(): DynamicTexture? {
        texture?.let { return it }
        val page = NativeImage(ATLAS_SIZE, ATLAS_SIZE, true)
        fillTransparentWhite(page, 0, 0, ATLAS_SIZE, ATLAS_SIZE)
        writeProceduralSprites(page)
        image = page
        return try {
            val tex = object : DynamicTexture(Supplier { "Sonnet Visualizer Atlas" }, page) {
                init {
                    sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
                }
            }
            mc.textureManager.register(TEX_ID, tex)
            tex.upload()
            texture = tex
            dirty = false
            tex
        } catch (t: Throwable) {
            logger.warn("[Music/Sonnet] Could not register Sonnet atlas", t)
            null
        }
    }

    private fun clearGlyphShelf() {
        val page = image ?: return
        glyphCache.clear()
        multiCharCache.clear()
        penX = 2
        penY = PROCEDURAL_BAND_H
        rowH = 0
        full = false
        fillTransparentWhite(page, 0, PROCEDURAL_BAND_H, ATLAS_SIZE, ATLAS_SIZE - PROCEDURAL_BAND_H)
        dirty = true
    }

    private fun fillTransparentWhite(page: NativeImage, x0: Int, y0: Int, w: Int, h: Int) {
        for (y in y0 until y0 + h) {
            for (x in x0 until x0 + w) {
                page.setPixel(x, y, 0x00FFFFFF)
            }
        }
    }

    private fun writeProceduralSprites(page: NativeImage) {
        // 1. Solid white patch (2..14, 2..14)
        for (y in 2 until 14) {
            for (x in 2 until 14) {
                page.setPixel(x, y, 0xFFFFFFFF.toInt())
            }
        }

        // 2. Smooth vertical AA stroke ramp (20..36, 2..18)
        for (dy in 0 until 16) {
            val a = when {
                dy == 0 || dy == 15 -> 0
                dy == 1 || dy == 14 -> 110
                dy == 2 || dy == 13 -> 225
                else -> 255
            }
            val px = (a shl 24) or 0x00FFFFFF
            for (dx in 0 until 16) {
                page.setPixel(20 + dx, 2 + dy, px)
            }
        }

        // 3. 64x64 radial Gaussian glow disc (40..104, 2..66)
        for (dy in 0 until 64) {
            val ny = (dy - 31.5) / 30.5
            for (dx in 0 until 64) {
                val nx = (dx - 31.5) / 30.5
                val r = sqrt(nx * nx + ny * ny)
                val alpha = if (r >= 1.0) {
                    0
                } else {
                    val g = exp(-r * r * 4.2) * (1.0 - r * r)
                    (g * 255.0).toInt().coerceIn(0, 255)
                }
                page.setPixel(40 + dx, 2 + dy, (alpha shl 24) or 0x00FFFFFF)
            }
        }

        // 4. 64x64 monochrome film grain pattern (112..176, 2..66)
        for (dy in 0 until 64) {
            for (dx in 0 until 64) {
                val h = SonnetRandom.hash01(0x504E4554L, dy * 64 + dx)
                val v = ((h - 0.5) * 2.0)
                // Only bright specks stored as coverage; callers draw both light and dark tiled passes.
                val alpha = (abs01(v) * 255.0).toInt().coerceIn(0, 255)
                page.setPixel(112 + dx, 2 + dy, (alpha shl 24) or 0x00FFFFFF)
            }
        }

        // 5. 64x64 halftone 45-degree dot screen (184..248, 2..66)
        val cell = 8.0
        val ang = PI * 0.25
        val ca = cos(ang)
        val sa = sin(ang)
        for (dy in 0 until 64) {
            for (dx in 0 until 64) {
                val rx = dx * ca - dy * sa
                val ry = dx * sa + dy * ca
                val fx = ((rx % cell) + cell) % cell - cell * 0.5
                val fy = ((ry % cell) + cell) % cell - cell * 0.5
                val d = hypot(fx, fy) / (cell * 0.42)
                val alpha = ((1.0 - SonnetMotion.smoothstep(0.45, 0.95, d)) * 255.0).toInt().coerceIn(0, 255)
                page.setPixel(184 + dx, 2 + dy, (alpha shl 24) or 0x00FFFFFF)
            }
        }

        // 6. 64x64 soft radial edge vignette (256..320, 2..66)
        for (dy in 0 until 64) {
            val ny = (dy - 31.5) / 31.5
            for (dx in 0 until 64) {
                val nx = (dx - 31.5) / 31.5
                val r = sqrt(nx * nx + ny * ny)
                val v = SonnetMotion.smoothstep(0.42, 1.32, r)
                val alpha = (v * 255.0).toInt().coerceIn(0, 255)
                page.setPixel(256 + dx, 2 + dy, (alpha shl 24) or 0x00FFFFFF)
            }
        }
    }

    private fun abs01(v: Double): Double = if (v < 0.0) -v else v

    /** Lightweight CPU-only width measurement (no atlas allocation). */
    fun measureText(text: String, fontSize: Double, isHeavy: Boolean, isMono: Boolean = false): Double {
        if (text.isEmpty() || fontSize <= 0.0) return 0.0
        if (text.contains('\n')) {
            return text.split('\n').maxOfOrNull { measureText(it, fontSize, isHeavy, isMono) } ?: 0.0
        }
        val key = (if (isMono) "M:" else if (isHeavy) "H:" else "R:") + text
        val norm = advanceCache.getOrPut(key) {
            val style = when {
                isMono -> SonnetGlyphStyle.MONO
                isHeavy -> SonnetGlyphStyle.HEAVY
                else -> SonnetGlyphStyle.REGULAR
            }
            val refPx = 64f
            val f = pickFontFor(text, style, refPx)
            val bounds = f.getStringBounds(text, measureFrc)
            val heavyPad = if (isHeavy) 0.045f * max(1, text.length) else 0f
            (bounds.width.toFloat() / refPx) + heavyPad
        }
        return norm * fontSize
    }

    /** Returns (rasterizing lazily if needed) an atlas region for a single grapheme cluster. */
    fun getGlyph(grapheme: String, style: SonnetGlyphStyle): SonnetAtlasRegion {
        if (grapheme.isEmpty() || grapheme.isBlank()) {
            val adv = if (grapheme.isEmpty()) 0f else 0.34f * grapheme.length
            return SonnetAtlasRegion(WHITE_U, WHITE_V, WHITE_U, WHITE_V, 0f, 0f, 0f, 0f, adv, isEmpty = true)
        }
        if (grapheme.length == 1) {
            val key = (style.ordinal.toLong() shl 24) or (grapheme[0].code.toLong() and 0xFFFFFFL)
            glyphCache[key]?.let { return it }
            val created = rasterizeGlyph(grapheme, style)
            if (!full) glyphCache[key] = created
            return created
        }
        val sKey = "${style.ordinal}:$grapheme"
        multiCharCache[sKey]?.let { return it }
        val created = rasterizeGlyph(grapheme, style)
        if (!full) multiCharCache[sKey] = created
        return created
    }

    private fun rasterizeGlyph(grapheme: String, style: SonnetGlyphStyle): SonnetAtlasRegion {
        val page = image ?: run {
            ensureTexture()
            image
        } ?: return emptyAdvance(grapheme, style)

        val rasterPx = when (style) {
            SonnetGlyphStyle.GLOW -> GLOW_RASTER_PX
            SonnetGlyphStyle.MONO -> MONO_RASTER_PX
            else -> RASTER_PX
        }
        val font = pickFontFor(grapheme, style, rasterPx)
        val gv = font.createGlyphVector(measureFrc, grapheme)
        val visual = gv.visualBounds
        val metrics = font.getLineMetrics(grapheme, measureFrc)
        val logicalAdv = gv.logicalBounds.width.toFloat().let {
            if (style == SonnetGlyphStyle.HEAVY) it + rasterPx * 0.04f else it
        }

        if (visual.width <= 0.1 || visual.height <= 0.1) {
            return SonnetAtlasRegion(WHITE_U, WHITE_V, WHITE_U, WHITE_V, 0f, 0f, 0f, 0f, logicalAdv / rasterPx, isEmpty = true)
        }

        val strokeExtra = when (style) {
            SonnetGlyphStyle.HEAVY -> ceil(rasterPx * 0.045f).toInt() + 2
            SonnetGlyphStyle.OUTLINE -> ceil(rasterPx * 0.032f).toInt() + 2
            SonnetGlyphStyle.GLOW -> GLOW_RADIUS + 3
            else -> 2
        }
        val pad = GLYPH_PAD + strokeExtra
        val minX = floor(visual.minX).toInt() - pad
        val minY = floor(visual.minY).toInt() - pad
        val maxX = ceil(visual.maxX).toInt() + pad
        val maxY = ceil(visual.maxY).toInt() + pad
        val bw = (maxX - minX).coerceIn(4, 384)
        val bh = (maxY - minY).coerceIn(4, 384)

        val slot = allocate(bw, bh) ?: run {
            frameResetPending = true
            return emptyAdvance(grapheme, style)
        }

        val buf = BufferedImage(bw, bh, BufferedImage.TYPE_INT_ARGB)
        val g2: Graphics2D = buf.createGraphics()
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
            g2.color = Color.WHITE

            val ox = -minX.toFloat()
            val oy = -minY.toFloat()
            when (style) {
                SonnetGlyphStyle.REGULAR, SonnetGlyphStyle.MONO -> {
                    g2.font = font
                    g2.drawGlyphVector(gv, ox, oy)
                }
                SonnetGlyphStyle.HEAVY -> {
                    val shape = gv.getOutline(ox, oy)
                    g2.fill(shape)
                    g2.stroke = BasicStroke(rasterPx * 0.038f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    g2.draw(shape)
                }
                SonnetGlyphStyle.OUTLINE -> {
                    val shape = gv.getOutline(ox, oy)
                    g2.stroke = BasicStroke(max(1.8f, rasterPx * 0.028f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    g2.draw(shape)
                }
                SonnetGlyphStyle.GLOW -> {
                    val shape = gv.getOutline(ox, oy)
                    g2.fill(shape)
                    g2.stroke = BasicStroke(rasterPx * 0.042f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    g2.draw(shape)
                }
            }
        } finally {
            g2.dispose()
        }

        val pixels = (buf.raster.dataBuffer as DataBufferInt).data
        val alphaBuf = FloatArray(bw * bh) { ((pixels[it] ushr 24) and 0xFF) / 255f }
        val finalAlpha = if (style == SonnetGlyphStyle.GLOW) {
            gaussianBlur2Pass(alphaBuf, bw, bh, GLOW_RADIUS)
        } else {
            alphaBuf
        }

        val sx = slot[0]
        val sy = slot[1]
        for (dy in 0 until bh) {
            val rowOff = dy * bw
            for (dx in 0 until bw) {
                val a = (finalAlpha[rowOff + dx] * 255f).toInt().coerceIn(0, 255)
                page.setPixel(sx + dx, sy + dy, (a shl 24) or 0x00FFFFFF)
            }
        }
        dirty = true

        // Center-relative offsets matching PixiJS anchor(0.5, 0.5) on a glyph's visual/em box.
        val emMidY = (metrics.descent - metrics.ascent) * 0.5f
        val centerX = logicalAdv * 0.5f
        val normOffX = (minX - centerX) / rasterPx
        val normOffY = (minY - emMidY) / rasterPx

        return SonnetAtlasRegion(
            u0 = (sx + 0.5f) * INV_SIZE,
            v0 = (sy + 0.5f) * INV_SIZE,
            u1 = (sx + bw - 0.5f) * INV_SIZE,
            v1 = (sy + bh - 0.5f) * INV_SIZE,
            normOffX = normOffX,
            normOffY = normOffY,
            normWidth = bw / rasterPx,
            normHeight = bh / rasterPx,
            normAdvance = logicalAdv / rasterPx,
            isEmpty = false,
        )
    }

    private fun emptyAdvance(grapheme: String, style: SonnetGlyphStyle): SonnetAtlasRegion {
        val adv = measureText(grapheme, 1.0, style == SonnetGlyphStyle.HEAVY, style == SonnetGlyphStyle.MONO).toFloat()
        return SonnetAtlasRegion(WHITE_U, WHITE_V, WHITE_U, WHITE_V, 0f, 0f, 0f, 0f, adv, isEmpty = true)
    }

    private fun allocate(w: Int, h: Int): IntArray? {
        if (full) return null
        val aw = (w + 3) and 3.inv()
        val ah = (h + 3) and 3.inv()
        if (penX + aw > ATLAS_SIZE - 2) {
            penX = 2
            penY += rowH + 2
            rowH = 0
        }
        if (penY + ah > ATLAS_SIZE - 2) {
            full = true
            return null
        }
        val out = intArrayOf(penX, penY)
        penX += aw + 2
        rowH = max(rowH, ah)
        return out
    }

    private fun gaussianBlur2Pass(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val sigma = max(1.0, radius * 0.48)
        val kernel = FloatArray(radius * 2 + 1)
        var sum = 0.0
        for (i in -radius..radius) {
            val v = exp(-(i * i) / (2.0 * sigma * sigma))
            kernel[i + radius] = v.toFloat()
            sum += v
        }
        val inv = (1.0 / sum).toFloat()
        for (i in kernel.indices) kernel[i] *= inv

        val tmp = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var acc = 0f
                for (k in -radius..radius) {
                    val xx = (x + k).coerceIn(0, w - 1)
                    acc += src[row + xx] * kernel[k + radius]
                }
                tmp[row + x] = acc
            }
        }
        val dst = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var acc = 0f
                for (k in -radius..radius) {
                    val yy = (y + k).coerceIn(0, h - 1)
                    acc += tmp[yy * w + x] * kernel[k + radius]
                }
                dst[row + x] = min(1.0f, acc * 1.45f)
            }
        }
        return dst
    }

    /** Resets cached measurement tables (safe to call on shutdown/reload). */
    fun clearMetrics() {
        advanceCache.clear()
    }

    /** Releases the GPU atlas texture and resets all cached glyph shelves. */
    fun release() {
        val tex = texture
        if (tex != null) {
            runCatching { mc.textureManager.release(TEX_ID) }
                .onFailure { runCatching { tex.close() } }
        }
        texture = null
        image = null
        dirty = false
        full = false
        frameResetPending = false
        penX = 2
        penY = PROCEDURAL_BAND_H
        rowH = 0
        glyphCache.clear()
        multiCharCache.clear()
        advanceCache.clear()
    }
}
