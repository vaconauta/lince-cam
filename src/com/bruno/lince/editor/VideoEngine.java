package com.bruno.lince.editor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.opengl.GLES11Ext;
import android.opengl.GLES30;
import android.opengl.GLUtils;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import com.bruno.lince.develop.DevelopLut;
import com.bruno.lince.develop.Presets;
import com.bruno.lince.develop.UserPresets;
import com.bruno.lince.gl.Lut;
import com.bruno.lince.gl.LutStore;
import com.bruno.lince.media.Egl;

import java.nio.ShortBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Renderiza a linha do tempo num instante: até dois clipes ativos (dissolver), cada um decodificado para uma
 * textura OES, com o look do clipe (LUT 3D), o look do filme por cima, fade e o título. Precisa rodar na thread
 * que tem o contexto GL atual (prévia ou exportação).
 */
final class VideoEngine {
    private static final String T = "LinceEdit";
    private final Context ctx;
    private Project p;
    private final Map<Integer, ClipDecoder> decs = new HashMap<>();
    private final Map<String, int[]> luts = new HashMap<>(); // id → {textura, tamanho}
    private final int prog, titleProg;
    private int titleTex = -1, titleW, titleH;
    private String titleKey = "";
    private final HandlerThread cbThread = new HandlerThread("edit-frames");
    private final Handler cbH;
    private final int identity;
    /** Fade de entrada/saída do filme: só tocando/exportando (a prévia parada em 0:00 mostra o quadro). */
    boolean edgeFades = true;

    VideoEngine(Context c, Project project) {
        ctx = c.getApplicationContext();
        p = project;
        prog = Egl.link(VS, FS);
        titleProg = Egl.link(VS_T, FS_T);
        cbThread.start();
        cbH = new Handler(cbThread.getLooper());
        identity = upload(Lut.identity(2));
    }

    void setProject(Project project) {
        p = project;
        releaseDecoders();
    }

    // ── render ──

    /** Desenha o instante t (µs da linha do tempo) no framebuffer atual de w×h. */
    void render(long t, int w, int h) {
        emptyTrash();
        GLES30.glViewport(0, 0, w, h);
        GLES30.glClearColor(0, 0, 0, 1);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        if (p.clips.isEmpty()) return;
        long[] st = p.starts();
        GLES30.glEnable(GLES30.GL_BLEND);
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
        for (int i = 0; i < p.clips.size(); i++) {
            Project.Clip c = p.clips.get(i);
            long len = c.lenUs();
            boolean active = t >= st[i] && t < st[i] + len;
            if (!active && i == p.clips.size() - 1 && t >= st[i] + len) active = true; // segura o último quadro
            if (!active) {
                // pré-abre o próximo um segundo antes; fecha os que já passaram
                ClipDecoder d = decs.get(i);
                if (d != null && (t > st[i] + len + 500_000 || st[i] - t > 2_500_000)) { d.release(texTrash); decs.remove(i); d = null; }
                if (d == null && st[i] > t && st[i] - t < 1_800_000) { long q = System.nanoTime(); open(i); slow("open " + i, q); }
                continue;
            }
            long local = (long) (Math.min(len - 1, t - st[i]) * c.speed);
            float alpha = 1f, fade = 1f;
            // dissolver: este clipe entra por cima do anterior
            if (i > 0 && p.clips.get(i - 1).transition == Project.T_DISSOLVE) {
                long ov = st[i - 1] + p.clips.get(i - 1).lenUs() - st[i];
                if (ov > 0 && t - st[i] < ov) alpha = (t - st[i]) / (float) ov;
            }
            // fade de/para o preto
            if (i > 0 && p.clips.get(i - 1).transition == Project.T_FADE && t - st[i] < Project.FADE_US)
                fade = Math.min(fade, (t - st[i]) / (float) Project.FADE_US);
            if (c.transition == Project.T_FADE && i + 1 < p.clips.size() && st[i] + len - t < Project.FADE_US)
                fade = Math.min(fade, (st[i] + len - t) / (float) Project.FADE_US);
            if (edgeFades && i == p.clips.size() - 1 && st[i] + len - t < 500_000) fade = Math.min(fade, Math.max(0, (st[i] + len - t) / 500_000f));
            if (edgeFades && i == 0 && t < 300_000) fade = Math.min(fade, t / 300_000f);
            ClipDecoder d = decs.get(i);
            if (d == null) d = open(i);
            if (d == null) continue;
            d.advanceTo(c.inUs + local);
            if (!d.hasFrame) continue;
            draw(d, c, alpha, fade, w, h);
        }
        drawTitle(t, w, h);
        GLES30.glDisable(GLES30.GL_BLEND);
    }

    private static void slow(String what, long t0) {
        long ms = (System.nanoTime() - t0) / 1_000_000;
        if (ms > 150) Log.w(T, "lento: " + what + " " + ms + "ms"); // só o que dá para ver como travada
    }

    private ClipDecoder open(int i) {
        try {
            ClipDecoder d = new ClipDecoder(ctx, p.clips.get(i), cbH);
            decs.put(i, d);
            return d;
        } catch (Exception e) {
            Log.w(T, "abrir clipe " + i, e);
            return null;
        }
    }

    private void draw(ClipDecoder d, Project.Clip c, float alpha, float fade, int w, int h) {
        GLES30.glUseProgram(prog);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, d.tex);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uTex"), 0);
        int[] l1 = lut(c.look), l2 = lut(p.grade);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, l1[0]);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uLut"), 1);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "uSize"), l1[1]);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "uMix"), "none".equals(c.look) ? 0f : c.lookMix);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, l2[0]);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uLut2"), 2);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "uSize2"), l2[1]);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "uMix2"), "none".equals(p.grade) ? 0f : 1f);
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(prog, "uST"), 1, false, d.stm, 0);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "uRot"), (float) Math.toRadians(-d.rotation));
        GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "uAlpha"), alpha);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "uFade"), fade);
        // encaixa sem distorcer: proporção do clipe (já girado) dentro da saída
        float as = d.dispAspect(), ao = w / (float) h;
        float sx = 1, sy = 1;
        if (Math.abs(as - ao) / ao < 0.08f) { sx = 1; sy = 1; }
        else if (as < ao) sx = as / ao; else sy = ao / as;
        GLES30.glUniform2f(GLES30.glGetUniformLocation(prog, "uScale"), sx, sy);
        Egl.quad(prog);
    }

    // ── looks ──

    private int[] lut(String id) {
        if (id == null || "none".equals(id)) return new int[]{identity, 2};
        int[] t = luts.get(id);
        if (t != null) return t;
        Lut l = null;
        try {
            if (id.startsWith(LutStore.PREFIX)) l = LutStore.load(ctx, id.substring(LutStore.PREFIX.length()));
            else {
                Presets.Look k = UserPresets.find(ctx, id);
                if (k != null) l = DevelopLut.bake(k.dev, false, 33);
            }
        } catch (Exception e) {
            Log.w(T, "look " + id, e);
        }
        t = l == null ? new int[]{identity, 2} : new int[]{upload(l), l.n};
        luts.put(id, t);
        return t;
    }

    private static int upload(Lut l) {
        int[] tx = new int[1];
        GLES30.glGenTextures(1, tx, 0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, tx[0]);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 2);
        ShortBuffer data = l.half();
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB16F, l.n, l.n, l.n, 0, GLES30.GL_RGB, GLES30.GL_HALF_FLOAT, data);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE);
        return tx[0];
    }

    // ── título ──

    private void drawTitle(long t, int w, int h) {
        if ((p.title == null || p.title.isEmpty()) && (p.subtitle == null || p.subtitle.isEmpty())) return;
        long dur = (long) (p.titleSecs * 1e6);
        if (t > dur) return;
        float a = Math.min(1f, Math.min(t / 500_000f, (dur - t) / 600_000f));
        if (a <= 0) return;
        String key = p.title + "|" + p.subtitle + "|" + w;
        if (!key.equals(titleKey)) makeTitle(w, h, key);
        GLES30.glUseProgram(titleProg);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, titleTex);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(titleProg, "uTex"), 0);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(titleProg, "uAlpha"), a);
        // sobe 2% enquanto aparece (entrada de título de cinema)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(titleProg, "uLift"), (1 - Math.min(1f, t / 900_000f)) * 0.03f);
        Egl.quad(titleProg);
    }

    private void makeTitle(int w, int h, String key) {
        titleKey = key;
        int bw = Math.min(w, 1920), bh = Math.round(bw * h / (float) w);
        Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint t1 = new Paint(Paint.ANTI_ALIAS_FLAG);
        t1.setTypeface(com.bruno.lince.ui.Theme.condBold != null ? com.bruno.lince.ui.Theme.condBold : android.graphics.Typeface.DEFAULT_BOLD);
        t1.setColor(0xFFFFFFFF);
        t1.setTextAlign(Paint.Align.CENTER);
        t1.setLetterSpacing(0.22f);
        t1.setTextSize(bh * 0.085f);
        t1.setShadowLayer(bh * 0.02f, 0, 0, 0xAA000000);
        Paint t2 = new Paint(t1);
        t2.setTypeface(com.bruno.lince.ui.Theme.cond != null ? com.bruno.lince.ui.Theme.cond : android.graphics.Typeface.DEFAULT);
        t2.setTextSize(bh * 0.035f);
        t2.setLetterSpacing(0.35f);
        t2.setColor(0xDDFFFFFF);
        if (p.title != null && !p.title.isEmpty()) c.drawText(p.title.toUpperCase(), bw / 2f, bh * 0.52f, t1);
        if (p.subtitle != null && !p.subtitle.isEmpty()) c.drawText(p.subtitle.toUpperCase(), bw / 2f, bh * 0.60f, t2);
        if (titleTex < 0) {
            int[] tx = new int[1];
            GLES30.glGenTextures(1, tx, 0);
            titleTex = tx[0];
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, titleTex);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0);
        b.recycle();
    }

    private final java.util.List<Integer> texTrash = new java.util.ArrayList<>();

    void releaseDecoders() {
        for (ClipDecoder d : decs.values()) d.release(texTrash);
        decs.clear();
    }

    private void emptyTrash() {
        synchronized (texTrash) {
            for (int t : texTrash) GLES30.glDeleteTextures(1, new int[]{t}, 0);
            texTrash.clear();
        }
    }

    void release() {
        releaseDecoders();
        cbThread.quitSafely();
    }

    // ── decodificador de um clipe ──

    static final java.util.concurrent.ExecutorService OPENER = java.util.concurrent.Executors.newCachedThreadPool();

    /**
     * Decodificador de um clipe. A parte pesada (abrir o arquivo, criar o codec, decodificar do quadro-chave até
     * a entrada do clipe) roda numa thread de fundo assim que o clipe se aproxima da agulha; quando ele entra,
     * o primeiro quadro já está pronto na SurfaceTexture e o corte acontece sem engasgo.
     */
    static final class ClipDecoder implements SurfaceTexture.OnFrameAvailableListener {
        final int tex;
        final SurfaceTexture st;
        final Surface surface;
        final float[] stm = new float[16];
        volatile int rotation, w = 16, h = 9;
        private final MediaExtractor ex = new MediaExtractor();
        private volatile MediaCodec dec;
        private final MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        private final Object lock = new Object();
        private boolean frameAvail, inEos, outEos;
        boolean hasFrame;
        long lastPts = -1;
        private volatile long frameUs = 33_333;
        private final java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        private volatile boolean failed, primed;
        private volatile long primedPts = -1;

        ClipDecoder(Context c, Project.Clip clip, Handler cb) {
            int[] t = new int[1];
            GLES30.glGenTextures(1, t, 0);
            tex = t[0];
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
            st = new SurfaceTexture(tex);
            st.setOnFrameAvailableListener(this, cb);
            surface = new Surface(st);
            rotation = clip.rotation;
            if (clip.w > 0) { w = clip.w; h = clip.h; }
            OPENER.execute(() -> {
                try {
                    ex.setDataSource(c, clip.uri, null);
                    MediaFormat f = null;
                    for (int i = 0; i < ex.getTrackCount(); i++) {
                        MediaFormat tf = ex.getTrackFormat(i);
                        if (tf.getString(MediaFormat.KEY_MIME).startsWith("video/")) { ex.selectTrack(i); f = tf; break; }
                    }
                    if (f == null) throw new IllegalStateException("sem vídeo");
                    rotation = f.containsKey(MediaFormat.KEY_ROTATION) ? f.getInteger(MediaFormat.KEY_ROTATION) : 0;
                    w = f.getInteger(MediaFormat.KEY_WIDTH);
                    h = f.getInteger(MediaFormat.KEY_HEIGHT);
                    int fps = f.containsKey(MediaFormat.KEY_FRAME_RATE) ? f.getInteger(MediaFormat.KEY_FRAME_RATE) : 30;
                    frameUs = 1_000_000L / Math.max(1, fps);
                    MediaCodec d = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
                    d.configure(f, surface, null, 0);
                    d.start();
                    dec = d;
                    seek(clip.inUs);
                    startFeeder();
                    // pré-rolagem: decodifica até a entrada e deixa esse quadro na superfície
                    primedPts = decodeTo(clip.inUs, false);
                    primed = primedPts >= 0;
                } catch (Exception e) {
                    failed = true;
                    Log.w(T, "abrir clipe", e);
                } finally {
                    ready.countDown();
                }
            });
        }

        boolean isReady() { return ready.getCount() == 0; }

        float dispAspect() { return rotation % 180 != 0 ? h / (float) w : w / (float) h; }

        @Override public void onFrameAvailable(SurfaceTexture s) {
            synchronized (lock) { frameAvail = true; lock.notifyAll(); }
        }

        private final Object feedLock = new Object();
        private volatile boolean feeding, closed;
        private Thread feeder;

        void seek(long us) {
            synchronized (feedLock) {
                ex.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                try { dec.flush(); } catch (Exception ignored) { }
                inEos = false;
                outEos = false;
                lastPts = -1;
            }
        }

        /** Thread que lê o arquivo e enche o decodificador sem parar (ler ~1 MB por quadro trava a thread GL). */
        private void startFeeder() {
            feeding = true;
            feeder = new Thread(() -> {
                while (feeding) {
                    synchronized (feedLock) {
                        if (inEos) { try { feedLock.wait(10); } catch (InterruptedException e) { return; } continue; }
                        int ii;
                        try { ii = dec.dequeueInputBuffer(5000); } catch (Exception e) { return; }
                        if (ii < 0) continue;
                        int n = ex.readSampleData(dec.getInputBuffer(ii), 0);
                        if (n < 0) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inEos = true;
                        } else {
                            dec.queueInputBuffer(ii, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
            }, "edit-feed");
            feeder.start();
        }

        /** Decodifica até o quadro que cobre `us` e o solta na superfície. Devolve o pts, ou -1. */
        long dbgDrop, dbgWaitOut, dbgWaitFrame, dbgTries;
        private long decodeTo(long us, boolean waitFrame) {
            dbgDrop = 0; dbgWaitOut = 0; dbgWaitFrame = 0; dbgTries = 0;
            long deadline = System.currentTimeMillis() + 3000;
            while (System.currentTimeMillis() < deadline) {
                long q0 = System.nanoTime();
                int oi = dec.dequeueOutputBuffer(bi, 8000);
                dbgWaitOut += System.nanoTime() - q0;
                dbgTries++;
                if (oi < 0) continue;
                boolean eos = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                long pts = bi.presentationTimeUs;
                boolean show = bi.size > 0 && (pts + frameUs / 2 >= us || eos);
                if (!show) {
                    dbgDrop++;
                    dec.releaseOutputBuffer(oi, false);
                    lastPts = pts;
                    if (eos) { outEos = true; return -1; }
                    continue;
                }
                synchronized (lock) { frameAvail = false; }
                dec.releaseOutputBuffer(oi, true);
                long q1 = System.nanoTime();
                if (waitFrame) waitFrame();
                dbgWaitFrame += System.nanoTime() - q1;
                lastPts = pts;
                if (eos) outEos = true;
                return pts;
            }
            return -1;
        }

        private void waitFrame() {
            synchronized (lock) {
                long until = System.currentTimeMillis() + 500;
                while (!frameAvail && System.currentTimeMillis() < until) {
                    try { lock.wait(20); } catch (InterruptedException ignored) { }
                }
            }
        }

        /** Põe na textura o quadro que cobre `us` (chamar na thread GL). */
        void advanceTo(long us) {
            try { ready.await(4, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            if (failed || dec == null) return;
            if (primed) {
                primed = false;
                waitFrame();
                st.updateTexImage();
                st.getTransformMatrix(stm);
                hasFrame = true;
                lastPts = primedPts;
            }
            if (hasFrame && lastPts >= 0 && us >= lastPts && us < lastPts + frameUs) return;
            if (hasFrame && outEos && us >= lastPts) return;
            // recuo pequeno (jitter do relógio, arredondamento): segura o quadro atual; seek só se voltar de verdade
            if (hasFrame && us < lastPts && lastPts - us < 300_000) return;
            if (lastPts >= 0 && (us < lastPts - 300_000 || us > lastPts + 2_000_000)) seek(us);
            long pts = decodeTo(us, true);
            if (pts < 0) return;
            st.updateTexImage();
            st.getTransformMatrix(stm);
            hasFrame = true;
        }

        /** Libera em segundo plano (parar um codec 4K leva ~60 ms); a textura GL é apagada depois, na thread GL. */
        void release(java.util.List<Integer> texTrash) {
            OPENER.execute(() -> {
                try { ready.await(3, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
                feeding = false;
                if (feeder != null) { try { feeder.join(500); } catch (InterruptedException ignored) { } }
                MediaCodec d = dec;
                if (d != null) {
                    try { d.stop(); } catch (Exception ignored) { }
                    d.release();
                }
                try { ex.release(); } catch (Exception ignored) { }
                surface.release();
                st.release();
                synchronized (texTrash) { texTrash.add(tex); }
            });
        }
    }

    // ── shaders ──

    private static final String VS =
            "#version 300 es\n" +
            "in vec4 aPos; in vec2 aTex; uniform mat4 uST; uniform float uRot; uniform vec2 uScale; out vec2 vTex;\n" +
            "void main(){\n" +
            "  gl_Position = vec4(aPos.xy * uScale, 0.0, 1.0);\n" +
            "  vec2 t = aTex - 0.5; float c = cos(uRot), s = sin(uRot);\n" +
            "  t = vec2(c * t.x - s * t.y, s * t.x + c * t.y) + 0.5;\n" +
            "  vTex = (uST * vec4(t, 0.0, 1.0)).xy;\n" +
            "}\n";

    private static final String FS =
            "#version 300 es\n" +
            "#extension GL_OES_EGL_image_external_essl3 : require\n" +
            "precision highp float; precision highp sampler3D;\n" +
            "uniform samplerExternalOES uTex; uniform sampler3D uLut; uniform sampler3D uLut2;\n" +
            "uniform float uSize, uMix, uSize2, uMix2, uAlpha, uFade;\n" +
            "in vec2 vTex; out vec4 o;\n" +
            "vec3 lut(sampler3D l, float n, vec3 c){ return texture(l, clamp(c, 0.0, 1.0) * ((n - 1.0) / n) + 0.5 / n).rgb; }\n" +
            "void main(){\n" +
            "  vec3 c = texture(uTex, vTex).rgb;\n" +
            "  if (uMix > 0.001) c = mix(c, lut(uLut, uSize, c), uMix);\n" +
            "  if (uMix2 > 0.001) c = mix(c, lut(uLut2, uSize2, c), uMix2);\n" +
            "  o = vec4(c * uFade, uAlpha);\n" +
            "}\n";

    private static final String VS_T =
            "#version 300 es\n" +
            "in vec4 aPos; in vec2 aTex; uniform float uLift; out vec2 vTex;\n" +
            "void main(){ gl_Position = vec4(aPos.x, aPos.y + uLift * 2.0, 0.0, 1.0); vTex = vec2(aTex.x, 1.0 - aTex.y); }\n";

    private static final String FS_T =
            "#version 300 es\n" +
            "precision mediump float; uniform sampler2D uTex; uniform float uAlpha; in vec2 vTex; out vec4 o;\n" +
            "void main(){ vec4 c = texture(uTex, vTex); o = vec4(c.rgb, c.a * uAlpha); }\n";
}
