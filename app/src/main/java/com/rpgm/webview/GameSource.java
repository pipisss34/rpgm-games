package com.rpgm.webview;

import java.io.IOException;
import java.io.InputStream;

/** Sumber file game. Path relatif selalu diawali "/" dan TIDAK peka huruf besar/kecil. */
interface GameSource {
    /** Buka file; null bila tidak ada / bukan file. */
    InputStream open(String rel) throws IOException;

    /** Ukuran file, -1 bila tidak ada / bukan file. */
    long length(String rel);

    /** Daftar nama anak (nama asli) bila folder, null bila bukan folder. */
    String[] list(String rel);

    /** true bila rel folder. Harus murah: jangan mendaftar isi folder besar. */
    default boolean isDirectory(String rel) {
        return list(rel) != null;
    }

    /**
     * Token versi untuk ETag, atau null bila tidak diketahui.
     * fresh=true boleh memeriksa metadata terbaru (dipakai saat revalidasi cache).
     */
    default String version(String rel, boolean fresh) {
        long n = length(rel);
        return n < 0 ? null : Long.toString(n);
    }

    /** Siapkan indeks/cache di background sebelum file pertama diminta. */
    default void prewarm() {
    }

    /** Tulis ulang isi file yang sudah ada (dipakai Plugin Manager). */
    void write(String rel, byte[] bytes) throws IOException;

    /**
     * Buat file baru di folder yang sudah ada; false bila folder tidak ada
     * atau pembuatan gagal. Dipakai Plugin Manager (backup .bak, plugin baru).
     */
    boolean create(String dirRel, String fileName, String mime, byte[] bytes) throws IOException;
}
