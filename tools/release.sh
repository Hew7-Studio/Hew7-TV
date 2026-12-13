#!/usr/bin/env bash
# Copies the finished Android app (.apk) and Windows installer (.msi) from the build copy into
# releases/ as Hew7-TV-<version>.apk / .msi, keeping the last three of each (to go back and check).
# Usage: tools/release.sh [build-dir]   (default: $LOCALAPPDATA/hew7-build)
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
build="${1:-${LOCALAPPDATA:?}/hew7-build}"
out="$here/releases"
keep=3
mkdir -p "$out"

save() { # source file, extension, version
    local src="$1" ext="$2" version="$3"
    [ -f "$src" ] || { echo "skipped .$ext: not built"; return; }
    cp "$src" "$out/Hew7-TV-$version.$ext"   # a rebuild of the same version replaces it
    echo "saved: Hew7-TV-$version.$ext"
    ls -t "$out"/Hew7-TV-*."$ext" | tail -n +$((keep + 1)) | while read -r old; do rm -f -- "$old"; echo "removed: $(basename "$old")"; done
}

# Each file is saved under its own version (2.0.<commits>): the APK's from its build metadata, the
# installer's from its name. A build of only one of them never relabels the other.
apk_meta="$build/app/build/outputs/apk/release/output-metadata.json"
apk_version="$(sed -nE 's/.*"versionName": *"([0-9]+\.[0-9]+\.[0-9]+)".*/\1/p' "$apk_meta" 2>/dev/null | head -1 || true)"
if [ -n "$apk_version" ]; then save "$build/app/build/outputs/apk/release/app-release.apk" apk "$apk_version"; else echo "skipped .apk: not built"; fi
msi="$(ls -t "$build"/desktop/build/compose/binaries/main-release/msi/*.msi 2>/dev/null | head -1 || true)"
if [ -n "$msi" ]; then save "$msi" msi "$(basename "$msi" .msi | sed -E 's/.*-([0-9]+\.[0-9]+\.[0-9]+)$/\1/')"; else echo "skipped .msi: not built"; fi
