#version 330
#extension GL_ARB_separate_shader_objects : require

// IceVaporBlade (水汽剑) Pass 1 & 2:
// Separable 9-tap half-res Gaussian field builder.
//   R = wide outer halo (all held items, ~30-34px full-res soft ice-white glow)
//   G = tight inner rim glow (all held items, ~10px full-res)
//   B = wide sword-only soft distance field (drives outward smoke fanning & V-notch glow)
//   A = soft-dilated sword-only silhouette (smooth edge emission without voxel jaggies)
//
// Zero-visual-loss optimizations:
// - Single-wield fast path (`uPassFlags.z > 0.5`): reuses `SrcItemTex` directly for `SrcSwordTex`
//   (cuts 9 full-res texture fetches per pixel in horizontal pass with bit-identical output).
// - Vertical pass skips 8 `edgeStep` texture fetches when `hasSword == false`.
// - Shares bilinear `w0..w4` offsets cleanly with CLAMP_TO_EDGE hardware samplers.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D SrcItemTex;
uniform sampler2D SrcSwordTex;

layout(std140) uniform IceVaporBlurData {
    vec4 uDirAndStep;   // (dirX / fullW, dirY / fullH, wideRadiusPx, tightRadiusPx)
    vec4 uPassFlags;    // (isVerticalPass 0/1, hasSword 0/1, sharesCapture 0/1, 0)
};

float sampleItemMask(vec2 uv) {
    return smoothstep(0.05, 0.35, textureLod(SrcItemTex, clamp(uv, vec2(0.0), vec2(1.0)), 0.0).a);
}

float sampleSwordMask(vec2 uv) {
    return smoothstep(0.05, 0.35, textureLod(SrcSwordTex, clamp(uv, vec2(0.0), vec2(1.0)), 0.0).a);
}

void main() {
    vec2 axis = uDirAndStep.xy;
    float wideStep = uDirAndStep.z * 0.25;   // 4 offsets span wideRadiusPx (~16.5px sigma at 1080p)
    float tightStep = uDirAndStep.w * 0.25;  // 4 offsets span tightRadiusPx (~5.0px sigma at 1080p)
    float edgeStep = max(0.6, tightStep * 0.45);
    bool isVert = uPassFlags.x > 0.5;
    bool hasSword = uPassFlags.y > 0.5;
    bool sharesCapture = hasSword && (uPassFlags.z > 0.5);

    // Normalized 9-tap Gaussian weights (sigma ~= 1.75 taps)
    const float w0 = 0.227027;
    const float w1 = 0.194595;
    const float w2 = 0.121622;
    const float w3 = 0.054054;
    const float w4 = 0.016216;

    if (!isVert) {
        float ci = sampleItemMask(texCoord);
        float cs = sharesCapture ? ci : (hasSword ? sampleSwordMask(texCoord) : 0.0);

        float sumWideI = ci * w0;
        float sumWideS = cs * w0;
        float sumTightI = ci * w0;
        float sumEdgeS = cs * w0;

        vec2 o1w = axis * wideStep;
        vec2 o2w = o1w * 2.0;
        vec2 o3w = o1w * 3.0;
        vec2 o4w = o1w * 4.0;

        sumWideI += (sampleItemMask(texCoord + o1w) + sampleItemMask(texCoord - o1w)) * w1
                  + (sampleItemMask(texCoord + o2w) + sampleItemMask(texCoord - o2w)) * w2
                  + (sampleItemMask(texCoord + o3w) + sampleItemMask(texCoord - o3w)) * w3
                  + (sampleItemMask(texCoord + o4w) + sampleItemMask(texCoord - o4w)) * w4;

        if (sharesCapture) {
            // Identical texture -> zero duplicate SrcSwordTex fetches!
            sumWideS = sumWideI;
        } else if (hasSword) {
            sumWideS += (sampleSwordMask(texCoord + o1w) + sampleSwordMask(texCoord - o1w)) * w1
                      + (sampleSwordMask(texCoord + o2w) + sampleSwordMask(texCoord - o2w)) * w2
                      + (sampleSwordMask(texCoord + o3w) + sampleSwordMask(texCoord - o3w)) * w3
                      + (sampleSwordMask(texCoord + o4w) + sampleSwordMask(texCoord - o4w)) * w4;
        }

        vec2 o1t = axis * tightStep;
        vec2 o2t = o1t * 2.0;
        vec2 o3t = o1t * 3.0;
        vec2 o4t = o1t * 4.0;
        sumTightI += (sampleItemMask(texCoord + o1t) + sampleItemMask(texCoord - o1t)) * w1
                   + (sampleItemMask(texCoord + o2t) + sampleItemMask(texCoord - o2t)) * w2
                   + (sampleItemMask(texCoord + o3t) + sampleItemMask(texCoord - o3t)) * w3
                   + (sampleItemMask(texCoord + o4t) + sampleItemMask(texCoord - o4t)) * w4;

        if (hasSword) {
            vec2 o1e = axis * edgeStep;
            vec2 o2e = o1e * 2.0;
            vec2 o3e = o1e * 3.0;
            vec2 o4e = o1e * 4.0;
            if (sharesCapture) {
                sumEdgeS += (sampleItemMask(texCoord + o1e) + sampleItemMask(texCoord - o1e)) * w1
                          + (sampleItemMask(texCoord + o2e) + sampleItemMask(texCoord - o2e)) * w2
                          + (sampleItemMask(texCoord + o3e) + sampleItemMask(texCoord - o3e)) * w3
                          + (sampleItemMask(texCoord + o4e) + sampleItemMask(texCoord - o4e)) * w4;
            } else {
                sumEdgeS += (sampleSwordMask(texCoord + o1e) + sampleSwordMask(texCoord - o1e)) * w1
                          + (sampleSwordMask(texCoord + o2e) + sampleSwordMask(texCoord - o2e)) * w2
                          + (sampleSwordMask(texCoord + o3e) + sampleSwordMask(texCoord - o3e)) * w3
                          + (sampleSwordMask(texCoord + o4e) + sampleSwordMask(texCoord - o4e)) * w4;
            }
        }

        fragColor = vec4(sumWideI, sumTightI, sumWideS, sumEdgeS);
    } else {
        vec4 c = textureLod(SrcItemTex, clamp(texCoord, vec2(0.0), vec2(1.0)), 0.0);
        float sumWideI = c.r * w0;
        float sumWideS = c.b * w0;
        float sumTightI = c.g * w0;
        float sumEdgeS = hasSword ? (c.a * w0) : 0.0;

        vec2 o1w = axis * wideStep;
        vec2 o2w = o1w * 2.0;
        vec2 o3w = o1w * 3.0;
        vec2 o4w = o1w * 4.0;

        vec4 wp1 = textureLod(SrcItemTex, clamp(texCoord + o1w, vec2(0.0), vec2(1.0)), 0.0);
        vec4 wm1 = textureLod(SrcItemTex, clamp(texCoord - o1w, vec2(0.0), vec2(1.0)), 0.0);
        vec4 wp2 = textureLod(SrcItemTex, clamp(texCoord + o2w, vec2(0.0), vec2(1.0)), 0.0);
        vec4 wm2 = textureLod(SrcItemTex, clamp(texCoord - o2w, vec2(0.0), vec2(1.0)), 0.0);
        vec4 wp3 = textureLod(SrcItemTex, clamp(texCoord + o3w, vec2(0.0), vec2(1.0)), 0.0);
        vec4 wm3 = textureLod(SrcItemTex, clamp(texCoord - o3w, vec2(0.0), vec2(1.0)), 0.0);
        vec4 wp4 = textureLod(SrcItemTex, clamp(texCoord + o4w, vec2(0.0), vec2(1.0)), 0.0);
        vec4 wm4 = textureLod(SrcItemTex, clamp(texCoord - o4w, vec2(0.0), vec2(1.0)), 0.0);
        sumWideI += (wp1.r + wm1.r) * w1 + (wp2.r + wm2.r) * w2 + (wp3.r + wm3.r) * w3 + (wp4.r + wm4.r) * w4;
        if (sharesCapture) {
            sumWideS = sumWideI;
        } else if (hasSword) {
            sumWideS += (wp1.b + wm1.b) * w1 + (wp2.b + wm2.b) * w2 + (wp3.b + wm3.b) * w3 + (wp4.b + wm4.b) * w4;
        } else {
            sumWideS = 0.0;
        }

        vec2 o1t = axis * tightStep;
        vec2 o2t = o1t * 2.0;
        vec2 o3t = o1t * 3.0;
        vec2 o4t = o1t * 4.0;
        sumTightI += (textureLod(SrcItemTex, clamp(texCoord + o1t, vec2(0.0), vec2(1.0)), 0.0).g
                    + textureLod(SrcItemTex, clamp(texCoord - o1t, vec2(0.0), vec2(1.0)), 0.0).g) * w1
                   + (textureLod(SrcItemTex, clamp(texCoord + o2t, vec2(0.0), vec2(1.0)), 0.0).g
                    + textureLod(SrcItemTex, clamp(texCoord - o2t, vec2(0.0), vec2(1.0)), 0.0).g) * w2
                   + (textureLod(SrcItemTex, clamp(texCoord + o3t, vec2(0.0), vec2(1.0)), 0.0).g
                    + textureLod(SrcItemTex, clamp(texCoord - o3t, vec2(0.0), vec2(1.0)), 0.0).g) * w3
                   + (textureLod(SrcItemTex, clamp(texCoord + o4t, vec2(0.0), vec2(1.0)), 0.0).g
                    + textureLod(SrcItemTex, clamp(texCoord - o4t, vec2(0.0), vec2(1.0)), 0.0).g) * w4;

        if (hasSword) {
            vec2 o1e = axis * edgeStep;
            vec2 o2e = o1e * 2.0;
            vec2 o3e = o1e * 3.0;
            vec2 o4e = o1e * 4.0;
            sumEdgeS += (textureLod(SrcItemTex, clamp(texCoord + o1e, vec2(0.0), vec2(1.0)), 0.0).a
                       + textureLod(SrcItemTex, clamp(texCoord - o1e, vec2(0.0), vec2(1.0)), 0.0).a) * w1
                      + (textureLod(SrcItemTex, clamp(texCoord + o2e, vec2(0.0), vec2(1.0)), 0.0).a
                       + textureLod(SrcItemTex, clamp(texCoord - o2e, vec2(0.0), vec2(1.0)), 0.0).a) * w2
                      + (textureLod(SrcItemTex, clamp(texCoord + o3e, vec2(0.0), vec2(1.0)), 0.0).a
                       + textureLod(SrcItemTex, clamp(texCoord - o3e, vec2(0.0), vec2(1.0)), 0.0).a) * w3
                      + (textureLod(SrcItemTex, clamp(texCoord + o4e, vec2(0.0), vec2(1.0)), 0.0).a
                       + textureLod(SrcItemTex, clamp(texCoord - o4e, vec2(0.0), vec2(1.0)), 0.0).a) * w4;
        }

        fragColor = vec4(clamp(sumWideI, 0.0, 1.0), clamp(sumTightI, 0.0, 1.0),
                         clamp(sumWideS, 0.0, 1.0), clamp(sumEdgeS, 0.0, 1.0));
    }
}
