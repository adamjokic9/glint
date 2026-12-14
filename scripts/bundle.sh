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

# Embed any dynamic frameworks the build produced (most of mpv/FFmpeg links statically).
mkdir -p "$APP/Contents/Frameworks"
for fw in .build/apple/Products/Release/*.framework; do
  [ -e "$fw" ] && cp -R "$fw" "$APP/Contents/Frameworks/"
done
install_name_tool -add_rpath @executable_path/../Frameworks "$APP/Contents/MacOS/Glint" 2>/dev/null || true
echo "Linked libraries:"; otool -L "$APP/Contents/MacOS/Glint"
ls "$APP/Contents/Frameworks"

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
