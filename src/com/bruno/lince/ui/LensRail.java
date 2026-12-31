package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

import static com.bruno.lince.ui.Theme.dp;

/** Coluna da esquerda: cápsula de lentes (0.6× a 10×) e, embaixo, lanterna e troca de câmera. */
public final class LensRail extends View {
    public interface Listener {
        void onZoom(float z);
        void onTorch();
        void onFlip();
    }

    private Listener L;
    private float[] stops = {0.6f, 1f, 3f, 5f, 10f};
    private String[] mm = {"13", "24", "70", "115", "230"};
    public float zoom = 1f;
    public boolean torch, torchAvailable = true;
    private int pressed = -1;

    private final Paint glassFill = Theme.fill(0);
    private final Paint glassEdge = Theme.stroke(0, 1f);
    private final Paint fill = Theme.fill(Theme.ACCENT);
    private final Paint num = Theme.mono(13, Theme.TEXT, true);
    private final Paint sub = Theme.text(8, Theme.DIM, true);
    private final Paint icon = Theme.stroke(Theme.TEXT, 1.7f);
    private final Paint iconFill = Theme.fill(Theme.TEXT);
    private final Paint badge = Theme.mono(10.5f, Theme.ACCENT, true);
    private final RectF r = new RectF();

    public LensRail(Context c) { super(c); }

    public void setListener(Listener l) { L = l; }

    public void setStops(float[] s, String[] labelsMm) {
        stops = s;
        mm = labelsMm;
        invalidate();
    }

    private float btn() { return dp(44); }
    private float flipY() { return getHeight() - dp(14) - btn() / 2; }
    private float torchY() { return flipY() - btn() - dp(10); }

    /** Diâmetro de cada lente, ajustado para caber acima da lanterna. */
    private float d() {
        float bottom = (torchAvailable ? torchY() : flipY()) - btn() / 2 - dp(16);
        float avail = bottom - dp(14) - dp(12);
        return Math.min(dp(46), (avail - (stops.length - 1) * dp(4)) / stops.length);
    }

    private float capTop() { return dp(14); }

    private float stopY(int i) { return capTop() + dp(6) + i * (d() + dp(4)) + d() / 2f; }

    private float capBottom() { return stopY(stops.length - 1) + d() / 2f + dp(6); }

    private int activeStop() {
        int best = -1;
        float bd = 1e9f;
        for (int i = 0; i < stops.length; i++) {
            float dd = Math.abs(zoom / stops[i] - 1f);
            if (dd < bd) { bd = dd; best = i; }
        }
        return bd < 0.04f ? best : -1;
    }

    private boolean horiz() { return getWidth() > getHeight() * 1.5f; }

    private float pillW() { return Math.min(dp(74), (getWidth() - dp(150)) / stops.length); }
    private float pillCx(int i) { return dp(12) + pillW() / 2f + i * (pillW() + dp(8)); }
    private float torchCx() { return getWidth() - dp(84); }
    private float flipCx() { return getWidth() - dp(30); }

    @Override protected void onDraw(Canvas c) {
        if (horiz()) { drawHoriz(c); return; }
        float cx = getWidth() / 2f;
        float D = d();
        r.set(cx - D / 2 - dp(6), capTop(), cx + D / 2 + dp(6), capBottom());
        Theme.glass(c, r, (D + dp(12)) / 2f, glassFill, glassEdge);
        int act = activeStop();
        for (int i = 0; i < stops.length; i++) {
            float cy = stopY(i), rr = D / 2f * (pressed == i ? 0.92f : 1f);
            boolean on = i == act;
            if (on) {
                // lente ativa: aro de metal fino em volta do âmbar
                Theme.chrome(c, cx, cy, rr, rr - dp(1.6f));
                fill.setShader(new android.graphics.RadialGradient(cx, cy - rr * 0.4f, rr * 1.4f, 0xFFB79CFF, 0xFF8B5CF6, android.graphics.Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, rr - dp(1.6f), fill);
                fill.setShader(null);
                num.setColor(0xFF111111);
                sub.setColor(0xA6111111);
            } else {
                num.setColor(Theme.TEXT);
                sub.setColor(0x80FFFFFF);
            }
            Theme.spin(c, cx, cy);
            Theme.centerText(c, label(stops[i]), cx, cy - dp(4.5f), num);
            Theme.centerText(c, mm[i] + "mm", cx, cy + dp(9), sub);
            c.restore();
        }
        if (act < 0) {
            String z = String.format(Locale.US, "%.1f×", zoom);
            r.set(cx - dp(24), capBottom() + dp(6), cx + dp(24), capBottom() + dp(26));
            fill.setColor(0xCC000000);
            c.drawRoundRect(r, dp(10), dp(10), fill);
            Theme.spin(c, cx, r.centerY());
            Theme.centerText(c, z, cx, r.centerY(), badge);
            c.restore();
        }
        float br = btn() / 2;
        if (torchAvailable) {
            float ty = torchY();
            r.set(cx - br, ty - br, cx + br, ty + br);
            if (torch) {
                fill.setColor(Theme.ACCENT);
                c.drawCircle(cx, ty, br, fill);
            } else {
                Theme.glass(c, r, br, glassFill, glassEdge);
            }
            iconFill.setColor(torch ? 0xFF111111 : Theme.TEXT);
            Theme.bolt(c, cx, ty, dp(9), iconFill);
        }
        float fy = flipY();
        r.set(cx - br, fy - br, cx + br, fy + br);
        Theme.glass(c, r, br, glassFill, glassEdge);
        Theme.spin(c, cx, fy);
        Theme.flip(c, cx, fy, dp(8.5f), icon);
        c.restore();
    }

    /** Retrato: pílulas lado a lado (estilo Rabbit), lanterna/troca à direita. */
    private void drawHoriz(Canvas c) {
        float cy = getHeight() / 2f, pw = pillW(), ph = Math.min(dp(46), getHeight() - dp(8));
        int act = activeStop();
        r.set(dp(6), cy - ph / 2, dp(12) + stops.length * (pw + dp(8)) - dp(8), cy + ph / 2);
        Theme.glass(c, r, ph / 2f, glassFill, glassEdge);
        for (int i = 0; i < stops.length; i++) {
            float cx = pillCx(i);
            r.set(cx - pw / 2, cy - ph / 2 + dp(3), cx + pw / 2, cy + ph / 2 - dp(3));
            boolean on = i == act;
            if (on) {
                fill.setShader(new android.graphics.LinearGradient(0, r.top, 0, r.bottom, 0xFFB79CFF, 0xFF8B5CF6, android.graphics.Shader.TileMode.CLAMP));
                c.drawRoundRect(r, (ph - dp(6)) / 2f, (ph - dp(6)) / 2f, fill);
                fill.setShader(null);
                num.setColor(0xFF111111); sub.setColor(0xA6111111);
            } else {
                num.setColor(Theme.TEXT); sub.setColor(0x80FFFFFF);
            }
            Theme.spin(c, cx, cy);
            Theme.centerText(c, mm[i] + "mm", cx, cy - dp(5), num);
            Theme.centerText(c, (stops[i] < 1 ? String.format(Locale.US, "%.1f×", stops[i]) : Math.round(stops[i]) + "×"), cx, cy + dp(10), sub);
            c.restore();
        }
        float br = Math.min(dp(21), ph / 2 - dp(2));
        if (torchAvailable) {
            float tx = torchCx();
            r.set(tx - br, cy - br, tx + br, cy + br);
            if (torch) { fill.setColor(Theme.ACCENT); c.drawCircle(tx, cy, br, fill); }
            else Theme.glass(c, r, br, glassFill, glassEdge);
            iconFill.setColor(torch ? 0xFF111111 : Theme.TEXT);
            Theme.bolt(c, tx, cy, dp(9), iconFill);
        }
        float fx = flipCx();
        r.set(fx - br, cy - br, fx + br, cy + br);
        Theme.glass(c, r, br, glassFill, glassEdge);
        Theme.spin(c, fx, cy);
        Theme.flip(c, fx, cy, dp(8.5f), icon);
        c.restore();
    }

    private static String label(float z) {
        if (z < 1f) return String.format(Locale.US, "%.1f", z);
        return Math.round(z) + "×";
    }

    private int hit(float x, float y) {
        if (horiz()) {
            float cy = getHeight() / 2f;
            for (int i = 0; i < stops.length; i++)
                if (Math.abs(x - pillCx(i)) < pillW() / 2f + dp(4) && Math.abs(y - cy) < dp(28)) return i;
            if (torchAvailable && Math.hypot(x - torchCx(), y - cy) < dp(28)) return 100;
            if (Math.hypot(x - flipCx(), y - cy) < dp(28)) return 101;
            return -1;
        }
        float cx = getWidth() / 2f;
        for (int i = 0; i < stops.length; i++) if (Math.abs(x - cx) < dp(36) && Math.abs(y - stopY(i)) < (d() + dp(4)) / 2f) return i;
        if (torchAvailable && Math.hypot(x - cx, y - torchY()) < dp(28)) return 100;
        if (Math.hypot(x - cx, y - flipY()) < dp(28)) return 101;
        return -1;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            pressed = hit(e.getX(), e.getY());
            invalidate();
            return pressed >= 0;
        }
        if (a == MotionEvent.ACTION_UP) {
            int h = hit(e.getX(), e.getY());
            if (h >= 0 && h == pressed && L != null) {
                Theme.tap(this);
                if (h == 100) L.onTorch();
                else if (h == 101) L.onFlip();
                else L.onZoom(stops[h]);
            }
            pressed = -1;
            invalidate();
            return true;
        }
        if (a == MotionEvent.ACTION_CANCEL) {
            pressed = -1;
            invalidate();
        }
        return true;
    }
}
