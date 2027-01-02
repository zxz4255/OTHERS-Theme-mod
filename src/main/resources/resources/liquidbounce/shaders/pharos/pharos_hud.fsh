#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <liquidbounce:clickgui/glass_common.glsl>

layout(location = 0) in vec2 vLocalPos;
layout(location = 1) in vec4 vColor;
layout(location = 2) flat in vec2 vHalfSize;
layout(location = 3) flat in vec4 vParams;   // x: radius, y: paramA, z: paramB, w: paramC
layout(location = 4) in vec2 vScreen;
layout(location = 5) flat in float vMode;

layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0;

const float PI = 3.14159265359;
const float TWO_PI = 6.28318530718;

// Collapses 3-tap chromatic dispersion into a single tap when |disp| < 0.06px on half-res blur.
vec3 sampleBackdropRefracted(vec2 screenUv, vec2 normal, float bezel, float dispersion) {
    vec2 refrUv = clamp(screenUv + normal * bezel, vec2(0.002), vec2(0.998));
    vec2 disp = normal * dispersion;
    if (dot(disp, disp) < 1e-9) {
        return texture(Sampler0, refrUv).rgb;
    }
    float r = texture(Sampler0, clamp(refrUv + disp, vec2(0.002), vec2(0.998))).r;
    float g = texture(Sampler0, refrUv).g;
    float b = texture(Sampler0, clamp(refrUv - disp, vec2(0.002), vec2(0.998))).b;
    return vec3(r, g, b);
}

// Wrap signed angular distance into [-PI, +PI]
float angleDelta(float a, float b) {
    return mod(a - b + PI, TWO_PI) - PI;
}

// Analytical multi-harmonic domain-warped fluid field returning vec3(height, dh/dx, dh/dy).
// All temporal frequencies are exact integer multiples of `phase` (1x, 2x, 3x) so wrapping
// `paramC` in [0, 1) produces 100% seamless continuous fluid motion with zero phase discontinuities.
vec3 pharosFluidField(vec2 pos, float phase) {
    vec2 u = vec2(pos.x * 0.028, pos.y * 0.036);
    float cp = cos(phase);
    float sp = sin(phase);

    float a = u.y * 1.12 + u.x * 0.62 - phase;
    float b = u.x * 0.96 - u.y * 0.74 + phase * 2.0;
    float sa = sin(a);
    float ca = cos(a);
    float sb = sin(b);
    float cb = cos(b);

    // Domain-warped fluid coordinates (swirling counter-currents)
    float wx = u.x + 0.52 * sa + 0.24 * cp;
    float wy = u.y + 0.52 * cb + 0.24 * sp;

    float p1 = wx * 1.18 + wy * 0.76 - phase;
    float p2 = wx * 0.82 - wy * 1.38 + phase * 2.0;
    float p3 = (wx * 1.64 + wy * 1.22) - phase * 3.0;

    float s1 = sin(p1);
    float c1 = cos(p1);
    float s2 = sin(p2);
    float c2 = cos(p2);
    float s3 = sin(p3);
    float c3 = cos(p3);

    float h = 0.52 * s1 + 0.34 * s2 + 0.16 * s3;

    float dhdwx = 0.52 * 1.18 * c1 + 0.34 * 0.82 * c2 + 0.16 * 1.64 * c3;
    float dhdwy = 0.52 * 0.76 * c1 - 0.34 * 1.38 * c2 + 0.16 * 1.22 * c3;

    float dwxdux = 1.0 + 0.52 * 0.62 * ca;
    float dwxduy = 0.52 * 1.12 * ca;
    float dwydux = -0.52 * 0.96 * sb;
    float dwyduy = 1.0 + 0.52 * 0.74 * sb;

    float dhdx = 0.028 * (dhdwx * dwxdux + dhdwy * dwydux);
    float dhdy = 0.036 * (dhdwx * dwxduy + dhdwy * dwyduy);
    return vec3(h, dhdx, dhdy);
}

void main() {
    vec4 baseColor = vColor * ColorModulator;
    float radius = vParams.x;
    float paramA = vParams.y;
    float paramB = vParams.z;
    float paramC = vParams.w;

    int mode = int(floor(vMode + 0.5));

    // =========================================================================
    // MODE 0: Dual-Mode Outer Aura / Elevation Shadow
    //   paramB < 0.5 : Standard dark dual-layer elevation shadow (DarkGlass)
    //   paramB >= 0.5: Luminous cool-pearl ambient outer bloom halo (LiquidGlass)
    // =========================================================================
    if (mode == 0) {
        float spread = max(paramA * 32.0, 1.0);
        float dBody = sdCssRoundedBox(vLocalPos, vHalfSize, radius, radius, radius, radius);

        if (paramB >= 0.5) {
            if (dBody <= -2.0) discard;
            float dOut = max(dBody, 0.0);
            float sigma = max(spread * 0.46, 3.0);
            float invExpR = 1.0 / max(spread * 0.54, 3.0);
            float haloGlow = exp(-(dOut * dOut) / (2.0 * sigma * sigma)) * 0.62
                           + exp(-dOut * invExpR) * 0.38;
            if (haloGlow <= 0.001) discard;
            float outsideMask = smoothstep(-2.0, 2.0, dBody);

            float fillRatio = paramC;
            float fillWeight = 1.0;
            if (fillRatio < 0.985) {
                float normX = clamp((vLocalPos.x + vHalfSize.x) / max(vHalfSize.x * 2.0, 1.0), 0.0, 1.0);
                fillWeight = 0.34 + 0.66 * (1.0 - smoothstep(fillRatio - 0.08, fillRatio + 0.16, normX));
            }

            float dither = bayerDither4x4(gl_FragCoord.xy) * (1.0 / 255.0);
            float outAlpha = clamp(baseColor.a * haloGlow * outsideMask * fillWeight + dither * step(0.003, haloGlow), 0.0, 1.0);
            if (outAlpha <= 0.002) discard;

            fragColor = vec4(baseColor.rgb, outAlpha);
            return;
        }

        vec2 shiftedPos = vLocalPos - vec2(0.0, min(spread * 0.20, 4.0));
        float dShifted = sdCssRoundedBox(shiftedPos, vHalfSize, radius, radius, radius, radius);

        float shadowFactor = evalGlassElevationShadow(dShifted, dBody, spread);
        if (shadowFactor <= 0.001) discard;
        float dither = bayerDither4x4(gl_FragCoord.xy) * (1.2 / 255.0);
        float outAlpha = clamp(baseColor.a * shadowFactor + dither * step(0.003, shadowFactor), 0.0, 1.0);
        if (outAlpha <= 0.002) discard;

        fragColor = vec4(baseColor.rgb, outAlpha);
        return;
    }

    // =========================================================================
    // MODE 1: Full-Coverage Dynamic Flowing Pharos Liquid-Glass Card Container
    //   paramA = fillRatio (0..1; >= 0.985 immerses 100% of card in dynamic flowing liquid!)
    //   paramB = sloshAmp  (0..1 -> wave & fluid refraction intensity)
    //   paramC = wavePhase (0..1 -> seamless periodic animation phase)
    //   Color  = cool liquid tint + overall opacity in alpha
    // =========================================================================
    if (mode == 1) {
        vec3 sdfGrad = sdCssRoundedBoxGrad(vLocalPos, vHalfSize, radius, radius, radius, radius);
        float d = sdfGrad.x;
        vec2 n = sdfGrad.yz;

        float bodyMask = 1.0 - smoothstep(-0.75, 0.75, d);
        if (bodyMask <= 0.002) discard;

        float width = max(vHalfSize.x * 2.0, 1.0);
        float edgeDist = clamp(-d, 0.0, 28.0);
        float normY = vLocalPos.y / max(vHalfSize.y, 1.0);
        float normX = vLocalPos.x / max(vHalfSize.x, 1.0);
        float phase = paramC * TWO_PI;

        float bezelZone = exp(-edgeDist * 0.34);
        float fillRatio = paramA;
        float flowEnergy = 0.45 + 0.55 * paramB;
        float topSheen = exp(-max(vLocalPos.y + vHalfSize.y, 0.0) * (1.0 / 12.0)) * 0.060;
        float grain = frostMicroGrain(gl_FragCoord.xy) * 0.008;

        // Continuous world/screen-coherent + card-coherent flowing fluid field
        vec2 fluidSamplePos = vLocalPos + gl_FragCoord.xy * 0.18;
        vec3 field = pharosFluidField(fluidSamplePos, phase);
        float fluidH = field.x;
        vec2 dh = field.yz;
        vec3 fluidN = normalize(vec3(-dh.x * (16.0 * flowEnergy), -dh.y * (16.0 * flowEnergy), 1.0));

        // Subsurface liquid caustic ribbons & specular crests
        float envProj1 = dot(fluidN, normalize(vec3(0.68, 0.52, 0.51)));
        float envProj2 = dot(fluidN, normalize(vec3(-0.58, 0.64, 0.50)));
        float r1t = (envProj1 - 0.54) * (1.0 / 0.19);
        float r2t = (envProj2 - 0.50) * (1.0 / 0.22);
        float caustic1 = exp(-(r1t * r1t));
        float caustic2 = exp(-(r2t * r2t)) * 0.58;
        float fluidValley = smoothstep(0.08, 0.74, envProj1);

        // Flowing internal ribbon wave across the card body
        float streamWave = 0.5 + 0.5 * sin(normX * 2.35 + normY * 1.15 - phase + fluidH * 1.45);
        float streamCrest = pow(streamWave, 4.5);

        bool isWaveProgress = (fillRatio > 0.015 && fillRatio < 0.985);

        vec3 glassRgb;
        float glassAlpha;

        if (isWaveProgress) {
            // Dynamic sloshing meniscus wave progress (TargetHUD, BlocksCounter, timed Potions, Notifications)
            float slosh = 2.2 + paramB * 4.2;
            float wavePx = sin(normY * 2.65 + phase) * slosh
                         + sin(normY * 5.20 - phase * 2.0) * (slosh * 0.34)
                         + cos(normY * 1.45 - phase) * (slosh * 0.22);

            float fillCenterX = -vHalfSize.x + width * fillRatio;
            float waveX = fillCenterX + wavePx;
            float dxWave = vLocalPos.x - waveX;

            float liquidMask = 1.0 - smoothstep(-0.95, 1.35, dxWave);
            float distLeft = max(-dxWave, 0.0);
            float distRight = max(dxWave, 0.0);

            vec3 filledCol = vec3(0.0);
            if (liquidMask > 0.001) {
                vec2 refrN = n * bezelZone + fluidN.xy * (0.62 * flowEnergy);
                vec3 liquidBackdrop = sampleBackdropRefracted(
                    vScreen,
                    refrN,
                    0.0068,
                    0.0014
                );
                liquidBackdrop = boostFrostVibrance(liquidBackdrop, 1.10);

                vec3 tintTarget = mix(baseColor.rgb, vec3(0.16, 0.24, 0.34), 0.45);
                vec3 liquidBase = mix(
                    liquidBackdrop * 0.62 + vec3(0.055, 0.078, 0.112),
                    tintTarget,
                    0.26
                );

                float fillU = clamp((vLocalPos.x + vHalfSize.x) / max(waveX + vHalfSize.x, 1.0), 0.0, 1.0);
                float swirlEnv = 0.42 + 0.58 * smoothstep(0.05, 0.85, fillU);

                filledCol = liquidBase * (1.0 - swirlEnv * 0.22 * (1.0 - fluidValley));
                filledCol += vec3(0.80, 0.90, 1.0) * ((caustic1 * 0.28 + caustic2 * 0.16 + streamCrest * 0.12) * swirlEnv);

                float rampW = clamp(width * 0.10, 9.0, 18.0);
                float approach = exp(-distLeft / rampW);
                filledCol = mix(filledCol, vec3(0.84, 0.92, 1.0), approach * 0.34);
                filledCol += vec3(topSheen * 0.72);
            }

            vec3 unfilledCol = vec3(0.0);
            if (liquidMask < 0.999) {
                // Even the unfilled glass chamber retains subtle living liquid-film refraction!
                vec2 chamberN = n * bezelZone + fluidN.xy * 0.22;
                vec3 backdrop = sampleBackdropRefracted(
                    vScreen,
                    chamberN,
                    0.0056,
                    0.0010
                );
                backdrop = boostFrostVibrance(backdrop, 1.07);
                unfilledCol = backdrop * 0.94 + vec3(0.026, 0.036, 0.054)
                            + vec3(0.78, 0.88, 1.0) * (caustic1 * 0.06 + topSheen * 0.38);
            }

            glassRgb = mix(unfilledCol, filledCol, liquidMask);

            // Incandescent pure-white + ice-cyan meniscus specular crest
            float ct = (dxWave + 0.72) * (1.0 / 1.40);
            float crestCore  = exp(-(ct * ct)) * smoothstep(1.7, -0.30, dxWave);
            float crestLip   = exp(-distLeft * (1.0 / 6.0)) * smoothstep(1.1, -0.7, dxWave) * 0.36;
            float rightSpill = exp(-distRight * (1.0 / 4.0)) * 0.28;
            float shimmer    = 0.86 + 0.14 * sin(normY * 3.8 - phase + caustic1 * 2.2);
            glassRgb += vec3(0.94, 0.98, 1.0) * (crestCore * 1.18 + crestLip + rightSpill) * shimmer;

            if (liquidMask > 0.001) {
                float innerDepth = exp(-edgeDist * 0.28) * 0.14 * liquidMask * (1.0 - clamp(crestCore, 0.0, 1.0));
                glassRgb *= (1.0 - innerDepth);
            }

            glassAlpha = mix(0.74, 0.95, liquidMask) * baseColor.a;
        } else if (fillRatio >= 0.985) {
            // =====================================================================
            // 100% FULL-COVERAGE DYNAMIC FLOWING LIQUID GLASS
            // Covers Music Card, Scoreboard, Armor Dock, Watermark, Hotbar, Nametags,
            // and Infinite Potions across the ENTIRE surface with living fluid waves!
            // =====================================================================
            vec2 refrN = n * bezelZone + fluidN.xy * (0.68 * flowEnergy);
            vec3 liquidBackdrop = sampleBackdropRefracted(
                vScreen,
                refrN,
                0.0074,
                0.0015
            );
            liquidBackdrop = boostFrostVibrance(liquidBackdrop, 1.12);

            float luma = dot(liquidBackdrop, vec3(0.299, 0.587, 0.114));
            vec3 coolLiquidTint = mix(baseColor.rgb, vec3(0.12, 0.20, 0.31), 0.42);
            vec3 baseFluid = mix(
                liquidBackdrop * 0.68 + vec3(luma * 0.14) + vec3(0.038, 0.056, 0.088),
                coolLiquidTint,
                0.22
            );

            // Organic depth modulation from the moving 2D fluid waves
            baseFluid *= (0.90 + 0.14 * fluidValley + 0.06 * fluidH);

            // Sweeping luminous internal liquid caustics & flowing wave crests across 100% of card
            float waveBandA = exp(-pow((sin(normX * 1.85 + normY * 0.95 - phase + fluidH * 1.2)), 2.0) * 9.5);
            float waveBandB = exp(-pow((cos(normX * 1.35 - normY * 1.45 + phase * 2.0 - fluidH * 0.9)), 2.0) * 11.0);
            float liquidCaustics = caustic1 * 0.24 + caustic2 * 0.15 + waveBandA * 0.11 + waveBandB * 0.07 + streamCrest * 0.09;

            glassRgb = baseFluid + vec3(0.80, 0.91, 1.0) * (liquidCaustics * (0.72 + 0.28 * flowEnergy) + topSheen * 0.85);

            // Flowing liquid-meniscus rim refraction along the entire rounded perimeter
            float rimRing = (1.0 - smoothstep(-0.55, 0.65, d)) * smoothstep(-2.4, -0.35, d);
            float rimWave = 0.55 + 0.45 * sin(atan(normY, normX) * 2.0 - phase + fluidH * 2.0);
            float fresnelSpec = 0.32 + 0.68 * max(dot(n, normalize(vec2(-0.52, -0.85))), 0.0);
            glassRgb += vec3(0.88, 0.95, 1.0) * rimRing * rimWave * fresnelSpec * 0.42;

            // Subtle inner glass bezel depth
            float innerDepth = exp(-edgeDist * 0.30) * 0.10 * (1.0 - rimRing);
            glassRgb *= (1.0 - innerDepth);

            glassAlpha = baseColor.a * 0.91;
        } else {
            vec2 chamberN = n * bezelZone + fluidN.xy * 0.25;
            vec3 backdrop = sampleBackdropRefracted(
                vScreen,
                chamberN,
                0.0058,
                0.0010
            );
            backdrop = boostFrostVibrance(backdrop, 1.07);
            glassRgb = backdrop * 0.95 + vec3(0.026, 0.036, 0.052)
                     + vec3(0.80, 0.90, 1.0) * (caustic1 * 0.07 + topSheen * 0.38);
            glassAlpha = baseColor.a * 0.72;
        }

        glassRgb += vec3(grain);

        float outAlpha = clamp(bodyMask * glassAlpha, 0.0, 1.0);
        if (outAlpha <= 0.002) discard;

        fragColor = vec4(clamp(glassRgb, 0.0, 1.0), outAlpha);
        return;
    }

    // =========================================================================
    // MODE 2: Pharos Dark Frosted Glass Card (video2.mp4 "Black" preset)
    // =========================================================================
    if (mode == 2) {
        vec3 sdfGrad = sdCssRoundedBoxGrad(vLocalPos, vHalfSize, radius, radius, radius, radius);
        float d = sdfGrad.x;
        vec2 n = sdfGrad.yz;

        float bodyMask = 1.0 - smoothstep(-0.55, 0.55, d);
        if (bodyMask <= 0.002) discard;

        float edgeDist = clamp(-d, 0.0, 18.0);
        float bezelZone = exp(-edgeDist * 0.28);
        vec3 backdrop = sampleBackdropRefracted(vScreen, n, bezelZone * 0.0065, 0.0012);
        backdrop = boostFrostVibrance(backdrop, 1.08);

        vec3 darkObsidian = vec3(0.045, 0.052, 0.072);
        float frostMix = mix(0.62, 0.82, paramA);
        vec3 rgb = mix(backdrop * 0.52, darkObsidian, frostMix);

        float topLight = smoothstep(vHalfSize.y, -vHalfSize.y, vLocalPos.y) * 0.045;
        rgb += vec3(0.80, 0.88, 1.0) * topLight;

        if (paramB > 0.01) {
            float u = clamp((vLocalPos.x + vHalfSize.x) / max(vHalfSize.x * 2.0, 1.0), 0.0, 1.0);
            float radial = length(vec2(u * 2.4 - 0.35, vLocalPos.y / max(vHalfSize.y, 1.0) * 0.85));
            float aura = exp(-radial * 2.15) * paramB * 0.34;
            rgb += baseColor.rgb * aura;
        }

        float rimRing = (1.0 - smoothstep(-0.45, 0.55, d)) * smoothstep(-1.45, -0.35, d);
        float nd = max(dot(n, vec2(-0.55, -0.83)), 0.0);
        float spec = 0.26 + (nd * nd) * 0.65;
        rgb += vec3(0.90, 0.94, 1.0) * rimRing * spec * paramC * 0.36;
        rgb += vec3(frostMicroGrain(gl_FragCoord.xy) * 0.010);

        float outAlpha = clamp(bodyMask * baseColor.a, 0.0, 1.0);
        if (outAlpha <= 0.002) discard;

        fragColor = vec4(clamp(rgb, 0.0, 1.0), outAlpha);
        return;
    }

    // =========================================================================
    // MODE 3: Traveling Luminous Perimeter / Corner Highlight Arc
    // =========================================================================
    if (mode == 3) {
        float d = sdCssRoundedBox(vLocalPos, vHalfSize, radius, radius, radius, radius);
        float strokeW = mix(0.8, 4.2, paramC);
        float glowSpan = max(strokeW * 2.4, 2.2);

        float dArc = abs(d - 0.35);
        if (dArc > glowSpan * 6.8) discard;

        float coreLine = 1.0 - smoothstep(strokeW * 0.35, strokeW * 0.95, dArc);
        float softGlow = exp(-dArc / glowSpan) * 0.42;

        vec2 normP = vLocalPos / max(vHalfSize, vec2(1.0));
        float ang = atan(normP.y, normP.x);
        float centerAng = paramA * TWO_PI - PI;
        float halfSpan = mix(0.14, 1.55, paramB);

        float da = abs(angleDelta(ang, centerAng));
        float arcMask = 1.0 - smoothstep(halfSpan * 0.48, halfSpan, da);

        float intensity = (coreLine + softGlow) * arcMask;
        float outAlpha = clamp(intensity * baseColor.a, 0.0, 1.0);
        if (outAlpha <= 0.002) discard;

        vec3 rgb = mix(baseColor.rgb, vec3(1.0), coreLine * 0.55);
        fragColor = vec4(rgb, outAlpha);
        return;
    }

    // =========================================================================
    // MODE 4: Anti-Aliased Glowing Circular Progress Ring / Spinner / Pulsing Dot
    // =========================================================================
    if (mode == 4) {
        float rOuter = min(vHalfSize.x, vHalfSize.y) - 2.0;
        if (rOuter <= 1.0) discard;

        int rawC = int(floor(paramC * 255.0 + 0.5));
        bool drawCenterDot = (rawC >= 128);
        float thickRatio = float(drawCenterDot ? (rawC - 128) : rawC) * (1.0 / 127.0);
        float strokeW = mix(1.4, rOuter * 0.36, thickRatio);
        float rMid = rOuter - strokeW * 0.5;
        float glowSpan = max(strokeW * 1.45, 2.0);

        float dist = length(vLocalPos);
        float dRing = abs(dist - rMid);
        float dotR = rMid * 0.38;
        if (dRing > glowSpan * 6.2 && (!drawCenterDot || dist - dotR > 18.0)) discard;

        float trackMask = 1.0 - smoothstep(strokeW * 0.45, strokeW * 0.55 + 0.85, dRing);

        float activeCore;
        float ringGlow;
        if (paramB >= 0.992) {
            activeCore = trackMask;
            ringGlow = exp(-dRing / glowSpan) * 0.34;
        } else {
            float ang = mod(atan(vLocalPos.x, -vLocalPos.y) + TWO_PI, TWO_PI);
            float startAng = paramA * TWO_PI;
            float sweep = clamp(paramB, 0.0, 1.0) * TWO_PI;
            float relAng = mod(ang - startAng + TWO_PI, TWO_PI);

            float arcMask = 0.0;
            if (sweep > 0.001) {
                float inside = step(relAng, sweep);
                vec2 capStart = vec2(sin(startAng), -cos(startAng)) * rMid;
                vec2 capEnd   = vec2(sin(startAng + sweep), -cos(startAng + sweep)) * rMid;
                float dCap = min(length(vLocalPos - capStart), length(vLocalPos - capEnd));
                float capMask = 1.0 - smoothstep(strokeW * 0.44, strokeW * 0.56 + 0.75, dCap);
                arcMask = max(inside * trackMask, capMask);
            }
            activeCore = arcMask;
            ringGlow = exp(-dRing / glowSpan) * 0.34 * smoothstep(-0.15, 0.15, sweep - relAng);
        }

        float dotMask = 0.0;
        float dotGlow = 0.0;
        if (drawCenterDot) {
            dotMask = 1.0 - smoothstep(dotR - 0.65, dotR + 0.65, dist);
            dotGlow = exp(-max(dist - dotR, 0.0) * (1.0 / 3.0)) * 0.36;
        }

        float trackAlpha = trackMask * 0.18;
        float activeAlpha = clamp(activeCore + ringGlow + dotMask + dotGlow, 0.0, 1.0);
        float maxA = max(trackAlpha, activeAlpha);
        float totalAlpha = clamp(maxA * baseColor.a, 0.0, 1.0);
        if (totalAlpha <= 0.002) discard;

        vec3 trackRgb = vec3(0.42);
        vec3 activeRgb = mix(baseColor.rgb, vec3(1.0), (activeCore * 0.22 + dotMask * 0.35));
        vec3 finalRgb = mix(trackRgb, activeRgb, clamp(activeAlpha / max(maxA, 0.001), 0.0, 1.0));

        fragColor = vec4(clamp(finalRgb, 0.0, 1.0), totalAlpha);
        return;
    }

    // =========================================================================
    // MODE 5: Seamless Borderless Pharos Liquid ArrayList Row
    //   paramA = frostTintStrength
    //   paramB = rightSheenStrength (> 0.001 in LIQUID_GLASS; 0.0 in FROST_GLASS)
    //   paramC = wavePhase01 (seamless screen-space flowing liquid across stacked rows!)
    // =========================================================================
    if (mode == 5) {
        vec2 q = abs(vLocalPos) - vHalfSize;
        float d = max(q.x, q.y);
        float mask = 1.0 - smoothstep(-0.35, 0.35, d);
        if (mask <= 0.002) discard;

        vec3 glassRgb;
        if (paramB > 0.001) {
            // Screen-continuous coordinates so stacked stepped rows flow as ONE unified liquid body!
            float phase = paramC * TWO_PI;
            vec3 field = pharosFluidField(gl_FragCoord.xy * 0.55, phase);
            vec2 fluidDir = normalize(vec3(-field.y * 12.0, -field.z * 12.0, 1.0)).xy;
            vec3 backdrop = sampleBackdropRefracted(vScreen, fluidDir, 0.0052 * paramB, 0.0010 * paramB);
            backdrop = boostFrostVibrance(backdrop, 1.10);

            glassRgb = mix(backdrop * 0.78 + vec3(0.030, 0.048, 0.076), baseColor.rgb, 0.24 * paramA);

            float caustic = exp(-pow(sin(gl_FragCoord.x * 0.018 + gl_FragCoord.y * 0.014 - phase + field.x), 2.0) * 9.0);
            glassRgb += vec3(0.78, 0.90, 1.0) * caustic * 0.14 * paramB;

            float distRight = max(vHalfSize.x - vLocalPos.x, 0.0);
            float distLeft = max(vLocalPos.x + vHalfSize.x, 0.0);
            float rightMeniscus = exp(-distRight * (1.0 / 4.6)) * (0.78 + 0.22 * sin(gl_FragCoord.y * 0.045 - phase * 2.0));
            float leftMeniscus = exp(-distLeft * (1.0 / 3.2)) * 0.45;
            glassRgb += vec3(0.88, 0.95, 1.0) * (rightMeniscus * 0.24 + leftMeniscus * 0.12) * paramB;
        } else {
            vec3 backdrop = texture(Sampler0, clamp(vScreen, 0.001, 0.999)).rgb;
            backdrop = boostFrostVibrance(backdrop, 1.06);
            glassRgb = mix(backdrop * 0.88, baseColor.rgb, 0.26 * paramA);
        }

        glassRgb += vec3(frostMicroGrain(gl_FragCoord.xy) * 0.008);

        float outAlpha = clamp(mask * baseColor.a, 0.0, 1.0);
        if (outAlpha <= 0.002) discard;
        fragColor = vec4(clamp(glassRgb, 0.0, 1.0), outAlpha);
        return;
    }

    discard;
}
