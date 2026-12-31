package com.bruno.lince.editor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.bruno.lince.MediaSaver;
import com.bruno.lince.develop.Presets;
import com.bruno.lince.develop.UserPresets;
import com.bruno.lince.rec.RawDeveloper;
import com.bruno.lince.rec.RawTake;
import com.bruno.lince.studio.StudioActivity;
import com.bruno.lince.ui.SettingsPanel;
import com.bruno.lince.ui.Theme;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Estúdio de vídeo do Lince: linha do tempo com cortes, looks de cinema por clipe e no filme inteiro, transições,
 * título, trilha com abaixamento automático, montagem pela IA no tempo da música, revelação do RAW e exportação
 * HEVC 1080p/4K. Projeto salvo sozinho a cada mudança; desfazer com histórico.
 */
public final class EditorActivity extends Activity {
    private static final int REQ_CLIPS = 11, REQ_MUSIC = 12;
    private static final int TAB_PROJECT = 0, TAB_RAW = 1, TAB_PHOTO = 2;
    private static final float[] SPEEDS = {0.25f, 0.5f, 1f, 2f, 4f};
    private static final float[] AI_TARGETS = {0, 15, 30, 60};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private Project project;
    private final ArrayDeque<String> undo = new ArrayDeque<>();
    private Player player;

    private Root root;
    private Top top;
    private SurfaceView preview;
    private Transport transport;
    private TimelineView timeline;
    private SettingsPanel panel;
    private Busy busy;
    private Rail rail;
    private ClipBar clipBar;
    private Notice notice;

    private int tab = TAB_PROJECT;
    private int aiTarget;
    private String aiReport;
    private int rawOut = RawDeveloper.OUT_169;
    private float rawEv;
    private List<Presets.Look> looks;
    private volatile boolean cancel;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.init(this);
        project = Project.load(this);
        looks = UserPresets.all(this);
        root = new Root(this);
        top = new Top(this);
        preview = new SurfaceView(this);
        transport = new Transport(this);
        timeline = new TimelineView(this);
        panel = new SettingsPanel(this);
        busy = new Busy(this);
        rail = new Rail(this);
        clipBar = new ClipBar(this);
        notice = new Notice(this);
        busy.setVisibility(View.GONE);
        panel.setVisibility(View.GONE);
        panel.setBackgroundColor(0xFF0E0E11);
        panel.setElevation(Theme.dp(12));
        notice.setElevation(Theme.dp(16)); // aviso sempre por cima da gaveta
        busy.setElevation(Theme.dp(20));
        root.addView(preview);
        root.addView(transport);
        root.addView(timeline);
        root.addView(rail);
        root.addView(clipBar);
        root.addView(panel);
        root.addView(top);
        root.addView(busy);
        root.addView(notice);
        setContentView(root);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        panel.setNotice(this::say);
        panel.setOnClose(() -> { tool = -1; if (tab != TAB_PROJECT) { tab = TAB_PROJECT; top.invalidate(); } showDrawer(false); rail.invalidate(); });
        player = new Player(this, project, (us, playing) -> {
            if (playUntil >= 0 && (!playing || us >= playUntil)) {
                long end = playUntil;
                playUntil = -1;
                if (playing) { player.pause(); player.seek(Math.max(0, end - 20_000)); }
            }
            boolean was = timeline.playing;
            timeline.playing = playing;
            if (was && !playing) timeline.invalidate();
            timeline.setTime(us);
            transport.invalidate();
        });
        preview.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { player.setSurface(h.getSurface(), w, hh); }
            @Override public void surfaceDestroyed(SurfaceHolder h) { player.setSurface(null, 0, 0); }
        });
        timeline.setProject(project);
        timeline.L = new TimelineView.Listener() {
            @Override public void onScrub(long us) { player.seek(us); timeline.setTime(us); transport.invalidate(); }
            @Override public void onSelect(int i) { select(i); }
            @Override public void onTransition(int i) {
                push();
                Project.Clip c = project.clips.get(i);
                c.transition = (c.transition + 1) % 3;
                say("Transição: " + Project.TRANSITIONS[c.transition]);
                changed();
            }
            @Override public void onMove(int from, int to) {
                push();
                Project.Clip c = project.clips.remove(from);
                project.clips.add(to, c);
                timeline.selected = to;
                changed();
                player.seek(project.starts()[to]);
                say("Clipe " + (from + 1) + " → posição " + (to + 1));
            }
            private boolean trimming;
            @Override public void onTrim(int i, long in, long out, boolean done) {
                if (!trimming) { push(); trimming = true; }
                Project.Clip c = project.clips.get(i);
                c.inUs = in;
                c.outUs = out;
                timeline.invalidate();
                if (done) {
                    trimming = false;
                    changed();
                    player.seek(project.starts()[i]);
                    say(String.format(Locale.ROOT, "Corte: %.1f s", c.lenUs() / 1e6));
                }
            }
        };
        buildPanel();
        refreshBeat();
        if (getIntent().getBooleanExtra("testReset", false)) setProject(new Project());
        if (getIntent().getBooleanExtra("today", false) && project.clips.isEmpty()) addToday();
        // testes pelo adb: --ei testExport 0|1 (resolução) · --ez testMontage true · --ez testDevelop true
        Intent ti = getIntent();
        if (ti.hasExtra("testExport")) { project.res = ti.getIntExtra("testExport", 0); ui.postDelayed(this::export, 1500); }
        if (ti.getBooleanExtra("testPlay", false)) ui.postDelayed(() -> player.play(0), 2000);
        if (ti.getBooleanExtra("testMontage", false)) ui.postDelayed(this::autoEdit, 1500);
        if (ti.getBooleanExtra("testDevelop", false)) ui.postDelayed(() -> {
            List<RawTake> t = RawTake.list(this);
            if (t.isEmpty()) say("Sem takes RAW"); else develop(t.get(0), false);
        }, 1500);
    }

    @Override protected void onPause() {
        super.onPause();
        if (player.isPlaying()) player.pause();
        project.save(this);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        player.release();
        timeline.release();
        work.shutdown();
    }

    @Override public void onBackPressed() {
        if (busy.getVisibility() == View.VISIBLE) { cancel = true; AutoEdit.cancel = true; busy.invalidate(); return; }
        super.onBackPressed();
    }

    private void say(String s) { notice.show(s); }

    // ── estado ──

    // ── batidas da música e tocar só o clipe ──

    private long playUntil = -1;
    private Uri beatFor;
    private volatile double beatUs, beatPhase; // período e fase (na trilha, µs)

    private void playClip(int i) {
        if (i < 0 || i >= project.clips.size()) return;
        long a = project.starts()[i];
        playUntil = a + project.clips.get(i).lenUs();
        player.play(a);
        say("Tocando só o clipe " + (i + 1));
    }

    /** Lê o andamento da trilha em segundo plano (uma vez por música) e passa a grade para a linha do tempo. */
    private void refreshBeat() {
        Uri m = project.music;
        if (m == null) { beatFor = null; beatUs = 0; syncBeat(); return; }
        if (m.equals(beatFor)) { syncBeat(); return; }
        beatFor = m;
        beatUs = 0;
        syncBeat();
        work.execute(() -> {
            double[] b;
            try { b = AutoEdit.beat(this, project); } catch (Exception e) { b = new double[]{0, 0}; }
            final double[] fb = b;
            ui.post(() -> {
                if (!m.equals(project.music)) return;
                beatUs = fb[0] > 0 ? 60e6 / fb[0] : 0;
                beatPhase = fb[1];
                syncBeat();
                if (beatUs > 0) say(String.format(Locale.ROOT, "Trilha a %.0f BPM · cortes grudam na batida", fb[0]));
                buildPanel();
            });
        });
    }

    private void syncBeat() {
        timeline.beatUs = (long) beatUs;
        // a trilha começa em musicInUs: batida no filme = fase − musicIn + k·período
        timeline.beatPhaseUs = beatUs > 0 ? (long) (beatPhase - project.musicInUs) : 0;
        timeline.invalidate();
    }

    /** Fim do clipe i na batida mais próxima (respeitando o que o arquivo tem e o mínimo de 0,5 s). */
    private boolean snapClipToBeat(int i) {
        if (beatUs <= 0) return false;
        Project.Clip c = project.clips.get(i);
        long st = project.starts()[i], end = st + c.lenUs();
        long ph = (long) (beatPhase - project.musicInUs), bu = (long) beatUs;
        long k = Math.round((end - ph) / (double) bu);
        for (int tries = 0; tries < 4; tries++) {
            long b = ph + k * bu;
            long out = c.inUs + (long) ((b - st) * c.speed);
            if (b - st < 500_000) { k++; continue; }
            if (out > c.durUs) { k--; continue; }
            c.outUs = out;
            return true;
        }
        return false;
    }

    private void push() {
        try {
            undo.push(project.toJson().toString());
            while (undo.size() > 40) undo.removeLast();
        } catch (Exception ignored) { }
    }

    private void undo() {
        if (undo.isEmpty()) { say("Nada para desfazer"); return; }
        try {
            Project p = Project.fromJson(new org.json.JSONObject(undo.pop()));
            setProject(p);
            say("Desfeito");
        } catch (Exception ignored) { }
    }

    private void setProject(Project p) {
        project = p;
        timeline.setProject(p);
        if (timeline.selected >= p.clips.size()) timeline.selected = -1;
        changed();
    }

    private void changed() {
        project.save(this);
        refreshBeat();
        player.changed(project);
        timeline.invalidate();
        transport.invalidate();
        top.invalidate();
        if (clipBar != null) clipBar.invalidate();
        buildPanel();
        root.requestLayout();
    }

    private void select(int i) {
        timeline.selected = i;
        timeline.invalidate();
        clipBar.invalidate();
        if (i >= 0) {
            long[] st = project.starts();
            long t = player.time();
            Project.Clip c = project.clips.get(i);
            if (t < st[i] || t >= st[i] + c.lenUs()) player.seek(st[i]);
        }
        buildPanel();
    }

    // ── inspetor (gaveta que abre pelo trilho de ferramentas) ──

    static final String[] TOOLS = {"PROJETO", "CLIPE", "LOOK", "ÁUDIO", "TEXTO", "SAÍDA", "IA"};
    static final int T_PROJ = 0, T_CLIP = 1, T_LOOK = 2, T_AUDIO = 3, T_TEXT = 4, T_OUT = 5, T_AI = 6;
    private int tool = -1; // -1 = gaveta fechada

    private void openTool(int t) {
        if (tab != TAB_PROJECT) { tab = TAB_PROJECT; top.invalidate(); }
        tool = tool == t ? -1 : t;
        buildPanel();
        showDrawer(tool >= 0);
        rail.invalidate();
    }

    private void showDrawer(boolean on) {
        float off = panel.getWidth() + Theme.dp(8);
        if (on && panel.getVisibility() != View.VISIBLE) {
            panel.setVisibility(View.VISIBLE);
            panel.setTranslationX(off);
            panel.animate().translationX(0).setDuration(180).start();
        } else if (!on && panel.getVisibility() == View.VISIBLE) {
            panel.animate().translationX(off).setDuration(160).withEndAction(() -> panel.setVisibility(View.GONE)).start();
        }
    }

    private void buildPanel() {
        panel.clear();
        if (tab == TAB_RAW) buildRaw();
        else if (tab == TAB_PHOTO) buildPhoto();
        else {
            Project.Clip c = selClip();
            switch (tool) {
                case T_CLIP: if (c != null) buildClip(timeline.selected); else noClip("CLIPE"); break;
                case T_LOOK: buildLook(c); break;
                case T_AUDIO: buildAudio(c); break;
                case T_TEXT: buildText(); break;
                case T_OUT: buildOut(); break;
                case T_AI: buildAi(); break;
                default: buildProject();
            }
        }
        panel.getChildAt(0).invalidate();
        if (rail != null) rail.invalidate();
    }

    private Project.Clip selClip() {
        int i = timeline.selected;
        return i >= 0 && i < project.clips.size() ? project.clips.get(i) : null;
    }

    private void noClip(String t) {
        panel.title = t;
        panel.info("Toque num clipe da linha do tempo para editar: corte, velocidade, transição, organizar.");
    }

    private void buildClip(int i) {
        Project.Clip c = project.clips.get(i);
        panel.title = "CLIPE " + (i + 1) + " / " + project.clips.size();
        panel.info((c.name.isEmpty() ? "Clipe" : c.name) + String.format(Locale.ROOT, "\n%dx%d · original %.1f s · no filme %.1f s",
                c.rotation % 180 != 0 ? c.h : c.w, c.rotation % 180 != 0 ? c.w : c.h, c.durUs / 1e6, c.lenUs() / 1e6));
        panel.section("CORTE");
        panel.dynamicInfo(() -> String.format(Locale.ROOT, "Entrada %s · saída %s\nArraste as alças âmbar na linha do tempo",
                Theme.timecode(c.inUs / 1000, project.fps), Theme.timecode(c.outUs / 1000, project.fps)));
        panel.button("DIVIDIR NA AGULHA", this::split);
        panel.button("▶  TOCAR SÓ ESTE CLIPE", () -> playClip(i));
        if (beatUs > 0) panel.button("CORTAR NA BATIDA", () -> {
            push();
            if (snapClipToBeat(i)) { changed(); say(String.format(Locale.ROOT, "Fim na batida · %.2f s", c.lenUs() / 1e6)); }
            else { undo.pop(); say("Sem batida que caiba neste clipe"); }
        });
        panel.seg("VELOCIDADE", new String[]{"¼×", "½×", "1×", "2×", "4×"}, () -> idx(SPEEDS, c.speed), k -> {
            push();
            c.speed = SPEEDS[k];
            changed();
        }, null, () -> c.speed < 1 ? "câmera lenta (melhor com clipes de 120/240 fps)" : c.speed > 1 ? "acelerado" : null);
        panel.section("TRANSIÇÃO PARA O PRÓXIMO");
        panel.seg("TIPO", Project.TRANSITIONS, () -> c.transition, k -> { push(); c.transition = k; changed(); },
                k -> i + 1 >= project.clips.size() && k != Project.T_CUT ? "é o último clipe" : null, null);
        panel.section("ORGANIZAR");
        panel.button("‹  MOVER PARA TRÁS", () -> move(i, -1));
        panel.button("MOVER PARA FRENTE  ›", () -> move(i, 1));
        panel.button("DUPLICAR", () -> duplicate(i));
        panel.button("APAGAR CLIPE", () -> deleteClip(i));
    }

    private void buildLook(Project.Clip c) {
        if (c != null) {
            panel.title = "LOOK · CLIPE " + (timeline.selected + 1);
            panel.slider("INTENSIDADE", () -> c.lookMix, v -> { c.lookMix = (float) v; project.save(this); player.changed(project); },
                    () -> Math.round(c.lookMix * 100) + "%");
            panel.button("COPIAR ESTE LOOK PARA TODOS", () -> {
                push();
                for (Project.Clip k : project.clips) { k.look = c.look; k.lookMix = c.lookMix; }
                changed();
                say("Look aplicado em todos os clipes");
            });
            lookList(() -> c.look, id -> { push(); c.look = id; changed(); });
        } else {
            panel.title = "LOOK · FILME INTEIRO";
            panel.info("Cor aplicada ao filme todo, por cima do look de cada clipe. Selecione um clipe para dar look só a ele.");
            lookList(() -> project.grade, id -> { push(); project.grade = id; changed(); });
        }
    }

    private void buildAudio(Project.Clip c) {
        panel.title = "ÁUDIO";
        if (c != null) {
            panel.section("SOM DO CLIPE " + (timeline.selected + 1));
            panel.seg("ÁUDIO", new String[]{"LIGADO", "MUDO"}, () -> c.mute ? 1 : 0, k -> { push(); c.mute = k == 1; changed(); }, null, null);
            panel.slider("VOLUME", () -> c.volume / 2.0, v -> { c.volume = (float) (v * 2); project.save(this); player.changed(project); },
                    () -> Math.round(c.volume * 100) + "%");
        }
        panel.section("TRILHA SONORA");
        panel.dynamicInfo(() -> project.music == null ? "Sem música" : "♪ " + project.musicName);
        panel.button(project.music == null ? "ESCOLHER MÚSICA" : "TROCAR MÚSICA", this::pickMusic);
        if (project.music != null) {
            panel.button("REMOVER MÚSICA", () -> { push(); project.music = null; project.musicName = null; project.musicInUs = 0; changed(); });
            panel.slider("VOLUME DA MÚSICA", () -> project.musicVol, v -> { project.musicVol = (float) v; project.save(this); player.changed(project); },
                    () -> Math.round(project.musicVol * 100) + "%");
            panel.dynamicInfo(() -> beatUs > 0 ? String.format(Locale.ROOT, "Andamento: %.0f BPM · as batidas aparecem na faixa da música e a alça direita gruda nelas", 60e6 / beatUs)
                    : "Lendo o andamento da trilha…");
            if (beatUs > 0) panel.button("TODOS OS CORTES NA BATIDA", () -> {
                push();
                int n = 0;
                for (int k = 0; k < project.clips.size(); k++) if (snapClipToBeat(k)) n++;
                changed();
                say(n + " de " + project.clips.size() + " cortes na batida · ↶ desfaz");
            });
            panel.seg("ABAIXAR NA FALA", new String[]{"LIGADO", "DESLIGADO"}, () -> project.duck ? 0 : 1, k -> { push(); project.duck = k == 0; changed(); },
                    null, () -> "a música baixa sozinha quando há som nos clipes");
        }
    }

    private void buildText() {
        panel.title = "TÍTULO";
        panel.dynamicInfo(() -> project.title.isEmpty() && project.subtitle.isEmpty() ? "Sem título"
                : project.title.toUpperCase(Locale.ROOT) + (project.subtitle.isEmpty() ? "" : "\n" + project.subtitle.toUpperCase(Locale.ROOT)));
        panel.button("EDITAR TÍTULO", this::editTitle);
        panel.slider("DURAÇÃO", () -> (project.titleSecs - 1) / 7.0, v -> { project.titleSecs = (float) (1 + v * 7); project.save(this); player.changed(project); timeline.invalidate(); },
                () -> String.format(Locale.ROOT, "%.1f s", project.titleSecs));
        if (!project.title.isEmpty() || !project.subtitle.isEmpty())
            panel.button("REMOVER TÍTULO", () -> { push(); project.title = ""; project.subtitle = ""; changed(); });
    }

    private void buildOut() {
        panel.title = "SAÍDA";
        panel.seg("RESOLUÇÃO", new String[]{"1080p", "4K"}, () -> project.res, k -> { push(); project.res = k; changed(); }, null,
                () -> { int[] s = Exporter.size(this, project); return s[0] + "×" + s[1] + " HEVC · " + (project.res == 1 ? "100" : "40") + " Mb/s"; });
        panel.seg("QUADROS", new String[]{"24", "25", "30", "60"}, () -> idx(new float[]{24, 25, 30, 60}, project.fps), k -> {
            push();
            project.fps = new int[]{24, 25, 30, 60}[k];
            changed();
        }, null, () -> String.format(Locale.ROOT, "arquivo de ~%d MB", Math.round(project.durationUs() / 1e6 * (project.res == 1 ? 100 : 40) / 8)));
        panel.button("EXPORTAR AGORA", this::export);
    }

    private void buildAi() {
        panel.title = "MONTAGEM IA";
        panel.info(AutoEdit.describe(this));
        panel.seg("DURAÇÃO", new String[]{"AUTO", "15 s", "30 s", "60 s"}, () -> aiTarget, k -> aiTarget = k, null, null);
        panel.button("✦  MONTAR COM IA", this::autoEdit);
        if (aiReport != null) panel.info("Última montagem: " + aiReport);
    }

    private void buildProject() {
        panel.title = "PROJETO";
        long d = project.durationUs();
        panel.info(project.clips.isEmpty()
                ? "Projeto vazio. Toque em + CLIPES para escolher vídeos da galeria, ou traga as gravações do Lince (as de hoje, ou as 6 mais recentes)."
                : String.format(Locale.ROOT, "%d clipes · %s · %s", project.clips.size(), Theme.timecode(d / 1000, project.fps), project.res == 1 ? "4K" : "1080p"));
        panel.button("+ GRAVAÇÕES DO LINCE", this::addToday);
        panel.button("NOVO PROJETO (limpar tudo)", () -> new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Começar um projeto novo?")
                .setMessage("Os arquivos de vídeo não são apagados. ↶ traz o projeto de volta.")
                .setPositiveButton("LIMPAR", (dd, w) -> { push(); setProject(new Project()); })
                .setNegativeButton("CANCELAR", null).show());
    }

    private void lookList(java.util.function.Supplier<String> get, java.util.function.Consumer<String> set) {
        panel.item("NATURAL (sem look)", () -> "none".equals(get.get()), () -> set.accept("none"), null);
        for (Presets.Look k : looks) {
            panel.item(k.name + (k.cat == null || k.cat.isEmpty() ? "" : "  ·  " + k.cat), () -> k.id.equals(get.get()), () -> set.accept(k.id), null);
        }
    }

    private void buildRaw() {
        panel.title = "RAW · CinemaDNG";
        List<RawTake> takes = RawTake.list(this);
        panel.info("Takes gravados no modo RAW (RAW10 do sensor, sem compressão). Revele aqui para um vídeo HEVC 4K em Rec.709 ou LOG, ou exporte em CinemaDNG para o DaVinci Resolve.");
        panel.seg("ENQUADRAMENTO", new String[]{"16:9  3840×2160", "4:3  2880×2160"}, () -> rawOut, k -> rawOut = k, null, null);
        panel.slider("EXPOSIÇÃO NA REVELAÇÃO", () -> (rawEv + 2) / 4.0, v -> rawEv = (float) (v * 4 - 2),
                () -> (rawEv >= 0 ? "+" : "−") + String.format(Locale.ROOT, "%.1f EV", Math.abs(rawEv)));
        if (takes.isEmpty()) {
            panel.info("Nenhum take RAW ainda. Na câmera, escolha o modo RAW no seletor (FOTO · VÍDEO · LENTA · RAW).");
            return;
        }
        for (RawTake t : takes) {
            panel.section(t.name);
            panel.info(String.format(Locale.ROOT, "%.1f s · %dx%d · %d fps · %.1f GB%s%s", t.seconds(), t.w, t.h, t.fps, t.sizeBytes() / 1e9,
                    t.dropped > 0 ? " · " + t.dropped + " quadros perdidos" : "", t.audio() != null ? " · com som" : ""));
            panel.button("REVELAR Rec.709  →  PROJETO", () -> develop(t, false));
            panel.button("REVELAR LOG (para colorir)", () -> develop(t, true));
            panel.button("EXPORTAR CinemaDNG (Download/LinceRAW)", () -> dng(t));
            panel.button("APAGAR TAKE", () -> new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Apagar " + t.name + "?")
                    .setMessage(String.format(Locale.ROOT, "Libera %.1f GB. Vídeos já revelados continuam na galeria.", t.sizeBytes() / 1e9))
                    .setPositiveButton("APAGAR", (dd, w) -> { t.delete(); buildPanel(); say("Take apagado"); })
                    .setNegativeButton("CANCELAR", null).show());
        }
    }

    private void buildPhoto() {
        panel.title = "FOTOS";
        panel.info("Revelação de fotos: looks, curvas, HSL, máscara de céu e pele, exportação em alta.");
        panel.button("ABRIR ESTÚDIO DE FOTOS", () -> startActivity(new Intent(this, StudioActivity.class)));
    }

    private static int idx(float[] a, float v) {
        int best = 0;
        for (int i = 1; i < a.length; i++) if (Math.abs(a[i] - v) < Math.abs(a[best] - v)) best = i;
        return best;
    }

    // ── ações ──

    private void split() {
        long t = player.time();
        int i = project.clipAt(t);
        if (i < 0) { say("Ponha a agulha sobre um clipe"); return; }
        push();
        if (!project.split(i, t)) { undo.pop(); say("Muito perto da borda do clipe"); return; }
        timeline.selected = i + 1;
        changed();
        say("Clipe dividido");
    }

    private static final long STEP_US = 500_000, MIN_US = 500_000;

    /** Esticar (+) ou encurtar (−) o clipe selecionado em 0,5 s do filme: mexe primeiro na saída, depois na entrada. */
    private boolean stretch(int i, int dir, boolean undoable) {
        if (i < 0 || i >= project.clips.size()) return false;
        Project.Clip c = project.clips.get(i);
        long step = (long) (STEP_US * c.speed);
        long in = c.inUs, out = c.outUs;
        if (dir > 0) {
            if (out < c.durUs) out = Math.min(c.durUs, out + step);
            else if (in > 0) in = Math.max(0, in - step);
            else { say("O clipe já está inteiro (" + String.format(Locale.ROOT, "%.1f s", c.lenUs() / 1e6) + ")"); return false; }
        } else {
            long min = (long) (MIN_US * c.speed);
            if (out - in - step < min) { say("Mínimo de 0,5 s · use APAGAR para tirar o clipe"); return false; }
            out -= step;
        }
        if (undoable) push();
        c.inUs = in;
        c.outUs = out;
        project.save(this);
        player.changed(project);
        timeline.invalidate();
        transport.invalidate();
        clipBar.invalidate();
        say(String.format(Locale.ROOT, "%s · %.1f s", dir > 0 ? "Esticado" : "Encurtado", c.lenUs() / 1e6));
        return true;
    }

    private void cycleSpeed(int i) {
        Project.Clip c = project.clips.get(i);
        push();
        c.speed = SPEEDS[(idx(SPEEDS, c.speed) + 1) % SPEEDS.length];
        changed();
        say("Velocidade " + speedLabel(c.speed));
    }

    private static String speedLabel(float v) { return v == 0.25f ? "¼×" : v == 0.5f ? "½×" : Math.round(v) + "×"; }

    private void duplicate(int i) {
        push();
        project.clips.add(i + 1, project.clips.get(i).copy());
        timeline.selected = i + 1;
        changed();
        say("Clipe duplicado");
    }

    private void deleteClip(int i) {
        push();
        project.clips.remove(i);
        timeline.selected = Math.min(i, project.clips.size() - 1);
        changed();
        say("Clipe apagado · ↶ desfaz");
    }

    private void move(int i, int dir) {
        int j = i + dir;
        if (j < 0 || j >= project.clips.size()) return;
        push();
        Project.Clip c = project.clips.remove(i);
        project.clips.add(j, c);
        timeline.selected = j;
        changed();
        player.seek(project.starts()[j]);
    }

    private void pickClips() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("video/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, REQ_CLIPS); } catch (Exception e) { say("Nenhum seletor de arquivos"); }
    }

    private void pickMusic() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        try { startActivityForResult(i, REQ_MUSIC); } catch (Exception e) { say("Nenhum seletor de arquivos"); }
    }

    @Override protected void onActivityResult(int code, int res, Intent data) {
        super.onActivityResult(code, res, data);
        if (res != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        for (Uri u : uris) {
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
        }
        if (code == REQ_CLIPS) addClips(uris);
        else if (code == REQ_MUSIC && !uris.isEmpty()) {
            push();
            project.music = uris.get(0);
            project.musicName = displayName(uris.get(0)).replaceAll("\\.[^.]+$", "");
            project.musicInUs = 0;
            changed();
            say("Música: " + project.musicName);
        }
    }

    private void addClips(List<Uri> uris) {
        if (uris.isEmpty()) return;
        showBusy("Lendo clipes", 0);
        work.execute(() -> {
            List<Project.Clip> got = new ArrayList<>();
            for (Uri u : uris) {
                Project.Clip c = probe(u);
                if (c != null) got.add(c);
            }
            ui.post(() -> {
                hideBusy();
                if (got.isEmpty()) { say("Nenhum vídeo legível"); return; }
                push();
                int at = timeline.selected >= 0 ? timeline.selected + 1 : project.clips.size();
                project.clips.addAll(at, got);
                changed();
                player.seek(project.starts()[at]);
                say(got.size() + (got.size() == 1 ? " clipe adicionado" : " clipes adicionados"));
            });
        });
    }

    private Project.Clip probe(Uri u) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, u);
            String hv = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
            if (!"yes".equals(hv)) return null;
            Project.Clip c = new Project.Clip();
            c.uri = u;
            c.name = displayName(u).replaceAll("\\.[^.]+$", "");
            c.durUs = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)) * 1000;
            c.w = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            c.h = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            String rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            c.rotation = rot == null ? 0 : Integer.parseInt(rot);
            c.inUs = 0;
            c.outUs = c.durUs;
            c.transition = Project.T_CUT;
            return c.durUs > 200_000 ? c : null;
        } catch (Exception e) {
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        String s = u.getLastPathSegment();
        return s == null ? "" : s;
    }

    /** Vídeos gravados hoje pelo Lince (Filmes/LinceCam), em ordem de gravação, sem as exportações do editor. */
    private void addToday() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        long since = cal.getTimeInMillis() / 1000;
        Uri col = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        List<Uri> uris = new ArrayList<>();
        String sel = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + MediaStore.MediaColumns.DATE_ADDED + " >= ? AND "
                + MediaStore.MediaColumns.DISPLAY_NAME + " NOT LIKE ?";
        try (Cursor c = getContentResolver().query(col, new String[]{MediaStore.MediaColumns._ID}, sel,
                new String[]{"%" + MediaSaver.FOLDER + "%", String.valueOf(since), "LINCE_EDIT_%"}, MediaStore.MediaColumns.DATE_ADDED + " ASC")) {
            while (c != null && c.moveToNext()) uris.add(ContentUris.withAppendedId(col, c.getLong(0)));
        } catch (Exception ignored) { }
        if (uris.size() < 3) {
            // pouco hoje: as 6 mais recentes
            uris.clear();
            try (Cursor c = getContentResolver().query(col, new String[]{MediaStore.MediaColumns._ID},
                    MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " NOT LIKE ?",
                    new String[]{"%" + MediaSaver.FOLDER + "%", "LINCE_EDIT_%"}, MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext() && uris.size() < 6) uris.add(0, ContentUris.withAppendedId(col, c.getLong(0)));
            } catch (Exception ignored) { }
        }
        if (uris.isEmpty()) { say("Nenhuma gravação do Lince na galeria"); return; }
        addClips(uris);
    }

    private void editTitle() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) Theme.dp(20);
        box.setPadding(pad, pad / 2, pad, 0);
        EditText t1 = new EditText(this), t2 = new EditText(this);
        t1.setHint("Título");
        t1.setText(project.title);
        t1.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        t2.setHint("Subtítulo (lugar, data, autor)");
        t2.setText(project.subtitle);
        box.addView(t1);
        box.addView(t2);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Título do filme")
                .setView(box)
                .setPositiveButton("OK", (d, w) -> {
                    push();
                    project.title = t1.getText().toString().trim();
                    project.subtitle = t2.getText().toString().trim();
                    changed();
                    player.seek(0);
                })
                .setNegativeButton("CANCELAR", null).show();
    }

    private void autoEdit() {
        if (project.clips.isEmpty()) { say("Adicione clipes primeiro"); return; }
        player.pause();
        Project src = project.copy();
        cancel = false;
        AutoEdit.cancel = false;
        showBusy("Montagem IA", 0);
        work.execute(() -> {
            try {
                AutoEdit.Result r = AutoEdit.run(this, src, AI_TARGETS[aiTarget], (what, f) -> ui.post(() -> showBusy(what, f)));
                ui.post(() -> {
                    hideBusy();
                    if (cancel) return;
                    if (r.project.clips.isEmpty()) { say("A IA não achou trechos bons"); return; }
                    android.util.Log.i("LinceEdit", "MONTAGE OK " + r.report);
                    push();
                    aiReport = r.report;
                    timeline.selected = -1;
                    setProject(r.project);
                    player.seek(0);
                    player.play(0);
                    say("Montagem pronta · DESFAZER volta ao original");
                });
            } catch (Exception e) {
                ui.post(() -> { hideBusy(); say("A montagem falhou: " + e.getMessage()); });
            }
        });
    }

    private void export() {
        if (project.clips.isEmpty()) { say("Nada para exportar"); return; }
        player.pause();
        Project p = project.copy();
        cancel = false;
        String what = "Exportando " + (p.res == 1 ? "4K" : "1080p");
        showBusy(what, 0);
        work.execute(() -> {
            try {
                long t0 = System.currentTimeMillis();
                Uri u = Exporter.export(this, p, f -> { ui.post(() -> showBusy(what, f)); return !cancel; });
                long secs = (System.currentTimeMillis() - t0) / 1000;
                android.util.Log.i("LinceEdit", "EXPORT OK " + u + " em " + secs + " s, filme " + p.durationUs() / 1e6 + " s");
                ui.post(() -> {
                    hideBusy();
                    new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("Filme exportado")
                            .setMessage(String.format(Locale.ROOT, "%s · %.1f s de filme · pronto em %d s\nFilmes/LinceCam",
                                    p.res == 1 ? "4K HEVC" : "1080p HEVC", p.durationUs() / 1e6, secs))
                            .setPositiveButton("ASSISTIR", (d, w) -> {
                                Intent i = new Intent(Intent.ACTION_VIEW);
                                i.setDataAndType(u, "video/mp4");
                                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                try { startActivity(i); } catch (Exception ignored) { }
                            })
                            .setNegativeButton("OK", null).show();
                });
            } catch (Exception e) {
                android.util.Log.e("LinceEdit", "exportar", e);
                ui.post(() -> { hideBusy(); say(cancel ? "Exportação cancelada" : "Exportação falhou: " + e.getMessage()); });
            }
        });
    }

    private void develop(RawTake t, boolean log) {
        player.pause();
        cancel = false;
        String what = "Revelando " + t.name + (log ? " · LOG" : " · Rec.709");
        showBusy(what, 0);
        int out = rawOut;
        float ev = rawEv;
        work.execute(() -> {
            try {
                Uri u = RawDeveloper.develop(this, t, out, log, ev, (dn, n) -> { ui.post(() -> showBusy(what, dn / (float) n)); return !cancel; });
                Project.Clip c = probe(u);
                android.util.Log.i("LinceEdit", "DEVELOP OK " + u + " clipe " + (c == null ? "ilegível" : c.w + "x" + c.h + " " + c.durUs / 1e6 + " s"));
                ui.post(() -> {
                    hideBusy();
                    if (c != null) {
                        push();
                        project.clips.add(c);
                        changed();
                        say("Revelado e adicionado ao projeto" + (log ? " · aplique um look para sair do LOG" : ""));
                    } else say("Revelado em Filmes/LinceCam");
                });
            } catch (Exception e) {
                android.util.Log.e("LinceEdit", "revelar", e);
                ui.post(() -> { hideBusy(); say(cancel ? "Revelação cancelada" : "Revelação falhou: " + e.getMessage()); });
            }
        });
    }

    private void dng(RawTake t) {
        cancel = false;
        String what = "CinemaDNG " + t.name;
        showBusy(what, 0);
        work.execute(() -> {
            try {
                t.exportDng(this, (dn, n) -> { ui.post(() -> showBusy(what, dn / (float) n)); return !cancel; });
                ui.post(() -> { hideBusy(); say("DNGs em Download/LinceRAW/" + t.name); });
            } catch (Exception e) {
                ui.post(() -> { hideBusy(); say(cancel ? "Cancelado" : "Falhou: " + e.getMessage()); });
            }
        });
    }

    private void showBusy(String msg, float f) {
        busy.msg = msg;
        busy.f = f;
        busy.setVisibility(View.VISIBLE);
        busy.invalidate();
    }

    private void hideBusy() { busy.setVisibility(View.GONE); }

    // ── layout ──

    private final class Root extends ViewGroup {
        Root(Context c) { super(c); setBackgroundColor(Theme.BG); }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h));
        }

        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int W = r - l, H = b - t;
            int topH = (int) Theme.dp(46), trH = (int) Theme.dp(46), tlH = (int) Math.min(Theme.dp(128), H * 0.33f);
            int railW = (int) Theme.dp(62), barW = (int) Theme.dp(66);
            int insW = (int) Math.min(Theme.dp(360), W * 0.42f);
            int areaX = barW, areaW = W - railW, areaT = topH, areaB = H - tlH - trH;
            top.layout(0, 0, W, topH);
            clipBar.layout(0, topH, barW, H);
            rail.layout(areaW, topH, W, H);
            panel.measure(MeasureSpec.makeMeasureSpec(insW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(H - topH, MeasureSpec.EXACTLY));
            panel.layout(areaW - insW, topH, areaW, H);
            transport.layout(areaX, areaB, areaW, areaB + trH);
            timeline.layout(areaX, H - tlH, areaW, H);
            // prévia grande, no formato da saída
            int[] s = Exporter.size(EditorActivity.this, project);
            float a = s[0] / (float) s[1];
            int pw = areaW - areaX - (int) Theme.dp(12), ph = areaB - areaT - (int) Theme.dp(6);
            if (pw / (float) ph > a) pw = Math.round(ph * a); else ph = Math.round(pw / a);
            int px = areaX + (areaW - areaX - pw) / 2, py = areaT + (areaB - areaT - ph) / 2;
            preview.measure(MeasureSpec.makeMeasureSpec(pw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ph, MeasureSpec.EXACTLY));
            preview.layout(px, py, px + pw, py + ph);
            busy.layout(0, 0, W, H);
            notice.layout(areaX, topH, areaW, topH + (int) Theme.dp(44));
        }
    }

    // ── barra de ações do clipe (lado esquerdo) ──

    private final class ClipBar extends View {
        static final int A_PLAY = 0, A_BACK = 1, A_FWD = 2, A_LONG = 3, A_SHORT = 4, A_SPLIT = 5, A_DUP = 6, A_SPEED = 7, A_DEL = 8;
        private final String[] labels = {"TOCAR", "MOVER ‹", "MOVER ›", "ESTICAR", "ENCURTAR", "DIVIDIR", "DUPLICAR", "VELOC.", "APAGAR"};
        private final Paint bg = Theme.fill(0xFF07070A), line = Theme.fill(Theme.LINE);
        private final Paint lbl = Theme.text(8f, Theme.DIM, true), lblOff = Theme.text(8f, 0x44FFFFFF, true), lblDel = Theme.text(8f, 0xFFFF6B5E, true);
        private final Paint ic = Theme.stroke(Theme.TEXT, 1.6f), icOff = Theme.stroke(0x44FFFFFF, 1.6f), icDel = Theme.stroke(0xFFFF6B5E, 1.6f);
        private final Paint glyph = Theme.text(13, Theme.TEXT, true), glyphOff = Theme.text(13, 0x44FFFFFF, true);
        private final Paint head = Theme.text(8f, Theme.ACCENT, true), headOff = Theme.text(8f, Theme.FAINT, true), press = Theme.fill(0x22FFFFFF);
        private int down = -1;
        private boolean repeated;
        private final Runnable repeat = new Runnable() {
            @Override public void run() {
                if (down != A_LONG && down != A_SHORT) return;
                if (stretch(timeline.selected, down == A_LONG ? 1 : -1, !repeated)) {
                    repeated = true;
                    ui.postDelayed(this, 140);
                }
            }
        };

        ClipBar(Context c) {
            super(c);
            for (Paint p : new Paint[]{lbl, lblOff, lblDel, head, headOff}) p.setLetterSpacing(0.06f);
        }

        private float headH() { return Theme.dp(30); }

        private boolean enabled(int a) {
            int i = timeline.selected, n = project.clips.size();
            if (i < 0 || i >= n) return false;
            if (a == A_BACK) return i > 0;
            if (a == A_FWD) return i < n - 1;
            return true;
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), d = Theme.dp(1), hh = headH();
            c.drawRect(0, 0, w, h, bg);
            c.drawRect(w - d, 0, w, h, line);
            int sel = timeline.selected;
            boolean has = sel >= 0 && sel < project.clips.size();
            Theme.centerText(c, has ? "CLIPE " + (sel + 1) : "CLIPE", w / 2, hh * 0.42f, has ? head : headOff);
            Theme.centerText(c, has ? String.format(Locale.ROOT, "%.1f s", project.clips.get(sel).lenUs() / 1e6) : "nenhum", w / 2, hh * 0.80f, headOff);
            c.drawRect(8 * d, hh, w - 8 * d, hh + d, line);
            float ih = (h - hh) / labels.length;
            for (int a = 0; a < labels.length; a++) {
                boolean on = enabled(a);
                float top = hh + ih * a, cx = w / 2, cy = top + ih * 0.42f, r = Math.min(9 * d, ih * 0.2f);
                if (a == down && on) c.drawRoundRect(4 * d, top + 2 * d, w - 5 * d, top + ih - 2 * d, 9 * d, 9 * d, press);
                Paint p = !on ? icOff : a == A_DEL ? icDel : ic;
                switch (a) {
                    case A_PLAY: {
                        Path tri = new Path(); tri.moveTo(cx - r * 0.55f, cy - r * 0.8f); tri.lineTo(cx + r * 0.8f, cy); tri.lineTo(cx - r * 0.55f, cy + r * 0.8f); tri.close();
                        c.drawPath(tri, p); break;
                    }
                    case A_BACK: chevron(c, cx, cy, r, -1, p); break;
                    case A_FWD: chevron(c, cx, cy, r, 1, p); break;
                    case A_LONG: // ←|→ : bordas se afastando
                        c.drawLine(cx - r * 0.3f, cy - r, cx - r * 0.3f, cy + r, p); c.drawLine(cx + r * 0.3f, cy - r, cx + r * 0.3f, cy + r, p);
                        arrow(c, cx - r * 0.5f, cy, cx - r * 1.4f, cy, r * 0.4f, p); arrow(c, cx + r * 0.5f, cy, cx + r * 1.4f, cy, r * 0.4f, p); break;
                    case A_SHORT: // →|← : bordas se aproximando
                        c.drawLine(cx - r * 0.2f, cy - r, cx - r * 0.2f, cy + r, p); c.drawLine(cx + r * 0.2f, cy - r, cx + r * 0.2f, cy + r, p);
                        arrow(c, cx - r * 1.5f, cy, cx - r * 0.5f, cy, r * 0.4f, p); arrow(c, cx + r * 1.5f, cy, cx + r * 0.5f, cy, r * 0.4f, p); break;
                    case A_SPLIT: // tesoura
                        c.drawCircle(cx - r * 0.5f, cy + r * 0.55f, r * 0.32f, p); c.drawCircle(cx + r * 0.5f, cy + r * 0.55f, r * 0.32f, p);
                        c.drawLine(cx - r * 0.3f, cy + r * 0.3f, cx + r * 0.55f, cy - r * 0.9f, p); c.drawLine(cx + r * 0.3f, cy + r * 0.3f, cx - r * 0.55f, cy - r * 0.9f, p); break;
                    case A_DUP: // dois retângulos sobrepostos
                        c.drawRoundRect(cx - r, cy - r * 0.45f, cx + r * 0.45f, cy + r, 2 * d, 2 * d, p);
                        c.drawRoundRect(cx - r * 0.45f, cy - r, cx + r, cy + r * 0.45f, 2 * d, 2 * d, p); break;
                    case A_SPEED:
                        Theme.centerText(c, has ? speedLabel(project.clips.get(sel).speed) : "1×", cx, cy, on ? glyph : glyphOff); break;
                    default: // lixeira
                        c.drawLine(cx - r, cy - r * 0.6f, cx + r, cy - r * 0.6f, p);
                        c.drawLine(cx - r * 0.35f, cy - r * 0.6f, cx - r * 0.25f, cy - r, p); c.drawLine(cx + r * 0.35f, cy - r * 0.6f, cx + r * 0.25f, cy - r, p);
                        c.drawLine(cx - r * 0.25f, cy - r, cx + r * 0.25f, cy - r, p);
                        Path t = new Path(); t.moveTo(cx - r * 0.75f, cy - r * 0.6f); t.lineTo(cx - r * 0.55f, cy + r); t.lineTo(cx + r * 0.55f, cy + r); t.lineTo(cx + r * 0.75f, cy - r * 0.6f);
                        c.drawPath(t, p);
                }
                Theme.centerText(c, labels[a], cx, top + ih * 0.80f, !on ? lblOff : a == A_DEL ? lblDel : lbl);
            }
        }

        private void chevron(Canvas c, float cx, float cy, float r, int dir, Paint p) {
            c.drawLine(cx - dir * r * 0.4f, cy - r * 0.8f, cx + dir * r * 0.4f, cy, p);
            c.drawLine(cx + dir * r * 0.4f, cy, cx - dir * r * 0.4f, cy + r * 0.8f, p);
        }

        private void arrow(Canvas c, float x0, float y0, float x1, float y1, float k, Paint p) {
            c.drawLine(x0, y0, x1, y1, p);
            float s = Math.signum(x1 - x0);
            c.drawLine(x1, y1, x1 - s * k, y1 - k, p);
            c.drawLine(x1, y1, x1 - s * k, y1 + k, p);
        }

        private int hit(float y) {
            float hh = headH();
            if (y < hh) return -1;
            int a = (int) ((y - hh) / ((getHeight() - hh) / labels.length));
            return a >= 0 && a < labels.length ? a : -1;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down = hit(e.getY());
                    repeated = false;
                    if (down >= 0 && !enabled(down)) {
                        if (timeline.selected < 0) say("Toque num clipe da linha do tempo para usar as ações");
                        else if (down == A_BACK) say("Já é o primeiro clipe");
                        else if (down == A_FWD) say("Já é o último clipe");
                        down = -1;
                    }
                    if (down == A_LONG || down == A_SHORT) ui.postDelayed(repeat, 420); // segurar repete
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (down >= 0 && hit(e.getY()) != down) { ui.removeCallbacks(repeat); down = -1; invalidate(); }
                    return true;
                case MotionEvent.ACTION_UP: {
                    ui.removeCallbacks(repeat);
                    int a = down;
                    down = -1;
                    invalidate();
                    if (a < 0) return true;
                    int i = timeline.selected;
                    Theme.tap(this);
                    switch (a) {
                        case A_PLAY: playClip(i); break;
                        case A_BACK: move(i, -1); break;
                        case A_FWD: move(i, 1); break;
                        case A_LONG: if (!repeated) stretch(i, 1, true); else changed(); break;
                        case A_SHORT: if (!repeated) stretch(i, -1, true); else changed(); break;
                        case A_SPLIT: split(); break;
                        case A_DUP: duplicate(i); break;
                        case A_SPEED: cycleSpeed(i); break;
                        default: deleteClip(i);
                    }
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    ui.removeCallbacks(repeat);
                    down = -1;
                    invalidate();
                    return true;
            }
            return true;
        }
    }

    // ── trilho de ferramentas ──

    private final class Rail extends View {
        private final Paint bg = Theme.fill(0xFF07070A), line = Theme.fill(Theme.LINE), lbl = Theme.text(8.5f, Theme.DIM, true);
        private final Paint lblOn = Theme.text(8.5f, Theme.ACCENT, true), ic = Theme.stroke(Theme.TEXT, 1.6f), icOn = Theme.stroke(Theme.ACCENT, 1.6f);
        private final Paint glyph = Theme.text(17, Theme.TEXT, true), glyphOn = Theme.text(17, Theme.ACCENT, true), dot = Theme.fill(Theme.ACCENT);
        private final Paint pill = Theme.fill(0x1FFFB020);

        Rail(Context c) { super(c); lbl.setLetterSpacing(0.08f); lblOn.setLetterSpacing(0.08f); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), d = Theme.dp(1);
            c.drawRect(0, 0, w, h, bg);
            c.drawRect(0, 0, d, h, line);
            float ih = h / TOOLS.length;
            for (int i = 0; i < TOOLS.length; i++) {
                boolean on = i == tool && tab == TAB_PROJECT;
                float cy = ih * i + ih / 2 - 6 * d, cx = w / 2;
                if (on) c.drawRoundRect(4 * d, ih * i + 3 * d, w - 4 * d, ih * (i + 1) - 3 * d, 10 * d, 10 * d, pill);
                Paint p = on ? icOn : ic;
                float r = Math.min(10 * d, ih * 0.22f);
                switch (i) {
                    case T_PROJ: com.bruno.lince.ui.Icons.clapper(c, cx, cy, r, p); break;
                    case T_CLIP:
                        c.drawCircle(cx - r * 0.5f, cy + r * 0.55f, r * 0.32f, p);
                        c.drawCircle(cx + r * 0.5f, cy + r * 0.55f, r * 0.32f, p);
                        c.drawLine(cx - r * 0.3f, cy + r * 0.3f, cx + r * 0.55f, cy - r * 0.9f, p);
                        c.drawLine(cx + r * 0.3f, cy + r * 0.3f, cx - r * 0.55f, cy - r * 0.9f, p);
                        break;
                    case T_LOOK: com.bruno.lince.ui.Icons.looks(c, cx, cy, r, p); break;
                    case T_AUDIO: Theme.centerText(c, "♪", cx, cy, on ? glyphOn : glyph); break;
                    case T_TEXT: Theme.centerText(c, "T", cx, cy, on ? glyphOn : glyph); break;
                    case T_OUT: com.bruno.lince.ui.Icons.download(c, cx, cy, r, p); break;
                    default: com.bruno.lince.ui.Icons.spark(c, cx, cy, r, p);
                }
                Theme.centerText(c, TOOLS[i], cx, cy + r + 9 * d, on ? lblOn : lbl);
                if (i == T_CLIP && timeline != null && timeline.selected >= 0) c.drawCircle(cx + r + 4 * d, cy - r, 3 * d, dot);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
            int i = (int) (e.getY() / (getHeight() / (float) TOOLS.length));
            if (i >= 0 && i < TOOLS.length) { Theme.tap(this); openTool(i); }
            return true;
        }
    }

    // ── barra superior ──

    private final class Top extends View {
        private final Paint t = Theme.text(13, Theme.TEXT, true), tab0 = Theme.text(11, Theme.DIM, true), tab1 = Theme.text(11, Theme.ACCENT, true);
        private final Paint pill = Theme.fill(Theme.ACCENT), pillTxt = Theme.text(11.5f, 0xFF000000, true), line = Theme.fill(Theme.LINE);
        private final Paint chev = Theme.stroke(Theme.TEXT, 2f), under = Theme.fill(Theme.ACCENT), lg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String[] tabs = {"PROJETO", "RAW", "FOTOS"};
        private final RectF[] tabR = {new RectF(), new RectF(), new RectF()};
        private final RectF exp = new RectF(), back = new RectF();

        Top(Context c) {
            super(c);
            t.setLetterSpacing(0.2f);
            tab0.setLetterSpacing(0.16f);
            tab1.setLetterSpacing(0.16f);
            pillTxt.setLetterSpacing(0.12f);
        }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), d = Theme.dp(1);
            c.drawColor(0xFF07070A);
            c.drawRect(0, h - d, getWidth(), h, line);
            back.set(0, 0, 44 * d, h);
            Path p = new Path();
            p.moveTo(24 * d, h / 2 - 7 * d);
            p.lineTo(17 * d, h / 2);
            p.lineTo(24 * d, h / 2 + 7 * d);
            c.drawPath(p, chev);
            Theme.logo(c, 56 * d, h / 2 + 3 * d, 9 * d, lg);
            c.drawText("ESTÚDIO", 74 * d, Theme.baseline(t, h / 2), t);
            float x = 74 * d + t.measureText("ESTÚDIO") + 30 * d;
            for (int i = 0; i < tabs.length; i++) {
                Paint tp = i == tab ? tab1 : tab0;
                float w = tp.measureText(tabs[i]);
                tabR[i].set(x - 10 * d, 0, x + w + 10 * d, h);
                c.drawText(tabs[i], x, Theme.baseline(tp, h / 2), tp);
                if (i == tab) c.drawRect(x, h - 3 * d, x + w, h - d, under);
                x += w + 26 * d;
            }
            String e = "EXPORTAR  " + (project.res == 1 ? "4K" : "1080p");
            float ew = pillTxt.measureText(e) + 28 * d;
            exp.set(getWidth() - ew - 10 * d, h / 2 - 15 * d, getWidth() - 10 * d, h / 2 + 15 * d);
            c.drawRoundRect(exp, 15 * d, 15 * d, pill);
            Theme.centerText(c, e, exp.centerX(), exp.centerY(), pillTxt);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
            float x = e.getX(), y = e.getY();
            if (back.contains(x, y)) { finish(); return true; }
            if (exp.contains(x, y)) { Theme.tap(this); export(); return true; }
            for (int i = 0; i < tabR.length; i++) if (tabR[i].contains(x, y)) {
                Theme.tick(this);
                tab = i;
                if (i == TAB_PROJECT) tool = -1;
                buildPanel();
                showDrawer(i != TAB_PROJECT);
                rail.invalidate();
                invalidate();
                return true;
            }
            return true;
        }
    }

    // ── transporte ──

    private final class Transport extends View {
        private final Paint tc = Theme.mono(13, Theme.TEXT, true), tcDim = Theme.mono(11, Theme.FAINT, false);
        private final Paint btn = Theme.fill(0xFF1C1C21), btnTxt = Theme.text(10.5f, Theme.TEXT, true), ai = Theme.fill(Theme.ACCENT_SOFT);
        private final Paint aiTxt = Theme.text(10.5f, Theme.ACCENT, true), play = Theme.fill(Theme.TEXT), edge = Theme.stroke(0x22FFFFFF, 1f);
        private final String[] labels = {"+ CLIPES", "♪ MÚSICA", "✦ IA", "DIVIDIR", "↶"};
        private final RectF[] r = new RectF[labels.length];
        private final RectF playR = new RectF();

        Transport(Context c) {
            super(c);
            for (int i = 0; i < r.length; i++) r[i] = new RectF();
            btnTxt.setLetterSpacing(0.05f);
            aiTxt.setLetterSpacing(0.05f);
        }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), d = Theme.dp(1), cy = h / 2;
            playR.set(8 * d, cy - 16 * d, 40 * d, cy + 16 * d);
            c.drawCircle(playR.centerX(), cy, 16 * d, btn);
            if (player != null && player.isPlaying()) {
                c.drawRect(playR.centerX() - 5 * d, cy - 6 * d, playR.centerX() - 1.5f * d, cy + 6 * d, play);
                c.drawRect(playR.centerX() + 1.5f * d, cy - 6 * d, playR.centerX() + 5 * d, cy + 6 * d, play);
            } else {
                Path p = new Path();
                p.moveTo(playR.centerX() - 4 * d, cy - 7 * d);
                p.lineTo(playR.centerX() + 7 * d, cy);
                p.lineTo(playR.centerX() - 4 * d, cy + 7 * d);
                p.close();
                c.drawPath(p, play);
            }
            long t = player == null ? 0 : player.time();
            c.drawText(Theme.timecode(t / 1000, project.fps), 50 * d, Theme.baseline(tc, cy - 6 * d), tc);
            c.drawText("/ " + Theme.timecode(project.durationUs() / 1000, project.fps), 50 * d, Theme.baseline(tcDim, cy + 9 * d), tcDim);
            float x = getWidth() - 8 * d;
            for (int i = labels.length - 1; i >= 0; i--) {
                Paint tp = i == 2 ? aiTxt : btnTxt;
                float w = Math.max(30 * d, tp.measureText(labels[i]) + 18 * d);
                r[i].set(x - w, cy - 14 * d, x, cy + 14 * d);
                if (r[i].left < 150 * d) { r[i].setEmpty(); continue; }
                c.drawRoundRect(r[i], 14 * d, 14 * d, i == 2 ? ai : btn);
                c.drawRoundRect(r[i], 14 * d, 14 * d, edge);
                Theme.centerText(c, labels[i], r[i].centerX(), cy, tp);
                x -= w + 5 * d;
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
            float x = e.getX(), y = e.getY();
            if (x < 140 * Theme.dp(1)) { Theme.tap(this); player.toggle(); invalidate(); return true; }
            for (int i = 0; i < r.length; i++) {
                if (!r[i].contains(x, y)) continue;
                Theme.tap(this);
                switch (i) {
                    case 0: pickClips(); break;
                    case 1: pickMusic(); break;
                    case 2: openTool(T_AI); break;
                    case 3: split(); break;
                    case 4: undo(); break;
                }
                return true;
            }
            return true;
        }
    }

    // ── ocupado (exportando, revelando, montando) ──

    private final class Busy extends View {
        String msg = "";
        float f;
        private final Paint bg = Theme.fill(0xD9000000), t = Theme.text(14, Theme.TEXT, true), pct = Theme.mono(28, Theme.ACCENT, true);
        private final Paint track = Theme.fill(0x26FFFFFF), bar = Theme.fill(Theme.ACCENT), c2 = Theme.text(11, Theme.DIM, true);
        private final Paint lg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cancelR = new RectF();

        Busy(Context c) { super(c); t.setLetterSpacing(0.14f); c2.setLetterSpacing(0.14f); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), d = Theme.dp(1);
            c.drawRect(0, 0, w, h, bg);
            Theme.logo(c, w / 2, h / 2 - 70 * d, 16 * d, lg);
            Theme.centerText(c, msg.toUpperCase(Locale.ROOT), w / 2, h / 2 - 22 * d, t);
            Theme.centerText(c, Math.round(f * 100) + "%", w / 2, h / 2 + 14 * d, pct);
            float bw = Math.min(w * 0.5f, 420 * d);
            c.drawRoundRect(w / 2 - bw / 2, h / 2 + 40 * d, w / 2 + bw / 2, h / 2 + 44 * d, 2 * d, 2 * d, track);
            c.drawRoundRect(w / 2 - bw / 2, h / 2 + 40 * d, w / 2 - bw / 2 + bw * Math.max(0, Math.min(1, f)), h / 2 + 44 * d, 2 * d, 2 * d, bar);
            cancelR.set(w / 2 - 60 * d, h / 2 + 62 * d, w / 2 + 60 * d, h / 2 + 92 * d);
            Theme.centerText(c, cancel ? "CANCELANDO…" : "CANCELAR", cancelR.centerX(), cancelR.centerY(), c2);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP && cancelR.contains(e.getX(), e.getY())) { cancel = true; AutoEdit.cancel = true; invalidate(); }
            return true;
        }
    }

    private static final class Notice extends View {
        private String msg;
        private final Paint bg = Theme.fill(0xE6000000), p = Theme.text(11.5f, Theme.TEXT, true);
        private final RectF r = new RectF();
        private final Handler h = new Handler(Looper.getMainLooper());
        private final Runnable hide = () -> { msg = null; invalidate(); };

        Notice(Context c) { super(c); }

        void show(String m) {
            msg = m;
            h.removeCallbacks(hide);
            h.postDelayed(hide, 2800);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            if (msg == null) return;
            float d = Theme.dp(1), w = Math.min(getWidth() - 16 * d, p.measureText(msg) + 32 * d);
            r.set(getWidth() / 2f - w / 2, getHeight() / 2f - 15 * d, getWidth() / 2f + w / 2, getHeight() / 2f + 15 * d);
            c.drawRoundRect(r, 15 * d, 15 * d, bg);
            Theme.centerText(c, msg, r.centerX(), r.centerY(), p);
        }
    }
}
