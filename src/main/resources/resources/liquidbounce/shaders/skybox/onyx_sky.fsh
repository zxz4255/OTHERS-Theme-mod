#version 330
#extension GL_ARB_separate_shader_objects : require

// Procedural Clouds-only Skybox fragment shader (`onyx_sky.fsh`).

layout(location = 0) in vec3 skyDir;
layout(location = 0) out vec4 fragColor;

layout(std140) uniform SkyboxData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uColorModulator; // rgb = base color, a = elapsed seconds
    vec4 uParams;         // x = octaves, y = reserved (0=Clouds), z = animationSpeed, w = reserved
    vec4 uKnobs;          // x = scale, y = intensity, z = reserved, w = reserved
    vec4 uFogColor;       // rgba = horizon fog blend
};

const int MAX_OCTAVES = 6;

vec4 hash4(vec4 px, vec4 py, vec4 pz) {
    px = fract(px * 0.3183099 + 0.1);
    py = fract(py * 0.3183099 + 0.1);
    pz = fract(pz * 0.3183099 + 0.1);
    px *= 17.0;
    py *= 17.0;
    pz *= 17.0;
    return fract(px * py * pz * (px + py + pz));
}

float noise(vec3 x) {
    vec3 i = floor(x);
    vec3 f = fract(x);
    f = f * f * (3.0 - 2.0 * f);

    vec4 cornerX = i.x + vec4(0.0, 1.0, 0.0, 1.0);
    vec4 cornerY = i.y + vec4(0.0, 0.0, 1.0, 1.0);

    vec4 plane = mix(hash4(cornerX, cornerY, vec4(i.z)),
                     hash4(cornerX, cornerY, vec4(i.z + 1.0)), f.z);
    vec2 row = mix(plane.xz, plane.yw, f.x);
    return mix(row.x, row.y, f.y);
}

float fbm(vec3 p, int octaves) {
    float value = 0.0;
    float amplitude = 0.5;
    float weightSum = 0.0;

    for (int i = 0; i < MAX_OCTAVES; i++) {
        if (i >= octaves) break;
        value += amplitude * noise(p);
        weightSum += amplitude;
        p = p * 2.0 + vec3(37.1, 17.7, 29.3);
        amplitude *= 0.5;
    }

    return weightSum > 0.0 ? value / weightSum : 0.0;
}

vec3 cloudsSky(vec3 dir, float t, int octaves, vec3 base) {
    float rotation = t * 0.012;
    float cr = cos(rotation);
    float sr = sin(rotation);
    dir.xz = mat2(cr, -sr, sr, cr) * dir.xz;

    vec3 q = dir * 2.4;
    float f1 = fbm(q + vec3(t * 0.06, t * 0.02, 0.0), octaves);
    float f2 = fbm(q + f1 * 0.8 + vec3(1.7, 9.2, 3.3) + t * 0.05, octaves);

    vec3 deep = base * 0.22;
    vec3 mid = base * 0.55;
    vec3 accent = base * 0.95;
    vec3 glow = mix(base, vec3(1.0), 0.6);

    vec3 color = mix(deep, mid, clamp(f1 * 1.25, 0.0, 1.0));
    float f2c = max(f2, 0.0);
    color = mix(color, accent, clamp(f2c * sqrt(f2c) * 1.4, 0.0, 0.85));

    float hBase = clamp(f1 * f2 * 2.6, 0.0, 1.0);
    float highlight = hBase > 0.001 ? pow(hBase, 2.2) : 0.0;
    color = mix(color, glow, clamp(highlight, 0.0, 0.6));

    float elevation = clamp(dir.y * 0.5 + 0.5, 0.0, 1.0);
    color *= 0.78 + 0.22 * elevation;

    if (uFogColor.a > 0.001 && dir.y < 0.18) {
        float horizon = 1.0 - smoothstep(0.0, 0.18, dir.y);
        return mix(color, uFogColor.rgb, horizon * uFogColor.a);
    }
    return color;
}

void main() {
    vec3 dir = normalize(skyDir);
    vec3 base = uColorModulator.rgb;
    float elapsed = uColorModulator.a;
    int octaves = clamp(int(uParams.x + 0.5), 1, MAX_OCTAVES);
    float speed = max(0.01, uParams.z);

    vec3 color = cloudsSky(dir, elapsed * speed, octaves, base);
    fragColor = vec4(color, 1.0);
}
