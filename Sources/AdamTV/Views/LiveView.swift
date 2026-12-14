import SwiftUI

struct LiveView: View {
    @ObservedObject var store: LiveStore
    @EnvironmentObject var library: Library
    @State private var selection: String?
    @State private var zapTask: Task<Void, Never>?
    @State private var expanded = false
    @FocusState private var listFocused: Bool

    var body: some View {
        let list = store.visible(favorites: library.favorites)
        VStack(alignment: .leading, spacing: 0) {
            if !expanded {
                header(list)
                chips.padding(.top, 14).padding(.bottom, 16)
            }
            HStack(alignment: .top, spacing: 20) {
                if !expanded {
                    channelList(list).frame(width: 400)
                }
                VStack(spacing: 16) {
                    playerPane(list)
                    if let ch = store.current, !expanded {
                        ScheduleCards(epg: store.nowNext[ch.id] ?? [])
                    }
                    Spacer(minLength: 0)
                }
            }
        }
        .padding(expanded ? 0 : 20)
        .padding(.top, expanded ? 0 : 12)
        .background(expanded ? Color.black : .clear)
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

    // MARK: Header

    private func header(_ list: [Channel]) -> some View {
        HStack(spacing: 18) {
            Text("Live TV").font(.system(size: 30, weight: .heavy)).tracking(-0.5)
            SearchField(placeholder: "Search channels", text: $store.search).frame(maxWidth: 460)
            Spacer()
            if store.scanning {
                HStack(spacing: 8) {
                    ProgressView(value: store.scanProgress).frame(width: 70)
                    Button("Stop") { store.stopScan() }.buttonStyle(.plain).foregroundStyle(Theme.accent)
                }
                .font(.caption)
            } else {
                Button { store.scan(list) } label: {
                    Label("Ping channels", systemImage: "antenna.radiowaves.left.and.right")
                        .font(.system(size: 12, weight: .semibold))
                        .padding(.horizontal, 12).frame(height: 36)
                        .card(radius: 12)
                }
                .buttonStyle(.plain)
                .foregroundStyle(store.canProbe ? .white.opacity(0.85) : Theme.textDim)
                .disabled(!store.canProbe)
                .help(store.canProbe
                      ? "Measure how fast each channel in this list responds (first 60)."
                      : "Your account allows one connection, so channels can't be checked while one is playing.")
            }
            HStack(spacing: 8) {
                Circle().fill(PingBadge.color(store.serverPing ?? -1)).frame(width: 8, height: 8)
                    .shadow(color: PingBadge.color(store.serverPing ?? -1), radius: 5)
                Text("Server \(store.serverPing.map { "\(Int($0)) ms" } ?? "–")")
                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                    .foregroundStyle(.white.opacity(0.75))
            }
            .padding(.horizontal, 14).frame(height: 36)
            .card(radius: 12)
        }
        .frame(height: 50)
        .task {
            while !Task.isCancelled {
                await store.refreshPing()
                try? await Task.sleep(for: .seconds(20))
            }
        }
    }

    private var chips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                Chip(title: "All channels", selected: store.selectedCategory == LiveStore.allId) { store.selectedCategory = LiveStore.allId }
                Chip(title: "★ Favorites", selected: store.selectedCategory == LiveStore.favId) { store.selectedCategory = LiveStore.favId }
                ForEach(store.categories) { c in
                    Chip(title: c.name, selected: store.selectedCategory == c.id) { store.selectedCategory = c.id }
                }
            }
        }
    }

    // MARK: Channels

    private func channelList(_ list: [Channel]) -> some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 6) {
                    ForEach(list) { ch in
                        ChannelRow(channel: ch, epg: store.nowNext[ch.id], playing: ch.id == store.current?.id,
                                   favorite: library.isFavorite(ch.id),
                                   ping: store.probes[ch.id], quality: store.quality[ch.id])
                            .id(ch.id)
                            .onTapGesture { selection = ch.id; listFocused = true }
                            .onHover { inside in if inside { store.hoverProbe(ch) } else { store.endHover() } }
                            .onAppear { store.loadEPG(ch) }
                            .contextMenu {
                                Button(library.isFavorite(ch.id) ? "Remove from Favorites" : "Add to Favorites") {
                                    library.toggleFavorite(ch.id)
                                }
                            }
                    }
                }
                .padding(.bottom, 20)
            }
            .scrollIndicators(.never)
            .focusable()
            .focusEffectDisabled()
            .focused($listFocused)
            .onKeyPress(.downArrow) { move(1, in: list, proxy); return .handled }
            .onKeyPress(.upArrow) { move(-1, in: list, proxy); return .handled }
            .onChange(of: store.current?.id) { _, id in
                if let id { withAnimation(.easeOut(duration: 0.15)) { proxy.scrollTo(id) } }
            }
        }
    }

    private func move(_ delta: Int, in list: [Channel], _ proxy: ScrollViewProxy) {
        guard !list.isEmpty else { return }
        let idx = list.firstIndex { $0.id == selection } ?? (delta > 0 ? -1 : list.count)
        let next = min(max(idx + delta, 0), list.count - 1)
        selection = list[next].id
        withAnimation(.easeOut(duration: 0.12)) { proxy.scrollTo(list[next].id) }
    }

    // MARK: Player

    private func playerPane(_ list: [Channel]) -> some View {
        ZStack {
            Color.black
            if store.current == nil {
                VStack(spacing: 10) {
                    Image(systemName: "play.tv").font(.system(size: 44, weight: .light))
                    Text("Pick a channel").font(.headline)
                    Text("Use ↑ ↓ to browse").font(.caption)
                }
                .foregroundStyle(Theme.textDim)
            }
            VideoSurface(player: store.player).opacity(store.current == nil ? 0 : 1)
            if let ch = store.current {
                PlayerOverlay(player: store.player, isLive: true, channel: ch,
                              programme: store.nowNext[ch.id]?.first) {
                    withAnimation(.snappy) { expanded.toggle() }
                }
            }
        }
        .aspectRatio(16/9, contentMode: .fit)
        .frame(maxWidth: .infinity)
        .clipShape(RoundedRectangle(cornerRadius: expanded ? 0 : 24))
        .shadow(color: .black.opacity(expanded ? 0 : 0.5), radius: 30, y: 16)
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
    @State private var hover = false

    var body: some View {
        HStack(spacing: 12) {
            RemoteImage(url: channel.logo, maxPixel: 96)
                .padding(4)
                .frame(width: 50, height: 38)
                .background(Color.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 9))
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    if !channel.num.isEmpty, channel.num != "0" {
                        Text(channel.num).font(.system(size: 13, weight: .semibold).monospacedDigit())
                            .foregroundStyle(.white.opacity(0.35))
                    }
                    Text(channel.name).lineLimit(1).font(.system(size: 14, weight: .bold))
                    if favorite { Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(.yellow) }
                }
                if let now = epg?.first {
                    Text(now.title).lineLimit(1).font(.system(size: 12)).foregroundStyle(Theme.textDim)
                    GradientBar(value: now.progress).padding(.top, 3)
                } else {
                    Text(" ").font(.system(size: 12))
                }
            }
            Spacer(minLength: 0)
            VStack(alignment: .trailing, spacing: 4) {
                if let q = quality, q.hasVideo { QualityBadge(stats: q) }
                if let ping { PingBadge(ms: ping) }
            }
            if playing {
                Image(systemName: "waveform").foregroundStyle(Theme.cyan).symbolEffect(.variableColor.iterative)
            }
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
        .card(radius: 16, highlighted: playing)
        .background(hover && !playing ? RoundedRectangle(cornerRadius: 16).fill(Color.white.opacity(0.03)) : nil)
        .contentShape(Rectangle())
        .onHover { hover = $0 }
    }
}

/// Now / Next / Later cards under the player.
struct ScheduleCards: View {
    let epg: [Programme]
    private static let time: DateFormatter = { let f = DateFormatter(); f.timeStyle = .short; return f }()

    var body: some View {
        if epg.isEmpty {
            Text("No guide info for this channel")
                .font(.callout).foregroundStyle(Theme.textDim)
                .frame(maxWidth: .infinity, alignment: .leading).padding(16).card(radius: 18)
        } else {
            HStack(alignment: .top, spacing: 14) {
                if let now = epg.first {
                    card(label: "NOW · \(Self.time.string(from: now.start)) – \(Self.time.string(from: now.end))",
                         p: now, showDescription: true, highlighted: true)
                        .frame(maxWidth: .infinity)
                        .layoutPriority(1)
                }
                ForEach(Array(epg.dropFirst().prefix(2).enumerated()), id: \.element.id) { i, p in
                    card(label: "\(i == 0 ? "NEXT" : "LATER") · \(Self.time.string(from: p.start))",
                         p: p, showDescription: false, highlighted: false)
                        .frame(maxWidth: 260)
                }
            }
            .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func card(label: String, p: Programme, showDescription: Bool, highlighted: Bool) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).font(.system(size: 11, weight: .heavy)).tracking(0.5).foregroundStyle(Theme.label)
            Text(p.title).font(.system(size: 16, weight: .bold)).lineLimit(2)
            if showDescription, !p.description.isEmpty {
                Text(p.description).font(.system(size: 13)).foregroundStyle(.white.opacity(0.6)).lineLimit(3)
            }
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(16)
        .card(radius: 18, highlighted: highlighted)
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
