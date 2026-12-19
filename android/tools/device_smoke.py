"""Run on a clean Android emulator with adb available.
Exercises the actual app and system folder picker using an original test clip.
"""
from pathlib import Path
import re
import subprocess
import sys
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
    video = Path(__file__).parent / "fixtures" / "popcorn-qa.mp4"
    adb("shell", "mkdir", "-p", "/sdcard/Download/PopcornQA")
    # Write through the shell UID: Android's scoped storage can deny adbd's sync writer.
    path = "/sdcard/Download/PopcornQA/Popcorn QA Demo.mp4"
    try:
        subprocess.run(["adb", "shell", f"cat > '{path}'"], input=video.read_bytes(), check=True, timeout=25)
    except subprocess.CalledProcessError:
        # The Google APIs test image supports root. Stage in the real media directory if needed.
        adb("root")
        adb("wait-for-device")
        real_path = "/data/media/0/Download/PopcornQA/Popcorn QA Demo.mp4"
        adb("shell", "mkdir", "-p", "/data/media/0/Download/PopcornQA")
        adb("push", str(video), real_path)
        adb("shell", "chown", "-R", "1023:1023", "/data/media/0/Download/PopcornQA")
        adb("shell", "restorecon", "-R", "/data/media/0/Download/PopcornQA")
    adb("shell", "ls", "-la", "/sdcard/Download/PopcornQA")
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
    adb("shell", "input", "keyevent", "4")
    time.sleep(0.6)
    click("TV Shows tab")
    must("No episodes found")
    click("Movies tab")
    must("Popcorn QA Demo")
    click("Home tab")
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
    click("Settings tab")
    must("Switch to Light")
    shot("06-dark-settings")
    click("Switch to Light")
    must("Switch to Dark")
    shot("07-light-settings")
    click("Home tab")
    must("Continue watching")
    time.sleep(1)
    shot("08-library-light")
    click("Open menu")
    must("TV Shows")
    shot("09-sidebar-light")
    print("Installed and verified picker, sidebar, player options, saved resume, and light theme.")
except Exception as exc:
    print(exc, file=sys.stderr)
    shot("failure")
    (OUT / "logcat.txt").write_bytes(adb("logcat", "-d", "-t", "400"))
    raise
