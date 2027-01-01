#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

layout(location = 0) in vec2 vLocalPos;
layout(location = 1) in vec4 vColor;
layout(location = 2) flat in vec2 vHalfSize;
layout(location = 3) flat in vec4 vParams;
layout(location = 4) in vec2 vScreen;
layout(location = 5) flat in float vMode;
layout(location = 6) flat in vec3 vSmokeB;
layout(location = 7) flat in vec3 vSmokeC;

layout(location = 0) out vec4 fragColor;

float roundedBoxSdf(vec2 p, vec2 halfSize, float r) {
    float cr = min(r, min(halfSize.x, halfSize.y));
    vec2 q = abs(p) - (halfSize - vec2(cr));
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - cr;
}

vec2 erf2(vec2 x) {
    vec2 s = sign(x);
    vec2 a = abs(x);
    x = 1.0 + (0.278393 + (0.230389 + 0.078108 * (a * a)) * a) * a;
    x *= x;
    return s - s / (x * x);
}

float roundedBoxShadowX(float x, float y, float s, float corner, vec2 halfSize) {
    float delta = min(halfSize.y - corner - abs(y), 0.0);
    float curved = halfSize.x - corner + sqrt(max(0.0, corner * corner - delta * delta));
    vec2 integral = 0.5 + 0.5 * erf2((x + vec2(-curved, curved)) * (0.70710678 / s));
    return integral.y - integral.x;
}

float roundedBoxGaussian(vec2 p, vec2 halfSize, float corner, float sigma) {
    float s = max(sigma, 0.45);
    float r = min(corner, min(halfSize.x, halfSize.y));
    float low = p.y - halfSize.y;
    float high = p.y + halfSize.y;
    float start = clamp(-3.0 * s, low, high);
    float end = clamp(3.0 * s, low, high);
    float stepY = (end - start) * 0.25;
    if (stepY <= 1.0e-5) return 0.0;
    float y = start + stepY * 0.5;
    float invTwoS2 = 0.5 / (s * s);
    float val = 0.0;
    for (int i = 0; i < 4; i++) {
        val += roundedBoxShadowX(p.x, p.y - y, s, r, halfSize) * exp(-(y * y) * invTwoS2) * stepY;
        y += stepY;
    }
    return val * (0.39894228 / s);
}

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm(vec2 p) {
    float v = 0.0;
    float a = 0.55;
    mat2 rot = mat2(0.80, 0.60, -0.60, 0.80);
    for (int i = 0; i < 3; i++) {
        v += a * vnoise(p);
        p = rot * p * 1.95 + vec2(17.3, 9.2);
        a *= 0.48;
    }
    return v;
}

void main() {
    float radius = vParams.x;
    float innerDist = roundedBoxSdf(vLocalPos, vHalfSize, radius);

    if (vMode < 1.5) {
        float cutout = (vParams.w > 0.5) ? smoothstep(-0.55, 0.55, innerDist) : 1.0;
        if (cutout <= 0.002) discard;

        float spread = max(0.8, vParams.y * 44.0);
        float offY = (vMode < 0.5) ? ((vParams.z * 24.0) - 12.0) : 0.0;
        float sigma = max(0.55, spread * 0.54);
        float g = roundedBoxGaussian(vLocalPos - vec2(0.0, offY), vHalfSize, radius, sigma);
        float totalAlpha = vColor.a * 2.25 * ColorModulator.a;
        float outA = clamp(g * totalAlpha * cutout, 0.0, 1.0);
        if (outA <= 0.002) discard;
        fragColor = vec4(vColor.rgb * ColorModulator.rgb, outA);
        return;
    }

    float inside = 1.0 - smoothstep(-0.65, 0.65, innerDist);
    if (inside <= 0.002) discard;

    if (vMode < 2.5) {
        float panelVis = max(0.01, vParams.z);
        fragColor = vec4(vColor.rgb * ColorModulator.rgb, inside * vColor.a * panelVis * ColorModulator.a);
        return;
    }

    int fluidStyle = int(vParams.y + 0.5);
    float t = vParams.z;
    vec2 size = vHalfSize * 2.0;
    vec2 tex = (vLocalPos + vHalfSize) / max(size, vec2(1.0));
    vec2 p = vec2(tex.x * size.x, tex.y * size.y) / 34.0 + vec2(vParams.w * 3.7, vParams.w * 2.3);

    float wisp = 0.5;
    float crest = 0.5;

    if (fluidStyle == 1) {
        vec2 ap = vec2(p.x * 0.78 - p.y * 0.42, p.y * 1.15 + p.x * 0.25);
        float drift = fbm(ap * 0.95 + vec2(t * 0.35, -t * 0.20));
        float fold1 = 0.5 + 0.5 * sin(ap.x * 2.85 + drift * 4.2 - t * 0.95);
        float fold2 = 0.5 + 0.5 * sin(ap.x * 5.20 - ap.y * 2.10 + drift * 3.4 + t * 0.70);
        float silk = pow(clamp(fold1 * 0.65 + fold2 * 0.45, 0.0, 1.0), 1.35);
        wisp = clamp(drift * 0.42 + silk * 0.66, 0.0, 1.0);
        crest = clamp(pow(silk, 1.65) * 0.82 + fold2 * 0.26, 0.0, 1.0);
    } else if (fluidStyle == 2) {
        vec2 mp = p * 0.92;
        float n1 = fbm(mp + vec2(t * 0.24, -t * 0.16));
        float n2 = fbm(mp * 1.65 + vec2(n1 * 2.4 - t * 0.20, n1 * 1.8 + t * 0.14));
        float wave = sin(mp.x * 2.35 + mp.y * 1.45 + 5.2 * n2 + t * 0.42);
        float vein = 1.0 - abs(wave);
        wisp = clamp(0.25 + 0.55 * n1 + 0.32 * smoothstep(0.15, 0.90, vein), 0.0, 1.0);
        crest = clamp(pow(clamp(vein, 0.0, 1.0), 3.2) * 0.92 + n2 * 0.22, 0.0, 1.0);
    } else if (fluidStyle == 3) {
        vec2 cp = p * 1.25;
        float a = sin(cp.x * 2.2 + t * 0.85 + fbm(cp + vec2(t * 0.25, 0.0)) * 3.0);
        float b = sin(cp.y * 2.5 - t * 0.72 + fbm(cp * 1.2 - vec2(0.0, t * 0.28)) * 3.0);
        float c = sin((cp.x - cp.y) * 1.85 + t * 0.62 + fbm(cp * 0.9 + vec2(3.1, t * 0.22)) * 2.6);
        float ridge = 1.0 - min(abs(a + b) * 0.55, abs(b - c) * 0.55);
        float caustic = pow(clamp(ridge, 0.0, 1.0), 2.4);
        float bed = fbm(cp * 0.85 + vec2(-t * 0.18, t * 0.16));
        wisp = clamp(bed * 0.58 + caustic * 0.55, 0.0, 1.0);
        crest = clamp(caustic * 0.95 + bed * 0.18, 0.0, 1.0);
    } else if (fluidStyle == 4) {
        vec2 vp = p * 0.68;
        float cloud = fbm(vp + vec2(t * 0.22, -t * 0.12));
        float cloud2 = fbm(vp * 1.35 + vec2(5.2 - t * 0.16, 2.4 + t * 0.15));
        float sheen = 0.5 + 0.5 * sin((tex.x * 1.4 - tex.y * 0.8) * 3.14159 - t * 0.55 + cloud * 2.2);
        wisp = clamp(smoothstep(0.18, 0.84, cloud * 0.62 + cloud2 * 0.38), 0.0, 1.0);
        crest = clamp(wisp * 0.56 + pow(sheen, 2.0) * 0.42, 0.0, 1.0);
    } else {
        vec2 q = vec2(
            fbm(p + vec2(t * 0.44, -t * 0.18)),
            fbm(p + vec2(4.7 - t * 0.30, 1.9 + t * 0.24))
        );
        vec2 r = vec2(
            fbm(p + 2.45 * q + vec2(1.4 + t * 0.36, 8.6 - t * 0.22)),
            fbm(p + 2.45 * q + vec2(7.9 - t * 0.28, 2.5 + t * 0.28))
        );
        float f = fbm(p + 2.20 * r);
        float plume = smoothstep(0.22, 0.78, f);
        float ribbon = pow(clamp(1.0 - abs(r.x - r.y) * 2.35, 0.0, 1.0), 1.65);
        wisp = clamp(plume * 0.68 + ribbon * 0.50, 0.0, 1.0);
        crest = clamp(wisp * 0.76 + ribbon * 0.42, 0.0, 1.0);
    }

    float textMask = (vSmokeB.x < 0.0) ? smoothstep(0.06, 0.22, tex.x) * (1.0 - smoothstep(0.78, 0.94, tex.x)) : 0.0;
    vec3 colA = vColor.rgb;
    vec3 colC = vSmokeC;
    vec3 colB = abs(vSmokeB);
    float baseMix = smoothstep(0.06, 0.58, wisp) * mix(1.0, 0.80, textMask);
    float crestMix = smoothstep(0.42, 0.90, crest) * mix(1.0, 0.24, textMask);
    vec3 col = mix(colA, colB, baseMix);
    col = mix(col, colC, crestMix);
    fragColor = vec4(col * ColorModulator.rgb, vColor.a * inside * ColorModulator.a);
}
