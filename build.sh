#!/usr/bin/env bash
# Tests the code and builds a version:  ./build.sh 0.3.1
# dist/t3-watch-0.3.1.apk is the phone app with the watch app inside; send that file to the phone.
# dist/t3-watch-only.apk is the watch app by itself, for install-watch.sh.
# Needs the signing key in ~/.config/t3-watch: Android refuses an update signed with another one.
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
die() { echo "build.sh: $*" >&2; exit 1; }

version=${1:-}
[[ $version =~ ^([0-9]+)\.([0-9]{1,2})\.([0-9]{1,2})$ ]] || die 'usage: ./build.sh 0.3.1 (higher than the version on the phone)'
export WEARCODE_VERSION_NAME=$version
export WEARCODE_VERSION_CODE=$((10#${BASH_REMATCH[1]} * 10000 + 10#${BASH_REMATCH[2]} * 100 + 10#${BASH_REMATCH[3]}))
[ -f "${WEARCODE_SIGNING:-$HOME/.config/t3-watch/signing.properties}" ] || die "the signing key is missing."
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
bundled_jdk=$(readlink -f ../toolchain/jdk17 2>/dev/null || true)
if [ -z "${JAVA_HOME:-}" ] && [ -x "$bundled_jdk/bin/javac" ]; then export JAVA_HOME=$bundled_jdk; fi

mkdir -p dist
./gradlew --console=plain :core:test :app:testDebugUnitTest :mobile:testDebugUnitTest :mobile:assembleRelease
cp mobile/build/outputs/apk/release/mobile-release.apk "dist/t3-watch-$version.apk"
cp app/build/outputs/apk/release/app-release.apk dist/t3-watch-only.apk

# Both apps must carry the certificate of the first version, or the update will not install.
apksigner=$(ls -d "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)
for apk in "dist/t3-watch-$version.apk" dist/t3-watch-only.apk; do
  certificate=$("$apksigner" verify --print-certs "$apk" | grep -m1 'SHA-256' | grep -o '[0-9a-f]\{64\}')
  [ "$certificate" = "$(cat signing-certificate.sha256)" ] || die "$apk is signed with another key than earlier versions."
done
ls -lh "dist/t3-watch-$version.apk" dist/t3-watch-only.apk
