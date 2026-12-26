"""Builds a stress config: one picture, many objects.

Purpose is not beauty. It measures what the app does when a composition is made of
copies of a single file: before 1.0.9 every object decoded the file again and
uploaded its own texture, so twelve copies cost twelve bitmaps and twelve textures.
"""
import json
import math
import os
import shutil
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SRC = os.path.join(ROOT, "designs", "amiya-universe", "src", "star.png")
OUT = os.path.join(HERE, "rotate-dup-test.zip")
STAGE = os.path.join(HERE, "stage")

COUNT = 12
RADIUS = 0.13           # x/y are fractions of the canvas width/height, from the centre


def main():
    if os.path.isdir(STAGE):
        shutil.rmtree(STAGE)
    os.makedirs(STAGE)
    shutil.copyfile(SRC, os.path.join(STAGE, "obj-01.bin"))

    objs = []
    for i in range(COUNT):
        a = 2 * math.pi * i / COUNT
        j = {
            "f": "obj-01.bin",
            "z": 0.22,
            "x": round(RADIUS * math.cos(a), 2),
            "y": round(RADIUS * math.sin(a) * 1.6, 2),
            "r": round(math.degrees(a), 2),
            "cx": 0.0,
            "cy": 0.0,
            "ax": 0,
            "gy": 1,
            "ti": 0,
            "g": 1.0,
            "tx": 0.22,
            "ty": 0.22,
            "op": 1.0,
            # slow spin, so the frame loop is busy and the numbers mean something
            "sc": "def tick(t, dt):\n    return 0.0, 0.0, 6.0 * t + bearing, 1.0\n",
            "so": 1,
        }
        objs.append(j)

    scene = {
        "v": 3,
        "sel": -1,
        "ctr": 0,
        "lk": 0,
        "bg": {"h": 220.0, "t": 0.9, "s": 0.45,
               "g": [[0.0, 0.0, -16777216], [0.55, 0.5, -16053220], [1.0, 1.0, -16777216]],
               "z": 1.0, "x": 0.0, "y": 0.0, "r": 0.0, "b": 0.0, "img": ""},
        "objs": objs,
    }
    with open(os.path.join(STAGE, "scene.json"), "w", encoding="utf-8") as f:
        json.dump(scene, f, ensure_ascii=False)

    if os.path.exists(OUT):
        os.remove(OUT)
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_STORED) as z:
        for name in ("scene.json", "obj-01.bin"):
            z.write(os.path.join(STAGE, name), name)
    print(OUT, os.path.getsize(OUT), "bytes,", COUNT, "objects on one picture")


if __name__ == "__main__":
    main()
