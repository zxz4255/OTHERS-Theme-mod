#version 330
#extension GL_ARB_separate_shader_objects : require

// GlowESP Pass 2 & 3: Half-resolution separable 1D hardware-bilinear Gaussian blur.
// Up to 5 pre-folded symmetric linear tap pairs (max 11 cache-coherent fetches per pixel, zero trig/exp).

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D blurSrc;

layout(std140) uniform GlowEspData {
    vec4 uEffect; // x = invSrcW, y = invSrcH, z = strength, w = handFlag
    vec4 uColor;  // rgba = chosen glow/shadow color
    vec4 uDir;    // xy = 1D texel step (H or V), z = pairCount (1..5), w = w0 (center weight)
    vec4 uPairs0; // x = off1, y = w1, z = off2, w = w2
    vec4 uPairs1; // x = off3, y = w3, z = off4, w = w4
    vec4 uPairs2; // x = off5, y = w5, z = power, w = unused
};

void main() {
    vec2 stepDir = uDir.xy;
    int pairs = int(uDir.z + 0.5);
    float acc = textureLod(blurSrc, texCoord0, 0.0).r * uDir.w;

    vec2 o1 = stepDir * uPairs0.x;
    acc += (textureLod(blurSrc, texCoord0 + o1, 0.0).r + textureLod(blurSrc, texCoord0 - o1, 0.0).r) * uPairs0.y;

    if (pairs >= 2) {
        vec2 o2 = stepDir * uPairs0.z;
        acc += (textureLod(blurSrc, texCoord0 + o2, 0.0).r + textureLod(blurSrc, texCoord0 - o2, 0.0).r) * uPairs0.w;
    }
    if (pairs >= 3) {
        vec2 o3 = stepDir * uPairs1.x;
        acc += (textureLod(blurSrc, texCoord0 + o3, 0.0).r + textureLod(blurSrc, texCoord0 - o3, 0.0).r) * uPairs1.y;
    }
    if (pairs >= 4) {
        vec2 o4 = stepDir * uPairs1.z;
        acc += (textureLod(blurSrc, texCoord0 + o4, 0.0).r + textureLod(blurSrc, texCoord0 - o4, 0.0).r) * uPairs1.w;
    }
    if (pairs >= 5) {
        vec2 o5 = stepDir * uPairs2.x;
        acc += (textureLod(blurSrc, texCoord0 + o5, 0.0).r + textureLod(blurSrc, texCoord0 - o5, 0.0).r) * uPairs2.y;
    }

    fragColor = vec4(acc, 0.0, 0.0, 1.0);
}
