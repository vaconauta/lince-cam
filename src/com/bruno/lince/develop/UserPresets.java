package com.bruno.lince.develop;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Presets criados no Estúdio ("MEUS"). Guardados em JSON; ids "m:<n>". */
public final class UserPresets {
    public static final String CAT = "MEUS";
    private static final String KEY = "list";

    private UserPresets() {}

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("presets", Context.MODE_PRIVATE); }

    public static List<Presets.Look> list(Context c) {
        List<Presets.Look> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Presets.Look(o.getString("id"), o.getString("name"), CAT, "seu preset", Develop.fromJson(o.getJSONObject("dev"))));
            }
        } catch (Exception ignored) { }
        return out;
    }

    public static String save(Context c, String name, Develop d) {
        try {
            JSONArray a = new JSONArray(sp(c).getString(KEY, "[]"));
            String id = "m:" + System.currentTimeMillis();
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name.trim().toUpperCase());
            o.put("dev", d.toJson());
            JSONArray b = new JSONArray();
            b.put(o);
            for (int i = 0; i < a.length(); i++) b.put(a.get(i));
            sp(c).edit().putString(KEY, b.toString()).apply();
            return id;
        } catch (Exception e) {
            return null;
        }
    }

    public static void delete(Context c, String id) {
        try {
            JSONArray a = new JSONArray(sp(c).getString(KEY, "[]"));
            JSONArray b = new JSONArray();
            for (int i = 0; i < a.length(); i++) if (!id.equals(a.getJSONObject(i).getString("id"))) b.put(a.get(i));
            sp(c).edit().putString(KEY, b.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Embutidos + do usuário (os do usuário primeiro). */
    public static List<Presets.Look> all(Context c) {
        List<Presets.Look> l = new ArrayList<>(list(c));
        l.addAll(Presets.builtin());
        return l;
    }

    public static Presets.Look find(Context c, String id) {
        if (id != null && id.startsWith("m:")) {
            for (Presets.Look k : list(c)) if (k.id.equals(id)) return k;
            return null;
        }
        return Presets.find(id);
    }
}
