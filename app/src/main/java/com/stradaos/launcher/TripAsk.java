package com.stradaos.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * La pregunta de Casa y trabajo («¿Vas al trabajo?»): una ventana redonda con dos botones grandes y, por fuera, un anillo
 * que se va acortando. Si se acorta del todo sin que nadie toque nada, la respuesta es «Sí».
 *
 * El tiempo sale del reloj y no de una animación de Android: con las animaciones apagadas en la pantalla, una animación
 * termina al instante y la ruta empezaría sin dar tiempo a decir que no.
 */
class TripAsk extends Dialog {
    interface Answer { void on(boolean yes); }

    private static final int STEP_MS = 40;

    private final Activity owner;
    private final String title, sub;
    private final long totalMs;
    private final Answer answer;
    private final Handler h = new Handler();
    private long startAt;
    private boolean done, counted;
    private float S = 1f;
    private Ring ring;

    private final Runnable tick = new Runnable() { public void run() {
        float left = 1f - (SystemClock.elapsedRealtime() - startAt) / (float) totalMs;
        if (left <= 0) { finish(true); return; }
        ring.left = left;
        ring.invalidate();
        h.postDelayed(this, STEP_MS);
    }};

    /** title y sub ya vienen en el idioma del usuario. */
    TripAsk(Activity owner, String title, String sub, long totalMs, Answer answer) {
        super(owner, android.R.style.Theme_Translucent_NoTitleBar);
        this.owner = owner;
        this.title = title;
        this.sub = sub;
        this.totalMs = totalMs;
        this.answer = answer;
        setCanceledOnTouchOutside(false);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        // la misma pantalla completa de StradaOS: sin esto, las barras del sistema salen mientras dura la pregunta
        w.addFlags(owner.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_FULLSCREEN);
        w.getDecorView().setSystemUiVisibility(owner.getWindow().getDecorView().getSystemUiVisibility());
        DisplayMetrics dm = getContext().getResources().getDisplayMetrics();
        int sw = dm.widthPixels, sh = dm.heightPixels;
        S = sw >= sh ? Math.min(sw / 1024f, sh / 600f) : Math.min(sw / 600f, sh / 1024f);
        if (S <= 0) S = 1f;
        setContentView(content(), new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    @Override public void show() {
        try { super.show(); }
        catch (WindowManager.BadTokenException e) { Guard.note("pregunta que no se abrió: " + e.getMessage()); }
    }

    @Override protected void onStart() {
        super.onStart();
        if (!counted) { counted = true; Dlg.open++; Dlg.changed(); }
        startAt = SystemClock.elapsedRealtime();
        h.removeCallbacks(tick);
        h.post(tick);
    }

    @Override protected void onStop() {
        super.onStop();
        h.removeCallbacks(tick);
        if (counted) { counted = false; Dlg.open = Math.max(0, Dlg.open - 1); Dlg.changed(); }
    }

    /** Atrás es «No». */
    @Override public void onBackPressed() { finish(false); }

    private void finish(boolean yes) {
        if (done) return;
        done = true;
        close();
        answer.on(yes);
    }

    /** Se quita sin respuesta (StradaOS dejó de verse). */
    void close() {
        done = true;
        h.removeCallbacks(tick);
        try { dismiss(); } catch (Throwable ignored) { }
    }

    private int px(float v) { return Math.round(v * S); }

    private View content() {
        Context c = getContext();
        FrameLayout all = new FrameLayout(c);
        all.setBackgroundColor(0x99000000);
        all.setClickable(true);   // un toque por fuera no hace nada: podría ser sin querer

        ring = new Ring(c);
        all.addView(ring, new FrameLayout.LayoutParams(px(510), px(510), Gravity.CENTER));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView t = text(title, 32, Main.TEXT, true);
        fit(t, 350);
        col.addView(t);
        View line = new View(c);
        GradientDrawable lg = new GradientDrawable();
        lg.setColor(Main.RED);
        lg.setCornerRadius(px(2));
        line.setBackground(lg);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(px(38), px(4));
        llp.topMargin = px(13);
        llp.bottomMargin = px(13);
        col.addView(line, llp);
        TextView st = text(sub, 19, Main.SOFT, false);
        st.setMaxLines(3);
        col.addView(st, new LinearLayout.LayoutParams(px(320), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout btns = new LinearLayout(c);
        btns.addView(button("Sí", Main.RED, Color.WHITE, true), new LinearLayout.LayoutParams(px(146), px(146)));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(px(146), px(146));
        nlp.leftMargin = px(26);
        btns.addView(button("No", Main.BTN, Main.TEXT, false), nlp);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = px(24);
        col.addView(btns, blp);
        all.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        return all;
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView v = new TextView(getContext());
        v.setText(s);
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * S * Main.FONT);
        v.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        v.setGravity(Gravity.CENTER);
        v.setIncludeFontPadding(false);
        return v;
    }

    /** En una línea, más pequeño si no cabe (otros idiomas, letra grande). */
    private void fit(TextView v, float room) {
        v.setSingleLine(true);
        float need = v.getPaint().measureText(v.getText().toString());
        if (need > px(room)) v.setTextSize(TypedValue.COMPLEX_UNIT_PX, v.getTextSize() * px(room) / need);
    }

    private View button(String label, int color, int ink, final boolean yes) {
        TextView v = text(I18n.t(label), 30, ink, true);
        fit(v, 118);
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_pressed}, oval(Dlg.pressedOf(color)));
        d.addState(new int[0], oval(color));
        v.setBackground(d);
        v.setClickable(true);
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { finish(yes); } });
        return v;
    }

    private static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /** El círculo de la ventana y, por fuera, lo que queda de tiempo. */
    private class Ring extends View {
        float left = 1f;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Ring(Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, thick = 12 * S, rr = cx - thick / 2 - 1;
            p.setStyle(Paint.Style.FILL);
            p.setColor(Main.CARD);
            c.drawCircle(cx, cy, 231 * S, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1, S));
            p.setColor(Main.LIGHT ? 0x1A000000 : 0x26FFFFFF);
            c.drawCircle(cx, cy, 231 * S, p);
            p.setStrokeWidth(thick);
            p.setColor(0x33FFFFFF);
            c.drawCircle(cx, cy, rr, p);
            p.setColor(Main.RED);
            p.setStrokeCap(Paint.Cap.ROUND);
            r.set(cx - rr, cy - rr, cx + rr, cy + rr);
            c.drawArc(r, -90, 360 * left, false, p);
            p.setStrokeCap(Paint.Cap.BUTT);
        }
    }
}
