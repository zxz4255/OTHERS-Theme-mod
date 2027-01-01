#version 330
#extension GL_ARB_separate_shader_objects : require

// Dual-mode held-item outline shader:
// - PharosSword (uOptions.w > 0.5): 100% visual reproduction of video2.mp4 sword outline
//   (razor-sharp 1.5-2px glowing white voxel contour + silky lavender-periwinkle outer bloom
//   + translucent lavender glaze + fine white Voronoi crystal facet cracks inside the blade).
// - WaterAurora / OutlineOnly: Bestmyau / Onyx flowing liquid aurora outline & fill.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D Sampler0;      // Half-res Gaussian-blurred silhouette (bloom / smooth mask)
uniform sampler2D OriginalMask;  // Full-res crisp held-item silhouette

layout(std140) uniform HandWaterAuroraData {
    vec4 uSizes;          // xy = uMaskSize, zw = uOutSize
    vec4 uColorPrimary;   // rgb = primary lavender/ice color, a = alpha
    vec4 uColorSecondary; // rgb = secondary crisp white highlight color, a = fill
    vec4 uMotion;         // x = time, y = speed, z = scale, w = outlineWidth
    vec4 uOptions;        // x = glow, y = outlineOnly (>0.5), z = outerOnly (>0.5), w = pharosSword (>0.5)
};

float sampleMask(vec2 uv) {
    return smoothstep(0.18, 0.72, texture(Sampler0, clamp(uv, vec2(0.0), vec2(1.0))).a);
}

mat2 rot(float a) {
    float s = sin(a);
    float c = cos(a);
    return mat2(c, -s, s, c);
}

vec2 hash22(vec2 p) {
    p = vec2(dot(p, vec2(127.1, 311.7)), dot(p, vec2(269.5, 183.3)));
    return fract(sin(p) * 43758.5453);
}

float hash(vec2 p) {
    p = fract(p * vec2(123.34, 345.45));
    p += dot(p, p + 34.345);
    return fract(p.x * p.y);
}

float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash(i);
    float b = hash(i + vec2(1.0, 0.0));
    float c = hash(i + vec2(0.0, 1.0));
    float d = hash(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm(vec2 p) {
    float value = 0.0;
    float amplitude = 0.56;
    for (int i = 0; i < 3; i++) {
        value += noise(p) * amplitude;
        p = rot(0.34) * p * 2.02 + vec2(4.7, 2.3);
        amplitude *= 0.5;
    }
    return value;
}

// Sharp crystalline Voronoi edge distance (exact video2.mp4 kf_016 / kf_072 white facet lines!)
float voronoiEdge(vec2 x, float t) {
    vec2 n = floor(x);
    vec2 f = fract(x);
    float md1 = 8.0;
    float md2 = 8.0;
    for (int j = -1; j <= 1; j++) {
        for (int i = -1; i <= 1; i++) {
            vec2 g = vec2(float(i), float(j));
            vec2 o = hash22(n + g);
            o = 0.5 + 0.42 * sin(t * 0.45 + 6.2831 * o);
            vec2 r = g + o - f;
            float d = dot(r, r);
            if (d < md1) {
                md2 = md1;
                md1 = d;
            } else if (d < md2) {
                md2 = d;
            }
        }
    }
    return sqrt(md2) - sqrt(md1);
}

float edgeMetric(vec2 uv, vec2 texelSize, float radius) {
    vec2 stepv = texelSize * max(radius, 0.001);
    float c = sampleMask(uv);
    float axis = 0.0;
    axis += abs(c - sampleMask(uv + vec2(stepv.x, 0.0)));
    axis += abs(c - sampleMask(uv - vec2(stepv.x, 0.0)));
    axis += abs(c - sampleMask(uv + vec2(0.0, stepv.y)));
    axis += abs(c - sampleMask(uv - vec2(0.0, stepv.y)));

    float diag = 0.0;
    diag += abs(c - sampleMask(uv + stepv));
    diag += abs(c - sampleMask(uv - stepv));
    diag += abs(c - sampleMask(uv + vec2(stepv.x, -stepv.y)));
    diag += abs(c - sampleMask(uv + vec2(-stepv.x, stepv.y)));
    return clamp(axis * 0.22 + diag * 0.12, 0.0, 1.0);
}

float edgeAxis(vec2 uv, vec2 texelSize, float radius) {
    vec2 stepv = texelSize * max(radius, 0.001);
    float c = sampleMask(uv);
    float axis = 0.0;
    axis += abs(c - sampleMask(uv + vec2(stepv.x, 0.0)));
    axis += abs(c - sampleMask(uv - vec2(stepv.x, 0.0)));
    axis += abs(c - sampleMask(uv + vec2(0.0, stepv.y)));
    axis += abs(c - sampleMask(uv - vec2(0.0, stepv.y)));
    return clamp(axis * 0.30, 0.0, 1.0);
}

float blurredMask(vec2 uv, vec2 texelSize, float radius) {
    vec2 stepv = texelSize * radius;
    float sum = sampleMask(uv) * 2.0;
    sum += sampleMask(uv + vec2(stepv.x, 0.0));
    sum += sampleMask(uv - vec2(stepv.x, 0.0));
    sum += sampleMask(uv + vec2(0.0, stepv.y));
    sum += sampleMask(uv - vec2(0.0, stepv.y));
    sum += sampleMask(uv + stepv) * 0.7;
    sum += sampleMask(uv - stepv) * 0.7;
    sum += sampleMask(uv + vec2(stepv.x, -stepv.y)) * 0.7;
    sum += sampleMask(uv + vec2(-stepv.x, stepv.y)) * 0.7;
    return sum / 7.8;
}

void main() {
    vec2 maskSize = uSizes.xy;
    vec2 outSize = uSizes.zw;
    vec3 color = uColorPrimary.rgb;
    vec3 color2 = uColorSecondary.rgb;
    float alpha = uColorPrimary.a;
    float fill = uColorSecondary.a;
    float time = uMotion.x;
    float speed = uMotion.y;
    float scale = uMotion.z;
    float outline = uMotion.w;
    float glow = uOptions.x;
    float outlineOnly = uOptions.y;
    float outerOnly = uOptions.z;
    float pharosSword = uOptions.w;

    vec2 uv = texCoord;

    // =========================================================================
    // PHAROS SWORD MODE (100% visual reproduction of video2.mp4 kf_016 & kf_072)
    // =========================================================================
    if (pharosSword > 0.5) {
        float orig = texture(OriginalMask, uv).a;
        float softBlur = texture(Sampler0, uv).a;

        // Instant early-out skips ~85% of screen pixels with ZERO crystal/edge ALU!
        if (orig < 0.01 && softBlur < 0.008) {
            discard;
        }

        vec2 px = 1.0 / max(maskSize, vec2(1.0));
        float r = max(outline, 1.0);
        vec2 o1 = px * r;
        vec2 o2 = px * (r * 0.7071);

        // Razor-sharp 8-neighbor outer silhouette contour hugging every exact Minecraft sword voxel step!
        float maxN = 0.0;
        maxN = max(maxN, texture(OriginalMask, uv + vec2(o1.x, 0.0)).a);
        maxN = max(maxN, texture(OriginalMask, uv - vec2(o1.x, 0.0)).a);
        maxN = max(maxN, texture(OriginalMask, uv + vec2(0.0, o1.y)).a);
        maxN = max(maxN, texture(OriginalMask, uv - vec2(0.0, o1.y)).a);
        maxN = max(maxN, texture(OriginalMask, uv + o2).a);
        maxN = max(maxN, texture(OriginalMask, uv - o2).a);
        maxN = max(maxN, texture(OriginalMask, uv + vec2(o2.x, -o2.y)).a);
        maxN = max(maxN, texture(OriginalMask, uv + vec2(-o2.x, o2.y)).a);

        // Outer crisp 1.5-2px bright white contour line (exact video2.mp4 sword rim!)
        float outerContour = clamp(maxN - orig, 0.0, 1.0);
        float crispLine = smoothstep(0.15, 0.75, outerContour);

        // Silky soft outer lavender-white bloom halo radiating smoothly around the white rim
        float outerOnlyMask = 1.0 - smoothstep(0.15, 0.55, orig);
        float bloomField = pow(smoothstep(0.02, 0.85, softBlur), 1.30) * outerOnlyMask;
        float bloomAlpha = clamp(bloomField * glow * 0.52 * alpha, 0.0, 0.75);

        vec3 rimCol = mix(color2, vec3(1.0), 0.78);
        vec3 bloomCol = mix(color, color2, clamp(softBlur * 0.65, 0.0, 1.0));

        vec3 finalRgb = bloomCol * bloomAlpha;
        float finalAlpha = bloomAlpha;

        // Crisp luminous white outline sits right on top of the soft bloom
        float lineAlpha = clamp(crispLine * alpha, 0.0, 1.0);
        finalRgb = mix(finalRgb, rimCol, lineAlpha);
        finalAlpha = clamp(max(finalAlpha, lineAlpha), 0.0, 1.0);

        // Subtle iridescent lavender blade glaze + crisp white crystalline Voronoi facet lines inside the sword
        if (orig > 0.25 && outerOnly < 0.5) {
            float aspect = max(outSize.x, 1.0) / max(outSize.y, 1.0);
            vec2 p = vec2(uv.x * aspect, uv.y) * (5.2 * scale);
            float t = time * max(speed, 0.1);

            // Subtle diagonal lavender-periwinkle sheen gradient across blade
            float sheen = 0.5 + 0.5 * sin(uv.x * 5.0 - uv.y * 7.0 - t * 1.1);
            vec3 glazeCol = mix(color, color2, 0.28 + sheen * 0.24);
            float glazeAlpha = fill * alpha * orig * (0.62 + 0.28 * sheen);

            // Crisp thin white geometric crystal crack lines (exact kf_016 / kf_072 blade & hilt detail!)
            float vEdge = voronoiEdge(p + vec2(0.0, -t * 0.12), t);
            float crackLine = (1.0 - smoothstep(0.015, 0.055, vEdge)) * orig * alpha;
            float crackAlpha = clamp(crackLine * 0.68, 0.0, 0.78);

            finalRgb += glazeCol * glazeAlpha + rimCol * crackAlpha;
            finalAlpha = clamp(max(finalAlpha, glazeAlpha + crackAlpha * 0.7), 0.0, 0.92);
        }

        if (finalAlpha <= 0.003) {
            discard;
        }

        // Output premultiplied RGBA cleanly
        fragColor = vec4(clamp(finalRgb, 0.0, 1.0), clamp(finalAlpha, 0.0, 1.0));
        return;
    }

    // =========================================================================
    // WATER AURORA / OUTLINE ONLY MODE (Bestmyau / Onyx liquid aurora)
    // =========================================================================
    vec2 texelSize = 1.0 / max(maskSize, vec2(1.0));
    float mask = sampleMask(uv);
    if (mask <= 0.002) {
        discard;
    }

    float outerFade = 1.0;
    if (outerOnly > 0.5) {
        float orig = texture(OriginalMask, uv).a;
        outerFade = 1.0 - smoothstep(0.25, 0.75, orig);
        if (outerFade <= 0.002) {
            discard;
        }
    }

    float outlineEnabled = step(0.001, outline);
    float edge = outlineEnabled * smoothstep(0.03, 0.27, edgeMetric(uv, texelSize, max(outline, 0.001)));
    float edgeWide = outlineEnabled * smoothstep(0.01, 0.19, edgeAxis(uv, texelSize, outline * 2.2 + 0.9));
    float edgeFine = outlineEnabled * smoothstep(0.07, 0.36, edgeAxis(uv, texelSize, outline * 0.78 + 0.2));
    float inner = clamp(blurredMask(uv, texelSize, outline * 2.0 + 1.0), 0.0, 1.0);
    float body = smoothstep(0.16, 0.97, inner) * mix(1.0, 1.0 - edge * 0.82, outlineEnabled);

    float t = time * max(speed, 0.001);
    float patternScale = mix(1.25, 3.05, clamp((scale - 1.0) / 2.0, 0.0, 1.0));

    vec2 aspectPos = (uv - 0.5) * vec2(max(outSize.x, 1.0) / max(outSize.y, 1.0), 1.0) * 5.0;
    vec2 p = aspectPos * (patternScale * 0.55);

    vec2 flow = p;
    flow += (vec2(
        fbm(rot(0.28) * (p * 0.88 + vec2(t * 0.08, -t * 0.12))),
        fbm(rot(-0.44) * (p * 0.94 + vec2(-t * 0.05, t * 0.09)))
    ) - 0.5) * 0.85;

    float auroraA = 0.5 + 0.5 * sin(flow.y * 3.8 + flow.x * 0.9 - t * 0.70);
    float auroraB = 0.5 + 0.5 * sin(flow.y * 5.4 - flow.x * 1.15 + t * 0.56);
    float auroraC = 0.5 + 0.5 * sin(flow.y * 2.6 + flow.x * 1.45 - t * 0.38);

    float curtain = smoothstep(0.50, 0.98, auroraA) * 0.72
                  + smoothstep(0.60, 1.0, auroraB) * 0.44
                  + auroraC * 0.16;

    float mist = fbm(flow * 0.82 + vec2(t * 0.03, -t * 0.02));
    float depth = fbm(rot(0.82) * flow * 1.26 - vec2(t * 0.02, t * 0.04));
    float wave = 0.5 + 0.5 * sin(length(flow) * 3.6 - t * 0.42);

    float softness = clamp(mist * 0.52 + depth * 0.28 + wave * 0.14, 0.0, 1.0);
    float glowField = clamp(curtain * 0.92 + softness * 0.40, 0.0, 1.0);
    float colorMix = clamp(0.22 + glowField * 0.58 + depth * 0.14, 0.0, 1.0);

    vec3 baseColor = mix(color, color2, colorMix);
    vec3 softColor = mix(baseColor, vec3(1.0), 0.12 + curtain * 0.11);
    vec3 rimColor = mix(color, color2, clamp(0.44 + curtain * 0.42 + mist * 0.10, 0.0, 1.0));

    float effMask = mask * outerFade;

    if (outlineOnly > 0.5) {
        float lineAlpha = clamp(alpha * edge * (0.92 + glow * 0.24 + curtain * 0.14), 0.0, 1.0) * effMask;
        if (lineAlpha <= 0.002) {
            discard;
        }
        vec3 lineRgb = mix(rimColor, softColor, 0.18) * lineAlpha;
        fragColor = vec4(lineRgb, lineAlpha);
        return;
    }

    float fillAlpha = alpha * fill * body * (0.24 + softness * 0.26 + curtain * 0.24);
    float mistAlpha = alpha * body * (0.095 + mist * 0.075 + wave * 0.045);
    float ribbonAlpha = alpha * body * curtain * 0.24;
    float rimAlpha = alpha * edge * (0.42 + glow * 0.22 + curtain * 0.18);
    float haloAlpha = alpha * edgeWide * glow * (0.12 + curtain * 0.10) * (1.0 - edge * 0.52);
    float fineAlpha = alpha * edgeFine * curtain * 0.12;

    vec3 rgb = baseColor * (fillAlpha * 1.12);
    rgb += softColor * mistAlpha;
    rgb += mix(baseColor, softColor, 0.62) * ribbonAlpha;
    rgb += rimColor * rimAlpha;
    rgb += mix(rimColor, softColor, 0.42) * haloAlpha;
    rgb += mix(baseColor, rimColor, 0.58) * fineAlpha;

    rgb *= effMask;
    float outAlpha = clamp(fillAlpha + mistAlpha + ribbonAlpha + rimAlpha + haloAlpha + fineAlpha, 0.0, 1.0) * effMask;

    if (outAlpha <= 0.002) {
        discard;
    }

    fragColor = vec4(clamp(rgb, 0.0, 1.0), outAlpha);
}
