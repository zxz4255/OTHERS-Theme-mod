#version 330
#extension GL_ARB_separate_shader_objects : require

// Analytical 2D capsule SDF + dual-stage incandescent core & cool-silver Gaussian halo
// matching video5.mp4's stretched glowing white hit sparks (frame_1698..1712, frame_1815..1818, frame_3766).

layout(location = 0) in vec2 vLocal;
layout(location = 1) in float vHalfLen;
layout(location = 2) in vec4 vColor;

layout(location = 0) out vec4 fragColor;

layout(std140) uniform AstronautHitData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uHitStyle; // x = coreGain, y = haloGain, z = haloSoftness, w = unused
};

void main() {
    // Exact distance from point vLocal to capsule axis segment [(0, -vHalfLen) .. (0, +vHalfLen)]
    float clampedY = clamp(vLocal.y, -vHalfLen, vHalfLen);
    vec2 delta = vec2(vLocal.x, vLocal.y - clampedY);
    float d = length(delta); // 0 on spine, 1.0 at quad edge
    if (d >= 1.0) discard;

    // Taper capsule slightly toward trailing/leading tips for sleek motion-streak look
    float core = (1.0 - smoothstep(0.0, 0.30, d)) * uHitStyle.x;
    float innerBloom = exp(-d * d * 8.2) * 0.92;
    float outerHalo = exp(-d * d * max(uHitStyle.z, 1.2)) * (1.0 - smoothstep(0.68, 1.0, d)) * uHitStyle.y;

    float alpha = vColor.a;
    vec3 pureWhite = vec3(1.0, 1.0, 1.0);
    vec3 haloTint = mix(vColor.rgb, vec3(0.90, 0.93, 1.0), 0.55);

    vec3 rgb = (pureWhite * (core + innerBloom) + haloTint * outerHalo) * alpha;
    if (max(rgb.r, max(rgb.g, rgb.b)) <= 0.002) discard;

    // Additive output (BlendFactor.ONE, BlendFactor.ONE)
    fragColor = vec4(rgb, 1.0);
}
