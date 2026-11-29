#!/usr/bin/env bash
# Fetches or builds the third-party Android runtime components.
#
# Nothing here is committed: the Android OpenJDK pack, the LWJGL Android
# build and the GL4ES translation library are separate works under their own
# licenses and are shipped as binaries (see apps/compose/android-runtime/README.md).
#
#   ./scripts/fetch-android-runtime-deps.sh              # build GL4ES
#   ./scripts/fetch-android-runtime-deps.sh --abi arm64-v8a
#   GL4ES_COMMIT=<sha> ./scripts/fetch-android-runtime-deps.sh
#
# GL4ES is MIT-licensed and built from the pinned upstream tag with the same
# NDK Gradle uses. The LWJGL Android GLFW/OpenGL stubs are not published by
# upstream, so the script verifies that a build is present and explains where
# to put it; it never downloads a random binary.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS="$ROOT/apps/compose/android-runtime/libs"
SRC="$LIBS/gl4es-src"
JNI_LIBS="$ROOT/apps/compose/android-runtime/src/main/jniLibs"
GL4ES_TAG="${GL4ES_TAG:-v1.1.6}"
GL4ES_COMMIT="${GL4ES_COMMIT:-}"
NDK_VERSION="27.2.12479018"
API_LEVEL="${ANDROID_API_LEVEL:-26}"
ABIS=()
JOBS="$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 4)"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --abi)
      ABIS+=("${2:?--abi requires a value}")
      shift 2
      ;;
    -h|--help)
      sed -n '2,18p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    *)
      echo "unknown argument: $1" >&2
      exit 2
      ;;
  esac
done

if [[ ${#ABIS[@]} -eq 0 ]]; then
  ABIS=("arm64-v8a" "x86_64")
fi

sdk_root() {
  if [[ -n "${ANDROID_HOME:-}" ]]; then
    printf '%s\n' "$ANDROID_HOME"
  elif [[ -n "${ANDROID_SDK_ROOT:-}" ]]; then
    printf '%s\n' "$ANDROID_SDK_ROOT"
  elif [[ -f "$ROOT/apps/compose/local.properties" ]]; then
    sed -n 's/^sdk\.dir=//p' "$ROOT/apps/compose/local.properties" | tail -1
  else
    printf '%s\n' "$HOME/Library/Android/sdk"
  fi
}

SDK="$(sdk_root)"
NDK="$SDK/ndk/$NDK_VERSION"
NDK_BUILD="$NDK/ndk-build"
if [[ ! -x "$NDK_BUILD" ]]; then
  echo "Android NDK $NDK_VERSION not found at $NDK" >&2
  echo "install it with: sdkmanager \"ndk;$NDK_VERSION\"" >&2
  exit 1
fi

command -v git >/dev/null 2>&1 || {
  echo "git is required to fetch GL4ES" >&2
  exit 1
}

mkdir -p "$LIBS" "$JNI_LIBS"

# A shallow clone of the pinned tag keeps the checkout small; a full fetch is
# only needed when the tag moved or a commit is pinned.
if [[ -d "$SRC/.git" ]]; then
  echo "==> updating GL4ES ($GL4ES_TAG)"
  git -C "$SRC" fetch --tags --force --depth 1 origin "refs/tags/$GL4ES_TAG:refs/tags/$GL4ES_TAG"
  git -C "$SRC" checkout --quiet "$GL4ES_TAG"
else
  echo "==> cloning GL4ES ($GL4ES_TAG)"
  git clone --quiet --depth 1 --branch "$GL4ES_TAG" \
    https://github.com/ptitSeb/gl4es.git "$SRC"
fi

if [[ -n "$GL4ES_COMMIT" ]]; then
  actual="$(git -C "$SRC" rev-parse HEAD)"
  if [[ "$actual" != "$GL4ES_COMMIT"* ]]; then
    echo "error: GL4ES checkout is $actual, expected $GL4ES_COMMIT" >&2
    exit 1
  fi
  echo "    verified commit $actual"
fi

# GL4ES ships an ndk-build project; CMake is only used for desktop builds.
for abi in "${ABIS[@]}"; do
  echo "==> GL4ES $abi"
  "$NDK_BUILD" -C "$SRC" \
    NDK_PROJECT_PATH="$SRC" \
    APP_ABI="$abi" \
    APP_PLATFORM="android-$API_LEVEL" \
    APP_STL="c++_shared" \
    APP_LDFLAGS="-Wl,-z,max-page-size=16384" \
    -j"$JOBS"

  built="$(find "$SRC/obj/local/$abi" -maxdepth 1 -type f -name '*.so' | head -1)"
  if [[ -z "$built" ]]; then
    echo "error: ndk-build produced no .so for $abi" >&2
    exit 1
  fi
  mkdir -p "$JNI_LIBS/$abi"
  # LWJGL loads this through `-Dorg.lwjgl.opengl.libname=libgl4es.so`.
  cp "$built" "$JNI_LIBS/$abi/libgl4es.so"
  echo "    staged $JNI_LIBS/$abi/libgl4es.so"
done

LWJGL_JAR="$LIBS/lwjgl/lwjgl-android.jar"
if [[ ! -f "$LWJGL_JAR" ]]; then
  cat >&2 <<EOF
warning: $LWJGL_JAR is missing.

Upstream LWJGL does not publish Android natives. Build the GLFW/OpenGL stubs
against this module's EGL bridge, place the jar at
  apps/compose/android-runtime/libs/lwjgl/lwjgl-android.jar
and install it on the device under
  <app filesDir>/game-classpath/lwjgl-android.jar
The launcher passes every jar in that directory to the JVM classpath.
EOF
else
  echo "==> LWJGL Android jar present: $LWJGL_JAR"
fi

echo "Done. GL4ES is licensed MIT; keep its LICENSE with the distributed binaries."
