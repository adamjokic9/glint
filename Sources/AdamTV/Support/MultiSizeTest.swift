import SwiftUI
import AppKit

/// TEMPORARY (branch test only)
struct MultiSizeTest: View {
    static let server = ProcessInfo.processInfo.environment["ADAMTV_MULTITEST"]
    @StateObject private var model = MultiViewModel()
    @StateObject private var store: LiveStore

    init(api: XtreamAPI) { _store = StateObject(wrappedValue: LiveStore(api: api)) }

    var body: some View {
        MultiView(model: model, store: store, onPick: { _ in }, onExit: {})
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .task { await run() }
    }

    private func shot(_ n: String) {
        let p = Process(); p.executableURL = URL(fileURLWithPath: "/usr/sbin/screencapture")
        p.arguments = ["-x", "-t", "jpg", "shots/\(n).jpg"]; try? p.run(); p.waitUntilExit()
        print("MSIZE shot \(n) \(p.terminationStatus) players \(model.tiles.map { "\($0.player.stats.width) \($0.player.error ?? "-")" })"); fflush(stdout)
    }
    private func wait(_ s: Double) async { try? await Task.sleep(for: .seconds(s)) }

    @MainActor private func run() async {
        await store.load()
        AppWindow.setFullScreen(true)
        model.start(with: Array(store.channels.prefix(2)), api: store.api)
        AppSettings.shared.multiSmallSpot = 4
        await wait(6); shot("m1-equal")
        model.resize(.larger); await wait(2); shot("m2-larger")
        model.resize(.full); await wait(1); shot("m3-full")
        AppSettings.shared.multiSmallSpot = 3; await wait(1); shot("m4-bottom-left")
        model.resize(.full, model.tiles[1].id); AppSettings.shared.multiSmallSpot = 2; await wait(4); shot("m5-swapped-top-right-chrome-hidden")
        model.resize(.equal); await wait(1); shot("m6-equal")
        print("MSIZE DONE"); fflush(stdout); exit(0)
    }
}
