#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;   // Projected 3D vertex in GUI coordinates (sx, sy, 0)
layout(location = 1) in vec2 UV0;        // Perspective-predivided (u / depthW, v / depthW)
layout(location = 2) in vec4 Color;      // r: wMidnight, g: wIris, b: nocturneOrState, a: masterAlpha
layout(location = 3) in ivec2 UV1;       // x: timeTicks (t = x / 60.0), y: mode (bits 0..2) | fxMask
layout(location = 4) in ivec2 UV2;       // x: (tiltX_u8 << 8) | tiltY_u8, y: unfurl (+1..10000) / portal (-1..-10000)
layout(location = 5) in float LineWidth; // 1.0 / depthW for hardware perspective-correct interpolation

layout(location = 0) out vec2 vUvOverW;
layout(location = 1) out vec4 vColor;
layout(location = 2) flat out ivec2 vParams1;
layout(location = 3) flat out ivec2 vParams2;
layout(location = 4) out float vInvW;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    vUvOverW = UV0;
    vColor = Color;
    vParams1 = UV1;
    vParams2 = UV2;
    vInvW = LineWidth;
}
