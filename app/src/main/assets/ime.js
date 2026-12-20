/*
 * ime.js - kompatibilitas input untuk WebView:
 * 1) kolom input/textarea HTML -> dialog teks native Android (keyboard pasti muncul)
 * 2) PIXI: ketukan jari ('tap') juga memicu 'click' (plugin yang hanya dengar 'click')
 */
(function (w) {
  'use strict';
  if (w.__imeHelper) return;
  w.__imeHelper = true;
  var B = w.AndroidIME;

  // ---- window.chrome: ada di Chrome desktop/NW.js, tidak ada di Android WebView
  if (typeof w.chrome === 'undefined') {
    w.chrome = {
      app: { isInstalled: false }, runtime: {}, webstore: {},
      loadTimes: function () { return {}; }, csi: function () { return {}; }
    };
  }

  // ---- diagnosa audio (muncul di Log error JS)
  function aerr(m) { try { console.error('[audio] ' + m); } catch (e) { /* abaikan */ } }
  function lerr(m) { try { console.error('[load] ' + m); } catch (e) { /* abaikan */ } }
  w.addEventListener('error', function (e) {
    var t = e && e.target;
    if (t && t !== w && (t.src || t.href)) lerr('resource gagal ' + (t.src || t.href));
  }, true);
  w.addEventListener('unhandledrejection', function (e) {
    var r = e && e.reason;
    lerr('promise ditolak: ' + (r && (r.stack || r.message) || r));
  });
  var audioOk = 0;
  if (w.XMLHttpRequest) {
    var XO = w.XMLHttpRequest.prototype.open;
    w.XMLHttpRequest.prototype.open = function (m, u) {
      var url = String(u);
      if (!/\.(ogg|m4a|mp3|wav|rpgmvo|rpgmvm|rpgmvw)(\?|$)/i.test(url)) {
        var x0 = this;
        x0.addEventListener('loadend', function () {
          if (x0.status === 0 || x0.status >= 400) lerr('XHR ' + x0.status + ' ' + url);
        });
      }
      if (/\.(ogg|m4a|mp3|wav|rpgmvo|rpgmvm|rpgmvw)(\?|$)/i.test(url)) {
        var x = this;
        x.addEventListener('loadend', function () {
          if (x.status >= 200 && x.status < 300) audioOk++;
          else aerr('XHR ' + x.status + ' ' + url);
        });
      }
      return XO.apply(this, arguments);
    };
  }
  if (w.fetch) {
    var FO = w.fetch;
    w.fetch = function (u) {
      var url = String((u && u.url) || u);
      var isA = /\.(ogg|m4a|mp3|wav|rpgmvo|rpgmvm|rpgmvw)(\?|$)/i.test(url);
      var pr = FO.apply(this, arguments);
      if (!isA) {
        pr.then(function (r) { if (!r.ok) lerr('fetch ' + r.status + ' ' + url); },
                function (e) { lerr('fetch gagal ' + url + ' ' + e); });
      }
      if (isA) {
        pr.then(function (r) {
          if (r.ok) audioOk++; else aerr('fetch ' + r.status + ' ' + url);
        }, function (e) { aerr('fetch gagal ' + url + ' ' + e); });
      }
      return pr;
    };
  }
  function report(tag) {
    var p = [];
    try { ctxs.forEach(function (c, i) { p.push('ctx' + i + '=' + c.state); }); } catch (e) { /* abaikan */ }
    p.push('audio_ok=' + audioOk);
    try {
      var AM = w.AudioManager, WA = w.WebAudio;
      if (AM) p.push('bgm=' + AM.bgmVolume + ' se=' + AM.seVolume + ' bgs=' + AM.bgsVolume + ' me=' + AM.meVolume + ' master=' + AM.masterVolume);
      if (WA) p.push('hasCtx=' + !!WA._context + (WA._context ? ' wastate=' + WA._context.state : '') + (AM && AM.audioFileExt ? ' ext=' + AM.audioFileExt() : ''));
      if (AM && AM._currentBgm) p.push('bgmName=' + AM._currentBgm.name);
      if (w.Utils) p.push('isNwjs=' + w.Utils.isNwjs());
    } catch (e3) { p.push('err ' + e3); }
    aerr(tag + ' ' + p.join(' | '));
  }
  setTimeout(function () { report('t=8s'); }, 8000);
  setTimeout(function () { report('t=25s'); }, 25000);

  // ---- StorageManager.loadObject: file simpan yang belum ada harus REJECT (seperti di NW.js),
  // bukan resolve null (perilaku mode browser MZ). Plugin simpan-data (mis. achievement) bergantung pada ini.
  (function () {
    var tries = 0;
    var t = setInterval(function () {
      tries++;
      var SM = w.StorageManager;
      if (SM && typeof SM.loadObject === 'function') {
        clearInterval(t);
        if (SM.loadObject.__nf) return;
        var lo = SM.loadObject;
        SM.loadObject = function () {
          return lo.apply(this, arguments).then(function (v) {
            if (v === null || v === undefined) throw new Error('file simpan tidak ditemukan');
            return v;
          });
        };
        SM.loadObject.__nf = true;
      } else if (tries > 4000) clearInterval(t);
    }, 5);
  })();

  // ---- penjaga plugin achievement: nilai null (data belum ada) jangan sampai menjatuhkan layar judul
  (function () {
    var tries = 0;
    var t = setInterval(function () {
      tries++;
      var GS = w.Game_System;
      if (GS && GS.prototype && GS.prototype.checkAchievement) {
        clearInterval(t);
        ['checkAchievement', 'syncAchievementIndex'].forEach(function (n) {
          var f = GS.prototype[n];
          if (typeof f !== 'function' || f.__guard) return;
          var g = function () {
            try { return f.apply(this, arguments); }
            catch (e) { aerr('achievement ' + n + ' diabaikan: ' + e); }
          };
          g.__guard = true;
          GS.prototype[n] = g;
        });
      } else if (tries > 600) clearInterval(t);
    }, 100);
  })();

  // ---- WebAudio: bungkus AudioContext, lalu bangunkan paksa kalau 'suspended'
  var ctxs = [];
  ['AudioContext', 'webkitAudioContext'].forEach(function (n) {
    var A = w[n];
    if (!A || A.__wrapped) return;
    var W = function () {
      var c = new (Function.prototype.bind.apply(A, [null].concat([].slice.call(arguments))))();
      ctxs.push(c);
      try {
        var dd = c.decodeAudioData;
        c.decodeAudioData = function (buf, ok, fail) {
          var p;
          try {
            p = dd.call(c, buf, ok, function (e) {
              aerr('decode GAGAL (' + (buf && buf.byteLength) + ' byte)');
              if (fail) fail(e);
            });
          } catch (x) { aerr('decode exception ' + x); throw x; }
          if (p && p.catch) p.catch(function (e) { aerr('decode GAGAL: ' + e); });
          return p;
        };
      } catch (e2) { /* abaikan */ }
      return c;
    };
    W.prototype = A.prototype;
    W.__wrapped = true;
    w[n] = W;
  });
  function wake() {
    for (var i = 0; i < ctxs.length; i++) {
      try { if (ctxs[i].state === 'suspended') ctxs[i].resume(); } catch (e) { /* abaikan */ }
    }
  }
  setInterval(wake, 400);
  ['touchstart', 'pointerdown', 'mousedown', 'keydown'].forEach(function (n) {
    document.addEventListener(n, wake, true);
  });

  // ---- 2) tap -> click (aman dari dobel: abaikan click kedua pada objek yang sama < 120 ms)
  function patchPixi() {
    var P = w.PIXI;
    var IM = P && P.interaction && P.interaction.InteractionManager;
    if (!IM) return false;
    var proto = IM.prototype;
    if (proto.__clickPatched || typeof proto.dispatchEvent !== 'function') return true;
    var d = proto.dispatchEvent;
    proto.dispatchEvent = function (o, e, data) {
      var now = Date.now();
      if (e === 'click') {
        if (o.__ck && now - o.__ck < 120) { o.__ck = 0; return; }
        o.__ck = now;
        return d.call(this, o, e, data);
      }
      d.call(this, o, e, data);
      if (e === 'tap' && data && !data.stopped && !(o.__ck && now - o.__ck < 120)) {
        o.__ck = now;
        d.call(this, o, 'click', data);
      }
    };
    proto.__clickPatched = true;
    return true;
  }
  var tries = 0;
  (function poll() { if (!patchPixi() && tries++ < 400) setTimeout(poll, 50); })();

  // ---- 1) input HTML -> dialog native
  // ---- sinyal "game siap" ke splash native: scene sesudah boot yang sudah
  // aktif dan selesai loading (isReady), bukan scene splash/logo perantara.
  // Sinyal terlalu awal membuat splash hilang lalu layar hitam lama.
  var sentReady = false;
  function sendReady() {
    if (sentReady) return;
    sentReady = true;
    try { if (B && B.ready) B.ready(); } catch (e) { /* abaikan */ }
  }
  var rt = setInterval(function () {
    try {
      if (typeof SceneManager === 'undefined' || typeof Scene_Boot === 'undefined') return;
      var sc = SceneManager._scene;
      if (!sc || (sc instanceof Scene_Boot) || !sc._active) return;
      var name = (sc.constructor && sc.constructor.name) || '';
      if (/splash|madewith|logo/i.test(name)) return;
      if (typeof sc.isReady === 'function' && !sc.isReady()) return;
      clearInterval(rt);
      setTimeout(sendReady, 150);
    } catch (e) { /* abaikan */ }
  }, 100);
  // bukan MV/MZ (tidak ada SceneManager): anggap siap 2,5 detik setelah halaman selesai dimuat
  w.addEventListener('load', function () {
    setTimeout(function () { if (typeof SceneManager === 'undefined') sendReady(); }, 2500);
  });

  if (!B) return;
  function editable(t) {
    if (!t || !t.tagName) return false;
    var n = t.tagName;
    if (n === 'TEXTAREA' || t.isContentEditable) return true;
    return n === 'INPUT' && !/^(button|checkbox|radio|range|submit|image|file|color|reset)$/i.test(t.type || 'text');
  }
  var busy = false, cur = null;
  w.__imeResult = function (text) {
    var el = cur;
    cur = null;
    setTimeout(function () { busy = false; }, 300);
    if (!el) return;
    if (text !== null && text !== undefined) {
      try {
        el.value = text;
        el.dispatchEvent(new Event('input', { bubbles: true }));
        el.dispatchEvent(new Event('change', { bubbles: true }));
      } catch (e) { /* abaikan */ }
    }
    try { el.blur(); } catch (e2) { /* abaikan */ }
  };
  function open(el) {
    if (busy) return;
    busy = true;
    cur = el;
    var hint = el.placeholder || el.getAttribute('aria-label') || 'Masukkan teks';
    try {
      B.edit(String(el.value || ''), el.maxLength > 0 ? el.maxLength : 0, String(hint));
    } catch (e) { busy = false; cur = null; }
  }
  document.addEventListener('focusin', function (e) { if (editable(e.target)) open(e.target); }, true);
})(window);
