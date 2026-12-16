import AppKit
import CoreGraphics

/// Refresh rate matching for a TV or external display: while the window is full screen and one
/// stream is playing, the display is switched to a refresh rate that fits the video (50 Hz for
/// 25/50 fps channels, 59.94 Hz for 29.97/59.94, 23.976/24 Hz for films) at the same resolution,
/// so frames are shown evenly instead of with judder. The Mac's built-in screen is left alone.
/// The original mode comes back when full screen ends, playback stops, or the app quits
/// (the change is made for this session only).
@MainActor
final class DisplayRefresh {
    static let shared = DisplayRefresh()

    private struct Entry { weak var player: MPVPlayer?; var fps: Double }
    private var players: [ObjectIdentifier: Entry] = [:]
    /// Display we changed and the mode it had before.
    private var changed: (display: CGDirectDisplayID, original: CGDisplayMode)?
    private var pending: DispatchWorkItem?

    private static let standard: [Double] = [23.976, 24, 25, 29.97, 30, 48, 50, 59.94, 60]

    private init() {
        let nc = NotificationCenter.default
        for name in [NSWindow.didEnterFullScreenNotification, NSWindow.didExitFullScreenNotification,
                     NSWindow.didChangeScreenNotification] {
            nc.addObserver(forName: name, object: nil, queue: .main) { _ in
                MainActor.assumeIsolated { DisplayRefresh.shared.schedule(name == NSWindow.didEnterFullScreenNotification ? 1.0 : 0) }
            }
        }
        nc.addObserver(forName: NSApplication.willTerminateNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { DisplayRefresh.shared.restore() }
        }
    }

    /// A player's frame rate (0 = stopped or not known yet).
    func report(_ player: MPVPlayer, fps: Double) {
        let snapped = Self.snap(fps)
        let id = ObjectIdentifier(player)
        if players[id]?.fps == snapped { return }
        players[id] = Entry(player: player, fps: snapped)
        // Wait for a channel to settle before blanking the TV; go back more slowly so zapping doesn't flicker.
        schedule(snapped > 0 ? 1.2 : 4)
    }

    /// Settings changed.
    func update() { schedule(0) }

    static func snap(_ fps: Double) -> Double {
        guard fps >= 10, fps <= 130, let best = standard.min(by: { abs($0 - fps) < abs($1 - fps) }) else { return 0 }
        return abs(best - fps) / best < 0.012 ? best : 0
    }

    private func schedule(_ delay: Double) {
        pending?.cancel()
        let work = DispatchWorkItem { MainActor.assumeIsolated { DisplayRefresh.shared.apply() } }
        pending = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    private func apply() {
        players = players.filter { $0.value.player != nil }
        let rates = players.values.map(\.fps).filter { $0 > 0 }
        guard AppSettings.shared.matchFrameRate != "off", AppWindow.isFullScreen, rates.count == 1,
              let screen = AppWindow.main?.screen,
              let num = screen.deviceDescription[NSDeviceDescriptionKey("NSScreenNumber")] as? NSNumber
        else { restore(); return }
        let display = CGDirectDisplayID(num.uint32Value)
        guard CGDisplayIsBuiltin(display) == 0 else { restore(); return }
        if let c = changed, c.display != display { restore() }

        let reference = changed?.original ?? CGDisplayCopyDisplayMode(display)
        guard let reference, let target = Self.pick(display: display, like: reference, fps: rates[0]) else { return }
        guard let current = CGDisplayCopyDisplayMode(display) else { return }
        if current.ioDisplayModeID == target.ioDisplayModeID { return }
        if changed == nil { changed = (display, current) }
        setMode(display, target)
    }

    private func restore() {
        guard let c = changed else { return }
        changed = nil
        if let cur = CGDisplayCopyDisplayMode(c.display), cur.ioDisplayModeID == c.original.ioDisplayModeID { return }
        setMode(c.display, c.original)
    }

    private func setMode(_ display: CGDirectDisplayID, _ mode: CGDisplayMode) {
        var config: CGDisplayConfigRef?
        guard CGBeginDisplayConfiguration(&config) == .success else { return }
        CGConfigureDisplayWithDisplayMode(config, display, mode, nil)
        if CGCompleteDisplayConfiguration(config, .forSession) != .success { CGCancelDisplayConfiguration(config) }
    }

    /// Same resolution and scaling as [reference], refresh rate an exact multiple of the video's.
    /// Film (~24 fps) prefers 24 Hz itself; everything else prefers 48–61 Hz (25 fps → 50 Hz).
    /// The reference mode itself wins when it already fits. Nil = nothing fitting.
    private static func pick(display: CGDirectDisplayID, like reference: CGDisplayMode, fps: Double) -> CGDisplayMode? {
        let opts = [kCGDisplayShowDuplicateLowResolutionModes: kCFBooleanTrue] as CFDictionary
        guard let all = CGDisplayCopyAllDisplayModes(display, opts) as? [CGDisplayMode] else { return nil }
        let film = (23.5...24.5).contains(fps)
        struct Cand { let mode: CGDisplayMode; let err: Double; let mult: Int; let rate: Double }
        let cands: [Cand] = all.compactMap { m in
            guard m.width == reference.width, m.height == reference.height,
                  m.pixelWidth == reference.pixelWidth, m.pixelHeight == reference.pixelHeight,
                  m.isUsableForDesktopGUI() else { return nil }
            let r = m.refreshRate
            let k = Int((r / fps).rounded())
            guard r > 0, k >= 1 else { return nil }
            let err = abs(r - Double(k) * fps) / r
            return err <= 0.0025 ? Cand(mode: m, err: err, mult: k, rate: r) : nil
        }
        let exact = cands.filter { $0.err < 0.0005 }
        let pool = exact.isEmpty ? cands : exact
        if let same = pool.first(where: { $0.mode.ioDisplayModeID == reference.ioDisplayModeID }),
           film || (47...61).contains(same.rate) { return same.mode }
        return pool.min { a, b in
            let pa = film || (47...61).contains(a.rate) ? 0 : 1, pb = film || (47...61).contains(b.rate) ? 0 : 1
            if pa != pb { return pa < pb }
            if a.mult != b.mult { return a.mult < b.mult }
            return a.err < b.err
        }?.mode
    }
}
