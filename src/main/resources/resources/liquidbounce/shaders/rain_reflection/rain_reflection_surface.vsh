#version 330
#extension GL_ARB_separate_shader_objects : require

// Direct 3D World-Space Water & Rain Puddle Planar Reflection Vertex Shader.
// Draws greedy-merged horizontal surface quads using native hardware depth testing
// (zero DepthSampler / zero copyDepthFrom). Uses DefaultVertexFormat.POSITION_TEX_COLOR:
//   Position: (worldX - meshBaseX, surfaceTopY - meshBaseY, worldZ - meshBaseZ)
//   UV0:      continuous world-space (x, z) relative to 1024-aligned origin
//   Color:    r = surfaceKind (0 = wet ground, 0.5 = ice/glossy, 1 = water),
//             g = skyLight (0..1), b = blockLight (0..1), a = exposureEdgeFeather (0..1)

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(std140) uniform RainReflectionData {
    vec4 uVp0;          // col 0 of (projectionMatrix * viewRotationMatrix)
    vec4 uVp1;          // col 1
    vec4 uVp2;          // col 2
    vec4 uVp3;          // col 3
    vec4 uMeshOffset;   // xyz = (meshBaseX - camX, meshBaseY - camY, meshBaseZ - camZ), w = radius
    vec4 uMapInfo;      // x = camX - mapMinX, y = camY, z = camZ - mapMinZ, w = mapSize (128.0)
    vec4 uMapMeta;      // x = mapBaseY, y = 1/fullW, z = 1/fullH, w = timeSec
    vec4 uSkyColor;     // rgb = sky zenith/base color, a = effectiveRain (0..1)
    vec4 uHorizonColor; // rgb = horizon/fog color, a = actualWorldRain (0..1)
    vec4 uSunDir;       // xyz = unit world sun direction, w = sunVisibility (0..1)
    vec4 uMoonDir;      // xyz = unit world moon direction, w = moonVisibility (0..1)
    vec4 uTuning;       // x = strength, y = puddles, z = ripplesFlag (0/1), w = waveStrength
    vec4 uStyle;        // x = sceneReflectMix, y = cloudFlag (0/1), z = sunGlint, w = hasSkyLight (0/1)
    vec4 uNearParams;   // x = nearRadius, y = nearFadeWidth, z = nearMinFresnel (0..1), w = pureReflect (0/1)
    vec4 uPlayerRel;    // xyz = playerPos - camPos (1st & 3rd person feet), w = nearSceneFill (0..1)
};

layout(location = 0) out vec3 vRelPos;
layout(location = 1) out vec2 vWorldXZ;
layout(location = 2) out vec4 vMeta;
layout(location = 3) out vec4 vClipPos;

void main() {
    vec3 relPos = Position + uMeshOffset.xyz;
    float dist = length(relPos);
    // Adaptive upward lift guarantees clean reversed-Z depth pass without z-fighting
    // up close (9-12mm, still below entity shadows/carpets/snow/slabs) or at far range (~30mm)
    // even on 24-bit GL4ES / PojavLauncher depth buffers.
    float baseLift = Color.r > 0.75 ? 0.012 : 0.009;
    relPos.y += baseLift + dist * 0.00055;

    mat4 vp = mat4(uVp0, uVp1, uVp2, uVp3);
    vec4 clip = vp * vec4(relPos, 1.0);

    gl_Position = clip;
    vRelPos = relPos;
    vWorldXZ = UV0;
    vMeta = Color;
    vClipPos = clip;
}
