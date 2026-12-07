#!/usr/bin/env bash
# Builds `libfograin_java.so`, the standalone JVM launcher used by
# Forge/NeoForge/OptiFine processors.
#
# It is an ELF PIE executable named `.so` so AGP packages it into the APK's
# native library directory. Legacy JNI packaging extracts native libraries
# with the execute bit, which is where Android still allows executing a
# launcher from.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ABI="${1:-arm64-v8a}"
API="${ANDROID_API_LEVEL:-26}"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
NDK="${ANDROID_NDK_HOME:-$SDK/ndk/27.2.12479018}"
case "$(uname -s)" in
  Darwin) HOST="darwin-x86_64" ;;
  Linux) HOST="linux-x86_64" ;;
  *) echo "unsupported host: $(uname -s)" >&2; exit 1 ;;
esac
CC="$NDK/toolchains/llvm/prebuilt/$HOST/bin/aarch64-linux-android${API}-clang"
[[ -x "$CC" ]] || { echo "missing NDK compiler: $CC" >&2; exit 1; }

OUT="$ROOT/apps/compose/android-runtime/src/main/jniLibs/$ABI"
mkdir -p "$OUT"
"$CC" -O2 -fPIE -pie -D_FILE_OFFSET_BITS=64 \
  -Wl,-z,max-page-size=16384 -Wl,--no-undefined \
  -o "$OUT/libfograin_java.so" \
  "$ROOT/apps/compose/android-runtime/src/main/cpp/tools/fograin_java.c" \
  -ldl -llog
chmod 755 "$OUT/libfograin_java.so"
echo "staged $OUT/libfograin_java.so"
