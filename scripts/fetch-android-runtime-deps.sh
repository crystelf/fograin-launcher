#!/usr/bin/env bash
# Entry point for the Android game-runtime third-party pieces.
#
# The implementation lives in focused scripts:
#   build-gl4es-android.sh       – GL4ES 1.1.6 + Minecraft/GLSL patch
#   fetch-lwjgl-android.sh       – FCL/Pojav LWJGL 3.3.3 natives + Java jars
#   fetch-android-renderers.sh   – Krypton, Mesa/Zink and Turnip
#   build-android-java-runner.sh – `fograin_java` for loader installers
#   package-android-jre.sh       – bundled Android OpenJDK 21
#
# No binary is committed; both stage into ignored directories:
#   apps/compose/android-runtime/src/main/jniLibs/
#   apps/compose/android-runtime/src/main/assets/runtime/
#
# Usage:
#   ./scripts/fetch-android-runtime-deps.sh                 # arm64-v8a
#   ./scripts/fetch-android-runtime-deps.sh --abi x86_64    # FCL_SHA_X86_64 required
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUNTIME_ASSETS="$ROOT/apps/compose/android-runtime/src/main/assets/runtime"
ABIS=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --abi) ABIS+=("${2:?--abi requires a value}"); shift 2 ;;
    -h|--help) sed -n '2,16p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

# Only Java 21 ships inside the APK. Java 17 used to be bundled; drop a
# leftover archive so it cannot slip into the package. Versions that need 17
# fetch it from the runtime index on demand.
if [[ -d "$RUNTIME_ASSETS" ]]; then
  for archive in "$RUNTIME_ASSETS"/jre*.zip; do
    [[ -e "$archive" ]] || continue
    if [[ "$(basename "$archive")" != "jre21.zip" ]]; then
      echo "==> removing stale $(basename "$archive")"
      rm -f "$archive"
    fi
  done
fi

if [[ ${#ABIS[@]} -eq 0 ]]; then
  "$ROOT/scripts/build-gl4es-android.sh"
  "$ROOT/scripts/fetch-lwjgl-android.sh"
  "$ROOT/scripts/fetch-android-renderers.sh"
  "$ROOT/scripts/build-android-java-runner.sh"
  # JRE 21 is the only bundled runtime; 1.20.5+ needs 21 and it also runs
  # 1.20.1. Java 17 is downloaded on demand for versions that require it.
  "$ROOT/scripts/package-android-jre.sh" --major 21
else
  for abi in "${ABIS[@]}"; do
    "$ROOT/scripts/build-gl4es-android.sh" --abi "$abi"
    "$ROOT/scripts/fetch-lwjgl-android.sh" --abi "$abi"
    if [[ "$abi" == "arm64-v8a" ]]; then
      "$ROOT/scripts/fetch-android-renderers.sh"
      "$ROOT/scripts/build-android-java-runner.sh" "$abi"
      "$ROOT/scripts/package-android-jre.sh" --major 21 --abi "$abi"
    fi
  done
fi
