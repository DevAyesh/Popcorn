#!/usr/bin/env python3
"""Offline A/B Android performance runs on one disposable portrait emulator.

See android/docs/performance-bench.md for setup, metric definitions and limits.
"""
import argparse
import csv
import hashlib
import json
import math
import os
from pathlib import Path
import secrets
import re
import shlex
import shutil
import subprocess
from tempfile import TemporaryDirectory
import time
from xml.etree import ElementTree as ET

PACKAGE = "io.github.devayesh.popcorn"
ACTIVITY = PACKAGE + "/.MainActivity"
DATASETS = (50, 500, 2000)
MAIN_SHOW = "Bench Series 00000"
WATCH_FIELDS = ("Flags", "IntendedVsync", "FrameCompleted")


def property_value(text, key):
    match = re.search(rf"^\s*{re.escape(key)}:\s*([^\r\n]+)\s*$", text, re.MULTILINE)
    return match[1].strip() if match else None


def distribution(values):
    """Transparent nearest-rank percentiles; no imputation for unavailable data."""
    ordered = sorted(values)
    return {
        f"p{p}": round(ordered[math.ceil(len(ordered) * p / 100) - 1], 3) if ordered else None
        for p in (50, 90, 95, 99)
    }


def parse_framestats(text):
    """Parse documented gfxinfo CSV, accepting columns added after Android 12."""
    durations, overruns = [], []
    seen = set()
    columns = {}
    inside = False
    for row in csv.reader(text.splitlines()):
        if not row:
            continue
        if row[0].strip() == "---PROFILEDATA---":
            inside = not inside
            columns = {}
            continue
        if not inside:
            continue
        if row[0].strip() == "Flags":
            columns = {name.strip(): i for i, name in enumerate(row) if name.strip()}
            continue
        if not all(name in columns for name in WATCH_FIELDS):
            continue

        def field(name):
            try:
                return int(row[columns[name]].strip())
            except (IndexError, KeyError, ValueError):
                return None

        flags, intended, completed = [field(name) for name in WATCH_FIELDS]
        if flags != 0 or not intended or not completed or not 0 < intended <= completed < 2**63 - 1:
            continue
        # The package dump can repeat buffers in multi-window reports.
        token = (intended, completed)
        if token in seen:
            continue
        seen.add(token)
        durations.append((completed - intended) / 1_000_000)
        deadline = field("FrameDeadline")
        if deadline and intended < deadline <= intended + 1_000_000_000:
            overruns.append((completed - deadline) / 1_000_000)
    return durations, overruns


def parse_meminfo(text):
    def total(label):
        match = re.search(rf"\b{re.escape(label)}:\s+([\d,]+)", text)
        return int(match[1].replace(",", "")) if match else None

    return {field: total(label) for field, label in (
        ("pss_kib", "TOTAL PSS"), ("java_heap_pss_kib", "Java Heap"), ("native_heap_pss_kib", "Native Heap")
    )}


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def fixtures(count):
    """Return names for a real-video corpus; no file is empty or a hard link."""
    if count not in DATASETS:
        raise ValueError(f"Unsupported dataset: {count}")
    main_episodes = 18 if count == 50 else 200
    movies = count // 2
    entries = [f"Bench Movie {i:05}.mp4" for i in range(movies)]
    for i in range(main_episodes):
        season, episode = divmod(i, main_episodes // 2)
        entries.append(f"{MAIN_SHOW}/Season {season + 1}/Episode {episode + 1:03}.mp4")
    for i in range(count - len(entries)):
        show, episode = divmod(i, 1 if count == 50 else 5)
        entries.append(f"Bench Series {show + 1:05}/Season 1/Episode {episode + 1:03}.mp4")
    return entries, movies, main_episodes


def generate_sources(root):
    """A small set of playable, moving H.264 sources, not empty path stubs."""
    paths = []
    for i, (width, height) in enumerate(((640, 360), (1280, 720), (1920, 1080))):
        path = root / f"source-{i}.mp4"
        subprocess.run([
            "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error",
            "-f", "lavfi", "-i", f"testsrc2=size={width}x{height}:rate=24",
            "-f", "lavfi", "-i", f"sine=frequency={240 + i * 110}:sample_rate=44100",
            "-t", "2.5", "-c:v", "libx264", "-threads", "2", "-preset", "fast",
            "-crf", "25", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "64k",
            "-movflags", "+faststart", path,
        ], check=True, timeout=120)
        if not path.stat().st_size > 1000:
            raise RuntimeError(f"FFmpeg produced an implausibly small fixture: {path.name}")
        paths.append(path)
    return paths


class Benchmark:
    def __init__(self, args, ui):
        self.args = args
        self.ui = ui
        self.env = dict(os.environ, ANDROID_SERIAL=args.serial)
        self.out = args.output
        self.results = []

    def adb(self, *argv, timeout=60):
        return subprocess.check_output(["adb", "-s", self.args.serial, *argv], timeout=timeout, env=self.env)

    def shell(self, *argv, timeout=60):
        return self.adb("shell", *argv, timeout=timeout).decode("utf-8", errors="replace")

    def assert_disposable(self):
        if "1" not in [self.shell("getprop", p).strip() for p in ("ro.kernel.qemu", "ro.boot.qemu")]:
            raise RuntimeError("This harness reinstalls Popcorn and may only run on a disposable Android emulator")
        if self.shell("getprop", "ro.build.version.sdk").strip() != "34":
            raise RuntimeError("Use API 34 for comparable timing, permissions and DocumentsUI behavior")
        if "package:" in self.shell(f"pm path {PACKAGE} || true"):
            raise RuntimeError("Start with a fresh emulator with no existing Popcorn data")
        self.width, self.height = self.ui.dimensions()
        if self.width >= self.height:
            raise RuntimeError("Use a portrait emulator")
        return {
            "model": self.shell("getprop", "ro.product.model").strip(),
            "fingerprint": self.shell("getprop", "ro.build.fingerprint").strip(),
            "width_px": self.width, "height_px": self.height,
            "density": self.shell("wm", "density").strip(), "api": 34,
            "emulator_only": True,
        }

    def stage(self, local, name, sources, entries):
        # The path is unique and constrained to the benchmark prefix. Reused
        # across both APK arms, copied separately so SAF sees distinct files.
        destination = local / name
        destination.mkdir()
        source_bytes = sum(path.stat().st_size for path in sources)
        if (source_bytes * math.ceil(len(entries) / len(sources)) + 200_000_000) > shutil.disk_usage(local).free:
            raise RuntimeError("Insufficient host space for synthetic video corpus")
        for i, filename in enumerate(entries):
            path = destination / filename
            path.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(sources[i % len(sources)], path)
        # Name the destination rather than relying on adb's source-basename
        # rule for a parent that may not exist on a fresh emulator. Files have
        # to be visible through shared storage and the real Android picker.
        shared = "/sdcard/Download"
        remote = f"{shared}/{name}"
        self.shell(f"mkdir -p {shlex.quote(shared)} && test ! -e {shlex.quote(remote)}")
        self.adb("push", str(destination), remote, timeout=900)
        deadline = time.monotonic() + 15
        while True:
            found = self.shell(f"if test -d {shlex.quote(remote)}; then find {shlex.quote(remote)} -type f; fi")
            count = len(found.splitlines())
            if count == len(entries):
                break
            if count > len(entries) or time.monotonic() >= deadline:
                raise RuntimeError(f"Expected {len(entries)} fixtures at {remote}; found {count}")
            time.sleep(.5)
        shutil.rmtree(destination)

    def gfx(self):
        return self.shell("dumpsys", "gfxinfo", PACKAGE, "framestats")

    def scroll(self, phase, samples, direction, path):
        durations, overruns = [], []
        for i in range(samples):
            self.shell("dumpsys", "gfxinfo", PACKAGE, "reset")
            start, end = (.73, .29) if direction == "forward" else (.29, .73)
            self.shell("input", "swipe", str(self.width // 2), str(round(self.height * start)),
                       str(self.width // 2), str(round(self.height * end)), "260")
            time.sleep(.32)
            # Keeping windows separate reduces truncation in gfxinfo's recent
            # frame buffer and avoids counting expensive UIAutomator dumps.
            raw = self.gfx()
            (path / f"{phase}-{i + 1:02}.framestats.txt").write_text(raw)
            times, late = parse_framestats(raw)
            durations.extend(times)
            overruns.extend(late)
        row = {
            "phase": phase, "gestures": samples, "frames_with_duration": len(durations),
            "frames_with_deadline": len(overruns), "hwui_duration_ms": distribution(durations),
            "hwui_deadline_overrun_ms": distribution(overruns),
            "hwui_missed_deadline_pct": round(100 * sum(t > 0 for t in overruns) / len(overruns), 3) if overruns else None,
        }
        if len(durations) < 5:
            raise RuntimeError(f"{phase} returned fewer than five valid completed frames")
        return row

    def record_separately(self, name, path, direction="forward"):
        # Never run screenrecord during measurements; recording itself
        # consumes CPU/GPU and can change the result.
        if not self.args.record:
            return
        remote = f"/sdcard/Download/PopcornPerfBench-{name}.mp4"
        try:
            process = subprocess.Popen(["adb", "-s", self.args.serial, "shell", "screenrecord",
                                        "--size", "540x1200", "--time-limit", "10", remote],
                                       stdout=subprocess.PIPE, stderr=subprocess.PIPE, env=self.env)
            try:
                time.sleep(1)
                start, end = (.73, .29) if direction == "forward" else (.29, .73)
                for _ in range(4):
                    self.ui.swipe_vertical(start=start, finish=end)
                    time.sleep(.35)
                _, err = process.communicate(timeout=17)
                if process.returncode:
                    raise RuntimeError(err.decode(errors="replace"))
                self.adb("pull", remote, str(path / f"{name}.mp4"))
            finally:
                if process.poll() is None:
                    process.kill()
                    process.communicate(timeout=5)
        finally:
            self.shell("rm", "-f", remote)

    def launch_samples(self, path):
        results = []
        for i in range(self.args.launch_samples):
            for mode in ("process_cold", "background_resume"):
                if mode == "process_cold":
                    self.ui.force_stop()
                    if self.shell(f"pidof {PACKAGE} || true").strip():
                        raise RuntimeError("Process-cold sample still has a Popcorn process")
                else:
                    self.ui.key(3)
                    time.sleep(.5)
                raw = self.shell("am", "start", "-W", "-n", ACTIVITY, timeout=50)
                (path / f"{mode}-{i + 1:02}.txt").write_text(raw)
                if property_value(raw, "Status") != "ok":
                    raise RuntimeError(f"Could not launch release-like app: {mode}")
                state = property_value(raw, "LaunchState")
                measured = property_value(raw, "TotalTime")
                results.append({
                    "mode": mode, "state": state,
                    "am_total_ms": int(measured) if measured and measured.isdecimal() and int(measured) else None,
                })
                self.ui.must("Home tab", seconds=45)
        return results

    def measure(self, apk, label, dataset, name, movie_count, main_episodes, path):
        path.mkdir()
        self.ui.OUT = path
        self.adb("install", str(apk), timeout=120)
        flags = self.shell("dumpsys", "package", PACKAGE)
        if not re.search(r"\b(?:pkgFlags|flags)=\[", flags):
            raise RuntimeError("Unable to verify installed package flags")
        if re.search(r"\b(?:pkgFlags|flags)=\[[^\]]*\bDEBUGGABLE\b", flags):
            raise RuntimeError(f"{label} is debuggable; build a non-debuggable release APK")
        self.ui.start_app()
        self.ui.click("Explore first", seconds=45)
        self.ui.click("Settings tab")
        start = time.monotonic()
        self.ui.choose_media_folder(name)
        # Verify the fixture count on the real settings destination. The time
        # is end-to-end picker + readiness probe, not actual scanner CPU time.
        self.ui.must(f"{movie_count} movies · {dataset - movie_count} episodes", seconds=120)
        picker_to_ready_ms = round((time.monotonic() - start) * 1000)
        self.ui.click("Home tab")
        launches = self.launch_samples(path)
        sample_count = self.args.scroll_samples if dataset != 50 else min(3, self.args.scroll_samples)
        scrolling, memory = [], []

        def checkpoint(label):
            raw = self.shell("dumpsys", "meminfo", PACKAGE)
            (path / f"{label}.meminfo.txt").write_text(raw)
            memory.append({"at": label, **parse_meminfo(raw)})

        def visible_labels(prefix):
            deadline = time.monotonic() + 20
            while time.monotonic() < deadline:
                try:
                    tree = self.ui.state()
                except (subprocess.SubprocessError, ET.ParseError):
                    continue
                labels = {
                    text for node in tree.iter("node") for text in self.ui.labels(node)
                    if text.startswith(prefix)
                }
                if labels:
                    return labels
            raise RuntimeError(f"No visible fixture labels beginning {prefix!r}")

        def pair(journey, prefix):
            before = visible_labels(prefix)
            forward = self.scroll(f"{journey}-forward", sample_count, "forward", path)
            middle = visible_labels(prefix)
            checkpoint(f"{journey}-forward")
            reverse = self.scroll(f"{journey}-reverse", sample_count, "reverse", path)
            after = visible_labels(prefix)
            checkpoint(f"{journey}-reverse")
            if before == middle or middle == after:
                raise RuntimeError(f"{journey} did not move in both scroll directions")
            for sample, entry, exit in ((forward, before, middle), (reverse, middle, after)):
                sample.update({"visible_before": sorted(entry), "visible_after": sorted(exit)})
                scrolling.append(sample)

        self.ui.click("Movies tab")
        self.ui.must("Bench Movie 00000, Movie", prefix=True, seconds=30)
        pair("movies", "Bench Movie ")
        self.record_separately("movies", path)

        # Eight series and nine rows in a season can fit a phone viewport on
        # the 50-file fixture. Use the larger datasets for these scroll paths.
        if dataset > 50:
            self.ui.click("TV Shows tab")
            self.ui.must(f"{MAIN_SHOW}, TV series", prefix=True, seconds=30)
            pair("tv", "Bench Series ")
            self.record_separately("tv", path)

        for layout in (("List", "Grid") if dataset > 50 else ()):
            # Bottom tab reselect scrolls the show list to the top.
            self.ui.click("TV Shows tab")
            self.ui.click(f"{MAIN_SHOW}, TV series", prefix=True, seconds=30)
            self.ui.must(f"{main_episodes} local episodes", seconds=30)
            controls = self.ui.scroll_find(f"{layout} view", attempts=7)
            self.ui.tap(controls)
            self.ui.scroll_find("Mark Episode 1 watched", "Mark Episode 001 watched", attempts=6)
            pair(f"episode-{layout.lower()}", "Mark Episode ")
            self.record_separately(f"episode-{layout.lower()}", path)
            self.ui.details_back()
            self.ui.must("TV Shows tab", seconds=20)
        self.ui.click("Movies tab")
        # UIAutomator exposes the Search glyph's label on a non-clickable
        # child of the touchable IconButton. Tap its actual visible bounds.
        self.ui.click("Search", "Search library")
        self.ui.tap(self.ui.must("Search your library", seconds=30))
        text = f"Bench Movie {movie_count - 1:05}"
        start = time.monotonic()
        self.shell("input", "text", text.replace(" ", "%s"))
        self.ui.must(f"{text}, Movie", prefix=True, seconds=40)
        search_keyword_to_visible_ms = round((time.monotonic() - start) * 1000)
        return {"dataset": dataset, "build": label, "path": path.name, "scroll": scrolling,
                "startup": launches, "memory_boundary_samples": memory, "picker_to_ready_ms": picker_to_ready_ms,
                "search_keyword_to_visible_ms": search_keyword_to_visible_ms}

    def execute(self):
        device = self.assert_disposable()
        initial_airplane = self.shell("settings", "get", "global", "airplane_mode_on").strip() == "1"
        provenance = {
            "device": device, "iterations": self.args.iterations, "data": self.args.datasets,
            "off_network": True, "ui_automation": "adb input + UIAutomator",
            "baseline": {"sha256": digest(self.args.baseline_apk), "bytes": self.args.baseline_apk.stat().st_size,
                         "source_ref": self.args.baseline_ref},
            "candidate": {"sha256": digest(self.args.candidate_apk), "bytes": self.args.candidate_apk.stat().st_size,
                          "source_ref": self.args.candidate_ref},
        }

        def save(status):
            (self.out / "report.json").write_text(json.dumps(
                {**provenance, "status": status, "arms": self.results}, indent=2) + "\n")
        save("incomplete")
        try:
            self.ui.set_airplane(True)
            with TemporaryDirectory(prefix="popcorn-perf-") as temporary:
                root = Path(temporary)
                sources = generate_sources(root)
                provenance["synthetic_sources"] = [{"bytes": p.stat().st_size, "sha256": digest(p)} for p in sources]
                for dataset in self.args.datasets:
                    name = f"PopcornBench{dataset}-{secrets.token_hex(4)}"
                    entries, movies, main_episodes = fixtures(dataset)
                    try:
                        self.stage(root, name, sources, entries)
                        for i in range(self.args.iterations):
                            labels = ("baseline", "candidate") if i % 2 == 0 else ("candidate", "baseline")
                            for label in labels:
                                path = self.out / f"{dataset}-{i + 1:02}-{label}"
                                apk = getattr(self.args, f"{label}_apk")
                                try:
                                    self.results.append(self.measure(apk, label, dataset, name, movies, main_episodes, path))
                                    save("incomplete")
                                except Exception:
                                    if path.exists():
                                        try:
                                            self.ui.shot("failure")
                                        except (OSError, RuntimeError, subprocess.SubprocessError):
                                            pass
                                    raise
                                finally:
                                    # Only uninstall the package we installed; the initial check refuses
                                    # an emulator with any pre-existing installation.
                                    self.shell("pm", "uninstall", PACKAGE)
                    finally:
                        self.shell(f"rm -rf {shlex.quote('/sdcard/Download/' + name)}")
        finally:
            self.ui.set_airplane(initial_airplane)
        save("complete")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Serial of the disposable API 34 emulator")
    parser.add_argument("--confirm-disposable-emulator", action="store_true")
    parser.add_argument("--baseline-apk", type=Path, required=True)
    parser.add_argument("--candidate-apk", type=Path, required=True)
    parser.add_argument("--baseline-ref", required=True, help="Baseline source commit or verified build reference")
    parser.add_argument("--candidate-ref", required=True, help="Candidate source commit or verified build reference")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--datasets", default=list(DATASETS), nargs="+", type=int, choices=DATASETS)
    parser.add_argument("--iterations", type=int, choices=range(1, 7), default=3)
    parser.add_argument("--launch-samples", type=int, choices=range(1, 11), default=3)
    parser.add_argument("--scroll-samples", type=int, choices=range(1, 13), default=6)
    parser.add_argument("--record", action="store_true", help="Capture separate scroll recordings after measured phases")
    args = parser.parse_args()
    if not args.confirm_disposable_emulator:
        parser.error("The fresh emulator opt-in flag is required")
    if not all(shutil.which(x) for x in ("adb", "ffmpeg")):
        parser.error("adb and FFmpeg are required")
    for item in ("baseline_apk", "candidate_apk", "output"):
        setattr(args, item, getattr(args, item).expanduser().resolve())
    if not all(p.is_file() for p in (args.baseline_apk, args.candidate_apk)):
        parser.error("Both APK files must already exist")
    if digest(args.baseline_apk) == digest(args.candidate_apk):
        parser.error("Choose different, explicitly identified before and after APKs")
    if len(set(args.datasets)) != len(args.datasets):
        parser.error("List a dataset only once")
    if args.output.exists() and (not args.output.is_dir() or any(args.output.iterdir())):
        parser.error("Output must be a fresh directory to avoid mixing runs")
    args.output.mkdir(parents=True, exist_ok=True)
    os.environ["ANDROID_SERIAL"] = args.serial  # Also used by shared Android smoke helpers.
    os.chdir(args.output)
    import device_smoke as ui
    Benchmark(args, ui).execute()


if __name__ == "__main__":
    main()
