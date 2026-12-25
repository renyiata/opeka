#!/usr/bin/env python3
"""Makes the app icon from opeka.svg, which stays as it was drawn. Needs rsvg-convert and ImageMagick.

The themed icon, ic_launcher_monochrome.xml, is drawn by hand.
"""

import re
import subprocess
from pathlib import Path

HERE = Path(__file__).parent
RES = HERE.parents[1] / "app/mobile/src/main/res"
ADAPTIVE = 'width="1024" height="1024" viewBox="-45 -45 270 270"'  # The full 108 dp
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}

drawing = (HERE / "opeka.svg").read_text()


def render(svg: str, pixels: int, target: Path) -> None:
    subprocess.run(["rsvg-convert", "-w", str(pixels), "-h", str(pixels), "-o", target], input=svg.encode(), check=True)


def layer(name: str) -> str:
    other = {"background": "foreground", "foreground": "background"}[name]
    alone, removed = re.subn(rf'  <g id="{other}".*?</g>\n', "", drawing, flags=re.DOTALL)
    full, resized = re.subn(r'width="1024" height="1024" viewBox="0 0 180 180"', ADAPTIVE, alone)
    assert removed == resized == 1
    return full


for name in ("background", "foreground"):
    for density, scale in DENSITIES.items():
        folder = RES / f"mipmap-{density}"
        folder.mkdir(exist_ok=True)
        render(layer(name), round(108 * scale), folder / f"ic_launcher_{name}.png")

# For app stores and iOS: opaque, with square corners.
store = HERE / "opeka-1024.png"
render(drawing, 1024, store)
subprocess.run(["magick", store, "-alpha", "off", "-strip", f"PNG24:{store}"], check=True)
