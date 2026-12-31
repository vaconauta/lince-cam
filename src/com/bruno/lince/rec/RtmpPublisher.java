package com.bruno.lince.rec;

import android.media.MediaFormat;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Publicador RTMP mínimo (sem libs): handshake + connect/createStream/publish + tags FLV AVC/AAC. */
public final class RtmpPublisher implements Recorder.SampleSink {
    public interface Listener { void onStatus(String s); }

    private final Listener listener;
    private final Object lock = new Object();
    private Socket sock;
    private OutputStream out;
    private volatile boolean open;
    private String app, streamKey;
    private byte[] sps, pps, aCsd;
    private long vBaseUs = -1, aBaseUs = -1;
    private int lastVms, lastAms;
    private static final int CSID_CMD = 3, CSID_AUDIO = 6, CSID_VIDEO = 7;

    public RtmpPublisher(Listener l) { listener = l; }

    private void say(String s) { if (listener != null) listener.onStatus(s); }

    public void connect(String url) {
        new Thread(() -> {
            try { doConnect(url); }
            catch (Exception e) {
                say("RTMP falhou: " + e.getMessage());
                closeQuiet();
            }
        }, "rtmp").start();
    }

    private void doConnect(String url) throws Exception {
        String u = url.trim();
        if (!u.startsWith("rtmp://")) throw new IllegalArgumentException("URL precisa começar com rtmp://");
        String rest = u.substring(7);
        int slash = rest.indexOf('/');
        if (slash < 0) throw new IllegalArgumentException("URL incompleta (falta app/chave)");
        String hostPort = rest.substring(0, slash);
        String path = rest.substring(slash + 1);
        int ps = path.indexOf('/');
        app = ps >= 0 ? path.substring(0, ps) : path;
        streamKey = ps >= 0 ? path.substring(ps + 1) : "live";
        String host = hostPort;
        int port = 1935;
        int colon = hostPort.lastIndexOf(':');
        if (colon > 0) {
            host = hostPort.substring(0, colon);
            port = Integer.parseInt(hostPort.substring(colon + 1));
        }
        String tcUrl = "rtmp://" + hostPort + "/" + app;
        sock = new Socket(host, port);
        sock.setTcpNoDelay(true);
        sock.setSoTimeout(15000);
        out = new BufferedOutputStream(sock.getOutputStream());
        final InputStream in = new BufferedInputStream(sock.getInputStream());
        byte[] c1 = new byte[1537];
        c1[0] = 3;
        long t = System.currentTimeMillis();
        c1[1] = (byte) (t >> 24); c1[2] = (byte) (t >> 16); c1[3] = (byte) (t >> 8); c1[4] = (byte) t;
        long rnd = System.nanoTime() ^ 0x5DEECE66DL;
        for (int i = 9; i < c1.length; i++) { rnd = rnd * 6364136223846793005L + 1442695040888963407L; c1[i] = (byte) (rnd >> 33); }
        synchronized (lock) { out.write(c1); out.flush(); }
        byte[] s01 = new byte[1537];
        readFully(in, s01);
        byte[] c2 = new byte[1536];
        System.arraycopy(s01, 1, c2, 0, 1536);
        synchronized (lock) { out.write(c2); out.flush(); }
        byte[] s2 = new byte[1536];
        readFully(in, s2);
        Thread rd = new Thread(() -> {
            try {
                byte[] buf = new byte[8192];
                while (!sock.isClosed() && in.read(buf) >= 0) { }
            } catch (Exception ignored) { }
        }, "rtmp-rd");
        rd.setDaemon(true);
        rd.start();
        open = true;
        sendChunkSize(1 << 20);
        ByteArrayOutputStream props = new ByteArrayOutputStream();
        amfProp(props, "app", app);
        amfProp(props, "tcUrl", tcUrl);
        amfProp(props, "flashVer", "FMLE/3.0 (compatible; Lavf62)");
        amfProp(props, "swfUrl", null);
        amfPropBool(props, "fpad", false);
        amfPropNum(props, "capabilities", 239);
        amfPropNum(props, "audioCodecs", 4071);
        amfPropNum(props, "videoCodecs", 252);
        amfPropNum(props, "videoFunction", 1);
        amfPropNum(props, "objectEncoding", 0);
        props.write(0); props.write(0); props.write(9);
        sendCommand("connect", 1, props.toByteArray());
        Thread.sleep(250);
        sendCommand("createStream", 2, null);
        Thread.sleep(250);
        ByteArrayOutputStream pub = new ByteArrayOutputStream();
        amfString(pub, streamKey);
        amfString(pub, "live");
        sendCommandStream("publish", 0, pub.toByteArray());
        say("RTMP conectado · enviando para " + hostPort + "/" + app);
    }

    private static void readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) throw new IOException("conexão fechada no handshake");
            off += n;
        }
    }

    private void sendChunkSize(int n) throws IOException {
        synchronized (lock) {
            if (!open || out == null) return;
            byte[] p = {(byte) (n >> 24), (byte) (n >> 16), (byte) (n >> 8), (byte) n};
            sendMsgLocked(CSID_CMD, 1, 0, 0, p);
        }
    }

    private void sendCommand(String name, int txn, byte[] args) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        amfString(b, name);
        amfNumber(b, txn);
        if (args != null) b.write(args);
        synchronized (lock) {
            if (!open || out == null) return;
            sendMsgLocked(CSID_CMD, 20, 0, 0, b.toByteArray());
        }
    }

    private void sendCommandStream(String name, int txn, byte[] args) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        amfString(b, name);
        amfNumber(b, txn);
        if (args != null) b.write(args);
        synchronized (lock) {
            if (!open || out == null) return;
            sendMsgLocked(CSID_CMD, 20, 1, 0, b.toByteArray());
        }
    }

    private void sendMsgLocked(int csid, int type, int streamId, int ts, byte[] payload) throws IOException {
        int chunk = 1 << 20;
        int off = 0;
        boolean first = true;
        while (off < payload.length || first) {
            int len = Math.min(chunk, payload.length - off);
            ByteArrayOutputStream h = new ByteArrayOutputStream();
            h.write(csid);
            if (first) {
                int t = ts & 0xFFFFFF;
                h.write((t >> 16) & 255); h.write((t >> 8) & 255); h.write(t & 255);
                h.write((len >> 16) & 255); h.write((len >> 8) & 255); h.write(len & 255);
                h.write(type);
                h.write(streamId & 255); h.write((streamId >> 8) & 255); h.write((streamId >> 16) & 255); h.write((streamId >> 24) & 255);
            }
            out.write(h.toByteArray());
            out.write(payload, off, len);
            off += len;
            first = false;
            if (off >= payload.length) break;
        }
        out.flush();
    }

    private void sendTag(int csid, int type, int ts, byte[] payload) {
        synchronized (lock) {
            if (!open || out == null) return;
            try { sendMsgLocked(csid, type, 1, ts, payload); }
            catch (IOException e) { closeQuiet(); }
        }
    }

    // ── AMF0 ──
    private static void amfString(ByteArrayOutputStream b, String s) throws IOException {
        byte[] u = s.getBytes("UTF-8");
        b.write(2); b.write((u.length >> 8) & 255); b.write(u.length & 255); b.write(u);
    }
    private static void amfNumber(ByteArrayOutputStream b, double v) {
        b.write(0);
        long bits = Double.doubleToLongBits(v);
        for (int i = 7; i >= 0; i--) b.write((byte) (bits >> (i * 8)));
    }
    private static void amfProp(ByteArrayOutputStream b, String k, String v) throws IOException {
        byte[] u = k.getBytes("UTF-8");
        b.write((u.length >> 8) & 255); b.write(u.length & 255); b.write(u);
        if (v == null) b.write(5); else amfString(b, v);
    }
    private static void amfPropNum(ByteArrayOutputStream b, String k, double v) throws IOException {
        byte[] u = k.getBytes("UTF-8");
        b.write((u.length >> 8) & 255); b.write(u.length & 255); b.write(u);
        amfNumber(b, v);
    }
    private static void amfPropBool(ByteArrayOutputStream b, String k, boolean v) throws IOException {
        byte[] u = k.getBytes("UTF-8");
        b.write((u.length >> 8) & 255); b.write(u.length & 255); b.write(u);
        b.write(1); b.write(v ? 1 : 0);
    }

    // ── SampleSink ──
    @Override public void onVideoFormat(MediaFormat f) {
        try {
            ByteBuffer a = f.getByteBuffer("csd-0"), b2 = f.getByteBuffer("csd-1");
            if (a != null) sps = copy(a);
            if (b2 != null) pps = copy(b2);
            if (sps != null && pps != null && open) {
                ByteArrayOutputStream d = new ByteArrayOutputStream();
                d.write(1); d.write(0); d.write(0); d.write(0);
                d.write(1); d.write(sps.length > 3 ? sps[1] : 0x64); d.write(sps.length > 2 ? sps[2] : 0); d.write(sps.length > 3 ? sps[3] : 40);
                d.write(0xFF); d.write(0xE1);
                d.write((sps.length >> 8) & 255); d.write(sps.length & 255); d.write(sps);
                d.write(1);
                d.write((pps.length >> 8) & 255); d.write(pps.length & 255); d.write(pps);
                sendTag(CSID_VIDEO, 9, 0, d.toByteArray());
            }
        } catch (Exception ignored) { }
    }

    @Override public void onAudioFormat(MediaFormat f) {
        try {
            ByteBuffer a = f.getByteBuffer("csd-0");
            if (a != null) aCsd = copy(a);
            if (aCsd != null && open) {
                ByteArrayOutputStream d = new ByteArrayOutputStream();
                d.write(0xAF); d.write(0); d.write(aCsd);
                sendTag(CSID_AUDIO, 8, 0, d.toByteArray());
            }
        } catch (Exception ignored) { }
    }

    @Override public void onVideo(byte[] data, long us, boolean key) {
        if (!open) return;
        try {
            if (vBaseUs < 0) vBaseUs = us;
            int ms = (int) Math.max(0, (us - vBaseUs) / 1000);
            if (ms < lastVms) ms = lastVms;
            lastVms = ms;
            List<byte[]> nals = annexB(data);
            ByteArrayOutputStream d = new ByteArrayOutputStream();
            d.write(1); d.write(0); d.write(0); d.write(0);
            boolean any = false;
            for (byte[] nal : nals) {
                int type = nal.length > 0 ? nal[0] & 31 : 0;
                if (type == 7 || type == 8 || type == 9 || type == 6) continue;
                d.write((nal.length >> 24) & 255); d.write((nal.length >> 16) & 255);
                d.write((nal.length >> 8) & 255); d.write(nal.length & 255);
                d.write(nal);
                any = true;
            }
            if (any) sendTag(CSID_VIDEO, 9, ms, d.toByteArray());
        } catch (Exception ignored) { }
    }

    @Override public void onAudio(byte[] data, long us) {
        if (!open) return;
        try {
            if (aBaseUs < 0) aBaseUs = us;
            int ms = (int) Math.max(0, (us - aBaseUs) / 1000);
            if (ms < lastAms) ms = lastAms;
            lastAms = ms;
            ByteArrayOutputStream d = new ByteArrayOutputStream();
            d.write(0xAF); d.write(1); d.write(data);
            sendTag(CSID_AUDIO, 8, ms, d.toByteArray());
        } catch (Exception ignored) { }
    }

    private static byte[] copy(ByteBuffer b) {
        ByteBuffer d = b.duplicate();
        byte[] out = new byte[d.remaining()];
        d.get(out);
        return out;
    }

    private static List<byte[]> annexB(byte[] d) {
        ArrayList<byte[]> out = new ArrayList<>();
        int start = -1, i = 0;
        while (i + 2 < d.length) {
            int sc = 0;
            if (d[i] == 0 && d[i + 1] == 0 && d[i + 2] == 1) sc = 3;
            else if (i + 3 < d.length && d[i] == 0 && d[i + 1] == 0 && d[i + 2] == 0 && d[i + 3] == 1) sc = 4;
            if (sc > 0) {
                if (start >= 0 && i > start) {
                    byte[] nal = new byte[i - start];
                    System.arraycopy(d, start, nal, 0, nal.length);
                    out.add(nal);
                }
                start = i + sc;
                i = start;
            } else i++;
        }
        if (start >= 0 && start < d.length) {
            byte[] nal = new byte[d.length - start];
            System.arraycopy(d, start, nal, 0, nal.length);
            out.add(nal);
        }
        return out;
    }

    public void close() {
        synchronized (lock) {
            if (out != null && open) {
                try {
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    amfNumber(b, 0);
                    sendMsgLocked(CSID_CMD, 8, 1, 0, b.toByteArray());
                } catch (Exception ignored) { }
            }
        }
        closeQuiet();
    }

    private void closeQuiet() {
        open = false;
        try { if (out != null) out.close(); } catch (Exception ignored) { }
        try { if (sock != null) sock.close(); } catch (Exception ignored) { }
        sock = null;
        out = null;
    }
}
