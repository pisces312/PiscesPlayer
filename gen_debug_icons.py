"""Regenerate the debug launcher icons from the release icon's transparent foreground."""

from __future__ import annotations

import argparse
from colorsys import hsv_to_rgb
from pathlib import Path

from PIL import Image

RES = Path(__file__).resolve().parent / "app" / "src"
COLORWAYS = {
    "amber": (122, 45, 10),
    "violet": (98, 68, 166),
    "coral": (148, 43, 59),
}
DENSITIES = ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--colorway", choices=sorted(COLORWAYS), default="amber")
    parser.add_argument("--subject-hue", type=int, default=325)
    args = parser.parse_args()
    if not 0 <= args.subject_hue < 360:
        parser.error("--subject-hue must be in [0, 360)")
    subject = tuple(round(channel * 255) for channel in hsv_to_rgb(args.subject_hue / 360, 0.23, 1.0))

    for density in DENSITIES:
        release = RES / "main" / "res" / f"mipmap-{density}"
        debug = RES / "debug" / "res" / f"mipmap-{density}"
        release_foreground = Image.open(release / "ic_launcher_foreground.webp").convert("RGBA")
        foreground = Image.new("RGBA", release_foreground.size, subject)
        foreground.putalpha(release_foreground.getchannel("A"))
        background = Image.new("RGBA", foreground.size, COLORWAYS[args.colorway])
        background.convert("RGB").save(debug / "ic_launcher_background.webp", lossless=True)
        foreground.save(debug / "ic_launcher_foreground.webp", lossless=True)

        full = Image.alpha_composite(background, foreground)
        margin = full.width // 6
        visible = full.crop((margin, margin, full.width - margin, full.height - margin))
        for name in ("ic_launcher", "ic_launcher_round"):
            mask = Image.open(release / f"{name}.webp").convert("RGBA").getchannel("A")
            icon = visible.resize(mask.size, Image.Resampling.LANCZOS)
            icon.putalpha(mask)
            icon.save(debug / f"{name}.webp", lossless=True)
        print(f"{density}: debug launcher icons generated")


if __name__ == "__main__":
    main()
