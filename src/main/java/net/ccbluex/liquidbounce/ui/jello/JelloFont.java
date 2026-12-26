package net.ccbluex.liquidbounce.ui.jello;

import net.ccbluex.liquidbounce.ui.common.UiDraw;
import net.ccbluex.liquidbounce.ui.common.UiFontWeight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * Unified font wrapper for all Jello UI modules (Title Screen, HUD, Dynamic Island, ClickGUI).
 * Exclusively uses PojavBounce's global bundled TTF renderer via {@link UiDraw} / FontManager
 * (Inter Regular / Medium / Bold + bundled CJK fallback). No separate Jello TTFs or font JSONs.
 */
public enum JelloFont {
    LIGHT_12(9.0f, UiFontWeight.REGULAR),
    LIGHT_14(10.0f, UiFontWeight.REGULAR),
    LIGHT_18(11.5f, UiFontWeight.REGULAR),
    LIGHT_20(12.5f, UiFontWeight.REGULAR),
    LIGHT_24(15.0f, UiFontWeight.REGULAR),
    LIGHT_25(15.5f, UiFontWeight.REGULAR),
    LIGHT_28(17.0f, UiFontWeight.REGULAR),
    LIGHT_36(20.0f, UiFontWeight.REGULAR),
    LIGHT_40(22.0f, UiFontWeight.REGULAR),
    LIGHT_50(26.0f, UiFontWeight.REGULAR),

    MEDIUM_20(12.5f, UiFontWeight.MEDIUM),
    MEDIUM_25(15.5f, UiFontWeight.MEDIUM),
    MEDIUM_40(22.0f, UiFontWeight.MEDIUM),
    MEDIUM_50(26.0f, UiFontWeight.MEDIUM),

    REGULAR_20(12.5f, UiFontWeight.REGULAR),
    REGULAR_40(22.0f, UiFontWeight.REGULAR),

    GS_BOLD_14(10.5f, UiFontWeight.BOLD),
    GS_BOLD_16(11.5f, UiFontWeight.BOLD),
    GS_BOLD_20(13.5f, UiFontWeight.BOLD),
    GS_MED_14(10.0f, UiFontWeight.MEDIUM),
    GS_MED_16(11.5f, UiFontWeight.MEDIUM),

    ART_18(12.5f, UiFontWeight.BOLD),
    ART_28(17.5f, UiFontWeight.BOLD);

    private final float renderPx;
    private final UiFontWeight weight;

    JelloFont(float renderPx, UiFontWeight weight) {
        this.renderPx = renderPx;
        this.weight = weight;
    }

    public float size() {
        return renderPx;
    }

    public float height() {
        try {
            float h = UiDraw.INSTANCE.lineHeight(renderPx, weight, null);
            if (h > 0.5f) return h;
        } catch (Throwable ignored) {
        }
        return renderPx * 1.15f;
    }

    public Component text(String s) {
        return Component.literal(s == null ? "" : s);
    }

    public float width(String s) {
        if (s == null || s.isEmpty()) return 0f;
        try {
            return UiDraw.INSTANCE.measureText(s, renderPx, weight, false, false, null);
        } catch (Throwable ignored) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.font != null) return mc.font.width(s);
            return s.length() * renderPx * 0.52f;
        }
    }

    public void draw(GuiGraphicsExtractor g, String s, float x, float y, int color) {
        drawScaled(g, s, x, y, 1f, color);
    }

    public void drawScaled(GuiGraphicsExtractor g, String s, float x, float y, float scale, int color) {
        if (s == null || s.isEmpty() || ((color >>> 24) & 0xFF) == 0 || scale <= 0.01f) return;
        float px = renderPx * scale;
        try {
            UiDraw.INSTANCE.drawText(g, s, x, y, px, color, weight, false, false, false, false, false, null);
        } catch (Throwable ignored) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.font == null) return;
            g.pose().pushMatrix();
            g.pose().translate(x, y);
            g.pose().scale(scale, scale);
            g.text(mc.font, s, 0, 0, color, false);
            g.pose().popMatrix();
        }
    }

    public void drawShadow(GuiGraphicsExtractor g, String s, float x, float y, int color, float shadowAlpha) {
        if (s == null || s.isEmpty()) return;
        int a = Math.min(255, Math.max(0, Math.round(shadowAlpha * ((color >>> 24) & 0xFF))));
        if (a > 0) {
            draw(g, s, x + 0.85f, y + 0.85f, (a << 24));
        }
        draw(g, s, x, y, color);
    }

    public void drawMiddle(GuiGraphicsExtractor g, String s, float x, float centerY, int color) {
        draw(g, s, x, centerY - height() * 0.5f, color);
    }

    public void drawCentered(GuiGraphicsExtractor g, String s, float centerX, float centerY, int color) {
        drawMiddle(g, s, centerX - width(s) * 0.5f, centerY, color);
    }

    public void drawCenteredScaledShadow(GuiGraphicsExtractor g, String s, float centerX, float centerY, float scale, int color, float shadowAlpha) {
        if (s == null || s.isEmpty()) return;
        float w = width(s) * scale;
        float h = height() * scale;
        float x = centerX - w * 0.5f;
        float y = centerY - h * 0.5f;
        int a = Math.min(255, Math.max(0, Math.round(shadowAlpha * ((color >>> 24) & 0xFF))));
        if (a > 0) {
            drawScaled(g, s, x, y + 1.4f, scale, (a << 24));
        }
        drawScaled(g, s, x, y, scale, color);
    }

    public void drawCenteredShadow(GuiGraphicsExtractor g, String s, float centerX, float centerY, int color, float shadowAlpha) {
        drawShadow(g, s, centerX - width(s) * 0.5f, centerY - height() * 0.5f, color, shadowAlpha);
    }

    public void drawRight(GuiGraphicsExtractor g, String s, float rightX, float centerY, int color) {
        drawMiddle(g, s, rightX - width(s), centerY, color);
    }

    public String ellipsize(String s, float maxW) {
        if (s == null || s.isEmpty() || maxW <= 0f) return "";
        if (width(s) <= maxW) return s;
        String dots = "…";
        float acc = width(dots);
        int end = 0;
        for (int i = 0; i < s.length(); i++) {
            float adv = width(String.valueOf(s.charAt(i)));
            if (acc + adv > maxW) break;
            acc += adv;
            end = i + 1;
        }
        return s.substring(0, end) + dots;
    }
}
