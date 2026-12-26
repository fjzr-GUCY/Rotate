package com.still.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * The palette: a field of colour, with a mark for every colour the board carries.
 *
 * <p>It answers one question only — <em>which colour</em>. Where that colour sits on the
 * glass is a different matter, settled by dragging its handle on the canvas, so a drag
 * here repaints the picked mark and never moves it. Tapping a mark picks it; tapping
 * anywhere else repaints the picked one; holding a mark takes it away.
 */
final class ColorPad extends View {

    interface OnChange {
        void onStops(List<Background.Stop> stops);
    }

    interface OnSelect {
        void onSelect(int index);
    }

    private static final int MAX_PINS = 4;

    private final ArrayList<Background.Stop> pins = new ArrayList<>();
    private OnChange listener;
    private OnSelect selectListener;
    private boolean enabledState = true;

    private int selected = 0;
    private int active = -1;
    private boolean pressing;
    private long downAt;
    private float downX, downY;
    private boolean moved;
    private boolean onMark;   // the finger came down on a mark, so a hold removes it

    private final Paint rainbow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint veil = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hairline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float[] spot = new float[2];

    private float knobScale = 1f;

    private final Motion.Frame ticker = new Motion.Frame() {
        @Override
        public boolean onFrame(float dt) {
            float target = pressing ? 1.2f : 1f;
            float k = 1f - (float) Math.exp(-dt * 16f);
            knobScale += (target - knobScale) * k;
            boolean moving = Math.abs(target - knobScale) > 0.002f;
            if (!moving) knobScale = target;
            invalidate();
            return moving;
        }
    };

    ColorPad(Context c) {
        super(c);
        veil.setShader(new LinearGradient(0f, 0f, 0f, 1f,
                new int[]{0xFFFFFFFF, 0x00FFFFFF, 0xFF000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        hairline.setStyle(Paint.Style.STROKE);
        hairline.setStrokeWidth(Math.max(1f, Theme.dpf(0.8f)));
        hairline.setColor(0x1FFFFFFF);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Theme.dpf(2f));
        ring.setColor(0xFFFFFFFF);
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeWidth(Theme.dpf(0.8f));
        outline.setColor(0x33000000);
        dot.setStyle(Paint.Style.FILL);
    }

    void setOnChange(OnChange l) {
        listener = l;
    }

    void setOnSelect(OnSelect l) {
        selectListener = l;
    }

    /** Adopts the model's pins without firing a change back at it. */
    void setStops(List<Background.Stop> next) {
        if (next == null) return;
        pins.clear();
        for (Background.Stop st : next) pins.add(st.copy());
        if (selected >= pins.size()) selected = Math.max(0, pins.size() - 1);
        invalidate();
    }

    int selectedIndex() {
        return selected;
    }

    void setSelectedIndex(int i) {
        if (pins.isEmpty()) return;
        selected = Math.max(0, Math.min(i, pins.size() - 1));
        if (selectListener != null) selectListener.onSelect(selected);
        invalidate();
    }

    /** Drops a new pin beside the picked one, in the same colour, ready to be moved. */
    void addPin() {
        if (pins.size() >= MAX_PINS) return;
        Background.Stop from = pins.isEmpty()
                ? new Background.Stop(0.5f, 0.5f, 0xFF33436B) : pins.get(selected);
        pins.add(new Background.Stop(Motion.clamp(from.fx + 0.14f, 0.02f, 0.98f),
                Motion.clamp(from.fy + 0.14f, 0.02f, 0.98f), from.color));
        selected = pins.size() - 1;
        if (selectListener != null) selectListener.onSelect(selected);
        emit();
        invalidate();
    }

    /** Takes the last pin away, never the base one. */
    void removePin() {
        if (pins.size() <= 1) return;
        pins.remove(pins.size() - 1);
        if (selected >= pins.size()) selected = Math.max(0, pins.size() - 1);
        if (selectListener != null) selectListener.onSelect(selected);
        emit();
        invalidate();
    }

    int count() {
        return pins.size();
    }

    void setEnabledState(boolean v) {
        if (enabledState == v) return;
        enabledState = v;
        animate().alpha(v ? 1f : 0.32f).setDuration(180).start();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int h = Theme.dp(84f);
        if (MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY) h = MeasureSpec.getSize(hSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        box.set(0f, 0f, w, h);
        veil.setShader(new LinearGradient(0f, 0f, 0f, h,
                new int[]{0xFFFFFFFF, 0x00FFFFFF, 0xFF000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        buildRainbow();
    }

    private void buildRainbow() {
        float w = Math.max(1f, getWidth());
        int[] stops = new int[13];
        for (int i = 0; i <= 12; i++) {
            stops[i] = Color.HSVToColor(new float[]{i * 30f, 0.65f, 1f});
        }
        rainbow.setShader(new LinearGradient(0f, 0f, w, 0f, stops, null, Shader.TileMode.CLAMP));
    }

    /** The colour a spot on the pad stands for. */
    private int colorAt(float x, float y) {
        float hue = Motion.clamp(x / Math.max(1f, getWidth()), 0f, 0.9999f) * 360f;
        float tone = Motion.clamp(y / Math.max(1f, getHeight()), 0f, 1f);
        int pure = Color.HSVToColor(new float[]{hue, 0.65f, 1f});
        if (tone < 0.5f) return Background.mix(Color.WHITE, pure, tone * 2f);
        return Background.mix(pure, Color.BLACK, (tone - 0.5f) * 2f);
    }

    /**
     * Where a colour sits on the pad.
     *
     * <p>Not an exact inverse — the pad tints and shades a fixed-saturation hue, so a
     * washed colour loses saturation and a shaded one keeps it. Close enough to park a
     * mark under its own colour.
     */
    private void colorPoint(int color, float[] out) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        float tone;
        if (hsv[1] < 0.04f) tone = hsv[2] > 0.5f ? 0f : 1f;
        else if (hsv[2] > 0.97f) tone = (1f - Math.min(1f, hsv[1] / 0.65f)) * 0.5f;
        else tone = 0.5f + (1f - hsv[2]) * 0.5f;
        out[0] = Motion.clamp(hsv[0] / 360f, 0f, 1f) * Math.max(1f, getWidth());
        out[1] = Motion.clamp(tone, 0f, 1f) * Math.max(1f, getHeight());
    }

    @Override
    protected void onDraw(Canvas c) {
        float r = Theme.dpf(17f);
        c.drawRoundRect(box, r, r, rainbow);
        c.drawRoundRect(box, r, r, veil);
        c.drawRoundRect(box, r, r, hairline);

        for (int i = 0; i < pins.size(); i++) {
            Background.Stop st = pins.get(i);
            colorPoint(st.color, spot);
            boolean on = i == selected;
            float size = Theme.dpf(on ? 9.5f : 8f);
            if (on && pressing) size = Theme.dpf(11f) * knobScale;
            if (!on) {
                // the picked mark is what a drag repaints; the rest are a reminder
                c.saveLayerAlpha(null, 110);
            }
            dot.setColor(st.color);
            c.drawCircle(spot[0], spot[1], size, dot);
            c.drawCircle(spot[0], spot[1], size, ring);
            c.drawCircle(spot[0], spot[1], size + Theme.dpf(1.6f), outline);
            if (!on) c.restore();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!enabledState) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                pressing = true;
                moved = false;
                downAt = System.currentTimeMillis();
                downX = e.getX();
                downY = e.getY();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                int hit = nearest(e.getX(), e.getY());
                onMark = hit >= 0;
                if (onMark) setSelectedIndex(hit);
                active = selected;
                if (!onMark) paint(e.getX(), e.getY());
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                Motion.add(ticker);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                if (Math.abs(e.getX() - downX) > Theme.dpf(4f)
                        || Math.abs(e.getY() - downY) > Theme.dpf(4f)) {
                    moved = true;
                }
                if (moved) paint(e.getX(), e.getY());
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (onMark && active >= 0 && !moved
                        && System.currentTimeMillis() - downAt > 550 && pins.size() > 1) {
                    // a hold on a mark takes that colour away
                    pins.remove(Math.min(active, pins.size() - 1));
                    selected = Math.min(selected, pins.size() - 1);
                    if (selectListener != null) selectListener.onSelect(selected);
                    emit();
                }
                active = -1;
                onMark = false;
                pressing = false;
                Motion.add(ticker);
                invalidate();
                performClick();
                return true;
            }
        }
        return true;
    }

    /** Repaints the picked pin: colour only, its place on the glass stays put. */
    private void paint(float x, float y) {
        if (pins.isEmpty()) return;
        Background.Stop st = pins.get(Math.min(selected, pins.size() - 1));
        st.color = colorAt(x, y);
        emit();
        invalidate();
    }

    private int nearest(float x, float y) {
        float best = Theme.dpf(20f);
        int found = -1;
        for (int i = 0; i < pins.size(); i++) {
            colorPoint(pins.get(i).color, spot);
            float d = (float) Math.hypot(spot[0] - x, spot[1] - y);
            if (d < best) {
                best = d;
                found = i;
            }
        }
        return found;
    }

    private void emit() {
        if (listener != null) listener.onStops(pins);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
