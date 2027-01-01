/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Complete preset theme system ported 1:1 from Rise 6.9.95 (`hackclient.rise.aef`, `aeg`, `ajd`):
 * - All 39 official Rise themes (2-color, 3-color, and dynamic Rainbow)
 * - All 10 official Rise KeyColor filter categories
 * - Exact wave interpolation `sin(ms / 600.0 + x * 0.005 + y * 0.06) * 0.5 + 0.5`
 * - Exact Rainbow HSB formula `ceil((ms + offset) / 10.0) % 360 / 360, sat=0.6f, bri=1.0f`
 */
@file:Suppress("MagicNumber")

package net.ccbluex.liquidbounce.ui.common

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import java.awt.Color
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin

/** Exact `hackclient.rise.aeg` key-color filter categories (all 10). */
enum class RiseKeyColor(val label: String, val rgb: Int) {
    RED("Red", 0xFF3232),
    ORANGE("Orange", 0xFF8032),
    YELLOW("Yellow", 0xFFFF32),
    LIME("Lime", 0x80FF32),
    DARK_GREEN("Green", 0x328032),
    AQUA("Aqua", 0x32C8FF),
    DARK_BLUE("Blue", 0x3264C8),
    PURPLE("Purple", 0x8032FF),
    PINK("Pink", 0xFF80FF),
    GRAY("Gray", 0x64646E);

    val argb: Int get() = (0xFF shl 24) or rgb
}

/** Exact `hackclient.rise.aef` preset theme catalog (all 39 official Rise 6.9.95 themes). */
enum class RiseTheme(
    override val tag: String,
    private val c1Rgb: Int,
    private val c2Rgb: Int,
    private val c3Rgb: Int,
    val triColor: Boolean,
    val isRainbow: Boolean,
    val keyColors: Set<RiseKeyColor>,
) : Tagged {
    AUBERGINE("Aubergine", 0xAA076B, 0x61045F, 0xAA076B, false, false, setOf(RiseKeyColor.PURPLE, RiseKeyColor.RED)),
    AQUA("Aqua", 0xB9FAFF, 0x4FC7C8, 0xB9FAFF, false, false, setOf(RiseKeyColor.AQUA)),
    BANANA("Banana", 0xFDECB1, 0xFFFFFF, 0xFDECB1, false, false, setOf(RiseKeyColor.YELLOW)),
    BLEND("Blend", 0x4794FD, 0x47FDA0, 0x4794FD, false, false, setOf(RiseKeyColor.AQUA, RiseKeyColor.LIME)),
    BLOSSOM("Blossom", 0xE2D0F9, 0x317773, 0xE2D0F9, false, false, setOf(RiseKeyColor.PINK, RiseKeyColor.GRAY)),
    BUBBLEGUM("Bubblegum", 0xF391D8, 0x98A5F3, 0xF391D8, false, false, setOf(RiseKeyColor.PINK, RiseKeyColor.PURPLE)),
    CANDY_CANE("Candy Cane", 0xFF0000, 0xFFFFFF, 0xFF0000, false, false, setOf(RiseKeyColor.RED)),
    CHERRY("Cherry", 0xBB377D, 0xFBD3E9, 0xBB377D, false, false, setOf(RiseKeyColor.RED, RiseKeyColor.PURPLE, RiseKeyColor.PINK)),
    CHRISTMAS("Christmas", 0xFF4040, 0xFFFFFF, 0x40FF40, true, false, setOf(RiseKeyColor.RED, RiseKeyColor.LIME)),
    CORAL("Coral", 0xF4A896, 0x348597, 0xF4A896, false, false, setOf(RiseKeyColor.PINK, RiseKeyColor.ORANGE, RiseKeyColor.DARK_BLUE)),
    DIGITAL_HORIZON("Digital Horizon", 0x5FC3E4, 0xE55D87, 0x5FC3E4, false, false, setOf(RiseKeyColor.AQUA, RiseKeyColor.RED, RiseKeyColor.PINK)),
    EXPRESS("Express", 0xAD5389, 0x3C1053, 0xAD5389, false, false, setOf(RiseKeyColor.PURPLE, RiseKeyColor.PINK)),
    LIME_WATER("Lime Water", 0x12FFF7, 0xB3FFAB, 0x12FFF7, false, false, setOf(RiseKeyColor.AQUA, RiseKeyColor.LIME)),
    LUSH("Lush", 0xA8E063, 0x56AB2F, 0xA8E063, false, false, setOf(RiseKeyColor.LIME, RiseKeyColor.DARK_GREEN)),
    HALOGEN("Halogen", 0xFF416C, 0xFF4B2B, 0xFF416C, false, false, setOf(RiseKeyColor.RED, RiseKeyColor.ORANGE)),
    HYPER("Hyper", 0xEC6EAD, 0x3494E6, 0xEC6EAD, false, false, setOf(RiseKeyColor.PINK, RiseKeyColor.DARK_BLUE, RiseKeyColor.AQUA)),
    MAGIC("Magic", 0x4A00E0, 0x8E2DE2, 0x4A00E0, false, false, setOf(RiseKeyColor.DARK_BLUE, RiseKeyColor.PURPLE)),
    MAY("May", 0xEE4FEE, 0xFDDBF5, 0xEE4FEE, false, false, setOf(RiseKeyColor.PINK, RiseKeyColor.PURPLE)),
    ORANGE_JUICE("Orange Juice", 0xFC4A1A, 0xF7B733, 0xFC4A1A, false, false, setOf(RiseKeyColor.ORANGE, RiseKeyColor.YELLOW)),
    PASTEL("Pastel", 0xF39BB2, 0xCFC4F3, 0xF39BB2, false, false, setOf(RiseKeyColor.PINK)),
    PUMPKIN("Pumpkin", 0xF1A662, 0xFFD8A9, 0xE38B2A, true, false, setOf(RiseKeyColor.ORANGE)),
    SATIN("Satin", 0xD73C43, 0x8C1727, 0xD73C43, false, false, setOf(RiseKeyColor.RED)),
    SNOWY_SKY("Snowy Sky", 0x01ABB3, 0xEAEAEA, 0x12E8E8, true, false, setOf(RiseKeyColor.AQUA, RiseKeyColor.GRAY)),
    STEEL_FADE("Steel Fade", 0x4286F4, 0x373B44, 0x4286F4, false, false, setOf(RiseKeyColor.DARK_BLUE, RiseKeyColor.GRAY)),
    SUNDAE("Sundae", 0xCE4A7E, 0x7A2C4D, 0xCE4A7E, false, false, setOf(RiseKeyColor.PINK, RiseKeyColor.PURPLE, RiseKeyColor.RED)),
    SUNKIST("Sunkist", 0xF2C94C, 0xF2994A, 0xF2C94C, false, false, setOf(RiseKeyColor.YELLOW, RiseKeyColor.ORANGE)),
    WATER("Water", 0x0CE8C7, 0x0CA3E8, 0x0CE8C7, false, false, setOf(RiseKeyColor.AQUA, RiseKeyColor.DARK_BLUE)),
    LEGACY("Legacy", 0x70CEFF, 0x70CEFF, 0x70CEFF, false, false, setOf(RiseKeyColor.AQUA, RiseKeyColor.DARK_BLUE)),
    WINTER("Winter", 0xFFFFFF, 0xFFFFFF, 0xFFFFFF, false, false, setOf(RiseKeyColor.GRAY)),
    PEONY("Peony", 0xE2D0F9, 0xCFABFF, 0xE2D0F9, false, false, setOf(RiseKeyColor.PINK, RiseKeyColor.GRAY)),
    SHADOW("Shadow", 0x6183FF, 0xCED4FF, 0x6183FF, false, false, setOf(RiseKeyColor.AQUA)),
    WOOD("Wood", 0x4F6D51, 0xAA8B57, 0xF0EBCE, true, false, setOf(RiseKeyColor.DARK_GREEN)),
    CREIDA("Creida", 0x9EA7E4, 0x36394E, 0x9EA7E4, false, false, setOf(RiseKeyColor.GRAY)),
    CREIDA_TWO("Creida Two", 0x9ACAEB, 0x5882A1, 0x9ACAEB, false, false, setOf(RiseKeyColor.GRAY)),
    GOTHIC("Gothic", 0x1F1E1E, 0xC4BEBE, 0x1F1E1E, false, false, setOf(RiseKeyColor.GRAY)),
    RUE("Rue", 0xEA76B0, 0x1F1E1E, 0xEA76B0, false, false, setOf(RiseKeyColor.PINK)),
    PURPLE("Purple", 0x524391, 0x755FCF, 0x524391, false, false, emptySet()),
    RAINBOW("Rainbow", 0xFF6666, 0x66FF99, 0x6699FF, true, true, emptySet()),
    NORD("Nord", 0x8FBCBB, 0xA3BE8C, 0xECEFF4, true, false, setOf(RiseKeyColor.AQUA, RiseKeyColor.GRAY));

    fun firstRgb(nowMs: Long = System.currentTimeMillis()): Int =
        if (isRainbow) RiseThemeManager.rainbowRgb(0, nowMs) else c1Rgb

    fun secondRgb(nowMs: Long = System.currentTimeMillis()): Int =
        if (isRainbow) RiseThemeManager.rainbowRgb(500, nowMs) else c2Rgb

    fun thirdRgb(nowMs: Long = System.currentTimeMillis()): Int =
        if (isRainbow) RiseThemeManager.rainbowRgb(1000, nowMs) else c3Rgb

    fun firstArgb(alpha: Int = 255, nowMs: Long = System.currentTimeMillis()): Int =
        ((alpha.coerceIn(0, 255)) shl 24) or firstRgb(nowMs)

    fun secondArgb(alpha: Int = 255, nowMs: Long = System.currentTimeMillis()): Int =
        ((alpha.coerceIn(0, 255)) shl 24) or secondRgb(nowMs)

    fun thirdArgb(alpha: Int = 255, nowMs: Long = System.currentTimeMillis()): Int =
        ((alpha.coerceIn(0, 255)) shl 24) or thirdRgb(nowMs)

    /** Exact `aef.k(Vector2d)` animated wave blend across the theme's 2 or 3 stops (or Rainbow). */
    fun accentRgb(x: Double = 0.0, y: Double = 0.0, nowMs: Long = System.currentTimeMillis()): Int {
        if (isRainbow) {
            return RiseThemeManager.rainbowRgb(((x + y) * 10.0).toInt(), nowMs)
        }
        val d = RiseThemeManager.waveFactor(x, y, nowMs)
        return if (triColor) {
            if (d <= 0.5) {
                RiseThemeManager.mixRgb(c2Rgb, c1Rgb, d * 2.0)
            } else {
                RiseThemeManager.mixRgb(c3Rgb, c2Rgb, (d - 0.5) * 2.0)
            }
        } else {
            RiseThemeManager.mixRgb(c1Rgb, c2Rgb, d)
        }
    }

    fun accentArgb(x: Double = 0.0, y: Double = 0.0, alpha: Int = 255, nowMs: Long = System.currentTimeMillis()): Int =
        ((alpha.coerceIn(0, 255)) shl 24) or accentRgb(x, y, nowMs)

    fun accentColor4b(x: Double = 0.0, y: Double = 0.0, alpha: Int = 255, nowMs: Long = System.currentTimeMillis()): Color4b {
        val rgb = accentRgb(x, y, nowMs)
        return Color4b((rgb ushr 16) and 0xFF, (rgb ushr 8) and 0xFF, rgb and 0xFF, alpha.coerceIn(0, 255))
    }

    /** Static preview color stops for gradient cards in ClickGUI theme galleries. */
    fun previewStartRgb(): Int = if (isRainbow) 0xFF6B8A else c1Rgb
    fun previewMidRgb(): Int = if (isRainbow) 0x6BFFB8 else if (triColor) c2Rgb else RiseThemeManager.mixRgb(c1Rgb, c2Rgb, 0.5)
    fun previewEndRgb(): Int = if (isRainbow) 0x6BA6FF else if (triColor) c3Rgb else c2Rgb

    /** Ensure very dark themes (e.g., Gothic) remain readable as UI accents on dark panels. */
    fun readablePrimaryRgb(nowMs: Long = System.currentTimeMillis()): Int {
        val c1 = firstRgb(nowMs)
        val c2 = secondRgb(nowMs)
        return if (RiseThemeManager.luminance(c1) < 0.22f && RiseThemeManager.luminance(c2) > RiseThemeManager.luminance(c1)) {
            c2
        } else {
            c1
        }
    }
}

/**
 * Shared global coordinator & color math helpers for the ported Rise 6.9.95 theme system.
 * Connected to Pharos (Centric), Southside, Menu Aura, GlowESP, and EntityEmission.
 */
object RiseThemeManager {
    @Volatile
    var activeTheme: RiseTheme = RiseTheme.WATER

    @Volatile
    var syncWithPharos: Boolean = false

    @Volatile
    var syncWithSouthside: Boolean = false

    /** Exact `ajd.l(Vector2d)` wave factor in `[0.0, 1.0]`. */
    fun waveFactor(x: Double, y: Double, nowMs: Long = System.currentTimeMillis()): Double =
        sin(nowMs.toDouble() / 600.0 + x * 0.005 + y * 0.06) * 0.5 + 0.5

    /** Exact `ajd.aB(int)` rainbow formula (`sat=0.6f, bri=1.0f`). */
    fun rainbowRgb(offset: Int, nowMs: Long = System.currentTimeMillis()): Int {
        val d = ceil((nowMs + offset.toLong()).toDouble() / 10.0) % 360.0
        val hue = (if (d < 0.0) d + 360.0 else d).toFloat() / 360.0f
        return Color.HSBtoRGB(hue, 0.6f, 1.0f) and 0x00FFFFFF
    }

    /** Exact `ajd.a(Color, Color, double)` linear interpolation (t weighs `c1`, 1-t weighs `c2`). */
    fun mixRgb(c1: Int, c2: Int, t: Double): Int {
        val f = t.coerceIn(0.0, 1.0)
        val inv = 1.0 - f
        val r = (((c1 ushr 16) and 0xFF) * f + ((c2 ushr 16) and 0xFF) * inv).toInt().coerceIn(0, 255)
        val g = (((c1 ushr 8) and 0xFF) * f + ((c2 ushr 8) and 0xFF) * inv).toInt().coerceIn(0, 255)
        val b = ((c1 and 0xFF) * f + (c2 and 0xFF) * inv).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    fun scaleRgb(rgb: Int, factor: Float, alpha: Int = 255): Int {
        val r = (((rgb ushr 16) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        val g = (((rgb ushr 8) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        val b = ((rgb and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        return ((alpha.coerceIn(0, 255)) shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun brightenRgb(rgb: Int, amount: Float, alpha: Int = 255): Int {
        val r0 = (rgb ushr 16) and 0xFF
        val g0 = (rgb ushr 8) and 0xFF
        val b0 = rgb and 0xFF
        val r = (r0 + (255 - r0) * amount).roundToInt().coerceIn(0, 255)
        val g = (g0 + (255 - g0) * amount).roundToInt().coerceIn(0, 255)
        val b = (b0 + (255 - b0) * amount).roundToInt().coerceIn(0, 255)
        return ((alpha.coerceIn(0, 255)) shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun luminance(rgb: Int): Float {
        val r = ((rgb ushr 16) and 0xFF) / 255f
        val g = ((rgb ushr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    fun filterBy(keyColor: RiseKeyColor?): List<RiseTheme> =
        if (keyColor == null) RiseTheme.entries
        else RiseTheme.entries.filter { keyColor in it.keyColors }

    fun selectTheme(theme: RiseTheme) {
        activeTheme = theme
        syncWithPharos = true
        syncWithSouthside = true
    }

    /** Deep tinted dark panel background derived harmoniously from the active Rise theme. */
    fun panelBaseArgb(theme: RiseTheme = activeTheme): Int {
        val p = theme.readablePrimaryRgb()
        val r = (8 + (((p ushr 16) and 0xFF) * 0.085f)).roundToInt().coerceIn(6, 42)
        val g = (10 + (((p ushr 8) and 0xFF) * 0.085f)).roundToInt().coerceIn(8, 42)
        val b = (14 + ((p and 0xFF) * 0.095f)).roundToInt().coerceIn(10, 48)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
