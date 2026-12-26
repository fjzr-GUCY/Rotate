package com.still.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * A plate button: pressed with a damped spring, lifts on the rebound, blooms a
 * soft light from the contact point. No ripples, no durinal easing curves.
 */
public final class MotionButton extends FrameLayout {

    public static final int GHOST = 0;
    public static final int PRIMARY = 1;
    public static final int TOGGLE = 2;

    private final int style;
    private final TextView label;

    private final Paint platePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Matrix bloomMatrix = new Matrix();
    private RadialGradient bloomShader;

    private final Motion.Spring press = new Motion.Spring(0f);
    private float bloom;
    private float bloomTarget;
    private float touchX, touchY;
    private boolean toggled;
    private boolean dimmed;
    private boolean down;

    private Runnable onToggleChanged;

    private final Motion.Frame ticker = new Motion.Frame() {
        @Override
        public boolean onFrame(float dt) {
            boolean moving = press.step(dt);
            float k = 1f - (float) Math.exp(-dt * 15f);
            bloom += (bloomTarget - bloom) * k;
            boolean bloomMoving = Math.abs(bloomTarget - bloom) > 0.004f;
            if (!bloomMoving) bloom = bloomTarget;

            setScaleX(1f - 0.050f * press.x);
            setScaleY(1f - 0.058f * press.x);
            invalidate();
            return moving || bloomMoving;
        }
    };

    public MotionButton(Context c, String text, int style) {
        super(c);
        this.style = style;
        setWillNotDraw(false);
        setClickable(true);

        label = new TextView(c);
        label.setText(text);
        label.setTextSize(13.2f);
        label.setLetterSpacing(0.06f);
        label.setTypeface(style == PRIMARY ? Theme.med() : Theme.reg());
        label.setTextColor(style == PRIMARY ? Theme.INK_ON_LIGHT : Theme.TEXT);
        label.setIncludeFontPadding(false);
        label.setGravity(android.view.Gravity.CENTER);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.gravity = android.view.Gravity.CENTER;
        addView(label, lp);

        bloomShader = new RadialGradient(0f, 0f, Theme.dpf(86f),
                style == PRIMARY ? 0x22000000 : 0x2EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
        bloomPaint.setShader(bloomShader);

        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(Math.max(1f, Theme.dpf(0.8f)));
        setPivotX(0f);
        setPivotY(0f);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        setPivotX(w / 2f);
        setPivotY(h / 2f);
        rect.set(0f, 0f, w, h);
    }

    public void setDimmed(boolean v) {
        if (dimmed == v) return;
        dimmed = v;
        animate().cancel();
        animate().alpha(v ? 0.30f : 1f).setDuration(180).start();
    }

    public boolean isToggled() {
        return toggled;
    }

    /** For buttons whose label carries a count. */
    public void setText(String text) {
        label.setText(text);
    }

    public void setToggled(boolean v) {
        if (toggled == v) return;
        toggled = v;
        label.setTextColor(v ? 0xFFFFFFFF : (style == PRIMARY ? Theme.INK_ON_LIGHT : Theme.TEXT));
        if (onToggleChanged != null) onToggleChanged.run();
        invalidate();
    }

    public void setOnToggleChanged(Runnable r) {
        onToggleChanged = r;
    }

    private boolean inside(float x, float y) {
        return x > -Theme.dpf(8) && x < getWidth() + Theme.dpf(8)
                && y > -Theme.dpf(8) && y < getHeight() + Theme.dpf(8);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (dimmed) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down = true;
                touchX = e.getX();
                touchY = e.getY();
                press.to(1f);
                bloomTarget = 1f;
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                Motion.add(ticker);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (down && !inside(e.getX(), e.getY())) {
                    down = false;
                    press.to(0f);
                    bloomTarget = 0f;
                    Motion.add(ticker);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (down) {
                    down = false;
                    press.to(0f);
                    bloomTarget = 0f;
                    Motion.add(ticker);
                    if (inside(e.getX(), e.getY())) fire();
                } else {
                    bloomTarget = 0f;
                    Motion.add(ticker);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                down = false;
                press.to(0f);
                bloomTarget = 0f;
                Motion.add(ticker);
                return true;
        }
        return true;
    }

    private void fire() {
        if (style == TOGGLE) {
            toggled = !toggled;
            label.setTextColor(toggled ? 0xFFFFFFFF : Theme.TEXT);
            if (onToggleChanged != null) onToggleChanged.run();
        }
        performClick();
    }

    @Override
    public boolean performClick() {
        invalidate();
        return super.performClick();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        float r = h / 2f;
        if (w <= 0 || h <= 0) return;

        int fill;
        if (style == PRIMARY) {
            int a = (int) (255 - 26 * press.x);
            fill = (a << 24) | 0x00F7F7F8;
            edgePaint.setColor(0x00000000);
        } else if (style == TOGGLE && toggled) {
            fill = 0x2EFFFFFF;
            edgePaint.setColor(0x3DFFFFFF);
        } else {
            int alpha = 15 + (int) (20 * press.x);
            fill = (alpha << 24) | 0x00FFFFFF;
            edgePaint.setColor(0x1FFFFFFF);
        }
        platePaint.setColor(fill);
        c.drawRoundRect(rect, r, r, platePaint);

        if (bloom > 0.004f) {
            bloomMatrix.setTranslate(touchX, touchY);
            bloomShader.setLocalMatrix(bloomMatrix);
            bloomPaint.setAlpha((int) (255 * bloom));
            c.drawRoundRect(rect, r, r, bloomPaint);
        }
        if (edgePaint.getColor() != 0) c.drawRoundRect(rect, r, r, edgePaint);
    }
}
