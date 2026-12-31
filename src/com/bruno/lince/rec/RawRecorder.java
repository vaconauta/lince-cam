package com.bruno.lince.rec;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.params.BlackLevelPattern;
import android.hardware.camera2.params.ColorSpaceTransform;
import android.media.Image;
import android.os.Build;
import android.util.Log;
import android.util.Rational;

import com.bruno.lince.cam.CamInfo;
import com.bruno.lince.cam.CameraEngine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Vídeo RAW: grava os quadros RAW10 do sensor como chegam (já empacotados pelo ISP, ~470 MB/s a 30 fps),
 * mais os metadados de cor de cada quadro e o áudio em WAV. A pasta do take vira CinemaDNG ou MP4 depois
 * (RawExport), sem pressa: nada é processado durante a gravação.
 *
 * Pasta: files/raw/RAW_aaaammdd_hhmmss/ com frames.raw10, frames.csv, meta.json e audio.wav.
 */
public final class RawRecorder implements CameraEngine.RawSink, AudioInput.Sink {
    private static final String T = "LinceRaw";
    public final File dir;
    private final FileChannel ch;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AtomicInteger inflight = new AtomicInteger(), written = new AtomicInteger(), dropped = new AtomicInteger();
    private final AtomicLong bytes = new AtomicLong();
    private final List<long[]> results = new ArrayList<>();
    private final List<Long> frameTs = new ArrayList<>();
    private final JSONObject meta = new JSONObject();
    private RandomAccessFile wav;
    private long audioBytes, audioStartNs = -1;
    private final int channels;
    private volatile boolean open = true;
    private int frameBytes = -1, stride = -1;

    public RawRecorder(Context c, CamInfo ci, int fps, int audioChannels, int orientationDeg) throws Exception {
        String name = "RAW_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        dir = new File(rootDir(c), name);
        if (!dir.mkdirs()) throw new IllegalStateException("não criou a pasta do take");
        ch = new FileOutputStream(new File(dir, "frames.raw10")).getChannel();
        channels = audioChannels;
        if (channels > 0) {
            wav = new RandomAccessFile(new File(dir, "audio.wav"), "rw");
            wav.write(new byte[44]);
        }
        CameraCharacteristics k = ci.ch;
        meta.put("w", ci.raw10.getWidth()).put("h", ci.raw10.getHeight()).put("fps", fps)
                .put("model", Build.MODEL).put("make", Build.MANUFACTURER).put("orientation", orientationDeg);
        Integer cfa = k.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT);
        meta.put("cfa", cfa == null ? 0 : cfa);
        BlackLevelPattern bl = k.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN);
        JSONArray b = new JSONArray();
        for (int i = 0; i < 4; i++) b.put(bl == null ? 64 : bl.getOffsetForIndex(i % 2, i / 2));
        meta.put("black", b);
        Integer wl = k.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL);
        meta.put("white", wl == null ? 1023 : wl);
        meta.put("cm1", mat(k.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1)));
        meta.put("cm2", mat(k.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2)));
        meta.put("fm1", mat(k.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX1)));
        meta.put("fm2", mat(k.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX2)));
        meta.put("cal1", mat(k.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1)));
        meta.put("cal2", mat(k.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2)));
        Integer i1 = k.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1);
        Byte i2 = k.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2);
        meta.put("ill1", i1 == null ? 21 : i1).put("ill2", i2 == null ? 17 : i2);
        meta.put("audioRate", AudioInput.SR).put("audioCh", channels);
    }

    public static File rootDir(Context c) { return new File(c.getExternalFilesDir(null), "raw"); }

    private static JSONArray mat(ColorSpaceTransform t) {
        JSONArray a = new JSONArray();
        if (t == null) return a;
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 3; c++) {
                Rational v = t.getElement(c, r);
                try { a.put(v.doubleValue()); } catch (Exception ignored) { }
            }
        return a;
    }

    // ── quadros ──

    @Override public void onImage(Image im) {
        if (!open) { im.close(); return; }
        if (inflight.get() >= 7) { dropped.incrementAndGet(); im.close(); return; }
        inflight.incrementAndGet();
        long ts = im.getTimestamp();
        io.execute(() -> {
            try {
                Image.Plane p = im.getPlanes()[0];
                ByteBuffer bb = p.getBuffer();
                if (frameBytes < 0) { frameBytes = bb.remaining(); stride = p.getRowStride(); }
                if (bb.remaining() != frameBytes) { dropped.incrementAndGet(); return; }
                long w = 0;
                while (bb.hasRemaining()) w += ch.write(bb);
                bytes.addAndGet(w);
                synchronized (frameTs) { frameTs.add(ts); }
                written.incrementAndGet();
            } catch (Exception e) {
                Log.w(T, "escrita", e);
                dropped.incrementAndGet();
            } finally {
                im.close();
                inflight.decrementAndGet();
            }
        });
    }

    @Override public void onResult(long ts, int iso, long exp, float[] n) {
        if (!open) return;
        synchronized (results) {
            results.add(new long[]{ts, iso, exp,
                    Float.floatToIntBits(n == null ? 0.5f : n[0]), Float.floatToIntBits(n == null ? 1f : n[1]), Float.floatToIntBits(n == null ? 0.5f : n[2])});
        }
    }

    // ── áudio ──

    @Override public void onPcm(byte[] b, int len, long ptsNs) {
        if (!open || wav == null) return;
        long first;
        synchronized (frameTs) { first = frameTs.isEmpty() ? -1 : frameTs.get(0); }
        if (first < 0) return; // o áudio começa junto do primeiro quadro gravado
        try {
            if (audioStartNs < 0) audioStartNs = ptsNs;
            wav.write(b, 0, len);
            audioBytes += len;
        } catch (Exception e) {
            Log.w(T, "wav", e);
        }
    }

    public int frames() { return written.get(); }
    public int dropped() { return dropped.get(); }
    public long bytes() { return bytes.get(); }

    /** Fecha o take: espera a fila do disco, grava os metadados e o cabeçalho do WAV. */
    public void stop() {
        open = false;
        io.shutdown();
        try { io.awaitTermination(30, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        try { ch.close(); } catch (Exception ignored) { }
        try {
            meta.put("frameBytes", frameBytes).put("stride", stride).put("frames", written.get()).put("dropped", dropped.get());
            List<Long> ts;
            synchronized (frameTs) { ts = new ArrayList<>(frameTs); }
            meta.put("firstNs", ts.isEmpty() ? 0 : ts.get(0)).put("audioStartNs", audioStartNs);
            try (PrintWriter pw = new PrintWriter(new File(dir, "frames.csv"))) {
                pw.println("idx,ts,iso,exp,nr,ng,nb");
                List<long[]> rs;
                synchronized (results) { rs = new ArrayList<>(results); }
                for (int i = 0; i < ts.size(); i++) {
                    long t = ts.get(i);
                    long[] m = null;
                    for (long[] r : rs) if (r[0] == t) { m = r; break; }
                    if (m == null && !rs.isEmpty()) m = rs.get(Math.min(rs.size() - 1, i));
                    float nr = m == null ? 0.5f : Float.intBitsToFloat((int) m[3]), ng = m == null ? 1f : Float.intBitsToFloat((int) m[4]),
                            nb = m == null ? 0.5f : Float.intBitsToFloat((int) m[5]);
                    pw.printf(Locale.ROOT, "%d,%d,%d,%d,%.6f,%.6f,%.6f%n", i, t, m == null ? 0 : m[1], m == null ? 0 : m[2], nr, ng, nb);
                }
            }
            try (FileOutputStream o = new FileOutputStream(new File(dir, "meta.json"))) {
                o.write(meta.toString(1).getBytes("UTF-8"));
            }
            if (wav != null) {
                wav.seek(0);
                wav.write(wavHeader(audioBytes, AudioInput.SR, channels));
                wav.close();
            }
        } catch (Exception e) {
            Log.e(T, "fechar take", e);
        }
    }

    static byte[] wavHeader(long dataLen, int rate, int ch) {
        ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt((int) (36 + dataLen)).put("WAVE".getBytes());
        b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) ch).putInt(rate)
                .putInt(rate * ch * 2).putShort((short) (ch * 2)).putShort((short) 16);
        b.put("data".getBytes()).putInt((int) dataLen);
        return b.array();
    }
}
