package com.bruno.lince.develop;

import com.bruno.lince.cam.ColorMath;
import com.bruno.lince.gl.Lut;

/**
 * Transforma os parâmetros de cor em uma LUT 3D 33³.
 * Ordem (como num revelador): LOG→709 (se for o caso) → balanço de branco e exposição em linear →
 * tons (realces, sombras, brancos, pretos, contraste, curva, fade) → HSL, vibração, saturação → P&B → gradação.
 */
public final class DevelopLut {
    private DevelopLut() {}

    public static Lut bake(Develop d, boolean logInput) { return bake(d, logInput, 33); }

    public static Lut bake(Develop d, boolean logInput, int n) {
        float[] out = new float[n * n * n * 3];
        float[] c = new float[3];
        Ctx k = new Ctx(d);
        int i = 0;
        for (int b = 0; b < n; b++) for (int g = 0; g < n; g++) for (int r = 0; r < n; r++) {
            c[0] = r / (n - 1f);
            c[1] = g / (n - 1f);
            c[2] = b / (n - 1f);
            if (logInput) fromLog(c);
            apply(k, c);
            out[i++] = c[0];
            out[i++] = c[1];
            out[i++] = c[2];
        }
        return new Lut(n, out);
    }

    /** Pré-cálculos que não dependem da cor. */
    private static final class Ctx {
        final Develop d;
        final float wbR, wbG, wbB, gain;
        final float[] shCol, midCol, hiCol;

        Ctx(Develop d) {
            this.d = d;
            float t = d.temp / 100f, m = d.tint / 100f;
            wbR = (float) Math.exp(0.24 * t);
            wbB = (float) Math.exp(-0.30 * t);
            wbG = (float) Math.exp(-0.16 * m);
            gain = (float) Math.pow(2, d.exposure);
            shCol = tintColor(d.shHue);
            midCol = tintColor(d.midHue);
            hiCol = tintColor(d.hiHue);
        }
    }

    private static void fromLog(float[] c) {
        for (int i = 0; i < 3; i++) c[i] = encode(Math.max(0f, ColorMath.logIn(c[i])));
    }

    public static void apply(Develop d, float[] c) { apply(new Ctx(d), c); }

    private static void apply(Ctx k, float[] c) {
        Develop d = k.d;
        // linear: balanço de branco + exposição
        float r = decode(c[0]) * k.wbR * k.gain, g = decode(c[1]) * k.wbG * k.gain, b = decode(c[2]) * k.wbB * k.gain;
        // volta ao perceptual (pode passar de 1: os realces recuperam)
        c[0] = encode(r);
        c[1] = encode(g);
        c[2] = encode(b);
        for (int i = 0; i < 3; i++) c[i] = tone(d, c[i]);

        // HSL / vibração / saturação
        float[] hsv = rgbToHsv(c);
        float h = hsv[0], s = hsv[1], v = hsv[2];
        float hueShift = 0, satMul = 1, lumAdj = 0;
        for (int ch = 0; ch < 8; ch++) {
            float w = hueWeight(h, ch);
            if (w <= 0) continue;
            hueShift += w * d.hsl[ch][0] * 0.30f;
            satMul += w * d.hsl[ch][1] / 100f;
            lumAdj += w * d.hsl[ch][2] / 100f;
        }
        h = (h + hueShift + 360f) % 360f;
        s *= Math.max(0f, satMul);
        v *= 1f + lumAdj * 0.45f * Math.min(1f, s * 2.2f);
        if (d.vibrance != 0) {
            boolean skin = h > 12 && h < 52;
            float vb = d.vibrance / 100f * (skin ? 0.45f : 1f);
            s *= 1f + (vb > 0 ? vb * (1f - s) * 1.15f : vb);
        }
        s *= 1f + d.saturation / 100f;
        s = clamp01(s);
        hsvToRgb(h, s, Math.max(0f, v), c);

        float y = luma(c);
        if (d.bw) {
            c[0] = c[1] = c[2] = y;
        }

        // gradação de cor (sombras / médios / altas), mantém a luminância
        if (d.shSat != 0 || d.midSat != 0 || d.hiSat != 0) {
            float bal = d.balance / 100f;
            float yy = clamp01(y - bal * 0.25f);
            float wSh = (1 - yy) * (1 - yy);
            float wHi = yy * yy;
            float wMid = Math.max(0f, 1 - wSh - wHi);
            for (int i = 0; i < 3; i++) {
                c[i] += k.shCol[i] * d.shSat / 100f * 0.28f * wSh
                        + k.midCol[i] * d.midSat / 100f * 0.22f * wMid
                        + k.hiCol[i] * d.hiSat / 100f * 0.24f * wHi;
            }
        }
        for (int i = 0; i < 3; i++) c[i] = clamp01(c[i]);
    }

    /** Curva de tons por canal (como a do Lightroom): realces, sombras, brancos, pretos, contraste, curva, fade. */
    public static float tone(Develop d, float x) {
        if (d.highlights != 0) x += d.highlights / 100f * 0.28f * smooth(0.45f, 1.15f, x) * (d.highlights < 0 ? x : (1.1f - Math.min(x, 1.1f)) + 0.2f);
        if (d.shadows != 0) x += d.shadows / 100f * 0.26f * smooth(0f, 0.12f, x) * (1f - smooth(0.12f, 0.6f, x));
        if (d.whites != 0) x += d.whites / 100f * 0.20f * x * x;
        if (d.blacks != 0) {
            float t = 1f - Math.min(1f, Math.max(0f, x));
            x += d.blacks / 100f * 0.12f * t * t * t;
        }
        x = Math.max(0f, Math.min(1.25f, x));
        x = Math.min(1f, x < 0.9f ? x : 0.9f + (x - 0.9f) / (1f + (x - 0.9f) * 3f)); // ombro suave
        if (d.contrast != 0) {
            float k = d.contrast / 100f;
            if (k > 0) {
                float s = x * x * (3 - 2 * x);
                x = x + (s - x) * k * 0.85f;
            } else {
                x = 0.46f + (x - 0.46f) * (1f + k * 0.55f);
            }
        }
        if (d.cShadows != 0) x += d.cShadows / 100f * 0.13f * bump(x, 0.12f);
        if (d.cDarks != 0) x += d.cDarks / 100f * 0.13f * bump(x, 0.37f);
        if (d.cLights != 0) x += d.cLights / 100f * 0.13f * bump(x, 0.63f);
        if (d.cHighlights != 0) x += d.cHighlights / 100f * 0.13f * bump(x, 0.88f);
        if (d.fade != 0) {
            float f = d.fade / 100f;
            x = x * (1f - 0.12f * f) + 0.13f * f;
        }
        return clamp01(x);
    }

    private static float bump(float x, float c) {
        float t = Math.abs(x - c) / 0.25f;
        return t >= 1 ? 0 : (float) (0.5 + 0.5 * Math.cos(Math.PI * t));
    }

    private static float hueWeight(float h, int ch) {
        float c = Develop.HSL_HUES[ch];
        float prev = Develop.HSL_HUES[(ch + 7) % 8], next = Develop.HSL_HUES[(ch + 1) % 8];
        float dPrev = angDist(c, prev), dNext = angDist(c, next);
        float dh = signedAng(h, c);
        float span = dh < 0 ? dPrev : dNext;
        float t = Math.abs(dh) / span;
        return t >= 1 ? 0 : 1 - t;
    }

    private static float angDist(float a, float b) {
        float d = Math.abs(a - b) % 360f;
        return d > 180 ? 360 - d : d;
    }

    private static float signedAng(float h, float c) {
        float d = (h - c + 540f) % 360f - 180f;
        return d;
    }

    /** Cor pura daquele matiz, com luminância zero (só desloca a cor). */
    private static float[] tintColor(float hue) {
        float[] c = new float[3];
        hsvToRgb(hue, 1f, 1f, c);
        float y = luma(c);
        c[0] -= y;
        c[1] -= y;
        c[2] -= y;
        return c;
    }

    static float luma(float[] c) { return 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]; }

    static float smooth(float a, float b, float x) {
        float t = clamp01((x - a) / (b - a));
        return t * t * (3 - 2 * t);
    }

    static float clamp01(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    static float decode(float v) {
        v = Math.max(0f, v);
        return v <= 0.04045f ? v / 12.92f : (float) Math.pow((v + 0.055) / 1.055, 2.4);
    }

    static float encode(float v) {
        v = Math.max(0f, v);
        return v <= 0.0031308f ? v * 12.92f : (float) (1.055 * Math.pow(v, 1 / 2.4) - 0.055);
    }

    static float[] rgbToHsv(float[] c) {
        float r = clamp01(c[0]), g = clamp01(c[1]), b = clamp01(c[2]);
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), dl = max - min;
        float h = 0;
        if (dl > 1e-6f) {
            if (max == r) h = 60 * (((g - b) / dl) % 6);
            else if (max == g) h = 60 * ((b - r) / dl + 2);
            else h = 60 * ((r - g) / dl + 4);
        }
        if (h < 0) h += 360;
        return new float[]{h, max <= 0 ? 0 : dl / max, max};
    }

    static void hsvToRgb(float h, float s, float v, float[] out) {
        float c = v * s, x = c * (1 - Math.abs((h / 60f) % 2 - 1)), m = v - c;
        float r, g, b;
        if (h < 60) { r = c; g = x; b = 0; }
        else if (h < 120) { r = x; g = c; b = 0; }
        else if (h < 180) { r = 0; g = c; b = x; }
        else if (h < 240) { r = 0; g = x; b = c; }
        else if (h < 300) { r = x; g = 0; b = c; }
        else { r = c; g = 0; b = x; }
        out[0] = r + m;
        out[1] = g + m;
        out[2] = b + m;
    }
}
