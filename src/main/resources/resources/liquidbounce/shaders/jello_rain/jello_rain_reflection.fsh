#version 330
#extension GL_ARB_separate_shader_objects : require

// Faithful port of xiaozhuhou233/Jello-Next rain_reflection.fsh + rain_trace.glsl
// adapted to MC 26.3's Reversed-Z / Standard-Z / Vulkan / GL4ES depth conventions.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D DepthSampler;
uniform sampler2D SceneSampler;
uniform sampler2D ExposureSampler;

layout(std140) uniform JelloRainData {
    vec4 uPixelAndProj;  // xy = 1/fullSize, z = proj[2][2], w = proj[3][2]
    vec4 uFrustum;       // x = proj[0][0], y = proj[1][1], z = proj[2][0], w = proj[2][1]
    vec4 uClip;          // x = clipZScale, y = clipZBias, z = reversedZ, w = maxRange
    vec4 uExposure;      // xyz = camera offset inside 112x112 grid, w = 112.0
    vec4 uWorldX;        // xyz = world +X expressed in view space, w = rainLevel (0..1)
    vec4 uWorldY;        // xyz = world +Y expressed in view space, w = timeSeconds
    vec4 uWorldZ;        // xyz = world +Z expressed in view space, w = puddleScale
    vec4 uSkyAndNoise;   // xyz = sky color, w = reflectionStrength
    vec4 uOrigin;        // xy = mod(cameraXZ, 1024.0), z = rippleStrength, w = alwaysWet (0/1)
};

bool isSkyDepth(float d) {
    return (uClip.z > 0.5) ? (d <= 0.00001) : (d >= 0.99999);
}

// Positive forward eye depth (matches MC 26.3 projection across Rev-Z & Std-Z)
float eyeDepth(float d) {
    if (isSkyDepth(d)) return 100000.0;
    float zNdc = d * uClip.x + uClip.y;
    float denom = zNdc + uPixelAndProj.z;
    if (abs(denom) < 1e-6) return 100000.0;
    float dist = uPixelAndProj.w / denom;
    return dist > 0.0 ? dist : 100000.0;
}

vec3 viewPoint(vec2 coord, float depth) {
    vec2 xy = (coord * 2.0 - 1.0 + uFrustum.zw) * depth / uFrustum.xy;
    return vec3(xy, -depth);
}

vec2 project(vec3 pos) {
    return (pos.xy * uFrustum.xy / max(0.0001, -pos.z) - uFrustum.zw) * 0.5 + 0.5;
}

vec3 groundNormal(vec2 coord, vec3 center, float depth) {
    vec2 dx = vec2(uPixelAndProj.x, 0.0);
    vec2 dy = vec2(0.0, uPixelAndProj.y);
    // Compute groundNormal tangent/bitangent with non-zero safety and test with abs(dot)
    float left = eyeDepth(textureLod(DepthSampler, clamp(coord - dx, vec2(0.0), vec2(1.0)), 0.0).r);
    float right = eyeDepth(textureLod(DepthSampler, clamp(coord + dx, vec2(0.0), vec2(1.0)), 0.0).r);
    float down = eyeDepth(textureLod(DepthSampler, clamp(coord - dy, vec2(0.0), vec2(1.0)), 0.0).r);
    float up = eyeDepth(textureLod(DepthSampler, clamp(coord + dy, vec2(0.0), vec2(1.0)), 0.0).r);
    vec3 tangent = abs(right - depth) < abs(left - depth)
        ? viewPoint(coord + dx, right) - center : center - viewPoint(coord - dx, left);
    vec3 bitangent = abs(up - depth) < abs(down - depth)
        ? viewPoint(coord + dy, up) - center : center - viewPoint(coord - dy, down);
    vec3 n = cross(tangent, bitangent);
    float nlen = length(n);
    return nlen > 1e-6 ? (n / nlen) : vec3(0.0, 1.0, 0.0);
}

// Exposure map: R = normalized height fraction, G = kind flag (1.0 ground, 0.5 water, 0.0 dry/covered)
float exposedAt(vec2 center, float y) {
    vec2 uvE = center / uExposure.w;
    if (any(lessThan(uvE, vec2(0.0))) || any(greaterThanEqual(uvE, vec2(1.0)))) return 0.0;
    vec4 expData = textureLod(ExposureSampler, uvE, 0.0);
    float storedY = expData.r * 384.0 - 64.0;
    float height = y - storedY;
    float kind = step(0.25, expData.g);
    float heightMask = smoothstep(-0.35, 0.15, height) * (1.0 - smoothstep(0.85, 1.45, height));
    return kind * heightMask;
}

float exposureFade(vec3 column, vec2 center) {
    vec2 offset = column.xz - center;
    float feather = 1.0;
    for (int z = -1; z <= 1; z++) {
        for (int x = -1; x <= 1; x++) {
            if (x == 0 && z == 0) continue;
            vec2 neighbor = vec2(float(x), float(z));
            float distToCell = length(max(abs(offset - neighbor) - 0.5, 0.0));
            if (distToCell < 0.85) {
                float ne = exposedAt(center + neighbor, column.y);
                feather = min(feather, mix(smoothstep(0.02, 0.85, distToCell), 1.0, ne));
            }
        }
    }
    return feather;
}

float hash(vec2 cell) {
    vec3 p = fract(vec3(cell.xyx) * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

float noise(vec2 p, float period) {
    vec2 cell = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash(mod(cell, period));
    float b = hash(mod(cell + vec2(1.0, 0.0), period));
    float c = hash(mod(cell + vec2(0.0, 1.0), period));
    float d = hash(mod(cell + 1.0, period));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

vec2 ripple(vec2 worldXZ) {
    vec2 cells = worldXZ * 1.5;
    vec2 cell = mod(floor(cells), 1536.0);
    float seed = hash(cell);
    vec2 delta = fract(cells) - (0.30 + 0.40 * vec2(seed, hash(cell.yx + 29.0)));
    float dist = length(delta);
    float phase = fract(uWorldY.w * 1.35 + seed);
    float front = dist - 0.47 * phase;
    float wave = cos(front * 74.0) * exp(-abs(front) * 35.0)
        * sin(phase * 3.14159265) * (1.0 - smoothstep(0.24, 0.44, dist));
    return delta / max(dist, 0.001) * wave * 0.018 * uOrigin.z;
}

vec3 traceReflection(vec3 start, vec3 direction, vec3 worldUp) {
    float prevT = 0.0;
    bool wasInFront = false;
    vec2 px = uPixelAndProj.xy;
    for (int i = 0; i < 26; i++) {
        float s = float(i) / 25.0;
        float t = 0.12 + 34.0 * s * (0.18 + 0.82 * s);
        vec3 samplePoint = start + direction * t;
        if (samplePoint.z > -0.07) break;
        vec2 coord = project(samplePoint);
        if (any(lessThan(coord, px)) || any(greaterThan(coord, 1.0 - px))) break;
        float rawDepth = textureLod(DepthSampler, coord, 0.0).r;
        float dEye = eyeDepth(rawDepth);
        bool inFront = isSkyDepth(rawDepth) || (-samplePoint.z < dEye);
        if (!inFront && wasInFront) {
            float lo = prevT;
            float hi = t;
            for (int j = 0; j < 5; j++) {
                float mid = (lo + hi) * 0.5;
                vec3 p = start + direction * mid;
                vec2 puv = project(p);
                float pd = textureLod(DepthSampler, clamp(puv, vec2(0.0), vec2(1.0)), 0.0).r;
                if (isSkyDepth(pd) || -p.z < eyeDepth(pd)) lo = mid;
                else hi = mid;
            }
            vec3 hit = start + direction * hi;
            vec2 hitUV = project(hit);
            float hitRaw = textureLod(DepthSampler, hitUV, 0.0).r;
            float hitDepth = eyeDepth(hitRaw);
            float overlap = -hit.z - hitDepth;
            float rise = dot(viewPoint(hitUV, hitDepth) - start, worldUp);
            float thickness = clamp(hitDepth * 0.012, 0.20, 0.65);
            if (overlap < thickness && rise > 0.02) {
                vec2 edge = min(hitUV, 1.0 - hitUV);
                float conf = smoothstep(0.0, 0.14, min(edge.x, edge.y))
                    * (1.0 - smoothstep(thickness * 0.45, thickness, overlap))
                    * smoothstep(0.02, 0.30, rise)
                    * (1.0 - smoothstep(24.0, 34.0, hi));
                return vec3(hitUV, conf);
            }
        }
        prevT = t;
        wasInFront = inFront;
    }
    return vec3(0.0);
}

void main() {
    fragColor = vec4(0.0);
    vec2 px = uPixelAndProj.xy;
    vec2 coord = (floor(texCoord / px + 0.001) + 0.5) * px;
    float rawDepth = textureLod(DepthSampler, coord, 0.0).r;
    if (isSkyDepth(rawDepth)) return;

    float depth = eyeDepth(rawDepth);
    vec3 position = viewPoint(coord, depth);
    float range = length(position);
    float maxRange = uClip.w;
    if (range > maxRange) return;

    vec3 worldOffset = vec3(dot(uWorldX.xyz, position), dot(uWorldY.xyz, position), dot(uWorldZ.xyz, position));
    vec3 column = worldOffset + uExposure.xyz;
    vec2 center = floor(column.xz) + 0.5;
    float exposure = exposedAt(center, column.y);
    if (uOrigin.w > 0.5) {
        exposure = max(exposure, 0.85);
    }
    if (exposure <= 0.0) return;

    vec3 worldUp = normalize(uWorldY.xyz);
    // Use abs() so flipped screen Y / cross-product winding on GL4ES/Vulkan never zeros out flat ground!
    float upDot = abs(dot(worldUp, groundNormal(coord, position, depth)));
    float slope = smoothstep(0.84, 0.96, upDot);
    if (slope <= 0.0) return;

    float rainAmount = max(uWorldX.w, uOrigin.w * 1.0);
    float rangeFade = 1.0 - smoothstep(maxRange * 0.68, maxRange, range);
    float expFeather = (uOrigin.w > 0.5) ? 1.0 : exposureFade(column, center);
    float wetness = slope * exposure * expFeather * smoothstep(0.01, 0.85, rainAmount) * rangeFade;
    if (wetness <= 0.0) return;

    vec2 worldXZ = mod(uOrigin.xy + worldOffset.xz, 1024.0);
    float shape = noise(worldXZ * 0.22 * uWorldZ.w, 256.0) * 0.70 + noise(worldXZ * uWorldZ.w, 1024.0) * 0.30;
    float puddle = smoothstep(0.22, 0.60, shape + (rainAmount - 1.0) * 0.10 + uOrigin.w * 0.08);

    vec3 incident = normalize(position);
    float facing = clamp(abs(dot(-incident, worldUp)), 0.0, 1.0);
    float fresnel = 0.14 + 0.86 * pow(1.0 - facing, 3.5);
    float viewFade = 1.0 - smoothstep(0.78, 0.99, facing);
    float reflBoost = uSkyAndNoise.w;
    float skyAmount = (0.04 + puddle * (0.10 + fresnel * 0.32)) * mix(0.28, 1.0, viewFade) * reflBoost;
    float hitAmount = puddle * (0.48 + fresnel * 0.48) * reflBoost;
    vec3 sky = uSkyAndNoise.xyz * (0.95 * skyAmount);

    vec3 reflected = vec3(0.0);
    float hitWeight = 0.0;
    if (hitAmount > 0.0 && viewFade > 0.0) {
        vec2 wave = ripple(worldXZ);
        vec3 waterNormal = normalize(worldUp + uWorldX.xyz * wave.x + uWorldZ.xyz * wave.y);
        vec3 hit = traceReflection(position + worldUp * 0.06, reflect(incident, waterNormal), worldUp);
        hitWeight = hit.z * viewFade;
        if (hitWeight > 0.0) {
            vec2 softness = px * vec2(1.35, 0.85);
            reflected = textureLod(SceneSampler, hit.xy, 0.0).rgb * 0.66
                + (textureLod(SceneSampler, clamp(hit.xy - softness, vec2(0.0), vec2(1.0)), 0.0).rgb
                + textureLod(SceneSampler, clamp(hit.xy + softness, vec2(0.0), vec2(1.0)), 0.0).rgb) * 0.17;
        }
    }

    float amount = clamp(mix(skyAmount, hitAmount, hitWeight) * wetness, 0.0, 0.90);
    float darken = clamp(wetness * (0.06 + puddle * 0.16), 0.0, 0.36);
    vec3 color = mix(sky, reflected * hitAmount, hitWeight) * wetness;
    fragColor = vec4(color, 1.0 - (1.0 - amount) * (1.0 - darken));
}
