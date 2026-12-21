import SwiftUI

struct QualityBadge: View {
    let stats: StreamStats

    var body: some View {
        HStack(spacing: 4) {
            Text(stats.tier).font(.system(size: 9, weight: .heavy))
            Text(stats.short).font(.system(size: 10, weight: .medium).monospacedDigit())
        }
        .padding(.horizontal, 6).padding(.vertical, 2)
        .foregroundStyle(color)
        .background(color.opacity(0.15), in: RoundedRectangle(cornerRadius: 5))
    }

    private var color: Color {
        switch stats.height {
        case 1000...: return Color(red: 0.45, green: 0.85, blue: 0.6)
        case 700...: return Theme.accent
        default: return .orange
        }
    }
}

struct PingBadge: View {
    let ms: Double

    var body: some View {
        HStack(spacing: 4) {
            Circle().fill(Self.color(ms)).frame(width: 6, height: 6)
            Text(ms < 0 ? "no reply" : "\(Int(ms)) ms").font(.system(size: 10).monospacedDigit())
                .foregroundStyle(Theme.textDim)
        }
    }

    static func color(_ ms: Double) -> Color {
        switch ms {
        case ..<0: return .red
        case ..<400: return .green
        case ..<1000: return .yellow
        default: return .orange
        }
    }
}

/// Buffering spinner, error and stream info over the guide preview.
struct PreviewStatus: View {
    @ObservedObject var player: MPVPlayer

    var body: some View {
        ZStack {
            if player.buffering && player.error == nil { ProgressView().tint(.white) }
            if let e = player.error {
                Text(e).font(.caption).foregroundStyle(.white).multilineTextAlignment(.center).padding(8)
                    .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 8)).padding(8)
            }
            VStack {
                HStack {
                    HStack(spacing: 5) {
                        Circle().fill(.white).frame(width: 6, height: 6)
                        Text("LIVE").font(.system(size: 10, weight: .heavy))
                    }
                    .padding(.horizontal, 7).padding(.vertical, 4)
                    .background(Color(red: 0.9, green: 0.28, blue: 0.3), in: RoundedRectangle(cornerRadius: 6))
                    Spacer()
                    if player.stats.hasVideo {
                        Text(player.stats.short).font(.system(size: 10, weight: .semibold).monospacedDigit())
                            .padding(.horizontal, 7).padding(.vertical, 4)
                            .background(.black.opacity(0.5), in: Capsule())
                    }
                }
                Spacer()
            }
            .foregroundStyle(.white)
            .padding(8)
        }
        .allowsHitTesting(false)
    }
}
