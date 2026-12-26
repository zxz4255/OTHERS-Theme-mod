#version 330
#extension GL_ARB_separate_shader_objects : require

// Exact Bestmyau / Onyx separable linear-sampled Gaussian contour smoother (onyx_hand_smooth.fsh)

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0;

layout(std140) uniform HandWaterFilterData {
    vec4 uSourceAndDir; // xy = uSourceSize, zw = uDirection
    vec4 uFilterParams; // x = uRadius, y = unused, z = unused, w = unused
};

const int MAX_TAPS = 16;

void main() {
    vec4 center = texture(Sampler0, texCoord);
    float radius = uFilterParams.x;

    if (radius < 0.05) {
        fragColor = center;
        return;
    }

    float sigma = max(radius * 0.5, 0.5);
    float denominator = 2.0 * sigma * sigma;
    vec2 texel = uSourceAndDir.zw / max(uSourceAndDir.xy, vec2(1.0));
    int taps = int(clamp(ceil(radius * 0.5), 1.0, float(MAX_TAPS)));

    vec4 sum = center;
    float weightSum = 1.0;

    for (int i = 0; i < MAX_TAPS; i++) {
        if (i >= taps) break;

        float inner = float(2 * i + 1);
        float outer = inner + 1.0;
        float innerWeight = exp(-(inner * inner) / denominator);
        float outerWeight = exp(-(outer * outer) / denominator);
        float weight = innerWeight + outerWeight;
        float offset = (inner * innerWeight + outer * outerWeight) / weight;

        sum += (texture(Sampler0, clamp(texCoord + texel * offset, vec2(0.0), vec2(1.0)))
              + texture(Sampler0, clamp(texCoord - texel * offset, vec2(0.0), vec2(1.0)))) * weight;
        weightSum += 2.0 * weight;
    }

    fragColor = sum / weightSum;
}
