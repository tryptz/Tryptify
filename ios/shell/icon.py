#!/usr/bin/env python3
"""The app's icon for iPhone, from the phone's own launcher icon.

Reads app/src/main/res/drawable/ic_launcher_foreground.xml and the background
colour, and writes an asset catalog with a 1024 pixel PNG and the launch
screen's black. Android shows the middle 72 of an adaptive icon's 108 units
and cuts its own shape; so does this, and iOS cuts the shape. The drawing is
upright bars and filled boxes, and that is all this can draw: anything else in
the drawable stops it, rather than coming out wrong.

  icon.py <out folder>        writes <out folder>/Assets.xcassets
"""
import json
import os
import re
import struct
import sys
import xml.etree.ElementTree as ET
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "../../app/src/main/res")
A = "{http://schemas.android.com/apk/res/android}"
SIZE = 1024
SEEN = 72 / 108


def fail(message):
    sys.exit("icon.py: " + message)


def colour(text):
    if not re.fullmatch(r"#[0-9A-Fa-f]{6}", text):
        fail("a colour written " + text)
    return tuple(int(text[i:i + 2], 16) for i in (1, 3, 5))


def polylines(data):
    """The path as lists of points: M, L, h, v, H, V and z."""
    tokens = re.findall(r"[A-Za-z]|-?\d+(?:\.\d+)?", data)
    lines, at, i, command = [], (0.0, 0.0), 0, None

    def number():
        nonlocal i
        i += 1
        return float(tokens[i - 1])

    while i < len(tokens):
        if tokens[i].isalpha():
            command = tokens[i]
            i += 1
            if command in "zZ":
                lines[-1].append(lines[-1][0])
                at = lines[-1][0]
                continue
        if command == "M":
            at = (number(), number())
            lines.append([at])
            command = "L"
            continue
        if command == "L":
            at = (number(), number())
        elif command in "hH":
            at = ((at[0] if command == "h" else 0) + number(), at[1])
        elif command in "vV":
            at = (at[0], (at[1] if command == "v" else 0) + number())
        else:
            fail("the path command " + command)
        lines[-1].append(at)
    return lines


def rectangles():
    """(left, top, right, bottom, colour) in the drawable's units, back to front."""
    values = ET.parse(os.path.join(RES, "values/ic_launcher_background.xml")).getroot()
    background = next(c.text for c in values if c.get("name") == "ic_launcher_background")
    vector = ET.parse(os.path.join(RES, "drawable/ic_launcher_foreground.xml")).getroot()
    side = float(vector.get(A + "viewportWidth"))
    if side != float(vector.get(A + "viewportHeight")):
        fail("the drawable is not square")
    boxes = [(0, 0, side, side, colour(background))]
    for path in vector:
        if path.tag != "path" or set(path.keys()) - {A + k for k in ("fillColor", "pathData", "strokeWidth", "strokeColor")}:
            fail(f"the drawable has a <{path.tag}> this cannot draw")
        for line in polylines(path.get(A + "pathData")):
            xs, ys = [p[0] for p in line], [p[1] for p in line]
            if len(line) == 5 and line[0] == line[4] and set(zip(xs, ys)) == {(x, y) for x in xs for y in ys}:
                boxes.append((min(xs), min(ys), max(xs), max(ys), colour(path.get(A + "fillColor"))))
            elif len(line) != 2:
                fail("a shape that is neither a box nor one line")
            if path.get(A + "strokeColor"):
                half = float(path.get(A + "strokeWidth")) / 2
                for (x0, y0), (x1, y1) in zip(line, line[1:]):
                    if x0 == x1:
                        box = (x0 - half, min(y0, y1), x0 + half, max(y0, y1))
                    elif y0 == y1:
                        box = (min(x0, x1), y0 - half, max(x0, x1), y0 + half)
                    else:
                        fail("a slanted line")
                    boxes.append(box + (colour(path.get(A + "strokeColor")),))
    return side, boxes


def png():
    side, boxes = rectangles()
    start, scale = side * (1 - SEEN) / 2, SIZE / (side * SEEN)

    def cover(low, high):
        """How much of each pixel the span covers, 0 to 1: its edges are smooth."""
        low, high = (low - start) * scale, (high - start) * scale
        return [max(0.0, min(high, p + 1) - max(low, p)) for p in range(SIZE)]

    spans = [(cover(l, r), cover(t, b), c) for l, t, r, b, c in boxes]
    rows, last = [], None
    for y in range(SIZE):
        key = tuple(s[1][y] for s in spans)
        if last and last[0] == key:
            rows.append(last[1])
            continue
        row = bytearray(b"\0")
        for x in range(SIZE):
            pixel = [0.0, 0.0, 0.0]
            for across, down, c in spans:
                a = across[x] * down[y]
                if a:
                    pixel = [p + (v - p) * a for p, v in zip(pixel, c)]
            row += bytes(round(p) for p in pixel)
        last = (key, bytes(row))
        rows.append(last[1])

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    # No alpha: Apple refuses an icon that has it.
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 2, 0, 0, 0))
            + chunk(b"sRGB", b"\0") + chunk(b"IDAT", zlib.compress(b"".join(rows), 9)) + chunk(b"IEND", b""))


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__.strip())
    catalog = os.path.join(sys.argv[1], "Assets.xcassets")
    info = {"author": "xcode", "version": 1}

    def write(path, content):
        path = os.path.join(catalog, path)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(content if isinstance(content, bytes) else json.dumps(content, indent=2).encode())

    write("Contents.json", {"info": info})
    write("AppIcon.appiconset/icon.png", png())
    write("AppIcon.appiconset/Contents.json",
          {"images": [{"filename": "icon.png", "idiom": "universal", "platform": "ios", "size": "1024x1024"}], "info": info})
    black = {"color-space": "srgb", "components": {"red": "0.000", "green": "0.000", "blue": "0.000", "alpha": "1.000"}}
    write("LaunchBackground.colorset/Contents.json", {"colors": [{"idiom": "universal", "color": black}], "info": info})


if __name__ == "__main__":
    main()
