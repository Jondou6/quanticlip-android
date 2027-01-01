# QuantiClip icon, in the same family as QuantiSheet's: red tile, faint guide frame, a white video camera with a red record button.
from PIL import Image, ImageDraw, ImageFilter
K = 4
def art(size):
    N = 256 * K; s = lambda v: int(round(v * K)); small = size <= 24; mid = size <= 40
    g = Image.new("RGB", (1, N))
    for y in range(N):
        t = y / N; g.putpixel((0, y), tuple(round(a + (b - a) * t) for a, b in zip((232, 70, 62), (184, 31, 30))))
    g = g.resize((N, N)); m = Image.new("L", (N, N)); ImageDraw.Draw(m).rounded_rectangle((s(8), s(8), s(248), s(248)), s(50), fill=255)
    im = Image.new("RGBA", (N, N)); im.paste(g, (0, 0), m)
    hi = Image.new("RGBA", (N, N)); ImageDraw.Draw(hi).rounded_rectangle((s(9.5), s(9.5), s(246.5), s(246.5)), s(48.5), outline=(255, 255, 255, 70), width=s(3))
    fade = Image.linear_gradient("L").resize((N, N)).point(lambda v: max(0, 255 - v * 2)); hi.putalpha(Image.composite(hi.getchannel("A"), Image.new("L", (N, N)), fade)); im.alpha_composite(hi)
    if not mid:
        f = Image.new("RGBA", (N, N)); d = ImageDraw.Draw(f); c = (255, 190, 184, 105); d.rounded_rectangle((s(36), s(36), s(220), s(220)), s(16), outline=c, width=s(3))
        for a, b in ((128, 36), (128, 220)):
            for o in (-6, 6): d.line((s(a + o), s(b - 6), s(a + o), s(b + 6)), fill=c, width=s(3))
        for a, b in ((36, 128), (220, 128)):
            for o in (-6, 6): d.line((s(a - 6), s(b + o), s(a + 6), s(b + o)), fill=c, width=s(3))
        im.alpha_composite(f)
    x0, y0, x1, y1 = (34, 70, 164, 186) if small else (44, 74, 162, 182) if mid else (56, 80, 160, 176) # camera body
    lx = x1 + (10 if small else 8); rx = 224 if small else 212 if mid else 202; cy = (y0 + y1) / 2; w = (253, 253, 254, 255); red = (214, 48, 42, 255)
    def camera(d, dy, c):
        d.rounded_rectangle((s(x0), s(y0 + dy), s(x1), s(y1 + dy)), s(22), fill=c)
        h1, h2, r = 15, 34 if not small else 38, 6 # the lens: a wedge with rounded corners
        q = [(lx + r, cy - h1 + dy), (rx - r, cy - h2 + dy), (rx - r, cy + h2 + dy), (lx + r, cy + h1 + dy)]; q = [(s(a), s(b)) for a, b in q]
        d.polygon(q, fill=c); d.line(q + q[:2], fill=c, width=s(r * 2), joint="curve")
        for a, b in q: d.ellipse((a - s(r), b - s(r), a + s(r), b + s(r)), fill=c)
    sh = Image.new("RGBA", (N, N)); camera(ImageDraw.Draw(sh), 6, (90, 8, 8, 120)); im.alpha_composite(sh.filter(ImageFilter.GaussianBlur(s(5))))
    d = ImageDraw.Draw(im); camera(d, 0, w); cx = (x0 + x1) / 2
    if small: r = 36; d.ellipse((s(cx - r), s(cy - r), s(cx + r), s(cy + r)), fill=red); return im
    r = 36 if mid else 33; d.ellipse((s(cx - r), s(cy - r), s(cx + r), s(cy + r)), outline=red, width=s(8 if mid else 6)); q = r * (.58 if mid else .62); d.ellipse((s(cx - q), s(cy - q), s(cx + q), s(cy + q)), fill=red)
    return im
if __name__ == "__main__":
    sizes = (16, 20, 24, 32, 40, 48, 64, 128, 256); ims = [art(n).resize((n, n), Image.LANCZOS) for n in sizes]
    sheet = Image.new("RGB", (620, 280), (238, 239, 242)); sheet.paste(ims[-1], (12, 12), ims[-1]); x = 290
    for i in ims[-2::-1]: sheet.paste(i, (x, 30 if i.width > 60 else 190), i); x = x + i.width + 14 if i.width > 64 else (290 if i.width == 64 else x + i.width + 14)
    sheet.save("/tmp/icon.png")
