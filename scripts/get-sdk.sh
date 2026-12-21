#!/bin/sh
# Downloads XCADEY's SDK release into ./maven, where the build looks for it.
# The SDK is XCADEY's own work and isn't redistributed here.
set -eu
VERSION=0.1.0-rc.3
SHA256=11d822db5706c9860aa7ade5de655e9a08297ca0a947e44bb9feded6031e9ec1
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
