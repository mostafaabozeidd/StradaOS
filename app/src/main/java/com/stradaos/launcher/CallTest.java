package com.stradaos.launcher;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/**
 * Prueba de llamadas (solo StradaOS Prueba): averigua si en esta pantalla StradaOS puede ver, contestar y colgar las
 * llamadas del celular y tapar la pantalla de llamadas de fábrica. Usa el perfil de manos libres de Android
 * (BluetoothHeadsetClient, API oculta: por reflexión). No toca ni desactiva la app Bluetooth de fábrica.
 *
 * Solo funciona desde que se toca «Empezar» hasta «Parar» o hasta que se cierre StradaOS: no queda guardado.
 * Los números se anotan recortados (dos últimos dígitos) porque el registro se comparte en una foto.
 */
final class CallTest {
    private static final int PROFILE = 16;   // BluetoothProfile.HEADSET_CLIENT (oculto)
    private static final String CALL_CHANGED = "android.bluetooth.headsetclient.profile.action.AG_CALL_CHANGED";
    private static final String CONN_CHANGED = "android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED";
    private static final String[] BOOKS = {"com.autochips.bluetooth.contacts", "com.autochips.bluetooth.contactsData", "com.autochips.bluetooth.calllog"};
    static final int ACTIVE = 0, HELD = 1, DIALING = 2, ALERTING = 3, INCOMING = 4, WAITING = 5, TERMINATED = 7;

    private static CallTest one;

    static synchronized CallTest get(Context c) {
        if (one == null) one = new CallTest(c.getApplicationContext());
        return one;
    }

    private final Context app;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LinkedList<String> log = new LinkedList<String>();
    private Handler bg;
    private volatile boolean on;
    private volatile Object client;
    // solo en el hilo de trabajo
    private BluetoothDevice dev;
    private Object call;
    private int lastState = -1, fails;
    // solo en el hilo principal
    private LinearLayout win;
    private TextView winState, winNumber, winAnswer;
    private boolean hidden, sample;
    Runnable onLog;

    private CallTest(Context c) { app = c; }

    boolean running() { return on; }

    // ── registro ──

    private void log(String m) {
        synchronized (log) {
            log.addLast(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + m);
            while (log.size() > 60) log.removeFirst();
        }
        android.util.Log.i("StradaCall", m);
        ui.post(new Runnable() { public void run() { if (onLog != null) onLog.run(); } });
    }

    String text() {
        StringBuilder b = new StringBuilder();
        synchronized (log) { for (String l : log) b.append(l).append('\n'); }
        return b.toString();
    }

    private static String why(Throwable e) {
        if (e instanceof InvocationTargetException && e.getCause() != null) e = e.getCause();
        return e.getClass().getSimpleName() + ": " + e.getMessage();
    }

    static String mask(String n) {
        if (n == null || n.length() == 0) return "(no number)";
        return n.length() < 3 ? "**" : "***" + n.substring(n.length() - 2);
    }

    static String stateName(int s) {
        switch (s) {
            case ACTIVE: return "ACTIVE";
            case HELD: return "HELD";
            case DIALING: return "DIALING";
            case ALERTING: return "ALERTING";
            case INCOMING: return "INCOMING";
            case WAITING: return "WAITING";
            case TERMINATED: return "TERMINATED";
            default: return "state " + s;
        }
    }

    // ── empezar y parar ──

    void start() {
        if (on) return;
        on = true;
        HandlerThread t = new HandlerThread("StradaCall");
        t.start();
        bg = new Handler(t.getLooper());
        log("START  Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        log("Show over apps: " + (canOverlay() ? "OK" : "NOT ALLOWED"));
        IntentFilter f = new IntentFilter(CALL_CHANGED);
        f.addAction(CONN_CHANGED);
        app.registerReceiver(changes, f);
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        if (ad == null || !ad.isEnabled()) log("Bluetooth: OFF or not Android's");
        else {
            boolean asked = false;
            try { asked = ad.getProfileProxy(app, proxy, PROFILE); } catch (Throwable e) { log("Calls service: " + why(e)); }
            if (!asked) log("Calls service: REFUSED");
        }
        final Handler b = bg;
        b.post(new Runnable() { public void run() { books(); } });
        b.postDelayed(poll, 1000);
    }

    void stop() {
        if (!on) return;
        on = false;
        try { app.unregisterReceiver(changes); } catch (Throwable ignored) { }
        final Object c = client;
        client = null;
        if (c != null) try { BluetoothAdapter.getDefaultAdapter().closeProfileProxy(PROFILE, (BluetoothProfile) c); } catch (Throwable ignored) { }
        final Handler b = bg;
        b.removeCallbacksAndMessages(null);
        b.post(new Runnable() { public void run() {
            dev = null; call = null; lastState = -1; fails = 0;
            b.getLooper().quit();
        } });
        hide();
        log("STOP");
    }

    private final BluetoothProfile.ServiceListener proxy = new BluetoothProfile.ServiceListener() {
        public void onServiceConnected(int p, BluetoothProfile b) {
            if (!on) { try { BluetoothAdapter.getDefaultAdapter().closeProfileProxy(p, b); } catch (Throwable ignored) { } return; }
            client = b;
            log("Calls service: OK");
            for (String n : new String[]{"getCurrentCalls", "acceptCall", "rejectCall", "terminateCall", "dial"}) {
                Method m = method(b, n);
                if (m == null) log("  " + n + ": MISSING");
            }
            refreshSoon();
        }
        public void onServiceDisconnected(int p) { client = null; log("Calls service: LOST"); }
    };

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            if (CALL_CHANGED.equals(i.getAction())) log("Signal: call changed");
            else log("Signal: phone connection " + i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1));
            refreshSoon();
        }
    };

    private void refreshSoon() {
        final Handler b = bg;
        if (on && b != null) b.post(new Runnable() { public void run() { if (on) refresh(); } });
    }

    private final Runnable poll = new Runnable() {
        public void run() {
            if (!on) return;
            refresh();
            bg.postDelayed(this, call != null ? 1000 : 2000);
        }
    };

    // ── llamadas (hilo de trabajo) ──

    private static Method method(Object o, String name) {
        if (o == null) return null;
        for (Method m : o.getClass().getMethods()) if (m.getName().equals(name)) return m;
        return null;
    }

    /** Llena los parámetros por tipo: algunas marcas cambian la cantidad. */
    private static Object invoke(Object o, String name, BluetoothDevice d, Object call) throws Exception {
        Method m = method(o, name);
        if (m == null) throw new NoSuchMethodException(name);
        Class<?>[] t = m.getParameterTypes();
        Object[] a = new Object[t.length];
        for (int i = 0; i < t.length; i++) {
            if (t[i] == BluetoothDevice.class) a[i] = d;
            else if (t[i] == int.class) a[i] = 0;
            else if (t[i] == boolean.class) a[i] = false;
            else if (call != null && t[i].isInstance(call)) a[i] = call;
        }
        m.setAccessible(true);
        return m.invoke(o, a);
    }

    private void refresh() {
        Object c = client;
        if (c == null) return;
        try {
            List<BluetoothDevice> ds = ((BluetoothProfile) c).getConnectedDevices();
            BluetoothDevice d = ds == null || ds.isEmpty() ? null : ds.get(0);
            if ((d == null) != (dev == null)) log("Phone: " + (d == null ? "not connected" : "CONNECTED"));
            dev = d;
            Object found = null;
            int state = -1;
            if (d != null) {
                Object l = invoke(c, "getCurrentCalls", d, null);
                if (l instanceof List) for (Object x : (List<?>) l) {
                    int s = (Integer) invoke(x, "getState", null, null);
                    if (s == TERMINATED) continue;
                    // la que está entrando manda sobre la que ya está en curso
                    if (found == null || s == INCOMING || s == WAITING) { found = x; state = s; }
                }
            }
            fails = 0;
            call = found;
            final String n = found == null ? null : (String) invoke(found, "getNumber", null, null);
            if (state != lastState) {
                log(found == null ? "Call: ended" : "Call: " + stateName(state) + "  " + mask(n));
                final boolean fresh = lastState == -1;
                lastState = state;
                final int s = state;
                ui.post(new Runnable() { public void run() { paint(s, n, fresh); } });
            }
        } catch (Throwable e) {
            if (++fails == 1 || fails % 30 == 0) log("Reading calls: " + why(e));
            if (fails == 3) {   // sin datos no se deja la ventana tapando la de fábrica
                call = null; lastState = -1;
                ui.post(new Runnable() { public void run() { hide(); } });
            }
        }
    }

    private void act(final boolean answer) {
        final Handler b = bg;
        if (!on || b == null) return;
        b.post(new Runnable() { public void run() {
            Object c = client;
            if (c == null || dev == null) { log("Button: no phone"); return; }
            String m = answer ? "acceptCall" : lastState == INCOMING || lastState == WAITING ? "rejectCall" : "terminateCall";
            try { log("Button: " + m + " = " + invoke(c, m, dev, call)); }
            catch (Throwable e) { log("Button: " + m + "  " + why(e)); }
        } });
    }

    // ── contactos: solo si se pueden leer y cuántos hay; no se anota ningún nombre ──

    private void books() {
        for (String a : BOOKS) {
            String n = a.substring(a.lastIndexOf('.') + 1);
            try {
                ProviderInfo p = app.getPackageManager().resolveContentProvider(a, 0);
                if (p == null) { log("Names (" + n + "): not found"); continue; }
                if (!p.exported) { log("Names (" + n + "): closed by the factory"); continue; }
                if (p.readPermission != null) log("Names (" + n + ") needs " + p.readPermission);
                Cursor q = app.getContentResolver().query(Uri.parse("content://" + a), null, null, null, null);
                if (q == null) { log("Names (" + n + "): no answer"); continue; }
                try { log("Names (" + n + "): OK, " + q.getCount() + " rows, " + java.util.Arrays.toString(q.getColumnNames())); }
                finally { q.close(); }
            } catch (Throwable e) { log("Names (" + n + "): " + why(e)); }
        }
    }

    // ── ventana encima de todo (hilo principal) ──

    boolean canOverlay() { return Modern.canOverlay(app); }

    void showSample() {
        if (win != null) return;
        sample = true;
        hidden = false;
        show(INCOMING, "0100 000 0000");
    }

    private void paint(int state, String number, boolean fresh) {
        if (!on || state == -1) { hide(); return; }
        if (sample) hide();
        if (fresh) {
            hidden = false;
            // la de fábrica puede salir un poco después: se vuelve a subir la nuestra una sola vez
            ui.postDelayed(raise, 1500);
        }
        if (!hidden) show(state, number);
    }

    private final Runnable raise = new Runnable() { public void run() {
        if (win == null || sample) return;
        try { wm().removeView(win); wm().addView(win, params()); }
        catch (Throwable e) { log("Our screen: " + why(e)); win = null; }
    } };

    private WindowManager wm() { return (WindowManager) app.getSystemService(Context.WINDOW_SERVICE); }

    private static WindowManager.LayoutParams params() {
        // sin foco: los botones del timón y de la pantalla siguen llegando a donde siempre
        return new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            Build.VERSION.SDK_INT >= 26 ? 2038 /* TYPE_APPLICATION_OVERLAY */ : 2002 /* TYPE_PHONE */,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.OPAQUE);
    }

    private void show(int state, String number) {
        if (win == null) {
            LinearLayout w = build();
            try { wm().addView(w, params()); win = w; if (!sample) log("Our screen: shown"); }
            catch (Throwable e) { log("Our screen: " + why(e)); sample = false; return; }
        }
        boolean in = state == INCOMING || state == WAITING;
        winState.setText(I18n.t(in ? "Llamada entrante" : state == DIALING || state == ALERTING ? "Llamando…" : "En llamada"));
        winNumber.setText(number == null || number.length() == 0 ? I18n.t("Número privado") : number);
        winAnswer.setVisibility(in ? View.VISIBLE : View.GONE);
    }

    private void hide() {
        ui.removeCallbacks(raise);
        sample = false;
        if (win == null) return;
        try { wm().removeView(win); } catch (Throwable ignored) { }
        win = null;
    }

    private LinearLayout build() {
        DisplayMetrics m = app.getResources().getDisplayMetrics();
        final float u = Math.min(Math.max(m.widthPixels, m.heightPixels) / 1024f, Math.min(m.widthPixels, m.heightPixels) / 600f);
        LinearLayout w = new LinearLayout(app);
        w.setOrientation(LinearLayout.VERTICAL);
        w.setGravity(Gravity.CENTER);
        w.setBackgroundColor(Main.BG);
        winState = label(u, 24, Main.TEXT);
        winNumber = label(u, 48, Main.TEXT);
        w.addView(winState);
        w.addView(winNumber);
        LinearLayout r = new LinearLayout(app);
        r.setGravity(Gravity.CENTER);
        r.setPadding(0, Math.round(50 * u), 0, Math.round(30 * u));
        winAnswer = button(u, "Contestar", 0xFF1E9E4A, new Runnable() { public void run() { if (sample) hide(); else act(true); } });
        r.addView(winAnswer, size(u));
        r.addView(button(u, "Colgar", 0xFFC62828, new Runnable() { public void run() { if (sample) hide(); else act(false); } }), size(u));
        w.addView(r);
        w.addView(button(u, "Ocultar y ver la pantalla de fábrica", Main.BTN, new Runnable() { public void run() {
            if (!sample) log("Our screen: hidden by hand");
            hidden = true;
            hide();
        } }), new LinearLayout.LayoutParams(Math.round(500 * u), Math.round(64 * u)));
        return w;
    }

    private static LinearLayout.LayoutParams size(float u) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Math.round(280 * u), Math.round(100 * u));
        p.leftMargin = p.rightMargin = Math.round(20 * u);
        return p;
    }

    private TextView label(float u, float sp, int color) {
        TextView t = new TextView(app);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * u);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private TextView button(float u, String s, int color, final Runnable r) {
        TextView t = label(u, 24, color == Main.BTN ? Main.TEXT : 0xFFFFFFFF);
        t.setText(I18n.t(s));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(24 * u);
        t.setBackgroundDrawable(g);
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return t;
    }
}
