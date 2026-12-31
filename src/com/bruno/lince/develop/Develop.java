package com.bruno.lince.develop;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Parâmetros de revelação no estilo Lightroom. Os de cor viram uma LUT 3D (DevelopLut);
 * vinheta, grão, claridade e nitidez são espaciais e vão para o shader.
 * Escalas: quase tudo de -100 a 100; exposição em EV (-3 a 3); matizes em graus.
 */
public final class Develop {
    public static final int RED = 0, ORANGE = 1, YELLOW = 2, GREEN = 3, AQUA = 4, BLUE = 5, PURPLE = 6, MAGENTA = 7;
    public static final String[] HSL_NAMES = {"VERMELHO", "LARANJA", "AMARELO", "VERDE", "ÁGUA", "AZUL", "ROXO", "MAGENTA"};
    public static final float[] HSL_HUES = {0, 30, 60, 120, 180, 225, 275, 320};

    // luz
    public float exposure, contrast, highlights, shadows, whites, blacks;
    // cor
    public float temp, tint, vibrance, saturation;
    // HSL: [cor][matiz, saturação, luminância]
    public final float[][] hsl = new float[8][3];
    // gradação de cor
    public float shHue = 210, shSat, midHue = 30, midSat, hiHue = 40, hiSat, balance;
    // curva paramétrica
    public float cShadows, cDarks, cLights, cHighlights;
    // efeitos
    public float fade, vignette, grain, grainSize = 25, clarity, sharpen;
    public boolean bw;

    // ── construção fluente (presets) ──
    public Develop exp(float v) { exposure = v; return this; }
    public Develop con(float v) { contrast = v; return this; }
    public Develop hi(float v) { highlights = v; return this; }
    public Develop sh(float v) { shadows = v; return this; }
    public Develop wh(float v) { whites = v; return this; }
    public Develop bl(float v) { blacks = v; return this; }
    public Develop temp(float v) { temp = v; return this; }
    public Develop tint(float v) { tint = v; return this; }
    public Develop vib(float v) { vibrance = v; return this; }
    public Develop sat(float v) { saturation = v; return this; }
    public Develop hsl(int ch, float h, float s, float l) { hsl[ch][0] = h; hsl[ch][1] = s; hsl[ch][2] = l; return this; }
    public Develop shadowTone(float h, float s) { shHue = h; shSat = s; return this; }
    public Develop midTone(float h, float s) { midHue = h; midSat = s; return this; }
    public Develop highTone(float h, float s) { hiHue = h; hiSat = s; return this; }
    public Develop bal(float v) { balance = v; return this; }
    public Develop curve(float s, float d, float l, float h) { cShadows = s; cDarks = d; cLights = l; cHighlights = h; return this; }
    public Develop fade(float v) { fade = v; return this; }
    public Develop vig(float v) { vignette = v; return this; }
    public Develop grain(float amount, float size) { grain = amount; grainSize = size; return this; }
    public Develop clarity(float v) { clarity = v; return this; }
    public Develop sharpen(float v) { sharpen = v; return this; }
    public Develop bw() { bw = true; return this; }

    public Develop copy() {
        Develop d = new Develop();
        d.set(this);
        return d;
    }

    public void set(Develop o) {
        exposure = o.exposure; contrast = o.contrast; highlights = o.highlights; shadows = o.shadows; whites = o.whites; blacks = o.blacks;
        temp = o.temp; tint = o.tint; vibrance = o.vibrance; saturation = o.saturation;
        for (int i = 0; i < 8; i++) System.arraycopy(o.hsl[i], 0, hsl[i], 0, 3);
        shHue = o.shHue; shSat = o.shSat; midHue = o.midHue; midSat = o.midSat; hiHue = o.hiHue; hiSat = o.hiSat; balance = o.balance;
        cShadows = o.cShadows; cDarks = o.cDarks; cLights = o.cLights; cHighlights = o.cHighlights;
        fade = o.fade; vignette = o.vignette; grain = o.grain; grainSize = o.grainSize; clarity = o.clarity; sharpen = o.sharpen; bw = o.bw;
    }

    /** Chave só dos parâmetros que entram na LUT (para cache). */
    public String colorKey() {
        StringBuilder b = new StringBuilder(160);
        float[] v = {exposure, contrast, highlights, shadows, whites, blacks, temp, tint, vibrance, saturation,
                shHue, shSat, midHue, midSat, hiHue, hiSat, balance, cShadows, cDarks, cLights, cHighlights, fade};
        for (float x : v) b.append(Math.round(x * 10)).append(',');
        for (float[] h : hsl) for (float x : h) b.append(Math.round(x * 10)).append(',');
        b.append(bw ? 'b' : 'c');
        return b.toString();
    }

    public boolean hasSpatial() { return vignette != 0 || grain != 0; }

    public JSONObject toJson() {
        try {
            JSONObject o = new JSONObject();
            float[] v = {exposure, contrast, highlights, shadows, whites, blacks, temp, tint, vibrance, saturation,
                    shHue, shSat, midHue, midSat, hiHue, hiSat, balance, cShadows, cDarks, cLights, cHighlights,
                    fade, vignette, grain, grainSize, clarity, sharpen};
            JSONArray a = new JSONArray();
            for (float x : v) a.put((double) x);
            o.put("v", a);
            JSONArray h = new JSONArray();
            for (float[] c : hsl) for (float x : c) h.put((double) x);
            o.put("hsl", h);
            o.put("bw", bw);
            return o;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    public static Develop fromJson(JSONObject o) {
        Develop d = new Develop();
        try {
            JSONArray a = o.getJSONArray("v");
            float[] v = new float[a.length()];
            for (int i = 0; i < v.length; i++) v[i] = (float) a.getDouble(i);
            int k = 0;
            d.exposure = v[k++]; d.contrast = v[k++]; d.highlights = v[k++]; d.shadows = v[k++]; d.whites = v[k++]; d.blacks = v[k++];
            d.temp = v[k++]; d.tint = v[k++]; d.vibrance = v[k++]; d.saturation = v[k++];
            d.shHue = v[k++]; d.shSat = v[k++]; d.midHue = v[k++]; d.midSat = v[k++]; d.hiHue = v[k++]; d.hiSat = v[k++]; d.balance = v[k++];
            d.cShadows = v[k++]; d.cDarks = v[k++]; d.cLights = v[k++]; d.cHighlights = v[k++];
            d.fade = v[k++]; d.vignette = v[k++]; d.grain = v[k++]; d.grainSize = v[k++]; d.clarity = v[k++]; d.sharpen = v[k];
            JSONArray h = o.getJSONArray("hsl");
            for (int i = 0; i < 24 && i < h.length(); i++) d.hsl[i / 3][i % 3] = (float) h.getDouble(i);
            d.bw = o.optBoolean("bw", false);
        } catch (Exception ignored) { }
        return d;
    }

    @Override public String toString() {
        return String.format(Locale.US, "exp=%.2f con=%.0f hi=%.0f sh=%.0f", exposure, contrast, highlights, shadows);
    }
}
