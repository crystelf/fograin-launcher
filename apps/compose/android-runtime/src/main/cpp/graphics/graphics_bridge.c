// JNI surface of the EGL bridge.
//
// The Kotlin `GraphicsBridge` owns the surface lifecycle; this file only
// converts `Surface`/strings and forwards to `egl_bridge.c`.

#include <android/native_window_jni.h>
#include <jni.h>

#include "graphics/egl_bridge.h"
#include "log/log.h"

JNIEXPORT jboolean JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_nativeCreateSurface(
    JNIEnv *env, jclass clazz, jobject surface) {
    (void)clazz;
    if (surface == NULL) {
        return JNI_FALSE;
    }
    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (window == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "ANativeWindow_fromSurface returned NULL");
        return JNI_FALSE;
    }
    if (fograin_egl_init(window) != 0) {
        // Initialization failed before the bridge took ownership.
        ANativeWindow_release(window);
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_nativeResize(JNIEnv *env,
                                                              jclass clazz,
                                                              jint width,
                                                              jint height) {
    (void)env;
    (void)clazz;
    fograin_egl_resize(width, height);
}

JNIEXPORT jboolean JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_nativeRenderClear(
    JNIEnv *env, jclass clazz, jfloat red, jfloat green, jfloat blue,
    jfloat alpha) {
    (void)env;
    (void)clazz;
    return fograin_egl_render_clear(red, green, blue, alpha) == 0 ? JNI_TRUE
                                                                 : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_nativeSwap(JNIEnv *env,
                                                            jclass clazz) {
    (void)env;
    (void)clazz;
    return fograin_egl_swap() == 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_nativeDestroySurface(
    JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    fograin_egl_destroy();
}

JNIEXPORT jobjectArray JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_nativeInfo(JNIEnv *env,
                                                            jclass clazz) {
    (void)clazz;
    const char *values[4] = {
        fograin_egl_vendor(),
        fograin_egl_renderer(),
        fograin_egl_version(),
        fograin_egl_glsl_version(),
    };
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    if (string_class == NULL) {
        return NULL;
    }
    jobjectArray result = (*env)->NewObjectArray(env, 4, string_class, NULL);
    if (result == NULL) {
        return NULL;
    }
    for (jsize index = 0; index < 4; index++) {
        jstring value = (*env)->NewStringUTF(env, values[index]);
        if (value == NULL) {
            return result;
        }
        (*env)->SetObjectArrayElement(env, result, index, value);
        (*env)->DeleteLocalRef(env, value);
    }
    return result;
}
