package com.bruno.lince.rec;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.MediaRecorder;
import android.os.SystemClock;

/**
 * Microfone sempre ligado no modo vídeo: alimenta o medidor e, durante o REC, o encoder.
 * O carimbo de tempo de cada bloco usa o mesmo relógio do sensor da câmera (boottime), para áudio e vídeo casarem.
 */
public final class AudioInput {
    public interface Sink { void onPcm(byte[] b, int len, long ptsNs); }

    public static final int SR = 48000;
    private AudioRecord rec;
    private Thread t;
    private volatile boolean run;
    private volatile Sink sink;
    private boolean realtime;
    public volatile int channels = 2;
    public volatile float peakL, peakR;
    public volatile String deviceName = "MIC";
    /** Prefere entrada USB (DJI/lapela) quando disponível. */
    public volatile boolean usbPreferred;
    /** 0 = estéreo, 1 = L −6dB, 2 = R −6dB, 3 = mono à esquerda (R = L). */
    public volatile int gainMode = 0;

    @SuppressLint("MissingPermission")
    public synchronized boolean start(Context c, int ch, boolean realtimeClock) {
        stop();
        channels = ch;
        realtime = realtimeClock;
        int cfg = ch == 2 ? AudioFormat.CHANNEL_IN_STEREO : AudioFormat.CHANNEL_IN_MONO;
        int min = AudioRecord.getMinBufferSize(SR, cfg, AudioFormat.ENCODING_PCM_16BIT);
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.CAMCORDER, SR, cfg, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(min * 2, 1024 * ch * 2 * 4));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                rec.release();
                rec = null;
                return false;
            }
            if (usbPreferred) {
                try {
                    AudioManager am = c.getSystemService(AudioManager.class);
                    if (am != null) for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                        int t = d.getType();
                        if (t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_HEADSET) {
                            rec.setPreferredDevice(d);
                            break;
                        }
                    }
                } catch (Throwable ignored) { }
            }
            rec.startRecording();
        } catch (Exception e) {
            if (rec != null) rec.release();
            rec = null;
            return false;
        }
        deviceName = describe(c);
        run = true;
        t = new Thread(this::loop, "mic");
        t.setPriority(Thread.MAX_PRIORITY);
        t.start();
        return true;
    }

    public boolean running() { return rec != null && run; }

    public void setSink(Sink s) { sink = s; }

    public synchronized void stop() {
        run = false;
        sink = null;
        if (t != null) {
            try { t.join(600); } catch (InterruptedException ignored) { }
            t = null;
        }
        if (rec != null) {
            try { rec.stop(); } catch (Exception ignored) { }
            rec.release();
            rec = null;
        }
        peakL = peakR = 0;
    }

    private void loop() {
        final int ch = channels;
        final int frames = 1024;
        byte[] buf = new byte[frames * ch * 2];
        AudioTimestamp ts = new AudioTimestamp();
        long read = 0;
        int base = realtime ? AudioTimestamp.TIMEBASE_BOOTTIME : AudioTimestamp.TIMEBASE_MONOTONIC;
        while (run) {
            AudioRecord r = rec;
            if (r == null) break;
            int n = r.read(buf, 0, buf.length);
            if (n <= 0) continue;
            int fr = n / (ch * 2);
            long pts;
            if (r.getTimestamp(ts, base) == AudioRecord.SUCCESS) {
                pts = ts.nanoTime + (read - ts.framePosition) * 1_000_000_000L / SR;
            } else {
                long now = realtime ? SystemClock.elapsedRealtimeNanos() : System.nanoTime();
                pts = now - fr * 1_000_000_000L / SR;
            }
            read += fr;
            int pl = 0, pr = 0;
            for (int i = 0; i + 2 * ch - 1 < n; i += 2 * ch) {
                int v = Math.abs((short) ((buf[i] & 255) | (buf[i + 1] << 8)));
                if (v > pl) pl = v;
                if (ch == 2) {
                    int w = Math.abs((short) ((buf[i + 2] & 255) | (buf[i + 3] << 8)));
                    if (w > pr) pr = w;
                }
            }
            if (ch == 1) pr = pl;
            peakL = Math.max(pl / 32768f, peakL * 0.85f);
            peakR = Math.max(pr / 32768f, peakR * 0.85f);
            Sink s = sink;
            if (s != null) {
                applyGain(buf, n, ch);
                s.onPcm(buf, n, pts);
            }
        }
    }

    private void applyGain(byte[] buf, int n, int ch) {
        int mode = gainMode;
        if (mode == 0) return;
        int frames = n / (2 * ch);
        for (int f = 0; f < frames; f++) {
            int base = f * 2 * ch;
            int l = (short) ((buf[base] & 255) | (buf[base + 1] << 8));
            int r = ch == 2 ? (short) ((buf[base + 2] & 255) | (buf[base + 3] << 8)) : l;
            if (mode == 1) l = (int) (l * 0.5f);
            else if (mode == 2) r = (int) (r * 0.5f);
            else if (mode == 3) r = l;
            buf[base] = (byte) l; buf[base + 1] = (byte) (l >> 8);
            if (ch == 2) { buf[base + 2] = (byte) r; buf[base + 3] = (byte) (r >> 8); }
        }
    }

    private static String describe(Context c) {
        AudioManager am = c.getSystemService(AudioManager.class);
        if (am == null) return "MIC";
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            switch (d.getType()) {
                case AudioDeviceInfo.TYPE_USB_DEVICE:
                case AudioDeviceInfo.TYPE_USB_HEADSET:
                    return "MIC USB";
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                    return "MIC P2";
                case AudioDeviceInfo.TYPE_BLE_HEADSET:
                case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                    return "MIC BT";
                default:
                    break;
            }
        }
        return "MIC";
    }
}
