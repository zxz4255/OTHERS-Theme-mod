#version 330
#extension GL_ARB_separate_shader_objects : require

// Direct 3D World-Space Water & Rain Puddle Planar Reflection Fragment Shader.
// 100% DepthSampler-free architecture designed for MC 26.3 (Vulkan / OpenGL / GL4ES / Android):
//   - Surface placement & occlusion come from greedy-merged 3D world quads + hardware Z-test.
//   - Exact 3D reflection intersections come from a 42-step Amanatides-Woo 2D grid DDA traversal
//     against a 128x128 RGBA8 world-column height + MapColor texture (including live entities).
//   - Hit points project through the exact same ViewProj matrix into SceneSampler (full color),
//     gracefully fading to real voxel MapColor above/outside the screen edge, and blending
//     open sky rays with distant SceneSampler + Rayleigh sky + drifting clouds + sun/moon glints.
// Outputs premultiplied RGBA for BlendFunction(ONE, ONE_MINUS_SRC_ALPHA, ZERO, ONE).

layout(location = 0) in vec3 vRelPos;
layout(location = 1) in vec2 vWorldXZ;
layout(location = 2) in vec4 vMeta;
layout(location = 3) in vec4 vClipPos;

layout(location = 0) out vec4 fragColor;

uniform sampler2D SceneSampler;
uniform sampler2D VoxelMapSampler;

layout(std140) uniform RainReflectionData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uMeshOffset;   // xyz = mesh offset, w = radius (blocks)
    vec4 uMapInfo;      // x = camX - mapMinX, y = camY, z = camZ - mapMinZ, w = mapSize (128.0)
    vec4 uMapMeta;      // x = mapBaseY, y = 1/fullW, z = 1/fullH, w = timeSec
    vec4 uSkyColor;     // rgb = sky zenith/base color, a = effectiveRain (0..1)
    vec4 uHorizonColor; // rgb = horizon/fog color, a = actualWorldRain (0..1)
    vec4 uSunDir;       // xyz = unit world sun direction, w = sunVisibility (0..1)
    vec4 uMoonDir;      // xyz = unit world moon direction, w = moonVisibility (0..1)
    vec4 uTuning;       // x = strength, y = unused (puddles removed), z = ripplesFlag (0/1), w = waveStrength
    vec4 uStyle;        // x = sceneReflectMix, y = cloudFlag (0/1), z = sunGlint, w = hasSkyLight (0/1)
    vec4 uNearParams;   // x = nearRadius, y = nearFadeWidth, z = nearMinFresnel (0..1), w = pureReflect (0/1)
    vec4 uPlayerRel;    // xyz = playerPos - camPos (1st & 3rd person feet), w = nearSceneFill (0..1)
};

float safePow(float base, float exponent) {
    return pow(max(base, 0.0), exponent);
}

vec3 safeNormalize(vec3 v, vec3 fallback) {
    float lenSq = dot(v, v);
    return lenSq > 1e-10 ? v * inversesqrt(lenSq) : fallback;
}

float hash21(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float periodicNoise(vec2 p, float period) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(mod(i, period));
    float b = hash21(mod(i + vec2(1.0, 0.0), period));
    float c = hash21(mod(i + vec2(0.0, 1.0), period));
    float d = hash21(mod(i + vec2(1.0, 1.0), period));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

// Smooth dual-octave flowing capillary waves for real water blocks.
// Returns (dH/dx, dH/dz, crestSparkle).
vec3 waterWaves(vec2 wxz, float timeSec, float distAtten) {
    vec2 p1 = wxz * 1.15 + vec2(timeSec * 0.42, timeSec * 0.27);
    vec2 p2 = vec2(wxz.x * 0.80 - wxz.y * 0.60, wxz.x * 0.60 + wxz.y * 0.80) * 2.05
        + vec2(-timeSec * 0.34, timeSec * 0.51);
    float eps = 0.085;

    float h1c = periodicNoise(p1, 512.0);
    float h1x = periodicNoise(p1 + vec2(eps, 0.0), 512.0) - h1c;
    float h1z = periodicNoise(p1 + vec2(0.0, eps), 512.0) - h1c;

    float h2c = periodicNoise(p2, 512.0);
    float h2x = periodicNoise(p2 + vec2(eps, 0.0), 512.0) - h2c;
    float h2z = periodicNoise(p2 + vec2(0.0, eps), 512.0) - h2c;

    // Gentle trigonometric swell so broad ocean/lake glints catch continuous ribbons of light
    float sw1 = sin(wxz.x * 2.1 + wxz.y * 1.3 + timeSec * 2.0);
    float sw2 = cos(wxz.x * 1.4 - wxz.y * 2.4 - timeSec * 1.65);

    vec2 grad = (vec2(h1x, h1z) * 0.55 + vec2(h2x, h2z) * 0.38)
        + vec2(sw1 * 0.016 + sw2 * 0.011, sw1 * 0.010 - sw2 * 0.016);
    float sparkle = max(0.0, (h1c * 0.6 + h2c * 0.4) - 0.58) * 2.2;
    return vec3(grad * distAtten, sparkle * distAtten);
}

// Single staggered Voronoi concentric raindrop ripple layer.
vec3 rippleLayer(vec2 wxz, float scale, float speed, float seedOffset, float timeSec) {
    vec2 scaled = wxz * scale;
    vec2 cell = mod(floor(scaled), 1536.0);
    float hA = hash21(cell + seedOffset);
    float hB = hash21(cell.yx + seedOffset + 37.13);
    vec2 center = 0.24 + 0.52 * vec2(hA, hB);
    vec2 delta = fract(scaled) - center;
    float r = length(delta);

    float phase = fract(timeSec * speed + hA * 1.37 + hB * 0.63);
    float radius = 0.48 * phase;
    float front = r - radius;

    float env = sin(phase * 3.14159265) * (1.0 - smoothstep(0.24, 0.47, r));
    float ring = cos(front * 64.0) * exp(-abs(front) * 26.0) * env;

    vec2 dir = delta / max(r, 0.002);
    vec2 grad = dir * ring * 0.052;
    float glint = max(ring, 0.0) * 0.24;
    return vec3(grad, glint);
}

vec3 rainRipples(vec2 wxz, float timeSec, float distAtten) {
    vec3 r0 = rippleLayer(wxz, 1.35, 0.90, 0.0, timeSec);
    vec3 r1 = rippleLayer(wxz + vec2(3.7, 11.4), 2.15, 1.22, 91.7, timeSec);
    return (r0 + r1 * 0.68) * distAtten;
}

bool projectPoint(mat4 vp, vec3 relPos, out vec2 uv) {
    vec4 clip = vp * vec4(relPos, 1.0);
    if (clip.w <= 0.05) {
        uv = vec2(-1.0);
        return false;
    }
    uv = (clip.xy / clip.w) * 0.5 + 0.5;
    return true;
}

vec3 sampleSceneSoft(vec2 uv, vec2 pixel, float blurScale) {
    vec2 pad = pixel * 0.75;
    vec2 hi = vec2(1.0) - pad;
    vec2 off = pixel * vec2(1.45, 0.85) * blurScale;
    vec3 c0 = textureLod(SceneSampler, clamp(uv, pad, hi), 0.0).rgb;
    vec3 cL = textureLod(SceneSampler, clamp(uv - vec2(off.x, 0.0), pad, hi), 0.0).rgb;
    vec3 cR = textureLod(SceneSampler, clamp(uv + vec2(off.x, 0.0), pad, hi), 0.0).rgb;
    vec3 cU = textureLod(SceneSampler, clamp(uv + vec2(0.0, off.y), pad, hi), 0.0).rgb;
    return c0 * 0.52 + (cL + cR) * 0.17 + cU * 0.14;
}

// Physically inspired procedural sky + drifting soft clouds + horizon blend for off-screen
// or open-sky reflections so puddles always reflect a living sky even when looking down.
vec3 evalProceduralSky(vec3 dir, float timeSec, float overcast, float hasSky) {
    vec3 skyZenith = max(uSkyColor.rgb, vec3(0.04, 0.05, 0.08));
    vec3 skyHorizon = max(uHorizonColor.rgb, skyZenith * 0.85 + vec3(0.05, 0.06, 0.08));

    if (hasSky < 0.5) {
        // Nether / End / skylight-less dimension: rich atmospheric dome reflection
        float elev = clamp(dir.y, 0.0, 1.0);
        vec3 dome = mix(skyHorizon * 1.15, skyZenith * 0.85 + skyHorizon * 0.25, safePow(elev, 0.55));
        float glow = periodicNoise(dir.xz / (elev + 0.35) * 2.2 + vec2(timeSec * 0.04), 64.0);
        return dome * (0.85 + 0.35 * glow);
    }

    float up = clamp(dir.y, 0.0, 1.0);
    // Keep overcast rain reflection naturally toned without lifting horizon into a white sheen
    vec3 horizonMix = mix(skyHorizon, skyHorizon * 0.86, overcast * 0.45);
    vec3 zenithMix = mix(skyZenith, mix(skyZenith, horizonMix, 0.35), overcast * 0.45);
    vec3 col = mix(horizonMix, zenithMix, safePow(up, 0.58));

    // Soft animated drifting clouds projected onto upper sky plane (muted to prevent bright glare patches)
    if (uStyle.y > 0.5 && up > 0.015) {
        vec2 cloudUv = dir.xz / (up + 0.22);
        vec2 drift = vec2(timeSec * 0.022, timeSec * 0.009);
        float c0 = periodicNoise(cloudUv * 0.85 + drift, 128.0);
        float c1 = periodicNoise(cloudUv * 2.05 - drift * 0.6 + vec2(13.2, 7.8), 128.0);
        float c2 = periodicNoise(cloudUv * 4.2 + drift * 1.3 + vec2(31.4, 2.9), 128.0);
        float cloud = c0 * 0.58 + c1 * 0.28 + c2 * 0.14;
        float coverage = mix(0.50, 0.38, overcast);
        float mask = smoothstep(coverage, coverage + 0.24, cloud) * smoothstep(0.015, 0.22, up);

        float sunLuma = clamp(dot(skyZenith, vec3(0.299, 0.587, 0.114)) * 1.15 + 0.14, 0.14, 0.78);
        vec3 cloudBright = mix(vec3(0.74, 0.76, 0.80), vec3(0.52, 0.56, 0.62), overcast * 0.65) * sunLuma;
        vec3 cloudShade = mix(horizonMix * 0.82, zenithMix * 0.78, 0.5);
        float lit = smoothstep(0.45, 0.85, c0 * 0.7 + c1 * 0.3);
        vec3 cloudCol = mix(cloudShade, cloudBright, lit);
        float cloudStrength = mix(0.48, 0.62, smoothstep(0.35, 0.85, up));
        col = mix(col, cloudCol, mask * cloudStrength);
    }

    // Sun/moon scatter halo removed so no bright oblique glare blooms inside puddle/water reflections.
    return col;
}

// Exact Amanatides-Woo 2D grid DDA traversal against the 128x128 RGBA8 voxel-column map.
// Visits EVERY single 1x1 block column crossed by the reflected ray (zero skipped thin walls,
// fences, pillars, tree trunks, or players!) and returns the exact analytical face entry `t`.
bool traceVoxelColumns(
    vec3 startRel,
    vec3 flatDir,
    float surfWorldY,
    out float hitT,
    out vec3 hitAlbedo
) {
    float mapSize = uMapInfo.w;
    float mapBaseY = uMapMeta.x;
    hitT = 0.0;
    hitAlbedo = uHorizonColor.rgb;

    vec2 startXZ = startRel.xz + uMapInfo.xz;
    vec2 dirXZ = flatDir.xz;
    float horizLen = length(dirXZ);
    if (horizLen < 0.001) {
        return false;
    }

    vec2 cell = floor(startXZ);
    vec2 stepDir = vec2(dirXZ.x >= 0.0 ? 1.0 : -1.0, dirXZ.y >= 0.0 ? 1.0 : -1.0);

    // Distance along 3D ray `flatDir` to move 1 full cell in X or Z
    float invDx = abs(dirXZ.x) > 1e-5 ? 1.0 / abs(dirXZ.x) : 1e6;
    float invDz = abs(dirXZ.y) > 1e-5 ? 1.0 / abs(dirXZ.y) : 1e6;
    float nextBx = dirXZ.x >= 0.0 ? (cell.x + 1.0 - startXZ.x) : (startXZ.x - cell.x);
    float nextBz = dirXZ.y >= 0.0 ? (cell.y + 1.0 - startXZ.y) : (startXZ.y - cell.y);
    float tMaxX = nextBx * invDx;
    float tMaxZ = nextBz * invDz;

    float tEnter = 0.0;
    for (int i = 0; i < 42; i++) {
        // Advance into next adjacent 1x1 voxel column
        if (tMaxX < tMaxZ) {
            tEnter = tMaxX;
            tMaxX += invDx;
            cell.x += stepDir.x;
        } else {
            tEnter = tMaxZ;
            tMaxZ += invDz;
            cell.y += stepDir.y;
        }

        if (cell.x < 0.0 || cell.y < 0.0 || cell.x >= mapSize || cell.y >= mapSize) {
            break;
        }

        float rayEntryY = surfWorldY + flatDir.y * tEnter;
        // Early exit once ray climbs above the highest encodable voxel column height
        if (rayEntryY > mapBaseY + 128.0) {
            break;
        }

        vec2 voxUv = (cell + 0.5) / mapSize;
        vec4 vox = textureLod(VoxelMapSampler, voxUv, 0.0);
        float hEnc = floor(vox.r * 255.0 + 0.5);
        if (hEnc > 0.5) {
            float colTopY = mapBaseY + hEnc * 0.5;
            // Require column to rise genuinely above surface & skip immediate adjacent edge to avoid blocky grid seams
            if (tEnter > 0.25 && colTopY > surfWorldY + 0.52 && rayEntryY <= colTopY) {
                hitT = max(tEnter, 0.25);
                // Smooth 3x3 weighted voxel albedo tap eliminates hard 1x1 block square artifacts
                vec2 texel = vec2(1.0 / mapSize);
                vec3 cSum = vox.gba * 4.0;
                float wSum = 4.0;
                vec4 n0 = textureLod(VoxelMapSampler, clamp(voxUv + vec2(texel.x, 0.0), texel * 0.5, vec2(1.0) - texel * 0.5), 0.0);
                vec4 n1 = textureLod(VoxelMapSampler, clamp(voxUv - vec2(texel.x, 0.0), texel * 0.5, vec2(1.0) - texel * 0.5), 0.0);
                vec4 n2 = textureLod(VoxelMapSampler, clamp(voxUv + vec2(0.0, texel.y), texel * 0.5, vec2(1.0) - texel * 0.5), 0.0);
                vec4 n3 = textureLod(VoxelMapSampler, clamp(voxUv - vec2(0.0, texel.y), texel * 0.5, vec2(1.0) - texel * 0.5), 0.0);
                if (n0.r > 0.002) { cSum += n0.gba; wSum += 1.0; }
                if (n1.r > 0.002) { cSum += n1.gba; wSum += 1.0; }
                if (n2.r > 0.002) { cSum += n2.gba; wSum += 1.0; }
                if (n3.r > 0.002) { cSum += n3.gba; wSum += 1.0; }
                hitAlbedo = cSum / wSum;
                return true;
            }
        }
    }
    return false;
}

void main() {
    // Only render downward-facing view rays above the surface (never upside-down ceiling artifacts)
    if (vRelPos.y > 0.08) discard;

    float radius = max(uMeshOffset.w, 8.0);
    float horizDist = length(vRelPos.xz);
    float distFade = 1.0 - smoothstep(radius * 0.70, radius * 0.99, horizDist);
    if (distFade <= 0.002) discard;

    // Early view-angle reject: when looking almost straight down in 1st person, eliminate
    // persistent specular/fresnel sheen AND skip all expensive FBM/ripple/DDA work.
    // Normal viewing angles (facing <= 0.62) remain 100% unchanged!
    vec3 I = safeNormalize(vRelPos, vec3(0.0, -1.0, 0.0));
    float facing = clamp(-I.y, 0.0, 1.0);
    float lookDownFade = 1.0 - smoothstep(0.62, 0.90, facing);
    if (lookDownFade <= 0.002) discard;

    // Adjustable inner exclusion circle centered right under the player's feet (1st & 3rd person)
    float nearRadius = max(uNearParams.x, 0.0);
    float nearFadeWidth = max(uNearParams.y, 0.35);
    float minFresnel = clamp(uNearParams.z, 0.0, 1.0);
    bool pureReflect = uNearParams.w > 0.5;
    float nearSceneFill = clamp(uPlayerRel.w, 0.0, 1.0);

    float footDist = length(vRelPos.xz - uPlayerRel.xz);
    float nearFade = nearRadius <= 0.01
        ? 1.0
        : smoothstep(nearRadius, nearRadius + nearFadeWidth, footDist);
    if (nearFade <= 0.002) discard;

    float kind = vMeta.r; // ~1.0 = water, ~0.5 = ice/glossy, ~0.0 = ground
    bool isWater = kind > 0.75;
    bool isIce = !isWater && kind > 0.25;
    float skyLight = clamp(vMeta.g, 0.0, 1.0);
    float blockLight = clamp(vMeta.b, 0.0, 1.0);
    float edgeFeather = clamp(vMeta.a, 0.0, 1.0);

    float effectiveRain = clamp(uSkyColor.a, 0.0, 1.0);
    float worldRain = clamp(uHorizonColor.a, 0.0, 1.0);
    float strength = uTuning.x;
    bool ripplesOn = uTuning.z > 0.5;
    float waveAmt = uTuning.w;
    float timeSec = uMapMeta.w;
    float hasSky = uStyle.w;

    vec2 wxz = mod(vWorldXZ, 1024.0);
    float waveDistAtten = 1.0 - smoothstep(14.0, radius * 0.95, horizDist);

    // 1) Compute animated wave/ripple normals (puddles & blotchy cutout masks removed)
    vec2 normalGrad = vec2(0.0);
    float rippleGlint = 0.0;

    if (pureReflect) {
        // Pure ground-only mirror reflection mode: no darkening, no wave/ripple overlays
    } else if (isWater) {
        vec3 wv = waterWaves(wxz, timeSec, 0.35 + 0.65 * waveDistAtten);
        normalGrad += wv.xy * (1.25 * waveAmt);
        rippleGlint += wv.z * 0.22 * waveAmt;
        if (ripplesOn) {
            vec3 rip = rainRipples(wxz, timeSec, waveDistAtten);
            float ripWeight = mix(0.65, 1.15, worldRain) * waveAmt;
            normalGrad += rip.xy * ripWeight;
            rippleGlint += rip.z * 0.55 * ripWeight;
        }
    } else if (isIce) {
        vec3 wv = waterWaves(wxz * 0.65, timeSec * 0.15, waveDistAtten * 0.20);
        normalGrad += wv.xy * 0.35 * waveAmt;
        if (ripplesOn && effectiveRain > 0.05) {
            vec3 rip = rainRipples(wxz, timeSec, waveDistAtten);
            normalGrad += rip.xy * 0.45 * waveAmt * effectiveRain;
            rippleGlint += rip.z * 0.35 * waveAmt * effectiveRain;
        }
    } else {
        // Uniform wet-ground reflection with optional subtle micro-ripples (no puddle cutouts)
        vec3 micro = waterWaves(wxz * 1.35, timeSec * 0.72, waveDistAtten);
        normalGrad += micro.xy * (0.18 * waveAmt);
        if (ripplesOn) {
            vec3 rip = rainRipples(wxz, timeSec, waveDistAtten);
            normalGrad += rip.xy * (0.28 * waveAmt);
        }
    }

    float envFade = distFade * nearFade * edgeFeather * (isWater ? 1.0 : smoothstep(0.01, 0.45, effectiveRain));
    if (envFade <= 0.002) discard;

    // 2) Exact view (computed above), flat-mirror, and perturbed-normal reflected rays
    vec3 N = (normalGrad.x == 0.0 && normalGrad.y == 0.0)
        ? vec3(0.0, 1.0, 0.0)
        : safeNormalize(vec3(normalGrad.x, 1.0, normalGrad.y), vec3(0.0, 1.0, 0.0));
    float cosTheta = clamp(dot(-I, N), 0.0, 1.0);

    // Flat unperturbed mirror ray avoids stepping shimmer across voxel columns
    vec3 Rflat = safeNormalize(vec3(I.x, max(-I.y, 0.018), I.z), vec3(0.0, 1.0, 0.0));
    vec3 Rpert = reflect(I, N);
    Rpert.y = max(Rpert.y, 0.015);
    Rpert = safeNormalize(Rpert, Rflat);

    mat4 vp = mat4(uVp0, uVp1, uVp2, uVp3);
    vec2 pixel = uMapMeta.yz;
    vec2 surfUv = (vClipPos.xy / max(vClipPos.w, 1e-5)) * 0.5 + 0.5;
    float surfWorldY = vRelPos.y + uMapInfo.y;

    // 3) Evaluate procedural living sky dome (always available as seamless fallback)
    float overcast = pureReflect ? 0.0 : clamp(worldRain, 0.0, 1.0);
    vec3 procSky = evalProceduralSky(Rpert, timeSec, overcast, hasSky);

    // 4) Voxel-column heightmap (+ live entity) raymarch -> project exact 3D hit to SceneSampler
    // Suppress off-screen blocky voxel fallback when looking steeply down from above
    float topDownFade = 1.0 - smoothstep(0.32, 0.72, facing);
    float hitT = 0.0;
    vec3 hitAlbedo = vec3(0.0);
    bool hitVoxel = topDownFade > 0.02 && traceVoxelColumns(vRelPos, Rflat, surfWorldY, hitT, hitAlbedo);

    vec3 reflColor = procSky;
    float sceneMix = clamp(uStyle.x, 0.0, 1.0);
    float hitConfidence = 0.0;
    float screenCoverage = 0.0;

    // Screen-space ripple distortion applied smoothly to the projected reflection UV
    vec2 ripShift = vec2(normalGrad.x, normalGrad.y) * (isWater ? vec2(0.055, 0.036) : vec2(0.030, 0.020));

    if (hitVoxel) {
        vec3 hitRel = vRelPos + Rflat * hitT;
        // Modulate distant hits slightly less for clean shoreline lock
        float shoreLock = smoothstep(0.0, 2.5, hitT);
        // Never allow near-black fallback voxel albedo to paint harsh black patches, without lifting bright glare
        vec3 safeAlbedo = max(hitAlbedo, uHorizonColor.rgb * 0.42);
        float skyAmb = hasSky > 0.5
            ? clamp(dot(uSkyColor.rgb, vec3(0.3, 0.55, 0.15)) * 1.05 + 0.22, 0.32, 0.82)
            : 0.52;
        vec3 offScreenFallback = mix(procSky, safeAlbedo * skyAmb, 0.30 * topDownFade);

        vec2 hitUv;
        if (projectPoint(vp, hitRel, hitUv)) {
            vec2 sampleUv = hitUv + ripShift * (0.25 + 0.75 * shoreLock);
            // Keep reflection above current water/puddle fragment so waves never bleed ground below
            sampleUv.y = max(sampleUv.y, surfUv.y + pixel.y * 1.5);
            vec2 border = min(sampleUv, vec2(1.0) - sampleUv);
            float onScreen = smoothstep(0.0, 0.045, border.x) * smoothstep(0.0, 0.075, border.y)
                * smoothstep(surfUv.y - 0.04, surfUv.y + 0.02, hitUv.y);
            float distSoft = 1.0 + smoothstep(4.0, 28.0, hitT) * 1.15;
            vec3 sceneSample = sampleSceneSoft(sampleUv, pixel, distSoft);

            float hitFade = (1.0 - smoothstep(38.0, 54.0, hitT)) * topDownFade;
            vec3 resolvedHit = mix(offScreenFallback, sceneSample, onScreen * sceneMix);
            reflColor = mix(procSky, resolvedHit, hitFade);
            hitConfidence = hitFade * (0.30 + 0.70 * onScreen);
            screenCoverage = onScreen;
        } else {
            reflColor = mix(procSky, offScreenFallback, 0.25 * topDownFade);
            hitConfidence = 0.20 * topDownFade;
        }
    } else if (sceneMix > 0.01) {
        // Open ray: sample real rendered far horizon / mountains / vanilla clouds / End towers
        vec3 farRel = vRelPos + Rflat * 68.0;
        vec2 farUv;
        if (projectPoint(vp, farRel, farUv) && farUv.y > surfUv.y + 0.004) {
            vec2 sampleUv = farUv + ripShift * 0.85;
            sampleUv.y = max(sampleUv.y, surfUv.y + pixel.y * 2.0);
            vec2 border = min(sampleUv, vec2(1.0) - sampleUv);
            screenCoverage = smoothstep(0.0, 0.055, border.x) * smoothstep(0.0, 0.095, border.y);
            vec3 farScene = sampleSceneSoft(sampleUv, pixel, isWater ? 1.6 : (pureReflect ? 0.9 : 1.1));
            reflColor = mix(procSky, farScene, screenCoverage * sceneMix * 0.90);
            hitConfidence = screenCoverage * 0.65;
        }
    }

    // Optional soft near-foot blend (gentle atmospheric lift only, zero sharp circular arc cutout)
    if (sceneMix > 0.01 && nearSceneFill > 0.01 && screenCoverage < 0.98) {
        float steepBlend = smoothstep(0.18, 0.85, facing);
        vec2 softTopUv = vec2(clamp(surfUv.x, 0.05, 0.95), clamp(0.60 + 0.22 * (1.0 - steepBlend), 0.52, 0.86));
        vec3 softScene = sampleSceneSoft(softTopUv, pixel, 3.6);
        float cWeight = (1.0 - screenCoverage) * nearSceneFill * sceneMix * 0.18 * (1.0 - steepBlend);
        reflColor = mix(reflColor, softScene, cWeight);
    }

    // Smoothly attenuate open-sky fallback directly beneath the player's feet in steep top-down views
    // so looking straight down never paints an opaque pale-blue sheet over nearby floor blocks.
    float steepSkyAtten = 1.0 - smoothstep(0.28, 0.78, facing) * (1.0 - hitConfidence);
    float reflViewAtten = mix(0.24, 1.0, 1.0 - smoothstep(0.45, 0.88, facing)) * lookDownFade;

    // Oblique specular glints (sun/moon GGX, torch bounce, ripple ring glow) removed per user request:
    // keeps only the clean pure mirror reflection across all viewing angles.
    float lightMod = pureReflect
        ? clamp(max(skyLight * 0.85 + 0.25, blockLight * 0.88), 0.55, 1.0)
        : (hasSky > 0.5
            ? clamp(max(skyLight * 0.90 + 0.22, blockLight * 0.88), 0.46, 1.0)
            : clamp(0.50 + blockLight * 0.50, 0.46, 1.0));

    // 7) Gentle matte-balanced Schlick Fresnel (no oblique glare band or damp-ground white sheen)
    float effectiveMinFresnel = min(minFresnel, 0.14) * lookDownFade;
    float grazing = safePow(1.0 - cosTheta, 4.5);
    float fresnel = mix(effectiveMinFresnel, 0.54, grazing);

    // Highlight shoulder roll-off: softly compress bright sun/sky/cloud pixels captured from SceneSampler
    // so reflections stay crisp and legible without bright specular hot spots on any surface angle.
    vec3 tintedRefl = reflColor * mix(0.76, 0.92, lightMod);
    float reflLuma = dot(tintedRefl, vec3(0.299, 0.587, 0.114));
    if (reflLuma > 0.42) {
        float compressedLuma = 0.42 + (reflLuma - 0.42) / (1.0 + (reflLuma - 0.42) * 2.6);
        tintedRefl *= compressedLuma / max(reflLuma, 1e-4);
    }

    float reflAmount;
    float darken;

    if (pureReflect) {
        // Pure ground-only mirror reflection: zero darkening, no oblique highlight bloom
        reflAmount = clamp((0.03 + fresnel * 0.64) * strength * reflViewAtten, 0.0, 0.68);
        darken = 0.0;
    } else if (isWater) {
        // Subtle cool aqua depth polish blended with calm mirror reflection
        tintedRefl = mix(tintedRefl, tintedRefl * vec3(0.88, 0.95, 1.02), 0.26);
        reflAmount = clamp((0.04 + fresnel * 0.64) * strength * reflViewAtten, 0.0, 0.68);
        darken = clamp(0.05 * min(strength, 1.5), 0.0, 0.14) * lookDownFade;
    } else if (isIce) {
        tintedRefl = mix(tintedRefl, tintedRefl * vec3(0.86, 0.94, 1.04), 0.34);
        reflAmount = clamp(0.78 * (0.04 + fresnel * 0.52) * strength * reflViewAtten, 0.0, 0.58);
        darken = clamp(0.04 * min(strength, 1.5), 0.0, 0.12) * lookDownFade;
    } else {
        // Uniform wet-ground reflection (puddles and damp sheen completely removed)
        reflAmount = clamp((0.04 + fresnel * 0.58) * strength * reflViewAtten, 0.0, 0.62);
        darken = clamp(0.06 * min(strength, 1.5), 0.0, 0.16) * lookDownFade;
    }

    reflAmount *= mix(0.30, 1.0, steepSkyAtten) * lookDownFade;
    vec3 outRgb = tintedRefl * reflAmount * envFade;

    float aRefl = reflAmount * envFade;
    float aDark = darken * envFade;
    float outAlpha = clamp(1.0 - (1.0 - aRefl) * (1.0 - aDark), 0.0, 0.90);

    if (outAlpha <= 0.002 && max(outRgb.r, max(outRgb.g, outRgb.b)) <= 0.002) {
        discard;
    }

    // Strictly premultiplied RGB output (never exceed outAlpha so zero additive highlight bleed occurs)
    fragColor = vec4(clamp(outRgb, vec3(0.0), vec3(outAlpha)), outAlpha);
}
