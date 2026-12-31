package com.bruno.lince.editor;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Mixer em fluxo da linha do tempo: som dos clipes (com volume, mudo, dissolver/fade) + trilha sonora com
 * abaixamento automático quando há fala/som nos clipes. Sai em PCM 16 bits, 48 kHz, estéreo, a partir de
 * qualquer instante. A mesma classe alimenta a prévia (AudioTrack) e a exportação (AAC).
 */
final class AudioMix {
    static final int RATE = 48000;
    private static final String T = "LinceEdit";
    private final Context ctx;
    private final Project p;
    private final long[] st;
    private final Source[] srcs;
    private Source music;
    private long pos; // quadros de saída desde o início da linha do tempo
    private final long total;
    private float duckGain = 1f, env;

    AudioMix(Context c, Project project, long startUs) {
        ctx = c.getApplicationContext();
        p = project;
        st = p.starts();
        srcs = new Source[p.clips.size()];
        pos = startUs * RATE / 1_000_000L;
        total = p.durationUs() * RATE / 1_000_000L;
        if (p.music != null) {
            music = Source.open(ctx, p.music, startUs + p.musicInUs, 1f);
        }
    }

    boolean done() { return pos >= total; }

    /** Preenche `frames` quadros estéreo intercalados em out (2×frames shorts). Silêncio depois do fim. */
    void read(short[] out, int frames) {
        float[] mixC = new float[frames * 2], tmp = new float[frames * 2];
        long t0 = pos * 1_000_000L / RATE, t1 = (pos + frames) * 1_000_000L / RATE;
        for (int i = 0; i < srcs.length; i++) {
            Project.Clip c = p.clips.get(i);
            long a = st[i], b = st[i] + c.lenUs();
            if (t0 >= b) {
                if (srcs[i] != null) { srcs[i].release(); srcs[i] = null; }
                continue;
            }
            if (a - t0 > 1_500_000) continue; // longe demais: abre ~1,5 s antes (abrir em cima da hora engasga o som)
            if (c.mute || c.volume <= 0.001f) continue;
            if (srcs[i] == null) {
                long localStart = Math.max(0, t0 - a);
                srcs[i] = Source.open(ctx, c.uri, c.inUs + (long) (localStart * c.speed), c.speed);
                if (srcs[i] != null && t0 < a) srcs[i].pad = (int) ((a - t0) * RATE / 1_000_000L);
            }
            Source s = srcs[i];
            if (s == null) continue;
            s.read(tmp, frames);
            for (int k = 0; k < frames; k++) {
                long t = (pos + k) * 1_000_000L / RATE;
                float g = c.volume * clipEnvelope(i, t);
                mixC[2 * k] += tmp[2 * k] * g;
                mixC[2 * k + 1] += tmp[2 * k + 1] * g;
            }
        }
        float[] mixM = null;
        if (music != null) {
            mixM = new float[frames * 2];
            music.read(mixM, frames);
        }
        long totalUs = p.durationUs();
        for (int k = 0; k < frames; k++) {
            long t = (pos + k) * 1_000_000L / RATE;
            float l = mixC[2 * k], r = mixC[2 * k + 1];
            if (mixM != null) {
                // abaixamento: segue o nível do som dos clipes (ataque rápido, soltura lenta)
                float lvl = Math.abs(l) + Math.abs(r);
                env = lvl > env ? env + (lvl - env) * 0.004f : env + (lvl - env) * 0.00004f;
                float want = p.duck && env > 0.035f ? 0.28f : 1f;
                duckGain += (want - duckGain) * (want < duckGain ? 0.0006f : 0.00008f);
                float mg = p.musicVol * duckGain * Math.min(1f, t / 1_000_000f) * Math.min(1f, Math.max(0, (totalUs - t) / 2_000_000f));
                l += mixM[2 * k] * mg;
                r += mixM[2 * k + 1] * mg;
            }
            if (t >= totalUs) { l = 0; r = 0; }
            out[2 * k] = soft(l);
            out[2 * k + 1] = soft(r);
        }
        pos += frames;
    }

    /** Ganho do clipe i no instante t pelas transições (casa com o que o VideoEngine desenha). */
    private float clipEnvelope(int i, long t) {
        Project.Clip c = p.clips.get(i);
        long a = st[i], b = st[i] + c.lenUs();
        float g = 1f;
        if (i > 0) {
            Project.Clip prev = p.clips.get(i - 1);
            if (prev.transition == Project.T_DISSOLVE) {
                long ov = st[i - 1] + prev.lenUs() - a;
                if (ov > 0 && t - a < ov) g *= (t - a) / (float) ov;
            } else if (prev.transition == Project.T_FADE && t - a < Project.FADE_US) g *= (t - a) / (float) Project.FADE_US;
            else if (t - a < 15_000) g *= (t - a) / 15_000f; // micro-fade contra estalo no corte seco
        }
        if (i + 1 < p.clips.size()) {
            if (c.transition == Project.T_DISSOLVE) {
                long ov = b - st[i + 1];
                if (ov > 0 && t > st[i + 1]) g *= (b - t) / (float) ov;
            } else if (c.transition == Project.T_FADE && b - t < Project.FADE_US) g *= (b - t) / (float) Project.FADE_US;
            else if (b - t < 15_000) g *= (b - t) / 15_000f;
        } else if (b - t < 500_000) g *= (b - t) / 500_000f;
        return Math.max(0f, Math.min(1f, g));
    }

    /** Limitador suave: passa limpo até ~0,8 e arredonda o resto em vez de estourar. */
    private static short soft(float x) {
        float a = Math.abs(x);
        if (a > 0.8f) a = 0.8f + 0.2f * (float) Math.tanh((a - 0.8f) / 0.2f);
        return (short) Math.round(Math.copySign(a, x) * 32767f);
    }

    void release() {
        for (int i = 0; i < srcs.length; i++) if (srcs[i] != null) { srcs[i].release(); srcs[i] = null; }
        if (music != null) { music.release(); music = null; }
    }

    // ── fonte: decodifica uma trilha de áudio e reamostra para 48 kHz estéreo ──

    static final class Source {
        private final MediaExtractor ex = new MediaExtractor();
        private MediaCodec dec;
        private final MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        private int rate = RATE, ch = 2;
        private final double step;
        private double frac; // posição fracionária entre buf[0] e buf[1]
        private float[] buf = new float[0]; // quadros de entrada estéreo ainda não consumidos
        private int bufLen; // em quadros
        private boolean inEos, outEos;
        int pad; // quadros de silêncio antes de começar

        private Source(double speed) { step = speed; }

        static Source open(Context c, Uri u, long startUs, float speed) {
            Source s = new Source(speed);
            try {
                s.ex.setDataSource(c, u, null);
                MediaFormat f = null;
                for (int i = 0; i < s.ex.getTrackCount(); i++) {
                    MediaFormat tf = s.ex.getTrackFormat(i);
                    if (tf.getString(MediaFormat.KEY_MIME).startsWith("audio/")) { s.ex.selectTrack(i); f = tf; break; }
                }
                if (f == null) { s.ex.release(); return null; }
                s.rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                s.ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                s.dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
                s.dec.configure(f, null, null, 0);
                s.dec.start();
                if (startUs > 0) {
                    s.ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    s.skipUntil = startUs;
                }
                return s;
            } catch (Exception e) {
                Log.w(T, "áudio " + u, e);
                s.release();
                return null;
            }
        }

        private long skipUntil = -1;

        /** Lê `frames` quadros de saída (48 kHz estéreo, float −1..1). */
        void read(float[] out, int frames) {
            int k = 0;
            while (k < frames && pad > 0) { out[2 * k] = 0; out[2 * k + 1] = 0; k++; pad--; }
            double ratio = rate / (double) RATE * step;
            for (; k < frames; k++) {
                while (bufLen < 2 + (int) frac && !outEos) decodeMore();
                if (bufLen < 2) { out[2 * k] = 0; out[2 * k + 1] = 0; continue; }
                int i0 = (int) frac;
                float f = (float) (frac - i0);
                out[2 * k] = buf[2 * i0] + (buf[2 * i0 + 2] - buf[2 * i0]) * f;
                out[2 * k + 1] = buf[2 * i0 + 1] + (buf[2 * i0 + 3] - buf[2 * i0 + 1]) * f;
                frac += ratio;
                int drop = (int) frac;
                if (drop > 0 && drop <= bufLen - 1) {
                    System.arraycopy(buf, 2 * drop, buf, 0, 2 * (bufLen - drop));
                    bufLen -= drop;
                    frac -= drop;
                }
            }
        }

        private void decodeMore() {
            if (dec == null) { outEos = true; return; }
            for (int guard = 0; guard < 50; guard++) {
                if (!inEos) {
                    int ii = dec.dequeueInputBuffer(2000);
                    if (ii >= 0) {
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
                int oi = dec.dequeueOutputBuffer(bi, 4000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    continue;
                }
                if (oi < 0) continue;
                boolean eos = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                ByteBuffer ob = dec.getOutputBuffer(oi);
                if (bi.size > 0 && ob != null) {
                    ob.position(bi.offset);
                    ob.limit(bi.offset + bi.size);
                    ShortBuffer sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer();
                    int n = sb.remaining() / ch;
                    int skip = 0;
                    if (skipUntil >= 0) {
                        long endUs = bi.presentationTimeUs + n * 1_000_000L / rate;
                        if (endUs <= skipUntil) skip = n;
                        else if (bi.presentationTimeUs < skipUntil) skip = (int) ((skipUntil - bi.presentationTimeUs) * rate / 1_000_000L);
                        if (skip < n) skipUntil = -1;
                    }
                    int add = n - skip;
                    if (add > 0) {
                        if (buf.length < 2 * (bufLen + add)) {
                            float[] nb = new float[2 * (bufLen + add) + 8192];
                            System.arraycopy(buf, 0, nb, 0, 2 * bufLen);
                            buf = nb;
                        }
                        for (int j = skip; j < n; j++) {
                            float l = sb.get(j * ch) / 32768f;
                            float r = ch > 1 ? sb.get(j * ch + 1) / 32768f : l;
                            buf[2 * bufLen] = l;
                            buf[2 * bufLen + 1] = r;
                            bufLen++;
                        }
                    }
                }
                dec.releaseOutputBuffer(oi, false);
                if (eos) outEos = true;
                return;
            }
        }

        /** Lê o arquivo inteiro em mono a `rate` Hz (para a análise de batida). Limita a maxSecs. */
        static float[] readMono(Context c, Uri u, int outRate, int maxSecs) {
            Source s = open(c, u, 0, 1f);
            if (s == null) return new float[0];
            try {
                int frames = outRate * maxSecs;
                float[] st = new float[2 * 4096];
                float[] mono = new float[frames];
                int got = 0;
                double ratio = s.rate / (double) RATE;
                // lê a 48k e decima
                int dec = Math.max(1, RATE / outRate);
                int k = 0;
                while (got < frames) {
                    s.read(st, 4096);
                    for (int j = 0; j < 4096 && got < frames; j++, k++) {
                        if (k % dec == 0) mono[got++] = (st[2 * j] + st[2 * j + 1]) * 0.5f;
                    }
                    if (s.outEos && s.bufLen < 2) break;
                }
                float[] r = new float[got];
                System.arraycopy(mono, 0, r, 0, got);
                return r;
            } finally {
                s.release();
            }
        }

        void release() {
            try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) { }
            dec = null;
            try { ex.release(); } catch (Exception ignored) { }
        }
    }
}
