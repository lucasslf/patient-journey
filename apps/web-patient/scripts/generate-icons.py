#!/usr/bin/env python3
"""Generate PWA PNG icons from the mark in public/icons/icon.svg.

Requires Pillow. The SVG is intentionally simple (rounded square, ring,
timeline line, center dot), so this redraws the same geometry at 4x and
downsamples for clean edges instead of adding an SVG rasterizer dependency.
Maskable icons use a full-bleed background and keep the mark inside the
central safe zone.
"""

from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "public" / "icons"
GREEN = (20, 83, 45, 255)
WHITE = (255, 255, 255, 255)
SCALE = 4


def draw_icon(size: int, maskable: bool = False) -> Image.Image:
    canvas = size * SCALE
    image = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    if maskable:
        draw.rectangle((0, 0, canvas, canvas), fill=GREEN)
        inset = canvas * 0.10
    else:
        inset = 0
        radius = canvas * 96 / 512
        draw.rounded_rectangle((0, 0, canvas - 1, canvas - 1), radius=radius, fill=GREEN)

    # Original 512 viewBox geometry, mapped into the (possibly inset) box.
    box = canvas - 2 * inset

    def x(value: float) -> float:
        return inset + box * value / 512

    def y(value: float) -> float:
        return inset + box * value / 512

    stroke = max(1, round(box * 24 / 512))
    draw.ellipse(
        (x(136), y(136), x(376), y(376)),
        outline=WHITE,
        width=stroke,
    )
    draw.line((x(136), y(256), x(376), y(256)), fill=WHITE, width=stroke)
    # Round line caps.
    cap = stroke / 2
    for cx in (x(136), x(376)):
        draw.ellipse((cx - cap, y(256) - cap, cx + cap, y(256) + cap), fill=WHITE)
    draw.ellipse((x(232), y(232), x(280), y(280)), fill=WHITE)
    return image.resize((size, size), Image.Resampling.LANCZOS)


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    draw_icon(192).save(OUT / "icon-192.png")
    draw_icon(512).save(OUT / "icon-512.png")
    draw_icon(512, maskable=True).save(OUT / "icon-maskable-512.png")


if __name__ == "__main__":
    main()
