#version 330
#extension GL_ARB_separate_shader_objects : require

// Exact Bestmyau / Onyx hand silhouette mask pass (onyx_hand_mask.fsh)
// Extracts a clean binary alpha mask from the offscreen MC 26.3 hand capture
// (checking both depth buffer and color alpha so swords, blocks, shields,
// totems, and translucent items produce a rock-solid silhouette).

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D CaptureColor;
uniform sampler2D CaptureDepth;

void main() {
    float d = textureLod(CaptureDepth, texCoord, 0.0).r;
    float a = texture(CaptureColor, texCoord).a;
    if (d <= 1e-5 && a < 0.1) {
        fragColor = vec4(0.0);
        return;
    }
    fragColor = vec4(1.0);
}
