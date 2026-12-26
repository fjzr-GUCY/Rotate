# -*- coding: utf-8 -*-
"""Renders a still frame of the scene straight from scene.json, so the layout can be
checked without installing anything: the same scripts are executed, only rotation is
dropped (a still cannot show it anyway)."""
import json
import math
import os
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
CW, CH = 2064, 3096


def main(t, out):
    scene = json.load(open(os.path.join(HERE, "scene.json"), encoding="utf-8"))
    canvas = Image.new("RGBA", (CW, CH), (5, 7, 13, 255))

    for o in scene["objs"]:
        img = Image.open(os.path.join(HERE, "layers", o["f"])).convert("RGBA")
        w = max(1, int(round(img.size[0] * o["z"])))
        h = max(1, int(round(img.size[1] * o["z"])))
        img = img.resize((w, h), Image.LANCZOS)

        g = {"bearing": -9.0, "sin": math.sin, "cos": math.cos, "exp": math.exp, "sqrt": math.sqrt,
             "atan2": math.atan2, "atan": math.atan, "abs": abs,
             "clamp": lambda v, lo, hi: lo if v < lo else (hi if v > hi else v),
             "touching": False, "touch_x": CW * 0.5, "touch_y": CH * 0.5,
             "w": float(CW), "h": float(CH), "t": 0.0, "dt": 0.0}
        exec(compile(o["sc"], o["f"], "exec"), g)
        g["w"], g["h"] = float(CW), float(CH)
        g["touch_x"], g["touch_y"] = CW * 0.5, CH * 0.5
        g["t"] = float(t)
        r = g["tick"](float(t), 0.016)
        dx, dy, _rot, al = [float(v) for v in r]
        al *= o["op"]
        if al <= 0.002:
            continue
        if al < 1.0:
            a = img.getchannel("A").point(lambda v: int(v * al))
            img.putalpha(a)
        cx = CW * 0.5 + o["x"] + dx
        cy = CH * 0.5 + o["y"] + dy
        canvas.alpha_composite(img, (int(round(cx - w / 2.0)), int(round(cy - h / 2.0))))

    small = canvas.resize((int(CW * 0.32), int(CH * 0.32)), Image.LANCZOS)
    small.convert("RGB").save(out, "PNG")
    print("wrote", out, small.size)


if __name__ == "__main__":
    main(float(sys.argv[1]) if len(sys.argv) > 1 else 0.0,
         sys.argv[2] if len(sys.argv) > 2 else "preview.png")
