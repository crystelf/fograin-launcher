// Native input bridge shared by the ART side and the game JVM.
//
// `libfograin_runtime.so` owns the queue and the key/cursor state; the ART side
// (Compose overlay) enqueues events with the `fograin_input_*` setters, and the
// game JVM drains them from `glfwPollEvents` in `libglfw.so`. Both libraries
// live in the same `:game` process, so this is plain C state protected by one
// mutex: no Binder, no cross-VM JNI call.
//
// Readiness matters: the game has not installed its GLFW callbacks until its
// main loop starts, so events enqueued earlier are dropped and the key state is
// left at "released". `fograin_input_release_all` instead queues synthetic
// key-up events so a drawer that opens while W is held does not leave the
// player walking after it closes.

#ifndef FOGRAIN_INPUT_H
#define FOGRAIN_INPUT_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FOGRAIN_INPUT_API __attribute__((visibility("default")))

/** Event kinds. Keep in sync with `InputBridge.kt`. */
enum {
    FOGRAIN_INPUT_KEY = 1,
    FOGRAIN_INPUT_CHAR = 2,
    FOGRAIN_INPUT_MOUSE_BUTTON = 3,
    FOGRAIN_INPUT_CURSOR_POS = 4,
    FOGRAIN_INPUT_SCROLL = 5,
};

/** GLFW-compatible key actions. */
enum {
    FOGRAIN_INPUT_RELEASE = 0,
    FOGRAIN_INPUT_PRESS = 1,
    FOGRAIN_INPUT_REPEAT = 2,
};

typedef struct {
    int32_t type;
    /** GLFW key, mouse button, or Unicode code point, depending on `type`. */
    int32_t key;
    int32_t scancode;
    int32_t action;
    int32_t mods;
    /** Cursor position or scroll offsets. */
    double x;
    double y;
} fograin_input_event;

typedef void (*fograin_input_dispatch_fn)(const fograin_input_event *event,
                                          void *user);

// --- Game-side (libglfw) ----------------------------------------------------

/**
 * Marks the game's input system as ready (window created / first poll) or not
 * ready (shutdown). Dropping events while not ready avoids dispatching into
 * callbacks that do not exist yet.
 */
FOGRAIN_INPUT_API void fograin_input_set_ready(int ready);

FOGRAIN_INPUT_API int fograin_input_ready(void);

/** Current `GLFW_CURSOR_*` value, mirrored from `glfwSetInputMode`. */
FOGRAIN_INPUT_API int fograin_input_cursor_mode(void);

FOGRAIN_INPUT_API void fograin_input_set_cursor_mode(int mode);

FOGRAIN_INPUT_API int fograin_input_key_down(int key);

FOGRAIN_INPUT_API int fograin_input_mouse_down(int button);

FOGRAIN_INPUT_API void fograin_input_get_cursor(double *x, double *y);

/** `glfwSetCursorPos`: moves the virtual cursor without echoing a callback. */
FOGRAIN_INPUT_API void fograin_input_set_cursor(double x, double y);

/** Window size in physical pixels, used to clamp the menu cursor. */
FOGRAIN_INPUT_API void fograin_input_set_window_size(int width, int height);

/**
 * Drains queued events on the calling (game) thread.
 *
 * The mutex is released before `dispatch` runs so a callback may call back into
 * `glfwSetInputMode` / `glfwGetKey` without deadlocking. At most 256 events are
 * dispatched per call, so a burst cannot stall a frame.
 */
FOGRAIN_INPUT_API void fograin_input_drain(fograin_input_dispatch_fn dispatch,
                                           void *user);

/**
 * Queues key-up/mouse-up events for everything currently held, then clears the
 * state. Call when the overlay opens, the activity pauses or focus is lost.
 */
FOGRAIN_INPUT_API void fograin_input_release_all(void);

// --- ART side (Compose overlay) -------------------------------------------

FOGRAIN_INPUT_API void fograin_input_key(int key, int scancode, int action,
                                         int mods);

FOGRAIN_INPUT_API void fograin_input_char(unsigned int codepoint, int mods);

FOGRAIN_INPUT_API void fograin_input_mouse_button(int button, int action,
                                                  int mods);

FOGRAIN_INPUT_API void fograin_input_scroll(double x, double y);

/** Touch in cursor mode: absolute position in window pixels. */
FOGRAIN_INPUT_API void fograin_input_cursor_absolute(double x, double y);

/** Touch in look mode: relative movement; queues the new cursor position. */
FOGRAIN_INPUT_API void fograin_input_add_cursor_delta(double dx, double dy);

#ifdef __cplusplus
}
#endif

#endif
