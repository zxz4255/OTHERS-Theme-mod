#version 330
#extension GL_ARB_separate_shader_objects : require

// Full-Resolution Depth-Aware Bilateral Upsample & Premultiplied Wet-Ground Composite
// Smooths half-resolution SSR reflections cleanly across flat puddles while preserving razor-sharp
// edges around players, feet, fences, walls, and foliage.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D DepthSampler;
uniform sampler2D ReflectionSampler;

layout(std140) uniform RainReflectionCompositeData {
    vec4 uInvResAndBlur;   // xy = invHalfRes (1/hw, 1/hh), z = blurRadiusPx, w = intensity
    vec4 uDepthParams;     // x = near, y = far, z = reversedZ (1/0), w = depthRejectScale
    vec4 uCompositeParams; // x = wetDarkenStrength, y = edgeThreshold, z = skyBoost, w = unused
    vec4 uTint;            // rgb = subtle cool rain tint, a = reserved
};

float linearizeDepth(float d) {
    float near = max(uDepthParams.x, 0.01);
    float far = max(uDepthParams.y, near + 1.0);
    if (uDepthParams.z > 0.5) {
        // Reversed-Z [1..0] perspective depth linearization
        float denom = max(d * (far - near) + near, 1.0e-5);
        return (near * far) / denom;
    }
    float z = d * 2.0 - 1.0;
    float denom = max(far + near - z * (far - near), 1.0e-5);
    return (2.0 * near * far) / denom;
}

void main() {
    float centerRaw = texture(DepthSampler, texCoord).r;
    bool isSky = (uDepthParams.z > 0.5) ? (centerRaw <= 1.0e-5) : (centerRaw >= 0.99999);
    if (isSky) {
        fragColor = vec4(0.0);
        return;
    }

    float centerLin = linearizeDepth(centerRaw);
    vec2 stepUv = uInvResAndBlur.xy * max(uInvResAndBlur.z, 0.5);
    float depthScale = max(uDepthParams.w, 0.05);

    vec4 sum = vec4(0.0);
    float wSum = 0.0;

    // 9-tap separable-approximated bilateral cross + diagonal kernel
    const vec2 offsets[9] = vec2[9](
        vec2( 0.0,  0.0),
        vec2( 1.0,  0.0),
        vec2(-1.0,  0.0),
        vec2( 0.0,  1.0),
        vec2( 0.0, -1.0),
        vec2( 0.85,  0.85),
        vec2(-0.85,  0.85),
        vec2( 0.85, -0.85),
        vec2(-0.85, -0.85)
    );
    const float spatialW[9] = float[9](
        0.26, 0.13, 0.13, 0.13, 0.13, 0.055, 0.055, 0.055, 0.055
    );

    for (int i = 0; i < 9; i++) {
        vec2 suv = clamp(texCoord + offsets[i] * stepUv, vec2(0.001), vec2(0.999));
        float sRaw = texture(DepthSampler, suv).r;
        float sLin = linearizeDepth(sRaw);
        float relDiff = abs(sLin - centerLin) / max(centerLin * depthScale, 0.18);
        float depthW = exp(-(relDiff * relDiff) * 3.5);
        float w = spatialW[i] * depthW;
        sum += texture(ReflectionSampler, suv) * w;
        wSum += w;
    }

    vec4 refl = (wSum > 1.0e-4) ? (sum / wSum) : texture(ReflectionSampler, texCoord);
    float a = clamp(refl.a * uInvResAndBlur.w, 0.0, 0.88);
    if (a <= 0.004) {
        fragColor = vec4(0.0);
        return;
    }

    // Cool rainwater reflection tint (premultiplied alpha blend: ONE, ONE_MINUS_SRC_ALPHA)
    vec3 premulRgb = refl.rgb * uTint.rgb * uInvResAndBlur.w;
    // Slight realistic wet-ground luminance balance
    float maxLuma = max(a, 0.001);
    premulRgb = clamp(premulRgb, vec3(0.0), vec3(maxLuma * 1.45));
    fragColor = vec4(premulRgb, a);
}
