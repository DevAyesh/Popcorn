"""Run on a clean Android emulator with adb available.
Exercises the actual app and system folder picker using an original test clip.
"""
from pathlib import Path
import json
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


def seed_ratings():
    # Exercise real Android rendering with deterministic, explicitly fictional cached metadata.
    # No API key, live requests, or production feature flags are needed.
    adb("shell", "am", "force-stop", PACKAGE)
    data = {
        "v2:movie::coastal signal": ("Coastal Signal", 8.4, "tt98765431"),
        "v2:movie::popcorn qa demo": ("Popcorn QA Demo", None, None),
        "v2:tv::night shift:s1e2": ("The Night Watch", 7.6, "tt98765432"),
    }
    adb("shell", "run-as", PACKAGE, "mkdir", "-p", "cache/tmdb-catalog")
    for identity, (title, rating, imdb_id) in data.items():
        h = 0
        for char in identity:
            h = (h * 31 + ord(char)) & 0xffffffff
        name = f"cache/tmdb-catalog/m-{h:x}.json"
        item = dict(id=identity, at=int(time.time() * 1000), title=title, year="",
                    rating=rating, hasPoster=False, imdbId=imdb_id,
                    description="Synthetic metadata for Android QA only.")
        subprocess.run(["adb", "shell", f"run-as {PACKAGE} sh -c 'cat > {name}'"],
                       input=json.dumps(item).encode(), check=True, timeout=25)
    prefs_path = "shared_prefs/popcorn.xml"
    prefs = ET.fromstring(adb("shell", "run-as", PACKAGE, "cat", prefs_path))
    ET.SubElement(prefs, "string", name="tmdb_key").text = "local-fixture-only"
    subprocess.run(["adb", "shell", f"run-as {PACKAGE} sh -c 'cat > {prefs_path}'"],
                   input=ET.tostring(prefs, encoding="utf-8", xml_declaration=True), check=True, timeout=25)
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity")


try:
    adb("shell", "settings", "put", "global", "animator_duration_scale", "1")
    fixtures = Path(__file__).parent / "fixtures"
    media = {
        "popcorn-qa.mp4": "Popcorn QA Demo.mp4",
        "coastal-signal.mp4": "Coastal Signal.mp4",
        "night-shift.mp4": "Night Shift S01E02.mp4",
    }
    folder_path = "/sdcard/Download/PopcornQA"
    adb("shell", "mkdir", "-p", folder_path)
    for filename, display_name in media.items():
        video = fixtures / filename
        # Write through the shell UID: scoped storage can deny adbd's sync writer.
        try:
            subprocess.run(["adb", "shell", f"cat > '{folder_path}/{display_name}'"],
                           input=video.read_bytes(), check=True, timeout=25)
        except subprocess.CalledProcessError:
            # The Google APIs test image supports root.
            adb("root")
            adb("wait-for-device")
            real_dir = "/data/media/0/Download/PopcornQA"
            adb("shell", "mkdir", "-p", real_dir)
            adb("push", str(video), f"{real_dir}/{display_name}")
            adb("shell", "chown", "-R", "1023:1023", real_dir)
            adb("shell", "restorecon", "-R", real_dir)
    adb("shell", "ls", "-la", "/sdcard/Download/PopcornQA")
    adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
    # Capture on-device video without a display reconfiguration during startup.
    # The regular functional assertions below still run if recording is unsupported.
    adb("shell", "settings", "put", "global", "animator_duration_scale", "3")
    remote_record = "/sdcard/popcorn-launch.mp4"
    recorder = subprocess.Popen(["adb", "shell", "screenrecord", "--size", "540x1200",
                                 "--bit-rate", "1600000", "--time-limit", "8", remote_record])
    time.sleep(0.8)
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    shot("00-typewriter-fallback")
    if recorder.wait(timeout=15) == 0:
        adb("pull", remote_record, str(OUT / "00-typewriter-capture.mp4"))
    else:
        print("Emulator screenrecord was unavailable.", file=sys.stderr)
    click("Choose folder")
    adb("shell", "settings", "put", "global", "animator_duration_scale", "1")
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
    def assert_no_sidebar():
        labels = [value for node in state().iter("node") for value in label(node)]
        if "Open menu" in labels or "Popcorn navigation" in labels:
            raise RuntimeError("Legacy sidebar is still in the app's navigation")

    def movies(screenshot):
        click("Movies tab")
        must("Coastal Signal, Movie", prefix=True)
        must("Popcorn QA Demo, Movie", prefix=True)
        assert_no_sidebar()
        time.sleep(1)
        shot(screenshot)

    movies("01-movies-dark")
    click("TV Shows tab")
    must("Night Shift S01E02, Episode", prefix=True)
    shot("02-episodes-dark")
    click("Movies tab")
    tap(must("Popcorn QA Demo, Movie", prefix=True))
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
    click("Home tab")
    must("Continue watching")
    must("Popcorn QA Demo, Movie, Resume at", prefix=True)
    shot("05-resume-dark")
    click("Settings tab")
    must("Switch to Light")
    shot("06-dark-settings")
    click("Switch to Light")
    must("Switch to Dark")
    shot("07-light-settings")
    click("Home tab")
    must("Continue watching")
    must("Popcorn QA Demo, Movie, Resume at", prefix=True)
    shot("08-resume-light")
    movies("09-movies-light")
    adb("shell", "settings", "put", "global", "animator_duration_scale", "0")
    click("TV Shows tab")
    tap(must("Night Shift S01E02, Episode", prefix=True))
    must("Night Shift S01E02.mp4")
    click("Cancel")
    movies("10-movies-reduced-motion")
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    must("Home tab")
    must("Continue watching")
    shot("11-relaunch-reduced-motion")
    seed_ratings()
    click("Movies tab")
    must("Coastal Signal, Movie, TMDB 8.4")
    unrated = must("Popcorn QA Demo, Movie", prefix=True)
    if "TMDB" in unrated.get("content-desc", ""):
        raise RuntimeError("Unrated movie should not show a score")
    shot("12-movie-rating-fixture")
    click("TV Shows tab")
    click("Night Shift S01E02, Episode, TMDB 7.6")
    must("View on IMDb")
    shot("13-episode-details-fixture")
    click("Cancel")
    shot("14-episode-rating-fixture")
    print("Verified startup, folder picker, dock-only navigation, card details, playback, resume, both themes, "
          "and navigation with animations disabled.")
except Exception as exc:
    print(exc, file=sys.stderr)
    shot("failure")
    (OUT / "logcat.txt").write_bytes(adb("logcat", "-d", "-t", "400"))
    raise
finally:
    adb("shell", "settings", "put", "global", "animator_duration_scale", "1")
