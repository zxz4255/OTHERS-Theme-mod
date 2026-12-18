#version 330
#extension GL_ARB_separate_shader_objects : require

// Velocity-stretched 3D glowing capsule spark vertex shader for video5.mp4 Hit Particles.
// UV0: x in [-1..1] across width, y in [-halfAspect..+halfAspect] along capsule axis.
// Color: rgb = tint color, a = alpha * coreIntensity (with halfAspect packed via floor(UV0.y)/scale or separate encoding).

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(std140) uniform AstronautHitData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uHitStyle; // x = coreGain, y = haloGain, z = haloExponent, w = unused
};

layout(location = 0) out vec2 vLocal;
layout(location = 1) out float vHalfLen;
layout(location = 2) out vec4 vColor;

void main() {
    mat4 vp = mat4(uVp0, uVp1, uVp2, uVp3);
    gl_Position = vp * vec4(Position, 1.0);

    // UV0.x encodes signed X * (1000 + round(halfLen * 100))? Even cleaner:
    // UV0.x is in [-1, 1]; abs(UV0.y) at vertices equals (1.0 + halfLen), sign(UV0.y) is [-1, +1]!
    float totalHalfY = max(abs(UV0.y), 1.0);
    float halfSeg = max(totalHalfY - 1.0, 0.0);
    vLocal = vec2(UV0.x, UV0.y);
    vHalfLen = halfSeg;
    vColor = Color;
}
