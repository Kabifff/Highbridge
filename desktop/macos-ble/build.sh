#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
bundle="$here/build/HighbridgeBle.app"
mkdir -p "$bundle/Contents/MacOS"
cp "$here/Info.plist" "$bundle/Contents/Info.plist"
# Built for macOS 12 or newer, like the app (minimumSystemVersion in desktop/build.gradle.kts). Without a target,
# swiftc builds for the Mac it runs on, and the helper wouldn't start on older macOS.
xcrun swiftc -swift-version 5 -O -target "$(uname -m)-apple-macos12.0" -framework CoreBluetooth \
  -Xlinker -sectcreate -Xlinker __TEXT -Xlinker __info_plist -Xlinker "$here/Info.plist" \
  "$here/HighbridgeBle.swift" -o "$bundle/Contents/MacOS/HighbridgeBle"
codesign --force --sign - "$bundle"
"$bundle/Contents/MacOS/HighbridgeBle" --self-test
