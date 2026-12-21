import SwiftUI
import AppKit

/// TEMPORARY (branch test only): opens Multiview from Sports and leaves it every way there is, over and over.
@MainActor
enum MultiStress {
    static let server = ProcessInfo.processInfo.environment["ADAMTV_MULTITEST"]
    static let exitNote = Notification.Name("stressExit")
    static var started = false
    static func log(_ s: String) { print("STRESS \(s)"); fflush(stdout) }

    static func run(live: LiveStore, section: @escaping () -> String, open: @escaping ([Channel]) -> Void) async {
        guard server != nil, !started else { return }
        started = true
        while live.channels.isEmpty { log("waiting: loading=\(live.loading) error=\(live.error ?? "-")"); await live.load(force: true); try? await Task.sleep(for: .seconds(2)) }
        log("channels \(live.channels.count)")
        for i in 0..<36 {
            let n = 2 + i % 3
            let wait = [300, 1500, 3000][(i / 4) % 3]
            open(Array(live.channels[(i % 5)..<(i % 5 + n)]))
            try? await Task.sleep(for: .milliseconds(wait))
            let how = i % 4
            log("\(i) open n=\(n) wait=\(wait) fs=\(live.fullScreen) section=\(section()) exit=\(how)")
            switch how {
            case 0: NotificationCenter.default.post(name: exitNote, object: nil)       // Back to guide button / Esc
            case 1: live.fullScreen = false                                            // system full screen ended
            case 2: AppWindow.main?.toggleFullScreen(nil)                              // green button
            default:                                                                   // twice in a row
                NotificationCenter.default.post(name: exitNote, object: nil)
                live.fullScreen = false
            }
            try? await Task.sleep(for: .milliseconds(i % 2 == 0 ? 400 : 2500))
            log("\(i) after: section=\(section()) fs=\(live.fullScreen) current=\(live.current?.name ?? "-")")
        }
        try? await Task.sleep(for: .seconds(2))
        log("DONE"); exit(0)
    }
}
