#!/usr/bin/env bash
# Builds the GL4ES renderer for Android from the pinned tag plus Fograin's
# Minecraft/GLSL compatibility patch.
#
# The patch makes GL4ES use the GLES3 GLSL 300 header for Minecraft 1.20's
# GLSL 150 shaders, parses the ES3 extension list through glGetStringi, and
# widens the lightmap `ivec2` where the ES compiler is stricter than desktop
# GL. It is a build-time patch, so the Minecraft jar is never modified.
#
# Usage:
#   ./scripts/build-gl4es-android.sh                 # arm64-v8a + x86_64
#   ./scripts/build-gl4es-android.sh --abi arm64-v8a
#   GL4ES_PROXY=https://ghfast.top/https://github.com ./scripts/build-gl4es-android.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS="$ROOT/apps/compose/android-runtime/libs"
SRC="$LIBS/gl4es-src"
JNI_LIBS="$ROOT/apps/compose/android-runtime/src/main/jniLibs"
PATCH="$ROOT/scripts/patches/gl4es-1.1.6-android.patch"
TAG="v1.1.6"
PROXY="${GL4ES_PROXY:-https://gh-proxy.com/https://github.com}"
NDK_VERSION="27.2.12479018"
API_LEVEL="${ANDROID_API_LEVEL:-26}"
ABIS=()
JOBS="$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 4)"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --abi) ABIS+=("${2:?--abi requires a value}"); shift 2 ;;
    -h|--help) sed -n '2,17p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done
[[ ${#ABIS[@]} -eq 0 ]] && ABIS=("arm64-v8a" "x86_64")

if [[ -n "${ANDROID_HOME:-}" ]]; then SDK="$ANDROID_HOME"
elif [[ -n "${ANDROID_SDK_ROOT:-}" ]]; then SDK="$ANDROID_SDK_ROOT"
elif [[ -f "$ROOT/apps/compose/local.properties" ]]; then
  SDK="$(sed -n 's/^sdk\.dir=//p' "$ROOT/apps/compose/local.properties" | tail -1)"
else SDK="$HOME/Library/Android/sdk"; fi
NDK="$SDK/ndk/$NDK_VERSION"
[[ -d "$NDK" ]] || { echo "Android NDK $NDK_VERSION not found at $NDK" >&2; exit 1; }
command -v cmake >/dev/null || { echo "cmake is required" >&2; exit 1; }

mkdir -p "$LIBS" "$JNI_LIBS"
if [[ ! -d "$SRC/.git" && ! -f "$SRC/CMakeLists.txt" ]]; then
  echo "==> downloading GL4ES $TAG"
  tmp="$(mktemp -d)"
  trap 'rm -rf "$tmp"' EXIT
  curl -fsSL --retry 3 -o "$tmp/gl4es.tar.gz" "$PROXY/ptitSeb/gl4es/archive/refs/tags/$TAG.tar.gz"
  mkdir -p "$SRC"
  tar xzf "$tmp/gl4es.tar.gz" -C "$SRC" --strip-components=1
fi

if ! grep -q "Fograin Android patch" "$SRC/src/glx/hardext.c"; then
  echo "==> applying GL4ES Android/Minecraft patch"
  patch -d "$SRC" -p1 < "$PATCH"
fi

for abi in "${ABIS[@]}"; do
  echo "==> GL4ES $abi"
  build="$LIBS/gl4es-build-$abi"
  rm -rf "$build"
  cmake -S "$SRC" -B "$build" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" \
    -DANDROID_PLATFORM="android-$API_LEVEL" \
    -DANDROID=ON -DNOEGL=ON -DUSE_ANDROID_LOG=ON \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_BUILD_TYPE=Release >/dev/null
  cmake --build "$build" -j"$JOBS" >/dev/null
  mkdir -p "$JNI_LIBS/$abi"
  cp "$SRC/lib/libGL.so.1" "$JNI_LIBS/$abi/libgl4es.so"
  echo "    staged $JNI_LIBS/$abi/libgl4es.so"
done

echo "Done. GL4ES is MIT-licensed; keep its LICENSE with distributed binaries."
