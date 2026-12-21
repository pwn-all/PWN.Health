#!/usr/bin/env python3
"""Checks the map's AGSL shaders off the device, with Skia's own SkSL compiler (pip install skia-python numpy).

1. Every *_SHADER in MapDots.kt and WorldRelief.kt must compile.
2. The ground shader's ray march, run on Skia's CPU raster in float over a synthetic scene — rolling
   relief, a walk's grid with a narrow ridge and a ramp, the climb raised — is compared pixel by pixel
   with a brute-force march of the same heights: the share of pixels whose hit lies beyond the true
   first crossing (a hill or a hump stepped over) must stay small.

    python3 tools/check-ground-shader.py [pitch in degrees, default 20]
"""

import math
import pathlib
import re
import sys

import numpy as np
import skia

ROOT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/java/com/pwnall/health"
src = (ROOT / "MapDots.kt").read_text()
PITCH = float(sys.argv[1]) if len(sys.argv) > 1 else 20.0


def compiles(sksl):
    try:
        return skia.RuntimeEffect.MakeForShader(sksl) is not None
    except Exception as error:  # Skia raises with the compiler's message
        print(error)
        return False


for file in ("MapDots.kt", "WorldRelief.kt"):
    text = (ROOT / file).read_text()
    for name in re.findall(r'private const val (\w+_SHADER) = """', text):
        sksl = text.split(f'private const val {name} = """', 1)[1].split('"""', 1)[0]
        assert compiles(sksl), f"{file} {name} does not compile"
        print(f"{name}: compiles")
body = src.split('private const val GROUND_SHADER = """', 1)[1].split('"""', 1)[0]
cut = body.index("    float2 g = eye + t * wxy;")
probe = body[:cut] + "    float2 g = eye + t * wxy;\n    return half4(t, g.x, g.y, 1.0);\n}\n"
effect = skia.RuntimeEffect.MakeForShader(probe)

W, H = 270, 600            # a quarter of a 1080 x 2400 screen, every 4th pixel's worth of view
SCALE = 4.0
SW, SH = W * SCALE, H * SCALE
distance = 2 * max(SW, SH)
middle = (SW / 2, SH * 0.5)
heading = 0.0
sinH, cosH = math.sin(math.radians(heading)), math.cos(math.radians(heading))
sinT, cosT = math.cos(math.radians(PITCH)), math.sin(math.radians(PITCH))
metrePx = 1.6

# Relief: 96 x 96 texels, 60 px each, rolling hills 0..400 m.
RN, RT = 96, 60.0
ry, rx = np.mgrid[0:RN, 0:RN]
relief = 200 + 120 * np.sin(rx / 7.0) * np.cos(ry / 9.0) + 80 * np.sin((rx + ry) / 5.0)
rlow, rspan = float(relief.min()), float(relief.max() - relief.min())
rorigin = (-RN * RT / 2, -RN * RT / 2)

# The walk's grid: 200 x 200 texels, 6 px each, ahead of the camera; a narrow ridge (hump) and a ramp.
DN, DT = 200, 6.0
dorigin = (-DN * DT / 2, -DN * DT - 200.0)
dy, dx = np.mgrid[0:DN, 0:DN]
offset = 18 * np.exp(-((dy - 120) / 1.6) ** 2) * (np.abs(dx - 100) < 80)
climb = (dy - 100) * 0.08 * (np.abs(dx - 100) < 80)
for grid in (offset, climb):
    grid[0, :] = grid[-1, :] = grid[:, 0] = grid[:, -1] = 0
gain = 6.0


def pack(grid):
    low = min(float(grid.min()), 0.0)
    span = max(float(grid.max()) - low, 0.01)
    steps = np.rint((grid - low) / span * 65535).astype(np.int64)
    img = np.zeros(grid.shape + (4,), np.uint8)
    img[..., 0] = steps >> 8
    img[..., 1] = steps & 255
    img[..., 3] = 255
    return img, low, span, low + steps / 65535 * span


def child(img):
    image = skia.Image.fromarray(np.ascontiguousarray(img), colorType=skia.kRGBA_8888_ColorType,
                                 alphaType=skia.kUnpremul_AlphaType)
    return image.makeShader(skia.TileMode.kClamp, skia.TileMode.kClamp, skia.SamplingOptions(skia.FilterMode.kLinear))


rimg, rlow, rspan, rq = pack(relief)
oimg, olow, ospan, oq = pack(offset)
cimg, clow, cspan, cq = pack(climb)


def bilinear(grid, u, v):
    """Texel centres at integers, clamped to the edge: the GPU's linear filter."""
    u = np.clip(u, 0, grid.shape[1] - 1)
    v = np.clip(v, 0, grid.shape[0] - 1)
    c0 = np.floor(u).astype(int)
    r0 = np.floor(v).astype(int)
    c1 = np.minimum(c0 + 1, grid.shape[1] - 1)
    r1 = np.minimum(r0 + 1, grid.shape[0] - 1)
    a = u - c0
    b = v - r0
    top = grid[r0, c0] * (1 - a) + grid[r0, c1] * a
    bottom = grid[r1, c0] * (1 - a) + grid[r1, c1] * a
    return top * (1 - b) + bottom * b


def height_m(gx, gy):
    r = bilinear(rq, (gx - rorigin[0]) / RT - 0.5, (gy - rorigin[1]) / RT - 0.5)
    o = bilinear(oq, (gx - dorigin[0]) / DT - 0.5, (gy - dorigin[1]) / DT - 0.5)
    c = bilinear(cq, (gx - dorigin[0]) / DT - 0.5, (gy - dorigin[1]) / DT - 0.5)
    return r + o + (gain - 1) * c


base = float(height_m(np.array(0.0), np.array(0.0)))

b = skia.RuntimeShaderBuilder(effect)
uniforms = {
    "view": [middle[0], middle[1], distance, 0], "look": [sinH, cosH, sinT, cosT],
    "spacing": 10.0, "levelShift": 0.0, "anchor": [0, 0], "groundMap": [1, 0, 0, 0],
    "reliefMap": [1 / RT, 1 / RT, -rorigin[0] / RT, -rorigin[1] / RT],
    "heights": [rlow, rspan, base, metrePx],
    "detailMap": [1 / DT, 1 / DT, -dorigin[0] / DT, -dorigin[1] / DT],
    "detailRange": [olow, ospan, 1, 1], "climbRange": [clow, cspan, gain - 1, 0],
    "detailBox": [dorigin[0], dorigin[1], dorigin[0] + DN * DT, dorigin[1] + DN * DT],
    "fog": [1e6, 2e6], "hasRelief": 1.0,
}
for name, value in uniforms.items():
    b.setUniform(name, value)
for name in ("paper", "landFlat", "landInk", "waterDot", "forestDot", "townDot", "iceDot", "saltDot"):
    b.setUniform(name, [0.0, 0.0, 0.0, 1.0])
for name in ("landInkShare", "sizeAt", "lumAt", "sizeGain"):
    b.setUniform(name, 0.0)
blank = np.zeros((1, 1, 4), np.uint8)
for name, img in (("classes", blank), ("tints", blank), ("relief", rimg), ("detail", oimg), ("climb", cimg)):
    b.setChild(name, child(img))
shader = b.makeShader(skia.Matrix.Scale(1 / SCALE, 1 / SCALE))
surface = skia.Surface.MakeRaster(skia.ImageInfo.Make(W, H, skia.kRGBA_F32_ColorType, skia.kUnpremul_AlphaType))
paint = skia.Paint()
paint.setShader(shader)
paint.setBlendMode(skia.BlendMode.kSrc)
surface.getCanvas().drawPaint(paint)
out = surface.makeImageSnapshot().toarray(colorType=skia.kRGBA_F32_ColorType, alphaType=skia.kUnpremul_AlphaType)

# The same rays on the CPU, marched finely: the first crossing of the CPU's ground.
py, px = np.mgrid[0:H, 0:W]
px = (px + 0.5) * SCALE
py = (py + 0.5) * SCALE
u = (px - middle[0]) / distance
v = (py - middle[1]) / distance
wz = -cosT - v * sinT
ahead = np.array([sinH, -cosH])
right = np.array([cosH, sinH])
forward = sinT - v * cosT
wx = forward * ahead[0] + u * right[0]
wy = forward * ahead[1] + u * right[1]
eye = -distance * sinT * ahead
eyeZ = distance * cosT
sky = wz > -0.01
top = (rlow + rspan + ospan + olow + (gain - 1) * (clow + cspan) - base) * metrePx
bottom = (rlow + olow + (gain - 1) * clow - base) * metrePx
t0 = np.maximum((top - eyeZ) / wz, 0)
t1 = np.maximum((bottom - eyeZ) / wz, t0)
N = 3000
best = np.full(px.shape, np.nan)
prev_t = t0.copy()
prev_gap = eyeZ + t0 * wz - (height_m(eye[0] + t0 * wx, eye[1] + t0 * wy) - base) * metrePx
found = np.zeros(px.shape, bool)
for i in range(1, N + 1):
    t = t0 + (t1 - t0) * i / N
    gap = eyeZ + t * wz - (height_m(eye[0] + t * wx, eye[1] + t * wy) - base) * metrePx
    hit = (~found) & (gap <= 0)
    share = prev_gap / np.where(prev_gap - gap == 0, 1, prev_gap - gap)
    best[hit] = (prev_t + (t - prev_t) * share)[hit]
    found |= hit
    prev_t, prev_gap = t, gap
best[~found] = t1[~found]

ok = ~sky
ground_len = np.hypot(wx, wy)
err_px = np.abs(out[..., 0] - best) * ground_len
over_walk = ok & (np.abs(out[..., 1] - (dorigin[0] + DN * DT / 2)) < DN * DT / 2) & (out[..., 2] > dorigin[1]) & (out[..., 2] < dorigin[1] + DN * DT)
for label, mask in (("all ground", ok), ("over the walk's grid", over_walk)):
    e = err_px[mask]
    print(f"{label}: {mask.sum()} px; ground error px p50 {np.median(e):.2f} p99 {np.percentile(e, 99):.2f} "
          f"max {e.max():.1f}; >20 px: {(e > 20).sum()}")
# Where the shader's hit lies beyond the true first crossing it has stepped over something.
missed = ok & (out[..., 0] - best > 0) & (err_px > 20)
print("stepped over (hit beyond the first crossing by > 20 ground px):", int(missed.sum()))
inside_box = (out[..., 1] > dorigin[0]) & (out[..., 1] < dorigin[0] + DN * DT) & (out[..., 2] > dorigin[1]) & (out[..., 2] < dorigin[1] + DN * DT)
true_in_box = ok & (np.abs(eye[0] + best * wx - (dorigin[0] + DN * DT / 2)) < DN * DT / 2) & (eye[1] + best * wy > dorigin[1]) & (eye[1] + best * wy < dorigin[1] + DN * DT)
print("misses whose true first crossing is on the walk's grid:", int((missed & true_in_box).sum()), "elsewhere:", int((missed & ~true_in_box).sum()))
# Screen rows: how many screen pixels of silhouette the misses amount to, per column.
cols = missed.sum(axis=0)
print("worst column: missed px", int(cols.max()) * SCALE, "screen px (full resolution)")

assert np.isfinite(out[ok]).all(), "the shader answered a non-finite hit"
share = missed.sum() / ok.sum()
assert share < 0.01, f"{share:.2%} of the ground's pixels step over a hill or a hump"
# Short of the ground as well as past it: a hit far either side of the true crossing is wrong.
wrong = (err_px[ok] > 20).sum() / ok.sum()
assert wrong < 0.01, f"{wrong:.2%} of the ground's pixels land more than 20 px from the true crossing"
print(f"ok: {share:.2%} of the ground's pixels step over a hill or a hump")
