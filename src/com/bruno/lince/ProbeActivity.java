package com.bruno.lince;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.DynamicRangeProfiles;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import android.view.WindowManager;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bancada de testes da câmera (não usa o motor principal). Abre pelo adb:
 * am start -n com.bruno.lince/.ProbeActivity --es t all|info|enc|raw|rec|hdr|lens
 * Tudo vai para o logcat (tag LinceProbe) e para files/probe.txt.
 */
public final class ProbeActivity extends Activity {
    private static final String T = "LinceProbe";
    private TextView tv;
    private PrintWriter out;
    private CameraManager cm;
    private final HandlerThread th = new HandlerThread("probe-cam");
    private Handler h;
    private PowerManager pm;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        tv = new TextView(this);
        tv.setTextSize(11);
        tv.setTextColor(0xffe0e0e0);
        tv.setBackgroundColor(0xff101010);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        setContentView(sv);
        cm = getSystemService(CameraManager.class);
        pm = getSystemService(PowerManager.class);
        th.start();
        h = new Handler(th.getLooper());
        String t = getIntent().getStringExtra("t");
        String which = t == null ? "all" : t;
        new Thread(() -> {
            try {
                out = new PrintWriter(new FileOutputStream(new File(getExternalFilesDir(null), "probe.txt")), true);
                if (has(which, "info")) info();
                if (has(which, "enc")) encoders();
                if (has(which, "hdr")) hdrTags();
                if (has(which, "lens")) lens();
                if (has(which, "rec")) recBitrates();
                if (has(which, "raw")) raw();
                if (which.contains("ml")) ml();
            } catch (Throwable e) {
                log("ERRO: " + Log.getStackTraceString(e));
            }
            log("FIM DOS TESTES");
            if (out != null) out.close();
        }, "probe").start();
    }

    private static boolean has(String w, String k) { return w.equals("all") || Arrays.asList(w.split(",")).contains(k); }

    /** IA: carrega os 3 modelos e roda em quadros reais das últimas gravações do Lince. */
    private void ml() throws Exception {
        log("== IA (LiteRT) ==");
        com.bruno.lince.ml.Vision v = new com.bruno.lince.ml.Vision(this);
        android.net.Uri col = android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY);
        java.util.List<android.net.Uri> us = new java.util.ArrayList<>();
        try (android.database.Cursor c = getContentResolver().query(col, new String[]{android.provider.MediaStore.MediaColumns._ID},
                android.provider.MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", new String[]{"%LinceCam%"}, android.provider.MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
            while (c != null && c.moveToNext() && us.size() < 4) us.add(android.content.ContentUris.withAppendedId(col, c.getLong(0)));
        }
        for (android.net.Uri u : us) {
            android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
            r.setDataSource(this, u);
            long dur = Long.parseLong(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)) * 1000;
            for (int k = 1; k <= 3; k++) {
                android.graphics.Bitmap b = r.getScaledFrameAtTime(dur * k / 4, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 640);
                if (b == null) continue;
                int w = b.getWidth(), h = b.getHeight();
                int[] px = new int[w * h];
                b.getPixels(px, 0, w, 0, 0, w, h);
                long t0 = System.nanoTime();
                byte[] mask = v.segment(px, w, h, 64);
                long t1 = System.nanoTime();
                com.bruno.lince.ml.Vision.Objects o = v.detect(px, w, h, 0.4f);
                long t2 = System.nanoTime();
                float a = v.aesthetic(px, w, h);
                long t3 = System.nanoTime();
                int person = 0;
                if (mask != null) for (byte m : mask) if ((m & 255) > 128) person++;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; o != null && i < o.n; i++) sb.append(com.bruno.lince.ml.Vision.label(o.cls[i])).append(String.format(java.util.Locale.ROOT, " %.0f%% ", o.score[i] * 100));
                log(String.format(java.util.Locale.ROOT, "quadro %s@%d%%: pessoa %.0f%% da imagem (%.1f ms) · objetos [%s] (%.1f ms) · estética %.2f (%.1f ms)",
                        u.getLastPathSegment(), k * 25, person * 100f / (64 * 64), (t1 - t0) / 1e6, sb.toString().trim(), (t2 - t1) / 1e6, a, (t3 - t2) / 1e6));
                b.recycle();
            }
            r.release();
        }
        v.close();
    }

    private void log(String s) {
        for (String line : s.split("\n")) Log.i(T, line);
        if (out != null) out.println(s);
        runOnUiThread(() -> tv.append(s + "\n"));
    }

    private String thermal() {
        Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        float bt = bat != null ? bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f : 0;
        float head = pm.getThermalHeadroom(0);
        return String.format(Locale.ROOT, "térmico status %d · folga %.2f · bateria %.1f°C", pm.getCurrentThermalStatus(), head, bt);
    }

    // ---------------------------------------------------------------- câmera

    private String rearLogical() throws Exception {
        String best = null;
        int most = -1;
        for (String id : cm.getCameraIdList()) {
            CameraCharacteristics c = cm.getCameraCharacteristics(id);
            Integer f = c.get(CameraCharacteristics.LENS_FACING);
            if (f == null || f != CameraCharacteristics.LENS_FACING_BACK) continue;
            int n = c.getPhysicalCameraIds().size();
            if (n > most) { most = n; best = id; }
        }
        return best;
    }

    @SuppressLint("MissingPermission")
    private CameraDevice open(String id) throws Exception {
        CameraDevice[] d = {null};
        CountDownLatch l = new CountDownLatch(1);
        cm.openCamera(id, new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice c) { d[0] = c; l.countDown(); }
            @Override public void onDisconnected(CameraDevice c) { c.close(); l.countDown(); }
            @Override public void onError(CameraDevice c, int e) { log("openCamera erro " + e); c.close(); l.countDown(); }
        }, h);
        l.await(6, TimeUnit.SECONDS);
        if (d[0] == null) throw new IllegalStateException("câmera não abriu");
        return d[0];
    }

    private CameraCaptureSession session(CameraDevice d, List<OutputConfiguration> oc) throws Exception {
        CameraCaptureSession[] s = {null};
        CountDownLatch l = new CountDownLatch(1);
        d.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR, oc, h::post,
                new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession c) { s[0] = c; l.countDown(); }
                    @Override public void onConfigureFailed(CameraCaptureSession c) { log("sessão recusada"); l.countDown(); }
                }));
        l.await(6, TimeUnit.SECONDS);
        if (s[0] == null) throw new IllegalStateException("sessão não configurou");
        return s[0];
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) {} }

    // ---------------------------------------------------------------- 1. info

    private void info() throws Exception {
        log("=== INFO ===");
        String id = rearLogical();
        CameraCharacteristics c = cm.getCameraCharacteristics(id);
        log("lógica " + id + " · físicas " + c.getPhysicalCameraIds() + " · zoom " + c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE));
        rawLine("lógica " + id, c);
        for (String p : c.getPhysicalCameraIds()) {
            CameraCharacteristics pc = cm.getCameraCharacteristics(p);
            float[] fl = pc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            log("  física " + p + " · focal " + Arrays.toString(fl) + " · sensor " + pc.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    + " · pixels " + pc.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE));
            rawLine("    física " + p, pc);
        }
        DynamicRangeProfiles dr = c.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
        log("perfis de faixa dinâmica: " + (dr == null ? "-" : dr.getSupportedProfiles()));
        int[] caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        log("capacidades: " + Arrays.toString(caps));
        Range<Integer>[] fps = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        log("faixas fps: " + Arrays.toString(fps));
        StreamConfigurationMap m = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        StringBuilder sb = new StringBuilder("saídas p/ encoder: ");
        for (Size s : m.getOutputSizes(MediaCodec.class)) {
            if (s.getWidth() < 1920) continue;
            sb.append(s).append("@").append(String.format(Locale.ROOT, "%.0f", 1e9 / Math.max(1, m.getOutputMinFrameDuration(MediaCodec.class, s)))).append(" ");
        }
        log(sb.toString());
        Range<Integer>[] hs = m.getHighSpeedVideoFpsRanges();
        log("alta velocidade: " + Arrays.toString(hs));
        for (CameraCharacteristics.Key<?> k : c.getKeys()) {
            if (!k.getName().contains("samsung")) continue;
            Object v = c.get(k);
            log("  [carac] " + k.getName() + " = " + str(v));
        }
        StringBuilder rq = new StringBuilder("chaves de pedido samsung: ");
        for (CaptureRequest.Key<?> k : c.getAvailableCaptureRequestKeys()) if (k.getName().contains("samsung")) rq.append(k.getName()).append(" ");
        log(rq.toString());
        StringBuilder qk = new StringBuilder("chaves de pedido qcom (hdr/raw/zoom/fps): ");
        for (CaptureRequest.Key<?> k : c.getAvailableCaptureRequestKeys()) {
            String nm = k.getName().toLowerCase(Locale.ROOT);
            if (!nm.startsWith("android.") && (nm.contains("hdr") || nm.contains("raw") || nm.contains("zoom") || nm.contains("fps") || nm.contains("lens") || nm.contains("eis") || nm.contains("log")))
                qk.append(k.getName()).append(" ");
        }
        log(qk.toString());
        StringBuilder sk = new StringBuilder("chaves de sessão: ");
        for (CaptureRequest.Key<?> k : c.getAvailableSessionKeys()) sk.append(k.getName()).append(" ");
        log(sk.toString());
    }

    private void rawLine(String who, CameraCharacteristics c) {
        StreamConfigurationMap m = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (m == null) return;
        StringBuilder sb = new StringBuilder(who + " RAW: ");
        for (int f : new int[]{ImageFormat.RAW_SENSOR, ImageFormat.RAW10, ImageFormat.RAW12, ImageFormat.RAW_PRIVATE}) {
            Size[] ss = m.getOutputSizes(f);
            if (ss == null) continue;
            sb.append(f == ImageFormat.RAW_SENSOR ? "RAW16" : f == ImageFormat.RAW10 ? "RAW10" : f == ImageFormat.RAW12 ? "RAW12" : "PRIV").append("[");
            for (Size s : ss) sb.append(s).append("@").append(String.format(Locale.ROOT, "%.0f", 1e9 / Math.max(1, m.getOutputMinFrameDuration(f, s)))).append(" ");
            sb.append("] ");
        }
        Integer wl = c.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL);
        sb.append("white ").append(wl).append(" black ").append(c.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN));
        log(sb.toString());
    }

    private static String str(Object v) {
        if (v == null) return "null";
        if (v instanceof int[]) return Arrays.toString((int[]) v);
        if (v instanceof long[]) return Arrays.toString((long[]) v);
        if (v instanceof float[]) return Arrays.toString((float[]) v);
        if (v instanceof byte[]) return Arrays.toString((byte[]) v);
        if (v instanceof boolean[]) return Arrays.toString((boolean[]) v);
        if (v instanceof double[]) return Arrays.toString((double[]) v);
        if (v instanceof Object[]) return Arrays.deepToString((Object[]) v);
        return String.valueOf(v);
    }

    // ---------------------------------------------------------------- 2. encoders

    private void encoders() {
        log("=== ENCODERS ===");
        for (MediaCodecInfo ci : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!ci.isEncoder()) continue;
            for (String type : ci.getSupportedTypes()) {
                if (!type.startsWith("video/")) continue;
                MediaCodecInfo.CodecCapabilities cc = ci.getCapabilitiesForType(type);
                MediaCodecInfo.VideoCapabilities vc = cc.getVideoCapabilities();
                MediaCodecInfo.EncoderCapabilities ec = cc.getEncoderCapabilities();
                StringBuilder pr = new StringBuilder();
                for (MediaCodecInfo.CodecProfileLevel pl : cc.profileLevels) pr.append(pl.profile).append("/").append(pl.level).append(" ");
                log(String.format(Locale.ROOT, "%s %s hw=%b · bitrate %s · CQ %b VBR %b CBR %b CBR_FD %b · qualidade %s · complexidade %s",
                        ci.getName(), type, ci.isHardwareAccelerated(), vc.getBitrateRange(),
                        ec.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ),
                        ec.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR),
                        ec.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR),
                        ec.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR_FD),
                        ec.getQualityRange(), ec.getComplexityRange()));
                log("   perfis " + pr + " · larguras " + vc.getSupportedWidths() + " alturas " + vc.getSupportedHeights());
                StringBuilder sz = new StringBuilder("   tamanhos: ");
                int[][] tests = {{3840, 2160, 30}, {3840, 2160, 60}, {3840, 2160, 120}, {4080, 3060, 30}, {7680, 4320, 30}, {1920, 1080, 240}};
                for (int[] t : tests) {
                    boolean ok = vc.areSizeAndRateSupported(t[0], t[1], t[2]);
                    sz.append(t[0]).append("x").append(t[1]).append("@").append(t[2]).append(ok ? " ✓ " : " ✗ ");
                }
                try { sz.append(" · alcançável 4K: ").append(vc.getAchievableFrameRatesFor(3840, 2160)); } catch (Exception ignored) {}
                log(sz.toString());
            }
        }
    }

    // ---------------------------------------------------------------- 3. tags da Samsung (HDR de vídeo)

    private void hdrTags() throws Exception {
        log("=== HDR DE VÍDEO (chaves de sessão Qualcomm) ===");
        String id = rearLogical();
        CameraCharacteristics c = cm.getCameraCharacteristics(id);
        java.util.Map<String, CaptureRequest.Key<?>> keys = new java.util.HashMap<>();
        for (CaptureRequest.Key<?> k : c.getAvailableSessionKeys()) keys.put(k.getName(), k);
        String P = "org.codeaurora.qcamera3.sessionParameters.";
        String[][] cases = {{"normal"}, {P + "EnableSHDR"}, {P + "inSensorSHDRMode"}, {P + "HDRVideoMode"}, {P + "EnableMFHDR"},
                {P + "HDRMode"}, {P + "EnableAutoHDR"}, {"samsung.android.control.liveHdrMode"}};
        for (String[] cs : cases) {
            String name = cs[0];
            if (!name.equals("normal") && !name.startsWith("samsung") && !keys.containsKey(name)) { log(name + ": não existe"); continue; }
            Object[] vals = name.equals("normal") ? new Object[]{null} : name.startsWith("samsung") ? new Object[]{0, 1, 3, 4} : new Object[]{1};
            for (Object v : vals) {
                try { hdrOne(id, name, v); }
                catch (Exception e) { log(name + "=" + v + " (" + (v == null ? "-" : v.getClass().getSimpleName()) + "): " + e.getMessage()); }
                if (v != null && hdrOk && !name.startsWith("samsung")) break;
            }
        }
    }

    private boolean hdrOk;

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void hdrOne(String id, String key, Object v) throws Exception {
        hdrOk = false;
        CameraDevice d = open(id);
        ImageReader yr = ImageReader.newInstance(1920, 1080, ImageFormat.YUV_420_888, 4);
        float[] st = new float[4]; // Y médio, % estourado (>=250), % preto (<=8), quadros
        yr.setOnImageAvailableListener(r -> {
            Image im = r.acquireLatestImage();
            if (im == null) return;
            Image.Plane p = im.getPlanes()[0];
            ByteBuffer bb = p.getBuffer();
            int rs = p.getRowStride(), w = im.getWidth(), hh = im.getHeight();
            long sum = 0; int n = 0, hi = 0, lo = 0;
            for (int y = 0; y < hh; y += 6) for (int x = 0; x < w; x += 6) {
                int q = bb.get(y * rs + x) & 0xff; sum += q; n++;
                if (q >= 250) hi++; if (q <= 8) lo++;
            }
            st[0] = (float) sum / n; st[1] = 100f * hi / n; st[2] = 100f * lo / n; st[3]++;
            im.close();
        }, h);
        try {
            CaptureRequest.Builder b = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            b.addTarget(yr.getSurface());
            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(30, 30));
            if (v != null) {
                CaptureRequest.Key k = new CaptureRequest.Key(key, v.getClass());
                b.set(k, v);
            }
            if (key.equals("normal")) { /* nada */ }
            SessionConfiguration sc = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    Collections.singletonList(new OutputConfiguration(yr.getSurface())), h::post, null);
            CameraCaptureSession[] s = {null};
            CountDownLatch l = new CountDownLatch(1);
            sc = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    Collections.singletonList(new OutputConfiguration(yr.getSurface())), h::post,
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession cc) { s[0] = cc; l.countDown(); }
                        @Override public void onConfigureFailed(CameraCaptureSession cc) { l.countDown(); }
                    });
            sc.setSessionParameters(b.build());
            d.createCaptureSession(sc);
            l.await(6, TimeUnit.SECONDS);
            if (s[0] == null) { log(key + "=" + v + ": sessão recusada"); return; }
            TotalCaptureResult[] last = {null};
            s[0].setRepeatingRequest(b.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureCompleted(CameraCaptureSession ss, CaptureRequest rq, TotalCaptureResult r) { last[0] = r; }
            }, h);
            sleep(1200);
            st[3] = 0;
            sleep(2000);
            String echo = "";
            if (last[0] != null && v != null) {
                for (CaptureResult.Key<?> rk : last[0].getKeys()) {
                    String nm = rk.getName().toLowerCase(Locale.ROOT);
                    if (nm.contains("hdr")) echo += " " + rk.getName().replace("org.codeaurora.qcamera3.", "") + "=" + str(last[0].get(rk));
                }
            }
            log(String.format(Locale.ROOT, "%s=%s (%s): %.1f fps · Y %.0f · estourado %.2f%% · preto %.2f%% · ISO %s · exp %s ms%s",
                    key.replace("org.codeaurora.qcamera3.sessionParameters.", ""), v, v == null ? "-" : v.getClass().getSimpleName(),
                    st[3] / 2f, st[0], st[1], st[2],
                    last[0] == null ? "?" : last[0].get(CaptureResult.SENSOR_SENSITIVITY),
                    last[0] == null ? "?" : String.format(Locale.ROOT, "%.2f", last[0].get(CaptureResult.SENSOR_EXPOSURE_TIME) / 1e6), echo));
            hdrOk = true;
            s[0].stopRepeating();
            s[0].close();
        } finally {
            d.close();
            yr.close();
        }
    }

    private static float meanPlane(Image.Plane p, int w, int hh) {
        ByteBuffer bb = p.getBuffer();
        int rs = p.getRowStride(), ps = p.getPixelStride();
        long sum = 0;
        int n = 0;
        for (int y = hh / 4; y < hh * 3 / 4; y += 8)
            for (int x = w / 4; x < w * 3 / 4; x += 8) { sum += bb.get(y * rs + x * ps) & 0xff; n++; }
        return n == 0 ? 0 : (float) sum / n;
    }

    // ---------------------------------------------------------------- 4. troca de lente

    private static final class Fr {
        long ts;
        float zoom, focal;
        String phys;
        int iso;
        long exp;
        float y = -1, u = -1, v = -1;
    }

    private void lens() throws Exception {
        log("=== TROCA DE LENTE ===");
        String id = rearLogical();
        CameraCharacteristics c = cm.getCameraCharacteristics(id);
        Range<Float> zr = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
        CameraDevice d = open(id);
        ImageReader yr = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 6);
        final List<Fr> frs = Collections.synchronizedList(new ArrayList<>());
        final java.util.Map<Long, float[]> yuv = new java.util.concurrent.ConcurrentHashMap<>();
        yr.setOnImageAvailableListener(r -> {
            Image im = r.acquireNextImage();
            if (im == null) return;
            Image.Plane[] p = im.getPlanes();
            int w = im.getWidth(), hh = im.getHeight();
            yuv.put(im.getTimestamp(), new float[]{meanPlane(p[0], w, hh), meanPlane(p[1], w / 2, hh / 2), meanPlane(p[2], w / 2, hh / 2)});
            im.close();
        }, h);
        CameraCaptureSession.CaptureCallback cb = new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(CameraCaptureSession ss, CaptureRequest rq, TotalCaptureResult r) {
                Fr f = new Fr();
                Long ts = r.get(CaptureResult.SENSOR_TIMESTAMP);
                f.ts = ts == null ? 0 : ts;
                Float z = r.get(CaptureResult.CONTROL_ZOOM_RATIO);
                f.zoom = z == null ? -1 : z;
                Float fl = r.get(CaptureResult.LENS_FOCAL_LENGTH);
                f.focal = fl == null ? -1 : fl;
                f.phys = r.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID);
                Integer iso = r.get(CaptureResult.SENSOR_SENSITIVITY);
                f.iso = iso == null ? 0 : iso;
                Long ex = r.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                f.exp = ex == null ? 0 : ex;
                frs.add(f);
            }
        };
        try {
            CameraCaptureSession s = session(d, Collections.singletonList(new OutputConfiguration(yr.getSurface())));
            CaptureRequest.Builder b = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            b.addTarget(yr.getSurface());
            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(30, 30));
            float zmin = zr.getLower(), zmax = Math.min(zr.getUpper(), 10f);
            // a) rampa contínua 0,6 → 10 em 8 s (log), um pedido novo a cada 33 ms
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zmin);
            s.setRepeatingRequest(b.build(), cb, h);
            sleep(1500);
            frs.clear();
            int steps = 240;
            for (int i = 0; i <= steps; i++) {
                float z = (float) (zmin * Math.pow(zmax / zmin, i / (double) steps));
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, z);
                s.setRepeatingRequest(b.build(), cb, h);
                sleep(33);
            }
            sleep(800);
            report("rampa 0,6→10 em 8 s", frs, yuv);
            // b) saltos secos (como o app faz hoje)
            float[] jumps = {1f, 3f, 1f, 5f, 1f, zmin, 1f};
            frs.clear();
            for (float z : jumps) {
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, Math.max(zmin, Math.min(zmax, z)));
                s.setRepeatingRequest(b.build(), cb, h);
                sleep(1500);
            }
            report("saltos secos 1→3→1→5→1→0,6→1", frs, yuv);
            // c) rampa com AE/AWB travados (cor e brilho fixos na troca?)
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zmin);
            s.setRepeatingRequest(b.build(), cb, h);
            sleep(1200);
            b.set(CaptureRequest.CONTROL_AE_LOCK, true);
            b.set(CaptureRequest.CONTROL_AWB_LOCK, true);
            s.setRepeatingRequest(b.build(), cb, h);
            sleep(500);
            frs.clear();
            for (int i = 0; i <= steps; i++) {
                float z = (float) (zmin * Math.pow(zmax / zmin, i / (double) steps));
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, z);
                s.setRepeatingRequest(b.build(), cb, h);
                sleep(33);
            }
            sleep(800);
            report("rampa com AE+AWB travados", frs, yuv);
            s.stopRepeating();
            s.close();
        } finally {
            d.close();
            yr.close();
        }
    }

    private void report(String name, List<Fr> src, java.util.Map<Long, float[]> yuv) {
        List<Fr> fs;
        synchronized (src) { fs = new ArrayList<>(src); }
        for (Fr f : fs) {
            float[] v = yuv.get(f.ts);
            if (v != null) { f.y = v[0]; f.u = v[1]; f.v = v[2]; }
        }
        double maxGap = 0, sumGap = 0;
        int gaps = 0, late = 0;
        for (int i = 1; i < fs.size(); i++) {
            double g = (fs.get(i).ts - fs.get(i - 1).ts) / 1e6;
            if (g <= 0) continue;
            sumGap += g;
            gaps++;
            maxGap = Math.max(maxGap, g);
            if (g > 50) late++;
        }
        log(String.format(Locale.ROOT, "-- %s: %d quadros · intervalo médio %.1f ms · maior %.1f ms · %d acima de 50 ms",
                name, fs.size(), gaps == 0 ? 0 : sumGap / gaps, maxGap, late));
        for (int i = 1; i < fs.size(); i++) {
            Fr a = fs.get(i - 1), f = fs.get(i);
            if (a.phys == null || a.phys.equals(f.phys)) continue;
            // média de 5 quadros antes e depois da troca
            float[] bef = avg(fs, i - 6, i - 1), aft = avg(fs, i, i + 5);
            double gap = (f.ts - a.ts) / 1e6;
            double zoomJump = a.zoom > 0 ? f.zoom / a.zoom : 0;
            log(String.format(Locale.ROOT, "   troca %s→%s no zoom %.2f→%.2f (focal %.1f→%.1f mm) · intervalo %.1f ms · ISO %d→%d · exp %.2f→%.2f ms"
                            + " · ΔY %+.1f ΔU %+.1f ΔV %+.1f", a.phys, f.phys, a.zoom, f.zoom, a.focal, f.focal, gap, a.iso, f.iso,
                    a.exp / 1e6, f.exp / 1e6, aft[0] - bef[0], aft[1] - bef[1], aft[2] - bef[2]));
            // quanto tempo até o brilho/cor assentarem (AE/AWB da lente nova)
            int settle = -1;
            float[] fin = avg(fs, i + 25, i + 30);
            for (int j = i; j < Math.min(fs.size(), i + 60); j++) {
                Fr q = fs.get(j);
                if (q.y < 0) continue;
                if (Math.abs(q.y - fin[0]) < 2 && Math.abs(q.u - fin[1]) < 1.5 && Math.abs(q.v - fin[2]) < 1.5) { settle = j - i; break; }
            }
            log(String.format(Locale.ROOT, "      assentou em %s · zoom pedido seguiu? %s", settle < 0 ? "?" : settle + " quadros", zoomJump > 0 ? String.format(Locale.ROOT, "×%.2f", zoomJump) : "?"));
        }
    }

    private static float[] avg(List<Fr> fs, int a, int b) {
        float[] s = new float[3];
        int n = 0;
        for (int i = Math.max(0, a); i < Math.min(fs.size(), b); i++) {
            Fr f = fs.get(i);
            if (f.y < 0) continue;
            s[0] += f.y; s[1] += f.u; s[2] += f.v;
            n++;
        }
        if (n > 0) for (int k = 0; k < 3; k++) s[k] /= n;
        return s;
    }

    // ---------------------------------------------------------------- 5. taxa real do encoder

    private void recBitrates() throws Exception {
        log("=== TAXA REAL DO ENCODER (câmera → HEVC direto, 4 s cada) ===");
        log("antes: " + thermal());
        String id = rearLogical();
        CameraCharacteristics c = cm.getCameraCharacteristics(id);
        DynamicRangeProfiles dr = c.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
        boolean hlg = dr != null && dr.getSupportedProfiles().contains(DynamicRangeProfiles.HLG10);
        int MB = 1_000_000;
        Object[][] cases = {
                {"4K30 8-bit VBR 150", 3840, 2160, 30, false, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR, 150 * MB},
                {"4K30 8-bit VBR 400", 3840, 2160, 30, false, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR, 400 * MB},
                {"4K30 8-bit CBR 400", 3840, 2160, 30, false, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR, 400 * MB},
                {"4K30 10-bit HLG VBR 400", 3840, 2160, 30, true, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR, 400 * MB},
                {"4K30 10-bit HLG CQ máx", 3840, 2160, 30, true, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ, 0},
                {"4K60 10-bit HLG VBR 400", 3840, 2160, 60, true, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR, 400 * MB},
                {"4K30 8-bit CQ máx", 3840, 2160, 30, false, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ, 0},
        };
        for (Object[] cs : cases) {
            boolean ten = (Boolean) cs[4];
            if (ten && !hlg) { log(cs[0] + ": sem HLG10"); continue; }
            try {
                recOne(id, (String) cs[0], (Integer) cs[1], (Integer) cs[2], (Integer) cs[3], ten, (Integer) cs[5], (Integer) cs[6]);
            } catch (Exception e) {
                log(cs[0] + ": FALHOU " + e);
            }
        }
        log("depois: " + thermal());
    }

    private void recOne(String id, String name, int w, int hh, int fps, boolean ten, int mode, int bitrate) throws Exception {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, w, hh);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, mode);
        if (mode == MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ) f.setInteger(MediaFormat.KEY_QUALITY, 100);
        else f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        if (ten) {
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10);
            f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020);
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG);
            f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
        }
        String codecName = new MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(f);
        if (codecName == null) {
            // CQ às vezes não casa com o filtro: tenta o encoder HEVC de hardware mesmo assim
            codecName = mode == MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ ? "c2.qti.hevc.encoder.cq" : null;
            if (codecName == null) { log(name + ": nenhum encoder aceita o formato"); return; }
        }
        MediaCodec enc = MediaCodec.createByCodecName(codecName);
        enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        Surface in = enc.createInputSurface();
        enc.start();
        AtomicLong bytes = new AtomicLong();
        AtomicInteger frames = new AtomicInteger();
        long[] firstLast = {0, 0};
        boolean[] stop = {false};
        Thread drain = new Thread(() -> {
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            while (true) {
                int ix;
                try { ix = enc.dequeueOutputBuffer(bi, 20_000); } catch (Exception e) { break; }
                if (ix >= 0) {
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bi.size > 0) {
                        if (firstLast[0] == 0) firstLast[0] = bi.presentationTimeUs;
                        firstLast[1] = bi.presentationTimeUs;
                        bytes.addAndGet(bi.size);
                        frames.incrementAndGet();
                    }
                    enc.releaseOutputBuffer(ix, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                } else if (stop[0] && ix == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    break;
                }
            }
        }, "drain");
        drain.start();
        CameraDevice d = open(id);
        try {
            OutputConfiguration oc = new OutputConfiguration(in);
            if (ten) oc.setDynamicRangeProfile(DynamicRangeProfiles.HLG10);
            CameraCaptureSession s = session(d, Collections.singletonList(oc));
            CaptureRequest.Builder b = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            b.addTarget(in);
            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(fps, fps));
            s.setRepeatingRequest(b.build(), null, h);
            sleep(4000);
            s.stopRepeating();
            s.close();
        } finally {
            d.close();
        }
        try { enc.signalEndOfInputStream(); } catch (Exception ignored) {}
        sleep(300);
        stop[0] = true;
        drain.join(3000);
        enc.stop();
        enc.release();
        in.release();
        double secs = Math.max(0.001, (firstLast[1] - firstLast[0]) / 1e6);
        log(String.format(Locale.ROOT, "%s [%s]: %.0f Mb/s reais · %d quadros em %.2f s (%.1f fps)",
                name, codecName, bytes.get() * 8 / secs / 1e6, frames.get(), secs, frames.get() / secs));
    }

    // ---------------------------------------------------------------- 6. RAW contínuo

    private void raw() throws Exception {
        log("=== RAW CONTÍNUO ===");
        log("antes: " + thermal());
        String id = rearLogical();
        CameraCharacteristics c = cm.getCameraCharacteristics(id);
        StreamConfigurationMap m = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] rs = m.getOutputSizes(ImageFormat.RAW_SENSOR);
        Size big = rs[0];
        for (Size s : rs) if ((long) s.getWidth() * s.getHeight() > (long) big.getWidth() * big.getHeight()) big = s;
        Integer white = c.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL);
        log("RAW " + big + " · white level " + white + " · " + String.format(Locale.ROOT, "%.1f MB/quadro", big.getWidth() * big.getHeight() * 2 / 1e6));
        rawRun(id, big, ImageFormat.RAW10, 5, false);
        rawRun(id, big, ImageFormat.RAW10, 12, true);
        rawRun(id, big, ImageFormat.RAW_SENSOR, 8, true);
        log("depois: " + thermal());
    }

    private void rawRun(String id, Size sz, int fmt, int secs, boolean write) throws Exception {
        ImageReader r = ImageReader.newInstance(sz.getWidth(), sz.getHeight(), fmt, 10);
        AtomicInteger frames = new AtomicInteger(), written = new AtomicInteger(), dropped = new AtomicInteger(), inflight = new AtomicInteger();
        AtomicLong bytes = new AtomicLong(), lastTs = new AtomicLong(), maxGapNs = new AtomicLong();
        File file = new File(getExternalFilesDir(null), "raw_probe.bin");
        FileChannel ch = write ? new FileOutputStream(file).getChannel() : null;
        ExecutorService io = Executors.newSingleThreadExecutor();
        long cap = 8_000_000_000L;
        HandlerThread rt = new HandlerThread("raw-in");
        rt.start();
        Handler rh = new Handler(rt.getLooper());
        String[] bits = {null};
        r.setOnImageAvailableListener(rd -> {
            Image im = rd.acquireNextImage();
            if (im == null) return;
            int n = frames.incrementAndGet();
            long ts = im.getTimestamp(), prev = lastTs.getAndSet(ts);
            if (prev > 0 && n > 3) maxGapNs.accumulateAndGet(ts - prev, Math::max);
            if (n == 15 && bits[0] == null) bits[0] = fmt == ImageFormat.RAW_SENSOR ? rawBits(im)
                    : "RAW10 " + im.getPlanes()[0].getBuffer().remaining() / 1e6 + " MB/quadro (stride " + im.getPlanes()[0].getRowStride() + ")";
            if (!write) { im.close(); return; }
            if (io.isShutdown() || inflight.get() >= 7 || bytes.get() > cap) { dropped.incrementAndGet(); im.close(); return; }
            inflight.incrementAndGet();
            io.execute(() -> {
                try {
                    ByteBuffer bb = im.getPlanes()[0].getBuffer();
                    long w = 0;
                    while (bb.hasRemaining()) w += ch.write(bb);
                    bytes.addAndGet(w);
                    written.incrementAndGet();
                } catch (Exception e) {
                    log("escrita: " + e);
                } finally {
                    im.close();
                    inflight.decrementAndGet();
                }
            });
        }, rh);
        CameraDevice d = open(id);
        long t0 = 0, t1 = 0;
        try {
            CameraCaptureSession s = session(d, Collections.singletonList(new OutputConfiguration(r.getSurface())));
            CaptureRequest.Builder b = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            b.addTarget(r.getSurface());
            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(30, 30));
            s.setRepeatingRequest(b.build(), null, h);
            sleep(500);
            int f0 = frames.get();
            long b0 = bytes.get();
            t0 = System.nanoTime();
            for (int i = 0; i < secs; i++) {
                sleep(1000);
                if (write && i % 3 == 2) log(String.format(Locale.ROOT, "   %ds: %d quadros, %.0f MB/s, descartados %d · %s",
                        i + 1, frames.get() - f0, (bytes.get() - b0) / 1e6 / ((System.nanoTime() - t0) / 1e9), dropped.get(), thermal()));
            }
            t1 = System.nanoTime();
            double dt = (t1 - t0) / 1e9;
            int fr = frames.get() - f0;
            s.stopRepeating();
            s.close();
            io.shutdown();
            io.awaitTermination(20, TimeUnit.SECONDS);
            log(String.format(Locale.ROOT, (fmt == ImageFormat.RAW10 ? "RAW10 " : "RAW16 ") + "%s %ds: %.1f fps entregues · maior intervalo %.1f ms · gravados %d · descartados %d · %.0f MB/s no disco · bits usados: %s",
                    write ? "COM escrita" : "SEM escrita", secs, fr / dt, maxGapNs.get() / 1e6, written.get(), dropped.get(),
                    (bytes.get() - b0) / 1e6 / dt, bits[0]));
        } finally {
            d.close();
            r.close();
            rt.quitSafely();
            if (ch != null) ch.close();
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    /** Maior valor real e percentil 99,9 numa amostra do quadro RAW: diz se 10 ou 12 bits bastam. */
    private static String rawBits(Image im) {
        Image.Plane p = im.getPlanes()[0];
        ShortBuffer sb = p.getBuffer().duplicate().order(ByteOrder.nativeOrder()).asShortBuffer();
        int n = sb.remaining();
        int[] hist = new int[65536];
        int cnt = 0, max = 0;
        for (int i = 0; i < n; i += 37) {
            int v = sb.get(i) & 0xffff;
            hist[v]++;
            cnt++;
            if (v > max) max = v;
        }
        int acc = 0, p999 = 0, p50 = 0;
        for (int v = 0; v < 65536; v++) {
            acc += hist[v];
            if (p50 == 0 && acc >= cnt / 2) p50 = v;
            if (acc >= cnt * 0.999) { p999 = v; break; }
        }
        return "máx " + max + " · p99,9 " + p999 + " · mediana " + p50;
    }
}
