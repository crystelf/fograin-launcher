#!/usr/bin/env bash
# Builds `android-runtime-index.json` for the runtime packs published next to
# the APK. The app reads this index to download a Java runtime the APK does not
# bundle (for example Java 17 for older modpacks).
#
# Usage:
#   ./scripts/build-runtime-index.sh --out dist
#   ./scripts/build-runtime-index.sh --out dist --base-url https://example/packs
#
# The base URL must be the directory that will serve the ZIPs. The release
# workflow passes the current tag so a published index never points at a
# different (or missing) release.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$ROOT/dist"
BASE_URL="https://github.com/crystelf/fograin-launcher/releases/latest/download"
ARCH="arm64"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --out) OUT="${2:?--out requires a path}"; shift 2 ;;
    --base-url) BASE_URL="${2:?--base-url requires a value}"; shift 2 ;;
    --arch) ARCH="${2:?--arch requires a value}"; shift 2 ;;
    -h|--help) sed -n '2,12p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

mkdir -p "$OUT"
python3 - "$OUT" "$BASE_URL" "$ARCH" <<'PY'
import hashlib, json, os, re, sys, zipfile

out, base, arch = sys.argv[1], sys.argv[2].rstrip('/'), sys.argv[3]
packs = []
for name in sorted(os.listdir(out)):
    match = re.fullmatch(r"jre(\d+)-([a-z0-9_]+)\.zip", name)
    if not match:
        continue
    major = int(match.group(1))
    path = os.path.join(out, name)
    with zipfile.ZipFile(path) as archive:
        with archive.open("release") as release:
            lines = release.read().decode("utf-8", "replace").splitlines()
    version = next(
        (line.split("=", 1)[1].strip().strip('"') for line in lines
         if line.startswith("JAVA_VERSION=")),
        f"{major}.0.0",
    )
    digest = hashlib.sha256(open(path, "rb").read()).hexdigest()
    packs.append({
        "id": f"jre{major}-{arch}",
        "major": major,
        "arch": arch,
        "version": version,
        "url": f"{base}/{name}",
        "sha256": digest,
        "size": os.path.getsize(path),
        "home": "",
        "license": "GPL-2.0-only WITH Classpath-exception-2.0",
        "source": "Android OpenJDK (FoldCraftLauncher runtime build)",
    })

packs.sort(key=lambda pack: (-pack["major"], pack["arch"]))
index = {"schema": 1, "packs": packs}
path = os.path.join(out, "android-runtime-index.json")
with open(path, "w", encoding="utf-8") as handle:
    json.dump(index, handle, indent=2)
    handle.write("\n")
print(f"wrote {path} ({len(packs)} pack(s))")
PY
