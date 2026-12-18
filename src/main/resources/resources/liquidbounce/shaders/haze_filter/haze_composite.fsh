#version 330
#extension GL_ARB_separate_shader_objects : require

// Exact NeoRaven Haze Filter post-processing composite shader (onyx_haze.fsh).
// Reconstructs positive forward view-space distance across MC 26.3's depth conventions
// (Reversed-Z [0,1] on Vulkan / GL_ARB_clip_control, Reversed-Z [-1,1] on OpenGL,
// Standard-Z [-1,1] on GL4ES, and infinite Reversed-Z [0,1]).

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D SceneSampler;
uniform sampler2D BlurSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform HazeFilterData {
    vec4 uParams; // x = intensity, y = dispersion, z = overexposure, w = softness
    vec4 uAdapt;  // x = adaptive (0/1), y = env (0..1), z = range (blocks), w = flash (0..1)
    vec4 uExtra;  // x = exitFlash, y = clipZScale (1 or 2), z = clipZBias (0 or -1), w = reversedZ (0/1)
    vec4 uProj;   // x = proj[2][2] (m22), y = proj[3][2] (m32), zw = unused
};

float viewDistance(vec2 uv) {
    float d = textureLod(DepthSampler, uv, 0.0).x;
    bool isSky = (uExtra.w > 0.5) ? (d <= 0.00001) : (d >= 0.99999);
    if (isSky) {
        return 100000.0;
    }
    float zNdc = d * uExtra.y + uExtra.z;
    float denom = zNdc + uProj.x;
    if (abs(denom) < 1e-7) {
        return 100000.0;
    }
    float dist = uProj.y / denom;
    return dist > 0.0 ? dist : 100000.0;
}

void main() {
    vec2 q = texCoord * 2.0 - 1.0;
    float edge = dot(q, q);

    float flash = clamp(uAdapt.w * uExtra.x, 0.0, 1.0);
    float adapt = mix(1.0, 0.45 + 0.75 * uAdapt.y, uAdapt.x);
    float strength = clamp(uParams.x * adapt, 0.0, 1.5);
    float amount = clamp(strength + flash, 0.0, 1.5);

    float range = max(uAdapt.z, 1.0);
    float haze = smoothstep(0.03 * range, 0.6 * range, viewDistance(texCoord));
    float veil = clamp(strength * (0.35 + 0.65 * haze) + flash * 0.7, 0.0, 1.0);

    // Chromatic dispersion: red and blue split apart, more toward the edges and in the distance.
    vec2 shift = q * (0.004 + 0.02 * edge) * uParams.y * amount * (0.6 + 0.8 * haze);
    vec3 sharp = vec3(
        texture(SceneSampler, clamp(texCoord + shift, vec2(0.0), vec2(1.0))).r,
        texture(SceneSampler, texCoord).g,
        texture(SceneSampler, clamp(texCoord - shift, vec2(0.0), vec2(1.0))).b
    );
    vec3 blur = vec3(
        texture(BlurSampler, clamp(texCoord + shift * 1.8, vec2(0.0), vec2(1.0))).r,
        texture(BlurSampler, texCoord).g,
        texture(BlurSampler, clamp(texCoord - shift * 1.8, vec2(0.0), vec2(1.0))).b
    );

    // Soft focus.
    vec3 color = mix(sharp, blur, clamp(veil * uParams.w * 1.15, 0.0, 1.0));

    // Bloom: bright areas bleed outward, much stronger during the exit flash.
    float luma = dot(blur, vec3(0.299, 0.587, 0.114));
    float glow = smoothstep(0.25, 0.85, luma);
    color += blur * glow * uParams.z * amount * (0.8 + 1.2 * haze + 1.5 * flash);

    // Washed-out look: lower saturation inside the veil.
    float grey = dot(color, vec3(0.299, 0.587, 0.114));
    color = mix(vec3(grey), color, 1.0 - 0.3 * veil);

    // Overexposure: gain, then lift toward white (far terrain and the exit flash), then a soft shoulder.
    color *= 1.0 + uParams.z * (0.5 * strength + 1.6 * flash);
    float lift = clamp(uParams.z * (0.55 * strength * haze + 0.75 * flash), 0.0, 0.95);
    color = mix(color, vec3(1.0), lift);
    vec3 toned = (1.0 - exp(-color * 1.35)) / (1.0 - exp(-1.35));
    color = mix(color, toned, clamp(uParams.z * amount, 0.0, 1.0));

    fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
