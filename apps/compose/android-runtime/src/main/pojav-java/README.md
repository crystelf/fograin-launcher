# Pojav game-side Java bridge

Sources compiled into `fograin-pojav-glfw.jar`, which is placed on the game
classpath before `lwjgl-glfw` so Pojav's `org.lwjgl.glfw.GLFW` shadows LWJGL's
desktop binding.

| Path | Origin | License |
| --- | --- | --- |
| `org/lwjgl/glfw/*`, `org/lwjgl/opengl/PojavRendererInit.java` | PojavLauncherTeam/PojavLauncher (`jre_lwjgl3glfw`) | LGPL-3.0; `GLFW.java` is derived from LWJGL (BSD-3-Clause) |
| `android/util/*` | AOSP `android.util` collection classes | Apache-2.0 |

Only the JNI class names and the `PojavRendererInit` renderer matching were
adapted; see `../cpp/pojav/README.md`. Nothing here is copied from `temp/`.

The companion native library is `libpojavexec.so` (see `../cpp/pojav`).
