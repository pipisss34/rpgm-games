//=============================================================================
// Cakmantl_AutoWordWrap.js -- dipakai RPGM Player sebagai autowrap-mv.js
// Dipasang otomatis oleh autowrap.js hanya untuk game MV yang belum punya
// plugin wrap sendiri. Hormati pengaturan: window.__rpgmAutoWrapOff.
//=============================================================================
/*:
 * @plugindesc Auto word wrap untuk Message Window (ringan, tanpa parameter, tanpa core).
 * @author Cakmantl
 *
 * @help
 * Pasang plugin ini dan selesai. Teks pesan otomatis pindah baris
 * saat kata berikutnya melebihi lebar window (face ikut diperhitungkan).
 * Escape code (\C, \I, \V, dll) tidak dihitung sebagai lebar teks.
 * Tidak ada parameter, tidak ada command, tidak butuh plugin lain.
 */

(function() {
    'use strict';

    var _processCharacter = Window_Message.prototype.processCharacter;

    Window_Message.prototype.processCharacter = function(textState) {
        if (window.__rpgmAutoWrapOff) { _processCharacter.call(this, textState); return; }
        var text = textState.text;
        var i = textState.index;
        if (text[i] === ' ' && textState.x > textState.left) {
            var w = this.textWidth(' ');
            for (var j = i + 1; j < text.length; j++) {
                var c = text[j];
                if (c === ' ' || c === '\n') break;
                if (c === '\x1b') {
                    var m = /^\x1b([A-Za-z]+|[.|^!<>{}$\\])(?:\[(\d+)\])?/.exec(text.substr(j, 24));
                    if (m) {
                        if (m[1].toUpperCase() === 'I') w += Window_Base._iconWidth + 4;
                        j += m[0].length - 1;
                        continue;
                    }
                }
                w += this.textWidth(c);
            }
            if (textState.x + w > this.contentsWidth()) {
                textState.text = text.slice(0, i) + '\n' + text.slice(i + 1);
            }
        }
        _processCharacter.call(this, textState);
    };
    window.__rpgmAutoWrap = 'MV';
})();
