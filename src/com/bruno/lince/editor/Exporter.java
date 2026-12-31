package com.bruno.lince.editor;

import android.content.Context;
import android.net.Uri;
import android.opengl.EGLSurface;
import android.os.ParcelFileDescriptor;

import com.bruno.lince.MediaSaver;
import com.bruno.lince.media.Egl;
import com.bruno.lince.media.Mp4Writer;

/** Exporta o projeto para Filmes/LinceCam: HEVC 1080p/4K, AAC 48 kHz estéreo, mais rápido que o tempo real. */
final class Exporter {
    interface Progress { boolean onProgress(float f); } // devolve false para cancelar

    /** Tamanho de saída: segue a orientação do primeiro clipe (vertical gera 9:16). */
    static int[] size(Context c, Project p) {
        boolean portrait = false;
        if (!p.clips.isEmpty()) {
            Project.Clip k = p.clips.get(0);
            int w = k.w, h = k.h;
            if (k.rotation % 180 != 0) { int t = w; w = h; h = t; }
            portrait = h > w;
        }
        int l = p.res == 1 ? 3840 : 1920, s = p.res == 1 ? 2160 : 1080;
        return portrait ? new int[]{s, l} : new int[]{l, s};
    }

    static Uri export(Context c, Project p, Progress prog) throws Exception {
        int[] sz = size(c, p);
        int w = sz[0], h = sz[1];
        int fps = p.fps;
        int bitrate = p.res == 1 ? 100_000_000 : 40_000_000;
        Uri uri = MediaSaver.insert(c, MediaSaver.name("mp4").replace("LINCE_", "LINCE_EDIT_"), "video/mp4", true);
        if (uri == null) throw new IllegalStateException("sem acesso à galeria");
        ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(uri, "rw");
        Mp4Writer mw = new Mp4Writer(pfd.getFileDescriptor(), w, h, fps, bitrate, true, 2, AudioMix.RATE);
        Egl egl = new Egl();
        EGLSurface es = egl.window(mw.surface());
        VideoEngine ve = null;
        AudioMix am = new AudioMix(c, p, 0);
        boolean ok = false;
        try {
            egl.makeCurrent(es);
            ve = new VideoEngine(c, p);
            long dur = p.durationUs();
            int frames = (int) Math.max(1, dur * fps / 1_000_000L);
            short[] pcm = new short[2 * 1024];
            byte[] bytes = new byte[pcm.length * 2];
            for (int k = 0; k < frames; k++) {
                long t = k * 1_000_000L / fps;
                ve.render(t, w, h);
                egl.swap(es, t * 1000);
                mw.drainVideo(false);
                long want = (k + 1) * 1_000_000L / fps;
                while (mw.audioUs() < want) {
                    am.read(pcm, 1024);
                    for (int i = 0; i < pcm.length; i++) { bytes[2 * i] = (byte) pcm[i]; bytes[2 * i + 1] = (byte) (pcm[i] >> 8); }
                    mw.writePcm(bytes, 0, bytes.length);
                }
                if (prog != null && k % 5 == 0 && !prog.onProgress(k / (float) frames)) throw new InterruptedException("cancelado");
            }
            mw.finish();
            ok = true;
        } finally {
            if (!ok) mw.abort();
            am.release();
            if (ve != null) ve.release();
            egl.destroy(es);
            egl.release();
            try { pfd.close(); } catch (Exception ignored) { }
            if (ok) MediaSaver.publish(c, uri);
            else MediaSaver.delete(c, uri);
        }
        return uri;
    }
}
