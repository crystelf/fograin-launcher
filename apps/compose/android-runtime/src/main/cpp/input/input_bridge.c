// JNI surface of the native input queue.
//
// The game JVM never calls these functions: it only drains the queue from
// `glfwPollEvents`. ART (the Compose overlay in `:game`) is the sole producer,
// so the JNIEnv here always belongs to ART.

#include <jni.h>

#include "input/input.h"
#include "metrics/metrics.h"

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_InputBridge_sendKey(JNIEnv *env, jclass clazz,
                                                      jint key, jint scancode,
                                                      jint action, jint mods) {
    (void)env;
    (void)clazz;
    fograin_input_key(key, scancode, action, mods);
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_InputBridge_sendChar(JNIEnv *env, jclass clazz,
                                                       jint codepoint,
                                                       jint mods) {
    (void)env;
    (void)clazz;
    fograin_input_char((unsigned int)codepoint, mods);
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_InputBridge_sendMouseButton(
    JNIEnv *env, jclass clazz, jint button, jint action, jint mods) {
    (void)env;
    (void)clazz;
    fograin_input_mouse_button(button, action, mods);
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_InputBridge_setCursorPos(JNIEnv *env,
                                                           jclass clazz,
                                                           jfloat x, jfloat y) {
    (void)env;
    (void)clazz;
    fograin_input_cursor_absolute((double)x, (double)y);
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_InputBridge_addLookDelta(JNIEnv *env,
                                                           jclass clazz,
                                                           jfloat dx, jfloat dy) {
    (void)env;
    (void)clazz;
    fograin_input_add_cursor_delta((double)dx, (double)dy);
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_InputBridge_sendScroll(JNIEnv *env,
                                                         jclass clazz,
                                                         jfloat x, jfloat y) {
    (void)env;
    (void)clazz;
    fograin_input_scroll((double)x, (double)y);
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_InputBridge_releaseAll(JNIEnv *env,
                                                         jclass clazz) {
    (void)env;
    (void)clazz;
    fograin_input_release_all();
}

JNIEXPORT void JNICALL
Java_com_fograin_launcher_runtime_InputBridge_setWindowSize(JNIEnv *env,
                                                            jclass clazz,
                                                            jint width,
                                                            jint height) {
    (void)env;
    (void)clazz;
    fograin_input_set_window_size(width, height);
}

JNIEXPORT jint JNICALL
Java_com_fograin_launcher_runtime_InputBridge_cursorMode(JNIEnv *env,
                                                         jclass clazz) {
    (void)env;
    (void)clazz;
    return fograin_input_cursor_mode();
}

JNIEXPORT jfloat JNICALL
Java_com_fograin_launcher_runtime_InputBridge_cursorX(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    double x = 0.0;
    fograin_input_get_cursor(&x, NULL);
    return (jfloat)x;
}

JNIEXPORT jfloat JNICALL
Java_com_fograin_launcher_runtime_InputBridge_cursorY(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    double y = 0.0;
    fograin_input_get_cursor(NULL, &y);
    return (jfloat)y;
}

JNIEXPORT jboolean JNICALL
Java_com_fograin_launcher_runtime_InputBridge_isReady(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return fograin_input_ready() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_fograin_launcher_runtime_InputBridge_frameCount(JNIEnv *env,
                                                         jclass clazz) {
    (void)env;
    (void)clazz;
    return (jlong)fograin_frame_count();
}
