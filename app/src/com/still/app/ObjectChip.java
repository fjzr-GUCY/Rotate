package com.still.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.View;

/** One square in the object strip: artwork, a colour swatch, or the "+" that adds one. */
final class ObjectChip extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    private Bitmap thumb;
    private int fill = 0xFF14141A;
    private boolean plus;
    private boolean selected;
    private boolean marked;

    ObjectChip(Context c) {
        super(c);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Theme.dpf(2f));
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(Theme.dpf(1.8f));
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setColor(0x99FFFFFF);
    }

    void set(Bitmap bitmap, int color, boolean isPlus) {
        thumb = bitmap;
        fill = color;
        plus = isPlus;
        invalidate();
    }

    @Override
    public void setSelected(boolean v) {
        if (selected == v) return;
        selected = v;
        invalidate();
    }

    /**
     * The chip is part of a batch. A corner tick, not a full ring: the ring is the
     * panel's own "this is what the sliders are editing" mark, and in batch mode the
     * two answers are different — many are in, one is being read.
     */
    void setMarked(boolean v) {
        if (marked == v) return;
        marked = v;
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int side = Theme.dp(46f);
        setMeasuredDimension(side, side);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float r = Theme.dpf(13f);
        box.set(Theme.dpf(1.6f), Theme.dpf(1.6f), w - Theme.dpf(1.6f), h - Theme.dpf(1.6f));

        c.save();
        c.clipPath(round(box, r));
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(plus ? 0x14FFFFFF : fill);
        c.drawRect(box, paint);
        if (!plus && thumb != null && !thumb.isRecycled()) {
            float k = Math.max(box.width() / thumb.getWidth(), box.height() / thumb.getHeight());
            float tw = thumb.getWidth() * k, th = thumb.getHeight() * k;
            c.drawBitmap(thumb, box.centerX() - tw / 2f, box.centerY() - th / 2f,
                    new Paint(Paint.FILTER_BITMAP_FLAG));
        }
        c.restore();

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, Theme.dpf(0.9f)));
        paint.setColor(selected ? 0x00000000 : 0x1FFFFFFF);
        c.drawRoundRect(box, r, r, paint);

        if (plus) {
            float cx = w / 2f, cy = h / 2f, arm = Theme.dpf(9f);
            c.drawLine(cx - arm, cy, cx + arm, cy, ink);
            c.drawLine(cx, cy - arm, cx, cy + arm, ink);
        }

        if (selected) {
            ring.setColor(0xF2FFFFFF);
            box.inset(Theme.dpf(1.4f), Theme.dpf(1.4f));
            c.drawRoundRect(box, r, r, ring);
        }

        if (marked) {
            // soft wash + a tick at the top-right, so a marked chip still reads as art;
            // the disc keeps the tick legible over a white glow as well as a black one
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x33FFFFFF);
            c.drawRoundRect(box, r, r, paint);
            float arm = Theme.dpf(4.2f);
            float cx = w - Theme.dpf(13f), cy = Theme.dpf(13f);
            paint.setColor(0x8C000000);
            c.drawCircle(cx, cy, Theme.dpf(8.5f), paint);
            ink.setColor(0xFFFFFFFF);
            ink.setStrokeWidth(Theme.dpf(2.2f));
            c.drawLine(cx - arm, cy, cx - arm * 0.2f, cy + arm * 0.85f, ink);
            c.drawLine(cx - arm * 0.2f, cy + arm * 0.85f, cx + arm, cy - arm * 0.7f, ink);
            ink.setColor(0x99FFFFFF);
            ink.setStrokeWidth(Theme.dpf(1.8f));
        }
    }

    private android.graphics.Path round(RectF r, float radius) {
        android.graphics.Path p = new android.graphics.Path();
        p.addRoundRect(r, radius, radius, android.graphics.Path.Direction.CW);
        return p;
    }

    @Override
    public boolean performClick() {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        return super.performClick();
    }
}
