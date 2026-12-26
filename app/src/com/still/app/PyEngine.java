package com.still.app;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * The real Python engine.
 *
 * <p>A CPython build (arm64 only, from the Chaquopy project) rides inside the APK as a
 * native library, with a pruned standard library in assets. Android will not let an app
 * download and load native code at run time, so this is the only honest way to offer
 * "real Python": it has to be installed together with the app.
 *
 * <p>Everything is optional. If the library is missing — another ABI, or a build without
 * the payload — {@link #ok()} stays false and the built-in interpreter in {@link Script}
 * takes over, so the app never loses its scripts.
 */
final class PyEngine {

    private static final String DIR = "python";
    private static final String ZIP = "stdlib.zip";

    private static Context app;
    private static boolean started;
    private static boolean ready;
    private static String failure = "未初始化";
    private static int nextHandle = 1;

    private PyEngine() {
    }

    /* ---- native ---- */

    private static native String nativeStart(String stdlibZip, String libDir, String plugins);

    private static native String nativeVersion();

    private static native String nativeNew(int handle, String code);

    private static native String nativeError();

    private static native double[] nativeTick(int handle, double[] env);

    private static native void nativeDrop(int handle);

    /* ---- lifecycle ---- */

    /** The application context, kept once so scripts can find the engine without one. */
    static void attach(Context c) {
        if (c != null && app == null) app = c.getApplicationContext();
    }

    static Context app() {
        return app;
    }

    static boolean ok() {
        return ready;
    }

    static String failure() {
        return failure;
    }

    static String version() {
        if (!ready) return "";
        try {
            return nativeVersion();
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * Brings the interpreter up, once.
     *
     * <p>Called from whatever thread first needs a script, so it is synchronized: the
     * editor, the wallpaper and a background warm-up may all arrive at the same time.
     *
     * @return null when Python is usable, or the reason it is not
     */
    static synchronized String ensure(Context c) {
        if (started) return ready ? null : failure;
        started = true;
        try {
            System.loadLibrary("pybridge");
        } catch (Throwable t) {
            failure = "这台设备没有内置 Python（" + t.getClass().getSimpleName() + "）";
            android.util.Log.w("rotate", "pybridge unavailable: " + t);
            return failure;
        }

        try {
            File home = new File(c.getFilesDir(), DIR);
            File zip = new File(home, ZIP);
            File stdlib = new File(home, "lib");
            // CPython imports encodings before zipimport is guaranteed to be up, so it
            // has to see a real directory on its search path, not the zip itself.
            if (!new File(stdlib, "encodings/__init__.py").exists()) {
                if (!home.exists() && !home.mkdirs()) throw new Exception("无法创建 python 目录");
                if (!zip.exists() || zip.length() == 0) copyAsset(c, "python313.zip", zip);
                unzip(c, zip, stdlib);
            }
            File plugins = new File(home, "plugins");
            if (!plugins.exists() && !plugins.mkdirs()) throw new Exception("无法创建插件目录");

            String libs = c.getApplicationInfo().nativeLibraryDir;
            String error = nativeStart(stdlib.getAbsolutePath(), libs, plugins.getAbsolutePath());
            if (error != null) {
                failure = error;
                android.util.Log.w("rotate", "python start failed: " + error);
                return failure;
            }
            ready = true;
            failure = null;
            android.util.Log.w("rotate", "python " + nativeVersion() + " ready");
            return null;
        } catch (Throwable t) {
            failure = String.valueOf(t.getMessage());
            ready = false;
            android.util.Log.w("rotate", "python setup failed: " + t);
            return failure;
        }
    }

    private static void copyAsset(Context c, String name, File to) throws Exception {
        InputStream in = c.getAssets().open(name);
        File tmp = new File(to.getParentFile(), name + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            in.close();
            out.close();
        }
        if (!tmp.renameTo(to)) {
            to.delete();
            tmp.renameTo(to);
        }
    }

    /** Expands the standard library into a real directory, so encodings can be imported. */
    private static void unzip(Context c, File zip, File to) throws Exception {
        if (!to.exists() && !to.mkdirs()) throw new Exception("无法创建标准库目录");
        java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(
                new FileInputStream(zip));
        try {
            java.util.zip.ZipEntry e;
            byte[] buf = new byte[64 * 1024];
            while ((e = in.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                File f = new File(to, e.getName());
                File parent = f.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new Exception("无法解压标准库");
                }
                FileOutputStream out = new FileOutputStream(f);
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } finally {
                    out.close();
                }
                in.closeEntry();
            }
        } finally {
            in.close();
        }
    }

    /** Where a user drops a package so scripts can {@code import} it. */
    static File pluginDir(Context c) {
        return new File(new File(c.getFilesDir(), DIR), "plugins");
    }

    /* ---- scripts ---- */

    /** Compiles one script; null means it is usable. */
    static String compile(int handle, String code) {
        if (!ready) return failure;
        try {
            return nativeNew(handle, code);
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        }
    }

    static double[] tick(int handle, double[] env) {
        if (!ready) return null;
        try {
            return nativeTick(handle, env);
        } catch (Throwable t) {
            return null;
        }
    }

    static String lastError() {
        if (!ready) return failure;
        try {
            return nativeError();
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        }
    }

    static void drop(int handle) {
        if (!ready || handle <= 0) return;
        try {
            nativeDrop(handle);
        } catch (Throwable ignored) {
            // a script that outlives the engine is not worth a crash
        }
    }

    static int newHandle() {
        return nextHandle++;
    }
}
