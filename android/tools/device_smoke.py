"""Run on a clean Android emulator with adb and ffmpeg available.
Exercises the actual app and system folder picker using an original test clip.
"""
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
from xml.etree import ElementTree as ET

PACKAGE = "io.github.devayesh.popcorn"
OUT = Path("device-evidence")
OUT.mkdir(exist_ok=True)


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=25)


def state():
    adb("shell", "uiautomator", "dump", "/sdcard/popcorn-ui.xml")
    return ET.fromstring(adb("shell", "cat", "/sdcard/popcorn-ui.xml"))


def label(node):
    return [node.get("text", ""), node.get("content-desc", "")]


def find(names, seconds=18, prefix=False):
    end = time.monotonic() + seconds
    tree = None
    while time.monotonic() < end:
        tree = state()
        for node in tree.iter("node"):
            if node.get("enabled") != "true":
                continue
            if any(v.casefold() == x.casefold() or
                   (prefix and v.casefold().startswith(x.casefold()))
                   for x in names for v in label(node)):
                return node
        time.sleep(0.3)
    if tree is not None:
        (OUT / "last-view.xml").write_bytes(ET.tostring(tree))
    return None


def must(*names, prefix=False):
    node = find(names, prefix=prefix)
    if node is None:
        raise RuntimeError(f"Could not find {names}")
    return node


def tap(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def click(*names):
    tap(must(*names))


def shot(name):
    png = adb("exec-out", "screencap", "-p")
    if not png.startswith(b"\x89PNG"):
        raise RuntimeError("Invalid screenshot")
    (OUT / f"{name}.png").write_bytes(png)


try:
    with tempfile.TemporaryDirectory() as tmp:
        video = Path(tmp) / "Popcorn QA Demo.mp4"
        subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi",
                        "-i", "testsrc2=size=480x270:rate=24", "-f", "lavfi",
                        "-i", "sine=frequency=440:sample_rate=44100", "-t", "38",
                        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "ultrafast",
                        "-c:a", "aac", "-movflags", "+faststart", str(video)], timeout=40, check=True)
        adb("shell", "mkdir", "-p", "/sdcard/Download/PopcornQA")
        adb("push", str(video), "/sdcard/Download/PopcornQA/Popcorn QA Demo.mp4")
    adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    click("Choose folder")
    folder = find(("PopcornQA",), seconds=5)
    if folder is None:
        roots = find(("Show roots", "Open navigation drawer"), seconds=6)
        if roots is not None:
            tap(roots)
        click("Downloads", "Download")
        folder = must("PopcornQA")
    tap(folder)
    click("Use this folder")
    click("Allow")
    must("Popcorn QA Demo")
    time.sleep(2)
    shot("01-library-dark")
    click("Open menu")
    must("TV Shows")
    shot("02-sidebar")
    click("Home")
    click("Details")
    must("Popcorn QA Demo.mp4")
    click("Play")
    must("Playback")
    time.sleep(2)
    click("+10 s")
    click("Playback")
    must("Audio tracks")
    shot("03-playback-options")
    adb("shell", "input", "keyevent", "4")
    shot("04-player")
    click("‹  Library", "‹ Library")
    must("Continue watching")
    shot("05-resume")
    click("Open menu")
    click("Settings")
    click("Switch to Light")
    must("Switch to Dark")
    shot("06-light-settings")
    print("Installed and verified picker, sidebar, player options, saved resume, and light theme.")
except Exception as exc:
    print(exc, file=sys.stderr)
    shot("failure")
    (OUT / "logcat.txt").write_bytes(adb("logcat", "-d", "-t", "400"))
    raise
