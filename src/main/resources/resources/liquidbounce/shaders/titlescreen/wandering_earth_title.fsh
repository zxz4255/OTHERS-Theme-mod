#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

// The Wandering Earth I / II / III dynamic title background shader (ZERO humans, pure cosmic & AI hardware).
// Cycles seamlessly every 18s (72s full loop):
//   Scene 0 (0..18s):  Earth En Route to Alpha Centauri + 10,000 Blue Plasma Engines + Navigator ISS silhouette
//   Scene 1 (18..36s): Jupiter Gravity Crisis + Great Red Spot + Roche Limit Plasma Ignition Arc
//   Scene 2 (36..54s): MOSS / 550W Crimson Optical Lidar Core + Calibration Rings + Quantum Telemetry
//   Scene 3 (54..72s): 550A Quantum Lattice + Relativistic Black Hole Horizon + WE3-GRID Geometric Cells
layout(std140) uniform ThemeBackgroundData {
    float time;
    vec2 mouse;
    vec2 resolution;
};

const float PI = 3.14159265359;
const float SCENE_LEN = 18.0;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + vec2(1.0, 0.0)), u.x),
        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    mat2 rot = mat2(0.8, 0.6, -0.6, 0.8);
    for (int i = 0; i < 5; i++) {
        v += a * noise(p);
        p = rot * p * 2.04 + vec2(1.7, 9.2);
        a *= 0.5;
    }
    return v;
}

vec3 starField(vec2 uv, float t, float drift) {
    vec3 col = vec3(0.0);
    for (int l = 0; l < 3; l++) {
        float scale = 55.0 + float(l) * 48.0;
        vec2 p = uv * scale + vec2(t * drift * (0.3 + 0.25 * float(l)), float(l) * 19.3);
        vec2 id = floor(p);
        vec2 gv = fract(p) - 0.5;
        float h = hash21(id + float(l) * 113.1);
        if (h > 0.90) {
            vec2 off = (vec2(hash21(id + 3.1), hash21(id + 7.7)) - 0.5) * 0.72;
            float d = length(gv - off);
            float twinkle = 0.65 + 0.35 * sin(t * (1.8 + h * 4.5) + h * 60.0);
            float b = smoothstep(0.11, 0.0, d) * twinkle * (0.55 + 0.45 * fract(h * 17.0));
            vec3 tint = mix(vec3(0.68, 0.82, 1.0), vec3(1.0, 0.88, 0.74), fract(h * 31.3));
            col += tint * b;
        }
    }
    return col;
}

// Scene 0: Frozen Earth Heading to Alpha Centauri + Blue Earth Engine Plasma Plumes + Navigator ISS
vec3 sceneEarthCentauri(vec2 uv, vec2 m, float t) {
    vec2 par = (m - 0.5) * 0.035;
    vec3 col = vec3(0.012, 0.022, 0.042);

    // Subtle deep-space milky way nebula band
    float neb = fbm(uv * vec2(1.8, 2.8) + vec2(t * 0.01, 0.4) - par * 0.6);
    float band = exp(-pow((uv.y - uv.x * 0.36 + 0.06) * 2.7, 2.0));
    col += mix(vec3(0.03, 0.07, 0.14), vec3(0.09, 0.15, 0.24), neb) * band * 0.75;
    col += starField(uv - par * 0.5, t, 0.35);

    // Earth globe positioned right-center so left side frames the crimson narration UI cleanly
    vec2 ec = vec2(0.30, -0.04) + par;
    float r = 0.42;
    vec2 p = uv - ec;
    float dist = length(p);

    // Exhaust plasma plumes trailing left-upward from planetary engines across the frozen disk
    for (int i = 0; i < 9; i++) {
        float fi = float(i);
        float ang = -2.42 + fi * 0.19 + sin(fi * 3.1) * 0.04;
        vec2 origin = ec + vec2(cos(ang), sin(ang)) * (r * (0.86 + 0.08 * sin(fi * 2.3)));
        vec2 dir = normalize(vec2(-0.88, 0.46) + vec2(0.0, (fi - 4.0) * 0.025));
        vec2 rel = uv - origin;
        float along = dot(rel, dir);
        float perp = abs(dot(rel, vec2(-dir.y, dir.x)));
        if (along > -0.01 && along < 0.85) {
            float flicker = 0.86 + 0.14 * sin(t * 14.0 + fi * 4.7 + along * 22.0);
            float spread = 0.0045 + along * 0.032;
            float core = exp(-pow(perp / (spread * 0.35), 2.0)) * exp(-along * 3.8);
            float glow = exp(-pow(perp / spread, 2.0)) * exp(-along * 2.1);
            col += (vec3(0.55, 0.90, 1.0) * core * 1.45 + vec3(0.08, 0.46, 1.0) * glow * 0.72) * flicker;
        }
    }

    // Atmosphere halo glow
    float atmo = exp(-max(dist - r, 0.0) * 14.0) * smoothstep(r - 0.02, r + 0.005, dist);
    vec2 nrmApprox = normalize(p + 1e-5);
    float limbSun = clamp(dot(nrmApprox, normalize(vec2(0.75, 0.48))), 0.0, 1.0);
    col += mix(vec3(0.10, 0.46, 0.95), vec3(0.55, 0.86, 1.0), limbSun) * atmo * (0.45 + 0.95 * limbSun);

    // Sphere surface shading
    if (dist < r) {
        float z = sqrt(max(r * r - dist * dist, 0.0));
        vec3 n = normalize(vec3(p, z));
        vec3 sun = normalize(vec3(0.76, 0.46, 0.45));
        float diff = smoothstep(-0.18, 0.92, dot(n, sun));

        // Rotating spherical UV for icy continents & swirling storm bands
        float lon = atan(n.x, n.z) + t * 0.022;
        float lat = asin(clamp(n.y, -1.0, 1.0));
        vec2 suv = vec2(lon * 1.6, lat * 2.2);
        float land = fbm(suv * 1.45 + vec2(2.3, -1.1));
        float clouds = fbm(suv * 2.4 + vec2(-t * 0.032, 0.9));

        vec3 ocean = vec3(0.025, 0.085, 0.19);
        vec3 iceLand = vec3(0.62, 0.76, 0.88);
        vec3 albedo = mix(ocean, iceLand, smoothstep(0.42, 0.68, land));
        albedo = mix(albedo, vec3(0.90, 0.95, 1.0), smoothstep(0.48, 0.78, clouds) * 0.68);

        // Specular rim & night-side glowing cyan engine hubs
        vec3 h = normalize(sun + vec3(0.0, 0.0, 1.0));
        float spec = pow(max(dot(n, h), 0.0), 32.0) * 0.35;
        float fresnel = pow(1.0 - max(n.z, 0.0), 3.6);
        vec2 gcell = fract(suv * 7.5) - 0.5;
        float engDot = step(0.93, hash21(floor(suv * 7.5))) * smoothstep(0.20, 0.02, length(gcell));
        float nightMask = smoothstep(0.22, -0.15, dot(n, sun));

        vec3 surf = albedo * (0.045 + diff * 1.05) + vec3(0.55, 0.82, 1.0) * spec;
        surf += vec3(0.16, 0.72, 1.0) * engDot * (0.8 + 0.3 * sin(t * 7.0 + land * 20.0)) * (0.5 + 0.8 * nightMask);
        surf += mix(vec3(0.10, 0.50, 1.0), vec3(0.68, 0.92, 1.0), diff) * fresnel * 0.85;
        col = mix(col, surf, smoothstep(r, r - 0.004, dist));
    }

    // Minimalist Navigator ISS silhouette drifting along upper-right orbit
    vec2 iss = vec2(0.44 - mod(t * 0.012, 1.15) * 0.35, 0.34 + sin(t * 0.25) * 0.018) + par * 1.4;
    vec2 q = uv - iss;
    float cq = cos(-0.22), sq = sin(-0.22);
    q = vec2(cq * q.x - sq * q.y, sq * q.x + cq * q.y);
    float truss = smoothstep(0.0022, 0.0005, abs(q.y)) * step(abs(q.x), 0.10);
    float ring = smoothstep(0.0028, 0.0006, abs(length(vec2(q.x * 1.8, q.y)) - 0.026));
    float coreMod = smoothstep(0.0055, 0.001, abs(q.y)) * step(abs(q.x + 0.005), 0.022);
    float beacon = smoothstep(0.005, 0.0008, length(q - vec2(0.095, 0.0))) * (0.4 + 0.6 * step(0.5, fract(t * 1.2)));
    float issMask = clamp(truss + ring + coreMod, 0.0, 1.0);
    col = mix(col, vec3(0.84, 0.91, 0.98), issMask * 0.85);
    col += vec3(0.95, 0.16, 0.12) * beacon * 1.2;

    return col;
}

// Scene 1: Jupiter Gravity Crisis + Great Red Spot + Roche Limit Ignition Stream
vec3 sceneJupiterCrisis(vec2 uv, vec2 m, float t) {
    vec2 par = (m - 0.5) * 0.03;
    vec3 col = vec3(0.018, 0.012, 0.016) + starField(uv - par * 0.4, t, 0.2);

    // Colossal Jupiter dominating upper-right
    vec2 jc = vec2(0.60, 0.58) + par;
    float jr = 0.88;
    vec2 jp = uv - jc;
    float jd = length(jp);

    // Warm atmospheric corona
    float halo = exp(-max(jd - jr, 0.0) * 9.0) * smoothstep(jr - 0.02, jr + 0.01, jd);
    col += vec3(0.85, 0.46, 0.22) * halo * 0.65;

    if (jd < jr) {
        float jz = sqrt(max(jr * jr - jd * jd, 0.0));
        vec3 n = normalize(vec3(jp, jz));
        vec3 l = normalize(vec3(-0.68, 0.36, 0.62));
        float diff = smoothstep(-0.2, 0.95, dot(n, l));

        float bandY = n.y * 8.5 + fbm(vec2(n.x * 4.0 + t * 0.03, n.y * 10.0)) * 1.1;
        float stripe = 0.5 + 0.5 * sin(bandY * PI);
        vec3 jCol = mix(vec3(0.38, 0.19, 0.11), vec3(0.84, 0.64, 0.46), stripe);
        jCol = mix(jCol, vec3(0.72, 0.33, 0.18), fbm(vec2(n.x * 6.0 + t * 0.04, n.y * 14.0)) * 0.55);

        // Great Red Spot
        vec2 grsP = (uv - (jc + vec2(-0.34, -0.34))) / vec2(0.14, 0.075);
        float grs = exp(-dot(grsP, grsP) * 2.2);
        jCol = mix(jCol, vec3(0.86, 0.24, 0.12), grs * 0.82);

        float rim = pow(1.0 - max(n.z, 0.0), 3.2);
        jCol = jCol * (0.10 + diff * 0.95) + vec3(0.95, 0.62, 0.35) * rim * 0.52;
        col = mix(col, jCol, smoothstep(jr, jr - 0.005, jd));
    }

    // Tiny Earth near lower-left connected by roaring gas-transfer ignition plume
    vec2 ec = vec2(-0.28, -0.26) + par * 1.5;
    float er = 0.105;
    vec2 dir = normalize(jc - ec);
    vec2 rel = uv - ec;
    float along = dot(rel, dir);
    float perp = abs(dot(rel, vec2(-dir.y, dir.x)) - sin(along * 9.0 - t * 2.6) * 0.014);
    float bridgeLen = length(jc - ec) - jr * 0.92;
    if (along > er * 0.7 && along < bridgeLen) {
        float w = 0.010 + along * 0.036;
        float stream = exp(-pow(perp / w, 2.0)) * (0.75 + 0.25 * sin(along * 30.0 - t * 14.0));
        float pulse = 0.6 + 0.4 * sin(t * 2.2);
        col += mix(vec3(0.18, 0.68, 1.0), vec3(1.0, 0.78, 0.38), smoothstep(0.15, bridgeLen, along)) * stream * (0.85 + 0.55 * pulse);
    }

    float ed = length(uv - ec);
    float eRim = exp(-max(ed - er, 0.0) * 28.0);
    col += vec3(0.28, 0.72, 1.0) * eRim * 0.85;
    if (ed < er) {
        float ez = sqrt(max(er * er - ed * ed, 0.0));
        vec3 en = normalize(vec3(uv - ec, ez));
        float ediff = smoothstep(-0.2, 0.9, dot(en, normalize(vec3(0.7, 0.4, 0.5))));
        col = mix(col, vec3(0.28, 0.54, 0.78) * (0.14 + ediff * 0.95) + vec3(0.35, 0.82, 1.0) * pow(1.0 - en.z, 2.5), smoothstep(er, er - 0.003, ed));
    }

    // Subtle dashed Roche Limit warning arc
    float roche = abs(jd - (jr + 0.14));
    float ang = atan(jp.y, jp.x);
    float dash = smoothstep(0.0, 0.1, sin(ang * 44.0));
    col += vec3(0.90, 0.16, 0.12) * smoothstep(0.0022, 0.0005, roche) * dash * 0.55;
    return col;
}

// Scene 2: MOSS / 550W Glowing Crimson Optical Lidar Core
vec3 sceneMossCore(vec2 uv, vec2 m, float t) {
    vec2 par = (m - 0.5) * 0.04;
    vec2 p = uv - vec2(0.24, 0.0) - par;
    float d = length(p);
    float ang = atan(p.y, p.x);

    vec3 col = vec3(0.014, 0.016, 0.022);
    // Subtle precision architectural grid
    vec2 grid = abs(fract(uv * 16.0 - 0.5) - 0.5) / 0.012;
    col += vec3(0.05, 0.11, 0.14) * smoothstep(1.5, 0.2, min(grid.x, grid.y)) * 0.22;

    // Outer optical housing rings
    float rOuter = smoothstep(0.006, 0.001, abs(d - 0.34));
    float rMid = smoothstep(0.0035, 0.0008, abs(d - 0.26));
    float seg = step(0.18, sin(ang * 12.0 + t * 0.45));
    float rTick = smoothstep(0.004, 0.0008, abs(d - 0.30)) * seg;
    float rCounter = smoothstep(0.003, 0.0006, abs(d - 0.39)) * step(0.35, sin(ang * 24.0 - t * 0.28));

    col += vec3(0.18, 0.34, 0.40) * (rOuter * 0.7 + rMid * 0.55);
    col += vec3(0.88, 0.13, 0.10) * (rTick * 0.85 + rCounter * 0.45);

    // Dark recessed optical lens cavity
    if (d < 0.255) {
        col = mix(col, vec3(0.02, 0.012, 0.016), smoothstep(0.255, 0.248, d));
    }

    // Iconic pulsing crimson MOSS eye core
    float breathe = 0.86 + 0.14 * sin(t * 2.4);
    float eyeGlow = exp(-d * 6.5) * breathe;
    float irisRing = smoothstep(0.018, 0.002, abs(d - 0.085)) * breathe;
    float pupil = smoothstep(0.048, 0.012, d);
    float lensFlare = exp(-abs(p.y) * 90.0) * exp(-abs(p.x) * 3.8) * 0.72 * breathe;

    col += vec3(0.95, 0.10, 0.08) * (eyeGlow * 0.85 + irisRing * 1.35 + pupil * 2.2 + lensFlare);
    col += vec3(1.0, 0.62, 0.52) * smoothstep(0.018, 0.0, d) * breathe;

    // Sweeping horizontal TOF lidar scan line
    float scanY = sin(t * 0.8) * 0.55;
    col += vec3(0.85, 0.14, 0.10) * exp(-abs(uv.y - scanY) * 140.0) * 0.28;
    return col;
}

// Scene 3: 550A Quantum Lattice + Wandering Earth 3 Black Hole Horizon + WE3-GRID
vec3 sceneBlackHoleGrid(vec2 uv, vec2 m, float t) {
    vec2 par = (m - 0.5) * 0.03;
    vec3 col = vec3(0.012, 0.014, 0.018) + starField(uv - par * 0.3, t, 0.15);

    // Subtle WE3-GRID 5x7 geometric overlay blocks (zero humans, pure modular UI geometry)
    vec2 gUV = (uv + vec2(0.89, 0.5)) * vec2(2.6, 5.0);
    vec2 gId = floor(gUV);
    vec2 gF = abs(fract(gUV) - 0.5);
    float gLine = smoothstep(0.492, 0.499, max(gF.x, gF.y));
    float cellSeed = hash21(gId + floor(t * 0.18));
    if (cellSeed > 0.93) {
        col += vec3(0.85, 0.20, 0.09) * 0.09;
    } else if (cellSeed < 0.05) {
        col += vec3(0.11, 0.63, 0.71) * 0.10;
    }
    col += vec3(0.18, 0.32, 0.36) * gLine * 0.16;

    // Relativistic Black Hole horizon (Wandering Earth 3 "黑洞视界光子存储")
    vec2 bc = vec2(0.28, 0.02) + par;
    vec2 p = uv - bc;
    float d = length(p);
    float bhR = 0.145;

    // Tilted Doppler-shifted accretion disk
    vec2 dp = vec2(p.x, p.y * 4.4);
    float dd = length(dp);
    float swirl = fbm(vec2(dd * 9.0 - t * 0.22, atan(dp.y, dp.x) * 2.0 + t * 0.35));
    float disk = smoothstep(0.62, 0.20, dd) * smoothstep(bhR * 0.96, bhR * 1.45, dd) * (0.45 + 0.75 * swirl);
    float doppler = clamp(0.5 - p.x * 1.4, 0.15, 1.0);
    vec3 diskCol = mix(vec3(0.11, 0.63, 0.72), vec3(1.0, 0.48, 0.18), doppler);

    // Gravitational lensing upper/lower photon ring
    float ring = exp(-pow((d - bhR * 1.06) * 28.0, 2.0));
    col += diskCol * disk * 1.15;
    col += mix(vec3(0.95, 0.38, 0.14), vec3(0.25, 0.85, 0.95), 0.35 + 0.35 * sin(atan(p.y, p.x) * 2.0 + t)) * ring * 1.45;
    col = mix(col, vec3(0.004, 0.005, 0.008), smoothstep(bhR + 0.01, bhR - 0.008, d));
    return col;
}

vec3 sampleScene(int idx, vec2 uv, vec2 m, float t) {
    if (idx == 0) return sceneEarthCentauri(uv, m, t);
    if (idx == 1) return sceneJupiterCrisis(uv, m, t);
    if (idx == 2) return sceneMossCore(uv, m, t);
    return sceneBlackHoleGrid(uv, m, t);
}

void main() {
    vec2 res = max(resolution, vec2(1.0));
    float aspect = res.x / res.y;
    vec2 uv = (gl_FragCoord.xy / res - 0.5) * vec2(aspect, 1.0);
    vec2 m = clamp(mouse / res, 0.0, 1.0);

    float cycle = mod(max(time, 0.0), SCENE_LEN * 4.0);
    int idx = int(floor(cycle / SCENE_LEN));
    float localT = mod(cycle, SCENE_LEN);
    float fade = smoothstep(SCENE_LEN - 1.6, SCENE_LEN, localT);

    vec3 col = sampleScene(idx, uv, m, time);
    if (fade > 0.001) {
        int nextIdx = (idx + 1) - 4 * ((idx + 1) / 4);
        col = mix(col, sampleScene(nextIdx, uv, m, time), fade);
    }

    // Subtle film vignette & left-side readability gradient for crisp narration typography
    float vig = 1.0 - smoothstep(0.55, 1.42, length((gl_FragCoord.xy / res - 0.5) * vec2(1.25, 1.1)));
    float leftRead = smoothstep(0.72, 0.0, gl_FragCoord.x / res.x);
    col *= (0.45 + 0.55 * vig) * (1.0 - 0.34 * leftRead);

    // Subtle film scanline + fine grain
    float grain = (hash21(gl_FragCoord.xy + fract(time) * 97.3) - 0.5) * 0.018;
    col = clamp(col + grain, 0.0, 1.0);
    fragColor = vec4(col, 1.0);
}
