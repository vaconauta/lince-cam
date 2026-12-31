package com.bruno.lince.rec;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import com.bruno.lince.MediaSaver;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;

/**
 * Um take: encoder de vídeo (entrada por Surface), AAC e MP4.
 * O tempo zero é o primeiro quadro de vídeo (sempre um quadro-chave); o áudio anterior a ele é descartado.
 */
public final class Recorder {
    private static final String T = "LinceRec";

    public interface Callback { void onFinished(Uri uri, boolean ok, String err); }

    /** Espelho dos pacotes codificados (RTMP/streaming). Chamado na thread do encoder. */
    public interface SampleSink {
        void onVideoFormat(MediaFormat f);
        void onAudioFormat(MediaFormat f);
        void onVideo(byte[] data, long us, boolean key);
        void onAudio(byte[] data, long us);
    }
    public volatile SampleSink sink;
    /** Escreve arquivo .tc.txt com o timecode quadro a quadro ao terminar o take. */
    public boolean tcSidecar;
    private int fpsParam = 30;
    private String baseName;

    private final Context ctx;
    private MediaCodec venc, aenc;
    private MediaMuxer mux;
    private ParcelFileDescriptor pfd;
    private Uri uri;
    private Surface input;
    private boolean hasAudio;
    public boolean direct; // HLG: a câmera escreve direto no encoder
    public boolean apv;    // codec APV 422 10 bits da Samsung (via Surface da GPU)

    // ── pré-gravação: encoder roda antes do REC e os pacotes ficam num anel circular ──
    private boolean rolling, live;
    private int preRollSecs;
    private int orientationHint;
    private MediaFormat vFmt, aFmt;
    private long muxBaseUs = Long.MIN_VALUE, lastMuxV = -1, lastMuxA = -1;

    private static final class Pkt {
        final byte[] data; final long us; final int flags;
        Pkt(byte[] d, long u, int f) { data = d; us = u; flags = f; }
    }
    private final ArrayDeque<Pkt> ringV = new ArrayDeque<>(), ringA = new ArrayDeque<>();

    /** Liga o modo pré-REC (chamar antes de prepare/start). */
    public void armPreRoll(int secs) { rolling = true; preRollSecs = Math.max(1, secs); }

    private final Object mx = new Object();
    private final Object aLock = new Object();
    private final ArrayList<Object[]> pending = new ArrayList<>();
    private int vTrack = -1, aTrack = -1;
    private boolean muxing, aOpen;
    private volatile long t0 = -1;
    private long lastV = -1, lastA = -1;
    private int vFrames;
    private Thread vThread;
    private final MediaCodec.BufferInfo vi = new MediaCodec.BufferInfo(), ai = new MediaCodec.BufferInfo();

    public Recorder(Context c) { ctx = c.getApplicationContext(); }

    /** Quadros por segundo que chegam de verdade (câmera lenta: 120/240 com o relógio esticado). 0 = o próprio fps. */
    public int operatingRate;
    /** Câmera lenta direta: o arquivo estica o relógio (120 qps reais tocando a 30 = 4×). */
    public float timeScale = 1f;

    public Surface prepare(int w, int h, int fps, boolean hevc, int bitrate, boolean hlg, int channels, int orientation) throws Exception {
        orientationHint = orientation;
        fpsParam = Math.max(1, fps);
        String mime = apv ? MediaFormat.MIMETYPE_VIDEO_APV : (hevc || hlg ? MediaFormat.MIMETYPE_VIDEO_HEVC : MediaFormat.MIMETYPE_VIDEO_AVC);
        MediaFormat f = MediaFormat.createVideoFormat(mime, w, h);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        // sem isto o codificador sobe o clock só para o fps declarado (30) e engasga com 120 quadros/s chegando
        if (operatingRate > fps) {
            f.setInteger(MediaFormat.KEY_OPERATING_RATE, operatingRate);
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
        }
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
        if (apv) {
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.APVProfile422_10);
            f.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.APVLevel5Band0);
            f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709);
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
            f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
        } else if (hlg) {
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10);
            f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020);
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG);
            f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
        } else {
            f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709);
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
            f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
        }
        venc = MediaCodec.createEncoderByType(mime);
        venc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        input = venc.createInputSurface();

        hasAudio = channels > 0;
        if (hasAudio) {
            MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AudioInput.SR, channels);
            af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            af.setInteger(MediaFormat.KEY_BIT_RATE, channels == 2 ? 256_000 : 128_000);
            af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            aenc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            aenc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }

        return input;
    }

    private void openMuxer() throws Exception {
        baseName = MediaSaver.name("mp4");
        uri = MediaSaver.insert(ctx, baseName, "video/mp4", true);
        if (uri == null) throw new IllegalStateException("sem acesso à galeria");
        pfd = ctx.getContentResolver().openFileDescriptor(uri, "rw");
        mux = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        mux.setOrientationHint(orientationHint);
    }

    /**
     * REC apertado com pré-REC ligado: abre o arquivo e despeja o anel (vídeo+áudio já
     * codificados) com o tempo rebaseado no primeiro pacote; o fluxo ao vivo continua.
     */
    public void beginTake(int orientation) throws Exception {
        synchronized (mx) {
            orientationHint = orientation;
            openMuxer();
            rolling = false;
            live = true;
            if (vFmt != null) vTrack = mux.addTrack(vFmt);
            if (aFmt != null) aTrack = mux.addTrack(aFmt);
            if (vTrack < 0 || (hasAudio && aTrack < 0)) throw new IllegalStateException("sem formato de trilha");
            mux.start();
            muxing = true;
            muxBaseUs = ringV.isEmpty() ? 0 : ringV.peekFirst().us;
            for (Pkt p : ringV) writeDirect(true, p);
            for (Pkt p : ringA) writeDirect(false, p);
            ringV.clear();
            ringA.clear();
        }
    }

    private void writeDirect(boolean video, Pkt p) {
        long us = Math.max(0, p.us - muxBaseUs);
        if (video) { if (us <= lastMuxV) us = lastMuxV + 1; lastMuxV = us; }
        else { if (us <= lastMuxA) us = lastMuxA + 1; lastMuxA = us; }
        MediaCodec.BufferInfo o = new MediaCodec.BufferInfo();
        o.set(0, p.data.length, us, p.flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM & ~MediaCodec.BUFFER_FLAG_CODEC_CONFIG);
        mux.writeSampleData(video ? vTrack : aTrack, ByteBuffer.wrap(p.data), o);
    }

    /** Desiste do pré-REC sem abrir arquivo (troca de modo/formato, pausa). */
    public void discard() {
        synchronized (mx) { ringV.clear(); ringA.clear(); }
        try { if (venc != null) venc.release(); } catch (Exception ignored) { }
        try { if (aenc != null) aenc.release(); } catch (Exception ignored) { }
        try { if (input != null) input.release(); } catch (Exception ignored) { }
    }

    public void start() {
        if (!rolling) {
            try { synchronized (mx) { openMuxer(); } } catch (Exception e) { throw new RuntimeException(e); }
        }
        venc.start();
        if (hasAudio) {
            aenc.start();
            synchronized (aLock) { aOpen = true; }
        }
        vThread = new Thread(() -> {
            try {
                while (!drain(venc, vi, true, 10_000)) { /* até o fim do fluxo */ }
            } catch (Exception e) {
                Log.e(T, "video", e);
            }
        }, "venc");
        vThread.start();
    }

    /** Chamado pela thread do microfone. */
    public void onPcm(byte[] b, int len, long pts) {
        synchronized (aLock) {
            if (!aOpen || t0 < 0 || pts < t0) return;
            try {
                int i = aenc.dequeueInputBuffer(3000);
                if (i >= 0) {
                    ByteBuffer bb = aenc.getInputBuffer(i);
                    bb.clear();
                    int n = Math.min(len, bb.remaining());
                    bb.put(b, 0, n);
                    aenc.queueInputBuffer(i, 0, n, (pts - t0) / 1000, 0);
                }
                drain(aenc, ai, false, 0);
            } catch (Exception e) {
                Log.w(T, "audio", e);
            }
        }
    }

    /** Retorna true no fim do fluxo. */
    private boolean drain(MediaCodec c, MediaCodec.BufferInfo bi, boolean video, long timeoutUs) {
        while (true) {
            int o = c.dequeueOutputBuffer(bi, timeoutUs);
            if (o == MediaCodec.INFO_TRY_AGAIN_LATER) return false;
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (rolling && !live) {
                    synchronized (mx) { if (video) vFmt = c.getOutputFormat(); else aFmt = c.getOutputFormat(); }
                } else addTrack(video, c.getOutputFormat());
                SampleSink sk = sink;
                if (sk != null) {
                    try {
                        if (video) sk.onVideoFormat(c.getOutputFormat()); else sk.onAudioFormat(c.getOutputFormat());
                    } catch (Exception ignored) { }
                }
                continue;
            }
            if (o < 0) continue;
            ByteBuffer buf = c.getOutputBuffer(o);
            boolean eos = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bi.size > 0 && buf != null) {
                long us = bi.presentationTimeUs;
                boolean keep = true;
                if (video) {
                    long ns = us * 1000;
                    if (t0 < 0) t0 = ns;
                    if (ns < t0) keep = false;
                    us = (long) ((ns - t0) / 1000 * (double) timeScale);
                    if (us <= lastV) us = lastV + 1;
                    if (keep) { lastV = us; vFrames++; }
                } else {
                    if (us <= lastA) us = lastA + 1;
                    lastA = us;
                }
                SampleSink sk2 = sink;
                if (sk2 != null && keep) {
                    try {
                        ByteBuffer dup = buf.duplicate();
                        dup.position(bi.offset);
                        byte[] data = new byte[bi.size];
                        dup.get(data);
                        if (video) sk2.onVideo(data, us, (bi.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0);
                        else sk2.onAudio(data, us);
                    } catch (Exception ignored) { }
                }
                if (rolling && !live) {
                    ByteBuffer dup = buf.duplicate();
                    dup.position(bi.offset);
                    byte[] data = new byte[bi.size];
                    dup.get(data);
                    ringAdd(video, new Pkt(data, us, bi.flags));
                } else if (keep) write(video, buf, bi, us);
            }
            c.releaseOutputBuffer(o, false);
            if (eos) return true;
        }
    }

    private void addTrack(boolean video, MediaFormat f) {
        synchronized (mx) {
            if (video) vTrack = mux.addTrack(f);
            else aTrack = mux.addTrack(f);
            if (!muxing && vTrack >= 0 && (!hasAudio || aTrack >= 0)) {
                mux.start();
                muxing = true;
                for (Object[] p : pending) {
                    boolean v = (Boolean) p[0];
                    mux.writeSampleData(v ? vTrack : aTrack, (ByteBuffer) p[1], (MediaCodec.BufferInfo) p[2]);
                }
                pending.clear();
            }
        }
    }

    private void ringAdd(boolean video, Pkt p) {
        ArrayDeque<Pkt> ring = video ? ringV : ringA;
        synchronized (mx) {
            ring.addLast(p);
            long cut = p.us - preRollSecs * 1_000_000L;
            while (ring.size() > 1 && ring.peekFirst().us < cut) ring.pollFirst();
            if (video) {
                while (ring.size() > 1 && (ring.peekFirst().flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) == 0) ring.pollFirst();
            }
            while (ring.size() > 4000) ring.pollFirst();
        }
    }

    private void write(boolean video, ByteBuffer buf, MediaCodec.BufferInfo bi, long us) {
        synchronized (mx) {
            if (muxBaseUs != Long.MIN_VALUE) {
                us = Math.max(0, us - muxBaseUs);
                if (video) { if (us <= lastMuxV) us = lastMuxV + 1; lastMuxV = us; }
                else { if (us <= lastMuxA) us = lastMuxA + 1; lastMuxA = us; }
            }
            MediaCodec.BufferInfo o = new MediaCodec.BufferInfo();
            o.set(0, bi.size, us, bi.flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            buf.position(bi.offset);
            buf.limit(bi.offset + bi.size);
            if (!muxing) {
                if (pending.size() > 900) return;
                ByteBuffer copy = ByteBuffer.allocateDirect(bi.size);
                copy.put(buf);
                copy.flip();
                pending.add(new Object[]{video, copy, o});
                return;
            }
            mux.writeSampleData(video ? vTrack : aTrack, buf, o);
        }
    }

    public long elapsedUs() { return Math.max(lastV, 0); }

    /** Fecha o take em segundo plano. O chamador já parou de mandar quadros para a Surface. */
    public void stop(Callback cb) {
        Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String err = null;
            try { venc.signalEndOfInputStream(); } catch (Exception e) { Log.w(T, "eos", e); }
            try { if (vThread != null) vThread.join(4000); } catch (InterruptedException ignored) { }
            if (hasAudio) {
                synchronized (aLock) {
                    aOpen = false;
                    try {
                        int i = aenc.dequeueInputBuffer(20_000);
                        if (i >= 0) aenc.queueInputBuffer(i, 0, 0, Math.max(0, lastA + 1), MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        long end = SystemClock.uptimeMillis() + 1500;
                        while (!drain(aenc, ai, false, 10_000) && SystemClock.uptimeMillis() < end) { /* esvazia */ }
                    } catch (Exception e) {
                        Log.w(T, "audio eos", e);
                    }
                }
            }
            boolean ok = false;
            synchronized (mx) {
                try {
                    if (muxing) {
                        mux.stop();
                        ok = vFrames > 0;
                    } else {
                        err = vFrames == 0 ? "nenhum quadro chegou ao encoder" : "o áudio não iniciou";
                    }
                } catch (Exception e) {
                    err = e.getMessage();
                }
                try { mux.release(); } catch (Exception ignored) { }
            }
            try { venc.stop(); } catch (Exception ignored) { }
            venc.release();
            if (aenc != null) {
                try { aenc.stop(); } catch (Exception ignored) { }
                aenc.release();
            }
            input.release();
            try { pfd.close(); } catch (Exception ignored) { }
            if (ok) {
                MediaSaver.publish(ctx, uri);
                if (tcSidecar && baseName != null && vFrames > 0) {
                    try {
                        StringBuilder sb = new StringBuilder();
                        sb.append("# LinceCam timecode · ").append(fpsParam).append(" fps · ").append(vFrames).append(" quadros\n");
                        for (int i = 0; i < vFrames; i++) {
                            int fr = i % fpsParam, sec = (i / fpsParam) % 60, min = (i / fpsParam / 60) % 60, hr = i / fpsParam / 3600;
                            sb.append(i + 1).append('\t');
                            sb.append(String.format(java.util.Locale.US, "%02d:%02d:%02d:%02d", hr, min, sec, fr)).append('\n');
                        }
                        MediaSaver.saveBytes(ctx, baseName.replace(".mp4", ".tc.txt"), "text/plain", sb.toString().getBytes("UTF-8"));
                    } catch (Exception ignored) { }
                }
            } else MediaSaver.delete(ctx, uri);
            final boolean fok = ok;
            final String ferr = err;
            ui.post(() -> cb.onFinished(uri, fok, ferr));
        }, "rec-stop").start();
    }

    /** Desiste antes de começar (erro no meio da preparação). */
    public void abort() {
        try { if (venc != null) venc.release(); } catch (Exception ignored) { }
        try { if (aenc != null) aenc.release(); } catch (Exception ignored) { }
        try { if (mux != null) mux.release(); } catch (Exception ignored) { }
        try { if (pfd != null) pfd.close(); } catch (Exception ignored) { }
        if (uri != null) MediaSaver.delete(ctx, uri);
    }
}
