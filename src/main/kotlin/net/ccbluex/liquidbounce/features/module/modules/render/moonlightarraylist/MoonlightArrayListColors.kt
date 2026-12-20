/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Ported from EdMoonlight-NextGen color & Material 3 CIELAB tone utilities.
 */
package net.ccbluex.liquidbounce.features.module.modules.render.moonlightarraylist

import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleCategory
import java.awt.Color
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Exact Material 3 dark-scheme CIELAB tone generator from EdMoonlight `M3Color.java`.
 */
object MoonlightM3Color {
    const val SURFACE = 0xFF141218.toInt()
    const val SURFACE_CONTAINER = 0xFF211F26.toInt()
    const val SURFACE_CONTAINER_HIGH = 0xFF2B2930.toInt()
    const val ON_SURFACE = 0xFFE6E0E9.toInt()
    const val ON_SURFACE_VARIANT = 0xFFCAC4D0.toInt()
    const val OUTLINE = 0xFF938F99.toInt()
    const val OUTLINE_VARIANT = 0xFF49454F.toInt()

    fun primary(seed: Int): Int = tone(seed, 80.0, 1.0)
    fun primaryContainer(seed: Int): Int = tone(seed, 30.0, 1.0)
    fun onPrimaryContainer(seed: Int): Int = tone(seed, 90.0, 1.0)
    fun secondaryContainer(seed: Int): Int = tone(seed, 30.0, 0.35)
    fun onSecondaryContainer(seed: Int): Int = tone(seed, 90.0, 0.35)

    fun withAlpha(color: Int, opacity: Float): Int {
        val a = (((color ushr 24) and 0xFF) * opacity.coerceIn(0f, 1f)).roundToInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    fun swapAlpha(color: Int, alpha01: Float): Int {
        val a = (alpha01.coerceIn(0f, 1f) * 255f).roundToInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    fun tone(color: Int, targetTone: Double, chroma: Double): Int {
        val lab = toLab(color)
        var a = lab[1] * chroma
        var b = lab[2] * chroma
        for (i in 0 until 24) {
            val rgb = labToRgb(targetTone, a, b)
            if (rgb != -1) return 0xFF000000.toInt() or rgb
            a *= 0.88
            b *= 0.88
        }
        val rgb = labToRgb(targetTone, 0.0, 0.0)
        return 0xFF000000.toInt() or (if (rgb == -1) 0 else rgb)
    }

    private fun toLab(color: Int): DoubleArray {
        val r = srgbToLinear((color shr 16) and 0xFF)
        val g = srgbToLinear((color shr 8) and 0xFF)
        val bl = srgbToLinear(color and 0xFF)
        val x = (0.41233895 * r + 0.35762064 * g + 0.18051042 * bl) / 0.95047
        val y = 0.2126 * r + 0.7152 * g + 0.0722 * bl
        val z = (0.01932141 * r + 0.11916382 * g + 0.95034478 * bl) / 1.08883
        val fx = labF(x)
        val fy = labF(y)
        val fz = labF(z)
        return doubleArrayOf(116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))
    }

    private fun labToRgb(l: Double, a: Double, b: Double): Int {
        val fy = (l + 16.0) / 116.0
        val fx = fy + a / 500.0
        val fz = fy - b / 200.0
        val x = labFInv(fx) * 0.95047
        val y = labFInv(fy)
        val z = labFInv(fz) * 1.08883
        val r = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z
        val g = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z
        val bl = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z
        val eps = 1e-4
        if (r < -eps || g < -eps || bl < -eps || r > 1.0 + eps || g > 1.0 + eps || bl > 1.0 + eps) return -1
        return (linearToSrgb(r) shl 16) or (linearToSrgb(g) shl 8) or linearToSrgb(bl)
    }

    private fun srgbToLinear(c: Int): Double {
        val v = c / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun linearToSrgb(v: Double): Int {
        val clamped = v.coerceIn(0.0, 1.0)
        val s = if (clamped <= 0.0031308) clamped * 12.92 else 1.055 * clamped.pow(1.0 / 2.4) - 0.055
        return (s * 255.0).roundToInt()
    }

    private fun labF(t: Double): Double = if (t > 216.0 / 24389.0) cbrt(t) else (24389.0 / 27.0 * t + 16.0) / 116.0

    private fun labFInv(t: Double): Double {
        val t3 = t * t * t
        return if (t3 > 216.0 / 24389.0) t3 else (116.0 * t - 16.0) / (24389.0 / 27.0)
    }
}

object MoonlightColorUtil {

    fun categoryColor(category: ModuleCategory): Int = when (category) {
        ModuleCategories.COMBAT -> 0xFFFF6B6B.toInt()
        ModuleCategories.MOVEMENT -> 0xFF4ECDC4.toInt()
        ModuleCategories.PLAYER -> 0xFFFFD166.toInt()
        ModuleCategories.RENDER -> 0xFF9B72FF.toInt()
        ModuleCategories.WORLD -> 0xFF6BCB77.toInt()
        ModuleCategories.EXPLOIT -> 0xFFFF8C42.toInt()
        ModuleCategories.FUN -> 0xFFFF6EC7.toInt()
        else -> 0xFF64B5F6.toInt()
    }

    fun fadeBetween(color1: Int, color2: Int, offset: Float): Int {
        var o = offset
        if (o > 1f) o = 1f - (o % 1f)
        o = o.coerceIn(0f, 1f)
        val inv = 1f - o
        val r = (((color1 shr 16) and 0xFF) * inv + ((color2 shr 16) and 0xFF) * o).roundToInt()
        val g = (((color1 shr 8) and 0xFF) * inv + ((color2 shr 8) and 0xFF) * o).roundToInt()
        val b = ((color1 and 0xFF) * inv + (color2 and 0xFF) * o).roundToInt()
        return 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
    }

    fun gradientOffset(c1: Int, c2: Int, rawOffset: Double): Int {
        var offset = rawOffset
        if (offset > 1.0) {
            val left = offset % 1.0
            val off = offset.toLong()
            offset = if (off % 2L == 0L) left else 1.0 - left
        }
        return fadeBetween(c1, c2, offset.toFloat())
    }

    fun darker(color: Int, factor: Float): Int {
        val f = factor.coerceIn(0f, 1f)
        val r = (((color shr 16) and 0xFF) * f).roundToInt()
        val g = (((color shr 8) and 0xFF) * f).roundToInt()
        val b = ((color and 0xFF) * f).roundToInt()
        return (color and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
    }

    fun rainbow(counter: Int, speedSeconds: Float = 4f, saturation: Float = 0.72f, brightness: Float = 1f): Int {
        val periodMs = max(500.0, speedSeconds.toDouble() * 1000.0)
        val hue = (((System.currentTimeMillis() + counter * 120L) % periodMs.toLong()).toFloat() / periodMs.toFloat())
        return Color.HSBtoRGB(hue, saturation, brightness) or 0xFF000000.toInt()
    }

    fun astolfoRainbow(var2: Int, bright: Float = 1f, st: Float = 0.5f): Int {
        var v1 = (System.currentTimeMillis() % 2900L).toDouble() / 2900.0
        v1 = (v1 + var2.toDouble() / 40.0) % 1.0
        var hue = v1.toFloat()
        if (hue > 0.5f) hue = 0.5f - (hue - 0.5f)
        hue += 0.5f
        return Color.HSBtoRGB(hue, st, bright) or 0xFF000000.toInt()
    }

    fun easeOutCubic(t: Float): Float {
        val x = 1f - t.coerceIn(0f, 1f)
        return 1f - x * x * x
    }

    fun easeInOutQuad(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 2f * x * x else 1f - (-2f * x + 2f).pow(2) / 2f
    }

    fun easeOutExpo(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x >= 1f) 1f else 1f - 2f.pow(-10f * x)
    }

    fun easeOutBack(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        val c1 = 1.70158f
        val c3 = c1 + 1f
        return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2)
    }
}
