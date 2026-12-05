# Android game runtime: the native half of the embedded JVM.
#
# The Rust core only produces a launch plan; this library is what actually
# boots an Android OpenJDK inside the `:game` process and gives it an
# EGL/GLES surface. It links only platform libraries, never `:shared`, so the
# desktop dependency graph stays free of Android code.
cmake_minimum_required(VERSION 3.22.1)

project(fograin_runtime LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# `-fvisibility=hidden` comes from the Gradle cppFlags; keep the warning set
# explicit so a new bridge does not add dead code silently.
add_compile_options(-Wall -Wextra -Wno-unused-parameter)

add_library(fograin_runtime SHARED
    graphics/egl_bridge.c
    graphics/graphics_bridge.c
    graphics/surface_slot.c
    input/input.c
    input/input_bridge.c
    jvm/jvm_launcher.c
    log/log.c
    metrics/metrics.c
    runtime.c
)

target_include_directories(fograin_runtime PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
)

target_link_libraries(fograin_runtime
    android
    log
    dl
    EGL
    GLESv2
)

# Android 15 devices may boot with 16 KB pages. Every loadable segment must be
# aligned accordingly or the loader refuses the library at startup. NDK r28
# makes this the default; r27 (the pinned version) needs the flag.
target_link_options(fograin_runtime PRIVATE
    -Wl,--no-undefined
    -Wl,-z,max-page-size=16384
)

# ---------------------------------------------------------------------------
# LWJGL Android GLFW backend.
#
# LWJGL's Java `GLFW` class resolves these exported C symbols. The window is
# a logical window backed by the `ANativeWindow` handed over by `GameActivity`.
# Input callbacks are drained from the runtime's queue on the game thread.
# Upstream has no Android GLFW backend, so this small shim covers the entry
# points 1.20.1 and the launcher use.
# ---------------------------------------------------------------------------
add_library(glfw SHARED
    lwjgl/glfw.c
    log/log.c
)
target_include_directories(glfw PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
# The input queue lives in `fograin_runtime` (loaded by ART). `libglfw` is
# loaded by the game JVM from the same APK lib directory, so the DT_NEEDED
# entry resolves in the app's linker namespace. Keeping one owner avoids two
# queues with divergent key state.
target_link_libraries(glfw fograin_runtime EGL GLESv2 dl log android)
set_target_properties(glfw PROPERTIES
    OUTPUT_NAME glfw
    C_VISIBILITY_PRESET default
)
target_link_options(glfw PRIVATE
    -Wl,--no-undefined
    -Wl,-z,max-page-size=16384
)

# Mesa/Zink exposes desktop GL through EGL. LWJGL still expects a GLX-style
# `glXGetProcAddress`, so this tiny library forwards the lookup to EGL. It is
# only referenced by the Zink launch plan.
add_library(fograin_glshim SHARED
    graphics/glshim.c
)
target_link_libraries(fograin_glshim dl log)
target_link_options(fograin_glshim PRIVATE
    -Wl,--no-undefined
    -Wl,-z,max-page-size=16384
)
