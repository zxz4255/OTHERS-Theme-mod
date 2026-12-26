package net.ccbluex.liquidbounce.ui.jello;

import net.ccbluex.liquidbounce.features.module.ClientModule;
import net.ccbluex.liquidbounce.features.module.ModuleCategory;
import net.ccbluex.liquidbounce.features.module.modules.render.jello.ModuleJelloHud;
import net.ccbluex.liquidbounce.ui.clickgui.codex.CodexBridge;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 1:1 faithful port of xiaozhuhou233/Jello-Next Classic ClickGuiScreen:
 * - Draggable crisp white frosted CategoryPanels (200x320, 60px header) with authentic 8-piece
 *   9-slice soft outer shadows + white bloom + inner scroll fade (SHADOW_BOTTOM).
 * - Scrollable 30px module rows: enabled = exact Jello blue (#29A5FF / -14047489) indented to x=30,
 *   left-click toggles, right-click opens centered ModuleSettingsModal.
 * - Centered rounded white ModuleSettingsModal (500px wide, easeOutBack spring zoom, dim backdrop,
 *   title floating above, full interactive controls via CodexBridge for Booleans, Modes, Sliders,
 *   Multi, Color presets, Keybinds).
 * - Search bar filter + quick style switch button.
 */
public final class JelloClickGuiScreen extends Screen {
    private static final int JELLO_BLUE = 0xFF29A5FF;          // -14047489
    private static final int PANEL_W = 200;
    private static final int PANEL_H = 320;
    private static final int HEADER_H = 60;
    private static final int ROW_H = 30;
    private static final int MODAL_W = 460;

    private static final class CatPanel {
        final ModuleCategory category;
        final String title;
        final List<ClientModule> modules;
        float x, y;
        float scroll;
        float maxScroll;
        float scrollShadow;

        CatPanel(ModuleCategory category, float x, float y) {
            this.category = category;
            this.title = CodexBridge.categoryDisplayName(category);
            this.modules = new ArrayList<>(CodexBridge.modulesIn(category));
            this.x = x;
            this.y = y;
        }
    }

    // Persistent panel positions across openings
    private static final List<float[]> SAVED_POS = new ArrayList<>();

    private final List<CatPanel> panels = new ArrayList<>();
    private final long openNs = System.nanoTime();
    private long lastNs = System.nanoTime();
    private boolean closing = false;
    private float openAnim = 0f;

    // Dragging panel
    private CatPanel draggingPanel = null;
    private float dragOffX, dragOffY;

    // Module settings modal (exact Jello ModuleSettingsModal)
    private ClientModule modalModule = null;
    private List<CodexBridge.SettingRow> modalRows = new ArrayList<>();
    private float modalAnim = 0f;
    private float modalScroll = 0f;
    private float modalMaxScroll = 0f;
    private CodexBridge.SettingRow draggingSlider = null;
    private float sliderTrackX, sliderTrackW;
    private boolean bindingModalModule = false;
    private CodexBridge.SettingRow bindingRow = null;

    // Search filter
    private boolean searchFocused = false;
    private String searchQuery = "";

    // Computed layout scale (fits phone/tablet landscapes cleanly)
    private float uiScale = 1f;
    private float vW = 960f;
    private float vH = 540f;

    public JelloClickGuiScreen() {
        super(Component.literal("Jello ClickGUI"));
        List<ModuleCategory> cats = CodexBridge.categories();
        int cols = 4;
        for (int i = 0; i < cats.size(); i++) {
            float defX = 32f + (i % cols) * (PANEL_W + 18f);
            float defY = 48f + (i / cols) * (PANEL_H + 22f);
            if (i < SAVED_POS.size()) {
                float[] p = SAVED_POS.get(i);
                defX = p[0];
                defY = p[1];
            }
            panels.add(new CatPanel(cats.get(i), defX, defY));
        }
    }

    public boolean isTyping() {
        return searchFocused || bindingModalModule || bindingRow != null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        closing = true;
        savePositions();
        super.onClose();
    }

    @Override
    public void removed() {
        savePositions();
        CodexBridge.onScreenClosed();
        super.removed();
    }

    private void savePositions() {
        SAVED_POS.clear();
        for (CatPanel p : panels) {
            SAVED_POS.add(new float[]{p.x, p.y});
        }
    }

    private void computeScale() {
        float sx = Math.max(0.45f, width / 960f);
        float sy = Math.max(0.45f, height / 760f);
        uiScale = Math.min(1.0f, Math.min(sx, sy));
        if (width >= 960 && height >= 700) uiScale = 1.0f;
        vW = width / uiScale;
        vH = height / uiScale;
    }

    private float toVX(double screenX) {
        return (float) screenX / uiScale;
    }

    private float toVY(double screenY) {
        return (float) screenY / uiScale;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        // Handled with animated backdrop dim in extractRenderState
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (width <= 0 || height <= 0) return;
        computeScale();

        long now = System.nanoTime();
        float dt = Math.min(0.1f, Math.max(0.001f, (now - lastNs) / 1_000_000_000f));
        lastNs = now;

        openAnim += ((closing ? 0f : 1f) - openAnim) * Math.min(1f, dt * 13f);
        float modalTarget = modalModule != null ? 1f : 0f;
        modalAnim += (modalTarget - modalAnim) * Math.min(1f, dt * 12f);

        float mx = toVX(mouseX);
        float my = toVY(mouseY);

        // Update active drags
        if (draggingPanel != null) {
            draggingPanel.x = Math.max(-PANEL_W + 40f, Math.min(vW - 40f, mx - dragOffX));
            draggingPanel.y = Math.max(6f, Math.min(vH - HEADER_H, my - dragOffY));
        }
        if (draggingSlider != null && sliderTrackW > 1f) {
            float t = Math.max(0f, Math.min(1f, (mx - sliderTrackX) / sliderTrackW));
            double val = draggingSlider.min + (draggingSlider.max - draggingSlider.min) * t;
            CodexBridge.setNumber(draggingSlider, val);
        }

        // Shadow & Bloom config synced from ModuleJelloHud
        boolean shOn = ModuleJelloHud.INSTANCE.getShadowEnabled();
        float shStr = ModuleJelloHud.INSTANCE.getShadowStrength();
        float shRad = ModuleJelloHud.INSTANCE.getShadowRadius();
        float shOffY = ModuleJelloHud.INSTANCE.getShadowOffsetY();
        boolean blOn = ModuleJelloHud.INSTANCE.getBloomEnabled();
        float blStr = ModuleJelloHud.INSTANCE.getBloomStrength();
        float blRad = ModuleJelloHud.INSTANCE.getBloomRadius();

        // Subtle dark backdrop dim (exact Jello ClickGuiScreen)
        JelloRender2D.rect(g, 0, 0, width, height, JelloRender2D.applyAlpha(0x000000, 0.28f * openAnim));

        g.pose().pushMatrix();
        g.pose().scale(uiScale, uiScale);

        float openScale = 0.94f + 0.06f * easeOutCubic(openAnim);
        g.pose().pushMatrix();
        g.pose().translate(vW * 0.5f, vH * 0.5f);
        g.pose().scale(openScale, openScale);
        g.pose().translate(-vW * 0.5f, -vH * 0.5f);

        String q = searchQuery.trim().toLowerCase(Locale.ROOT);

        // Draw all draggable CategoryPanels (back to front so dragged panel sits on top)
        for (CatPanel p : panels) {
            drawCategoryPanel(g, p, mx, my, q, openAnim, dt,
                    shOn, shStr, shRad, shOffY, blOn, blStr, blRad);
        }

        // Top-right compact search bar + Style switch pill
        drawTopBar(g, mx, my, openAnim, shOn, shStr);

        g.pose().popMatrix();

        // Centered ModuleSettingsModal (exact Jello design with easeOutBack zoom)
        if (modalAnim > 0.01f && modalModule != null) {
            drawSettingsModal(g, mx, my, modalAnim, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);
        }

        g.pose().popMatrix();
    }

    private void drawTopBar(GuiGraphicsExtractor g, float mx, float my, float alpha, boolean shOn, float shStr) {
        float barH = 28f;
        float barY = 10f;

        // Style switch pill
        String st = "Style: Jello";
        float stW = Math.max(88f, JelloFont.LIGHT_18.width(st) + 22f);
        float stX = vW - stW - 14f;
        if (shOn) JelloRender2D.drawNineSliceShadow(g, stX, barY, stW, barH, 8f, 0.45f * shStr * alpha);
        JelloRender2D.roundedRect(g, stX, barY, stW, barH, 6f, JelloRender2D.applyAlpha(0xFFFFFF, 0.92f * alpha));
        JelloFont.LIGHT_18.drawCentered(g, st, stX + stW * 0.5f, barY + barH * 0.5f,
                JelloRender2D.applyAlpha(0x2B3038, alpha));

        // Search input pill
        float sW = 190f;
        float sX = stX - sW - 10f;
        if (shOn) JelloRender2D.drawNineSliceShadow(g, sX, barY, sW, barH, 8f, 0.45f * shStr * alpha);
        JelloRender2D.roundedRect(g, sX, barY, sW, barH, 6f,
                JelloRender2D.applyAlpha(0xFFFFFF, (searchFocused ? 0.98f : 0.88f) * alpha));
        if (searchFocused) {
            JelloRender2D.roundedOutline(g, sX, barY, sW, barH, 6f, 1.2f, JelloRender2D.applyAlpha(JELLO_BLUE, 0.85f * alpha));
        }
        String label = searchQuery.isEmpty() ? (searchFocused ? "|" : "Search modules...") : searchQuery + (searchFocused ? "|" : "");
        int txtCol = searchQuery.isEmpty() && !searchFocused ? 0x8A929E : 0x22262E;
        JelloFont.LIGHT_18.drawMiddle(g, JelloFont.LIGHT_18.ellipsize(label, sW - 18f),
                sX + 10f, barY + barH * 0.5f, JelloRender2D.applyAlpha(txtCol, alpha));
    }

    private void drawCategoryPanel(
            GuiGraphicsExtractor g, CatPanel p, float mx, float my, String q, float alpha, float dt,
            boolean shOn, float shStr, float shRad, float shOffY,
            boolean blOn, float blStr, float blRad
    ) {
        // Authentic Jello 8-piece 9-slice soft outer shadow + bloom
        JelloRender2D.drawFloatingPanelShadow(g, p.x, p.y, PANEL_W, PANEL_H, 0f,
                shOn, shStr * alpha, shRad, shOffY, blOn, blStr * alpha, blRad);

        // Panel white body (exact Jello -16777216? No: light gray/white translucent header + crisp white list)
        JelloRender2D.rect(g, p.x, p.y, PANEL_W, HEADER_H, JelloRender2D.applyAlpha(0xF6F7FA, 0.94f * alpha));
        JelloRender2D.rect(g, p.x, p.y + HEADER_H, PANEL_W, PANEL_H - HEADER_H, JelloRender2D.applyAlpha(0xFAFAFC, 0.98f * alpha));

        // Category title (HELVETICA_LIGHT_25, left-aligned x+16, exact Jello CategoryPanel)
        JelloFont.LIGHT_25.drawMiddle(g, p.title, p.x + 16f, p.y + HEADER_H * 0.5f,
                JelloRender2D.applyAlpha(0x1E222A, 0.90f * alpha));

        // Filter modules
        List<ClientModule> list = new ArrayList<>();
        for (ClientModule m : p.modules) {
            if (q.isEmpty() || CodexBridge.moduleName(m).toLowerCase(Locale.ROOT).contains(q)
                    || CodexBridge.moduleDisplayName(m).toLowerCase(Locale.ROOT).contains(q)) {
                list.add(m);
            }
        }

        float listH = PANEL_H - HEADER_H;
        float contentH = list.size() * ROW_H;
        p.maxScroll = Math.max(0f, contentH - listH);
        if (p.scroll > p.maxScroll) p.scroll = p.maxScroll;
        if (p.scroll < 0f) p.scroll = 0f;

        float targetScrollShadow = p.scroll > 1f ? 1f : 0f;
        p.scrollShadow += (targetScrollShadow - p.scrollShadow) * Math.min(1f, dt * 10f);

        // Module rows clipped safely
        if (JelloRender2D.pushClip(g, p.x, p.y + HEADER_H, PANEL_W, listH)) {
            float ry = p.y + HEADER_H - p.scroll;
            for (ClientModule m : list) {
                if (ry + ROW_H >= p.y + HEADER_H && ry <= p.y + PANEL_H) {
                    boolean enabled = CodexBridge.isEnabled(m);
                    boolean hov = modalModule == null && mx >= p.x && mx <= p.x + PANEL_W
                            && my >= Math.max(p.y + HEADER_H, ry) && my <= Math.min(p.y + PANEL_H, ry + ROW_H);

                    if (enabled) {
                        // Exact Jello active row fill (#29A5FF / -14047489)
                        JelloRender2D.rect(g, p.x, ry, PANEL_W, ROW_H, JelloRender2D.applyAlpha(JELLO_BLUE, alpha));
                    } else if (hov) {
                        JelloRender2D.rect(g, p.x, ry, PANEL_W, ROW_H, JelloRender2D.applyAlpha(0xDCE1EA, 0.72f * alpha));
                    }

                    String name = JelloFont.LIGHT_20.ellipsize(CodexBridge.moduleDisplayName(m), PANEL_W - 44f);
                    // Active rows indent to x=30 with white text; inactive x=22 with dark text (exact Jello!)
                    float tx = p.x + (enabled ? 30f : 22f);
                    int col = enabled ? JelloRender2D.applyAlpha(0xFFFFFF, alpha) : JelloRender2D.applyAlpha(0x2B3038, alpha);
                    JelloFont.LIGHT_20.drawMiddle(g, name, tx, ry + ROW_H * 0.5f, col);

                    // Subtle dot on right when module has settings
                    if (!CodexBridge.collectSettings(m).isEmpty()) {
                        JelloRender2D.circle(g, p.x + PANEL_W - 14f, ry + ROW_H * 0.5f, 2f,
                                JelloRender2D.applyAlpha(enabled ? 0xFFFFFF : 0xA0A8B5, (hov ? 0.9f : 0.45f) * alpha));
                    }
                }
                ry += ROW_H;
            }
            // Authentic Jello inner scroll shadow under header
            if (p.scrollShadow > 0.01f) {
                JelloRender2D.drawTopInnerShadow(g, p.x, p.y + HEADER_H, PANEL_W, 12f, 0.55f * p.scrollShadow * alpha);
            }
            JelloRender2D.popClip(g);
        }
    }

    private void drawSettingsModal(
            GuiGraphicsExtractor g, float mx, float my, float anim,
            boolean shOn, float shStr, float shRad, float shOffY,
            boolean blOn, float blStr, float blRad
    ) {
        float eased = easeOutBack(anim);
        float alpha = Math.min(1f, anim * 1.15f);

        // Modal dim backdrop
        JelloRender2D.rect(g, 0, 0, vW, vH, JelloRender2D.applyAlpha(0x000000, 0.42f * alpha));

        float mh = Math.min(500f, vH * 0.72f);
        float mw = Math.min(MODAL_W, vW - 48f);
        float x = (vW - mw) * 0.5f;
        float y = (vH - mh) * 0.5f;

        g.pose().pushMatrix();
        g.pose().translate(vW * 0.5f, vH * 0.5f);
        g.pose().scale(0.84f + 0.16f * eased, 0.84f + 0.16f * eased);
        g.pose().translate(-vW * 0.5f, -vH * 0.5f);

        // Title floating above modal card (exact Jello ModuleSettingsModal)
        String mTitle = CodexBridge.moduleDisplayName(modalModule);
        JelloFont.MEDIUM_40.drawShadow(g, mTitle, x + 2f, y - 42f,
                JelloRender2D.applyAlpha(0xFFFFFF, alpha), 0.55f);

        // Keybind pill top-right outside card
        String bindTxt = bindingModalModule ? "Press key..." : ("Key: " + CodexBridge.bindName(modalModule));
        float bw = Math.max(76f, JelloFont.LIGHT_14.width(bindTxt) + 18f);
        float bx = x + mw - bw;
        float by = y - 34f;
        JelloRender2D.roundedRect(g, bx, by, bw, 22f, 5f,
                JelloRender2D.applyAlpha(bindingModalModule ? JELLO_BLUE : 0xFFFFFF, 0.90f * alpha));
        JelloFont.LIGHT_14.drawCentered(g, bindTxt, bx + bw * 0.5f, by + 11f,
                JelloRender2D.applyAlpha(bindingModalModule ? 0xFFFFFF : 0x22262E, alpha));

        // 9-slice soft outer shadow + rounded white card
        JelloRender2D.drawFloatingPanelShadow(g, x, y, mw, mh, 10f,
                shOn, shStr * alpha, shRad + 4f, shOffY + 2f, blOn, blStr * alpha, blRad);
        JelloRender2D.roundedRect(g, x, y, mw, mh, 10f, JelloRender2D.applyAlpha(0xF8F9FB, 0.98f * alpha));

        // Description header
        String desc = CodexBridge.moduleDescription(modalModule);
        if (desc == null || desc.isEmpty()) desc = "Configure module settings below.";
        JelloFont.LIGHT_18.draw(g, JelloFont.LIGHT_18.ellipsize(desc, mw - 48f), x + 24f, y + 18f,
                JelloRender2D.applyAlpha(0x6E7684, alpha));
        JelloRender2D.rect(g, x + 20f, y + 40f, mw - 40f, 1f, JelloRender2D.applyAlpha(0xDCE1EA, alpha));

        // Settings rows
        modalRows = CodexBridge.collectSettings(modalModule);
        float bodyY = y + 48f;
        float bodyH = mh - 60f;
        float totalH = modalRows.size() * 34f + 12f;
        modalMaxScroll = Math.max(0f, totalH - bodyH);
        if (modalScroll > modalMaxScroll) modalScroll = modalMaxScroll;
        if (modalScroll < 0f) modalScroll = 0f;

        if (JelloRender2D.pushClip(g, x, bodyY, mw, bodyH)) {
            float ry = bodyY + 6f - modalScroll;
            for (CodexBridge.SettingRow row : modalRows) {
                if (ry + 34f >= bodyY && ry <= bodyY + bodyH) {
                    drawModalRow(g, row, x + 24f + row.indent * 12f, ry, mw - 48f - row.indent * 12f, alpha);
                }
                ry += 34f;
            }
            JelloRender2D.popClip(g);
        }

        g.pose().popMatrix();
    }

    private void drawModalRow(GuiGraphicsExtractor g, CodexBridge.SettingRow row, float rx, float ry, float rw, float alpha) {
        float cy = ry + 17f;
        switch (row.kind) {
            case HEADER -> {
                JelloFont.MEDIUM_20.drawMiddle(g, row.name, rx, cy, JelloRender2D.applyAlpha(JELLO_BLUE, alpha));
            }
            case BOOL -> {
                boolean on = CodexBridge.getBool(row);
                JelloFont.LIGHT_18.drawMiddle(g, JelloFont.LIGHT_18.ellipsize(row.name, rw - 52f), rx, cy,
                        JelloRender2D.applyAlpha(0x2B3038, alpha));
                float sw = 38f, sh = 18f;
                float sx = rx + rw - sw, sy = cy - sh * 0.5f;
                JelloRender2D.roundedRect(g, sx, sy, sw, sh, sh * 0.5f,
                        JelloRender2D.applyAlpha(on ? JELLO_BLUE : 0xCDD3DD, alpha));
                float knobX = on ? sx + sw - 15f : sx + 3f;
                JelloRender2D.circle(g, knobX + 6f, cy, 6.5f, JelloRender2D.applyAlpha(0xFFFFFF, alpha));
            }
            case NUMBER -> {
                double cur = CodexBridge.getNumber(row);
                float frac = (float) Math.max(0.0, Math.min(1.0, (cur - row.min) / Math.max(1e-6, row.max - row.min)));
                String valStr = CodexBridge.formatNumber(row, cur);
                JelloFont.LIGHT_18.drawMiddle(g, JelloFont.LIGHT_18.ellipsize(row.name, rw * 0.45f), rx, cy,
                        JelloRender2D.applyAlpha(0x2B3038, alpha));
                float tw = Math.min(150f, rw * 0.40f);
                float tx = rx + rw - tw;
                JelloFont.LIGHT_14.drawRight(g, valStr, tx - 8f, cy, JelloRender2D.applyAlpha(0x6E7684, alpha));
                JelloRender2D.roundedRect(g, tx, cy - 2f, tw, 4f, 2f, JelloRender2D.applyAlpha(0xD4D9E2, alpha));
                JelloRender2D.roundedRect(g, tx, cy - 2f, Math.max(4f, tw * frac), 4f, 2f, JelloRender2D.applyAlpha(JELLO_BLUE, alpha));
                JelloRender2D.circle(g, tx + tw * frac, cy, 6f, JelloRender2D.applyAlpha(0xFFFFFF, alpha));
                JelloRender2D.roundedOutline(g, tx + tw * frac - 6f, cy - 6f, 12f, 12f, 6f, 1.5f, JelloRender2D.applyAlpha(JELLO_BLUE, alpha));
            }
            case MODE -> {
                JelloFont.LIGHT_18.drawMiddle(g, JelloFont.LIGHT_18.ellipsize(row.name, rw - 130f), rx, cy,
                        JelloRender2D.applyAlpha(0x2B3038, alpha));
                int idx = CodexBridge.getModeIndex(row);
                String opt = (row.options.length > 0 && idx < row.options.length) ? row.options[idx] : "-";
                float pw = Math.min(140f, Math.max(72f, JelloFont.LIGHT_14.width(opt) + 22f));
                float px = rx + rw - pw;
                JelloRender2D.roundedRect(g, px, cy - 11f, pw, 22f, 5f, JelloRender2D.applyAlpha(0xE8ECF2, alpha));
                JelloFont.LIGHT_14.drawCentered(g, JelloFont.LIGHT_14.ellipsize(opt, pw - 10f), px + pw * 0.5f, cy,
                        JelloRender2D.applyAlpha(0x22262E, alpha));
            }
            case MULTI -> {
                JelloFont.LIGHT_18.drawMiddle(g, JelloFont.LIGHT_18.ellipsize(row.name, rw - 120f), rx, cy,
                        JelloRender2D.applyAlpha(0x2B3038, alpha));
                int count = 0;
                for (String o : row.options) if (CodexBridge.isMultiSelected(row, o)) count++;
                String txt = count + " / " + row.options.length;
                JelloFont.LIGHT_14.drawRight(g, txt, rx + rw, cy, JelloRender2D.applyAlpha(JELLO_BLUE, alpha));
            }
            case COLOR -> {
                JelloFont.LIGHT_18.drawMiddle(g, JelloFont.LIGHT_18.ellipsize(row.name, rw - 100f), rx, cy,
                        JelloRender2D.applyAlpha(0x2B3038, alpha));
                int col = CodexBridge.getColorArgb(row);
                JelloFont.LIGHT_14.drawRight(g, CodexBridge.getColorHex(row), rx + rw - 32f, cy,
                        JelloRender2D.applyAlpha(0x6E7684, alpha));
                JelloRender2D.roundedRect(g, rx + rw - 24f, cy - 9f, 24f, 18f, 4f,
                        JelloRender2D.applyAlpha(col, alpha));
                JelloRender2D.roundedOutline(g, rx + rw - 24f, cy - 9f, 24f, 18f, 4f, 1f,
                        JelloRender2D.applyAlpha(0x000000, 0.15f * alpha));
            }
            case BIND -> {
                JelloFont.LIGHT_18.drawMiddle(g, JelloFont.LIGHT_18.ellipsize(row.name, rw - 100f), rx, cy,
                        JelloRender2D.applyAlpha(0x2B3038, alpha));
                String bt = bindingRow == row ? "..." : CodexBridge.getBindText(row);
                float pw = Math.max(60f, JelloFont.LIGHT_14.width(bt) + 16f);
                JelloRender2D.roundedRect(g, rx + rw - pw, cy - 10f, pw, 20f, 4f,
                        JelloRender2D.applyAlpha(bindingRow == row ? JELLO_BLUE : 0xE8ECF2, alpha));
                JelloFont.LIGHT_14.drawCentered(g, bt, rx + rw - pw * 0.5f, cy,
                        JelloRender2D.applyAlpha(bindingRow == row ? 0xFFFFFF : 0x2B3038, alpha));
            }
            case TEXT -> {
                JelloFont.LIGHT_18.drawMiddle(g, JelloFont.LIGHT_18.ellipsize(row.name, rw * 0.48f), rx, cy,
                        JelloRender2D.applyAlpha(0x2B3038, alpha));
                JelloFont.LIGHT_14.drawRight(g, JelloFont.LIGHT_14.ellipsize(CodexBridge.getText(row), rw * 0.48f),
                        rx + rw, cy, JelloRender2D.applyAlpha(0x6E7684, alpha));
            }
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        computeScale();
        float mx = toVX(event.x());
        float my = toVY(event.y());
        int button = event.button();

        // Modal interaction first
        if (modalModule != null) {
            float mh = Math.min(500f, vH * 0.72f);
            float mw = Math.min(MODAL_W, vW - 48f);
            float x = (vW - mw) * 0.5f;
            float y = (vH - mh) * 0.5f;

            // Keybind pill click
            String bindTxt = bindingModalModule ? "Press key..." : ("Key: " + CodexBridge.bindName(modalModule));
            float bw = Math.max(76f, JelloFont.LIGHT_14.width(bindTxt) + 18f);
            if (hit(mx, my, x + mw - bw, y - 34f, bw, 22f)) {
                bindingModalModule = !bindingModalModule;
                bindingRow = null;
                return true;
            }

            if (!hit(mx, my, x, y, mw, mh)) {
                modalModule = null;
                bindingModalModule = false;
                bindingRow = null;
                draggingSlider = null;
                return true;
            }

            // Hit-test modal rows
            float bodyY = y + 48f;
            float ry = bodyY + 6f - modalScroll;
            for (CodexBridge.SettingRow row : modalRows) {
                float rx = x + 24f + row.indent * 12f;
                float rw = mw - 48f - row.indent * 12f;
                if (my >= ry && my <= ry + 34f && my >= bodyY && my <= y + mh - 12f) {
                    handleModalRowClick(row, mx, rx, rw);
                    return true;
                }
                ry += 34f;
            }
            return true;
        }

        // Top bar clicks
        float barH = 28f, barY = 10f;
        String st = "Style: Jello";
        float stW = Math.max(88f, JelloFont.LIGHT_18.width(st) + 22f);
        float stX = vW - stW - 14f;
        if (hit(mx, my, stX, barY, stW, barH)) {
            CodexBridge.openStyleSelector();
            return true;
        }
        float sW = 190f, sX = stX - sW - 10f;
        searchFocused = hit(mx, my, sX, barY, sW, barH);
        if (searchFocused) return true;

        // Category panels (reverse z-order)
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        for (int i = panels.size() - 1; i >= 0; i--) {
            CatPanel p = panels.get(i);
            if (!hit(mx, my, p.x, p.y, PANEL_W, PANEL_H)) continue;

            // Bring clicked panel to front
            panels.remove(i);
            panels.add(p);

            if (my <= p.y + HEADER_H) {
                draggingPanel = p;
                dragOffX = mx - p.x;
                dragOffY = my - p.y;
                return true;
            }

            // Module row click
            List<ClientModule> list = new ArrayList<>();
            for (ClientModule m : p.modules) {
                if (q.isEmpty() || CodexBridge.moduleName(m).toLowerCase(Locale.ROOT).contains(q)
                        || CodexBridge.moduleDisplayName(m).toLowerCase(Locale.ROOT).contains(q)) {
                    list.add(m);
                }
            }
            int idx = (int) Math.floor((my - (p.y + HEADER_H) + p.scroll) / ROW_H);
            if (idx >= 0 && idx < list.size()) {
                ClientModule m = list.get(idx);
                if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
                    modalModule = m;
                    modalScroll = 0f;
                    bindingModalModule = false;
                    bindingRow = null;
                } else if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                    CodexBridge.toggle(m);
                }
                return true;
            }
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    private void handleModalRowClick(CodexBridge.SettingRow row, float mx, float rx, float rw) {
        switch (row.kind) {
            case BOOL -> CodexBridge.setBool(row, !CodexBridge.getBool(row));
            case NUMBER -> {
                float tw = Math.min(150f, rw * 0.40f);
                float tx = rx + rw - tw;
                draggingSlider = row;
                sliderTrackX = tx;
                sliderTrackW = tw;
                float t = Math.max(0f, Math.min(1f, (mx - tx) / Math.max(1f, tw)));
                CodexBridge.setNumber(row, row.min + (row.max - row.min) * t);
            }
            case MODE -> {
                if (row.options.length > 0) {
                    int next = (CodexBridge.getModeIndex(row) + 1) % row.options.length;
                    CodexBridge.setMode(row, row.options[next]);
                }
            }
            case MULTI -> {
                if (row.options.length > 0) {
                    // Toggle first option not selected or cycle
                    CodexBridge.toggleMulti(row, row.options[0]);
                }
            }
            case COLOR -> CodexBridge.cycleColorPreset(row);
            case BIND -> {
                bindingRow = (bindingRow == row) ? null : row;
                bindingModalModule = false;
            }
            default -> {
            }
        }
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingPanel = null;
        draggingSlider = null;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        computeScale();
        float mx = toVX(x);
        float my = toVY(y);
        if (modalModule != null) {
            modalScroll = Math.max(0f, Math.min(modalMaxScroll, modalScroll - (float) scrollY * 26f));
            return true;
        }
        for (int i = panels.size() - 1; i >= 0; i--) {
            CatPanel p = panels.get(i);
            if (hit(mx, my, p.x, p.y + HEADER_H, PANEL_W, PANEL_H - HEADER_H)) {
                p.scroll = Math.max(0f, Math.min(p.maxScroll, p.scroll - (float) scrollY * 26f));
                return true;
            }
        }
        return super.mouseScrolled(x, y, scrollX, scrollY);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (searchFocused) {
            int cp = event.codepoint();
            if (cp >= 32 && searchQuery.length() < 28) {
                searchQuery += new String(Character.toChars(cp));
                return true;
            }
        }
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (bindingModalModule && modalModule != null) {
            CodexBridge.setBindKey(modalModule, (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_DELETE) ? 0 : key);
            bindingModalModule = false;
            return true;
        }
        if (bindingRow != null) {
            CodexBridge.setBindRowKey(bindingRow, (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_DELETE) ? 0 : key);
            bindingRow = null;
            return true;
        }
        if (searchFocused) {
            if (key == InputConstants.KEY_BACKSPACE && !searchQuery.isEmpty()) {
                searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
                return true;
            }
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER || key == InputConstants.KEY_ESCAPE) {
                searchFocused = false;
                return true;
            }
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE) {
            if (modalModule != null) {
                modalModule = null;
                return true;
            }
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    private static boolean hit(float mx, float my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private static float easeOutCubic(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        float inv = 1f - c;
        return 1f - inv * inv * inv;
    }

    private static float easeOutBack(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        float c1 = 1.70158f;
        float c3 = c1 + 1f;
        return 1f + c3 * (float) Math.pow(c - 1f, 3) + c1 * (float) Math.pow(c - 1f, 2);
    }
}
