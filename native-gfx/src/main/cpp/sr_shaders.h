#pragma once

#include "sr_algorithms.h"

#include <string>

namespace smoothnya::gfx {

// =============================================================================
// License & Attribution Notice:
// - AMD FSR 1.0 EASU/RCAS and FidelityFX CAS shader mathematics are derived from
//   MIT-licensed GPUOpen-Effects/FidelityFX-FSR and FidelityFX SDK v1.1.4
//   (Copyright (c) Advanced Micro Devices, Inc., MIT License).
// - Anime4K CReLU signed feature restoration and highlight clamping concepts are
//   derived from MIT-licensed bloc97/Anime4K (Copyright (c) 2019-2021 bloc97).
// - All SmoothNya shader scaffolding and GLES/Vulkan wrappers are clean-room GPL-3.0.
// =============================================================================

inline constexpr const char* kGlesFullscreenVert = R"GLSL(#version 320 es
precision highp float;
out vec2 vUv;
void main() {
    // Fullscreen single-triangle strip without VBO allocation.
    vec2 pos = vec2((gl_VertexID == 1) ? 3.0 : -1.0,
                    (gl_VertexID == 2) ? 3.0 : -1.0);
    vUv = pos * 0.5 + 0.5;
    gl_Position = vec4(pos, 0.0, 1.0);
}
)GLSL";

inline constexpr const char* kGlesBilinearBody = R"GLSL(
uniform SAMPLER_TYPE uTex;
in vec2 vUv;
out vec4 fragColor;

void main() {
    fragColor = vec4(texture(uTex, vUv).rgb, 1.0);
}
)GLSL";

inline constexpr const char* kGlesBicubicBody = R"GLSL(
uniform SAMPLER_TYPE uTex;
uniform vec4 uDimensions; // xy = srcSize, zw = 1.0 / srcSize
in vec2 vUv;
out vec4 fragColor;

float catmullRom(float x) {
    float ax = abs(x);
    if (ax < 1.0) {
        return (1.5 * ax - 2.5) * ax * ax + 1.0;
    } else if (ax < 2.0) {
        return ((-0.5 * ax + 2.5) * ax - 4.0) * ax + 2.0;
    }
    return 0.0;
}

void main() {
    vec2 srcPos = vUv * uDimensions.xy - 0.5;
    vec2 base = floor(srcPos);
    vec2 frac = srcPos - base;

    vec3 acc = vec3(0.0);
    float sumW = 0.0;
    for (int ky = -1; ky <= 2; ++ky) {
        float wy = catmullRom(float(ky) - frac.y);
        for (int kx = -1; kx <= 2; ++kx) {
            float w = catmullRom(float(kx) - frac.x) * wy;
            vec2 sampleUv = clamp((base + vec2(float(kx), float(ky)) + 0.5) * uDimensions.zw,
                                  uDimensions.zw * 0.5, 1.0 - uDimensions.zw * 0.5);
            acc += texture(uTex, sampleUv).rgb * w;
            sumW += w;
        }
    }
    fragColor = vec4(clamp(acc / max(sumW, 1e-5), 0.0, 1.0), 1.0);
}
)GLSL";

inline constexpr const char* kGlesLanczos2Body = R"GLSL(
uniform SAMPLER_TYPE uTex;
uniform vec4 uDimensions; // xy = srcSize, zw = 1.0 / srcSize
in vec2 vUv;
out vec4 fragColor;

const float kPi = 3.14159265359;

float lanczos2(float x) {
    float ax = abs(x);
    if (ax < 1e-5) {
        return 1.0;
    }
    if (ax >= 2.0) {
        return 0.0;
    }
    float px = kPi * ax;
    float s1 = sin(px) / px;
    float px2 = 0.5 * px;
    float s2 = sin(px2) / px2;
    return s1 * s2;
}

void main() {
    vec2 srcPos = vUv * uDimensions.xy - 0.5;
    vec2 base = floor(srcPos);
    vec2 frac = srcPos - base;

    vec3 acc = vec3(0.0);
    float sumW = 0.0;
    for (int ky = -1; ky <= 2; ++ky) {
        float wy = lanczos2(float(ky) - frac.y);
        for (int kx = -1; kx <= 2; ++kx) {
            float w = lanczos2(float(kx) - frac.x) * wy;
            vec2 sampleUv = clamp((base + vec2(float(kx), float(ky)) + 0.5) * uDimensions.zw,
                                  uDimensions.zw * 0.5, 1.0 - uDimensions.zw * 0.5);
            acc += texture(uTex, sampleUv).rgb * w;
            sumW += w;
        }
    }
    fragColor = vec4(clamp(acc / max(sumW, 1e-5), 0.0, 1.0), 1.0);
}
)GLSL";

// AMD FidelityFX CAS (MIT) - 3x3 soft min/max + better diagonals + 5-tap cross adaptive sharpen.
inline constexpr const char* kGlesCasBody = R"GLSL(
uniform SAMPLER_TYPE uTex;
uniform vec4 uConst0; // xy = inSize/outSize, zw = 0.5*in/out - 0.5
uniform vec4 uConst1; // x = peak (-1/lerp(8,5,s)), y = 8*scaleX, zw = invSrcSize
in vec2 vUv;
out vec4 fragColor;

vec3 fetchOffset(vec2 uv, vec2 off) {
    vec2 p = clamp(uv + off * uConst1.zw, uConst1.zw * 0.5, 1.0 - uConst1.zw * 0.5);
    return texture(uTex, p).rgb;
}

void main() {
    vec3 a = fetchOffset(vUv, vec2(-1.0, -1.0));
    vec3 b = fetchOffset(vUv, vec2( 0.0, -1.0));
    vec3 c = fetchOffset(vUv, vec2( 1.0, -1.0));
    vec3 d = fetchOffset(vUv, vec2(-1.0,  0.0));
    vec3 e = fetchOffset(vUv, vec2( 0.0,  0.0));
    vec3 f = fetchOffset(vUv, vec2( 1.0,  0.0));
    vec3 g = fetchOffset(vUv, vec2(-1.0,  1.0));
    vec3 h = fetchOffset(vUv, vec2( 0.0,  1.0));
    vec3 i = fetchOffset(vUv, vec2( 1.0,  1.0));

    float mnG = min(min(min(d.g, e.g), min(f.g, b.g)), h.g);
    float mnG2 = min(min(min(a.g, c.g), min(g.g, i.g)), mnG);
    mnG += mnG2;

    float mxG = max(max(max(d.g, e.g), max(f.g, b.g)), h.g);
    float mxG2 = max(max(max(a.g, c.g), max(g.g, i.g)), mxG);
    mxG += mxG2;

    float rcpMxG = (mxG > 1e-5) ? (1.0 / mxG) : 0.0;
    float ampG = sqrt(clamp(min(mnG, 2.0 - mxG) * rcpMxG, 0.0, 1.0));
    float w = ampG * uConst1.x;
    float rcpWeight = 1.0 / (1.0 + 4.0 * w);

    vec3 outCol = (w * (b + d + f + h) + e) * rcpWeight;
    fragColor = vec4(clamp(outCol, 0.0, 1.0), 1.0);
}
)GLSL";

// AMD FSR 1.0 EASU (MIT) - 12-tap directional anisotropic Lanczos2 edge reconstruction.
inline constexpr const char* kGlesFsr1EasuBody = R"GLSL(
uniform SAMPLER_TYPE uTex;
uniform vec4 uCon0;
uniform vec4 uCon1;
uniform vec4 uOutSize; // xy = outSize, zw = 1.0 / outSize
in vec2 vUv;
out vec4 fragColor;

float fastLuma2x(vec3 c) {
    return 0.5 * c.b + (0.5 * c.r + c.g);
}

vec3 fetchTexel(vec2 baseTexel, vec2 offset) {
    vec2 uv = clamp((baseTexel + offset + 0.5) * uCon1.xy, uCon1.xy * 0.5, 1.0 - uCon1.xy * 0.5);
    return texture(uTex, uv).rgb;
}

void easuSet(inout vec2 dir, inout float len, float w,
             float lA, float lB, float lC, float lD, float lE) {
    float lenX = max(abs(lD - lC), abs(lC - lB));
    float dirX = lD - lB;
    dir.x += dirX * w;
    lenX = (lenX > 1e-5) ? clamp(abs(dirX) / lenX, 0.0, 1.0) : 0.0;

    float lenY = max(abs(lE - lC), abs(lC - lA));
    float dirY = lE - lA;
    dir.y += dirY * w;
    lenY = (lenY > 1e-5) ? clamp(abs(dirY) / lenY, 0.0, 1.0) : 0.0;

    len += (lenX * lenX + lenY * lenY) * w;
}

void easuTap(inout vec3 aC, inout float aW, vec2 off, vec2 dir, vec2 len2,
             float lob, float clp, vec3 c) {
    vec2 v;
    v.x = off.x * dir.x + off.y * dir.y;
    v.y = off.x * (-dir.y) + off.y * dir.x;
    v *= len2;
    float d2 = min(dot(v, v), clp);
    float wB = 0.4 * d2 - 1.0;
    float wA = lob * d2 - 1.0;
    float w = (1.5625 * wB * wB - 0.5625) * (wA * wA);
    aC += c * w;
    aW += w;
}

void main() {
    vec2 outPix = floor(vUv * uOutSize.xy);
    vec2 pp = outPix * uCon0.xy + uCon0.zw;
    vec2 fp = floor(pp);
    vec2 frac = pp - fp;

    vec3 b = fetchTexel(fp, vec2( 0.0, -1.0));
    vec3 c = fetchTexel(fp, vec2( 1.0, -1.0));
    vec3 e = fetchTexel(fp, vec2(-1.0,  0.0));
    vec3 f = fetchTexel(fp, vec2( 0.0,  0.0));
    vec3 g = fetchTexel(fp, vec2( 1.0,  0.0));
    vec3 h = fetchTexel(fp, vec2( 2.0,  0.0));
    vec3 i = fetchTexel(fp, vec2(-1.0,  1.0));
    vec3 j = fetchTexel(fp, vec2( 0.0,  1.0));
    vec3 k = fetchTexel(fp, vec2( 1.0,  1.0));
    vec3 l = fetchTexel(fp, vec2( 2.0,  1.0));
    vec3 n = fetchTexel(fp, vec2( 0.0,  2.0));
    vec3 o = fetchTexel(fp, vec2( 1.0,  2.0));

    float bL = fastLuma2x(b);
    float cL = fastLuma2x(c);
    float eL = fastLuma2x(e);
    float fL = fastLuma2x(f);
    float gL = fastLuma2x(g);
    float hL = fastLuma2x(h);
    float iL = fastLuma2x(i);
    float jL = fastLuma2x(j);
    float kL = fastLuma2x(k);
    float lL = fastLuma2x(l);
    float nL = fastLuma2x(n);
    float oL = fastLuma2x(o);

    vec2 dir = vec2(0.0);
    float len = 0.0;
    easuSet(dir, len, (1.0 - frac.x) * (1.0 - frac.y), bL, eL, fL, gL, jL);
    easuSet(dir, len, frac.x * (1.0 - frac.y),         cL, fL, gL, hL, kL);
    easuSet(dir, len, (1.0 - frac.x) * frac.y,         fL, iL, jL, kL, nL);
    easuSet(dir, len, frac.x * frac.y,                 gL, jL, kL, lL, oL);

    float dirR2 = dot(dir, dir);
    if (dirR2 < (1.0 / 32768.0)) {
        dir = vec2(1.0, 0.0);
    } else {
        dir *= inversesqrt(dirR2);
    }

    len = len * 0.5;
    len *= len;

    float maxAbs = max(abs(dir.x), abs(dir.y));
    float stretch = (maxAbs > 1e-5) ? (dot(dir, dir) / maxAbs) : 1.0;
    vec2 len2 = vec2(1.0 + (stretch - 1.0) * len, 1.0 - 0.5 * len);
    float lob = 0.5 + (0.21 - 0.5) * len;
    float clp = 1.0 / lob;

    vec3 aC = vec3(0.0);
    float aW = 0.0;
    easuTap(aC, aW, vec2( 0.0, -1.0) - frac, dir, len2, lob, clp, b);
    easuTap(aC, aW, vec2( 1.0, -1.0) - frac, dir, len2, lob, clp, c);
    easuTap(aC, aW, vec2(-1.0,  0.0) - frac, dir, len2, lob, clp, e);
    easuTap(aC, aW, vec2( 0.0,  0.0) - frac, dir, len2, lob, clp, f);
    easuTap(aC, aW, vec2( 1.0,  0.0) - frac, dir, len2, lob, clp, g);
    easuTap(aC, aW, vec2( 2.0,  0.0) - frac, dir, len2, lob, clp, h);
    easuTap(aC, aW, vec2(-1.0,  1.0) - frac, dir, len2, lob, clp, i);
    easuTap(aC, aW, vec2( 0.0,  1.0) - frac, dir, len2, lob, clp, j);
    easuTap(aC, aW, vec2( 1.0,  1.0) - frac, dir, len2, lob, clp, k);
    easuTap(aC, aW, vec2( 2.0,  1.0) - frac, dir, len2, lob, clp, l);
    easuTap(aC, aW, vec2( 0.0,  2.0) - frac, dir, len2, lob, clp, n);
    easuTap(aC, aW, vec2( 1.0,  2.0) - frac, dir, len2, lob, clp, o);

    vec3 min4 = min(min(f, g), min(j, k));
    vec3 max4 = max(max(f, g), max(j, k));
    vec3 res = clamp(aC / max(aW, 1e-5), min4, max4);
    fragColor = vec4(clamp(res, 0.0, 1.0), 1.0);
}
)GLSL";

// AMD FSR 1.0 RCAS (MIT) - 5-tap no-clip contrast adaptive sharpening + noise attenuation.
inline constexpr const char* kGlesFsr1RcasBody = R"GLSL(
uniform SAMPLER_TYPE uTex;
uniform vec4 uRcasParams; // x = linearSharp, y = rcasLimit (0.1875), z = denoise (0/1), w = unused
uniform vec4 uInvSize;    // xy = 1.0 / texSize
in vec2 vUv;
out vec4 fragColor;

float fastLuma2x(vec3 c) {
    return 0.5 * c.b + (0.5 * c.r + c.g);
}

float channelLobe(float cb, float cd, float ce, float cf, float ch) {
    float mn4 = min(min(cb, cd), min(cf, ch));
    float mx4 = max(max(cb, cd), max(cf, ch));
    float hitMin = min(mn4, ce) / max(4.0 * mx4, 1e-5);
    float denomMax = 4.0 * mn4 - 4.0;
    float hitMax = (abs(denomMax) > 1e-5) ? ((1.0 - max(mx4, ce)) / denomMax) : 0.0;
    return max(-hitMin, hitMax);
}

void main() {
    vec2 px = uInvSize.xy;
    vec3 b = texture(uTex, clamp(vUv + vec2(0.0, -px.y), px * 0.5, 1.0 - px * 0.5)).rgb;
    vec3 d = texture(uTex, clamp(vUv + vec2(-px.x, 0.0), px * 0.5, 1.0 - px * 0.5)).rgb;
    vec3 e = texture(uTex, vUv).rgb;
    vec3 f = texture(uTex, clamp(vUv + vec2(px.x, 0.0),  px * 0.5, 1.0 - px * 0.5)).rgb;
    vec3 h = texture(uTex, clamp(vUv + vec2(0.0, px.y),  px * 0.5, 1.0 - px * 0.5)).rgb;

    float bL = fastLuma2x(b);
    float dL = fastLuma2x(d);
    float eL = fastLuma2x(e);
    float fL = fastLuma2x(f);
    float hL = fastLuma2x(h);

    float nz = 0.25 * (bL + dL + fL + hL) - eL;
    float rangeL = max(max(max(bL, dL), max(fL, hL)), eL) -
                   min(min(min(bL, dL), min(fL, hL)), eL);
    nz = clamp(abs(nz) / max(rangeL, 1e-5), 0.0, 1.0);
    nz = -0.5 * nz + 1.0;

    float lR = channelLobe(b.r, d.r, e.r, f.r, h.r);
    float lG = channelLobe(b.g, d.g, e.g, f.g, h.g);
    float lB = channelLobe(b.b, d.b, e.b, f.b, h.b);

    float lobe = max(-uRcasParams.y, min(max(lR, max(lG, lB)), 0.0)) * uRcasParams.x;
    if (uRcasParams.z > 0.5) {
        lobe *= nz;
    }

    float rcpL = 1.0 / (4.0 * lobe + 1.0);
    vec3 outCol = (lobe * (b + d + h + f) + e) * rcpL;
    fragColor = vec4(clamp(outCol, 0.0, 1.0), 1.0);
}
)GLSL";

// Anime4K Pass 1 (MIT concept): writes SIGNED edge features into GL_RGBA16F FBO so negative
// activations remain intact for Pass 2 CReLU (max(-x, 0)).
inline constexpr const char* kGlesAnime4kPass1Body = R"GLSL(
uniform SAMPLER_TYPE uTex;
uniform vec4 uDimensions; // xy = srcSize, zw = 1.0 / srcSize
in vec2 vUv;
out vec4 fragColor;

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

float sampleLuma(vec2 off) {
    vec2 p = clamp(vUv + off * uDimensions.zw, uDimensions.zw * 0.5, 1.0 - uDimensions.zw * 0.5);
    return luma(texture(uTex, p).rgb);
}

void main() {
    float tl = sampleLuma(vec2(-1.0, -1.0));
    float tc = sampleLuma(vec2( 0.0, -1.0));
    float tr = sampleLuma(vec2( 1.0, -1.0));
    float ml = sampleLuma(vec2(-1.0,  0.0));
    float mc = sampleLuma(vec2( 0.0,  0.0));
    float mr = sampleLuma(vec2( 1.0,  0.0));
    float bl = sampleLuma(vec2(-1.0,  1.0));
    float bc = sampleLuma(vec2( 0.0,  1.0));
    float br = sampleLuma(vec2( 1.0,  1.0));

    float gx = (-tl - 2.0 * ml - bl) + (tr + 2.0 * mr + br);
    float gy = (-tl - 2.0 * tc - tr) + (bl + 2.0 * bc + br);
    float lap = 4.0 * mc - (tc + ml + mr + bc);
    float maxL = max(max(max(tc, ml), max(mr, bc)), mc);

    // Output into GL_RGBA16F signed floating-point attachment (NO clamp to [0, 1]).
    fragColor = vec4(gx, gy, lap, maxL);
}
)GLSL";

// Anime4K Pass 2 (MIT concept): CReLU edge restoration + highlight clamp.
inline constexpr const char* kGlesAnime4kPass2Body = R"GLSL(
uniform SAMPLER_TYPE uTex;
uniform sampler2D uFeatTex; // Signed GL_RGBA16F intermediate from Pass 1
uniform vec4 uAnimeParams;  // x = strength (0.15..0.60)
in vec2 vUv;
out vec4 fragColor;

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

void main() {
    vec3 base = texture(uTex, vUv).rgb;
    vec4 feat = texture(uFeatTex, vUv);

    // CReLU preserves both dark outline valleys and bright highlight ridges.
    float posEdge = max(feat.z, 0.0);
    float negEdge = max(-feat.z, 0.0);
    float gradMag = clamp(length(feat.xy) * 0.5, 0.0, 1.0);
    float residual = uAnimeParams.x * gradMag * (0.45 * posEdge - 0.65 * negEdge);

    vec3 restored = clamp(base + vec3(residual), 0.0, 1.0);
    float currL = luma(restored);
    float overshoot = max(0.0, currL - feat.w);
    restored = clamp(restored - vec3(overshoot), 0.0, 1.0);

    fragColor = vec4(restored, 1.0);
}
)GLSL";

// =============================================================================
// Vulkan 1.1 GLSL Compute Shader Templates (local_size_x = 8, local_size_y = 8)
// Guarded FP16 support via SMOOTHNYA_ENABLE_FP16 for Adreno / Mali / Xclipse.
// =============================================================================

inline constexpr const char* kVkCompHeaderFp32 = R"GLSL(#version 450
layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;
#define SN_FLOAT float
#define SN_VEC2 vec2
#define SN_VEC3 vec3
#define SN_VEC4 vec4
)GLSL";

inline constexpr const char* kVkCompHeaderFp16 = R"GLSL(#version 450
#extension GL_EXT_shader_explicit_arithmetic_types_float16 : require
layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;
#define SN_FLOAT float16_t
#define SN_VEC2 f16vec2
#define SN_VEC3 f16vec3
#define SN_VEC4 f16vec4
)GLSL";

inline constexpr const char* kVkCompCommonBindings = R"GLSL(
layout(set = 0, binding = 0) uniform SrParamsUbo {
    vec4 con0;
    vec4 con1;
    vec4 con2;
    vec4 con3;
    vec4 dims;   // xy = srcSize, zw = dstSize
    vec4 params; // x = sharpness/linearSharp, y = limit(0.1875), z = denoise, w = extra
} ubo;

layout(set = 0, binding = 1) uniform sampler2D uSrcTex;
layout(set = 0, binding = 2, rgba8) uniform writeonly image2D uDstImg;
)GLSL";

inline constexpr const char* kVkCompBilinearBody = R"GLSL(
void main() {
    ivec2 coord = ivec2(gl_GlobalInvocationID.xy);
    ivec2 dstSize = ivec2(ubo.dims.zw);
    if (coord.x >= dstSize.x || coord.y >= dstSize.y) {
        return;
    }
    vec2 uv = (vec2(coord) + 0.5) / ubo.dims.zw;
    SN_VEC3 col = SN_VEC3(texture(uSrcTex, uv).rgb);
    imageStore(uDstImg, coord, vec4(vec3(col), 1.0));
}
)GLSL";

inline constexpr const char* kVkCompBicubicBody = R"GLSL(
float catmullRom(float x) {
    float ax = abs(x);
    if (ax < 1.0) return (1.5 * ax - 2.5) * ax * ax + 1.0;
    if (ax < 2.0) return ((-0.5 * ax + 2.5) * ax - 4.0) * ax + 2.0;
    return 0.0;
}

void main() {
    ivec2 coord = ivec2(gl_GlobalInvocationID.xy);
    ivec2 dstSize = ivec2(ubo.dims.zw);
    if (coord.x >= dstSize.x || coord.y >= dstSize.y) return;

    vec2 invSrc = 1.0 / ubo.dims.xy;
    vec2 srcPos = ((vec2(coord) + 0.5) / ubo.dims.zw) * ubo.dims.xy - 0.5;
    vec2 base = floor(srcPos);
    vec2 frac = srcPos - base;

    SN_VEC3 acc = SN_VEC3(0.0);
    SN_FLOAT sumW = SN_FLOAT(0.0);
    for (int ky = -1; ky <= 2; ++ky) {
        float wy = catmullRom(float(ky) - frac.y);
        for (int kx = -1; kx <= 2; ++kx) {
            SN_FLOAT w = SN_FLOAT(catmullRom(float(kx) - frac.x) * wy);
            vec2 uv = clamp((base + vec2(float(kx), float(ky)) + 0.5) * invSrc,
                            invSrc * 0.5, 1.0 - invSrc * 0.5);
            acc += SN_VEC3(texture(uSrcTex, uv).rgb) * w;
            sumW += w;
        }
    }
    vec3 outCol = clamp(vec3(acc) / max(float(sumW), 1e-5), 0.0, 1.0);
    imageStore(uDstImg, coord, vec4(outCol, 1.0));
}
)GLSL";

inline constexpr const char* kVkCompLanczos2Body = R"GLSL(
const float kPi = 3.14159265359;
float lanczos2(float x) {
    float ax = abs(x);
    if (ax < 1e-5) return 1.0;
    if (ax >= 2.0) return 0.0;
    float px = kPi * ax;
    return (sin(px) / px) * (sin(0.5 * px) / (0.5 * px));
}

void main() {
    ivec2 coord = ivec2(gl_GlobalInvocationID.xy);
    ivec2 dstSize = ivec2(ubo.dims.zw);
    if (coord.x >= dstSize.x || coord.y >= dstSize.y) return;

    vec2 invSrc = 1.0 / ubo.dims.xy;
    vec2 srcPos = ((vec2(coord) + 0.5) / ubo.dims.zw) * ubo.dims.xy - 0.5;
    vec2 base = floor(srcPos);
    vec2 frac = srcPos - base;

    SN_VEC3 acc = SN_VEC3(0.0);
    SN_FLOAT sumW = SN_FLOAT(0.0);
    for (int ky = -1; ky <= 2; ++ky) {
        float wy = lanczos2(float(ky) - frac.y);
        for (int kx = -1; kx <= 2; ++kx) {
            SN_FLOAT w = SN_FLOAT(lanczos2(float(kx) - frac.x) * wy);
            vec2 uv = clamp((base + vec2(float(kx), float(ky)) + 0.5) * invSrc,
                            invSrc * 0.5, 1.0 - invSrc * 0.5);
            acc += SN_VEC3(texture(uSrcTex, uv).rgb) * w;
            sumW += w;
        }
    }
    vec3 outCol = clamp(vec3(acc) / max(float(sumW), 1e-5), 0.0, 1.0);
    imageStore(uDstImg, coord, vec4(outCol, 1.0));
}
)GLSL";

inline constexpr const char* kVkCompCasBody = R"GLSL(
void main() {
    ivec2 coord = ivec2(gl_GlobalInvocationID.xy);
    ivec2 dstSize = ivec2(ubo.dims.zw);
    if (coord.x >= dstSize.x || coord.y >= dstSize.y) return;

    vec2 invSrc = ubo.con1.zw;
    vec2 uv = (vec2(coord) + 0.5) / ubo.dims.zw;
    SN_VEC3 a = SN_VEC3(texture(uSrcTex, clamp(uv + vec2(-1.0, -1.0) * invSrc, invSrc * 0.5, 1.0 - invSrc * 0.5)).rgb);
    SN_VEC3 b = SN_VEC3(texture(uSrcTex, clamp(uv + vec2( 0.0, -1.0) * invSrc, invSrc * 0.5, 1.0 - invSrc * 0.5)).rgb);
    SN_VEC3 c = SN_VEC3(texture(uSrcTex, clamp(uv + vec2( 1.0, -1.0) * invSrc, invSrc * 0.5, 1.0 - invSrc * 0.5)).rgb);
    SN_VEC3 d = SN_VEC3(texture(uSrcTex, clamp(uv + vec2(-1.0,  0.0) * invSrc, invSrc * 0.5, 1.0 - invSrc * 0.5)).rgb);
    SN_VEC3 e = SN_VEC3(texture(uSrcTex, uv).rgb);
    SN_VEC3 f = SN_VEC3(texture(uSrcTex, clamp(uv + vec2( 1.0,  0.0) * invSrc, invSrc * 0.5, 1.0 - invSrc * 0.5)).rgb);
    SN_VEC3 g = SN_VEC3(texture(uSrcTex, clamp(uv + vec2(-1.0,  1.0) * invSrc, invSrc * 0.5, 1.0 - invSrc * 0.5)).rgb);
    SN_VEC3 h = SN_VEC3(texture(uSrcTex, clamp(uv + vec2( 0.0,  1.0) * invSrc, invSrc * 0.5, 1.0 - invSrc * 0.5)).rgb);
    SN_VEC3 i = SN_VEC3(texture(uSrcTex, clamp(uv + vec2( 1.0,  1.0) * invSrc, invSrc * 0.5, 1.0 - invSrc * 0.5)).rgb);

    float mnG = min(min(min(float(d.g), float(e.g)), min(float(f.g), float(b.g))), float(h.g));
    mnG += min(min(min(float(a.g), float(c.g)), min(float(g.g), float(i.g))), mnG);
    float mxG = max(max(max(float(d.g), float(e.g)), max(float(f.g), float(b.g))), float(h.g));
    mxG += max(max(max(float(a.g), float(c.g)), max(float(g.g), float(i.g))), mxG);

    float amp = sqrt(clamp(min(mnG, 2.0 - mxG) / max(mxG, 1e-5), 0.0, 1.0));
    SN_FLOAT w = SN_FLOAT(amp * ubo.con1.x);
    SN_FLOAT rcpW = SN_FLOAT(1.0 / (1.0 + 4.0 * float(w)));
    vec3 outCol = clamp(vec3((w * (b + d + f + h) + e) * rcpW), 0.0, 1.0);
    imageStore(uDstImg, coord, vec4(outCol, 1.0));
}
)GLSL";

inline constexpr const char* kVkCompFsr1EasuBody = R"GLSL(
float fastLuma2x(SN_VEC3 c) {
    return 0.5 * float(c.b) + (0.5 * float(c.r) + float(c.g));
}

SN_VEC3 fetchTexel(vec2 base, vec2 off) {
    vec2 uv = clamp((base + off + 0.5) * ubo.con1.xy, ubo.con1.xy * 0.5, 1.0 - ubo.con1.xy * 0.5);
    return SN_VEC3(texture(uSrcTex, uv).rgb);
}

void easuSet(inout vec2 dir, inout float len, float w,
             float lA, float lB, float lC, float lD, float lE) {
    float lenX = max(abs(lD - lC), abs(lC - lB));
    float dirX = lD - lB;
    dir.x += dirX * w;
    lenX = (lenX > 1e-5) ? clamp(abs(dirX) / lenX, 0.0, 1.0) : 0.0;

    float lenY = max(abs(lE - lC), abs(lC - lA));
    float dirY = lE - lA;
    dir.y += dirY * w;
    lenY = (lenY > 1e-5) ? clamp(abs(dirY) / lenY, 0.0, 1.0) : 0.0;

    len += (lenX * lenX + lenY * lenY) * w;
}

void easuTap(inout SN_VEC3 aC, inout float aW, vec2 off, vec2 dir, vec2 len2,
             float lob, float clp, SN_VEC3 c) {
    vec2 v = vec2(off.x * dir.x + off.y * dir.y, off.x * (-dir.y) + off.y * dir.x) * len2;
    float d2 = min(dot(v, v), clp);
    float wB = 0.4 * d2 - 1.0;
    float wA = lob * d2 - 1.0;
    float w = (1.5625 * wB * wB - 0.5625) * (wA * wA);
    aC += c * SN_FLOAT(w);
    aW += w;
}

void main() {
    ivec2 coord = ivec2(gl_GlobalInvocationID.xy);
    ivec2 dstSize = ivec2(ubo.dims.zw);
    if (coord.x >= dstSize.x || coord.y >= dstSize.y) return;

    vec2 pp = vec2(coord) * ubo.con0.xy + ubo.con0.zw;
    vec2 fp = floor(pp);
    vec2 frac = pp - fp;

    SN_VEC3 b = fetchTexel(fp, vec2( 0.0, -1.0));
    SN_VEC3 c = fetchTexel(fp, vec2( 1.0, -1.0));
    SN_VEC3 e = fetchTexel(fp, vec2(-1.0,  0.0));
    SN_VEC3 f = fetchTexel(fp, vec2( 0.0,  0.0));
    SN_VEC3 g = fetchTexel(fp, vec2( 1.0,  0.0));
    SN_VEC3 h = fetchTexel(fp, vec2( 2.0,  0.0));
    SN_VEC3 i = fetchTexel(fp, vec2(-1.0,  1.0));
    SN_VEC3 j = fetchTexel(fp, vec2( 0.0,  1.0));
    SN_VEC3 k = fetchTexel(fp, vec2( 1.0,  1.0));
    SN_VEC3 l = fetchTexel(fp, vec2( 2.0,  1.0));
    SN_VEC3 n = fetchTexel(fp, vec2( 0.0,  2.0));
    SN_VEC3 o = fetchTexel(fp, vec2( 1.0,  2.0));

    vec2 dir = vec2(0.0);
    float len = 0.0;
    easuSet(dir, len, (1.0 - frac.x) * (1.0 - frac.y), fastLuma2x(b), fastLuma2x(e), fastLuma2x(f), fastLuma2x(g), fastLuma2x(j));
    easuSet(dir, len, frac.x * (1.0 - frac.y),         fastLuma2x(c), fastLuma2x(f), fastLuma2x(g), fastLuma2x(h), fastLuma2x(k));
    easuSet(dir, len, (1.0 - frac.x) * frac.y,         fastLuma2x(f), fastLuma2x(i), fastLuma2x(j), fastLuma2x(k), fastLuma2x(n));
    easuSet(dir, len, frac.x * frac.y,                 fastLuma2x(g), fastLuma2x(j), fastLuma2x(k), fastLuma2x(l), fastLuma2x(o));

    float dirR2 = dot(dir, dir);
    dir = (dirR2 < (1.0 / 32768.0)) ? vec2(1.0, 0.0) : (dir * inversesqrt(dirR2));
    len = (len * 0.5) * (len * 0.5);
    float stretch = dot(dir, dir) / max(max(abs(dir.x), abs(dir.y)), 1e-5);
    vec2 len2 = vec2(1.0 + (stretch - 1.0) * len, 1.0 - 0.5 * len);
    float lob = 0.5 + (0.21 - 0.5) * len;
    float clp = 1.0 / lob;

    SN_VEC3 aC = SN_VEC3(0.0);
    float aW = 0.0;
    easuTap(aC, aW, vec2( 0.0, -1.0) - frac, dir, len2, lob, clp, b);
    easuTap(aC, aW, vec2( 1.0, -1.0) - frac, dir, len2, lob, clp, c);
    easuTap(aC, aW, vec2(-1.0,  0.0) - frac, dir, len2, lob, clp, e);
    easuTap(aC, aW, vec2( 0.0,  0.0) - frac, dir, len2, lob, clp, f);
    easuTap(aC, aW, vec2( 1.0,  0.0) - frac, dir, len2, lob, clp, g);
    easuTap(aC, aW, vec2( 2.0,  0.0) - frac, dir, len2, lob, clp, h);
    easuTap(aC, aW, vec2(-1.0,  1.0) - frac, dir, len2, lob, clp, i);
    easuTap(aC, aW, vec2( 0.0,  1.0) - frac, dir, len2, lob, clp, j);
    easuTap(aC, aW, vec2( 1.0,  1.0) - frac, dir, len2, lob, clp, k);
    easuTap(aC, aW, vec2( 2.0,  1.0) - frac, dir, len2, lob, clp, l);
    easuTap(aC, aW, vec2( 0.0,  2.0) - frac, dir, len2, lob, clp, n);
    easuTap(aC, aW, vec2( 1.0,  2.0) - frac, dir, len2, lob, clp, o);

    vec3 min4 = min(min(vec3(f), vec3(g)), min(vec3(j), vec3(k)));
    vec3 max4 = max(max(vec3(f), vec3(g)), max(vec3(j), vec3(k)));
    vec3 outCol = clamp(vec3(aC) / max(aW, 1e-5), min4, max4);
    imageStore(uDstImg, coord, vec4(clamp(outCol, 0.0, 1.0), 1.0));
}
)GLSL";

inline constexpr const char* kVkCompFsr1RcasBody = R"GLSL(
float fastLuma2x(SN_VEC3 c) {
    return 0.5 * float(c.b) + (0.5 * float(c.r) + float(c.g));
}

float channelLobe(float cb, float cd, float ce, float cf, float ch) {
    float mn4 = min(min(cb, cd), min(cf, ch));
    float mx4 = max(max(cb, cd), max(cf, ch));
    float hitMin = min(mn4, ce) / max(4.0 * mx4, 1e-5);
    float denomMax = 4.0 * mn4 - 4.0;
    float hitMax = (abs(denomMax) > 1e-5) ? ((1.0 - max(mx4, ce)) / denomMax) : 0.0;
    return max(-hitMin, hitMax);
}

void main() {
    ivec2 coord = ivec2(gl_GlobalInvocationID.xy);
    ivec2 dstSize = ivec2(ubo.dims.zw);
    if (coord.x >= dstSize.x || coord.y >= dstSize.y) return;

    vec2 px = 1.0 / ubo.dims.zw;
    vec2 uv = (vec2(coord) + 0.5) * px;
    SN_VEC3 b = SN_VEC3(texture(uSrcTex, clamp(uv + vec2(0.0, -px.y), px * 0.5, 1.0 - px * 0.5)).rgb);
    SN_VEC3 d = SN_VEC3(texture(uSrcTex, clamp(uv + vec2(-px.x, 0.0), px * 0.5, 1.0 - px * 0.5)).rgb);
    SN_VEC3 e = SN_VEC3(texture(uSrcTex, uv).rgb);
    SN_VEC3 f = SN_VEC3(texture(uSrcTex, clamp(uv + vec2(px.x, 0.0),  px * 0.5, 1.0 - px * 0.5)).rgb);
    SN_VEC3 h = SN_VEC3(texture(uSrcTex, clamp(uv + vec2(0.0, px.y),  px * 0.5, 1.0 - px * 0.5)).rgb);

    float bL = fastLuma2x(b), dL = fastLuma2x(d), eL = fastLuma2x(e), fL = fastLuma2x(f), hL = fastLuma2x(h);
    float nz = 0.25 * (bL + dL + fL + hL) - eL;
    float rangeL = max(max(max(bL, dL), max(fL, hL)), eL) - min(min(min(bL, dL), min(fL, hL)), eL);
    nz = -0.5 * clamp(abs(nz) / max(rangeL, 1e-5), 0.0, 1.0) + 1.0;

    float lR = channelLobe(float(b.r), float(d.r), float(e.r), float(f.r), float(h.r));
    float lG = channelLobe(float(b.g), float(d.g), float(e.g), float(f.g), float(h.g));
    float lB = channelLobe(float(b.b), float(d.b), float(e.b), float(f.b), float(h.b));
    float lobe = max(-ubo.params.y, min(max(lR, max(lG, lB)), 0.0)) * ubo.params.x;
    if (ubo.params.z > 0.5) lobe *= nz;

    SN_FLOAT l = SN_FLOAT(lobe);
    SN_FLOAT rcpL = SN_FLOAT(1.0 / (4.0 * lobe + 1.0));
    vec3 outCol = clamp(vec3((l * (b + d + h + f) + e) * rcpL), 0.0, 1.0);
    imageStore(uDstImg, coord, vec4(outCol, 1.0));
}
)GLSL";

inline constexpr const char* kVkCompAnime4kPass1Bindings = R"GLSL(
layout(set = 0, binding = 0) uniform SrParamsUbo {
    vec4 con0;
    vec4 con1;
    vec4 con2;
    vec4 con3;
    vec4 dims;   // xy = srcSize, zw = dstSize
    vec4 params; // x = strength
} ubo;

layout(set = 0, binding = 1) uniform sampler2D uSrcTex;
// Signed RGBA16F storage image preserves negative activations for Pass 2 CReLU.
layout(set = 0, binding = 2, rgba16f) uniform writeonly image2D uSignedFeatImg;

float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

void main() {
    ivec2 coord = ivec2(gl_GlobalInvocationID.xy);
    ivec2 srcSize = ivec2(ubo.dims.xy);
    if (coord.x >= srcSize.x || coord.y >= srcSize.y) return;

    vec2 px = 1.0 / ubo.dims.xy;
    vec2 uv = (vec2(coord) + 0.5) * px;
    float tl = luma(texture(uSrcTex, clamp(uv + vec2(-1.0, -1.0) * px, px * 0.5, 1.0 - px * 0.5)).rgb);
    float tc = luma(texture(uSrcTex, clamp(uv + vec2( 0.0, -1.0) * px, px * 0.5, 1.0 - px * 0.5)).rgb);
    float tr = luma(texture(uSrcTex, clamp(uv + vec2( 1.0, -1.0) * px, px * 0.5, 1.0 - px * 0.5)).rgb);
    float ml = luma(texture(uSrcTex, clamp(uv + vec2(-1.0,  0.0) * px, px * 0.5, 1.0 - px * 0.5)).rgb);
    float mc = luma(texture(uSrcTex, uv).rgb);
    float mr = luma(texture(uSrcTex, clamp(uv + vec2( 1.0,  0.0) * px, px * 0.5, 1.0 - px * 0.5)).rgb);
    float bl = luma(texture(uSrcTex, clamp(uv + vec2(-1.0,  1.0) * px, px * 0.5, 1.0 - px * 0.5)).rgb);
    float bc = luma(texture(uSrcTex, clamp(uv + vec2( 0.0,  1.0) * px, px * 0.5, 1.0 - px * 0.5)).rgb);
    float br = luma(texture(uSrcTex, clamp(uv + vec2( 1.0,  1.0) * px, px * 0.5, 1.0 - px * 0.5)).rgb);

    float gx = (-tl - 2.0 * ml - bl) + (tr + 2.0 * mr + br);
    float gy = (-tl - 2.0 * tc - tr) + (bl + 2.0 * bc + br);
    float lap = 4.0 * mc - (tc + ml + mr + bc);
    float maxL = max(max(max(tc, ml), max(mr, bc)), mc);
    imageStore(uSignedFeatImg, coord, vec4(gx, gy, lap, maxL));
}
)GLSL";

inline constexpr const char* kVkCompAnime4kPass2Bindings = R"GLSL(
layout(set = 0, binding = 0) uniform SrParamsUbo {
    vec4 con0;
    vec4 con1;
    vec4 con2;
    vec4 con3;
    vec4 dims;   // xy = srcSize, zw = dstSize
    vec4 params; // x = strength
} ubo;

layout(set = 0, binding = 1) uniform sampler2D uSrcTex;
layout(set = 0, binding = 2) uniform sampler2D uSignedFeatTex;
layout(set = 0, binding = 3, rgba8) uniform writeonly image2D uDstImg;

float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

void main() {
    ivec2 coord = ivec2(gl_GlobalInvocationID.xy);
    ivec2 dstSize = ivec2(ubo.dims.zw);
    if (coord.x >= dstSize.x || coord.y >= dstSize.y) return;

    vec2 uv = (vec2(coord) + 0.5) / ubo.dims.zw;
    vec3 base = texture(uSrcTex, uv).rgb;
    vec4 feat = texture(uSignedFeatTex, uv);

    float posEdge = max(feat.z, 0.0);
    float negEdge = max(-feat.z, 0.0);
    float gradMag = clamp(length(feat.xy) * 0.5, 0.0, 1.0);
    float residual = ubo.params.x * gradMag * (0.45 * posEdge - 0.65 * negEdge);

    vec3 restored = clamp(base + vec3(residual), 0.0, 1.0);
    float overshoot = max(0.0, luma(restored) - feat.w);
    restored = clamp(restored - vec3(overshoot), 0.0, 1.0);
    imageStore(uDstImg, coord, vec4(restored, 1.0));
}
)GLSL";

inline std::string buildGlesFragmentShader(SrAlgorithm algo, int passIndex, bool externalOes) {
    std::string header = "#version 320 es\n";
    if (externalOes) {
        header += "#extension GL_OES_EGL_image_external_essl3 : require\n";
    }
    header += "precision highp float;\n";
    header += "precision highp int;\n";
    header += externalOes ? "#define SAMPLER_TYPE samplerExternalOES\n"
                          : "#define SAMPLER_TYPE sampler2D\n";

    switch (algo) {
        case SrAlgorithm::kBilinear:
            return header + kGlesBilinearBody;
        case SrAlgorithm::kBicubic:
            return header + kGlesBicubicBody;
        case SrAlgorithm::kLanczos2:
            return header + kGlesLanczos2Body;
        case SrAlgorithm::kCas:
            return header + kGlesCasBody;
        case SrAlgorithm::kFsr1:
            return header + ((passIndex == 0) ? kGlesFsr1EasuBody : kGlesFsr1RcasBody);
        case SrAlgorithm::kAnime4k:
            return header + ((passIndex == 0) ? kGlesAnime4kPass1Body : kGlesAnime4kPass2Body);
        default:
            return header + kGlesBilinearBody;
    }
}

inline std::string buildVulkanComputeShaderTemplate(SrAlgorithm algo, int passIndex,
                                                    bool enableFp16) {
    const std::string header = enableFp16 ? kVkCompHeaderFp16 : kVkCompHeaderFp32;
    switch (algo) {
        case SrAlgorithm::kBilinear:
            return header + kVkCompCommonBindings + kVkCompBilinearBody;
        case SrAlgorithm::kBicubic:
            return header + kVkCompCommonBindings + kVkCompBicubicBody;
        case SrAlgorithm::kLanczos2:
            return header + kVkCompCommonBindings + kVkCompLanczos2Body;
        case SrAlgorithm::kCas:
            return header + kVkCompCommonBindings + kVkCompCasBody;
        case SrAlgorithm::kFsr1:
            return header + kVkCompCommonBindings +
                   ((passIndex == 0) ? kVkCompFsr1EasuBody : kVkCompFsr1RcasBody);
        case SrAlgorithm::kAnime4k:
            return header +
                   ((passIndex == 0) ? kVkCompAnime4kPass1Bindings : kVkCompAnime4kPass2Bindings);
        default:
            return header + kVkCompCommonBindings + kVkCompBilinearBody;
    }
}

}  // namespace smoothnya::gfx
