#!/usr/bin/env python3
"""Validate user-owned Popcorn artwork packs and stage a private assets overlay.

Requires Python 3.10+ and Pillow. The tool makes no network requests.
"""
from __future__ import annotations

import argparse
import io
import json
import re
import stat
from pathlib import Path
from urllib.parse import urlsplit
from zipfile import BadZipFile, ZipFile
from PIL import Image

PLACEHOLDER = "https://<APP_ID>.ufs.sh/f/<FILE_KEY>"
CATEGORIES = {"poster": (21, 400, 600), "preview": (7, 256, 384)}
ZIP_PREFIX = {"poster": "Popcorn-UploadThing/", "preview": "Popcorn-Offline-Previews/"}
RECORD_FIELDS = {
    "id", "title", "category", "filename", "width", "height", "sizeBytes",
    "remoteUrl", "localPath",
}
ID = re.compile(r"[a-z0-9]+(?:-[a-z0-9]+)*")
HOST = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.ufs\.sh")
URL_PATH = re.compile(r"/f/[A-Za-z0-9_-]{1,256}")
OFFLINE_IDS = {
    "interstellar", "arcane", "game-of-thrones",
    "spider-man-across-the-spider-verse", "breaking-bad",
    "attack-on-titan", "the-odyssey",
}


def check(condition: bool, reason: str) -> None:
    if not condition:
        raise ValueError(reason)


def unique_object(pairs: list[tuple[str, object]]) -> dict:
    out = {}
    for key, value in pairs:
        check(key not in out, f"Duplicate JSON key: {key}")
        out[key] = value
    return out


def read_json(path: Path) -> dict:
    check(path.stat().st_size <= 65_536, "JSON input exceeds 64 KiB")
    result = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=unique_object)
    check(isinstance(result, dict), "Expected a JSON object")
    return result


def accepted_url(value: object, host: str | None) -> bool:
    if not isinstance(value, str) or not host or not HOST.fullmatch(host):
        return False
    if not value.startswith("https://") or any(
        ord(c) < 33 or ord(c) > 126 for c in value
    ) or "?" in value or "#" in value:
        return False
    try:
        parts = urlsplit(value)
    except ValueError:
        return False
    return (parts.scheme == "https" and parts.netloc == host and
            URL_PATH.fullmatch(parts.path) is not None)


def validate_manifest(root: dict, host: str | None = None) -> dict:
    check(type(root.get("version")) is int and root["version"] == 1 and
          isinstance(root.get("assets"), list), "Expected version 1 with assets array")
    check(host is None or HOST.fullmatch(host) is not None, "Invalid UploadThing app host")
    rows: dict[tuple[str, str], dict] = {}
    for row in root["assets"]:
        check(isinstance(row, dict) and RECORD_FIELDS <= row.keys(), "Incomplete asset row")
        key, category, title = row["id"], row["category"], row["title"]
        check(isinstance(key, str) and len(key) <= 120 and ID.fullmatch(key) is not None,
              "Invalid asset ID")
        check(isinstance(category, str) and category in CATEGORIES, f"Unknown category: {key}")
        check(isinstance(title, str) and 1 <= len(title.strip()) <= 160 and
              not any(ord(c) < 32 for c in title), f"Invalid asset title: {key}")
        check((key, category) not in rows, f"Duplicate asset key: {key}/{category}")
        filename = f"{key}-{category}.webp"
        check(row["filename"] == filename, f"Unexpected filename: {key}/{category}")
        _, width, height = CATEGORIES[category]
        check(type(row["width"]) is int and type(row["height"]) is int and
              (row["width"], row["height"]) == (width, height),
              f"Unexpected declared dimensions: {filename}")
        check(type(row["sizeBytes"]) is int and 0 < row["sizeBytes"] <= 262_144,
              f"Invalid declared size: {filename}")
        if category == "preview":
            check(row["localPath"] == f"onboarding/{filename}" and row["remoteUrl"] is None,
                  f"Invalid preview location: {filename}")
        else:
            url = row["remoteUrl"]
            check(row["localPath"] is None and
                  (url is None or url == PLACEHOLDER or accepted_url(url, host)),
                  f"Invalid poster location: {filename}")
        rows[key, category] = row
    for cat, settings in CATEGORIES.items():
        check(sum(k[1] == cat for k in rows) == settings[0], f"Unexpected {cat} count")
    preview_ids = {key for key, cat in rows if cat == "preview"}
    check(preview_ids == OFFLINE_IDS, "Offline titles did not match the approved set")
    for key in preview_ids:
        check((key, "poster") in rows and rows[key, "poster"]["title"] == rows[key, "preview"]["title"],
              f"Unmatched preview poster: {key}")
    return rows


def validate_zip(path: Path, rows: dict, category: str) -> dict[str, bytes]:
    expected = {row["filename"]: row for (_, cat), row in rows.items() if cat == category}
    check(path.stat().st_size <= 8 * 1024 * 1024, "ZIP file exceeds 8 MiB")
    with ZipFile(path) as archive:
        prefix = ZIP_PREFIX[category]
        all_items = archive.infolist()
        check(len(all_items) <= len(expected) + 1, "Unexpected ZIP entries")
        dirs = [item for item in all_items if item.is_dir()]
        check(not dirs or len(dirs) == 1 and dirs[0].filename == prefix and
              dirs[0].file_size == 0 and stat.S_IFMT(dirs[0].external_attr >> 16)
              in (0, stat.S_IFDIR), "Unexpected ZIP folders")
        contents = [item for item in all_items if not item.is_dir()]
        names = {item.filename for item in contents}
        nested = names == {prefix + leaf for leaf in expected}
        check(len(contents) == len(expected) and
              (nested or (not dirs and names == set(expected))),
              f"{category} ZIP inventory differs from the manifest")
        output = {}
        for item in contents:
            name = item.filename[len(prefix):] if nested else item.filename
            row = expected[name]
            mode = stat.S_IFMT(item.external_attr >> 16)
            check(mode in (0, stat.S_IFREG) and item.file_size == row["sizeBytes"],
                  f"Invalid ZIP entry: {name}")
            payload = archive.read(item)
            with Image.open(io.BytesIO(payload), formats=["WEBP"]) as image:
                check(image.size == (row["width"], row["height"]) and
                      getattr(image, "n_frames", 1) == 1,
                      f"Unexpected image dimensions or animation: {name}")
                image.load()
            output[name] = payload
        return output


def apply_mapping(rows: dict, mapping: dict, host: str | None) -> None:
    posters = {r["filename"]: r for (key, category), r in rows.items() if category == "poster"}
    check(all(name in posters for name in mapping), "URL mapping contains an unknown poster filename")
    check(host is not None or not mapping, "--host is required when mapping URLs")
    for name, value in mapping.items():
        check(accepted_url(value, host), f"Invalid URL for {name}")
    for name, value in mapping.items():
        posters[name]["remoteUrl"] = value


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--manifest", required=True, type=Path)
    p.add_argument("--offline-zip", required=True, type=Path)
    p.add_argument("--remote-zip", type=Path, help="Verify source posters without staging them")
    p.add_argument("--mapping", type=Path, help="Private JSON object keyed by exact poster filename")
    p.add_argument("--host", help="Exact UploadThing host, e.g. your-app.ufs.sh")
    p.add_argument("--output", type=Path, help="New private overlay directory (must not exist)")
    a = p.parse_args()
    try:
        root = read_json(a.manifest)
        rows = validate_manifest(root, a.host)
        if a.mapping:
            apply_mapping(rows, read_json(a.mapping), a.host)
        if a.host:
            root["uploadThingHost"] = a.host
        else:
            root.pop("uploadThingHost", None)
        offline = validate_zip(a.offline_zip, rows, "preview")
        remote = validate_zip(a.remote_zip, rows, "poster") if a.remote_zip else None
        if a.output:
            # A fresh, private directory avoids ZIP path extraction, overwrites,
            # or a stale full-size poster leaking into a private preview APK.
            a.output.mkdir(mode=0o700)
            (a.output / "onboarding").mkdir(mode=0o700)
            for filename, payload in offline.items():
                (a.output / "onboarding" / filename).write_bytes(payload)
            (a.output / "artwork.json").write_text(
                json.dumps(root, ensure_ascii=False, separators=(",", ":")) + "\n",
                encoding="utf-8")
        print(f"Validated {len(rows)} manifest rows and {len(offline)} decoded previews"
              f" ({sum(map(len, offline.values())):,} bytes).")
        if remote is not None:
            print(f"Validated {len(remote)} decoded remote posters"
                  f" ({sum(map(len, remote.values())):,} bytes); not staged.")
        if a.output:
            print("Overlay payload (manifest plus previews): "
                  f"{(a.output / 'artwork.json').stat().st_size + sum(map(len, offline.values())):,} bytes.")
        unresolved = sorted(r["filename"] for (_, cat), r in rows.items()
                            if cat == "poster" and not accepted_url(r["remoteUrl"], a.host))
        print(f"Unresolved URLs ({len(unresolved)}): {', '.join(unresolved) or 'none'}")
        print("Network requests: 0.")
    except (OSError, ValueError, RuntimeError, BadZipFile) as error:
        p.exit(2, f"Artwork validation failed: {error}\n")


if __name__ == "__main__":
    main()
