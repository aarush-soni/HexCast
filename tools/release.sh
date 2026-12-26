#!/usr/bin/env bash
# Usage: bash tools/release.sh 0.4.1 "What changed"
# Bumps the version, commits and pushes. GitHub builds, signs and publishes it,
# and installed apps will offer the update next time they open.
set -u
cd "$(dirname "$0")/.." || exit 1
[ $# -ge 1 ] || { echo 'Usage: bash tools/release.sh 0.4.1 "What changed"'; exit 1; }
VER="$1"; NOTE="${2:-Bug fixes and improvements.}"
echo "$VER" > VERSION
printf '## HexCast %s\n\n- %s\n' "$VER" "$NOTE" > RELEASE_NOTES.md
git add -A
git commit -m "HexCast $VER" || true
git push
echo "Pushed. Watch the build with:  gh run watch"
