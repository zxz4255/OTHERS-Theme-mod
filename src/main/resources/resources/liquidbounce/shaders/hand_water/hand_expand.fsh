#version 330
#extension GL_ARB_separate_shader_objects : require

// Exact Bestmyau / Onyx separable silhouette dilation pass (onyx_hand_expand.fsh)

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0;

layout(std140) uniform HandWaterFilterData {
    vec4 uSourceAndDir; // xy = uSourceSize, zw = uDirection
    vec4 uFilterParams; // x = uPadding / uRadius, y = unused, z = unused, w = unused
};

const int MAX_STEPS = 24;

void main() {
    vec2 sourceSize = max(uSourceAndDir.xy, vec2(1.0));
    vec2 direction = uSourceAndDir.zw;
    float padding = uFilterParams.x;

    vec2 texel = direction / sourceSize;
    vec4 widest = texture(Sampler0, texCoord);
    int steps = int(clamp(ceil(padding), 0.0, float(MAX_STEPS)));

    for (int i = 1; i <= MAX_STEPS; i++) {
        if (i > steps) break;

        vec4 forward = texture(Sampler0, clamp(texCoord + texel * float(i), vec2(0.0), vec2(1.0)));
        vec4 backward = texture(Sampler0, clamp(texCoord - texel * float(i), vec2(0.0), vec2(1.0)));

        if (forward.a > widest.a) widest = forward;
        if (backward.a > widest.a) widest = backward;
    }

    fragColor = widest;
}
