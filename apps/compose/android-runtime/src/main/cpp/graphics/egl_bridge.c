#include "graphics/egl_bridge.h"

#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>

#include "log/log.h"

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static EGLDisplay g_display = EGL_NO_DISPLAY;
static EGLSurface g_surface = EGL_NO_SURFACE;
static EGLContext g_context = EGL_NO_CONTEXT;
static EGLConfig g_config = NULL;
static ANativeWindow *g_window = NULL;
static int g_width = 0;
static int g_height = 0;
static char g_vendor[256] = "unknown";
static char g_renderer[256] = "unknown";
static char g_version[256] = "unknown";
static char g_glsl[256] = "unknown";

static void copy_gl_string(char *destination, size_t size, GLenum name) {
    const GLubyte *value = glGetString(name);
    snprintf(destination, size, "%s", value == NULL ? "unknown" : (const char *)value);
}

/// Destroys the EGL state; the caller holds [g_lock].
static void destroy_locked(void) {
    if (g_display != EGL_NO_DISPLAY) {
        eglMakeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_context != EGL_NO_CONTEXT) {
            eglDestroyContext(g_display, g_context);
            g_context = EGL_NO_CONTEXT;
        }
        if (g_surface != EGL_NO_SURFACE) {
            eglDestroySurface(g_display, g_surface);
            g_surface = EGL_NO_SURFACE;
        }
        eglTerminate(g_display);
        g_display = EGL_NO_DISPLAY;
    }
    g_config = NULL;
    if (g_window != NULL) {
        ANativeWindow_release(g_window);
        g_window = NULL;
    }
}

void fograin_egl_destroy(void) {
    pthread_mutex_lock(&g_lock);
    destroy_locked();
    pthread_mutex_unlock(&g_lock);
}

int fograin_egl_init(ANativeWindow *window) {
    if (window == NULL) {
        return -1;
    }
    pthread_mutex_lock(&g_lock);
    if (g_surface != EGL_NO_SURFACE) {
        pthread_mutex_unlock(&g_lock);
        return 0;
    }
    g_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (g_display == EGL_NO_DISPLAY) {
        fograin_log(ANDROID_LOG_ERROR, "eglGetDisplay failed");
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    EGLint major = 0;
    EGLint minor = 0;
    if (!eglInitialize(g_display, &major, &minor)) {
        fograin_log(ANDROID_LOG_ERROR, "eglInitialize failed: 0x%x", eglGetError());
        g_display = EGL_NO_DISPLAY;
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    const EGLint config_attributes[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 24, EGL_STENCIL_SIZE, 8,
        EGL_NONE,
    };
    EGLint config_count = 0;
    if (!eglChooseConfig(g_display, config_attributes, &g_config, 1, &config_count) ||
        config_count == 0) {
        fograin_log(ANDROID_LOG_ERROR, "eglChooseConfig failed: 0x%x", eglGetError());
        destroy_locked();
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    const EGLint surface_attributes[] = {EGL_NONE};
    g_surface = eglCreateWindowSurface(g_display, g_config, window, surface_attributes);
    if (g_surface == EGL_NO_SURFACE) {
        fograin_log(ANDROID_LOG_ERROR, "eglCreateWindowSurface failed: 0x%x",
                    eglGetError());
        destroy_locked();
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    const EGLint context_attributes[] = {
        EGL_CONTEXT_CLIENT_VERSION, 2,
        EGL_NONE,
    };
    g_context =
        eglCreateContext(g_display, g_config, EGL_NO_CONTEXT, context_attributes);
    if (g_context == EGL_NO_CONTEXT) {
        fograin_log(ANDROID_LOG_ERROR, "eglCreateContext failed: 0x%x", eglGetError());
        destroy_locked();
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    if (!eglMakeCurrent(g_display, g_surface, g_surface, g_context)) {
        fograin_log(ANDROID_LOG_ERROR, "eglMakeCurrent failed: 0x%x", eglGetError());
        destroy_locked();
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    // Only now does the bridge own the window; failures above leave ownership
    // with the caller so it can release exactly once.
    g_window = window;
    copy_gl_string(g_vendor, sizeof(g_vendor), GL_VENDOR);
    copy_gl_string(g_renderer, sizeof(g_renderer), GL_RENDERER);
    copy_gl_string(g_version, sizeof(g_version), GL_VERSION);
    copy_gl_string(g_glsl, sizeof(g_glsl), GL_SHADING_LANGUAGE_VERSION);
    fograin_log(ANDROID_LOG_INFO, "EGL %d.%d %s %s", major, minor, g_renderer,
                g_version);
    pthread_mutex_unlock(&g_lock);
    return 0;
}

void fograin_egl_resize(int width, int height) {
    pthread_mutex_lock(&g_lock);
    g_width = width;
    g_height = height;
    if (g_surface != EGL_NO_SURFACE) {
        glViewport(0, 0, width, height);
    }
    pthread_mutex_unlock(&g_lock);
}

int fograin_egl_render_clear(float red, float green, float blue, float alpha) {
    pthread_mutex_lock(&g_lock);
    if (g_surface == EGL_NO_SURFACE || g_context == EGL_NO_CONTEXT) {
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    if (!eglMakeCurrent(g_display, g_surface, g_surface, g_context)) {
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    if (g_width > 0 && g_height > 0) {
        glViewport(0, 0, g_width, g_height);
    }
    glClearColor(red, green, blue, alpha);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT | GL_STENCIL_BUFFER_BIT);
    EGLBoolean swapped = eglSwapBuffers(g_display, g_surface);
    pthread_mutex_unlock(&g_lock);
    return swapped ? 0 : -1;
}

int fograin_egl_swap(void) {
    pthread_mutex_lock(&g_lock);
    if (g_surface == EGL_NO_SURFACE) {
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    EGLBoolean swapped = eglSwapBuffers(g_display, g_surface);
    pthread_mutex_unlock(&g_lock);
    return swapped ? 0 : -1;
}

const char *fograin_egl_vendor(void) { return g_vendor; }

const char *fograin_egl_renderer(void) { return g_renderer; }

const char *fograin_egl_version(void) { return g_version; }

const char *fograin_egl_glsl_version(void) { return g_glsl; }
