package com.still.app;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Turns whatever the user picked for a Cubism model into a folder on disk.
 *
 * <p>A model is not one file: the {@code .moc3} holds the geometry, textures sit next
 * to it, and the {@code .model3.json} names everything else. Live2D models are passed
 * around as a folder or as a zip of that folder, so this copies the payload into the
 * cache, unpacks it, and finds the manifest that ties it together.
 */
final class ModelPackage {

    static final class Loaded {
        final File dir;        // folder that holds the .model3.json
        final File manifest;   // the entry point
        final String name;

        Loaded(File dir, File manifest, String name) {
            this.dir = dir;
            this.manifest = manifest;
            this.name = name;
        }
    }

    static Loaded open(Context c, Uri uri) throws Exception {
        File root = new File(c.getCacheDir(), "models");
        if (!root.exists() && !root.mkdirs()) throw new Exception("cache unavailable");
        File work = new File(root, "m" + System.currentTimeMillis());
        if (!work.mkdirs()) throw new Exception("cache unavailable");

        File payload = new File(work, "payload.bin");
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("cannot open stream");
        FileOutputStream out = new FileOutputStream(payload);
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.close();

        File modelDir;
        if (isZip(payload)) {
            File unzipped = new File(work, "model");
            unzip(payload, unzipped);
            payload.delete();
            modelDir = unzipped;
        } else {
            throw new Exception("请选择这个模型的 zip 压缩包");
        }

        File manifest = findManifest(modelDir);
        if (manifest == null) {
            deleteTree(work);
            throw new Exception("压缩包里没有 .model3.json");
        }
        String name = manifest.getName().replace(".model3.json", "");
        return new Loaded(manifest.getParentFile(), manifest, name);
    }

    private static boolean isZip(File f) throws Exception {
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[4];
            if (in.read(b) < 4) return false;
            return b[0] == 'P' && b[1] == 'K';
        }
    }

    private static void unzip(File zip, File dest) throws Exception {
        if (!dest.exists() && !dest.mkdirs()) throw new Exception("cannot unpack");
        String destPath = dest.getCanonicalPath() + File.separator;
        try (ZipFile zf = new ZipFile(zip)) {
            java.util.Enumeration<? extends ZipEntry> it = zf.entries();
            while (it.hasMoreElements()) {
                ZipEntry e = it.nextElement();
                File target = new File(dest, e.getName());
                // never let an entry escape the working folder
                if (!target.getCanonicalPath().startsWith(destPath)) continue;
                if (e.isDirectory()) {
                    target.mkdirs();
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) continue;
                try (InputStream in = zf.getInputStream(e);
                     FileOutputStream out = new FileOutputStream(target)) {
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
            }
        }
    }

    /** Shallowest manifest wins: zips often carry a README or an extra preset folder. */
    private static File findManifest(File dir) {
        File best = null;
        int bestDepth = Integer.MAX_VALUE;
        java.util.ArrayDeque<File> queue = new java.util.ArrayDeque<>();
        queue.add(dir);
        while (!queue.isEmpty()) {
            File cur = queue.poll();
            File[] kids = cur.listFiles();
            if (kids == null) continue;
            for (File f : kids) {
                if (f.isDirectory()) {
                    queue.add(f);
                } else if (f.getName().endsWith(".model3.json")) {
                    int depth = f.getAbsolutePath().length();
                    if (depth < bestDepth) {
                        bestDepth = depth;
                        best = f;
                    }
                }
            }
        }
        return best;
    }

    static void deleteTree(File f) {
        if (f == null) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
