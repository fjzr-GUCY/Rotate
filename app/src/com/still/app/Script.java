package com.still.app;

import java.util.ArrayList;

/**
 * One object's effect script, running.
 *
 * <p>Two engines answer the same question — "this frame, how far does the picture move,
 * how much does it turn, how transparent is it" — and the renderers cannot tell them
 * apart:
 *
 * <ul>
 *   <li><b>CPython</b>, when this APK carries it: real Python, so {@code import} and
 *       packages dropped into the plugin folder work.</li>
 *   <li><b>The built-in interpreter</b> ({@link MiniPy}), on ABIs whose APK has no
 *       CPython build: a subset of the same language, without imports.</li>
 * </ul>
 *
 * <p>A script that throws, loops too long or divides by zero is switched off and its
 * message kept, so the editor can say what went wrong and the scene keeps drawing.
 */
final class Script {

    private String source;

    /* built-in engine */
    private MiniPy.Instance inst;

    /* cpython engine */
    private int handle = -1;
    private boolean python;

    private boolean ready;
    String error;

    private long lastNs;
    private float clock;
    private final float[] last = new float[4];
    private final double[] env = new double[15];

    boolean ready() {
        return ready;
    }

    boolean matches(String code) {
        return code.equals(source);
    }

    boolean isPython() {
        return python;
    }

    boolean load(String code) {
        source = code;
        close();
        ready = false;
        error = null;
        lastNs = 0;
        clock = 0;
        last[0] = last[1] = last[2] = 0f;
        last[3] = 1f;

        // Real Python first: it is the fuller language, and the only one that imports.
        if (PyEngine.app() != null && PyEngine.ensure(PyEngine.app()) == null) {
            int h = PyEngine.newHandle();
            String bad = PyEngine.compile(h, code);
            if (bad == null) {
                handle = h;
                python = true;
                ready = true;
                return true;
            }
            // A syntax error stays a syntax error: falling back would hide it.
            PyEngine.drop(h);
            error = bad;
            return false;
        }

        try {
            MiniPy.Program p = MiniPy.compile(code);
            inst = new MiniPy.Instance(p);
            inst.runModule();
            if (!p.hasFunction("tick")) {
                error = "脚本需要 def tick(t, dt)";
                inst = null;
                return false;
            }
            inst.callInit();
            ready = true;
            return true;
        } catch (Throwable t) {
            error = message(t);
            inst = null;
            return false;
        }
    }

    void close() {
        if (handle > 0) PyEngine.drop(handle);
        handle = -1;
        python = false;
        inst = null;
        ready = false;
    }

    /** Runs one frame right now, for the "试跑" button. */
    String trial(double w, double h) {
        if (!ready) return error != null ? error : "脚本无法运行";
        try {
            if (python) {
                double[] e = envFor(0, 0.016, w, h, 0, 0, 0, w / 2, h / 2,
                        0, 0, 0, 1, 1, false);
                double[] r = PyEngine.tick(handle, e);
                if (r == null) return PyEngine.lastError();
                return "tick() 返回 (" + fmt(r[0]) + ", " + fmt(r[1]) + ", "
                        + fmt(r[2]) + ", " + fmt(r[3]) + ")";
            }
            inst.set("t", 0.0);
            inst.set("dt", 0.016);
            inst.set("w", w);
            inst.set("h", h);
            inst.set("bearing", 0.0);
            inst.set("lean_x", 0.0);
            inst.set("lean_y", 0.0);
            inst.set("pan_x", 0.0);
            inst.set("pan_y", 0.0);
            inst.set("rot", 0.0);
            inst.set("zoom", 1.0);
            inst.set("opacity", 1.0);
            inst.set("touch_x", w / 2);
            inst.set("touch_y", h / 2);
            inst.set("touching", Boolean.FALSE);
            Object r = inst.callTick(0, 0.016);
            return describe(r);
        } catch (Throwable t) {
            return message(t);
        }
    }

    /** Three decimals is plenty for a displacement in pixels. */
    private static String fmt(double v) {
        return String.valueOf(Math.round(v * 1000) / 1000.0);
    }

    private static String describe(Object r) {
        if (r == null) return "tick() 返回了 None：这一帧不会动";
        if (!(r instanceof ArrayList)) return "tick() 应该返回 (dx, dy)，现在是 " + MiniPy.str(r);
        return "tick() 返回 " + MiniPy.str(r);
    }

    /**
     * One frame.
     *
     * <p>The stage paints itself several times per vsync (the underlay carries the
     * pictures beneath a clip), so a call inside the same frame returns the values the
     * last one produced instead of stepping the clock twice.
     */
    void tick(SceneObject o, Scene.Frame f) {
        if (!ready) return;
        long now = f.ns;
        if (lastNs != 0 && now - lastNs < 3_000_000L) {
            write(o);
            return;
        }
        float dt = lastNs == 0 ? 1f / 60f : (now - lastNs) / 1e9f;
        lastNs = now;
        if (dt > 0.05f) dt = 0.05f;
        if (dt < 0f) dt = 0f;
        clock += dt;

        if (python) {
            double[] e = envFor(clock, dt, f.w, f.h, f.bearing, f.leanX, f.leanY,
                    f.touchX, f.touchY, o.panX * f.w, o.panY * f.h, o.rotation, o.zoom,
                    o.opacity, f.touching);
            double[] r = PyEngine.tick(handle, e);
            if (r == null) {
                error = PyEngine.lastError();
                ready = false;
                last[0] = last[1] = last[2] = 0f;
                last[3] = 1f;
            } else {
                last[0] = (float) r[0];
                last[1] = (float) r[1];
                last[2] = (float) r[2];
                last[3] = (float) Math.max(0, r[3]);
                error = null;
            }
            write(o);
            return;
        }

        try {
            inst.set("t", (double) clock);
            inst.set("dt", (double) dt);
            inst.set("w", (double) f.w);
            inst.set("h", (double) f.h);
            inst.set("bearing", (double) f.bearing);
            inst.set("lean_x", (double) f.leanX);
            inst.set("lean_y", (double) f.leanY);
            inst.set("touch_x", (double) f.touchX);
            inst.set("touch_y", (double) f.touchY);
            inst.set("touching", f.touching);
            inst.set("pan_x", (double) (o.panX * f.w));
            inst.set("pan_y", (double) (o.panY * f.h));
            inst.set("rot", (double) o.rotation);
            inst.set("zoom", (double) o.zoom);
            inst.set("opacity", (double) o.opacity);
            Object r = inst.callTick(clock, dt);
            read(r);
            error = null;
        } catch (Throwable t) {
            error = message(t);
            ready = false;
            last[0] = last[1] = last[2] = 0f;
            last[3] = 1f;
        }
        write(o);
    }

    /** The frame's environment, in the order the native side expects it. */
    private double[] envFor(double t, double dt, double w, double h, double bearing,
                            double lx, double ly, double tx, double ty,
                            double panX, double panY, double rot, double zoom,
                            double opacity, boolean touching) {
        env[0] = t;
        env[1] = dt;
        env[2] = w;
        env[3] = h;
        env[4] = bearing;
        env[5] = lx;
        env[6] = ly;
        env[7] = tx;
        env[8] = ty;
        env[9] = panX;
        env[10] = panY;
        env[11] = rot;
        env[12] = zoom;
        env[13] = opacity;
        env[14] = touching ? 1 : 0;
        return env;
    }

    private void read(Object r) {
        if (r == null) {
            last[0] = last[1] = last[2] = 0f;
            last[3] = 1f;
            return;
        }
        if (!(r instanceof ArrayList)) throw MiniPy.err("tick() 要返回 (dx, dy)");
        ArrayList<?> t = (ArrayList<?>) r;
        if (t.size() < 2) throw MiniPy.err("tick() 要返回 (dx, dy)");
        last[0] = fin(t.get(0), 0f);
        last[1] = fin(t.get(1), 0f);
        last[2] = t.size() > 2 ? fin(t.get(2), 0f) : 0f;
        last[3] = t.size() > 3 ? Math.max(0f, fin(t.get(3), 1f)) : 1f;
    }

    private static float fin(Object v, float fallback) {
        if (v == null) return fallback;
        double d = MiniPy.number(v);
        if (Double.isNaN(d) || Double.isInfinite(d)) return fallback;
        // a runaway number would put the picture somewhere no gesture can reach it
        return (float) Math.max(-200000, Math.min(200000, d));
    }

    private void write(SceneObject o) {
        o.sx = last[0];
        o.sy = last[1];
        o.srot = last[2];
        o.sop = last[3];
    }

    static String message(Throwable t) {
        String m = t.getMessage();
        if (m == null || m.isEmpty()) m = t.getClass().getSimpleName();
        return m;
    }
}
