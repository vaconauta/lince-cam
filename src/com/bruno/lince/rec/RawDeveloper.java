package com.bruno.lince.rec;

import android.content.Context;
import android.net.Uri;
import android.opengl.EGLSurface;
import android.opengl.GLES30;
import android.os.ParcelFileDescriptor;

import com.bruno.lince.MediaSaver;
import com.bruno.lince.media.Egl;
import com.bruno.lince.media.Mp4Writer;

import java.io.File;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;

/**
 * Revela um take RAW na GPU e grava MP4: o RAW10 empacotado sobe como textura de bytes, o shader
 * desempacota, faz o demosaico, aplica o balanço do quadro e a matriz de cor do sensor (ForwardMatrix → sRGB)
 * e entrega em Rec.709 (curva fílmica) ou LINCE RAW LOG (para colorir). Áudio do WAV vira AAC.
 */
public final class RawDeveloper {
    public static final int OUT_169 = 0, OUT_43 = 1;

    public static Uri develop(Context c, RawTake t, int out, boolean log, float evOffset, RawTake.Progress p) throws Exception {
        int ow = out == OUT_43 ? 2880 : 3840, oh = 2160;
        Uri uri = MediaSaver.insert(c, MediaSaver.name("mp4").replace(".mp4", "_" + t.name + ".mp4"), "video/mp4", true);
        if (uri == null) throw new IllegalStateException("sem acesso à galeria");
        ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(uri, "rw");
        int aCh = t.audio() != null ? t.audioCh : 0;
        Mp4Writer mw = new Mp4Writer(pfd.getFileDescriptor(), ow, oh, t.fps, 120_000_000, true, aCh, 48000);
        Egl egl = new Egl();
        EGLSurface es = egl.window(mw.surface());
        boolean ok = false;
        try {
            egl.makeCurrent(es);
            int dem = Egl.link(VS, FS_DEMOSAIC), dev = Egl.link(VS, FS_DEVELOP);
            int[] tx = new int[2];
            GLES30.glGenTextures(2, tx, 0);
            int rawTex = tx[0], linTex = tx[1];
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawTex);
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8UI, t.stride, t.h, 0, GLES30.GL_RED_INTEGER, GLES30.GL_UNSIGNED_BYTE, null);
            nearest();
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, linTex);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, t.w, t.h, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
            int[] fb = new int[1];
            GLES30.glGenFramebuffers(1, fb, 0);
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb[0]);
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, linTex, 0);
            int fbs = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER);
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);

            float[] m = camToSrgb(t);
            float exp = (float) (autoExposure(t) * Math.pow(2, evOffset));
            int rx = (t.cfa == 1 || t.cfa == 3) ? 1 : 0, ry = (t.cfa == 2 || t.cfa == 3) ? 1 : 0;
            android.util.Log.i("LinceRaw", String.format(java.util.Locale.ROOT, "revelar %s %dx%d stride=%d cfa=%d black=%d white=%d exp=%.3f fbo=0x%x frames=%d neutral0=%s m=%s",
                    t.name, t.w, t.h, t.stride, t.cfa, t.black[0], t.white, exp, fbs, t.frames, java.util.Arrays.toString(t.neutral[0]), java.util.Arrays.toString(m)));

            ByteBuffer bb = ByteBuffer.allocateDirect(t.frameBytes);
            RandomAccessFile f = new RandomAccessFile(new File(t.dir, "frames.raw10"), "r");
            FileInputStream wav = t.audio() != null ? new FileInputStream(t.audio()) : null;
            if (wav != null) //noinspection ResultOfMethodCallIgnored
                wav.skip(44);
            byte[] abuf = new byte[48000 * 2 * Math.max(1, aCh) / t.fps + 64];
            long t0 = t.ts[0];
            // o áudio começou junto do primeiro quadro gravado; se começou depois, preenche com silêncio
            long lead = t.audioStartNs > 0 ? Math.max(0, t.audioStartNs - t0) : 0;
            if (aCh > 0 && lead > 0) {
                byte[] z = new byte[(int) (lead * 48000 / 1_000_000_000L) * 2 * aCh];
                mw.writePcm(z, 0, z.length);
            }
            try {
                for (int i = 0; i < t.frames; i++) {
                    t.readFrame(f.getChannel(), i, bb);
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawTex);
                    GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, t.stride, t.h, GLES30.GL_RED_INTEGER, GLES30.GL_UNSIGNED_BYTE, bb);
                    // 1) demosaico em linear, na resolução do sensor
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb[0]);
                    GLES30.glViewport(0, 0, t.w, t.h);
                    GLES30.glUseProgram(dem);
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawTex);
                    GLES30.glUniform1i(GLES30.glGetUniformLocation(dem, "uRaw"), 0);
                    GLES30.glUniform2i(GLES30.glGetUniformLocation(dem, "uSize"), t.w, t.h);
                    GLES30.glUniform2i(GLES30.glGetUniformLocation(dem, "uR"), rx, ry);
                    GLES30.glUniform2i(GLES30.glGetUniformLocation(dem, "uB"), 1 - rx, 1 - ry);
                    GLES30.glUniform4f(GLES30.glGetUniformLocation(dem, "uBlack"), t.black[0], t.black[1], t.black[2], t.black[3]);
                    GLES30.glUniform1f(GLES30.glGetUniformLocation(dem, "uWhite"), t.white);
                    float[] n = t.neutral[i];
                    GLES30.glUniform3f(GLES30.glGetUniformLocation(dem, "uWb"), n[1] / Math.max(1e-4f, n[0]), 1f, n[1] / Math.max(1e-4f, n[2]));
                    GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(dem, "uM"), 1, true, m, 0);
                    Egl.quad(dem);
                    // 2) curva e enquadramento no tamanho de saída
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
                    GLES30.glViewport(0, 0, ow, oh);
                    GLES30.glUseProgram(dev);
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, linTex);
                    GLES30.glUniform1i(GLES30.glGetUniformLocation(dev, "uImg"), 0);
                    GLES30.glUniform1f(GLES30.glGetUniformLocation(dev, "uExp"), exp);
                    GLES30.glUniform1f(GLES30.glGetUniformLocation(dev, "uLog"), log ? 1f : 0f);
                    float sy = (ow / (float) oh) < (t.w / (float) t.h) ? 1f : (t.w / (float) t.h) / (ow / (float) oh);
                    float sx = (ow / (float) oh) < (t.w / (float) t.h) ? (ow / (float) oh) / (t.w / (float) t.h) : 1f;
                    GLES30.glUniform2f(GLES30.glGetUniformLocation(dev, "uScale"), sx, sy);
                    GLES30.glUniform1f(GLES30.glGetUniformLocation(dev, "uFlip"), t.orientation == 180 ? 1f : 0f);
                    Egl.quad(dev);
                    egl.swap(es, t.ts[i] - t0);
                    mw.drainVideo(false);
                    // áudio até o fim deste quadro
                    if (wav != null) {
                        long wantUs = (i + 1 < t.frames ? t.ts[i + 1] - t0 : t.ts[i] - t0 + 1_000_000_000L / t.fps) / 1000;
                        while (mw.audioUs() < wantUs) {
                            int need = (int) Math.min(abuf.length, (wantUs - mw.audioUs()) * 48000 / 1_000_000L * 2 * aCh + 2 * aCh);
                            need -= need % (2 * aCh);
                            int r = wav.read(abuf, 0, need);
                            if (r <= 0) break;
                            mw.writePcm(abuf, 0, r - r % (2 * aCh));
                        }
                    }
                    if (p != null && !p.onProgress(i + 1, t.frames)) throw new InterruptedException("cancelado");
                }
            } finally {
                f.close();
                if (wav != null) wav.close();
            }
            ok = true;
        } finally {
            egl.destroy(es);
            egl.release();
            if (ok) mw.finish(); else mw.abort();
            pfd.close();
            if (ok) MediaSaver.publish(c, uri); else MediaSaver.delete(c, uri);
        }
        return uri;
    }

    private static void nearest() {
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    }

    /** Câmera (balanceada) → sRGB linear: XYZ(D50)→sRGB(D65, Bradford) × ForwardMatrix do iluminante mais perto de D65. */
    static float[] camToSrgb(RawTake t) {
        double[] fm = t.ill2 == 21 && t.fm2 != null ? t.fm2 : (t.fm1 != null ? t.fm1 : t.fm2);
        if (fm == null) return new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
        double[] x2s = {3.1338561, -1.6168667, -0.4906146, -0.9787684, 1.9161415, 0.0334540, 0.0719453, -0.2289914, 1.4052427};
        float[] m = new float[9];
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 3; c++) {
                double v = 0;
                for (int k = 0; k < 3; k++) v += x2s[r * 3 + k] * fm[k * 3 + c];
                m[r * 3 + c] = (float) v;
            }
        return m;
    }

    /** Exposição: leva a média geométrica da cena (miniatura do quadro do meio) ao cinza médio. */
    static double autoExposure(RawTake t) {
        try {
            android.graphics.Bitmap b = t.thumbnail(t.frames / 2);
            int w = b.getWidth(), h = b.getHeight();
            double sum = 0;
            int n = 0;
            for (int y = 0; y < h; y += 4)
                for (int x = 0; x < w; x += 4) {
                    int c = b.getPixel(x, y);
                    double l = (0.2126 * ((c >> 16) & 255) + 0.7152 * ((c >> 8) & 255) + 0.0722 * (c & 255)) / 255.0;
                    sum += Math.log(Math.max(1e-3, Math.pow(l, 2.2)));
                    n++;
                }
            double gm = Math.exp(sum / Math.max(1, n)) / 1.8; // a miniatura já tinha ganho 1,8
            return Math.max(0.5, Math.min(6, 0.16 / Math.max(1e-3, gm)));
        } catch (Exception e) {
            return 1.5;
        }
    }

    private static final String VS =
            "#version 300 es\n" +
            "in vec4 aPos; in vec2 aTex; out vec2 vTex;\n" +
            "void main(){ gl_Position = aPos; vTex = aTex; }\n";

    private static final String FS_DEMOSAIC =
            "#version 300 es\n" +
            "precision highp float; precision highp int; precision highp usampler2D;\n" +
            "uniform usampler2D uRaw; uniform ivec2 uSize; uniform ivec2 uR; uniform ivec2 uB;\n" +
            "uniform vec4 uBlack; uniform float uWhite; uniform vec3 uWb; uniform mat3 uM;\n" +
            "out vec4 o;\n" +
            "float px(ivec2 p){\n" +
            "  p = clamp(p, ivec2(0), uSize - 1);\n" +
            "  int g = (p.x >> 2) * 5;\n" +
            "  uint hi = texelFetch(uRaw, ivec2(g + (p.x & 3), p.y), 0).r;\n" +
            "  uint lo = texelFetch(uRaw, ivec2(g + 4, p.y), 0).r;\n" +
            "  float v = float((hi << 2u) | ((lo >> uint(2 * (p.x & 3))) & 3u));\n" +
            "  float bl = uBlack[(p.y & 1) * 2 + (p.x & 1)];\n" +
            "  return max(v - bl, 0.0) / (uWhite - bl);\n" +
            "}\n" +
            "void main(){\n" +
            "  ivec2 p = ivec2(gl_FragCoord.xy); p.y = uSize.y - 1 - p.y;\n" +
            "  ivec2 q = p & 1;\n" +
            "  float c = px(p);\n" +
            "  float l = px(p - ivec2(1, 0)), r = px(p + ivec2(1, 0)), u = px(p - ivec2(0, 1)), d = px(p + ivec2(0, 1));\n" +
            "  float n4 = (l + r + u + d) * 0.25;\n" +
            "  float d4 = (px(p + ivec2(1, 1)) + px(p - ivec2(1, 1)) + px(p + ivec2(1, -1)) + px(p + ivec2(-1, 1))) * 0.25;\n" +
            "  float h2 = (l + r) * 0.5, v2 = (u + d) * 0.5;\n" +
            "  vec3 rgb;\n" +
            "  if (q == uR) rgb = vec3(c, n4, d4);\n" +
            "  else if (q == uB) rgb = vec3(d4, n4, c);\n" +
            "  else if (q.y == uR.y) rgb = vec3(h2, c, v2);\n" +
            "  else rgb = vec3(v2, c, h2);\n" +
            "  o = vec4(max(uM * (rgb * uWb), 0.0), 1.0);\n" +
            "}\n";

    private static final String FS_DEVELOP =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "uniform sampler2D uImg; uniform float uExp; uniform float uLog; uniform vec2 uScale; uniform float uFlip;\n" +
            "in vec2 vTex; out vec4 o;\n" +
            "vec3 aces(vec3 x){ return clamp(x * (2.51 * x + 0.03) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0); }\n" +
            "void main(){\n" +
            "  vec2 uv = (vTex - 0.5) * uScale + 0.5;\n" +
            "  if (uFlip > 0.5) uv = 1.0 - uv;\n" +
            "  vec3 x = texture(uImg, uv).rgb * uExp;\n" +
            "  vec3 y;\n" +
            "  if (uLog > 0.5) y = clamp(0.42 + log2(max(x, vec3(1e-5)) / 0.18) / 14.0, 0.0, 1.0);\n" +
            "  else y = pow(aces(x * 1.6), vec3(1.0 / 2.2));\n" +
            "  o = vec4(y, 1.0);\n" +
            "}\n";
}
