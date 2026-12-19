"""Generate native UI tokens from the desktop palette without changing desktop CSS."""
from pathlib import Path
import re
import sys

root = Path(__file__).resolve().parents[2]
css = (root / "ui/css/tokens.css").read_text()
out = root / "android/app/src/main/java/io/github/devayesh/popcorn/PopcornTokens.kt"
names = "velvet curtain seat butter kernel smoke dim marquee success danger".split()
blocks = css.split("/* ─────────")
dark = blocks[1]
light = blocks[2]
art = re.findall(r"--art(\d+)-([abc]): #([A-Fa-f0-9]{6});", css)


def colors(block):
    result = []
    for name in names:
        match = re.search(rf"--c-{name}: (\d+) (\d+) (\d+);", block)
        result.append("0xFF" + "".join(f"{int(c):02X}" for c in match.groups()) + ".toInt()")
    return result


code = ["// Generated from ui/css/tokens.css by android/tools/sync_popcorn_theme.py.",
        "package io.github.devayesh.popcorn", "", "internal object PopcornTokens {"]
for name, block in [("dark", dark), ("light", light)]:
    code.append(f"    val {name} = Palette(")
    code += [f"        {key} = {color}," for key, color in zip(names, colors(block))]
    code.append("    )")
code.append("    val art = arrayOf(")
for n in range(1, 13):
    values = [f"0xFF{next(value for idx, channel, value in art if int(idx) == n and channel == c)}.toInt()" for c in "abc"]
    code.append("        intArrayOf(" + ", ".join(values) + "),")
code.extend(["    )", "}", ""])
rendered = "\n".join(code)
if "--check" in sys.argv:
    sys.exit(0 if out.read_text() == rendered else "Desktop and Android palettes have diverged; regenerate PopcornTokens.kt.")
out.write_text(rendered)
