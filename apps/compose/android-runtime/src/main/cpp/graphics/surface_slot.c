#include "graphics/surface_slot.h"

#include <pthread.h>

#include "log/log.h"

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static ANativeWindow *g_pending_window = NULL;
static int g_pending_width = 0;
static int g_pending_height = 0;
static int g_pending_kind = 0;
static uint64_t g_generation = 0;

void fograin_surface_publish(ANativeWindow *window, int width, int height) {
    pthread_mutex_lock(&g_lock);
    if (g_pending_kind == FOGRAIN_SURFACE_WINDOW && g_pending_window != NULL) {
        // The game did not consume the previous surface before a new one
        // arrived; it can never be used again.
        ANativeWindow_release(g_pending_window);
    }
    g_pending_window = window;
    g_pending_width = width > 0 ? width : 0;
    g_pending_height = height > 0 ? height : 0;
    g_pending_kind = FOGRAIN_SURFACE_WINDOW;
    g_generation++;
    uint64_t generation = g_generation;
    pthread_mutex_unlock(&g_lock);
    fograin_log(ANDROID_LOG_INFO, "surface publish #%llu window=%p %dx%d",
                (unsigned long long)generation, (void *)window, width, height);
}

void fograin_surface_publish_size(int width, int height) {
    if (width <= 0 || height <= 0) {
        return;
    }
    pthread_mutex_lock(&g_lock);
    g_pending_width = width;
    g_pending_height = height;
    if (g_pending_kind != FOGRAIN_SURFACE_WINDOW) {
        // A pending window keeps its kind; its dimensions are just newer.
        g_pending_window = NULL;
        g_pending_kind = FOGRAIN_SURFACE_SIZE;
        g_generation++;
    }
    uint64_t generation = g_generation;
    pthread_mutex_unlock(&g_lock);
    fograin_log(ANDROID_LOG_INFO, "surface size #%llu %dx%d",
                (unsigned long long)generation, width, height);
}

int fograin_surface_take(ANativeWindow **window, int *width, int *height,
                         uint64_t *generation, int *kind) {
    pthread_mutex_lock(&g_lock);
    if (g_pending_kind == 0) {
        pthread_mutex_unlock(&g_lock);
        return 0;
    }
    if (window != NULL) {
        *window = g_pending_window;
    } else if (g_pending_window != NULL) {
        // The caller cannot own the window: release it instead of leaking.
        ANativeWindow_release(g_pending_window);
    }
    if (width != NULL) {
        *width = g_pending_width;
    }
    if (height != NULL) {
        *height = g_pending_height;
    }
    if (generation != NULL) {
        *generation = g_generation;
    }
    if (kind != NULL) {
        *kind = g_pending_kind;
    }
    g_pending_window = NULL;
    g_pending_kind = 0;
    pthread_mutex_unlock(&g_lock);
    return 1;
}

uint64_t fograin_surface_generation(void) {
    pthread_mutex_lock(&g_lock);
    uint64_t generation = g_generation;
    pthread_mutex_unlock(&g_lock);
    return generation;
}

void fograin_surface_clear(void) {
    pthread_mutex_lock(&g_lock);
    if (g_pending_kind == FOGRAIN_SURFACE_WINDOW && g_pending_window != NULL) {
        ANativeWindow_release(g_pending_window);
    }
    g_pending_window = NULL;
    g_pending_kind = 0;
    pthread_mutex_unlock(&g_lock);
}
