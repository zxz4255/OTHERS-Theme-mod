@file:Suppress("TooManyFunctions", "LongParameterList", "MagicNumber")

package net.ccbluex.liquidbounce.ui.jellonext

import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.blaze3d.systems.RenderSystem
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.copyPosePooled
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.gui.element.JelloNextGuiElementRenderState
import net.ccbluex.liquidbounce.ui.clickgui.glass.ClickGuiGlassBackdrop
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.util.Mth
import java.awt.Color
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 reproduction of Jello-Next's `ClientColorPalette` + `AetherisPalette` + `MoonShadowRenderer`
 * + Google Figure 2 Dynamic Island glass renderer.
 */
object JelloNextPalette {

    const val ON_SURFACE = 0xE4E2E3
    const val ON_SURFACE_VARIANT = 0xC4C7CB
    const val OUTLINE = 0x8E9196
    const val OUTLINE_VARIANT = 0x43474B
    const val STATUS_CAUTION = 0xB59A6B
    const val TERTIARY = 0xE1C0A8

    const val RADIUS_SM = 8.0f
    const val RADIUS_CARD = 10.0f
    const val RADIUS_MD = 14.0f

    enum class ClientColorPalette(
        val displayName: String,
        val primary: Int,
        val onPrimary: Int,
        val primaryContainer: Int,
        val onPrimaryContainer: Int,
        val sliderRing: Int,
        val surface: Int,
        val surfaceLowest: Int,
        val surfaceContainer: Int,
        val surfaceHigh: Int,
        val surfaceBright: Int,
        val statusActive: Int,
        val presetSwatches: IntArray,
    ) {
        MIST_SLATE(
            "Mist Slate",
            0xB9C8D7, 0x24323E, 0x8392A1, 0x15242F, 0x3A4855,
            0x131416, 0x0E0F10, 0x1E2022, 0x292B2E, 0x373A3E,
            0x7E9F8B,
            intArrayOf(0xB9C8D7, 0x9EADBC, 0x7E9F8B, 0xB59A6B, 0xE1C0A8, 0xE4E2E3),
        ),
        SAGE_MOSS(
            "Sage Moss",
            0xAFC4B5, 0x1E2C23, 0x7E9687, 0x142018, 0x38493E,
            0x131514, 0x0E100F, 0x1E211F, 0x292D2A, 0x373C39,
            0x8BA896,
            intArrayOf(0xAFC4B5, 0x8CA695, 0xA8B59B, 0xB8A682, 0xC8D1C4, 0xE2E5E1),
        ),
        WARM_SAND(
            "Warm Sand",
            0xD6C3B0, 0x32271D, 0xA38D79, 0x231A12, 0x4E4135,
            0x161413, 0x100F0E, 0x22201E, 0x2E2B28, 0x3D3935,
            0x99A88E,
            intArrayOf(0xD6C3B0, 0xC2AB96, 0xA38D79, 0xB89B7C, 0x99A88E, 0xE7E2DC),
        ),
        DUSTY_ROSE(
            "Dusty Rose",
            0xD3B8BF, 0x332227, 0x9E828A, 0x24171B, 0x4D393F,
            0x161314, 0x100E0F, 0x221E20, 0x2E282A, 0x3D3638,
            0x93A69A,
            intArrayOf(0xD3B8BF, 0xB999A2, 0x9E828A, 0xC4A7A0, 0x93A69A, 0xE6E0E2),
        ),
        ASH_LAVENDER(
            "Ash Lavender",
            0xC1BBD6, 0x262236, 0x8B84A3, 0x1A1727, 0x3F3A52,
            0x141317, 0x0F0E11, 0x1F1E24, 0x2B2931, 0x393741,
            0x8EA89D,
            intArrayOf(0xC1BBD6, 0xA49CBD, 0x8B84A3, 0xB5A6BC, 0x8EA89D, 0xE3E1E8),
        ),
        TITANIUM_MONO(
            "Titanium Mono",
            0xD4D6D9, 0x1F2022, 0x989B9F, 0x141517, 0x3E4044,
            0x131314, 0x0E0E0F, 0x1F2020, 0x2A2A2B, 0x39393A,
            0xA8B0AC,
            intArrayOf(0xD4D6D9, 0xB4B7BC, 0x989B9F, 0x7A7D82, 0xA8B0AC, 0xE8E9EB),
        ),
        WALLPAPER_AUTO(
            "Wallpaper Auto",
            0xD3B8BF, 0x332227, 0x9E828A, 0x24171B, 0x4D393F,
            0x151314, 0x0F0E0F, 0x211E20, 0x2D292B, 0x3C3638,
            0x93A69A,
            intArrayOf(0xD3B8BF, 0xB999A2, 0x9E828A, 0xC4A7A0, 0x93A69A, 0xE6E0E2),
        );

        companion object {
            fun fromName(raw: String?): ClientColorPalette {
                if (raw != null) {
                    for (p in entries) {
                        if (p.displayName.equals(raw.trim(), ignoreCase = true) || p.name.equals(raw.trim(), ignoreCase = true)) {
                            return p
                        }
                    }
                }
                return MIST_SLATE
            }
        }
    }

    class MorandiTokens(
        val primary: Int,
        val onPrimary: Int,
        val primaryContainer: Int,
        val onPrimaryContainer: Int,
        val sliderRing: Int,
        val surface: Int,
        val surfaceLowest: Int,
        val surfaceContainer: Int,
        val surfaceHigh: Int,
        val surfaceBright: Int,
        val statusActive: Int,
        val presetSwatches: IntArray,
    )

    enum class ClientFontFamily(
        val displayName: String,
        val boldFace: String,
        val mediumFace: String,
        val regularFace: String,
        val opticalScale: Float,
    ) {
        GOOGLE_SANS("Google Sans", "Jello GoogleSans Bold", "Jello GoogleSans Medium", "Jello GoogleSans Regular", 1.00f),
        INTER("Inter", "Inter Bold", "Inter Medium", "Inter Regular", 0.96f),
        SF_UI("SF UI", "Jello SFUI Bold", "Jello SFUI Medium", "Jello SFUI Regular", 1.00f),
        PLUS_JAKARTA("Jakarta", "Jello Jakarta Bold", "Jello Jakarta Medium", "Jello Jakarta Regular", 0.96f),
        ROBOTO("Roboto", "Jello Roboto Bold", "Jello Roboto Medium", "Jello Roboto Regular", 1.00f);

        companion object {
            fun fromName(raw: String?): ClientFontFamily {
                if (raw != null) {
                    for (f in entries) {
                        if (f.displayName.equals(raw.trim(), ignoreCase = true) || f.name.equals(raw.trim(), ignoreCase = true)) {
                            return f
                        }
                    }
                }
                return GOOGLE_SANS
            }
        }
    }

    enum class FontRole(val baseSize: Float, val useBold: Boolean) {
        HEADLINE_LG(18.5f, true),
        HEADLINE_MD(15.0f, true),
        TITLE_SM(13.5f, true),
        BODY_MD(12.2f, false),
        LABEL_LG(12.2f, true),
        LABEL_SM(11.0f, true),
        CHAT_BODY(11.8f, false),
        MONO_SM(10.8f, true),
        ISLAND_ART(14.5f, false),
        HELVETICA_LIGHT(22.0f, false),
    }

    // Live global theme parameters synced from ModuleJelloNextHud (with exact Jello-Next defaults)
    var activeFontFamily: ClientFontFamily = ClientFontFamily.GOOGLE_SANS
    var hudBgRgb: Int = 0x131720
    var hudBgAlpha: Float = 0.56f
    var hudBlurStrength: Float = 12.0f
    var fluidStyleIndex: Int = 0
    var smokeHighlightRgb: Int = 0xF4F6FA
    var smokeHighlightMix: Float = 0.55f
    var smokeSaturation: Float = 1.00f
    var smokeSpeed: Float = 1.00f
    var shadowEnabled: Boolean = true
    var shadowStrength: Float = 0.65f
    var shadowRadius: Float = 14.0f
    var shadowOffsetY: Float = 1.5f
    var bloomEnabled: Boolean = true
    var bloomStrength: Float = 0.35f
    var bloomRadius: Float = 16.0f
    var standeeMode: String = "Auto"
    var standeeOpacity: Float = 0.90f

    /** Optional override backdrop texture (used on Main Menu where live blurred wallpaper is bound). */
    var customBackdropOverride: TextureSetup? = null

    private var fromPalette = ClientColorPalette.MIST_SLATE
    private var targetPalette = ClientColorPalette.MIST_SLATE
    private var paletteBlend = 1.0f
    private var lastPaletteTickNs = 0L
    private var smoothedWallpaperHue = -1.0f
    private var lastHueTickNs = 0L
    private var cachedTokens: MorandiTokens? = null
    private var cachedTokensNs = 0L
    private val hsbA = FloatArray(3)
    private val hsbB = FloatArray(3)

    fun activePalette(): ClientColorPalette = targetPalette

    fun setActivePalette(palette: ClientColorPalette, animate: Boolean = true) {
        if (palette == targetPalette && paletteBlend >= 0.999f) return
        if (!animate) {
            fromPalette = palette
            targetPalette = palette
            paletteBlend = 1.0f
        } else {
            fromPalette = targetPalette
            targetPalette = palette
            paletteBlend = 0.0f
            lastPaletteTickNs = System.nanoTime()
        }
        cachedTokens = null
    }

    fun deriveMorandiFromHue(hue01: Float): MorandiTokens {
        val h = hue01 - floor(hue01)
        val primary = hsbRgb(h, 0.16f, 0.84f)
        val onPrimary = hsbRgb(h, 0.26f, 0.20f)
        val primaryContainer = hsbRgb(h, 0.17f, 0.63f)
        val onPrimaryContainer = hsbRgb(h, 0.28f, 0.14f)
        val sliderRing = hsbRgb(h, 0.22f, 0.31f)
        val surface = hsbRgb(h, 0.08f, 0.088f)
        val surfaceLowest = hsbRgb(h, 0.08f, 0.060f)
        val surfaceContainer = hsbRgb(h, 0.09f, 0.130f)
        val surfaceHigh = hsbRgb(h, 0.09f, 0.175f)
        val surfaceBright = hsbRgb(h, 0.09f, 0.230f)
        val sageHue = 0.40f + sin(h * Math.PI * 2.0).toFloat() * 0.03f
        val statusActive = hsbRgb(sageHue, 0.16f, 0.65f)
        val swatches = intArrayOf(
            primary,
            hsbRgb(h, 0.18f, 0.72f),
            primaryContainer,
            hsbRgb((h + 0.08f) % 1.0f, 0.16f, 0.74f),
            statusActive,
            hsbRgb(h, 0.04f, 0.89f),
        )
        return MorandiTokens(
            primary, onPrimary, primaryContainer, onPrimaryContainer, sliderRing,
            surface, surfaceLowest, surfaceContainer, surfaceHigh, surfaceBright,
            statusActive, swatches,
        )
    }

    private fun hsbRgb(h: Float, s: Float, b: Float): Int {
        return Color.HSBtoRGB(h, s.coerceIn(0f, 1f), b.coerceIn(0f, 1f)) and 0x00FFFFFF
    }

    fun previewTokensFor(pal: ClientColorPalette): MorandiTokens {
        if (pal == ClientColorPalette.WALLPAPER_AUTO) {
            val targetHue = JelloNextAssetManager.activeAccentHue()
            val now = System.nanoTime()
            if (smoothedWallpaperHue < 0f) {
                smoothedWallpaperHue = targetHue
                lastHueTickNs = now
            } else {
                val dt = ((now - lastHueTickNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.08f)
                lastHueTickNs = now
                var diff = targetHue - smoothedWallpaperHue
                while (diff > 0.5f) diff -= 1.0f
                while (diff < -0.5f) diff += 1.0f
                smoothedWallpaperHue += diff * (1.0f - exp(-7.0f * dt))
                smoothedWallpaperHue -= floor(smoothedWallpaperHue)
            }
            return deriveMorandiFromHue(smoothedWallpaperHue)
        }
        return MorandiTokens(
            pal.primary, pal.onPrimary, pal.primaryContainer, pal.onPrimaryContainer, pal.sliderRing,
            pal.surface, pal.surfaceLowest, pal.surfaceContainer, pal.surfaceHigh, pal.surfaceBright,
            pal.statusActive, pal.presetSwatches,
        )
    }

    private fun lerpRgb(a: Int, b: Int, t: Float): Int {
        val c = t.coerceIn(0f, 1f)
        val r = (((a shr 16) and 0xFF) + (((b shr 16) and 0xFF) - ((a shr 16) and 0xFF)) * c).roundToInt()
        val g = (((a shr 8) and 0xFF) + (((b shr 8) and 0xFF) - ((a shr 8) and 0xFF)) * c).roundToInt()
        val bl = ((a and 0xFF) + ((b and 0xFF) - (a and 0xFF)) * c).roundToInt()
        return (r shl 16) or (g shl 8) or bl
    }

    private fun lerpTokens(a: MorandiTokens, b: MorandiTokens, t: Float): MorandiTokens {
        val sw = IntArray(min(a.presetSwatches.size, b.presetSwatches.size)) { i ->
            lerpRgb(a.presetSwatches[i], b.presetSwatches[i], t)
        }
        return MorandiTokens(
            lerpRgb(a.primary, b.primary, t),
            lerpRgb(a.onPrimary, b.onPrimary, t),
            lerpRgb(a.primaryContainer, b.primaryContainer, t),
            lerpRgb(a.onPrimaryContainer, b.onPrimaryContainer, t),
            lerpRgb(a.sliderRing, b.sliderRing, t),
            lerpRgb(a.surface, b.surface, t),
            lerpRgb(a.surfaceLowest, b.surfaceLowest, t),
            lerpRgb(a.surfaceContainer, b.surfaceContainer, t),
            lerpRgb(a.surfaceHigh, b.surfaceHigh, t),
            lerpRgb(a.surfaceBright, b.surfaceBright, t),
            lerpRgb(a.statusActive, b.statusActive, t),
            sw,
        )
    }

    fun liveTokens(): MorandiTokens {
        val now = System.nanoTime()
        val cached = cachedTokens
        if (cached != null && now - cachedTokensNs < 4_000_000L) return cached

        if (paletteBlend < 1.0f) {
            val dt = if (lastPaletteTickNs == 0L) 0.016f else ((now - lastPaletteTickNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.08f)
            lastPaletteTickNs = now
            paletteBlend = min(1.0f, paletteBlend + dt * 4.2f)
        }
        val blend = fluentEase(paletteBlend)
        val resolved = if (blend >= 0.999f) {
            previewTokensFor(targetPalette)
        } else {
            lerpTokens(previewTokensFor(fromPalette), previewTokensFor(targetPalette), blend)
        }
        cachedTokens = resolved
        cachedTokensNs = now
        return resolved
    }

    fun primary(): Int = liveTokens().primary
    fun onPrimary(): Int = liveTokens().onPrimary
    fun primaryContainer(): Int = liveTokens().primaryContainer
    fun onPrimaryContainer(): Int = liveTokens().onPrimaryContainer
    fun sliderRing(): Int = liveTokens().sliderRing
    fun surface(): Int = liveTokens().surface
    fun surfaceLowest(): Int = liveTokens().surfaceLowest
    fun surfaceContainer(): Int = liveTokens().surfaceContainer
    fun surfaceHigh(): Int = liveTokens().surfaceHigh
    fun surfaceBright(): Int = liveTokens().surfaceBright
    fun statusActive(): Int = liveTokens().statusActive
    fun presetSwatches(): IntArray = liveTokens().presetSwatches

    fun rgba(rgb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255.0f).roundToInt().coerceIn(0, 255)
        return ARGB.color(a, (rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF)
    }

    fun lerpRgba(rgbA: Int, rgbB: Int, t: Float, alpha: Float): Int {
        return rgba(lerpRgb(rgbA, rgbB, t), alpha)
    }

    fun fluentEase(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        val inv = 1.0f - x
        return 1.0f - inv * inv * inv * (1.0f - 0.15f * x)
    }

    fun easeOutBackSoft(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        val c1 = 1.15f
        val c3 = c1 + 1.0f
        val u = x - 1.0f
        return 1.0f + c3 * u * u * u + c1 * u * u
    }

    fun approach(current: Float, target: Float, speed: Float, dt: Float): Float {
        val k = 1.0f - exp(-speed * dt.coerceIn(0.001f, 0.08f))
        val next = current + (target - current) * k
        return if (abs(target - next) < 0.0015f) target else next
    }

    // -------------------------------------------------------------------------
    // Typography Helpers
    // -------------------------------------------------------------------------

    private fun faceFor(role: FontRole): String = when (role) {
        FontRole.ISLAND_ART -> "Jello Artistic"
        FontRole.HELVETICA_LIGHT -> "Jello Helvetica Light"
        else -> if (role.useBold) activeFontFamily.boldFace else activeFontFamily.mediumFace
    }

    private fun sizeFor(role: FontRole, customSize: Float = -1f): Float {
        val raw = if (customSize > 0f) customSize else role.baseSize
        return if (role == FontRole.ISLAND_ART || role == FontRole.HELVETICA_LIGHT) raw else raw * activeFontFamily.opticalScale
    }

    fun measureText(role: FontRole, text: String, customSize: Float = -1f): Float {
        if (text.isEmpty()) return 0f
        return UiDraw.measureText(text, sizeFor(role, customSize), customFamily = faceFor(role))
    }

    fun lineHeight(role: FontRole, customSize: Float = -1f): Float {
        return UiDraw.lineHeight(sizeFor(role, customSize), customFamily = faceFor(role))
    }

    fun ellipsize(role: FontRole, text: String, maxWidth: Float, customSize: Float = -1f): String {
        if (text.isEmpty() || maxWidth <= 0f) return ""
        if (measureText(role, text, customSize) <= maxWidth) return text
        val dots = "..."
        val dotsW = measureText(role, dots, customSize)
        if (maxWidth <= dotsW) return ""
        val targetW = maxWidth - dotsW
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (measureText(role, text.substring(0, mid), customSize) <= targetW) {
                lo = mid
            } else {
                hi = mid - 1
            }
        }
        return text.substring(0, lo).trimEnd() + dots
    }

    fun strokeBox(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        borderWidth: Float,
        borderColor: Int,
        radius: Float = 0f,
    ) {
        UiDraw.fillBox(
            ctx,
            x,
            y,
            w,
            h,
            0,
            radius = radius,
            borderColor = borderColor,
            borderWidth = borderWidth,
        )
    }

    fun drawText(
        ctx: GuiGraphicsExtractor,
        role: FontRole,
        text: String,
        x: Float,
        y: Float,
        argb: Int,
        alignX: Int = -1,
        alignY: Int = 0,
        shadow: Boolean = false,
        customSize: Float = -1f,
    ): Float {
        if (text.isEmpty() || (argb ushr 24) == 0) return 0f
        val fs = sizeFor(role, customSize)
        val fam = faceFor(role)
        val tw = UiDraw.measureText(text, fs, customFamily = fam)
        val lh = UiDraw.lineHeight(fs, customFamily = fam)
        val dx = when {
            alignX == 0 -> x - tw * 0.5f
            alignX > 0 -> x - tw
            else -> x
        }
        val dy = when {
            alignY == 0 -> y - lh * 0.5f
            alignY > 0 -> y - lh
            else -> y
        }
        return UiDraw.drawText(ctx, text, dx, dy, fs, argb, shadow = shadow, customFamily = fam)
    }

    // -------------------------------------------------------------------------
    // GPU Shadow, Outer Bloom, Frosted Acrylic Glass & 5-Style Fluid Smoke
    // -------------------------------------------------------------------------

    fun drawAlignedShadow(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        alpha: Float,
        exteriorCutout: Boolean = true,
    ) {
        if (!shadowEnabled || shadowStrength <= 0.005f || alpha <= 0.004f || w <= 1f || h <= 1f) return
        val totalA = (alpha * shadowStrength * 1.35f).coerceIn(0f, 2.25f)
        if (totalA <= 0.004f) return
        val spread = shadowRadius.coerceIn(2f, 44f)
        val offY = shadowOffsetY.coerceIn(-12f, 12f)
        val pad = spread * 2.2f + abs(offY) + 3f
        ctx.guiRenderState.addGuiElement(
            JelloNextGuiElementRenderState.shadow(
                x, y, w, h, radius, spread, offY, 0x05070B, totalA, exteriorCutout,
                ctx.copyPosePooled(),
                ctx.scissorStack.peek(),
                ctx.getBounds(x - pad, y - pad, x + w + pad, y + h + pad),
            )
        )
    }

    fun drawAlignedBloom(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        rgb: Int,
        alpha: Float,
        exteriorCutout: Boolean = true,
    ) {
        if (!bloomEnabled || bloomStrength <= 0.005f || alpha <= 0.004f || w <= 1f || h <= 1f) return
        val totalA = (alpha * bloomStrength * 1.15f).coerceIn(0f, 2.25f)
        if (totalA <= 0.004f) return
        val spread = bloomRadius.coerceIn(2f, 44f)
        val pad = spread * 2.2f + 3f
        ctx.guiRenderState.addGuiElement(
            JelloNextGuiElementRenderState.bloom(
                x, y, w, h, radius, spread, rgb and 0x00FFFFFF, totalA, exteriorCutout,
                ctx.copyPosePooled(),
                ctx.scissorStack.peek(),
                ctx.getBounds(x - pad, y - pad, x + w + pad, y + h + pad),
            )
        )
    }

    fun resolveBackdropTexture(useBlur: Boolean): TextureSetup? {
        if (!useBlur || hudBlurStrength <= 0.25f) return null
        customBackdropOverride?.let { return it }
        if (mc.level != null) {
            val strength = (hudBlurStrength / 10.0f).coerceIn(0.25f, 2.80f)
            return ClickGuiGlassBackdrop.request(strength, vibrance = 1.04f)
        }
        return null
    }

    fun drawAcrylicPanel(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        fillRgb: Int,
        fillAlpha: Float,
        shadowAlpha: Float,
        useBlur: Boolean,
        bloomRgb: Int = primary(),
        panelVisibility: Float = 1.0f,
    ) {
        if (w <= 1.0f || h <= 1.0f) return
        if (shadowAlpha > 0.005f) {
            drawAlignedShadow(ctx, x, y, w, h, radius, shadowAlpha * 1.45f, exteriorCutout = true)
            drawAlignedBloom(ctx, x, y, w, h, radius, bloomRgb, shadowAlpha * 0.85f, exteriorCutout = true)
        }

        val backdrop = resolveBackdropTexture(useBlur)
        val blurMix = if (backdrop != null) (hudBlurStrength / 14.0f).coerceIn(0.15f, 1.0f) else 0.0f
        val fillArgb = rgba(fillRgb, fillAlpha.coerceIn(0f, 1f))
        ctx.guiRenderState.addGuiElement(
            JelloNextGuiElementRenderState.acrylicGlass(
                x, y, w, h, radius,
                fillArgb,
                blurMix,
                panelVisibility.coerceIn(0f, 1f),
                backdrop,
                ctx.copyPosePooled(),
                ctx.scissorStack.peek(),
                ctx.getBounds(x - 2f, y - 2f, x + w + 2f, y + h + 2f),
            )
        )
    }

    fun resolveFluidSecondaryRgb(systemCrestRgb: Int): Int {
        val baseRgb = systemCrestRgb and 0x00FFFFFF
        val hiMix = smokeHighlightMix.coerceIn(0f, 1f)
        if (hiMix <= 0.005f) return baseRgb
        val userRgb = smokeHighlightRgb and 0x00FFFFFF
        Color.RGBtoHSB((baseRgb shr 16) and 0xFF, (baseRgb shr 8) and 0xFF, baseRgb and 0xFF, hsbA)
        Color.RGBtoHSB((userRgb shr 16) and 0xFF, (userRgb shr 8) and 0xFF, userRgb and 0xFF, hsbB)

        val outH = hsbA[0]
        val sysS = hsbA[1]
        val sysV = hsbA[2]
        val userS = hsbB[1]
        val userV = hsbB[2].coerceIn(0.24f, 1.00f)
        val outV = Mth.lerp(hiMix, sysV, userV)
        val targetS = if (userS < 0.10f) {
            max(sysS * 0.48f, 0.09f)
        } else {
            max(sysS * 0.72f, userS * 0.78f).coerceIn(0.14f, 0.82f)
        }
        val outS = Mth.lerp(hiMix, sysS, targetS)
        return Color.HSBtoRGB(outH, outS.coerceIn(0f, 1f), outV.coerceIn(0f, 1f)) and 0x00FFFFFF
    }

    fun drawSmokePill(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        accentRgb: Int,
        alpha: Float,
        seed: Float,
        textSafe: Boolean = false,
    ) {
        if (w <= 0.5f || h <= 0.5f || alpha <= 0.005f) return
        val baseAccent = if (accentRgb == 0) primary() else (accentRgb and 0x00FFFFFF)
        Color.RGBtoHSB((baseAccent shr 16) and 0xFF, (baseAccent shr 8) and 0xFF, baseAccent and 0xFF, hsbA)
        val h0 = hsbA[0]
        val hDeep = (h0 + 0.025f) % 1.0f
        val palSec = primaryContainer()
        Color.RGBtoHSB((palSec shr 16) and 0xFF, (palSec shr 8) and 0xFF, palSec and 0xFF, hsbB)
        val hCrest = if (accentRgb == 0) hsbB[0] else ((h0 - 0.045f + 1.0f) % 1.0f)

        val satMul = smokeSaturation.coerceIn(0f, 2f)
        val spdMul = smokeSpeed.coerceIn(0f, 3f)
        val smokeA = Color.HSBtoRGB(hDeep, (0.64f * satMul).coerceIn(0f, 1f), 0.46f) and 0x00FFFFFF
        var smokeC = Color.HSBtoRGB(hCrest, (0.24f * satMul).coerceIn(0f, 0.78f), 0.96f) and 0x00FFFFFF
        smokeC = resolveFluidSecondaryRgb(smokeC)

        val timeSec = ((System.nanoTime() % 3_600_000_000_000L) / 1_000_000_000.0f) * spdMul
        val seed01 = (seed * 0.137f) - floor(seed * 0.137f)

        ctx.guiRenderState.addGuiElement(
            JelloNextGuiElementRenderState.fluid(
                x, y, w, h, radius,
                rgba(smokeA, alpha),
                smokeC,
                fluidStyleIndex,
                textSafe,
                seed01,
                timeSec,
                ctx.copyPosePooled(),
                ctx.scissorStack.peek(),
                ctx.getBounds(x - 2f, y - 2f, x + w + 2f, y + h + 2f),
            )
        )
    }

    // -------------------------------------------------------------------------
    // Signature Jello-Next Controls: Glass Toggle & Guitar-Pick Fluent Slider
    // -------------------------------------------------------------------------

    fun drawGlassToggle(ctx: GuiGraphicsExtractor, x: Float, y: Float, progress: Float, alpha: Float) {
        val w = 44.0f
        val h = 22.0f
        val p = progress.coerceIn(0f, 1f)

        UiDraw.fillBox(ctx, x, y, w, h, rgba(surfaceLowest(), 0.84f * alpha), radius = h * 0.5f)

        if (p > 0.04f) {
            drawSmokePill(ctx, x, y, w, h, h * 0.5f, primary(), p * 0.94f * alpha, (x + y) * 0.013f)
        }

        if (p > 0.14f) {
            val onVis = ((p - 0.14f) / 0.86f).coerceIn(0f, 1f)
            val phase = (System.nanoTime() / 1_000_000_000.0f) * 3.6f + x * 0.03f
            val barCol = rgba(0xF6F9FF, 0.62f * onVis * alpha)
            val midY = y + h * 0.5f
            for (i in 0 until 4) {
                val bh = 3.5f + (0.5f + 0.5f * sin(phase + i * 1.4f)) * 6.0f
                UiDraw.fillBox(ctx, x + 6.0f + i * 3.1f, midY - bh * 0.5f, 1.4f, bh, barCol, radius = 0.7f)
            }
        }

        val thumbSize = 16.0f
        val thumbX = x + 3.0f + p * (w - thumbSize - 6.0f)
        val thumbY = y + (h - thumbSize) * 0.5f
        val thumbRadius = Mth.lerp(p, thumbSize * 0.5f, 4.4f)
        UiDraw.fillBox(ctx, thumbX, thumbY + 1.0f, thumbSize, thumbSize, rgba(0x000000, 0.28f * alpha), radius = thumbRadius)
        val thumbColor = lerpRgba(ON_SURFACE_VARIANT, surfaceHigh(), p, (0.88f + 0.12f * p) * alpha)
        UiDraw.fillBox(ctx, thumbX, thumbY, thumbSize, thumbSize, thumbColor, radius = thumbRadius)

        if (p > 0.15f) {
            BocchiVectorIcons.drawToggleHairpinInlay(ctx, thumbX + thumbSize * 0.5f, thumbY + thumbSize * 0.5f, thumbSize, p, alpha)
        } else {
            val dot = 4.0f
            UiDraw.fillBox(
                ctx,
                thumbX + (thumbSize - dot) * 0.5f,
                thumbY + (thumbSize - dot) * 0.5f,
                dot,
                dot,
                rgba(surfaceLowest(), 0.55f * (1.0f - p) * alpha),
                radius = 2.0f,
            )
        }
    }

    fun drawFluentSlider(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        ratio: Float,
        hoverScale: Float,
        pluckEnergy: Float = 0f,
        alpha: Float = 1f,
    ) {
        val r = ratio.coerceIn(0f, 1f)
        val trackH = 6.5f
        val trackY = y + 4.8f
        val trackR = trackH * 0.5f
        val cy = trackY + trackH * 0.5f

        UiDraw.fillBox(ctx, x, trackY, w, trackH, rgba(surfaceLowest(), 0.82f * alpha), radius = trackR)

        val activeFillRgb = lerpRgba(primaryContainer(), primary(), 0.58f, 1.0f) and 0x00FFFFFF
        val fillW = max(trackH, w * r)
        val smokeSeed = x * 0.017f + y * 0.031f
        if (pluckEnergy > 0.015f && fillW > 14.0f) {
            val phase = (System.nanoTime() / 1_000_000_000.0f) * 40.0f
            val amp = 1.6f * pluckEnergy * sin(phase)
            drawSmokePill(ctx, x, trackY + amp * 0.45f, fillW, trackH, trackR, activeFillRgb, 0.96f * alpha, smokeSeed)
        } else {
            drawSmokePill(ctx, x, trackY, fillW, trackH, trackR, activeFillRgb, 0.95f * alpha, smokeSeed)
        }

        val scale = 1.0f + 0.14f * hoverScale.coerceIn(0f, 1f)
        val thumbR = 7.4f * scale
        val cx = x + w * r
        val tilt = sin((System.nanoTime() / 1_000_000_000.0f) * 16.0f) * 9.0f * pluckEnergy + hoverScale * 7.0f
        BocchiVectorIcons.drawGuitarPickThumb(ctx, cx, cy, thumbR, tilt, sliderRing(), ON_SURFACE, alpha)
    }

    // -------------------------------------------------------------------------
    // Google Figure 2 Smoked-Glass Stadium Pill + Icon-Dyed Top Rim + 3D GIF
    // -------------------------------------------------------------------------

    fun drawFigure2GlassPill(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        centerX: Float,
        glowRgb: FloatArray,
        breath: Float,
        morphFlash: Float,
        alpha: Float,
    ) {
        if (w <= 4f || h <= 4f || alpha <= 0.01f) return
        val radius = h * 0.5f

        drawAlignedShadow(ctx, x, y + 1.5f, w, h, radius, 0.58f * alpha, exteriorCutout = true)

        // Pass 1: Real blurred frosted-glass base inside stadium
        val backdrop = resolveBackdropTexture(true)
        if (backdrop != null) {
            ctx.guiRenderState.addGuiElement(
                JelloNextGuiElementRenderState.acrylicGlass(
                    x, y, w, h, radius,
                    rgba(hudBgRgb, (hudBgAlpha * 0.96f).coerceIn(0.05f, 0.96f)),
                    (hudBlurStrength / 14.0f).coerceIn(0.15f, 1.0f),
                    alpha.coerceIn(0f, 1f),
                    backdrop,
                    ctx.copyPosePooled(),
                    ctx.scissorStack.peek(),
                    ctx.getBounds(x - 2f, y - 2f, x + w + 2f, y + h + 2f),
                )
            )
        } else {
            val topCol = rgba(
                (((hudBgRgb shr 16) and 0xFF) * 1.18f + 4f).roundToInt().coerceIn(0, 255) shl 16 or
                    ((((hudBgRgb shr 8) and 0xFF) * 1.18f + 4f).roundToInt().coerceIn(0, 255) shl 8) or
                    ((hudBgRgb and 0xFF) * 1.18f + 4f).roundToInt().coerceIn(0, 255),
                (hudBgAlpha * 0.94f).coerceIn(0.05f, 0.96f) * alpha,
            )
            val botCol = rgba(
                (((hudBgRgb shr 16) and 0xFF) * 0.68f).roundToInt().coerceIn(0, 255) shl 16 or
                    ((((hudBgRgb shr 8) and 0xFF) * 0.68f).roundToInt().coerceIn(0, 255) shl 8) or
                    ((hudBgRgb and 0xFF) * 0.68f).roundToInt().coerceIn(0, 255),
                (hudBgAlpha * 1.14f).coerceIn(0.06f, 0.98f) * alpha,
            )
            UiDraw.fillCssBox(ctx, x, y, w, h, radius, radius, radius, radius, topCol, topCol, botCol, botCol)
        }

        // Pass 2: Focused refracted icon-color light pool inside upper-center glass beneath perched character
        val glowInt = rgbFloatsToInt(glowRgb)
        drawRadialGlow(
            ctx,
            centerX,
            y + 5.5f,
            min(w * 0.42f, 64f) + morphFlash * 16f,
            h * 0.44f,
            glowInt,
            (0.24f * breath + 0.22f * morphFlash) * alpha,
        )

        // Pass 3: Whisper-thin anti-aliased stadium rim dyed on the top curve by the perched GIF's dominant color!
        val segsPerCorner = 18
        val totalPts = (segsPerCorner + 1) * 4
        val px = FloatArray(totalPts)
        val py = FloatArray(totalPts)
        val nx = FloatArray(totalPts)
        val ny = FloatArray(totalPts)
        val corners = arrayOf(
            floatArrayOf(x + w - radius, y + radius, -90f, 0f),
            floatArrayOf(x + w - radius, y + h - radius, 0f, 90f),
            floatArrayOf(x + radius, y + h - radius, 90f, 180f),
            floatArrayOf(x + radius, y + radius, 180f, 270f),
        )
        var idx = 0
        for (c in corners) {
            for (i in 0..segsPerCorner) {
                val rad = Math.toRadians((c[2] + (c[3] - c[2]) * (i.toFloat() / segsPerCorner)).toDouble())
                val cs = cos(rad).toFloat()
                val sn = sin(rad).toFloat()
                px[idx] = c[0] + cs * radius
                py[idx] = c[1] + sn * radius
                nx[idx] = cs
                ny[idx] = sn
                idx++
            }
        }

        val dyeR = Mth.lerp(0.32f, glowRgb[0], 1.0f)
        val dyeG = Mth.lerp(0.32f, glowRgb[1], 1.0f)
        val dyeB = Mth.lerp(0.32f, glowRgb[2], 1.0f)
        val halfSpan = max(22f, w * 0.44f)
        val rimColors = IntArray(totalPts)
        for (i in 0 until totalPts) {
            val upFactor = (-ny[i]).coerceIn(0f, 1f)
            val topMask = upFactor.pow(1.15f)
            val dx = (px[i] - centerX) / halfSpan
            val iconDye = topMask * exp(-dx * dx * 1.45f)
            val botSubtle = ny[i].coerceIn(0f, 1f) * 0.03f
            val r = Mth.lerp(iconDye, 0.78f, dyeR)
            val g = Mth.lerp(iconDye, 0.82f, dyeG)
            val b = Mth.lerp(iconDye, 0.90f, dyeB)
            val a = ((0.115f + botSubtle + iconDye * (0.40f * breath + 0.24f * morphFlash)) * alpha).coerceIn(0f, 0.82f)
            rimColors[i] = ARGB.color(
                (a * 255f).roundToInt().coerceIn(0, 255),
                (r * 255f).roundToInt().coerceIn(0, 255),
                (g * 255f).roundToInt().coerceIn(0, 255),
                (b * 255f).roundToInt().coerceIn(0, 255),
            )
        }

        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = ctx.getBounds(x - 2f, y - 2f, x + w + 2f, y + h + 2f),
        ) { pose ->
            for (i in 0 until totalPts) {
                val k0 = i
                val k1 = (i + 1) % totalPts
                val c0 = rimColors[k0]
                val c1 = rimColors[k1]
                val c0Zero = c0 and 0x00FFFFFF
                val c1Zero = c1 and 0x00FFFFFF

                // Outer feather (px -> px + nx * 0.85)
                addVertexWith2DPose(pose, px[k0], py[k0]).setColor(c0)
                addVertexWith2DPose(pose, px[k0] + nx[k0] * 0.85f, py[k0] + ny[k0] * 0.85f).setColor(c0Zero)
                addVertexWith2DPose(pose, px[k1] + nx[k1] * 0.85f, py[k1] + ny[k1] * 0.85f).setColor(c1Zero)

                addVertexWith2DPose(pose, px[k0], py[k0]).setColor(c0)
                addVertexWith2DPose(pose, px[k1] + nx[k1] * 0.85f, py[k1] + ny[k1] * 0.85f).setColor(c1Zero)
                addVertexWith2DPose(pose, px[k1], py[k1]).setColor(c1)

                // Inner feather (px - nx * 1.15 -> px)
                addVertexWith2DPose(pose, px[k0] - nx[k0] * 1.15f, py[k0] - ny[k0] * 1.15f).setColor(c0Zero)
                addVertexWith2DPose(pose, px[k0], py[k0]).setColor(c0)
                addVertexWith2DPose(pose, px[k1], py[k1]).setColor(c1)

                addVertexWith2DPose(pose, px[k0] - nx[k0] * 1.15f, py[k0] - ny[k0] * 1.15f).setColor(c0Zero)
                addVertexWith2DPose(pose, px[k1], py[k1]).setColor(c1)
                addVertexWith2DPose(pose, px[k1] - nx[k1] * 1.15f, py[k1] - ny[k1] * 1.15f).setColor(c1Zero)
            }
        }
    }

    fun drawRadialGlow(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        rgb: Int,
        peakAlpha: Float,
    ) {
        if (rx <= 0.5f || ry <= 0.5f || peakAlpha <= 0.005f) return
        val centerCol = rgba(rgb, peakAlpha)
        val edgeCol = rgb and 0x00FFFFFF
        val segs = 24
        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = ctx.getBounds(cx - rx - 1f, cy - ry - 1f, cx + rx + 1f, cy + ry + 1f),
        ) { pose ->
            for (i in 0 until segs) {
                val a0 = (Math.PI * 2.0 * i) / segs
                val a1 = (Math.PI * 2.0 * (i + 1)) / segs
                addVertexWith2DPose(pose, cx, cy).setColor(centerCol)
                addVertexWith2DPose(pose, cx + cos(a0).toFloat() * rx, cy + sin(a0).toFloat() * ry).setColor(edgeCol)
                addVertexWith2DPose(pose, cx + cos(a1).toFloat() * rx, cy + sin(a1).toFloat() * ry).setColor(edgeCol)
            }
        }
    }

    fun drawPerspective3DTexture(
        ctx: GuiGraphicsExtractor,
        textureId: Identifier,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        yawDeg: Float,
        rollDeg: Float,
        scaleX: Float,
        scaleY: Float,
        alpha: Float,
    ) {
        if (alpha <= 0.01f || w <= 0.5f || h <= 0.5f) return
        val absTex = mc.textureManager.getTexture(textureId)
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
        val setup = TextureSetup.singleTexture(absTex.textureView, sampler)

        val hw = w * 0.5f
        val hh = h * 0.5f
        val yawRad = Math.toRadians(yawDeg.toDouble())
        val rollRad = Math.toRadians(rollDeg.toDouble())
        val cosY = cos(yawRad).toFloat()
        val sinY = sin(yawRad).toFloat()
        val cosR = cos(rollRad).toFloat()
        val sinR = sin(rollRad).toFloat()
        val focal = 210.0f

        val corners = arrayOf(
            floatArrayOf(-hw, -hh, 0f, 0f),
            floatArrayOf(-hw, hh, 0f, 1f),
            floatArrayOf(hw, hh, 1f, 1f),
            floatArrayOf(hw, -hh, 1f, 0f),
        )
        val px = FloatArray(4)
        val py = FloatArray(4)
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        for (i in 0 until 4) {
            val sx = corners[i][0] * scaleX
            val sy = corners[i][1] * scaleY
            val x3 = sx * cosY
            val z3 = sx * sinY
            val persp = focal / max(32.0f, focal + z3)
            val rx = x3 * persp
            val ry = sy * persp
            px[i] = cx + (rx * cosR - ry * sinR)
            py[i] = cy + (rx * sinR + ry * cosR)
            minX = min(minX, px[i])
            minY = min(minY, py[i])
            maxX = max(maxX, px[i])
            maxY = max(maxY, py[i])
        }

        val col = rgba(0xFFFFFF, alpha)
        ctx.drawCustomElement(
            pipeline = RenderPipelines.GUI_TEXTURED,
            textureSetup = setup,
            bounds = ctx.getBounds(minX - 1f, minY - 1f, maxX + 1f, maxY + 1f),
        ) { pose ->
            addVertexWith2DPose(pose, px[0], py[0]).setUv(0f, 0f).setColor(col)
            addVertexWith2DPose(pose, px[1], py[1]).setUv(0f, 1f).setColor(col)
            addVertexWith2DPose(pose, px[2], py[2]).setUv(1f, 1f).setColor(col)
            addVertexWith2DPose(pose, px[3], py[3]).setUv(1f, 0f).setColor(col)
        }
    }

    // -------------------------------------------------------------------------
    // Crisp Vector Primitives
    // -------------------------------------------------------------------------

    fun drawVectorStroke(ctx: GuiGraphicsExtractor, pts: FloatArray, loop: Boolean, thickness: Float, argb: Int) {
        if ((argb ushr 24) == 0 || pts.size < 4) return
        val count = pts.size / 2
        for (i in 0 until count - 1) {
            UiDraw.drawLineSegment(ctx, pts[i * 2], pts[i * 2 + 1], pts[(i + 1) * 2], pts[(i + 1) * 2 + 1], thickness, argb)
        }
        if (loop && count >= 3) {
            UiDraw.drawLineSegment(ctx, pts[(count - 1) * 2], pts[(count - 1) * 2 + 1], pts[0], pts[1], thickness, argb)
        }
    }

    fun drawCircleOutline(ctx: GuiGraphicsExtractor, cx: Float, cy: Float, radius: Float, thickness: Float, argb: Int) {
        val segs = 20
        val pts = FloatArray(segs * 2)
        for (i in 0 until segs) {
            val ang = (Math.PI * 2.0 * i) / segs
            pts[i * 2] = cx + cos(ang).toFloat() * radius
            pts[i * 2 + 1] = cy + sin(ang).toFloat() * radius
        }
        drawVectorStroke(ctx, pts, true, thickness, argb)
    }

    fun drawFilledCircle(ctx: GuiGraphicsExtractor, cx: Float, cy: Float, radius: Float, argb: Int) {
        if ((argb ushr 24) == 0 || radius <= 0.2f) return
        UiDraw.fillBox(ctx, cx - radius, cy - radius, radius * 2f, radius * 2f, argb, radius = radius)
    }

    fun drawFilledPolygon(ctx: GuiGraphicsExtractor, xy: FloatArray, argb: Int) {
        if ((argb ushr 24) == 0 || xy.size < 6) return
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (i in xy.indices step 2) {
            minX = min(minX, xy[i])
            minY = min(minY, xy[i + 1])
            maxX = max(maxX, xy[i])
            maxY = max(maxY, xy[i + 1])
        }
        val n = xy.size / 2
        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = ctx.getBounds(minX - 1f, minY - 1f, maxX + 1f, maxY + 1f),
        ) { pose ->
            for (i in 1 until n - 1) {
                addVertexWith2DPose(pose, xy[0], xy[1]).setColor(argb)
                addVertexWith2DPose(pose, xy[i * 2], xy[i * 2 + 1]).setColor(argb)
                addVertexWith2DPose(pose, xy[(i + 1) * 2], xy[(i + 1) * 2 + 1]).setColor(argb)
            }
        }
    }

    fun rgbFloatsToInt(rgb: FloatArray): Int {
        val r = (rgb[0] * 255f).roundToInt().coerceIn(0, 255)
        val g = (rgb[1] * 255f).roundToInt().coerceIn(0, 255)
        val b = (rgb[2] * 255f).roundToInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    fun rgbFloatsToArgb(rgb: FloatArray, alpha: Float): Int = rgba(rgbFloatsToInt(rgb), alpha)
}
