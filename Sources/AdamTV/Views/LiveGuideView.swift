import SwiftUI

/// "Live TV Guide": Live TV and the TV guide in one screen, matching the Fire Stick app.
/// Groups on the left; on the right a preview with details, a header, and the timeline.
/// Click a channel to preview it; click it again (or double-click) for full screen.
struct LiveGuideView: View {
    @ObservedObject var store: LiveStore
    @EnvironmentObject var library: Library
    @EnvironmentObject var settings: AppSettings
    @StateObject private var multi = MultiViewModel()

    @State private var windowStart = LiveGuideView.roundedNow()
    @State private var selected: Programme?
    @State private var cursor: String?
    @State private var toast: String?
    @State private var picking: MultiViewModel.PickPurpose?
    @FocusState private var gridFocused: Bool

    private var span: TimeInterval { Double(min(max(settings.guideHours, 1), 6)) * 3600 }
    private let rowHeight: CGFloat = 46
    private let channelWidth: CGFloat = 290
    private let topHeight: CGFloat = 210

    static func roundedNow() -> Date {
        let t = Date().timeIntervalSince1970
        return Date(timeIntervalSince1970: (t / 1800).rounded(.down) * 1800)
    }

    private static let day: DateFormatter = { let f = DateFormatter(); f.dateFormat = "EEEE d MMM"; return f }()

    var body: some View {
        Group {
            if multi.active {
                MultiView(model: multi, store: store, onPick: { picking = $0 }, onExit: exitMulti)
            } else if store.fullScreen {
                LiveFullscreen(store: store, onMultiview: startMulti, toast: $toast)
            } else {
                guide
            }
        }
        .onAppear { store.attachViewer() }
        .onDisappear { store.detachViewer() }
        .overlay(alignment: .bottom) { FavoriteToast(message: $toast) }
        .sheet(item: $picking) { purpose in
            ChannelPicker(store: store, title: purpose.title,
                          warning: multi.connectionWarning(adding: purpose.adds, max: store.maxConnections)) { ch in
                multi.pick(ch, for: purpose, api: store.api)
                picking = nil
            } onCancel: { picking = nil }
            .environmentObject(library)
            .environmentObject(settings)
        }
        .onChange(of: store.fullScreen) { _, on in
            // The green window button or Esc ends multiview too.
            if !on && multi.active { exitMulti() }
        }
    }

    // MARK: Guide

    private var guide: some View {
        let list = store.visible(favorites: library.favorites)
        return HStack(alignment: .top, spacing: 14) {
            CategorySidebar(items: sidebarItems, selected: $store.selectedCategory,
                            onMove: { settings.moveCategory("live", in: store.categories, from: $0, to: $1) },
                            onShift: { settings.shiftCategory("live", in: store.categories, id: $0, step: $1) },
                            hoverSelects: true)
                .frame(width: 210)
            VStack(alignment: .leading, spacing: 12) {
                topRow.frame(height: topHeight)
                header(list)
                timeline(list)
            }
        }
        .padding(.horizontal, 16).padding(.top, 22).padding(.bottom, 14)
        .background {
            Button("") { resumeFullScreen() }.keyboardShortcut("f", modifiers: .command).opacity(0)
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
    }

    private var sidebarItems: [CategorySidebar.Item] {
        let counts = Dictionary(grouping: store.channels, by: \.categoryId).mapValues(\.count)
        return [.init(id: LiveStore.allId, name: "All channels", count: store.channels.count, icon: "square.grid.2x2"),
                .init(id: LiveStore.favId, name: "Favorites", count: library.favorites.count, icon: "star.fill")]
            + store.visibleCategories.map { .init(id: $0.id, name: $0.name, count: counts[$0.id], locked: store.isLocked($0)) }
    }

    // MARK: Preview + details

    private var topRow: some View {
        HStack(spacing: 14) {
            ZStack {
                Color.black
                VideoSurface(player: store.player).opacity(store.current == nil ? 0 : 1)
                if store.current == nil {
                    VStack(spacing: 6) {
                        Image(systemName: "play.tv").font(.system(size: 28, weight: .light))
                        Text("Click a channel to preview it").font(.caption)
                    }
                    .foregroundStyle(Theme.textDim)
                } else {
                    PreviewStatus(player: store.player)
                }
            }
            .overlay(alignment: .topTrailing) {
                if let ch = store.current, let q = store.quality[ch.id] ?? (store.player.stats.hasVideo ? store.player.stats : nil) {
                    QualityBadge(stats: q).padding(8)
                }
            }
            .aspectRatio(16/9, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(Theme.stroke))
            .contentShape(Rectangle())
            .onTapGesture(count: 2) { if store.current != nil { goFullScreen() } }
            .help("Double-click for full screen")

            details
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                .padding(16)
                .card(radius: 16)
        }
    }

    @ViewBuilder private var details: some View {
        let ch = store.current
        let prog = selected ?? ch.flatMap { store.nowNext[$0.id]?.first }
        VStack(alignment: .leading, spacing: 7) {
            if let ch {
                HStack(spacing: 10) {
                    RemoteImage(url: ch.logo, maxPixel: 80).frame(width: 40, height: 30)
                    if !ch.num.isEmpty {
                        Text(ch.num).font(.system(size: 12, weight: .bold).monospacedDigit()).foregroundStyle(Theme.textDim)
                    }
                    Text(ch.name).font(.system(size: 14, weight: .semibold)).lineLimit(1)
                    Button { toast = library.toggleFavoriteWithMessage(ch) } label: {
                        Image(systemName: library.isFavorite(ch.id) ? "star.fill" : "star")
                            .foregroundStyle(library.isFavorite(ch.id) ? .yellow : Theme.textDim)
                    }
                    .buttonStyle(.plain).help("Favourite")
                    Spacer()
                    Button { goFullScreen() } label: {
                        Label("Full screen", systemImage: "arrow.up.left.and.arrow.down.right")
                            .font(.system(size: 12, weight: .bold))
                            .padding(.horizontal, 12).frame(height: 30)
                            .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 9))
                    }
                    .buttonStyle(.plain)
                    Button { store.stop() } label: {
                        Image(systemName: "stop.fill").frame(width: 30, height: 30).card(radius: 9)
                    }
                    .buttonStyle(.plain).help("Stop")
                }
            }
            if let p = prog {
                Text("\(Fmt.time(p.start)) – \(Fmt.time(p.end))")
                    .font(.system(size: 11, weight: .heavy)).tracking(0.5).foregroundStyle(Theme.label)
                Text(p.title).font(.system(size: 18, weight: .bold)).lineLimit(1)
                if p.start <= Date() && p.end > Date() {
                    ProgressView(value: p.progress).tint(Theme.cyan).frame(maxWidth: 320)
                }
                if !p.description.isEmpty {
                    Text(p.description).font(.callout).foregroundStyle(Theme.textDim).lineLimit(3)
                }
            } else if ch == nil {
                Text("Pick a channel or programme to see its details.").foregroundStyle(Theme.textDim)
            }
            Spacer(minLength: 0)
        }
    }

    // MARK: Header

    private func header(_ list: [Channel]) -> some View {
        HStack(spacing: 12) {
            Text("Live TV Guide").font(.system(size: 24, weight: .heavy)).tracking(-0.5)
            Text(Self.day.string(from: windowStart)).foregroundStyle(Theme.textDim).font(.callout)
            SearchField(placeholder: "Search channels", text: $store.search).frame(width: 260)
            Spacer(minLength: 8)
            HStack(spacing: 6) {
                pill("Earlier") { windowStart -= 3600 }.keyboardShortcut(.leftArrow, modifiers: .command)
                pill("Now") { windowStart = Self.roundedNow() }
                pill("Later") { windowStart += 3600 }.keyboardShortcut(.rightArrow, modifiers: .command)
            }
            HStack(spacing: 7) {
                Circle().fill(PingBadge.color(store.serverPing ?? -1)).frame(width: 8, height: 8)
                Text("Server \(store.serverPing.map { "\(Int($0)) ms" } ?? "–")")
                    .font(.system(size: 12, weight: .medium).monospacedDigit()).foregroundStyle(Theme.text.opacity(0.75))
            }
            .padding(.horizontal, 12).frame(height: 32).card(radius: 10)
            if store.scanning {
                HStack(spacing: 8) {
                    ProgressView(value: store.scanProgress).frame(width: 60)
                    Button("Stop") { store.stopScan() }.buttonStyle(.plain).foregroundStyle(Theme.accent)
                }.font(.caption)
            } else {
                Button { store.scan(list) } label: {
                    Image(systemName: "antenna.radiowaves.left.and.right").frame(width: 32, height: 32).card(radius: 10)
                }
                .buttonStyle(.plain).disabled(!store.canProbe)
                .help(store.canProbe ? "Ping every channel in this list" : "Your account allows one connection, so channels can't be checked while one is playing.")
            }
            Button { startMulti() } label: {
                Label("Multiview", systemImage: "rectangle.split.2x2")
                    .font(.system(size: 12, weight: .semibold))
                    .padding(.horizontal, 12).frame(height: 32).card(radius: 10)
            }
            .buttonStyle(.plain).help("Watch up to 4 channels at once")
        }
        .frame(height: 36)
        .task {
            while !Task.isCancelled {
                await store.refreshPing()
                try? await Task.sleep(for: .seconds(20))
            }
        }
    }

    private func pill(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).font(.system(size: 12, weight: .semibold))
                .padding(.horizontal, 12).frame(height: 30).card(radius: 9)
        }
        .buttonStyle(.plain)
    }

    // MARK: Timeline

    private func timeline(_ list: [Channel]) -> some View {
        GeometryReader { geo in
            let gridWidth = max(geo.size.width - channelWidth, 100)
            let ppSec = gridWidth / span
            VStack(spacing: 0) {
                ruler(width: gridWidth)
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 3) {
                            ForEach(list) { ch in
                                row(ch, ppSec: ppSec, width: gridWidth)
                                    .id(ch.id)
                                    .task { store.loadEPG(ch); await store.loadSchedule(ch) }
                            }
                        }
                        .padding(.top, 4).padding(.bottom, 20)
                    }
                    .scrollIndicators(.never)
                    .overlay(alignment: .topLeading) { nowLine(ppSec: ppSec) }
                    .focusable()
                    .focusEffectDisabled()
                    .focused($gridFocused)
                    .onKeyPress(.downArrow) { moveCursor(1, list, proxy); return .handled }
                    .onKeyPress(.upArrow) { moveCursor(-1, list, proxy); return .handled }
                    .onKeyPress(.return) { if let c = list.first(where: { $0.id == cursor }) { activate(c) }; return .handled }
                    .onKeyPress(.escape, phases: [.down, .repeat]) { press in
                        // Hold Esc (like holding Back on the remote) to return to full screen.
                        if press.phase == .repeat { resumeFullScreen(); return .handled }
                        return .ignored
                    }
                    .onChange(of: store.selectedCategory) { _, _ in
                        // A new group starts at its first channel.
                        let first = store.visible(favorites: library.favorites).first?.id
                        cursor = first
                        if let first { proxy.scrollTo(first, anchor: .top) }
                    }
                    .onAppear {
                        // Coming back from full screen lands on the playing channel.
                        if let id = store.current?.id {
                            cursor = id
                            DispatchQueue.main.async { proxy.scrollTo(id, anchor: .center) }
                        }
                    }
                }
            }
        }
    }

    private func moveCursor(_ d: Int, _ list: [Channel], _ proxy: ScrollViewProxy) {
        guard !list.isEmpty else { return }
        let i = list.firstIndex { $0.id == cursor } ?? (d > 0 ? -1 : list.count)
        let next = list[min(max(i + d, 0), list.count - 1)]
        cursor = next.id
        selected = nil
        withAnimation(.easeOut(duration: 0.12)) { proxy.scrollTo(next.id) }
    }

    /// First click plays in the preview; clicking the playing channel again opens full screen.
    private func activate(_ ch: Channel) {
        cursor = ch.id
        gridFocused = true
        if ch.id == store.current?.id { goFullScreen() } else { selected = nil; store.play(ch) }
    }

    /// Brings the channel in the preview (or the last one watched) back to full screen.
    private func resumeFullScreen() {
        if store.current == nil, let id = UserDefaults.standard.string(forKey: "lastChannel"),
           let ch = store.channels.first(where: { $0.id == id }) {
            store.play(ch)
        }
        goFullScreen()
    }

    private func goFullScreen() {
        guard store.current != nil else { return }
        withAnimation(.snappy) { store.fullScreen = true }
    }

    private func ruler(width: CGFloat) -> some View {
        HStack(spacing: 0) {
            Color.clear.frame(width: channelWidth)
            ZStack(alignment: .leading) {
                let n = Int(span / 1800)
                ForEach(0..<n, id: \.self) { i in
                    Text(Fmt.time(windowStart + Double(i) * 1800))
                        .font(.caption.monospacedDigit()).foregroundStyle(Theme.textDim)
                        .offset(x: CGFloat(i) * width / CGFloat(n) + 6)
                }
            }
            .frame(width: width, height: 24, alignment: .leading)
        }
        .frame(height: 24)
    }

    private func row(_ ch: Channel, ppSec: CGFloat, width: CGFloat) -> some View {
        let windowEnd = windowStart + span
        let progs = (store.schedules[ch.id] ?? []).filter { $0.end > windowStart && $0.start < windowEnd }
        let playing = ch.id == store.current?.id
        let isCursor = ch.id == cursor
        return HStack(spacing: 0) {
            HStack(spacing: 8) {
                if settings.showNumbers, !ch.num.isEmpty {
                    Text(ch.num).font(.system(size: 11, weight: .semibold).monospacedDigit())
                        .foregroundStyle(Theme.textDim).frame(width: 34, alignment: .trailing)
                }
                RemoteImage(url: ch.logo, maxPixel: 80).frame(width: 34, height: 24)
                Text(ch.name).lineLimit(1).font(.system(size: 12.5, weight: playing ? .bold : .medium))
                Spacer(minLength: 0)
                if library.isFavorite(ch.id) {
                    Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(.yellow)
                }
                if settings.showBadges, let q = store.quality[ch.id] { QualityBadge(stats: q) }
                if let ms = store.probes[ch.id] { PingBadge(ms: ms) }
            }
            .padding(.horizontal, 10)
            .frame(width: channelWidth, height: rowHeight)
            .background(playing ? AnyShapeStyle(Theme.gradientSoft) : AnyShapeStyle(Theme.surface))
            .overlay(alignment: .leading) {
                if playing { Rectangle().fill(Theme.gradient).frame(width: 3) }
            }
            .contentShape(Rectangle())
            .onTapGesture(count: 2) { if !playing { store.play(ch) }; cursor = ch.id; goFullScreen() }
            .onTapGesture { activate(ch) }
            .onLongPressGesture(minimumDuration: 0.5) { toast = library.toggleFavoriteWithMessage(ch) }
            .onHover { inside in if inside { store.hoverProbe(ch) } else { store.endHover() } }
            .contextMenu {
                Button(library.isFavorite(ch.id) ? "Remove from Favourites" : "Add to Favourites") {
                    toast = library.toggleFavoriteWithMessage(ch)
                }
                Button("Watch full screen") { store.play(ch); goFullScreen() }
            }

            ZStack(alignment: .leading) {
                if progs.isEmpty {
                    Text(store.schedules[ch.id] == nil ? "" : "No information")
                        .font(.caption).foregroundStyle(Theme.textDim).padding(.leading, 10)
                }
                ForEach(progs) { p in
                    let s = max(p.start, windowStart), e = min(p.end, windowEnd)
                    let live = p.start <= Date() && p.end > Date()
                    Button {
                        selected = p
                        cursor = ch.id
                        if live { activate(ch) }
                    } label: {
                        GuideCell(programme: p, live: live, selected: selected == p,
                                  width: max(CGFloat(e.timeIntervalSince(s)) * ppSec - 2, 2), height: rowHeight - 2)
                            .overlay(alignment: .bottomLeading) {
                                if live {
                                    GeometryReader { g in
                                        Rectangle().fill(Theme.cyan).frame(width: g.size.width * p.progress, height: 2)
                                    }
                                    .frame(height: 2)
                                }
                            }
                    }
                    .buttonStyle(.plain)
                    .offset(x: CGFloat(s.timeIntervalSince(windowStart)) * ppSec + 1)
                }
            }
            .frame(width: width, height: rowHeight, alignment: .leading)
            .clipped()
        }
        .overlay(RoundedRectangle(cornerRadius: 6).stroke(Theme.accent, lineWidth: isCursor && gridFocused && !playing ? 1.5 : 0))
    }

    private func nowLine(ppSec: CGFloat) -> some View {
        let x = CGFloat(Date().timeIntervalSince(windowStart)) * ppSec
        return Group {
            if x > 0, x < CGFloat(span) * ppSec {
                Rectangle().fill(Theme.cyan).frame(width: 2).shadow(color: Theme.cyan, radius: 4).offset(x: channelWidth + x)
                    .allowsHitTesting(false)
            }
        }
    }

    // MARK: Multiview

    private func startMulti() {
        multi.start(with: store.current, api: store.api)
        store.player.stop()          // frees the connection for the tiles
        withAnimation(.snappy) { store.fullScreen = true }
        if store.current == nil { picking = .add }
    }

    private func exitMulti() {
        let ch = multi.audioChannel
        multi.stopAll()
        // Back to the guide on the channel you were listening to.
        if let ch {
            store.current = nil
            store.play(ch)
        } else if let c = store.current {
            store.current = nil
            store.play(c)
        }
        if store.fullScreen { withAnimation(.snappy) { store.fullScreen = false } }
    }
}

// MARK: - Full screen

/// One channel filling the screen. ↑/↓ zap, ← last channel, Return shows Multiview / Favourite / Last channel.
struct LiveFullscreen: View {
    @ObservedObject var store: LiveStore
    var onMultiview: () -> Void
    @Binding var toast: String?
    @EnvironmentObject var library: Library
    @State private var controls = false
    @FocusState private var focused: Bool

    var body: some View {
        let list = store.visible(favorites: library.favorites)
        ZStack {
            Color.black
            VideoSurface(player: store.player)
            if let ch = store.current {
                PlayerOverlay(player: store.player, isLive: true, channel: ch,
                              programme: store.nowNext[ch.id]?.first,
                              onFullScreen: exit)
            }
            if controls {
                HStack(spacing: 12) {
                    controlButton("Multiview", "rectangle.split.2x2") { controls = false; onMultiview() }
                    if let ch = store.current {
                        controlButton(library.isFavorite(ch.id) ? "Unfavourite" : "Favourite",
                                      library.isFavorite(ch.id) ? "star.slash" : "star") {
                            toast = library.toggleFavoriteWithMessage(ch)
                        }
                    }
                    controlButton("Last channel", "arrow.uturn.backward") { store.lastChannel() }
                }
                .padding(14)
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18))
                .frame(maxHeight: .infinity, alignment: .bottom)
                .padding(.bottom, 110)
                .transition(.opacity)
            }
        }
        .ignoresSafeArea()
        .focusable()
        .focusEffectDisabled()
        .focused($focused)
        .onAppear { focused = true }
        .onKeyPress(.upArrow) { store.step(-1, in: list); return .handled }
        .onKeyPress(.downArrow) { store.step(1, in: list); return .handled }
        .onKeyPress(.leftArrow) { store.lastChannel(); return .handled }
        .onKeyPress(.rightArrow) { withAnimation { controls = true }; return .handled }
        .onKeyPress(.return) { withAnimation { controls.toggle() }; return .handled }
        .onKeyPress(.escape) {
            if controls { withAnimation { controls = false } } else { exit() }
            return .handled
        }
    }

    private func exit() { withAnimation(.snappy) { store.fullScreen = false } }

    private func controlButton(_ title: String, _ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon).font(.system(size: 13, weight: .semibold))
                .padding(.horizontal, 16).frame(height: 40)
                .background(Theme.surfaceHigh, in: RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
    }
}
