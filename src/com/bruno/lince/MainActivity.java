package com.bruno.lince;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.SurfaceTexture;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.location.Location;
import android.location.LocationManager;
import android.media.MediaActionSound;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;
import android.util.Size;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.content.pm.ActivityInfo;
import android.view.OrientationEventListener;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.TextureView;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

import com.bruno.lince.cam.CamInfo;
import com.bruno.lince.cam.CameraEngine;
import com.bruno.lince.gl.GlRenderer;
import com.bruno.lince.develop.Develop;
import com.bruno.lince.develop.DevelopLut;
import com.bruno.lince.develop.PhotoDev;
import com.bruno.lince.develop.Presets;
import com.bruno.lince.develop.Recipes;
import com.bruno.lince.develop.UserPresets;
import com.bruno.lince.gl.Lut;
import com.bruno.lince.studio.StudioActivity;
import com.bruno.lince.gl.LutStore;
import com.bruno.lince.rec.AudioInput;
import com.bruno.lince.rec.Recorder;
import com.bruno.lince.rec.RtmpPublisher;
import com.bruno.lince.ui.ControlStrip;
import com.bruno.lince.ui.DialView;
import com.bruno.lince.ui.LensRail;
import com.bruno.lince.ui.LookStrip;
import com.bruno.lince.ui.RecipeSheet;
import com.bruno.lince.ui.OverlayView;
import com.bruno.lince.ui.PermissionView;
import com.bruno.lince.ui.RootLayout;
import com.bruno.lince.ui.ScopeView;
import com.bruno.lince.ui.SettingsPanel;
import com.bruno.lince.ui.ShutterRail;
import com.bruno.lince.ui.Theme;
import com.bruno.lince.ui.TopBar;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.bruno.lince.ui.Theme.dp;

public final class MainActivity extends Activity implements CameraEngine.Listener, GlRenderer.Callback, SensorEventListener {
    private static final int REQ_PERMS = 1, REQ_LUT = 2, REQ_LOC = 7;
    private static final int[] ISO_STOPS = {12, 16, 20, 25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640,
            800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400};
    private static final int[] SHUTTER_DEN = {8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000, 800, 640, 500, 400,
            320, 250, 200, 160, 125, 100, 80, 60, 50, 48, 40, 30, 25, 24, 20, 15, 13, 10, 8, 6, 5, 4, 3, 2};
    private static final float[] ANGLES = {360f, 270f, 216f, 180f, 172.8f, 144f, 90f, 72f, 45f, 22.5f, 11.25f};
    private static final int[] ZEBRA = {0, 70, 80, 90, 95, 100};
    private static final float[][] PEAK_COLORS = {{1f, 0.69f, 0.13f}, {1f, 0.69f, 0.13f}, {1f, 0.2f, 0.2f}, {0.25f, 1f, 0.35f}, {1f, 1f, 1f}};

    private Settings s;
    private CameraEngine cam;
    private GlRenderer gl;
    private final AudioInput mic = new AudioInput();
    private Recorder rec;
    private CamInfo info;
    private CameraEngine.Live live = new CameraEngine.Live();

    private RootLayout root;
    private SurfaceView preview;
    private OverlayView overlay;
    private TopBar top;
    private LensRail lens;
    private ShutterRail shutter;
    private ControlStrip strip;
    private DialView dial;
    private ScopeView scope;
    private SettingsPanel panel, aiPanel;
    private boolean aiOpen;
    private final com.bruno.lince.ai.SceneAssistant assistant = new com.bruno.lince.ai.SceneAssistant();
    private com.bruno.lince.ai.SceneAssistant.Tip tipNow;
    private long lastAssist, lastFaceSeen;
    private float[] facesRaw = new float[0];
    private com.bruno.lince.ui.PrompterView prompter;
    // ── IA neural ao vivo (LiteRT): segmentação, detector e nota estética numa thread própria ──
    private android.os.HandlerThread mlTh;
    private Handler mlH;
    private com.bruno.lince.ml.Vision vision;
    private volatile com.bruno.lince.ml.Vision.Objects objsNow;
    private float[] maskAcc;
    private volatile float aesNow = -1f;
    private volatile String mlReport = "";
    private long lastSubjectSeen, lastAesAt, mlLogAt, mlRuns;
    private float mlSegMs, mlDetMs;
    private int faceCount;
    private com.bruno.lince.rec.RawRecorder rawRec;
    private android.animation.ValueAnimator zoomAnim, pullAnim;
    private GlRenderer.Analysis lastAnalysis;
    private PermissionView perm;
    private LookStrip looks;
    private RecipeSheet recipes;
    private boolean looksOpen, recipesOpen, thumbBusy;
    private long lastThumbs;
    private final Map<String, Lut> thumbLuts = new HashMap<>();
    private volatile Lut curLut;
    private volatile Develop curDev = new Develop();

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private boolean resumed, glReady, recording, busy, panelOpen, sessionOpen, opened;
    private long recStart, lastSlow;
    private Uri lastUri;
    private String lastMime;
    private int deviceDeg = -1, displayDeg = 90, chip = -1;
    private int orientLock = Integer.MIN_VALUE;
    private float rollF;
    private SensorManager sm;
    private OrientationEventListener orient;
    private MediaActionSound snd;
    private PowerManager pm;

    // ── ciclo de vida ──

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.init(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        s = new Settings(this);
        if (s.lut == null || !(s.lut.equals("none") || s.lut.startsWith("p:") || s.lut.startsWith("m:") || s.lut.startsWith(LutStore.PREFIX))) s.lut = "none";
        buildUi();
        setContentView(root);
        mlTh = new android.os.HandlerThread("ia", android.os.Process.THREAD_PRIORITY_BACKGROUND);
        mlTh.start();
        mlH = new Handler(mlTh.getLooper());
        gl = new GlRenderer(this);
        gl.wantTenBit = s.profile == Settings.P_HLG;
        gl.start(Theme.density);
        readTest(getIntent());
        cam = new CameraEngine(this, s, this);
        snd = new MediaActionSound();
        snd.load(MediaActionSound.SHUTTER_CLICK);
        snd.load(MediaActionSound.START_VIDEO_RECORDING);
        snd.load(MediaActionSound.STOP_VIDEO_RECORDING);
        sm = getSystemService(SensorManager.class);
        pm = getSystemService(PowerManager.class);
        pm.addThermalStatusListener(getMainExecutor(), thermalL);
        orient = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int o) {
                if (o == ORIENTATION_UNKNOWN) return;
                // histerese: só troca depois de passar 25° do meio do caminho (não fica pulando a 45°)
                int cand = ((o + 45) / 90 * 90) % 360;
                int diff = Math.abs(((o - deviceDeg) % 360 + 540) % 360 - 180);
                if (deviceDeg < 0 || (cand != deviceDeg && diff > 70)) {
                    deviceDeg = cand;
                    // Trava a janela na família (retrato/paisagem) só na virada decidida (>70°):
                    // o balanço da mão não vira a janela no meio do movimento (era o esticamento).
                    int lock = (cand == 90 || cand == 270) ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            : (cand == 180 ? ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                    if (lock != orientLock) { orientLock = lock; setRequestedOrientation(lock); }
                    ui.post(MainActivity.this::updateUiRot);
                }
            }
        };
        getSystemService(DisplayManager.class).registerDisplayListener(displayL, ui);
        refreshThumb();
    }

    @Override protected void onResume() {
        super.onResume();
        updateMl();
        resumed = true;
        hideBars();
        orient.enable();
        Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (acc != null) sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_UI);
        ui.post(tick);
        if (hasPerms()) {
            perm.setVisibility(View.GONE);
            openCamera();
        } else {
            perm.setVisibility(View.VISIBLE);
        }
    }

    @Override protected void onPause() {
        resumed = false;
        if (recording) stopRecording(true);
        teardownPreRoll();
        cam.close();
        opened = false;
        sessionOpen = false;
        mic.stop();
        sm.unregisterListener(this);
        orient.disable();
        ui.removeCallbacks(tick);
        s.save();
        super.onPause();
    }

    @Override protected void onDestroy() {
        getSystemService(DisplayManager.class).unregisterDisplayListener(displayL);
        pm.removeThermalStatusListener(thermalL);
        gl.release();
        Handler mh = mlH;
        mlH = null;
        mh.post(() -> { if (vision != null) vision.close(); vision = null; });
        mlTh.quitSafely();
        cam.release();
        snd.release();
        bg.shutdown();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) hideBars();
    }

    private void hideBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.systemBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    // ── interface ──

    private void buildUi() {
        root = new RootLayout(this);
        preview = new SurfaceView(this);
        preview.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { gl.setWindow(h.getSurface(), w, hh); }
            @Override public void surfaceDestroyed(SurfaceHolder h) { gl.setWindow(null, 0, 0); }
        });
        overlay = new OverlayView(this);
        scope = new ScopeView(this);
        top = new TopBar(this);
        strip = new ControlStrip(this);
        dial = new DialView(this);
        dial.setVisibility(View.GONE);
        lens = new LensRail(this);
        shutter = new ShutterRail(this);
        panel = new SettingsPanel(this);
        panel.setVisibility(View.INVISIBLE);
        aiPanel = new SettingsPanel(this);
        aiPanel.title = "IA NO SET";
        aiPanel.setVisibility(View.INVISIBLE);
        perm = new PermissionView(this);
        looks = new LookStrip(this);
        looks.setVisibility(View.GONE);
        recipes = new RecipeSheet(this);
        recipes.setVisibility(View.GONE);
        prompter = new com.bruno.lince.ui.PrompterView(this);
        prompter.setVisibility(View.GONE);

        root.preview = preview;
        root.overlay = overlay;
        root.scope = scope;
        root.top = top;
        root.strip = strip;
        root.dial = dial;
        root.lens = lens;
        root.shutter = shutter;
        root.panel = panel;
        root.aiPanel = aiPanel;
        root.perm = perm;
        root.looks = looks;
        root.recipes = recipes;
        root.prompter = prompter;
        // DUAL composto no GL (sem TextureView): a 2ª câmera alimenta a textura PiP do GlRenderer
        root.dualFx = s.dualFx; root.dualFy = s.dualFy; root.dualFw = s.dualFw;
        for (View v : new View[]{preview, overlay, scope, top, strip, dial, looks, lens, shutter, prompter, recipes, panel, aiPanel, perm}) root.addView(v);
        prompter.L = new com.bruno.lince.ui.PrompterView.Listener() {
            @Override public void onEdit() { editPrompter(); }
            @Override public void onClose() { s.prompter = false; s.save(); applyPrompter(); notice("Prompter fechado · religue em AJUSTES"); }
            @Override public void onChanged(int wpm, float size) { s.prompterWpm = wpm; s.prompterSize = size; s.save(); }
            @Override public void onHeight(float frac) {
                s.prompterHFrac = Math.max(0.15f, Math.min(0.65f, frac));
                root.prompterHFrac = s.prompterHFrac;
                root.requestLayout();
                s.save();
            }
        };
        applyPrompter();
        root.onBox = () -> {
            gl.p.boxL = root.box.left;
            gl.p.boxT = root.box.top;
            gl.p.boxR = root.box.right;
            gl.p.boxB = root.box.bottom;
            gl.p.radius = dp(16);
            applyPip();
        };

        lens.setListener(new LensRail.Listener() {
            @Override public void onZoom(float z) { animateZoom(z); }

            @Override public void onTorch() {
                if (info == null || !info.flash) { notice("Esta câmera não tem lanterna"); return; }
                s.torch = !s.torch;
                lens.torch = s.torch;
                lens.invalidate();
                cam.update();
            }

            @Override public void onFlip() { flip(); }
        });
        shutter.setListener(new ShutterRail.Listener() {
            @Override public void onShutter() { onShutterPress(); }
            @Override public void onMode(int m) { setMode(m); }
            @Override public void onGallery() { openGallery(); }
            @Override public void onSettings() { togglePanel(); }
            @Override public void onStudio() { openStudio(); }
            @Override public void onLooks() { toggleLooks(); }
            @Override public void onRecipes() { toggleAi(); }
        });
        looks.setListener(new LookStrip.Listener() {
            @Override public void onPick(String id) {
                s.lut = id;
                loadLut();
                s.save();
            }

            @Override public void onMix(float m) {
                s.lutMix = m;
                applyRenderer();
            }

            @Override public void onBake(boolean b) {
                if (!looks.bakeAllowed) { notice(looks.bakeWhy); return; }
                s.lutBaked = b;
                applyRenderer();
                loadLut();
                s.save();
                notice(b ? (s.photo ? "O look vai gravado na foto" : "O look vai gravado no vídeo") : "O arquivo sai limpo · look só na tela");
            }

            @Override public void onClose() { closeLooks(); }
        });
        recipes.setListener(new RecipeSheet.Listener() {
            @Override public void onRecipe(Recipes.Recipe r) { applyRecipe(r); }
            @Override public void onClose() { closeRecipes(); }
        });
        strip.setListener(new ControlStrip.Listener() {
            @Override public void onChip(int i) { MainActivity.this.onChip(i); }
            @Override public void onChipLong(int i) { toggleAuto(i); }
        });
        overlay.setListener(new OverlayView.Listener() {
            @Override public void onTapFocus(float nx, float ny) {
                if (s.mFocus) { notice("Foco manual ligado · toque longo em FOCO volta ao AF"); return; }
                float[] f = screenToFull(nx, ny);
                cam.focusAt(f[0], f[1], false);
                startTrack(f[0], f[1]);
            }

            @Override public void onLockFocus(float nx, float ny) {
                stopTrack();
                float[] f = screenToFull(nx, ny);
                cam.focusAt(f[0], f[1], true);
            }

            @Override public void onResetFocus() {
                stopTrack();
                cam.resetFocus();
                notice("Foco e exposição contínuos");
            }

            @Override public void onPinch(float f) { setZoom(s.zoom * f); }

            @Override public void onTip(boolean act) { onTipTap(act); }

            @Override public void onBackgroundTap() {
                if (aiOpen) closeAi();
                if (panelOpen) closePanel();
                if (chip >= 0) closeDial();
                if (looksOpen) closeLooks();
            }

            @Override public boolean onPipDragStart(float nx, float ny) {
                dualTouchX = nx; dualTouchY = ny;
                dualStartFx = root.dualFx; dualStartFy = root.dualFy;
                return true;
            }

            @Override public void onPipDrag(float nx, float ny) {
                root.dualFx = Math.max(0, Math.min(1f - root.dualFw, dualStartFx + (nx - dualTouchX)));
                root.dualFy = Math.max(0, Math.min(1f - pipFhNow(), dualStartFy + (ny - dualTouchY)));
                applyPip();
            }

            @Override public void onPipDragEnd() {
                s.dualFx = root.dualFx; s.dualFy = root.dualFy; s.save();
            }
        });
        scope.setListener(() -> {
            s.scope = s.scope == 1 ? 3 : (s.scope == 3 ? 2 : (s.scope == 2 ? 4 : 1));
            scope.mode = s.scope;
            scope.invalidate();
            s.save();
        });
        panel.setOnClose(this::closePanel);
        panel.setNotice(this::notice);
        aiPanel.setOnClose(this::closeAi);
        aiPanel.setNotice(this::notice);
        perm.setOnAllow(() -> {
            if (perm.denied) {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)));
            } else {
                requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, REQ_PERMS);
            }
        });
    }

    private void notice(String m) { overlay.notice(m); }

    // ── permissões ──

    private boolean hasPerms() { return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED; }

    private boolean hasMic() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == REQ_LOC) {
            if (s.sunGuide) applySun();
            return;
        }
        if (code != REQ_PERMS) return;
        if (hasPerms()) {
            perm.setVisibility(View.GONE);
            openCamera();
            if (!hasMic()) notice("Sem microfone: os vídeos ficam sem som");
        } else {
            perm.denied = !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
            perm.invalidate();
        }
    }

    // ── câmera ──

    @Override public void onGlReady(SurfaceTexture st) {
        cam.setSurfaceTexture(st);
        cam.onLensSwitch = gl::bridge;
        glReady = true;
        openCamera();
        if (s.dualCam) openFront();
    }

    private void openCamera() {
        if (!resumed || !glReady || !hasPerms() || opened) return;
        info = cam.probe(s.front);
        if (info == null) { notice("Nenhuma câmera encontrada"); return; }
        opened = true;
        fixFormat();
        setupLenses();
        Size t = texSize();
        gl.setTexSize(t.getWidth(), t.getHeight());
        root.setAspect(aspectNow());
        shutter.setModeIndex(s.mode());
        top.video = !s.photo;
        updateRotation();
        updateFormatText();
        applyRenderer();
        loadLut();
        cam.open(info, t.getWidth(), t.getHeight(), s.photo);
        syncMic();
        buildPanel();
        refreshStrip();
    }

    private void applyVolume() {
        MediaSaver.VOLUME = (s.outVolume == null || s.outVolume.isEmpty())
                ? android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY : s.outVolume;
    }

    private void setupLenses() {
        applyVolume();
        float lo = info.zoom.getLower() - 0.01f, hi = info.zoom.getUpper() + 0.01f;
        float[] all = info.front ? new float[]{1f, 2f} : new float[]{0.6f, 1f, 3f, 5f, 10f};
        String[] mm = info.front ? new String[]{"26", "52"} : new String[]{"13", "24", "70", "115", "230"};
        List<Float> st = new ArrayList<>();
        List<String> lb = new ArrayList<>();
        for (int i = 0; i < all.length; i++) if (all[i] >= lo && all[i] <= hi) { st.add(all[i]); lb.add(mm[i]); }
        float[] stops = new float[st.size()];
        for (int i = 0; i < stops.length; i++) stops[i] = st.get(i);
        lens.setStops(stops, lb.toArray(new String[0]));
        lens.torchAvailable = info.flash;
        if (!info.flash) s.torch = false;
        lens.torch = s.torch;
        s.zoom = Math.max(info.zoom.getLower(), Math.min(info.zoom.getUpper(), s.zoom));
        lens.zoom = s.zoom;
        lens.invalidate();
    }

    /** RAW é o sensor inteiro (4:3, "open gate"); foto também; vídeo e câmera lenta em 16:9. */
    private float aspectNow() { return s.photo || (s.rawVideo && info != null && info.raw10 != null) ? 4f / 3f : 16f / 9f; }

    /** Corrige o formato para o que esta câmera aceita, avisando o que mudou. */
    private void fixFormat() {
        if (info == null || s.photo) return;
        if (s.rawVideo && info.raw10 == null) { s.rawVideo = false; notice("Vídeo RAW indisponível nesta câmera"); }
        if (s.slowMo && info.slowSize == null) { s.slowMo = false; notice("Câmera lenta indisponível nesta câmera"); }
        if (s.slowMo && s.slowFps == 240 && !info.slow240) s.slowFps = 120;
        if (s.profile == Settings.P_HLG && !info.hlg) { s.profile = Settings.P_709; notice("HLG indisponível nesta câmera · gravando Rec.709"); }
        if (s.profile == Settings.P_LOG && !info.curve) { s.profile = Settings.P_709; notice("LOG indisponível nesta câmera · gravando Rec.709"); }
        if (!info.hasFps(s.fps)) s.fps = 30;
        if (!info.supports(s.recW(), s.recH(), s.fps)) {
            if (s.fps > 30 && info.supports(s.recW(), s.recH(), 30)) {
                notice(s.fps + " fps indisponível em " + resName() + " nesta câmera · usando 30");
                s.fps = 30;
            } else if (s.res == 2160) {
                s.res = 1080;
                notice("4K indisponível nesta câmera · usando 1080p");
                if (!info.supports(1920, 1080, s.fps)) s.fps = 30;
            }
        }
    }

    private String resName() { return s.res == 2160 ? "4K" : "1080p"; }

    private Size texSize() {
        if (s.photo) return info.preview43();
        if (s.slowMo && info.slowSize != null) return info.slowSize;
        if (s.rawVideo && info.raw10 != null) return info.preview43();
        if (s.profile == Settings.P_HLG && info.hlg) return new Size(1920, 1080);
        return new Size(s.recW(), s.recH());
    }

    /** Mudou formato, modo ou perfil: refaz a sessão sem fechar a câmera. */
    private void applyFormat() {
        if (info == null) return;
        stopTimelapse();
        teardownPreRoll();
        fixFormat();
        Size t = texSize();
        gl.setTexSize(t.getWidth(), t.getHeight());
        root.setAspect(aspectNow());
        shutter.setModeIndex(s.mode());
        top.video = !s.photo;
        updateFormatText();
        applyRenderer();
        sessionOpen = false;
        cam.reconfigure(t.getWidth(), t.getHeight(), s.photo, null, null);
        syncMic();
        loadLut();
        refreshStrip();
        s.save();
        panel.refresh();
    }

    private void syncMic() {
        if (recording || busy) return;
        if (s.voiceCmd) { mic.stop(); top.hasAudio = false; return; }
        if (s.photo || !hasMic() || info == null) {
            mic.stop();
            top.hasAudio = false;
            return;
        }
        mic.usbPreferred = s.usbAudio;
        mic.gainMode = s.audioGain;
        int ch = s.stereo ? 2 : 1;
        if (!mic.running() || mic.channels != ch) {
            boolean ok = mic.start(this, ch, info.realtime);
            top.hasAudio = ok;
            top.mic = mic.deviceName;
            if (!ok) notice("Microfone ocupado · o vídeo sai sem som");
        }
    }

    private android.animation.ValueAnimator rotAnim;

    /** Quanto o aparelho está girado em relação à tela deitada: 0, 90 (de cabeça para baixo em pé) ou 270 (em pé). */
    private int relRot() {
        if (deviceDeg < 0) return 0;
        int dev = (360 - deviceDeg) % 360;
        return (dev - displayDeg + 360) % 360;
    }

    /** Gira ícones e textos para ficarem de pé, sem reabrir a câmera. */
    private void updateUiRot() {
        gl.p.rotation = previewRotation();
        int rel = relRot();
        float target = rel == 270 ? -90f : (rel == 90 ? 90f : (rel == 180 ? 180f : 0f));
        if (Math.abs(target - com.bruno.lince.ui.Theme.uiRot) < 0.5f) return;
        if (rotAnim != null) rotAnim.cancel();
        rotAnim = android.animation.ValueAnimator.ofFloat(com.bruno.lince.ui.Theme.uiRot, target);
        rotAnim.setDuration(280);
        rotAnim.setInterpolator(new android.view.animation.DecelerateInterpolator());
        rotAnim.addUpdateListener(a -> {
            com.bruno.lince.ui.Theme.uiRot = (float) a.getAnimatedValue();
            invalidateTree(root);
        });
        rotAnim.start();
    }

    private static void invalidateTree(android.view.View v) {
        if (v == null) return;
        v.invalidate();
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) invalidateTree(g.getChildAt(i));
        }
    }

    /** Rotação extra gravada no MP4 para o vídeo sair em pé / de cabeça para baixo. */
    private int recExtra() { return (360 - relRot()) % 360; }

    /** Vídeo via GL: os pixels saem girados no arquivo (retrato em pé, como a nativa).
     *  O conteúdo já vem em pé do uST; girar o sampler no encoder + dimensões trocadas + hint 0.
     *  (Câmera lenta/HLG direto continuam no buffer cru do sensor + hint.) */
    private boolean encSwap() {
        int d = ((displayDeg % 360) + 360) % 360;
        return d == 0 || d == 180;
    }

    private float encRotExtra() {
        int d = ((displayDeg % 360) + 360) % 360;
        return 0f; // uST já transpõe o buffer: basta trocar L×A do encoder (retrato em pé, sem esticar)
    }

    /** EXIF/hint do MP4 direto (fórmula original, conferida contra os EXIF da Samsung). */
    private int bufferRotationHint() {
        if (info == null) return 0;
        int g = Math.max(0, deviceDeg);
        return info.front ? (info.sensorOri - g + 360) % 360 : (info.sensorOri + g) % 360;
    }

    /** Rotação de UVs da prévia/encoder (original). */
    private int previewRotation() { return -displayDeg; }

    private void updateRotation() {
        int r =getDisplay() != null ? getDisplay().getRotation() : Surface.ROTATION_90;
        displayDeg = r * 90;
        // deitado com o topo do aparelho para a esquerda (90°), a lente frontal fica na esquerda da tela
        boolean ll = displayDeg == 90;
        if (root != null && root.lensLeft != ll) { root.lensLeft = ll; root.requestLayout(); }
        cam.setDisplayDeg(displayDeg);
        gl.p.rotation = previewRotation();
        gl.p.mirrorRecord = info != null && info.front;
        applyPip();
        updateUiRot();
    }

    private final DisplayManager.DisplayListener displayL = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) { updateRotation(); }
    };

    private void applyRenderer() {
        GlRenderer.Params p = gl.p;
        p.rotation = previewRotation();
        p.sensorOri = info != null ? info.sensorOri : 90;
        p.hlgPreview = s.profile == Settings.P_HLG && s.mode() == 1 && !s.slowMo && info != null && info.hlg;
        p.hlKnee = s.hlProtect ? 1f : 0f;
        p.lutMix = s.lutMix;
        p.lutBaked = s.lutBaked && s.profile != Settings.P_HLG && !s.photo;
        p.zebra = s.zebra / 100f;
        p.peak = s.peaking > 0;
        float[] pc = PEAK_COLORS[Math.max(0, Math.min(4, s.peaking))];
        p.pr = pc[0];
        p.pg = pc[1];
        p.pb = pc[2];
        p.falseColor = s.falseColor;
        overlay.grid = s.grid;
        overlay.level = s.level;
        overlay.guideAr = Settings.GUIDE_AR[Math.max(0, Math.min(Settings.GUIDE_AR.length - 1, s.guide))];
        overlay.guideName = s.guide > 0 ? Settings.GUIDES[s.guide] : null;
        overlay.desqName = s.desq > 0 ? Settings.DESQ[s.desq] : null;
        p.desqueeze = Settings.DESQ_K[Math.max(0, Math.min(3, s.desq))];
        overlay.invalidate();
        scope.mode = Math.max(1, s.scope);
        scope.setVisibility(s.scope > 0 && !looksOpen ? View.VISIBLE : View.GONE);
    }

    private void loadLut() {
        final String id = s.lut == null ? "none" : s.lut;
        final boolean log = s.profile == Settings.P_LOG;
        // WYSIWYG: foto sai sempre com o look que está na tela (o "só na tela" vale só pro vídeo)
        final boolean bakePhoto = s.photo;
        top.look = lookName(id);
        if ("none".equals(id) && !log) {
            gl.setLut(null);
            gl.p.vig = 0;
            gl.p.grain = 0;
            curLut = null;
            curDev = new Develop();
            cam.jpegFilter = null;
            refreshStrip();
            return;
        }
        bg.execute(() -> {
            Lut l = null;
            Develop d = new Develop();
            String err = null;
            try {
                if (id.startsWith(LutStore.PREFIX)) {
                    l = LutStore.load(this, id.substring(LutStore.PREFIX.length()));
                } else {
                    Presets.Look k = UserPresets.find(this, id);
                    if (k == null) throw new Exception("look não encontrado");
                    d = k.dev;
                    l = DevelopLut.bake(d, log);
                }
            } catch (Exception e) {
                err = e.getMessage();
            }
            final Lut fl = l;
            final Develop fd = d;
            final String fe = err;
            ui.post(() -> {
                if (!id.equals(s.lut == null ? "none" : s.lut)) return;
                if (fl == null) {
                    s.lut = "none";
                    gl.setLut(null);
                    gl.p.vig = 0;
                    gl.p.grain = 0;
                    curLut = null;
                    cam.jpegFilter = null;
                    top.look = "";
                    notice("Não foi possível abrir o look: " + fe);
                } else {
                    gl.setLut(fl);
                    gl.p.vig = fd.vignette / 100f;
                    gl.p.grain = fd.grain / 100f;
                    gl.p.grainSize = fd.grainSize;
                    curLut = fl;
                    curDev = fd;
                    cam.jpegFilter = bakePhoto && !"none".equals(id)
                            ? jpeg -> PhotoDev.develop(this, jpeg, curDev, curLut, s.lutMix) : null;
                }
                refreshStrip();
            });
        });
    }

    private String lookName(String id) {
        if (id == null || "none".equals(id)) return "";
        if (id.startsWith(LutStore.PREFIX)) return id.substring(LutStore.PREFIX.length()).toUpperCase();
        Presets.Look k = UserPresets.find(this, id);
        return k != null ? k.name : "";
    }

    private List<LookStrip.Item> lookItems() {
        List<LookStrip.Item> l = new ArrayList<>();
        l.add(new LookStrip.Item("none", s.profile == Settings.P_LOG && !s.photo ? "LOG→709" : "NATURAL", "BASE"));
        for (Presets.Look k : UserPresets.list(this)) l.add(new LookStrip.Item(k.id, k.name, UserPresets.CAT));
        for (Presets.Look k : Presets.builtin()) l.add(new LookStrip.Item(k.id, k.name, k.cat));
        for (String n : LutStore.list(this)) l.add(new LookStrip.Item(LutStore.PREFIX + n, n.toUpperCase(), "LUTS"));
        return l;
    }

    // ── looks e receitas ──

    private void toggleLooks() {
        if (looksOpen) closeLooks();
        else openLooks();
    }

    private void openLooks() {
        if (info == null) return;
        if (panelOpen) closePanel();
        closeDial();
        closeRecipes();
        looksOpen = true;
        looks.setItems(lookItems());
        looks.selected = s.lut == null ? "none" : s.lut;
        looks.mix = s.lutMix;
        boolean hlg = !s.photo && s.profile == Settings.P_HLG;
        looks.bakeAllowed = !hlg;
        looks.bakeWhy = hlg ? "Em HLG a câmera grava direto no codificador · o look fica só na tela" : null;
        looks.baked = s.lutBaked;
        thumbLuts.clear();
        gl.p.rawWanted = true;
        lastThumbs = 0;
        scope.setVisibility(View.GONE);
        looks.setAlpha(0f);
        looks.setTranslationY(dp(12));
        looks.setVisibility(View.VISIBLE);
        looks.post(looks::reveal);
        looks.animate().alpha(1f).translationY(0).setDuration(180).start();
        shutter.looksOn = true;
        shutter.invalidate();
        strip.selected = ControlStrip.LUT;
        strip.invalidate();
    }

    private void closeLooks() {
        if (!looksOpen) return;
        looksOpen = false;
        gl.p.rawWanted = false;
        scope.setVisibility(s.scope > 0 ? View.VISIBLE : View.GONE);
        shutter.looksOn = false;
        shutter.invalidate();
        if (chip < 0) { strip.selected = -1; strip.invalidate(); }
        looks.animate().alpha(0f).setDuration(140).withEndAction(() -> {
            if (!looksOpen) {
                looks.setVisibility(View.GONE);
                for (Bitmap b : looks.thumbs.values()) b.recycle();
                looks.thumbs.clear();
            }
        }).start();
    }

    private void openRecipes() {
        if (info == null) return;
        if (recording || busy) { notice("Pare a gravação para trocar de receita"); return; }
        if (panelOpen) closePanel();
        closeDial();
        closeLooks();
        recipesOpen = true;
        recipes.setAlpha(0f);
        recipes.setVisibility(View.VISIBLE);
        recipes.animate().alpha(1f).setDuration(180).start();
        shutter.recipesOn = true;
        shutter.invalidate();
    }

    private void closeRecipes() {
        if (!recipesOpen) return;
        recipesOpen = false;
        shutter.recipesOn = false;
        shutter.invalidate();
        recipes.animate().alpha(0f).setDuration(140).withEndAction(() -> { if (!recipesOpen) recipes.setVisibility(View.GONE); }).start();
    }

    private void applyRecipe(Recipes.Recipe r) {
        if (info == null) return;
        if (recording || busy) { notice("Pare a gravação para trocar de receita"); return; }
        boolean modeChanged = s.photo != r.photo;
        s.photo = r.photo;
        if (r.photo) {
            s.raw = r.raw && info.raw;
        } else {
            s.res = r.res;
            s.fps = r.fps;
            s.profile = r.profile;
            s.hevc = true;
            int st = r.stab;
            if (st == 2 && !info.eis) st = 1;
            if (st == 1 && !info.ois) st = 0;
            s.stab = st;
            if (r.angle > 0) {
                s.angle = true;
                s.mShutter = true;
                s.angleDeg = r.angle;
            } else {
                s.mShutter = false;
            }
        }
        s.mIso = false;
        s.zebra = r.zebra;
        s.peaking = r.peaking;
        s.grid = r.grid;
        s.lut = r.look;
        s.lutBaked = r.baked;
        s.lutMix = 1f;
        closeDial();
        applyFormat();
        if (modeChanged) buildPanel();
        setZoom(r.zoom);
        applyRenderer();
        loadLut();
        cam.update();
        refreshStrip();
        s.save();
        closeRecipes();
        notice(r.name + " · " + r.spec());
    }

    private void openStudio() {
        if (recording || busy) { notice("Pare a gravação para abrir o Estúdio"); return; }
        startActivity(new Intent(this, com.bruno.lince.editor.EditorActivity.class));
    }

    private void openPhotoStudio() {
        Intent i = new Intent(this, StudioActivity.class);
        if (lastUri != null && lastMime != null && lastMime.startsWith("image/")) {
            i.setData(lastUri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        startActivity(i);
    }

    /** Troca de lente com rampa (450 ms, entra e sai devagar): sem salto seco no meio do take. */
    private void animateZoom(float z) {
        if (info == null) return;
        if (!s.smoothLens) { setZoom(z); return; }
        if (zoomAnim != null) zoomAnim.cancel();
        float from = s.zoom;
        // zoom anda em escala logarítmica (cada lente "pesa" igual)
        zoomAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        zoomAnim.setDuration(recording ? 900 : 450);
        zoomAnim.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        zoomAnim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            setZoom((float) (from * Math.pow(z / from, t)));
        });
        zoomAnim.start();
    }

    private void setZoom(float z) {
        if (info == null) return;
        float prev = s.zoom;
        s.zoom = Math.max(info.zoom.getLower(), Math.min(info.zoom.getUpper(), z));
        lens.zoom = s.zoom;
        lens.invalidate();
        cam.update();
        // Cruzou para a zona ultra-wide (ou voltou): em foto a sessão precisa dos streams da UW
        // (JPEG <=12 MP, sem RAW) — com os da principal o HAL nunca troca de física. Em vídeo a
        // troca lógica funciona sozinha; gravando, não mexe na sessão.
        if (!recording && !info.front && (s.photo || s.rawVideo) && (prev < 0.9f) != (s.zoom < 0.9f)) cam.restartSession();
    }

    private void flip() {
        if (recording || busy) { notice("Pare a gravação para trocar de câmera"); return; }
        s.front = !s.front;
        if (s.dualCam) stopDualCam();
        s.zoom = 1f;
        s.torch = false;
        s.mFocus = false;
        closeDial();
        cam.close();
        opened = false;
        sessionOpen = false;
        openCamera();
        if (s.dualCam) openFront();
    }

    private void setMode(int m) {
        if (m == s.mode()) return;
        if (recording || busy) { notice("Pare a gravação para trocar de modo"); return; }
        if (info != null && m == 3 && info.raw10 == null) { notice("Vídeo RAW indisponível nesta câmera"); return; }
        if (info != null && m == 2 && info.slowSize == null) { notice("Câmera lenta indisponível nesta câmera"); return; }
        s.setMode(m);
        closeDial();
        applyFormat();
        buildPanel();
        if (m == 3) notice("RAW10 · sensor inteiro 4080×3060 · ~28 GB por minuto · revele ou exporte DNG no Estúdio");
        if (m == 2) notice("Câmera lenta " + s.slowFps + " fps · toca " + (s.slowFps / 30) + "× mais devagar · sem som");
    }

    // ── CameraEngine.Listener ──

    @Override public void onSessionReady() {
        sessionOpen = true;
        refreshStrip();
        ensurePreRoll();
        runTest();
    }

    // ── pré-gravação (PRÉ-REC): encoder ligado antes do REC, anel de pacotes ──
    private Recorder preRec;

    private boolean preRollOk() {
        return s.preRoll && !recording && s.mode() == 1 && !s.slowMo && !s.rawVideo && !s.apv
                && s.profile != Settings.P_HLG && info != null && sessionOpen && mic.running();
    }

    private void ensurePreRoll() {
        if (!preRollOk()) { teardownPreRoll(); return; }
        if (preRec != null) return;
        try {
            Recorder r = new Recorder(this);
            r.tcSidecar = s.tcSidecar;
            r.armPreRoll(s.preRollSecs);
            boolean swap = encSwap();
            int ew = swap ? s.recH() : s.recW(), eh = swap ? s.recW() : s.recH();
            gl.p.encRot = encRotExtra();
            Surface in = r.prepare(ew, eh, s.fps, s.hevc, s.bitrate(), false, mic.channels, 0);
            r.start();
            preRec = r;
            mic.setSink(r::onPcm);
            gl.setEncoder(in, ew, eh);
        } catch (Exception e) {
            Log.w("LinceCam", "preRoll indisponível: " + e.getMessage());
            preRec = null;
        }
    }

    private void teardownPreRoll() {
        if (preRec == null || recording) return;
        Recorder r = preRec;
        preRec = null;
        mic.setSink(null);
        gl.setEncoder(null, 0, 0);
        bg.execute(r::discard);
    }

    // ── teste automático pelo adb: am start ... --ei testMode 3 --ei testSecs 4 (grava e para sozinho) ──
    private int testMode = -1, testSecs;

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        readTest(i);
        if (sessionOpen) runTest();
    }

    private void readTest(Intent i) {
        if (i != null && (i.hasExtra("testPortrait") || i.hasExtra("testObjects") || i.hasExtra("testFrame"))) {
            s.aiPortrait = Math.max(0, Math.min(2, i.getIntExtra("testPortrait", s.aiPortrait)));
            s.aiObjects = i.getBooleanExtra("testObjects", s.aiObjects);
            s.aiFrame = i.getBooleanExtra("testFrame", s.aiFrame);
            i.removeExtra("testPortrait"); i.removeExtra("testObjects"); i.removeExtra("testFrame");
            if (gl != null) updateMl();
        }
        if (i != null && i.hasExtra("testPrompter")) { s.prompter = i.getBooleanExtra("testPrompter", false); i.removeExtra("testPrompter"); if (prompter != null) applyPrompter(); }
        if (i == null || !i.hasExtra("testMode")) return;
        testMode = i.getIntExtra("testMode", -1);
        testSecs = i.getIntExtra("testSecs", 3);
        i.removeExtra("testMode");
    }

    private void runTest() {
        if (testMode < 0) return;
        if (s.mode() != testMode) { int m = testMode; ui.postDelayed(() -> setMode(m), 800); return; }
        int secs = testSecs;
        testMode = -1;
        ui.postDelayed(() -> {
            startRecording();
            ui.postDelayed(() -> stopRecording(false), secs * 1000L);
        }, 2500);
    }

    @Override public void onLive(CameraEngine.Live l) {
        live = l;
        refreshStrip();
        if (chip >= 0 && dial.getVisibility() == View.VISIBLE) followAuto();
    }

    @Override public void onPhotoSaved(Uri uri, String mime) {
        if ("image/jpeg".equals(mime)) {
            setLast(uri, mime);
            if (stacking) {
                stackUris.add(uri);
                if (stackUris.size() >= stackTarget) finishStack();
                else ui.postDelayed(this::takePhoto, 400);
                return;
            }
            notice(s.raw && info != null && info.raw ? "Foto salva · RAW a caminho" : "Foto salva em Imagens/LinceCam");
        } else {
            notice("RAW (DNG) salvo em Imagens/LinceCam");
        }
    }

    @Override public void onNotice(String msg) { notice(msg); }

    @Override public void onRawFrame(int[] px, int w, int h) {
        if (!looksOpen || thumbBusy) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastThumbs < 350) return;
        lastThumbs = now;
        thumbBusy = true;
        final boolean log = s.profile == Settings.P_LOG && !s.photo;
        final List<LookStrip.Item> items = lookItems();
        bg.execute(() -> {
            Map<String, Bitmap> out = new HashMap<>();
            int[] buf = new int[px.length];
            for (LookStrip.Item it : items) {
                try {
                    Lut l = thumbLut(it.id, log);
                    if (l != null) l.apply(px, buf, 1f);
                    else System.arraycopy(px, 0, buf, 0, px.length);
                    out.put(it.id, Bitmap.createBitmap(buf, w, h, Bitmap.Config.ARGB_8888));
                } catch (Exception ignored) { }
            }
            ui.post(() -> {
                thumbBusy = false;
                if (!looksOpen) return;
                looks.thumbs.clear();
                looks.thumbs.putAll(out);
                looks.invalidate();
            });
        });
    }

    /** LUT pequena (17³) de cada look, para as miniaturas. Roda no bg. */
    private Lut thumbLut(String id, boolean log) throws Exception {
        String key = id + (log ? "|log" : "");
        Lut l = thumbLuts.get(key);
        if (l != null || thumbLuts.containsKey(key)) return l;
        if ("none".equals(id)) l = log ? DevelopLut.bake(new Develop(), true, 17) : null;
        else if (id.startsWith(LutStore.PREFIX)) l = LutStore.load(this, id.substring(LutStore.PREFIX.length()));
        else {
            Presets.Look k = UserPresets.find(this, id);
            l = k == null ? null : DevelopLut.bake(k.dev, log, 17);
        }
        thumbLuts.put(key, l);
        return l;
    }

    @Override public void onAnalysis(GlRenderer.Analysis a) {
        if (scope.getVisibility() == View.VISIBLE) scope.setData(a);
        cam.onMeanLuma(a.mean);
        lastAnalysis = a;
        long now = SystemClock.uptimeMillis();
        if (now - lastAssist > 1000 && info != null) {
            lastAssist = now;
            com.bruno.lince.ai.SceneAssistant.Tip t = s.aiAssist ? assistant.evaluate(a, faceCount, rollF, s, live.iso, info.front, recording) : null;
            tipNow = t;
            overlay.tip = t == null ? null : t.text;
            overlay.tipAction = t == null ? null : t.action;
            overlay.invalidate();
            if (aiOpen) aiPanel.refresh();
        }
        if (s.aiFrame && now - lastFaceSeen > 1800 && now - lastSubjectSeen > 1800) { gl.p.cropS = 1f; gl.p.cropX = 0; gl.p.cropY = 0; }
        if (faceCount > 0 || s.aiFrame) remapFaces();
    }

    @Override public void onFaces(float[] f, int n) {
        facesRaw = f;
        faceCount = n;
        if (n > 0) lastFaceSeen = SystemClock.uptimeMillis();
        if (s.aiFrame && n > 0) frameFace();
        remapFaces();
    }

    // ── foco que segue o objeto tocado ──

    private float trackPX = -1, trackPY;          // ponto tocado esperando o detector achar o objeto
    private float[] trackBox;                       // objeto seguido (quadro inteiro, 0..1)
    private int trackCls = -1;
    private long trackSeen, trackAsked;

    // timelapse / empilhamento (média de fotos)
    private static final int[] TIMELAPSE_MS = {1000, 2000, 5000, 10000, 30000};
    private boolean tlRun;
    private int tlCount;
    private boolean stacking;
    private int stackTarget;
    private final ArrayList<Uri> stackUris = new ArrayList<>();
    private final Runnable tlTick = new Runnable() {
        @Override public void run() {
            if (!tlRun) return;
            takePhoto();
            tlCount++;
            ui.postDelayed(this, TIMELAPSE_MS[Math.max(0, Math.min(4, s.timelapseInt))]);
        }
    };

    private void stopTimelapse() {
        if (!tlRun) return;
        tlRun = false;
        ui.removeCallbacks(tlTick);
    }

    private void toggleTimelapse() {
        if (tlRun) {
            stopTimelapse();
            notice("Timelapse parado · " + tlCount + " fotos");
            return;
        }
        if (!sessionOpen) { notice("A câmera ainda está abrindo"); return; }
        tlRun = true;
        tlCount = 0;
        notice("Timelapse a cada " + (TIMELAPSE_MS[Math.max(0, Math.min(4, s.timelapseInt))] / 1000) + "s · toque de novo p/ parar");
        tlTick.run();
    }

    private void finishStack() {
        stacking = false;
        final ArrayList<Uri> src = new ArrayList<>(stackUris);
        stackUris.clear();
        bg.execute(() -> {
            String err = null;
            Uri saved = null;
            int done = 0;
            try {
                int W = 0, H = 0;
                long[] sum = null;
                for (Uri u : src) {
                    Bitmap b = null;
                    try {
                        InputStream in = getContentResolver().openInputStream(u);
                        if (in != null) { b = BitmapFactory.decodeStream(in); in.close(); }
                    } catch (Exception ignored) { }
                    if (b == null) continue;
                    Bitmap s2 = b.getWidth() > 2048
                            ? Bitmap.createScaledBitmap(b, 2048, Math.max(1, b.getHeight() * 2048 / b.getWidth()), true) : b;
                    if (s2 != b) b.recycle();
                    if (sum == null) { W = s2.getWidth(); H = s2.getHeight(); sum = new long[W * H * 3]; }
                    if (s2.getWidth() == W && s2.getHeight() == H) {
                        int[] px = new int[W * H];
                        s2.getPixels(px, 0, W, 0, 0, W, H);
                        for (int i = 0; i < px.length; i++) {
                            int p = px[i];
                            sum[i * 3] += (p >> 16) & 255;
                            sum[i * 3 + 1] += (p >> 8) & 255;
                            sum[i * 3 + 2] += p & 255;
                        }
                        done++;
                    }
                    s2.recycle();
                }
                if (done >= 2 && sum != null) {
                    int[] out = new int[W * H];
                    for (int i = 0; i < W * H; i++) {
                        out[i] = (255 << 24) | ((int) (sum[i * 3] / done) << 16) | ((int) (sum[i * 3 + 1] / done) << 8) | (int) (sum[i * 3 + 2] / done);
                    }
                    Bitmap ob = Bitmap.createBitmap(out, W, H, Bitmap.Config.ARGB_8888);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    ob.compress(Bitmap.CompressFormat.JPEG, 95, bos);
                    ob.recycle();
                    saved = MediaSaver.saveBytes(this, MediaSaver.name("jpg"), "image/jpeg", bos.toByteArray());
                }
            } catch (Exception e) {
                err = e.getMessage();
            }
            final Uri su = saved;
            final int dn = done;
            final String ferr = err;
            ui.post(() -> {
                if (su != null) {
                    setLast(su, "image/jpeg");
                    notice("Empilhamento de " + dn + " fotos salvo (redução de ruído)");
                } else notice("Empilhamento falhou" + (ferr != null ? ": " + ferr : ""));
            });
        });
    }

    /** WB pelo alvo: estima a temperatura pela média de cor da cena (cartão claro no centro). */
    private void wbFromTarget() {
        GlRenderer.Analysis a = lastAnalysis;
        if (a == null || a.mg <= 0.001f) { notice("Sem leitura de cena ainda — enquadre o alvo"); return; }
        float r = a.mr / a.mg, b = a.mb / a.mg;
        float[][] tab = {{2500, 1.85f, 0.55f}, {3200, 1.45f, 0.72f}, {4000, 1.22f, 0.87f},
                {4800, 1.08f, 0.96f}, {5600, 0.98f, 1.04f}, {6500, 0.90f, 1.12f}, {7500, 0.84f, 1.20f}};
        float best = 1e9f;
        int kel = 5600;
        for (float[] t : tab) {
            float d = (r - t[1]) * (r - t[1]) + (b - t[2]) * (b - t[2]);
            if (d < best) { best = d; kel = (int) t[0]; }
        }
        s.mWb = true;
        s.kelvin = kel;
        cam.update();
        refreshStrip();
        s.save();
        notice("WB pelo alvo: " + kel + "K");
    }

    // ── comando de voz ──
    private SpeechRecognizer voiceRec;

    private final RecognitionListener voiceListener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle b) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float f) { }
        @Override public void onBufferReceived(byte[] b) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onPartialResults(Bundle b) { }
        @Override public void onEvent(int t, Bundle b) { }
        @Override public void onError(int e) {
            if (s.voiceCmd) ui.postDelayed(MainActivity.this::startVoice0, 700);
        }
        @Override public void onResults(Bundle r) {
            java.util.ArrayList<String> res = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (res != null && !res.isEmpty()) {
                String t = res.get(0).toLowerCase(Locale.ROOT);
                if (t.contains("parar") || t.contains("para")) {
                    if (recording) stopRecording(false);
                } else if (t.contains("foto") || t.contains("gravar") || t.contains("iniciar") || t.contains("comecar") || t.contains("começar")) {
                    onShutterPress();
                }
            }
            if (s.voiceCmd) ui.postDelayed(MainActivity.this::startVoice0, 400);
        }
    };

    private void setVoice(boolean on) {
        s.voiceCmd = on;
        s.save();
        if (on) startVoice0();
        else {
            if (voiceRec != null) {
                try { voiceRec.cancel(); voiceRec.destroy(); } catch (Exception ignored) { }
                voiceRec = null;
            }
            syncMic();
        }
    }

    private void startVoice0() {
        if (!s.voiceCmd) return;
        Intent probe = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        if (getPackageManager().resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY) == null) {
            notice("Reconhecimento de voz indisponível neste aparelho");
            s.voiceCmd = false;
            return;
        }
        mic.stop();
        if (voiceRec == null) {
            voiceRec = SpeechRecognizer.createSpeechRecognizer(this);
            voiceRec.setRecognitionListener(voiceListener);
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
        try { voiceRec.startListening(i); } catch (Exception e) {
            ui.postDelayed(this::startVoice0, 800);
        }
    }

    // ── guia do sol ──
    private void toggleSun(boolean on) {
        s.sunGuide = on;
        s.save();
        if (!on) {
            overlay.sunAzRel = -999f;
            overlay.sunPath = null;
            overlay.invalidate();
            try {
                Sensor ms = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
                if (ms != null) sm.unregisterListener(this, ms);
            } catch (Exception ignored) { }
            return;
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
            return;
        }
        applySun();
    }

    private void applySun() {
        LocationManager lm = getSystemService(LocationManager.class);
        Location loc = null;
        try {
            if (lm != null) {
                loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (loc == null) loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                if (loc == null) loc = lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER);
            }
        } catch (Exception ignored) { }
        if (loc != null && System.currentTimeMillis() - loc.getTime() < 120_000) {
            finishSun(loc);
            return;
        }
        if (lm == null) {
            if (loc != null) finishSun(loc);
            else notice("Sem posição do aparelho (GPS) — tente ao ar livre");
            return;
        }
        final Location stale = loc;
        if (stale == null) notice("Buscando posição GPS…");
        final android.location.LocationListener ll = new android.location.LocationListener() {
            private boolean done;
            @Override public void onLocationChanged(Location l) {
                if (done) return;
                done = true;
                try { lm.removeUpdates(this); } catch (Exception ignored) { }
                finishSun(l);
            }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0, ll); } catch (Exception ignored) { }
        try { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 0, 0, ll); } catch (Exception ignored) { }
        ui.postDelayed(() -> {
            try { lm.removeUpdates(ll); } catch (Exception ignored) { }
            if (stale != null) finishSun(stale);
            else if (!ll.toString().isEmpty()) notice("Sem posição do aparelho (GPS) — tente ao ar livre");
        }, 8000);
    }

    private void finishSun(Location loc) {
        float[] se = SunGuide.position(loc.getLatitude(), loc.getLongitude(), System.currentTimeMillis());
        sunAzAbs = se[0];
        sunElNow = se[1];
        // caminho do sol no dia (pontos a cada 20 min, do nascer ao pôr aproximado)
        try {
            java.util.ArrayList<Float> pts = new java.util.ArrayList<>();
            long now = System.currentTimeMillis();
            long dayStart = now - (now % 86400000L);
            for (long t = dayStart - 2 * 3600000L; t < dayStart + 26 * 3600000L; t += 1200000L) {
                float[] p = SunGuide.position(loc.getLatitude(), loc.getLongitude(), t);
                if (p[1] > -8) { pts.add(p[0]); pts.add(p[1]); }
            }
            float[] arr = new float[pts.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = pts.get(i);
            overlay.sunPath = arr;
        } catch (Exception ignored) { }
        try {
            Sensor ms = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            if (ms != null) sm.registerListener(this, ms, SensorManager.SENSOR_DELAY_GAME);
        } catch (Exception ignored) { }
        lastSunRel = 999f;
        updateSunMarker();
        notice("Sol: azimute " + Math.round(sunAzAbs) + "° · elevação " + Math.round(sunElNow) + "°");
    }

    // ── HDMI ──
    private HdmiPresentation hdmiPres;

    // DUAL CAM + RTMP
    private TextureView dualView;
    private CameraEngine frontCam;
    private CamInfo frontInfo;
    private Recorder dualRec;
    private RtmpPublisher rtmpPub;
    private float dualTouchX, dualTouchY, dualStartFx, dualStartFy;

    private void setHdmi(boolean on) {
        s.hdmi = on;
        s.save();
        if (!on) {
            if (hdmiPres != null) { try { hdmiPres.dismiss(); } catch (Exception ignored) { } hdmiPres = null; }
            gl.setHdmiSurface(null, 0, 0);
            return;
        }
        DisplayManager dm = getSystemService(DisplayManager.class);
        Display target = null;
        if (dm != null) for (Display d : dm.getDisplays()) {
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY) { target = d; break; }
        }
        if (target == null) {
            notice("Nenhuma tela externa (HDMI) encontrada");
            s.hdmi = false;
            return;
        }
        hdmiPres = new HdmiPresentation(this, target, (surf, w, h) -> gl.setHdmiSurface(surf, w, h));
        hdmiPres.show();
        notice("HDMI: " + target.getName());
    }

    // ── DUAL CAM ──
    private void setDual(boolean on) {
        s.dualCam = on;
        s.save();
        if (!on) {
            stopDualCam();
            applyPip();
            return;
        }
        root.dualFx = s.dualFx; root.dualFy = s.dualFy; root.dualFw = s.dualFw;
        applyPip();
        openFront();
        notice("DUAL: segunda imagem no mesmo vídeo (arraste a janela p/ mover)");
    }

    private void openFront() {
        if (gl == null || gl.pipTexture() == null) { ui.postDelayed(this::openFront, 400); return; }
        stopDualCam();
        CamInfo fi = cam.probe(!s.front);
        if (fi == null) { notice("Sem segunda câmera p/ DUAL"); return; }
        frontInfo = fi;
        frontCam = new CameraEngine(this, s, new CameraEngine.Listener() {
            @Override public void onSessionReady() { }
            @Override public void onLive(CameraEngine.Live l) { }
            @Override public void onPhotoSaved(Uri u, String m) { }
            @Override public void onNotice(String msg) { notice(msg); }
        });
        frontCam.setSurfaceTexture(gl.pipTexture());
        frontCam.open(fi, 1280, 720, true); // prévia contínua (PiP no GL) + leitor JPEG p/ foto DUAL
        applyPip();
    }

    /** Altura da janela PiP como fração da altura da caixa (acompanha o formato da tela). */
    private float pipFhNow() {
        float bw = root.box.width(), bh = root.box.height();
        if (bw <= 0 || bh <= 0) return 0.3f;
        float pw = bw * root.dualFw;
        float ph = root.getHeight() > root.getWidth() ? pw * 16f / 9f : pw * 9f / 16f;
        return Math.min(ph, bh * 0.42f) / bh;
    }

    /** Publica posição/tamanho do PiP (monitor, HDMI e arquivo) e o hint do encoder. */
    private void applyPip() {
        if (gl == null || root == null) return;
        float fh = pipFhNow();
        root.dualFx = Math.max(0, Math.min(1f - root.dualFw, root.dualFx));
        root.dualFy = Math.max(0, Math.min(1f - fh, root.dualFy));
        gl.p.pipOn = s.dualCam;
        gl.p.pipMirror = frontInfo != null && frontInfo.front;
        gl.p.pipSensorOri = frontInfo != null ? frontInfo.sensorOri : 270;
        gl.p.pipFx = root.dualFx; gl.p.pipFy = root.dualFy;
        gl.p.pipFw = root.dualFw; gl.p.pipFh = fh;
        gl.p.encHint = 0; // pixels já girados no encoder GL: arquivo em pé, sem hint
        gl.p.encRot = encRotExtra();
        if (overlay != null) {
            overlay.pipOn = s.dualCam;
            overlay.pipFx = root.dualFx; overlay.pipFy = root.dualFy;
            overlay.pipFw = root.dualFw; overlay.pipFh = fh;
        }
    }

    // (o PiP DUAL é desenhado pelo GlRenderer com a mesma rotação da prévia principal)

    private void stopDualCam() {
        if (frontCam != null) { frontCam.release(); frontCam = null; }
        frontInfo = null;
    }

    // (sem Recorder separado: o PiP entra no arquivo principal pelo passe do encoder)



    // ── RTMP ──
    private void attachRtmp(Recorder r) {
        if (!s.rtmpOn || r == null) return;
        closeRtmp();
        RtmpPublisher pub = new RtmpPublisher(msg -> ui.post(() -> notice(msg)));
        rtmpPub = pub;
        r.sink = pub;
        pub.connect(s.rtmpUrl);
        notice("RTMP: conectando…");
    }

    private void closeRtmp() {
        if (rtmpPub != null) { rtmpPub.close(); rtmpPub = null; }
    }

    /** Fatores do cover-crop do monitor (mesma conta do GlRenderer, aspecto efetivo pós-rotação). */
    private float[] coverXY() {
        if (info == null || root == null || root.box.width() <= 0) return new float[]{1f, 1f};
        Size t = texSize();
        float effA = t.getWidth() / (float) Math.max(1, t.getHeight());
        int tot = ((info.sensorOri + previewRotation()) % 360 + 360) % 360;
        if (tot == 90 || tot == 270) effA = 1f / effA;
        float boxA = root.box.width() / Math.max(1f, root.box.height());
        float cx = 1f, cy = 1f;
        if (effA > boxA) cx = boxA / effA; else cy = effA / boxA;
        return new float[]{cx, cy};
    }

        // (mirror frontal aplicado logo abaixo, antes do cover)
    private float[] screenToFull(float ox, float oy) {
        if (info != null && info.front) ox = 1f - ox; // prévia frontal espelhada
        float[] cv = coverXY();
        float px = 0.5f + (ox - 0.5f) / cv[0], py = 0.5f + (oy - 0.5f) / cv[1];
        float cs = 1f / Math.max(1f, gl.p.curS), cx = gl.p.curX, cy = gl.p.curY, dq = Settings.DESQ_K[Math.max(0, Math.min(3, s.desq))];
        float csx = cs / dq;
        float fx = (px - 0.5f) * csx + 0.5f + cx;
        float fy = 0.5f - (0.5f - py) * cs - cy;
        return new float[]{Math.max(0, Math.min(1, fx)), Math.max(0, Math.min(1, fy))};
    }

    private void startTrack(float fx, float fy) {
        trackBox = null;
        trackCls = -1;
        trackPX = fx;
        trackPY = fy;
        trackAsked = SystemClock.uptimeMillis();
        updateMl(); // liga o detector se ele não estava rodando
        overlay.track = null;
        overlay.invalidate();
    }

    private void stopTrack() {
        trackPX = -1;
        trackBox = null;
        trackCls = -1;
        overlay.track = null;
        overlay.invalidate();
        updateMl();
    }

    private boolean tracking() { return trackPX >= 0 || trackBox != null; }

    /** A cada detecção: acha o objeto tocado (ou o mesmo de antes) e manda a região de foco para ele. */
    private void updateTrack(com.bruno.lince.ml.Vision.Objects ob) {
        if (!tracking() || ob == null) return;
        long now = SystemClock.uptimeMillis();
        int best = -1;
        float bestScore = 0;
        for (int i = 0; i < ob.n; i++) {
            float x0 = ob.box[i * 4], y0 = ob.box[i * 4 + 1], x1 = ob.box[i * 4 + 2], y1 = ob.box[i * 4 + 3];
            float sc;
            if (trackBox == null) {
                // primeiro: o menor objeto que contém o ponto tocado (o mais específico)
                if (trackPX < x0 || trackPX > x1 || trackPY < y0 || trackPY > y1) continue;
                sc = 1f / Math.max(1e-4f, (x1 - x0) * (y1 - y0));
            } else {
                // depois: mesma classe, o que mais se sobrepõe à caixa anterior (ou o centro mais perto)
                if (ob.cls[i] != trackCls) continue;
                float ix = Math.max(0, Math.min(x1, trackBox[2]) - Math.max(x0, trackBox[0]));
                float iy = Math.max(0, Math.min(y1, trackBox[3]) - Math.max(y0, trackBox[1]));
                float inter = ix * iy, uni = (x1 - x0) * (y1 - y0) + (trackBox[2] - trackBox[0]) * (trackBox[3] - trackBox[1]) - inter;
                float iou = uni > 0 ? inter / uni : 0;
                float dx = (x0 + x1 - trackBox[0] - trackBox[2]) / 2, dy = (y0 + y1 - trackBox[1] - trackBox[3]) / 2;
                float dist = (float) Math.hypot(dx, dy);
                if (iou < 0.05f && dist > 0.25f) continue;
                sc = iou + Math.max(0, 0.25f - dist);
            }
            if (sc > bestScore) { bestScore = sc; best = i; }
        }
        if (best >= 0) {
            float[] nb = {ob.box[best * 4], ob.box[best * 4 + 1], ob.box[best * 4 + 2], ob.box[best * 4 + 3]};
            if (trackBox != null) for (int k = 0; k < 4; k++) nb[k] = trackBox[k] * 0.35f + nb[k] * 0.65f; // sem tremer
            boolean first = trackBox == null;
            trackBox = nb;
            trackCls = ob.cls[best];
            trackPX = -1;
            trackSeen = now;
            cam.focusBox(nb[0], nb[1], nb[2], nb[3]);
            if (first) notice("Foco seguindo: " + com.bruno.lince.ml.Vision.label(trackCls).toLowerCase(java.util.Locale.ROOT) + " · toque duplo solta");
        } else if (trackBox == null && now - trackAsked > 1500) {
            trackPX = -1; // nada reconhecível no ponto: fica o foco no ponto, sem seguir
            updateMl();
        } else if (trackBox != null && now - trackSeen > 2500) {
            notice("Perdi o objeto de vista · o foco fica onde estava");
            trackBox = null;
            trackCls = -1;
            updateMl();
        }
    }

    // ── prompter ──

    private void applyPrompter() {
        prompter.setText(s.prompterText);
        prompter.setStyle(s.prompterWpm, s.prompterSize, s.prompterMirror);
        prompter.opacity = s.prompterOpacity;
        root.prompterHFrac = s.prompterHFrac;
        root.prompterSide = s.prompterSide;
        prompter.setVisibility(s.prompter ? View.VISIBLE : View.GONE);
        if (!s.prompter) prompter.pause();
        root.requestLayout();
    }

    private void prompterRec(boolean on) {
        prompter.recording = on;
        if (!on) prompter.recMs = 0;
        if (s.prompter && s.prompterAuto) { if (on) prompter.start(); else prompter.pause(); }
        prompter.invalidate();
    }

    private void editPrompter() {
        android.widget.EditText et = new android.widget.EditText(this);
        et.setText(s.prompterText);
        et.setMinLines(6);
        et.setMaxLines(14);
        et.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        int pad = (int) dp(18);
        android.widget.FrameLayout fl = new android.widget.FrameLayout(this);
        fl.setPadding(pad, pad / 2, pad, 0);
        fl.addView(et);
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Roteiro do prompter")
                .setView(fl)
                .setPositiveButton("SALVAR", (dd, w) -> {
                    s.prompterText = et.getText().toString();
                    s.prompter = true;
                    s.save();
                    applyPrompter();
                    prompter.restart();
                    if (panelOpen) panel.refresh();
                })
                .setNeutralButton("COLAR", (dd, w) -> {
                    android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
                    android.content.ClipData cd = cm != null ? cm.getPrimaryClip() : null;
                    CharSequence t = cd != null && cd.getItemCount() > 0 ? cd.getItemAt(0).coerceToText(this) : null;
                    if (t == null || t.length() == 0) { notice("Nada copiado para colar"); return; }
                    s.prompterText = t.toString();
                    s.prompter = true;
                    s.save();
                    applyPrompter();
                    prompter.restart();
                    notice("Roteiro colado · " + t.toString().trim().split("\\s+").length + " palavras");
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    // ── IA neural ao vivo ──

    private int objFocus = -1;

    /** Liga/desliga a leitura de quadros para a IA conforme o que está em uso. */
    private void updateMl() {
        boolean want = s.aiPortrait > 0 || s.aiObjects || s.aiFrame || aiOpen || tracking();
        gl.p.ml = want;
        gl.p.portrait = Settings.PORTRAIT_K[Math.max(0, Math.min(2, s.aiPortrait))];
        if (s.aiPortrait == 0) gl.clearMask();
        if (!s.aiObjects && !s.aiFrame && !tracking()) { objsNow = null; objFocus = -1; }
        if (!want) mlReport = "";
    }

    /** Thread GL: quadro inteiro 320×180 → thread da IA (a GL não espera; o próximo só vem quando esta terminar). */
    @Override public void onMlFrame(int[] px, int w, int h) {
        Handler mh = mlH;
        if (mh == null || !mh.post(() -> {
            try { runMl(px, w, h); } catch (Throwable e) { android.util.Log.w("LinceIA", "ao vivo", e); }
            finally { gl.mlBusy.set(false); }
        })) gl.mlBusy.set(false);
    }

    private void runMl(int[] px, int w, int h) {
        if (vision == null) vision = new com.bruno.lince.ml.Vision(this);
        long t0 = SystemClock.uptimeMillis();
        if (s.aiPortrait > 0) {
            byte[] m = vision.segment(px, w, h, GlRenderer.MS);
            if (m != null) {
                // suaviza no tempo: a borda não cintila de um quadro para o outro
                if (maskAcc == null || maskAcc.length != m.length) {
                    maskAcc = new float[m.length];
                    for (int i = 0; i < m.length; i++) maskAcc[i] = m[i] & 255;
                } else for (int i = 0; i < m.length; i++) maskAcc[i] = maskAcc[i] * 0.4f + (m[i] & 255) * 0.6f;
                byte[] o = new byte[m.length];
                for (int i = 0; i < m.length; i++) o[i] = (byte) (int) maskAcc[i];
                gl.setMask(o);
            }
        } else maskAcc = null;
        long t1 = SystemClock.uptimeMillis();
        if (s.aiObjects || s.aiFrame || tracking()) {
            objsNow = vision.detect(px, w, h, tracking() ? 0.35f : 0.45f);
            ui.post(this::onObjects);
        }
        long t2 = SystemClock.uptimeMillis();
        if (aiOpen && t2 - lastAesAt > 1000) {
            lastAesAt = t2;
            aesNow = vision.aesthetic(px, w, h);
        }
        long t3 = SystemClock.uptimeMillis();
        mlRuns++;
        if (s.aiPortrait > 0) mlSegMs = mlSegMs * 0.8f + (t1 - t0) * 0.2f;
        if (s.aiObjects || s.aiFrame) mlDetMs = mlDetMs * 0.8f + (t2 - t1) * 0.2f;
        StringBuilder r = new StringBuilder();
        if (aesNow >= 0) r.append(String.format(java.util.Locale.ROOT, "Nota estética (NIMA): %.1f/10 — %s\n", aesNow,
                aesNow >= 5.6f ? "bonita" : aesNow >= 4.8f ? "boa" : aesNow >= 4.2f ? "comum" : "fraca"));
        com.bruno.lince.ml.Vision.Objects ob = objsNow;
        if (ob != null && (s.aiObjects || s.aiFrame)) {
            java.util.LinkedHashMap<String, Integer> cnt = new java.util.LinkedHashMap<>();
            for (int i = 0; i < ob.n; i++) cnt.merge(com.bruno.lince.ml.Vision.label(ob.cls[i]), 1, Integer::sum);
            StringBuilder v = new StringBuilder();
            for (java.util.Map.Entry<String, Integer> e : cnt.entrySet())
                v.append(v.length() > 0 ? ", " : "").append(e.getValue() > 1 ? e.getValue() + "× " : "").append(e.getKey());
            r.append("Vendo: ").append(v.length() == 0 ? "nada reconhecível" : v).append('\n');
        }
        if (s.aiPortrait > 0) r.append("retrato ").append(Math.round(mlSegMs)).append(" ms  ");
        if (s.aiObjects || s.aiFrame) r.append("detector ").append(Math.round(mlDetMs)).append(" ms");
        mlReport = r.toString().trim();
        if (t3 - mlLogAt > 5000) {
            mlLogAt = t3;
            android.util.Log.i("LinceIA", "AO VIVO runs=" + mlRuns + " seg=" + Math.round(mlSegMs) + "ms det=" + Math.round(mlDetMs)
                    + "ms aes=" + aesNow + " | " + mlReport.replace('\n', ' ') + " | " + vision.status);
        }
    }

    /** UI: objetos novos → caixas na tela e, sem rosto, enquadramento pela maior pessoa/animal. */
    private void onObjects() {
        com.bruno.lince.ml.Vision.Objects ob = objsNow;
        updateTrack(ob);
        long now = SystemClock.uptimeMillis();
        objFocus = -1;
        if (s.aiFrame && ob != null && now - lastFaceSeen > 600) {
            int best = -1;
            float area = 0;
            for (int i = 0; i < ob.n; i++) {
                int c = ob.cls[i];
                if (c != 0 && (c < 15 || c > 24)) continue; // pessoa ou animal
                float a = (ob.box[i * 4 + 2] - ob.box[i * 4]) * (ob.box[i * 4 + 3] - ob.box[i * 4 + 1]);
                if (a > area) { area = a; best = i; }
            }
            if (best >= 0) {
                lastSubjectSeen = now;
                objFocus = best;
                float x0 = ob.box[best * 4], y0 = ob.box[best * 4 + 1], x1 = ob.box[best * 4 + 2], y1 = ob.box[best * 4 + 3];
                // corpo ocupa ~80% da altura; pessoa: alvo um pouco acima do meio (cabeça no terço de cima)
                float fh = y1 - y0, fy = ob.cls[best] == 0 ? y0 + fh * 0.42f : (y0 + y1) / 2;
                frameTo((x0 + x1) / 2, fy, fh, 0.8f, 0.04f);
            }
        }
        remapFaces();
    }

    /** Enquadramento IA: recorte digital segue o maior rosto (rosto ~38% da altura, no terço de cima), sem sair do quadro. */
    private void frameFace() {
        int best = -1;
        float area = 0;
        for (int i = 0; i < faceCount; i++) {
            float a = (facesRaw[i * 5 + 2] - facesRaw[i * 5]) * (facesRaw[i * 5 + 3] - facesRaw[i * 5 + 1]);
            if (a > area) { area = a; best = i; }
        }
        if (best < 0) return;
        float fx = (facesRaw[best * 5] + facesRaw[best * 5 + 2]) / 2, fy = (facesRaw[best * 5 + 1] + facesRaw[best * 5 + 3]) / 2;
        float fh = facesRaw[best * 5 + 3] - facesRaw[best * 5 + 1];
        frameTo(fx, fy, fh, 0.38f, 0.12f);
    }

    /** Recorte digital para um alvo (centro fx,fy e altura fh no quadro inteiro, y para baixo): ocupa `fill` da altura. */
    private void frameTo(float fx, float fy, float fh, float fill, float up) {
        float S = Math.max(1f, Math.min(2f, fill / Math.max(0.05f, fh)));
        float cs = 1f / S, lim = (1 - cs) / 2;
        // alvo levemente acima do centro do quadro final (espaço da textura: y para cima)
        float ux = fx - 0.5f, uy = (1 - fy) - 0.5f - cs * up;
        gl.p.cropS = S;
        gl.p.cropX = Math.max(-lim, Math.min(lim, ux));
        gl.p.cropY = Math.max(-lim, Math.min(lim, uy));
    }

    /** Leva os rostos (quadro inteiro) para o que aparece na tela, com o recorte e a desanamorfização atuais. */
    private void remapFaces() {
        float cs = 1f / Math.max(1f, gl.p.curS), cx = gl.p.curX, cy = gl.p.curY, dq = Settings.DESQ_K[Math.max(0, Math.min(3, s.desq))];
        float csx = cs / dq;
        float[] out = new float[faceCount * 5];
        for (int i = 0; i < faceCount && i * 5 + 4 < facesRaw.length; i++) {
            float x0 = (facesRaw[i * 5] - 0.5f - cx) / csx + 0.5f, x1 = (facesRaw[i * 5 + 2] - 0.5f - cx) / csx + 0.5f;
            float u0 = ((1 - facesRaw[i * 5 + 1]) - 0.5f - cy) / cs + 0.5f, u1 = ((1 - facesRaw[i * 5 + 3]) - 0.5f - cy) / cs + 0.5f;
            out[i * 5] = x0; out[i * 5 + 2] = x1; out[i * 5 + 1] = 1 - u0; out[i * 5 + 3] = 1 - u1; out[i * 5 + 4] = facesRaw[i * 5 + 4];
        }
        overlay.faces = out;
        overlay.faceCount = s.aiFace || s.aiFrame ? faceCount : 0;
        com.bruno.lince.ml.Vision.Objects ob = objsNow;
        int on = ob == null || !(s.aiObjects || s.aiFrame) ? 0 : ob.n;
        float[] oo = new float[on * 4];
        String[] ol = new String[on];
        for (int i = 0; i < on; i++) {
            oo[i * 4] = (ob.box[i * 4] - 0.5f - cx) / csx + 0.5f;
            oo[i * 4 + 2] = (ob.box[i * 4 + 2] - 0.5f - cx) / csx + 0.5f;
            oo[i * 4 + 1] = 1 - (((1 - ob.box[i * 4 + 1]) - 0.5f - cy) / cs + 0.5f);
            oo[i * 4 + 3] = 1 - (((1 - ob.box[i * 4 + 3]) - 0.5f - cy) / cs + 0.5f);
            ol[i] = com.bruno.lince.ml.Vision.label(ob.cls[i]).toUpperCase(java.util.Locale.ROOT) + " " + Math.round(ob.score[i] * 100) + "%";
        }
        if (trackBox != null) {
            float[] tb = trackBox;
            overlay.track = new float[]{(tb[0] - 0.5f - cx) / csx + 0.5f, 1 - (((1 - tb[1]) - 0.5f - cy) / cs + 0.5f),
                    (tb[2] - 0.5f - cx) / csx + 0.5f, 1 - (((1 - tb[3]) - 0.5f - cy) / cs + 0.5f)};
            overlay.trackLabel = com.bruno.lince.ml.Vision.label(trackCls).toUpperCase(java.util.Locale.ROOT);
        } else overlay.track = null;
        overlay.objs = oo;
        overlay.objLabels = ol;
        overlay.objCount = s.aiObjects || (s.aiFrame && objFocus >= 0) ? on : 0;
        overlay.objFocus = s.aiFrame ? objFocus : -1;
        overlay.framing = s.aiFrame;
        overlay.invalidate();
    }

    private void onTipTap(boolean act) {
        com.bruno.lince.ai.SceneAssistant.Tip t = tipNow;
        if (t == null) return;
        if (!act || t.code == com.bruno.lince.ai.SceneAssistant.A_NONE) {
            assistant.dismiss(t.key);
            overlay.tip = null;
            tipNow = null;
            overlay.invalidate();
            return;
        }
        switch (t.code) {
            case com.bruno.lince.ai.SceneAssistant.A_HDR:
                s.hdrVideo = true; cam.update(); updateFormatText(); notice("HDR de vídeo ligado"); break;
            case com.bruno.lince.ai.SceneAssistant.A_EV_DOWN:
                s.ev = Math.max(info.evRange.getLower(), s.ev - Math.round(1f / info.evStep)); cam.update(); refreshStrip(); notice("EV " + Theme.ev(s.ev, info.evStep)); break;
            case com.bruno.lince.ai.SceneAssistant.A_EV_UP:
                s.ev = Math.min(info.evRange.getUpper(), s.ev + Math.round((t.key.equals("darkface") ? 0.7f : 1f) / info.evStep)); cam.update(); refreshStrip(); notice("EV " + Theme.ev(s.ev, info.evStep)); break;
            case com.bruno.lince.ai.SceneAssistant.A_FACE:
                s.aiFace = true; cam.update(); notice("Foco e exposição seguem o rosto"); break;
            case com.bruno.lince.ai.SceneAssistant.A_LOOK:
                s.lut = t.lookId; loadLut(); notice("Look " + assistant.suggestedName + " aplicado"); break;
            case com.bruno.lince.ai.SceneAssistant.A_ND:
                notice("Ponha um filtro ND ou suba o obturador (ex.: 1/" + (s.fps * 4) + ")"); break;
            default: break;
        }
        assistant.dismiss(t.key);
        overlay.tip = null;
        tipNow = null;
        s.save();
        overlay.invalidate();
    }

    // ── captura ──

    private void onShutterPress() {
        if (info == null) return;
        if (s.photo) {
            if (s.timelapse) { toggleTimelapse(); return; }
            if (stacking) { stacking = false; stackUris.clear(); notice("Empilhamento cancelado"); return; }
            takePhoto();
            return;
        }
        else if (!busy) {
            if (recording) stopRecording(false);
            else startRecording();
        }
    }

    private void takePhoto() {
        if (!sessionOpen) { notice("A câmera ainda está abrindo"); return; }
        cam.setJpegOrientation(bufferRotationHint());
        cam.takePhoto();
        if (s.dualCam && frontCam != null && frontInfo != null) {
            int g = Math.max(0, deviceDeg);
            frontCam.setJpegOrientation(frontInfo.front ? (frontInfo.sensorOri - g + 360) % 360 : (frontInfo.sensorOri + g) % 360);
            frontCam.takePhoto();
        }
        overlay.flash();
        if (s.sounds) snd.play(MediaActionSound.SHUTTER_CLICK);
    }

    private void startRecording() {
        if (!sessionOpen) { notice("A câmera ainda está abrindo"); return; }
        if (s.rawVideo && info.raw10 != null) { startRaw(); return; }
        if (pm.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE && s.recW() >= 3840 && s.fps >= 60) {
            notice("Celular quente · 4K60 adiado — use 1080p ou espere esfriar");
            return;
        }
        boolean slow = s.slowMo && info.slowSize != null;
        boolean hlg = !slow && s.profile == Settings.P_HLG && info.hlg;
        int w = slow ? 1920 : s.recW(), h = slow ? 1080 : s.recH();
        int ch = mic.running() && !slow ? mic.channels : 0;
        // câmera lenta: a câmera escreve direto no encoder (como a câmera nativa); pela GPU não passava de ~50 qps
        int slowFps = s.slowFps == 240 && info.slow240 ? 240 : 120;
        gl.p.timeScale = 1f;
        // GL: hint casa com a janela (90° em retrato — mesmo valor aprovado na trava antiga);
        // HLG/câmera lenta: fórmulas originais do buffer direto.
        int hint = slow ? recExtra() : (hlg ? ((info.sensorOri - displayDeg + 360) % 360 + recExtra()) % 360
                : (90 - displayDeg + 360) % 360);
        if (s.sounds) snd.play(MediaActionSound.START_VIDEO_RECORDING);
        // PRÉ-REC armado: o encoder já estava rodando — despeja o anel e segue ao vivo
        if (!slow && !hlg && !s.apv && preRec != null) {
            Recorder pr = preRec;
            preRec = null;
            try {
                pr.beginTake(0); // pixels girados no GL: sem hint
                rec = pr;
                busy = true;
                shutter.setBusy(true);
                mic.setSink(pr::onPcm);
                onRecStarted();
                return;
            } catch (Exception e) {
                pr.discard();
                Log.w("LinceCam", "beginTake falhou: " + e.getMessage());
            }
        }
        boolean useApv = s.apv && info.apvEncoder && !slow && !hlg;
        Recorder r = new Recorder(this);
        r.tcSidecar = s.tcSidecar;
        attachRtmp(r);
        r.apv = useApv;
        if (slow) { r.operatingRate = slowFps; r.timeScale = slowFps / 30f; }
        boolean glFeed = !hlg && !slow;
        boolean swap = glFeed && encSwap();
        int ew = swap ? h : w, eh = swap ? w : h;
        if (glFeed) gl.p.encRot = encRotExtra();
        try {
            int bitrate = useApv ? (int) Math.min(900_000_000L, (long) w * h * s.fps * 3.54)
                    : (slow ? 100_000_000 : s.bitrate());
            Surface in = r.prepare(glFeed ? ew : w, glFeed ? eh : h, slow ? slowFps : s.fps, s.hevc || useApv, bitrate, hlg, ch, glFeed ? 0 : hint);
            r.direct = hlg || slow;
            r.start();
            rec = r;
            busy = true;
            shutter.setBusy(true);
            if (ch > 0) mic.setSink(r::onPcm);
            if (hlg || slow) {
                Size t = texSize();
                cam.reconfigure(t.getWidth(), t.getHeight(), false, in, this::onRecStarted);
            } else {
                gl.setEncoder(in, ew, eh);
                onRecStarted();
            }
        } catch (Exception e) {
            r.abort();
            if (useApv) {
                try {
                    Recorder r2 = new Recorder(this);
                    r2.tcSidecar = s.tcSidecar;
                    attachRtmp(r2);
                    Surface in2 = r2.prepare(ew, eh, s.fps, true, s.bitrate(), false, ch, 0);
                    r2.start();
                    rec = r2;
                    busy = true;
                    shutter.setBusy(true);
                    if (ch > 0) mic.setSink(r2::onPcm);
                    gl.setEncoder(in2, ew, eh);
                    onRecStarted();
                    notice("APV indisponível neste aparelho · gravando HEVC");
                    return;
                } catch (Exception e2) {
                    r2abort(e2);
                }
            }
            rec = null;
            busy = false;
            shutter.setBusy(false);
            notice("Não foi possível gravar: " + e.getMessage());
        }
    }

    private void r2abort(Exception e) { Log.w("LinceCam", "fallback HEVC falhou: " + e.getMessage()); }

    private void onRecStarted() {
        if (rec == null) return;
        busy = false;
        recording = true;
        recStart = SystemClock.elapsedRealtime();
        shutter.setBusy(false);
        shutter.setRecording(true);
        overlay.recording = true;
        prompterRec(true);
        overlay.invalidate();
        top.recording = true;
        panel.refresh();
    }

    /** Vídeo RAW: cada quadro RAW10 vai direto para o disco; a revelação acontece depois, no Estúdio. */
    private void startRaw() {
        try {
            int ch = mic.running() ? mic.channels : 0;
            int ori = (info.sensorOri - displayDeg + 360) % 360;
            rawRec = new com.bruno.lince.rec.RawRecorder(this, info, Math.min(30, s.fps), ch, ori == 270 || ori == 180 ? 180 : 0);
        } catch (Exception e) {
            notice("Não foi possível gravar RAW: " + e.getMessage());
            return;
        }
        if (s.sounds) snd.play(MediaActionSound.START_VIDEO_RECORDING);
        cam.setRawSink(rawRec);
        if (mic.running()) mic.setSink(rawRec);
        rec = null;
        onRecStartedRaw();
    }

    private void onRecStartedRaw() {
        recording = true;
        recStart = SystemClock.elapsedRealtime();
        shutter.setRecording(true);
        overlay.recording = true;
        prompterRec(true);
        overlay.invalidate();
        top.recording = true;
        panel.refresh();
    }

    private void stopRaw() {
        final com.bruno.lince.rec.RawRecorder r = rawRec;
        rawRec = null;
        recording = false;
        cam.setRawSink(null);
        mic.setSink(null);
        shutter.setRecording(false);
        overlay.recording = false;
        prompterRec(false);
        overlay.invalidate();
        top.recording = false;
        busy = true;
        shutter.setBusy(true);
        if (s.sounds && resumed) snd.play(MediaActionSound.STOP_VIDEO_RECORDING);
        bg.execute(() -> {
            r.stop();
            ui.post(() -> {
                busy = false;
                shutter.setBusy(false);
                notice(String.format(Locale.ROOT, "RAW salvo · %d quadros · %.1f GB%s · revele no Estúdio", r.frames(), r.bytes() / 1e9,
                        r.dropped() > 0 ? " · " + r.dropped() + " perdidos" : ""));
                panel.refresh();
            });
        });
    }

    private void stopRecording(boolean pausing) {
        if (recording && rawRec != null) { stopRaw(); return; }
        if (!recording || rec == null) return;
        closeRtmp();
        recording = false;
        busy = true;
        shutter.setBusy(true);
        final Recorder r = rec;
        rec = null;
        mic.setSink(null);
        shutter.setRecording(false);
        overlay.recording = false;
        prompterRec(false);
        overlay.invalidate();
        top.recording = false;
        Runnable finish = () -> r.stop((uri, ok, err) -> {
            gl.p.timeScale = 1f;
            busy = false;
            shutter.setBusy(false);
            if (ok) {
                setLast(uri, "video/mp4");
                notice("Vídeo salvo em Filmes/LinceCam");
            } else {
                notice("A gravação falhou" + (err != null ? ": " + err : ""));
            }
            if (s.sounds && resumed) snd.play(MediaActionSound.STOP_VIDEO_RECORDING);
            syncMic();
            ensurePreRoll();
            panel.refresh();
        });
        if (r.direct) {
            if (pausing) {
                cam.close();
                finish.run();
            } else {
                Size t = texSize();
                cam.reconfigure(t.getWidth(), t.getHeight(), s.photo, null, finish);
            }
        } else {
            gl.setEncoder(null, 0, 0);
            finish.run();
        }
        panel.refresh();
    }

    private void setLast(Uri uri, String mime) {
        lastUri = uri;
        lastMime = mime;
        bg.execute(() -> {
            try {
                Bitmap b = getContentResolver().loadThumbnail(uri, new Size(240, 240), null);
                ui.post(() -> shutter.setThumb(b));
            } catch (Exception ignored) { }
        });
    }

    private void refreshThumb() {
        bg.execute(() -> {
            Object[] l = MediaSaver.latest(this);
            if (l != null) ui.post(() -> setLast((Uri) l[0], (String) l[1]));
        });
    }

    private void openGallery() {
        if (lastUri == null) { notice("Nenhuma foto ou vídeo ainda"); return; }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(lastUri, lastMime != null ? lastMime : "*/*");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Exception e) {
            notice("Nenhum app de galeria abriu este arquivo");
        }
    }

    // ── chips e régua ──

    private void onChip(int i) {
        if (info == null) return;
        if (i == ControlStrip.LUT) { toggleLooks(); return; }
        if (looksOpen) closeLooks();
        if (chip == i) { closeDial(); return; }
        if (i == ControlStrip.EV && s.mIso && s.mShutter) { notice("Com ISO e obturador manuais o EV não atua"); return; }
        if (i == ControlStrip.FOCUS && info.minFocus <= 0) { notice("Esta câmera tem foco fixo"); return; }
        if ((i == ControlStrip.ISO || i == ControlStrip.SHUT) && !info.manual) { notice("Esta câmera não aceita exposição manual"); return; }
        if (panelOpen) closePanel();
        chip = i;
        strip.selected = i;
        strip.invalidate();
        configureDial(i);
        if (dial.getVisibility() != View.VISIBLE) {
            dial.setAlpha(0f);
            dial.setTranslationY(dp(10));
            dial.setVisibility(View.VISIBLE);
        }
        dial.animate().alpha(1f).translationY(0).setDuration(160).start();
    }

    private void closeDial() {
        chip = -1;
        strip.selected = -1;
        strip.invalidate();
        if (dial.getVisibility() == View.VISIBLE) {
            dial.animate().alpha(0f).setDuration(120).withEndAction(() -> { if (chip < 0) dial.setVisibility(View.GONE); }).start();
        }
    }

    private void configureDial(int i) {
        switch (i) {
            case ControlStrip.ISO: {
                final int[] v = isoStops();
                int cur = s.mIso ? s.iso : (live.iso > 0 ? live.iso : 100);
                dial.configure("ISO", labels(v), nearest(v, cur), 3, 15, true, !s.mIso, new DialView.Listener() {
                    @Override public void onIndex(int k) {
                        s.mIso = true;
                        s.iso = v[k];
                        dial.setAuto(false);
                        cam.update();
                        refreshStrip();
                    }

                    @Override public void onAuto() { toggleAuto(ControlStrip.ISO); }
                });
                break;
            }
            case ControlStrip.SHUT: {
                if (s.angle && !s.photo) {
                    final float[] a = angleStops();
                    String[] lb = new String[a.length];
                    for (int k = 0; k < a.length; k++) lb[k] = Theme.angle(a[k]);
                    float cur = s.mShutter ? s.angleDeg : expToAngle(live.exp);
                    dial.configure("ÂNGULO DO OBTURADOR", lb, nearestF(a, cur), 1, 30, true, !s.mShutter, new DialView.Listener() {
                        @Override public void onIndex(int k) {
                            s.mShutter = true;
                            s.angleDeg = a[k];
                            dial.setAuto(false);
                            cam.update();
                            refreshStrip();
                        }

                        @Override public void onAuto() { toggleAuto(ControlStrip.SHUT); }
                    });
                } else {
                    final long[] v = shutterStops();
                    String[] lb = new String[v.length];
                    for (int k = 0; k < v.length; k++) lb[k] = Theme.shutter(v[k]);
                    long cur = s.mShutter ? s.shutterNs : live.exp;
                    dial.configure("OBTURADOR", lb, nearestL(v, cur), 3, 15, true, !s.mShutter, new DialView.Listener() {
                        @Override public void onIndex(int k) {
                            s.mShutter = true;
                            s.shutterNs = v[k];
                            dial.setAuto(false);
                            cam.update();
                            refreshStrip();
                        }

                        @Override public void onAuto() { toggleAuto(ControlStrip.SHUT); }
                    });
                }
                break;
            }
            case ControlStrip.WB: {
                String[] lb = new String[81];
                for (int k = 0; k <= 80; k++) lb[k] = (2000 + k * 100) + "K";
                dial.configure("BALANÇO DE BRANCO", lb, (s.kelvin - 2000) / 100, 5, 12, true, !s.mWb, new DialView.Listener() {
                    @Override public void onIndex(int k) {
                        s.mWb = true;
                        s.kelvin = 2000 + k * 100;
                        dial.setAuto(false);
                        cam.update();
                        refreshStrip();
                    }

                    @Override public void onAuto() { toggleAuto(ControlStrip.WB); }
                });
                break;
            }
            case ControlStrip.FOCUS: {
                String[] lb = new String[101];
                for (int k = 0; k <= 100; k++) lb[k] = k == 0 ? "∞" : Theme.dist(k / 100f * info.minFocus);
                float cur = s.mFocus ? s.focus : (info.minFocus > 0 ? live.focus / info.minFocus : 0);
                dial.configure("FOCO", lb, Math.round(Math.max(0, Math.min(1, cur)) * 100), 10, 10, true, !s.mFocus, new DialView.Listener() {
                    @Override public void onIndex(int k) {
                        s.mFocus = true;
                        s.focus = k / 100f;
                        dial.setAuto(false);
                        cam.update();
                        refreshStrip();
                    }

                    @Override public void onAuto() { toggleAuto(ControlStrip.FOCUS); }
                });
                break;
            }
            case ControlStrip.EV: {
                final int lo = info.evRange.getLower(), hi = info.evRange.getUpper();
                String[] lb = new String[hi - lo + 1];
                for (int k = 0; k < lb.length; k++) lb[k] = Theme.ev(lo + k, info.evStep);
                int major = Math.max(1, Math.round(0.5f / info.evStep));
                dial.configure("COMPENSAÇÃO DE EXPOSIÇÃO", lb, s.ev - lo, major, 12, false, false, new DialView.Listener() {
                    @Override public void onIndex(int k) {
                        s.ev = lo + k;
                        cam.update();
                        refreshStrip();
                    }

                    @Override public void onAuto() { }
                });
                break;
            }
            default:
                break;
        }
    }

    /** Com a régua aberta no automático, ela acompanha o valor que a câmera escolheu. */
    private void followAuto() {
        if (chip == ControlStrip.ISO && !s.mIso && live.iso > 0) dial.setIndex(nearest(isoStops(), live.iso));
        else if (chip == ControlStrip.SHUT && !s.mShutter && live.exp > 0) {
            if (s.angle && !s.photo) dial.setIndex(nearestF(angleStops(), expToAngle(live.exp)));
            else dial.setIndex(nearestL(shutterStops(), live.exp));
        } else if (chip == ControlStrip.FOCUS && !s.mFocus && info.minFocus > 0) {
            dial.setIndex(Math.round(Math.max(0, Math.min(1, live.focus / info.minFocus)) * 100));
        }
    }

    private void toggleAuto(int i) {
        if (info == null) return;
        switch (i) {
            case ControlStrip.ISO:
                if (!info.manual) return;
                if (s.mIso) { s.mIso = false; notice("ISO automático"); }
                else {
                    int[] v = isoStops();
                    s.iso = v[nearest(v, live.iso > 0 ? live.iso : 100)];
                    s.mIso = true;
                    notice(s.mShutter ? "Exposição manual" : "ISO manual · o obturador segue a luz");
                }
                break;
            case ControlStrip.SHUT:
                if (!info.manual) return;
                if (s.mShutter) { s.mShutter = false; notice("Obturador automático"); }
                else {
                    if (s.angle && !s.photo) {
                        float[] a = angleStops();
                        s.angleDeg = a[nearestF(a, expToAngle(live.exp))];
                    } else {
                        long[] v = shutterStops();
                        s.shutterNs = v[nearestL(v, live.exp > 0 ? live.exp : 20_000_000L)];
                    }
                    s.mShutter = true;
                    notice(s.mIso ? "Exposição manual" : "Obturador manual · o ISO segue a luz");
                }
                break;
            case ControlStrip.WB:
                s.mWb = !s.mWb;
                notice(s.mWb ? "WB manual · " + s.kelvin + "K" : "WB automático");
                break;
            case ControlStrip.FOCUS:
                if (info.minFocus <= 0) return;
                if (s.mFocus) { s.mFocus = false; notice("Foco automático"); }
                else {
                    s.focus = Math.max(0, Math.min(1, live.focus / info.minFocus));
                    s.mFocus = true;
                    notice("Foco manual");
                }
                break;
            case ControlStrip.EV:
                s.ev = 0;
                notice("EV zerado");
                break;
            case ControlStrip.LUT:
                s.lut = "none";
                loadLut();
                if (looksOpen) { looks.selected = "none"; looks.invalidate(); }
                notice("Look desligado");
                break;
            default:
                break;
        }
        cam.update();
        refreshStrip();
        if (chip == i) configureDial(i);
        s.save();
    }

    private void refreshStrip() {
        if (info == null) return;
        strip.values[ControlStrip.ISO] = String.valueOf(s.mIso ? s.iso : (live.iso > 0 ? live.iso : info.iso.getLower()));
        strip.auto[ControlStrip.ISO] = !s.mIso;
        strip.disabled[ControlStrip.ISO] = !info.manual;
        boolean ang = s.angle && !s.photo;
        if (s.mShutter) strip.values[ControlStrip.SHUT] = ang ? Theme.angle(s.angleDeg) : Theme.shutter(s.shutterNs);
        else strip.values[ControlStrip.SHUT] = ang ? Theme.angle(expToAngle(live.exp)) : Theme.shutter(live.exp);
        strip.auto[ControlStrip.SHUT] = !s.mShutter;
        strip.disabled[ControlStrip.SHUT] = !info.manual;
        strip.values[ControlStrip.WB] = s.mWb ? s.kelvin + "K" : "AWB";
        strip.auto[ControlStrip.WB] = !s.mWb;
        if (info.minFocus <= 0) {
            strip.values[ControlStrip.FOCUS] = "FIXO";
            strip.auto[ControlStrip.FOCUS] = false;
            strip.disabled[ControlStrip.FOCUS] = true;
        } else {
            strip.values[ControlStrip.FOCUS] = Theme.dist(s.mFocus ? s.focus * info.minFocus : live.focus);
            strip.auto[ControlStrip.FOCUS] = !s.mFocus;
            strip.disabled[ControlStrip.FOCUS] = false;
        }
        strip.values[ControlStrip.EV] = Theme.ev(s.ev, info.evStep);
        strip.disabled[ControlStrip.EV] = s.mIso && s.mShutter;
        String ln = lookName(s.lut);
        strip.values[ControlStrip.LUT] = ln.isEmpty() ? (s.profile == Settings.P_LOG && !s.photo ? "LOG→709" : "NATURAL") : ln;
        strip.auto[ControlStrip.LUT] = false;
        strip.invalidate();
    }

    private int[] isoStops() {
        List<Integer> l = new ArrayList<>();
        for (int v : ISO_STOPS) if (v >= info.iso.getLower() && v <= info.iso.getUpper()) l.add(v);
        if (l.isEmpty()) l.add(info.iso.getLower());
        int[] o = new int[l.size()];
        for (int i = 0; i < o.length; i++) o[i] = l.get(i);
        return o;
    }

    private long[] shutterStops() {
        long max = s.photo ? info.exp.getUpper() : 1_000_000_000L / s.fps;
        List<Long> l = new ArrayList<>();
        for (int d : SHUTTER_DEN) {
            long ns = 1_000_000_000L / d;
            if (ns >= info.exp.getLower() && ns <= max) l.add(ns);
        }
        if (l.isEmpty()) l.add(max);
        long[] o = new long[l.size()];
        for (int i = 0; i < o.length; i++) o[i] = l.get(i);
        return o;
    }

    private float[] angleStops() {
        List<Float> l = new ArrayList<>();
        for (float a : ANGLES) if (a / 360.0 / s.fps * 1e9 >= info.exp.getLower()) l.add(a);
        float[] o = new float[l.size()];
        for (int i = 0; i < o.length; i++) o[i] = l.get(i);
        return o;
    }

    private float expToAngle(long ns) { return ns <= 0 ? 180f : (float) (ns * s.fps * 360.0 / 1e9); }

    private static String[] labels(int[] v) {
        String[] o = new String[v.length];
        for (int i = 0; i < v.length; i++) o[i] = String.valueOf(v[i]);
        return o;
    }

    private static int nearest(int[] v, int x) {
        int b = 0;
        for (int i = 1; i < v.length; i++) if (Math.abs(Math.log(v[i] / (double) x)) < Math.abs(Math.log(v[b] / (double) x))) b = i;
        return b;
    }

    private static int nearestL(long[] v, long x) {
        if (x <= 0) return v.length / 2;
        int b = 0;
        for (int i = 1; i < v.length; i++) if (Math.abs(Math.log(v[i] / (double) x)) < Math.abs(Math.log(v[b] / (double) x))) b = i;
        return b;
    }

    private static int nearestF(float[] v, float x) {
        int b = 0;
        for (int i = 1; i < v.length; i++) if (Math.abs(v[i] - x) < Math.abs(v[b] - x)) b = i;
        return b;
    }

    // ── painel de ajustes ──

    private void togglePanel() {
        if (panelOpen) closePanel();
        else openPanel();
    }

    /** Abre o painel: lateral desliza da direita; em retrato (folha inferior) sobe de baixo. */
    private void slideIn(SettingsPanel p) {
        p.setVisibility(View.VISIBLE);
        p.setTranslationX(0);
        p.setTranslationY(0);
        if (p.sheet) {
            float h = p.getHeight() > 0 ? p.getHeight() : dp(600);
            p.setTranslationY(h);
            p.animate().translationY(0).setDuration(220).setInterpolator(new DecelerateInterpolator(1.5f)).start();
        } else {
            float w = p.getWidth() > 0 ? p.getWidth() : dp(420);
            p.setTranslationX(w);
            p.animate().translationX(0).setDuration(220).setInterpolator(new DecelerateInterpolator(1.5f)).start();
        }
    }

    private void slideOut(SettingsPanel p, Runnable hide) {
        p.animate().cancel();
        if (p.sheet) {
            float h = Math.max(p.getHeight(), dp(600));
            p.animate().translationY(h).setDuration(180).withEndAction(hide).start();
        } else {
            float w = Math.max(p.getWidth(), dp(420));
            p.animate().translationX(w).setDuration(180).withEndAction(hide).start();
        }
    }

    private void openPanel() {
        if (info == null) return;
        closeAi();
        closeDial();
        closeLooks();
        closeRecipes();
        buildPanel();
        panelOpen = true;
        shutter.settingsOn = true;
        shutter.invalidate();
        slideIn(panel);
    }

    private void closePanel() {
        panelOpen = false;
        shutter.settingsOn = false;
        shutter.invalidate();
        slideOut(panel, () -> {
            if (!panelOpen) panel.setVisibility(View.INVISIBLE);
        });
    }

    private String locked() { return recording || busy ? "Pare a gravação para mudar isto" : null; }

    // ── painel da IA ──

    private void toggleAi() {
        if (aiOpen) closeAi();
        else openAi();
    }

    private void openAi() {
        if (info == null) return;
        if (panelOpen) closePanel();
        closeDial();
        closeLooks();
        closeRecipes();
        buildAiPanel();
        aiOpen = true;
        updateMl();
        shutter.recipesOn = true;
        shutter.invalidate();
        slideIn(aiPanel);
    }

    private void closeAi() {
        if (!aiOpen) return;
        aiOpen = false;
        updateMl();
        shutter.recipesOn = false;
        shutter.invalidate();
        slideOut(aiPanel, () -> {
            if (!aiOpen) aiPanel.setVisibility(View.INVISIBLE);
        });
    }

    private void buildAiPanel() {
        SettingsPanel p = aiPanel;
        p.clear();
        p.section("RECONHECIMENTO");
        p.seg("Rosto: foco e exposição", new String[]{"DESLIGADO", "SEGUE O ROSTO"}, () -> s.aiFace ? 1 : 0,
                i -> { s.aiFace = i == 1; cam.update(); remapFaces(); s.save(); },
                i -> i == 1 && info.faceMode == 0 ? "Esta câmera não detecta rostos" : null,
                () -> info.faceMode == 0 ? "sem detecção nesta câmera" : (faceCount > 0 ? faceCount + " rosto(s) agora" : "detecção pelo ISP, sem custo de bateria"));
        p.seg("Enquadramento automático", new String[]{"DESLIGADO", "SEGUE O ASSUNTO"}, () -> s.aiFrame ? 1 : 0,
                i -> {
                    s.aiFrame = i == 1;
                    if (!s.aiFrame) { gl.p.cropS = 1f; gl.p.cropX = 0; gl.p.cropY = 0; objFocus = -1; }
                    updateMl();
                    updateFormatText();
                    remapFaces();
                }, null,
                () -> s.aiFrame ? "recorte digital até 2× · vai gravado no vídeo" : "rosto pelo ISP; sem rosto, pessoa/animal pelo detector neural");
        p.section("IA NEURAL NO APARELHO");
        p.seg("Modo retrato (fundo desfocado)", new String[]{"DESLIGADO", "SUAVE", "FORTE"}, () -> s.aiPortrait,
                i -> { s.aiPortrait = i; updateMl(); s.save(); }, null,
                () -> s.aiPortrait > 0 ? "segmentação DeepLab v3 na GPU · vai gravado no vídeo (não no HLG/RAW)" : "separa a pessoa do fundo e desfoca o resto");
        p.seg("Objetos na tela", new String[]{"DESLIGADO", "MOSTRAR"}, () -> s.aiObjects ? 1 : 0,
                i -> { s.aiObjects = i == 1; updateMl(); remapFaces(); s.save(); }, null,
                () -> "EfficientDet-Lite0 · 80 tipos de objeto (COCO)");
        p.dynamicInfo(() -> mlReport.isEmpty() ? "IA AO VIVO\nlendo a cena…" : "IA AO VIVO\n" + mlReport);
        p.section("ASSISTENTE DE CENA");
        p.seg("Dicas na tela", new String[]{"DESLIGADAS", "LIGADAS"}, () -> s.aiAssist ? 1 : 0,
                i -> { s.aiAssist = i == 1; if (!s.aiAssist) { overlay.tip = null; overlay.invalidate(); } s.save(); }, null,
                () -> "contraluz, estouro, rosto escuro, pouca luz, horizonte, look");
        p.dynamicInfo(() -> "LEITURA DA CENA AGORA\n" + assistant.report);
        p.button("APLICAR O LOOK QUE COMBINA", () -> {
            if (assistant.suggestedLook == null) return;
            s.lut = assistant.suggestedLook;
            loadLut();
            s.save();
            notice("Look " + assistant.suggestedName + " aplicado");
        });
        p.section("RECEITAS PRONTAS");
        p.info("Configurações completas para cada tipo de filmagem (formato, perfil, obturador, look, ferramentas).");
        p.button("ABRIR RECEITAS", () -> { closeAi(); openRecipes(); });
        p.section("NO ESTÚDIO");
        p.info("Montagem automática: a IA lê os clipes (movimento, nitidez, rostos e som), escolhe os melhores trechos e monta o vídeo com transições.");
        p.refresh();
    }

    private void buildPanel() {
        if (info == null) return;
        SettingsPanel p = panel;
        p.clear();

        p.section("VÍDEO");
        p.seg("Resolução", new String[]{"4K UHD", "1080p"}, () -> s.res == 2160 ? 0 : 1,
                i -> { s.res = i == 0 ? 2160 : 1080; applyFormat(); },
                i -> locked() != null ? locked() : (i == 0 && !info.supports(3840, 2160, s.fps) ? "Esta câmera não grava 4K a " + s.fps + " fps" : null),
                () -> s.photo ? "vale para o modo vídeo" : null);
        final int[] fpsOpts = {24, 30, 60};
        p.seg("Quadros por segundo", new String[]{"24", "30", "60"}, () -> s.fps == 24 ? 0 : (s.fps == 30 ? 1 : 2),
                i -> { s.fps = fpsOpts[i]; applyFormat(); },
                i -> locked() != null ? locked() : (!info.supports(s.recW(), s.recH(), fpsOpts[i]) ? fpsOpts[i] + " fps indisponível em " + resName() + " nesta câmera" : null),
                null);
        p.seg("Perfil de cor", new String[]{"REC.709", "LINCE LOG", "HLG 10-BIT"}, () -> s.profile,
                i -> { s.profile = i; applyFormat(); loadLut(); buildPanel(); },
                i -> locked() != null ? locked() : (i == Settings.P_HLG && !info.hlg ? "HLG indisponível nesta câmera"
                        : (i == Settings.P_LOG && !info.curve ? "Esta câmera não aceita curva de tom" : null)),
                () -> s.profile == Settings.P_LOG ? "plano, para colorir" : (s.profile == Settings.P_HLG ? "HDR · a imagem pisca ao iniciar o REC" : "pronto para postar"));
        String[] codecOpts = info.apvEncoder ? new String[]{"HEVC (H.265)", "H.264", "APV 422 · MASTER"} : new String[]{"HEVC (H.265)", "H.264"};
        p.seg("Codec", codecOpts, () -> s.apv && info.apvEncoder ? 2 : (s.hevc || s.profile == Settings.P_HLG ? 0 : 1),
                i -> { s.apv = i == 2; s.hevc = i != 1; if (s.apv) teardownPreRoll(); updateFormatText(); s.save(); },
                i -> locked() != null ? locked() : (i == 1 && s.profile == Settings.P_HLG ? "HLG exige HEVC: o H.264 não grava 10-bit"
                        : (i == 2 && s.profile == Settings.P_HLG ? "APV não combina com HLG (a câmera grava direto)" : null)),
                () -> s.apv ? "10 bits 4:2:2 · ~880 Mb/s em 4K30" : (s.hevc ? "arquivos menores" : "mais compatível"));
        p.seg("Pré-gravação", new String[]{"OFF", "3s", "5s", "10s"},
                () -> !s.preRoll ? 0 : (s.preRollSecs <= 3 ? 1 : (s.preRollSecs <= 5 ? 2 : 3)),
                i -> {
                    s.preRoll = i > 0;
                    s.preRollSecs = i == 1 ? 3 : (i == 2 ? 5 : (i == 3 ? 10 : s.preRollSecs));
                    s.save();
                    if (s.preRoll) ensurePreRoll(); else teardownPreRoll();
                },
                i -> locked() != null ? locked() : (i > 0 && s.profile == Settings.P_HLG ? "Pré-REC não grava em HLG"
                        : (i > 0 && s.photo ? "Só no modo vídeo" : null)),
                () -> s.preRoll ? "o REC já começa gravado" : "encoder sempre ligado (gasta bateria)");
        p.seg("Qualidade", Settings.QUALITY, () -> s.quality,
                i -> { s.quality = i; updateFormatText(); s.save(); },
                i -> locked(),
                () -> (s.bitrate() / 1_000_000) + " Mb/s");
        p.seg("Estabilização", new String[]{"DESLIGADA", "ÓPTICA", "ÓPTICA + DIGITAL"}, () -> s.stab,
                i -> { s.stab = i; cam.update(); s.save(); },
                i -> locked() != null ? locked() : (i == 1 && !info.ois ? "Esta câmera não tem estabilização óptica"
                        : (i == 2 && !info.eis ? "Estabilização digital indisponível nesta câmera" : null)),
                () -> s.stab == 2 ? "corta um pouco a imagem" : (s.stab == 0 ? "para tripé ou gimbal" : null));
        p.seg("Áudio", new String[]{"ESTÉREO", "MONO"}, () -> s.stereo ? 0 : 1,
                i -> { s.stereo = i == 0; syncMic(); s.save(); },
                i -> locked(),
                () -> top.hasAudio ? top.mic + " · AAC 48 kHz" : "microfone indisponível");
        p.seg("Entrada USB (DJI/lapela)", new String[]{"INTERNO", "USB"}, () -> s.usbAudio ? 1 : 0,
                i -> { s.usbAudio = i == 1; mic.stop(); syncMic(); s.save(); },
                i -> locked(),
                () -> "prefere microfone USB-C quando plugado");
        p.seg("Ganho por canal", new String[]{"ESTÉREO", "L −6dB", "R −6dB", "MONO→L"}, () -> s.audioGain,
                i -> { s.audioGain = i; mic.gainMode = i; s.save(); },
                i -> locked(),
                () -> "nível de entrada por canal (ex.: DJI −6dB)");

        p.section("IMAGEM");
        p.seg("HDR de vídeo", new String[]{"DESLIGADO", "LIGADO"}, () -> s.hdrVideo ? 1 : 0,
                i -> { s.hdrVideo = i == 1; cam.update(); updateFormatText(); s.save(); },
                i -> i == 1 && info.front ? "Só nas câmeras traseiras" : null,
                () -> s.hdrVideo ? "segura céu e janela sem escurecer o resto" : "medido: corta o estourado de 7,7% para 2%");
        p.seg("Troca de lente", new String[]{"SECA", "SUAVE"}, () -> s.smoothLens ? 1 : 0,
                i -> { s.smoothLens = i == 1; s.save(); }, null,
                () -> s.smoothLens ? "rampa de zoom + brilho igualado na troca" : "salto direto");
        p.seg("Câmera lenta", new String[]{"120 FPS (4×)", "240 FPS (8×)"}, () -> s.slowFps == 240 ? 1 : 0,
                i -> { s.slowFps = i == 1 ? 240 : 120; if (s.slowMo) applyFormat(); else s.save(); },
                i -> locked() != null ? locked() : (info.slowSize == null ? "Câmera lenta indisponível nesta câmera" : (i == 1 && !info.slow240 ? "240 fps indisponível" : null)),
                () -> "1080p · sem som · modo LENTA no seletor");
        p.info("RAW (seletor de modo): grava o sensor inteiro em RAW10 4080×3060 a 30 fps, ~470 MB/s (28 GB/min)."
                + " No Estúdio você revela em MP4 4K (Rec.709 ou LOG) ou exporta CinemaDNG para o DaVinci Resolve.");

        p.section("FOTO");
        p.seg("Formato", new String[]{"JPEG", "JPEG + RAW (DNG)"}, () -> s.raw ? 1 : 0,
                i -> { s.raw = i == 1; if (s.photo) applyFormat(); else s.save(); },
                i -> i == 1 && !info.raw ? "Esta câmera não entrega RAW" : null,
                () -> info.megapixels() + " MP");
        final int[] stackOpts = {0, 4, 8, 16};
        p.seg("Empilhar (média de fotos)", new String[]{"OFF", "×4", "×8", "×16"},
                () -> s.stackCount <= 0 ? 0 : (s.stackCount <= 4 ? 1 : (s.stackCount <= 8 ? 2 : 3)),
                i -> { s.stackCount = stackOpts[i]; s.save(); }, null,
                () -> "reduz ruído tirando N fotos seguidas e mediando");
        p.button("EMPILHAR AGORA", () -> {
            if (!s.photo) { notice("Empilhamento é no modo foto"); return; }
            if (s.stackCount <= 0) { notice("Escolha ×4, ×8 ou ×16 acima"); return; }
            if (!sessionOpen) { notice("A câmera ainda está abrindo"); return; }
            stacking = true;
            stackTarget = s.stackCount;
            stackUris.clear();
            closePanel();
            notice("Empilhando " + stackTarget + " fotos — não mexa");
            takePhoto();
        });

        p.section("MONITOR");
        p.seg("Zebra", new String[]{"OFF", "70", "80", "90", "95", "100"}, () -> indexOf(ZEBRA, s.zebra),
                i -> { s.zebra = ZEBRA[i]; applyRenderer(); s.save(); }, null, () -> "% de luz");
        p.seg("Peaking de foco", new String[]{"OFF", "ÂMBAR", "VERMELHO", "VERDE", "BRANCO"}, () -> s.peaking,
                i -> { s.peaking = i; applyRenderer(); s.save(); }, null, null);
        p.seg("Proteção de estouro", new String[]{"OFF", "ON"}, () -> s.hlProtect ? 1 : 0,
                i -> { s.hlProtect = i == 1; applyRenderer(); s.save(); }, null,
                () -> "ombro nas altas luzes do monitor (estilo knee do Rabbit)");
        p.seg("False color", new String[]{"OFF", "ON"}, () -> s.falseColor ? 1 : 0,
                i -> { s.falseColor = i == 1; applyRenderer(); s.save(); }, null,
                () -> "verde = cinza médio · rosa = pele · vermelho = estourado");
        p.seg("Scope", new String[]{"OFF", "LUMA", "ONDA", "RGB", "VECTOR"}, () -> s.scope,
                i -> { s.scope = i; applyRenderer(); s.save(); }, null, null);
        p.seg("Grade", new String[]{"OFF", "TERÇOS", "CENTRO"}, () -> s.grid,
                i -> { s.grid = i; applyRenderer(); s.save(); }, null, null);
        p.seg("Guia de enquadramento", Settings.GUIDES, () -> s.guide,
                i -> { s.guide = i; applyRenderer(); s.save(); }, null, () -> s.guide == 3 ? "para Reels/TikTok" : (s.guide == 1 ? "scope de cinema" : null));
        p.seg("Desanamórfico", Settings.DESQ, () -> s.desq,
                i -> { s.desq = i; applyRenderer(); s.save(); }, null, () -> s.desq > 0 ? "só no monitor · o arquivo sai comprimido" : "para lentes anamórficas");

        p.section("FOCO A → B");
        p.dynamicInfo(() -> "A: " + (s.pullA < 0 ? "—" : Theme.dist(s.pullA * info.minFocus)) + "   ·   B: " + (s.pullB < 0 ? "—" : Theme.dist(s.pullB * info.minFocus))
                + "   ·   " + String.format(Locale.ROOT, "%.0f s", s.pullSecs));
        p.button("MARCAR A (foco atual)", () -> { s.pullA = curFocusNorm(); panel.refresh(); notice("Ponto A marcado"); });
        p.button("MARCAR B (foco atual)", () -> { s.pullB = curFocusNorm(); panel.refresh(); notice("Ponto B marcado"); });
        p.slider("Duração da puxada", () -> (s.pullSecs - 1) / 9.0, v -> s.pullSecs = (float) (1 + v * 9), () -> String.format(Locale.ROOT, "%.1f s", s.pullSecs));
        p.button("PUXAR FOCO A → B", () -> pullFocus(false));
        p.button("VOLTAR B → A", () -> pullFocus(true));
        p.seg("Nível do horizonte", new String[]{"OFF", "ON"}, () -> s.level ? 1 : 0,
                i -> { s.level = i == 1; applyRenderer(); s.save(); }, null, null);
        p.seg("Obturador em", new String[]{"VELOCIDADE", "ÂNGULO"}, () -> s.angle ? 1 : 0,
                i -> {
                    s.angle = i == 1;
                    if (s.angle && s.mShutter) s.angleDeg = angleStops().length > 0 ? angleStops()[nearestF(angleStops(), expToAngle(s.shutterNs))] : 180f;
                    if (!s.angle && s.mShutter) s.shutterNs = (long) (s.angleDeg / 360.0 * 1e9 / s.fps);
                    cam.update();
                    refreshStrip();
                    s.save();
                }, null, () -> s.angle ? "180° = desfoque natural" : "1/50 a 30 fps");
        p.slider("Tint do WB (verde ↔ magenta)", () -> (s.tint + 50) / 100.0,
                v -> { s.tint = (int) Math.round(v * 100 - 50); if (s.mWb) cam.update(); },
                () -> (s.tint > 0 ? "+" : "") + s.tint);
        p.button("WB PELO ALVO (cartão no meio da tela)", this::wbFromTarget);
        p.seg("Memória WB (guardar/aplicar)", new String[]{"MEM 1", "MEM 2"}, () -> 0,
                i -> {
                    if (i == 0) {
                        if (s.wbMem1K == 0) { s.wbMem1K = s.kelvin; s.wbMem1T = s.tint; notice("Memória WB 1 guardada: " + s.kelvin + "K"); }
                        else { s.mWb = true; s.kelvin = s.wbMem1K; s.tint = s.wbMem1T; cam.update(); refreshStrip(); notice("WB memória 1: " + s.kelvin + "K"); }
                    } else {
                        if (s.wbMem2K == 0) { s.wbMem2K = s.kelvin; s.wbMem2T = s.tint; notice("Memória WB 2 guardada: " + s.kelvin + "K"); }
                        else { s.mWb = true; s.kelvin = s.wbMem2K; s.tint = s.wbMem2T; cam.update(); refreshStrip(); notice("WB memória 2: " + s.kelvin + "K"); }
                    }
                    s.save();
                }, null,
                () -> "1: " + (s.wbMem1K == 0 ? "vazia" : s.wbMem1K + "K") + " · 2: " + (s.wbMem2K == 0 ? "vazia" : s.wbMem2K + "K") + " · toque guarda se vazia, aplica se cheia");

        p.section("LOOK");
        p.seg("Aplicação", new String[]{"SÓ NA TELA", "GRAVADO NO ARQUIVO"}, () -> s.lutBaked ? 1 : 0,
                i -> { s.lutBaked = i == 1; applyRenderer(); loadLut(); s.save(); },
                i -> locked() != null ? locked() : (i == 1 && s.profile == Settings.P_HLG && !s.photo ? "Em HLG a câmera grava direto no codificador · o look fica só na tela" : null),
                () -> s.photo ? "foto sai sempre com o look da tela · isto vale pro vídeo" : (s.lutBaked ? "o vídeo sai com o look" : "o vídeo sai limpo"));
        p.slider("Intensidade", () -> s.lutMix, v -> { s.lutMix = (float) v; applyRenderer(); },
                () -> Math.round(s.lutMix * 100) + "%");
        p.button("ESCOLHER LOOK", () -> { closePanel(); openLooks(); });
        p.button("IMPORTAR LUT .CUBE", this::pickLut);
        p.button("ESTÚDIO DE FOTOS (revelar)", () -> { closePanel(); openPhotoStudio(); });
        for (String n : LutStore.list(this)) {
            final String id = LutStore.PREFIX + n;
            p.item(n, () -> id.equals(s.lut),
                    () -> { s.lut = id; loadLut(); s.save(); panel.refresh(); },
                    () -> {
                        LutStore.delete(this, n);
                        if (id.equals(s.lut)) { s.lut = "none"; loadLut(); }
                        buildPanel();
                        notice("LUT apagada");
                    });
        }
        for (Presets.Look k : UserPresets.list(this)) {
            final String id = k.id;
            p.item("★ " + k.name, () -> id.equals(s.lut),
                    () -> { s.lut = id; loadLut(); s.save(); panel.refresh(); },
                    () -> {
                        UserPresets.delete(this, id);
                        if (id.equals(s.lut)) { s.lut = "none"; loadLut(); }
                        buildPanel();
                        notice("Preset apagado");
                    });
        }
        p.info(Presets.builtin().size() + " looks profissionais em 7 categorias + os seus (★, criados no Estúdio).\n"
                + "No LINCE LOG todo look já converte LOG→709 antes da cor.\n"
                + "Com o look gravado, a foto sai revelada e o vídeo sai com a cor final.");

        p.section("PROMPTER");
        p.seg("Prompter na tela", new String[]{"DESLIGADO", "LIGADO"}, () -> s.prompter ? 1 : 0,
                i -> { s.prompter = i == 1; s.save(); applyPrompter(); if (s.prompter) closePanel(); }, null,
                () -> "roteiro no topo, perto da lente frontal · não aparece no vídeo");
        p.button("EDITAR ROTEIRO", this::editPrompter);
        p.dynamicInfo(() -> { String t = s.prompterText.trim(); int w = t.isEmpty() ? 0 : t.split("\\s+").length;
            return w + " palavras · ~" + Math.max(1, Math.round(w * 60f / s.prompterWpm)) + " s de leitura a " + s.prompterWpm + " palavras/min"; });
        p.slider("Velocidade", () -> (s.prompterWpm - 60) / 200.0, v -> { s.prompterWpm = (int) Math.round(60 + v * 200); applyPrompter(); },
                () -> s.prompterWpm + " palavras/min");
        p.slider("Tamanho da letra", () -> (s.prompterSize - 16) / 32.0, v -> { s.prompterSize = (float) (16 + v * 32); applyPrompter(); },
                () -> Math.round(s.prompterSize) + " pt");
        p.slider("Opacidade do fundo (glass)", () -> s.prompterOpacity / 100.0,
                v -> { s.prompterOpacity = Math.round((float) v * 100); prompter.opacity = s.prompterOpacity; prompter.invalidate(); s.save(); },
                () -> s.prompterOpacity + "%");
        p.slider("Altura da faixa", () -> (s.prompterHFrac - 0.15f) / 0.45,
                v -> {
                    s.prompterHFrac = (float) (0.15 + v * 0.45);
                    root.prompterHFrac = s.prompterHFrac;
                    root.requestLayout();
                    s.save();
                },
                () -> Math.round(s.prompterHFrac * 100) + "% da tela");
        p.seg("Posição", new String[]{"TOPO", "LADO DA LENTE"}, () -> s.prompterSide,
                i -> { s.prompterSide = i; s.save(); applyPrompter(); }, null,
                () -> s.prompterSide == 1 ? "encostado no lado da câmera frontal: o olhar desvia menos" : "faixa larga no alto da imagem");
        p.seg("Rolar ao gravar", new String[]{"MANUAL", "COM O REC"}, () -> s.prompterAuto ? 1 : 0,
                i -> { s.prompterAuto = i == 1; s.save(); }, null, () -> s.prompterAuto ? "o REC dispara a contagem 3·2·1 e o texto começa a subir" : "toque no texto para começar");
        p.seg("Espelhar texto", new String[]{"NORMAL", "ESPELHADO"}, () -> s.prompterMirror ? 1 : 0,
                i -> { s.prompterMirror = i == 1; s.save(); applyPrompter(); }, null, () -> "espelhado: para vidro de teleprompter");

        p.section("TIMELAPSE");
        p.seg("Timelapse (modo foto)", new String[]{"OFF", "1s", "2s", "5s", "10s", "30s"},
                () -> s.timelapse ? s.timelapseInt + 1 : 0,
                i -> {
                    s.timelapse = i > 0;
                    if (i > 0) s.timelapseInt = i - 1; else stopTimelapse();
                    s.save();
                }, null,
                () -> "obturador liga/desliga · 1 foto por intervalo");

        p.section("ARQUIVO");
        p.seg("Timecode sidecar (.tc.txt)", new String[]{"OFF", "ON"}, () -> s.tcSidecar ? 1 : 0,
                i -> { s.tcSidecar = i == 1; s.save(); }, null,
                () -> "lista HH:MM:SS:FF quadro a quadro ao lado do MP4");
        p.seg("Streaming RTMP", new String[]{"OFF", "ON"}, () -> s.rtmpOn ? 1 : 0,
                i -> { s.rtmpOn = i == 1; s.save(); if (!s.rtmpOn) closeRtmp(); }, null,
                () -> "publica ao vivo no servidor da URL abaixo (não vai no pré-REC)");
        p.text("URL RTMP", () -> s.rtmpUrl, v -> { if (!v.isEmpty()) { s.rtmpUrl = v; s.save(); } });
        {
            final java.util.ArrayList<String> volIds = new ArrayList<>();
            final java.util.ArrayList<String> volLbl = new ArrayList<>();
            volIds.add("");
            volLbl.add("INTERNO");
            try {
                android.os.storage.StorageManager sm = getSystemService(android.os.storage.StorageManager.class);
                if (sm != null) for (android.os.storage.StorageVolume v : sm.getStorageVolumes()) {
                    String uuid = v.getUuid();
                    if (uuid == null || uuid.isEmpty() || uuid.equalsIgnoreCase("primary")) continue;
                    volIds.add(uuid);
                    String d = null;
                    try { d = v.getDescription(this); } catch (Exception ignored) { }
                    volLbl.add(d != null ? d : ("USB/SD " + uuid));
                }
            } catch (Exception ignored) { }
            p.seg("Destino dos arquivos", volLbl.toArray(new String[0]),
                    () -> Math.max(0, volIds.indexOf(s.outVolume)),
                    i -> {
                        s.outVolume = volIds.get(i);
                        applyVolume();
                        s.save();
                        notice(i == 0 ? "Destino: armazenamento interno" : "Destino: " + volLbl.get(i));
                    },
                    i -> i > 0 && locked() != null ? locked() : null,
                    () -> "USB/SSD via MediaStore");
        }

        p.section("GERAL");
        p.seg("Botões de volume", new String[]{"OFF", "REC / FOTO", "ZOOM"}, () -> s.volumeKeys,
                i -> { s.volumeKeys = i; s.save(); }, null, () -> "também gimbal e controle Bluetooth");
        p.seg("Sons", new String[]{"LIGADOS", "DESLIGADOS"}, () -> s.sounds ? 0 : 1,
                i -> { s.sounds = i == 0; s.save(); }, null, null);
        p.seg("Comando de voz", new String[]{"OFF", "ON"}, () -> s.voiceCmd ? 1 : 0,
                i -> setVoice(i == 1), null,
                () -> "diga “foto”, “gravar” ou “parar”");
        p.seg("Guia do sol", new String[]{"OFF", "ON"}, () -> s.sunGuide ? 1 : 0,
                i -> toggleSun(i == 1), null,
                () -> "posição do sol (GPS + bússola) sobre a imagem");
        p.seg("Saída HDMI", new String[]{"OFF", "ON"}, () -> s.hdmi ? 1 : 0,
                i -> setHdmi(i == 1), null,
                () -> "monitor limpo na tela externa (USB-C)");
        p.seg("Câmera dupla (PiP DUAL)", new String[]{"OFF", "ON"}, () -> s.dualCam ? 1 : 0,
                i -> setDual(i == 1), null,
                () -> "2ª câmera em janela arrastável · grava junto no vídeo");

        p.section("SOBRE");
        p.info("Lince Cam 0.3 Pro · " + Build.MODEL + " · câmera " + info.id + (info.front ? " (frontal)" : " (traseira)") + "\n"
                + "ISO " + info.iso.getLower() + "–" + info.iso.getUpper() + " · zoom " + info.zoom.getLower() + "–" + info.zoom.getUpper() + "×\n"
                + "HLG " + (info.hlg ? "sim" : "não") + " · RAW " + (info.raw ? "sim" : "não") + " · LOG " + (info.curve ? "sim" : "não")
                + " · OIS " + (info.ois ? "sim" : "não") + "\n"
                + "Toque: foco · toque longo: trava AF/AE · toque duplo: contínuo · pinça: zoom");
        p.refresh();
    }

    /** Foco atual normalizado (0 = infinito, 1 = mínimo): o manual, ou o que o AF está usando agora. */
    private float curFocusNorm() {
        if (info.minFocus <= 0) return 0;
        return s.mFocus ? s.focus : Math.max(0, Math.min(1, live.focus / info.minFocus));
    }

    /** Puxada de foco programada (curva suave), como um follow focus: liga o foco manual e anda de A até B. */
    private void pullFocus(boolean back) {
        if (info.minFocus <= 0) { notice("Esta câmera tem foco fixo"); return; }
        if (s.pullA < 0 || s.pullB < 0) { notice("Marque os pontos A e B primeiro"); return; }
        if (pullAnim != null) pullAnim.cancel();
        float from = back ? s.pullB : s.pullA, to = back ? s.pullA : s.pullB;
        s.mFocus = true;
        pullAnim = android.animation.ValueAnimator.ofFloat(from, to);
        pullAnim.setDuration((long) (s.pullSecs * 1000));
        pullAnim.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        pullAnim.addUpdateListener(a -> { s.focus = (float) a.getAnimatedValue(); cam.update(); });
        pullAnim.start();
        closePanel();
        refreshStrip();
        notice("Puxando foco " + (back ? "B → A" : "A → B"));
    }

    private static int indexOf(int[] a, int v) {
        for (int i = 0; i < a.length; i++) if (a[i] == v) return i;
        return 0;
    }

    private void pickLut() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_LUT);
        } catch (Exception e) {
            notice("Nenhum seletor de arquivos disponível");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != REQ_LUT || result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        bg.execute(() -> {
            String name = null, err = null;
            try {
                name = LutStore.importUri(this, u);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String fn = name, fe = err;
            ui.post(() -> {
                if (fn == null) { notice("Arquivo não é uma LUT .cube válida" + (fe != null ? ": " + fe : "")); return; }
                s.lut = LutStore.PREFIX + fn;
                s.save();
                loadLut();
                buildPanel();
                notice("LUT importada: " + fn);
            });
        });
    }

    // ── barra superior, sensores e teclas ──

    private void updateFormatText() {
        if (info == null) return;
        String extra = (s.hdrVideo && !s.photo ? " · HDR" : "") + (s.aiFrame ? " · ENQ. IA" : "");
        if (s.photo) {
            top.format = "FOTO · " + info.megapixels() + " MP · " + (s.raw && info.raw ? "JPEG + RAW" : "JPEG");
        } else if (s.rawVideo && info.raw10 != null) {
            top.format = "RAW10 · " + info.raw10.getWidth() + "×" + info.raw10.getHeight() + " · " + Math.min(30, s.fps) + "P · 470 MB/s" + extra;
        } else if (s.slowMo && info.slowSize != null) {
            top.format = "LENTA · " + s.slowFps + " FPS · 1080p · " + (s.slowFps / 30) + "× mais devagar" + extra;
        } else {
            String[] prof = {"REC.709", "LINCE LOG", "HLG 10-BIT"};
            top.format = resName() + " · " + s.fps + "P · " + (s.apv ? "APV" : (s.hevc || s.profile == Settings.P_HLG ? "HEVC" : "H.264"))
                    + " · " + prof[s.profile] + " · " + (s.bitrate() / 1_000_000) + " Mb/s" + extra;
        }
        top.fps = s.fps;
        top.invalidate();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            top.recMs = recording ? SystemClock.elapsedRealtime() - recStart : 0;
            if (prompter.getVisibility() == View.VISIBLE && recording) { prompter.recMs = top.recMs; prompter.invalidate(); }
            top.pl = mic.peakL;
            top.pr = mic.peakR;
            long now = SystemClock.uptimeMillis();
            if (now - lastSlow > 2000) {
                lastSlow = now;
                slowTick();
            }
            top.invalidate();
            ui.postDelayed(this, 66);
        }
    };

    private void slowTick() {
        try {
            long free = new StatFs(Environment.getExternalStorageDirectory().getPath()).getAvailableBytes();
            if (s.photo) top.storage = (free / (s.raw ? 30_000_000L : 6_000_000L)) + " fotos";
            else if (s.rawVideo) top.storage = Theme.duration(free / 470_000_000L);
            else top.storage = Theme.duration(free * 8 / Math.max(1, s.bitrate() + 256_000));
            if (recording && free < (rawRec != null ? 4_000_000_000L : 400_000_000L)) {
                stopRecording(false);
                notice("Armazenamento acabando · gravação parada e salva");
            }
        } catch (Exception ignored) { }
        BatteryManager bm = getSystemService(BatteryManager.class);
        if (bm != null) {
            top.battery = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            top.charging = bm.isCharging();
        }
        top.thermal = pm.getCurrentThermalStatus();
    }

    private final PowerManager.OnThermalStatusChangedListener thermalL = st -> {
        top.thermal = st;
        if (st >= PowerManager.THERMAL_STATUS_CRITICAL && recording) {
            notice("Celular quente demais · encerrando o take");
            stopRecording(false);
        } else if (st >= PowerManager.THERMAL_STATUS_SEVERE) {
            notice("Celular muito quente · prefira 1080p ou faça uma pausa");
        }
    };

    private final float[] accelV = new float[3], magV = new float[3];
    private boolean hasAccel, hasMag;
    private float headingDeg = -1, sunAzAbs, sunElNow, lastSunRel = 999f;

    private void computeHeading() {
        if (!hasAccel || !hasMag) return;
        float[] R = new float[9], I = new float[9];
        if (!SensorManager.getRotationMatrix(R, I, accelV, magV)) return;
        float[] o = new float[3];
        SensorManager.getOrientation(R, o);
        float deg = (float) Math.toDegrees(o[0]);
        if (deg < 0) deg += 360;
        if (headingDeg >= 0) {
            float d = ((deg - headingDeg) % 360f + 540f) % 360f - 180f;
            deg = (headingDeg + d * 0.35f + 360f) % 360f;
        }
        headingDeg = deg;
        if (s.sunGuide) updateSunMarker();
    }

    private void updateSunMarker() {
        if (headingDeg < 0) return;
        float rel = ((sunAzAbs - headingDeg) % 360f + 540f) % 360f - 180f;
        if (Math.abs(rel - lastSunRel) < 1f) return;
        lastSunRel = rel;
        overlay.sunAzRel = rel;
        overlay.sunEl = sunElNow;
        overlay.sunHeading = headingDeg;
        overlay.invalidate();
    }

    @Override public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(e.values, 0, magV, 0, 3);
            hasMag = true;
            computeHeading();
            return;
        }
        System.arraycopy(e.values, 0, accelV, 0, 3);
        hasAccel = true;
        float gx = e.values[0], gy = e.values[1];
        float dx, dy;
        switch (displayDeg) {
            case 90: dx = -gy; dy = gx; break;
            case 270: dx = gy; dy = -gx; break;
            case 180: dx = -gx; dy = -gy; break;
            default: dx = gx; dy = gy;
        }
        float roll = (float) Math.toDegrees(Math.atan2(dx, dy));
        rollF += (roll - rollF) * 0.18f;
        if (Math.abs(overlay.roll - rollF) > 0.1f) {
            overlay.roll = rollF;
            overlay.invalidate();
        }
        if (s.sunGuide) computeHeading();
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (perm.getVisibility() == View.VISIBLE) return super.onKeyDown(code, e);
        switch (code) {
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
                if (s.volumeKeys == 0) return super.onKeyDown(code, e);
                if (s.volumeKeys == 2) setZoom(s.zoom * (code == KeyEvent.KEYCODE_VOLUME_UP ? 1.08f : 0.926f));
                else if (e.getRepeatCount() == 0) onShutterPress();
                return true;
            case KeyEvent.KEYCODE_CAMERA:
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (e.getRepeatCount() == 0) onShutterPress();
                return true;
            default:
                return super.onKeyDown(code, e);
        }
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) && s.volumeKeys != 0) return true;
        return super.onKeyUp(code, e);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (aiOpen) { closeAi(); return; }
        if (recipesOpen) { closeRecipes(); return; }
        if (looksOpen) { closeLooks(); return; }
        if (panelOpen) { closePanel(); return; }
        if (chip >= 0) { closeDial(); return; }
        if (recording) { notice("Pare a gravação antes de sair"); return; }
        super.onBackPressed();
    }
}
