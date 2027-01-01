#!/usr/bin/env bash
# Puts a version on GitHub, where Obtainium finds it:  ./publish.sh 0.4.0
# Run ./build.sh <version> first and commit everything. The notes come from that version's part of changelog.md.
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
die() { echo "publish.sh: $*" >&2; exit 1; }

version=${1:?usage: ./publish.sh 0.4.0}
apk=dist/t3-watch-$version.apk
[ -f "$apk" ] || die "run ./build.sh $version first."
[ -z "$(git status --porcelain)" ] || die "commit your changes first."
notes=$(awk -v v="$version" '$0 ~ "^## \\[" v "\\]" {on=1; next} /^## \[/ {if (on) exit} on' changelog.md)
[ -n "$notes" ] || die "changelog.md says nothing about $version."
git push origin main
git tag "v$version"
git push origin "v$version"
# Only the phone app: it has the watch app inside, and with a second APK Obtainium would ask which one.
gh release create "v$version" "$apk" --repo YacobBY/t3-watch --title "T3 Watch $version" --notes "$notes" --verify-tag
