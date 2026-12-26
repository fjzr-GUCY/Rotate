package com.still.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** Four-way lens selector with a spring-tracked indicator that stretches as it travels. */
public final class Segmented extends View {

    public interface OnSelect {
        void onSelect(int index);
    }

    private final String[] labels;
    private int selected;
    private boolean enabledState = true;

    private final Motion.Spring leftEdge = new Motion.Spring(0f);
    private final Motion.Spring rightEdge = new Motion.Spring(0f);
    private final Motion.Spring[] tone;

    private final Paint plate = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint indicator = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private int cell;
    private float inset;
    private OnSelect listener;
    private int pressed = -1;

    private final Motion.Frame ticker = new Motion.Frame() {
        @Override
        public boolean onFrame(float dt) {
            boolean moving = false;
            if (leftEdge.step(dt)) moving = true;
            if (rightEdge.step(dt)) moving = true;
            for (Motion.Spring s : tone) if (s.step(dt)) moving = true;
            invalidate();
            return moving;
        }
    };

    public Segmented(Context c, String[] labels) {
        super(c);
        this.labels = labels;
        this.tone = new Motion.Spring[labels.length];
        for (int i = 0; i < labels.length; i++) tone[i] = new Motion.Spring(i == 0 ? 1f : 0f);

        inset = Theme.dpf(3f);
        plate.setColor(0x0CFFFFFF);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(1f, Theme.dpf(0.8f)));
        edge.setColor(0x12FFFFFF);
        indicator.setColor(0x26FFFFFF);
        ink.setTypeface(Theme.med());
        ink.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12.4f,
                getResources().getDisplayMetrics()));
        ink.setTextAlign(Paint.Align.CENTER);
    }

    public void setOnSelect(OnSelect l) {
        listener = l;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int h = Theme.dp(37f);
        int hMode = MeasureSpec.getMode(hSpec);
        if (hMode == MeasureSpec.EXACTLY) h = MeasureSpec.getSize(hSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        cell = w / labels.length;
        rect.set(0f, 0f, w, h);
        if (selected < 0) {
            leftEdge.jump(cell * (labels.length - 1) * 0.5f);
            rightEdge.jump(cell * (labels.length - 1) * 0.5f);
        } else {
            leftEdge.jump(selected * cell + inset);
            rightEdge.jump((selected + 1) * cell - inset);
        }
    }

    /** index < 0 hides the indicator entirely: the "custom" state. */
    public void setSelected(int index, boolean notify) {
        if (index == selected) return;
        selected = index;
        if (index < 0) {
            float mid = (leftEdge.x + rightEdge.x) * 0.5f;
            leftEdge.to(mid);
            rightEdge.to(mid);
            for (int i = 0; i < tone.length; i++) tone[i].to(0f);
        } else {
            leftEdge.to(index * cell + inset);
            rightEdge.to((index + 1) * cell - inset);
            for (int i = 0; i < tone.length; i++) tone[i].to(i == index ? 1f : 0f);
        }
        Motion.add(ticker);
        if (notify && listener != null && index >= 0) listener.onSelect(index);
    }

    public int getSelected() {
        return selected;
    }

    public void setEnabledState(boolean v) {
        enabledState = v;
        setAlpha(v ? 1f : 0.34f);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!enabledState) return false;
        int x = (int) e.getX();
        int idx = Math.max(0, Math.min(labels.length - 1, x / Math.max(1, cell)));
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = idx;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (idx != pressed) {
                    pressed = idx;
                    leftEdge.to(idx * cell + inset);
                    rightEdge.to((idx + 1) * cell - inset);
                    for (int i = 0; i < tone.length; i++) tone[i].to(i == idx ? 0.55f : 0f);
                    Motion.add(ticker);
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (pressed >= 0) {
                    pressed = -1;
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    setSelected(idx, true);
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (pressed >= 0) {
                    pressed = -1;
                    setSelected(selected, false);
                }
                return true;
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas c) {
        float h = getHeight();
        float radius = h / 2f;
        c.drawRoundRect(rect, radius, radius, plate);
        c.drawRoundRect(rect, radius, radius, edge);

        float l = leftEdge.x;
        float r = rightEdge.x;
        if (r - l > 1f) {
            c.drawRoundRect(l, inset, r, h - inset, (h - inset * 2) / 2f, (h - inset * 2) / 2f, indicator);
        }

        Paint.FontMetrics fm = ink.getFontMetrics();
        float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
        for (int i = 0; i < labels.length; i++) {
            float t = Motion.clamp(tone[i].x, 0f, 1f);
            int alpha = (int) (0x66 + (0xF2 - 0x66) * t);
            ink.setColor((alpha << 24) | 0x00FFFFFF);
            c.drawText(labels[i], i * cell + cell / 2f, baseline, ink);
        }
    }
}
