package com.stradaos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Settings;

import java.util.Locale;

/**
 * Pantallas con sistema XYAuto / xygala (Autochips AC8227L, p. ej. YT9218). Al encender las luces del carro la pantalla
 * pone {@code Settings.System Headlamp = 1} (0 al apagarlas) y manda el aviso {@code xy.xygala.lamplet} con el entero
 * {@code lamplet_state}. Aquí solo se leen: nunca se escribe nada en la pantalla. {@code Lamplet_state} (con mayúscula,
 * en Settings.System) no se usa: es una copia del CAN que se queda vieja.
 *
 * Nombres tomados de github.com/l3ochan/headlamp-theme y github.com/lal1tx/peugeot301-radio-kit.
 */
final class Xy {
    private Xy() { }

    static final String KEY = "Headlamp";
    static final String ACTION = "xy.xygala.lamplet";
    static final String EXTRA = "lamplet_state";
    private static final String[] PKGS = {"com.xyauto.Settings", "com.xygala.pvcanset", "com.xygala.canbus"};

    interface Listener { void onLights(); }   // en el hilo principal

    private static Boolean detected;
    /** Lo último que dijo el aviso (-1 = nada todavía o la lectura del sistema es más nueva). */
    private static int heard = -1;

    /** ¿Es una pantalla XYAuto? (por sus apps de sistema). Se calcula una vez. */
    static boolean detect(Context c) {
        if (detected != null) return detected;
        boolean d = false;
        for (String p : PKGS) {
            try { c.getPackageManager().getPackageInfo(p, 0); d = true; break; } catch (Throwable ignored) { }
        }
        detected = d;
        return d;
    }

    /** Luces del carro: 1 encendidas, 0 apagadas, -1 si la pantalla no lo informa. Manda lo último que llegó. */
    static int lights(Context c) {
        if (!detect(c)) return -1;
        return heard >= 0 ? heard : setting(c);
    }

    /** Cambió el valor del sistema: vale más que un aviso anterior. */
    static void settingChanged(Context c) { if (setting(c) >= 0) heard = -1; }

    private static int setting(Context c) {
        try { return valid(Settings.System.getInt(c.getContentResolver(), KEY, -1)); } catch (Throwable e) { return -1; }
    }

    static int valid(int v) { return v == 0 || v == 1 ? v : -1; }

    /** Receptor del aviso de las luces; null si no es una pantalla XYAuto. */
    static BroadcastReceiver listen(Context c, final Listener l) {
        if (!detect(c)) return null;
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent i) {
                try {
                    int v = valid(i.getIntExtra(EXTRA, -1));
                    if (v < 0) return;
                    heard = v;
                    l.onLights();
                } catch (Throwable ignored) { }
            }
        };
        try { c.registerReceiver(r, new IntentFilter(ACTION)); return r; } catch (Throwable e) { return null; }
    }

    /** Para el diagnóstico: los valores del sistema que hablan de luces o de brillo, por si esta pantalla usa otro nombre. */
    static String report(Context c) {
        StringBuilder b = new StringBuilder("Luces (XYAuto " + (detect(c) ? "sí" : "no") + "): " + KEY + "=" + setting(c) + " aviso=" + heard);
        Cursor q = null;
        try {
            q = c.getContentResolver().query(Uri.parse("content://settings/system"), new String[]{"name", "value"}, null, null, null);
            while (q != null && q.moveToNext()) {
                String n = q.getString(0), k = n == null ? "" : n.toLowerCase(Locale.US);
                if (k.contains("lamp") || k.contains("light") || k.contains("night") || k.contains("illum") || k.contains("bright") || k.startsWith("ill"))
                    b.append("\n  ").append(n).append(" = ").append(q.getString(1));
            }
        } catch (Throwable e) { b.append("\n  ERROR: ").append(e);
        } finally { if (q != null) q.close(); }
        return b.toString();
    }
}
