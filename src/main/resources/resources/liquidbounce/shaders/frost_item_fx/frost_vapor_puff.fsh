#version 330
#extension GL_ARB_separate_shader_objects : require

// 3D Volumetric billowing dry-ice puff & blade/crossguard wisp shader for FrostItemFX.
// Renders camera-facing rotated 3D billboards into VaporTarget with premultiplied blending:
//   .r = Volumetric cloud optical density (premultiplied)
//   .g = Crisp flame-tongue / silk filament intensity (premultiplied)
//   .b = 3D internal self-shadow / illumination cue (premultiplied)
//   .a = Optical opacity
//
// Vertex inputs from "core/position_tex_color":
//   texCoord0 = billboard UV in [0..1]^2
//   vertexColor.r = per-particle random phase seed A in [0..1]
//   vertexColor.g = per-particle kind/age factor (0 = crisp near-blade flame wisp, 1 = broad upper cloud)
//   vertexColor.b = normalized particle age in [0..1]
//   vertexColor.a = particle opacity envelope

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;

layout(location = 0) out vec4 fragColor;

layout(std140) uniform FrostVapor3DData {
    vec4 uVaporTime;   // x = timeSec, y = ribbonStrength, z = puffStrength, w = detailScale
    vec4 uVaporTune;   // x = silkSharpness, y = tipCrestBoost, z = erodeStrength, w = reserved
};

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash12(i), hash12(i + vec2(1.0, 0.0)), u.x),
        mix(hash12(i + vec2(0.0, 1.0)), hash12(i + vec2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm4(vec2 p) {
    float v = 0.0;
    float a = 0.53;
    mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    for (int i = 0; i < 4; i++) {
        v += a * noise2(p);
        p = rot * p * 2.05 + vec2(9.2, 14.7);
        a *= 0.47;
    }
    return v;
}

void main() {
    vec2 p = texCoord0 * 2.0 - 1.0;
    float r2 = dot(p, p);
    if (r2 >= 1.0) {
        discard;
    }
    float r = sqrt(r2);

    float seed = vertexColor.r * 37.0;
    float cloudMode = clamp(vertexColor.g, 0.0, 1.0);
    float age = clamp(vertexColor.b, 0.0, 1.0);
    float envAlpha = clamp(vertexColor.a, 0.0, 1.0);

    float t = uVaporTime.x;
    float puffStrength = uVaporTime.z;
    float detailScale = max(uVaporTime.w, 0.4);

    // Domain-warped FBM creates organic cottony dry-ice lobes & curling flame tongues
    // so NO round billboard circle is ever visible!
    vec2 seedOff = vec2(seed, seed * 1.618);
    vec2 qUv = p * (1.85 * detailScale) + seedOff + vec2(0.0, -t * 0.65);
    vec2 warp = vec2(
        fbm4(qUv + vec2(1.7, 9.2)) - 0.5,
        fbm4(qUv + vec2(8.3, 2.8)) - 0.5
    );

    vec2 billowUv = p * mix(2.5, 1.9, cloudMode) * detailScale + warp * 1.35 + seedOff + vec2(t * 0.22, -t * 0.95);
    float billow = fbm4(billowUv);
    float fineTendril = fbm4(billowUv * 2.35 + vec2(-t * 0.45, -t * 1.35));

    // Noise-perturbed radial boundary erodes the disc into irregular curling vapor rags & tufts.
    float perturbedR = r + (billow - 0.52) * 0.46 + (fineTendril - 0.50) * 0.24;
    float radialMask = 1.0 - smoothstep(0.22, 0.92, perturbedR);

    // Age erosion eats holes into older puffs so upper smoke breaks into airy wisps instead of flat fog.
    float ageErode = smoothstep(age * 0.34, age * 0.34 + 0.48, billow * 0.72 + fineTendril * 0.38);
    float shape = radialMask * ageErode;

    // Near-blade flame wisps (cloudMode ~ 0) emphasize crisp bright tendrils (.g);
    // upper billowing puffs (cloudMode ~ 1) emphasize soft 3D cottony volume (.r).
    float filament = smoothstep(0.38, 0.86, fineTendril * 0.68 + billow * 0.40) * mix(1.0, 0.42, cloudMode);
    float body = shape * mix(0.68, 1.05, billow);
    float wisp = shape * filament * uVaporTune.x;

    float alpha = clamp((body * 0.58 + wisp * 0.46) * envAlpha * puffStrength, 0.0, 0.82);
    if (alpha <= 0.002) {
        discard;
    }

    // Directional top-left 3D sphere+lobe self-shading cue inside each puff:
    float topLeftLit = dot(p, vec2(-0.52, 0.85)) * 0.28;
    float litCue = clamp(0.50 + topLeftLit + (billow - 0.48) * 0.42 + filament * 0.28 - age * 0.16, 0.0, 1.0);

    float densityOut = clamp(body, 0.0, 1.0);
    float wispOut = clamp(wisp, 0.0, 1.0);

    fragColor = vec4(densityOut * alpha, wispOut * alpha, litCue * alpha, alpha);
}
