"""Functional and visual QA on a disposable Android emulator.

Run from android/: python3 tools/device_smoke.py [--baseline-apk path] [--signature-motion]
The baseline APK is optional locally; CI uses a pinned, same-signature build.
All movies, metadata and playback preferences in this script are test fixtures.
"""
import argparse
import json
from pathlib import Path
import re
import shlex
import struct
import subprocess
import time
from xml.etree import ElementTree as ET

PACKAGE = "io.github.devayesh.popcorn"
ACTIVITY = PACKAGE + "/.MainActivity"
BASELINE_SHA = "5ac378fafb17b0c4e8bcbd8a3faf264a7e431e50"
VIDEO_SURFACE = "Video. Show or hide playback controls"
OUT = Path("device-evidence")
OUT.mkdir(exist_ok=True)
PREFS = "shared_prefs/popcorn.xml"
REPORT = {"validated": [], "not_captured": []}


def adb(*args, timeout=25):
    return subprocess.check_output(["adb", *args], timeout=timeout)


def shell(*args, timeout=25):
    return adb("shell", *args, timeout=timeout)


def record_result(key, value, detail=None):
    REPORT[key].append({"check": value, **({"detail": detail} if detail else {})})
    (OUT / "checks.json").write_text(json.dumps(REPORT, indent=2) + "\n", encoding="utf-8")
    print(f"{key}: {value}" + (f" ({detail})" if detail else ""), flush=True)


def state():
    path = "/sdcard/popcorn-ui.xml"
    # UIAutomator can return a successful process status without writing a new
    # hierarchy. Never tap bounds from an older screen in that case.
    shell("rm", "-f", path)
    shell("uiautomator", "dump", path, timeout=16)
    return ET.fromstring(shell("cat", path))


def labels(node):
    return (node.get("text", ""), node.get("content-desc", ""))


def first_match(tree, names, prefix=False, clickable=False, contains=False):
    eligible = []
    for node in tree.iter("node"):
        if node.get("enabled") != "true" or (clickable and node.get("clickable") != "true"):
            continue
        if any(v.casefold() == name.casefold() or
               (prefix and v.casefold().startswith(name.casefold())) or
               (contains and name.casefold() in v.casefold())
               for name in names for v in labels(node)):
            eligible.append(node)
    return max(eligible, key=lambda n: n.get("clickable") == "true", default=None)


def find(names, seconds=14, prefix=False, clickable=False, contains=False):
    end = time.monotonic() + seconds
    tree = None
    while time.monotonic() < end:
        try:
            tree = state()
        except (subprocess.SubprocessError, ET.ParseError):
            continue
        node = first_match(tree, names, prefix, clickable, contains)
        if node is not None:
            return node
    if tree is not None:
        (OUT / "last-view.xml").write_bytes(ET.tostring(tree, encoding="utf-8"))
    return None


def must(*names, prefix=False, seconds=14, clickable=False, contains=False):
    node = find(names, seconds=seconds, prefix=prefix, clickable=clickable, contains=contains)
    if node is None:
        raise RuntimeError(f"Could not find {names}")
    return node


def bounds(node):
    return tuple(map(int, re.findall(r"\d+", node.get("bounds"))))


def tap(node):
    x1, y1, x2, y2 = bounds(node)
    if x1 >= x2 or y1 >= y2:
        raise RuntimeError("Matching control has no tappable bounds")
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def click(*names, seconds=14, prefix=False, clickable=False):
    tap(must(*names, seconds=seconds, prefix=prefix, clickable=clickable))


def key(code):
    shell("input", "keyevent", str(code))


def shot(name):
    png = adb("exec-out", "screencap", "-p")
    if not png.startswith(b"\x89PNG"):
        raise RuntimeError("Invalid screenshot")
    (OUT / f"{name}.png").write_bytes(png)


def dimensions():
    raw = adb("exec-out", "screencap", "-p")
    return struct.unpack(">II", raw[16:24])


def swipe_vertical(start=0.80, finish=0.34):
    width, height = dimensions()
    x = str(width // 2)
    shell("input", "swipe", x, str(int(height * start)), x, str(int(height * finish)), "350")


def scroll_find(*names, attempts=3, prefix=False, contains=False):
    for i in range(attempts + 1):
        n = find(names, seconds=3, prefix=prefix, contains=contains)
        if n is not None:
            return n
        if i < attempts:
            swipe_vertical()
    raise RuntimeError(f"Could not reach {names} while scrolling")


def start_app(wait=True):
    shell("am", "start", *(("-W",) if wait else ()), "-n", ACTIVITY)


def force_stop():
    shell("am", "force-stop", PACKAGE)


def fixture_files():
    fixtures = Path(__file__).parent / "fixtures"
    return {
        "Popcorn QA Demo.mp4": (fixtures / "popcorn-qa.mp4").read_bytes(),
        "Coastal Signal.mp4": (fixtures / "coastal-signal.mp4").read_bytes(),
        "Night Shift S01E02.mp4": (fixtures / "night-shift.mp4").read_bytes(),
    }


def push_media(files):
    folder = "/sdcard/Download/PopcornQA"
    shell("mkdir", "-p", folder)
    for name, payload in files.items():
        target = f"{folder}/{name}"
        try:
            subprocess.run(["adb", "shell", f"cat > {shlex.quote(target)}"],
                           input=payload, check=True, timeout=25)
        except subprocess.CalledProcessError:
            # Google APIs test image supports root; scoped storage can deny the sync UID.
            adb("root")
            adb("wait-for-device")
            physical = "/data/media/0/Download/PopcornQA"
            shell("mkdir", "-p", physical)
            subprocess.run(["adb", "shell", f"cat > {shlex.quote(f'{physical}/{name}')}"],
                           input=payload, check=True, timeout=25)
            shell("chown", "-R", "1023:1023", physical)
            shell("restorecon", "-R", physical)


def choose_media_folder():
    n = scroll_find("Choose folder", "Change folder")
    tap(n)
    folder = find(("PopcornQA",), seconds=5)
    if folder is None:
        roots = find(("Show roots", "Open navigation drawer"), seconds=5)
        if roots is not None:
            tap(roots)
        click("Downloads", "Download")
        folder = must("PopcornQA")
    tap(folder)
    click("Use this folder")
    click("Allow")


def prefs():
    return ET.fromstring(shell("run-as", PACKAGE, "cat", PREFS))


def preference(root, name):
    node = next((n for n in root if n.get("name") == name), None)
    return None if node is None else (node.text or node.get("value"))


def resume_values(root):
    return {n.get("name"): int(n.get("value", "0")) for n in root
            if n.get("name", "").startswith("resume:")}


def baseline_pass(path):
    # Exercise the last QA-verified Popcorn 3 Compose build in place.
    adb("install", "-r", str(path))
    start_app()
    must("Your library is empty", "Choose folder")
    shot("before-01-empty")
    choose_media_folder()
    settings_mode("Dark")
    click("Home tab")
    must("Continue watching", "Details", "Browse")
    time.sleep(0.6)
    shot("before-06-home-dark")
    click("Movies tab")
    must("Coastal Signal, Movie", prefix=True)
    must("Popcorn QA Demo, Movie", prefix=True)
    shot("before-02-movies-dark")
    click("TV Shows tab")
    must("Night Shift, TV series", prefix=True)
    shot("before-03-tv-dark")
    open_series()
    shot("before-series-details")
    details_back()
    click("Movies tab")
    click("Popcorn QA Demo, Movie", prefix=True)
    must("Details")
    shot("before-04-movie-details")
    click("Play")
    staged = verify_play_pause(advance_min=1)
    play_control("Forward 10 seconds")
    resumed = elapsed_time()
    if not 9 <= resumed - staged <= 11:
        raise RuntimeError(f"Popcorn 3 baseline seek moved {resumed - staged}s instead of 10s")
    shot("before-05-player")
    play_control("Back to library")
    details_back()
    click("Home tab")
    must("Continue watching")
    shot("before-09-continue-watching")
    settings_mode("Light")
    must("Light")
    if preference(prefs(), "theme") != "light":
        raise RuntimeError("Popcorn 3 baseline did not persist Light")
    shot("before-07-settings-light")
    click("Home tab")
    must("Continue watching")
    time.sleep(0.5)
    shot("before-08-home-light")
    click("Movies tab")
    must("Coastal Signal, Movie", prefix=True)
    shot("before-10-movies-light")
    click("TV Shows tab")
    must("Night Shift, TV series", prefix=True)
    shot("before-11-tv-light")
    force_stop()
    old = prefs()
    if preference(old, "theme") != "light" or not preference(old, "folder") or not any(resume_values(old).values()):
        raise RuntimeError("Baseline did not persist theme, SAF folder and playback resume point")
    record_result("validated", "Pinned Popcorn 3 before build, picker, play/pause, seek and resume",
                  BASELINE_SHA + "; same emulator and debug signer")
    return old


def write_private_file(relative_path, data):
    command = f"run-as {PACKAGE} sh -c {shlex.quote(f'cat > {relative_path}')}"
    subprocess.run(["adb", "shell", command], input=data, check=True, timeout=25)


def seed_ratings():
    """Inject fresh synthetic cache data, not release data or provider credentials."""
    force_stop()
    data = {
        "v2:movie::coastal signal": ("Coastal Signal", 8.4, "tt98765431", 102, ["Mystery", "Drama"]),
        "v2:movie::popcorn qa demo": ("Popcorn QA Demo", None, None, None, []),
        "v2:tv::night shift:s1e2": ("The Night Watch", 7.6, "tt98765432", 43, ["Drama"]),
        "v2:movie::broken format": ("Broken Format", None, None, None, []),
    }
    shell("run-as", PACKAGE, "mkdir", "-p", "cache/tmdb-catalog")
    for identity, (title, rating, imdb_id, runtime, genres) in data.items():
        h = 0
        for char in identity:
            h = (h * 31 + ord(char)) & 0xffffffff
        payload = dict(id=identity, at=int(time.time() * 1000), title=title,
                       year="2026" if rating else "", rating=rating, hasPoster=False,
                       hasBackdrop=False, imdbId=imdb_id, runtimeMinutes=runtime, genres=genres,
                       cast=[{"name": "Test Performer", "character": "Test Character"}] if rating else [],
                       description="Fictional metadata for Android QA only.")
        write_private_file(f"cache/tmdb-catalog/m-{h:x}.json", json.dumps(payload).encode())
    shared = prefs()
    for old in list(shared):
        if old.get("name") == "tmdb_key":
            shared.remove(old)
    ET.SubElement(shared, "string", name="tmdb_key").text = "local-fixture-only"
    write_private_file(PREFS, ET.tostring(shared, encoding="utf-8", xml_declaration=True))
    start_app()


def set_airplane(enabled):
    shell("cmd", "connectivity", "airplane-mode", "enable" if enabled else "disable")
    expected = b"1" if enabled else b"0"
    if shell("settings", "get", "global", "airplane_mode_on").strip() != expected:
        raise RuntimeError("Android did not switch airplane mode")


def settings_mode(name):
    click("Settings tab")
    tap(scroll_find(name))
    must("Settings tab")
    must("Appearance", "APPEARANCE")


def details_back():
    click("Back", "Back to library", "Navigate up")


def open_series():
    click("TV Shows tab")
    click("Night Shift, TV series", "Night Shift, Series", "Night Shift", prefix=True)
    return scroll_find("Night Shift S01E02", "S01E02", "Episode 2", prefix=True)


def play_control(*names):
    node = find(names, seconds=3)
    if node is None:
        width, height = dimensions()
        shell("input", "tap", str(width // 5), str(height // 2))
        node = must(*names)
    tap(node)


def record_start(name, seconds):
    remote = f"/sdcard/{name}.mp4"
    shell("rm", "-f", remote)
    proc = subprocess.Popen(["adb", "shell", "screenrecord", "--size", "720x1600",
                             "--bit-rate", "2000000", "--time-limit", str(seconds), remote])
    return proc, remote, name, seconds


def record_end(recording):
    proc, remote, name, seconds = recording
    try:
        if proc.wait(timeout=seconds + 5) != 0:
            raise RuntimeError("screenrecord is unsupported on this emulator")
        adb("pull", remote, str(OUT / f"{name}.mp4"))
        if (OUT / f"{name}.mp4").stat().st_size < 1000:
            raise RuntimeError("screenrecord returned an empty clip")
        record_result("validated", "Emulator screen recording", name)
    except (RuntimeError, subprocess.SubprocessError) as error:
        proc.kill()
        record_result("not_captured", name, str(error))


def capture_launcher():
    key(3)
    time.sleep(0.5)
    swipe_vertical(0.88, 0.19)
    icon = find(("Popcorn", "Popcorn Cinema"), seconds=5)
    if icon is None:
        record_result("not_captured", "Launcher icon", "Launcher did not expose the installed icon in app drawer")
    else:
        shot("after-01-launcher")
    key(3)


def capture_launch():
    force_stop()
    shell("settings", "put", "global", "animator_duration_scale", "3")
    recording = record_start("cinematic-launch", 18)
    time.sleep(0.7)
    start_app(wait=False)
    for frame in range(1, 6):
        shot(f"after-02-launch-frame-{frame}")
        time.sleep(0.12)
    must("Home tab")
    record_end(recording)
    shell("settings", "put", "global", "animator_duration_scale", "1")


def after_start(candidate, old):
    install = adb("install", "-r", str(candidate)).decode()
    if "Success" not in install:
        raise RuntimeError(install)
    capture_launcher()
    capture_launch()
    if old is not None:
        must("Continue watching")
        upgraded = prefs()
        for setting in ("theme", "folder"):
            if preference(old, setting) != preference(upgraded, setting):
                raise RuntimeError(f"Installed upgrade did not preserve {setting}")
        for name, position in resume_values(old).items():
            if position and resume_values(upgraded).get(name) != position:
                raise RuntimeError("Installed upgrade did not preserve resume position")
        record_result("validated", "Same-signer APK upgrade preserved SAF folder, light theme and playback history")
    else:
        must("Your library is empty", "Choose folder")
        shot("after-17-empty")
        choose_media_folder()
        record_result("not_captured", "Before and installed upgrade", "No baseline APK supplied for this run")
    click("Movies tab")
    must("Coastal Signal, Movie", "Coastal Signal", prefix=True)
    must("Popcorn QA Demo, Movie", "Popcorn QA Demo", prefix=True)
    record_result("validated", "Movie library scan and filters")


def capture_theme_and_browse():
    # A single on-device pass demonstrates representative navigation/theme/detail transitions.
    recording = record_start("cinematic-navigation", 38)
    settings_mode("Light")
    shot("after-15-settings-light")
    click("Home tab")
    must("Home tab")
    shot("after-04-home-light")
    click("Movies tab")
    must("Coastal Signal", prefix=True)
    shot("after-06-movies-light")
    click("TV Shows tab")
    must("Night Shift", prefix=True)
    shot("after-08-tv-light")
    open_series()
    shot("after-10-series-details")
    details_back()
    settings_mode("Dark")
    shot("after-14-settings-dark")
    click("Home tab")
    time.sleep(1.3)  # Let the native theme transition and local thumbnails settle.
    shot("after-03-home-dark")
    click("Movies tab")
    must("Coastal Signal", prefix=True)
    shot("after-05-movies-dark")
    click("TV Shows tab")
    must("Night Shift", prefix=True)
    shot("after-07-tv-dark")
    record_end(recording)
    record_result("validated", "Solid four-destination navigation, both themes and grouped series")


def search_pass():
    click("Movies tab")
    click("Search")
    box = must("Search your library", "Search")
    tap(box)
    shell("input", "text", "Coastal")
    must("Coastal Signal", prefix=True)
    if find(("Popcorn QA Demo, Movie", "Popcorn QA Demo"), prefix=True, seconds=3) is not None:
        raise RuntimeError("Search did not filter the second movie")
    shot("after-12-search")
    click("Clear search", "Clear")
    must("Find something to watch")
    tap(must("Search your library"))
    shell("input", "text", "Popcorn")
    must("Popcorn QA Demo", prefix=True)
    if find(("Coastal Signal",), prefix=True, seconds=3) is not None:
        raise RuntimeError("Search did not update after clearing the first query")
    click("Clear search", "Clear")
    tap(must("Search your library"))
    shell("input", "text", "zzznomatch")
    must("No matching titles")
    shot("after-search-no-matches")
    click("Clear search", "Clear")
    must("Find something to watch")
    click("Back")
    must("Movies tab")
    record_result("validated", "Search, filtering, reset to empty search, and Back")


def assert_media_file(name):
    if find((name,), seconds=3) is not None:
        return
    # The Compose detail screen keeps storage information out of the artwork
    # hierarchy by default; cinematic Views list it directly.
    info = find(("File information",), seconds=3, prefix=True)
    if info is None:
        try:
            info = scroll_find("File information", prefix=True)
        except RuntimeError:
            scroll_find(name)
            return
    # A merged Compose row may surface the text as a descendant. The tap
    # still hits the real clickable row at those bounds.
    tap(info)
    scroll_find(name)


def metadata_pass():
    # No live TMDB credentials or external network access are needed for these assertions.
    set_airplane(True)
    seed_ratings()
    click("Movies tab")
    rated = must("Coastal Signal, Movie, TMDB 8.4")
    unrated = must("Popcorn QA Demo, Movie", prefix=True)
    if "TMDB" in " ".join(labels(unrated)):
        raise RuntimeError("Unrated movie should not show a score")
    tap(rated)
    must("TMDB 8.4", contains=True)
    shot("after-09-movie-details")
    scroll_find("View on IMDb")
    shot("after-movie-imdb")
    assert_media_file("Coastal Signal.mp4")
    details_back()
    tap(open_series())
    must("TMDB 7.6", contains=True)
    shot("after-11-episode-details")
    scroll_find("View on IMDb")
    shot("after-episode-imdb")
    assert_media_file("Night Shift S01E02.mp4")
    details_back()
    details_back()
    record_result("validated", "Cached movie 8.4, episode 7.6, IMDb buttons and unrated behavior", "Fictional offline fixtures; live TMDB credentials not tested")


def elapsed_time():
    node = must(" elapsed", contains=True)
    value = next(v for v in labels(node) if v.endswith(" elapsed"))
    parts = [int(p) for p in value.removesuffix(" elapsed").split(":")]
    return sum(n * 60 ** i for i, n in enumerate(reversed(parts)))


def settle_paused():
    """Pause a real autoplay or accept a paused/ended state before the seek.

    On the previous Android 14 run, UIAutomator only got an idle hierarchy
    after the media controls had hidden themselves. Do not poll for Pause
    while the clock is emitting accessibility events.
    """
    surface = must(VIDEO_SURFACE, seconds=14)
    x1, y1, x2, y2 = bounds(surface)
    middle_x, middle_y = (x1 + x2) // 2, (y1 + y2) // 2
    gutter_x = x1 + max(2, (x2 - x1) // 8)
    for _ in range(3):
        try:
            snapshot = state()
        except (subprocess.SubprocessError, ET.ParseError):
            continue
        pause = first_match(snapshot, ("Pause",), clickable=True)
        play = first_match(snapshot, ("Play",), clickable=True)
        if play is not None:
            return play
        if pause is not None:
            tap(pause)
        else:
            # The previous dump showed the controls were hidden. Tap away
            # from their center, let the confirmed single tap reveal them,
            # and press the centered pause button before the next dump.
            shell("input", "tap", str(gutter_x), str(middle_y))
            time.sleep(0.40)
            shell("input", "tap", str(middle_x), str(middle_y))
        play = find(("Play",), seconds=3, clickable=True)
        if play is not None:
            return play
    return must("Play", clickable=True)


def verify_play_pause(advance_min=1):
    """Exercise the real player rather than accepting the presence of icons."""
    settle_paused()
    # Move away from zero or a possibly near-end saved position. Some earlier
    # captures restored the last second of a clip instead of a steady clock.
    x1, y1, x2, y2 = bounds(must("Playback progress"))
    shell("input", "tap", str(x1 + (x2 - x1) // 5), str((y1 + y2) // 2))
    seek_start = elapsed_time()
    if not 5 <= seek_start <= 25:
        raise RuntimeError(f"Playback slider did not seek to the test window: {seek_start}s")
    # Use the same real Play/Pause control's coordinates for both taps. This
    # avoids asking the UIAutomator idle detector to sample a playing clock.
    button = must("Play", clickable=True)
    tap(button)
    time.sleep(2.2)
    tap(button)
    must("Play", clickable=True)
    stopped = elapsed_time()
    time.sleep(1.1)
    settled = elapsed_time()
    if not advance_min <= stopped - seek_start <= 9 or settled != stopped:
        raise RuntimeError(
            f"Play/Pause clock did not advance then freeze: {seek_start}s -> {stopped}s -> {settled}s"
        )
    return settled


def player_pass():
    recording = record_start("cinematic-playback", 70)
    click("Movies tab")
    click("Popcorn QA Demo, Movie", "Popcorn QA Demo", prefix=True)
    click("Resume", "Play")
    verify_play_pause()
    must("Playback progress")
    play_control("Back 10 seconds")
    prior = elapsed_time()
    play_control("Forward 10 seconds")
    advanced = elapsed_time()
    if not 9 <= advanced - prior <= 11:
        raise RuntimeError(f"Paused forward seek moved {advanced - prior}s rather than 10s")
    play_control("Playback options")
    must("Audio tracks")
    must("Subtitles")
    must("Playback speed")
    shot("after-player-options")
    key(4)
    play_control("Enter fullscreen")
    # First-use immersive education is an Android system overlay, not the app.
    immersive = find(("Got it",), seconds=4)
    if immersive is not None:
        tap(immersive)
    play_control("Exit fullscreen")
    shot("after-16-player")
    key(3)
    time.sleep(0.6)
    start_app()
    if find(("Back to library",), seconds=3) is None:
        play_control("Playback options")
        key(4)
    must("Back to library", seconds=10)
    play_control("Back to library")
    # Returning from the player may restore details or the source tab.
    if find(("Home tab",), seconds=3) is None:
        details_back()
    click("Home tab")
    must("Continue watching")
    shot("after-13-continue-watching")
    if not any(resume_values(prefs()).values()):
        raise RuntimeError("No playback resume preference was saved")
    record_end(recording)
    record_result("validated", "Offline Media3 clock advance/freeze, slider + seek accuracy, audio/subtitles/speed, fullscreen, background and resume")


def switch_system_night(night):
    shell("cmd", "uimode", "night", "yes" if night else "no")
    # Return to a predictable destination after Android recreates the activity.
    click("Home tab")
    must("Home tab")


def backdrop_luma():
    """Sample the side useable gutter without dependencies on screenshot OCR."""
    raw = adb("exec-out", "screencap")
    w, h, fmt = struct.unpack("<III", raw[:12])
    if not (0 < w < 10000 and 0 < h < 10000 and fmt in (1, 2)):
        return None
    header = len(raw) - w * h * 4
    if header not in (12, 16):
        return None
    samples = []
    for row in range(h // 10, h * 8 // 10, max(1, h // 50)):
        i = header + (row * w + max(2, w // 80)) * 4
        samples.append(sum(raw[i:i + 3]) / 3)
    return sorted(samples)[len(samples) // 2] if samples else None


def follow_system_pass():
    settings_mode("Follow system")
    switch_system_night(True)
    dark = backdrop_luma()
    shot("after-system-dark")
    switch_system_night(False)
    light = backdrop_luma()
    shot("after-system-light")
    if dark is None or light is None:
        record_result("not_captured", "Theme pixel comparison", "Screen capture format not recognized; inspect system screenshots")
    elif light - dark < 100:
        raise RuntimeError(f"Follow-system did not swap light/dark background (dark={dark:.0f}, light={light:.0f})")
    else:
        record_result("validated", "Follow-system swapped the actual light and dark rendered background")
    # A fresh no-motion start must show the actual library, not a frozen splash.
    shell("settings", "put", "global", "animator_duration_scale", "0")
    force_stop()
    start_app()
    must("Home tab")
    must("Continue watching")
    shot("after-relaunch-reduced-motion")
    click("Movies tab")
    must("Coastal Signal", prefix=True)
    shell("settings", "put", "global", "animator_duration_scale", "1")
    record_result("validated", "Reduced motion cold launch and usable tabs")


def assert_navigation_bounds(density):
    actual_w, actual_h = dimensions()
    for tab in ("Home tab", "Movies tab", "TV Shows tab", "Settings tab"):
        x1, y1, x2, y2 = bounds(must(tab))
        if not (0 <= x1 < x2 <= actual_w and 0 <= y1 < y2 <= actual_h):
            raise RuntimeError(f"{tab} outside display: {(x1, y1, x2, y2)} vs {(actual_w, actual_h)}")
        # Permit one or two pixels of rounding when density is fractional.
        if min(x2 - x1, y2 - y1) + 2 < 48 * density / 160:
            raise RuntimeError(f"{tab} is smaller than the 48dp click target")


def display_pass():
    profiles = [
        ("narrow-phone-font200", "640x1280", 320, 0, "2.00"),
        ("compact-phone", "720x1280", 320, 0, "1.00"),
        ("phone-font150", "786x1700", 320, 0, "1.50"),
        ("compact-tablet", "900x1350", 240, 0, "1.00"),
        ("large-phone-font135", "1080x2400", 360, 0, "1.35"),
        ("tablet-portrait", "1280x1600", 240, 0, "1.00"),
        ("phone-landscape", "1080x2400", 440, 1, "1.00"),
    ]
    shell("settings", "put", "system", "accelerometer_rotation", "0")
    for label, size, density, rotation, font in profiles:
        shell("wm", "size", size)
        shell("wm", "density", str(density))
        shell("settings", "put", "system", "font_scale", font)
        shell("settings", "put", "system", "user_rotation", str(rotation))
        shell("wm", "user-rotation", "lock", str(rotation))
        # Rotation can lag behind the size/density/font transaction on loaded runners.
        deadline = time.monotonic() + 14
        while time.monotonic() < deadline:
            width, height = dimensions()
            if (width > height) == (rotation == 1):
                break
            time.sleep(.6)
        # Do not clear state: this is a real configuration change on the same app instance.
        time.sleep(0.8)
        must("Movies tab")
        click("Movies tab")
        must("Coastal Signal", prefix=True)
        w, h = dimensions()
        if (w > h) != (rotation == 1):
            raise RuntimeError(f"{label} did not rotate: {w}x{h}")
        assert_navigation_bounds(density)
        shot(f"after-layout-{label}")
        record_result("validated", "Layout " + label,
                      f"Actual emulator screenshot {w}x{h}px, density override {density}, font_scale {font}")
    shell("wm", "user-rotation", "lock", "0")
    shell("settings", "put", "system", "user_rotation", "0")
    shell("settings", "put", "system", "font_scale", "1.0")
    shell("wm", "size", "reset")
    shell("wm", "density", "reset")


def recovery_pass():
    # Deliberately malformed local video, confined to this emulator's disposable QA directory.
    push_media({"Broken Format.mp4": b"Not a video. Android QA fixture.\n"})
    # Wait for an unambiguous Settings destination before tapping its refresh
    # button; the outgoing page also has a control named Refresh library.
    click("Settings tab")
    must("Appearance")
    must("2 movies · 1 episodes")
    tap(scroll_find("Refresh library"))
    # Keep this frame as a candidate, not proof of an in-flight scan.
    shot("after-18-refresh-capture-candidate")
    must("3 movies · 1 episodes", seconds=22)
    click("Movies tab")
    click("Broken Format, Movie", "Broken Format", prefix=True)
    click("Play")
    must("This video could not be played.", prefix=True)
    must("Retry playback")
    shot("after-19-playback-error")
    play_control("Back to library")
    record_result("validated", "Unsupported local video surfaced a recoverable playback error")
    record_result("not_captured", "Loading-state visual proof", "Refresh candidate captured, but transient scanning may have already completed; inspect image")


def clean_install_empty():
    # This suite runs exclusively on a disposable CI emulator.
    shell("pm", "clear", PACKAGE)
    start_app()
    must("Your library is empty", "Choose folder")
    shot("after-17-empty")
    record_result("validated", "Fresh install empty library and recovery action")


def best_effort_reset():
    commands = [
        ("wm", "size", "reset"), ("wm", "density", "reset"), ("wm", "user-rotation", "free"),
        ("settings", "put", "system", "user_rotation", "0"),
        ("settings", "put", "system", "accelerometer_rotation", "0"),
        ("settings", "put", "system", "font_scale", "1.0"),
        ("settings", "put", "global", "animator_duration_scale", "1"),
        ("cmd", "uimode", "night", "no"),
        ("cmd", "connectivity", "airplane-mode", "disable"),
    ]
    for command in commands:
        try:
            shell(*command)
        except subprocess.SubprocessError:
            pass


def motion_clip(name, seconds, block):
    """Save on-device frames; a file alone does not prove which effects are visible."""
    recording = record_start(name, seconds)
    try:
        time.sleep(0.55)  # Give the emulator recorder time to attach.
        block()
    finally:
        record_end(recording)


def cold_motion_pass(theme):
    settings_mode(theme)
    if preference(prefs(), "theme") != theme.lower():
        raise RuntimeError(f"Cold launch did not start from saved {theme} appearance")
    force_stop()
    key(3)
    shell("settings", "put", "global", "animator_duration_scale", "3")
    try:
        def launch():
            start_app(wait=False)
            for i in range(1, 7):
                shot(f"signature-launch-{theme.lower()}-frame-{i}")
                time.sleep(0.13)
            must("Home tab")
            must("Continue watching")
            shot(f"signature-launch-{theme.lower()}-settled")
        motion_clip(f"signature-launch-{theme.lower()}", 19, launch)
    finally:
        shell("settings", "put", "global", "animator_duration_scale", "1")
    record_result("validated", f"{theme} cold launch reached the actual library",
                  "Launch recording is slowed only for inspection; visual motion requires review")


def tab_center(name):
    a, b, c, d = bounds(must(name))
    return (a + c) // 2, (b + d) // 2


def signature_dock_pass():
    click("Home tab")
    names = ("Movies tab", "TV Shows tab", "Home tab")
    movies, shows, home = [tab_center(name) for name in names]

    def switch():
        # One ADB command sends an actual tap burst quickly enough to interrupt
        # the in-progress direction animation. No delays are added to the app.
        burst = [movies, home, movies, shows]
        taps = "; sleep 0.06; ".join(f"input tap {x} {y}" for x, y in burst)
        shell(taps)
        must("Night Shift, TV series", prefix=True)
        shot("signature-dock-rapid-last-tv")
        # The selected destination expanded; the old Movies coordinate is now
        # inside TV Shows. Resolve fresh tappable bounds for each settled tab.
        click("Movies tab")
        must("Coastal Signal, Movie", prefix=True)
        shot("signature-dock-reverse-movies")
        click("Home tab")
        must("Continue watching")
        shot("signature-dock-home")
        click("Settings tab")
        must("Appearance")
        click("Home tab")
        must("Continue watching")
    motion_clip("signature-dock-direction-and-rapid", 42, switch)
    record_result("validated", "Rapid tab taps settle on TV; reverse selection reaches Movies and Home")


def signature_theme_pass():
    settings_mode("Dark")

    def switch():
        # Start with both target buttons already in the viewport. Recording
        # shows actual compositing; stored theme and sampled pixels prove ends.
        samples = {}
        for label, key_name in (("Light", "light"), ("Dark", "dark")):
            tap(scroll_find(label))
            must("Appearance")
            if preference(prefs(), "theme") != key_name:
                raise RuntimeError(f"Appearance failed to persist {label}")
            shot(f"signature-theme-to-{key_name}-settled")
            samples[key_name] = backdrop_luma()
        if None in samples.values():
            record_result("not_captured", "Signature theme pixel comparison", "Unsupported screenshot pixel format")
        elif samples["light"] - samples["dark"] < 100:
            raise RuntimeError("Signature theme choices did not produce distinct light/dark backgrounds")
    motion_clip("signature-theme-circular-both-directions", 26, switch)
    record_result("validated", "Dark → Light → Dark appearance changes persisted and remained navigable",
                  "Circle origin, clipping and temporal curve require visual review of the recording")


def short_reversed_pull(x, y, gap):
    # Android 14 input supports individual touchscreen motion events. Crossing
    # touch slop, then backing up before UP, exercises the cancellation path.
    return shell(
        f"input touchscreen motionevent DOWN {x} {y} && "
        f"input touchscreen motionevent MOVE {x} {y + gap // 2} && sleep 0.12 && "
        f"input touchscreen motionevent MOVE {x} {y + gap} && sleep 0.20 && "
        f"input touchscreen motionevent MOVE {x} {y + gap // 3} && "
        f"input touchscreen motionevent UP {x} {y + gap // 4}"
    )


def signature_refresh_pass():
    click("Home tab")
    must("Continue watching")
    probe = "Motion Refresh Probe.mp4"
    label = "Motion Refresh Probe, Movie"
    push_media({probe: fixture_files()["Coastal Signal.mp4"]})
    width, height = dimensions()
    x, y = width // 2, int(height * .22)
    gap = max(32, min(65, int(height * .027)))

    def gestures():
        accepted = True
        try:
            result = short_reversed_pull(x, y, gap).decode(errors="replace")
            if any(word in result.lower() for word in ("error:", "usage:", "unknown")):
                accepted = False
        except subprocess.SubprocessError:
            accepted = False
        if not accepted:
            record_result("not_captured", "Reversed pointer trajectory",
                          "The emulator input command rejected individual events; used a short real pull instead")
            shell("input", "swipe", str(x), str(y), str(x), str(y + gap), "500")
        shot("signature-refresh-cancelled-settled")
        click("Movies tab")
        if find((label,), seconds=4, prefix=True) is not None:
            raise RuntimeError("A below-threshold cancelled pull refreshed the library")
        click("Home tab")
        shell("input", "swipe", str(x), str(y), str(x), str(int(height * .66)), "620")
        # Scanning is usually faster than a single ADB frame on this fixture.
        # This screenshot is a candidate, never proof of an in-flight scan.
        shot("signature-refresh-commit-frame-candidate")
        click("Movies tab")
        must(label, prefix=True)
        shot("signature-refresh-imported-probe")

    motion_clip("signature-refresh-partial-reverse-and-commit", 34, gestures)
    record_result("validated", "Below-threshold pull left library unchanged; long pull imported the new local video")
    record_result("not_captured", "In-flight scan proof", "Inspect the candidate frame or recording; file import alone does not prove indicator visibility")
    for folder in ("/sdcard/Download/PopcornQA", "/data/media/0/Download/PopcornQA"):
        try:
            shell("rm", "-f", shlex.quote(f"{folder}/{probe}"))
        except subprocess.SubprocessError:
            continue
    click("Refresh library")
    deadline = time.monotonic() + 18
    while time.monotonic() < deadline:
        try:
            tree = state()
        except (subprocess.SubprocessError, ET.ParseError):
            continue
        # Wait for the real scan result, not a transient skeleton or an old
        # accessible card still visible in the refresh button's first frame.
        if (first_match(tree, ("Coastal Signal, Movie",), prefix=True) is not None
                and first_match(tree, (label,), prefix=True) is None):
            break
    else:
        raise RuntimeError("Accessible Refresh library did not remove the deleted probe")
    shot("signature-refresh-accessible-action")
    record_result("validated", "Accessible Refresh library action removed the deleted local probe")


def signature_reduced_motion_pass():
    shell("settings", "put", "global", "animator_duration_scale", "0")
    try:
        def explore():
            force_stop()
            start_app()
            must("Home tab")
            must("Continue watching")
            click("Movies tab")
            must("Coastal Signal, Movie", prefix=True)
            shot("signature-reduced-motion-browse")
            settings_mode("Light")
            if preference(prefs(), "theme") != "light":
                raise RuntimeError("Reduced-motion appearance change was not applied")
            shot("signature-reduced-motion-theme")
            click("Home tab")
            click("Refresh library")
            must("Continue watching")
            shot("signature-reduced-motion-refresh")
        motion_clip("signature-reduced-motion", 32, explore)
    finally:
        shell("settings", "put", "global", "animator_duration_scale", "1")
    record_result("validated", "At animator scale zero, startup, dock, theme, and accessible refresh work",
                  "No timing or frame-rate inference from the functional assertion alone")


def signature_motion_pass():
    # The earlier error test may have left a details screen on the stack.
    force_stop()
    start_app()
    must("Home tab")
    cold_motion_pass("Dark")
    cold_motion_pass("Light")
    signature_dock_pass()
    signature_theme_pass()
    signature_refresh_pass()
    signature_reduced_motion_pass()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, default=Path("app/build/outputs/apk/debug/app-debug.apk"))
    parser.add_argument("--baseline-apk", type=Path)
    parser.add_argument("--signature-motion", action="store_true")
    args = parser.parse_args()
    if not args.apk.is_file() or (args.baseline_apk and not args.baseline_apk.is_file()):
        parser.error("Requested APK is missing")
    if all(shell("getprop", key).strip() != b"1" for key in ("ro.kernel.qemu", "ro.boot.qemu")):
        parser.error("This QA suite changes settings and clears data; use a disposable emulator, not a physical device")
    REPORT["api_level"] = shell("getprop", "ro.build.version.sdk").decode().strip()
    REPORT["device"] = shell("getprop", "ro.product.model").decode().strip()
    try:
        for name in ("animator_duration_scale", "window_animation_scale", "transition_animation_scale"):
            shell("settings", "put", "global", name, "1")
        shell("cmd", "uimode", "night", "no")
        push_media(fixture_files())
        old = baseline_pass(args.baseline_apk) if args.baseline_apk else None
        after_start(args.apk, old)
        capture_theme_and_browse()
        search_pass()
        metadata_pass()
        player_pass()
        follow_system_pass()
        if args.signature_motion:
            signature_motion_pass()
        recovery_pass()
        display_pass()
        clean_install_empty()
    except Exception as error:
        record_result("not_captured", "Suite interrupted", str(error))
        try:
            shot("failure")
            (OUT / "logcat.txt").write_bytes(adb("logcat", "-d", "-t", "400"))
        except (RuntimeError, subprocess.SubprocessError):
            pass
        raise
    finally:
        best_effort_reset()


if __name__ == "__main__":
    main()
