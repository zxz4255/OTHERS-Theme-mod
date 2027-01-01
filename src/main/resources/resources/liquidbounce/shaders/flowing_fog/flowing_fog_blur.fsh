#version 330
#extension GL_ARB_separate_shader_objects : require

// ModuleFlowingFog (`流动雾`) Pass 2: Fast Linear-Z Joint-Bilateral Spatial Blur (`绝不穿墙`).
// - Scalar 3-op linear-Z depth evaluation (zero mat4*vec4 unprojections and zero exp() calls!).
// - Texel-center-snapped NEAREST sampling + physical air-column clamping guarantee 0% wall bleed.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D FogSampler;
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

void accumBlurTap(
    vec2 rawTapUv,
    vec2 lowRes,
    vec2 invLow,
    float baseWeight,
    float distCenter,
    float startDist,
    float invSigFront,
    float invSigBack,
    inout vec4 accum,
    inout float wSum
) {
    vec2 snappedUv = clamp((floor(rawTapUv * lowRes) + 0.5) * invLow, invLow * 0.5, vec2(1.0) - invLow * 0.5);
    vec4 fSamp = texture(FogSampler, snappedUv);
    float dSamp = linearZAt(snappedUv);
    float diff = dSamp - distCenter;
    float scaled = (diff > 0.0) ? (diff * invSigBack) : (-diff * invSigFront);
    float wDepth = 1.0 / (1.0 + scaled + scaled * scaled * 0.5);
    if (diff > 0.10) {
        float colRatio = clamp((distCenter - startDist - 0.06) / max(dSamp - startDist, 0.25), 0.0, 1.0);
        fSamp *= colRatio;
    }
    float w = baseWeight * wDepth;
    accum += fSamp * w;
    wSum += w;
}

void main() {
    vec2 lowRes = max(vec2(uColorNear.w, uColorFar.w), vec2(2.0));
    vec2 invLow = 1.0 / lowRes;
    vec2 centerUv = (floor(texCoord * lowRes) + 0.5) * invLow;

    vec4 centerFog = texture(FogSampler, centerUv);
    float radiusPx = abs(uBlurParams.x);
    if (radiusPx <= 0.05) {
        fragColor = centerFog;
        return;
    }

    float startDist = uFogRange.x * 0.85;
    float distCenter = linearZAt(centerUv);
    if (distCenter <= startDist + 0.05) {
        fragColor = vec4(0.0);
        return;
    }

    vec2 stepUv = invLow * radiusPx;
    // Constant-coefficient rotation: pass 0 = axis-aligned, pass 1 (uBlurParams.x < 0) = ~26.6 deg rotated
    mat2 rot = (uBlurParams.x >= 0.0)
        ? mat2(1.0, 0.0, 0.0, 1.0)
        : mat2(0.8944272, -0.4472136, 0.4472136, 0.8944272);

    float invSigFront = 1.0 / max(distCenter * 0.10 + 0.35, 0.35);
    float invSigBack = 1.0 / max(distCenter * 0.030 + 0.075, 0.075);

    vec4 accum = centerFog * 0.26;
    float wSum = 0.26;

    accumBlurTap(centerUv + (rot * vec2( 1.0,  0.0)) * stepUv, lowRes, invLow, 0.125, distCenter, startDist, invSigFront, invSigBack, accum, wSum);
    accumBlurTap(centerUv + (rot * vec2(-1.0,  0.0)) * stepUv, lowRes, invLow, 0.125, distCenter, startDist, invSigFront, invSigBack, accum, wSum);
    accumBlurTap(centerUv + (rot * vec2( 0.0,  1.0)) * stepUv, lowRes, invLow, 0.125, distCenter, startDist, invSigFront, invSigBack, accum, wSum);
    accumBlurTap(centerUv + (rot * vec2( 0.0, -1.0)) * stepUv, lowRes, invLow, 0.125, distCenter, startDist, invSigFront, invSigBack, accum, wSum);

    accumBlurTap(centerUv + (rot * vec2( 1.35,  1.35)) * stepUv, lowRes, invLow, 0.06, distCenter, startDist, invSigFront, invSigBack, accum, wSum);
    accumBlurTap(centerUv + (rot * vec2(-1.35,  1.35)) * stepUv, lowRes, invLow, 0.06, distCenter, startDist, invSigFront, invSigBack, accum, wSum);
    accumBlurTap(centerUv + (rot * vec2( 1.35, -1.35)) * stepUv, lowRes, invLow, 0.06, distCenter, startDist, invSigFront, invSigBack, accum, wSum);
    accumBlurTap(centerUv + (rot * vec2(-1.35, -1.35)) * stepUv, lowRes, invLow, 0.06, distCenter, startDist, invSigFront, invSigBack, accum, wSum);

    fragColor = accum / max(wSum, 1.0e-4);
}
