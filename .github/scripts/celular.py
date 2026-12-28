#!/usr/bin/env python3
"""Página del celular y rutas guardadas, en el emulador.

Uso: celular.py app.apk carpeta_de_capturas
El computador hace de celular: entra a la página de la pantalla por «adb forward». Los lugares son plazas públicas de El Cairo.
"""
import http.server
import json
import os
import re
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request

PKG = "com.stradaos.launcher.debug"
ACT = PKG + "/com.stradaos.launcher.Main"
APK, OUT = sys.argv[1], sys.argv[2]
HOME, WORK = (30.0444, 31.2357), (30.0626, 31.2470)
PREFS = "shared_prefs/launcher.xml"
os.makedirs(OUT, exist_ok=True)
fails, shots = [], 0


def adb(*a, data=None, timeout=60):
    try:
        return subprocess.run(["adb", *a], input=data, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        return b""


def sh(cmd, **k):
    return adb("shell", cmd, **k).decode("utf-8", "replace").replace("\r", "")


def shot(name):
    global shots
    time.sleep(1.5)   # la ventana ya existe un momento antes de pintarse
    shots += 1
    sh("screencap -p /data/local/tmp/s.png")
    adb("pull", "/data/local/tmp/s.png", f"{OUT}/{shots:02d}-{name}.png")


def check(ok, what):
    print(("OK    " if ok else "FALLA ") + what, flush=True)
    if not ok:
        fails.append(what)


def hook(v, wait=5):
    sh(f"am start -n {ACT} --es prueba '{v}'")
    time.sleep(wait)


def prefs():
    return sh(f"run-as {PKG} cat {PREFS}")


def set_prefs(at, **kv):
    """Cierra StradaOS, cambia sus ajustes y lo vuelve a abrir con el GPS ya en «at» (None quita el ajuste)."""
    sh(f"am force-stop {PKG}")
    time.sleep(1)
    x = prefs()
    for k, v in kv.items():
        x = re.sub(rf'\s*<(string|int|boolean|float|long) name="{k}"(>.*?</string>|[^>]*/>)', "", x)
        if v is None:
            continue
        if isinstance(v, bool):
            e = f'<boolean name="{k}" value="{str(v).lower()}" />'
        elif isinstance(v, int):
            e = f'<int name="{k}" value="{v}" />'
        else:
            e = f'<string name="{k}">{v.replace("&", "&amp;").replace(chr(34), "&quot;")}</string>'
        x = x.replace("</map>", e + "\n</map>")
    with open("/tmp/launcher.xml", "w", encoding="utf-8") as f:
        f.write(x)
    adb("push", "/tmp/launcher.xml", "/data/local/tmp/launcher.xml")
    sh("chmod 644 /data/local/tmp/launcher.xml")
    sh(f"run-as {PKG} sh -c 'cat /data/local/tmp/launcher.xml > {PREFS}'")
    fix(at[0], at[1], 0)
    sh(f"am start -n {ACT}")
    stay(at, 8)


def fix(lat, lon, kmh):
    adb("emu", "geo", "fix", f"{lon:.6f}", f"{lat:.6f}", "30", "8", f"{kmh / 1.852:.1f}", timeout=10)


def stay(p, secs, kmh=0):
    end = time.time() + secs
    while time.time() < end:
        fix(p[0], p[1], kmh)
        time.sleep(1)


def near(p, meters):
    return p[0] + meters / 111320, p[1]


def place(name, p):
    return json.dumps({"n": name, "s": "", "la": p[0], "lo": p[1]})


def polyline(pts):
    out, last = "", [0, 0]
    for p in pts:
        for i in (0, 1):
            v = round(p[i] * 1e5)
            d, last[i] = v - last[i], v
            d = ~(d << 1) if d < 0 else d << 1
            while d >= 0x20:
                out += chr((0x20 | d & 0x1F) + 63)
                d >>= 5
            out += chr(d + 63)
    return out


class Osrm(http.server.BaseHTTPRequestHandler):
    """Un servidor de rutas de mentira (línea recta)."""

    def do_GET(self):
        (lo1, la1), (lo2, la2) = [tuple(map(float, c.split(","))) for c in self.path.split("?")[0].split("/")[-1].split(";")[:2]]
        pts = [(la1 + (la2 - la1) * i / 20, lo1 + (lo2 - lo1) * i / 20) for i in range(21)]
        m = 111320 * ((la2 - la1) ** 2 + ((lo2 - lo1) * 0.866) ** 2) ** 0.5
        body = json.dumps({"code": "Ok", "routes": [{"geometry": polyline(pts), "distance": m, "duration": m / 8, "legs": []}]}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *a):
        pass


def ls(d):
    return sh(f"run-as {PKG} ls {d}")


def screen():
    """Los textos de la pantalla con su posición."""
    sh("uiautomator dump /data/local/tmp/u.xml", timeout=40)
    x = sh("cat /data/local/tmp/u.xml")
    return [(t, (int(a) + int(c)) // 2, (int(b) + int(d)) // 2)
            for t, a, b, c, d in re.findall(r'text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x) if t]


def tap(text):
    for t, x, y in screen():
        if t == text:
            sh(f"input tap {x} {y}")
            time.sleep(3)
            return True
    return False


def page():
    """La dirección que muestra la pantalla, ya alcanzable desde aquí."""
    for _ in range(4):
        for t, _, _ in screen():
            m = re.search(r":(\d+)/([a-z0-9]{10})$", t)
            if m:
                adb("forward", f"tcp:{m[1]}", f"tcp:{m[1]}")
                return f"http://127.0.0.1:{m[1]}/{m[2]}"
        time.sleep(2)
    return None


def http_(url, data=None):
    try:
        with urllib.request.urlopen(urllib.request.Request(url, data=data), timeout=60) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, b""
    except Exception as e:
        return 0, str(e).encode()


def sees(part):
    return any(part in t for t, _, _ in screen())


threading.Thread(target=http.server.ThreadingHTTPServer(("127.0.0.1", 5000), Osrm).serve_forever, daemon=True).start()
adb("wait-for-device")
while sh("getprop sys.boot_completed").strip() != "1":
    time.sleep(3)
time.sleep(15)
sh("input keyevent 82")
print(adb("install", "-r", "-g", APK, timeout=300).decode()[-80:])
hook("saltar", 20)
hook("idioma:en", 8)
base = dict(nav_home=place("Home", HOME), nav_work=place("Work", WORK), nav_app="internal", map_live=True,
            nav_route_url="http://10.0.2.2:5000", trip_work_on=False, trip_home_on=False, nav_alternatives=False)
set_prefs(near(HOME, 5000), **base)

# 1. Casa y trabajo: a qué distancia queda cada lugar, y guardar las rutas
hook("ajustes:12", 6)
stay(near(HOME, 5000), 3)
hook("ajustes:12", 4)
shot("lugares")
check(sees("3.1 mi from where you are"), "se ve a qué distancia queda la casa")
check(sees("Not saved"), "las rutas salen sin guardar")
hook("rutas-guardar", 8)
check(ls("files/nav_saved").count(".json") == 2, "quedan guardadas las dos rutas")
hook("ajustes:12", 5)
check(not sees("Not saved") and sees("Home to work and back"), "la fila dice que están guardadas")
shot("rutas-guardadas")

# 2. Un lugar desde el celular
hook("nav-buscar", 5)
shot("buscar")
check(tap("From phone"), "la búsqueda tiene el botón del celular")
url = page()
shot("codigo-lugar")
check(bool(url), "la pantalla muestra la dirección")
if url:
    st, html = http_(url)
    check(st == 200 and b"Send to the screen" in html, "el celular abre la página")
    check(http_(url[:-1] + "1")[0] == 404 and http_(url.rsplit("/", 1)[0] + "/")[0] == 404, "sin la clave no se entra")
    st, r = http_(url + "/place", b"   ")
    check(r[:1] == b"0" and http_(url)[0] == 200, "vacío: avisa y la página sigue")
    st, r = http_(url + "/place", "My test place\nhttps://www.google.com/maps/place/X/data=!8m2!3d30.05!4d31.24".encode())
    check(r[:1] == b"1", "el lugar llega: " + r.decode())
    time.sleep(3)
    shot("lugar-del-celular")
    check(sees("X  ·  ") and sees("Go now"), "la pantalla pregunta qué hacer con el lugar")
    check("nav_active.json" not in ls("files"), "la ruta no empieza sin preguntar")
    check(http_(url)[0] != 200, "la página se cierra después de usarla")
    tap("Go now")
    time.sleep(6)
    check("nav_active.json" in ls("files"), "«Go now» empieza la ruta")
    hook("nav-salir", 3)

# 3. La copia de seguridad: bajarla, cambiar algo y devolverla
hook("celular-copia", 5)
url = page()
shot("codigo-copia")
check(bool(url), "la copia muestra la dirección")
if url:
    st, copia = http_(url + "/file")
    ok = False
    try:
        ok = json.loads(copia)["app"] == "StradaOS"
    except Exception as e:
        print("copia:", e, copia[:200])
    check(ok, "la copia se descarga completa")
    st, r = http_(url + "/restore", b'{"hola": 1}')
    check(r[:1] == b"0", "otro archivo se rechaza")
    sh("input keyevent 4")
    time.sleep(2)
    check(http_(url)[0] != 200, "al cerrar el código se cierra la página")
    set_prefs(near(HOME, 5000), nav_home=None)
    hook("celular-copia", 5)
    nueva = page()
    check(bool(nueva) and nueva.split("/")[-1] != url.split("/")[-1], "cada vez hay una clave nueva")
    st, r = http_(f"{nueva}/restore", copia)
    check(r[:1] == b"1", "la copia llega: " + r.decode())
    time.sleep(3)
    shot("restaurar")
    check("nav_home" not in prefs(), "no se cambia nada sin confirmar")
    check(tap("Restore"), "la pantalla pide confirmar")
    time.sleep(6)
    check("nav_home" in prefs(), "al confirmar vuelve la casa")

# 4. Sin internet: la ruta guardada sirve aunque se borre el caché
sh(f"am force-stop {PKG}")
sh(f"run-as {PKG} sh -c 'rm -rf cache/nav_routes files/nav_active.json'")
sh("svc wifi disable")
sh("svc data disable")
time.sleep(6)
set_prefs(HOME, **base)
hook("celular-lugar", 5)
shot("sin-red")
sh("input keyevent 4")
hook(f"nav-ir:{WORK[0]},{WORK[1]},Work", 8)
act = sh(f"run-as {PKG} cat files/nav_active.json")
print("INFO  red:", sh("dumpsys connectivity | grep -i 'active default'")[:200])
check('"src":"cache"' in act, "sin internet usa la ruta guardada")
shot("ruta-guardada")
hook("nav-salir", 3)
sh(f"run-as {PKG} sh -c 'rm -rf cache/nav_routes files/nav_saved files/nav_active.json'")
hook(f"nav-ir:{WORK[0]},{WORK[1]},Work", 2)
shot("sin-ruta")
check("nav_active.json" not in ls("files"), "sin nada guardado no hay ruta")

log = sh("logcat -d")
with open(f"{OUT}/logcat.txt", "w", encoding="utf-8") as f:
    f.write("\n".join(l for l in log.split("\n") if re.search(r"Strada|AndroidRuntime|FATAL", l))[-200000:])
crash = "FATAL EXCEPTION" in log and PKG in log[log.find("FATAL EXCEPTION"):][:400]
check(not crash, "la app no se cerró")
print(sh(f"run-as {PKG} cat files/fallos.txt")[-3000:])
print("\n".join(l for l in log.split("\n") if "StradaNav" in l)[-3000:])
print("\n".join(sorted(set(l for l in log.split("\n") if "StradaI18n" in l))[-20:]))
# Hoja con todas las capturas en el registro del trabajo, para verlas sin descargar el artefacto
try:
    import base64
    import io
    from PIL import Image
    fs = sorted(x for x in os.listdir(OUT) if x.endswith(".png"))
    hoja = Image.new("RGB", (1536, 450 * ((len(fs) + 1) // 2)))
    for i, x in enumerate(fs):
        hoja.paste(Image.open(f"{OUT}/{x}").convert("RGB").resize((768, 450)), (i % 2 * 768, i // 2 * 450))
    buf = io.BytesIO()
    hoja.save(buf, "JPEG", quality=70)
    d = base64.b64encode(buf.getvalue()).decode()
    print("HOJA " + " ".join(fs))
    for i in range(0, len(d), 4000):
        print("JPG64 " + d[i:i + 4000])
except Exception as e:
    print("sin hoja:", e)
with open(f"{OUT}/resultado.txt", "w", encoding="utf-8") as f:
    f.write("\n".join(fails) or "todo bien")
sys.exit(1 if fails else 0)
