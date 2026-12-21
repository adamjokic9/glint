import SwiftUI
import AppKit

/// On-screen controls for movies and episodes, drawn over the video. They fade out after a few seconds without the mouse moving.
struct PlayerOverlay: View {
    @ObservedObject var player: MPVPlayer

    @State private var visible = true
    @State private var hideTask: Task<Void, Never>?
    @State private var scrubbing: Double?

    var body: some View {
        ZStack {
            Color.clear.contentShape(Rectangle())
                .onTapGesture(count: 2) { AppWindow.toggleFullScreen() }
                .onTapGesture { player.togglePause(); poke() }

            if player.buffering && player.error == nil {
                ProgressView().controlSize(.large).tint(.white)
            }
            if let err = player.error {
                VStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle").font(.title)
                    Text(err).multilineTextAlignment(.center)
                }
                .foregroundStyle(.white.opacity(0.85))
                .padding(20)
                .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 14))
            }

            VStack(spacing: 0) {
                topBar
                Spacer()
                bottom
            }
            .opacity(visible ? 1 : 0)
            .animation(.easeOut(duration: 0.2), value: visible)
        }
        .onContinuousHover { phase in if case .active = phase { poke() } }
        .onAppear { poke() }
    }

    private var topBar: some View {
        HStack {
            Spacer()
            if player.stats.hasVideo {
                Text(player.stats.detail)
                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                    .padding(.horizontal, 12).padding(.vertical, 6)
                    .background(.ultraThinMaterial.opacity(0.9), in: Capsule())
                    .environment(\.colorScheme, .dark)
            }
        }
        .foregroundStyle(.white)
        .padding(16)
    }

    private var bottom: some View {
        VStack(alignment: .leading, spacing: 12) {
            if player.duration > 0 {
                HStack(spacing: 10) {
                    Text(Self.fmt(scrubbing ?? player.position)).monospacedDigit()
                    Slider(value: Binding(
                        get: { scrubbing ?? player.position },
                        set: { scrubbing = $0 }
                    ), in: 0...max(player.duration, 1)) { editing in
                        if !editing, let s = scrubbing { player.seek(to: s); scrubbing = nil }
                    }
                    .tint(Theme.cyan)
                    Text(Self.fmt(player.duration)).monospacedDigit()
                }
                .font(.caption)
            }

            HStack(spacing: 18) {
                button("gobackward") { player.seek(by: -Double(AppSettings.shared.seekBack)) }
                button(player.paused ? "play.fill" : "pause.fill") { player.togglePause() }
                button("goforward") { player.seek(by: Double(AppSettings.shared.seekForward)) }
                Spacer()
                Image(systemName: player.volume == 0 ? "speaker.slash.fill" : "speaker.wave.2.fill").font(.caption)
                Slider(value: $player.volume, in: 0...130).frame(width: 100).tint(.white)
                button("arrow.up.left.and.arrow.down.right") { AppWindow.toggleFullScreen() }
            }
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 22).padding(.top, 70).padding(.bottom, 18)
        .background(LinearGradient(colors: [.clear, Color(red: 0.02, green: 0.03, blue: 0.08).opacity(0.92)],
                                   startPoint: .top, endPoint: .bottom))
    }

    private func button(_ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: { action(); poke() }) {
            Image(systemName: icon).font(.system(size: 15, weight: .semibold)).frame(width: 30, height: 30).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func poke() {
        visible = true
        hideTask?.cancel()
        hideTask = Task {
            try? await Task.sleep(for: .seconds(3))
            if !Task.isCancelled { visible = false }
        }
    }

    static func fmt(_ t: Double) -> String {
        guard t.isFinite, t > 0 else { return "0:00" }
        let s = Int(t)
        return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
                         : String(format: "%d:%02d", s / 60, s % 60)
    }
}

/// The app's main window, found even when it isn't key (e.g. right after a click on the video).
enum AppWindow {
    static var main: NSWindow? {
        NSApp.keyWindow ?? NSApp.mainWindow ?? NSApp.windows.first { $0.isVisible && $0.canBecomeMain }
    }
    static var isFullScreen: Bool { main?.styleMask.contains(.fullScreen) ?? false }
    static func toggleFullScreen() { main?.toggleFullScreen(nil) }
    static func setFullScreen(_ on: Bool) { if isFullScreen != on { toggleFullScreen() } }

    /// Big enough for the player, channel list, groups and menu side by side, but never bigger
    /// than the screen (90% of it).
    static var comfortableSize: CGSize {
        let screen = NSScreen.main?.visibleFrame.size ?? CGSize(width: 1440, height: 900)
        return CGSize(width: min(1480, screen.width * 0.92), height: min(920, screen.height * 0.92))
    }

    /// Windows saved by older versions may be too small and cut things off: enlarge once, centred.
    static func fitIfTooSmall() {
        DispatchQueue.main.async {
            guard let w = main, !isFullScreen,
                  !UserDefaults.standard.bool(forKey: "fittedWindow1") else { return }
            UserDefaults.standard.set(true, forKey: "fittedWindow1")
            let want = comfortableSize
            guard w.frame.width < want.width - 40 || w.frame.height < want.height - 40,
                  let vis = w.screen?.visibleFrame else { return }
            let size = CGSize(width: max(w.frame.width, want.width), height: max(w.frame.height, want.height))
            let origin = CGPoint(x: vis.midX - size.width / 2, y: vis.midY - size.height / 2)
            w.setFrame(CGRect(origin: origin, size: size), display: true, animate: true)
        }
    }
}
