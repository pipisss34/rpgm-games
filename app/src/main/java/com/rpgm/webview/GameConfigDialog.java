package com.rpgm.webview;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

/** Pengaturan per game (dibuka dari launcher): nama, terjemahan, tombol virtual. */
final class GameConfigDialog {

    private GameConfigDialog() {
    }

    private static int dp(Activity a, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()));
    }

    private static CheckBox check(Activity a, String label, boolean on) {
        CheckBox cb = new CheckBox(a);
        cb.setText(label);
        cb.setTextColor(Color.WHITE);
        cb.setPadding(dp(a, 8), dp(a, 6), dp(a, 8), dp(a, 6));
        cb.setChecked(on);
        return cb;
    }

    private static TextView head(Activity a, String t) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextColor(Color.rgb(255, 216, 102));
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        v.setPadding(dp(a, 8), dp(a, 14), 0, dp(a, 2));
        return v;
    }

    static void show(Activity a, GameStore.Game g, Runnable onChanged) {
        final SharedPreferences tp = a.getSharedPreferences("trans_" + g.id, Activity.MODE_PRIVATE);
        final SharedPreferences pp = a.getSharedPreferences("pad_" + g.id, Activity.MODE_PRIVATE);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 18), dp(a, 8), dp(a, 18), dp(a, 8));

        box.addView(head(a, "NAMA TAMPILAN"));
        final EditText name = new EditText(a);
        name.setText(g.title);
        name.setSingleLine();
        name.setTextColor(Color.WHITE);
        box.addView(name);

        box.addView(head(a, "TERJEMAHAN OTOMATIS"));
        final CheckBox cbOn = check(a, "Terjemahan aktif", tp.getBoolean("on", true));
        final CheckBox cbJa = check(a, "Terjemahkan teks Jepang", tp.getBoolean("ja", true));
        final CheckBox cbEn = check(a, "Terjemahkan teks Inggris", tp.getBoolean("en", true));
        final CheckBox cbZh = check(a, "Terjemahkan teks Mandarin", tp.getBoolean("zh", true));
        final CheckBox cbWrap = check(a, "Pecah baris teks otomatis", tp.getBoolean("wrap", true));
        box.addView(cbOn);
        box.addView(cbJa);
        box.addView(cbEn);
        box.addView(cbZh);
        box.addView(cbWrap);

        final String[] lang = {tp.getString("tl", defaultLang())};
        final Button langBtn = new Button(a);
        langBtn.setAllCaps(false);
        Runnable setLabel = () -> {
            String n = lang[0];
            for (String[] e : MainActivity.TR_LANGS) if (e[0].equals(lang[0])) n = e[1];
            langBtn.setText("Bahasa tujuan: " + n);
        };
        setLabel.run();
        langBtn.setOnClickListener(v -> {
            String[] names = new String[MainActivity.TR_LANGS.length];
            int sel = 0;
            for (int i = 0; i < names.length; i++) {
                names[i] = MainActivity.TR_LANGS[i][1];
                if (MainActivity.TR_LANGS[i][0].equals(lang[0])) sel = i;
            }
            new AlertDialog.Builder(a)
                    .setTitle("Bahasa tujuan")
                    .setSingleChoiceItems(names, sel, (d, which) -> {
                        lang[0] = MainActivity.TR_LANGS[which][0];
                        setLabel.run();
                        d.dismiss();
                    })
                    .show();
        });
        box.addView(langBtn);

        box.addView(head(a, "TOMBOL VIRTUAL"));
        final CheckBox cbHide = check(a, "Sembunyikan tombol saat game dimulai", pp.getBoolean("hidden", false));
        box.addView(cbHide);
        Button reset = new Button(a);
        reset.setAllCaps(false);
        reset.setText("Reset tata letak tombol game ini");
        reset.setOnClickListener(v -> {
            SharedPreferences.Editor ed = pp.edit();
            for (String k : new ArrayList<>(pp.getAll().keySet())) {
                if (k.startsWith("ov.") || k.startsWith("hid.")) ed.remove(k);
            }
            ed.apply();
            Toast.makeText(a, "Tata letak tombol direset", Toast.LENGTH_SHORT).show();
        });
        box.addView(reset);
        TextView tip = new TextView(a);
        tip.setText("Edit tata letak: di dalam game, tahan ikon mata > Pengaturan tombol > Edit tata letak.");
        tip.setTextColor(Color.argb(170, 255, 255, 255));
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tip.setPadding(dp(a, 8), dp(a, 6), dp(a, 8), 0);
        box.addView(tip);

        ScrollView sv = new ScrollView(a);
        sv.addView(box);
        new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Pengaturan: " + g.title)
                .setView(sv)
                .setPositiveButton("Simpan", (d, w) -> {
                    tp.edit().putBoolean("on", cbOn.isChecked()).putString("tl", lang[0])
                            .putBoolean("ja", cbJa.isChecked()).putBoolean("en", cbEn.isChecked())
                            .putBoolean("zh", cbZh.isChecked()).putBoolean("wrap", cbWrap.isChecked()).apply();
                    pp.edit().putBoolean("hidden", cbHide.isChecked()).apply();
                    String nn = name.getText().toString().trim();
                    if (!nn.isEmpty() && !nn.equals(g.title)) {
                        g.title = nn;
                        GameStore.put(a, g);
                    }
                    if (onChanged != null) onChanged.run();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static String defaultLang() {
        String l = Locale.getDefault().getLanguage();
        if ("in".equals(l)) l = "id";
        for (String[] e : MainActivity.TR_LANGS) if (e[0].equals(l)) return l;
        return "id";
    }
}
