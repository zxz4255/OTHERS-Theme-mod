#version 330
#extension GL_ARB_separate_shader_objects : require

// Global World Blocks & Entities Low-Saturation Monochrome / Black-and-White Coverage Shader.
// - Covers all world terrain blocks, block entities, and world entities in a cohesive
//   low-saturation black-and-white palette with panchromatic luminance separation.
// - Depth-aware micro-clarity & silhouette edge relief keep entities and block details
//   crisp and dimensional even at ultra-low / zero saturation.
// - Distance monochrome horizon wash eliminates residual biome fog tint in far chunks.
// - Safe for Desktop OpenGL 4, Vulkan, Zink, MobileGLues, and PojavLauncher:
//   no textureLod, no texelFetch, no ivec2, no dynamic uniform array indexing.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform MonochromeWorldData {
    vec4 uTexelAndCoverage; // xy = 1.0 / resolution, z = coverage (0..1), w = saturation (0..0.5)
    vec4 uToneParams;       // x = contrast, y = brightness, z = clarity, w = distanceWash
    vec4 uDepthProj;        // x = clipZScale, y = clipZBias, z = reversedZ (>0.5), w = proj[2][2]
    vec4 uExtra;            // x = proj[3][2], y = skyCoverage (0..1), z = farRangeBlocks, w = vignette
    vec4 uShadowCol;        // rgb = shadow monochrome tint, w = shadowToeLift
    vec4 uHighlightCol;     // rgb = highlight monochrome tint, w = midtoneBalance
};

bool isSkyDepth(float d) {
    return (uDepthProj.z > 0.5) ? (d <= 1e-6) : (d >= 0.999999);
}

float linearViewDistance(float d) {
    if (isSkyDepth(d)) {
        return 100000.0;
    }
    float zNdc = d * uDepthProj.x + uDepthProj.y;
    float denom = zNdc + uDepthProj.w;
    if (abs(denom) < 1e-7) {
        return 100000.0;
    }
    float dist = uExtra.x / denom;
    return dist > 0.0 ? dist : 100000.0;
}

float panchromaticLuma(vec3 rgb) {
    // Silver-halide panchromatic weights: separates grass/foliage, stone, oak, water, and entity skins cleanly.
    return dot(rgb, vec3(0.235, 0.655, 0.110));
}

void main() {
    vec3 scene = texture(SceneSampler, texCoord).rgb;
    float centerDepth = texture(DepthSampler, texCoord).x;
    bool sky = isSkyDepth(centerDepth);

    float baseCoverage = clamp(uTexelAndCoverage.z, 0.0, 1.0);
    float pixelCoverage = sky ? (baseCoverage * clamp(uExtra.y, 0.0, 1.0)) : baseCoverage;
    if (pixelCoverage <= 0.001) {
        fragColor = vec4(scene, 1.0);
        return;
    }

    vec2 tx = uTexelAndCoverage.xy;
    float luma = panchromaticLuma(scene);

    // 1. Local micro-clarity & depth-discontinuity relief for world entities and block edges:
    float clarity = clamp(uToneParams.z, 0.0, 1.2);
    float highPass = 0.0;
    float edgeRelief = 0.0;

    float distC = linearViewDistance(centerDepth);

    if (!sky && clarity > 0.005) {
        vec2 uvR = clamp(texCoord + vec2( tx.x, 0.0), vec2(0.0), vec2(1.0));
        vec2 uvL = clamp(texCoord + vec2(-tx.x, 0.0), vec2(0.0), vec2(1.0));
        vec2 uvU = clamp(texCoord + vec2(0.0,  tx.y), vec2(0.0), vec2(1.0));
        vec2 uvD = clamp(texCoord + vec2(0.0, -tx.y), vec2(0.0), vec2(1.0));

        float lR = panchromaticLuma(texture(SceneSampler, uvR).rgb);
        float lL = panchromaticLuma(texture(SceneSampler, uvL).rgb);
        float lU = panchromaticLuma(texture(SceneSampler, uvU).rgb);
        float lD = panchromaticLuma(texture(SceneSampler, uvD).rgb);
        float avgLuma = 0.25 * (lR + lL + lU + lD);
        highPass = (luma - avgLuma) * (clarity * 0.72);

        float dR = linearViewDistance(texture(DepthSampler, uvR).x);
        float dL = linearViewDistance(texture(DepthSampler, uvL).x);
        float dU = linearViewDistance(texture(DepthSampler, uvU).x);
        float dD = linearViewDistance(texture(DepthSampler, uvD).x);

        float maxJump = max(max(abs(distC - dR), abs(distC - dL)), max(abs(distC - dU), abs(distC - dD)));
        float relJump = clamp((maxJump / max(distC, 1.25)) - 0.09, 0.0, 1.0);
        float avgDist = 0.25 * (min(dR, 512.0) + min(dL, 512.0) + min(dU, 512.0) + min(dD, 512.0));

        // Foreground entities/blocks get a crisp silver contour lift; background behind them gets subtle charcoal depth:
        float fgSign = (distC < avgDist) ? 1.0 : -0.75;
        edgeRelief = fgSign * relJump * clarity * 0.065;
    }

    // 2. Exposure brightness + filmic S-curve contrast with soft toe & highlight shoulder:
    float v = clamp(luma + highPass + edgeRelief + uToneParams.y, 0.0, 1.0);
    float contrast = max(uToneParams.x, 0.2);
    float pivot = 0.47;
    float contrasted = clamp((v - pivot) * contrast + pivot, 0.0, 1.0);
    float sCurve = contrasted * contrasted * (3.0 - 2.0 * contrasted);
    float curved = mix(contrasted, sCurve, clamp((contrast - 0.90) * 0.44, 0.0, 0.48));

    // Gentle shadow toe lift prevents cave & dark-oak textures from crushing into featureless black:
    curved = mix(uShadowCol.w, 1.0, curved);

    // 3. Three-stop Black-and-White tone coverage (Charcoal Shadow -> Neutral Slate-Ash Midtone -> Chalk/Silver Highlight):
    vec3 midToneCol = mix(uShadowCol.rgb, uHighlightCol.rgb, clamp(uHighlightCol.w, 0.25, 0.75));
    vec3 bwTone = mix(uShadowCol.rgb, midToneCol, smoothstep(0.0, 0.52, curved));
    bwTone = mix(bwTone, uHighlightCol.rgb, smoothstep(0.48, 1.0, curved));

    // 4. Low-saturation residual hue integration:
    // Shadows and highlights stay pure monochrome charcoal/white; midtones retain ultra-subtle controlled chroma.
    float sat = clamp(uTexelAndCoverage.w, 0.0, 0.65);
    vec3 chromaDelta = scene - vec3(luma);
    float midMask = 4.0 * curved * (1.0 - curved);
    vec3 graded = clamp(bwTone + chromaDelta * (sat * (0.30 + 0.70 * midMask)), 0.0, 1.0);

    // 5. Distance monochrome atmospheric wash on far blocks & entities (neutralizes biome fog color):
    if (!sky && uToneParams.w > 0.001) {
        float farRange = max(uExtra.z, 24.0);
        float distFactor = smoothstep(0.16 * farRange, 0.92 * farRange, distC);
        vec3 horizonMono = mix(midToneCol, uHighlightCol.rgb, 0.42);
        graded = mix(graded, horizonMono, clamp(distFactor * uToneParams.w * 0.68, 0.0, 0.78));
    }

    // 6. Optional subtle optical corner framing vignette in monochrome space:
    if (uExtra.w > 0.001) {
        vec2 q = texCoord * 2.0 - 1.0;
        float vig = 1.0 - clamp(dot(q, q) * 0.22 * uExtra.w, 0.0, 0.38);
        graded = mix(uShadowCol.rgb * 0.65, graded, vig);
    }

    vec3 finalRgb = mix(scene, graded, pixelCoverage);
    fragColor = vec4(clamp(finalRgb, 0.0, 1.0), 1.0);
}
