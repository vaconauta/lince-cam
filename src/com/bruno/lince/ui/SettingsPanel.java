package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static com.bruno.lince.ui.Theme.dp;

/** Painel de ajustes que desliza da direita. Linhas desenhadas à mão, no mesmo visual do resto. */
public final class SettingsPanel extends FrameLayout {
    public interface Notice { void show(String s); }

    private final LinearLayout list;
    private final ScrollView scroll;
    private Runnable onClose;
    private Notice notice;
    public String title = "AJUSTES";
    /** true = folha inferior (retrato): borda e alça no topo, desliza de baixo. */
    public boolean sheet;
    private final Paint edge = Theme.fill(Theme.LINE);
    private final Paint grab = Theme.fill(0x59FFFFFF);
    private final RectF grabR = new RectF();

    public SettingsPanel(Context c) {
        super(c);
        setBackgroundColor(Theme.PANEL);
        setClickable(true);
        setWillNotDraw(false);
        Header header = new Header(c);
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, (int) dp(58)));
        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        scroll.setFadingEdgeLength((int) dp(24));
        scroll.setVerticalFadingEdgeEnabled(true);
        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, 0, (int) dp(28));
        scroll.addView(list, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        lp.topMargin = (int) dp(58);
        addView(scroll, lp);
    }

    public void setOnClose(Runnable r) { onClose = r; }
    public void setNotice(Notice n) { notice = n; }

    @Override protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        if (sheet) {
            c.drawRect(0, 0, getWidth(), dp(2), edge);
            grabR.set(getWidth() / 2f - dp(18), dp(5), getWidth() / 2f + dp(18), dp(9));
            c.drawRoundRect(grabR, dp(2), dp(2), grab);
        } else {
            c.drawRect(0, 0, dp(1), getHeight(), edge);
        }
    }

    public void clear() { list.removeAllViews(); }

    public void refresh() {
        for (int i = 0; i < list.getChildCount(); i++) list.getChildAt(i).invalidate();
    }

    public void section(String t) { list.addView(new SectionRow(getContext(), t)); }

    public void seg(String title, String[] opts, IntSupplier get, IntConsumer set, IntFunction<String> why, Supplier<String> sub) {
        list.addView(new SegRow(getContext(), title, opts, get, set, why, sub));
    }

    public void slider(String title, DoubleSupplier get, DoubleConsumer set, Supplier<String> value) {
        list.addView(new SliderRow(getContext(), title, get, set, value));
    }

    public void button(String label, Runnable r) { list.addView(new ButtonRow(getContext(), label, r)); }

    public void text(String title, Supplier<String> get, java.util.function.Consumer<String> set) {
        list.addView(new TextRow(getContext(), title, get, set));
    }

    private static final class TextRow extends LinearLayout {
        TextRow(Context c, String title, Supplier<String> get, java.util.function.Consumer<String> set) {
            super(c);
            setOrientation(VERTICAL);
            setPadding((int) dp(20), (int) dp(10), (int) dp(20), (int) dp(14));
            TextView t = new TextView(c);
            t.setText(title);
            t.setTextColor(Theme.TEXT);
            t.setTextSize(13.5f);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            EditText e = new EditText(c);
            e.setSingleLine(true);
            e.setText(get.get());
            e.setTextColor(0xFFFFFFFF);
            e.setHintTextColor(0xFF777777);
            e.setHint("rtmp://servidor/app/chave");
            e.setTextSize(13);
            e.setBackground(null);
            e.setOnEditorActionListener((v, a, ev) -> { set.accept(e.getText().toString().trim()); return true; });
            e.setOnFocusChangeListener((v, has) -> { if (!has) set.accept(e.getText().toString().trim()); });
            addView(t, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            addView(e, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
    }

    public void item(String name, Supplier<Boolean> selected, Runnable onTap, Runnable onDelete) {
        list.addView(new ItemRow(getContext(), name, selected, onTap, onDelete));
    }

    public void info(String text) { list.addView(new InfoRow(getContext(), text)); }

    /** Texto que se recalcula a cada refresh (leitura da IA, pontos de foco). */
    public void dynamicInfo(Supplier<String> text) {
        InfoRow r = new InfoRow(getContext(), text.get());
        r.dyn = text;
        list.addView(r);
    }

    private void say(String s) { if (notice != null) notice.show(s); }

    // ── linhas ──

    private final class Header extends View {
        final Paint t = Theme.text(15, Theme.TEXT, true);
        final Paint x = Theme.stroke(Theme.TEXT, 1.8f);
        final Paint lg = new Paint(Paint.ANTI_ALIAS_FLAG);

        Header(Context c) {
            super(c);
            t.setLetterSpacing(0.18f);
        }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight();
            Theme.logo(c, dp(30), h / 2 + dp(3), dp(10), lg);
            c.drawText(title, dp(52), Theme.baseline(t, h / 2), t);
            float cx = getWidth() - dp(30), cy = h / 2, s = dp(7);
            c.drawLine(cx - s, cy - s, cx + s, cy + s, x);
            c.drawLine(cx - s, cy + s, cx + s, cy - s, x);
            c.drawRect(dp(18), h - dp(1), getWidth() - dp(18), h, edge);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP && e.getX() > getWidth() - dp(64) && onClose != null) {
                Theme.tap(this);
                onClose.run();
            }
            return true;
        }
    }

    private static final class SectionRow extends View {
        final String t;
        final Paint p = Theme.text(10.5f, Theme.ACCENT, true);

        SectionRow(Context c, String t) {
            super(c);
            this.t = t;
            p.setLetterSpacing(0.22f);
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), (int) dp(46)); }

        @Override protected void onDraw(Canvas c) { c.drawText(t, dp(20), getHeight() - dp(12), p); }
    }

    private final class SegRow extends View {
        final String title;
        final String[] opts;
        final IntSupplier get;
        final IntConsumer set;
        final IntFunction<String> why;
        final Supplier<String> sub;
        final Paint tp = Theme.text(13.5f, Theme.TEXT, true);
        final Paint sp = Theme.text(11, Theme.DIM, false);
        final Paint op = Theme.text(11.5f, Theme.TEXT, true);
        final Paint track = Theme.fill(0x14FFFFFF);
        final Paint on = Theme.fill(Theme.ACCENT);
        final RectF r = new RectF();
        int pressed = -1;

        SegRow(Context c, String title, String[] opts, IntSupplier get, IntConsumer set, IntFunction<String> why, Supplier<String> sub) {
            super(c);
            this.title = title;
            this.opts = opts;
            this.get = get;
            this.set = set;
            this.why = why;
            this.sub = sub;
            op.setLetterSpacing(0.06f);
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), (int) dp(84)); }

        float segW() { return (getWidth() - dp(40)) / opts.length; }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), pad = dp(20);
            c.drawText(title, pad, dp(26), tp);
            String s = sub != null ? sub.get() : null;
            if (s != null) c.drawText(s, w - pad - sp.measureText(s), dp(26), sp);
            r.set(pad, dp(38), w - pad, dp(74));
            c.drawRoundRect(r, dp(10), dp(10), track);
            int cur = get.getAsInt();
            float sw = segW();
            for (int i = 0; i < opts.length; i++) {
                float x0 = pad + i * sw;
                boolean off = why != null && why.apply(i) != null;
                if (i == cur) {
                    r.set(x0 + dp(3), dp(41), x0 + sw - dp(3), dp(71));
                    c.drawRoundRect(r, dp(8), dp(8), on);
                    op.setColor(0xFF111111);
                } else {
                    op.setColor(off ? 0x40FFFFFF : (pressed == i ? Theme.TEXT : 0xCCFFFFFF));
                }
                float size = dp(11.5f);
                op.setTextSize(size);
                while (op.measureText(opts[i]) > sw - dp(8) && size > dp(8)) {
                    size -= dp(0.5f);
                    op.setTextSize(size);
                }
                Theme.centerText(c, opts[i], x0 + sw / 2, dp(56), op);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int i = (int) ((e.getX() - dp(20)) / segW());
            boolean inRow = e.getY() > dp(34) && i >= 0 && i < opts.length;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pressed = inRow ? i : -1;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (inRow && i == pressed) {
                        String reason = why != null ? why.apply(i) : null;
                        if (reason != null) {
                            say(reason);
                        } else if (i != get.getAsInt()) {
                            Theme.tap(this);
                            set.accept(i);
                        }
                    }
                    pressed = -1;
                    SettingsPanel.this.refresh();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    pressed = -1;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
    }

    private final class SliderRow extends View {
        final String title;
        final DoubleSupplier get;
        final DoubleConsumer set;
        final Supplier<String> value;
        final Paint tp = Theme.text(13.5f, Theme.TEXT, true);
        final Paint vp = Theme.text(12, Theme.ACCENT, true);
        final Paint track = Theme.fill(0x26FFFFFF);
        final Paint fill = Theme.fill(Theme.ACCENT);
        final Paint knob = Theme.fill(Theme.TEXT);
        boolean drag;
        float downX, downY;

        SliderRow(Context c, String title, DoubleSupplier get, DoubleConsumer set, Supplier<String> value) {
            super(c);
            this.title = title;
            this.get = get;
            this.set = set;
            this.value = value;
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), (int) dp(74)); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), pad = dp(20);
            c.drawText(title, pad, dp(26), tp);
            String v = value.get();
            c.drawText(v, w - pad - vp.measureText(v), dp(26), vp);
            float y = dp(52), x0 = pad + dp(8), x1 = w - pad - dp(8);
            float t = (float) Math.max(0, Math.min(1, get.getAsDouble()));
            c.drawRoundRect(x0, y - dp(2), x1, y + dp(2), dp(2), dp(2), track);
            c.drawRoundRect(x0, y - dp(2), x0 + (x1 - x0) * t, y + dp(2), dp(2), dp(2), fill);
            c.drawCircle(x0 + (x1 - x0) * t, y, dp(drag ? 11 : 9), knob);
        }

        private void setFrom(float x) {
            float x0 = dp(28), x1 = getWidth() - dp(28);
            set.accept(Math.max(0, Math.min(1, (x - x0) / (x1 - x0))));
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!drag && Math.abs(e.getX() - downX) > dp(6) && Math.abs(e.getX() - downX) > Math.abs(e.getY() - downY)) {
                        drag = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (drag) setFrom(e.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!drag) setFrom(e.getX());
                    drag = false;
                    invalidate();
                    return true;
                default:
                    drag = false;
                    invalidate();
                    return true;
            }
        }
    }

    private static final class ButtonRow extends View {
        final String label;
        final Runnable r;
        final Paint box = Theme.stroke(Theme.ACCENT, 1.3f);
        final Paint p = Theme.text(12, Theme.ACCENT, true);
        final RectF rr = new RectF();
        boolean down;

        ButtonRow(Context c, String label, Runnable r) {
            super(c);
            this.label = label;
            this.r = r;
            p.setLetterSpacing(0.14f);
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), (int) dp(64)); }

        @Override protected void onDraw(Canvas c) {
            rr.set(dp(20), dp(10), getWidth() - dp(20), getHeight() - dp(10));
            if (down) c.drawRoundRect(rr, dp(10), dp(10), Theme.fill(Theme.ACCENT_SOFT));
            c.drawRoundRect(rr, dp(10), dp(10), box);
            Theme.centerText(c, label, rr.centerX(), rr.centerY(), p);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { down = true; invalidate(); }
            else if (a == MotionEvent.ACTION_UP) { down = false; invalidate(); Theme.tap(this); r.run(); }
            else if (a == MotionEvent.ACTION_CANCEL) { down = false; invalidate(); }
            return true;
        }
    }

    private static final class ItemRow extends View {
        final String name;
        final Supplier<Boolean> selected;
        final Runnable onTap, onDelete;
        final Paint p = Theme.text(13, Theme.TEXT, true);
        final Paint del = Theme.text(10, 0xFFFF6B5E, true);
        final Paint dot = Theme.fill(Theme.ACCENT);

        ItemRow(Context c, String name, Supplier<Boolean> selected, Runnable onTap, Runnable onDelete) {
            super(c);
            this.name = name;
            this.selected = selected;
            this.onTap = onTap;
            this.onDelete = onDelete;
            del.setLetterSpacing(0.14f);
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), (int) dp(48)); }

        @Override protected void onDraw(Canvas c) {
            float cy = getHeight() / 2f;
            boolean sel = selected.get();
            if (sel) c.drawCircle(dp(26), cy, dp(4), dot);
            p.setColor(sel ? Theme.ACCENT : Theme.TEXT);
            c.drawText(name, dp(40), Theme.baseline(p, cy), p);
            if (onDelete != null) {
                String d = "APAGAR";
                c.drawText(d, getWidth() - dp(20) - del.measureText(d), Theme.baseline(del, cy), del);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                Theme.tap(this);
                if (onDelete != null && e.getX() > getWidth() - dp(90)) onDelete.run();
                else onTap.run();
            }
            return true;
        }
    }

    private static final class InfoRow extends View {
        String text;
        Supplier<String> dyn;
        java.util.List<String> lines = new java.util.ArrayList<>();
        int wrapW = -1;
        final Paint p = Theme.text(11.5f, Theme.DIM, false);

        InfoRow(Context c, String text) {
            super(c);
            this.text = text;
        }

        /** Quebra por palavra na largura do painel (os textos longos não vazam mais). */
        private void wrap(int width) {
            lines.clear();
            float max = width - dp(40);
            for (String para : text.split("\n")) {
                StringBuilder cur = new StringBuilder();
                for (String w : para.split(" ")) {
                    String t = cur.length() == 0 ? w : cur + " " + w;
                    if (p.measureText(t) > max && cur.length() > 0) { lines.add(cur.toString()); cur = new StringBuilder(w); }
                    else { cur.setLength(0); cur.append(t); }
                }
                lines.add(cur.toString());
            }
            wrapW = width;
        }

        @Override protected void onMeasure(int w, int h) {
            int W = MeasureSpec.getSize(w);
            if (dyn != null) text = dyn.get();
            wrap(W);
            setMeasuredDimension(W, (int) (dp(10) + lines.size() * dp(17) + dp(8)));
        }

        @Override protected void onDraw(Canvas c) {
            if (dyn != null) {
                String t = dyn.get();
                if (!t.equals(text)) {
                    int before = lines.size();
                    text = t;
                    wrap(getWidth());
                    if (lines.size() != before) { requestLayout(); return; }
                }
            }
            for (int i = 0; i < lines.size(); i++) c.drawText(lines.get(i), dp(20), dp(22) + i * dp(17), p);
        }
    }
}
