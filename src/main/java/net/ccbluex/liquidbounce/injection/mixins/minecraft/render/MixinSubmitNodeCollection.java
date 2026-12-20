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
package net.ccbluex.liquidbounce.injection.mixins.minecraft.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.ccbluex.liquidbounce.common.StorageEspOutlineContext;
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleChams;
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleHitAfterimage;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.phase.SimpleFeatureRenderPhase;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.world.item.ItemDisplayContext;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SubmitNodeCollection.class)
public abstract class MixinSubmitNodeCollection {

    @Shadow
    @Final
    public SimpleFeatureRenderPhase outline;

    @Shadow
    private static @Nullable RenderType getOutlineRenderType(RenderType renderType) {
        throw new AssertionError();
    }

    @ModifyVariable(method = "submitModel", at = @At("HEAD"), argsOnly = true, name = "outlineColor")
    private int injectStorageEspGlowOutlineColor(int outlineColor) {
        int storageEspOutlineColor = StorageEspOutlineContext.getOutlineColor();
        return outlineColor == 0 && storageEspOutlineColor != 0 ? storageEspOutlineColor : outlineColor;
    }

    /**
     * Captures the entity submission into the chams storage and removes it from the vanilla
     * submit node storage, so the entity only appears on the chams render target.
     * Preserves outline submission when {@code outlineColor != 0} so Glow ESP still renders.
     */
    @Inject(method = "submitModel", at = @At("HEAD"), cancellable = true)
    private <S> void captureChamsModel(
        Model<? super S> model,
        S state,
        PoseStack poseStack,
        RenderType renderType,
        int lightCoords,
        int overlayCoords,
        int tintedColor,
        UvMapping uvMapping,
        int outlineColor,
        CallbackInfo ci
    ) {
        if (ModuleHitAfterimage.INSTANCE.captureModel(
            model, state, poseStack, lightCoords, overlayCoords, uvMapping
        )) {
            ci.cancel();
            return;
        }
        if (ModuleChams.INSTANCE.captureModel(
            model, state, poseStack, renderType, lightCoords, overlayCoords, tintedColor, uvMapping, outlineColor
        )) {
            if (outlineColor != 0) {
                RenderType outlineRenderType = getOutlineRenderType(renderType);
                if (outlineRenderType != null) {
                    this.outline.submit(new ModelFeatureRenderer.Submit<>(
                        outlineRenderType,
                        poseStack.last().copy(),
                        model,
                        state,
                        0xF000F0,
                        OverlayTexture.NO_OVERLAY,
                        outlineColor,
                        uvMapping,
                        null
                    ));
                }
            }
            ci.cancel();
        }
    }

    /**
     * Captures the item submission into the chams storage and removes it from the vanilla
     * submit node storage, so the item only appears on the chams render target.
     */
    @Inject(method = "submitItem", at = @At("HEAD"), cancellable = true)
    private void captureChamsItem(
        PoseStack poseStack,
        ItemDisplayContext displayContext,
        int lightCoords,
        int overlayCoords,
        int outlineColor,
        int[] tintLayers,
        ItemQuads quads,
        ItemStackRenderState.FoilType foilType,
        CallbackInfo ci
    ) {
        if (ModuleHitAfterimage.INSTANCE.isCapturingSnapshot()) {
            ci.cancel();
            return;
        }
        if (ModuleChams.INSTANCE.captureItem(
            poseStack, displayContext, lightCoords, overlayCoords, outlineColor, tintLayers, quads, foilType
        )) {
            ci.cancel();
        }
    }

}
