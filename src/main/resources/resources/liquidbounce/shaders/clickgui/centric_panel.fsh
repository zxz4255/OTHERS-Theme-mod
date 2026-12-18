#version 330
#extension GL_ARB_separate_shader_objects : require

// Dedicated Pixel-Exact Centered ClickGUI Glass Panel Shader
// Matches lossless 2400x1080 reference screenshots (`212336555.png`, `215340633.png`):
// - Exact circular rounded rectangle SDF (default R = 10px at 2400x1080 / 5px at 0.5x GUI scale)
// - Multi-layer soft ambient outer drop shadow + crisp dark contact ring
// - Live frosted blurred world backdrop transmission (~17% day/night balanced)
// - Dual-source teal-navy internal glass gradient:
//     * Left rail: deep ocean slate (#061116)
//     * Sidebar: subtle cyan-teal ambient bloom (#0b1e23 .. #0d2b31)
//     * Main pane: clean dark ocean-navy (#0a141c .. #0b1720)
// - Ultra-subtle 1px frosted glass outer edge bevel sheen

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
        // Subtle downward offset contact shadow + broad ambient occlusion halo
        float dOff = sdRoundedBox(p - vec2(0.0, spread * 0.14), halfSize, vRadii);
        float outside = max(dOff, 0.0);
        float halo = exp(-(outside * outside) / max(spread * spread * 0.55, 1.0));
        float contact = exp(-outside / max(spread * 0.22, 0.8));
        float mask = 1.0 - smoothstep(0.0, aa * 1.5, -d); // Keep outside panel only
        float alpha = clamp((halo * 0.42 + contact * 0.26) * vColor.a * mask, 0.0, 0.72);
        if (alpha <= 0.002) discard;
        fragColor = vec4(vColor.rgb, alpha);
        return;
    }

    // Mode >= 100.0: Crisp ultra-subtle 1px frosted glass bevel rim
    if (vMode >= 100.0) {
        float rimW = max(vMode - 100.0, 0.5);
        float edge = 1.0 - smoothstep(0.0, rimW + aa, abs(d + rimW * 0.5));
        float inside = 1.0 - smoothstep(-aa * 0.5, aa * 0.5, d);
        // Stronger delicate cyan-white catchlight along top & upper-left edges
        vec2 uv = clamp((p + halfSize) / (halfSize * 2.0), 0.0, 1.0);
        float topCatch = mix(1.25, 0.55, uv.y);
        float leftCatch = mix(1.15, 0.75, uv.x);
        float a = clamp(edge * inside * vColor.a * topCatch * leftCatch, 0.0, 0.35);
        if (a <= 0.002) discard;
        fragColor = vec4(vColor.rgb, a);
        return;
    }

    // Mode 1..65: Main frosted translucent teal-navy glass body
    float alphaClip = 1.0 - smoothstep(-aa * 0.5, aa * 0.5, d);
    if (alphaClip <= 0.002) discard;

    float opacityBucket = floor(vMode);
    float opacity = clamp(opacityBucket / 64.0, 0.05, 1.0);
    // `fract(vMode)` encodes `blurMix` (0..0.95) -> how much blurred world bleeds softly through
    float worldBleed = clamp(fract(vMode), 0.0, 0.95);

    vec2 uv = clamp((p + halfSize) / (halfSize * 2.0), 0.0, 1.0);

    // Sample blurred live world framebuffer (soft frost transmission matching day vs night shots!)
    vec2 screenUv = clamp(vScreen, vec2(0.001), vec2(0.999));
    vec3 worldBlur = texture(Sampler0, screenUv).rgb;
    // Slight desaturation & darken keeps cyan/white typography razor-sharp even in bright daylight
    float wLuma = dot(worldBlur, vec3(0.299, 0.587, 0.114));
    vec3 frostedWorld = mix(vec3(wLuma), worldBlur, 0.72) * 0.62;

    // Exact 2D tonal map measured from lossless `215340633.png` & `212336555.png`:
    //   rail (u = 0..0.068):   deep dark ocean slate  #061116 -> #071920 at top
    //   sidebar (0.068..0.29): soft cyan-teal glow    #0c1e23 -> #0d2b30 bloom
    //   main (0.29..1.0):      clean abyss ocean-navy #0a141c -> #0b1720 top header
    vec3 railCol = mix(vec3(0.027, 0.098, 0.125), vec3(0.022, 0.066, 0.084), smoothstep(0.0, 0.85, uv.y));
    vec3 sideBase = mix(vec3(0.044, 0.116, 0.136), vec3(0.036, 0.104, 0.118), uv.y);
    vec3 mainBase = mix(vec3(0.043, 0.090, 0.126), vec3(0.039, 0.082, 0.112), uv.y);

    // Soft smooth zone blends (no harsh solid borders, just airy glass luminance steps!)
    float toSide = smoothstep(0.060, 0.078, uv.x);
    float toMain = smoothstep(0.275, 0.308, uv.x);
    vec3 tint = mix(railCol, sideBase, toSide);
    tint = mix(tint, mainBase, toMain);

    // Signature dual-source subtle cyan-teal ambient bloom behind sidebar top & bottom-left
    float gTop = exp(-dot((uv - vec2(0.16, 0.09)) * vec2(2.4, 2.2), (uv - vec2(0.16, 0.09)) * vec2(2.4, 2.2)));
    float gBot = exp(-dot((uv - vec2(0.18, 0.96)) * vec2(2.2, 2.6), (uv - vec2(0.18, 0.96)) * vec2(2.2, 2.6)));
    float gHdr = exp(-dot((uv - vec2(0.72, 0.02)) * vec2(2.0, 4.2), (uv - vec2(0.72, 0.02)) * vec2(2.0, 4.2)));
    tint += vec3(0.008, 0.036, 0.042) * (gTop * 0.85 + gBot * 0.95);
    tint += vec3(0.004, 0.016, 0.026) * gHdr;

    // Combine frosted world bleed with exact measured glass tint
    vec3 bodyColor = mix(tint, frostedWorld + tint * 0.65, worldBleed * 0.34);

    // Subtle micro-dither breaks 8-bit gradient banding completely!
    float dither = (fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) * (1.0 / 255.0);
    bodyColor = clamp(bodyColor + dither, 0.0, 1.0);

    // Multiply subtle user color tint & output crisp anti-aliased alpha
    vec3 outRgb = bodyColor * mix(vec3(1.0), vColor.rgb, 0.12);
    fragColor = vec4(outRgb, opacity * alphaClip);
}
