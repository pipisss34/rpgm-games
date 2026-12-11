/*
 * Terjemahan otomatis ala MTool untuk RPG Maker MV/MZ (dijalankan di WebView).
 * - Dialog dicegat lewat Game_Message.allText(); tampilan menunggu terjemahan siap (maks. 3,5 dtk).
 * - Teks UI (menu, pilihan, item, dll.) diterjemahkan saat digambar (Bitmap.drawText / drawTextEx),
 *   lalu jendela di-refresh begitu terjemahan datang.
 * - Terjemahan lewat jembatan native AndroidTR (endpoint Google gratis), hasilnya disimpan di cache.
 * - Kode kontrol (\C[2], \N[1], \V[1], dst.) dilindungi, baris dipotong ulang sesuai lebar jendela.
 */
(function () {
  'use strict';
  var w = window;
  var T = w.AndroidTR;
  if (!T) return;

  function log(m) { try { console.error('[trans] ' + m); } catch (e) { /* abaikan */ } }
  function now() { return Date.now(); }

  // ---------------------------------------------------------------- pengaturan
  // textWidth: tembok kiri-kanan (tak terlihat), persen dari lebar jendela
  // (100 = selebar jendela). Teks yang mau lewat tembok jatuh ke baris bawah.
  // Diatur per game di Pengaturan > Terjemahan otomatis > Lebar teks.
  var S = { on: true, tl: 'id', src: { ja: true, en: true, zh: true }, wrap: true, textWidth: 100 };
  function applySettings(o) {
    if (!o) return;
    if (typeof o.on === 'boolean') S.on = o.on;
    if (typeof o.tl === 'string' && o.tl) S.tl = o.tl;
    if (typeof o.wrap === 'boolean') S.wrap = o.wrap;
    if (typeof o.textWidth === 'number' && o.textWidth >= 50 && o.textWidth <= 100) S.textWidth = o.textWidth;
    ['ja', 'en', 'zh'].forEach(function (c) { if (typeof o[c] === 'boolean') S.src[c] = o[c]; });
  }
  // Lebar efektif teks di jendela ini: lebar isi dipotong tembok kiri-kanan.
  function effW(win) {
    try {
      var cw = win.contents.width;
      var p = (typeof S.textWidth === 'number' && S.textWidth >= 50 && S.textWidth <= 100) ? S.textWidth : 100;
      return Math.floor(cw * p / 100);
    } catch (e) { return win.contents.width; }
  }
  try { applySettings(JSON.parse(T.getSettings())); } catch (e) { log('pengaturan: ' + e); }

  // ---------------------------------------------------------------- cache
  var SEP = '\u0001';
  var cache = Object.create(null);    // kunci "tl\u0001teks asli" -> hasil (sama dengan asli bila tak perlu)
  var outputs = Object.create(null);  // teks hasil terjemahan (agar tidak diterjemahkan ulang)
  var neg = Object.create(null);      // teks yang diputuskan tidak perlu diterjemahkan
  var negN = 0;
  var pending = Object.create(null);
  var failedAt = Object.create(null);
  var uiKeys = Object.create(null);   // permintaan dari UI -> perlu refresh jendela saat selesai

  try {
    var raw0 = T.loadCache();
    if (raw0) {
      var o0 = JSON.parse(raw0);
      var ks = Object.keys(o0);
      if (ks.length > 40000) ks = ks.slice(ks.length - 30000);
      ks.forEach(function (k) {
        var v = o0[k];
        if (typeof v !== 'string') return;
        cache[k] = v;
        if (v !== k.slice(k.indexOf(SEP) + 1)) outputs[v] = 1;
      });
    }
  } catch (e) { log('cache: ' + e); }

  var dirty = false, saveTimer = 0;
  function saveNow() {
    if (!dirty) return;
    dirty = false;
    try { T.saveCache(JSON.stringify(cache)); } catch (e) { log('simpan cache: ' + e); }
  }
  function markDirty() {
    dirty = true;
    if (!saveTimer) saveTimer = setTimeout(function () { saveTimer = 0; saveNow(); }, 4000);
  }
  try {
    document.addEventListener('visibilitychange', function () { if (document.hidden) saveNow(); });
    w.addEventListener('pagehide', saveNow);
  } catch (e) { /* abaikan */ }

  function K(raw) { return S.tl + SEP + raw; }

  // ---------------------------------------------------------------- pelindung kode kontrol
  var PROT = /\\[A-Za-z]+\[[^\]]*\]|\\[\{\}\.\|\!\>\<\^\$]|\\[nN][cClLrR]?<[^>]*>|\\\\|<\/?[A-Za-z][^>\n]{0,30}>/g;
  function protect(t) {
    var arr = [];
    var s = t.replace(PROT, function (m) { arr.push(m); return '{' + arr.length + '}'; });
    return { s: s, arr: arr };
  }
  function restore(s, arr) {
    var used = 0;
    var out = s.replace(/\{\s*(\d+)\s*\}/g, function (m, n) {
      var v = arr[+n - 1];
      if (v === undefined) return m;
      used++;
      return v;
    });
    return used < arr.length ? null : out;
  }

  var RE_LET = /[A-Za-zÀ-ɏ぀-ヿ㐀-鿿豈-﫿ｦ-ﾟ]/;
  var RE_KANA = /[぀-ヿｦ-ﾟ]/;
  var RE_HAN = /[㐀-鿿豈-﫿]/;
  var RE_HANGUL = /[가-힯]/;
  var RE_LATIN = /[A-Za-z]/;
  var RE_ID = /\b(yang|dan|dengan|tidak|aku|kamu|kau|ini|itu|untuk|dari|di|ke|ada|akan|saya|mereka|kita|bisa|apa|jangan|sudah|belum|punya|oleh|atau|kalau|karena|sebuah|dalam)\b/gi;

  function joinLines(s) {
    if (s.indexOf('\n') < 0) return s;
    var sep = (RE_KANA.test(s) || RE_HAN.test(s)) ? '' : ' ';
    return s.split('\n').map(function (x) { return x.replace(/^\s+|\s+$/g, ''); })
      .filter(function (x) { return x; }).join(sep);
  }

  // perlu diterjemahkan? (penyaring lokal murah sebelum bertanya ke server)
  function worth(raw) {
    if (raw.length > 1500) return false;
    var body = protect(raw).s.replace(/\{\d+\}/g, '');
    if (!RE_LET.test(body)) return false;
    if (outputs[raw]) return false;
    var kana = RE_KANA.test(body), han = RE_HAN.test(body), latin = RE_LATIN.test(body);
    if (RE_HANGUL.test(body) && !kana && !han) return false;
    if (kana) return !!S.src.ja;
    if (han) return !!(S.src.ja || S.src.zh);
    if (!latin) return false;
    if (!S.src.en) return false;
    if (/\d/.test(body)) return false;                 // "Lv 12", "Day 3": dinamis, lewati
    if (/^[A-Z]{1,3}$/.test(body.trim())) return false; // HP, MP, OK
    if (S.tl === 'id') {
      var words = body.trim().split(/\s+/).length;
      var hit = (body.match(RE_ID) || []).length;
      if (words >= 2 && hit / words >= 0.2) return false; // sudah Indonesia
    }
    return true;
  }

  // ---------------------------------------------------------------- antrean permintaan
  var queue = [], active = 0, MAXC = 3, pauseUntil = 0, reqId = 0;
  var breakerUntil = 0, slowCount = 0; // pemutus: endpoint lambat -> jangan tahan game
  var waiters = Object.create(null);

  function pump() {
    while (active < MAXC && queue.length && now() >= pauseUntil) send(queue.shift());
    if (queue.length && now() < pauseUntil) setTimeout(pump, pauseUntil - now() + 50);
  }

  function enqueue(raw, urgent, ui) {
    var k = K(raw);
    if (ui) uiKeys[k] = 1;
    if (pending[k]) return;
    if (failedAt[k] && now() - failedAt[k] < 30000) return;
    if (!urgent && queue.length > 60) return;
    pending[k] = 1;
    if (urgent) queue.unshift(raw); else queue.push(raw);
    pump();
  }

  function finish(k, raw, out) {
    delete pending[k];
    cache[k] = out;
    if (out !== raw) outputs[out] = 1;
    markDirty();
    slowCount = 0;
    if (uiKeys[k]) { delete uiKeys[k]; refreshSoon(); }
  }

  function fail(k) {
    delete pending[k];
    delete uiKeys[k];
    failedAt[k] = now();
  }

  function send(raw) {
    var k = K(raw);
    var pr = protect(raw);
    var body = joinLines(pr.s);
    if (!RE_LET.test(body.replace(/\{\d+\}/g, ''))) { finish(k, raw, raw); return; }
    var id = ++reqId;
    active++;
    waiters[id] = { raw: raw, k: k, pr: pr, tl: S.tl };
    setTimeout(function () {
      var o = waiters[id];
      if (o) { delete waiters[id]; active--; fail(o.k); pump(); }
    }, 20000);
    try { T.translate(id, body, S.tl); } catch (e) {
      delete waiters[id]; active--; fail(k); log('kirim: ' + e);
    }
  }

  w.__trDone = function (id, res) {
    var o = waiters[id];
    if (!o) return;
    delete waiters[id];
    active--;
    try {
      if (!res || !res.ok) {
        fail(o.k);
        if (res && (res.code === 429 || res.code === 403)) pauseUntil = now() + 15000;
      } else {
        var src = String(res.src || '').toLowerCase();
        var code = src.indexOf('zh') === 0 ? 'zh' : src.split('-')[0];
        var tbase = o.tl.toLowerCase().split('-')[0];
        var out;
        if (code === tbase || !S.src[code]) {
          out = o.raw;                       // sudah bahasa tujuan / bahasa sumber tidak dipilih
        } else {
          var r = restore(String(res.text || ''), o.pr.arr);
          out = (r === null || !r.replace(/\s+/g, '')) ? o.raw : r;
        }
        finish(o.k, o.raw, out);
      }
    } catch (e) { fail(o.k); log('hasil: ' + e); }
    pump();
  };

  // hasil sinkron: string (sudah ada / tidak perlu) atau undefined (menunggu / gagal / nonaktif)
  function getTR(raw, ui, urgent) {
    if (!S.on || typeof raw !== 'string' || !raw) return undefined;
    var k = K(raw);
    var c = cache[k];
    if (c !== undefined) return c;
    if (neg[raw]) return raw;
    if (pending[k]) { if (ui) uiKeys[k] = 1; return undefined; }
    if (!worth(raw)) {
      if (negN > 6000) { neg = Object.create(null); negN = 0; }
      neg[raw] = 1; negN++;
      return raw;
    }
    enqueue(raw, urgent, ui);
    return undefined;
  }

  // ---------------------------------------------------------------- pemotongan baris
  var RE_CTRL = /\x1b(?:[A-Za-z]+\[\d+\]|[A-Za-z]|[\{\}\$\.\|\!\>\<\^])/g;
  function visW(win, s) {
    var icons = 0;
    var t = win.convertEscapeCharacters ? win.convertEscapeCharacters(s) : s;
    t = t.replace(/\x1bI\[\d+\]/gi, function () { icons++; return ''; }).replace(RE_CTRL, '');
    return win.textWidth(t) + icons * 36;
  }

  function wrapText(text, win, maxW) {
    if (!(maxW > 60) || !win || typeof win.textWidth !== 'function') return text;
    var cjk = /^(ja|zh|ko|th)/i.test(S.tl);
    var out = [];
    text.split('\n').forEach(function (para) {
      var tokens = cjk
        ? para.match(/\\[A-Za-z]+\[[^\]]*\]|\\[\{\}\.\|\!\>\<\^\$]|[\s\S]/g) || []
        : para.split(/ +/);
      var sp = cjk ? 0 : visW(win, ' ');
      var line = '', lw = 0;
      tokens.forEach(function (tok) {
        var tw = visW(win, tok);
        if (line === '') { line = tok; lw = tw; return; }
        if (lw + sp + tw <= maxW) { line += (cjk ? '' : ' ') + tok; lw += sp + tw; return; }
        out.push(line);
        line = tok; lw = tw;
      });
      out.push(line);
    });
    return out.join('\n');
  }

  // ---------------------------------------------------------------- refresh jendela
  var rT = 0;
  function refreshSoon() {
    if (rT) return;
    rT = setTimeout(function () { rT = 0; refreshWindows(); }, 300);
  }
  function refreshWindows() {
    try {
      var sc = w.SceneManager && w.SceneManager._scene;
      var layer = sc && sc._windowLayer;
      if (!layer) return;
      layer.children.slice().forEach(function (wn) {
        try {
          if (!wn || (!wn.visible && !wn.openness)) return;
          if (typeof Window_Message !== 'undefined' && wn instanceof Window_Message) return;
          if (typeof Window_ScrollText !== 'undefined' && wn instanceof Window_ScrollText) return;
          if (typeof wn.refresh === 'function') wn.refresh();
        } catch (e) { /* satu jendela gagal tidak boleh menghentikan yang lain */ }
      });
    } catch (e) { /* abaikan */ }
  }

  w.__trSettings = function (json) {
    try { applySettings(JSON.parse(json)); } catch (e) { log('pengaturan: ' + e); }
    try { if (w.__rpgmAutoWrapSettings) w.__rpgmAutoWrapSettings(json); } catch (e) { /* abaikan */ }
    refreshSoon();
  };
  w.__trClear = function () {
    cache = Object.create(null); outputs = Object.create(null); neg = Object.create(null); negN = 0;
    failedAt = Object.create(null);
    dirty = true; saveNow();
    refreshSoon();
  };

  // ---------------------------------------------------------------- pemasangan hook
  function install() {
    var curWin = null;

    // --- dialog
    var GM = Game_Message.prototype;
    var origAll = GM.allText;
    if (origAll) {
      GM.allText = function () {
        var orig = origAll.apply(this, arguments);
        if (!S.on) return orig;
        var t = getTR(orig, false, true);
        if (t === undefined || t === orig) return orig;
        // Pengaman: tetap bungkus di sini juga. Phileas membagi teks per '\n',
        // jadi teks yang sudah dibungkus aman dibungkus ulang. Kalau Phileas
        // gagal mengukur (font / lebar jendela), jalur inilah yang menyelamatkan.
        if (S.wrap && curWin) {
          try {
            var nl = 0;
            try { nl = curWin.newLineX ? (curWin.newLineX({ rtl: false, index: 0, x: 0 }) || 0) : 0; } catch (e0) { nl = 4; }
            t = wrapText(t, curWin, effW(curWin) - nl - 24);
          } catch (e) { log('wrap: ' + e); }
        }
        return t;
      };
    }
    if (GM.speakerName) {
      var origName = GM.speakerName;
      GM.speakerName = function () {
        var n = origName.apply(this, arguments);
        if (!S.on || !n) return n;
        var t = getTR(n, false, true);
        return t === undefined ? n : t;
      };
    }

    var WM = Window_Message.prototype;
    var origStart = WM.startMessage;
    WM.startMessage = function () {
      curWin = this;
      try { return origStart.apply(this, arguments); } finally { curWin = null; }
    };

    // tahan mulai pesan sampai terjemahan (dialog, nama, pilihan) siap
    var waitSince = 0, lastPref = '';
    function messageReady() {
      var items = [];
      if (origAll) items.push(origAll.call($gameMessage));
      if (typeof $gameMessage._speakerName === 'string' && $gameMessage._speakerName) {
        items.push($gameMessage._speakerName);
      }
      // nama pembicara bergaya plugin MV: \n<Nama>, \nc<Nama>, \nr<Nama>
      var nm, reName = /\\[nN][cClLrR]?<([^>]*)>/g, body = items[0] || '';
      while ((nm = reName.exec(body))) items.push(nm[1]);
      var ch = $gameMessage._choices || [];
      for (var i = 0; i < ch.length; i++) items.push(ch[i]);
      var waiting = false;
      items.forEach(function (s) {
        if (typeof s !== 'string' || !s) return;
        if (getTR(s, false, true) === undefined && pending[K(s)]) waiting = true;
      });
      if (waiting && (now() < breakerUntil || now() < pauseUntil)) {
        // endpoint sedang lambat / dibatasi: tampilkan teks asli, jangan tahan game
        waiting = false;
        items.forEach(function (s) { if (typeof s === 'string' && s) fail(K(s)); });
      }
      if (waiting) {
        if (!waitSince) waitSince = now();
        if (now() - waitSince > 3500) {
          waiting = false;
          items.forEach(function (s) { if (typeof s === 'string' && s) fail(K(s)); });
          if (++slowCount >= 2) {
            breakerUntil = now() + 60000;
            slowCount = 0;
            log('terjemahan lambat: dilewati 60 dtk (teks asli ditampilkan)');
          }
        }
      }
      if (!waiting) { waitSince = 0; prefetchAhead(); }
      return !waiting;
    }

    // terjemahkan dulu beberapa pesan berikutnya di event yang sedang berjalan
    function prefetchAhead() {
      try {
        var it = $gameMap && $gameMap._interpreter;
        if (!it || !it._list) return;
        var sig = it._list.length + ':' + it._index;
        if (sig === lastPref) return;
        lastPref = sig;
        var list = it._list, blocks = 0, cur = null;
        for (var i = it._index + 1; i < list.length && i < it._index + 80 && blocks < 3; i++) {
          var c = list[i];
          if (c.code === 101) { cur = []; }
          else if (c.code === 401 && cur) { cur.push(c.parameters[0]); }
          else {
            if (cur) { getTR(cur.join('\n'), false, false); blocks++; cur = null; }
            if (c.code === 102 && c.parameters[0]) {
              c.parameters[0].forEach(function (s) { getTR(s, false, false); });
            }
          }
        }
      } catch (e) { /* abaikan */ }
    }

    var origLoading = WM.updateLoading;
    if (origLoading) {
      WM.updateLoading = function () {
        if (origLoading.apply(this, arguments)) return true;
        if (S.on && !this._textState && $gameMessage.hasText() && !$gameMessage.scrollMode()) {
          try { if (!messageReady()) return true; } catch (e) { log('tahan: ' + e); }
        }
        return false;
      };
    }

    // --- teks UI
    var WB = Window_Base.prototype;
    var origEx = WB.drawTextEx;
    WB.drawTextEx = function (text) {
      var a = Array.prototype.slice.call(arguments);
      if (S.on && typeof text === 'string' && text.length > 1) {
        var v = getTR(text, true, false);
        if (v !== undefined && v !== text) {
          if (S.wrap && typeof Window_Help !== 'undefined' && this instanceof Window_Help) {
            try { v = wrapText(v, this, this.contents.width - 24); } catch (e) { /* abaikan */ }
          }
          a[0] = v;
        }
      }
      // jendela satu baris: kecilkan font bila hasil terjemahan lebih lebar dari jendela
      // (syarat tinggi di sini sengaja dipertahankan: wrapEligible sekarang
      // true untuk semua jendela teks, jadi cek tinggi lama dipakai langsung)
      var restoreSize = null;
      try {
        var oneLineWin = this.contents.height < ((typeof this.lineHeight === 'function' ? this.lineHeight() : 36) * 1.5);
        if (S.on && S.wrap && typeof a[0] === 'string' && this.contents && oneLineWin &&
            !(typeof Window_Message !== 'undefined' && this instanceof Window_Message) &&
            a[0] !== text) {
          var x0 = typeof a[1] === 'number' ? a[1] : 0;
          var avail = (typeof a[3] === 'number' && a[3] > 0 ? a[3] : this.contents.width - x0) - 2;
          var tw = visW(this, a[0]);
          if (avail > 20 && tw > avail) {
            restoreSize = this.contents.fontSize;
            this.contents.fontSize = Math.max(12, Math.floor(restoreSize * Math.max(0.55, avail / tw)));
          }
        }
      } catch (e) { /* abaikan */ }
      try { return origEx.apply(this, a); }
      finally { if (restoreSize !== null) this.contents.fontSize = restoreSize; }
    };

    // --- pemotongan baris umum: semua jendela teks (bukan daftar pilihan) yang teksnya melebihi lebar
    var overflowLogged = Object.create(null);
    function wrapEligible(win) {
      // Pengaman per-karakter tetap jalan untuk Window_Message juga: kalau
      // Phileas sudah membungkus dengan benar, tidak ada kata yang meluber
      // jadi hook ini diam saja. Kalau Phileas gagal, hook inilah yang
      // membungkus di saat render, dengan lebar dan font jendela asli.
      // JANGAN syaratkan tinggi >= 1.5 baris: jendela pesan 1 baris (satu
      // kalimat 401) tingginya cuma 1 baris, padahal kalimat itu yang
      // paling sering meluber. Itu penyebab beta-7: cuma kalimat awal
      // (jendela multi-baris) yang terbungkus, kalimat 1 baris tidak.
      // Kalau teks muat, hook diam saja, jadi syarat tinggi tidak perlu.
      if (!win || !win.contents || typeof win.processNewLine !== 'function') return false;
      if (typeof Window_Selectable !== 'undefined' && win instanceof Window_Selectable) return false;
      return true;
    }
    function wordNeed(win, text, idx) {
      var c = text.charAt(idx);
      var prev = idx > 0 ? text.charAt(idx - 1) : ' ';
      var start = prev === ' ' || prev === '\n' || c.charCodeAt(0) >= 0x2E80;
      if (!start) return win.textWidth(c);
      var j = idx + 1;
      while (j < text.length && j - idx < 40) {
        var d = text.charAt(j);
        if (d === ' ' || d === '\n' || d === '\x1b' || d.charCodeAt(0) >= 0x2E80 || c.charCodeAt(0) >= 0x2E80) break;
        j++;
      }
      return win.textWidth(text.substring(idx, j));
    }

    // MZ: teks menumpuk di ts.buffer lalu digambar oleh flushTextState.
    // Deteksi dari Utils.RPGMAKER_NAME, bukan dari tidak adanya
    // processNormalCharacter: ada plugin yang menambahkannya di MZ, dan itu
    // dulu membuat hook ini tidak terpasang sama sekali.
    var isMZ = false;
    try { isMZ = (typeof Utils !== 'undefined' && Utils.RPGMAKER_NAME === 'MZ') || (!WB.processNormalCharacter && typeof WB.flushTextState === 'function'); } catch (e) { /* abaikan */ }
    // Kait processCharacter MZ. Plugin game bisa menimpa processCharacter di
    // Window_Message.prototype, sehingga hook Window_Base tidak pernah jalan
    // untuk jendela pesan — itu sebabnya beta-9/10/12 "tidak ada bedanya" di
    // game ini. Kait juga versi Window_Message bila berbeda dari Window_Base.
    function hookMZPC(proto) {
      var op = proto.processCharacter;
      // Cek properti SENDIRI: flag di Window_Base.prototype diwarisi
      // Window_Message.prototype, jadi cek biasa akan mengira WM sudah dikait
      // padahal belum (itu yang membuat hook WM tidak terpasang).
      if (!op || typeof proto.flushTextState !== 'function' ||
          Object.prototype.hasOwnProperty.call(proto, '__trHookedPC')) return;
      proto.__trHookedPC = true;
      proto.processCharacter = function (ts) {
        if (S.on && S.wrap && ts && typeof ts.text === 'string' && typeof ts.buffer === 'string' && wrapEligible(this)) {
          try {
            var c = ts.text.charAt(ts.index);
            if (c && c.charCodeAt(0) >= 0x20 && c !== ' ') {
              var left = typeof ts.startX === 'number' ? ts.startX : 0;
              // Tembok kanan: teks tidak boleh lewat effW() (lebar dasar
              // per game). -24px pengaman selisih ukur font.
              var limit = effW(this) - 24;
              var curX = ts.x + (ts.buffer ? this.textWidth(ts.buffer) : 0);
              if (curX + wordNeed(this, ts.text, ts.index) > limit && curX > left + 1) {
                this.flushTextState(ts);
                var i0 = ts.index;
                if (!overflowLogged.MZ) { overflowLogged.MZ = 1; log('pecah baris (MZ) di ' + (this.constructor && this.constructor.name) + ' lebar=' + this.contents.width); }
                this.processNewLine(ts);
                ts.index = i0;
                // Jangan buang karakter saat halaman penuh, kecuali di
                // Window_Message yang loop-nya (updateMessage) mengulang
                // karakter yang sama di frame berikut. Jendela Window_Base
                // lain (mis. teks pembuka game) tidak punya loop itu:
                // kalau hook return tanpa memanggil op, karakter itu
                // hilang selamanya — itu yang membuat kata "Iblis" lenyap
                // di beta-8. Di jendela lain, gambar saja karakternya.
                if (this.pause) return;
                if (typeof this.needsNewPage === 'function' && this.needsNewPage(ts) &&
                    typeof Window_Message !== 'undefined' && this instanceof Window_Message) return;
              }
            }
          } catch (e) { log('wrapMZ: ' + e); }
        }
        return op.apply(this, arguments);
      };
    }
    if (isMZ) {
      hookMZPC(WB);
      try {
        var WMP = Window_Message.prototype;
        if (WMP.processCharacter && WMP.processCharacter !== WB.processCharacter) hookMZPC(WMP);
      } catch (e) { /* abaikan */ }
    }

    function hookMVNormal(proto) {
      var op = proto.processNormalCharacter;
      if (!op || Object.prototype.hasOwnProperty.call(proto, '__trHookedNC')) return;
      proto.__trHookedNC = true;
      proto.processNormalCharacter = function (ts) {
        if (S.on && S.wrap && ts && typeof ts.text === 'string' && wrapEligible(this)) {
          try {
            var c = ts.text.charAt(ts.index);
            if (c && c !== '\n' && c !== '\x1b' && c !== ' ') {
              var left = (typeof ts.left === 'number' ? ts.left : (typeof ts.startX === 'number' ? ts.startX : 0));
              var limit = effW(this) - 24;
              var prev = ts.index > 0 ? ts.text.charAt(ts.index - 1) : ' ';
              var wordStart = prev === ' ' || prev === '\n' || c.charCodeAt(0) >= 0x2E80;
              var need = this.textWidth(c);
              if (wordStart) {
                // lebar satu kata (sampai spasi / kode kontrol; huruf CJK dihitung satu per satu)
                var j = ts.index + 1;
                while (j < ts.text.length && j - ts.index < 40) {
                  var d = ts.text.charAt(j);
                  if (d === ' ' || d === '\n' || d === '\x1b' || d.charCodeAt(0) >= 0x2E80 ||
                      c.charCodeAt(0) >= 0x2E80) break;
                  j++;
                }
                need = this.textWidth(ts.text.substring(ts.index, j));
              }
              if (ts.x + need > limit && ts.x > left + 1) {
                var i0 = ts.index;
                if (!overflowLogged[this.constructor && this.constructor.name]) {
                  overflowLogged[this.constructor && this.constructor.name] = 1;
                  log('pecah baris di ' + (this.constructor && this.constructor.name) + ' lebar=' + this.contents.width);
                }
                this.processNewLine(ts);
                ts.index = i0;
                if (this.pause) return;
                if (typeof this.needsNewPage === 'function' && this.needsNewPage(ts) &&
                    typeof Window_Message !== 'undefined' && this instanceof Window_Message) return;
              }
            }
          } catch (e) { log('wrap2: ' + e); }
        }
        return op.apply(this, arguments);
      };
    }
    if (!isMZ) {
      hookMVNormal(WB);
      try {
        var WMP2 = Window_Message.prototype;
        if (WMP2.processNormalCharacter && WMP2.processNormalCharacter !== WB.processNormalCharacter) hookMVNormal(WMP2);
      } catch (e) { /* abaikan */ }
    }

    var BM = Bitmap.prototype;
    var origDraw = BM.drawText;
    BM.drawText = function (text) {
      if (!S.on || typeof text !== 'string' || text.length <= 1) return origDraw.apply(this, arguments);
      var a = Array.prototype.slice.call(arguments);
      if (!outputs[text]) {
        var v = getTR(text, true, false);
        if (v !== undefined && v !== text) a[0] = v;
      }
      // Jendela teks pembuka game menggambar tiap baris 401 lewat
      // contents.drawText, bukan drawTextEx: tidak ada proses per-karakter,
      // jadi tidak ada yang membungkus — teks panjang terpotong di tepi dan
      // kata terakhir "hilang" (beta-10: "Raja Iblis" jadi "Raja", "yang"
      // jadi "ya"). Phileas tidak menolong karena ia hanya mengait
      // Window_Message, sedangkan jendela ini Window_Base polos.
      // Membungkus di sini tidak bisa: jendela menggambar baris berikut di
      // posisi y tetap, jadi baris bungkusan akan menimpa baris di bawahnya.
      // Solusi: kecilkan font supaya satu baris muat penuh, seperti jalur
      // satu-baris di drawTextEx. Tidak ada kata yang hilang, tidak ada
      // yang tertimpa.
      var restoreSize = null;
      try {
        var x0 = typeof a[1] === 'number' ? a[1] : 0;
        // Tembok juga berlaku di sini: lebar yang boleh dipakai tidak boleh
        // lewat lebar dasar per game.
        var wallW = this.width;
        try {
          var pw = (typeof S.textWidth === 'number' && S.textWidth >= 50 && S.textWidth <= 100) ? S.textWidth : 100;
          wallW = Math.floor(this.width * pw / 100);
        } catch (e0) { /* abaikan */ }
        var avail = Math.min(typeof a[3] === 'number' && a[3] > 0 ? a[3] : (this.width - x0), wallW) - 2;
        var plain = String(a[0]).replace(/\x1b(?:[A-Za-z]+\[\d+\]|[A-Za-z]|[\{\}\$\.\|\!\>\<\^])/g, '')
          .replace(/\\[A-Za-z]+\[[^\]]*\]|\\[\{\}\.\|\!\>\<\^\$]/g, '');
        var tw = (typeof this.measureTextWidth === 'function')
          ? this.measureTextWidth(plain)
          : plain.length * (this.fontSize || 28) * 0.6;
        if (avail > 20 && tw > avail && this.fontSize) {
          restoreSize = this.fontSize;
          this.fontSize = Math.max(12, Math.floor(restoreSize * Math.max(0.55, avail / tw)));
        }
      } catch (e) { /* abaikan */ }
      try { return origDraw.apply(this, a); }
      finally { if (restoreSize !== null) this.fontSize = restoreSize; }
    };

    log('siap (' + S.tl + (S.on ? ', aktif' : ', nonaktif') + ', cache ' + Object.keys(cache).length + ')');
  }

  // pasang setelah semua plugin dimuat (scene pertama sudah dibuat)
  var tries = 0;
  var iv = setInterval(function () {
    tries++;
    try {
      if (typeof SceneManager === 'undefined' || !SceneManager._scene) { if (tries > 1200) clearInterval(iv); return; }
      if (typeof Window_Message === 'undefined' || typeof Game_Message === 'undefined' ||
          typeof Window_Base === 'undefined' || typeof Bitmap === 'undefined') return;
      clearInterval(iv);
      install();
    } catch (e) { clearInterval(iv); log('gagal memasang: ' + e); }
  }, 100);
})();
