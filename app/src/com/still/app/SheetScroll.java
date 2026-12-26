package com.still.app;

import android.content.Context;
import android.view.View;
import android.widget.ScrollView;

/**
 * The parameter area of the sheet.
 *
 * <p>It grows with whatever is folded open and stops at a ceiling — beyond that the
 * panel scrolls instead of swallowing the picture. Without the ceiling, opening every
 * group (there are a lot of them now) would push the stage off screen.
 */
final class SheetScroll extends ScrollView {

    private int ceiling;

    SheetScroll(Context c) {
        super(c);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setClipToPadding(false);
        setFillViewport(false);
    }

    void setCeiling(int px) {
        ceiling = px;
        requestLayout();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int width = MeasureSpec.getSize(wSpec);
        super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int height = getMeasuredHeight();
        if (ceiling > 0 && height > ceiling) {
            setMeasuredDimension(width, ceiling);
        }
    }

    /** Puts the view back at the top when the page underneath was swapped. */
    void rewind() {
        View child = getChildAt(0);
        if (child != null) scrollTo(0, 0);
    }
}
