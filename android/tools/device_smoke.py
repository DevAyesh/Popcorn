"""Functional and visual QA on a disposable Android emulator.

Run from android/: python3 tools/device_smoke.py [--baseline-apk path] [--signature-motion] [--android-refinement]
The baseline APK is optional locally; CI uses a pinned, same-signature build.
All movies, metadata and playback preferences in this script are test fixtures.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import shutil
import struct
import subprocess
import sys
import time
from tempfile import TemporaryDirectory
from urllib.parse import quote, unquote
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


def push_media(files, directory="PopcornQA"):
    folder = f"/sdcard/Download/{directory}"
    shell("mkdir", "-p", folder)
    for name, payload in files.items():
        path = Path(name)
        if path.is_absolute() or ".." in path.parts:
            raise ValueError(f"Unsafe fixture path {name}")
        target = f"{folder}/{path.as_posix()}"
        try:
            shell("mkdir", "-p", shlex.quote(str(Path(target).parent)))
            subprocess.run(["adb", "shell", f"cat > {shlex.quote(target)}"],
                           input=payload, check=True, timeout=25)
        except subprocess.CalledProcessError:
            # Google APIs test image supports root; scoped storage can deny the sync UID.
            adb("root")
            adb("wait-for-device")
            physical = f"/data/media/0/Download/{directory}"
            shell("mkdir", "-p", shlex.quote(str(Path(physical, path.parent))))
            subprocess.run(["adb", "shell", f"cat > {shlex.quote(f'{physical}/{name}')}"],
                           input=payload, check=True, timeout=25)
            shell("chown", "-R", "1023:1023", physical)
            shell("restorecon", "-R", physical)


def document_grid_folder(tree, expected):
    """Find a real navigable item, not a heading or a disabled tree grant."""
    expected = {name.casefold() for name in expected}
    for row in tree.iter("node"):
        if not row.get("package", "").endswith(".documentsui"):
            continue
        if not row.get("resource-id", "").endswith(":id/item_root"):
            continue
        if row.get("clickable") != "true" or row.get("enabled") != "true":
            continue
        if any(n.get("text", "").casefold() in expected for n in row.iter("node")):
            return row
    return None


def choose_media_folder(directory="PopcornQA", parent=None):
    n = scroll_find("Choose folder", "Change folder")
    tap(n)
    folder = find((directory,), seconds=5)
    if folder is None:
        # DocumentsUI can start on internal storage with Download as a folder
        # card, rather than in the navigation drawer's Downloads root.
        try:
            download = document_grid_folder(state(), ("Download", "Downloads"))
        except (ET.ParseError, subprocess.SubprocessError):
            download = None
        if download is not None:
            tap(download)
        else:
            roots = find(("Show roots", "Open navigation drawer"), seconds=5)
            if roots is not None:
                tap(roots)
            click("Downloads", "Download")
        if parent is not None:
            click(parent)
        folder = must(directory)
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


def utf16_len(value):
    return len(value.encode("utf-16-le")) // 2


def scoped_identity(kind, *parts):
    return f"{kind}:" + "".join(f"{utf16_len(value)}:{value}" for value in parts)


def sha256(value):
    return hashlib.sha256(value.encode()).hexdigest()


def seed_ratings(nested=False):
    """Seed canonical metadata for the fixture's real SAF grant, never production data."""
    force_stop()
    shared = prefs()
    root_uri = preference(shared, "folder")
    if not root_uri or "/tree/" not in root_uri:
        raise RuntimeError("Metadata fixture requires an actual SAF tree grant")
    root_doc = unquote(root_uri.split("/tree/", 1)[1])
    now = int(time.time() * 1000)

    def write_cache(prefix, identity, payload):
        payload.update(id=identity, at=now)
        path = f"cache/tmdb-catalog/{prefix}-{sha256(identity)}.json"
        write_private_file(path, json.dumps(payload).encode())

    def alias(kind, scope, number):
        write_cache("a", f"v3:alias:en-US:{kind}:{sha256(scope)}", dict(tmdbId=number))

    def metadata(identity, title, rating=None, imdb=None, runtime=None, air_date=None):
        data = dict(title=title, year="2026" if rating else "", rating=rating,
                    hasPoster=False, hasBackdrop=False, imdbId=imdb, runtimeMinutes=runtime,
                    genres=["Drama"] if rating else [],
                    cast=[{"name": "Test Performer", "character": "Test Character"}] if rating else [],
                    description="Fictional metadata for Android QA only.")
        if air_date:
            data["airDate"] = air_date
        write_cache("m", "v3:en-US:" + identity, data)

    def movie(name, number, title, **fields):
        uri = f"{root_uri}/document/{quote(root_doc + '/' + name, safe='')}"
        alias("movie", scoped_identity("movie", uri), number)
        metadata(f"movie:{number}", title, **fields)

    shell("run-as", PACKAGE, "mkdir", "-p", "cache/tmdb-catalog")
    if nested:
        alias("tv", scoped_identity("tv-dir", root_uri, root_doc + "/Arcane"), 9300)
        metadata("tv:9300", "Arcane", rating=9.1, imdb="tt98765001")
        metadata("tv:9300:season:1", "QA Season One", air_date="2026-01-02")
        metadata("tv:9300:season:1:episode:1", "The First Fixture", rating=7.4,
                 imdb="tt98765002", runtime=40)
        metadata("tv:9300:season:2", "QA Season Two", air_date="2026-02-03")
        metadata("tv:9300:season:2:episode:1", "The Second Fixture", rating=8.6, runtime=43)
    else:
        movie("Coastal Signal.mp4", 9201, "Coastal Signal", rating=8.4, imdb="tt98765431", runtime=102)
        movie("Popcorn QA Demo.mp4", 9202, "Popcorn QA Demo")
        movie("Broken Format.mp4", 9203, "Broken Format")
        alias("tv", scoped_identity("tv-title", root_uri, root_doc, "night shift", ""), 9204)
        metadata("tv:9204", "Night Shift", rating=9.1, imdb="tt98765433")
        metadata("tv:9204:season:1", "Night Shift: First Season", air_date="2026-03-04")
        metadata("tv:9204:season:1:episode:2", "The Night Watch", rating=7.6,
                 imdb="tt98765432", runtime=43)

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
    return scroll_find("Night Shift S01E02", "S01E02", "Episode 2", "The Night Watch", prefix=True)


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
    must("Home tab", "Explore first")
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
        if find(("Explore first",), seconds=8) is not None:
            click("Explore first")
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


def search_pass(refinement=False):
    click("Movies tab")
    click("Search")
    box = must("Search your library", "Search")
    tap(box)
    shell("input", "text", "Coastal")
    must("Coastal Signal", prefix=True)
    if find(("Popcorn QA Demo, Movie", "Popcorn QA Demo"), prefix=True, seconds=3) is not None:
        raise RuntimeError("Search did not filter the second movie")
    shot("after-12-search")
    if refinement:
        click("Coastal Signal", prefix=True)
        must("Details")
        details_back()
        # The actual result opening recorded the query. Leave and reopen
        # search at an empty query to verify the history is local and clearable.
        click("Back")
        must("Movies tab")
        click("Search")
        must("Recent searches")
        must("Coastal")
        click("Clear search history")
        must("Find something to watch")
        if find(("Recent searches",), seconds=3):
            raise RuntimeError("Clear search history left the recent search visible")
        tap(must("Search your library"))
        shell("input", "text", "Coastal")
        must("Coastal Signal", prefix=True)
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
    if refinement:
        record_result("validated", "Opening a real local search result adds a recent query; clearing hides it; Back returns to the previous tab")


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


def fullscreen_education_action(tree):
    system = [n for n in tree.iter("node") if n.get("package") == "android" and n.get("enabled") == "true"]
    if not any("Viewing full screen" in labels(n) for n in system):
        return None
    return next((n for n in system if "Got it" in labels(n) and n.get("clickable") == "true"), None)


def dismiss_fullscreen_education():
    # The fresh emulator may show Android's first-use immersive tutorial.
    # Accept only that exact system UI; app errors and ANRs remain failures.
    end = time.monotonic() + 6
    while time.monotonic() < end:
        try:
            tree = state()
        except (ET.ParseError, subprocess.SubprocessError):
            continue
        action = fullscreen_education_action(tree)
        if action is not None:
            tap(action)
            return
        if first_match(tree, (VIDEO_SURFACE,)) is not None:
            return


def assert_fullscreen_video_bounds():
    dismiss_fullscreen_education()
    width, height = dimensions()
    actual = bounds(must(VIDEO_SURFACE))
    left, top, right, bottom = actual
    if left > 2 or top > 2 or right < width - 2 or bottom < height - 2:
        raise RuntimeError(f"Fullscreen video viewport still has window padding: {actual}, display={width}x{height}")
    return width, height


def capture_player_hold(name, start, end, milliseconds=850, delay=.38):
    proc = subprocess.Popen(["adb", "shell", "input", "swipe",
                             *(str(value) for value in (*start, *end, milliseconds))])
    try:
        time.sleep(delay)
        shot(name)
    finally:
        if proc.wait(timeout=8) != 0:
            raise RuntimeError(f"Android input failed while capturing {name}")


def player_double_tap(x, y):
    # The standalone input command starts a Java process per tap, which let
    # the first single-tap callback hide the controls on loaded CI emulators.
    # Use the running input service and an explicit in-window tap interval.
    shell(f"cmd input touchscreen tap {x} {y} && sleep 0.085 && cmd input touchscreen tap {x} {y}")


def player_refinement_pass():
    width, height = assert_fullscreen_video_bounds()
    shot("player-immersive-full-bleed")
    settle_paused()
    seek_fraction(.20)
    x, y = int(width * .80), int(height * .36)
    before = elapsed_time()
    player_double_tap(x, y)
    advanced = elapsed_time()
    if not 9 <= advanced - before <= 11:
        raise RuntimeError(f"Right double tap did not seek ten seconds: {before}s → {advanced}s")
    x = int(width * .20)
    player_double_tap(x, y)
    rewound = elapsed_time()
    if not 9 <= advanced - rewound <= 11:
        raise RuntimeError(f"Left double tap did not rewind ten seconds: {advanced}s → {rewound}s")

    a, b = (int(width * .25), y), (int(width * .53), y)
    capture_player_hold("player-horizontal-seek", a, b)
    dragged = elapsed_time()
    if not 8 <= dragged - rewound <= 33:
        raise RuntimeError(f"Horizontal gesture seek did not commit on release: {rewound}s → {dragged}s")
    for name, fraction in (("brightness", .22), ("volume", .78)):
        start = (int(width * fraction), int(height * .42))
        end = (start[0], int(height * .26))
        capture_player_hold(f"player-{name}-gesture", start, end)
        if abs(elapsed_time() - dragged) > 1:
            raise RuntimeError(f"Vertical {name} gesture incorrectly sought the video")

    play = must("Play", clickable=True)
    tap(play)
    # The fast gesture applies only while playing; capture the real feedback
    # before UP, then use the same center control to pause again.
    capture_player_hold("player-2x-while-held", (int(width * .75), y),
                        (int(width * .75), y), milliseconds=1250, delay=.9)
    tap(play)
    must("Play", clickable=True)
    play_control("Playback options")
    tap(scroll_find("Lock controls", "Lock screen"))
    must("Unlock controls")
    if find(("Playback progress",), seconds=3) is not None:
        raise RuntimeError("Locked player still exposed playback controls")
    shot("player-lock")
    click("Unlock controls")
    must("Playback progress")
    record_result("validated", "Fullscreen viewport fills the display; left/right double taps and horizontal swipe modify the real clock, vertical gestures do not seek, lock/unlock hides/restores accessible controls")


def player_pass(refinement=False):
    recording = record_start("cinematic-playback", 128 if refinement else 70)
    try:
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
        dismiss_fullscreen_education()
        if refinement:
            player_refinement_pass()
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
    finally:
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


def wait_for_rotation(rotation, label, seconds=20):
    """Require consecutive real frames in the requested orientation.

    WM can briefly report a settled size before the app and emulator finish
    applying the resize/density/orientation transaction. A second identical
    frame eliminates that false ready signal; the app is not restarted.
    """
    deadline = time.monotonic() + seconds
    previous = None
    while time.monotonic() < deadline:
        current = dimensions()
        if (current[0] > current[1]) == (rotation == 1) and current == previous:
            return current
        previous = current
        time.sleep(.6)
    wm_lock = shell("wm", "user-rotation").decode(errors="replace").strip()
    raise RuntimeError(f"{label} did not reach rotation {rotation}; frame={previous}, wm={wm_lock}")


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
        # Do not clear state; this is a real configuration change on the same app instance.
        try:
            wait_for_rotation(rotation, label)
        except RuntimeError:
            # A loaded emulator can lose the first WM request while applying
            # density and size. Reissue it once rather than dropping coverage.
            shell("wm", "user-rotation", "lock", str(rotation))
            wait_for_rotation(rotation, label)
        must("Movies tab")
        click("Movies tab")
        must("Coastal Signal", prefix=True)
        w, h = wait_for_rotation(rotation, label, seconds=8)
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


def cancel_onboarding_folder_picker():
    title = "Bring your library to life."
    deadline = time.monotonic() + 50
    tree = None
    presses = 0
    while time.monotonic() < deadline:
        try:
            tree = state()
        except (subprocess.SubprocessError, ET.ParseError):
            continue
        if first_match(tree, (title,)) is not None:
            return
        # Android DocumentsUI may restore a breadcrumb stack. Back first
        # unwinds directories; only a Back from the root cancels the picker.
        if any(node.get("package", "").endswith(".documentsui") for node in tree.iter("node")):
            if presses == 8:
                break
            key(4)
            presses += 1
            time.sleep(0.45)
    if tree is not None:
        (OUT / "last-view.xml").write_bytes(ET.tostring(tree, encoding="utf-8"))
    raise RuntimeError(f"Cancel folder picker did not restore onboarding after {presses} Back presses")


def clean_install_onboarding(candidate):
    # Use a genuine new package install; pm clear retains Android's upgrade timestamps.
    set_airplane(True)
    for theme, night_mode in (("light", "no"), ("dark", "yes")):
        adb("uninstall", PACKAGE)
        adb("install", str(candidate))
        shell("cmd", "uimode", "night", night_mode)

        def first_launch():
            start_app(wait=False)
            must("Your library, ready to play.", seconds=22)
            must("Get started")
            shot(f"onboarding-{theme}-welcome")

        motion_clip(f"onboarding-{theme}-first-launch", 14, first_launch)
        if theme == "light":
            click("Explore first")
            must("Your library is empty", "Choose folder")
            if preference(prefs(), "onboarding_step_v1") != "done":
                raise RuntimeError("Explore first did not persist onboarding completion")
            key(3)
            start_app()
            must("Home tab")
            if find(("Explore first",), seconds=3) is not None:
                raise RuntimeError("Welcome replayed during warm resume")
            force_stop()

            def cold_return():
                start_app(wait=False)
                must("Home tab", seconds=20)
                shot("onboarding-return-home")

            motion_clip("onboarding-return-launch", 12, cold_return)
            if find(("Explore first",), seconds=4) is not None:
                raise RuntimeError("Completed install replayed onboarding")
        else:
            click("Get started")
            must("Bring your library to life.")
            shot("onboarding-dark-folder")
            click("Choose folder")
            must("Use this folder", "New folder", "Sort by...", seconds=14)
            cancel_onboarding_folder_picker()
            if preference(prefs(), "folder") is not None:
                raise RuntimeError("Cancelled picker changed the media grant")
            force_stop()
            start_app()
            must("Bring your library to life.")
            click("Skip for now")
            # The optional step must provide a direct way to finish offline.
            click("Skip for now", "Go to Home", "Continue to Home", "Not now")
            must("Your library is empty", "Choose folder")
    shot("after-17-empty")
    record_result("validated", "Fresh offline onboarding in light and dark; Explore first, warm/cold return, picker cancellation and restored optional setup")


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
        # Dock selection changes immediately, but the previous page still owns
        # touch during fade-out. Start the pull only on the mounted Home list.
        must("Continue watching")
        shell("input", "swipe", str(x), str(y), str(x), str(int(height * .66)), "620")
        # Scanning is usually faster than a single ADB frame on this fixture.
        # This screenshot is a candidate, never proof of an in-flight scan.
        shot("signature-refresh-commit-frame-candidate")
        click("Movies tab")
        must(label, prefix=True)
        shot("signature-refresh-imported-probe")

    motion_clip("signature-refresh-partial-reverse-and-commit", 45, gestures)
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


def nested_fixture(start, end):
    # The same original fixture is copied with numeric names. Independent
    # seasons must resolve identically even though the underlying bytes match.
    video = fixture_files()["Popcorn QA Demo.mp4"]
    return {
        f"Arcane/Season {season}/{episode:02d}.mp4": video
        for season in (1, 2)
        for episode in range(start, end + 1)
    }


def open_arcane(expected_count):
    click("TV Shows tab")
    card = must("Arcane, TV series", prefix=True, seconds=22)
    facts = " ".join(labels(card))
    if f"2 seasons · {expected_count} episodes" not in facts:
        raise RuntimeError(f"Wrong series/season grouping for {expected_count} local episodes: {facts}")
    tap(card)
    must("Series")


def select_arcane_season(season):
    tap(scroll_find("Select season", attempts=8))
    click(f"Season {season}")
    must("Select season")


def seek_fraction(fraction):
    x1, y1, x2, y2 = bounds(must("Playback progress"))
    shell("input", "tap", str(x1 + round((x2 - x1) * fraction)), str((y1 + y2) // 2))
    progress = elapsed_time()
    if not 5 <= progress <= 65:
        raise RuntimeError(f"Nested episode seek did not take effect: {progress}s")
    return progress


def nested_playback_pass():
    # On season 1's final local episode, Next must cross to Season 2 Episode
    # 1. Both clips can play offline and must save their own URI progress.
    tap(scroll_find("Play Episode 3"))
    settle_paused()
    first = seek_fraction(.20)
    play_control("Next episode")
    # The new item autoplays and the controls auto-hide before UIAutomator
    # reaches an idle hierarchy. Pause the actual player before matching the
    # new byline, which the recording shows is correct while controls are shown.
    settle_paused()
    must("S02E01", "Season 2, Episode 1", "Season 2 · Episode 1", contains=True)
    second = seek_fraction(.44)
    if second - first < 8:
        raise RuntimeError("Episode seek fixtures did not use distinguishable positions")
    shot("nested-player-season-two")
    play_control("Back to library")
    must("Arcane", prefix=True)
    entries = {unquote(name): value for name, value in resume_values(prefs()).items()}
    for suffix, expected in (("/Arcane/Season 1/03.mp4", first), ("/Arcane/Season 2/01.mp4", second)):
        matches = [value for name, value in entries.items() if name.endswith(suffix)]
        if len(matches) != 1 or not expected * 1000 - 1500 <= matches[0] <= expected * 1000 + 2000:
            raise RuntimeError(f"Incorrect independent URI resume history for {suffix}")
    record_result("validated", "Offline player crossed from Season 1 Episode 3 to Season 2 Episode 1, with separate URI resume positions")


def nested_library_pass():
    directory = "PopcornNestedQA"
    # DocumentsUI reopens inside the last granted PopcornQA tree. On API 34
    # the Download parent is disabled for tree selection, so keep the second
    # independent fixture tree discoverable inside that remembered location.
    fixture_path = f"PopcornQA/{directory}"
    push_media(nested_fixture(1, 3), fixture_path)
    set_airplane(True)
    click("Settings tab")
    choose_media_folder(directory, parent="PopcornQA")
    open_arcane(6)
    for season in (1, 2):
        select_arcane_season(season)
        for episode in (1, 2, 3):
            scroll_find(f"Play Episode {episode}")
        shot(f"nested-six-season-{season}")
        if season == 1:
            details_back()
            open_arcane(6)
    # Reopen to reset transient scroll position, keeping the same document grant.
    details_back()
    open_arcane(6)
    select_arcane_season(1)
    motion_clip("nested-episode-continuity", 54, nested_playback_pass)
    details_back()

    # Search through the actual UI with the local season/episode token;
    # filenames are numeric only and therefore cannot satisfy this query.
    click("Search")
    tap(must("Search your library"))
    shell("input", "text", "S02E02")
    must("Episode 2", contains=True)
    shot("nested-season-token-search")
    click("Back")
    must("TV Shows tab")

    push_media(nested_fixture(4, 9), fixture_path)
    click("Settings tab")
    must("Appearance")
    tap(scroll_find("Refresh library"))
    must("0 movies · 18 episodes", seconds=25)
    open_arcane(18)
    for season in (1, 2):
        # Scroll near the season buttons again instead of assuming their
        # screen coordinates remain fixed after viewing the later episodes.
        select_arcane_season(season)
        scroll_find("Play Episode 9", attempts=5)
        shot(f"nested-eighteen-season-{season}")
        if season == 1:
            details_back()
            open_arcane(18)
    details_back()
    open_arcane(18)
    select_arcane_season(1)
    tap(scroll_find("Play Episode 9"))
    settle_paused()
    play_control("Next episode")
    settle_paused()
    must("S02E01", contains=True)
    shot("nested-eighteen-next-season")
    play_control("Back to library")
    must("Series")
    details_back()
    record_result("validated", "Real SAF picker: one nested show with two seasons, six local episodes, then eighteen after refresh; local season/episode search and Next crossed S01E09 to S02E01")


def grouped_home_pass():
    click("Home tab")
    heading = scroll_find("Recently modified")
    label = "Arcane, TV series, 18 local episodes"
    card = must(label, prefix=True)
    tree = state()
    matches = [
        node for node in tree.iter("node") if node.get("enabled") == "true"
        and any(value.casefold().startswith("arcane, tv series") for value in labels(node))
    ]
    if len(matches) != 1 or not bounds(heading)[1] < bounds(card)[1]:
        raise RuntimeError(f"Expected one Arcane series card under Recently modified, found {len(matches)}")
    shot("nested-recently-modified-one-series")
    tap(card)
    must("18 local episodes")
    select_arcane_season(2)
    scroll_find("Play Episode 9")
    details_back()
    record_result("validated", "Recently modified showed one Arcane series card opening 18 local episodes across two seasons")


def nested_metadata_pass():
    # Same folder/filename in adjacent seasons, distinct canonical scores.
    # No active network is needed; all assertions go through real Compose UI.
    seed_ratings(nested=True)
    for season, score, name, season_name in (
        (1, "7.4", "The First Fixture", "QA Season One"),
        (2, "8.6", "The Second Fixture", "QA Season Two"),
    ):
        open_arcane(18)
        must("TMDB 9.1", contains=True)
        select_arcane_season(season)
        scroll_find(season_name)
        scroll_find(f"TMDB {score}", contains=True)
        shot(f"nested-metadata-season-{season}-episode-row")
        tap(scroll_find(name))
        must(f"TMDB {score}", contains=True)
        shot(f"nested-metadata-season-{season}-episode-detail")
        if season == 1:
            scroll_find("View on IMDb")
        else:
            # Inspect the complete short fixture's details, not just the
            # header: there must not be a borrowed series IMDb link.
            for _ in range(3):
                if find(("View on IMDb",), seconds=3):
                    raise RuntimeError("An episode without an IMDb ID inherited a parent link")
                swipe_vertical()
        details_back()
        details_back()
    record_result("validated", "Offline scoped TMDB fixture: series 9.1; season-specific headings; distinct 7.4 and 8.6 episode row/detail scores; missing IMDb ID not fabricated")


def find_episode_toolbar(name):
    for _ in range(3):
        control = find((name,), seconds=3)
        if control is not None:
            return control
        # Episode cards may have scrolled the controls above the viewport.
        swipe_vertical(start=.34, finish=.80)
    return scroll_find(name)


def assert_episode_toolbar(*, allow_stacked=False):
    tree = state()
    selector = first_match(tree, ("Select season",))
    list_view = first_match(tree, ("List view",))
    grid_view = first_match(tree, ("Grid view",))
    if selector is None or list_view is None or grid_view is None:
        raise RuntimeError("Episode toolbar controls did not appear together")
    sx1, sy1, sx2, sy2 = bounds(selector)
    lx1, ly1, lx2, ly2 = bounds(list_view)
    gx1, gy1, gx2, gy2 = bounds(grid_view)
    w, h = dimensions()
    def inside(box):
        x1, y1, x2, y2 = box
        return 0 <= x1 < x2 <= w and 0 <= y1 < y2 <= h
    if not all(inside(box) for box in map(bounds, (selector, list_view, grid_view))):
        raise RuntimeError("Episode toolbar controls are clipped")
    if lx2 > gx1:
        raise RuntimeError("List and grid targets overlap")
    if allow_stacked and sy2 <= min(ly1, gy1):
        return  # A purposeful second row is allowed on constrained widths.
    if sx2 > lx1:
        raise RuntimeError("Season and layout controls overlap")
    if max(abs((sy1 + sy2) - (ly1 + ly2)), abs((sy1 + sy2) - (gy1 + gy2))) > h * .02:
        raise RuntimeError("Season and layout selectors are not vertically centered")
    if not allow_stacked and w - gx2 > .18 * w:
        raise RuntimeError("Layout selector is not right aligned")


def assert_watch_progress(count):
    # Use the card's stable accessible count, not the animated number.
    return scroll_find(f"{count} of 18 watched", attempts=6)


def episode_controls_pass():
    open_arcane(18)
    select_arcane_season(2)
    assert_episode_toolbar()
    shot("episode-toolbar-dark")
    tap(find_episode_toolbar("List view"))
    tap(scroll_find("Mark Episode 2 watched"))
    scroll_find("Mark Episode 2 unwatched")
    shot("episode-list-watched")

    recording = record_start("episode-layout-list-grid-list", 32)
    try:
        time.sleep(.55)
        tap(find_episode_toolbar("Grid view"))
        scroll_find("Mark Episode 2 unwatched")
        shot("episode-grid-watched")
        tap(scroll_find("Mark Episode 2 unwatched"))
        scroll_find("Mark Episode 2 watched")
        shot("episode-grid-unwatched")
        tap(find_episode_toolbar("List view"))
        scroll_find("Mark Episode 2 watched")
        shot("episode-list-after-grid")
    finally:
        record_end(recording)
    tap(find_episode_toolbar("Grid view"))
    details_back()
    open_arcane(18)
    select_arcane_season(2)
    grid = find_episode_toolbar("Grid view")
    if (grid.get("selected") != "true" and grid.get("checked") != "true") or preference(prefs(), "library:episodeGrid") != "true":
        raise RuntimeError("Episode grid preference did not persist after reopening details")

    tap(find_episode_toolbar("Manage season"))
    click("Mark all watched")
    must("9 episodes · 9 watched")
    tap(find_episode_toolbar("Manage season"))
    click("Mark all unwatched")
    must("9 episodes · 0 watched")
    tap(find_episode_toolbar("List view"))
    details_back()
    record_result("validated", "Episode toolbar placement, layout choice persisted, individual episode and season controls")

    # Keep the fixture deterministic even if an earlier playback reached the end.
    open_arcane(18)
    select_arcane_season(1)
    tap(find_episode_toolbar("Manage season"))
    click("Mark all unwatched")
    must("9 episodes · 0 watched")
    details_back()
    open_arcane(18)
    assert_watch_progress(0)
    shot("series-progress-empty")
    select_arcane_season(1)
    tap(scroll_find("Mark The First Fixture watched", "Mark Episode 1 watched"))
    scroll_find("Mark The First Fixture unwatched", "Mark Episode 1 unwatched")
    details_back()
    open_arcane(18)
    assert_watch_progress(1)
    shot("series-progress-partial")
    before = resume_values(prefs())

    action = must("Mark all")
    recording = record_start("series-progress-fill-and-undo", 28)
    try:
        time.sleep(.55)
        tap(action)
        shot("series-progress-fill-intermediate-candidate")
        must("18 of 18 watched")
        shot("series-progress-complete")
        click("Undo", seconds=8)
        must("1 of 18 watched")
        shot("series-progress-undo-partial")
    finally:
        record_end(recording)
    if resume_values(prefs()) != before:
        raise RuntimeError("Series bulk mark and undo changed a saved playback position")

    select_arcane_season(1)
    must("9 episodes · 1 watched")
    scroll_find("Mark The First Fixture unwatched", "Mark Episode 1 unwatched")
    details_back()
    open_arcane(18)
    select_arcane_season(2)
    must("9 episodes · 0 watched")
    details_back()
    force_stop()
    start_app()
    must("Home tab")
    open_arcane(18)
    assert_watch_progress(1)
    shot("series-progress-persisted")
    record_result("validated", "Series mark-all and Undo restore the exact mixed state and preserve resume positions after restart")

    click("Mark all")
    must("18 of 18 watched")
    details_back()
    open_arcane(18)
    assert_watch_progress(18)
    recording = record_start("series-progress-mark-unwatched", 23)
    try:
        time.sleep(.55)
        click("Mark unwatched")
        must("Mark series unwatched?", seconds=10)
        shot("series-progress-unwatch-confirmation")
        click("Mark unwatched")
        must("0 of 18 watched")
        shot("series-progress-unwatch-committed")
    finally:
        record_end(recording)
    if resume_values(prefs()) != before:
        raise RuntimeError("Explicit series unwatch changed a saved playback position")
    details_back()
    open_arcane(18)
    select_arcane_season(1)
    must("9 episodes · 0 watched")
    select_arcane_season(2)
    must("9 episodes · 0 watched")
    details_back()

    # Return through the real refresh entry point and verify completed state is
    # not a dialog-local animation state, then capture the light theme too.
    settings_mode("Light")
    tap(scroll_find("Refresh library"))
    must("0 movies · 18 episodes", seconds=26)
    open_arcane(18)
    assert_watch_progress(0)
    shot("series-progress-light")
    select_arcane_season(2)
    assert_episode_toolbar()
    shot("episode-toolbar-light")
    details_back()
    record_result("validated", "Whole-series unwatch requires confirmation, covers both local seasons, and persists after rescan; light and dark screenshots captured")


def restore_episode_toolbar_portrait():
    # Complete the portrait transaction while the same fixed-rotation policy
    # that created the landscape viewport still applies. Clearing it first
    # lost the new user lock on multiple disposable Pixel 6 runners.
    try:
        shell("wm", "fixed-to-user-rotation", "enabled")
        shell("settings", "put", "system", "accelerometer_rotation", "0")
        shell("settings", "put", "system", "user_rotation", "0")
        shell("wm", "user-rotation", "lock", "0")
        wait_for_rotation(0, "episode toolbar forced portrait cleanup")
    finally:
        shell("wm", "size", "reset")
        shell("wm", "density", "reset")
        shell("settings", "put", "system", "font_scale", "1.0")
        shell("wm", "fixed-to-user-rotation", "default")
    shell("wm", "user-rotation", "lock", "0")
    wait_for_rotation(0, "episode toolbar normal-policy portrait cleanup")


def episode_toolbar_responsive_pass():
    profiles = (
        ("compact-font200", "640x1280", 320, 0, "2.0"),
        ("large-font150", "1080x2400", 360, 0, "1.5"),
        ("tablet", "1280x1600", 240, 0, "1.0"),
        ("landscape", "1080x2400", 440, 1, "1.0"),
    )
    try:
        for label, size, density, rotation, font in profiles:
            shell("wm", "size", size)
            shell("wm", "density", str(density))
            shell("settings", "put", "system", "font_scale", font)
            if rotation == 1:
                # This profile validates layout in an actual landscape viewport,
                # independent of any inherited activity orientation. Restore
                # normal policy before testing the player's rotation control.
                shell("wm", "fixed-to-user-rotation", "enabled")
            for attempt in range(2):
                shell("settings", "put", "system", "accelerometer_rotation", "0")
                shell("settings", "put", "system", "user_rotation", str(rotation))
                shell("wm", "user-rotation", "lock", str(rotation))
                try:
                    wait_for_rotation(rotation, "episode toolbar " + label, seconds=14)
                    break
                except RuntimeError:
                    if attempt:
                        raise
                    # The first request can be lost while emulator density and
                    # size are changing. Reissue it with the real frame gate.
            open_arcane(18)
            select_arcane_season(2)
            grid = find(("Grid view",), seconds=3)
            if grid is None:
                swipe_vertical(start=.72, finish=.57)
            if rotation == 1:
                # UIAutomator can report a selector when only its top edge is
                # visible. Move it off the bottom of the short landscape view.
                _, height = dimensions()
                grid = find(("Grid view",), seconds=3)
                if grid is not None and bounds(grid)[3] > height * .82:
                    swipe_vertical(start=.73, finish=.50)
            assert_episode_toolbar(allow_stacked=True)
            shot("episode-toolbar-" + label)
            details_back()
    finally:
        restore_episode_toolbar_portrait()
    record_result("validated", "Episode toolbar remained inside compact 200%-font, large, tablet and landscape layouts")


def tab_swipe_pass():
    width, height = dimensions()

    def swipe(left, y=.32, distance=.58):
        center = .5
        start = center + distance / 2 if left else center - distance / 2
        end = 1 - start
        shell("input", "swipe", str(int(width * start)), str(int(height * y)),
              str(int(width * end)), str(int(height * y)), "380")

    def active(tab):
        # Compose's dock renders selection, but UIAutomator does not expose
        # selected=true on the selected Role.Tab in this emulator snapshot.
        # Check unique destination content instead of the shared dock node.
        marker = {
            "Home tab": "Continue watching",
            "Movies tab": "Movies",
            "TV Shows tab": "TV Shows",
            "Settings tab": "Appearance",
        }[tab]
        # Let the old route disappear before assertions for non-navigation.
        time.sleep(.6)
        deadline = time.monotonic() + 16
        tree = None
        while time.monotonic() < deadline:
            try:
                tree = state()
            except (subprocess.SubprocessError, ET.ParseError):
                continue
            if any(marker in labels(node) and bounds(node)[3] < height * .88 for node in tree.iter("node")):
                return
        if tree is not None:
            (OUT / "last-view.xml").write_bytes(ET.tostring(tree, encoding="utf-8"))
        raise RuntimeError(f"Expected {marker!r} in the destination after input")

    click("Movies tab")
    active("Movies tab")
    swipe(True)
    active("TV Shows tab")
    swipe(True)
    active("Settings tab")
    swipe(True)
    active("Settings tab")  # No wrap at the end.
    # Use the Settings heading area instead of starting on an interactive field.
    swipe(False, y=.065)
    active("TV Shows tab")
    swipe(False)
    active("Movies tab")
    swipe(False)
    active("Home tab")
    swipe(False, y=.065)
    active("Home tab")  # No wrap at the start.
    shot("refinement-tab-swipe-home")
    click("Movies tab")
    swipe(True, distance=.07)
    active("Movies tab")
    swipe_vertical()
    active("Movies tab")
    click("Home tab")
    record_result("validated", "Horizontal swipes navigate adjacent tabs and stop at the ends; taps, short drags, and vertical scroll remain independent")


def dock_press_capture_pass():
    # UIAutomator waits for a settled hierarchy, so intermediate-frame
    # clipping/overlap is evidence to review in the screen recording.
    ordered = [
        ("Movies tab", "Coastal Signal"),
        ("TV Shows tab", "Night Shift"),
        ("Settings tab", "Appearance"),
        ("Home tab", "Continue watching"),
        ("Settings tab", "Appearance"),
        ("Movies tab", "Coastal Signal"),
    ]
    for theme in ("Light", "Dark"):
        settings_mode(theme)
        click("Home tab")
        must("Continue watching")

        def press():
            for index, (target, expected) in enumerate(ordered):
                x, y = tab_center(target)
                # Dispatch a real stationary touch, capture while the
                # selectable press is still active, and verify the destination
                # after release. No private Compose state is injected.
                proc = subprocess.Popen(["adb", "shell", "input", "swipe",
                                         str(x), str(y), str(x), str(y), "650"])
                try:
                    time.sleep(.32)
                    shot(f"refinement-dock-{theme.lower()}-held-{index}")
                finally:
                    if proc.wait(timeout=8) != 0:
                        raise RuntimeError(f"Unable to hold {target}")
                must(expected, prefix=True)
            shot(f"refinement-dock-{theme.lower()}-settled")
        motion_clip(f"refinement-dock-press-fadethrough-{theme.lower()}", 65, press)
    record_result("validated", "All destinations remained selectable after actual press-and-hold, direct jumps, and reversal in both themes",
                  "See device frames for visual checks of the rounded press feedback and fade-through")


def aspect_fixture_pass(parent="PopcornQA/PopcornNestedQA"):
    # Use visible test bars, not blank frames, so cropping and letterbox
    # behavior are distinguishable in the actual recorded display.
    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg is None:
        record_result("not_captured", "Four player aspect-ratio renders", "ffmpeg is unavailable on this test runner")
        return
    from player_overlay_qa import player_overlay_pass, wide_overlay_input

    directory = "PopcornAspectQA"
    # Select a child of the last granted tree through the real SAF picker.
    # Stage these only after the TV assertions to keep the TV counts exact.
    fixture_path = f"{parent}/{directory}"
    cases = {"Wide HD": (320, 180), "Classic Four Three": (320, 240),
             "Cinema Scope": (384, 160), "Vertical Video": (180, 320)}
    with TemporaryDirectory() as tmp:
        media = {}
        captions = Path(tmp) / "captions.srt"
        captions.write_text("1\n00:00:00,000 --> 00:00:15,000\nPopcorn QA subtitle\n", encoding="utf-8")
        for title, (width, height) in cases.items():
            name = f"{title}.mp4"
            target = Path(tmp) / name
            streams = []
            if title == "Wide HD":
                streams = ["-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
                           "-f", "lavfi", "-i", "sine=frequency=660:sample_rate=44100",
                           "-i", str(captions), "-map", "0:v", "-map", "1:a", "-map", "2:a", "-map", "3:s",
                           "-c:a", "aac", "-c:s", "mov_text",
                           "-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=spa",
                           "-metadata:s:s:0", "language=eng"]
            video_input = wide_overlay_input(width, height) if title == "Wide HD" else f"testsrc2=size={width}x{height}:rate=15"
            subprocess.run([ffmpeg, "-hide_banner", "-loglevel", "error",
                            "-f", "lavfi", "-i", video_input,
                            *streams, "-t", "16", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                            "-movflags", "+faststart", str(target)],
                           check=True, timeout=30)
            media[name] = target.read_bytes()
        push_media(media, fixture_path)
    click("Settings tab")
    choose_media_folder(directory)
    # The preceding responsive-layout matrix ends with WM locked landscape.
    # Confirm the actual device lock and the library's portrait frame before
    # entering the player, rather than assuming that cleanup settled.
    shell("settings", "put", "system", "accelerometer_rotation", "0")
    shell("settings", "put", "system", "user_rotation", "0")
    shell("wm", "user-rotation", "lock", "0")
    wait_for_rotation(0, "library before aspect fixtures")
    rotation_lock = shell("wm", "user-rotation").decode().split()
    if rotation_lock != ["lock", "0"]:
        raise RuntimeError(f"Aspect fixture requires a portrait device lock; wm={rotation_lock}")
    for title in cases:
        click("Movies tab")
        tap(scroll_find(f"{title}, Movie", prefix=True))
        click("Play")
        settle_paused()
        play_control("Enter fullscreen")
        assert_fullscreen_video_bounds()
        shot("player-aspect-fit-" + title.lower().replace(" ", "-"))
        if title == "Wide HD":
            player_overlay_pass(sys.modules[__name__])
            play_control("Playback options")
            click("Audio tracks")
            click("Spanish")
            play_control("Playback options")
            click("Audio tracks")
            must("Spanish, selected")
            shot("player-audio-track-selected")
            key(4)
            play_control("Subtitles")
            click("English")
            play_control("Subtitles")
            must("English, selected")
            shot("player-subtitle-track-selected")
            key(4)
            time.sleep(.4)
            shot("player-subtitle-with-clear-controls")
            record_result("validated", "Media3 selected a distinct Spanish audio track and an English embedded subtitle in a real local clip")
        if title == "Cinema Scope":
            play_control("Playback options")
            click("Video fit", "Resize mode", "Resize")
            click("Zoom", prefix=True)
            assert_fullscreen_video_bounds()
            shot("player-aspect-zoom-cinema-scope")
            play_control("Playback options")
            click("Video fit", "Resize mode", "Resize")
            click("Fit", prefix=True)
        if title == "Vertical Video":
            play_control("Rotate screen")
            wait_for_rotation(1, "fullscreen player landscape", seconds=18)
            assert_fullscreen_video_bounds()
            shot("player-aspect-vertical-landscape")
        play_control("Back to library")
        if find(("Movies tab",), seconds=4) is None:
            details_back()
        if title == "Vertical Video":
            wait_for_rotation(0, "returning from fullscreen to portrait library", seconds=18)
            must("Movies tab")
            shot("player-aspect-back-to-portrait-library")
    record_result("validated", "Actual test clips: 16:9, 4:3, 2.4:1 and 9:16 in fullscreen; crop/fit controls and rotation return",
                  "Screenshots show the fit and crop geometry; compare rendered frames rather than inferring pixel dimensions from the control state")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, default=Path("app/build/outputs/apk/debug/app-debug.apk"))
    parser.add_argument("--baseline-apk", type=Path)
    parser.add_argument("--signature-motion", action="store_true")
    parser.add_argument("--android-refinement", action="store_true")
    parser.add_argument("--player-only", action="store_true",
                        help="Verify player geometry and overlay on a fresh emulator without running the rest of the suite")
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
        if args.player_only:
            if "Success" not in adb("install", str(args.apk)).decode():
                raise RuntimeError("Could not install the candidate on the clean emulator")
            start_app()
            initial = must("Explore first", "Choose folder", seconds=45)
            if "Explore first" in labels(initial):
                tap(initial)
            must("Your library is empty", "Choose folder")
            choose_media_folder()
            aspect_fixture_pass(parent="PopcornQA")
            return
        old = baseline_pass(args.baseline_apk) if args.baseline_apk else None
        after_start(args.apk, old)
        capture_theme_and_browse()
        if args.android_refinement:
            motion_clip("refinement-tab-swipe", 95, tab_swipe_pass)
            motion_clip("refinement-search-lens", 105, lambda: search_pass(True))
        else:
            search_pass()
        metadata_pass()
        player_pass(args.android_refinement)
        follow_system_pass()
        if args.signature_motion:
            signature_motion_pass()
        if args.android_refinement:
            dock_press_capture_pass()
        recovery_pass()
        display_pass()
        if args.android_refinement:
            nested_library_pass()
            grouped_home_pass()
            nested_metadata_pass()
            episode_controls_pass()
            episode_toolbar_responsive_pass()
            aspect_fixture_pass()
        clean_install_onboarding(args.apk)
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
