# AdamTV

A fast, lightweight IPTV player for macOS that signs in with Xtream Codes.

- **Live TV** with categories, favorites, search, now/next info and quick channel switching
- **TV guide** timeline grid
- **Movies and series** with posters, seasons, episodes and resume
- Native SwiftUI + AVKit. No ads, no tracking. Login is kept in the macOS Keychain.

## Install

1. Open the repo's **Releases** page and download `AdamTV.zip` from the `latest` release.
2. Unzip it and drag **AdamTV** into **Applications**.
3. The first time, right-click AdamTV and choose **Open** (the app isn't signed with a paid Apple developer account).

Requires macOS 14 Sonoma or later. Works on Apple silicon and Intel Macs.

## Keyboard

| Keys | Action |
| --- | --- |
| ⌘1 – ⌘5 | Live TV, TV Guide, Movies, Series, History |
| ↑ ↓ in the channel list | Zap through channels |
| ⌘↑ / ⌘↓ | Next / previous channel |
| ⌘L | Last channel |
| ⌘D | Favorite current channel |
| ⌘E | Expand player |
| ⌘← / ⌘→ | Move TV guide by an hour |

## Build

Every push to `main` builds the app on GitHub Actions. To build locally on a Mac with Xcode 16+:

```
./scripts/bundle.sh   # produces dist/AdamTV.app and dist/AdamTV.zip
```
