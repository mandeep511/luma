package app.luma.feature.editor.adjust

/**
 * AGSL source for the API 33+ live preview.
 *
 * ## Parity contract (pinned)
 * This shader is a line-for-line mirror of [AdjustMath.processRows]:
 * - Same order: decode -> sharpness -> exposure -> white balance -> clamp + encode -> contrast ->
 *   highlights/shadows -> saturation/vibrance -> luma curve -> HSL mixer -> vignette -> clamp.
 * - Same constants: every literal below is spliced from [AdjustMath]'s `const val`s, so changing
 *   one there changes both. Do not inline new numbers here; add a const to [AdjustMath] first.
 * - Same sRGB transfer (the CPU uses a LUT of the exact formula; difference << 1 LSB).
 * - Vignette: `p = localToCanvas * (coord, 1)` with `coord` the bitmap-pixel centre, exactly as the
 *   CPU maps `(x + 0.5, y + 0.5)` through [AdjustFrameMapping]; `frame` is (l, t, r, b) in canvas
 *   px.
 * - Sharpness neighbours are one *output* (canvas) pixel away: `1 / scale` bitmap px, where scale
 *   is the length of the matrix's first column. On the CPU the output pixel is the source pixel
 *   (export renders at output resolution). Known differences: the shader samples with bilinear
 *   filtering (identical at integer pixel centres) and quantizes only at the framebuffer.
 *
 * Uniforms: `image` (BitmapShader, CLAMP), `localToCanvas` (float3x3, column-major), `frame`
 * (float4), `p0` (exposure, contrast, highlights, shadows), `p1` (warmth, tint, saturation,
 * vibrance), `p2` (sharpness, vignette, whites, blacks), `curveMix` (three curve offsets and mixer
 * enable), `band0` through `band5` (HSL offsets from red through magenta).
 */
object AdjustShader {
    private fun f(v: Float): String =
        v.toString().let { if ('.' in it || 'E' in it) it else "$it.0" }

    val SOURCE: String =
        with(AdjustMath) {
            """
uniform shader image;
uniform float3x3 localToCanvas;
uniform float4 frame;
uniform float4 p0;
uniform float4 p1;
uniform float4 p2;
uniform float4 curveMix;
uniform float3 band0;
uniform float3 band1;
uniform float3 band2;
uniform float3 band3;
uniform float3 band4;
uniform float3 band5;

float3 mixBands(float3 rgb) {
    float3 c = clamp(rgb, 0.0, 1.0);
    float top = max(c.r, max(c.g, c.b));
    float bottom = min(c.r, min(c.g, c.b));
    float span = top - bottom;
    if (span <= 0.0001) return rgb;
    float h = top == c.r ? (c.g - c.b) / span :
              top == c.g ? 2.0 + (c.b - c.r) / span : 4.0 + (c.r - c.g) / span;
    if (h < 0.0) h += 6.0;
    if (h >= 6.0) h -= 6.0;
    float t = smoothstep(0.0, 1.0, fract(h));
    float3 d = h < 1.0 ? mix(band0, band1, t) :
               h < 2.0 ? mix(band1, band2, t) :
               h < 3.0 ? mix(band2, band3, t) :
               h < 4.0 ? mix(band3, band4, t) :
               h < 5.0 ? mix(band4, band5, t) : mix(band5, band0, t);
    if (dot(abs(d), float3(1.0)) == 0.0) return rgb;
    h += d.x * ${f(HUE_GAIN)};
    float l = (top + bottom) * 0.5;
    float sat = min(1.0, span * (1.0 + d.y) / (2.0 * min(l, 1.0 - l)));
    l = clamp(l + d.z * span * ${f(LIGHTNESS_GAIN)}, 0.0, 1.0);
    float chroma = 2.0 * min(l, 1.0 - l) * sat;
    float3 phase = mod(float3(h, h + 4.0, h + 2.0), 6.0);
    return (l - chroma * 0.5) + chroma * clamp(abs(phase - 3.0) - 1.0, 0.0, 1.0);
}

float3 decode(float3 c) {
    float3 lo = c / 12.92;
    float3 hi = pow((c + 0.055) / 1.055, float3(2.4));
    return mix(hi, lo, step(c, float3(0.04045)));
}

float3 encode(float3 l) {
    l = clamp(l, 0.0, 1.0);
    float3 lo = l * 12.92;
    float3 hi = 1.055 * pow(l, float3(1.0 / 2.4)) - 0.055;
    return mix(hi, lo, step(l, float3(0.0031308)));
}

float3 sampleLinear(float2 c) {
    half4 s = image.eval(c);
    float a = max(float(s.a), 0.0001);
    return decode(clamp(float3(s.rgb) / a, 0.0, 1.0));
}

half4 main(float2 coord) {
    half4 src = image.eval(coord);
    float alpha = float(src.a);
    float3 c = decode(clamp(float3(src.rgb) / max(alpha, 0.0001), 0.0, 1.0));

    // 2. sharpness (linear), neighbours one output pixel away
    float sharp = p2.x;
    if (sharp != 0.0) {
        float amt = sharp > 0.0 ? sharp * ${f(SHARPEN_GAIN)} : sharp;
        float scale = max(length(localToCanvas[0].xy), 0.0001);
        float st = 1.0 / scale;
        float3 avg = (sampleLinear(coord + float2(-st, 0.0)) + sampleLinear(coord + float2(st, 0.0)) +
                      sampleLinear(coord + float2(0.0, -st)) + sampleLinear(coord + float2(0.0, st))) * 0.25;
        c += amt * (c - avg);
    }

    // 3-4. exposure and white balance (linear)
    float expMul = exp2(p0.x * ${f(EXPOSURE_STOPS)});
    c *= expMul * float3(1.0 + p1.x * ${f(WARMTH_GAIN)}, 1.0 - p1.y * ${f(TINT_GAIN)}, 1.0 - p1.x * ${f(WARMTH_GAIN)});

    // 5. encode
    c = encode(c);

    // 6. contrast
    float con = p0.y;
    c = c + con * (c * c * (3.0 - 2.0 * c) - c);

    // 7. highlights / shadows / whites / blacks
    float3 lw = float3(${f(LUMA_R)}, ${f(LUMA_G)}, ${f(LUMA_B)});
    float lum = dot(c, lw);
    float sMask = smoothstep(0.0, 0.12, lum) * (1.0 - smoothstep(0.12, 0.6, lum));
    float hMask = smoothstep(0.4, 1.0, lum);
    float wMask = smoothstep(0.6, 1.0, lum);
    float bMask = 1.0 - smoothstep(0.0, 0.22, lum);
    c += ${f(TONE_GAIN)} * (p0.w * sMask + p0.z * hMask)
       + ${f(WHITES_GAIN)} * p2.z * wMask
       + ${f(BLACKS_GAIN)} * p2.w * bMask;

    // 8. saturation and vibrance
    lum = dot(c, lw);
    float s = clamp(max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b)), 0.0, 1.0);
    float skin = 1.0 - ${f(SKIN_PROTECT)} * clamp((c.r - c.g) * 4.0, 0.0, 1.0) * clamp((c.g - c.b) * 4.0, 0.0, 1.0);
    float k = (1.0 + p1.z) * (1.0 + p1.w * (1.0 - s) * skin);
    c = lum + (c - lum) * k;

    if (dot(abs(curveMix.xyz), float3(1.0)) > 0.0) {
        float x = clamp(dot(c, lw), 0.0, 1.0) * 4.0;
        float delta = x < 1.0 ? curveMix.x * smoothstep(0.0, 1.0, x) :
                      x < 2.0 ? mix(curveMix.x, curveMix.y, smoothstep(1.0, 2.0, x)) :
                      x < 3.0 ? mix(curveMix.y, curveMix.z, smoothstep(2.0, 3.0, x)) :
                      curveMix.z * (1.0 - smoothstep(3.0, 4.0, x));
        c += delta * ${f(CURVE_GAIN)};
    }
    if (curveMix.w > 0.0) c = mixBands(c);

    // 9. vignette, frame-normalized radial from the crop frame centre
    float vig = p2.y;
    if (vig != 0.0) {
        float2 p = (localToCanvas * float3(coord, 1.0)).xy;
        float2 centre = (frame.xy + frame.zw) * 0.5;
        float2 halfSize = max((frame.zw - frame.xy) * 0.5, float2(0.001));
        float r = length((p - centre) / halfSize);
        float target = vig > 0.0 ? 0.0 : 1.0;
        float amt = vig > 0.0 ? vig * ${f(VIG_DARK)} : -vig * ${f(VIG_LIGHT)};
        float fall = smoothstep(${f(VIG_INNER)}, ${f(VIG_OUTER)}, r) * amt;
        c += (target - c) * fall;
    }

    // 10. clamp; re-premultiply
    c = clamp(c, 0.0, 1.0);
    return half4(half3(c * alpha), half(alpha));
}
"""
        }
}
