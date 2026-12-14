#!/bin/sh
# Downloads XCADEY's SDK release into ./maven, where the build looks for it.
# The SDK is XCADEY's own work and isn't redistributed here.
set -eu
VERSION=0.1.0-rc.1
SHA256=3104e5b65cf146531e1eae3debdf3689f24fa723c6dcd3385243b351df9cb6bd
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
curl -sSfL -o "$tmp/sdk.zip" \
  "https://github.com/XCADEY-Studio/xcadey-sdk/releases/download/v$VERSION/xcadey-sdk-$VERSION.zip"
echo "$SHA256  $tmp/sdk.zip" | shasum -a 256 -c - >/dev/null
unzip -q "$tmp/sdk.zip" "xcadey-sdk-$VERSION/maven/*" -d "$tmp"
rm -rf maven
mv "$tmp/xcadey-sdk-$VERSION/maven" maven
echo "XCADEY SDK $VERSION is in ./maven"
