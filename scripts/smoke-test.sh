#!/bin/bash
# Installs every extension on a connected Android device or emulator, opens its settings screen and its field
# previews screen, and fails if one crashes or doesn't show. Screenshots go to <out>.
# Usage: scripts/smoke-test.sh <folder with built APKs> <out>   (set ANDROID_SERIAL to pick a device)
set -u
apks=$1
out=$2
cd "$(dirname "$0")/.."
mkdir -p "$out"
failed=0

# adb never reads this script's input: the extension list below is fed to the loop on stdin.
a() { adb "$@" </dev/null; }

# True while this app's activity is the one on screen.
front() {
  a shell dumpsys activity activities 2>/dev/null | grep -E "mResumedActivity|topResumedActivity" | grep -qF " $1/"
}

# Waits up to 30 s for the app's screen to be in front; then, if the screen can be read, for this text.
# (Android can't read screens that keep animating, such as a live preview: then being in front is enough.)
shows() {  # package text
  for _ in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    if front "$1"; then
      if ! a shell uiautomator dump /sdcard/smoke.xml 2>/dev/null | grep -q "dumped to"; then
        sleep 3
        front "$1" && return 0
      elif a shell cat /sdcard/smoke.xml 2>/dev/null | grep -qF "text=\"$2\""; then
        return 0
      fi
    fi
    sleep 2
  done
  return 1
}

crashed() {
  a logcat -d -b crash 2>/dev/null | grep -qE "Process: $1( |,|$)"
}

check() {  # name package component label screen [extra...]
  local name=$1 package=$2 component=$3 label=$4 screen=$5
  shift 5
  a logcat -b crash -c >/dev/null 2>&1
  a shell am start -S -n "$component" "$@" >/dev/null
  if shows "$package" "$label" && ! crashed "$package"; then
    echo "ok    $name: $screen"
  else
    echo "FAIL  $name: $screen didn't show \"$label\" or crashed"
    a logcat -d -b crash 2>/dev/null | tail -40
    failed=1
  fi
  a exec-out screencap -p > "$out/$name-$screen.png"
}

# Keep the screen on while testing.
a shell input keyevent KEYCODE_WAKEUP
a shell svc power stayon true

# One line per extension the installer lists: "trails|alphaext.trails|MTB Trails".
python3 -c '
import json
for e in json.load(open("installer/extensions.json"))["extensions"]:
    name = e["apk"].split("/")[-1][len("alpha800-"):-len(".apk")]
    print(name + "|" + e["package"] + "|" + e["name"])
' > "$out/extensions.txt"

while IFS='|' read -r name package label; do
  apk=$(find "$apks" \( -name "alpha800-$name-debug.apk" -o -name "alpha800-$name.apk" \) | head -1)
  if [ -z "$apk" ]; then
    echo "FAIL  $name: no APK in $apks"
    failed=1
    continue
  fi
  if ! a install -r -t "$apk" >/dev/null; then
    echo "FAIL  $name: install"
    failed=1
    continue
  fi
  component=$(a shell cmd package resolve-activity --brief -a android.intent.action.MAIN \
    -c android.intent.category.LAUNCHER "$package" | tail -1 | tr -d '\r')
  case "$component" in
    "$package"/*) ;;
    *) echo "FAIL  $name: no launcher activity"; failed=1; continue ;;
  esac
  check "$name" "$package" "$component" "$label" settings
  check "$name" "$package" "$component" "Field previews" previews --ez previews true
done < "$out/extensions.txt"
rm -f "$out/extensions.txt"

a shell svc power stayon false
if [ $failed = 0 ]; then echo "Smoke test passed."; else echo "Smoke test failed."; fi
exit $failed
