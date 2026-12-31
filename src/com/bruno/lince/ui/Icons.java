package com.bruno.lince.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/** Ícones de traço, todos na mesma grade (raio r, traço da Paint recebida). */
public final class Icons {
    private static final Path P = new Path();
    private static final RectF R = new RectF();

    private Icons() {}

    /** Ajustes: três trilhos com botões (estilo mesa de som). */
    public static void sliders(Canvas c, float cx, float cy, float r, Paint p) {
        float[] ys = {-0.6f, 0f, 0.6f};
        float[] ks = {0.35f, -0.4f, 0.1f};
        for (int i = 0; i < 3; i++) {
            float y = cy + ys[i] * r;
            c.drawLine(cx - r, y, cx + r, y, p);
            Paint.Style st = p.getStyle();
            int col = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF0E0E12);
            c.drawCircle(cx + ks[i] * r, y, r * 0.24f, p);
            p.setColor(col);
            p.setStyle(st);
            c.drawCircle(cx + ks[i] * r, y, r * 0.24f, p);
        }
    }

    /** Looks: três círculos sobrepostos (canais de cor). */
    public static void looks(Canvas c, float cx, float cy, float r, Paint p) {
        float k = r * 0.52f;
        c.drawCircle(cx, cy - k * 0.55f, k, p);
        c.drawCircle(cx - k * 0.6f, cy + k * 0.45f, k, p);
        c.drawCircle(cx + k * 0.6f, cy + k * 0.45f, k, p);
    }

    /** Receitas: claquete. */
    /** Brilho de IA: estrela de quatro pontas grande e uma pequena. */
    public static void spark(Canvas c, float cx, float cy, float r, Paint p) {
        android.graphics.Path s = new android.graphics.Path();
        star4(s, cx - r * 0.15f, cy + r * 0.1f, r * 0.95f);
        star4(s, cx + r * 0.62f, cy - r * 0.6f, r * 0.42f);
        c.drawPath(s, p);
    }

    private static void star4(android.graphics.Path s, float x, float y, float r) {
        float k = r * 0.22f;
        s.moveTo(x, y - r);
        s.quadTo(x + k, y - k, x + r, y);
        s.quadTo(x + k, y + k, x, y + r);
        s.quadTo(x - k, y + k, x - r, y);
        s.quadTo(x - k, y - k, x, y - r);
        s.close();
    }

    public static void clapper(Canvas c, float cx, float cy, float r, Paint p) {
        R.set(cx - r, cy - r * 0.35f, cx + r, cy + r * 0.85f);
        c.drawRoundRect(R, r * 0.15f, r * 0.15f, p);
        P.reset();
        P.moveTo(cx - r, cy - r * 0.35f);
        P.lineTo(cx - r * 0.85f, cy - r * 0.9f);
        P.lineTo(cx + r * 0.95f, cy - r * 0.9f);
        P.lineTo(cx + r, cy - r * 0.35f);
        c.drawPath(P, p);
        for (int i = 0; i < 3; i++) {
            float x = cx - r * 0.45f + i * r * 0.6f;
            c.drawLine(x, cy - r * 0.9f, x - r * 0.3f, cy - r * 0.35f, p);
        }
    }

    /** Estúdio: imagem com varinha (revelar). */
    public static void studio(Canvas c, float cx, float cy, float r, Paint p) {
        R.set(cx - r, cy - r * 0.75f, cx + r * 0.55f, cy + r * 0.75f);
        c.drawRoundRect(R, r * 0.18f, r * 0.18f, p);
        P.reset();
        P.moveTo(cx - r * 0.8f, cy + r * 0.55f);
        P.lineTo(cx - r * 0.3f, cy - r * 0.05f);
        P.lineTo(cx + r * 0.05f, cy + r * 0.3f);
        P.lineTo(cx + r * 0.35f, cy + r * 0.05f);
        c.drawPath(P, p);
        // brilho
        float sx = cx + r * 0.85f, sy = cy - r * 0.75f, k = r * 0.32f;
        c.drawLine(sx - k, sy, sx + k, sy, p);
        c.drawLine(sx, sy - k, sx, sy + k, p);
    }

    public static void close(Canvas c, float cx, float cy, float r, Paint p) {
        c.drawLine(cx - r, cy - r, cx + r, cy + r, p);
        c.drawLine(cx - r, cy + r, cx + r, cy - r, p);
    }

    public static void back(Canvas c, float cx, float cy, float r, Paint p) {
        c.drawLine(cx + r * 0.4f, cy - r, cx - r * 0.5f, cy, p);
        c.drawLine(cx - r * 0.5f, cy, cx + r * 0.4f, cy + r, p);
    }

    public static void plus(Canvas c, float cx, float cy, float r, Paint p) {
        c.drawLine(cx - r, cy, cx + r, cy, p);
        c.drawLine(cx, cy - r, cx, cy + r, p);
    }

    public static void check(Canvas c, float cx, float cy, float r, Paint p) {
        P.reset();
        P.moveTo(cx - r, cy);
        P.lineTo(cx - r * 0.3f, cy + r * 0.7f);
        P.lineTo(cx + r, cy - r * 0.7f);
        c.drawPath(P, p);
    }

    public static void download(Canvas c, float cx, float cy, float r, Paint p) {
        c.drawLine(cx, cy - r, cx, cy + r * 0.35f, p);
        c.drawLine(cx - r * 0.5f, cy - r * 0.15f, cx, cy + r * 0.35f, p);
        c.drawLine(cx + r * 0.5f, cy - r * 0.15f, cx, cy + r * 0.35f, p);
        c.drawLine(cx - r, cy + r * 0.85f, cx + r, cy + r * 0.85f, p);
    }

    public static void star(Canvas c, float cx, float cy, float r, Paint p) {
        P.reset();
        for (int i = 0; i < 10; i++) {
            double a = -Math.PI / 2 + i * Math.PI / 5;
            float rr = i % 2 == 0 ? r : r * 0.45f;
            float x = cx + (float) Math.cos(a) * rr, y = cy + (float) Math.sin(a) * rr;
            if (i == 0) P.moveTo(x, y);
            else P.lineTo(x, y);
        }
        P.close();
        c.drawPath(P, p);
    }

    public static void reset(Canvas c, float cx, float cy, float r, Paint p) {
        R.set(cx - r, cy - r, cx + r, cy + r);
        c.drawArc(R, -60, 290, false, p);
        float ax = cx + r * (float) Math.cos(Math.toRadians(-60)), ay = cy + r * (float) Math.sin(Math.toRadians(-60));
        c.drawLine(ax, ay, ax - r * 0.5f, ay - r * 0.05f, p);
        c.drawLine(ax, ay, ax + r * 0.05f, ay + r * 0.5f, p);
    }

    public static void compare(Canvas c, float cx, float cy, float r, Paint p) {
        R.set(cx - r, cy - r * 0.75f, cx + r, cy + r * 0.75f);
        c.drawRoundRect(R, r * 0.15f, r * 0.15f, p);
        c.drawLine(cx, cy - r, cx, cy + r, p);
        Paint.Style st = p.getStyle();
        p.setStyle(Paint.Style.FILL);
        R.set(cx, cy - r * 0.75f, cx + r, cy + r * 0.75f);
        c.drawRoundRect(R, r * 0.15f, r * 0.15f, p);
        p.setStyle(st);
    }

    /** Glifos das receitas. */
    public static void glyph(Canvas c, int g, float cx, float cy, float r, Paint p) {
        switch (g) {
            case 0: { // filme: rolo
                c.drawCircle(cx - r * 0.35f, cy - r * 0.2f, r * 0.5f, p);
                c.drawCircle(cx + r * 0.45f, cy - r * 0.35f, r * 0.35f, p);
                R.set(cx - r, cy + r * 0.3f, cx + r * 0.5f, cy + r * 0.9f);
                c.drawRoundRect(R, r * 0.1f, r * 0.1f, p);
                c.drawLine(cx + r * 0.5f, cy + r * 0.6f, cx + r, cy + r * 0.35f, p);
                c.drawLine(cx + r * 0.5f, cy + r * 0.6f, cx + r, cy + r * 0.85f, p);
                break;
            }
            case 1: { // LOG: curva
                P.reset();
                P.moveTo(cx - r, cy + r * 0.8f);
                P.cubicTo(cx - r * 0.5f, cy - r * 0.6f, cx + r * 0.2f, cy - r * 0.7f, cx + r, cy - r * 0.8f);
                c.drawPath(P, p);
                c.drawLine(cx - r, cy + r, cx + r, cy + r, p);
                c.drawLine(cx - r, cy + r, cx - r, cy - r, p);
                break;
            }
            case 2: { // vlog: pessoa + seta
                c.drawCircle(cx - r * 0.25f, cy - r * 0.45f, r * 0.32f, p);
                R.set(cx - r * 0.9f, cy + r * 0.05f, cx + r * 0.4f, cy + r * 1.3f);
                c.drawArc(R, 180, 180, false, p);
                c.drawLine(cx + r * 0.55f, cy - r * 0.6f, cx + r, cy - r * 0.95f, p);
                break;
            }
            case 3: { // ação: raio de movimento
                for (int i = 0; i < 3; i++) c.drawLine(cx - r, cy - r * 0.5f + i * r * 0.5f, cx - r * 0.35f, cy - r * 0.5f + i * r * 0.5f, p);
                c.drawCircle(cx + r * 0.35f, cy, r * 0.6f, p);
                break;
            }
            case 4: { // pouca luz: lua
                R.set(cx - r, cy - r, cx + r, cy + r);
                c.drawArc(R, 70, 220, false, p);
                P.reset();
                P.moveTo(cx + r * 0.34f, cy + r * 0.94f);
                P.quadTo(cx - r * 0.55f, cy, cx + r * 0.34f, cy - r * 0.94f);
                c.drawPath(P, p);
                break;
            }
            case 5: { // entrevista: microfone
                R.set(cx - r * 0.35f, cy - r, cx + r * 0.35f, cy + r * 0.25f);
                c.drawRoundRect(R, r * 0.35f, r * 0.35f, p);
                R.set(cx - r * 0.7f, cy - r * 0.5f, cx + r * 0.7f, cy + r * 0.6f);
                c.drawArc(R, 0, 180, false, p);
                c.drawLine(cx, cy + r * 0.6f, cx, cy + r, p);
                break;
            }
            case 6: { // sol se pondo
                R.set(cx - r * 0.6f, cy - r * 0.4f, cx + r * 0.6f, cy + r * 0.8f);
                c.drawArc(R, 180, 180, false, p);
                c.drawLine(cx - r, cy + r * 0.2f, cx + r, cy + r * 0.2f, p);
                c.drawLine(cx - r * 0.6f, cy + r * 0.6f, cx + r * 0.6f, cy + r * 0.6f, p);
                for (int i = 0; i < 5; i++) {
                    double a = Math.PI + Math.PI * (i + 0.5) / 5;
                    c.drawLine(cx + (float) Math.cos(a) * r * 0.82f, cy + r * 0.2f + (float) Math.sin(a) * r * 0.82f,
                            cx + (float) Math.cos(a) * r, cy + r * 0.2f + (float) Math.sin(a) * r, p);
                }
                break;
            }
            case 7: { // HDR: texto em caixa
                R.set(cx - r, cy - r * 0.6f, cx + r, cy + r * 0.6f);
                c.drawRoundRect(R, r * 0.2f, r * 0.2f, p);
                for (int i = 0; i < 4; i++) {
                    float x = cx - r * 0.6f + i * r * 0.4f;
                    float h = r * (0.15f + 0.12f * i);
                    c.drawLine(x, cy + r * 0.3f, x, cy + r * 0.3f - h * 2, p);
                }
                break;
            }
            case 8: { // produto: caixa
                P.reset();
                P.moveTo(cx, cy - r);
                P.lineTo(cx + r, cy - r * 0.5f);
                P.lineTo(cx + r, cy + r * 0.6f);
                P.lineTo(cx, cy + r);
                P.lineTo(cx - r, cy + r * 0.6f);
                P.lineTo(cx - r, cy - r * 0.5f);
                P.close();
                c.drawPath(P, p);
                c.drawLine(cx - r, cy - r * 0.5f, cx, cy, p);
                c.drawLine(cx + r, cy - r * 0.5f, cx, cy, p);
                c.drawLine(cx, cy, cx, cy + r, p);
                break;
            }
            case 9: { // retrato: rosto
                c.drawCircle(cx, cy - r * 0.25f, r * 0.45f, p);
                R.set(cx - r * 0.9f, cy + r * 0.3f, cx + r * 0.9f, cy + r * 1.5f);
                c.drawArc(R, 200, 140, false, p);
                break;
            }
            case 10: { // paisagem: montanhas
                P.reset();
                P.moveTo(cx - r, cy + r * 0.7f);
                P.lineTo(cx - r * 0.3f, cy - r * 0.4f);
                P.lineTo(cx + r * 0.1f, cy + r * 0.2f);
                P.lineTo(cx + r * 0.45f, cy - r * 0.2f);
                P.lineTo(cx + r, cy + r * 0.7f);
                P.close();
                c.drawPath(P, p);
                c.drawCircle(cx + r * 0.55f, cy - r * 0.75f, r * 0.2f, p);
                break;
            }
            default: { // cidade
                R.set(cx - r, cy - r * 0.2f, cx - r * 0.35f, cy + r);
                c.drawRect(R, p);
                R.set(cx - r * 0.35f, cy - r, cx + r * 0.3f, cy + r);
                c.drawRect(R, p);
                R.set(cx + r * 0.3f, cy - r * 0.5f, cx + r, cy + r);
                c.drawRect(R, p);
                break;
            }
        }
    }
}
