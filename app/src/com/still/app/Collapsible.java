package com.still.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A titled group that folds open with a spring-driven height. Any number may be open. */
public final class Collapsible extends LinearLayout implements Motion.Frame {

    private final TextView titleView;
    private final TextView summaryView;
    private final Chevron chevron;
    private final LinearLayout body;
    private final Motion.Spring progress;

    private boolean open;
    private int fullHeight;

    public Collapsible(Context c, String title, boolean startOpen) {
        super(c);
        setOrientation(VERTICAL);

        LinearLayout header = new LinearLayout(c);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, 0);

        titleView = new TextView(c);
        titleView.setText(title);
        titleView.setTextSize(12.6f);
        titleView.setTypeface(Theme.med());
        titleView.setTextColor(Theme.TEXT);
        titleView.setLetterSpacing(0.06f);
        titleView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        header.addView(titleView, tlp);

        summaryView = new TextView(c);
        summaryView.setTextSize(10.8f);
        summaryView.setTypeface(Theme.mono());
        summaryView.setTextColor(Theme.TEXT_DIM);
        summaryView.setIncludeFontPadding(false);
        summaryView.setGravity(Gravity.END);
        header.addView(summaryView, new LinearLayout.LayoutParams(WRAP, WRAP));

        chevron = new Chevron(c);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(Theme.dp(12), Theme.dp(12));
        clp.leftMargin = Theme.dp(10);
        header.addView(chevron, clp);

        addView(header, new LinearLayout.LayoutParams(MATCH, Theme.dp(34)));

        body = new LinearLayout(c);
        body.setOrientation(VERTICAL);
        body.setPadding(0, Theme.dp(2), 0, Theme.dp(4));
        addView(body, new LinearLayout.LayoutParams(MATCH, WRAP));

        header.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                setOpen(!open, true);
            }
        });

        progress = new Motion.Spring(startOpen ? 1f : 0f);
        open = startOpen;
        body.setVisibility(startOpen ? VISIBLE : GONE);
        body.setAlpha(startOpen ? 1f : 0f);
        chevron.setRotation(startOpen ? 180f : 0f);
    }

    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    public LinearLayout body() {
        return body;
    }

    public boolean isOpen() {
        return open;
    }

    public void setSummary(String s) {
        summaryView.setText(s);
    }

    public void setOpen(boolean value, boolean animate) {
        if (open == value) return;
        open = value;
        fullHeight = measureFull();
        if (!animate || fullHeight == 0) {
            progress.jump(value ? 1f : 0f);
            applyProgress(true);
            return;
        }
        body.setVisibility(VISIBLE);
        applyProgress(false);          // clamp to the current height before animating
        progress.to(value ? 1f : 0f);
        Motion.add(this);
    }

    private int measureFull() {
        int w = body.getWidth();
        if (w <= 0) w = getWidth() - getPaddingLeft() - getPaddingRight();
        if (w <= 0) return 0;
        body.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        return body.getMeasuredHeight();
    }

    private void applyProgress(boolean settled) {
        float p = Motion.clamp(progress.x, 0f, 1f);
        ViewGroup.LayoutParams lp = body.getLayoutParams();
        if (settled) {
            lp.height = open ? WRAP : 0;
        } else {
            lp.height = Math.round(fullHeight * p);
        }
        body.setLayoutParams(lp);
        body.setAlpha(settled ? (open ? 1f : 0f) : p);
        chevron.setRotation(180f * p);
        body.setVisibility(settled && !open ? GONE : VISIBLE);
    }

    @Override
    public boolean onFrame(float dt) {
        boolean moving = progress.step(dt);
        applyProgress(!moving);
        return moving;
    }

    /** The little fold arrow. */
    static final class Chevron extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Chevron(Context c) {
            super(c);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.2f, Theme.dpf(1.2f)));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0x8CFFFFFF);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            path.reset();
            path.moveTo(w * 0.22f, h * 0.40f);
            path.lineTo(w * 0.50f, h * 0.66f);
            path.lineTo(w * 0.78f, h * 0.40f);
            canvas.drawPath(path, paint);
        }
    }
}
