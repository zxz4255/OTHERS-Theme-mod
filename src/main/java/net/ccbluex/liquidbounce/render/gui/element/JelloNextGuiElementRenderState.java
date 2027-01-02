/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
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
 * GPU-accelerated MoonShadowRenderer exterior-cutout shadow/bloom, Win11 Fluent Acrylic frosted glass,
 * and 5-style procedural fluid material primitive (`jello_next_ui.vsh` / `jello_next_ui.fsh`).
 */
public record JelloNextGuiElementRenderState(
    float x0,
    float y0,
    float x1,
    float y1,
    float pad,
    int uv2x,
    int uv2y,
    float lineWidthMode,
    int color,
    boolean texturedBackdrop,
    TextureSetup textureSetup,
    Matrix3x2f pose,
    @Nullable ScreenRectangle scissorArea,
    @Nullable ScreenRectangle bounds
) implements PoseReusableGuiElementRenderState {

    public static final int MODE_SHADOW = 0;
    public static final int MODE_BLOOM = 1;
    public static final int MODE_ACRYLIC_GLASS = 2;

    public static int packRgb555(int rgb) {
        int r = Math.clamp(Math.round(((rgb >> 16) & 0xFF) * (31.0F / 255.0F)), 0, 31);
        int g = Math.clamp(Math.round(((rgb >> 8) & 0xFF) * (31.0F / 255.0F)), 0, 31);
        int b = Math.clamp(Math.round((rgb & 0xFF) * (31.0F / 255.0F)), 0, 31);
        return (r << 10) | (g << 5) | b;
    }

    public static int packStandardUv2X(float radius, float maxRadius, float paramA01) {
        int encR = Math.clamp(Math.round(Math.min(radius, maxRadius) * 2.0F), 0, 127);
        int encA = Math.clamp(Math.round(paramA01 * 255.0F), 0, 255);
        return (encR << 8) | encA;
    }

    public static int packStandardUv2Y(float paramB01, float paramC01) {
        int encB = Math.clamp(Math.round(paramB01 * 127.0F), 0, 127);
        int encC = Math.clamp(Math.round(paramC01 * 255.0F), 0, 255);
        return (encB << 8) | encC;
    }

    public static int packFluidMeta(float radius, float maxRadius, int fluidStyle, boolean textSafe, float seed01) {
        int encR = Math.clamp(Math.round(Math.min(radius, maxRadius) * 2.0F), 0, 127);
        int style = Math.clamp(fluidStyle, 0, 7);
        int ts = textSafe ? 1 : 0;
        int seed = Math.clamp(Math.round((seed01 - (float) Math.floor(seed01)) * 15.0F), 0, 15);
        return (encR << 8) | (style << 5) | (ts << 4) | seed;
    }

    private static int encodeOverdriveAlpha(int rgbColor, float totalAlpha) {
        int a = Math.clamp(Math.round((Math.clamp(totalAlpha, 0.0F, 2.25F) / 2.25F) * 255.0F), 0, 255);
        return (a << 24) | (rgbColor & 0x00FFFFFF);
    }

    public static JelloNextGuiElementRenderState shadow(
        float x,
        float y,
        float w,
        float h,
        float radius,
        float spread,
        float offY,
        int shadowRgb,
        float totalAlpha,
        boolean exteriorCutout,
        Matrix3x2f pose,
        @Nullable ScreenRectangle scissorArea,
        @Nullable ScreenRectangle bounds
    ) {
        float maxR = 0.5F * Math.min(w, h);
        float s = Math.clamp(spread, 0.8F, 44.0F);
        float oy = Math.clamp(offY, -12.0F, 12.0F);
        int u2x = packStandardUv2X(radius, maxR, s / 44.0F);
        int u2y = packStandardUv2Y((oy + 12.0F) / 24.0F, exteriorCutout ? 1.0F : 0.0F);
        float pad = s * 2.15F + Math.abs(oy) + 2.0F;
        int col = encodeOverdriveAlpha(shadowRgb, totalAlpha);
        return new JelloNextGuiElementRenderState(
            x, y, x + w, y + h, pad, u2x, u2y, MODE_SHADOW, col,
            false, TextureSetup.noTexture(), pose, scissorArea, bounds
        );
    }

    public static JelloNextGuiElementRenderState bloom(
        float x,
        float y,
        float w,
        float h,
        float radius,
        float spread,
        int bloomRgb,
        float totalAlpha,
        boolean exteriorCutout,
        Matrix3x2f pose,
        @Nullable ScreenRectangle scissorArea,
        @Nullable ScreenRectangle bounds
    ) {
        float maxR = 0.5F * Math.min(w, h);
        float s = Math.clamp(spread, 0.8F, 44.0F);
        int u2x = packStandardUv2X(radius, maxR, s / 44.0F);
        int u2y = packStandardUv2Y(0.5F, exteriorCutout ? 1.0F : 0.0F);
        float pad = s * 2.15F + 2.0F;
        int col = encodeOverdriveAlpha(bloomRgb, totalAlpha);
        return new JelloNextGuiElementRenderState(
            x, y, x + w, y + h, pad, u2x, u2y, MODE_BLOOM, col,
            false, TextureSetup.noTexture(), pose, scissorArea, bounds
        );
    }

    public static JelloNextGuiElementRenderState acrylicGlass(
        float x,
        float y,
        float w,
        float h,
        float radius,
        int fillArgb,
        float blurMix,
        float panelVis,
        @Nullable TextureSetup backdropTexture,
        Matrix3x2f pose,
        @Nullable ScreenRectangle scissorArea,
        @Nullable ScreenRectangle bounds
    ) {
        float maxR = 0.5F * Math.min(w, h);
        boolean hasTex = backdropTexture != null && blurMix > 0.02F;
        int u2x = packStandardUv2X(radius, maxR, hasTex ? Math.clamp(blurMix, 0.0F, 1.0F) : 0.0F);
        int u2y = packStandardUv2Y(Math.clamp(panelVis, 0.0F, 1.0F), 0.0F);
        return new JelloNextGuiElementRenderState(
            x, y, x + w, y + h, 1.5F, u2x, u2y, MODE_ACRYLIC_GLASS, fillArgb,
            hasTex, hasTex ? backdropTexture : TextureSetup.noTexture(), pose, scissorArea, bounds
        );
    }

    public static JelloNextGuiElementRenderState fluid(
        float x,
        float y,
        float w,
        float h,
        float radius,
        int smokeAArgb,
        int smokeCRgb,
        int fluidStyle,
        boolean textSafe,
        float seed01,
        float timeSec,
        Matrix3x2f pose,
        @Nullable ScreenRectangle scissorArea,
        @Nullable ScreenRectangle bounds
    ) {
        float maxR = 0.5F * Math.min(w, h);
        int u2x = packRgb555(smokeCRgb);
        int u2y = packFluidMeta(radius, maxR, fluidStyle, textSafe, seed01);
        float wrappedTime = timeSec - (float) Math.floor(timeSec / 3600.0F) * 3600.0F;
        return new JelloNextGuiElementRenderState(
            x, y, x + w, y + h, 1.5F, u2x, u2y, 10.0F + wrappedTime, smokeAArgb,
            false, TextureSetup.noTexture(), pose, scissorArea, bounds
        );
    }

    @Override
    public void buildVertices(VertexConsumer vertices) {
        float width = x1 - x0;
        float height = y1 - y0;
        if (width <= 0.0F || height <= 0.0F || ((color >>> 24) & 0xFF) == 0) {
            return;
        }

        int encW = Math.clamp(Math.round(width * 8.0F), 1, 32767);
        int encH = Math.clamp(Math.round(height * 8.0F), 1, 32767);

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

        vertices.addVertexWith2DPose(pose, qx0, qy0).setUv(lx0, ly0).setColor(color).setUv1(encW, encH).setUv2(uv2x, uv2y).setLineWidth(lineWidthMode);
        vertices.addVertexWith2DPose(pose, qx0, qy1).setUv(lx0, ly1).setColor(color).setUv1(encW, encH).setUv2(uv2x, uv2y).setLineWidth(lineWidthMode);
        vertices.addVertexWith2DPose(pose, qx1, qy1).setUv(lx1, ly1).setColor(color).setUv1(encW, encH).setUv2(uv2x, uv2y).setLineWidth(lineWidthMode);
        vertices.addVertexWith2DPose(pose, qx1, qy0).setUv(lx1, ly0).setColor(color).setUv1(encW, encH).setUv2(uv2x, uv2y).setLineWidth(lineWidthMode);
    }

    @Override
    public RenderPipeline pipeline() {
        return texturedBackdrop ? ClientRenderPipelines.GUI.jelloNextUi() : ClientRenderPipelines.GUI.jelloNextUiSolid();
    }
}
