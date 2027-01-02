#version 330
#extension GL_ARB_separate_shader_objects : require

// Hardware Linear-Blend Skinned Vertex Shader for Delta Force `w01` ("重塑") Melee Weapon
// Losslessly optimized: single-bone fast path skips zero-weight bone UBO fetches (4x fewer UBO reads
// on 100% of w01 vertices) and combines model-view + skin normal/tangent normalization.

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Normal;      // xyz = rest unit normal
layout(location = 3) in vec4 Tangent;     // xyz = rest unit tangent, w = handedness (±1)
layout(location = 4) in vec2 BoneIdx01;   // x = bone0, y = bone1 (float-encoded for max driver compat)
layout(location = 5) in vec2 BoneIdx23;   // x = bone2, y = bone3
layout(location = 6) in vec4 BoneWeights; // xyzw = normalized weights summing to 1.0

layout(std140) uniform DeltaKnifeData {
    vec4 uProj0;
    vec4 uProj1;
    vec4 uProj2;
    vec4 uProj3;
    vec4 uModelView0;
    vec4 uModelView1;
    vec4 uModelView2;
    vec4 uModelView3;
    vec4 uParams0;      // x = timeSec, y = worldLight01, z = alphaCutoff, w = glint01
    vec4 uParams1;      // x = isScreenPass, y = metallicEnabled, z = energyEnabled, w = scanProgress
    vec4 uEnergyColor;  // rgb = EnergyColor, a = energyPatternStrength
    vec4 uScreenParams; // x = screenEmissiveStr, y = screenFlowSpeed, z = iridescenceStrength, w = opacity
    vec4 uBones[32];    // 8 * mat4 skinning matrices (4 vec4 columns per bone)
};

layout(location = 0) out vec2 vUv;
layout(location = 1) out vec3 vViewPos;
layout(location = 2) out vec3 vViewNormal;
layout(location = 3) out vec4 vViewTangent;
layout(location = 4) out vec3 vModelPos;

mat4 boneMat(int index) {
    int base = clamp(index, 0, 7) * 4;
    return mat4(uBones[base], uBones[base + 1], uBones[base + 2], uBones[base + 3]);
}

void main() {
    // BoneWeights are pre-normalized at VBO upload time; guard secondary weights so rigid
    // 1-bone weapon vertices (100% of w01) only fetch 1 bone matrix instead of 4!
    mat4 skin = boneMat(int(floor(BoneIdx01.x + 0.5))) * BoneWeights.x;
    if (BoneWeights.y > 1.0e-5) {
        skin += boneMat(int(floor(BoneIdx01.y + 0.5))) * BoneWeights.y;
    }
    if (BoneWeights.z > 1.0e-5) {
        skin += boneMat(int(floor(BoneIdx23.x + 0.5))) * BoneWeights.z;
    }
    if (BoneWeights.w > 1.0e-5) {
        skin += boneMat(int(floor(BoneIdx23.y + 0.5))) * BoneWeights.w;
    }

    vec4 skinnedPos = skin * vec4(Position, 1.0);
    mat3 skinRot = mat3(skin);
    vec3 skinnedNormal = normalize(skinRot * Normal.xyz);
    vec3 skinnedTangent = normalize(skinRot * Tangent.xyz);

    mat4 modelView = mat4(uModelView0, uModelView1, uModelView2, uModelView3);
    mat4 proj = mat4(uProj0, uProj1, uProj2, uProj3);

    vec4 viewPos4 = modelView * skinnedPos;
    mat3 mvRot = mat3(modelView);

    gl_Position = proj * viewPos4;
    vUv = UV0;
    vViewPos = viewPos4.xyz;
    vViewNormal = normalize(mvRot * skinnedNormal);
    vViewTangent = vec4(normalize(mvRot * skinnedTangent), Tangent.w);
    vModelPos = skinnedPos.xyz;
}
