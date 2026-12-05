# Pojav backend

Native half of the Android game runtime, vendored from
[PojavLauncherTeam/PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher)
(`v3_openjdk`, 2025-09-24 snapshot) and licensed under LGPL-3.0; see
`LICENSE-LGPL-3.0.txt`. The Java `GLFW`/`CallbackBridge` classes that pair with
this library live in `apps/compose/android-runtime/src/main/pojav-java`.

Fograin uses this instead of its former `libglfw` + `libfograin_runtime`
graphics path. The renderer wrappers (Krypton, GL4ES, Mesa/Zink) are upstream
projects; nothing here is copied from `temp/`.

Changes against upstream:

- JNI entry points for the surface lifecycle and input registration target
  `com.fograin.launcher.game.PojavBridge` instead of Pojav's
  `JREUtils`/`CallbackBridge` Android classes.
- `setupBridgeWindow` releases a previous `ANativeWindow` and ignores a null
  surface, so `TextureView` recreation cannot pin a dead buffer queue.
- Added `preloadRenderer` (global `dlopen`, the step PojavLauncher performs
  before creating the JVM) and read-only `isInputReady`/`isGrabbing`/frame
  counter entry points for the Compose overlay.
- `native_hooks/` (bytehook exit/chmod hooks) is omitted: Fograin controls its
  own process lifecycle and does not ship bytehook.
