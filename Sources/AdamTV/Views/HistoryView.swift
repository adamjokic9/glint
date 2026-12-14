import SwiftUI

/// Everything recently watched: unfinished movies and episodes first, then channels, then the full list.
struct HistoryView: View {
    let api: XtreamAPI
    var onPlayChannel: (HistoryItem) -> Void
    @EnvironmentObject var library: Library
    @EnvironmentObject var playback: Playback
    @State private var confirmClear = false

    private static let when: RelativeDateTimeFormatter = {
        let f = RelativeDateTimeFormatter(); f.unitsStyle = .short; return f
    }()

    var body: some View {
        let history = library.history
        let continuing = history.filter(\.inProgress)
        let channels = history.filter { $0.kind == .live }

        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                HStack {
                    Text("History").font(.title2.weight(.semibold))
                    Spacer()
                    if !history.isEmpty {
                        Button("Clear History") { confirmClear = true }
                            .confirmationDialog("Clear all watch history?", isPresented: $confirmClear) {
                                Button("Clear History", role: .destructive) { library.clearHistory() }
                            }
                    }
                }

                if history.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: "clock").font(.system(size: 40, weight: .light))
                        Text("Nothing watched yet").font(.headline)
                        Text("Channels, movies and episodes you watch will show up here.")
                            .foregroundStyle(Theme.textDim)
                    }
                    .frame(maxWidth: .infinity).padding(.top, 80)
                }

                if !continuing.isEmpty {
                    section("Continue Watching") {
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack(spacing: 18) {
                                ForEach(continuing) { item in
                                    Button { play(item) } label: { ContinueCard(item: item) }
                                        .buttonStyle(.plain)
                                        .contextMenu { removeButton(item) }
                                }
                            }
                        }
                    }
                }

                if !channels.isEmpty {
                    section("Recent Channels") {
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack(spacing: 14) {
                                ForEach(channels.prefix(20)) { item in
                                    Button { play(item) } label: {
                                        VStack(spacing: 8) {
                                            RemoteImage(url: item.image, maxPixel: 160)
                                                .frame(width: 88, height: 60)
                                                .padding(10)
                                                .background(Theme.surfaceHigh, in: RoundedRectangle(cornerRadius: 12))
                                            Text(item.title).font(.caption).lineLimit(1).frame(width: 108)
                                        }
                                    }
                                    .buttonStyle(.plain)
                                    .contextMenu { removeButton(item) }
                                }
                            }
                        }
                    }
                }

                if !history.isEmpty {
                    section("Recently Watched") {
                        LazyVStack(spacing: 6) {
                            ForEach(history) { item in
                                Button { play(item) } label: { row(item) }
                                    .buttonStyle(.plain)
                                    .contextMenu { removeButton(item) }
                            }
                        }
                    }
                }
            }
            .padding(24).padding(.top, 10)
        }
    }

    private func section<C: View>(_ title: String, @ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title).font(.headline).foregroundStyle(Theme.textDim)
            content()
        }
    }

    private func row(_ item: HistoryItem) -> some View {
        HStack(spacing: 14) {
            RemoteImage(url: item.image, maxPixel: 120, contentMode: item.kind == .live ? .fit : .fill)
                .frame(width: 44, height: item.kind == .live ? 32 : 60)
                .clipShape(RoundedRectangle(cornerRadius: 6))
            VStack(alignment: .leading, spacing: 3) {
                Text(item.title).font(.system(size: 13, weight: .medium)).lineLimit(1)
                Text(item.subtitle).font(.caption).foregroundStyle(Theme.textDim).lineLimit(1)
                if item.inProgress {
                    ProgressView(value: item.progress).tint(Theme.accent).frame(maxWidth: 220)
                }
            }
            Spacer()
            Image(systemName: icon(item.kind)).foregroundStyle(Theme.textDim)
            Text(Self.when.localizedString(for: item.date, relativeTo: Date()))
                .font(.caption).foregroundStyle(Theme.textDim).frame(width: 90, alignment: .trailing)
        }
        .padding(10)
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
    }

    private func removeButton(_ item: HistoryItem) -> some View {
        Button("Remove from History", role: .destructive) { library.removeFromHistory(item.key) }
    }

    private func icon(_ k: HistoryItem.Kind) -> String {
        switch k {
        case .live: return "dot.radiowaves.left.and.right"
        case .movie: return "film"
        case .episode: return "play.square.stack"
        }
    }

    private func play(_ item: HistoryItem) {
        switch item.kind {
        case .live: onPlayChannel(item)
        case .movie: playback.request = PlayRequest(url: api.streamURL("movie", item.streamId, item.ext), item: item)
        case .episode: playback.request = PlayRequest(url: api.streamURL("series", item.streamId, item.ext), item: item)
        }
    }
}

struct ContinueCard: View {
    let item: HistoryItem
    @State private var hover = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottom) {
                RemoteImage(url: item.image, maxPixel: 360, contentMode: .fill)
                    .frame(width: 150, height: 225)
                ProgressView(value: item.progress).tint(Theme.accent)
                    .padding(.horizontal, 8).padding(.bottom, 8)
            }
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(hover ? Theme.accent : .clear, lineWidth: 2))
            .scaleEffect(hover ? 1.03 : 1)
            Text(item.title).font(.system(size: 12, weight: .medium)).lineLimit(1).frame(width: 150, alignment: .leading)
            Text(item.subtitle).font(.caption2).foregroundStyle(Theme.textDim).lineLimit(1).frame(width: 150, alignment: .leading)
        }
        .onHover { h in withAnimation(.easeOut(duration: 0.12)) { hover = h } }
    }
}
