package com.still.app;

import java.util.ArrayList;

/**
 * The whole composition: a board, a stack of objects, and what the panel is editing.
 *
 * <p>Selection is one of three things — the background, one object, or that object's
 * rotation centre — and the bottom sheet follows it. The list order is the paint
 * order: later objects sit on top.
 */
final class Scene {

    final Background bg = new Background();
    final ArrayList<SceneObject> objects = new ArrayList<>();

    int selected = -1;        // -1 = background
    boolean centre;           // the selected object's rotation centre is focused
    boolean locked;           // every parameter frozen except the bearing

    SceneObject object() {
        if (selected < 0 || selected >= objects.size()) return null;
        return objects.get(selected);
    }

    SceneObject videoObject() {
        for (SceneObject o : objects) if (o.isVideo()) return o;
        return null;
    }

    boolean hasTilt() {
        for (SceneObject o : objects) {
            if (o.tilts && o.content != null) return true;
        }
        return false;
    }

    /** True when any object needs the bearing to move. */
    boolean hasLocked() {
        for (SceneObject o : objects) {
            if (o.gyro && o.content != null && o.gain != 0f) return true;
        }
        return false;
    }

    boolean hasVideo() {
        return videoObject() != null;
    }

    /** True while any object is running an effect script, so the glass keeps redrawing. */
    boolean hasScript() {
        for (SceneObject o : objects) if (o.hasScript()) return true;
        return false;
    }

    /** True while any object runs a pixel effect, so both renderers keep redrawing. */
    boolean hasFx() {
        for (SceneObject o : objects) if (o.hasFx()) return true;
        return false;
    }

    /**
     * One answer for both renderers: does this scene need a frame even when the
     * sensors are still? Keeping that question here means the app's ticker and
     * the wallpaper's frame callback can never disagree about an effect again.
     */
    boolean animated() {
        return hasScript() || hasFx();
    }

    /** Everything a script is allowed to read about the frame being drawn. */
    static final class Frame {
        float w, h;
        float bearing;
        float leanX, leanY;
        float touchX, touchY;
        boolean touching;
        long ns;
        float time;              // seconds since this scene started; shader uTime
    }

    final Frame frame = new Frame();
    private long epoch;

    /**
     * The glass a script believes it is drawing on, when that is not the surface.
     *
     * <p>A wallpaper surface is bigger than the display (the launcher keeps a margin
     * around it so the picture can slide behind the pages), while the fingers arrive
     * in display coordinates. Handing the surface size to a script would put "the
     * middle of the glass" off by half that margin, so on the wallpaper the scripts
     * are told the display's size instead. Zero means "same as the surface", which is
     * what the app itself wants.
     */
    int scriptW, scriptH;

    /**
     * Gives every object its say for this frame.
     *
     * <p>Called at the top of both renderers, so the numbers they then read are already
     * the ones the effects asked for, and a script cannot see a half-drawn scene.
     */
    void evalScripts(int w, int h, float bearing, float leanX, float leanY) {
        frame.w = scriptW > 0 ? scriptW : w;
        frame.h = scriptH > 0 ? scriptH : h;
        frame.bearing = bearing;
        frame.leanX = leanX;
        frame.leanY = leanY;
        frame.ns = System.nanoTime();
        if (epoch == 0) epoch = frame.ns;
        // Absolute nanoTime/1e9 is ~1.7e9 s: a 32-bit float loses every fractional
        // bit and sin(uTime)/fract(uTime) freeze. Both renderers read this one clock.
        frame.time = (frame.ns - epoch) / 1e9f;
        for (int i = 0; i < objects.size(); i++) objects.get(i).evalScript(frame);
    }

    /**
     * Prepares each object's warped bitmap for the Canvas preview. The GL wallpaper
     * compiles the shader itself, so only the app path needs a read-back here.
     */
    void evalFx() {
        float time = frame.time;
        for (int i = 0; i < objects.size(); i++) {
            SceneObject o = objects.get(i);
            if (!o.hasFx() || o.content == null || o.content.bitmap == null) continue;
            try {
                boolean timeBased = o.fxCode.indexOf("uTime") >= 0;
                boolean touchBased = o.fxCode.indexOf("uTouch") >= 0;
                boolean moved = Math.abs(time - o.fxTime) > 0.0001f
                        || (touchBased && (frame.touchX != o.fxTouchX
                        || frame.touchY != o.fxTouchY));
                if (!o.fxDirty && !timeBased && !touchBased && o.fxBitmap != null) continue;
                if (!o.fxDirty && !timeBased && !moved && o.fxBitmap != null) continue;

                String err = PixelFx.compile(o.fxCode);
                o.fxError = err;
                if (err != null) {
                    o.fxBitmap = null;
                    continue;
                }
                o.fxBitmap = PixelFx.render(o.content.bitmap, time,
                        frame.touchX, frame.touchY);
                o.fxTime = time;
                o.fxTouchX = frame.touchX;
                o.fxTouchY = frame.touchY;
                o.fxDirty = false;
            } catch (Throwable t) {
                o.fxError = String.valueOf(t.getMessage());
            }
        }
    }

    void selectBackground() {
        selected = -1;
        centre = false;
        batch.clear();            // the background chip is how the strip leaves batch mode
        batchBase.clear();
        batchK = 1f;
        batchDX = batchDY = 0f;
    }

    void selectObject(int index) {
        if (index < 0 || index >= objects.size()) return;
        selected = index;
        centre = false;
    }

    void add(SceneObject o) {
        objects.add(o);
        selectObject(objects.size() - 1);
    }

    void remove(int index) {
        if (index < 0 || index >= objects.size()) return;
        SceneObject o = objects.remove(index);
        batch.remove(o);          // a gone object must not linger in the strip
        if (o != null) o.release();
        centre = false;
        if (objects.isEmpty()) {
            selectBackground();
        } else if (selected >= objects.size()) {
            selectObject(objects.size() - 1);
        } else if (selected > index) {
            selected--;
        }
    }

    void move(int index, int delta) {
        int to = index + delta;
        if (index < 0 || to < 0 || to >= objects.size()) return;
        SceneObject o = objects.remove(index);
        objects.add(to, o);
        selected = to;
        centre = false;
    }

    /* ------------------------------------------------------------------ */
    /* the batch: several objects acted on at once                         */
    /* ------------------------------------------------------------------ */

    /**
     * Objects held by the strip, in paint order. Kept as references, not indices, so
     * reordering, adding and removing cannot leave the strip pointing at the wrong
     * object — the whole point of a batch is that it survives the operation it applies.
     */
    final ArrayList<SceneObject> batch = new ArrayList<>();

    boolean batching() {
        return !batch.isEmpty();
    }

    boolean isBatch(SceneObject o) {
        return o != null && batch.contains(o);
    }

    /** Starts a batch with one object; a second long press replaces it. */
    void batchStart(SceneObject o) {
        batch.clear();
        if (o == null) {
            captureBatch();
            return;
        }
        batch.add(o);
        selectObject(objects.indexOf(o));
        captureBatch();
    }

    /** Adds or removes one object, keeping the strip in paint order. */
    void batchToggle(SceneObject o) {
        if (o == null) return;
        if (batch.remove(o)) {
            if (batch.isEmpty()) {
                captureBatch();
                return;
            }
        } else {
            batch.add(o);
            sortBatch();
        }
        selectObject(objects.indexOf(o));
        captureBatch();
    }

    void batchOnly(java.util.List<SceneObject> others) {
        batch.clear();
        for (SceneObject o : others) if (o != null && objects.contains(o)) batch.add(o);
        sortBatch();
        if (!batch.isEmpty()) selectObject(objects.indexOf(batch.get(batch.size() - 1)));
        captureBatch();
    }

    void batchClear() {
        batch.clear();
        captureBatch();
    }

    void sortBatch() {
        java.util.Collections.sort(batch, new java.util.Comparator<SceneObject>() {
            @Override
            public int compare(SceneObject a, SceneObject b) {
                return objects.indexOf(a) - objects.indexOf(b);
            }
        });
    }

    /** Slides the whole block one layer up (+1) or down (-1), never through itself. */
    void batchShift(int delta) {
        if (batch.isEmpty() || delta == 0) return;
        sortBatch();
        if (delta > 0) {
            for (int i = batch.size() - 1; i >= 0; i--) {
                int at = objects.indexOf(batch.get(i));
                int to = at + 1;
                if (to < objects.size() && !isBatch(objects.get(to))) {
                    objects.add(to, objects.remove(at));
                }
            }
        } else {
            for (int i = 0; i < batch.size(); i++) {
                int at = objects.indexOf(batch.get(i));
                int to = at - 1;
                if (to >= 0 && !isBatch(objects.get(to))) {
                    objects.add(to, objects.remove(at));
                }
            }
        }
        centre = false;
    }

    /** Front-most: the strip keeps its internal order, the block lands on top. */
    void batchToTop() {
        if (batch.isEmpty()) return;
        sortBatch();
        objects.removeAll(batch);
        objects.addAll(batch);
        centre = false;
    }

    void batchToBottom() {
        if (batch.isEmpty()) return;
        sortBatch();
        objects.removeAll(batch);
        objects.addAll(0, batch);
        centre = false;
    }

    void batchRemove() {
        for (SceneObject o : new ArrayList<>(batch)) {
            objects.remove(o);
            o.release();
        }
        batch.clear();
        batchBase.clear();
        batchK = 1f;
        batchDX = batchDY = 0f;
        centre = false;
        if (objects.isEmpty()) selectBackground();
        else if (selected >= objects.size()) selectObject(objects.size() - 1);
    }

    void release() {
        for (SceneObject o : objects) o.release();
        objects.clear();
        batch.clear();
        batchBase.clear();
        selectBackground();
    }

    /* ------------------------------------------------------------------ */
    /* the batch transform: one size and one offset for the whole strip     */
    /* ------------------------------------------------------------------ */

    /**
     * Where each member stood when the current transform began.
     *
     * <p>The panel and the canvas both write the same three numbers — a scale and one
     * offset — and always recompute from this baseline instead of multiplying what is
     * already there, so a pinch and a slider can never disagree and repeated drags do
     * not creep.
     */
    final java.util.IdentityHashMap<SceneObject, float[]> batchBase =
            new java.util.IdentityHashMap<>();

    /** Scale and offset of the strip, relative to {@link #batchBase}. */
    float batchK = 1f, batchDX, batchDY;

    /** Takes the strip as it stands now to be the origin of the next transform. */
    void captureBatch() {
        batchBase.clear();
        for (SceneObject o : batch) {
            if (o == null) continue;
            batchBase.put(o, new float[]{o.zoom, o.panX, o.panY});
        }
        batchK = 1f;
        batchDX = 0f;
        batchDY = 0f;
    }

    /**
     * Scales the members about the middle of the glass and slides them together.
     *
     * <p>An offset is measured from the screen centre, so scaling it by the same
     * factor is what makes the strip grow away from that centre instead of each
     * picture swelling in place. Pixels stay pixels: nothing here depends on the
     * device size, which is why an imported layout still lands where it was drawn.
     */
    void batchTransform(float k, float dxPx, float dyPx, int w, int h) {
        if (batch.isEmpty()) return;
        if (batchBase.isEmpty()) captureBatch();
        batchK = k;
        batchDX = dxPx;
        batchDY = dyPx;
        float fw = Math.max(1, w), fh = Math.max(1, h);
        for (SceneObject o : batch) {
            float[] b = batchBase.get(o);
            if (b == null) continue;
            o.zoom = Motion.clamp(b[0] * k, 1e-4f, 1000f);
            o.panX = Motion.clamp(b[1] * k + dxPx / fw, -2f, 2f);
            o.panY = Motion.clamp(b[2] * k + dyPx / fh, -2f, 2f);
        }
    }
}
