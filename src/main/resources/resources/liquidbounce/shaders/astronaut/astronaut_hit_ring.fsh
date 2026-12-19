#version 330
#extension GL_ARB_separate_shader_objects : require

// Razor-sharp incandescent white ring crest + soft inner/outer Gaussian glow on ground.

layout(location = 0) in vec2 vUv;
layout(location = 1) in vec4 vColor;

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 p = vUv * 2.0 - 1.0;
    float r = length(p);
    if (r >= 1.0) discard;

    float ringR = 0.76;
    float dr = r - ringR;
    // Crisp bright crest + wider inward skirt + clean outer falloff
    float crest = exp(-dr * dr * 520.0) * 1.25;
    float innerGlow = (dr < 0.0) ? exp(-dr * dr * 26.0) * 0.42 : exp(-dr * dr * 68.0) * 0.46;
    float edgeMask = 1.0 - smoothstep(0.90, 1.0, r);

    float intensity = (crest + innerGlow) * edgeMask * vColor.a;
    if (intensity <= 0.002) discard;

    vec3 col = mix(vColor.rgb, vec3(1.0), clamp(crest, 0.0, 1.0));
    fragColor = vec4(col * intensity, 1.0);
}
