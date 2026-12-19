#version 330
#extension GL_ARB_separate_shader_objects : require

// Post-World Perspective-Correct Screen-Space Reflection (SSR) Shader.
// - Reconstructs camera-relative 3D positions and silhouette-safe surface normals
//   directly from the world depth buffer (supports both reversed-Z and standard-Z).
// - Uses McGuire & Mara perspective-correct screen-space segment clipping & tracing:
//   all raymarch steps are concentrated strictly inside the visible screen frustum
//   with O(1) scalar depth linearization per step (fast on mobile/Pojav GPUs and
//   catches thin glyph strokes, entity outlines, and branches cleanly).
// - Pairs thickness-guarded binary refinement with a 100% continuous world-synced
//   atmospheric sky-dome fallback (zero tree-canopy seam bands, guaranteed visible
//   wet reflection at every camera pitch including 90 deg straight down).
// - Driver-safe across Desktop OpenGL 3.3+, Vulkan/Zink, Angle, and Pojav MobileGLues:
//   no texelFetch, no ivec2, no dynamic array indexing, constant loop bounds.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D SceneSampler;
uniform sampler2D BlurSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform WorldReflectionData {
    vec4 uViewProj0;      // col 0 of (Proj * ViewRot)
    vec4 uViewProj1;      // col 1
    vec4 uViewProj2;      // col 2
    vec4 uViewProj3;      // col 3
    vec4 uInvViewProj0;   // col 0 of inverse(Proj * ViewRot)
    vec4 uInvViewProj1;   // col 1
    vec4 uInvViewProj2;   // col 2
    vec4 uInvViewProj3;   // col 3
    vec4 uCamForward;     // xyz = camera forward unit vector in world axes, w = timeSeconds
    vec4 uCamWorldWrap;   // xyz = mod(cameraPos, 1024.0) for precision-safe world noise, w = styleId (0=Wet,1=Mirror,2=Puddles,3=Water)
    vec4 uResolution;     // xy = 1.0 / screenSize, zw = screenSize
    vec4 uDepthParams;    // x = clipZScale, y = clipZBias, z = reversedZ (>0.5), w = reflectSky (>0.5)
    vec4 uReflectParams;  // x = strength, y = fresnel, z = roughness, w = slopeLimit
    vec4 uRippleParams;   // x = rippleStrength, y = rippleScale, z = waveSpeed, w = maxDistance
    vec4 uQualityTint;    // x = stepCount (24..72), y = tintStrength, z = skyBrightness, w = proj22
    vec4 uTintColor;      // rgb = world sky/tint color, w = proj32
};

const int MAX_MARCH_STEPS = 72;
const int BINARY_SEARCH_STEPS = 6;

vec3 safeNormalize(vec3 v, vec3 fallback) {
    float len2 = dot(v, v);
    return (len2 > 1e-12) ? (v * inversesqrt(len2)) : fallback;
}

bool isSkyDepth(float d) {
    return (uDepthParams.z > 0.5) ? (d <= 1e-6) : (d >= 0.999999);
}

float linearizeEyeZ(float d) {
    float zNdc = d * uDepthParams.x + uDepthParams.y;
    float denom = zNdc + uQualityTint.w;
    if (abs(denom) < 1e-7) {
        return 1e5;
    }
    float ez = uTintColor.w / denom;
    return (ez > 0.0) ? ez : 1e5;
}

vec3 reconstructRelPos(vec2 uv, float depth, mat4 invVP) {
    float zNdc = depth * uDepthParams.x + uDepthParams.y;
    vec4 clip = vec4(uv * 2.0 - 1.0, zNdc, 1.0);
    vec4 worldH = invVP * clip;
    float invW = 1.0 / max(abs(worldH.w), 1e-7);
    return worldH.xyz * (worldH.w >= 0.0 ? invW : -invW);
}

float hash21(vec2 p) {
    vec2 q = fract(p * vec2(123.34, 456.21));
    q += dot(q, q + 45.32);
    return fract(q.x * q.y);
}

// Smooth quintic value noise + analytic XZ gradient (x = value, yz = dValue/dXZ)
vec3 valueNoiseGrad(vec2 x) {
    vec2 i = floor(x);
    vec2 f = fract(x);
    vec2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    vec2 du = 30.0 * f * f * (f * (f - 2.0) + 1.0);

    float a = hash21(i + vec2(0.0, 0.0));
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));

    float k0 = a;
    float k1 = b - a;
    float k2 = c - a;
    float k3 = a - b - c + d;

    float val = k0 + k1 * u.x + k2 * u.y + k3 * u.x * u.y;
    vec2 grad = du * (vec2(k1, k2) + k3 * u.yx);
    return vec3(val, grad);
}

// World-space multi-octave wet surface micro-normal & puddle mask
vec3 sampleSurfacePerturbation(vec2 worldXZ, float styleId, float rippleAmt, float scale, float timeSec, float speed) {
    float t = timeSec * speed;

    vec2 p1 = worldXZ * (scale * 0.52) + vec2(t * 0.36, -t * 0.26);
    vec3 n1 = valueNoiseGrad(p1);

    vec2 p2 = worldXZ * (scale * 1.95) + vec2(-t * 0.22, t * 0.38);
    vec3 n2 = valueNoiseGrad(p2);

    vec2 p3 = worldXZ * (scale * 4.20) + vec2(t * 0.14, t * 0.17);
    vec3 n3 = valueNoiseGrad(p3);

    float puddleMask = 1.0;
    vec2 grad;

    if (styleId > 1.5 && styleId < 2.5) {
        // RAIN_PUDDLES: organic world-locked puddle coverage
        vec3 puddleField = valueNoiseGrad(worldXZ * 0.24) * 0.68 + valueNoiseGrad(worldXZ * 0.61 + 11.7) * 0.32;
        float pool = smoothstep(0.32, 0.60, puddleField.x);
        float rimGrain = mix(1.30, 0.30, pool);
        grad = n1.yz * 0.48 + n2.yz * 0.36 * rimGrain + n3.yz * 0.16 * rimGrain;
        puddleMask = mix(0.20, 1.0, pool);
    } else if (styleId > 2.5) {
        // WATER_RIPPLE: flowing capillary water waves
        float w1 = sin(dot(worldXZ, vec2(1.7, 1.2)) * scale + t * 2.4);
        float w2 = cos(dot(worldXZ, vec2(-1.3, 1.9)) * scale * 1.45 - t * 1.9);
        vec2 waveGrad = vec2(1.7 * w1 + 1.3 * w2, 1.2 * w1 - 1.9 * w2) * 0.34;
        grad = waveGrad + n1.yz * 0.44 + n2.yz * 0.20;
    } else if (styleId > 0.5 && styleId < 1.5) {
        // MIRROR: ultra-clean architectural mirror
        grad = n1.yz * 0.10;
    } else {
        // WET_GROUND (Default — Pharos rain-slicked ground look):
        float macroWet = 0.86 + 0.14 * valueNoiseGrad(worldXZ * 0.32).x;
        puddleMask = macroWet;
        grad = n1.yz * 0.48 + n2.yz * 0.36 + n3.yz * 0.16;
    }

    float strengthScale = rippleAmt * 0.015;
    return vec3(grad * strengthScale, puddleMask);
}

// Continuous world-synced atmospheric sky dome fallback along reflected vector R
// (zero discrete texture-probe seams under tree canopies or rooflines).
vec3 evalFallbackSkyDome(vec3 R, vec3 baseColor) {
    float horizonFactor = 1.0 - clamp(R.y * 1.15, 0.0, 1.0);
    vec2 skyUv = R.xz / max(R.y + 0.38, 0.28);
    float cloudMacro = valueNoiseGrad(skyUv * 1.35 + vec2(uCamForward.w * 0.018, -uCamForward.w * 0.012)).x;
    float cloudFine = valueNoiseGrad(skyUv * 3.10 - vec2(uCamForward.w * 0.011, 0.0)).x;
    float clouds = cloudMacro * 0.70 + cloudFine * 0.30;

    float skyLum = clamp(uQualityTint.z, 0.18, 1.30);
    vec3 skyBase = uTintColor.rgb;
    vec3 domeZenith = skyBase * (0.52 * skyLum);
    vec3 domeHorizon = mix(skyBase, vec3(0.84, 0.88, 0.95), 0.42) * (0.78 * skyLum);
    vec3 procDome = mix(domeZenith, domeHorizon, pow(horizonFactor, 1.30));
    procDome *= (0.90 + 0.20 * clouds);

    float baseLuma = dot(baseColor, vec3(0.2126, 0.7152, 0.0722));
    return max(procDome, vec3(baseLuma * 0.84) + skyBase * (0.09 * skyLum));
}

void main() {
    vec3 baseColor = texture(SceneSampler, texCoord).rgb;
    float centerDepth = texture(DepthSampler, texCoord).x;

    if (isSkyDepth(centerDepth)) {
        fragColor = vec4(baseColor, 1.0);
        return;
    }

    float strength = uReflectParams.x;
    if (strength <= 0.001) {
        fragColor = vec4(baseColor, 1.0);
        return;
    }

    mat4 vp = mat4(uViewProj0, uViewProj1, uViewProj2, uViewProj3);
    mat4 invVP = mat4(uInvViewProj0, uInvViewProj1, uInvViewProj2, uInvViewProj3);

    vec3 posC = reconstructRelPos(texCoord, centerDepth, invVP);
    float distFromCam = length(posC);
    float maxDist = max(uRippleParams.w, 4.0);

    float rangeFade = 1.0 - smoothstep(maxDist * 0.78, maxDist * 1.25, distFromCam);
    if (rangeFade <= 0.002) {
        fragColor = vec4(baseColor, 1.0);
        return;
    }

    // Silhouette-safe 4-tap min-delta geometric normal reconstruction
    vec2 texel = uResolution.xy;
    vec2 uvL = clamp(texCoord - vec2(texel.x, 0.0), vec2(0.0005), vec2(0.9995));
    vec2 uvR = clamp(texCoord + vec2(texel.x, 0.0), vec2(0.0005), vec2(0.9995));
    vec2 uvD = clamp(texCoord - vec2(0.0, texel.y), vec2(0.0005), vec2(0.9995));
    vec2 uvU = clamp(texCoord + vec2(0.0, texel.y), vec2(0.0005), vec2(0.9995));

    float dL = texture(DepthSampler, uvL).x;
    float dR = texture(DepthSampler, uvR).x;
    float dD = texture(DepthSampler, uvD).x;
    float dU = texture(DepthSampler, uvU).x;

    vec3 posL = isSkyDepth(dL) ? (posC + vec3(1e4)) : reconstructRelPos(uvL, dL, invVP);
    vec3 posR = isSkyDepth(dR) ? (posC + vec3(1e4)) : reconstructRelPos(uvR, dR, invVP);
    vec3 posD = isSkyDepth(dD) ? (posC + vec3(1e4)) : reconstructRelPos(uvD, dD, invVP);
    vec3 posU = isSkyDepth(dU) ? (posC + vec3(1e4)) : reconstructRelPos(uvU, dU, invVP);

    vec3 dxR = posR - posC;
    vec3 dxL = posC - posL;
    vec3 dx = (dot(dxR, dxR) < dot(dxL, dxL)) ? dxR : dxL;

    vec3 dyU = posU - posC;
    vec3 dyD = posC - posD;
    vec3 dy = (dot(dyU, dyU) < dot(dyD, dyD)) ? dyU : dyD;

    vec3 viewToCam = safeNormalize(-posC, vec3(0.0, 1.0, 0.0));
    vec3 geoNormal = safeNormalize(cross(dx, dy), viewToCam);
    if (dot(geoNormal, viewToCam) < 0.0) {
        geoNormal = -geoNormal;
    }

    float slopeLimit = uReflectParams.w;
    float upwardMask = (slopeLimit <= 0.001)
        ? 1.0
        : smoothstep(slopeLimit - 0.12, min(0.995, slopeLimit + 0.08), geoNormal.y);
    if (upwardMask <= 0.002) {
        fragColor = vec4(baseColor, 1.0);
        return;
    }

    vec3 worldPos = posC + uCamWorldWrap.xyz;
    vec3 surfPerturb = sampleSurfacePerturbation(
        worldPos.xz,
        uCamWorldWrap.w,
        uRippleParams.x,
        uRippleParams.y,
        uCamForward.w,
        uRippleParams.z
    );
    float puddleWetness = surfPerturb.z;

    float bumpFade = 1.0 / (1.0 + distFromCam * 0.06);
    vec3 N = safeNormalize(
        geoNormal + vec3(surfPerturb.x * bumpFade, 0.0, surfPerturb.y * bumpFade),
        geoNormal
    );

    vec3 V = -viewToCam;
    vec3 R = reflect(V, N);
    if (geoNormal.y > 0.5 && R.y < 0.015) {
        R = safeNormalize(vec3(R.x, 0.015, R.z), vec3(0.0, 1.0, 0.0));
    }

    float fresnelParam = uReflectParams.y;
    float NdotV = clamp(dot(N, viewToCam), 0.0, 1.0);
    float f0 = mix(0.50, 0.20, fresnelParam);
    float schlick = pow(1.0 - NdotV, 2.4);
    float fresnelWeight = mix(f0, 0.96, schlick * mix(0.38, 1.0, fresnelParam));

    vec3 camFwd = safeNormalize(uCamForward.xyz, vec3(0.0, 0.0, 1.0));
    vec3 startPos = posC + geoNormal * max(0.028, distFromCam * 0.003);

    float startEyeZ = dot(startPos, camFwd);
    float dirEyeZ = dot(R, camFwd);
    float segLen = maxDist;
    if (dirEyeZ < -1e-4) {
        float maxSafeT = (startEyeZ - 0.12) / (-dirEyeZ);
        segLen = min(segLen, max(0.05, maxSafeT));
    }
    vec3 endPos = startPos + R * segLen;

    vec4 clip0 = vp * vec4(startPos, 1.0);
    vec4 clip1 = vp * vec4(endPos, 1.0);

    bool allowSkyFallback = (uDepthParams.w > 0.5);
    vec3 skyFallbackColor = evalFallbackSkyDome(R, baseColor);
    vec3 reflColor = skyFallbackColor;
    float hitConfidence = allowSkyFallback ? 0.78 : 0.0;

    if (clip0.w > 0.02 && clip1.w > 0.02) {
        vec2 uv0 = (clip0.xy / clip0.w) * 0.5 + 0.5;
        vec2 uv1 = (clip1.xy / clip1.w) * 0.5 + 0.5;
        vec2 dUv = uv1 - uv0;

        float sMax = 1.0;
        if (dUv.x > 1e-5) sMax = min(sMax, (0.999 - uv0.x) / dUv.x);
        else if (dUv.x < -1e-5) sMax = min(sMax, (0.001 - uv0.x) / dUv.x);
        if (dUv.y > 1e-5) sMax = min(sMax, (0.999 - uv0.y) / dUv.y);
        else if (dUv.y < -1e-5) sMax = min(sMax, (0.001 - uv0.y) / dUv.y);
        sMax = clamp(sMax, 0.0, 1.0);

        vec2 uvEnd = uv0 + dUv * sMax;
        float invW0 = 1.0 / clip0.w;
        float invW1 = 1.0 / clip1.w;
        float invWEnd = mix(invW0, invW1, sMax);

        float ez0 = startEyeZ;
        float ez1 = dot(endPos, camFwd);
        float ezOverW0 = ez0 * invW0;
        float ezOverWEnd = mix(ez0 * invW0, ez1 * invW1, sMax);

        float pixelSpan = length((uvEnd - uv0) * uResolution.zw);
        if (pixelSpan > 1.5 && sMax > 1e-4) {
            int maxUserSteps = clamp(int(uQualityTint.x + 0.5), 24, MAX_MARCH_STEPS);
            int stepCount = clamp(int(pixelSpan * 0.50) + 10, 14, maxUserSteps);
            float invSteps = 1.0 / float(stepCount);

            float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
            float jitter = mix(0.20, 0.80, ign);

            bool hitGeometry = false;
            float hitLoS = 0.0;
            float hitHiS = 0.0;
            float hitThickness = 0.5;
            vec2 hitUv = uv0;

            float prevS = 0.0;
            float prevRayZ = ez0;

            for (int i = 0; i < MAX_MARCH_STEPS; ++i) {
                if (i >= stepCount || hitGeometry) {
                    break;
                }
                float lin = (float(i) + jitter) * invSteps;
                float s = pow(lin, 1.18);
                vec2 uv = mix(uv0, uvEnd, s);
                float rayInvW = mix(invW0, invWEnd, s);
                float rayEyeZ = mix(ezOverW0, ezOverWEnd, s) / max(rayInvW, 1e-7);

                float sampleDepth = texture(DepthSampler, uv).x;
                if (!isSkyDepth(sampleDepth)) {
                    float sampleEyeZ = linearizeEyeZ(sampleDepth);
                    float penetration = rayEyeZ - sampleEyeZ;
                    float zJump = abs(rayEyeZ - prevRayZ);
                    float thickness = max(0.42, zJump * 2.25 + rayEyeZ * 0.038);

                    if (penetration > 0.0 && penetration < thickness && s > 0.0025) {
                        hitGeometry = true;
                        hitLoS = prevS;
                        hitHiS = s;
                        hitThickness = thickness * 1.35;
                        hitUv = uv;
                    }
                }
                prevS = s;
                prevRayZ = rayEyeZ;
            }

            float roughness = uReflectParams.z;

            if (hitGeometry) {
                float lo = hitLoS;
                float hi = hitHiS;
                for (int b = 0; b < BINARY_SEARCH_STEPS; ++b) {
                    float mid = 0.5 * (lo + hi);
                    vec2 midUv = mix(uv0, uvEnd, mid);
                    float midInvW = mix(invW0, invWEnd, mid);
                    float midRayZ = mix(ezOverW0, ezOverWEnd, mid) / max(midInvW, 1e-7);
                    float midDepth = texture(DepthSampler, midUv).x;
                    if (!isSkyDepth(midDepth)) {
                        float midPen = midRayZ - linearizeEyeZ(midDepth);
                        if (midPen > 0.0 && midPen < hitThickness) {
                            hi = mid;
                            hitUv = midUv;
                        } else if (midPen <= 0.0) {
                            lo = mid;
                        } else {
                            hi = mid;
                        }
                    } else {
                        lo = mid;
                    }
                }

                vec3 hitPos = reconstructRelPos(hitUv, texture(DepthSampler, hitUv).x, invVP);
                float hitTravelDist = length(hitPos - posC);

                vec2 borderDist = min(hitUv, 1.0 - hitUv);
                float hitBorderWeight = smoothstep(0.0, 0.035, borderDist.x) * smoothstep(0.0, 0.045, borderDist.y);
                float distWeight = 1.0 - smoothstep(maxDist * 0.80, maxDist, hitTravelDist) * 0.35;
                float geomBlend = hitBorderWeight * distWeight;

                float blurMix = clamp(roughness * (0.06 + 0.94 * smoothstep(0.40, 10.0, hitTravelDist)), 0.0, 1.0);
                vec3 sharpHit = texture(SceneSampler, hitUv).rgb;
                vec3 blurredHit = texture(BlurSampler, hitUv).rgb;
                vec3 geomColor = mix(sharpHit, blurredHit, blurMix);

                if (allowSkyFallback) {
                    reflColor = mix(skyFallbackColor, geomColor, geomBlend);
                    hitConfidence = mix(0.78, 1.0, geomBlend);
                } else {
                    reflColor = geomColor;
                    hitConfidence = geomBlend;
                }
            } else if (allowSkyFallback && isSkyDepth(texture(DepthSampler, uvEnd).x)) {
                vec2 borderDist = min(uvEnd, 1.0 - uvEnd);
                float inScreenFade = smoothstep(0.0, 0.045, borderDist.x) * smoothstep(0.0, 0.065, borderDist.y);
                vec3 liveSky = mix(
                    texture(SceneSampler, uvEnd).rgb,
                    texture(BlurSampler, uvEnd).rgb,
                    clamp(roughness * 0.75, 0.0, 1.0)
                );
                reflColor = mix(skyFallbackColor, liveSky, inScreenFade);
            }
        }
    }

    if (hitConfidence <= 0.002) {
        fragColor = vec4(baseColor, 1.0);
        return;
    }

    float reflAlpha = clamp(
        strength * fresnelWeight * upwardMask * puddleWetness * rangeFade * hitConfidence,
        0.0,
        0.95
    );
    if (reflAlpha <= 0.002) {
        fragColor = vec4(baseColor, 1.0);
        return;
    }

    float tintStrength = uQualityTint.y;
    if (tintStrength > 0.001) {
        float reflLuma = dot(reflColor, vec3(0.2126, 0.7152, 0.0722));
        vec3 tinted = mix(vec3(reflLuma), reflColor, 0.85) * uTintColor.rgb * 1.08;
        reflColor = mix(reflColor, tinted, tintStrength);
    }

    vec3 finalColor = mix(baseColor, reflColor, reflAlpha);
    fragColor = vec4(finalColor, 1.0);
}
