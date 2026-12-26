#version 330
#extension GL_ARB_separate_shader_objects : require

// Hardware-Depth Greedy-Meshed Planar Ground Reflection Fragment Shader (Version 1 fixed).
// - Pure RGBA8 samplers (SceneSampler + 1/16-block 3D WorldMapSampler) + native hardware depth test:
//   100% compatible with Desktop OpenGL 4, Vulkan, Zink, MobileGLues, and GL4ES / PojavLauncher.
// - Zero MapColor RGB fallback: eliminates green-yellow voxel block artifacts at all viewing angles.
// - Scene-derived soft-knee highlight-compressed environment reflection: eliminates blue-white glare
//   while staying 100% faithful to MonochromeWorld, DomainExpansion, Skybox, sunset, and night scenes.
// - Yaw-oriented articulated humanoid multi-ellipsoid silhouette intersection: eliminates 3D box player reflections.

layout(location = 0) in vec3 vRelPos;
layout(location = 1) in vec2 vWorldXZ;
layout(location = 2) in vec4 vMeta;
layout(location = 3) in float vClipW;

layout(location = 0) out vec4 fragColor;

uniform sampler2D SceneSampler;
uniform sampler2D WorldMapSampler;

layout(std140) uniform GroundReflectionData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uMeshOffset;      // xyz = (meshBase - camPos), w = radius
    vec4 uMapOrigin;       // x = (camX - mapOriginX), y = (mapBaseY - camY), z = (camZ - mapOriginZ), w = timeSec
    vec4 uOptics;          // x = 1/fullW, y = 1/fullH, z = reflectStrength, w = roughness
    vec4 uPuddleParams;    // x = fresnelBoost, y = isRainwaterMode, z = puddleCoverage, w = puddleScale
    vec4 uRainParams;      // x = puddleEdgeSoftness, y = wetDarkening, z = rippleIntensity, w = entityCount
    vec4 uEnvParams;       // x = hasSkyLight, y = worldRain, z = fwdX, w = fwdZ
    vec4 uEntPosYaw0;
    vec4 uEntShape0;
    vec4 uEntPosYaw1;
    vec4 uEntShape1;
    vec4 uEntPosYaw2;
    vec4 uEntShape2;
    vec4 uEntPosYaw3;
    vec4 uEntShape3;
    vec4 uEntPosYaw4;
    vec4 uEntShape4;
    vec4 uEntPosYaw5;
    vec4 uEntShape5;
};

const float INV_MAP_SIZE = 1.0 / 256.0;
const vec3 LUMA_WEIGHTS = vec3(0.299, 0.587, 0.114);

float safePow(float base, float exponent) {
    return pow(max(base, 0.0), exponent);
}

vec3 safeNormalize(vec3 v, vec3 fallback) {
    float lenSq = dot(v, v);
    return lenSq > 1.0e-10 ? v * inversesqrt(lenSq) : fallback;
}

float hash21(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float vnoise2d(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    return mix(
        mix(hash21(i), hash21(i + vec2(1.0, 0.0)), u.x),
        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbmPuddle(vec2 p) {
    float v = 0.0;
    float a = 0.54;
    mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    for (int i = 0; i < 4; i++) {
        v += a * vnoise2d(p);
        p = rot * p * 2.07 + vec2(13.7, 7.9);
        a *= 0.48;
    }
    return v;
}

float evalRainwaterField(vec2 worldXZ, float puddleScale) {
    float scale = max(puddleScale, 0.04);
    vec2 q = worldXZ * scale + vec2(19.3, 41.7);
    vec2 warp = vec2(
        fbmPuddle(q * 0.62 + vec2(4.2, 9.1)) - 0.5,
        fbmPuddle(q * 0.62 + vec2(18.6, 2.7)) - 0.5
    ) * 1.65;

    float macroBasin = fbmPuddle(q * 0.46 + warp * 0.65);
    float midPool = fbmPuddle(q * 1.15 + warp);
    float microShore = vnoise2d(q * 3.05 - warp * 0.45);
    return macroBasin * 0.52 + midPool * 0.36 + microShore * 0.12;
}

vec2 waterWaves(vec2 wxz, float timeSec, float distAtten) {
    vec2 p1 = wxz * 1.12 + vec2(timeSec * 0.40, timeSec * 0.25);
    vec2 p2 = vec2(wxz.x * 0.80 - wxz.y * 0.60, wxz.x * 0.60 + wxz.y * 0.80) * 2.02
            + vec2(-timeSec * 0.32, timeSec * 0.48);
    float eps = 0.085;
    float h1c = vnoise2d(p1);
    float h2c = vnoise2d(p2);
    vec2 grad1 = vec2(vnoise2d(p1 + vec2(eps, 0.0)) - h1c, vnoise2d(p1 + vec2(0.0, eps)) - h1c);
    vec2 grad2 = vec2(vnoise2d(p2 + vec2(eps, 0.0)) - h2c, vnoise2d(p2 + vec2(0.0, eps)) - h2c);
    float sw1 = sin(wxz.x * 2.0 + wxz.y * 1.3 + timeSec * 1.9);
    float sw2 = cos(wxz.x * 1.4 - wxz.y * 2.3 - timeSec * 1.6);
    vec2 grad = grad1 * 0.52 + grad2 * 0.36 + vec2(sw1 * 0.012 + sw2 * 0.008, sw1 * 0.008 - sw2 * 0.012);
    return grad * distAtten;
}

vec2 rippleLayer(vec2 wxz, float scale, float speed, float seedOffset, float timeSec) {
    vec2 scaled = wxz * scale;
    vec2 cell = floor(scaled);
    float hA = hash21(cell + seedOffset);
    float hB = hash21(cell.yx + seedOffset + 37.13);
    vec2 center = 0.22 + 0.56 * vec2(hA, hB);
    vec2 delta = fract(scaled) - center;
    float r = length(delta);

    float phase = fract(timeSec * speed + hA * 1.37 + hB * 0.63);
    float rad = 0.46 * phase;
    float front = r - rad;
    float env = sin(phase * 3.14159265) * (1.0 - smoothstep(0.24, 0.46, r));
    float ring = cos(front * 62.0) * exp(-abs(front) * 26.0) * env;

    vec2 dir = delta / max(r, 0.002);
    return dir * ring * 0.042;
}

vec2 rainRipples(vec2 wxz, float timeSec, float distAtten) {
    vec2 r0 = rippleLayer(wxz, 1.35, 0.92, 0.0, timeSec);
    vec2 r1 = rippleLayer(wxz + vec2(3.7, 11.4), 2.15, 1.24, 91.7, timeSec);
    return (r0 + r1 * 0.70) * distAtten;
}

// Pure IEEE-754 float unpacking of 1/16-block [botRelY, topRelY] + sub-block halfWidth (zero bitwise ops!)
bool unpackMapCell(vec2 cell, out float botRelY, out float topRelY, out float halfWidth) {
    if (cell.x < 0.0 || cell.x >= 256.0 || cell.y < 0.0 || cell.y >= 256.0) {
        botRelY = 0.0;
        topRelY = 0.0;
        halfWidth = 0.0;
        return false;
    }
    vec4 m = texture(WorldMapSampler, (cell + 0.5) * INV_MAP_SIZE);
    if (m.a < 0.004) {
        botRelY = 0.0;
        topRelY = 0.0;
        halfWidth = 0.0;
        return false;
    }
    float rInt = floor(m.r * 255.0 + 0.5);
    float gInt = floor(m.g * 255.0 + 0.5);
    float bInt = floor(m.b * 255.0 + 0.5);
    float bHi = floor((bInt + 0.25) * 0.0625);
    float bLo = bInt - bHi * 16.0;

    float top16 = rInt + bLo * 256.0;
    float bot16 = gInt + bHi * 256.0;
    topRelY = uMapOrigin.y + top16 * 0.0625;
    botRelY = uMapOrigin.y + bot16 * 0.0625;
    halfWidth = clamp(m.a * 0.5, 0.125, 0.50);
    return true;
}

bool intersectBox(vec3 ro, vec3 invRd, vec3 bMin, vec3 bMax, out float tNear, out float tFar) {
    vec3 t0 = (bMin - ro) * invRd;
    vec3 t1 = (bMax - ro) * invRd;
    vec3 tSmaller = min(t0, t1);
    vec3 tBigger = max(t0, t1);
    tNear = max(max(tSmaller.x, tSmaller.y), tSmaller.z);
    tFar = min(min(tBigger.x, tBigger.y), tBigger.z);
    return tFar >= tNear;
}

// Smooth anti-aliased ray-ellipsoid intersection for articulated humanoid limbs/head/torso
void testEllipsoidPart(
    vec3 roLocal,
    vec3 rdLocal,
    vec3 center,
    vec3 radii,
    float maxT,
    inout float bestT,
    inout float bestEdge
) {
    vec3 invR = 1.0 / max(radii, vec3(0.02));
    vec3 oc = (roLocal - center) * invR;
    vec3 rdS = rdLocal * invR;
    float a = dot(rdS, rdS);
    float b = dot(oc, rdS);
    float c = dot(oc, oc) - 1.0;
    float disc = b * b - a * c;
    if (disc > 0.0) {
        float sqrtD = sqrt(disc);
        float t = (-b - sqrtD) / max(a, 1.0e-6);
        if (t > 0.035 && t < bestT && t < maxT) {
            float chord = sqrtD / max(sqrt(a) * 0.36, 1.0e-4);
            float edge = smoothstep(0.0, 1.0, clamp(chord, 0.0, 1.0));
            if (edge > 0.02) {
                bestT = t;
                bestEdge = edge;
            }
        }
    }
}

void testArticulatedEntity(
    vec3 ro,
    vec3 rd,
    vec4 posYaw,
    vec4 shape,
    float maxT,
    inout float bestT,
    inout float bestEdge
) {
    float kindFlag = shape.w;
    if (kindFlag < 0.5) {
        return;
    }

    vec3 foot = posYaw.xyz;
    float bbW = shape.x;
    float bbH = shape.y;

    // Fast bounding-cylinder pre-reject in XZ
    vec2 relXZ = ro.xz - foot.xz;
    float maxHorizR = max(bbW * 0.85, 0.62);
    float aXZ = dot(rd.xz, rd.xz);
    if (aXZ > 1.0e-6) {
        float tClosestXZ = clamp(-dot(relXZ, rd.xz) / aXZ, 0.0, maxT);
        vec2 closestDelta = relXZ + rd.xz * tClosestXZ;
        if (dot(closestDelta, closestDelta) > maxHorizR * maxHorizR) {
            return;
        }
        float yAtClosest = ro.y + rd.y * tClosestXZ;
        if (yAtClosest < foot.y - 0.25 || yAtClosest > foot.y + bbH + 0.35) {
            return;
        }
    }

    // Transform ray into entity-local yaw frame (+X = shoulder axis, +Y = up from feet, +Z = forward)
    float yaw = posYaw.w;
    float cy = cos(yaw);
    float sy = sin(yaw);
    vec3 d = ro - foot;
    vec3 roL = vec3(d.x * cy + d.z * sy, d.y, -d.x * sy + d.z * cy);
    vec3 rdL = vec3(rd.x * cy + rd.z * sy, rd.y, -rd.x * sy + rd.z * cy);

    if (kindFlag < 1.75) {
        // Articulated Humanoid: Head + slim Torso + 2 swinging Arms + 2 swinging Legs (zero rectangular box!)
        float wS = bbW / 0.60;
        float hS = bbH / 1.80;
        float crouch = (kindFlag > 1.25) ? (0.15 * hS) : 0.0;
        float swing = shape.z;

        // Head
        testEllipsoidPart(roL, rdL, vec3(0.0, 1.58 * hS - crouch, 0.0), vec3(0.235 * wS, 0.245 * hS, 0.235 * wS), maxT, bestT, bestEdge);
        // Slim Torso (0.29m chest depth instead of 0.88m cube!)
        testEllipsoidPart(roL, rdL, vec3(0.0, 1.04 * hS - crouch * 0.65, 0.0), vec3(0.24 * wS, 0.35 * hS, 0.145 * wS), maxT, bestT, bestEdge);
        // Left & Right Arms
        testEllipsoidPart(roL, rdL, vec3( 0.335 * wS, 1.02 * hS - crouch * 0.65, -swing * 0.42 * wS), vec3(0.115 * wS, 0.34 * hS, 0.12 * wS), maxT, bestT, bestEdge);
        testEllipsoidPart(roL, rdL, vec3(-0.335 * wS, 1.02 * hS - crouch * 0.65,  swing * 0.42 * wS), vec3(0.115 * wS, 0.34 * hS, 0.12 * wS), maxT, bestT, bestEdge);
        // Left & Right Legs
        testEllipsoidPart(roL, rdL, vec3( 0.122 * wS, 0.38 * hS,  swing * 0.46 * wS), vec3(0.12 * wS, 0.39 * hS, 0.125 * wS), maxT, bestT, bestEdge);
        testEllipsoidPart(roL, rdL, vec3(-0.122 * wS, 0.38 * hS, -swing * 0.46 * wS), vec3(0.12 * wS, 0.39 * hS, 0.125 * wS), maxT, bestT, bestEdge);
    } else {
        // Non-humanoid mob: smooth yaw-oriented body + lower limb ellipsoid (zero boxy AABB corners)
        testEllipsoidPart(roL, rdL, vec3(0.0, bbH * 0.58, 0.0), vec3(bbW * 0.44, bbH * 0.36, bbW * 0.52), maxT, bestT, bestEdge);
        testEllipsoidPart(roL, rdL, vec3(0.0, bbH * 0.25, 0.0), vec3(bbW * 0.36, bbH * 0.26, bbW * 0.40), maxT, bestT, bestEdge);
    }
}

// Verifies no taller foreground block column occludes the camera's view of hitRelPos on screen
float evalCameraLineOfSight(vec3 hitRelPos, vec2 hitCell) {
    float vis = 1.0;
    for (int i = 1; i <= 4; i++) {
        float frac = float(i) * 0.20;
        vec3 p = hitRelPos * frac;
        vec2 mapXZ = p.xz + uMapOrigin.xz;
        vec2 c = floor(mapXZ);
        if (abs(c.x - hitCell.x) > 0.5 || abs(c.y - hitCell.y) > 0.5) {
            float botY;
            float topY;
            float hw;
            if (unpackMapCell(c, botY, topY, hw)) {
                vec2 subXZ = abs(fract(mapXZ) - 0.5);
                if (subXZ.x <= hw && subXZ.y <= hw && p.y >= botY + 0.06 && p.y <= topY - 0.06) {
                    vis *= 0.62;
                }
            }
        }
    }
    return vis;
}

void accumColorBilateralTap(
    vec2 sUv,
    float baseW,
    vec3 centerCol,
    inout vec3 sum,
    inout float wSum
) {
    vec3 c = texture(SceneSampler, sUv).rgb;
    vec3 diff = c - centerCol;
    float w = baseW / (1.0 + dot(diff, diff) * 16.0);
    sum += c * w;
    wSum += w;
}

// Edge-preserving 9-tap roughness cone filter on SceneSampler (GL4ES / MobileGLues safe)
vec3 sampleSceneRough(vec2 uv, vec2 pixel, float roughness, float rayTravel) {
    vec2 pad = pixel * 1.5;
    vec2 hi = vec2(1.0) - pad;
    vec2 baseUv = clamp(uv, pad, hi);
    vec3 c0 = texture(SceneSampler, baseUv).rgb;
    if (roughness <= 0.02) {
        return c0;
    }

    float coneRadius = (0.45 + roughness * 7.0) * clamp(rayTravel * 0.11 + 0.25, 0.25, 2.3);
    vec2 offX = vec2(pixel.x * coneRadius, 0.0);
    vec2 offY = vec2(0.0, pixel.y * coneRadius * 0.85);
    vec2 offD = pixel * (coneRadius * 0.68);

    vec3 sum = c0 * 0.32;
    float wSum = 0.32;

    accumColorBilateralTap(clamp(baseUv + offX, pad, hi), 0.11, c0, sum, wSum);
    accumColorBilateralTap(clamp(baseUv - offX, pad, hi), 0.11, c0, sum, wSum);
    accumColorBilateralTap(clamp(baseUv + offY, pad, hi), 0.11, c0, sum, wSum);
    accumColorBilateralTap(clamp(baseUv - offY, pad, hi), 0.11, c0, sum, wSum);

    accumColorBilateralTap(clamp(baseUv + vec2( offD.x,  offD.y), pad, hi), 0.06, c0, sum, wSum);
    accumColorBilateralTap(clamp(baseUv + vec2(-offD.x,  offD.y), pad, hi), 0.06, c0, sum, wSum);
    accumColorBilateralTap(clamp(baseUv + vec2( offD.x, -offD.y), pad, hi), 0.06, c0, sum, wSum);
    accumColorBilateralTap(clamp(baseUv + vec2(-offD.x, -offD.y), pad, hi), 0.06, c0, sum, wSum);

    return sum / max(wSum, 1.0e-4);
}

float screenBorderWeight(vec2 uv) {
    float wx = smoothstep(0.004, 0.085, uv.x) * (1.0 - smoothstep(0.915, 0.996, uv.x));
    float wy = smoothstep(0.004, 0.095, uv.y) * (1.0 - smoothstep(0.905, 0.996, uv.y));
    return wx * wy;
}

// Scene-derived highlight-compressed environment color (zero synthetic blue-white bloom!)
vec3 evalSceneEnvironment(mat4 vp, vec3 reflDir, vec2 fragUv, vec3 floorRgb) {
    vec3 farTarget = vRelPos + vec3(reflDir.x, max(reflDir.y, 0.18), reflDir.z) * 44.0;
    vec4 clipEnv = vp * vec4(farTarget, 1.0);
    float envX = fragUv.x;
    if (clipEnv.w > 0.08) {
        envX = clamp((clipEnv.x / clipEnv.w) * 0.5 + 0.5, 0.05, 0.95);
    }

    vec3 u0 = texture(SceneSampler, vec2(envX, 0.86)).rgb;
    vec3 u1 = texture(SceneSampler, vec2(clamp(envX - 0.055, 0.03, 0.97), 0.90)).rgb;
    vec3 u2 = texture(SceneSampler, vec2(clamp(envX + 0.055, 0.03, 0.97), 0.81)).rgb;
    vec3 envRgb = u0 * 0.44 + u1 * 0.28 + u2 * 0.28;

    // Blend gently with local floor tonality so dark overhangs/bridges never pick up harsh bright sky contrast
    float floorLuma = dot(floorRgb, LUMA_WEIGHTS);
    envRgb = mix(envRgb, floorRgb * 1.08, 0.26);

    // Soft-knee highlight & cyan-blue glare compression (`修复蓝白泛光`)
    float envLuma = dot(envRgb, LUMA_WEIGHTS);
    float knee = 0.42;
    if (envLuma > knee) {
        float excess = envLuma - knee;
        float compressedLuma = knee + excess / (1.0 + excess * 2.8);
        envRgb *= compressedLuma / max(envLuma, 1.0e-4);
    }
    // Prevent oversaturated cyan/blue sky dominance on neutral stone
    float finalLuma = dot(envRgb, LUMA_WEIGHTS);
    float maxAllowedChroma = max(floorLuma * 0.45, 0.16);
    vec3 chroma = envRgb - vec3(finalLuma);
    float chromaLen = length(chroma);
    if (chromaLen > maxAllowedChroma) {
        envRgb = vec3(finalLuma) + chroma * (maxAllowedChroma / chromaLen);
    }
    return clamp(envRgb, vec3(0.0), vec3(0.72));
}

void main() {
    if (vRelPos.y > -0.02 || vClipW <= 0.05) {
        discard;
    }

    float radius = max(uMeshOffset.w, 8.0);
    float horizDist = length(vRelPos.xz);
    float distFade = 1.0 - smoothstep(radius * 0.72, radius * 0.99, horizDist);
    if (distFade <= 0.002) {
        discard;
    }

    mat4 vp = mat4(uVp0, uVp1, uVp2, uVp3);
    vec2 pixel = uOptics.xy;
    vec2 fragUv = clamp(gl_FragCoord.xy * pixel, vec2(0.001), vec2(0.999));

    float kind = vMeta.r; // 1.0 = water, 0.5 = ice/glass, 0.0 = solid ground
    bool isWater = kind > 0.75;
    bool isSmooth = !isWater && kind > 0.25;

    float baseStrength = uOptics.z;
    float baseRoughness = clamp(uOptics.w, 0.0, 1.0);
    float fresnelBoost = clamp(uPuddleParams.x, 0.0, 1.0);
    bool rainwaterMode = uPuddleParams.y > 0.5;
    float timeSec = uMapOrigin.w;

    float waveDistAtten = 1.0 - smoothstep(14.0, radius * 0.92, horizDist);
    float puddleMask = 1.0;
    float dampDarken = 0.0;
    float meniscus = 0.0;
    float effectiveRoughness = baseRoughness;
    vec2 normalGrad = vec2(0.0);

    if (!rainwaterMode) {
        puddleMask = 1.0;
        if (isWater) {
            normalGrad = waterWaves(vWorldXZ, timeSec, 0.28 + 0.52 * waveDistAtten) * 0.40;
            effectiveRoughness = baseRoughness * 0.35;
        } else if (isSmooth) {
            effectiveRoughness = baseRoughness * 0.55;
        }
    } else {
        float rippleAmt = uRainParams.z;
        if (isWater) {
            puddleMask = 1.0;
            effectiveRoughness = baseRoughness * 0.28;
            normalGrad += waterWaves(vWorldXZ, timeSec, 0.32 + 0.60 * waveDistAtten) * 0.68;
            if (rippleAmt > 0.01) {
                normalGrad += rainRipples(vWorldXZ, timeSec, waveDistAtten) * rippleAmt;
            }
        } else {
            float field = evalRainwaterField(vWorldXZ, uPuddleParams.w);
            float cov = clamp(uPuddleParams.z, 0.02, 0.98);
            float soft = max(uRainParams.x, 0.01);
            float threshold = 1.0 - cov;

            puddleMask = smoothstep(threshold - soft, threshold + soft, field);
            if (isSmooth) {
                puddleMask = max(puddleMask, 0.60);
            }
            float dampZone = smoothstep(threshold - soft * 2.6 - 0.09, threshold + soft * 0.45, field);
            dampDarken = dampZone * uRainParams.y;
            meniscus = smoothstep(0.02, 0.18, puddleMask) * (1.0 - smoothstep(0.18, 0.46, puddleMask));
            effectiveRoughness = mix(baseRoughness, baseRoughness * 0.28, puddleMask);

            if (puddleMask > 0.012) {
                normalGrad += waterWaves(vWorldXZ * 1.32, timeSec * 0.65, waveDistAtten) * (0.12 * puddleMask);
                if (rippleAmt > 0.01) {
                    normalGrad += rainRipples(vWorldXZ, timeSec, waveDistAtten) * (rippleAmt * 0.82 * puddleMask);
                }
            }
        }
    }

    if (puddleMask <= 0.003 && dampDarken <= 0.003) {
        discard;
    }

    vec3 viewDir = safeNormalize(vRelPos, vec3(0.0, -1.0, 0.0));
    vec3 surfNormal = safeNormalize(vec3(-normalGrad.x, 1.0, -normalGrad.y), vec3(0.0, 1.0, 0.0));
    vec3 reflDir = reflect(viewDir, surfNormal);
    reflDir.y = max(reflDir.y, 0.008);
    reflDir = normalize(reflDir);

    float maxRayDist = radius * 1.25;
    vec3 floorRgb = texture(SceneSampler, fragUv).rgb;

    bool hitBlock = false;
    float blockT = maxRayDist;
    vec2 hitCell = vec2(-999.0);

    // 1. Exact 2D Amanatides-Woo DDA against 1/16-block 3D sub-block WorldMapSampler
    if (puddleMask > 0.003) {
        vec3 invRd = 1.0 / vec3(
            abs(reflDir.x) > 1.0e-5 ? reflDir.x : (reflDir.x >= 0.0 ? 1.0e-5 : -1.0e-5),
            abs(reflDir.y) > 1.0e-5 ? reflDir.y : 1.0e-5,
            abs(reflDir.z) > 1.0e-5 ? reflDir.z : (reflDir.z >= 0.0 ? 1.0e-5 : -1.0e-5)
        );

        vec3 rayStart = vRelPos + reflDir * 0.06;
        vec2 mapStartXZ = rayStart.xz + uMapOrigin.xz;
        vec2 cell = floor(mapStartXZ);

        vec2 stepDir = vec2(reflDir.x >= 0.0 ? 1.0 : -1.0, reflDir.z >= 0.0 ? 1.0 : -1.0);
        vec2 nextBoundary = cell + vec2(reflDir.x >= 0.0 ? 1.0 : 0.0, reflDir.z >= 0.0 ? 1.0 : 0.0);
        vec2 tMax = (nextBoundary - mapStartXZ) * invRd.xz;
        vec2 tDelta = abs(invRd.xz);

        float tCur = 0.06;
        for (int step = 0; step < 56; step++) {
            if (tCur > maxRayDist) {
                break;
            }
            if (cell.x < 0.0 || cell.x >= 256.0 || cell.y < 0.0 || cell.y >= 256.0) {
                break;
            }

            float botRelY;
            float topRelY;
            float hw;
            if (unpackMapCell(cell, botRelY, topRelY, hw)) {
                if (topRelY > vRelPos.y + 0.048) {
                    vec2 cellMinRelXZ = cell - uMapOrigin.xz;
                    float inset = 0.5 - hw;
                    vec3 bMin = vec3(cellMinRelXZ.x + inset, botRelY, cellMinRelXZ.y + inset);
                    vec3 bMax = vec3(cellMinRelXZ.x + 1.0 - inset, topRelY, cellMinRelXZ.y + 1.0 - inset);
                    float tNear;
                    float tFar;
                    if (intersectBox(vRelPos, invRd, bMin, bMax, tNear, tFar)) {
                        // Avoid self-hitting the floor/stair block the ray originates inside near the player.
                        if (tNear >= 0.035 || botRelY > vRelPos.y + 0.06) {
                            float tHit = max(tNear, 0.055);
                            if (tFar >= tHit && tHit <= maxRayDist) {
                                vec3 hitP = vRelPos + reflDir * tHit;
                                if (hitP.y > vRelPos.y + 0.022) {
                                    hitBlock = true;
                                    blockT = tHit;
                                    hitCell = cell;
                                    break;
                                }
                            }
                        }
                    }
                }
            }

            if (tMax.x < tMax.y) {
                tCur = 0.06 + tMax.x;
                tMax.x += tDelta.x;
                cell.x += stepDir.x;
            } else {
                tCur = 0.06 + tMax.y;
                tMax.y += tDelta.y;
                cell.y += stepDir.y;
            }
        }
    }

    // 2. Yaw-oriented articulated humanoid/mob multi-ellipsoid silhouette intersection (zero 3D AABB box!)
    float entT = blockT;
    float entEdge = 0.0;
    if (puddleMask > 0.003 && uRainParams.w > 0.5) {
        testArticulatedEntity(vRelPos, reflDir, uEntPosYaw0, uEntShape0, maxRayDist, entT, entEdge);
        if (uRainParams.w > 1.5) {
            testArticulatedEntity(vRelPos, reflDir, uEntPosYaw1, uEntShape1, maxRayDist, entT, entEdge);
        }
        if (uRainParams.w > 2.5) {
            testArticulatedEntity(vRelPos, reflDir, uEntPosYaw2, uEntShape2, maxRayDist, entT, entEdge);
        }
        if (uRainParams.w > 3.5) {
            testArticulatedEntity(vRelPos, reflDir, uEntPosYaw3, uEntShape3, maxRayDist, entT, entEdge);
        }
        if (uRainParams.w > 4.5) {
            testArticulatedEntity(vRelPos, reflDir, uEntPosYaw4, uEntShape4, maxRayDist, entT, entEdge);
        }
        if (uRainParams.w > 5.5) {
            testArticulatedEntity(vRelPos, reflDir, uEntPosYaw5, uEntShape5, maxRayDist, entT, entEdge);
        }
    }

    bool hasSkyLight = uEnvParams.x > 0.5;
    float skyAccess = hasSkyLight ? max(smoothstep(0.04, 0.55, vMeta.g), 0.28) : 0.0;
    vec3 envColor = evalSceneEnvironment(vp, reflDir, fragUv, floorRgb);

    // Smooth depth-free planar vertical mirror bounce fills the near-player zone (0..12 blocks)
    // where steep reflection rays either miss WorldMapSampler or project past the top screen edge.
    vec2 mirrorUv = vec2(fragUv.x, clamp(1.0 - fragUv.y, 0.03, 0.97));
    float mirrorEdge = screenBorderWeight(mirrorUv);
    vec3 mirrorRaw = sampleSceneRough(mirrorUv, pixel, max(effectiveRoughness, 0.24), 10.0);
    float mirrorLuma = dot(mirrorRaw, vec3(0.299, 0.587, 0.114));
    vec3 mirrorColor = mirrorRaw / (1.0 + max(mirrorLuma - 0.55, 0.0) * 0.65);
    float nearMirrorW = (1.0 - smoothstep(radius * 0.38, radius * 0.92, horizDist)) * mirrorEdge;
    vec3 baseEnvColor = mix(envColor, mirrorColor, nearMirrorW * 0.62);

    float ndotv = clamp(dot(-viewDir, surfNormal), 0.0, 1.0);
    float schlick = safePow(1.0 - ndotv, 3.4);
    float minF = mix(0.24, 0.60, 1.0 - fresnelBoost);
    float fresnelTerm = mix(minF, 1.0, schlick);

    // Continuous sheen baseline eliminates the 32x hard step cliff at WorldMap voxel boundaries
    // and keeps near-player floors visibly reflective without harsh blue-white sky bloom.
    float skySheenCap;
    if (isWater) {
        skySheenCap = skyAccess * mix(0.30, 0.56, schlick);
    } else if (rainwaterMode) {
        skySheenCap = skyAccess * puddleMask * mix(0.22, 0.48, schlick);
    } else if (isSmooth) {
        skySheenCap = skyAccess * mix(0.22, 0.46, schlick);
    } else {
        skySheenCap = skyAccess * mix(0.16, 0.38, schlick);
    }

    vec3 reflColor = baseEnvColor;
    float reflConfidence = max(skySheenCap, nearMirrorW * (isWater ? 0.48 : (isSmooth ? 0.36 : 0.28)));

    if (entEdge > 0.02) {
        vec3 entHitPos = vRelPos + reflDir * entT;
        vec4 entClip = vp * vec4(entHitPos, 1.0);
        if (entClip.w > 0.08) {
            vec2 entUv = (entClip.xy / entClip.w) * 0.5 + 0.5;
            float borderW = screenBorderWeight(entUv);
            if (borderW > 0.005) {
                float travelAtten = 1.0 - smoothstep(radius * 0.72, maxRayDist, entT) * 0.40;
                vec3 entRgb = sampleSceneRough(entUv, pixel, effectiveRoughness * 0.75, entT);
                float hitW = clamp(entEdge * borderW * travelAtten, 0.0, 1.0);
                reflColor = mix(baseEnvColor, entRgb, hitW);
                reflConfidence = mix(reflConfidence, 1.0, hitW);
            }
        }
    } else if (hitBlock) {
        vec3 blkHitPos = vRelPos + reflDir * blockT;
        vec4 blkClip = vp * vec4(blkHitPos, 1.0);
        if (blkClip.w > 0.08) {
            vec2 blkUv = (blkClip.xy / blkClip.w) * 0.5 + 0.5;
            float borderW = screenBorderWeight(blkUv);
            if (borderW > 0.005) {
                float losVis = evalCameraLineOfSight(blkHitPos, hitCell);
                float travelAtten = 1.0 - smoothstep(radius * 0.72, maxRayDist, blockT) * 0.45;
                vec3 blkRgb = sampleSceneRough(blkUv, pixel, effectiveRoughness, blockT);
                // Smoothly blend hitBlock over baseEnvColor to eliminate razor-sharp 1-block sawtooth steps.
                float distSmooth = smoothstep(0.18, 1.15, blockT);
                float hitW = clamp(borderW * losVis * travelAtten * distSmooth, 0.0, 1.0);
                reflColor = mix(baseEnvColor, blkRgb, hitW);
                reflConfidence = mix(reflConfidence, 0.92 * travelAtten, hitW);
            }
        }
    } else if (!hasSkyLight && vMeta.b > 0.06) {
        vec2 indoorUv = vec2(fragUv.x, clamp(fragUv.y + 0.22, 0.06, 0.94));
        vec3 indoorBounce = sampleSceneRough(indoorUv, pixel, max(effectiveRoughness, 0.35), 8.0) * 0.68;
        reflColor = mix(baseEnvColor, indoorBounce, 0.72);
        reflConfidence = max(reflConfidence, smoothstep(0.06, 0.80, vMeta.b) * screenBorderWeight(indoorUv) * 0.36);
    }

    float modeScale = rainwaterMode ? 0.88 : 1.0;
    float reflAlpha = clamp(
        baseStrength * modeScale * fresnelTerm * puddleMask * reflConfidence * distFade,
        0.0,
        rainwaterMode ? 0.76 : 0.82
    );

    // Subtle scene-matched surface-tension rim on rainwater puddle edges (never bright blue-white!)
    vec3 finalReflRgb = reflColor + envColor * (meniscus * skyAccess * 0.045);

    // Two-layer premultiplied composition: darken porous wet ground by dAlpha, then blend reflection by reflAlpha
    float dAlpha = clamp(dampDarken * (1.0 - puddleMask * 0.30) * distFade, 0.0, 0.48);
    float totalAlpha = clamp(reflAlpha + dAlpha * (1.0 - reflAlpha), 0.0, 0.88);
    if (totalAlpha <= 0.002) {
        discard;
    }

    vec3 premulRgb = finalReflRgb * reflAlpha;
    fragColor = vec4(premulRgb, totalAlpha);
}
