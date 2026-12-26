package net.ccbluex.liquidbounce.ui.jello;

import net.ccbluex.liquidbounce.ui.clickgui.codex.CodexPipelines;
import net.ccbluex.liquidbounce.ui.clickgui.codex.CodexRender2D;
import net.ccbluex.liquidbounce.ui.clickgui.codex.CodexShapeRenderState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;

/**
 * Faithful Jello-Next 2D renderer on MC 26.3 RenderPearl:
 * - Anti-aliased rounded rects, circles, outlines, and smooth shadows via CodexRender2D triangle meshes.
 * - Authentic 8-piece 9-slice shadow textures (shadow_corner*, shadow_left/right/top/bottom) and
 *   soft radial blob glow (shadow_blob.png) via RenderPipelines.GUI_TEXTURED.
 * - Safe g.pose()-transformed scissor clipping preventing MC 26.3 ScreenRectangle width/height == 0 crashes.
 */
public final class JelloRender2D {
    private static final Matrix3x2f TMP_MAT = new Matrix3x2f();
    private static final org.joml.Vector2f TMP_P0 = new org.joml.Vector2f();
    private static final org.joml.Vector2f TMP_P1 = new org.joml.Vector2f();

    private JelloRender2D() {
    }

    public static int argb(int a, int r, int g, int b) {
        return (clamp255(a) << 24) | (clamp255(r) << 16) | (clamp255(g) << 8) | clamp255(b);
    }

    public static int withAlpha(int color, float alpha) {
        int a = clamp255(Math.round(((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, alpha))));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    public static int applyAlpha(int rgbOrArgb, float alpha) {
        int a = clamp255(Math.round(255f * Math.max(0f, Math.min(1f, alpha))));
        return (a << 24) | (rgbOrArgb & 0x00FFFFFF);
    }

    public static int lerpColor(int a, int b, float t) {
        float c = Math.max(0f, Math.min(1f, t));
        int aa = (a >>> 24) & 0xFF, ar = (a >>> 16) & 0xFF, ag = (a >>> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF, br = (b >>> 16) & 0xFF, bg = (b >>> 8) & 0xFF, bb = b & 0xFF;
        return argb(
                Math.round(aa + (ba - aa) * c),
                Math.round(ar + (br - ar) * c),
                Math.round(ag + (bg - ag) * c),
                Math.round(ab + (bb - ab) * c)
        );
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : Math.min(255, v);
    }

    // ---- Solid & rounded shapes (AA RenderPearl triangle meshes) -------------------------------

    public static void rect(GuiGraphicsExtractor g, float x, float y, float w, float h, int color) {
        CodexRender2D.rect(g, x, y, w, h, color);
    }

    public static void roundedRect(GuiGraphicsExtractor g, float x, float y, float w, float h, float r, int color) {
        CodexRender2D.roundedRect(g, x, y, w, h, r, color);
    }

    public static void roundedOutline(GuiGraphicsExtractor g, float x, float y, float w, float h, float r, float thickness, int color) {
        CodexRender2D.roundedOutline(g, x, y, w, h, r, thickness, color);
    }

    public static void circle(GuiGraphicsExtractor g, float cx, float cy, float radius, int color) {
        if (radius <= 0f) return;
        CodexRender2D.roundedRect(g, cx - radius, cy - radius, radius * 2f, radius * 2f, radius, color);
    }

    public static void verticalGradient(GuiGraphicsExtractor g, float x, float y, float w, float h, int topColor, int bottomColor) {
        if (w <= 0f || h <= 0f) return;
        g.fillGradient(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h), topColor, bottomColor);
    }

    // ---- Textured images ----------------------------------------------------------------------

    public static void image(GuiGraphicsExtractor g, Identifier tex, float x, float y, float w, float h, int texW, int texH, int color) {
        if (w <= 0.1f || h <= 0.1f || ((color >>> 24) & 0xFF) == 0) return;
        int iw = Math.max(1, Math.round(w));
        int ih = Math.max(1, Math.round(h));
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(w / iw, h / ih);
        g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, 0, 0f, 0f, iw, ih, texW, texH, texW, texH, color);
        g.pose().popMatrix();
    }

    public static void image(GuiGraphicsExtractor g, Identifier tex, float x, float y, float w, float h, int texW, int texH) {
        image(g, tex, x, y, w, h, texW, texH, 0xFFFFFFFF);
    }

    /**
     * Draws a single frame from a horizontal animated sprite strip (e.g., 8 frames @ 64x64 = 512x64).
     */
    public static void spriteFrame(
            GuiGraphicsExtractor g, Identifier strip,
            float x, float y, float w, float h,
            int frameIdx, int frameCount, int frameSize, int color
    ) {
        if (w <= 0.1f || h <= 0.1f || frameCount <= 0 || ((color >>> 24) & 0xFF) == 0) return;
        int f = ((frameIdx % frameCount) + frameCount) % frameCount;
        int iw = Math.max(1, Math.round(w));
        int ih = Math.max(1, Math.round(h));
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(w / iw, h / ih);
        g.blit(RenderPipelines.GUI_TEXTURED, strip, 0, 0, f * (float) frameSize, 0f,
                iw, ih, frameSize, frameSize, frameCount * frameSize, frameSize, color);
        g.pose().popMatrix();
    }

    /**
     * Submits an arbitrary convex quad (x0,y0 -> x1,y1 -> x2,y2 -> x3,y3) via RenderPearl GUI triangles.
     */
    public static void fillQuad(
            GuiGraphicsExtractor g,
            float x0, float y0, float x1, float y1,
            float x2, float y2, float x3, float y3,
            int color
    ) {
        if (((color >>> 24) & 0xFF) == 0) return;
        float[] pos = {
                x0, y0, x1, y1, x2, y2,
                x0, y0, x2, y2, x3, y3
        };
        int[] cols = {color, color, color, color, color, color};
        float minX = Math.min(Math.min(x0, x1), Math.min(x2, x3));
        float minY = Math.min(Math.min(y0, y1), Math.min(y2, y3));
        float maxX = Math.max(Math.max(x0, x1), Math.max(x2, x3));
        float maxY = Math.max(Math.max(y0, y1), Math.max(y2, y3));
        Matrix3x2f pose = new Matrix3x2f(g.pose());
        int left = (int) Math.floor(minX) - 1;
        int top = (int) Math.floor(minY) - 1;
        ScreenRectangle local = new ScreenRectangle(left, top,
                Math.max(1, (int) Math.ceil(maxX) + 1 - left),
                Math.max(1, (int) Math.ceil(maxY) + 1 - top));
        ScreenRectangle scissor = g.scissorStack.peek();
        ScreenRectangle bounds = local.transformMaxBounds(pose);
        if (scissor != null) {
            bounds = scissor.intersection(bounds);
            if (bounds == null) return;
        }
        g.guiRenderState.addGuiElement(new CodexShapeRenderState(
                CodexPipelines.GUI_TRIANGLES, pose, pos, cols, 6, scissor, bounds));
    }

    /**
     * Draws an angled glowing divider ribbon matching AetherisMainMenuScreen's diagonal seam.
     */
    public static void drawAngledRibbon(
            GuiGraphicsExtractor g, float x0, float y0, float x1, float y1, float halfWidth, int color
    ) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float len = (float) Math.hypot(dx, dy);
        if (len < 0.001f || halfWidth <= 0f) return;
        float nx = (-dy / len) * halfWidth;
        float ny = (dx / len) * halfWidth;
        fillQuad(g, x0 - nx, y0 - ny, x0 + nx, y0 + ny, x1 + nx, y1 + ny, x1 - nx, y1 - ny, color);
    }

    /**
     * Exact Jello Resources.SHADOW blob glow (used behind ActiveMods text, Compass, round buttons, headers).
     */
    public static void drawShadowBlob(GuiGraphicsExtractor g, float x, float y, float w, float h, float alpha) {
        if (alpha <= 0.004f || w <= 0f || h <= 0f) return;
        image(g, JelloResources.SHADOW_BLOB, x, y, w, h, 330, 411, applyAlpha(0xFFFFFF, alpha));
    }

    // ---- Authentic Jello 8-piece 9-slice soft outer shadow ------------------------------------

    /**
     * 1:1 port of Jello-Next RenderUtils.drawFloatingPanel* / drawPanelShadow using the exact 8 PNGs.
     *
     * @param size shadow spread in pixels (Jello classic uses 14–20px)
     */
    public static void drawNineSliceShadow(GuiGraphicsExtractor g, float x, float y, float w, float h, float size, float alpha) {
        if (alpha <= 0.004f || size <= 0.5f || w <= 0f || h <= 0f) return;
        int tint = applyAlpha(0xFFFFFF, Math.min(1f, alpha));
        float s = size;

        // 4 corners (exact 20x20 textures)
        image(g, JelloResources.SHADOW_CORNER_1, x - s, y - s, s, s, 20, 20, tint);          // TL
        image(g, JelloResources.SHADOW_CORNER_4, x + w, y - s, s, s, 20, 20, tint);          // TR
        image(g, JelloResources.SHADOW_CORNER_2, x - s, y + h, s, s, 20, 20, tint);          // BL
        image(g, JelloResources.SHADOW_CORNER_3, x + w, y + h, s, s, 20, 20, tint);          // BR

        // 4 edges (stretched smoothly)
        image(g, JelloResources.SHADOW_TOP, x, y - s, w, s, 1, 20, tint);
        image(g, JelloResources.SHADOW_BOTTOM, x, y + h, w, s, 1, 20, tint);
        image(g, JelloResources.SHADOW_LEFT, x - s, y, s, h, 20, 1, tint);
        image(g, JelloResources.SHADOW_RIGHT, x + w, y, s, h, 20, 1, tint);
    }

    /**
     * Inner scroll-top shadow (matches CategoryPanel scrolled header fade using SHADOW_BOTTOM).
     */
    public static void drawTopInnerShadow(GuiGraphicsExtractor g, float x, float y, float w, float h, float alpha) {
        if (alpha <= 0.004f || w <= 0f || h <= 0f) return;
        image(g, JelloResources.SHADOW_BOTTOM, x, y, w, h, 1, 20, applyAlpha(0xFFFFFF, alpha));
    }

    /**
     * Combined Jello floating panel shadow + optional subtle bloom glow (synced with ModuleJelloHud settings).
     */
    public static void drawFloatingPanelShadow(
            GuiGraphicsExtractor g,
            float x, float y, float w, float h,
            float radius,
            boolean shadowEnabled, float shadowStrength, float shadowRadius, float shadowOffsetY,
            boolean bloomEnabled, float bloomStrength, float bloomRadius
    ) {
        if (bloomEnabled && bloomStrength > 0.005f) {
            float br = Math.max(2f, bloomRadius);
            CodexRender2D.shadow(g, x, y, w, h, radius, br, 0f, applyAlpha(0xFFFFFF, Math.min(0.42f, 0.22f * bloomStrength)));
        }
        if (shadowEnabled && shadowStrength > 0.005f) {
            float sr = Math.max(4f, shadowRadius);
            // Primary authentic 9-slice soft outer shadow
            drawNineSliceShadow(g, x, y + shadowOffsetY, w, h, sr, Math.min(0.95f, 0.72f * shadowStrength));
            // Subtle contact occlusion mesh so corners look crisp even on rounded panels
            CodexRender2D.shadow(g, x, y, w, h, radius, sr * 0.85f, shadowOffsetY, applyAlpha(0x000000, Math.min(0.55f, 0.28f * shadowStrength)));
        }
    }

    // ---- Android/MC 26.3 safe scissor clipping -------------------------------------------------

    /**
     * Pushes a scissor rectangle transformed by g.pose() and rejects degenerate rects (< 2px transformed)
     * so MC 26.3 MixinGuiGraphicsExtractor.earlyCrash never throws width==0 or height==0.
     */
    public static boolean pushClip(GuiGraphicsExtractor g, float x, float y, float w, float h) {
        if (w < 1f || h < 1f) return false;
        TMP_MAT.set(g.pose());
        TMP_MAT.transformPosition(x, y, TMP_P0);
        TMP_MAT.transformPosition(x + w, y + h, TMP_P1);

        float tx0 = Math.min(TMP_P0.x, TMP_P1.x);
        float ty0 = Math.min(TMP_P0.y, TMP_P1.y);
        float tx1 = Math.max(TMP_P0.x, TMP_P1.x);
        float ty1 = Math.max(TMP_P0.y, TMP_P1.y);

        float gw = g.guiWidth();
        float gh = g.guiHeight();
        tx0 = Math.max(0f, Math.min(gw, tx0));
        ty0 = Math.max(0f, Math.min(gh, ty0));
        tx1 = Math.max(0f, Math.min(gw, tx1));
        ty1 = Math.max(0f, Math.min(gh, ty1));

        if ((tx1 - tx0) < 2.0f || (ty1 - ty0) < 2.0f) return false;
        int ix0 = (int) Math.floor(x);
        int iy0 = (int) Math.floor(y);
        int ix1 = (int) Math.ceil(x + w);
        int iy1 = (int) Math.ceil(y + h);
        if (ix1 - ix0 < 1 || iy1 - iy0 < 1) return false;

        // Also verify transformed integer span
        TMP_MAT.transformPosition(ix0, iy0, TMP_P0);
        TMP_MAT.transformPosition(ix1, iy1, TMP_P1);
        int px0 = (int) Math.floor(Math.min(TMP_P0.x, TMP_P1.x));
        int py0 = (int) Math.floor(Math.min(TMP_P0.y, TMP_P1.y));
        int px1 = (int) Math.ceil(Math.max(TMP_P0.x, TMP_P1.x));
        int py1 = (int) Math.ceil(Math.max(TMP_P0.y, TMP_P1.y));
        px0 = Math.max(0, Math.min((int) gw, px0));
        py0 = Math.max(0, Math.min((int) gh, py0));
        px1 = Math.max(0, Math.min((int) gw, px1));
        py1 = Math.max(0, Math.min((int) gh, py1));
        if (px1 - px0 < 1 || py1 - py0 < 1) return false;

        g.enableScissor(ix0, iy0, ix1, iy1);
        return true;
    }

    public static void popClip(GuiGraphicsExtractor g) {
        g.disableScissor();
    }
}
