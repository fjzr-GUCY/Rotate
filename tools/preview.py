"""Render a 1:1 mock of the Still UI using the same dp values as the Java code.

Purpose: verify layout proportions and give a preview without a device.
Every translucent element is composited on its own layer (PIL draws on RGBA by
replacement, not by blending).
"""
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


# --------------------------------------------------------------- ambience
def ambient(dr):
    cx, cy, r = W / 2, H * 0.46, max(W, H) * 0.72
    for i in range(48):
        t = i / 47
        rr = r * (1 - t)
        v = int(11 * (1 - t) ** 2)
        if v > 0:
            dr.ellipse([cx - rr, cy - rr, cx + rr, cy + rr], fill=(255, 255, 255, v))


put(ambient)
base = base.filter(ImageFilter.GaussianBlur(0.5))

# --------------------------------------------------------------- sample photo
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
for _ in range(30000):
    x, y = random.randrange(PW), random.randrange(PH)
    r, g, b = px[x, y]
    n = random.randint(-8, 8)
    px[x, y] = (max(0, min(255, r + n)), max(0, min(255, g + n)), max(0, min(255, b + n)))
photo = photo.filter(ImageFilter.GaussianBlur(0.4))

s = max(W / PW, H / PH)
ph = photo.resize((int(PW * s), int(PH * s)), Image.LANCZOS)
ph = ph.rotate(-17.5, resample=Image.BICUBIC, expand=True).convert("RGBA")
framed = Image.new("RGBA", (ph.width + 2, ph.height + 2), (0, 0, 0, 0))
framed.alpha_composite(ph, (1, 1))
ImageDraw.Draw(framed).rectangle([0, 0, framed.width - 1, framed.height - 1],
                                outline=(255, 255, 255, 34), width=1)
base.alpha_composite(framed, (int(W / 2 - framed.width / 2), int(H / 2 - framed.height / 2)))


# --------------------------------------------------------------- vignette
def vignette(dr):
    R = math.hypot(W, H) * 0.60
    for i in range(46):
        t = i / 45
        rr = R * (1 - t * 0.55)
        dr.ellipse([W / 2 - rr, H / 2 - rr, W / 2 + rr, H / 2 + rr], fill=(0, 0, 0, 2))


put(vignette)

# --------------------------------------------------------------- top scrim


def scrim(dr):
    hgt = dp(168)
    for y in range(int(hgt)):
        t = y / hgt
        a = int(217 * (1 - t) ** 1.3)
        dr.line([(0, y), (W, y)], fill=(0, 0, 0, a))


put(scrim)

# --------------------------------------------------------------- top bar
pad_x, pad_t = dp(20), dp(15)


def topbar(dr):
    text(dr, (pad_x, pad_t), "STILL", font(MED, 10.2), (255, 255, 255, 145), spacing=0.42)
    text(dr, (pad_x, pad_t + dp(10.2) + dp(7)), "6.71″  ·  170 mm", font(MONO, 10.4), (255, 255, 255, 78))
    text(dr, (W - pad_x, pad_t), "+32.4°", font(MONO, 12.2), (255, 255, 255, 145), anchor="ra")


put(topbar)

# --------------------------------------------------------------- dock
m, pad = dp(14), dp(12)
dw = W - 2 * m
seg_h, row_h, btn_h, gap1, gap2, pad_b = dp(37), dp(34), dp(46), dp(13), dp(11), dp(13)
dh = pad + seg_h + gap1 + row_h + gap2 + btn_h + pad_b
dx0, dy0 = m, H - dp(20) - dh
ix, iw = dx0 + pad, dw - 2 * pad


def dock_plate(dr):
    dr.rounded_rectangle([dx0, dy0, dx0 + dw, dy0 + dh], radius=dp(27),
                         fill=(10, 10, 12, 232), outline=(255, 255, 255, 28), width=1)


put(dock_plate)

sy = dy0 + pad


def segment(dr):
    dr.rounded_rectangle([ix, sy, ix + iw, sy + seg_h], radius=seg_h / 2,
                         fill=(255, 255, 255, 13), outline=(255, 255, 255, 19), width=1)


put(segment)

labels = ["对角线", "宽度", "铺满", "完整"]
cell, sel, ins = iw / 4, 2, dp(3)


def indicator(dr):
    dr.rounded_rectangle([ix + sel * cell + ins, sy + ins, ix + (sel + 1) * cell - ins, sy + seg_h - ins],
                         radius=(seg_h - 2 * ins) / 2, fill=(255, 255, 255, 40))


put(indicator)


def seg_labels(dr):
    for i, lb in enumerate(labels):
        a = 242 if i == sel else 100
        text(dr, (ix + i * cell + cell / 2, sy + seg_h / 2 + dp(0.4)), lb, font(MED, 12.4),
             (255, 255, 255, a), anchor="mm")


put(seg_labels)

ry = sy + seg_h + gap1
sy_mid = ry + row_h / 2
sx0 = ix + dp(34) + dp(12) + dp(6.4)
sx1 = ix + iw - dp(56) - dp(12) - dp(6.4)
tx = sx0 + (sx1 - sx0) * ((1.00 - 0.30) / (3.00 - 0.30))


def slider(dr):
    text(dr, (ix, sy_mid), "尺寸", font(MED, 10.4), (255, 255, 255, 78), anchor="lm", spacing=0.14)
    dr.line([sx0, sy_mid, sx1, sy_mid], fill=(255, 255, 255, 30), width=int(dp(2.4)))
    dr.line([sx0, sy_mid, tx, sy_mid], fill=(255, 255, 255, 235), width=int(dp(2.4)))
    dr.ellipse([tx - dp(1.1), sy_mid - dp(1.1), tx + dp(1.1), sy_mid + dp(1.1)], fill=(255, 255, 255, 50))


put(slider)


def halo(dr):
    for i in range(16, 0, -1):
        rr = dp(6.4) * 2.2 * i / 16
        dr.ellipse([tx - rr, sy_mid - rr, tx + rr, sy_mid + rr], fill=(255, 255, 255, 4))


def thumb(dr):
    dr.ellipse([tx - dp(6.4), sy_mid - dp(6.4), tx + dp(6.4), sy_mid + dp(6.4)], fill=(255, 255, 255, 255))


put(halo)
put(thumb)


def zoom_label(dr):
    text(dr, (ix + iw, sy_mid), "1.00×", font(MONO, 11), (255, 255, 255, 242), anchor="rm")


put(zoom_label)

by = ry + row_h + gap2
gapv = dp(8)
bw = (iw - 2 * gapv) / 3


def primary(dr):
    dr.rounded_rectangle([ix, by, ix + bw, by + btn_h], radius=btn_h / 2, fill=(247, 247, 248, 253))


def primary_label(dr):
    text(dr, (ix + bw / 2, by + btn_h / 2 + dp(0.4)), "导入图片", font(MED, 13.2), (0, 0, 0, 236),
         anchor="mm", spacing=0.06)


put(primary)
put(primary_label)


def ghosts(dr):
    for i in (1, 2):
        bx = ix + i * (bw + gapv)
        dr.rounded_rectangle([bx, by, bx + bw, by + btn_h], radius=btn_h / 2,
                             fill=(255, 255, 255, 16), outline=(255, 255, 255, 33), width=1)


def ghost_labels(dr):
    for i, lb in ((1, "锁定尺寸"), (2, "隐藏界面")):
        bx = ix + i * (bw + gapv)
        text(dr, (bx + bw / 2, by + btn_h / 2 + dp(0.4)), lb, font(REG, 13.2), (255, 255, 255, 242),
             anchor="mm", spacing=0.06)


put(ghosts)
put(ghost_labels)

out = base.convert("RGB")
out.save("app/preview_loaded.png")
print("preview ok", out.size)
