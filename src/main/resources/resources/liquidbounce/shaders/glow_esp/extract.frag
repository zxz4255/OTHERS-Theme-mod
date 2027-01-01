#version 330
#extension GL_ARB_separate_shader_objects : require

// GlowESP Pass 1: Half-resolution exact 2x2 box silhouette mask extractor.
// Preserves thin 1px distant entities/dropped items with zero shimmer while cutting blur pixel count by 4x.

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D outlineTex;
uniform sampler2D depthTex;

layout(std140) uniform GlowEspData {
    vec4 uEffect; // x = invSrcW, y = invSrcH, z = strength, w = handFlag (1 = held item)
    vec4 uColor;  // rgba = chosen glow/shadow color
    vec4 uDir;    // unused in extract pass
    vec4 uPairs0;
    vec4 uPairs1;
    vec4 uPairs2;
};

const vec3 RESERVED_KEY = vec3(3.0, 249.0, 7.0) / 255.0;
const vec3 KEY_EPS = vec3(1.1 / 255.0);

float sampleMask(vec2 uv, bool isHand) {
    vec4 c = textureLod(outlineTex, uv, 0.0);
    if (isHand) {
        float d = textureLod(depthTex, uv, 0.0).r;
        return max(c.a, step(1e-8, d));
    }
    bool tagged = c.a > 0.001 && all(lessThan(abs(c.rgb - RESERVED_KEY), KEY_EPS));
    return tagged ? c.a : 0.0;
}

void main() {
    vec2 h = uEffect.xy * 0.5;
    bool isHand = uEffect.w > 0.5;
    float m =
        sampleMask(texCoord0 + vec2(-h.x, -h.y), isHand) +
        sampleMask(texCoord0 + vec2( h.x, -h.y), isHand) +
        sampleMask(texCoord0 + vec2(-h.x,  h.y), isHand) +
        sampleMask(texCoord0 + vec2( h.x,  h.y), isHand);
    fragColor = vec4(m * 0.25, 0.0, 0.0, 1.0);
}
