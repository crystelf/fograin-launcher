#!/usr/bin/env bash
# Packages the Android OpenJDK 17 from the pinned FCL APK as an APK asset.
#
# `BundledRuntime` extracts `runtime/jre17.zip` into the app's private
# `filesDir/runtimes/jre17` on first launch, because Android cannot dlopen
# shared libraries from the external FUSE volume. The zip is not committed
# (see `.gitignore`); rebuild it with this script.
#
# Usage:
#   ./scripts/package-android-jre.sh
#   FCL_PROXY=https://ghfast.top/https://github.com ./scripts/package-android-jre.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS="$ROOT/apps/compose/android-runtime/libs/lwjgl"
ASSETS="$ROOT/apps/compose/android-runtime/src/main/assets/runtime"
FCL_VERSION="1.3.4.9"
FCL_SHA_ARM64="355455551ef37679b17e3f7b160191f7d0ee9cc1398c892d7790e7b5a6b331e6"
PROXY="${FCL_PROXY:-https://gh-proxy.com/https://github.com}"
ABI="arm64-v8a"
APK="$LIBS/FCL-$FCL_VERSION-arm64-v8a.apk"

mkdir -p "$LIBS" "$ASSETS"
if [[ ! -f "$APK" ]]; then
  echo "==> downloading FCL $FCL_VERSION"
  curl -fL --retry 3 -o "$APK.part" \
    "$PROXY/FCL-Team/FoldCraftLauncher/releases/download/$FCL_VERSION/FCL-release-$FCL_VERSION-arm64-v8a.apk"
  mv "$APK.part" "$APK"
fi
actual="$(shasum -a 256 "$APK" | awk '{print $1}')"
[[ "$actual" == "$FCL_SHA_ARM64" ]] || { echo "FCL APK SHA-256 mismatch: $actual" >&2; exit 1; }

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
echo "==> extracting JRE 17"
unzip -p "$APK" assets/app_runtime/java/jre17/universal.tar.xz > "$tmp/universal.tar.xz"
unzip -p "$APK" assets/app_runtime/java/jre17/bin-arm64.tar.xz > "$tmp/bin-arm64.tar.xz"
mkdir -p "$tmp/jre"
tar xJf "$tmp/universal.tar.xz" -C "$tmp/jre"
tar xJf "$tmp/bin-arm64.tar.xz" -C "$tmp/jre"
rm -f "$tmp/jre"/*.tar.xz

echo "==> writing jre17.zip"
( cd "$tmp/jre" && zip -r -q -9 "$tmp/jre17.zip" . -x '._*' '__MACOSX/*' '*.DS_Store' )
cp "$tmp/jre17.zip" "$ASSETS/jre17.zip"
du -h "$ASSETS/jre17.zip"
echo "Done. Rebuild the APK to bundle the runtime."
