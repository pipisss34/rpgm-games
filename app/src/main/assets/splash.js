
/*:
 * @target MV MZ
 * @plugindesc Universal Splash Screen for RPG Maker MV / MZ
 * [player] Dipakai RPGM Player sebagai splash.js. Diubah supaya aman
 * dimuat di <head> (tunggu core dulu), tidak tampil kalau game tidak
 * punya splash/cakman.png, dan tidak dobel kalau game sudah punya
 * plugin splash sendiri.
 * @author Custom
 *
 * @help
 * UNIVERSAL SPLASH SCREEN
 *
 * Folder:
 * www/splash/
 *
 * Contoh:
 * www/splash/cakman.png
 * www/splash/logo.png
 *
 * Format:
 * PNG, JPG, JPEG, WebP
 *
 * Tidak menggunakan ImageManager atau Bitmap.load.
 * Mendukung game dengan encrypted images.
 *
 * --------------------------------------------------
 * CONFIGURATION
 * --------------------------------------------------
 */

// ==========================================
// SPLASH IMAGES
// ==========================================

var SPLASH_IMAGES = [
    "cakman.png"
];

// Folder gambar (di luar img/)
var SPLASH_FOLDER = "splash/";

// ==========================================
// TIMING (FRAME)
// ==========================================

var SPLASH_FADE_IN = 60;
var SPLASH_WAIT = 150;
var SPLASH_FADE_OUT = 40;

// ==========================================
// DISPLAY SETTINGS
// ==========================================

// contain = seluruh gambar terlihat
// cover   = memenuhi layar, bisa terpotong
// stretch = memenuhi layar, bisa berubah proporsi
// original = ukuran asli di tengah

var SPLASH_FIT = "contain";

// ==========================================
// INPUT SETTINGS
// ==========================================

var SPLASH_SKIP_ENABLED = true;
var SPLASH_SKIP_DURING_FADE_IN = false;

// ==========================================
// IMAGE SETTINGS
// ==========================================

var SPLASH_BACKGROUND = "black";

// ==========================================
// INTERNAL
// ==========================================

var SPLASH_INIT = false;
var SPLASH_INDEX = 0;

var SPLASH_ENGINE =
    (typeof Utils !== "undefined" && Utils.RPGMAKER_NAME) || "Unknown";  // [player] Utils belum ada saat <head>


// ==========================================
// SCENE
// ==========================================


// [player] Preload gambar pertama: kalau tidak ada, jangan tampilkan splash sama sekali
var SPLASH_IMAGE_OK = null;
try {
    var _splashPre = new Image();
    _splashPre.onload = function() { SPLASH_IMAGE_OK = true; };
    _splashPre.onerror = function() { SPLASH_IMAGE_OK = false; };
    if (SPLASH_IMAGES.length > 0) _splashPre.src = SPLASH_FOLDER + SPLASH_IMAGES[0];
} catch (e) { SPLASH_IMAGE_OK = false; }

function splashGameHasPlugin() {
    try {
        if (Array.isArray(window.$plugins)) {
            for (var i = 0; i < $plugins.length; i++) {
                if ($plugins[i] && $plugins[i].status && /splash/i.test($plugins[i].name)) return true;
            }
        }
        if (window.PluginManager && Array.isArray(PluginManager._scripts)) {
            for (var j = 0; j < PluginManager._scripts.length; j++) {
                if (/splash/i.test(PluginManager._scripts[j])) return true;
            }
        }
    } catch (e) { /* abaikan */ }
    return false;
}

// [player] Semua yang butuh Scene_Base / SceneManager / Graphics ditunda
// sampai core dimuat. Plugin asli dimuat lewat PluginManager setelah core,
// tapi player menyuntikkannya di <head>, jadi tanpa penundaan ini script
// langsung crash (Scene_Base belum ada) dan splash tidak pernah jalan.
function installSplash() {
function UniversalSplash() {
    this.initialize.apply(this, arguments);
}

UniversalSplash.prototype =
    Object.create(Scene_Base.prototype);

UniversalSplash.prototype.constructor =
    UniversalSplash;


// ==========================================
// INITIALIZE
// ==========================================

UniversalSplash.prototype.initialize = function() {

    Scene_Base.prototype.initialize.call(this);

    this._image = null;
    this._bitmap = null;
    this._sprite = null;

    this._loaded = false;
    this._failed = false;
    this._finished = false;

    this._phase = "loading";
    this._timer = 0;

    this._fadeOpacity = 0;
};


// ==========================================
// CREATE
// ==========================================

UniversalSplash.prototype.create = function() {

    Scene_Base.prototype.create.call(this);

    this.createBackground();
    this.createSprite();
    this.loadSplashImage();
};


// ==========================================
// BACKGROUND
// ==========================================

UniversalSplash.prototype.createBackground = function() {

    var background = new Sprite();

    background.bitmap = new Bitmap(
        Graphics.width,
        Graphics.height
    );

    background.bitmap.fillAll(
        SPLASH_BACKGROUND
    );

    this.addChild(background);
};


// ==========================================
// SPRITE
// ==========================================

UniversalSplash.prototype.createSprite = function() {

    this._sprite = new Sprite();

    this._sprite.anchor.x = 0.5;
    this._sprite.anchor.y = 0.5;

    this._sprite.x = Graphics.width / 2;
    this._sprite.y = Graphics.height / 2;

    this._sprite.opacity = 0;

    this.addChild(this._sprite);
};


// ==========================================
// LOAD IMAGE
// ==========================================

UniversalSplash.prototype.loadSplashImage = function() {

    var self = this;

    if (SPLASH_INDEX >= SPLASH_IMAGES.length) {
        this._failed = true;
        return;
    }

    var filename = SPLASH_IMAGES[SPLASH_INDEX];

    var image = new Image();

    this._image = image;

    image.onload = function() {

        try {

            var bitmap = new Bitmap(
                image.naturalWidth || image.width,
                image.naturalHeight || image.height
            );

            bitmap._context.drawImage(
                image,
                0,
                0
            );

            bitmap._baseTexture.update();

            self._bitmap = bitmap;
            self._sprite.bitmap = bitmap;

            self.resizeSplash();

            self._loaded = true;
            self._phase = "fadeIn";
            self._timer = 0;

        } catch (error) {

            console.error(
                "[UniversalSplash] Bitmap error:",
                error
            );

            self._failed = true;
        }
    };

    image.onerror = function() {

        console.error(
            "[UniversalSplash] Cannot load:",
            SPLASH_FOLDER + filename
        );

        self._failed = true;
    };

    image.src = SPLASH_FOLDER + filename;
};


// ==========================================
// RESIZE / FIT
// ==========================================

UniversalSplash.prototype.resizeSplash = function() {

    if (!this._bitmap) return;

    var width = this._bitmap.width;
    var height = this._bitmap.height;

    var screenWidth = Graphics.width;
    var screenHeight = Graphics.height;

    var scaleX = screenWidth / width;
    var scaleY = screenHeight / height;

    switch (SPLASH_FIT) {

        case "contain":

            var contain = Math.min(
                scaleX,
                scaleY
            );

            this._sprite.scale.set(
                contain,
                contain
            );

            break;

        case "cover":

            var cover = Math.max(
                scaleX,
                scaleY
            );

            this._sprite.scale.set(
                cover,
                cover
            );

            break;

        case "stretch":

            this._sprite.scale.set(
                scaleX,
                scaleY
            );

            break;

        case "original":

            this._sprite.scale.set(1, 1);

            break;

        default:

            this._sprite.scale.set(
                Math.min(scaleX, scaleY),
                Math.min(scaleX, scaleY)
            );
    }

    this._sprite.x = screenWidth / 2;
    this._sprite.y = screenHeight / 2;
};


// ==========================================
// UPDATE
// ==========================================

UniversalSplash.prototype.update = function() {

    Scene_Base.prototype.update.call(this);

    if (this._finished) return;

    if (this._failed) {

        this.nextSplash();
        return;
    }

    if (!this._loaded) return;

    // Skip input
    if (
        SPLASH_SKIP_ENABLED &&
        (
            Input.isTriggered("ok") ||
            Input.isTriggered("cancel") ||
            TouchInput.isTriggered()
        )
    ) {

        if (
            this._phase !== "fadeIn" ||
            SPLASH_SKIP_DURING_FADE_IN
        ) {

            this._phase = "fadeOut";
            this._timer = 0;
        }
    }

    // Fade in
    if (this._phase === "fadeIn") {

        this._timer++;

        var duration = Math.max(
            1,
            SPLASH_FADE_IN
        );

        this._sprite.opacity = Math.min(
            255,
            (this._timer / duration) * 255
        );

        if (this._timer >= duration) {

            this._sprite.opacity = 255;

            this._phase = "wait";
            this._timer = 0;
        }
    }

    // Wait
    else if (this._phase === "wait") {

        this._timer++;

        if (this._timer >= SPLASH_WAIT) {

            this._phase = "fadeOut";
            this._timer = 0;
        }
    }

    // Fade out
    else if (this._phase === "fadeOut") {

        this._timer++;

        var duration = Math.max(
            1,
            SPLASH_FADE_OUT
        );

        this._sprite.opacity = Math.max(
            0,
            255 - (this._timer / duration) * 255
        );

        if (this._timer >= duration) {

            this._sprite.opacity = 0;

            this.nextSplash();
        }
    }
};


// ==========================================
// NEXT SPLASH
// ==========================================

UniversalSplash.prototype.nextSplash = function() {

    if (this._finished) return;

    this._finished = true;

    SPLASH_INDEX++;

    if (SPLASH_INDEX < SPLASH_IMAGES.length) {

        SceneManager.goto(UniversalSplash);

    } else {

        SceneManager.goto(Scene_Title);
    }
};


// ==========================================
// START
// ==========================================

UniversalSplash.prototype.start = function() {

    Scene_Base.prototype.start.call(this);

    SceneManager.clearStack();
};


// ==========================================
// SCENE MANAGER HOOK
// ==========================================

var _UniversalSplash_SceneManager_Goto =
    SceneManager.goto;

SceneManager.goto = function(sceneClass) {

    if (
        sceneClass === Scene_Title &&
        !SPLASH_INIT &&
        SPLASH_IMAGES.length > 0 &&
        SPLASH_IMAGE_OK !== false &&
        !splashGameHasPlugin()
    ) {

        SPLASH_INIT = true;
        SPLASH_INDEX = 0;

        _UniversalSplash_SceneManager_Goto.call(
            this,
            UniversalSplash
        );

    } else {

        _UniversalSplash_SceneManager_Goto.call(
            this,
            sceneClass
        );
    }
};

}  // installSplash

(function () {
    if (window.__rpgmSplashInstalled) return;
    window.__rpgmSplashInstalled = true;
    var tries = 0;
    var iv = setInterval(function () {
        tries++;
        try {
            if (typeof Scene_Base === "undefined" || typeof SceneManager === "undefined" ||
                typeof Graphics === "undefined" || typeof Scene_Title === "undefined") {
                if (tries > 600) clearInterval(iv);
                return;
            }
            clearInterval(iv);
            installSplash();
        } catch (e) {
            clearInterval(iv);
            try { console.error("[splash] gagal pasang: " + e); } catch (e2) {}
        }
    }, 100);
})();
