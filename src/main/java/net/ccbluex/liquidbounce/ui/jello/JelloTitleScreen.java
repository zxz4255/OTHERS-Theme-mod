package net.ccbluex.liquidbounce.ui.jello;

import com.mojang.blaze3d.platform.InputConstants;
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * 100% faithful port of xiaozhuhou233/Jello-Next NEW Main Menu Screen (AetherisMainMenuScreen):
 * - Full-bleed continuous Bocchi the Rock wallpaper presets with hover zoom, gentle parallax & crossfade
 * - Seamless adaptive Morandi diagonal split masks + glowing hairline divider + center circle node
 * - Editorial "SINGLE PLAYER" & "MULTI PLAYER" typography with whisper-soft drop shadow & accent underline
 * - Perched animated Bocchi the Rock chibi sprite (8-frame strip) above bottom-center
 * - Expanding smoked-glass Dynamic Island Capsule Dock: Realms, Options, Alt Manager, Presets Drawer, Style, Exit
 */
public final class JelloTitleScreen extends Screen {
    private static final class Preset {
        final String label;
        final Identifier tex;
        final int w, h;
        final int accentRgb;
        final int dimRgb;
        final int glowRgb;

        Preset(String label, Identifier tex, int w, int h, int accentRgb, int dimRgb, int glowRgb) {
            this.label = label;
            this.tex = tex;
            this.w = w;
            this.h = h;
            this.accentRgb = accentRgb;
            this.dimRgb = dimRgb;
            this.glowRgb = glowRgb;
        }
    }

    private static final Preset[] PRESETS = {
            new Preset("Bocchi", JelloResources.PRESET_BOCCHI_PINK, 1024, 576, 0xE89BB2, 0x161116, 0xF5D0DC),
            new Preset("Kessoku", JelloResources.PRESET_KESSOKU_BAND, 1024, 723, 0xD8A8C0, 0x141218, 0xF0DCE8),
            new Preset("Nijika", JelloResources.PRESET_NIJIKA_VENDING, 1024, 575, 0xE5C68E, 0x181410, 0xF5E5C4),
            new Preset("Ryo", JelloResources.PRESET_RYO_BALCONY, 1024, 435, 0x9BBCE0, 0x10141B, 0xCFE2F6),
    };

    private static final class RectF {
        float x, y, w, h;

        void set(float x, float y, float w, float h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        boolean hit(double mx, double my) {
            return w > 0 && h > 0 && mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    private static int selectedPresetIdx = 0;
    private int currentIdx = selectedPresetIdx;
    private int prevIdx = -1;
    private float crossfade = 1f;

    private final long openNs = System.nanoTime();
    private long lastNs = System.nanoTime();

    // Smooth interactive states
    private float leftHover = 0f;
    private float rightHover = 0f;
    private float bgZoom = 1.012f;
    private float hoverBiasX = 0f;
    private float parallaxX = 0f;
    private float parallaxY = 0f;
    private boolean firstParallax = true;

    private float capsuleExpand = 0f;
    private boolean drawerOpen = false;
    private float drawerAnim = 0f;

    // Animated accent color lerping
    private int liveAccent = PRESETS[selectedPresetIdx].accentRgb;
    private int liveDim = PRESETS[selectedPresetIdx].dimRgb;
    private int liveGlow = PRESETS[selectedPresetIdx].glowRgb;

    // Hitboxes
    private final RectF capsuleHit = new RectF();
    private final RectF capsuleRect = new RectF();
    private final RectF drawerRect = new RectF();
    private final RectF[] mainBtnRects = {new RectF(), new RectF(), new RectF()};
    private final RectF presetsRect = new RectF();
    private final RectF styleRect = new RectF();
    private final RectF exitRect = new RectF();
    private final RectF[] thumbRects = {new RectF(), new RectF(), new RectF(), new RectF()};

    private final float[] mainBtnHover = new float[3];
    private float presetsHover, styleHover, exitHover;

    public JelloTitleScreen() {
        super(Component.literal("Jello Next Main Menu"));
        this.currentIdx = selectedPresetIdx;
        Preset p = PRESETS[currentIdx];
        this.liveAccent = p.accentRgb;
        this.liveDim = p.dimRgb;
        this.liveGlow = p.glowRgb;
    }

    private void switchPreset(int idx) {
        if (idx == currentIdx || idx < 0 || idx >= PRESETS.length) return;
        prevIdx = currentIdx;
        currentIdx = idx;
        selectedPresetIdx = idx;
        crossfade = 0f;
    }

    private void cycleTitleStyle() {
        ModuleTitleScreen.INSTANCE.toggleLayoutStyle();
        if (ModuleTitleScreen.INSTANCE.getLayoutStyle() != ModuleTitleScreen.LayoutStyle.JELLO) {
            Minecraft.getInstance().gui.setScreen(new net.ccbluex.liquidbounce.ui.titlescreen.LiquidBounceTitleScreen());
        }
    }

    private float seamTopX(float w) {
        return w * 0.56f;
    }

    private float seamBotX(float w) {
        return w * 0.44f;
    }

    private float seamXAt(float y, float w, float h) {
        float t = Math.max(0f, Math.min(1f, y / Math.max(1f, h)));
        return seamTopX(w) + (seamBotX(w) - seamTopX(w)) * t;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        // Rendered inside extractRenderState
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        float w = Math.max(1f, this.width);
        float h = Math.max(1f, this.height);

        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastNs) / 1_000_000_000f));
        lastNs = now;

        float timeSec = (now - openNs) / 1_000_000_000f;
        float revealT = Math.min(1f, timeSec / 0.45f);
        float reveal = easeOutCubic(revealT);

        if (crossfade < 1f) {
            crossfade = Math.min(1f, crossfade + dt / 0.36f);
            if (crossfade >= 1f) prevIdx = -1;
        }

        // Smooth dynamic palette lerp
        Preset curPreset = PRESETS[currentIdx];
        float cLerp = 1f - (float) Math.exp(-7.0 * dt);
        liveAccent = lerpRgb(liveAccent, curPreset.accentRgb, cLerp);
        liveDim = lerpRgb(liveDim, curPreset.dimRgb, cLerp);
        liveGlow = lerpRgb(liveGlow, curPreset.glowRgb, cLerp);

        float mx = Math.max(0f, Math.min(w, mouseX));
        float my = Math.max(0f, Math.min(h, mouseY));
        float smooth = 1f - (float) Math.exp(-9.5 * dt);
        float slowSmooth = 1f - (float) Math.exp(-5.8 * dt);

        // Bottom Dynamic Island capsule hover probe
        float expW = Math.min(w - 36f, 368f);
        float probeW = lerp(capsuleExpand, 118f, expW + 24f);
        float probeH = lerp(capsuleExpand, 72f, 100f);
        capsuleHit.set((w - probeW) * 0.5f, h - 12f - probeH, probeW, probeH + 12f);
        boolean wantExpanded = drawerOpen || capsuleHit.hit(mx, my) || (drawerAnim > 0.05f && drawerRect.hit(mx, my));

        capsuleExpand += ((wantExpanded ? 1f : 0f) - capsuleExpand) * (1f - (float) Math.exp(-10.5 * dt));
        drawerAnim += ((drawerOpen ? 1f : 0f) - drawerAnim) * (1f - (float) Math.exp(-11.0 * dt));

        layoutCapsule(w, h, expW);

        boolean overChrome = wantExpanded || capsuleRect.hit(mx, my) || (drawerAnim > 0.05f && drawerRect.hit(mx, my));
        boolean hasMouse = mx > 2 && mx < w - 2 && my > 2 && my < h - 2 && !overChrome;
        boolean overLeft = hasMouse && mx < seamXAt(my, w, h);
        boolean overRight = hasMouse && !overLeft;

        leftHover += ((overLeft ? 1f : 0f) - leftHover) * smooth;
        rightHover += ((overRight ? 1f : 0f) - rightHover) * smooth;

        float anyHover = Math.max(leftHover, rightHover);
        bgZoom += ((1.012f + anyHover * 0.032f) - bgZoom) * slowSmooth;
        hoverBiasX += (((leftHover - rightHover) * 14f) - hoverBiasX) * slowSmooth;

        float tPx = ((mx / w) - 0.5f) * -22f;
        float tPy = ((my / h) - 0.5f) * -14f;
        if (firstParallax) {
            parallaxX = tPx;
            parallaxY = tPy;
            firstParallax = false;
        }
        parallaxX += (tPx - parallaxX) * Math.min(1f, dt * 5.5f);
        parallaxY += (tPy - parallaxY) * Math.min(1f, dt * 5.5f);

        boolean interactive = capsuleExpand > 0.65f;
        for (int i = 0; i < 3; i++) {
            mainBtnHover[i] += (((interactive && mainBtnRects[i].hit(mx, my)) ? 1f : 0f) - mainBtnHover[i]) * smooth;
        }
        presetsHover += (((interactive && presetsRect.hit(mx, my)) || drawerOpen ? 1f : 0f) - presetsHover) * smooth;
        styleHover += (((interactive && styleRect.hit(mx, my)) ? 1f : 0f) - styleHover) * smooth;
        exitHover += (((interactive && exitRect.hit(mx, my)) ? 1f : 0f) - exitHover) * smooth;

        // 1) Continuous full-bleed wallpaper background (zero tearing!)
        JelloRender2D.rect(g, 0, 0, w, h, 0xFF0E1014);
        if (prevIdx >= 0 && crossfade < 1f) {
            drawCoverWallpaper(g, PRESETS[prevIdx], w, h, reveal);
        }
        float easeCross = crossfade * crossfade * (3f - 2f * crossfade);
        drawCoverWallpaper(g, curPreset, w, h, reveal * (prevIdx >= 0 ? easeCross : 1f));

        // 2) Adaptive dynamic-color diagonal split masks
        float topX = seamTopX(w);
        float botX = seamBotX(w);
        drawHalfMask(g, 0, 0, topX, 0, botX, h, 0, h, leftHover, rightHover, reveal);
        drawHalfMask(g, topX, 0, w, 0, w, h, botX, h, rightHover, leftHover, reveal);

        // 3) Top & bottom atmospheric vignette
        float topH = Math.min(110f, h * 0.16f);
        float botH = Math.min(145f, h * 0.22f);
        JelloRender2D.verticalGradient(g, 0, 0, w, topH,
                JelloRender2D.applyAlpha(liveDim, 0.26f * reveal), JelloRender2D.applyAlpha(liveDim, 0f));
        JelloRender2D.verticalGradient(g, 0, h - botH, w, botH,
                JelloRender2D.applyAlpha(liveDim, 0f), JelloRender2D.applyAlpha(liveDim, 0.36f * reveal));

        // 4) Diagonal glowing divider ribbon + center node (exact Aetheris composition)
        JelloRender2D.drawAngledRibbon(g, topX, 0, botX, h, 5.0f + anyHover * 1.5f,
                JelloRender2D.applyAlpha(liveGlow, (0.09f + 0.08f * anyHover) * reveal));
        JelloRender2D.drawAngledRibbon(g, topX, 0, botX, h, 1.9f + anyHover * 0.4f,
                JelloRender2D.applyAlpha(liveGlow, (0.24f + 0.14f * anyHover) * reveal));
        JelloRender2D.drawAngledRibbon(g, topX, 0, botX, h, 0.85f,
                JelloRender2D.applyAlpha(0xFFFFFF, (0.85f + 0.15f * anyHover) * reveal));

        float midX = (topX + botX) * 0.5f;
        float midY = h * 0.5f;
        JelloRender2D.circle(g, midX, midY, 18f + anyHover * 4.2f,
                JelloRender2D.applyAlpha(liveAccent, (0.18f + 0.14f * anyHover) * reveal));
        JelloRender2D.circle(g, midX, midY, 12.5f + anyHover * 2f,
                JelloRender2D.applyAlpha(liveGlow, (0.30f + 0.14f * anyHover) * reveal));
        JelloRender2D.circle(g, midX, midY, 8.8f + anyHover * 1.2f,
                JelloRender2D.applyAlpha(0xFFFFFF, (0.94f + 0.06f * anyHover) * reveal));

        // 5) Editorial split labels ("SINGLE PLAYER" / "MULTI PLAYER") + expanding accent underline
        float titleScale = Math.max(0.85f, Math.min(1.55f, w / 660f));
        drawSplitLabel(g, "SINGLE PLAYER", w * 0.245f, h * 0.50f, titleScale, leftHover, rightHover, reveal);
        drawSplitLabel(g, "MULTI PLAYER", w * 0.755f, h * 0.50f, titleScale, rightHover, leftHover, reveal);

        // 6) Collapsible bottom frosted-glass Dynamic Island Capsule Dock + perched Bocchi sprite
        drawBottomDock(g, w, h, timeSec, reveal);

        // 7) Presets wallpaper picker drawer rising cleanly above the dock
        if (drawerAnim > 0.01f) {
            drawPresetsDrawer(g, mx, my, w, h, reveal);
        }
    }

    private void drawCoverWallpaper(GuiGraphicsExtractor g, Preset p, float w, float h, float alpha) {
        if (alpha <= 0.004f) return;
        float aspect = (float) p.w / Math.max(1f, p.h);
        float overscan = 38f;
        float minW = w + overscan * 2f;
        float minH = h + overscan * 2f;
        float baseW = minW;
        float baseH = baseW / aspect;
        if (baseH < minH) {
            baseH = minH;
            baseW = baseH * aspect;
        }
        float dw = baseW * bgZoom;
        float dh = baseH * bgZoom;
        float dx = (w * 0.5f + parallaxX + hoverBiasX) - dw * 0.5f;
        float dy = (h * 0.5f + parallaxY) - dh * 0.5f;
        JelloRender2D.image(g, p.tex, dx, dy, dw, dh, p.w, p.h, JelloRender2D.applyAlpha(0xFFFFFF, alpha));
    }

    private void drawHalfMask(
            GuiGraphicsExtractor g,
            float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3,
            float selfHover, float otherHover, float reveal
    ) {
        float dimAlpha = Math.min(0.54f, (0.10f + 0.28f * otherHover * (1f - selfHover * 0.6f)) * reveal);
        float glowAlpha = 0.12f * selfHover * reveal;
        if (dimAlpha > 0.004f) {
            JelloRender2D.fillQuad(g, x0, y0, x1, y1, x2, y2, x3, y3, JelloRender2D.applyAlpha(liveDim, dimAlpha));
        }
        if (glowAlpha > 0.004f) {
            JelloRender2D.fillQuad(g, x0, y0, x1, y1, x2, y2, x3, y3, JelloRender2D.applyAlpha(liveAccent, glowAlpha));
        }
    }

    private void drawSplitLabel(
            GuiGraphicsExtractor g, String text, float cx, float cy, float baseScale,
            float selfHover, float otherHover, float reveal
    ) {
        float ease = selfHover * selfHover * (3f - 2f * selfHover);
        float scale = baseScale * (1f + ease * 0.055f - otherHover * 0.015f);
        float ly = cy - ease * 3.0f;
        float alpha = Math.max(0.32f, Math.min(1f, (0.90f + 0.10f * ease - 0.36f * otherHover) * reveal));

        JelloFont.LIGHT_24.drawCenteredScaledShadow(g, text, cx, ly, scale,
                JelloRender2D.applyAlpha(0xFFFFFF, alpha), 0.38f);

        float textW = JelloFont.LIGHT_24.width(text) * scale;
        float lineY = ly + 11f * scale;
        float curW = lerp(ease, 36f, Math.max(textW + 18f, 152f));
        float lineH = 1.4f + ease * 0.6f;

        if (ease > 0.02f) {
            JelloRender2D.roundedRect(g, cx - curW * 0.5f - 4f, lineY - 2f, curW + 8f, lineH + 4f, 3f,
                    JelloRender2D.applyAlpha(liveAccent, 0.25f * ease * reveal));
        }
        int barCol = ease > 0.02f
                ? JelloRender2D.applyAlpha(lerpRgb(0xFFFFFF, liveAccent, ease), (0.50f + 0.50f * ease) * reveal)
                : JelloRender2D.applyAlpha(0xFFFFFF, (0.44f - 0.16f * otherHover) * reveal);
        JelloRender2D.roundedRect(g, cx - curW * 0.5f, lineY, curW, lineH, lineH * 0.5f, barCol);
    }

    private void layoutCapsule(float w, float h, float expW) {
        float e = capsuleExpand * capsuleExpand * (3f - 2f * capsuleExpand);
        float cw = lerp(e, 48f, expW);
        float ch = lerp(e, 16f, 38f);
        float margin = lerp(e, 20f, 22f);
        capsuleRect.set((w - cw) * 0.5f, h - margin - ch, cw, ch);

        float ex = (w - expW) * 0.5f;
        float ey = h - 22f - 38f;
        float pad = 4.5f;
        float bh = 38f - pad * 2f;
        float by = ey + pad;
        float cur = ex + pad;

        float[] mw = {62f, 64f, 52f};
        for (int i = 0; i < 3; i++) {
            mainBtnRects[i].set(cur, by, mw[i], bh);
            cur += mw[i] + 3f;
        }
        cur += 7f;
        presetsRect.set(cur, by, 58f, bh);
        cur += 58f + 3f;
        styleRect.set(cur, by, 52f, bh);
        cur += 52f + 3f;
        exitRect.set(cur, by, Math.max(38f, ex + expW - pad - cur), bh);
    }

    private void drawBottomDock(GuiGraphicsExtractor g, float w, float h, float timeSec, float reveal) {
        float e = capsuleExpand * capsuleExpand * (3f - 2f * capsuleExpand);
        float spring = easeOutBackSoft(capsuleExpand);
        float pillAlpha = Math.min(1f, e * 1.15f) * reveal;
        float centerX = w * 0.5f;

        if (pillAlpha > 0.02f) {
            float x = capsuleRect.x, y = capsuleRect.y, cw = capsuleRect.w, ch = capsuleRect.h;
            float r = ch * 0.5f;

            // Soft smoked-glass drop shadow + translucent acrylic capsule + accent top rim
            JelloRender2D.drawNineSliceShadow(g, x, y + 2f, cw, ch, 12f, 0.58f * pillAlpha);
            JelloRender2D.roundedRect(g, x, y, cw, ch, r, JelloRender2D.applyAlpha(0x141418, 0.72f * pillAlpha));
            JelloRender2D.roundedOutline(g, x, y, cw, ch, r, 1f, JelloRender2D.applyAlpha(liveAccent, 0.42f * pillAlpha));

            float contentAlpha = Math.max(0f, Math.min(1f, (e - 0.28f) / 0.72f)) * reveal;
            if (contentAlpha > 0.02f) {
                if (JelloRender2D.pushClip(g, x + 2f, y, cw - 4f, ch)) {
                    String[] labels = {"Realms", "Options", "Alt"};
                    for (int i = 0; i < 3; i++) {
                        drawDockBtn(g, mainBtnRects[i], labels[i], mainBtnHover[i], contentAlpha);
                    }
                    float divX = mainBtnRects[2].x + mainBtnRects[2].w + 4.5f;
                    JelloRender2D.rect(g, divX, y + 9f, 1f, ch - 18f, JelloRender2D.applyAlpha(0xFFFFFF, 0.16f * contentAlpha));
                    drawDockBtn(g, presetsRect, "Presets", presetsHover, contentAlpha);
                    drawDockBtn(g, styleRect, "Style", styleHover, contentAlpha);
                    drawDockBtn(g, exitRect, "Exit", exitHover, contentAlpha);
                    JelloRender2D.popClip(g);
                }
            }
        }

        // Perched Animated Bocchi the Rock sprite (孤独摇滚!)
        float idleBob = (float) Math.sin(timeSec * 2.4f) * 2.0f;
        float restingFeetY = h - 14f;
        float expandedFeetY = capsuleRect.y + 8f;
        float feetY = lerp(spring, restingFeetY, expandedFeetY) + idleBob;
        float sz = lerp(e, 46f, 50f);
        int frame = ((int) (timeSec * 8f)) % 8;

        JelloRender2D.drawShadowBlob(g, centerX - sz * 0.8f, feetY - sz * 1.1f, sz * 1.6f, sz * 1.35f, 0.34f * reveal);
        JelloRender2D.spriteFrame(g, JelloResources.ISLAND_CHIBI_STANDBY_0,
                centerX - sz * 0.5f, feetY - sz, sz, sz, frame, 8, 64,
                JelloRender2D.applyAlpha(0xFFFFFF, reveal));
    }

    private void drawDockBtn(GuiGraphicsExtractor g, RectF r, String label, float hov, float alpha) {
        if (hov > 0.02f) {
            JelloRender2D.roundedRect(g, r.x, r.y, r.w, r.h, r.h * 0.5f,
                    JelloRender2D.applyAlpha(liveAccent, 0.28f * hov * alpha));
        }
        JelloFont.GS_MED_14.drawCentered(g, label, r.x + r.w * 0.5f, r.y + r.h * 0.5f,
                JelloRender2D.applyAlpha(0xF0F4FA, (0.86f + 0.14f * hov) * alpha));
    }

    private void drawPresetsDrawer(GuiGraphicsExtractor g, float mx, float my, float w, float h, float reveal) {
        float e = easeOutCubic(drawerAnim) * reveal;
        float dw = 388f, dh = 84f;
        float dx = (w - dw) * 0.5f;
        float dy = capsuleRect.y - dh - 14f + (1f - e) * 14f;
        drawerRect.set(dx, dy, dw, dh);

        JelloRender2D.drawNineSliceShadow(g, dx, dy + 2f, dw, dh, 14f, 0.65f * e);
        JelloRender2D.roundedRect(g, dx, dy, dw, dh, 10f, JelloRender2D.applyAlpha(0x141418, 0.80f * e));
        JelloRender2D.roundedOutline(g, dx, dy, dw, dh, 10f, 1f, JelloRender2D.applyAlpha(0xFFFFFF, 0.14f * e));

        float pad = 10f, gap = 8f;
        float tw = (dw - pad * 2f - gap * 3f) / 4f;
        float th = dh - pad * 2f - 14f;
        for (int i = 0; i < PRESETS.length; i++) {
            float tx = dx + pad + i * (tw + gap);
            float ty = dy + pad;
            thumbRects[i].set(tx, ty, tw, th);
            boolean sel = i == currentIdx;
            boolean hov = thumbRects[i].hit(mx, my);
            JelloRender2D.image(g, PRESETS[i].tex, tx, ty, tw, th, PRESETS[i].w, PRESETS[i].h,
                    JelloRender2D.applyAlpha(0xFFFFFF, (sel || hov ? 1f : 0.78f) * e));
            if (sel || hov) {
                JelloRender2D.roundedOutline(g, tx - 1f, ty - 1f, tw + 2f, th + 2f, 3f, sel ? 1.8f : 1.0f,
                        JelloRender2D.applyAlpha(sel ? liveAccent : 0xFFFFFF, e));
            }
            JelloFont.LIGHT_12.drawCentered(g, PRESETS[i].label, tx + tw * 0.5f, ty + th + 8f,
                    JelloRender2D.applyAlpha(sel ? liveAccent : 0xD8DEE8, e));
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        // MC 26.3 (SDL3): InputConstants.MOUSE_BUTTON_LEFT == 1 (NOT 0!)
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return super.mouseClicked(event, doubleClick);
        }
        double mx = event.x();
        double my = event.y();
        Minecraft mc = Minecraft.getInstance();

        if (drawerOpen && drawerAnim > 0.25f) {
            for (int i = 0; i < PRESETS.length; i++) {
                if (thumbRects[i].hit(mx, my)) {
                    switchPreset(i);
                    return true;
                }
            }
        }

        // Touch-friendly dock: if tapped while collapsed, expand it immediately instead of clicking through
        if (capsuleExpand <= 0.35f && (capsuleHit.hit(mx, my) || capsuleRect.hit(mx, my))) {
            capsuleExpand = 1f;
            layoutCapsule(Math.max(1f, this.width), Math.max(1f, this.height), Math.min(Math.max(1f, this.width) - 36f, 368f));
            return true;
        }

        if (capsuleExpand > 0.35f) {
            if (mainBtnRects[0].hit(mx, my)) {
                mc.gui.setScreen(new JoinMultiplayerScreen(this));
                return true;
            }
            if (mainBtnRects[1].hit(mx, my)) {
                mc.gui.setScreen(new OptionsScreen(this, mc.options));
                return true;
            }
            if (mainBtnRects[2].hit(mx, my)) {
                mc.gui.setScreen(new net.ccbluex.liquidbounce.ui.titlescreen.LiquidBounceAltManagerScreen(this));
                return true;
            }
            if (presetsRect.hit(mx, my)) {
                drawerOpen = !drawerOpen;
                return true;
            }
            if (styleRect.hit(mx, my)) {
                cycleTitleStyle();
                return true;
            }
            if (exitRect.hit(mx, my)) {
                mc.stop();
                return true;
            }
        }

        if (drawerOpen && !drawerRect.hit(mx, my)) {
            drawerOpen = false;
            return true;
        }

        // Split half clicks -> Singleplayer / Multiplayer
        if (!capsuleRect.hit(mx, my)) {
            if (mx < seamXAt((float) my, width, height)) {
                mc.gui.setScreen(new SelectWorldScreen(this));
            } else {
                mc.gui.setScreen(new JoinMultiplayerScreen(this));
            }
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE && drawerOpen) {
            drawerOpen = false;
            return true;
        }
        return super.keyPressed(event);
    }

    private static float lerp(float t, float a, float b) {
        return a + (b - a) * t;
    }

    private static int lerpRgb(int a, int b, float t) {
        float c = Math.max(0f, Math.min(1f, t));
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return ((Math.round(ar + (br - ar) * c) & 0xFF) << 16)
                | ((Math.round(ag + (bg - ag) * c) & 0xFF) << 8)
                | (Math.round(ab + (bb - ab) * c) & 0xFF);
    }

    private static float easeOutCubic(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        float inv = 1f - c;
        return 1f - inv * inv * inv;
    }

    private static float easeOutBackSoft(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        float c1 = 1.15f;
        float c3 = c1 + 1f;
        return 1f + c3 * (float) Math.pow(c - 1f, 3) + c1 * (float) Math.pow(c - 1f, 2);
    }
}
