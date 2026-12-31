package com.bruno.lince.cam;

import android.hardware.camera2.params.RggbChannelVector;
import android.hardware.camera2.params.TonemapCurve;

/** Cor: balanço de branco em Kelvin pela matriz do sensor e a curva LINCE LOG. */
public final class ColorMath {
    private ColorMath() {}

    private static TonemapCurve logCache;
    private static int logCachePts;

    /**
     * Ganhos RGGB que deixam neutro um branco iluminado na temperatura pedida.
     * Usa as matrizes XYZ→câmera do próprio sensor (as mesmas do DNG), interpoladas pelo inverso da temperatura.
     */
    public static RggbChannelVector wbGains(CamInfo ci, int kelvin, int tint) {
        double[] xyz = xyz(kelvin);
        double[][] m = matrixFor(ci, kelvin);
        double r, b, g = 1;
        if (m != null) {
            double nr = dot(m[0], xyz), ng = dot(m[1], xyz), nb = dot(m[2], xyz);
            r = ng / Math.max(nr, 1e-6);
            b = ng / Math.max(nb, 1e-6);
        } else { // sem calibração: aproximação típica de sensor de celular
            double k = kelvin / 5500.0;
            r = 2.0 * Math.pow(k, 0.85);
            b = 1.6 / Math.pow(k, 0.9);
        }
        g *= Math.pow(2, -tint / 100.0); // tint positivo = magenta
        double mn = Math.min(r, Math.min(g, b));
        return new RggbChannelVector((float) (r / mn), (float) (g / mn), (float) (g / mn), (float) (b / mn));
    }

    static double[][] matrixFor(CamInfo ci, int k) {
        double[][] a = ci.cm1 == null ? null : (ci.cal1 != null ? mul(ci.cal1, ci.cm1) : ci.cm1);
        double[][] b = ci.cm2 == null ? null : (ci.cal2 != null ? mul(ci.cal2, ci.cm2) : ci.cm2);
        if (a == null) return b;
        if (b == null || ci.temp1 == 0 || ci.temp2 == 0 || ci.temp1 == ci.temp2) return a;
        double t1 = ci.temp1, t2 = ci.temp2;
        if (t1 > t2) { double[][] x = a; a = b; b = x; double y = t1; t1 = t2; t2 = y; }
        double w = (1.0 / k - 1.0 / t2) / (1.0 / t1 - 1.0 / t2);
        w = Math.max(0, Math.min(1, w));
        double[][] o = new double[3][3];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) o[i][j] = w * a[i][j] + (1 - w) * b[i][j];
        return o;
    }

    /** Branco do corpo negro (lugar de Planck, aproximação de Kim et al.) em XYZ com Y = 1. */
    static double[] xyz(double t) {
        t = Math.max(1667, Math.min(25000, t));
        double x = t <= 4000
                ? -0.2661239e9 / (t * t * t) - 0.2343589e6 / (t * t) + 0.8776956e3 / t + 0.179910
                : -3.0258469e9 / (t * t * t) + 2.1070379e6 / (t * t) + 0.2226347e3 / t + 0.240390;
        double y;
        if (t <= 2222) y = -1.1063814 * x * x * x - 1.34811020 * x * x + 2.18555832 * x - 0.20219683;
        else if (t <= 4000) y = -0.9549476 * x * x * x - 1.37418593 * x * x + 2.09137015 * x - 0.16748867;
        else y = 3.0817580 * x * x * x - 5.87338670 * x * x + 3.75112997 * x - 0.37001483;
        return new double[]{x / y, 1, (1 - x - y) / y};
    }

    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

    private static double[][] mul(double[][] a, double[][] b) {
        double[][] o = new double[3][3];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) o[i][j] = a[i][0] * b[0][j] + a[i][1] * b[1][j] + a[i][2] * b[2][j];
        return o;
    }

    /** LINCE LOG: preto em 6%, cinza 18% em ~44%, sem nitidez extra. Pontos concentrados nas sombras. */
    public static synchronized TonemapCurve logCurve(int maxPts) {
        int n = Math.max(2, Math.min(32, maxPts));
        if (logCache != null && logCachePts == n) return logCache;
        float[] c = new float[n * 2];
        for (int i = 0; i < n; i++) {
            float t = i / (n - 1f);
            float x = t * t;
            c[2 * i] = x;
            c[2 * i + 1] = logOut(x);
        }
        logCache = new TonemapCurve(c, c, c);
        logCachePts = n;
        return logCache;
    }

    public static float logOut(float x) { return 0.06f + 0.94f * (float) (Math.log10(1 + 8 * x) / Math.log10(9)); }

    public static float logIn(float y) { return (float) ((Math.pow(9, (y - 0.06) / 0.94) - 1) / 8); }
}
