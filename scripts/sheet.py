#!/usr/bin/env python3
"""Legt schermafdrukken uit testbestanden/beelden naast elkaar: sheet.py uit.png naam naam ..."""
import os, sys
from PIL import Image
folder = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "testbestanden", "beelden")
images = [Image.open(os.path.join(folder, f"{name}.png")).convert("RGB") for name in sys.argv[2:]]
w, h = images[0].size
sheet = Image.new("RGB", (w * 2 + 10, (h + 10) * ((len(images) + 1) // 2)), "#888888")
for i, image in enumerate(images):
    sheet.paste(image, ((w + 10) * (i % 2), (h + 10) * (i // 2)))
sheet.save(os.path.join(folder, sys.argv[1]))
