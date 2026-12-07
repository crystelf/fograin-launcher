#include "metrics/metrics.h"

#include <stdatomic.h>

static atomic_uint_fast64_t g_frames = 0;

void fograin_frame_tick(void) {
    atomic_fetch_add_explicit(&g_frames, 1, memory_order_relaxed);
}

uint64_t fograin_frame_count(void) {
    return atomic_load_explicit(&g_frames, memory_order_relaxed);
}
