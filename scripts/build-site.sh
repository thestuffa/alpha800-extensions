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

# Adds each APK's versionCode and versionName to the published extensions.json, so the installer can tell
# riders when an installed extension has an update.
for apk in "$out"/apk/*.apk; do
  "$tools/aapt2" dump badging "$apk" | head -1 | sed "s|^|$(basename "$apk") |"
done > "$work/versions"
python3 - "$out/extensions.json" "$work/versions" <<'PY'
import json, re, sys
path, versions = sys.argv[1], sys.argv[2]
found = {}
for line in open(versions):
    apk = line.split(" ", 1)[0]
    code = re.search(r"versionCode='(\d+)'", line)
    name = re.search(r"versionName='([^']*)'", line)
    found["apk/" + apk] = (int(code.group(1)), name.group(1) if name else "")
catalog = json.load(open(path))
for e in catalog["extensions"]:
    e["versionCode"], e["versionName"] = found[e["apk"]]
json.dump(catalog, open(path, "w"), indent=2, ensure_ascii=False)
PY
echo "Site in $out:"
ls -l "$out" "$out/apk"
