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
 * Live-color-adjustable frosted glass ClickGUI panel renderer driven by `centric_panel.fsh`:
 * renders outer ambient drop shadow, exact rounded-corner SDF body tinted by `tintColor`,
 * dual-source ambient glow driven by `glowColor` / `glowStrength`, and 1px frosted bevel sheen.
 */
public record CentricPanelGuiElementRenderState(
    float x0,
    float y0,
    float x1,
    float y1,
    float radius,
    int tintColor,
    float layerOpacity,
    float worldBleed,
    int glowColor,
    float glowStrength,
    int rimColor,
    float rimWidth,
    int shadowColor,
    float shadowSpread,
    TextureSetup textureSetup,
    Matrix3x2f pose,
    @Nullable ScreenRectangle scissorArea,
    @Nullable ScreenRectangle bounds
) implements PoseReusableGuiElementRenderState {

    @Override
    public void buildVertices(VertexConsumer vertices) {
        float width = x1 - x0;
        float height = y1 - y0;
        if (width <= 0.0F || height <= 0.0F || layerOpacity <= 0.004F) {
            return;
        }

        int encW = encodeSize(width);
        int encH = encodeSize(height);
        float maxR = Math.min(width, height) * 0.5F;
        int encR = encodeRadius(radius, maxR);
        int encRadii = (encR << 7) | encR;

        float halfW = width * 0.5F;
        float halfH = height * 0.5F;

        // 1. Multi-layer ambient outer drop shadow + contact shadow (vMode < 0.0)
        if (((shadowColor >>> 24) & 0xFF) > 0 && shadowSpread > 0.1F) {
            float pad = shadowSpread * 2.6F + 6.0F;
            emitQuad(
                vertices,
                x0 - pad, y0 - pad, x1 + pad, y1 + pad,
                -halfW - pad, -halfH - pad, halfW + pad, halfH + pad,
                shadowColor, encW, encH, encRadii,
                -shadowSpread
            );
        }

        // 2. Frosted glass body tinted by `tintColor` (vMode in 1..65)
        int opacityBucket = Math.clamp(Math.round(layerOpacity * 64.0F), 1, 64);
        float bleedFrac = Math.clamp(worldBleed, 0.0F, 0.92F);
        emitQuad(
            vertices,
            x0, y0, x1, y1,
            -halfW, -halfH, halfW, halfH,
            tintColor, encW, encH, encRadii,
            (float) opacityBucket + bleedFrac
        );

        // 3. Dual-source ambient internal glow tinted by `glowColor` (vMode >= 200.0)
        if (glowStrength > 0.01F) {
            int effGlow = (Math.clamp(Math.round(layerOpacity * 255.0F), 0, 255) << 24) | (glowColor & 0x00FFFFFF);
            emitQuad(
                vertices,
                x0, y0, x1, y1,
                -halfW, -halfH, halfW, halfH,
                effGlow, encW, encH, encRadii,
                200.0F + Math.clamp(glowStrength, 0.0F, 2.5F)
            );
        }

        // 4. Delicate 1px frosted glass bevel catchlight (vMode in 100..199)
        if (((rimColor >>> 24) & 0xFF) > 0 && rimWidth > 0.05F) {
            emitQuad(
                vertices,
                x0, y0, x1, y1,
                -halfW, -halfH, halfW, halfH,
                rimColor, encW, encH, encRadii,
                100.0F + rimWidth
            );
        }
    }

    private void emitQuad(
        VertexConsumer vertices,
        float vx0, float vy0, float vx1, float vy1,
        float lx0, float ly0, float lx1, float ly1,
        int color, int encW, int encH, int encRadii,
        float mode
    ) {
        vertices.addVertexWith2DPose(pose, vx0, vy0)
            .setUv(lx0, ly0).setColor(color).setUv1(encW, encH).setUv2(encRadii, encRadii).setLineWidth(mode);
        vertices.addVertexWith2DPose(pose, vx0, vy1)
            .setUv(lx0, ly1).setColor(color).setUv1(encW, encH).setUv2(encRadii, encRadii).setLineWidth(mode);
        vertices.addVertexWith2DPose(pose, vx1, vy1)
            .setUv(lx1, ly1).setColor(color).setUv1(encW, encH).setUv2(encRadii, encRadii).setLineWidth(mode);
        vertices.addVertexWith2DPose(pose, vx1, vy0)
            .setUv(lx1, ly0).setColor(color).setUv1(encW, encH).setUv2(encRadii, encRadii).setLineWidth(mode);
    }

    @Override
    public RenderPipeline pipeline() {
        return ClientRenderPipelines.GUI.centricPanel();
    }

    private static int encodeSize(float px) {
        return Math.clamp(Math.round(px * 8.0F), 1, 32767);
    }

    private static int encodeRadius(float r, float maxR) {
        return Math.clamp(Math.round(Math.min(Math.max(r, 0.0F), maxR) * 2.0F), 0, 127);
    }
}
