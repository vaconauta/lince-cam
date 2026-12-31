package com.bruno.lince.editor;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.opengl.EGLSurface;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;

import com.bruno.lince.media.Egl;

/**
 * Prévia em tempo real: uma thread GL desenha a linha do tempo numa Surface (SurfaceView) e outra alimenta o
 * AudioTrack. O relógio é o áudio (quadros já tocados), então imagem e som não escorregam.
 */
final class Player {
    interface Listener { void onTime(long us, boolean playing); }

    private final Context ctx;
    private volatile Project p;
    private final Listener L;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Thread gl, au;
    private volatile Surface surface;
    private volatile int sw, sh;
    private volatile boolean alive, playing, dirty = true, projectChanged;
    private volatile long timeUs, playStartUs, seekReq = -1;
    private volatile long playStartNs;
    private volatile AudioTrack track;
    private volatile long trackBaseFrames;
    private long lastFrameNs, statNs, worst;
    private volatile long lastPlayT = -1;
    private int nFrames, stalls;

    Player(Context c, Project project, Listener l) {
        ctx = c.getApplicationContext();
        p = project.copy();
        L = l;
    }

    long time() { return timeUs; }
    boolean isPlaying() { return playing; }

    void setSurface(Surface s, int w, int h) {
        stopGl();
        surface = s;
        sw = w;
        sh = h;
        if (s != null) startGl();
    }

    /** Projeto mudou (corte, look, transição...): redesenha e, se tocando, reinicia o som do ponto atual. */
    void changed(Project master) {
        p = master.copy();
        projectChanged = true;
        dirty = true;
        if (playing) { long t = timeUs; pause(); play(t); }
    }

    void seek(long us) {
        us = Math.max(0, Math.min(us, p.durationUs()));
        boolean was = playing;
        if (was) pause();
        timeUs = us;
        seekReq = us;
        dirty = true;
        if (was) play(us);
        else post();
    }

    void toggle() { if (playing) pause(); else play(timeUs >= p.durationUs() - 50_000 ? 0 : timeUs); }

    void play(long fromUs) {
        if (p.clips.isEmpty()) return;
        timeUs = fromUs;
        playStartUs = fromUs;
        playStartNs = System.nanoTime();
        lastPlayT = -1;
        playing = true;
        startAudio(fromUs);
        post();
    }

    void pause() {
        playing = false;
        stopAudio();
        dirty = true;
        post();
    }

    private void post() {
        long t = timeUs;
        boolean pl = playing;
        ui.post(() -> L.onTime(t, pl));
    }

    private long clock() {
        AudioTrack t = track;
        if (t != null) {
            try {
                long played = (t.getPlaybackHeadPosition() & 0xFFFFFFFFL);
                if (played > 0) return playStartUs + played * 1_000_000L / AudioMix.RATE;
            } catch (Exception ignored) { }
            return playStartUs;
        }
        return playStartUs + (System.nanoTime() - playStartNs) / 1000;
    }

    // ── GL ──

    private void startGl() {
        alive = true;
        gl = new Thread(this::glLoop, "edit-preview");
        gl.start();
    }

    private void stopGl() {
        alive = false;
        if (gl != null) { try { gl.join(1500); } catch (InterruptedException ignored) { } gl = null; }
    }

    private void glLoop() {
        Egl egl = new Egl();
        EGLSurface es = egl.window(surface);
        egl.makeCurrent(es);
        VideoEngine ve = new VideoEngine(ctx, p);
        long lastPost = 0;
        try {
            while (alive) {
                if (projectChanged) { projectChanged = false; ve.setProject(p); }
                ve.edgeFades = playing;
                if (playing) {
                    long t = clock();
                    // relógio do áudio anda em degraus e às vezes recua uns ms: a imagem nunca volta tocando
                    if (t < lastPlayT && lastPlayT - t < 500_000) t = lastPlayT;
                    lastPlayT = t;
                    long dur = p.durationUs();
                    if (t >= dur) { t = dur; timeUs = t; ve.render(Math.max(0, t - 1000), sw, sh); egl.swap(es, -1); pause(); continue; }
                    timeUs = t;
                    long r0 = System.nanoTime();
                    ve.render(t, sw, sh);
                    egl.swap(es, -1);
                    long r1 = System.nanoTime();
                    // medidor: quadros, engasgos (>50 ms entre quadros) e pior intervalo, a cada 2 s
                    if (lastFrameNs > 0) {
                        long gap = (r1 - lastFrameNs) / 1_000_000;
                        if (gap > 50) stalls++;
                        if (gap > worst) worst = gap;
                    }
                    lastFrameNs = r1;
                    nFrames++;
                    if (r1 - statNs > 2_000_000_000L) {
                        if (statNs > 0) android.util.Log.i("LinceEdit", String.format(java.util.Locale.ROOT,
                                "PLAY t=%.1fs fps=%.1f engasgos=%d pior=%dms render=%.1fms", t / 1e6, nFrames / ((r1 - statNs) / 1e9), stalls, worst, (r1 - r0) / 1e6));
                        statNs = r1; nFrames = 0; stalls = 0; worst = 0;
                    }
                    if (System.currentTimeMillis() - lastPost > 50) { lastPost = System.currentTimeMillis(); post(); }
                } else if (dirty) {
                    dirty = false;
                    ve.render(timeUs, sw, sh);
                    egl.swap(es, -1);
                } else {
                    try { Thread.sleep(12); } catch (InterruptedException ignored) { }
                }
            }
        } catch (Exception e) {
            android.util.Log.e("LinceEdit", "prévia", e);
        } finally {
            ve.release();
            egl.destroy(es);
            egl.release();
        }
    }

    // ── áudio ──

    private void startAudio(long fromUs) {
        stopAudio();
        int min = AudioTrack.getMinBufferSize(AudioMix.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(AudioMix.RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(min * 4, 192000)) // ~1 s de folga contra engasgo
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        track = t;
        final AudioTrack tr = t;
        au = new Thread(() -> {
            AudioMix m = new AudioMix(ctx, p, fromUs);
            short[] buf = new short[2 * 1024];
            try {
                tr.play();
                while (playing && track == tr) {
                    m.read(buf, 1024);
                    int off = 0;
                    while (off < buf.length && playing && track == tr) {
                        int n = tr.write(buf, off, buf.length - off);
                        if (n < 0) break;
                        off += n;
                    }
                    if (m.done()) {
                        // completa com silêncio para o relógio seguir até o fim
                        java.util.Arrays.fill(buf, (short) 0);
                    }
                }
            } catch (Exception e) {
                android.util.Log.w("LinceEdit", "áudio prévia", e);
            } finally {
                m.release();
            }
        }, "edit-audio");
        au.start();
    }

    private void stopAudio() {
        AudioTrack t = track;
        track = null;
        if (t != null) {
            playStartUs = timeUs;
            playStartNs = System.nanoTime();
            try { t.pause(); t.flush(); } catch (Exception ignored) { }
        }
        if (au != null) { try { au.join(800); } catch (InterruptedException ignored) { } au = null; }
        if (t != null) t.release();
    }

    void release() {
        playing = false;
        stopAudio();
        stopGl();
    }

}
