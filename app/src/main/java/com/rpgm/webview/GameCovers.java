package com.rpgm.webview;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Gambar sampul tiap game (dari gambar judul game), disimpan lokal supaya launcher cepat. */
final class GameCovers {
    private static final int MAX_W = 1280;

    private GameCovers() {
    }

    static File file(Context ctx, String id) {
        File d = new File(ctx.getFilesDir(), "covers");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return new File(d, id + ".jpg");
    }

    static void delete(Context ctx, String id) {
        //noinspection ResultOfMethodCallIgnored
        file(ctx, id).delete();
    }

    static JSONObject readSystem(GameSource s) {
        try (InputStream in = s.open("/data/System.json")) {
            if (in == null) return null;
            String txt = new String(readAll(in), StandardCharsets.UTF_8);
            if (txt.startsWith("﻿")) txt = txt.substring(1);
            return new JSONObject(txt);
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > 12_000_000) break;
        }
        return bos.toByteArray();
    }

    private static byte[] readImg(GameSource s, String rel) {
        try (InputStream in = s.open(rel)) {
            return in == null ? null : readAll(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstPng(GameSource s, String dir) {
        String[] names = s.list(dir);
        if (names == null) return null;
        java.util.Arrays.sort(names);
        for (String n : names) if (n.toLowerCase(Locale.ROOT).endsWith(".png")) return dir + "/" + n;
        return null;
    }

    /** Buat sampul bila belum ada. Urutan: title1Name, PNG pertama titles1, icon. True bila ada sampul. */
    static boolean ensure(Context ctx, GameStore.Game g, GameSource s) {
        File f = file(ctx, g.id);
        if (f.isFile() && f.length() > 0) return true;
        byte[] data = null;
        JSONObject sys = readSystem(s);
        if (sys != null) {
            String t = sys.optString("title1Name", "");
            if (!t.isEmpty()) data = readImg(s, "/img/titles1/" + t + ".png");
        }
        if (data == null) {
            String p = firstPng(s, "/img/titles1");
            if (p != null) data = readImg(s, p);
        }
        if (data == null) data = readImg(s, "/icon/icon.png");
        if (data == null) return false;
        Bitmap bm = decode(data, MAX_W);
        if (bm == null) return false;
        try (FileOutputStream out = new FileOutputStream(f)) {
            bm.compress(Bitmap.CompressFormat.JPEG, 86, out);
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            return false;
        } finally {
            bm.recycle();
        }
        return true;
    }

    static Bitmap decode(byte[] d, int maxW) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(d, 0, d.length, o);
            int ss = 1;
            while (o.outWidth / (ss * 2) >= maxW) ss *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = ss;
            return BitmapFactory.decodeByteArray(d, 0, d.length, o);
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    /** Muat sampul lokal dengan lebar maksimal maxW; null bila tidak ada. */
    static Bitmap load(Context ctx, String id, int maxW) {
        File f = file(ctx, id);
        if (!f.isFile()) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int ss = 1;
            while (o.outWidth / (ss * 2) >= maxW) ss *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = ss;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    /** Potongan persegi tengah, untuk ikon pintasan. */
    static Bitmap square(Bitmap src, int size) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        int side = Math.min(w, h);
        Rect from = new Rect((w - side) / 2, (h - side) / 2, (w - side) / 2 + side, (h - side) / 2 + side);
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        new Canvas(out).drawBitmap(src, from, new Rect(0, 0, size, size), null);
        return out;
    }
}
