#!/bin/sh
# Builds the installer site: the page, extensions.json, and every APK it lists, signed with the release key.
# Usage: KEYSTORE=<base64 .jks> KEYSTORE_PASSWORD=<password> scripts/build-site.sh <folder with built APKs> <out>
set -eu
apks=$1
out=$2
cd "$(dirname "$0")/.."

rm -rf "$out"
mkdir -p "$out/apk"
cp installer/index.html installer/app.js installer/adb.js installer/extensions.json "$out/"
cp -r installer/track "$out/"

tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
printf %s "$KEYSTORE" | base64 -d > "$work/release.jks"

for listed in $(grep -o '"apk/[^"]*\.apk"' installer/extensions.json | tr -d '"'); do
  name=$(basename "$listed" .apk)
  built=$(find "$apks" -name "$name-debug.apk" | head -1)
  [ -n "$built" ] || { echo "missing $name-debug.apk" >&2; exit 1; }
  "$tools/apksigner" sign --ks "$work/release.jks" --ks-pass env:KEYSTORE_PASSWORD --out "$out/$listed" "$built"
done
rm -f "$out"/apk/*.idsig
echo "Site in $out:"
ls -l "$out" "$out/apk"
