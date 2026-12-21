#version 330
#extension GL_ARB_separate_shader_objects : require

// 3D Catmull-Rom swept blade silk-veil ribbon fragment shader for FrostItemFX.
// Renders into VaporTarget with premultiplied transmittance blending (ONE, ONE_MINUS_SRC_ALPHA):
//   .r = Volumetric mist optical density (premultiplied)
//   .g = Crisp combed longitudinal silk-filament crest intensity (premultiplied)
//   .b = Thickness / self-shadow depth cue (premultiplied)
//   .a = Optical opacity
//
// Vertex inputs from "core/position_tex_color":
//   texCoord0.x = blade span s in [0..1] (0 = hilt/guard base, 1 = blade tip)
//   texCoord0.y = continuous ribbon arc coordinate u along swept trajectory
//   vertexColor.r = normalized age in [0..1] (0 = freshly swept at live blade, 1 = fully dissipated)
//   vertexColor.g = swing intensity in [0..1] (low on gentle idle drift, high on fast slashes)
//   vertexColor.b = per-hand seed offset
//   vertexColor.a = envelope alpha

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
    float a = 0.52;
    mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    for (int i = 0; i < 4; i++) {
        v += a * noise2(p);
        p = rot * p * 2.04 + vec2(11.3, 7.1);
        a *= 0.48;
    }
    return v;
}

void main() {
    float s = clamp(texCoord0.x, 0.0, 1.0);
    float u = texCoord0.y;
    float age = clamp(vertexColor.r, 0.0, 1.0);
    float swing = clamp(vertexColor.g, 0.0, 1.0);
    float handSeed = vertexColor.b * 19.7;
    float envAlpha = clamp(vertexColor.a, 0.0, 1.0);

    float t = uVaporTime.x;
    float ribbonStrength = uVaporTime.y;

    // Soft feathered fade at hilt base (s -> 0) and razor-smooth outer tip taper (s -> 1)
    // so the swept 3D ribbon never shows a hard polygonal border.
    float baseFade = smoothstep(0.0, 0.18, s);
    float tipOuterFade = 1.0 - smoothstep(0.91, 1.0, s);
    float spanMask = baseFade * tipOuterFade;

    // Signature luminous leading-edge arc traced by the sword tip (video3.mp4 crop_118, s_262):
    // Thin crisp outer white rim near s in [0.80 .. 0.96] + airy multi-stranded gossamer inner veil!
    float tipArcCrest = smoothstep(0.76, 0.92, s) * (1.0 - smoothstep(0.94, 1.0, s));
    float midSheet = smoothstep(0.06, 0.38, s) * (1.0 - smoothstep(0.88, 1.0, s));

    // Combed anisotropic silk filaments stretched along the swing trajectory (u)
    // with curl-warped transverse wisps across the blade span (s).
    vec2 warpUv = vec2(u * 1.15 - t * 0.75 + handSeed, s * 3.1 - t * 0.40);
    float warp = (fbm4(warpUv) - 0.5) * (0.30 + 0.42 * age);

    // High-contrast combed gossamer strands with real translucent gaps between strands (crop_118!):
    vec2 streakUv = vec2(u * 0.92 - t * 0.95 + handSeed, (s + warp * 0.48) * 14.0);
    float streakA = fbm4(streakUv);
    float streakB = fbm4(streakUv * vec2(1.75, 2.45) + vec2(4.7, -t * 0.58));
    float strandField = streakA * 0.58 + streakB * 0.52;
    float silkFilaments = pow(smoothstep(0.36, 0.84, strandField), 1.35);

    // Broad smoky veil modulation along the sheet:
    vec2 cloudUv = vec2(u * 1.85 - t * 0.50 + handSeed, (s + warp) * 4.2 - age * 1.3);
    float cloudBody = fbm4(cloudUv);

    // Progressive turbulent tail erosion as age -> 1 (dissolves slash tail into wispy tendrils like crop_120):
    float erodeThresh = age * age * (0.52 * uVaporTune.z);
    float erodeMask = smoothstep(erodeThresh, erodeThresh + 0.38, cloudBody * 0.65 + streakA * 0.45);

    float bodyDensity = (midSheet * smoothstep(0.24, 0.88, cloudBody) * (0.38 + 0.44 * silkFilaments)
        + tipArcCrest * (0.58 + 0.46 * swing)) * spanMask * erodeMask;
    // Keep the outer tip-arc hook crisp around the full upper crescent of the slash (video3.mp4 crop_118 & s_262):
    float hookPersist = 1.0 + 0.45 * tipArcCrest * (1.0 - smoothstep(0.78, 1.0, age));
    float wispCrest = (silkFilaments * (0.45 + 0.55 * swing)
        + tipArcCrest * uVaporTune.y * hookPersist * (0.58 + 0.42 * silkFilaments)) * spanMask * erodeMask;

    float alpha = clamp((bodyDensity * 0.50 + wispCrest * 0.38) * envAlpha * ribbonStrength, 0.0, 0.80);
    if (alpha <= 0.002) {
        discard;
    }

    float densityVal = clamp(bodyDensity * 0.92 + wispCrest * 0.35, 0.0, 1.0);
    float wispVal = clamp(wispCrest, 0.0, 1.0);
    // .b encodes self-shadow cue: older inner folds are slightly cooler/deeper, tip crest & fresh wisps are bright.
    float litCue = clamp(0.48 + wispVal * 0.45 - age * 0.28 + (cloudBody - 0.5) * 0.32, 0.0, 1.0);

    fragColor = vec4(densityVal * alpha, wispVal * alpha, litCue * alpha, alpha);
}
