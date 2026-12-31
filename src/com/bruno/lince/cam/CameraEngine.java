package com.bruno.lince.cam;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.DngCreator;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.ColorSpaceTransform;
import android.hardware.camera2.params.DynamicRangeProfiles;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.ExifInterface;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import com.bruno.lince.MediaSaver;
import com.bruno.lince.Settings;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Camera2: sessão, pedidos com o manual aplicado, foto JPEG/RAW, foco por toque e prioridade de ISO/obturador. */
public final class CameraEngine {
    private static final String T = "LinceCam";

    public interface Listener {
        void onSessionReady();
        void onLive(Live l);
        void onPhotoSaved(Uri uri, String mime);
        void onNotice(String msg);
        /** Rostos em coordenadas normalizadas da prévia (sem recorte): x0,y0,x1,y1,confiança por rosto. */
        default void onFaces(float[] f, int n) { }
    }

    /** Recebe os quadros RAW10 do vídeo RAW (precisa fechar a Image) e os metadados de cada quadro. */
    public interface RawSink {
        void onImage(Image img);
        void onResult(long ts, int iso, long exp, float[] neutral);
    }

    private static final CaptureRequest.Key<Integer> LIVE_HDR = new CaptureRequest.Key<>("samsung.android.control.liveHdrMode", Integer.class);
    private static final CaptureRequest.Key<Integer> AI_DENOISER = new CaptureRequest.Key<>("samsung.android.control.enableAIDenoiser", Integer.class);
    private ImageReader raw10R;
    private volatile RawSink rawSink;
    private String lastPhys;
    /** Chamado na thread da câmera quando a lente física muda (o GL faz a ponte de brilho). */
    public volatile Runnable onLensSwitch;
    private volatile MeteringRectangle[] faceRegions;
    private long lastFaceRepeat;
    private boolean hdrRefused, aiDenRefused;
    /** Zona ultra-wide (zoom < 0.9): sessão sem streams da principal (JPEG 50 MP/RAW travam a física). */
    private boolean uwZone, uwFallback;

    /** O que a câmera está fazendo agora (para os chips mostrarem os valores do automático). */
    public static final class Live {
        public int iso;
        public long exp;
        public float focus;
        public int af;
        public boolean auto;
        public float zoom = 1f;
    }

    private final Context ctx;
    private final Settings s;
    private final Listener L;
    private final CameraManager cm;
    private final HandlerThread th = new HandlerThread("cam");
    private final Handler h;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Map<String, CamInfo> infos = new HashMap<>();

    private CameraDevice dev;
    private CameraCaptureSession session;
    private CamInfo info;
    private Surface glSurface;
    private SurfaceTexture st;
    private int texW = 1920, texH = 1080;
    private Surface enc;
    private boolean photo;
    private Runnable onReady;
    private ImageReader jpegR, rawR;
    private boolean rawRefused;

    private volatile int lastIso = 100;
    private volatile long lastExp = 16_666_666L;
    private volatile int resIso = 100;          // ISO/obturador que a câmera de fato aplicou (último resultado)
    private volatile long resExp = 16_666_666L;
    private long lastSemiChange;                // quando o laço de prioridade mexeu pela última vez
    private long faceSeen, faceLost;            // estabilidade do rosto antes de medir por ele
    private volatile ColorSpaceTransform lastCct;
    private double semiIso = 100, semiExp = 16_666_666;
    private MeteringRectangle[] regions;
    private volatile int jpegOri, displayDeg = 90;
    private final ArrayDeque<TotalCaptureResult> stills = new ArrayDeque<>();
    private final ArrayDeque<Image> raws = new ArrayDeque<>();
    private int frames;
    private long lastLimitNotice;
    private final Runnable repeatR = this::repeat;

    public CameraEngine(Context c, Settings settings, Listener l) {
        ctx = c.getApplicationContext();
        s = settings;
        L = l;
        cm = c.getSystemService(CameraManager.class);
        th.start();
        h = new Handler(th.getLooper());
    }

    public void setSurfaceTexture(SurfaceTexture t) {
        st = t;
        glSurface = new Surface(t);
    }

    public void setJpegOrientation(int deg) { jpegOri = deg; }

    /** Revela o JPEG antes de salvar (look gravado na foto). Roda na thread de E/S; null = salva como veio. */
    public interface JpegFilter { byte[] apply(byte[] jpeg) throws Exception; }

    public volatile JpegFilter jpegFilter;
    public void setDisplayDeg(int deg) { displayDeg = deg; }
    public int lastIso() { return lastIso; }
    public CamInfo info() { return info; }
    public void setRawSink(RawSink k) { rawSink = k; }
    public boolean rawReady() { return raw10R != null; }
    public long lastExp() { return lastExp; }

    /** Características da câmera traseira (lógica, com todas as lentes) ou frontal. */
    public CamInfo probe(boolean front) {
        try {
            String best = null;
            for (String id : cm.getCameraIdList()) {
                Integer f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                boolean isFront = f != null && f == CameraMetadata.LENS_FACING_FRONT;
                if (isFront == front) { best = id; break; }
            }
            if (best == null) return null;
            CamInfo ci = infos.get(best);
            if (ci == null) { ci = new CamInfo(cm, best); infos.put(best, ci); }
            return ci;
        } catch (Exception e) {
            Log.e(T, "probe", e);
            return null;
        }
    }

    @SuppressLint("MissingPermission")
    public void open(CamInfo ci, int w, int hh, boolean photoMode) {
        h.post(() -> {
            closeInternal();
            info = ci;
            texW = w;
            texH = hh;
            photo = photoMode;
            enc = null;
            rawRefused = false;
            regions = null;
            try {
                cm.openCamera(ci.id, devCb, h);
            } catch (Exception e) {
                Log.e(T, "open", e);
                notice("Não foi possível abrir a câmera: " + e.getMessage());
            }
        });
    }

    /** Refaz a sessão (mudou formato, modo ou entrou/saiu o encoder direto do HLG). */
    public void reconfigure(int w, int hh, boolean photoMode, Surface encoder, Runnable ready) {
        h.post(() -> {
            texW = w;
            texH = hh;
            photo = photoMode;
            enc = encoder;
            onReady = ready;
            if (dev != null) createSession();
            else if (ready != null) { onReady = null; ui.post(ready); }
        });
    }

    public void close() { h.post(this::closeInternal); }

    public void release() {
        h.post(() -> {
            closeInternal();
            th.quitSafely();
        });
        io.shutdown();
    }

    /** Recria a sessão com os streams do conjunto atual (ex.: entrar/sair da zona ultra-wide). */
    public void restartSession() {
        h.post(() -> {
            if (dev != null) createSession();
        });
    }

    /** Reaplica os ajustes no pedido repetido (várias chamadas seguidas viram uma). */
    public void update() {
        h.removeCallbacks(repeatR);
        h.post(repeatR);
    }

    private final CameraDevice.StateCallback devCb = new CameraDevice.StateCallback() {
        @Override public void onOpened(CameraDevice d) {
            dev = d;
            createSession();
        }

        @Override public void onDisconnected(CameraDevice d) {
            d.close();
            if (dev == d) { dev = null; session = null; }
            notice("A câmera foi tomada por outro app");
        }

        @Override public void onError(CameraDevice d, int e) {
            d.close();
            if (dev == d) { dev = null; session = null; }
            notice("Erro na câmera (" + e + ") · feche e abra o app");
        }
    };

    private void createSession() {
        if (dev == null || glSurface == null) return;
        if (session != null) {
            try { session.close(); } catch (Exception ignored) { }
            session = null;
        }
        closeReaders();
        st.setDefaultBufferSize(texW, texH);
        List<OutputConfiguration> outs = new ArrayList<>();
        OutputConfiguration g = new OutputConfiguration(glSurface);
        // HLG: a prévia recebe o sinal 10 bits e o shader converte HLG→709 no monitor;
        // nos outros perfis a prévia segue SDR como sempre foi.
        boolean hlgPrev = s.profile == Settings.P_HLG && !photo && !(s.slowMo && info.slowSize != null);
        g.setDynamicRangeProfile(hlgPrev ? DynamicRangeProfiles.HLG10 : DynamicRangeProfiles.STANDARD);
        outs.add(g);
        boolean slow = !photo && s.slowMo && info.slowSize != null;
        if (enc != null) {
            OutputConfiguration e = new OutputConfiguration(enc);
            if (info.hlg && !slow) e.setDynamicRangeProfile(DynamicRangeProfiles.HLG10); // câmera lenta direta é SDR
            outs.add(e);
        }
        sessHs = slow;
        sessFps = slow ? (s.slowFps == 240 && info.slow240 ? 240 : 120) : 0;
        if (!info.front && s.zoom >= 0.9f) uwFallback = false;
        uwZone = !info.front && s.zoom < 0.9f && !uwFallback;
        if (!photo && !slow && !uwZone && s.rawVideo && info.raw10 != null) {
            raw10R = ImageReader.newInstance(info.raw10.getWidth(), info.raw10.getHeight(), ImageFormat.RAW10, 8);
            raw10R.setOnImageAvailableListener(rd -> {
                Image im = rd.acquireNextImage();
                if (im == null) return;
                RawSink k = rawSink;
                if (k != null) k.onImage(im);
                else im.close();
            }, h);
            outs.add(new OutputConfiguration(raw10R.getSurface()));
        }
        if (photo) {
            Size js = uwZone ? info.jpegSmall() : info.jpeg;
            jpegR = ImageReader.newInstance(js.getWidth(), js.getHeight(), ImageFormat.JPEG, 3);
            jpegR.setOnImageAvailableListener(this::onJpeg, h);
            outs.add(new OutputConfiguration(jpegR.getSurface()));
            if (!uwZone && s.raw && info.raw && info.rawSize != null && !rawRefused) {
                rawR = ImageReader.newInstance(info.rawSize.getWidth(), info.rawSize.getHeight(), ImageFormat.RAW_SENSOR, 3);
                rawR.setOnImageAvailableListener(this::onRaw, h);
                outs.add(new OutputConfiguration(rawR.getSurface()));
            }
        }
        try {
            SessionConfiguration sc = new SessionConfiguration(slow ? SessionConfiguration.SESSION_HIGH_SPEED : SessionConfiguration.SESSION_REGULAR, outs, h::post, sessCb);
            CaptureRequest.Builder sp = dev.createCaptureRequest(photo ? CameraDevice.TEMPLATE_PREVIEW : CameraDevice.TEMPLATE_RECORD);
            sp.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, photo ? new Range<>(15, 30) : new Range<>(fpsNow(), fpsNow()));
            sc.setSessionParameters(sp.build());
            dev.createCaptureSession(sc);
        } catch (Exception e) {
            Log.e(T, "session", e);
            notice("Não foi possível configurar a câmera: " + e.getMessage());
        }
    }

    private final CameraCaptureSession.StateCallback sessCb = new CameraCaptureSession.StateCallback() {
        @Override public void onConfigured(CameraCaptureSession cs) {
            if (dev == null) { cs.close(); return; }
            session = cs;
            repeat();
            Runnable r = onReady;
            onReady = null;
            if (r != null) ui.post(r);
            ui.post(L::onSessionReady);
        }

        @Override public void onConfigureFailed(CameraCaptureSession cs) {
            if (uwZone && !uwFallback) {
                uwFallback = true;
                notice("Ultra-wide indisponível neste formato — usando a câmera principal");
                createSession();
                return;
            }
            if (rawR != null && !rawRefused) {
                rawRefused = true;
                notice("RAW desligado: o aparelho não aceitou RAW junto deste formato");
                createSession();
                return;
            }
            notice("O aparelho recusou este formato");
            Runnable r = onReady;
            onReady = null;
            if (r != null) ui.post(r);
        }
    };

    /** fps da sessão: o do formato, 30 no RAW (limite do sensor) ou o da câmera lenta. */
    /** Sessão de alta velocidade: o fps é o dela até a próxima sessão (pedido fora da faixa = Camera2 recusa e a prévia para). */
    private volatile boolean sessHs;
    private volatile int sessFps;

    private int fpsNow() {
        if (sessHs && sessFps > 0) return sessFps;
        if (photo) return 30;
        if (s.slowMo && info != null && info.slowSize != null) return s.slowFps == 240 && info.slow240 ? 240 : 120;
        if (s.rawVideo && raw10R != null) return Math.min(s.fps, 30);
        return s.fps;
    }

    private void repeat() {
        if (dev == null || session == null) return;
        try {
            CaptureRequest.Builder b = dev.createCaptureRequest(photo ? CameraDevice.TEMPLATE_PREVIEW : CameraDevice.TEMPLATE_RECORD);
            b.addTarget(glSurface);
            if (enc != null) b.addTarget(enc);
            if (raw10R != null) b.addTarget(raw10R.getSurface());
            apply(b, false);
            // alta velocidade exige a faixa de fps da sessão em TODO pedido (também com exposição manual)
            if (sessHs && sessFps > 0) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(sessFps, sessFps));
            if (session instanceof android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession) {
                android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession hs = (android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession) session;
                hs.setRepeatingBurst(hs.createHighSpeedRequestList(b.build()), repCb, h);
                return;
            }
            session.setRepeatingRequest(b.build(), repCb, h);
        } catch (Exception e) {
            Log.w(T, "repeat", e);
        }
    }

    private void apply(CaptureRequest.Builder b, boolean still) {
        CamInfo ci = info;
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
        int fps = fpsNow();
        long frameNs = 1_000_000_000L / fps;
        boolean manualExp = ci.manual && (s.mIso || s.mShutter);
        if (!manualExp) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, photo ? new Range<>(15, 30) : new Range<>(fps, fps));
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clamp(s.ev, ci.evRange.getLower(), ci.evRange.getUpper()));
            b.set(CaptureRequest.CONTROL_AE_LOCK, s.aeLock);
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
            int iso = s.mIso ? s.iso : (int) Math.round(semiIso);
            long exp = s.mShutter ? s.exposureNs(photo) : (long) semiExp;
            long maxExp = photo ? ci.exp.getUpper() : frameNs;
            exp = Math.max(ci.exp.getLower(), Math.min(exp, maxExp));
            b.set(CaptureRequest.SENSOR_SENSITIVITY, clamp(iso, ci.iso.getLower(), ci.iso.getUpper()));
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp);
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, photo ? Math.max(exp, 33_333_333L) : frameNs);
        }
        b.set(CaptureRequest.FLASH_MODE, s.torch && ci.flash ? CameraMetadata.FLASH_MODE_TORCH : CameraMetadata.FLASH_MODE_OFF);

        if (ci.minFocus > 0 && s.mFocus) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF);
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE, s.focus * ci.minFocus);
        } else if (ci.minFocus > 0) {
            b.set(CaptureRequest.CONTROL_AF_MODE, photo ? CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE : CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
            MeteringRectangle[] rg = regions != null ? regions : (s.aiFace ? faceRegions : null);
            if (rg != null) {
                b.set(CaptureRequest.CONTROL_AF_REGIONS, rg);
                b.set(CaptureRequest.CONTROL_AE_REGIONS, rg);
            }
        }

        ColorSpaceTransform cct = lastCct;
        if (s.mWb && cct != null) {
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF);
            b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
            b.set(CaptureRequest.COLOR_CORRECTION_GAINS, ColorMath.wbGains(ci, s.kelvin, s.tint));
            b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, cct);
        } else {
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO);
        }

        b.set(CaptureRequest.CONTROL_ZOOM_RATIO, Math.max(ci.zoom.getLower(), Math.min(s.zoom, ci.zoom.getUpper())));
        if (ci.faceMode > 0) b.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, ci.faceMode);
        // HDR de vídeo da Samsung (modo 4): medido no S24U, corta o estourado de 7,7% para 2% sem escurecer a média
        if (!photo && s.hdrVideo && !hdrRefused && !ci.front) {
            try { b.set(LIVE_HDR, 4); } catch (Exception e) { hdrRefused = true; }
        }
        // denoise de IA do HAL (chave vendor sondada no CamInfo; cai fora em silêncio se recusar)
        if (ci.vendorAiDenoiser && !aiDenRefused) {
            try { b.set(AI_DENOISER, 1); } catch (Exception e) { aiDenRefused = true; }
        }
        if (!photo) {
            b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, s.stab == 2 && ci.eis
                    ? CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON : CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
        }
        b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, (photo || s.stab >= 1) && ci.ois
                ? CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON : CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF);
        boolean logCurve = s.profile == Settings.P_LOG && ci.curve;
        if (logCurve) {
            b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE);
            b.set(CaptureRequest.TONEMAP_CURVE, ColorMath.logCurve(ci.maxCurve));
            b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF);
        }
        // WYSIWYG: prévia e still com o MESMO tuning do ISP (antes só o still ligava NR/edge
        // de qualidade, e a foto saía mole/rijosa diferente da tela)
        b.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY);
        if (!logCurve) b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY);
        if (still) {
            b.set(CaptureRequest.CONTROL_CAPTURE_INTENT, CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE);
            b.set(CaptureRequest.JPEG_ORIENTATION, jpegOri);
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
        }
    }

    private final CameraCaptureSession.CaptureCallback repCb = new CameraCaptureSession.CaptureCallback() {
        @Override public void onCaptureCompleted(CameraCaptureSession cs, CaptureRequest rq, TotalCaptureResult r) {
            Integer iso = r.get(CaptureResult.SENSOR_SENSITIVITY);
            Long ex = r.get(CaptureResult.SENSOR_EXPOSURE_TIME);
            if (iso != null) resIso = iso;
            if (ex != null) resExp = ex;
            boolean auto = !(s.mIso || s.mShutter);
            if (auto) {
                if (iso != null) lastIso = iso;
                if (ex != null) lastExp = ex;
                semiIso = lastIso;
                semiExp = lastExp;
            }
            if (!s.mWb) {
                ColorSpaceTransform t = r.get(CaptureResult.COLOR_CORRECTION_TRANSFORM);
                if (t != null) lastCct = t;
            }
            String ph = r.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID);
            if (ph != null) {
                if (lastPhys != null && !ph.equals(lastPhys)) {
                    Runnable sw = onLensSwitch;
                    if (sw != null && s.smoothLens) sw.run();
                }
                lastPhys = ph;
            }
            RawSink k = rawSink;
            if (k != null) {
                Long ts = r.get(CaptureResult.SENSOR_TIMESTAMP);
                android.util.Rational[] np = r.get(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT);
                float[] n = np == null ? null : new float[]{np[0].floatValue(), np[1].floatValue(), np[2].floatValue()};
                k.onResult(ts == null ? 0 : ts, iso == null ? 0 : iso, ex == null ? 0 : ex, n);
            }
            if ((frames & 1) == 0) faces(r);
            if ((++frames & 3) != 0) return;
            Live l = new Live();
            l.iso = iso == null ? 0 : iso;
            l.exp = ex == null ? 0 : ex;
            Float fd = r.get(CaptureResult.LENS_FOCUS_DISTANCE);
            l.focus = fd == null ? 0 : fd;
            Integer af = r.get(CaptureResult.CONTROL_AF_STATE);
            l.af = af == null ? 0 : af;
            Float z = r.get(CaptureResult.CONTROL_ZOOM_RATIO);
            l.zoom = z == null ? s.zoom : z;
            l.auto = auto;
            ui.post(() -> L.onLive(l));
        }
    };

    /**
     * Prioridade: com só ISO ou só obturador manual, o outro segue a luz.
     * A medição vem da imagem analisada pela GPU (luma média), mirando cinza médio deslocado pelo EV.
     */
    public void onMeanLuma(float m) {
        h.post(() -> {
            if (info == null || !(s.mIso ^ s.mShutter) || m < 0.005f) return;
            long now = android.os.SystemClock.uptimeMillis();
            // espera a mudança anterior chegar na imagem: a câmera aplica com 3-5 quadros de atraso e a análise
            // da GPU vem depois disso. Corrigir antes disso empilha correções e o ISO fica balançando.
            boolean pendingIso = s.mShutter && Math.abs(resIso - semiIso) / semiIso > 0.04;
            boolean pendingExp = s.mIso && Math.abs(resExp - semiExp) / semiExp > 0.04;
            if (pendingIso || pendingExp || now - lastSemiChange < 350) return;
            double tgt = 0.42 * Math.pow(2, s.ev * info.evStep / 2.2);
            double ratio = Math.pow(tgt / m, 2.2);
            // zona morta de ~1/4 de stop: variação pequena de luz (nuvem, pessoa passando) não mexe no ISO
            if (ratio > 0.84 && ratio < 1.19) return;
            ratio = Math.pow(Math.max(0.5, Math.min(2.0, ratio)), 0.6);
            if (now - lastLimitNotice > 9000) {
                boolean atMin = s.mShutter ? semiIso <= info.iso.getLower() + 0.5 : semiExp <= info.exp.getLower() * 1.05;
                boolean atMax = s.mShutter ? semiIso >= info.iso.getUpper() - 0.5 : semiExp >= (photo ? 66_000_000L : 1e9 / s.fps * 0.98);
                if (atMin && m > 0.62f) {
                    lastLimitNotice = now;
                    notice(s.mShutter ? "Luz demais para esse obturador · use filtro ND ou um obturador mais rápido"
                            : "Luz demais para esse ISO · baixe o ISO ou use filtro ND");
                } else if (atMax && m < 0.16f) {
                    lastLimitNotice = now;
                    notice(s.mShutter ? "Pouca luz: ISO no máximo · abra o obturador ou ilumine a cena" : "Pouca luz: obturador no limite do fps · suba o ISO");
                }
            }
            if (s.mShutter) {
                semiIso = clampD(semiIso * ratio, info.iso.getLower(), info.iso.getUpper());
            } else {
                long max = photo ? Math.min(info.exp.getUpper(), 66_666_666L) : 1_000_000_000L / s.fps;
                semiExp = clampD(semiExp * ratio, info.exp.getLower(), max);
            }
            lastSemiChange = now;
            repeat();
        });
    }

    /** Foco e medição no ponto tocado (coordenadas normalizadas da prévia, como aparece na tela). */
    /** Ponto da tela (quadro inteiro, 0..1, y para baixo) → ponto do sensor (0..1). */
    private float[] toSensor(float dx, float dy) {
        int rot = (info.sensorOri - displayDeg + 360) % 360;
        float sx, sy;
        switch (rot) {
            case 90: sx = dy; sy = 1 - dx; break;
            case 180: sx = 1 - dx; sy = 1 - dy; break;
            case 270: sx = 1 - dy; sy = dx; break;
            default: sx = dx; sy = dy;
        }
        float sa = info.active.width() / (float) info.active.height();
        float ta = Math.max(texW, texH) / (float) Math.min(texW, texH);
        if (ta > sa) sy = 0.5f + (sy - 0.5f) * (sa / ta);
        else sx = 0.5f + (sx - 0.5f) * (ta / sa);
        return new float[]{sx, sy};
    }

    /**
     * Foco e medição num retângulo da tela (objeto seguido pelo detector). Sem novo disparo de AF:
     * o AF contínuo vai atrás da região a cada atualização, sem "respirar" a cada quadro.
     */
    public void focusBox(float x0, float y0, float x1, float y1) {
        h.post(() -> {
            if (dev == null || session == null || info == null) return;
            float[] a = toSensor(x0, y0), b = toSensor(x1, y1);
            int W = info.active.width(), H = info.active.height();
            // mede no miolo do objeto (60%): a borda costuma ter fundo
            float cx = (a[0] + b[0]) / 2, cy = (a[1] + b[1]) / 2, hw = Math.abs(b[0] - a[0]) * 0.3f, hh = Math.abs(b[1] - a[1]) * 0.3f;
            hw = Math.max(hw, 0.03f); hh = Math.max(hh, 0.03f);
            Rect r = new Rect((int) (Math.max(0, cx - hw) * W), (int) (Math.max(0, cy - hh) * H),
                    (int) (Math.min(1, cx + hw) * (W - 1)), (int) (Math.min(1, cy + hh) * (H - 1)));
            if (r.width() < 8 || r.height() < 8) return;
            regions = new MeteringRectangle[]{new MeteringRectangle(r, MeteringRectangle.METERING_WEIGHT_MAX - 1)};
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastBoxRepeat < 250) return; // no máximo 4 pedidos por segundo
            lastBoxRepeat = now;
            repeat();
        });
    }

    private long lastBoxRepeat;

    public void focusAt(float dx, float dy, boolean lock) {
        h.post(() -> {
            if (dev == null || session == null || info == null) return;
            float[] sp = toSensor(dx, dy);
            float sx = sp[0], sy = sp[1];
            int W = info.active.width(), H = info.active.height(), half = (int) (Math.min(W, H) * 0.07f);
            int cx = (int) (sx * W), cy = (int) (sy * H);
            Rect r = new Rect(Math.max(0, cx - half), Math.max(0, cy - half), Math.min(W - 1, cx + half), Math.min(H - 1, cy + half));
            regions = new MeteringRectangle[]{new MeteringRectangle(r, MeteringRectangle.METERING_WEIGHT_MAX - 1)};
            s.aeLock = lock;
            trigger(lock ? CameraMetadata.CONTROL_AF_TRIGGER_START : CameraMetadata.CONTROL_AF_TRIGGER_CANCEL);
            repeat();
        });
    }

    /** Rostos da detecção do próprio ISP: vão para a tela e, com o rosto-IA ligado, viram a região de foco e medição. */
    private void faces(TotalCaptureResult r) {
        if (info == null || info.faceMode == 0) return;
        android.hardware.camera2.params.Face[] fs = r.get(CaptureResult.STATISTICS_FACES);
        int n = fs == null ? 0 : Math.min(fs.length, 6);
        float[] out = new float[n * 5];
        Rect big = null;
        int bigArea = 0;
        int W = info.active.width(), H = info.active.height();
        for (int i = 0; i < n; i++) {
            Rect b = fs[i].getBounds();
            float[] a = toDisplay(b.left / (float) W, b.top / (float) H), c = toDisplay(b.right / (float) W, b.bottom / (float) H);
            out[i * 5] = Math.min(a[0], c[0]);
            out[i * 5 + 1] = Math.min(a[1], c[1]);
            out[i * 5 + 2] = Math.max(a[0], c[0]);
            out[i * 5 + 3] = Math.max(a[1], c[1]);
            out[i * 5 + 4] = fs[i].getScore() / 100f;
            int area = b.width() * b.height();
            if (area > bigArea) { bigArea = area; big = b; }
        }
        ui.post(() -> L.onFaces(out, n));
        MeteringRectangle[] old = faceRegions;
        long tnow = android.os.SystemClock.uptimeMillis();
        if (big == null) {
            faceSeen = 0;
            if (old == null) return;
            if (faceLost == 0) faceLost = tnow;
            if (tnow - faceLost < 1500) return; // rosto piscou (virou, saiu um instante): mantém a medição
            faceRegions = null;
            faceLost = 0;
            if (s.aiFace && regions == null) repeat();
            return;
        }
        faceLost = 0;
        if (faceSeen == 0) faceSeen = tnow;
        if (old == null && tnow - faceSeen < 600) return;
        int ex = big.width() / 5, ey = big.height() / 5;
        Rect e = new Rect(Math.max(0, big.left - ex), Math.max(0, big.top - ey), Math.min(W - 1, big.right + ex), Math.min(H - 1, big.bottom + ey));
        boolean moved = old == null || Math.abs(old[0].getX() - e.left) > e.width() / 3 || Math.abs(old[0].getY() - e.top) > e.height() / 3
                || Math.abs(old[0].getWidth() - e.width()) > e.width() / 3;
        if (!moved) return;
        faceRegions = new MeteringRectangle[]{new MeteringRectangle(e, MeteringRectangle.METERING_WEIGHT_MAX - 1)};
        long now = android.os.SystemClock.uptimeMillis();
        if (s.aiFace && regions == null && !s.mFocus && now - lastFaceRepeat > 1200) {
            lastFaceRepeat = now;
            repeat();
        }
    }

    /** Inverso de focusAt: ponto normalizado do sensor (área ativa) → ponto normalizado da prévia na tela. */
    private float[] toDisplay(float sx, float sy) {
        float sa = info.active.width() / (float) info.active.height();
        float ta = Math.max(texW, texH) / (float) Math.min(texW, texH);
        if (ta > sa) sy = 0.5f + (sy - 0.5f) / (sa / ta);
        else sx = 0.5f + (sx - 0.5f) / (ta / sa);
        int rot = (info.sensorOri - displayDeg + 360) % 360;
        switch (rot) {
            case 90: return new float[]{1 - sy, sx};
            case 180: return new float[]{1 - sx, 1 - sy};
            case 270: return new float[]{sy, 1 - sx};
            default: return new float[]{sx, sy};
        }
    }

    /** Volta ao foco e à medição contínuos da cena inteira. */
    public void resetFocus() {
        h.post(() -> {
            regions = null;
            s.aeLock = false;
            trigger(CameraMetadata.CONTROL_AF_TRIGGER_CANCEL);
            repeat();
        });
    }

    private void trigger(int af) {
        if (dev == null || session == null) return;
        try {
            CaptureRequest.Builder b = dev.createCaptureRequest(photo ? CameraDevice.TEMPLATE_PREVIEW : CameraDevice.TEMPLATE_RECORD);
            b.addTarget(glSurface);
            if (enc != null) b.addTarget(enc);
            apply(b, false);
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, af);
            session.capture(b.build(), null, h);
        } catch (Exception e) {
            Log.w(T, "trigger", e);
        }
    }

    public void takePhoto() {
        h.post(() -> {
            if (dev == null || session == null || jpegR == null) { notice("A câmera ainda não está pronta"); return; }
            try {
                CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                b.addTarget(glSurface);
                b.addTarget(jpegR.getSurface());
                if (rawR != null) b.addTarget(rawR.getSurface());
                apply(b, true);
                session.capture(b.build(), stillCb, h);
            } catch (Exception e) {
                Log.e(T, "photo", e);
                notice("Não foi possível tirar a foto");
            }
        });
    }

    private final CameraCaptureSession.CaptureCallback stillCb = new CameraCaptureSession.CaptureCallback() {
        @Override public void onCaptureCompleted(CameraCaptureSession cs, CaptureRequest rq, TotalCaptureResult r) {
            if (rawR == null) return;
            stills.add(r);
            while (stills.size() > 4) stills.poll();
            pairRaw();
        }

        @Override public void onCaptureFailed(CameraCaptureSession cs, CaptureRequest rq, CaptureFailure f) {
            notice("A foto falhou · tente de novo");
        }
    };

    private void onJpeg(ImageReader r) {
        Image img = r.acquireNextImage();
        if (img == null) return;
        ByteBuffer bb = img.getPlanes()[0].getBuffer();
        byte[] data = new byte[bb.remaining()];
        bb.get(data);
        img.close();
        String name = MediaSaver.name("jpg");
        final JpegFilter f = jpegFilter;
        io.execute(() -> {
            byte[] out = data;
            if (f != null) {
                try {
                    byte[] dev = f.apply(data);
                    if (dev != null) out = dev;
                } catch (Throwable t) {
                    Log.w(T, "look na foto", t);
                }
            }
            Uri u = MediaSaver.saveBytes(ctx, name, "image/jpeg", out);
            if (u != null) ui.post(() -> L.onPhotoSaved(u, "image/jpeg"));
            else notice("Não foi possível salvar a foto");
        });
    }

    private void onRaw(ImageReader r) {
        Image img = r.acquireNextImage();
        if (img == null) return;
        raws.add(img);
        while (raws.size() > 2) raws.poll().close();
        pairRaw();
    }

    private void pairRaw() {
        Iterator<Image> it = raws.iterator();
        while (it.hasNext()) {
            Image img = it.next();
            TotalCaptureResult match = null;
            for (TotalCaptureResult t : stills) {
                Long ts = t.get(CaptureResult.SENSOR_TIMESTAMP);
                if (ts != null && ts == img.getTimestamp()) { match = t; break; }
            }
            if (match == null) continue;
            it.remove();
            stills.remove(match);
            final TotalCaptureResult res = match;
            final CamInfo ci = info;
            final int ori = jpegOri;
            io.execute(() -> saveDng(ci, res, img, ori));
        }
    }

    private void saveDng(CamInfo ci, TotalCaptureResult res, Image img, int ori) {
        String name = MediaSaver.name("dng");
        Uri u = MediaSaver.insert(ctx, name, "image/x-adobe-dng", false);
        if (u == null) { img.close(); notice("Não foi possível salvar o RAW"); return; }
        try (DngCreator dc = new DngCreator(ci.ch, res); OutputStream os = ctx.getContentResolver().openOutputStream(u)) {
            dc.setOrientation(exif(ori));
            dc.writeImage(os, img);
            os.flush();
            MediaSaver.publish(ctx, u);
            ui.post(() -> L.onPhotoSaved(u, "image/x-adobe-dng"));
        } catch (Exception e) {
            Log.e(T, "dng", e);
            MediaSaver.delete(ctx, u);
            notice("Falha ao salvar o RAW");
        } finally {
            img.close();
        }
    }

    private static int exif(int deg) {
        switch (deg) {
            case 90: return ExifInterface.ORIENTATION_ROTATE_90;
            case 180: return ExifInterface.ORIENTATION_ROTATE_180;
            case 270: return ExifInterface.ORIENTATION_ROTATE_270;
            default: return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private void closeInternal() {
        try { if (session != null) session.close(); } catch (Exception ignored) { }
        session = null;
        if (dev != null) { dev.close(); dev = null; }
        closeReaders();
    }

    private void closeReaders() {
        for (Image i : raws) i.close();
        raws.clear();
        stills.clear();
        if (jpegR != null) { jpegR.close(); jpegR = null; }
        if (raw10R != null) { raw10R.close(); raw10R = null; }
        if (rawR != null) { rawR.close(); rawR = null; }
    }

    private void notice(String m) { ui.post(() -> L.onNotice(m)); }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    private static double clampD(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
