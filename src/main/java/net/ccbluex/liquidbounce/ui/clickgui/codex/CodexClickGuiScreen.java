package net.ccbluex.liquidbounce.ui.clickgui.codex;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.ccbluex.liquidbounce.LiquidBounce;
import net.ccbluex.liquidbounce.features.module.ClientModule;
import net.ccbluex.liquidbounce.features.module.ModuleCategory;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static net.ccbluex.liquidbounce.ui.clickgui.codex.CodexTheme.*;

/**
 * 1:1 faithful port of {@code BanCN-Re/CodexClickgui}'s {@code CodexScreen} (1551x1115 design space,
 * anti-aliased RenderPearl triangle meshes, baked TrueType Figtree/MiSans/Lucide fonts, animated blossom logo,
 * dotted-underline hero headline, module cards with lift & shadow, slide-out right settings pane,
 * bottom composer with context chips + command autocomplete + Ultra purple shimmer/sparks/burst slider,
 * title bar menus, collapsible sidebar with category counts & chat sessions/archive, toasts, and IME support).
 */
public class CodexClickGuiScreen extends Screen {
    private static final float RAIL_W = 64, SIDEBAR_W = 303, PANEL_TOP = 54, PANEL_BOTTOM = 1110, PANEL_RIGHT = 1547;
    private static final float PANE_W = 404;
    private static final float CARDS_TOP = 640, CARDS_BOTTOM = 900, CARD_H = 104, CARD_GAP = 12;
    private static final float[] MENU_X = {153, 218, 283, 347};
    private static final String[] MENUS = {"文件", "编辑", "视图", "帮助"};
    private static final float ACCOUNT_PANEL_W = 680, ACCOUNT_PANEL_H = 515;
    private static final float USAGE_POPUP_W = 380, USAGE_POPUP_H = 252;
    private static final int MAX_INPUT = 2000;

    // Effort popup constants (exact copy from CodexScreen.java).
    private static final int EFFORT_BLUE = 0xFF3988F6, EFFORT_BLUE_TEXT = 0xFF4A95F0;
    private static final int ULTRA_PURPLE = 0xFFA96BF0, ULTRA_BOLT = 0xFF9B48EB, ULTRA_SPARK = 0xFFA56BE9;
    private static final int[] ULTRA_STOPS = {0xFF3065DE, 0xFF7757EE, 0xFFB052F1, 0xFF7D42E7, 0xFF5631D0};
    private static final float[] ULTRA_AT = {0, 0.32f, 0.53f, 0.76f, 1};
    private static final int[][] SPARK_SEEDS = {
            {17, 15}, {20, 12}, {28, 18}, {48, 21}, {69, 23}, {95, 15}, {112, 20},
            {134, 15}, {138, 24}, {150, 9}, {165, 20}, {177, 10}, {190, 22}, {198, 26}, {217, 15},
            {237, 18}, {254, 12}, {275, 24}, {290, 14}, {315, 20}
    };
    private static final String ULTRA_WARNING = "更快消耗使用额度";

    private static final Deque<ClientModule> RECENT = new ArrayDeque<>();
    private static boolean sidebarOpen = true, categoriesOpen = true, recentOpen = false, archivedOpen = false;
    private static boolean fastMode;

    private enum View { ALL, CATEGORY, RECENT }
    private enum MainView { MODULES, CHAT }

    private record Place(View view, ModuleCategory category) {
    }

    private record Hit(float x, float y, float w, float h, Runnable left, Runnable right) {
        boolean contains(float px, float py) {
            return px >= x && py >= y && px < x + w && py < y + h;
        }
    }

    private record EffortStyle(float k, CodexFont heading, CodexFont caption, CodexFont option,
                               CodexFont icon, CodexFont smallIcon,
                               int background, int border, int text, int secondary, int muted,
                               int hoverBg, int rail, int knob) {
    }

    private final float W = 1551, H = 1115;
    private final float accountPanelX = Math.round((W - ACCOUNT_PANEL_W) / 2);
    private final float accountPanelY = Math.round((H - ACCOUNT_PANEL_H) / 2);
    private float usagePopupX = 388, usagePopupY = 128;

    private Place place = new Place(View.ALL, null);
    private final Deque<Place> back = new ArrayDeque<>(), forward = new ArrayDeque<>();

    private String input = "";
    private List<String> completions = List.of();
    private int completionIndex;

    private ClientModule selected;
    private ClientModule paneModule;
    private ClientModule bindingModule;
    private CodexBridge.SettingRow bindingRow;
    private CodexBridge.SettingRow editingTextRow;
    private String editingTextBuf = "";
    private CodexBridge.SettingRow draggingRow;
    private float dragX, dragW;

    private int openMenu = -1;
    private int lastMenu = -1;
    private boolean accountOpen;
    private boolean modelOpen;
    private boolean usageOpen;
    private boolean chatFollow = true;
    private MainView mainView = MainView.MODULES;
    private CodexChatState.Session renamePending;
    private String preedit = "";

    private final GuiEventListener textAnchor = new GuiEventListener() {
        @Override
        public void setFocused(boolean focused) {
        }

        @Override
        public boolean isFocused() {
            return true;
        }

        @Override
        public boolean capturesInput() {
            return true;
        }
    };

    // Effort popup state.
    private boolean effortModels, effortDragging;
    private int effortPreview = -1;
    private long ultraEnteredAt;
    private float effortAnchorRight, effortAnchorBottom;
    private float effortPopupX, effortPopupY, effortPopupW, effortPopupH;
    private float effortTriggerX, effortTriggerY, effortTriggerW, effortTriggerH;
    private float effortRailX, effortRailY, effortRailW, effortK = 1;
    private float sparkSpeed, sparkFrom, sparkTarget, sparkTravel;
    private long sparkChangedAt;
    private Runnable effortTooltip;

    private String toast = "";
    private long toastAt;
    private boolean toastError;
    private long placeChangedAt = System.currentTimeMillis();
    private String heroText = "", heroPrevious = "";
    private long heroChangedAt;

    private float scroll, targetScroll, maxScroll;
    private float paneScroll, paneTargetScroll, paneMaxScroll;
    private float open;
    private boolean closing;
    private long lastFrame, typedAt;
    private final long openedAt = System.currentTimeMillis();

    // Per-frame state.
    private float s, alpha, mouseX = -1, mouseY = -1, dt;
    private int originX, originY, frame;
    private final Map<Object, float[]> animations = new HashMap<>();
    private final List<Hit> hits = new ArrayList<>();
    private final Deque<float[]> clips = new ArrayDeque<>();
    private float clipX0 = -1e9f, clipY0 = -1e9f, clipX1 = 1e9f, clipY1 = 1e9f;

    public CodexClickGuiScreen() {
        super(Component.literal("Codex ClickGUI"));
        CodexChatState.ensureLoaded();
    }

    public boolean isTyping() {
        return !input.isEmpty() || !preedit.isEmpty() || editingTextRow != null
                || bindingModule != null || bindingRow != null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        closing = true;
    }

    @Override
    protected void init() {
        if (minecraft != null) {
            minecraft.onTextInputFocusChange(textAnchor, true);
        }
    }

    @Override
    public void removed() {
        if (minecraft != null) {
            minecraft.onTextInputFocusChange(textAnchor, false);
        }
        CodexBridge.saveModules();
        CodexBridge.onScreenClosed();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        // Keep the live game world visible behind the floating Codex window (matching CodexScreen).
    }

    // ---- frame --------------------------------------------------------------------------------

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int guiMouseX, int guiMouseY, float partialTick) {
        super.extractRenderState(g, guiMouseX, guiMouseY, partialTick);

        long now = System.nanoTime();
        dt = lastFrame == 0 ? 1 / 60f : Math.min(0.1f, (now - lastFrame) / 1.0e9f);
        lastFrame = now;
        frame++;
        open = approach(open, closing ? 0 : 1, closing ? 20 : 11);
        if (closing && open < 0.02f) {
            minecraft.gui.setScreen(null);
            return;
        }
        alpha = ease(open);

        Window window = minecraft.getWindow();
        int guiScale = window.getGuiScale();
        float fit = Math.min(window.getWidth() * 0.95f / W, window.getHeight() * 0.95f / H);
        s = Math.min(CodexFont.useScale(fit), fit);
        originX = snap(Math.round((window.getWidth() - W * s) / 2), guiScale);
        originY = snap(Math.round((window.getHeight() - H * s) / 2), guiScale);
        mouseX = toDesignX(guiMouseX);
        mouseY = toDesignY(guiMouseY);
        hits.clear();

        if (draggingRow != null) dragValue(draggingRow);
        scroll = approach(scroll, targetScroll, 18);
        paneScroll = approach(paneScroll, paneTargetScroll, 18);

        g.pose().pushMatrix();
        g.pose().translate(originX / (float) guiScale, originY / (float) guiScale);
        g.pose().scale(s / guiScale, s / guiScale);
        float zoom = 0.965f + 0.035f * alpha;
        g.pose().translate(W / 2, H / 2 + (1 - alpha) * 14);
        g.pose().scale(zoom, zoom);
        g.pose().translate(-W / 2, -H / 2);

        drawWindow(g);

        g.pose().popMatrix();
    }

    private void drawWindow(GuiGraphicsExtractor g) {
        CodexRender2D.shadow(g, 0, 0, W, H, 10, 56, 18, c(0x90000000));
        CodexRender2D.shadow(g, 0, 0, W, H, 10, 8, 2, c(0x60000000));
        CodexRender2D.roundedRect(g, 0, 0, W, H, 10, c(CHROME));

        float sidebar = anim("sidebar", sidebarOpen ? 1 : 0, 14);
        float sidebarW = SIDEBAR_W * ease(sidebar);
        float mainX = RAIL_W + sidebarW;

        drawTitleBar(g);
        drawRail(g);

        CodexRender2D.roundedRect(g, RAIL_W, PANEL_TOP, PANEL_RIGHT - RAIL_W, PANEL_BOTTOM - PANEL_TOP, 14, c(MAIN));
        if (sidebarW > 1) {
            if (pushClip(g, RAIL_W, PANEL_TOP, sidebarW, PANEL_BOTTOM - PANEL_TOP)) {
                CodexRender2D.roundedRect(g, RAIL_W, PANEL_TOP, SIDEBAR_W + 20, PANEL_BOTTOM - PANEL_TOP, 14, c(SIDEBAR));
                drawSidebar(g, RAIL_W - (SIDEBAR_W - sidebarW));
                popClip(g);
            }
            CodexRender2D.rect(g, mainX - 1, PANEL_TOP, 1, PANEL_BOTTOM - PANEL_TOP, c(SIDEBAR_DIVIDER));
        }
        CodexRender2D.roundedOutline(g, RAIL_W, PANEL_TOP, PANEL_RIGHT - RAIL_W, PANEL_BOTTOM - PANEL_TOP, 14, 1, c(PANEL_BORDER));

        drawMain(g, mainX);
        CodexRender2D.roundedOutline(g, 0, 0, W, H, 10, 1, c(WINDOW_BORDER));
        drawMenuDropdown(g);
        drawAccountPopup(g);
        drawEffortPopup(g, effortStyle());
        drawUsagePopup(g);
    }

    // ---- title bar ----------------------------------------------------------------------------

    private void drawTitleBar(GuiGraphicsExtractor g) {
        iconButton(g, CodexIcons.ARROW_LEFT, 25, 23, 34, back.isEmpty() ? 0xFF4C4D54 : ICON, this::goBack);
        iconButton(g, CodexIcons.ARROW_RIGHT, 68, 23, 34, forward.isEmpty() ? 0xFF4C4D54 : ICON, this::goForward);
        iconButton(g, CodexIcons.PANEL_LEFT, 110, 23, 34, ICON, () -> sidebarOpen = !sidebarOpen);

        for (int i = 0; i < MENUS.length; i++) {
            float w = CodexFont.SEMIBOLD.width(MENUS[i]);
            float x = MENU_X[i];
            boolean active = openMenu == i;
            float t = anim("menu" + i, active || hover(x - 8, 8, w + 16, 30) ? 1 : 0, 18);
            CodexRender2D.roundedRect(g, x - 8, 8, w + 16, 30, 6, c(CodexRender2D.fade(0xFF30313B, t)));
            CodexFont.SEMIBOLD.drawMiddle(g, MENUS[i], x, 23, c(CodexRender2D.mix(ICON, TEXT_SIDEBAR, t)));
            final int index = i;
            hit(x - 8, 8, w + 16, 30, () -> openMenu = openMenu == index ? -1 : index, null);
        }

        windowButton(g, CodexIcons.MINUS, 1408, 0xFFC8C8CA, false, this::onClose);
        windowButton(g, CodexIcons.SQUARE, 1465, 0xFFC8C8CA, false, () -> sidebarOpen = !sidebarOpen);
        windowButton(g, CodexIcons.X, 1522, 0xFFFFFFFF, true, this::onClose);
    }

    private void windowButton(GuiGraphicsExtractor g, char icon, float cx, int color, boolean close, Runnable action) {
        float x = cx - 28, w = 57;
        float t = anim("win" + icon, hover(x, 0, w, 46) ? 1 : 0, 20);
        int bg = close ? CLOSE_HOVER : 0xFF30313B;
        if (close) {
            if (pushClip(g, x, 0, w, 46)) {
                CodexRender2D.roundedRect(g, x, 0, w + 10, 56, 10, c(CodexRender2D.fade(bg, t)));
                popClip(g);
            }
        } else {
            CodexRender2D.rect(g, x, 0, w, 46, c(CodexRender2D.fade(bg, t)));
        }
        CodexFont.ICON_S.icon(g, icon, cx, 23, c(color));
        hit(x, 0, w, 46, action, null);
    }

    private void iconButton(GuiGraphicsExtractor g, char icon, float cx, float cy, float size, int color, Runnable action) {
        float t = anim("icon" + icon + cx + cy, hover(cx - size / 2, cy - size / 2, size, size) ? 1 : 0, 18);
        CodexRender2D.roundedRect(g, cx - size / 2, cy - size / 2, size, size, 8, c(CodexRender2D.fade(0xFF30313B, t)));
        CodexFont.ICON_M.icon(g, icon, cx, cy, c(CodexRender2D.mix(color, TEXT_SIDEBAR, t * 0.6f)));
        hit(cx - size / 2, cy - size / 2, size, size, action, null);
    }

    // ---- rail ---------------------------------------------------------------------------------

    private void drawRail(GuiGraphicsExtractor g) {
        List<ModuleCategory> cats = CodexBridge.categories();
        List<Place> places = new ArrayList<>();
        places.add(new Place(View.ALL, null));
        for (ModuleCategory category : cats) places.add(new Place(View.CATEGORY, category));

        float activeY = -1;
        float y = 87;
        float step = places.size() > 7 ? 50 : 55;
        float[] ys = new float[places.size()];
        for (int i = 0; i < places.size(); i++) {
            ys[i] = y;
            if (place.equals(places.get(i)) && !isSearching() && mainView == MainView.MODULES) activeY = y;
            y += step;
        }
        float separatorY = y - 22;
        float recentY = separatorY + 33;
        if (place.view() == View.RECENT && !isSearching() && mainView == MainView.MODULES) activeY = recentY;

        float shownY = anim("railActive", activeY < 0 ? -200 : activeY, 16);
        float shown = anim("railActiveAlpha", activeY < 0 ? 0 : 1, 16);
        if (shown > 0.01f) {
            CodexRender2D.roundedRect(g, 11, shownY - 22, 42, 44, 10, c(CodexRender2D.fade(RAIL_ACTIVE, shown)));
        }

        for (int i = 0; i < places.size(); i++) {
            Place target = places.get(i);
            char icon = CodexTheme.icon(target.category());
            railIcon(g, icon, ys[i], activeY == ys[i], () -> navigate(target));
        }
        CodexRender2D.rect(g, 19, separatorY, 28, 1, c(0xFF3A3B45));
        railIcon(g, CodexIcons.HISTORY, recentY, activeY == recentY, () -> navigate(new Place(View.RECENT, null)));
        railIcon(g, CodexIcons.LAYOUT_GRID, recentY + 55, false, () -> sidebarOpen = !sidebarOpen);

        String name = minecraft.getUser().getName();
        String initials = name.length() >= 2 ? name.substring(0, 2).toUpperCase(Locale.ROOT) : "LB";
        CodexRender2D.circle(g, 32.5f, 1082.5f, 14.5f, c(AVATAR));
        CodexFont.SMALL.drawCentered(g, initials, 32.5f, 1082.5f, c(0xFFE8DDF0));
        hit(16, 1066, 33, 33, () -> accountOpen = !accountOpen, null);
    }

    private void railIcon(GuiGraphicsExtractor g, char icon, float cy, boolean active, Runnable action) {
        boolean hovered = hover(11, cy - 22, 42, 44);
        float t = anim("rail" + icon, active ? 1 : hovered ? 0.55f : 0, 18);
        CodexFont.ICON_L.icon(g, icon, 32, cy, c(CodexRender2D.mix(ICON, TEXT, t)));
        hit(11, cy - 22, 42, 44, action, null);
    }

    // ---- sidebar ------------------------------------------------------------------------------

    private void drawSidebar(GuiGraphicsExtractor g, float x0) {
        float dx = x0 - RAIL_W;
        String brand = LiquidBounce.CLIENT_NAME;
        CodexFont.TITLE.drawMiddle(g, brand, 86 + dx, 87, c(TEXT));
        CodexFont.ICON_S.icon(g, CodexIcons.CHEVRON_DOWN, 86 + dx + CodexFont.TITLE.width(brand) + 14, 88, c(ICON));
        iconButton(g, CodexIcons.BELL, 292 + dx, 88, 32, ICON, () -> usageOpen = !usageOpen);
        iconButton(g, CodexIcons.SEARCH, 334 + dx, 88, 32, ICON, () -> {
            input = "";
            updateCompletions();
            navigate(new Place(View.ALL, null));
        });

        sidebarRow(g, dx, 139, CodexIcons.SQUARE_PEN, "全部模块",
                String.valueOf(CodexBridge.modules().size()),
                mainView == MainView.MODULES && place.view() == View.ALL && !isSearching(),
                () -> navigate(new Place(View.ALL, null)));

        float y = 192;
        List<ModuleCategory> cats = CodexBridge.categories();
        float categories = sectionHeader(g, dx, y, "分类", categoriesOpen, () -> categoriesOpen = !categoriesOpen, "categories");
        y += 28;
        float rowsH = cats.size() * 38;
        if (categories > 0.01f) {
            if (pushClip(g, RAIL_W, y, SIDEBAR_W, rowsH * categories)) {
                float rowY = y + 17 - (1 - categories) * 10;
                for (ModuleCategory category : cats) {
                    Place target = new Place(View.CATEGORY, category);
                    sidebarRow(g, dx, rowY, CodexTheme.icon(category), CodexBridge.categoryDisplayName(category),
                            String.valueOf(CodexBridge.modulesIn(category).size()),
                            mainView == MainView.MODULES && place.equals(target) && !isSearching(),
                            () -> navigate(target));
                    rowY += 38;
                }
                popClip(g);
            }
        }
        y += rowsH * categories + 29;

        float recent = sectionHeader(g, dx, y, "对话", recentOpen, () -> recentOpen = !recentOpen, "recent");
        y += 28;
        List<CodexChatState.Session> sessions = CodexChatState.sessions();
        List<CodexChatState.Session> archived = CodexChatState.archivedSessions();
        int archiveRows = 1 + (archivedOpen ? Math.max(1, archived.size()) : 0);
        float recentH = (Math.max(1, sessions.size()) + 1 + archiveRows) * 38;
        if (recent > 0.01f) {
            if (pushClip(g, RAIL_W, y, SIDEBAR_W, recentH * recent)) {
                float rowY = y + 17 - (1 - recent) * 10;
                sidebarRow(g, dx, rowY, CodexIcons.SQUARE_PEN, "开始新对话", null,
                        mainView == MainView.CHAT && CodexChatState.messages().isEmpty(), () -> {
                            CodexChatState.newSession();
                            renamePending = null;
                            mainView = MainView.CHAT;
                            chatFollow = true;
                        });
                rowY += 38;
                if (sessions.isEmpty()) {
                    CodexFont.SMALL.drawMiddle(g, "还没有对话记录", 115 + dx, rowY, c(TEXT_MUTED));
                }
                DateTimeFormatter day = DateTimeFormatter.ofPattern("MM-dd");
                for (CodexChatState.Session session : sessions) {
                    String title = CodexFont.SEMIBOLD.ellipsize(session.title, 116);
                    String when = day.format(Instant.ofEpochMilli(session.updatedMs).atZone(ZoneId.systemDefault()));
                    boolean rowHover = hover(76 + dx, rowY - 18, 280, 36);
                    sidebarRow(g, dx, rowY, CodexIcons.MESSAGE_CIRCLE, title, rowHover ? null : when,
                            mainView == MainView.CHAT && session == CodexChatState.current(), () -> {
                                renamePending = null;
                                CodexChatState.openSession(session);
                                mainView = MainView.CHAT;
                                chatFollow = true;
                            }, () -> {
                                renamePending = session;
                                input = "";
                                updateCompletions();
                                showToast("在下方输入新标题，回车确认");
                            });
                    if (rowHover) drawArchiveButton(g, dx, rowY, session);
                    rowY += 38;
                }
                sidebarRow(g, dx, rowY, CodexIcons.FOLDER, "已归档",
                        archived.isEmpty() ? null : String.valueOf(archived.size()), archivedOpen,
                        () -> archivedOpen = !archivedOpen);
                rowY += 38;
                if (archivedOpen && archived.isEmpty()) {
                    CodexFont.SMALL.drawMiddle(g, "没有归档的对话", 115 + dx, rowY, c(TEXT_MUTED));
                }
                for (CodexChatState.Session session : archived) {
                    if (!archivedOpen) break;
                    String title = CodexFont.SEMIBOLD.ellipsize(session.title, 128);
                    String when = day.format(Instant.ofEpochMilli(session.updatedMs).atZone(ZoneId.systemDefault()));
                    sidebarRow(g, dx, rowY, CodexIcons.ROTATE_CCW, title, when, false, () -> {
                        String result = CodexChatState.unarchiveSession(session);
                        showToast(result);
                        mainView = MainView.CHAT;
                        chatFollow = true;
                    });
                    rowY += 38;
                }
                popClip(g);
            }
        }
    }

    private void drawArchiveButton(GuiGraphicsExtractor g, float dx, float rowY, CodexChatState.Session session) {
        float bx = 76 + dx + 280 - 34, by = rowY;
        boolean btnHover = hover(bx - 4, by - 11, 26, 22);
        float t = anim("arch" + session.id, btnHover ? 1 : 0, 14);
        CodexRender2D.roundedRect(g, bx - 4, by - 11, 26, 22, 6, c(CodexRender2D.fade(ITEM_HOVER, t)));
        CodexFont.ICON_S.icon(g, CodexIcons.FOLDER, bx + 9, by, c(CodexRender2D.mix(TEXT_MUTED, TEXT, Math.max(t, 0.35f))));
        hit(bx - 4, by - 11, 26, 22, () -> showToast(CodexChatState.archiveSession(session)), null);
    }

    private float sectionHeader(GuiGraphicsExtractor g, float dx, float cy, String label, boolean expanded,
                                Runnable toggle, String key) {
        float t = anim("section" + key, expanded ? 1 : 0, 14);
        float w = CodexFont.SEMIBOLD.width(label);
        boolean hovered = hover(76 + dx, cy - 16, w + 50, 32);
        float h = anim("sectionHover" + key, hovered ? 1 : 0, 18);
        CodexFont.SEMIBOLD.drawMiddle(g, label, 86 + dx, cy, c(CodexRender2D.mix(TEXT_SECTION, TEXT_SIDEBAR, h)));
        float chevronX = 86 + dx + w + 14, chevronY = cy + 1;
        g.pose().pushMatrix();
        g.pose().translate(chevronX, chevronY);
        g.pose().rotate((float) (Math.PI / 2 * ease(t)));
        g.pose().translate(-chevronX, -chevronY);
        CodexFont.ICON_S.icon(g, CodexIcons.CHEVRON_RIGHT, chevronX, chevronY, c(CodexRender2D.mix(TEXT_SECTION, TEXT_SIDEBAR, h)));
        g.pose().popMatrix();
        hit(76 + dx, cy - 16, w + 50, 32, toggle, null);
        return ease(t);
    }

    private void sidebarRow(GuiGraphicsExtractor g, float dx, float cy, char icon, String label, String trailing,
                            boolean active, Runnable action) {
        sidebarRow(g, dx, cy, icon, label, trailing, active, action, null);
    }

    private void sidebarRow(GuiGraphicsExtractor g, float dx, float cy, char icon, String label, String trailing,
                            boolean active, Runnable action, Runnable right) {
        float x = 76 + dx, w = 280, h = 36;
        boolean hovered = hover(x, cy - h / 2, w, h);
        float t = anim("row" + label, active ? 1 : hovered ? 0.6f : 0, 18);
        int bg = active ? ITEM_ACTIVE : ITEM_HOVER;
        CodexRender2D.roundedRect(g, x, cy - h / 2, w, h, 8, c(CodexRender2D.fade(bg, t)));
        CodexFont.ICON_S.icon(g, icon, 95 + dx, cy, c(active ? TEXT : 0xFFC2C2C1));
        CodexFont.SEMIBOLD.drawMiddle(g, label, 115 + dx, cy, c(active ? TEXT : TEXT_SIDEBAR));
        if (trailing != null) CodexFont.SMALL.drawRight(g, trailing, x + w - 12, cy, c(TEXT_MUTED));
        hit(x, cy - h / 2, w, h, action, right);
    }

    // ---- main area ----------------------------------------------------------------------------

    private void drawMain(GuiGraphicsExtractor g, float mainX) {
        float pane = ease(anim("pane", selected != null ? 1 : 0, 13));
        float paneX = PANEL_RIGHT - PANE_W * pane;
        float contentRight = PANEL_RIGHT - PANE_W * pane;
        float cx = (mainX + contentRight) / 2;
        float composerW = Math.min(920, contentRight - mainX - 80);
        float composerX = cx - composerW / 2;

        drawHeader(g, mainX);
        if (mainView == MainView.CHAT) {
            drawChat(g, composerX, composerW, 130, 908);
        } else {
            drawHero(g, cx);
            drawCards(g, composerX, composerW);
        }
        drawComposer(g, composerX, 968, composerW, 122);
        if (pane > 0.002f) drawPane(g, paneX, pane);
        drawToast(g, (mainX + PANEL_RIGHT) / 2);
    }

    private void drawHeader(GuiGraphicsExtractor g, float mainX) {
        float tabX = mainX + 17;
        CodexRender2D.roundedRect(g, tabX, 68, 298, 40, 8, c(TAB));
        CodexRender2D.roundedOutline(g, tabX, 68, 298, 40, 8, 1, c(TAB_BORDER));
        char icon = mainView == MainView.CHAT ? CodexIcons.MESSAGE_CIRCLE
                : isSearching() ? CodexIcons.SEARCH : place.view() == View.RECENT ? CodexIcons.HISTORY
                : place.view() == View.CATEGORY ? CodexTheme.icon(place.category()) : CodexIcons.MESSAGE_CIRCLE;
        CodexFont.ICON_S.icon(g, icon, tabX + 22, 88, c(TEXT));
        CodexFont.SEMIBOLD.drawMiddle(g, CodexFont.SEMIBOLD.ellipsize(placeTitle(), 240), tabX + 38, 88, c(TEXT));
        iconButton(g, CodexIcons.PLUS, mainX + 345, 88, 32, ICON, () -> {
            input = "";
            updateCompletions();
            navigate(new Place(View.ALL, null));
        });

        float t = anim("paneButton", hover(1455, 70, 35, 35) || selected != null ? 1 : 0, 18);
        CodexRender2D.roundedRect(g, 1455, 70, 35, 35, 8, c(CodexRender2D.mix(BUTTON, 0xFF3B3D49, t)));
        CodexFont.ICON_S.icon(g, CodexIcons.PANEL_RIGHT, 1472.5f, 87.5f, c(CodexRender2D.mix(ICON, TEXT, t)));
        hit(1455, 70, 35, 35, () -> {
            if (selected != null) selected = null;
            else {
                List<ClientModule> list = visibleModules();
                if (!list.isEmpty()) select(list.getFirst());
            }
        }, null);
        iconButton(g, CodexIcons.SQUARE_PLUS, 1515, 88, 32, ICON, () -> {
            CodexBridge.reloadModules();
            showToast("已重新加载配置");
        });

        CodexRender2D.rect(g, mainX, 119, PANEL_RIGHT - mainX, 1, c(HEADER_DIVIDER));
    }

    private String placeTitle() {
        if (mainView == MainView.CHAT) return "对话";
        if (isSearching()) return "搜索 “" + displayClip(input.trim(), 40) + "”";
        return switch (place.view()) {
            case ALL -> "全部模块";
            case RECENT -> "最近";
            case CATEGORY -> CodexBridge.categoryDisplayName(place.category());
        };
    }

    private void drawHero(GuiGraphicsExtractor g, float cx) {
        float breathe = 1 + 0.018f * (float) Math.sin((System.currentTimeMillis() - openedAt) / 700.0);
        g.pose().pushMatrix();
        g.pose().translate(cx, 492);
        g.pose().scale(breathe, breathe);
        drawLogo(g, 1);
        g.pose().popMatrix();

        String text = heroLine();
        if (!text.equals(heroText)) {
            heroPrevious = heroText;
            heroText = text;
            heroChangedAt = System.currentTimeMillis();
        }
        float t = ease(Math.min(1, (System.currentTimeMillis() - heroChangedAt) / 280f));
        if (t < 1 && !heroPrevious.isEmpty()) drawHeadline(g, heroPrevious, cx, 579 - 10 * t, 1 - t);
        drawHeadline(g, heroText, cx, 579 + 10 * (1 - t), heroPrevious.isEmpty() ? 1 : t);
    }

    private String heroLine() {
        String brand = LiquidBounce.CLIENT_NAME;
        if (isSearching()) return "搜索 \u0001" + displayClip(input.trim(), 48) + "\u0001 的模块";
        return switch (place.view()) {
            case ALL -> "你想让我们在 \u0001" + brand + "\u0001 中启用什么?";
            case RECENT -> "最近在 \u0001" + brand + "\u0001 中切换的模块";
            case CATEGORY -> "你想在 \u0001" + CodexBridge.categoryDisplayName(place.category()) + "\u0001 中启用什么?";
        };
    }

    private void drawHeadline(GuiGraphicsExtractor g, String line, float cx, float cy, float fade) {
        String[] parts = line.split("\u0001", -1);
        float total = 0;
        for (String part : parts) total += CodexFont.HERO.width(part);
        float x = cx - total / 2;
        for (int i = 0; i < parts.length; i++) {
            float w = CodexFont.HERO.width(parts[i]);
            CodexFont.HERO.drawMiddle(g, parts[i], x, cy, c(CodexRender2D.fade(TEXT, fade)));
            if (i % 2 == 1) {
                for (float d = 0; d < w; d += 4) {
                    CodexRender2D.rect(g, x + d, cy + 18, Math.min(2, w - d), 1.2f, c(CodexRender2D.fade(0xFF8A8B91, fade)));
                }
            }
            x += w;
        }
    }

    private void drawLogo(GuiGraphicsExtractor g, float scale) {
        int petals = 8;
        float orbit = 17 * scale, radius = 13 * scale, stroke = 2.4f * scale;
        for (int i = 0; i < petals; i++) {
            double a = Math.PI * 2 * i / petals + Math.PI / 8;
            CodexRender2D.circle(g, (float) Math.cos(a) * orbit, (float) Math.sin(a) * orbit, radius, c(LOGO));
        }
        for (int i = 0; i < petals; i++) {
            double a = Math.PI * 2 * i / petals + Math.PI / 8;
            CodexRender2D.circle(g, (float) Math.cos(a) * orbit, (float) Math.sin(a) * orbit, radius - stroke, c(MAIN));
        }
        CodexRender2D.circle(g, 0, 0, orbit, c(MAIN));
        CodexRender2D.line(g, -11 * scale, -7 * scale, -4 * scale, 0, stroke, c(LOGO));
        CodexRender2D.line(g, -4 * scale, 0, -11 * scale, 7 * scale, stroke, c(LOGO));
        CodexRender2D.line(g, 0, 8 * scale, 11 * scale, 8 * scale, stroke, c(LOGO));
    }

    // ---- module cards -------------------------------------------------------------------------

    private void drawCards(GuiGraphicsExtractor g, float x, float w) {
        List<ClientModule> modules = visibleModules();
        int columns = w >= 780 ? 3 : 2;
        float cardW = (w - CARD_GAP * (columns - 1)) / columns;
        int rows = (modules.size() + columns - 1) / columns;
        float total = rows == 0 ? 0 : rows * (CARD_H + CARD_GAP) - CARD_GAP;
        float area = CARDS_BOTTOM - CARDS_TOP;
        maxScroll = Math.max(0, total - area);
        targetScroll = Math.max(0, Math.min(targetScroll, maxScroll));

        if (modules.isEmpty()) {
            String empty = place.view() == View.RECENT && !isSearching() ? "还没有在这里切换过模块" : "没有匹配的模块";
            CodexFont.BODY.drawCentered(g, empty, x + w / 2, CARDS_TOP + 40, c(TEXT_MUTED));
            return;
        }

        if (pushClip(g, x - 8, CARDS_TOP - 8, w + 16, area + 16)) {
            long since = System.currentTimeMillis() - placeChangedAt;
            for (int i = 0; i < modules.size(); i++) {
                int row = i / columns, column = i % columns;
                float cardX = x + column * (cardW + CARD_GAP);
                float cardY = CARDS_TOP + row * (CARD_H + CARD_GAP) - scroll;
                if (cardY > CARDS_BOTTOM + 8 || cardY + CARD_H < CARDS_TOP - 8) continue;
                float appear = ease(Math.max(0, Math.min(1, (since - Math.min(i, 12) * 35) / 260f)));
                drawCard(g, modules.get(i), cardX, cardY + (1 - appear) * 14, cardW, appear);
            }
            popClip(g);
        }

        if (maxScroll > 0) {
            float barH = Math.max(30, area * area / total);
            float barY = CARDS_TOP + (area - barH) * (scroll / maxScroll);
            CodexRender2D.roundedRect(g, x + w + 14, barY, 4, barH, 2, c(0x40FFFFFF));
        }
    }

    private void drawCard(GuiGraphicsExtractor g, ClientModule module, float x, float y, float w, float appear) {
        boolean hovered = hover(x, y, w, CARD_H);
        float t = anim("card", module, hovered || selected == module ? 1 : 0, 16);
        float lift = 2 * t;
        y -= lift;
        CodexRender2D.shadow(g, x, y, w, CARD_H, 12, 6, 2, c(CodexRender2D.fade(0x30000000, appear)));
        CodexRender2D.shadow(g, x, y, w, CARD_H, 12, 26, 10, c(CodexRender2D.fade(0x60000000, t * appear)));
        CodexRender2D.roundedRect(g, x, y, w, CARD_H, 12, c(CodexRender2D.fade(CodexRender2D.mix(CARD, CARD_HOVER, t), appear)));
        CodexRender2D.roundedOutline(g, x, y, w, CARD_H, 12, 1, c(CodexRender2D.fade(selected == module ? TAB_BORDER
                : CodexRender2D.mix(CARD_BORDER, CARD_BORDER_HOVER, t), appear)));

        CodexFont.ICON_M.icon(g, CodexTheme.icon(module.getCategory()), x + 26, y + 26, c(CodexRender2D.fade(ICON, appear)));
        String key = CodexBridge.hasBind(module) ? CodexBridge.bindName(module) : "";
        float keyW = key.isEmpty() ? 0 : CodexFont.SMALL.width(key) + 14;
        CodexFont.SEMIBOLD.drawMiddle(g, CodexFont.SEMIBOLD.ellipsize(CodexBridge.moduleDisplayName(module), w - 80 - keyW),
                x + 46, y + 26, c(CodexRender2D.fade(TEXT, appear)));
        if (!key.isEmpty()) {
            CodexRender2D.roundedRect(g, x + w - 14 - keyW, y + 15, keyW, 22, 6, c(CodexRender2D.fade(TAB, appear)));
            CodexFont.SMALL.drawCentered(g, key, x + w - 14 - keyW / 2, y + 26, c(CodexRender2D.fade(TEXT_MUTED, appear)));
        }
        String desc = CodexBridge.moduleDescription(module);
        CodexFont.SMALL.drawMiddle(g, CodexFont.SMALL.ellipsize(desc.isEmpty() ? CodexBridge.moduleName(module) : desc, w - 36),
                x + 18, y + 55, c(CodexRender2D.fade(TEXT_MUTED, appear)));

        hit(x, y, w, CARD_H, () -> select(selected == module ? null : module), () -> select(module));
        boolean on = CodexBridge.isEnabled(module);
        CodexRender2D.circle(g, x + 22, y + 82, 3.5f, c(CodexRender2D.fade(on ? 0xFF4ADE80 : 0xFF5E6068, appear)));
        CodexFont.SMALL.drawMiddle(g, on ? "已启用" : "未启用", x + 32, y + 82,
                c(CodexRender2D.fade(on ? TEXT_SIDEBAR : TEXT_MUTED, appear)));
        drawSwitch(g, x + w - 18 - 36, y + 72, on, module, appear, () -> toggleModule(module));
    }

    private void drawSwitch(GuiGraphicsExtractor g, float x, float y, boolean on, Object key, float fade, Runnable action) {
        float t = ease(anim("switch", key, on ? 1 : 0, 16));
        boolean hovered = hover(x - 2, y - 2, 40, 24);
        CodexRender2D.roundedRect(g, x, y, 36, 20, 10, c(CodexRender2D.fade(CodexRender2D.mix(TRACK, SEND, t), fade)));
        float knobX = x + 10 + 16 * t;
        CodexRender2D.circle(g, knobX, y + 10, hovered ? 8 : 7.5f, c(CodexRender2D.fade(CodexRender2D.mix(0xFFD8D8DC, MAIN, t), fade)));
        hit(x - 2, y - 2, 40, 24, action, null);
    }

    // ---- chat stream --------------------------------------------------------------------------

    private void drawChat(GuiGraphicsExtractor g, float x, float w, float top, float bottom) {
        List<CodexChatState.Msg> chat = CodexChatState.messages();
        float viewH = bottom - top;
        if (chat.isEmpty()) {
            maxScroll = 0;
            float cy = (top + bottom) / 2;
            CodexFont.TITLE.drawCentered(g, "Codex 指令助手", x + w / 2, cy - 30, c(TEXT));
            CodexFont.BODY.drawCentered(g, "以 " + CodexBridge.commandPrefix() + " 开头直接运行客户端指令，或输入模块名快速切换",
                    x + w / 2, cy + 6, c(TEXT_MUTED));
            return;
        }
        float total = 24;
        List<List<String>> wrappedAll = new ArrayList<>(chat.size());
        for (CodexChatState.Msg msg : chat) {
            float maxW = msg.role() == CodexChatState.Role.USER ? w * 0.66f : w - 40;
            List<String> lines = wrapRich(CodexFont.BODY, msg.text(), maxW);
            wrappedAll.add(lines);
            total += msg.role() == CodexChatState.Role.CALL ? 36 : lines.size() * 24 + 28;
        }
        maxScroll = Math.max(0, total - viewH);
        if (chatFollow) targetScroll = maxScroll;
        targetScroll = Math.max(0, Math.min(targetScroll, maxScroll));

        if (pushClip(g, x - 12, top, w + 24, viewH)) {
            float y = top + 12 - scroll;
            for (int i = 0; i < chat.size(); i++) {
                CodexChatState.Msg msg = chat.get(i);
                List<String> lines = wrappedAll.get(i);
                if (msg.role() == CodexChatState.Role.CALL) {
                    float bw = Math.min(w - 24, CodexFont.SMALL.width(msg.text()) + 38);
                    CodexRender2D.roundedRect(g, x, y, bw, 28, 8, c(CARD));
                    CodexRender2D.roundedOutline(g, x, y, bw, 28, 8, 1, c(CARD_BORDER));
                    CodexFont.ICON_S.icon(g, CodexIcons.TERMINAL, x + 16, y + 14, c(ORANGE));
                    CodexFont.SMALL.drawMiddle(g, msg.text(), x + 30, y + 14, c(TEXT_SIDEBAR));
                    y += 36;
                } else if (msg.role() == CodexChatState.Role.USER) {
                    float lw = 0;
                    for (String ln : lines) lw = Math.max(lw, CodexFont.BODY.width(ln));
                    float bw = Math.min(w * 0.7f, lw + 32);
                    float bh = lines.size() * 24 + 18;
                    float bx = x + w - bw;
                    CodexRender2D.roundedRect(g, bx, y, bw, bh, 14, c(COMPOSER));
                    for (int j = 0; j < lines.size(); j++) {
                        CodexFont.BODY.drawMiddle(g, lines.get(j), bx + 16, y + 21 + j * 24, c(TEXT));
                    }
                    y += bh + 10;
                } else {
                    for (int j = 0; j < lines.size(); j++) {
                        CodexFont.BODY.drawMiddle(g, lines.get(j), x + 8, y + 14 + j * 24, c(TEXT_SIDEBAR));
                    }
                    y += lines.size() * 24 + 28;
                }
            }
            popClip(g);
        }
    }

    // ---- slide-out settings pane --------------------------------------------------------------

    private void drawPane(GuiGraphicsExtractor g, float x, float openAmount) {
        if (selected != null) paneModule = selected;
        ClientModule module = paneModule;
        if (module == null) return;
        float w = PANEL_RIGHT - x;
        if (w <= 4f) return;

        CodexRender2D.shadow(g, x, 120, w, PANEL_BOTTOM - 120, 0, 40, 0, c(CodexRender2D.fade(0x70000000, openAmount)));
        if (!pushClip(g, x, 120, w, PANEL_BOTTOM - 120)) return;
        CodexRender2D.roundedRect(g, x, 120, w, PANEL_BOTTOM - 120, 14, c(SIDEBAR));
        CodexRender2D.rect(g, x, 120, w, 20, c(SIDEBAR));
        CodexRender2D.rect(g, x, 120, 20, PANEL_BOTTOM - 120, c(SIDEBAR));
        CodexRender2D.rect(g, x, 120, 1, PANEL_BOTTOM - 120, c(SIDEBAR_DIVIDER));

        float px = x + 24, pw = PANE_W - 48;
        float fade = openAmount;
        CodexRender2D.roundedRect(g, px, 146, 40, 40, 10, c(CodexRender2D.fade(TAB, fade)));
        CodexFont.ICON_L.icon(g, CodexTheme.icon(module.getCategory()), px + 20, 166, c(CodexRender2D.fade(TEXT, fade)));
        CodexFont.TITLE.drawMiddle(g, CodexFont.TITLE.ellipsize(CodexBridge.moduleDisplayName(module), pw - 102),
                px + 54, 155, c(CodexRender2D.fade(TEXT, fade)));
        CodexFont.SMALL.drawMiddle(g, CodexBridge.categoryDisplayName(module.getCategory()) + " · " + CodexBridge.moduleName(module),
                px + 55, 180, c(CodexRender2D.fade(TEXT_MUTED, fade)));
        iconButton(g, CodexIcons.X, x + w - 34, 166, 32, ICON, () -> selected = null);

        List<CodexBridge.SettingRow> rows = CodexBridge.collectSettings(module);
        float contentStartY = 206;
        float contentH = PANEL_BOTTOM - 120 - (contentStartY - 120) - 16;

        float totalH = 0;
        String desc = CodexBridge.moduleDescription(module);
        List<String> descLines = desc.isEmpty() ? List.of() : wrap(CodexFont.SMALL, desc, pw, 3);
        totalH += descLines.size() * 20 + 14;
        totalH += 52 + 20; // enable row
        totalH += 16;      // "设置" header
        float blockH = 8;
        for (CodexBridge.SettingRow row : rows) blockH += rowHeight(row, pw - 32);
        blockH += 52;      // bind row
        totalH += blockH + 16;

        paneMaxScroll = Math.max(0, totalH - contentH);
        paneTargetScroll = Math.max(0, Math.min(paneTargetScroll, paneMaxScroll));

        if (pushClip(g, x + 1, contentStartY - 4, w - 2, contentH + 8)) {
            float y = contentStartY - paneScroll;
            for (String line : descLines) {
                CodexFont.SMALL.drawMiddle(g, line, px, y + 8, c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                y += 20;
            }
            y += 14;

            // Enable row.
            CodexRender2D.roundedRect(g, px, y, pw, 52, 12, c(CodexRender2D.fade(CARD, fade)));
            CodexRender2D.roundedOutline(g, px, y, pw, 52, 12, 1, c(CodexRender2D.fade(CARD_BORDER, fade)));
            CodexFont.SEMIBOLD.drawMiddle(g, "启用模块", px + 16, y + 26, c(CodexRender2D.fade(TEXT, fade)));
            drawSwitch(g, px + pw - 16 - 36, y + 16, CodexBridge.isEnabled(module), module, fade, () -> toggleModule(module));
            y += 72;

            // Settings block.
            CodexFont.SMALL.drawMiddle(g, "设置", px + 2, y, c(CodexRender2D.fade(TEXT_SECTION, fade)));
            y += 16;
            CodexRender2D.roundedRect(g, px, y, pw, blockH, 12, c(CodexRender2D.fade(CARD, fade)));
            CodexRender2D.roundedOutline(g, px, y, pw, blockH, 12, 1, c(CodexRender2D.fade(CARD_BORDER, fade)));
            float rowY = y + 4;
            for (CodexBridge.SettingRow row : rows) {
                float rh = rowHeight(row, pw - 32);
                if (rowY + rh >= contentStartY - 10 && rowY <= contentStartY + contentH + 10) {
                    drawSettingRow(g, row, px + 16, rowY, pw - 32, fade);
                }
                rowY += rh;
                CodexRender2D.rect(g, px + 16, rowY - 0.5f, pw - 32, 1, c(CodexRender2D.fade(0xFF34363F, fade)));
            }
            drawBindRow(g, module, px + 16, rowY, pw - 32, fade);
            popClip(g);
        }

        if (paneMaxScroll > 0) {
            float barH = Math.max(30, contentH * contentH / totalH);
            float barY = contentStartY + (contentH - barH) * (paneScroll / paneMaxScroll);
            CodexRender2D.roundedRect(g, x + w - 8, barY, 4, barH, 2, c(0x40FFFFFF));
        }
        popClip(g);
    }

    private float rowHeight(CodexBridge.SettingRow row, float innerW) {
        return switch (row.kind) {
            case HEADER -> 34;
            case NUMBER -> 64;
            case MODE -> {
                float total = 6;
                for (String opt : row.options) total += CodexFont.SMALL.width(opt) + 22;
                yield (row.options.length <= 4 && total <= innerW * 0.65f) ? 48 : 54;
            }
            case MULTI -> {
                float cx = 0;
                int lines = 1;
                for (String opt : row.options) {
                    float ow = CodexFont.SMALL.width(opt) + 20;
                    if (cx > 0 && cx + ow > innerW) {
                        cx = 0;
                        lines++;
                    }
                    cx += ow + 6;
                }
                yield 32 + lines * 28;
            }
            default -> 48;
        };
    }

    private void drawSettingRow(GuiGraphicsExtractor g, CodexBridge.SettingRow row, float x, float y, float w, float fade) {
        float indent = Math.min(24, row.indent * 12);
        float lx = x + indent;
        float lw = w - indent;
        switch (row.kind) {
            case HEADER -> {
                CodexFont.SMALL.drawMiddle(g, CodexFont.SMALL.ellipsize(row.name, lw), lx, y + 18,
                        c(CodexRender2D.fade(TEXT_SECTION, fade)));
            }
            case BOOL -> {
                boolean on = CodexBridge.getBool(row);
                CodexFont.BODY.drawMiddle(g, CodexFont.BODY.ellipsize(row.name, lw - 48), lx, y + 24,
                        c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                drawSwitch(g, x + w - 36, y + 14, on, row.id, fade, () -> CodexBridge.setBool(row, !on));
            }
            case NUMBER -> {
                double cur = CodexBridge.getNumber(row);
                CodexFont.BODY.drawMiddle(g, CodexFont.BODY.ellipsize(row.name, lw - 74), lx, y + 22,
                        c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                CodexFont.SMALL.drawRight(g, CodexBridge.formatNumber(row, cur), x + w, y + 22,
                        c(CodexRender2D.fade(TEXT, fade)));
                double span = Math.max(1e-9, row.max - row.min);
                float fraction = (float) Math.max(0, Math.min(1, (cur - row.min) / span));
                float shown = anim("slider" + row.id, fraction, 22);
                float trackY = y + 44;
                boolean active = draggingRow == row || hover(lx - 6, trackY - 10, lw + 12, 20);
                float grow = anim("sliderHover" + row.id, active ? 1 : 0, 18);
                CodexRender2D.roundedRect(g, lx, trackY - 2, lw, 4, 2, c(CodexRender2D.fade(TRACK, fade)));
                CodexRender2D.roundedRect(g, lx, trackY - 2, Math.max(4, lw * shown), 4, 2, c(CodexRender2D.fade(SEND, fade)));
                CodexRender2D.circle(g, lx + lw * shown, trackY, 6 + 2 * grow,
                        c(CodexRender2D.fade(CodexRender2D.withAlpha(SEND, 0x30), grow * fade)));
                CodexRender2D.circle(g, lx + lw * shown, trackY, 6, c(CodexRender2D.fade(SEND, fade)));
                hit(lx - 8, trackY - 12, lw + 16, 24, () -> {
                    draggingRow = row;
                    dragX = lx;
                    dragW = lw;
                    dragValue(row);
                }, null);
            }
            case MODE -> {
                String[] modes = row.options;
                if (modes.length == 0) return;
                int activeIdx = CodexBridge.getModeIndex(row);
                float total = 6;
                float[] widths = new float[modes.length];
                for (int i = 0; i < modes.length; i++) {
                    widths[i] = CodexFont.SMALL.width(modes[i]) + 22;
                    total += widths[i];
                }
                if (modes.length <= 4 && total <= lw * 0.65f) {
                    // Exact Codex animated sliding-pill segmented control.
                    CodexFont.BODY.drawMiddle(g, CodexFont.BODY.ellipsize(row.name, lw - total - 10), lx, y + 24,
                            c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                    float sx = x + w - total, sy = y + 9;
                    CodexRender2D.roundedRect(g, sx, sy, total, 30, 9, c(CodexRender2D.fade(CHROME, fade)));
                    float ox = sx + 3, selX = ox, selW = widths[0];
                    for (int i = 0; i < modes.length; i++) {
                        if (i == activeIdx) {
                            selX = ox;
                            selW = widths[i];
                        }
                        ox += widths[i];
                    }
                    float pillX = anim("modeX" + row.id, selX, 18);
                    float pillW = anim("modeW" + row.id, selW, 18);
                    CodexRender2D.roundedRect(g, pillX, sy + 3, pillW, 24, 7, c(CodexRender2D.fade(TAB, fade)));
                    CodexRender2D.roundedOutline(g, pillX, sy + 3, pillW, 24, 7, 1, c(CodexRender2D.fade(TAB_BORDER, fade)));
                    ox = sx + 3;
                    for (int i = 0; i < modes.length; i++) {
                        boolean on = i == activeIdx;
                        CodexFont.SMALL.drawCentered(g, modes[i], ox + widths[i] / 2, sy + 15,
                                c(CodexRender2D.fade(on ? TEXT : TEXT_MUTED, fade)));
                        final String target = modes[i];
                        hit(ox, sy, widths[i], 30, () -> CodexBridge.setMode(row, target), null);
                        ox += widths[i];
                    }
                } else {
                    // Compact cycle pill for modes with many options.
                    CodexFont.BODY.drawMiddle(g, CodexFont.BODY.ellipsize(row.name, lw - 140), lx, y + 27,
                            c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                    String cur = modes[Math.max(0, Math.min(modes.length - 1, activeIdx))];
                    float pw = Math.min(148, Math.max(84, CodexFont.SMALL.width(cur) + 28));
                    float px = x + w - pw, py = y + 13;
                    boolean hov = hover(px, py, pw, 28);
                    CodexRender2D.roundedRect(g, px, py, pw, 28, 8, c(CodexRender2D.fade(hov ? TAB : CHROME, fade)));
                    CodexRender2D.roundedOutline(g, px, py, pw, 28, 8, 1, c(CodexRender2D.fade(TAB_BORDER, fade)));
                    CodexFont.SMALL.drawCentered(g, CodexFont.SMALL.ellipsize(cur, pw - 16), px + pw / 2, py + 14,
                            c(CodexRender2D.fade(TEXT, fade)));
                    int nextIdx = (activeIdx + 1) % modes.length;
                    int prevIdx = Math.floorMod(activeIdx - 1, modes.length);
                    hit(px, py, pw, 28, () -> CodexBridge.setMode(row, modes[nextIdx]),
                            () -> CodexBridge.setMode(row, modes[prevIdx]));
                }
            }
            case MULTI -> {
                CodexFont.BODY.drawMiddle(g, CodexFont.BODY.ellipsize(row.name, lw), lx, y + 18,
                        c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                float cx = lx, cy = y + 32;
                for (String opt : row.options) {
                    float ow = CodexFont.SMALL.width(opt) + 20;
                    if (cx > lx && cx + ow > x + w) {
                        cx = lx;
                        cy += 28;
                    }
                    boolean on = CodexBridge.isMultiSelected(row, opt);
                    CodexRender2D.roundedRect(g, cx, cy, ow, 22, 6, c(CodexRender2D.fade(on ? TAB : CHROME, fade)));
                    CodexRender2D.roundedOutline(g, cx, cy, ow, 22, 6, 1,
                            c(CodexRender2D.fade(on ? TAB_BORDER : CARD_BORDER, fade)));
                    CodexFont.SMALL.drawCentered(g, opt, cx + ow / 2, cy + 11,
                            c(CodexRender2D.fade(on ? TEXT : TEXT_MUTED, fade)));
                    final String target = opt;
                    hit(cx, cy, ow, 22, () -> CodexBridge.toggleMulti(row, target), null);
                    cx += ow + 6;
                }
            }
            case BIND -> {
                boolean listening = bindingRow != null && bindingRow.id.equals(row.id);
                CodexFont.BODY.drawMiddle(g, CodexFont.BODY.ellipsize(row.name, lw - 110), lx, y + 24,
                        c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                String text = listening ? "按键 · Esc清除" : CodexBridge.getBindText(row);
                float pw = CodexFont.SMALL.width(text) + 22, px = x + w - pw;
                float pulse = listening ? 0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() / 160.0) : 0;
                CodexRender2D.roundedRect(g, px, y + 10, pw, 28, 8, c(CodexRender2D.fade(listening ? TAB : CHROME, fade)));
                CodexRender2D.roundedOutline(g, px, y + 10, pw, 28, 8, 1,
                        c(CodexRender2D.fade(CodexRender2D.mix(TAB_BORDER, SEND, pulse), fade)));
                CodexFont.SMALL.drawCentered(g, text, px + pw / 2, y + 24, c(CodexRender2D.fade(listening ? TEXT : TEXT_SIDEBAR, fade)));
                hit(px, y + 10, pw, 28, () -> {
                    bindingModule = null;
                    bindingRow = listening ? null : row;
                }, () -> {
                    CodexBridge.setBindRowKey(row, 0);
                    bindingRow = null;
                });
            }
            case TEXT -> {
                boolean focused = editingTextRow != null && editingTextRow.id.equals(row.id);
                CodexFont.BODY.drawMiddle(g, CodexFont.BODY.ellipsize(row.name, lw - 150), lx, y + 24,
                        c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                float pw = 140, px = x + w - pw;
                String shown = focused ? editingTextBuf + "|" : CodexBridge.getText(row);
                CodexRender2D.roundedRect(g, px, y + 10, pw, 28, 8, c(CodexRender2D.fade(CHROME, fade)));
                CodexRender2D.roundedOutline(g, px, y + 10, pw, 28, 8, 1,
                        c(CodexRender2D.fade(focused ? COMPOSER_FOCUS : CARD_BORDER, fade)));
                CodexFont.SMALL.drawMiddle(g, CodexFont.SMALL.ellipsize(shown.isEmpty() ? "…" : shown, pw - 16),
                        px + 8, y + 24, c(CodexRender2D.fade(shown.isEmpty() ? PLACEHOLDER : TEXT, fade)));
                hit(px, y + 10, pw, 28, () -> {
                    editingTextRow = row;
                    editingTextBuf = CodexBridge.getText(row);
                }, null);
            }
            case COLOR -> {
                CodexFont.BODY.drawMiddle(g, CodexFont.BODY.ellipsize(row.name, lw - 110), lx, y + 24,
                        c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                float pw = 96, px = x + w - pw;
                int argb = CodexBridge.getColorArgb(row);
                CodexRender2D.roundedRect(g, px, y + 10, pw, 28, 8, c(CodexRender2D.fade(CHROME, fade)));
                CodexRender2D.roundedOutline(g, px, y + 10, pw, 28, 8, 1, c(CodexRender2D.fade(TAB_BORDER, fade)));
                CodexRender2D.roundedRect(g, px + 6, y + 15, 18, 18, 5, c(CodexRender2D.fade(argb, fade)));
                CodexFont.SMALL.drawMiddle(g, CodexBridge.getColorHex(row), px + 30, y + 24,
                        c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
                hit(px, y + 10, pw, 28, () -> CodexBridge.cycleColorPreset(row), null);
            }
        }
    }

    private void drawBindRow(GuiGraphicsExtractor g, ClientModule module, float x, float y, float w, float fade) {
        CodexFont.ICON_S.icon(g, CodexIcons.KEYBOARD, x + 8, y + 24, c(CodexRender2D.fade(ICON, fade)));
        CodexFont.BODY.drawMiddle(g, "按键绑定", x + 26, y + 24, c(CodexRender2D.fade(TEXT_SIDEBAR, fade)));
        boolean listening = bindingModule == module;
        String text = listening ? "按下任意键 · Esc 清除" : CodexBridge.bindName(module);
        float pw = CodexFont.SMALL.width(text) + 24, px = x + w - pw;
        float pulse = listening ? 0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() / 160.0) : 0;
        float t = anim("bind", module, listening || hover(px, y + 10, pw, 28) ? 1 : 0, 18);
        CodexRender2D.roundedRect(g, px, y + 10, pw, 28, 8, c(CodexRender2D.fade(CodexRender2D.mix(CHROME, TAB, t), fade)));
        CodexRender2D.roundedOutline(g, px, y + 10, pw, 28, 8, 1,
                c(CodexRender2D.fade(CodexRender2D.mix(TAB_BORDER, SEND, pulse), fade)));
        CodexFont.SMALL.drawCentered(g, text, px + pw / 2, y + 24, c(CodexRender2D.fade(listening ? TEXT : TEXT_SIDEBAR, fade)));
        hit(px, y + 10, pw, 28, () -> {
            bindingRow = null;
            bindingModule = listening ? null : module;
        }, () -> {
            CodexBridge.setBindKey(module, 0);
            bindingModule = null;
        });
    }

    // ---- composer -----------------------------------------------------------------------------

    private void drawComposer(GuiGraphicsExtractor g, float x, float y, float w, float h) {
        float barX = x + 17, barW = w - 34;
        CodexRender2D.roundedRect(g, barX, 920, barW, 64, 12, c(CHIP_BAR));
        CodexFont.ICON_S.icon(g, CodexIcons.FOLDER, x + 43, 944, c(0xFFE0E0DC));
        CodexFont.BODY.drawMiddle(g, LiquidBounce.CLIENT_NAME, x + 60, 944, c(TEXT));
        float chip2 = x + 60 + CodexFont.BODY.width(LiquidBounce.CLIENT_NAME) + 32;
        CodexFont.ICON_S.icon(g, CodexIcons.LAPTOP, chip2, 944, c(0xFFE0E0DC));
        CodexFont.SEMIBOLD.drawMiddle(g, "Minecraft 26.3", chip2 + 18, 944, c(TEXT));
        iconButton(g, CodexIcons.SETTINGS, x + w - 39, 944, 26, ICON, () -> accountOpen = !accountOpen);

        float typing = anim("typing", System.currentTimeMillis() - typedAt < 600 ? 1 : 0, 10);
        CodexRender2D.shadow(g, x, y, w, h, 20, 32, 12, c(0x60000000));
        CodexRender2D.roundedRect(g, x, y, w, h, 20, c(COMPOSER));
        CodexRender2D.roundedOutline(g, x, y, w, h, 20, 1, c(CodexRender2D.mix(COMPOSER_BORDER, COMPOSER_FOCUS, typing)));

        float textX = x + 16, textY = 998;
        float placeholder = anim("placeholder", input.isEmpty() && preedit.isEmpty() ? 1 : 0, 20);
        if (placeholder > 0.01f) {
            String hint = renamePending != null ? "输入新的对话标题…" : "搜索模块、输入指令或发送消息…";
            CodexFont.SEMIBOLD.drawMiddle(g, hint, textX + (1 - placeholder) * 6, textY,
                    c(CodexRender2D.fade(PLACEHOLDER, placeholder)));
        }
        String shown = fitLine(input, preedit, w - 40, CodexFont.BODY);
        CodexFont.BODY.drawMiddle(g, shown, textX, textY, c(TEXT));
        float afterInput = textX + CodexFont.BODY.width(shown);
        if (!preedit.isEmpty()) {
            CodexFont.BODY.drawMiddle(g, preedit, afterInput + 2, textY, c(0xBFF8F8F2));
            CodexRender2D.rect(g, afterInput + 2, textY + 10, CodexFont.BODY.width(preedit), 1, c(0x66F8F8F2));
        }
        if (bindingModule == null && bindingRow == null && editingTextRow == null) {
            float caretX = afterInput + (preedit.isEmpty() ? 1 : CodexFont.BODY.width(preedit) + 4);
            double phase = (System.currentTimeMillis() - Math.max(openedAt, typedAt)) / 1060.0 * Math.PI * 2;
            float blink = System.currentTimeMillis() - typedAt < 500 ? 1 : (float) (0.5 + 0.5 * Math.cos(phase));
            CodexRender2D.rect(g, caretX, textY - 9, 1.5f, 19, c(CodexRender2D.fade(TEXT, blink)));
        }
        float guiScale = minecraft.getWindow().getGuiScale();
        minecraft.textInputManager().setTextInputArea(
                Math.round((originX + textX * s) / guiScale), Math.round((originY + (textY - 14) * s) / guiScale),
                Math.round(w * s / guiScale), Math.round(28 * s / guiScale));

        float rowY = 1062;
        iconButton(g, CodexIcons.PLUS, x + 28, rowY, 30, TEXT_SIDEBAR, () -> {
            input = CodexBridge.commandPrefix();
            typedAt = System.currentTimeMillis();
            updateCompletions();
        });
        CodexFont.ICON_S.icon(g, CodexIcons.CIRCLE_ALERT, x + 69, rowY + 1, c(ORANGE));
        CodexFont.SEMIBOLD.drawMiddle(g, "已启用 " + enabledCount() + " 个模块", x + 85, rowY, c(ORANGE));

        drawEffortTrigger(g, x + w - 94, rowY, CodexFont.SEMIBOLD, CodexFont.ICON_S, 10, 32, 8, TEXT, ICON, ITEM_ACTIVE);
        effortAnchorRight = x + w;
        effortAnchorBottom = rowY - 22;
        CodexFont.ICON_M.icon(g, CodexIcons.MIC, x + w - 72, rowY, c(TEXT_SIDEBAR));

        float sendX = x + w - 28, sendY = rowY;
        float hov = anim("send", hover(sendX - 18, sendY - 18, 36, 36) ? 1 : 0, 20);
        CodexRender2D.circle(g, sendX, sendY, 17.5f + hov, c(SEND));
        float arrow = anim("sendArrow", input.isBlank() ? 0 : 1, 16);
        CodexFont.ICON_M.icon(g, CodexIcons.AUDIO_LINES, sendX, sendY - arrow * 6, c(CodexRender2D.fade(SEND_GLYPH, 1 - arrow)));
        CodexFont.ICON_M.icon(g, CodexIcons.ARROW_UP, sendX, sendY + (1 - arrow) * 6, c(CodexRender2D.fade(SEND_GLYPH, arrow)));
        hit(sendX - 18, sendY - 18, 36, 36, this::submit, null);
        drawCompletions(g, barX, 912, barW);
    }

    private void drawCompletions(GuiGraphicsExtractor g, float x, float bottom, float w) {
        float shown = anim("completions", completions.isEmpty() ? 0 : 1, 18);
        if (shown < 0.01f || completions.isEmpty()) return;
        int count = Math.min(6, completions.size());
        float rowH = 34, h = count * rowH + 12, y = bottom - h + (1 - shown) * 10;
        g.nextStratum();
        CodexRender2D.shadow(g, x, y, w, h, 12, 30, 12, c(CodexRender2D.fade(0x90000000, shown)));
        CodexRender2D.roundedRect(g, x, y, w, h, 12, c(CodexRender2D.fade(POPUP, shown)));
        CodexRender2D.roundedOutline(g, x, y, w, h, 12, 1, c(CodexRender2D.fade(POPUP_BORDER, shown)));
        int first = Math.max(0, Math.min(completionIndex - count + 1, completions.size() - count));
        float highlight = anim("completionY", y + 6 + (completionIndex - first) * rowH, 24);
        CodexRender2D.roundedRect(g, x + 6, highlight, w - 12, rowH, 8, c(CodexRender2D.fade(ITEM_ACTIVE, shown)));
        for (int i = 0; i < count; i++) {
            int index = first + i;
            float ry = y + 6 + i * rowH;
            CodexFont.ICON_S.icon(g, CodexIcons.TERMINAL, x + 26, ry + rowH / 2, c(CodexRender2D.fade(ICON, shown)));
            CodexFont.BODY.drawMiddle(g, completions.get(index), x + 44, ry + rowH / 2,
                    c(CodexRender2D.fade(index == completionIndex ? TEXT : TEXT_SIDEBAR, shown)));
            final int target = index;
            hit(x + 6, ry, w - 12, rowH, () -> {
                completionIndex = target;
                applyCompletion();
            }, null);
        }
    }

    // ---- toast --------------------------------------------------------------------------------

    private void drawToast(GuiGraphicsExtractor g, float cx) {
        long age = System.currentTimeMillis() - toastAt;
        if (toast.isEmpty() || age > 2800) return;
        float in = ease(Math.min(1, age / 220f));
        float out = age > 2400 ? 1 - (age - 2400) / 400f : 1;
        float t = in * out;
        float w = CodexFont.BODY.width(toast) + 56, h = 38;
        float y = 136 - (1 - in) * 12;
        g.nextStratum();
        CodexRender2D.shadow(g, cx - w / 2, y, w, h, 19, 24, 8, c(CodexRender2D.fade(0x80000000, t)));
        CodexRender2D.roundedRect(g, cx - w / 2, y, w, h, 19, c(CodexRender2D.fade(POPUP, t)));
        CodexRender2D.roundedOutline(g, cx - w / 2, y, w, h, 19, 1, c(CodexRender2D.fade(POPUP_BORDER, t)));
        CodexFont.ICON_S.icon(g, toastError ? CodexIcons.CIRCLE_ALERT : CodexIcons.CIRCLE_CHECK, cx - w / 2 + 22, y + h / 2,
                c(CodexRender2D.fade(toastError ? 0xFFE5544B : 0xFF4ADE80, t)));
        CodexFont.BODY.drawMiddle(g, toast, cx - w / 2 + 38, y + h / 2, c(CodexRender2D.fade(TEXT, t)));
    }

    // ---- account/client popup -----------------------------------------------------------------

    private void drawAccountPopup(GuiGraphicsExtractor g) {
        float shown = anim("account", accountOpen ? 1 : 0, 20);
        if (shown < 0.01f) return;
        g.nextStratum();
        float x = accountPanelX, y = accountPanelY + (1 - shown) * 12, w = ACCOUNT_PANEL_W, h = ACCOUNT_PANEL_H;
        CodexRender2D.shadow(g, x, y, w, h, 16, 42, 16, c(CodexRender2D.fade(0x90000000, shown)));
        CodexRender2D.roundedRect(g, x, y, w, h, 16, c(CodexRender2D.fade(POPUP, shown)));
        CodexRender2D.roundedOutline(g, x, y, w, h, 16, 1, c(CodexRender2D.fade(POPUP_BORDER, shown)));
        hit(x, y, w, h, () -> {
        }, null);

        CodexFont.TITLE.drawMiddle(g, LiquidBounce.CLIENT_NAME + " · Codex", x + 28, y + 42, c(CodexRender2D.fade(TEXT, shown)));
        iconButton(g, CodexIcons.X, x + w - 42, y + 42, 32, ICON, () -> accountOpen = false);
        CodexRender2D.rect(g, x + 28, y + 74, w - 56, 1, c(CodexRender2D.fade(SIDEBAR_DIVIDER, shown)));

        // Profile row.
        String user = minecraft.getUser().getName();
        String initials = user.length() >= 2 ? user.substring(0, 2).toUpperCase(Locale.ROOT) : "LB";
        CodexRender2D.circle(g, x + 52, y + 118, 22, c(CodexRender2D.fade(AVATAR, shown)));
        CodexFont.SEMIBOLD.drawCentered(g, initials, x + 52, y + 118, c(CodexRender2D.fade(0xFFE8DDF0, shown)));
        CodexFont.SEMIBOLD.drawMiddle(g, user, x + 88, y + 108, c(CodexRender2D.fade(TEXT, shown)));
        CodexFont.SMALL.drawMiddle(g, "版本 " + LiquidBounce.INSTANCE.getClientVersion() + " · 本地模式",
                x + 88, y + 132, c(CodexRender2D.fade(TEXT_MUTED, shown)));

        // Status card.
        float cardY = y + 168, cardH = 190;
        CodexRender2D.roundedRect(g, x + 28, cardY, w - 56, cardH, 12, c(CodexRender2D.fade(CARD, shown)));
        CodexRender2D.roundedOutline(g, x + 28, cardY, w - 56, cardH, 12, 1, c(CodexRender2D.fade(CARD_BORDER, shown)));
        int totalMods = CodexBridge.modules().size();
        long onMods = enabledCount();
        CodexFont.SMALL.drawMiddle(g, "客户端状态", x + 48, cardY + 28, c(CodexRender2D.fade(TEXT_SECTION, shown)));
        CodexFont.SEMIBOLD.drawMiddle(g, "已加载模块：" + totalMods + "  ·  已启用：" + onMods,
                x + 48, cardY + 62, c(CodexRender2D.fade(TEXT, shown)));
        CodexFont.SEMIBOLD.drawMiddle(g, "当前模型：" + CodexChatState.modelDisplay() + "  ·  推理强度："
                + CodexChatState.effortLabel(CodexChatState.effort()),
                x + 48, cardY + 96, c(CodexRender2D.fade(TEXT_SIDEBAR, shown)));
        CodexFont.SMALL.drawMiddle(g, "指令前缀：" + CodexBridge.commandPrefix() + "  ·  可在底部输入框直接运行客户端指令",
                x + 48, cardY + 132, c(CodexRender2D.fade(TEXT_MUTED, shown)));
        CodexFont.SMALL.drawMiddle(g, "风格来源：BanCN-Re/CodexClickgui (1:1 原生移植)",
                x + 48, cardY + 160, c(CodexRender2D.fade(TEXT_MUTED, shown)));

        // Action buttons.
        float btnY = y + h - 74, btnH = 46;
        popupButton(g, x + 28, btnY, 150, btnH, "保存配置", true, shown, () -> {
            CodexBridge.saveModules();
            showToast("配置已保存");
        });
        popupButton(g, x + 192, btnY, 150, btnH, "重载配置", false, shown, () -> {
            CodexBridge.reloadModules();
            showToast("已重新加载配置");
        });
        popupButton(g, x + 356, btnY, 150, btnH, "清空对话", false, shown, () -> {
            CodexChatState.clear();
            showToast("对话已清空");
        });
        popupButton(g, x + w - 158, btnY, 130, btnH, "切换风格", false, shown, () -> {
            accountOpen = false;
            CodexBridge.openStyleSelector();
        });
    }

    private void popupButton(GuiGraphicsExtractor g, float x, float y, float w, float h, String label,
                             boolean primary, float fade, Runnable action) {
        boolean hov = hover(x, y, w, h);
        int bg = primary ? (hov ? 0xFFFFFFFF : SEND) : (hov ? TAB : CARD);
        int fg = primary ? SEND_GLYPH : TEXT_SIDEBAR;
        CodexRender2D.roundedRect(g, x, y, w, h, 10, c(CodexRender2D.fade(bg, fade)));
        if (!primary) {
            CodexRender2D.roundedOutline(g, x, y, w, h, 10, 1, c(CodexRender2D.fade(CARD_BORDER_HOVER, fade)));
        }
        CodexFont.SEMIBOLD.drawCentered(g, label, x + w / 2, y + h / 2, c(CodexRender2D.fade(fg, fade)));
        hit(x, y, w, h, action, null);
    }

    // ---- effort slider + Ultra effects --------------------------------------------------------

    private EffortStyle effortStyle() {
        return new EffortStyle(1.2f, CodexFont.SEMIBOLD, CodexFont.SMALL, CodexFont.SMALL,
                CodexFont.ICON_S, CodexFont.ICON_S,
                POPUP, POPUP_BORDER, TEXT, 0xFFB4B5BA, ICON, ITEM_ACTIVE, 0xFF454752, 0xFFF2F2F4);
    }

    private void drawEffortTrigger(GuiGraphicsExtractor g, float right, float cy, CodexFont font, CodexFont icon,
                                   float padX, float height, float radius, int text, int muted, int hoverBg) {
        String model = CodexChatState.modelDisplay();
        String effort = " " + CodexChatState.effortLabel(CodexChatState.effort());
        boolean ultra = CodexChatState.effortIndex() == CodexChatState.EFFORTS.length - 1;
        float iconW = icon.size();
        float boltW = fastMode ? iconW + 3 : 0;
        float w = padX + boltW + font.width(model) + font.width(effort) + 5 + iconW + padX * 0.6f;
        float x = right - w, y = cy - height / 2;
        float t = anim("effortTrigger", hover(x, y, w, height) || modelOpen ? 1 : 0, 18);
        CodexRender2D.roundedRect(g, x, y, w, height, radius, c(CodexRender2D.fade(hoverBg, t)));
        float tx = x + padX;
        if (boltW > 0) {
            drawBolt(g, tx + iconW / 2, cy, iconW * 0.82f, c(text), true);
            tx += boltW;
        }
        font.drawMiddle(g, model, tx, cy, c(text));
        tx += font.width(model);
        font.drawMiddle(g, effort, tx, cy, c(ultra ? ULTRA_PURPLE : muted));
        tx += font.width(effort) + 5;
        float turn = ease(anim("effortChevron", modelOpen ? 1 : 0, 16));
        float chevronX = tx + iconW / 2;
        g.pose().pushMatrix();
        g.pose().translate(chevronX, cy);
        g.pose().rotate((float) Math.PI * turn);
        g.pose().translate(-chevronX, -cy);
        icon.icon(g, CodexIcons.CHEVRON_DOWN, chevronX, cy, c(muted));
        g.pose().popMatrix();
        effortTriggerX = x;
        effortTriggerY = y;
        effortTriggerW = w;
        effortTriggerH = height;
        hit(x, y, w, height, () -> {
            if (modelOpen) closeEffortPopup();
            else {
                modelOpen = true;
                effortModels = false;
            }
        }, null);
    }

    private void drawBolt(GuiGraphicsExtractor g, float cx, float cy, float size, int color, boolean filled) {
        float u = size / 24f, ox = cx - 12 * u, oy = cy - 12 * u;
        if (filled) {
            CodexRender2D.quad(g, ox + 4 * u, oy + 14 * u, ox + 13.6f * u, oy + 2.2f * u, ox + 11.6f * u, oy + 10 * u,
                    ox + 12.4f * u, oy + 14 * u, color, color, color, color);
            CodexRender2D.quad(g, ox + 11.6f * u, oy + 10 * u, ox + 20 * u, oy + 10 * u, ox + 10.4f * u, oy + 21.8f * u,
                    ox + 12.4f * u, oy + 14 * u, color, color, color, color);
        }
        float scale = size / CodexFont.ICON_S.size();
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().scale(scale, scale);
        CodexFont.ICON_S.icon(g, CodexIcons.ZAP, 0, 0, color);
        g.pose().popMatrix();
    }

    private void closeEffortPopup() {
        if (effortDragging) commitEffort();
        modelOpen = false;
    }

    private boolean insideEffortPopup(float px, float py) {
        boolean card = effortPopupW > 0 && px >= effortPopupX && px < effortPopupX + effortPopupW
                && py >= effortPopupY && py < effortPopupY + effortPopupH;
        boolean trigger = px >= effortTriggerX && px < effortTriggerX + effortTriggerW
                && py >= effortTriggerY && py < effortTriggerY + effortTriggerH;
        return card || trigger;
    }

    private void setEffortPreview(int level) {
        int max = CodexChatState.EFFORTS.length - 1;
        int before = effortPreview >= 0 ? effortPreview : CodexChatState.effortIndex();
        effortPreview = level;
        if (level == max && before != max) ultraEnteredAt = System.currentTimeMillis();
        else if (level != max) ultraEnteredAt = 0;
    }

    private void commitEffort() {
        if (effortPreview >= 0 && effortPreview != CodexChatState.effortIndex()) {
            CodexChatState.setEffort(CodexChatState.EFFORTS[effortPreview]);
        }
        effortPreview = -1;
        effortDragging = false;
    }

    private int nearestEffort() {
        float travel = Math.max(1, effortRailW - 30 * effortK);
        float f = Math.max(0, Math.min(1, (mouseX - effortRailX - 15 * effortK) / travel));
        return Math.round(f * (CodexChatState.EFFORTS.length - 1));
    }

    private void drawEffortPopup(GuiGraphicsExtractor g, EffortStyle st) {
        float shown = anim("effortPopup", modelOpen ? 1 : 0, 20);
        if (shown < 0.01f) {
            effortPopupW = 0;
            ultraEnteredAt = 0;
            return;
        }
        float k = st.k();
        effortK = k;
        if (effortDragging) setEffortPreview(nearestEffort());
        int index = effortPreview >= 0 ? effortPreview : CodexChatState.effortIndex();
        boolean ultra = index == CodexChatState.EFFORTS.length - 1;

        float models = ease(anim("effortModels", effortModels ? 1 : 0, 16));
        float mainH = 104 * k, modelsH = (5 + 24 + Math.max(1, CodexChatState.models().size()) * 30 + 5) * k;
        float h = mainH + (modelsH - mainH) * models, w = 272 * k;
        float x = Math.round(Math.max(8, Math.min(W - 8 - w, effortAnchorRight - w)));
        float bottom = effortAnchorBottom + (1 - shown) * 5 * k, y = bottom - h;
        effortPopupX = x;
        effortPopupY = effortAnchorBottom - h;
        effortPopupW = w;
        effortPopupH = h;

        g.nextStratum();
        CodexRender2D.shadow(g, x, y, w, h, 14 * k, 34 * k, 10 * k, c(CodexRender2D.fade(0x8C000000, shown)));
        CodexRender2D.roundedRect(g, x, y, w, h, 14 * k, c(CodexRender2D.fade(st.background(), shown)));
        CodexRender2D.roundedOutline(g, x, y, w, h, 14 * k, 1, c(CodexRender2D.fade(st.border(), shown)));
        hit(x, y, w, h, () -> {
        }, null);
        effortTooltip = null;
        if (pushClip(g, x, y, w, h)) {
            if (models < 0.99f) {
                drawEffortMain(g, x, bottom - mainH + models * 5 * k, w, st, shown * (1 - models), index, ultra,
                        modelOpen && !effortModels);
            }
            if (models > 0.01f) {
                drawEffortModels(g, x, bottom - modelsH + (1 - models) * 5 * k, w, st, shown * models,
                        modelOpen && effortModels);
            }
            popClip(g);
        }
        if (models < 0.5f) drawUltraBurst(g, k, shown);
        if (effortTooltip != null) effortTooltip.run();
    }

    private void drawEffortMain(GuiGraphicsExtractor g, float x, float y, float w, EffortStyle st, float fade,
                                int index, boolean ultra, boolean live) {
        float k = st.k();
        long now = System.currentTimeMillis();
        boolean message = ultraEnteredAt > 0 && now - ultraEnteredAt < 1800;
        float messageT = anim("effortMessage", message ? 1 : 0, 14);
        float toolFade = fade * (1 - messageT);

        float ts = 28 * k, fx = x + 7 * k, fy = y + 7 * k;
        boolean fastHover = live && !message && hover(fx, fy, ts, ts);
        float fh = anim("effortFastHover", fastHover ? 1 : 0, 20);
        CodexRender2D.roundedRect(g, fx, fy, ts, ts, 8 * k, c(CodexRender2D.fade(st.hoverBg(), fh * toolFade)));
        int fastColor = fastMode ? (ultra ? ULTRA_BOLT : EFFORT_BLUE) : st.muted();
        drawBolt(g, fx + ts / 2, fy + ts / 2, 16 * k, c(CodexRender2D.fade(fastColor, toolFade)), fastMode);
        if (live && !message) {
            hit(fx, fy, ts, ts, () -> fastMode = !fastMode, null);
            if (fastHover) {
                effortTooltip = () -> drawEffortTooltip(g, st, fx + ts / 2, fy - 4 * k, false,
                        "1.5倍速", "用量更多(无实际作用)");
            }
        }

        float rx = x + w - 7 * k - ts;
        boolean resetHover = live && !message && hover(rx, fy, ts, ts);
        float rh = anim("effortResetHover", resetHover ? 1 : 0, 20);
        CodexRender2D.roundedRect(g, rx, fy, ts, ts, 8 * k, c(CodexRender2D.fade(st.hoverBg(), rh * toolFade)));
        st.icon().icon(g, CodexIcons.ROTATE_CCW, rx + ts / 2, fy + ts / 2, c(CodexRender2D.fade(st.muted(), toolFade)));
        if (live && !message) {
            hit(rx, fy, ts, ts, () -> {
                effortPreview = -1;
                ultraEnteredAt = 0;
                CodexChatState.setEffort(CodexChatState.DEFAULT_EFFORT);
            }, null);
            if (resetHover) {
                effortTooltip = () -> drawEffortTooltip(g, st, rx + ts + 15 * k, fy - 4 * k, true, "重置为默认", null);
            }
        }

        float lx = x + 43 * k, lw = w - 86 * k, ly = y + 8 * k, lh = 42 * k;
        boolean linkHover = live && !message && hover(lx, ly, lw, lh);
        float linkT = anim("effortLinkHover", linkHover ? 1 : 0, 20);
        CodexRender2D.roundedRect(g, lx, ly, lw, lh, 5 * k, c(CodexRender2D.fade(st.hoverBg(), linkT * toolFade)));
        String label = CodexChatState.effortLabel(CodexChatState.EFFORTS[index]);
        float chevron = st.smallIcon().size();
        float headingW = st.heading().width(label) + 3 * k + chevron;
        float headingX = x + w / 2 - headingW / 2, headingY = ly + 12 * k;
        st.heading().drawMiddle(g, label, headingX, headingY,
                c(CodexRender2D.fade(ultra ? ULTRA_PURPLE : EFFORT_BLUE_TEXT, toolFade)));
        st.smallIcon().icon(g, CodexIcons.CHEVRON_RIGHT, headingX + headingW - chevron / 2, headingY + k,
                c(CodexRender2D.fade(st.muted(), toolFade)));
        String model = st.caption().ellipsize(CodexChatState.modelDisplay(), lw - 8 * k);
        st.caption().drawCentered(g, model, x + w / 2, ly + 31 * k, c(CodexRender2D.fade(st.secondary(), toolFade)));
        if (live && !message) hit(lx, ly, lw, lh, () -> effortModels = true, null);

        if (messageT > 0.01f) drawUltraWarning(g, st, x + w / 2, y + 29 * k, fade * messageT, now);

        float railX = x + 12 * k, railY = y + 65 * k, railW = w - 24 * k, railH = 26 * k, radius = 13 * k;
        effortRailX = railX;
        effortRailY = railY;
        effortRailW = railW;
        int levels = CodexChatState.EFFORTS.length;
        float travel = railW - 30 * k;
        float pos = anim("effortPos", index / (float) (levels - 1), 20);
        float fillW = travel * pos + 15 * k;
        CodexRender2D.roundedRect(g, railX, railY, railW, railH, radius, c(CodexRender2D.fade(st.rail(), fade)));

        float ultraT = anim("effortUltra", ultra ? 1 : 0, ultra ? 2.2f : 3.2f);
        float slide = ease(anim("effortUltraSlide", ultra ? 1 : 0, 2.6f));
        double clock = (now - openedAt) / 1000.0;
        float glowW = fillW + 48 * k, glowX = railX - 24 * k + glowW * 0.42f * (1 - slide);
        double swing = (clock % 9.0) / 4.5;
        swing = swing > 1 ? 2 - swing : swing;
        swing = swing * swing * (3 - 2 * swing);
        float shineW = fillW + 80 * k, shineX = railX - 40 * k + shineW * (float) (-0.45 + 0.9 * swing);
        CodexRender2D.gradientBar(g, railX, railY, fillW, railH, radius, 0, px -> {
            int color = EFFORT_BLUE;
            if (ultraT > 0.001f) {
                float u = (px - glowX) / glowW;
                if (u >= 0 && u <= 1) {
                    float mask = u < 0.22f ? u / 0.22f : u > 0.78f ? (1 - u) / 0.22f : 1;
                    color = CodexRender2D.mix(color, ultraGradient(u), 0.9f * ultraT * mask);
                }
                float v = (px - shineX) / shineW;
                color = CodexRender2D.mix(color, 0xFFFFFFFF, ultraT * shimmer(v));
            }
            return c(CodexRender2D.fade(color, fade));
        });
        drawSparks(g, railX, railY, fillW, railH, k, fade, ultra, clock);

        int hovered = live && (effortDragging || hover(railX, railY - 4 * k, railW, railH + 8 * k)) ? nearestEffort() : -1;
        float dots = anim("effortDots", ultra ? 0 : 1, ultra ? 30 : 9);
        for (int i = 0; i < levels; i++) {
            float covered = anim("effortCovered" + i, fastMode && i < index ? 0 : 1, 14);
            float dotAlpha = dots * covered * fade;
            if (dotAlpha < 0.01f) continue;
            float grow = anim("effortDot" + i, hovered == i ? 1.75f : 1, 22);
            float cx = railX + 15 * k + travel * i / (levels - 1);
            int color = i <= index ? 0x65FFFFFF : st.muted();
            CodexRender2D.circle(g, cx, railY + 13 * k, 2 * k * grow, c(CodexRender2D.fade(color, dotAlpha)));
        }

        float knobX = railX + travel * pos, knobY = railY - 2 * k, size = 30 * k;
        boolean knobHover = live && (effortDragging || hover(knobX, knobY, size, size));
        float scale = anim("effortKnob", knobHover ? 1.08f : 1, 22);
        float r = size / 2 * scale, cx = knobX + size / 2, cy = knobY + size / 2;
        CodexRender2D.shadow(g, cx - r, cy - r, r * 2, r * 2, r, 10 * k, 2 * k, c(CodexRender2D.fade(0x70000000, fade)));
        CodexRender2D.circle(g, cx, cy, r, c(CodexRender2D.fade(st.knob(), fade)));
        CodexRender2D.circleOutline(g, cx, cy, r, 0.5f * k, c(CodexRender2D.fade(0x26000000, fade)));
        if (live) {
            hit(railX, knobY, railW, size, () -> {
                effortDragging = true;
                setEffortPreview(nearestEffort());
            }, null);
        }
    }

    private static int ultraGradient(float u) {
        for (int i = 1; i < ULTRA_AT.length; i++) {
            if (u <= ULTRA_AT[i]) {
                return CodexRender2D.mix(ULTRA_STOPS[i - 1], ULTRA_STOPS[i],
                        (u - ULTRA_AT[i - 1]) / (ULTRA_AT[i] - ULTRA_AT[i - 1]));
            }
        }
        return ULTRA_STOPS[ULTRA_STOPS.length - 1];
    }

    private static float shimmer(float v) {
        float[] at = {0.18f, 0.35f, 0.48f, 0.66f, 0.84f};
        float[] alphaVals = {0, 0.03f, 0.19f, 0.024f, 0};
        if (v <= at[0] || v >= at[4]) return 0;
        for (int i = 1; i < at.length; i++) {
            if (v <= at[i]) {
                return alphaVals[i - 1] + (alphaVals[i] - alphaVals[i - 1]) * (v - at[i - 1]) / (at[i] - at[i - 1]);
            }
        }
        return 0;
    }

    private void drawSparks(GuiGraphicsExtractor g, float railX, float railY, float fillW, float railH, float k,
                            float fade, boolean ultra, double clock) {
        long now = System.currentTimeMillis();
        float target = ultra && fastMode ? 1 : 0;
        if (target != sparkTarget) {
            sparkFrom = sparkSpeed;
            sparkTarget = target;
            sparkChangedAt = now;
        }
        float p = Math.min(1, Math.max(0, (now - sparkChangedAt) / (target > 0 ? 600f : 750f)));
        sparkSpeed = sparkFrom + (sparkTarget - sparkFrom) * p * p * (3 - 2 * p);
        if (ultra) sparkTravel += dt * sparkSpeed;
        float shown = anim("effortSparks", ultra || fastMode ? 1 : 0, 10) * fade;
        if (shown < 0.01f) return;
        float speed = ultra ? sparkSpeed : 0;
        float width = effortRailW / k;
        if (pushClip(g, railX, railY, fillW, railH)) {
            for (int i = 0; i < SPARK_SEEDS.length; i++) {
                double phase = i * 2.39;
                double offset = ultra ? sparkTravel * (145 + i % 6 * 17) : 0;
                double sx = SPARK_SEEDS[i][0] / 346.0 * width - offset + Math.sin(clock * 9 + phase) * 0.7 * (1 - speed);
                sx = (sx % width + width) % width;
                double sy = (SPARK_SEEDS[i][1] + Math.cos(clock * 10 + phase) * 0.55 * (1 - speed)
                        + Math.sin(clock * 1.3 + phase) * 0.8 * speed) * 26 / 36;
                double idle = 0.55 + 0.3 * (0.5 + 0.5 * Math.sin(clock * 1.1 + phase));
                double moving = 0.3 + 0.45 * (0.5 + 0.5 * Math.sin(clock * 2.4 + phase));
                float radius = (i % 7 == 0 ? 2.1f : i % 4 == 0 ? 1.55f : 1.1f) * 26 / 36f;
                float spAlpha = (float) (idle + (moving - idle) * speed) * shown;
                CodexRender2D.circle(g, railX + (float) sx * k, railY + (float) sy * k, radius * k,
                        c(CodexRender2D.withAlpha(0xFFFFFF, Math.round(255 * spAlpha))));
            }
            popClip(g);
        }
    }

    private void drawUltraBurst(GuiGraphicsExtractor g, float k, float fade) {
        if (ultraEnteredAt == 0) return;
        float age = (System.currentTimeMillis() - ultraEnteredAt - 220) / 1000f;
        if (age < 0 || age >= 0.52f) return;
        float unit = 52f / 144f * k;
        float cx = effortRailX + effortRailW - 15 * k, cy = effortRailY + 13 * k;
        int color = CodexRender2D.withAlpha(ULTRA_SPARK, Math.round(255 * 0.7f * (1 - age / 0.52f) * fade));
        for (int i = 0; i < 22; i++) {
            double angle = i * 2.399 + 0.18;
            float px = cx + (float) (Math.cos(angle) * (43 + (48 + i % 5 * 12) * age * 2)) * unit;
            float py = cy + (float) (Math.sin(angle) * (43 + (48 + i % 4 * 10) * age * 2)) * unit;
            float radius = (i % 6 == 0 ? 2.3f : 1.35f) * 2 * (1 - age) * unit;
            CodexRender2D.circle(g, px, py, radius, c(color));
        }
    }

    private void drawUltraWarning(GuiGraphicsExtractor g, EffortStyle st, float cx, float cy, float fade, long now) {
        CodexFont font = st.heading();
        float total = font.width(ULTRA_WARNING);
        float p = Math.max(0, Math.min(1, (now - ultraEnteredAt - 200) / 1100f));
        float band = (-0.5f + 2 * p) * total, half = 0.24f * total;
        float left = cx - total / 2, x = left;
        for (int i = 0; i < ULTRA_WARNING.length(); i++) {
            String ch = String.valueOf(ULTRA_WARNING.charAt(i));
            float cw = font.width(ch);
            float d = Math.abs(x + cw / 2 - left - band) / half;
            int color = CodexRender2D.mix(ULTRA_PURPLE, 0xFFF0E2FF, Math.max(0, 1 - d));
            font.drawMiddle(g, ch, x, cy, c(CodexRender2D.fade(color, fade)));
            x += cw;
        }
    }

    private void drawEffortTooltip(GuiGraphicsExtractor g, EffortStyle st, float anchorX, float bottom,
                                   boolean alignRight, String first, String second) {
        float k = st.k();
        CodexFont font = st.caption();
        float lineH = 18 * k;
        float w = Math.max(font.width(first), second == null ? 0 : font.width(second)) + 18 * k;
        float h = (second == null ? 1 : 2) * lineH + 12 * k;
        float x = alignRight ? anchorX - w : anchorX - w / 2, y = bottom - h;
        CodexRender2D.shadow(g, x, y, w, h, 8 * k, 18 * k, 4 * k, c(0x80000000));
        CodexRender2D.roundedRect(g, x, y, w, h, 8 * k, c(st.background()));
        CodexRender2D.roundedOutline(g, x, y, w, h, 8 * k, 1, c(st.border()));
        font.drawCentered(g, first, x + w / 2, y + 6 * k + lineH / 2, c(st.text()));
        if (second != null) font.drawCentered(g, second, x + w / 2, y + 6 * k + lineH * 1.5f, c(st.secondary()));
    }

    private void drawEffortModels(GuiGraphicsExtractor g, float x, float y, float w, EffortStyle st, float fade,
                                  boolean live) {
        float k = st.k(), pad = 5 * k;
        float titleY = y + pad + 12 * k;
        st.caption().drawMiddle(g, "选择模型", x + pad + 8 * k, titleY, c(CodexRender2D.fade(st.muted(), fade)));
        float bs = 22 * k, bx = x + w - pad - 2 * k - bs, by = titleY - bs / 2;
        boolean backHover = live && hover(bx, by, bs, bs);
        float bh = anim("effortBack", backHover ? 1 : 0, 20);
        CodexRender2D.roundedRect(g, bx, by, bs, bs, 5 * k, c(CodexRender2D.fade(st.hoverBg(), bh * fade)));
        st.smallIcon().icon(g, CodexIcons.CHEVRON_LEFT, bx + bs / 2, by + bs / 2, c(CodexRender2D.fade(st.muted(), fade)));
        if (live) hit(bx, by, bs, bs, () -> effortModels = false, null);

        float rowY = y + pad + 24 * k, rowH = 30 * k;
        for (CodexChatState.Model candidate : CodexChatState.models()) {
            boolean active = candidate.slug().equals(CodexChatState.model());
            boolean hovered = live && hover(x + pad, rowY, w - pad * 2, rowH);
            float t = anim("effortRow" + candidate.slug(), hovered ? 1 : 0, 20);
            CodexRender2D.roundedRect(g, x + pad, rowY, w - pad * 2, rowH, 8 * k, c(CodexRender2D.fade(st.hoverBg(), t * fade)));
            st.option().drawMiddle(g, st.option().ellipsize(candidate.displayName(), w - pad * 2 - 40 * k),
                    x + pad + 8 * k, rowY + rowH / 2, c(CodexRender2D.fade(st.text(), fade)));
            if (active) {
                st.icon().icon(g, CodexIcons.CHECK, x + w - pad - 8 * k - st.icon().size() / 2, rowY + rowH / 2,
                        c(CodexRender2D.fade(st.text(), fade)));
            }
            if (live) {
                hit(x + pad, rowY, w - pad * 2, rowH, () -> {
                    CodexChatState.setModel(candidate.slug());
                    effortModels = false;
                }, null);
            }
            rowY += rowH;
        }
    }

    // ---- usage popup --------------------------------------------------------------------------

    private void drawUsagePopup(GuiGraphicsExtractor g) {
        float shown = anim("usagePopup", usageOpen ? 1 : 0, 20);
        if (shown < 0.01f) return;
        g.nextStratum();
        float x = usagePopupX, y = usagePopupY + (1 - shown) * 10, w = USAGE_POPUP_W, h = USAGE_POPUP_H;
        CodexRender2D.shadow(g, x, y, w, h, 14, 34, 12, c(CodexRender2D.fade(0x90000000, shown)));
        CodexRender2D.roundedRect(g, x, y, w, h, 14, c(CodexRender2D.fade(POPUP, shown)));
        CodexRender2D.roundedOutline(g, x, y, w, h, 14, 1, c(CodexRender2D.fade(POPUP_BORDER, shown)));
        hit(x, y, w, h, () -> {
        }, null);

        CodexFont.SEMIBOLD.drawMiddle(g, "模块与运行概况", x + 22, y + 30, c(CodexRender2D.fade(TEXT, shown)));
        int total = CodexBridge.modules().size();
        long enabled = enabledCount();
        float pct = total == 0 ? 0 : (float) enabled / total;
        CodexFont.SMALL.drawRight(g, enabled + " / " + total, x + w - 22, y + 30, c(CodexRender2D.fade(ORANGE, shown)));
        CodexRender2D.roundedRect(g, x + 22, y + 52, w - 44, 8, 4, c(CodexRender2D.fade(TRACK, shown)));
        CodexRender2D.roundedRect(g, x + 22, y + 52, Math.max(8, (w - 44) * pct), 8, 4, c(CodexRender2D.fade(ORANGE, shown)));

        float ry = y + 84;
        for (ModuleCategory cat : CodexBridge.categories()) {
            List<ClientModule> list = CodexBridge.modulesIn(cat);
            int on = 0;
            for (ClientModule m : list) {
                if (CodexBridge.isEnabled(m)) on++;
            }
            if (ry > y + h - 22) break;
            CodexFont.SMALL.drawMiddle(g, CodexBridge.categoryDisplayName(cat), x + 22, ry,
                    c(CodexRender2D.fade(TEXT_SIDEBAR, shown)));
            CodexFont.SMALL.drawRight(g, on + " / " + list.size(), x + w - 22, ry,
                    c(CodexRender2D.fade(on > 0 ? 0xFF4ADE80 : TEXT_MUTED, shown)));
            ry += 22;
        }
    }

    // ---- menu dropdown ------------------------------------------------------------------------

    private void drawMenuDropdown(GuiGraphicsExtractor g) {
        float shown = anim("dropdown", openMenu >= 0 ? 1 : 0, 20);
        int menu = openMenu >= 0 ? openMenu : lastMenu;
        if (shown < 0.01f || menu < 0) return;
        lastMenu = menu;
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        switch (menu) {
            case 0 -> {
                labels.add("保存配置");
                actions.add(() -> {
                    CodexBridge.saveModules();
                    showToast("配置已保存");
                });
                labels.add("重新加载配置");
                actions.add(() -> {
                    CodexBridge.reloadModules();
                    showToast("已重新加载配置");
                });
                labels.add("关闭");
                actions.add(this::onClose);
            }
            case 1 -> {
                labels.add("清空输入");
                actions.add(() -> {
                    input = "";
                    updateCompletions();
                });
                labels.add("插入指令前缀 " + CodexBridge.commandPrefix());
                actions.add(() -> {
                    input = CodexBridge.commandPrefix();
                    updateCompletions();
                });
                labels.add("清空对话");
                actions.add(() -> {
                    CodexChatState.clear();
                    chatFollow = true;
                    targetScroll = 0;
                    showToast("对话已清空");
                });
            }
            case 2 -> {
                labels.add(sidebarOpen ? "隐藏侧边栏" : "显示侧边栏");
                actions.add(() -> sidebarOpen = !sidebarOpen);
                labels.add(selected != null ? "关闭设置面板" : "打开设置面板");
                actions.add(() -> {
                    if (selected != null) selected = null;
                    else {
                        List<ClientModule> list = visibleModules();
                        if (!list.isEmpty()) select(list.getFirst());
                    }
                });
            }
            default -> {
                labels.add("指令列表 (" + CodexBridge.commandPrefix() + "help)");
                actions.add(() -> runCommand(CodexBridge.commandPrefix() + "help"));
                labels.add("关于 " + LiquidBounce.CLIENT_NAME + " " + LiquidBounce.INSTANCE.getClientVersion());
                actions.add(() -> showToast(LiquidBounce.CLIENT_NAME + " · Codex ClickGUI"));
            }
        }
        float x = MENU_X[menu] - 8, y = 44 - (1 - shown) * 8, w = 220, rowH = 34, h = labels.size() * rowH + 10;
        g.nextStratum();
        CodexRender2D.shadow(g, x, y, w, h, 10, 30, 12, c(CodexRender2D.fade(0x90000000, shown)));
        CodexRender2D.roundedRect(g, x, y, w, h, 10, c(CodexRender2D.fade(POPUP, shown)));
        CodexRender2D.roundedOutline(g, x, y, w, h, 10, 1, c(CodexRender2D.fade(POPUP_BORDER, shown)));
        for (int i = 0; i < labels.size(); i++) {
            float ry = y + 5 + i * rowH;
            boolean hovered = hover(x + 5, ry, w - 10, rowH);
            float t = anim("dropRow" + menu + i, hovered ? 1 : 0, 22);
            CodexRender2D.roundedRect(g, x + 5, ry, w - 10, rowH, 7, c(CodexRender2D.fade(ITEM_ACTIVE, t * shown)));
            CodexFont.BODY.drawMiddle(g, labels.get(i), x + 18, ry + rowH / 2, c(CodexRender2D.fade(TEXT_SIDEBAR, shown)));
            final Runnable action = actions.get(i);
            if (openMenu >= 0) {
                hit(x + 5, ry, w - 10, rowH, () -> {
                    openMenu = -1;
                    action.run();
                }, null);
            }
        }
    }

    // ---- actions ------------------------------------------------------------------------------

    private void navigate(Place target) {
        mainView = MainView.MODULES;
        if (isSearching()) {
            input = "";
            updateCompletions();
        }
        if (target.equals(place)) return;
        back.push(place);
        forward.clear();
        setPlace(target);
    }

    private void goBack() {
        if (back.isEmpty()) return;
        forward.push(place);
        setPlace(back.pop());
    }

    private void goForward() {
        if (forward.isEmpty()) return;
        back.push(place);
        setPlace(forward.pop());
    }

    private void setPlace(Place target) {
        place = target;
        placeChangedAt = System.currentTimeMillis();
        targetScroll = 0;
        if (target.view() == View.RECENT) recentOpen = true;
    }

    private void select(ClientModule module) {
        if (selected != module) {
            paneScroll = 0;
            paneTargetScroll = 0;
        }
        selected = module;
        bindingModule = null;
        bindingRow = null;
        commitTextEdit();
    }

    private void toggleModule(ClientModule module) {
        boolean on = CodexBridge.toggle(module);
        RECENT.remove(module);
        RECENT.addFirst(module);
        while (RECENT.size() > 8) RECENT.removeLast();
        showToast(CodexBridge.moduleDisplayName(module) + (on ? " 已启用" : " 已关闭"));
        CodexBridge.saveModules();
    }

    private void commitTextEdit() {
        if (editingTextRow != null) {
            CodexBridge.setText(editingTextRow, editingTextBuf);
            editingTextRow = null;
            editingTextBuf = "";
        }
    }

    private void submit() {
        String text = input.trim();
        if (text.isEmpty()) return;
        if (renamePending != null) {
            CodexChatState.renameSession(renamePending, text);
            renamePending = null;
            input = "";
            showToast("已重命名对话");
            updateCompletions();
            return;
        }
        String prefix = CodexBridge.commandPrefix();
        if (text.startsWith(prefix)) {
            runCommand(text);
            input = "";
        } else {
            input = "";
            chatFollow = true;
            mainView = MainView.CHAT;
            CodexChatState.sendLocal(text);
        }
        updateCompletions();
    }

    private void runCommand(String text) {
        String prefix = CodexBridge.commandPrefix();
        String body = text.startsWith(prefix) ? text.substring(prefix.length()) : text;
        boolean ok = CodexBridge.executeCommand(body);
        if (ok) showToast("已执行 " + text);
        else showToastError("执行失败 " + text);
    }

    private void showToast(String text) {
        toastError = false;
        toast = text;
        toastAt = System.currentTimeMillis();
    }

    private void showToastError(String text) {
        toastError = true;
        toast = text;
        toastAt = System.currentTimeMillis();
    }

    private void updateCompletions() {
        String prefix = CodexBridge.commandPrefix();
        completions = input.startsWith(prefix) ? CodexBridge.suggestCommands(input) : List.of();
        completionIndex = Math.min(completionIndex, Math.max(0, completions.size() - 1));
    }

    private void applyCompletion() {
        if (completions.isEmpty()) return;
        input = completions.get(completionIndex) + " ";
        completionIndex = 0;
        updateCompletions();
    }

    private boolean isSearching() {
        return !input.isBlank() && !input.startsWith(CodexBridge.commandPrefix());
    }

    private List<ClientModule> visibleModules() {
        List<ClientModule> all = CodexBridge.modules();
        if (isSearching()) {
            String query = displayClip(input.trim().toLowerCase(Locale.ROOT), 64);
            List<ClientModule> out = new ArrayList<>();
            for (ClientModule m : all) {
                if (CodexBridge.moduleName(m).toLowerCase(Locale.ROOT).contains(query)
                        || CodexBridge.moduleDisplayName(m).toLowerCase(Locale.ROOT).contains(query)
                        || CodexBridge.moduleDescription(m).toLowerCase(Locale.ROOT).contains(query)) {
                    out.add(m);
                }
            }
            return out;
        }
        return switch (place.view()) {
            case ALL -> all;
            case RECENT -> List.copyOf(RECENT);
            case CATEGORY -> CodexBridge.modulesIn(place.category());
        };
    }

    private long enabledCount() {
        long n = 0;
        for (ClientModule m : CodexBridge.modules()) {
            if (CodexBridge.isEnabled(m)) n++;
        }
        return n;
    }

    private void dragValue(CodexBridge.SettingRow row) {
        float fraction = Math.max(0, Math.min(1, (mouseX - dragX) / Math.max(1, dragW)));
        CodexBridge.setNumber(row, row.min + (row.max - row.min) * fraction);
    }

    private static List<String> wrapRich(CodexFont font, String text, float maxWidth) {
        String clean = text.replaceAll("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]", "");
        List<String> out = new ArrayList<>();
        for (String raw : clean.split("\n", -1)) {
            if (raw.isBlank()) out.add("");
            else out.addAll(wrap(font, raw, maxWidth, Integer.MAX_VALUE));
        }
        return out;
    }

    private static List<String> wrap(CodexFont font, String text, float maxWidth, int maxLines) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            line.append(text.charAt(i));
            if (font.width(line.toString()) > maxWidth) {
                line.setLength(line.length() - 1);
                if (lines.size() == maxLines - 1) {
                    lines.add(font.ellipsize(line + text.substring(i), maxWidth));
                    return lines;
                }
                lines.add(line.toString());
                line.setLength(0);
                line.append(text.charAt(i));
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }

    // ---- input --------------------------------------------------------------------------------

    private float toDesignX(double guiX) {
        return (float) ((guiX * minecraft.getWindow().getGuiScale() + minecraft.getWindow().getGuiScale() / 2f - originX) / s);
    }

    private float toDesignY(double guiY) {
        return (float) ((guiY * minecraft.getWindow().getGuiScale() + minecraft.getWindow().getGuiScale() / 2f - originY) / s);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        float x = toDesignX(event.x()), y = toDesignY(event.y());
        boolean right = event.button() == InputConstants.MOUSE_BUTTON_RIGHT;
        if (accountOpen && (x < accountPanelX || x >= accountPanelX + ACCOUNT_PANEL_W
                || y < accountPanelY || y >= accountPanelY + ACCOUNT_PANEL_H)) {
            accountOpen = false;
        }
        if (modelOpen && !insideEffortPopup(x, y)) closeEffortPopup();
        if (usageOpen && (x < usagePopupX || x >= usagePopupX + USAGE_POPUP_W
                || y < usagePopupY || y >= usagePopupY + USAGE_POPUP_H)) {
            usageOpen = false;
        }
        commitTextEdit();
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit hit = hits.get(i);
            if (!hit.contains(x, y)) continue;
            Runnable action = right ? hit.right : hit.left;
            if (action == null) continue;
            int menuBefore = openMenu;
            action.run();
            if (openMenu == menuBefore && menuBefore >= 0 && !isMenuHit(hit)) openMenu = -1;
            return true;
        }
        openMenu = -1;
        return true;
    }

    private boolean isMenuHit(Hit hit) {
        return hit.y() < 46 && hit.x() < 420;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (effortDragging) commitEffort();
        if (draggingRow != null) {
            draggingRow = null;
            CodexBridge.saveModules();
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        float dx = toDesignX(x);
        if (selected != null && dx >= PANEL_RIGHT - PANE_W) {
            paneTargetScroll = Math.max(0, Math.min(paneMaxScroll, paneTargetScroll - (float) scrollY * 48));
            return true;
        }
        targetScroll = Math.max(0, Math.min(maxScroll, targetScroll - (float) scrollY * 48));
        chatFollow = targetScroll >= maxScroll - 4;
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (bindingModule != null || bindingRow != null || !event.isAllowedChatCharacter()) return false;
        typeInto(event.codepointAsString());
        return true;
    }

    private void typeInto(String text) {
        if (editingTextRow != null) {
            if (editingTextBuf.length() + text.length() <= 128) {
                editingTextBuf += text;
            }
            return;
        }
        if (input.length() + text.length() > MAX_INPUT) {
            showToastError("内容过长");
            return;
        }
        input += text;
        typedAt = System.currentTimeMillis();
        completionIndex = 0;
        updateCompletions();
    }

    @Override
    public boolean preeditUpdated(PreeditEvent event) {
        preedit = event == null ? "" : event.fullText();
        return true;
    }

    @Override
    protected void insertText(String text, boolean narrate) {
        if (bindingModule != null || bindingRow != null || text == null || text.isEmpty()) return;
        typeInto(text.replace("\n", "").replace("\r", ""));
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (bindingModule != null) {
            int code = key == InputConstants.KEY_ESCAPE ? 0 : key;
            CodexBridge.setBindKey(bindingModule, code);
            showToast(CodexBridge.moduleDisplayName(bindingModule) + " 绑定到 " + CodexBridge.bindName(bindingModule));
            bindingModule = null;
            return true;
        }
        if (bindingRow != null) {
            int code = key == InputConstants.KEY_ESCAPE ? 0 : key;
            CodexBridge.setBindRowKey(bindingRow, code);
            showToast(bindingRow.name + " 绑定到 " + CodexBridge.getBindText(bindingRow));
            bindingRow = null;
            return true;
        }
        boolean ctrl = event.hasControlDownWithQuirk();
        if (editingTextRow != null) {
            if (key == InputConstants.KEY_ESCAPE) {
                editingTextRow = null;
                editingTextBuf = "";
            } else if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                commitTextEdit();
            } else if (key == InputConstants.KEY_BACKSPACE && !editingTextBuf.isEmpty()) {
                editingTextBuf = editingTextBuf.substring(0, editingTextBuf.offsetByCodePoints(editingTextBuf.length(), -1));
            }
            return true;
        }
        switch (key) {
            case InputConstants.KEY_ESCAPE -> {
                if (openMenu >= 0) openMenu = -1;
                else if (modelOpen || usageOpen) {
                    closeEffortPopup();
                    usageOpen = false;
                } else if (accountOpen) accountOpen = false;
                else if (!input.isEmpty()) {
                    input = "";
                    updateCompletions();
                } else if (selected != null) selected = null;
                else onClose();
                return true;
            }
            case InputConstants.KEY_BACKSPACE -> {
                if (!input.isEmpty()) {
                    if (ctrl) {
                        String trimmed = input.stripTrailing();
                        int space = trimmed.lastIndexOf(' ');
                        input = space < 0 ? "" : trimmed.substring(0, space + 1);
                    } else {
                        input = input.substring(0, input.offsetByCodePoints(input.length(), -1));
                    }
                    typedAt = System.currentTimeMillis();
                    updateCompletions();
                }
                return true;
            }
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                submit();
                return true;
            }
            case InputConstants.KEY_TAB -> {
                applyCompletion();
                return true;
            }
            case InputConstants.KEY_UP -> {
                if (!completions.isEmpty()) completionIndex = Math.floorMod(completionIndex - 1, completions.size());
                return true;
            }
            case InputConstants.KEY_DOWN -> {
                if (!completions.isEmpty()) completionIndex = Math.floorMod(completionIndex + 1, completions.size());
                return true;
            }
            case InputConstants.KEY_V -> {
                if (ctrl) {
                    String clip = minecraft.keyboardHandler.getClipboard().replaceAll("[\\r\\n]", " ");
                    if (input.length() + clip.length() > MAX_INPUT) {
                        showToastError("内容过长");
                        return true;
                    }
                    input += clip;
                    typedAt = System.currentTimeMillis();
                    updateCompletions();
                    return true;
                }
            }
            default -> {
            }
        }
        return super.keyPressed(event);
    }

    // ---- helpers ------------------------------------------------------------------------------

    private static String displayClip(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    private static String fitLine(String text, String suffix, float maxWidth, CodexFont font) {
        float total = font.width(text) + font.width(suffix);
        if (total <= maxWidth || text.length() <= 1) return text;
        float cut = total - maxWidth;
        float acc = 0;
        int i = 0;
        while (i < text.length() - 1 && acc <= cut) {
            acc += font.width(String.valueOf(text.charAt(i)));
            i++;
        }
        return text.substring(i);
    }

    private int c(int color) {
        return CodexRender2D.fade(color, alpha);
    }

    private boolean hover(float x, float y, float w, float h) {
        if (openMenu >= 0 && !(y < 46)) {
            float mx = MENU_X[openMenu] - 8;
            if (mouseX >= mx && mouseX < mx + 220 && mouseY >= 44 && mouseY < 200) return false;
        }
        return mouseX >= Math.max(x, clipX0) && mouseY >= Math.max(y, clipY0)
                && mouseX < Math.min(x + w, clipX1) && mouseY < Math.min(y + h, clipY1);
    }

    private void hit(float x, float y, float w, float h, Runnable left, Runnable right) {
        float x0 = Math.max(x, clipX0), y0 = Math.max(y, clipY0);
        float x1 = Math.min(x + w, clipX1), y1 = Math.min(y + h, clipY1);
        if (x1 > x0 && y1 > y0) hits.add(new Hit(x0, y0, x1 - x0, y1 - y0, left, right));
    }

    private boolean pushClip(GuiGraphicsExtractor g, float x, float y, float w, float h) {
        if (w <= 0 || h <= 0) return false;
        float nx0 = Math.max(clipX0, x);
        float ny0 = Math.max(clipY0, y);
        float nx1 = Math.min(clipX1, x + w);
        float ny1 = Math.min(clipY1, y + h);
        int sx0 = (int) Math.floor(nx0);
        int sy0 = (int) Math.floor(ny0);
        int sx1 = (int) Math.ceil(nx1);
        int sy1 = (int) Math.ceil(ny1);
        if (sx1 <= sx0 || sy1 <= sy0) return false;

        // Verify the clip rectangle stays strictly positive AFTER MC 26.3's GuiGraphicsExtractor
        // transforms (sx0, sy0, sx1, sy1) by g.pose() into integer GUI pixels and intersects with screen bounds.
        org.joml.Matrix3x2f pose = g.pose();
        org.joml.Vector2f p0 = pose.transformPosition(sx0, sy0, new org.joml.Vector2f());
        org.joml.Vector2f p1 = pose.transformPosition(sx1, sy1, new org.joml.Vector2f());
        float tx0 = Math.max(0f, Math.min(p0.x, p1.x));
        float ty0 = Math.max(0f, Math.min(p0.y, p1.y));
        float tx1 = Math.min(g.guiWidth(), Math.max(p0.x, p1.x));
        float ty1 = Math.min(g.guiHeight(), Math.max(p0.y, p1.y));
        int px0 = (int) Math.floor(tx0);
        int py0 = (int) Math.floor(ty0);
        int px1 = (int) Math.ceil(tx1);
        int py1 = (int) Math.ceil(ty1);
        if (px1 - px0 < 1 || py1 - py0 < 1 || (tx1 - tx0) < 2.0f || (ty1 - ty0) < 2.0f) return false;

        clips.push(new float[]{clipX0, clipY0, clipX1, clipY1});
        clipX0 = nx0;
        clipY0 = ny0;
        clipX1 = nx1;
        clipY1 = ny1;
        g.enableScissor(sx0, sy0, sx1, sy1);
        return true;
    }

    private void popClip(GuiGraphicsExtractor g) {
        if (clips.isEmpty()) return;
        g.disableScissor();
        float[] previous = clips.pop();
        clipX0 = previous[0];
        clipY0 = previous[1];
        clipX1 = previous[2];
        clipY1 = previous[3];
    }

    private float anim(String key, float target, float speed) {
        return anim(key, null, target, speed);
    }

    private float anim(String name, Object owner, float target, float speed) {
        Object key = owner == null ? name : List.of(name, System.identityHashCode(owner));
        float[] state = animations.computeIfAbsent(key, k -> new float[]{target, -1});
        if (state[1] != frame) {
            state[1] = frame;
            float next = state[0] + (target - state[0]) * (1 - (float) Math.exp(-speed * dt));
            state[0] = Math.abs(next - target) < 0.001f ? target : next;
        }
        return state[0];
    }

    private float approach(float current, float target, float speed) {
        float next = current + (target - current) * (1 - (float) Math.exp(-speed * dt));
        return Math.abs(next - target) < 0.001f ? target : next;
    }

    private static float ease(float t) {
        float inv = 1 - Math.max(0, Math.min(1, t));
        return 1 - inv * inv * inv;
    }
}
