import SwiftUI

/// Big background picture for Home and the series page. Uses the provider's wide backdrop when
/// there is one; otherwise a blurred, zoomed-in poster so the page never looks empty.
struct Backdrop: View {
    let backdrop: String
    let poster: String

    var body: some View {
        GeometryReader { g in
            ZStack {
                if !backdrop.isEmpty {
                    RemoteImage(url: backdrop, maxPixel: 1600, contentMode: .fill)
                } else if !poster.isEmpty {
                    RemoteImage(url: poster, maxPixel: 500, contentMode: .fill)
                        .blur(radius: 40).scaleEffect(1.3).opacity(0.75)
                }
            }
            .frame(width: g.size.width, height: g.size.height)
            .clipped()
            .overlay {
                // Fade into the page on the left (behind the text) and at the bottom (behind the rows).
                LinearGradient(stops: [.init(color: Theme.background, location: 0),
                                       .init(color: Theme.background.opacity(0.9), location: 0.3),
                                       .init(color: Theme.background.opacity(0.3), location: 0.6),
                                       .init(color: .clear, location: 0.8)],
                               startPoint: .leading, endPoint: .trailing)
            }
            .overlay {
                LinearGradient(stops: [.init(color: Theme.background, location: 0),
                                       .init(color: .clear, location: 0.5)],
                               startPoint: .bottom, endPoint: .top)
            }
        }
        .allowsHitTesting(false)
    }
}

/// Home: what you were watching, big, then Continue watching and Recent channels.
struct HomeView: View {
    let api: XtreamAPI
    @ObservedObject var live: LiveStore
    var onPlayChannel: (HistoryItem) -> Void
    var onOpen: (AppSection) -> Void
    @EnvironmentObject var library: Library
    @EnvironmentObject var playback: Playback
    @State private var backdrop = ""

    var body: some View {
        let history = library.history
        let continuing = history.filter(\.inProgress)
        let channels = history.filter { $0.kind == .live }
        let hero = continuing.first ?? history.first(where: { $0.kind != .live })

        ZStack(alignment: .topLeading) {
            if let hero {
                Backdrop(backdrop: backdrop, poster: hero.image)
                    .frame(height: 560)
                    .frame(maxWidth: .infinity, alignment: .top)
                    .task(id: hero.key) { await loadBackdrop(hero) }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 26) {
                    if let hero { heroCopy(hero) } else { welcome }

                    if !continuing.isEmpty {
                        row("Continue watching") {
                            ForEach(continuing.prefix(12)) { item in
                                Button { play(item) } label: { WideContinueCard(item: item) }
                                    .buttonStyle(.plain)
                                    .contextMenu { remove(item) }
                            }
                        }
                    }
                    if !channels.isEmpty {
                        row("Recent channels") {
                            ForEach(channels.prefix(12)) { item in
                                Button { onPlayChannel(item) } label: { channelCard(item) }
                                    .buttonStyle(.plain)
                                    .contextMenu { remove(item) }
                            }
                        }
                    }
                }
                .padding(.horizontal, 36).padding(.top, 34).padding(.bottom, 28)
            }
        }
    }

    // MARK: Pieces

    private func heroCopy(_ item: HistoryItem) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(item.inProgress ? "CONTINUE WATCHING" : "LAST WATCHED")
                .font(.system(size: 11, weight: .heavy)).tracking(1.6).foregroundStyle(Theme.label)
            Text(item.title).font(.system(size: 46, weight: .heavy)).tracking(-0.8).lineLimit(2)
            Text(item.subtitle).font(.system(size: 15, weight: .medium)).foregroundStyle(Theme.text.opacity(0.75))
            if item.inProgress {
                HStack(spacing: 12) {
                    GradientBar(value: item.progress, height: 4).frame(width: 260)
                    Text(Self.left(item)).font(.system(size: 12)).foregroundStyle(Theme.textDim)
                }
                .padding(.top, 4)
            }
            HStack(spacing: 10) {
                Button { play(item) } label: {
                    Label(item.inProgress ? "Resume" : "Play", systemImage: "play.fill")
                        .font(.system(size: 14, weight: .bold))
                        .padding(.horizontal, 22).frame(height: 42)
                        .background(Theme.gradient, in: Capsule())
                        .shadow(color: Theme.violet.opacity(0.45), radius: 12, y: 6)
                }
                .buttonStyle(.plain)
                Button { onOpen(item.kind == .movie ? .movies : .series) } label: {
                    Label(item.kind == .movie ? "Movies" : "Series", systemImage: item.kind == .movie ? "film" : "play.square.stack")
                        .font(.system(size: 14, weight: .semibold))
                        .padding(.horizontal, 20).frame(height: 42)
                        .background(Theme.surfaceHigh, in: Capsule())
                        .overlay(Capsule().stroke(Theme.stroke))
                }
                .buttonStyle(.plain)
            }
            .padding(.top, 10)
        }
        .frame(maxWidth: 560, alignment: .leading)
        .frame(minHeight: 330, alignment: .top)
    }

    private var welcome: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Welcome to ATV").font(.system(size: 42, weight: .heavy)).tracking(-0.6)
            Text("Channels, movies and episodes you watch will show up here so you can pick up where you left off.")
                .foregroundStyle(Theme.textDim).frame(maxWidth: 480, alignment: .leading)
            Button { onOpen(.live) } label: {
                Label("Open the Live TV Guide", systemImage: "dot.radiowaves.left.and.right")
                    .font(.system(size: 14, weight: .bold))
                    .padding(.horizontal, 22).frame(height: 42)
                    .background(Theme.gradient, in: Capsule())
            }
            .buttonStyle(.plain).padding(.top, 8)
        }
        .frame(minHeight: 260, alignment: .center)
    }

    private func row<C: View>(_ title: String, @ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title).font(.system(size: 18, weight: .bold))
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 16) { content() }.padding(.vertical, 6).padding(.horizontal, 2)
            }
        }
    }

    private func channelCard(_ item: HistoryItem) -> some View {
        let ch = live.channels.first { $0.id == item.streamId }
        let prog = ch.flatMap { live.nowNext[$0.id]?.first }
        return HStack(spacing: 12) {
            RemoteImage(url: item.image, maxPixel: 120)
                .padding(5)
                .frame(width: 50, height: 40)
                .background(Theme.surfaceHigh, in: RoundedRectangle(cornerRadius: 9))
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(item.title).font(.system(size: 13, weight: .bold)).lineLimit(1)
                    if let ch, let q = live.quality[ch.id] { QualityBadge(stats: q) }
                }
                Text(prog?.title ?? "Live").font(.system(size: 11.5)).foregroundStyle(Theme.textDim).lineLimit(1)
                if let prog { GradientBar(value: prog.progress, height: 3) }
            }
        }
        .padding(10)
        .frame(width: 250, alignment: .leading)
        .card(radius: 14)
        .contentShape(Rectangle())
        .task { if let ch { live.loadEPG(ch) } }
    }

    private func remove(_ item: HistoryItem) -> some View {
        Button("Remove from History", role: .destructive) { library.removeFromHistory(item.key) }
    }

    private func play(_ item: HistoryItem) {
        switch item.kind {
        case .live: onPlayChannel(item)
        case .movie: playback.request = PlayRequest(url: api.streamURL("movie", item.streamId, item.ext), item: item)
        case .episode: playback.request = PlayRequest(url: api.streamURL("series", item.streamId, item.ext), item: item)
        }
    }

    private func loadBackdrop(_ item: HistoryItem) async {
        backdrop = ""
        switch item.kind {
        case .movie:
            if let b = (try? await api.vodInfo(item.streamId))?.backdrops.first { backdrop = b }
        case .episode:
            if let sid = item.seriesId, let b = (try? await api.seriesInfo(sid))?.backdrops.first { backdrop = b }
        case .live: break
        }
    }

    static func left(_ item: HistoryItem) -> String {
        let mins = Int(max(item.duration - item.position, 0) / 60)
        return mins >= 60 ? "\(mins / 60) h \(mins % 60) min left" : "\(mins) min left"
    }
}

/// 16:9 card with the picture, a progress line and what's left.
struct WideContinueCard: View {
    let item: HistoryItem
    @State private var hover = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottom) {
                RemoteImage(url: item.image, maxPixel: 500, contentMode: .fill)
                    .frame(width: 260, height: 146)
                    .clipped()
                GradientBar(value: item.progress, height: 4)
            }
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12)
                .stroke(hover ? AnyShapeStyle(Theme.gradient) : AnyShapeStyle(Theme.stroke), lineWidth: hover ? 2.5 : 1))
            .scaleEffect(hover ? 1.03 : 1)
            Text(item.title).font(.system(size: 13, weight: .bold)).lineLimit(1).frame(width: 260, alignment: .leading)
            Text("\(item.subtitle) · \(HomeView.left(item))").font(.system(size: 11)).foregroundStyle(Theme.textDim)
                .lineLimit(1).frame(width: 260, alignment: .leading)
        }
        .onHover { h in withAnimation(.easeOut(duration: 0.12)) { hover = h } }
    }
}
