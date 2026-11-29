// EGL/GLES bridge for the embedded game runtime.
//
// The game surface is an Android `Surface` (from a `TextureView`). This bridge
// owns the `EGLDisplay`/`EGLContext`/`EGLSurface` triple and exposes a
// deliberately small API: the splash renderer draws a clear colour while the
// JVM boots, and the LWJGL stub takes over the same context later.
//
// Ownership: the `ANativeWindow` passed to `fograin_egl_init` is released by
// `fograin_egl_destroy` on success; on failure the caller keeps ownership.

#ifndef FOGRAIN_RUNTIME_GRAPHICS_EGL_BRIDGE_H
#define FOGRAIN_RUNTIME_GRAPHICS_EGL_BRIDGE_H

#include <android/native_window.h>

#ifdef __cplusplus
extern "C" {
#endif

/// Creates the EGL surface/context for `window`. Returns 0 on success.
int fograin_egl_init(ANativeWindow *window);

/// Updates the viewport after a surface resize.
void fograin_egl_resize(int width, int height);

/// Clears the surface to `rgba` and swaps it. Returns 0 on success.
int fograin_egl_render_clear(float red, float green, float blue, float alpha);

/// Swaps the current back buffer.
int fograin_egl_swap(void);

/// Destroys the surface/context and releases the window.
void fograin_egl_destroy(void);

const char *fograin_egl_vendor(void);
const char *fograin_egl_renderer(void);
const char *fograin_egl_version(void);
const char *fograin_egl_glsl_version(void);

#ifdef __cplusplus
}
#endif

#endif  // FOGRAIN_RUNTIME_GRAPHICS_EGL_BRIDGE_H
