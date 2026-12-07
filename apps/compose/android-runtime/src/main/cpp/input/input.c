#include "input/input.h"

#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

#include "log/log.h"

#define QUEUE_CAPACITY 512
#define MAX_DISPATCH_PER_DRAIN 256
#define KEY_STATE_SIZE 512
#define MOUSE_STATE_SIZE 16

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;

static fograin_input_event g_queue[QUEUE_CAPACITY];
static int g_head = 0;
static int g_count = 0;
static uint64_t g_dropped = 0;

static int g_ready = 0;
static int g_cursor_mode = 0x00034001; // GLFW_CURSOR_NORMAL
static int g_window_width = 0;
static int g_window_height = 0;
static double g_cursor_x = 0.0;
static double g_cursor_y = 0.0;
static int g_cursor_initialized = 0;

static uint8_t g_keys[KEY_STATE_SIZE];
static uint8_t g_mouse[MOUSE_STATE_SIZE];

static void log_dropped_locked(void) {
    // A full queue during a frame is plausible; logging every drop would
    // itself become the bottleneck. Report once per second.
    static time_t last_report = 0;
    time_t now = time(NULL);
    if (now != last_report) {
        last_report = now;
        fograin_log(ANDROID_LOG_WARN, "input queue full; dropped %llu events",
                    (unsigned long long)g_dropped);
    }
}

static void enqueue_locked(const fograin_input_event *event) {
    if (g_count == QUEUE_CAPACITY) {
        // Keep the newest events: a dropped key-up is a stuck control, a
        // dropped move sample is not.
        g_head = (g_head + 1) % QUEUE_CAPACITY;
        g_count--;
        g_dropped++;
        log_dropped_locked();
    }
    int tail = (g_head + g_count) % QUEUE_CAPACITY;
    g_queue[tail] = *event;
    g_count++;
}

static double clamp_cursor_x(double x) {
    if (x < 0.0) {
        return 0.0;
    }
    if (g_window_width > 0 && x > (double)(g_window_width - 1)) {
        return (double)(g_window_width - 1);
    }
    return x;
}

static double clamp_cursor_y(double y) {
    if (y < 0.0) {
        return 0.0;
    }
    if (g_window_height > 0 && y > (double)(g_window_height - 1)) {
        return (double)(g_window_height - 1);
    }
    return y;
}

static int cursor_is_captured_locked(void) {
    return g_cursor_mode == 0x00034003; // GLFW_CURSOR_DISABLED
}

static void center_cursor_locked(void) {
    g_cursor_x = g_window_width > 0 ? (double)g_window_width / 2.0 : 0.0;
    g_cursor_y = g_window_height > 0 ? (double)g_window_height / 2.0 : 0.0;
    g_cursor_initialized = 1;
}

void fograin_input_set_ready(int ready) {
    pthread_mutex_lock(&g_lock);
    int was_ready = g_ready;
    g_ready = ready != 0;
    if (g_ready && !was_ready) {
        if (!g_cursor_initialized) {
            center_cursor_locked();
        }
        fograin_log(ANDROID_LOG_INFO, "input bridge ready (%dx%d)",
                    g_window_width, g_window_height);
    } else if (!g_ready && was_ready) {
        memset(g_keys, 0, sizeof(g_keys));
        memset(g_mouse, 0, sizeof(g_mouse));
    }
    pthread_mutex_unlock(&g_lock);
}

int fograin_input_ready(void) {
    pthread_mutex_lock(&g_lock);
    int ready = g_ready;
    pthread_mutex_unlock(&g_lock);
    return ready;
}

int fograin_input_cursor_mode(void) {
    pthread_mutex_lock(&g_lock);
    int mode = g_cursor_mode;
    pthread_mutex_unlock(&g_lock);
    return mode;
}

void fograin_input_set_cursor_mode(int mode) {
    pthread_mutex_lock(&g_lock);
    int previous = g_cursor_mode;
    g_cursor_mode = mode;
    if (g_ready && previous != mode && mode != 0x00034003) {
        // Entering a menu: make the virtual cursor visible and in bounds so a
        // tap can place it immediately.
        if (!g_cursor_initialized) {
            center_cursor_locked();
        } else {
            g_cursor_x = clamp_cursor_x(g_cursor_x);
            g_cursor_y = clamp_cursor_y(g_cursor_y);
        }
        fograin_input_event event = {0};
        event.type = FOGRAIN_INPUT_CURSOR_POS;
        event.x = g_cursor_x;
        event.y = g_cursor_y;
        enqueue_locked(&event);
    }
    pthread_mutex_unlock(&g_lock);
}

int fograin_input_key_down(int key) {
    if (key < 0 || key >= KEY_STATE_SIZE) {
        return 0;
    }
    pthread_mutex_lock(&g_lock);
    int down = g_keys[key] != 0;
    pthread_mutex_unlock(&g_lock);
    return down;
}

int fograin_input_mouse_down(int button) {
    if (button < 0 || button >= MOUSE_STATE_SIZE) {
        return 0;
    }
    pthread_mutex_lock(&g_lock);
    int down = g_mouse[button] != 0;
    pthread_mutex_unlock(&g_lock);
    return down;
}

void fograin_input_get_cursor(double *x, double *y) {
    pthread_mutex_lock(&g_lock);
    if (x != NULL) {
        *x = g_cursor_x;
    }
    if (y != NULL) {
        *y = g_cursor_y;
    }
    pthread_mutex_unlock(&g_lock);
}

void fograin_input_set_cursor(double x, double y) {
    pthread_mutex_lock(&g_lock);
    g_cursor_initialized = 1;
    int captured = cursor_is_captured_locked();
    g_cursor_x = captured ? x : clamp_cursor_x(x);
    g_cursor_y = captured ? y : clamp_cursor_y(y);
    pthread_mutex_unlock(&g_lock);
}

void fograin_input_set_window_size(int width, int height) {
    if (width <= 0 || height <= 0) {
        return;
    }
    pthread_mutex_lock(&g_lock);
    g_window_width = width;
    g_window_height = height;
    if (!g_cursor_initialized) {
        center_cursor_locked();
    } else if (!cursor_is_captured_locked()) {
        g_cursor_x = clamp_cursor_x(g_cursor_x);
        g_cursor_y = clamp_cursor_y(g_cursor_y);
    }
    pthread_mutex_unlock(&g_lock);
}

void fograin_input_drain(fograin_input_dispatch_fn dispatch, void *user) {
    if (dispatch == NULL) {
        return;
    }
    int dispatched = 0;
    while (dispatched < MAX_DISPATCH_PER_DRAIN) {
        fograin_input_event batch[32];
        int count = 0;
        pthread_mutex_lock(&g_lock);
        while (g_count > 0 && count < 32) {
            batch[count++] = g_queue[g_head];
            g_head = (g_head + 1) % QUEUE_CAPACITY;
            g_count--;
        }
        pthread_mutex_unlock(&g_lock);
        if (count == 0) {
            break;
        }
        for (int index = 0; index < count; index++) {
            dispatch(&batch[index], user);
            dispatched++;
        }
    }
}

void fograin_input_release_all(void) {
    pthread_mutex_lock(&g_lock);
    if (g_ready) {
        for (int key = 0; key < KEY_STATE_SIZE; key++) {
            if (g_keys[key] != 0) {
                fograin_input_event event = {0};
                event.type = FOGRAIN_INPUT_KEY;
                event.key = key;
                event.action = FOGRAIN_INPUT_RELEASE;
                enqueue_locked(&event);
            }
        }
        for (int button = 0; button < MOUSE_STATE_SIZE; button++) {
            if (g_mouse[button] != 0) {
                fograin_input_event event = {0};
                event.type = FOGRAIN_INPUT_MOUSE_BUTTON;
                event.key = button;
                event.action = FOGRAIN_INPUT_RELEASE;
                enqueue_locked(&event);
            }
        }
    }
    memset(g_keys, 0, sizeof(g_keys));
    memset(g_mouse, 0, sizeof(g_mouse));
    pthread_mutex_unlock(&g_lock);
}

void fograin_input_key(int key, int scancode, int action, int mods) {
    if (key < 0 || key >= KEY_STATE_SIZE) {
        return;
    }
    pthread_mutex_lock(&g_lock);
    if (!g_ready) {
        pthread_mutex_unlock(&g_lock);
        return;
    }
    if (action == FOGRAIN_INPUT_PRESS) {
        g_keys[key] = 1;
    } else if (action == FOGRAIN_INPUT_RELEASE) {
        g_keys[key] = 0;
    }
    fograin_input_event event = {0};
    event.type = FOGRAIN_INPUT_KEY;
    event.key = key;
    event.scancode = scancode;
    event.action = action;
    event.mods = mods;
    enqueue_locked(&event);
    pthread_mutex_unlock(&g_lock);
}

void fograin_input_char(unsigned int codepoint, int mods) {
    if (codepoint == 0 || codepoint > 0x10FFFF) {
        return;
    }
    pthread_mutex_lock(&g_lock);
    if (!g_ready) {
        pthread_mutex_unlock(&g_lock);
        return;
    }
    fograin_input_event event = {0};
    event.type = FOGRAIN_INPUT_CHAR;
    event.key = (int32_t)codepoint;
    event.mods = mods;
    enqueue_locked(&event);
    pthread_mutex_unlock(&g_lock);
}

void fograin_input_mouse_button(int button, int action, int mods) {
    if (button < 0 || button >= MOUSE_STATE_SIZE) {
        return;
    }
    pthread_mutex_lock(&g_lock);
    if (!g_ready) {
        pthread_mutex_unlock(&g_lock);
        return;
    }
    if (action == FOGRAIN_INPUT_PRESS) {
        g_mouse[button] = 1;
    } else if (action == FOGRAIN_INPUT_RELEASE) {
        g_mouse[button] = 0;
    }
    fograin_input_event event = {0};
    event.type = FOGRAIN_INPUT_MOUSE_BUTTON;
    event.key = button;
    event.action = action;
    event.mods = mods;
    enqueue_locked(&event);
    pthread_mutex_unlock(&g_lock);
}

void fograin_input_scroll(double x, double y) {
    if (x == 0.0 && y == 0.0) {
        return;
    }
    pthread_mutex_lock(&g_lock);
    if (!g_ready) {
        pthread_mutex_unlock(&g_lock);
        return;
    }
    fograin_input_event event = {0};
    event.type = FOGRAIN_INPUT_SCROLL;
    event.x = x;
    event.y = y;
    enqueue_locked(&event);
    pthread_mutex_unlock(&g_lock);
}

void fograin_input_cursor_absolute(double x, double y) {
    pthread_mutex_lock(&g_lock);
    if (!g_ready) {
        pthread_mutex_unlock(&g_lock);
        return;
    }
    g_cursor_initialized = 1;
    int captured = cursor_is_captured_locked();
    g_cursor_x = captured ? x : clamp_cursor_x(x);
    g_cursor_y = captured ? y : clamp_cursor_y(y);
    fograin_input_event event = {0};
    event.type = FOGRAIN_INPUT_CURSOR_POS;
    event.x = g_cursor_x;
    event.y = g_cursor_y;
    enqueue_locked(&event);
    pthread_mutex_unlock(&g_lock);
}

void fograin_input_add_cursor_delta(double dx, double dy) {
    if (dx == 0.0 && dy == 0.0) {
        return;
    }
    pthread_mutex_lock(&g_lock);
    if (!g_ready) {
        pthread_mutex_unlock(&g_lock);
        return;
    }
    g_cursor_initialized = 1;
    if (!cursor_is_captured_locked()) {
        g_cursor_x = clamp_cursor_x(g_cursor_x + dx);
        g_cursor_y = clamp_cursor_y(g_cursor_y + dy);
    } else {
        // Look mode keeps accumulating: Minecraft derives the view direction
        // from the delta between consecutive callback positions.
        g_cursor_x += dx;
        g_cursor_y += dy;
    }
    fograin_input_event event = {0};
    event.type = FOGRAIN_INPUT_CURSOR_POS;
    event.x = g_cursor_x;
    event.y = g_cursor_y;
    enqueue_locked(&event);
    pthread_mutex_unlock(&g_lock);
}
