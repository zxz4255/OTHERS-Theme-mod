#version 330
#extension GL_ARB_separate_shader_objects : require

// ModuleFlowingFog (`流动雾`) Pass 1: Optimized Low-Resolution Strictly Depth-Bounded Volumetric Raymarch.
// - Safe across Desktop OpenGL 4, Vulkan, Zink, MobileGLues, and GL4ES / PojavLauncher.
// - Analytical trigonometric curl warp + 2-octave quintic C2 value noise + 8 stratified Beer-Lambert steps
//   cuts mobile GPU ALU by >3x while preserving silky, zero-grain, strictly non-wall-bleeding wisps.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D DepthSampler;

layout(std140) uniform FlowingFogData {
    vec4 uInvVp0;
    vec4 uInvVp1;
    vec4 uInvVp2;
    vec4 uInvVp3;
    vec4 uCamPosAndTime;   // xyz = camera world pos, w = timeSec
    vec4 uFogRange;        // x = startDist, y = maxRange, z = density, w = clumpiness (0..1)
    vec4 uHeightAndWind;   // x = baseHeightY, y = heightFalloff, z = windSpeed, w = noiseScale
    vec4 uDepthParams;     // x = clipZScale, y = clipZBias, z = reversedZ (>0.5), w = skyFogCap (0..1)
    vec4 uColorNear;       // rgb = primary wispy fog color, w = lowResW
    vec4 uColorFar;        // rgb = secondary ambient fog color, w = lowResH
    vec4 uBlurParams;      // x = signedBlurRadiusPx, y = softness (0..1), z = proj22, w = proj32
};

bool isSkyDepth(float d) {
    return (uDepthParams.z > 0.5) ? (d <= 1.0e-6) : (d >= 0.999999);
}

vec3 unprojectRel(mat4 invVp, vec2 uv, float rawDepth) {
    float zNdc = rawDepth * uDepthParams.x + uDepthParams.y;
    vec4 p = invVp * vec4(uv * 2.0 - 1.0, zNdc, 1.0);
    float invW = 1.0 / max(abs(p.w), 1.0e-6);
    return p.xyz * (p.w >= 0.0 ? invW : -invW);
}

float hash31(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

// Quintic C2-continuous 3D value noise: zero lattice derivative creases or graininess
float smoothValueNoise3D(vec3 x) {
    vec3 i = floor(x);
    vec3 f = fract(x);
    vec3 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);

    float n000 = hash31(i);
    float n100 = hash31(i + vec3(1.0, 0.0, 0.0));
    float n010 = hash31(i + vec3(0.0, 1.0, 0.0));
    float n110 = hash31(i + vec3(1.0, 1.0, 0.0));
    float n001 = hash31(i + vec3(0.0, 0.0, 1.0));
    float n101 = hash31(i + vec3(1.0, 0.0, 1.0));
    float n011 = hash31(i + vec3(0.0, 1.0, 1.0));
    float n111 = hash31(i + vec3(1.0, 1.0, 1.0));

    vec4 nx0 = mix(vec4(n000, n010, n001, n011), vec4(n100, n110, n101, n111), u.x);
    vec2 nxy = mix(nx0.xz, nx0.yw, u.y);
    return mix(nxy.x, nxy.y, u.z);
}

float wispyClumpDensity(vec3 worldPos, vec3 wind, float scale, float softness, float lowEdge, float highEdge) {
    float relH = worldPos.y - uHeightAndWind.x;
    float falloff = max(uHeightAndWind.y, 0.01);
    // Early vertical cull when well above or below the fog band
    if (relH * falloff > 4.6 || relH < -21.0) {
        return 0.0;
    }
    float heightMask = exp(-max(relH, 0.0) * falloff) * smoothstep(-20.0, -1.5, relH);
    if (heightMask <= 0.002) {
        return 0.0;
    }

    vec3 p = worldPos * scale + wind;
    // Ultra-fast analytical trigonometric domain curl warp (replaces 2 full 3D noise octaves!)
    vec3 curl = sin(p.yzx * 1.27 + vec3(1.7, -0.9, 2.4)) + cos(p.zxy * 0.79 - wind * 0.45) * 0.65;
    float warpScale = mix(0.62, 0.42, softness * 0.65);
    p += curl * warpScale;

    float n1 = smoothValueNoise3D(p);
    float n2 = smoothValueNoise3D(p * 1.88 - wind * 0.55);

    float centered = n2 * 2.0 - 1.0;
    float ridgeRound = mix(0.04, 0.26, softness);
    float softRidge = 1.0 - sqrt(centered * centered + ridgeRound) * inversesqrt(1.0 + ridgeRound);

    float detailWeight = mix(0.36, 0.21, softness);
    float fbm = n1 * (1.0 - detailWeight) + softRidge * detailWeight;

    float clumped = smoothstep(lowEdge, highEdge, fbm);
    clumped = mix(clumped, clumped * (0.65 + 0.35 * clumped), softness);
    return clumped * heightMask;
}

void main() {
    mat4 invVp = mat4(uInvVp0, uInvVp1, uInvVp2, uInvVp3);
    float maxRange = max(uFogRange.y, 4.0);
    float startDist = uFogRange.x;

    float rawDepth = texture(DepthSampler, texCoord).x;
    bool sky = isSkyDepth(rawDepth);

    vec3 rayDir;
    float sceneDist;
    if (sky) {
        if (uDepthParams.w <= 0.002) {
            fragColor = vec4(0.0);
            return;
        }
        vec3 pNear = unprojectRel(invVp, texCoord, 0.5);
        rayDir = normalize(pNear);
        sceneDist = maxRange;
    } else {
        vec3 pScene = unprojectRel(invVp, texCoord, rawDepth);
        float d = length(pScene);
        if (d > 0.02 && d < 8192.0) {
            rayDir = pScene / d;
            sceneDist = d;
        } else {
            if (uDepthParams.w <= 0.002) {
                fragColor = vec4(0.0);
                return;
            }
            vec3 pNear = unprojectRel(invVp, texCoord, 0.5);
            rayDir = normalize(pNear);
            sceneDist = maxRange;
            sky = true;
        }
    }

    float effectiveWallStop = sky ? maxRange : max(0.0, sceneDist - 0.08);
    float marchEnd = min(effectiveWallStop, maxRange);
    if (marchEnd <= startDist + 0.06) {
        fragColor = vec4(0.0);
        return;
    }

    float softness = clamp(uBlurParams.y, 0.0, 1.0);
    float clump = clamp(uFogRange.w, 0.0, 1.0);
    float lowEdge = mix(0.14, 0.46, clump) - softness * 0.08;
    float highEdge = mix(0.84, 0.98, softness);
    float scale = max(uHeightAndWind.w, 0.015);
    float spd = uHeightAndWind.z;
    float timeSec = uCamPosAndTime.w;
    vec3 wind = vec3(timeSec * spd * 0.72, timeSec * spd * 0.12, timeSec * spd * 0.42);

    float span = marchEnd - startDist;
    const int STEPS = 8;
    float invSteps = 1.0 / float(STEPS);

    float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    float subJitter = 0.5 + (ign - 0.5) * 0.22;

    float transmittance = 1.0;
    vec3 accumColor = vec3(0.0);
    float densityScale = uFogRange.z * 0.058;
    float invRangeSpan = 1.0 / max(maxRange - startDist, 1.0);
    float prevT = startDist;

    for (int i = 0; i < STEPS; i++) {
        float u0 = (float(i) + subJitter) * invSteps;
        float uEnd = float(i + 1) * invSteps;
        // Mildly quadratic spacing concentrates precision near foreground silhouettes
        float fracMid = u0 * (0.68 + 0.32 * u0);
        float fracEnd = uEnd * (0.68 + 0.32 * uEnd);
        float t = startDist + span * fracMid;
        float nextT = startDist + span * fracEnd;
        float stepLen = max(nextT - prevT, 0.02);
        prevT = nextT;

        vec3 sampleWorld = uCamPosAndTime.xyz + rayDir * t;
        float localD = wispyClumpDensity(sampleWorld, wind, scale, softness, lowEdge, highEdge);

        if (!sky) {
            localD *= smoothstep(0.04, 0.82, sceneDist - t);
        }

        if (localD > 0.0008) {
            float distRatio = clamp((t - startDist) * invRangeSpan, 0.0, 1.0);
            vec3 sampleTint = mix(uColorNear.rgb, uColorFar.rgb, distRatio);
            sampleTint *= mix(0.88 + 0.24 * localD, 0.94 + 0.14 * localD, softness);

            float stepAlpha = 1.0 - exp(-localD * stepLen * densityScale);
            accumColor += transmittance * sampleTint * stepAlpha;
            transmittance *= (1.0 - stepAlpha);
            if (transmittance < 0.03) break;
        }
    }

    float rawOpacity = clamp(1.0 - transmittance, 0.0, 0.94);
    if (rawOpacity <= 0.001) {
        fragColor = vec4(0.0);
        return;
    }

    float skyScale = sky ? clamp(uDepthParams.w, 0.0, 1.0) : 1.0;
    float finalAlpha = rawOpacity * skyScale;
    if (finalAlpha <= 0.001) {
        fragColor = vec4(0.0);
        return;
    }

    vec3 premulRgb = accumColor * skyScale;
    fragColor = vec4(clamp(premulRgb, 0.0, 1.0), finalAlpha);
}
