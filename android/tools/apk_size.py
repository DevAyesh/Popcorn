#!/usr/bin/env python3
"""Report real APK bytes and compressed ZIP section sizes; never infer download size."""
import argparse
import json
from pathlib import Path
import re
from zipfile import ZipFile


def describe(filename):
    path = Path(filename)
    entries = {}
    with ZipFile(path) as apk:
        for item in apk.infolist():
            name = item.filename
            if name == "assets/artwork.json" or name.startswith("assets/onboarding/"):
                raise ValueError("Public APK includes a private artwork overlay")
            if item.is_dir():
                continue
            if re.fullmatch(r"classes(?:[0-9]+)?\.dex", name):
                section = "dex"
            elif name == "resources.arsc":
                section = "resource_table"
            elif name.startswith(("res/", "lib/", "assets/")):
                section = name.split("/", 1)[0]
            else:
                section = "other"
            entries[section] = entries.get(section, 0) + item.compress_size
    return {"apk_bytes": path.stat().st_size, "compressed_entry_bytes": dict(sorted(entries.items()))}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("baseline-debug", "candidate-debug", "baseline-release", "candidate-release"):
        parser.add_argument(f"--{name}", required=True)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args()
    result = {}
    for variant in ("debug", "release"):
        baseline = describe(getattr(args, f"baseline_{variant}"))
        candidate = describe(getattr(args, f"candidate_{variant}"))
        result[variant] = {
            "baseline": baseline,
            "candidate": candidate,
            "delta_bytes": candidate["apk_bytes"] - baseline["apk_bytes"],
        }
    args.out.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(args.out.read_text(encoding="utf-8"), end="")


if __name__ == "__main__":
    main()
