package com.stradaos.launcher;

import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;

/** Con el mapa de Egipto de verdad: búsqueda en árabe, motivos de no tener ruta, y enlaces de Google Maps en vivo. */
public class Revisar {
    static int bad;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "OK    " : "FALLA ") + what);
        if (!ok) bad++;
    }

    static void route(OfflineMap m, String what, double la1, double lo1, double la2, double lo2, int want) {
        int[] why = new int[1];
        long t = System.currentTimeMillis();
        OfflineMap.RawRoute r = m.routeOffline(la1, lo1, la2, lo2, false, false, why);
        check(why[0] == want && (r != null) == (want == 0), what + ": " + (r == null ? "sin ruta" : Math.round(r.totalDistM / 1000) + " km")
            + ", motivo " + why[0] + ", " + (System.currentTimeMillis() - t) + " ms");
    }

    static void search(OfflineMap m, String a, String b) {
        List<OfflineMap.SearchHit> x = m.searchOffline(a, null, 30.0444, 31.2357, 10), y = m.searchOffline(b, null, 30.0444, 31.2357, 10);
        StringBuilder l = new StringBuilder();
        for (OfflineMap.SearchHit h : y) l.append(h.name).append(" | ");
        check(!x.isEmpty() && !y.isEmpty(), a + " (" + x.size() + ") y " + b + " (" + y.size() + "): " + l);
    }

    public static void main(String[] a) throws Exception {
        OfflineMap m = OfflineMap.open(new File(a[0]));
        System.out.println(m.describe());
        search(m, "القاهرة", "القاهره");
        search(m, "مدرسة", "مدرسه");
        search(m, "مستشفى", "مستشفي");
        route(m, "El Cairo, cerca", 30.0444, 31.2357, 30.0626, 31.2470, 0);
        route(m, "fuera del mapa", 30.0444, 31.2357, 45, 10, OfflineMap.WHY_END_OUT);
        route(m, "desde fuera", 45, 10, 30.0444, 31.2357, OfflineMap.WHY_START_OUT);
        route(m, "Alejandría", 30.0444, 31.2357, 31.2001, 29.9187, OfflineMap.WHY_FAR);
        route(m, "desierto sin calles", 27.0, 27.0, 27.1, 27.1, OfflineMap.WHY_END_ROAD);
        // recorridos por El Cairo, de ida y de vuelta, con poca memoria (-Xmx): antes solo salían los de 5 km
        double[][] to = {{30.0561, 31.3300}, {30.0131, 31.2089}, {30.0870, 31.3200}, {30.0074, 31.4913}, {29.8500, 31.3340}, {29.9668, 30.9500},
            {30.2280, 31.4790}, {30.4660, 31.1850}, {30.2960, 31.7420}, {30.1219, 31.4056}};
        for (double[] d : to) {
            route(m, "Tahrir a " + d[0] + "," + d[1], 30.0444, 31.2357, d[0], d[1], 0);
            route(m, "vuelta de " + d[0] + "," + d[1], d[0], d[1], 30.0444, 31.2357, 0);
        }
        // pueblos y otras ciudades: caminos secundarios escasos
        double[][] far = {{31.2001, 29.9187, 31.0409, 30.4700}, {25.6872, 32.6396, 26.1642, 32.7267}, {27.1809, 31.1837, 26.5569, 31.6948},
            {29.3084, 30.8428, 29.0744, 31.0979}, {31.0409, 31.3785, 31.4165, 31.8133}, {28.5091, 34.5136, 27.9158, 34.3300}};
        for (double[] d : far) {
            int[] why = new int[1];
            long t = System.currentTimeMillis();
            OfflineMap.RawRoute r = m.routeOffline(d[0], d[1], d[2], d[3], false, false, why);
            System.out.println("INFO  " + d[0] + "," + d[1] + " a " + d[2] + "," + d[3] + " (" + Math.round(Trips.dist(d[0], d[1], d[2], d[3]) / 1000) + " km en línea recta): "
                + (r == null ? "motivo " + why[0] : Math.round(r.totalDistM / 1000) + " km") + ", " + (System.currentTimeMillis() - t) + " ms");
        }

        // Google: solo informa, depende de lo que conteste hoy
        for (String u : new String[]{
            "https://www.google.com/maps/search/?api=1&query=Cairo+Tower",
            "https://maps.google.com/?q=Cairo+Tower,+Zamalek",
            "https://www.google.com/maps/place/Cairo+Tower/",
            "https://maps.google.com/?cid=10281119596374313554",
            "https://maps.app.goo.gl/hvoaKDU5ZiBfsuWk7",
            "https://maps.app.goo.gl/mWtb4a1cUE9zMWya7"}) {
            try {
                PlaceLink p = PlaceLink.resolve(u);
                System.out.println("INFO  " + u + " => " + p.lat + "," + p.lon + " [" + p.name + "] cerca de " + p.nearLat + "," + p.nearLon);
            } catch (Throwable e) { System.out.println("INFO  " + u + " => " + e); }
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", "StradaOS (Android head unit launcher; offline maps)");
                int code = c.getResponseCode();
                System.out.println("      HTTP " + code + " " + c.getHeaderField("Location"));
                if (code == 200) {
                    java.util.Scanner s = new java.util.Scanner(c.getInputStream(), "UTF-8").useDelimiter("\\A");
                    String b = s.hasNext() ? s.next() : "";
                    java.util.regex.Matcher k = java.util.regex.Pattern.compile(".{60}(?:!3d|APP_INITIALIZATION_STATE=|center=|\\[null,null,)-?[\\d\\[].{90}", java.util.regex.Pattern.DOTALL).matcher(b);
                    for (int i = 0; i < 6 && k.find(); i++) System.out.println("      · " + k.group().replace('\n', ' '));
                }
            } catch (Throwable e) { System.out.println("      " + e); }
        }
        System.exit(bad == 0 ? 0 : 1);
    }
}
