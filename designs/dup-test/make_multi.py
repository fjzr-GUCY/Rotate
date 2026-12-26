"""Second stress config: eight different pictures, one object each.

Paired with rotate-dup-test.zip (twelve objects on one picture) it shows what the
dedupe is worth: the same object count, different number of distinct decodes.
"""
import json
import math
import os
import shutil
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SRC = os.path.join(ROOT, "designs", "amiya-universe", "src")
OUT = os.path.join(HERE, "rotate-multi-test.zip")
STAGE = os.path.join(HERE, "stage-multi")

NAMES = ["bg.png", "char.png", "glow.png", "shard.png",
         "star.png", "ring.png", "flash.png", "bokeh.png"]


def main():
    if os.path.isdir(STAGE):
        shutil.rmtree(STAGE)
    os.makedirs(STAGE)
    objs = []
    for i, src in enumerate(NAMES):
        a = 2 * math.pi * i / len(NAMES)
        dest = "obj-%02d.bin" % (i + 1)
        shutil.copyfile(os.path.join(SRC, src), os.path.join(STAGE, dest))
        objs.append({
            "f": dest,
            "z": 0.16,
            "x": round(0.12 * math.cos(a), 3),
            "y": round(0.2 * math.sin(a), 3),
            "r": 0.0, "cx": 0.0, "cy": 0.0, "ax": 0,
            "gy": 1, "ti": 0, "g": 1.0, "tx": 0.22, "ty": 0.22, "op": 1.0,
            "sc": "def tick(t, dt):\n    return 0.0, 0.0, 6.0 * t + bearing, 1.0\n",
            "so": 1,
        })

    scene = {
        "v": 3, "sel": -1, "ctr": 0, "lk": 0,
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
        for name in ["scene.json"] + ["obj-%02d.bin" % (i + 1) for i in range(len(NAMES))]:
            z.write(os.path.join(STAGE, name), name)
    print(OUT, os.path.getsize(OUT), "bytes,", len(NAMES), "distinct pictures")


if __name__ == "__main__":
    main()
