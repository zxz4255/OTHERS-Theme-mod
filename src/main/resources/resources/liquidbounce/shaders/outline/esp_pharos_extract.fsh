#version 330
#extension GL_ARB_separate_shader_objects : require

// Pharos ESP Highlight Glare Seed Extractor (Pass 1 -> 4-Level Dual-Kawase Dispersion Pyramid).
// Extracts silhouette rim, internal 3D limb/weapon contours, and soft body aura from outlineTex.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D outlineTex;

layout(std140) uniform EspPharosGlowData {
    vec4 uParams;    // x = invWidth, y = invHeight, z = fillAlpha, w = bloomStrength
    vec4 uRimColor;  // rgb = rim highlight color (#FFF4FF), a = outlineWidthPx
    vec4 uGlowColor; // rgb = soft dispersion color (#D092FF), a = internalEdgeStrength
};

void main() {
    vec2 px = uParams.xy;
    float widthPx = max(uRimColor.a, 1.0);
    vec4 center = texture(outlineTex, texCoord);

    vec4 cR = texture(outlineTex, texCoord + vec2( px.x * widthPx, 0.0));
    vec4 cL = texture(outlineTex, texCoord + vec2(-px.x * widthPx, 0.0));
    vec4 cU = texture(outlineTex, texCoord + vec2(0.0,  px.y * widthPx));
    vec4 cD = texture(outlineTex, texCoord + vec2(0.0, -px.y * widthPx));

    float dStep = widthPx * 0.72;
    vec4 cUR = texture(outlineTex, texCoord + vec2( px.x * dStep,  px.y * dStep));
    vec4 cUL = texture(outlineTex, texCoord + vec2(-px.x * dStep,  px.y * dStep));
    vec4 cDR = texture(outlineTex, texCoord + vec2( px.x * dStep, -px.y * dStep));
    vec4 cDL = texture(outlineTex, texCoord + vec2(-px.x * dStep, -px.y * dStep));

    if (center.a > 0.45) {
        float minCardA = min(min(cR.a, cL.a), min(cU.a, cD.a));
        float minDiagA = min(min(cUR.a, cUL.a), min(cDR.a, cDL.a));
        float innerRim = 1.0 - min(minCardA, minDiagA);

        // Internal 3D limb/torso/held-item edge detection inside the silhouette
        float interiorMask = smoothstep(0.65, 0.99, minCardA);
        float diffH = length(cR.rgb - cL.rgb);
        float diffV = length(cU.rgb - cD.rgb);
        float limbEdge = smoothstep(0.035, 0.22, max(diffH, diffV)) * interiorMask * uGlowColor.a;

        vec3 baseTint = mix(center.rgb, uGlowColor.rgb, 0.68);
        vec3 rimTint = mix(uGlowColor.rgb, uRimColor.rgb, 0.62);

        vec3 seedRgb = baseTint * 0.34 + rimTint * (innerRim * 0.96 + limbEdge * 0.56);
        float seedA = clamp(0.30 + innerRim * 0.70 + limbEdge * 0.40, 0.0, 1.0);
        fragColor = vec4(clamp(seedRgb, 0.0, 1.25), seedA);
    } else {
        float maxCardA = max(max(cR.a, cL.a), max(cU.a, cD.a));
        float maxDiagA = max(max(cUR.a, cUL.a), max(cDR.a, cDL.a));
        float outerProximity = max(maxCardA, maxDiagA * 0.88);
        if (outerProximity <= 0.02) {
            fragColor = vec4(0.0);
            return;
        }
        vec3 accumRgb = cR.rgb * cR.a + cL.rgb * cL.a + cU.rgb * cU.a + cD.rgb * cD.a
                      + (cUR.rgb * cUR.a + cUL.rgb * cUL.a + cDR.rgb * cDR.a + cDL.rgb * cDL.a) * 0.7;
        float accumW = cR.a + cL.a + cU.a + cD.a + (cUR.a + cUL.a + cDR.a + cDL.a) * 0.7;
        vec3 entityRgb = (accumW > 1.0e-4) ? (accumRgb / accumW) : uGlowColor.rgb;
        vec3 edgeTint = mix(mix(entityRgb, uGlowColor.rgb, 0.65), uRimColor.rgb, 0.58);
        float edgeW = smoothstep(0.02, 0.85, outerProximity);
        fragColor = vec4(edgeTint * (edgeW * 0.95), edgeW * 0.90);
    }
}
