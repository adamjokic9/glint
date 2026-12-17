import SwiftUI

/// Subtitles panel: which track shows, and its timing (mpv sub-delay). Used by the Live TV full
/// screen player and by the movie/episode player.
struct SubtitleControls: View {
    @ObservedObject var player: MPVPlayer
    @ObservedObject private var settings = AppSettings.shared
    var onClose: (() -> Void)? = nil
    @State private var track = ""

    static let step = 0.25

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Subtitles").font(.system(size: 15, weight: .bold))
                Spacer()
                if let onClose {
                    Button { onClose() } label: { Image(systemName: "xmark").font(.system(size: 11, weight: .bold)) }
                        .buttonStyle(.plain).help("Close (Esc)")
                }
            }
            HStack(spacing: 10) {
                Text("Track").foregroundStyle(.white.opacity(0.65)).frame(width: 56, alignment: .leading)
                Text(track).fontWeight(.semibold).lineLimit(1)
                Spacer(minLength: 8)
                pill("Change") {
                    track = player.cycleSubtitles().replacingOccurrences(of: "Subtitles: ", with: "")
                }
            }
            HStack(spacing: 10) {
                Text("Timing").foregroundStyle(.white.opacity(0.65)).frame(width: 56, alignment: .leading)
                Text(Self.label(settings.subtitleDelay)).fontWeight(.semibold).monospacedDigit()
                Spacer(minLength: 8)
                pill("−") { player.setSubtitleDelay(settings.subtitleDelay - Self.step) }.help("Earlier (←)")
                pill("Reset") { player.setSubtitleDelay(0) }
                pill("+") { player.setSubtitleDelay(settings.subtitleDelay + Self.step) }.help("Later (→)")
            }
            Text("Captions come after the speech? Press −. Before it? Press +.")
                .font(.system(size: 11)).foregroundStyle(.white.opacity(0.5))
        }
        .font(.system(size: 13))
        .foregroundStyle(.white)
        .padding(16)
        .frame(width: 400)
        .background(Color(red: 0.04, green: 0.06, blue: 0.15).opacity(0.92), in: RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(.white.opacity(0.12)))
        .environment(\.colorScheme, .dark)
        .onAppear { track = player.subtitleLabel() }
    }

    private func pill(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).font(.system(size: 12, weight: .semibold))
                .padding(.horizontal, 10).padding(.vertical, 5)
                .background(.white.opacity(0.12), in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .focusable(false)
    }

    /// "0.0 s", "+0.5 s (later)", "−1.25 s (earlier)".
    static func label(_ v: Double) -> String {
        if abs(v) < 0.001 { return "0.0 s" }
        let a = abs(v)
        let num = abs((a * 10).rounded() - a * 10) < 0.000_1 ? String(format: "%.1f", a) : String(format: "%.2f", a)
        return v > 0 ? "+\(num) s (later)" : "−\(num) s (earlier)"
    }
}
