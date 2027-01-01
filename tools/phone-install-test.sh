#!/usr/bin/env bash
# Runs the phone app's install screen on a phone emulator against a Wear OS emulator, both started
# already: phone-install-test.sh <phone serial> <watch serial>
# [found|typed]: let the phone find the watch, or type its address. Screenshots go to $SHOTS if set.
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")/.."
phone=${1:?phone serial} watch=${2:?watch serial} mode=${3:-found}
case $phone$watch in emulator-*emulator-*) ;; *) echo "Only for emulators." >&2; exit 2;; esac
adb=${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb
package=io.github.yacobby.t3watch.dev
"$adb" -s "$watch" uninstall $package >/dev/null 2>&1 || true
"$adb" -s "$phone" uninstall $package >/dev/null 2>&1 || true
"$adb" -s "$phone" install -r -t mobile/build/outputs/apk/debug/mobile-debug.apk >/dev/null
"$adb" -s "$phone" install -r -t mobile/build/outputs/apk/androidTest/debug/mobile-debug-androidTest.apk >/dev/null
ports=$(tools/emulator-pairing.sh "$watch" 271828)
"$adb" -s "$phone" shell am instrument -w -e ports "$ports" -e code 271828 -e mode "$mode" $package.test/androidx.test.runner.AndroidJUnitRunner | tee /tmp/t3watch-phone.log
[ -z "${SHOTS:-}" ] || { mkdir -p "$SHOTS"; "$adb" -s "$phone" pull -q "/sdcard/Android/data/$package/files/." "$SHOTS" >/dev/null; }
echo "on the watch: $("$adb" -s "$watch" shell pm list packages $package) $("$adb" -s "$watch" shell cmd appops get $package REQUEST_INSTALL_PACKAGES) wireless debugging: $("$adb" -s "$watch" shell settings get global adb_wifi_enabled)"
grep -q "^OK" /tmp/t3watch-phone.log
