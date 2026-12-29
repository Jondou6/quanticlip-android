"""Draws the app icon at every size: icons.py <hicolor folder>"""
import os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "assets"))
from icon import art, Image
for n in (16, 22, 24, 32, 48, 64, 128, 256, 512):
    d = os.path.join(sys.argv[1], f"{n}x{n}", "apps"); os.makedirs(d, exist_ok=True); art(n).resize((n, n), Image.LANCZOS).save(os.path.join(d, "com.quantisuite.QuantiClip.png"))
