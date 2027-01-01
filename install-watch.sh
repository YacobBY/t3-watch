#!/usr/bin/env bash
# Installs T3 Watch on a Galaxy Watch over Wi-Fi and hands it a pairing link for this PC's T3 Code server.
#
#   ./install-watch.sh              pair with the watch if needed, install, open the pairing screen
#   ./install-watch.sh --app-only   install or update the app, keep the T3 pairing as it is
#   ./install-watch.sh --pair-only  only send a new T3 pairing link
set -euo pipefail

cd "$(dirname "$(readlink -f "$0")")"
APP_ID=io.github.yacobby.t3watch
ACTIVITY=dev.leynier.wearcode.ui.MainActivity
APK=${T3WATCH_APK:-dist/t3-watch-only.apk}
T3_HOME=${T3CODE_HOME:-$HOME/.t3}

do_app=1 do_pair=1
case "${1:-}" in
  "") ;;
  --app-only) do_pair=0 ;;
  --pair-only) do_app=0 ;;
  *) sed -n '2,6p' "$0"; exit 2 ;;
esac

die() { echo "error: $*" >&2; exit 1; }
say() { printf '\n\033[1m%s\033[0m\n' "$*"; }

ADB=$(command -v adb || true)
[ -n "$ADB" ] || ADB=${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb
[ -x "$ADB" ] || die "adb not found. Install Android platform-tools or set ANDROID_HOME."
[ "$do_app" = 0 ] || [ -f "$APK" ] || die "$APK not found. Build it first: ./build.sh"

# Serials of connected devices that are watches. A phone or another device is never touched.
watches() {
  { "$ADB" devices || echo "adb reported an error" >&2; } | awk 'NR > 1 && $2 == "device" { print $1 }' | while read -r serial; do
    traits=$("$ADB" -s "$serial" shell getprop ro.build.characteristics </dev/null 2>/dev/null || true)
    case "$traits" in *watch*) echo "$serial" ;; esac
  done
}

pick_watch() {
  if [ -n "${T3WATCH_SERIAL:-}" ]; then echo "$T3WATCH_SERIAL"; return; fi
  # The same watch can show up twice (by address and by mDNS name): keep one serial per hardware ID.
  watches | while read -r serial; do
    echo "$("$ADB" -s "$serial" shell getprop ro.serialno </dev/null | tr -d '\r') $serial"
  done | sort -u -k1,1 | awk '{ print $2 }'
}

serial=$(pick_watch)
if [ -z "$serial" ]; then
  say "Connect the watch"
  echo "On the watch: Settings > Developer options > Wireless debugging (on), then 'Pair new device'."
  echo "Leave that screen open. It shows a 6-digit code and an address with a port."
  read -rp "Pairing address (IP:port), or Enter if this PC is already paired: " pair_addr
  if [ -n "$pair_addr" ]; then
    read -rp "6-digit pairing code: " pair_code
    out=$("$ADB" pair "$pair_addr" "$pair_code" 2>&1) || true
    echo "$out"
    case "$out" in *"Successfully paired"*) ;; *) die "pairing failed. Check the code and that the watch is on the same Wi-Fi." ;; esac
    # A freshly paired watch usually connects by itself (mDNS).
    for _ in 1 2 3 4 5; do serial=$(pick_watch); [ -n "$serial" ] && break; sleep 1; done
  fi
  if [ -z "$serial" ]; then
    echo "Go back one screen on the watch: 'Wireless debugging' shows another address with a different port."
    read -rp "Address on that screen (IP:port): " addr
    "$ADB" connect "$addr" || true
    serial=$(pick_watch)
  fi
fi
[ -n "$serial" ] || die "no watch connected. Turn Wireless debugging off and on, then run this again."
[ "$(wc -l <<<"$serial")" = 1 ] || die "several watches connected; choose one with T3WATCH_SERIAL=<serial>: $(tr '\n' ' ' <<<"$serial")"

prop() { "$ADB" -s "$serial" shell getprop "$1" </dev/null | tr -d '\r'; }
say "Watch: $(prop ro.product.manufacturer) $(prop ro.product.model), Android $(prop ro.build.version.release)"

if [ "$do_app" = 1 ]; then
  echo "Installing $APK"
  "$ADB" -s "$serial" install -r "$APK"
  # Lets the watch app install the updates that the phone app sends (Wear OS has no screen for it).
  "$ADB" -s "$serial" shell "cmd appops set $APP_ID REQUEST_INSTALL_PACKAGES allow" </dev/null
fi

if [ "$do_pair" = 1 ]; then
  runtime=$T3_HOME/userdata/server-runtime.json
  [ -f "$runtime" ] || die "no running T3 Code server found on this PC ($runtime)."
  read -r version base_url < <(python3 - "$runtime" <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
host = (d.get("connectTunnel") or {}).get("hostname")
print(d["serverVersion"], f"https://{host}" if host else "-")
PY
)
  base_url=${T3WATCH_URL:-$base_url}
  [ "$base_url" != "-" ] || die "T3 Connect is off, so the watch has no address to use. Turn it on in Settings > Sharing & access, or set T3WATCH_URL=https://your-server."
  # The CLI must match the running server: an older one refuses its database.
  t3=$T3_HOME/runtime/versions/$version/t3
  [ -x "$t3" ] || t3=$(command -v t3 || echo "$T3_HOME/bin/t3")
  # Only what the watch needs: read threads, act on threads, learn the T3 Connect address.
  link=$("$t3" auth pairing create --base-dir "$T3_HOME" --ttl 10m --label "T3 Watch" --base-url "$base_url" --json \
    --scope orchestration:read --scope orchestration:operate --scope relay:read |
    python3 -c 'import json, sys; print(json.load(sys.stdin)["pairUrl"])')
  case "$link" in *[!A-Za-z0-9:/.#=_%-]*) die "unexpected characters in the pairing link." ;; esac
  "$ADB" -s "$serial" shell input keyevent KEYCODE_WAKEUP </dev/null
  "$ADB" -s "$serial" shell "am start -n $APP_ID/$ACTIVITY --es route pair --es pairingLink '$link'" </dev/null >/dev/null
  say "Now tap 'Pair' on the watch (the link works once, for 10 minutes)."
  echo "Server: $base_url"
fi

say "Done."
echo "Turn Wireless debugging off on the watch when you are finished: it drains the battery."
