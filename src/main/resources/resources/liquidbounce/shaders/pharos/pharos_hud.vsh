#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;       // Center-relative local position in GUI px
layout(location = 2) in vec4 Color;     // Primary tint / glow / accent color
layout(location = 3) in ivec2 UV1;      // (round(width * 8), round(height * 8))
layout(location = 4) in ivec2 UV2;      // x: (radius7b << 8) | paramA8b, y: (paramB7b << 8) | paramC8b
layout(location = 5) in float LineWidth;// 0: Shadow, 1: LiquidGlassWave, 2: DarkFrostedGlass, 3: TravelingCornerArc, 4: GlowingRing

layout(location = 0) out vec2 vLocalPos;
layout(location = 1) out vec4 vColor;
layout(location = 2) flat out vec2 vHalfSize;
layout(location = 3) flat out vec4 vParams;   // x: radius, y: paramA (0..1), z: paramB (0..1), w: paramC (0..1)
layout(location = 4) out vec2 vScreen;
layout(location = 5) flat out float vMode;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

    vec2 size = vec2(UV1) * 0.125;
    vec2 halfSize = size * 0.5;
    float maxR = min(halfSize.x, halfSize.y);

    float radius = min(float((UV2.x >> 8) & 127) * 0.5, maxR);
    float paramA = float(UV2.x & 255) / 255.0;
    float paramB = float((UV2.y >> 8) & 127) / 127.0;
    float paramC = float(UV2.y & 255) / 255.0;

    vLocalPos = UV0;
    vColor = Color;
    vHalfSize = halfSize;
    vParams = vec4(radius, paramA, paramB, paramC);
    vMode = LineWidth;

    vec2 ndc = gl_Position.xy / max(abs(gl_Position.w), 1e-6);
    vScreen = vec2(ndc.x * 0.5 + 0.5, ndc.y * 0.5 + 0.5);
}
