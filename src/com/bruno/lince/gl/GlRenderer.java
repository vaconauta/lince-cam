package com.bruno.lince.gl;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES30;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * GPU numa thread própria: a câmera entra por uma textura OES e sai em três lugares —
 * o monitor (com LUT e ferramentas), o encoder (imagem limpa, LUT só se for gravada)
 * e uma miniatura 160×90 lida de volta para histograma, waveform e medição.
 */
public final class GlRenderer implements SurfaceTexture.OnFrameAvailableListener {
    private static final String T = "LinceGL";
    private static final int EGL_RECORDABLE_ANDROID = 0x3142;
    public static final int AW = 160, AH = 90, WR = 64, RW = 128, RH = 72, MW = 320, MH = 180, MS = 128;

    public interface Callback {
        void onGlReady(SurfaceTexture st);
        void onAnalysis(Analysis a);
        /** Quadro cru (sem look) RW×RH em ARGB, para as miniaturas dos looks. */
        default void onRawFrame(int[] argb, int w, int h) { }
        /** Quadro inteiro (sem recorte nem look) MW×MH em ARGB, de cima para baixo, para a IA. Chamado na thread GL. */
        default void onMlFrame(int[] argb, int w, int h) { }
    }

    public static final class Analysis {
        public final int[] hist = new int[64];
        public final int[] wave = new int[AW * WR];
        public int histMax = 1, waveMax = 1;
        public float mean, clip, crush;
        /** Histograma por canal, vectorscope 64×64 (Cb×Cr) e médias de cor (para o assistente de cena). */
        public final int[] hr = new int[64], hg = new int[64], hb = new int[64];
        public final int[] vec = new int[64 * 64];
        public int rgbMax = 1, vecMax = 1;
        public float mr, mg, mb, topBlue, green, skin, contrast;
    }

    /** Ajustes do monitor, lidos a cada quadro. */
    public static final class Params {
        public volatile float lutMix = 1f;
        public volatile boolean lutOn, lutBaked;
        public volatile float zebra;          // 0 = desligada, senão o nível (0..1)
        public volatile boolean peak, falseColor, mirrorRecord;
        public volatile float pr = 1f, pg = 0.69f, pb = 0.13f;
        public volatile float rotation;       // graus aplicados à textura
        public volatile int sensorOri = 90;   // orientação do sensor (p/ aspecto efetivo do cover)
        public volatile boolean analysis = true;
        /** Prévia em HLG10: o shader converte HLG→linear→709 só no monitor. */
        public volatile boolean hlgPreview;
        /** Ombro de altas luzes no monitor (0..1): comprime o estouro sem escurecer os meios. */
        public volatile float hlKnee;
        // efeitos espaciais do look (vinheta -1..1, grão 0..1, tamanho do grão 0..100)
        public volatile float vig, grain, grainSize = 25;
        // retângulo da prévia na janela (px, origem no topo) e raio dos cantos
        public volatile float boxL, boxT, boxR, boxB, radius;
        public volatile boolean backdrop = true, rawWanted;
        // recorte digital (enquadramento por IA): escala e centro desejados; o GL suaviza até eles
        public volatile float cropS = 1f, cropX = 0f, cropY = 0f;
        // desanamorfização só no monitor (1 = desligada)
        public volatile float desqueeze = 1f;
        // câmera lenta: o tempo gravado é multiplicado (4 = 120 fps tocando a 30)
        public volatile float timeScale = 1f;
        /** Recorte atual (já suavizado), para o overlay desenhar rostos no lugar certo. */
        public volatile float curS = 1f, curX = 0f, curY = 0f, gain = 1f;
        /** IA: pede quadros para os modelos; retrato = força do desfoque do fundo (0 = desligado). */
        public volatile boolean ml;
        public volatile float portrait;
        // DUAL composto: segunda câmera desenhada no mesmo arquivo (PiP no monitor e no encoder).
        // Frações da imagem erguida (x→direita, y→baixo a partir do topo), já com o aspecto da tela.
        public volatile boolean pipOn, pipMirror;
        public volatile float pipFx, pipFy, pipFw, pipFh;
        public volatile int pipSensorOri = 270;
        /** Rotação gravada no MP4 da câmera principal (0/90/180/270): mapeia erguido→buffer no encoder. */
        public volatile int encHint;
        /** Rotação extra do sampler só no passe do encoder (pixels girados no arquivo). */
        public volatile float encRot;
    }

    /** Config EGL 1010102 quando o perfil inicial é HLG (ligado antes de start()). */
    public volatile boolean wantTenBit;
    public final Params p = new Params();
    private final Callback cb;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread th;
    private Handler h;
    private EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
    private EGLContext ctx;
    private EGLConfig cfg;
    private EGLSurface pbuf, win, enc;
    private EGLSurface hdmiSurf;
    private Surface hdmiHolder;
    private int winW, winH, encW, encH, hdmiW, hdmiH;
    private int oes, lutTex, fboTex, fbo, rawTex, rawFbo, mlTex, mlFbo, maskTex;
    private ByteBuffer mlPix;
    private boolean hasMask;
    private float portraitNow;
    /** A IA está ocupada com o quadro anterior: não lê outro. */
    public final java.util.concurrent.atomic.AtomicBoolean mlBusy = new java.util.concurrent.atomic.AtomicBoolean();
    private float lutSize = 2;
    private SurfaceTexture st;
    private final float[] stm = new float[16];
    // segunda câmera (DUAL): textura OES própria, desenhada como PiP sobre a principal
    private int oes2;
    private SurfaceTexture st2;
    private final float[] stm2 = new float[16];
    private volatile boolean frame2, pipReady;
    private Surface pipSurf;
    private Prog mon, clean;
    private int bgProg, bgPos, bgTex, bgScale, bgSampler, bgTexel;
    private FloatBuffer quad;
    private ByteBuffer pix, rawPix;
    private int frame, texW = 1920, texH = 1080;
    private volatile boolean released;
    private float dens = 3f;

    public GlRenderer(Callback c) { cb = c; }

    public void start(float density) {
        dens = density;
        th = new HandlerThread("gl", Process.THREAD_PRIORITY_DISPLAY);
        th.start();
        h = new Handler(th.getLooper());
        h.post(this::init);
    }

    public void setTexSize(int w, int hh) { texW = w; texH = hh; }

    /** Superfície/textura da segunda câmera (DUAL), criada no init do GL (pronta no onGlReady). */
    public SurfaceTexture pipTexture() { return st2; }
    public Surface pipSurface() { return pipSurf; }

    // ── ponte de brilho na troca de lente ──
    private volatile long bridgeEnd;
    private final float[] meanHist = new float[12];
    private final long[] meanAt = new long[12];
    private int meanIdx;
    private float bridgeRef = -1;
    private long tsBase = -1;

    /**
     * A câmera trocou de lente física: a nova chega com outro brilho e leva ~0,7 s para o AE assentar.
     * Por 1,3 s o GL compensa o ganho para manter o brilho de antes, soltando aos poucos.
     */
    public void bridge() {
        long now = android.os.SystemClock.uptimeMillis();
        float ref = -1;
        for (int i = 0; i < meanHist.length; i++) {
            long age = now - meanAt[i];
            if (meanAt[i] > 0 && age > 120 && age < 900 && meanHist[i] > 0) ref = ref < 0 ? meanHist[i] : Math.max(ref, 0) * 0.5f + meanHist[i] * 0.5f;
        }
        if (ref <= 0) return;
        bridgeRef = ref;
        bridgeEnd = now + 1300;
    }

    public void setWindow(Surface s, int w, int hh) {
        runSync(() -> {
            if (win != null) {
                EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);
                EGL14.eglDestroySurface(dpy, win);
                win = null;
            }
            if (s != null && s.isValid()) {
                win = EGL14.eglCreateWindowSurface(dpy, cfg, s, new int[]{EGL14.EGL_NONE}, 0);
                winW = w;
                winH = hh;
            }
        });
    }

    /** Segunda janela (HDMI/presentation): mesmo quadro do monitor, desenhado na tela externa. */
    public void setHdmiSurface(Surface s, int w, int hh) {
        runSync(() -> {
            if (hdmiSurf != null && hdmiSurf != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);
                EGL14.eglDestroySurface(dpy, hdmiSurf);
                hdmiSurf = null;
            }
            if (hdmiHolder != null) { hdmiHolder.release(); hdmiHolder = null; }
            if (s != null && s.isValid()) {
                hdmiHolder = s;
                hdmiSurf = EGL14.eglCreateWindowSurface(dpy, cfg, s, new int[]{EGL14.EGL_NONE}, 0);
                hdmiW = w;
                hdmiH = hh;
            }
        });
    }

    public void setEncoder(Surface s, int w, int hh) {
        runSync(() -> {
            if (enc != null) {
                EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);
                EGL14.eglDestroySurface(dpy, enc);
                enc = null;
            }
            if (s != null) {
                enc = EGL14.eglCreateWindowSurface(dpy, cfg, s, new int[]{EGL14.EGL_NONE}, 0);
                encW = w;
                encH = hh;
            }
        });
    }

    public void setLut(Lut l) {
        if (h == null) return;
        if (l == null) { p.lutOn = false; return; }
        ShortBuffer data = l.half();
        h.post(() -> {
            upload(l.n, data);
            p.lutOn = true;
        });
    }

    /** Máscara de pessoa (MS×MS, de cima para baixo, 0..255) no espaço do quadro inteiro. */
    public void setMask(byte[] m) {
        if (h == null || m == null || m.length != MS * MS) return;
        h.post(() -> {
            if (released || dpy == EGL14.EGL_NO_DISPLAY) return;
            ByteBuffer b = ByteBuffer.allocateDirect(MS * MS);
            for (int y = MS - 1; y >= 0; y--) b.put(m, y * MS, MS); // GL começa embaixo
            b.position(0);
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTex);
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, MS, MS, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, b);
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4);
            hasMask = true;
        });
    }

    public void clearMask() { if (h != null) h.post(() -> hasMask = false); }

    public void release() {
        released = true;
        runSync(() -> {
            if (dpy == EGL14.EGL_NO_DISPLAY) return;
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (win != null) EGL14.eglDestroySurface(dpy, win);
            if (enc != null) EGL14.eglDestroySurface(dpy, enc);
            if (pbuf != null) EGL14.eglDestroySurface(dpy, pbuf);
            if (st != null) st.release();
            EGL14.eglDestroyContext(dpy, ctx);
            EGL14.eglTerminate(dpy);
            dpy = EGL14.EGL_NO_DISPLAY;
        });
        th.quitSafely();
    }

    private void runSync(Runnable r) {
        if (h == null) return;
        if (Looper.myLooper() == h.getLooper()) { r.run(); return; }
        CountDownLatch l = new CountDownLatch(1);
        h.post(() -> {
            try { r.run(); } catch (Exception e) { Log.e(T, "sync", e); } finally { l.countDown(); }
        });
        try { l.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
    }

    private void init() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        EGL14.eglInitialize(dpy, v, 0, v, 1);
        EGLConfig[] cf = new EGLConfig[1];
        int[] n = new int[1];
        cfg = null;
        if (wantTenBit) {
            // HLG: tenta janela 10 bits (RGBA1010102 gravável); sem config utilizável volta pra 8 bits
            int[] a10 = {EGL14.EGL_RED_SIZE, 10, EGL14.EGL_GREEN_SIZE, 10, EGL14.EGL_BLUE_SIZE, 10, EGL14.EGL_ALPHA_SIZE, 2,
                    EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE};
            EGL14.eglChooseConfig(dpy, a10, 0, cf, 0, 1, n, 0);
            if (n[0] > 0) cfg = cf[0];
        }
        if (cfg == null) {
            int[] attr = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE};
            EGL14.eglChooseConfig(dpy, attr, 0, cf, 0, 1, n, 0);
            cfg = cf[0];
        }
        ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
        pbuf = EGL14.eglCreatePbufferSurface(dpy, cfg, new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);

        mon = new Prog(true);
        clean = new Prog(false);
        bgProg = link(VS_BG, FS_BG);
        bgPos = GLES30.glGetAttribLocation(bgProg, "aPos");
        bgTex = GLES30.glGetAttribLocation(bgProg, "aTex");
        bgScale = GLES30.glGetUniformLocation(bgProg, "uScale");
        bgSampler = GLES30.glGetUniformLocation(bgProg, "uBg");
        bgTexel = GLES30.glGetUniformLocation(bgProg, "uTexel");
        float[] q = {-1, -1, 0, 0, 1, -1, 1, 0, -1, 1, 0, 1, 1, 1, 1, 1};
        quad = ByteBuffer.allocateDirect(q.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(q).position(0);

        int[] t = new int[4];
        GLES30.glGenTextures(4, t, 0);
        oes = t[0];
        lutTex = t[1];
        fboTex = t[2];
        rawTex = t[3];
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        upload(2, Lut.identity(2).half());

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, AW, AH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        int[] f = new int[1];
        GLES30.glGenFramebuffers(1, f, 0);
        fbo = f[0];
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, fboTex, 0);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        pix = ByteBuffer.allocateDirect(AW * AH * 4).order(ByteOrder.nativeOrder());
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawTex);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, RW, RH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glGenFramebuffers(1, f, 0);
        rawFbo = f[0];
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, rawFbo);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, rawTex, 0);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        rawPix = ByteBuffer.allocateDirect(RW * RH * 4).order(ByteOrder.nativeOrder());
        // IA: quadro inteiro 320×180 (fonte do fundo desfocado e entrada dos modelos) + máscara R8
        int[] t2 = new int[2];
        GLES30.glGenTextures(2, t2, 0);
        mlTex = t2[0];
        maskTex = t2[1];
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mlTex);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, MW, MH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glGenFramebuffers(1, f, 0);
        mlFbo = f[0];
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mlFbo);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, mlTex, 0);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        mlPix = ByteBuffer.allocateDirect(MW * MH * 4).order(ByteOrder.nativeOrder());
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTex);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, MS, MS, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, null);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);

        // textura da segunda câmera (DUAL): mesma maquinaria da principal (uST + rotação)
        int[] tp = new int[1];
        GLES30.glGenTextures(1, tp, 0);
        oes2 = tp[0];
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes2);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        st2 = new SurfaceTexture(oes2);
        st2.setOnFrameAvailableListener(surf -> frame2 = true, h);
        pipSurf = new Surface(st2);

        st = new SurfaceTexture(oes);
        st.setOnFrameAvailableListener(this, h);
        SurfaceTexture out = st;
        ui.post(() -> cb.onGlReady(out));
    }

    private void upload(int n, ShortBuffer data) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 2);
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB16F, n, n, n, 0, GLES30.GL_RGB, GLES30.GL_HALF_FLOAT, data);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE);
        lutSize = n;
    }

    @Override public void onFrameAvailable(SurfaceTexture t) {
        if (released || dpy == EGL14.EGL_NO_DISPLAY) return;
        try {
            EGLSurface cur = win != null ? win : (enc != null ? enc : pbuf);
            EGL14.eglMakeCurrent(dpy, cur, cur, ctx);
            st.updateTexImage();
            st.getTransformMatrix(stm);
            if (frame2 && st2 != null) {
                try {
                    st2.updateTexImage();
                    st2.getTransformMatrix(stm2);
                    frame2 = false;
                    pipReady = true;
                } catch (Exception ignored) { }
            }
            long ts = st.getTimestamp();
            if (p.timeScale != 1f) { // câmera lenta: estica o relógio do arquivo
                if (tsBase < 0) tsBase = ts;
                ts = tsBase + (long) ((ts - tsBase) * p.timeScale);
            } else tsBase = -1;
            float monMix = p.lutOn ? p.lutMix : 0f;
            frame++;
            // recorte suavizado (mola criticamente amortecida, sem tremer)
            curS += (p.cropS - curS) * 0.06f;
            curX += (p.cropX - curX) * 0.06f;
            curY += (p.cropY - curY) * 0.06f;
            p.curS = curS; p.curX = curX; p.curY = curY;
            // câmera lenta gravando: o encoder recebe TODO quadro (120/240), a tela e as leituras só 1 a cada N
            // (a troca de buffer da janela espera o refresh do display e derrubava a gravação para ~40 qps)
            int every = p.timeScale > 1f ? Math.round(p.timeScale) : 1;
            boolean show = frame % every == 0;
            portraitNow = 0f;
            boolean wantPortrait = p.portrait > 0.01f && hasMask;
            if (show && (p.ml || wantPortrait)) mlPass(wantPortrait);
            // cena pequena, ANTES do look: mede a luz de verdade, serve de fundo desfocado e de análise
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
            GLES30.glViewport(0, 0, AW, AH);
            gainNow = 1f;
            desqNow = 1f;
            draw(clean, 0f, false, false, AW, AH);
            long nowMs = android.os.SystemClock.uptimeMillis();
            boolean bridging = nowMs < bridgeEnd;
            boolean full = p.analysis && frame % (3 * every) == 0;
            if (full || (bridging && show) || frame % (3 * every) == 0) {
                float m = analyze(full);
                if (!bridging) {
                    meanHist[meanIdx] = m;
                    meanAt[meanIdx] = nowMs;
                    meanIdx = (meanIdx + 1) % meanHist.length;
                } else if (m > 0.01f && bridgeRef > 0) {
                    float g = Math.max(0.5f, Math.min(2f, bridgeRef / m));
                    float left = (bridgeEnd - nowMs) / 1300f; // solta nos últimos 40%
                    float k = Math.min(1f, left / 0.4f);
                    gainTarget = 1f + (g - 1f) * k;
                }
            }
            if (!bridging) gainTarget = 1f;
            gain += (gainTarget - gain) * 0.6f;
            p.gain = gain;
            portraitNow = 0f;
            if (p.rawWanted && frame % 6 == 0) readRaw();
            if (win != null && show) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
                GLES30.glViewport(0, 0, winW, winH);
                GLES30.glClearColor(0f, 0f, 0f, 1f);
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
                if (p.backdrop) drawBackdrop();
                int bx = Math.round(p.boxL), bw = Math.round(p.boxR - p.boxL), bh = Math.round(p.boxB - p.boxT);
                int by = winH - Math.round(p.boxB);
                if (bw <= 0 || bh <= 0) { bx = 0; by = 0; bw = winW; bh = winH; }
                GLES30.glViewport(bx, by, bw, bh);
                GLES30.glEnable(GLES30.GL_BLEND);
                GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
                boxX = bx; boxY = by;
                gainNow = gain;
                desqNow = p.desqueeze;
                portraitNow = wantPortrait ? p.portrait : 0f;
                draw(mon, monMix, p.mirrorRecord, true, bw, bh);
                if (p.pipOn && pipReady) {
                    int pw = Math.round(bw * p.pipFw), ph = Math.round(bh * p.pipFh);
                    int px = bx + Math.round(bw * p.pipFx);
                    int pyt = Math.round(bh * p.pipFy);
                    drawPip(mon, monMix, true, px, by + bh - pyt - ph, pw, ph);
                    GLES30.glViewport(bx, by, bw, bh);
                }
                GLES30.glDisable(GLES30.GL_BLEND);
                EGL14.eglSwapBuffers(dpy, win);
                if (hdmiSurf != null && hdmiSurf != EGL14.EGL_NO_SURFACE && show) {
                    EGL14.eglMakeCurrent(dpy, hdmiSurf, hdmiSurf, ctx);
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
                    GLES30.glViewport(0, 0, hdmiW, hdmiH);
                    GLES30.glClearColor(0f, 0f, 0f, 1f);
                    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
                    gainNow = gain;
                    desqNow = p.desqueeze;
                    portraitNow = wantPortrait ? p.portrait : 0f;
                    draw(mon, monMix, p.mirrorRecord, true, hdmiW, hdmiH);
                    if (p.pipOn && pipReady) {
                        int pw = Math.round(hdmiW * p.pipFw), ph = Math.round(hdmiH * p.pipFh);
                        int px = Math.round(hdmiW * p.pipFx);
                        int pyt = Math.round(hdmiH * p.pipFy);
                        drawPip(mon, monMix, true, px, hdmiH - pyt - ph, pw, ph);
                    }
                    EGL14.eglSwapBuffers(dpy, hdmiSurf);
                    EGL14.eglMakeCurrent(dpy, win, win, ctx);
                }
            }
            if (enc != null) {
                EGL14.eglMakeCurrent(dpy, enc, enc, ctx);
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
                GLES30.glViewport(0, 0, encW, encH);
                gainNow = gain;
                desqNow = 1f;
                portraitNow = wantPortrait ? p.portrait : 0f;
                drawTex(clean, p.lutBaked ? monMix : 0f, p.mirrorRecord, p.lutBaked, encW, encH,
                        oes, stm, p.rotation + p.encRot, p.sensorOri, texW, texH, false);
                if (p.pipOn && pipReady) {
                    // PiP entra no MESMO arquivo: frações erguidas → buffer via hint inverso
                    float fx0 = p.pipFx, fy0 = p.pipFy, fx1 = fx0 + p.pipFw, fy1 = fy0 + p.pipFh;
                    float bx0, by0, bx1, by1;
                    switch (((p.encHint % 360) + 360) % 360) {
                        case 90: bx0 = fy0; by0 = 1 - fx1; bx1 = fy1; by1 = 1 - fx0; break;
                        case 180: bx0 = 1 - fx1; by0 = 1 - fy1; bx1 = 1 - fx0; by1 = 1 - fy0; break;
                        case 270: bx0 = 1 - fy1; by0 = fx0; bx1 = 1 - fy0; by1 = fx1; break;
                        default: bx0 = fx0; by0 = fy0; bx1 = fx1; by1 = fy1; break;
                    }
                    drawPip(clean, p.lutBaked ? monMix : 0f, p.lutBaked,
                            Math.round(bx0 * encW), Math.round((1 - by1) * encH),
                            Math.round((bx1 - bx0) * encW), Math.round((by1 - by0) * encH));
                }
                EGLExt.eglPresentationTimeANDROID(dpy, enc, ts);
                EGL14.eglSwapBuffers(dpy, enc);
            }
        } catch (Exception e) {
            Log.w(T, "frame", e);
        }
    }

    private int boxX, boxY;
    private float curS = 1f, curX, curY, gain = 1f, gainTarget = 1f, gainNow = 1f, desqNow = 1f;

    private void drawBackdrop() {
        GLES30.glUseProgram(bgProg);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex);
        GLES30.glUniform1i(bgSampler, 0);
        float as = winW / (float) Math.max(1, winH), at = AW / (float) AH;
        if (as > at) GLES30.glUniform2f(bgScale, 1f, at / as);
        else GLES30.glUniform2f(bgScale, as / at, 1f);
        GLES30.glUniform2f(bgTexel, 1f / AW, 1f / AH);
        quad.position(0);
        GLES30.glVertexAttribPointer(bgPos, 2, GLES30.GL_FLOAT, false, 16, quad);
        GLES30.glEnableVertexAttribArray(bgPos);
        quad.position(2);
        GLES30.glVertexAttribPointer(bgTex, 2, GLES30.GL_FLOAT, false, 16, quad);
        GLES30.glEnableVertexAttribArray(bgTex);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    private void draw(Prog pr, float mix, boolean mirror, boolean fx, float outW, float outH) {
        drawTex(pr, mix, mirror, fx, outW, outH, oes, stm, p.rotation, p.sensorOri, texW, texH, false);
    }

    private void drawTex(Prog pr, float mix, boolean mirror, boolean fx, float outW, float outH,
                         int tex, float[] stmArr, float rotDeg, int sensorOriP, int tw, int th, boolean coverFit) {
        GLES30.glUseProgram(pr.id);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
        GLES30.glUniform1i(pr.uTex, 0);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
        GLES30.glUniform1i(pr.uLut, 1);
        GLES30.glUniform1f(pr.uMix, mix);
        GLES30.glUniform1f(pr.uSize, lutSize);
        GLES30.glUniformMatrix4fv(pr.uST, 1, false, stmArr, 0);
        GLES30.glUniform1f(pr.uRot, (float) Math.toRadians(rotDeg));
        GLES30.glUniform1f(pr.uMirror, mirror ? 1f : 0f);
        float cs = Math.max(0.2f, Math.min(1f, 1f / curS));
        GLES30.glUniform4f(pr.uCrop, cs / desqNow, cs, curX, curY);
        GLES30.glUniform1f(pr.uGain, gainNow);
        GLES30.glUniform1f(pr.uHlg, pr.monitor && p.hlgPreview ? 1f : 0f);
        GLES30.glUniform1f(pr.uKnee, pr.monitor ? p.hlKnee : 0f);
        GLES30.glUniform1f(pr.uPortrait, portraitNow);
        // cada sampler na sua unidade SEMPRE: dois tipos (OES e 2D) na mesma unidade = desenho recusado (tela preta)
        GLES30.glUniform1i(pr.uMl, 2);
        GLES30.glUniform1i(pr.uMask, 3);
        if (portraitNow > 0f) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2);
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mlTex);
            GLES30.glUniform1i(pr.uMl, 2);
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3);
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTex);
            GLES30.glUniform1i(pr.uMask, 3);
            GLES30.glUniform2f(pr.uMlTexel, 1f / MW, 1f / MH);
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        }
        float fxMix = fx ? (p.lutOn ? p.lutMix : 0f) : 0f;
        GLES30.glUniform1f(pr.uVig, p.vig * fxMix);
        GLES30.glUniform1f(pr.uGrain, p.grain * fxMix);
        GLES30.glUniform1f(pr.uGrainSize, p.grainSize);
        GLES30.glUniform1f(pr.uAspect, outW / Math.max(1f, outH));
        // Cover-fit no monitor com o aspecto EFETIVO pós-rotação total (sensorOri − displayDeg):
        // rotação total em 90/270 troca os eixos (aspecto invertido). Sem isso o crop sai no eixo
        // errado e estica/espreme. Paisagem fica em identidade; encoder sempre 1,1.
        float covX = 1f, covY = 1f;
        if (pr.monitor || coverFit) {
            float effA = tw / (float) Math.max(1, th);
            int tot = ((sensorOriP + Math.round(rotDeg)) % 360 + 360) % 360;
            if (tot == 90 || tot == 270) effA = 1f / effA;
            float boxA = outW / Math.max(1f, outH);
            if (effA > boxA) covX = boxA / effA; else covY = effA / boxA;
            // uCover atua no espaço do buffer (st, pós-uST), transposto em 90/270:
            // sem trocar os eixos o crop sai no eixo errado e estica a imagem.
            if (tot == 90 || tot == 270) { float t2 = covX; covX = covY; covY = t2; }
        }
        GLES30.glUniform2f(pr.uCover, covX, covY);
        GLES30.glUniform1f(pr.uTime, (frame % 997) * 0.1373f);
        if (pr.monitor) {
            GLES30.glUniform4f(pr.uBox, boxX, boxY, outW, outH);
            GLES30.glUniform1f(pr.uRad, p.radius);
            GLES30.glUniform2f(pr.uTexel, 1.5f / Math.max(tw, th), 1.5f / Math.min(tw, th));
            GLES30.glUniform1f(pr.uZebra, p.zebra);
            GLES30.glUniform1f(pr.uPeak, p.peak ? 1f : 0f);
            GLES30.glUniform3f(pr.uPeakC, p.pr, p.pg, p.pb);
            GLES30.glUniform1f(pr.uFalse, p.falseColor ? 1f : 0f);
            GLES30.glUniform1f(pr.uDens, dens);
        }
        quad.position(0);
        GLES30.glVertexAttribPointer(pr.aPos, 2, GLES30.GL_FLOAT, false, 16, quad);
        GLES30.glEnableVertexAttribArray(pr.aPos);
        quad.position(2);
        GLES30.glVertexAttribPointer(pr.aTex, 2, GLES30.GL_FLOAT, false, 16, quad);
        GLES30.glEnableVertexAttribArray(pr.aTex);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    /** PiP da segunda câmera num retângulo (px do framebuffer, origem inferior-esquerda). */
    private void drawPip(Prog pr, float mix, boolean fx, int px, int pyB, int pw, int ph) {
        if (!p.pipOn || !pipReady || pw <= 0 || ph <= 0) return;
        GLES30.glViewport(px, pyB, pw, ph);
        int sx = boxX, sy = boxY;
        boxX = px; boxY = pyB;
        drawTex(pr, mix, p.pipMirror, fx, pw, ph, oes2, stm2, p.rotation, p.pipSensorOri, 1280, 720, true);
        boxX = sx; boxY = sy;
    }

    /** Quadro inteiro (sem recorte, sem ganho) em 320×180: fonte do fundo desfocado; a cada 3 quadros vai para a IA. */
    private void mlPass(boolean always) {
        boolean read = p.ml && frame % 3 == 0 && !mlBusy.get();
        if (!read && !always) return;
        float s0 = curS, x0 = curX, y0 = curY, g0 = gainNow, d0 = desqNow;
        curS = 1f; curX = 0f; curY = 0f; gainNow = 1f; desqNow = 1f;
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mlFbo);
        GLES30.glViewport(0, 0, MW, MH);
        draw(clean, 0f, false, false, MW, MH);
        curS = s0; curX = x0; curY = y0; gainNow = g0; desqNow = d0;
        if (read) {
            mlBusy.set(true);
            mlPix.clear();
            GLES30.glReadPixels(0, 0, MW, MH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, mlPix);
            java.nio.IntBuffer ib = mlPix.asIntBuffer();
            int[] out = new int[MW * MH];
            int[] row = new int[MW];
            for (int y = 0; y < MH; y++) {
                ib.position(y * MW);
                ib.get(row);
                int o = (MH - 1 - y) * MW;
                for (int x = 0; x < MW; x++) {
                    int v = row[x]; // bytes R,G,B,A em little-endian = 0xAABBGGRR
                    out[o + x] = 0xFF000000 | ((v & 0xFF) << 16) | (v & 0xFF00) | ((v >> 16) & 0xFF);
                }
            }
            try { cb.onMlFrame(out, MW, MH); } catch (Exception e) { mlBusy.set(false); Log.w(T, "ml", e); }
        }
    }

    private void readRaw() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, rawFbo);
        GLES30.glViewport(0, 0, RW, RH);
        draw(clean, 0f, false, false, RW, RH);
        rawPix.clear();
        GLES30.glReadPixels(0, 0, RW, RH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, rawPix);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
        int[] out = new int[RW * RH];
        for (int y = 0; y < RH; y++) {
            int row = (RH - 1 - y) * RW;
            for (int x = 0; x < RW; x++) {
                int i = (y * RW + x) * 4;
                out[row + x] = 0xFF000000 | ((rawPix.get(i) & 255) << 16) | ((rawPix.get(i + 1) & 255) << 8) | (rawPix.get(i + 2) & 255);
            }
        }
        ui.post(() -> cb.onRawFrame(out, RW, RH));
    }

    /** Lê a cena pequena; publica a análise completa só quando pedida. Devolve a luma média (0..1). */
    private float analyze(boolean publish) {
        pix.clear();
        GLES30.glReadPixels(0, 0, AW, AH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pix);
        if (!publish) {
            long sum = 0;
            for (int y = 0; y < AH; y += 2)
                for (int x = 0; x < AW; x += 2) {
                    int i = (y * AW + x) * 4;
                    sum += (54 * (pix.get(i) & 255) + 183 * (pix.get(i + 1) & 255) + 19 * (pix.get(i + 2) & 255)) >> 8;
                }
            return sum / (255f * (AW / 2) * (AH / 2));
        }
        Analysis a = new Analysis();
        long sum = 0, sr = 0, sg = 0, sb = 0, sq = 0;
        int clip = 0, crush = 0, top = 0, topB = 0, grn = 0, skin = 0;
        for (int y = 0; y < AH; y++) {
            boolean upper = y >= AH * 2 / 3; // glReadPixels começa embaixo: o terço de cima da imagem
            for (int x = 0; x < AW; x++) {
                int i = (y * AW + x) * 4;
                int r = pix.get(i) & 255, g = pix.get(i + 1) & 255, b = pix.get(i + 2) & 255;
                int l = (54 * r + 183 * g + 19 * b) >> 8;
                a.hist[l >> 2]++;
                a.hr[r >> 2]++; a.hg[g >> 2]++; a.hb[b >> 2]++;
                a.wave[x * WR + (l * (WR - 1) / 255)]++;
                // vectorscope: Cb/Cr (BT.709) em 64×64, centro = neutro
                int cb = (int) (-0.1146f * r - 0.3854f * g + 0.5f * b), cr = (int) (0.5f * r - 0.4542f * g - 0.0458f * b);
                int vx = Math.max(0, Math.min(63, 32 + cb * 32 / 128)), vy = Math.max(0, Math.min(63, 32 - cr * 32 / 128));
                a.vec[vy * 64 + vx]++;
                sum += l; sq += (long) l * l;
                sr += r; sg += g; sb += b;
                if (l >= 250) clip++;
                if (l <= 4) crush++;
                if (upper) { top++; if (b > r + 18 && b > g + 6 && l > 90) topB++; }
                if (g > r + 12 && g > b + 12) grn++;
                // tom de pele: matiz entre vermelho e amarelo, saturação moderada
                if (r > 70 && r > g && g > b && r - b > 25 && r - b < 130 && (r - g) < 70) skin++;
            }
        }
        int hm = 1, wm = 1, rm = 1, vm = 1;
        for (int i = 1; i < 63; i++) { hm = Math.max(hm, a.hist[i]); rm = Math.max(rm, Math.max(a.hr[i], Math.max(a.hg[i], a.hb[i]))); }
        for (int v : a.wave) wm = Math.max(wm, v);
        for (int i = 0; i < a.vec.length; i++) if (i != 32 * 64 + 32) vm = Math.max(vm, a.vec[i]);
        a.histMax = hm;
        a.waveMax = wm;
        a.rgbMax = rm;
        a.vecMax = vm;
        float total = AW * AH;
        a.mean = sum / (255f * total);
        a.clip = clip / total;
        a.crush = crush / total;
        a.mr = sr / (255f * total); a.mg = sg / (255f * total); a.mb = sb / (255f * total);
        a.topBlue = top == 0 ? 0 : topB / (float) top;
        a.green = grn / total;
        a.skin = skin / total;
        double var = sq / (double) total - Math.pow(sum / (double) total, 2);
        a.contrast = (float) (Math.sqrt(Math.max(0, var)) / 255.0);
        ui.post(() -> cb.onAnalysis(a));
        return a.mean;
    }

    // ── shaders ──

    /** Vinheta e grão: os mesmos na câmera e no Estúdio (grão em unidades da imagem, não de pixels). */
    public static final String FX_GLSL =
            "float hash12(vec2 p){ vec3 q = fract(vec3(p.xyx) * 0.1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z); }\n" +
            "vec3 fx(vec3 c, vec2 uv, float vig, float grain, float gsize, float aspect, float t){\n" +
            "  if (vig != 0.0) {\n" +
            "    vec2 q = (uv - 0.5) * vec2(aspect, 1.0);\n" +
            "    float d = length(q) / length(vec2(aspect, 1.0) * 0.5);\n" +
            "    float k = smoothstep(0.42, 1.12, d);\n" +
            "    c = vig < 0.0 ? c * (1.0 + k * vig * 0.85) : mix(c, vec3(1.0), k * vig * 0.6);\n" +
            "  }\n" +
            "  if (grain > 0.0) {\n" +
            "    float cells = 1500.0 / (0.5 + gsize / 25.0);\n" +
            "    vec2 cell = floor(uv * vec2(cells, cells / aspect));\n" +
            "    float n = hash12(cell + t * 37.0) + hash12(cell * 1.7 + t * 11.0) - 1.0;\n" +
            "    float y = dot(c, vec3(0.2126, 0.7152, 0.0722));\n" +
            "    float w = 1.0 - pow(abs(2.0 * y - 1.0), 2.0);\n" +
            "    c += n * grain * 0.14 * (0.35 + 0.65 * w);\n" +
            "  }\n" +
            "  return clamp(c, 0.0, 1.0);\n" +
            "}\n";

    private static final String VS =
            "#version 300 es\n" +
            "in vec4 aPos; in vec2 aTex;\n" +
            "uniform mat4 uST; uniform float uRot; uniform float uMirror; uniform vec4 uCrop; uniform vec2 uCover;\n" +
            "out vec2 vTex; out vec2 vUv; out vec2 vFull;\n" +
            "void main(){\n" +
            "  gl_Position = aPos;\n" +
            "  vUv = aTex;\n" +
            "  vec2 t = (aTex - 0.5) * uCrop.xy + 0.5 + uCrop.zw;\n" +
            "  if (uMirror > 0.5) t.x = 1.0 - t.x;\n" +
            "  vFull = t;\n" +
            "  t -= 0.5;\n" +
            "  float c = cos(uRot), s = sin(uRot);\n" +
            "  t = vec2(c*t.x - s*t.y, s*t.x + c*t.y) + 0.5;\n" +
            "  vec2 st = (uST * vec4(t, 0.0, 1.0)).xy;\n" +
            "  vTex = (st - 0.5) * uCover + 0.5;\n" +
            "}\n";

    private static final String FS_HEAD =
            "#version 300 es\n" +
            "#extension GL_OES_EGL_image_external_essl3 : require\n";

    private static final String FS_BODY =
            "precision highp float;\n" +
            "precision highp sampler3D;\n" +
            "uniform samplerExternalOES uTex;\n" +
            "uniform sampler3D uLut;\n" +
            "uniform float uMix; uniform float uSize; uniform float uHlg;\n" +
            "uniform vec2 uTexel; uniform float uZebra; uniform float uPeak; uniform vec3 uPeakC; uniform float uFalse; uniform float uDens;\n" +
            "uniform float uVig; uniform float uGrain; uniform float uGrainSize; uniform float uAspect; uniform float uTime;\n" +
            "uniform vec4 uBox; uniform float uRad; uniform float uGain; uniform float uKnee;\n" +
            "uniform float uPortrait; uniform sampler2D uMl; uniform sampler2D uMask; uniform vec2 uMlTexel;\n" +
            "in vec2 vTex; in vec2 vUv; in vec2 vFull; out vec4 o;\n" +
            FX_GLSL +
            "vec3 hlgTo709(vec3 c){\n" +
            "  vec3 lo = c * c / 3.0;\n" +
            "  vec3 hi = (exp((c - 0.55991073) / 0.17883277) + 0.28466892) / 12.0;\n" +
            "  vec3 lin = mix(lo, hi, step(vec3(0.5), c));\n" +
            "  mat3 m = mat3(1.6605, -0.1246, -0.0182, -0.5876, 1.1329, -0.1206, -0.0734, -0.0083, 1.1388);\n" +
            "  vec3 g = max(m * lin, 0.0);\n" +
            "  vec3 olo = g * 4.5;\n" +
            "  vec3 ohi = 1.099 * pow(g, vec3(0.45)) - 0.099;\n" +
            "  return mix(olo, ohi, step(vec3(0.018), g));\n" +
            "}\n" +
            "float luma(vec3 c){ return dot(c, vec3(0.2126, 0.7152, 0.0722)); }\n" +
            "vec3 lut(vec3 c){ return texture(uLut, clamp(c, 0.0, 1.0) * ((uSize - 1.0) / uSize) + 0.5 / uSize).rgb; }\n" +
            "vec3 fc(float y){\n" +
            "  if (y < 0.02) return vec3(0.45, 0.0, 0.75);\n" +
            "  if (y < 0.10) return vec3(0.10, 0.35, 1.0);\n" +
            "  if (y > 0.38 && y < 0.48) return vec3(0.25, 0.80, 0.25);\n" +
            "  if (y > 0.52 && y < 0.60) return vec3(1.0, 0.55, 0.70);\n" +
            "  if (y > 0.98) return vec3(1.0, 0.10, 0.10);\n" +
            "  if (y > 0.90) return vec3(1.0, 0.85, 0.0);\n" +
            "  return vec3(y * 0.85);\n" +
            "}\n" +
            "float L(vec2 d){ return luma(texture(uTex, vTex + d).rgb); }\n" +
            "void main(){\n" +
            "  vec3 c = texture(uTex, vTex).rgb;\n" +
            "  if (uPortrait > 0.0) {\n" +
            "    float m = smoothstep(0.30, 0.70, texture(uMask, vFull).r);\n" +
            "    if (m < 0.999) {\n" +
            "      float r = 1.2 + 3.3 * uPortrait;\n" +
            "      vec3 b = texture(uMl, vFull).rgb; float w = 1.0;\n" +
            "      for (int k = 0; k < 18; k++) {\n" +
            "        float ring = float(k / 6 + 1) / 3.0;\n" +
            "        float a = float(k) * 1.0472 + float(k / 6) * 0.5236;\n" +
            "        vec3 sm = texture(uMl, vFull + vec2(cos(a), sin(a)) * ring * r * uMlTexel).rgb;\n" +
            "        float lw = dot(sm, vec3(0.3333)); float wk = 1.0 + 2.5 * lw * lw;\n" +
            "        b += sm * wk; w += wk;\n" +
            "      }\n" +
            "      c = mix(b / w, c, m);\n" +
            "    }\n" +
            "  }\n" +
            "  if (uHlg > 0.5) c = hlgTo709(c);\n" +
            "  c = min(c * uGain, vec3(1.0));\n" +
            "  if (uKnee > 0.001) { vec3 kt = smoothstep(vec3(0.72), vec3(1.0), c); c = max(c - kt * kt * max(c - 0.72, 0.0) * 0.6 * uKnee, vec3(0.0)); }\n" +
            "  if (uMix > 0.001) c = mix(c, lut(c), uMix);\n" +
            "  c = fx(c, vUv, uVig, uGrain, uGrainSize, uAspect, uTime);\n" +
            "  float alpha = 1.0;\n" +
            "#ifdef MONITOR\n" +
            "  float y = luma(c);\n" +
            "  if (uFalse > 0.5) c = fc(y);\n" +
            "  if (uPeak > 0.5) {\n" +
            "    vec2 d = uTexel;\n" +
            "    float a = L(vec2(-d.x, -d.y)), b = L(vec2(0.0, -d.y)), e = L(vec2(d.x, -d.y));\n" +
            "    float f = L(vec2(-d.x, 0.0)), g = L(vec2(d.x, 0.0));\n" +
            "    float h = L(vec2(-d.x, d.y)), i = L(vec2(0.0, d.y)), j = L(vec2(d.x, d.y));\n" +
            "    float gx = (e + 2.0*g + j) - (a + 2.0*f + h);\n" +
            "    float gy = (h + 2.0*i + j) - (a + 2.0*b + e);\n" +
            "    float m = sqrt(gx*gx + gy*gy);\n" +
            "    c = mix(c, uPeakC, smoothstep(0.22, 0.40, m));\n" +
            "  }\n" +
            "  if (uZebra > 0.0 && y >= uZebra) {\n" +
            "    float s = mod(floor((gl_FragCoord.x + gl_FragCoord.y) / (5.0 * uDens)), 2.0);\n" +
            "    c = s < 1.0 ? vec3(0.96) : c * 0.35;\n" +
            "  }\n" +
            "  vec2 pp = gl_FragCoord.xy - uBox.xy; vec2 hs = uBox.zw * 0.5;\n" +
            "  vec2 dd = abs(pp - hs) - (hs - vec2(uRad));\n" +
            "  float sd = length(max(dd, 0.0)) + min(max(dd.x, dd.y), 0.0) - uRad;\n" +
            "  alpha = clamp(0.5 - sd, 0.0, 1.0);\n" +
            "#endif\n" +
            "  o = vec4(c, alpha);\n" +
            "}\n";

    private static final String VS_BG =
            "#version 300 es\n" +
            "in vec4 aPos; in vec2 aTex; uniform vec2 uScale; out vec2 vTex;\n" +
            "void main(){ gl_Position = aPos; vTex = (aTex - 0.5) * uScale + 0.5; }\n";

    private static final String FS_BG =
            "#version 300 es\n" +
            "precision mediump float;\n" +
            "uniform sampler2D uBg; uniform vec2 uTexel; in vec2 vTex; out vec4 o;\n" +
            "void main(){\n" +
            "  vec3 c = vec3(0.0); float w = 0.0;\n" +
            "  for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) {\n" +
            "    float k = exp(-float(x*x + y*y) / 4.5);\n" +
            "    c += texture(uBg, vTex + vec2(float(x), float(y)) * uTexel * 2.2).rgb * k; w += k;\n" +
            "  }\n" +
            "  c /= w;\n" +
            "  float l = dot(c, vec3(0.2126, 0.7152, 0.0722));\n" +
            "  c = mix(vec3(l), c, 0.75) * 0.34;\n" +
            "  vec2 q = vTex - 0.5; c *= 1.0 - dot(q, q) * 1.1;\n" +
            "  o = vec4(c, 1.0);\n" +
            "}\n";

    private static final class Prog {
        final boolean monitor;
        final int id, aPos, aTex, uST, uRot, uMirror, uTex, uLut, uMix, uSize, uTexel, uZebra, uPeak, uPeakC, uFalse, uDens;
        final int uVig, uGrain, uGrainSize, uAspect, uTime, uBox, uRad, uCrop, uGain, uPortrait, uMl, uMask, uMlTexel, uHlg, uCover, uKnee;

        Prog(boolean monitor) {
            this.monitor = monitor;
            id = link(VS, FS_HEAD + (monitor ? "#define MONITOR\n" : "") + FS_BODY);
            aPos = GLES30.glGetAttribLocation(id, "aPos");
            aTex = GLES30.glGetAttribLocation(id, "aTex");
            uST = GLES30.glGetUniformLocation(id, "uST");
            uRot = GLES30.glGetUniformLocation(id, "uRot");
            uMirror = GLES30.glGetUniformLocation(id, "uMirror");
            uTex = GLES30.glGetUniformLocation(id, "uTex");
            uLut = GLES30.glGetUniformLocation(id, "uLut");
            uMix = GLES30.glGetUniformLocation(id, "uMix");
            uSize = GLES30.glGetUniformLocation(id, "uSize");
            uTexel = GLES30.glGetUniformLocation(id, "uTexel");
            uZebra = GLES30.glGetUniformLocation(id, "uZebra");
            uPeak = GLES30.glGetUniformLocation(id, "uPeak");
            uPeakC = GLES30.glGetUniformLocation(id, "uPeakC");
            uFalse = GLES30.glGetUniformLocation(id, "uFalse");
            uDens = GLES30.glGetUniformLocation(id, "uDens");
            uVig = GLES30.glGetUniformLocation(id, "uVig");
            uGrain = GLES30.glGetUniformLocation(id, "uGrain");
            uGrainSize = GLES30.glGetUniformLocation(id, "uGrainSize");
            uAspect = GLES30.glGetUniformLocation(id, "uAspect");
            uTime = GLES30.glGetUniformLocation(id, "uTime");
            uBox = GLES30.glGetUniformLocation(id, "uBox");
            uRad = GLES30.glGetUniformLocation(id, "uRad");
            uCrop = GLES30.glGetUniformLocation(id, "uCrop");
            uGain = GLES30.glGetUniformLocation(id, "uGain");
            uPortrait = GLES30.glGetUniformLocation(id, "uPortrait");
            uMl = GLES30.glGetUniformLocation(id, "uMl");
            uMask = GLES30.glGetUniformLocation(id, "uMask");
            uMlTexel = GLES30.glGetUniformLocation(id, "uMlTexel");
            uHlg = GLES30.glGetUniformLocation(id, "uHlg");
            uCover = GLES30.glGetUniformLocation(id, "uCover");
            uKnee = GLES30.glGetUniformLocation(id, "uKnee");
        }
    }

    private static int compile(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES30.glGetShaderInfoLog(s);
            GLES30.glDeleteShader(s);
            throw new RuntimeException("shader: " + log);
        }
        return s;
    }

    public static int link(String vs, String fs) {
        int p = GLES30.glCreateProgram();
        GLES30.glAttachShader(p, compile(GLES30.GL_VERTEX_SHADER, vs));
        GLES30.glAttachShader(p, compile(GLES30.GL_FRAGMENT_SHADER, fs));
        GLES30.glLinkProgram(p);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("link: " + GLES30.glGetProgramInfoLog(p));
        return p;
    }
}
