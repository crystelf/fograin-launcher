// JNI surface of the EGL bridge.
//
// The Kotlin `GraphicsBridge` owns the surface lifecycle; this file only
// converts `Surface`/strings and forwards to `egl_bridge.c`.

#include <android/native_window_jni.h>
#include <jni.h>

#include "graphics/egl_bridge.h"
#include "graphics/surface_slot.h"
#include "log/log.h"

JNIEXPORT jboolean JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_createSurface(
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
Java_com_fograin_launcher_runtime_GraphicsBridge_resize(JNIEnv *env,
                                                              jclass clazz,
                                                              jint width,
                                                              jint height) {
    (void)env;
    (void)clazz;
    fograin_egl_resize(width, height);
}

JNIEXPORT jboolean JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_renderClear(
    JNIEnv *env, jclass clazz, jfloat red, jfloat green, jfloat blue,
    jfloat alpha) {
    (void)env;
    (void)clazz;
    return fograin_egl_render_clear(red, green, blue, alpha) == 0 ? JNI_TRUE
                                                                 : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_swap(JNIEnv *env,
                                                            jclass clazz) {
    (void)env;
    (void)clazz;
    return fograin_egl_swap() == 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_destroySurface(
    JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    fograin_egl_destroy();
}

JNIEXPORT jobjectArray JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_info(JNIEnv *env,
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

JNIEXPORT jlong JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_acquireWindow(
    JNIEnv *env, jclass clazz, jobject surface) {
    (void)clazz;
    if (surface == NULL) {
        return 0;
    }
    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (window == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "ANativeWindow_fromSurface returned NULL");
        return 0;
    }
    return (jlong)(intptr_t)window;
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_releaseWindow(
    JNIEnv *env, jclass clazz, jlong handle) {
    (void)env;
    (void)clazz;
    if (handle != 0) {
        ANativeWindow_release((ANativeWindow *)(intptr_t)handle);
    }
}

// Hands a `TextureView` surface to the game's GLFW thread. The slot owns the
// handle from here on; the Kotlin side must not release it again.
JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_publishWindow(
    JNIEnv *env, jclass clazz, jlong handle, jint width, jint height) {
    (void)env;
    (void)clazz;
    fograin_surface_publish((ANativeWindow *)(intptr_t)handle, width, height);
}

// Reports a TextureView resize that did not recreate the Surface; the game
// keeps its EGL surface and only refreshes its window/framebuffer size.
JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_publishSurfaceSize(
    JNIEnv *env, jclass clazz, jint width, jint height) {
    (void)env;
    (void)clazz;
    fograin_surface_publish_size(width, height);
}

// Drops a surface that the game never consumed (launch failed, activity
// destroyed before the first poll).
JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_GraphicsBridge_clearWindow(JNIEnv *env,
                                                             jclass clazz) {
    (void)env;
    (void)clazz;
    fograin_surface_clear();
}
