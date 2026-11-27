#!/usr/bin/env python3
"""Renders the TV launcher banner (320x180) and launcher icons into app/src/main/res.
Drawn at 4x and downsampled for clean edges. Run: python3 scripts/make-brand.py"""
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "res")
FONT = "/usr/share/fonts/truetype/space-grotesk/SpaceGrotesk-Bold.ttf"
BG_TOP, BG_BOTTOM = (11, 15, 26), (26, 16, 51)
ACCENT_A, ACCENT_B = (123, 92, 255), (0, 194, 255)

def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))

def gradient(w, h, a, b, diagonal=True):
    img = Image.new("RGB", (w, h))
    px = img.load()
    for y in range(h):
        for x in range(w):
            t = ((x / w) + (y / h)) / 2 if diagonal else y / h
            px[x, y] = lerp(a, b, t)
    return img

def bezier(p0, p1, p2, n=40):
    return [((1-t)**2*p0[0] + 2*(1-t)*t*p1[0] + t*t*p2[0], (1-t)**2*p0[1] + 2*(1-t)*t*p1[1] + t*t*p2[1])
            for t in (i / n for i in range(n + 1))]

def shield_points(x, y, s):
    """A shield with a softly rounded top and a curved point, in a box of size s."""
    P = lambda u, v: (x + u * s, y + v * s)
    pts = bezier(P(0.10, 0.20), P(0.10, 0.08), P(0.22, 0.08))
    pts += [P(0.78, 0.08)]
    pts += bezier(P(0.78, 0.08), P(0.90, 0.08), P(0.90, 0.20))
    pts += bezier(P(0.90, 0.20), P(0.90, 0.70), P(0.50, 0.95))
    pts += bezier(P(0.50, 0.95), P(0.10, 0.70), P(0.10, 0.20))
    return pts

def draw_mark(canvas, x, y, s):
    mask = Image.new("L", canvas.size, 0)
    ImageDraw.Draw(mask).polygon(shield_points(x, y, s), fill=255)
    canvas.paste(gradient(canvas.size[0], canvas.size[1], ACCENT_A, ACCENT_B), (0, 0), mask)
    d = ImageDraw.Draw(canvas)
    d.polygon([(x + 0.40 * s, y + 0.31 * s), (x + 0.40 * s, y + 0.67 * s), (x + 0.70 * s, y + 0.49 * s)],
              fill=(255, 255, 255))

def banner():
    S = 4
    img = gradient(320 * S, 180 * S, BG_TOP, BG_BOTTOM)
    draw_mark(img, 22 * S, 40 * S, 100 * S)
    d = ImageDraw.Draw(img)
    font = ImageFont.truetype(FONT, 44 * S)
    d.text((124 * S, 90 * S), "Shieldfin", font=font, fill=(255, 255, 255), anchor="lm")
    out = os.path.join(ROOT, "drawable-xhdpi")
    os.makedirs(out, exist_ok=True)
    img.resize((320, 180), Image.LANCZOS).save(os.path.join(out, "banner.png"))

def icons():
    for name, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
        S = 8
        size = px * S
        img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        bg_mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(bg_mask).rounded_rectangle((0, 0, size - 1, size - 1), radius=size // 5, fill=255)
        img.paste(gradient(size, size, BG_TOP, BG_BOTTOM).convert("RGBA"), (0, 0), bg_mask)
        mark = Image.new("RGB", (size, size))
        mark.paste(img.convert("RGB"))
        draw_mark(mark, int(size * 0.12), int(size * 0.10), int(size * 0.76))
        img.paste(mark, (0, 0), bg_mask)
        out = os.path.join(ROOT, f"mipmap-{name}")
        os.makedirs(out, exist_ok=True)
        img.resize((px, px), Image.LANCZOS).save(os.path.join(out, "ic_launcher.png"))

banner()
icons()
print("brand assets written")
