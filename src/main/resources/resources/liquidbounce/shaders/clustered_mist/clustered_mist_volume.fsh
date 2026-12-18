#version 330
#extension GL_ARB_separate_shader_objects : require

// Analytical 3D Ellipsoid Optical Chord Integrator + Hardware Scene Depth Clipping.
// Solves closed-form 3D ray-ellipsoid intersection [tEnter, tExit] in O(1) and clips
// against exact scene depth so mist NEVER passes through walls or floors, with zero
// 2D billboard seams and zero texture/sprite repetition.

flat in int vLobeIndex;
layout(location = 1) in vec3 vRelPos;
layout(location = 0) out vec4 fragColor;

uniform sampler2D DepthSampler;

layout(std140) uniform ClusteredMistVolumeData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uInvVp0;
    vec4 uInvVp1;
    vec4 uInvVp2;
    vec4 uInvVp3;
    vec4 uCamWorld;          // xyz = wrapped camera world pos, w = timeSec
    vec4 uFlowVec;           // xyz = 3D flow drift offset, w = flowSpeed
    vec4 uMistColorA;        // rgb = primary mist color, a = globalDensity
    vec4 uMistColorB;        // rgb = secondary mist color, a = turbulenceStrength
    vec4 uDepthParams;       // x = halfW, y = halfH, z = clipZScale, w = clipZBias
    vec4 uFlags;             // x = reversedZ (0/1), y = innerClearRadius, z = maxRange, w = lobeCount
    vec4 uLobeCenter[72];    // xyz = lobeCenterWorld - camPos, w = lobeOpacity
    vec4 uLobeInvRadii[72];  // xyz = 1.0 / lobeSemiAxes, w = packedPhase
};

// Pure analytical 3D divergence-free curl-harmonic field (zero textures, zero voxel grid seams)
float mistHarmonic3D(vec3 p, float t, float phase) {
    vec3 q = p * 0.72 + vec3(sin(p.z * 0.48 + t * 0.55), cos(p.x * 0.44 - t * 0.47), sin(p.y * 0.52 + t * 0.41)) * 0.65;
    float w1 = sin(q.x * 1.15 + phase) * cos(q.y * 1.05 - t * 0.38) * sin(q.z * 1.12 + t * 0.31);
    vec3 r = q * 1.83 + vec3(cos(q.y * 0.9 + t * 0.62), sin(q.z * 0.85 - t * 0.53), cos(q.x * 0.88 + phase));
    float w2 = sin(r.x + r.y * 0.7) * cos(r.z - r.y * 0.6);
    return clamp(0.62 + 0.26 * w1 + 0.16 * w2, 0.12, 1.18);
}

void main() {
    int idx = clamp(vLobeIndex, 0, 71);
    vec4 centerData = uLobeCenter[idx];
    float lobeOpacity = centerData.w;
    if (lobeOpacity <= 0.001) discard;

    vec4 invRadData = uLobeInvRadii[idx];
    vec3 invR = invRadData.xyz;
    float phase = invRadData.w;

    float rayLenBox = length(vRelPos);
    if (rayLenBox <= 0.0001) discard;
    vec3 rayDir = vRelPos / rayLenBox;

    // Closed-form 3D Ray-Ellipsoid intersection in normalized ellipsoid space:
    // |(t * rayDir - center) * invR|^2 = 1
    vec3 oNorm = -centerData.xyz * invR;
    vec3 dNorm = rayDir * invR;
    float a = dot(dNorm, dNorm);
    float bHalf = dot(oNorm, dNorm);
    float c = dot(oNorm, oNorm) - 1.0;
    float disc = bHalf * bHalf - a * c;
    if (disc <= 0.0001) discard;

    float sqrtDisc = sqrt(disc);
    float invA = 1.0 / max(a, 0.00001);
    float tEnter = (-bHalf - sqrtDisc) * invA;
    float tExit = (-bHalf + sqrtDisc) * invA;
    if (tExit <= 0.01) discard;

    // Reconstruct exact world-space scene depth ray length from DepthSampler so mist NEVER clips through walls
    vec2 screenUv = gl_FragCoord.xy / max(uDepthParams.xy, vec2(1.0));
    float rawDepth = textureLod(DepthSampler, clamp(screenUv, vec2(0.0005), vec2(0.9995)), 0.0).r;
    bool isSky = (uFlags.x > 0.5) ? (rawDepth <= 0.000001) : (rawDepth >= 0.999999);

    float sceneRayLen = 10000.0;
    if (!isSky) {
        mat4 invVp = mat4(uInvVp0, uInvVp1, uInvVp2, uInvVp3);
        float zNdc = rawDepth * uDepthParams.z + uDepthParams.w;
        vec4 surfRel = invVp * vec4(screenUv * 2.0 - 1.0, zNdc, 1.0);
        sceneRayLen = length(surfRel.xyz / max(surfRel.w, 0.00001));
    }

    float t0 = max(tEnter, 0.0);
    float t1 = min(tExit, sceneRayLen);
    float chord = t1 - t0;
    if (chord <= 0.005) discard;

    // Closest approach in normalized ellipsoid space gives true 3D radial soft falloff (zero hard shell edge!)
    float tClosest = clamp(-bHalf * invA, t0, t1);
    vec3 pClosestNorm = (rayDir * tClosest - centerData.xyz) * invR;
    float rSq = clamp(dot(pClosestNorm, pClosestNorm), 0.0, 1.0);
    float radialProfile = (1.0 - rSq);
    radialProfile *= radialProfile; // smooth C1 quartic falloff to 0 at ellipsoid boundary

    // Normalize chord thickness against ellipsoid diameter along ray
    float fullChord = max(2.0 * sqrtDisc * invA, 0.15);
    float wallSoftContact = smoothstep(0.0, 0.42, sceneRayLen - t0);
    float normThickness = clamp(chord / fullChord, 0.0, 1.0) * wallSoftContact;

    // Sample continuous 3D world-space flowing curl harmonics at two interior points along the chord
    float tA = mix(t0, t1, 0.35);
    float tB = mix(t0, t1, 0.68);
    vec3 worldA = uCamWorld.xyz + rayDir * tA - uFlowVec.xyz;
    vec3 worldB = uCamWorld.xyz + rayDir * tB - uFlowVec.xyz * 1.12;
    float turbA = mistHarmonic3D(worldA, uCamWorld.w * uFlowVec.w, phase);
    float turbB = mistHarmonic3D(worldB * 1.28, uCamWorld.w * uFlowVec.w * 0.86, phase + 1.9);
    float flowDensity = mix(1.0, 0.5 * (turbA + turbB), uMistColorB.a);

    // Gentle camera breathing clearance so camera never goes blind inside a dense cluster
    float midDist = 0.5 * (t0 + t1);
    float nearEyeComfort = smoothstep(0.15, max(uFlags.y, 0.45), midDist);
    float rangeFade = 1.0 - smoothstep(uFlags.z * 0.78, uFlags.z + 1.5, midDist);

    float opticalTau = radialProfile * normThickness * flowDensity * lobeOpacity * uMistColorA.a * nearEyeComfort * rangeFade;
    float alpha = clamp(1.0 - exp(-opticalTau * 1.65), 0.0, 0.92);
    if (alpha <= 0.002) discard;

    // Subtle internal 3D light-scattering gradient (warmer/brighter toward upper hemisphere of each 3D lobe)
    float heightLift = clamp(pClosestNorm.y * 0.5 + 0.5, 0.0, 1.0);
    vec3 col = mix(uMistColorA.rgb, uMistColorB.rgb, heightLift * 0.55 + (turbA - 0.5) * 0.22);

    // Premultiplied optical output for order-independent transmittance blending
    fragColor = vec4(col * alpha, alpha);
}
