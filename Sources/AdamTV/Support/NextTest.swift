import SwiftUI
import AppKit

struct NextTestView: View {
    let api = try! XtreamAPI(credentials: Credentials(server: "http://127.0.0.1:8099", username: "u", password: "p"))
    @StateObject private var library = Library()
    @StateObject private var playback = Playback()
    var body: some View {
        Color.gray
        .overlay {
            if let r = playback.request {
                VODPlayer(api: api, request: r, onNext: { playback.request = $0 }) { playback.request = nil }
                    .transition(.opacity)
            }
        }
        .environmentObject(library)
        .task { await run() }
    }
    private func shot(_ n: String) {
        let p = Process(); p.executableURL = URL(fileURLWithPath: "/usr/sbin/screencapture"); p.arguments = ["-x", "-t", "jpg", "shots/\(n).jpg"]
        try? p.run(); p.waitUntilExit()
    }
    private func key(_ s: String, _ code: UInt16) {
        NSApp.activate(ignoringOtherApps: true)
        for t in [NSEvent.EventType.keyDown, .keyUp] {
            NSApp.postEvent(NSEvent.keyEvent(with: t, location: .zero, modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime,
                windowNumber: AppWindow.main?.windowNumber ?? 0, context: nil, characters: s, charactersIgnoringModifiers: s, isARepeat: false, keyCode: code)!, atStart: false)
        }
    }
    private func wait(_ s: Double) async { try? await Task.sleep(for: .seconds(s)) }
    private func say(_ s: String) {
        print("NEXT \(s): request \(playback.request?.id ?? "none") | " + library.history.map { "\($0.key) '\($0.title)' '\($0.subtitle)' \(Int($0.position))/\(Int($0.duration))" }.joined(separator: ", ")); fflush(stdout)
    }
    private func run() async {
        library.saveResume("ep.901", seconds: 109, duration: 120)
        library.saveResume("ep.902", seconds: 20, duration: 120)
        let item = HistoryItem(kind: .episode, streamId: "901", ext: "mp4", title: "Test Show", subtitle: "S1 E1 · The Beginning", image: "", seriesId: "7")
        playback.request = PlayRequest(url: api.streamURL("series", "901", "mp4"), item: item)
        await wait(5); shot("1-credits"); say("credits")
        await wait(13); shot("2-ended"); say("ended")
        key("\r", 36)
        await wait(6); shot("3-next"); say("after Return")
        let ok = playback.request?.id == "ep.902" && library.history.first?.key == "ep.902" && (library.history.last?.progress ?? 0) >= 1
        await wait(28)   // past a 30 s save
        key("\u{1b}", 53); await wait(2); say("after Esc")   // position saved on close shows that it was playing
        let h = library.history.first
        print(ok && playback.request == nil && (h?.position ?? 0) > 23 && (h?.position ?? 0) < 110 && library.history.last?.progress == 1 ? "NEXT PASS" : "NEXT FAIL"); fflush(stdout); exit(0)
    }
}
