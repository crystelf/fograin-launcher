#!/usr/bin/env bash
# Packages an Android OpenJDK from the pinned FCL APK.
#
# Java 21 is the runtime bundled inside the APK. Java 17 is not bundled; by
# default its archive goes to dist/ and is served by the runtime index for
# on-demand downloads.
#
# `BundledRuntime` extracts `runtime/jre<major>.zip` into the app's private
# `filesDir/runtimes/jre<major>` on first use, because Android cannot dlopen
# shared libraries from the external FUSE volume. The zips are not committed
# (see `.gitignore`); rebuild them with this script.
#
# Usage:
#   ./scripts/package-android-jre.sh                 # JRE 21, arm64-v8a
#   ./scripts/package-android-jre.sh --major 17 --output dist/jre17-arm64.zip
#   ./scripts/package-android-jre.sh --fcl-apk /tmp/FCL.apk
#   FCL_PROXY=https://ghfast.top/https://github.com ./scripts/package-android-jre.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS="$ROOT/apps/compose/android-runtime/libs/lwjgl"
ASSETS="$ROOT/apps/compose/android-runtime/src/main/assets/runtime"
FCL_VERSION="1.3.4.9"
FCL_SHA_ARM64="355455551ef37679b17e3f7b160191f7d0ee9cc1398c892d7790e7b5a6b331e6"
PROXY="${FCL_PROXY:-https://gh-proxy.com/https://github.com}"
MAJOR="21"
ABI="arm64-v8a"
APK=""
OUTPUT=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --major) MAJOR="${2:?--major requires a value}"; shift 2 ;;
    --abi) ABI="${2:?--abi requires a value}"; shift 2 ;;
    --fcl-apk) APK="${2:?--fcl-apk requires a path}"; shift 2 ;;
    --output) OUTPUT="${2:?--output requires a path}"; shift 2 ;;
    -h|--help) sed -n '2,16p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

case "$ABI" in
  arm64-v8a) BIN="bin-arm64" ;;
  *) echo "unsupported ABI: $ABI (FCL ships bin-arm64 for the pinned APK)" >&2; exit 2 ;;
esac

mkdir -p "$LIBS" "$ASSETS"
if [[ -z "$APK" ]]; then
  APK="$LIBS/FCL-$FCL_VERSION-$ABI.apk"
fi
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
if [[ "$ABI" == "arm64-v8a" && "$actual" != "$FCL_SHA_ARM64" ]]; then
  echo "FCL APK SHA-256 mismatch: $actual" >&2
  exit 1
fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
echo "==> extracting JRE $MAJOR from $(basename "$APK")"
base="assets/app_runtime/java/jre$MAJOR"
unzip -p "$APK" "$base/universal.tar.xz" > "$tmp/universal.tar.xz"
unzip -p "$APK" "$base/$BIN.tar.xz" > "$tmp/bin.tar.xz"
mkdir -p "$tmp/jre"
tar xJf "$tmp/universal.tar.xz" -C "$tmp/jre"
tar xJf "$tmp/bin.tar.xz" -C "$tmp/jre"

# The runtime directory is what `fg-java` probes: `release`, `bin/java` and
# `lib/server/libjvm.so` must all be present, or the UI would show a runtime
# it cannot launch.
if [[ ! -f "$tmp/jre/lib/server/libjvm.so" ]]; then
  echo "JRE $MAJOR archive has no lib/server/libjvm.so" >&2
  exit 1
fi
if [[ ! -f "$tmp/jre/bin/java" ]]; then
  echo "JRE $MAJOR archive has no bin/java" >&2
  exit 1
fi
version="$(sed -n 's/^JAVA_VERSION="\(.*\)"/\1/p' "$tmp/jre/release" | head -1)"
echo "    JAVA_VERSION=${version:-unknown}"
# The file name is the contract every consumer relies on: `BundledRuntime`
# extracts `jre<major>.zip` and the launch planner picks it by major. Fail here
# instead of publishing a mislabelled runtime that only fails at launch time.
if [[ "$version" != "$MAJOR".* ]]; then
  echo "expected a Java $MAJOR runtime, got JAVA_VERSION=${version:-unknown}" >&2
  exit 1
fi

echo "==> writing jre$MAJOR.zip"
( cd "$tmp/jre" && zip -r -q -9 "$tmp/jre$MAJOR.zip" . -x '._*' '__MACOSX/*' '*.DS_Store' '*.tar.xz' )
if [[ -z "$OUTPUT" ]]; then
  # Only Java 21 belongs in the APK asset directory. Other majors are release
  # downloads served by the runtime index, so keep their archives in dist/.
  if [[ "$MAJOR" == "21" ]]; then
    OUTPUT="$ASSETS/jre$MAJOR.zip"
  else
    OUTPUT="$ROOT/dist/jre$MAJOR.zip"
  fi
fi
mkdir -p "$(dirname "$OUTPUT")"
cp "$tmp/jre$MAJOR.zip" "$OUTPUT"
du -h "$OUTPUT"
if [[ "$MAJOR" == "21" ]]; then
  echo "Done. Rebuild the APK to bundle the runtime."
else
  echo "Done. Publish this archive with the runtime index for on-demand downloads."
fi
