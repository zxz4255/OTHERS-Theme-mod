package net.ccbluex.liquidbounce.features.module.modules.render.playermotion;

import org.joml.Matrix4f;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parser and runtime data for Blockbuster OBJ (BOBJ) models (Lunar Client emotes):
 * meshes with UVs, normals, skinning weights, and hierarchical bone armatures.
 */
public final class BobjModel {
    public final Map<String, Bone> bones = new LinkedHashMap<>();
    public final List<Bone> orderedBones = new ArrayList<>();
    public final Map<String, Mesh> meshes = new LinkedHashMap<>();
    public final List<float[]> vertexPos = new ArrayList<>();
    public final List<List<Weight>> weights = new ArrayList<>();

    public static final class Weight {
        public final String bone;
        public final float factor;

        public Weight(String bone, float factor) {
            this.bone = bone;
            this.factor = factor;
        }
    }

    public static final class Bone {
        public final int index;
        public final String name;
        public final String parentName;
        public Bone parent;

        public final Matrix4f rest = new Matrix4f();
        public final Matrix4f invRest = new Matrix4f();
        public final Matrix4f relRest = new Matrix4f();
        public final Matrix4f chain = new Matrix4f();
        public final Matrix4f skin = new Matrix4f();

        public float x, y, z;
        public float rotX, rotY, rotZ;
        public float scaleX = 1.0F, scaleY = 1.0F, scaleZ = 1.0F;

        public Bone(int index, String name, String parentName) {
            this.index = index;
            this.name = name;
            this.parentName = parentName;
        }

        public void resetPose() {
            this.x = this.y = this.z = 0.0F;
            this.rotX = this.rotY = this.rotZ = 0.0F;
            this.scaleX = this.scaleY = this.scaleZ = 1.0F;
        }
    }

    public static final class Mesh {
        public final String name;
        public String armature;
        public int[] cornerPos = new int[0];
        public float[] cornerUv = new float[0];
        public float[] cornerNormal = new float[0];
        public int cornerCount;

        public Mesh(String name) {
            this.name = name;
        }
    }

    public static BobjModel parse(InputStream in) throws IOException {
        BobjModel model = new BobjModel();
        List<float[]> verts = new ArrayList<>();
        List<float[]> uvs = new ArrayList<>();
        List<float[]> normals = new ArrayList<>();
        List<List<Weight>> weights = new ArrayList<>();

        Mesh mesh = null;
        int boneIndex = 0;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.charAt(0) == '#') continue;
                String[] t = line.split("\\s");
                switch (t[0]) {
                    case "o" -> {
                        if (t.length > 1) {
                            mesh = new Mesh(t[1]);
                            model.meshes.put(t[1], mesh);
                        }
                    }
                    case "o_arm" -> {
                        if (mesh != null && t.length > 1) mesh.armature = t[1];
                    }
                    case "v" -> {
                        verts.add(new float[]{num(t[1]), num(t[2]), num(t[3])});
                        weights.add(new ArrayList<>());
                    }
                    case "vw" -> {
                        if (!weights.isEmpty() && t.length >= 3) {
                            float factor = num(t[2]);
                            if (factor > 0.0001F) {
                                weights.get(weights.size() - 1).add(new Weight(t[1], factor));
                            }
                        }
                    }
                    case "vt" -> uvs.add(new float[]{num(t[1]), 1.0F - num(t[2])});
                    case "vn" -> normals.add(new float[]{num(t[1]), num(t[2]), num(t[3])});
                    case "f" -> {
                        if (mesh != null) addFace(mesh, t, verts, uvs, normals);
                    }
                    case "arm_bone" -> {
                        if (t.length >= 22) {
                            Bone bone = new Bone(boneIndex++, t[1], t[2]);
                            float[] m = new float[16];
                            for (int i = 0; i < 16; i++) m[i] = num(t[6 + i]);
                            bone.rest.set(
                                    m[0], m[4], m[8], m[12],
                                    m[1], m[5], m[9], m[13],
                                    m[2], m[6], m[10], m[14],
                                    m[3], m[7], m[11], m[15]
                            );
                            model.bones.put(bone.name, bone);
                            model.orderedBones.add(bone);
                        }
                    }
                    default -> {
                    }
                }
            }
        }

        for (Bone bone : model.orderedBones) {
            bone.invRest.set(bone.rest).invert();
            Bone parent = bone.parentName == null || bone.parentName.isEmpty() ? null : model.bones.get(bone.parentName);
            bone.parent = parent;
            if (parent != null) {
                bone.relRest.set(parent.rest).invert().mul(bone.rest);
            } else {
                bone.relRest.set(bone.rest);
            }
        }

        for (List<Weight> list : weights) {
            float sum = 0.0F;
            for (Weight w : list) sum += w.factor;
            if (sum > 0.0F && Math.abs(sum - 1.0F) > 1.0E-4F) {
                for (int i = 0; i < list.size(); i++) {
                    Weight w = list.get(i);
                    list.set(i, new Weight(w.bone, w.factor / sum));
                }
            }
        }

        model.vertexPos.addAll(verts);
        model.weights.addAll(weights);
        return model;
    }

    private static void addFace(Mesh mesh, String[] t, List<float[]> verts, List<float[]> uvs, List<float[]> normals) {
        int n = t.length - 1;
        if (n < 3) return;
        int addCorners = (n - 2) * 3;

        int[] pos = grow(mesh.cornerPos, mesh.cornerCount + addCorners);
        float[] uv = grow(mesh.cornerUv, (mesh.cornerCount + addCorners) * 2);
        float[] nor = grow(mesh.cornerNormal, (mesh.cornerCount + addCorners) * 3);

        int[] idxPos = new int[n];
        int[] idxUv = new int[n];
        int[] idxNorm = new int[n];
        for (int i = 0; i < n; i++) {
            String[] parts = t[1 + i].split("/");
            idxPos[i] = parseInt(parts[0]) - 1;
            idxUv[i] = parts.length > 1 && !parts[1].isEmpty() ? parseInt(parts[1]) - 1 : -1;
            idxNorm[i] = parts.length > 2 && !parts[2].isEmpty() ? parseInt(parts[2]) - 1 : -1;
        }

        int write = mesh.cornerCount;
        for (int i = 1; i < n - 1; i++) {
            int[] tri = {0, i, i + 1};
            float[] faceNormal = faceNormal(verts, idxPos, tri);
            for (int k = 0; k < 3; k++) {
                int c = tri[k];
                pos[write] = idxPos[c];
                if (idxUv[c] >= 0 && idxUv[c] < uvs.size()) {
                    float[] tex = uvs.get(idxUv[c]);
                    uv[write * 2] = tex[0];
                    uv[write * 2 + 1] = tex[1];
                } else {
                    uv[write * 2] = 0.0F;
                    uv[write * 2 + 1] = 0.0F;
                }
                float[] normal = idxNorm[c] >= 0 && idxNorm[c] < normals.size() ? normals.get(idxNorm[c]) : faceNormal;
                nor[write * 3] = normal[0];
                nor[write * 3 + 1] = normal[1];
                nor[write * 3 + 2] = normal[2];
                write++;
            }
        }
        mesh.cornerPos = pos;
        mesh.cornerUv = uv;
        mesh.cornerNormal = nor;
        mesh.cornerCount = write;
    }

    private static float[] faceNormal(List<float[]> verts, int[] idx, int[] tri) {
        float[] a = verts.get(idx[tri[0]]);
        float[] b = verts.get(idx[tri[1]]);
        float[] c = verts.get(idx[tri[2]]);
        float ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2];
        float vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
        float nx = uy * vz - uz * vy;
        float ny = uz * vx - ux * vz;
        float nz = ux * vy - uy * vx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1.0E-6F) return new float[]{0.0F, 1.0F, 0.0F};
        return new float[]{nx / len, ny / len, nz / len};
    }

    private static int[] grow(int[] src, int size) {
        int[] dst = new int[size];
        System.arraycopy(src, 0, dst, 0, Math.min(src.length, size));
        return dst;
    }

    private static float[] grow(float[] src, int size) {
        float[] dst = new float[size];
        System.arraycopy(src, 0, dst, 0, Math.min(src.length, size));
        return dst;
    }

    private static float num(String s) {
        return Float.parseFloat(s);
    }

    private static int parseInt(String s) {
        return Integer.parseInt(s);
    }

    public void solvePose() {
        int[] state = new int[orderedBones.size()];
        for (Bone bone : orderedBones) solveBone(bone, state);
    }

    private void solveBone(Bone bone, int[] state) {
        if (state[bone.index] == 2) return;
        if (state[bone.index] == 1) return;
        state[bone.index] = 1;
        if (bone.parent != null) solveBone(bone.parent, state);

        Matrix4f m = new Matrix4f();
        m.set(bone.relRest);
        m.translate(bone.x, bone.y, bone.z);
        m.scale(bone.scaleX, bone.scaleY, bone.scaleZ);
        if (bone.rotZ != 0.0F) m.rotateZ(bone.rotZ);
        if (bone.rotY != 0.0F) m.rotateY(bone.rotY);
        if (bone.rotX != 0.0F) m.rotateX(bone.rotX);

        if (bone.parent != null) {
            bone.chain.set(bone.parent.chain).mul(m);
        } else {
            bone.chain.set(m);
        }
        bone.skin.set(bone.chain).mul(bone.invRest);
        state[bone.index] = 2;
    }
}
