package net.ccbluex.liquidbounce.features.module.modules.render.playermotion;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.ccbluex.liquidbounce.interfaces.EntityRenderStateAddition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.PlayerModelType;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders active Lunar Client BOBJ emotes on the local player with CPU bone skinning
 * through Minecraft 26.3's `SubmitNodeCollector.submitCustomGeometry`.
 */
public final class PlayerMotionRenderer {
    private PlayerMotionRenderer() {
    }

    private static final class SkinResult {
        final float[] pos;
        final float[] nm;

        SkinResult(int vertexCount) {
            this.pos = new float[vertexCount * 3];
            this.nm = new float[vertexCount * 9];
        }
    }

    public static boolean shouldSuppressLayer(EntityRenderState state, RenderLayer<?, ?> layer) {
        if (!(state instanceof AvatarRenderState)) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return false;
        Entity entity = ((EntityRenderStateAddition) state).liquid_bounce$getEntity();
        if (entity != mc.player) return false;

        EmoteDefinition emote = ModulePlayerMotion.INSTANCE.activeEmote();
        if (emote == null) return false;
        if (emote.renderCloak && layer instanceof CapeLayer) {
            return false;
        }
        return true;
    }

    public static boolean tryRender(
            AvatarRenderState state,
            PoseStack poseStack,
            SubmitNodeCollector collector,
            int light,
            int overlay,
            int color
    ) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return false;
        Entity entity = ((EntityRenderStateAddition) state).liquid_bounce$getEntity();
        if (!(entity instanceof AbstractClientPlayer player) || player != mc.player) {
            return false;
        }

        EmoteDefinition emote = ModulePlayerMotion.INSTANCE.activeEmote();
        if (emote == null) return false;

        PlayerMotionLibrary library = PlayerMotionLibrary.INSTANCE;
        boolean slim = player.getSkin().model() == PlayerModelType.SLIM;
        BobjModel model = library.model(slim);
        BobjAction action = library.action(emote);
        if (model == null || action == null || model.meshes.isEmpty()) return false;

        BobjModel.Mesh body = model.meshes.get("body");
        if (body == null) body = model.meshes.values().iterator().next();

        float frame = ModulePlayerMotion.INSTANCE.currentFrame();
        action.apply(model, frame);
        model.solvePose();

        SkinResult bodySkin = skin(model, model);
        Identifier skinId = player.getSkin().body().texturePath();

        poseStack.pushPose();
        poseStack.translate(0.0F, 1.501F, 0.0F);
        poseStack.scale(-1.0F, -1.0F, 1.0F);
        poseStack.rotate(Axis.YP.rotation((float) Math.PI));

        RenderType bodyType = RenderTypes.entityTranslucent(skinId);
        BobjModel.Mesh bodyMesh = body;
        collector.submitCustomGeometry(poseStack, bodyType,
                (pose, consumer) -> drawMesh(pose, consumer, bodyMesh, bodySkin, light, overlay, color));

        for (EmoteDefinition.Prop prop : emote.props) {
            BobjModel propModel = library.prop(prop);
            if (propModel == null || propModel.meshes.isEmpty()) continue;

            SkinResult propSkin = skin(model, propModel);
            Map<String, EmoteDefinition.Mesh> configs = new HashMap<>();
            for (EmoteDefinition.Mesh m : prop.meshes) configs.put(m.name, m);

            for (BobjModel.Mesh propMesh : propModel.meshes.values()) {
                EmoteDefinition.Mesh cfg = configs.get(propMesh.name);
                if (cfg != null && frame < cfg.showAt) continue;
                Identifier tex = (cfg != null && cfg.texture != null) ? cfg.texture : skinId;
                RenderType propType = RenderTypes.entityTranslucent(tex);
                BobjModel.Mesh mesh = propMesh;
                collector.submitCustomGeometry(poseStack, propType,
                        (pose, consumer) -> drawMesh(pose, consumer, mesh, propSkin, light, overlay, color));
            }
        }

        poseStack.popPose();
        return true;
    }

    private static SkinResult skin(BobjModel boneSource, BobjModel meshSource) {
        int vertexCount = meshSource.vertexPos.size();
        SkinResult result = new SkinResult(vertexCount);
        for (int v = 0; v < vertexCount; v++) {
            float a00 = 0, a01 = 0, a02 = 0, a03 = 0;
            float a10 = 0, a11 = 0, a12 = 0, a13 = 0;
            float a20 = 0, a21 = 0, a22 = 0, a23 = 0;
            float a30 = 0, a31 = 0, a32 = 0, a33 = 0;
            boolean any = false;

            List<BobjModel.Weight> list = meshSource.weights.get(v);
            for (BobjModel.Weight w : list) {
                BobjModel.Bone bone = boneSource.bones.get(w.bone);
                if (bone == null) continue;
                any = true;
                Matrix4f m = bone.skin;
                float f = w.factor;
                a00 += f * m.m00(); a01 += f * m.m10(); a02 += f * m.m20(); a03 += f * m.m30();
                a10 += f * m.m01(); a11 += f * m.m11(); a12 += f * m.m21(); a13 += f * m.m31();
                a20 += f * m.m02(); a21 += f * m.m12(); a22 += f * m.m22(); a23 += f * m.m32();
                a30 += f * m.m03(); a31 += f * m.m13(); a32 += f * m.m23(); a33 += f * m.m33();
            }
            if (!any) {
                a00 = 1.0F; a11 = 1.0F; a22 = 1.0F; a33 = 1.0F;
            }

            float[] p = meshSource.vertexPos.get(v);
            float x = p[0], y = p[1], z = p[2];
            float wOut = a30 * x + a31 * y + a32 * z + a33;
            if (wOut == 0.0F) wOut = 1.0F;
            result.pos[v * 3] = (a00 * x + a01 * y + a02 * z + a03) / wOut;
            result.pos[v * 3 + 1] = (a10 * x + a11 * y + a12 * z + a13) / wOut;
            result.pos[v * 3 + 2] = (a20 * x + a21 * y + a22 * z + a23) / wOut;

            result.nm[v * 9] = a00; result.nm[v * 9 + 1] = a01; result.nm[v * 9 + 2] = a02;
            result.nm[v * 9 + 3] = a10; result.nm[v * 9 + 4] = a11; result.nm[v * 9 + 5] = a12;
            result.nm[v * 9 + 6] = a20; result.nm[v * 9 + 7] = a21; result.nm[v * 9 + 8] = a22;
        }
        return result;
    }

    private static void drawMesh(
            PoseStack.Pose pose,
            VertexConsumer consumer,
            BobjModel.Mesh mesh,
            SkinResult skin,
            int light,
            int overlay,
            int color
    ) {
        Vector3f normal = new Vector3f();
        for (int tri = 0; tri < mesh.cornerCount; tri += 3) {
            for (int k = 0; k < 4; k++) {
                int i = tri + (k < 3 ? k : 2);
                int v = mesh.cornerPos[i];
                float px = skin.pos[v * 3];
                float py = skin.pos[v * 3 + 1];
                float pz = skin.pos[v * 3 + 2];

                float nx = mesh.cornerNormal[i * 3];
                float ny = mesh.cornerNormal[i * 3 + 1];
                float nz = mesh.cornerNormal[i * 3 + 2];
                float mx = skin.nm[v * 9] * nx + skin.nm[v * 9 + 1] * ny + skin.nm[v * 9 + 2] * nz;
                float my = skin.nm[v * 9 + 3] * nx + skin.nm[v * 9 + 4] * ny + skin.nm[v * 9 + 5] * nz;
                float mz = skin.nm[v * 9 + 6] * nx + skin.nm[v * 9 + 7] * ny + skin.nm[v * 9 + 8] * nz;
                normal.set(mx, my, mz);
                if (normal.lengthSquared() > 1.0E-8F) {
                    normal.normalize();
                } else {
                    normal.set(0.0F, 1.0F, 0.0F);
                }

                consumer.addVertex(pose, px, py, pz)
                        .setColor(color)
                        .setUv(mesh.cornerUv[i * 2], mesh.cornerUv[i * 2 + 1])
                        .setOverlay(overlay)
                        .setLight(light)
                        .setNormal(pose, normal.x, normal.y, normal.z);
            }
        }
    }
}
