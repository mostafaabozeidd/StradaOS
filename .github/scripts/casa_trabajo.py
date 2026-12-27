#!/usr/bin/env python3
"""Casa y trabajo en el emulador: mueve el GPS y revisa la pregunta, la ruta y la llegada.

Uso: casa_trabajo.py app.apk carpeta_de_capturas
Los dos lugares son plazas públicas de El Cairo, solo para la prueba.
"""
import http.server
import json
import os
import re
import subprocess
import sys
import threading
import time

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


def done(which):
    return f'name="trip_{which}_done"' in prefs()


def routing():
    return "nav_active.json" in sh(f"run-as {PKG} ls files")


def asking():
    """La pregunta es una segunda ventana de StradaOS."""
    return len(re.findall(r"Window #\d+ Window\{[^}]*" + re.escape(ACT), sh("dumpsys window windows"))) > 1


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


def drive(a, b, secs, kmh=30, stop=None):
    """De a hacia b, una posición por segundo. Con stop, para en cuanto stop() sea cierto (y lo devuelve)."""
    for i in range(secs):
        t = i / secs
        fix(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, kmh)
        time.sleep(1)
        if stop and i % 2 and stop():
            return True
    return False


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


asked = []


class Osrm(http.server.BaseHTTPRequestHandler):
    """Un servidor de rutas de mentira (línea recta): la prueba no depende de los públicos. La primera vez falla, como un
    carro que todavía no tiene internet, para probar que StradaOS lo intenta de nuevo."""

    def do_GET(self):
        asked.append(self.path)
        if len(asked) == 1:
            self.send_error(503)
            return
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


threading.Thread(target=http.server.ThreadingHTTPServer(("127.0.0.1", 5000), Osrm).serve_forever, daemon=True).start()
for u in ("https://router.project-osrm.org/route/v1/driving/", "https://routing.openstreetmap.de/routed-car/route/v1/driving/"):
    q = f"{u}{HOME[1]},{HOME[0]};{WORK[1]},{WORK[0]}?overview=false"
    r = subprocess.run(["curl", "-sS", "-m", "12", "-w", " HTTP %{http_code}", q], stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    print("servidor público:", u, r.stdout.decode("utf-8", "replace")[-160:], flush=True)

adb("wait-for-device")
while sh("getprop sys.boot_completed").strip() != "1":
    time.sleep(3)
time.sleep(15)
sh("input keyevent 82")
print(adb("install", "-r", "-g", APK, timeout=300).decode()[-80:])
hook("saltar", 20)
hook("idioma:en", 8)

# Ajustes sin nada guardado, y luego con los dos lugares
hook("ajustes:12", 6)
shot("ajustes-sin-configurar")
base = dict(nav_home=place("Home", HOME), nav_work=place("Work", WORK), nav_app="internal", map_live=True,
            nav_route_url="http://10.0.2.2:5000",   # el computador que corre el emulador
            trip_work_days=127, trip_home_days=127, trip_work_from=0, trip_work_to=1435, trip_home_from=0, trip_home_to=1435,
            trip_work_done=None, trip_home_done=None)
set_prefs(HOME, **base, trip_zone=1)
hook("ajustes:12", 6)
check(prefs().count("&quot;la&quot;") == 2, "los dos lugares quedan guardados")
shot("ajustes-arriba")
sh("input swipe 640 520 640 120 500"); time.sleep(2)
shot("ajustes-medio")
sh("input swipe 640 520 640 120 500"); time.sleep(2)
shot("ajustes-abajo")

# 0. Con los servidores públicos de verdad (solo informa: pueden estar caídos o limitar a GitHub). La navegación de siempre
#    y la pregunta piden la ruta por el mismo camino, así que las dos deben dar lo mismo.
def publico(que):
    ok = False
    for _ in range(12):
        fix(*near(HOME, 60), 20)
        time.sleep(2)
        ok = ok or routing()
    lines = [l[:400] for l in sh("logcat -d -s StradaNav:V").split("\n") if "StradaNav" in l]
    print(f"INFO  {que}: {'con ruta' if ok else 'SIN ruta'}", *lines, sep="\n      ", flush=True)
    return ok


for extra in ("", "&annotations=maxspeed", "&bearings=0,60;&radiuses=50;"):
    q = f"https://router.project-osrm.org/route/v1/driving/{HOME[1]},{HOME[0]};{WORK[1]},{WORK[0]}?overview=full&geometries=polyline&steps=true{extra}"
    r = subprocess.run(["curl", "-g", "-sS", "-m", "12", "-o", "/dev/null", "-w", "HTTP %{http_code} %{time_total}s", q], stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    print("INFO  curl", extra or "(simple)", r.stdout.decode(), flush=True)
set_prefs(HOME, **{**base, "nav_route_url": None, "nav_alternatives": False}, trip_zone=1)
sh("logcat -c")
hook(f"nav-ir:{WORK[0]},{WORK[1]},Work", 2)
siempre = publico("navegación de siempre")
hook("nav-salir", 3)
sh(f"am force-stop {PKG}")
sh(f"run-as {PKG} sh -c 'rm -f files/nav_*'")
set_prefs(HOME, **{**base, "nav_route_url": None}, trip_zone=1)
sh("logcat -c")
if drive(HOME, near(HOME, 300), 20, stop=asking):
    time.sleep(1)
    sh("input tap 426 362")
    check(publico("pregunta con «Yes»") or not siempre, "«Yes» consigue la ruta igual que la navegación de siempre")
    shot("ruta-publica")
sh(f"am force-stop {PKG}")
sh(f"run-as {PKG} sh -c 'rm -rf files/nav_*'")
sh(f"run-as {PKG} ls files")

# 1. Parqueado en casa: nada. Al salir: la pregunta; sin tocar nada, la ruta al trabajo
set_prefs(HOME, **base, trip_zone=1)
stay(HOME, 12)
check(not asking(), "parqueado en casa no pregunta")
check(drive(HOME, near(HOME, 300), 20, stop=asking), "al salir de casa pregunta")
shot("pregunta-trabajo")
check(not routing(), "la ruta no empieza antes de tiempo")
stay(near(HOME, 150), 4, 20)
shot("pregunta-anillo")
stay(near(HOME, 200), 12, 20)
check(not asking(), "la pregunta se cierra sola")
check(done("work"), "queda como respondida")
for _ in range(8):
    if routing():
        break
    stay(near(HOME, 200), 5, 10)
check(routing(), "la ruta empieza sola")
check(len(asked) >= 2, "si no hay ruta a la primera, lo intenta de nuevo")
time.sleep(3)
shot("ruta-al-trabajo")

# 2. Parquea a 120 m del trabajo: a los 2 minutos se detiene la navegación
if routing():
    drive(near(WORK, 700), near(WORK, 120), 20)
    stay(near(WORK, 120), 60)
    check(routing(), "un minuto quieto no detiene la navegación")
    stay(near(WORK, 120), 80)
    check(not routing(), "parqueado cerca del trabajo se detiene la navegación")
    shot("llegada")

# 3. Sale del trabajo: «¿Vas a casa?»; con «No» no hay ruta ni vuelve a preguntar
set_prefs(WORK, **base, trip_zone=2)
stay(WORK, 6)
check(drive(WORK, near(WORK, 300), 20, stop=asking), "al salir del trabajo pregunta")
shot("pregunta-casa")
sh("input tap 598 362")
time.sleep(1)
check(not asking() and done("home"), "«No» cierra la pregunta")
check(not drive(near(WORK, 300), near(WORK, 700), 20, stop=asking), "después del «No» no vuelve a preguntar")
check(not routing(), "con «No» no hay ruta")

# 4. Pasa por la calle de la casa viniendo de otro lado: no pregunta
set_prefs(near(HOME, -900), **base, trip_zone=0)
check(not drive(near(HOME, -900), near(HOME, 900), 60, stop=asking), "pasar por la casa sin haber parqueado no pregunta")

# 5. Fuera del horario no pregunta
set_prefs(HOME, **{**base, "trip_work_days": 0}, trip_zone=1)
stay(HOME, 4)
check(not drive(HOME, near(HOME, 300), 20, stop=asking), "en un día que no está elegido no pregunta")

# 6. «Probar la pregunta» con el tema claro y «Sí»
hook("tema:claro", 6)
hook("ajustes:12", 6)
shot("ajustes-claro")

log = sh("logcat -d")
with open(f"{OUT}/logcat.txt", "w", encoding="utf-8") as f:
    f.write("\n".join(l for l in log.split("\n") if re.search(r"Strada|AndroidRuntime|FATAL", l))[-200000:])
crash = "FATAL EXCEPTION" in log and PKG in log[log.find("FATAL EXCEPTION"):][:400]
check(not crash, "la app no se cerró")
print(sh(f"run-as {PKG} cat files/fallos.txt")[-3000:])
print("\n".join(l for l in log.split("\n") if "StradaNav" in l or "StradaOS" in l and "Casa y trabajo" in l)[-3000:])
sin = sorted(set(l for l in log.split("\n") if "StradaI18n" in l))
print("\n".join(sin[-20:]))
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
