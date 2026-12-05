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
ABIS=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --abi) ABIS+=("${2:?--abi requires a value}"); shift 2 ;;
    -h|--help) sed -n '2,16p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

if [[ ${#ABIS[@]} -eq 0 ]]; then
  "$ROOT/scripts/build-gl4es-android.sh"
  "$ROOT/scripts/fetch-lwjgl-android.sh"
  "$ROOT/scripts/fetch-android-renderers.sh"
  "$ROOT/scripts/build-android-java-runner.sh"
  # JRE 21 is the bundled runtime; 1.20.5+ needs 21 and it also runs 1.20.1.
  # JRE 17 stays available as a downloadable pack (see package-android-jre.sh).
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
