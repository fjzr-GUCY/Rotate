package com.still.app;

import android.view.Choreographer;

import java.util.ArrayList;

/**
 * A single Choreographer loop shared by every animated widget, plus a small
 * critically-ish damped spring. One vsync, one pass, no ValueAnimator overhead.
 */
final class Motion {

    interface Frame {
        /** @return true to keep ticking */
        boolean onFrame(float dt);
    }

    private static final ArrayList<Frame> FRAMES = new ArrayList<>();
    private static Choreographer.FrameCallback callback;
    private static long lastNs;

    static void add(Frame f) {
        if (!FRAMES.contains(f)) FRAMES.add(f);
        kick();
    }

    static void remove(Frame f) {
        FRAMES.remove(f);
    }

    private static void kick() {
        if (callback != null) return;
        lastNs = 0L;
        callback = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long ns) {
                float dt;
                if (lastNs == 0L) dt = 1f / 60f;
                else dt = (ns - lastNs) / 1e9f;
                lastNs = ns;
                if (dt > 0.05f) dt = 0.05f;

                for (int i = FRAMES.size() - 1; i >= 0; i--) {
                    Frame f = FRAMES.get(i);
                    boolean keep;
                    try {
                        keep = f.onFrame(dt);
                    } catch (RuntimeException e) {
                        keep = false;
                    }
                    if (!keep) FRAMES.remove(i);
                }
                if (FRAMES.isEmpty()) {
                    callback = null;
                    lastNs = 0L;
                } else {
                    Choreographer.getInstance().postFrameCallback(callback);
                }
            }
        };
        Choreographer.getInstance().postFrameCallback(callback);
    }

    /** Dry, fast spring with a hint of overshoot when you release. */
    static final class Spring {
        float x, v, target;
        float k = 460f, c = 30f;

        Spring(float initial) {
            x = target = initial;
        }

        void to(float t) {
            target = t;
        }

        void jump(float t) {
            x = target = t;
            v = 0f;
        }

        boolean settled() {
            return Math.abs(x - target) < 0.0008f && Math.abs(v) < 0.004f;
        }

        /** @return true while still moving */
        boolean step(float dt) {
            float t = 0f;
            while (t < dt) {
                float h = Math.min(dt - t, 1f / 300f);
                float a = -k * (x - target) - c * v;
                v += a * h;
                x += v * h;
                t += h;
            }
            if (settled()) {
                x = target;
                v = 0f;
                return false;
            }
            return true;
        }
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** Shortest signed difference between two angles, in degrees. */
    static float angleDelta(float from, float to) {
        float diff = (to - from) % 360f;
        if (diff > 180f) diff -= 360f;
        if (diff < -180f) diff += 360f;
        return diff;
    }
}
