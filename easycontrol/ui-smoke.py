"""Exercise the debug APK on the disposable Actions emulator."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path("screens")
OUT.mkdir(exist_ok=True)


def adb(*args):
    return subprocess.check_output(["adb", *args])


def screen(name):
    time.sleep(1)
    (OUT / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))


def find(key):
    for _ in range(4):
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        root = ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml"))
        for node in root.iter("node"):
            if node.get("resource-id", "").endswith(":id/" + key):
                return node
        time.sleep(1)
    raise AssertionError("Missing view " + key)


def tap(key):
    x, y, x2, y2 = map(int, re.findall(r"\d+", find(key).get("bounds")))
    adb("shell", "input", "tap", str((x+x2)//2), str((y+y2)//2))
    time.sleep(0.5)


def back():
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(0.6)


try:
    adb("shell", "am", "start", "-W", "-n", "com.adblink.app.dev/com.adblink.app.MainActivity")
    find("quick_qr")
    screen("home")
    tap("button_set")
    find("set_other")
    screen("settings")
    find("card_fastboot")
    screen("local")
    tap("card_diagnostics")
    find("diagnostics_view")
    back()
    back()
    tap("button_add")
    screen("add")
    tap("ok")
    tap("address")
    adb("shell", "input", "text", "192.0.2.1")
    back()
    tap("ok")
    find("device_name")
    screen("devices")
    tap("device_more")
    screen("menu")
    back()
    find("connection_action")
    # A saved address has no device menu until an ADB handshake succeeds.
    tree = adb("exec-out", "cat", "/sdcard/ui.xml")
    assert b":id/card_shell" not in tree
    assert b":id/nav_tools" not in tree
    adb("shell", "cmd", "uimode", "night", "yes")
    time.sleep(2)
    find("connection_status")
    screen("dark")
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", "1")
    time.sleep(2)
    find("device_name")
    screen("landscape")
except Exception:
    screen("failure")
    print(adb("logcat", "-d", "-s", "AndroidRuntime:E", "ADBLink:E").decode())
    raise
