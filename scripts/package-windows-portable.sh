#!/usr/bin/env bash
# Builds the single-file Windows portable launcher.
#
# The jpackage app image (`:desktop:createDistributable`) is compressed once
# and embedded into `crates/fg-portable`; the resulting exe extracts that image
# on first launch and starts `Fograin.exe`, so users do not run an installer.
#
# Usage:
#   ./scripts/package-windows-portable.sh
#   ./scripts/package-windows-portable.sh --app-image path/to/Fograin --output dist/Fograin-portable.exe
#   ./scripts/package-windows-portable.sh --dry-run
#
# Run this on Windows after packaging the app image. The Release workflow calls
# it right after `:desktop:packageDistributionForCurrentOS`; a local build can
# use `:desktop:createDistributable` instead.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="$("$ROOT/scripts/version.sh" current)"
APP_IMAGE="$ROOT/apps/compose/desktop/build/compose/binaries/main/app/Fograin"
OUTPUT=""
DRY_RUN=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --app-image) APP_IMAGE="${2:?--app-image requires a value}"; shift 2 ;;
    --output) OUTPUT="${2:?--output requires a value}"; shift 2 ;;
    --version) VERSION="${2:?--version requires a value}"; shift 2 ;;
    --dry-run) DRY_RUN=1; shift ;;
    -h|--help) sed -n '2,15p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

die() {
  echo "error: $*" >&2
  exit 1
}

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) ;;
  *)
    if [[ "$DRY_RUN" -eq 0 ]]; then
      die "run this script on Windows; pass --dry-run to inspect the plan elsewhere."
    fi
    ;;
esac

[[ -d "$APP_IMAGE" ]] || die "missing app image $APP_IMAGE; run ./apps/compose/gradlew -p apps/compose :desktop:createDistributable"
[[ -f "$APP_IMAGE/Fograin.exe" ]] || die "$APP_IMAGE does not look like a jpackage app image (no Fograin.exe)"
OUTPUT="${OUTPUT:-$ROOT/dist/Fograin-$VERSION-windows-x64-portable.exe}"
if [[ "$OUTPUT" != /* && "$OUTPUT" != [A-Za-z]:* ]]; then
  OUTPUT="$ROOT/$OUTPUT"
fi

winpath() {
  if command -v cygpath >/dev/null 2>&1; then
    cygpath -w "$1"
  else
    printf '%s' "$1"
  fi
}

find_7z() {
  if [[ -n "${SEVEN_ZIP:-}" ]]; then
    printf '%s' "$SEVEN_ZIP"
    return
  fi
  if command -v 7z >/dev/null 2>&1; then
    printf '%s' "7z"
    return
  fi
  local candidate
  for candidate in \
    "/c/Program Files/7-Zip/7z.exe" \
    "/c/Program Files (x86)/7-Zip/7z.exe" \
    "C:/Program Files/7-Zip/7z.exe"; do
    if [[ -x "$candidate" ]]; then
      printf '%s' "$candidate"
      return
    fi
  done
  return 1
}

SEVEN="$(find_7z || true)"
if [[ -z "$SEVEN" && "$DRY_RUN" -eq 0 ]]; then
  die "7-Zip was not found; install it or set SEVEN_ZIP to 7z.exe."
fi

TMP="$(mktemp -d "${TMPDIR:-/tmp}/fograin-portable.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT
PAYLOAD="$TMP/payload.zip"

TARGET_DIR="${CARGO_TARGET_DIR:-$ROOT/target}"
if [[ "$TARGET_DIR" != /* && "$TARGET_DIR" != [A-Za-z]:* ]]; then
  TARGET_DIR="$ROOT/$TARGET_DIR"
fi
BOOTSTRAP="$TARGET_DIR/release/fograin-portable.exe"

echo "==> portable version: $VERSION"
echo "==> app image: $APP_IMAGE"
echo "==> output: $OUTPUT"

if [[ "$DRY_RUN" -eq 0 ]]; then
  echo "==> compressing the app image"
  (
    cd "$(dirname "$APP_IMAGE")"
    "$SEVEN" a -tzip -mx=5 -bso0 -bsp0 "$(winpath "$PAYLOAD")" "$(basename "$APP_IMAGE")"
  )
  [[ -s "$PAYLOAD" ]] || die "7-Zip produced an empty payload"
  echo "==> embedding the payload into the Rust bootstrap"
  (
    cd "$ROOT"
    FOGRAIN_PORTABLE_PAYLOAD="$(winpath "$PAYLOAD")" \
      cargo build -p fg-portable --release --locked
  )
  [[ -s "$BOOTSTRAP" ]] || die "cargo did not produce $BOOTSTRAP"
  mkdir -p "$(dirname "$OUTPUT")"
  cp "$BOOTSTRAP" "$OUTPUT"
  echo "==> wrote $OUTPUT"
  du -h "$OUTPUT"
else
  if [[ -n "$SEVEN" ]]; then
    echo "==> 7-Zip: $SEVEN"
  else
    echo "==> 7-Zip: not found (installation needed for the real build)"
  fi
  echo "==> bootstrap: cargo build -p fg-portable --release --locked"
  echo "==> payload: $PAYLOAD (generated from $(basename "$APP_IMAGE"))"
fi
