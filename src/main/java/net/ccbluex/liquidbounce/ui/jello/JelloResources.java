package net.ccbluex.liquidbounce.ui.jello;

import net.minecraft.resources.Identifier;

/**
 * Exact asset identifiers from xiaozhuhou233/Jello-Next (assets/jello/...),
 * including the NEW Aetheris wallpapers, Bocchi the Rock standees & Dynamic Island sprite strips.
 */
public final class JelloResources {
    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("jello", path);
    }

    // Watermark & Logos
    public static final Identifier WATERMARK = id("textures/jello_watermark.png");          // 170x104
    public static final Identifier WATERMARK_2X = id("textures/jello_watermark2x.png");     // 340x208
    public static final Identifier LOGO = id("textures/logo.png");                          // 910x156
    public static final Identifier LOGO_LARGE = id("textures/logo_large.png");              // 336x178

    // NEW Jello-Next (Aetheris) Full-Bleed Wallpaper Presets (PNG converted cleanly for MC 26.3)
    public static final Identifier PRESET_BOCCHI_PINK = id("textures/presets/bocchi_pink.png");       // 1024x576
    public static final Identifier PRESET_KESSOKU_BAND = id("textures/presets/kessoku_band.png");     // 1024x723
    public static final Identifier PRESET_NIJIKA_VENDING = id("textures/presets/nijika_vending.png"); // 1024x575
    public static final Identifier PRESET_RYO_BALCONY = id("textures/presets/ryo_balcony.png");       // 1024x435

    // NEW Jello-Next Character Standees (406x996 RGBA)
    public static final Identifier STANDEE_BOCCHI = id("textures/standees/bocchi.png");
    public static final Identifier STANDEE_NIJIKA = id("textures/standees/nijika.png");
    public static final Identifier STANDEE_RYO = id("textures/standees/ryo.png");
    public static final Identifier STANDEE_KITA = id("textures/standees/kita.png");

    // NEW Jello-Next Bocchi the Rock / Kessoku Band Dynamic Island Animated Sprite Strips (8 frames @ 64x64 = 512x64)
    public static final Identifier ISLAND_BAND_STANDBY_0 = id("textures/island/band_standby_0.png");
    public static final Identifier ISLAND_BAND_STANDBY_1 = id("textures/island/band_standby_1.png");
    public static final Identifier ISLAND_BAND_EFFECT_0 = id("textures/island/band_effect_0.png");
    public static final Identifier ISLAND_BAND_INV_0 = id("textures/island/band_inv_0.png");
    public static final Identifier ISLAND_BAND_SCAFFOLD_0 = id("textures/island/band_scaffold_0.png");
    public static final Identifier ISLAND_BAND_CHEST_0 = id("textures/island/band_chest_0.png");

    public static final Identifier ISLAND_CHIBI_STANDBY_0 = id("textures/island/chibi_standby_0.png");
    public static final Identifier ISLAND_CHIBI_STANDBY_1 = id("textures/island/chibi_standby_1.png");
    public static final Identifier ISLAND_CHIBI_STANDBY_2 = id("textures/island/chibi_standby_2.png");
    public static final Identifier ISLAND_CHIBI_EFFECT_0 = id("textures/island/chibi_effect_0.png");
    public static final Identifier ISLAND_CHIBI_INV_0 = id("textures/island/chibi_inv_0.png");
    public static final Identifier ISLAND_CHIBI_SCAFFOLD_0 = id("textures/island/chibi_scaffold_0.png");
    public static final Identifier ISLAND_CHIBI_CHEST_0 = id("textures/island/chibi_chest_0.png");

    // Authentic 8-piece 9-slice shadow textures (20x20 corners, 1x20 / 20x1 edges) + soft blob shadow
    public static final Identifier SHADOW_CORNER_1 = id("textures/shadow/shadow_corner.png");   // 20x20 TL
    public static final Identifier SHADOW_CORNER_2 = id("textures/shadow/shadow_corner_2.png"); // 20x20 BL
    public static final Identifier SHADOW_CORNER_3 = id("textures/shadow/shadow_corner_3.png"); // 20x20 BR
    public static final Identifier SHADOW_CORNER_4 = id("textures/shadow/shadow_corner_4.png"); // 20x20 TR
    public static final Identifier SHADOW_LEFT = id("textures/shadow/shadow_left.png");         // 20x1
    public static final Identifier SHADOW_RIGHT = id("textures/shadow/shadow_right.png");       // 20x1
    public static final Identifier SHADOW_TOP = id("textures/shadow/shadow_top.png");           // 1x20
    public static final Identifier SHADOW_BOTTOM = id("textures/shadow/shadow_bottom.png");     // 1x20
    public static final Identifier SHADOW_BLOB = id("textures/shadow/shadow_blob.png");         // 330x411

    // Classic Icons (kept for optional fallback / notifications)
    public static final Identifier ICON_SINGLEPLAYER = id("textures/icons/singleplayer.png");
    public static final Identifier ICON_MULTIPLAYER = id("textures/icons/multiplayer.png");
    public static final Identifier ICON_WORLD = id("textures/icons/world.png");
    public static final Identifier ICON_OPTIONS = id("textures/icons/options.png");
    public static final Identifier ICON_ALT = id("textures/icons/alt.png");

    // Widgets
    public static final Identifier WIDGET_CHECK = id("textures/widget/check.png");
    public static final Identifier WIDGET_SEARCH = id("textures/widget/search.png");
    public static final Identifier WIDGET_OPTIONS = id("textures/widget/options.png");
    public static final Identifier WIDGET_TRASH = id("textures/widget/trashcan.png");
    public static final Identifier WIDGET_WAYPOINT = id("textures/widget/waypoint.png");

    // Notifications (57x57)
    public static final Identifier NOTIF_INFO = id("textures/notifications/info-icon.png");
    public static final Identifier NOTIF_ALERT = id("textures/notifications/alert-icon.png");
    public static final Identifier NOTIF_DONE = id("textures/notifications/done-icon.png");
    public static final Identifier NOTIF_CANCEL = id("textures/notifications/cancel-icon.png");
    public static final Identifier NOTIF_PLAY = id("textures/notifications/play-icon.png");

    private JelloResources() {
    }
}
