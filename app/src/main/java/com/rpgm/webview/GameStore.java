package com.rpgm.webview;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Daftar game yang sudah ditambahkan (disimpan di SharedPreferences "games"). */
final class GameStore {

    static final class Game {
        String id;       // "g" + hex, dipakai sebagai nama host / folder data / prefs
        String uri;      // tree URI folder pilihan
        String rootDoc;  // document id akar game (folder pilihan atau subfolder www)
        String title;
        String engine;

        String host() {
            return id + ".appassets.androidplatform.net";
        }
    }

    /** Game bawaan APK (folder game/ -> assets/www), selalu di urutan pertama. */
    static final String BUNDLED_ID = "bundled";
    static final String BUNDLED_URI = "bundled://www";

    private static final String PREF = "games";
    private static final String KEY = "list";

    private GameStore() {
    }

    static String makeId(String uri, String rootDoc) {
        return "g" + String.format(Locale.ROOT, "%08x", (uri + "|" + rootDoc).hashCode());
    }

    static synchronized List<Game> load(Context ctx) {
        List<Game> out = new ArrayList<>();
        String raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]");
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Game g = new Game();
                g.id = o.getString("id");
                g.uri = o.getString("uri");
                g.rootDoc = o.getString("root");
                g.title = o.optString("title", "Game");
                g.engine = o.optString("engine", "");
                out.add(g);
            }
        } catch (JSONException ignored) {
        }
        // Game bawaan APK tidak disimpan di daftar; disisipkan tiap load
        // (judulnya boleh diubah lewat Pengaturan, tersimpan di prefs sendiri).
        if (BundledGameSource.exists(ctx)) {
            Game b = new Game();
            b.id = BUNDLED_ID;
            b.uri = BUNDLED_URI;
            b.rootDoc = "";
            b.title = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getString("bundled_title", appLabel(ctx));
            b.engine = BundledGameSource.engine(ctx);
            out.add(0, b);
        }
        return out;
    }

    private static String appLabel(Context ctx) {
        try {
            CharSequence l = ctx.getApplicationInfo().loadLabel(ctx.getPackageManager());
            if (l != null && l.length() > 0) return l.toString();
        } catch (RuntimeException ignored) {
        }
        return "Game";
    }

    static boolean isBundled(Game g) {
        return g != null && BUNDLED_ID.equals(g.id);
    }

    /** Sumber file untuk game ini: aset APK untuk game bawaan, SAF untuk folder pilihan. */
    static GameSource source(Context ctx, Game g) {
        return isBundled(g) ? new BundledGameSource(ctx)
                : new SafGameSource(ctx, android.net.Uri.parse(g.uri), g.rootDoc);
    }

    private static void save(Context ctx, List<Game> list) {
        JSONArray a = new JSONArray();
        try {
            for (Game g : list) {
                if (isBundled(g)) continue;
                JSONObject o = new JSONObject();
                o.put("id", g.id);
                o.put("uri", g.uri);
                o.put("root", g.rootDoc);
                o.put("title", g.title);
                o.put("engine", g.engine);
                a.put(o);
            }
        } catch (JSONException ignored) {
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, a.toString()).apply();
    }

    static synchronized Game find(Context ctx, String id) {
        if (id == null) return null;
        for (Game g : load(ctx)) if (g.id.equals(id)) return g;
        return null;
    }

    /** Tambah game; bila sudah ada (folder sama) diperbarui. */
    static synchronized void put(Context ctx, Game g) {
        if (isBundled(g)) {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString("bundled_title", g.title).apply();
            return;
        }
        List<Game> l = load(ctx);
        boolean found = false;
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).id.equals(g.id)) {
                l.set(i, g);
                found = true;
            }
        }
        if (!found) l.add(g);
        save(ctx, l);
    }

    static synchronized void remove(Context ctx, String id) {
        if (BUNDLED_ID.equals(id)) return;
        List<Game> l = load(ctx);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).id.equals(id)) l.remove(i);
        save(ctx, l);
    }
}
