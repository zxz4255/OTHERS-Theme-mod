#version 330
#extension GL_ARB_separate_shader_objects : require

// Modern OpenGL / RenderPearl Ground Screen-Space Reflection (SSR) Ray Tracer
// - Exact inverse-projection view-space reconstruction (reversed-Z & standard-Z agnostic)
// - 4-tap minimum-depth finite-difference plane normal (zero wall/player bleed)
// - Interleaved-gradient jittered adaptive ray march + 6-step binary intersection refinement
// - Sky-exposure heightmap gating + AlwaysWet immediate mirror puddles
// - Procedural raindrop ripples, capillary wind waves, and player footfall expanding splash rings
// - Zenith/horizon sky dome reflection fallback for rays exiting screen bounds

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D DepthSampler;
uniform sampler2D SceneSampler;
uniform sampler2D ExposureSampler;

layout(std140) uniform RainReflectionTraceData {
    vec4 uProj0;
    vec4 uProj1;
    vec4 uProj2;
    vec4 uProj3;
    vec4 uInvProj0;
    vec4 uInvProj1;
    vec4 uInvProj2;
    vec4 uInvProj3;
    vec4 uViewRot0;
    vec4 uViewRot1;
    vec4 uViewRot2;
    vec4 uViewRot3;
    vec4 uInvViewRot0;
    vec4 uInvViewRot1;
    vec4 uInvViewRot2;
    vec4 uInvViewRot3;
    vec4 uCameraPos;       // xyz = world camera pos, w = exposure height base
    vec4 uTimeAndMode;     // x = timeSec, y = wetness [0..1], z = intensity, w = cinematicFlag (1=CinematicSSR)
    vec4 uResolution;      // xy = fullRes (w, h), zw = invFullRes (1/w, 1/h)
    vec4 uSkyColor;        // rgb = sky zenith/clear tint, a = alwaysWetFlag (1=AlwaysWet)
    vec4 uFogColor;        // rgb = fog horizon tint, a = rainStrength [0..1]
    vec4 uExposureBounds;  // xy = world origin (minX, minZ), z = invSize (1/128), w = exposureValid (0/1)
    vec4 uDepthConfig;     // x = reversedZ (1/0), y = maxRayDist, z = stepCount, w = binSteps
    vec4 uRipples[8];      // xyz = world drop/footfall pos, w = startAgeSec (<0 = inactive)
};

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float valueNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash12(i);
    float b = hash12(i + vec2(1.0, 0.0));
    float c = hash12(i + vec2(0.0, 1.0));
    float d = hash12(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm2(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    for (int i = 0; i < 4; i++) {
        v += a * valueNoise(p);
        p = rot * p * 2.03 + vec2(19.7, 37.1);
        a *= 0.5;
    }
    return v;
}

float interleavedGradientNoise(vec2 fragPx, float frameJitter) {
    return fract(52.9829189 * fract(dot(fragPx + frameJitter * 5.588238, vec2(0.06711056, 0.00583715))));
}

bool isSkyDepth(float d) {
    return (uDepthConfig.x > 0.5) ? (d <= 1.0e-5) : (d >= 0.99999);
}

vec3 reconstructViewPos(vec2 uv, float depth) {
    mat4 invProj = mat4(uInvProj0, uInvProj1, uInvProj2, uInvProj3);
    vec4 ndc = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    // For reversed-Z Vulkan/MC26.3 [0..1] depth range, use raw clip z when invProj expects [0..1]:
    if (uDepthConfig.x > 0.5) {
        ndc.z = depth;
    }
    vec4 vp = invProj * ndc;
    return vp.xyz / max(abs(vp.w), 1.0e-6) * sign(vp.w);
}

vec2 projectToScreen(vec3 viewPos, out float clipDepth) {
    mat4 proj = mat4(uProj0, uProj1, uProj2, uProj3);
    vec4 clip = proj * vec4(viewPos, 1.0);
    if (clip.w <= 1.0e-5) {
        clipDepth = -1.0;
        return vec2(-1.0);
    }
    vec3 ndc = clip.xyz / clip.w;
    clipDepth = (uDepthConfig.x > 0.5) ? ndc.z : (ndc.z * 0.5 + 0.5);
    return ndc.xy * 0.5 + 0.5;
}

// Reconstructs smooth view-space surface normal picking the closer depth neighbor on each axis
// so edges around players, fences, and pillars never bend into fake horizontal shelves.
vec3 reconstructViewNormal(vec2 uv, vec3 viewP, float rawDepth) {
    vec2 tx = uResolution.zw;
    float dL = texture(DepthSampler, uv - vec2(tx.x, 0.0)).r;
    float dR = texture(DepthSampler, uv + vec2(tx.x, 0.0)).r;
    float dD = texture(DepthSampler, uv - vec2(0.0, tx.y)).r;
    float dU = texture(DepthSampler, uv + vec2(0.0, tx.y)).r;

    vec3 pL = reconstructViewPos(uv - vec2(tx.x, 0.0), dL);
    vec3 pR = reconstructViewPos(uv + vec2(tx.x, 0.0), dR);
    vec3 pD = reconstructViewPos(uv - vec2(0.0, tx.y), dD);
    vec3 pU = reconstructViewPos(uv + vec2(0.0, tx.y), dU);

    vec3 dx = (abs(pR.z - viewP.z) < abs(viewP.z - pL.z)) ? (pR - viewP) : (viewP - pL);
    vec3 dy = (abs(pU.z - viewP.z) < abs(viewP.z - pD.z)) ? (pU - viewP) : (viewP - pD);
    vec3 n = cross(dx, dy);
    float lenSq = dot(n, n);
    if (lenSq <= 1.0e-12) return vec3(0.0, 1.0, 0.0);
    n *= inversesqrt(lenSq);
    if (dot(n, -viewP) < 0.0) n = -n;
    return n;
}

vec2 evalRipplePerturbation(vec2 worldXZ, float timeSec, float rainAmt, bool cinematic) {
    vec2 grad = vec2(0.0);

    // Gentle wind capillary micro-ripples on standing puddles
    vec2 wp1 = worldXZ * 1.45 + vec2(timeSec * 0.35, -timeSec * 0.22);
    vec2 wp2 = worldXZ * 2.75 + vec2(-timeSec * 0.28, timeSec * 0.41);
    float n1 = valueNoise(wp1);
    float n2 = valueNoise(wp2);
    grad += (vec2(n1 - 0.5, n2 - 0.5)) * (0.012 + 0.010 * rainAmt);

    // Animated raindrop concentric rings across world-locked cells
    if (rainAmt > 0.02 || cinematic) {
        float dropScale = cinematic ? 1.0 : 0.65;
        vec2 grid = worldXZ * 0.85;
        vec2 cell = floor(grid);
        vec2 local = fract(grid) - 0.5;
        for (int ox = -1; ox <= 1; ox++) {
            for (int oy = -1; oy <= 1; oy++) {
                vec2 c = cell + vec2(float(ox), float(oy));
                float seed = hash12(c);
                float period = 1.4 + seed * 1.6;
                float age = fract(timeSec / period + seed * 7.13) * period;
                if (age > 1.25) continue;
                vec2 center = vec2(hash12(c + 3.1), hash12(c + 9.7)) - 0.5;
                vec2 diff = (local - vec2(float(ox), float(oy))) - center * 0.72;
                float d = length(diff);
                float radius = age * 0.68;
                float ring = exp(-pow((d - radius) * 14.0, 2.0)) * sin((d - radius) * 34.0);
                float env = (1.0 - smoothstep(0.0, 1.25, age)) * dropScale * max(rainAmt, 0.28);
                if (d > 1.0e-4) {
                    grad += (diff / d) * ring * env * 0.048;
                }
            }
        }
    }

    // Dynamic player footfalls / splash ripples from CPU ring buffer
    if (cinematic) {
        for (int i = 0; i < 8; i++) {
            float age = uRipples[i].w;
            if (age < 0.0 || age > 2.2) continue;
            vec2 diff = worldXZ - uRipples[i].xz;
            float d = length(diff);
            if (d > 3.6 || d < 1.0e-4) continue;
            float radius = age * 1.55;
            float ring = exp(-pow((d - radius) * 6.5, 2.0)) * cos((d - radius) * 20.0);
            float env = (1.0 - age / 2.2) * exp(-d * 0.35);
            grad += (diff / d) * ring * env * 0.11;
        }
    }

    return clamp(grad, vec2(-0.18), vec2(0.18));
}

vec3 sampleSkyFallback(vec3 worldDir) {
    float up = clamp(worldDir.y, 0.0, 1.0);
    vec3 horizon = uFogColor.rgb;
    vec3 zenith = max(uSkyColor.rgb, horizon * 0.75);
    vec3 col = mix(horizon, zenith, pow(up, 0.55));
    // Soft sun/moon sheen toward upper hemisphere
    return col * (0.85 + 0.15 * up);
}

void main() {
    float depth = texture(DepthSampler, texCoord).r;
    if (isSkyDepth(depth)) {
        fragColor = vec4(0.0);
        return;
    }

    float timeSec = uTimeAndMode.x;
    float wetness = clamp(uTimeAndMode.y, 0.0, 1.0);
    float intensity = max(uTimeAndMode.z, 0.0);
    bool cinematic = (uTimeAndMode.w > 0.5);
    bool alwaysWet = (uSkyColor.a > 0.5);
    float rainStrength = clamp(uFogColor.a, 0.0, 1.0);

    if (wetness <= 0.01 && !alwaysWet) {
        fragColor = vec4(0.0);
        return;
    }

    vec3 viewPos = reconstructViewPos(texCoord, depth);
    float viewDist = length(viewPos);
    float maxDist = max(uDepthConfig.y, 24.0);
    if (viewDist > maxDist || viewDist < 0.15) {
        fragColor = vec4(0.0);
        return;
    }

    vec3 viewN = reconstructViewNormal(texCoord, viewPos, depth);
    mat3 invViewRot = mat3(uInvViewRot0.xyz, uInvViewRot1.xyz, uInvViewRot2.xyz);
    mat3 viewRot = mat3(uViewRot0.xyz, uViewRot1.xyz, uViewRot2.xyz);

    vec3 worldN = normalize(invViewRot * viewN);
    // Crisp flat-ground gating (accepts slabs, stairs tops, flat paths; rejects walls/ceilings)
    float upMask = smoothstep(0.68, 0.90, worldN.y);
    if (upMask <= 0.005) {
        fragColor = vec4(0.0);
        return;
    }

    vec3 worldPos = uCameraPos.xyz + invViewRot * viewPos;

    // Sky-exposure check (generous tolerance avoids losing reflections on slabs/carpets/bridges)
    float exposureMask = 1.0;
    if (uExposureBounds.w > 0.5) {
        vec2 expUv = (worldPos.xz - uExposureBounds.xy) * uExposureBounds.z;
        if (all(greaterThanEqual(expUv, vec2(0.0))) && all(lessThanEqual(expUv, vec2(1.0)))) {
            vec4 expTex = texture(ExposureSampler, expUv);
            if (expTex.a > 0.5) {
                float surfY = (uCameraPos.w - 48.0) + expTex.r * 96.0;
                float deltaY = surfY - worldPos.y;
                float openSky = expTex.g * (1.0 - smoothstep(1.8, 4.8, deltaY));
                exposureMask = alwaysWet ? mix(0.62, 1.0, openSky) : openSky;
            }
        }
    }
    if (exposureMask <= 0.01) {
        fragColor = vec4(0.0);
        return;
    }

    // World-locked puddle basin mask (larger, cleaner mirrors in AlwaysWet / high wetness)
    float basinNoise = fbm2(worldPos.xz * 0.14 + vec2(3.7, -8.2));
    float detailNoise = valueNoise(worldPos.xz * 0.62 - vec2(1.4, 5.9));
    float puddleField = basinNoise * 0.78 + detailNoise * 0.22;
    float puddleThresh = alwaysWet ? 0.24 : mix(0.66, 0.30, wetness);
    float puddleMask = smoothstep(puddleThresh, puddleThresh + 0.22, puddleField);
    float dampCoat = alwaysWet ? 0.38 : wetness * 0.26;
    float surfaceWet = clamp(max(puddleMask, dampCoat) * exposureMask * upMask, 0.0, 1.0);
    if (surfaceWet <= 0.01) {
        fragColor = vec4(0.0);
        return;
    }

    // Ripple distortion stronger in deep puddles & active rain
    vec2 rippleGrad = evalRipplePerturbation(worldPos.xz, timeSec, rainStrength, cinematic);
    float rippleScale = mix(0.45, 1.0, puddleMask) * (cinematic ? 1.0 : 0.72);
    vec3 perturbedWorldN = normalize(vec3(
        worldN.x + rippleGrad.x * rippleScale,
        worldN.y,
        worldN.z + rippleGrad.y * rippleScale
    ));
    vec3 reflN = normalize(viewRot * perturbedWorldN);

    vec3 viewDir = normalize(viewPos);
    vec3 reflDir = normalize(reflect(viewDir, reflN));
    vec3 worldReflDir = normalize(invViewRot * reflDir);

    // Physical Schlick Fresnel (F0 = 0.04 for water, vivid mirror sheen at grazing angles)
    float ndv = clamp(dot(reflN, -viewDir), 0.0, 1.0);
    float fresnel = 0.04 + 0.96 * pow(1.0 - ndv, 4.0);
    float distFade = 1.0 - smoothstep(maxDist * 0.55, maxDist, viewDist);
    float reflWeight = clamp(
        surfaceWet * mix(0.22, 0.92, fresnel) * distFade * intensity * (cinematic ? 1.05 : 0.82),
        0.0,
        0.88
    );

    if (reflWeight <= 0.008) {
        fragColor = vec4(0.0);
        return;
    }

    // Adaptive Linear + 6-Step Binary-Refinement SSR Ray March
    int maxSteps = int(clamp(uDepthConfig.z, 8.0, 32.0));
    int binSteps = int(clamp(uDepthConfig.w, 2.0, 8.0));
    float jitter = interleavedGradientNoise(gl_FragCoord.xy, fract(timeSec * 0.13));

    float marchLen = clamp(viewDist * 1.15 + 14.0, 12.0, maxDist * 0.95);
    float stepSize = marchLen / float(maxSteps);
    vec3 rayPos = viewPos + reflN * 0.06 + reflDir * (stepSize * (0.35 + jitter * 0.65));

    vec2 hitUv = vec2(-1.0);
    bool hit = false;
    vec3 prevPos = viewPos + reflN * 0.06;

    for (int i = 0; i < 32; i++) {
        if (i >= maxSteps) break;
        float clipD;
        vec2 suv = projectToScreen(rayPos, clipD);
        if (suv.x < 0.002 || suv.x > 0.998 || suv.y < 0.002 || suv.y > 0.998 || clipD <= 0.0 || clipD >= 1.0) {
            break;
        }

        float sceneRawD = texture(DepthSampler, suv).r;
        if (!isSkyDepth(sceneRawD)) {
            vec3 sceneP = reconstructViewPos(suv, sceneRawD);
            float rayZ = -rayPos.z;
            float sceneZ = -sceneP.z;
            float dz = rayZ - sceneZ;
            float thickness = 0.55 + stepSize * 1.45 + sceneZ * 0.035;
            if (dz > 0.02 && dz < thickness) {
                // Binary search refinement for crisp reflections of players, torches, and pillars
                vec3 lo = prevPos;
                vec3 hi = rayPos;
                for (int b = 0; b < 8; b++) {
                    if (b >= binSteps) break;
                    vec3 mid = (lo + hi) * 0.5;
                    float midClipD;
                    vec2 muv = projectToScreen(mid, midClipD);
                    if (muv.x < 0.0 || muv.x > 1.0 || muv.y < 0.0 || muv.y > 1.0) break;
                    float mRawD = texture(DepthSampler, muv).r;
                    vec3 mSceneP = reconstructViewPos(muv, mRawD);
                    if (-mid.z > -mSceneP.z) {
                        hi = mid;
                        hitUv = muv;
                    } else {
                        lo = mid;
                    }
                }
                if (hitUv.x < 0.0) hitUv = suv;
                hit = true;
                break;
            }
        }
        prevPos = rayPos;
        // Mild exponential step expansion covers near details & far towers seamlessly
        stepSize *= 1.06;
        rayPos += reflDir * stepSize;
    }

    vec3 skyCol = sampleSkyFallback(worldReflDir);
    vec3 reflColor = skyCol;
    if (hit) {
        vec3 sceneHit = texture(SceneSampler, hitUv).rgb;
        // Smooth screen-border fade so reflections never clip sharply against viewport sides
        vec2 edge = smoothstep(vec2(0.0), vec2(0.09), hitUv) * (vec2(1.0) - smoothstep(vec2(0.91), vec2(1.0), hitUv));
        float hitConfidence = clamp(edge.x * edge.y, 0.0, 1.0);
        // Reject self-floor bounce when hit pixel lies nearly identical to origin
        float uvSep = smoothstep(0.004, 0.022, length(hitUv - texCoord));
        reflColor = mix(skyCol, sceneHit, hitConfidence * uvSep);
    }

    // Clamp overly bright bloom spikes slightly for clean natural reflections
    reflColor = clamp(reflColor, vec3(0.0), vec3(2.0));

    // Output premultiplied reflection color + alpha for edge-preserving bilateral composite
    fragColor = vec4(reflColor * reflWeight, reflWeight);
}
