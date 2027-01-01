"""Regenerate the debug launcher icons with black notes on the release rainbow."""

from __future__ import annotations

from pathlib import Path

from PIL import Image

RES = Path(__file__).resolve().parent / "app" / "src"
DENSITIES = ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")


def main() -> None:
    for density in DENSITIES:
        release = RES / "main" / "res" / f"mipmap-{density}"
        debug = RES / "debug" / "res" / f"mipmap-{density}"
        release_foreground = Image.open(release / "ic_launcher_foreground.webp").convert("RGBA")
        foreground = Image.new("RGBA", release_foreground.size, "black")
        foreground.putalpha(release_foreground.getchannel("A"))
        background_name = "ic_launcher_background.webp"
        background_path = release / background_name
        background = Image.open(background_path).convert("RGBA")
        (debug / background_name).write_bytes(background_path.read_bytes())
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
