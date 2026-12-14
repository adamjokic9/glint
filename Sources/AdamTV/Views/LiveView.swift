import SwiftUI

struct LiveView: View {
    @ObservedObject var store: LiveStore
    @EnvironmentObject var library: Library
    @State private var selection: String?
    @State private var zapTask: Task<Void, Never>?
    @State private var expanded = false

    var body: some View {
        let list = store.visible(favorites: library.favorites)
        HStack(spacing: 0) {
            if !expanded {
                categoryPane.frame(width: 220)
                Divider().opacity(0.15)
                channelPane(list).frame(width: 340)
                Divider().opacity(0.15)
            }
            playerPane(list)
        }
        .overlay { if store.loading { ProgressView("Loading channels…") } }
        .overlay {
            if let e = store.error {
                VStack(spacing: 12) {
                    Text(e).foregroundStyle(Theme.textDim)
                    Button("Try again") { Task { await store.load() } }
                }
            }
        }
        .onChange(of: selection) { _, id in
            // Arrow keys zap through channels; a short debounce avoids opening every stream on the way.
            guard let id, let ch = store.channels.first(where: { $0.id == id }) else { return }
            zapTask?.cancel()
            zapTask = Task {
                try? await Task.sleep(for: .milliseconds(250))
                if !Task.isCancelled { store.play(ch) }
            }
        }
        .onChange(of: store.current) { _, ch in
            if selection != ch?.id { selection = ch?.id }
            if let ch {
                library.record(HistoryItem(kind: .live, streamId: ch.id, ext: "ts", title: ch.name,
                                           subtitle: "Live TV", image: ch.logo))
            }
        }
        .onAppear { store.resume() }
        .onDisappear { store.suspend() }
    }

    // MARK: Categories

    private var categoryPane: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Live TV").font(.title2.weight(.semibold)).padding(.horizontal, 16).padding(.top, 36).padding(.bottom, 12)
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 2) {
                    categoryRow(LiveStore.allId, "All channels", count: store.channels.count, icon: "square.grid.2x2")
                    categoryRow(LiveStore.favId, "Favorites", count: library.favorites.count, icon: "star.fill")
                    Divider().opacity(0.15).padding(.vertical, 6)
                    ForEach(store.categories) { c in categoryRow(c.id, c.name, count: nil, icon: nil) }
                }
                .padding(.horizontal, 8)
            }
        }
        .background(Theme.surface.opacity(0.6))
    }

    private func categoryRow(_ id: String, _ name: String, count: Int?, icon: String?) -> some View {
        let on = store.selectedCategory == id
        return Button { store.selectedCategory = id } label: {
            HStack(spacing: 8) {
                if let icon { Image(systemName: icon).font(.caption).frame(width: 16) }
                Text(name).lineLimit(1)
                Spacer()
                if let count { Text("\(count)").font(.caption).foregroundStyle(Theme.textDim) }
            }
            .padding(.horizontal, 10).padding(.vertical, 7)
            .foregroundStyle(on ? Theme.accent : .primary)
            .background(on ? Theme.accentSoft : .clear, in: RoundedRectangle(cornerRadius: 8))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    // MARK: Channels

    private func channelPane(_ list: [Channel]) -> some View {
        VStack(spacing: 0) {
            HStack {
                Image(systemName: "magnifyingglass").foregroundStyle(Theme.textDim)
                TextField("Search channels", text: $store.search).textFieldStyle(.plain)
            }
            .padding(10)
            .background(Theme.surfaceHigh, in: RoundedRectangle(cornerRadius: 10))
            .padding(.horizontal, 12).padding(.top, 34).padding(.bottom, 6)

            networkBar(list)
                .padding(.horizontal, 14).padding(.bottom, 6)

            List(list, selection: $selection) { ch in
                ChannelRow(channel: ch, epg: store.nowNext[ch.id], playing: ch.id == store.current?.id,
                           favorite: library.isFavorite(ch.id),
                           ping: store.probes[ch.id], quality: store.quality[ch.id])
                    .tag(ch.id)
                    .onHover { inside in if inside { store.hoverProbe(ch) } else { store.endHover() } }
                    .listRowInsets(EdgeInsets(top: 2, leading: 6, bottom: 2, trailing: 6))
                    .onAppear { store.loadEPG(ch) }
                    .contextMenu {
                        Button(library.isFavorite(ch.id) ? "Remove from Favorites" : "Add to Favorites") {
                            library.toggleFavorite(ch.id)
                        }
                    }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
        }
    }

    private func networkBar(_ list: [Channel]) -> some View {
        HStack(spacing: 8) {
            Circle().fill(PingBadge.color(store.serverPing ?? -1)).frame(width: 7, height: 7)
            Text("Server").font(.caption).foregroundStyle(Theme.textDim)
            Text(store.serverPing.map { "\(Int($0)) ms" } ?? "–").font(.caption.monospacedDigit())
            Spacer()
            if store.scanning {
                ProgressView(value: store.scanProgress).frame(width: 60).controlSize(.mini)
                Button("Stop") { store.stopScan() }.buttonStyle(.plain).font(.caption).foregroundStyle(Theme.accent)
            } else {
                Button {
                    store.scan(list)
                } label: {
                    Label("Ping channels", systemImage: "antenna.radiowaves.left.and.right").font(.caption)
                }
                .buttonStyle(.plain)
                .foregroundStyle(store.canProbe ? Theme.accent : Theme.textDim)
                .disabled(!store.canProbe)
                .help(store.canProbe
                      ? "Measure how fast each channel in this list responds (first 60)."
                      : "Your account allows one connection, so channels can't be checked while one is playing.")
            }
        }
        .task {
            while !Task.isCancelled {
                await store.refreshPing()
                try? await Task.sleep(for: .seconds(20))
            }
        }
    }

    // MARK: Player

    private func playerPane(_ list: [Channel]) -> some View {
        VStack(spacing: 0) {
            ZStack {
                Color.black
                if store.current == nil {
                    VStack(spacing: 8) {
                        Image(systemName: "play.tv").font(.system(size: 40, weight: .light))
                        Text("Pick a channel").foregroundStyle(Theme.textDim)
                    }
                    .foregroundStyle(Theme.textDim)
                }
                VideoSurface(player: store.player).opacity(store.current == nil ? 0 : 1)
                if store.current != nil {
                    PlayerOverlay(player: store.player, isLive: true) {
                        withAnimation(.snappy) { expanded.toggle() }
                    }
                }
            }
            .aspectRatio(16/9, contentMode: .fit)
            .frame(maxWidth: .infinity)
            .clipShape(RoundedRectangle(cornerRadius: expanded ? 0 : 14))
            .padding(expanded ? 0 : 16)
            .padding(.top, expanded ? 0 : 20)

            if let ch = store.current, !expanded {
                NowPlayingInfo(channel: ch, epg: store.nowNext[ch.id] ?? [], player: store.player,
                               ping: store.probes[ch.id])
                    .padding(.horizontal, 20)
            }
            Spacer(minLength: 0)
        }
        .background(expanded ? Color.black : .clear)
        .background {
            // Keyboard shortcuts while watching.
            Group {
                Button("") { store.step(1, in: list) }.keyboardShortcut(.downArrow, modifiers: .command)
                Button("") { store.step(-1, in: list) }.keyboardShortcut(.upArrow, modifiers: .command)
                Button("") { store.lastChannel() }.keyboardShortcut("l", modifiers: .command)
                Button("") { withAnimation(.snappy) { expanded.toggle() } }.keyboardShortcut("e", modifiers: .command)
                Button("") { if let c = store.current { library.toggleFavorite(c.id) } }.keyboardShortcut("d", modifiers: .command)
            }
            .opacity(0)
        }
    }
}

struct ChannelRow: View {
    let channel: Channel
    let epg: [Programme]?
    let playing: Bool
    let favorite: Bool
    var ping: Double? = nil
    var quality: StreamStats? = nil

    var body: some View {
        HStack(spacing: 10) {
            RemoteImage(url: channel.logo, maxPixel: 96)
                .frame(width: 44, height: 32)
                .clipShape(RoundedRectangle(cornerRadius: 6))
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(channel.name).lineLimit(1).font(.system(size: 13, weight: .medium))
                    if favorite { Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(.yellow) }
                }
                if let now = epg?.first {
                    Text(now.title).lineLimit(1).font(.system(size: 11)).foregroundStyle(Theme.textDim)
                    ProgressView(value: now.progress).tint(Theme.accent).controlSize(.mini).frame(height: 3)
                }
            }
            Spacer(minLength: 0)
            VStack(alignment: .trailing, spacing: 3) {
                if let q = quality, q.hasVideo { QualityBadge(stats: q) }
                if let ping { PingBadge(ms: ping) }
            }
            if playing {
                Image(systemName: "waveform").foregroundStyle(Theme.accent).symbolEffect(.variableColor.iterative)
            }
        }
        .padding(.vertical, 4)
    }
}

struct NowPlayingInfo: View {
    let channel: Channel
    let epg: [Programme]
    @ObservedObject var player: MPVPlayer
    var ping: Double?

    private static let time: DateFormatter = { let f = DateFormatter(); f.timeStyle = .short; return f }()

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                RemoteImage(url: channel.logo, maxPixel: 120).frame(width: 56, height: 40)
                VStack(alignment: .leading) {
                    Text(channel.name).font(.title3.weight(.semibold))
                    if !channel.num.isEmpty { Text("Channel \(channel.num)").font(.caption).foregroundStyle(Theme.textDim) }
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 4) {
                    HStack(spacing: 6) {
                        if player.stats.hasVideo { QualityBadge(stats: player.stats) }
                        if let ping { PingBadge(ms: ping) }
                    }
                    if !player.stats.detail.isEmpty {
                        Text(player.stats.detail).font(.caption.monospacedDigit()).foregroundStyle(Theme.textDim)
                    }
                }
            }
            if let now = epg.first {
                VStack(alignment: .leading, spacing: 4) {
                    Text("NOW  \(Self.time.string(from: now.start)) – \(Self.time.string(from: now.end))")
                        .font(.caption.weight(.bold)).foregroundStyle(Theme.accent)
                    Text(now.title).font(.headline)
                    if !now.description.isEmpty {
                        Text(now.description).font(.callout).foregroundStyle(Theme.textDim).lineLimit(3)
                    }
                    ProgressView(value: now.progress).tint(Theme.accent)
                }
            }
            if epg.count > 1 {
                ForEach(epg.dropFirst().prefix(2)) { p in
                    HStack {
                        Text(Self.time.string(from: p.start)).font(.caption.monospacedDigit()).foregroundStyle(Theme.textDim)
                            .frame(width: 70, alignment: .leading)
                        Text(p.title).lineLimit(1)
                    }
                }
            } else if epg.isEmpty {
                Text("No guide info for this channel").font(.callout).foregroundStyle(Theme.textDim)
            }
            Text("⌘↑ ⌘↓ change channel   ⌘L last channel   ⌘D favorite   ⌘E expand")
                .font(.caption2).foregroundStyle(Theme.textDim.opacity(0.7)).padding(.top, 4)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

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
