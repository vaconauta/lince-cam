package com.bruno.lince.rec;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Um take de vídeo RAW gravado: lê quadros RAW10, gera miniatura e exporta CinemaDNG (DNG próprio, sem DngCreator). */
public final class RawTake {
    public interface Progress { boolean onProgress(int done, int total); }

    public final File dir;
    public final String name;
    public final int w, h, fps, frames, stride, frameBytes, cfa, white, orientation, dropped;
    public final int[] black = new int[4];
    public final double[] cm1, cm2, fm1, fm2;
    public final int ill1, ill2, audioCh;
    public final String model;
    public final long[] ts;
    public final float[][] neutral;
    public final long audioStartNs, firstNs;

    public RawTake(File dir) throws Exception {
        this.dir = dir;
        name = dir.getName();
        JSONObject m = new JSONObject(read(new File(dir, "meta.json")));
        w = m.getInt("w"); h = m.getInt("h"); fps = m.getInt("fps");
        frames = m.getInt("frames"); stride = m.getInt("stride"); frameBytes = m.getInt("frameBytes");
        cfa = m.getInt("cfa"); white = m.getInt("white"); orientation = m.optInt("orientation"); dropped = m.optInt("dropped");
        JSONArray b = m.getJSONArray("black");
        for (int i = 0; i < 4; i++) black[i] = b.getInt(i);
        cm1 = arr(m.optJSONArray("cm1")); cm2 = arr(m.optJSONArray("cm2"));
        fm1 = arr(m.optJSONArray("fm1")); fm2 = arr(m.optJSONArray("fm2"));
        ill1 = m.optInt("ill1", 21); ill2 = m.optInt("ill2", 17);
        audioCh = m.optInt("audioCh"); model = m.optString("model", "Android");
        audioStartNs = m.optLong("audioStartNs", -1); firstNs = m.optLong("firstNs", 0);
        ts = new long[frames];
        neutral = new float[frames][];
        List<String> lines = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(new File(dir, "frames.csv")))) {
            String l;
            r.readLine();
            while ((l = r.readLine()) != null) lines.add(l);
        }
        for (int i = 0; i < frames; i++) {
            String[] p = i < lines.size() ? lines.get(i).split(",") : null;
            ts[i] = p == null ? (long) (i * 1e9 / fps) : Long.parseLong(p[1]);
            neutral[i] = p == null ? new float[]{0.5f, 1f, 0.5f}
                    : new float[]{Float.parseFloat(p[4]), Float.parseFloat(p[5]), Float.parseFloat(p[6])};
        }
    }

    public static List<RawTake> list(Context c) {
        List<RawTake> out = new ArrayList<>();
        File[] ds = RawRecorder.rootDir(c).listFiles(File::isDirectory);
        if (ds == null) return out;
        java.util.Arrays.sort(ds, (a, b) -> b.getName().compareTo(a.getName()));
        for (File d : ds) {
            try { out.add(new RawTake(d)); } catch (Exception ignored) { /* take incompleto */ }
        }
        return out;
    }

    public double seconds() { return frames / (double) Math.max(1, fps); }
    public long sizeBytes() { return new File(dir, "frames.raw10").length(); }
    public File audio() { File f = new File(dir, "audio.wav"); return f.length() > 44 ? f : null; }

    public void delete() {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    private static String read(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static double[] arr(JSONArray a) {
        if (a == null || a.length() < 9) return null;
        double[] d = new double[9];
        for (int i = 0; i < 9; i++) d[i] = a.optDouble(i);
        return d;
    }

    // ── quadros ──

    /** Lê o quadro i (RAW10 empacotado, com o stride do ISP) para dentro de bb (direto). */
    public void readFrame(FileChannel ch, int i, ByteBuffer bb) throws IOException {
        bb.clear();
        bb.limit(frameBytes);
        long pos = (long) i * frameBytes;
        while (bb.hasRemaining()) {
            int n = ch.read(bb, pos + bb.position());
            if (n < 0) break;
        }
        bb.flip();
    }

    /** RAW10 → 16 bits (valor de 10 bits em cada short). 4 pixels a cada 5 bytes: 4 altos + 1 com os 2 bits baixos. */
    public void unpack(ByteBuffer src, short[] dst) {
        for (int y = 0; y < h; y++) {
            int row = y * stride, o = y * w;
            for (int x = 0; x < w; x += 4) {
                int b = row + (x >> 2) * 5;
                int lo = src.get(b + 4) & 0xff;
                dst[o + x] = (short) (((src.get(b) & 0xff) << 2) | (lo & 3));
                dst[o + x + 1] = (short) (((src.get(b + 1) & 0xff) << 2) | ((lo >> 2) & 3));
                dst[o + x + 2] = (short) (((src.get(b + 2) & 0xff) << 2) | ((lo >> 4) & 3));
                dst[o + x + 3] = (short) (((src.get(b + 3) & 0xff) << 2) | ((lo >> 6) & 3));
            }
        }
    }

    /** Miniatura rápida (binning 8×8 dos quadrados Bayer, WB do quadro, gama 2.2). */
    public Bitmap thumbnail(int frame) throws IOException {
        ByteBuffer bb = ByteBuffer.allocateDirect(frameBytes);
        try (RandomAccessFile f = new RandomAccessFile(new File(dir, "frames.raw10"), "r")) {
            readFrame(f.getChannel(), Math.max(0, Math.min(frames - 1, frame)), bb);
        }
        int tw = w / 8, th = h / 8;
        int[] px = new int[tw * th];
        float[] n = neutral[Math.max(0, Math.min(frames - 1, frame))];
        float bl = black[0], range = white - bl;
        // posição de R e B no quadrado 2×2 conforme o CFA (0 RGGB, 1 GRBG, 2 GBRG, 3 BGGR)
        int rx = (cfa == 1 || cfa == 3) ? 1 : 0, ry = (cfa == 2 || cfa == 3) ? 1 : 0;
        for (int ty = 0; ty < th; ty++) {
            for (int tx = 0; tx < tw; tx++) {
                int sx = tx * 8, sy = ty * 8;
                float r = px10(bb, sx + rx, sy + ry), b = px10(bb, sx + 1 - rx, sy + 1 - ry);
                float g = (px10(bb, sx + 1 - rx, sy + ry) + px10(bb, sx + rx, sy + 1 - ry)) * 0.5f;
                r = Math.max(0, (r - bl) / range) / n[0];
                g = Math.max(0, (g - bl) / range) / n[1];
                b = Math.max(0, (b - bl) / range) / n[2];
                float k = 1.8f; // abre um pouco: o RAW é escuro antes da curva
                int R = tone(r * k), G = tone(g * k), B = tone(b * k);
                px[ty * tw + tx] = 0xFF000000 | (R << 16) | (G << 8) | B;
            }
        }
        Bitmap bm = Bitmap.createBitmap(px, tw, th, Bitmap.Config.ARGB_8888);
        if (orientation == 180) {
            android.graphics.Matrix mx = new android.graphics.Matrix();
            mx.postRotate(180);
            bm = Bitmap.createBitmap(bm, 0, 0, tw, th, mx, true);
        }
        return bm;
    }

    private float px10(ByteBuffer bb, int x, int y) {
        int b = y * stride + (x >> 2) * 5;
        int lo = bb.get(b + 4) & 0xff;
        return ((bb.get(b + (x & 3)) & 0xff) << 2) | ((lo >> (2 * (x & 3))) & 3);
    }

    private static int tone(float v) {
        v = v / (1 + v * 0.25f);
        return Math.max(0, Math.min(255, (int) (Math.pow(Math.min(1f, v), 1 / 2.2) * 255)));
    }

    // ── CinemaDNG ──

    /** Exporta a sequência em DNG 16 bits (abre no DaVinci Resolve) + o WAV, em Download/LinceRAW/<take>/. */
    public void exportDng(Context c, Progress p) throws Exception {
        String rel = Environment.DIRECTORY_DOWNLOADS + "/LinceRAW/" + name + "/";
        ByteBuffer bb = ByteBuffer.allocateDirect(frameBytes);
        short[] px = new short[w * h];
        ByteBuffer out = ByteBuffer.allocate(w * h * 2).order(ByteOrder.LITTLE_ENDIAN);
        try (RandomAccessFile f = new RandomAccessFile(new File(dir, "frames.raw10"), "r")) {
            for (int i = 0; i < frames; i++) {
                readFrame(f.getChannel(), i, bb);
                unpack(bb, px);
                out.clear();
                out.asShortBuffer().put(px);
                Uri u = insert(c, rel, String.format(java.util.Locale.ROOT, "%s_%06d.dng", name, i), "image/x-adobe-dng");
                try (OutputStream os = c.getContentResolver().openOutputStream(u)) {
                    DngWriter.write(os, this, out.array(), neutral[i], i);
                }
                publish(c, u);
                if (p != null && !p.onProgress(i + 1, frames)) return;
            }
        }
        File a = audio();
        if (a != null) {
            Uri u = insert(c, rel, name + ".wav", "audio/wav");
            try (OutputStream os = c.getContentResolver().openOutputStream(u); FileInputStream in = new FileInputStream(a)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            publish(c, u);
        }
    }

    private static Uri insert(Context c, String rel, String file, String mime) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, file);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        // Download/ (e não DCIM): centenas de DNG não inundam a galeria e o PC acha tudo numa pasta só
        Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new IllegalStateException("sem acesso ao armazenamento");
        return u;
    }

    private static void publish(Context c, Uri u) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        c.getContentResolver().update(u, v, null, null);
    }
}
