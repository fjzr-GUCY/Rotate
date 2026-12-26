package com.still.app;

import android.graphics.Bitmap;

import java.io.File;

/**
 * One thing in the room: a still, an animated image, or a clip.
 *
 * <p>Every object carries its own framing and its own rotation centre — the point on
 * the glass it swings around when the device turns. Offsets are screen pixels
 * measured from the screen centre at zero bearing, so a preset or a drag means the
 * same thing whatever the device is doing.
 */
final class SceneObject {

    ImageLoader.Content content;
    File source;                 // the copy on disk the scene points at

    /**
     * How the object relates to the device. These are two independent properties,
     * not a choice: a picture can swing with the bearing <em>and</em> slide with the
     * lean, or do neither (pinned to the glass).
     */
    boolean gyro = true;          // follows the bearing; how much is {@link #gain}
    boolean tilts;                // slides with the lean; how far is tiltX/tiltY

    float zoom = 1f;
    float panX, panY;             // screen px, from the screen centre
    float rotation;               // initial turn, degrees
    float gain = 1f;              // rotate mode: how much of the bearing it follows
    float tiltX = 0.22f;          // tilt mode: reach, as a fraction of the short side
    float tiltY = 0.22f;
    float pivotX, pivotY;         // rotation centre, screen px from the centre
    boolean screenAxes;           // offsets read along the glass instead of the picture
    float opacity = 1f;           // 0 = gone, 1 = solid

    /**
     * A name this object answers to, shared with others by hand. Groups are a plain
     * label rather than a container: nothing moves unless the panel is told to act on
     * "every object in this group", so a group survives reordering and deletion by
     * construction — there is no index to go stale.
     */
    String group = "";

    /* ---- effect script ---- */

    String scriptCode = "";       // what the user wrote, saved with the scene
    boolean scriptOn;
    Script script;                // the compiled run, not saved
    String scriptError;           // why it stopped, for the panel
    /** What the script asked for this frame: screen px, degrees, opacity multiplier. */
    float sx, sy, srot, sop = 1f;

    /* ---- pixel effect (GLSL warp) ---- */

    String fxCode = "";           // the user's warp() body, saved with the scene
    boolean fxOn;
    String fxError;               // compile failure, for the panel
    Bitmap fxBitmap;              // processed frame for the Canvas preview, not saved
    boolean fxDirty;              // shader/source changed since the last render
    float fxTime;                 // last time the shader was rendered
    float fxTouchX = -1f, fxTouchY = -1f;

    Bitmap thumb;                 // chip artwork
    VideoStage video;             // set for clips (app only)
    int decodedW, decodedH;       // what the player actually decodes, when it disagrees

    boolean isVideo() {
        return content != null && content.video != null;
    }

    /**
     * A frozen copy: the numbers and the script source, sharing the decoded pixels
     * rather than duplicating them.
     *
     * <p>Undo keeps forty of these alive at a time, so copying the bitmaps would cost
     * gigabytes. The pixels are reference counted ({@link ImageLoader.Content}), which
     * is what makes sharing safe: the copy keeps them alive while any step still needs
     * them and the last release frees them. Nothing that belongs to the running
     * interface comes along — no player view, no compiled script, no warped frame.
     */
    SceneObject copy() {
        SceneObject o = new SceneObject();
        o.content = content == null ? null : content.retain();
        o.source = source;
        o.gyro = gyro;
        o.tilts = tilts;
        o.zoom = zoom;
        o.panX = panX;
        o.panY = panY;
        o.rotation = rotation;
        o.gain = gain;
        o.tiltX = tiltX;
        o.tiltY = tiltY;
        o.pivotX = pivotX;
        o.pivotY = pivotY;
        o.screenAxes = screenAxes;
        o.opacity = opacity;
        o.group = group;
        o.scriptCode = scriptCode;
        o.scriptOn = scriptOn;
        o.fxCode = fxCode;
        o.fxOn = fxOn;
        o.fxDirty = true;
        o.decodedW = decodedW;
        o.decodedH = decodedH;
        return o;
    }

    int width() {
        if (content == null) return 0;
        return decodedW > 0 ? decodedW : content.width;
    }

    int height() {
        if (content == null) return 0;
        return decodedH > 0 ? decodedH : content.height;
    }

    String kind() {
        return content == null ? null : content.kind;
    }

    boolean hasScript() {
        return scriptOn && content != null && scriptCode != null && !scriptCode.isEmpty();
    }

    boolean hasFx() {
        return fxOn && content != null && !isVideo() && fxCode != null && !fxCode.isEmpty();
    }

    /** Runs this object's script for the frame the scene is about to draw. */
    void evalScript(Scene.Frame f) {
        if (!hasScript()) {
            sx = 0f;
            sy = 0f;
            srot = 0f;
            sop = 1f;
            return;
        }
        if (script == null || !script.matches(scriptCode)) {
            Script s = new Script();
            s.load(scriptCode);
            script = s;
        }
        script.tick(this, f);
        scriptError = script.error;
    }

    void release() {
        if (content != null) content.release();
        content = null;
        if (video != null) {
            video.close();
            video = null;
        }
        if (thumb != null) {
            thumb.recycle();
            thumb = null;
        }
        if (script != null) script.close();
        script = null;
        if (fxBitmap != null) {
            fxBitmap.recycle();
            fxBitmap = null;
        }
    }
}
