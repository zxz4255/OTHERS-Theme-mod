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

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReceiver;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.ccbluex.liquidbounce.LiquidBounce;
import net.ccbluex.liquidbounce.event.EventManager;
import net.ccbluex.liquidbounce.event.events.OverlayMessageEvent;
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent;
import net.ccbluex.liquidbounce.event.events.PerspectiveEvent;
import net.ccbluex.liquidbounce.features.module.modules.combat.ModuleSwordBlock;
import net.ccbluex.liquidbounce.features.module.modules.player.ModuleReach;
import net.ccbluex.liquidbounce.features.module.modules.render.DoRender;
import net.ccbluex.liquidbounce.features.module.modules.render.HudComponentScaling;
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleAntiBlind;
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleFreeCam;
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleHud;
import net.ccbluex.liquidbounce.features.module.modules.render.crosshair.ModuleCrosshair;
import net.ccbluex.liquidbounce.features.module.modules.render.moderngui.HudRegion;
import net.ccbluex.liquidbounce.features.module.modules.render.moderngui.ModernGuiInterceptor;
import net.ccbluex.liquidbounce.ui.hud.HudComponentManager;
import net.ccbluex.liquidbounce.ui.hud.HudComponentTweak;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.spectator.SpectatorGui;
import net.minecraft.client.gui.contextualbar.ContextualBar;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
public abstract class MixinHud {

    @Final
    @Shadow
    private static Identifier POWDER_SNOW_OUTLINE_LOCATION;

    @WrapMethod(method = "extractScoreboardSidebar")
    private void liquidbounce$scaleScoreboardSidebar(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        if (LiquidBounce.INSTANCE.isInitialized()
            && net.ccbluex.liquidbounce.features.module.modules.render.jellonext.ModuleJelloNextHud.shouldSuppressVanillaScoreboard()) {
            return;
        }
        float scale = ModuleHud.INSTANCE.getScoreboardScale();
        boolean modernGui = LiquidBounce.INSTANCE.isInitialized()
            && net.ccbluex.liquidbounce.features.module.modules.render.moderngui.ModuleModernGui.INSTANCE.getRunning();
        if (!modernGui && scale == 1.0F) {
            original.call(graphics, deltaTracker);
            return;
        }
        Runnable run = () -> HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth(), 0.0F,
            () -> original.call(graphics, deltaTracker));
        if (modernGui) {
            ModernGuiInterceptor.withRegion(HudRegion.SCOREBOARD, run);
        } else {
            run.run();
        }
    }

    @WrapMethod(method = "extractTabList")
    private void liquidbounce$scaleTabList(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        float scale = ModuleHud.INSTANCE.getPlayerListScale();
        boolean modernGui = LiquidBounce.INSTANCE.isInitialized()
            && net.ccbluex.liquidbounce.features.module.modules.render.moderngui.ModuleModernGui.INSTANCE.getRunning();
        if (!modernGui && scale == 1.0F) {
            original.call(graphics, deltaTracker);
            return;
        }
        Runnable run = () -> HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth() / 2.0F, 0.0F,
            () -> original.call(graphics, deltaTracker));
        if (modernGui) {
            ModernGuiInterceptor.withRegion(HudRegion.TAB_LIST, run);
        } else {
            run.run();
        }
    }

    @WrapMethod(method = "extractBossOverlay")
    private void liquidbounce$scaleBossBar(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        float scale = ModuleHud.INSTANCE.getBossBarScale();
        boolean modernGui = LiquidBounce.INSTANCE.isInitialized()
            && net.ccbluex.liquidbounce.features.module.modules.render.moderngui.ModuleModernGui.INSTANCE.getRunning();
        if (!modernGui && scale == 1.0F) {
            original.call(graphics, deltaTracker);
            return;
        }
        Runnable run = () -> HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth() / 2.0F, 0.0F,
            () -> original.call(graphics, deltaTracker));
        if (modernGui) {
            ModernGuiInterceptor.withRegion(HudRegion.BOSS_BAR, run);
        } else {
            run.run();
        }
    }

    @WrapMethod(method = "extractEffects")
    private void liquidbounce$scaleStatusEffects(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        if (LiquidBounce.INSTANCE.isInitialized()
            && net.ccbluex.liquidbounce.features.module.modules.render.jellonext.ModuleJelloNextHud.shouldSuppressVanillaEffects()) {
            return;
        }
        float scale = ModuleHud.INSTANCE.getStatusEffectsScale();
        boolean modernGui = LiquidBounce.INSTANCE.isInitialized()
            && net.ccbluex.liquidbounce.features.module.modules.render.moderngui.ModuleModernGui.INSTANCE.getRunning();
        if (!modernGui && scale == 1.0F) {
            original.call(graphics, deltaTracker);
            return;
        }
        Runnable run = () -> HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth(), 0.0F,
            () -> original.call(graphics, deltaTracker));
        if (modernGui) {
            ModernGuiInterceptor.withRegion(HudRegion.STATUS_EFFECTS, run);
        } else {
            run.run();
        }
    }

    @WrapMethod(method = "extractCrosshair")
    private void liquidbounce$scaleCrosshair(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        float scale = ModuleHud.INSTANCE.getCrosshairScale();
        if (scale == 1.0F) {
            original.call(graphics, deltaTracker);
            return;
        }
        HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth() / 2.0F, graphics.guiHeight() / 2.0F,
            () -> original.call(graphics, deltaTracker));
    }

    @WrapMethod(method = "extractItemHotbar")
    private void liquidbounce$scaleHotbar(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        float scale = ModuleHud.INSTANCE.getHotbarScale();
        boolean modernGui = LiquidBounce.INSTANCE.isInitialized()
            && net.ccbluex.liquidbounce.features.module.modules.render.moderngui.ModuleModernGui.INSTANCE.getRunning();
        if (!modernGui && scale == 1.0F) {
            original.call(graphics, deltaTracker);
            return;
        }
        Runnable run = () -> HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth() / 2.0F, graphics.guiHeight(),
            () -> original.call(graphics, deltaTracker));
        if (modernGui) {
            ModernGuiInterceptor.withRegion(HudRegion.HOTBAR, run);
        } else {
            run.run();
        }
    }

    @WrapOperation(
        method = "extractHotbarAndDecorations",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/spectator/SpectatorGui;extractHotbar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V")
    )
    private void liquidbounce$scaleSpectatorHotbar(SpectatorGui instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
        float scale = ModuleHud.INSTANCE.getHotbarScale();
        if (scale == 1.0F) {
            original.call(instance, graphics);
            return;
        }
        HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth() / 2.0F, graphics.guiHeight(),
            () -> original.call(instance, graphics));
    }

    @WrapMethod(method = "extractPlayerHealth")
    private void liquidbounce$scaleStatusBars(GuiGraphicsExtractor graphics, Operation<Void> original) {
        float scale = ModuleHud.INSTANCE.getStatusBarScale();
        if (scale == 1.0F) {
            original.call(graphics);
            return;
        }
        HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth() / 2.0F, graphics.guiHeight(),
            () -> original.call(graphics));
    }

    @WrapMethod(method = "extractVehicleHealth")
    private void liquidbounce$scaleVehicleHealth(GuiGraphicsExtractor graphics, Operation<Void> original) {
        float scale = ModuleHud.INSTANCE.getStatusBarScale();
        if (scale == 1.0F) {
            original.call(graphics);
            return;
        }
        HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth() / 2.0F, graphics.guiHeight(),
            () -> original.call(graphics));
    }

    @WrapOperation(
        method = "extractHotbarAndDecorations",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V")
    )
    private void liquidbounce$scaleContextualBarBackground(ContextualBar instance, GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        float scale = ModuleHud.INSTANCE.getContextualBarScale();
        if (scale == 1.0F) {
            original.call(instance, graphics, deltaTracker);
            return;
        }
        HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth() / 2.0F, graphics.guiHeight(),
            () -> original.call(instance, graphics, deltaTracker));
    }

    @WrapOperation(
        method = "extractHotbarAndDecorations",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractExperienceLevel(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;I)V")
    )
    private void liquidbounce$scaleExperienceLevel(GuiGraphicsExtractor graphics, Font font, int experienceLevel, Operation<Void> original) {
        float scale = ModuleHud.INSTANCE.getContextualBarScale();
        if (scale == 1.0F) {
            original.call(graphics, font, experienceLevel);
            return;
        }
        HudComponentScaling.withAnchor(graphics, scale, graphics.guiWidth() / 2.0F, graphics.guiHeight(),
            () -> original.call(graphics, font, experienceLevel));
    }

    @WrapOperation(
        method = "extractHotbarAndDecorations",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V")
    )
    private void liquidbounce$scaleContextualBar(ContextualBar instance, GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        HudComponentScaling.withAnchor(graphics, ModuleHud.INSTANCE.getContextualBarScale(), graphics.guiWidth() / 2.0F, graphics.guiHeight(),
            () -> original.call(instance, graphics, deltaTracker));
    }

    @WrapMethod(method = "extractSelectedItemName")
    private void liquidbounce$scaleSelectedItemName(GuiGraphicsExtractor graphics, Operation<Void> original) {
        HudComponentScaling.withAnchor(graphics, ModuleHud.INSTANCE.getSelectedItemScale(), graphics.guiWidth() / 2.0F, graphics.guiHeight() - 59.0F,
            () -> original.call(graphics));
    }

    @WrapMethod(method = "extractChat")
    private void liquidbounce$scaleChat(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        Runnable run = () -> HudComponentScaling.withAnchor(graphics, ModuleHud.INSTANCE.getChatScale(), 0.0F, graphics.guiHeight(),
            () -> original.call(graphics, deltaTracker));
        if (LiquidBounce.INSTANCE.isInitialized()) {
            ModernGuiInterceptor.withRegion(HudRegion.CHAT, run);
        } else {
            run.run();
        }
    }

    @WrapMethod(method = "extractTitle")
    private void liquidbounce$scaleTitle(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        HudComponentScaling.withAnchor(graphics, ModuleHud.INSTANCE.getTitleScale(), graphics.guiWidth() / 2.0F, graphics.guiHeight() / 2.0F,
            () -> original.call(graphics, deltaTracker));
    }

    @WrapMethod(method = "extractOverlayMessage")
    private void liquidbounce$scaleOverlayMessage(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        HudComponentScaling.withAnchor(graphics, ModuleHud.INSTANCE.getOverlayMessageScale(), graphics.guiWidth() / 2.0F, graphics.guiHeight() - 68.0F,
            () -> original.call(graphics, deltaTracker));
    }

    @WrapMethod(method = "extractDemoOverlay")
    private void liquidbounce$scaleDemoOverlay(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        HudComponentScaling.withAnchor(graphics, ModuleHud.INSTANCE.getDemoOverlayScale(), graphics.guiWidth(), 0.0F,
            () -> original.call(graphics, deltaTracker));
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void extractPreHudEffects(GuiGraphicsExtractor context, DeltaTracker tickCounter, CallbackInfo ci) {
        net.ccbluex.liquidbounce.features.module.modules.render.ModuleDamageOverlay.INSTANCE.extract(
            context, tickCounter.getGameTimeDeltaPartialTick(false));
    }

    /**
     * Hook render hud event at the top layer
     */
    @Inject(method = "extractHotbarAndDecorations", at = @At("HEAD"))
    private void hookRenderEventStart(GuiGraphicsExtractor context, DeltaTracker tickCounter, CallbackInfo ci) {
        EventManager.INSTANCE.callEvent(new OverlayRenderEvent(context, tickCounter.getGameTimeDeltaPartialTick(false)));
    }

    @Inject(method = "extractSpyglassOverlay", at = @At("HEAD"), cancellable = true)
    private void hookRenderSpyglassOverlay(GuiGraphicsExtractor context, float scale, CallbackInfo ci) {
        if (!ModuleAntiBlind.canRender(DoRender.SPYGLASS_OVERLAY)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractTextureOverlay", at = @At("HEAD"), cancellable = true)
    private void injectPumpkinBlur(GuiGraphicsExtractor context, Identifier texture, float opacity, CallbackInfo callback) {
        if (!ModuleAntiBlind.INSTANCE.getRunning()) {
            return;
        }

        if (!ModuleAntiBlind.canRender(DoRender.PUMPKIN_BLUR) && ModuleAntiBlind.TEXTURE_PUMPKIN_BLUR.equals(texture)) {
            callback.cancel();
            return;
        }

        if (!ModuleAntiBlind.canRender(DoRender.POWDER_SNOW_FOG) && POWDER_SNOW_OUTLINE_LOCATION.equals(texture)) {
            callback.cancel();
        }
    }

    @Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true)
    private void hookFreeCamRenderCrosshairInThirdPerson(GuiGraphicsExtractor context, DeltaTracker tickCounter, CallbackInfo ci) {
        if ((ModuleFreeCam.INSTANCE.getRunning() && ModuleFreeCam.INSTANCE.shouldDisableCameraInteract())
                || HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_CROSSHAIR) || ModuleCrosshair.INSTANCE.getEnabled()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractPortalOverlay", at = @At("HEAD"), cancellable = true)
    private void hookRenderPortalOverlay(CallbackInfo ci) {
        if (!ModuleAntiBlind.canRender(DoRender.PORTAL_OVERLAY)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractScoreboardSidebar", at = @At("HEAD"), cancellable = true)
    private void renderScoreboardSidebar(CallbackInfo ci) {
        if (HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_SCOREBOARD)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractItemHotbar", at = @At("HEAD"), cancellable = true)
    private void hookRenderHotbar(CallbackInfo ci) {
        if (HudComponentManager.isTweakEnabled(HudComponentTweak.TWEAK_HOTBAR)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractPlayerHealth", at = @At("HEAD"), cancellable = true)
    private void hookRenderStatusBars(CallbackInfo ci) {
        if (HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_STATUS_BAR)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractVehicleHealth", at = @At("HEAD"), cancellable = true)
    private void hookRenderVehicleHealth(CallbackInfo ci) {
        if (HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_STATUS_BAR)) {
            ci.cancel();
        }
    }

    @ModifyReturnValue(method = "nextContextualInfoState", at = @At("RETURN"))
    private Hud.ContextualInfo tweakExpBar(Hud.ContextualInfo original) {
        if (HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_EXP_BAR)
            && (original == Hud.ContextualInfo.EXPERIENCE
                || (original == Hud.ContextualInfo.JUMPABLE_VEHICLE
                    && HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_STATUS_BAR)))) {
            return Hud.ContextualInfo.EMPTY;
        }
        if (HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_LOCATOR_BAR)
            && original == Hud.ContextualInfo.LOCATOR) {
            return Hud.ContextualInfo.EMPTY;
        }
        return original;
    }

    @WrapOperation(method = "extractHotbarAndDecorations", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;hasExperience()Z"))
    private boolean tweakExpLevelText(MultiPlayerGameMode instance, Operation<Boolean> original) {
        if (HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_EXP_BAR)) {
            return false;
        }
        return original.call(instance);
    }

    @Inject(method = "extractSelectedItemName", at = @At("HEAD"), cancellable = true)
    private void hookRenderHeldItemTooltip(CallbackInfo ci) {
        if (HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_HELD_ITEM_TOOL_TIP)) {
            ci.cancel();
        }
    }

    @Inject(method = "setOverlayMessage", at = @At("HEAD"), cancellable = true)
    private void hookSetOverlayMessage(Component message, boolean tinted, CallbackInfo ci) {
        EventManager.INSTANCE.callEvent(new OverlayMessageEvent(message, tinted));

        if (HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_OVERLAY_MESSAGE)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractEffects", at = @At("HEAD"), cancellable = true)
    private void hookRenderStatusEffectOverlay(CallbackInfo ci) {
        if (HudComponentManager.isTweakEnabled(HudComponentTweak.DISABLE_STATUS_EFFECT_OVERLAY)) {
            ci.cancel();
        }
    }

    @ModifyExpressionValue(method = "extractItemHotbar", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;isEmpty()Z"))
    private boolean hookOffhandItem(boolean original) {
        return original || ModuleSwordBlock.INSTANCE.shouldHideOffhand() && ModuleSwordBlock.INSTANCE.getHideShieldSlot();
    }

    @ModifyExpressionValue(method = "extractCrosshair",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/Options;getCameraType()Lnet/minecraft/client/CameraType;"
            )
    )
    private CameraType hookPerspectiveEventOnCrosshair(CameraType original) {
        return PerspectiveEvent.INSTANCE.getPerspective();
    }

    @ModifyExpressionValue(method = "extractCameraOverlays",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/Options;getCameraType()Lnet/minecraft/client/CameraType;"
            )
    )
    private CameraType hookPerspectiveEventOnMiscOverlays(CameraType original) {
        return PerspectiveEvent.INSTANCE.getPerspective();
    }

    @Inject(method = "extractTitle", at = @At("HEAD"), cancellable = true)
    private void hookRenderTitleAndSubtitle(CallbackInfo ci) {
        if (!ModuleAntiBlind.canRender(DoRender.TITLE)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractConfusionOverlay", at = @At("HEAD"), cancellable = true)
    private void hookNauseaOverlay(GuiGraphicsExtractor context, float distortionStrength, CallbackInfo ci) {
        if (!ModuleAntiBlind.canRender(DoRender.NAUSEA)) {
            ci.cancel();
        }
    }

    @ModifyReceiver(
        method = "extractCrosshair",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/item/component/AttackRange;isInRange(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/phys/Vec3;)Z"
        )
    )
    private AttackRange injectReachAttackRange(AttackRange instance, LivingEntity entity, Vec3 pos) {
        if (ModuleReach.INSTANCE.getRunning()) {
            return ModuleReach.INSTANCE.getEntity().adjustAttackRange(instance);
        }

        return instance;
    }

}
