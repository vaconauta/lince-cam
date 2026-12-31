package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import com.bruno.lince.gl.GlRenderer;

import static com.bruno.lince.ui.Theme.dp;

/** Histograma ou forma de onda ao vivo. Toque alterna entre os dois. */
public final class ScopeView extends View {
    public interface Listener { void onCycle(); }

    public int mode = 1; // 1 histograma, 2 forma de onda, 3 RGB, 4 vectorscope
    private final Paint rP = Theme.fill(0x8CFF453A), gP = Theme.fill(0x8C30D158), bP = Theme.fill(0x8C0A84FF);
    private final Paint vecGrid = Theme.stroke(0x40FFFFFF, 0.8f);
    private final Paint skinLine = Theme.stroke(0x99FFB020, 1f);
    private final Bitmap vecBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
    private final int[] vpx = new int[64 * 64];
    private GlRenderer.Analysis a;
    private Listener L;
    private final Bitmap wave = Bitmap.createBitmap(GlRenderer.AW, GlRenderer.WR, Bitmap.Config.ARGB_8888);
    private final int[] px = new int[GlRenderer.AW * GlRenderer.WR];
    private final Paint panel = Theme.fill(0x99000000);
    private final Paint border = Theme.stroke(Theme.LINE, 1f);
    private final Paint area = Theme.fill(0x8CFFFFFF);
    private final Paint edge = Theme.stroke(0xE6FFFFFF, 1f);
    private final Paint guide = Theme.stroke(0x33FFFFFF, 0.8f);
    private final Paint clip = Theme.fill(Theme.REC);
    private final Paint lbl = Theme.text(8, Theme.DIM, true);
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final Rect src = new Rect(0, 0, GlRenderer.AW, GlRenderer.WR);
    private final Rect dst = new Rect();

    public ScopeView(Context c) {
        super(c);
        lbl.setLetterSpacing(0.12f);
    }

    public void setListener(Listener l) { L = l; }

    public void setData(GlRenderer.Analysis an) {
        a = an;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), pad = dp(6);
        r.set(0, 0, w, h);
        c.drawRoundRect(r, dp(8), dp(8), panel);
        c.drawRoundRect(r, dp(8), dp(8), border);
        float x0 = pad, y0 = pad, iw = w - 2 * pad, ih = h - 2 * pad - dp(9);
        for (float g : new float[]{0.1f, 0.5f, 0.9f}) {
            if (mode == 2) c.drawLine(x0, y0 + ih * (1 - g), x0 + iw, y0 + ih * (1 - g), guide);
            else c.drawLine(x0 + iw * g, y0, x0 + iw * g, y0 + ih, guide);
        }
        c.drawText(mode == 2 ? "FORMA DE ONDA" : (mode == 3 ? "RGB" : (mode == 4 ? "VECTORSCOPE" : "HISTOGRAMA")), x0, h - dp(4), lbl);
        if (a == null) return;
        if (mode == 3) {
            float max = a.rgbMax;
            drawHist(c, a.hr, max, x0, y0, iw, ih, rP);
            drawHist(c, a.hg, max, x0, y0, iw, ih, gP);
            drawHist(c, a.hb, max, x0, y0, iw, ih, bP);
            return;
        }
        if (mode == 4) {
            float sz = Math.min(iw, ih), vx = x0 + (iw - sz) / 2, vy = y0 + (ih - sz) / 2;
            float cx = vx + sz / 2, cy = vy + sz / 2;
            c.drawCircle(cx, cy, sz / 2, vecGrid);
            c.drawCircle(cx, cy, sz / 4, vecGrid);
            // linha de tom de pele (~123° no vectorscope)
            double ang = Math.toRadians(-123);
            c.drawLine(cx, cy, cx + (float) Math.cos(ang) * sz / 2, cy + (float) Math.sin(ang) * sz / 2, skinLine);
            float vmax = (float) Math.sqrt(a.vecMax);
            for (int i = 0; i < 64 * 64; i++) {
                int v = a.vec[i];
                int al = v == 0 ? 0 : (int) Math.min(255, 50 + 205 * Math.sqrt(v) / vmax);
                int x = i % 64, y = i / 64;
                // cor aproximada do ponto (Cb/Cr → RGB) para o vectorscope parecer o de monitor
                float cb = (x - 32) / 32f, cr = (32 - y) / 32f;
                int R = clamp8(150 + 200 * cr), G = clamp8(150 - 60 * cb - 100 * cr), B = clamp8(150 + 200 * cb);
                vpx[i] = (al << 24) | (R << 16) | (G << 8) | B;
            }
            vecBmp.setPixels(vpx, 0, 64, 0, 0, 64, 64);
            dst.set((int) vx, (int) vy, (int) (vx + sz), (int) (vy + sz));
            src.set(0, 0, 64, 64);
            c.drawBitmap(vecBmp, src, dst, bmp);
            src.set(0, 0, GlRenderer.AW, GlRenderer.WR);
            return;
        }
        if (mode == 2) {
            int W = GlRenderer.AW, R = GlRenderer.WR;
            float max = (float) Math.sqrt(a.waveMax);
            for (int x = 0; x < W; x++) {
                for (int y = 0; y < R; y++) {
                    int v = a.wave[x * R + y];
                    int al = v == 0 ? 0 : (int) Math.min(255, 40 + 215 * Math.sqrt(v) / max);
                    px[(R - 1 - y) * W + x] = (al << 24) | 0x00E8F4FF;
                }
            }
            wave.setPixels(px, 0, W, 0, 0, W, R);
            dst.set((int) x0, (int) y0, (int) (x0 + iw), (int) (y0 + ih));
            c.drawBitmap(wave, src, dst, bmp);
        } else {
            path.reset();
            path.moveTo(x0, y0 + ih);
            float max = a.histMax;
            for (int i = 0; i < 64; i++) {
                float v = Math.min(1f, a.hist[i] / max);
                float x = x0 + iw * i / 63f;
                path.lineTo(x, y0 + ih - v * ih);
            }
            path.lineTo(x0 + iw, y0 + ih);
            path.close();
            c.drawPath(path, area);
            c.drawPath(path, edge);
            if (a.clip > 0.01f) c.drawRect(x0 + iw - dp(3), y0, x0 + iw, y0 + ih, clip);
            if (a.crush > 0.02f) c.drawRect(x0, y0, x0 + dp(3), y0 + ih, clip);
        }
    }

    private static int clamp8(float v) { return Math.max(0, Math.min(255, (int) v)); }

    private void drawHist(Canvas c, int[] hh, float max, float x0, float y0, float iw, float ih, Paint p) {
        path.reset();
        path.moveTo(x0, y0 + ih);
        for (int i = 0; i < 64; i++) path.lineTo(x0 + iw * i / 63f, y0 + ih - Math.min(1f, hh[i] / max) * ih);
        path.lineTo(x0 + iw, y0 + ih);
        path.close();
        c.drawPath(path, p);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP && L != null) {
            Theme.tap(this);
            L.onCycle();
        }
        return true;
    }
}
