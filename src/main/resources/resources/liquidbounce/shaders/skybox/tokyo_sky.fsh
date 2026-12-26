#version 330
#extension GL_ARB_separate_shader_objects : require

// Tokyo Shinjuku 360° Equirectangular Skybox fragment shader (`tokyo_sky.fsh`).
// Faithfully recreates the dusk aerial Shinjuku + Mt. Fuji + Sunset + Purple Storm Clouds
// + Tokyo Skytree + Tokyo Tower + Starry Zenith skybox from `东京.zip`.
//
// PojavLauncher / GL4ES / Vulkan safe:
// - Explicit layout(location) inputs/outputs matching `onyx_sky.vsh`
// - No textureLod, no inversqrt, no GLSL array constructors, no desktop-only extensions
// - Safe clamped pow(max(x, 0.0), k)
// - Sampler uses REPEAT(U) / CLAMP_TO_EDGE(V), LINEAR, useMipmaps = false

layout(location = 0) in vec3 skyDir;
layout(location = 0) out vec4 fragColor;

layout(std140) uniform SkyboxData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uColorModulator; // rgb = optional tint color, a = elapsed seconds
    vec4 uParams;         // x = octaves (1..6), y = presetId (1=Tokyo), z = animationSpeed, w = yawOffsetRad
    vec4 uKnobs;          // x = brightness, y = atmosphereStrength, z = saturation, w = fogHaze
    vec4 uFogColor;       // rgb = tint/horizon haze color, a = tintStrength
};

uniform sampler2D TokyoSkyTex;

const float INV_TWO_PI = 0.15915494309189535;
const float INV_PI     = 0.31830988618379070;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float valueNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);

    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float cloudVeilFbm(vec2 uv, float t, int octaves) {
    float v = 0.0;
    float amp = 0.55;
    vec2 p = uv * vec2(6.5, 3.2) + vec2(t * 0.018, 0.0);
    for (int i = 0; i < 3; i++) {
        if (i >= octaves) break;
        v += amp * valueNoise(p);
        p = p * 2.07 + vec2(17.3 + t * 0.009, 9.1);
        amp *= 0.48;
    }
    return clamp(v, 0.0, 1.0);
}

void main() {
    float lenSq = dot(skyDir, skyDir);
    vec3 dir = lenSq > 1e-8 ? skyDir / sqrt(lenSq) : vec3(0.0, 0.0, 1.0);

    // Apply user compass yaw rotation around world Y axis
    float yaw = uParams.w;
    float cy = cos(yaw);
    float sy = sin(yaw);
    vec3 d = vec3(dir.x * cy + dir.z * sy, dir.y, -dir.x * sy + dir.z * cy);

    // Seamless spherical equirectangular coordinates (v=0 zenith, v=1 nadir)
    float u = fract(atan(d.x, d.z) * INV_TWO_PI + 0.5);
    float v = clamp(0.5 - asin(clamp(d.y, -1.0, 1.0)) * INV_PI, 0.0005, 0.9995);

    vec3 color = texture(TokyoSkyTex, vec2(u, v)).rgb;

    float t = uColorModulator.a * max(0.05, uParams.z);
    float brightness = max(0.1, uKnobs.x);
    float atmo = clamp(uKnobs.y, 0.0, 1.0);
    float saturation = clamp(uKnobs.z, 0.0, 2.0);
    float fogHaze = clamp(uKnobs.w, 0.0, 0.75);
    float tintStrength = clamp(uFogColor.a, 0.0, 0.85);
    int qualityOctaves = clamp(int(uParams.x + 0.5), 1, 6);

    // Precompute sun azimuth delta once (reused across cloud veil, corona, and horizon haze)
    float sunDeltaU = fract(u - 0.776 + 0.5) - 0.5;
    float sunDist = abs(sunDeltaU);
    const vec3 LUMA_REC601 = vec3(0.299, 0.587, 0.114);

    if (atmo > 0.001) {
        // 1. Subtle drifting purple/lavender storm-cloud veil overhead (never obscures city or Mt. Fuji)
        if (d.y > 0.05 && d.y < 0.76) {
            float cloudBand = smoothstep(0.05, 0.22, d.y) * (1.0 - smoothstep(0.45, 0.76, d.y));
            if (cloudBand > 0.002) {
                int veilOctaves = qualityOctaves >= 5 ? 3 : (qualityOctaves >= 4 ? 2 : 1);
                float veil = cloudVeilFbm(vec2(u, v), t, veilOctaves);
                float wisps = smoothstep(0.46, 0.84, veil) * cloudBand * atmo * 0.16;
                if (wisps > 0.0005) {
                    float sunSide = 1.0 - smoothstep(0.0, 0.22, sunDist);
                    vec3 veilCol = mix(vec3(0.56, 0.42, 0.74), vec3(0.98, 0.56, 0.48), sunSide * 0.65);
                    color += veilCol * wisps;
                }
            }
        }

        // 2. Delicate star twinkle in the upper deep-indigo zenith
        if (d.y > 0.30) {
            float zenithMask = smoothstep(0.30, 0.58, d.y);
            if (zenithMask > 0.002) {
                float luma = dot(color, LUMA_REC601);
                float starCandidate = smoothstep(0.16, 0.52, luma) * zenithMask;
                if (starCandidate > 0.002) {
                    float cell = hash21(floor(vec2(u * 320.0, v * 160.0)));
                    float twinkle = 0.70 + 0.30 * sin(t * (2.2 + cell * 3.8) + cell * 6.2831853);
                    color *= 1.0 + starCandidate * (twinkle - 0.82) * atmo * 0.55;
                }
            }
        }

        // 3. Soft golden-coral sunset corona breathing around the sun (measured u ~ 0.776, d.y ~ 0.154)
        vec2 sunDiff = vec2(sunDeltaU * 2.0, (d.y - 0.154) * 1.65);
        float sunR2 = dot(sunDiff, sunDiff);
        if (sunR2 < 0.36) {
            float sunGlow = exp(-sunR2 * 26.0);
            float sunPulse = 0.88 + 0.12 * sin(t * 0.65);
            color += vec3(1.00, 0.62, 0.36) * sunGlow * sunPulse * atmo * 0.14;
        }

        // 4. Subtle Shinjuku skyline & expressway window light shimmer below horizon
        if (d.y < -0.04) {
            float cityMask = smoothstep(-0.04, -0.22, d.y);
            if (cityMask > 0.002) {
                float cityLuma = dot(color, LUMA_REC601);
                float litMask = smoothstep(0.42, 0.82, cityLuma) * cityMask;
                if (litMask > 0.002) {
                    float cellC = hash21(floor(vec2(u * 180.0, v * 90.0)));
                    float shimmer = 0.5 + 0.5 * sin(t * (1.6 + cellC * 2.8) + cellC * 6.2831853);
                    color += color * litMask * (shimmer - 0.5) * atmo * 0.22;
                }
            }
        }
    }

    // Optional user tint grading (0 by default so Tokyo skybox stays 100% faithful)
    if (tintStrength > 0.001) {
        vec3 tinted = color * mix(vec3(1.0), uColorModulator.rgb * 1.35, 0.65);
        color = mix(color, tinted, tintStrength);
    }

    // Saturation & exposure (skip mix when saturation == 1.0)
    if (abs(saturation - 1.0) > 0.001) {
        float lum = dot(color, vec3(0.2126, 0.7152, 0.0722));
        color = mix(vec3(lum), color, saturation);
    }
    color *= brightness;

    // Gentle violet-lavender twilight horizon mist polish (keeps landmarks razor-crisp)
    if (fogHaze > 0.001 && abs(d.y) < 0.55) {
        float hBand = exp(-abs(d.y) * 14.0);
        vec3 hazeCol = mix(vec3(0.48, 0.42, 0.62), vec3(0.95, 0.58, 0.50), (1.0 - smoothstep(0.0, 0.20, sunDist)) * 0.65);
        color = mix(color, hazeCol, hBand * fogHaze);
    }

    // Soft highlight roll-off to preserve golden sunset disc & cyan Skytree without clipping
    color = color / (1.0 + max(color - vec3(0.88), vec3(0.0)) * 0.35);
    fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
