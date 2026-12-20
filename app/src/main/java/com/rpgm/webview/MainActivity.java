package com.rpgm.webview;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.nio.charset.StandardCharsets;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

public class MainActivity extends Activity implements VirtualPad.Listener {

    // ================= Konfigurasi =================
    public static final String EXTRA_GAME_ID = "gameId";
    /** Awalan path internal (dipakai kode lama); dipetakan ke akar folder game oleh GameSource. */
    private static final String ASSET_ROOT = "www";
    /** Lama splash tampil (ms), lalu fade-out. */
    private static final long SPLASH_MIN_MS = 1500;
    // Batas pengaman splash: jauh lebih lama dari loading game berat, supaya
    // splash tidak hilang duluan lalu layar hitam lama sebelum title siap.
    private static final long SPLASH_MAX_MS = 300000;
    /** true = bisa di-inspect lewat chrome://inspect (USB). */
    private static final boolean DEBUG_WEBVIEW = false;
    private static final int MAX_LOG = 40;
    /** Minta ulang izin tulis folder game (dipakai Plugin Manager). */
    private static final int REQ_REGRANT = 1001;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> errorLog = new ArrayDeque<>();
    private FrameLayout rootView;
    private SharedPreferences prefs;
    private boolean tyrano;
    private boolean nodeShim;
    private WebView webView;
    private VirtualPad pad;
    private SplashView splash;
    private boolean splashGone;
    private int mouseButtons;
    private long mouseDownTime;

    /** Game yang sedang dimainkan: host unik per game (localStorage/IndexedDB terpisah). */
    private GameStore.Game game;
    private GameSource src;
    private String host;
    private String startUrl;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        game = GameStore.find(this, getIntent().getStringExtra(EXTRA_GAME_ID));
        if (game == null) {
            Toast.makeText(this, "Game bawaan tidak ditemukan di assets/www", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        host = game.host();
        startUrl = "https://" + host + "/index.html";
        src = GameStore.source(this, game);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("pad", MODE_PRIVATE);
        tyrano = "tyrano".equalsIgnoreCase(getString(R.string.pad_profile).trim());
        nodeShim = !"false".equalsIgnoreCase(getString(R.string.node_shim).trim());
        if (tyrano && prefs.getBoolean("portrait", false)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        }

        rootView = new FrameLayout(this);
        rootView.setBackgroundColor(Color.BLACK);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.BLACK);
        rootView.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        pad = new VirtualPad(this, prefs, this, tyrano);
        rootView.addView(pad, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        splash = new SplashView(this, SPLASH_MIN_MS);
        splash.setOnFull(this::hideSplash);
        splash.setBackgroundColor(Color.BLACK);
        rootView.addView(splash, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(rootView);
        applyImmersive();
        setupWebView();
        // Bangun indeks/cache folder di background selagi WebView mulai:
        // request pertama tidak lagi menunggu pemindaian folder raksasa.
        final GameSource prewarmSrc = src;
        new Thread(prewarmSrc::prewarm, "game-prewarm").start();
        webView.loadUrl(startUrl);
        ui.postDelayed(this::hideSplash, SPLASH_MAX_MS);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        if (DEBUG_WEBVIEW) WebView.setWebContentsDebuggingEnabled(true);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(false);
        s.setLoadWithOverviewMode(false);
        s.setTextZoom(100);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setLongClickable(false);
        webView.setOnLongClickListener(v -> true);
        webView.setHapticFeedbackEnabled(false);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);

        if (nodeShim) webView.addJavascriptInterface(new FsBridge(), "AndroidFS");
        webView.addJavascriptInterface(new ImeBridge(), "AndroidIME");
        if (!tyrano) {
            trPool = Executors.newFixedThreadPool(3);
            webView.addJavascriptInterface(new TransBridge(), "AndroidTR");
        }
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    errorLog.addLast(m.message() + "  (" + m.sourceId() + ":" + m.lineNumber() + ")");
                    while (errorLog.size() > MAX_LOG) errorLog.removeFirst();
                }
                return true;
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (host.equals(r.getUrl().getHost())) return serveAsset(r);
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (host.equals(u.getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, "WebView crash, memuat ulang...", Toast.LENGTH_LONG).show();
                    recreate();
                });
                return true;
            }
        });
    }

    // ================= Asset server =================

    private static String[] audioAlts(String p) {
        String l = p.toLowerCase();
        int dot = p.lastIndexOf('.');
        if (dot < 0 || !l.contains("/audio/")) return new String[0];
        String base = p.substring(0, dot);
        if (l.endsWith(".m4a")) return new String[]{base + ".ogg", base + ".rpgmvm", base + ".rpgmvo"};
        if (l.endsWith(".ogg")) return new String[]{base + ".m4a", base + ".rpgmvo", base + ".rpgmvm"};
        return new String[0];
    }

    private WebResourceResponse serveAsset(WebResourceRequest req) {
        String path = req.getUrl().getPath();
        if (path == null || path.isEmpty() || path.equals("/")) path = "/index.html";
        if (path.contains("..")) return status(403, "Forbidden");
        String assetPath = ASSET_ROOT + path;
        if (nodeShim && path.equals("/__nodeshim.js")) return serveJs("nodeshim.js");
        if (path.equals("/__ime.js")) return serveJs("ime.js");
        if (!tyrano && path.equals("/__trans.js")) return serveJs("trans.js");
        // Auto word wrap per engine (MV/MZ) + splash: hanya untuk RPG Maker, bukan Tyrano.
        if (!tyrano && path.equals("/__autowrap.js")) return serveJs("autowrap.js");
        if (!tyrano && path.equals("/__autowrap-mv.js")) return serveJs("autowrap-mv.js");
        if (!tyrano && path.equals("/__autowrap-mz.js")) return serveJs("autowrap-mz.js");
        if (!tyrano && path.equals("/__splash.js")) return serveJs("splash.js");
        if (path.equals("/index.html")) return serveHtmlWithShim(assetPath);

        final SplashView sv = splash;
        if (sv != null) sv.assetStarted();
        // Revalidasi cache WebView: aset yang sama tidak dibaca ulang dari
        // sumbernya (penting saat pindah map memuat ulang picture/tileset).
        String ifNoneMatch = req.getRequestHeaders().get("If-None-Match");
        if (ifNoneMatch != null) {
            String etag = assetEtag(path, true);
            if (etag == null) {
                // Respons sebelumnya bisa dari fallback audio (.ogg/.rpgmvo/dll).
                for (String alt : audioAlts(path)) {
                    etag = assetEtag(alt, true);
                    if (etag != null) break;
                }
            }
            if (etag != null && etag.equals(ifNoneMatch.trim())) {
                if (sv != null) sv.assetDone();
                Map<String, String> h304 = new HashMap<>();
                h304.put("Access-Control-Allow-Origin", "*");
                h304.put("Cache-Control", "private, max-age=0, must-revalidate");
                h304.put("ETag", etag);
                return new WebResourceResponse("text/plain", "utf-8", 304, "Not Modified",
                        h304, new ByteArrayInputStream(new byte[0]));
            }
        }
        long t0 = System.currentTimeMillis();
        InputStream in = openAsset(assetPath);
        slow(path, t0);
        if (in == null) {
            // fallback audio: MV minta .m4a di mobile, game mungkin hanya punya .ogg (dan sebaliknya)
            String[] alts = audioAlts(path);
            for (String alt : alts) {
                InputStream in2 = openAsset(ASSET_ROOT + alt);
                if (in2 != null) { in = in2; path = alt; assetPath = ASSET_ROOT + alt; break; }
            }
        }
        if (in == null) {
            logMissing(path);
            if (sv != null) sv.assetDone();
            return status(404, "Not Found");
        }

        String mime = mimeOf(path);
        String enc = isText(mime) ? "utf-8" : null;
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Accept-Ranges", "bytes");
        h.put("Cache-Control", "private, max-age=0, must-revalidate");
        String etag = assetEtag(path, false);
        if (etag != null) h.put("ETag", etag);
        long contentLength = assetLength(path, in);
        if (contentLength >= 0) h.put("Content-Length", String.valueOf(contentLength));

        String range = req.getRequestHeaders().get("Range");
        if (range != null && range.startsWith("bytes=")) {
            try {
                long total = assetLength(path, in);
                if (total > 0) {
                    String spec = range.substring(6).split(",")[0].trim();
                    int dash = spec.indexOf('-');
                    String a = spec.substring(0, dash);
                    String b = spec.substring(dash + 1);
                    long start, end;
                    if (a.isEmpty()) {
                        start = Math.max(0, total - Long.parseLong(b));
                        end = total - 1;
                    } else {
                        start = Long.parseLong(a);
                        end = b.isEmpty() ? total - 1 : Math.min(Long.parseLong(b), total - 1);
                    }
                    if (start > end || start >= total) {
                        closeQuietly(in);
                        if (sv != null) sv.assetDone();
                        Map<String, String> h2 = new HashMap<>(h);
                        h2.put("Content-Range", "bytes */" + total);
                        return new WebResourceResponse("text/plain", "utf-8", 416, "Range Not Satisfiable",
                                h2, new ByteArrayInputStream(new byte[0]));
                    }
                    long remaining = start;
                    while (remaining > 0) {
                        long n = in.skip(remaining);
                        if (n <= 0) break;
                        remaining -= n;
                    }
                    if (remaining == 0) {
                        long len = end - start + 1;
                        h.put("Content-Range", "bytes " + start + "-" + end + "/" + total);
                        h.put("Content-Length", String.valueOf(len));
                        return new WebResourceResponse(mime, enc, 206, "Partial Content", h,
                                new CountingStream(new BoundedStream(in, len), sv));
                    }
                    // skip gagal: buka ulang dan kirim utuh
                    closeQuietly(in);
                    in = openAsset(assetPath);
                    if (in == null) {
                        if (sv != null) sv.assetDone();
                        return status(404, "Not Found");
                    }
                }
            } catch (Exception ignored) {
                // format Range aneh -> kirim utuh
                closeQuietly(in);
                in = openAsset(assetPath);
                if (in == null) {
                    if (sv != null) sv.assetDone();
                    return status(404, "Not Found");
                }
            }
        }
        return new WebResourceResponse(mime, enc, 200, "OK", h, new CountingStream(in, sv));
    }


    // ================= Node.js / NW.js shim =================

    private Map<String, String> plainHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Cache-Control", "no-cache");
        return h;
    }

    private WebResourceResponse serveJs(String name) {
        try {
            return new WebResourceResponse("text/javascript", "UTF-8", 200, "OK",
                    plainHeaders(), getAssets().open(name));
        } catch (IOException e) {
            return status(404, "Not Found");
        }
    }

    private WebResourceResponse serveHtmlWithShim(String assetPath) {
        InputStream in = openAsset(assetPath);
        if (in == null) return status(404, "Not Found");
        try {
            String html = new String(readAll(in), StandardCharsets.UTF_8);
            String tag = (nodeShim ? "<script src=\"/__nodeshim.js\"></script>" : "")
                    + "<script src=\"/__ime.js\"></script>"
                    // splash dimuat di <head> tapi menunggu core dulu (lihat splash.js);
                    // autowrap dimuat sebelum trans.js supaya trans.js tahu wrap
                    // Window_Message sudah ditangani plugin khusus MV/MZ.
                    + (tyrano ? "" : "<script src=\"/__splash.js\"></script>"
                    + "<script src=\"/__autowrap.js\"></script>"
                    + "<script src=\"/__trans.js\"></script>");
            Matcher m = Pattern.compile("<head(\\s[^>]*)?>", Pattern.CASE_INSENSITIVE).matcher(html);
            if (m.find()) {
                html = html.substring(0, m.end()) + tag + html.substring(m.end());
            } else {
                html = tag + html;
            }
            return new WebResourceResponse("text/html", "UTF-8", 200, "OK", plainHeaders(),
                    new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        } catch (IOException e) {
            return status(500, "Error");
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    /** Jembatan input teks untuk ime.js: dialog native dengan keyboard Android. */
    private final class ImeBridge {
        /** Dipanggil ime.js saat scene pertama game (setelah boot) sudah aktif. */
        @JavascriptInterface
        public void ready() {
            final SplashView sv = splash;
            if (sv != null) sv.setReady();
        }

        @JavascriptInterface
        public void edit(String init, int max, String hint) {
            final String start = init == null ? "" : init;
            final String title = (hint == null || hint.isEmpty()) ? "Masukkan teks" : hint;
            final int limit = max;
            runOnUiThread(() -> {
                final EditText et = new EditText(MainActivity.this);
                et.setText(start);
                et.setSelection(start.length());
                et.setSingleLine(true);
                et.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_DONE);
                if (limit > 0) et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
                final boolean[] sent = {false};
                final AlertDialog dlg = new AlertDialog.Builder(MainActivity.this)
                        .setTitle(title)
                        .setView(et)
                        .setPositiveButton("OK", (d, w) -> deliver(sent, et.getText().toString()))
                        .setNegativeButton("Batal", (d, w) -> deliver(sent, null))
                        .create();
                dlg.setOnCancelListener(d -> deliver(sent, null));
                dlg.setOnDismissListener(d -> {
                    deliver(sent, null);
                    applyImmersive();
                    webView.requestFocus();
                });
                et.setOnEditorActionListener((v, action, ev) -> {
                    if (action == EditorInfo.IME_ACTION_DONE) {
                        deliver(sent, et.getText().toString());
                        dlg.dismiss();
                        return true;
                    }
                    return false;
                });
                if (dlg.getWindow() != null) {
                    dlg.getWindow().setSoftInputMode(
                            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
                }
                dlg.show();
                et.requestFocus();
            });
        }

        private void deliver(boolean[] sent, String text) {
            if (sent[0]) return;
            sent[0] = true;
            String arg = text == null ? "null" : JSONObject.quote(text);
            webView.evaluateJavascript("window.__imeResult&&window.__imeResult(" + arg + ")", null);
        }
    }

    /** Jembatan fs untuk nodeshim.js: baca aset game, tulis ke penyimpanan app (files/nodefs). */
    private final class FsBridge {
        private File root() {
            File r = new File(getFilesDir(), "nodefs");
            r.mkdirs();
            return r;
        }

        private String clean(String p) {
            if (p == null || !p.startsWith("/") || p.contains("..")) return null;
            while (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
            return p;
        }

        private File ov(String p) {
            try {
                File r = root();
                File f = new File(r, p);
                String rc = r.getCanonicalPath();
                String fc = f.getCanonicalPath();
                if (fc.equals(rc) || fc.startsWith(rc + File.separator)) return f;
            } catch (IOException ignored) {
            }
            return null;
        }

        /** Path file game bila berupa file (tanpa peduli besar-kecil huruf), selain itu null. */
        private String assetFile(String p) {
            return src.length(p) >= 0 ? p : null;
        }


        private byte[] readBytes(String p) {
            long t0 = System.currentTimeMillis();
            try {
                return readBytes0(p);
            } finally {
                slow("fs:" + p, t0);
            }
        }

        private byte[] readBytes0(String p) {
            try {
                File f = ov(p);
                if (f != null && f.isFile()) {
                    try (FileInputStream in = new FileInputStream(f)) {
                        return readAll(in);
                    }
                }
                InputStream in = src.open(p);
                if (in != null) {
                    try {
                        return readAll(in);
                    } finally {
                        in.close();
                    }
                }
            } catch (IOException ignored) {
            }
            return null;
        }

        private boolean write(String p, byte[] data, boolean append) {
            try {
                File f = ov(p);
                if (f == null || f.isDirectory()) return false;
                File par = f.getParentFile();
                if (par != null) par.mkdirs();
                if (append && !f.exists()) {
                    byte[] old = readBytes(p);
                    if (old != null) {
                        try (FileOutputStream o = new FileOutputStream(f, false)) {
                            o.write(old);
                        }
                    }
                }
                try (FileOutputStream o = new FileOutputStream(f, append)) {
                    o.write(data);
                }
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        @JavascriptInterface
        public String stat(String p) {
            p = clean(p);
            if (p == null) return "";
            File f = ov(p);
            if (f != null && f.exists()) {
                return String.format(Locale.ROOT, "{\"t\":\"%s\",\"s\":%d,\"m\":%d}",
                        f.isDirectory() ? "d" : "f", f.length(), f.lastModified());
            }
            long size = src.length(p);
            if (size >= 0) {
                return "{\"t\":\"f\",\"s\":" + size + ",\"m\":0}";
            }
            if (p.equals("/") || src.isDirectory(p)) return "{\"t\":\"d\",\"s\":0,\"m\":0}";
            return "";
        }

        @JavascriptInterface
        public String list(String p) {
            p = clean(p);
            if (p == null) return null;
            TreeSet<String> names = new TreeSet<>();
            boolean dir = false;
            File f = ov(p);
            if (f != null && f.isDirectory()) {
                dir = true;
                String[] l = f.list();
                if (l != null) for (String n : l) names.add(n);
            }
            String[] base = src.list(p);
            if (base != null) {
                dir = true;
                for (String n : base) names.add(n);
            }
            if (!dir) return null; // nodeshim membedakan ENOENT/ENOTDIR dari stat
            JSONArray arr = new JSONArray();
            for (String n : names) arr.put(n);
            return arr.toString();
        }

        @JavascriptInterface
        public String readText(String p) {
            p = clean(p);
            byte[] b = p == null ? null : readBytes(p);
            return b == null ? null : new String(b, StandardCharsets.UTF_8);
        }

        @JavascriptInterface
        public String readB64(String p) {
            p = clean(p);
            byte[] b = p == null ? null : readBytes(p);
            return b == null ? null : Base64.encodeToString(b, Base64.NO_WRAP);
        }

        @JavascriptInterface
        public boolean writeText(String p, String text, boolean append) {
            p = clean(p);
            return p != null && text != null && write(p, text.getBytes(StandardCharsets.UTF_8), append);
        }

        @JavascriptInterface
        public boolean writeB64(String p, String b64, boolean append) {
            p = clean(p);
            if (p == null || b64 == null) return false;
            try {
                return write(p, Base64.decode(b64, Base64.DEFAULT), append);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

        @JavascriptInterface
        public boolean mkdir(String p) {
            p = clean(p);
            File f = p == null ? null : ov(p);
            return f != null && (f.isDirectory() || f.mkdirs());
        }

        private boolean delete(File f) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) delete(k);
            return f.delete();
        }

        @JavascriptInterface
        public boolean remove(String p) {
            p = clean(p);
            File f = p == null || p.equals("/") ? null : ov(p);
            return f != null && f.exists() && delete(f);
        }

        @JavascriptInterface
        public boolean rename(String a, String b) {
            a = clean(a);
            b = clean(b);
            if (a == null || b == null) return false;
            File fa = ov(a);
            File fb = ov(b);
            if (fa == null || fb == null) return false;
            File par = fb.getParentFile();
            if (par != null) par.mkdirs();
            if (fa.exists()) return fa.renameTo(fb);
            byte[] data = readBytes(a);
            return data != null && write(b, data, false);
        }

        @JavascriptInterface
        public void quit() {
            runOnUiThread(() -> finish());
        }

        @JavascriptInterface
        public void openUrl(String url) {
            if (url == null) return;
            final Uri u = Uri.parse(url);
            String sc = u.getScheme();
            if (!"http".equalsIgnoreCase(sc) && !"https".equalsIgnoreCase(sc)) return;
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (RuntimeException ignored) {
                }
            });
        }
    }

    /** assetPath berbentuk "www/xxx" (kode lama); dipetakan ke path relatif di folder game. */
    private InputStream openAsset(String assetPath) {
        String rel = assetPath.startsWith(ASSET_ROOT) ? assetPath.substring(ASSET_ROOT.length()) : "/" + assetPath;
        if (rel.isEmpty()) rel = "/";
        try {
            return src.open(rel);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** ETag aset untuk cache WebView, atau null bila versi tidak diketahui. */
    private String assetEtag(String path, boolean fresh) {
        try {
            String v = src.version(path, fresh);
            return v == null ? null : "\"" + v + "\"";
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Ukuran aset yang sedang dibuka; stream yang baru dibuka paling akurat. */
    private long assetLength(String path, InputStream in) {
        try {
            int avail = in.available();
            if (avail > 0) return avail;
        } catch (IOException | RuntimeException ignored) {
        }
        long n = src.length(path);
        return n >= 0 ? n : -1;
    }

    private final Set<String> slowLogged = new HashSet<>();

    /** Catat pembacaan file yang lambat (>1,2 dtk) ke Log error JS: bantu melacak game yang macet. */
    private void slow(String what, long t0) {
        long ms = System.currentTimeMillis() - t0;
        if (ms < 1200) return;
        synchronized (slowLogged) {
            if (slowLogged.size() > 40 || !slowLogged.add(what)) return;
        }
        final String js = "console.error(" + JSONObject.quote("[lambat] " + what + " " + ms + "ms") + ")";
        runOnUiThread(() -> {
            if (!isFinishing() && webView != null) webView.evaluateJavascript(js, null);
        });
    }

    private final Set<String> missLogged = new HashSet<>();

    /** Catat file yang tidak ketemu ke Log error JS (tanpa mendaftar folder induknya). */
    private void logMissing(String path) {
        if (path.endsWith("favicon.ico")) return;
        synchronized (missLogged) {
            if (missLogged.size() > 60 || !missLogged.add(path)) return;
        }
        final String js = "console.error(" + JSONObject.quote("[404] " + path) + ")";
        runOnUiThread(() -> {
            if (!isFinishing() && webView != null) webView.evaluateJavascript(js, null);
        });
    }

    private static WebResourceResponse status(int code, String reason) {
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        return new WebResourceResponse("text/plain", "utf-8", code, reason, h,
                new ByteArrayInputStream(new byte[0]));
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
        }
    }

    private static boolean isText(String mime) {
        return mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json")
                || mime.contains("xml");
    }

    private static String mimeOf(String path) {
        int dot = path.lastIndexOf('.');
        String ext = dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
        switch (ext) {
            case "html":
            case "htm":
                return "text/html";
            case "js":
            case "mjs":
                return "text/javascript";
            case "json":
                return "application/json";
            case "css":
                return "text/css";
            case "txt":
                return "text/plain";
            case "xml":
                return "application/xml";
            case "png":
                return "image/png";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "gif":
                return "image/gif";
            case "webp":
                return "image/webp";
            case "svg":
                return "image/svg+xml";
            case "ico":
                return "image/x-icon";
            case "ogg":
            case "oga":
                return "audio/ogg";
            case "m4a":
                return "audio/mp4";
            case "mp3":
                return "audio/mpeg";
            case "wav":
                return "audio/wav";
            case "webm":
                return "video/webm";
            case "mp4":
                return "video/mp4";
            case "ttf":
                return "font/ttf";
            case "otf":
                return "font/otf";
            case "woff":
                return "font/woff";
            case "woff2":
                return "font/woff2";
            case "wasm":
                return "application/wasm";
            default:
                return "application/octet-stream"; // termasuk .rpgmvp/.rpgmvo/.rpgmvm
        }
    }

    /** Menandai aset selesai (EOF atau ditutup) ke splash, tepat sekali. */
    private static final class CountingStream extends FilterInputStream {
        private final SplashView sv;
        private boolean finished;

        CountingStream(InputStream in, SplashView sv) {
            super(in);
            this.sv = sv;
        }

        private void finish() {
            if (!finished) {
                finished = true;
                if (sv != null) sv.assetDone();
            }
        }

        @Override
        public int read() throws IOException {
            int r = super.read();
            if (r < 0) finish();
            return r;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int r = super.read(b, off, len);
            if (r < 0) finish();
            return r;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                finish();
            }
        }
    }

    /** Batasi stream untuk respons 206. */
    private static final class BoundedStream extends FilterInputStream {
        private long left;

        BoundedStream(InputStream in, long limit) {
            super(in);
            left = limit;
        }

        @Override
        public int read() throws IOException {
            if (left <= 0) return -1;
            int r = super.read();
            if (r >= 0) left--;
            return r;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int n = super.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }

        @Override
        public int available() throws IOException {
            return (int) Math.min(super.available(), left);
        }
    }

    // ================= Splash =================

    private void hideSplash() {
        if (splashGone) return;
        splashGone = true;
        splash.animate().alpha(0f).setDuration(300)
                .withEndAction(() -> splash.setVisibility(View.GONE)).start();
    }

    // ================= Input =================

    @Override
    public void onKey(int keyCode, boolean down) {
        sendKey(keyCode, down);
    }

    @Override
    public void onOpenMenu() {
        showMenu();
    }

    /** Event mouse sungguhan (tool type MOUSE) dari kursor virtual. */
    @Override
    public void onMouse(float x, float y, int buttons) {
        long now = SystemClock.uptimeMillis();
        int old = mouseButtons;
        mouseButtons = buttons;
        int action;
        boolean touch = true;
        if (old == 0 && buttons != 0) {
            action = MotionEvent.ACTION_DOWN;
            mouseDownTime = now;
        } else if (old != 0 && buttons == 0) {
            action = MotionEvent.ACTION_UP;
        } else if (buttons != 0) {
            action = MotionEvent.ACTION_MOVE;
        } else {
            action = MotionEvent.ACTION_HOVER_MOVE;
            touch = false;
        }
        MotionEvent.PointerProperties pp = new MotionEvent.PointerProperties();
        pp.id = 0;
        pp.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords pc = new MotionEvent.PointerCoords();
        pc.x = x;
        pc.y = y;
        pc.pressure = buttons != 0 ? 1f : 0f;
        pc.size = 1f;
        MotionEvent ev = MotionEvent.obtain(touch ? mouseDownTime : now, now, action, 1,
                new MotionEvent.PointerProperties[]{pp}, new MotionEvent.PointerCoords[]{pc},
                0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        if (touch) webView.dispatchTouchEvent(ev);
        else webView.dispatchGenericMotionEvent(ev);
        ev.recycle();
    }

    @Override
    public void onRotate() {
        boolean portrait = !prefs.getBoolean("portrait", false);
        prefs.edit().putBoolean("portrait", portrait).apply();
        setRequestedOrientation(portrait ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    /** Roda mouse sungguhan (ACTION_SCROLL, AXIS_VSCROLL) di posisi kursor. */
    @Override
    public void onScroll(float x, float y, int dir) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties pp = new MotionEvent.PointerProperties();
        pp.id = 0;
        pp.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords pc = new MotionEvent.PointerCoords();
        pc.x = x;
        pc.y = y;
        pc.setAxisValue(MotionEvent.AXIS_VSCROLL, dir);
        MotionEvent ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{pp}, new MotionEvent.PointerCoords[]{pc},
                0, mouseButtons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        webView.dispatchGenericMotionEvent(ev);
        ev.recycle();
    }

    private void sendKey(int code, boolean down) {
        long t = SystemClock.uptimeMillis();
        KeyEvent e = new KeyEvent(t, t, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, code, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
        webView.dispatchKeyEvent(e);
    }

    private void tapKey(int code) {
        sendKey(code, true);
        ui.postDelayed(() -> sendKey(code, false), 60);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // Tombol Back = Esc (menu / batal). Keluar lewat menu (tahan ikon mata).
        if (pad.isEditing()) {
            pad.stopEdit();
            return;
        }
        tapKey(KeyEvent.KEYCODE_ESCAPE);
    }

    // ================= Menu pengaturan =================

    /**
     * Game yang ditambahkan sebelum beta-11 hanya punya izin BACA folder
     * (pemilih folder lama tidak meminta izin tulis), jadi Plugin Manager
     * tidak bisa menyimpan. Minta user memilih ulang folder game yang sama
     * dengan izin tulis; data simpanan tidak dihapus karena game tidak
     * dihapus dari daftar, hanya izinnya yang ditambah.
     */
    void requestWritePermission() {
        if (GameStore.isBundled(game)) return; // game bawaan: tulisan masuk overlay, izin tidak perlu
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_REGRANT);
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(this, "Pemilih folder tidak tersedia di perangkat ini",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_REGRANT || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try {
            getContentResolver().takePersistableUriPermission(data.getData(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            android.widget.Toast.makeText(this,
                    "Izin tulis didapat. Buka Plugin Manager lagi untuk menyimpan.",
                    android.widget.Toast.LENGTH_LONG).show();
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(this,
                    "Izin tulis tidak didapat: " + e.getMessage(),
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void showMenu() {
        String[] items = {
                "Pengaturan tombol...",
                "Muat ulang game",
                "Lihat log error JS",
                "Plugin Manager...",
                "Keluar"
        };
        new AlertDialog.Builder(this)
                .setTitle("Pengaturan")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            showPadMenu();
                            break;
                        case 1:
                            webView.reload();
                            break;
                        case 2:
                            showLog();
                            break;
                        case 3:
                            PluginManagerDialog.show(this, src);
                            break;
                        case 4:
                            finish();
                            break;
                        default:
                            break;
                    }
                })
                .show();
    }

    /** Pengaturan tombol virtual: ukuran, transparansi, getar, edit tata letak, reset. */
    private void showPadMenu() {
        String[] items = {
                "Ukuran tombol: " + pad.sizeLabel(),
                "Transparansi tombol: " + pad.opacityLabel(),
                "Getar saat ditekan: " + (pad.isHaptic() ? "Ya" : "Tidak"),
                "Edit tata letak (pindah / ubah ukuran / sembunyikan)",
                "Reset tata letak ke bawaan"
        };
        new AlertDialog.Builder(this)
                .setTitle("Pengaturan tombol")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            pad.cycleSize();
                            showPadMenu();
                            break;
                        case 1:
                            pad.cycleOpacity();
                            showPadMenu();
                            break;
                        case 2:
                            pad.toggleHaptic();
                            showPadMenu();
                            break;
                        case 3:
                            pad.startEdit();
                            break;
                        case 4:
                            new AlertDialog.Builder(this)
                                    .setTitle("Reset tata letak?")
                                    .setMessage("Semua posisi, ukuran, dan tombol yang disembunyikan kembali ke bawaan.")
                                    .setPositiveButton("Reset", (dd, w) -> pad.resetLayout())
                                    .setNegativeButton("Batal", null)
                                    .show();
                            break;
                        default:
                            break;
                    }
                })
                .setNegativeButton("Kembali", (d, w) -> showMenu())
                .show();
    }

    private void showLog() {
        StringBuilder sb = new StringBuilder();
        for (String s : errorLog) sb.append("• ").append(s).append("\n\n");
        if (sb.length() == 0) sb.append("Tidak ada error JavaScript.");
        new AlertDialog.Builder(this)
                .setTitle("Log error JS")
                .setMessage(sb.toString())
                .setPositiveButton("Tutup", null)
                .show();
    }

    // ================= Cheat: saklar & variabel dari System.json =================

    private static final String CHEAT_READ_JS =
            "(function(){try{var S=window.$gameSwitches,V=window.$gameVariables;"
                    + "if(!S||!V)return null;return JSON.stringify({s:S._data,v:V._data});}catch(e){return null;}})()";

    private static final class CheatItem {
        final int id;
        final String label;

        CheatItem(int id, String name) {
            this.id = id;
            this.label = "#" + id + "  " + (name.isEmpty() ? "(tanpa nama)" : name);
        }
    }

    private final List<CheatItem> cheatSwitches = new ArrayList<>();
    private final List<CheatItem> cheatVars = new ArrayList<>();
    private boolean[] swOn = new boolean[0];
    private String[] varVal = new String[0];
    private boolean cheatNamesLoaded;
    private int cheatTab; // 0 = saklar, 1 = variabel

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onCheat() {
        if (!loadCheatNames()) {
            Toast.makeText(this, "System.json tidak ditemukan / tidak terbaca (bukan game RPG Maker?)",
                    Toast.LENGTH_LONG).show();
            return;
        }
        webView.evaluateJavascript(CHEAT_READ_JS, value -> {
            if (!parseCheatValues(value)) {
                Toast.makeText(MainActivity.this,
                        "Game belum dimulai. Mulai New Game atau muat save dulu.", Toast.LENGTH_LONG).show();
                return;
            }
            showCheat();
        });
    }

    private boolean loadCheatNames() {
        if (cheatNamesLoaded) return true;
        InputStream in = openAsset(ASSET_ROOT + "/data/System.json");
        if (in == null) return false;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            String txt = bos.toString("UTF-8");
            if (txt.startsWith("﻿")) txt = txt.substring(1);
            JSONObject root = new JSONObject(txt);
            fillCheat(cheatSwitches, root.optJSONArray("switches"));
            fillCheat(cheatVars, root.optJSONArray("variables"));
            cheatNamesLoaded = true;
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            closeQuietly(in);
        }
    }

    private static void fillCheat(List<CheatItem> out, JSONArray arr) {
        out.clear();
        if (arr == null) return;
        for (int i = 1; i < arr.length(); i++) {
            out.add(new CheatItem(i, arr.isNull(i) ? "" : arr.optString(i, "")));
        }
    }

    private boolean parseCheatValues(String value) {
        if (value == null || value.equals("null")) return false;
        try {
            Object o = new JSONTokener(value).nextValue();
            if (!(o instanceof String)) return false;
            JSONObject j = new JSONObject((String) o);
            JSONArray s = j.optJSONArray("s");
            JSONArray v = j.optJSONArray("v");
            int sn = cheatSwitches.isEmpty() ? 0 : cheatSwitches.get(cheatSwitches.size() - 1).id;
            int vn = cheatVars.isEmpty() ? 0 : cheatVars.get(cheatVars.size() - 1).id;
            swOn = new boolean[sn + 1];
            varVal = new String[vn + 1];
            for (int i = 1; i <= sn; i++) {
                swOn[i] = s != null && i < s.length() && !s.isNull(i) && s.optBoolean(i, false);
            }
            for (int i = 1; i <= vn; i++) {
                varVal[i] = (v == null || i >= v.length() || v.isNull(i)) ? "0" : String.valueOf(v.opt(i));
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void cheatSetSwitch(int id, boolean on) {
        webView.evaluateJavascript("(function(){try{$gameSwitches.setValue(" + id + "," + on
                + ");$gameMap.requestRefresh();}catch(e){}})()", null);
    }

    private void cheatSetVar(int id, String num) {
        webView.evaluateJavascript("(function(){try{$gameVariables.setValue(" + id + "," + num
                + ");$gameMap.requestRefresh();}catch(e){}})()", null);
    }

    private static double parseNum(String s) {
        try {
            double d = Double.parseDouble(s.trim());
            return (Double.isNaN(d) || Double.isInfinite(d)) ? 0 : d;
        } catch (Exception e) {
            return 0;
        }
    }

    private static String fmtNum(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return String.valueOf(d);
    }

    private void showCheat() {
        final List<CheatItem> shown = new ArrayList<>();
        final BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return shown.size();
            }

            @Override
            public Object getItem(int position) {
                return shown.get(position);
            }

            @Override
            public long getItemId(int position) {
                return shown.get(position).id;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                final CheatItem it = shown.get(position);
                if (cheatTab == 0) {
                    CheckBox cb = (convertView instanceof CheckBox) ? (CheckBox) convertView
                            : new CheckBox(MainActivity.this);
                    cb.setOnCheckedChangeListener(null);
                    cb.setText(it.label);
                    cb.setTextColor(Color.WHITE);
                    cb.setPadding(dp(8), dp(10), dp(8), dp(10));
                    cb.setChecked(swOn[it.id]);
                    cb.setOnCheckedChangeListener((btn, on) -> {
                        swOn[it.id] = on;
                        cheatSetSwitch(it.id, on);
                    });
                    return cb;
                }
                TextView tv = (convertView != null && convertView.getClass() == TextView.class)
                        ? (TextView) convertView : new TextView(MainActivity.this);
                tv.setText(it.label + "   =   " + varVal[it.id]);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(16);
                tv.setPadding(dp(12), dp(12), dp(12), dp(12));
                return tv;
            }
        };

        final EditText search = new EditText(this);
        search.setHint("Cari nama atau nomor...");
        search.setHintTextColor(Color.GRAY);
        search.setTextColor(Color.WHITE);
        search.setSingleLine(true);
        search.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);

        final Runnable refilter = () -> {
            String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            shown.clear();
            for (CheatItem it : (cheatTab == 0 ? cheatSwitches : cheatVars)) {
                if (q.isEmpty() || it.label.toLowerCase(Locale.ROOT).contains(q)) shown.add(it);
            }
            adapter.notifyDataSetChanged();
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                refilter.run();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        final Button tabS = new Button(this);
        final Button tabV = new Button(this);
        tabS.setText("Saklar (" + cheatSwitches.size() + ")");
        tabV.setText("Variabel (" + cheatVars.size() + ")");
        final ListView list = new ListView(this);
        list.setAdapter(adapter);
        final Runnable paintTabs = () -> {
            tabS.setAlpha(cheatTab == 0 ? 1f : 0.45f);
            tabV.setAlpha(cheatTab == 1 ? 1f : 0.45f);
        };
        tabS.setOnClickListener(v -> {
            cheatTab = 0;
            paintTabs.run();
            refilter.run();
            list.setSelection(0);
        });
        tabV.setOnClickListener(v -> {
            cheatTab = 1;
            paintTabs.run();
            refilter.run();
            list.setSelection(0);
        });
        list.setOnItemClickListener((parent, view, pos, id) -> {
            if (cheatTab == 1 && pos < shown.size()) editCheatVar(shown.get(pos), adapter);
        });

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.addView(tabS, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tabs.addView(tabV, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(8), dp(12), 0);
        box.addView(tabs);
        box.addView(search);
        int listH = (int) (getResources().getDisplayMetrics().heightPixels * 0.45f);
        box.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listH));

        paintTabs.run();
        refilter.run();

        AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Cheat")
                .setView(box)
                .setPositiveButton("Tutup", null)
                .setNeutralButton("Segarkan", (d, w) -> onCheat())
                .create();
        dlg.setOnDismissListener(d -> webView.requestFocus());
        dlg.show();
    }

    private void editCheatVar(final CheatItem it, final BaseAdapter adapter) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED
                | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        et.setText(varVal[it.id]);
        et.setSelectAllOnFocus(true);
        et.setTextColor(Color.WHITE);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int[] deltas = {-100, -10, -1, 1, 10, 100};
        for (int dv : deltas) {
            final int delta = dv;
            Button b = new Button(this);
            b.setText(delta > 0 ? "+" + delta : String.valueOf(delta));
            b.setAllCaps(false);
            b.setOnClickListener(v -> {
                et.setText(fmtNum(parseNum(et.getText().toString()) + delta));
                et.setSelection(et.length());
            });
            row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        box.addView(et);
        box.addView(row);

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(it.label)
                .setView(box)
                .setPositiveButton("Set", (dlg, w) -> {
                    String s = fmtNum(parseNum(et.getText().toString()));
                    varVal[it.id] = s;
                    cheatSetVar(it.id, s);
                    adapter.notifyDataSetChanged();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // ================= Lifecycle =================

    @SuppressWarnings("deprecation")
    private void applyImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView == null) return;
        webView.onResume();
        webView.resumeTimers();
        webView.requestFocus();
    }

    @Override
    protected void onPause() {
        if (webView == null) {
            super.onPause();
            return;
        }
        pad.releaseAll();
        webView.onPause();
        webView.pauseTimers();
        super.onPause();
    }


    // ================= Terjemahan otomatis (Google, endpoint gratis) =================

    static final String[][] TR_LANGS = {
            {"id", "Indonesia"}, {"en", "English"}, {"ja", "\u65E5\u672C\u8A9E"},
            {"zh-CN", "\u4E2D\u6587 (\u7B80\u4F53)"}, {"zh-TW", "\u4E2D\u6587 (\u7E41\u9AD4)"},
            {"ko", "\uD55C\uAD6D\uC5B4"}, {"es", "Espa\u00F1ol"}, {"pt", "Portugu\u00EAs"},
            {"fr", "Fran\u00E7ais"}, {"de", "Deutsch"}, {"ru", "\u0420\u0443\u0441\u0441\u043A\u0438\u0439"},
            {"ar", "\u0627\u0644\u0639\u0631\u0628\u064A\u0629"}, {"hi", "\u0939\u093F\u0928\u094D\u0926\u0940"},
            {"th", "\u0E44\u0E17\u0E22"}, {"vi", "Ti\u1EBFng Vi\u1EC7t"}, {"ms", "Melayu"},
            {"tl", "Filipino"}, {"tr", "T\u00FCrk\u00E7e"}, {"it", "Italiano"}};

    private ExecutorService trPool;

    private SharedPreferences trPrefs() {
        return getSharedPreferences("trans", MODE_PRIVATE);
    }

    /** Bahasa tujuan awal: bahasa perangkat bila didukung, kalau tidak Indonesia. */
    private String trDefaultLang() {
        String l = Locale.getDefault().getLanguage();
        String c = Locale.getDefault().getCountry();
        if ("in".equals(l)) l = "id";
        if ("fil".equals(l)) l = "tl";
        if ("zh".equals(l)) l = ("TW".equals(c) || "HK".equals(c) || "MO".equals(c)) ? "zh-TW" : "zh-CN";
        for (String[] e : TR_LANGS) if (e[0].equals(l)) return l;
        return "id";
    }

    private JSONObject trSettings() {
        SharedPreferences p = trPrefs();
        JSONObject o = new JSONObject();
        try {
            o.put("on", p.getBoolean("on", true));
            o.put("tl", p.getString("tl", trDefaultLang()));
            o.put("ja", p.getBoolean("ja", true));
            o.put("en", p.getBoolean("en", true));
            o.put("zh", p.getBoolean("zh", true));
            o.put("wrap", p.getBoolean("wrap", true));
            // Tembok teks: lebar dasar teks per game, persen dari lebar jendela
            // (100 = selebar jendela). Makin kecil, makin cepat teks jatuh ke
            // baris bawah. Disimpan per game di trPrefs.
            o.put("textWidth", p.getInt("textWidth", 100));
        } catch (Exception ignored) {
            // nilai dasar sudah cukup
        }
        return o;
    }

    private static String jsSafe(String json) {
        return json.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
    }

    private JSONObject fetchTranslate(String text, String tl) {
        JSONObject out = new JSONObject();
        int code = -1;
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection c = null;
            try {
                String base = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&dj=1&tl="
                        + URLEncoder.encode(tl, "UTF-8");
                String q = URLEncoder.encode(text, "UTF-8");
                boolean post = q.length() > 1500;
                c = (HttpURLConnection) new URL(post ? base : base + "&q=" + q).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(12000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
                if (post) {
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                    c.getOutputStream().write(("q=" + q).getBytes(StandardCharsets.UTF_8));
                }
                code = c.getResponseCode();
                if (code == 200) {
                    JSONObject j = new JSONObject(new String(readAll(c.getInputStream()), StandardCharsets.UTF_8));
                    JSONArray ss = j.optJSONArray("sentences");
                    StringBuilder sb = new StringBuilder();
                    if (ss != null) {
                        for (int i = 0; i < ss.length(); i++) {
                            sb.append(ss.getJSONObject(i).optString("trans", ""));
                        }
                    }
                    out.put("ok", true);
                    out.put("text", sb.toString());
                    out.put("src", j.optString("src", ""));
                    return out;
                }
                if (code == 429 || code == 403) break; // diblokir sementara: jangan dipaksa
            } catch (Exception e) {
                // coba sekali lagi
            } finally {
                if (c != null) c.disconnect();
            }
        }
        try {
            out.put("ok", false);
            out.put("code", code);
        } catch (Exception ignored) {
            // abaikan
        }
        return out;
    }

    /** Jembatan JS: pengaturan, cache terjemahan, dan permintaan terjemah. */
    private final class TransBridge {
        @JavascriptInterface
        public String getSettings() {
            return trSettings().toString();
        }

        @JavascriptInterface
        public String loadCache() {
            File f = new File(getFilesDir(), "trcache.json");
            if (!f.isFile()) return "";
            try (InputStream in = new FileInputStream(f)) {
                return new String(readAll(in), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        }

        @JavascriptInterface
        public void saveCache(String json) {
            if (json == null) return;
            try {
                File tmp = new File(getFilesDir(), "trcache.tmp");
                try (FileOutputStream o = new FileOutputStream(tmp)) {
                    o.write(json.getBytes(StandardCharsets.UTF_8));
                }
                File f = new File(getFilesDir(), "trcache.json");
                if (!tmp.renameTo(f)) {
                    f.delete();
                    tmp.renameTo(f);
                }
            } catch (IOException ignored) {
                // cache hanya optimasi
            }
        }

        @JavascriptInterface
        public void translate(final int id, final String text, final String tl) {
            final ExecutorService pool = trPool;
            if (pool == null || pool.isShutdown()) return;
            pool.execute(() -> {
                JSONObject r = fetchTranslate(text, tl);
                final String js = "window.__trDone&&window.__trDone(" + id + "," + jsSafe(r.toString()) + ")";
                runOnUiThread(() -> {
                    if (!isFinishing() && webView != null) webView.evaluateJavascript(js, null);
                });
            });
        }
    }

    @Override
    public void onTranslate() {
        if (tyrano) return;
        final SharedPreferences p = trPrefs();
        final JSONObject cur = trSettings();
        final String[] lang = {cur.optString("tl", "id")};

        final CheckBox cbOn = trCheck("Terjemahan otomatis aktif", cur.optBoolean("on", true));
        final CheckBox cbJa = trCheck("Jepang", cur.optBoolean("ja", true));
        final CheckBox cbEn = trCheck("Inggris", cur.optBoolean("en", true));
        final CheckBox cbZh = trCheck("Mandarin (Tradisional/Sederhana)", cur.optBoolean("zh", true));
        final CheckBox cbWrap = trCheck("Pecah baris dialog otomatis", cur.optBoolean("wrap", true));

        // Tembok kiri-kanan (tak terlihat): lebar dasar teks per game. Teks
        // yang mau lewat tembok jatuh ke baris bawah. 100% = selebar jendela.
        final TextView wallLabel = new TextView(this);
        wallLabel.setTextColor(Color.LTGRAY);
        wallLabel.setPadding(dp(4), dp(14), dp(4), dp(2));
        final int[] wallPct = {Math.max(50, Math.min(100, cur.optInt("textWidth", 100)))};
        final Runnable paintWall = () -> wallLabel.setText("Lebar teks:  " + wallPct[0]
                + "%  (tembok kiri-kanan, teks jatuh ke bawah bila lewat)");
        paintWall.run();
        final SeekBar wallBar = new SeekBar(this);
        wallBar.setMax(50); // 0..50 -> 50..100%
        wallBar.setProgress(wallPct[0] - 50);
        wallBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                wallPct[0] = 50 + progress;
                paintWall.run();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { /* abaikan */ }
            @Override public void onStopTrackingTouch(SeekBar s) { /* abaikan */ }
        });

        final Button langBtn = new Button(this);
        langBtn.setAllCaps(false);
        final Runnable paintLang = () -> {
            String name = lang[0];
            for (String[] e : TR_LANGS) if (e[0].equals(lang[0])) name = e[1];
            langBtn.setText("Bahasa tujuan:  " + name);
        };
        paintLang.run();
        langBtn.setOnClickListener(v -> {
            String[] names = new String[TR_LANGS.length];
            int sel = 0;
            for (int i = 0; i < TR_LANGS.length; i++) {
                names[i] = TR_LANGS[i][1];
                if (TR_LANGS[i][0].equals(lang[0])) sel = i;
            }
            new AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Bahasa tujuan")
                    .setSingleChoiceItems(names, sel, (d, which) -> {
                        lang[0] = TR_LANGS[which][0];
                        paintLang.run();
                        d.dismiss();
                    })
                    .show();
        });

        TextView srcLabel = new TextView(this);
        srcLabel.setText("Terjemahkan hanya teks berbahasa:");
        srcLabel.setTextColor(Color.LTGRAY);
        srcLabel.setPadding(dp(4), dp(14), dp(4), dp(2));

        TextView note = new TextView(this);
        note.setText("Teks yang sudah berbahasa tujuan dilewati. Butuh internet untuk teks baru; "
                + "hasilnya disimpan di HP sehingga tidak diterjemahkan ulang.");
        note.setTextColor(Color.GRAY);
        note.setTextSize(12);
        note.setPadding(dp(4), dp(14), dp(4), 0);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));
        box.addView(cbOn);
        box.addView(langBtn);
        box.addView(srcLabel);
        box.addView(cbJa);
        box.addView(cbEn);
        box.addView(cbZh);
        box.addView(cbWrap);
        box.addView(wallLabel);
        box.addView(wallBar);
        box.addView(note);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);

        AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Terjemahan otomatis")
                .setView(sv)
                .setPositiveButton("Simpan", (d, w) -> {
                    p.edit().putBoolean("on", cbOn.isChecked()).putString("tl", lang[0])
                            .putBoolean("ja", cbJa.isChecked()).putBoolean("en", cbEn.isChecked())
                            .putBoolean("zh", cbZh.isChecked()).putBoolean("wrap", cbWrap.isChecked())
                            .putInt("textWidth", wallPct[0]).apply();
                    webView.evaluateJavascript("window.__trSettings&&window.__trSettings("
                            + JSONObject.quote(jsSafe(trSettings().toString())) + ")", null);
                    Toast.makeText(this, cbOn.isChecked() ? "Terjemahan aktif" : "Terjemahan dimatikan",
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Tutup", null)
                .setNeutralButton("Hapus cache", (d, w) -> {
                    new File(getFilesDir(), "trcache.json").delete();
                    webView.evaluateJavascript("window.__trClear&&window.__trClear()", null);
                    Toast.makeText(this, "Cache terjemahan dihapus", Toast.LENGTH_SHORT).show();
                })
                .create();
        dlg.setOnDismissListener(d -> webView.requestFocus());
        dlg.show();
    }

    private CheckBox trCheck(String label, boolean on) {
        CheckBox cb = new CheckBox(this);
        cb.setText(label);
        cb.setTextColor(Color.WHITE);
        cb.setPadding(dp(8), dp(8), dp(8), dp(8));
        cb.setChecked(on);
        return cb;
    }

    @Override
    protected void onDestroy() {
        splashGone = true;
        if (trPool != null) trPool.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        if (rootView != null) rootView.removeAllViews();
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
