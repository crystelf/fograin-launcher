#!/usr/bin/env bash
# Reclaims local build output without touching sources, git state or the
# downloaded Android SDK/NDK.
#
# The default only removes what Cargo and Gradle regenerate: target/, Gradle
# build/ and .gradle/.kotlin, and the native libraries staged for packaging.
# Use --runtime when you also want to drop the third-party Android runtime
# downloads (a re-download of several hundred MB), and --gradle-cache when you
# want to clear the shared ~/.gradle/caches directory.
#
# Usage:
#   ./scripts/clean-build.sh              # repo build output
#   ./scripts/clean-build.sh --dry-run    # show sizes without deleting
#   ./scripts/clean-build.sh --runtime    # also Android runtime downloads
#   ./scripts/clean-build.sh --all        # build output + Android runtime
#   ./scripts/clean-build.sh --gradle-cache   # also ~/.gradle/caches
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DRY_RUN=0
INCLUDE_RUNTIME=0
INCLUDE_GRADLE_CACHE=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) DRY_RUN=1; shift ;;
    --runtime) INCLUDE_RUNTIME=1; shift ;;
    --all) INCLUDE_RUNTIME=1; shift ;;
    --gradle-cache) INCLUDE_GRADLE_CACHE=1; shift ;;
    -h|--help) sed -n '2,16p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

[[ -f "$ROOT/Cargo.toml" && -d "$ROOT/.git" ]] || {
  echo "refusing to clean: $ROOT is not the Fograin checkout" >&2
  exit 1
}

TARGETS=(
  "$ROOT/target"
  "$ROOT/apps/compose/build"
  "$ROOT/apps/compose/shared/build"
  "$ROOT/apps/compose/desktop/build"
  "$ROOT/apps/compose/android/build"
  "$ROOT/apps/compose/android-runtime/build"
  "$ROOT/apps/compose/.gradle"
  "$ROOT/apps/compose/.kotlin"
  "$ROOT/apps/compose/android-runtime/.cxx"
  "$ROOT/apps/compose/android/src/main/jniLibs"
  "$ROOT/apps/compose/desktop/src/main/resources/native"
)

if [[ "$INCLUDE_RUNTIME" == "1" ]]; then
  TARGETS+=(
    "$ROOT/apps/compose/android-runtime/libs"
    "$ROOT/apps/compose/android-runtime/src/main/jniLibs"
    "$ROOT/apps/compose/android-runtime/src/main/assets/runtime"
    "$ROOT/apps/compose/android-runtime/src/main/assets/licenses"
  )
fi

GRADLE_USER_DIR="${GRADLE_USER_HOME:-$HOME/.gradle}"
if [[ "$INCLUDE_GRADLE_CACHE" == "1" ]]; then
  TARGETS+=("$GRADLE_USER_DIR/caches")
fi

human_kb() {
  awk -v kb="$1" 'BEGIN {
    if (kb >= 1048576) printf "%.1f GB", kb / 1048576;
    else if (kb >= 1024) printf "%.0f MB", kb / 1024;
    else printf "%d KB", kb;
  }'
}

total_kb=0
existing=()
for path in "${TARGETS[@]}"; do
  [[ -e "$path" ]] || continue
  size_kb="$(du -sk "$path" 2>/dev/null | cut -f1)"
  total_kb=$((total_kb + size_kb))
  existing+=("$path")
  printf '  %8s  %s\n' "$(human_kb "$size_kb")" "${path#"$ROOT"/}"
done

if [[ ${#existing[@]} -eq 0 ]]; then
  echo "Nothing to clean."
  exit 0
fi

printf '\nReclaimable: %s (%d paths)\n' "$(human_kb "$total_kb")" "${#existing[@]}"
if [[ "$DRY_RUN" == "1" ]]; then
  echo "Dry run: nothing deleted."
  exit 0
fi

if [[ "$INCLUDE_GRADLE_CACHE" == "1" ]]; then
  "$ROOT/apps/compose/gradlew" -p "$ROOT/apps/compose" --stop >/dev/null 2>&1 || true
fi

for path in "${existing[@]}"; do
  case "$path" in
    "$ROOT"/*) rm -rf -- "$path" ;;
    "$GRADLE_USER_DIR/caches") rm -rf -- "$path" ;;
    *) echo "refusing to delete unexpected path: $path" >&2; exit 1 ;;
  esac
done

echo "Cleaned. Next:"
echo "  ./scripts/fetch-ci-artifacts.sh --all     # reuse CI builds"
echo "  ./scripts/build-jni-desktop.sh            # or rebuild locally"
