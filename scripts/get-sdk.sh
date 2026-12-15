#!/bin/sh
# Downloads XCADEY's SDK release into ./maven, where the build looks for it.
# The SDK is XCADEY's own work and isn't redistributed here.
set -eu
VERSION=0.1.0-rc.2
SHA256=339687047299a307c31f4f514aec90f6468352d6cae1bbe90d8cf6cb9865663f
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
