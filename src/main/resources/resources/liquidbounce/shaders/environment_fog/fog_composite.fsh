#version 330
#extension GL_ARB_separate_shader_objects : require

// Exact Bestmyau / Onyx depth-reconstructed blur environment fog (onyx_fog_composite.fsh)
// Reconstructs camera-relative world position from MC 26.3's depth buffer (supports both
// reversed-Z / [0..1] NDC and standard [-1..1] NDC). Distance is a horizontal clear radius
// around the player; Fade is the surrounding transition width. Alpha blends this blurred
// (and optionally 4-corner dithered gradient tinted) copy over the existing sharp scene.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D BlurSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform EnvironmentFogData {
    vec4 uInverse0;      // col 0 of inverse(Proj * ViewRot)
    vec4 uInverse1;      // col 1
    vec4 uInverse2;      // col 2
    vec4 uInverse3;      // col 3
    vec4 uCamMinusPlayer;// xyz = cameraPos - playerPos, w = maxStrength (0..1)
    vec4 uFog;           // x = start (blocks), y = fade (blocks), z = tint (0..1), w = clientColor (>0.5 enables gradient tint)
    vec4 uDepthParams;   // x = clipZScale, y = clipZBias, z = reversedZ (>0.5), w = fogSky (>0.5)
    vec4 uColor1;        // rgb = bottom-left gradient color
    vec4 uColor2;        // rgb = top-left gradient color
    vec4 uColor3;        // rgb = bottom-right gradient color
    vec4 uColor4;        // rgb = top-right gradient color
};

#define start uFog.x
#define fade uFog.y
#define tint uFog.z
#define clientColor uFog.w
#define NOISE (0.5 / 255.0)

float playerDistance(vec2 coord) {
    float depth = textureLod(DepthSampler, coord, 0.0).x;
    bool isSky = (uDepthParams.z > 0.5) ? (depth <= 1e-6) : (depth >= 0.999999);
    // The sky has no world surface. Keep it fully fogged when fogSky is enabled,
    // including directly above the player, rather than interpreting far-plane coordinates
    // as nearby ground.
    if (isSky) {
        return (uDepthParams.w > 0.5) ? (start + max(fade, 0.001)) : 0.0;
    }

    mat4 inverseViewProjection = mat4(uInverse0, uInverse1, uInverse2, uInverse3);
    float zNdc = depth * uDepthParams.x + uDepthParams.y;
    vec4 position = inverseViewProjection * vec4(coord * 2.0 - 1.0, zNdc, 1.0);
    if (abs(position.w) < 0.000001) {
        return start + max(fade, 0.001);
    }
    vec3 relFromCam = position.xyz / position.w;
    vec2 relFromPlayerXZ = relFromCam.xz + uCamMinusPlayer.xz;
    return length(relFromPlayerXZ);
}

vec3 gradient(vec2 coords) {
    vec3 color = mix(mix(uColor1.rgb, uColor2.rgb, coords.y),
                     mix(uColor3.rgb, uColor4.rgb, coords.y), coords.x);
    color += mix(NOISE, -NOISE,
                 fract(sin(dot(coords.xy, vec2(12.9898, 78.233))) * 43758.5453));
    return color;
}

void main() {
    float amount = smoothstep(start, start + max(fade, 0.001), playerDistance(texCoord)) * uCamMinusPlayer.w;
    if (amount <= 0.001) {
        discard;
    }
    vec3 blurred = texture(BlurSampler, texCoord).rgb;

    if (clientColor > 0.5) {
        blurred = mix(blurred, gradient(texCoord), tint);
    }

    fragColor = vec4(blurred, amount);
}
