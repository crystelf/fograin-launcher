#!/usr/bin/env bash
# Downloads the native artifacts CI already built, so local work can skip the
# expensive Rust JNI/NDK steps.
#
# CI builds `fg-ffi-jni` for macOS / Linux / Windows and the arm64-v8a Android
# APK. This script resolves the latest successful `ci.yml` run for the current
# branch and stages the result exactly where Gradle and `adb` expect it.
#
# Requirements: `gh` (authenticated) and `git`. See `gh auth login`.
#
# Usage:
#   ./scripts/fetch-ci-artifacts.sh                 # desktop JNI for this host
#   ./scripts/fetch-ci-artifacts.sh --android       # debug APK + JNI libs
#   ./scripts/fetch-ci-artifacts.sh --all           # both
#   ./scripts/fetch-ci-artifacts.sh --run 12345678  # pin a workflow run
#   ./scripts/fetch-ci-artifacts.sh --pr 42         # latest run for a PR
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DESKTOP=0
ANDROID=0
RUN_ID=""
BRANCH="${FOGRAIN_CI_BRANCH:-$(git -C "$ROOT" branch --show-current)}"
PR=""

usage() {
  sed -n '2,16p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --desktop) DESKTOP=1; shift ;;
    --android) ANDROID=1; shift ;;
    --all) DESKTOP=1; ANDROID=1; shift ;;
    --run) RUN_ID="${2:?--run requires a workflow run id}"; shift 2 ;;
    --branch) BRANCH="${2:?--branch requires a name}"; shift 2 ;;
    --pr) PR="${2:?--pr requires a number}"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown argument: $1" >&2; usage >&2; exit 2 ;;
  esac
done

if [[ "$DESKTOP" == "0" && "$ANDROID" == "0" ]]; then
  DESKTOP=1
fi

command -v gh >/dev/null || {
  echo "gh is required: https://cli.github.com/ (brew install gh), then gh auth login" >&2
  exit 1
}
if ! gh auth status >/dev/null 2>&1; then
  echo "gh is not authenticated; run: gh auth login" >&2
  exit 1
fi

case "$(uname -s)" in
  Darwin) HOST_OS="macos" ;;
  Linux) HOST_OS="linux" ;;
  MINGW*|MSYS*|CYGWIN*) HOST_OS="windows" ;;
  *) echo "unsupported host: $(uname -s)" >&2; exit 1 ;;
esac

if [[ -z "$RUN_ID" ]]; then
  if [[ -n "$PR" ]]; then
    SHA="$(gh pr view "$PR" --json headRefOid --jq .headRefOid)"
    RUN_ID="$(gh run list --workflow=ci.yml --commit "$SHA" --status success \
      --limit 1 --json databaseId --jq '.[0].databaseId // empty')"
  else
    [[ -n "$BRANCH" ]] || {
      echo "detached HEAD: pass --branch <name> or --run <id>" >&2
      exit 1
    }
    RUN_ID="$(gh run list --workflow=ci.yml --branch "$BRANCH" --status success \
      --limit 1 --json databaseId --jq '.[0].databaseId // empty')"
  fi
fi

if [[ -z "$RUN_ID" ]]; then
  echo "No successful ci.yml run found for ${PR:+PR #$PR}${PR:-branch $BRANCH}." >&2
  echo "Push the branch (CI runs on main and dev) or start it with:" >&2
  echo "  gh workflow run ci.yml --ref ${BRANCH:-dev}" >&2
  exit 1
fi

echo "==> using ci.yml run $RUN_ID"
RUN_SHA="$(gh run view "$RUN_ID" --json headSha --jq .headSha 2>/dev/null || true)"
HEAD_SHA="$(git -C "$ROOT" rev-parse HEAD 2>/dev/null || true)"
if [[ -n "$RUN_SHA" && -n "$HEAD_SHA" && "$RUN_SHA" != "$HEAD_SHA" ]]; then
  echo "warning: CI built $RUN_SHA but HEAD is $HEAD_SHA; the native code may be stale" >&2
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

if [[ "$DESKTOP" == "1" ]]; then
  ARTIFACT="fograin-desktop-native-$HOST_OS"
  echo "==> $ARTIFACT"
  gh run download "$RUN_ID" --name "$ARTIFACT" --dir "$TMP/desktop"

  SRC="$TMP/desktop/native"
  [[ -d "$SRC" ]] || SRC="$TMP/desktop"
  DEST="$ROOT/apps/compose/desktop/src/main/resources/native"
  rm -rf "$DEST"
  mkdir -p "$(dirname "$DEST")"
  cp -R "$SRC" "$DEST"

  count="$(find "$DEST" -type f | wc -l | tr -d ' ')"
  [[ "$count" -gt 0 ]] || {
    echo "error: $ARTIFACT contained no native library" >&2
    exit 1
  }
  echo "    staged $(du -sh "$DEST" | cut -f1) into apps/compose/desktop/src/main/resources/native"
fi

if [[ "$ANDROID" == "1" ]]; then
  echo "==> fograin-android-debug"
  gh run download "$RUN_ID" --name fograin-android-debug --dir "$TMP/apk"
  APK="$(find "$TMP/apk" -name '*.apk' -type f | head -1)"
  if [[ -z "$APK" ]]; then
    echo "error: fograin-android-debug contained no APK" >&2
    exit 1
  fi
  mkdir -p "$ROOT/dist"
  cp "$APK" "$ROOT/dist/fograin-android-debug.apk"
  echo "    staged $(du -h "$ROOT/dist/fograin-android-debug.apk" | cut -f1) into dist/fograin-android-debug.apk"

  # The APK is installable on its own; the staged JNI directory is only needed
  # when Gradle re-packages the app locally.
  if gh run download "$RUN_ID" --name fograin-android-jni --dir "$TMP/jni" 2>/dev/null; then
    ABI_DIR="$(find "$TMP/jni" -type d -name 'arm64-v8a' | head -1)"
    if [[ -n "$ABI_DIR" ]]; then
      DEST="$ROOT/apps/compose/android/src/main/jniLibs"
      rm -rf "$DEST"
      mkdir -p "$DEST"
      cp -R "$ABI_DIR" "$DEST/arm64-v8a"
      echo "    staged $(du -sh "$DEST" | cut -f1) into apps/compose/android/src/main/jniLibs"
    fi
  else
    echo "    no fograin-android-jni artifact; the APK already contains the .so"
  fi
fi

echo
echo "Next:"
if [[ "$DESKTOP" == "1" ]]; then
  echo "  ./apps/compose/gradlew -p apps/compose :desktop:run"
fi
if [[ "$ANDROID" == "1" ]]; then
  echo "  adb install -r dist/fograin-android-debug.apk"
fi
echo "The CI JNI library is a release build; use ./scripts/build-jni-desktop.sh --debug"
echo "when you need to step through Rust locally."
