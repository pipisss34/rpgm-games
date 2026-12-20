package com.rpgm.webview;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Game bawaan APK: dibaca dari assets/www (diisi workflow dari folder game/,
 * atau disuntik lewat MT Manager).
 *
 * Indeks file dibangun sekali dari central directory ZIP APK. Cara lama
 * memanggil AssetManager.list() untuk setiap file/folder; pada game dengan
 * belasan ribu picture itu membuat loading pertama sangat lama dan bar
 * splash tidak bergerak. Dengan indeks ini open/length/list/isDirectory
 * semuanya lookup map.
 *
 * Aset APK tidak bisa ditulis, jadi tulisan Plugin Manager disimpan sebagai
 * overlay di files/bundled-overlay dan dibaca lebih dulu daripada aset asli.
 * Path relatif selalu diawali "/" dan tidak peka huruf besar/kecil.
 */
final class BundledGameSource implements GameSource {

    static final String OVERLAY_DIR = "bundled-overlay";

    private final Context appContext;
    private final AssetManager assets;
    private final File overlay;
    private static Index cachedIndex; // cache per proses, aset APK tidak berubah
    private static final Object INDEX_LOCK = new Object();

    BundledGameSource(Context ctx) {
        this.appContext = ctx.getApplicationContext();
        this.assets = appContext.getAssets();
        this.overlay = new File(appContext.getFilesDir(), OVERLAY_DIR);
    }

    /** Satu file di indeks: path aset asli, ukuran, dan CRC dari ZIP APK. */
    static final class Entry {
        final String path;
        final long size;
        final long crc;

        Entry(String path, long size, long crc) {
            this.path = path;
            this.size = size;
            this.crc = crc;
        }
    }

    /** Indeks assets/www: file, folder, dan anak tiap folder (case-insensitive). */
    static final class Index {
        private final Map<String, Entry> files = new HashMap<>();
        private final Set<String> dirs = new HashSet<>();
        private final Map<String, Map<String, String>> children = new HashMap<>();

        Index() {
            dirs.add("www");
            children.put("www", new TreeMap<>());
        }

        private static String lower(String s) {
            return s.toLowerCase(Locale.ROOT);
        }

        private void ensureDir(String dir) {
            if (dir == null || dir.isEmpty()) return;
            String[] parts = dir.split("/");
            String cur = "";
            for (String part : parts) {
                if (part.isEmpty()) continue;
                String parent = cur;
                cur = cur.isEmpty() ? part : cur + "/" + part;
                dirs.add(lower(cur));
                if (!children.containsKey(lower(cur))) {
                    children.put(lower(cur), new TreeMap<>());
                }
                if (!parent.isEmpty()) {
                    Map<String, String> kids = children.get(lower(parent));
                    if (kids != null) kids.put(lower(part), part);
                }
            }
        }

        void addDirectory(String assetPath) {
            if (assetPath == null) return;
            String p = assetPath.replaceAll("/+$", "");
            if (p.equals("www") || p.startsWith("www/")) ensureDir(p);
        }

        void add(String assetPath, long size, long crc) {
            if (assetPath == null || !assetPath.startsWith("www/")) return;
            int slash = assetPath.lastIndexOf('/');
            String dir = slash < 0 ? "www" : assetPath.substring(0, slash);
            String name = slash < 0 ? assetPath : assetPath.substring(slash + 1);
            if (name.isEmpty()) {
                addDirectory(assetPath);
                return;
            }
            ensureDir(dir);
            Map<String, String> kids = children.get(lower(dir));
            if (kids != null) kids.put(lower(name), name);
            files.put(lower(assetPath), new Entry(assetPath, size, crc));
        }

        private static String key(String rel) {
            if (rel == null || rel.equals("/")) return "www";
            return lower("www" + (rel.startsWith("/") ? rel : "/" + rel));
        }

        Entry file(String rel) {
            return files.get(key(rel));
        }

        boolean isDirectory(String rel) {
            return dirs.contains(key(rel));
        }

        String[] list(String rel) {
            String k = key(rel);
            if (!dirs.contains(k)) return null;
            Map<String, String> kids = children.get(k);
            if (kids == null || kids.isEmpty()) return new String[0];
            return kids.values().toArray(new String[0]);
        }

        int fileCount() {
            return files.size();
        }
    }

    /** "RPG Maker MZ"/"RPG Maker MV"/"" dari file core bawaan, tanpa memindai semua aset. */
    static String engine(Context ctx) {
        AssetManager am = ctx.getApplicationContext().getAssets();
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

    private Index index() {
        Index idx = cachedIndex;
        if (idx != null) return idx;
        synchronized (INDEX_LOCK) {
            if (cachedIndex == null) {
                Index built = new Index();
                buildFromApkZip(built);
                if (built.fileCount() == 0) walkAssets("www", built);
                cachedIndex = built;
            }
            return cachedIndex;
        }
    }

    @Override
    public void prewarm() {
        index();
    }

    /** Baca central directory APK (dan split APK) sekali jalan, tanpa membuka isi file. */
    private void buildFromApkZip(Index idx) {
        ApplicationInfo ai = appContext.getApplicationInfo();
        List<String> apks = new ArrayList<>();
        if (ai.sourceDir != null) apks.add(ai.sourceDir);
        if (ai.splitSourceDirs != null) {
            for (String s : ai.splitSourceDirs) if (s != null) apks.add(s);
        }
        for (String apk : apks) {
            try (ZipFile zip = new ZipFile(apk)) {
                Enumeration<? extends ZipEntry> en = zip.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String name = e.getName();
                    if (!name.startsWith("assets/www/")) continue;
                    String assetPath = name.substring("assets/".length());
                    if (e.isDirectory()) idx.addDirectory(assetPath);
                    else idx.add(assetPath, e.getSize(), e.getCrc());
                }
            } catch (IOException | RuntimeException ignored) {
                // APK tidak terbaca sebagai ZIP: fallback walkAssets di index()
            }
        }
    }

    /** Fallback langka bila indeks ZIP kosong: telusuri AssetManager. */
    private void walkAssets(String dir, Index idx) {
        try {
            String[] items = assets.list(dir);
            if (items == null) return;
            for (String it : items) {
                String p = dir + "/" + it;
                String[] sub = assets.list(p);
                if (sub != null && sub.length > 0) {
                    idx.addDirectory(p);
                    walkAssets(p, idx);
                } else {
                    long size = -1;
                    try (InputStream in = assets.open(p)) {
                        size = in.available();
                    } catch (IOException ignored) {
                        idx.addDirectory(p);
                        continue;
                    }
                    idx.add(p, size, 0);
                }
            }
        } catch (IOException ignored) {
        }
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
        Entry e = index().file(rel);
        return e == null ? null : assets.open(e.path, AssetManager.ACCESS_RANDOM);
    }

    @Override
    public long length(String rel) {
        File f = overlayFile(rel);
        if (f != null && f.isFile()) return f.length();
        Entry e = index().file(rel);
        return e == null ? -1 : e.size;
    }

    @Override
    public boolean isDirectory(String rel) {
        File f = overlayFile(rel);
        if (f != null && f.isDirectory()) return true;
        return index().isDirectory(rel);
    }

    @Override
    public String version(String rel, boolean fresh) {
        File f = overlayFile(rel);
        if (f != null && f.isFile()) return f.length() + "-" + f.lastModified();
        Entry e = index().file(rel);
        return e == null ? null : e.size + "-" + e.crc;
    }

    @Override
    public String[] list(String rel) {
        String[] base = index().list(rel);
        File f = overlayFile(rel);
        boolean overlayDir = f != null && f.isDirectory();
        if (base == null && !overlayDir) return null;
        // nama huruf kecil -> nama asli, supaya overlay dan aset tidak dobel
        Map<String, String> names = new TreeMap<>();
        if (base != null) {
            for (String n : base) names.put(n.toLowerCase(Locale.ROOT), n);
        }
        if (overlayDir) {
            String[] kids = f.list();
            if (kids != null) for (String k : kids) names.put(k.toLowerCase(Locale.ROOT), k);
        }
        return names.values().toArray(new String[0]);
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
        if (!isDirectory(dirRel)) return false;
        write((dirRel.equals("/") ? "" : dirRel) + "/" + fileName, bytes);
        return true;
    }
}
