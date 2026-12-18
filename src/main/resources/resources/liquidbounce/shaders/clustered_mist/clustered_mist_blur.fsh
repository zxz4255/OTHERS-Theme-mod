#version 330
#extension GL_ARB_separate_shader_objects : require

// Dual-Kawase Silk Blur for Clustered 3D Mist & Forward-Scattered Scene Softening.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0;

layout(std140) uniform ClusteredMistBlurData {
    vec4 uBlurStep; // xy = texelSize * radius, z = mode (0 = downsample, 1 = upsample), w = unused
};

void main() {
    vec2 o = uBlurStep.xy;
    if (uBlurStep.z < 0.5) {
        // 5-tap Dual-Kawase downsample
        vec4 sum = textureLod(Sampler0, texCoord, 0.0) * 4.0;
        sum += textureLod(Sampler0, texCoord + vec2(-o.x, -o.y), 0.0);
        sum += textureLod(Sampler0, texCoord + vec2( o.x, -o.y), 0.0);
        sum += textureLod(Sampler0, texCoord + vec2(-o.x,  o.y), 0.0);
        sum += textureLod(Sampler0, texCoord + vec2( o.x,  o.y), 0.0);
        fragColor = sum * (1.0 / 8.0);
    } else {
        // 8-tap Dual-Kawase tent upsample for ultra-smooth zero-banding cloud silkiness
        vec4 sum = vec4(0.0);
        sum += textureLod(Sampler0, texCoord + vec2(-o.x * 2.0, 0.0), 0.0);
        sum += textureLod(Sampler0, texCoord + vec2( o.x * 2.0, 0.0), 0.0);
        sum += textureLod(Sampler0, texCoord + vec2(0.0, -o.y * 2.0), 0.0);
        sum += textureLod(Sampler0, texCoord + vec2(0.0,  o.y * 2.0), 0.0);
        sum += textureLod(Sampler0, texCoord + vec2(-o.x, -o.y), 0.0) * 2.0;
        sum += textureLod(Sampler0, texCoord + vec2( o.x, -o.y), 0.0) * 2.0;
        sum += textureLod(Sampler0, texCoord + vec2(-o.x,  o.y), 0.0) * 2.0;
        sum += textureLod(Sampler0, texCoord + vec2( o.x,  o.y), 0.0) * 2.0;
        fragColor = sum * (1.0 / 12.0);
    }
}
