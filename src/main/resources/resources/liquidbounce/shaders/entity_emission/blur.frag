#version 330
#extension GL_ARB_separate_shader_objects : require

// EntityEmission Pass 2 & 3: Separable 1D hardware-bilinear RGBA Gaussian blur.
// Blurs BOTH real entity RGB colors and silhouette coverage simultaneously for true colored emission.

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D blurSrc;

layout(std140) uniform EntityEmissionData {
    vec4 uEffect;
    vec4 uTint;
    vec4 uCore;
    vec4 uScale;
    vec4 uDir;    // xy = 1D texel step (H or V), z = pairCount (1..5), w = w0
    vec4 uPairs0; // x = off1, y = w1, z = off2, w = w2
    vec4 uPairs1; // x = off3, y = w3, z = off4, w = w4
    vec4 uPairs2; // x = off5, y = w5
};

void main() {
    vec2 stepDir = uDir.xy;
    int pairs = int(uDir.z + 0.5);
    vec4 acc = textureLod(blurSrc, texCoord0, 0.0) * uDir.w;

    vec2 o1 = stepDir * uPairs0.x;
    acc += (textureLod(blurSrc, texCoord0 + o1, 0.0) + textureLod(blurSrc, texCoord0 - o1, 0.0)) * uPairs0.y;

    if (pairs >= 2) {
        vec2 o2 = stepDir * uPairs0.z;
        acc += (textureLod(blurSrc, texCoord0 + o2, 0.0) + textureLod(blurSrc, texCoord0 - o2, 0.0)) * uPairs0.w;
    }
    if (pairs >= 3) {
        vec2 o3 = stepDir * uPairs1.x;
        acc += (textureLod(blurSrc, texCoord0 + o3, 0.0) + textureLod(blurSrc, texCoord0 - o3, 0.0)) * uPairs1.y;
    }
    if (pairs >= 4) {
        vec2 o4 = stepDir * uPairs1.z;
        acc += (textureLod(blurSrc, texCoord0 + o4, 0.0) + textureLod(blurSrc, texCoord0 - o4, 0.0)) * uPairs1.w;
    }
    if (pairs >= 5) {
        vec2 o5 = stepDir * uPairs2.x;
        acc += (textureLod(blurSrc, texCoord0 + o5, 0.0) + textureLod(blurSrc, texCoord0 - o5, 0.0)) * uPairs2.y;
    }

    fragColor = acc;
}
