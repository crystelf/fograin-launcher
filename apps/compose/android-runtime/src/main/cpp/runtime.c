// JNI surface for the Android game runtime.
//
// The Kotlin objects in `com.fograin.launcher.runtime` are the only callers.
// Every entry point here is a leaf: the JVM launcher and the EGL bridge live
// in their own translation units so a failure in one cannot hide the other.

#include <jni.h>
#include <string.h>
#include <sys/types.h>
#include <unistd.h>

#include "log/log.h"

// Keep this in sync with `RuntimeNative.kt`. A mismatch means the APK contains
// a stale library from an older build.
#define FOGRAIN_RUNTIME_ABI_VERSION 1

static jstring new_string(JNIEnv *env, const char *value) {
    return (*env)->NewStringUTF(env, value);
}

JNIEXPORT jint JNICALL
Java_com_fograin_launcher_runtime_RuntimeNative_abiVersion(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return FOGRAIN_RUNTIME_ABI_VERSION;
}

JNIEXPORT jstring JNICALL
Java_com_fograin_launcher_runtime_RuntimeNative_abiName(JNIEnv *env, jclass clazz) {
    (void)clazz;
#if defined(__aarch64__)
    return new_string(env, "arm64-v8a");
#elif defined(__x86_64__)
    return new_string(env, "x86_64");
#elif defined(__arm__)
    return new_string(env, "armeabi-v7a");
#elif defined(__i386__)
    return new_string(env, "x86");
#else
    return new_string(env, "unknown");
#endif
}

JNIEXPORT jint JNICALL
Java_com_fograin_launcher_runtime_RuntimeNative_pageSize(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    long size = sysconf(_SC_PAGESIZE);
    return size > 0 ? (jint)size : 0;
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_RuntimeNative_log(JNIEnv *env, jclass clazz,
                                                    jint priority, jstring message) {
    (void)clazz;
    if (message == NULL) {
        return;
    }
    const char *text = (*env)->GetStringUTFChars(env, message, NULL);
    if (text == NULL) {
        return;
    }
    fograin_log(priority, "%s", text);
    (*env)->ReleaseStringUTFChars(env, message, text);
}
