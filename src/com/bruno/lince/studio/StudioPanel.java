package com.bruno.lince.studio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.bruno.lince.develop.Develop;
import com.bruno.lince.develop.DevelopLut;
import com.bruno.lince.develop.Presets;
import com.bruno.lince.ui.Theme;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.bruno.lince.ui.Theme.dp;

/** Painel de revelação: abas no topo, controles rolando embaixo. Tudo desenhado à mão. */
public final class StudioPanel extends FrameLayout {
    public interface Listener {
        /** color = mexeu na cor (refaz a LUT); senão só efeitos espaciais. */
        void onChange(boolean color);
        void onPreset(Presets.Look look);
        void onPresetLong(Presets.Look look);
    }

    public static final String[] TABS = {"PRESETS", "LUZ", "COR", "HSL", "GRADAÇÃO", "CURVA", "EFEITOS"};

    interface F { float get(); }
    interface S { void set(float v); }

    private final Develop d;
    private Listener L;
    private int tab = 0, hslMode = 1;
    private final LinearLayout list;
    private final ScrollView scroll;
    private final TabBar bar;
    public List<Presets.Look> looks = new ArrayList<>();
    public final Map<String, Bitmap> thumbs = new HashMap<>();
    public String presetId = "none";
    private PresetGrid grid;

    public StudioPanel(Context c, Develop d) {
        super(c);
        this.d = d;
        setBackgroundColor(0xFF111115);
        bar = new TabBar(c);
        addView(bar, new LayoutParams(LayoutParams.MATCH_PARENT, (int) dp(46)));
        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        scroll.setFadingEdgeLength((int) dp(20));
        scroll.setVerticalFadingEdgeEnabled(true);
        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, (int) dp(4), 0, (int) dp(24));
        scroll.addView(list, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        lp.topMargin = (int) dp(46);
        addView(scroll, lp);
        build();
    }

    public void setListener(Listener l) { L = l; }

    public void setTab(int t) {
        tab = t;
        bar.invalidate();
        build();
        scroll.scrollTo(0, 0);
    }

    public void refresh() {
        for (int i = 0; i < list.getChildCount(); i++) list.getChildAt(i).invalidate();
    }

    public void thumbsChanged() { if (grid != null) grid.invalidate(); }

    private void changed(boolean color) {
        if (L != null) L.onChange(color);
        refresh();
    }

    private static String sgn(float v) { return (v > 0.05f ? "+" : (v < -0.05f ? "−" : "")) + Math.round(Math.abs(v)); }

    private void build() {
        list.removeAllViews();
        grid = null;
        Context c = getContext();
        switch (tab) {
            case 0:
                grid = new PresetGrid(c);
                list.addView(grid);
                break;
            case 1:
                list.addView(new Slider(c, "Exposição", -3, 3, 0, () -> d.exposure, v -> d.exposure = v,
                        v -> String.format(Locale.US, "%s%.2f EV", v > 0.004f ? "+" : (v < -0.004f ? "−" : ""), Math.abs(v)), true, null));
                list.addView(new Slider(c, "Contraste", -100, 100, 0, () -> d.contrast, v -> d.contrast = v, StudioPanel::sgn, true, null));
                list.addView(new Slider(c, "Realces", -100, 100, 0, () -> d.highlights, v -> d.highlights = v, StudioPanel::sgn, true, null));
                list.addView(new Slider(c, "Sombras", -100, 100, 0, () -> d.shadows, v -> d.shadows = v, StudioPanel::sgn, true, null));
                list.addView(new Slider(c, "Brancos", -100, 100, 0, () -> d.whites, v -> d.whites = v, StudioPanel::sgn, true, null));
                list.addView(new Slider(c, "Pretos", -100, 100, 0, () -> d.blacks, v -> d.blacks = v, StudioPanel::sgn, true, null));
                list.addView(new Slider(c, "Desbotar", 0, 100, 0, () -> d.fade, v -> d.fade = v, StudioPanel::sgn, true, null));
                break;
            case 2:
                list.addView(new Seg(c, new String[]{"COR", "PRETO E BRANCO"}, () -> d.bw ? 1 : 0, i -> { d.bw = i == 1; changed(true); }));
                list.addView(new Slider(c, "Temperatura", -100, 100, 0, () -> d.temp, v -> d.temp = v, StudioPanel::sgn, true,
                        new int[]{0xFF3A7BFF, 0xFF9AA3AD, 0xFFFFC23A}));
                list.addView(new Slider(c, "Tonalidade", -100, 100, 0, () -> d.tint, v -> d.tint = v, StudioPanel::sgn, true,
                        new int[]{0xFF2FCB5A, 0xFF9AA3AD, 0xFFE040C8}));
                list.addView(new Slider(c, "Vibração", -100, 100, 0, () -> d.vibrance, v -> d.vibrance = v, StudioPanel::sgn, true, null));
                list.addView(new Slider(c, "Saturação", -100, 100, 0, () -> d.saturation, v -> d.saturation = v, StudioPanel::sgn, true, null));
                break;
            case 3: {
                list.addView(new Seg(c, new String[]{"MATIZ", "SATURAÇÃO", "LUMINÂNCIA"}, () -> hslMode, i -> { hslMode = i; build(); }));
                int[] cols = {0xFFFF3B30, 0xFFFF8A1F, 0xFFFFD60A, 0xFF30D158, 0xFF34D6E0, 0xFF2F6BFF, 0xFF9A4DFF, 0xFFFF3BB5};
                for (int i = 0; i < 8; i++) {
                    final int ch = i, m = hslMode;
                    int[] track;
                    if (m == 0) track = new int[]{cols[(i + 7) % 8], cols[i], cols[(i + 1) % 8]};
                    else if (m == 1) track = new int[]{0xFF808080, cols[i]};
                    else track = new int[]{0xFF000000, cols[i], 0xFFFFFFFF};
                    list.addView(new Slider(c, Develop.HSL_NAMES[i], -100, 100, 0, () -> d.hsl[ch][m], v -> d.hsl[ch][m] = v,
                            StudioPanel::sgn, true, track, cols[i]));
                }
                break;
            }
            case 4: {
                int[] rainbow = {0xFFFF3B30, 0xFFFFD60A, 0xFF30D158, 0xFF34D6E0, 0xFF2F6BFF, 0xFFE040C8, 0xFFFF3B30};
                list.addView(new Label(c, "SOMBRAS"));
                list.addView(new Slider(c, "Matiz", 0, 360, 210, () -> d.shHue, v -> d.shHue = v, v -> Math.round(v) + "°", true, rainbow));
                list.addView(new Slider(c, "Intensidade", 0, 100, 0, () -> d.shSat, v -> d.shSat = v, StudioPanel::sgn, true, null));
                list.addView(new Label(c, "MÉDIOS"));
                list.addView(new Slider(c, "Matiz", 0, 360, 30, () -> d.midHue, v -> d.midHue = v, v -> Math.round(v) + "°", true, rainbow));
                list.addView(new Slider(c, "Intensidade", 0, 100, 0, () -> d.midSat, v -> d.midSat = v, StudioPanel::sgn, true, null));
                list.addView(new Label(c, "REALCES"));
                list.addView(new Slider(c, "Matiz", 0, 360, 40, () -> d.hiHue, v -> d.hiHue = v, v -> Math.round(v) + "°", true, rainbow));
                list.addView(new Slider(c, "Intensidade", 0, 100, 0, () -> d.hiSat, v -> d.hiSat = v, StudioPanel::sgn, true, null));
                list.addView(new Label(c, "EQUILÍBRIO"));
                list.addView(new Slider(c, "Sombras ↔ Realces", -100, 100, 0, () -> d.balance, v -> d.balance = v, StudioPanel::sgn, true, null));
                break;
            }
            case 5:
                list.addView(new Curve(c));
                list.addView(new Slider(c, "Realces", -100, 100, 0, () -> d.cHighlights, v -> d.cHighlights = v, StudioPanel::sgn, true, null));
                list.addView(new Slider(c, "Claros", -100, 100, 0, () -> d.cLights, v -> d.cLights = v, StudioPanel::sgn, true, null));
                list.addView(new Slider(c, "Escuros", -100, 100, 0, () -> d.cDarks, v -> d.cDarks = v, StudioPanel::sgn, true, null));
                list.addView(new Slider(c, "Sombras", -100, 100, 0, () -> d.cShadows, v -> d.cShadows = v, StudioPanel::sgn, true, null));
                break;
            default:
                list.addView(new Slider(c, "Claridade", -100, 100, 0, () -> d.clarity, v -> d.clarity = v, StudioPanel::sgn, false, null));
                list.addView(new Slider(c, "Nitidez", 0, 100, 0, () -> d.sharpen, v -> d.sharpen = v, StudioPanel::sgn, false, null));
                list.addView(new Slider(c, "Vinheta", -100, 100, 0, () -> d.vignette, v -> d.vignette = v, StudioPanel::sgn, false, null));
                list.addView(new Slider(c, "Grão", 0, 100, 0, () -> d.grain, v -> d.grain = v, StudioPanel::sgn, false, null));
                list.addView(new Slider(c, "Tamanho do grão", 0, 100, 25, () -> d.grainSize, v -> d.grainSize = v, v -> String.valueOf(Math.round(v)), false, null));
                break;
        }
    }

    // ── abas ──

    private final class TabBar extends View {
        final Paint p = Theme.text(9.5f, Theme.DIM, true);
        final Paint on = Theme.fill(Theme.ACCENT);
        final Paint line = Theme.fill(0x14FFFFFF);
        float[] x0 = new float[TABS.length], x1 = new float[TABS.length];

        TabBar(Context c) {
            super(c);
            p.setLetterSpacing(0.1f);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float total = 0;
            for (String t : TABS) total += p.measureText(t);
            float gap = (w - dp(16) - total) / (TABS.length - 1);
            float x = dp(8);
            for (int i = 0; i < TABS.length; i++) {
                float tw = p.measureText(TABS[i]);
                x0[i] = x - gap / 2;
                x1[i] = x + tw + gap / 2;
                p.setColor(i == tab ? Theme.ACCENT : Theme.DIM);
                c.drawText(TABS[i], x, Theme.baseline(p, h / 2), p);
                if (i == tab) c.drawRoundRect(x, h - dp(4), x + tw, h - dp(2), dp(1), dp(1), on);
                x += tw + gap;
            }
            c.drawRect(0, h - dp(1), w, h, line);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                for (int i = 0; i < TABS.length; i++) {
                    if (e.getX() >= x0[i] && e.getX() <= x1[i] && i != tab) {
                        Theme.tick(this);
                        setTab(i);
                        break;
                    }
                }
            }
            return true;
        }
    }

    // ── linhas ──

    private static final class Label extends View {
        final String t;
        final Paint p = Theme.text(9.5f, Theme.ACCENT, true);

        Label(Context c, String t) {
            super(c);
            this.t = t;
            p.setLetterSpacing(0.2f);
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), (int) dp(30)); }

        @Override protected void onDraw(Canvas c) { c.drawText(t, dp(18), getHeight() - dp(6), p); }
    }

    private final class Seg extends View {
        final String[] opts;
        final java.util.function.IntSupplier get;
        final java.util.function.IntConsumer set;
        final Paint track = Theme.fill(0x14FFFFFF);
        final Paint on = Theme.fill(Theme.ACCENT);
        final Paint op = Theme.text(10, Theme.TEXT, true);
        final RectF r = new RectF();

        Seg(Context c, String[] opts, java.util.function.IntSupplier get, java.util.function.IntConsumer set) {
            super(c);
            this.opts = opts;
            this.get = get;
            this.set = set;
            op.setLetterSpacing(0.08f);
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), (int) dp(54)); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), pad = dp(16);
            r.set(pad, dp(12), w - pad, dp(46));
            c.drawRoundRect(r, dp(10), dp(10), track);
            float sw = (w - 2 * pad) / opts.length;
            int cur = get.getAsInt();
            for (int i = 0; i < opts.length; i++) {
                float x0 = pad + i * sw;
                if (i == cur) {
                    r.set(x0 + dp(3), dp(15), x0 + sw - dp(3), dp(43));
                    c.drawRoundRect(r, dp(8), dp(8), on);
                }
                op.setColor(i == cur ? 0xFF111111 : 0xCCFFFFFF);
                Theme.centerText(c, opts[i], x0 + sw / 2, dp(29), op);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                int i = (int) ((e.getX() - dp(16)) / ((getWidth() - dp(32)) / opts.length));
                if (i >= 0 && i < opts.length && i != get.getAsInt()) {
                    Theme.tap(this);
                    set.accept(i);
                    invalidate();
                }
            }
            return true;
        }
    }

    interface Fmt { String f(float v); }

    private final class Slider extends View {
        final String title;
        final float min, max, def;
        final F get;
        final S set;
        final Fmt fmt;
        final boolean color;
        final int[] trackCols;
        final int dot;
        final Paint tp = Theme.text(12, Theme.TEXT, false);
        final Paint vp = Theme.mono(11, Theme.DIM, true);
        final Paint track = Theme.fill(0x26FFFFFF);
        final Paint fill = Theme.fill(Theme.ACCENT);
        final Paint knob = Theme.fill(Theme.TEXT);
        final Paint knobEdge = Theme.stroke(0x66000000, 1f);
        final Paint grad = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint dotP = Theme.fill(0);
        final GestureDetector gd;
        boolean drag;
        float downX, downY;

        Slider(Context c, String title, float min, float max, float def, F get, S set, Fmt fmt, boolean color, int[] trackCols) {
            this(c, title, min, max, def, get, set, fmt, color, trackCols, 0);
        }

        Slider(Context c, String title, float min, float max, float def, F get, S set, Fmt fmt, boolean color, int[] trackCols, int dot) {
            super(c);
            this.title = title;
            this.min = min;
            this.max = max;
            this.def = def;
            this.get = get;
            this.set = set;
            this.fmt = fmt;
            this.color = color;
            this.trackCols = trackCols;
            this.dot = dot;
            gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDoubleTap(MotionEvent e) {
                    set.set(def);
                    Theme.tap(Slider.this);
                    changed(Slider.this.color);
                    return true;
                }
            });
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), (int) dp(56)); }

        float x0() { return dp(22); }
        float x1() { return getWidth() - dp(22); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            if (trackCols != null) grad.setShader(new LinearGradient(x0(), 0, x1(), 0, trackCols, null, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            float v = get.get();
            boolean changedV = Math.abs(v - def) > 0.01f;
            float tx = dp(18);
            if (dot != 0) {
                dotP.setColor(dot);
                c.drawCircle(dp(22), dp(20), dp(4), dotP);
                tx = dp(32);
            }
            tp.setColor(changedV ? Theme.TEXT : 0xCCFFFFFF);
            c.drawText(title, tx, dp(24), tp);
            String s = fmt.f(v);
            vp.setColor(changedV ? Theme.ACCENT : Theme.DIM);
            c.drawText(s, getWidth() - dp(18) - vp.measureText(s), dp(24), vp);
            float y = dp(40);
            float t = (v - min) / (max - min);
            float kx = x0() + (x1() - x0()) * t;
            if (trackCols != null) {
                c.drawRoundRect(x0(), y - dp(2), x1(), y + dp(2), dp(2), dp(2), grad);
            } else {
                c.drawRoundRect(x0(), y - dp(1.5f), x1(), y + dp(1.5f), dp(2), dp(2), track);
                float z = x0() + (x1() - x0()) * ((def - min) / (max - min));
                c.drawRoundRect(Math.min(z, kx), y - dp(1.5f), Math.max(z, kx), y + dp(1.5f), dp(2), dp(2), fill);
                if (min < 0) c.drawRect(z - dp(0.75f), y - dp(5), z + dp(0.75f), y + dp(5), track);
            }
            c.drawCircle(kx, y, dp(drag ? 10 : 8), knob);
            c.drawCircle(kx, y, dp(drag ? 10 : 8), knobEdge);
        }

        private void setFrom(float x) {
            float t = Math.max(0, Math.min(1, (x - x0()) / (x1() - x0())));
            float v = min + (max - min) * t;
            // ímã no padrão
            if (Math.abs(v - def) < (max - min) * 0.012f) v = def;
            set.set(v);
            changed(color);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            gd.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!drag && Math.abs(e.getX() - downX) > dp(5) && Math.abs(e.getX() - downX) > Math.abs(e.getY() - downY)) {
                        drag = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (drag) setFrom(e.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    drag = false;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
    }

    /** Desenho da curva de tons resultante (só leitura). */
    private final class Curve extends View {
        final Paint grid = Theme.stroke(0x1AFFFFFF, 1f);
        final Paint line = Theme.stroke(Theme.ACCENT, 2f);
        final Paint diag = Theme.stroke(0x33FFFFFF, 1f);
        final Path p = new Path();

        Curve(Context c) { super(c); }

        @Override protected void onMeasure(int w, int h) {
            int ww = MeasureSpec.getSize(w);
            setMeasuredDimension(ww, (int) (ww * 0.62f));
        }

        @Override protected void onDraw(Canvas c) {
            float l = dp(18), t = dp(12), r = getWidth() - dp(18), b = getHeight() - dp(8);
            for (int i = 0; i <= 4; i++) {
                float x = l + (r - l) * i / 4f, y = t + (b - t) * i / 4f;
                c.drawLine(x, t, x, b, grid);
                c.drawLine(l, y, r, y, grid);
            }
            c.drawLine(l, b, r, t, diag);
            p.reset();
            for (int i = 0; i <= 64; i++) {
                float x = i / 64f;
                float y = DevelopLut.tone(d, x);
                float px = l + (r - l) * x, py = b - (b - t) * y;
                if (i == 0) p.moveTo(px, py);
                else p.lineTo(px, py);
            }
            c.drawPath(p, line);
        }
    }

    /** Grade de presets com a foto atual já revelada em cada um. */
    private final class PresetGrid extends View {
        final Paint name = Theme.text(9.5f, Theme.TEXT, true);
        final Paint cat = Theme.text(9, Theme.ACCENT, true);
        final Paint sel = Theme.stroke(Theme.ACCENT, 2f);
        final Paint ph = Theme.fill(0xFF1C1C22);
        final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        final android.graphics.Rect src = new android.graphics.Rect();
        final List<Object> rows = new ArrayList<>(); // String = cabeçalho, Presets.Look = cartão
        final List<RectF> hits = new ArrayList<>();
        final List<Presets.Look> hitLook = new ArrayList<>();
        final GestureDetector gd;

        PresetGrid(Context c) {
            super(c);
            cat.setLetterSpacing(0.2f);
            gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }

                @Override public boolean onSingleTapUp(MotionEvent e) {
                    Presets.Look k = at(e.getX(), e.getY());
                    if (k != null && L != null) {
                        Theme.tick(PresetGrid.this);
                        presetId = k.id;
                        L.onPreset(k);
                        invalidate();
                    }
                    return true;
                }

                @Override public void onLongPress(MotionEvent e) {
                    Presets.Look k = at(e.getX(), e.getY());
                    if (k != null && L != null) L.onPresetLong(k);
                }
            });
        }

        Presets.Look at(float x, float y) {
            for (int i = 0; i < hits.size(); i++) if (hits.get(i).contains(x, y)) return hitLook.get(i);
            return null;
        }

        float cardW() { return (getWidth() - dp(16) * 2 - dp(10)) / 2f; }
        float cardH() { return cardW() * 0.62f + dp(22); }

        @Override protected void onMeasure(int w, int hs) {
            int ww = MeasureSpec.getSize(w);
            float cw = (ww - dp(16) * 2 - dp(10)) / 2f, ch = cw * 0.62f + dp(22);
            float h = dp(8);
            String last = null;
            int col = 0;
            List<Presets.Look> all = new ArrayList<>();
            all.add(Presets.NATURAL);
            all.addAll(looks);
            for (Presets.Look k : all) {
                String ct = k.cat.isEmpty() ? "BASE" : k.cat;
                if (!ct.equals(last)) {
                    if (col != 0) h += ch + dp(10);
                    col = 0;
                    h += dp(28);
                    last = ct;
                }
                if (col == 0) { /* nova linha */ }
                col++;
                if (col == 2) { h += ch + dp(10); col = 0; }
            }
            if (col != 0) h += ch + dp(10);
            setMeasuredDimension(ww, (int) (h + dp(8)));
        }

        @Override protected void onDraw(Canvas c) {
            hits.clear();
            hitLook.clear();
            float cw = cardW(), ch = cardH(), th = cw * 0.62f;
            float y = dp(8);
            String last = null;
            int col = 0;
            List<Presets.Look> all = new ArrayList<>();
            all.add(Presets.NATURAL);
            all.addAll(looks);
            for (Presets.Look k : all) {
                String ct = k.cat.isEmpty() ? "BASE" : k.cat;
                if (!ct.equals(last)) {
                    if (col != 0) y += ch + dp(10);
                    col = 0;
                    c.drawText(ct, dp(16), y + dp(18), cat);
                    y += dp(28);
                    last = ct;
                }
                float x = dp(16) + col * (cw + dp(10));
                r.set(x, y, x + cw, y + th);
                hits.add(new RectF(x, y, x + cw, y + ch));
                hitLook.add(k);
                Bitmap b = thumbs.get(k.id);
                if (b != null && !b.isRecycled()) {
                    c.save();
                    Path clip = new Path();
                    clip.addRoundRect(r, dp(8), dp(8), Path.Direction.CW);
                    c.clipPath(clip);
                    float ar = r.width() / r.height(), br = b.getWidth() / (float) b.getHeight();
                    if (br > ar) {
                        int sw = Math.round(b.getHeight() * ar);
                        src.set((b.getWidth() - sw) / 2, 0, (b.getWidth() + sw) / 2, b.getHeight());
                    } else {
                        int sh = Math.round(b.getWidth() / ar);
                        src.set(0, (b.getHeight() - sh) / 2, b.getWidth(), (b.getHeight() + sh) / 2);
                    }
                    c.drawBitmap(b, src, r, img);
                    c.restore();
                } else {
                    c.drawRoundRect(r, dp(8), dp(8), ph);
                }
                boolean on = k.id.equals(presetId);
                if (on) {
                    r.inset(-dp(2), -dp(2));
                    c.drawRoundRect(r, dp(10), dp(10), sel);
                }
                name.setColor(on ? Theme.ACCENT : 0xE6FFFFFF);
                c.drawText(k.name, x + dp(2), y + th + dp(15), name);
                col++;
                if (col == 2) { y += ch + dp(10); col = 0; }
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) { return gd.onTouchEvent(e); }
    }
}
