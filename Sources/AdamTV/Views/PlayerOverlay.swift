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
                VStack(spacing: 10) {
                    ProgressView().controlSize(.large).tint(.white)
                    if player.stallPercent > 0 && player.stallPercent < 100 {
                        Text("Loading… \(player.stallPercent)%").font(.callout.monospacedDigit()).foregroundStyle(.white.opacity(0.85))
                    }
                }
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
                    SeekBar(position: player.position, loaded: player.loadedTo, duration: player.duration, scrubbing: $scrubbing) {
                        player.seek(to: $0)
                    }
                    Text(Self.fmt(player.duration)).monospacedDigit()
                }
                .font(.caption)
            }

            HStack(spacing: 18) {
                button("gobackward") { player.seek(by: -Double(AppSettings.shared.seekBack)) }
                button(player.paused ? "play.fill" : "pause.fill") { player.togglePause() }
                button("goforward") { player.seek(by: Double(AppSettings.shared.seekForward)) }
                if player.loadedTo > player.position + 1 {
                    Text("\(Self.fmt(player.loadedTo - player.position)) loaded ahead")
                        .font(.caption.monospacedDigit()).foregroundStyle(.white.opacity(0.65))
                }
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

/// Seek bar with the loaded part of the movie in light grey behind the played part, like YouTube's.
struct SeekBar: View {
    let position: Double
    let loaded: Double
    let duration: Double
    @Binding var scrubbing: Double?
    let onSeek: (Double) -> Void
    @State private var hovering = false

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let at = w * part(scrubbing ?? position)
            ZStack(alignment: .leading) {
                Capsule().fill(.white.opacity(0.2)).frame(height: 5)
                Capsule().fill(.white.opacity(0.45)).frame(width: w * part(max(loaded, position)), height: 5)
                Capsule().fill(Theme.cyan).frame(width: at, height: 5)
                Circle().fill(.white).shadow(radius: 2)
                    .frame(width: 14, height: 14)
                    .scaleEffect(hovering || scrubbing != nil ? 1.15 : 1)
                    .offset(x: min(max(at - 7, 0), max(w - 14, 0)))
            }
            .frame(maxHeight: .infinity)
            .contentShape(Rectangle())
            .onHover { hovering = $0 }
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { scrubbing = time(at: $0.location.x, width: w) }
                .onEnded { onSeek(time(at: $0.location.x, width: w)); scrubbing = nil })
        }
        .frame(height: 20)
        .accessibilityRepresentation {
            Slider(value: Binding(get: { position }, set: { onSeek($0) }), in: 0...max(duration, 1)) { Text("Position") }
        }
    }

    private func part(_ t: Double) -> Double { duration > 0 ? min(max(t / duration, 0), 1) : 0 }
    private func time(at x: CGFloat, width: CGFloat) -> Double { duration * min(max(Double(x / max(width, 1)), 0), 1) }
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
