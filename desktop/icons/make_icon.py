#!/usr/bin/env python3
"""The app's icon for Windows: icons/tryptify.ico (the installer, the
program, the taskbar) and src/main/resources/desktop/icon.png (the window).

Drawn from the launcher icon's own numbers
(app/src/main/res/drawable/ic_launcher_foreground.xml): five white bars on
black, on the inner 72 of its 108 units, which is what a launcher shows.
Change the icon there and here together, then run this (needs Pillow):

    python3 desktop/icons/make_icon.py
"""
import os
from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
S = 1024
BARS = [(34, 36, 72), (44, 30, 78), (54, 26, 82), (64, 30, 78), (74, 36, 72)]  # x, top, bottom
STROKE = 4


def render(size):
    big = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(big)
    d.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.22), fill=(0, 0, 0, 255))
    u = S / 72.0
    w = STROKE * u
    for x, y0, y1 in BARS:
        cx = (x - 18) * u
        d.rounded_rectangle([cx - w / 2, (y0 - 18) * u, cx + w / 2, (y1 - 18) * u], radius=w / 2, fill=(255, 255, 255, 255))
    return big.resize((size, size), Image.LANCZOS)


def main():
    png = os.path.join(HERE, "..", "src", "main", "resources", "desktop", "icon.png")
    os.makedirs(os.path.dirname(png), exist_ok=True)
    render(256).save(png)
    sizes = [16, 20, 24, 32, 40, 48, 64, 128, 256]
    render(256).save(os.path.join(HERE, "tryptify.ico"), format="ICO", sizes=[(s, s) for s in sizes])
    print("wrote tryptify.ico and icon.png")


main()
