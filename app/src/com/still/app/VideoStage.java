package com.still.app;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;
import android.view.ViewGroup;

import java.io.File;

/**
 * The clip layer: a {@link TextureView} fed by a {@link MediaPlayer}.
 *
 * <p>A Canvas cannot paint decoded video frames, so the movie runs in its own
 * surface sandwiched between the stage's background and its border/vignette. The
 * picture transform is not computed here at all — {@link StageView} owns
 * angle/zoom/pan and writes them onto this view, which is why the physics around the
 * screen centre stays identical to a still.
 *
 * <p>The view is laid out at the clip's <em>encoded</em> size and never rescaled
 * internally, so one texture pixel is one view pixel and the ratio cannot drift. The
 * container's "rotate 90" tag is expressed as an extra turn of the whole view instead
 * of a texture transform: an earlier version compensated the surface stretch with
 * {@code TextureView.setTransform}, which quietly assumed the decoder fills the
 * surface by stretching. A decoder that instead fits the frame with letterboxing
 * turns that compensation into a {{(w/h)^2}} distortion.
 */
final class VideoStage extends TextureView implements TextureView.SurfaceTextureListener {

    private MediaPlayer player;
    private Surface surface;
    private File source;
    private int srcW, srcH;
    private int rotation;          // container tag, degrees clockwise
    private boolean wantPlay = true;
    private SizeListener sizeListener;

    /** The container can disagree with the decoder: anamorphic clips, padded heights. */
    interface SizeListener {
        void onDecodedSize(int width, int height);
    }

    VideoStage(Context c) {
        super(c);
        setOpaque(true);
        setSurfaceTextureListener(this);
        setVisibility(GONE);
    }

    /* ------------------------------------------------------------------ */
    /* content                                                             */
    /* ------------------------------------------------------------------ */

    void open(File file, int width, int height, int rotationDegrees) {
        close();
        source = file;
        srcW = Math.max(1, width);
        srcH = Math.max(1, height);
        rotation = rotationDegrees;
        wantPlay = true;
        setVisibility(VISIBLE);
        resize();
        prepareIfReady();
    }

    void close() {
        releasePlayer();
        source = null;
        setVisibility(GONE);
    }

    void setSizeListener(SizeListener l) {
        sizeListener = l;
    }

    /** Quarter turn baked into the container; the stage adds it to its own bearing. */
    int sourceRotation() {
        return rotation;
    }

    /** The current frame at encoded size, for flattening into a wallpaper. */
    android.graphics.Bitmap grabFrame() {
        try {
            return getBitmap(srcW, srcH);
        } catch (Throwable t) {
            return null;
        }
    }

    void play() {
        wantPlay = true;
        if (player != null) {
            try {
                if (!player.isPlaying()) player.start();
            } catch (Exception ignored) {
                // player in a transient state; the next prepare/resume will pick it up
            }
        }
    }

    void pause() {
        wantPlay = false;
        if (player != null) {
            try {
                if (player.isPlaying()) player.pause();
            } catch (Exception ignored) {
                // nothing to pause
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* layout                                                              */
    /* ------------------------------------------------------------------ */

    private void resize() {
        ViewGroup.LayoutParams lp = getLayoutParams();
        if (lp != null && (lp.width != srcW || lp.height != srcH)) {
            lp.width = srcW;
            lp.height = srcH;
            setLayoutParams(lp);
        }
        // rotate and scale about the middle of the frame, never about a corner
        setPivotX(srcW / 2f);
        setPivotY(srcH / 2f);
    }

    /* ------------------------------------------------------------------ */
    /* playback                                                            */
    /* ------------------------------------------------------------------ */

    private void prepareIfReady() {
        if (source == null || player != null || !isAvailable()) return;
        try {
            SurfaceTexture texture = getSurfaceTexture();
            if (texture == null) return;

            player = new MediaPlayer();
            player.setDataSource(source.getPath());
            surface = new Surface(texture);
            player.setSurface(surface);
            player.setLooping(true);
            // A picture pinned to the world has no business making noise; the clip is
            // here as a moving image, not as media.
            player.setVolume(0f, 0f);
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    // Believe the decoder, not the header: a clip whose sample aspect
                    // ratio is not 1:1 (or whose height was padded to a macroblock) is
                    // announced with different numbers than it is decoded at, and the
                    // surface must match the frames or the picture is stretched.
                    int vw = mp.getVideoWidth();
                    int vh = mp.getVideoHeight();
                    if (vw > 0 && vh > 0 && (vw != srcW || vh != srcH)) {
                        android.util.Log.i("rotate", "decoded " + vw + "x" + vh
                                + " (header said " + srcW + "x" + srcH + ")");
                        srcW = vw;
                        srcH = vh;
                        resize();
                        if (sizeListener != null) sizeListener.onDecodedSize(vw, vh);
                    }
                    if (wantPlay) mp.start();
                }
            });
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    android.util.Log.w("rotate", "video error " + what + "/" + extra);
                    releasePlayer();
                    return true;
                }
            });
            player.prepareAsync();
        } catch (Exception e) {
            android.util.Log.w("rotate", "video prepare failed: " + e);
            releasePlayer();
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
                // not started
            }
            player.release();
            player = null;
        }
        if (surface != null) {
            surface.release();
            surface = null;
        }
    }

    /* ------------------------------------------------------------------ */
    /* surface lifecycle                                                   */
    /* ------------------------------------------------------------------ */

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        prepareIfReady();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        setPivotX(srcW / 2f);
        setPivotY(srcH / 2f);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        releasePlayer();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        // frames arrive; nothing to do per frame
    }
}
