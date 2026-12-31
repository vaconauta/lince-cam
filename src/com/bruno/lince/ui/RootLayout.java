package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;

import static com.bruno.lince.ui.Theme.dp;

/**
 * Layout de câmera: trilho de lentes à esquerda, imagem no centro (16:9 no vídeo, 4:3 na foto),
 * trilho de captura à direita. Barra superior, rodapé, régua e scope ficam sobre a imagem.
 */
public final class RootLayout extends ViewGroup {
    public View preview, overlay, scope, top, strip, dial, lens, shutter, panel, aiPanel, perm, looks, recipes, prompter, dual;
    /** Janela DUAL (PiP): frações da tela (x, y do canto sup. esquerdo, largura) e visibilidade. */
    public float dualFx = 0.62f, dualFy = 0.70f, dualFw = 0.36f;
    public boolean dualVisible;
    /** Prompter: 0 = faixa no topo da imagem; 1 = encostado no lado da lente frontal. */
    public int prompterSide;
    /** Altura da faixa do prompter (fração da altura da tela), ajustável por arrastar/slider. */
    public float prompterHFrac = 0.32f;
    public boolean lensLeft;
    /** Avisado quando a área da imagem muda (o GL desenha a prévia nela). */
    public Runnable onBox;
    public float aspect = 16f / 9f;
    public final RectF box = new RectF();
    private final RectF tmp = new RectF();

    public RootLayout(Context c) {
        super(c);
        setBackgroundColor(Theme.BG);
    }

    public void setAspect(float a) {
        if (Math.abs(a - aspect) < 0.001f) return;
        aspect = a;
        requestLayout();
    }

    /** Retrato (aparelho em pé, como no Rabbit): prévia em largura total no topo, deck embaixo. */
    public boolean portraitMode(int W, int H) { return H > W * 1.15f; }

    private void compute(int W, int H) {
        if (portraitMode(W, H)) {
            // Prévia retrato alta (como na nativa): altura = largura × aspecto do sensor;
            // o GL faz o cover-crop no monitor com o aspecto efetivo pós-rotação (sem distorcer).
            float bw = W, bh = bw * aspect;
            float maxBh = H - dp(292);
            if (bh > maxBh) bh = maxBh;
            if (bh < dp(180)) bh = dp(180);
            box.set(0, dp(2), bw, dp(2) + bh);
            return;
        }
        float lw = dp(78), rw = dp(112);
        float avail = W - lw - rw;
        float bw = Math.min(H * aspect, avail), bh = bw / aspect;
        float bx = lw + (avail - bw) / 2f, by = (H - bh) / 2f;
        if (bh > H - dp(8)) { bh = H - dp(8); bw = bh * aspect; bx = lw + (avail - bw) / 2f; by = dp(4); }
        box.set(bx, by, bx + bw, by + bh);
    }

    private RectF rectFor(View v, int W, int H) {
        RectF b = box;
        if (portraitMode(W, H)) {
            if (v == preview || v == recipes) tmp.set(0, 0, W, H);
            else if (v == overlay) tmp.set(b);
            else if (v == prompter) {
                float ph = Math.max(dp(130), Math.min(H * 0.65f, H * prompterHFrac));
                tmp.set(dp(8), dp(6), W - dp(8), dp(6) + ph);
            }
            else if (v == top) tmp.set(0, b.top, W, b.top + dp(62));
            else if (v == looks) tmp.set(dp(8), b.bottom - dp(64) - dp(150), W - dp(8), b.bottom - dp(64));
            else if (v == strip) tmp.set(0, b.bottom - dp(70), W, b.bottom);
            else if (v == dial) tmp.set(dp(14), b.bottom - dp(70) - dp(76), W - dp(14), b.bottom - dp(70) - dp(6));
            else if (v == scope) tmp.set(dp(10), b.top + dp(68), dp(10) + dp(132), b.top + dp(68) + dp(70));
            else if (v == lens) tmp.set(0, b.bottom + dp(8), W, b.bottom + dp(62));
            else if (v == shutter) tmp.set(0, b.bottom + dp(70), W, b.bottom + dp(70) + dp(190));
            else if (v == panel || v == aiPanel) { ((SettingsPanel) v).sheet = true; tmp.set(0, H * 0.38f, W, H); }
            else if (v == dual) {
                if (!dualVisible) tmp.set(0, 0, 0, 0);
                else { float dw = W * dualFw; float dh = H > W ? dw * 16f / 9f : dw * 9f / 16f; dh = Math.min(dh, H * 0.42f); float x = Math.min(W * dualFx, W - dw), y = Math.min(H * dualFy, H - dh); tmp.set(x, y, x + dw, y + dh); }
            }
            else tmp.set(0, 0, W, H);
            return tmp;
        }
        if (v == preview || v == recipes) tmp.set(0, 0, W, H);
        else if (v == overlay) tmp.set(b);
        else if (v == prompter) {
            // no topo, o mais perto possível da câmera frontal (borda de cima da tela)
            float ph = Math.max(dp(150), Math.min(H * 0.65f, H * prompterHFrac));
            if (prompterSide == 1) {
                float pw = Math.max(dp(300), b.width() * 0.60f);
                if (lensLeft) tmp.set(b.left + dp(6), dp(6), b.left + dp(6) + pw, dp(6) + ph);
                else tmp.set(b.right - dp(6) - pw, dp(6), b.right - dp(6), dp(6) + ph);
            } else tmp.set(b.left + dp(10), dp(6), b.right - dp(10), dp(6) + ph);
        }
        else if (v == top) tmp.set(b.left, b.top, b.right, b.top + dp(54));
        else if (v == looks) tmp.set(b.left + dp(10), b.bottom - dp(64) - dp(150), b.right - dp(10), b.bottom - dp(64));
        else if (v == strip) tmp.set(b.left, b.bottom - dp(70), b.right, b.bottom);
        else if (v == dial) tmp.set(b.left + dp(14), b.bottom - dp(70) - dp(76), b.right - dp(14), b.bottom - dp(70) - dp(6));
        else if (v == scope) tmp.set(b.left + dp(12), b.top + dp(58), b.left + dp(12) + dp(168), b.top + dp(58) + dp(92));
        else if (v == lens) tmp.set(0, 0, Math.max(dp(78), b.left), H);
        else if (v == shutter) tmp.set(Math.min(W - dp(112), b.right), 0, W, H);
        else if (v == panel || v == aiPanel) { ((SettingsPanel) v).sheet = false; float pw = Math.max(dp(400), W * 0.44f); tmp.set(W - pw, 0, W, H); }
        else if (v == dual) {
            if (!dualVisible) tmp.set(0, 0, 0, 0);
            else { float dw = W * dualFw, dh = dw * 9f / 16f; float x = Math.min(W * dualFx, W - dw), y = Math.min(H * dualFy, H - dh); tmp.set(x, y, x + dw, y + dh); }
        }
        else tmp.set(0, 0, W, H);
        return tmp;
    }

    @Override protected void onMeasure(int ws, int hs) {
        int W = MeasureSpec.getSize(ws), H = MeasureSpec.getSize(hs);
        setMeasuredDimension(W, H);
        compute(W, H);
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            RectF r = rectFor(v, W, H);
            v.measure(MeasureSpec.makeMeasureSpec(Math.round(r.width()), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(Math.round(r.height()), MeasureSpec.EXACTLY));
        }
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int W = r - l, H = b - t;
        compute(W, H);
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            RectF rr = rectFor(v, W, H);
            v.layout(Math.round(rr.left), Math.round(rr.top), Math.round(rr.right), Math.round(rr.bottom));
        }
        if (onBox != null) onBox.run();
    }
}
