package com.bruno.lince;

import android.content.Context;
import android.content.SharedPreferences;

/** Estado do app, persistido. A thread da câmera lê sem trava: são campos simples e voláteis. */
public final class Settings {
    public static final int P_709 = 0, P_LOG = 1, P_HLG = 2;
    public static final String[] QUALITY = {"LEVE", "MÉDIO", "ALTO", "MÁX"};

    // codec APV da Samsung (10 bits 4:2:2) quando o aparelho expõe o encoder
    public volatile boolean apv = false;
    // pré-gravação: buffer circular de pacotes codificados antes do REC
    public volatile boolean preRoll = false;
    public volatile int preRollSecs = 5;
    // timelapse / empilhamento / timecode sidecar
    public volatile boolean timelapse = false;
    public volatile int timelapseInt = 2; // índice em {1s,2s,5s,10s,30s}
    public volatile int stackCount = 0;   // 0 = desligado; senão N fotos p/ média
    public volatile boolean tcSidecar = false;
    // memórias de WB (0 = vazia)
    public volatile int wbMem1K = 0, wbMem1T = 0, wbMem2K = 0, wbMem2T = 0;
    // dual / hdmi / áudio usb / voz / sol / rtmp / volume de saída
    public volatile boolean dualCam = false, hdmi = false, usbAudio = false, voiceCmd = false, sunGuide = false, rtmpOn = false;
    public volatile int audioGain = 0; // 0 estéreo, 1 L −6dB, 2 R −6dB, 3 mono à esquerda
    public volatile String rtmpUrl = "rtmp://192.168.0.10/live/lince";
    public volatile String outVolume = ""; // "" = interno; senão uuid/nome do volume (MediaStore)
    public volatile float dualFx = 0.62f, dualFy = 0.70f, dualFw = 0.36f;
    // formato
    public volatile boolean photo = false, front = false;
    public volatile int res = 2160, fps = 30, quality = 2, profile = P_709, stab = 1;
    public volatile boolean hevc = true, stereo = true, raw = false;
    // monitor
    public volatile int zebra = 0, peaking = 0, grid = 1, scope = 1, volumeKeys = 1;
    public volatile boolean falseColor = false, level = true, angle = false, sounds = true;
    /** Ombro de altas luzes no monitor (proteção contra estouro, estilo knee do Rabbit). */
    public volatile boolean hlProtect = false;
    // LUT
    public volatile String lut = "none";
    public volatile float lutMix = 1f;
    public volatile boolean lutBaked = false;
    // exposição
    public volatile boolean mIso = false, mShutter = false, mWb = false, mFocus = false, torch = false, aeLock = false;
    public volatile int iso = 100, kelvin = 5600, tint = 0, ev = 0;
    public volatile long shutterNs = 20_000_000L;
    public volatile float angleDeg = 180f, focus = 0f, zoom = 1f;
    // modos de captura além de foto/vídeo: vídeo RAW (RAW10 do sensor) e câmera lenta (120/240 fps)
    public volatile boolean rawVideo = false, slowMo = false;
    public volatile int slowFps = 120;
    // imagem
    public volatile boolean hdrVideo = false, smoothLens = true;
    // IA
    public volatile boolean aiFace = true, aiFrame = false, aiAssist = true;
    // IA neural ao vivo: retrato (0 desligado, 1 suave, 2 forte) e objetos na tela
    public volatile int aiPortrait = 0;
    public volatile boolean aiObjects = false;
    public static final float[] PORTRAIT_K = {0f, 0.5f, 1f};
    // prompter: texto, palavras por minuto, tamanho da letra, espelho, rolar ao gravar, posição (0 topo, 1 lado da lente)
    public volatile boolean prompter = false, prompterMirror = false, prompterAuto = true;
    public volatile String prompterText = "Olá! Este é o prompter do Lince.\n\nEscreva aqui o seu roteiro. O texto sobe sozinho enquanto você grava, "
            + "e a linha que você está lendo fica lá em cima, colada na câmera: assim o olhar não foge da lente.\n\n"
            + "Toque no texto para pausar, arraste para voltar um pedaço e toque duas vezes para começar de novo.";
    public volatile int prompterWpm = 140, prompterSide = 0;
    public volatile float prompterSize = 26f;
    public volatile int prompterOpacity = 62;      // fundo glass: 0..100
    public volatile float prompterHFrac = 0.32f;   // altura da faixa (fração da tela)
    // monitor pro
    public volatile int guide = 0, desq = 0;
    public volatile float pullA = -1f, pullB = -1f, pullSecs = 3f;
    public static final String[] GUIDES = {"OFF", "2.39:1", "1.85:1", "9:16", "4:5", "1:1"};
    public static final float[] GUIDE_AR = {0f, 2.39f, 1.85f, 9f / 16f, 4f / 5f, 1f};
    public static final String[] DESQ = {"OFF", "1.33×", "1.55×", "2×"};
    public static final float[] DESQ_K = {1f, 1.33f, 1.55f, 2f};

    /** Modo de captura: 0 foto, 1 vídeo, 2 câmera lenta, 3 RAW. */
    public int mode() { return photo ? 0 : (slowMo ? 2 : (rawVideo ? 3 : 1)); }

    public void setMode(int m) {
        photo = m == 0;
        slowMo = m == 2;
        rawVideo = m == 3;
    }

    private final SharedPreferences sp;

    public Settings(Context c) {
        sp = c.getSharedPreferences("lince", Context.MODE_PRIVATE);
        load();
    }

    public int recW() { return res == 2160 ? 3840 : 1920; }
    public int recH() { return res == 2160 ? 2160 : 1080; }

    /** Exposição pedida: em vídeo com obturador em ângulo, o tempo sai do fps. */
    public long exposureNs(boolean photoMode) {
        if (angle && !photoMode) return (long) (angleDeg / 360.0 * 1e9 / fps);
        return shutterNs;
    }

    public int bitrateFor(int q) {
        int[] k4 = {40, 70, 100, 150}, hd = {12, 20, 30, 45};
        double mb = (res == 2160 ? k4 : hd)[Math.max(0, Math.min(3, q))];
        if (!hevc && profile != P_HLG) mb *= 1.5;
        if (fps >= 60) mb *= 1.5;
        if (profile == P_HLG) mb *= 1.2;
        // teto medido no S24U: o HEVC de hardware recusa acima de 160 Mb/s; o H.264 vai a 220
        return (int) (Math.min(mb, hevc || profile == P_HLG ? 160 : 220) * 1_000_000);
    }

    public int bitrate() { return bitrateFor(quality); }

    public void load() {
        photo = sp.getBoolean("photo", photo);
        front = sp.getBoolean("front", front);
        res = sp.getInt("res", res);
        fps = sp.getInt("fps", fps);
        quality = sp.getInt("quality", quality);
        profile = sp.getInt("profile", profile);
        stab = sp.getInt("stab", stab);
        hevc = sp.getBoolean("hevc", hevc);
        stereo = sp.getBoolean("stereo", stereo);
        raw = sp.getBoolean("raw", raw);
        zebra = sp.getInt("zebra", zebra);
        peaking = sp.getInt("peaking", peaking);
        grid = sp.getInt("grid", grid);
        scope = sp.getInt("scope", scope);
        volumeKeys = sp.getInt("volumeKeys", volumeKeys);
        falseColor = sp.getBoolean("falseColor", falseColor);
        hlProtect = sp.getBoolean("hlProtect", hlProtect);
        level = sp.getBoolean("level", level);
        angle = sp.getBoolean("angle", angle);
        sounds = sp.getBoolean("sounds", sounds);
        lut = sp.getString("lut", lut);
        lutMix = sp.getFloat("lutMix", lutMix);
        lutBaked = sp.getBoolean("lutBaked", lutBaked);
        mIso = sp.getBoolean("mIso", mIso);
        mShutter = sp.getBoolean("mShutter", mShutter);
        mWb = sp.getBoolean("mWb", mWb);
        mFocus = false; // foco manual não volta ligado: a cena mudou
        iso = sp.getInt("iso", iso);
        kelvin = sp.getInt("kelvin", kelvin);
        tint = sp.getInt("tint", tint);
        ev = sp.getInt("ev", ev);
        shutterNs = sp.getLong("shutterNs", shutterNs);
        angleDeg = sp.getFloat("angleDeg", angleDeg);
        zoom = sp.getFloat("zoom", zoom);
        rawVideo = sp.getBoolean("rawVideo", rawVideo);
        slowMo = sp.getBoolean("slowMo", slowMo);
        slowFps = sp.getInt("slowFps", slowFps);
        hdrVideo = sp.getBoolean("hdrVideo", hdrVideo);
        smoothLens = sp.getBoolean("smoothLens", smoothLens);
        aiFace = sp.getBoolean("aiFace", aiFace);
        aiFrame = false; // enquadramento automático começa desligado: muda o quadro gravado
        aiAssist = sp.getBoolean("aiAssist", aiAssist);
        aiPortrait = sp.getInt("aiPortrait", aiPortrait);
        aiObjects = sp.getBoolean("aiObjects", aiObjects);
        prompter = sp.getBoolean("prompter", prompter);
        prompterMirror = sp.getBoolean("prompterMirror", prompterMirror);
        prompterAuto = sp.getBoolean("prompterAuto", prompterAuto);
        prompterText = sp.getString("prompterText", prompterText);
        prompterWpm = sp.getInt("prompterWpm", prompterWpm);
        prompterSide = sp.getInt("prompterSide", prompterSide);
        prompterSize = sp.getFloat("prompterSize", prompterSize);
        prompterOpacity = sp.getInt("prompterOpacity", prompterOpacity);
        prompterHFrac = sp.getFloat("prompterHFrac", prompterHFrac);
        guide = sp.getInt("guide", guide);
        desq = sp.getInt("desq", desq);
        apv = sp.getBoolean("apv", apv);
        preRoll = sp.getBoolean("preRoll", preRoll);
        preRollSecs = sp.getInt("preRollSecs", preRollSecs);
        timelapse = sp.getBoolean("timelapse", timelapse);
        timelapseInt = sp.getInt("timelapseInt", timelapseInt);
        stackCount = sp.getInt("stackCount", stackCount);
        tcSidecar = sp.getBoolean("tcSidecar", tcSidecar);
        wbMem1K = sp.getInt("wbMem1K", wbMem1K); wbMem1T = sp.getInt("wbMem1T", wbMem1T);
        wbMem2K = sp.getInt("wbMem2K", wbMem2K); wbMem2T = sp.getInt("wbMem2T", wbMem2T);
        dualCam = sp.getBoolean("dualCam", dualCam);
        hdmi = sp.getBoolean("hdmi", hdmi);
        usbAudio = sp.getBoolean("usbAudio", usbAudio);
        voiceCmd = sp.getBoolean("voiceCmd", voiceCmd);
        sunGuide = sp.getBoolean("sunGuide", sunGuide);
        rtmpOn = sp.getBoolean("rtmpOn", rtmpOn);
        audioGain = sp.getInt("audioGain", audioGain);
        rtmpUrl = sp.getString("rtmpUrl", rtmpUrl);
        outVolume = sp.getString("outVolume", outVolume);
        dualFx = sp.getFloat("dualFx", dualFx); dualFy = sp.getFloat("dualFy", dualFy); dualFw = sp.getFloat("dualFw", dualFw);
        if (photo) { rawVideo = false; slowMo = false; }
    }

    public void save() {
        sp.edit()
                .putBoolean("photo", photo).putBoolean("front", front)
                .putInt("res", res).putInt("fps", fps).putInt("quality", quality).putInt("profile", profile)
                .putInt("stab", stab).putBoolean("hevc", hevc).putBoolean("stereo", stereo).putBoolean("raw", raw)
                .putInt("zebra", zebra).putInt("peaking", peaking).putInt("grid", grid).putInt("scope", scope)
                .putInt("volumeKeys", volumeKeys).putBoolean("falseColor", falseColor).putBoolean("hlProtect", hlProtect).putBoolean("level", level)
                .putBoolean("angle", angle).putBoolean("sounds", sounds)
                .putString("lut", lut).putFloat("lutMix", lutMix).putBoolean("lutBaked", lutBaked)
                .putBoolean("mIso", mIso).putBoolean("mShutter", mShutter).putBoolean("mWb", mWb)
                .putInt("iso", iso).putInt("kelvin", kelvin).putInt("tint", tint).putInt("ev", ev)
                .putLong("shutterNs", shutterNs).putFloat("angleDeg", angleDeg).putFloat("zoom", zoom)
                .putBoolean("rawVideo", rawVideo).putBoolean("slowMo", slowMo).putInt("slowFps", slowFps)
                .putBoolean("hdrVideo", hdrVideo).putBoolean("smoothLens", smoothLens)
                .putBoolean("aiFace", aiFace).putBoolean("aiAssist", aiAssist)
                .putInt("aiPortrait", aiPortrait).putBoolean("aiObjects", aiObjects)
                .putBoolean("prompter", prompter).putBoolean("prompterMirror", prompterMirror).putBoolean("prompterAuto", prompterAuto)
                .putString("prompterText", prompterText).putInt("prompterWpm", prompterWpm).putInt("prompterSide", prompterSide)
                .putFloat("prompterSize", prompterSize).putInt("prompterOpacity", prompterOpacity).putFloat("prompterHFrac", prompterHFrac)
                .putInt("guide", guide).putInt("desq", desq)
                .putBoolean("apv", apv).putBoolean("preRoll", preRoll).putInt("preRollSecs", preRollSecs)
                .putBoolean("timelapse", timelapse).putInt("timelapseInt", timelapseInt)
                .putInt("stackCount", stackCount).putBoolean("tcSidecar", tcSidecar)
                .putInt("wbMem1K", wbMem1K).putInt("wbMem1T", wbMem1T).putInt("wbMem2K", wbMem2K).putInt("wbMem2T", wbMem2T)
                .putBoolean("dualCam", dualCam).putBoolean("hdmi", hdmi).putBoolean("usbAudio", usbAudio)
                .putBoolean("voiceCmd", voiceCmd).putBoolean("sunGuide", sunGuide).putBoolean("rtmpOn", rtmpOn)
                .putInt("audioGain", audioGain).putString("rtmpUrl", rtmpUrl).putString("outVolume", outVolume)
                .putFloat("dualFx", dualFx).putFloat("dualFy", dualFy).putFloat("dualFw", dualFw)
                .apply();
    }
}
