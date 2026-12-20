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

package net.ccbluex.liquidbounce.injection.mixins.minecraft.item;

import com.mojang.blaze3d.vertex.PoseStack;
import net.ccbluex.liquidbounce.features.module.modules.render.cs2knife.ModuleCs2Knife;
import net.ccbluex.liquidbounce.features.module.modules.render.deltaknife.ModuleDeltaKnife;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FirstPersonHandsAndItemsRenderer.class)
public abstract class MixinCs2KnifeFirstPerson {

    @Inject(method = "submitHandsWithItems", at = @At("HEAD"), cancellable = true)
    private void cs2Knife$submitHands(
        float partialTicks,
        PoseStack poseStack,
        SubmitNodeCollector submitNodeCollector,
        PlayerRenderState playerState,
        FirstPersonHandsAndItemsRenderState state,
        CallbackInfo ci
    ) {
        if (ModuleDeltaKnife.renderFirstPerson(poseStack, submitNodeCollector, playerState, state)) {
            if (ModuleDeltaKnife.shouldSuppressVanillaOffhand(state)) {
                ci.cancel();
            }
            return;
        }
        if (ModuleCs2Knife.renderFirstPerson(poseStack, submitNodeCollector, playerState, state)) {
            if (ModuleCs2Knife.shouldSuppressVanillaOffhand(state)) {
                ci.cancel();
            }
        }
    }

    @Inject(method = "submitArmWithItem", at = @At("HEAD"), cancellable = true)
    private void cs2Knife$suppressMainHand(
        PlayerRenderState playerState,
        FirstPersonHandsAndItemsRenderState state,
        float partialTicks,
        float xRot,
        InteractionHand hand,
        float attack,
        ItemStack itemStack,
        float inverseArmHeight,
        PoseStack poseStack,
        SubmitNodeCollector submitNodeCollector,
        int lightCoords,
        CallbackInfo ci
    ) {
        if (hand == InteractionHand.MAIN_HAND && !state.isScoping) {
            if (ModuleDeltaKnife.INSTANCE.getRunning() && ModuleDeltaKnife.INSTANCE.matchesItem(itemStack)) {
                ci.cancel();
                return;
            }
            if (ModuleCs2Knife.INSTANCE.getRunning() && ModuleCs2Knife.INSTANCE.matchesItem(itemStack)) {
                ci.cancel();
            }
        }
    }
}
