package com.still.app;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;

/**
 * Forty steps of "what the scene looked like", for undo and redo.
 *
 * <p>A step is a whole frozen scene, not a difference. Differences would need every
 * operation to describe its own inverse — seventeen sliders, a reorder, a rename, a
 * delete, an import — and one of them would eventually disagree with the renderer.
 * A wholesale snapshot cannot be wrong: whatever the panel did, playing it backwards
 * is just switching back to the scene that was on the glass before.
 *
 * <p>Pixels are shared, never copied ({@link SceneObject#copy()}), so a step costs a
 * few hundred bytes and the forty of them together still hold one set of pictures.
 *
 * <p>The steps are settled on a delay rather than per frame: dragging a slider for two
 * seconds is one step, and forty steps are then forty decisions instead of forty
 * frames of one decision.
 */
final class History {

    static final int LIMIT = 40;

    /** One whole scene, frozen. */
    static final class Shot {

        final ArrayList<SceneObject> objects = new ArrayList<>();
        final JSONObject bg;
        final String bgDir;
        final int selected;
        final boolean centre, locked;
        final long sig;

        Shot(Scene s) {
            for (SceneObject o : s.objects) objects.add(o.copy());
            bg = s.bg.toJson();
            bgDir = s.bg.file == null ? null : s.bg.file.getParent();
            selected = s.selected;
            centre = s.centre;
            locked = s.locked;
            sig = signature(s);
        }

        void release() {
            for (SceneObject o : objects) o.release();
            objects.clear();
        }

        /**
         * A scene that can go live, built from the frozen numbers.
         *
         * <p>The saved copy keeps its own reference to the pixels while the rebuilt
         * objects take another, so the same step can be played again after a redo.
         */
        Scene build(Context c) {
            Scene s = new Scene();
            File dir = bgDir == null ? new File(c.getFilesDir(), "scene") : new File(bgDir);
            s.bg.fromJson(bg, dir);
            s.bg.ensureArt();
            s.bg.prepare();
            for (SceneObject frozen : objects) {
                SceneObject o = frozen.copy();
                if (o.content != null && o.content.video != null) {
                    // a clip's surface dies with the scene it was attached to: decode
                    // the file again instead of pointing at a closed player
                    o.content.release();
                    o.content = null;
                    try {
                        if (o.source != null && o.source.exists()) {
                            o.content = ImageLoader.loadDirect(o.source);
                        }
                    } catch (Throwable t) {
                        android.util.Log.w("rotate", "undo could not reload clip: " + t);
                    }
                    if (o.content == null) {
                        o.release();
                        continue;
                    }
                }
                if (o.content != null) o.thumb = SceneStore.thumb(o.content);
                s.objects.add(o);
            }
            s.locked = locked;
            int sel = selected;
            if (s.objects.isEmpty()) sel = -1;
            else if (sel >= s.objects.size()) sel = s.objects.size() - 1;
            s.selected = sel;
            s.centre = centre && sel >= 0;
            return s;
        }

        /** Every number the panel can change, folded into one comparable value. */
        static long signature(Scene s) {
            long h = 0x9E3779B97F4A7C15L;
            h = h * 31 + s.objects.size();
            for (SceneObject o : s.objects) {
                h = h * 31 + Float.floatToIntBits(o.zoom);
                h = h * 31 + Float.floatToIntBits(o.panX);
                h = h * 31 + Float.floatToIntBits(o.panY);
                h = h * 31 + Float.floatToIntBits(o.rotation);
                h = h * 31 + Float.floatToIntBits(o.gain);
                h = h * 31 + Float.floatToIntBits(o.tiltX);
                h = h * 31 + Float.floatToIntBits(o.tiltY);
                h = h * 31 + Float.floatToIntBits(o.pivotX);
                h = h * 31 + Float.floatToIntBits(o.pivotY);
                h = h * 31 + Float.floatToIntBits(o.opacity);
                h = h * 31 + (o.gyro ? 1 : 0);
                h = h * 31 + (o.tilts ? 1 : 0);
                h = h * 31 + (o.screenAxes ? 1 : 0);
                h = h * 31 + (o.scriptOn ? 1 : 0);
                h = h * 31 + (o.fxOn ? 1 : 0);
                h = h * 31 + (o.source == null ? 0 : o.source.getName().hashCode());
                h = h * 31 + hash(o.group);
                h = h * 31 + hash(o.scriptCode);
                h = h * 31 + hash(o.fxCode);
            }
            h = h * 31 + hash(s.bg.toJson().toString());
            h = h * 31 + s.selected;
            h = h * 31 + (s.locked ? 1 : 0);
            return h;
        }

        private static int hash(String s) {
            return s == null ? 0 : s.hashCode();
        }
    }

    private final ArrayDeque<Shot> undo = new ArrayDeque<>();
    private final ArrayDeque<Shot> redo = new ArrayDeque<>();
    private Shot base;          // the scene as of the last settled step

    int undoCount() {
        return undo.size();
    }

    int redoCount() {
        return redo.size();
    }

    /**
     * Records an edit that has just been committed to disk.
     *
     * <p>Called after the change, not before: the step that goes on the stack is the
     * scene the user is leaving, which is exactly what undo has to put back.
     */
    void settle(Scene s) {
        if (s == null) return;
        if (base == null) {
            base = new Shot(s);
            redo.clear();
            return;
        }
        if (base.sig == Shot.signature(s)) return;      // nothing actually moved
        undo.addLast(base);
        trim();
        base = new Shot(s);
        redo.clear();
    }

    /**
     * A whole-scene replacement is coming (an import, a restore).
     *
     * <p>The outgoing scene is always kept, even when it was never touched since it
     * loaded — going back from a wrong import must not depend on having edited first.
     */
    void cut(Scene s) {
        if (s != null) {
            undo.addLast(new Shot(s));
            trim();
        }
        if (base != null) base.release();
        base = null;
        redo.clear();
    }

    /** Takes the live scene as the new origin, without recording anything. */
    void rebase(Scene s) {
        if (base != null) base.release();
        base = s == null ? null : new Shot(s);
    }

    /** The scene before the last edit, or null when there is nothing to go back to. */
    Scene undo(Scene live, Context c) {
        settle(live);
        if (undo.isEmpty()) return null;
        Shot prev = undo.pollLast();
        redo.addLast(new Shot(live));
        trim(redo);
        Scene built = prev.build(c);
        prev.release();
        if (base != null) base.release();
        base = null;
        return built;
    }

    /** The scene that was undone away, or null when nothing has been undone. */
    Scene redo(Scene live, Context c) {
        settle(live);
        if (redo.isEmpty()) return null;
        Shot next = redo.pollLast();
        undo.addLast(new Shot(live));
        trim(undo);
        Scene built = next.build(c);
        next.release();
        if (base != null) base.release();
        base = null;
        return built;
    }

    private static void trim(ArrayDeque<Shot> q) {
        while (q.size() > LIMIT) {
            Shot old = q.pollFirst();
            if (old != null) old.release();
        }
    }

    private void trim() {
        trim(undo);
    }
}
