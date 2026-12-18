#version 330
#extension GL_ARB_separate_shader_objects : require

// True 3D World-Space Analytical Ellipsoid Mist Volume Proxy (Back-Face Hull).
// Zero 2D billboards, zero sprite textures, zero raymarching loops.

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(std140) uniform ClusteredMistVolumeData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uInvVp0;
    vec4 uInvVp1;
    vec4 uInvVp2;
    vec4 uInvVp3;
    vec4 uCamWorld;          // xyz = wrapped camera world pos, w = timeSec
    vec4 uFlowVec;           // xyz = 3D flow drift offset, w = flowSpeed
    vec4 uMistColorA;        // rgb = primary mist color, a = globalDensity
    vec4 uMistColorB;        // rgb = secondary mist color, a = turbulenceStrength
    vec4 uDepthParams;       // x = halfW, y = halfH, z = clipZScale, w = clipZBias
    vec4 uFlags;             // x = reversedZ (0/1), y = innerClearRadius, z = maxRange, w = lobeCount
    vec4 uLobeCenter[72];    // xyz = lobeCenterWorld - camPos, w = lobeOpacity
    vec4 uLobeInvRadii[72];  // xyz = 1.0 / lobeSemiAxes, w = phase + colorMix
};

flat out int vLobeIndex;
layout(location = 1) out vec3 vRelPos;

void main() {
    vLobeIndex = int(UV0.x + 0.5);
    vRelPos = Position;
    mat4 vp = mat4(uVp0, uVp1, uVp2, uVp3);
    gl_Position = vp * vec4(Position, 1.0);
}
