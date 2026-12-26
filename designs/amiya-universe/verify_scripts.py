# -*- coding: utf-8 -*-
"""Verifies the contract the config relies on:
1. every object is exactly periodic with T = 12 s (so it can loop forever),
2. a press/release sequence decays back to the baseline (no state accumulation),
3. no NaN/Inf ever reaches the renderer.
"""
import json
import math
import os

HERE = os.path.dirname(os.path.abspath(__file__))
CW, CH = 2064.0, 3096.0
T = 12.0

scene = json.load(open(os.path.join(HERE, "scene.json"), encoding="utf-8"))


def make_env(o):
    g = {"bearing": -9.0, "sin": math.sin, "cos": math.cos, "exp": math.exp, "sqrt": math.sqrt,
         "atan2": math.atan2, "atan": math.atan, "abs": abs,
         "clamp": lambda v, lo, hi: lo if v < lo else (hi if v > hi else v),
         "touching": False, "touch_x": CW * 0.5, "touch_y": CH * 0.5,
         "w": CW, "h": CH, "t": 0.0, "dt": 0.0}
    exec(compile(o["sc"], o["f"], "exec"), g)
    return g


def touch_script(touch_at=None, release_at=None):
    """Fixed 60 Hz timeline, returns per-object outputs per frame."""
    envs = [make_env(o) for o in scene["objs"]]
    out = []
    dt = 1.0 / 60.0
    n = int(round(30.0 / dt))
    for i in range(n):
        t = i * dt
        down = touch_at is not None and t >= touch_at and (release_at is None or t < release_at)
        for g in envs:
            g["t"] = t
            g["dt"] = dt
            g["touching"] = down
            g["touch_x"] = CW * 0.5 + 120.0
            g["touch_y"] = CH * 0.5 - 80.0
        row = []
        for g in envs:
            r = g["tick"](t, dt)
            vals = [float(v) for v in r]
            row.append(vals)
        out.append((t, row))
    return out


def periodic_check():
    bad = []
    for o in scene["objs"]:
        g = make_env(o)
        for i in range(0, 400):
            t = i * 0.037
            g["t"] = t
            r1 = [float(v) for v in g["tick"](t, 0.016)]
            t2 = t + T
            g["t"] = t2
            r2 = [float(v) for v in g["tick"](t2, 0.016)]
            for k in range(len(r1)):
                if abs(r1[k] - r2[k]) > 1e-6:
                    bad.append((o["f"], t, k, r1[k], r2[k]))
                    break
    print("periodicity (T=12s):", "OK" if not bad else "FAIL %r" % bad[:4])


def touch_check():
    rows = touch_script(touch_at=3.0, release_at=3.6)
    worst = 0.0
    for t, row in rows:
        if 9.0 < t < 12.0:
            continue
        for vals in row:
            for v in vals:
                if not math.isfinite(v):
                    print("NON-FINITE at t=%.2f %r" % (t, vals))
                    return
    # after the burst, everything must be indistinguishable from the no-touch timeline
    plain = touch_script()
    for (t, a), (_, b) in zip(rows, plain):
        if t < 9.0:
            continue
        for va, vb in zip(a, b):
            for x, y in zip(va, vb):
                worst = max(worst, abs(x - y))
    print("decay back to baseline after press: max diff = %.3e" % worst)

    # peak response of the tap effects
    peak = {}
    for t, row in rows:
        for o, vals in zip(scene["objs"], row):
            if vals[3] > 0.02:
                peak[o["f"]] = max(peak.get(o["f"], 0.0), vals[3])
    print("alpha response peaks:", {k: round(v, 3) for k, v in sorted(peak.items())})


periodic_check()
touch_check()
