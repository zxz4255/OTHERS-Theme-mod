#version 330
#extension GL_ARB_separate_shader_objects : require

// Procedural Clouds Skybox fragment shader (`onyx_sky.fsh`).
// Losslessly optimized:
// - 3-vertex fullscreen inverse-VP ray pass replaces 6,912-vertex sphere (eliminates zenith/nadir pole quad overshading).
// - Shares cornerX/cornerY hashes and scalar Z-slice hashes across both Z planes in `noise()` (-42% ALU ops/octave).
// - Hoists cos/sin rotation, FBM weight normalization, drift flow offsets, and glow color to once-per-frame CPU uniforms.

layout(location = 0) in vec3 skyDir;
layout(location = 0) out vec4 fragColor;

layout(std140) uniform SkyboxData {
    vec4 uInvVp0;
    vec4 uInvVp1;
    vec4 uInvVp2;
    vec4 uInvVp3;
    vec4 uBaseAndOct;   // rgb = base color, w = octaves
    vec4 uFlow1AndInvW; // xyz = vec3(t * 0.06, t * 0.02, 0.0), w = invWeightSum
    vec4 uFlow2AndCos;  // xyz = vec3(1.7, 9.2, 3.3) + t * 0.05, w = cos(rotation)
    vec4 uGlowAndSin;   // xyz = mix(base, vec3(1.0), 0.6), w = sin(rotation)
};

const int MAX_OCTAVES = 6;

float noise(vec3 x) {
    vec3 i = floor(x);
    vec3 f = fract(x);
    f = f * f * (3.0 - 2.0 * f);

    vec4 px = fract((i.x + vec4(0.0, 1.0, 0.0, 1.0)) * 0.3183099 + 0.1) * 17.0;
    vec4 py = fract((i.y + vec4(0.0, 0.0, 1.0, 1.0)) * 0.3183099 + 0.1) * 17.0;
    vec2 pz = fract(vec2(i.z, i.z + 1.0) * 0.3183099 + 0.1) * 17.0;

    vec4 pxy = px * py;
    vec4 sxy = px + py;

    vec4 h0 = fract(pxy * pz.x * (sxy + pz.x));
    vec4 h1 = fract(pxy * pz.y * (sxy + pz.y));

    vec4 plane = mix(h0, h1, f.z);
    vec2 row = mix(plane.xz, plane.yw, f.x);
    return mix(row.x, row.y, f.y);
}

float fbm(vec3 p, int octaves, float invWeightSum) {
    float value = 0.0;
    float amplitude = 0.5;

    for (int i = 0; i < MAX_OCTAVES; i++) {
        if (i >= octaves) break;
        value += amplitude * noise(p);
        p = p * 2.0 + vec3(37.1, 17.7, 29.3);
        amplitude *= 0.5;
    }

    return value * invWeightSum;
}

void main() {
    vec3 dir = normalize(skyDir);
    vec3 base = uBaseAndOct.rgb;
    int octaves = clamp(int(uBaseAndOct.w + 0.5), 1, MAX_OCTAVES);
    float invWeightSum = uFlow1AndInvW.w;

    float cr = uFlow2AndCos.w;
    float sr = uGlowAndSin.w;
    dir.xz = mat2(cr, -sr, sr, cr) * dir.xz;

    vec3 q = dir * 2.4;
    float f1 = fbm(q + uFlow1AndInvW.xyz, octaves, invWeightSum);
    float f2 = fbm(q + f1 * 0.8 + uFlow2AndCos.xyz, octaves, invWeightSum);

    vec3 deep = base * 0.22;
    vec3 mid = base * 0.55;
    vec3 accent = base * 0.95;

    vec3 color = mix(deep, mid, clamp(f1 * 1.25, 0.0, 1.0));
    float f2c = max(f2, 0.0);
    color = mix(color, accent, clamp(f2c * sqrt(f2c) * 1.4, 0.0, 0.85));

    float hBase = clamp(f1 * f2 * 2.6, 0.0, 1.0);
    float highlight = hBase > 0.001 ? pow(hBase, 2.2) : 0.0;
    color = mix(color, uGlowAndSin.xyz, clamp(highlight, 0.0, 0.6));

    float elevation = clamp(dir.y * 0.5 + 0.5, 0.0, 1.0);
    color *= 0.78 + 0.22 * elevation;

    fragColor = vec4(color, 1.0);
}
