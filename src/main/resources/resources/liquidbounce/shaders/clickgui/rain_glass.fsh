#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <liquidbounce:clickgui/glass_common.glsl>

layout(location = 0) in vec2 vLocalPos;
layout(location = 1) in vec4 vColor;
layout(location = 2) flat in vec2 vHalfSize;
layout(location = 3) flat in vec4 vRadii;
layout(location = 4) in vec2 vScreen;
layout(location = 5) flat in float vMode;
layout(location = 6) flat in vec4 vRainParams; // x: timeSec, y: rainDensity, z: layerOpacity, w: refraction
layout(location = 7) flat in float vDropScale;

layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0; // 4-pass Gaussian blurred frosted backdrop
uniform sampler2D Sampler1; // Native-resolution sharp world snapshot

vec3 rainHash13(float p) {
    vec3 p3 = fract(vec3(p) * vec3(0.1031, 0.11369, 0.13787));
    p3 += dot(p3, p3.yzx + 19.19);
    return fract(vec3(
        (p3.x + p3.y) * p3.z,
        (p3.x + p3.z) * p3.y,
        (p3.y + p3.z) * p3.x
    ));
}

float rainHash11(float t) {
    return fract(sin(t * 12345.564) * 7658.76);
}

float rainSaw(float b, float t) {
    return smoothstep(0.0, b, t) * smoothstep(1.0, b, t);
}

// Static circular condensation droplets adhering to cold frosted glass.
// Returns vec3(mask, normalX, normalY) in screen-down coordinates.
vec3 evalStaticDrops(vec2 uv, float t, float scale, float densityThresh, float rMin, float rMax, float densityGain) {
    vec2 su = uv * scale;
    vec2 id = floor(su);
    vec2 gv = fract(su) - 0.5;
    vec3 n = rainHash13(id.x * 107.45 + id.y * 3543.654);

    vec2 p = (n.xy - 0.5) * 0.68;
    vec2 diff = gv - p;
    diff.y *= 0.94;
    float d = length(diff);

    float sizeRand = fract(n.z * 17.31);
    float effThresh = clamp(densityThresh - (densityGain - 1.0) * 0.25, 0.0, 0.78);
    float presence = smoothstep(effThresh, effThresh + 0.52, fract(n.z * 31.7));
    float r = (rMin + (rMax - rMin) * sizeRand) * presence;
    float fade = rainSaw(0.04, fract(t * 0.14 + n.z));
    r *= (0.48 + 0.52 * fade);

    if (r <= 0.032 || d >= r) {
        return vec3(0.0);
    }

    float mask = smoothstep(r, r * 0.70, d);
    vec2 norm = (diff / r) * mask;
    return vec3(mask, norm);
}

// Sliding gravity-driven raindrops with organic wiggle, pear-shaped dome,
// soft vertical fog-wipe trail, and round trailing micro-droplets.
// Returns vec4(mask, normalX, normalY, fogTrail) in screen-down coordinates.
vec4 evalSlidingLayer(vec2 uv, float t, float cols, float rows, float dropRadiusUv, float densityGain) {
    float cellW = 1.0 / cols;
    float cellH = 1.0 / rows;

    float scroll = t * 0.085;
    float idx = floor(uv.x * cols);
    float colShift = rainHash11(idx);
    float uyShifted = uv.y - scroll + colShift * cellH;
    float idy = floor(uyShifted * rows);
    vec3 n = rainHash13(idx * 35.2 + idy * 2376.1);

    float stx = fract(uv.x * cols) - 0.5;
    float sty = fract(uyShifted * rows);

    // Organic horizontal wiggle as the drop glides downward across surface tension
    float x = (n.x - 0.5) * 0.52;
    float yWig = uv.y * 22.0 + n.z * 6.2831853;
    float wiggle = sin(yWig + sin(yWig));
    x += wiggle * (0.42 - abs(x)) * (n.z - 0.5) * 0.55;

    // Gravity stick-slip progression from top (0.10) to bottom (0.90) of the cell
    float ti = fract(t * 0.16 + n.z);
    float yPos = clamp(0.10 + 0.80 * (ti + 0.12 * sin(ti * 6.2831853 + sin(ti * 6.2831853) * 0.6)), 0.08, 0.92);

    // Isotropic UV-space distances (1:1 aspect ratio across all resolutions and panel sizes)
    float dxUv = (stx - x) * cellW;
    float dyUv = (sty - yPos) * cellH;

    // Subtle pear/teardrop silhouette: gently tapered upper tail, fuller lower belly
    float taper = 1.0 + clamp(-dyUv / max(dropRadiusUv * 2.0, 1e-4), -0.14, 0.36);
    vec2 td = vec2(dxUv * taper, dyUv / 1.24);
    float dUv = length(td);

    float actThresh = clamp(0.24 - (densityGain - 1.0) * 0.22, 0.02, 0.72);
    float dropActive = smoothstep(actThresh, actThresh + 0.45, fract(n.y * 29.3));
    float cellFade = smoothstep(0.08, 0.20, yPos) * smoothstep(0.92, 0.78, yPos);
    float rMain = dropRadiusUv * (0.74 + 0.56 * n.y) * dropActive * cellFade;

    float maskMain = 0.0;
    vec2 normMain = vec2(0.0);
    if (rMain > 0.0022 && dUv < rMain) {
        maskMain = smoothstep(rMain, rMain * 0.72, dUv);
        normMain = (td / rMain) * maskMain;
    }

    // Soft vertical fog-wipe trail ABOVE the sliding drop (sty < yPos in screen-down space)
    float trailFade = smoothstep(0.02, yPos, sty) * smoothstep(yPos + 0.012, yPos - 0.022, sty);
    float trailR = sqrt(max(trailFade, 0.0));
    float trailW = max(rMain * 1.18 * (0.45 + 0.55 * trailR), 1e-5);
    float fogTrail = smoothstep(trailW, trailW * 0.15, abs(dxUv)) * trailFade * dropActive * cellFade;

    // Round trailing micro-beads left behind along the wet track
    float subRows = 9.0;
    float subH = cellH / subRows;
    float tyId = floor(uv.y / subH);
    float tyLocal = (fract(uv.y / subH) - 0.5) * subH;
    float tn = rainHash11(idx * 91.7 + tyId * 13.37 + idy * 7.1);
    float trDx = dxUv + (tn - 0.5) * rMain * 0.45;
    float dTr = length(vec2(trDx, tyLocal));
    float rTr = (tn > 0.34)
        ? dropRadiusUv * (0.19 + 0.21 * fract(tn * 19.3)) * (0.45 + 0.55 * trailR) * dropActive * cellFade
        : 0.0;

    float maskTr = 0.0;
    vec2 normTr = vec2(0.0);
    if (rTr > 0.0013 && dTr < rTr && trailFade > 0.001) {
        maskTr = smoothstep(rTr, rTr * 0.64, dTr) * trailFade;
        normTr = (vec2(trDx, tyLocal) / rTr) * maskTr;
    }

    float outMask = max(maskMain, maskTr);
    vec2 outNorm = (maskMain >= maskTr) ? normMain : normTr;
    return vec4(outMask, outNorm, fogTrail);
}

void main() {
    vec2 p = vLocalPos;
    float rTL = vRadii.x;
    float rTR = vRadii.y;
    float rBR = vRadii.z;
    float rBL = vRadii.w;

    float dither = bayerDither4x4(gl_FragCoord.xy);

    // -------------------------------------------------------------------------
    // Pass 1: Soft elevation shadow (vMode < 0.0)
    // -------------------------------------------------------------------------
    if (vMode < 0.0) {
        float spread = max(-vMode, 0.5);
        float dBody = sdCssRoundedBox(p, vHalfSize, rTL, rTR, rBR, rBL);
        float dShifted = sdCssRoundedBox(p - vec2(0.0, spread * 0.24), vHalfSize, rTL, rTR, rBR, rBL);
        float shadow = evalGlassElevationShadow(dShifted, dBody, spread);
        float a = clamp(vColor.a * shadow + dither * (1.0 / 255.0), 0.0, 1.0);
        if (a <= 0.002) discard;
        fragColor = vec4(vColor.rgb, a) * ColorModulator;
        return;
    }

    // -------------------------------------------------------------------------
    // Pass 2: Delicate crisp translucent glass edge rim (vMode >= 100.0)
    // -------------------------------------------------------------------------
    if (vMode >= 100.0) {
        float rimWidth = max(vMode - 100.0, 0.4);
        vec3 sdfGrad = sdCssRoundedBoxGrad(p, vHalfSize, rTL, rTR, rBR, rBL);
        float d = sdfGrad.x;
        float aa = max(fwidth(d), 0.55);

        float outerMask = 1.0 - smoothstep(-aa * 0.5, aa * 0.5, d);
        float innerMask = smoothstep(-rimWidth - aa * 0.8, -rimWidth + aa * 0.45, d);
        float stroke = outerMask * innerMask;
        if (stroke <= 0.002) discard;

        // Gentle top-edge luminance lift matching frosted rain-glass panels
        vec2 n = sdfGrad.yz;
        float topLift = clamp(-n.y * 0.5 + 0.5, 0.0, 1.0);
        float rimIntensity = mix(0.62, 1.05, topLift);
        float a = clamp(vColor.a * stroke * rimIntensity, 0.0, 1.0);
        if (a <= 0.002) discard;

        vec3 col = mix(vColor.rgb, vec3(1.0), 0.28 * topLift);
        fragColor = vec4(col, a) * ColorModulator;
        return;
    }

    // -------------------------------------------------------------------------
    // Pass 3: Dual-texture Frosted Rain-on-Glass Body
    // -------------------------------------------------------------------------
    float d = sdCssRoundedBox(p, vHalfSize, rTL, rTR, rBR, rBL);
    float aa = max(fwidth(d), 0.55);
    float bodyAlpha = 1.0 - smoothstep(-aa * 0.5, aa * 0.5, d);
    if (bodyAlpha <= 0.002) discard;

    float timeSec = vRainParams.x;
    float rainDensity = vRainParams.y;
    float layerOpacity = vRainParams.z;
    float refractMult = vRainParams.w;
    float dropScale = vDropScale;

    // Screen-space isotropic coordinates (+Y points DOWNWARD) so droplets have
    // identical crisp physical size across Minimap, Scoreboard, Inventory, FastCraft, and ClickGUI.
    vec2 texRes = max(vec2(textureSize(Sampler1, 0)), vec2(1.0));
    float refH = texRes.y;
    vec2 rainUv = vec2(gl_FragCoord.x, refH - gl_FragCoord.y) / (refH * dropScale);

    // Evaluate 5 organic droplet layers (fine mist -> medium static -> medium sliding -> large sliding)
    vec3 s3 = evalStaticDrops(rainUv + vec2(9.17, 2.41), timeSec * 0.60 + 6.7, 92.0, 0.22, 0.12, 0.24, rainDensity);
    vec3 s2 = evalStaticDrops(rainUv + vec2(3.71, 8.13), timeSec * 0.80 + 2.3, 60.0, 0.10, 0.12, 0.27, rainDensity);
    vec3 s1 = evalStaticDrops(rainUv,                    timeSec,              36.0, 0.14, 0.11, 0.26, rainDensity);
    vec4 l2 = evalSlidingLayer(rainUv + vec2(4.37, 1.93), timeSec * 1.22 + 5.1, 16.0, 3.1, 0.0064, rainDensity);
    vec4 l1 = evalSlidingLayer(rainUv,                    timeSec,              11.0, 2.2, 0.0096, rainDensity);

    // Layer compositing (larger sliding raindrops sit cleanly over smaller static condensation)
    float dropMask = s3.x;
    vec2 dropNorm = s3.yz;

    float wS2 = smoothstep(0.05, 0.55, s2.x);
    dropNorm = mix(dropNorm, s2.yz, wS2);
    dropMask = max(dropMask, s2.x);

    float wS1 = smoothstep(0.05, 0.55, s1.x);
    dropNorm = mix(dropNorm, s1.yz, wS1);
    dropMask = max(dropMask, s1.x);

    float wL2 = smoothstep(0.05, 0.55, l2.x);
    dropNorm = mix(dropNorm, l2.yz, wL2);
    dropMask = max(dropMask, l2.x);

    float wL1 = smoothstep(0.05, 0.55, l1.x);
    dropNorm = mix(dropNorm, l1.yz, wL1);
    dropMask = max(dropMask, l1.x);

    // Scale droplet visibility gently if user lowers rainDensity below 0.35
    float densityFade = smoothstep(0.0, 0.30, rainDensity);
    dropMask *= densityFade;
    dropNorm *= densityFade;
    float wetTrail = clamp(max(l1.w, l2.w * 0.74), 0.0, 1.0) * densityFade;

    vec2 baseUv = clamp(vScreen, vec2(0.002), vec2(0.998));

    // Spherical convex water-lens refraction into the native-resolution sharp world snapshot (Sampler1).
    // Note: dropNorm.y is screen-down (+Y down), while OpenGL texture UV.y is screen-up (+Y up),
    // so convex inversion shifts UV by vec2(-dropNorm.x, +dropNorm.y).
    float refractPx = (refH * 0.044) * dropScale * clamp(refractMult, 0.0, 2.4);
    vec2 refrOffset = vec2(-dropNorm.x, dropNorm.y) * (refractPx / texRes);

    vec3 sharpCol;
    if (dropMask > 0.005 || wetTrail > 0.005) {
        vec2 uvR = clamp(baseUv + refrOffset * 1.05, vec2(0.002), vec2(0.998));
        vec2 uvG = clamp(baseUv + refrOffset,        vec2(0.002), vec2(0.998));
        vec2 uvB = clamp(baseUv + refrOffset * 0.95, vec2(0.002), vec2(0.998));
        sharpCol = vec3(
            texture(Sampler1, uvR).r,
            texture(Sampler1, uvG).g,
            texture(Sampler1, uvB).b
        );
    } else {
        sharpCol = vec3(0.0);
    }

    // Silky Gaussian frosted glass backdrop (Sampler0)
    vec3 blurCol = texture(Sampler0, baseUv).rgb;

    // Optical focus: droplets clear condensation 100% into sharp refracted glass lens;
    // wet wipe trails softly clear condensation fog behind sliding drops.
    float focus = clamp(max(dropMask, wetTrail * 0.48), 0.0, 1.0);
    vec3 glass = mix(blurCol, sharpCol, focus);

    // Apply card's cool-neutral frosted tint (stronger on frosted mist, minimal inside crystal-clear water beads)
    float tintAlpha = clamp(vColor.a, 0.0, 0.88) * (1.0 - dropMask * 0.82) * (1.0 - wetTrail * 0.22);
    glass = mix(glass, vColor.rgb, tintAlpha);

    // Physical water meniscus lighting (subtle dark upper TIR rim + warm lower caustic crescent + pinpoint glint)
    if (dropMask > 0.005) {
        float rNorm = clamp(length(dropNorm), 0.0, 1.0);
        float nz = sqrt(max(1.0 - rNorm * rNorm, 0.02));

        float rim = pow(rNorm, 2.0) * dropMask;
        float topShade = clamp(-dropNorm.y * 0.72 + 0.32, 0.0, 1.0) * rim;
        float botCaustic = clamp(dropNorm.y * 0.95 - 0.08, 0.0, 1.0) * pow(rNorm, 1.3) * dropMask;

        vec3 lightDir = normalize(vec3(-0.32, -0.58, 0.75));
        float spec = pow(max(dot(vec3(dropNorm, nz), lightDir), 0.0), 38.0) * dropMask;

        glass *= (1.0 - topShade * 0.45);
        glass += (glass * 0.32 + vec3(0.13)) * (botCaustic * 0.52);
        glass += vec3(0.96, 0.98, 1.0) * (spec * 0.34);
    }

    // Subtle darkening along wet wipe trails (replicates damp track contrast on frosted glass)
    glass *= (1.0 - wetTrail * 0.13 * (1.0 - dropMask));

    // Subtle micro-dither to prevent 8-bit gradient banding on calm frosted regions
    glass += vec3(dither * (1.0 / 255.0));

    float outAlpha = clamp(bodyAlpha * layerOpacity, 0.0, 1.0);
    fragColor = vec4(clamp(glass, 0.0, 1.0), outAlpha) * ColorModulator;
}
