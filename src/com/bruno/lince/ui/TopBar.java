package com.bruno.lince.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import static com.bruno.lince.ui.Theme.dp;

/** Faixa superior: REC + timecode, formato, microfone com medidor, tempo livre, temperatura e bateria. */
public final class TopBar extends View {
    public boolean recording, video = true, hasAudio = true;
    public long recMs;
    public int fps = 30, battery = -1, thermal;
    public boolean charging;
    public String format = "", mic = "MIC", storage = "—";
    public float pl, pr;

    private final Paint shade = new Paint();
    private final Paint tc = Theme.mono(17, Theme.TEXT, true);
    private final Paint label = Theme.text(10.5f, Theme.TEXT, true);
    private final Paint small = Theme.text(9.5f, Theme.DIM, true);
    private final Paint fmt = Theme.mono(10.5f, 0xCCFFFFFF, false);
    public String look = "";
    private final Paint lookP = Theme.text(9.5f, Theme.ACCENT, true);
    private final Paint fill = Theme.fill(Theme.REC);
    private final Paint line = Theme.stroke(Theme.FAINT, 1.2f);
    private final RectF r = new RectF();

    public TopBar(Context c) {
        super(c);
        label.setLetterSpacing(0.12f);
        small.setLetterSpacing(0.1f);
        fmt.setLetterSpacing(0.06f);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        shade.setShader(new LinearGradient(0, 0, 0, h, 0xA6000000, 0x00000000, Shader.TileMode.CLAMP));
        lookP.setLetterSpacing(0.1f);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), pad = dp(14), cy = dp(22);
        c.drawRect(0, 0, w, h, shade);
        if (w < dp(500)) { drawCompact(c, w, pad); return; }

        // ── pílula REC / STBY ──
        String code = Theme.timecode(recMs, fps);
        String tag = video ? (recording ? "REC" : "STBY") : "FOTO";
        float tagW = label.measureText(tag), codeW = tc.measureText(code);
        float pw = dp(12) + dp(8) + dp(6) + tagW + dp(10) + (video ? codeW + dp(12) : dp(4));
        r.set(pad, cy - dp(13), pad + pw, cy + dp(13));
        if (recording) {
            boolean on = (System.currentTimeMillis() / 500) % 2 == 0;
            fill.setColor(Theme.REC);
            c.drawRoundRect(r, dp(13), dp(13), fill);
            fill.setColor(on ? 0xFFFFFFFF : 0x80FFFFFF);
            c.drawCircle(r.left + dp(16), cy, dp(4.5f), fill);
            label.setColor(Theme.TEXT);
            tc.setColor(Theme.TEXT);
        } else {
            fill.setColor(0x66000000);
            c.drawRoundRect(r, dp(13), dp(13), fill);
            line.setColor(Theme.FAINT);
            c.drawRoundRect(r, dp(13), dp(13), line);
            fill.setColor(video ? 0xFFFF6B5E : Theme.ACCENT);
            c.drawCircle(r.left + dp(16), cy, dp(4.5f), fill);
            label.setColor(Theme.DIM);
            tc.setColor(0xE6FFFFFF);
        }
        float x = r.left + dp(26);
        c.drawText(tag, x, Theme.baseline(label, cy), label);
        if (video) c.drawText(code, x + tagW + dp(10), Theme.baseline(tc, cy), tc);

        // ── formato logo abaixo da pílula ──
        float fy = cy + dp(25);
        c.drawText(format, pad + dp(4), Theme.baseline(fmt, fy), fmt);
        if (look != null && !look.isEmpty()) {
            float lx = pad + dp(4) + fmt.measureText(format) + dp(12);
            c.drawText("◆ " + look, lx, Theme.baseline(lookP, fy), lookP);
        }

        // ── direita: bateria, temperatura, tempo livre, microfone ──
        x = w - pad;
        x = drawBattery(c, x, cy);
        x -= dp(16);
        if (thermal >= 2) {
            String t = thermal >= 4 ? "MUITO QUENTE" : "QUENTE";
            label.setColor(thermal >= 4 ? Theme.REC : Theme.ACCENT);
            float tw = label.measureText(t);
            c.drawText(t, x - tw, Theme.baseline(label, cy), label);
            x -= tw + dp(16);
        }
        label.setColor(Theme.TEXT);
        float sw = label.measureText(storage);
        c.drawText(storage, x - sw, Theme.baseline(label, cy + dp(5)), label);
        String lv = "LIVRE";
        c.drawText(lv, x - small.measureText(lv), Theme.baseline(small, cy - dp(8)), small);
        x -= Math.max(sw, small.measureText(lv)) + dp(18);
        if (video && hasAudio) drawMeters(c, x, cy);
    }

    /** Retrato (largura curta): duas linhas — pílula + bateria/armazenamento em cima; formato e medidor embaixo. */
    private void drawCompact(Canvas c, float w, float pad) {
        float cy1 = dp(20);
        String code = Theme.timecode(recMs, fps);
        String tag = video ? (recording ? "REC" : "STBY") : "FOTO";
        tc.setTextSize(dp(15));
        float tagW = label.measureText(tag), codeW = tc.measureText(code);
        float pw = dp(12) + dp(8) + dp(6) + tagW + dp(10) + (video ? codeW + dp(12) : dp(4));
        r.set(pad, cy1 - dp(12), pad + pw, cy1 + dp(12));
        if (recording) {
            boolean on = (System.currentTimeMillis() / 500) % 2 == 0;
            fill.setColor(Theme.REC);
            c.drawRoundRect(r, dp(12), dp(12), fill);
            fill.setColor(on ? 0xFFFFFFFF : 0x80FFFFFF);
            c.drawCircle(r.left + dp(16), cy1, dp(4.5f), fill);
            label.setColor(Theme.TEXT);
            tc.setColor(Theme.TEXT);
        } else {
            fill.setColor(0x66000000);
            c.drawRoundRect(r, dp(12), dp(12), fill);
            line.setColor(Theme.FAINT);
            c.drawRoundRect(r, dp(12), dp(12), line);
            fill.setColor(video ? 0xFFFF6B5E : Theme.ACCENT);
            c.drawCircle(r.left + dp(16), cy1, dp(4.5f), fill);
            label.setColor(Theme.DIM);
            tc.setColor(0xE6FFFFFF);
        }
        float x = r.left + dp(26);
        c.drawText(tag, x, Theme.baseline(label, cy1), label);
        if (video) c.drawText(code, x + tagW + dp(10), Theme.baseline(tc, cy1), tc);

        // direita, linha 1: bateria e tempo livre (sem sobrepor a pílula)
        float bx = drawBattery(c, w - pad, cy1);
        label.setColor(Theme.TEXT);
        float sw = label.measureText(storage);
        c.drawText(storage, bx - dp(12) - sw, Theme.baseline(label, cy1), label);

        // linha 2: formato/look à esquerda; térmico ou medidores à direita
        float fy = dp(47);
        c.drawText(format, pad + dp(4), Theme.baseline(fmt, fy), fmt);
        if (look != null && !look.isEmpty()) {
            float lx = pad + dp(4) + fmt.measureText(format) + dp(12);
            c.drawText("◆ " + look, lx, Theme.baseline(lookP, fy), lookP);
        }
        if (thermal >= 2) {
            String t = thermal >= 4 ? "MUITO QUENTE" : "QUENTE";
            label.setColor(thermal >= 4 ? Theme.REC : Theme.ACCENT);
            float tw = label.measureText(t);
            c.drawText(t, w - pad - tw, Theme.baseline(label, fy), label);
        } else if (video && hasAudio) {
            drawMeters(c, w - pad, fy - dp(4));
        }
    }

    private float drawBattery(Canvas c, float right, float cy) {
        float bw = dp(26), bh = dp(13);
        r.set(right - bw, cy - bh / 2, right - dp(3), cy + bh / 2);
        line.setColor(0xB3FFFFFF);
        c.drawRoundRect(r, dp(3), dp(3), line);
        fill.setColor(0xB3FFFFFF);
        c.drawRect(right - dp(3), cy - dp(3), right - dp(1), cy + dp(3), fill);
        if (battery >= 0) {
            float lvl = Math.max(0.06f, battery / 100f);
            fill.setColor(charging ? Theme.GREEN : (battery <= 15 ? Theme.REC : Theme.TEXT));
            c.drawRoundRect(r.left + dp(2), r.top + dp(2), r.left + dp(2) + (r.width() - dp(4)) * lvl, r.bottom - dp(2), dp(1.5f), dp(1.5f), fill);
        }
        String t = battery >= 0 ? battery + "%" : "";
        label.setColor(Theme.TEXT);
        float tw = label.measureText(t);
        c.drawText(t, r.left - dp(6) - tw, Theme.baseline(label, cy), label);
        return r.left - dp(6) - tw;
    }

    private void drawMeters(Canvas c, float right, float cy) {
        float mw = dp(78), seg = 18, gap = dp(1.5f);
        float left = right - mw;
        float sw = (mw - gap * (seg - 1)) / seg;
        float[] lv = {pl, pr};
        for (int ch = 0; ch < 2; ch++) {
            float y = cy - dp(6) + ch * dp(8);
            double db = 20 * Math.log10(Math.max(lv[ch], 1e-5));
            float norm = (float) ((db + 48) / 48);
            for (int i = 0; i < seg; i++) {
                float t = (i + 1) / seg;
                int col = t > 0.92f ? Theme.REC : (t > 0.75f ? Theme.YELLOW : Theme.GREEN);
                fill.setColor(norm >= t ? col : 0x26FFFFFF);
                float sx = left + i * (sw + gap);
                c.drawRect(sx, y, sx + sw, y + dp(5), fill);
            }
        }
        small.setColor(Theme.DIM);
        c.drawText(mic, left - small.measureText(mic) - dp(8), Theme.baseline(small, cy), small);
    }
}
