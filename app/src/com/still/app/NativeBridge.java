package com.still.app;

/** Bridge to the native side; absent libraries must never take the app down. */
final class NativeBridge {

    private static final boolean LOADED;

    static {
        boolean ok = false;
        try {
            System.loadLibrary("rotate");
            ok = true;
        } catch (Throwable t) {
            android.util.Log.w("rotate", "native lib unavailable: " + t);
        }
        LOADED = ok;
    }

    private NativeBridge() {
    }

    static boolean loaded() {
        return LOADED;
    }

    static String probe() {
        if (!LOADED) return "no-native";
        try {
            return probeNative();
        } catch (Throwable t) {
            return "probe-failed";
        }
    }

    private static native String probeNative();
}
