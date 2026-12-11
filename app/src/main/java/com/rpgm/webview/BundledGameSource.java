package com.rpgm.webview;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Game bawaan APK: dibaca dari assets/www (diisi workflow dari folder game/).
 * Aset APK tidak bisa ditulis, jadi tulisan Plugin Manager disimpan sebagai
 * overlay di files/bundled-overlay dan dibaca lebih dulu daripada aset asli.
 * Path relatif selalu diawali "/" dan tidak peka huruf besar/kecil.
 */
final class BundledGameSource implements GameSource {

    static final String OVERLAY_DIR = "bundled-overlay";

    private final AssetManager assets;
    private final File overlay;
    private static Map<String, String> lowerIndex; // cache per proses, aset tidak berubah // "www/img/foo.png" huruf kecil -> path asli

    BundledGameSource(Context ctx) {
        this.assets = ctx.getApplicationContext().getAssets();
        this.overlay = new File(ctx.getApplicationContext().getFilesDir(), OVERLAY_DIR);
    }

    /** "RPG Maker MZ"/"RPG Maker MV"/"" dari file core bawaan, tanpa memindai semua aset. */
    static String engine(Context ctx) {
        android.content.res.AssetManager am = ctx.getApplicationContext().getAssets();
        try { am.open("www/js/rmmz_core.js").close(); return "RPG Maker MZ"; } catch (IOException ignored) {}
        try { am.open("www/js/rpg_core.js").close(); return "RPG Maker MV"; } catch (IOException ignored) {}
        return "";
    }

    /** true bila APK ini memang membawa game (assets/www/index.html ada). */
    static boolean exists(Context ctx) {
        try {
            ctx.getApplicationContext().getAssets().open("www/index.html").close();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private synchronized Map<String, String> index() {
        if (lowerIndex == null) {
            Map<String, String> m = new HashMap<>();
            walk("www", m);
            lowerIndex = m;
        }
        return lowerIndex;
    }

    private void walk(String dir, Map<String, String> out) {
        try {
            String[] items = assets.list(dir);
            if (items == null) return;
            for (String it : items) {
                String p = dir + "/" + it;
                String[] sub = assets.list(p);
                if (sub != null && sub.length > 0) walk(p, out);
                else out.put(p.toLowerCase(Locale.ROOT), p);
            }
        } catch (IOException ignored) {
        }
    }

    /** Path aset nyata untuk rel, atau null bila bukan file. */
    private String assetPath(String rel) {
        String ap = "www" + (rel == null || rel.equals("/") ? "" : rel);
        return index().get(ap.toLowerCase(Locale.ROOT));
    }

    /** File overlay untuk rel (belum tentu ada); null bila rel mencoba keluar folder. */
    private File overlayFile(String rel) {
        if (rel == null) return null;
        File f = new File(overlay, rel.startsWith("/") ? rel.substring(1) : rel);
        try {
            String base = overlay.getCanonicalPath();
            String path = f.getCanonicalPath();
            return (path.equals(base) || path.startsWith(base + File.separator)) ? f : null;
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public InputStream open(String rel) throws IOException {
        File f = overlayFile(rel);
        if (f != null && f.isFile()) return new FileInputStream(f);
        String ap = assetPath(rel);
        return ap == null ? null : assets.open(ap);
    }

    @Override
    public long length(String rel) {
        File f = overlayFile(rel);
        if (f != null && f.isFile()) return f.length();
        String ap = assetPath(rel);
        if (ap == null) return -1;
        try (InputStream in = assets.open(ap)) {
            return in.available();
        } catch (IOException e) {
            return -1;
        }
    }

    @Override
    public String[] list(String rel) {
        String dir = "www" + (rel == null || rel.equals("/") ? "" : rel);
        String pre = dir.toLowerCase(Locale.ROOT) + "/";
        // nama huruf kecil -> nama asli, supaya overlay dan aset tidak dobel
        Map<String, String> names = new TreeMap<>();
        boolean found = rel == null || rel.equals("/");
        for (String real : index().values()) {
            if (!real.toLowerCase(Locale.ROOT).startsWith(pre)) continue;
            found = true;
            String rest = real.substring(pre.length());
            int i = rest.indexOf('/');
            String name = i < 0 ? rest : rest.substring(0, i);
            names.put(name.toLowerCase(Locale.ROOT), name);
        }
        File f = overlayFile(rel);
        if (f != null && f.isDirectory()) {
            found = true;
            String[] kids = f.list();
            if (kids != null) for (String k : kids) names.put(k.toLowerCase(Locale.ROOT), k);
        }
        return found ? names.values().toArray(new String[0]) : null;
    }

    @Override
    public void write(String rel, byte[] bytes) throws IOException {
        File f = overlayFile(rel);
        if (f == null) throw new IOException("path tidak valid: " + rel);
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("gagal membuat folder overlay");
        }
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(bytes);
        }
    }

    @Override
    public boolean create(String dirRel, String fileName, String mime, byte[] bytes) throws IOException {
        if (list(dirRel) == null) return false;
        write((dirRel.equals("/") ? "" : dirRel) + "/" + fileName, bytes);
        return true;
    }
}
