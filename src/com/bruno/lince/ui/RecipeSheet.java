package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

import com.bruno.lince.develop.Presets;
import com.bruno.lince.develop.Recipes;

import static com.bruno.lince.ui.Theme.dp;

/** Receitas pro: grade de cartões; um toque configura tudo para a situação. */
public final class RecipeSheet extends View {
    public interface Listener {
        void onRecipe(Recipes.Recipe r);
        void onClose();
    }

    private Listener L;
    private int pressed = -1;
    public int active = -1;
    private final Paint dim = Theme.fill(0xE6060608);
    private final Paint card = Theme.fill(0);
    private final Paint edge = Theme.stroke(0x1FFFFFFF, 1f);
    private final Paint title = Theme.text(15, Theme.TEXT, true);
    private final Paint sub = Theme.text(11, Theme.DIM, false);
    private final Paint name = Theme.text(12.5f, Theme.TEXT, true);
    private final Paint use = Theme.text(10, Theme.DIM, false);
    private final Paint spec = Theme.mono(9.5f, Theme.ACCENT, true);
    private final Paint look = Theme.text(9, Theme.DIM, true);
    private final Paint icon = Theme.stroke(Theme.ACCENT, 1.6f);
    private final Paint x = Theme.stroke(Theme.TEXT, 1.8f);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    public RecipeSheet(Context c) {
        super(c);
        title.setLetterSpacing(0.16f);
        look.setLetterSpacing(0.1f);
    }

    public void setListener(Listener l) { L = l; }

    private static final int COLS = 4, ROWS = 3;

    private RectF cell(int i, RectF out) {
        float w = getWidth(), h = getHeight();
        float left = dp(90), right = w - dp(90), top = dp(64), bottom = h - dp(18);
        float gap = dp(10);
        float cw = (right - left - gap * (COLS - 1)) / COLS, ch = (bottom - top - gap * (ROWS - 1)) / ROWS;
        int col = i % COLS, row = i / COLS;
        out.set(left + col * (cw + gap), top + row * (ch + gap), left + col * (cw + gap) + cw, top + row * (ch + gap) + ch);
        return out;
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth();
        c.drawRect(0, 0, w, getHeight(), dim);
        Paint lg = new Paint(Paint.ANTI_ALIAS_FLAG);
        Theme.logo(c, dp(104), dp(34), dp(9), lg);
        c.drawText("RECEITAS PRO", dp(124), Theme.baseline(title, dp(32)), title);
        c.drawText("formato, obturador, lente e look prontos · um toque e grava", dp(124) + title.measureText("RECEITAS PRO") + dp(16),
                Theme.baseline(sub, dp(32)), sub);
        Icons.close(c, w - dp(104), dp(32), dp(7), x);

        Recipes.Recipe[] all = Recipes.ALL;
        for (int i = 0; i < all.length && i < COLS * ROWS; i++) {
            Recipes.Recipe rc = all[i];
            cell(i, r);
            float s = pressed == i ? 0.97f : 1f;
            if (s != 1f) {
                float cx = r.centerX(), cy = r.centerY();
                r.set(cx - r.width() / 2 * s, cy - r.height() / 2 * s, cx + r.width() / 2 * s, cy + r.height() / 2 * s);
            }
            card.setColor(i == active ? 0xFF1E1A10 : 0xFF141418);
            c.drawRoundRect(r, dp(14), dp(14), card);
            glow.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom, 0x22FFB020, 0x00FFB020, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, dp(14), dp(14), glow);
            edge.setColor(i == active ? Theme.ACCENT : 0x1FFFFFFF);
            c.drawRoundRect(r, dp(14), dp(14), edge);

            float px = r.left + dp(14);
            Icons.glyph(c, rc.glyph, px + dp(11), r.top + dp(22), dp(10), icon);
            c.drawText(rc.name, px + dp(32), Theme.baseline(name, r.top + dp(22)), name);
            c.drawText(fit(rc.use, use, r.width() - dp(28)), px, r.top + dp(52), use);
            c.drawText(fit(rc.spec(), spec, r.width() - dp(28)), px, r.bottom - dp(28), spec);
            Presets.Look lk = Presets.find(rc.look);
            String lt = "LOOK " + (lk != null ? lk.name : "NATURAL") + (rc.baked && !"none".equals(rc.look) ? " · GRAVADO" : "");
            c.drawText(fit(lt, look, r.width() - dp(28)), px, r.bottom - dp(12), look);
        }
    }

    private static String fit(String s, Paint p, float max) {
        if (p.measureText(s) <= max) return s;
        while (s.length() > 3 && p.measureText(s + "…") > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    private int hit(float px, float py) {
        for (int i = 0; i < Recipes.ALL.length && i < COLS * ROWS; i++) if (cell(i, r).contains(px, py)) return i;
        return -1;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = hit(e.getX(), e.getY());
                invalidate();
                return true;
            case MotionEvent.ACTION_UP: {
                int h = hit(e.getX(), e.getY());
                if (h >= 0 && h == pressed && L != null) {
                    Theme.tap(this);
                    active = h;
                    L.onRecipe(Recipes.ALL[h]);
                } else if (h < 0 && pressed < 0 && L != null && (e.getY() < dp(60) || e.getX() < dp(80) || e.getX() > getWidth() - dp(80))) {
                    L.onClose();
                }
                pressed = -1;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pressed = -1;
                invalidate();
                return true;
            default:
                return true;
        }
    }
}
