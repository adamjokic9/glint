# ATV for Windows

The Windows app is the Fire Stick app's own screens and data code (`../android`), compiled for the
desktop with Compose for Desktop. Only the platform parts live here:

- `src/main/kotlin/desktop`: video through libmpv (software renderer into Skia, so menus draw on
  top of the video), settings storage, logins encrypted with Windows DPAPI, the updater (MSI),
  window full screen, the easter egg.
- `src/main/kotlin/shims`: small stand-ins for the Android APIs the shared files call.

A change to a Fire Stick screen ships to Windows too. If a shared file starts using a new Android
API, add a stand-in in `shims` (or move that bit into a platform file) or the Windows build breaks.

Keys: arrows move, Enter = OK, Esc = Back, F11 = full screen. The mouse works too.

Build (Windows, JDK 17+): `scripts/get-libmpv.ps1`, then `gradlew packageMsi`. CI does this in
`.github/workflows/build.yml` and runs a video self test (`ADAMTV_SELFTEST=<file>`).
