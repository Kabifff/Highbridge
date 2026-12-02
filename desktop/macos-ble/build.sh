#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
bundle="$here/../resources/macos/HighbridgeBle.app"
mkdir -p "$bundle/Contents/MacOS"
cp "$here/Info.plist" "$bundle/Contents/Info.plist"
xcrun swiftc -swift-version 5 -O -framework CoreBluetooth \
  -Xlinker -sectcreate -Xlinker __TEXT -Xlinker __info_plist -Xlinker "$here/Info.plist" \
  "$here/HighbridgeBle.swift" -o "$bundle/Contents/MacOS/HighbridgeBle"
codesign --force --sign - "$bundle"
"$bundle/Contents/MacOS/HighbridgeBle" --self-test
