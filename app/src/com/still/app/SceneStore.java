package com.still.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * The scene on disk, and the revision the wallpaper watches.
 *
 * <p>Objects keep their own copies under {@code files/scene}, so the picker's grant can
 * expire, the cache can be cleared, and the launcher can still find every pixel. One
 * JSON file describes the whole composition — framing, centres, selection — and a
 * single integer in preferences tells the wallpaper that something moved.
 */
final class SceneStore {

    private static final String PREFS = "rotate";
    private static final String K_REV = "wp_rev";
    private static final String DIR = "scene";
    private static final String FILE = "scene.json";

    private SceneStore() {
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), DIR);
        if (!d.exists() && !d.mkdirs()) android.util.Log.w("rotate", "scene dir failed");
        return d;
    }

    /** Copies the picked stream straight into the scene folder. */
    static File copyFrom(Context c, android.net.Uri uri) throws Exception {
        File dir = dir(c);
        File dest = new File(dir, "obj-" + System.currentTimeMillis() + ".bin");
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("无法打开文件");
        FileOutputStream out = new FileOutputStream(dest);
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.close();
        return dest;
    }

    /* ------------------------------------------------------------------ */
    /* portability                                                         */
    /* ------------------------------------------------------------------ */

    /**
     * Packs the scene and the artwork it actually uses into one zip.
     *
     * <p>The folder also collects what earlier sessions left behind — every import ever
     * made, <em>including the ones that were later removed</em> — so packing the whole
     * directory made a two-picture scene weigh hundreds of megabytes. The manifest is
     * the truth: only files named in {@code scene.json} travel.
     *
     * <p>Entries are stored rather than deflated: pictures, GIFs and clips are already
     * compressed, and re-deflating a half-gigabyte video only costs battery.
     *
     * @return the number of bytes written
     */
    static long export(Context c, OutputStream raw) throws Exception {
        File dir = dir(c);
        File json = new File(dir, FILE);
        if (!json.exists()) throw new Exception("还没有可导出的场景");

        java.util.HashSet<String> wanted = referenced(json);

        Counting counter = new Counting(raw);
        ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(counter, 64 * 1024));
        z.setLevel(java.util.zip.Deflater.NO_COMPRESSION);
        try {
            for (String name : wanted) {
                File f = new File(dir, name);
                if (!f.isFile()) continue;
                z.putNextEntry(new ZipEntry(name));
                copy(f, z);
                z.closeEntry();
            }
            z.putNextEntry(new ZipEntry(FILE));
            copy(json, z);
            z.closeEntry();
            z.finish();
        } finally {
            z.close();
        }
        return counter.count;
    }

    /** The artwork a scene refers to, or an empty set when the manifest is unreadable. */
    private static java.util.HashSet<String> referenced(File json) {
        java.util.HashSet<String> out = new java.util.HashSet<>();
        try {
            JSONObject root = new JSONObject(new String(readAll(json), "UTF-8"));
            JSONArray arr = root.optJSONArray("objs");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject j = arr.optJSONObject(i);
                    if (j == null) continue;
                    String name = j.optString("f", "");
                    if (!name.isEmpty()) out.add(name);
                }
            }
        } catch (Exception e) {
            android.util.Log.w("rotate", "manifest unreadable: " + e);
        }
        return out;
    }

    private static final class Counting extends java.io.FilterOutputStream {
        long count;

        Counting(OutputStream o) {
            super(o);
        }

        @Override
        public void write(int b) throws java.io.IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws java.io.IOException {
            out.write(b, off, len);
            count += len;
        }
    }

    /**
     * Removes artwork the scene no longer points at.
     *
     * <p>Every import writes its own file (a clip may still be open on the old inode), so
     * without this the folder grows for the life of the install: it used to hold every
     * picture ever tried, and an export packed all of them.
     *
     * <p>Two generations are honoured before anything goes. A file still named by
     * {@code scene.json.prev} survives one more save, and nothing younger than half a
     * minute is touched, so a failed read or an import still in flight can never take
     * artwork down with it.
     */
    static void gc(Context c) {
        try {
            File dir = dir(c);
            java.util.HashSet<String> live = referenced(new File(dir, FILE));
            live.addAll(referenced(new File(dir, FILE + ".prev")));
            File[] files = dir.listFiles();
            if (files == null) return;
            long now = System.currentTimeMillis();
            for (File f : files) {
                if (!f.isFile() || !f.getName().startsWith("obj-")) continue;
                if (live.contains(f.getName())) continue;
                if (now - f.lastModified() < 30_000L) continue;
                if (!f.delete()) android.util.Log.w("rotate", "could not drop " + f.getName());
            }
        } catch (Throwable t) {
            android.util.Log.w("rotate", "scene gc failed: " + t);
        }
    }

    /**
     * Unpacks a zip over the current scene.
     *
     * <p>Everything lands in a staging folder first and is checked there, because a
     * half-written file from another device must not be allowed to destroy the scene
     * that is already on this one: only a readable {@code scene.json} triggers the swap.
     */
    static void importZip(Context c, InputStream raw) throws Exception {
        importZip(c, raw, null);
    }

    /** What an import did, beyond not failing. */
    static final class Report {
        int objects;
        int missing;               // objects whose artwork was not inside the zip
        boolean backedUp;          // the scene that was on the glass can be restored
        float scale = 1f;          // sizes were rescaled for this screen by this factor
        int fromW, fromH;          // the screen the config was made on, 0 when unknown

        String text() {
            StringBuilder s = new StringBuilder();
            s.append(objects).append(" 个对象");
            if (missing > 0) s.append(" · ").append(missing).append(" 张缺图已跳过");
            if (Math.abs(scale - 1f) > 0.01f) {
                s.append(" · 适配 ×").append(String.format(java.util.Locale.US, "%.2f", scale));
            }
            return s.toString();
        }
    }

    static Report importZip(Context c, InputStream raw, Report out) throws Exception {
        Report report = out == null ? new Report() : out;
        File staging = new File(c.getFilesDir(), "scene-import");
        deleteTree(staging);
        if (!staging.mkdirs() && !staging.isDirectory()) throw new Exception("无法写入临时目录");

        ZipInputStream z = new ZipInputStream(new BufferedInputStream(raw, 64 * 1024));
        long total = 0;
        int count = 0;
        try {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                // flat names only: an archive must not be able to write outside the folder
                String name = new File(e.getName().replace('\\', '/')).getName();
                if (name.isEmpty()) continue;
                if (!name.equals(FILE) && !name.startsWith("obj-")) continue;
                if (++count > 40) throw new Exception("配置里的文件太多");
                File dest = new File(staging, name);
                FileOutputStream out2 = new FileOutputStream(dest);
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = z.read(buf)) > 0) {
                    total += n;
                    if (total > 512L * 1024 * 1024) {
                        out2.close();
                        throw new Exception("配置超过 512 MB");
                    }
                    out2.write(buf, 0, n);
                }
                out2.close();
            }
        } finally {
            z.close();
        }

        File json = new File(staging, FILE);
        if (!json.exists()) throw new Exception("压缩包里没有 scene.json");
        JSONObject root = new JSONObject(new String(readAll(json), "UTF-8"));
        JSONArray objs = root.optJSONArray("objs");
        if (objs == null && root.optJSONObject("bg") == null) {
            throw new Exception("这不是 Rotate 的配置文件");
        }

        // tell the truth about the archive before it replaces anything: an object
        // whose picture did not travel would otherwise vanish without a word
        if (objs != null) {
            for (int i = 0; i < objs.length(); i++) {
                JSONObject j = objs.optJSONObject(i);
                if (j == null) continue;
                String name = j.optString("f", "");
                if (name.isEmpty()) continue;
                report.objects++;
                if (!new File(staging, name).isFile()) report.missing++;
            }
        }

        File dir = dir(c);
        report.backedUp = stash(c, dir);
        fitToScreen(c, json, root, report);
        dir = dir(c);              // the stash may have moved the folder away
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                if (f.isFile()) f.delete();
            }
        }
        File[] fresh = staging.listFiles();
        if (fresh != null) {
            for (File f : fresh) {
                File to = new File(dir, f.getName());
                if (!f.renameTo(to)) {
                    FileOutputStream out2 = new FileOutputStream(to);
                    try {
                        copy(f, out2);
                    } finally {
                        out2.close();
                    }
                    f.delete();
                }
            }
        }
        deleteTree(staging);
        return report;
    }

    /* ------------------------------------------------------------------ */
    /* screen fit                                                          */
    /* ------------------------------------------------------------------ */

    /** The glass this device is, in pixels, as the app and the launcher both see it. */
    static int[] screenSize(Context c) {
        try {
            android.view.WindowManager wm =
                    (android.view.WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                wm.getDefaultDisplay().getRealMetrics(dm);
                if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                    return new int[]{dm.widthPixels, dm.heightPixels};
                }
            }
        } catch (Throwable ignored) {
            // fall through to the resource metrics
        }
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        return new int[]{Math.max(1, dm.widthPixels), Math.max(1, dm.heightPixels)};
    }

    /**
     * Rescales a composition made on another screen, in place, before it lands.
     *
     * <p>Offsets and rotation centres are fractions of the glass, so the layout
     * spreads itself over any screen unaided. Size is the one thing that is not: an
     * object is drawn at its own pixels times {@code z}, so a scene built on a
     * 3096-tall tablet arrives as a giant on a 2400-tall phone. Scaling every object
     * by the height ratio keeps the look that was designed — the same share of the
     * height — instead of a crop or a letterbox.
     *
     * <p>The board's {@code z} is deliberately left alone: it is already a multiple
     * of "cover", a screen-relative number to begin with. Scenes that do not say
     * what screen they came from are never touched, only stamped.
     */
    private static void fitToScreen(Context c, File json, JSONObject root, Report report) {
        try {
            int[] size = screenSize(c);
            int tw = size[0], th = size[1];
            int sw = root.optInt("sw", 0), sh = root.optInt("sh", 0);
            root.put("sw", tw);
            root.put("sh", th);
            if (sw <= 0 || sh <= 0) {
                write(json, root);          // unknown origin: keep the numbers as they are
                return;
            }
            report.fromW = sw;
            report.fromH = sh;
            float s = Math.max(0.2f, Math.min(5f, th / (float) sh));
            if (Math.abs(s - 1f) < 0.02f) {
                write(json, root);
                return;
            }
            JSONArray objs = root.optJSONArray("objs");
            if (objs != null) {
                for (int i = 0; i < objs.length(); i++) {
                    JSONObject o = objs.optJSONObject(i);
                    if (o == null) continue;
                    double z = o.optDouble("z", 1);
                    if (!(z > 0)) continue;
                    o.put("z", z * s);
                }
            }
            report.scale = s;
            android.util.Log.i("rotate", "scene " + sw + "x" + sh + " fitted to "
                    + tw + "x" + th + " by " + s);
            write(json, root);
        } catch (Throwable t) {
            android.util.Log.w("rotate", "screen fit failed: " + t);
        }
    }

    private static void write(File f, JSONObject root) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(root.toString().getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    /* ------------------------------------------------------------------ */
    /* one-generation undo                                                 */
    /* ------------------------------------------------------------------ */

    private static final String UNDO = "scene-undo";

    private static File undoDir(Context c) {
        return new File(c.getFilesDir(), UNDO);
    }

    /** True when the previous import replaced a real scene and it can come back. */
    static boolean hasUndo(Context c) {
        return new File(undoDir(c), FILE).isFile();
    }

    /**
     * Puts the scene that was on the glass before the last import aside.
     *
     * <p>The folder is renamed rather than copied: it is on the same file system, so
     * the move costs nothing and the pictures are never duplicated. Only when the
     * rename is refused does this fall back to copying, and only a scene that has a
     * manifest is worth keeping.
     *
     * @return whether anything is now recoverable
     */
    private static boolean stash(Context c, File dir) {
        File undo = undoDir(c);
        try {
            deleteTree(undo);
            if (!new File(dir, FILE).isFile()) return false;
            if (dir.renameTo(undo)) return true;
            if (!undo.mkdirs() && !undo.isDirectory()) return false;
            File[] kids = dir.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    if (!k.isFile()) continue;
                    File to = new File(undo, k.getName());
                    FileOutputStream out = new FileOutputStream(to);
                    try {
                        copy(k, out);
                    } finally {
                        out.close();
                    }
                }
            }
            return new File(undo, FILE).isFile();
        } catch (Throwable t) {
            android.util.Log.w("rotate", "scene backup failed: " + t);
            return false;
        }
    }

    /** Swaps the stashed scene back in. One level only: it is consumed. */
    static void restoreUndo(Context c) throws Exception {
        File undo = undoDir(c);
        if (!new File(undo, FILE).isFile()) throw new Exception("没有可撤销的导入");
        File dir = dir(c);
        deleteTree(dir);
        if (!undo.renameTo(dir)) {
            if (!dir.mkdirs() && !dir.isDirectory()) throw new Exception("无法写入场景目录");
            File[] kids = undo.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    if (!k.isFile()) continue;
                    FileOutputStream out = new FileOutputStream(new File(dir, k.getName()));
                    try {
                        copy(k, out);
                    } finally {
                        out.close();
                    }
                }
            }
            deleteTree(undo);
        }
        if (!new File(dir, FILE).isFile()) throw new Exception("撤销失败");
        prefs(c).edit().putInt(K_REV, prefs(c).getInt(K_REV, 0) + 1).apply();
    }

    private static void copy(File from, OutputStream to) throws Exception {
        FileInputStream in = new FileInputStream(from);
        try {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) to.write(buf, 0, n);
        } finally {
            in.close();
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteTree(k);
            }
        }
        f.delete();
    }

    /* ------------------------------------------------------------------ */
    /* read / write                                                        */
    /* ------------------------------------------------------------------ */

    /**
     * Writes the scene down without telling the wallpaper about it.
     *
     * <p>The app is its own preview, so a slider drag belongs to the editor only: the
     * launcher keeps whatever was there when the wallpaper was applied, until the next
     * time it is applied. {@link #commitToWallpaper} is the one that rings the bell.
     */
    static void save(Context c, Scene s) {
        save(c, s, false);
    }

    /** Saves and bumps the revision the wallpaper watches. */
    static void commitToWallpaper(Context c, Scene s) {
        save(c, s, true);
    }

    static void save(Context c, Scene s, boolean notifyWallpaper) {
        try {
            File dir = dir(c);
            JSONObject root = new JSONObject();
            root.put("v", 3);
            root.put("sel", s.selected);
            root.put("ctr", s.centre);
            root.put("lk", s.locked ? 1 : 0);
            root.put("bg", s.bg.toJson());
            // remember the glass this was composed on, so another device can scale it
            int[] size = screenSize(c);
            root.put("sw", size[0]);
            root.put("sh", size[1]);

            JSONArray arr = new JSONArray();
            for (SceneObject o : s.objects) {
                JSONObject j = new JSONObject();
                j.put("f", o.source == null ? "" : o.source.getName());
                j.put("z", o.zoom);
                j.put("x", o.panX);
                j.put("y", o.panY);
                j.put("r", o.rotation);
                j.put("cx", o.pivotX);
                j.put("cy", o.pivotY);
                j.put("ax", o.screenAxes ? 1 : 0);
                j.put("gy", o.gyro ? 1 : 0);
                j.put("ti", o.tilts ? 1 : 0);
                j.put("g", o.gain);
                j.put("tx", o.tiltX);
                j.put("ty", o.tiltY);
                j.put("op", o.opacity);
                if (o.group != null && !o.group.isEmpty()) j.put("grp", o.group);
                if (o.scriptOn && o.scriptCode != null && !o.scriptCode.isEmpty()) {
                    j.put("sc", o.scriptCode);
                    j.put("so", 1);
                }
                if (o.fxOn && o.fxCode != null && !o.fxCode.isEmpty()) {
                    j.put("fc", o.fxCode);
                    j.put("fo", 1);
                }
                arr.put(j);
            }
            root.put("objs", arr);

            File tmp = new File(dir, FILE + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(root.toString().getBytes("UTF-8"));
            out.close();
            File dest = new File(dir, FILE);
            if (dest.exists()) {
                // keep one generation back: a manifest that fails to parse next time
                // still leaves a way to the artwork it named
                FileOutputStream back = new FileOutputStream(new File(dir, FILE + ".prev"));
                try {
                    copy(dest, back);
                } finally {
                    back.close();
                }
            }
            if (!tmp.renameTo(dest)) {
                // some file systems refuse to rename over an existing file
                dest.delete();
                tmp.renameTo(dest);
            }
            if (notifyWallpaper) {
                prefs(c).edit().putInt(K_REV, prefs(c).getInt(K_REV, 0) + 1).apply();
            }
            gc(c);
        } catch (Exception e) {
            android.util.Log.w("rotate", "scene save failed: " + e);
        }
    }

    static int rev(Context c) {
        return prefs(c).getInt(K_REV, 0);
    }

    /** Null when there is no scene yet (first run). */
    static Scene load(Context c) {
        try {
            File f = new File(dir(c), FILE);
            if (!f.exists()) {
                f = new File(dir(c), FILE + ".prev");
            }
            if (!f.exists()) return null;
            byte[] raw = readAll(f);
            JSONObject root = new JSONObject(new String(raw, "UTF-8"));

            Scene s = new Scene();
            s.bg.fromJson(root.optJSONObject("bg"), dir(c));

            // v1 stored a screen-axes offset outside the turn; the geometry now keeps
            // every offset inside it, so those numbers need one inverse turn.
            int version = root.optInt("v", 1);
            JSONArray arr = root.optJSONArray("objs");
            if (arr != null) {
                // one decode per file, however many objects name it
                java.util.HashMap<String, ImageLoader.Content> decoded = new java.util.HashMap<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject j = arr.optJSONObject(i);
                    if (j == null) continue;
                    String name = j.optString("f", "");
                    if (name.isEmpty()) continue;
                    File src = new File(dir(c), name);
                    if (!src.exists()) continue;
                    ImageLoader.Content content = decoded.get(name);
                    if (content != null) {
                        content = content.retain();
                    } else {
                        try {
                            content = ImageLoader.loadDirect(src);
                        } catch (Throwable t) {
                            android.util.Log.w("rotate", "scene object failed: " + t);
                            continue;
                        }
                        decoded.put(name, content);
                    }
                    SceneObject o = new SceneObject();
                    o.content = content;
                    o.source = src;
                    o.zoom = (float) j.optDouble("z", 1);
                    o.panX = (float) j.optDouble("x", 0);
                    o.panY = (float) j.optDouble("y", 0);
                    o.rotation = (float) j.optDouble("r", 0);
                    o.pivotX = (float) j.optDouble("cx", 0);
                    o.pivotY = (float) j.optDouble("cy", 0);
                    o.screenAxes = j.optInt("ax", 0) == 1;
                    // v1 could only pick one of three modes; split it into the two
                    // properties it really stood for
                    int mode = j.optInt("m", 0);
                    o.gyro = j.has("gy") ? j.optInt("gy", 1) == 1 : mode == 0;
                    o.tilts = j.has("ti") ? j.optInt("ti", 0) == 1 : mode == 2;
                    o.gain = (float) j.optDouble("g", 1);
                    o.tiltX = (float) j.optDouble("tx", 0.22);
                    o.tiltY = (float) j.optDouble("ty", 0.22);
                    o.opacity = (float) j.optDouble("op", 1);
                    o.group = j.optString("grp", "");
                    o.scriptCode = j.optString("sc", "");
                    o.scriptOn = j.optInt("so", 0) == 1 && !o.scriptCode.isEmpty();
                    o.fxCode = j.optString("fc", "");
                    o.fxOn = j.optInt("fo", 0) == 1 && !o.fxCode.isEmpty();
                    o.fxDirty = true;
                    if (version < 2 && o.screenAxes) {
                        double a = Math.toRadians(o.rotation);
                        double co = Math.cos(a), si = Math.sin(a);
                        double x = o.panX, y = o.panY;
                        o.panX = (float) (co * x + si * y);
                        o.panY = (float) (-si * x + co * y);
                    }
                    o.thumb = thumb(content);
                    s.objects.add(o);
                }
            }
            s.selected = root.optInt("sel", -1);
            s.centre = root.optBoolean("ctr", false);
            s.locked = root.optInt("lk", 0) == 1;
            if (s.selected >= s.objects.size()) s.selected = s.objects.size() - 1;
            if (s.selected < 0) {
                s.selected = -1;
                s.centre = false;
            }
            return s;
        } catch (Throwable t) {
            android.util.Log.w("rotate", "scene load failed: " + t);
            return null;
        }
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /* ------------------------------------------------------------------ */
    /* chips                                                               */
    /* ------------------------------------------------------------------ */

    /** A small square of artwork for the object strip. Never fails loudly. */
    static Bitmap thumb(ImageLoader.Content content) {
        try {
            if (content == null) return null;
            if (content.bitmap != null) {
                return square(content.bitmap, 160);
            }
            if (content.video != null) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(content.video.getPath());
                    Bitmap b = r.getFrameAtTime(0);
                    return b == null ? null : square(b, 160);
                } finally {
                    try { r.release(); } catch (Exception ignored) { }
                }
            }
            Drawable d = content.drawable;
            if (d == null) return null;
            int w = Math.max(1, d.getIntrinsicWidth());
            int h = Math.max(1, d.getIntrinsicHeight());
            float k = 160f / Math.max(w, h);
            Bitmap frame = Bitmap.createBitmap(Math.max(1, Math.round(w * k)),
                    Math.max(1, Math.round(h * k)), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(frame);
            d.setBounds(0, 0, frame.getWidth(), frame.getHeight());
            d.draw(c);
            return frame;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap square(Bitmap src, int side) {
        float k = side / (float) Math.max(src.getWidth(), src.getHeight());
        int w = Math.max(1, Math.round(src.getWidth() * k));
        int h = Math.max(1, Math.round(src.getHeight() * k));
        return Bitmap.createScaledBitmap(src, w, h, true);
    }
}
