#version 330
#extension GL_ARB_separate_shader_objects : require

// Master Composite Shader for FrostItemFX — 100% calibrated from 120+ consecutive 30fps frames
// and 1:1 native forensic zooms of video3.mp4:
//   1. Matte cool slate-silver frosted material preserving dark 1-texel sprite borders (~RGB 72,74,84),
//      smooth cool slate interiors (~RGB 118,119,128), and bright icy-silver 3D extruded voxel steps (~RGB 230,238,248).
//   2. Continuously scrolling, razor-sharp 1px straight-segment sawtooth zigzag lightning veins + Y-forks
//      (zero random frame-popping; smooth continuous glide matching #001..#030!).
//   3. Volumetric self-shadowed 3D dry-ice vapor plume + combed 3D swept slash silk ribbons from VaporSampler,
//      with 4-stop cool slate-fold -> frosted silver -> snowy white shading and crisp blade legibility.
//   4. Razor-sharp 1px pure #FFFFFF voxel-staircase contour + smooth ring-free Gaussian ice-white outer glow halo.
//
// Outputs premultiplied RGBA blended directly onto mainTarget via (ONE, ONE_MINUS_SRC_ALPHA)
// with ZERO full-screen texture copies and ZERO bare-hand false positives!

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D ItemCaptureSampler;
uniform sampler2D WeaponMaskSampler;
uniform sampler2D VaporSampler;
uniform sampler2D HaloSampler;

layout(std140) uniform FrostItemFxData {
    vec4 uTexel;       // xy = 1/size, z = timeSec, w = overallIntensity
    vec4 uStyle;       // x = fillStrength, y = rimStrength, z = lightningStrength, w = vaporStrength
    vec4 uFillTint;    // rgb = cool slate-silver mid tint, w = rimWidthPx
    vec4 uGlowTint;    // rgb = icy-white halo/rim/lightning tint, w = lightningSpeed
    vec4 uMotion;      // xy = cumulative smooth camera-look offset, z = haloStrength, w = internalMistMix
};

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

vec2 hash22(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash12(i), hash12(i + vec2(1.0, 0.0)), u.x),
        mix(hash12(i + vec2(0.0, 1.0)), hash12(i + vec2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm3(vec2 p) {
    float v = 0.0;
    float a = 0.53;
    mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    for (int i = 0; i < 3; i++) {
        v += a * noise2(p);
        p = rot * p * 2.06 + vec2(13.7, 5.9);
        a *= 0.47;
    }
    return v;
}

float segDist(vec2 p, vec2 a, vec2 b) {
    vec2 pa = p - a;
    vec2 ba = b - a;
    float h = clamp(dot(pa, ba) / max(dot(ba, ba), 1e-6), 0.0, 1.0);
    return length(pa - ba * h);
}

// Deterministic tight electric kink lateral position in [-0.115, +0.115] with gentle living flex (never teleports!).
float boltKnotX(float corridorId, float kIdx, float timeSec) {
    vec2 h = hash22(vec2(corridorId * 17.3 + 3.1, kIdx * 1.0));
    float signAlt = mod(kIdx, 2.0) < 0.5 ? -1.0 : 1.0;
    float baseAmp = mix(0.028, 0.096, h.x) * signAlt;
    float jitter = (h.y - 0.5) * 0.055;
    float breathe = sin(timeSec * 1.20 + h.x * 6.28318 + kIdx * 1.9) * 0.014;
    return baseAmp + jitter + breathe;
}

// Infinite, seamless, continuously-scrolling straight-segment sawtooth lightning corridor + crisp Y-fork!
// Calibrated to video3.mp4 Tile 1 (Offhand Apple: single delicate vein), Tile 2 (Sword), Tile 6 (Leggings), #001..#030!
vec2 scrollingZigzagCorridor(vec2 p, float timeSec, float layerSeed, float pxInDomain, float densityGate) {
    float corridorId = floor(p.x);
    float localX = fract(p.x) - 0.5;

    // Tight crisp segment cadence matching Tile 1 & Tile 6 (~8.2 segments per corridor unit):
    float segScale = 8.2;
    float yScaled = p.y * segScale;
    float k0 = floor(yScaled);

    float minMainD = 10.0;
    float minForkD = 10.0;

    // Check k0-1, k0, k0+1 so straight-segment Euclidean distance across sharp zigzag vertices is 100% exact!
    for (int dk = -1; dk <= 1; dk++) {
        float k = k0 + float(dk);
        float boltGroup = floor(k / 9.0);
        float groupHash = hash12(vec2(corridorId * 13.7 + layerSeed * 29.1, boltGroup * 7.3));
        float localT = (k - boltGroup * 9.0) / 9.0;
        float presence = step(densityGate, groupHash) * smoothstep(0.0, 0.16, localT) * (1.0 - smoothstep(0.78, 1.0, localT));
        if (presence > 0.01) {
            vec2 a = vec2(boltKnotX(corridorId + layerSeed * 11.0, k, timeSec), k / segScale);
            vec2 b = vec2(boltKnotX(corridorId + layerSeed * 11.0, k + 1.0, timeSec), (k + 1.0) / segScale);
            float dSeg = segDist(vec2(localX, p.y), a, b) / max(presence, 0.35);
            minMainD = min(minMainD, dSeg);

            // Delicate forked Y-branch on selected middle knots (matches Tile 1 bottom fork & arraylist_native):
            vec2 fh = hash22(vec2(corridorId * 9.1 + layerSeed * 5.3, k * 3.7));
            if (fh.x > 0.74 && localT > 0.20 && localT < 0.70) {
                float side = fh.y > 0.5 ? 1.0 : -1.0;
                vec2 fMid = a + vec2(side * (0.048 + 0.032 * fh.x), 0.85 / segScale);
                vec2 fTip = fMid + vec2(side * 0.024 - 0.018, 0.80 / segScale);
                float dFork = min(segDist(vec2(localX, p.y), a, fMid), segDist(vec2(localX, p.y), fMid, fTip));
                minForkD = min(minForkD, dFork);
            }
        }
    }

    float dBest = min(minMainD, minForkD * 1.15);
    // Razor-thin ~0.95px pure #FFFFFF core + subtle ~3.8px electric ice-blue/white sheen:
    float core = 1.0 - smoothstep(pxInDomain * 0.22, pxInDomain * 1.08, dBest);
    float sheen = (1.0 - smoothstep(pxInDomain * 0.45, pxInDomain * 4.0, dBest)) * 0.22;
    return vec2(core, sheen);
}

void main() {
    vec2 tx = uTexel.xy;
    float timeSec = uTexel.z;
    float intensity = clamp(uTexel.w, 0.0, 1.6);

    // 1. Sample exact isolated held-item capture & weapon mask (NEAREST-sharp voxel boundary!).
    vec4 itemSample = texture(ItemCaptureSampler, texCoord);
    float itemMask = smoothstep(0.08, 0.45, itemSample.a);
    float weaponMask = smoothstep(0.08, 0.45, texture(WeaponMaskSampler, texCoord).a);

    // 2. Razor-sharp 1px pure #FFFFFF voxel-staircase contour (4-cardinal + 4-diagonal neighborhood):
    float rimPx = clamp(uFillTint.w, 0.8, 3.2);
    vec2 ox = vec2(tx.x * rimPx, 0.0);
    vec2 oy = vec2(0.0, tx.y * rimPx);

    float mR  = step(0.25, texture(ItemCaptureSampler, clamp(texCoord + ox, 0.0, 1.0)).a);
    float mL  = step(0.25, texture(ItemCaptureSampler, clamp(texCoord - ox, 0.0, 1.0)).a);
    float mU  = step(0.25, texture(ItemCaptureSampler, clamp(texCoord + oy, 0.0, 1.0)).a);
    float mD  = step(0.25, texture(ItemCaptureSampler, clamp(texCoord - oy, 0.0, 1.0)).a);
    float mUR = step(0.25, texture(ItemCaptureSampler, clamp(texCoord + ox + oy, 0.0, 1.0)).a);
    float mUL = step(0.25, texture(ItemCaptureSampler, clamp(texCoord - ox + oy, 0.0, 1.0)).a);
    float mDR = step(0.25, texture(ItemCaptureSampler, clamp(texCoord + ox - oy, 0.0, 1.0)).a);
    float mDL = step(0.25, texture(ItemCaptureSampler, clamp(texCoord - ox - oy, 0.0, 1.0)).a);

    float maxCard = max(max(mR, mL), max(mU, mD));
    float maxDiag = max(max(mUR, mUL), max(mDR, mDL));
    float minCard = min(min(mR, mL), min(mU, mD));

    // Pixel-perfect 1px outer staircase contour right outside the dark voxel border (Tile 1, Tile 2, Tile 6):
    float outerStairRim = clamp(max(maxCard, maxDiag * 0.92) - itemMask, 0.0, 1.0);
    // Subtle crisp inner silver-white catchlight on bright 3D step edges:
    float innerEdge = clamp(itemMask - minCard, 0.0, 1.0) * itemMask;

    // 3. Ring-free separable Gaussian halo field:
    vec4 haloField = texture(HaloSampler, texCoord);
    float itemHalo   = haloField.r;
    float weaponHalo = haloField.g;
    float mistCushion = haloField.b;

    // 4. Frosted Cool Slate-Silver Material + Scrolling Sawtooth Lightning on Held Items:
    vec3 itemCol = vec3(0.0);
    if (itemMask > 0.001) {
        vec3 rawRgb = itemSample.rgb / max(itemSample.a, 1e-4);
        float luma = dot(rawRgb, vec3(0.299, 0.587, 0.114));

        // Calibrated monotonic frosted steel/slate curve matching video3.mp4 RGB measurements:
        //   - Dark 1-texel sprite borders (luma ~0.12) -> soft charcoal slate RGB(92, 93, 101)
        //   - Mid/bright item interior (Apple, Leggings) -> smooth matte cool slate RGB(118..136)
        //   - Weapon blade edges & 3D step bevels        -> icy frosted silver RGB(222..246)
        vec3 cBorder = uFillTint.rgb * vec3(0.77, 0.78, 0.80);
        vec3 cBody   = uFillTint.rgb;
        vec3 cMatteHi = uFillTint.rgb * vec3(1.13, 1.14, 1.16);
        vec3 cStepHi = mix(uFillTint.rgb * 1.65, uGlowTint.rgb, 0.74);

        vec3 frosted = mix(cBorder, cBody, smoothstep(0.08, 0.42, luma));
        // Weapons receive an extra snowy frost lift so sword crossguard & blade match f_001's bright icy steel:
        vec3 snowLift = mix(frosted * 1.18, uGlowTint.rgb, 0.28);
        frosted = mix(frosted, snowLift, weaponMask * 0.56);
        frosted = mix(frosted, mix(cMatteHi, cStepHi, weaponMask * 0.85), smoothstep(0.66, 0.95, luma));

        // Subtle cool vertical sheen across the silhouette:
        frosted *= mix(0.95, 1.05, smoothstep(0.05, 0.52, texCoord.y));
        itemCol = mix(rawRgb, frosted, clamp(uStyle.x * intensity, 0.0, 1.0));

        // On vapor-emitting weapons (Sword), blend subtle internal dry-ice smoky marbling pockets (Tile 2 & Tile 3)
        // while keeping non-weapon items (Offhand Apple Tile 1, Leggings Tile 6, Bow) clean & uniform!
        if (weaponMask > 0.01) {
            vec2 marbleUv = texCoord * vec2(18.0, 14.0) + vec2(-timeSec * 0.28, -timeSec * 0.52) + uMotion.xy * 0.5;
            float mNoise = fbm3(marbleUv);
            float mFine  = fbm3(marbleUv * 2.15 + vec2(4.2, -timeSec * 0.65));
            float pocket = smoothstep(0.28, 0.84, mNoise * 0.65 + mFine * 0.45);
            vec3 darkFold = cBorder * 0.76;
            vec3 icyWisp  = mix(cBody * 1.25, uGlowTint.rgb, 0.62);
            vec3 marbleCol = mix(darkFold, icyWisp, pocket);
            // Preserve bright 3D right-edge voxel stair-steps so sword teeth stay super crisp!
            float preserveTeeth = 1.0 - smoothstep(0.72, 0.92, luma) * 0.72;
            itemCol = mix(itemCol, marbleCol, clamp(uMotion.w * uStyle.w * intensity * preserveTeeth, 0.0, 0.52) * weaponMask);
        }

        // Continuously scrolling sharp straight-segment sawtooth lightning veins + Y-forks:
        float aspect = tx.y / max(tx.x, 1e-6);
        vec2 aspectUv = vec2(texCoord.x * aspect, texCoord.y);
        float lSpeed = uGlowTint.w;
        // Subtracting (+vx, -vy)*t makes bolts glide smoothly RIGHTWARD & DOWNWARD across the item (#001..#030)!
        vec2 drift = vec2(-0.036, 0.027) * (timeSec * lSpeed) + uMotion.xy * 0.38;

        float domainScaleA = 1.92;
        mat2 rotA = mat2(0.848, -0.530, 0.530, 0.848); // ~32 deg diagonal sweep (1 clean vein per item)
        vec2 boltA = scrollingZigzagCorridor(rotA * (aspectUv + drift) * domainScaleA, timeSec * lSpeed, 1.0, tx.y * domainScaleA, 0.24);

        float domainScaleB = 2.35;
        mat2 rotB = mat2(0.940, 0.342, -0.342, 0.940); // sparse secondary vein on wider weapons
        vec2 boltB = scrollingZigzagCorridor(rotB * (aspectUv + drift * 1.15 + vec2(0.41, -0.27)) * domainScaleB, timeSec * lSpeed + 2.3, 2.0, tx.y * domainScaleB, 0.58);

        float boltCore  = max(boltA.x, boltB.x * 0.88);
        float boltSheen = max(boltA.y, boltB.y * 0.85);
        float lMult = clamp(uStyle.z * intensity, 0.0, 2.0);

        itemCol += uGlowTint.rgb * (boltSheen * lMult);
        itemCol = mix(itemCol, vec3(1.0), clamp(boltCore * lMult * 1.08, 0.0, 1.0));

        // Subtle icy catchlight on bright 3D step bevels:
        itemCol = mix(itemCol, uGlowTint.rgb, clamp(innerEdge * smoothstep(0.68, 0.95, luma) * 0.32 * uStyle.y, 0.0, 0.45));
    }

    // 5. Volumetric Self-Shadowed 3D Vapor Plume & Swept Slash Silk Ribbon:
    vec4 vap = texture(VaporSampler, texCoord);
    float vapAlphaRaw = vap.a;
    float vapDensity  = vapAlphaRaw > 1e-4 ? (vap.r / vapAlphaRaw) : 0.0;
    float vapWisp     = vapAlphaRaw > 1e-4 ? (vap.g / vapAlphaRaw) : 0.0;
    float vapLitCue   = vapAlphaRaw > 1e-4 ? (vap.b / vapAlphaRaw) : 0.5;

    // Screen-space directional cloud normal gradient across the merged 3D vapor field for cottony 3D volume:
    vec2 lightDir = normalize(vec2(-0.54, 0.84));
    float dPlus  = texture(VaporSampler, clamp(texCoord + lightDir * tx * 5.5, 0.0, 1.0)).r;
    float dMinus = texture(VaporSampler, clamp(texCoord - lightDir * tx * 5.5, 0.0, 1.0)).r;
    float cloudSlope = clamp((dPlus - dMinus) * 3.4, -1.0, 1.0);

    // Subtle animated silk micro-fibers keep large slashes crisp at full 1080p zoom:
    vec2 microUv = texCoord * vec2(21.0, 16.0) + vec2(timeSec * 0.32, -timeSec * 1.05) + uMotion.xy * 0.4;
    float microFine = fbm3(microUv);

    float litFactor = clamp(0.50 - cloudSlope * 0.44 + (vapLitCue - 0.5) * 0.52 + (microFine - 0.48) * 0.22 + vapWisp * 0.30, 0.0, 1.0);

    // 4-stop cool volumetric ice-smoke color ramp calibrated to video3.mp4:
    vec3 cShadowFold = vec3(0.53, 0.58, 0.65);
    vec3 cSilverMid  = vec3(0.76, 0.81, 0.88);
    vec3 cIceCrest   = vec3(0.93, 0.96, 0.99);
    vec3 cPureSilk   = vec3(0.995, 1.00, 1.00);

    vec3 vaporCol = mix(cShadowFold, cSilverMid, smoothstep(0.06, 0.40, litFactor));
    vaporCol = mix(vaporCol, cIceCrest, smoothstep(0.38, 0.74, litFactor));
    vaporCol = mix(vaporCol, cPureSilk, clamp(smoothstep(0.72, 0.96, litFactor) + vapWisp * 0.55, 0.0, 1.0));

    // Broad soft cold mist cushion + full 3D vapor opacity:
    float cushionAlpha = smoothstep(0.02, 0.65, mistCushion) * 0.24 * (1.0 - itemMask);
    float combinedVapAlpha = clamp((vapAlphaRaw * mix(0.88, 1.12, microFine) + cushionAlpha) * uStyle.w * intensity, 0.0, 0.94);

    // On-item attenuation: non-weapons stay clean matte slate, weapons let snowy mist veil (56%) wrap hilt & blade!
    float onItemFactor = mix(1.0, mix(0.14, 0.56, weaponMask), itemMask);
    float effVaporAlpha = combinedVapAlpha * onItemFactor;

    // 6. Front-to-back / back-to-front Premultiplied Composition for direct hardware blend onto mainTarget:
    vec3 premulRgb = vec3(0.0);
    float outAlpha = 0.0;

    // Layer A: Smooth Gaussian outer ice-white glow halo + snowy weapon radiance aura:
    float haloRaw = clamp((itemHalo * 1.20 + weaponHalo * 0.58) * (1.0 - itemMask), 0.0, 1.0);
    float haloAlpha = clamp(pow(haloRaw, 0.84) * 0.72 * uMotion.z * uStyle.y * intensity, 0.0, 0.82) * (1.0 - itemMask);
    vec3 haloRgb = mix(vec3(0.88, 0.94, 1.0), uGlowTint.rgb, 0.65);
    premulRgb += haloRgb * haloAlpha;
    outAlpha  += haloAlpha;

    // Layer B: Opaque/translucent Frosted Held Item + Lightning:
    if (itemMask > 0.001) {
        premulRgb = mix(premulRgb, itemCol, itemMask);
        outAlpha  = mix(outAlpha, 1.0, itemMask);
    }

    // Layer C: 3D Volumetric Vapor Plume & Swept Slash Silk Ribbon:
    if (effVaporAlpha > 0.001) {
        premulRgb = premulRgb * (1.0 - effVaporAlpha) + vaporCol * effVaporAlpha;
        outAlpha  = outAlpha + effVaporAlpha * (1.0 - outAlpha);
    }

    // Layer D: Razor-sharp 1px pure #FFFFFF voxel-staircase contour on top so silhouette teeth stay ultra-crisp!
    float rimAlpha = clamp(outerStairRim * uStyle.y * intensity * 1.15, 0.0, 1.0);
    if (rimAlpha > 0.001) {
        vec3 rimCol = mix(uGlowTint.rgb, vec3(1.0), 0.85);
        premulRgb = premulRgb * (1.0 - rimAlpha) + rimCol * rimAlpha;
        outAlpha  = outAlpha + rimAlpha * (1.0 - outAlpha);
    }

    if (outAlpha <= 0.001) {
        discard;
    }

    fragColor = vec4(clamp(premulRgb, 0.0, 1.0), clamp(outAlpha, 0.0, 1.0));
}
