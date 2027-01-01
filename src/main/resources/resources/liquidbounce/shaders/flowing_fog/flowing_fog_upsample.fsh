#version 330
#extension GL_ARB_separate_shader_objects : require

// ModuleFlowingFog (`流动雾`) Pass 3: Early-Out 2x2 Texel-Snapped Joint-Bilateral Upsample (`绝不穿墙`).
// - Replaces the 16-tap 4x4 mat4*vec4 loop with an exact 4-tap 2x2 bilinear tent + scalar linear-Z
//   and instant empty-fog early-out (cuts full-res texture reads by >4x and eliminates 100% of mat4 ops!).

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D FogLowSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform FlowingFogData {
    vec4 uInvVp0;
    vec4 uInvVp1;
    vec4 uInvVp2;
    vec4 uInvVp3;
    vec4 uCamPosAndTime;
    vec4 uFogRange;        // x = startDist, y = maxRange, z = density, w = clumpiness
    vec4 uHeightAndWind;
    vec4 uDepthParams;     // x = clipZScale, y = clipZBias, z = reversedZ (>0.5), w = skyFogCap
    vec4 uColorNear;       // w = lowResW
    vec4 uColorFar;        // w = lowResH
    vec4 uBlurParams;      // x = signedBlurRadiusPx, y = softness, z = proj22, w = proj32
};

bool isSkyDepth(float d) {
    return (uDepthParams.z > 0.5) ? (d <= 1.0e-6) : (d >= 0.999999);
}

float linearZAt(vec2 uv) {
    float maxRange = max(uFogRange.y, 4.0);
    float rawDepth = texture(DepthSampler, uv).x;
    if (isSkyDepth(rawDepth)) {
        return maxRange * 2.5;
    }
    float zNdc = rawDepth * uDepthParams.x + uDepthParams.y;
    float denom = zNdc + uBlurParams.z;
    if (abs(denom) <= 1.0e-7) {
        return maxRange * 2.5;
    }
    float fz = uBlurParams.w / denom;
    return (fz > 0.02 && fz < 8192.0) ? min(fz, maxRange * 2.5) : (maxRange * 2.5);
}

void accumUpTap(
    vec4 fSamp,
    vec2 tapUv,
    float wSpatial,
    float distFull,
    float startDist,
    float invSigFront,
    float invSigBack,
    inout vec4 accum,
    inout float wSum,
    inout vec4 clampedFallback,
    inout float fallbackWeightSum
) {
    float dSamp = linearZAt(tapUv);
    float diff = dSamp - distFull;
    if (diff > 0.07) {
        float colRatio = clamp((distFull - startDist - 0.06) / max(dSamp - startDist, 0.22), 0.0, 1.0);
        fSamp *= colRatio;
    }
    clampedFallback += fSamp * wSpatial;
    fallbackWeightSum += wSpatial;

    float scaled = (diff > 0.0) ? (diff * invSigBack) : (-diff * invSigFront);
    float wDepth = 1.0 / (1.0 + scaled + scaled * scaled * 0.65);
    float w = wSpatial * wDepth;
    accum += fSamp * w;
    wSum += w;
}

void main() {
    float startDist = uFogRange.x * 0.85;
    float distFull = linearZAt(texCoord);
    if (distFull <= startDist + 0.06) {
        discard;
    }

    vec2 lowRes = max(vec2(uColorNear.w, uColorFar.w), vec2(2.0));
    vec2 invLow = 1.0 / lowRes;
    vec2 uvMin = invLow * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;

    vec2 lowCoord = texCoord * lowRes - 0.5;
    vec2 baseIdx = floor(lowCoord);
    vec2 f = lowCoord - baseIdx;

    vec2 uv00 = clamp((baseIdx + vec2(0.5, 0.5)) * invLow, uvMin, uvMax);
    vec2 uv10 = clamp((baseIdx + vec2(1.5, 0.5)) * invLow, uvMin, uvMax);
    vec2 uv01 = clamp((baseIdx + vec2(0.5, 1.5)) * invLow, uvMin, uvMax);
    vec2 uv11 = clamp((baseIdx + vec2(1.5, 1.5)) * invLow, uvMin, uvMax);

    // Fetch 2x2 low-res fog texels FIRST and skip all 4 depth fetches when sky/air has zero fog!
    vec4 f00 = texture(FogLowSampler, uv00);
    vec4 f10 = texture(FogLowSampler, uv10);
    vec4 f01 = texture(FogLowSampler, uv01);
    vec4 f11 = texture(FogLowSampler, uv11);

    float maxAlpha = max(max(f00.a, f10.a), max(f01.a, f11.a));
    if (maxAlpha <= 0.0015) {
        discard;
    }

    float w00 = (1.0 - f.x) * (1.0 - f.y);
    float w10 = f.x * (1.0 - f.y);
    float w01 = (1.0 - f.x) * f.y;
    float w11 = f.x * f.y;

    float invSigFront = 1.0 / max(distFull * 0.09 + 0.30, 0.30);
    float invSigBack = 1.0 / max(distFull * 0.028 + 0.065, 0.065);

    vec4 accum = vec4(0.0);
    float wSum = 0.0;
    vec4 clampedFallback = vec4(0.0);
    float fallbackWeightSum = 0.0;

    accumUpTap(f00, uv00, w00, distFull, startDist, invSigFront, invSigBack, accum, wSum, clampedFallback, fallbackWeightSum);
    accumUpTap(f10, uv10, w10, distFull, startDist, invSigFront, invSigBack, accum, wSum, clampedFallback, fallbackWeightSum);
    accumUpTap(f01, uv01, w01, distFull, startDist, invSigFront, invSigBack, accum, wSum, clampedFallback, fallbackWeightSum);
    accumUpTap(f11, uv11, w11, distFull, startDist, invSigFront, invSigBack, accum, wSum, clampedFallback, fallbackWeightSum);

    vec4 upsampled = (wSum > 1.0e-4)
        ? (accum / wSum)
        : (clampedFallback / max(fallbackWeightSum, 1.0e-4));

    if (upsampled.a <= 0.0015) {
        discard;
    }
    fragColor = upsampled;
}
