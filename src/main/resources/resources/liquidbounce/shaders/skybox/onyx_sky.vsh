#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec3 Position;

layout(std140) uniform SkyboxData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uColorModulator; // rgb = base color, a = elapsed seconds
    vec4 uParams;         // x = octaves, y = reserved (0=Clouds), z = animationSpeed, w = reserved
    vec4 uKnobs;          // x = scale, y = intensity, z = reserved, w = reserved
    vec4 uFogColor;       // rgba = horizon fog blend
};

layout(location = 0) out vec3 skyDir;

void main() {
    mat4 vp = mat4(uVp0, uVp1, uVp2, uVp3);
    gl_Position = vp * vec4(Position, 1.0);
    skyDir = Position;
}
