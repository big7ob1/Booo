#!/usr/bin/env python3
"""Generates launcher icons (legacy PNGs + adaptive foreground) for Boooo."""
from PIL import Image, ImageDraw, ImageFont
import os

RES = "/home/z/my-project/apps/VideoSaver/res"
LEGACY = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
FG = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def draw_gradient_circle(size, pad_ratio):
    im = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    # rounded dark background
    d.rounded_rectangle([0, 0, size - 1, size - 1], radius=size // 5, fill=(16, 20, 28, 255))
    # gradient disc
    r = int(size * (1 - pad_ratio)) // 2
    cx = cy = size // 2
    c1, c2 = (46, 125, 255), (139, 92, 246)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse([cx - r, cy - r, cx + r, cy + r], fill=255)
    grad = Image.new("RGBA", (size, size))
    gd = ImageDraw.Draw(grad)
    for y in range(cy - r, cy + r):
        t = (y - (cy - r)) / max(1, 2 * r)
        gd.line([(0, y), (size, y)], fill=lerp(c1, c2, t) + (255,))
    im.paste(grad, (0, 0), mask)
    # white B
    fs = int(r * 1.35)
    font = ImageFont.truetype(FONT, fs)
    bbox = d.textbbox((0, 0), "B", font=font)
    tw, th = bbox[2] - bbox[0], bbox[3] - bbox[1]
    d.text((cx - tw / 2 - bbox[0], cy - th / 2 - bbox[1]), "B", font=font, fill=(255, 255, 255, 255))
    return im


def draw_fg(size):
    # adaptive foreground: gradient disc + B inside the safe zone (66%)
    im = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    r = int(size * 0.33)
    cx = cy = size // 2
    c1, c2 = (46, 125, 255), (139, 92, 246)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse([cx - r, cy - r, cx + r, cy + r], fill=255)
    grad = Image.new("RGBA", (size, size))
    gd = ImageDraw.Draw(grad)
    for y in range(cy - r, cy + r):
        t = (y - (cy - r)) / max(1, 2 * r)
        gd.line([(0, y), (size, y)], fill=lerp(c1, c2, t) + (255,))
    im.paste(grad, (0, 0), mask)
    font = ImageFont.truetype(FONT, int(r * 1.3))
    bbox = d.textbbox((0, 0), "B", font=font)
    tw, th = bbox[2] - bbox[0], bbox[3] - bbox[1]
    d.text((cx - tw / 2 - bbox[0], cy - th / 2 - bbox[1]), "B", font=font, fill=(255, 255, 255, 255))
    return im


for density, s in LEGACY.items():
    os.makedirs(f"{RES}/mipmap-{density}", exist_ok=True)
    draw_gradient_circle(s, 0.12).save(f"{RES}/mipmap-{density}/ic_launcher.png")
for density, s in FG.items():
    draw_fg(s).save(f"{RES}/mipmap-{density}/ic_launcher_foreground.png")
print("boooo icons done")
