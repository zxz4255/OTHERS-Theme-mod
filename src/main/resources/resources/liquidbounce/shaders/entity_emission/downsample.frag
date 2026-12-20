#version 330
#extension GL_ARB_separate_shader_objects : require

// EntityEmission: Fast 4-tap bilinear downsample (half-res -> quarter-res) for wide atmospheric scatter.

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D srcTex;

layout(std140) uniform EntityEmissionData {
    vec4 uEffect; // xy = invSrcW, invSrcH
    vec4 uTint;
    vec4 uCore;
    vec4 uScale;
    vec4 uDir;
    vec4 uPairs0;
    vec4 uPairs1;
    vec4 uPairs2;
};

void main() {
    vec2 h = uEffect.xy * 0.5;
    vec4 c =
        textureLod(srcTex, texCoord0 + vec2(-h.x, -h.y), 0.0) +
        textureLod(srcTex, texCoord0 + vec2( h.x, -h.y), 0.0) +
        textureLod(srcTex, texCoord0 + vec2(-h.x,  h.y), 0.0) +
        textureLod(srcTex, texCoord0 + vec2( h.x,  h.y), 0.0);
    fragColor = c * 0.25;
}
