package com.bruno.lince.rec;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * DNG mínimo (TIFF little-endian, CFA 16 bits sem compressão) com o que o DaVinci Resolve e o Lightroom
 * precisam: padrão Bayer, preto/branco, matrizes de cor e de avanço, iluminantes, neutro do quadro e fps (CinemaDNG).
 */
final class DngWriter {
    private DngWriter() { }

    private static final int BYTE = 1, ASCII = 2, SHORT = 3, LONG = 4, RATIONAL = 5, SRATIONAL = 10;

    private static final class Tag {
        final int id, type, count;
        final byte[] data; // valor já serializado (little-endian)

        Tag(int id, int type, int count, byte[] data) { this.id = id; this.type = type; this.count = count; this.data = data; }
    }

    static void write(OutputStream os, RawTake t, byte[] pixels16, float[] neutral, int frame) throws IOException {
        List<Tag> tags = new ArrayList<>();
        int w = t.w, h = t.h;
        tags.add(longs(254, 0));
        tags.add(longs(256, w));
        tags.add(longs(257, h));
        tags.add(shorts(258, 16));
        tags.add(shorts(259, 1));
        tags.add(shorts(262, 32803));
        tags.add(ascii(271, "samsung"));
        tags.add(ascii(272, t.model));
        tags.add(longs(273, 0)); // StripOffsets: preenchido abaixo
        tags.add(shorts(274, t.orientation == 180 ? 3 : 1));
        tags.add(shorts(277, 1));
        tags.add(longs(278, h));
        tags.add(longs(279, w * h * 2));
        tags.add(shorts(284, 1));
        tags.add(ascii(305, "Lince Cam"));
        tags.add(shorts(33421, 2, 2));
        tags.add(new Tag(33422, BYTE, 4, cfa(t.cfa)));
        tags.add(new Tag(50706, BYTE, 4, new byte[]{1, 4, 0, 0}));
        tags.add(new Tag(50707, BYTE, 4, new byte[]{1, 1, 0, 0}));
        tags.add(ascii(50708, "samsung " + t.model));
        tags.add(shorts(50713, 2, 2));
        tags.add(longs(50714, t.black[0], t.black[1], t.black[2], t.black[3]));
        tags.add(longs(50717, t.white));
        if (t.cm1 != null) tags.add(srat(50721, t.cm1));
        if (t.cm2 != null) tags.add(srat(50722, t.cm2));
        float[] n = neutral == null ? new float[]{0.5f, 1f, 0.5f} : neutral;
        tags.add(rat(50728, n[0], n[1], n[2]));
        tags.add(shorts(50778, t.ill1));
        if (t.cm2 != null) tags.add(shorts(50779, t.ill2));
        if (t.fm1 != null) tags.add(srat(50964, t.fm1));
        if (t.fm2 != null) tags.add(srat(50965, t.fm2));
        // CinemaDNG: código de tempo (quadro dentro do segundo) e taxa de quadros
        tags.add(new Tag(51043, BYTE, 8, timecode(frame, t.fps)));
        tags.add(srat(51044, new double[]{t.fps}));
        tags.sort((a, b) -> Integer.compare(a.id, b.id));

        int ifdSize = 2 + tags.size() * 12 + 4;
        int extra = 8 + ifdSize;
        int extraLen = 0;
        for (Tag g : tags) if (g.data.length > 4) extraLen += g.data.length + (g.data.length & 1);
        int dataOff = extra + extraLen;
        // StripOffsets aponta para os pixels, depois da área extra
        for (int i = 0; i < tags.size(); i++) if (tags.get(i).id == 273) tags.set(i, longs(273, dataOff));

        ByteBuffer hb = ByteBuffer.allocate(dataOff).order(ByteOrder.LITTLE_ENDIAN);
        hb.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(8);
        hb.putShort((short) tags.size());
        int cursor = extra;
        List<byte[]> blobs = new ArrayList<>();
        for (Tag g : tags) {
            hb.putShort((short) g.id).putShort((short) g.type).putInt(g.count);
            if (g.data.length <= 4) {
                byte[] v = new byte[4];
                System.arraycopy(g.data, 0, v, 0, g.data.length);
                hb.put(v);
            } else {
                hb.putInt(cursor);
                blobs.add(g.data);
                cursor += g.data.length + (g.data.length & 1);
            }
        }
        hb.putInt(0);
        for (byte[] b : blobs) {
            hb.put(b);
            if ((b.length & 1) == 1) hb.put((byte) 0);
        }
        os.write(hb.array(), 0, hb.position());
        os.write(pixels16, 0, w * h * 2);
    }

    private static byte[] cfa(int arr) {
        switch (arr) {
            case 1: return new byte[]{1, 0, 2, 1}; // GRBG
            case 2: return new byte[]{1, 2, 0, 1}; // GBRG
            case 3: return new byte[]{2, 1, 1, 0}; // BGGR
            default: return new byte[]{0, 1, 1, 2}; // RGGB
        }
    }

    private static byte[] timecode(int frame, int fps) {
        int f = frame % Math.max(1, fps), sec = frame / Math.max(1, fps);
        return new byte[]{bcd(f), bcd(sec % 60), bcd((sec / 60) % 60), bcd(sec / 3600), 0, 0, 0, 0};
    }

    private static byte bcd(int v) { return (byte) (((v / 10) << 4) | (v % 10)); }

    private static Tag shorts(int id, int... v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int x : v) b.putShort((short) x);
        return new Tag(id, SHORT, v.length, b.array());
    }

    private static Tag longs(int id, int... v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int x : v) b.putInt(x);
        return new Tag(id, LONG, v.length, b.array());
    }

    private static Tag ascii(int id, String s) {
        byte[] t = (s + "\0").getBytes(StandardCharsets.US_ASCII);
        return new Tag(id, ASCII, t.length, t);
    }

    private static Tag srat(int id, double[] v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 8).order(ByteOrder.LITTLE_ENDIAN);
        for (double x : v) b.putInt((int) Math.round(x * 10000)).putInt(10000);
        return new Tag(id, SRATIONAL, v.length, b.array());
    }

    private static Tag rat(int id, float... v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 8).order(ByteOrder.LITTLE_ENDIAN);
        for (float x : v) b.putInt(Math.max(0, Math.round(x * 1_000_000))).putInt(1_000_000);
        return new Tag(id, RATIONAL, v.length, b.array());
    }
}
