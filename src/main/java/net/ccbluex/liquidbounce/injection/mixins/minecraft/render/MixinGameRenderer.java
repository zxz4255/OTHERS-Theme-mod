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

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.ccbluex.liquidbounce.event.EventManager;
import net.ccbluex.liquidbounce.event.events.GameRenderEvent;
import net.ccbluex.liquidbounce.event.events.PerspectiveEvent;
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent;
import net.ccbluex.liquidbounce.features.module.modules.fun.ModuleDankBobbing;
import net.ccbluex.liquidbounce.features.module.modules.render.*;
import net.ccbluex.liquidbounce.features.module.modules.render.astronaut.AstronautHitFXRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.camerashake.ModuleCameraShake;
import net.ccbluex.liquidbounce.features.module.modules.render.environmentfog.EnvironmentFogRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.frostitemfx.FrostItemFxRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.monochromeworld.MonochromeWorldRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.rainreflection.RainReflectionRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.reflection.WorldReflectionRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.hazefilter.HazeFilterRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.handwater.HandWaterOutlineRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.icevaporblade.IceVaporBladeRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.deltaknife.DeltaKnifeRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.skybox.SkyboxRenderer;
import net.ccbluex.liquidbounce.features.module.modules.misc.music.MusicBackdrop;
import net.ccbluex.liquidbounce.ui.clickgui.glass.ClickGuiGlassBackdrop;
import net.ccbluex.liquidbounce.ui.titlescreen.TitleBackgroundRenderer;
import net.ccbluex.liquidbounce.features.module.modules.render.customambience.ModuleCustomAmbience;
import net.ccbluex.liquidbounce.render.engine.ItemChamsEffectRenderer;
import net.ccbluex.liquidbounce.utils.aiming.RotationManager;
import net.ccbluex.liquidbounce.utils.collection.Pools;
import net.ccbluex.liquidbounce.utils.render.WorldToScreen;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class MixinGameRenderer {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    @Final
    private Camera mainCamera;

    @Shadow
    public abstract void tick();

    @Shadow
    @Final
    private RenderTarget mainRenderTarget;

    @Shadow
    @Final
    private Lightmap lightmap;

    @Shadow
    @Final
    private Projection hudProjection;

    @Shadow
    @Final
    private GameRenderState gameRenderState;

    // GuiGraphicsExtractor runs before this frame's world is rendered. Capture only here,
    // after the current world and its post effects, immediately before queued GUI is drawn.
    @Inject(method = "render", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V"))
    private void keybindsPrepareBackdrop(CallbackInfo ci) {
        TitleBackgroundRenderer.renderIfNeeded(this.mainRenderTarget);
        net.ccbluex.liquidbounce.features.module.modules.render.motionblur.MotionBlurRenderer.beforeGui();
        MusicBackdrop.INSTANCE.prepareForRender();
        ClickGuiGlassBackdrop.INSTANCE.prepareForRender();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void keybindsCloseBackdrop(CallbackInfo ci) {
        SkyboxRenderer.closeResources();
        DeltaKnifeRenderer.closeResources();
        AstronautHitFXRenderer.closeResources();
        EnvironmentFogRenderer.closeResources();
        HazeFilterRenderer.closeResources();
        IceVaporBladeRenderer.closeResources();
        HandWaterOutlineRenderer.closeResources();
        net.ccbluex.liquidbounce.render.engine.EspPharosRenderer.closeResources();
        net.ccbluex.liquidbounce.render.engine.GlowEspRenderer.closeResources();
        net.ccbluex.liquidbounce.render.engine.EntityEmissionRenderer.closeResources();
        TitleBackgroundRenderer.closeResources();
        net.ccbluex.liquidbounce.features.module.modules.render.motionblur.MotionBlurRenderer.INSTANCE.close();
        FrostItemFxRenderer.close();
        MonochromeWorldRenderer.close();
        WorldReflectionRenderer.closeResources();
        RainReflectionRenderer.closeResources();
        MusicBackdrop.INSTANCE.close();
        ClickGuiGlassBackdrop.INSTANCE.close();
    }

    /**
     * Hook game render event
     */
    @Inject(method = "render", at = @At("HEAD"))
    public void hookGameRender(CallbackInfo callbackInfo) {
        EventManager.INSTANCE.callEvent(GameRenderEvent.INSTANCE);
    }

    /**
     * Apply change-look rotations before vanilla updates and extracts the camera state.
     */
    @Inject(method = "update", at = @At("HEAD"))
    private void applyChangeLookRotation(DeltaTracker deltaTracker, CallbackInfo ci) {
        RotationManager.INSTANCE.applyChangeLookRotation(deltaTracker.getGameTimeDeltaPartialTick(false));
    }

    @Inject(method = "extractCamera", at = @At("TAIL"))
    private void hookWorldToScreenMatricesInExtract(
        DeltaTracker deltaTracker, float worldPartialTicks, CallbackInfo ci, @Local(name = "cameraState") CameraRenderState cameraState
    ) {
        WorldToScreen.setMatrices(cameraState.projectionMatrix, cameraState.viewRotationMatrix, cameraState.pos);
    }

    @ModifyArg(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lorg/joml/Vector4f;ZZ)V"
        ),
        index = 5
    )
    private boolean filterVanillaSkyPass(boolean shouldRenderSky) {
        return SkyboxRenderer.filterVanillaShouldRenderSky(shouldRenderSky);
    }

    @ModifyArg(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lorg/joml/Vector4f;ZZ)V"
        ),
        index = 6
    )
    private boolean ensureConsistentWorldDepth(boolean consistentDepthRequired) {
        return consistentDepthRequired
            || MonochromeWorldRenderer.requiresConsistentWorldDepth()
            || WorldReflectionRenderer.requiresConsistentWorldDepth();
    }

    /**
     * Hook world render event after the level has been rendered and before the 3D HUD is drawn.
     */
    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lorg/joml/Vector4f;ZZ)V",
            shift = At.Shift.AFTER
        )
    )
    private void hookWorldRender(
        CallbackInfo ci,
        @Local(name = "cameraState") CameraRenderState cameraState,
        @Local(name = "projectionMatrix") Matrix4f projectionMatrix,
        @Local(name = "worldPartialTicks") float worldPartialTicks
    ) {
        MonochromeWorldRenderer.renderWorldPass(cameraState, this.mainRenderTarget);
        var newMatStack = Pools.MatStack.borrow();
        try {
            newMatStack.mulPose(cameraState.viewRotationMatrix);
            var event = new WorldRenderEvent(
                newMatStack,
                this.mainCamera,
                worldPartialTicks,
                this.mainRenderTarget
            );
            try (event) {
                RainReflectionRenderer.render(
                    cameraState,
                    projectionMatrix,
                    this.gameRenderState.levelRenderState.skyRenderState,
                    this.mainRenderTarget,
                    worldPartialTicks
                );
                EventManager.INSTANCE.callEvent(event);
            }
            AstronautHitFXRenderer.render(cameraState, projectionMatrix, this.mainRenderTarget, worldPartialTicks);
            EnvironmentFogRenderer.render(cameraState, this.mainRenderTarget, worldPartialTicks);
            HazeFilterRenderer.render(cameraState, this.mainRenderTarget);
            WorldReflectionRenderer.render(cameraState, this.mainRenderTarget);
        } finally {
            Pools.MatStack.recycle(newMatStack);
        }
    }

    @ModifyArg(
        method = "renderLevel",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/fog/FogRenderer;getBuffer(Lnet/minecraft/client/renderer/fog/FogRenderer$FogMode;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;")
    )
    private FogRenderer.FogMode disableFog(FogRenderer.FogMode fogMode) {
        var fogValueGroup = ModuleCustomAmbience.FogValueGroup.INSTANCE;
        if (fogValueGroup.getRunning() && ModuleCustomAmbience.FogValueGroup.INSTANCE.getDisableWorldFog()) {
            return FogRenderer.FogMode.NONE;
        }
        return fogMode;
    }

    @Inject(method = "renderItemInHand", at = @At("HEAD"))
    private void beginIceVaporBladeFrame(
        CameraRenderState cameraState,
        PlayerRenderState playerState,
        GpuTextureView depthTextureView,
        CallbackInfo ci
    ) {
        DeltaKnifeRenderer.beginFrame(cameraState, this.hudProjection);
        IceVaporBladeRenderer.beginFrame(cameraState, this.hudProjection);
        FrostItemFxRenderer.beginHandFrame(cameraState, this.hudProjection);
    }

    @WrapOperation(
        method = "renderItemInHand",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"
        )
    )
    private FeatureRenderDispatcher.PreparedFrame drawItemCharmsOnHandPrepareFrame(
        FeatureRenderDispatcher instance, SubmitNodeStorage submitNodeStorage,
        Operation<FeatureRenderDispatcher.PreparedFrame> original
    ) {
        // Capture isolated held-item & sword-only silhouettes BEFORE opening vanilla's single reused PreparedFrame.
        IceVaporBladeRenderer.capture(instance, this.mainRenderTarget);
        FrostItemFxRenderer.capturePreparedItems(instance, this.mainRenderTarget);
        var frame =
            ModuleItemChams.Lightmap.doOverride(() -> original.call(instance, submitNodeStorage));
        ItemChamsEffectRenderer.capture(frame);
        HandWaterOutlineRenderer.capture(frame);
        return frame;
    }

    /**
     * Composes the ItemChams and IceVaporBlade effect layers once the vanilla "Item in hand" pass has closed.
     */
    @Inject(method = "renderItemInHand", at = @At("RETURN"))
    private void composeItemChamsEffects(
        CameraRenderState cameraState,
        PlayerRenderState playerState,
        GpuTextureView depthTextureView,
        CallbackInfo ci
    ) {
        DeltaKnifeRenderer.renderFirstPersonPass(this.mainRenderTarget, depthTextureView);
        ItemChamsEffectRenderer.compositeIfNeeded(this.mainRenderTarget);
        IceVaporBladeRenderer.compositeIfNeeded(this.mainRenderTarget);
        HandWaterOutlineRenderer.compositeIfNeeded(this.mainRenderTarget);
        FrostItemFxRenderer.afterHandRender(cameraState, this.mainRenderTarget);
    }

    @Inject(method = "render3dHud", at = @At("RETURN"))
    private void applyMonochromeAfterHandIfEnabled(
        CameraRenderState cameraState,
        PlayerRenderState playerState,
        OptionsRenderState optionsState,
        boolean consistentDepthRequired,
        CallbackInfo ci
    ) {
        MonochromeWorldRenderer.renderAfterHandPass(cameraState, this.mainRenderTarget);
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/Lightmap;render(Lnet/minecraft/client/renderer/state/LightmapRenderState;)V",
            shift = At.Shift.AFTER
        )
    )
    private void hookItemChamsLightmapRefresh(CallbackInfo ci) {
        ModuleItemChams.Lightmap.refresh(this.lightmap.getTextureView());
    }

    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true)
    private void injectHurtCam(CameraRenderState cameraState, PoseStack poseStack, CallbackInfo ci) {
        if (ModuleNoHurtCam.INSTANCE.getRunning()) {
            ci.cancel();
        }
    }

    /**
     * Keeps the vanilla 26.1 walk interpolation inputs while applying the custom bobbing strength.
     *
     * {@code GameRenderer#bobView(CameraRenderState, PoseStack)} is private, so it cannot be referenced via {@code @see}.
     *
     * @see net.minecraft.client.Camera#extractRenderState(net.minecraft.client.renderer.state.level.CameraRenderState, net.minecraft.client.DeltaTracker)
     * @see net.minecraft.client.renderer.state.level.CameraEntityRenderState#backwardsInterpolatedWalkDistance
     * @see net.minecraft.client.renderer.state.level.CameraEntityRenderState#bob
     */
    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lorg/joml/Matrix4f;mul(Lorg/joml/Matrix4fc;)Lorg/joml/Matrix4f;",
            ordinal = 0,
            remap = false
        )
    )
    private void applyRealisticCameraShakeToWorld(
        CallbackInfo ci,
        @Local(name = "cameraState") CameraRenderState cameraState,
        @Local(name = "bobStack") PoseStack bobStack
    ) {
        ModuleCameraShake.applyToWorld(cameraState, bobStack);
    }

    @Inject(
        method = "renderItemInHand",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer;submitHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/level/FirstPersonHandsAndItemsRenderState;)V"
        )
    )
    private void applyRealisticCameraShakeToHand(
        CameraRenderState cameraState,
        PlayerRenderState playerState,
        GpuTextureView depthTextureView,
        CallbackInfo ci,
        @Local(name = "poseStack") PoseStack poseStack
    ) {
        ModuleCameraShake.applyToHand(poseStack);
    }

    @Inject(method = "bobView", at = @At("HEAD"), cancellable = true)
    private void injectBobView(CameraRenderState cameraState, PoseStack poseStack, CallbackInfo ci) {
        if (ModuleNoBob.INSTANCE.getRunning() ||
            ModuleCameraShake.shouldSuppressVanillaBob() ||
            ModuleTracers.INSTANCE.getRunning() ||
            (ModuleItemESP.INSTANCE.getRunning() && ModuleItemESP.INSTANCE.getShowTracers()) ||
            ModuleStorageESP.INSTANCE.showTracers()) {

            ci.cancel();
            return;
        }

        if (!ModuleDankBobbing.INSTANCE.getRunning()) {
            return;
        }

        final var entityRenderState = cameraState.entityRenderState;
        if (!entityRenderState.isPlayer) {
            return;
        }

        float additionalBobbing = ModuleDankBobbing.INSTANCE.getMotion();
        float g = entityRenderState.backwardsInterpolatedWalkDistance;
        float h = entityRenderState.bob;
        poseStack.translate(Mth.sin(g * Mth.PI) * h * 0.5f, -Math.abs(Mth.cos(g * Mth.PI) * h), 0.0f);
        poseStack.rotate(Axis.ZP.rotationDegrees(Mth.sin(h * Mth.PI) * h * (3.0F + additionalBobbing)));
        poseStack.rotate(Axis.XP.rotationDegrees(Math.abs(Mth.cos(h * Mth.PI - (0.2F + additionalBobbing)) * h) * 5.0F));

        ci.cancel();
    }

    @ModifyExpressionValue(method = "renderLevel", at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(FF)F", ordinal = 0, remap = false))
    private float hookAntiNausea(float original) {
        if (!ModuleAntiBlind.canRender(DoRender.NAUSEA)) {
            return 0f;
        }

        return original;
    }

    @ModifyExpressionValue(method = "extractOptions",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/Options;getCameraType()Lnet/minecraft/client/CameraType;"
            )
    )
    private CameraType hookPerspectiveEventOnCamera(CameraType original) {
        return PerspectiveEvent.INSTANCE.getPerspective();
    }

}
