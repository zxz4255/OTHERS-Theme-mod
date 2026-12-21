#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

uniform sampler2D earthTex;
uniform sampler2D engineTex;

layout(std140) uniform WanderingEarthData {
    vec4 params;   // x = time (sec), y = zoom (0..1), z = speedBoost (0..1), w = aspect (resW / resH)
    vec4 viewport; // xy = mouse px (bottom-left origin), zw = resolution px
};

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float hash21(vec2 p) {
    return hash12(p);
}

float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash12(i), hash12(i + vec2(1.0, 0.0)), u.x),
        mix(hash12(i + vec2(0.0, 1.0)), hash12(i + vec2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    mat2 rot = mat2(0.80, 0.60, -0.60, 0.80);
    for (int i = 0; i < 4; i++) {
        v += a * noise(p);
        p = rot * p * 2.03 + vec2(11.7, 5.3);
        a *= 0.5;
    }
    return v;
}

// Convert screen UV (bottom-left origin) to cover-fit 16:9 image UV (bottom-left origin)
vec2 coverUv16x9(vec2 uv, float screenAspect) {
    const float imgAspect = 16.0 / 9.0;
    vec2 p = uv - 0.5;
    if (screenAspect > imgAspect) {
        p.y *= imgAspect / screenAspect;
    } else {
        p.x *= screenAspect / imgAspect;
    }
    return p + 0.5;
}

// Sample a NativeImage-backed PNG texture upright (row 0 = top)
vec3 sampleTexUpright(sampler2D tex, vec2 uv) {
    vec2 clamped = clamp(uv, vec2(0.001), vec2(0.999));
    return textureLod(tex, vec2(clamped.x, 1.0 - clamped.y), 0.0).rgb;
}

// Multi-layer deep-space starfield continuously rushing RIGHT (so Earth flies LEFT forever!)
vec3 rushingStars(vec2 uv, float aspect, float time, float warp) {
    vec3 col = vec3(0.0);
    for (int layer = 0; layer < 3; layer++) {
        float fl = float(layer);
        float density = mix(22.0, 56.0, fl / 2.0);
        float speed = mix(0.022, 0.095, fl / 2.0) * (1.0 + warp * 8.0);
        // Move pattern LEFT -> stars visibly streak RIGHT past Earth!
        vec2 p = vec2(uv.x * aspect, uv.y) * density;
        p.x -= time * speed * density;

        vec2 cell = floor(p);
        vec2 f = fract(p) - 0.5;
        float rnd = hash12(cell + fl * 73.17);
        if (rnd > 0.90) {
            vec2 off = vec2(hash12(cell + 17.3) - 0.5, hash12(cell + 43.9) - 0.5) * 0.65;
            vec2 d = f - off;
            // Subtle horizontal motion streak that intensifies during warp zoom
            float streak = 1.0 + warp * mix(4.0, 14.0, fl / 2.0);
            d.x /= streak;
            float dist = length(d);
            float twinkle = 0.72 + 0.28 * sin(time * (1.8 + rnd * 4.5) + rnd * 50.0);
            float star = exp(-dist * dist * mix(160.0, 280.0, fl / 2.0)) * twinkle;
            star *= smoothstep(0.90, 0.995, rnd);
            vec3 starColor = mix(vec3(0.65, 0.88, 1.0), vec3(0.96, 0.98, 1.0), hash12(cell + 91.2));
            col += starColor * star * mix(0.55, 1.15, fl / 2.0);
        }
    }
    return col;
}

// Scene 0: Wandering Earth hurtling LEFT through deep space (based on 片尾.mp4 28s-32s)
vec3 renderEarthSpace(vec2 uv, vec2 mouseN, float aspect, float time, float zoom) {
    float easeZ = zoom * zoom * (3.0 - 2.0 * zoom);
    float zoomExp = mix(1.0, 9.5, pow(clamp(zoom, 0.0, 1.0), 2.15));

    // Subtle organic orbital drift + mouse parallax
    vec2 drift = vec2(sin(time * 0.23) * 0.004, cos(time * 0.19) * 0.005);
    vec2 parallax = (mouseN - 0.5) * vec2(0.018, 0.014) * (1.0 - easeZ);

    // Zoom anchor straight into Earth's glowing right-hemisphere planetary engine cluster
    vec2 anchor = vec2(0.455, 0.525);
    vec2 baseUv = coverUv16x9(uv, aspect);
    vec2 zUv = (baseUv - anchor - parallax * 0.5) / zoomExp + anchor + drift;

    vec3 earthCol = sampleTexUpright(earthTex, zUv);

    // Slight radial darken if zoom drifts slightly past texture border
    float inBounds = smoothstep(0.0, 0.02, zUv.x) * smoothstep(1.0, 0.98, zUv.x) *
                     smoothstep(0.0, 0.02, zUv.y) * smoothstep(1.0, 0.98, zUv.y);
    earthCol *= inBounds;

    // Enhance deep contrast & subtle icy blue atmospheric glow on bright Earth pixels
    float luma = dot(earthCol, vec3(0.299, 0.587, 0.114));
    earthCol += vec3(0.03, 0.14, 0.22) * smoothstep(0.18, 0.72, luma) * 0.35;

    // Dynamic rushing starfield flying rightward past Earth
    float warp = sin(clamp(zoom, 0.0, 1.0) * 3.14159265) * 0.9;
    vec3 stars = rushingStars(uv + parallax * 0.35, aspect, time, warp);
    // Keep stars visible mostly in dark space regions (don't clutter Earth core)
    float spaceMask = 1.0 - smoothstep(0.05, 0.30, luma);
    vec3 col = earthCol + stars * (0.28 + 0.72 * spaceMask);

    // Animated cyan-white plasma comet tail turbulence streaming backward RIGHT from Earth
    // Tuned specifically for the crisp HD wandering_earth_space.png (Earth centered, blue tail trailing right)
    vec2 tPos = zUv - vec2(0.64, 0.50);
    if (tPos.x > -0.04 && tPos.x < 0.42) {
        float xNorm = clamp((tPos.x + 0.04) / 0.46, 0.0, 1.0);
        float dy = tPos.y / mix(0.18, 0.075, xNorm);
        float cone = exp(-dy * dy * 2.1) * smoothstep(-0.04, 0.05, tPos.x) * (1.0 - smoothstep(0.70, 1.0, xNorm));

        float flow1 = fbm(vec2(tPos.x * 14.0 - time * 2.2, dy * 3.2));
        float flow2 = fbm(vec2(tPos.x * 24.0 - time * 3.6, dy * 5.8 + 3.1));
        float streak = smoothstep(0.32, 0.88, flow1 * 0.62 + flow2 * 0.38);

        vec3 plasmaCol = mix(vec3(0.10, 0.48, 0.78), vec3(0.62, 0.94, 1.0), streak);
        col += plasmaCol * cone * streak * 0.24 * (1.0 - easeZ * 0.5);
    }

    // Subtle breathing glow along the bright blue equatorial engine belt & rim
    vec2 eqPos = (zUv - vec2(0.47, 0.50)) * vec2(1.0, 0.86);
    float eqBand = exp(-pow(eqPos.x / 0.045, 2.0)) * smoothstep(0.42, 0.14, abs(eqPos.y));
    float beaconPulse = 0.72 + 0.28 * sin(time * 2.6 + zUv.y * 28.0);
    col += vec3(0.24, 0.78, 1.0) * eqBand * beaconPulse * 0.12;

    // Subtle radial warp streaks radiating from anchor during camera dive zoom
    if (zoom > 0.02 && zoom < 0.98) {
        vec2 wc = uv - 0.5;
        wc.x *= aspect;
        float ang = atan(wc.y, wc.x);
        float rad = length(wc);
        float rays = pow(abs(sin(ang * 24.0 + noise(vec2(ang * 8.0, time * 2.0)) * 3.0)), 6.0);
        rays *= smoothstep(0.08, 0.75, rad) * sin(zoom * 3.14159265);
        col += vec3(0.38, 0.78, 1.0) * rays * 0.44;
    }

    // Subtle soft edge vignette so UI text pops cleanly
    float vig = 1.0 - 0.28 * pow(length((uv - 0.5) * vec2(1.12, 1.04)), 2.2);
    return col * max(vig, 0.0);
}

float lumaMax(vec3 c) {
    return max(c.r, max(c.g, c.b));
}

// Scene 1: HD Space Elevator & Planetary Engine Concept Art (wandering_earth_engine.png)
// Preserves 100% of the crisp concept art detail with restrained atmospheric motion & cool engine glow.
vec3 renderEngineCloseup(vec2 uv, vec2 mouseN, float aspect, float time, float zoom) {
    float settle = clamp((zoom - 0.35) / 0.65, 0.0, 1.0);
    float invSettle = 1.0 - settle;

    vec2 parallax = (mouseN - 0.5) * vec2(0.015, 0.011);
    float breathZoom = 1.02 + 0.006 * sin(time * 0.38) + invSettle * 0.16;

    vec2 baseUv = coverUv16x9(uv, aspect);
    vec2 eUv = (baseUv - 0.5 - parallax) / breathZoom + 0.5;

    vec3 col = sampleTexUpright(engineTex, eUv);

    // 1) Subtle sunlit stratospheric mist drifting gently across the lower cloud deck
    float mist = fbm(vec2(eUv.x * 4.5 - time * 0.055, eUv.y * 3.5 + 1.7));
    float mistBand = smoothstep(0.15, 0.65, 1.0 - eUv.y) * smoothstep(0.36, 0.85, mist);
    col += vec3(0.76, 0.84, 0.94) * mistBand * 0.065;

    // 2) Soft cool-white breathing core glow over the distant right-hand planetary engine crater (approx 0.84, 0.60)
    vec2 engC = vec2(0.84, 0.60);
    vec2 de = (eUv - engC) * vec2(aspect / 1.777, 1.0);
    float engDist = length(de);
    float corePulse = 0.78 + 0.22 * sin(time * 2.1);
    col += vec3(0.55, 0.86, 1.0) * exp(-engDist * engDist * 38.0) * corePulse * 0.14;
    col += vec3(0.88, 0.95, 1.0) * exp(-engDist * engDist * 140.0) * corePulse * 0.18;

    // 3) Subtle drifting high-altitude dust/ice motes in the sunlight
    vec2 sp = vec2(eUv.x * aspect * 18.0 - time * 0.18, eUv.y * 12.0 - time * 0.26);
    vec2 sc = floor(sp);
    vec2 sf = fract(sp) - 0.5;
    float sr = hash12(sc + 19.4);
    if (sr > 0.92) {
        vec2 sd = sf - vec2((hash12(sc + 3.1) - 0.5) * 0.6, (hash12(sc + 8.7) - 0.5) * 0.6);
        float mote = exp(-dot(sd, sd) * 140.0) * smoothstep(0.92, 0.99, sr);
        col += vec3(0.88, 0.94, 1.0) * mote * 0.28;
    }

    // 4) Gentle darkening vignette & subtle cool cinema grade so menu text stays crisp and readable
    float vig = 1.0 - 0.34 * pow(length((uv - 0.5) * vec2(1.12, 1.04)), 2.1);
    return col * max(vig, 0.0) * 0.92;
}

void main() {
    vec2 res = max(viewport.zw, vec2(1.0));
    vec2 uv = gl_FragCoord.xy / res;
    vec2 mouseN = clamp(viewport.xy / res, vec2(0.0), vec2(1.0));
    float time = params.x;
    float zoom = clamp(params.y, 0.0, 1.0);
    float aspect = params.w > 0.01 ? params.w : (res.x / res.y);

    vec3 color;
    if (zoom <= 0.001) {
        color = renderEarthSpace(uv, mouseN, aspect, time, 0.0);
    } else if (zoom >= 0.999) {
        color = renderEngineCloseup(uv, mouseN, aspect, time, 1.0);
    } else {
        vec3 spaceCol = renderEarthSpace(uv, mouseN, aspect, time, zoom);
        vec3 engCol = renderEngineCloseup(uv, mouseN, aspect, time, zoom);
        // Smooth atmospheric breakthrough crossfade right across zoom 0.42 .. 0.74
        float blend = smoothstep(0.38, 0.72, zoom);
        color = mix(spaceCol, engCol, blend);

        // Luminous icy-blue -> warm-white atmospheric entry flash as camera dives into the engine plume
        float flash = exp(-pow((zoom - 0.54) / 0.13, 2.0));
        vec3 flashCol = mix(vec3(0.42, 0.84, 1.0), vec3(1.0, 0.86, 0.74), smoothstep(0.45, 0.65, zoom));
        color += flashCol * flash * 0.58;
    }

    fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
