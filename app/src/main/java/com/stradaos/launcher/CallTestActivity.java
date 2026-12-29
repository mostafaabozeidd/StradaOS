package com.stradaos.launcher;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Página de la prueba de llamadas ({@link CallTest}). Solo se abre desde Ajustes → Sistema en StradaOS Prueba. */
public class CallTestActivity extends Activity {
    private float u = 1f;
    private CallTest test;
    private TextView toggle, log;
    private ScrollView scroll;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        I18n.init(this, Obd.prefs(this));
        test = CallTest.get(this);
        DisplayMetrics m = getResources().getDisplayMetrics();
        u = Math.min(Math.max(m.widthPixels, m.heightPixels) / 1024f, Math.min(m.widthPixels, m.heightPixels) / 600f);

        LinearLayout d = new LinearLayout(this);
        d.setOrientation(LinearLayout.VERTICAL);
        d.setBackgroundColor(Main.BG);
        d.setPadding(px(16), px(10), px(16), px(10));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(button("←", new Runnable() { public void run() { finish(); } }), new LinearLayout.LayoutParams(px(56), px(52)));
        TextView title = text(20);
        title.setText(I18n.t("Prueba de llamadas"));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(px(14), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        toggle = button("", new Runnable() { public void run() {
            if (test.running()) test.stop();
            else if (!test.canOverlay()) askOverlay();
            else test.start();
            refresh();
        } });
        head.addView(toggle, gap(190));
        head.addView(button(I18n.t("Ver ejemplo"), new Runnable() { public void run() {
            if (test.canOverlay()) test.showSample(); else askOverlay();
        } }), gap(190));
        d.addView(head);

        TextView help = text(16);
        help.setText(I18n.t("Toca Empezar y pide que te llamen. Después vuelve aquí y toma una foto de esta lista."));
        help.setPadding(0, px(10), 0, px(10));
        d.addView(help);

        scroll = new ScrollView(this);
        log = text(15);
        log.setTypeface(Typeface.MONOSPACE);
        scroll.addView(log);
        d.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(d);
    }

    @Override protected void onResume() {
        super.onResume();
        test.onLog = new Runnable() { public void run() { refresh(); } };
        refresh();
    }

    @Override protected void onPause() {
        test.onLog = null;
        super.onPause();
    }

    private void refresh() {
        toggle.setText(I18n.t(test.running() ? "Parar" : "Empezar"));
        log.setText(test.text());
        scroll.post(new Runnable() { public void run() { scroll.fullScroll(View.FOCUS_DOWN); } });
    }

    private void askOverlay() {
        Toast.makeText(this, I18n.t("Permite que StradaOS se muestre sobre otras apps y vuelve aquí"), Toast.LENGTH_LONG).show();
        try { startActivity(new Intent("android.settings.action.MANAGE_OVERLAY_PERMISSION", Uri.parse("package:" + getPackageName()))); }
        catch (Throwable e) {
            try { startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", Uri.parse("package:" + getPackageName()))); }
            catch (Throwable ignored) { }
        }
    }

    private int px(float v) { return Math.round(v * u); }

    private LinearLayout.LayoutParams gap(int w) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(w), px(52));
        p.leftMargin = px(10);
        return p;
    }

    private TextView text(float s) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, s * u);
        t.setTextColor(Main.TEXT);
        return t;
    }

    private TextView button(String s, final Runnable r) {
        TextView t = text(18);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Main.BTN);
        g.setCornerRadius(px(14));
        t.setBackgroundDrawable(g);
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return t;
    }
}
