// Cross-JVM frame counter for the in-game HUD.
//
// `glfwSwapBuffers` runs in the game JVM; the Compose HUD polls the counter
// through JNI from ART. Both libraries are loaded in the same `:game` process,
// so one relaxed atomic is enough and costs nothing per frame.

#ifndef FOGRAIN_METRICS_H
#define FOGRAIN_METRICS_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FOGRAIN_METRICS_API __attribute__((visibility("default")))

FOGRAIN_METRICS_API void fograin_frame_tick(void);

/** Monotonic count of presented frames since process start. */
FOGRAIN_METRICS_API uint64_t fograin_frame_count(void);

#ifdef __cplusplus
}
#endif

#endif
