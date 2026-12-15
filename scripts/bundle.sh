#!/bin/bash
# Builds a universal (Apple silicon + Intel) AdamTV.app and zips it. Runs on macOS.
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${VERSION:-0.1.0}"
BUILD="${BUILD:-1}"
UPDATE_REPO="${UPDATE_REPO:-adamjokic9/glint}"

swift build -c release --arch arm64 --arch x86_64
BIN=".build/apple/Products/Release/AdamTV"

APP="dist/AdamTV.app"
rm -rf dist && mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
cp "$BIN" "$APP/Contents/MacOS/AdamTV"
strip -x "$APP/Contents/MacOS/AdamTV" || true
cp assets/egg.jpg "$APP/Contents/Resources/egg.jpg"
cp assets/egg.m4a "$APP/Contents/Resources/egg.m4a"

# mpv and FFmpeg are linked statically; make sure nothing expects an embedded framework.
if otool -L "$APP/Contents/MacOS/AdamTV" | grep -q "@rpath"; then
  echo "Unexpected @rpath dependency:"; otool -L "$APP/Contents/MacOS/AdamTV" | grep "@rpath"; exit 1
fi

# App icon: build AppIcon.icns from the 1024px master.
ICONSET="dist/AppIcon.iconset"
mkdir -p "$ICONSET"
for sz in 16 32 128 256 512; do
  sips -z $sz $sz assets/AppIcon.png --out "$ICONSET/icon_${sz}x${sz}.png" >/dev/null
  sips -z $((sz*2)) $((sz*2)) assets/AppIcon.png --out "$ICONSET/icon_${sz}x${sz}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o "$APP/Contents/Resources/AppIcon.icns"
rm -rf "$ICONSET"

cat > "$APP/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <!-- Shown as "ATV" (menu bar, Dock, Finder, Launchpad). The file stays AdamTV.app and the
       bundle id stays the same so updates, logins and favourites carry over. -->
  <key>CFBundleName</key><string>ATV</string>
  <key>CFBundleDisplayName</key><string>ATV</string>
  <key>LSHasLocalizedDisplayName</key><true/>
  <!-- Kept from the old name so the saved login and favorites carry over. -->
  <key>CFBundleIdentifier</key><string>app.glint.iptv</string>
  <key>CFBundleExecutable</key><string>AdamTV</string>
  <key>CFBundleIconFile</key><string>AppIcon</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>${VERSION}</string>
  <key>CFBundleVersion</key><string>${BUILD}</string>
  <key>AdamTVUpdateRepo</key><string>${UPDATE_REPO}</string>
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

# Localized display name so Finder and the Dock show "ATV" for AdamTV.app.
mkdir -p "$APP/Contents/Resources/en.lproj"
printf '"CFBundleDisplayName" = "ATV";\n"CFBundleName" = "ATV";\n' > "$APP/Contents/Resources/en.lproj/InfoPlist.strings"

# Ad-hoc signature so macOS will run it (right-click > Open the first time).
codesign --force --deep --sign - "$APP"
(cd dist && ditto -c -k --keepParent AdamTV.app AdamTV.zip)
du -sh "$APP" dist/AdamTV.zip
