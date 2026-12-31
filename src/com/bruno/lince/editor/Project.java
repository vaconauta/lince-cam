package com.bruno.lince.editor;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Projeto do editor: clipes com corte, look e transição, título, trilha sonora e formato de saída. Salvo em JSON. */
public final class Project {
    public static final int T_CUT = 0, T_DISSOLVE = 1, T_FADE = 2;
    public static final String[] TRANSITIONS = {"CORTE", "DISSOLVER", "FADE PRETO"};
    public static final long DISSOLVE_US = 600_000, FADE_US = 400_000;

    public static final class Clip {
        public Uri uri;
        public String name = "";
        public long durUs, inUs, outUs;
        public int rotation, w, h;
        public String look = "none";
        public float lookMix = 1f;
        public int transition = T_DISSOLVE; // transição para o PRÓXIMO clipe
        public boolean mute;
        public float volume = 1f;
        public float speed = 1f;

        public long lenUs() { return (long) ((outUs - inUs) / speed); }

        Clip copy() {
            Clip c = new Clip();
            c.uri = uri; c.name = name; c.durUs = durUs; c.inUs = inUs; c.outUs = outUs; c.rotation = rotation;
            c.w = w; c.h = h; c.look = look; c.lookMix = lookMix; c.transition = transition; c.mute = mute; c.volume = volume; c.speed = speed;
            return c;
        }
    }

    public final List<Clip> clips = new ArrayList<>();
    public String title = "", subtitle = "";
    public float titleSecs = 3f;
    public Uri music;
    public String musicName;
    public float musicVol = 0.6f;
    public long musicInUs; // de onde a trilha começa (a Montagem IA alinha a batida em t = 0)
    public boolean duck = true;
    public int res = 1; // 0 = 1080p, 1 = 4K
    public int fps = 30;
    public String grade = "none"; // look aplicado ao filme inteiro (por cima dos looks de cada clipe)

    /** Início de cada clipe na linha do tempo (dissolver sobrepõe; corte/fade não). */
    public long[] starts() {
        long[] s = new long[clips.size()];
        long t = 0;
        for (int i = 0; i < clips.size(); i++) {
            s[i] = t;
            Clip c = clips.get(i);
            long len = c.lenUs();
            long overlap = i + 1 < clips.size() && c.transition == T_DISSOLVE ? Math.min(DISSOLVE_US, Math.min(len, clips.get(i + 1).lenUs()) / 2) : 0;
            t += len - overlap;
        }
        return s;
    }

    public long durationUs() {
        if (clips.isEmpty()) return 0;
        long[] s = starts();
        int n = clips.size() - 1;
        return s[n] + clips.get(n).lenUs();
    }

    /** Clipe que cobre o instante t (o último, se houver sobreposição), ou -1. */
    public int clipAt(long t) {
        long[] s = starts();
        int found = -1;
        for (int i = 0; i < clips.size(); i++) if (t >= s[i] && t < s[i] + clips.get(i).lenUs()) found = i;
        if (found < 0 && !clips.isEmpty() && t >= durationUs()) found = clips.size() - 1;
        return found;
    }

    /** Divide o clipe i no instante t (tempo da linha). */
    public boolean split(int i, long t) {
        long[] s = starts();
        Clip c = clips.get(i);
        long local = (long) ((t - s[i]) * c.speed) + c.inUs;
        if (local - c.inUs < 300_000 || c.outUs - local < 300_000) return false;
        Clip b = c.copy();
        c.outUs = local;
        c.transition = T_CUT;
        b.inUs = local;
        clips.add(i + 1, b);
        return true;
    }

    // ── JSON ──

    public JSONObject toJson() throws Exception {
        JSONObject o = new JSONObject();
        JSONArray a = new JSONArray();
        for (Clip c : clips) {
            a.put(new JSONObject().put("uri", c.uri.toString()).put("name", c.name).put("dur", c.durUs).put("in", c.inUs).put("out", c.outUs)
                    .put("rot", c.rotation).put("w", c.w).put("h", c.h).put("look", c.look).put("mix", c.lookMix).put("tr", c.transition)
                    .put("mute", c.mute).put("vol", c.volume).put("speed", c.speed));
        }
        o.put("clips", a).put("title", title).put("subtitle", subtitle).put("titleSecs", titleSecs)
                .put("music", music == null ? "" : music.toString()).put("musicName", musicName == null ? "" : musicName)
                .put("musicVol", musicVol).put("musicIn", musicInUs).put("duck", duck).put("res", res).put("fps", fps).put("grade", grade);
        return o;
    }

    public static Project fromJson(JSONObject o) {
        Project p = new Project();
        JSONArray a = o.optJSONArray("clips");
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject j = a.optJSONObject(i);
            Clip c = new Clip();
            c.uri = Uri.parse(j.optString("uri"));
            c.name = j.optString("name");
            c.durUs = j.optLong("dur"); c.inUs = j.optLong("in"); c.outUs = j.optLong("out");
            c.rotation = j.optInt("rot"); c.w = j.optInt("w"); c.h = j.optInt("h");
            c.look = j.optString("look", "none"); c.lookMix = (float) j.optDouble("mix", 1);
            c.transition = j.optInt("tr", T_DISSOLVE); c.mute = j.optBoolean("mute"); c.volume = (float) j.optDouble("vol", 1);
            c.speed = (float) j.optDouble("speed", 1);
            p.clips.add(c);
        }
        p.title = o.optString("title"); p.subtitle = o.optString("subtitle");
        p.titleSecs = (float) o.optDouble("titleSecs", 3);
        String m = o.optString("music");
        p.music = m.isEmpty() ? null : Uri.parse(m);
        p.musicName = o.optString("musicName");
        p.musicVol = (float) o.optDouble("musicVol", 0.6);
        p.duck = o.optBoolean("duck", true);
        p.musicInUs = o.optLong("musicIn");
        p.res = o.optInt("res", 1); p.fps = o.optInt("fps", 30);
        p.grade = o.optString("grade", "none");
        return p;
    }

    /** Cópia independente (a prévia e a exportação trabalham numa cópia, nunca no projeto em edição). */
    public Project copy() {
        try { return fromJson(toJson()); } catch (Exception e) { return new Project(); }
    }

    public void save(Context c) {
        try (FileOutputStream f = new FileOutputStream(new File(c.getFilesDir(), "project.json"))) {
            f.write(toJson().toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    public static Project load(Context c) {
        File f = new File(c.getFilesDir(), "project.json");
        if (!f.exists()) return new Project();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int n = in.read(b);
            return fromJson(new JSONObject(new String(b, 0, Math.max(0, n), StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return new Project();
        }
    }
}
