#version 330
#extension GL_ARB_separate_shader_objects : require

// EntityEmission Pass 1: Half-resolution 2x2 box silhouette + real scene-albedo extractor.
// Stores premultiplied emissive RGB in .rgb and silhouette coverage mask in .a.

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D outlineTex;
uniform sampler2D sceneTex;

layout(std140) uniform EntityEmissionData {
    vec4 uEffect;  // x = invSrcW, y = invSrcH, z = intensity, w = timeSec
    vec4 uTint;    // rgb = tint color, a = selfColorMix (0..1)
    vec4 uCore;    // x = coreBrightness, y = rimGlow, z = softness, w = warmth (-1..1)
    vec4 uScale;   // x = nearGain, y = outerGain, z = pulseMul, w = lumaThreshold
    vec4 uDir;     // xy = blur step, z = pairCount, w = w0
    vec4 uPairs0;
    vec4 uPairs1;
    vec4 uPairs2;
};

const vec3 EMISSION_KEY = vec3(247.0, 5.0, 249.0) / 255.0;
const vec3 KEY_EPS = vec3(1.2 / 255.0);

vec4 sampleKey(vec2 uv) {
    vec4 o = textureLod(outlineTex, uv, 0.0);
    bool hit = o.a > 0.001 && all(lessThan(abs(o.rgb - EMISSION_KEY), KEY_EPS));
    if (!hit) return vec4(0.0);
    vec3 scene = max(textureLod(sceneTex, uv, 0.0).rgb, vec3(0.0));
    // Natural physical weighting: brighter albedo pixels radiate slightly stronger than deep dark creases
    float luma = dot(scene, vec3(0.2126, 0.7152, 0.0722));
    float lumWeight = mix(0.62, 1.38, smoothstep(uScale.w, 0.88, luma));
    vec3 baseCol = mix(uTint.rgb, scene, uTint.a);
    // Guarantee soft baseline luminance even on very dark armor/skins when selfColorMix is high
    float baseLum = dot(baseCol, vec3(0.2126, 0.7152, 0.0722));
    vec3 liftedCol = baseCol + mix(uTint.rgb, vec3(0.85, 0.90, 1.0), 0.35) * max(0.0, 0.22 - baseLum) * 0.8;
    float m = o.a;
    return vec4(liftedCol * lumWeight * m, m);
}

void main() {
    vec2 h = uEffect.xy * 0.5;
    vec4 acc =
        sampleKey(texCoord0 + vec2(-h.x, -h.y)) +
        sampleKey(texCoord0 + vec2( h.x, -h.y)) +
        sampleKey(texCoord0 + vec2(-h.x,  h.y)) +
        sampleKey(texCoord0 + vec2( h.x,  h.y));
    fragColor = acc * 0.25;
}
