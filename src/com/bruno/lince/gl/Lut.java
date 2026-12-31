package com.bruno.lince.gl;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;

/** LUT 3D (R varia mais rápido, como no .cube). Looks embutidos e leitura de arquivos .cube. */
public final class Lut {
    public final int n;
    public final float[] rgb;

    public Lut(int n, float[] rgb) {
        this.n = n;
        this.rgb = rgb;
    }

    public static Lut identity(int n) {
        float[] d = new float[n * n * n * 3];
        int k = 0;
        for (int b = 0; b < n; b++) for (int g = 0; g < n; g++) for (int r = 0; r < n; r++) {
            d[k++] = r / (n - 1f);
            d[k++] = g / (n - 1f);
            d[k++] = b / (n - 1f);
        }
        return new Lut(n, d);
    }

    /** Aplica a LUT (trilinear) em pixels ARGB, misturando com o original por mix (0..1). */
    public void apply(int[] px, int[] out, float mix) {
        int n1 = n - 1;
        float[] t = rgb;
        int nn = n * n;
        float[] o = new float[3];
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            float r = ((p >> 16) & 255) / 255f * n1, g = ((p >> 8) & 255) / 255f * n1, b = (p & 255) / 255f * n1;
            int r0 = Math.min((int) r, n1 - 1), g0 = Math.min((int) g, n1 - 1), b0 = Math.min((int) b, n1 - 1);
            float fr = r - r0, fg = g - g0, fb = b - b0;
            int base = (b0 * nn + g0 * n + r0) * 3;
            int dr = 3, dg = n * 3, db = nn * 3;
            for (int c = 0; c < 3; c++) {
                int q = base + c;
                float c00 = t[q] + (t[q + dr] - t[q]) * fr;
                float c10 = t[q + dg] + (t[q + dg + dr] - t[q + dg]) * fr;
                float c01 = t[q + db] + (t[q + db + dr] - t[q + db]) * fr;
                float c11 = t[q + db + dg] + (t[q + db + dg + dr] - t[q + db + dg]) * fr;
                float c0 = c00 + (c10 - c00) * fg, c1 = c01 + (c11 - c01) * fg;
                o[c] = c0 + (c1 - c0) * fb;
            }
            int oR = (p >> 16) & 255, oG = (p >> 8) & 255, oB = p & 255;
            int R = clamp8(oR + (o[0] * 255f - oR) * mix), G = clamp8(oG + (o[1] * 255f - oG) * mix), B = clamp8(oB + (o[2] * 255f - oB) * mix);
            out[i] = (p & 0xFF000000) | (R << 16) | (G << 8) | B;
        }
    }

    private static int clamp8(float v) { return v <= 0 ? 0 : (v >= 255 ? 255 : (int) (v + 0.5f)); }

    /** Lê um .cube (LUT_3D_SIZE de 2 a 129). Aceita comentários, TITLE e DOMAIN. */
    public static Lut parseCube(InputStream in) throws IOException {
        BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        int n = 0, k = 0;
        float[] d = null;
        String line;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty() || line.charAt(0) == '#') continue;
            if (Character.isLetter(line.charAt(0))) {
                if (line.startsWith("LUT_3D_SIZE")) {
                    n = Integer.parseInt(line.substring(11).trim());
                    if (n < 2 || n > 129) throw new IOException("tamanho de LUT inválido: " + n);
                    d = new float[n * n * n * 3];
                } else if (line.startsWith("LUT_1D_SIZE")) {
                    throw new IOException("LUT 1D não é suportada");
                }
                continue;
            }
            if (d == null) throw new IOException("arquivo sem LUT_3D_SIZE");
            String[] p = line.split("\\s+");
            if (p.length < 3) continue;
            if (k + 3 > d.length) break;
            d[k++] = Float.parseFloat(p[0]);
            d[k++] = Float.parseFloat(p[1]);
            d[k++] = Float.parseFloat(p[2]);
        }
        if (d == null || k != d.length) throw new IOException("arquivo .cube incompleto");
        return new Lut(n, d);
    }

    public ShortBuffer half() {
        ShortBuffer b = ByteBuffer.allocateDirect(rgb.length * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        for (float v : rgb) b.put(toHalf(v));
        b.position(0);
        return b;
    }

    static short toHalf(float f) {
        int x = Float.floatToIntBits(f);
        int sign = (x >>> 16) & 0x8000;
        int val = (x & 0x7fffffff) + 0x1000;
        if (val >= 0x47800000) {
            if ((x & 0x7fffffff) >= 0x47800000) {
                if (val < 0x7f800000) return (short) (sign | 0x7c00);
                return (short) (sign | 0x7c00 | ((x & 0x007fffff) >>> 13));
            }
            return (short) (sign | 0x7bff);
        }
        if (val >= 0x38800000) return (short) (sign | ((val - 0x38000000) >>> 13));
        if (val < 0x33000000) return (short) sign;
        val = (x & 0x7fffffff) >>> 23;
        return (short) (sign | ((((x & 0x7fffff) | 0x800000) + (0x800000 >>> (val - 102))) >>> (126 - val)));
    }
}
