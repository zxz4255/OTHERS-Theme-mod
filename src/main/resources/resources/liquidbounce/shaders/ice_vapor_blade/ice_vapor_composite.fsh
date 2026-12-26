#version 330
#extension GL_ARB_separate_shader_objects : require

// IceVaporBlade (水汽剑) Pass 4:
// Full-resolution 4-layer premultiplied composite (ONE, ONE_MINUS_SRC_ALPHA, ZERO, ONE).
//   1. Soft wide (~30-34px) luminous cool ice-white outer glow halo (all held items).
//   2. Crisp 1.2-1.5px pure-white voxel-exact silhouette outline (all held items).
//   3. Full-coverage silky rising volumetric fluid smoke (SWORD-ONLY, zero interior cutout!)
//      draped directly over both the sword body and its outline.
//   4. Razor-thin (~1.1px) animated jagged branching white polyline lightning arcs clipped
//      strictly inside held-item silhouettes.
//
// Zero-visual-loss optimizations:
// - Single-wield fast path (`uGlowColor.a > 0.5`): reuses `itemMask` as `swordMask` (-1 full-res tex read).
// - Short-circuits Layer 2 8-tap outline probe once `nMax >= 0.38` (`smoothstep(0.08, 0.38)` saturated).
// - Replaces `pow(x, 2.0)` with `x * x`; skips blade-axis projection on pure aerial smoke pixels.
// - Hoists inverse Gaussian variances & skips `exp()` far from lightning bolt segments.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D ItemCapture;
uniform sampler2D SwordCapture;
uniform sampler2D HaloField;
uniform sampler2D SmokeTex;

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

float fbm3(vec2 p) {
    float v = 0.55 * vnoise(p);
    p = FBM_ROT * p + vec2(11.3, 5.7);
    v += 0.30 * vnoise(p);
    p = FBM_ROT * p + vec2(11.3, 5.7);
    v += 0.15 * vnoise(p);
    return v;
}

float segDistSq(vec2 p, vec2 a, vec2 b) {
    vec2 ab = b - a;
    float denom = max(dot(ab, ab), 1e-6);
    float t = clamp(dot(p - a, ab) / denom, 0.0, 1.0);
    vec2 d = p - (a + ab * t);
    return dot(d, d);
}

// Evaluates 2 staggered tile layers of sharp angular branching polyline lightning bolts.
// Uses squared distances to avoid 7 sqrt() calls per tile layer (mathematically identical!).
vec2 evalLightning(vec2 p, float fullH, float timeSec, float rate) {
    const float cellScale = 4.65; // ~230px tile height at 1080p
    float invCellPx = fullH / cellScale;
    float invCellPxSq = invCellPx * invCellPx;
    float dpiScale = max(fullH / 1080.0, 0.72);
    float coreSigma = 0.98 * dpiScale;
    float forkSigma = coreSigma * 0.85;
    float bloomSigma = 2.75 * dpiScale;
    float invCoreVar = 1.0 / max(coreSigma * coreSigma, 0.25);
    float invForkVar = 1.0 / max(forkSigma * forkSigma, 0.20);
    float invBloomVar = 1.0 / max(bloomSigma * bloomSigma, 1.0);
    float maxDistPxSq = bloomSigma * bloomSigma * 16.0; // exp(-16) ~= 1.1e-7

    float bestCore = 0.0;
    float bestBloom = 0.0;

    for (int layer = 0; layer < 2; layer++) {
        float fl = float(layer);
        vec2 g = p * cellScale + vec2(fl * 0.47, fl * 0.6157);
        vec2 cid = floor(g);
        vec2 loc = g - cid;

        float phaseSeed = hash21(cid + vec2(fl * 17.0, fl * 31.0)) * 7.0;
        float clock = timeSec * (4.8 * rate) + phaseSeed;
        float epoch = floor(clock);
        float age = fract(clock);

        float chance = hash21(cid * vec2(13.7, 19.3) + vec2(epoch * 3.1 + fl * 41.0, epoch * 5.7));
        if (chance < 0.30) continue;

        float env = smoothstep(0.0, 0.10, age) * (1.0 - smoothstep(0.68, 1.0, age));
        if (env <= 0.001) continue;

        float ang = hash21(cid + vec2(epoch * 7.3, fl * 23.1)) * 3.14159265;
        vec2 dir = vec2(cos(ang), sin(ang));
        vec2 perp = vec2(-dir.y, dir.x);
        vec2 a = vec2(0.5) - dir * 0.46;
        vec2 b = vec2(0.5) + dir * 0.46;

        float dMinSq = 1e8;
        vec2 prev = a;
        vec2 forkRoot = vec2(0.5);

        for (int k = 1; k <= 5; k++) {
            float fk = float(k);
            float frac = fk * 0.2;
            float jit = 0.0;
            if (k < 5) {
                jit = (hash21(cid + vec2(epoch * 11.1 + fk * 3.7, fl * 29.3 + fk * 9.1)) - 0.5) * 0.34;
            }
            vec2 next = mix(a, b, frac) + perp * jit;
            dMinSq = min(dMinSq, segDistSq(loc, prev, next));
            if (k == 2) {
                forkRoot = next;
            }
            prev = next;
        }

        // Sharp secondary fork branch from vertex 2
        float fSign = hash21(cid + vec2(epoch * 17.0, 3.0 + fl * 7.0)) > 0.5 ? 1.0 : -1.0;
        vec2 fMid = forkRoot + dir * 0.14 + perp * (fSign * 0.16);
        vec2 fEnd = fMid + dir * 0.14 + perp * (fSign * 0.06);
        float dForkSq = min(segDistSq(loc, forkRoot, fMid), segDistSq(loc, fMid, fEnd));

        float dPxSq = dMinSq * invCellPxSq;
        float dfPxSq = dForkSq * invCellPxSq;
        float dAllSq = min(dPxSq, dfPxSq);
        if (dAllSq > maxDistPxSq) continue;

        float cMain = exp(-dPxSq * invCoreVar);
        float cFork = exp(-dfPxSq * invForkVar) * 0.72;
        float bAll = exp(-dAllSq * invBloomVar) * 0.24;

        bestCore = max(bestCore, env * max(cMain, cFork));
        bestBloom = max(bestBloom, env * bAll);
    }

    return vec2(bestCore, bestBloom);
}

void main() {
    float fullW = max(uScreen.x, 1.0);
    float fullH = max(uScreen.y, 1.0);
    vec4 halo = textureLod(HaloField, texCoord, 0.0);
    vec3 sim = textureLod(SmokeTex, texCoord, 0.0).rgb;
    float itemA = textureLod(ItemCapture, texCoord, 0.0).a;

    // Fast early discard skips ~80% of screen pixels with zero effect
    if (itemA <= 0.02 && halo.r <= 0.004 && halo.g <= 0.004 && sim.r <= 0.004 && sim.g <= 0.004) {
        discard;
    }

    vec2 px = vec2(1.0 / fullW, 1.0 / fullH);
    float itemMask = smoothstep(0.05, 0.35, itemA);
    bool hasSword = uBladeFlags.x > 0.5;
    bool sharesCapture = hasSword && (uGlowColor.a > 0.5);
    float swordMask = sharesCapture
        ? itemMask
        : (hasSword ? smoothstep(0.05, 0.35, textureLod(SwordCapture, texCoord, 0.0).a) : 0.0);

    float outlineWidth = uAccentParams.x;
    float haloStrength = uAccentParams.y;
    float boltStrength = uAccentParams.z;
    float boltRate = max(uAccentParams.w, 0.1);
    float densityScale = clamp(uSmokeParams.x, 0.0, 2.0);
    float flowSpd = max(uSmokeParams.z, 0.1);
    float t = uTimeAndDt.x * flowSpd;

    vec3 glowCol = uGlowColor.rgb;
    vec3 outRgb = vec3(0.0);
    float outA = 0.0;

    // ------------------------------------------------------------------
    // Layer 1: Soft wide outer ice-white glow halo (outside itemMask)
    // ------------------------------------------------------------------
    if (haloStrength > 0.001 && itemMask < 0.99) {
        float outer = clamp(halo.r * 1.42 + halo.g * 0.58, 0.0, 1.0) * (1.0 - itemMask);
        float ga = clamp(outer * 0.70 * haloStrength, 0.0, 0.90);
        outRgb = glowCol * (ga * 0.72);
        outA = ga * 0.44;
    }

    // ------------------------------------------------------------------
    // Layer 2: Crisp 1.2-1.5px pure-white voxel-exact silhouette outline
    // ------------------------------------------------------------------
    if (outlineWidth > 0.05 && itemMask < 0.98 && halo.g > 0.02) {
        float rPx = outlineWidth * max(fullH / 1080.0, 0.75);
        vec2 o = px * rPx;
        float nMax = textureLod(ItemCapture, clamp(texCoord + vec2(o.x, 0.0), vec2(0.0), vec2(1.0)), 0.0).a;
        if (nMax < 0.38) nMax = max(nMax, textureLod(ItemCapture, clamp(texCoord - vec2(o.x, 0.0), vec2(0.0), vec2(1.0)), 0.0).a);
        if (nMax < 0.38) nMax = max(nMax, textureLod(ItemCapture, clamp(texCoord + vec2(0.0, o.y), vec2(0.0), vec2(1.0)), 0.0).a);
        if (nMax < 0.38) nMax = max(nMax, textureLod(ItemCapture, clamp(texCoord - vec2(0.0, o.y), vec2(0.0), vec2(1.0)), 0.0).a);
        if (nMax < 0.38) {
            vec2 od = o * 0.70710678;
            nMax = max(nMax, textureLod(ItemCapture, clamp(texCoord + od, vec2(0.0), vec2(1.0)), 0.0).a);
            if (nMax < 0.38) nMax = max(nMax, textureLod(ItemCapture, clamp(texCoord + vec2(-od.x, od.y), vec2(0.0), vec2(1.0)), 0.0).a);
            if (nMax < 0.38) nMax = max(nMax, textureLod(ItemCapture, clamp(texCoord + vec2(od.x, -od.y), vec2(0.0), vec2(1.0)), 0.0).a);
            if (nMax < 0.38) nMax = max(nMax, textureLod(ItemCapture, clamp(texCoord - od, vec2(0.0), vec2(1.0)), 0.0).a);
        }
        float dil = smoothstep(0.08, 0.38, nMax);
        float outlineA = clamp((dil - itemMask) * 0.94, 0.0, 0.96);
        if (outlineA > 0.001) {
            outRgb = vec3(1.0) * outlineA + outRgb * (1.0 - outlineA);
            outA = outlineA + outA * (1.0 - outlineA);
        }
    }

    // ------------------------------------------------------------------
    // Layer 3: Full-coverage silky rising volumetric fluid smoke (SWORD-ONLY)
    // ------------------------------------------------------------------
    float aspect = fullW / fullH;
    vec2 p = vec2(texCoord.x * aspect, texCoord.y);
    float va = 0.0;

    if (densityScale > 0.001 && (sim.r > 0.004 || sim.g > 0.004 || swordMask > 0.01)) {
        // Smooth domain-warped silky tendrils (large-medium scale, zero gritty pixel grain)
        vec2 pWarp = p * vec2(5.3, 4.8);
        float wx = fbm3(pWarp + vec2(t * 0.32, -t * 0.95));
        float wy = fbm3(pWarp + vec2(-t * 0.28 + 4.7, -t * 0.85 + 8.3));
        vec2 w = vec2(wx, wy);
        float sFbm = fbm3(p * vec2(8.4, 6.3) + (w - 0.5) * 2.5 + vec2(0.0, -t * 1.42));
        float sStrRaw = 1.0 - abs(vnoise(p * vec2(12.9, 8.3) + w * 2.8 + vec2(0.0, -t * 1.88)) * 2.0 - 1.0);
        float sStrClamped = clamp(sStrRaw, 0.0, 1.0);
        float sStr = sStrClamped * sStrClamped;

        // Carve curling wispy tendrils inside the advected fluid envelope
        float wispCarve = smoothstep(0.14, 0.76, sFbm * 0.82 + sStr * 0.46);
        float densAir = sim.r * (0.48 + 0.98 * wispCarve);

        // Direct lush billowing surface veil directly ON TOP of the sword (skip blade-axis proj off sword!)
        float densSurf = 0.0;
        if (swordMask > 0.001) {
            float sCoord;
            if (uBladeFlags.y > 0.5) {
                vec2 h = vec2(uBladeNow.x * aspect, uBladeNow.y);
                vec2 tip = vec2(uBladeNow.z * aspect, uBladeNow.w);
                vec2 ax = tip - h;
                sCoord = dot(p - h, ax) / max(dot(ax, ax), 0.0004);
            } else {
                sCoord = clamp((texCoord.y - 0.06) / 0.56, 0.0, 1.2);
            }
            float bandW = 0.58 + 0.48 * (1.0 - smoothstep(0.05, 0.92, sCoord));
            float surfRaw = smoothstep(0.30, 0.76, sFbm * 0.76 + sStr * 0.44);
            densSurf = swordMask * bandW * surfRaw * 0.82;
        }

        // Curved silky swing wake ribbon
        float wakeSilky = sim.g * (0.62 + 0.58 * max(sFbm, sStr));

        float dens = max(max(densAir, densSurf), wakeSilky) + (densAir * sStr + sim.b * 0.22) * 0.28;
        dens = clamp(dens * densityScale, 0.0, 1.15);

        float vaBase = smoothstep(0.04, 0.84, dens);
        va = clamp(safePow(vaBase, 0.82) * 0.82 * clamp(densityScale, 0.0, 1.15), 0.0, 0.86);

        if (va > 0.001) {
            vec2 gStep = (1.0 / max(uScreen.zw, vec2(1.0))) * 1.8;
            float dL = textureLod(SmokeTex, clamp(texCoord - vec2(gStep.x, 0.0), vec2(0.0), vec2(1.0)), 0.0).r;
            float dR = textureLod(SmokeTex, clamp(texCoord + vec2(gStep.x, 0.0), vec2(0.0), vec2(1.0)), 0.0).r;
            float dD = textureLod(SmokeTex, clamp(texCoord - vec2(0.0, gStep.y), vec2(0.0), vec2(1.0)), 0.0).r;
            float dU = textureLod(SmokeTex, clamp(texCoord + vec2(0.0, gStep.y), vec2(0.0), vec2(1.0)), 0.0).r;
            float gx = dR - dL;
            float gy = dU - dD;

            float rimProx = clamp(halo.b * 1.9, 0.0, 1.0) * (1.0 - swordMask * 0.48);
            float crest = clamp(
                0.44 + gy * 2.4 - gx * 1.1
                + smoothstep(0.22, 0.82, dens) * 0.28
                + sStr * 0.24
                + rimProx * 0.24
                + sim.g * 0.14,
                0.0, 1.0
            );
            vec3 vaporCol = mix(uVaporShadow.rgb, uVaporCrest.rgb, crest);

            outRgb = vaporCol * va + outRgb * (1.0 - va);
            outA = va + outA * (1.0 - va);
        }
    }

    // ------------------------------------------------------------------
    // Layer 4: Razor-thin jagged white lightning arcs (clipped inside itemMask)
    // ------------------------------------------------------------------
    if (boltStrength > 0.001 && itemMask > 0.05) {
        vec2 bolt = evalLightning(p, fullH, uTimeAndDt.x, boltRate);
        float bVis = itemMask * (1.0 - va * 0.36) * clamp(boltStrength, 0.0, 2.0);
        float bc = clamp(bolt.x * bVis * 0.96, 0.0, 1.0);
        float bb = clamp(bolt.y * bVis, 0.0, 0.65);
        if (bc > 0.001 || bb > 0.001) {
            outRgb = outRgb * (1.0 - bc) + vec3(1.0) * bc + glowCol * bb;
            outA = clamp(bc + outA * (1.0 - bc), 0.0, 1.0);
        }
    }

    if (outA <= 0.0005 && max(outRgb.r, max(outRgb.g, outRgb.b)) <= 0.0005) {
        discard;
    }
    fragColor = vec4(clamp(outRgb, 0.0, 1.0), clamp(outA, 0.0, 1.0));
}
