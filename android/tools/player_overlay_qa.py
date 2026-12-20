"""Pixel-level contrast and transition checks for the disposable emulator."""

from dataclasses import dataclass
import json
import math
from pathlib import Path
import struct
import subprocess
import time


def wide_overlay_input(width, height):
    """Real patterned video: intentionally bright until 8s, dim afterward."""
    return (f"testsrc2=size={width}x{height}:rate=15,"
            "eq=brightness=0.36:enable='lt(t,8)',eq=brightness=-0.35:enable='gte(t,8)'")


@dataclass(frozen=True)
class Frame:
    width: int
    height: int
    pixels: bytes
    channels: int = 4

    def rgb(self, x, y):
        offset = (int(y * self.height) * self.width + int(x * self.width)) * self.channels
        return self.pixels[offset:offset + 3]


def _raw(qa):
    raw = qa.adb("exec-out", "screencap")
    width, height, fmt = struct.unpack("<III", raw[:12])
    offset = len(raw) - width * height * 4
    if not (0 < width < 10_000 and 0 < height < 10_000 and fmt in (1, 2) and offset in (12, 16)):
        raise RuntimeError("Cannot compare raw display pixels: unexpected screencap format")
    return Frame(width, height, raw[offset:])


def _luma(rgb):
    return (54 * rgb[0] + 183 * rgb[1] + 19 * rgb[2]) / 256


def _control_mask(qa, tree, frame):
    """Mask rendered controls, not their entire parent or touch target."""
    boxes = []
    for node in tree.iter("node"):
        text, desc = qa.labels(node)
        cls = node.get("class", "").rsplit(".", 1)[-1]
        if node.get("package") != qa.PACKAGE or cls not in ("ImageButton", "SeekBar", "TextView"):
            continue
        if not (text or desc):
            continue
        x0, y0, x1, y1 = qa.bounds(node)
        height = y1 - y0
        if cls == "TextView":
            # Title and elapsed labels can occupy a weighted full-width view.
            # Their text is start-aligned, so only exclude where ink can draw.
            x1 = min(x1, x0 + int(max(1, len(text)) * height * .86))
        elif cls == "SeekBar":
            # Exclude the stroke and thumb, not the 48dp touch target.
            mid = (y0 + y1) / 2
            y0, y1 = mid - height * .25, mid + height * .25
        guard = max(6, frame.height / 100)
        boxes.append(((x0 - guard) / frame.width, (y0 - guard) / frame.height,
                      (x1 + guard) / frame.width, (y1 + guard) / frame.height))
    if len(boxes) < 7:
        raise RuntimeError(f"Expected the native control hierarchy before masking, found {len(boxes)} elements")
    return boxes


def _samples(mask):
    # Skip the thin OS status/navigation strips but keep rows near old scrims.
    # Use the actual video area rather than fitting a result to black pillars.
    return [(xi / 120, yi / 100) for yi in range(7, 94) for xi in range(18, 102)
            if not any(l <= xi / 120 <= r and t <= yi / 100 <= b for l, t, r, b in mask)]


def compare_pixels(hidden, visible, samples, noise_limit, max_changed_fraction):
    """Return strict same-frame metrics outside optical control bounds."""
    stats = {}
    for band, top, bottom in (("top", 0, .25), ("middle", .25, .75), ("bottom", .75, 1)):
        entries = [(x, y) for x, y in samples if top <= y < bottom]
        if len(entries) < 250:
            raise RuntimeError(f"Too few unmasked video probes in the {band} band: {len(entries)}")
        before = [hidden.rgb(x, y) for x, y in entries]
        after = [visible.rgb(x, y) for x, y in entries]
        channel_deltas = sorted(max(abs(a - b) for a, b in zip(p, q)) for p, q in zip(before, after))
        change = sum(delta > noise_limit for delta in channel_deltas) / len(entries)
        stats[band] = {
            "sample_count": len(entries),
            "mean_hidden_luma": round(sum(map(_luma, before)) / len(entries), 2),
            "mean_visible_luma": round(sum(map(_luma, after)) / len(entries), 2),
            "p99_max_channel_delta": channel_deltas[math.ceil(.99 * len(entries)) - 1],
            "fraction_above_noise_limit": round(change, 5),
        }
        if change > max_changed_fraction:
            raise RuntimeError(f"Video changed outside the controls in the {band} band: {stats[band]}")
    return stats


def _contrast_probe(qa, play, hidden, visible):
    x0, y0, x1, y1 = qa.bounds(play)
    candidates = [((x0 + (x1 - x0) * fx) / hidden.width, (y0 + (y1 - y0) * fy) / hidden.height)
                  for fx, fy in ((.28, .37), (.70, .37), (.25, .55), (.73, .57), (.43, .23), (.65, .70))]
    point = max(candidates, key=lambda pt: sum((a - b)**2 for a, b in
                                               zip(hidden.rgb(*pt), visible.rgb(*pt))))
    h = hidden.rgb(*point)
    v = visible.rgb(*point)
    axis = tuple(b - a for a, b in zip(h, v))
    length = sum(c * c for c in axis)
    if length < 65**2:
        raise RuntimeError("The visible play control did not cover a contrasting part of the test video")
    return lambda image: sum((c - a) * d for c, a, d in zip(image.rgb(*point), h, axis)) / length


def _extract_transition(mp4, output, qa, previous, visible, play, samples):
    # FPS resampling repeats actually captured frames; it does not interpolate.
    # Bound decoding cost and retain only the two frames needed for the proof.
    width = 480
    height = round(width * previous.height / previous.width / 2) * 2
    size = width * height * 3
    score = _contrast_probe(qa, play, previous, visible)
    best = first_hidden = None
    best_error = float("inf")
    with subprocess.Popen(
        ["ffmpeg", "-v", "error", "-i", str(mp4), "-vf",
         f"fps=50,scale={width}:{height}:flags=area", "-pix_fmt", "rgb24", "-f", "rawvideo", "-"],
        stdout=subprocess.PIPE,
    ) as process:
        while pixels := process.stdout.read(size):
            if len(pixels) != size:
                raise RuntimeError("Incomplete decoded transition frame")
            image = Frame(width, height, pixels, 3)
            alpha = score(image)
            if first_hidden is None and -.15 <= alpha <= .12:
                first_hidden = image
            if .16 < alpha < .86 and abs(alpha - .5) < best_error:
                best, best_error = image, abs(alpha - .5)
        if process.wait(timeout=15) != 0:
            raise RuntimeError("Cannot decode the player transition recording")
    if best is None or first_hidden is None:
        raise RuntimeError("No intermediate control-opacity frame and matching hidden frame were recorded")
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24",
                    "-s", f"{width}x{height}", "-i", "-", "-frames:v", "1", "-update", "1", str(output)],
                   input=best.pixels, check=True, timeout=20)
    return {"control_opacity_estimate": round(score(best), 3),
            "background": compare_pixels(first_hidden, best, samples, 9, .025)}


def _record_toggle(qa, name, toggle, scale=1):
    remote = f"/sdcard/{name}.mp4"
    local = qa.OUT / f"{name}.mp4"
    qa.shell("rm", "-f", remote)
    width, height = qa.dimensions()
    out_width = min(width, 1600)
    out_height = round(out_width * height / width / 2) * 2
    record = subprocess.Popen(["adb", "shell", "screenrecord", "--size", f"{out_width}x{out_height}",
                               "--bit-rate", "6500000", "--time-limit", "7", remote])
    try:
        time.sleep(1.05)
        toggle()
        time.sleep(.95 + .2 * scale)
        toggle()
        time.sleep(.95 + .2 * scale)
        toggle()
        if record.wait(timeout=12) != 0:
            raise RuntimeError("Android screenrecord stopped before the control toggles")
        qa.adb("pull", remote, str(local), timeout=35)
    finally:
        if record.poll() is None:
            record.kill()
        qa.shell("rm", "-f", remote)
    return local


def _scene(qa, scene, fraction, *, name_suffix="", record_transition=True):
    w, h = qa.dimensions()
    progress = qa.must("Playback progress")
    x0, y0, x1, y1 = qa.bounds(progress)
    qa.shell("input", "tap", str(int(x0 + (x1 - x0) * fraction)), str((y0 + y1) // 2))
    timestamp = qa.elapsed_time()
    expected = (2, 5) if scene == "bright" else (10, 14)
    if not expected[0] <= timestamp <= expected[1]:
        raise RuntimeError(f"Expected a paused frame in the {scene} interval, got {timestamp}s")
    play = qa.must("Play", clickable=True)
    tree = qa.state()
    visible = _raw(qa)
    mask = _control_mask(qa, tree, visible)
    samples = _samples(mask)
    name = f"player-overlay-{scene}{name_suffix}"
    qa.shot(f"{name}-visible")

    def toggle():
        qa.shell("cmd", "input", "touchscreen", "tap", str(int(w * .29)), str(int(h * .42)))

    toggle()
    if qa.find(("Playback progress",), seconds=3) is not None:
        raise RuntimeError("The paused player did not hide its controls")
    hidden = _raw(qa)
    qa.shot(f"{name}-hidden")
    settled = compare_pixels(hidden, visible, samples, 2, .002)
    if hidden.width != visible.width or hidden.height != visible.height:
        raise RuntimeError("The paused-frame comparison crossed a display configuration change")
    if not record_transition:
        toggle()
        qa.must("Playback progress")
        if qa.elapsed_time() != timestamp:
            raise RuntimeError("Video advanced during the inset paused-frame comparison")
        return {"paused_at_seconds": timestamp, "settled": settled}
    transition = _record_toggle(qa, name, toggle)
    qa.must("Playback progress")
    try:
        intermediate = _extract_transition(transition, qa.OUT / f"{name}-transition.png",
                                           qa, hidden, visible, play, samples)
    except RuntimeError as failure:
        if not str(failure).startswith("No intermediate control-opacity"):
            raise
        # A busy emulator can drop a few frames from a 165ms animation.
        # Keep the original-speed recording. Re-record a visibly slowed
        # diagnostic only to capture the real transition state, and label it.
        toggle()
        if qa.find(("Playback progress",), seconds=3) is not None:
            raise RuntimeError("Could not hide controls for the slow-motion diagnostic") from failure
        qa.shell("settings", "put", "global", "animator_duration_scale", "3")
        try:
            diagnostic = _record_toggle(qa, f"{name}-diagnostic-3x", toggle, scale=3)
            intermediate = _extract_transition(diagnostic, qa.OUT / f"{name}-transition-diagnostic-3x.png",
                                               qa, hidden, visible, play, samples)
            intermediate["android_animator_scale"] = 3
        finally:
            qa.shell("settings", "put", "global", "animator_duration_scale", "1")
    if qa.elapsed_time() != timestamp:
        raise RuntimeError("The video did not stay paused throughout the contrast sequence")
    return {"paused_at_seconds": timestamp, "settled": settled, "transition": intermediate}


def player_overlay_pass(qa):
    """Run while Wide HD is paused in fullscreen portrait. Restore that state."""
    qa.play_control("Rotate screen")
    qa.wait_for_rotation(1, "player overlay left landscape")
    qa.assert_fullscreen_video_bounds()
    bright = _scene(qa, "bright", .23)
    qa.play_control("Exit fullscreen")
    inset_bright = _scene(qa, "bright", .23, name_suffix="-inset", record_transition=False)
    dark = _scene(qa, "dark", .76)
    if bright["settled"]["middle"]["mean_hidden_luma"] - dark["settled"]["middle"]["mean_hidden_luma"] < 40:
        raise RuntimeError("The two player fixtures did not render meaningfully different brightness")
    qa.play_control("Enter fullscreen")
    qa.play_control("Rotate screen")
    qa.wait_for_rotation(0, "player overlay returned to fullscreen portrait")
    qa.assert_fullscreen_video_bounds()
    report = {"bright_fullscreen_landscape": bright, "bright_non_fullscreen_landscape": inset_bright,
              "dark_non_fullscreen_landscape": dark,
              "raw_noise_limit": 2, "raw_max_changed_fraction": .002,
              "recording_noise_limit": 9, "recording_max_changed_fraction": .025}
    (Path(qa.OUT) / "player-overlay-pixels.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    qa.record_result("validated", "Bright and dark paused landscape frames retained video pixels with controls hidden, visible and in transition",
                     "See player-overlay-pixels.json and paired screenshots/recordings; no physical device tested")
