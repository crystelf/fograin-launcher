# `:android-runtime`

Android-only game runtime. It boots an Android OpenJDK inside the `:game`
process and gives it an EGL/GLES surface; the launcher UI and the Rust core
never link against it.

```text
:desktop          -> :shared
:android          -> :shared, :android-runtime
:android-runtime  -> (platform libraries only)
:shared           -> (no Android runtime)
```

## Responsibilities

- Load the runtime pack's `libjvm.so` and create the JVM on a dedicated thread
  (`JNI_CreateJavaVM`; `JLI_Launch` is opt-in with `FOGRAIN_USE_JLI=1`).
- Create and maintain the `EGLSurface` backed by the game `TextureView`.
- Expose the GL vendor/renderer/version strings and the renderer used for the
  session (GL4ES is the only one exposed in 0.2.0).
- Redirect the game's `stdout`/`stderr` into the session log.
- Own the native input queue, its key/mouse/cursor state and the frame counter
  consumed by the in-game HUD.

It must not contain Compose screens, instance/download/account logic or the
Rust core; those live in `:shared` and `:android`.

## M2 graphics stack

The runtime ships three cooperating pieces:

| Piece | Source | Notes |
| --- | --- | --- |
| `libfograin_runtime.so` | this module | JVM boot, JRE preload, Surface handoff, splash EGL |
| `libglfw.so` | `src/main/cpp/lwjgl/glfw.c` | GLFW 3.3/3.4 C API over EGL, including the `ANativeWindow` path used by `GameActivity` |
| `libgl4es.so` | `scripts/build-gl4es-android.sh` | GL4ES 1.1.6 + the Fograin Minecraft/GLSL patch in `scripts/patches/` |

The game JVM's LWJGL is the **FCL/Pojav Android build** (`liblwjgl*.so`,
`libopenal.so`); the Java side stays stock LWJGL 3.3.3 with FCL's
`GLCapabilities` class and a no-op `PojavRendererInit`. This is the fastest
path to a real title screen and is explicitly based on FCL's Android LWJGL
packaging:

- upstream FCL: <https://github.com/FCL-Team/FoldCraftLauncher>
- LWJGL fork / prebuilt natives: <https://github.com/FCL-Team/LWJGL-Pojav>

Nothing from FCL is copied into `shared` or `crates`; the binaries are fetched
by a pinned script, and the runtime code is our own GLFW/EGL implementation.
The GL4ES patch is ours (see the comments in the patch).

`GameActivity` hands its `Surface` to the GLFW shim as an `ANativeWindow*`
through `GraphicsBridge.acquireWindow`; `libglfw` creates the EGL window
surface and makes it current on the render thread. The JVM's game arguments
are forwarded by the `JNI_CreateJavaVM` fallback (required by Minecraft's
`joptsimple` parser).

On Android 15 the manifest sets `android:allowNativeHeapPointerTagging="false"`.
The embedded OpenJDK predates Android's tagged heap pointers; without this the
VM's `free()` aborts with "Pointer tag ... was truncated" (the same setting
FCL uses).

## M3 input bridge

Input crosses three layers without a Binder hop:

```text
Compose overlay (:game process)
  -> InputBridge JNI in libfograin_runtime
  -> fixed-size native queue + key/mouse/cursor state
  -> glfwPollEvents in libglfw (game JVM thread)
  -> LWJGL libffi callbacks -> Minecraft
```

`libfograin_runtime` is loaded by ART; `libglfw` links to it and is loaded by
the game JVM, so both see the same queue. The queue drops events until the game
has called `glfwPollEvents` once (its callbacks are installed by then), and
`releaseAll` queues synthetic key-up/mouse-up events so opening a drawer or
pausing cannot leave a control stuck.

The GLFW shim also fires the window-size, framebuffer-size and focus callbacks
once when the game registers them. Android has no window manager resize step:
the surface is already 2400x1080, but Minecraft seeds its GUI width from the
config and only updates it from the callback. Without that notification mouse
clicks are transformed against 854x480 and land off-screen.

`libglfw` reports frames through `fograin_frame_tick`; `InputBridge.frameCount`
feeds the FPS pill. The in-game Compose UI (controls, drawers, chat, log,
editor later) lives in `:android`, not here.

## Build

```bash
./scripts/fetch-android-runtime-deps.sh --abi arm64-v8a   # JRE + renderers + LWJGL
./scripts/build-android-runtime.sh --abi arm64-v8a        # CMake / JNI libraries
```

`fetch-android-runtime-deps.sh` packages the Android OpenJDK 21 as
`assets/runtime/jre21.zip` (~41 MB) and removes any other `jre*.zip` left from
older builds. `BundledRuntime` extracts Java 21 into the app's private
`filesDir/runtimes/jre21` on first launch and passes that path to
`launch.plan` as `javaHome`, so a normal install does not need a runtime pack
download. The zip is generated, not committed; Gradle refuses to build an
installable APK without it (or with an extra JRE), except for
`-Pfograin.slim=true` emulator builds.

Java 17 is deliberately not bundled. When a version requires it,
`launch.plan` ensures the exact runtime is installed first; the core downloads
the pack from the release index through the ghproxy mirror in mainland China
(official first elsewhere, via the `mirrors.toml` GitHub rule), then falls back
to the bundled Java 21 if the download fails or automatic downloads are
disabled.

`build-android-runtime.sh` drives Gradle/CMake with the pinned NDK
`27.2.12479018` and checks that every loadable segment is 16 KB aligned
(Android 15 devices may boot with 16 KB pages).

The Android OpenJDK is bundled in the APK. A slim development build without
the JRE asset can still use the runtime-pack index (`[java] android_index_url`)
or a pack staged under `<data root>/runtimes/<id>/`; the smoke tests skip when
a component is missing.

### Verification

- `GlSmokeTest`: embedded JVM, GLFW/EGL, GL4ES clear and FBO.
- `MinecraftSmokeTest`: starts `GameActivity` with a 1.20.1 plan and asserts
  that the render thread reaches the title screen; writes `m2-title.png`.
- `VMLauncherSmokeTest`: embedded JVM hello-world.

On the API 35 arm64 emulator, 1.20.1 vanilla reaches the Minecraft title
screen through GL4ES with this stack, both from `MinecraftSmokeTest` and from
the real launcher UI ("Play" → `GameActivity`).

## Known gaps

- The native surface slot rebuilds the `EGLSurface` while keeping the
  `EGLContext`, so rotation and split-screen no longer restart the JVM.
- The control editor, gamepad and gyroscope mapping are M4/M5; M3 ships the
  default layout and the touch/mouse/keyboard path.
- 0.2.0 fixes the renderer to GL4ES. Krypton (NG-GL4ES) and Zink with Turnip
  remain packaged but are hidden until they pass device validation; the
  environment mapping stays in `fg-game::launch` for their return.
- GL4ES 1.1.6 needs the shader patch for Minecraft 1.20's GLSL 150 shaders;
  the Minecraft jar itself is never modified.
- JRE 21 is bundled (`assets/runtime/jre21.zip`); JRE 17 is not, and is
  downloaded on demand (ghproxy-mirrored) for versions that require it.
- Forge/NeoForge installers run through `libfograin_java.so`, a standalone
  `java`-compatible launcher in the APK native directory.
- OpenAL is the FCL `libopenal.so`; sound initialization works on the emulator.

## Licenses

OpenJDK, LWJGL, GL4ES, ANGLE, Mesa and OpenAL Soft are separate works under
their own licenses. The fetch scripts record each component's version, source
and license, and the launcher ships their `NOTICE`/`LICENSE` files. Nothing is
copied into `shared` or `crates`.
