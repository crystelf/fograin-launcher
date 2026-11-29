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
    jvm/jvm_launcher.c
    log/log.c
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
