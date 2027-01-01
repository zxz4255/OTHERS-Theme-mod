#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

// Flux-NG volumetric blob field main-menu background (ported cleanly from Drive flux_menu_bubble.fsh to GLSL 330)
layout(std140) uniform ThemeBackgroundData {
    float time;
    vec2 mouse;
    vec2 resolution;
};

mat2 rot2d(float a) {
    float c = cos(a);
    float s = sin(a);
    return mat2(c, -s, s, c);
}

float mapField(vec3 p) {
    p.xz *= rot2d(time * 0.4);
    p.xy *= rot2d(time * 0.1);
    vec3 q = p * 2.0 + time;
    return length(p + vec3(sin(time * 0.7))) * log(length(p) + 1.0) + sin(q.x + sin(q.z + sin(q.y))) * 0.5 - 1.0;
}

void main() {
    vec2 res = max(resolution, vec2(1.0));
    vec2 a = gl_FragCoord.xy / res.y - vec2(0.9, 0.5);
    vec3 cl = vec3(0.0);
    float d = 2.5;
    for (int i = 0; i <= 5; i++) {
        vec3 p = vec3(0.0, 0.0, 4.0) + normalize(vec3(a, -1.0)) * d;
        float rz = mapField(p);
        float f = clamp((rz - mapField(p + 0.1)) * 0.5, -0.5, 1.0);
        vec3 l = vec3(0.1, 0.3, 0.3) + vec3(5.0, 2.5, 3.0) * f;
        cl = cl * l + smoothstep(2.5, 0.0, rz) * 0.6 * l;
        d += min(rz, 1.0);
    }
    fragColor = vec4(cl, 1.0);
}
