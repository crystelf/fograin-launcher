#!/usr/bin/env bash
# Stages the Android renderer stack from the pinned FCL APK.
#
# The APK is a release artifact of a GPL-3.0 launcher and contains prebuilt
# Mesa/Zink, Turnip and NG-GL4ES (Krypton) libraries. They are third-party
# components with their own licenses; the build records the exact FCL version
# and SHA-256 and copies the license texts next to the libraries.
#
# Usage:
#   ./scripts/fetch-android-renderers.sh                    # arm64-v8a
#   ./scripts/fetch-android-renderers.sh --fcl-apk /tmp/FCL.apk
#   FCL_PROXY=https://ghfast.top/https://github.com ./scripts/fetch-android-renderers.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS="$ROOT/apps/compose/android-runtime/libs/lwjgl"
JNI_LIBS="$ROOT/apps/compose/android-runtime/src/main/jniLibs/arm64-v8a"
LICENSES="$ROOT/apps/compose/android-runtime/src/main/assets/licenses"
FCL_VERSION="1.3.4.9"
FCL_SHA_ARM64="355455551ef37679b17e3f7b160191f7d0ee9cc1398c892d7790e7b5a6b331e6"
PROXY="${FCL_PROXY:-https://gh-proxy.com/https://github.com}"
APK=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --fcl-apk) APK="${2:?--fcl-apk requires a path}"; shift 2 ;;
    -h|--help) sed -n '2,15p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

if [[ -z "$APK" ]]; then
  APK="$LIBS/FCL-$FCL_VERSION-arm64-v8a.apk"
fi
sha256_file() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

if [[ ! -f "$APK" ]]; then
  echo "==> downloading FCL $FCL_VERSION (arm64-v8a)"
  curl -fL --retry 3 -o "$APK.part" \
    "$PROXY/FCL-Team/FoldCraftLauncher/releases/download/$FCL_VERSION/FCL-release-$FCL_VERSION-arm64-v8a.apk"
  mv "$APK.part" "$APK"
fi
actual="$(sha256_file "$APK")"
if [[ "$actual" != "$FCL_SHA_ARM64" ]]; then
  echo "FCL APK SHA-256 mismatch: $actual" >&2
  exit 1
fi

mkdir -p "$JNI_LIBS" "$LICENSES"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# Krypton (NG-GL4ES) and its shader translator.
# Mesa's EGL/GL dispatch plus the Zink Gallium driver.
# Turnip (freedreno Vulkan) and the loader hook used by Mesa to find it.
LIBS_TO_STAGE=(
  libng_gl4es.so
  libspirv-cross-c-shared.so
  libEGL_mesa.so
  libglapi.so
  libzink_dri.so
  libvulkan_freedreno.so
  liblinkerhook.so
  libandroidnsbypass.so
  libVkLayer_khronos_timeline_semaphore.so
)

for lib in "${LIBS_TO_STAGE[@]}"; do
  unzip -p "$APK" "lib/arm64-v8a/$lib" > "$tmp/$lib"
  if [[ ! -s "$tmp/$lib" ]]; then
    echo "FCL APK has no lib/arm64-v8a/$lib" >&2
    exit 1
  fi
  cp "$tmp/$lib" "$JNI_LIBS/$lib"
  echo "    staged $lib"
done

for license in mesa-licenses.rst lwjgl_license.txt openal_soft_license.txt; do
  unzip -p "$APK" "assets/licenses/$license" > "$LICENSES/$license" 2>/dev/null || true
done

# Krypton is MIT (gl4es lineage). Keep the notice next to the binary.
cat > "$LICENSES/krypton-ng-gl4es.txt" <<'NOTICE'
Krypton Wrapper (NG-GL4ES)
Copyright (c) 2016-2018 Sebastien Chevalier
Copyright (c) 2013-2016 Ryan Hileman
Copyright (c) 2025-2026 BZLZHH

MIT License. See https://github.com/BZLZHH/NG-GL4ES for the full text.
The binary is taken from the pinned FoldCraftLauncher APK.
NOTICE

echo "Done. Renderer libraries are staged; rebuild the APK."
