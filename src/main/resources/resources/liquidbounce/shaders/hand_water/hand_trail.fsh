#version 330
#extension GL_ARB_separate_shader_objects : require

// Exact Bestmyau / Onyx hand outline trail pass (onyx_hand_trail.fsh)
// The feedback buffer is premultiplied and accumulated additively, so a frame is either
// decayed (straight multiply, alpha included) or premultiplied before it is added.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0;

layout(std140) uniform HandWaterTrailData {
    vec4 uTint;   // straight colour multiply
    vec4 uParams; // x = uPremultiply (>0.5 multiplies rgb by already-tinted alpha)
};

void main() {
    vec4 colour = texture(Sampler0, texCoord) * uTint;
    if (uParams.x > 0.5) {
        colour.rgb *= colour.a;
    }
    fragColor = colour;
}
