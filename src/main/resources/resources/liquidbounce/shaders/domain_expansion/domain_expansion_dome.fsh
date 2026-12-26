#version 330
#extension GL_ARB_separate_shader_objects : require

// ModuleDomainExpansion (`领域展开` — 1:1 `other client.mp4` `oc_21.60s.jpg` & `oc_27.00s.jpg`):
// - Deep obsidian-emerald spherical barrier dome enveloping sky & exterior world
// - Keeps interior entities & nearby combat arena crisp and bright (NEVER pitch-black!)
// - Undulating mint-emerald sinusoidal equator wavefront ribbon + rising barrier mist curtain
// - Glowing 3D cubic block wireframe grid on interior floor/walls + concentric player/target ground ripples
// - Uses exact analytical cameraState.projectionMatrix view-space reconstruction (Infinite Reversed-Z safe).

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform DomainExpansionData {
    vec4 uInvViewRot0;        // xyz = col 0 of transpose(viewRot), w = proj00
    vec4 uInvViewRot1;        // xyz = col 1 of transpose(viewRot), w = proj11
    vec4 uInvViewRot2;        // xyz = col 2 of transpose(viewRot), w = proj22
    vec4 uProjMeta;           // x = proj32, y = hitPulse (0..1), zw = unused
    vec4 uCamPosAndTime;      // xyz = camera world pos, w = timeSec
    vec4 uDomainCenterRadius; // xyz = domain sphere center, w = current animated radius
    vec4 uPlayerPosAndGrid;   // xyz = player world pos, w = gridIntensity (0..2)
    vec4 uTargetPosAndRipple; // xyz = target world pos (or player if none), w = rippleIntensity (0..2)
    vec4 uDepthParams;        // x = clipZScale, y = clipZBias, z = reversedZ (>0.5), w = expandProgress (0..1)
    vec4 uAccentColor;        // rgb = mint-emerald accent (#58F2B0), w = domeDarkness (0..1)
};

bool isSkyDepth(float d) {
    return (uDepthParams.z > 0.5) ? (d <= 1.0e-6) : (d >= 0.999999);
}

float intersectSphereExit(vec3 ro, vec3 rd, vec3 center, float radius) {
    vec3 oc = ro - center;
    float b = dot(oc, rd);
    float c = dot(oc, oc) - radius * radius;
    float h = b * b - c;
    if (h < 0.0) return -1.0;
    float s = sqrt(h);
    float t1 = -b - s;
    float t2 = -b + s;
    return (t2 > 0.0) ? t2 : t1;
}

float blockGridMask(vec3 worldPos, float distToCam) {
    vec3 cell = abs(fract(worldPos + 0.001) - 0.5);
    float lineW = clamp(0.014 + distToCam * 0.0022, 0.014, 0.065);
    float edgeXY = (1.0 - smoothstep(0.5 - lineW, 0.5, cell.x)) * (1.0 - smoothstep(0.5 - lineW, 0.5, cell.y));
    float edgeYZ = (1.0 - smoothstep(0.5 - lineW, 0.5, cell.y)) * (1.0 - smoothstep(0.5 - lineW, 0.5, cell.z));
    float edgeXZ = (1.0 - smoothstep(0.5 - lineW, 0.5, cell.x)) * (1.0 - smoothstep(0.5 - lineW, 0.5, cell.z));
    float faceGrid = max(
        1.0 - smoothstep(0.5 - lineW * 0.85, 0.5, cell.x),
        1.0 - smoothstep(0.5 - lineW * 0.85, 0.5, cell.z)
    ) * (1.0 - smoothstep(0.5 - lineW * 1.6, 0.5, cell.y));
    return clamp(max(max(edgeXY, max(edgeYZ, edgeXZ)), faceGrid * 0.88), 0.0, 1.0);
}

void main() {
    vec3 scene = texture(SceneSampler, texCoord).rgb;
    float progress = clamp(uDepthParams.w, 0.0, 1.0);
    if (progress <= 0.001) {
        fragColor = vec4(scene, 1.0);
        return;
    }

    float rawDepth = textureLod(DepthSampler, texCoord, 0.0).x;
    bool sky = isSkyDepth(rawDepth);

    vec2 ndc = texCoord * 2.0 - 1.0;
    float p00 = max(abs(uInvViewRot0.w), 1.0e-4);
    float p11 = max(abs(uInvViewRot1.w), 1.0e-4);
    mat3 invViewRot = mat3(uInvViewRot0.xyz, uInvViewRot1.xyz, uInvViewRot2.xyz);

    vec3 viewRayUnit = normalize(vec3(ndc.x / p00, ndc.y / p11, -1.0));
    vec3 rayDir = normalize(invViewRot * viewRayUnit);

    float forwardZ = 10000.0;
    if (!sky) {
        float zNdc = rawDepth * uDepthParams.x + uDepthParams.y;
        float denom = zNdc + uInvViewRot2.w;
        if (abs(denom) > 1.0e-7) {
            float fz = uProjMeta.x / denom;
            if (fz > 0.0 && fz < 8192.0) {
                forwardZ = fz;
            } else {
                sky = true;
            }
        } else {
            sky = true;
        }
    }

    vec3 viewPos = vec3(ndc.x * forwardZ / p00, ndc.y * forwardZ / p11, -forwardZ);
    vec3 relVec = invViewRot * viewPos;
    float sceneDist = sky ? 10000.0 : length(relVec);

    vec3 camPos = uCamPosAndTime.xyz;
    float t = uCamPosAndTime.w;
    vec3 worldPos = camPos + relVec;

    float radius = max(uDomainCenterRadius.w, 0.5);
    vec3 center = uDomainCenterRadius.xyz;
    vec3 accent = uAccentColor.rgb;
    vec3 hotMint = mix(accent, vec3(1.0), 0.72);
    vec3 obsidianZenith = vec3(0.012, 0.042, 0.032);
    vec3 obsidianHorizon = accent * 0.16 + vec3(0.015, 0.065, 0.048);

    float hitPulse = clamp(uProjMeta.y, 0.0, 1.0);
    float tSphere = intersectSphereExit(camPos, rayDir, center, radius);
    float distWorldToCenter = length(worldPos - center);
    bool insideDomain = !sky && (distWorldToCenter <= radius + 0.25);

    vec3 col = scene;

    // 1. Exterior / Sky Obsidian-Emerald Barrier Dome
    if (!insideDomain) {
        float upFactor = clamp(rayDir.y * 0.65 + 0.35, 0.0, 1.0);
        vec3 domeBg = mix(obsidianHorizon, obsidianZenith, smoothstep(0.0, 0.85, upFactor));
        float extLuma = dot(scene, vec3(0.299, 0.587, 0.114));
        vec3 darkExt = mix(domeBg, domeBg + accent * extLuma * 0.14, sky ? 0.0 : 0.35);
        col = mix(scene, darkExt, clamp(uAccentColor.w * progress, 0.0, 0.97));
    } else {
        // 2. Interior Entities & Arena: keep crisp, bright, and clearly visible
        float luma = dot(scene, vec3(0.299, 0.587, 0.114));
        vec3 shadowLift = scene + accent * ((0.045 + 0.035 * hitPulse) * (1.0 - luma) * progress);
        float wallProx = smoothstep(radius * 0.62, radius * 0.99, distWorldToCenter);
        col = mix(shadowLift, mix(shadowLift, obsidianHorizon * 1.35, 0.52), wallProx * progress);

        // 3. Glowing 3D Cubic Block Wireframe Grid + Concentric Combat Ripples
        float dPlayer = length(worldPos - uPlayerPosAndGrid.xyz);
        float dTarget = length(worldPos - uTargetPosAndRipple.xyz);
        float arenaFocus = max(
            1.0 - smoothstep(2.5, 13.5, dPlayer),
            1.0 - smoothstep(2.5, 11.5, dTarget)
        );
        float elevMask = 1.0 - smoothstep(1.2, 4.8, abs(worldPos.y - uPlayerPosAndGrid.y));

        if (uPlayerPosAndGrid.w > 0.001 && arenaFocus > 0.005 && elevMask > 0.005) {
            float grid = blockGridMask(worldPos, sceneDist);
            float gridPulse = 0.82 + 0.18 * sin(t * 2.6 - min(dPlayer, dTarget) * 0.55) + hitPulse * 0.35;
            vec3 gridCol = mix(accent, hotMint, grid * 0.65);
            col += gridCol * (grid * arenaFocus * elevMask * uPlayerPosAndGrid.w * 0.68 * gridPulse * progress);
        }

        if (uTargetPosAndRipple.w > 0.001 && elevMask > 0.15) {
            float dHorizP = length(worldPos.xz - uPlayerPosAndGrid.xz);
            float waveP = sin(dHorizP * 3.4 - t * 4.2);
            float rippleP = smoothstep(0.86, 1.0, waveP) * exp(-dHorizP * 0.18)
                          * (1.0 - smoothstep(0.15, 0.85, abs(worldPos.y - uPlayerPosAndGrid.y)));

            float dHorizT = length(worldPos.xz - uTargetPosAndRipple.xz);
            float waveT = sin(dHorizT * 4.0 - t * 5.0);
            float rippleT = smoothstep(0.88, 1.0, waveT) * exp(-dHorizT * 0.22)
                          * (1.0 - smoothstep(0.15, 0.85, abs(worldPos.y - uTargetPosAndRipple.y)));

            float rip = max(rippleP, rippleT * (0.9 + 0.45 * hitPulse));
            col += hotMint * (rip * uTargetPosAndRipple.w * (0.52 + 0.28 * hitPulse) * progress);
        }
    }

    // 4. Undulating Mint-Emerald Equator Wavefront & Barrier Wall Curtain
    if (tSphere > 0.0 && (sky || tSphere <= sceneDist + 0.45)) {
        vec3 hit = camPos + rayDir * tSphere;
        vec3 relSphere = hit - center;
        float az = atan(relSphere.z, relSphere.x);

        float waveH = sin(az * 5.0 + t * 2.05) * 1.25
                    + sin(az * 11.0 - t * 3.25) * 0.46
                    + cos(az * 3.0 - t * 1.35) * 0.68;
        float equatorY = (uPlayerPosAndGrid.y - center.y) + 1.15 + waveH;
        float dy = relSphere.y - equatorY;

        float ribbonCore = exp(-abs(dy) * 3.6);
        float ribbonCorona = exp(-abs(dy) * 0.72) * 0.58;
        float curtainStreaks = 0.5 + 0.5 * sin(az * 38.0 + sin(relSphere.y * 0.8 - t * 1.8) * 2.2);
        float curtain = exp(-max(abs(dy) - 0.3, 0.0) * 0.24) * pow(curtainStreaks, 3.0) * 0.34;

        float castFlash = (1.0 - smoothstep(0.0, 0.92, progress)) * 0.65 + hitPulse * 0.28;

        vec3 waveLight = hotMint * (ribbonCore * (1.15 + 0.30 * hitPulse))
                       + accent * (ribbonCorona + curtain + castFlash);
        col += waveLight * progress;
    }

    fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
