"""Mock of the Rotate v2 panel at 3x density, using the same dp values as the Java code."""
import math
import random
from PIL import Image, ImageDraw, ImageFont, ImageFilter

D = 3.0
W, H = int(360 * D), int(780 * D)
F = "C:/Windows/Fonts/"
REG, LIGHT, MED, MONO = "msyh.ttc", "msyhl.ttc", "msyhbd.ttc", "consola.ttf"


def dp(v):
    return v * D


def font(name, size_sp):
    return ImageFont.truetype(F + name, int(round(size_sp * D)))


base = Image.new("RGBA", (W, H), (7, 7, 8, 255))


def put(fn):
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    fn(ImageDraw.Draw(layer))
    base.alpha_composite(layer)


def text(dr, xy, s, f, fill, anchor="la", spacing=0.0):
    if spacing == 0.0:
        dr.text(xy, s, font=f, fill=fill, anchor=anchor)
        return
    widths = [dr.textlength(ch, font=f) for ch in s]
    total = sum(widths) + spacing * f.size * (len(s) - 1)
    x = xy[0] - (total / 2 if anchor[0] == "m" else (total if anchor[0] == "r" else 0))
    for ch, w in zip(s, widths):
        dr.text((x, xy[1]), ch, font=f, fill=fill, anchor="l" + anchor[1])
        x += w + spacing * f.size


# photo at native size (1200x1600) on a 1080x2340 glass
PW, PH = 1200, 1600
photo = Image.new("RGB", (PW, PH))
pd = ImageDraw.Draw(photo)
for y in range(PH):
    t = (y / PH) ** 1.5
    pd.line([(0, y), (PW, y)], fill=(int(250 - 200 * t), int(180 - 140 * t), int(130 - 70 * t)))
for i in range(150, 0, -1):
    a = (1 - i / 150) ** 2.2
    pd.ellipse([PW * 0.58 - i * 2.6, PH * 0.36 - i * 2.6, PW * 0.58 + i * 2.6, PH * 0.36 + i * 2.6],
               fill=(int(255 * (0.55 + 0.45 * a)), int(238 * (0.5 + 0.5 * a)), int(206 * (0.45 + 0.55 * a))))
random.seed(11)
for yy, col in [(0.58, (86, 78, 112)), (0.70, (58, 54, 88)), (0.82, (32, 31, 52))]:
    pts, x, y = [(0, PH)], 0, PH * yy
    while x < PW:
        pts.append((x, y))
        x += random.randint(70, 160)
        y += random.uniform(-70, 55)
    pts += [(PW, PH)]
    pd.polygon(pts, fill=col)
px = photo.load()
for _ in range(26000):
    x, y = random.randrange(PW), random.randrange(PH)
    r, g, b = px[x, y]
    n = random.randint(-8, 8)
    px[x, y] = (max(0, min(255, r + n)), max(0, min(255, g + n)), max(0, min(255, b + n)))
photo = photo.filter(ImageFilter.GaussianBlur(0.4))

ph = photo.convert("RGBA").rotate(-12, resample=Image.BICUBIC, expand=True)
framed = Image.new("RGBA", (ph.width + 2, ph.height + 2), (0, 0, 0, 0))
framed.alpha_composite(ph, (1, 1))
ImageDraw.Draw(framed).rectangle([0, 0, framed.width - 1, framed.height - 1],
                                outline=(255, 255, 255, 34), width=1)
base.alpha_composite(framed, (int(W / 2 - framed.width / 2), int(H / 2 - framed.height / 2)))


def vignette(dr):
    R = math.hypot(W, H) * 0.60
    for i in range(44):
        t = i / 43
        rr = R * (1 - t * 0.55)
        dr.ellipse([W / 2 - rr, H / 2 - rr, W / 2 + rr, H / 2 + rr], fill=(0, 0, 0, 2))


put(vignette)


def scrim(dr):
    hgt = dp(168)
    for y in range(int(hgt)):
        t = y / hgt
        dr.line([(0, y), (W, y)], fill=(0, 0, 0, int(217 * (1 - t) ** 1.3)))


put(scrim)


def topbar(dr):
    text(dr, (dp(20), dp(15)), "ROTATE", font(MED, 10.2), (255, 255, 255, 145), spacing=0.42)
    text(dr, (dp(20), dp(15) + dp(15.2)), "1200×1600  ·  6.71″  ·  170 mm", font(MONO, 10.4),
         (255, 255, 255, 78))
    text(dr, (W - dp(20), dp(15)), "-12.4°", font(MONO, 12.2), (255, 255, 255, 145), anchor="ra")


put(topbar)

# ---------------------------------------------------------------- dock
m, pad = dp(14), dp(12)
dw = W - 2 * m
PAD_T, PAD_B = dp(10), dp(12)
preset_h, header_h, row_h, btn_h = dp(34), dp(34), dp(38), dp(46)
gap1, gap2 = dp(8), dp(8)
body_zoom = dp(2) + row_h + dp(4)
dh = PAD_T + preset_h + gap1 + header_h + body_zoom + header_h + header_h + gap2 + btn_h + PAD_B
dx0, dy0 = m, H - dp(20) - dh
ix, iw = dx0 + pad, dw - 2 * pad


def plate(dr):
    dr.rounded_rectangle([dx0, dy0, dx0 + dw, dy0 + dh], radius=dp(27),
                         fill=(10, 10, 12, 232), outline=(255, 255, 255, 28), width=1)


put(plate)

# preset bar
sy = dy0 + PAD_T


def presets(dr):
    dr.rounded_rectangle([ix, sy, ix + iw, sy + preset_h], radius=preset_h / 2,
                         fill=(255, 255, 255, 13), outline=(255, 255, 255, 19), width=1)
    cell = iw / 3
    dr.rounded_rectangle([ix + dp(3), sy + dp(3), ix + cell - dp(3), sy + preset_h - dp(3)],
                         radius=(preset_h - dp(6)) / 2, fill=(255, 255, 255, 40))
    for i, lb in enumerate(["原始", "铺满", "容纳"]):
        a = 242 if i == 0 else 100
        text(dr, (ix + i * cell + cell / 2, sy + preset_h / 2 + dp(0.4)), lb, font(MED, 12.4),
             (255, 255, 255, a), anchor="mm")


put(presets)

chev_y = None


def header(dr, y, title, summary, open_):
    text(dr, (ix, y + header_h / 2), title, font(MED, 12.6), (255, 255, 255, 242), anchor="lm",
         spacing=0.06)
    cx = ix + iw - dp(6)
    text(dr, (cx, y + header_h / 2), summary, font(MONO, 10.8), (255, 255, 255, 140), anchor="rm")
    # chevron
    px, py = ix + iw - dp(6) + dp(2), y + header_h / 2 - dp(6)
    if open_:
        dr.line([px + dp(2.6), py + dp(4.8), px + dp(6), py + dp(7.9)], fill=(255, 255, 255, 140), width=2)
        dr.line([px + dp(6), py + dp(7.9), px + dp(9.4), py + dp(4.8)], fill=(255, 255, 255, 140), width=2)
    else:
        dr.line([px + dp(2.6), py + dp(7.6), px + dp(6), py + dp(4.4)], fill=(255, 255, 255, 140), width=2)
        dr.line([px + dp(6), py + dp(4.4), px + dp(9.4), py + dp(7.6)], fill=(255, 255, 255, 140), width=2)


zy = sy + preset_h + gap1
# summary width must leave room for the chevron
sum_right = ix + iw - dp(22)


def header_at(dr, y, title, summary, open_):
    text(dr, (ix, y + header_h / 2), title, font(MED, 12.6), (255, 255, 255, 242), anchor="lm",
         spacing=0.06)
    text(dr, (sum_right, y + header_h / 2), summary, font(MONO, 10.8), (255, 255, 255, 140), anchor="rm")
    px, py = ix + iw - dp(12), y + header_h / 2
    if open_:
        dr.line([px, py - dp(2.2), px + dp(3.4), py + dp(1.4)], fill=(255, 255, 255, 145), width=2)
        dr.line([px + dp(3.4), py + dp(1.4), px + dp(6.8), py - dp(2.2)], fill=(255, 255, 255, 145), width=2)
    else:
        dr.line([px, py - dp(1.4), px + dp(3.4), py + dp(2.2)], fill=(255, 255, 255, 145), width=2)
        dr.line([px + dp(3.4), py + dp(2.2), px + dp(6.8), py - dp(1.4)], fill=(255, 255, 255, 145), width=2)


def headers(dr):
    header_at(dr, zy, "缩放", "1.00000×", True)
    header_at(dr, zy + header_h + body_zoom, "偏移", "+0.0%  +0.0%", False)
    header_at(dr, zy + header_h + body_zoom + header_h, "旋转", "+0.0°", False)


put(headers)

# zoom row
ry = zy + header_h + dp(2)
track_y = ry + row_h - dp(13)
x0 = ix + dp(20) + dp(13) + dp(6.2)
x1 = ix + iw - dp(76) - dp(8) - dp(13) - dp(6.2)


def row(dr):
    text(dr, (ix + dp(10), track_y), "×", font(MONO, 10.4), (255, 255, 255, 77), anchor="mm")
    dr.line([x0, track_y, x1, track_y], fill=(255, 255, 255, 30), width=int(dp(2.2)))
    dr.line([x0, track_y, x1, track_y], fill=(255, 255, 255, 235), width=int(dp(2.2)))
    mx = x0 + (x1 - x0) * (math.log10(1.0) - math.log10(0.02)) / (math.log10(4) - math.log10(0.02))
    dr.ellipse([mx - dp(1.15), track_y - dp(1.15), mx + dp(1.15), track_y + dp(1.15)],
               fill=(255, 255, 255, 50))
    dr.ellipse([mx - dp(6.2), track_y - dp(6.2), mx + dp(6.2), track_y + dp(6.2)], fill=(255, 255, 255, 255))


put(row)


def field(dr, x, y, w, val, size=10.6):
    dr.rounded_rectangle([x, y, x + w, y + dp(28)], radius=dp(8), fill=(255, 255, 255, 20),
                         outline=(255, 255, 255, 31), width=1)
    text(dr, (x + w / 2, y + dp(14) + dp(0.3)), val, font(MONO, size), (255, 255, 255, 242), anchor="mm")


put(lambda dr: field(dr, ix + iw - dp(76), ry + dp(5), dp(76), "1.00000"))

# buttons
by = dy0 + dh - PAD_B - btn_h
gapv = dp(8)
bw = (iw - 2 * gapv) / 3


def buttons(dr):
    dr.rounded_rectangle([ix, by, ix + bw, by + btn_h], radius=btn_h / 2, fill=(247, 247, 248, 253))
    text(dr, (ix + bw / 2, by + btn_h / 2 + dp(0.4)), "导入图片", font(MED, 13.2), (0, 0, 0, 236),
         anchor="mm", spacing=0.06)
    for i, lb in ((1, "锁定"), (2, "隐藏界面")):
        bx = ix + i * (bw + gapv)
        dr.rounded_rectangle([bx, by, bx + bw, by + btn_h], radius=btn_h / 2,
                             fill=(255, 255, 255, 16), outline=(255, 255, 255, 33), width=1)
        text(dr, (bx + bw / 2, by + btn_h / 2 + dp(0.4)), lb, font(REG, 13.2), (255, 255, 255, 242),
             anchor="mm", spacing=0.06)


put(buttons)

base.convert("RGB").save("app/preview_rotate.png")
print("dock height dp:", round(dh / D, 1), "px", dh)
