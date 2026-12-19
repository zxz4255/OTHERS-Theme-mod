/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LiquidBounce is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LiquidBounce. If not, see <https://www.gnu.org/licenses/>.
 */

package net.ccbluex.liquidbounce.render.gui.element;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.ccbluex.liquidbounce.render.ClientRenderPipelines;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import org.joml.Matrix3x2f;
import org.jspecify.annotations.Nullable;

/**
 * GPU-accelerated SDF & Liquid-Glass HUD primitive for the Pharos HUD suite (`pharos_hud.vsh` / `pharos_hud.fsh`).
 *
 * Supports 5 analytical modes packed cleanly into {@code ClientVertexFormats.GUI_ROUNDED_RECT}:
 * <ul>
 *     <li>{@code MODE_SHADOW (0)}: Dual-layer soft elevation shadow</li>
 *     <li>{@code MODE_LIQUID_WAVE (1)}: Real blurred backdrop + bezel refraction + animated vertical liquid meniscus</li>
 *     <li>{@code MODE_DARK_GLASS (2)}: Blurred obsidian frost + Fresnel rim + optional colored ambient aura</li>
 *     <li>{@code MODE_CORNER_ARC (3)}: Traveling luminous perimeter/corner highlight arc</li>
 *     <li>{@code MODE_GLOWING_RING (4)}: Anti-aliased glowing circular progress ring / spinner / pulsing dot</li>
 * </ul>
 */
public record PharosHudGuiElementRenderState(
    float x0,
    float y0,
    float x1,
    float y1,
    float pad,
    float radius,
    float paramA,
    float paramB,
    float paramC,
    int color,
    int mode,
    TextureSetup textureSetup,
    Matrix3x2f pose,
    @Nullable ScreenRectangle scissorArea,
    @Nullable ScreenRectangle bounds
) implements PoseReusableGuiElementRenderState {

    public static final int MODE_SHADOW = 0;
    public static final int MODE_LIQUID_WAVE = 1;
    public static final int MODE_DARK_GLASS = 2;
    public static final int MODE_CORNER_ARC = 3;
    public static final int MODE_GLOWING_RING = 4;
    public static final int MODE_LIQUID_ARRAY_ROW = 5;

    @Override
    public void buildVertices(VertexConsumer vertices) {
        float width = x1 - x0;
        float height = y1 - y0;
        if (width <= 0.0F || height <= 0.0F || ((color >>> 24) & 0xFF) == 0) {
            return;
        }

        int encW = Math.clamp(Math.round(width * 8.0F), 1, 32767);
        int encH = Math.clamp(Math.round(height * 8.0F), 1, 32767);

        float maxR = Math.min(width, height) * 0.5F;
        int encR = Math.clamp(Math.round(Math.min(radius, maxR) * 2.0F), 0, 127);
        int encA = Math.clamp(Math.round(paramA * 255.0F), 0, 255);
        int encB = Math.clamp(Math.round(paramB * 127.0F), 0, 127);
        int encC = Math.clamp(Math.round(paramC * 255.0F), 0, 255);

        int uv2x = (encR << 8) | encA;
        int uv2y = (encB << 8) | encC;

        float halfW = width * 0.5F;
        float halfH = height * 0.5F;
        float p = Math.max(pad, 0.0F);
        float qx0 = x0 - p;
        float qy0 = y0 - p;
        float qx1 = x1 + p;
        float qy1 = y1 + p;
        float lx0 = -halfW - p;
        float ly0 = -halfH - p;
        float lx1 = halfW + p;
        float ly1 = halfH + p;
        float modeF = (float) mode;

        vertices.addVertexWith2DPose(pose, qx0, qy0).setUv(lx0, ly0).setColor(color).setUv1(encW, encH).setUv2(uv2x, uv2y).setLineWidth(modeF);
        vertices.addVertexWith2DPose(pose, qx0, qy1).setUv(lx0, ly1).setColor(color).setUv1(encW, encH).setUv2(uv2x, uv2y).setLineWidth(modeF);
        vertices.addVertexWith2DPose(pose, qx1, qy1).setUv(lx1, ly1).setColor(color).setUv1(encW, encH).setUv2(uv2x, uv2y).setLineWidth(modeF);
        vertices.addVertexWith2DPose(pose, qx1, qy0).setUv(lx1, ly0).setColor(color).setUv1(encW, encH).setUv2(uv2x, uv2y).setLineWidth(modeF);
    }

    @Override
    public RenderPipeline pipeline() {
        return ClientRenderPipelines.GUI.pharosHud();
    }
}
