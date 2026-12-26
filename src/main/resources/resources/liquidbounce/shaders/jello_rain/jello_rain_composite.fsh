#version 330
#extension GL_ARB_separate_shader_objects : require

// Exact bilateral depth-aware composite of half-resolution Jello-Next rain reflections over scene color.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D SceneSampler;
uniform sampler2D ReflectionSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform JelloRainCompData {
    vec4 uParams; // xy = 1/halfSize, z = proj[2][2], w = proj[3][2]
    vec4 uClip;   // x = clipZScale, y = clipZBias, z = reversedZ, w = mixStrength
};

bool isSkyDepth(float d) {
    return (uClip.z > 0.5) ? (d <= 0.00001) : (d >= 0.99999);
}

float eyeDepth(float d) {
    if (isSkyDepth(d)) return 100000.0;
    float zNdc = d * uClip.x + uClip.y;
    float denom = zNdc + uParams.z;
    if (abs(denom) < 1e-6) return 100000.0;
    float dist = uParams.w / denom;
    return dist > 0.0 ? dist : 100000.0;
}

void main() {
    vec3 scene = textureLod(SceneSampler, texCoord, 0.0).rgb;
    float centerRaw = textureLod(DepthSampler, texCoord, 0.0).r;
    if (isSkyDepth(centerRaw)) {
        fragColor = vec4(scene, 1.0);
        return;
    }

    float centerEye = eyeDepth(centerRaw);
    vec2 halfTexel = uParams.xy;
    vec2 pos = texCoord / halfTexel - 0.5;
    vec2 base = floor(pos);
    vec2 f = pos - base;

    vec4 accum = vec4(0.0);
    float totalW = 0.0;
    for (int dy = 0; dy <= 1; dy++) {
        for (int dx = 0; dx <= 1; dx++) {
            vec2 suv = clamp((base + vec2(float(dx), float(dy)) + 0.5) * halfTexel, vec2(0.0), vec2(1.0));
            float bw = (dx == 0 ? 1.0 - f.x : f.x) * (dy == 0 ? 1.0 - f.y : f.y);
            float sampleEye = eyeDepth(textureLod(DepthSampler, suv, 0.0).r);
            float depthDiff = abs(sampleEye - centerEye);
            float depthW = exp(-depthDiff * 1.8);
            float w = bw * max(0.001, depthW);
            accum += textureLod(ReflectionSampler, suv, 0.0) * w;
            totalW += w;
        }
    }

    vec4 refl = totalW > 0.0 ? (accum / totalW) : vec4(0.0);
    float a = clamp(refl.a * uClip.w, 0.0, 0.92);
    vec3 outRgb = scene * (1.0 - a) + refl.rgb * uClip.w;
    fragColor = vec4(clamp(outRgb, 0.0, 1.0), 1.0);
}
