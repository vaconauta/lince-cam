package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.bruno.lince.ui.Theme.dp;

/**
 * Faixa de looks sobre a imagem: abas de categoria, cartões com a cena ao vivo já com cada look,
 * intensidade e "gravar no arquivo".
 */
public final class LookStrip extends View {
    public interface Listener {
        void onPick(String id);
        void onMix(float mix);
        void onBake(boolean baked);
        void onClose();
    }

    public static final class Item {
        public final String id, name, cat;

        public Item(String id, String name, String cat) {
            this.id = id;
            this.name = name;
            this.cat = cat;
        }
    }

    private Listener L;
    private final List<Item> items = new ArrayList<>();
    private final List<String> cats = new ArrayList<>();
    private final List<Float> catX = new ArrayList<>();
    private final List<Float> itemX = new ArrayList<>();
    public final Map<String, Bitmap> thumbs = new HashMap<>();
    public String selected = "none";
    public float mix = 1f;
    public boolean baked, bakeAllowed = true;
    public String bakeWhy;

    private float scroll, contentW;
    private final OverScroller scroller;
    private VelocityTracker vt;
    private int mode; // 0 nada, 1 cartões, 2 slider, 3 abas, 4 botão
    private float downX, downY, lastX;
    private boolean dragging;

    private final Paint bg = Theme.fill(0);
    private final Paint edge = Theme.stroke(0, 1f);
    private final Paint tab = Theme.text(10, Theme.DIM, true);
    private final Paint name = Theme.text(9.5f, Theme.TEXT, true);
    private final Paint small = Theme.text(9, Theme.DIM, true);
    private final Paint val = Theme.mono(10.5f, Theme.ACCENT, true);
    private final Paint sel = Theme.stroke(Theme.ACCENT, 2f);
    private final Paint fill = Theme.fill(Theme.ACCENT);
    private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final android.graphics.Rect src = new android.graphics.Rect();

    private static final float CARD_W = 92, CARD_H = 52, GAP = 8, CAT_GAP = 22, PAD = 14;

    public LookStrip(Context c) {
        super(c);
        scroller = new OverScroller(c);
        tab.setLetterSpacing(0.12f);
        small.setLetterSpacing(0.12f);
    }

    public void setListener(Listener l) { L = l; }

    public void setItems(List<Item> list) {
        items.clear();
        items.addAll(list);
        layoutItems();
        invalidate();
    }

    private void layoutItems() {
        cats.clear();
        catX.clear();
        itemX.clear();
        float x = dp(PAD);
        String last = null;
        for (Item it : items) {
            if (!it.cat.equals(last)) {
                if (last != null) x += dp(CAT_GAP - GAP);
                cats.add(it.cat);
                catX.add(x);
                last = it.cat;
            }
            itemX.add(x);
            x += dp(CARD_W + GAP);
        }
        contentW = x - dp(GAP) + dp(PAD);
    }

    /** Rola até o look selecionado (ao abrir). */
    public void reveal() {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(selected)) {
                float target = itemX.get(i) - getWidth() / 2f + dp(CARD_W) / 2f;
                scroll = clampScroll(target);
                break;
            }
        }
        invalidate();
    }

    private float maxScroll() { return Math.max(0, contentW - getWidth()); }

    private float clampScroll(float v) { return Math.max(0, Math.min(maxScroll(), v)); }

    private float tabsY() { return dp(20); }
    private float cardsTop() { return dp(38); }
    private float sliderY() { return getHeight() - dp(20); }

    @Override public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scroll = clampScroll(scroller.getCurrX());
            postInvalidateOnAnimation();
        }
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        r.set(0, 0, w, h);
        Theme.glass(c, r, dp(18), bg, edge);

        // abas
        int activeCat = activeCat();
        float tx = dp(PAD);
        for (int i = 0; i < cats.size(); i++) {
            String t = cats.get(i);
            boolean on = i == activeCat;
            tab.setColor(on ? Theme.ACCENT : Theme.DIM);
            c.drawText(t, tx, Theme.baseline(tab, tabsY()), tab);
            float tw = tab.measureText(t);
            if (on) {
                r.set(tx, tabsY() + dp(8), tx + tw, tabsY() + dp(10));
                c.drawRoundRect(r, dp(1), dp(1), fill);
            }
            tx += tw + dp(16);
        }
        // fechar
        Paint x = Theme.stroke(Theme.DIM, 1.6f);
        Icons.close(c, w - dp(20), tabsY(), dp(5), x);

        // cartões
        c.save();
        c.clipRect(dp(6), cardsTop() - dp(4), w - dp(6), cardsTop() + dp(CARD_H + 22));
        for (int i = 0; i < items.size(); i++) {
            float x0 = itemX.get(i) - scroll;
            if (x0 > w || x0 + dp(CARD_W) < 0) continue;
            Item it = items.get(i);
            r.set(x0, cardsTop(), x0 + dp(CARD_W), cardsTop() + dp(CARD_H));
            Bitmap b = thumbs.get(it.id);
            if (b != null && !b.isRecycled()) {
                c.save();
                android.graphics.Path clip = new android.graphics.Path();
                clip.addRoundRect(r, dp(8), dp(8), android.graphics.Path.Direction.CW);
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
                bg.setColor(0xFF1C1C22);
                c.drawRoundRect(r, dp(8), dp(8), bg);
            }
            boolean on = it.id.equals(selected);
            if (on) {
                r.inset(-dp(2.5f), -dp(2.5f));
                c.drawRoundRect(r, dp(10), dp(10), sel);
            }
            name.setColor(on ? Theme.ACCENT : 0xE6FFFFFF);
            String n = it.name;
            float maxW = dp(CARD_W);
            if (name.measureText(n) > maxW) {
                while (n.length() > 3 && name.measureText(n + "…") > maxW) n = n.substring(0, n.length() - 1);
                n += "…";
            }
            c.drawText(n, x0 + dp(CARD_W) / 2f - name.measureText(n) / 2f, cardsTop() + dp(CARD_H + 15), name);
        }
        c.restore();

        // intensidade + gravar
        float sy = sliderY();
        c.drawText("INTENSIDADE", dp(PAD), Theme.baseline(small, sy), small);
        float x0 = dp(PAD) + small.measureText("INTENSIDADE") + dp(12);
        float bw = dp(150);
        float x1 = w - dp(PAD) - bw - dp(52);
        Paint track = Theme.fill(0x33FFFFFF);
        c.drawRoundRect(x0, sy - dp(1.5f), x1, sy + dp(1.5f), dp(2), dp(2), track);
        c.drawRoundRect(x0, sy - dp(1.5f), x0 + (x1 - x0) * mix, sy + dp(1.5f), dp(2), dp(2), fill);
        Paint knob = Theme.fill(Theme.TEXT);
        c.drawCircle(x0 + (x1 - x0) * mix, sy, dp(mode == 2 ? 9 : 7), knob);
        String v = Math.round(mix * 100) + "%";
        c.drawText(v, x1 + dp(10), Theme.baseline(val, sy), val);
        // botão "gravar no arquivo"
        r.set(w - dp(PAD) - bw, sy - dp(12), w - dp(PAD), sy + dp(12));
        boolean on = baked && bakeAllowed;
        bg.setColor(on ? Theme.ACCENT : 0x1FFFFFFF);
        c.drawRoundRect(r, dp(12), dp(12), bg);
        small.setColor(on ? 0xFF111111 : (bakeAllowed ? Theme.TEXT : Theme.FAINT));
        Theme.centerText(c, on ? "● LOOK NO ARQUIVO" : "○ LOOK SÓ NA TELA", r.centerX(), r.centerY(), small);
        small.setColor(Theme.DIM);
    }

    private int activeCat() {
        if (cats.isEmpty()) return -1;
        float mid = scroll + dp(PAD) + dp(CARD_W) * 0.5f;
        int a = 0;
        for (int i = 0; i < catX.size(); i++) if (catX.get(i) <= mid) a = i;
        if (scroll >= maxScroll() - 1) {
            // no fim, a última categoria visível
            for (int i = 0; i < catX.size(); i++) if (catX.get(i) - scroll < getWidth() * 0.6f) a = i;
        }
        return a;
    }

    private int tabAt(float x) {
        float tx = dp(PAD);
        for (int i = 0; i < cats.size(); i++) {
            float tw = tab.measureText(cats.get(i));
            if (x >= tx - dp(8) && x <= tx + tw + dp(8)) return i;
            tx += tw + dp(16);
        }
        return -1;
    }

    private int cardAt(float x) {
        float cx = x + scroll;
        for (int i = 0; i < items.size(); i++) if (cx >= itemX.get(i) && cx <= itemX.get(i) + dp(CARD_W)) return i;
        return -1;
    }

    private void setMixFrom(float x) {
        float x0 = dp(PAD) + small.measureText("INTENSIDADE") + dp(12);
        float x1 = getWidth() - dp(PAD) - dp(150) - dp(52);
        mix = Math.max(0f, Math.min(1f, (x - x0) / (x1 - x0)));
        if (L != null) L.onMix(mix);
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                scroller.forceFinished(true);
                downX = lastX = x;
                downY = y;
                dragging = false;
                if (vt != null) vt.recycle();
                vt = VelocityTracker.obtain();
                vt.addMovement(e);
                if (y < cardsTop() - dp(4)) mode = 3;
                else if (y > sliderY() - dp(16)) mode = x > getWidth() - dp(PAD) - dp(150) ? 4 : 2;
                else mode = 1;
                if (mode == 2) { setMixFrom(x); getParent().requestDisallowInterceptTouchEvent(true); }
                return true;
            case MotionEvent.ACTION_MOVE:
                vt.addMovement(e);
                if (mode == 1) {
                    if (!dragging && Math.abs(x - downX) > dp(6)) dragging = true;
                    if (dragging) {
                        scroll = clampScroll(scroll - (x - lastX));
                        invalidate();
                    }
                } else if (mode == 2) {
                    setMixFrom(x);
                }
                lastX = x;
                return true;
            case MotionEvent.ACTION_UP:
                vt.addMovement(e);
                if (mode == 1) {
                    if (dragging) {
                        vt.computeCurrentVelocity(1000);
                        scroller.fling((int) scroll, 0, (int) -vt.getXVelocity(), 0, 0, (int) maxScroll(), 0, 0);
                        postInvalidateOnAnimation();
                    } else {
                        int i = cardAt(x);
                        if (i >= 0 && L != null) {
                            Theme.tick(this);
                            selected = items.get(i).id;
                            L.onPick(selected);
                            invalidate();
                        }
                    }
                } else if (mode == 3) {
                    if (x > getWidth() - dp(44)) {
                        if (L != null) L.onClose();
                    } else {
                        int t = tabAt(x);
                        if (t >= 0) {
                            Theme.tick(this);
                            scroller.startScroll((int) scroll, 0, (int) (clampScroll(catX.get(t) - dp(PAD)) - scroll), 0, 320);
                            postInvalidateOnAnimation();
                        }
                    }
                } else if (mode == 4) {
                    if (!bakeAllowed) {
                        if (L != null && bakeWhy != null) L.onBake(baked); // a Activity mostra o motivo
                    } else {
                        Theme.tap(this);
                        baked = !baked;
                        if (L != null) L.onBake(baked);
                    }
                    invalidate();
                }
                mode = 0;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                mode = 0;
                invalidate();
                return true;
            default:
                return true;
        }
    }
}
