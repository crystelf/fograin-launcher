// Latest-surface hand-off between the ART side and the game's GLFW thread.
//
// A `TextureView` can lose and regain its `Surface` at any time (rotation,
// split screen, fold, backgrounding), and it can also resize without being
// recreated (split-screen divider). The ART side owns the Java `Surface` and
// therefore the only safe place to call `ANativeWindow_fromSurface`; the game
// JVM only sees a C handle. This slot transfers ownership of that handle
// exactly once per published surface:
//
//   ART: acquire -> fograin_surface_publish (slot owns)
//   game: fograin_surface_take (game owns) -> EGL surface
//
// Publishing `NULL` means "the current surface is gone": the game destroys
// its `EGLSurface` but keeps the `EGLContext`, so a later window can be bound
// without recreating the context or the JVM. A size-only publication keeps the
// window and only updates the dimensions.

#ifndef FOGRAIN_SURFACE_SLOT_H
#define FOGRAIN_SURFACE_SLOT_H

#include <android/native_window.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FOGRAIN_SURFACE_API __attribute__((visibility("default")))

/** Kinds returned by `fograin_surface_take`. */
enum {
    /** A window (or a destroyed-surface report) is being handed over. */
    FOGRAIN_SURFACE_WINDOW = 1,
    /** Only the dimensions changed; keep the current window. */
    FOGRAIN_SURFACE_SIZE = 2,
};

/**
 * Publishes a window and its size. Takes ownership of [window] (which may be
 * NULL to report a destroyed surface).
 *
 * An unconsumed previous window is released: only the newest surface matters.
 */
FOGRAIN_SURFACE_API void fograin_surface_publish(ANativeWindow *window,
                                                 int width, int height);

/** Publishes a new size for the current window without rebinding it. */
FOGRAIN_SURFACE_API void fograin_surface_publish_size(int width, int height);

/**
 * Takes the pending update, if any.
 *
 * @param window    receives the new window for `FOGRAIN_SURFACE_WINDOW`; owned
 *                  by the caller and possibly NULL (surface destroyed).
 * @param width     new width, if known.
 * @param height    new height, if known.
 * @param generation publication counter of this update.
 * @param kind      `FOGRAIN_SURFACE_WINDOW` or `FOGRAIN_SURFACE_SIZE`.
 * @return 1 when an update was consumed.
 */
FOGRAIN_SURFACE_API int fograin_surface_take(ANativeWindow **window, int *width,
                                             int *height, uint64_t *generation,
                                             int *kind);

/** Monotonic publication counter; diagnostics only. */
FOGRAIN_SURFACE_API uint64_t fograin_surface_generation(void);

/** Releases a pending window that will never be consumed (teardown). */
FOGRAIN_SURFACE_API void fograin_surface_clear(void);

#ifdef __cplusplus
}
#endif

#endif
