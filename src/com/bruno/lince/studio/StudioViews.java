package com.bruno.lince.studio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.widget.OverScroller;

import com.bruno.lince.ui.Icons;
import com.bruno.lince.ui.Theme;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.bruno.lince.ui.Theme.dp;

/** Peças do Estúdio. */
final class StudioViews {
    private StudioViews() {}

    /** Barra superior: voltar, título, antes/depois, redefinir, salvar preset, exportar. */
    static final class Top extends View {
        interface Listener {
            void onBack();
            void onCompare(boolean on);
            void onReset();
            void onSavePreset();
            void onExport();
        }

        Listener L;
        String title = "ESTÚDIO", sub = "";
        boolean compare, busy;
        private int pressed = -1;
        private final Paint t = Theme.text(13, Theme.TEXT, true);
        private final Paint st = Theme.text(10, Theme.DIM, false);
        private final Paint icon = Theme.stroke(Theme.TEXT, 1.7f);
        private final Paint btn = Theme.text(10, Theme.TEXT, true);
        private final Paint fill = Theme.fill(0);
        private final Paint edge = Theme.stroke(0x26FFFFFF, 1f);
        private final RectF r = new RectF();
        private final RectF[] boxes = {new RectF(), new RectF(), new RectF(), new RectF()};
        private static final String[] LABELS = {"ANTES", "REDEFINIR", "SALVAR PRESET", "EXPORTAR"};

        Top(Context c) {
            super(c);
            t.setLetterSpacing(0.16f);
            btn.setLetterSpacing(0.1f);
        }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), cy = h / 2;
            Icons.back(c, dp(24), cy, dp(7), icon);
            Paint lg = new Paint(Paint.ANTI_ALIAS_FLAG);
            Theme.logo(c, dp(52), cy + dp(2), dp(8), lg);
            c.drawText(title, dp(68), Theme.baseline(t, cy - dp(6)), t);
            c.drawText(sub, dp(68), Theme.baseline(st, cy + dp(9)), st);
            float x = getWidth() - dp(12);
            for (int i = LABELS.length - 1; i >= 0; i--) {
                float bw = btn.measureText(LABELS[i]) + dp(i == 0 ? 40 : 28);
                r.set(x - bw, cy - dp(15), x, cy + dp(15));
                boxes[i].set(r);
                boolean primary = i == 3, on = i == 0 && compare;
                if (primary || on) {
                    fill.setColor(busy && primary ? 0x66FFB020 : Theme.ACCENT);
                    c.drawRoundRect(r, dp(15), dp(15), fill);
                    btn.setColor(0xFF111111);
                } else {
                    fill.setColor(pressed == i ? 0x33FFFFFF : 0x14FFFFFF);
                    c.drawRoundRect(r, dp(15), dp(15), fill);
                    c.drawRoundRect(r, dp(15), dp(15), edge);
                    btn.setColor(Theme.TEXT);
                }
                if (i == 0) {
                    icon.setColor(on ? 0xFF111111 : Theme.TEXT);
                    Icons.compare(c, r.left + dp(16), cy, dp(6), icon);
                    icon.setColor(Theme.TEXT);
                    c.drawText(LABELS[i], r.left + dp(28), Theme.baseline(btn, cy), btn);
                } else {
                    Theme.centerText(c, primary && busy ? "EXPORTANDO…" : LABELS[i], r.centerX(), cy, btn);
                }
                x -= bw + dp(8);
            }
        }

        private int hit(float x, float y) {
            if (x < dp(48)) return 10;
            for (int i = 0; i < boxes.length; i++) if (boxes[i].contains(x, y)) return i;
            return -1;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { pressed = hit(e.getX(), e.getY()); invalidate(); return true; }
            if (a == MotionEvent.ACTION_UP) {
                int h = hit(e.getX(), e.getY());
                if (h == pressed && L != null) {
                    Theme.tap(this);
                    switch (h) {
                        case 10: L.onBack(); break;
                        case 0: compare = !compare; L.onCompare(compare); break;
                        case 1: L.onReset(); break;
                        case 2: L.onSavePreset(); break;
                        case 3: if (!busy) L.onExport(); break;
                        default: break;
                    }
                }
                pressed = -1;
                invalidate();
            }
            if (a == MotionEvent.ACTION_CANCEL) { pressed = -1; invalidate(); }
            return true;
        }
    }

    /** Filme de fotos (LinceCam) com o cartão de importar no começo. */
    static final class Strip extends View {
        interface Listener {
            void onPick(Uri u);
            void onImport();
        }

        Listener L;
        final List<Uri> uris = new ArrayList<>();
        final Map<Uri, Bitmap> thumbs = new HashMap<>();
        Uri current;
        private float scroll;
        private final OverScroller sc;
        private VelocityTracker vt;
        private float downX, lastX;
        private boolean drag;
        private final Paint ph = Theme.fill(0xFF1C1C22);
        private final Paint sel = Theme.stroke(Theme.ACCENT, 2f);
        private final Paint plus = Theme.stroke(Theme.ACCENT, 1.8f);
        private final Paint lab = Theme.text(8, Theme.ACCENT, true);
        private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final android.graphics.Rect src = new android.graphics.Rect();

        Strip(Context c) {
            super(c);
            sc = new OverScroller(c);
            lab.setLetterSpacing(0.14f);
        }

        float cell() { return getHeight() - dp(12); }

        float maxScroll() { return Math.max(0, (uris.size() + 1) * (cell() + dp(6)) + dp(12) - getWidth()); }

        @Override public void computeScroll() {
            if (sc.computeScrollOffset()) {
                scroll = Math.max(0, Math.min(maxScroll(), sc.getCurrX()));
                postInvalidateOnAnimation();
            }
        }

        @Override protected void onDraw(Canvas c) {
            float s = cell(), y = dp(6);
            float x = dp(8) - scroll;
            r.set(x, y, x + s, y + s);
            ph.setColor(0xFF17171C);
            c.drawRoundRect(r, dp(8), dp(8), ph);
            Icons.plus(c, r.centerX(), r.centerY() - dp(5), dp(7), plus);
            Theme.centerText(c, "ABRIR", r.centerX(), r.bottom - dp(10), lab);
            for (int i = 0; i < uris.size(); i++) {
                float cx = dp(8) + (i + 1) * (s + dp(6)) - scroll;
                if (cx > getWidth() || cx + s < 0) continue;
                r.set(cx, y, cx + s, y + s);
                Bitmap b = thumbs.get(uris.get(i));
                if (b != null && !b.isRecycled()) {
                    c.save();
                    Path p = new Path();
                    p.addRoundRect(r, dp(8), dp(8), Path.Direction.CW);
                    c.clipPath(p);
                    int m = Math.min(b.getWidth(), b.getHeight());
                    src.set((b.getWidth() - m) / 2, (b.getHeight() - m) / 2, (b.getWidth() + m) / 2, (b.getHeight() + m) / 2);
                    c.drawBitmap(b, src, r, img);
                    c.restore();
                } else {
                    ph.setColor(0xFF1C1C22);
                    c.drawRoundRect(r, dp(8), dp(8), ph);
                }
                if (uris.get(i).equals(current)) {
                    r.inset(-dp(1.5f), -dp(1.5f));
                    c.drawRoundRect(r, dp(9), dp(9), sel);
                }
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    sc.forceFinished(true);
                    downX = lastX = e.getX();
                    drag = false;
                    if (vt != null) vt.recycle();
                    vt = VelocityTracker.obtain();
                    vt.addMovement(e);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    vt.addMovement(e);
                    if (!drag && Math.abs(e.getX() - downX) > dp(6)) drag = true;
                    if (drag) {
                        scroll = Math.max(0, Math.min(maxScroll(), scroll - (e.getX() - lastX)));
                        invalidate();
                    }
                    lastX = e.getX();
                    return true;
                case MotionEvent.ACTION_UP:
                    vt.addMovement(e);
                    if (drag) {
                        vt.computeCurrentVelocity(1000);
                        sc.fling((int) scroll, 0, (int) -vt.getXVelocity(), 0, 0, (int) maxScroll(), 0, 0);
                        postInvalidateOnAnimation();
                    } else if (L != null) {
                        int i = (int) ((e.getX() + scroll - dp(8)) / (cell() + dp(6)));
                        if (i == 0) { Theme.tap(this); L.onImport(); }
                        else if (i - 1 < uris.size() && i >= 1) { Theme.tick(this); L.onPick(uris.get(i - 1)); }
                    }
                    return true;
                default:
                    return true;
            }
        }
    }

    /** Histograma RGB sobreposto. */
    static final class Histo extends View {
        int[] r = new int[64], g = new int[64], b = new int[64];
        int max = 1;
        private final Paint bg = Theme.fill(0x99000000);
        private final Paint pr = Theme.fill(0x99FF4040), pg = Theme.fill(0x9940FF60), pb = Theme.fill(0x994080FF);
        private final Path p = new Path();
        private final RectF rr = new RectF();

        Histo(Context c) { super(c); }

        void set(int[] pxl) {
            int[] R = new int[64], G = new int[64], B = new int[64];
            for (int v : pxl) {
                R[((v >> 16) & 255) >> 2]++;
                G[((v >> 8) & 255) >> 2]++;
                B[(v & 255) >> 2]++;
            }
            int m = 1;
            for (int i = 1; i < 63; i++) m = Math.max(m, Math.max(R[i], Math.max(G[i], B[i])));
            r = R; g = G; b = B; max = m;
            invalidate();
        }

        private void curve(Canvas c, int[] h, Paint paint) {
            float w = getWidth(), hh = getHeight();
            p.reset();
            p.moveTo(dp(6), hh - dp(6));
            for (int i = 0; i < 64; i++) {
                float x = dp(6) + (w - dp(12)) * i / 63f;
                float y = hh - dp(6) - (hh - dp(12)) * Math.min(1f, h[i] / (float) max);
                p.lineTo(x, y);
            }
            p.lineTo(w - dp(6), hh - dp(6));
            p.close();
            c.drawPath(p, paint);
        }

        @Override protected void onDraw(Canvas c) {
            rr.set(0, 0, getWidth(), getHeight());
            c.drawRoundRect(rr, dp(10), dp(10), bg);
            curve(c, r, pr);
            curve(c, g, pg);
            curve(c, b, pb);
        }
    }

    /** Aviso curto no rodapé da imagem. */
    static final class Notice extends View {
        private String msg;
        private final Paint bg = Theme.fill(0xE6000000);
        private final Paint p = Theme.text(11.5f, Theme.TEXT, true);
        private final RectF r = new RectF();
        private final Handler h = new Handler(Looper.getMainLooper());
        private final Runnable hide = () -> { msg = null; invalidate(); };

        Notice(Context c) { super(c); }

        void show(String m) {
            msg = m;
            h.removeCallbacks(hide);
            h.postDelayed(hide, 2600);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            if (msg == null) return;
            float w = p.measureText(msg) + dp(32);
            r.set(getWidth() / 2f - w / 2, getHeight() / 2f - dp(16), getWidth() / 2f + w / 2, getHeight() / 2f + dp(16));
            c.drawRoundRect(r, dp(16), dp(16), bg);
            Theme.centerText(c, msg, r.centerX(), r.centerY(), p);
        }
    }
}
