package com.still.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** The bottom layer of the window: palette colour plus the optional background sheet. */
final class BackdropView extends View {

    private Background background;
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG
            | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);

    BackdropView(Context c) {
        super(c);
    }

    void setBackground(Background b) {
        background = b;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (background == null) {
            c.drawColor(Theme.BG);
            return;
        }
        background.draw(c, getWidth(), getHeight(), bitmapPaint);
    }
}
