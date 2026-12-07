#!/usr/bin/env bash
# Builds the Android game runtime (`libfograin_runtime.so`) with the pinned
# NDK and verifies the 16 KB page-size requirement.
#
# The runtime is a Gradle module; CMake is invoked by AGP so the pinned NDK,
# `-DANDROID_STL=c++_shared` and the ABI list stay in one place. This script
# exists to make the NDK/toolchain requirements explicit and to fail with an
# actionable message before Gradle prints a wall of CMake output.
#
# Usage:
#   ./scripts/build-android-runtime.sh                    # default ABI (arm64-v8a), release
#   ./scripts/build-android-runtime.sh --debug            # faster build
#   ./scripts/build-android-runtime.sh --abi arm64-v8a    # one ABI
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PROFILE="Release"
TASK=":android-runtime:assembleRelease"
ABIS=()

while [[ $# -gt 0 ]]; do
  case "$1" in
    --debug)
      PROFILE="Debug"
      TASK=":android-runtime:assembleDebug"
      shift
      ;;
    --release)
      PROFILE="Release"
      TASK=":android-runtime:assembleRelease"
      shift
      ;;
    --abi)
      ABIS+=("${2:?--abi requires a value}")
      shift 2
      ;;
    -h|--help)
      sed -n '2,13p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    *)
      echo "unknown argument: $1" >&2
      exit 2
      ;;
  esac
done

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
if [[ ! -d "$SDK" ]]; then
  echo "Android SDK not found at $SDK; set ANDROID_HOME." >&2
  exit 1
fi
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"

NDK_VERSION="27.2.12479018"
NDK="$SDK/ndk/$NDK_VERSION"
if [[ ! -d "$NDK" ]]; then
  echo "Android NDK $NDK_VERSION not found under $SDK/ndk; install it with:" >&2
  echo "  sdkmanager \"ndk;$NDK_VERSION\"" >&2
  exit 1
fi

case "$(uname -s)" in
  Darwin) HOST_TAG="darwin-x86_64" ;;
  Linux) HOST_TAG="linux-x86_64" ;;
  *)
    echo "unsupported host: $(uname -s)" >&2
    exit 1
    ;;
esac

TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG"
if [[ ! -d "$TOOLCHAIN" ]]; then
  echo "NDK toolchain missing: $TOOLCHAIN" >&2
  exit 1
fi

GRADLE_ARGS=("$TASK" "--console=plain")
if [[ ${#ABIS[@]} -gt 0 ]]; then
  joined="$(IFS=,; printf '%s' "${ABIS[*]}")"
  GRADLE_ARGS+=("-Pfograin.abi=$joined")
  echo "==> $PROFILE ($joined)"
else
  echo "==> $PROFILE (default ABIs)"
fi

"$ROOT/apps/compose/gradlew" -p "$ROOT/apps/compose" "${GRADLE_ARGS[@]}"

LIBS_FILE="$(mktemp)"
trap 'rm -f "$LIBS_FILE"' EXIT
# `find | sort` keeps the ABI order stable in logs. `mapfile` is bash 4+, and
# macOS ships bash 3.2, so the list is read in a plain `while` loop.
find "$ROOT/apps/compose/android-runtime/build/intermediates/cxx" \
  -path "*/obj/*/libfograin_runtime.so" -type f 2>/dev/null | sort >"$LIBS_FILE"

if [[ ! -s "$LIBS_FILE" ]]; then
  echo "error: Gradle finished but libfograin_runtime.so was not found" >&2
  exit 1
fi

STATUS=0
while IFS= read -r library; do
  abi="$(basename "$(dirname "$library")")"
  # Android 15+ devices may use 16 KB pages; a LOAD segment with a smaller
  # alignment is rejected by the loader at process start. `perl` is present on
  # macOS and the Linux CI image, and avoids gawk-only `strtonum`.
  if ! "$TOOLCHAIN/bin/llvm-readelf" -l "$library" |
      perl -lane 'exit 1 if $F[0] eq "LOAD" && hex($F[-1]) < 16384'; then
    echo "error: $abi: a LOAD segment is not 16 KB aligned" >&2
    STATUS=1
  fi
  if ! "$TOOLCHAIN/bin/llvm-nm" -D --defined-only "$library" |
      grep -q "Java_com_fograin_launcher_runtime_RuntimeNative_abiVersion"; then
    echo "error: $abi: JNI entry points were stripped" >&2
    STATUS=1
  fi
  size="$(du -h "$library" | cut -f1)"
  echo "    $abi: $library ($size)"
done <"$LIBS_FILE"

exit "$STATUS"
