#version 330
#extension GL_ARB_separate_shader_objects : require

// Pharos Soft Highlight Glare Seed & Optional World Atmosphere Extractor (Half-Res Pass 1 -> 4-Level Kawase).
// - Always extracts 100% of pure un-thresholded Pharos 3D FX emission (`FxEmissionSampler`, with HDR boost in `.a`)
//   so Jump Waves, Hit Impact Glare, Soft Sparks, and Target Reticles emit creamy `柔和高光散光`.
// - When `ModulePharosLightFX` world atmosphere/bloom is active (`uBloomParams.w > 0` or `uRayParams.z > 0`),
//   also extracts soft-knee world highlights and volumetric sky godrays.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D SceneSampler;
uniform sampler2D FxEmissionSampler;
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

void main() {
    vec2 px = uScreenInfo.xy;

    // 5-tap smooth tent prefilter on FxEmissionSampler so thin rings/brackets never shimmer at half-res
    vec4 fxC  = texture(FxEmissionSampler, texCoord);
    vec4 fxNE = texture(FxEmissionSampler, texCoord + vec2( px.x,  px.y) * 0.75);
    vec4 fxNW = texture(FxEmissionSampler, texCoord + vec2(-px.x,  px.y) * 0.75);
    vec4 fxSE = texture(FxEmissionSampler, texCoord + vec2( px.x, -px.y) * 0.75);
    vec4 fxSW = texture(FxEmissionSampler, texCoord + vec2(-px.x, -px.y) * 0.75);
    vec4 fxAvg = fxC * 0.40 + (fxNE + fxNW + fxSE + fxSW) * 0.15;

    // Reconstruct HDR highlight energy from `.rgb` + `.a` glare boost!
    vec3 fxGlareSeed = fxAvg.rgb * (0.95 + fxAvg.a * 1.65);

    vec3 worldSeed = vec3(0.0);
    float worldBloomAmt = uBloomParams.w;
    float godrayAmt = uRayParams.z;

    if (worldBloomAmt > 0.001 || godrayAmt > 0.001) {
        vec3 c0 = texture(SceneSampler, texCoord).rgb;
        vec3 c1 = texture(SceneSampler, texCoord + vec2( px.x,  px.y)).rgb;
        vec3 c2 = texture(SceneSampler, texCoord + vec2(-px.x,  px.y)).rgb;
        vec3 c3 = texture(SceneSampler, texCoord + vec2( px.x, -px.y)).rgb;
        vec3 c4 = texture(SceneSampler, texCoord + vec2(-px.x, -px.y)).rgb;
        vec3 sceneAvg = c0 * 0.40 + (c1 + c2 + c3 + c4) * 0.15;

        if (worldBloomAmt > 0.001) {
            float luma = dot(sceneAvg, vec3(0.2126, 0.7152, 0.0722));
            float thresh = uBloomParams.x;
            float knee = max(uBloomParams.y, 1.0e-4);
            float soft = clamp(luma - thresh + knee, 0.0, 2.0 * knee);
            soft = (soft * soft) / (4.0 * knee);
            float contrib = max(soft, luma - thresh) / max(luma, 1.0e-4);

            float rawD = texture(DepthSampler, texCoord).x;
            float skyBoost = isSkyDepth(rawD) ? 0.24 : 0.0;
            vec3 tintedWorld = mix(sceneAvg, mix(uPrimaryTint.rgb, uAccentTint.rgb, 0.45) * max(luma, 0.35), 0.44);
            worldSeed += tintedWorld * clamp(contrib + skyBoost, 0.0, 2.0) * worldBloomAmt;
        }

        // Radial 8-tap sky occlusion march for Pharos volumetric godrays
        if (godrayAmt > 0.001) {
            vec2 lightUv = uRayParams.xy;
            vec2 delta = (lightUv - texCoord) * (0.68 / 8.0);
            vec2 sampleUv = texCoord;
            float decay = 1.0;
            float shaft = 0.0;
            for (int i = 0; i < 8; i++) {
                sampleUv += delta;
                vec2 clampedUv = clamp(sampleUv, vec2(0.002), vec2(0.998));
                float d = texture(DepthSampler, clampedUv).x;
                if (isSkyDepth(d)) {
                    shaft += decay * 0.125;
                }
                decay *= 0.90;
            }
            vec2 aspectDelta = (texCoord - lightUv) * vec2(uScreenInfo.z, 1.0);
            float radialFalloff = exp(-dot(aspectDelta, aspectDelta) * 1.15);
            vec3 rayColor = mix(uPrimaryTint.rgb, uAccentTint.rgb, clamp(texCoord.y, 0.0, 1.0));
            worldSeed += rayColor * (shaft * radialFalloff * godrayAmt * 0.82);
        }
    }

    vec3 totalSeed = fxGlareSeed + worldSeed;
    fragColor = vec4(totalSeed, clamp(fxAvg.a, 0.0, 1.0));
}
