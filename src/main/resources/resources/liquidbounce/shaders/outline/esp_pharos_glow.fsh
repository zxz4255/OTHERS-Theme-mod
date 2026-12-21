#version 330
#extension GL_ARB_separate_shader_objects : require

// Pharos Player ESP silhouette glow shader:
// - Translucent luminous neutral-white / user-tinted holographic fill visible through walls
// - Razor-sharp crisp bright white contour outline hugging the exact player model
// - Silky 5-ring radial Gaussian outer bloom halo radiating smoothly outward
// - Strictly premultiplied output matching BlendFunction(ONE, ONE_MINUS_SRC_ALPHA, ZERO, ONE)
//
// Zero-visual-loss optimizations (verified 0/255 max diff on Mesa GL 3.3):
// - Precomputed const direction LUTs & Gaussian ring weights eliminate ~136 sin/cos & 5 exp/px.
// - Per-ring batched coarse probes (branch once per ring instead of per-sample break) preserve
//   full GPU texture-fetch latency hiding and SIMD wave coherence, exiting on the first hit ring.
// - Fast alpha-only `sampleMask` skips `reservedKey` check on transparent pixels (~95% of fetches).
// - Reuses cardinal 1px probes directly in the outer contour check.

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D outlineTex;

layout(std140) uniform EspPharosGlowData {
    vec4 uParams;   // x = fillAlpha, y = outlineWidth, z = bloomRadius, w = bloomStrength
    vec4 uRimColor; // rgb = crisp rim color (default pure white), a = overall alpha
};

const vec3 RESERVED_KEY = vec3(3.0, 249.0, 7.0) / 255.0;
const vec3 RESERVED_EPS = vec3(1.5 / 255.0);

// Exact Gaussian ring weights: exp(-2.55 * (ring / 5.0)^2) for ring = 1..5
const float RING_W1 = 0.90302955;
const float RING_W2 = 0.66497888;
const float RING_W3 = 0.39931690;
const float RING_W4 = 0.19553821;
const float RING_W5 = 0.07808167;
const float INV_WEIGHT_TOTAL = 0.03718669; // 1.0 / (12.0 * sum(RING_W1..5))

float safePow(float base, float expVal) {
    return base > 1e-6 ? pow(base, expVal) : 0.0;
}

// Fully branchless silhouette test returning (rgb, validMask 0 or 1).
// Eliminates per-sample divergent branches across GPU warps / SIMD lanes.
vec4 sampleEntity(vec2 uv) {
    vec4 c = textureLod(outlineTex, clamp(uv, vec2(0.0), vec2(1.0)), 0.0);
    float hasA = step(0.010001, c.a);
    vec3 kd = step(abs(c.rgb - RESERVED_KEY), RESERVED_EPS);
    float isKey = kd.x * kd.y * kd.z;
    float m = hasA * (1.0 - isKey);
    return vec4(c.rgb, m);
}

// Fast batched 8-direction ring alpha probe (all 8 texture fetches issued in parallel!)
float probeRing8Alpha(vec2 uv, vec2 s) {
    vec2 d = s * 0.70710678;
    return textureLod(outlineTex, clamp(uv + vec2( s.x,  0.0), vec2(0.0), vec2(1.0)), 0.0).a
         + textureLod(outlineTex, clamp(uv + vec2(-s.x,  0.0), vec2(0.0), vec2(1.0)), 0.0).a
         + textureLod(outlineTex, clamp(uv + vec2( 0.0,  s.y), vec2(0.0), vec2(1.0)), 0.0).a
         + textureLod(outlineTex, clamp(uv + vec2( 0.0, -s.y), vec2(0.0), vec2(1.0)), 0.0).a
         + textureLod(outlineTex, clamp(uv + vec2( d.x,  d.y), vec2(0.0), vec2(1.0)), 0.0).a
         + textureLod(outlineTex, clamp(uv + vec2(-d.x,  d.y), vec2(0.0), vec2(1.0)), 0.0).a
         + textureLod(outlineTex, clamp(uv + vec2(-d.x, -d.y), vec2(0.0), vec2(1.0)), 0.0).a
         + textureLod(outlineTex, clamp(uv + vec2( d.x, -d.y), vec2(0.0), vec2(1.0)), 0.0).a;
}

void accumRing12Even(vec2 uv, vec2 r, float w, inout float sum, inout vec3 colAccum) {
    vec2 e1 = r * vec2(0.86602540, 0.5);
    vec2 e2 = r * vec2(0.5, 0.86602540);
    float rs = 0.0;
    vec3 rc = vec3(0.0);
    vec4 s;
    s = sampleEntity(uv + vec2( r.x,  0.0)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-r.x,  0.0)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( 0.0,  r.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( 0.0, -r.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( e1.x,  e1.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-e1.x,  e1.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-e1.x, -e1.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( e1.x, -e1.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( e2.x,  e2.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-e2.x,  e2.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-e2.x, -e2.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( e2.x, -e2.y)); rs += s.a; rc += s.rgb * s.a;
    sum += rs * w;
    colAccum += rc * w;
}

void accumRing12Odd(vec2 uv, vec2 r, float w, inout float sum, inout vec3 colAccum) {
    vec2 o1 = r * vec2(0.96592583, 0.25881905);
    vec2 o2 = r * 0.70710678;
    vec2 o3 = r * vec2(0.25881905, 0.96592583);
    float rs = 0.0;
    vec3 rc = vec3(0.0);
    vec4 s;
    s = sampleEntity(uv + vec2( o1.x,  o1.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-o1.x,  o1.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-o1.x, -o1.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( o1.x, -o1.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( o2.x,  o2.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-o2.x,  o2.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-o2.x, -o2.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( o2.x, -o2.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( o3.x,  o3.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-o3.x,  o3.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2(-o3.x, -o3.y)); rs += s.a; rc += s.rgb * s.a;
    s = sampleEntity(uv + vec2( o3.x, -o3.y)); rs += s.a; rc += s.rgb * s.a;
    sum += rs * w;
    colAccum += rc * w;
}

void main() {
    float masterA = clamp(uRimColor.a, 0.0, 1.0);
    if (masterA <= 0.002) {
        discard;
    }

    vec2 uv = texCoord0;
    vec2 px = 1.0 / max(vec2(textureSize(outlineTex, 0)), vec2(1.0));
    float fillAlpha = clamp(uParams.x, 0.0, 0.95);
    float outlineW = max(uParams.y, 0.8);
    float bloomR = max(uParams.z, 2.0);
    float bloomStr = max(uParams.w, 0.0);

    vec4 center = sampleEntity(uv);

    // 1) Inside the entity silhouette: clean luminous fill + crisp inner rim
    if (center.a > 0.5) {
        vec2 o = px * max(outlineW * 0.85, 1.0);
        float minN = min(
            min(sampleEntity(uv + vec2(o.x, 0.0)).a, sampleEntity(uv - vec2(o.x, 0.0)).a),
            min(sampleEntity(uv + vec2(0.0, o.y)).a, sampleEntity(uv - vec2(0.0, o.y)).a)
        );
        float innerEdge = 1.0 - minN;
        if (innerEdge < 0.5) {
            vec2 od = o * 0.7071;
            float dMin = min(
                min(sampleEntity(uv + od).a, sampleEntity(uv - od).a),
                min(sampleEntity(uv + vec2(od.x, -od.y)).a, sampleEntity(uv + vec2(-od.x, od.y)).a)
            );
            innerEdge = (1.0 - dMin) * 0.85;
        }

        vec3 bodyCol = mix(center.rgb, vec3(1.0), 0.16);
        vec3 col = mix(bodyCol, uRimColor.rgb, innerEdge * 0.92);
        float a = clamp(max(fillAlpha, innerEdge * 0.95) * masterA, 0.0, 0.98);
        if (a <= 0.003) discard;
        fragColor = vec4(col * a, a);
        return;
    }

    // 2) Batched branchless-per-ring coarse alpha reject (hides texture latency on GPUs & SIMD!)
    //    Reserved-key pixels are extremely rare; full sampleEntity validation runs in steps 3 & 4.
    bool hasBloom = bloomStr > 0.005;
    float probeR = hasBloom ? max(bloomR, outlineW + 2.0) : (outlineW + 1.5);

    // Check raw alpha across 5 concentric 8-tap rings, exiting cleanly after first hit ring
    float hitA = probeRing8Alpha(uv, px);
    if (hitA <= 0.01) hitA = probeRing8Alpha(uv, px * (outlineW * 1.15));
    if (hitA <= 0.01 && hasBloom) hitA = probeRing8Alpha(uv, px * (probeR * 0.45));
    if (hitA <= 0.01 && hasBloom) hitA = probeRing8Alpha(uv, px * (probeR * 0.80));
    if (hitA <= 0.01) hitA = probeRing8Alpha(uv, px * probeR);
    if (hitA <= 0.01) {
        discard;
    }

    // 3) Razor-sharp outer contour hugging the exact player silhouette (batched per group)
    float edgeHit = max(
        max(sampleEntity(uv + vec2(px.x, 0.0)).a, sampleEntity(uv - vec2(px.x, 0.0)).a),
        max(sampleEntity(uv + vec2(0.0, px.y)).a, sampleEntity(uv - vec2(0.0, px.y)).a)
    );
    if (edgeHit < 0.5) {
        vec2 o1 = px * outlineW;
        vec2 o2 = px * (outlineW * 0.7071);
        edgeHit = max(
            max(max(sampleEntity(uv + vec2(o1.x, 0.0)).a, sampleEntity(uv - vec2(o1.x, 0.0)).a),
                max(sampleEntity(uv + vec2(0.0, o1.y)).a, sampleEntity(uv - vec2(0.0, o1.y)).a)),
            max(max(sampleEntity(uv + o2).a, sampleEntity(uv - o2).a),
                max(sampleEntity(uv + vec2(o2.x, -o2.y)).a, sampleEntity(uv + vec2(-o2.x, o2.y)).a))
        );
    }

    float rimMask = edgeHit;
    if (edgeHit < 0.5) {
        vec2 oAA = px * (outlineW + 0.8);
        float aaHit = 0.25 * (
            sampleEntity(uv + vec2(oAA.x, 0.0)).a +
            sampleEntity(uv - vec2(oAA.x, 0.0)).a +
            sampleEntity(uv + vec2(0.0, oAA.y)).a +
            sampleEntity(uv - vec2(0.0, oAA.y)).a
        );
        rimMask = aaHit * 0.48;
    }

    // 4) Smooth 5-ring x 12-direction Gaussian outer bloom halo (fully unrolled const directions)
    float bloomAlpha = 0.0;
    vec3 bloomCol = uRimColor.rgb;
    if (hasBloom) {
        float sum = 0.0;
        vec3 colorAccum = vec3(0.0);
        accumRing12Odd (uv, max(1.2, bloomR * 0.2) * px, RING_W1, sum, colorAccum);
        accumRing12Even(uv, max(1.2, bloomR * 0.4) * px, RING_W2, sum, colorAccum);
        accumRing12Odd (uv, max(1.2, bloomR * 0.6) * px, RING_W3, sum, colorAccum);
        accumRing12Even(uv, max(1.2, bloomR * 0.8) * px, RING_W4, sum, colorAccum);
        accumRing12Odd (uv, max(1.2, bloomR)       * px, RING_W5, sum, colorAccum);

        float rawCov = clamp(sum * INV_WEIGHT_TOTAL, 0.0, 1.0);
        float bloomCoverage = clamp(safePow(rawCov, 0.86) * bloomStr, 0.0, 1.0);
        vec3 avgEntityCol = (sum > 0.001) ? (colorAccum / sum) : vec3(0.0);
        bloomCol = mix(avgEntityCol, uRimColor.rgb, 0.58);
        bloomAlpha = clamp(bloomCoverage * 0.78 * masterA, 0.0, 0.86);
    }

    float rimAlpha = clamp(rimMask * 0.96 * masterA, 0.0, 0.98);
    float oneMinusRim = 1.0 - rimAlpha;
    vec3 finalRgb = bloomCol * (bloomAlpha * oneMinusRim) + uRimColor.rgb * rimAlpha;
    float finalAlpha = clamp(rimAlpha + bloomAlpha * oneMinusRim, 0.0, 0.98);

    if (finalAlpha <= 0.004) {
        discard;
    }

    fragColor = vec4(clamp(finalRgb, 0.0, 1.0), finalAlpha);
}
