#!/usr/bin/env bash
# Opens wireless debugging plus a pairing with a known code on a Wear OS emulator, and forwards both
# ports to this computer. Prints "<pairing port>,<wireless debugging port>". For tests only: a real
# watch asks for all this on its own screen.
set -euo pipefail
serial=${1:?usage: emulator-pairing.sh emulator-5554 [code]}
code=${2:-314159}
case $serial in emulator-*) ;; *) echo "Only for emulators." >&2; exit 2;; esac
adb=("${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb" -s "$serial")
listening() { "${adb[@]}" shell "cat /proc/net/tcp6" | awk '$4 == "0A" {split($2, a, ":"); print a[2]}' | sort; }

"${adb[@]}" shell "cmd wifi connect-network AndroidWifi open" >/dev/null
for _ in $(seq 20); do "${adb[@]}" shell "cmd wifi status" | grep -q "is connected" && break; sleep 0.5; done
bssid=$("${adb[@]}" shell "cmd wifi status" | grep -o 'BSSID: [0-9a-f:]*' | head -1 | cut -d' ' -f2)
"${adb[@]}" shell "settings put global adb_wifi_enabled 1; sleep 1; service call adb 4 i32 1 s16 $bssid s16 AndroidWifi; settings put global adb_wifi_enabled 0; sleep 1; settings put global adb_wifi_enabled 1; service call adb 11" >/dev/null
port=0
for _ in $(seq 20); do
  port=$((16#$("${adb[@]}" shell "service call adb 10" | grep -o '00000000 [0-9a-f]\{8\}' | cut -d' ' -f2)))
  [ "$port" -gt 0 ] && break; sleep 0.5
done
before=$(listening)
"${adb[@]}" shell "service call adb 9 s16 t3watch-test s16 $code" >/dev/null
pairing=
for _ in $(seq 20); do pairing=$(comm -13 <(echo "$before") <(listening) | head -1); [ -n "$pairing" ] && break; sleep 0.5; done
[ -n "$pairing" ] && [ "$port" -gt 0 ] || { echo "Wireless debugging did not start." >&2; exit 1; }
"${adb[@]}" forward tcp:37101 "tcp:$((16#$pairing))" >/dev/null
"${adb[@]}" forward tcp:37102 "tcp:$port" >/dev/null
echo 37101,37102
