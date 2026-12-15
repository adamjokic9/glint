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
        GeometryReader { g in
            ZStack {
                Color.black
                VideoSurface(player: player)
            }
            // Same pattern as Live TV: a 16:9 pane that becomes the whole screen.
            .aspectRatio(full ? g.size.width / max(g.size.height, 1) : 16/9, contentMode: .fit)
            .padding(full ? 0 : 40)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(Color.gray.opacity(0.2))
        .ignoresSafeArea(.all, edges: full ? .all : [])
        .task { await run() }
    }

    @MainActor private func run() async {
        var last = (w: 0, h: 0, light: 0.0)
        var draws = 0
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
}
