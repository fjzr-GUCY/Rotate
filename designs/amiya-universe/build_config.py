# -*- coding: utf-8 -*-
"""Builds the 'Amiya · 于万千宇宙之中' style Rotate scene: layers, scripts, scene.json, zip.

Run:  python build_config.py
Out:  layers/obj-*.bin, scene.json, rotate-amiya-universe.zip
"""
import io
import json
import os
import zipfile

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "src")
LAYERS = os.path.join(HERE, "layers")

# canvas the scene was composed for (this tablet): 2064 x 3096
CW, CH = 2064.0, 3096.0

# every periodic motion in this config is a sum of sines whose periods divide T,
# so the whole picture is exactly periodic with T seconds and can loop forever.
T = 12.0
P = "6.283185307179586"


def load(name, crop=True, shrink=None):
    im = Image.open(os.path.join(SRC, name)).convert("RGBA")
    if crop:
        box = im.getchannel("A").getbbox()
        if box:
            im = im.crop(box)
    if shrink:
        w, h = im.size
        k = min(1.0, shrink / float(max(w, h)))
        if k < 1.0:
            im = im.resize((max(1, int(w * k)), max(1, int(h * k))), Image.LANCZOS)
    return im


def put(im, slot):
    path = os.path.join(LAYERS, slot)
    im.save(path, "PNG")
    return path


# ---------------------------------------------------------------- scripts
def script_shard(x, y, ph):
    return """T = {T}
P = {P}
X = {x}
Y = {y}
PH = {ph}

def tick(t, dt):
    a = P * t / T
    dx = X * w + 10.0 * sin(a * 2.0 + PH)
    dy = Y * h + 18.0 * sin(a + PH) + 5.0 * sin(a * 3.0 + PH)
    rot = 4.0 * sin(a + PH + 0.5) + 1.2 * sin(a * 2.0 + PH)
    al = 0.66 + 0.18 * sin(a * 2.0 + PH) + 0.06 * sin(a * 5.0 + PH)
    return dx, dy, rot, al
""".format(T=T, P=P, x=x, y=y, ph=ph)


def script_star(x, y, ph, sp, size):
    return """T = {T}
P = {P}
X = {x}
Y = {y}
PH = {ph}
SP = {sp}

def tick(t, dt):
    a = P * t / T
    dx = X * w + 5.0 * sin(a * 2.0 + PH)
    dy = Y * h + 7.0 * sin(a * 3.0 + PH)
    al = (0.30 + 0.62 * (0.5 + 0.5 * sin(a * SP + PH))) * {sz}
    return dx, dy, 0.0, al
""".format(T=T, P=P, x=x, y=y, ph=ph, sp=sp, sz=size)


def script_bokeh(x, y, ph, sz):
    return """T = {T}
P = {P}
X = {x}
Y = {y}
PH = {ph}

def tick(t, dt):
    a = P * t / T
    dx = X * w + 24.0 * sin(a + PH)
    dy = Y * h + 16.0 * sin(a * 2.0 + PH)
    al = (0.10 + 0.07 * (0.5 + 0.5 * sin(a * 2.0 + PH))) * {sz}
    return dx, dy, 0.0, al
""".format(T=T, P=P, x=x, y=y, ph=ph, sz=sz)


def script_ring(delay):
    return """T = {T}
P = {P}
D = {d}
t0 = -1000.0
armed = False
gx = 0.0
gy = 0.0

def tick(t, dt):
    global t0, armed, gx, gy
    if touching:
        if not armed:
            armed = True
            t0 = t
            gx = touch_x - w * 0.5
            gy = touch_y - h * 0.5
    else:
        armed = False
    age = t - t0 - D
    if age > 0.0:
        if age < 1.8:
            e = exp(-3.4 * age)
            return gx, gy, 0.0, 0.78 * e
    return 0.0, 0.0, 0.0, 0.0
""".format(T=T, P=P, d=delay)


SCRIPT_BG = """T = {T}
P = {P}

def tick(t, dt):
    a = P * t / T
    # 陀螺仪与幅度仍是 100：这里再把 bearing 反向补偿 85%%，让星幕只轻轻摆，
    # 免得整幅背景跟着旋转把四角露到屏幕外（删掉 rot 项就是完全世界锁定）。
    return 0.0, 9.0 * sin(a), -0.85 * bearing, 1.0
""".format(T=T, P=P)

SCRIPT_GLOW = """T = {T}
P = {P}

def tick(t, dt):
    a = P * t / T
    al = 0.58 + 0.16 * sin(a) + 0.06 * sin(a * 3.0 + 0.8)
    return 0.0, 6.0 * sin(a + 0.7), 0.0, al
""".format(T=T, P=P)

SCRIPT_CHAR = """T = {T}
P = {P}
t0 = -1000.0
armed = False

def tick(t, dt):
    global t0, armed
    if touching:
        if not armed:
            armed = True
            t0 = t
    else:
        armed = False
    a = P * t / T
    dy = 5.0 * sin(a * 2.0) + 1.8 * sin(a + 0.6)
    rot = 0.30 * sin(a + 0.9) + 0.10 * sin(a * 3.0 + 0.4)
    if touching:
        lean = clamp((touch_x - w * 0.5) / w, -0.5, 0.5)
        rot = rot + lean * 1.1
    age = t - t0
    if age > 0.0:
        if age < 5.0:
            k = exp(-2.6 * age)
            dy = dy - 20.0 * k * sin(9.0 * age)
            rot = rot + 0.85 * k * sin(7.0 * age)
    return 0.0, dy, rot, 1.0
""".format(T=T, P=P)

SCRIPT_FLASH = """t0 = -1000.0
armed = False
gx = 0.0
gy = 0.0

def tick(t, dt):
    global t0, armed, gx, gy
    if touching:
        if not armed:
            armed = True
            t0 = t
            gx = touch_x - w * 0.5
            gy = touch_y - h * 0.5
    else:
        armed = False
    age = t - t0
    if age > 0.0:
        if age < 1.2:
            e = exp(-5.2 * age)
            return gx, gy, 6.0 * age, 0.92 * e
    return 0.0, 0.0, 0.0, 0.0
"""

SCRIPT_FOLLOW = """def tick(t, dt):
    if touching:
        return touch_x - w * 0.5, touch_y - h * 0.5, 0.0, 0.70
    return 0.0, 0.0, 0.0, 0.0
"""

# ---------------------------------------------------------------- shaders
FX_BG = """vec2 warp(vec2 uv) {
    float w1 = 6.283185307 * uTime / 12.0;
    vec2 c = uv - 0.5;
    c *= (1.0 - 0.006 + 0.006 * sin(w1));
    c.x += 0.003 * sin(w1);
    c.y += 0.002 * sin(w1 * 2.0);
    return c + 0.5;
}"""

FX_CHAR = """vec2 warp(vec2 uv) {
    float w1 = 6.283185307 * uTime / 12.0;
    vec2 c = uv - vec2(0.5, 0.62);
    c *= (1.0 - 0.0035 + 0.0035 * sin(w1 * 2.0));
    return c + vec2(0.5, 0.62);
}"""

# ---------------------------------------------------------------- layers
def main():
    os.makedirs(LAYERS, exist_ok=True)

    bg = load("bg.png", crop=False)
    glow = load("glow.png", crop=False, shrink=1100)
    char = load("char.png", crop=True, shrink=1400)
    shard = load("shard.png", crop=True, shrink=560)
    star = load("star.png", crop=True, shrink=384)
    ring = load("ring.png", crop=True, shrink=1024)
    flash = load("flash.png", crop=True, shrink=1024)
    bokeh = load("bokeh.png", crop=True, shrink=320)

    slots = {
        "bg": ("obj-01.bin", bg),
        "glow": ("obj-02.bin", glow),
        "char": ("obj-03.bin", char),
        "shard": ("obj-04.bin", shard),
        "star": ("obj-05.bin", star),
        "ring": ("obj-06.bin", ring),
        "flash": ("obj-07.bin", flash),
        "bokeh": ("obj-08.bin", bokeh),
    }
    for key, (name, im) in slots.items():
        put(im, name)

    def zoom(key, target, axis="w"):
        im = slots[key][1]
        native = im.size[0] if axis == "w" else im.size[1]
        return round(target / float(native), 5)

    objs = []

    def add(key, z, script, fx="", op=1.0, x=0.0, y=0.0, note=""):
        objs.append({
            "f": slots[key][0],
            "z": z,
            "x": x,             # 屏幕像素，相对屏幕中心的位移；0 = 正中心
            "y": y,
            "r": 0.0,
            "cx": 0.0,          # 旋转中心：屏幕像素偏移；0 = 屏幕正中心
            "cy": 0.0,
            "ax": 0,
            "gy": 1,            # 陀螺仪
            "ti": 0,
            "g": 1.0,           # 幅度 100
            "tx": 0.22,
            "ty": 0.22,
            "op": op,
            "sc": script,
            "so": 1,
            "fc": fx,
            "fo": 1 if fx else 0,
            "_note": note,
        })

    add("bg", zoom("bg", CW * 1.15), SCRIPT_BG, FX_BG, note="星幕：缓慢上浮 + 着色器呼吸缩放")
    add("glow", zoom("glow", 1760), SCRIPT_GLOW, note="角色背后的青蓝辉光")
    for i, (x, y, ph) in enumerate([(-0.33, -0.22, 0.0), (0.34, -0.16, 1.7),
                                    (-0.36, 0.26, 3.1), (0.33, 0.32, 4.6)]):
        add("shard", zoom("shard", 430, "h"), script_shard(x, y, ph),
            note="悬浮水晶碎片 %d" % (i + 1))
    for i, (x, y, ph, sp) in enumerate([(-0.30, -0.34, 0.4, 4.0), (0.28, -0.31, 2.2, 3.0),
                                        (-0.10, -0.42, 4.1, 5.0)]):
        add("star", zoom("star", 200), script_star(x, y, ph, sp, 0.9),
            note="星尘闪烁 %d（角色之后）" % (i + 1))
    add("char", zoom("char", 2260, "h"), SCRIPT_CHAR, FX_CHAR, note="角色：呼吸 + 点击回弹")
    for i, (x, y, ph, sp) in enumerate([(0.36, -0.05, 1.1, 3.0), (-0.38, 0.08, 2.9, 4.0),
                                        (0.30, 0.20, 5.3, 5.0)]):
        add("star", zoom("star", 200), script_star(x, y, ph, sp, 0.75),
            note="星尘闪烁 %d（角色之前）" % (i + 4))
    for i, (x, y, ph, tgt) in enumerate([(-0.34, 0.30, 0.8, 360), (0.36, 0.36, 2.4, 520),
                                         (0.20, -0.40, 4.0, 300)]):
        add("bokeh", zoom("bokeh", tgt), script_bokeh(x, y, ph, 1.0),
            note="前景柔光斑 %d" % (i + 1))
    for i, (delay, tgt) in enumerate([(0.00, 520), (0.10, 780), (0.22, 1040)]):
        add("ring", zoom("ring", tgt), script_ring(delay),
            note="点击光环 %d（延迟 %.2fs）" % (i + 1, delay))
    add("flash", zoom("flash", 1150), SCRIPT_FLASH, note="点击星芒爆闪")
    add("star", zoom("star", 190), SCRIPT_FOLLOW, note="指尖星点")

    for o in objs:
        o.pop("_note", None)

    def c(v):
        return v - 0x100000000 if v > 0x7FFFFFFF else v

    scene = {
        "v": 3,
        "sel": -1,
        "ctr": 0,
        "lk": 0,
        # the screen this composition was drawn for; the phone rescales object
        # sizes by its own height ratio so the picture looks the same there
        "sw": int(CW),
        "sh": int(CH),
        "bg": {
            "h": 220.0, "t": 0.90, "s": 0.45,
            "g": [[0.0, 0.0, c(0xFF05070D)], [0.55, 0.45, c(0xFF0A1220)],
                  [1.0, 1.0, c(0xFF05070D)]],
            "z": 1.0, "x": 0.0, "y": 0.0, "r": 0.0, "b": 0.0, "img": "",
        },
        "objs": objs,
    }

    raw = json.dumps(scene, ensure_ascii=False, indent=1).encode("utf-8")
    with open(os.path.join(HERE, "scene.json"), "wb") as f:
        f.write(raw)

    out = os.path.join(HERE, "rotate-amiya-universe.zip")
    with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
        for key, (name, im) in slots.items():
            z.write(os.path.join(LAYERS, name), name)
        z.writestr("scene.json", raw)

    print("objects:", len(objs))
    for key, (name, im) in slots.items():
        print("  %-9s %-10s %s" % (key, name, im.size))
    print("zip:", out, "%.2f MB" % (os.path.getsize(out) / 1048576.0))


if __name__ == "__main__":
    main()
