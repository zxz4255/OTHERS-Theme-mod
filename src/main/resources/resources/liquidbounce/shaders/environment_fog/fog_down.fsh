#version 330
#extension GL_ARB_separate_shader_objects : require

// Exact Bestmyau / Onyx Dual-Kawase 5-tap downsample (onyx_fog_down.fsh)

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0;

layout(std140) uniform EnvironmentFogBlurData {
    vec4 uSourceAndOffset; // xy = source texture size in pixels, z = Kawase offset (default 2.0), w = unused
};

void main() {
    vec2 sourceSize = max(uSourceAndOffset.xy, vec2(1.0));
    float offset = max(uSourceAndOffset.z, 0.25);
    vec2 halfpixel = (1.0 / sourceSize) * offset;

    vec3 sum = texture(Sampler0, texCoord).rgb * 4.0;
    sum += texture(Sampler0, texCoord - halfpixel).rgb;
    sum += texture(Sampler0, texCoord + halfpixel).rgb;
    sum += texture(Sampler0, texCoord + vec2(halfpixel.x, -halfpixel.y)).rgb;
    sum += texture(Sampler0, texCoord - vec2(halfpixel.x, -halfpixel.y)).rgb;

    fragColor = vec4(sum / 8.0, 1.0);
}
