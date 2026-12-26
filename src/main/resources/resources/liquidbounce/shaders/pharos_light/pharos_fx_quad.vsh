#version 330
#extension GL_ARB_separate_shader_objects : require

// Pharos 3D World FX Quad Vertex Shader (`pharos1.mp4` Unified Soft Highlight Glare Engine).
// Analytical modes encoded via UV0.x band (100% interpolation-safe):
//   UV0.x in [ -1..1 ] -> Mode 0: Tilted Rounded-Corner 4-Bracket Target Reticle (`[ ]`)
//   UV0.x in [  3..5 ] -> Mode 1: Soft-Core Luminous Hit Mote / Micro-Glint
//   UV0.x in [  7..9 ] -> Mode 2: Expanding Ground Jump Wave (Ring + Inner Bowl + Outer Skirt)
//   UV0.x in [ 11..13] -> Mode 3: Radial Hit Impact Highlight Glare Flash

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(std140) uniform PharosFxQuadData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uFxStyle;       // x = intensity, y = timeSec, z = reticleCornerThickness, w = reticleHurtPulse
    vec4 uScreenAndProj; // x = invW, y = invH, z = proj22, w = proj32
    vec4 uDepthParams;   // x = clipZScale, y = clipZBias, z = reversedZ (>0.5), w = depthTestMode (>0.5)
};

layout(location = 0) out vec2 vUvEncoded;
layout(location = 1) out vec4 vColor;
layout(location = 2) out float vForwardZ;

void main() {
    mat4 vp = mat4(uVp0, uVp1, uVp2, uVp3);
    vec4 clip = vp * vec4(Position, 1.0);
    gl_Position = clip;
    vUvEncoded = UV0;
    vColor = Color;
    vForwardZ = clip.w;
}
