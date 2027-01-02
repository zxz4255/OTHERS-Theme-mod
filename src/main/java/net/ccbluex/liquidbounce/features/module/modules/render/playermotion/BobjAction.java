package net.ccbluex.liquidbounce.features.module.modules.render.playermotion;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Parser and evaluator for BOBJ action files (an/ao/ag/kf).
 */
public final class BobjAction {
    public final String name;
    public final List<Group> groups = new ArrayList<>();
    public float endFrame;

    public BobjAction(String name) {
        this.name = name;
    }

    public static final class Group {
        public final String bone;
        public final List<Channel> channels = new ArrayList<>();

        public Group(String bone) {
            this.bone = bone;
        }
    }

    public static final class Channel {
        public final String path;
        public final int index;
        public final List<Keyframe> keyframes = new ArrayList<>();

        public Channel(String path, int index) {
            this.path = path;
            this.index = index;
        }

        public float calculate(float frame) {
            int count = keyframes.size();
            if (count <= 0) return 0.0F;
            if (count == 1) return keyframes.get(0).value;

            Keyframe keyframe = keyframes.get(0);
            if (keyframe.frame > frame) return keyframe.value;

            for (int i = 0; i < count; i++) {
                keyframe = keyframes.get(i);
                if (keyframe.frame > frame && i != 0) {
                    Keyframe prev = keyframes.get(i - 1);
                    float x = (frame - prev.frame) / (keyframe.frame - prev.frame);
                    return prev.interpolate(x, keyframe);
                }
            }
            return keyframe.value;
        }

        public void apply(BobjModel.Bone bone, float frame) {
            float value = calculate(frame);
            switch (path) {
                case "location" -> {
                    if (index == 0) bone.x = value;
                    else if (index == 1) bone.y = value;
                    else if (index == 2) bone.z = value;
                }
                case "rotation" -> {
                    if (index == 0) bone.rotX = value;
                    else if (index == 1) bone.rotY = value;
                    else if (index == 2) bone.rotZ = value;
                }
                case "scale" -> {
                    if (index == 0) bone.scaleX = value;
                    else if (index == 1) bone.scaleY = value;
                    else if (index == 2) bone.scaleZ = value;
                }
                default -> {
                }
            }
        }
    }

    public static final class Keyframe {
        public final float frame;
        public final float value;
        public final Interpolation interpolation;
        public final float leftX, leftY, rightX, rightY;

        public Keyframe(float frame, float value, Interpolation interpolation,
                        float leftX, float leftY, float rightX, float rightY) {
            this.frame = frame;
            this.value = value;
            this.interpolation = interpolation;
            this.leftX = leftX;
            this.leftY = leftY;
            this.rightX = rightX;
            this.rightY = rightY;
        }

        public float interpolate(float x, Keyframe next) {
            return interpolation.interpolate(this, x, next);
        }
    }

    public enum Interpolation {
        CONSTANT {
            @Override
            public float interpolate(Keyframe keyframe, float x, Keyframe next) {
                return keyframe.value;
            }
        },
        LINEAR {
            @Override
            public float interpolate(Keyframe keyframe, float x, Keyframe next) {
                return lerp(keyframe.value, next.value, x);
            }
        },
        BEZIER {
            @Override
            public float interpolate(Keyframe keyframe, float x, Keyframe next) {
                if (x <= 0.0F) return keyframe.value;
                if (x >= 1.0F) return next.value;

                float w = next.frame - keyframe.frame;
                float h = next.value - keyframe.value;
                if (h == 0.0F) h = 0.00001F;

                float x1 = (keyframe.rightX - keyframe.frame) / w;
                float y1 = (keyframe.rightY - keyframe.value) / h;
                float x2 = (next.leftX - keyframe.frame) / w;
                float y2 = (next.leftY - keyframe.value) / h;
                float e = 0.0005F;

                e = Math.max(Math.min(e, 1.0F / Math.abs(h) * e), 0.00001F);
                x1 = clamp(x1, 0.0F, 1.0F);
                x2 = clamp(x2, 0.0F, 1.0F);

                return bezier(0.0F, y1, y2, 1.0F, bezierX(x1, x2, x, e)) * h + keyframe.value;
            }
        };

        public abstract float interpolate(Keyframe keyframe, float x, Keyframe next);

        private static float lerp(float min, float max, float t) {
            return min + (max - min) * t;
        }

        private static float clamp(float value, float min, float max) {
            return value < min ? min : Math.min(value, max);
        }

        private static float bezier(float x1, float x2, float x3, float x4, float t) {
            float t1 = lerp(x1, x2, t);
            float t2 = lerp(x2, x3, t);
            float t3 = lerp(x3, x4, t);
            float t4 = lerp(t1, t2, t);
            float t5 = lerp(t2, t3, t);
            return lerp(t4, t5, t);
        }

        private static float bezierX(float x1, float x2, float t, float epsilon) {
            float x = t;
            float init = bezier(0.0F, x1, x2, 1.0F, t);
            float factor = Math.copySign(0.1F, t - init);

            int guard = 0;
            while (Math.abs(t - init) > epsilon && guard++ < 1000) {
                float oldFactor = factor;
                x += factor;
                init = bezier(0.0F, x1, x2, 1.0F, x);
                if (Math.copySign(factor, t - init) != oldFactor) {
                    factor *= -0.25F;
                }
            }
            return x;
        }
    }

    public static BobjAction parse(InputStream in) throws IOException {
        BobjAction action = null;
        Group group = null;
        Channel channel = null;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.charAt(0) == '#') continue;
                String[] t = line.split("\\s");
                switch (t[0]) {
                    case "an" -> {
                        if (t.length > 1 && action == null) action = new BobjAction(t[1]);
                    }
                    case "ao" -> {
                        if (action != null && t.length > 1) {
                            group = new Group(t[1]);
                            action.groups.add(group);
                            channel = null;
                        }
                    }
                    case "ag" -> {
                        if (group != null && t.length > 2) {
                            channel = new Channel(t[1], Integer.parseInt(t[2]));
                            group.channels.add(channel);
                        }
                    }
                    case "kf" -> {
                        if (channel != null) {
                            Keyframe kf = parseKeyframe(t);
                            if (kf != null) {
                                channel.keyframes.add(kf);
                                action.endFrame = Math.max(action.endFrame, kf.frame);
                            }
                        }
                    }
                    default -> {
                    }
                }
            }
        }
        return action == null ? new BobjAction("") : action;
    }

    private static Keyframe parseKeyframe(String[] tokens) {
        if (tokens.length == 8) {
            return new Keyframe(
                    Float.parseFloat(tokens[1]), Float.parseFloat(tokens[2]),
                    interpolationFromString(tokens[3]),
                    Float.parseFloat(tokens[4]), Float.parseFloat(tokens[5]),
                    Float.parseFloat(tokens[6]), Float.parseFloat(tokens[7])
            );
        }
        if (tokens.length == 4) {
            return new Keyframe(Float.parseFloat(tokens[1]), Float.parseFloat(tokens[2]),
                    interpolationFromString(tokens[3]), 0, 0, 0, 0);
        }
        if (tokens.length == 3) {
            return new Keyframe(Float.parseFloat(tokens[1]), Float.parseFloat(tokens[2]),
                    Interpolation.LINEAR, 0, 0, 0, 0);
        }
        return null;
    }

    private static Interpolation interpolationFromString(String interp) {
        if ("CONSTANT".equals(interp)) return Interpolation.CONSTANT;
        if ("BEZIER".equals(interp)) return Interpolation.BEZIER;
        return Interpolation.LINEAR;
    }

    public void apply(BobjModel model, float frame) {
        for (BobjModel.Bone bone : model.orderedBones) bone.resetPose();
        for (Group g : groups) {
            BobjModel.Bone bone = model.bones.get(g.bone);
            if (bone == null) continue;
            for (Channel channel : g.channels) channel.apply(bone, frame);
        }
    }
}
