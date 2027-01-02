package dev.sprintbridge.client;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

final class MenuArt {
    private static final Identifier TEXT = Identifier.fromNamespaceAndPath("sprintbridge", "textures/gui/labels.png");
    private static final Identifier CIRCLE = Identifier.fromNamespaceAndPath("sprintbridge", "textures/gui/circle.png");

    private record Region(int x, int y, int w, int h) {}

    private static final Map<String, Region> LABELS = new HashMap<>();
    private static final int HEIGHT;

    static {
        try (var reader = new BufferedReader(new InputStreamReader(
                MenuArt.class.getResourceAsStream("/assets/sprintbridge/textures/gui/labels.txt"), StandardCharsets.UTF_8))) {
            HEIGHT = Integer.parseInt(reader.readLine());
            String line;
            while ((line = reader.readLine()) != null) {
                String[] p = line.split(" ", 5);
                LABELS.put(p[4], new Region(Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                        Integer.parseInt(p[2]), Integer.parseInt(p[3])));
            }
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static int width(String text) {
        Region r = LABELS.get(text);
        return r == null ? -1 : r.w / 4;
    }

    static boolean label(GuiGraphicsExtractor ctx, String text, int x, int y, int color) {
        Region r = LABELS.get(text);
        if (r == null) return false;
        ctx.blit(RenderPipelines.GUI_TEXTURED, TEXT, x, y - 2, (float) r.x, (float) r.y, r.w / 4, r.h / 4,
                r.w, r.h, 2048, HEIGHT, color);
        return true;
    }

    static void rounded(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int r, int color) {
        r = Math.min(r, Math.min(w, h) / 2);
        if (r <= 0) {
            ctx.fill(x, y, x + w, y + h, color);
            return;
        }
        ctx.fill(x + r, y, x + w - r, y + h, color);
        ctx.fill(x, y + r, x + r, y + h - r, color);
        ctx.fill(x + w - r, y + r, x + w, y + h - r, color);
        for (int i = 0; i < 4; i++) {
            boolean right = (i & 1) != 0, bottom = (i & 2) != 0;
            ctx.blit(RenderPipelines.GUI_TEXTURED, CIRCLE, right ? x + w - r : x, bottom ? y + h - r : y,
                    right ? 64.0f : 0.0f, bottom ? 64.0f : 0.0f, r, r, 64, 64, 128, 128, color);
        }
    }
}
