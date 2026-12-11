package com.rpgm.webview;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plugin Manager (dibuka dari menu di dalam game).
 *
 * Membaca js/plugins.js game bawaan APK, menampilkan daftar plugin dengan
 * Switch on/off, mengedit isi file plugin, dan menambah plugin baru.
 * Aset APK tidak bisa ditulis, jadi semua tulisan masuk overlay di
 * penyimpanan app (BundledGameSource) dan dibaca lebih dulu. Sebelum
 * tulis pertama kali,
 * isi lama disalin ke file .bak di folder yang sama; backup yang sudah
 * ada tidak pernah ditimpa. Perubahan plugin berlaku saat game dibuka
 * ulang, karena plugins.js dibaca game saat boot.
 */
final class PluginManagerDialog {

    private static final String PLUGINS_JS = "/js/plugins.js";
    private static final String PLUGINS_DIR = "/js/plugins";
    private static final String MIME_JS = "text/javascript";
    /** File plugin yang lebih besar dari ini tidak dibuka di editor (EditText). */
    private static final int MAX_EDIT_BYTES = 200 * 1024;

    private static final Pattern ENTRY = Pattern.compile(
            "\\{\\s*\"name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*,\\s*\"status\"\\s*:\\s*(true|false)",
            Pattern.DOTALL);
    private static final Pattern DESC = Pattern.compile(
            "\"description\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    private static final String TEMPLATE =
            "/*:\n" +
            " * @plugindesc Plugin baru (dibuat dari Plugin Manager)\n" +
            " * @author Player\n" +
            " *\n" +
            " * @help\n" +
            " * Tulis kode plugin di sini.\n" +
            " */\n" +
            "(function () {\n" +
            "    'use strict';\n" +
            "})();\n";

    private PluginManagerDialog() {
    }

    /** Satu entri di js/plugins.js, beserta posisi token status di teks asli. */
    private static final class Plugin {
        String name;
        boolean status;
        String desc;
        int statusStart;
        int statusEnd;
    }

    private static int dp(Activity a, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()));
    }

    private static TextView head(Activity a, String t) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextColor(Color.rgb(255, 216, 102));
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        v.setPadding(dp(a, 8), dp(a, 14), 0, dp(a, 2));
        return v;
    }

    private static byte[] readBytes(GameSource src, String rel) {
        try (InputStream in = src.open(rel)) {
            if (in == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String parentDir(String rel) {
        int s = rel.lastIndexOf('/');
        return s <= 0 ? "/" : rel.substring(0, s);
    }

    private static String fileName(String rel) {
        int s = rel.lastIndexOf('/');
        return s < 0 ? rel : rel.substring(s + 1);
    }

    private static String unescape(String s) {
        return s.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static List<Plugin> parse(String raw) {
        List<Plugin> out = new ArrayList<>();
        Matcher m = ENTRY.matcher(raw);
        while (m.find()) {
            Plugin p = new Plugin();
            p.name = unescape(m.group(1));
            p.status = Boolean.parseBoolean(m.group(2));
            p.statusStart = m.start(2);
            p.statusEnd = m.end(2);
            Matcher d = DESC.matcher(raw);
            int from = m.end();
            int to = Math.min(raw.length(), from + 400);
            if (d.find(from) && d.start() < to) p.desc = unescape(d.group(1));
            else p.desc = "";
            out.add(p);
        }
        return out;
    }

    /** Salin isi lama ke <file>.bak bila backup belum ada. Backup lama dipertahankan. */
    private static boolean backupIfNeeded(GameSource src, String rel, byte[] oldBytes) {
        if (oldBytes == null) return false;
        try {
            if (src.length(rel + ".bak") >= 0) return true;
            return src.create(parentDir(rel), fileName(rel) + ".bak", MIME_JS, oldBytes);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Folder game ini ditambahkan sebelum beta-11, saat pemilih folder belum
     * meminta izin tulis — jadi semua tulis (backup .bak, plugins.js, file
     * plugin baru) ditolak Android. Tawarkan pilih ulang folder yang sama
     * untuk menambah izin tulis; game tidak dihapus, data simpanan aman.
     */
    private static void showPermissionDialog(Activity a) {
        new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Izin tulis belum ada")
                .setMessage("Folder game ini ditambahkan sebelum izin tulis ada, jadi Plugin Manager "
                        + "tidak bisa menyimpan (backup plugins.js.bak gagal dibuat). Pilih ulang "
                        + "folder game yang sama untuk memberi izin tulis. Game tidak dihapus "
                        + "dari daftar dan data simpanan tidak hilang.")
                .setPositiveButton("Pilih ulang folder", (d, w) -> {
                    if (a instanceof MainActivity) {
                        ((MainActivity) a).requestWritePermission();
                    } else {
                        Toast.makeText(a, "Buka game ini lalu pilih ulang folder dari Plugin Manager",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Nanti", null)
                .show();
    }

    /** Tulis plugins.js dari teks asli + status terbaru tiap plugin. */
    private static boolean savePluginsJs(Activity a, GameSource src, String raw, List<Plugin> plugins) {
        StringBuilder sb = new StringBuilder(raw);
        for (int i = plugins.size() - 1; i >= 0; i--) {
            Plugin p = plugins.get(i);
            sb.replace(p.statusStart, p.statusEnd, p.status ? "true" : "false");
        }
        byte[] oldBytes = raw.getBytes(StandardCharsets.UTF_8);
        if (!backupIfNeeded(src, PLUGINS_JS, oldBytes)) {
            showPermissionDialog(a);
            return false;
        }
        try {
            src.write(PLUGINS_JS, sb.toString().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException | RuntimeException e) {
            Toast.makeText(a, "Gagal menyimpan plugins.js: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private static String pluginFileRel(String name) {
        return PLUGINS_DIR + "/" + (name.endsWith(".js") ? name : name + ".js");
    }

    static void show(Activity a, GameSource src) {
        byte[] rawBytes = readBytes(src, PLUGINS_JS);
        if (rawBytes == null) {
            Toast.makeText(a, "File js/plugins.js tidak ditemukan di game ini", Toast.LENGTH_LONG).show();
            return;
        }
        String raw = new String(rawBytes, StandardCharsets.UTF_8);
        List<Plugin> plugins = parse(raw);
        final boolean[] dirty = {false};

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 18), dp(a, 8), dp(a, 18), dp(a, 8));
        box.addView(head(a, "PLUGIN GAME INI (" + plugins.size() + ")"));
        if (plugins.isEmpty()) {
            TextView v = new TextView(a);
            v.setText("Tidak ada plugin di game ini.");
            v.setTextColor(Color.WHITE);
            v.setPadding(dp(a, 8), dp(a, 6), dp(a, 8), dp(a, 6));
            box.addView(v);
        }
        for (Plugin p : plugins) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(a, 4), 0, dp(a, 4));

            LinearLayout txt = new LinearLayout(a);
            txt.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            txt.setLayoutParams(lp);
            TextView name = new TextView(a);
            name.setText(p.name);
            name.setTextColor(Color.WHITE);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            txt.addView(name);
            if (p.desc != null && !p.desc.isEmpty()) {
                TextView desc = new TextView(a);
                desc.setText(p.desc);
                desc.setTextColor(Color.argb(170, 255, 255, 255));
                desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                txt.addView(desc);
            }
            row.addView(txt);

            Switch sw = new Switch(a);
            sw.setChecked(p.status);
            sw.setOnCheckedChangeListener((b, on) -> {
                p.status = on;
                dirty[0] = true;
            });
            row.addView(sw);

            Button edit = new Button(a);
            edit.setAllCaps(false);
            edit.setText("Edit");
            edit.setOnClickListener(v -> showEditor(a, src, p));
            row.addView(edit);

            box.addView(row);
        }
        TextView tip = new TextView(a);
        tip.setText("Perubahan berlaku saat game dibuka ulang (Muat ulang game di menu, atau keluar lalu masuk lagi). Backup pertama disimpan sebagai *.bak di folder yang sama.");
        tip.setTextColor(Color.argb(170, 255, 255, 255));
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tip.setPadding(dp(a, 8), dp(a, 10), dp(a, 8), 0);
        box.addView(tip);

        ScrollView sv = new ScrollView(a);
        sv.addView(box);
        new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Plugin Manager")
                .setView(sv)
                .setPositiveButton("Simpan", (d, w) -> {
                    if (!dirty[0]) return;
                    if (savePluginsJs(a, src, raw, plugins)) {
                        Toast.makeText(a, "Plugin disimpan. Berlaku saat game dibuka ulang.", Toast.LENGTH_LONG).show();
                    }
                })
                .setNeutralButton("Tambah plugin", (d, w) -> showAddDialog(a, src, raw, plugins))
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showEditor(Activity a, GameSource src, Plugin p) {
        String rel = pluginFileRel(p.name);
        byte[] oldBytes = readBytes(src, rel);
        if (oldBytes == null) {
            Toast.makeText(a, "File plugin tidak ditemukan: " + rel, Toast.LENGTH_LONG).show();
            return;
        }
        if (oldBytes.length > MAX_EDIT_BYTES) {
            Toast.makeText(a, "File terlalu besar untuk diedit (>200 KB)", Toast.LENGTH_LONG).show();
            return;
        }
        EditText ed = new EditText(a);
        ed.setText(new String(oldBytes, StandardCharsets.UTF_8));
        ed.setTextColor(Color.WHITE);
        ed.setTypeface(Typeface.MONOSPACE);
        ed.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        ed.setSingleLine(false);
        ed.setGravity(Gravity.TOP);
        ed.setHorizontallyScrolling(false);
        ed.setMinHeight(dp(a, 300));
        ScrollView sv = new ScrollView(a);
        sv.addView(ed);
        new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Edit: " + p.name)
                .setView(sv)
                .setPositiveButton("Simpan", (d, w) -> {
                    if (!backupIfNeeded(src, rel, oldBytes)) {
                        showPermissionDialog(a);
                        return;
                    }
                    try {
                        src.write(rel, ed.getText().toString().getBytes(StandardCharsets.UTF_8));
                        Toast.makeText(a, "Plugin disimpan. Berlaku saat game dibuka ulang.", Toast.LENGTH_LONG).show();
                    } catch (IOException | RuntimeException e) {
                        Toast.makeText(a, "Gagal menyimpan plugin: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static void showAddDialog(Activity a, GameSource src, String raw, List<Plugin> plugins) {
        EditText ed = new EditText(a);
        ed.setSingleLine();
        ed.setHint("Nama plugin (tanpa .js), contoh: AutoWordWrapMZ");
        ed.setTextColor(Color.WHITE);
        new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Tambah plugin")
                .setView(ed)
                .setPositiveButton("Buat", (d, w) -> {
                    String input = ed.getText().toString().trim();
                    if (input.endsWith(".js")) input = input.substring(0, input.length() - 3);
                    if (!input.matches("[A-Za-z0-9_][A-Za-z0-9_.\\-]*") || input.contains("..")) {
                        Toast.makeText(a, "Nama plugin tidak valid (huruf, angka, _, ., -)", Toast.LENGTH_LONG).show();
                        return;
                    }
                    for (Plugin p : plugins) {
                        if (p.name.equals(input) || p.name.equals(input + ".js")) {
                            Toast.makeText(a, "Plugin sudah ada: " + input, Toast.LENGTH_LONG).show();
                            return;
                        }
                    }
                    if (src.list(PLUGINS_DIR) == null) {
                        Toast.makeText(a, "Folder js/plugins tidak ditemukan di game ini", Toast.LENGTH_LONG).show();
                        return;
                    }
                    String fileName = input + ".js";
                    try {
                        if (!src.create(PLUGINS_DIR, fileName, MIME_JS,
                                TEMPLATE.getBytes(StandardCharsets.UTF_8))) {
                            showPermissionDialog(a);
                            return;
                        }
                    } catch (IOException | RuntimeException e) {
                        showPermissionDialog(a);
                        return;
                    }
                    // Daftarkan di plugins.js (status aktif) — backup dulu.
                    int open = raw.indexOf('[');
                    int close = raw.lastIndexOf(']');
                    if (open < 0 || close < 0 || close <= open) {
                        Toast.makeText(a, "File plugin dibuat, tapi plugins.js tidak bisa dibaca untuk didaftarkan", Toast.LENGTH_LONG).show();
                        show(a, src);
                        return;
                    }
                    String inside = raw.substring(open + 1, close).trim();
                    String entry = "{\"name\":\"" + escape(input) + "\",\"status\":true,\"description\":\"\",\"parameters\":{}}";
                    String updated = raw.substring(0, close) + (inside.isEmpty() ? entry : ",\n" + entry) + raw.substring(close);
                    if (!backupIfNeeded(src, PLUGINS_JS, raw.getBytes(StandardCharsets.UTF_8))) {
                        Toast.makeText(a, "File plugin dibuat, tapi backup plugins.js.bak gagal dibuat", Toast.LENGTH_LONG).show();
                        show(a, src);
                        return;
                    }
                    try {
                        src.write(PLUGINS_JS, updated.getBytes(StandardCharsets.UTF_8));
                        Toast.makeText(a, "Plugin " + input + " dibuat. Berlaku saat game dibuka ulang.", Toast.LENGTH_LONG).show();
                    } catch (IOException | RuntimeException e) {
                        Toast.makeText(a, "File plugin dibuat, tapi gagal mendaftar di plugins.js: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                    show(a, src);
                })
                .setNegativeButton("Batal", null)
                .show();
    }
}
