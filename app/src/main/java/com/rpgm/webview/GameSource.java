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

    /** Tulis ulang isi file yang sudah ada (dipakai Plugin Manager). */
    void write(String rel, byte[] bytes) throws IOException;

    /**
     * Buat file baru di folder yang sudah ada; false bila folder tidak ada
     * atau pembuatan gagal. Dipakai Plugin Manager (backup .bak, plugin baru).
     */
    boolean create(String dirRel, String fileName, String mime, byte[] bytes) throws IOException;
}
