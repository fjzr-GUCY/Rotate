package com.still.app;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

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
    private static final int MAX_STDLIB_ENTRIES = 20000;
    private static final long MAX_STDLIB_BYTES = 128L * 1024L * 1024L;

    private static volatile Context app;
    private static boolean started;
    private static volatile boolean ready;
    private static volatile String failure = "未初始化";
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
            if (!new File(stdlib, "encodings/__init__.py").isFile()) {
                if (!home.exists() && !home.mkdirs()) throw new IOException("无法创建 python 目录");
                if (!zip.isFile() || zip.length() == 0) copyAsset(c, "python313.zip", zip);
                unzip(zip, stdlib);
            }
            File plugins = new File(home, "plugins");
            if (!plugins.exists() && !plugins.mkdirs()) throw new IOException("无法创建插件目录");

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

    private static void copyAsset(Context c, String name, File to) throws IOException {
        File parent = to.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建 python 目录");
        }
        File tmp = new File(parent, name + ".tmp");
        try (InputStream in = c.getAssets().open(name);
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n == 0) continue;
                out.write(buf, 0, n);
            }
            out.getFD().sync();
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        if (!tmp.renameTo(to)) {
            if (to.exists() && !to.delete()) {
                tmp.delete();
                throw new IOException("无法替换 Python 标准库压缩包");
            }
            if (!tmp.renameTo(to)) {
                tmp.delete();
                throw new IOException("无法保存 Python 标准库压缩包");
            }
        }
    }

    /**
     * Extracts into a staging directory, validates every entry and swaps it into place
     * only after the complete archive has been read successfully.
     */
    private static void unzip(File zip, File to) throws IOException {
        File parent = to.getParentFile();
        if (parent == null || (!parent.exists() && !parent.mkdirs())) {
            throw new IOException("无法创建标准库目录");
        }
        File staging = new File(parent, to.getName() + ".tmp");
        File backup = new File(parent, to.getName() + ".old");
        deleteRecursively(staging);
        deleteRecursively(backup);
        if (!staging.mkdirs()) throw new IOException("无法创建标准库临时目录");

        boolean installed = false;
        try {
            extractZip(zip, staging);
            if (!new File(staging, "encodings/__init__.py").isFile()) {
                throw new IOException("Python 标准库缺少 encodings 模块");
            }

            boolean hadOld = to.exists();
            if (hadOld && !to.renameTo(backup)) {
                throw new IOException("无法备份旧 Python 标准库");
            }
            if (!staging.renameTo(to)) {
                if (hadOld) backup.renameTo(to);
                throw new IOException("无法安装 Python 标准库");
            }
            installed = true;
            deleteRecursively(backup);
        } finally {
            if (!installed) deleteRecursively(staging);
        }
    }

    private static void extractZip(File zip, File root) throws IOException {
        String rootPath = root.getCanonicalPath();
        String rootPrefix = rootPath + File.separator;
        Set<String> seen = new HashSet<>();
        int entries = 0;
        long totalBytes = 0L;
        byte[] buf = new byte[64 * 1024];

        try (ZipInputStream in = new ZipInputStream(new FileInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (++entries > MAX_STDLIB_ENTRIES) {
                    throw new IOException("Python 标准库条目数量超限");
                }

                String name = entry.getName();
                if (name == null || name.length() == 0 || name.indexOf('\\\\') >= 0
                        || new File(name).isAbsolute()) {
                    throw new IOException("Python 标准库包含非法路径");
                }
                File target = new File(root, name);
                String targetPath = target.getCanonicalPath();
                if (!targetPath.startsWith(rootPrefix) || !seen.add(targetPath)) {
                    throw new IOException("Python 标准库包含越界或重复路径");
                }

                if (entry.isDirectory()) {
                    if (!target.isDirectory() && !target.mkdirs()) {
                        throw new IOException("无法创建标准库目录");
                    }
                    in.closeEntry();
                    continue;
                }

                File directory = target.getParentFile();
                if (directory != null && !directory.exists() && !directory.mkdirs()) {
                    throw new IOException("无法创建标准库目录");
                }
                try (FileOutputStream out = new FileOutputStream(target)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (n == 0) continue;
                        totalBytes += n;
                        if (totalBytes > MAX_STDLIB_BYTES) {
                            throw new IOException("Python 标准库解压体积超限");
                        }
                        out.write(buf, 0, n);
                    }
                }
                in.closeEntry();
            }
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursively(child);
            }
        }
        file.delete();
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

    /** Handles are shared by the editor and wallpaper threads. */
    static synchronized int newHandle() {
        return nextHandle++;
    }
}
