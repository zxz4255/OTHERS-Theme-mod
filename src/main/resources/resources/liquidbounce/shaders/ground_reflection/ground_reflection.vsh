#version 330
#extension GL_ARB_separate_shader_objects : require

// Hardware-Depth Greedy-Meshed Planar Ground Reflection Vertex Shader (Version 1 fixed).

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(std140) uniform GroundReflectionData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uMeshOffset;      // xyz = (meshBase - camPos), w = radius
    vec4 uMapOrigin;       // x = (camX - mapOriginX), y = (mapBaseY - camY), z = (camZ - mapOriginZ), w = timeSec
    vec4 uOptics;          // x = 1/fullW, y = 1/fullH, z = reflectStrength, w = roughness
    vec4 uPuddleParams;    // x = fresnelBoost, y = isRainwaterMode, z = puddleCoverage, w = puddleScale
    vec4 uRainParams;      // x = puddleEdgeSoftness, y = wetDarkening, z = rippleIntensity, w = entityCount
    vec4 uEnvParams;       // x = hasSkyLight, y = worldRain, z = fwdX, w = fwdZ
    vec4 uEntPosYaw0;
    vec4 uEntShape0;
    vec4 uEntPosYaw1;
    vec4 uEntShape1;
    vec4 uEntPosYaw2;
    vec4 uEntShape2;
    vec4 uEntPosYaw3;
    vec4 uEntShape3;
    vec4 uEntPosYaw4;
    vec4 uEntShape4;
    vec4 uEntPosYaw5;
    vec4 uEntShape5;
};

layout(location = 0) out vec3 vRelPos;
layout(location = 1) out vec2 vWorldXZ;
layout(location = 2) out vec4 vMeta;
layout(location = 3) out float vClipW;

void main() {
    vec3 relPos = Position + uMeshOffset.xyz;
    mat4 vp = mat4(uVp0, uVp1, uVp2, uVp3);
    vec4 clip = vp * vec4(relPos, 1.0);
    gl_Position = clip;
    vRelPos = relPos;
    vWorldXZ = UV0;
    vMeta = Color;
    vClipW = clip.w;
}
