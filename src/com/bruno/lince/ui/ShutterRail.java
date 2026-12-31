package com.bruno.lince.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import static com.bruno.lince.ui.Theme.dp;

/**
 * Coluna da direita: [ajustes][estúdio] · FOTO/VÍDEO · captura · [looks][receitas] · galeria.
 */
public final class ShutterRail extends View {
    public interface Listener {
        void onShutter();
        void onMode(int mode);
        void onGallery();
        void onSettings();
        void onStudio();
        void onLooks();
        void onRecipes();
    }

    private static final int H_SET = 0, H_SHUT = 1, H_MODE = 2, H_GAL = 3, H_STUDIO = 4, H_LOOKS = 5, H_RECIPES = 6;

    private Listener L;
    private boolean photo, recording, busy;
    private int modeIdx = 1;
    public static final String[] MODES = {"FOTO", "VÍDEO", "LENTA", "RAW"};
    private float modeAnim = 1f;
    public boolean looksOn, recipesOn, settingsOn;
    private Bitmap thumb;
    private BitmapShader thumbShader;
    private float morph;
    private ValueAnimator anim;
    private int pressed = -1;

    private final Paint ring = Theme.stroke(Theme.TEXT, 3.2f);
    private final Paint fill = Theme.fill(Theme.REC);
    private final Paint glow = Theme.stroke(Theme.REC, 2f);
    private final Paint glassFill = Theme.fill(0);
    private final Paint glassEdge = Theme.stroke(0, 1f);
    private final Paint chev = Theme.stroke(Theme.TEXT, 1.8f);
    private final Paint icon = Theme.stroke(Theme.TEXT, 1.6f);
    private final Paint mode = Theme.text(10, Theme.TEXT, true);
    private final Paint cap = Theme.text(7.5f, Theme.DIM, true);
    private final Paint thumbP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Matrix m = new Matrix();

    public ShutterRail(Context c) {
        super(c);
        mode.setLetterSpacing(0.06f);
        cap.setLetterSpacing(0.14f);
    }

    public void setListener(Listener l) { L = l; }

    public void setPhoto(boolean p) {
        photo = p;
        invalidate();
    }

    public void setModeIndex(int m) {
        if (m != modeIdx) {
            float from = modeIdx;
            modeIdx = m;
            ValueAnimator va = ValueAnimator.ofFloat(from, m);
            va.setDuration(220);
            va.setInterpolator(new DecelerateInterpolator());
            va.addUpdateListener(a -> { modeAnim = (float) a.getAnimatedValue(); invalidate(); });
            va.start();
        }
        photo = m == 0;
        invalidate();
    }

    public void setBusy(boolean b) {
        busy = b;
        invalidate();
    }

    public void setRecording(boolean rec) {
        if (rec == recording) return;
        recording = rec;
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(morph, rec ? 1f : 0f);
        anim.setDuration(260);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            morph = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    public void setThumb(Bitmap b) {
        thumb = b;
        thumbShader = b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        invalidate();
    }

    /** Deck largo (retrato): botões espalhados pelas bordas, dial no centro. */
    private boolean wide() { return getWidth() > getHeight() * 1.5f; }
    private float colL() { return wide() ? dp(38) : getWidth() / 2f - dp(23); }
    private float colR() { return wide() ? getWidth() - dp(38) : getWidth() / 2f + dp(23); }
    private float topY() { return dp(30); }
    private float modeY() { return wide() ? shutY() - dp(74) : getHeight() * 0.27f; }
    private float shutY() { return wide() ? getHeight() * 0.46f : getHeight() * 0.5f; }
    private float toolsY() { return wide() ? getHeight() - dp(40) : getHeight() * 0.72f; }
    private float thumbY() { return getHeight() - dp(38); }

    private void smallButton(Canvas c, float cx, float cy, boolean on, boolean down, int which, String caption) {
        float br = dp(19) * (down ? 0.92f : 1f);
        r.set(cx - br, cy - br, cx + br, cy + br);
        if (on) {
            glassFill.setColor(Theme.ACCENT);
            c.drawCircle(cx, cy, br, glassFill);
        } else {
            Theme.glass(c, r, br, glassFill, glassEdge);
        }
        icon.setColor(on ? 0xFF111111 : Theme.TEXT);
        float k = dp(8.5f);
        Theme.spin(c, cx, cy);
        switch (which) {
            case H_SET: Theme.gear(c, cx, cy, k * 1.05f, icon); break;
            case H_STUDIO: Icons.studio(c, cx, cy, k, icon); break;
            case H_LOOKS: Icons.looks(c, cx, cy, k * 1.05f, icon); break;
            case H_RECIPES: Icons.spark(c, cx, cy, k, icon); break;
            default: Icons.clapper(c, cx, cy, k * 0.95f, icon); break;
        }
        c.restore();
        float f = Theme.flat();
        if (caption != null && f > 0.05f) {
            cap.setAlpha((int) (255 * f));
            Theme.centerText(c, caption, cx, cy + br + dp(9), cap);
            cap.setAlpha(255);
        }
    }

    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f;

        smallButton(c, colL(), topY(), settingsOn, pressed == H_SET, H_SET, "AJUSTES");
        smallButton(c, colR(), topY(), false, pressed == H_STUDIO, H_STUDIO, "ESTÚDIO");

        // seletor de modo: pílula com o modo atual no meio e setas ‹ › nos lados (seta apagada = não há mais modos)
        float my = modeY(), pw = dp(112), ph = dp(30);
        c.save();
        c.rotate(Theme.uiRot, cx, my);
        r.set(cx - pw / 2, my - ph / 2, cx + pw / 2, my + ph / 2);
        Theme.glass(c, r, ph / 2, glassFill, glassEdge);
        c.save();
        c.clipRect(r);
        float step = dp(60);
        float pill = dp(32);
        r.set(cx - pill, my - ph / 2 + dp(3), cx + pill, my + ph / 2 - dp(3));
        glassFill.setColor(modeIdx == 3 ? 0xFFFF5A4E : (modeIdx == 2 ? 0xFF64D2FF : Theme.ACCENT));
        c.drawRoundRect(r, ph / 2, ph / 2, glassFill);
        c.save();
        c.clipRect(cx - pill, my - ph / 2, cx + pill, my + ph / 2);
        for (int i = 0; i < MODES.length; i++) {
            float d = Math.abs(i - modeAnim);
            if (d > 0.99f) continue;
            mode.setColor(0xFF111111);
            mode.setAlpha((int) (255 * (1 - d)));
            Theme.centerText(c, MODES[i], cx + (i - modeAnim) * step, my, mode);
        }
        mode.setAlpha(255);
        c.restore();
        c.restore();
        float ax = pw / 2 - dp(10), ak = dp(4.5f);
        for (int sgn = -1; sgn <= 1; sgn += 2) {
            boolean can = sgn < 0 ? modeIdx > 0 : modeIdx < MODES.length - 1;
            chev.setColor(can ? Theme.TEXT : 0x40FFFFFF);
            float x = cx + sgn * ax;
            c.drawLine(x - sgn * ak * 0.6f, my - ak, x + sgn * ak * 0.6f, my, chev);
            c.drawLine(x + sgn * ak * 0.6f, my, x - sgn * ak * 0.6f, my + ak, chev);
        }
        c.restore();

        // captura
        float sy = shutY(), R = dp(36);
        float press = pressed == H_SHUT ? 0.93f : 1f;
        if (recording) {
            float t = (SystemClock.uptimeMillis() % 1600) / 1600f;
            glow.setAlpha((int) (200 * (1 - t)));
            c.drawCircle(cx, sy, R + dp(4) + dp(10) * t, glow);
            postInvalidateOnAnimation();
        }
        // botão de metal: anel de aço escovado e miolo escuro côncavo
        Theme.chrome(c, cx, sy, R + dp(2), R - dp(4));
        if (busy) { glassFill.setColor(0x88000000); c.drawCircle(cx, sy, R + dp(2), glassFill); }
        if (photo) {
            fill.setShader(new android.graphics.RadialGradient(cx, sy - dp(8), R, 0xFFFFFFFF, 0xFFBDBDC2, Shader.TileMode.CLAMP));
            fill.setColor(busy ? 0x66FFFFFF : Theme.TEXT);
            c.drawCircle(cx, sy, (R - dp(9f)) * press, fill);
            fill.setShader(null);
        } else {
            fill.setShader(new android.graphics.RadialGradient(cx, sy - dp(10), R, 0xFFFF6A5E, 0xFFC4170D, Shader.TileMode.CLAMP));
            float big = R - dp(9f), small = dp(14);
            float s = (big + (small - big) * morph) * press;
            float corner = s * (1 - morph) + dp(5) * morph;
            r.set(cx - s, sy - s, cx + s, sy + s);
            c.drawRoundRect(r, corner, corner, fill);
            fill.setShader(null);
        }

        smallButton(c, colL(), toolsY(), looksOn, pressed == H_LOOKS, H_LOOKS, "LOOKS");
        smallButton(c, colR(), toolsY(), recipesOn, pressed == H_RECIPES, H_RECIPES, "IA");

        // galeria
        float ty = thumbY(), tr = dp(20);
        if (thumbShader != null) {
            float sc = Math.max(2 * tr / thumb.getWidth(), 2 * tr / thumb.getHeight());
            m.reset();
            m.setScale(sc, sc);
            m.postTranslate(cx - thumb.getWidth() * sc / 2, ty - thumb.getHeight() * sc / 2);
            thumbShader.setLocalMatrix(m);
            thumbP.setShader(thumbShader);
            r.set(cx - tr, ty - tr, cx + tr, ty + tr);
            Theme.spin(c, cx, ty);
            c.drawRoundRect(r, dp(10), dp(10), thumbP);
            c.restore();
        } else {
            r.set(cx - tr, ty - tr, cx + tr, ty + tr);
            glassFill.setColor(0xFF1A1A1F);
            c.drawRoundRect(r, dp(10), dp(10), glassFill);
        }
        glassEdge.setColor(0x66FFFFFF);
        c.drawRoundRect(r, dp(10), dp(10), glassEdge);
    }

    private int hit(float x, float y) {
        float cx = getWidth() / 2f;
        if (Math.hypot(x - colL(), y - topY()) < dp(25)) return H_SET;
        if (Math.hypot(x - colR(), y - topY()) < dp(25)) return H_STUDIO;
        if (Math.hypot(x - cx, y - shutY()) < dp(48)) return H_SHUT;
        if (Math.abs(x - cx) < dp(62) && Math.abs(y - modeY()) < dp(Theme.flat() > 0.5f ? 24 : 62)) return H_MODE;
        if (Math.hypot(x - colL(), y - toolsY()) < dp(25)) return H_LOOKS;
        if (Math.hypot(x - colR(), y - toolsY()) < dp(25)) return H_RECIPES;
        if (Math.hypot(x - cx, y - thumbY()) < dp(28)) return H_GAL;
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
                switch (h) {
                    case H_SET: L.onSettings(); break;
                    case H_SHUT: L.onShutter(); break;
                    case H_MODE: {
                        // seta da esquerda/direita troca para o vizinho; tocar no nome avança (e volta ao início no fim)
                        // em pé o seletor fica girado: a seta vira para cima/baixo
                        double a2 = Math.toRadians(-Theme.uiRot);
                        float ex = e.getX() - getWidth() / 2f, ey = e.getY() - modeY();
                        float mx = (float) (ex * Math.cos(a2) - ey * Math.sin(a2));
                        int m = mx < -dp(30) ? modeIdx - 1 : (mx > dp(30) ? modeIdx + 1 : (modeIdx + 1) % MODES.length);
                        if (m >= 0 && m < MODES.length && m != modeIdx) L.onMode(m);
                        break;
                    }
                    case H_GAL: L.onGallery(); break;
                    case H_STUDIO: L.onStudio(); break;
                    case H_LOOKS: L.onLooks(); break;
                    case H_RECIPES: L.onRecipes(); break;
                    default: break;
                }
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
