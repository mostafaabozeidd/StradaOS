package com.stradaos.launcher;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Una página que la pantalla le muestra al celular por el Wi-Fi: para mandar un lugar o para bajar y devolver la copia de
 * seguridad. Sin internet de por medio y sin instalar nada en el celular.
 *
 * Solo existe mientras el código QR está a la vista y cada vez cambia la dirección (lleva una clave al azar): sin haber
 * visto la pantalla no se puede entrar. No va cifrada (en una red local no hay certificado que valga), por eso la ventana
 * pide usar la red propia.
 */
final class PhonePage {
    interface Host {
        /** La página que se muestra. */
        String html();
        /** Llegó algo del celular. Corre en un hilo aparte; devuelve lo que se le responde. */
        Reply post(String what, byte[] body);
        /** El archivo para bajar (o null). */
        byte[] file() throws Exception;
        String fileName();
    }

    static final class Reply {
        final boolean ok;
        final String text;
        /** Se corre cuando la respuesta ya salió hacia el celular (puede cerrar la página). */
        final Runnable after;
        Reply(boolean ok, String text, Runnable after) { this.ok = ok; this.text = text; this.after = after; }
    }

    private static final int PORT = 8765, MAX_HEAD = 16 * 1024, MAX_BODY = 24 * 1024 * 1024, MAX_CONN = 8;
    private static final String ABC = "abcdefghijkmnpqrstuvwxyz23456789";

    private final Host host;
    private final String key;
    private final AtomicInteger conns = new AtomicInteger();
    private volatile ServerSocket server;
    private volatile boolean closed;

    PhonePage(Host h) {
        host = h;
        SecureRandom r = new SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 10; i++) b.append(ABC.charAt(r.nextInt(ABC.length())));
        key = b.toString();
    }

    /** Abre la página. Devuelve la dirección para una IP de la pantalla. */
    void start() throws Exception {
        ServerSocket ss = null;
        for (int i = 0; ss == null; i++) {
            ServerSocket x = new ServerSocket();
            try {
                x.setReuseAddress(true);
                x.bind(new InetSocketAddress(i < 5 ? PORT + i : 0));   // si está ocupado, el siguiente; al final, cualquiera
                ss = x;
            } catch (Exception e) {
                try { x.close(); } catch (Throwable ignored) { }
                if (i >= 5) throw e;
            }
        }
        server = ss;
        final ServerSocket s = ss;
        thread(new Runnable() { public void run() {
            while (!closed) {
                final Socket c;
                try { c = s.accept(); } catch (Throwable e) { return; }
                if (conns.incrementAndGet() > MAX_CONN) { conns.decrementAndGet(); shut(c); continue; }
                thread(new Runnable() { public void run() {
                    try { serve(c); } catch (Throwable ignored) { } finally { shut(c); conns.decrementAndGet(); }
                }});
            }
        }});
    }

    String url(String ip) { return "http://" + ip + ":" + server.getLocalPort() + "/" + key; }

    void stop() {
        closed = true;
        ServerSocket s = server;
        if (s != null) try { s.close(); } catch (Throwable ignored) { }
    }

    private static void thread(Runnable r) {
        Thread t = new Thread(r, "StradaCelular");
        t.setDaemon(true);
        t.start();
    }

    private static void shut(Socket c) { try { c.close(); } catch (Throwable ignored) { } }

    // ───────────── una petición ─────────────

    private void serve(Socket c) throws Exception {
        c.setSoTimeout(20000);
        InputStream in = new BufferedInputStream(c.getInputStream(), 32 * 1024);
        OutputStream out = c.getOutputStream();
        String head = head(in);
        if (head == null) return;
        String[] lines = head.split("\r?\n");
        String[] first = lines[0].split(" ");
        if (first.length < 2) return;
        String path = first[1].replaceFirst("\\?.*$", "");
        long len = 0;
        for (String l : lines) {
            int i = l.indexOf(':');
            if (i <= 0) continue;
            String k = l.substring(0, i).trim().toLowerCase(Locale.US), v = l.substring(i + 1).trim();
            if (k.equals("content-length")) try { len = Long.parseLong(v); } catch (Throwable e) { len = -1; }
            else if (k.equals("expect")) { out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes("US-ASCII")); out.flush(); }
        }
        String base = "/" + key;
        if (closed || !path.equals(base) && !path.startsWith(base + "/")) {
            Thread.sleep(400);   // sin la clave no hay nada que ver, y adivinarla sale lento
            send(c, out, "404 Not Found", "text/plain; charset=utf-8", null, new byte[0]);
            return;
        }
        String what = path.length() > base.length() ? path.substring(base.length() + 1) : "";
        if ("GET".equals(first[0])) {
            if (what.length() == 0) { send(c, out, "200 OK", "text/html; charset=utf-8", null, host.html().getBytes("UTF-8")); return; }
            byte[] f = null;
            if (what.equals("file")) try { f = host.file(); } catch (Throwable ignored) { }
            if (f == null) send(c, out, "404 Not Found", "text/plain; charset=utf-8", null, new byte[0]);
            else send(c, out, "200 OK", "application/octet-stream", host.fileName(), f);
            return;
        }
        if (!"POST".equals(first[0]) || len < 0 || len > MAX_BODY) {
            send(c, out, "400 Bad Request", "text/plain; charset=utf-8", null, new byte[0]);
            return;
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.min(len, 64 * 1024));
        byte[] buf = new byte[16384];
        while (bo.size() < len) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, len - bo.size()));
            if (n < 0) return;   // se cortó a la mitad: no se usa
            bo.write(buf, 0, n);
        }
        Reply r = host.post(what, bo.toByteArray());
        try { send(c, out, "200 OK", "text/plain; charset=utf-8", null, ((r.ok ? "1" : "0") + r.text).getBytes("UTF-8")); }
        finally { if (r.after != null && !closed) r.after.run(); }
    }

    private static String head(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c, run = 0;
        while ((c = in.read()) >= 0) {
            b.write(c);
            if (c == '\n') { if (++run == 2) return b.toString("ISO-8859-1"); }
            else if (c != '\r') run = 0;
            if (b.size() > MAX_HEAD) return null;
        }
        return null;
    }

    private static void send(Socket c, OutputStream out, String status, String type, String fileName, byte[] body) throws Exception {
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
            + (fileName != null ? "\r\nContent-Disposition: attachment; filename=\"" + fileName + "\"" : "")
            + "\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff"
            + "\r\nX-Frame-Options: DENY\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
        out.write(body);
        out.flush();
        try { c.shutdownOutput(); } catch (Throwable ignored) { }
    }

    // ───────────── direcciones de la pantalla ─────────────

    /** Las IP de esta pantalla, primero las del Wi-Fi. Las de los datos móviles y VPN no sirven: el celular no llega a ellas. */
    static List<String> ips() {
        List<String> wifi = new ArrayList<String>(), other = new ArrayList<String>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String n = ni.getName().toLowerCase(Locale.US);
                if (n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("pdp") || n.startsWith("ppp") || n.startsWith("tun")
                    || n.startsWith("dummy") || n.startsWith("seth") || n.startsWith("clat") || n.startsWith("v4-")) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address && !a.isLoopbackAddress())
                        (n.contains("wlan") || n.startsWith("ap") || n.startsWith("softap") ? wifi : other).add(a.getHostAddress());
            }
        } catch (Throwable ignored) { }
        wifi.addAll(other);
        return wifi;
    }

    // ───────────── las páginas ─────────────

    private static String esc(String s) {
        return I18n.t(s).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("\n", "<br>");
    }

    private static String js(String s) { return "\"" + I18n.t(s).replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c") + "\""; }

    private String page(String title, String body, String script) {
        return "<!doctype html><html lang=\"" + I18n.lang + "\" dir=\"" + ("ar".equals(I18n.lang) ? "rtl" : "ltr") + "\"><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>StradaOS</title><style>"
            + "*{box-sizing:border-box}body{margin:0;background:#121316;color:#f2f2f4;font:17px/1.45 system-ui,sans-serif}"
            + "main{max-width:520px;margin:0 auto;padding:28px 20px}h1{font-size:24px;margin:0 0 8px}p{color:#b6b8bf;margin:0 0 18px}"
            + "textarea{width:100%;height:120px;border:1px solid #3a3c44;border-radius:14px;background:#1d1f24;color:#fff;font:inherit;padding:14px}"
            + ".b{display:block;width:100%;border:0;border-radius:14px;padding:16px;margin:14px 0;background:#fe3211;color:#fff;font:600 17px system-ui,sans-serif;"
            + "text-align:center;text-decoration:none}.g{background:#2b2d34}.b:disabled{opacity:.5}hr{border:0;border-top:1px solid #2b2d34;margin:26px 0}"
            + "#m{min-height:26px;font-weight:600;color:#fff}</style></head><body><main><h1>" + esc(title) + "</h1>" + body
            + "<p id=\"m\" role=\"status\"></p></main><script>var K=\"/" + key + "/\",m=document.getElementById('m');"
            + "function send(w,d,b){b.disabled=true;m.textContent=" + js("Enviando…") + ";var x=new XMLHttpRequest();x.open('POST',K+w);x.timeout=90000;"
            + "x.onload=function(){var t=x.responseText;if(x.status!=200)return x.onerror();m.textContent=t.slice(1);b.disabled=t.charAt(0)=='1'};"
            + "x.onerror=x.ontimeout=function(){b.disabled=false;m.textContent=" + js("No se pudo enviar. Revisa que el código QR siga en la pantalla") + "};x.send(d)}"
            + script + "</script></body></html>";
    }

    String placePage() {
        return page("Mandar un lugar a la pantalla",
            "<p>" + esc("En Google Maps abre el lugar, toca «Compartir», copia el enlace y pégalo aquí. También sirve un nombre o unas coordenadas.") + "</p>"
            + "<textarea id=\"t\" dir=\"auto\" autofocus></textarea><button class=\"b\" id=\"s\">" + esc("Mandar a la pantalla") + "</button>",
            "var t=document.getElementById('t'),s=document.getElementById('s');s.onclick=function(){if(t.value.trim())send('place',t.value,s)}");
    }

    String backupPage() {
        return page("Copia de seguridad",
            "<p>" + esc("Guarda en el celular los ajustes de la pantalla. El archivo dice dónde quedan tu casa y tu trabajo: no lo compartas.") + "</p>"
            + "<a class=\"b\" href=\"/" + key + "/file\">" + esc("Descargar la copia") + "</a><hr>"
            + "<p>" + esc("Para recuperar los ajustes, elige el archivo que descargaste. La pantalla pregunta antes de cambiar nada.") + "</p>"
            + "<input type=\"file\" id=\"f\" hidden><button class=\"b g\" id=\"s\">" + esc("Elegir la copia y mandarla") + "</button>",
            "var f=document.getElementById('f'),s=document.getElementById('s');s.onclick=function(){f.value='';f.click()};"
            + "f.onchange=function(){if(f.files[0])send('restore',f.files[0],s)}");
    }
}
