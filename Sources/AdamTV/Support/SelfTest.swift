import SwiftUI
import AppKit

/// CI-only check that video really reaches the screen, windowed and in full screen.
/// Run with ADAMTV_SELFTEST=/path/to/image.png; prints SELFTEST PASS/FAIL and exits.
enum SelfTest {
    static var mediaPath: String? { ProcessInfo.processInfo.environment["ADAMTV_SELFTEST"] }
}

struct SelfTestView: View {
    let path: String
    @StateObject private var player = MPVPlayer()
    @State private var full = false

    var body: some View {
        // Same as the Live TV Guide: a small preview, then a *different* full-screen view takes over
        // the same player (the case that went black for Adam).
        Group {
            if full {
                ZStack { Color.black; VideoSurface(player: player) }
            } else {
                VStack {
                    ZStack { Color.black; VideoSurface(player: player) }
                        .aspectRatio(16/9, contentMode: .fit).frame(height: 300)
                    Spacer()
                }
                .padding(40)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color.gray.opacity(0.2))
        .ignoresSafeArea(.all, edges: full ? .all : [])
        .task { await run() }
    }

    @MainActor private func run() async {
        var last = (w: 0, h: 0, light: 0.0)
        var draws = 0
        if path.hasPrefix("http") { await runRewind(); return }
        MPVVideoLayer.probe = { w, h, light in DispatchQueue.main.async { last = (w, h, light); draws += 1 } }
        player.prop("loop-file", "inf")
        player.loadRaw(path)
        try? await Task.sleep(for: .seconds(5))
        let windowed = last
        print("SELFTEST info: \(MPVVideoLayer.probeInfo) video \(player.stats.width)x\(player.stats.height) error \(player.error ?? "none") draws \(draws)")
        print("SELFTEST windowed: \(windowed.w)x\(windowed.h) brightness \(String(format: "%.2f", windowed.light))")

        full = true
        AppWindow.setFullScreen(true)
        try? await Task.sleep(for: .seconds(12))
        let fs = last
        let screen = (AppWindow.main?.screen ?? NSScreen.main).map { s in
            (w: Int(s.frame.width * s.backingScaleFactor), h: Int(s.frame.height * s.backingScaleFactor)) } ?? (w: 0, h: 0)
        print("SELFTEST fullscreen: \(fs.w)x\(fs.h) brightness \(String(format: "%.2f", fs.light)) screen \(screen.w)x\(screen.h) windowFS \(AppWindow.isFullScreen)")

        print("SELFTEST frames drawn: \(draws)")
        // CI Macs have no GPU (software OpenGL), so frame rate isn't checked here, only that frames arrive.
        let ok = draws > 1 && windowed.light > 0.05 && fs.light > 0.05 && fs.w >= screen.w * 9 / 10 && fs.h >= screen.h * 9 / 10
        print(ok ? "SELFTEST PASS" : "SELFTEST FAIL")
        fflush(stdout)
        exit(ok ? 0 : 1)
    }

    /// With the address of a live channel instead of a file: pauses it, rewinds it and goes back to live.
    @MainActor private func runRewind() async {
        var ok = true
        func check(_ what: String, _ good: Bool) {
            ok = ok && good
            let r = player.rewind ?? RewindState()
            print("SELFTEST rewind \(good ? "ok  " : "BAD ") \(what): at \(String(format: "%.1f", player.position)) behind \(String(format: "%.1f", r.behind)) of \(String(format: "%.1f", r.live - r.start)) s, error \(player.error ?? "none")")
        }
        func wait(_ s: Double) async { try? await Task.sleep(for: .seconds(s)) }
        player.load(URL(string: path)!, live: true, canRewind: true)
        await wait(20)
        check("plays live", player.position > 10 && player.rewind != nil && !player.behindLive)
        _ = player.pauseLive()
        await wait(1)
        let at = player.position
        await wait(9)
        check("stays paused", player.paused && abs(player.position - at) < 0.3 && (player.rewind?.behind ?? 0) > 8)
        _ = player.pauseLive()
        await wait(4)
        check("carries on from there", !player.paused && player.position > at + 2 && player.position < at + 6 && player.behindLive)
        let from = player.position
        _ = player.skipLive(-5); _ = player.skipLive(-5)
        await wait(2)
        check("two presses go back 10 s", player.position > from - 10.5 && player.position < from - 6)
        _ = player.skipLive(-1000)
        await wait(2)
        check("stops at the start", player.position < 5 && player.error == nil)
        player.goLive()
        await wait(4)
        check("goes to live", !player.behindLive && player.position > at + 15 && (player.rewind?.behind ?? 9) < 1)
        print(ok ? "SELFTEST PASS" : "SELFTEST FAIL")
        fflush(stdout)
        exit(ok ? 0 : 1)
    }
}
