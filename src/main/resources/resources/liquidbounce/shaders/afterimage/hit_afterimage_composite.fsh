#version 330
#extension GL_ARB_separate_shader_objects : require

// HitAfterimage Composite Fragment Shader (supports both classic NeoRaven & `pharos1.mp4` Holographic Glare!).
// - Reversed-Z hardware occlusion (`sceneD > layerDepth + eps` -> wall in front -> occluded).
// - When `uColor.a > 1.05` (`PharosStyle = true`, `bodyFillRatio = uColor.a - 1.0`):
//   * Translucent pastel lavender-violet 3D frozen pose fill
//   * Crisp `#FFF4FF` outer silhouette contour + internal 3D limb/torso/armor depth edges
//   * Smooth 9-tap tent-filtered multi-shell soft highlight dispersion (`柔和高光散光`)!

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D coreTex;
uniform sampler2D coreDepth;
uniform sampler2D shellTex;
uniform sampler2D shellDepth;
uniform sampler2D sceneDepth;

layout(std140) uniform BlendData {
    vec4 uColor;
};

float sampleShellSmooth(vec2 uv, vec2 px, float sceneD, float eps) {
    const vec2 offs[9] = vec2[9](
        vec2( 0.0,  0.0),
        vec2( 1.5,  0.0), vec2(-1.5,  0.0), vec2( 0.0,  1.5), vec2( 0.0, -1.5),
        vec2( 2.2,  2.2), vec2(-2.2,  2.2), vec2( 2.2, -2.2), vec2(-2.2, -2.2)
    );
    const float weights[9] = float[9](0.24, 0.11, 0.11, 0.11, 0.11, 0.08, 0.08, 0.08, 0.08);

    float acc = 0.0;
    for (int i = 0; i < 9; i++) {
        vec2 sUv = clamp(uv + offs[i] * px, vec2(0.001), vec2(0.999));
        float sA = texture(shellTex, sUv).a;
        if (sA > 0.002) {
            float sD = texture(shellDepth, sUv).r;
            if (sceneD <= sD + eps) {
                acc += sA * weights[i];
            }
        }
    }
    return acc;
}

void main() {
    float sceneD = texture(sceneDepth, texCoord).r;
    float eps = 0.00015;
    bool pharosStyle = uColor.a > 1.05;

    if (!pharosStyle) {
        float coreAlpha = texture(coreTex, texCoord).a;
        if (coreAlpha > 0.004) {
            float coreD = texture(coreDepth, texCoord).r;
            if (sceneD > coreD + eps) {
                coreAlpha = 0.0;
            }
        }

        float shellAlpha = texture(shellTex, texCoord).a;
        if (shellAlpha > 0.004) {
            float shellD = texture(shellDepth, texCoord).r;
            if (sceneD > shellD + eps) {
                shellAlpha = 0.0;
            }
        }

        float alpha = (coreAlpha > 0.004) ? coreAlpha : shellAlpha;
        if (alpha <= 0.004) {
            discard;
        }
        fragColor = vec4(uColor.rgb, clamp(alpha * uColor.a, 0.0, 1.0));
        return;
    }

    // =========================================================================
    // `pharos1.mp4` Frozen 3D Pose Holographic Afterimage (`hit_seq_55s.jpg` & `hit_seq_69s.jpg`)
    // =========================================================================
    vec2 texSize = vec2(max(textureSize(coreTex, 0), ivec2(1)));
    vec2 px = 1.0 / texSize;
    float fillRatio = clamp(uColor.a - 1.0, 0.10, 0.85);

    float coreA = texture(coreTex, texCoord).a;
    float coreD = texture(coreDepth, texCoord).r;
    bool coreVisible = (coreA > 0.004) && (sceneD <= coreD + eps);

    float softShell = sampleShellSmooth(texCoord, px, sceneD, eps);
    float glareHalo = 1.0 - exp(-softShell * 2.35);

    vec3 rimWhite = vec3(1.0, 0.965, 1.0);
    vec3 glowLavender = mix(uColor.rgb, vec3(0.84, 0.62, 1.0), 0.35);

    if (coreVisible) {
        float aR = texture(coreTex, texCoord + vec2( px.x * 1.4, 0.0)).a;
        float aL = texture(coreTex, texCoord + vec2(-px.x * 1.4, 0.0)).a;
        float aU = texture(coreTex, texCoord + vec2(0.0,  px.y * 1.4)).a;
        float aD = texture(coreTex, texCoord + vec2(0.0, -px.y * 1.4)).a;
        float minNeighborA = min(min(aR, aL), min(aU, aD));
        float outerSilRim = clamp((coreA - minNeighborA) / max(coreA, 1.0e-4), 0.0, 1.0);

        // Internal 3D limb / torso / head / held-weapon depth contour detection!
        float dR = texture(coreDepth, texCoord + vec2( px.x, 0.0)).r;
        float dL = texture(coreDepth, texCoord + vec2(-px.x, 0.0)).r;
        float dU = texture(coreDepth, texCoord + vec2(0.0,  px.y)).r;
        float dD = texture(coreDepth, texCoord + vec2(0.0, -px.y)).r;
        float depthJump = max(abs(dR - dL), abs(dU - dD));
        float depthEdge = smoothstep(0.00025, 0.0018, depthJump) * step(0.01, minNeighborA);

        float contour = clamp(outerSilRim * 0.95 + depthEdge * 0.82, 0.0, 1.0);
        float outA = clamp(coreA * mix(fillRatio, 0.94, contour) + glareHalo * 0.22, 0.0, 0.96);
        vec3 outRgb = mix(glowLavender, rimWhite, clamp(contour * 0.88 + glareHalo * 0.25, 0.0, 1.0));
        fragColor = vec4(outRgb, outA);
    } else {
        if (glareHalo <= 0.004) {
            discard;
        }
        vec3 haloRgb = mix(glowLavender, rimWhite, clamp(glareHalo * 0.48, 0.0, 1.0));
        fragColor = vec4(haloRgb, clamp(glareHalo * 0.86, 0.0, 0.90));
    }
}
