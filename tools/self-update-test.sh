#!/usr/bin/env bash
# Checks on a Wear OS emulator that the watch app replaces itself without a tap: installs $1, grants
# what the phone app grants while installing, and has the test ($3) offer the newer build $2.
set -euo pipefail
serial=${1:?usage: self-update-test.sh emulator-5554 old.apk new.apk test.apk}; old=$2 new=$3 test=$4
case $serial in emulator-*) ;; *) echo "Only for emulators." >&2; exit 2;; esac
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
adb=("$sdk/platform-tools/adb" -s "$serial")
aapt=$(ls -d "$sdk"/build-tools/*/aapt2 | sort -V | tail -1)
package=$("$aapt" dump packagename "$old")
wanted=$("$aapt" dump badging "$new" | grep -o "versionCode='[0-9]*'" | tr -dc 0-9)
version() { "${adb[@]}" shell dumpsys package "$package" | grep -o 'versionCode=[0-9]*' | head -1 | cut -d= -f2; }

"${adb[@]}" uninstall "$package" >/dev/null 2>&1 || true
"${adb[@]}" install -r -t "$old" >/dev/null
"${adb[@]}" install -r -t "$test" >/dev/null
"${adb[@]}" push "$new" /data/local/tmp/t3watch-update.apk >/dev/null
[ "${GRANT:-yes}" = yes ] && "${adb[@]}" shell cmd appops set "$package" REQUEST_INSTALL_PACKAGES allow
echo "installed $(version), offering $wanted"
"${adb[@]}" logcat -c
runner=$("${adb[@]}" shell pm list instrumentation | tr -d '\r' | grep "$package" | sed 's/instrumentation:\([^ ]*\).*/\1/' | head -1)
"${adb[@]}" shell am instrument -w -e offerVersion "$wanted" "$runner" >/tmp/t3watch-instrument.log 2>&1 &
for _ in $(seq 40); do [ "$(version)" = "$wanted" ] && break; sleep 1; done
sleep 2
"${adb[@]}" logcat -d | grep -E "SelfUpdate|PackageInstaller.*(t3watch|commit)|AndroidRuntime.*t3watch" | tail -8 || true
echo "now $(version)"
[ "$(version)" = "$wanted" ]
