package com.bruno.lince.gl;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Biblioteca de LUTs do usuário: arquivos .cube copiados para a pasta privada do app. */
public final class LutStore {
    public static final String PREFIX = "u:";
    private static final int MAX = 40;
    private LutStore() {}

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "luts");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static List<String> list(Context c) {
        List<String> out = new ArrayList<>();
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) if (f.getName().endsWith(".cube")) out.add(f.getName().substring(0, f.getName().length() - 5));
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    public static Lut load(Context c, String name) throws IOException {
        try (InputStream in = new FileInputStream(new File(dir(c), name + ".cube"))) {
            return Lut.parseCube(in);
        }
    }

    /** Copia um .cube escolhido pelo usuário, validando antes. Retorna o nome salvo. */
    public static String importUri(Context c, Uri u) throws IOException {
        if (list(c).size() >= MAX) throw new IOException("limite de " + MAX + " LUTs · apague uma para importar outra");
        String name = "LUT";
        try (Cursor cu = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cu != null && cu.moveToFirst()) name = cu.getString(0);
        } catch (Exception ignored) { }
        if (name.toLowerCase().endsWith(".cube")) name = name.substring(0, name.length() - 5);
        name = name.replaceAll("[^A-Za-z0-9 _\\-.]", "_").trim();
        if (name.isEmpty()) name = "LUT";
        if (name.length() > 40) name = name.substring(0, 40);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = c.getContentResolver().openInputStream(u)) {
            if (in == null) throw new IOException("não foi possível ler o arquivo");
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) {
                bo.write(buf, 0, r);
                if (bo.size() > 25_000_000) throw new IOException("arquivo grande demais");
            }
        }
        byte[] data = bo.toByteArray();
        Lut.parseCube(new ByteArrayInputStream(data)); // valida; lança se inválido
        try (FileOutputStream fo = new FileOutputStream(new File(dir(c), name + ".cube"))) {
            fo.write(data);
        }
        return name;
    }

    public static boolean delete(Context c, String name) {
        return new File(dir(c), name + ".cube").delete();
    }
}
