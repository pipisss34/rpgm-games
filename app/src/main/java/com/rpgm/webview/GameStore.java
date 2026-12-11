package com.rpgm.webview;

import android.content.Context;

/**
 * Template porting satu game: game-nya bawaan APK di assets/www, disuntik atau
 * diganti lewat MT Manager. Tidak ada launcher / daftar game / tambah folder;
 * fitur RPGM Player yang dipakai adalah fitur di dalam game (autowrap, splash,
 * terjemahan + lebar teks, Plugin Manager, edit tata letak tombol, cheat, log).
 */
final class GameStore {

    static final class Game {
        String id = "bundled";
        String title = "Game";
        String engine = "";

        /** Host lama rpgm-games, dipertahankan supaya save port lama tidak hilang. */
        String host() {
            return "appassets.androidplatform.net";
        }
    }

    private GameStore() {
    }

    /** Game bawaan APK, atau null bila assets/www/index.html tidak ada. */
    static Game bundled(Context ctx) {
        if (!BundledGameSource.exists(ctx)) return null;
        Game g = new Game();
        try {
            CharSequence l = ctx.getApplicationInfo().loadLabel(ctx.getPackageManager());
            if (l != null && l.length() > 0) g.title = l.toString();
        } catch (RuntimeException ignored) {
        }
        g.engine = BundledGameSource.engine(ctx);
        return g;
    }

    static Game find(Context ctx, String id) {
        return bundled(ctx);
    }

    static boolean isBundled(Game g) {
        return g != null;
    }

    static GameSource source(Context ctx, Game g) {
        return new BundledGameSource(ctx);
    }
}
