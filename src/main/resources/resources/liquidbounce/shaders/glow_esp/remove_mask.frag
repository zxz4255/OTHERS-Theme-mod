#version 330
#extension GL_ARB_separate_shader_objects : require

// Erases only the reserved GlowESP RGBA8 mask key (3, 249, 7) when other outline consumers coexist.

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D InSampler;

const vec3 RESERVED_KEY = vec3(3.0, 249.0, 7.0) / 255.0;
const vec3 KEY_EPS = vec3(1.1 / 255.0);

void main() {
    vec4 c = textureLod(InSampler, texCoord0, 0.0);
    bool isKey = c.a > 0.001 && all(lessThan(abs(c.rgb - RESERVED_KEY), KEY_EPS));
    fragColor = isKey ? vec4(0.0) : c;
}
