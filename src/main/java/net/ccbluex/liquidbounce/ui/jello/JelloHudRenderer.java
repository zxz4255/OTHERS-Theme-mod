package net.ccbluex.liquidbounce.ui.jello;

import com.mojang.blaze3d.platform.InputConstants;
import net.ccbluex.liquidbounce.features.module.ClientModule;
import net.ccbluex.liquidbounce.features.module.ModuleCategories;
import net.ccbluex.liquidbounce.features.module.ModuleManager;
import net.ccbluex.liquidbounce.features.module.modules.combat.killaura.ModuleKillAura;
import net.ccbluex.liquidbounce.features.module.modules.render.jello.ModuleJelloHud;
import net.ccbluex.liquidbounce.features.module.modules.render.jello.ModuleJelloMvp;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.EntityHitResult;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 100% faithful port of xiaozhuhou233/Jello-Next NEW Fluent Acrylic HUD (AetherisHudRenderer
 * + AetherisDynamicIsland — 孤独摇滚 / Bocchi the Rock themed):
 * - Top-center Dynamic Island with live animated 8-frame Bocchi / Kessoku Band sprite strips
 * - Top-left Watermark pill (Jello | 26.3 | fps | ms)
 * - Right-side Capsule Hotkeys/ModuleList (header pill + mini toggle capsule + name capsule)
 * - Left-side EffectHUD frosted card with Morandi duration bars
 * - Right-side ArmorHUD frosted card with Kessoku durability bars
 * - Bottom-right animated Notification stack on module toggle
 * - Optional Bocchi/Nijika/Ryo/Kita character standee
 * - Optional acrylic TargetHUD, KeyStrokes, Coords, MiniMap
 */
public final class JelloHudRenderer {
    private static final int ON_SURFACE = 0xE4E2E3;
    private static final int ON_SURFACE_VARIANT = 0xC4C7CB;
    private static final int STATUS_CAUTION = 0xB59A6B;

    private static final Map<String, Float> MOD_ANIM = new HashMap<>();
    private static final Map<String, Boolean> PREV_MOD_ENABLED = new HashMap<>();
    private static final List<Toast> TOASTS = new ArrayList<>();
    private static boolean initializedStates = false;

    private static final float[] ARMOR_RATIOS = {1f, 1f, 1f, 1f};
    private static float targetAnim = 0f;
    private static float targetHpRatio = 1f;
    private static float targetTrailRatio = 1f;
    private static LivingEntity lastTarget = null;
    private static long lastTargetMs = 0L;

    private static final int MAP_CELLS = 25;
    private static final int[] MAP_COLORS = new int[MAP_CELLS * MAP_CELLS];
    private static long lastMapRefreshMs = 0L;

    private static final long START_NS = System.nanoTime();
    private static long lastNs = System.nanoTime();

    private static final class Toast {
        final String title;
        final String body;
        final boolean enabled;
        final long createdMs;
        float anim = 0f;

        Toast(String title, String body, boolean enabled) {
            this.title = title;
            this.body = body;
            this.enabled = enabled;
            this.createdMs = System.currentTimeMillis();
        }
    }

    private JelloHudRenderer() {
    }

    public static void onKey(int keyCode) {
        // Reserved for future quick-island interaction
    }

    public static void render(GuiGraphicsExtractor g, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null || mc.gui.hud.isHidden()) return;
        if (ModuleJelloMvp.INSTANCE.isCameraActive()) return;

        ModuleJelloHud cfg = ModuleJelloHud.INSTANCE;
        ModuleJelloHud.MorandiPalette pal = cfg.getPalette();

        long nowNs = System.nanoTime();
        float dt = Math.min(0.1f, Math.max(0.001f, (nowNs - lastNs) / 1_000_000_000f));
        lastNs = nowNs;
        float timeSec = (nowNs - START_NS) / 1_000_000_000f;

        float scale = Math.max(0.5f, Math.min(1.8f, cfg.getHudScale()));
        int sw = Math.round(mc.getWindow().getGuiScaledWidth() / scale);
        int sh = Math.round(mc.getWindow().getGuiScaledHeight() / scale);

        boolean shOn = cfg.getShadowEnabled();
        float shStr = cfg.getShadowStrength();
        float shRad = cfg.getShadowRadius();
        float shOffY = cfg.getShadowOffsetY();
        boolean blOn = cfg.getBloomEnabled();
        float blStr = cfg.getBloomStrength();
        float blRad = cfg.getBloomRadius();
        float bgAlpha = cfg.getHudBgAlpha();

        // Track module toggles for live notification stack
        pollModuleToggles();

        g.pose().pushMatrix();
        g.pose().scale(scale, scale);

        // Optional Character Standee (孤独摇滚立绘)
        if (cfg.getStandee() != ModuleJelloHud.StandeeMode.OFF) {
            drawStandee(g, cfg, sw, sh);
        }

        // 1. Top-Center 孤独摇滚 Dynamic Island
        if (cfg.getDynamicIsland()) {
            drawDynamicIsland(g, mc, sw, timeSec, cfg, pal, bgAlpha, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);
        }

        // 2. Top-Left Watermark Pill (Jello | 26.3 | fps | ms)
        if (cfg.getWatermark()) {
            drawWatermark(g, mc, pal, bgAlpha, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);
        }

        // 3. Right-Side Capsule Hotkeys / Module List
        if (cfg.getActiveMods()) {
            drawModuleList(g, sw, dt, cfg, pal, bgAlpha, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);
        }

        // 4. Left-Side EffectHUD Frosted Card
        if (cfg.getEffectHud()) {
            drawEffectHud(g, mc.player, sh, pal, bgAlpha, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);
        }

        // 5. Right-Side ArmorHUD Frosted Card
        if (cfg.getArmorHud()) {
            drawArmorHud(g, mc.player, sw, sh, dt, pal, bgAlpha, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);
        }

        // 6. Bottom-Right Notifications
        if (cfg.getNotifications()) {
            drawNotifications(g, sw, sh, dt, pal, bgAlpha, shOn, shStr, shRad, shOffY);
        }

        // Optional extras styled in identical Morandi acrylic
        if (cfg.getTargetHud()) {
            drawTargetHud(g, mc, sw, sh, dt, pal, bgAlpha, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);
        }
        if (cfg.getCoords()) {
            drawCoords(g, mc.player, 14f, cfg.getWatermark() ? 52f : 14f, pal, bgAlpha, shOn, shStr);
        }
        if (cfg.getKeyStrokes()) {
            drawKeyStrokes(g, mc, 14f, sh - 102f, pal, bgAlpha, shOn, shStr);
        }
        if (cfg.getMiniMap()) {
            drawMiniMap(g, mc.level, mc.player, sw - 96f, sh - 96f, pal, bgAlpha, shOn, shStr);
        }

        g.pose().popMatrix();
    }

    private static void drawAcrylicCard(
            GuiGraphicsExtractor g, float x, float y, float w, float h, float r,
            ModuleJelloHud.MorandiPalette pal, float bgAlpha,
            boolean shOn, float shStr, float shRad, float shOffY,
            boolean blOn, float blStr, float blRad
    ) {
        JelloRender2D.drawFloatingPanelShadow(g, x, y, w, h, r,
                shOn, shStr * 0.72f, shRad, shOffY, blOn, blStr * 0.45f, blRad);
        JelloRender2D.roundedRect(g, x, y, w, h, r, JelloRender2D.applyAlpha(pal.surface, bgAlpha));
        // Subtle Fluent top specular edge
        JelloRender2D.roundedOutline(g, x, y, w, h, r, 0.9f, JelloRender2D.applyAlpha(0xFFFFFF, 0.10f));
    }

    // ---- 1. Top-Center 孤独摇滚 Dynamic Island (exact AetherisDynamicIsland aesthetic) -------

    private static void drawDynamicIsland(
            GuiGraphicsExtractor g, Minecraft mc, int sw, float timeSec,
            ModuleJelloHud cfg, ModuleJelloHud.MorandiPalette pal, float bgAlpha,
            boolean shOn, float shStr, float shRad, float shOffY,
            boolean blOn, float blStr, float blRad
    ) {
        LocalPlayer p = mc.player;
        boolean hasEffects = p != null && !p.getActiveEffects().isEmpty();
        boolean holdingBlock = p != null && p.getMainHandItem().getItem() instanceof BlockItem;
        boolean inGui = mc.gui.screen() != null;

        Identifier strip;
        String statusText;
        ModuleJelloHud.IslandTheme theme = cfg.getIslandTheme();
        boolean useBand = (theme == ModuleJelloHud.IslandTheme.KESSOKU_BAND)
                || (theme == ModuleJelloHud.IslandTheme.ALL_BOCCHI && ((int) (timeSec / 12f) % 2 == 0));

        if (inGui) {
            strip = useBand ? JelloResources.ISLAND_BAND_INV_0 : JelloResources.ISLAND_CHIBI_INV_0;
            statusText = "Menu";
        } else if (holdingBlock) {
            strip = useBand ? JelloResources.ISLAND_BAND_SCAFFOLD_0 : JelloResources.ISLAND_CHIBI_SCAFFOLD_0;
            statusText = "Build";
        } else if (hasEffects) {
            strip = useBand ? JelloResources.ISLAND_BAND_EFFECT_0 : JelloResources.ISLAND_CHIBI_EFFECT_0;
            statusText = p.getActiveEffects().size() + " Buffs";
        } else {
            strip = useBand
                    ? (((int) (timeSec / 8f) % 2 == 0) ? JelloResources.ISLAND_BAND_STANDBY_0 : JelloResources.ISLAND_BAND_STANDBY_1)
                    : (((int) (timeSec / 8f) % 3 == 0) ? JelloResources.ISLAND_CHIBI_STANDBY_0
                    : (((int) (timeSec / 8f) % 3 == 1) ? JelloResources.ISLAND_CHIBI_STANDBY_1 : JelloResources.ISLAND_CHIBI_STANDBY_2));
            statusText = mc.getFps() + " fps";
        }

        boolean showIcon = theme != ModuleJelloHud.IslandTheme.CLASSIC_PILL;
        String brand = "Jello";
        float bw = JelloFont.ART_18.width(brand);
        float stw = JelloFont.GS_MED_14.width(statusText);
        float pillH = 28f;
        float iconW = showIcon ? 24f : 0f;
        float pillW = (showIcon ? 10f + iconW + 8f : 14f) + bw + 10f + 1f + 10f + stw + 14f;
        float px = (sw - pillW) * 0.5f;
        float py = 10f;
        float midY = py + pillH * 0.5f;

        // Smoked-glass Dynamic Island capsule with tinted top accent rim
        drawAcrylicCard(g, px, py, pillW, pillH, pillH * 0.5f, pal, Math.min(0.88f, bgAlpha + 0.14f),
                shOn, shStr, shRad, shOffY, blOn, blStr, blRad);
        JelloRender2D.roundedRect(g, px + 14f, py + 0.8f, pillW - 28f, 1.2f, 0.6f,
                JelloRender2D.applyAlpha(pal.primary, 0.55f));

        float cx = px + (showIcon ? 10f : 14f);
        if (showIcon) {
            int frame = ((int) (timeSec * 8f)) % 8;
            // Perched softly inside/above the left side of the island pill
            float bob = (float) Math.sin(timeSec * 2.8f) * 0.9f;
            JelloRender2D.spriteFrame(g, strip, cx - 2f, py - 2f + bob, 28f, 28f, frame, 8, 64, 0xFFFFFFFF);
            cx += iconW + 8f;
        }
        JelloFont.ART_18.drawMiddle(g, brand, cx, midY, JelloRender2D.applyAlpha(ON_SURFACE, 0.96f));
        cx += bw + 10f;
        JelloRender2D.rect(g, cx, midY - 6f, 1f, 12f, JelloRender2D.applyAlpha(0xFFFFFF, 0.18f));
        cx += 11f;
        JelloFont.GS_MED_14.drawMiddle(g, statusText, cx, midY, JelloRender2D.applyAlpha(pal.primary, 0.94f));
    }

    // ---- 2. Top-Left Watermark Pill (Jello | 26.3 | fps | ms) --------------------------------

    private static void drawWatermark(
            GuiGraphicsExtractor g, Minecraft mc, ModuleJelloHud.MorandiPalette pal, float bgAlpha,
            boolean shOn, float shStr, float shRad, float shOffY,
            boolean blOn, float blStr, float blRad
    ) {
        String brand = "Jello";
        String ver = "26.3";
        String fps = Math.max(1, mc.getFps()) + " fps";
        String ping = resolvePing(mc) + " ms";

        float padX = 12f, gap = 10f;
        float w1 = JelloFont.GS_BOLD_14.width(brand);
        float w2 = JelloFont.GS_MED_14.width(ver);
        float w3 = JelloFont.GS_MED_14.width(fps);
        float w4 = JelloFont.GS_MED_14.width(ping);
        float dot = 7f;
        float pw = padX + dot + 8f + w1 + gap + 1f + gap + w2 + gap + 1f + gap + w3 + gap + 1f + gap + w4 + padX;
        float ph = 30f;
        float x = 14f, y = 12f, midY = y + ph * 0.5f;

        drawAcrylicCard(g, x, y, pw, ph, 11f, pal, bgAlpha, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);

        float cx = x + padX;
        JelloRender2D.circle(g, cx + 3.5f, midY, 3.5f, JelloRender2D.applyAlpha(pal.primary, 0.95f));
        cx += dot + 8f;
        JelloFont.GS_BOLD_14.drawMiddle(g, brand, cx, midY, JelloRender2D.applyAlpha(ON_SURFACE, 0.96f));
        cx += w1 + gap;
        drawDivider(g, cx, midY, 12f);
        cx += 1f + gap;
        JelloFont.GS_MED_14.drawMiddle(g, ver, cx, midY, JelloRender2D.applyAlpha(ON_SURFACE_VARIANT, 0.90f));
        cx += w2 + gap;
        drawDivider(g, cx, midY, 12f);
        cx += 1f + gap;
        JelloFont.GS_MED_14.drawMiddle(g, fps, cx, midY, JelloRender2D.applyAlpha(pal.primary, 0.95f));
        cx += w3 + gap;
        drawDivider(g, cx, midY, 12f);
        cx += 1f + gap;
        JelloFont.GS_MED_14.drawMiddle(g, ping, cx, midY, JelloRender2D.applyAlpha(ON_SURFACE_VARIANT, 0.90f));
    }

    // ---- 3. Right-Side Capsule Hotkeys / Module List (exact Aetheris capsule aesthetic) ------

    private static void drawModuleList(
            GuiGraphicsExtractor g, int sw, float dt, ModuleJelloHud cfg, ModuleJelloHud.MorandiPalette pal, float bgAlpha,
            boolean shOn, float shStr, float shRad, float shOffY,
            boolean blOn, float blStr, float blRad
    ) {
        JelloFont font = switch (cfg.getActiveModsSize()) {
            case SMALL -> JelloFont.GS_MED_14;
            case TINY -> JelloFont.LIGHT_14;
            default -> JelloFont.GS_BOLD_14;
        };
        boolean excludeRender = cfg.getExcludeRender();
        boolean animate = cfg.getActiveModsAnimations();

        List<ClientModule> mods = new ArrayList<>();
        for (ClientModule m : ModuleManager.INSTANCE) {
            if (excludeRender && m.getCategory() == ModuleCategories.RENDER) continue;
            String key = m.getName();
            float prev = MOD_ANIM.getOrDefault(key, m.getEnabled() ? 1f : 0f);
            float target = m.getEnabled() ? 1f : 0f;
            float next = animate ? (prev + (target - prev) * Math.min(1f, dt * 11f)) : target;
            if (Math.abs(next - target) < 0.005f) next = target;
            MOD_ANIM.put(key, next);
            if (next > 0.01f) mods.add(m);
        }
        mods.sort((a, b) -> Float.compare(font.width(b.getName()), font.width(a.getName())));

        float rightEdge = sw - 14f;
        float y = 12f;

        // Top "Hotkeys" header capsule (exact AetherisHudRenderer)
        if (!mods.isEmpty()) {
            String hdr = "Modules";
            float hw = JelloFont.GS_BOLD_14.width(hdr) + 22f;
            float hh = 22f;
            float hx = rightEdge - hw;
            drawAcrylicCard(g, hx, y, hw, hh, hh * 0.5f, pal, Math.min(0.85f, bgAlpha + 0.08f),
                    shOn, shStr * 0.8f, Math.min(12f, shRad), shOffY, blOn, blStr * 0.5f, blRad);
            JelloFont.GS_BOLD_14.drawCentered(g, hdr, hx + hw * 0.5f, y + hh * 0.5f,
                    JelloRender2D.applyAlpha(pal.primary, 0.96f));
            y += hh + 6f;
        }

        float rowH = 20f;
        float swW = 24f;
        float swH = 16f;
        float rowGap = 4f;

        for (ClientModule m : mods) {
            float t = MOD_ANIM.getOrDefault(m.getName(), 1f);
            float ease = easeOutCubic(t);
            String name = m.getName();
            float namePillW = font.width(name) + 16f;
            float totalW = namePillW + 4f + swW;
            float slide = (1f - ease) * 18f;
            float nameX = rightEdge - namePillW + slide;
            float swX = nameX - 4f - swW;
            float rowAlpha = ease;

            // Mini toggle capsule pill [24x16] with active knob
            drawAcrylicCard(g, swX, y + (rowH - swH) * 0.5f, swW, swH, swH * 0.5f, pal, bgAlpha * rowAlpha,
                    shOn, shStr * 0.45f * rowAlpha, 8f, shOffY * 0.5f, false, 0f, 0f);
            JelloRender2D.circle(g, swX + swW - 6.5f, y + rowH * 0.5f, 4.2f,
                    JelloRender2D.applyAlpha(pal.statusActive, 0.95f * rowAlpha));

            // Content-hugging module name capsule pill
            drawAcrylicCard(g, nameX, y, namePillW, rowH, rowH * 0.5f, pal, bgAlpha * rowAlpha,
                    shOn, shStr * 0.55f * rowAlpha, 9f, shOffY * 0.6f, blOn, blStr * 0.35f * rowAlpha, 8f);
            font.drawCentered(g, name, nameX + namePillW * 0.5f, y + rowH * 0.5f,
                    JelloRender2D.applyAlpha(ON_SURFACE, 0.95f * rowAlpha));

            y += (rowH + rowGap) * ease;
        }
    }

    // ---- 4. Left-Side EffectHUD Card (Frosted Glass + Morandi Duration Bars) -----------------

    private static void drawEffectHud(
            GuiGraphicsExtractor g, LocalPlayer player, int sh,
            ModuleJelloHud.MorandiPalette pal, float bgAlpha,
            boolean shOn, float shStr, float shRad, float shOffY,
            boolean blOn, float blStr, float blRad
    ) {
        Collection<MobEffectInstance> effects = player.getActiveEffects();
        if (effects.isEmpty()) return;

        float padX = 10f, padY = 7f, headerH = 20f, rowH = 24f;
        float cardW = 140f;
        float cardH = padY * 2f + headerH + effects.size() * rowH;
        float x = 14f;
        float y = sh * 0.5f - cardH * 0.5f;

        drawAcrylicCard(g, x, y, cardW, cardH, 12f, pal, bgAlpha, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);

        float headMid = y + padY + headerH * 0.5f - 1f;
        JelloRender2D.circle(g, x + padX + 4f, headMid, 3.2f, JelloRender2D.applyAlpha(pal.primary, 0.95f));
        JelloFont.GS_BOLD_14.drawMiddle(g, "Effects", x + padX + 12f, headMid, JelloRender2D.applyAlpha(ON_SURFACE, 0.92f));
        JelloRender2D.rect(g, x + padX, y + padY + headerH - 1f, cardW - padX * 2f, 1f, JelloRender2D.applyAlpha(0xFFFFFF, 0.12f));

        int idx = 0;
        for (MobEffectInstance inst : effects) {
            float ry = y + padY + headerH + idx * rowH;
            String name = inst.getEffect().value().getDisplayName().getString();
            int dur = inst.getDuration();
            String timer = inst.isInfiniteDuration() ? "∞" : String.format(Locale.US, "%02d:%02d", (dur / 20) / 60, (dur / 20) % 60);
            float ratio = inst.isInfiniteDuration() ? 1f : Math.max(0.05f, Math.min(1f, dur / 2400f));

            JelloFont.LIGHT_14.draw(g, JelloFont.LIGHT_14.ellipsize(name, cardW - 56f), x + padX, ry + 3f,
                    JelloRender2D.applyAlpha(ON_SURFACE, 0.94f));
            JelloFont.LIGHT_12.drawRight(g, timer, x + cardW - padX, ry + 7f,
                    JelloRender2D.applyAlpha(ON_SURFACE_VARIANT, 0.85f));
            // Morandi progress bar
            float bx = x + padX, by = ry + rowH - 6f, bw = cardW - padX * 2f;
            JelloRender2D.roundedRect(g, bx, by, bw, 3f, 1.5f, JelloRender2D.applyAlpha(0xFFFFFF, 0.10f));
            JelloRender2D.roundedRect(g, bx, by, Math.max(3f, bw * ratio), 3f, 1.5f,
                    JelloRender2D.applyAlpha(pal.primary, 0.85f));
            idx++;
        }
    }

    // ---- 5. Right-Side ArmorHUD Card (Frosted Glass + Kessoku Durability Bars) ---------------

    private static void drawArmorHud(
            GuiGraphicsExtractor g, LocalPlayer player, int sw, int sh, float dt,
            ModuleJelloHud.MorandiPalette pal, float bgAlpha,
            boolean shOn, float shStr, float shRad, float shOffY,
            boolean blOn, float blStr, float blRad
    ) {
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        String[] labels = {"Helm", "Chest", "Legs", "Boots"};
        List<Integer> vis = new ArrayList<>();
        float sum = 0f;

        for (int i = 0; i < 4; i++) {
            ItemStack st = player.getItemBySlot(slots[i]);
            if (st != null && !st.isEmpty()) {
                float r = (st.isDamageableItem() && st.getMaxDamage() > 0)
                        ? Math.max(0f, Math.min(1f, 1f - (float) st.getDamageValue() / st.getMaxDamage()))
                        : 1f;
                ARMOR_RATIOS[i] += (r - ARMOR_RATIOS[i]) * Math.min(1f, dt * 10f);
                vis.add(i);
                sum += ARMOR_RATIOS[i];
            }
        }
        if (vis.isEmpty()) return;

        float padX = 10f, padY = 7f, headerH = 20f, rowH = 22f;
        float cardW = 136f;
        float cardH = padY * 2f + headerH + vis.size() * rowH;
        float x = sw - cardW - 14f;
        float y = sh * 0.72f - cardH * 0.5f;

        drawAcrylicCard(g, x, y, cardW, cardH, 12f, pal, bgAlpha, shOn, shStr, shRad, shOffY, blOn, blStr, blRad);

        int avgPct = Math.round((sum / vis.size()) * 100f);
        float headMid = y + padY + headerH * 0.5f - 1f;
        JelloFont.GS_BOLD_14.drawMiddle(g, "Armor", x + padX, headMid, JelloRender2D.applyAlpha(ON_SURFACE, 0.92f));
        JelloFont.GS_MED_14.drawRight(g, avgPct + "%", x + cardW - padX, headMid,
                JelloRender2D.applyAlpha(avgPct < 45 ? STATUS_CAUTION : pal.primary, 0.92f));
        JelloRender2D.rect(g, x + padX, y + padY + headerH - 1f, cardW - padX * 2f, 1f, JelloRender2D.applyAlpha(0xFFFFFF, 0.12f));

        for (int i = 0; i < vis.size(); i++) {
            int piece = vis.get(i);
            float ratio = ARMOR_RATIOS[piece];
            float ry = y + padY + headerH + i * rowH;
            float midY = ry + rowH * 0.5f;
            int barCol = ratio < 0.40f ? STATUS_CAUTION : (ratio < 0.72f ? pal.primaryContainer : pal.primary);

            JelloFont.LIGHT_12.drawMiddle(g, labels[piece], x + padX, midY, JelloRender2D.applyAlpha(ON_SURFACE_VARIANT, 0.92f));
            float bx = x + 46f, bw = 54f, bh = 4.5f;
            JelloRender2D.roundedRect(g, bx, midY - bh * 0.5f, bw, bh, bh * 0.5f, JelloRender2D.applyAlpha(0xFFFFFF, 0.10f));
            JelloRender2D.roundedRect(g, bx, midY - bh * 0.5f, Math.max(bh, bw * ratio), bh, bh * 0.5f,
                    JelloRender2D.applyAlpha(barCol, 0.92f));
            JelloFont.LIGHT_12.drawRight(g, Math.round(ratio * 100f) + "%", x + cardW - padX, midY,
                    JelloRender2D.applyAlpha(ON_SURFACE, 0.90f));
        }
    }

    // ---- 6. Bottom-Right Notifications -------------------------------------------------------

    private static void pollModuleToggles() {
        for (ClientModule m : ModuleManager.INSTANCE) {
            boolean en = m.getEnabled();
            Boolean prev = PREV_MOD_ENABLED.put(m.getName(), en);
            if (initializedStates && prev != null && prev != en && m != ModuleJelloHud.INSTANCE) {
                TOASTS.add(new Toast(m.getName(), en ? "Enabled" : "Disabled", en));
                if (TOASTS.size() > 4) TOASTS.remove(0);
            }
        }
        initializedStates = true;
    }

    private static void drawNotifications(
            GuiGraphicsExtractor g, int sw, int sh, float dt,
            ModuleJelloHud.MorandiPalette pal, float bgAlpha,
            boolean shOn, float shStr, float shRad, float shOffY
    ) {
        long now = System.currentTimeMillis();
        float y = sh - 18f;
        for (int i = TOASTS.size() - 1; i >= 0; i--) {
            Toast t = TOASTS.get(i);
            long age = now - t.createdMs;
            float target = age < 2200L ? 1f : 0f;
            t.anim += (target - t.anim) * Math.min(1f, dt * 11f);
            if (age > 2600L && t.anim < 0.02f) {
                TOASTS.remove(i);
                continue;
            }
            float w = Math.max(122f, JelloFont.GS_BOLD_14.width(t.title) + 54f);
            float h = 34f;
            float ease = easeOutCubic(t.anim);
            float x = sw - w - 14f + (1f - ease) * 32f;
            y -= h + 6f;

            drawAcrylicCard(g, x, y, w, h, 10f, pal, bgAlpha * ease,
                    shOn, shStr * 0.6f * ease, 10f, shOffY * 0.6f, false, 0f, 0f);
            int dotCol = t.enabled ? pal.statusActive : STATUS_CAUTION;
            JelloRender2D.circle(g, x + 13f, y + h * 0.5f, 3.8f, JelloRender2D.applyAlpha(dotCol, ease));
            JelloFont.GS_BOLD_14.draw(g, t.title, x + 24f, y + 6f, JelloRender2D.applyAlpha(ON_SURFACE, ease));
            JelloFont.LIGHT_12.draw(g, t.body, x + 24f, y + 19f, JelloRender2D.applyAlpha(ON_SURFACE_VARIANT, 0.85f * ease));
        }
    }

    // ---- 7. 孤独摇滚 Character Standee -------------------------------------------------------

    private static void drawStandee(GuiGraphicsExtractor g, ModuleJelloHud cfg, int sw, int sh) {
        Identifier tex = switch (cfg.getStandee()) {
            case BOCCHI -> JelloResources.STANDEE_BOCCHI;
            case NIJIKA -> JelloResources.STANDEE_NIJIKA;
            case RYO -> JelloResources.STANDEE_RYO;
            case KITA -> JelloResources.STANDEE_KITA;
            default -> null;
        };
        if (tex == null) return;
        float h = Math.min(200f, sh * 0.38f);
        float w = h * (406f / 996f);
        float x = 8f;
        float y = sh - h + 6f;
        JelloRender2D.image(g, tex, x, y, w, h, 406, 996,
                JelloRender2D.applyAlpha(0xFFFFFF, cfg.getStandeeOpacity()));
    }

    // ---- Optional Acrylic Extras (TargetHUD, Coords, KeyStrokes, MiniMap) --------------------

    private static void drawTargetHud(
            GuiGraphicsExtractor g, Minecraft mc, int sw, int sh, float dt,
            ModuleJelloHud.MorandiPalette pal, float bgAlpha,
            boolean shOn, float shStr, float shRad, float shOffY,
            boolean blOn, float blStr, float blRad
    ) {
        LivingEntity candidate = ModuleKillAura.INSTANCE.getTargetTracker().getTarget();
        if (candidate == null && mc.hitResult instanceof EntityHitResult ehr && ehr.getEntity() instanceof LivingEntity le) {
            candidate = le;
        }
        long nowMs = System.currentTimeMillis();
        if (candidate != null && candidate.isAlive()) {
            if (lastTarget != candidate) {
                float r = clamp01(candidate.getHealth() / Math.max(1f, candidate.getMaxHealth()));
                targetHpRatio = r;
                targetTrailRatio = r;
            }
            lastTarget = candidate;
            lastTargetMs = nowMs;
        }
        boolean visible = lastTarget != null && (nowMs - lastTargetMs <= 700L || candidate != null);
        targetAnim += ((visible ? 1f : 0f) - targetAnim) * Math.min(1f, dt * 11f);
        if (lastTarget == null || targetAnim <= 0.01f) return;

        LivingEntity t = lastTarget;
        float hp = Math.max(0f, t.getHealth());
        float maxHp = Math.max(1f, t.getMaxHealth());
        float ratio = clamp01(hp / maxHp);
        targetHpRatio += (ratio - targetHpRatio) * Math.min(1f, dt * 12f);
        targetTrailRatio = targetTrailRatio > targetHpRatio
                ? targetTrailRatio + (targetHpRatio - targetTrailRatio) * Math.min(1f, dt * 3.8f)
                : targetHpRatio;

        float cw = 182f, ch = 52f;
        float cx = sw * 0.5f + 22f;
        float cy = sh * 0.5f + 22f;
        float ease = easeOutCubic(targetAnim);

        drawAcrylicCard(g, cx, cy, cw, ch, 12f, pal, bgAlpha * ease,
                shOn, shStr * ease, shRad, shOffY, blOn, blStr * ease, blRad);

        float av = 34f;
        int avBg = t.hurtTime > 0 ? JelloRender2D.applyAlpha(0xFF5566, 0.55f * ease)
                : JelloRender2D.applyAlpha(pal.primary, 0.24f * ease);
        JelloRender2D.roundedRect(g, cx + 9f, cy + 9f, av, av, 8f, avBg);
        String init = t.getName().getString().isEmpty() ? "?" : t.getName().getString().substring(0, 1).toUpperCase(Locale.ROOT);
        JelloFont.GS_BOLD_20.drawCentered(g, init, cx + 9f + av * 0.5f, cy + 9f + av * 0.5f,
                JelloRender2D.applyAlpha(ON_SURFACE, ease));

        JelloFont.GS_BOLD_14.draw(g, JelloFont.GS_BOLD_14.ellipsize(t.getName().getString(), cw - 62f),
                cx + 51f, cy + 10f, JelloRender2D.applyAlpha(ON_SURFACE, ease));
        JelloFont.LIGHT_12.draw(g, String.format(Locale.US, "%.1f / %.0f HP", hp, maxHp),
                cx + 51f, cy + 24f, JelloRender2D.applyAlpha(ON_SURFACE_VARIANT, 0.90f * ease));

        float bx = cx + 51f, bw = cw - 62f, by = cy + ch - 13f;
        JelloRender2D.roundedRect(g, bx, by, bw, 5f, 2.5f, JelloRender2D.applyAlpha(0xFFFFFF, 0.10f * ease));
        JelloRender2D.roundedRect(g, bx, by, Math.max(5f, bw * targetTrailRatio), 5f, 2.5f,
                JelloRender2D.applyAlpha(pal.primaryContainer, 0.45f * ease));
        JelloRender2D.roundedRect(g, bx, by, Math.max(5f, bw * targetHpRatio), 5f, 2.5f,
                JelloRender2D.applyAlpha(pal.primary, 0.96f * ease));
    }

    private static void drawCoords(
            GuiGraphicsExtractor g, LocalPlayer p, float x, float y,
            ModuleJelloHud.MorandiPalette pal, float bgAlpha, boolean shOn, float shStr
    ) {
        String txt = String.format(Locale.US, "%d  %d  %d",
                (int) Math.floor(p.getX()), (int) Math.floor(p.getY()), (int) Math.floor(p.getZ()));
        float w = JelloFont.GS_MED_14.width(txt) + 20f;
        drawAcrylicCard(g, x, y, w, 22f, 11f, pal, bgAlpha, shOn, shStr * 0.55f, 9f, 1f, false, 0f, 0f);
        JelloFont.GS_MED_14.drawCentered(g, txt, x + w * 0.5f, y + 11f, JelloRender2D.applyAlpha(ON_SURFACE, 0.92f));
    }

    private static void drawKeyStrokes(
            GuiGraphicsExtractor g, Minecraft mc, float x, float y,
            ModuleJelloHud.MorandiPalette pal, float bgAlpha, boolean shOn, float shStr
    ) {
        float s = 26f, gap = 3f;
        drawKey(g, "W", mc.options.keyUp, x + s + gap, y, s, s, pal, bgAlpha, shOn, shStr);
        drawKey(g, "A", mc.options.keyLeft, x, y + s + gap, s, s, pal, bgAlpha, shOn, shStr);
        drawKey(g, "S", mc.options.keyDown, x + s + gap, y + s + gap, s, s, pal, bgAlpha, shOn, shStr);
        drawKey(g, "D", mc.options.keyRight, x + (s + gap) * 2f, y + s + gap, s, s, pal, bgAlpha, shOn, shStr);
        float mw = (s * 3f + gap * 2f - gap) * 0.5f;
        drawKey(g, "L", mc.options.keyAttack, x, y + (s + gap) * 2f, mw, 22f, pal, bgAlpha, shOn, shStr);
        drawKey(g, "R", mc.options.keyUse, x + mw + gap, y + (s + gap) * 2f, mw, 22f, pal, bgAlpha, shOn, shStr);
    }

    private static void drawKey(
            GuiGraphicsExtractor g, String label, KeyMapping key, float x, float y, float w, float h,
            ModuleJelloHud.MorandiPalette pal, float bgAlpha, boolean shOn, float shStr
    ) {
        boolean down = key.isDown();
        drawAcrylicCard(g, x, y, w, h, 6f, pal, down ? 0.92f : bgAlpha, shOn, shStr * 0.5f, 8f, 1f, false, 0f, 0f);
        if (down) {
            JelloRender2D.roundedRect(g, x, y, w, h, 6f, JelloRender2D.applyAlpha(pal.primary, 0.72f));
        }
        JelloFont.GS_BOLD_14.drawCentered(g, label, x + w * 0.5f, y + h * 0.5f,
                down ? 0xFF141820 : JelloRender2D.applyAlpha(ON_SURFACE, 0.94f));
    }

    private static void drawMiniMap(
            GuiGraphicsExtractor g, ClientLevel level, LocalPlayer player, float x, float y,
            ModuleJelloHud.MorandiPalette pal, float bgAlpha, boolean shOn, float shStr
    ) {
        float size = 82f;
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastMapRefreshMs >= 180L) {
            lastMapRefreshMs = nowMs;
            int px = (int) Math.floor(player.getX());
            int pz = (int) Math.floor(player.getZ());
            int half = MAP_CELLS / 2;
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            for (int dz = -half; dz <= half; dz++) {
                for (int dx = -half; dx <= half; dx++) {
                    int wx = px + dx * 2;
                    int wz = pz + dz * 2;
                    int wy = level.getHeight(Heightmap.Types.MOTION_BLOCKING, wx, wz) - 1;
                    pos.set(wx, wy, wz);
                    int col = level.getBlockState(pos).getMapColor(level, pos).col;
                    MAP_COLORS[(dz + half) * MAP_CELLS + (dx + half)] = (col == 0) ? 0xFF1F242D : (0xFF000000 | col);
                }
            }
        }
        drawAcrylicCard(g, x, y, size, size, 10f, pal, bgAlpha, shOn, shStr * 0.7f, 12f, 1f, false, 0f, 0f);
        if (JelloRender2D.pushClip(g, x + 2f, y + 2f, size - 4f, size - 4f)) {
            float cell = (size - 4f) / MAP_CELLS;
            for (int cz = 0; cz < MAP_CELLS; cz++) {
                for (int cx = 0; cx < MAP_CELLS; cx++) {
                    JelloRender2D.rect(g, x + 2f + cx * cell, y + 2f + cz * cell, cell + 0.35f, cell + 0.35f,
                            MAP_COLORS[cz * MAP_CELLS + cx]);
                }
            }
            float midX = x + size * 0.5f, midY = y + size * 0.5f;
            for (Entity e : level.entitiesForRendering()) {
                if (e == player || !(e instanceof LivingEntity le) || !le.isAlive()) continue;
                double ddx = (e.getX() - player.getX()) * 0.5 * cell;
                double ddz = (e.getZ() - player.getZ()) * 0.5 * cell;
                if (Math.abs(ddx) > size * 0.48 || Math.abs(ddz) > size * 0.48) continue;
                JelloRender2D.circle(g, (float) (midX + ddx), (float) (midY + ddz), 2.0f, 0xFFFF5E73);
            }
            JelloRender2D.circle(g, midX, midY, 2.8f, 0xFFFFFFFF);
            JelloRender2D.circle(g, midX, midY, 1.6f, JelloRender2D.applyAlpha(pal.primary, 1f));
            JelloRender2D.popClip(g);
        }
    }

    private static void drawDivider(GuiGraphicsExtractor g, float x, float midY, float h) {
        JelloRender2D.rect(g, x, midY - h * 0.5f, 1f, h, JelloRender2D.applyAlpha(0xFFFFFF, 0.16f));
    }

    private static int resolvePing(Minecraft mc) {
        if (mc.getConnection() == null || mc.player == null) return 0;
        PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        return info == null ? 0 : Math.max(0, info.getLatency());
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : Math.min(1f, v);
    }

    private static float easeOutCubic(float t) {
        float c = clamp01(t);
        float inv = 1f - c;
        return 1f - inv * inv * inv;
    }
}
