#!/usr/bin/env python3
"""Compiles the 3D spectrogram's shader with Skia and draws a frame with it.

The cover's 3D spectrogram (a sheet of water) lights its mesh with an AGSL shader
(SPECTROGRAM_3D_SHADER in ui/player/Spectrogram3D.kt). A phone that refuses
the shader says nothing: the view falls back to lighting the mesh's points.
Skia's runtime-effect compiler is what Android runs AGSL through, so this
compiles the source as it stands in the Kotlin, then draws a made-up
landscape the way the app does (drawVertices with texture coordinates, the
shader as the paint's shader, the heights as two 8-bit alpha textures) and
checks the picture has the water's colour, foam and the tops' colour in it.

It draws the landscape straight, then bent (Bend) a quarter and a half record
round, as the app builds the bent mesh (Spectrogram3DScene.Fan): each row a
groove round the label at the front, the inner edge's cut face, and the
triangles that face away from the camera left out.

Needs skia-python and numpy. Run after changing the shader:

    python3 tools/spectrogram_3d/check.py [out.png]
"""
import math, os, re, sys
import numpy as np
import skia

HERE = os.path.dirname(os.path.abspath(__file__))
KT = os.path.join(HERE, '../../shared/src/main/kotlin/tf/monochrome/android/ui/player/Spectrogram3D.kt')
src = re.search(r'internal const val SPECTROGRAM_3D_SHADER = """\n(.*?)"""', open(KT).read(), re.S).group(1)
# A phone's compiler is stricter than this one. On 2026-11-26 a phone refused
# the shader for "value is out of range for type 'half': 65535": a child's
# sample is a half, a literal beside it is typed as one, and this Skia let
# it pass. So, comments aside: no literal a half cannot hold, and every
# sample goes into a float before anything is done with it.
code = re.sub(r'//[^\n]*', '', src)
for number in re.findall(r'(?<![\w.])\d+(?:\.\d+)?', code):
    assert float(number) < 32768, f'a literal a half cannot hold: {number}'
for line in code.splitlines():
    if '.eval(' in line:
        assert re.fullmatch(r'\s*float \w+ = u\w+\.eval\(\w+\)\.a;', line), \
            f'a sample used before it is a float: {line.strip()}'
effect = skia.RuntimeEffect.MakeForShader(src)  # raises with the compiler's message

W, H = 720, 288
COLS, ROWS = 256, 97
# A made-up landscape: a flat floor, three bars along time, one wall across pitch.
j, k = np.mgrid[0:ROWS, 0:COLS]
h = np.zeros((ROWS, COLS))
for row, level in ((12, 1.0), (34, 0.7), (60, 0.5)):
    h = np.maximum(h, level * np.exp(-0.5 * ((j - row) / 3.0) ** 2) * (k > 40))
h = np.maximum(h, 0.85 * np.exp(-0.5 * ((k - 150) / 4.0) ** 2))
q = np.round(np.clip(h, 0, 1) * 65535).astype(np.uint32)
hi = (q >> 8).astype(np.uint8)
lo = (q & 255).astype(np.uint8)

# The app's camera (Spectrogram3DScene.Camera.of) at 18 degrees, and its grid.
angle, distance, target = math.radians(18), 1.6, 0.5
sin_a, cos_a = math.sin(angle), math.cos(angle)
cam_y, cam_z = distance * sin_a, target - distance * cos_a
py = lambda y, z: ((y - cam_y) * cos_a + (z - cam_z) * sin_a) / (-(y - cam_y) * sin_a + (z - cam_z) * cos_a)
scale = H * (0.985 - 0.16) / (py(0, 1) - py(0, 0))
origin_y = H * 0.985 + py(0, 0) * scale
front_half = (W / 2 * (distance - target * cos_a)) / scale
dx, dz, lift = 2 * front_half / 128, 1.0 / (ROWS - 1), 0.045

def project(x, y, z):
    qy, qz = y - cam_y, z - cam_z
    cz = max(-qy * sin_a + qz * cos_a, 0.05)
    return W / 2 + x / cz * scale, origin_y - (qy * cos_a + qz * sin_a) / cz * scale

right = front_half * 1.9
mesh_cols, mesh_rows = 120, 49

def fan_for(bend_deg):
    # Spectrogram3DScene.fanFor: the angle spans the whole field.
    if bend_deg <= 0:
        return 0.0, 1.0, 0.0
    b = math.radians(min(bend_deg, 180))
    k = b / (2 * right)
    a = 1 / k
    shift = a * (1 - math.cos(b / 2))
    depth = 1 + shift
    wide = (a + 1) * math.sin(b / 2)
    fits = min(0.95 * front_half * depth / wide, 1.0)
    t = b / math.pi
    return k, (1 + (fits - 1) * t * t) / depth, shift

def place(x, y, z, fan):
    # Spectrogram3DScene.Fan.place
    k, s, shift = fan
    if k == 0:
        return x, y, z
    a = 1 / k
    r = a + z
    th = x * k
    return s * r * math.sin(th), s * y, s * (r * math.cos(th) - a + shift)

# A palette (Spectrogram3DSettings.colors): none for the album's colours,
# or the shader's nine colours quiet to loud, as SpectrogramColors.ramp makes
# them from Heat's stops.
HEAT = [0x000000, 0x2A0A5E, 0x8B1A8F, 0xE0302A, 0xFF8C1A, 0xFFE34D, 0xFFFFFF]

def ramp9(stops):
    out = []
    for i in range(9):
        x = i / 8 * (len(stops) - 1)
        j = min(int(x), len(stops) - 2)
        f = x - j
        a = [((stops[j] >> s) & 255) / 255 for s in (16, 8, 0)]
        b = [((stops[j + 1] >> s) & 255) / 255 for s in (16, 8, 0)]
        out.append([a[c] + (b[c] - a[c]) * f for c in range(3)])
    return out

palette = None

def ramp_at(ramp, t):
    x = t * 8
    j = min(int(x), 7)
    f = x - j
    return [ramp[j][c] + (ramp[j + 1][c] - ramp[j][c]) * f for c in range(3)]

def draw(bend_deg, out):
    fan = fan_for(bend_deg)
    k = fan[0]
    pos, tex, idx = [], [], []
    for c in range(mesh_cols):
        for m in range(mesh_rows):
            row = m * 2
            col = c * 2
            x = right - col * dx
            pos.append(skia.Point(*project(*place(x, h[row, col] * lift, row * dz, fan))))
            tex.append(skia.Point(col + 0.5, row + 0.5))
    def faces(a, b, c):
        pa, pb, pc = pos[a], pos[b], pos[c]
        return (pb.fX - pa.fX) * (pc.fY - pa.fY) - (pc.fX - pa.fX) * (pb.fY - pa.fY) <= 0
    culled = 0
    for m in range(mesh_rows - 2, -1, -1):
        for c in range(mesh_cols - 1):
            a, b = c * mesh_rows + m, (c + 1) * mesh_rows + m
            for tri in ((a + 1, b + 1, a), (b + 1, b, a)):
                if k == 0 or faces(*tri):
                    idx += list(tri)
                else:
                    culled += 1
    if k:
        # The inner edge's cut face (Spectrogram3DScene.FAN_WALL_DEPTH).
        n = len(pos)
        for c in range(mesh_cols):
            front = c * mesh_rows
            pos.append(pos[front]); tex.append(skia.Point(c * 2 + 0.5, 0.5))
            pos.append(skia.Point(*project(*place(right - c * 2 * dx, -0.12, 0, fan))))
            tex.append(skia.Point(c * 2 + 0.5, 0.5 - 6))
        for c in range(mesh_cols - 1):
            a2, b2 = n + c * 2, n + (c + 1) * 2
            for tri in ((a2, b2, a2 + 1), (b2, b2 + 1, a2 + 1)):
                if faces(*tri):
                    idx += list(tri)
    return shade(pos, tex, idx, fan, out), culled

def shade(pos, tex, idx, fan, out):
  builder = skia.RuntimeShaderBuilder(effect)
  sampling = skia.SamplingOptions(skia.FilterMode.kLinear)
  for name, arr in (('uHi', hi), ('uLo', lo)):
    image = skia.Image.fromarray(np.ascontiguousarray(arr), colorType=skia.kAlpha_8_ColorType)
    builder.setChild(name, image.makeShader(skia.TileMode.kRepeat, skia.TileMode.kClamp, sampling))
  for name, value in dict(
    uGrid=[dx, dz, lift], uFan=list(fan), uOrigin=[0.5, right], uCam=[cam_y, cam_z, scale], uTilt=[sin_a, cos_a],
    # With a palette the floor and the tops are its own, a third of the way up
    # and near its loud end (SpectrogramPalette.RAMP_FLOOR_AT, RAMP_GLOW_AT).
    uBase=ramp_at(palette, 0.35) if palette else [0.29, 0.30, 0.88],
    uGlow=ramp_at(palette, 0.8) if palette else [1.0, 0.2, 0.3],
    uLook=[0.6, 0.7, 0.55, ROWS - 1.0],
    # The ripples: the place and full strength; two layers of noise, each its
    # cells per column and per row, the cells in its period and its height;
    # and how far each has drifted.
    # ... the steps of the walk that finds the shadows and their strength;
    uWater=[300.5, 12.0, 1.0, 0.85],
    uRipA=[102 / 4096, dz / 0.034, 102.0, 0.2 * 0.034], uRipB=[232 / 4096, dz / 0.015, 232.0, 0.16 * 0.015],
    uRipOff=[3.2, 1.7, 40.5, 9.1],
    # The sun, and the lyric lamp: its place, how much it is on, its colour and half width.
    uSun=[-0.585, 0.375, 0.719], uLamp=[0.2, 0.24, 1.12, 0.0], uLampCol=[1.0, 0.9, 0.75, 0.25],
    uRampOn=[1.0 if palette else 0.0],
    **{f'uRamp{i}': (palette[i] if palette else [0.0, 0.0, 0.0]) for i in range(9)},
  ).items():
    builder.setUniform(name, float(value[0]) if len(value) == 1 else [float(v) for v in value])
  paint = skia.Paint()
  paint.setShader(builder.makeShader())
  surface = skia.Surface(W, H)
  canvas = surface.getCanvas()
  canvas.clear(skia.Color(20, 14, 40))
  canvas.drawVertices(skia.Vertices(skia.Vertices.kTriangles_VertexMode, pos, tex, None, idx), paint, skia.BlendMode.kModulate)
  image = surface.makeImageSnapshot()
  image.save(out, skia.kPNG)
  rgb = image.toarray(colorType=skia.kRGBA_8888_ColorType)[..., :3].reshape(-1, 3).astype(int)
  total = len(rgb)
  blue = np.sum((rgb[:, 2] > 70) & (rgb[:, 2] > rgb[:, 0] + 25) & (rgb[:, 2] > rgb[:, 1] + 10)) / total
  white = np.sum(rgb.min(axis=1) > 200) / total
  red = np.sum((rgb[:, 0] > 120) & (rgb[:, 0] > rgb[:, 2] + 40)) / total
  return blue, white, red

out = sys.argv[1] if len(sys.argv) > 1 else 'spectrogram_3d.png'
(blue, white, red), _ = draw(0, out)
print(f'compiled; drew {out}: water {blue:.0%}, foam {white:.1%}, tops {red:.1%}')
assert blue > 0.15, 'no water in the album colour'
assert white > 0.005, 'no foam'
assert red > 0.001, 'no tops in the second colour'
stem, ext = os.path.splitext(out)
for bend in (90, 180):
    bout = f'{stem}_bend{bend}{ext}'
    (blue, white, red), culled = draw(bend, bout)
    print(f'bent {bend} degrees, drew {bout}: water {blue:.0%}, foam {white:.1%}, {culled} triangles faced away')
    assert blue > 0.08, f'no water bent {bend} degrees'

# With a palette the water runs through it: Heat has no album blue in it, and
# its loud end (orange to yellow) shows on the tops.
palette = ramp9(HEAT)
pout = f'{stem}_heat{ext}'
(blue, white, red), _ = draw(0, pout)
image = skia.Image.open(pout).toarray(colorType=skia.kRGBA_8888_ColorType)[..., :3].reshape(-1, 3).astype(int)
warm = np.sum((image[:, 0] > 180) & (image[:, 1] > 90) & (image[:, 2] < image[:, 1])) / len(image)
print(f'Heat palette, drew {pout}: album blue {blue:.1%}, warm tops {warm:.1%}')
assert blue < 0.02, 'the album colour still shows under a palette'
assert warm > 0.003, 'no warm tops under Heat'
print('ok')
