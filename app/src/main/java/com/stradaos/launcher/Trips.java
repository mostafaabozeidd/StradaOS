package com.stradaos.launcher;

import java.util.Calendar;
import java.util.Locale;

/**
 * Casa y trabajo: decide, con cada posición del GPS, si el carro sale de uno de los dos lugares o si ya parqueó en él.
 * Aquí solo está la cuenta (sin pantalla ni ajustes); la pregunta y la ruta las maneja Main.
 *
 * «Sale de casa» quiere decir que estaba parqueado ahí: pasar por la calle de la casa viniendo de otro lado no cuenta.
 */
final class Trips {
    static final int NONE = 0, HOME = 1, WORK = 2;

    /** Hasta aquí se está «en» el lugar. */
    static final double RADIUS_M = 200;
    /** Más lejos que esto ya no está saliendo (deja margen para un GPS que tarda en ubicarse). */
    static final double LEAVING_M = 2500;
    /** Quieto este tiempo dentro del lugar = parqueado (un trancón o un semáforo duran menos). */
    static final long PARK_MS = 120000;
    /** Sin posiciones este tiempo = la pantalla estuvo apagada o dormida: donde quedó, estaba parqueado. */
    static final long GAP_MS = 180000;
    /** Lecturas lejos del lugar para darlo por dejado: al encender, algunos GPS dan primero una posición vieja o equivocada. */
    private static final int FAR_FIXES = 15;

    /** Domingo a jueves; el bit 0 es el domingo (Calendar.DAY_OF_WEEK - 1). */
    static final int DEF_DAYS = 0x1F;

    /** Lugar en el que está el carro ahora mismo (se guarda para la próxima vez que encienda la pantalla). */
    int zone;
    /** Lugar en el que estaba parqueado y del que todavía no se ha alejado. */
    private int from = NONE;
    private long lastMs = -1, stillSince = -1;
    private double lastLat, lastLon;
    private boolean parkedTold;
    private int moving, far;

    Trips(int savedZone) { zone = savedZone; }

    /**
     * Una posición nueva. kmh es NaN si el GPS no da la velocidad. home y work son {lat, lon}, o null sin guardar.
     * Devuelve el lugar en el que el carro acaba de quedar parqueado (una vez por parada) o NONE.
     */
    int fix(long ms, double lat, double lon, float kmh, double[] home, double[] work) {
        boolean fresh = lastMs < 0 || ms - lastMs > GAP_MS;
        if (Float.isNaN(kmh)) kmh = fresh || ms <= lastMs ? 0 : (float) (dist(lat, lon, lastLat, lastLon) / (ms - lastMs) * 3600);
        double dh = home == null ? Double.MAX_VALUE : dist(lat, lon, home[0], home[1]);
        double dw = work == null ? Double.MAX_VALUE : dist(lat, lon, work[0], work[1]);
        int was = zone;
        zone = Math.min(dh, dw) > RADIUS_M ? NONE : dh <= dw ? HOME : WORK;
        lastMs = ms; lastLat = lat; lastLon = lon;

        int parked = NONE;
        if (fresh) {
            stillSince = -1;
            moving = 0;
            far = 0;
            parkedTold = false;
            from = was;                                            // donde quedó la última vez
            if (from == NONE && kmh < 10) from = zone;             // arranca en el lugar aunque antes no se supiera
            parked = was;
        }
        if (kmh >= 5) { stillSince = -1; parkedTold = false; }
        else if (kmh < 3 && stillSince < 0) stillSince = ms;
        moving = kmh >= 8 ? moving + 1 : 0;
        if (zone != NONE && !parkedTold && stillSince >= 0 && ms - stillSince >= PARK_MS) {
            parkedTold = true;
            from = zone;
            parked = zone;
        }
        far = from == HOME && dh > LEAVING_M || from == WORK && dw > LEAVING_M ? far + 1 : 0;
        if (far >= FAR_FIXES) from = NONE;
        return parked;
    }

    /** A dónde podría ir: al trabajo si sale de casa, a casa si sale del trabajo; NONE si no se mueve o viene de otro lado. */
    int leavingFor() {
        if (moving < 3 || far > 0 || from == NONE) return NONE;    // tres lecturas seguidas: no es el temblor del GPS
        int to = from == HOME ? WORK : HOME;
        return zone == to ? NONE : to;
    }

    /**
     * Si «now» cae en el horario, el día en que ese horario empezó («20261227»); si no, null. Sirve para preguntar una sola
     * vez por horario. Con «hasta» antes que «desde», el horario pasa la medianoche y vale el día en que empieza.
     */
    static String window(Calendar now, int days, int fromMin, int toMin) {
        int m = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        Calendar day = (Calendar) now.clone();
        if (fromMin < toMin) {
            if (m < fromMin || m >= toMin) return null;
        } else if (fromMin > toMin) {
            if (m < toMin) day.add(Calendar.DAY_OF_MONTH, -1);
            else if (m < fromMin) return null;
        } else return null;
        if ((days & 1 << day.get(Calendar.DAY_OF_WEEK) - 1) == 0) return null;
        return String.format(Locale.US, "%04d%02d%02d", day.get(Calendar.YEAR), day.get(Calendar.MONTH) + 1, day.get(Calendar.DAY_OF_MONTH));
    }

    /** Metros entre dos puntos (aproximación plana: sobra para unos pocos kilómetros). */
    static double dist(double la1, double lo1, double la2, double lo2) {
        double dy = (la2 - la1) * 111320, dx = (lo2 - lo1) * 111320 * Math.cos(Math.toRadians((la1 + la2) / 2));
        return Math.sqrt(dx * dx + dy * dy);
    }
}
