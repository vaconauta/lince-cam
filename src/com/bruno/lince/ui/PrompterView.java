package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * Prompter (teleprompter) no topo da tela, perto da lente frontal: o texto sobe sozinho na velocidade
 * de leitura (palavras por minuto) e a linha que está sendo lida fica na faixa de cima, colada à câmera.
 * Toque: lê/pausa (com contagem 3·2·1 quando começa do início) · arrastar: rola à mão · toque duplo: volta ao início.
 * A barra de baixo tem velocidade, tamanho da letra, editar e fechar. Não vai para o vídeo: é só tela.
 */
public final class PrompterView extends View {
    public interface Listener {
        void onEdit();
        void onClose();
        /** Velocidade ou tamanho mudaram pela barra (para salvar). */
        void onChanged(int wpm, float sizeSp);
        /** Arrastar a alça inferior mudou a altura da faixa (fração da tela). */
        default void onHeight(float frac) { }
    }

    public Listener L;
    public boolean recording;
    public long recMs;

    private String text = "";
    private int wpm = 140;
    private float sizeSp = 26f;
    private boolean mirror;
    /** Opacidade do fundo glass (0..100). */
    public int opacity = 62;
    private boolean resizing;
    private float resizeStartY, resizeStartH;

    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private StaticLayout layout;
    private int layoutW = -1, words = 1;
    private float scroll;            // px já rolados
    private boolean running, ended;
    private long countdownEnd, lastFrame;
    private boolean dragging, wasRunning;

    private final Paint bg = Theme.fill(0xFF070709), edge = Theme.stroke(0x33FFFFFF, 1f);
    private final Paint mark = Theme.fill(Theme.ACCENT), markSoft = Theme.fill(0x22FFB020);
    private final Paint chip = Theme.fill(0xFF1C1C21), chipTxt = Theme.text(10.5f, Theme.TEXT, true), chipDim = Theme.text(9.5f, Theme.DIM, true);
    private final Paint big = Theme.text(64, Theme.ACCENT, true), hint = Theme.text(11, Theme.DIM, true), rec = Theme.fill(Theme.REC);
    private final Paint recTxt = Theme.mono(10.5f, Theme.TEXT, true), fade = new Paint();
    private final Paint prog = Theme.fill(0x55FFFFFF), progOn = Theme.fill(Theme.ACCENT);
    private final RectF box = new RectF(), r = new RectF();
    private final RectF[] chips = new RectF[7];
    private static final int C_RESTART = 0, C_SLOWER = 1, C_FASTER = 2, C_SMALLER = 3, C_BIGGER = 4, C_EDIT = 5, C_CLOSE = 6;
    private final GestureDetector gd;

    public PrompterView(Context c) {
        super(c);
        for (int i = 0; i < chips.length; i++) chips[i] = new RectF();
        tp.setTypeface(Theme.condBold);
        tp.setColor(0xFFF4F4F6);
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (e.getY() > barTop()) return true;
                toggle();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (e.getY() > barTop()) return true;
                restart();
                return true;
            }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (a == null || a.getY() > barTop()) return false;
                if (!dragging) { dragging = true; wasRunning = running; running = false; countdownEnd = 0; }
                scroll = clampScroll(scroll + (mirror ? dy : dy));
                ended = false;
                invalidate();
                return true;
            }
        });
    }

    // ── estado vindo dos ajustes ──

    public void setText(String t) {
        String n = t == null ? "" : t.trim();
        if (n.equals(text)) return;
        text = n;
        layoutW = -1;
        scroll = 0;
        ended = false;
        invalidate();
    }

    public void setStyle(int wpm, float sizeSp, boolean mirror) {
        this.wpm = Math.max(60, Math.min(260, wpm));
        if (Math.abs(sizeSp - this.sizeSp) > 0.01f) { this.sizeSp = sizeSp; layoutW = -1; }
        this.mirror = mirror;
        invalidate();
    }

    /** Começa a ler (com contagem se estiver no início). */
    public void start() {
        if (ended) restart();
        if (running || countdownEnd > 0) return;
        if (scroll < 1f) countdownEnd = SystemClock.uptimeMillis() + 3000;
        else running = true;
        lastFrame = 0;
        invalidate();
    }

    public void pause() {
        running = false;
        countdownEnd = 0;
        invalidate();
    }

    public void restart() {
        scroll = 0;
        ended = false;
        running = false;
        countdownEnd = 0;
        invalidate();
    }

    public boolean isRunning() { return running || countdownEnd > 0; }

    private void toggle() {
        if (isRunning()) pause(); else start();
    }

    // ── geometria ──

    private float barH() { return Theme.dp(34); }
    private float barTop() { return getHeight() - barH(); }
    /** Linha de leitura: perto do topo (perto da lente), não no meio. */
    private float readY() { return Theme.dp(10) + (barTop() - Theme.dp(10)) * 0.26f; }

    private void ensureLayout() {
        int w = (int) (getWidth() - Theme.dp(44));
        if (w <= 0) return;
        if (layout != null && w == layoutW) return;
        tp.setTextSize(Theme.dp(sizeSp));
        String body = text.isEmpty() ? "Toque em ✎ para escrever o roteiro." : text;
        layout = StaticLayout.Builder.obtain(body, 0, body.length(), tp, w)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(Theme.dp(sizeSp) * 0.28f, 1f)
                .setIncludePad(false)
                .build();
        layoutW = w;
        words = Math.max(1, body.trim().split("\\s+").length);
        scroll = clampScroll(scroll);
    }

    private float clampScroll(float s) {
        if (layout == null) return Math.max(0, s);
        return Math.max(0, Math.min(layout.getHeight() - Theme.dp(sizeSp) * 0.9f, s));
    }

    /** px por segundo a partir das palavras por minuto (média de altura por palavra no texto atual). */
    private float speedPx() {
        if (layout == null) return 0;
        return (wpm / 60f) * (layout.getHeight() / (float) words);
    }

    // ── desenho ──

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), d = Theme.dp(1);
        ensureLayout();
        long now = SystemClock.uptimeMillis();
        if (running && layout != null) {
            if (lastFrame > 0) scroll += speedPx() * Math.min(100, now - lastFrame) / 1000f;
            float max = layout.getHeight() - Theme.dp(sizeSp) * 0.9f;
            if (scroll >= max) { scroll = max; running = false; ended = true; }
            lastFrame = now;
            postInvalidateOnAnimation();
        } else lastFrame = 0;
        if (countdownEnd > 0) {
            if (now >= countdownEnd) { countdownEnd = 0; running = true; lastFrame = now; }
            postInvalidateOnAnimation();
        }

        box.set(0, 0, w, h);
        float op = Math.max(0, Math.min(100, opacity)) / 100f;
        bg.setColor(android.graphics.Color.argb(Math.round(255 * op), 7, 7, 9));
        c.drawRoundRect(box, 16 * d, 16 * d, bg);
        c.drawRoundRect(box, 16 * d, 16 * d, edge);
        // brilho de vidro no topo (glassmorphism)
        c.save();
        c.clipPath(new android.graphics.Path() {{ addRoundRect(box, 16 * d, 16 * d, android.graphics.Path.Direction.CW); }});
        fade.setShader(new LinearGradient(0, 0, 0, Theme.dp(26),
                android.graphics.Color.argb(Math.round(40 * op), 255, 255, 255),
                android.graphics.Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, Theme.dp(26), fade);
        c.restore();

        // texto (com espelho opcional, para vidro de teleprompter)
        float ry = readY(), area = barTop();
        c.save();
        c.clipRect(0, 0, w, area);
        if (mirror) c.scale(-1, 1, w / 2, 0);
        if (layout != null) {
            c.save();
            c.translate(Theme.dp(22), ry - Theme.dp(sizeSp) * 0.95f - scroll);
            layout.draw(c);
            c.restore();
        }
        c.restore();
        // esmaece em cima e embaixo: o olho fica na faixa da leitura
        fade.setShader(new LinearGradient(0, 0, 0, ry - Theme.dp(sizeSp),
                android.graphics.Color.argb(Math.round(244 * op), 7, 7, 9),
                android.graphics.Color.argb(0, 7, 7, 9), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, Math.max(0, ry - Theme.dp(sizeSp)), fade);
        fade.setShader(new LinearGradient(0, area - Theme.dp(30), 0, area,
                android.graphics.Color.argb(0, 5, 5, 7),
                android.graphics.Color.argb(Math.round(240 * op), 5, 5, 7), Shader.TileMode.CLAMP));
        c.drawRect(0, area - Theme.dp(30), w, area, fade);
        // alça de altura (arrastar muda a altura da faixa)
        r.set(w / 2 - Theme.dp(20), barTop() - Theme.dp(11), w / 2 + Theme.dp(20), barTop() - Theme.dp(6));
        c.drawRoundRect(r, Theme.dp(3), Theme.dp(3), prog);
        // marcador da linha de leitura
        float my = ry - Theme.dp(sizeSp) * 0.35f;
        c.drawRect(Theme.dp(8), my - Theme.dp(sizeSp) * 0.75f, w - Theme.dp(8), my + Theme.dp(sizeSp) * 0.45f, markSoft);
        c.drawRect(Theme.dp(6), my - Theme.dp(9), Theme.dp(10), my + Theme.dp(5), mark);
        c.drawRect(w - Theme.dp(10), my - Theme.dp(9), w - Theme.dp(6), my + Theme.dp(5), mark);

        // contagem 3·2·1
        if (countdownEnd > 0) {
            int n = (int) Math.ceil((countdownEnd - now) / 1000.0);
            Theme.centerText(c, String.valueOf(Math.max(1, n)), w / 2, area / 2, big);
        } else if (!running && !ended && scroll < 1f && !dragging) {
            pillText(c, "toque para ler · arraste para rolar · toque duplo volta ao início", w / 2, area - Theme.dp(14));
        } else if (ended) {
            pillText(c, "FIM · toque duplo volta ao início", w / 2, area - Theme.dp(14));
        }

        // REC e progresso no canto (a barra de status da câmera fica embaixo do prompter)
        if (recording) {
            c.drawCircle(w - Theme.dp(78), Theme.dp(15), Theme.dp(4), rec);
            c.drawText(String.format(Locale.ROOT, "REC %02d:%02d", recMs / 60000, (recMs / 1000) % 60), w - Theme.dp(70), Theme.dp(19), recTxt);
        }
        if (layout != null) {
            float pr = layout.getHeight() <= 0 ? 0 : Math.min(1f, scroll / Math.max(1f, layout.getHeight() - Theme.dp(sizeSp) * 0.9f));
            c.drawRect(Theme.dp(16), area - d * 2, w - Theme.dp(16), area, prog);
            c.drawRect(Theme.dp(16), area - d * 2, Theme.dp(16) + (w - Theme.dp(32)) * pr, area, progOn);
        }

        drawBar(c, w, h);
    }

    private final Paint pillBg = Theme.fill(0xF0222228);

    private void pillText(Canvas c, String t, float cx, float cy) {
        float tw = hint.measureText(t) / 2 + Theme.dp(12), th = Theme.dp(11);
        r.set(cx - tw, cy - th, cx + tw, cy + th);
        c.drawRoundRect(r, th, th, pillBg);
        Theme.centerText(c, t, cx, cy, hint);
    }

    private void drawBar(Canvas c, float w, float h) {
        float d = Theme.dp(1), y0 = barTop() + 4 * d, y1 = h - 6 * d, cy = (y0 + y1) / 2;
        String[] lbl = {"↺", "−", "+", "A−", "A+", "✎ TEXTO", "✕"};
        float[] ww = {34, 30, 30, 36, 36, 74, 34};
        float total = 0;
        for (float v : ww) total += v * d;
        float gap = 6 * d, spdW = 64 * d;
        total += gap * (lbl.length + 1) + spdW;
        float x = (w - total) / 2;
        for (int i = 0; i < lbl.length; i++) {
            if (i == C_FASTER) { // velocidade entre − e +
                Theme.centerText(c, wpm + " ppm", x + spdW / 2, cy, chipDim);
                x += spdW + gap;
            }
            chips[i].set(x, y0, x + ww[i] * d, y1);
            c.drawRoundRect(chips[i], 12 * d, 12 * d, chip);
            Theme.centerText(c, lbl[i], chips[i].centerX(), cy, chipTxt);
            x += ww[i] * d + gap;
        }
    }

    // ── toque ──

    @Override public boolean onTouchEvent(MotionEvent e) {
        int act0 = e.getActionMasked();
        float gripTop = barTop() - Theme.dp(20);
        if (act0 == MotionEvent.ACTION_DOWN && e.getY() >= gripTop && e.getY() <= barTop() + Theme.dp(4)) {
            resizing = true;
            resizeStartY = e.getY();
            resizeStartH = getHeight();
            return true;
        }
        if (resizing) {
            if (act0 == MotionEvent.ACTION_MOVE) {
                View par = (View) getParent();
                float ph = par != null && par.getHeight() > 0 ? par.getHeight() : getHeight() * 3f;
                float nh = Math.max(Theme.dp(130), Math.min(ph * 0.65f, resizeStartH + (e.getY() - resizeStartY)));
                if (L != null) L.onHeight(nh / ph);
                return true;
            }
            if (act0 == MotionEvent.ACTION_UP || act0 == MotionEvent.ACTION_CANCEL) {
                resizing = false;
                invalidate();
            }
            return true;
        }
        if (act0 == MotionEvent.ACTION_UP && e.getY() > barTop()) {
            for (int i = 0; i < chips.length; i++) {
                RectF k = chips[i];
                if (e.getX() >= k.left - Theme.dp(3) && e.getX() <= k.right + Theme.dp(3)) { Theme.tap(this); onChip(i); break; }
            }
            return true;
        }
        gd.onTouchEvent(e);
        int a = e.getActionMasked();
        if ((a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) && dragging) {
            dragging = false;
            if (wasRunning) { running = true; lastFrame = 0; }
            invalidate();
        }
        return true;
    }

    private void onChip(int i) {
        switch (i) {
            case C_RESTART: restart(); break;
            case C_SLOWER: wpm = Math.max(60, wpm - 10); break;
            case C_FASTER: wpm = Math.min(260, wpm + 10); break;
            case C_SMALLER: sizeSp = Math.max(16, sizeSp - 2); layoutW = -1; break;
            case C_BIGGER: sizeSp = Math.min(48, sizeSp + 2); layoutW = -1; break;
            case C_EDIT: if (L != null) L.onEdit(); return;
            default: if (L != null) L.onClose(); return;
        }
        if (L != null && i != C_RESTART) L.onChanged(wpm, sizeSp);
        invalidate();
    }
}
