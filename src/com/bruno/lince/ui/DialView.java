package com.bruno.lince.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import static com.bruno.lince.ui.Theme.dp;

/** Régua de valores com inércia (como o anel de uma lente). Mostra AUTO à esquerda quando cabe. */
public final class DialView extends View {
    public interface Listener {
        void onIndex(int i);
        void onAuto();
    }

    private Listener L;
    private String title = "";
    private String[] labels = {""};
    private int index, major = 1;
    private boolean showAuto, autoOn;
    private float spacing = dp(15), offset;
    private VelocityTracker vt;
    private ValueAnimator fling;
    private float lastX, downX;
    private boolean dragging, downOnAuto;

    private final Paint panel = Theme.fill(Theme.GLASS);
    private final Paint border = Theme.stroke(Theme.LINE, 1f);
    private final Paint tick = Theme.stroke(0x80FFFFFF, 1.2f);
    private final Paint mark = Theme.fill(Theme.ACCENT);
    private final Paint lab = Theme.text(11, Theme.DIM, true);
    private final Paint cur = Theme.text(15, Theme.ACCENT, true);
    private final Paint ttl = Theme.text(9, Theme.DIM, true);
    private final Paint autoP = Theme.text(11, Theme.TEXT, true);
    private final Paint autoBox = Theme.fill(Theme.ACCENT);
    private final Paint fadeL = new Paint(), fadeR = new Paint();
    private final RectF r = new RectF();
    private final Path tri = new Path();

    public DialView(Context c) {
        super(c);
        ttl.setLetterSpacing(0.16f);
        autoP.setLetterSpacing(0.12f);
    }

    public void configure(String title, String[] labels, int index, int major, float spacingDp, boolean showAuto, boolean autoOn, Listener l) {
        if (fling != null) fling.cancel();
        this.title = title;
        this.labels = labels.length == 0 ? new String[]{"—"} : labels;
        this.index = Math.max(0, Math.min(this.labels.length - 1, index));
        this.major = Math.max(1, major);
        this.spacing = dp(spacingDp);
        this.showAuto = showAuto;
        this.autoOn = autoOn;
        this.L = l;
        offset = this.index * spacing;
        invalidate();
    }

    public void setAuto(boolean on) {
        autoOn = on;
        invalidate();
    }

    public void setIndex(int i) {
        if (dragging || (fling != null && fling.isRunning())) return;
        index = Math.max(0, Math.min(labels.length - 1, i));
        offset = index * spacing;
        invalidate();
    }

    private float autoW() { return showAuto ? dp(74) : 0; }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { updateFades(); }

    private void updateFades() {
        float left = autoW(), w = getWidth();
        fadeL.setShader(new LinearGradient(left, 0, left + dp(60), 0, 0xFF141418, 0x00141418, Shader.TileMode.CLAMP));
        fadeR.setShader(new LinearGradient(w - dp(60), 0, w, 0, 0x00141418, 0xFF141418, Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        r.set(0, 0, w, h);
        c.drawRoundRect(r, dp(14), dp(14), panel);
        c.drawRoundRect(r, dp(14), dp(14), border);

        float left = autoW();
        if (showAuto) {
            r.set(dp(8), dp(8), left - dp(6), h - dp(8));
            if (autoOn) {
                autoBox.setColor(Theme.ACCENT);
                c.drawRoundRect(r, dp(10), dp(10), autoBox);
                autoP.setColor(0xFF111111);
            } else {
                autoBox.setColor(0x1AFFFFFF);
                c.drawRoundRect(r, dp(10), dp(10), autoBox);
                autoP.setColor(Theme.DIM);
            }
            Theme.centerText(c, "AUTO", r.centerX(), r.centerY(), autoP);
        }

        c.save();
        c.clipRect(left, 0, w, h);
        float cx = left + (w - left) / 2f;
        float base = h - dp(10);
        int first = (int) Math.floor((offset - (cx - left)) / spacing) - 1;
        int last = (int) Math.ceil((offset + (w - cx)) / spacing) + 1;
        for (int i = Math.max(0, first); i <= Math.min(labels.length - 1, last); i++) {
            float x = cx + i * spacing - offset;
            boolean isMajor = i % major == 0;
            float dist = Math.abs(x - cx) / ((w - left) / 2f);
            int alpha = (int) (255 * Math.max(0.25f, 1 - dist * 0.8f));
            tick.setAlpha(alpha);
            c.drawLine(x, base, x, base - (isMajor ? dp(13) : dp(7)), tick);
            if (isMajor && Math.abs(x - cx) > dp(28)) {
                lab.setAlpha(alpha);
                Theme.centerText(c, labels[i], x, base - dp(24), lab);
            }
        }
        c.drawRect(left, 0, left + dp(60), h, fadeL);
        c.drawRect(w - dp(60), 0, w, h, fadeR);
        c.restore();

        // marcador central e valor atual
        mark.setColor(Theme.ACCENT);
        c.drawRect(cx - dp(1.2f), base - dp(18), cx + dp(1.2f), base + dp(2), mark);
        tri.reset();
        tri.moveTo(cx - dp(5), base + dp(5));
        tri.lineTo(cx + dp(5), base + dp(5));
        tri.lineTo(cx, base - dp(1));
        tri.close();
        c.drawPath(tri, mark);
        cur.setColor(autoOn && showAuto ? Theme.TEXT : Theme.ACCENT);
        Theme.centerText(c, labels[index], cx, base - dp(28), cur);
        c.drawText(title, left + dp(12), Theme.baseline(ttl, dp(14)), ttl);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (fling != null) fling.cancel();
                downX = lastX = x;
                dragging = false;
                downOnAuto = showAuto && x < autoW();
                if (vt != null) vt.recycle();
                vt = VelocityTracker.obtain();
                vt.addMovement(e);
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (downOnAuto) return true;
                vt.addMovement(e);
                if (!dragging && Math.abs(x - downX) > dp(4)) dragging = true;
                if (dragging) {
                    setOffset(offset - (x - lastX));
                    lastX = x;
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (downOnAuto) {
                    if (x < autoW() && L != null) { Theme.tap(this); L.onAuto(); }
                    return true;
                }
                vt.addMovement(e);
                vt.computeCurrentVelocity(1000);
                float v = vt.getXVelocity();
                if (dragging) {
                    startFling(v);
                } else {
                    float left = autoW(), cx = left + (getWidth() - left) / 2f;
                    int i = Math.round((offset + (x - cx)) / spacing);
                    animateTo(Math.max(0, Math.min(labels.length - 1, i)));
                }
                dragging = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                animateTo(index);
                return true;
            default:
                return true;
        }
    }

    private void setOffset(float o) {
        offset = Math.max(0, Math.min((labels.length - 1) * spacing, o));
        int i = Math.round(offset / spacing);
        if (i != index) {
            index = i;
            Theme.tick(this);
            if (L != null) L.onIndex(i);
        }
        invalidate();
    }

    private void startFling(float v) {
        float target = offset - v * 0.22f;
        int i = Math.round(target / spacing);
        animateTo(Math.max(0, Math.min(labels.length - 1, i)));
    }

    private void animateTo(int i) {
        if (fling != null) fling.cancel();
        float to = i * spacing;
        fling = ValueAnimator.ofFloat(offset, to);
        fling.setDuration((long) Math.min(520, 160 + Math.abs(to - offset) / dp(1) * 0.9f));
        fling.setInterpolator(new DecelerateInterpolator(1.6f));
        fling.addUpdateListener(a -> setOffset((float) a.getAnimatedValue()));
        fling.start();
    }
}
