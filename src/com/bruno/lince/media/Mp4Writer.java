package com.bruno.lince.media;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.view.Surface;

import java.io.FileDescriptor;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * MP4 feito fora do tempo real (revelação RAW, exportação do editor): vídeo por Surface (GL desenha nela)
 * e áudio PCM 16 bits que vira AAC. Guarda amostras até as duas trilhas existirem e só então liga o muxer.
 */
public final class Mp4Writer {
    private final MediaCodec venc;
    private MediaCodec aenc;
    private final MediaMuxer mux;
    private final Surface input;
    private int vTrack = -1, aTrack = -1;
    private boolean started, vEos, aEos, vSignaled;
    private final boolean hasAudio;
    private final int aCh, aRate;
    private long aFrames;
    private final List<Object[]> pending = new ArrayList<>();
    private final MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();

    public Mp4Writer(FileDescriptor fd, int w, int h, int fps, int bitrate, boolean hevc, int audioCh, int audioRate) throws Exception {
        String mime = hevc ? MediaFormat.MIMETYPE_VIDEO_HEVC : MediaFormat.MIMETYPE_VIDEO_AVC;
        MediaFormat f = MediaFormat.createVideoFormat(mime, w, h);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
        f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709);
        f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
        f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
        venc = MediaCodec.createEncoderByType(mime);
        venc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        input = venc.createInputSurface();
        venc.start();
        hasAudio = audioCh > 0;
        aCh = audioCh;
        aRate = audioRate;
        if (hasAudio) {
            MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, audioRate, audioCh);
            af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            af.setInteger(MediaFormat.KEY_BIT_RATE, audioCh == 2 ? 256_000 : 128_000);
            af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 << 16);
            aenc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            aenc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            aenc.start();
        }
        mux = new MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
    }

    public Surface surface() { return input; }

    /** Tira o que o encoder de vídeo já produziu (chamar depois de cada quadro). */
    public void drainVideo(boolean end) {
        if (end && !vSignaled) { vSignaled = true; venc.signalEndOfInputStream(); }
        drain(venc, true, end ? 10_000 : 0, end);
    }

    /** Áudio intercalado em PCM 16 bits little-endian, no tempo contínuo do arquivo. */
    public void writePcm(byte[] pcm, int off, int len) {
        if (!hasAudio) return;
        int pos = off, endPos = off + len;
        while (pos < endPos) {
            int i = aenc.dequeueInputBuffer(10_000);
            if (i < 0) { drain(aenc, false, 0, false); continue; }
            ByteBuffer b = aenc.getInputBuffer(i);
            b.clear();
            int n = Math.min(b.remaining() - (b.remaining() % (2 * aCh)), endPos - pos);
            b.put(pcm, pos, n);
            long pts = aFrames * 1_000_000L / aRate;
            aenc.queueInputBuffer(i, 0, n, pts, 0);
            aFrames += n / (2 * aCh);
            pos += n;
            drain(aenc, false, 0, false);
        }
    }

    public long audioUs() { return hasAudio ? aFrames * 1_000_000L / aRate : 0; }

    private void endAudio() {
        if (!hasAudio || aEos) return;
        int i;
        while ((i = aenc.dequeueInputBuffer(10_000)) < 0) drain(aenc, false, 0, false);
        aenc.queueInputBuffer(i, 0, 0, aFrames * 1_000_000L / aRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        drain(aenc, false, 10_000, true);
    }

    private void drain(MediaCodec c, boolean video, long timeoutUs, boolean untilEos) {
        while (true) {
            int ix = c.dequeueOutputBuffer(bi, timeoutUs);
            if (ix == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!untilEos) return;
                continue;
            }
            if (ix == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (video) vTrack = mux.addTrack(c.getOutputFormat());
                else aTrack = mux.addTrack(c.getOutputFormat());
                maybeStart();
                continue;
            }
            if (ix < 0) continue;
            ByteBuffer out = c.getOutputBuffer(ix);
            boolean eos = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            if (bi.size > 0 && (bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && out != null) {
                int track = video ? vTrack : aTrack;
                if (started) {
                    mux.writeSampleData(track, out, bi);
                } else {
                    ByteBuffer copy = ByteBuffer.allocate(bi.size);
                    out.position(bi.offset);
                    out.limit(bi.offset + bi.size);
                    copy.put(out).flip();
                    MediaCodec.BufferInfo b2 = new MediaCodec.BufferInfo();
                    b2.set(0, bi.size, bi.presentationTimeUs, bi.flags);
                    pending.add(new Object[]{video, copy, b2});
                }
            }
            c.releaseOutputBuffer(ix, false);
            if (eos) {
                if (video) vEos = true; else aEos = true;
                return;
            }
        }
    }

    private void maybeStart() {
        if (started || vTrack < 0 || (hasAudio && aTrack < 0)) return;
        mux.start();
        started = true;
        for (Object[] p : pending) mux.writeSampleData((Boolean) p[0] ? vTrack : aTrack, (ByteBuffer) p[1], (MediaCodec.BufferInfo) p[2]);
        pending.clear();
    }

    public void finish() {
        try {
            if (!vEos) drainVideo(true);
            endAudio();
        } finally {
            try { venc.stop(); } catch (Exception ignored) { }
            venc.release();
            if (aenc != null) { try { aenc.stop(); } catch (Exception ignored) { } aenc.release(); }
            try { if (started) mux.stop(); } catch (Exception ignored) { }
            mux.release();
            input.release();
        }
    }

    public void abort() {
        try { venc.stop(); } catch (Exception ignored) { }
        venc.release();
        if (aenc != null) { try { aenc.stop(); } catch (Exception ignored) { } aenc.release(); }
        try { mux.release(); } catch (Exception ignored) { }
        input.release();
    }
}
