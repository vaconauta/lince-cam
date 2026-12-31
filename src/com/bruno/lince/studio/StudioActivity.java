package com.bruno.lince.studio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.Size;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.bruno.lince.MediaSaver;
import com.bruno.lince.develop.Develop;
import com.bruno.lince.develop.DevelopLut;
import com.bruno.lince.develop.Presets;
import com.bruno.lince.develop.UserPresets;
import com.bruno.lince.gl.Lut;
import com.bruno.lince.ui.Theme;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.bruno.lince.ui.Theme.dp;

/** Estúdio: revelação estilo Lightroom das fotos (JPEG e DNG), com os mesmos looks da câmera. */
public final class StudioActivity extends Activity {
    private static final int REQ_OPEN = 7;
    private static final String DEFAULT_KEY = new Develop().colorKey();

    private final Develop dev = new Develop();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService baker = Executors.newSingleThreadExecutor();

    private Root root;
    private GLSurfaceView glv;
    private StudioRenderer rnd;
    private StudioPanel panel;
    private StudioViews.Top top;
    private StudioViews.Strip strip;
    private StudioViews.Histo histo;
    private StudioViews.Notice notice;
    private Empty empty;

    private Uri uri;
    private Bitmap preview, small;
    private int[] smallPx;
    private Lut lastLut;
    private String bakedKey = "";
    private volatile boolean bakePending, baking;
    private boolean exporting;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.init(this);
        root = new Root();
        rnd = new StudioRenderer();
        glv = new GLSurfaceView(this);
        glv.setEGLContextClientVersion(3);
        glv.setPreserveEGLContextOnPause(true);
        glv.setRenderer(rnd);
        glv.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        panel = new StudioPanel(this, dev);
        top = new StudioViews.Top(this);
        strip = new StudioViews.Strip(this);
        histo = new StudioViews.Histo(this);
        notice = new StudioViews.Notice(this);
        empty = new Empty();
        root.addView(glv);
        root.addView(empty);
        root.addView(histo);
        root.addView(strip);
        root.addView(notice);
        root.addView(panel);
        root.addView(top);
        setContentView(root);

        panel.looks = UserPresets.all(this);
        panel.setListener(new StudioPanel.Listener() {
            @Override public void onChange(boolean color) { onDevelop(color); }

            @Override public void onPreset(Presets.Look look) {
                dev.set(look.dev);
                panel.refresh();
                onDevelop(true);
                notice.show(look.name + " · ajuste à vontade nas outras abas");
            }

            @Override public void onPresetLong(Presets.Look look) {
                if (!look.id.startsWith("m:")) { notice.show(look.desc); return; }
                new AlertDialog.Builder(StudioActivity.this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Apagar \"" + look.name + "\"?")
                        .setPositiveButton("APAGAR", (d, w) -> {
                            UserPresets.delete(StudioActivity.this, look.id);
                            panel.looks = UserPresets.all(StudioActivity.this);
                            panel.setTab(0);
                            notice.show("Preset apagado");
                        })
                        .setNegativeButton("CANCELAR", null)
                        .show();
            }
        });
        top.L = new StudioViews.Top.Listener() {
            @Override public void onBack() { finish(); }

            @Override public void onCompare(boolean on) {
                rnd.original = on;
                glv.requestRender();
            }

            @Override public void onReset() {
                dev.set(new Develop());
                panel.presetId = "none";
                panel.refresh();
                onDevelop(true);
                notice.show("Revelação zerada");
            }

            @Override public void onSavePreset() { savePreset(); }
            @Override public void onExport() { export(); }
        };
        strip.L = new StudioViews.Strip.Listener() {
            @Override public void onPick(Uri u) { if (!u.equals(uri)) load(u); }
            @Override public void onImport() { pick(); }
        };
        glv.setOnTouchListener(new View.OnTouchListener() {
            final Runnable hold = () -> { rnd.original = true; glv.requestRender(); notice.show("ORIGINAL"); };

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        ui.postDelayed(hold, 220);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        ui.removeCallbacks(hold);
                        if (rnd.original && !top.compare) {
                            rnd.original = false;
                            glv.requestRender();
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });

        Uri start = getIntent() != null ? getIntent().getData() : null;
        listPhotos(start);
    }

    @Override protected void onResume() {
        super.onResume();
        glv.onResume();
        hideBars();
    }

    @Override protected void onPause() {
        glv.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        baker.shutdownNow();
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

    // ── fotos ──

    private void listPhotos(Uri start) {
        io.execute(() -> {
            List<Uri> l = new ArrayList<>();
            Uri col = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            String[] proj = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.MIME_TYPE};
            try (Cursor c = getContentResolver().query(col, proj, MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                    new String[]{"%" + MediaSaver.FOLDER + "%"}, MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext() && l.size() < 120) {
                    String mime = c.getString(1);
                    if (mime != null && mime.contains("dng")) continue; // o JPEG par já aparece
                    l.add(ContentUris.withAppendedId(col, c.getLong(0)));
                }
            } catch (Exception ignored) { }
            Uri first = start != null ? start : (l.isEmpty() ? null : l.get(0));
            if (start != null && !l.contains(start)) l.add(0, start);
            ui.post(() -> {
                strip.uris.clear();
                strip.uris.addAll(l);
                strip.invalidate();
                if (first != null) load(first);
                else empty.invalidate();
            });
            for (Uri u : l) {
                try {
                    Bitmap t = getContentResolver().loadThumbnail(u, new Size(180, 180), null);
                    ui.post(() -> { strip.thumbs.put(u, t); strip.invalidate(); });
                } catch (Exception ignored) { }
            }
        });
    }

    private void load(Uri u) {
        uri = u;
        strip.current = u;
        strip.invalidate();
        top.sub = "abrindo…";
        top.invalidate();
        io.execute(() -> {
            try {
                Bitmap p = decode(u, 2400);
                int sw = 320, sh = Math.max(1, Math.round(320f * p.getHeight() / p.getWidth()));
                if (p.getHeight() > p.getWidth()) { sh = 320; sw = Math.max(1, Math.round(320f * p.getWidth() / p.getHeight())); }
                Bitmap s = Bitmap.createScaledBitmap(p, sw, sh, true);
                int[] px = new int[sw * sh];
                s.getPixels(px, 0, sw, 0, 0, sw, sh);
                String name = displayName(u);
                String sub = name + " · " + p.getWidth() + "×" + p.getHeight() + (name.toLowerCase().endsWith(".dng") ? " · RAW" : "");
                ui.post(() -> {
                    if (!u.equals(uri)) return;
                    preview = p;
                    small = s;
                    smallPx = px;
                    top.sub = sub;
                    top.invalidate();
                    empty.setVisibility(View.GONE);
                    rnd.setSource(p);
                    dev.set(new Develop());
                    panel.presetId = "none";
                    panel.refresh();
                    bakedKey = "";
                    onDevelop(true);
                    presetThumbs();
                });
            } catch (Exception e) {
                ui.post(() -> notice.show("Não foi possível abrir esta imagem"));
            }
        });
    }

    private Bitmap decode(Uri u, int maxLong) throws Exception {
        ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), u);
        return ImageDecoder.decodeBitmap(src, (d, info, s) -> {
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            int lg = Math.max(w, h);
            if (maxLong > 0 && lg > maxLong) {
                float k = maxLong / (float) lg;
                d.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
            }
        });
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        return "foto";
    }

    private void presetThumbs() {
        final int[] px = smallPx;
        final int w = small.getWidth(), h = small.getHeight();
        final List<Presets.Look> list = new ArrayList<>(panel.looks);
        list.add(0, Presets.NATURAL);
        io.execute(() -> {
            int[] buf = new int[px.length];
            for (Presets.Look k : list) {
                if (px != smallPx) return;
                Bitmap b;
                if ("none".equals(k.id)) {
                    b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
                } else {
                    DevelopLut.bake(k.dev, false, 17).apply(px, buf, 1f);
                    b = Bitmap.createBitmap(buf, w, h, Bitmap.Config.ARGB_8888);
                }
                final Bitmap fb = b;
                ui.post(() -> {
                    Bitmap old = panel.thumbs.put(k.id, fb);
                    if (old != null && old != fb) old.recycle();
                    panel.thumbsChanged();
                });
            }
        });
    }

    // ── revelação ──

    private void onDevelop(boolean color) {
        rnd.setSpatial(dev);
        if (color) requestBake();
        glv.requestRender();
    }

    /** Refaz a LUT 33³ numa thread própria; se pedirem de novo no meio, refaz com os valores mais novos. */
    private void requestBake() {
        bakePending = true;
        if (baking) return;
        baking = true;
        baker.execute(this::bakeLoop);
    }

    private void bakeLoop() {
        while (bakePending) {
            bakePending = false;
            Develop snap = new Develop();
            final String[] key = new String[1];
            final CountDownSnap cs = new CountDownSnap();
            ui.post(() -> { snap.set(dev); key[0] = snap.colorKey(); cs.done(); });
            cs.await();
            if (key[0] == null || key[0].equals(bakedKey)) continue;
            boolean identity = key[0].equals(DEFAULT_KEY);
            Lut l = identity ? null : DevelopLut.bake(snap, false, 33);
            int[] px = smallPx;
            int[] out = null;
            if (px != null) {
                out = new int[px.length];
                if (l != null) l.apply(px, out, 1f);
                else System.arraycopy(px, 0, out, 0, px.length);
            }
            final int[] fo = out;
            final String k = key[0];
            ui.post(() -> {
                bakedKey = k;
                lastLut = l;
                rnd.lutOn = l != null;
                if (l != null) rnd.setLut(l);
                glv.requestRender();
                if (fo != null) histo.set(fo);
            });
        }
        baking = false;
        if (bakePending) requestBake();
    }

    /** Espera curta pela cópia dos parâmetros feita na thread da interface. */
    private static final class CountDownSnap {
        private final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
        void done() { l.countDown(); }
        void await() { try { l.await(500, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { } }
    }

    // ── ações ──

    private void savePreset() {
        if (preview == null) { notice.show("Abra uma foto primeiro"); return; }
        EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        in.setHint("Nome do preset");
        in.setSingleLine();
        FrameLayout box = new FrameLayout(this);
        box.setPadding((int) dp(20), (int) dp(8), (int) dp(20), 0);
        box.addView(in);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Salvar preset")
                .setMessage("Ele aparece na câmera em LOOKS › MEUS e aqui em PRESETS.")
                .setView(box)
                .setPositiveButton("SALVAR", (d, w) -> {
                    String n = in.getText().toString().trim();
                    if (n.isEmpty()) n = "MEU LOOK";
                    String id = UserPresets.save(this, n, dev);
                    if (id == null) { notice.show("Não foi possível salvar"); return; }
                    panel.looks = UserPresets.all(this);
                    panel.presetId = id;
                    panel.setTab(0);
                    presetThumbs();
                    notice.show("Preset \"" + n.toUpperCase() + "\" salvo · já está na câmera");
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void export() {
        if (preview == null || exporting) { if (preview == null) notice.show("Abra uma foto primeiro"); return; }
        exporting = true;
        top.busy = true;
        top.invalidate();
        final Uri src = uri;
        io.execute(() -> {
            try {
                Bitmap full = decode(src, 8000);
                glv.queueEvent(() -> {
                    Bitmap out = null;
                    try {
                        out = rnd.export(full, preview);
                    } catch (Throwable t) {
                        out = null;
                    }
                    full.recycle();
                    final Bitmap fo = out;
                    io.execute(() -> save(fo));
                });
            } catch (Throwable t) {
                ui.post(() -> exportDone(null));
            }
        });
    }

    private void save(Bitmap b) {
        if (b == null) { ui.post(() -> exportDone(null)); return; }
        String name = MediaSaver.name("jpg").replace(".jpg", "_ED.jpg");
        Uri u = MediaSaver.insert(this, name, "image/jpeg", false);
        boolean ok = false;
        if (u != null) {
            try (OutputStream os = getContentResolver().openOutputStream(u)) {
                ok = b.compress(Bitmap.CompressFormat.JPEG, 95, os);
            } catch (Exception ignored) { }
            if (ok) MediaSaver.publish(this, u);
            else MediaSaver.delete(this, u);
        }
        final String res = ok ? b.getWidth() + "×" + b.getHeight() : null;
        b.recycle();
        final Uri fu = ok ? u : null;
        ui.post(() -> {
            exportDone(res);
            if (fu != null) {
                strip.uris.add(0, fu);
                strip.invalidate();
                io.execute(() -> {
                    try {
                        Bitmap t = getContentResolver().loadThumbnail(fu, new Size(180, 180), null);
                        ui.post(() -> { strip.thumbs.put(fu, t); strip.invalidate(); });
                    } catch (Exception ignored) { }
                });
            }
        });
    }

    private void exportDone(String res) {
        exporting = false;
        top.busy = false;
        top.invalidate();
        notice.show(res != null ? "Exportada " + res + " em Imagens/LinceCam" : "A exportação falhou");
        glv.requestRender();
    }

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, REQ_OPEN);
        } catch (Exception e) {
            notice.show("Nenhum seletor de arquivos disponível");
        }
    }

    @Override protected void onActivityResult(int code, int res, Intent data) {
        super.onActivityResult(code, res, data);
        if (code != REQ_OPEN || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        if (!strip.uris.contains(u)) {
            strip.uris.add(0, u);
            io.execute(() -> {
                try {
                    Bitmap t = getContentResolver().loadThumbnail(u, new Size(180, 180), null);
                    ui.post(() -> { strip.thumbs.put(u, t); strip.invalidate(); });
                } catch (Exception ignored) { }
            });
        }
        load(u);
    }

    // ── layout ──

    private final class Root extends ViewGroup {
        Root() {
            super(StudioActivity.this);
            setBackgroundColor(0xFF0B0B0E);
        }

        @Override protected void onMeasure(int ws, int hs) {
            int W = MeasureSpec.getSize(ws), H = MeasureSpec.getSize(hs);
            setMeasuredDimension(W, H);
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                int[] r = rect(v, W, H);
                v.measure(MeasureSpec.makeMeasureSpec(r[2] - r[0], MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(r[3] - r[1], MeasureSpec.EXACTLY));
            }
        }

        int[] rect(View v, int W, int H) {
            int topH = (int) dp(52), pw = (int) Math.max(dp(300), W * 0.31f), stripH = (int) dp(70);
            int left = 0, right = W - pw;
            if (v == top) return new int[]{0, 0, W, topH};
            if (v == panel) return new int[]{right, topH, W, H};
            if (v == strip) return new int[]{left, H - stripH, right, H};
            if (v == histo) return new int[]{(int) dp(14), topH + (int) dp(10), (int) dp(14) + (int) dp(150), topH + (int) dp(10) + (int) dp(72)};
            if (v == notice) return new int[]{left, H - stripH - (int) dp(56), right, H - stripH - (int) dp(8)};
            return new int[]{left, topH, right, H - stripH}; // gl e vazio
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int W = r - l, H = b - t;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                int[] q = rect(v, W, H);
                v.layout(q[0], q[1], q[2], q[3]);
            }
            rnd.padL = dp(12);
            rnd.padR = dp(12);
            rnd.padT = dp(10);
            rnd.padB = dp(10);
        }
    }

    private final class Empty extends View {
        final Paint p = Theme.text(13, Theme.TEXT, true);
        final Paint s = Theme.text(11, Theme.DIM, false);

        Empty() { super(StudioActivity.this); }

        @Override protected void onDraw(Canvas c) {
            if (preview != null) return;
            Paint lg = new Paint(Paint.ANTI_ALIAS_FLAG);
            Theme.logo(c, getWidth() / 2f, getHeight() / 2f - dp(34), dp(16), lg);
            Theme.centerText(c, "Nenhuma foto aberta", getWidth() / 2f, getHeight() / 2f + dp(8), p);
            Theme.centerText(c, "Toque em ABRIR no filme abaixo (JPEG ou RAW DNG) ou tire uma foto na câmera",
                    getWidth() / 2f, getHeight() / 2f + dp(30), s);
        }
    }
}
