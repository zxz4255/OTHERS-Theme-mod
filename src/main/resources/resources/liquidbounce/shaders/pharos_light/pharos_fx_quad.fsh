#version 330
#extension GL_ARB_separate_shader_objects : require

// Pharos 3D World FX Quad Fragment Shader (`pharos1.mp4` 100% Visual Match):
// Losslessly optimized: culls circular quad corners (`r > 1.0`, ~21.5% of pixels) BEFORE
// fetching & linearizing `DepthSampler` while preserving derivative uniformity (`fwidth`).

layout(location = 0) in vec2 vUvEncoded;
layout(location = 1) in vec4 vColor;
layout(location = 2) in float vForwardZ;

layout(location = 0) out vec4 fragColor;

uniform sampler2D DepthSampler;

layout(std140) uniform PharosFxQuadData {
    vec4 uVp0;
    vec4 uVp1;
    vec4 uVp2;
    vec4 uVp3;
    vec4 uFxStyle;       // x = intensity, y = timeSec, z = reticleCornerThickness, w = reticleHurtPulse
    vec4 uScreenAndProj; // x = invW, y = invH, z = proj22, w = proj32
    vec4 uDepthParams;   // x = clipZScale, y = clipZBias, z = reversedZ (>0.5), w = depthTestMode (>0.5)
};

bool isSkyDepth(float rawDepth) {
    return (uDepthParams.z > 0.5) ? (rawDepth <= 1.0e-6) : (rawDepth >= 0.999999);
}

float linearForwardZ(float rawDepth) {
    if (isSkyDepth(rawDepth)) {
        return 1.0e5;
    }
    float zNdc = rawDepth * uDepthParams.x + uDepthParams.y;
    float denom = zNdc + uScreenAndProj.z;
    if (abs(denom) < 1.0e-7) {
        return 1.0e5;
    }
    float fz = uScreenAndProj.w / denom;
    return (fz > 0.0 && fz < 1.0e5) ? fz : 1.0e5;
}

vec2 rot2d(vec2 p, float angle) {
    float c = cos(angle);
    float s = sin(angle);
    return vec2(c * p.x - s * p.y, s * p.x + c * p.y);
}

float sdRoundedCornerBracket(vec2 p, float b, float r, float armLen) {
    vec2 q = abs(p);
    vec2 c = vec2(b - r);
    vec2 rel = q - c;

    float dArc;
    if (rel.x > 0.0 && rel.y > 0.0) {
        dArc = abs(length(rel) - r);
    } else {
        float dVert = abs(q.x - b);
        float dHoriz = abs(q.y - b);
        dArc = (q.x > q.y) ? dVert : dHoriz;
    }

    float minCoord = b - armLen;
    float pastEnd = max(0.0, minCoord - max(q.x, q.y));
    float outsideBox = max(0.0, max(q.x, q.y) - (b + 0.02));
    return sqrt(dArc * dArc + pastEnd * pastEnd) + outsideBox * 0.5;
}

float evalSoftDepthFade() {
    if (uDepthParams.w <= 0.5) {
        return 1.0;
    }
    vec2 fragUv = gl_FragCoord.xy * uScreenAndProj.xy;
    float rawD = textureLod(DepthSampler, clamp(fragUv, vec2(0.0005), vec2(0.9995)), 0.0).x;
    if (isSkyDepth(rawD)) {
        return 1.0;
    }
    float fzScene = linearForwardZ(rawD);
    return smoothstep(-0.035, 0.145, fzScene - vForwardZ);
}

void main() {
    if (vForwardZ <= 0.04) {
        discard;
    }

    float intensity = uFxStyle.x;
    float timeSec = uFxStyle.y;
    vec3 tint = vColor.rgb;
    float alphaIn = vColor.a;

    vec3 outRgb = vec3(0.0);
    float glareBoost = 0.0;

    if (vUvEncoded.x < 2.0) {
        // Mode 0: Tilted Rounded-Corner 4-Bracket Target Reticle (`[ ]`)
        vec2 pRaw = vUvEncoded;
        float hurtPulse = uFxStyle.w;

        float tiltAngle = 0.315 + 0.085 * sin(timeSec * 1.85) + hurtPulse * 0.22;
        float breathScale = 1.0 + 0.028 * sin(timeSec * 3.1) - hurtPulse * 0.055;
        vec2 p = rot2d(pRaw, tiltAngle) / max(breathScale, 0.75);

        float b = 0.68;
        float cornerR = 0.115;
        float armLen = 0.285 + 0.022 * sin(timeSec * 3.4);
        float thick = max(uFxStyle.z, 0.020);

        float dBracket = sdRoundedCornerBracket(p, b, cornerR, armLen);
        float fw = max(fwidth(dBracket), 0.006);

        float softDepthFade = evalSoftDepthFade();
        if (softDepthFade <= 0.002) {
            discard;
        }

        vec2 q = abs(p);
        float boxDist = max(q.x, q.y);
        float tipTaper = smoothstep(b - armLen - 0.03, b - armLen + 0.11, boxDist);

        float coreFilament = (1.0 - smoothstep(thick * 0.38, thick * 0.85 + fw, dBracket)) * tipTaper;
        float midCushion = exp(-dBracket * 15.5) * (0.62 + 0.38 * tipTaper);
        float wideAura = exp(-dBracket * 5.2) * 0.34;
        float innerWash = (1.0 - smoothstep(0.0, b, boxDist)) * (0.035 + 0.085 * hurtPulse);

        float pulseGain = (1.0 + 0.48 * hurtPulse) * intensity * alphaIn * softDepthFade;
        vec3 whiteCore = vec3(1.0, 0.985, 1.0);
        vec3 softTint = mix(tint, vec3(0.96, 0.76, 1.0), 0.38);

        outRgb = (whiteCore * coreFilament * 0.98 + softTint * (midCushion * 0.76 + wideAura + innerWash)) * pulseGain;
        glareBoost = clamp((coreFilament * 0.92 + midCushion * 0.58 + wideAura * 0.35) * pulseGain, 0.0, 1.0);
    } else if (vUvEncoded.x < 6.0) {
        // Mode 1: Dreamy Soft-Core Luminous Hit Motes & Micro-Glints
        vec2 p = vec2(vUvEncoded.x - 4.0, vUvEncoded.y);
        float r2 = dot(p, p);
        if (r2 > 1.0) {
            discard;
        }
        float softDepthFade = evalSoftDepthFade();
        if (softDepthFade <= 0.002) {
            discard;
        }

        float r = sqrt(r2);
        vec2 pr = rot2d(p, (1.0 - alphaIn) * 1.15 + 0.38);
        vec2 apr = abs(pr);

        float pearlCore = exp(-r2 * 20.0);
        float softHalo = exp(-r * 4.2) * (1.0 - smoothstep(0.68, 1.0, r));

        float glintX = exp(-(apr.y * 20.0 + apr.x * 4.8));
        float glintY = exp(-(apr.x * 20.0 + apr.y * 4.8));
        float microGlint = (glintX + glintY) * 0.42 * (1.0 - smoothstep(0.55, 0.98, r));

        float w = intensity * alphaIn * softDepthFade;
        vec3 whiteCore = vec3(1.0, 0.98, 1.0);
        outRgb = (whiteCore * (pearlCore * 0.96 + microGlint * 0.72) + tint * (softHalo * 0.88 + microGlint * 0.38)) * w;
        glareBoost = clamp((pearlCore * 0.95 + softHalo * 0.62 + microGlint * 0.45) * w, 0.0, 1.0);
    } else if (vUvEncoded.x < 10.0) {
        // Mode 2: Expanding Ground Jump Wave
        vec2 p = vec2(vUvEncoded.x - 8.0, vUvEncoded.y);
        float rNorm = length(p);
        // Compute screen-space derivative BEFORE radial/depth discard for strict GLES 3.2 compliance
        float fw = max(fwidth(rNorm), 0.0045);
        if (rNorm > 1.0) {
            discard;
        }
        float softDepthFade = evalSoftDepthFade();
        if (softDepthFade <= 0.002) {
            discard;
        }

        float ringR = 0.675;
        float distFromRing = rNorm - ringR;
        float absDist = abs(distFromRing);

        float ringSigma = max(0.0135, fw * 1.20);
        float coreRing = exp(-pow(absDist / ringSigma, 1.85));
        float tightCushion = exp(-absDist * 17.5);

        float innerBowl = 0.0;
        if (rNorm <= ringR) {
            float uIn = rNorm / ringR;
            float fromEdge = 1.0 - uIn;
            innerBowl = exp(-fromEdge * 2.75) * smoothstep(0.0, 0.82, uIn) * 0.56;
            float subWave = exp(-abs(uIn - 0.68) * 14.0) * (1.0 - alphaIn) * 0.16;
            innerBowl += subWave;
        }

        float outerSkirt = 0.0;
        if (rNorm >= ringR) {
            float uOut = (rNorm - ringR) / (1.0 - ringR);
            outerSkirt = exp(-uOut * 2.85) * (1.0 - smoothstep(0.58, 1.0, uOut)) * 0.72;
        }

        float ang = atan(p.y, p.x);
        float progress = 1.0 - alphaIn;
        float shimmer = 1.0 + 0.13 * sin(ang * 6.0 + timeSec * 5.2) * cos(ang * 4.0 - timeSec * 3.7) * progress;

        float fadeGain = intensity * alphaIn * softDepthFade;
        vec3 whiteCore = vec3(1.0, 0.985, 1.0);
        vec3 orchidCushion = mix(tint, vec3(0.98, 0.78, 0.98), 0.45);
        vec3 violetDispersion = mix(tint, vec3(0.80, 0.54, 1.0), 0.32);

        outRgb = (
            whiteCore * (coreRing * 1.02) +
            orchidCushion * (tightCushion * 0.74 * shimmer) +
            violetDispersion * ((innerBowl + outerSkirt) * shimmer)
        ) * fadeGain;

        glareBoost = clamp((coreRing * 1.0 + tightCushion * 0.72 + (innerBowl + outerSkirt) * 0.55) * fadeGain, 0.0, 1.0);
    } else {
        // Mode 3: Chest-Centered Radial Hit Impact Highlight Glare
        vec2 p = vec2(vUvEncoded.x - 12.0, vUvEncoded.y);
        float r2 = dot(p, p);
        if (r2 > 1.0) {
            discard;
        }
        float softDepthFade = evalSoftDepthFade();
        if (softDepthFade <= 0.002) {
            discard;
        }

        float r = sqrt(r2);
        float edgeWindow = 1.0 - smoothstep(0.62, 1.0, r);
        float hotCenter = exp(-r2 * 15.0);
        float midBloom = exp(-r * 3.6) * edgeWindow;
        float wideVeil = exp(-r * 1.85) * edgeWindow * 0.52;

        float w = intensity * alphaIn * softDepthFade;
        vec3 whiteCenter = vec3(1.0, 0.975, 1.0);
        vec3 pinkMid = mix(tint, vec3(0.98, 0.74, 0.97), 0.48);

        outRgb = (whiteCenter * hotCenter * 0.88 + pinkMid * midBloom * 0.72 + tint * wideVeil) * w;
        glareBoost = clamp((hotCenter * 0.96 + midBloom * 0.78 + wideVeil * 0.52) * w, 0.0, 1.0);
    }

    if (max(max(outRgb.r, outRgb.g), max(outRgb.b, glareBoost)) < 0.0015) {
        discard;
    }

    fragColor = vec4(outRgb, glareBoost);
}
