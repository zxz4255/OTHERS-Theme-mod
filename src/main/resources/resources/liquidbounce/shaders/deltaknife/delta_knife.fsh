#version 330
#extension GL_ARB_separate_shader_objects : require

// 5-Sampler PBR + Thin-Film Iridescence + Scrolling Energy Pattern + Scanline + Cyber-Screen
// Fragment Shader for Delta Force `w01` ("重塑") Melee Weapon (`effects.json` + `playback.json`).
// Losslessly optimized: deduplicates 2048x2048 `MaskSampler` read, skips 2048x2048 `PatternSampler`
// read on zero-vein regions, precomputes studio light vectors, and removes dead derivative code.

layout(location = 0) in vec2 vUv;
layout(location = 1) in vec3 vViewPos;
layout(location = 2) in vec3 vViewNormal;
layout(location = 3) in vec4 vViewTangent;
layout(location = 4) in vec3 vModelPos;

layout(location = 0) out vec4 fragColor;

uniform sampler2D BaseSampler;    // blade.png (pass 0) or screen02.png (pass 1)
uniform sampler2D MraSampler;     // mra.png (R = Metallic, G = Roughness, B = AO)
uniform sampler2D NormalSampler;  // normal.png (DirectX Y-flipped tangent-space normal map)
uniform sampler2D MaskSampler;    // special_mask.png (R = iridescence/aniso, G/B = energy channels)
uniform sampler2D PatternSampler; // energy_pattern.png (REPEAT scrolling cyber pattern)

layout(std140) uniform DeltaKnifeData {
    vec4 uProj0;
    vec4 uProj1;
    vec4 uProj2;
    vec4 uProj3;
    vec4 uModelView0;
    vec4 uModelView1;
    vec4 uModelView2;
    vec4 uModelView3;
    vec4 uParams0;      // x = timeSec, y = worldLight01, z = alphaCutoff, w = glint01
    vec4 uParams1;      // x = isScreenPass, y = metallicEnabled, z = energyEnabled, w = scanProgress
    vec4 uEnergyColor;  // rgb = EnergyColor, a = energyPatternStrength
    vec4 uScreenParams; // x = screenEmissiveStr, y = screenFlowSpeed, z = iridescenceStrength, w = opacity
    vec4 uBones[32];
};

const vec3 KEY_LIGHT = vec3(0.34500557, 0.72834510, 0.59417626);   // normalize(vec3(0.36, 0.76, 0.62))
const vec3 FILL_LIGHT = vec3(-0.76479497, 0.32965300, 0.55381705); // normalize(vec3(-0.58, 0.25, 0.42))

// Thin-film spectral rainbow palette matching `effects.json` (`IriMin = 0.04, IriRange = 0.7`)
vec3 thinFilmIridescence(float cosTheta) {
    float phase = (0.04 + 0.70 * (1.0 - cosTheta)) * 6.2831853;
    return 0.5 + 0.5 * cos(phase + vec3(0.0, 2.0943951, 4.1887902));
}

vec3 evalNormal(vec3 N, vec4 T4, vec2 uv) {
    vec3 mapped = texture(NormalSampler, uv).rgb * 2.0 - 1.0;
    mapped.y = -mapped.y; // DirectX normal map convention (`normal.png`)

    vec3 T = T4.xyz - N * dot(N, T4.xyz);
    float tLenSq = max(dot(T, T), 1.0e-8);
    T *= inversesqrt(tLenSq);
    vec3 B = cross(N, T) * (T4.w >= 0.0 ? 1.0 : -1.0);
    return normalize(mat3(T, B, N) * mapped);
}

void main() {
    float timeSec = uParams0.x;
    float worldLight = clamp(uParams0.y, 0.0, 1.0);
    float alphaCutoff = uParams0.z;
    float glint = uParams0.w;
    bool isScreen = (uParams1.x > 0.5);

    // =========================================================================
    // PASS 1: Translucent Emissive Cyber-HUD Display (`screen` submesh)
    // =========================================================================
    if (isScreen) {
        float flowSpeed = uScreenParams.y;
        vec2 scrolledUv = vec2(vUv.x, vUv.y + timeSec * flowSpeed);
        vec4 scr = texture(BaseSampler, scrolledUv);
        vec4 staticScr = texture(BaseSampler, vUv);
        vec3 texRgb = mix(staticScr.rgb, scr.rgb, 0.72);
        float luma = dot(texRgb, vec3(0.299, 0.587, 0.114));

        float emiBoost = 0.85 + clamp((uScreenParams.x - 2.0) / 18.0, 0.0, 1.5) * 1.35;
        vec3 holoCol = texRgb * emiBoost + uEnergyColor.rgb * (luma * 0.42 * emiBoost);

        float scanLine = 0.90 + 0.10 * sin(vUv.y * 180.0 - timeSec * 14.0);
        holoCol *= scanLine;

        float outAlpha = clamp(max(max(scr.a, staticScr.a), luma * 1.35) * uScreenParams.w, 0.0, 1.0);
        if (outAlpha <= 0.01) discard;
        fragColor = vec4(clamp(holoCol, 0.0, 1.6), outAlpha);
        return;
    }

    // =========================================================================
    // PASS 0: PBR Metallic Blade + Thin-Film Iridescence + Energy Veins + Scanline
    // =========================================================================
    vec4 base = texture(BaseSampler, vUv);
    if (base.a <= alphaCutoff) discard;

    vec3 geomN = normalize(vViewNormal);
    if (!gl_FrontFacing) geomN = -geomN;
    vec3 V = normalize(-vViewPos);

    bool useMetallicPbr = (uParams1.y > 0.5);
    bool useCyberEnergy = (uParams1.z > 0.5);

    // Sample 2048x2048 `special_mask.png` AT MOST ONCE per pixel and share across PBR & Energy passes!
    vec4 sharedMask = (useMetallicPbr || useCyberEnergy) ? texture(MaskSampler, vUv) : vec4(0.0);

    vec3 N = geomN;
    vec3 mra = vec3(0.75, 0.32, 1.0);
    if (useMetallicPbr) {
        mra = texture(MraSampler, vUv).rgb;
        N = evalNormal(geomN, vViewTangent, vUv);
    }

    float metallic = clamp(mra.r, 0.0, 1.0);
    float roughness = clamp(mra.g, 0.06, 1.0);
    float ao = mix(0.42, 1.0, clamp(mra.b, 0.0, 1.0));

    float ndlKey = max(dot(N, KEY_LIGHT), 0.0);
    float ndlFill = max(dot(N, FILL_LIGHT), 0.0);
    float diffuse = 0.46 + 0.44 * ndlKey + 0.18 * ndlFill;

    vec3 color = base.rgb * (diffuse * ao);

    if (useMetallicPbr) {
        vec3 H1 = normalize(V + KEY_LIGHT);
        vec3 H2 = normalize(V + FILL_LIGHT);
        float specPow = mix(96.0, 6.0, roughness * roughness);
        float spec1 = pow(max(dot(N, H1), 0.0), specPow);
        float spec2 = pow(max(dot(N, H2), 0.0), specPow * 0.55) * 0.35;

        float ndv = clamp(dot(N, V), 0.0, 1.0);
        float oneMinusNdv = 1.0 - ndv;
        float oneMinusNdv2 = oneMinusNdv * oneMinusNdv;
        float fresnelPow4 = oneMinusNdv2 * oneMinusNdv2;

        vec3 f0 = mix(vec3(0.06), base.rgb, metallic);
        vec3 fresnel = f0 + (1.0 - f0) * fresnelPow4;

        float iriStrength = clamp(uScreenParams.z * (0.28 + 0.72 * sharedMask.r) * (0.35 + 0.65 * metallic), 0.0, 1.0);
        vec3 iriTint = thinFilmIridescence(ndv);
        vec3 specTint = mix(fresnel, fresnel * iriTint * 1.45, iriStrength);

        color += specTint * ((spec1 + spec2) * (0.55 + 0.85 * metallic));
        color += mix(vec3(0.18, 0.24, 0.32), iriTint * 0.38, iriStrength)
               * (pow(oneMinusNdv, 3.5) * (0.35 + 0.45 * metallic));
    }

    color *= mix(0.40, 1.0, worldLight);

    if (useCyberEnergy) {
        float veinMask = clamp(sharedMask.g + sharedMask.b, 0.0, 1.25);
        float veinStrength = veinMask * uEnergyColor.a;

        // Only fetch 2048x2048 `energy_pattern.png` where glowing veins actually exist (`veinStrength > 0`)!
        if (veinStrength > 1.0e-4) {
            vec2 patUv = vUv * vec2(1.0, 2.0) + vec2(timeSec * 0.06, timeSec * 0.34);
            vec3 pattern = texture(PatternSampler, patUv).rgb;
            color += pattern * (uEnergyColor.rgb * veinStrength);
        }

        float scanProg = uParams1.w;
        if (scanProg > 0.002 && scanProg < 1.095) {
            float bladeAxis01 = clamp((0.11 - vModelPos.y) / 0.38, 0.0, 1.0);
            float dScan = bladeAxis01 - scanProg;
            float scanCore = exp(-(dScan * dScan) * 420.0);
            float scanWake = exp(-max(-dScan, 0.0) * 9.5) * step(dScan, 0.02) * 0.42;
            float scanMask = 0.28 + 0.72 * veinMask;
            color += uEnergyColor.rgb * ((scanCore * 1.35 + scanWake) * scanMask);
        }
    }

    if (glint > 0.001) {
        float s = 0.5 + 0.5 * sin((vUv.x + vUv.y) * 24.0 - timeSec * 3.0);
        float s2 = s * s;
        float band = s2 * s2 * s2;
        color += vec3(0.34, 0.14, 0.72) * (band * glint * 0.55);
    }

    fragColor = vec4(color, base.a * uScreenParams.w);
}
