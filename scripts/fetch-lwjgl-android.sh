#!/usr/bin/env bash
# Stages the LWJGL 3.3.3 Android runtime used by the game JVM.
#
# Reusing the prebuilt FCL/Pojav LWJGL natives is the fastest path for M2 and
# is the one FCL itself ships. The Java API jars stay stock LWJGL 3.3.3; only
# `GLCapabilities` is taken from FCL's build (it tolerates GL4ES' extension
# strings) and a tiny `PojavRendererInit` no-op is added for that class.
#
# Nothing here is committed: jars go into the `android-runtime` assets (ignored
# by Git) and native libraries into `src/main/jniLibs` (ignored by Git).
#
# Usage:
#   ./scripts/fetch-lwjgl-android.sh                 # arm64-v8a
#   ./scripts/fetch-lwjgl-android.sh --abi x86_64    # FCL_SHA_X86_64 required
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS="$ROOT/apps/compose/android-runtime/libs/lwjgl"
JNI_LIBS="$ROOT/apps/compose/android-runtime/src/main/jniLibs"
ASSETS="$ROOT/apps/compose/android-runtime/src/main/assets/runtime/game-classpath"
FCL_VERSION="1.3.4.9"
FCL_SHA_ARM64="355455551ef37679b17e3f7b160191f7d0ee9cc1398c892d7790e7b5a6b331e6"
LWJGL_VERSION="3.3.3"
PROXY="${FCL_PROXY:-https://gh-proxy.com/https://github.com}"
ABI="arm64-v8a"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --abi) ABI="${2:?--abi requires a value}"; shift 2 ;;
    -h|--help) sed -n '2,17p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done
case "$ABI" in
  arm64-v8a) SHA="$FCL_SHA_ARM64" ;;
  x86_64) SHA="${FCL_SHA_X86_64:-}" ;;
  *) echo "unsupported ABI: $ABI" >&2; exit 2 ;;
esac
[[ -n "$SHA" ]] || { echo "FCL_SHA_X86_64 must be set for x86_64" >&2; exit 1; }

command -v curl >/dev/null || { echo "curl is required" >&2; exit 1; }
command -v unzip >/dev/null || { echo "unzip is required" >&2; exit 1; }
command -v javac >/dev/null || { echo "JDK 17+ (javac) is required" >&2; exit 1; }
command -v jar >/dev/null || { echo "JDK 17+ (jar) is required" >&2; exit 1; }

mkdir -p "$LIBS" "$JNI_LIBS/$ABI" "$ASSETS"
APK="$LIBS/FCL-$FCL_VERSION-$ABI.apk"
sha256_file() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

if [[ ! -f "$APK" ]]; then
  echo "==> downloading FCL $FCL_VERSION ($ABI)"
  curl -fL --retry 3 -o "$APK.part" \
    "$PROXY/FCL-Team/FoldCraftLauncher/releases/download/$FCL_VERSION/FCL-release-$FCL_VERSION-$ABI.apk"
  mv "$APK.part" "$APK"
fi
actual="$(sha256_file "$APK")"
[[ "$actual" == "$SHA" ]] || { echo "FCL APK SHA-256 mismatch: $actual" >&2; exit 1; }

echo "==> extracting LWJGL natives"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
unzip -o -q "$APK" \
  "assets/app_runtime/lwjgl/$LWJGL_VERSION/natives/$ABI/liblwjgl.so" \
  "assets/app_runtime/lwjgl/$LWJGL_VERSION/natives/$ABI/liblwjgl_opengl.so" \
  "assets/app_runtime/lwjgl/$LWJGL_VERSION/natives/$ABI/liblwjgl_stb.so" \
  "lib/$ABI/libopenal.so" -d "$tmp"
cp "$tmp/assets/app_runtime/lwjgl/$LWJGL_VERSION/natives/$ABI/"*.so "$JNI_LIBS/$ABI/"
cp "$tmp/lib/$ABI/libopenal.so" "$JNI_LIBS/$ABI/"

echo "==> downloading stock LWJGL $LWJGL_VERSION jars"
mkdir -p "$LIBS/jars"
for module in lwjgl lwjgl-opengl lwjgl-glfw lwjgl-stb lwjgl-openal; do
  jar_name="$module-$LWJGL_VERSION.jar"
  if [[ ! -f "$LIBS/jars/$jar_name" ]]; then
    curl -fsSL --retry 3 -o "$LIBS/jars/$jar_name" \
      "https://repo1.maven.org/maven2/org/lwjgl/$module/$LWJGL_VERSION/$jar_name"
  fi
done

echo "==> patching GLCapabilities for GL4ES"
unzip -o -q "$APK" \
  "assets/app_runtime/lwjgl/$LWJGL_VERSION/lwjgl-$LWJGL_VERSION-merged-modules.jar" -d "$tmp"
merged="$tmp/assets/app_runtime/lwjgl/$LWJGL_VERSION/lwjgl-$LWJGL_VERSION-merged-modules.jar"
mkdir -p "$tmp/caps/org/lwjgl/opengl"
unzip -o -q "$merged" org/lwjgl/opengl/GLCapabilities.class -d "$tmp/caps"
jar uf "$LIBS/jars/lwjgl-opengl-$LWJGL_VERSION.jar" \
  -C "$tmp/caps" org/lwjgl/opengl/GLCapabilities.class

echo "==> building the Pojav GLFW bridge"
# Pojav replaces LWJGL's `GLFW` class with a Java implementation whose native
# half is `libpojavexec.so`. The jar must sort before `lwjgl-glfw` on the game
# classpath so its `GLFW` wins; `fograin-pojav-glfw.jar` does.
ANDROID_JAR="$(ls -d "$ANDROID_HOME"/platforms/android-* 2>/dev/null | sort -V | tail -1)/android.jar"
[[ -f "$ANDROID_JAR" ]] || { echo "android.jar not found under $ANDROID_HOME/platforms" >&2; exit 1; }
POJAV_SRC="$ROOT/apps/compose/android-runtime/src/main/pojav-java"
POJAV_CLASSES="$tmp/pojav-classes"
mkdir -p "$POJAV_CLASSES"
mapfile_sources=()
while IFS= read -r source; do mapfile_sources+=("$source"); done < <(find "$POJAV_SRC" -name '*.java')
javac --release 17 \
  -cp "$ANDROID_JAR:$LIBS/jars/lwjgl-$LWJGL_VERSION.jar:$LIBS/jars/lwjgl-glfw-$LWJGL_VERSION.jar:$LIBS/jars/lwjgl-opengl-$LWJGL_VERSION.jar" \
  -d "$POJAV_CLASSES" "${mapfile_sources[@]}"
jar cf "$LIBS/jars/fograin-pojav-glfw.jar" -C "$POJAV_CLASSES" .
rm -f "$ASSETS/fograin-lwjgl-bridge.jar"

echo "==> building the Pojav framebuffer probe"
PROBE_CLASSES="$tmp/probe-classes"
mkdir -p "$PROBE_CLASSES"
javac --release 17 \
  -cp "$LIBS/jars/fograin-pojav-glfw.jar:$LIBS/jars/lwjgl-$LWJGL_VERSION.jar:$LIBS/jars/lwjgl-opengl-$LWJGL_VERSION.jar:$LIBS/jars/lwjgl-glfw-$LWJGL_VERSION.jar" \
  -d "$PROBE_CLASSES" "$ROOT/apps/compose/android-runtime/src/main/pojav-probe/PojavProbe.java"
jar cf "$LIBS/jars/pojav-probe.jar" -C "$PROBE_CLASSES" .
# The test APK picks the probe up from androidTest/assets; a fresh checkout
# has no empty directory, so create it before the copy.
mkdir -p "$ROOT/apps/compose/android/src/androidTest/assets"
cp "$LIBS/jars/pojav-probe.jar" "$ROOT/apps/compose/android/src/androidTest/assets/"

echo "==> staging game classpath"
cp "$LIBS/jars/lwjgl-"*.jar "$LIBS/jars/fograin-pojav-glfw.jar" "$ASSETS/"
mkdir -p "$ASSETS/../licenses"
unzip -p "$APK" assets/licenses/lwjgl_license.txt > "$ASSETS/../licenses/lwjgl.txt" 2>/dev/null || true

echo "Done: $ABI natives in $JNI_LIBS/$ABI, jars in $ASSETS"
