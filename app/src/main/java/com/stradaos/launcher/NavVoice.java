package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Cuánto habla la navegación: nada, lo importante o todo, y qué se dice en cada giro. La voz dice solo la dirección
 * («Gira a la derecha»); el nombre de la calle queda escrito en la pantalla.
 */
final class NavVoice {
    private NavVoice() { }

    static final int MUTED = 0, IMPORTANT = 1, ALL = 2;
    static final String[] NAMES = {"Silencio", "Lo importante", "Todo"};

    /** Lo que toca decir de un giro. */
    static final int NONE = 0, FAR = 1, NEAR = 2, NOW = 3;
    /** Marca en spokenMask: este giro ya se dijo en «Lo importante» (1, 2 y 4 son los tres avisos de «Todo»). */
    static final int SAID = 8;
    /** Desde aquí (70 km/h) 150 metros son muy pocos: el único aviso va a los 500. */
    private static final double FAST_MS = 19.4;

    // «nav_voice» es el interruptor de siempre (lo usan las copias de seguridad de antes); el nivel va aparte
    static int mode(SharedPreferences p) {
        if (p == null) return ALL;
        if (!p.getBoolean("nav_voice", true)) return MUTED;
        return p.getInt("nav_voice_level", ALL) == IMPORTANT ? IMPORTANT : ALL;
    }

    static int mode(Context c) { return c == null ? MUTED : mode(c.getSharedPreferences("launcher", 0)); }

    static void set(Context c, int mode) {
        SharedPreferences.Editor e = c.getSharedPreferences("launcher", 0).edit().putBoolean("nav_voice", mode != MUTED);
        if (mode != MUTED) e.putInt("nav_voice_level", mode);
        e.apply();
        if (mode == MUTED) Nav.hush();
    }

    /** En «Lo importante», ¿toca decir este giro ahora? Una sola vez: a unos 500 m si va rápido, a unos 150 m si no. */
    static int cue(double distM, double speedMs, int mask, boolean straight, boolean arrival) {
        if ((mask & SAID) != 0 || straight) return NONE;
        if (!arrival) {
            if (speedMs >= FAST_MS && distM <= 520 && distM > 420) return FAR;
            if (distM <= 160 && distM > 100) return NEAR;
        }
        return distM <= 45 ? NOW : NONE;   // tramo muy corto (o el GPS se perdió un momento): en el giro
    }

    /** La instrucción sin el nombre de la calle. Las rutas guardadas solo traen el texto completo: se recorta aquí. */
    static String plain(String inst, int icon) {
        if (inst == null) return "";
        if (inst.startsWith("Gira ") || inst.startsWith("Haz un giro en U")) {
            int i = inst.indexOf(" en ", inst.startsWith("Haz") ? 16 : 0);
            return i > 0 ? inst.substring(0, i) : inst;
        }
        if (inst.startsWith("En la rotonda, salida ")) {
            int i = inst.indexOf(" hacia ");
            return "En la rotonda, toma la salida " + inst.substring(22, i > 0 ? i : inst.length());
        }
        if (inst.startsWith("En la rotonda, sigue")) return "En la rotonda, toma la salida";
        if (inst.startsWith("En la rotonda, toma la salida")) return inst;
        if (inst.startsWith("Incorpórate a ") || inst.equals("Toma el desvío")) return "Toma el desvío";
        if (inst.startsWith("Sal por ") || inst.equals("Inicia el recorrido")) return "Inicia el recorrido";
        if (isStraight(inst)) return "Sigue recto";
        if (inst.startsWith("Parada: ") || inst.equals("Parada intermedia")) return "Parada intermedia";
        if (inst.equals("Llegaste a tu destino")) return inst;
        return Nav.turnText(icon);   // TomTom manda su propia frase con la calle adentro
    }

    static boolean isStraight(String inst) {
        return inst != null && (inst.startsWith("Continúa por ") || inst.equals("Sigue recto"));
    }

    /** El parlante de los botones: con ondas (todo), con «!» (lo importante) o tachado (silencio). */
    static final class Icon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path horn = new Path();
        private final RectF r = new RectF();
        private int mode;

        Icon(Context c, int mode, int color) {
            super(c);
            this.mode = mode;
            p.setColor(color);
            p.setStrokeWidth(2);
            p.setStrokeCap(Paint.Cap.ROUND);
            horn.moveTo(3, 9); horn.lineTo(7, 9); horn.lineTo(12, 4);
            horn.lineTo(12, 20); horn.lineTo(7, 15); horn.lineTo(3, 15);
            horn.close();
        }

        void set(int m) { if (m != mode) { mode = m; invalidate(); } }

        @Override protected void onDraw(Canvas c) {
            float k = Math.min(getWidth(), getHeight()) / 24f;
            c.save();
            c.scale(k, k);
            p.setStyle(Paint.Style.FILL);
            c.drawPath(horn, p);
            if (mode == IMPORTANT) {
                r.set(16.6f, 5, 19.4f, 13.6f);
                c.drawRoundRect(r, 1.2f, 1.2f, p);
                c.drawCircle(18, 17.4f, 1.6f, p);
            } else {
                p.setStyle(Paint.Style.STROKE);
                if (mode == ALL) {
                    r.set(9, 8, 17, 16);
                    c.drawArc(r, -50, 100, false, p);
                    r.set(5, 4, 21, 20);
                    c.drawArc(r, -50, 100, false, p);
                } else {
                    c.drawLine(15.5f, 9, 21.5f, 15, p);
                    c.drawLine(21.5f, 9, 15.5f, 15, p);
                }
            }
            c.restore();
        }
    }
}
