package com.rpgm.webview;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Membaca game langsung dari folder yang dipilih pengguna (Storage Access Framework). */
final class SafGameSource implements GameSource {

    private static final class Ent {
        String name;
        String docId;
        boolean dir;
        long size;
    }

    private final ContentResolver cr;
    private final Uri tree;
    private final String rootDoc;
    private final Map<String, Map<String, Ent>> cache = new HashMap<>();

    SafGameSource(Context ctx, Uri tree, String rootDocId) {
        this.cr = ctx.getApplicationContext().getContentResolver();
        this.tree = tree;
        this.rootDoc = rootDocId;
    }

    String rootDocId() {
        return rootDoc;
    }

    /**
     * Cari akar game dari folder pilihan: folder itu sendiri atau subfolder "www" yang berisi index.html.
     * Null bila tidak ketemu.
     */
    static SafGameSource probe(Context ctx, Uri tree) {
        try {
            String top = DocumentsContract.getTreeDocumentId(tree);
            SafGameSource s = new SafGameSource(ctx, tree, top);
            if (s.length("/index.html") >= 0) return s;
            Ent w = s.resolve("/www");
            if (w != null && w.dir) {
                SafGameSource s2 = new SafGameSource(ctx, tree, w.docId);
                if (s2.length("/index.html") >= 0) return s2;
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    private synchronized Map<String, Ent> children(String docId) {
        Map<String, Ent> m = cache.get(docId);
        if (m != null) return m;
        m = new HashMap<>();
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        String[] cols = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
        };
        try (Cursor c = cr.query(kids, cols, null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    Ent e = new Ent();
                    e.docId = c.getString(0);
                    e.name = c.getString(1);
                    e.dir = DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2));
                    e.size = c.isNull(3) ? 0 : c.getLong(3);
                    if (e.name == null) continue;
                    String k = e.name.toLowerCase(Locale.ROOT);
                    if (!m.containsKey(k)) m.put(k, e);
                }
            }
        } catch (RuntimeException ignored) {
            // izin dicabut / folder hilang: anggap kosong
        }
        cache.put(docId, m);
        return m;
    }

    private Ent resolve(String rel) {
        Ent cur = new Ent();
        cur.docId = rootDoc;
        cur.dir = true;
        if (rel == null) return null;
        for (String seg : rel.split("/")) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (!cur.dir) return null;
            Ent next = children(cur.docId).get(seg.toLowerCase(Locale.ROOT));
            if (next == null) return null;
            cur = next;
        }
        return cur;
    }

    @Override
    public InputStream open(String rel) throws IOException {
        Ent e = resolve(rel);
        if (e == null || e.dir) return null;
        InputStream in = cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, e.docId));
        if (in == null) throw new FileNotFoundException(rel);
        return in;
    }

    @Override
    public long length(String rel) {
        Ent e = resolve(rel);
        return (e == null || e.dir) ? -1 : e.size;
    }

    @Override
    public String[] list(String rel) {
        Ent e = resolve(rel);
        if (e == null || !e.dir) return null;
        Map<String, Ent> m = children(e.docId);
        String[] out = new String[m.size()];
        int i = 0;
        for (Ent x : m.values()) out[i++] = x.name;
        return out;
    }

    @Override
    public void write(String rel, byte[] bytes) throws IOException {
        Ent e = resolve(rel);
        if (e == null || e.dir) throw new FileNotFoundException(rel);
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, e.docId);
        try (OutputStream out = cr.openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Tidak bisa menulis " + rel);
            out.write(bytes);
        }
        // Ukuran file bisa berubah: buang cache daftar folder supaya
        // length()/list() berikutnya membaca keadaan terbaru.
        cache.clear();
    }

    @Override
    public boolean create(String dirRel, String fileName, String mime, byte[] bytes) throws IOException {
        Ent dir = resolve(dirRel);
        if (dir == null || !dir.dir) return false;
        Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, dir.docId);
        Uri created = DocumentsContract.createDocument(cr, parentUri, mime, fileName);
        if (created == null) return false;
        try (OutputStream out = cr.openOutputStream(created, "wt")) {
            if (out == null) return false;
            out.write(bytes);
        }
        cache.clear();
        return true;
    }

    /** Gambar kecil ikon game (icon/icon.png) bila ada. */
    byte[] readSmall(String rel, int maxBytes) {
        try (InputStream in = open(rel)) {
            if (in == null) return null;
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > maxBytes) return null;
            }
            return bos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }
}
