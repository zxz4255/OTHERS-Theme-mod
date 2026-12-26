#version 330
#extension GL_ARB_separate_shader_objects : require

// Pharos 3D World FX Quad Fragment Shader (`pharos1.mp4` 100% Visual Match):
// Renders crisp incandescent cores + soft highlight aura into `fxEmissionTarget`
// (RGB = emission color, A = HDR highlight glare boost for the 4-level Dual-Kawase pyramid),
// with smooth soft-particle Reversed-Z depth feathering against `DepthSampler`.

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

// Smooth rounded-bend L-corner distance in the positive quadrant `q >= 0`
// Box half-extent `b`, corner bend radius `r` -> matches `pharos1.mp4`'s sleek rounded `[ ]` brackets!
float sdRoundedCornerBracket(vec2 p, float b, float r, float armLen) {
    vec2 q = abs(p);
    // Circle center of the rounded corner bend at (b - r, b - r)
    vec2 c = vec2(b - r);
    vec2 rel = q - c;

    float dArc;
    if (rel.x > 0.0 && rel.y > 0.0) {
        dArc = abs(length(rel) - r);
    } else {
        // Straight horizontal/vertical arm segments extending toward center
        float dVert = abs(q.x - b);
        float dHoriz = abs(q.y - b);
        dArc = (q.x > q.y) ? dVert : dHoriz;
    }

    // Distance past the open ends of each L-arm (`b - armLen`)
    float minCoord = b - armLen;
    float pastEnd = max(0.0, minCoord - max(q.x, q.y));
    float outsideBox = max(0.0, max(q.x, q.y) - (b + 0.02));
    return sqrt(dArc * dArc + pastEnd * pastEnd) + outsideBox * 0.5;
}

void main() {
    if (vForwardZ <= 0.04) {
        discard;
    }

    // Smooth soft-particle depth occlusion when depthTestMode > 0.5
    float softDepthFade = 1.0;
    if (uDepthParams.w > 0.5) {
        vec2 fragUv = gl_FragCoord.xy * uScreenAndProj.xy;
        float rawD = textureLod(DepthSampler, clamp(fragUv, vec2(0.0005), vec2(0.9995)), 0.0).x;
        if (!isSkyDepth(rawD)) {
            float fzScene = linearForwardZ(rawD);
            // Allow small surface contact tolerance (-0.03m) and smooth 0.16m soft-particle feather
            softDepthFade = smoothstep(-0.035, 0.145, fzScene - vForwardZ);
            if (softDepthFade <= 0.002) {
                discard;
            }
        }
    }

    float intensity = uFxStyle.x;
    float timeSec = uFxStyle.y;
    vec3 tint = vColor.rgb;
    float alphaIn = vColor.a;

    vec3 outRgb = vec3(0.0);
    float glareBoost = 0.0;

    if (vUvEncoded.x < 2.0) {
        // =====================================================================
        // Mode 0: `pharos1.mp4` Tilted Rounded-Corner 4-Bracket Target Reticle (`[ ]`)
        // =====================================================================
        vec2 pRaw = vUvEncoded; // [-1, 1]
        float hurtPulse = uFxStyle.w;

        // Signature Pharos tilted posture (~18 deg) + silky harmonic sway + hit recoil kick
        float tiltAngle = 0.315 + 0.085 * sin(timeSec * 1.85) + hurtPulse * 0.22;
        float breathScale = 1.0 + 0.028 * sin(timeSec * 3.1) - hurtPulse * 0.055;
        vec2 p = rot2d(pRaw, tiltAngle) / max(breathScale, 0.75);

        float b = 0.68;
        float cornerR = 0.115;
        float armLen = 0.285 + 0.022 * sin(timeSec * 3.4);
        float thick = max(uFxStyle.z, 0.020);

        float dBracket = sdRoundedCornerBracket(p, b, cornerR, armLen);
        float fw = max(fwidth(dBracket), 0.006);

        // Smooth tip taper toward the open gap between corners
        vec2 q = abs(p);
        float armCoord = min(q.x, q.y);
        float tipTaper = smoothstep(b - armLen - 0.03, b - armLen + 0.11, max(q.x, q.y))
                       * (1.0 - smoothstep(b - 0.04, b + 0.06, armCoord) * 0.0);

        // Razor-clean anti-aliased white filament + pastel lavender-pink optical cushion
        float coreFilament = (1.0 - smoothstep(thick * 0.38, thick * 0.85 + fw, dBracket)) * tipTaper;
        float midCushion = exp(-dBracket * 15.5) * (0.62 + 0.38 * tipTaper);
        float wideAura = exp(-dBracket * 5.2) * 0.34;

        // Subtle translucent interior lock sheen on hit
        float boxDist = max(q.x, q.y);
        float innerWash = (1.0 - smoothstep(0.0, b, boxDist)) * (0.035 + 0.085 * hurtPulse);

        float pulseGain = (1.0 + 0.48 * hurtPulse) * intensity * alphaIn * softDepthFade;
        vec3 whiteCore = vec3(1.0, 0.985, 1.0);
        vec3 softTint = mix(tint, vec3(0.96, 0.76, 1.0), 0.38);

        outRgb = (whiteCore * coreFilament * 0.98 + softTint * (midCushion * 0.76 + wideAura + innerWash)) * pulseGain;
        glareBoost = clamp((coreFilament * 0.92 + midCushion * 0.58 + wideAura * 0.35) * pulseGain, 0.0, 1.0);
    } else if (vUvEncoded.x < 6.0) {
        // =====================================================================
        // Mode 1: `pharos1.mp4` Dreamy Soft-Core Luminous Hit Motes & Micro-Glints
        // =====================================================================
        vec2 p = vec2(vUvEncoded.x - 4.0, vUvEncoded.y); // [-1, 1]
        float r = length(p);
        if (r > 1.0) {
            discard;
        }

        // Rotate gently per particle lifetime (`alphaIn` fades 1 -> 0)
        vec2 pr = rot2d(p, (1.0 - alphaIn) * 1.15 + 0.38);

        // Silky pearl-white luminous orb core + wide Gaussian-exponential lavender dispersion
        float pearlCore = exp(-r * r * 20.0);
        float softHalo = exp(-r * 4.2) * (1.0 - smoothstep(0.68, 1.0, r));

        // Delicate soft optical micro-glint (no harsh long cross spikes!)
        float glintX = exp(-abs(pr.y) * 20.0) * exp(-abs(pr.x) * 4.8);
        float glintY = exp(-abs(pr.x) * 20.0) * exp(-abs(pr.y) * 4.8);
        float microGlint = (glintX + glintY) * 0.42 * (1.0 - smoothstep(0.55, 0.98, r));

        float w = intensity * alphaIn * softDepthFade;
        vec3 whiteCore = vec3(1.0, 0.98, 1.0);
        outRgb = (whiteCore * (pearlCore * 0.96 + microGlint * 0.72) + tint * (softHalo * 0.88 + microGlint * 0.38)) * w;
        glareBoost = clamp((pearlCore * 0.95 + softHalo * 0.62 + microGlint * 0.45) * w, 0.0, 1.0);
    } else if (vUvEncoded.x < 10.0) {
        // =====================================================================
        // Mode 2: `pharos1.mp4` Expanding Ground Jump Wave (`jump_seq_167s.jpg` & `jump_seq_76s.jpg`)
        // Quad is padded (`1.48x` active ring radius) so the active wavefront sits at `ringR = 0.675`,
        // leaving generous room outside for smooth soft highlight dispersion (`柔和高光散光`)!
        // =====================================================================
        vec2 p = vec2(vUvEncoded.x - 8.0, vUvEncoded.y); // [-1, 1]
        float rNorm = length(p);
        if (rNorm > 1.0) {
            discard;
        }

        float ringR = 0.675;
        float distFromRing = rNorm - ringR;
        float absDist = abs(distFromRing);
        float fw = max(fwidth(rNorm), 0.0045);

        // 1. Screen-space anti-aliased incandescent `#FFFFFF` wavefront ring
        float ringSigma = max(0.0135, fw * 1.20);
        float coreRing = exp(-pow(absDist / ringSigma, 1.85));

        // 2. Tight inner & outer pastel pink-lavender highlight cushion (`柔和高光`)
        float tightCushion = exp(-absDist * 17.5);

        // 3. Signature Pharos Concave Inward Soft Lavender Glow Bowl (`f=5008..5018`)
        float innerBowl = 0.0;
        if (rNorm <= ringR) {
            float uIn = rNorm / ringR; // 0 at center -> 1 at ring
            float fromEdge = 1.0 - uIn;
            innerBowl = exp(-fromEdge * 2.75) * smoothstep(0.0, 0.82, uIn) * 0.56;
            // Subtle inner secondary harmonic ripple seen in early expansion frames
            float subWave = exp(-abs(uIn - 0.68) * 14.0) * (1.0 - alphaIn) * 0.16;
            innerBowl += subWave;
        }

        // 4. Wide Outward Optical Dispersion Skirt (`散光`, `0.675 .. 1.0`, zero quad-edge clip!)
        float outerSkirt = 0.0;
        if (rNorm >= ringR) {
            float uOut = (rNorm - ringR) / (1.0 - ringR); // 0 at ring -> 1 at quad border
            outerSkirt = exp(-uOut * 2.85) * (1.0 - smoothstep(0.58, 1.0, uOut)) * 0.72;
        }

        // 5. Gentle organic azimuthal plasma shimmer along the expanding halo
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
        // =====================================================================
        // Mode 3: `pharos1.mp4` Chest-Centered Radial Hit Impact Highlight Glare (`hit_seq_55s.jpg`)
        // Pure soft optical highlight flash (`柔和高光散光`) on strike — zero hard spikes!
        // =====================================================================
        vec2 p = vec2(vUvEncoded.x - 12.0, vUvEncoded.y); // [-1, 1]
        float r = length(p);
        if (r > 1.0) {
            discard;
        }

        float edgeWindow = 1.0 - smoothstep(0.62, 1.0, r);
        float hotCenter = exp(-r * r * 15.0);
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
