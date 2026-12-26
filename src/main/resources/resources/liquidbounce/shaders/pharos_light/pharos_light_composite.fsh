#version 330
#extension GL_ARB_separate_shader_objects : require

// Pharos Final Soft Highlight Glare & Optional Atmospheric Grading Composite (`pharos1.mp4`):
// - Combines `SceneSampler` + crisp `FxEmissionSampler` core + 4-Level Dual-Kawase Soft Highlight
//   Dispersion (`BloomNearSampler` 1/2 + `BloomWideSampler` 1/4..1/16) through a silky optical
//   shoulder (`1.0 - exp(-x)`) so Jump FX, Hit FX, and Target Reticles radiate pure `柔和高光散光`.
// - When `ModulePharosLightFX` world atmosphere is enabled (`uRayParams.w > 0`), applies dreamy
//   lavender-rose sky wash & distance haze; when off (`uRayParams.w == 0`), preserves world colors 100%!

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D SceneSampler;
uniform sampler2D FxEmissionSampler;
uniform sampler2D BloomNearSampler;
uniform sampler2D BloomWideSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform PharosLightData {
    vec4 uScreenInfo;   // x = 1/w, y = 1/h, z = aspect, w = timeSec
    vec4 uBloomParams;  // x = threshold, y = softKnee, z = fxGlareStrength, w = worldBloomStrength
    vec4 uRayParams;    // x = lightUvX, y = lightUvY, z = godrayStrength, w = atmosphereStrength
    vec4 uPrimaryTint;  // rgb = primary Pharos lavender-violet, a = vignetteStrength
    vec4 uAccentTint;   // rgb = secondary Pharos orchid-pink, a = reversedZFlag (1.0)
    vec4 uProjParams;   // x = proj22, y = proj32, z = clipZScale, w = clipZBias
};

bool isSkyDepth(float rawDepth) {
    return (uAccentTint.a > 0.5) ? (rawDepth <= 1.0e-5) : (rawDepth >= 0.99999);
}

float linearizeDistance(float rawDepth) {
    if (isSkyDepth(rawDepth)) {
        return 1000.0;
    }
    float zNdc = rawDepth * uProjParams.z + uProjParams.w;
    float denom = zNdc + uProjParams.x;
    if (abs(denom) < 1.0e-6) {
        return 1000.0;
    }
    return clamp(abs(uProjParams.y / denom), 0.0, 1000.0);
}

float ignDither(vec2 pix) {
    return fract(52.9829189 * fract(dot(pix, vec2(0.06711056, 0.00583715)))) - 0.5;
}

void main() {
    vec3 scene = texture(SceneSampler, texCoord).rgb;
    vec4 fxCoreSample = texture(FxEmissionSampler, texCoord);
    vec3 bloomNear = texture(BloomNearSampler, texCoord).rgb;
    vec3 bloomWide = texture(BloomWideSampler, texCoord).rgb;

    float atmosphere = uRayParams.w;
    if (atmosphere > 0.001) {
        float rawDepth = texture(DepthSampler, texCoord).x;
        bool sky = isSkyDepth(rawDepth);
        float dist = linearizeDistance(rawDepth);

        float gradT = clamp(texCoord.y * 0.85 + texCoord.x * 0.15, 0.0, 1.0);
        vec3 skyPalette = mix(uAccentTint.rgb, uPrimaryTint.rgb, gradT);

        if (sky) {
            float skyLuma = dot(scene, vec3(0.2126, 0.7152, 0.0722));
            vec3 dreamySky = mix(skyPalette * (0.44 + 0.56 * skyLuma), vec3(1.0, 0.94, 1.0), smoothstep(0.72, 1.0, skyLuma) * 0.42);
            scene = mix(scene, dreamySky, atmosphere * 0.52);
        } else {
            float hazeFactor = smoothstep(14.0, 96.0, dist) * atmosphere * 0.34;
            scene = mix(scene, skyPalette * 0.62 + scene * 0.45, hazeFactor);
        }

        float luma = dot(scene, vec3(0.2126, 0.7152, 0.0722));
        vec3 shadowTint = uPrimaryTint.rgb * 0.12 * (1.0 - smoothstep(0.0, 0.45, luma));
        scene += shadowTint * atmosphere * 0.50;
    }

    // Multi-scale Dual-Kawase Soft Highlight Dispersion (`柔和高光散光`)
    float glareStrength = max(uBloomParams.z, 0.0);
    vec3 multiScaleGlare = (bloomNear * 0.74 + bloomWide * 1.22) * glareStrength;
    vec3 crispFxCore = fxCoreSample.rgb;

    // Creamy optical highlight shoulder: preserves dark scene contrast while melting highlights
    // into silky pastel-lavender & pure-white dispersion without harsh clipping!
    vec3 opticalLight = crispFxCore * 0.96 + multiScaleGlare;
    vec3 softShoulderLight = vec3(1.0) - exp(-max(opticalLight, vec3(0.0)) * 1.12);

    // Screen-soft-additive blend: dark backgrounds receive full luminous dispersion, while
    // bright pixels smoothly roll off toward pure incandescent white `(1, 1, 1)`!
    vec3 litScene = scene + softShoulderLight * (vec3(1.0) - scene * 0.52);

    float vigAmt = uPrimaryTint.a;
    if (vigAmt > 0.001) {
        vec2 centered = (texCoord - 0.5) * vec2(uScreenInfo.z, 1.0);
        float r2 = dot(centered, centered);
        float vig = smoothstep(0.20, 0.95, r2) * vigAmt;
        litScene = mix(litScene, litScene * mix(vec3(1.0), uPrimaryTint.rgb * 0.58, 0.65), vig * 0.42);
    }

    float dither = ignDither(gl_FragCoord.xy) * (0.65 / 255.0);
    fragColor = vec4(clamp(litScene + vec3(dither), 0.0, 1.0), 1.0);
}
