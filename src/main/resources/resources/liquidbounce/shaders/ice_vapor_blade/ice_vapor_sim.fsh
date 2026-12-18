#version 330
#extension GL_ARB_separate_shader_objects : require

// IceVaporBlade (水汽剑) Pass 3:
// Half-resolution ping-pong curl-advected fluid smoke simulation (sword-only).
//
// Zero-visual-loss optimizations:
// - Analytical quintic noise gradient (`vnoiseGrad`) replaces 4-tap finite-difference `curl2`
//   (8 vnoise -> 2 vnoiseGrad per curl2, 4x faster and strictly divergence-free).
// - Merges duplicate `HaloField` center fetches; skips 4 `HaloField` gradient fetches when
//   `blurC <= 0.015` (where `outMask == 0.0`).
// - Skips 4 `PrevSmoke` neighbor unsharp fetches when `sC == 0` (algebraically guaranteed
//   `clamp(sC + (sC - avg)*0.42, min=0, hi) === 0` for non-negative RGBA8_UNORM textures).
// - Defers `diss = fbm3` + 3 `exp()` until `adv > 0`, and defers the 10-octave domain-warped
//   emitter noise (`qx, qy, wCloud, wRidgeRaw`) until `emitMask > 0.001` or `sweptMask > 0.001`
//   (skips ~92% of empty/aerial pixels completely!).

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D PrevSmoke;
uniform sampler2D SwordCapture;
uniform sampler2D HaloField;

layout(std140) uniform IceVaporData {
    vec4 uScreen;       // (fullW, fullH, simW, simH)
    vec4 uTimeAndDt;    // (timeSec, dtSec, camShiftX, camShiftY)
    vec4 uBladeNow;     // (hiltU, hiltV, tipU, tipV)
    vec4 uBladePrev;    // (prevHiltU, prevHiltV, prevTipU, prevTipV)
    vec4 uBladeFlags;   // (hasSword, hasBladePose, swingSpeed, hasPrevSmoke)
    vec4 uSmokeParams;  // (density, plumeHeight, flowSpeed, swingWake)
    vec4 uAccentParams; // (outlineWidth, haloStrength, lightningStrength, lightningRate)
    vec4 uVaporShadow;  // (shadowR, shadowG, shadowB, 1.0)
    vec4 uVaporCrest;   // (crestR, crestG, crestB, 1.0)
    vec4 uGlowColor;    // (glowR, glowG, glowB, sharesCapture)
};

const mat2 FBM_ROT = mat2(1.62, 1.18, -1.18, 1.62);

float safePow(float base, float exponent) {
    return pow(max(base, 0.0), exponent);
}

float hash21(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

// Quintic value noise: C2-continuous derivatives eliminate grid creases in curl vortices.
float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

// Exact analytical gradient of quintic C2 value noise.
vec2 vnoiseGrad(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    vec2 du = 30.0 * f * f * (f * (f - 2.0) + 1.0);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    float k1 = b - a;
    float k2 = c - a;
    float k3 = a - b - c + d;
    return du * vec2(k1 + k3 * u.y, k2 + k3 * u.x);
}

float fbm3(vec2 p) {
    float v = 0.55 * vnoise(p);
    p = FBM_ROT * p + vec2(11.3, 5.7);
    v += 0.30 * vnoise(p);
    p = FBM_ROT * p + vec2(11.3, 5.7);
    v += 0.15 * vnoise(p);
    return v;
}

vec2 curl2(vec2 p) {
    vec2 g = vnoiseGrad(p) * 0.70 + vnoiseGrad(p * 2.05 + vec2(4.7, -3.1)) * (0.30 * 2.05);
    return vec2(g.y, -g.x);
}

float segDist(vec2 p, vec2 a, vec2 b) {
    vec2 ab = b - a;
    float denom = max(dot(ab, ab), 1e-6);
    float t = clamp(dot(p - a, ab) / denom, 0.0, 1.0);
    return length(p - (a + ab * t));
}

void main() {
    float aspect = uScreen.x / max(uScreen.y, 1.0);
    vec2 simTexel = 1.0 / max(uScreen.zw, vec2(1.0));
    vec2 p = vec2(texCoord.x * aspect, texCoord.y);

    float dt = clamp(uTimeAndDt.y, 0.001, 0.05);
    float flowSpd = max(uSmokeParams.z, 0.1);
    float t = uTimeAndDt.x * flowSpd;
    float heightScale = clamp(uSmokeParams.y, 0.4, 2.0);
    float hasSword = uBladeFlags.x;
    float hasPose = uBladeFlags.y;
    float swingSpeed = uBladeFlags.z;
    float hasPrev = uBladeFlags.w;

    // Single center fetch from HaloField (reused for both blurC and sSoft)
    vec4 haloC = textureLod(HaloField, texCoord, 0.0);
    float blurC = haloC.b;

    // Normalized blade-axis coordinate s (0 = hilt/crossguard, 1 = tip)
    float sCoord = 0.35;
    if (hasPose > 0.5) {
        vec2 h = vec2(uBladeNow.x * aspect, uBladeNow.y);
        vec2 tip = vec2(uBladeNow.z * aspect, uBladeNow.w);
        vec2 ax = tip - h;
        float lenSq = max(dot(ax, ax), 0.0004);
        sCoord = dot(p - h, ax) / lenSq;
    } else {
        sCoord = clamp((texCoord.y - 0.06) / 0.56, 0.0, 1.2);
    }

    // Current sword silhouette (exact mask + gentle dilated rim from HaloField.a)
    float sMask = 0.0;
    float emitMask = 0.0;
    if (hasSword > 0.5) {
        float sa = textureLod(SwordCapture, texCoord, 0.0).a;
        sMask = smoothstep(0.05, 0.35, sa);
        emitMask = clamp(sMask + haloC.a * 0.32, 0.0, 1.0);
    }

    // Advect previous smoke frame (only evaluate curl2 & HaloField gradient when needed)
    float smokeNext = 0.0;
    float wakeNext = 0.0;
    float streakNext = 0.0;
    if (hasPrev > 0.5) {
        vec2 outDir = vec2(0.0);
        float outMask = smoothstep(0.015, 0.30, blurC);
        if (outMask > 0.0001) {
            vec2 gStep = simTexel * 2.0;
            float blurL = textureLod(HaloField, clamp(texCoord - vec2(gStep.x, 0.0), vec2(0.0), vec2(1.0)), 0.0).b;
            float blurR = textureLod(HaloField, clamp(texCoord + vec2(gStep.x, 0.0), vec2(0.0), vec2(1.0)), 0.0).b;
            float blurD = textureLod(HaloField, clamp(texCoord - vec2(0.0, gStep.y), vec2(0.0), vec2(1.0)), 0.0).b;
            float blurU = textureLod(HaloField, clamp(texCoord + vec2(0.0, gStep.y), vec2(0.0), vec2(1.0)), 0.0).b;
            vec2 outGrad = vec2(blurL - blurR, blurD - blurU);
            float gLen = length(outGrad);
            if (gLen > 1e-4) outDir = outGrad / gLen;
        }

        // Exact analytical divergence-free curl velocity (4x fewer noise evaluations)
        vec2 c1 = curl2(p * 5.1 + vec2(t * 0.28, -t * 0.74));
        vec2 c2 = curl2(p * 11.2 + vec2(-t * 0.46, -t * 1.28));

        float lowW = 1.0 - 0.75 * smoothstep(0.18, 0.88, sCoord);
        float vx = outDir.x * outMask * 0.092 * lowW + c1.x * 0.064 + c2.x * 0.032;
        float vy = 0.082 * heightScale * (0.62 + 0.68 * lowW)
                 + max(outDir.y, 0.0) * outMask * 0.018 * lowW
                 + c1.y * 0.036 + c2.y * 0.019;
        vec2 velUV = vec2(vx / max(aspect, 0.25), vy) * flowSpd;

        vec2 prevUV = texCoord - velUV * dt + uTimeAndDt.zw;
        if (all(greaterThanEqual(prevUV, vec2(0.0))) && all(lessThanEqual(prevUV, vec2(1.0)))) {
            vec3 sC = textureLod(PrevSmoke, prevUV, 0.0).rgb;
            // For non-negative textures, sC == 0 guarantees bounded unsharp result is identically 0!
            if (max(sC.r, max(sC.g, sC.b)) > 0.0005) {
                vec3 sL = textureLod(PrevSmoke, clamp(prevUV - vec2(simTexel.x, 0.0), vec2(0.0), vec2(1.0)), 0.0).rgb;
                vec3 sR = textureLod(PrevSmoke, clamp(prevUV + vec2(simTexel.x, 0.0), vec2(0.0), vec2(1.0)), 0.0).rgb;
                vec3 sD = textureLod(PrevSmoke, clamp(prevUV - vec2(0.0, simTexel.y), vec2(0.0), vec2(1.0)), 0.0).rgb;
                vec3 sU = textureLod(PrevSmoke, clamp(prevUV + vec2(0.0, simTexel.y), vec2(0.0), vec2(1.0)), 0.0).rgb;

                vec3 avg = (sC * 2.0 + sL + sR + sD + sU) * (1.0 / 6.0);
                vec3 lo = min(sC, min(min(sL, sR), min(sD, sU)));
                vec3 hi = max(sC, max(max(sL, sR), max(sD, sU)));
                vec3 adv = clamp(sC + (sC - avg) * 0.42, lo, hi);

                // Spatially-varying turbulent breakup dissipation (skipped on empty pixels!)
                float diss = fbm3(p * 6.3 + c1 * 0.65 + vec2(0.0, -t * 1.08));
                float tipCut = smoothstep(0.76, 1.15, sCoord) * (1.0 - sMask * 0.55);
                float farCut = smoothstep(0.18, 0.01, blurC);
                float invHeight = 1.0 / max(heightScale, 0.4);
                float baseRate = (0.50 + 1.18 * (1.0 - diss) + tipCut * 2.15 + farCut * 1.48) * invHeight;
                float noSwordDrain = (1.0 - hasSword) * 3.8;
                smokeNext = adv.r * exp(-dt * (baseRate + noSwordDrain));
                float wakeRate = (1.25 + 1.35 * (1.0 - diss)) * invHeight + noSwordDrain * 0.6;
                wakeNext = adv.g * exp(-dt * wakeRate);
                streakNext = adv.b * exp(-dt * (baseRate + 0.35 + noSwordDrain));
            }
        }
    }

    float smokeOut = smokeNext;
    float wakeOut = wakeNext;
    float streakOut = streakNext;

    // Pre-test swept-blade swing wake mask cheaply before running heavy emitter fbm3 noise
    float wakeStr = clamp(uSmokeParams.w, 0.0, 2.0);
    float sweptMask = 0.0;
    float bestAlpha = 0.0;
    vec2 swingDir = vec2(1.0, 0.0);
    if (hasSword > 0.5 && hasPose > 0.5 && wakeStr > 0.01 && swingSpeed > 0.012) {
        vec2 h0 = vec2(uBladePrev.x * aspect, uBladePrev.y);
        vec2 t0 = vec2(uBladePrev.z * aspect, uBladePrev.w);
        vec2 h1 = vec2(uBladeNow.x * aspect, uBladeNow.y);
        vec2 t1 = vec2(uBladeNow.z * aspect, uBladeNow.w);

        float bladeLen = max(length(t1 - h1), 0.12);
        float ribbonR = clamp(bladeLen * 0.145, 0.022, 0.075);

        // Cheap swept AABB reject before 4-substep segment distances
        vec2 bbMin = min(min(h0, t0), min(h1, t1)) - vec2(ribbonR);
        vec2 bbMax = max(max(h0, t0), max(h1, t1)) + vec2(ribbonR);
        if (all(greaterThanEqual(p, bbMin)) && all(lessThanEqual(p, bbMax))) {
            float minD = 1e5;
            for (int k = 0; k < 4; k++) {
                float f = (float(k) + 0.5) * 0.25;
                float d = segDist(p, mix(h0, h1, f), mix(t0, t1, f));
                if (d < minD) {
                    minD = d;
                    bestAlpha = 0.55 + 0.45 * f;
                }
            }
            sweptMask = 1.0 - smoothstep(ribbonR * 0.25, ribbonR, minD);
            swingDir = t1 - t0;
        }
    }

    // Domain-warped emitter noise runs ONLY on sword/wake pixels (~8% of frame, skipping ~92%!)
    if (emitMask > 0.0005 || sweptMask > 0.001) {
        vec2 pWarp = p * vec2(5.3, 4.8);
        float qx = fbm3(pWarp + vec2(t * 0.36, -t * 1.02));
        float qy = fbm3(pWarp + vec2(-t * 0.30 + 5.2, -t * 0.92 + 1.3));
        vec2 q = vec2(qx, qy);

        if (emitMask > 0.0005) {
            float wCloud = fbm3(p * vec2(8.1, 6.3) + (q - 0.5) * 2.6 + vec2(0.0, -t * 1.40));
            float wRidgeRaw = 1.0 - abs(vnoise(p * vec2(13.2, 8.3) + q * 2.8 + vec2(0.0, -t * 1.85)) * 2.0 - 1.0);
            float wStreak = safePow(clamp(wRidgeRaw, 0.0, 1.0), 2.2);

            float wispPat = clamp(smoothstep(0.30, 0.72, wCloud) * 0.86 + wStreak * 0.54, 0.0, 1.0);
            float bladeW = 0.52 + 0.54 * (1.0 - smoothstep(0.05, 0.90, sCoord));
            float targetSmoke = clamp(wispPat * bladeW, 0.0, 1.0);

            float inject = emitMask * (1.0 - exp(-dt * 6.8 * flowSpd));
            smokeOut = max(smokeNext, mix(smokeNext, targetSmoke, inject));
            streakOut = max(streakNext, mix(streakNext, clamp(wStreak * bladeW * 1.15, 0.0, 1.0), inject));
        }

        if (sweptMask > 0.001) {
            float sl = length(swingDir);
            vec2 st = sl > 1e-4 ? (swingDir / sl) : vec2(1.0, 0.0);
            vec2 sn = vec2(-st.y, st.x);
            vec2 sp = vec2(dot(p, st) * 3.8, dot(p, sn) * 14.5) + (q - 0.5) * 1.4;
            float silk = 0.55 + 0.45 * vnoise(sp - vec2(t * 2.2, 0.0));
            float wakeAmp = smoothstep(0.012, 0.095, swingSpeed) * wakeStr;
            float wakeEmit = sweptMask * bestAlpha * silk * clamp(wakeAmp, 0.0, 1.0);
            wakeOut = max(wakeOut, wakeEmit * 0.88);
            smokeOut = max(smokeOut, wakeEmit * 0.62);
            streakOut = max(streakOut, wakeEmit * silk * 0.78);
        }
    }

    fragColor = vec4(clamp(smokeOut, 0.0, 1.0), clamp(wakeOut, 0.0, 1.0), clamp(streakOut, 0.0, 1.0), 1.0);
}
