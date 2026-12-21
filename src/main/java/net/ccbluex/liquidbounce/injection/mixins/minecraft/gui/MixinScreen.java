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
package net.ccbluex.liquidbounce.injection.mixins.minecraft.gui;

import net.ccbluex.liquidbounce.LiquidBounce;
import net.ccbluex.liquidbounce.features.module.modules.player.cheststealer.features.FeatureSilentScreen;
import net.ccbluex.liquidbounce.additions.ScreenAddition;
import net.ccbluex.liquidbounce.features.module.modules.player.ModuleNoGui;
import net.ccbluex.liquidbounce.features.module.modules.player.flyshop.ModuleFlyShop;
import net.ccbluex.liquidbounce.features.module.modules.render.DoRender;
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleAntiBlind;
import net.ccbluex.liquidbounce.features.module.modules.render.moderngui.ModernGuiInterceptor;
import net.ccbluex.liquidbounce.utils.text.RunnableClickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Screen.class)
public abstract class MixinScreen implements ScreenAddition {

    @Final
    @Shadow
    protected Font font;
    @Shadow
    public int height;
    @Shadow
    public int width;

    @Shadow
    protected abstract <T extends GuiEventListener & Renderable> T addRenderableWidget(T drawableElement);

    @Final
    @Shadow
    @Nullable
    protected Minecraft minecraft;

    @Shadow
    private boolean initialized;

    /**
     * Runs after every vanilla screen finishes initialising.
     *
     * This used to start an async theme background load; with the web theme gone there is nothing to
     * do here, but the hook itself is part of the class contract: subclasses such as
     * {@code MixinLevelLoadingScreen} override it and call {@code super.init(ci)}, so removing the
     * method breaks their compilation (the browser-theme cleanup did exactly that once).
     */
    @Inject(method = "init()V", at = @At("TAIL"))
    protected void init(CallbackInfo ci) {
        // Intentionally empty: kept as the shared post-init hook for subclasses.
    }

    @Inject(method = "extractTransparentBackground", at = @At("HEAD"), cancellable = true)
    private void hookRenderInGameBackground(GuiGraphicsExtractor context, CallbackInfo ci) {
        if (!ModuleAntiBlind.canRender(DoRender.GUI_BACKGROUND)) {
            ci.cancel();
            return;
        }
        if (LiquidBounce.INSTANCE.isInitialized() &&
            ModernGuiInterceptor.onExtractTransparentBackground(context, (Screen) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
    private void lb$skipVanillaBgForWanderingEarth(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (LiquidBounce.INSTANCE.isInitialized()
            && (Object) this instanceof net.minecraft.client.gui.screens.worldselection.SelectWorldScreen
            && net.ccbluex.liquidbounce.ui.titlescreen.TitleBackgroundRenderer.INSTANCE.shouldUseShaderBackground()) {
            // Subtle dark translucent scrim keeps Singleplayer world list text crisp over the roaring Planetary Engine
            context.fill(0, 0, this.width, this.height, 0x66060A12);
            ci.cancel();
        }
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("HEAD"), cancellable = true)
    private void cancelRenderByChestStealer(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (LiquidBounce.INSTANCE.isInitialized() && (FeatureSilentScreen.INSTANCE.getShouldHide() || net.ccbluex.liquidbounce.features.module.modules.render.OpaiChestLoot.INSTANCE.isReplacing((Screen) (Object) this) ||
            ModuleNoGui.shouldHide((Screen) (Object) this) || ModuleFlyShop.INSTANCE.shouldHide((Screen) (Object) this))) {
            ci.cancel();
            return;
        }
        if (LiquidBounce.INSTANCE.isInitialized()) {
            ModernGuiInterceptor.onBeforeScreenExtract(context, (Screen) (Object) this);
        }
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("RETURN"))
    private void hookAfterScreenExtract(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (LiquidBounce.INSTANCE.isInitialized()) {
            ModernGuiInterceptor.onAfterScreenExtract(context);
        }
    }

    /**
     * Allows the execution of {@link RunnableClickEvent}.
     * (default branch in switch pattern matching)
     */
    @Inject(method = "defaultHandleClickEvent", at = @At(value = "INVOKE", target = "Lorg/slf4j/Logger;error(Ljava/lang/String;Ljava/lang/Object;)V", ordinal = 0, shift = At.Shift.BEFORE, remap = false), cancellable = true)
    private static void hookExecuteClickEvents(ClickEvent clickEvent, Minecraft client, Screen screenAfterRun, CallbackInfo ci) {
        if (clickEvent instanceof RunnableClickEvent runnableClickEvent) {
            runnableClickEvent.run();
            ci.cancel();
        }
    }

    @Unique
    @Override
    public boolean liquidbounce$screenInitialized() {
        return initialized;
    }
}
