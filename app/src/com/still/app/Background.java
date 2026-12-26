package com.still.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * What sits behind the picture: a colour mixed from the palette, optionally covered
 * by a photograph of the user's own.
 *
 * <p>Unlike the picture, this layer belongs to the screen and not to the room. It does
 * not take the bearing, so turning the device leaves it where it is — and when the
 * panel itself turns, the layer turns with the glass instead of staying in the world.
 *
 * <p>The colour is stored as hue / tone / saturation rather than as an integer so the
 * pad can put its handle back where the user left it. Whatever the picture does not
 * cover stays palette colour: the image is a sheet laid on the board, not a new board.
 */
final class Background {

    /** One colour of the board, pinned to a spot on the glass. */
    static final class Stop {
        float fx, fy;          // 0..1 across the glass
        int color;

        Stop(float fx, float fy, int color) {
            this.fx = fx;
            this.fy = fy;
            this.color = color;
        }

        Stop copy() {
            return new Stop(fx, fy, color);
        }
    }

    /** The board is a soft blend of these; the first one also fills the gaps. */
    final java.util.ArrayList<Stop> stops = new java.util.ArrayList<>();

    /** Kept only so old scenes can be read; the panel no longer edits them. */
    float hue = 220f;
    float tone = 0.90f;
    float sat = 0.45f;

    /** Optional sheet on top of that colour. */
    boolean hasImage;
    File file;
    float zoom = 1f;          // multiplier over "cover"
    float panX, panY;         // fraction of the screen, -1..1
    float rotation;           // degrees
    float blur;               // 0..1, baked into a small bitmap

    private Bitmap art;       // decoded upright
    private Bitmap soft;      // what actually gets drawn (== art when sharp)
    private float softAt = -1f;
    private String artStamp;  // length:mtime of the file the pixels came from
    private int cached;       // 0 means "recompute"
    private final Paint bloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boardPaint = new Paint(Paint.ANTI_ALIAS_FLAG
            | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private Bitmap board;
    private int boardW, boardH;
    private int rev;           // bumped whenever the board would look different

    Background() {
        stops.add(new Stop(0.30f, 0.24f, 0xFF33436B));
        stops.add(new Stop(0.74f, 0.82f, 0xFF0D1015));
    }

    /* ------------------------------------------------------------------ */
    /* colour                                                              */
    /* ------------------------------------------------------------------ */

    /** The colour any gap shows: the first stop, which also anchors the blend. */
    int color() {
        if (!stops.isEmpty()) return stops.get(0).color;
        if (cached == 0) cached = blend();
        return cached;
    }

    void setStops(java.util.List<Stop> next) {
        if (next == null || next.isEmpty()) return;
        stops.clear();
        for (Stop st : next) stops.add(st.copy());
        cached = 0;
        rev++;
    }

    /** Average stop colour, for deciding whether the panel text should go dark. */
    int averageColor() {
        if (stops.isEmpty()) return color();
        long r = 0, g = 0, b = 0;
        for (Stop st : stops) {
            r += (st.color >> 16) & 0xFF;
            g += (st.color >> 8) & 0xFF;
            b += st.color & 0xFF;
        }
        int n = stops.size();
        return 0xFF000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
    }

    /** True when white ink would disappear on this colour. */
    boolean isLight() {
        int c = averageColor();
        double l = 0.2126 * ((c >> 16) & 0xFF) + 0.7152 * ((c >> 8) & 0xFF) + 0.0722 * (c & 0xFF);
        return l > 150;
    }

    void setHue(float v) {
        float h = ((v % 360f) + 360f) % 360f;
        if (h == hue) return;
        hue = h;
        cached = 0;
    }

    void setTone(float v) {
        float t = Motion.clamp(v, 0f, 1f);
        if (t == tone) return;
        tone = t;
        cached = 0;
    }

    void setSat(float v) {
        float s = Motion.clamp(v, 0f, 1f);
        if (s == sat) return;
        sat = s;
        cached = 0;
    }

    private int blend() {
        int pure = Color.HSVToColor(new float[]{hue, Math.max(0.0001f, sat), 1f});
        if (tone < 0.5f) return mix(Color.WHITE, pure, tone * 2f);
        return mix(pure, Color.BLACK, (tone - 0.5f) * 2f);
    }

    /** Straight sRGB blend — the same maths the pad's two gradients perform. */
    static int mix(int a, int b, float t) {
        float k = Motion.clamp(t, 0f, 1f);
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = Math.round(ar + (br - ar) * k);
        int g = Math.round(ag + (bg - ag) * k);
        int bl = Math.round(ab + (bb - ab) * k);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /* ------------------------------------------------------------------ */
    /* drawing                                                             */
    /* ------------------------------------------------------------------ */

    /**
     * Paints the layer. The colour always goes down first, so anything the picture
     * does not reach — smaller than the glass, turned, pushed aside — reads as board
     * rather than as a hole.
     */
    /**
     * Paints the board.
     *
     * <p>The sheet that used to live here is gone: a picture that belongs to the glass
     * is now just another object in the scene (an object with no sensor properties), so
     * it can be stacked, moved and panned like everything else. What remains is colour.
     */
    void draw(Canvas c, int w, int h, Paint paint) {
        drawBoard(c, w, h);
    }

    /**
     * Paints the board itself: the first stop as a base, then one soft bloom per
     * further stop. Overlapping radial falls read as a gradient without the seams a
     * stitched multi-stop shader would show when the stops sit at odd angles.
     */
    void drawBoard(Canvas c, int w, int h) {
        if (stops.isEmpty()) {
            c.drawColor(color());
            return;
        }
        c.drawColor(stops.get(0).color);
        if (stops.size() == 1) return;
        float radius = (float) Math.hypot(w, h) * 0.62f;
        for (int i = 1; i < stops.size(); i++) {
            Stop st = stops.get(i);
            bloomPaint.setShader(new android.graphics.RadialGradient(
                    st.fx * w, st.fy * h, radius,
                    new int[]{st.color, st.color & 0x00FFFFFF},
                    new float[]{0f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, bloomPaint);
        }
        bloomPaint.setShader(null);
    }

    /**
     * The whole board flattened to a bitmap, cached by its own layout.
     *
     * <p>The wallpaper draws through GL, where a set of radial falls would need one
     * shader each; baking them once keeps both renderers looking the same.
     */
    Bitmap board(int w, int h) {
        if (w <= 0 || h <= 0) return null;
        if (board != null && !board.isRecycled()
                && boardW == w && boardH == h && boardRev == rev) {
            return board;
        }
        Bitmap fresh = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(fresh);
        draw(c, w, h, boardPaint);
        if (board != null && !board.isRecycled()) board.recycle();
        board = fresh;
        boardW = w;
        boardH = h;
        boardRev = rev;
        return board;
    }

    private int boardRev = -1;

    Bitmap texture() {
        return soft != null ? soft : art;
    }

    int artWidth() {
        return art == null ? 0 : art.getWidth();
    }

    int artHeight() {
        return art == null ? 0 : art.getHeight();
    }

    /** Cover scale of this layer for a surface of the given size. */
    float cover(int w, int h) {
        if (art == null) return 1f;
        return Math.max(w / (float) art.getWidth(), h / (float) art.getHeight());
    }

    /* ------------------------------------------------------------------ */
    /* blur                                                                */
    /* ------------------------------------------------------------------ */

    /**
     * Bakes the blur into a much smaller bitmap.
     *
     * <p>A real blur pass per frame would cost more than the whole scene, and this
     * layer never moves by itself — so the work happens once, when the slider is let
     * go, and the draw simply stretches the small result back up. Halving the image
     * a few times before the final scale turns the single bilinear box into something
     * that reads as a soft focus rather than as big pixels.
     */
    static Bitmap soften(Bitmap src, float p) {
        try {
            int factor = Math.max(2, Math.round(1f + Motion.clamp(p, 0f, 1f) * 16f));
            int tw = Math.max(2, src.getWidth() / factor);
            int th = Math.max(2, src.getHeight() / factor);
            Bitmap cur = src;
            for (int i = 0; i < 3; i++) {
                int cw = Math.max(tw, cur.getWidth() / 2);
                int ch = Math.max(th, cur.getHeight() / 2);
                if (cw == cur.getWidth() && ch == cur.getHeight()) break;
                Bitmap next = Bitmap.createScaledBitmap(cur, cw, ch, true);
                if (cur != src) cur.recycle();
                cur = next;
            }
            if (cur.getWidth() != tw) {
                Bitmap next = Bitmap.createScaledBitmap(cur, tw,
                        Math.max(2, Math.round(tw * src.getHeight() / (float) src.getWidth())), true);
                if (cur != src) cur.recycle();
                cur = next;
            }
            return cur;
        } catch (Throwable t) {
            android.util.Log.w("rotate", "bg soften failed: " + t);
            return null;
        }
    }

    /** Rebuilds the drawable copy after the blur changed. */
    void prepare() {
        if (soft != null && softAt == blur) return;
        Bitmap old = soft;
        soft = null;
        softAt = -1f;
        if (old != null && old != art) old.recycle();
        if (art == null) return;
        soft = blur <= 0.002f ? art : soften(art, blur);
        if (soft == null) soft = art;
        softAt = blur;
    }

    /** Decodes the sheet if the numbers were loaded without the pixels. */
    void ensureArt() {
        if (art != null || !hasImage || file == null || !file.exists()) return;
        try {
            art = ImageLoader.decodeStill(file, 2048);
            artStamp = stamp();
            prepare();
        } catch (Throwable t) {
            android.util.Log.w("rotate", "bg decode failed: " + t);
            hasImage = false;
        }
    }

    /* ------------------------------------------------------------------ */
    /* intake                                                              */
    /* ------------------------------------------------------------------ */

    /** A decoded sheet plus the private file it was written to. */
    static final class Imported {
        final Bitmap art;
        final File file;

        Imported(Bitmap art, File file) {
            this.art = art;
            this.file = file;
        }
    }

    /**
     * Copies, decodes and stores a sheet — off the UI thread.
     *
     * <p>Encoding is the slow half, so it happens here; only {@link #adopt} touches the
     * live object, and that is a handful of assignments.
     */
    static Imported prepareImport(Context c, Uri uri) throws Exception {
        File tmp = new File(c.getCacheDir(), "bg-ingest.bin");
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("无法打开文件");
        FileOutputStream out = new FileOutputStream(tmp);
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.close();

        Bitmap bmp;
        try {
            bmp = ImageLoader.decodeStill(tmp, 2048);
        } finally {
            tmp.delete();
        }

        File dir = new File(c.getFilesDir(), "background");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法写入存储");
        File dest = new File(dir, "bg.bin");
        FileOutputStream dst = new FileOutputStream(dest);
        boolean alpha = bmp.hasAlpha();
        boolean ok = bmp.compress(alpha ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG,
                alpha ? 100 : 92, dst);
        dst.close();
        if (!ok) throw new Exception("无法保存背景");
        return new Imported(bmp, dest);
    }

    /** Installs a prepared sheet and puts its framing back to the neutral default. */
    void adopt(Imported im) {
        if (soft != null && soft != art) soft.recycle();
        soft = null;
        softAt = -1f;
        if (art != null && art != im.art) art.recycle();
        art = im.art;
        file = im.file;
        artStamp = stamp();
        hasImage = true;
        zoom = 1f;
        panX = panY = 0f;
        rotation = 0f;
        blur = 0f;
        rev++;
        prepare();
    }

    private String stamp() {
        if (file == null) return null;
        return file.length() + ":" + file.lastModified();
    }

    /**
     * True when {@code o} still points at the very bytes this object has decoded.
     *
     * <p>Re-importing writes the same file name, so the path alone is not enough — the
     * size and timestamp of the bytes are what tell a new sheet from a recoloured one.
     */
    boolean sameArt(Background o) {
        if (file == null || o.file == null) return file == null && o.file == null;
        if (!file.getAbsolutePath().equals(o.file.getAbsolutePath())) return false;
        String now = o.file.length() + ":" + o.file.lastModified();
        return artStamp != null && artStamp.equals(now);
    }

    /**
     * Takes the numbers from a freshly loaded copy without dropping the decoded pixels.
     *
     * <p>The wallpaper reloads its frame on every preference write — a colour drag alone
     * would otherwise decode two megapixels each time.
     */
    void copySettingsFrom(Background o) {
        boolean blurChanged = o.blur != blur;
        hue = o.hue;
        tone = o.tone;
        sat = o.sat;
        zoom = o.zoom;
        panX = o.panX;
        panY = o.panY;
        rotation = o.rotation;
        blur = o.blur;
        cached = 0;
        rev++;
        if (blurChanged) {
            softAt = -1f;
            prepare();
        }
    }

    void clearArt() {
        if (file != null) file.delete();
        file = null;
        hasImage = false;
        if (soft != null && soft != art) soft.recycle();
        soft = null;
        softAt = -1f;
        if (art != null) art.recycle();
        art = null;
        zoom = 1f;
        panX = panY = 0f;
        rotation = 0f;
        blur = 0f;
        rev++;
    }

    /* ------------------------------------------------------------------ */
    /* presets                                                             */
    /* ------------------------------------------------------------------ */

    /**
     * Scaling at the sheet's own angle.
     *
     * <p>A rotated rectangle no longer lines up with the glass, so the plain
     * "cover / fit" pair is wrong: the sheet has to be turned first and then measured
     * by its axis-aligned footprint. {@code contain} uses that footprint; {@code fill}
     * uses the reverse test — the screen's footprint inside the turned sheet — which is
     * the smallest scale that leaves no colour showing at the corners.
     */
    float containScale(int w, int h) {
        if (art == null || w <= 0 || h <= 0) return 1f;
        double r = Math.toRadians(rotation);
        double c = Math.abs(Math.cos(r)), s = Math.abs(Math.sin(r));
        double boxW = art.getWidth() * c + art.getHeight() * s;
        double boxH = art.getWidth() * s + art.getHeight() * c;
        return (float) Math.min(w / boxW, h / boxH);
    }

    float fillScale(int w, int h) {
        if (art == null || w <= 0 || h <= 0) return 1f;
        double r = Math.toRadians(rotation);
        double c = Math.abs(Math.cos(r)), s = Math.abs(Math.sin(r));
        return (float) Math.max((w * c + h * s) / art.getWidth(),
                (w * s + h * c) / art.getHeight());
    }

    /** Preset expressed the way this layer stores size: a multiple of "cover". */
    float presetZoom(int preset, int w, int h) {
        float cover = cover(w, h);
        if (cover <= 0f) return 1f;
        switch (preset) {
            case StageView.PRESET_FILL:
                return fillScale(w, h) / cover;
            case StageView.PRESET_CONTAIN:
                return containScale(w, h) / cover;
            case StageView.PRESET_RAW:
            default:
                return 1f / cover;      // one picture pixel per screen pixel
        }
    }

    /* ------------------------------------------------------------------ */
    /* persistence                                                         */
    /* ------------------------------------------------------------------ */

    org.json.JSONObject toJson() {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            o.put("h", hue);
            o.put("t", tone);
            o.put("s", sat);
            org.json.JSONArray arr = new org.json.JSONArray();
            for (Stop st : stops) {
                org.json.JSONArray one = new org.json.JSONArray();
                one.put((double) st.fx);
                one.put((double) st.fy);
                one.put(st.color);
                arr.put(one);
            }
            o.put("g", arr);
            o.put("z", zoom);
            o.put("x", panX);
            o.put("y", panY);
            o.put("r", rotation);
            o.put("b", blur);
            o.put("img", hasImage && file != null ? file.getName() : "");
        } catch (Exception ignored) {
            // JSONObject only throws on NaN, which the sliders cannot produce
        }
        return o;
    }

    void fromJson(org.json.JSONObject o, File dir) {
        if (o == null) return;
        hue = (float) o.optDouble("h", hue);
        tone = (float) o.optDouble("t", tone);
        sat = (float) o.optDouble("s", sat);
        org.json.JSONArray arr = o.optJSONArray("g");
        if (arr != null && arr.length() > 0) {
            stops.clear();
            for (int i = 0; i < arr.length() && i < 6; i++) {
                org.json.JSONArray one = arr.optJSONArray(i);
                if (one == null) continue;
                stops.add(new Stop((float) one.optDouble(0, 0.5),
                        (float) one.optDouble(1, 0.5), one.optInt(2, 0xFF14141A)));
            }
        } else {
            // v1 scene: one blended colour becomes a pair of stops of that colour
            int flat = blend();
            stops.clear();
            stops.add(new Stop(0.32f, 0.26f, mix(flat, 0xFFFFFFFF, 0.10f)));
            stops.add(new Stop(0.72f, 0.80f, mix(flat, 0xFF000000, 0.35f)));
        }
        rev++;
        zoom = (float) o.optDouble("z", 1);
        panX = (float) o.optDouble("x", 0);
        panY = (float) o.optDouble("y", 0);
        rotation = (float) o.optDouble("r", 0);
        blur = (float) o.optDouble("b", 0);
        cached = 0;
        String img = o.optString("img", "");
        if (!img.isEmpty()) {
            File f = new File(dir, img);
            if (f.exists()) {
                file = f;
                hasImage = true;
            }
        }
    }
}
