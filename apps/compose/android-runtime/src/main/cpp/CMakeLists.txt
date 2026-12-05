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

# ---------------------------------------------------------------------------
# Pojav backend.
#
# The Android game JVM no longer owns a bespoke GLFW/EGL hand-off. `pojavexec`
# is the PojavLauncher backend (LGPL-3.0) that runs in both VMs of the `:game`
# process: the ART side publishes the `Surface`, forwards touch/key events and
# (for Krypton/GL4ES) preloads the renderer into the global symbol scope; the
# game JVM binds `org.lwjgl.glfw.GLFW` to the `pojav*` entry points and gets a
# real EGL window surface plus the dequeue/pump input model Minecraft expects.
#
# Only the JNI class names and the lifecycle hardenings differ from upstream;
# see pojav/README.md.
# ---------------------------------------------------------------------------
set(POJAV_DIR ${CMAKE_CURRENT_SOURCE_DIR}/pojav)

add_library(pojavexec SHARED
    ${POJAV_DIR}/bigcoreaffinity.c
    ${POJAV_DIR}/egl_bridge.c
    ${POJAV_DIR}/input_bridge_v3.c
    ${POJAV_DIR}/stdio_is.c
    ${POJAV_DIR}/utils.c
    ${POJAV_DIR}/environ/environ.c
    ${POJAV_DIR}/ctxbridges/egl_loader.c
    ${POJAV_DIR}/ctxbridges/gl_bridge.c
    ${POJAV_DIR}/ctxbridges/loader_dlopen.c
    ${POJAV_DIR}/ctxbridges/osm_bridge.c
    ${POJAV_DIR}/ctxbridges/osmesa_loader.c
    ${POJAV_DIR}/ctxbridges/swap_interval_no_egl.c
    ${POJAV_DIR}/jvm_hooks/emui_iterator_fix_hook.c
    ${POJAV_DIR}/jvm_hooks/java_exec_hooks.c
    ${POJAV_DIR}/jvm_hooks/lwjgl_dlopen_hook.c
    ${POJAV_DIR}/driver_helper/nsbypass.c
)
target_include_directories(pojavexec PRIVATE ${POJAV_DIR})
target_link_libraries(pojavexec android log dl EGL GLESv2)
target_link_options(pojavexec PRIVATE
    -Wl,--no-undefined
    -Wl,-z,max-page-size=16384
)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    # Turnip loading and the linker-namespace bypass are ARM64-only; other
    # ABIs compile the stubs in nsbypass.c.
    target_compile_definitions(pojavexec PRIVATE ADRENO_POSSIBLE)
endif()

add_library(linkerhook SHARED ${POJAV_DIR}/driver_helper/hook.c)
target_link_libraries(linkerhook dl android log)
target_link_options(linkerhook PRIVATE
    -Wl,-z,global
    -Wl,-z,max-page-size=16384
)
