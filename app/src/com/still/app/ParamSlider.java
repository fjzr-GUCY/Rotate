package com.still.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * A parameter slider with an optional logarithmic travel and a "fine" gear that
 * engages when the finger creeps: the longer you dawdle, the smaller the ruler
 * gets (x4, x16, x50), so five decimals are reachable without a keyboard.
 */
public final class ParamSlider extends View {

    public interface OnChange {
        void onChange(float value, boolean fromUser);
    }

    private static final float FINE_SPEED = 34f;    // px per second
    private static final float FINE_STEP = 1.15f;   // seconds per gear
    private static final float[] GEAR_GAIN = {1f, 1f / 4f, 1f / 16f, 1f / 50f};
    private static final int MAX_GEAR = 3;

    private float min = 0f, max = 1f;
    private boolean logarithmic;
    private Float mark;

    private float value;
    private float pos;
    private int gear;
    private float slowAcc;
    private long lastEventTime;
    private float lastX;
    private boolean dragging;
    private boolean enabledState = true;

    private OnChange listener;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RadialGradient haloShader;

    private float thumbR;
    private float pad;
    private float thumbScale = 1f;

    private final Motion.Frame ticker = new Motion.Frame() {
        @Override
        public boolean onFrame(float dt) {
            float target = dragging ? 1.24f : 1f;
            float k = 1f - (float) Math.exp(-dt * 16f);
            thumbScale += (target - thumbScale) * k;
            boolean moving = Math.abs(target - thumbScale) > 0.002f;
            if (!moving) thumbScale = target;
            invalidate();
            return moving;
        }
    };

    public ParamSlider(Context c) {
        super(c);
        thumbR = Theme.dpf(6.2f);
        pad = Theme.dpf(13f);
        track.setColor(0x1CFFFFFF);
        track.setStrokeCap(Paint.Cap.ROUND);
        fill.setColor(0xE6FFFFFF);
        fill.setStrokeCap(Paint.Cap.ROUND);
        thumb.setColor(0xFFFFFFFF);
        tick.setColor(0x33FFFFFF);
        badge.setTypeface(Theme.mono());
        badge.setTextSize(Theme.dpf(9.2f));
        badge.setTextAlign(Paint.Align.RIGHT);
        badge.setColor(0x8CFFFFFF);
        haloShader = new RadialGradient(0f, 0f, Theme.dpf(15f), 0x40FFFFFF, 0x00FFFFFF,
                Shader.TileMode.CLAMP);
        halo.setShader(haloShader);
    }

    /* ------------------------------------------------------------------ */

    public void configure(float min, float max, boolean logarithmic, Float mark) {
        this.min = min;
        this.max = max;
        this.logarithmic = logarithmic;
        this.mark = mark;
        this.value = clampTo(value);
        this.pos = posFor(value);
        invalidate();
    }

    public void setOnChange(OnChange l) {
        listener = l;
    }

    public float getValue() {
        return value;
    }

    /** True while the finger owns the thumb; outside updates must stay out. */
    public boolean isDragging() {
        return dragging;
    }

    public void setValue(float v, boolean notify) {
        float c = clampTo(v);
        if (Math.abs(c - value) < 1e-9f) return;
        value = c;
        pos = posFor(value);
        invalidate();
        if (notify && listener != null) listener.onChange(value, false);
    }

    public void setEnabledState(boolean v) {
        if (enabledState == v) return;
        enabledState = v;
        animate().alpha(v ? 1f : 0.30f).setDuration(180).start();
    }

    private float clampTo(float v) {
        return v < min ? min : (v > max ? max : v);
    }

    private float posFor(float v) {
        float c = clampTo(v);
        if (logarithmic) {
            double lo = Math.log10(min), hi = Math.log10(max);
            return (float) ((Math.log10(c) - lo) / (hi - lo));
        }
        return (c - min) / (max - min);
    }

    private float valueForPos(float p) {
        float c = Motion.clamp(p, 0f, 1f);
        if (logarithmic) {
            double lo = Math.log10(min), hi = Math.log10(max);
            return (float) Math.pow(10, lo + c * (hi - lo));
        }
        return min + c * (max - min);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int h = Theme.dp(38f);
        if (MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY) h = MeasureSpec.getSize(hSpec);
        setMeasuredDimension(MeasureSpec.getSize(wSpec), h);
    }

    private float x0() {
        return pad + thumbR;
    }

    private float x1() {
        return getWidth() - pad - thumbR;
    }

    private float trackY() {
        return getHeight() - Theme.dpf(13f);
    }

    @Override
    protected void onDraw(Canvas c) {
        float y = trackY();
        float w = Math.max(1f, x1() - x0());
        float stroke = Theme.dpf(2.2f);
        track.setStrokeWidth(stroke);
        fill.setStrokeWidth(stroke);

        c.drawLine(x0(), y, x1(), y, track);

        float tx = x0() + w * Motion.clamp(pos, 0f, 1f);
        c.drawLine(x0(), y, tx, y, fill);

        if (mark != null && mark >= min && mark <= max) {
            float mx = x0() + w * posFor(mark);
            c.drawCircle(mx, y, Theme.dpf(1.15f), tick);
        }

        c.save();
        c.translate(tx, y);
        c.drawCircle(0f, 0f, thumbR * 2.2f * thumbScale, halo);
        c.restore();
        c.drawCircle(tx, y, thumbR * thumbScale, thumb);

        if (gear > 0) {
            int alpha = 0x8C + 40 * gear;
            badge.setAlpha(Math.min(220, alpha));
            c.drawText("FINE ×" + new String[]{"", "4", "16", "50"}[gear],
                    x1() + pad - Theme.dpf(2f), Theme.dpf(11f), badge);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!enabledState) return false;
        float w = Math.max(1f, x1() - x0());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                gear = 0;
                slowAcc = 0f;
                lastEventTime = e.getEventTime();
                lastX = e.getX();
                pos = Motion.clamp((e.getX() - x0()) / w, 0f, 1f);
                commit(true);
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                Motion.add(ticker);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;

            case MotionEvent.ACTION_MOVE: {
                float x = e.getX();
                float dx = x - lastX;
                float dt = Math.max(0.001f, (e.getEventTime() - lastEventTime) / 1000f);
                dx = Motion.clamp(dx, -Theme.dpf(60f), Theme.dpf(60f));   // ignore jumps
                lastX = x;
                lastEventTime = e.getEventTime();

                float speed = Math.abs(dx) / dt;
                if (speed <= FINE_SPEED) slowAcc += dt;
                else slowAcc = 0f;
                gear = Math.min(MAX_GEAR, (int) (slowAcc / FINE_STEP));

                pos = Motion.clamp(pos + (dx / w) * GEAR_GAIN[gear], 0f, 1f);
                commit(true);
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                gear = 0;
                slowAcc = 0f;
                Motion.add(ticker);
                invalidate();
                return true;
        }
        return true;
    }

    private void commit(boolean notify) {
        value = clampTo(valueForPos(pos));
        invalidate();
        if (notify && listener != null) listener.onChange(value, true);
    }
}
