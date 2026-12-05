// Self-built GLFW 3.4 C API over EGL/GLES.
//
// LWJGL's unmodified `org.lwjgl.glfw.GLFW` Java class resolves these symbols
// from the shared library and calls them through the generated JNI
// trampolines. The window is logical: the actual EGL surface is a 1×1 pbuffer
// until the game runtime attaches an `ANativeWindow` (M2 surface lifecycle).
// Input callbacks are invoked from `glfwPollEvents`, which drains the queue
// owned by `libfograin_runtime` (M3). The queue is fed by the Compose overlay
// in the same process; callbacks therefore run on the game's own thread.
//
// Only the functions the launcher and 1.20.1 use are implemented. Missing
// symbols resolve to NULL because the plan sets
// `org.lwjgl.system.DisableFunctionChecks=true`; calling one would be a
// deliberate error, so the entry points that must exist are listed here.
//
// The Android LWJGL ABI and the GL4ES capability/GLES3 setup target the
// conventions of Android LWJGL builds. This file is Fograin's own EGL/GLFW
// backend.

#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <android/native_window.h>
#include <dlfcn.h>
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "graphics/surface_slot.h"
#include "input/input.h"
#include "log/log.h"
#include "metrics/metrics.h"

#define GLFWAPI __attribute__((visibility("default")))

#define GLFW_TRUE 1
#define GLFW_FALSE 0
#define GLFW_RELEASE 0

#define GLFW_FOCUSED 0x00020001
#define GLFW_ICONIFIED 0x00020002
#define GLFW_RESIZABLE 0x00020003
#define GLFW_VISIBLE 0x00020004
#define GLFW_DECORATED 0x00020005
#define GLFW_AUTO_ICONIFY 0x00020006
#define GLFW_FLOATING 0x00020007
#define GLFW_MAXIMIZED 0x00020008
#define GLFW_TRANSPARENT_FRAMEBUFFER 0x0002000A
#define GLFW_HOVERED 0x0002000B
#define GLFW_FOCUS_ON_SHOW 0x0002000C
#define GLFW_MOUSE_PASSTHROUGH 0x0002000D

#define GLFW_CLIENT_API 0x00022001
#define GLFW_CONTEXT_VERSION_MAJOR 0x00022002
#define GLFW_CONTEXT_VERSION_MINOR 0x00022003
#define GLFW_CONTEXT_ROBUSTNESS 0x00022005
#define GLFW_OPENGL_FORWARD_COMPAT 0x00022006
#define GLFW_OPENGL_DEBUG_CONTEXT 0x00022007
#define GLFW_OPENGL_PROFILE 0x00022008
#define GLFW_CONTEXT_RELEASE_BEHAVIOR 0x00022009
#define GLFW_CONTEXT_NO_ERROR 0x0002200A
#define GLFW_CONTEXT_CREATION_API 0x0002200B

#define GLFW_OPENGL_API 0x00030001
#ifndef EGL_OPENGL_ES3_BIT_KHR
#define EGL_OPENGL_ES3_BIT_KHR 0x00000040
#endif

#define GLFW_OPENGL_ES_API 0x00030002
#define GLFW_OPENGL_ANY_PROFILE 0
#define GLFW_OPENGL_CORE_PROFILE 0x00032001

#define GLFW_CURSOR 0x00033001
#define GLFW_STICKY_KEYS 0x00033002
#define GLFW_STICKY_MOUSE_BUTTONS 0x00033003
#define GLFW_LOCK_KEY_MODS 0x00033004
#define GLFW_RAW_MOUSE_MOTION 0x00033005
#define GLFW_CURSOR_NORMAL 0x00034001
#define GLFW_CURSOR_HIDDEN 0x00034002
#define GLFW_CURSOR_DISABLED 0x00034003

#define GLFW_PLATFORM_ANY 0x80000000
#define GLFW_PLATFORM_POSIX 0x00010000

typedef struct GLFWwindow GLFWwindow;
typedef struct GLFWmonitor GLFWmonitor;
typedef struct GLFWcursor GLFWcursor;

typedef struct {
    int width;
    int height;
    int redBits;
    int greenBits;
    int blueBits;
    int refreshRate;
} GLFWvidmode;

typedef void (*GLFWwindowsizefun)(GLFWwindow *, int, int);
typedef void (*GLFWframebuffersizefun)(GLFWwindow *, int, int);
typedef void (*GLFWwindowfocusfun)(GLFWwindow *, int);

struct GLFWwindow {
    int width;
    int height;
    int visible;
    int should_close;
    int focused;
    void *user;
};

struct GLFWmonitor {
    int index;
};

struct GLFWcursor {
    int standard;
};

static int g_initialized = 0;
static int g_cursor_mode = GLFW_CURSOR_NORMAL;
static int g_sticky_keys = 0;
static int g_sticky_mouse = 0;
static int g_raw_mouse = 0;
static GLFWwindow *g_current = NULL;
static GLFWwindow *g_main_window = NULL;
static char g_clipboard[4096];

static EGLDisplay g_display = EGL_NO_DISPLAY;
static EGLContext g_context = EGL_NO_CONTEXT;
static EGLSurface g_surface = EGL_NO_SURFACE;
static EGLConfig g_config = NULL;
static int g_egl_ready = 0;
static int g_surface_width = 16;
static int g_surface_height = 16;
static ANativeWindow *g_native_window = NULL;
static int g_native_width = 0;
static int g_native_height = 0;

// EGL is loaded at runtime so the Zink build can use Mesa's `libEGL_mesa.so`
// while Krypton/GL4ES keep the system `libEGL.so`. Linking EGL would bake the
// system library into the process and make a second EGL implementation
// impossible.
// The NDK's EGL headers do not publish the `PFNEGL*PROC` typedefs, so the
// signatures are declared here. They are the EGL 1.5 entry points used below.
typedef EGLDisplay (*FnEglGetDisplay)(EGLNativeDisplayType);
typedef EGLBoolean (*FnEglInitialize)(EGLDisplay, EGLint *, EGLint *);
typedef EGLBoolean (*FnEglChooseConfig)(EGLDisplay, const EGLint *, EGLConfig *,
                                        EGLint, EGLint *);
typedef EGLSurface (*FnEglCreateWindowSurface)(EGLDisplay, EGLConfig,
                                               EGLNativeWindowType,
                                               const EGLint *);
typedef EGLSurface (*FnEglCreatePbufferSurface)(EGLDisplay, EGLConfig,
                                                const EGLint *);
typedef EGLContext (*FnEglCreateContext)(EGLDisplay, EGLConfig, EGLContext,
                                         const EGLint *);
typedef EGLBoolean (*FnEglMakeCurrent)(EGLDisplay, EGLSurface, EGLSurface,
                                       EGLContext);
typedef EGLBoolean (*FnEglDestroyContext)(EGLDisplay, EGLContext);
typedef EGLBoolean (*FnEglDestroySurface)(EGLDisplay, EGLSurface);
typedef EGLBoolean (*FnEglSwapBuffers)(EGLDisplay, EGLSurface);
typedef EGLBoolean (*FnEglSwapInterval)(EGLDisplay, EGLint);
typedef EGLBoolean (*FnEglTerminate)(EGLDisplay);
typedef EGLint (*FnEglGetError)(void);
typedef EGLBoolean (*FnEglBindAPI)(EGLenum);
typedef __eglMustCastToProperFunctionPointerType (*FnEglGetProcAddress)(
    const char *);

typedef struct {
    FnEglGetDisplay getDisplay;
    FnEglInitialize initialize;
    FnEglChooseConfig chooseConfig;
    FnEglCreateWindowSurface createWindowSurface;
    FnEglCreatePbufferSurface createPbufferSurface;
    FnEglCreateContext createContext;
    FnEglMakeCurrent makeCurrent;
    FnEglDestroyContext destroyContext;
    FnEglDestroySurface destroySurface;
    FnEglSwapBuffers swapBuffers;
    FnEglSwapInterval swapInterval;
    FnEglTerminate terminate;
    FnEglGetError getError;
    FnEglBindAPI bindAPI;
    FnEglGetProcAddress getProcAddress;
} EglApi;

static EglApi g_egl;
static void *g_egl_handle = NULL;
static int g_egl_loaded = 0;
static int g_zink = 0;
static int g_context_major = 3;
static int g_context_minor = 2;

#ifndef EGL_OPENGL_BIT
#define EGL_OPENGL_BIT 0x0008
#endif
#ifndef EGL_CONTEXT_MAJOR_VERSION
#define EGL_CONTEXT_MAJOR_VERSION 0x3098
#endif
#ifndef EGL_CONTEXT_MINOR_VERSION
#define EGL_CONTEXT_MINOR_VERSION 0x30FB
#endif
#ifndef EGL_CONTEXT_OPENGL_PROFILE_MASK
#define EGL_CONTEXT_OPENGL_PROFILE_MASK 0x30FD
#endif
#ifndef EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT
#define EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT 0x00000001
#endif

#define EGL_LOAD(field, name)                                                     \
    do {                                                                          \
        *(void **)(&g_egl.field) = dlsym(g_egl_handle, name);                     \
        if (g_egl.field == NULL) {                                                \
            fograin_log(ANDROID_LOG_ERROR, "EGL symbol %s missing: %s", name,     \
                        dlerror());                                               \
            return 0;                                                             \
        }                                                                         \
    } while (0)

static int load_egl(void) {
    if (g_egl_loaded) {
        return 1;
    }
    const char *path = getenv("FOGRAIN_EGL_LIB");
    if (path == NULL || path[0] == '\0') {
        path = "libEGL.so";
    }
    g_egl_handle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (g_egl_handle == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "dlopen(%s) failed: %s", path, dlerror());
        return 0;
    }
    EGL_LOAD(getDisplay, "eglGetDisplay");
    EGL_LOAD(initialize, "eglInitialize");
    EGL_LOAD(chooseConfig, "eglChooseConfig");
    EGL_LOAD(createWindowSurface, "eglCreateWindowSurface");
    EGL_LOAD(createPbufferSurface, "eglCreatePbufferSurface");
    EGL_LOAD(createContext, "eglCreateContext");
    EGL_LOAD(makeCurrent, "eglMakeCurrent");
    EGL_LOAD(destroyContext, "eglDestroyContext");
    EGL_LOAD(destroySurface, "eglDestroySurface");
    EGL_LOAD(swapBuffers, "eglSwapBuffers");
    EGL_LOAD(swapInterval, "eglSwapInterval");
    EGL_LOAD(terminate, "eglTerminate");
    EGL_LOAD(getError, "eglGetError");
    EGL_LOAD(bindAPI, "eglBindAPI");
    EGL_LOAD(getProcAddress, "eglGetProcAddress");
    g_egl_loaded = 1;
    fograin_log(ANDROID_LOG_INFO, "EGL loaded from %s", path);
    return 1;
}

/// GL entry point lookup that works for both linked GL4ES/Krypton and Mesa.
static const char *gl_string(GLenum name) {
    PFNGLGETSTRINGPROC get_string = NULL;
    if (g_egl_loaded) {
        get_string = (PFNGLGETSTRINGPROC)g_egl.getProcAddress("glGetString");
    }
    if (get_string == NULL) {
        get_string = (PFNGLGETSTRINGPROC)dlsym(RTLD_DEFAULT, "glGetString");
    }
    if (get_string == NULL) {
        return NULL;
    }
    return (const char *)get_string(name);
}
/// Set once a `TextureView` surface was published. A window-backed EGL display
/// never falls back to a pbuffer: losing the surface must not silently render
/// into an offscreen buffer.
static int g_window_backed = 0;
static uint64_t g_surface_generation = 0;

static GLFWmonitor g_monitor;
static GLFWmonitor *g_monitors[1] = {&g_monitor};
static GLFWvidmode g_mode = {1920, 1080, 8, 8, 8, 60};

static void *g_error_callback = NULL;
static void *g_monitor_callback = NULL;
static void *g_joystick_callback = NULL;
static void *g_window_pos_callback = NULL;
static void *g_window_size_callback = NULL;
static void *g_window_close_callback = NULL;
static void *g_window_refresh_callback = NULL;
static void *g_window_focus_callback = NULL;
static void *g_window_iconify_callback = NULL;
static void *g_window_maximize_callback = NULL;
static void *g_framebuffer_size_callback = NULL;
static void *g_window_content_scale_callback = NULL;
static void *g_key_callback = NULL;
static void *g_char_callback = NULL;
static void *g_char_mods_callback = NULL;
static void *g_mouse_button_callback = NULL;
static void *g_cursor_pos_callback = NULL;
static void *g_cursor_enter_callback = NULL;
static void *g_scroll_callback = NULL;
static void *g_drop_callback = NULL;

static double g_time_offset = 0.0;

static void install_gl4es_size_callback(void);

static double monotonic_seconds(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (double)now.tv_sec + (double)now.tv_nsec / 1e9;
}

/// Reads the `ANativeWindow*` handed over by `GameActivity`.
///
/// The game JVM is a separate VM in the same process; the Surface cannot be
/// passed as a Java object, so the ART side publishes the handle through the
/// native surface slot, which transfers ownership exactly once. The
/// `FOGRAIN_NATIVE_WINDOW` environment variable is still honoured as a
/// fallback for a shell that starts the JVM without publishing first.
static void load_native_window(void) {
    if (g_native_window != NULL) {
        return;
    }
    ANativeWindow *published = NULL;
    int published_width = 0;
    int published_height = 0;
    uint64_t generation = 0;
    int kind = 0;
    if (fograin_surface_take(&published, &published_width, &published_height,
                             &generation, &kind)) {
        g_window_backed = 1;
        g_surface_generation = generation;
        if (kind == FOGRAIN_SURFACE_SIZE) {
            if (published_width > 0 && published_height > 0) {
                g_native_width = published_width;
                g_native_height = published_height;
            }
            return;
        }
        g_native_window = published;
        if (published != NULL) {
            g_native_width = published_width > 0 ? published_width
                                                 : ANativeWindow_getWidth(published);
            g_native_height = published_height > 0
                                  ? published_height
                                  : ANativeWindow_getHeight(published);
            if (g_native_width <= 0) {
                g_native_width = 16;
            }
            if (g_native_height <= 0) {
                g_native_height = 16;
            }
            fograin_log(ANDROID_LOG_INFO,
                        "GLFW using published ANativeWindow %dx%d (#%llu)",
                        g_native_width, g_native_height,
                        (unsigned long long)generation);
        }
        return;
    }
    const char *value = getenv("FOGRAIN_NATIVE_WINDOW");
    if (value == NULL || value[0] == '\0') {
        return;
    }
    g_window_backed = 1;
    g_native_window = (ANativeWindow *)(intptr_t)strtoull(value, NULL, 10);
    if (g_native_window != NULL) {
        g_native_width = ANativeWindow_getWidth(g_native_window);
        g_native_height = ANativeWindow_getHeight(g_native_window);
        if (g_native_width <= 0) {
            g_native_width = 16;
        }
        if (g_native_height <= 0) {
            g_native_height = 16;
        }
        fograin_log(ANDROID_LOG_INFO, "GLFW using ANativeWindow %dx%d",
                    g_native_width, g_native_height);
    }
}

/// Binds [window] to the existing EGL display/context.
///
/// Used when the ART side switches to a new `TextureView` surface. The
/// `EGLContext` survives, so the game keeps its GL resources; only the
/// `EGLSurface` is replaced.
static int bind_window_surface(ANativeWindow *window, int width, int height) {
    if (window == NULL || g_display == EGL_NO_DISPLAY ||
        g_config == NULL || g_context == EGL_NO_CONTEXT) {
        return 0;
    }
    g_egl.makeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (g_surface != EGL_NO_SURFACE) {
        g_egl.destroySurface(g_display, g_surface);
        g_surface = EGL_NO_SURFACE;
    }
    EGLSurface surface = g_egl.createWindowSurface(g_display, g_config, window, NULL);
    if (surface == EGL_NO_SURFACE) {
        fograin_log(ANDROID_LOG_ERROR, "surface rebind failed: 0x%x",
                    g_egl.getError());
        return 0;
    }
    if (!g_egl.makeCurrent(g_display, surface, surface, g_context)) {
        fograin_log(ANDROID_LOG_ERROR, "surface rebind makeCurrent failed: 0x%x",
                    g_egl.getError());
        g_egl.destroySurface(g_display, surface);
        return 0;
    }
    g_surface = surface;
    g_surface_width = width > 0 ? width : ANativeWindow_getWidth(window);
    g_surface_height = height > 0 ? height : ANativeWindow_getHeight(window);
    g_surface_generation = fograin_surface_generation();
    fograin_log(ANDROID_LOG_INFO, "EGL surface rebound to %dx%d (#%llu)",
                g_surface_width, g_surface_height,
                (unsigned long long)g_surface_generation);
    return 1;
}

static int ensure_egl(int width, int height) {
    load_native_window();
    if (g_native_window != NULL) {
        width = g_native_width;
        height = g_native_height;
    }
    if (width <= 0) {
        width = 16;
    }
    if (height <= 0) {
        height = 16;
    }
    if (g_egl_ready) {
        if (g_window_backed) {
            // Losing the surface keeps the context but leaves nothing to draw
            // into until the next publication; callers must tolerate a false
            // return instead of falling back to a pbuffer.
            if (g_surface != EGL_NO_SURFACE) {
                return 1;
            }
            if (g_native_window == NULL) {
                return 0;
            }
            return bind_window_surface(g_native_window, width, height);
        }
        if (g_surface_width != width || g_surface_height != height) {
            g_egl.makeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE,
                           EGL_NO_CONTEXT);
            g_egl.destroySurface(g_display, g_surface);
            const EGLint attributes[] = {
                EGL_WIDTH, width,
                EGL_HEIGHT, height,
                EGL_NONE,
            };
            g_surface = g_egl.createPbufferSurface(g_display, g_config, attributes);
            g_surface_width = width;
            g_surface_height = height;
            if (g_surface == EGL_NO_SURFACE) {
                fograin_log(ANDROID_LOG_ERROR, "pbuffer resize failed: 0x%x",
                            g_egl.getError());
                g_egl_ready = 0;
                return 0;
            }
        }
        return 1;
    }
    if (!load_egl()) {
        return 0;
    }
    const char *renderer_env = getenv("FOGRAIN_RENDERER");
    g_zink = renderer_env != NULL && strcmp(renderer_env, "zink") == 0;
    if (g_zink && !g_egl.bindAPI(EGL_OPENGL_API)) {
        fograin_log(ANDROID_LOG_ERROR, "eglBindAPI(OpenGL) failed: 0x%x",
                    g_egl.getError());
        return 0;
    }
    g_display = g_egl.getDisplay(EGL_DEFAULT_DISPLAY);
    if (g_display == EGL_NO_DISPLAY || !g_egl.initialize(g_display, NULL, NULL)) {
        fograin_log(ANDROID_LOG_ERROR, "eglInitialize failed: 0x%x", g_egl.getError());
        return 0;
    }
    const EGLint surface_type =
        g_window_backed ? EGL_WINDOW_BIT : EGL_PBUFFER_BIT;
    EGLint count = 0;
    if (g_zink) {
        // Zink exposes desktop OpenGL, not GLES. Ask Mesa for an OpenGL
        // config; falling back to an ES config here would only produce a
        // context Minecraft cannot use.
        const EGLint config_attributes_gl[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_BIT,
            EGL_SURFACE_TYPE, surface_type,
            EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8,
            EGL_BLUE_SIZE, 8,
            EGL_ALPHA_SIZE, 8,
            EGL_DEPTH_SIZE, 24,
            EGL_STENCIL_SIZE, 8,
            EGL_NONE,
        };
        if (!g_egl.chooseConfig(g_display, config_attributes_gl, &g_config, 1,
                                &count) ||
            count == 0) {
            fograin_log(ANDROID_LOG_ERROR,
                        "no OpenGL config for Zink: 0x%x", g_egl.getError());
            return 0;
        }
    } else {
        const EGLint config_attributes_es3[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
            EGL_SURFACE_TYPE, surface_type,
            EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8,
            EGL_BLUE_SIZE, 8,
            EGL_ALPHA_SIZE, 8,
            EGL_DEPTH_SIZE, 24,
            EGL_STENCIL_SIZE, 8,
            EGL_NONE,
        };
        const EGLint config_attributes_es2[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL_SURFACE_TYPE, surface_type,
            EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8,
            EGL_BLUE_SIZE, 8,
            EGL_ALPHA_SIZE, 8,
            EGL_DEPTH_SIZE, 24,
            EGL_STENCIL_SIZE, 8,
            EGL_NONE,
        };
        if (!g_egl.chooseConfig(g_display, config_attributes_es3, &g_config, 1,
                                &count) ||
            count == 0) {
            fograin_log(ANDROID_LOG_WARN, "no ES3 config, falling back to ES2");
            if (!g_egl.chooseConfig(g_display, config_attributes_es2, &g_config, 1,
                                    &count) ||
                count == 0) {
                fograin_log(ANDROID_LOG_ERROR, "eglChooseConfig failed: 0x%x",
                            g_egl.getError());
                return 0;
            }
        }
    }
    if (g_native_window != NULL) {
        g_surface = g_egl.createWindowSurface(g_display, g_config,
                                              g_native_window, NULL);
    } else if (!g_window_backed) {
        const EGLint surface_attributes[] = {
            EGL_WIDTH, width,
            EGL_HEIGHT, height,
            EGL_NONE,
        };
        g_surface = g_egl.createPbufferSurface(g_display, g_config,
                                               surface_attributes);
    }
    // A window-backed display may legitimately have no surface yet (the
    // TextureView was destroyed before the first poll). The context is still
    // created so the game can finish booting; the surface is bound when the
    // ART side publishes the next window.
    if (g_zink) {
        // Minecraft 1.20 needs core 3.2; Mesa/Zink can expose up to 4.6. Try
        // the highest first and step down so older Mesa builds still work.
        static const EGLint versions[][2] = {
            {4, 6}, {4, 5}, {4, 3}, {4, 2}, {4, 1}, {4, 0}, {3, 3}, {3, 2},
        };
        for (size_t index = 0; index < sizeof(versions) / sizeof(versions[0]);
             index++) {
            const EGLint attributes[] = {
                EGL_CONTEXT_MAJOR_VERSION, versions[index][0],
                EGL_CONTEXT_MINOR_VERSION, versions[index][1],
                EGL_CONTEXT_OPENGL_PROFILE_MASK,
                EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT,
                EGL_NONE,
            };
            g_context = g_egl.createContext(g_display, g_config, EGL_NO_CONTEXT,
                                            attributes);
            if (g_context != EGL_NO_CONTEXT) {
                g_context_major = versions[index][0];
                g_context_minor = versions[index][1];
                fograin_log(ANDROID_LOG_INFO, "EGL context: OpenGL %d.%d core",
                            g_context_major, g_context_minor);
                break;
            }
        }
    } else {
        const EGLint context_attributes_es3[] = {
            EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL_NONE,
        };
        const EGLint context_attributes_es2[] = {
            EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL_NONE,
        };
        // MC 1.20.1 shaders use `in`/`out` (GLSL 150). GL4ES can only translate
        // them on a GLES3 context; an ES2 context rejects the generated source.
        g_context = g_egl.createContext(g_display, g_config, EGL_NO_CONTEXT,
                                        context_attributes_es3);
        if (g_context == EGL_NO_CONTEXT) {
            fograin_log(ANDROID_LOG_WARN, "ES3 context failed (0x%x), using ES2",
                        g_egl.getError());
            g_context = g_egl.createContext(g_display, g_config, EGL_NO_CONTEXT,
                                            context_attributes_es2);
            g_context_major = 2;
            g_context_minor = 0;
        } else {
            g_context_major = 3;
            g_context_minor = 2;
            fograin_log(ANDROID_LOG_INFO, "EGL context: OpenGL ES 3");
        }
    }
    if ((!g_window_backed && g_surface == EGL_NO_SURFACE) ||
        g_context == EGL_NO_CONTEXT) {
        fograin_log(ANDROID_LOG_ERROR, "EGL surface/context creation failed: 0x%x",
                    g_egl.getError());
        return 0;
    }
    g_surface_width = width;
    g_surface_height = height;
    g_egl_ready = 1;
    return 1;
}

// ---------------------------------------------------------------------------
// Lifecycle
// ---------------------------------------------------------------------------

GLFWAPI int glfwInit(void) {
    g_initialized = 1;
    fograin_input_set_cursor_mode(g_cursor_mode);
    fograin_log(ANDROID_LOG_INFO, "GLFW init (self-built Android backend)");
    return GLFW_TRUE;
}

GLFWAPI void glfwTerminate(void) {
    if (g_display != EGL_NO_DISPLAY) {
        g_egl.makeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_context != EGL_NO_CONTEXT) {
            g_egl.destroyContext(g_display, g_context);
        }
        if (g_surface != EGL_NO_SURFACE) {
            g_egl.destroySurface(g_display, g_surface);
        }
        g_egl.terminate(g_display);
    }
    if (g_native_window != NULL) {
        ANativeWindow_release(g_native_window);
        g_native_window = NULL;
    }
    // A surface published after the last poll is never consumed by a
    // terminating JVM.
    fograin_surface_clear();
    g_display = EGL_NO_DISPLAY;
    g_context = EGL_NO_CONTEXT;
    g_surface = EGL_NO_SURFACE;
    g_egl_ready = 0;
    g_window_backed = 0;
    g_current = NULL;
    g_main_window = NULL;
    g_initialized = 0;
    fograin_input_set_ready(0);
    fograin_input_release_all();
}

GLFWAPI void glfwGetVersion(int *major, int *minor, int *revision) {
    if (major != NULL) {
        *major = 3;
    }
    if (minor != NULL) {
        *minor = 4;
    }
    if (revision != NULL) {
        *revision = 0;
    }
}

GLFWAPI const char *glfwGetVersionString(void) {
    return "3.4.0 Fograin Android";
}

GLFWAPI int glfwGetError(const char **description) {
    if (description != NULL) {
        *description = NULL;
    }
    return 0;
}

GLFWAPI void *glfwSetErrorCallback(void *callback) {
    void *previous = g_error_callback;
    g_error_callback = callback;
    return previous;
}

GLFWAPI void glfwInitHint(int hint, int value) {
    (void)hint;
    (void)value;
}

GLFWAPI void glfwInitAllocator(const void *allocator) {
    (void)allocator;
}

GLFWAPI int glfwGetPlatform(void) {
    return GLFW_PLATFORM_POSIX;
}

GLFWAPI int glfwPlatformSupported(int platform) {
    return platform == GLFW_PLATFORM_POSIX ||
           (unsigned int)platform == (unsigned int)GLFW_PLATFORM_ANY;
}

// ---------------------------------------------------------------------------
// Window
// ---------------------------------------------------------------------------

GLFWAPI void glfwWindowHint(int hint, int value) {
    (void)hint;
    (void)value;
}

GLFWAPI void glfwWindowHintString(int hint, const char *value) {
    (void)hint;
    (void)value;
}

GLFWAPI void glfwDefaultWindowHints(void) {
}

GLFWAPI GLFWwindow *glfwCreateWindow(int width, int height, const char *title,
                                     GLFWmonitor *monitor, GLFWwindow *share) {
    (void)title;
    (void)monitor;
    (void)share;
    if (!g_initialized) {
        return NULL;
    }
    GLFWwindow *window = calloc(1, sizeof(GLFWwindow));
    if (window == NULL) {
        return NULL;
    }
    load_native_window();
    window->width = g_native_window != NULL ? g_native_width : (width > 0 ? width : 854);
    window->height = g_native_window != NULL ? g_native_height : (height > 0 ? height : 480);
    window->visible = 1;
    window->focused = 1;
    g_main_window = window;
    fograin_input_set_window_size(window->width, window->height);
    return window;
}

GLFWAPI void glfwDestroyWindow(GLFWwindow *window) {
    if (window == NULL) {
        return;
    }
    if (g_current == window) {
        g_current = NULL;
    }
    if (g_main_window == window) {
        g_main_window = NULL;
    }
    free(window);
}

GLFWAPI int glfwWindowShouldClose(GLFWwindow *window) {
    return window != NULL && window->should_close;
}

GLFWAPI void glfwSetWindowShouldClose(GLFWwindow *window, int value) {
    if (window != NULL) {
        window->should_close = value != 0;
    }
}

GLFWAPI void glfwSetWindowTitle(GLFWwindow *window, const char *title) {
    (void)window;
    (void)title;
}

GLFWAPI void glfwSetWindowIcon(GLFWwindow *window, int count, const void *images) {
    (void)window;
    (void)count;
    (void)images;
}

GLFWAPI void glfwGetWindowPos(GLFWwindow *window, int *x, int *y) {
    (void)window;
    if (x != NULL) {
        *x = 0;
    }
    if (y != NULL) {
        *y = 0;
    }
}

GLFWAPI void glfwSetWindowPos(GLFWwindow *window, int x, int y) {
    (void)window;
    (void)x;
    (void)y;
}

GLFWAPI void glfwGetWindowSize(GLFWwindow *window, int *width, int *height) {
    if (width != NULL) {
        *width = window == NULL ? 0 : window->width;
    }
    if (height != NULL) {
        *height = window == NULL ? 0 : window->height;
    }
}

GLFWAPI void glfwSetWindowSize(GLFWwindow *window, int width, int height) {
    if (window != NULL) {
        window->width = width;
        window->height = height;
        fograin_input_set_window_size(width, height);
        if (window == g_current && ensure_egl(width, height)) {
            g_egl.makeCurrent(g_display, g_surface, g_surface, g_context);
        }
    }
}

GLFWAPI void glfwSetWindowSizeLimits(GLFWwindow *window, int min_width,
                                     int min_height, int max_width,
                                     int max_height) {
    (void)window;
    (void)min_width;
    (void)min_height;
    (void)max_width;
    (void)max_height;
}

GLFWAPI void glfwSetWindowAspectRatio(GLFWwindow *window, int numer, int denom) {
    (void)window;
    (void)numer;
    (void)denom;
}

GLFWAPI void glfwGetFramebufferSize(GLFWwindow *window, int *width,
                                    int *height) {
    glfwGetWindowSize(window, width, height);
}

GLFWAPI void glfwGetWindowFrameSize(GLFWwindow *window, int *left, int *top,
                                    int *right, int *bottom) {
    (void)window;
    if (left != NULL) {
        *left = 0;
    }
    if (top != NULL) {
        *top = 0;
    }
    if (right != NULL) {
        *right = 0;
    }
    if (bottom != NULL) {
        *bottom = 0;
    }
}

GLFWAPI void glfwGetWindowContentScale(GLFWwindow *window, float *x_scale,
                                       float *y_scale) {
    (void)window;
    if (x_scale != NULL) {
        *x_scale = 1.0f;
    }
    if (y_scale != NULL) {
        *y_scale = 1.0f;
    }
}

GLFWAPI float glfwGetWindowOpacity(GLFWwindow *window) {
    (void)window;
    return 1.0f;
}

GLFWAPI void glfwSetWindowOpacity(GLFWwindow *window, float opacity) {
    (void)window;
    (void)opacity;
}

GLFWAPI void glfwIconifyWindow(GLFWwindow *window) {
    (void)window;
}

GLFWAPI void glfwRestoreWindow(GLFWwindow *window) {
    (void)window;
}

GLFWAPI void glfwMaximizeWindow(GLFWwindow *window) {
    (void)window;
}

GLFWAPI void glfwShowWindow(GLFWwindow *window) {
    if (window != NULL) {
        window->visible = 1;
    }
}

GLFWAPI void glfwHideWindow(GLFWwindow *window) {
    if (window != NULL) {
        window->visible = 0;
    }
}

GLFWAPI void glfwFocusWindow(GLFWwindow *window) {
    (void)window;
}

GLFWAPI void glfwRequestWindowAttention(GLFWwindow *window) {
    (void)window;
}

GLFWAPI GLFWmonitor *glfwGetWindowMonitor(GLFWwindow *window) {
    (void)window;
    return NULL;
}

GLFWAPI void glfwSetWindowMonitor(GLFWwindow *window, GLFWmonitor *monitor,
                                  int x, int y, int width, int height,
                                  int refresh_rate) {
    (void)window;
    (void)monitor;
    (void)x;
    (void)y;
    (void)width;
    (void)height;
    (void)refresh_rate;
}

GLFWAPI int glfwGetWindowAttrib(GLFWwindow *window, int attribute) {
    switch (attribute) {
        case GLFW_FOCUSED:
            return window != NULL && window->focused;
        case GLFW_VISIBLE:
            return window != NULL && window->visible;
        case GLFW_RESIZABLE:
        case GLFW_AUTO_ICONIFY:
        case GLFW_FOCUS_ON_SHOW:
            return GLFW_TRUE;
        case GLFW_CLIENT_API:
            return GLFW_OPENGL_ES_API;
        case GLFW_CONTEXT_VERSION_MAJOR:
            return g_context_major;
        case GLFW_CONTEXT_VERSION_MINOR:
            return g_context_minor;
        case GLFW_OPENGL_PROFILE:
        case GLFW_CONTEXT_ROBUSTNESS:
        case GLFW_CONTEXT_RELEASE_BEHAVIOR:
        case GLFW_CONTEXT_NO_ERROR:
            return 0;
        default:
            return 0;
    }
}

GLFWAPI void glfwSetWindowAttrib(GLFWwindow *window, int attribute, int value) {
    (void)window;
    (void)attribute;
    (void)value;
}

GLFWAPI void glfwSetWindowUserPointer(GLFWwindow *window, void *pointer) {
    if (window != NULL) {
        window->user = pointer;
    }
}

GLFWAPI void *glfwGetWindowUserPointer(GLFWwindow *window) {
    return window == NULL ? NULL : window->user;
}

// ---------------------------------------------------------------------------
// Context
// ---------------------------------------------------------------------------

GLFWAPI void glfwMakeContextCurrent(GLFWwindow *window) {
    if (!ensure_egl(window == NULL ? 16 : window->width,
                    window == NULL ? 16 : window->height)) {
        return;
    }
    if (g_egl.makeCurrent(g_display, g_surface, g_surface, g_context) != EGL_TRUE) {
        fograin_log(ANDROID_LOG_ERROR, "eglMakeCurrent failed: 0x%x", g_egl.getError());
        return;
    }
    g_current = window;
    fograin_log(ANDROID_LOG_INFO, "GLES_VERSION=%s",
                gl_string(GL_VERSION));
    fograin_log(ANDROID_LOG_INFO, "GLES_GLSL=%s",
                gl_string(GL_SHADING_LANGUAGE_VERSION));
    install_gl4es_size_callback();
}

GLFWAPI GLFWwindow *glfwGetCurrentContext(void) {
    return g_current;
}

GLFWAPI void glfwSwapBuffers(GLFWwindow *window) {
    (void)window;
    if (g_surface != EGL_NO_SURFACE) {
        g_egl.swapBuffers(g_display, g_surface);
        fograin_frame_tick();
    }
}

GLFWAPI void glfwSwapInterval(int interval) {
    if (g_display != EGL_NO_DISPLAY) {
        g_egl.swapInterval(g_display, interval);
    }
}

GLFWAPI int glfwExtensionSupported(const char *extension) {
    (void)extension;
    return GLFW_TRUE;
}

GLFWAPI void *glfwGetProcAddress(const char *name) {
    if (name == NULL) {
        return NULL;
    }
    void *address = dlsym(RTLD_DEFAULT, name);
    // `dlsym` leaves an error on the thread; clear it so the next probe is
    // not misinterpreted.
    (void)dlerror();
    return address;
}

// ---------------------------------------------------------------------------
// Input dispatch
//
// LWJGL callbacks are libffi closures (native function pointers) with the
// standard GLFW C signatures, so the shim can call them like any C function.
// `fograin_input_drain` releases its mutex before invoking the callback, which
// allows a callback to call `glfwSetInputMode` or `glfwGetKey` safely.
// ---------------------------------------------------------------------------

typedef void (*GLFWkeyfun)(GLFWwindow *, int, int, int, int);
typedef void (*GLFWcharfun)(GLFWwindow *, unsigned int);
typedef void (*GLFWcharmodsfun)(GLFWwindow *, unsigned int, int);
typedef void (*GLFWmousebuttonfun)(GLFWwindow *, int, int, int);
typedef void (*GLFWcursorposfun)(GLFWwindow *, double, double);
typedef void (*GLFWscrollfun)(GLFWwindow *, double, double);

static void dispatch_input_event(const fograin_input_event *event, void *user) {
    (void)user;
    GLFWwindow *window = g_current != NULL ? g_current : g_main_window;
    switch (event->type) {
        case FOGRAIN_INPUT_KEY:
            if (g_key_callback != NULL) {
                ((GLFWkeyfun)g_key_callback)(window, event->key, event->scancode,
                                             event->action, event->mods);
            }
            break;
        case FOGRAIN_INPUT_CHAR:
            if (g_char_callback != NULL) {
                ((GLFWcharfun)g_char_callback)(window, (unsigned int)event->key);
            }
            if (g_char_mods_callback != NULL) {
                ((GLFWcharmodsfun)g_char_mods_callback)(
                    window, (unsigned int)event->key, event->mods);
            }
            break;
        case FOGRAIN_INPUT_MOUSE_BUTTON:
            if (g_mouse_button_callback != NULL) {
                ((GLFWmousebuttonfun)g_mouse_button_callback)(
                    window, event->key, event->action, event->mods);
            }
            break;
        case FOGRAIN_INPUT_CURSOR_POS:
            if (g_cursor_pos_callback != NULL) {
                ((GLFWcursorposfun)g_cursor_pos_callback)(window, event->x,
                                                          event->y);
            }
            break;
        case FOGRAIN_INPUT_SCROLL:
            if (g_scroll_callback != NULL) {
                ((GLFWscrollfun)g_scroll_callback)(window, event->x, event->y);
            }
            break;
        default:
            break;
    }
}

// ---------------------------------------------------------------------------
// Surface lifecycle
//
// The Compose side publishes every new `TextureView` surface. Applying the
// swap on the game thread keeps EGL context ownership thread-affine: only the
// surface is replaced, the context (and therefore every GL object) survives.
// ---------------------------------------------------------------------------

static void notify_surface_size(int width, int height) {
    if (width <= 0 || height <= 0) {
        return;
    }
    if (g_main_window != NULL) {
        g_main_window->width = width;
        g_main_window->height = height;
    }
    if (g_current != NULL) {
        g_current->width = width;
        g_current->height = height;
    }
    fograin_input_set_window_size(width, height);
    GLFWwindow *target = g_current != NULL ? g_current : g_main_window;
    if (target == NULL) {
        return;
    }
    if (g_window_size_callback != NULL) {
        ((GLFWwindowsizefun)g_window_size_callback)(target, width, height);
    }
    if (g_framebuffer_size_callback != NULL) {
        ((GLFWframebuffersizefun)g_framebuffer_size_callback)(target, width,
                                                             height);
    }
}

static void apply_published_surface(ANativeWindow *window, int width,
                                    int height) {
    g_window_backed = 1;
    if (g_display == EGL_NO_DISPLAY || g_context == EGL_NO_CONTEXT) {
        // EGL is not up yet: keep the newest window for initialization.
        if (g_native_window != NULL && g_native_window != window) {
            ANativeWindow_release(g_native_window);
        }
        g_native_window = window;
        if (window != NULL) {
            g_native_width = width > 0 ? width : ANativeWindow_getWidth(window);
            g_native_height = height > 0 ? height : ANativeWindow_getHeight(window);
            notify_surface_size(g_native_width, g_native_height);
        }
        return;
    }
    if (window == NULL) {
        g_egl.makeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_surface != EGL_NO_SURFACE) {
            g_egl.destroySurface(g_display, g_surface);
            g_surface = EGL_NO_SURFACE;
        }
        if (g_native_window != NULL) {
            ANativeWindow_release(g_native_window);
            g_native_window = NULL;
        }
        fograin_log(ANDROID_LOG_INFO, "surface released; EGL context retained");
        return;
    }
    if (g_native_window != NULL && g_native_window != window) {
        ANativeWindow_release(g_native_window);
    }
    g_native_window = window;
    g_native_width = width > 0 ? width : ANativeWindow_getWidth(window);
    g_native_height = height > 0 ? height : ANativeWindow_getHeight(window);
    if (!bind_window_surface(window, g_native_width, g_native_height)) {
        fograin_log(ANDROID_LOG_ERROR, "could not bind the new surface");
        ANativeWindow_release(window);
        g_native_window = NULL;
        return;
    }
    notify_surface_size(g_surface_width, g_surface_height);
}

static void pump_surface_events(void) {
    ANativeWindow *window = NULL;
    int width = 0;
    int height = 0;
    uint64_t generation = 0;
    int kind = 0;
    if (!fograin_surface_take(&window, &width, &height, &generation, &kind)) {
        return;
    }
    g_surface_generation = generation;
    if (kind == FOGRAIN_SURFACE_SIZE) {
        // Split-screen resize: the window is unchanged, only its dimensions.
        if (g_native_window != NULL) {
            g_native_width = width;
            g_native_height = height;
            g_surface_width = width;
            g_surface_height = height;
            notify_surface_size(width, height);
        }
        return;
    }
    apply_published_surface(window, width, height);
}

// ---------------------------------------------------------------------------
// Events / time
// ---------------------------------------------------------------------------

GLFWAPI void glfwPollEvents(void) {
    // Surface swaps arrive from the ART thread; the game thread owns the EGL
    // surface, so they are applied here before input dispatch.
    pump_surface_events();
    // The game installs its callbacks before entering the main loop; the first
    // poll is therefore the earliest point where dispatch is safe.
    if (!fograin_input_ready()) {
        fograin_input_set_ready(1);
    }
    fograin_input_drain(dispatch_input_event, NULL);
}

GLFWAPI void glfwWaitEvents(void) {
}

GLFWAPI void glfwWaitEventsTimeout(double timeout) {
    (void)timeout;
}

GLFWAPI void glfwPostEmptyEvent(void) {
}

GLFWAPI double glfwGetTime(void) {
    return monotonic_seconds() - g_time_offset;
}

GLFWAPI void glfwSetTime(double time) {
    g_time_offset = monotonic_seconds() - time;
}

GLFWAPI uint64_t glfwGetTimerValue(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (uint64_t)now.tv_sec * 1000000000ull + (uint64_t)now.tv_nsec;
}

GLFWAPI uint64_t glfwGetTimerFrequency(void) {
    return 1000000000ull;
}

// ---------------------------------------------------------------------------
// Input
// ---------------------------------------------------------------------------

GLFWAPI int glfwGetInputMode(GLFWwindow *window, int mode) {
    (void)window;
    switch (mode) {
        case GLFW_CURSOR:
            return g_cursor_mode;
        case GLFW_STICKY_KEYS:
            return g_sticky_keys;
        case GLFW_STICKY_MOUSE_BUTTONS:
            return g_sticky_mouse;
        case GLFW_RAW_MOUSE_MOTION:
            return g_raw_mouse;
        default:
            return 0;
    }
}

GLFWAPI void glfwSetInputMode(GLFWwindow *window, int mode, int value) {
    (void)window;
    switch (mode) {
        case GLFW_CURSOR:
            g_cursor_mode = value;
            // ART polls the mode to draw the menu cursor; the bridge also
            // clamps the virtual cursor and queues a position event when the
            // game releases the pointer.
            fograin_input_set_cursor_mode(value);
            break;
        case GLFW_STICKY_KEYS:
            g_sticky_keys = value;
            break;
        case GLFW_STICKY_MOUSE_BUTTONS:
            g_sticky_mouse = value;
            break;
        case GLFW_RAW_MOUSE_MOTION:
            g_raw_mouse = value;
            break;
        default:
            break;
    }
}

GLFWAPI int glfwRawMouseMotionSupported(void) {
    return GLFW_FALSE;
}

GLFWAPI int glfwGetKey(GLFWwindow *window, int key) {
    (void)window;
    return fograin_input_key_down(key) ? 1 : GLFW_RELEASE;
}

GLFWAPI const char *glfwGetKeyName(int key, int scancode) {
    (void)key;
    (void)scancode;
    return NULL;
}

GLFWAPI int glfwGetKeyScancode(int key) {
    (void)key;
    return -1;
}

GLFWAPI int glfwGetMouseButton(GLFWwindow *window, int button) {
    (void)window;
    return fograin_input_mouse_down(button) ? 1 : GLFW_RELEASE;
}

GLFWAPI void glfwGetCursorPos(GLFWwindow *window, double *x, double *y) {
    (void)window;
    fograin_input_get_cursor(x, y);
}

GLFWAPI void glfwSetCursorPos(GLFWwindow *window, double x, double y) {
    (void)window;
    fograin_input_set_cursor(x, y);
}

GLFWAPI GLFWcursor *glfwCreateCursor(const void *image, int x_hot, int y_hot) {
    (void)image;
    (void)x_hot;
    (void)y_hot;
    GLFWcursor *cursor = calloc(1, sizeof(GLFWcursor));
    return cursor;
}

GLFWAPI GLFWcursor *glfwCreateStandardCursor(int shape) {
    GLFWcursor *cursor = calloc(1, sizeof(GLFWcursor));
    if (cursor != NULL) {
        cursor->standard = shape;
    }
    return cursor;
}

GLFWAPI void glfwDestroyCursor(GLFWcursor *cursor) {
    free(cursor);
}

GLFWAPI void glfwSetCursor(GLFWwindow *window, GLFWcursor *cursor) {
    (void)window;
    (void)cursor;
}

GLFWAPI void glfwSetClipboardString(GLFWwindow *window, const char *string) {
    (void)window;
    if (string == NULL) {
        g_clipboard[0] = '\0';
        return;
    }
    snprintf(g_clipboard, sizeof(g_clipboard), "%s", string);
}

GLFWAPI const char *glfwGetClipboardString(GLFWwindow *window) {
    (void)window;
    return g_clipboard;
}

// ---------------------------------------------------------------------------
// Callbacks (stored; input dispatch is M3)
// ---------------------------------------------------------------------------

#define CALLBACK_SETTER(name, field)                                             \
    GLFWAPI void *name(GLFWwindow *window, void *callback) {                     \
        (void)window;                                                            \
        void *previous = field;                                                  \
        field = callback;                                                        \
        return previous;                                                         \
    }

CALLBACK_SETTER(glfwSetWindowPosCallback, g_window_pos_callback)
CALLBACK_SETTER(glfwSetWindowCloseCallback, g_window_close_callback)
CALLBACK_SETTER(glfwSetWindowRefreshCallback, g_window_refresh_callback)
CALLBACK_SETTER(glfwSetWindowIconifyCallback, g_window_iconify_callback)
CALLBACK_SETTER(glfwSetWindowMaximizeCallback, g_window_maximize_callback)
CALLBACK_SETTER(glfwSetWindowContentScaleCallback, g_window_content_scale_callback)
CALLBACK_SETTER(glfwSetKeyCallback, g_key_callback)
CALLBACK_SETTER(glfwSetCharCallback, g_char_callback)
CALLBACK_SETTER(glfwSetCharModsCallback, g_char_mods_callback)
CALLBACK_SETTER(glfwSetMouseButtonCallback, g_mouse_button_callback)
CALLBACK_SETTER(glfwSetCursorPosCallback, g_cursor_pos_callback)
CALLBACK_SETTER(glfwSetCursorEnterCallback, g_cursor_enter_callback)
CALLBACK_SETTER(glfwSetScrollCallback, g_scroll_callback)
CALLBACK_SETTER(glfwSetDropCallback, g_drop_callback)

// Android has no window manager to resize the logical window after creation:
// the surface is already the final size when the game registers its callbacks.
// Minecraft seeds its window width/height from the config (854x480) and only
// updates them from these callbacks, which makes GUI clicks land off-screen if
// they never fire. Notify once with the real surface size.
GLFWAPI void *glfwSetWindowSizeCallback(GLFWwindow *window, void *callback) {
    void *previous = g_window_size_callback;
    g_window_size_callback = callback;
    GLFWwindow *target = window != NULL ? window : g_main_window;
    if (callback != NULL && target != NULL) {
        fograin_log(ANDROID_LOG_INFO, "window size callback: %dx%d",
                    target->width, target->height);
        ((GLFWwindowsizefun)callback)(target, target->width, target->height);
    }
    return previous;
}

GLFWAPI void *glfwSetFramebufferSizeCallback(GLFWwindow *window, void *callback) {
    void *previous = g_framebuffer_size_callback;
    g_framebuffer_size_callback = callback;
    GLFWwindow *target = window != NULL ? window : g_main_window;
    if (callback != NULL && target != NULL) {
        ((GLFWframebuffersizefun)callback)(target, target->width, target->height);
    }
    return previous;
}

GLFWAPI void *glfwSetWindowFocusCallback(GLFWwindow *window, void *callback) {
    void *previous = g_window_focus_callback;
    g_window_focus_callback = callback;
    GLFWwindow *target = window != NULL ? window : g_main_window;
    if (callback != NULL && target != NULL) {
        ((GLFWwindowfocusfun)callback)(target, 1);
    }
    return previous;
}

GLFWAPI void *glfwSetMonitorCallback(void *callback) {
    void *previous = g_monitor_callback;
    g_monitor_callback = callback;
    return previous;
}

GLFWAPI void *glfwSetJoystickCallback(void *callback) {
    void *previous = g_joystick_callback;
    g_joystick_callback = callback;
    return previous;
}

// ---------------------------------------------------------------------------
// Monitor
// ---------------------------------------------------------------------------

GLFWAPI GLFWmonitor **glfwGetMonitors(int *count) {
    if (count != NULL) {
        *count = 1;
    }
    return g_monitors;
}

GLFWAPI GLFWmonitor *glfwGetPrimaryMonitor(void) {
    return &g_monitor;
}

GLFWAPI void glfwGetMonitorPos(GLFWmonitor *monitor, int *x, int *y) {
    (void)monitor;
    if (x != NULL) {
        *x = 0;
    }
    if (y != NULL) {
        *y = 0;
    }
}

GLFWAPI void glfwGetMonitorWorkarea(GLFWmonitor *monitor, int *x, int *y,
                                    int *width, int *height) {
    (void)monitor;
    if (x != NULL) {
        *x = 0;
    }
    if (y != NULL) {
        *y = 0;
    }
    if (width != NULL) {
        *width = g_mode.width;
    }
    if (height != NULL) {
        *height = g_mode.height;
    }
}

GLFWAPI void glfwGetMonitorPhysicalSize(GLFWmonitor *monitor, int *width_mm,
                                        int *height_mm) {
    (void)monitor;
    if (width_mm != NULL) {
        *width_mm = 0;
    }
    if (height_mm != NULL) {
        *height_mm = 0;
    }
}

GLFWAPI void glfwGetMonitorContentScale(GLFWmonitor *monitor, float *x_scale,
                                        float *y_scale) {
    (void)monitor;
    if (x_scale != NULL) {
        *x_scale = 1.0f;
    }
    if (y_scale != NULL) {
        *y_scale = 1.0f;
    }
}

GLFWAPI const char *glfwGetMonitorName(GLFWmonitor *monitor) {
    (void)monitor;
    return "Android";
}

GLFWAPI void glfwSetMonitorUserPointer(GLFWmonitor *monitor, void *pointer) {
    (void)monitor;
    (void)pointer;
}

GLFWAPI void *glfwGetMonitorUserPointer(GLFWmonitor *monitor) {
    (void)monitor;
    return NULL;
}

GLFWAPI GLFWvidmode *glfwGetVideoModes(GLFWmonitor *monitor, int *count) {
    (void)monitor;
    if (count != NULL) {
        *count = 1;
    }
    return &g_mode;
}

GLFWAPI const GLFWvidmode *glfwGetVideoMode(GLFWmonitor *monitor) {
    (void)monitor;
    return &g_mode;
}

GLFWAPI void glfwSetGamma(GLFWmonitor *monitor, float gamma) {
    (void)monitor;
    (void)gamma;
}

GLFWAPI const void *glfwGetGammaRamp(GLFWmonitor *monitor) {
    (void)monitor;
    return NULL;
}

GLFWAPI void glfwSetGammaRamp(GLFWmonitor *monitor, const void *ramp) {
    (void)monitor;
    (void)ramp;
}

// ---------------------------------------------------------------------------
// Joystick / gamepad (M3)
// ---------------------------------------------------------------------------

GLFWAPI int glfwJoystickPresent(int jid) {
    (void)jid;
    return GLFW_FALSE;
}

GLFWAPI const float *glfwGetJoystickAxes(int jid, int *count) {
    (void)jid;
    if (count != NULL) {
        *count = 0;
    }
    return NULL;
}

GLFWAPI const unsigned char *glfwGetJoystickButtons(int jid, int *count) {
    (void)jid;
    if (count != NULL) {
        *count = 0;
    }
    return NULL;
}

GLFWAPI const unsigned char *glfwGetJoystickHats(int jid, int *count) {
    (void)jid;
    if (count != NULL) {
        *count = 0;
    }
    return NULL;
}

GLFWAPI const char *glfwGetJoystickName(int jid) {
    (void)jid;
    return NULL;
}

GLFWAPI const char *glfwGetJoystickGUID(int jid) {
    (void)jid;
    return NULL;
}

GLFWAPI void glfwSetJoystickUserPointer(int jid, void *pointer) {
    (void)jid;
    (void)pointer;
}

GLFWAPI void *glfwGetJoystickUserPointer(int jid) {
    (void)jid;
    return NULL;
}

GLFWAPI int glfwJoystickIsGamepad(int jid) {
    (void)jid;
    return GLFW_FALSE;
}

GLFWAPI const char *glfwGetGamepadName(int jid) {
    (void)jid;
    return NULL;
}

GLFWAPI int glfwGetGamepadState(int jid, void *state) {
    (void)jid;
    (void)state;
    return GLFW_FALSE;
}

GLFWAPI int glfwUpdateGamepadMappings(const char *string) {
    (void)string;
    return GLFW_FALSE;
}

// ---------------------------------------------------------------------------
// GL4ES framebuffer-size hook
//
// GL4ES does not know the EGL surface dimensions. Its `set_getmainfbsize` hook
// lets the backend report the current window size, which is also what the
// framebuffer-size path uses after a surface swap.
// ---------------------------------------------------------------------------

static int g_gl4es_size_installed = 0;

static void gl4es_get_main_fb_size(int *width, int *height) {
    if (width != NULL) {
        *width = g_current == NULL ? g_surface_width : g_current->width;
    }
    if (height != NULL) {
        *height = g_current == NULL ? g_surface_height : g_current->height;
    }
}

/// Installs the GL4ES size callback through `dlopen`, not a JNI native method.
///
/// `libglfw.so` is loaded by LWJGL with `dlopen`, which does not register JNI
/// natives for the app class loader; a Java `native` method in this library
/// therefore cannot resolve. GL4ES is loaded by `GL.createCapabilities` after
/// the context is made current, so installing here is early enough.
static void install_gl4es_size_callback(void) {
    if (g_gl4es_size_installed || g_zink) {
        return;
    }
    // Load the library the plan selected. Loading the other GL wrapper first
    // puts its `glGetString`/GL symbols in the global namespace, and LWJGL
    // then reports (or dispatches to) the wrong renderer.
    const char *renderer = getenv("FOGRAIN_RENDERER");
    const int krypton = renderer != NULL && strcmp(renderer, "krypton") == 0;
    // Keep the GL wrapper out of the global symbol table: `:game` also runs
    // Compose/HWUI, and a global `glGetString`/`glClear` would interpose the
    // system GLES calls made by the Android UI on hwuiTask.
    void *handle = dlopen(krypton ? "libng_gl4es.so" : "libgl4es.so",
                          RTLD_NOW | RTLD_LOCAL);
    if (handle == NULL) {
        handle = dlopen(krypton ? "libgl4es.so" : "libng_gl4es.so",
                        RTLD_NOW | RTLD_LOCAL);
    }
    if (handle == NULL) {
        return;
    }
    void (*set_size)(void (*)(int *, int *)) =
        (void (*)(void (*)(int *, int *)))dlsym(handle, "set_getmainfbsize");
    if (set_size != NULL) {
        set_size(gl4es_get_main_fb_size);
        g_gl4es_size_installed = 1;
        fograin_log(ANDROID_LOG_INFO, "GL4ES size callback installed");
    }
}

JNIEXPORT void JNICALL
Java_org_lwjgl_opengl_PojavRendererInit_nativeInitGl4esInternals(
    JNIEnv *env, jclass clazz, jobject provider) {
    (void)clazz;
    if (provider == NULL) {
        return;
    }
    jclass provider_class = (*env)->GetObjectClass(env, provider);
    jmethodID get_address = (*env)->GetMethodID(
        env, provider_class, "getFunctionAddress", "(Ljava/lang/CharSequence;)J");
    if (get_address == NULL) {
        (*env)->ExceptionClear(env);
        return;
    }
    jstring name = (*env)->NewStringUTF(env, "set_getmainfbsize");
    jlong address = (*env)->CallLongMethod(env, provider, get_address, name);
    (*env)->DeleteLocalRef(env, name);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    }
    if (address != 0) {
        void (*set_size)(void (*)(int *, int *)) =
            (void (*)(void (*)(int *, int *)))(intptr_t)address;
        set_size(gl4es_get_main_fb_size);
        fograin_log(ANDROID_LOG_INFO, "GL4ES size callback installed");
    }
}
