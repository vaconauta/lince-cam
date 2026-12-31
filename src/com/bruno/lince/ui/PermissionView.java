package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

import static com.bruno.lince.ui.Theme.dp;

/** Boas-vindas: logo, proposta e o botão que pede câmera e microfone. */
public final class PermissionView extends View {
    private Runnable onAllow;
    public boolean denied;
    private boolean down;
    private final Paint bg = new Paint();
    private final Paint logo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint title = Theme.text(30, Theme.TEXT, true);
    private final Paint sub = Theme.text(14, Theme.DIM, false);
    private final Paint btn = Theme.fill(Theme.ACCENT);
    private final Paint btnT = Theme.text(13, 0xFF111111, true);
    private final Paint note = Theme.text(11, Theme.FAINT, false);
    private final Paint feat = Theme.text(11, Theme.TEXT, true);
    private final Paint featBox = Theme.stroke(Theme.LINE, 1f);
    private final RectF r = new RectF();

    public PermissionView(Context c) {
        super(c);
        title.setLetterSpacing(0.3f);
        btnT.setLetterSpacing(0.14f);
        feat.setLetterSpacing(0.12f);
    }

    public void setOnAllow(Runnable r) { onAllow = r; }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        bg.setShader(new RadialGradient(w * 0.5f, h * 0.38f, Math.max(w, h) * 0.6f, 0xFF1B1408, 0xFF000000, Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), cx = w / 2;
        c.drawRect(0, 0, w, h, bg);
        Theme.logo(c, cx, h * 0.26f, dp(30), logo);
        Theme.centerText(c, "LINCE CAM", cx, h * 0.45f, title);
        Theme.centerText(c, "A câmera de cinema do seu Galaxy", cx, h * 0.53f, sub);

        String[] fs = {"LOG · HLG 10-BIT", "4K 60", "MANUAL REAL", "LUT .CUBE", "WAVEFORM", "RAW"};
        float total = 0;
        float[] ws = new float[fs.length];
        for (int i = 0; i < fs.length; i++) { ws[i] = feat.measureText(fs[i]) + dp(22); total += ws[i] + dp(8); }
        float x = cx - (total - dp(8)) / 2, y = h * 0.62f;
        for (int i = 0; i < fs.length; i++) {
            r.set(x, y - dp(13), x + ws[i], y + dp(13));
            c.drawRoundRect(r, dp(13), dp(13), featBox);
            Theme.centerText(c, fs[i], r.centerX(), y, feat);
            x += ws[i] + dp(8);
        }

        String label = denied ? "ABRIR CONFIGURAÇÕES" : "PERMITIR CÂMERA E MICROFONE";
        float bw = btnT.measureText(label) + dp(56), by = h * 0.77f;
        r.set(cx - bw / 2, by - dp(24), cx + bw / 2, by + dp(24));
        btn.setColor(down ? 0xFFE09810 : Theme.ACCENT);
        c.drawRoundRect(r, dp(24), dp(24), btn);
        Theme.centerText(c, label, cx, by, btnT);
        String n = denied ? "A permissão foi negada · ative Câmera e Microfone nas configurações do app"
                : "Nada sai do seu celular. Sem cadastro, sem servidor.";
        Theme.centerText(c, n, cx, h * 0.88f, note);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            down = Math.abs(e.getY() - getHeight() * 0.77f) < dp(30);
            invalidate();
        } else if (a == MotionEvent.ACTION_UP) {
            if (down && onAllow != null) { Theme.tap(this); onAllow.run(); }
            down = false;
            invalidate();
        }
        return true;
    }
}
