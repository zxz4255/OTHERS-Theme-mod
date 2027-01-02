#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

layout(location = 0) in vec2 vUvOverW;
layout(location = 1) in vec4 vColor;
layout(location = 2) flat in ivec2 vParams1;
layout(location = 3) flat in ivec2 vParams2;
layout(location = 4) in float vInvW;

layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0; // RGBA oil painting (canvas.png / crescent.png / halo_ring.png)
uniform sampler2D Sampler1; // RGBA feature mask (R: 3D depth, G: brushstroke tangent, B: star/gold mask, A: village lights)

const float PI = 3.14159265;
const float TAU = 6.28318530;

// FX bitmask flags in vParams1.y (bits 3..14)
const int FX_STARLIGHT      = 8;     // 1 << 3
const int FX_PARALLAX       = 16;    // 1 << 4
const int FX_PAINT_FLOW     = 32;    // 1 << 5
const int FX_TWINKLE        = 64;    // 1 << 6
const int FX_MOON_HALO      = 128;   // 1 << 7
const int FX_GOLD_SHEEN     = 256;   // 1 << 8
const int FX_VILLAGE_LIGHTS = 512;   // 1 << 9
const int FX_DEEP_SKY       = 1024;  // 1 << 10
const int FX_CLOUD_SWIRL    = 2048;  // 1 << 11
const int FX_RIPPLES        = 4096;  // 1 << 12
const int FX_MOON_ARC       = 8192;  // 1 << 13
const int FX_BRUSH_LIGHT    = 16384; // 1 << 14

float vgHash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float vgNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = vgHash21(i);
    float b = vgHash21(i + vec2(1.0, 0.0));
    float c = vgHash21(i + vec2(0.0, 1.0));
    float d = vgHash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float vgFbm(vec2 p) {
    float s = 0.0;
    float a = 0.5;
    mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    for (int i = 0; i < 4; i++) {
        s += a * vgNoise(p);
        p = rot * p * 2.03 + vec2(11.7, 5.3);
        a *= 0.5;
    }
    return s;
}

// Applies exact video-calibrated 3-palette color grading + Nocturne night-dimming.
vec3 applyVanGoghPalette(vec3 col, float starMask, float wMidnight, float wIris, float nocturneDim) {
    // 1. Midnight Cypress palette: deep slate-cypress night sky while stars stay warm golden-ivory
    vec3 skyMid = col * vec3(0.33, 0.36, 0.35);
    vec3 starMid = col * vec3(0.74, 0.70, 0.86);
    vec3 colMid = mix(skyMid, starMid, clamp(starMask * 1.35, 0.0, 1.0));

    // 2. Iris Twilight palette: Van Gogh Irises silvery lavender-periwinkle with champagne-gold stars
    float blueness = max(col.b - 0.5 * (col.r + col.g), 0.0);
    vec3 colIris = vec3(
        col.r * 1.24 + blueness * 0.66 + col.b * 0.11,
        col.g * 1.17 + blueness * 0.28 + col.b * 0.07,
        col.b * 1.05 + blueness * 0.22
    );
    colIris = clamp(mix(colIris, max(col, colIris), clamp(starMask * 1.25, 0.0, 1.0)), 0.0, 1.0);

    float wCobalt = max(0.0, 1.0 - wMidnight - wIris);
    vec3 graded = col * wCobalt + colMid * wMidnight + colIris * wIris;

    // 3. Nocturne power-button night-dimming (`⏻` bottom-left toggle)
    if (nocturneDim > 0.002) {
        vec3 nocSky = graded * vec3(0.36, 0.38, 0.42);
        vec3 nocStar = graded * vec3(0.80, 0.78, 0.88);
        graded = mix(graded, mix(nocSky, nocStar, clamp(starMask * 1.35, 0.0, 1.0)), nocturneDim);
    }
    return clamp(graded, 0.0, 1.0);
}

// Mode 3: Hand-painted Impasto Oil-Capsule Toggle Switch (`☾` Cobalt Moon OFF <-> `✦` Golden Starlight ON)
vec4 renderImpastoToggle(vec2 uv, float t, float wMidnight, float wIris, float state, float masterAlpha) {
    // Aspect ~ 2.15 : 1, map uv [0..1] to local capsule coords p in [-1.08..1.08] x [-0.50..0.50]
    vec2 p = (uv - 0.5) * vec2(2.16, 1.0);
    float bristle = (vgFbm(vec2(p.x * 7.5 + t * 0.18, p.y * 18.0)) - 0.5) * 0.055;
    float rCap = 0.34;
    vec2 q = abs(p + vec2(0.0, bristle * 0.55)) - vec2(0.46, 0.0);
    float dCap = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rCap + bristle * 0.42;

    float bodyMask = smoothstep(0.038, -0.022, dCap);
    float outerGlow = exp(-max(dCap, 0.0) * 9.5) * (0.14 + 0.48 * state);
    if (bodyMask <= 0.002 && outerGlow <= 0.004) {
        return vec4(0.0);
    }

    // Swirl oil brushstroke streaks inside capsule
    float streak = vgFbm(vec2(p.x * 5.2 - t * (0.20 + 0.25 * state), p.y * 11.5 + sin(p.x * 4.0) * 1.2));
    float ridge = smoothstep(0.28, 0.78, streak);

    // OFF cobalt oil paint vs ON molten cadmium-amber impasto paint
    vec3 offCol = mix(vec3(0.055, 0.145, 0.380), vec3(0.185, 0.365, 0.680), ridge);
    offCol = applyVanGoghPalette(offCol, 0.12 * ridge, wMidnight, wIris, 0.0);

    vec3 onCol = mix(vec3(0.68, 0.43, 0.08), vec3(0.99, 0.84, 0.30), ridge);
    onCol += vec3(0.14, 0.11, 0.03) * smoothstep(0.08, -0.14, dCap);

    vec3 trackCol = mix(offCol, onCol, state);
    // Painted rim highlight along top & bottom brushstroke ridges
    float rimBand = exp(-abs(dCap + 0.025) * 28.0);
    vec3 rimTint = mix(vec3(0.36, 0.56, 0.88), vec3(1.0, 0.92, 0.54), state);
    trackCol = mix(trackCol, rimTint, rimBand * 0.48);

    // Sliding thumb: x goes from -0.43 (OFF, painted Crescent Moon) to +0.43 (ON, radiant Starlight Orb)
    float sCurve = state * state * (3.0 - 2.0 * state);
    vec2 thumbCenter = vec2(mix(-0.43, 0.43, sCurve), 0.0);
    vec2 tp = p - thumbCenter;
    float tr = length(tp);

    // OFF Crescent Moon SDF: circle minus offset circle
    float dMoonOuter = tr - 0.215;
    float dMoonCut = length(tp - vec2(0.085, -0.025)) - 0.185;
    float dMoon = max(dMoonOuter, -dMoonCut);
    float moonMask = smoothstep(0.028, -0.018, dMoon) * (1.0 - sCurve);
    vec3 moonCol = mix(vec3(0.76, 0.85, 0.97), vec3(0.98, 0.95, 0.82), vgNoise(tp * 22.0));

    // ON Starlight Orb + swirling golden corona + 4-point star sparkle
    float orbCore = smoothstep(0.235, 0.02, tr) * sCurve;
    float angT = atan(tp.y, tp.x) + t * 1.6;
    float swirlHalo = exp(-abs(tr - 0.22) * 18.0) * (0.55 + 0.45 * sin(angT * 3.0 + tr * 16.0)) * sCurve;
    float starCross = (exp(-abs(tp.x) * 26.0) * exp(-abs(tp.y) * 7.5) + exp(-abs(tp.y) * 26.0) * exp(-abs(tp.x) * 7.5)) * sCurve;
    float starAmt = clamp(orbCore + swirlHalo * 0.65 + starCross * 0.45, 0.0, 1.0);
    vec3 starCol = mix(vec3(1.0, 0.84, 0.32), vec3(1.0, 0.99, 0.88), clamp(orbCore * 1.2 + starCross * 0.6, 0.0, 1.0));

    vec3 col = trackCol;
    col = mix(col, moonCol, moonMask);
    col = mix(col, starCol, starAmt);

    vec3 glowTint = mix(vec3(0.20, 0.42, 0.85), vec3(1.0, 0.82, 0.28), state);
    float outAlpha = clamp(bodyMask + outerGlow * 0.72, 0.0, 1.0) * masterAlpha;
    vec3 finalRgb = mix(glowTint, col, clamp(bodyMask / max(bodyMask + outerGlow * 0.72, 1e-4), 0.0, 1.0));
    return vec4(finalRgb, outAlpha);
}

// Mode 4: Draggable Golden Star Medallion Orb (`—` minimized portal medallion)
vec4 renderStarMedallionOrb(vec2 uv, float t, float wMidnight, float wIris, float hoverAmt, float masterAlpha) {
    vec2 p = (uv - 0.5) * 2.0;
    float r = length(p);
    if (r > 1.0) {
        return vec4(0.0);
    }
    float ang = atan(p.y, p.x);
    // Swirling cobalt & gold impasto disk inside r < 0.68 + radiant golden brushstroke halo out to r = 0.98
    float swirl = vgFbm(vec2(r * 6.5 - t * 0.45, ang * 2.0 + r * 7.0 - t * 0.9));
    float bodyMask = smoothstep(0.72, 0.58, r);
    float ringWave = exp(-abs(r - 0.64 + 0.03 * sin(ang * 4.0 - t * 2.2)) * 15.0) * (0.65 + 0.35 * swirl);
    float outerAura = exp(-max(r - 0.56, 0.0) * 5.8) * (0.48 + 0.22 * hoverAmt);

    vec3 skyBase = mix(vec3(0.05, 0.14, 0.38), vec3(0.24, 0.48, 0.82), swirl);
    skyBase = applyVanGoghPalette(skyBase, 0.25, wMidnight, wIris, 0.0);

    // Glowing eccentric golden star inside the medallion (matching video梵高ui.mp4 bottom-left detail zoom!)
    vec2 starP = p - vec2(0.08 * cos(t * 0.8), -0.06 + 0.05 * sin(t * 0.9));
    float sr = length(starP);
    float starCore = exp(-sr * 5.2);
    float starRays = (exp(-abs(starP.x) * 16.0) * exp(-abs(starP.y) * 4.5) +
                      exp(-abs(starP.y) * 16.0) * exp(-abs(starP.x) * 4.5)) * 0.55;

    vec3 goldCol = mix(vec3(0.95, 0.72, 0.18), vec3(1.0, 0.97, 0.78), clamp(starCore + starRays, 0.0, 1.0));
    vec3 col = mix(skyBase, goldCol, clamp(starCore * 1.15 + starRays + ringWave * 0.88, 0.0, 1.0));
    col = mix(vec3(1.0, 0.82, 0.30), col, clamp(bodyMask + ringWave * 0.6, 0.0, 1.0));

    float alpha = clamp(bodyMask + ringWave * 0.85 + outerAura * (1.0 - smoothstep(0.78, 1.0, r)), 0.0, 1.0);
    return vec4(col, alpha * masterAlpha);
}

// Mode 5: Feathered Oil-Paint Brushstroke Pill (for `🔍 Search` overlay & Module Settings drawer)
vec4 renderBrushstrokePill(vec2 uv, float t, float wMidnight, float wIris, float nocturneDim, float masterAlpha) {
    // Aspect encoded in state byte: 0..255 maps to aspect [1.5 .. 9.5]
    float aspect = 1.5 + vColor.b * 8.0;
    vec2 p = (uv - 0.5) * vec2(aspect, 1.0);
    float halfX = max(aspect * 0.5 - 0.44, 0.05);
    float bristle = (vgFbm(vec2(p.x * 3.8 + t * 0.12, p.y * 16.0)) - 0.5) * 0.075;
    vec2 q = abs(p + vec2(bristle * 0.8, bristle * 0.45)) - vec2(halfX, 0.04);
    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - 0.38 + bristle * 0.35;

    float fill = smoothstep(0.045, -0.035, d);
    float shadow = exp(-max(d, 0.0) * 6.5) * 0.42;
    if (fill <= 0.002 && shadow <= 0.004) {
        return vec4(0.0);
    }
    float tex = vgFbm(vec2(p.x * 3.2 - t * 0.10, p.y * 12.0));
    vec3 base = mix(vec3(0.035, 0.085, 0.235), vec3(0.105, 0.215, 0.465), tex);
    base = applyVanGoghPalette(base, 0.08, wMidnight, wIris, nocturneDim * 0.5);
    float rim = exp(-abs(d + 0.02) * 26.0) * (0.45 + 0.55 * tex);
    vec3 rimCol = mix(vec3(0.32, 0.54, 0.88), vec3(0.96, 0.82, 0.42), tex * 0.65);
    vec3 rgb = mix(vec3(0.01, 0.02, 0.06), mix(base, rimCol, rim * 0.62), clamp(fill / max(fill + shadow, 1e-4), 0.0, 1.0));
    return vec4(rgb, clamp(fill * 0.94 + shadow * (1.0 - fill), 0.0, 1.0) * masterAlpha);
}

void main() {
    float invW = max(vInvW, 1e-6);
    vec2 uv = vUvOverW / invW;

    float t = float(vParams1.x) * (1.0 / 60.0);
    int mode = vParams1.y & 7;
    int fxFlags = vParams1.y;

    float wMidnight = vColor.r;
    float wIris = vColor.g;
    float stateOrNocturne = vColor.b;
    float masterAlpha = vColor.a;

    if (mode == 3) {
        fragColor = renderImpastoToggle(uv, t, wMidnight, wIris, stateOrNocturne, masterAlpha);
        return;
    }
    if (mode == 4) {
        fragColor = renderStarMedallionOrb(uv, t, wMidnight, wIris, stateOrNocturne, masterAlpha);
        return;
    }
    if (mode == 5) {
        fragColor = renderBrushstrokePill(uv, t, wMidnight, wIris, stateOrNocturne, masterAlpha);
        return;
    }

    // Mode 2: Swirling Golden Impasto Halo Ring around active Crescent Moon dock icon
    if (mode == 2) {
        vec2 c = uv - 0.5;
        float r = length(c);
        // Gentle clockwise rotation + subtle breathing scale
        float rotAng = -t * 0.72;
        float cs = cos(rotAng);
        float sn = sin(rotAng);
        vec2 ruv = vec2(c.x * cs - c.y * sn, c.x * sn + c.y * cs) * (1.0 - 0.035 * sin(t * 2.4)) + 0.5;
        if (ruv.x < 0.0 || ruv.x > 1.0 || ruv.y < 0.0 || ruv.y > 1.0) {
            fragColor = vec4(0.0);
            return;
        }
        vec4 ringSample = texture(Sampler0, ruv);
        float shimmer = 0.88 + 0.18 * sin(atan(c.y, c.x) * 3.0 - t * 3.2);
        vec3 ringRgb = clamp(ringSample.rgb * shimmer + vec3(0.12, 0.09, 0.02) * ringSample.a, 0.0, 1.0);
        // Harmonize subtly in Iris Twilight while keeping warm golden glow
        ringRgb = mix(ringRgb, ringRgb * vec3(1.02, 0.98, 1.08), wIris * 0.35);
        fragColor = vec4(ringRgb, ringSample.a * masterAlpha);
        return;
    }

    // Mode 0 (Main Canvas) & Mode 1 (Detached 3D Crescent Moon Dock)
    if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
        fragColor = vec4(0.0);
        return;
    }

    // Unpack 3D cursor/camera normal tilt in [-1..1]^2
    float tiltX = (float((vParams2.x >> 8) & 255) / 127.5) - 1.0;
    float tiltY = (float(vParams2.x & 255) / 127.5) - 1.0;
    vec2 viewTilt = vec2(tiltX, tiltY);

    int animRaw = vParams2.y;
    float vortexGlowAdd = 0.0;
    float animMask = 1.0;
    vec2 sampleUv = uv;

    // 1. Impasto Vortex Unfurl (`↺`, animRaw in 1..9999)
    if (animRaw > 0 && animRaw < 9999) {
        float p = float(animRaw) * 0.0001; // 0 -> 1
        vec2 seed = (mode == 0) ? vec2(0.275, 0.405) : vec2(0.42, 0.50);
        vec2 aspectScale = (mode == 0) ? vec2(1.97, 1.0) : vec2(0.42, 1.0);
        vec2 d = (uv - seed) * aspectScale;
        float dist = length(d);
        float ang = atan(d.y, d.x);

        // Clockwise logarithmic spiral brushstroke growth front!
        float spiralNoise = vgFbm(vec2(ang * 2.5 - p * 4.0, dist * 7.5)) * 0.16;
        float spiralDelay = dist * 0.58 + (fract((ang + PI) / TAU + dist * 0.85) - 0.5) * 0.14 * (1.0 - p);
        float reach = p * 1.32 - spiralDelay + spiralNoise * (1.0 - p * 0.5);
        animMask = smoothstep(-0.04, 0.09, reach);

        // Swirl UVs clockwise as strokes unfurl outward from the golden seed!
        float twist = (1.0 - smoothstep(0.0, 1.0, p)) * (1.65 / (1.0 + dist * 2.8));
        float ct = cos(twist);
        float st = sin(twist);
        vec2 dRot = vec2(d.x * ct - d.y * st, d.x * st + d.y * ct) / (0.35 + 0.65 * smoothstep(0.0, 0.85, p));
        sampleUv = clamp(seed + dRot / aspectScale, vec2(0.002), vec2(0.998));

        // Incandescent golden bristle tip along the leading edge of the unfurling strokes + central Star Seed!
        float tipBand = exp(-abs(reach - 0.035) * 26.0) * (1.0 - smoothstep(0.84, 1.0, p));
        float seedStar = exp(-dist * (9.0 + 12.0 * p)) * (1.0 - smoothstep(0.45, 0.92, p));
        vortexGlowAdd = clamp(tipBand * 0.95 + seedStar * 1.35, 0.0, 1.4);
    }
    // 2. Circular Starlight Iris Portal (`—`, animRaw in -9999..-1)
    else if (animRaw < 0) {
        float p = float(-animRaw) * 0.0001; // 1.0 = full open -> 0.0 = collapsed into Golden Orb
        vec2 center = vec2(0.50, 0.50);
        vec2 aspectScale = (mode == 0) ? vec2(1.97, 1.0) : vec2(0.42, 1.0);
        vec2 d = (uv - center) * aspectScale;
        float dist = length(d);
        float ang = atan(d.y, d.x);
        float bristleEdge = (vgFbm(vec2(ang * 4.0 + t * 1.4, dist * 9.0)) - 0.5) * 0.08;
        float maxR = p * 1.28 + bristleEdge * (1.0 - p * 0.3);
        animMask = smoothstep(maxR + 0.04, maxR - 0.05, dist);

        // Gentle inward vortex pull into the golden portal ring
        float pullTwist = (1.0 - p) * 1.25 * exp(-dist * 1.2);
        float cp = cos(pullTwist);
        float sp = sin(pullTwist);
        vec2 dPull = vec2(d.x * cp - d.y * sp, d.x * sp + d.y * cp);
        sampleUv = clamp(center + dPull / aspectScale, vec2(0.002), vec2(0.998));

        float portalRim = exp(-abs(dist - maxR) * 22.0) * (1.0 - smoothstep(0.92, 1.0, p));
        vortexGlowAdd = portalRim * 1.15;
    }

    if (animMask <= 0.002 && vortexGlowAdd <= 0.004) {
        fragColor = vec4(0.0);
        return;
    }

    vec4 fx0 = texture(Sampler1, sampleUv);
    float depth0 = fx0.r;

    // 3. True Multi-Plane 3D Relief Parallax (`FX_PARALLAX`)
    // Edge fade keeps outer feathered brushstroke silhouette 100% locked without UV clipping!
    float edgeLock = smoothstep(0.0, 0.07, sampleUv.x) * smoothstep(1.0, 0.93, sampleUv.x) *
                     smoothstep(0.0, 0.08, sampleUv.y) * smoothstep(1.0, 0.92, sampleUv.y);
    vec2 uvP = sampleUv;
    if ((fxFlags & FX_PARALLAX) != 0) {
        float pScale = (mode == 0) ? 0.022 : 0.014;
        vec2 offset1 = viewTilt * (depth0 - 0.36) * pScale * edgeLock;
        float depth1 = texture(Sampler1, clamp(sampleUv - offset1, vec2(0.002), vec2(0.998))).r;
        float resolvedDepth = max(depth0, depth1); // foreground Cypress occludes stars/mountains cleanly!
        uvP = clamp(sampleUv - viewTilt * (resolvedDepth - 0.36) * pScale * edgeLock, vec2(0.001), vec2(0.999));
    }

    vec4 fx = texture(Sampler1, uvP);
    float depth = fx.r;
    float flowAng = fx.g * TAU - PI;
    float starMask = fx.b;
    float villageMask = fx.a;

    // 4. Coherent Dual-Phase Tangential Oil-Paint Flow (`FX_PAINT_FLOW`, `FX_CLOUD_SWIRL`, `FX_RIPPLES`, `FX_MOON_ARC`)
    vec2 flowVec = vec2(cos(flowAng), sin(flowAng));
    if (mode == 0 && (fxFlags & FX_CLOUD_SWIRL) != 0) {
        vec2 ds = (uvP - vec2(0.285, 0.415)) * vec2(1.97, 1.0);
        float rs = length(ds) + 1e-3;
        float swirlW = exp(-rs * rs * 18.0);
        flowVec = normalize(mix(flowVec, vec2(-ds.y, ds.x) / rs, swirlW * 0.65));
    }

    vec4 texCol;
    bool hasFlow = ((fxFlags & FX_PAINT_FLOW) != 0) || ((fxFlags & FX_CLOUD_SWIRL) != 0);
    if (hasFlow && edgeLock > 0.01) {
        float flowSpeed = ((fxFlags & FX_PAINT_FLOW) != 0) ? 0.20 : 0.12;
        if ((fxFlags & FX_CLOUD_SWIRL) != 0) {
            flowSpeed += 0.08;
        }
        // Keep foreground Cypress & village cottages steadier while sky clouds & stars swirl richly!
        float skyMobility = (1.0 - smoothstep(0.68, 0.92, depth)) * edgeLock;
        float amp = ((mode == 0) ? 0.0115 : 0.008) * skyMobility;
        vec2 aspectFix = (mode == 0) ? vec2(0.51, 1.0) : vec2(1.0, 0.42);

        float ph0 = fract(t * flowSpeed);
        float ph1 = fract(t * flowSpeed + 0.5);
        float blend = 0.5 - 0.5 * cos(ph0 * TAU); // smooth 0 -> 1 -> 0 weight!

        vec2 uv0 = clamp(uvP - flowVec * aspectFix * (ph0 - 0.5) * amp, vec2(0.001), vec2(0.999));
        vec2 uv1 = clamp(uvP - flowVec * aspectFix * (ph1 - 0.5) * amp, vec2(0.001), vec2(0.999));
        texCol = mix(texture(Sampler0, uv0), texture(Sampler0, uv1), blend);
    } else {
        texCol = texture(Sampler0, uvP);
    }

    // Subtle valley oil-paint wave ripples (`FX_RIPPLES`)
    if (mode == 0 && (fxFlags & FX_RIPPLES) != 0 && edgeLock > 0.02) {
        float valleyW = smoothstep(0.42, 0.72, uvP.y) * (1.0 - smoothstep(0.84, 0.96, depth)) * edgeLock;
        vec2 ripOff = vec2(
            sin(uvP.y * 42.0 - t * 2.6 + uvP.x * 12.0),
            cos(uvP.x * 28.0 - t * 2.1)
        ) * 0.0022 * valleyW;
        texCol = mix(texCol, texture(Sampler0, clamp(uvP + ripOff, vec2(0.001), vec2(0.999))), 0.55);
    }

    vec3 rgb = texCol.rgb;
    float alpha = texCol.a;

    // 5. Deep Sky Ultramarine Enrichment (`FX_DEEP_SKY`)
    if ((fxFlags & FX_DEEP_SKY) != 0) {
        float deepSkyMask = (1.0 - smoothstep(0.10, 0.34, depth)) * (1.0 - starMask);
        rgb = mix(rgb, rgb * vec3(0.84, 0.90, 1.14), deepSkyMask * 0.55);
    }

    // 6. Apply 3-Palette GPU Color Grading + Nocturne Dimming
    rgb = applyVanGoghPalette(rgb, starMask + villageMask * 0.7, wMidnight, wIris, stateOrNocturne);

    // 7. Live Starlight Radiance & Per-Star Independent Twinkle (`FX_STARLIGHT`, `FX_TWINKLE`)
    if (starMask > 0.01) {
        float starBoost = 0.0;
        if ((fxFlags & FX_STARLIGHT) != 0) {
            starBoost += 0.16 + 0.08 * sin(t * 1.7 + uvP.x * 9.0);
        }
        if ((fxFlags & FX_TWINKLE) != 0) {
            vec2 starCell = floor(uvP * vec2(11.0, 7.0));
            float h = vgHash21(starCell);
            float tw = sin(t * (2.4 + h * 2.6) + h * TAU) * cos(t * (1.5 + h * 1.7) - h * 4.1);
            starBoost += 0.22 * (0.45 + 0.55 * tw);
        }
        vec3 starTint = mix(vec3(1.0, 0.93, 0.62), vec3(1.0, 0.97, 0.86), wIris * 0.6);
        rgb = clamp(rgb + starTint * starMask * starBoost, 0.0, 1.0);
    }

    // 8. Painted Crescent Moon Breathing Halo & Moon Arc Shimmer (`FX_MOON_HALO`, `FX_MOON_ARC`)
    if (mode == 0 && (((fxFlags & FX_MOON_HALO) != 0) || ((fxFlags & FX_MOON_ARC) != 0))) {
        vec2 dm = (uvP - vec2(0.383, 0.232)) * vec2(1.97, 1.0);
        float rm = length(dm);
        if ((fxFlags & FX_MOON_HALO) != 0) {
            float halo = exp(-rm * 10.5) * (0.14 + 0.07 * sin(t * 1.9));
            rgb = clamp(rgb + vec3(1.0, 0.90, 0.52) * halo, 0.0, 1.0);
        }
        if ((fxFlags & FX_MOON_ARC) != 0) {
            float arcRing = exp(-abs(rm - 0.085) * 38.0) * (0.5 + 0.5 * sin(atan(dm.y, dm.x) * 3.0 - t * 2.5));
            rgb = clamp(rgb + vec3(1.0, 0.92, 0.58) * arcRing * 0.24, 0.0, 1.0);
        }
    } else if (mode == 1 && (fxFlags & FX_MOON_ARC) != 0) {
        float spineGlow = exp(-abs(uvP.x - 0.42) * 5.0) * (0.06 + 0.05 * sin(uvP.y * 8.0 - t * 2.2));
        rgb = clamp(rgb + vec3(0.95, 0.84, 0.46) * spineGlow * starMask, 0.0, 1.0);
    }

    // 9. Saint-Rémy Cottage Window Candlelight Flicker (`FX_VILLAGE_LIGHTS`)
    if (mode == 0 && (fxFlags & FX_VILLAGE_LIGHTS) != 0 && villageMask > 0.01) {
        float cellX = floor(uvP.x * 36.0);
        float hv = vgHash21(vec2(cellX, 7.0));
        float candle = 0.55 + 0.45 * sin(t * (3.2 + hv * 3.5) + hv * TAU) * sin(t * 1.7 + hv * 3.0);
        rgb = clamp(rgb + vec3(1.0, 0.74, 0.28) * villageMask * (0.12 + 0.30 * candle), 0.0, 1.0);
    }

    // 10. 3D Grazing Impasto Gold Sheen & Brush Light (`FX_GOLD_SHEEN`, `FX_BRUSH_LIGHT`)
    if (((fxFlags & FX_GOLD_SHEEN) != 0) || ((fxFlags & FX_BRUSH_LIGHT) != 0)) {
        // Organic oil-brushstroke micro-relief facets (zero periodic scanlines!) + 3D viewTilt specular highlight
        vec2 lightDir = normalize(vec2(-0.45, -0.55) + viewTilt * 1.15);
        float micro = vgFbm(uvP * vec2(26.0, 16.0)) - 0.5;
        vec2 normalRidge = vec2(-flowVec.y, flowVec.x) * micro;
        float spec = pow(max(dot(normalize(normalRidge * 0.75 + viewTilt * 0.55 + vec2(0.0, -0.25)), lightDir), 0.0), 3.0);
        float sheenAmt = (((fxFlags & FX_GOLD_SHEEN) != 0) ? 0.13 : 0.0) +
                         (((fxFlags & FX_BRUSH_LIGHT) != 0) ? 0.10 : 0.0);
        vec3 sheenTint = mix(vec3(1.0, 0.86, 0.42), vec3(0.92, 0.90, 1.0), wIris * 0.55);
        rgb = clamp(rgb + sheenTint * spec * sheenAmt * (0.22 + 0.78 * starMask), 0.0, 1.0);
    }

    // 11. Leading Golden Impasto Tip Glow during Vortex Unfurl (`↺`) or Starlight Iris Portal (`—`)
    if (vortexGlowAdd > 0.002) {
        vec3 vortexTint = mix(vec3(1.0, 0.86, 0.38), vec3(1.0, 0.98, 0.85), clamp(vortexGlowAdd * 0.6, 0.0, 1.0));
        rgb = mix(rgb, vortexTint, clamp(vortexGlowAdd * 0.82, 0.0, 1.0));
        alpha = max(alpha * animMask, clamp(vortexGlowAdd * 0.88, 0.0, 1.0) * edgeLock);
    } else {
        alpha *= animMask;
    }

    fragColor = vec4(rgb, alpha * masterAlpha);
}
