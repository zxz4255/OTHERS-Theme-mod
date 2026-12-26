#version 330
#extension GL_ARB_separate_shader_objects : require

// 5-Sampler PBR + Thin-Film Iridescence + Scrolling Energy Pattern + Scanline + Cyber-Screen
// Fragment Shader for Delta Force `w01` ("重塑") Melee Weapon (`effects.json` + `playback.json`).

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

// Thin-film spectral rainbow palette matching `effects.json` (`IriMin = 0.04, IriRange = 0.7`)
vec3 thinFilmIridescence(float cosTheta) {
    float phase = (0.04 + 0.70 * (1.0 - cosTheta)) * 6.2831853;
    return 0.5 + 0.5 * cos(phase + vec3(0.0, 2.0943951, 4.1887902));
}

vec3 evalNormal(vec3 N, vec4 T4, vec2 uv) {
    vec3 mapped = texture(NormalSampler, uv).rgb * 2.0 - 1.0;
    mapped.y = -mapped.y; // DirectX normal map convention (`normal.png`)

    vec3 T = T4.xyz - N * dot(N, T4.xyz);
    float tLenSq = dot(T, T);
    if (tLenSq > 1.0e-5) {
        T *= inversesqrt(tLenSq);
        vec3 B = cross(N, T) * (T4.w >= 0.0 ? 1.0 : -1.0);
        return normalize(mat3(T, B, N) * mapped);
    }

    // Screen-space cotangent fallback for any degenerate UV seam
    vec3 dp1 = dFdx(vViewPos);
    vec3 dp2 = dFdy(vViewPos);
    vec2 uv1 = dFdx(uv);
    vec2 uv2 = dFdy(uv);
    vec3 ct = cross(dp2, N) * uv1.x + cross(N, dp1) * uv2.x;
    vec3 cb = cross(dp2, N) * uv1.y + cross(N, dp1) * uv2.y;
    float invMax = inversesqrt(max(max(dot(ct, ct), dot(cb, cb)), 1.0e-6));
    return normalize(mat3(ct * invMax, cb * invMax, N) * mapped);
}

void main() {
    float timeSec = uParams0.x;
    float worldLight = clamp(uParams0.y, 0.0, 1.0);
    float alphaCutoff = uParams0.z;
    float glint = uParams0.w;
    bool isScreen = (uParams1.x > 0.5);

    // =========================================================================
    // PASS 1: Translucent Emissive Cyber-HUD Display (`screen` submesh)
    // Driven by `effects.json` (`ScreenFlowSpeed = -0.5`, `ScreenEmissiveStr` curve 2 -> 20)
    // =========================================================================
    if (isScreen) {
        float flowSpeed = uScreenParams.y;
        vec2 scrolledUv = vec2(vUv.x, vUv.y + timeSec * flowSpeed);
        vec4 scr = texture(BaseSampler, scrolledUv);
        vec4 staticScr = texture(BaseSampler, vUv);
        vec3 texRgb = mix(staticScr.rgb, scr.rgb, 0.72);
        float luma = dot(texRgb, vec3(0.299, 0.587, 0.114));

        // Normalize curve [2..20] into crisp readable HDR-like cyber glow without whiteout
        float emiBoost = 0.85 + clamp((uScreenParams.x - 2.0) / 18.0, 0.0, 1.5) * 1.35;
        vec3 holoCol = texRgb * emiBoost + uEnergyColor.rgb * (luma * 0.42 * emiBoost);

        // Subtle CRT/OLED micro-scanlines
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

    // Key + Rim studio rig + ambient world light
    vec3 keyLight = normalize(vec3(0.36, 0.76, 0.62));
    vec3 fillLight = normalize(vec3(-0.58, 0.25, 0.42));

    vec3 N = geomN;
    vec3 mra = vec3(0.75, 0.32, 1.0);
    if (uParams1.y > 0.5) {
        mra = texture(MraSampler, vUv).rgb;
        N = evalNormal(geomN, vViewTangent, vUv);
    }

    float metallic = clamp(mra.r, 0.0, 1.0);
    float roughness = clamp(mra.g, 0.06, 1.0);
    float ao = mix(0.42, 1.0, clamp(mra.b, 0.0, 1.0));

    float ndlKey = max(dot(N, keyLight), 0.0);
    float ndlFill = max(dot(N, fillLight), 0.0);
    float diffuse = 0.46 + 0.44 * ndlKey + 0.18 * ndlFill;

    vec3 color = base.rgb * diffuse * ao;

    if (uParams1.y > 0.5) {
        vec3 H1 = normalize(V + keyLight);
        vec3 H2 = normalize(V + fillLight);
        float specPow = mix(96.0, 6.0, roughness * roughness);
        float spec1 = pow(max(dot(N, H1), 0.0), specPow);
        float spec2 = pow(max(dot(N, H2), 0.0), specPow * 0.55) * 0.35;

        float ndv = clamp(dot(N, V), 0.0, 1.0);
        vec3 f0 = mix(vec3(0.06), base.rgb, metallic);
        vec3 fresnel = f0 + (1.0 - f0) * pow(1.0 - ndv, 4.0);

        // Thin-film iridescence on bevels & `special_mask.r` (`effects.json` IriRange/IriMin)
        vec4 maskSample = texture(MaskSampler, vUv);
        float iriStrength = uScreenParams.z * (0.28 + 0.72 * maskSample.r) * (0.35 + 0.65 * metallic);
        vec3 iriTint = thinFilmIridescence(ndv);
        vec3 specTint = mix(fresnel, fresnel * iriTint * 1.45, clamp(iriStrength, 0.0, 1.0));

        color += specTint * (spec1 + spec2) * (0.55 + 0.85 * metallic);
        // Subtle grazing metallic rim reflection
        color += mix(vec3(0.18, 0.24, 0.32), iriTint * 0.38, clamp(iriStrength, 0.0, 1.0))
               * pow(1.0 - ndv, 3.5) * (0.35 + 0.45 * metallic);
    }

    // Apply Minecraft world light modulation while keeping cyber highlights crisp in caves
    color *= mix(0.40, 1.0, worldLight);

    // Animated Delta Force cyber-energy veins + sweeping `ScanManualProgress` wave!
    if (uParams1.z > 0.5) {
        vec4 mask = texture(MaskSampler, vUv);
        float veinMask = clamp(mask.g + mask.b, 0.0, 1.25);

        vec2 patUv = vUv * vec2(1.0, 2.0) + vec2(timeSec * 0.06, timeSec * 0.34);
        vec3 pattern = texture(PatternSampler, patUv).rgb;

        // `EnergyIntensity_Pattern` normalized [0.06 .. 1.35]
        float patStr = uEnergyColor.a;
        color += pattern * uEnergyColor.rgb * veinMask * patStr;

        // `ScanManualProgress` [0.0 .. 1.1]: sweeps along blade axis y in [0.11 -> -0.27]
        float scanProg = uParams1.w;
        if (scanProg > 0.002 && scanProg < 1.095) {
            float bladeAxis01 = clamp((0.11 - vModelPos.y) / 0.38, 0.0, 1.0);
            float dScan = bladeAxis01 - scanProg;
            float scanCore = exp(-(dScan * dScan) * 420.0);
            float scanWake = exp(-max(-dScan, 0.0) * 9.5) * step(dScan, 0.02) * 0.42;
            float scanMask = 0.28 + 0.72 * veinMask;
            color += uEnergyColor.rgb * (scanCore * 1.35 + scanWake) * scanMask;
        }
    }

    // Optional enchantment glint band
    if (glint > 0.001) {
        float band = pow(0.5 + 0.5 * sin((vUv.x + vUv.y) * 24.0 - timeSec * 3.0), 6.0);
        color += vec3(0.34, 0.14, 0.72) * band * glint * 0.55;
    }

    fragColor = vec4(color, base.a * uScreenParams.w);
}
