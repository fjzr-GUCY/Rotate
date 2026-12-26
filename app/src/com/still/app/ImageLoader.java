package com.still.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Movie;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Turns whatever the user picked into something the stage can draw.
 *
 * <p>Two paths share one result type. Stills keep the original fast route
 * (BitmapFactory + a sampling cap + EXIF rotation). Anything that carries a
 * timeline — animated GIF, animated WebP — is handed to the platform decoder so
 * we inherit its frame timing, disposal handling and looping instead of trying to
 * re-time frames ourselves.
 */
final class ImageLoader {

    private static final int MAX_EDGE = 2048;        // stills: texture budget
    private static final int MAX_ANIM_EDGE = 2048;   // animated: frames are costly

    /** A loaded picture — still, animated or a clip — plus what it measures. */
    static final class Content {
        final Drawable drawable;
        final Bitmap bitmap;      // recyclable source, null for animated/video
        final File video;         // non-null when the payload is a movie
        final int srcW, srcH;     // encoded frame size, as the decoder delivers it
        final int rotation;       // container rotation tag, degrees clockwise
        final int width, height;  // size the picture occupies once displayed upright
        final long durationMs;
        final boolean animated;
        final String kind;        // "GIF" / "WebP" / "MP4" / null
        File source;              // the ingest file on disk, for handing to the wallpaper

        Content(Drawable drawable, Bitmap bitmap, int width, int height,
                boolean animated, String kind) {
            this.drawable = drawable;
            this.bitmap = bitmap;
            this.video = null;
            this.srcW = width;
            this.srcH = height;
            this.rotation = 0;
            this.width = width;
            this.height = height;
            this.durationMs = 0;
            this.animated = animated;
            this.kind = kind;
        }

        private Content(File video, int srcW, int srcH, int rotation, int width, int height,
                        long durationMs) {
            this.drawable = null;
            this.bitmap = null;
            this.video = video;
            this.srcW = srcW;
            this.srcH = srcH;
            this.rotation = rotation;
            this.width = width;
            this.height = height;
            this.durationMs = durationMs;
            this.animated = true;
            this.kind = "MP4";
        }

        static Content video(File file, int srcW, int srcH, int rotation,
                             int width, int height, long durationMs) {
            return new Content(file, srcW, srcH, rotation, width, height, durationMs);
        }

        boolean isVideo() {
            return video != null;
        }

        /**
         * How many objects are looking at this picture.
         *
         * <p>One file used by twelve objects is one decode, not twelve: a composition
         * built out of copies of a single sprite used to carry twelve identical
         * megabyte bitmaps and twelve copies of the same texture. Whoever loaded it
         * owns the first reference; every further object {@link #retain() retains} one
         * and only the last {@link #release()} frees the pixels.
         */
        private int refs = 1;

        Content retain() {
            refs++;
            return this;
        }

        void release() {
            if (--refs > 0) return;
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    static Content load(Context c, Uri uri) throws Exception {
        return decode(copyToCache(c, uri));
    }

    /**
     * Decodes a file that is already ours. The wallpaper service keeps its own copy, so
     * it must not go through the ingest folder (which prunes anything it did not just
     * write, and would delete the picture the app is showing).
     */
    static Content loadDirect(File file) throws Exception {
        Content c = decode(file);
        c.source = file;
        return c;
    }

    private static Content decode(File cached) throws Exception {
        Content c;
        String container = sniff(cached);
        if ("video".equals(container)) c = probeVideo(cached);
        else if (container != null) c = loadFromDecoder(cached, container);
        else c = loadStill(cached);
        c.source = cached;
        return c;
    }

    /* ------------------------------------------------------------------ */
    /* stills                                                              */
    /* ------------------------------------------------------------------ */

    private static Content loadStill(File cached) throws Exception {
        Bitmap bmp = decodeStill(cached, MAX_EDGE);
        Drawable d = new BitmapDrawable(null, bmp);
        return new Content(d, bmp, bmp.getWidth(), bmp.getHeight(), false, null);
    }

    /**
     * Decodes a still with a sampling cap and the EXIF turn applied.
     *
     * <p>Shared with the background, which wants the pixels rather than a stage content:
     * it blurs them, so it needs a plain bitmap it can scale down.
     */
    static Bitmap decodeStill(File cached, int maxEdge) throws Exception {
        BitmapFactory.Options probe = new BitmapFactory.Options();
        probe.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(cached.getPath(), probe);
        int w = probe.outWidth, h = probe.outHeight;
        if (w <= 0 || h <= 0) throw new Exception("not an image");

        int sample = 1;
        while (Math.max(w, h) / sample > maxEdge) sample *= 2;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        opts.inDither = false;
        Bitmap bmp = BitmapFactory.decodeFile(cached.getPath(), opts);
        if (bmp == null) throw new Exception("decode failed");

        int rotation = exifRotation(cached.getPath());
        if (rotation != 0) {
            Matrix m = new Matrix();
            m.postRotate(rotation);
            Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (rotated != bmp) bmp.recycle();
            bmp = rotated;
        }
        return bmp;
    }

    /* ------------------------------------------------------------------ */
    /* GIF / WebP (with or without a timeline)                             */
    /* ------------------------------------------------------------------ */

    private static Content loadFromDecoder(File f, String container) throws Exception {
        if (Build.VERSION.SDK_INT >= 28) {
            final int[] measured = new int[2];
            final boolean[] animated = new boolean[1];

            ImageDecoder.Source source = ImageDecoder.createSource(f);
            Drawable d = ImageDecoder.decodeDrawable(source,
                    new ImageDecoder.OnHeaderDecodedListener() {
                        @Override
                        public void onHeaderDecoded(ImageDecoder decoder,
                                                    ImageDecoder.ImageInfo info,
                                                    ImageDecoder.Source src) {
                            android.util.Size s = info.getSize();
                            measured[0] = s.getWidth();
                            measured[1] = s.getHeight();
                            animated[0] = info.isAnimated();

                            // The wallpaper buffers these frames on a software Canvas,
                            // which refuses hardware bitmaps outright.
                            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);

                            int longest = Math.max(measured[0], measured[1]);
                            if (longest > MAX_ANIM_EDGE) {
                                float k = (float) MAX_ANIM_EDGE / longest;
                                measured[0] = Math.max(1, Math.round(measured[0] * k));
                                measured[1] = Math.max(1, Math.round(measured[1] * k));
                                decoder.setTargetSize(measured[0], measured[1]);
                            }
                        }
                    });

            if (d instanceof AnimatedImageDrawable) {
                AnimatedImageDrawable anim = (AnimatedImageDrawable) d;
                // The product promise is a picture that keeps moving in the world,
                // so it runs forever and is only paused while off screen.
                anim.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
            }
            int w = measured[0] > 0 ? measured[0] : d.getIntrinsicWidth();
            int h = measured[1] > 0 ? measured[1] : d.getIntrinsicHeight();
            if (w <= 0 || h <= 0) throw new Exception("decode failed");

            boolean anim = d instanceof AnimatedImageDrawable;
            Bitmap recyclable = (d instanceof BitmapDrawable) ? ((BitmapDrawable) d).getBitmap() : null;
            return new Content(d, recyclable, w, h, anim, anim ? tag(container) : null);
        }

        // API 21..27: only the legacy Movie decoder knows how to walk GIF frames.
        if ("gif".equals(container)) {
            Movie movie = Movie.decodeFile(f.getPath());
            if (movie != null && movie.width() > 0) {
                // duration()==0 means a single frame: the drawable simply holds still
                GifMovieDrawable d = new GifMovieDrawable(movie);
                return new Content(d, null, movie.width(), movie.height(),
                        movie.duration() > 0, movie.duration() > 0 ? "GIF" : null);
            }
        }
        throw new Exception("需要 Android 9 及以上才能播放这种动图");
    }

    /**
     * Reads the clip's geometry. A phone shoots portrait by encoding landscape and
     * tagging the frame "rotate 90", so the readable size is the swapped one while the
     * decoded frame stays as encoded — both numbers are kept.
     */
    private static Content probeVideo(File f) throws Exception {
        MediaMetadataRetriever probe = new MediaMetadataRetriever();
        try {
            probe.setDataSource(f.getPath());
            int w = number(probe.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h = number(probe.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rot = number(probe.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            long dur = number(probe.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION));
            if (w <= 0 || h <= 0) throw new Exception("这个视频无法解码");
            rot = ((rot % 360) + 360) % 360;
            boolean swap = rot == 90 || rot == 270;
            return Content.video(f, w, h, rot, swap ? h : w, swap ? w : h, dur);
        } finally {
            try { probe.release(); } catch (Exception ignored) { }
        }
    }

    private static int number(String s) {
        try {
            return s == null ? 0 : Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static String tag(String container) {
        return "gif".equals(container) ? "GIF" : "WebP";
    }

    /* ------------------------------------------------------------------ */
    /* ingestion                                                           */
    /* ------------------------------------------------------------------ */

    /**
     * Every ingest lands in its own file. Overwriting one fixed name would pull the
     * ground out from under a clip that is still being read by the player; the old
     * inode survives on the open descriptor, but the next copy would then be a
     * different movie than the one on screen.
     */
    private static File copyToCache(Context c, Uri uri) throws Exception {
        File dir = new File(c.getCacheDir(), "ingest");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("cache unavailable");
        File cached = new File(dir, "media-" + System.currentTimeMillis() + ".bin");

        File[] stale = dir.listFiles();
        if (stale != null) {
            for (File f : stale) {
                if (!f.equals(cached)) f.delete();
            }
        }

        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("cannot open stream");
        FileOutputStream out = new FileOutputStream(cached);
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.close();
        return cached;
    }

    /** Container sniff. BitmapFactory would happily return frame one and drop the rest. */
    private static String sniff(File f) {
        InputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] b = new byte[16];
            int n = in.read(b);
            if (n >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') {
                return "gif";
            }
            if (n >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                    && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
                return "webp";
            }
            if (n >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
                return "video";
            }
        } catch (Exception ignored) {
            // unreadable header: let the still path produce the error
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
        }
        return null;
    }

    private static int exifRotation(String path) {
        try {
            ExifInterface exif = new ExifInterface(path);
            int o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
            switch (o) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    return 90;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    return 180;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    return 270;
                default:
                    return 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }
}
