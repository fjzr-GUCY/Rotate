package com.still.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * The stage: a stack of pictures pinned to the world, over a board pinned to the glass.
 *
 * <p>The bearing comes from the rotation vector as before — world-up in device
 * coordinates is the third row of R, and its angle on the glass is the turn that keeps
 * the pictures level. Each object applies that turn about <em>its own</em> centre of
 * rotation P:
 *
 * <pre>  screen = P + R(theta) * ( pan + (C - P) )</pre>
 *
 * <p>with C the screen centre. At theta = 0 this collapses to {@code C + pan}, so the
 * framing the user set is exactly where the picture sits when the device is upright;
 * as the device turns, the picture swings around P instead of the glass centre.
 */
public final class StageView extends View implements SensorEventListener {

    public static final int PRESET_RAW = 0;
    public static final int PRESET_FILL = 1;
    public static final int PRESET_CONTAIN = 2;

    public static final float ZOOM_MIN = 0.00001f;
    public static final float ZOOM_MAX = 1000f;

    public interface Callback {
        void onAngle(float degrees);

        void onTap();

        void onSelection();

        void onFraming(boolean byGesture);

        void onLimit();

        /** A gradient pin was picked on the canvas. */
        void onStopSelected(int index);

        /** The batch was dragged or pinched: the panel rows follow it. */
        void onBatchEdit();

        /** The batch gesture ended: worth saving now. */
        void onBatchEnd();
    }

    private Callback callback;
    private Scene scene;

    /* ---- sensor ---- */
    private SensorManager sensorManager;
    /** Lean of the glass, -1..1, for the tilt objects. */
    private float tiltSX, tiltSY;
    private boolean sensing;
    private final float[] R = new float[9];
    private final float[] rotVec = new float[4];
    private final float[] gravity = new float[3];
    private final float[] geomag = new float[3];
    private boolean gravityReady, geomagReady, haveOrientation;

    private float targetAngle;
    private float angle;
    private int panelRotation;
    private long lastReport;

    /* ---- paint ---- */
    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vignettePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int stopSel;          // gradient pin the panel is editing
    private int bgPin = -1;       // gradient pin being dragged on the glass
    private boolean handles = true;

    private final Paint pinDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tiltPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tiltDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean tiltGrab;
    private final android.graphics.RectF tiltBox = new android.graphics.RectF();
    private final Paint pivotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pivotDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF frameRect = new RectF();
    private RadialGradient vignette;

    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private final float[] scratch = new float[2];

    /* ---- batch gestures: one drag moves the strip, one pinch sizes it ---- */
    private float batchDownX, batchDownY;
    private float batchSpan;
    private boolean batchMoved;
    private boolean batchHeld;      // a gesture that actually began on the glass
    private final int touchSlop;

    /**
     * Keeps the glass redrawing while an effect script is alive.
     *
     * <p>Everything else here only paints when the bearing or the lean moves; a script
     * has its own idea of time, so it asks for a frame every vsync and lets go as soon
     * as the last script is switched off.
     */
    private final Motion.Frame scriptTicker = new Motion.Frame() {
        @Override
        public boolean onFrame(float dt) {
            // Effects have their own clock: the scene, not the ticker, decides
            // whether another frame is worth drawing.
            if (scene == null || !scene.animated()) return false;
            invalidate();
            return true;
        }
    };

    private final Motion.Frame ticker = new Motion.Frame() {
        @Override
        public boolean onFrame(float dt) {
            float diff = Motion.angleDelta(angle, targetAngle);
            if (Math.abs(diff) < 0.015f) {
                angle = targetAngle;
                invalidate();
                reportAngle(true);
                return false;
            }
            float k = 1f - (float) Math.exp(-dt * 26f);
            angle += diff * k;
            if (angle > 180f) angle -= 360f;
            if (angle < -180f) angle += 360f;
            reportAngle(false);
            invalidate();
            return true;
        }
    };

    public StageView(Context c) {
        super(c);
        touchSlop = ViewConfiguration.get(c).getScaledTouchSlop() * 2;
        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setColor(0x1FFFFFFF);
        tiltPaint.setStyle(Paint.Style.STROKE);
        tiltPaint.setStrokeWidth(Math.max(1f, Theme.dpf(1.1f)));
        tiltPaint.setColor(0x59FFFFFF);
        tiltPaint.setPathEffect(new android.graphics.DashPathEffect(
                new float[]{Theme.dpf(5f), Theme.dpf(5f)}, 0f));
        tiltDot.setStyle(Paint.Style.FILL);
        tiltDot.setColor(0xCCFFFFFF);

        tiltPaint.setStyle(Paint.Style.STROKE);
        tiltPaint.setStrokeWidth(Math.max(1f, Theme.dpf(1.1f)));
        tiltPaint.setColor(0x59FFFFFF);
        tiltPaint.setPathEffect(new android.graphics.DashPathEffect(
                new float[]{Theme.dpf(5f), Theme.dpf(5f)}, 0f));
        tiltDot.setStyle(Paint.Style.FILL);
        tiltDot.setColor(0xCCFFFFFF);

        pivotPaint.setStyle(Paint.Style.STROKE);
        pivotPaint.setStrokeWidth(Math.max(1.2f, Theme.dpf(1.4f)));
        pivotPaint.setStrokeCap(Paint.Cap.ROUND);
        pivotDot.setStyle(Paint.Style.FILL);
        armPaint.setStyle(Paint.Style.STROKE);
        armPaint.setStrokeWidth(Math.max(1f, Theme.dpf(0.8f)));
        armPaint.setColor(0x40FFFFFF);

        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                pick(e.getX(), e.getY());
                if (callback != null) callback.onTap();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (scene == null || isLocked()) return true;
                if (scene.selected < 0) {
                    scene.bg.panX = scene.bg.panY = 0f;
                    notifyFraming(true);
                    return true;
                }
                SceneObject o = scene.object();
                if (o == null) return true;
                if (scene.centre) {
                    setPivot(o, 0f, 0f);
                } else {
                    o.panX = o.panY = 0f;
                }
                invalidate();
                notifyFraming(true);
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (scene == null || isLocked()) return true;
                if (tiltGrab) {
                    SceneObject o = scene.object();
                    if (o == null || !o.tilts) return true;
                    int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
                    float min = Math.min(w, h);
                    float px = o.pivotX * w, py = o.pivotY * h;
                    float a = (float) Math.toRadians(turnOf(o));
                    float co = (float) Math.cos(a), si = (float) Math.sin(a);
                    float ox = o.panX * w - px, oy = o.panY * h - py;
                    float baseX = w / 2f + px + co * ox - si * oy;
                    float baseY = h / 2f + py + si * ox + co * oy;
                    o.tiltX = Motion.clamp(Math.abs(e2.getX() - baseX) / min, 0.02f, 1f);
                    o.tiltY = Motion.clamp(Math.abs(e2.getY() - baseY) / min, 0.02f, 1f);
                    invalidate();
                    notifyFraming(true);
                    return true;
                }
                if (scene.selected < 0) {
                    // the board is an object too: it can be dragged before anything is imported
                    Background b = scene.bg;
                    if (!b.hasImage) return true;
                    int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
                    float th = (float) Math.toRadians(-b.rotation);
                    float co = (float) Math.cos(th);
                    float si = (float) Math.sin(th);
                    float sx = -dx, sy = -dy;
                    b.panX = Motion.clamp(b.panX + (co * sx + si * sy) / w, -1f, 1f);
                    b.panY = Motion.clamp(b.panY + (-si * sx + co * sy) / h, -1f, 1f);
                    notifyFraming(true);
                    return true;
                }
                SceneObject o = scene.object();
                if (o == null) return true;
                int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());

                if (scene.centre) {
                    // move the handle, not the picture
                    setPivot(o, Motion.clamp(o.pivotX - dx / w, -1f, 1f),
                            Motion.clamp(o.pivotY - dy / h, -1f, 1f));
                } else {
                    // the finger moves in glass space; the stored offset is in the
                    // object's frame, so the step has to be turned back
                    float th = (float) Math.toRadians(turnOf(o));
                    float co = (float) Math.cos(th);
                    float si = (float) Math.sin(th);
                    float sx = -dx;
                    float sy = -dy;
                    o.panX += (co * sx + si * sy) / w;
                    o.panY += (-si * sx + co * sy) / h;
                    clampPan(o);
                }
                invalidate();
                notifyFraming(true);
                return true;
            }
        });

        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                if (scene == null || isLocked()) return true;
                if (scene.selected < 0) {
                    if (!scene.bg.hasImage) return true;
                    scene.bg.zoom = Motion.clamp(scene.bg.zoom * d.getScaleFactor(), 0.1f, 4f);
                    notifyFraming(true);
                    return true;
                }
                SceneObject o = scene.object();
                if (o == null || scene.centre) return true;
                float before = o.zoom;
                o.zoom = Motion.clamp(o.zoom * d.getScaleFactor(), ZOOM_MIN, ZOOM_MAX);
                if ((before < ZOOM_MAX && o.zoom >= ZOOM_MAX)
                        || (before > ZOOM_MIN && o.zoom <= ZOOM_MIN)) {
                    if (callback != null) callback.onLimit();
                }
                invalidate();
                notifyFraming(true);
                return true;
            }
        });
    }

    public void setCallback(Callback c) {
        callback = c;
    }

    /** Which gradient pin the panel is on; drawn brighter than the others. */
    public void setStopSelection(int i) {
        if (stopSel == i) return;
        stopSel = i;
        invalidate();
    }

    /** Handles (frame, centre, gradient pins) follow the interface: hidden with it. */
    public void setHandles(boolean v) {
        if (handles == v) return;
        handles = v;
        invalidate();
    }

    public void setScene(Scene s) {
        scene = s;
        invalidate();
    }

    /** Where the clip sits in the stack, or -1. Clips live in their own surface. */
    public int videoIndex() {
        if (scene == null) return -1;
        for (int i = 0; i < scene.objects.size(); i++) {
            if (scene.objects.get(i).isVideo()) return i;
        }
        return -1;
    }

    /**
     * Paints one object exactly as the stage would.
     *
     * <p>Used by the underlay, which carries the drawings that must sit below the clip's
     * surface — a TextureView cannot be interleaved with canvas painting, so the stack
     * is split around it instead.
     */
    public void paintOne(Canvas c, SceneObject o) {
        if (o == null || o.content == null || o.isVideo()) return;
        drawPicture(c, o, getWidth() / 2f, getHeight() / 2f, getWidth(), getHeight());
    }

    /** Notified whenever the stage repaints, so the underlay can follow. */
    public interface OnRepaint {
        void onRepaint();
    }

    private OnRepaint repaint;

    public void setOnRepaint(OnRepaint r) {
        repaint = r;
    }

    private boolean isLocked() {
        return scene != null && scene.locked;
    }

    /* ------------------------------------------------------------------ */
    /* geometry                                                            */
    /* ------------------------------------------------------------------ */

    /** Bearing on the glass, with the panel's own quarter turns cancelled out. */
    private float baseAngle() {
        return angle - panelRotation * 90f;
    }

    public float totalAngle() {
        SceneObject o = scene == null ? null : scene.object();
        float t = o == null ? angle - panelRotation * 90f
                : turnOf(o) - panelRotation * 90f;
        while (t > 180f) t -= 360f;
        while (t <= -180f) t += 360f;
        return t;
    }

    /**
     * How far this object has turned on the glass: own turn plus its share of the bearing,
     * plus whatever the effect script added this frame.
     */
    private float turnOf(SceneObject o) {
        if (o.gyro) return o.rotation + o.gain * baseAngle() + o.srot;
        return o.rotation + o.srot;
    }

    /**
     * The slide this object takes, in glass px: the lean if it has that property, plus the
     * script's own offset. Both live outside the turn, so neither is twisted by it.
     */
    private float leanX(SceneObject o) {
        float base = o.tilts ? tiltSX * o.tiltX * Math.min(getWidth(), getHeight()) : 0f;
        return base + o.sx;
    }

    private float leanY(SceneObject o) {
        float base = o.tilts ? tiltSY * o.tiltY * Math.min(getWidth(), getHeight()) : 0f;
        return base + o.sy;
    }

    /**
     * Puts the canvas into the object's frame.
     *
     * <p>There is exactly one transform: turn about P, then carry the object's own
     * offset out of the turn. The axis switch in the panel is a matter of <em>reading</em>
     * — see {@link #panOnScreen} — and must never change where the object swings.
     */
    private void applyObjectTransform(Canvas c, SceneObject o, int w, int h) {
        float px = o.pivotX * w, py = o.pivotY * h;
        // a leaning object slides on the glass before anything else happens to it
        c.translate(w / 2f + px + leanX(o), h / 2f + py + leanY(o));
        c.rotate(turnOf(o));
        c.translate(o.panX * w - px, o.panY * h - py);
    }

    /**
     * The object's offset resolved along the screen edges.
     *
     * <p>Only the object's own turnout counts here — the bearing is left out on
     * purpose, or the numbers would drift while the device is merely held.
     */
    public float panOnScreen(SceneObject o, boolean xAxis) {
        float a = (float) Math.toRadians(o.rotation);
        float co = (float) Math.cos(a), si = (float) Math.sin(a);
        float x = o.panX * Math.max(1, getWidth());
        float y = o.panY * Math.max(1, getHeight());
        return xAxis ? co * x - si * y : si * x + co * y;
    }

    /** The glass the scene is drawn on, in px; offsets are stored against it. */
    public int glassW() {
        return Math.max(1, getWidth());
    }

    public int glassH() {
        return Math.max(1, getHeight());
    }

    /** Bearing alone, without the object's own turn. */
    public float bearing() {
        return baseAngle();
    }

    /** Writes a glass-space offset back into the stored one, keeping the other axis. */
    public void setPanOnScreen(SceneObject o, Float sx, Float sy) {
        int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        float a = (float) Math.toRadians(o.rotation);
        float co = (float) Math.cos(a), si = (float) Math.sin(a);
        float x = panOnScreen(o, true);
        float y = panOnScreen(o, false);
        if (sx != null) x = sx;
        if (sy != null) y = sy;
        // inverse turn: w = R(-theta) * glass offset
        o.panX = (co * x + si * y) / w;
        o.panY = (-si * x + co * y) / h;
        clampPan(o);
        invalidate();
    }

    /** Local point (0,0 = the object's centre) -> screen point. */
    private void toScreen(SceneObject o, float lx, float ly, float[] out) {
        int w = getWidth(), h = getHeight();
        float px = o.pivotX * w, py = o.pivotY * h;
        float a = (float) Math.toRadians(turnOf(o));
        float co = (float) Math.cos(a), si = (float) Math.sin(a);
        float ox = lx * o.zoom + (o.panX * w - px);
        float oy = ly * o.zoom + (o.panY * h - py);
        out[0] = w / 2f + px + leanX(o) + co * ox - si * oy;
        out[1] = h / 2f + py + leanY(o) + si * ox + co * oy;
    }

    private boolean hits(SceneObject o, float x, float y) {
        int w = getWidth(), h = getHeight();
        float px = o.pivotX * w, py = o.pivotY * h;
        float a = (float) Math.toRadians(-turnOf(o));
        float co = (float) Math.cos(a), si = (float) Math.sin(a);
        float dx = x - (w / 2f + px + leanX(o));
        float dy = y - (h / 2f + py + leanY(o));
        float lx = co * dx - si * dy - (o.panX * w - px);
        float ly = si * dx + co * dy - (o.panY * h - py);
        lx /= Math.max(o.zoom, 1e-6f);
        ly /= Math.max(o.zoom, 1e-6f);
        return Math.abs(lx) <= o.width() / 2f && Math.abs(ly) <= o.height() / 2f;
    }

    private boolean nearPivot(SceneObject o, float x, float y) {
        int w = getWidth(), h = getHeight();
        float px = w / 2f + o.pivotX * w;
        float py = h / 2f + o.pivotY * h;
        float r = Theme.dpf(26f);
        return (x - px) * (x - px) + (y - py) * (y - py) <= r * r;
    }

    /**
     * Tap routing: the centre of the selected object wins, then the topmost picture,
     * then the board. Tapping the board is a real choice — it is an object too.
     */
    private void pick(float x, float y) {
        if (scene == null) return;
        SceneObject sel = scene.object();

        // Already tuning the centre: keep the hand there instead of re-selecting.
        if (scene.centre && sel != null && nearPivot(sel, x, y)) return;

        // Pictures win first. Their centres default to the middle of the glass, so
        // testing the handle first would swallow every tap meant for an object that
        // happens to sit there — which reads as "they all share one centre".
        for (int i = scene.objects.size() - 1; i >= 0; i--) {
            SceneObject o = scene.objects.get(i);
            if (o.content == null) continue;
            if (hits(o, x, y)) {
                if (scene.selected != i || scene.centre) {
                    scene.selectObject(i);
                    invalidate();
                    if (callback != null) callback.onSelection();
                }
                return;
            }
        }

        // Nothing under the finger: a tap near the handle opens its panel.
        if (sel != null && nearPivot(sel, x, y)) {
            if (!scene.centre) {
                scene.centre = true;
                invalidate();
                if (callback != null) callback.onSelection();
            }
            return;
        }

        if (scene.selected != -1) {
            scene.selectBackground();
            invalidate();
            if (callback != null) callback.onSelection();
        }
    }

    private void clampPan(SceneObject o) {
        // The offset is an internal vector: moving the centre may need more than one
        // screen's worth of it, and clipping there is what used to drag the picture.
        o.panX = Motion.clamp(o.panX, -3f, 3f);
        o.panY = Motion.clamp(o.panY, -3f, 3f);
    }

    /**
     * Moves the centre of rotation without moving the picture.
     *
     * <p>With {@code X = P + R(pan + C - P)} a change of P drags the picture along unless
     * the offset gives way by exactly {@code (I - R(-theta)) dP} (object axes) or
     * {@code (R - I) dP} (screen axes). Choosing an axis should never nudge the artwork.
     */
    public void setPivot(SceneObject o, float fx, float fy) {
        int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        float dpx = (fx - o.pivotX) * w;
        float dpy = (fy - o.pivotY) * h;
        float th = (float) Math.toRadians(turnOf(o));
        float co = (float) Math.cos(th), si = (float) Math.sin(th);

        // X = C + P + R(pan + l - P), so dP alone would drag the picture by
        // dP - R*dP. Give the offset exactly that back and the art stays put while
        // the point it swings around moves.
        o.panX += (dpx - (co * dpx + si * dpy)) / w;
        o.panY += (dpy - (-si * dpx + co * dpy)) / h;
        o.pivotX = fx;
        o.pivotY = fy;
        clampPan(o);
        invalidate();
    }

    /**
     * Switches how the offset numbers are read.
     *
     * <p>Nothing moves: the stored offset is the same vector either way; only the axes
     * the panel quotes it on change, so the swing stays identical.
     */
    public void setScreenAxes(SceneObject o, boolean screen) {
        if (o.screenAxes == screen) return;
        o.screenAxes = screen;
        invalidate();
    }

    private void clampPivot(SceneObject o) {
        o.pivotX = Motion.clamp(o.pivotX, -1f, 1f);
        o.pivotY = Motion.clamp(o.pivotY, -1f, 1f);
    }

    /* ------------------------------------------------------------------ */
    /* parameters                                                          */
    /* ------------------------------------------------------------------ */

    /** Worst case over every bearing, for the picture objects. */
    public float presetScale(int preset) {
        SceneObject o = scene == null ? null : scene.object();
        int w = getWidth(), h = getHeight();
        if (o == null || w == 0 || h == 0) return 1f;
        float iw = Math.max(1, o.width());
        float ih = Math.max(1, o.height());
        if (!o.gyro) {
            // without the bearing the frame is just this object's own turned rectangle
            double r = Math.toRadians(turnOf(o));
            double c = Math.abs(Math.cos(r)), s = Math.abs(Math.sin(r));
            double bw = iw * c + ih * s, bh = iw * s + ih * c;
            switch (preset) {
                case PRESET_FILL:
                    return (float) Math.max((w * c + h * s) / iw, (w * s + h * c) / ih);
                case PRESET_CONTAIN:
                    return (float) Math.min(w / bw, h / bh);
                default:
                    return 1f;
            }
        }
        switch (preset) {
            case PRESET_FILL:
                // short edge covers the screen diagonal: no gap at any bearing
                return (float) (Math.hypot(w, h) / Math.min(iw, ih));
            case PRESET_CONTAIN:
                // the picture's circumscribed circle fits the short edge
                return (float) (Math.min(w, h) / Math.hypot(iw, ih));
            case PRESET_RAW:
            default:
                return 1f;
        }
    }

    public void applyPreset(int preset) {
        SceneObject o = scene == null ? null : scene.object();
        if (o == null || isLocked()) return;
        o.zoom = presetScale(preset);
        o.panX = o.panY = 0f;
        invalidate();
        notifyFraming(false);
    }

    public void setLocked(boolean v) {
        if (scene != null) scene.locked = v;
    }

    /* ------------------------------------------------------------------ */
    /* sensor                                                              */
    /* ------------------------------------------------------------------ */

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startSensing();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopSensing();
        super.onDetachedFromWindow();
    }

    void startSensing() {
        if (sensing) return;
        resumeAnimation();
        if (scene != null && scene.animated()) Motion.add(scriptTicker);
        if (sensorManager == null) {
            sensorManager = (SensorManager) getContext().getSystemService(Context.SENSOR_SERVICE);
        }
        if (sensorManager == null) return;
        // the lean is a different question from the bearing: gravity answers it
        Sensor lean = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
        if (lean == null) lean = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (lean != null) sensorManager.registerListener(this, lean, SensorManager.SENSOR_DELAY_GAME);
        Sensor rot = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (rot == null) rot = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (rot != null) {
            sensorManager.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME);
            sensing = true;
        } else {
            Sensor a = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            Sensor m = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            if (a != null) sensorManager.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
            if (m != null) sensorManager.registerListener(this, m, SensorManager.SENSOR_DELAY_GAME);
            sensing = (a != null);
        }
    }

    void stopSensing() {
        Motion.remove(scriptTicker);
        pauseAnimation();
        if (sensorManager != null && sensing) sensorManager.unregisterListener(this);
        sensing = false;
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        int type = e.sensor.getType();
        if (type == Sensor.TYPE_ROTATION_VECTOR || type == Sensor.TYPE_GAME_ROTATION_VECTOR) {
            if (e.values.length >= 4) {
                System.arraycopy(e.values, 0, rotVec, 0, 4);
                SensorManager.getRotationMatrixFromVector(R, rotVec);
                haveOrientation = true;
            }
        } else if (type == Sensor.TYPE_GRAVITY) {
            updateLean(e.values);
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            System.arraycopy(e.values, 0, gravity, 0, 3);
            gravityReady = true;
            updateLean(e.values);
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(e.values, 0, geomag, 0, 3);
            geomagReady = true;
        }
        if (!haveOrientation && gravityReady && geomagReady) {
            haveOrientation = SensorManager.getRotationMatrix(R, null, gravity, geomag);
        }
        if (haveOrientation) updateTargetAngle();
    }

    /**
     * Turns the gravity vector into a lean on the glass.
     *
     * <p>Face up it reads zero — that is the rest state the tilt objects are built
     * around. Tipped, it points the way a ball would roll, so the objects follow it.
     */
    private void updateLean(float[] v) {
        if (v.length < 3) return;
        float sx = v[0] / 9.81f;
        float sy = -v[1] / 9.81f;
        for (int i = 0; i < panelRotation; i++) {
            float t = sx;
            sx = -sy;
            sy = t;
        }
        sx = Motion.clamp(sx, -1f, 1f);
        sy = Motion.clamp(sy, -1f, 1f);
        if (Math.abs(sx - tiltSX) < 0.0015f && Math.abs(sy - tiltSY) < 0.0015f) return;
        tiltSX += (sx - tiltSX) * 0.35f;
        tiltSY += (sy - tiltSY) * 0.35f;
        if (scene != null && scene.hasTilt()) invalidate();
    }

    private void updateTargetAngle() {
        // world sky axis in device coordinates = third row of R
        float ux = R[6], uy = R[7], uz = R[8];
        if (Math.abs(uz) > 0.93f) return;                 // glass facing the sky: undefined, hold
        if (ux * ux + uy * uy < 0.02f) return;
        float a = (float) Math.toDegrees(Math.atan2(ux, uy));
        if (Math.abs(Motion.angleDelta(targetAngle, a)) > 0.001f) {
            targetAngle = a;
            Motion.add(ticker);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // ignore
    }

    private void reportAngle(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastReport < 90L) return;
        lastReport = now;
        if (callback != null) callback.onAngle(totalAngle());
    }

    /* ------------------------------------------------------------------ */
    /* animation clock                                                     */
    /* ------------------------------------------------------------------ */

    void pauseAnimation() {
        if (scene == null) return;
        for (SceneObject o : scene.objects) {
            if (o.video != null) o.video.pause();
            Drawable d = o.content == null ? null : o.content.drawable;
            if (d instanceof Animatable && ((Animatable) d).isRunning()) ((Animatable) d).stop();
        }
    }

    void resumeAnimation() {
        if (scene == null) return;
        for (SceneObject o : scene.objects) {
            if (o.video != null) o.video.play();
            Drawable d = o.content == null ? null : o.content.drawable;
            if (d instanceof Animatable && !((Animatable) d).isRunning()) ((Animatable) d).start();
        }
    }

    /* ------------------------------------------------------------------ */
    /* draw                                                                */
    /* ------------------------------------------------------------------ */

    @Override
    protected void onSizeChanged(int w, int h, int ow, int eh) {
        super.onSizeChanged(w, h, ow, eh);
        panelRotation = readPanelRotation();
        vignette = new RadialGradient(w / 2f, h / 2f, (float) Math.hypot(w, h) * 0.60f,
                new int[]{0x00000000, 0x00000000, 0x30000000},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);
        vignettePaint.setShader(vignette);
    }

    private int readPanelRotation() {
        try {
            android.view.Display d = null;
            if (android.os.Build.VERSION.SDK_INT >= 30) d = getDisplay();
            if (d == null) {
                android.view.WindowManager wm = (android.view.WindowManager)
                        getContext().getSystemService(android.content.Context.WINDOW_SERVICE);
                if (wm != null) d = wm.getDefaultDisplay();
            }
            return d != null ? d.getRotation() : android.view.Surface.ROTATION_0;
        } catch (Exception e) {
            return android.view.Surface.ROTATION_0;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        if (scene == null) return;
        int w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;

        // effects first: every read below is meant to be this frame's answer
        scene.evalScripts(w, h, baseAngle(), tiltSX, tiltSY);
        scene.evalFx();

        if (scene.animated()) Motion.add(scriptTicker);

        int clipAt = videoIndex();
        for (int i = 0; i < scene.objects.size(); i++) {
            SceneObject o = scene.objects.get(i);
            if (o.content == null || o.isVideo()) continue;   // clips live in their own layer
            // everything below the clip is painted by the underlay view
            if (clipAt >= 0 && i < clipAt) continue;
            drawPicture(c, o, cx, cy, w, h);
        }

        if (!handles) {
            c.drawRect(0, 0, w, h, vignettePaint);
            return;
        }

        SceneObject sel = scene.object();
        if (sel == null || sel.content == null) {
            // nothing selected: the board's own handles are what the canvas edits
            if (scene.selected < 0) drawStops(c, w, h);
            c.drawRect(0, 0, w, h, vignettePaint);
            return;
        }
        drawFrame(c, sel, cx, cy, w, h);
        if (sel.tilts) drawTiltRing(c, sel, w, h);
        drawPivot(c, sel, cx, cy, w, h);

        c.drawRect(0, 0, w, h, vignettePaint);
    }

    private void drawPicture(Canvas c, SceneObject o, float cx, float cy, int w, int h) {
        Drawable picture = o.content.drawable;
        Bitmap warped = o.hasFx() ? o.fxBitmap : null;
        if (picture == null && warped == null) return;
        float bw = o.width(), bh = o.height();
        if (bw <= 0 || bh <= 0) return;

        int layer = -1;
        c.save();
        applyObjectTransform(c, o, w, h);
        c.scale(o.zoom, o.zoom);
        c.translate(-bw / 2f, -bh / 2f);
        float alpha = Math.max(0f, Math.min(1f, o.opacity * o.sop));
        if (alpha < 0.999f) {
            // A layer, not Drawable.setAlpha: an animated drawable and a movie frame
            // both honour it, and neither has to be told about opacity separately.
            layer = c.saveLayerAlpha(null, Math.max(0, Math.round(alpha * 255f)));
        }
        if (warped != null) {
            // Animated sources keep their playhead elsewhere; the warped frame is a
            // still snapshot, redrawn from the live drawable every vsync.
            RectF box = new RectF(0, 0, bw, bh);
            c.drawBitmap(warped, null, box, null);
        } else if (picture != null) {
            picture.setBounds(0, 0, (int) bw, (int) bh);
            picture.draw(c);
        }
        if (layer >= 0) c.restoreToCount(layer);
        c.restore();
    }

    private void drawFrame(Canvas c, SceneObject o, float cx, float cy, int w, int h) {
        float bw = o.width(), bh = o.height();
        float s = Math.max(o.zoom, 1e-6f);
        float inset = 0.5f / s;
        framePaint.setStrokeWidth(1f / s);
        frameRect.set(-bw / 2f + inset, -bh / 2f + inset, bw / 2f - inset, bh / 2f - inset);

        c.save();
        applyObjectTransform(c, o, w, h);
        c.scale(s, s);
        c.drawRect(frameRect, framePaint);
        c.restore();
    }

    /**
     * The board's colour pins, where they sit on the glass.
     *
     * <p>The palette only answers "which colour", so this is the one place a pin can be
     * placed: drag a handle and the bloom moves, its colour untouched.
     */
    private void drawStops(Canvas c, int w, int h) {
        java.util.List<Background.Stop> stops = scene.bg.stops;
        for (int i = 0; i < stops.size(); i++) {
            Background.Stop st = stops.get(i);
            float x = st.fx * w, y = st.fy * h;
            boolean on = i == stopSel;
            float r = Theme.dpf(on ? 10f : 7.5f);
            int save = -1;
            if (!on) save = c.saveLayerAlpha(null, 150);
            pinDot.setColor(st.color);
            c.drawCircle(x, y, r, pinDot);
            pinRing.setStyle(Paint.Style.STROKE);
            pinRing.setStrokeWidth(Theme.dpf(on ? 2f : 1.2f));
            pinRing.setColor(on ? 0xFFFFFFFF : 0x99FFFFFF);
            c.drawCircle(x, y, r, pinRing);
            if (save >= 0) c.restoreToCount(save);
        }
    }

    /** Nearest pin within reach of a finger, or -1. */
    private int stopAt(float x, float y) {
        if (scene == null || scene.selected >= 0) return -1;
        java.util.List<Background.Stop> stops = scene.bg.stops;
        int found = -1;
        float best = Theme.dpf(30f);
        int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        for (int i = 0; i < stops.size(); i++) {
            Background.Stop st = stops.get(i);
            float d = (float) Math.hypot(st.fx * w - x, st.fy * h - y);
            if (d < best) {
                best = d;
                found = i;
            }
        }
        return found;
    }

    /**
     * The circle the leaning object may roam inside.
     *
     * <p>Its edge is the limit: dragging the edge is the same gesture as using the two
     * limit sliders, and the dot shows where the device is leaning right now.
     */
    private void drawTiltRing(Canvas c, SceneObject o, int w, int h) {
        float min = Math.min(w, h);
        float rx = Math.max(Theme.dpf(6f), o.tiltX * min);
        float ry = Math.max(Theme.dpf(6f), o.tiltY * min);
        float px = o.pivotX * w, py = o.pivotY * h;
        float a = (float) Math.toRadians(turnOf(o));
        float co = (float) Math.cos(a), si = (float) Math.sin(a);
        float ox = o.panX * w - px, oy = o.panY * h - py;
        float baseX = w / 2f + px + co * ox - si * oy;
        float baseY = h / 2f + py + si * ox + co * oy;

        tiltBox.set(baseX - rx, baseY - ry, baseX + rx, baseY + ry);
        c.drawOval(tiltBox, tiltPaint);
        c.drawCircle(baseX, baseY, Theme.dpf(1.8f), tiltDot);

        toScreen(o, 0f, 0f, scratch);
        c.drawCircle(scratch[0], scratch[1], Theme.dpf(4.2f), tiltDot);
    }

    private boolean nearTiltRing(SceneObject o, float x, float y) {
        int w = getWidth(), h = getHeight();
        float min = Math.min(w, h);
        float rx = Math.max(Theme.dpf(6f), o.tiltX * min);
        float ry = Math.max(Theme.dpf(6f), o.tiltY * min);
        float px = o.pivotX * w, py = o.pivotY * h;
        float a = (float) Math.toRadians(turnOf(o));
        float co = (float) Math.cos(a), si = (float) Math.sin(a);
        float ox = o.panX * w - px, oy = o.panY * h - py;
        float baseX = w / 2f + px + co * ox - si * oy;
        float baseY = h / 2f + py + si * ox + co * oy;
        float nx = (x - baseX) / rx, ny = (y - baseY) / ry;
        float d = (float) Math.sqrt(nx * nx + ny * ny);
        return Math.abs(d - 1f) * Math.min(rx, ry) < Theme.dpf(26f);
    }

    /** The handle the object swings around. Dim while the picture is being framed, bright
     * once its own panel is open, with the arm drawn so the swing is legible.
     */
    private void drawPivot(Canvas c, SceneObject o, float cx, float cy, int w, int h) {
        float px = cx + o.pivotX * w;
        float py = cy + o.pivotY * h;
        boolean focus = scene.centre;
        int alpha = focus ? 0xF2 : 0x59;

        if (focus) {
            toScreen(o, 0f, 0f, scratch);
            c.drawLine(px, py, scratch[0], scratch[1], armPaint);
        }

        pivotPaint.setColor((alpha << 24) | 0x00FFFFFF);
        float r = Theme.dpf(focus ? 12f : 9f);
        c.drawCircle(px, py, r, pivotPaint);
        c.drawLine(px - r - Theme.dpf(5f), py, px + r + Theme.dpf(5f), py, pivotPaint);
        c.drawLine(px, py - r - Theme.dpf(5f), px, py + r + Theme.dpf(5f), pivotPaint);

        if (focus) {
            pivotDot.setColor((alpha << 24) | 0x00FFFFFF);
            c.drawCircle(px, py, Theme.dpf(2.4f), pivotDot);
        }
    }

    @Override
    public void invalidate() {
        syncVideo();
        super.invalidate();
        if (repaint != null) repaint.onRepaint();
    }

    /** Keeps the clip layer glued to its object's numbers, pivot included. */
    private void syncVideo() {
        if (scene == null) return;
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        for (SceneObject o : scene.objects) {
            if (o.video == null) continue;
            float px = o.pivotX * w, py = o.pivotY * h;
            float a = (float) Math.toRadians(turnOf(o));
            float co = (float) Math.cos(a), si = (float) Math.sin(a);
            // the view is centred by its layout, so only the displacement is written
            float ox = o.panX * w - px;
            float oy = o.panY * h - py;
            float tx = px + leanX(o) + co * ox - si * oy;
            float ty = py + leanY(o) + si * ox + co * oy;

            float total = turnOf(o) + o.video.sourceRotation();
            if (o.video.getRotation() != total) o.video.setRotation(total);
            if (o.video.getScaleX() != o.zoom) {
                o.video.setScaleX(o.zoom);
                o.video.setScaleY(o.zoom);
            }
            if (o.video.getTranslationX() != tx) o.video.setTranslationX(tx);
            if (o.video.getTranslationY() != ty) o.video.setTranslationY(ty);
            float alpha = o.opacity * o.sop;
            if (o.video.getAlpha() != alpha) o.video.setAlpha(alpha);
        }
    }

    /* ------------------------------------------------------------------ */
    /* input                                                               */
    /* ------------------------------------------------------------------ */

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (scene != null) {
            int a = e.getActionMasked();
            scene.frame.touchX = e.getX();
            scene.frame.touchY = e.getY();
            scene.frame.touching = a == MotionEvent.ACTION_DOWN
                    || a == MotionEvent.ACTION_MOVE || a == MotionEvent.ACTION_POINTER_DOWN;
        }
        // A gradient pin, dragged where it is drawn. When the background is the selected
        // object, a tap anywhere on the glass places the current pin at that spot:
        // hunting for the small circle is needlessly fiddly, and a tap that misses it
        // used to do nothing at all.
        if (handles && scene != null && scene.selected < 0
                && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            int hit = stopAt(e.getX(), e.getY());
            int chosen = hit >= 0 ? hit : stopSel;
            if (chosen >= 0 && chosen < scene.bg.stops.size()) {
                if (hit < 0) {
                    // missed the circle: move the selected pin to the finger
                    int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
                    Background.Stop st = scene.bg.stops.get(chosen);
                    st.fx = Motion.clamp(e.getX() / w, 0f, 1f);
                    st.fy = Motion.clamp(e.getY() / h, 0f, 1f);
                    notifyFraming(true);
                }
                bgPin = chosen;
                stopSel = chosen;
                if (callback != null) callback.onStopSelected(chosen);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            }
        }
        if (bgPin >= 0) {
            Background.Stop st = scene.bg.stops.get(Math.min(bgPin,
                    scene.bg.stops.size() - 1));
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
                st.fx = Motion.clamp(e.getX() / w, 0f, 1f);
                st.fy = Motion.clamp(e.getY() / h, 0f, 1f);
                invalidate();
                notifyFraming(true);
                return true;
            }
            if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                bgPin = -1;
                return true;
            }
            return true;
        }
        // A batch is dragged and pinched as one piece: the strip has its own handler,
        // because the single-object drag would pull just one picture out of the group.
        if (scene != null && scene.batching() && !isLocked()) {
            return batchTouch(e);
        }
        // the ring's edge is a handle: catch it before the drag/pinch detectors look
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            SceneObject sel = scene == null ? null : scene.object();
            tiltGrab = sel != null && sel.tilts && !isLocked()
                    && nearTiltRing(sel, e.getX(), e.getY());
            if (tiltGrab && getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            tiltGrab = false;
        }
        if (tiltGrab) {
            gestures.onTouchEvent(e);
            return true;
        }
        pinch.onTouchEvent(e);
        gestures.onTouchEvent(e);
        return true;
    }

    @Override
    protected boolean verifyDrawable(Drawable who) {
        if (scene != null) {
            for (SceneObject o : scene.objects) {
                if (o.content != null && o.content.drawable == who) return true;
            }
        }
        return super.verifyDrawable(who);
    }

    private void notifyFraming(boolean byGesture) {
        if (callback != null) callback.onFraming(byGesture);
    }

    /* ------------------------------------------------------------------ */
    /* batch input                                                         */
    /* ------------------------------------------------------------------ */

    /**
     * Moves and resizes the whole strip on the glass.
     *
     * <p>The gesture keeps its own base, taken when the finger lands, so a pinch never
     * compounds with the numbers already in the panel: the strip is recomputed from
     * where it stood, which is also why putting the size back to 100% lands exactly
     * where the batch began.
     */
    private boolean batchTouch(MotionEvent e) {
        int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                scene.captureBatch();
                batchDownX = e.getX();
                batchDownY = e.getY();
                batchSpan = 0f;
                batchMoved = false;
                batchHeld = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                if (!batchHeld) return true;
                if (e.getPointerCount() == 2) {
                    // a second finger starts a new base, or the picture would jump
                    scene.captureBatch();
                    batchDownX = (e.getX(0) + e.getX(1)) / 2f;
                    batchDownY = (e.getY(0) + e.getY(1)) / 2f;
                    batchSpan = span(e);
                }
                return true;

            case MotionEvent.ACTION_MOVE: {
                if (!batchHeld) return true;      // a finger that began somewhere else
                float cx, cy, k = 1f;
                if (e.getPointerCount() >= 2) {
                    cx = (e.getX(0) + e.getX(1)) / 2f;
                    cy = (e.getY(0) + e.getY(1)) / 2f;
                    float sp = span(e);
                    if (batchSpan > 1f) k = Motion.clamp(sp / batchSpan, 0.15f, 6f);
                } else {
                    cx = e.getX();
                    cy = e.getY();
                }
                float dx = cx - batchDownX, dy = cy - batchDownY;
                if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) batchMoved = true;
                scene.batchTransform(k, dx, dy, w, h);
                invalidate();
                if (callback != null) callback.onBatchEdit();
                return true;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                if (!batchHeld) return true;
                // carry on with the finger that stays, from where the strip now is
                int keep = e.getActionIndex() == 0 ? 1 : 0;
                if (keep >= e.getPointerCount()) return true;
                scene.captureBatch();
                batchDownX = e.getX(keep);
                batchDownY = e.getY(keep);
                batchSpan = 0f;
                return true;
            }

            case MotionEvent.ACTION_UP:
                if (!batchHeld) return true;
                batchHeld = false;
                if (!batchMoved) pickInBatch(e.getX(), e.getY());
                if (callback != null) callback.onBatchEnd();
                return true;

            case MotionEvent.ACTION_CANCEL:
                if (!batchHeld) return true;
                batchHeld = false;
                if (callback != null) callback.onBatchEnd();
                return true;

            default:
                return true;
        }
    }

    /** A tap on the glass adds or drops one picture, exactly like its chip. */
    private void pickInBatch(float x, float y) {
        if (scene == null) return;
        for (int i = scene.objects.size() - 1; i >= 0; i--) {
            SceneObject o = scene.objects.get(i);
            if (o.content == null) continue;
            if (hits(o, x, y)) {
                scene.batchToggle(o);
                invalidate();
                if (callback != null) callback.onSelection();
                return;
            }
        }
    }

    private static float span(MotionEvent e) {
        if (e.getPointerCount() < 2) return 0f;
        float dx = e.getX(0) - e.getX(1);
        float dy = e.getY(0) - e.getY(1);
        return (float) Math.hypot(dx, dy);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
