package com.bruno.lince.develop;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.media.ExifInterface;

import com.bruno.lince.gl.Lut;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;

/** Aplica um look a uma foto na CPU (câmera: "look no arquivo"). Mantém os dados EXIF principais. */
public final class PhotoDev {
    private static final String[] TAGS = {
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
            ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_FLASH,
    };

    private PhotoDev() {}

    public static byte[] develop(Context ctx, byte[] jpeg, Develop d, Lut lut, float mix) throws Exception {
        ImageDecoder.Source src = ImageDecoder.createSource(ByteBuffer.wrap(jpeg));
        Bitmap b = ImageDecoder.decodeBitmap(src, (dec, info, s) -> {
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            dec.setMutableRequired(true);
        });
        apply(b, d, lut, mix);
        File tmp = File.createTempFile("dev", ".jpg", ctx.getCacheDir());
        try {
            try (FileOutputStream os = new FileOutputStream(tmp)) {
                b.compress(Bitmap.CompressFormat.JPEG, 97, os);
            }
            b.recycle();
            try {
                ExifInterface in = new ExifInterface(new ByteArrayInputStream(jpeg));
                ExifInterface out = new ExifInterface(tmp.getAbsolutePath());
                for (String t : TAGS) {
                    String v = in.getAttribute(t);
                    if (v != null) out.setAttribute(t, v);
                }
                out.setAttribute(ExifInterface.TAG_SOFTWARE, "Lince Cam");
                out.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(ExifInterface.ORIENTATION_NORMAL));
                out.saveAttributes();
            } catch (Exception ignored) { }
            return Files.readAllBytes(tmp.toPath());
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** LUT + vinheta + grão, linha a linha. */
    public static void apply(Bitmap b, Develop d, Lut lut, float mix) {
        int w = b.getWidth(), h = b.getHeight();
        int[] row = new int[w], out = new int[w];
        float aspect = w / (float) h;
        float vig = d.vignette / 100f * mix, grain = d.grain / 100f * mix;
        float diag = (float) Math.hypot(aspect * 0.5, 0.5);
        float cells = 1500f / (0.5f + d.grainSize / 25f);
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            if (lut != null) lut.apply(row, out, mix);
            else System.arraycopy(row, 0, out, 0, w);
            if (vig != 0 || grain > 0) {
                float v = (y + 0.5f) / h;
                for (int x = 0; x < w; x++) {
                    int p = out[x];
                    float r = ((p >> 16) & 255) / 255f, g = ((p >> 8) & 255) / 255f, bl = (p & 255) / 255f;
                    float u = (x + 0.5f) / w;
                    if (vig != 0) {
                        float qx = (u - 0.5f) * aspect, qy = v - 0.5f;
                        float dd = (float) Math.sqrt(qx * qx + qy * qy) / diag;
                        float k = smooth(0.42f, 1.12f, dd);
                        if (vig < 0) {
                            float m = 1f + k * vig * 0.85f;
                            r *= m; g *= m; bl *= m;
                        } else {
                            float m = k * vig * 0.6f;
                            r += (1 - r) * m; g += (1 - g) * m; bl += (1 - bl) * m;
                        }
                    }
                    if (grain > 0) {
                        int cx = (int) (u * cells), cy = (int) (v * cells / aspect);
                        float n = hash(cx, cy) + hash(cx * 7 + 3, cy * 13 + 5) - 1f;
                        float yy = 0.2126f * r + 0.7152f * g + 0.0722f * bl;
                        float wgt = 1f - (2 * yy - 1) * (2 * yy - 1);
                        float add = n * grain * 0.14f * (0.35f + 0.65f * wgt);
                        r += add; g += add; bl += add;
                    }
                    out[x] = (p & 0xFF000000) | (c8(r) << 16) | (c8(g) << 8) | c8(bl);
                }
            }
            b.setPixels(out, 0, w, 0, y, w, 1);
        }
    }

    private static float smooth(float a, float b, float x) {
        float t = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    private static float hash(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0x1000000;
    }

    private static int c8(float v) { return v <= 0 ? 0 : (v >= 1 ? 255 : (int) (v * 255f + 0.5f)); }
}
