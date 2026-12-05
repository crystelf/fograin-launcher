// Minimal GLX-to-EGL dispatch shim for Mesa/Zink.
//
// LWJGL's Linux GL loader asks the GL library for `glXGetProcAddress` and then
// resolves every entry point through it. Mesa's kopper/Zink build exposes GL
// through EGL, so this shim forwards the lookup to `eglGetProcAddress` of the
// EGL implementation selected by `FOGRAIN_EGL_LIB`.

#include <dlfcn.h>
#include <stddef.h>
#include <stdlib.h>
#include <string.h>

#include <android/log.h>

#define LOG_TAG "fograin-glshim"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

typedef void (*GlProc)(void);
typedef GlProc (*GetProcAddressFn)(const char *);

static void *g_egl = NULL;
static GetProcAddressFn g_get_proc = NULL;
static void *g_gl = NULL;

static void load_egl(void) {
    if (g_get_proc != NULL) {
        return;
    }
    const char *path = getenv("FOGRAIN_EGL_LIB");
    if (path == NULL || path[0] == '\0') {
        path = "libEGL.so";
    }
    g_egl = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (g_egl == NULL) {
        LOGE("dlopen(%s) failed: %s", path, dlerror());
        return;
    }
    *(void **)(&g_get_proc) = dlsym(g_egl, "eglGetProcAddress");
    if (g_get_proc == NULL) {
        LOGE("%s has no eglGetProcAddress: %s", path, dlerror());
    } else {
        LOGI("GL dispatch via %s", path);
    }
    // Krypton/GL4ES are loaded here with RTLD_LOCAL. Letting LWJGL load
    // Krypton directly would use RTLD_GLOBAL and expose its static libc++
    // symbols to the Android UI in the same process.
    const char *gl_path = getenv("FOGRAIN_GL_LIB");
    if (gl_path != NULL && gl_path[0] != '\0') {
        g_gl = dlopen(gl_path, RTLD_NOW | RTLD_LOCAL);
        if (g_gl == NULL) {
            LOGE("dlopen(%s) failed: %s", gl_path, dlerror());
        } else {
            LOGI("GL library loaded locally: %s", gl_path);
        }
    }
}

__attribute__((constructor)) static void fograin_glshim_init(void) {
    load_egl();
}

__attribute__((visibility("default"))) GlProc glXGetProcAddress(const char *name) {
    load_egl();
    if (name == NULL) {
        return NULL;
    }
    // LWJGL asks for the resolver itself while probing the library.
    if (strcmp(name, "glXGetProcAddress") == 0 ||
        strcmp(name, "glXGetProcAddressARB") == 0) {
        return (GlProc)glXGetProcAddress;
    }
    if (g_gl != NULL) {
        GlProc proc = (GlProc)dlsym(g_gl, name);
        if (proc != NULL) {
            return proc;
        }
    }
    if (g_get_proc != NULL) {
        GlProc proc = g_get_proc(name);
        if (proc != NULL) {
            return proc;
        }
    }
    // Mesa resolves most core entries through EGL; a few desktop-only aliases
    // are only present as real symbols in the selected GL library.
    return (GlProc)dlsym(RTLD_DEFAULT, name);
}

__attribute__((visibility("default"))) GlProc glXGetProcAddressARB(const char *name) {
    return glXGetProcAddress(name);
}
