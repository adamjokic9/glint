import SwiftUI
import AppKit

/// On-screen controls drawn over the video. They fade out after a few seconds without the mouse moving.
struct PlayerOverlay: View {
    @ObservedObject var player: MPVPlayer
    let isLive: Bool
    var onExpand: (() -> Void)? = nil

    @State private var visible = true
    @State private var hideTask: Task<Void, Never>?
    @State private var scrubbing: Double?

    var body: some View {
        ZStack {
            Color.clear.contentShape(Rectangle())
                .onTapGesture(count: 2) { toggleFullScreen() }
                .onTapGesture { if !isLive { player.togglePause() }; poke() }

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
                .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 12))
            }

            VStack {
                if player.stats.hasVideo {
                    HStack {
                        Spacer()
                        Text(player.stats.detail)
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.white.opacity(0.9))
                            .padding(.horizontal, 10).padding(.vertical, 5)
                            .background(.black.opacity(0.55), in: Capsule())
                    }
                    .padding(12)
                }
                Spacer()
                bar
            }
            .opacity(visible ? 1 : 0)
            .animation(.easeOut(duration: 0.2), value: visible)
        }
        .onContinuousHover { phase in if case .active = phase { poke() } }
        .onAppear { poke() }
    }

    private var bar: some View {
        VStack(spacing: 6) {
            if !isLive && player.duration > 0 {
                HStack(spacing: 10) {
                    Text(Self.fmt(scrubbing ?? player.position)).monospacedDigit()
                    Slider(value: Binding(
                        get: { scrubbing ?? player.position },
                        set: { scrubbing = $0 }
                    ), in: 0...max(player.duration, 1)) { editing in
                        if !editing, let s = scrubbing { player.seek(to: s); scrubbing = nil }
                    }
                    .tint(Theme.accent)
                    Text(Self.fmt(player.duration)).monospacedDigit()
                }
                .font(.caption)
            }
            HStack(spacing: 18) {
                if !isLive {
                    button("gobackward.10") { player.seek(by: -10) }
                }
                button(player.paused ? "play.fill" : "pause.fill") { player.togglePause() }
                if !isLive {
                    button("goforward.30") { player.seek(by: 30) }
                } else {
                    HStack(spacing: 5) {
                        Circle().fill(.red).frame(width: 7, height: 7)
                        Text("LIVE").font(.caption.weight(.bold))
                    }
                }
                Spacer()
                Image(systemName: player.volume == 0 ? "speaker.slash.fill" : "speaker.wave.2.fill").font(.caption)
                Slider(value: $player.volume, in: 0...130).frame(width: 100).tint(.white)
                if let onExpand { button("rectangle.expand.vertical") { onExpand() } }
                button("arrow.up.left.and.arrow.down.right") { toggleFullScreen() }
            }
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 16).padding(.vertical, 12)
        .background(LinearGradient(colors: [.clear, .black.opacity(0.75)], startPoint: .top, endPoint: .bottom))
    }

    private func button(_ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: { action(); poke() }) {
            Image(systemName: icon).font(.system(size: 15, weight: .semibold)).frame(width: 28, height: 28).contentShape(Rectangle())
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

    private func toggleFullScreen() { NSApp.keyWindow?.toggleFullScreen(nil) }

    static func fmt(_ t: Double) -> String {
        guard t.isFinite, t > 0 else { return "0:00" }
        let s = Int(t)
        return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
                         : String(format: "%d:%02d", s / 60, s % 60)
    }
}
