#!/usr/bin/env python3
"""Generates every VFX texture, item model and item definition used by the Bete Noire display-entity effects.

Run from the project root:   python3 tools/generate_vfx.py
Requires Pillow + numpy. Edit the palette / shapes and re-run to restyle everything.

Output:
  src/main/resources/assets/betenoire/textures/item/vfx/*.png
  src/main/resources/assets/betenoire/models/item/vfx/*.json
  src/main/resources/assets/betenoire/items/vfx/*.json      (what the item_model component points at)
  tools/vfx_preview.png                                      (contact sheet, not shipped)

Model conventions (the Java side, Vfx.java, relies on these):
  * flat sprites are 1x1 block planes in the XY plane, double sided, centred on the entity.
  * needle models point toward -Z (their tip is at -Z).  beam models run along Z (symmetric).
  * scythe: staff along +Y, blade curves toward +X, entity origin = the grip.
"""
import json
import math
import os
import random

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = "src/main/resources/assets/betenoire"
TEX = f"{ROOT}/textures/item/vfx"
MODELS = f"{ROOT}/models/item/vfx"
ITEMS = f"{ROOT}/items/vfx"
for d in (TEX, MODELS, ITEMS):
    os.makedirs(d, exist_ok=True)

# ---------------------------------------------------------------- palette
def c(rgb):
    return np.array(rgb, float) / 255.0

HOT = c((255, 60, 160))
PINK = c((255, 105, 190))
LIGHT = c((255, 215, 238))
WHITE = c((255, 250, 253))
PURPLE = c((160, 70, 215))
DEEP = c((92, 22, 84))
BLACK = c((14, 10, 20))
GOLD = c((235, 190, 80))

# ---------------------------------------------------------------- helpers
def smooth(e0, e1, x):
    t = np.clip((x - e0) / (e1 - e0), 0, 1)
    return t * t * (3 - 2 * t)


def blur(m, r):
    im = Image.fromarray((np.clip(m, 0, 1) * 255).astype("uint8"), "L").filter(ImageFilter.GaussianBlur(r))
    return np.asarray(im).astype(float) / 255.0


def over(dst_rgb, dst_a, src_rgb, src_a):
    out_a = src_a + dst_a * (1 - src_a)
    out_rgb = (src_rgb * src_a[..., None] + dst_rgb * (dst_a * (1 - src_a))[..., None]) / np.maximum(out_a, 1e-6)[..., None]
    return out_rgb, out_a


def canvas(w, h):
    return np.zeros((h, w, 3)), np.zeros((h, w))


def solid(rgb, shape):
    return np.ones(shape + (3,)) * rgb


def to_png(rgb, a, name):
    arr = np.dstack([np.clip(rgb, 0, 1), np.clip(a, 0, 1)])
    Image.fromarray((arr * 255 + 0.5).astype("uint8"), "RGBA").save(f"{TEX}/{name}.png")
    return Image.open(f"{TEX}/{name}.png")


def bloom(mask, scale=1.0, strength=1.0, hot=HOT, mid=PINK, light=LIGHT, core=WHITE, halo_alpha=0.6):
    """Turns a 0..1 stroke mask into a glowing RGBA layer: wide hot halo, pink body, light rim, white core."""
    h, w = mask.shape
    rgb, a = canvas(w, h)
    for blur_r, colr, gain, cap in ((14 * scale, hot, 2.2, halo_alpha), (5 * scale, mid, 2.4, 0.85),
                                    (2 * scale, light, 2.0, 0.95)):
        layer_a = np.clip(blur(mask, blur_r) * gain * strength, 0, cap)
        rgb, a = over(rgb, a, solid(colr, (h, w)), layer_a)
    rgb, a = over(rgb, a, solid(core, (h, w)), np.clip(mask * 1.2, 0, 1))
    return rgb, a


def lines_mask(size, draw_fn, ss=2):
    im = Image.new("L", (size * ss, size * ss), 0)
    d = ImageDraw.Draw(im)
    draw_fn(d, size * ss)
    im = im.resize((size, size), Image.LANCZOS)
    return np.asarray(im).astype(float) / 255.0


def polar(n):
    y, x = np.mgrid[0:n, 0:n]
    x = (x + 0.5) / n * 2 - 1
    y = (y + 0.5) / n * 2 - 1
    return x, y, np.sqrt(x * x + y * y), np.arctan2(y, x)

# ---------------------------------------------------------------- textures
def tex_glow(n=128):
    x, y, r, _ = polar(n)
    core = np.exp(-(r / 0.16) ** 2)
    a = np.clip(1 - r, 0, 1) ** 2.4
    rgb = HOT * (1 - core[..., None]) + WHITE * core[..., None]
    rgb = rgb * (1 - smooth(0.2, 0.7, r)[..., None] * 0.15) + PINK * smooth(0.2, 0.7, r)[..., None] * 0.15
    return rgb, np.clip(a + core * 0.5, 0, 1)


def tex_flare(n=256):
    x, y, r, th = polar(n)
    rgb, a = tex_glow(n)
    a = a * 0.8
    streak_h = np.exp(-(y / 0.014) ** 2) * np.clip(1 - np.abs(x), 0, 1) ** 1.6
    streak_v = np.exp(-(x / 0.014) ** 2) * np.clip(1 - np.abs(y), 0, 1) ** 1.6
    d1 = (x + y) / math.sqrt(2)
    d2 = (x - y) / math.sqrt(2)
    diag = (np.exp(-(d2 / 0.012) ** 2) * np.clip(1 - np.abs(d1) * 1.7, 0, 1) ** 1.8 * 0.7 +
            np.exp(-(d1 / 0.012) ** 2) * np.clip(1 - np.abs(d2) * 1.7, 0, 1) ** 1.8 * 0.7)
    s = np.clip(streak_h + streak_v + diag, 0, 1)
    rgb, a = over(rgb, a, solid(WHITE, (n, n)), s)
    # tiny halo ring for a lens look
    ring = np.exp(-((r - 0.42) / 0.012) ** 2) * 0.35
    rgb, a = over(rgb, a, solid(LIGHT, (n, n)), ring)
    return rgb, a


def tex_ring(n=256):
    x, y, r, th = polar(n)
    r0 = 0.84
    thin = np.exp(-((r - r0) / 0.022) ** 2)
    thin2 = np.exp(-((r - 0.72) / 0.010) ** 2) * 0.55
    ticks = (np.cos(th * 48) > 0.88) * smooth(0.86, 0.865, r) * (1 - smooth(0.93, 0.935, r))
    nodes = sum(np.exp(-(((x - math.cos(k * math.pi / 2) * r0) ** 2 + (y - math.sin(k * math.pi / 2) * r0) ** 2) / 0.0016))
                for k in range(4))
    mask = np.clip(thin + thin2 + ticks * 0.8 + nodes, 0, 1)
    rgb, a = bloom(mask, scale=n / 256.0)
    return rgb, a


def runes_geometry(n=512, seed=7):
    rng = random.Random(seed)

    def draw(d, S):
        cx = cy = S / 2.0
        R = S / 2.0

        def circ(rad, w):
            d.ellipse([cx - rad * R, cy - rad * R, cx + rad * R, cy + rad * R], outline=255, width=max(1, int(w * S / 512)))

        def band(r1, r2, cells, glyph_w):
            for k in range(cells):
                t0 = 2 * math.pi * k / cells
                dt = 2 * math.pi / cells
                pts = []
                for _ in range(rng.choice((3, 4, 4, 5))):
                    a = t0 + dt * rng.uniform(0.18, 0.82)
                    rr = r1 + (r2 - r1) * rng.uniform(0.12, 0.88)
                    pts.append((cx + math.cos(a) * rr * R, cy + math.sin(a) * rr * R))
                d.line(pts, fill=255, width=max(1, int(glyph_w * S / 512)))
                if rng.random() < 0.5:  # dot
                    a = t0 + dt * 0.5
                    rr = r1 + (r2 - r1) * rng.choice((0.1, 0.9))
                    px, py = cx + math.cos(a) * rr * R, cy + math.sin(a) * rr * R
                    d.ellipse([px - 2, py - 2, px + 2, py + 2], fill=255)
                # cell separators
                d.line([(cx + math.cos(t0) * r1 * R, cy + math.sin(t0) * r1 * R),
                        (cx + math.cos(t0) * r2 * R, cy + math.sin(t0) * r2 * R)], fill=255, width=max(1, int(1.2 * S / 512)))

        circ(0.985, 5); circ(0.955, 2)
        circ(0.90, 2); circ(0.79, 3)
        band(0.80, 0.895, 64, 2)
        circ(0.76, 2); circ(0.70, 4)
        for k in range(16):  # nodes between the bands
            a = 2 * math.pi * k / 16
            px, py = cx + math.cos(a) * 0.73 * R, cy + math.sin(a) * 0.73 * R
            d.ellipse([px - 4, py - 4, px + 4, py + 4], outline=255, width=2)
        for rot in (math.pi / 2, -math.pi / 2):  # hexagram
            pts = [(cx + math.cos(rot + k * 2 * math.pi / 3) * 0.68 * R, cy + math.sin(rot + k * 2 * math.pi / 3) * 0.68 * R)
                   for k in range(3)]
            d.polygon(pts, outline=255, width=max(1, int(3 * S / 512)))
        circ(0.34, 3)
        band(0.36, 0.46, 36, 2)
        circ(0.47, 2); circ(0.30, 2)
        for k in range(6):  # rosette
            a = 2 * math.pi * k / 6
            px, py = cx + math.cos(a) * 0.15 * R, cy + math.sin(a) * 0.15 * R
            d.ellipse([px - 0.15 * R, py - 0.15 * R, px + 0.15 * R, py + 0.15 * R], outline=255, width=max(1, int(2 * S / 512)))
        circ(0.04, 4)
    return lines_mask(n, draw)


def tex_runes(n=512):
    return bloom(runes_geometry(n), scale=n / 512.0 * 1.6, strength=1.0)


def tex_runes_neg(n=512):
    m = runes_geometry(n, seed=11)
    h = w = n
    rgb, a = canvas(w, h)
    dark = np.clip(blur(m, 5 * n / 512.0) * 3.0, 0, 0.92)
    rgb, a = over(rgb, a, solid(BLACK, (h, w)), dark)
    rgb, a = over(rgb, a, solid(PINK, (h, w)), np.clip(blur(m, 1.4 * n / 512.0) * 1.2, 0, 0.5))
    rgb, a = over(rgb, a, solid(WHITE, (h, w)), np.clip(m * 1.3, 0, 1))
    return rgb, a


def tex_heart(n=128):
    ss = 4
    im = Image.new("L", (n * ss, n * ss), 0)
    d = ImageDraw.Draw(im)
    pts = []
    for i in range(200):
        t = 2 * math.pi * i / 200
        hx = 16 * math.sin(t) ** 3
        hy = 13 * math.cos(t) - 5 * math.cos(2 * t) - 2 * math.cos(3 * t) - math.cos(4 * t)
        pts.append((n * ss * (0.5 + hx / 36.0), n * ss * (0.46 - hy / 36.0)))
    d.polygon(pts, fill=255)
    fill = np.asarray(im.resize((n, n), Image.LANCZOS)).astype(float) / 255.0
    edge = fill - np.asarray(Image.fromarray((fill * 255).astype("uint8")).filter(ImageFilter.MinFilter(7))).astype(float) / 255.0
    x, y, r, _ = polar(n)
    shade = 1.0 - 0.18 * smooth(-0.6, 0.8, y + x * 0.4)       # gentle highlight top-left
    rgb = np.ones((n, n, 3)) * shade[..., None]
    rgb = rgb * (1 - 0.25 * edge[..., None])                   # slightly darker outline (tints deeper)
    glow = np.clip(blur(fill, 7) * 1.4, 0, 0.55)
    out_rgb, out_a = canvas(n, n)
    out_rgb, out_a = over(out_rgb, out_a, solid(np.ones(3), (n, n)), glow * (1 - fill))
    out_rgb, out_a = over(out_rgb, out_a, rgb, fill)
    return out_rgb, out_a


def tex_beam(w=256, h=64):
    y, x = np.mgrid[0:h, 0:w]
    u = (x + 0.5) / w
    v = (y + 0.5) / h * 2 - 1
    core = np.exp(-(v / 0.14) ** 2)
    halo = np.exp(-(v / 0.55) ** 2)
    ends = smooth(0.0, 0.07, u) * smooth(0.0, 0.07, 1 - u)
    a = np.clip(halo * 0.75 + core * 0.6, 0, 1) * ends
    rgb = HOT[None, None, :] * (1 - core[..., None]) + WHITE[None, None, :] * core[..., None]
    rgb = rgb * (1 - 0.3 * (1 - halo[..., None])) + PINK * 0.3 * (1 - halo[..., None])
    return rgb, a


def tex_slime_beam(w=256, h=64):
    rng = np.random.default_rng(3)
    y, x = np.mgrid[0:h, 0:w]
    u = (x + 0.5) / w
    v = (y + 0.5) / h * 2 - 1
    body = 1 - smooth(0.62, 0.74, np.abs(v) + 0.02 * np.sin(u * 60))
    a = body * smooth(0.0, 0.05, u) * smooth(0.0, 0.05, 1 - u)
    t = np.clip(0.5 - v * 0.5, 0, 1)                           # lighter on top
    rgb = HOT[None, None, :] * (1 - t[..., None]) + PINK[None, None, :] * t[..., None]
    hl = np.exp(-((v + 0.38) / 0.08) ** 2) * 0.9
    rgb = rgb * (1 - hl[..., None]) + WHITE * hl[..., None]
    for _ in range(26):  # bubbles
        bx, by, br = rng.uniform(0, w), rng.uniform(h * 0.25, h * 0.75), rng.uniform(2, 5)
        m = np.exp(-(((x - bx) ** 2 + (y - by) ** 2) / (br * br)))
        rgb = rgb * (1 - m[..., None] * 0.5) + LIGHT * (m[..., None] * 0.5)
    rim = np.exp(-((np.abs(v) - 0.66) / 0.05) ** 2) * 0.5
    rgb = rgb * (1 - rim[..., None]) + DEEP * rim[..., None]
    return rgb, a


def needle_mask(w, h, width_fn):
    y, x = np.mgrid[0:h, 0:w]
    u = (x + 0.5) / w
    v = ((y + 0.5) / h * 2 - 1)
    return (np.abs(v) < width_fn(u)).astype(float), u, v


def tex_needle(w=512, h=128, palette="pink"):
    def width(u):
        shaft = 0.05 + 0.02 * smooth(0.0, 0.5, u)
        head = 0.38 * np.sin(np.pi * np.clip((u - 0.60) / 0.34, 0, 1)) ** 0.85
        taper = np.where(u > 0.94, (1 - (u - 0.94) / 0.06), 1.0)
        return np.clip(np.where(u < 0.60, shaft, np.maximum(shaft * taper, head)) * np.where(u < 0.6, 1, 1) * taper, 0, 1)
    mask, u, v = needle_mask(w, h, width)
    m = blur(mask, 0.8)
    center = np.exp(-(v / 0.05) ** 2) * (u > 0.08)
    if palette == "pink":
        rgb, a = bloom(np.clip(m * 0.9 + center * 0.4, 0, 1), scale=w / 512.0 * 1.2)
    else:  # the reflected "negative" spear: white body, black halo
        rgb, a = canvas(w, h)
        rgb, a = over(rgb, a, solid(BLACK, (h, w)), np.clip(blur(m, 7 * w / 512.0) * 2.6, 0, 0.9))
        rgb, a = over(rgb, a, solid(WHITE, (h, w)), np.clip(m * 1.2, 0, 1))
        rgb, a = over(rgb, a, solid(PINK, (h, w)), np.clip(center * 0.6, 0, 0.6))
    a = a * smooth(0.0, 0.14, u)                                # tail fades in
    return rgb, a


def tex_needle_sym(w=512, h=128, palette="pink"):
    def width(u):
        return 0.045 + 0.10 * np.sin(np.pi * u) ** 1.4
    mask, u, v = needle_mask(w, h, width)
    m = blur(mask, 0.8)
    if palette == "pink":
        rgb, a = bloom(m, scale=w / 512.0 * 1.2)
    else:
        rgb, a = canvas(w, h)
        rgb, a = over(rgb, a, solid(BLACK, (h, w)), np.clip(blur(m, 7 * w / 512.0) * 2.6, 0, 0.9))
        rgb, a = over(rgb, a, solid(WHITE, (h, w)), np.clip(m * 1.2, 0, 1))
    return rgb, a * smooth(0.0, 0.12, u) * smooth(0.0, 0.12, 1 - u)


def tex_scythe_blade(n=256):
    ss = 4
    N = n * ss
    im = Image.new("L", (N, N), 0)
    d = ImageDraw.Draw(im)
    cx, cy, R = 0.40 * N, 0.64 * N, 0.36 * N
    a0, a1 = math.radians(176), math.radians(-12)       # root (left) over the top, down to the tip (right)
    outer, inner = [], []
    steps = 160
    for i in range(steps + 1):
        s = i / steps
        ang = a0 + (a1 - a0) * s                           # sweeps through 90 deg at the top (y is up here)
        w = 0.17 * (1 - s) ** 0.85 * min(1.0, 0.35 + s / 0.07) * N
        rr_o = R + w * 0.62
        rr_i = R - w * 0.38
        outer.append((cx + math.cos(ang) * rr_o, cy - math.sin(ang) * rr_o))
        inner.append((cx + math.cos(ang) * rr_i, cy - math.sin(ang) * rr_i))
    d.polygon(outer + inner[::-1], fill=255)
    blade = np.asarray(im.resize((n, n), Image.LANCZOS)).astype(float) / 255.0

    # shading: bright outer rim -> deep pink inner edge, dark streaks and hot cracks
    y, x = np.mgrid[0:n, 0:n]
    dx, dy = x / n - 0.40, 0.64 - y / n
    rr = np.sqrt(dx * dx + dy * dy)
    t = np.clip((rr - 0.30) / 0.14, 0, 1)                 # 0 inner .. 1 outer (approximate across the band)
    ang = np.arctan2(dy, dx)
    streaks = 0.5 + 0.5 * np.sin(ang * 38 + rr * 30)
    body = HOT[None, None, :] * (1 - t[..., None]) + LIGHT[None, None, :] * (t[..., None] ** 1.6)
    body = body * (1 - 0.35 * (streaks[..., None] * (1 - t[..., None]))) + DEEP * 0.35 * (streaks[..., None] * (1 - t[..., None]))
    edge = blade - blur(blade, 3) * 0.0
    rim = np.clip(blade - np.asarray(Image.fromarray((blade * 255).astype("uint8")).filter(ImageFilter.MinFilter(5))).astype(float) / 255.0, 0, 1)
    rgb, a = canvas(n, n)
    rgb, a = over(rgb, a, solid(HOT, (n, n)), np.clip(blur(blade, 11) * 1.8, 0, 0.6))
    rgb, a = over(rgb, a, solid(PINK, (n, n)), np.clip(blur(blade, 4) * 1.8, 0, 0.8))
    rgb, a = over(rgb, a, body, blade)
    rgb, a = over(rgb, a, solid(WHITE, (n, n)), np.clip(rim * 1.4, 0, 1))
    # a few dark crystal shards on the blade, like the Glitchtale scythe
    rng = random.Random(5)
    for s in (0.22, 0.45, 0.68):
        ang2 = a0 + (a1 - a0) * s
        px, py = cx / ss + math.cos(ang2) * (R / ss), cy / ss - math.sin(ang2) * (R / ss)
        sz = 11 * (1 - s * 0.6) * n / 256
        shard = Image.new("L", (n, n), 0)
        ImageDraw.Draw(shard).polygon([(px, py - sz), (px + sz * 0.55, py), (px, py + sz), (px - sz * 0.55, py)], fill=255)
        sm = np.asarray(shard).astype(float) / 255.0
        rgb, a = over(rgb, a, solid(DEEP, (n, n)), sm * 0.9)
        inner_m = np.asarray(shard.filter(ImageFilter.MinFilter(5))).astype(float) / 255.0
        rgb, a = over(rgb, a, solid(LIGHT, (n, n)), inner_m * 0.8)
    return rgb, a


def tex_scythe_handle(w=32, h=128):
    y, x = np.mgrid[0:h, 0:w]
    u = (x + 0.5) / w
    v = (y + 0.5) / h
    base = DEEP * 0.45 + BLACK * 0.55
    shade = 0.6 + 0.4 * np.sin(u * math.pi)
    rgb = base[None, None, :] * shade[..., None]
    inlay = np.exp(-((u - 0.5) / 0.07) ** 2)
    rgb = rgb * (1 - inlay[..., None]) + PINK * inlay[..., None]
    band = np.exp(-(((v * 8) % 1.0 - 0.5) / 0.08) ** 2) * (np.floor(v * 8) % 2 == 0)
    rgb = rgb * (1 - band[..., None] * 0.8) + GOLD * (band[..., None] * 0.8)
    return rgb, np.ones((h, w))


def tex_gold(n=16):
    y, x = np.mgrid[0:n, 0:n]
    t = (x + y) / (2 * n)
    rgb = GOLD[None, None, :] * (0.7 + 0.5 * np.sin(t * math.pi))[..., None]
    return rgb, np.ones((n, n))


def tex_gem(n=64):
    x, y, r, _ = polar(n)
    d = np.abs(x) + np.abs(y)
    body = 1 - smooth(0.78, 0.84, d)
    facet = 0.5 + 0.5 * np.sin(np.arctan2(y, x) * 4)
    rgb = HOT[None, None, :] * (1 - 0.4 * facet[..., None]) + LIGHT * (0.4 * facet[..., None])
    rgb = rgb * (1 - np.exp(-(r / 0.2) ** 2)[..., None]) + WHITE * np.exp(-(r / 0.2) ** 2)[..., None]
    glowa = np.clip(np.exp(-(d / 0.9) ** 2) * 0.4, 0, 1)
    out_rgb, out_a = canvas(n, n)
    out_rgb, out_a = over(out_rgb, out_a, solid(PINK, (n, n)), glowa * (1 - body))
    out_rgb, out_a = over(out_rgb, out_a, rgb, body)
    return out_rgb, out_a


def tex_shield(n=256):
    y, x = np.mgrid[0:n, 0:n]
    u, v = x / n, y / n
    s = 7.0                                            # hex cells per texture width
    px, py = u * s * 1.1547, v * s * 2.0
    # hex lattice distance
    def hexdist(px, py):
        qx = px / 1.1547
        qy = py / 2.0 - 0.5 * np.floor(qx)
        fx, fy = qx - np.floor(qx + 0.5), qy - np.floor(qy + 0.5)
        ax, ay = np.abs(fx), np.abs(fy)
        return np.maximum(ax * 0.866 + ay * 0.5, ay)
    h = hexdist(u * s, v * s * 1.2)
    edge = np.exp(-((h - 0.5) / 0.045) ** 2)
    cell = 0.25 + 0.2 * (1 - v)
    border = np.clip(np.exp(-(np.minimum(np.minimum(u, 1 - u), np.minimum(v, 1 - v)) / 0.03) ** 2), 0, 1)
    noise = np.random.default_rng(9).random((n // 16 + 1, n // 16 + 1))
    nz = np.asarray(Image.fromarray((noise * 255).astype("uint8")).resize((n, n), Image.BICUBIC)).astype(float) / 255.0
    flicker = (nz > 0.78) * 0.28
    a = np.clip(cell + flicker + edge * 0.75 + border * 0.9, 0, 1)
    rgb = HOT[None, None, :] * (1 - np.clip(edge + border, 0, 1)[..., None]) + LIGHT * np.clip(edge + border, 0, 1)[..., None]
    rgb = rgb * (1 - 0.35 * v[..., None]) + PURPLE * (0.35 * v[..., None])
    return rgb, a


def tex_slash(w=256, h=128):
    y, x = np.mgrid[0:h, 0:w]
    px = (x + 0.5) / w * 2 - 1
    py = 1 - (y + 0.5) / h * 2 * 1.0 * 0.5 * 2           # 1 at top .. -1 at bottom of the sprite
    py = (1 - (y + 0.5) / h)                               # 0..1, 1 at the top
    cx, cy = 0.0, -0.20
    dx, dy = px - cx, py - cy
    rr = np.sqrt(dx * dx + (dy * 1.0) ** 2)
    ang = np.arctan2(dy, dx)
    inside_arc = smooth(0.18, 0.5, ang) * smooth(0.18, 0.5, math.pi - ang)       # fade towards the ends
    R0 = 0.95
    edge = np.exp(-((rr - R0) / 0.035) ** 2)
    trail = np.where(rr < R0, np.exp(-((R0 - rr) / 0.18) ** 2), 0.0) * 0.8
    m = np.clip((edge + trail * 0.6) * inside_arc, 0, 1)
    rgb, a = canvas(w, h)
    rgb, a = over(rgb, a, solid(HOT, (h, w)), np.clip(blur(m, 8) * 2.0, 0, 0.7))
    rgb, a = over(rgb, a, solid(PINK, (h, w)), np.clip(trail * inside_arc, 0, 0.8))
    rgb, a = over(rgb, a, solid(LIGHT, (h, w)), np.clip(edge * inside_arc * 1.3, 0, 1))
    rgb, a = over(rgb, a, solid(WHITE, (h, w)), np.clip(edge * inside_arc - 0.35, 0, 1))
    return rgb, a


def tex_crack(n=256):
    rng = random.Random(21)

    def draw(d, S):
        cx = cy = S / 2.0
        R = S / 2.0

        def branch(x, y, ang, length, width, depth):
            if length < 6 or depth > 4:
                return
            segs = max(3, int(length / 14))
            pts = [(x, y)]
            for _ in range(segs):
                ang += rng.uniform(-0.28, 0.28)
                x += math.cos(ang) * length / segs
                y += math.sin(ang) * length / segs
                pts.append((x, y))
                if rng.random() < 0.22 and depth < 3:
                    branch(x, y, ang + rng.choice((-1, 1)) * rng.uniform(0.5, 0.9), length * 0.45, width * 0.7, depth + 1)
            d.line(pts, fill=255, width=max(1, int(width * S / 512)))
        for k in range(11):
            branch(cx, cy, 2 * math.pi * k / 11 + rng.uniform(-0.2, 0.2), R * rng.uniform(0.6, 0.97), 4, 0)
        d.ellipse([cx - 0.12 * R, cy - 0.12 * R, cx + 0.12 * R, cy + 0.12 * R], outline=255, width=max(1, int(5 * S / 512)))
        d.ellipse([cx - 0.3 * R, cy - 0.3 * R, cx + 0.3 * R, cy + 0.3 * R], outline=255, width=max(1, int(2 * S / 512)))
    m = lines_mask(n, draw)
    return bloom(m, scale=n / 256.0)


def tex_aura(n=128):
    x, y, r, th = polar(n)
    rng = np.random.default_rng(4)
    wob = 0.18 * np.sin(th * 5 + 1.3) + 0.12 * np.sin(th * 9 + 0.4) + 0.08 * np.sin(th * 13)
    edge = 0.62 + wob
    a = np.clip(1 - r / edge, 0, 1) ** 1.2
    core = np.exp(-(r / 0.3) ** 2)
    rgb = HOT[None, None, :] * (1 - core[..., None]) + WHITE[None, None, :] * core[..., None]
    rgb = rgb * (1 - 0.35 * smooth(0.2, 0.8, r)[..., None]) + PURPLE * 0.35 * smooth(0.2, 0.8, r)[..., None]
    return rgb, np.clip(a * 0.9 + core * 0.4, 0, 1)

# ---------------------------------------------------------------- build textures
TEXTURES = {
    "glow": tex_glow(), "flare": tex_flare(), "ring": tex_ring(), "runes": tex_runes(), "runes_neg": tex_runes_neg(),
    "heart": tex_heart(), "beam": tex_beam(), "slime_beam": tex_slime_beam(),
    "needle": tex_needle(palette="pink"), "needle_sym": tex_needle_sym(palette="pink"),
    "needle_neg": tex_needle(palette="neg"), "needle_neg_sym": tex_needle_sym(palette="neg"),
    "scythe_blade": tex_scythe_blade(), "scythe_handle": tex_scythe_handle(), "gold": tex_gold(), "gem": tex_gem(),
    "shield": tex_shield(), "slash": tex_slash(), "crack": tex_crack(), "aura": tex_aura(),
}
previews = []
for name, (rgb, a) in TEXTURES.items():
    previews.append((name, to_png(rgb, a, name)))

# ---------------------------------------------------------------- models
def tex_ref(name):
    return f"betenoire:item/vfx/{name}"


def write_model(name, textures, elements):
    textures = dict(textures)
    textures.setdefault("particle", next(iter(textures.values())))
    with open(f"{MODELS}/{name}.json", "w") as f:
        json.dump({"textures": {k: tex_ref(v) for k, v in textures.items()}, "elements": elements}, f, indent=1)


def write_item(name, tinted=False):
    model = {"type": "minecraft:model", "model": f"betenoire:item/vfx/{name}"}
    if tinted:
        model["tints"] = [{"type": "minecraft:dye", "default": -1}]
    with open(f"{ITEMS}/{name}.json", "w") as f:
        json.dump({"model": model}, f, indent=1)


FULL = [0, 0, 16, 16]


def plane_xy(name, tex, tinted=False):
    face = {"uv": FULL, "texture": "#0"}
    if tinted:
        face["tintindex"] = 0
    write_model(name, {"0": tex}, [{"from": [0, 0, 8], "to": [16, 16, 8], "faces": {"north": dict(face), "south": dict(face)}}])
    write_item(name, tinted)


for sprite in ("glow", "flare", "ring", "runes", "runes_neg", "crack", "slash", "aura"):
    plane_xy(sprite, sprite)
plane_xy("heart", "heart", tinted=True)


def crossed_z(name, tex_a, tex_b, forward_neg=False):
    """Two perpendicular planes along the Z axis. tex_a = vertical plane (u along length), tex_b = horizontal plane."""
    if forward_neg:  # tip toward -Z: east face default, west reversed
        east, west = [0, 0, 16, 16], [16, 0, 0, 16]
    else:
        east, west = [0, 0, 16, 16], [0, 0, 16, 16]
    elements = [
        {"from": [8, 0, 0], "to": [8, 16, 16], "faces": {
            "east": {"uv": east, "texture": "#a"}, "west": {"uv": west, "texture": "#a"}}},
        {"from": [0, 8, 0], "to": [16, 8, 16], "faces": {
            "up": {"uv": FULL, "texture": "#b", "rotation": 90}, "down": {"uv": FULL, "texture": "#b", "rotation": 90}}},
    ]
    write_model(name, {"a": tex_a, "b": tex_b}, elements)
    write_item(name)


crossed_z("needle", "needle", "needle_sym", forward_neg=True)
crossed_z("needle_neg", "needle_neg", "needle_neg_sym", forward_neg=True)
crossed_z("beam", "beam", "beam")
crossed_z("slime_beam", "slime_beam", "slime_beam")


def box(frm, to, tex, uv=None):
    uv = uv or FULL
    faces = {f: {"uv": uv, "texture": tex} for f in ("north", "south", "east", "west", "up", "down")}
    return {"from": frm, "to": to, "faces": faces}


# scythe: entity origin (8,8,8) = the grip. staff along Y, blade at the top curving toward +X
scythe = [
    box([7.3, -16, 7.3], [8.7, 28, 8.7], "#h", [0, 0, 16, 16]),
    box([6.6, 5.0, 6.6], [9.4, 6.4, 9.4], "#g"),
    box([6.6, 9.4, 6.6], [9.4, 10.8, 9.4], "#g"),
    box([6.9, -16.4, 6.9], [9.1, -15, 9.1], "#g"),
    {"from": [-8, -2, 7.55], "to": [40, 46, 7.55], "faces": {          # soft halo behind the blade
        "north": {"uv": FULL, "texture": "#glow"}, "south": {"uv": FULL, "texture": "#glow"}}},
    {"from": [7, 12, 7.8], "to": [23, 28, 8.2], "faces": {              # the crescent blade, same texel on both sides
        "south": {"uv": [0, 0, 16, 16], "texture": "#blade"}, "north": {"uv": [16, 0, 0, 16], "texture": "#blade"}}},
    box([8.9, 9.1, 7.2], [11.9, 12.1, 10.2], "#gem"),
]
write_model("scythe", {"h": "scythe_handle", "g": "gold", "blade": "scythe_blade", "gem": "gem", "glow": "glow"}, scythe)
write_item("scythe")

shield_faces = {
    "north": {"uv": FULL, "texture": "#0"}, "south": {"uv": FULL, "texture": "#0"},
    "east": {"uv": [0, 0, 2, 16], "texture": "#0"}, "west": {"uv": [0, 0, 2, 16], "texture": "#0"},
    "up": {"uv": [0, 0, 16, 2], "texture": "#0"}, "down": {"uv": [0, 0, 16, 2], "texture": "#0"},
}
write_model("shield", {"0": "shield"}, [{"from": [0, 0, 7], "to": [16, 16, 9], "faces": shield_faces}])
write_item("shield")
write_model("gem", {"0": "gem"}, [box([4, 4, 4], [12, 12, 12], "#0")])
write_item("gem")

# ---------------------------------------------------------------- contact sheet
cell = 200
sheet = Image.new("RGBA", (cell * 5, cell * ((len(previews) + 4) // 5)), (20, 14, 28, 255))
for i, (name, im) in enumerate(previews):
    im = im.copy()
    im.thumbnail((cell - 12, cell - 12))
    sheet.alpha_composite(im, ((i % 5) * cell + (cell - im.width) // 2, (i // 5) * cell + (cell - im.height) // 2))
    ImageDraw.Draw(sheet).text(((i % 5) * cell + 4, (i // 5) * cell + 3), name, fill=(255, 255, 255, 255))
sheet.save("tools/vfx_preview.png")
print("wrote", len(TEXTURES), "textures and models; preview in tools/vfx_preview.png")
