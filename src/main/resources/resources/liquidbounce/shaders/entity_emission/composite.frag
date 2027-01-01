#version 330
#extension GL_ARB_separate_shader_objects : require

// EntityEmission Composite: Realistic, soft, physically-inspired dual-scale entity self-emission.
// Combines:
//   1. True entity self-lit body radiance (inside silhouette)
//   2. Soft inward subsurface rim wrap along the silhouette edge
//   3. Tight near corona bloom (half-res Gaussian)
//   4. Wide soft atmospheric scatter halo (quarter-res Gaussian)
//   5. Warm/cool temperature shift + soft ACES filmic shoulder roll-off (never harsh clipped neon!)

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D nearBloom;
uniform sampler2D wideBloom;
uniform sampler2D outlineTex;
uniform sampler2D sceneTex;

layout(std140) uniform EntityEmissionData {
    vec4 uEffect;  // x = invSrcW, y = invSrcH, z = intensity, w = timeSec
    vec4 uTint;    // rgb = tint color, a = selfColorMix (0..1)
    vec4 uCore;    // x = coreBrightness, y = rimGlow, z = softness, w = warmth (-1..1)
    vec4 uScale;   // x = nearGain, y = outerGain, z = pulseMul, w = lumaThreshold
    vec4 uDir;
    vec4 uPairs0;
    vec4 uPairs1;
    vec4 uPairs2;
};

const vec3 EMISSION_KEY = vec3(247.0, 5.0, 249.0) / 255.0;
const vec3 KEY_EPS = vec3(1.2 / 255.0);

float sampleMaskFull(vec2 uv) {
    vec4 o = textureLod(outlineTex, uv, 0.0);
    bool hit = o.a > 0.001 && all(lessThan(abs(o.rgb - EMISSION_KEY), KEY_EPS));
    return hit ? o.a : 0.0;
}

vec3 applyWarmth(vec3 c, float w) {
    vec3 warm = vec3(1.16, 1.01, 0.80);
    vec3 cool = vec3(0.80, 0.99, 1.18);
    vec3 mult = w >= 0.0 ? mix(vec3(1.0), warm, w) : mix(vec3(1.0), cool, -w);
    return c * mult;
}

// Soft filmic shoulder roll-off prevents ugly flat neon clipping when multiple entities overlap
vec3 softRollOff(vec3 x) {
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}

void main() {
    float intensity = uEffect.z * uScale.z;
    if (intensity <= 0.001) {
        discard;
    }

    vec4 nearB = textureLod(nearBloom, texCoord0, 0.0);
    vec4 wideB = textureLod(wideBloom, texCoord0, 0.0);

    // Ultra-fast empty-pixel early out (~90%+ of screen never touches full-res outline/scene textures!)
    if (nearB.a <= 0.001 && wideB.a <= 0.001) {
        discard;
    }

    float centerMask = sampleMaskFull(texCoord0);
    float softness = max(uCore.z, 0.35);

    // Normalize blurred premultiplied RGB smoothly to preserve true entity hue at outer edges
    float nearCov = pow(clamp(nearB.a, 0.0, 1.0), softness * 0.72);
    float wideCov = pow(clamp(wideB.a, 0.0, 1.0), softness);

    vec3 nearHue = nearB.a > 0.0005 ? (nearB.rgb / nearB.a) : uTint.rgb;
    vec3 wideHue = wideB.a > 0.0005 ? (wideB.rgb / wideB.a) : uTint.rgb;

    vec3 emissive = vec3(0.0);

    // Outer atmospheric dual-scale halo (softly faded across the body boundary for seamless integration)
    float outerFactor = 1.0 - centerMask * 0.65;
    emissive += nearHue * nearCov * uScale.x * outerFactor;
    emissive += wideHue * wideCov * uScale.y * outerFactor;

    if (centerMask > 0.01) {
        // Inside entity silhouette: genuine physical self-illumination + creamy subsurface rim wrap
        vec3 scene = max(textureLod(sceneTex, texCoord0, 0.0).rgb, vec3(0.0));
        vec3 bodyCol = mix(uTint.rgb, scene, uTint.a);
        float bodyLuma = dot(scene, vec3(0.2126, 0.7152, 0.0722));
        float lift = uCore.x * mix(0.68, 1.28, smoothstep(0.05, 0.85, bodyLuma));
        emissive += bodyCol * lift * centerMask;

        // Soft inward edge wrap (strong where blurred coverage drops near the silhouette boundary!)
        float rim = clamp((1.0 - smoothstep(0.32, 0.86, nearB.a)) * centerMask * 2.1, 0.0, 1.0);
        vec3 rimCol = mix(bodyCol, vec3(1.0), 0.25);
        emissive += rimCol * rim * uCore.y * 0.85;
    }

    emissive = applyWarmth(emissive * intensity, uCore.w);
    // Gentle filmic shoulder keeps bright halos dreamy, natural, and soft
    vec3 outCol = softRollOff(emissive);

    if (dot(outCol, vec3(1.0)) < 0.002) {
        discard;
    }

    fragColor = vec4(outCol, 0.0);
}
