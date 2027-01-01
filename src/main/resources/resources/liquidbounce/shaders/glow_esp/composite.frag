#version 330
#extension GL_ARB_separate_shader_objects : require

// GlowESP Pass 4: Full-resolution outward composite with immediate empty-pixel early-out
// and crisp pixel-exact full-resolution silhouette cutout.

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D blurTex;
uniform sampler2D outlineTex;
uniform sampler2D depthTex;

layout(std140) uniform GlowEspData {
    vec4 uEffect; // x = invSrcW, y = invSrcH, z = strength, w = handFlag (1 = held item)
    vec4 uColor;  // rgba = chosen glow/shadow color
    vec4 uDir;    // z = shadowMode (1 = dark shadow, 0 = additive glow), w = kernelGain
    vec4 uPairs0;
    vec4 uPairs1;
    vec4 uPairs2; // z = kernelPower
};

const vec3 RESERVED_KEY = vec3(3.0, 249.0, 7.0) / 255.0;
const vec3 KEY_EPS = vec3(1.1 / 255.0);

float safePow(float base, float expVal) {
    return base > 1e-6 ? pow(base, expVal) : 0.0;
}

float centerMask(vec2 uv) {
    vec4 c = textureLod(outlineTex, uv, 0.0);
    if (uEffect.w > 0.5) {
        float depth = textureLod(depthTex, uv, 0.0).r;
        return max(c.a, step(1e-8, depth)) * uColor.a;
    }
    bool tagged = c.a > 0.001 && all(lessThan(abs(c.rgb - RESERVED_KEY), KEY_EPS));
    return tagged ? c.a * uColor.a : 0.0;
}

void main() {
    // Reject ~95%+ empty pixels using 1 single half-res bilinear read (never touches full-res textures!)
    float blurVal = textureLod(blurTex, texCoord0, 0.0).r;
    if (blurVal <= 0.0012 || uEffect.z <= 0.0 || uColor.a <= 0.001) {
        discard;
    }

    // Pixel-exact full-resolution silhouette cutout: only the soft outward field is rendered.
    if (centerMask(texCoord0) > 0.01) {
        discard;
    }

    float curved = safePow(blurVal, uPairs2.z) * uDir.w;
    float amount = clamp(curved * uColor.a * uEffect.z, 0.0, 1.0);
    if (amount < 0.001) {
        discard;
    }

    if (uDir.z > 0.5) {
        fragColor = vec4(0.0, 0.0, 0.0, amount * 0.65);
    } else {
        fragColor = vec4(uColor.rgb * amount, 0.0);
    }
}
