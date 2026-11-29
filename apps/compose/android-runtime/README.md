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

- Load `libjli.so` / `libjvm.so` from the installed runtime pack and call
  `JLI_Launch` on a dedicated thread.
- Create and maintain the `EGLSurface` backed by the game `TextureView`.
- Expose renderer selection (GL4ES by default, ANGLE/Zink/VirGL when the
  matching libraries are installed) and GL vendor/renderer/version strings.
- Redirect the game's `stdout`/`stderr` into `logs/latest.log`.
- Own the native input queue (M3).

It must not contain Compose screens, instance/download/account logic or the
Rust core; those live in `:shared` and `:android`.

## Build

```bash
./scripts/build-android-runtime.sh                 # both ABIs, release
./scripts/build-android-runtime.sh --debug         # faster, larger
./scripts/build-android-runtime.sh --abi arm64-v8a # one ABI
```

The script drives Gradle/CMake with the pinned NDK `27.2.12479018` and checks
that every loadable segment is 16 KB aligned (Android 15 devices may boot with
16 KB pages).

## Third-party assets

No binary runtime is committed. A working game session needs an Android
OpenJDK pack, an Android LWJGL build and a renderer translation library
(GL4ES/ANGLE/Zink). They are supplied by the runtime-pack index configured in
`launcher.toml` (`[java] android_index_url`) and by
`scripts/fetch-android-runtime-deps.sh`; both are version- and hash-pinned so a
release can be rebuilt from source. The app reports a specific error when a
component is missing instead of crashing at startup.

## Licenses

OpenJDK, LWJGL, GL4ES, ANGLE, Mesa and OpenAL Soft are separate works under
their own licenses. The fetch script records each component's version, source
and license, and the launcher ships their `NOTICE`/`LICENSE` files. Nothing is
copied into `shared` or `crates`.
