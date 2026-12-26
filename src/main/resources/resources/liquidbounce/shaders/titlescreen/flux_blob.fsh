#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

// Flux-NG main-menu background ("hatsuyuki" bubbles, ported cleanly from Drive flux_menu_blob.fsh to GLSL 330)
layout(std140) uniform ThemeBackgroundData {
    float time;
    vec2 mouse;
    vec2 resolution;
};

void main() {
    vec2 res = max(resolution, vec2(1.0));
    vec2 uv = -1.0 + 2.0 * gl_FragCoord.xy / res;
    uv.x *= res.x / res.y;
    vec2 ms = mouse / res;

    // background
    vec3 color = vec3(0.9 + 0.1 * uv.y);

    // bubbles
    for (int i = 0; i < 40; i++) {
        float fi = float(i);
        float pha = sin(fi * 546.13 + 1.0) * 0.5 + 0.5;
        float siz = pow(sin(fi * 651.74 + 5.0) * 0.5 + 0.5, 4.0);
        float pox = sin(fi * 321.55 + 4.1) * res.x / res.y;

        float rad = 0.2 + 0.5 * siz;
        vec2 pos = vec2(pox, -1.0 - rad + (2.0 + 2.0 * rad) * mod(pha + 0.1 * time * (0.1 + 0.1 * siz), 1.0));
        pos *= length(pos - (ms * 1.5 - 0.5));
        float dis = length(uv - pos);

        vec3 col = mix(vec3(0.34, 0.6, 0.0), vec3(0.1, 0.4, 0.8), 0.5 + 0.5 * sin(fi * 1.2 + 1.9));

        float f = length(uv - pos) / rad;
        f = sqrt(clamp(1.0 - f * f, 0.0, 1.0));
        color -= col.zyx * (1.0 - smoothstep(rad * 0.95, rad, dis)) * f;
    }

    // vignette
    color *= sqrt(max(1.5 - 0.5 * length(uv), 0.0));

    fragColor = vec4(color, 1.0);
}
