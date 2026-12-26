"""Build launcher icons from the supplied artwork.

Legacy mipmaps are full-bleed squares; the adaptive foreground is also full
bleed (108 units) so the launcher mask crops corners rather than shrinking the
picture into a frame. A mild unsharp pass keeps 48 px legible.
"""
from PIL import Image, ImageDraw, ImageFilter

SRC = (r"C:\Users\wjxfj\Documents\Tencent Files\3064018689\nt_qq\nt_data"
       r"\Pic\2026-12\Ori\53b167e76a2c22ed393acf147bd8a067.jpg")

SPECS = [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]

src = Image.open(SRC).convert("RGB")
w, h = src.size
side = min(w, h)
sq = src.crop(((w - side) // 2, (h - side) // 2, (w - side) // 2 + side, (h - side) // 2 + side))


def sharpen(im, amount=0.6):
    return im.filter(ImageFilter.UnsharpMask(radius=1.2, percent=int(amount * 100), threshold=2))


for dpi, size in SPECS:
    icon = sharpen(sq.resize((size, size), Image.LANCZOS))
    icon.save("app/res/mipmap-%s/ic_launcher.png" % dpi)
    # adaptive foreground: same art, full bleed, on a transparent canvas
    fg = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    fg.paste(icon.convert("RGBA"), (0, 0))
    fg.save("app/res/mipmap-%s/ic_fg.png" % dpi)

# background tone: mean of the outer frame, pushed a little darker
side_px = src.size[0]
border = []
for bx, by in ((0, 0), (side_px - 48, 0)):
    for x in range(bx, bx + 48, 4):
        for y in range(by, by + 48, 4):
            border.append(src.getpixel((x, y))[:3])
ar = sum(p[0] for p in border) / len(border)
ag = sum(p[1] for p in border) / len(border)
ab = sum(p[2] for p in border) / len(border)
bg = (int(ar), int(ag), int(ab))
print("bg", bg, "#%02X%02X%02X" % bg)
with open("app/res/values/colors.xml", "w", encoding="utf-8") as f:
    f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
            '    <color name="ic_launcher_bg">#%02X%02X%02X</color>\n</resources>\n' % bg)

# Wallpaper picker cover: a full-size snap instead of the 192 px launcher icon,
# which the system would otherwise blow up into a blurry card.
import os
os.makedirs("app/res/drawable-nodpi", exist_ok=True)
sharpen(sq.resize((720, 720), Image.LANCZOS), 0.4).save(
    "app/res/drawable-nodpi/wallpaper_cover.png")

# ---- contact sheet: square vs circular mask at three sizes
sheet = Image.new("RGB", (900, 420), (18, 18, 20))
d = ImageDraw.Draw(sheet)
x = 40
for size in (192, 96, 48):
    sq_i = sharpen(sq.resize((size, size), Image.LANCZOS))
    sheet.paste(sq_i, (x, 60))
    d.text((x, 40), "square %d" % size, fill=(150, 150, 155))
    # circle mask
    mask = Image.new("L", (size * 4, size * 4), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, size * 4 - 1, size * 4 - 1], fill=255)
    mask = mask.resize((size, size), Image.LANCZOS)
    circ = Image.new("RGB", (size, size), bg)
    circ.paste(sq_i, (0, 0), mask)
    sheet.paste(circ, (x, 290))
    d.text((x, 272), "circle %d" % size, fill=(150, 150, 155))
    x += size + 60
sheet = sheet.resize((900, 420), Image.LANCZOS)
sheet.save("app/icon_sheet.png")
print("icons written")
