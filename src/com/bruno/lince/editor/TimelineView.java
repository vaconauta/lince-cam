package com.bruno.lince.editor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import com.bruno.lince.ui.Theme;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Linha do tempo: agulha fixa no centro (a fita corre por baixo, como nos editores de cinema), miniaturas reais,
 * zoom por pinça, alças de corte no clipe selecionado, marcadores de transição e as faixas de título e música.
 */
final class TimelineView extends View {
    interface Listener {
        void onScrub(long us);
        void onSelect(int i);
        void onTransition(int i);
        void onTrim(int i, long inUs, long outUs, boolean done);
        /** Clipe arrastado (toque longo) de uma posição para outra. */
        void onMove(int from, int to);
    }

    Listener L;
    private Project p;
    private long time;
    int selected = -1;
    /** Tocando: não pede miniaturas novas (elas disputam o decodificador de hardware com a prévia). */
    boolean playing;
    /** Batidas da música no tempo do filme: período e fase (0 = sem música/andamento). */
    long beatUs, beatPhaseUs;
    private float pxPerUs = 90f / 1_000_000f; // 90 px por segundo
    private final ScaleGestureDetector scale;

    private final Paint bg = Theme.fill(0xFF0A0A0C), clipBg = Theme.fill(0xFF1A1A1F), shade = new Paint();
    private final Paint sel = Theme.stroke(Theme.ACCENT, 2.2f), edge = Theme.stroke(0x40FFFFFF, 1f);
    private final Paint head = Theme.fill(Theme.ACCENT), headLine = Theme.stroke(Theme.ACCENT, 2f);
    private final Paint ruler = Theme.mono(9, Theme.FAINT, false), tickP = Theme.stroke(0x33FFFFFF, 1f);
    private final Paint name = Theme.text(10, Theme.TEXT, true), dur = Theme.mono(9, Theme.DIM, false);
    private final Paint music = Theme.fill(0xFF1F3A2B), musicTxt = Theme.text(9, 0xFF7FE0A8, true);
    private final Paint titleBar = Theme.fill(0x55FFB020), titleTxt = Theme.text(9, Theme.ACCENT, true);
    private final Paint trBox = Theme.fill(0xFF26262C), trIcon = Theme.stroke(Theme.TEXT, 1.4f), trFill = Theme.fill(Theme.TEXT);
    private final Paint handle = Theme.fill(Theme.ACCENT), handleGrip = Theme.stroke(0xFF000000, 1.4f);
    private final Paint empty = Theme.text(12, Theme.FAINT, false);
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint beatP = Theme.stroke(0x997FE0A8, 1f), beatStrong = Theme.stroke(0xFF7FE0A8, 1.6f);
    private final Paint lift = Theme.fill(0xE61A1A1F), liftEdge = Theme.stroke(Theme.ACCENT, 2.4f), dimClip = Theme.fill(0xAA000000);
    private final Paint insert = Theme.stroke(Theme.ACCENT, 3f), liftTxt = Theme.text(10, Theme.ACCENT, true);

    // miniaturas
    private final Map<String, Bitmap> thumbs = new LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) { return size() > 260; }
    };
    private final Set<String> pending = new HashSet<>();
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final Map<Uri, MediaMetadataRetriever> retr = new HashMap<>();
    private final Handler ui = new Handler(Looper.getMainLooper());

    TimelineView(Context c) {
        super(c);
        name.setLetterSpacing(0.06f);
        musicTxt.setLetterSpacing(0.1f);
        titleTxt.setLetterSpacing(0.12f);
        scale = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                pxPerUs = Math.max(8f / 1e6f, Math.min(900f / 1e6f, pxPerUs * d.getScaleFactor()));
                invalidate();
                return true;
            }
        });
    }

    void setProject(Project project) { p = project; invalidate(); }
    void setTime(long us) { time = us; invalidate(); }

    private float dp(float v) { return Theme.dp(v); }
    private float xOf(long us) { return getWidth() / 2f + (us - time) * pxPerUs; }
    private long usOf(float x) { return time + (long) ((x - getWidth() / 2f) / pxPerUs); }

    // layout das faixas
    private float rulerB() { return dp(18); }
    private float videoT() { return dp(22); }
    private float videoB() { return getHeight() - dp(26); }
    private float musicT() { return getHeight() - dp(21); }
    private float musicB() { return getHeight() - dp(5); }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.drawRect(0, 0, w, h, bg);
        drawRuler(c, w);
        if (p == null || p.clips.isEmpty()) {
            Theme.centerText(c, "Adicione clipes com  + CLIPES  ou toque em  MONTAGEM IA  depois", w / 2f, (videoT() + videoB()) / 2, empty);
            c.drawLine(w / 2f, 0, w / 2f, h, headLine);
            return;
        }
        long[] st = p.starts();
        float vt = videoT(), vb = videoB();
        for (int i = 0; i < p.clips.size(); i++) {
            Project.Clip k = p.clips.get(i);
            long a = st[i];
            long b = i + 1 < p.clips.size() ? st[i + 1] : st[i] + k.lenUs();
            float x0 = xOf(a), x1 = xOf(b);
            if (x1 < 0 || x0 > w) continue;
            RectF r = new RectF(x0 + dp(1), vt, x1 - dp(1), vb);
            float rad = dp(5);
            c.save();
            Path clip = new Path();
            clip.addRoundRect(r, rad, rad, Path.Direction.CW);
            c.clipPath(clip);
            c.drawRect(r, clipBg);
            drawThumbs(c, k, a, r, w);
            shade.setShader(new LinearGradient(0, vt, 0, vt + dp(26), 0xCC000000, 0x00000000, Shader.TileMode.CLAMP));
            c.drawRect(r.left, vt, r.right, vt + dp(26), shade);
            if (r.width() > dp(40)) {
                String nm = k.name == null || k.name.isEmpty() ? "CLIPE " + (i + 1) : k.name;
                float tx = Math.max(r.left + dp(6), Math.min(dp(6), r.right - dp(60)));
                c.drawText(fit(nm.toUpperCase(Locale.ROOT), r.width() - dp(60)), tx, vt + dp(13), name);
                String d = String.format(Locale.ROOT, "%.1fs%s", k.lenUs() / 1e6, k.speed != 1f ? " ×" + trim(k.speed) : "");
                c.drawText(d, r.right - dur.measureText(d) - dp(6), vt + dp(13), dur);
            }
            if (!"none".equals(k.look) && r.width() > dp(60)) {
                c.drawRect(r.left, vb - dp(3), r.right, vb, head);
            }
            if (k.mute) {
                Paint mp = Theme.text(9, Theme.REC, true);
                c.drawText("MUDO", r.left + dp(6), vb - dp(7), mp);
            }
            c.restore();
            c.drawRoundRect(r, rad, rad, i == selected ? sel : edge);
            if (i == selected) drawHandles(c, r);
        }
        // marcadores de transição
        for (int i = 0; i + 1 < p.clips.size(); i++) {
            float x = xOf(st[i + 1]);
            if (x < -dp(20) || x > w + dp(20)) continue;
            // clipe estreito na tela: só mostra o marcador se não for corte seco (aproxime para editar)
            float wl = p.clips.get(i).lenUs() * pxPerUs, wr = p.clips.get(i + 1).lenUs() * pxPerUs;
            if ((wl < dp(90) || wr < dp(90)) && p.clips.get(i).transition == Project.T_CUT) continue;
            drawTransition(c, x, (vt + vb) / 2, p.clips.get(i).transition);
        }
        // título
        if ((p.title != null && !p.title.isEmpty()) || (p.subtitle != null && !p.subtitle.isEmpty())) {
            float x0 = xOf(0), x1 = xOf((long) (p.titleSecs * 1e6));
            RectF r = new RectF(x0, vt - dp(4), x1, vt);
            c.drawRect(r, titleBar);
        }
        // música
        float mt = musicT(), mb = musicB();
        if (p.music != null) {
            RectF r = new RectF(xOf(0), mt, xOf(p.durationUs()), mb);
            c.drawRoundRect(r, dp(3), dp(3), music);
            String nm = "♪ " + (p.musicName == null || p.musicName.isEmpty() ? "TRILHA" : p.musicName.toUpperCase(Locale.ROOT))
                    + (p.duck ? "  · ABAIXA NA FALA" : "");
            c.drawText(fit(nm, r.width() - dp(12)), Math.max(r.left + dp(6), dp(6)), Theme.baseline(musicTxt, (mt + mb) / 2), musicTxt);
        } else {
            Paint t = Theme.text(9, Theme.FAINT, false);
            c.drawText("SEM TRILHA  ·  toque em MÚSICA", Math.max(xOf(0) + dp(6), dp(6)), Theme.baseline(t, (mt + mb) / 2), t);
        }
        // batidas da música (grade para cortar no tempo; a cada 4, mais forte)
        if (beatUs > 0 && p.music != null && beatUs * pxPerUs >= dp(5)) {
            long end = p.durationUs();
            long k0 = (long) Math.floor((Math.max(0, usOf(0)) - beatPhaseUs) / (double) beatUs);
            for (long k = k0; ; k++) {
                long t = beatPhaseUs + k * beatUs;
                if (t > end) break;
                float x = xOf(t);
                if (x > w) break;
                if (t < 0 || x < 0) continue;
                boolean strong = Math.floorMod(k, 4) == 0;
                c.drawLine(x, strong ? mt - dp(3) : mt + dp(3), x, mb, strong ? beatStrong : beatP);
            }
        }
        // clipe sendo arrastado: o original escurece, a cópia flutua no dedo e uma linha mostra onde entra
        if (mode == 5 && dragFrom >= 0 && dragFrom < p.clips.size()) {
            long a = st[dragFrom], b = dragFrom + 1 < p.clips.size() ? st[dragFrom + 1] : p.durationUs();
            c.drawRect(xOf(a), vt, xOf(b), vb, dimClip);
            int j = dropBoundary();
            float ix = xOf(j < p.clips.size() ? st[j] : p.durationUs());
            c.drawLine(ix, vt - dp(4), ix, vb + dp(4), insert);
            float fw = Math.max(dp(70), Math.min(dp(140), (b - a) * pxPerUs));
            RectF fr = new RectF(dragX - fw / 2, vt - dp(6), dragX + fw / 2, vb - dp(10));
            c.drawRoundRect(fr, dp(6), dp(6), lift);
            c.save();
            c.clipRect(fr);
            drawThumbs(c, p.clips.get(dragFrom), a, fr, w);
            c.restore();
            c.drawRoundRect(fr, dp(6), dp(6), liftEdge);
            c.drawText("CLIPE " + (dragFrom + 1), fr.left + dp(6), fr.top + dp(13), liftTxt);
        }
        // agulha
        float cx = w / 2f;
        c.drawLine(cx, dp(14), cx, h, headLine);
        Path tri = new Path();
        tri.moveTo(cx - dp(6), dp(4));
        tri.lineTo(cx + dp(6), dp(4));
        tri.lineTo(cx, dp(14));
        tri.close();
        c.drawPath(tri, head);
    }

    private void drawRuler(Canvas c, int w) {
        // passo da régua conforme o zoom
        long[] steps = {200_000, 500_000, 1_000_000, 2_000_000, 5_000_000, 10_000_000, 30_000_000, 60_000_000};
        long step = steps[steps.length - 1];
        for (long s : steps) if (s * pxPerUs >= dp(56)) { step = s; break; }
        long t0 = Math.max(0, usOf(0) / step * step), t1 = usOf(w);
        for (long t = t0; t <= t1; t += step) {
            float x = xOf(t);
            c.drawLine(x, dp(12), x, rulerB(), tickP);
            long ms = t / 1000;
            String s = step < 1_000_000 ? String.format(Locale.ROOT, "%d:%02d.%d", ms / 60000, (ms / 1000) % 60, (ms % 1000) / 100)
                    : String.format(Locale.ROOT, "%d:%02d", ms / 60000, (ms / 1000) % 60);
            c.drawText(s, x + dp(3), dp(10), ruler);
            for (int q = 1; q < 4; q++) {
                float xq = xOf(t + step * q / 4);
                c.drawLine(xq, dp(15), xq, rulerB(), tickP);
            }
        }
    }

    private void drawThumbs(Canvas c, Project.Clip k, long start, RectF r, int w) {
        float th = r.height();
        float aspect = k.w > 0 && k.h > 0 ? (k.rotation % 180 != 0 ? k.h / (float) k.w : k.w / (float) k.h) : 16 / 9f;
        float tw = th * aspect;
        float x = r.left;
        while (x < r.right) {
            if (x + tw >= 0 && x <= w) {
                long local = (long) ((x - r.left + tw / 2) / pxPerUs * k.speed);
                long media = Math.min(k.outUs - 1, k.inUs + local);
                long q = Math.max(0, media / 1_000_000 * 1_000_000); // grade de 1 s
                if (tw / pxPerUs < 1_000_000) q = media / 500_000 * 500_000;
                Bitmap b = thumb(k, q);
                if (b != null) c.drawBitmap(b, null, new RectF(x, r.top, x + tw, r.bottom), bmp);
            }
            x += tw;
        }
    }

    private Bitmap thumb(Project.Clip k, long us) {
        String key = k.uri + "@" + us;
        Bitmap b = thumbs.get(key);
        if (b != null || pending.contains(key)) return b;
        if (playing) return nearest(k, us);
        pending.add(key);
        final Uri u = k.uri;
        loader.execute(() -> {
            Bitmap got = null;
            try {
                MediaMetadataRetriever m = retr.get(u);
                if (m == null) {
                    m = new MediaMetadataRetriever();
                    m.setDataSource(getContext(), u);
                    retr.put(u, m);
                }
                got = m.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 220, 220);
            } catch (Exception ignored) { }
            final Bitmap fb = got;
            ui.post(() -> {
                pending.remove(key);
                if (fb != null) { thumbs.put(key, fb); invalidate(); }
            });
        });
        return null;
    }

    /** Miniatura já carregada mais próxima (para não deixar buraco enquanto toca). */
    private Bitmap nearest(Project.Clip k, long us) {
        for (long d = 500_000; d <= 6_000_000; d += 500_000) {
            Bitmap b = thumbs.get(k.uri + "@" + Math.max(0, (us - d) / 500_000 * 500_000));
            if (b == null) b = thumbs.get(k.uri + "@" + (us + d) / 500_000 * 500_000);
            if (b == null) b = thumbs.get(k.uri + "@" + Math.max(0, (us - d) / 1_000_000 * 1_000_000));
            if (b != null) return b;
        }
        return null;
    }

    private void drawHandles(Canvas c, RectF r) {
        float hw = dp(12);
        RectF a = new RectF(r.left - hw / 2, r.top, r.left + hw / 2, r.bottom);
        RectF b = new RectF(r.right - hw / 2, r.top, r.right + hw / 2, r.bottom);
        c.drawRoundRect(a, dp(3), dp(3), handle);
        c.drawRoundRect(b, dp(3), dp(3), handle);
        float cy = r.centerY();
        for (RectF q : new RectF[]{a, b}) {
            c.drawLine(q.centerX() - dp(1.5f), cy - dp(7), q.centerX() - dp(1.5f), cy + dp(7), handleGrip);
            c.drawLine(q.centerX() + dp(1.5f), cy - dp(7), q.centerX() + dp(1.5f), cy + dp(7), handleGrip);
        }
    }

    private void drawTransition(Canvas c, float x, float cy, int tr) {
        float s = dp(11);
        RectF r = new RectF(x - s, cy - s, x + s, cy + s);
        c.drawRoundRect(r, dp(5), dp(5), trBox);
        c.drawRoundRect(r, dp(5), dp(5), edge);
        if (tr == Project.T_CUT) {
            c.drawLine(x, cy - dp(6), x, cy + dp(6), trIcon);
        } else if (tr == Project.T_DISSOLVE) {
            c.drawLine(x - dp(6), cy + dp(5), x + dp(6), cy - dp(5), trIcon);
            c.drawLine(x - dp(6), cy - dp(5), x + dp(6), cy + dp(5), trIcon);
        } else {
            RectF o = new RectF(x - dp(5), cy - dp(5), x + dp(5), cy + dp(5));
            c.drawArc(o, 90, 180, true, trFill);
            c.drawCircle(x, cy, dp(5), trIcon);
        }
    }

    private String fit(String s, float maxW) {
        if (maxW <= 0) return "";
        if (name.measureText(s) <= maxW) return s;
        while (s.length() > 1 && name.measureText(s + "…") > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    private static String trim(float f) {
        return f == Math.round(f) ? String.valueOf(Math.round(f)) : String.format(Locale.ROOT, "%.2f", f).replaceAll("0+$", "");
    }

    // ── toque ──

    private float downX, lastX;
    private long downTime;
    private int mode; // 0 nada, 1 arrastando a fita, 2 alça esquerda, 3 alça direita, 4 escala, 5 arrastando um clipe
    private boolean moved;
    private long trimIn, trimOut;
    private int dragFrom = -1, pressIdx = -1;
    private float dragX;
    private boolean snapped;
    private final Runnable longPress = () -> {
        if (mode == 1 && !moved && pressIdx >= 0) {
            mode = 5;
            dragFrom = pressIdx;
            dragX = lastX;
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            invalidate();
        }
    };

    /** Fronteira (0..n) mais perto do dedo: o clipe arrastado entra ali. */
    private int dropBoundary() {
        long[] st = p.starts();
        int n = p.clips.size(), best = 0;
        float bd = Float.MAX_VALUE;
        for (int j = 0; j <= n; j++) {
            float d = Math.abs(xOf(j < n ? st[j] : p.durationUs()) - dragX);
            if (d < bd) { bd = d; best = j; }
        }
        return best;
    }

    private int clipAtX(float x) {
        long t = usOf(x);
        long[] st = p.starts();
        for (int i = 0; i < p.clips.size(); i++) {
            long b = i + 1 < p.clips.size() ? st[i + 1] : st[i] + p.clips.get(i).lenUs();
            if (t >= st[i] && t < b) return i;
        }
        return -1;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        scale.onTouchEvent(e);
        if (e.getPointerCount() > 1) { mode = 4; return true; }
        if (p == null) return true;
        float x = e.getX();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                getParent().requestDisallowInterceptTouchEvent(true);
                downX = lastX = x;
                downTime = time;
                moved = false;
                mode = 1;
                snapped = false;
                pressIdx = e.getY() > videoT() && e.getY() < videoB() ? clipAtX(x) : -1;
                if (pressIdx >= 0) postDelayed(longPress, 380);
                if (selected >= 0 && selected < p.clips.size()) {
                    long[] st = p.starts();
                    Project.Clip k = p.clips.get(selected);
                    long b = selected + 1 < p.clips.size() ? st[selected + 1] : st[selected] + k.lenUs();
                    float x0 = xOf(st[selected]), x1 = xOf(b);
                    float y = e.getY();
                    if (y > videoT() && y < videoB()) {
                        if (Math.abs(x - x0) < dp(18)) { mode = 2; removeCallbacks(longPress); }
                        else if (Math.abs(x - x1) < dp(18)) { mode = 3; removeCallbacks(longPress); }
                        trimIn = k.inUs;
                        trimOut = k.outUs;
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (mode == 5) {
                    dragX = x;
                    // perto da borda, a fita anda sozinha para levar o clipe longe
                    float edgeW = dp(48);
                    if ((x < edgeW || x > getWidth() - edgeW) && L != null) {
                        long t = time + (long) ((x < edgeW ? -1 : 1) * dp(14) / pxPerUs);
                        L.onScrub(Math.max(0, Math.min(t, p.durationUs())));
                    }
                    invalidate();
                    return true;
                }
                if (Math.abs(x - downX) > dp(6)) { moved = true; removeCallbacks(longPress); }
                if (!moved) return true;
                if (mode == 1) {
                    long t = downTime - (long) ((x - downX) / pxPerUs);
                    t = Math.max(0, Math.min(t, p.durationUs()));
                    if (L != null) L.onScrub(t);
                } else if (mode == 2 || mode == 3) {
                    Project.Clip k = p.clips.get(selected);
                    long d = (long) ((x - downX) / pxPerUs * k.speed);
                    long in = trimIn, out = trimOut;
                    if (mode == 2) in = Math.max(0, Math.min(trimOut - 400_000, trimIn + d));
                    else {
                        out = Math.min(k.durUs, Math.max(trimIn + 400_000, trimOut + d));
                        // ímã: o fim do clipe gruda na batida mais próxima
                        if (beatUs > 0 && p.music != null) {
                            long st0 = p.starts()[selected];
                            long end = st0 + (long) ((out - in) / k.speed);
                            long b = beatPhaseUs + Math.round((end - beatPhaseUs) / (double) beatUs) * beatUs;
                            long snapOut = in + (long) ((b - st0) * k.speed);
                            boolean near = Math.abs(xOf(b) - xOf(end)) < dp(10) && snapOut > in + 400_000 && snapOut <= k.durUs;
                            if (near) { out = snapOut; if (!snapped) Theme.tick(this); }
                            snapped = near;
                        }
                    }
                    if (L != null) L.onTrim(selected, in, out, false);
                }
                lastX = x;
                return true;
            }
            case MotionEvent.ACTION_UP: {
                removeCallbacks(longPress);
                if (mode == 5) {
                    int j = dropBoundary(), from = dragFrom;
                    int to = j > from ? j - 1 : j;
                    mode = 0;
                    dragFrom = -1;
                    invalidate();
                    if (to != from && L != null) L.onMove(from, to);
                    return true;
                }
                if ((mode == 2 || mode == 3) && moved) {
                    Project.Clip k = p.clips.get(selected);
                    if (L != null) L.onTrim(selected, k.inUs, k.outUs, true);
                } else if (!moved && mode != 4) tap(x, e.getY());
                mode = 0;
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                mode = 0;
                dragFrom = -1;
                invalidate();
                return true;
        }
        return true;
    }

    private void tap(float x, float y) {
        if (p.clips.isEmpty()) return;
        long[] st = p.starts();
        float cy = (videoT() + videoB()) / 2;
        for (int i = 0; i + 1 < p.clips.size(); i++) {
            float tx = xOf(st[i + 1]);
            if (Math.abs(x - tx) < dp(16) && Math.abs(y - cy) < dp(18)) {
                Theme.tick(this);
                if (L != null) L.onTransition(i);
                return;
            }
        }
        if (y < videoT() || y > videoB()) return;
        long t = usOf(x);
        int hit = -1;
        for (int i = 0; i < p.clips.size(); i++) {
            long b = i + 1 < p.clips.size() ? st[i + 1] : st[i] + p.clips.get(i).lenUs();
            if (t >= st[i] && t < b) hit = i;
        }
        Theme.tap(this);
        selected = hit == selected ? -1 : hit;
        if (L != null) L.onSelect(selected);
        invalidate();
    }

    void release() {
        loader.execute(() -> {
            for (MediaMetadataRetriever m : retr.values()) try { m.release(); } catch (Exception ignored) { }
            retr.clear();
        });
        loader.shutdown();
    }
}
