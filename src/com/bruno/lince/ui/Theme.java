package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.View;

import java.util.Locale;

/** Identidade visual: preto de cinema com violeta "set" (inspirado no Rabbit Cam), vermelho só no REC. */
public final class Theme {
    public static final int BG = 0xFF000000;
    public static final int PANEL = 0xF5120E1A;
    public static final int GLASS = 0xB3161222;
    public static final int LINE = 0x24FFFFFF;
    public static final int TEXT = 0xFFF4F4F5;
    public static final int DIM = 0x99FFFFFF;
    public static final int FAINT = 0x47FFFFFF;
    public static final int GHOST = 0x1AFFFFFF;
    public static final int ACCENT = 0xFF8B5CF6;
    public static final int ACCENT_SOFT = 0x338B5CF6;
    public static final int REC = 0xFFFF3B30;
    public static final int GREEN = 0xFF30D158;
    public static final int YELLOW = 0xFFFFD60A;

    public static float density = 3f;
    public static Typeface cond, condBold, mono, monoBold;

    private Theme() {}

    public static void init(Context c) {
        density = c.getResources().getDisplayMetrics().density;
        cond = font(c, "Inter-Regular.otf", Typeface.create("sans-serif", Typeface.NORMAL));
        condBold = font(c, "Inter-SemiBold.otf", Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mono = font(c, "JetBrainsMono-Medium.ttf", Typeface.MONOSPACE);
        monoBold = font(c, "JetBrainsMono-Bold.ttf", Typeface.MONOSPACE);
    }

    private static Typeface font(Context c, String file, Typeface fallback) {
        try {
            return Typeface.createFromAsset(c.getAssets(), file);
        } catch (Exception e) {
            return fallback;
        }
    }

    public static float dp(float v) { return v * density; }

    public static Paint text(float sp, int color, boolean bold) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(bold ? condBold : cond);
        p.setTextSize(dp(sp));
        p.setColor(color);
        p.setFontFeatureSettings("tnum");
        return p;
    }

    /** Números (timecode, valores de exposição): monoespaçada, não "dança" quando muda. */
    public static Paint mono(float sp, int color, boolean bold) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(bold ? monoBold : mono);
        p.setTextSize(dp(sp));
        p.setColor(color);
        return p;
    }

    /** Rotação da interface (graus, animada) para o aparelho em pé ou de cabeça para baixo; a tela continua deitada. */
    public static float uiRot = 0f;

    /** Gira o conteúdo em volta de (cx,cy) conforme o aparelho; chamar c.restore() depois. */
    public static void spin(Canvas c, float cx, float cy) {
        c.save();
        if (uiRot != 0f) c.rotate(uiRot, cx, cy);
    }

    /** 1 deitado, 0 em pé: some com legendas que só cabem deitadas. */
    public static float flat() { return (float) Math.abs(Math.cos(Math.toRadians(uiRot))); }

    private static final Paint GL = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Vidro fumê: degradê vertical, borda fina e brilho no topo (como vidro de equipamento). */
    public static void glass(Canvas c, android.graphics.RectF r, float radius, Paint fill, Paint edge) {
        GL.setStyle(Paint.Style.FILL);
        GL.setShader(new android.graphics.LinearGradient(0, r.top, 0, r.bottom, 0xCC261D3D, 0xD90A0812, android.graphics.Shader.TileMode.CLAMP));
        c.drawRoundRect(r, radius, radius, GL);
        GL.setShader(null);
        edge.setColor(0x29FFFFFF);
        c.drawRoundRect(r, radius, radius, edge);
        GL.setStyle(Paint.Style.STROKE);
        GL.setStrokeWidth(dp(1));
        GL.setShader(new android.graphics.LinearGradient(0, r.top, 0, r.top + Math.min(r.height(), dp(22)), 0x40FFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP));
        android.graphics.RectF in = new android.graphics.RectF(r.left + dp(1), r.top + dp(1), r.right - dp(1), r.bottom - dp(1));
        c.drawRoundRect(in, Math.max(0, radius - dp(1)), Math.max(0, radius - dp(1)), GL);
        GL.setShader(null);
        GL.setStyle(Paint.Style.FILL);
    }

    /** Anel de metal escovado (aço) em volta de (cx,cy). */
    public static void chrome(Canvas c, float cx, float cy, float rOut, float rIn) {
        GL.setStyle(Paint.Style.FILL);
        GL.setShader(new android.graphics.SweepGradient(cx, cy,
                new int[]{0xFF8E8E94, 0xFFF2F2F5, 0xFF6A6A70, 0xFFD8D8DC, 0xFF55555B, 0xFFEDEDF0, 0xFF8E8E94}, null));
        c.drawCircle(cx, cy, rOut, GL);
        GL.setShader(new android.graphics.RadialGradient(cx, cy - rIn * 0.35f, rIn * 1.3f, 0xFF2A2A30, 0xFF050506, android.graphics.Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, rIn, GL);
        GL.setShader(null);
        GL.setStyle(Paint.Style.STROKE);
        GL.setStrokeWidth(dp(1));
        GL.setColor(0x66000000);
        c.drawCircle(cx, cy, rIn, GL);
        c.drawCircle(cx, cy, rOut, GL);
        GL.setStyle(Paint.Style.FILL);
    }

    public static Paint fill(int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        return p;
    }

    public static Paint stroke(int color, float wdp) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(wdp));
        p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND);
        return p;
    }

    /** Y da linha de base para centralizar o texto verticalmente em cy. */
    public static float baseline(Paint p, float cy) {
        Paint.FontMetrics fm = p.getFontMetrics();
        return cy - (fm.ascent + fm.descent) / 2f;
    }

    public static void centerText(Canvas c, String s, float cx, float cy, Paint p) {
        c.drawText(s, cx - p.measureText(s) / 2f, baseline(p, cy), p);
    }

    public static void tick(View v) { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); }
    public static void tap(View v) { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); }

    // ── formatação ──

    public static String shutter(long ns) {
        if (ns <= 0) return "—";
        double s = ns / 1e9;
        if (s >= 0.3) return String.format(Locale.US, "%.1f\"", s);
        return "1/" + Math.round(1 / s);
    }

    public static String angle(float deg) {
        return (Math.abs(deg - Math.round(deg)) < 0.05f ? String.valueOf(Math.round(deg)) : String.format(Locale.US, "%.1f", deg)) + "°";
    }

    public static String timecode(long ms, int fps) {
        long t = ms / 1000;
        int f = (int) ((ms % 1000) * fps / 1000);
        return String.format(Locale.US, "%02d:%02d:%02d:%02d", t / 3600, (t / 60) % 60, t % 60, f);
    }

    public static String ev(int steps, float step) {
        float v = steps * step;
        if (Math.abs(v) < 0.05f) return "±0.0";
        return (v > 0 ? "+" : "−") + String.format(Locale.US, "%.1f", Math.abs(v));
    }

    public static String dist(float diopters) {
        if (diopters <= 0.02f) return "∞";
        float m = 1f / diopters;
        if (m >= 10) return Math.round(m) + "m";
        if (m >= 1) return String.format(Locale.US, "%.1fm", m);
        return Math.round(m * 100) + "cm";
    }

    public static String duration(long sec) {
        if (sec <= 0) return "0m";
        if (sec >= 3600) return String.format(Locale.US, "%dh%02dm", sec / 3600, (sec / 60) % 60);
        return (sec / 60) + "m";
    }

    // ── ícones desenhados ──

    /** Logo: olho de lince com tufos de orelha (mesmo desenho do ícone). */
    public static void logo(Canvas c, float cx, float cy, float r, Paint scratch) {
        float k = r / 24f;
        scratch.setStyle(Paint.Style.FILL);
        scratch.setColor(ACCENT);
        Path ears = new Path();
        ears.moveTo(cx - 19 * k, cy - 18 * k);
        ears.lineTo(cx - 15.5f * k, cy - 37 * k);
        ears.lineTo(cx - 6 * k, cy - 23.5f * k);
        ears.close();
        ears.moveTo(cx + 19 * k, cy - 18 * k);
        ears.lineTo(cx + 15.5f * k, cy - 37 * k);
        ears.lineTo(cx + 6 * k, cy - 23.5f * k);
        ears.close();
        c.drawPath(ears, scratch);
        scratch.setStyle(Paint.Style.STROKE);
        scratch.setStrokeWidth(5 * k);
        c.drawCircle(cx, cy, 24 * k, scratch);
        scratch.setStyle(Paint.Style.FILL);
        c.drawCircle(cx, cy, 11.5f * k, scratch);
        scratch.setColor(0xFF0B0B0E);
        Path pupil = new Path();
        pupil.moveTo(cx, cy - 10 * k);
        pupil.quadTo(cx + 4 * k, cy, cx, cy + 10 * k);
        pupil.quadTo(cx - 4 * k, cy, cx, cy - 10 * k);
        c.drawPath(pupil, scratch);
        scratch.setColor(0xFFFFFFFF);
        c.drawCircle(cx + 6.5f * k, cy - 6.5f * k, 2 * k, scratch);
    }

    public static void gear(Canvas c, float cx, float cy, float r, Paint p) {
        Path g = new Path();
        int teeth = 8;
        for (int i = 0; i < teeth * 2; i++) {
            double a0 = Math.PI * 2 * i / (teeth * 2);
            double a1 = Math.PI * 2 * (i + 1) / (teeth * 2);
            float rr = (i % 2 == 0) ? r : r * 0.78f;
            if (i == 0) g.moveTo(cx + (float) Math.cos(a0) * rr, cy + (float) Math.sin(a0) * rr);
            else g.lineTo(cx + (float) Math.cos(a0) * rr, cy + (float) Math.sin(a0) * rr);
            g.lineTo(cx + (float) Math.cos(a1) * rr, cy + (float) Math.sin(a1) * rr);
        }
        g.close();
        c.drawPath(g, p);
        c.drawCircle(cx, cy, r * 0.32f, p);
    }

    public static void bolt(Canvas c, float cx, float cy, float r, Paint p) {
        Path b = new Path();
        b.moveTo(cx + 0.15f * r, cy - r);
        b.lineTo(cx - 0.55f * r, cy + 0.12f * r);
        b.lineTo(cx - 0.02f * r, cy + 0.12f * r);
        b.lineTo(cx - 0.18f * r, cy + r);
        b.lineTo(cx + 0.55f * r, cy - 0.18f * r);
        b.lineTo(cx + 0.02f * r, cy - 0.18f * r);
        b.close();
        c.drawPath(b, p);
    }

    public static void flip(Canvas c, float cx, float cy, float r, Paint p) {
        android.graphics.RectF o = new android.graphics.RectF(cx - r, cy - r, cx + r, cy + r);
        c.drawArc(o, 200, 140, false, p);
        c.drawArc(o, 20, 140, false, p);
        float ax = cx + r * (float) Math.cos(Math.toRadians(340)), ay = cy + r * (float) Math.sin(Math.toRadians(340));
        c.drawLine(ax, ay, ax - r * 0.42f, ay - r * 0.12f, p);
        c.drawLine(ax, ay, ax + r * 0.05f, ay - r * 0.45f, p);
        float bx = cx + r * (float) Math.cos(Math.toRadians(160)), by = cy + r * (float) Math.sin(Math.toRadians(160));
        c.drawLine(bx, by, bx + r * 0.42f, by + r * 0.12f, p);
        c.drawLine(bx, by, bx - r * 0.05f, by + r * 0.45f, p);
    }
}
