package com.bruno.lince;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Arquivos na galeria: Filmes/LinceCam e Imagens/LinceCam (sem permissão de armazenamento). */
public final class MediaSaver {
    public static final String FOLDER = "LinceCam";
    /** Volume de saída (interno ou USB/SD via MediaStore.getContentUri(volume)). */
    public static volatile String VOLUME = MediaStore.VOLUME_EXTERNAL_PRIMARY;
    private MediaSaver() {}

    public static String name(String ext) {
        return "LINCE_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date()) + "." + ext;
    }

    public static Uri insert(Context c, String name, String mime, boolean video) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, (video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/" + FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri col = video ? MediaStore.Video.Media.getContentUri(VOLUME)
                : MediaStore.Images.Media.getContentUri(VOLUME);
        try {
            Uri u = c.getContentResolver().insert(col, v);
            if (u != null) return u;
        } catch (Exception ignored) { }
        if (!VOLUME.equals(MediaStore.VOLUME_EXTERNAL_PRIMARY)) {
            // volume escolhido recusou (permissão/montagem): cai para o interno
            try {
                Uri prim = video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                return c.getContentResolver().insert(prim, v);
            } catch (Exception ignored) { }
        }
        return null;
    }

    public static void publish(Context c, Uri u) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        try { c.getContentResolver().update(u, v, null, null); } catch (Exception ignored) { }
    }

    public static void delete(Context c, Uri u) {
        try { c.getContentResolver().delete(u, null, null); } catch (Exception ignored) { }
    }

    public static Uri saveBytes(Context c, String name, String mime, byte[] data) {
        Uri u = insert(c, name, mime, false);
        if (u == null) return null;
        try (OutputStream os = c.getContentResolver().openOutputStream(u)) {
            os.write(data);
        } catch (Exception e) {
            delete(c, u);
            return null;
        }
        publish(c, u);
        return u;
    }

    /** Último arquivo do app (foto ou vídeo), para a miniatura. Retorna {uri, mime} ou null. */
    public static Object[] latest(Context c) {
        Object[] best = null;
        long bestDate = -1;
        Uri[] cols = {MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)};
        ContentResolver cr = c.getContentResolver();
        for (Uri col : cols) {
            String[] proj = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.MIME_TYPE};
            String sel = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?";
            try (Cursor cu = cr.query(col, proj, sel, new String[]{"%" + FOLDER + "%"}, MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
                if (cu != null && cu.moveToFirst()) {
                    long d = cu.getLong(1);
                    if (d > bestDate) {
                        bestDate = d;
                        best = new Object[]{ContentUris.withAppendedId(col, cu.getLong(0)), cu.getString(2)};
                    }
                }
            } catch (Exception ignored) { }
        }
        return best;
    }
}
