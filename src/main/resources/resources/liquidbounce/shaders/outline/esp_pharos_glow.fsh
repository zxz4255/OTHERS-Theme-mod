#version 330
#extension GL_ARB_separate_shader_objects : require

// Pharos ESP Soft Highlight Glare Composite (`pharos1.mp4` 100% Match):
// - Translucent pastel lavender-white holographic fill (`fillAlpha`)
// - Razor-clean `#FFF4FF` silhouette contour + internal 3D limb/sword contour highlights
// - 4-Level Dual-Kawase Soft Highlight Dispersion (`nearBloomTex` + `wideBloomTex`) with
//   silky optical shoulder `1.0 - exp(-x)` and Sub-LSB IGN dither (zero banding).
// Output is premultiplied RGBA blended with (ONE, ONE_MINUS_SRC_ALPHA).

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D outlineTex;
uniform sampler2D nearBloomTex;
uniform sampler2D wideBloomTex;

layout(std140) uniform EspPharosGlowData {
    vec4 uParams;    // x = invWidth, y = invHeight, z = fillAlpha, w = bloomStrength
    vec4 uRimColor;  // rgb = rim highlight color (#FFF4FF), a = outlineWidthPx
    vec4 uGlowColor; // rgb = soft dispersion color (#D092FF), a = internalEdgeStrength
};

float ignDither(vec2 pix) {
    return fract(52.9829189 * fract(dot(pix, vec2(0.06711056, 0.00583715)))) - 0.5;
}

void main() {
    vec2 px = uParams.xy;
    float fillAlpha = clamp(uParams.z, 0.0, 0.92);
    float bloomStrength = max(uParams.w, 0.0);
    float widthPx = max(uRimColor.a, 1.0);

    vec4 center = texture(outlineTex, texCoord);
    vec3 nearGlare = texture(nearBloomTex, texCoord).rgb;
    vec3 wideGlare = texture(wideBloomTex, texCoord).rgb;

    // Multi-scale Dual-Kawase Soft Highlight Dispersion (`柔和高光散光`)
    vec3 rawGlare = (nearGlare * 0.72 + wideGlare * 1.18) * bloomStrength;
    vec3 softGlare = vec3(1.0) - exp(-max(rawGlare, vec3(0.0)) * 1.28);

    vec4 cR = texture(outlineTex, texCoord + vec2( px.x * widthPx, 0.0));
    vec4 cL = texture(outlineTex, texCoord + vec2(-px.x * widthPx, 0.0));
    vec4 cU = texture(outlineTex, texCoord + vec2(0.0,  px.y * widthPx));
    vec4 cD = texture(outlineTex, texCoord + vec2(0.0, -px.y * widthPx));

    float dStep = widthPx * 0.72;
    vec4 cUR = texture(outlineTex, texCoord + vec2( px.x * dStep,  px.y * dStep));
    vec4 cUL = texture(outlineTex, texCoord + vec2(-px.x * dStep,  px.y * dStep));
    vec4 cDR = texture(outlineTex, texCoord + vec2( px.x * dStep, -px.y * dStep));
    vec4 cDL = texture(outlineTex, texCoord + vec2(-px.x * dStep, -px.y * dStep));

    vec3 outPremul = vec3(0.0);
    float outAlpha = 0.0;

    if (center.a > 0.45) {
        float minCardA = min(min(cR.a, cL.a), min(cU.a, cD.a));
        float minDiagA = min(min(cUR.a, cUL.a), min(cDR.a, cDL.a));
        float innerRim = 1.0 - min(minCardA, minDiagA);

        float interiorMask = smoothstep(0.65, 0.99, minCardA);
        float limbDiff = max(length(cR.rgb - cL.rgb), length(cU.rgb - cD.rgb));
        float limbContour = smoothstep(0.032, 0.20, limbDiff) * interiorMask * uGlowColor.a;

        vec3 bodyColor = mix(center.rgb, mix(uGlowColor.rgb, uRimColor.rgb, 0.42), 0.58);
        float contourBoost = clamp(innerRim * 0.78 + limbContour * 0.68, 0.0, 1.0);

        outAlpha = clamp(mix(fillAlpha, 0.88, contourBoost), 0.0, 0.94);
        vec3 surfaceRgb = mix(bodyColor, uRimColor.rgb, clamp(innerRim * 0.82 + limbContour * 0.72, 0.0, 1.0));

        // Combine holographic body + soft highlight internal sheen
        outPremul = surfaceRgb * outAlpha + softGlare * (0.46 * (1.0 - outAlpha * 0.45));
    } else {
        float maxCardA = max(max(cR.a, cL.a), max(cU.a, cD.a));
        float maxDiagA = max(max(cUR.a, cUL.a), max(cDR.a, cDL.a));
        float edgeMask = smoothstep(0.06, 0.88, max(maxCardA, maxDiagA * 0.86));

        vec3 contourColor = mix(uGlowColor.rgb, uRimColor.rgb, 0.84);
        float contourAlpha = edgeMask * 0.92;

        // Outside the anti-aliased contour, outAlpha -> 0 so softGlare adds purely as optical dispersion!
        outAlpha = contourAlpha;
        outPremul = contourColor * contourAlpha + softGlare * (1.0 - contourAlpha * 0.55);
    }

    float dither = ignDither(gl_FragCoord.xy) * (0.65 / 255.0);
    outPremul = max(outPremul + vec3(dither), vec3(0.0));

    if (max(max(outPremul.r, outPremul.g), max(outPremul.b, outAlpha)) < 0.0012) {
        discard;
    }

    fragColor = vec4(outPremul, outAlpha);
}
