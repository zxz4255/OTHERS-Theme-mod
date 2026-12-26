#version 330
#extension GL_ARB_separate_shader_objects : require

// Crisp glowing square mote (`oc_21.60s.jpg` & `oc_27.00s.jpg`): sharp mint-white square pixel core + soft emerald halo

layout(location = 0) in vec2 vUv;
layout(location = 1) in vec4 vColor;

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 a = abs(vUv);
    float boxD = max(a.x, a.y);
    if (boxD >= 1.0) discard;

    float squareCore = 1.0 - smoothstep(0.36, 0.50, boxD);
    float softHalo = exp(-dot(vUv, vUv) * 4.4) * (1.0 - smoothstep(0.68, 1.0, boxD)) * 0.78;

    vec3 hotCore = mix(vColor.rgb, vec3(1.0), 0.78);
    vec3 rgb = (hotCore * squareCore * 1.35 + vColor.rgb * softHalo) * vColor.a;
    if (max(rgb.r, max(rgb.g, rgb.b)) <= 0.002) discard;

    fragColor = vec4(rgb, 1.0);
}
