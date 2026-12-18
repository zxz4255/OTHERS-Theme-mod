#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

// Renders WanderingEarth_Master_Edit.mp4 (bundled WEV1 frame stream or optional ffmpeg MP4 stream)
// with aspect-preserving object-fit: cover scaling, subtle parallax, cinema vignette, and left
// readability scrim matching the standalone HTML5 title screen.
layout(std140) uniform ThemeBackgroundData {
    float time;
    vec2 mouse;
    vec2 resolution;
};

uniform sampler2D VideoTex;

// WanderingEarth_Master_Edit.mp4 native aspect ratio: 1920 / 832 = 2.3076923
const float VIDEO_ASPECT = 1920.0 / 832.0;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

void main() {
    vec2 res = max(resolution, vec2(1.0));
    vec2 screenUv = gl_FragCoord.xy / res;
    float screenAspect = res.x / res.y;

    // Aspect-preserving cover mapping (keeps full vertical height on ultrawide, centers horizontally on 16:9)
    vec2 coverScale = vec2(1.0);
    if (screenAspect > VIDEO_ASPECT) {
        coverScale.y = VIDEO_ASPECT / screenAspect;
    } else {
        coverScale.x = screenAspect / VIDEO_ASPECT;
    }

    vec2 centered = (screenUv - 0.5) * coverScale;

    // Subtle pointer parallax pan (kept small so borders never reveal edge clamping)
    vec2 mouseNorm = clamp(mouse / res, 0.0, 1.0) - 0.5;
    float maxPan = 0.008;
    vec2 uv = centered * 0.982 + 0.5 + mouseNorm * vec2(maxPan, -maxPan);

    // Flip Y so row 0 (top of decoded JPEG/RGBA frame) maps to top of screen (gl_FragCoord.y = res.y)
    vec2 sampleUv = clamp(vec2(uv.x, 1.0 - uv.y), vec2(0.001), vec2(0.999));
    vec3 col = texture(VideoTex, sampleUv).rgb;

    // Cinema contrast & slight cool grade matched to HTML5 #bgVideo + .grade-layer
    col = clamp((col - 0.5) * 1.04 + 0.5, 0.0, 1.0) * 0.93;

    // Left-to-right readability scrim for crisp countdown & FUI menu typography
    float leftRead = smoothstep(0.70, 0.0, screenUv.x);
    float rightEdge = smoothstep(0.68, 1.0, screenUv.x);
    float topBotScrim = max(smoothstep(0.78, 1.0, screenUv.y) * 0.42, smoothstep(0.24, 0.0, screenUv.y) * 0.58);
    float vig = 1.0 - smoothstep(0.55, 1.45, length((screenUv - 0.5) * vec2(1.22, 1.12)));

    col *= (1.0 - 0.56 * leftRead);
    col *= (1.0 - 0.28 * rightEdge);
    col *= (1.0 - topBotScrim);
    col *= (0.58 + 0.42 * vig);

    // Very subtle film scanline + fine grain to prevent dark gradient banding
    float scan = sin(gl_FragCoord.y * 1.5) * 0.006;
    float grain = (hash21(gl_FragCoord.xy + fract(time) * 97.3) - 0.5) * 0.014;
    col = clamp(col + scan + grain, 0.0, 1.0);

    fragColor = vec4(col, 1.0);
}
