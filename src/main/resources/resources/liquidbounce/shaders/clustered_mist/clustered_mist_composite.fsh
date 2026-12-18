#version 330
#extension GL_ARB_separate_shader_objects : require

// Depth-Aware Bilateral Mist Upsample + Scene Forward-Scattering Blur Composite.
// Preserves crisp foreground walls/hands (never bleeds mist onto foreground occluders)
// while softly blurring background objects seen through dense mist clusters.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D MistSampler;
uniform sampler2D SceneBlurSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform ClusteredMistCompositeData {
    vec4 uMeta;      // xy = halfResSize, z = proj[2][2], w = proj[3][2]
    vec4 uDepthConv; // x = clipZScale, y = clipZBias, z = reversedZ (>0.5), w = sceneScatterBlur (0..1)
};

float linearEyeDepth(vec2 uv) {
    float d = textureLod(DepthSampler, clamp(uv, vec2(0.0005), vec2(0.9995)), 0.0).r;
    bool isSky = (uDepthConv.z > 0.5) ? (d <= 0.000001) : (d >= 0.999999);
    if (isSky) return 256.0;
    float clipZ = d * uDepthConv.x + uDepthConv.y;
    float denom = abs(clipZ + uMeta.z);
    if (denom < 0.00001) return 256.0;
    return min(256.0, abs(uMeta.w) / denom);
}

void gatherMist(vec2 px, float wBilinear, float refDepth, vec2 halfSize, inout vec4 acc, inout float wSum) {
    vec2 uv = (clamp(px, vec2(0.0), halfSize - 1.0) + 0.5) / halfSize;
    float sampleDepth = linearEyeDepth(uv);
    float diff = abs(sampleDepth - refDepth) / max(0.38, refDepth * 0.04);
    // Reject mist samples from deeper background behind a foreground wall edge
    float occluderGuard = (refDepth + 0.25 < sampleDepth) ? exp(-diff * 2.4) : exp(-diff * 0.85);
    float w = wBilinear * (occluderGuard + 0.0001);
    acc += textureLod(MistSampler, uv, 0.0) * w;
    wSum += w;
}

void main() {
    vec2 halfSize = max(uMeta.xy, vec2(1.0));
    vec2 px = texCoord * halfSize - 0.5;
    vec2 base = floor(px);
    vec2 f = fract(px);
    float refDepth = linearEyeDepth(texCoord);

    vec4 mistPremul = vec4(0.0);
    float wSum = 0.0;
    gatherMist(base, (1.0 - f.x) * (1.0 - f.y), refDepth, halfSize, mistPremul, wSum);
    gatherMist(base + vec2(1.0, 0.0), f.x * (1.0 - f.y), refDepth, halfSize, mistPremul, wSum);
    gatherMist(base + vec2(0.0, 1.0), (1.0 - f.x) * f.y, refDepth, halfSize, mistPremul, wSum);
    gatherMist(base + vec2(1.0, 1.0), f.x * f.y, refDepth, halfSize, mistPremul, wSum);
    mistPremul /= max(wSum, 0.0001);

    float mistAlpha = clamp(mistPremul.a, 0.0, 0.95);
    if (mistAlpha <= 0.002) discard;

    vec3 mistRgb = mistPremul.rgb / max(mistPremul.a, 0.0001);
    vec3 blurredScene = textureLod(SceneBlurSampler, texCoord, 0.0).rgb;

    // Forward light scattering: blend blurred background scene into the mist veil before tinting
    float scatterMix = clamp(uDepthConv.w * (0.35 + 0.65 * mistAlpha), 0.0, 0.72);
    vec3 compositeRgb = mix(mistRgb, mix(blurredScene, mistRgb, 0.68), scatterMix);
    float outAlpha = clamp(mistAlpha + mistAlpha * (1.0 - mistAlpha) * scatterMix * 0.45, 0.0, 0.96);

    // Premultiplied output for BlendFunction(ONE, ONE_MINUS_SRC_ALPHA)
    fragColor = vec4(compositeRgb * outAlpha, outAlpha);
}
