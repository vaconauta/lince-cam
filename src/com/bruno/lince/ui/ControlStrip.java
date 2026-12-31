package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import static com.bruno.lince.ui.Theme.dp;

/** Rodapé com os chips de exposição. Toque abre a régua; toque longo alterna automático/manual. */
public final class ControlStrip extends View {
    public interface Listener {
        void onChip(int i);
        void onChipLong(int i);
    }

    public static final int ISO = 0, SHUT = 1, WB = 2, FOCUS = 3, EV = 4, LUT = 5;
    public final String[] labels = {"ISO", "OBTURADOR", "WB", "FOCO", "EV", "LOOK"};
    public final String[] values = {"—", "—", "AWB", "AF", "±0.0", "—"};
    public final boolean[] auto = {true, true, true, true, false, false};
    public final boolean[] disabled = new boolean[6];
    public int selected = -1;

    private Listener L;
    private final Paint shade = new Paint();
    private final Paint lab = Theme.text(8.5f, Theme.DIM, true);
    private final Paint val = Theme.mono(16, Theme.TEXT, true);
    private final Paint badge = Theme.text(8, Theme.ACCENT, true);
    private final Paint badgeBox = Theme.stroke(Theme.ACCENT, 1f);
    private final Paint sel = Theme.fill(0x1FFFFFFF);
    private final Paint bar = Theme.fill(Theme.ACCENT);
    private final RectF r = new RectF();
    private final GestureDetector gd;

    public ControlStrip(Context c) {
        super(c);
        lab.setLetterSpacing(0.14f);
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onSingleTapUp(MotionEvent e) {
                int i = index(e.getX());
                if (i >= 0 && L != null) { Theme.tap(ControlStrip.this); L.onChip(i); }
                return true;
            }

            @Override public void onLongPress(MotionEvent e) {
                int i = index(e.getX());
                if (i >= 0 && L != null) {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    L.onChipLong(i);
                }
            }
        });
    }

    public void setListener(Listener l) { L = l; }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        shade.setShader(new LinearGradient(0, 0, 0, h, 0x00000000, 0xD0000000, Shader.TileMode.CLAMP));
    }

    private float chipW() { return (getWidth() - dp(24)) / labels.length; }

    private int index(float x) {
        int i = (int) ((x - dp(12)) / chipW());
        return i >= 0 && i < labels.length ? i : -1;
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        c.drawRect(0, 0, w, h, shade);
        float cw = chipW();
        for (int i = 0; i < labels.length; i++) {
            float x0 = dp(12) + i * cw, cx = x0 + cw / 2;
            float top = h - dp(52), bottom = h - dp(6);
            if (i == selected) {
                r.set(x0 + dp(4), top, x0 + cw - dp(4), bottom);
                c.drawRoundRect(r, dp(10), dp(10), sel);
                r.set(cx - dp(14), bottom - dp(3), cx + dp(14), bottom);
                c.drawRoundRect(r, dp(2), dp(2), bar);
            }
            boolean off = disabled[i];
            lab.setColor(off ? Theme.FAINT : Theme.DIM);
            float labW = lab.measureText(labels[i]);
            float bw = auto[i] ? dp(13) : 0;
            float lx = cx - (labW + (bw > 0 ? bw + dp(5) : 0)) / 2;
            float ly = top + dp(13);
            lab.setAlpha((int) (lab.getAlpha() * Theme.flat()));
            c.drawText(labels[i], lx, Theme.baseline(lab, ly), lab);
            if (auto[i]) {
                float bx = lx + labW + dp(5);
                r.set(bx, ly - dp(6), bx + bw, ly + dp(6));
                badgeBox.setColor(off ? Theme.FAINT : Theme.ACCENT);
                c.drawRoundRect(r, dp(3), dp(3), badgeBox);
                badge.setColor(off ? Theme.FAINT : Theme.ACCENT);
                Theme.centerText(c, "A", r.centerX(), ly, badge);
            }
            val.setColor(off ? Theme.FAINT : (!auto[i] && i != EV && i != LUT ? Theme.ACCENT : Theme.TEXT));
            if (i == selected && !off) val.setColor(Theme.ACCENT);
            String v = values[i];
            float maxW = Theme.flat() > 0.5f ? cw - dp(10) : dp(44);
            float size = dp(i == LUT ? 13 : 16);
            if (i == LUT) val.setTypeface(Theme.condBold); else val.setTypeface(Theme.monoBold);
            val.setTextSize(size);
            while (val.measureText(v) > maxW && size > dp(10)) {
                size -= dp(1);
                val.setTextSize(size);
            }
            // em pé, o valor gira sozinho e o rótulo some (não cabe)
            Theme.spin(c, cx, top + dp(32));
            Theme.centerText(c, v, cx, top + dp(32), val);
            c.restore();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) { return gd.onTouchEvent(e); }
}
