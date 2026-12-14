#!/bin/bash
# Builds a universal (Apple silicon + Intel) Glint.app and zips it. Runs on macOS.
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${VERSION:-0.1.0}"
BUILD="${BUILD:-1}"

swift build -c release --arch arm64 --arch x86_64
BIN=".build/apple/Products/Release/Glint"

APP="dist/Glint.app"
rm -rf dist && mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
cp "$BIN" "$APP/Contents/MacOS/Glint"
strip -x "$APP/Contents/MacOS/Glint" || true

# mpv and FFmpeg are linked statically; make sure nothing expects an embedded framework.
if otool -L "$APP/Contents/MacOS/Glint" | grep -q "@rpath"; then
  echo "Unexpected @rpath dependency:"; otool -L "$APP/Contents/MacOS/Glint" | grep "@rpath"; exit 1
fi

cat > "$APP/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>Glint</string>
  <key>CFBundleDisplayName</key><string>Glint</string>
  <key>CFBundleIdentifier</key><string>app.glint.iptv</string>
  <key>CFBundleExecutable</key><string>Glint</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>${VERSION}</string>
  <key>CFBundleVersion</key><string>${BUILD}</string>
  <key>LSMinimumSystemVersion</key><string>14.0</string>
  <key>LSApplicationCategoryType</key><string>public.app-category.entertainment</string>
  <key>NSHighResolutionCapable</key><true/>
  <key>NSPrincipalClass</key><string>NSApplication</string>
  <!-- Most IPTV servers use plain http, so allow it. -->
  <key>NSAppTransportSecurity</key>
  <dict><key>NSAllowsArbitraryLoads</key><true/></dict>
</dict>
</plist>
PLIST

# Ad-hoc signature so macOS will run it (right-click > Open the first time).
codesign --force --deep --sign - "$APP"
(cd dist && ditto -c -k --keepParent Glint.app Glint.zip)
du -sh "$APP" dist/Glint.zip
