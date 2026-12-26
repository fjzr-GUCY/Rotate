package com.still.app;

import android.graphics.Canvas;
import android.graphics.Movie;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

/**
 * A GIF played through the legacy {@link Movie} decoder, for API 21..27.
 *
 * <p>Movie exposes a total duration but no per-frame delays, so the timeline is
 * driven off the wall clock at a fixed refresh: each tick asks the decoder for the
 * frame that belongs to the current moment. That keeps playback correct even if a
 * tick is late, which a per-frame increment would not.
 */
final class GifMovieDrawable extends Drawable {

    private static final int TICK_MS = 24;   // ~40 fps ceiling; Movie picks the real frame

    private final Movie movie;
    private final int duration;

    private boolean running;
    private long startedAt;
    private int time;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            invalidateSelf();
            scheduleSelf(this, SystemClock.uptimeMillis() + TICK_MS);
        }
    };

    GifMovieDrawable(Movie movie) {
        this.movie = movie;
        this.duration = Math.max(0, movie.duration());
    }

    void start() {
        if (running || duration <= 0) return;
        running = true;
        startedAt = SystemClock.uptimeMillis() - time;   // resume where we stopped
        scheduleSelf(tick, SystemClock.uptimeMillis() + TICK_MS);
    }

    void stop() {
        if (!running) return;
        running = false;
        unscheduleSelf(tick);
    }

    boolean isRunning() {
        return running;
    }

    @Override
    public void draw(Canvas canvas) {
        if (duration <= 0) {
            movie.setTime(0);
        } else if (running) {
            time = (int) ((SystemClock.uptimeMillis() - startedAt) % duration);
            movie.setTime(time);
        }
        Rect b = getBounds();
        canvas.save();
        canvas.translate(b.left, b.top);
        canvas.scale(b.width() / (float) movie.width(), b.height() / (float) movie.height());
        movie.draw(canvas, 0, 0);
        canvas.restore();
    }

    @Override
    public int getIntrinsicWidth() {
        return movie.width();
    }

    @Override
    public int getIntrinsicHeight() {
        return movie.height();
    }

    @Override
    public void setAlpha(int alpha) {
        // Movie draws through the canvas; alpha is applied by the caller's paint stack
    }

    @Override
    public void setColorFilter(android.graphics.ColorFilter cf) {
        // not needed by the stage
    }

    @Override
    public int getOpacity() {
        return android.graphics.PixelFormat.TRANSLUCENT;
    }
}
