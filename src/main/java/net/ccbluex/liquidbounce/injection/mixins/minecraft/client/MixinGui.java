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

package net.ccbluex.liquidbounce.injection.mixins.minecraft.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import net.ccbluex.liquidbounce.LiquidBounce;
import net.ccbluex.liquidbounce.features.module.modules.player.cheststealer.features.FeatureSilentScreen;
import net.ccbluex.liquidbounce.utils.input.AndroidGuiCursor;
import net.ccbluex.liquidbounce.event.EventManager;
import net.ccbluex.liquidbounce.event.events.ScreenEvent;
import net.ccbluex.liquidbounce.event.events.ScreenRenderEvent;
import net.ccbluex.liquidbounce.features.module.modules.movement.inventorymove.ModuleInventoryMove;
import net.ccbluex.liquidbounce.features.module.modules.player.ModuleNoGui;
import net.ccbluex.liquidbounce.features.module.modules.player.flyshop.ModuleFlyShop;
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleHelloScreen;
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleTitleScreen;
import net.ccbluex.liquidbounce.features.module.modules.render.moderngui.ModernGuiInterceptor;
import net.ccbluex.liquidbounce.ui.titlescreen.LiquidBounceMultiplayerScreen;
import net.ccbluex.liquidbounce.ui.titlescreen.LiquidBounceTitleScreen;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public abstract class MixinGui {

    @Shadow
    public abstract void setScreen(@Nullable Screen screen);

    @Shadow
    public abstract @Nullable Screen screen();

    /**
     * Fixes recursive screen opening,
     * this is usually caused by another mod such as Lunar Client.
     * Can also happen when opening a screen during [ScreenEvent].
     */
    @Unique
    private static final ScopedValue<Void> RECURSIVE_SCREEN_OPENING = ScopedValue.newInstance();

    /**
     * Handle opening screens
     *
     * @param screen       to be opened (null = no screen at all)
     * @param callbackInfo callback
     */
    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void hookScreen(@Nullable Screen screen, CallbackInfo callbackInfo) {
        if (RECURSIVE_SCREEN_OPENING.isBound()) {
            return;
        }

        var event = ScopedValue.where(RECURSIVE_SCREEN_OPENING, null)
            .call(() -> EventManager.INSTANCE.callEvent(new ScreenEvent(screen)));

        if (event.isCancelled()) {
            callbackInfo.cancel();
            return;
        }

        // Who need this GUI?
        if (screen instanceof AccessibilityOnboardingScreen) {
            callbackInfo.cancel();
            this.setScreen(new TitleScreen(true));
            return;
        }

        if (LiquidBounce.INSTANCE.isInitialized() && ModuleTitleScreen.INSTANCE.getActive()) {
            if (screen instanceof TitleScreen) {
                callbackInfo.cancel();
                this.setScreen(ModuleTitleScreen.INSTANCE.getLayoutStyle() == ModuleTitleScreen.LayoutStyle.JELLO
                    ? new net.ccbluex.liquidbounce.ui.jello.JelloTitleScreen()
                    : new LiquidBounceTitleScreen());
                return;
            }
            if (screen instanceof JoinMultiplayerScreen && ModuleTitleScreen.INSTANCE.getReplaceMultiplayer()) {
                callbackInfo.cancel();
                var back = ModuleTitleScreen.INSTANCE.getLayoutStyle() == ModuleTitleScreen.LayoutStyle.JELLO
                    ? new net.ccbluex.liquidbounce.ui.jello.JelloTitleScreen()
                    : new LiquidBounceTitleScreen();
                this.setScreen(new LiquidBounceMultiplayerScreen(back));
            }
        }
    }

    @WrapWithCondition(method = "setScreen", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/MouseHandler;releaseMouse()V"))
    private boolean cancelScreenMouseForChestStealer(MouseHandler instance) {
        // Allows rotation.
        return !LiquidBounce.INSTANCE.isInitialized() ||
            !ModuleNoGui.isHidingCurrentScreen() &&
            !ModuleFlyShop.INSTANCE.shouldHide(this.screen()) &&
            (!FeatureSilentScreen.INSTANCE.getShouldHide() || FeatureSilentScreen.INSTANCE.getUnlockCursor());
    }

    @Inject(method = "setScreen", at = @At("RETURN"))
    private void lb$showAndroidCursorAfterScreenChange(@Nullable Screen screen, CallbackInfo ci) {
        AndroidGuiCursor.enforce(net.minecraft.client.Minecraft.getInstance());
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void hookBeginGuiExtract(DeltaTracker deltaTracker, boolean shouldRenderLevel, boolean resourcesLoaded, CallbackInfo ci) {
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        AndroidGuiCursor.enforce(minecraft);
        if (LiquidBounce.INSTANCE.isInitialized()) {
            if (ModuleTitleScreen.INSTANCE.getActive() && minecraft.gui.screen() instanceof TitleScreen) {
                minecraft.execute(() -> {
                    if (ModuleTitleScreen.INSTANCE.getActive() && minecraft.gui.screen() instanceof TitleScreen) {
                        minecraft.gui.setScreen(ModuleTitleScreen.INSTANCE.getLayoutStyle() == ModuleTitleScreen.LayoutStyle.JELLO
                            ? new net.ccbluex.liquidbounce.ui.jello.JelloTitleScreen()
                            : new LiquidBounceTitleScreen());
                    }
                });
            }
            ModernGuiInterceptor.onBeginGuiExtract();
        }
    }

    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void hookEndGuiExtract(DeltaTracker deltaTracker, boolean shouldRenderLevel, boolean resourcesLoaded, CallbackInfo ci) {
        if (LiquidBounce.INSTANCE.isInitialized()) {
            ModernGuiInterceptor.onEndGuiExtract();
        }
    }

    /**
     * Hook screen render event
     */
    @Inject(method = "extractRenderState", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/gui/screens/Screen;extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
        shift = At.Shift.AFTER))
    public void hookScreenRender(DeltaTracker deltaTracker, boolean shouldRenderLevel, boolean resourcesLoaded,
        CallbackInfo ci, @Local(name = "graphics") GuiGraphicsExtractor graphics) {
        if (LiquidBounce.INSTANCE.isInitialized()) {
            ModuleHelloScreen.renderTitleOverlay(graphics);
        }
        EventManager.INSTANCE.callEvent(new ScreenRenderEvent(graphics, deltaTracker.getGameTimeDeltaPartialTick(false)));
    }

    @WrapWithCondition(method = "setScreen", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;releaseAll()V"))
    private boolean cancelSetScreenInventoryMoveUnpressAll() {
        return !ModuleInventoryMove.INSTANCE.getRunning() &&
            !(LiquidBounce.INSTANCE.isInitialized() && ModuleFlyShop.INSTANCE.allowsGameInput(this.screen()));
    }

    @Inject(method = "setScreen", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/Screen;init(II)V", shift = At.Shift.AFTER))
    private void injectSetScreenInventoryMoveUnpress(Screen screen, CallbackInfo ci) {
        if (LiquidBounce.INSTANCE.isInitialized() && ModuleFlyShop.INSTANCE.allowsGameInput(screen)) {
            return;
        }
        if (ModuleInventoryMove.INSTANCE.getRunning()) {
            for (KeyMapping km : KeyMapping.ALL.values()) {
                if (ModuleInventoryMove.shouldHandleInputs(km, screen)) continue;

                km.release();
            }
        }
    }

}
