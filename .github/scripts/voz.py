#!/usr/bin/env python3
"""Voz de la navegación en el emulador: qué se dice y cuándo en «Todo», «Lo importante» y «Silencio».

Uso: voz.py app.apk carpeta_de_capturas
Maneja con el GPS del emulador una ruta de mentira con nombres de calles en árabe; StradaOS Prueba anota en el logcat
(StradaVoz) cada frase que manda a la voz.
"""
import base64
import http.server
import io
import json
import math
import os
import re
import subprocess
import sys
import threading
import time

PKG = "com.stradaos.launcher.debug"
ACT = PKG + "/com.stradaos.launcher.Main"
APK, OUT = sys.argv[1], sys.argv[2]
PREFS = "shared_prefs/launcher.xml"
# 900 m al norte, derecha 700 m, una calle que cambia de nombre, izquierda 600 m y llegada
KX = 111320 * math.cos(math.radians(30.05))
XY = [(0, 0), (0, 900), (700, 900), (1400, 900), (1400, 1500)]
PTS = [(30.0444 + y / 111320, 31.2357 + x / KX) for x, y in XY]
os.makedirs(OUT, exist_ok=True)
fails, shots = [], 0


def adb(*a, timeout=60):
    try:
        return subprocess.run(["adb", *a], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        return b""


def sh(cmd, **k):
    return adb("shell", cmd, **k).decode("utf-8", "replace").replace("\r", "")


def shot(name):
    global shots
    shots += 1
    sh("screencap -p /data/local/tmp/s.png")
    adb("pull", "/data/local/tmp/s.png", f"{OUT}/{shots:02d}-{name}.png")


def check(ok, what):
    print(("OK    " if ok else "FALLA ") + what, flush=True)
    if not ok:
        fails.append(what)


def hook(v, wait=4):
    sh(f"am start -n {ACT} --es prueba '{v}'")
    time.sleep(wait)


KNOT = 1.852   # Android 8.1 y anteriores toman los nudos del emulador como m/s (se ajusta al arrancar)


def fix(p, kmh):
    adb("emu", "geo", "fix", f"{p[1]:.6f}", f"{p[0]:.6f}", "30", "8", f"{kmh / KNOT:.1f}", timeout=10)


def stay(p, secs):
    end = time.time() + secs
    while time.time() < end:
        fix(p, 0)
        time.sleep(1)


def drive(kmh, upto=None):
    """Recorre la ruta a kmh de verdad (la posición sale del reloj, aunque el emulador vaya lento)."""
    seg = [math.dist(XY[i], XY[i + 1]) for i in range(len(XY) - 1)]
    total, t0 = sum(seg), time.time()
    while True:
        d = (time.time() - t0) * kmh / 3.6
        end = d >= (upto or total)
        d = min(d, upto or total)
        i = 0
        while i < len(seg) - 1 and d > seg[i]:
            d -= seg[i]
            i += 1
        k = d / seg[i]
        a, b = PTS[i], PTS[i + 1]
        fix((a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k), kmh)
        if end:
            return
        time.sleep(0.8)


def spoken():
    return [l.split("StradaVoz:", 1)[1].strip() for l in sh("logcat -d -s StradaVoz:V").split("\n") if "StradaVoz:" in l]


def prefs():
    return sh(f"run-as {PKG} cat {PREFS}")


def nodes():
    x = ""
    for _ in range(4):   # con el mapa moviéndose a veces no alcanza a leer la pantalla
        sh("rm -f /data/local/tmp/u.xml")
        r = sh("uiautomator dump /data/local/tmp/u.xml", timeout=30)
        x = sh("cat /data/local/tmp/u.xml")
        if "<node" in x:
            break
        print("uiautomator:", r.strip()[-120:], flush=True)
        time.sleep(2)
    out = []
    for n in re.findall(r"<node [^>]*>", x):
        g = dict(re.findall(r'([\w-]+)="([^"]*)"', n))
        b = list(map(int, re.findall(r"\d+", g.get("bounds", ""))))
        if len(b) == 4:
            out.append((g.get("text", ""), g.get("content-desc", ""), b))
    return out


def find(text=None, desc=None):
    for t, d, b in nodes():
        if (text is not None and t == text) or (desc is not None and d == desc):
            return b
    return None


def where():
    """El botón y las opciones que se ven, según la propia app (uiautomator no lee la pantalla si el mapa se mueve)."""
    sh("logcat -c -b main")
    hook("voz:donde", 4)
    m = re.findall(r"StradaDonde: fin(.*)", sh("logcat -d -s StradaDonde:V"))
    check(bool(m), "la app contesta dónde está el botón") if not m else None
    r = [tuple(map(int, x.split(","))) for x in m[-1].split()] if m else []
    return (r[0] if r else None), r[1:]


def tap(b):
    sh(f"input tap {(b[0] + b[2]) // 2} {(b[1] + b[3]) // 2}")
    time.sleep(1.5)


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
    def do_GET(self):
        def step(i, kind, mod, name, dist):
            return {"distance": dist, "duration": dist / 12, "name": name,
                    "maneuver": {"type": kind, "modifier": mod, "location": [PTS[i][1], PTS[i][0]]}}
        steps = [step(0, "depart", "", "شارع التحرير", 900), step(1, "turn", "right", "شارع قصر النيل", 700),
                 step(2, "new name", "straight", "شارع الجلاء", 700), step(3, "turn", "left", "شارع رمسيس", 600),
                 step(4, "arrive", "", "", 0)]
        body = json.dumps({"code": "Ok", "routes": [{"geometry": polyline(PTS), "distance": 2900, "duration": 242,
                                                     "legs": [{"steps": steps}]}]}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *a):
        pass


def set_prefs(**kv):
    sh(f"am force-stop {PKG}")
    time.sleep(1)
    x = prefs()
    for k, v in kv.items():
        x = re.sub(rf'\s*<(string|int|boolean|float|long) name="{k}"(>.*?</string>|[^>]*/>)', "", x)
        if v is None:
            continue
        e = f'<boolean name="{k}" value="{str(v).lower()}" />' if isinstance(v, bool) else f'<string name="{k}">{v}</string>'
        x = x.replace("</map>", e + "\n</map>")
    with open("/tmp/launcher.xml", "w", encoding="utf-8") as f:
        f.write(x)
    adb("push", "/tmp/launcher.xml", "/data/local/tmp/launcher.xml")
    sh("chmod 644 /data/local/tmp/launcher.xml")
    sh(f"run-as {PKG} sh -c 'cat /data/local/tmp/launcher.xml > {PREFS}'")
    fix(PTS[0], 0)
    sh(f"am start -n {ACT}")
    stay(PTS[0], 10)


def route():
    stay(PTS[0], 4)
    sh("logcat -c")
    hook(f"nav-ir:{PTS[-1][0]},{PTS[-1][1]},Work", 5)


threading.Thread(target=http.server.ThreadingHTTPServer(("127.0.0.1", 5000), Osrm).serve_forever, daemon=True).start()
adb("wait-for-device")
while sh("getprop sys.boot_completed").strip() != "1":
    time.sleep(3)
time.sleep(15)
if int(sh("getprop ro.build.version.sdk").strip()) <= 27:
    KNOT = 3.6
# la voz Pico del emulador se cierra sola en Android 8.1 y su aviso tapa la pantalla: aquí solo importa lo que se le manda
sh("pm disable-user --user 0 com.svox.pico")
sh("input keyevent 82")
print(adb("install", "-r", "-g", APK, timeout=300).decode()[-80:])
hook("saltar", 20)
hook("idioma:en", 8)
base = dict(nav_app="internal", map_live=True, nav_route_url="http://10.0.2.2:5000", nav_alternatives=False, speed_unit="kmh")

# 0. El interruptor de antes se respeta: apagado = Silencio
set_prefs(**base, nav_voice=False)
route()
check(spoken() == [], "con la voz apagada desde antes, sigue en silencio")
hook("nav-salir", 2)
set_prefs(**base, nav_voice=None)

# 1. El botón: solo con ruta; abre las tres opciones; elegir cambia el modo
check(where()[0] is None, "sin ruta no hay botón de voz")
route()
b = where()[0]
check(b is not None, "con ruta aparece el botón de voz")
shot("boton")
if b:
    tap(b)
    shot("opciones")
    sh("logcat -c -b main")
    o = where()[1]
    check(len(o) == 3, "se ven las tres opciones")
    if len(o) == 3:
        check(all(0 <= v[0] and v[2] <= 1024 and 0 <= v[1] and v[3] <= 600 for v in o), "las opciones caben en la pantalla")
        tap(o[1])
        time.sleep(2)
        check('name="nav_voice_level" value="1"' in prefs(), "tocar «Important» lo elige")
        check(not where()[1], "al elegir se cierran")
        tap(b)
        time.sleep(1)
        shot("opciones-importante")
        time.sleep(8)
        check(not where()[1], "se cierran solas")
hook("voz:menu", 3)
shot("menu-de-la-ruta")
sh("input keyevent 4"); time.sleep(1)
hook("nav-salir", 3)
check(where()[0] is None, "al terminar la ruta se va el botón")


# 2. Lo que se dice en cada modo
def trip(mode, kmh):
    hook(f"voz:{mode}", 2)
    route()
    drive(kmh)
    time.sleep(3)
    s = spoken()
    hook("nav-salir", 2)
    print(f"  modo {mode} a {kmh} km/h:", *s, sep="\n      ", flush=True)
    return s


T, I = trip(2, 55), trip(1, 55)
F, M = trip(1, 90), trip(0, 55)
for s in (T, I, F):
    check(not any(re.search("[\u0600-\u06ff]", x) for x in s), "no se dicen nombres de calles")
check(sum("Turn right" in x for x in T) == 3, "Todo: la derecha tres veces")
check(any("straight" in x for x in T), "Todo: también «sigue recto»")
for s, d, n in ((I, "In 150 meters", "55"), (F, "In 500 meters", "90")):
    check([x for x in s if "Turn right" in x] == [d + ", Turn right"], f"Lo importante a {n}: la derecha una vez, «{d}»")
    check([x for x in s if "Turn left" in x] == [d + ", Turn left"], f"Lo importante a {n}: la izquierda una vez, «{d}»")
    check(not any("straight" in x or "Start" in x for x in s), f"Lo importante a {n}: sin «sigue recto»")
    check(sum("arrived" in x for x in s) == 1, f"Lo importante a {n}: la llegada una vez")
check(M == [], "Silencio: no dice nada")

# 3. Ajustes y los temas, con las opciones abiertas
hook("voz:1", 2)
hook("ajustes:7", 5)
for _ in range(6):
    if find(text="Navigation voice"):
        break
    sh("input swipe 640 500 640 250 600"); time.sleep(2)
shot("ajustes")
check(find(text="Navigation voice") is not None, "la opción está en los ajustes")
sh(f"am force-stop {PKG}")
sh(f"am start -n {ACT}")
stay(PTS[0], 8)
for t in ("cristal", "faro", "carbono", "cards", "cockpit", "arco", "mirage", "halo", "aurora", "cobalto"):
    hook(f"tema-premium:{t}", 10)
    route()
    b = where()[0]
    if t not in ("mirage", "halo"):   # mapa muy angosto o tapado: queda la opción del menú
        check(b is not None, f"{t}: se ve el botón")
    if b:
        tap(b)
    shot(f"tema-{t}")
    if b:
        o = where()[1]
        check(len(o) == 3 and all(0 <= v[0] and v[2] <= 1024 and 0 <= v[1] and v[3] <= 600 for v in o), f"{t}: tocarlo abre las opciones completas")
    hook("nav-salir", 2)

log = sh("logcat -d")
crash = "FATAL EXCEPTION" in log and PKG in log[log.find("FATAL EXCEPTION"):][:400]
check(not crash, "la app no se cerró")
print(sh(f"run-as {PKG} cat files/fallos.txt")[-3000:])
# Hoja con todas las capturas en el registro del trabajo, para verlas sin descargar el artefacto
from PIL import Image
fs = sorted(x for x in os.listdir(OUT) if x.endswith(".png"))
hoja = Image.new("RGB", (1536, 450 * ((len(fs) + 1) // 2)))
for i, x in enumerate(fs):
    hoja.paste(Image.open(f"{OUT}/{x}").convert("RGB").resize((768, 450)), (i % 2 * 768, i // 2 * 450))
buf = io.BytesIO()
hoja.save(buf, "JPEG", quality=72)
d = base64.b64encode(buf.getvalue()).decode()
print("HOJA " + " ".join(fs))
for i in range(0, len(d), 4000):
    print("JPG64 " + d[i:i + 4000])
print("FALLAS:", fails)
sys.exit(1 if fails else 0)
