#include <jni.h>

/*
 * The native side of the app, currently a probe.
 *
 * Its job is to prove the whole C++ path before any of it depends on a model:
 * cross-compile with the NDK, land the .so inside the hand-built APK, and be
 * loadable by the runtime. The Live2D renderer will be built on the same object.
 */

JNIEXPORT jstring JNICALL
Java_com_still_app_NativeBridge_probeNative(JNIEnv *env, jclass clazz) {
    (void) clazz;
    return (*env)->NewStringUTF(env, "ndk-ok " __DATE__);
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) vm;
    (void) reserved;
    return JNI_VERSION_1_6;
}
