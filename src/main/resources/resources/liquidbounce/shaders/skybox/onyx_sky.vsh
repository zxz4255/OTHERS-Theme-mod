#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec3 Position;

layout(std140) uniform SkyboxData {
    vec4 uInvVp0;
    vec4 uInvVp1;
    vec4 uInvVp2;
    vec4 uInvVp3;
    vec4 uBaseAndOct;   // rgb = base color, w = octaves
    vec4 uFlow1AndInvW; // xyz = vec3(t * 0.06, t * 0.02, 0.0), w = invWeightSum
    vec4 uFlow2AndCos;  // xyz = vec3(1.7, 9.2, 3.3) + t * 0.05, w = cos(rotation)
    vec4 uGlowAndSin;   // xyz = mix(base, vec3(1.0), 0.6), w = sin(rotation)
};

layout(location = 0) out vec3 skyDir;

void main() {
    mat4 invVp = mat4(uInvVp0, uInvVp1, uInvVp2, uInvVp3);
    vec4 worldH = invVp * vec4(Position, 1.0);
    float invW = 1.0 / max(abs(worldH.w), 1.0e-6);
    skyDir = worldH.xyz * (worldH.w >= 0.0 ? invW : -invW);
    gl_Position = vec4(Position.xy, 0.0, 1.0);
}
