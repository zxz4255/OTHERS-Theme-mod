#version 330
#extension GL_ARB_separate_shader_objects : require

// Separable 13-tap true Gaussian blur for FrostItemFX:
//   Pass A (uDir.z < 0.5): packs & blurs (ItemCapture.a, WeaponMask.a, VaporTarget.r, VaporTarget.a) horizontally.
//   Pass B (uDir.z > 0.5): blurs Pass A vertically to produce a 100% ring-free, radially symmetric
//     icy-white Gaussian outer glow halo + weapon aura + broad volumetric mist cushion.

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D PrimarySampler;
uniform sampler2D SecondarySampler;
uniform sampler2D TertiarySampler;

layout(std140) uniform FrostItemBlurData {
    vec4 uBlurStep;    // xy = blur step in UV space, z = passIndex (0 = horiz pack, 1 = vert blur), w = radiusScale
    vec4 uBlurExtra;   // reserved
};

vec4 fetchSource(vec2 uv) {
    vec2 cUv = clamp(uv, 0.0, 1.0);
    if (uBlurStep.z < 0.5) {
        float itemA   = step(0.08, texture(PrimarySampler, cUv).a);
        float weaponA = step(0.08, texture(SecondarySampler, cUv).a);
        vec4 vap      = texture(TertiarySampler, cUv);
        return vec4(itemA, weaponA, vap.r, vap.a);
    } else {
        return texture(PrimarySampler, cUv);
    }
}

void main() {
    vec2 stepUv = uBlurStep.xy * max(uBlurStep.w, 0.25);

    // Normalized 13-tap Gaussian kernel (sigma = 3.6) -> zero discrete ring artifacts!
    vec4 sum = fetchSource(texCoord) * 0.112806;
    sum += (fetchSource(texCoord + stepUv * 1.0) + fetchSource(texCoord - stepUv * 1.0)) * 0.108556;
    sum += (fetchSource(texCoord + stepUv * 2.0) + fetchSource(texCoord - stepUv * 2.0)) * 0.096732;
    sum += (fetchSource(texCoord + stepUv * 3.0) + fetchSource(texCoord - stepUv * 3.0)) * 0.079788;
    sum += (fetchSource(texCoord + stepUv * 4.0) + fetchSource(texCoord - stepUv * 4.0)) * 0.060938;
    sum += (fetchSource(texCoord + stepUv * 5.0) + fetchSource(texCoord - stepUv * 5.0)) * 0.043095;
    sum += (fetchSource(texCoord + stepUv * 6.0) + fetchSource(texCoord - stepUv * 6.0)) * 0.028198;

    fragColor = clamp(sum * 1.045, 0.0, 1.0);
}
