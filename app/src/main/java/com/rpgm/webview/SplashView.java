package com.rpgm.webview;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Splash bergaya RPG yang digambar lewat kode (tanpa file font/gambar):
 * 3 baris teks pixel + loading bar bersegmen dengan persentase.
 * Baris URL bisa diketuk untuk membuka situs.
 *
 * Bar mengikuti pemuatan aset sebenarnya (permintaan file yang sudah selesai dibanding yang sudah
 * dimulai) sampai maksimal 90%, lalu menjadi 100% setelah game memberi tanda siap (setReady).
 */
final class SplashView extends View {
    static final String LINK = "https://cakmanarsip.pages.dev";
    private static final String L1 = "DOWNLOAD GAME LAINNYA HANYA DI";
    private static final String L2 = "ARSIPCAKMAN";
    private static final String L3 = "URL: CAKMANARSIP.PAGES.DEV ATAU BISA KLIK DISINI";

    /** Font pixel 5x7, tiap glyph 35 karakter (baris demi baris), '#' = piksel menyala. */
    private static final String CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:.%-/ ";
    private static final String[] GL = {
        ".###.#...##...#######...##...##...#",
        "####.#...##...#####.#...##...#####.",
        ".###.#...##....#....#....#...#.###.",
        "####.#...##...##...##...##...#####.",
        "######....#....####.#....#....#####",
        "######....#....####.#....#....#....",
        ".###.#...##....#.####...##...#.###.",
        "#...##...##...#######...##...##...#",
        ".###...#....#....#....#....#...###.",
        "..###...#....#....#....#.#..#..##..",
        "#...##..#.#.#..##...#.#..#..#.#...#",
        "#....#....#....#....#....#....#####",
        "#...###.###.#.##.#.##...##...##...#",
        "#...###..##.#.##..###...##...##...#",
        ".###.#...##...##...##...##...#.###.",
        "####.#...##...#####.#....#....#....",
        ".###.#...##...##...##.#.##..#..##.#",
        "####.#...##...#####.#.#..#..#.#...#",
        ".#####....#.....###.....#....#####.",
        "#####..#....#....#....#....#....#..",
        "#...##...##...##...##...##...#.###.",
        "#...##...##...##...##...#.#.#...#..",
        "#...##...##...##.#.##.#.###.###...#",
        "#...##...#.#.#...#...#.#.#...##...#",
        "#...##...#.#.#...#....#....#....#..",
        "#####....#...#...#...#...#....#####",
        ".###.#...##..###.#.###..##...#.###.",
        "..#...##....#....#....#....#...###.",
        ".###.#...#....#...#...#...#...#####",
        ".###.#...#....#..##.....##...#.###.",
        "...#...##..#.#.#..#.#####...#....#.",
        "######....####.....#....##...#.###.",
        "..##..#...#....####.#...##...#.###.",
        "#####....#...#...#...#....#....#...",
        ".###.#...##...#.###.#...##...#.###.",
        ".###.#...##...#.####....#...#..##..",
        ".......#....#.........#....#.......",
        "..........................##...##..",
        "##..###..#...#...#...#...#..###..##",
        "................###................",
        "....#....#...#...#...#...#....#....",
        "..................................."
    };

    private final long t0;
    private final long minMs;
    private final AtomicInteger started = new AtomicInteger();
    private final AtomicInteger done = new AtomicInteger();
    private volatile boolean ready;
    private Runnable onFull;
    private boolean fired;
    private float shown;
    private long last;
    private final Paint p = new Paint();
    private final Rect link = new Rect();

    SplashView(Context c, long minShowMs) {
        super(c);
        t0 = SystemClock.uptimeMillis();
        minMs = Math.max(0, minShowMs);
        setClickable(true); // telan sentuhan selama splash tampil
    }

    /** Dipanggil dari thread mana pun saat sebuah file aset mulai/selesai dikirim ke WebView. */
    void assetStarted() { started.incrementAndGet(); }

    void assetDone() { done.incrementAndGet(); }

    /** Game sudah siap: bar menuju 100% lalu splash ditutup lewat callback. */
    void setReady() { ready = true; }

    void setOnFull(Runnable r) { onFull = r; }

    private void fill(Canvas c, int x, int y, int w, int h, int color) {
        p.setColor(color);
        c.drawRect(x, y, x + w, y + h, p);
    }

    private static int cells(String s) {
        return s.length() * 6 - 1;
    }

    private void text(Canvas c, String s, int x, int y, int sc, int top, int bot, int shadow, int sh) {
        for (int pass = 0; pass < 2; pass++) {
            int ox = pass == 0 ? sh : 0;
            int oy = pass == 0 ? sh : 0;
            for (int i = 0; i < s.length(); i++) {
                int gi = CHARS.indexOf(s.charAt(i));
                if (gi < 0) continue;
                String g = GL[gi];
                for (int r = 0; r < 7; r++) {
                    int col = pass == 0 ? shadow : (r < 3 ? top : bot);
                    for (int k = 0; k < 5; k++) {
                        if (g.charAt(r * 5 + k) == '#') {
                            fill(c, x + ox + (i * 6 + k) * sc, y + oy + r * sc, sc, sc, col);
                        }
                    }
                }
            }
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) return;
        final long now = SystemClock.uptimeMillis();

        // target: 0..90% mengikuti aset yang selesai dimuat, 100% saat game siap.
        // Waktu berjalan ikut dihitung supaya bar tetap bergerak walau request
        // pertama (indeks/cache folder raksasa) belum selesai.
        final boolean rd = ready;
        final float assetRatio = Math.min(1f, done.get() / (float) (started.get() + 10));
        final float timeRatio = Math.min(1f, (now - t0) / 180000f);
        final float target = rd ? 1f : 0.9f * Math.max(assetRatio, timeRatio);
        final long dt = last == 0 ? 16 : Math.min(100, now - last);
        last = now;
        if (target > shown) {
            float k = 1f - (float) Math.exp(-dt / (rd ? 120f : 350f));
            shown += (target - shown) * k;
            if (rd) shown = Math.min(1f, shown + dt / 1500f);
        }
        if (rd && shown >= 0.995f) shown = 1f;
        final float f = shown;
        if (shown >= 1f && !fired && now - t0 >= minMs) {
            fired = true;
            final Runnable r = onFull;
            if (r != null) post(r);
        }

        final int bg = 0xFF05061A;
        c.drawColor(bg);

        // ukuran: u = skala teks kecil, st = skala judul, sp = skala persen
        int u = (int) (0.88f * w / cells(L3));
        u = Math.max(2, Math.min(u, h / 80));
        int st = (int) (0.62f * w / cells(L2));
        st = Math.max(u * 2, Math.min(st, (int) (0.26f * h / 7)));
        int sp = Math.max(u, u * 3 / 2);

        final int h1 = 7 * u, g1 = 4 * u;
        final int h2 = 7 * st, g2 = 5 * u;
        final int h3 = 9 * u, g3 = 9 * u;
        final int hb = 8 * u, g4 = 3 * u;
        final int h4 = 7 * sp;
        final int total = h1 + g1 + h2 + g2 + h3 + g3 + hb + g4 + h4;
        final int pad = 7 * u;
        final int y0 = Math.max(pad, (h - total) / 2);

        // bintang kecil berkedip di latar
        long tw = now / 350;
        int seed = 12345;
        for (int i = 0; i < 40; i++) {
            seed = seed * 1103515245 + 12345;
            int sx = ((seed >>> 8) & 0xFFFF) % w;
            seed = seed * 1103515245 + 12345;
            int sy = ((seed >>> 8) & 0xFFFF) % h;
            boolean on = ((tw + i) % 3) != 0;
            fill(c, sx, sy, Math.max(2, u / 2), Math.max(2, u / 2), on ? 0xFF3A4A9A : 0xFF1A2260);
        }

        // jendela ala RPG
        final int px0 = (int) (0.04f * w), px1 = (int) (0.96f * w);
        final int py0 = y0 - pad, py1 = y0 + total + pad;
        fill(c, px0, py0, px1 - px0, py1 - py0, 0xFFFFFFFF);
        fill(c, px0 + u, py0 + u, px1 - px0 - 2 * u, py1 - py0 - 2 * u, 0xFF8FA0FF);
        p.setShader(new LinearGradient(0, py0, 0, py1, 0xFF1E2FB0, 0xFF0A1260, Shader.TileMode.CLAMP));
        c.drawRect(px0 + 2 * u, py0 + 2 * u, px1 - 2 * u, py1 - 2 * u, p);
        p.setShader(null);
        // sudut membulat ala piksel
        fill(c, px0, py0, u, u, bg);
        fill(c, px1 - u, py0, u, u, bg);
        fill(c, px0, py1 - u, u, u, bg);
        fill(c, px1 - u, py1 - u, u, u, bg);

        int y = y0;
        // baris 1 (kecil, atas)
        int w1 = cells(L1) * u;
        text(c, L1, (w - w1) / 2, y, u, 0xFFD6DDFF, 0xFFA9B6F5, 0xFF0A1050, Math.max(1, u / 3));
        y += h1 + g1;

        // baris 2 (besar, tengah)
        int w2 = cells(L2) * st;
        text(c, L2, (w - w2) / 2, y, st, 0xFFFFF08A, 0xFFFFB81C, 0xFF5A2E00, Math.max(u, st / 5));
        y += h2 + g2;

        // baris 3 (kecil, URL, bisa diklik)
        int w3 = cells(L3) * u;
        int x3 = (w - w3) / 2;
        text(c, L3, x3, y, u, 0xFFB5F6FF, 0xFF5EDFFF, 0xFF0A1050, Math.max(1, u / 3));
        fill(c, x3, y + 8 * u, w3, Math.max(1, u / 2), 0xFF5EDFFF);
        link.set(x3 - 3 * u, y - 4 * u, x3 + w3 + 3 * u, y + 11 * u);
        y += h3 + g3;

        // loading bar bersegmen
        int bw = (int) (0.56f * w);
        int bx = (w - bw) / 2;
        fill(c, bx, y, bw, hb, 0xFFFFFFFF);
        fill(c, bx + u, y + u, bw - 2 * u, hb - 2 * u, 0xFF05071A);
        int pitch = 4 * u;
        int area = bw - 4 * u;
        int n = Math.max(1, (area + u) / pitch);
        int drawnW = n * pitch - u;
        int sx0 = bx + (bw - drawnW) / 2;
        int filled = Math.round(f * n);
        int segH = hb - 4 * u;
        for (int i = 0; i < filled; i++) {
            int sx = sx0 + i * pitch;
            fill(c, sx, y + 2 * u, 3 * u, segH, 0xFF1FA838);
            fill(c, sx, y + 2 * u, 3 * u, segH * 2 / 5, 0xFF8CFF7A);
        }
        y += hb + g4;

        // persentase
        String pct = (f >= 1f ? 100 : (int) (f * 100)) + "%";
        int wp = cells(pct) * sp;
        text(c, pct, (w - wp) / 2, y, sp, 0xFFFFFFFF, 0xFFD6DDFF, 0xFF0A1050, Math.max(1, sp / 4));

        postInvalidateOnAnimation();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_UP && link.contains((int) e.getX(), (int) e.getY())) {
            try {
                getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(LINK)));
            } catch (Exception ignored) {
                // tidak ada browser: abaikan
            }
            return true;
        }
        return super.onTouchEvent(e);
    }
}
