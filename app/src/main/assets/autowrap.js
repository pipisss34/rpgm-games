/*
 * autowrap.js - Auto word wrap untuk RPG Maker MV/MZ di RPGM Player.
 *
 * Masalah lama di trans.js: wrap kadang bisa, kadang tidak.
 * 1. trans.js hanya membungkus teks yang SUDAH diterjemahkan di
 *    Game_Message.allText(). Teks yang tidak diterjemahkan (sudah
 *    Indonesia, belum ter-cache, terjemahan dimatikan) lewat jalur itu.
 * 2. trans.js menebak MV/MZ dari ada/tidaknya processNormalCharacter.
 *    Tiap versi core (MV 1.6, MZ 1.5/1.6/1.7/1.8, core hasil patch)
 *    punya bentuk processCharacter / flushTextState yang beda, jadi
 *    tebakan itu tidak selalu benar.
 * 3. Kalau game sudah punya plugin wrap sendiri, hook trans.js dan
 *    hook plugin game saling menimpa / membungkus dua kali.
 *
 * Solusi di sini: satu plugin wrap khusus per engine, dipasang sekali
 * setelah core + plugin game dimuat, sebelum pesan pertama muncul.
 * - MV  -> autowrap-mv.js (Cakmantl_AutoWordWrap, ringan, tanpa parameter)
 * - MZ  -> autowrap-mz.js (Phileas_TextWrap v1.1.7, MIT)
 * Kalau game sudah punya plugin wrap, player tidak memasang dobel.
 * trans.js tetap jadi pengaman per-karakter di Window_Message: kalau plugin
 * ini sudah membungkus dengan benar, pengaman itu diam saja.
 *
 * Pengaturan "Pecah baris dialog otomatis" per game tetap dihormati:
 * dibaca dari AndroidTR.getSettings(), dan bisa diubah saat game jalan
 * lewat window.__rpgmAutoWrapSettings(json) yang dipanggil trans.js.
 */
(function () {
  'use strict';
  var w = window;
  function log(m) { try { console.error('[autowrap] ' + m); } catch (e) { /* abaikan */ } }
  if (w.__rpgmAutoWrapInstalled) return;
  w.__rpgmAutoWrapInstalled = true;

  w.__rpgmAutoWrapOff = false;
  w.__rpgmTextWidth = 100; // tembok kiri-kanan, persen dari lebar jendela
  w.__rpgmAutoWrapSettings = function (json) {
    try {
      var o = typeof json === 'string' ? JSON.parse(json) : json;
      if (o && typeof o.wrap === 'boolean') w.__rpgmAutoWrapOff = !o.wrap;
      if (o && typeof o.textWidth === 'number' && o.textWidth >= 50 && o.textWidth <= 100) w.__rpgmTextWidth = o.textWidth;
    } catch (e) { /* abaikan */ }
  };
  function readSettings() {
    try {
      if (w.AndroidTR && AndroidTR.getSettings) {
        w.__rpgmAutoWrapSettings(AndroidTR.getSettings());
      }
    } catch (e) { /* abaikan */ }
  }

  function engineName() {
    try {
      if (w.Utils && Utils.RPGMAKER_NAME) return Utils.RPGMAKER_NAME;
    } catch (e) { /* abaikan */ }
    try {
      if (w.Window_Base) {
        if (Window_Base.prototype.processNormalCharacter) return 'MV';
        if (typeof Window_Base.prototype.flushTextState === 'function') return 'MZ';
      }
    } catch (e) { /* abaikan */ }
    return 'Unknown';
  }

  function gamePluginNames() {
    var names = [];
    try {
      if (Array.isArray(w.$plugins)) {
        w.$plugins.forEach(function (p) {
          if (p && p.status && typeof p.name === 'string') names.push(p.name);
        });
      }
    } catch (e) { /* abaikan */ }
    try {
      if (w.PluginManager) {
        if (Array.isArray(PluginManager._scripts)) names = names.concat(PluginManager._scripts);
        if (PluginManager._parameters) names = names.concat(Object.keys(PluginManager._parameters));
      }
    } catch (e) { /* abaikan */ }
    return names;
  }

  function gameHasWrap() {
    var names = gamePluginNames();
    // Hanya nama yang cocok yang dilog: daftar semua plugin membanjiri log.
    var hits = names.filter(function (n) { return /wrap|textwrap|wordwrap/i.test(n); });
    if (hits.length) return hits.join('|');
    try {
      var sm = Window_Message.prototype.startMessage;
      if (sm && /phileas|_nextTexts|getWrappedText/i.test(sm.toString())) return 'Window_Message.startMessage';
    } catch (e) { /* abaikan */ }
    try {
      if (w.$gameMessage && Array.isArray($gameMessage._nextTexts)) return 'Game_Message._nextTexts';
    } catch (e) { /* abaikan */ }
    return null;
  }

  function loadScript(src, eng) {
    w.__rpgmAutoWrap = 'pending:' + eng;
    var s = document.createElement('script');
    s.src = src;
    s.onload = function () {
      // file plugin yang berhasil dimuat menandai __rpgmAutoWrap = 'MV'/'MZ'
      if (w.__rpgmAutoWrap === 'pending:' + eng) w.__rpgmAutoWrap = eng;
      log('terpasang untuk ' + eng);
    };
    s.onerror = function () {
      // gagal dimuat: kembalikan ke trans.js supaya wrap fallback-nya jalan
      w.__rpgmAutoWrap = null;
      log('gagal memuat ' + src + ', kembali ke wrap trans.js');
    };
    document.head.appendChild(s);
    // pengaman: kalau onload tidak pernah terpanggil, jangan blokir trans.js selamanya
    if (typeof setTimeout === 'function') {
      setTimeout(function () {
        if (w.__rpgmAutoWrap === 'pending:' + eng) w.__rpgmAutoWrap = eng;
      }, 2000);
    }
  }

  function install() {
    readSettings();
    if (w.__rpgmAutoWrapOff) {
      w.__rpgmAutoWrap = 'off';
      log('dimatikan di pengaturan per game');
      return;
    }
    var eng = engineName();
    if (eng !== 'MV' && eng !== 'MZ') {
      log('engine tidak dikenali: ' + eng + ', wrap diserahkan ke trans.js');
      return;
    }
    var dup = gameHasWrap();
    if (dup) {
      w.__rpgmAutoWrap = 'game';
      log('game sudah punya plugin wrap (' + dup + '), tidak dipasang dobel');
      return;
    }
    try {
      if (eng === 'MV') loadScript('/__autowrap-mv.js', 'MV');
      else loadScript('/__autowrap-mz.js', 'MZ');
    } catch (e) {
      w.__rpgmAutoWrap = null;
      log('gagal pasang ' + eng + ': ' + e);
    }
  }

  // Pasang setelah core + plugin game dimuat (scene pertama sudah dibuat,
  // seperti trans.js). Pesan pertama baru muncul setelah Title, jadi aman.
  var tries = 0;
  var iv = setInterval(function () {
    tries++;
    try {
      if (typeof SceneManager === 'undefined' || !SceneManager._scene) {
        if (tries > 1200) clearInterval(iv);
        return;
      }
      if (typeof Window_Message === 'undefined' || typeof Game_Message === 'undefined' ||
          typeof Window_Base === 'undefined') return;
      clearInterval(iv);
      install();
    } catch (e) {
      clearInterval(iv);
      log('gagal memasang: ' + e);
    }
  }, 100);
})();
