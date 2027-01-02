#version 330
#extension GL_ARB_separate_shader_objects : require

// Dedicated Live-Color-Adjustable Centered ClickGUI Glass Panel Shader
// - Exact circular rounded rectangle SDF
// - Multi-layer soft ambient outer drop shadow + crisp dark contact ring
// - Live frosted blurred world backdrop transmission
// - User-adjustable rail/sidebar/main glass tint (vColor in body mode 1..65)
// - User-adjustable dual-source internal ambient glow (vColor in glow mode >= 200.0)
// - Ultra-subtle 1px frosted glass outer edge bevel sheen (vColor in rim mode 100..199)

layout(location = 0) in vec2 vLocalPos;
layout(location = 1) in vec4 vColor;
layout(location = 2) flat in vec2 vHalfSize;
layout(location = 3) flat in vec4 vRadii;
layout(location = 4) in vec2 vScreen;
layout(location = 5) flat in float vMode;

layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0; // Blurred world backdrop from ClickGuiGlassBackdrop

float sdRoundedBox(vec2 p, vec2 b, vec4 r) {
    vec2 s = vec2(p.x > 0.0 ? r.y : r.x, p.x > 0.0 ? r.z : r.w);
    float rad = p.y > 0.0 ? s.y : s.x;
    vec2 q = abs(p) - b + vec2(rad);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rad;
}

void main() {
    vec2 p = vLocalPos;
    vec2 halfSize = max(vHalfSize, vec2(1.0));
    float d = sdRoundedBox(p, halfSize, vRadii);
    float aa = max(fwidth(d), 0.5);

    // Mode < 0.0: Multi-layer soft ambient outer drop shadow
    if (vMode < 0.0) {
        float spread = max(-vMode, 1.0);
        float dOff = sdRoundedBox(p - vec2(0.0, spread * 0.14), halfSize, vRadii);
        float outside = max(dOff, 0.0);
        float halo = exp(-(outside * outside) / max(spread * spread * 0.55, 1.0));
        float contact = exp(-outside / max(spread * 0.22, 0.8));
        float mask = 1.0 - smoothstep(0.0, aa * 1.5, -d);
        float alpha = clamp((halo * 0.42 + contact * 0.26) * vColor.a * mask, 0.0, 0.72);
        if (alpha <= 0.002) discard;
        fragColor = vec4(vColor.rgb, alpha);
        return;
    }

    // Mode >= 200.0: Live user-adjustable dual-source internal ambient glow
    if (vMode >= 200.0) {
        float alphaClip = 1.0 - smoothstep(-aa * 0.5, aa * 0.5, d);
        if (alphaClip <= 0.002) discard;
        float glowStr = clamp(vMode - 200.0, 0.0, 2.5);
        vec2 uv = clamp((p + halfSize) / (halfSize * 2.0), 0.0, 1.0);
        vec2 dTop = (uv - vec2(0.16, 0.09)) * vec2(2.4, 2.2);
        vec2 dBot = (uv - vec2(0.18, 0.96)) * vec2(2.2, 2.6);
        vec2 dHdr = (uv - vec2(0.72, 0.02)) * vec2(2.0, 4.2);
        float gTop = exp(-dot(dTop, dTop));
        float gBot = exp(-dot(dBot, dBot));
        float gHdr = exp(-dot(dHdr, dHdr));
        float glowAlpha = clamp((gTop * 0.085 + gBot * 0.095 + gHdr * 0.045) * glowStr * vColor.a * alphaClip, 0.0, 0.45);
        if (glowAlpha <= 0.002) discard;
        fragColor = vec4(vColor.rgb, glowAlpha);
        return;
    }

    // Mode 100..199: Crisp ultra-subtle 1px frosted glass bevel rim
    if (vMode >= 100.0) {
        float rimW = max(vMode - 100.0, 0.5);
        float edge = 1.0 - smoothstep(0.0, rimW + aa, abs(d + rimW * 0.5));
        float inside = 1.0 - smoothstep(-aa * 0.5, aa * 0.5, d);
        vec2 uv = clamp((p + halfSize) / (halfSize * 2.0), 0.0, 1.0);
        float topCatch = mix(1.25, 0.55, uv.y);
        float leftCatch = mix(1.15, 0.75, uv.x);
        float a = clamp(edge * inside * vColor.a * topCatch * leftCatch, 0.0, 0.42);
        if (a <= 0.002) discard;
        fragColor = vec4(vColor.rgb, a);
        return;
    }

    // Mode 1..65: Main frosted translucent glass body tinted cleanly by user panel color (`vColor.rgb`)
    float alphaClip = 1.0 - smoothstep(-aa * 0.5, aa * 0.5, d);
    if (alphaClip <= 0.002) discard;

    float opacityBucket = floor(vMode);
    float opacity = clamp(opacityBucket / 64.0, 0.05, 1.0);
    float worldBleed = clamp(fract(vMode), 0.0, 0.95);

    vec2 uv = clamp((p + halfSize) / (halfSize * 2.0), 0.0, 1.0);

    vec2 screenUv = clamp(vScreen, vec2(0.001), vec2(0.999));
    vec3 worldBlur = texture(Sampler0, screenUv).rgb;
    float wLuma = dot(worldBlur, vec3(0.299, 0.587, 0.114));
    vec3 frostedWorld = mix(vec3(wLuma), worldBlur, 0.72) * 0.62;

    // Derive crisp 3-pane tonal depth (rail / sidebar / main) from the user-chosen panel color!
    vec3 baseCol = vColor.rgb;
    vec3 railCol = mix(baseCol * 0.72, baseCol * 0.56, smoothstep(0.0, 0.85, uv.y));
    vec3 sideBase = mix(baseCol * 1.18 + vec3(0.006), baseCol * 1.02, uv.y);
    vec3 mainBase = mix(baseCol * 1.04 + vec3(0.004), baseCol * 0.90, uv.y);

    float toSide = smoothstep(0.060, 0.078, uv.x);
    float toMain = smoothstep(0.275, 0.308, uv.x);
    vec3 tint = mix(railCol, sideBase, toSide);
    tint = mix(tint, mainBase, toMain);

    vec3 bodyColor = mix(tint, frostedWorld + tint * 0.65, worldBleed * 0.34);

    // Subtle micro-dither breaks 8-bit gradient banding
    float dither = (fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) * (1.0 / 255.0);
    bodyColor = clamp(bodyColor + dither, 0.0, 1.0);

    fragColor = vec4(bodyColor, opacity * alphaClip);
}
