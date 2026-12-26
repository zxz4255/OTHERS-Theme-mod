#version 330
#extension GL_ARB_separate_shader_objects : require

// Dual-Kawase 5-tap RGBA downsample pass shared by HazeFilter, EspPharos, and PharosLightFX.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0;

layout(std140) uniform KawaseBlurPassData {
    vec4 uSourceAndOffset; // xy = source texture size in pixels, z = Kawase offset, w = unused
};

void main() {
    vec2 sourceSize = max(uSourceAndOffset.xy, vec2(1.0));
    float offset = max(uSourceAndOffset.z, 0.25);
    vec2 halfpixel = (1.0 / sourceSize) * offset;

    vec4 sum = texture(Sampler0, texCoord) * 4.0;
    sum += texture(Sampler0, texCoord - halfpixel);
    sum += texture(Sampler0, texCoord + halfpixel);
    sum += texture(Sampler0, texCoord + vec2(halfpixel.x, -halfpixel.y));
    sum += texture(Sampler0, texCoord - vec2(halfpixel.x, -halfpixel.y));

    fragColor = sum * 0.125;
}
