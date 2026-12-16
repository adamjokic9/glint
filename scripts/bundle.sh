#!/bin/bash
# Builds a universal (Apple silicon + Intel) AdamTV.app and zips it. Runs on macOS.
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${VERSION:-0.1.0}"
BUILD="${BUILD:-1}"
UPDATE_REPO="${UPDATE_REPO:-adamjokic9/glint}"
# Built-in TMDB key for the Trending rows, from the CI secret TMDB_API_KEY (never committed).
TMDB_KEY_SAFE="$(printf '%s' "${TMDB_API_KEY:-}" | tr -cd 'A-Za-z0-9._-')"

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
  <key>ATVTMDBKey</key><string>${TMDB_KEY_SAFE}</string>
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

# Signing. With MAC_SIGN_P12_B64/MAC_SIGN_PASSWORD (a free self-signed certificate kept in the
# repo's secrets) every build carries the same signature, so macOS remembers what you allowed
# (saved login in the Keychain, folder access) across updates. An ad-hoc signature changes with
# every build, so macOS asked again after each update. Without the secrets: ad-hoc, as before.
if [ -n "${MAC_SIGN_P12_B64:-}" ] && [ -n "${MAC_SIGN_PASSWORD:-}" ]; then
  KC="$PWD/dist/sign.keychain-db"; KCPW=$(uuidgen)
  echo "$MAC_SIGN_P12_B64" | base64 --decode > dist/sign.p12
  security create-keychain -p "$KCPW" "$KC"
  security set-keychain-settings "$KC"
  security unlock-keychain -p "$KCPW" "$KC"
  security import dist/sign.p12 -k "$KC" -P "$MAC_SIGN_PASSWORD" -T /usr/bin/codesign
  security set-key-partition-list -S apple-tool:,apple: -s -k "$KCPW" "$KC" >/dev/null
  security list-keychains -d user -s "$KC" $(security list-keychains -d user | tr -d '"')
  rm -f dist/sign.p12
  codesign --force --deep --keychain "$KC" --sign "ATV Self-Signed Code Signing" "$APP"
  codesign -d -r- "$APP" 2>&1 | grep designated || true
  security delete-keychain "$KC" || true
else
  codesign --force --deep --sign - "$APP"
fi
(cd dist && ditto -c -k --keepParent AdamTV.app AdamTV.zip)
du -sh "$APP" dist/AdamTV.zip
