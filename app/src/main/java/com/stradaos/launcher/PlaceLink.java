package com.stradaos.launcher;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lo que se pega en el celular para mandar un lugar a la pantalla: un enlace de Google Maps (también el corto de
 * «Compartir»), de Apple Maps, Waze u OpenStreetMap, unas coordenadas o solo un nombre.
 *
 * Del enlace se toma el punto exacto del lugar. El centro de lo que se veía en el mapa («@lat,lon») puede quedar a varias
 * cuadras, así que solo vale si el enlace no trae ni el punto ni un nombre que buscar.
 */
final class PlaceLink {
    /** El punto exacto (NaN si no se supo) y el nombre; sin punto, name es lo que hay que buscar. */
    double lat = Double.NaN, lon = Double.NaN;
    String name = "";
    /** Por dónde queda, más o menos (a unas cuadras o pocos kilómetros), si el enlace solo trae el código del lugar. */
    double nearLat = Double.NaN, nearLon = Double.NaN;

    boolean exact() { return !Double.isNaN(lat); }

    private static final String NUM = "(-?\\d{1,3}(?:\\.\\d+)?)";
    private static final Pattern LINK = Pattern.compile("(?:https?://|geo:)[^\\s<>\"]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAIR = Pattern.compile("^\\s*\\(?" + NUM + "\\s*[,،;\\s]\\s*" + NUM + "\\)?\\s*$");
    private static final Pattern START_PAIR = Pattern.compile("^" + NUM + "\\s*,\\s*" + NUM + "(?![\\d.])");
    private static final Pattern POINT = Pattern.compile("!3d" + NUM + "!4d" + NUM);
    private static final Pattern CENTER = Pattern.compile("@" + NUM + "," + NUM);
    private static final Pattern DMS = Pattern.compile("(\\d{1,2})°(\\d{1,2})['′](\\d{1,2}(?:\\.\\d+)?)[\"″]([NS])[\\s,+]+(\\d{1,3})°(\\d{1,2})['′](\\d{1,2}(?:\\.\\d+)?)[\"″]([EW])");
    private static final Pattern CODE = Pattern.compile("0x([0-9a-f]{12,16}):0x[0-9a-f]+");
    private static final int MAX_HOPS = 6, MAX_BODY = 768 * 1024;

    /** Lee lo pegado sin usar internet. Devuelve null si no hay nada que aprovechar. */
    static PlaceLink read(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (t.length() == 0) return null;
        PlaceLink p = new PlaceLink();
        Matcher m = PAIR.matcher(t);
        if (m.find() && p.point(m.group(1), m.group(2)) || p.pairDms(t)) return p;
        String link = link(t);
        String around = link == null ? t : t.replace(link, " ").replaceAll("\\s+", " ").trim();
        if (link != null) p = fromUrl(link);
        if (around.length() > 0 && (link == null || p.name.length() == 0)) p.name = cut(around);
        return p.exact() || p.name.length() > 0 || link != null ? p : null;
    }

    /** Igual que read, pero si el enlace no trae el punto lo abre para buscarlo. No se llama en el hilo principal. */
    static PlaceLink resolve(String text) throws Exception {
        PlaceLink p = read(text);
        String link = p == null || p.exact() ? null : link(text);
        if (link == null || !google(link)) return p;
        String url = link;
        for (int i = 0; i < MAX_HOPS && url != null && google(url); i++) {
            String[] r = open(url);
            String next = r[0] != null ? r[0] : url;
            PlaceLink q = fromUrl(next);
            if (!q.exact() && r[1] != null) {
                Matcher m = POINT.matcher(r[1]);
                if (m.find()) q.point(m.group(1), m.group(2));
            }
            if (q.name.length() == 0) q.name = p.name;
            if (Double.isNaN(q.nearLat)) { q.nearLat = p.nearLat; q.nearLon = p.nearLon; }
            p = q;
            if (p.exact() || r[0] == null) break;
            url = next;
        }
        return p;
    }

    static String link(String t) {
        Matcher m = LINK.matcher(t);
        return m.find() ? m.group() : null;
    }

    /** Solo se abren enlaces de Google: ningún otro sitio se visita desde la pantalla por algo que llegó del celular. */
    static boolean google(String url) {
        try {
            URL u = new URL(url);
            String h = u.getHost().toLowerCase(Locale.US);
            return u.getProtocol().startsWith("http") && u.getUserInfo() == null && u.getPort() == -1
                && (h.equals("goo.gl") || h.endsWith(".goo.gl") || h.matches("(?:[a-z0-9-]+\\.)*google(?:\\.com|\\.[a-z]{2}|\\.com?\\.[a-z]{2})"));
        } catch (Throwable e) {
            return false;
        }
    }

    /** Abre un enlace sin seguirlo: {a dónde manda, o null; la página, si no manda a otro lado}. */
    private static String[] open(String url) throws Exception {
        if (url.startsWith("http://")) url = "https://" + url.substring(7);
        HttpURLConnection c = Net.open(url, 12000);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Accept-Language", "en");
        try {
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String to = c.getHeaderField("Location");
                return new String[]{to == null ? null : new URL(new URL(url), to).toString(), null};
            }
            if (code != 200) throw new Exception("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while (out.size() < MAX_BODY && (n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String[]{null, out.toString("UTF-8")};
        } finally {
            c.disconnect();
        }
    }

    static PlaceLink fromUrl(String url) {
        PlaceLink p = new PlaceLink();
        if (url.regionMatches(true, 0, "geo:", 0, 4)) {
            // geo:lat,lon o geo:0,0?q=lat,lon(Nombre)
            int q = url.indexOf('?');
            String v = param(url, "q");
            if (v != null) {
                int b = v.indexOf('(');
                if (b >= 0) p.name = cut(v.substring(b + 1).replaceAll("\\)\\s*$", ""));
                if (!p.pair(b >= 0 ? v.substring(0, b) : v) && b < 0) p.name = cut(v);
            }
            if (!p.exact() && p.name.length() == 0) p.pair(q >= 0 ? url.substring(4, q) : url.substring(4));
            return p;
        }
        String cont = param(url, "continue");   // la página de permisos de Google lleva adentro el enlace de verdad
        if (cont != null && google(cont) && url.contains("consent.")) return fromUrl(cont);
        String path = url.replaceFirst("^https?://[^/?#]*", "").replaceFirst("[?#].*$", "");
        Matcher m = Pattern.compile("/(?:place|search|dir)/(.*)$").matcher(path);
        if (m.find()) {
            String[] seg = m.group(1).split("/");
            // en una ruta («dir») el destino es el último lugar de la lista
            String v = "";
            for (String x : seg) {
                if (x.startsWith("@") || x.startsWith("data=") || x.startsWith("am=")) break;
                if (x.length() > 0) v = decode(x);
                if (!path.contains("/dir/")) break;
            }
            if (!p.pair(v)) p.name = cut(v);
        }
        String all = decode(url);
        m = POINT.matcher(all);
        while (m.find()) p.point(m.group(1), m.group(2));   // en una ruta, el último es el destino
        if (p.exact()) return p;
        m = CODE.matcher(all);
        if (m.find()) p.area(m.group(1));
        String mlat = param(url, "mlat"), mlon = param(url, "mlon");
        if (mlat != null && mlon != null && p.point(mlat, mlon)) return p;
        for (String k : new String[]{"destination", "daddr", "query", "q", "ll", "coordinate", "address"}) {
            String v = param(url, k);
            if (v == null || v.length() == 0) continue;
            if (p.pair(v)) return p;
            if (p.name.length() == 0) p.name = cut(v);
        }
        if (p.name.length() > 0) return p;
        m = CENTER.matcher(all);
        if (m.find()) p.point(m.group(1), m.group(2));
        return p;
    }

    private boolean pair(String v) {
        // un punto suelto del mapa: 30°02'39.8"N 31°14'08.5"E
        Matcher g = DMS.matcher(v);
        if (g.find()) return point(deg(g, 1, "S"), deg(g, 5, "W"));
        Matcher m = START_PAIR.matcher(v.trim().replaceFirst("^loc:", ""));
        return m.find() && point(m.group(1), m.group(2));
    }

    /**
     * La primera mitad del código de un lugar de Google es una celda S2: dice la zona, no el punto. Sirve para buscar el
     * nombre por ahí y no cerca del carro.
     */
    private void area(String hex) {
        long id = Long.parseLong(hex.length() > 8 ? hex.substring(0, hex.length() - 8) : "0", 16) << 32 | Long.parseLong(hex.substring(hex.length() - 8), 16);
        int face = (int) (id >>> 61), o = face & 1;
        if (id == 0 || face > 5) return;
        long i = 0, j = 0;
        for (int k = 0; k < 30; k++) {
            int ij = S2_IJ[o][(int) (id >>> 59 - 2 * k) & 3];
            i = i << 1 | ij >> 1;
            j = j << 1 | ij & 1;
            o ^= S2_TURN[(int) (id >>> 59 - 2 * k) & 3];
        }
        double u = s2((i + 0.5) / (1 << 30)), v = s2((j + 0.5) / (1 << 30));
        double[] p = face == 0 ? new double[]{1, u, v} : face == 1 ? new double[]{-u, 1, v} : face == 2 ? new double[]{-u, -v, 1}
            : face == 3 ? new double[]{-1, -v, -u} : face == 4 ? new double[]{v, -1, -u} : new double[]{v, u, -1};
        nearLat = Math.toDegrees(Math.atan2(p[2], Math.hypot(p[0], p[1])));
        nearLon = Math.toDegrees(Math.atan2(p[1], p[0]));
    }

    private static final int[][] S2_IJ = {{0, 1, 3, 2}, {0, 2, 3, 1}, {3, 2, 0, 1}, {3, 1, 0, 2}};
    private static final int[] S2_TURN = {1, 0, 0, 3};

    private static double s2(double s) { return s >= 0.5 ? (4 * s * s - 1) / 3 : (1 - 4 * (1 - s) * (1 - s)) / 3; }

    private boolean pairDms(String v) { return DMS.matcher(v).matches() && pair(v); }

    private static String deg(Matcher g, int i, String minus) {
        double d = Integer.parseInt(g.group(i)) + Integer.parseInt(g.group(i + 1)) / 60.0 + Double.parseDouble(g.group(i + 2)) / 3600;
        return String.format(Locale.US, "%.6f", g.group(i + 3).equals(minus) ? -d : d);
    }

    private boolean point(String la, String lo) {
        try {
            double a = Double.parseDouble(la), o = Double.parseDouble(lo);
            if (Math.abs(a) > 90 || Math.abs(o) > 180 || a == 0 && o == 0) return false;
            lat = a;
            lon = o;
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static String param(String url, String key) {
        Matcher m = Pattern.compile("[?&]" + key + "=([^&#]*)").matcher(url);
        return m.find() ? decode(m.group(1)) : null;
    }

    private static String decode(String v) {
        try { return URLDecoder.decode(v, "UTF-8"); } catch (Throwable e) { return v; }
    }

    private static String cut(String v) {
        v = v.replaceAll("\\s+", " ").trim();
        return v.length() > 200 ? v.substring(0, 200) : v;
    }
}
