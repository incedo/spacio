#!/usr/bin/env python3
"""Tekent het app-icoon: een schijfkaart waarvan een deel is vrijgekomen. Nodig: Pillow en iconutil."""
import os, subprocess, tempfile
from PIL import Image, ImageDraw, ImageFilter

S = 2048
image = Image.new("RGBA", (S, S))
shape = Image.new("L", (S, S), 0)
ImageDraw.Draw(shape).rounded_rectangle((200, 200, 1848, 1848), 370, fill=255)
shadow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
shadow.paste((10, 30, 70, 110), (0, 24), shape)
image = Image.alpha_composite(image, shadow.filter(ImageFilter.GaussianBlur(28)))
ground = Image.new("RGBA", (S, S))
draw = ImageDraw.Draw(ground)
for y in range(S):
    t = min(max((y - 200) / 1648, 0), 1)
    draw.line((0, y, S, y), fill=(round(46 - 34 * t), round(128 - 48 * t), round(246 - 62 * t), 255))
image.paste(ground, (0, 0), shape)
layer = Image.new("RGBA", (S, S))
draw = ImageDraw.Draw(layer)
for box, fill in (
    ((430, 430, 1010, 1150), (255, 255, 255, 245)),
    ((1070, 430, 1618, 780), (255, 255, 255, 190)),
    ((430, 1210, 1010, 1618), (255, 255, 255, 140)),
    ((1070, 840, 1618, 1618), (73, 222, 173, 255)),
):
    draw.rounded_rectangle(box, 84, fill=fill)
draw.line(((1190, 1240), (1305, 1355), (1500, 1115)), fill=(255, 255, 255, 255), width=74, joint="curve")
for x, y in ((1190, 1240), (1500, 1115)):
    draw.ellipse((x - 37, y - 37, x + 37, y + 37), fill=(255, 255, 255, 255))
image = Image.alpha_composite(image, layer)
target = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "icon")
image.resize((1024, 1024), Image.LANCZOS).save(os.path.join(target, "icon.png"))
with tempfile.TemporaryDirectory() as folder:
    iconset = os.path.join(folder, "app.iconset")
    os.makedirs(iconset)
    for size in (16, 32, 128, 256, 512):
        image.resize((size, size), Image.LANCZOS).save(f"{iconset}/icon_{size}x{size}.png")
        image.resize((size * 2, size * 2), Image.LANCZOS).save(f"{iconset}/icon_{size}x{size}@2x.png")
    subprocess.run(["iconutil", "-c", "icns", iconset, "-o", os.path.join(target, "icon.icns")], check=True)
