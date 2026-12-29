#!/usr/bin/env python3
"""Alerta de voltaje de la batería en el emulador, con el ELM327 simulado (elm327sim.py).

Uso: voltaje.py app.apk carpeta_de_capturas a|b   (dos partes independientes, para correrlas a la vez)
Mira la lista de alertas que ve el usuario (Ajustes → Alertas) mientras cambian el voltaje y las RPM del auto simulado.
"""
import json
import os
import re
import subprocess
import sys
import time

PKG = "com.stradaos.launcher.debug"
ACT = PKG + "/com.stradaos.launcher.Main"
APK, OUT, PART = sys.argv[1:4]
HERE = os.path.dirname(os.path.abspath(__file__))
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


def car(**kv):
    with open("/tmp/elm-set.tmp", "w") as f:
        json.dump(kv, f)
    os.replace("/tmp/elm-set.tmp", "/tmp/elm-set.json")
    print(f"  {time.strftime('%H:%M:%S')} auto: {kv}", flush=True)
    return time.time()


def mode(m):
    with open("/tmp/elm-mode", "w") as f:
        f.write(m)


def alerts():
    """Las alertas de la lista; None si no se pudo leer la pantalla."""
    sh("rm -f /data/local/tmp/u.xml")
    sh("uiautomator dump /data/local/tmp/u.xml", timeout=30)
    x = sh("cat /data/local/tmp/u.xml")
    if "Alerts" not in x:
        return None
    return re.findall(r'text="((?:Voltage|Coolant)[^":]*: [^"]*)"', x)


def volt(l):
    return any(a.startswith("Voltage") for a in l)


def wait(cond, t0, limit):
    """Segundos desde t0 hasta que la lista cumple cond; None si no pasa antes de limit."""
    while time.time() - t0 < limit:
        l = alerts()
        if l is not None and cond(l):
            s = time.time() - t0
            print(f"  a los {s:.0f} s: {l}", flush=True)
            return s
    return None


def never(cond, t0, until, what):
    """Comprueba que cond no pasa hasta «until» s desde t0, con lecturas de verdad."""
    n = 0
    while time.time() - t0 < until:
        l = alerts()
        if l is None:
            continue
        n += 1
        if cond(l):
            return check(False, f"{what} (salió a los {time.time() - t0:.0f} s: {l})")
    check(n >= 2, f"{what} ({n} lecturas)")


mode("multi")
car(rpm=0, volt=12.3, cool=88)
sim = subprocess.Popen([sys.executable, os.path.join(HERE, "elm327sim.py")])
adb("wait-for-device")
while sh("getprop sys.boot_completed").strip() != "1":
    time.sleep(3)
time.sleep(15)
sh("pm disable-user --user 0 com.svox.pico")
sh("input keyevent 82")
print(adb("install", "-r", "-g", APK, timeout=300).decode()[-80:])
hook("saltar", 20)
hook("idioma:en", 8)
hook("pref:obd_panel_auto=false", 5)
hook("obd-addr:tcp:10.0.2.2:35000", 3)
t = time.time()
while "conectado:" not in sh("logcat -d -s StradaOBD:V") and time.time() - t < 60:
    time.sleep(2)
hook("obd-ajustes:obd_alerts", 5)
t = time.time()
while alerts() is None and time.time() - t < 60:
    time.sleep(1)
check(alerts() is not None, "se lee la página de alertas")

if PART == "a":
    # 1. Contacto puesto, motor apagado: 12,3 V es normal
    never(volt, time.time(), 20, "motor apagado a 12,3 V: sin alerta")

    # 2. El caso de todos los días: arranca bajo y a los 40 s ya carga. No tiene que salir nada
    t = car(rpm=800, volt=12.3, cool=88)
    never(volt, t, 40, "recién encendido a 12,3 V: sin alerta")
    t = car(rpm=1500, volt=14.1, cool=88)
    never(volt, t, 40, "carga antes del minuto: nunca hubo alerta")

    # 3. No carga de verdad: avisa pasado el minuto. De paso, una alerta de temperatura que tiene que quedarse
    car(rpm=0, volt=12.3, cool=88)
    time.sleep(6)
    t = car(rpm=800, volt=12.3, cool=102)
    never(volt, t, 58, "sin cargar: nada en el primer minuto")
    s = wait(volt, t, 110)
    check(s is not None and s >= 60, "sin cargar: avisa después del minuto")
    hook("obd-panel", 4)
    shot("panel-con-alerta")
    sh("input keyevent 4")
    time.sleep(2)
    hook("obd-ajustes:obd_alerts", 5)
    shot("alerta-voltaje-bajo")
    check(any(a.startswith("Coolant") for a in alerts() or []), "la alerta de temperatura también está")

    # 4. Normal solo 6 s: se queda. Normal 10 s: se va, y la de temperatura no
    car(rpm=1500, volt=14.1, cool=88)
    time.sleep(6)
    t = car(rpm=1500, volt=12.3, cool=88)
    never(lambda l: not volt(l), t, 9, "6 s normal no alcanzan: la alerta sigue")
    t = car(rpm=1500, volt=14.1, cool=88)
    s = wait(lambda l: not volt(l), t, 40)
    check(s is not None and s >= 9.5, "10 s normal: la alerta de voltaje se quita sola")
    check(any(a.startswith("Coolant") for a in alerts() or []), "la alerta de temperatura sigue en la lista")
    shot("se-fue-la-de-voltaje")
    hook("obd-panel", 4)
    shot("panel-sin-la-de-voltaje")
    sh("input keyevent 4")
    time.sleep(2)
else:
    # 5. Contacto apagado un rato sin ver las RPM en cero, y otro arranque: vuelve a haber un minuto
    car(rpm=1500, volt=14.1, cool=88)
    time.sleep(30)
    mode("off")
    time.sleep(45)
    t = car(rpm=800, volt=12.3, cool=88)
    mode("multi")
    never(volt, t, 45, "otro arranque después de apagar: sin alerta en el primer minuto")

    # 6. 11,6 V recién encendido: avisa sin esperar el minuto
    car(rpm=0, volt=12.8, cool=88)
    time.sleep(6)
    t = car(rpm=800, volt=11.6, cool=88)
    s = wait(volt, t, 55)
    check(s is not None and s >= 14, "11,6 V recién encendido: avisa dentro del primer minuto")
    shot("muy-bajo-al-encender")
    t = car(rpm=1500, volt=14.1, cool=88)
    check(wait(lambda l: not volt(l), t, 40) is not None, "y también se quita sola")

    # 7. Voltaje alto recién encendido: el minuto no lo tapa
    car(rpm=0, volt=12.8, cool=88)
    time.sleep(6)
    t = car(rpm=800, volt=15.5, cool=88)
    check(wait(lambda l: any("high" in a for a in l if a.startswith("Voltage")), t, 55) is not None,
          "15,5 V recién encendido: avisa dentro del primer minuto")

log = sh("logcat -d")
check(not ("FATAL EXCEPTION" in log and PKG in log[log.find("FATAL EXCEPTION"):][:400]), "la app no se cerró")
print(sh("logcat -d -s StradaOBD:V")[-5000:])
sim.kill()
print("FALLAS:", fails)
sys.exit(1 if fails else 0)
