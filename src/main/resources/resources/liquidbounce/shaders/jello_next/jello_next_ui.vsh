#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;       // Center-relative local position in GUI px
layout(location = 2) in vec4 Color;     // Primary tint / shadow / smokeA + alpha
layout(location = 3) in ivec2 UV1;      // (round(width * 8), round(height * 8))
layout(location = 4) in ivec2 UV2;      // Mode 0..2: packed params; Fluid (LineWidth>=10): x=smokeC RGB555, y=packed(radius7b, style3b, textSafe1b, seed4b)
layout(location = 5) in float LineWidth;// 0=Shadow, 1=Bloom, 2=AcrylicGlass, >=10.0 => Fluid (10.0 + timeSec)

layout(location = 0) out vec2 vLocalPos;
layout(location = 1) out vec4 vColor;
layout(location = 2) flat out vec2 vHalfSize;
layout(location = 3) flat out vec4 vParams;
layout(location = 4) out vec2 vScreen;
layout(location = 5) flat out float vMode;
layout(location = 6) flat out vec3 vSmokeB;
layout(location = 7) flat out vec3 vSmokeC;

vec3 unpackRgb555(int v) {
    float r = float((v >> 10) & 31) / 31.0;
    float g = float((v >> 5) & 31) / 31.0;
    float b = float(v & 31) / 31.0;
    return vec3(r, g, b);
}

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

    vec2 size = vec2(UV1) * 0.125;
    vec2 halfSize = size * 0.5;
    float maxR = min(halfSize.x, halfSize.y);

    vLocalPos = UV0;
    vColor = Color;
    vHalfSize = halfSize;

    if (LineWidth >= 9.5) {
        vMode = 3.0;
        int meta = UV2.y;
        float radius = min(float((meta >> 8) & 127) * 0.5, maxR);
        float style = float((meta >> 5) & 7);
        int textSafe = (meta >> 4) & 1;
        float seed01 = float(meta & 15) / 15.0;
        float t = (LineWidth - 10.0) * 0.72;
        vParams = vec4(radius, style, t, seed01);

        vec3 colC = unpackRgb555(UV2.x);
        vec3 colB = clamp(mix(Color.rgb, colC, 0.55) * 1.14, vec3(0.002), vec3(1.0));
        if (textSafe == 1) {
            colB.x = -max(0.002, colB.x);
        }
        vSmokeB = colB;
        vSmokeC = colC;
    } else {
        vMode = LineWidth;
        float radius = min(float((UV2.x >> 8) & 127) * 0.5, maxR);
        float paramA = float(UV2.x & 255) / 255.0;
        float paramB = float((UV2.y >> 8) & 127) / 127.0;
        float paramC = float(UV2.y & 255) / 255.0;
        vParams = vec4(radius, paramA, paramB, paramC);
        vSmokeB = Color.rgb;
        vSmokeC = Color.rgb;
    }

    vec2 ndc = gl_Position.xy / max(abs(gl_Position.w), 1e-6);
    vScreen = vec2(ndc.x * 0.5 + 0.5, ndc.y * 0.5 + 0.5);
}
