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
 * Dual-texture Frosted Rain-on-Glass GUI element (`rain_glass.vsh` / `rain_glass.fsh`).
 * Samples the 4-pass Gaussian blurred backdrop (`Sampler0`) for frosted condensation and the
 * full-resolution sharp world snapshot (`Sampler1`) for refractive water droplets and wet wipe trails.
 */
public record RainGlassGuiElementRenderState(
    float x0,
    float y0,
    float x1,
    float y1,
    float radiusTL,
    float radiusTR,
    float radiusBR,
    float radiusBL,
    int colorTL,
    int colorTR,
    int colorBR,
    int colorBL,
    float layerOpacity,
    float timeSeconds,
    float rainDensity,
    float refractionStrength,
    float dropletScale,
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
        int encRadiiA = (encodeRadius(radiusTL, maxR) << 7) | encodeRadius(radiusTR, maxR);
        int encRadiiB = (encodeRadius(radiusBR, maxR) << 7) | encodeRadius(radiusBL, maxR);

        float halfW = width * 0.5F;
        float halfH = height * 0.5F;

        float normOp = Math.clamp(layerOpacity, 0.0F, 1.0F);
        float normRefract = Math.clamp(refractionStrength * 0.5F, 0.0F, 1.0F);
        float normScale = Math.clamp(dropletScale * 0.5F, 0.225F, 1.0F);
        float clampedDensity = Math.clamp(rainDensity, 0.0F, 1.6F);

        // 1. Soft dual-layer elevation shadow (vMode < 0.0)
        if (isVisible(shadowColor) && shadowSpread > 0.05F) {
            float pad = shadowSpread * 2.4F + 4.0F;
            emitQuad(
                vertices,
                x0 - pad, y0 - pad, x1 + pad, y1 + pad,
                -halfW - pad, -halfH - pad, halfW + pad, halfH + pad,
                shadowColor, shadowColor, shadowColor, shadowColor,
                encW, encH, encRadiiA, encRadiiB,
                timeSeconds, clampedDensity,
                normOp, normRefract, normScale,
                -shadowSpread
            );
        }

        // 2. Frosted Rain-on-Glass body (vMode == 1.0)
        emitQuad(
            vertices,
            x0, y0, x1, y1,
            -halfW, -halfH, halfW, halfH,
            colorTL, colorTR, colorBR, colorBL,
            encW, encH, encRadiiA, encRadiiB,
            timeSeconds, clampedDensity,
            normOp, normRefract, normScale,
            1.0F
        );

        // 3. Crisp delicate glass edge rim (vMode >= 100.0)
        if (isVisible(rimColor) && rimWidth > 0.05F) {
            emitQuad(
                vertices,
                x0, y0, x1, y1,
                -halfW, -halfH, halfW, halfH,
                rimColor, rimColor, rimColor, rimColor,
                encW, encH, encRadiiA, encRadiiB,
                timeSeconds, clampedDensity,
                normOp, normRefract, normScale,
                100.0F + rimWidth
            );
        }
    }

    private void emitQuad(
        VertexConsumer vertices,
        float vx0, float vy0, float vx1, float vy1,
        float lx0, float ly0, float lx1, float ly1,
        int cTL, int cTR, int cBR, int cBL,
        int encW, int encH, int encRadiiA, int encRadiiB,
        float timeSec, float density,
        float nx, float ny, float nz,
        float mode
    ) {
        vertices.addVertexWith2DPose(pose, vx0, vy0)
            .setUv(lx0, ly0)
            .setColor(cTL)
            .setUv1(encW, encH)
            .setUv2(encRadiiA, encRadiiB)
            .setUv3(timeSec, density)
            .setNormal(nx, ny, nz)
            .setLineWidth(mode);
        vertices.addVertexWith2DPose(pose, vx0, vy1)
            .setUv(lx0, ly1)
            .setColor(cBL)
            .setUv1(encW, encH)
            .setUv2(encRadiiA, encRadiiB)
            .setUv3(timeSec, density)
            .setNormal(nx, ny, nz)
            .setLineWidth(mode);
        vertices.addVertexWith2DPose(pose, vx1, vy1)
            .setUv(lx1, ly1)
            .setColor(cBR)
            .setUv1(encW, encH)
            .setUv2(encRadiiA, encRadiiB)
            .setUv3(timeSec, density)
            .setNormal(nx, ny, nz)
            .setLineWidth(mode);
        vertices.addVertexWith2DPose(pose, vx1, vy0)
            .setUv(lx1, ly0)
            .setColor(cTR)
            .setUv1(encW, encH)
            .setUv2(encRadiiA, encRadiiB)
            .setUv3(timeSec, density)
            .setNormal(nx, ny, nz)
            .setLineWidth(mode);
    }

    @Override
    public RenderPipeline pipeline() {
        return ClientRenderPipelines.GUI.rainGlass();
    }

    private static int encodeSize(float size) {
        return Math.clamp(Math.round(size * 8.0F), 1, 32767);
    }

    private static int encodeRadius(float radius, float maxRadius) {
        float clamped = Math.clamp(radius, 0.0F, Math.min(maxRadius, 63.5F));
        return Math.clamp(Math.round(clamped * 2.0F), 0, 127);
    }

    private static boolean isVisible(int argb) {
        return (argb >>> 24) != 0;
    }
}
