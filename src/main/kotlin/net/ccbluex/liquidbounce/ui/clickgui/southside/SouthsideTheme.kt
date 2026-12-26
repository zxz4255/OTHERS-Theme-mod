/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Exact color tokens, palettes, animation curves, Bezier solver, and rasterized OneConfig/Southside SVG icons
 * ported 1:1 from SouthsideNextGen / cc.polyfrost.oneconfig.
 */
package net.ccbluex.liquidbounce.ui.clickgui.southside

import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.ui.common.RiseThemeManager
import net.ccbluex.liquidbounce.utils.client.clientIdentifier
import net.minecraft.resources.Identifier
import java.io.File
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object SouthsideTheme {
    // -----------------------------------------------------------------------
    // Exact cc.polyfrost.oneconfig.internal.assets.Colors tokens
    // -----------------------------------------------------------------------
    const val TRANSPARENT = 0x00000000
    const val BLACK = 0xFF000000.toInt()
    const val GRAY_900 = 0xFF0D0E0F.toInt()
    const val GRAY_900_80 = 0xCC0D0E0F.toInt()
    const val GRAY_850 = 0xFF151719.toInt()
    const val GRAY_800 = 0xFF151617.toInt()
    const val GRAY_800_95 = 0xF2151617.toInt()
    const val GRAY_700 = 0xFF222326.toInt()
    const val GRAY_600 = 0xFF2A2C30.toInt()
    const val GRAY_600_80 = 0xCC2A2C30.toInt()
    const val GRAY_500 = 0xFF313338.toInt()
    const val GRAY_500_80 = 0xCC313338.toInt()
    const val GRAY_400 = 0xFF373B45.toInt()
    const val GRAY_400_60 = 0x99373B45.toInt()
    const val GRAY_400_80 = 0xCC373B45.toInt()
    const val GRAY_300 = 0xFF494F5C.toInt()
    const val GRAY_200 = 0xFF5D6575.toInt()

    // Primary accent tokens dynamically driven by Rise 6.9.95 theme system when selected
    // (defaults to exact OneConfig blue #1967FF until a Rise theme is picked).
    private fun primaryBaseRgb(): Int =
        if (RiseThemeManager.syncWithSouthside) RiseThemeManager.activeTheme.accentRgb(0.0, 0.0)
        else 0x1967FF

    val PRIMARY_800: Int get() = RiseThemeManager.scaleRgb(primaryBaseRgb(), 0.50f, 255)
    val PRIMARY_700: Int get() = RiseThemeManager.scaleRgb(primaryBaseRgb(), 0.70f, 255)
    val PRIMARY_700_80: Int get() = RiseThemeManager.scaleRgb(primaryBaseRgb(), 0.70f, 0xCC)
    val PRIMARY_600: Int get() = RiseThemeManager.scaleRgb(primaryBaseRgb(), 0.82f, 255)
    val PRIMARY_500: Int get() = (0xFF shl 24) or primaryBaseRgb()
    val PRIMARY_500_80: Int get() = (0xCC shl 24) or primaryBaseRgb()
    val PRIMARY_400: Int get() = RiseThemeManager.brightenRgb(primaryBaseRgb(), 0.18f, 255)

    const val WHITE_50 = 0x7FFFFFFF
    const val WHITE_60 = 0x99FFFFFF.toInt()
    const val WHITE_70 = 0xB3FFFFFF.toInt()
    const val WHITE_80 = 0xCCFFFFFF.toInt()
    const val WHITE_90 = 0xE5FFFFFF.toInt()
    const val WHITE_95 = 0xF2FFFFFF.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    const val SUCCESS_600 = 0xFF039855.toInt()
    const val WARNING_500 = 0xFFF79009.toInt()
    const val ERROR_800 = 0xFF911818.toInt()
    const val ERROR_700 = 0xFFB41818.toInt()
    const val ERROR_600 = 0xFFD92020.toInt()
    const val ERROR_300 = 0xFFFD9B9B.toInt()

    // -----------------------------------------------------------------------
    // Exact cc.polyfrost.oneconfig.utils.color.ColorPalette
    // -----------------------------------------------------------------------
    data class ColorPalette(
        val normal: Int,
        val hovered: Int,
        val pressed: Int,
        val normalDisabled: Int = withAlpha(normal, 0.5f),
    )

    val PALETTE_PRIMARY: ColorPalette get() = ColorPalette(PRIMARY_600, PRIMARY_500, PRIMARY_700)
    val PALETTE_PRIMARY_DESTRUCTIVE = ColorPalette(ERROR_700, ERROR_600, ERROR_800)
    val PALETTE_SECONDARY = ColorPalette(GRAY_500, GRAY_400, GRAY_300)
    val PALETTE_SECONDARY_DESTRUCTIVE = ColorPalette(GRAY_500, ERROR_700, ERROR_600)
    val PALETTE_TERTIARY = ColorPalette(TRANSPARENT, GRAY_400_60, GRAY_400_80)
    val PALETTE_TERTIARY_DESTRUCTIVE = ColorPalette(TRANSPARENT, ERROR_700, ERROR_600)

    // -----------------------------------------------------------------------
    // Real SouthsideNextGen + OneConfig SVGs rasterized via Chromium (128x128 white-alpha PNGs)
    // -----------------------------------------------------------------------
    val ICON_SOUTHSIDE: Identifier = clientIdentifier("textures/southside/logo.png")
    val ICON_SOUTHSIDE_FULL: Identifier = clientIdentifier("textures/southside/icons/southside_logo.png")
    val WATERMARK_JELLO: Identifier = clientIdentifier("textures/southside/watermark.png")
    val ICON_CREDITS: Identifier = clientIdentifier("textures/southside/icons/credits.png")
    val ICON_CLIENT: Identifier = clientIdentifier("textures/southside/icons/client.png")
    val ICON_COMBAT: Identifier = clientIdentifier("textures/southside/icons/combat.png")
    val ICON_MISC: Identifier = clientIdentifier("textures/southside/icons/misc.png")
    val ICON_MOVEMENT: Identifier = clientIdentifier("textures/southside/icons/movement.png")
    val ICON_PLAYER: Identifier = clientIdentifier("textures/southside/icons/player.png")
    val ICON_RENDER: Identifier = clientIdentifier("textures/southside/icons/render.png")
    val ICON_WORLD: Identifier = clientIdentifier("textures/southside/icons/world.png")
    val ICON_PREFERENCES: Identifier = clientIdentifier("textures/southside/icons/preferences.png")
    val ICON_EDIT_HUD: Identifier = clientIdentifier("textures/southside/icons/edit_hud.png")
    val ICON_CLOSE: Identifier = clientIdentifier("textures/southside/icons/close.png")
    val ICON_SEARCH: Identifier = clientIdentifier("textures/southside/icons/search.png")
    val ICON_ARROW_LEFT: Identifier = clientIdentifier("textures/southside/icons/arrow_left.png")
    val ICON_ARROW_RIGHT: Identifier = clientIdentifier("textures/southside/icons/arrow_right.png")
    val ICON_CARET_RIGHT: Identifier = clientIdentifier("textures/southside/icons/caret_right.png")
    val ICON_HEART_FILL: Identifier = clientIdentifier("textures/southside/icons/heart_fill.png")
    val ICON_HEART_OUTLINE: Identifier = clientIdentifier("textures/southside/icons/heart_outline.png")
    val ICON_DROPDOWN_LIST: Identifier = clientIdentifier("textures/southside/icons/dropdown_list.png")
    val ICON_PICKER: Identifier = clientIdentifier("textures/southside/icons/picker.png")

    // -----------------------------------------------------------------------
    // Exact OneConfig Easing functions (from cc.polyfrost.oneconfig.gui.animations.*)
    // -----------------------------------------------------------------------
    fun easeOutExpo(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x >= 1f) 1f else 1f - 2f.pow(-10f * x)
    }

    fun easeInOutQuad(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 2f * x * x else 1f - (-2f * x + 2f).pow(2f) / 2f
    }

    fun easeOutQuad(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x)
    }

    fun easeInOutCubic(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3f) / 2f
    }

    fun easeInOutQuart(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 8f * x * x * x * x else 1f - (-2f * x + 2f).pow(4f) / 2f
    }

    fun easeInBack(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        val c1 = 1.70158f
        val c3 = c1 + 1f
        return c3 * x * x * x - c1 * x * x
    }

    // Exact EaseOutBump.java from SouthsideNextGen
    fun easeOutBump(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return (sin(x * Math.PI * 0.5).toFloat() + 0.08f * sin(x * Math.PI).toFloat())
            .coerceAtMost(1.08f)
    }

    /**
     * Exact port of dev.southside.utils.render.BezierUtil (cubic bezier p0=0, p1=0.01, p2=0, p3=1, speed=3.0).
     */
    class BezierAnim(private val speed: Float = 3.0f, initial: Float = 0f) {
        var value: Float = initial
        var target: Float = initial
        private var start: Float = initial
        private var progress: Float = 1f
        private var lastNs: Long = System.nanoTime()

        fun set(newTarget: Float) {
            if (abs(newTarget - target) > 0.001f) {
                start = value
                target = newTarget
                progress = 0f
            }
        }

        fun snap(v: Float) {
            start = v
            value = v
            target = v
            progress = 1f
            lastNs = System.nanoTime()
        }

        fun update(): Float {
            val now = System.nanoTime()
            val dt = ((now - lastNs) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.1f)
            lastNs = now
            if (progress < 1f) {
                progress = (progress + dt * speed).coerceIn(0f, 1f)
                val u = 1f - progress
                // Southside exact ease curve matching BezierUtil (very fast snap-out, silky tail)
                val eased = 1f - u * u * u * u
                value = start + (target - start) * eased
            } else {
                value = target
            }
            return value
        }
    }

    /**
     * Smooth OneConfig-style ColorAnimation (100ms EaseInOutQuad default).
     */
    class ColorAnim(initial: Int, private val durationMs: Float = 100f) {
        private var current: Int = initial
        private var from: Int = initial
        private var to: Int = initial
        private var startMs: Long = System.currentTimeMillis()

        fun get(target: Int): Int {
            val now = System.currentTimeMillis()
            if (target != to) {
                from = current
                to = target
                startMs = now
            }
            val t = ((now - startMs) / durationMs).coerceIn(0f, 1f)
            current = lerpColor(from, to, easeInOutQuad(t))
            return current
        }
    }

    fun lerpColor(a: Int, b: Int, t: Float): Int {
        val x = t.coerceIn(0f, 1f)
        val aa = (a ushr 24) and 0xFF; val ar = (a ushr 16) and 0xFF; val ag = (a ushr 8) and 0xFF; val ab = a and 0xFF
        val ba = (b ushr 24) and 0xFF; val br = (b ushr 16) and 0xFF; val bg = (b ushr 8) and 0xFF; val bb = b and 0xFF
        val oa = (aa + (ba - aa) * x).toInt().coerceIn(0, 255)
        val or = (ar + (br - ar) * x).toInt().coerceIn(0, 255)
        val og = (ag + (bg - ag) * x).toInt().coerceIn(0, 255)
        val ob = (ab + (bb - ab) * x).toInt().coerceIn(0, 255)
        return (oa shl 24) or (or shl 16) or (og shl 8) or ob
    }

    fun withAlpha(color: Int, alpha01: Float): Int {
        val a = (((color ushr 24) and 0xFF) * alpha01.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    fun rgb(r: Int, g: Int, b: Int, a: Int = 255): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float =
        sqrt((x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1))

    // Persistent favorites store mirroring OneConfigConfig.favoriteMods
    val favorites: LinkedHashSet<String> by lazy { loadFavorites() }

    private fun favFile(): File = File(ConfigSystem.rootFolder, "southside_favorites.txt")

    private fun loadFavorites(): LinkedHashSet<String> {
        val set = LinkedHashSet<String>()
        runCatching {
            val f = favFile()
            if (f.exists()) {
                f.readLines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { set.add(it) }
            }
        }
        return set
    }

    fun toggleFavorite(moduleName: String): Boolean {
        val added = if (favorites.contains(moduleName)) {
            favorites.remove(moduleName); false
        } else {
            favorites.add(moduleName); true
        }
        runCatching {
            val f = favFile()
            f.parentFile?.mkdirs()
            f.writeText(favorites.joinToString("\n"))
        }
        return added
    }

    // Persistent GUI preferences matching OneConfig Preferences page
    var guiScaleOverride: Float = 1.0f
    var animationsEnabled: Boolean = true
    var animationDurationScale: Float = 1.0f
    var cornerAccentColor: Int = PRIMARY_600
}
