"""Two negative cases: something that is not a config, and a config missing a picture."""
import json
import os
import shutil
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))

with zipfile.ZipFile(os.path.join(HERE, "bad.zip"), "w", zipfile.ZIP_STORED) as z:
    z.writestr("scene.json", json.dumps({"hello": "world"}))

stage = os.path.join(HERE, "stage-miss")
if os.path.isdir(stage):
    shutil.rmtree(stage)
os.makedirs(stage)
shutil.copyfile(os.path.join(HERE, "stage", "obj-01.bin"), os.path.join(stage, "obj-01.bin"))

scene = {
    "v": 3, "sel": -1, "ctr": 0, "lk": 0,
    "bg": {"h": 220.0, "t": 0.9, "s": 0.45,
           "g": [[0.0, 0.0, -16777216], [1.0, 1.0, -16777216]],
           "z": 1.0, "x": 0.0, "y": 0.0, "r": 0.0, "b": 0.0, "img": ""},
    "objs": [
        {"f": "obj-01.bin", "z": 0.3, "x": 0.0, "y": -0.1, "r": 0.0,
         "cx": 0.0, "cy": 0.0, "ax": 0, "gy": 1, "ti": 0, "g": 1.0, "op": 1.0},
        {"f": "obj-99.bin", "z": 0.3, "x": 0.0, "y": 0.15, "r": 0.0,
         "cx": 0.0, "cy": 0.0, "ax": 0, "gy": 1, "ti": 0, "g": 1.0, "op": 1.0},
    ],
}
with zipfile.ZipFile(os.path.join(HERE, "miss.zip"), "w", zipfile.ZIP_STORED) as z:
    z.write(os.path.join(stage, "obj-01.bin"), "obj-01.bin")
    z.writestr("scene.json", json.dumps(scene, ensure_ascii=False))
print("ok")
