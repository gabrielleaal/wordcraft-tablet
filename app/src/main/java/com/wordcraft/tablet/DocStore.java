package com.wordcraft.tablet;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Where documents live: the app's own folder ("Meus documentos", item 1) and documents elsewhere
 * on the tablet that the user opened or saved through the Android file picker (item 2), kept in
 * a "recent" list with a persisted permission so they can be reopened from the home screen.
 */
final class DocStore {
    /** Largest document read into memory (WordCraft itself refuses more than 512 MiB). */
    static final long MAX_BYTES = 256L << 20;

    private static final String PREFS = "docstore";
    private static final String KEY_RECENTS = "recents";
    private static final int MAX_RECENTS = 30;

    /** A document shown on the home screen. Exactly one of {@code file} and {@code uri} is set. */
    static final class Doc {
        final String name;
        final long modified;
        final File file;
        final Uri uri;

        Doc(String name, long modified, File file, Uri uri) {
            this.name = name;
            this.modified = modified;
            this.file = file;
            this.uri = uri;
        }

        boolean isInternal() {
            return file != null;
        }
    }

    private DocStore() {}

    /** The app's own documents folder (removed if the app is uninstalled). */
    static File folder(Context context) {
        File dir = new File(context.getFilesDir(), "Documentos");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    /** Documents in the app's folder, then the recent ones from elsewhere, newest first. */
    static List<Doc> list(Context context) {
        List<Doc> docs = new ArrayList<>();
        File[] files = folder(context).listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && !f.getName().startsWith(".")) {
                    docs.add(new Doc(f.getName(), f.lastModified(), f, null));
                }
            }
        }
        for (JSONObject r : recents(context)) {
            try {
                docs.add(new Doc(r.getString("name"), r.optLong("time"), null, Uri.parse(r.getString("uri"))));
            } catch (JSONException ignored) {
                // A damaged entry is skipped.
            }
        }
        Collections.sort(docs, (a, b) -> Long.compare(b.modified, a.modified));
        return docs;
    }

    /** A file name that is safe inside the app's folder. */
    static String cleanName(String name) {
        String n = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (n.startsWith(".")) {
            n = n.substring(1);
        }
        if (n.isEmpty()) {
            n = "Documento.docx";
        }
        if (n.length() > 120) {
            n = n.substring(n.length() - 120);
        }
        return n;
    }

    /** A name in the app's folder: {@code name} itself, or "name (2).ext" when that is taken. */
    static File freeFile(Context context, String name) {
        String clean = cleanName(name);
        File dir = folder(context);
        File f = new File(dir, clean);
        if (!f.exists()) {
            return f;
        }
        int dot = clean.lastIndexOf('.');
        String base = dot > 0 ? clean.substring(0, dot) : clean;
        String ext = dot > 0 ? clean.substring(dot) : "";
        for (int i = 2; i < 1000; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) {
                return f;
            }
        }
        return new File(dir, base + " (" + System.currentTimeMillis() + ")" + ext);
    }

    /** Writes the whole file, through a temporary file so a failed write never leaves half a document. */
    static void writeFile(File target, byte[] bytes) throws IOException {
        File tmp = new File(target.getParentFile(), "." + target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            if (!tmp.renameTo(target)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                throw new IOException("não foi possível gravar " + target.getName());
            }
        }
    }

    /** Overwrites a document elsewhere on the tablet. Throws when the app may not write there. */
    static void writeUri(Context context, Uri uri, byte[] bytes) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        try (OutputStream out = resolver.openOutputStream(uri, "wt")) {
            if (out == null) {
                throw new IOException("sem acesso de escrita");
            }
            out.write(bytes);
        } catch (SecurityException | IllegalArgumentException e) {
            throw new IOException("sem acesso de escrita", e);
        }
    }

    static byte[] readFile(File file) throws IOException {
        if (file.length() > MAX_BYTES) {
            throw new IOException("documento grande demais");
        }
        try (InputStream in = new java.io.FileInputStream(file)) {
            return readAll(in);
        }
    }

    static byte[] readUri(Context context, Uri uri) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("não foi possível abrir");
            }
            return readAll(in);
        } catch (SecurityException e) {
            throw new IOException("sem permissão para abrir este arquivo", e);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        long total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > MAX_BYTES) {
                throw new IOException("documento grande demais");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** The name a content URI shows (Files, Drive, WhatsApp...), or a fallback. */
    static String displayName(Context context, Uri uri) {
        String name = null;
        try (Cursor c = context.getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                name = c.getString(0);
            }
        } catch (RuntimeException ignored) {
            // Some providers refuse queries; fall back to the path.
        }
        if (name == null || name.trim().isEmpty()) {
            name = uri.getLastPathSegment();
        }
        return cleanName(name);
    }

    /** Keeps access to a picked document across restarts, when the provider allows it. */
    static boolean keepAccess(Context context, Uri uri) {
        try {
            context.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            return true;
        } catch (SecurityException e) {
            try {
                context.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                return true;
            } catch (SecurityException e2) {
                return false;
            }
        }
    }

    /** Adds or refreshes a document from elsewhere in the recent list. */
    static void remember(Context context, Uri uri, String name) {
        List<JSONObject> list = recents(context);
        String key = uri.toString();
        List<JSONObject> kept = new ArrayList<>();
        try {
            JSONObject entry = new JSONObject();
            entry.put("uri", key);
            entry.put("name", name);
            entry.put("time", System.currentTimeMillis());
            kept.add(entry);
        } catch (JSONException e) {
            return;
        }
        for (JSONObject r : list) {
            if (!key.equals(r.optString("uri")) && kept.size() < MAX_RECENTS) {
                kept.add(r);
            }
        }
        save(context, kept);
    }

    /** Removes a document from the recent list (the file itself is untouched). */
    static void forget(Context context, Uri uri) {
        List<JSONObject> kept = new ArrayList<>();
        for (JSONObject r : recents(context)) {
            if (!uri.toString().equals(r.optString("uri"))) {
                kept.add(r);
            }
        }
        save(context, kept);
        try {
            context.getContentResolver().releasePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Nothing was kept.
        }
    }

    private static List<JSONObject> recents(Context context) {
        List<JSONObject> out = new ArrayList<>();
        String raw = prefs(context).getString(KEY_RECENTS, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o != null && o.has("uri") && o.has("name")) {
                    out.add(o);
                }
            }
        } catch (JSONException ignored) {
            // A damaged list starts over.
        }
        return out;
    }

    private static void save(Context context, List<JSONObject> list) {
        JSONArray array = new JSONArray();
        for (JSONObject o : list) {
            array.put(o);
        }
        prefs(context).edit().putString(KEY_RECENTS, array.toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** A MIME type for a document name, for the Android save picker. */
    static String mimeFor(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (n.endsWith(".doc")) return "application/msword";
        if (n.endsWith(".odt")) return "application/vnd.oasis.opendocument.text";
        if (n.endsWith(".rtf")) return "application/rtf";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html";
        if (n.endsWith(".md")) return "text/markdown";
        if (n.endsWith(".tex")) return "application/x-tex";
        if (n.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }
}
