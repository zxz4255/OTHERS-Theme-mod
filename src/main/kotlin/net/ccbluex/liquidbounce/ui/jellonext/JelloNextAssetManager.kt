@file:Suppress("TooManyFunctions", "MagicNumber", "NestedBlockDepth", "LoopWithTooManyJumpStatements")

package net.ccbluex.liquidbounce.ui.jellonext

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.render.toNativeImage
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Unified Jello-Next asset loader & GPU texture cache:
 * - Cleaned Morandi-graded Kessoku Band standees, 2x Bicubic feathered ClickGUI busts, & circular avatars
 * - Built-in & custom Main Menu wallpapers (+ GIF wallpapers), dominant Morandi hue extraction, & pre-blurred glass backdrop
 * - Multi-frame animated Bocchi / Kessoku Band / Chibi GIF clips with dominant RGB extraction for Figure-2 glass rims
 */
object JelloNextAssetManager {

    private const val NAMESPACE = "liquidbounce"
    private val texCounter = AtomicInteger(1)
    private val mainThreadUploads = ConcurrentLinkedQueue<() -> Unit>()

    private val workerPool = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "JelloNext-Asset-Worker").apply { isDaemon = true }
    }

    class UploadedTexture(
        val id: Identifier,
        val texture: DynamicTexture,
        val width: Int,
        val height: Int,
    ) {
        val textureSetup: TextureSetup
            get() = TextureSetup.singleTexture(texture.textureView, texture.sampler)

        fun close() {
            runCatching { mc.textureManager.release(id) }
            runCatching { texture.close() }
        }
    }

    private fun uploadBufferedImage(label: String, img: BufferedImage): UploadedTexture {
        val w = max(1, img.width)
        val h = max(1, img.height)
        val native = img.toNativeImage()
        val id = Identifier.fromNamespaceAndPath(NAMESPACE, "jellonext/tex_${texCounter.getAndIncrement()}")
        val dyn = object : DynamicTexture({ label }, native) {
            init {
                sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            }
        }
        mc.textureManager.register(id, dyn)
        dyn.upload()
        return UploadedTexture(id, dyn, w, h)
    }

    /** Pumps pending main-thread GPU texture uploads (call once per HUD/Screen render frame). */
    fun pumpUploads(maxPerFrame: Int = 6) {
        var count = 0
        while (count < maxPerFrame) {
            val task = mainThreadUploads.poll() ?: break
            runCatching { task() }.onFailure { logger.warn("[JelloNext] Texture upload failed", it) }
            count++
        }
    }

    private fun openSigmaAsset(subPath: String): InputStream? {
        val clean = subPath.trimStart('/')
        return JelloNextAssetManager::class.java.getResourceAsStream("/assets/sigma/$clean")
    }

    // =========================================================================
    // 1. Kessoku Band Character Standees & Feathered ClickGUI Busts
    // =========================================================================

    enum class Character(
        val id: String,
        val displayName: String,
        val resourcePath: String,
        val signatureHue: Float,
    ) {
        BOCCHI("bocchi", "Hitori Gotoh", "jello/menu/standees/bocchi.png", 0.94f),
        NIJIKA("nijika", "Nijika Ijichi", "jello/menu/standees/nijika.png", 0.13f),
        RYO("ryo", "Ryo Yamada", "jello/menu/standees/ryo.png", 0.60f),
        KITA("kita", "Ikuyo Kita", "jello/menu/standees/kita.png", 0.98f);
    }

    class StandeeTextures(
        val fullStandee: UploadedTexture,
        val featheredBust: UploadedTexture,
        val circularAvatar: UploadedTexture,
    )

    private val standeeCache = ConcurrentHashMap<Character, StandeeTextures>()
    @Volatile
    private var standeesRequested = false

    fun ensureStandeesLoaded() {
        if (standeesRequested) return
        standeesRequested = true
        workerPool.submit {
            for (ch in Character.entries) {
                runCatching {
                    openSigmaAsset(ch.resourcePath)?.use { ins ->
                        val raw = ImageIO.read(ins) ?: return@use
                        val cleaned = cleanRimAndHarmonize(raw)
                        val bust = buildFeatheredUpperBust(cleaned)
                        val avatar = buildCircularAvatar(cleaned, 192)
                        mainThreadUploads.add {
                            val fullTex = uploadBufferedImage("Standee-${ch.id}", cleaned)
                            val bustTex = uploadBufferedImage("Bust-${ch.id}", bust)
                            val avatarTex = uploadBufferedImage("Avatar-${ch.id}", avatar)
                            standeeCache[ch] = StandeeTextures(fullTex, bustTex, avatarTex)
                        }
                    }
                }.onFailure { logger.warn("[JelloNext] Failed decoding standee ${ch.id}", it) }
            }
        }
    }

    fun getStandee(ch: Character?): StandeeTextures? {
        ensureStandeesLoaded()
        return if (ch == null) null else standeeCache[ch]
    }

    fun resolveStandeeCharacter(): Character? {
        val mode = JelloNextPalette.standeeMode
        if (mode.equals("Off", ignoreCase = true)) return null
        return when (mode.lowercase(Locale.ROOT)) {
            "bocchi" -> Character.BOCCHI
            "nijika" -> Character.NIJIKA
            "ryo" -> Character.RYO
            "kita" -> Character.KITA
            else -> resolveForPalette(JelloNextPalette.activePalette())
        }
    }

    fun resolveForPalette(pal: JelloNextPalette.ClientColorPalette): Character = when (pal) {
        JelloNextPalette.ClientColorPalette.DUSTY_ROSE -> Character.BOCCHI
        JelloNextPalette.ClientColorPalette.WARM_SAND,
        JelloNextPalette.ClientColorPalette.SAGE_MOSS -> Character.NIJIKA
        JelloNextPalette.ClientColorPalette.MIST_SLATE,
        JelloNextPalette.ClientColorPalette.ASH_LAVENDER -> Character.RYO
        JelloNextPalette.ClientColorPalette.TITANIUM_MONO -> Character.KITA
        JelloNextPalette.ClientColorPalette.WALLPAPER_AUTO -> activePresetCharacter()
    }

    private fun isStickerBorderRim(r: Int, g: Int, b: Int, a: Int, hsb: FloatArray): Boolean {
        if (a < 22) return true
        Color.RGBtoHSB(r, g, b, hsb)
        val h = hsb[0]
        val s = hsb[1]
        val v = hsb[2]
        if (s < 0.14f && v > 0.89f) return true
        val neonYellow = h in 0.12f..0.24f && s > 0.56f && v > 0.80f
        val neonCyan = h in 0.45f..0.59f && s > 0.52f && v > 0.76f
        val neonMagenta = (h >= 0.80f || h <= 0.03f) && s > 0.62f && v > 0.80f
        return neonYellow || neonCyan || neonMagenta
    }

    private fun cleanRimAndHarmonize(src: BufferedImage): BufferedImage {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getRGB(0, 0, w, h, px, 0, w)

        val stripped = BooleanArray(w * h)
        val queue = ArrayDeque<Int>(w * 4)
        val hsb = FloatArray(3)

        fun trySeed(x: Int, y: Int) {
            val idx = y * w + x
            if (stripped[idx]) return
            val c = px[idx]
            val a = (c ushr 24) and 0xFF
            if (a < 22 || isStickerBorderRim((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF, a, hsb)) {
                stripped[idx] = true
                queue.add(idx)
            }
        }

        for (x in 0 until w) {
            trySeed(x, 0)
            trySeed(x, h - 1)
        }
        for (y in 0 until h) {
            trySeed(0, y)
            trySeed(w - 1, y)
        }

        val dx = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
        val dy = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
        while (queue.isNotEmpty()) {
            val cur = queue.poll()
            val cx = cur % w
            val cy = cur / w
            for (d in 0 until 8) {
                val nx = cx + dx[d]
                val ny = cy + dy[d]
                if (nx !in 0 until w || ny !in 0 until h) continue
                val nIdx = ny * w + nx
                if (stripped[nIdx]) continue
                val c = px[nIdx]
                val a = (c ushr 24) and 0xFF
                if (isStickerBorderRim((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF, a, hsb)) {
                    stripped[nIdx] = true
                    queue.add(nIdx)
                }
            }
        }

        for (i in px.indices) {
            if (stripped[i]) px[i] = 0
        }

        val origAlpha = IntArray(w * h) { (px[it] ushr 24) and 0xFF }
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                val a = origAlpha[idx]
                if (a == 0) continue
                var emptyNeighbors = 0
                for (d in 0 until 8) {
                    if (origAlpha[(y + dy[d]) * w + (x + dx[d])] == 0) emptyNeighbors++
                }
                val newA = if (emptyNeighbors > 0) (a * (8 - emptyNeighbors * 0.85f) / 8.0f).roundToInt().coerceIn(0, 255) else a
                val c = px[idx]
                var r = (c shr 16) and 0xFF
                var g = (c shr 8) and 0xFF
                var b = c and 0xFF
                Color.RGBtoHSB(r, g, b, hsb)
                val mutedS = hsb[1] * (0.76f - 0.10f * hsb[1])
                val softV = min(0.95f, hsb[2] * 0.96f + 0.015f)
                val graded = Color.HSBtoRGB(hsb[0], mutedS.coerceIn(0f, 1f), softV.coerceIn(0f, 1f))
                r = (((graded shr 16) and 0xFF) * 0.96f + 19f * 0.04f).roundToInt().coerceIn(0, 255)
                g = (((graded shr 8) and 0xFF) * 0.96f + 20f * 0.04f).roundToInt().coerceIn(0, 255)
                b = ((graded and 0xFF) * 0.96f + 23f * 0.04f).roundToInt().coerceIn(0, 255)
                px[idx] = (newA shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val cleaned = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        cleaned.setRGB(0, 0, w, h, px, 0, w)
        return trimTransparentBounds(cleaned)
    }

    private fun trimTransparentBounds(img: BufferedImage): BufferedImage {
        val w = img.width
        val h = img.height
        var minX = w
        var minY = h
        var maxX = 0
        var maxY = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (((img.getRGB(x, y) ushr 24) and 0xFF) > 12) {
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX <= minX || maxY <= minY) return img
        val pad = 4
        minX = max(0, minX - pad)
        minY = max(0, minY - pad)
        maxX = min(w - 1, maxX + pad)
        maxY = min(h - 1, maxY + pad)
        val cw = maxX - minX + 1
        val ch = maxY - minY + 1
        val out = BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.drawImage(img, 0, 0, cw, ch, minX, minY, maxX + 1, maxY + 1, null)
        g.dispose()
        return out
    }

    private fun buildFeatheredUpperBust(cleaned: BufferedImage): BufferedImage {
        val w = cleaned.width
        val cropH = max(16, (cleaned.height * 0.64f).roundToInt())
        val targetW = 352
        val targetH = max(32, (cropH * (targetW.toFloat() / max(1, w))).roundToInt())
        val midW = min(w, targetW * 2)
        val midH = max(32, (cropH * (midW.toFloat() / max(1, w))).roundToInt())

        val mid = BufferedImage(midW, midH, BufferedImage.TYPE_INT_ARGB)
        val gm = mid.createGraphics()
        gm.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        gm.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        gm.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        gm.drawImage(cleaned, 0, 0, midW, midH, 0, 0, w, cropH, null)
        gm.dispose()

        val out = BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.drawImage(mid, 0, 0, targetW, targetH, null)
        g.dispose()

        val px = IntArray(targetW * targetH)
        out.getRGB(0, 0, targetW, targetH, px, 0, targetW)
        val srcCopy = px.clone()

        for (y in 0 until targetH) {
            val yf = y.toFloat() / max(1, targetH - 1)
            var vFade = 1.0f
            if (yf > 0.72f) {
                val t = (yf - 0.72f) / 0.28f
                vFade = 0.5f * (1.0f + cos(Math.PI * t).toFloat())
            }
            for (x in 0 until targetW) {
                val idx = y * targetW + x
                val c = srcCopy[idx]
                val a = (c ushr 24) and 0xFF
                if (a == 0) continue

                var r = (c shr 16) and 0xFF
                var gr = (c shr 8) and 0xFF
                var b = c and 0xFF

                if (x in 1 until targetW - 1 && y in 1 until targetH - 1 && a > 180) {
                    val cL = srcCopy[idx - 1]
                    val cR = srcCopy[idx + 1]
                    val cU = srcCopy[idx - targetW]
                    val cD = srcCopy[idx + targetW]
                    if ((cL ushr 24) > 120 && (cR ushr 24) > 120 && (cU ushr 24) > 120 && (cD ushr 24) > 120) {
                        val blurR = (((cL shr 16) and 0xFF) + ((cR shr 16) and 0xFF) + ((cU shr 16) and 0xFF) + ((cD shr 16) and 0xFF)) * 0.25f
                        val blurG = (((cL shr 8) and 0xFF) + ((cR shr 8) and 0xFF) + ((cU shr 8) and 0xFF) + ((cD shr 8) and 0xFF)) * 0.25f
                        val blurB = ((cL and 0xFF) + (cR and 0xFF) + (cU and 0xFF) + (cD and 0xFF)) * 0.25f
                        r = (r + (r - blurR) * 0.22f).roundToInt().coerceIn(0, 255)
                        gr = (gr + (gr - blurG) * 0.22f).roundToInt().coerceIn(0, 255)
                        b = (b + (b - blurB) * 0.22f).roundToInt().coerceIn(0, 255)
                    }
                }

                val xf = abs((x.toFloat() / max(1, targetW - 1)) - 0.5f) * 2.0f
                val hFade = if (xf > 0.88f) 0.5f * (1.0f + cos(Math.PI * ((xf - 0.88f) / 0.12f)).toFloat()) else 1.0f
                val na = (a * vFade * hFade).roundToInt().coerceIn(0, 255)
                px[idx] = (na shl 24) or (r shl 16) or (gr shl 8) or b
            }
        }
        out.setRGB(0, 0, targetW, targetH, px, 0, targetW)
        return out
    }

    private fun buildCircularAvatar(cleaned: BufferedImage, diameter: Int): BufferedImage {
        val w = cleaned.width
        val h = cleaned.height
        val cropSize = max(32, min(w, (h * 0.42f).roundToInt()))
        val cropX = max(0, (w - cropSize) / 2)
        val cropY = max(0, (h * 0.03f).roundToInt())

        val out = BufferedImage(diameter, diameter, BufferedImage.TYPE_INT_ARGB)
        val g2: Graphics2D = out.createGraphics()
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g2.fill(Ellipse2D.Float(0f, 0f, diameter.toFloat(), diameter.toFloat()))
        g2.composite = AlphaComposite.SrcIn
        g2.drawImage(cleaned, 0, 0, diameter, diameter, cropX, cropY, min(w, cropX + cropSize), min(h, cropY + cropSize), null)
        g2.dispose()
        return out
    }

    // =========================================================================
    // 2. Main Menu Wallpapers, Hue Extraction & Blurred Glass Backdrop
    // =========================================================================

    data class DynamicThemeColors(
        val accentRgb: Int,
        val accentSoftRgb: Int,
        val surfaceTintRgb: Int,
        val shadowTintRgb: Int,
        val accentHue: Float,
    )

    class BackgroundPreset(
        val id: String,
        val displayName: String,
        val builtInPath: String?,
        val customFile: File?,
        val character: Character,
    ) {
        @Volatile
        var fullTex: UploadedTexture? = null
        @Volatile
        var thumbTex: UploadedTexture? = null
        @Volatile
        var blurredTex: UploadedTexture? = null
        @Volatile
        var animatedGif: AnimatedGifClip? = null
        @Volatile
        var colors: DynamicThemeColors = DynamicThemeColors(0xD3B8BF, 0x9E828A, 0x1E1A1D, 0x0C0A0C, character.signatureHue)
        @Volatile
        var loading = false

        val isAnimated: Boolean
            get() = customFile != null && customFile.name.lowercase(Locale.ROOT).endsWith(".gif")
    }

    val presets = ArrayList<BackgroundPreset>()
    private var activePresetIdx = 0
    private var previousPresetIdx = -1
    private var presetCrossfade = 1.0f
    private var lastBgTickNs = 0L

    private val customBgDir: File by lazy {
        File(ConfigSystem.rootFolder, "jello-backgrounds").apply { mkdirs() }
    }

    init {
        presets.add(BackgroundPreset("bocchi_pink", "Bocchi Pink", "jello/menu/presets/bocchi_pink.jpg", null, Character.BOCCHI))
        presets.add(BackgroundPreset("nijika_vending", "Nijika Night", "jello/menu/presets/nijika_vending.jpg", null, Character.NIJIKA))
        presets.add(BackgroundPreset("ryo_balcony", "Ryo City", "jello/menu/presets/ryo_balcony.jpg", null, Character.RYO))
        presets.add(BackgroundPreset("kessoku_band", "Kessoku Band", "jello/menu/presets/kessoku_band.jpg", null, Character.KITA))
        scanCustomWallpapers()
    }

    fun scanCustomWallpapers() {
        val files = customBgDir.listFiles { f ->
            f.isFile && listOf(".png", ".jpg", ".jpeg", ".gif").any { f.name.lowercase(Locale.ROOT).endsWith(it) }
        }?.sortedBy { it.name } ?: return
        for (f in files) {
            val id = "custom_${f.name}"
            if (presets.none { it.id == id }) {
                val base = f.nameWithoutExtension.take(18)
                presets.add(BackgroundPreset(id, base, null, f, Character.BOCCHI))
            }
        }
    }

    fun activePresetIndex(): Int = activePresetIdx
    fun activePreset(): BackgroundPreset = presets[activePresetIdx.coerceIn(0, presets.lastIndex)]
    fun previousPreset(): BackgroundPreset? = if (previousPresetIdx in presets.indices) presets[previousPresetIdx] else null
    fun activePresetCharacter(): Character = activePreset().character
    fun activeAccentHue(): Float = activePreset().colors.accentHue

    fun selectPreset(index: Int) {
        if (index !in presets.indices || index == activePresetIdx) return
        previousPresetIdx = activePresetIdx
        activePresetIdx = index
        presetCrossfade = 0.0f
        lastBgTickNs = System.nanoTime()
        ensurePresetLoaded(presets[index])
        JelloNextPalette.setActivePalette(JelloNextPalette.activePalette(), animate = false)
    }

    fun cycleNextPreset() {
        selectPreset((activePresetIdx + 1) % presets.size)
    }

    fun stepWallpaperCrossfade(): Float {
        val now = System.nanoTime()
        val dt = if (lastBgTickNs == 0L) 0.016f else ((now - lastBgTickNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.08f)
        lastBgTickNs = now
        if (presetCrossfade < 1.0f) {
            presetCrossfade = min(1.0f, presetCrossfade + dt * 2.2f)
            if (presetCrossfade >= 1.0f) previousPresetIdx = -1
        }
        return JelloNextPalette.fluentEase(presetCrossfade)
    }

    fun ensureAllPresetsLoaded() {
        for (p in presets) ensurePresetLoaded(p)
    }

    fun ensurePresetLoaded(preset: BackgroundPreset) {
        if (preset.loading || preset.fullTex != null || preset.animatedGif != null) return
        preset.loading = true
        workerPool.submit {
            runCatching {
                if (preset.isAnimated && preset.customFile != null) {
                    val bytes = Files.readAllBytes(preset.customFile.toPath())
                    val clip = decodeGifBytes("Wallpaper-${preset.id}", bytes)
                    if (clip != null && clip.framesDecoded.isNotEmpty()) {
                        val firstImg = clip.framesDecoded[0].first
                        val extracted = extractThemeColors(firstImg, preset.character.signatureHue)
                        val thumb = createCoverImage(firstImg, 240, 135)
                        val blurred = createBlurredImage(firstImg, 320, 180, radius = 9)
                        preset.colors = extracted
                        mainThreadUploads.add {
                            preset.thumbTex = uploadBufferedImage("Thumb-${preset.id}", thumb)
                            preset.blurredTex = uploadBufferedImage("Blur-${preset.id}", blurred)
                            preset.animatedGif = clip
                            clip.scheduleFrameUploads()
                        }
                    }
                    return@runCatching
                }

                val raw: BufferedImage? = when {
                    preset.builtInPath != null -> openSigmaAsset(preset.builtInPath)?.use { ImageIO.read(it) }
                    preset.customFile != null && preset.customFile.isFile -> FileInputStream(preset.customFile).use { ImageIO.read(it) }
                    else -> null
                }
                if (raw != null) {
                    val capped = capWallpaperSize(raw, 1920, 1080)
                    val extracted = extractThemeColors(capped, preset.character.signatureHue)
                    val thumb = createCoverImage(capped, 240, 135)
                    val blurred = createBlurredImage(capped, 320, 180, radius = 10)
                    preset.colors = extracted
                    mainThreadUploads.add {
                        preset.fullTex = uploadBufferedImage("BG-${preset.id}", capped)
                        preset.thumbTex = uploadBufferedImage("Thumb-${preset.id}", thumb)
                        preset.blurredTex = uploadBufferedImage("Blur-${preset.id}", blurred)
                    }
                }
            }.onFailure {
                logger.warn("[JelloNext] Failed loading wallpaper preset ${preset.id}", it)
            }
        }
    }

    fun openWallpaperImporter() {
        Thread({
            runCatching {
                val chooser = JFileChooser().apply {
                    dialogTitle = "Select Jello-Next Wallpaper (.png / .jpg / .gif)"
                    fileFilter = FileNameExtensionFilter("Images & Animated GIFs (*.png, *.jpg, *.jpeg, *.gif)", "png", "jpg", "jpeg", "gif")
                }
                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                    val src = chooser.selectedFile ?: return@runCatching
                    val dst = File(customBgDir, src.name)
                    Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    scanCustomWallpapers()
                    val idx = presets.indexOfFirst { it.customFile?.absolutePath == dst.absolutePath }
                    if (idx >= 0) selectPreset(idx)
                }
            }.onFailure { logger.warn("[JelloNext] Wallpaper chooser unavailable in headless/sandbox mode", it) }
        }, "JelloNext-BG-Chooser").apply { isDaemon = true }.start()
    }

    private fun capWallpaperSize(src: BufferedImage, maxW: Int, maxH: Int): BufferedImage {
        if (src.width <= maxW && src.height <= maxH) return src
        val scale = min(maxW.toFloat() / src.width, maxH.toFloat() / src.height)
        val nw = max(1, (src.width * scale).roundToInt())
        val nh = max(1, (src.height * scale).roundToInt())
        val out = BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(src, 0, 0, nw, nh, null)
        g.dispose()
        return out
    }

    private fun createCoverImage(src: BufferedImage, tw: Int, th: Int): BufferedImage {
        val out = BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB)
        val scale = max(tw.toFloat() / max(1, src.width), th.toFloat() / max(1, src.height))
        val dw = (src.width * scale).roundToInt()
        val dh = (src.height * scale).roundToInt()
        val dx = (tw - dw) / 2
        val dy = (th - dh) / 2
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(src, dx, dy, dw, dh, null)
        g.dispose()
        return out
    }

    private fun createBlurredImage(src: BufferedImage, tw: Int, th: Int, radius: Int): BufferedImage {
        val base = createCoverImage(src, tw, th)
        val px = IntArray(tw * th)
        val tmp = IntArray(tw * th)
        base.getRGB(0, 0, tw, th, px, 0, tw)

        repeat(2) {
            for (y in 0 until th) {
                val row = y * tw
                for (x in 0 until tw) {
                    var r = 0
                    var g = 0
                    var b = 0
                    var cnt = 0
                    for (k in -radius..radius) {
                        val sx = (x + k).coerceIn(0, tw - 1)
                        val c = px[row + sx]
                        r += (c shr 16) and 0xFF
                        g += (c shr 8) and 0xFF
                        b += c and 0xFF
                        cnt++
                    }
                    tmp[row + x] = (0xFF shl 24) or ((r / cnt) shl 16) or ((g / cnt) shl 8) or (b / cnt)
                }
            }
            for (x in 0 until tw) {
                for (y in 0 until th) {
                    var r = 0
                    var g = 0
                    var b = 0
                    var cnt = 0
                    for (k in -radius..radius) {
                        val sy = (y + k).coerceIn(0, th - 1)
                        val c = tmp[sy * tw + x]
                        r += (c shr 16) and 0xFF
                        g += (c shr 8) and 0xFF
                        b += c and 0xFF
                        cnt++
                    }
                    px[y * tw + x] = (0xFF shl 24) or ((r / cnt) shl 16) or ((g / cnt) shl 8) or (b / cnt)
                }
            }
        }
        base.setRGB(0, 0, tw, th, px, 0, tw)
        return base
    }

    private fun extractThemeColors(img: BufferedImage, fallbackHue: Float): DynamicThemeColors {
        val bins = 36
        val weight = FloatArray(bins)
        val hueSum = FloatArray(bins)
        val hsb = FloatArray(3)
        val stepX = max(1, img.width / 48)
        val stepY = max(1, img.height / 48)

        for (y in 0 until img.height step stepY) {
            for (x in 0 until img.width step stepX) {
                val c = img.getRGB(x, y)
                if (((c ushr 24) and 0xFF) < 64) continue
                Color.RGBtoHSB((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF, hsb)
                if (hsb[1] < 0.10f || hsb[2] < 0.12f || hsb[2] > 0.96f) continue
                val bin = ((hsb[0] * bins).toInt()).coerceIn(0, bins - 1)
                val w = hsb[1] * (1.0f - abs(hsb[2] - 0.58f))
                weight[bin] += w
                hueSum[bin] += hsb[0] * w
            }
        }

        var bestBin = -1
        var bestW = 0.0f
        for (i in 0 until bins) {
            if (weight[i] > bestW) {
                bestW = weight[i]
                bestBin = i
            }
        }
        val hue = if (bestBin >= 0 && bestW > 0.01f) (hueSum[bestBin] / bestW) else fallbackHue
        val accent = Color.HSBtoRGB(hue, 0.20f, 0.84f) and 0x00FFFFFF
        val soft = Color.HSBtoRGB(hue, 0.18f, 0.64f) and 0x00FFFFFF
        val surfTint = Color.HSBtoRGB(hue, 0.16f, 0.13f) and 0x00FFFFFF
        val shadowTint = Color.HSBtoRGB(hue, 0.22f, 0.06f) and 0x00FFFFFF
        return DynamicThemeColors(accent, soft, surfTint, shadowTint, hue)
    }

    // =========================================================================
    // 3. Multi-Frame Animated GIF Decoder & Cache (Dynamic Island + ClickGUI)
    // =========================================================================

    class AnimatedGifClip(
        val key: String,
        val width: Int,
        val height: Int,
        val dominantRgb: FloatArray,
        internal val framesDecoded: List<Pair<BufferedImage, Int>>,
    ) {
        val frames = ArrayList<UploadedTexture>(framesDecoded.size)
        val delaysMs = IntArray(framesDecoded.size) { i -> framesDecoded[i].second }
        val totalDurationMs: Int = delaysMs.sum().coerceAtLeast(60)
        @Volatile
        private var nextUploadIdx = 0

        fun scheduleFrameUploads() {
            if (nextUploadIdx >= framesDecoded.size) return
            for (i in framesDecoded.indices) {
                val idx = i
                mainThreadUploads.add {
                    if (idx == frames.size) {
                        frames.add(uploadBufferedImage("GIF-$key-$idx", framesDecoded[idx].first))
                        nextUploadIdx = idx + 1
                    }
                }
            }
        }

        fun currentFrame(nowMs: Long = System.currentTimeMillis()): UploadedTexture? {
            val ready = frames.size
            if (ready == 0) return null
            if (ready == 1) return frames[0]
            val t = (nowMs % totalDurationMs.toLong()).toInt()
            var acc = 0
            for (i in 0 until ready) {
                acc += delaysMs[i]
                if (t < acc) return frames[i]
            }
            return frames[ready - 1]
        }

        val aspect: Float
            get() = width.toFloat() / max(1, height).toFloat()
    }

    /** Computes uniform aspect-preserving `[drawW, drawH]` inside `[maxW, maxH]` (zero stretching or squashing). */
    fun fitSize(srcW: Int, srcH: Int, maxW: Float, maxH: Float): FloatArray {
        val sw = max(1, srcW).toFloat()
        val sh = max(1, srcH).toFloat()
        val scale = min(max(1f, maxW) / sw, max(1f, maxH) / sh)
        return floatArrayOf(sw * scale, sh * scale)
    }

    /** Computes centered uniform aspect-preserving `[drawX, drawY, drawW, drawH]` inside `[boxX, boxY, boxW, boxH]`. */
    fun fitRect(boxX: Float, boxY: Float, boxW: Float, boxH: Float, srcW: Int, srcH: Int): FloatArray {
        val sz = fitSize(srcW, srcH, boxW, boxH)
        return floatArrayOf(
            boxX + (boxW - sz[0]) * 0.5f,
            boxY + (boxH - sz[1]) * 0.5f,
            sz[0],
            sz[1],
        )
    }

    private val gifCache = ConcurrentHashMap<String, AnimatedGifClip>()
    private val gifPending = ConcurrentHashMap.newKeySet<String>()

    fun getOrLoadGif(sigmaRelPath: String): AnimatedGifClip? {
        gifCache[sigmaRelPath]?.let { return it }
        if (gifPending.add(sigmaRelPath)) {
            workerPool.submit {
                runCatching {
                    val bytes = openSigmaAsset(sigmaRelPath)?.use { it.readBytes() } ?: return@runCatching
                    val decoded = decodeGifBytes(sigmaRelPath, bytes) ?: return@runCatching
                    gifCache[sigmaRelPath] = decoded
                    decoded.scheduleFrameUploads()
                }.onFailure { logger.warn("[JelloNext] Failed decoding GIF $sigmaRelPath", it) }
            }
        }
        return gifCache[sigmaRelPath]
    }

    private fun decodeGifBytes(key: String, bytes: ByteArray): AnimatedGifClip? {
        val readers = ImageIO.getImageReadersByFormatName("gif")
        if (!readers.hasNext()) return null
        val reader = readers.next()
        try {
            ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { iis ->
                reader.setInput(iis, false, false)
                val numFrames = reader.getNumImages(true)
                if (numFrames <= 0) return null

                var canvasW = reader.getWidth(0)
                var canvasH = reader.getHeight(0)
                runCatching {
                    val streamMeta = reader.streamMetadata
                    if (streamMeta != null) {
                        val root = streamMeta.getAsTree(streamMeta.nativeMetadataFormatName) as? IIOMetadataNode
                        val lsd = root?.getElementsByTagName("LogicalScreenDescriptor")?.item(0) as? IIOMetadataNode
                        if (lsd != null) {
                            canvasW = max(canvasW, lsd.getAttribute("logicalScreenWidth").toIntOrNull() ?: canvasW)
                            canvasH = max(canvasH, lsd.getAttribute("logicalScreenHeight").toIntOrNull() ?: canvasH)
                        }
                    }
                }
                for (fi in 0 until numFrames) {
                    runCatching {
                        val fw = reader.getWidth(fi)
                        val fh = reader.getHeight(fi)
                        val meta = reader.getImageMetadata(fi)
                        val root = meta.getAsTree(meta.nativeMetadataFormatName) as? IIOMetadataNode
                        val desc = root?.getElementsByTagName("ImageDescriptor")?.item(0) as? IIOMetadataNode
                        val fx = desc?.getAttribute("imageLeftPosition")?.toIntOrNull() ?: 0
                        val fy = desc?.getAttribute("imageTopPosition")?.toIntOrNull() ?: 0
                        canvasW = max(canvasW, fx + fw)
                        canvasH = max(canvasH, fy + fh)
                    }
                }

                val master = BufferedImage(max(1, canvasW), max(1, canvasH), BufferedImage.TYPE_INT_ARGB)
                val decoded = ArrayList<Pair<BufferedImage, Int>>(numFrames)
                var backup: BufferedImage? = null

                for (i in 0 until numFrames) {
                    val rawFrame = reader.read(i)
                    var fx = 0
                    var fy = 0
                    var delayMs = 70
                    var disposal = "none"

                    runCatching {
                        val meta = reader.getImageMetadata(i)
                        val root = meta.getAsTree(meta.nativeMetadataFormatName) as? IIOMetadataNode
                        val desc = root?.getElementsByTagName("ImageDescriptor")?.item(0) as? IIOMetadataNode
                        if (desc != null) {
                            fx = desc.getAttribute("imageLeftPosition").toIntOrNull() ?: 0
                            fy = desc.getAttribute("imageTopPosition").toIntOrNull() ?: 0
                        }
                        val gce = root?.getElementsByTagName("GraphicControlExtension")?.item(0) as? IIOMetadataNode
                        if (gce != null) {
                            val cs = gce.getAttribute("delayTime").toIntOrNull() ?: 7
                            delayMs = max(30, cs * 10)
                            disposal = gce.getAttribute("disposalMethod") ?: "none"
                        }
                    }

                    if (disposal == "restoreToPrevious") {
                        backup = BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB).also { b ->
                            val bg = b.createGraphics()
                            bg.drawImage(master, 0, 0, null)
                            bg.dispose()
                        }
                    }

                    val mg = master.createGraphics()
                    mg.drawImage(rawFrame, fx, fy, null)
                    mg.dispose()

                    val snap = BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB)
                    val sg = snap.createGraphics()
                    sg.drawImage(master, 0, 0, null)
                    sg.dispose()
                    decoded.add(snap to delayMs)

                    when (disposal) {
                        "restoreToBackgroundColor" -> {
                            val cg = master.createGraphics()
                            cg.composite = AlphaComposite.Clear
                            cg.fillRect(fx, fy, rawFrame.width, rawFrame.height)
                            cg.dispose()
                        }
                        "restoreToPrevious" -> if (backup != null) {
                            val cg = master.createGraphics()
                            cg.composite = AlphaComposite.Src
                            cg.drawImage(backup, 0, 0, null)
                            cg.dispose()
                        }
                    }
                }

                val dom = extractDominantGifRgb(decoded[0].first)
                return AnimatedGifClip(key, canvasW, canvasH, dom, decoded)
            }
        } finally {
            reader.dispose()
        }
    }

    private fun extractDominantGifRgb(img: BufferedImage): FloatArray {
        val hsb = FloatArray(3)
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        var weightTotal = 0f
        val stepX = max(1, img.width / 28)
        val stepY = max(1, img.height / 28)
        for (y in 0 until img.height step stepY) {
            for (x in 0 until img.width step stepX) {
                val c = img.getRGB(x, y)
                val a = (c ushr 24) and 0xFF
                if (a < 100) continue
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                Color.RGBtoHSB(r, g, b, hsb)
                val w = (0.25f + hsb[1] * 1.45f) * (0.35f + hsb[2] * 0.65f)
                sumR += (r / 255f) * w
                sumG += (g / 255f) * w
                sumB += (b / 255f) * w
                weightTotal += w
            }
        }
        return if (weightTotal > 0.01f) {
            floatArrayOf(
                (sumR / weightTotal).coerceIn(0.35f, 0.98f),
                (sumG / weightTotal).coerceIn(0.35f, 0.98f),
                (sumB / weightTotal).coerceIn(0.35f, 0.98f),
            )
        } else {
            floatArrayOf(0.92f, 0.72f, 0.80f)
        }
    }
}
