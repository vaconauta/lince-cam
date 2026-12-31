package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.util.Locale;

import static com.bruno.lince.ui.Theme.dp;

/** Por cima da imagem: grade, nível, retícula de foco, avisos, borda de REC e gestos. */
public final class OverlayView extends View {
    public interface Listener {
        void onTapFocus(float nx, float ny);
        void onLockFocus(float nx, float ny);
        void onResetFocus();
        void onPinch(float factor);
        void onBackgroundTap();
        /** Toque na dica da IA: act = aplicar a sugestão; senão, dispensar. */
        default void onTip(boolean act) { }
        /** DUAL: toque dentro da janela PiP começa arrastar (coords normalizadas do overlay). */
        default boolean onPipDragStart(float nx, float ny) { return false; }
        default void onPipDrag(float nx, float ny) { }
        default void onPipDragEnd() { }
    }

    // IA: rostos (x0,y0,x1,y1,conf já no espaço da prévia), enquadramento, dica; guia de enquadramento
    public float[] faces = new float[0];
    public int faceCount;
    public boolean framing;
    /** Objetos do detector (já no espaço da tela, 0..1): x0,y0,x1,y1 por objeto. */
    public float[] objs = new float[0];
    public String[] objLabels = new String[0];
    public int objCount, objFocus = -1;
    /** Objeto em que o foco está travado e seguindo (tela, 0..1), ou null. */
    public float[] track;
    public String trackLabel;
    public String tip, tipAction;
    public float guideAr;
    public String guideName, desqName;
    private final RectF tipR = new RectF(), tipX = new RectF();
    private final Paint faceP = Theme.stroke(0xFFFFD60A, 1.6f);
    private final Paint faceTxt = Theme.text(8.5f, 0xFFFFD60A, true);
    private final Paint objP = Theme.stroke(0xCC6FD3FF, 1.2f);
    private final Paint objBg = Theme.fill(0xB0062A3A);
    private final Paint objTxt = Theme.text(8f, 0xFFBFEBFF, true);
    private final android.graphics.RectF objR = new android.graphics.RectF();
    private final Paint mask = Theme.fill(0x8C000000);
    private final Paint guideP = Theme.stroke(0xCCFFFFFF, 1f);
    private final Paint tipBg = Theme.fill(0xE6141418);
    private final Paint tipEdge = Theme.stroke(0x66FFB020, 1f);
    private final Paint tipTxt = Theme.text(11, Theme.TEXT, false);
    private final Paint tipAct = Theme.text(10.5f, Theme.ACCENT, true);
    private final Paint aiTag = Theme.text(8, 0xFF111111, true);
    private final Paint aiBg = Theme.fill(0xFFFFD60A);

    public int grid = 1;
    public boolean level = true, recording, locked;
    public float roll;
    /** Guia do sol: azimute relativo ao aparelho (−180..180) e elevação; −999 = desligado. */
    public float sunAzRel = -999f, sunEl;
    /** Caminho do sol no dia: pares azimute(abs)/elevação; heading atual p/ relativizar. */
    public float[] sunPath;
    public float sunHeading;
    private final Paint sunPathP = Theme.stroke(0x66FFD60A, 1.2f);
    private final Paint sunDot = Theme.fill(0xFFFFD60A);
    private final Paint sunP = Theme.stroke(0xFFFFD60A, 1.8f);
    private final Paint sunTxt = Theme.text(9, 0xFFFFD60A, true);
    public String lockText = "AF·AE TRAVADO";
    /** Janela DUAL (fração do overlay) para o arrastar por toque. */
    public boolean pipOn;
    public float pipFx, pipFy, pipFw, pipFh;
    private boolean draggingPip;

    private Listener L;
    private float fx = -1, fy;
    private long focusAt, flashAt, noticeAt;
    private String notice;
    private final Paint gridP = Theme.stroke(0x40FFFFFF, 0.8f);
    private final Paint lvl = Theme.stroke(Theme.TEXT, 1.5f);
    private final Paint ret = Theme.stroke(Theme.ACCENT, 1.6f);
    private final Paint recP = Theme.stroke(Theme.REC, 3f);
    private final Paint flash = Theme.fill(0xFF000000);
    private final Paint pill = Theme.fill(0xD9141418);
    private final Paint pillLine = Theme.stroke(Theme.LINE, 1f);
    private final Paint msg = Theme.text(13, Theme.TEXT, true);
    private final Paint tag = Theme.text(10, Theme.ACCENT, true);
    private final Paint deg = Theme.text(9, Theme.DIM, true);
    private final RectF r = new RectF();
    private final GestureDetector gd;
    private final ScaleGestureDetector sg;
    private boolean scaling;

    public OverlayView(Context c) {
        super(c);
        tag.setLetterSpacing(0.12f);
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (L == null) return true;
                if (tip != null && tipR.contains(e.getX(), e.getY())) {
                    Theme.tap(OverlayView.this);
                    L.onTip(!tipX.contains(e.getX(), e.getY()));
                    return true;
                }
                L.onBackgroundTap();
                showFocus(e.getX(), e.getY());
                L.onTapFocus(e.getX() / getWidth(), e.getY() / getHeight());
                return true;
            }

            @Override public boolean onDoubleTap(MotionEvent e) {
                if (L != null) L.onResetFocus();
                fx = -1;
                locked = false;
                invalidate();
                return true;
            }

            @Override public void onLongPress(MotionEvent e) {
                if (L == null || scaling) return;
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                showFocus(e.getX(), e.getY());
                locked = true;
                L.onLockFocus(e.getX() / getWidth(), e.getY() / getHeight());
            }
        });
        sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                scaling = true;
                return true;
            }

            @Override public boolean onScale(ScaleGestureDetector d) {
                if (L != null) L.onPinch(d.getScaleFactor());
                return true;
            }

            @Override public void onScaleEnd(ScaleGestureDetector d) { scaling = false; }
        });
    }

    public void setListener(Listener l) { L = l; }

    public void showFocus(float x, float y) {
        fx = x;
        fy = y;
        focusAt = SystemClock.uptimeMillis();
        locked = false;
        invalidate();
    }

    public void flash() {
        flashAt = SystemClock.uptimeMillis();
        invalidate();
    }

    public void notice(String s) {
        notice = s;
        noticeAt = SystemClock.uptimeMillis();
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        long now = SystemClock.uptimeMillis();
        boolean animating = false;

        if (grid == 1) {
            c.drawLine(w / 3, 0, w / 3, h, gridP);
            c.drawLine(2 * w / 3, 0, 2 * w / 3, h, gridP);
            c.drawLine(0, h / 3, w, h / 3, gridP);
            c.drawLine(0, 2 * h / 3, w, 2 * h / 3, gridP);
        } else if (grid == 2) {
            float s = dp(14);
            c.drawLine(w / 2 - s, h / 2, w / 2 + s, h / 2, gridP);
            c.drawLine(w / 2, h / 2 - s, w / 2, h / 2 + s, gridP);
        }

        if (sunPath != null && sunAzRel > -900) {
            float px0 = -1, py0 = 0;
            for (int i = 0; i + 1 < sunPath.length; i += 2) {
                float rel = ((sunPath[i] - sunHeading) % 360f + 540f) % 360f - 180f;
                if (Math.abs(rel) >= 85) { px0 = -1; continue; }
                float x = w / 2 + (rel / 90f) * (w * 0.42f);
                float y = h * 0.30f - (sunPath[i + 1] / 90f) * (h * 0.20f);
                x = Math.max(dp(24), Math.min(w - dp(24), x));
                y = Math.max(dp(70), Math.min(h * 0.62f, y));
                if (px0 >= 0) c.drawLine(px0, py0, x, y, sunPathP);
                sunDot.setAlpha(sunPath[i + 1] < 0 ? 70 : 200);
                c.drawCircle(x, y, dp(2.5f), sunDot);
                px0 = x; py0 = y;
            }
        }
        if (sunAzRel > -900) {
            float sx = w / 2 + (sunAzRel / 90f) * (w * 0.42f);
            float sy = h * 0.30f - (sunEl / 90f) * (h * 0.20f);
            sx = Math.max(dp(24), Math.min(w - dp(24), sx));
            sy = Math.max(dp(70), Math.min(h * 0.62f, sy));
            float sr = dp(15);
            c.drawCircle(sx, sy, sr, sunP);
            c.drawLine(sx - sr - dp(6), sy, sx - sr, sy, sunP);
            c.drawLine(sx + sr, sy, sx + sr + dp(6), sy, sunP);
            c.drawLine(sx, sy - sr - dp(6), sx, sy - sr, sunP);
            c.drawLine(sx, sy + sr, sx, sy + sr + dp(6), sunP);
            Theme.centerText(c, "SOL " + Math.round(sunEl) + "°", sx, sy - sr - dp(10), sunTxt);
        }

        if (level) {
            boolean ok = Math.abs(roll) < 1f;
            lvl.setColor(ok ? Theme.GREEN : 0xCCFFFFFF);
            float len = w * 0.09f, gap = w * 0.05f;
            c.save();
            c.rotate(roll, w / 2, h / 2);
            c.drawLine(w / 2 - gap - len, h / 2, w / 2 - gap, h / 2, lvl);
            c.drawLine(w / 2 + gap, h / 2, w / 2 + gap + len, h / 2, lvl);
            c.restore();
            if (!ok && Math.abs(roll) < 45) {
                String d = String.format(Locale.US, "%.0f°", Math.abs(roll));
                Theme.centerText(c, d, w / 2, h / 2 + dp(14), deg);
            }
        }

        if (fx >= 0) {
            float t = (now - focusAt) / 300f;
            float sc = t < 1 ? 1.35f - 0.35f * ease(t) : 1f;
            float alpha = locked ? 1f : Math.max(0f, 1f - Math.max(0, now - focusAt - 1600) / 500f);
            if (alpha > 0) {
                ret.setAlpha((int) (255 * alpha));
                float s = dp(34) * sc, k = dp(10);
                float l = fx - s, rt = fx + s, tp = fy - s, bt = fy + s;
                c.drawLine(l, tp, l + k, tp, ret); c.drawLine(l, tp, l, tp + k, ret);
                c.drawLine(rt, tp, rt - k, tp, ret); c.drawLine(rt, tp, rt, tp + k, ret);
                c.drawLine(l, bt, l + k, bt, ret); c.drawLine(l, bt, l, bt - k, ret);
                c.drawLine(rt, bt, rt - k, bt, ret); c.drawLine(rt, bt, rt, bt - k, ret);
                c.drawCircle(fx, fy, dp(2), ret);
                if (locked) Theme.centerText(c, lockText, fx, bt + dp(14), tag);
                animating = !locked;
            }
        }

        // guia de enquadramento: escurece o que fica fora da proporção escolhida
        if (guideAr > 0) {
            float ar = w / h;
            float gw = w, gh = h;
            if (guideAr > ar) gh = w / guideAr; else gw = h * guideAr;
            float gx = (w - gw) / 2, gy = (h - gh) / 2;
            if (gy > 0) { c.drawRect(0, 0, w, gy, mask); c.drawRect(0, h - gy, w, h, mask); }
            if (gx > 0) { c.drawRect(0, 0, gx, h, mask); c.drawRect(w - gx, 0, w, h, mask); }
            c.drawRect(gx, gy, gx + gw, gy + gh, guideP);
            if (guideName != null) c.drawText(guideName, gx + dp(6), gy + dp(12), deg);
        }
        if (desqName != null) c.drawText("DESANAMÓRFICO " + desqName, dp(10), h - dp(78), deg);

        // rostos detectados (ISP): cantos amarelos, o maior com etiqueta
        int biggest = -1;
        float bigA = 0;
        for (int i = 0; i < faceCount && i * 5 + 4 < faces.length; i++) {
            float a = (faces[i * 5 + 2] - faces[i * 5]) * (faces[i * 5 + 3] - faces[i * 5 + 1]);
            if (a > bigA) { bigA = a; biggest = i; }
        }
        for (int i = 0; i < faceCount && i * 5 + 4 < faces.length; i++) {
            float l = faces[i * 5] * w, t = faces[i * 5 + 1] * h, rr = faces[i * 5 + 2] * w, b = faces[i * 5 + 3] * h;
            if (rr < 0 || l > w || b < 0 || t > h) continue;
            float k = Math.min(dp(10), (rr - l) / 3);
            faceP.setAlpha(i == biggest ? 255 : 150);
            c.drawLine(l, t, l + k, t, faceP); c.drawLine(l, t, l, t + k, faceP);
            c.drawLine(rr, t, rr - k, t, faceP); c.drawLine(rr, t, rr, t + k, faceP);
            c.drawLine(l, b, l + k, b, faceP); c.drawLine(l, b, l, b - k, faceP);
            c.drawLine(rr, b, rr - k, b, faceP); c.drawLine(rr, b, rr, b - k, faceP);
            if (i == biggest) c.drawText(framing ? "ROSTO · ENQUADRANDO" : "ROSTO · FOCO", l, t - dp(5), faceTxt);
        }

        // objetos do detector neural: retângulo fino arredondado + etiqueta
        for (int i = 0; i < objCount && i * 4 + 3 < objs.length && i < objLabels.length; i++) {
            float l = objs[i * 4] * w, t = objs[i * 4 + 1] * h, rr = objs[i * 4 + 2] * w, b = objs[i * 4 + 3] * h;
            if (rr < 0 || l > w || b < 0 || t > h) continue;
            boolean f = i == objFocus;
            objP.setAlpha(f ? 255 : 170);
            objR.set(l, t, rr, b);
            c.drawRoundRect(objR, dp(6), dp(6), objP);
            String lb = f ? objLabels[i] + " · ENQUADRANDO" : objLabels[i];
            float tw = objTxt.measureText(lb);
            float ly = Math.max(dp(14), t);
            objR.set(l, ly - dp(14), l + tw + dp(10), ly);
            c.drawRoundRect(objR, dp(4), dp(4), objBg);
            c.drawText(lb, l + dp(5), ly - dp(4), objTxt);
        }

        // foco seguindo um objeto: cantos amarelos grossos + etiqueta
        if (track != null) {
            float l = track[0] * w, t = track[1] * h, rr = track[2] * w, b = track[3] * h;
            float k = Math.min(dp(16), Math.min(rr - l, b - t) / 3);
            ret.setAlpha(255);
            c.drawLine(l, t, l + k, t, ret); c.drawLine(l, t, l, t + k, ret);
            c.drawLine(rr, t, rr - k, t, ret); c.drawLine(rr, t, rr, t + k, ret);
            c.drawLine(l, b, l + k, b, ret); c.drawLine(l, b, l, b - k, ret);
            c.drawLine(rr, b, rr - k, b, ret); c.drawLine(rr, b, rr, b - k, ret);
            String lb = "FOCO · " + (trackLabel == null ? "SEGUINDO" : trackLabel);
            c.drawText(lb, l, Math.max(dp(12), t - dp(6)), faceTxt);
        }

        // dica do assistente de cena (IA)
        if (tip != null) {
            float tw = tipTxt.measureText(tip), aw = tipAction != null ? tipAct.measureText(tipAction) + dp(14) : 0;
            float th = dp(30), tx = dp(12), ty = h - dp(76) - th;
            tipR.set(tx, ty, tx + dp(30) + tw + aw + dp(30), ty + th);
            c.drawRoundRect(tipR, th / 2, th / 2, tipBg);
            c.drawRoundRect(tipR, th / 2, th / 2, tipEdge);
            r.set(tx + dp(7), ty + dp(8), tx + dp(25), ty + th - dp(8));
            c.drawRoundRect(r, dp(4), dp(4), aiBg);
            Theme.centerText(c, "IA", r.centerX(), r.centerY(), aiTag);
            c.drawText(tip, tx + dp(31), Theme.baseline(tipTxt, ty + th / 2), tipTxt);
            if (tipAction != null) c.drawText(tipAction, tx + dp(31) + tw + dp(12), Theme.baseline(tipAct, ty + th / 2), tipAct);
            float xx = tipR.right - dp(15), xy = ty + th / 2, xs = dp(4);
            tipX.set(tipR.right - dp(30), ty, tipR.right, ty + th);
            c.drawLine(xx - xs, xy - xs, xx + xs, xy + xs, deg);
            c.drawLine(xx - xs, xy + xs, xx + xs, xy - xs, deg);
        }

        if (recording) c.drawRect(dp(1.5f), dp(1.5f), w - dp(1.5f), h - dp(1.5f), recP);

        if (notice != null) {
            long age = now - noticeAt;
            float alpha = age < 2600 ? 1f : Math.max(0, 1 - (age - 2600) / 400f);
            if (alpha <= 0) {
                notice = null;
            } else {
                float tw = msg.measureText(notice);
                float cy = h * 0.22f;
                r.set(w / 2 - tw / 2 - dp(18), cy - dp(18), w / 2 + tw / 2 + dp(18), cy + dp(18));
                pill.setAlpha((int) (217 * alpha));
                pillLine.setAlpha((int) (36 * alpha));
                msg.setAlpha((int) (255 * alpha));
                c.drawRoundRect(r, dp(18), dp(18), pill);
                c.drawRoundRect(r, dp(18), dp(18), pillLine);
                Theme.centerText(c, notice, w / 2, cy, msg);
                animating = true;
            }
        }

        long fa = now - flashAt;
        if (fa < 180) {
            flash.setAlpha((int) (200 * (1 - fa / 180f)));
            c.drawRect(0, 0, w, h, flash);
            animating = true;
        }
        if (animating) postInvalidateOnAnimation();
    }

    private static float ease(float t) { return 1 - (1 - t) * (1 - t); }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (pipOn && getWidth() > 0 && getHeight() > 0 && L != null) {
            float nx = e.getX() / getWidth(), ny = e.getY() / getHeight();
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN && !draggingPip
                    && nx >= pipFx && nx <= pipFx + pipFw && ny >= pipFy && ny <= pipFy + pipFh) {
                if (L.onPipDragStart(nx, ny)) { draggingPip = true; return true; }
            } else if (draggingPip) {
                if (act == MotionEvent.ACTION_MOVE) { L.onPipDrag(nx, ny); return true; }
                if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                    draggingPip = false;
                    L.onPipDragEnd();
                    return true;
                }
                return true;
            }
        }
        sg.onTouchEvent(e);
        if (!sg.isInProgress()) gd.onTouchEvent(e);
        return true;
    }
}
