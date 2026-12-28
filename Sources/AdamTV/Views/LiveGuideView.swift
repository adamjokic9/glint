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
    /// Moves on every half minute, so the now line, progress bars and "live" programme stay right.
    @State private var now = Date()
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
        .onAppear { store.attachViewer(); openPendingMulti() }
        .onChange(of: store.pendingMulti) { _, _ in openPendingMulti() }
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
        .task {
            // The guide moves on with the clock, unless you've moved it to another time.
            var slot = Self.roundedNow()
            now = Date()
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(30))
                now = Date()
                let next = Self.roundedNow()
                if next != slot { if windowStart == slot { windowStart = next }; slot = next }
            }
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
        let counts = store.categoryCounts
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
        let prog = selected ?? store.upcoming(ch?.id).first
        VStack(alignment: .leading, spacing: 7) {
            if let ch {
                HStack(spacing: 10) {
                    RemoteImage(url: ch.logo, maxPixel: 80).frame(width: 40, height: 30)
                    if !ch.num.isEmpty {
                        Text(ch.num).font(.system(size: 12, weight: .bold).monospacedDigit()).foregroundStyle(Theme.textDim)
                            .lineLimit(1).fixedSize()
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
            // In a narrow window the title, date and search give way, never the buttons.
            Text("Live TV Guide").font(.system(size: 24, weight: .heavy)).tracking(-0.5).lineLimit(1)
            Text(Self.day.string(from: windowStart)).foregroundStyle(Theme.textDim).font(.callout)
                .lineLimit(1).layoutPriority(-1)
            SearchField(placeholder: "Search channels", text: $store.search).frame(minWidth: 140, maxWidth: 260)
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
            // Never squeezed: the labels used to break mid-word ("Earli-er") in narrow windows.
            Text(title).font(.system(size: 12, weight: .semibold)).lineLimit(1).fixedSize()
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
                                    .task(id: RowWindow(start: windowStart, span: span, epg: store.epgVersion)) {
                                        await store.loadSchedule(ch, from: windowStart, to: windowStart + span)
                                    }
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
        let playing = ch.id == store.current?.id
        let isCursor = ch.id == cursor
        return HStack(spacing: 0) {
            HStack(spacing: 8) {
                if settings.showNumbers, !ch.num.isEmpty {
                    // One line whatever the length: 5-digit numbers used to wrap onto two lines.
                    Text(ch.num).font(.system(size: 11, weight: .semibold).monospacedDigit())
                        .lineLimit(1).fixedSize()
                        .foregroundStyle(Theme.textDim).frame(minWidth: 40, alignment: .trailing)
                }
                if settings.showLogos { RemoteImage(url: ch.logo, maxPixel: 80).frame(width: 34, height: 24) }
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

            GuideProgrammes(schedule: store.schedule(ch.id), start: windowStart, span: span, now: now,
                            width: width, height: rowHeight, selected: selected) { p, live in
                selected = p
                cursor = ch.id
                if live { activate(ch) }
            }
        }
        .overlay(RoundedRectangle(cornerRadius: 6).stroke(Theme.accent, lineWidth: isCursor && gridFocused && !playing ? 1.5 : 0))
    }

    private func nowLine(ppSec: CGFloat) -> some View {
        let x = CGFloat(now.timeIntervalSince(windowStart)) * ppSec
        return Group {
            if x > 0, x < CGFloat(span) * ppSec {
                Rectangle().fill(Theme.cyan).frame(width: 2).shadow(color: Theme.cyan, radius: 4).offset(x: channelWidth + x)
                    .allowsHitTesting(false)
            }
        }
    }

    // MARK: Multiview

    /// Multiview from Sports: open the games' channels together.
    private func openPendingMulti() {
        guard let list = store.pendingMulti, !list.isEmpty else { return }
        store.pendingMulti = nil
        store.player.stop()
        multi.start(with: list, api: store.api)
        if let first = list.first { store.current = first }
        withAnimation(.snappy) { store.fullScreen = true }
    }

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

/// Reloads a guide row when the window moves or the guide is updated.
private struct RowWindow: Hashable { let start: Date, span: TimeInterval, epg: Int }

/// A channel's programmes in the timeline. Its own view, so a schedule arriving redraws only this row.
private struct GuideProgrammes: View {
    @ObservedObject var schedule: GuideSchedule
    let start: Date
    let span: TimeInterval
    let now: Date
    let width: CGFloat
    let height: CGFloat
    let selected: Programme?
    let onSelect: (Programme, _ live: Bool) -> Void

    var body: some View {
        let end = start + span
        let ppSec = width / span
        let progs = (schedule.programmes ?? []).filter { $0.end > start && $0.start < end }
        ZStack(alignment: .leading) {
            if progs.isEmpty {
                Text(schedule.programmes == nil ? "" : "No information")
                    .font(.caption).foregroundStyle(Theme.textDim).padding(.leading, 10)
            }
            ForEach(progs) { p in
                let s = max(p.start, start), e = min(p.end, end)
                let live = p.start <= now && p.end > now
                Button { onSelect(p, live) } label: {
                    GuideCell(programme: p, live: live, selected: selected == p,
                              width: max(CGFloat(e.timeIntervalSince(s)) * ppSec - 2, 2), height: height - 2)
                        .overlay(alignment: .bottomLeading) {
                            if live && AppSettings.shared.showProgress {
                                GeometryReader { g in
                                    Rectangle().fill(Theme.cyan).frame(width: g.size.width * p.progress, height: 2)
                                }
                                .frame(height: 2)
                            }
                        }
                }
                .buttonStyle(.plain)
                .offset(x: CGFloat(s.timeIntervalSince(start)) * ppSec + 1)
            }
        }
        .frame(width: width, height: height, alignment: .leading)
        .clipped()
    }
}

// MARK: - Full screen

/// One channel filling the screen.
/// ↑/↓ zap, ← last channel, Return or → opens the channel list on the left (↑/↓ browse, ←/→ switch
/// group, Return watch, Esc close). Moving the mouse shows the bottom bar with the round buttons.
/// Space pauses live TV and carries on; J and L skip back and forward, and so do ← → while behind live.
struct LiveFullscreen: View {
    @ObservedObject var store: LiveStore
    var onMultiview: () -> Void
    @Binding var toast: String?
    @EnvironmentObject var library: Library
    @State private var listOpen = false
    @State private var cursor = 0
    @State private var chrome = true
    @State private var hideTask: Task<Void, Never>?
    @State private var hoverButton: String?
    @FocusState private var focused: Bool

    var body: some View {
        let list = store.visible(favorites: library.favorites)
        ZStack {
            Color.black
            VideoSurface(player: store.player)
            Color.clear.contentShape(Rectangle())
                .onTapGesture(count: 2) { exit() }
                .onTapGesture { if listOpen { closeList() } else { poke() } }
            PlayerStatus(player: store.player)
            if listOpen {
                channelList(list).transition(.move(edge: .leading).combined(with: .opacity))
            } else {
                bottomChrome.opacity(chrome ? 1 : 0).allowsHitTesting(chrome).animation(.easeOut(duration: 0.2), value: chrome)
            }
        }
        .environment(\.colorScheme, .dark)
        .foregroundStyle(.white)
        .ignoresSafeArea()
        .onContinuousHover { phase in if case .active = phase { poke() } }
        .onAppear { focused = true; poke() }
        .focusable()
        .focusEffectDisabled()
        .focused($focused)
        .onKeyPress(.upArrow) {
            if listOpen { moveCursor(-1, list) } else { store.step(-1, in: list); poke() }
            return .handled
        }
        .onKeyPress(.downArrow) {
            if listOpen { moveCursor(1, list) } else { store.step(1, in: list); poke() }
            return .handled
        }
        .onKeyPress(.leftArrow) {
            if listOpen { switchGroup(-1) }
            else if store.player.behindLive { skip(-1) }
            else { store.lastChannel(); poke() }
            return .handled
        }
        .onKeyPress(.rightArrow) {
            if listOpen { switchGroup(1) }
            else if store.player.behindLive { skip(1) }
            else { openList(list) }
            return .handled
        }
        .onKeyPress(.space) { pause(); return .handled }
        .onKeyPress("j") { skip(-1); return .handled }
        .onKeyPress("l") { skip(1); return .handled }
        // The preview has no pause button, so nothing stays paused there.
        .onDisappear { if store.player.behindLive && store.player.paused { _ = store.player.pauseLive() } }
        .onKeyPress(.return) {
            if listOpen {
                if list.indices.contains(cursor) { store.play(list[cursor]) }
                closeList()
            } else { openList(list) }
            return .handled
        }
        .onKeyPress(.escape) {
            if listOpen { closeList() } else { exit() }
            return .handled
        }
    }

    // MARK: Channel list (slides in from the left)

    private var groups: [(id: String, name: String)] {
        [(LiveStore.favId, "Favourites"), (LiveStore.allId, "All channels")]
            + store.visibleCategories.filter { !store.isLocked($0) }.map { ($0.id, $0.name) }
    }

    private func channelList(_ list: [Channel]) -> some View {
        let groupName = groups.first { $0.id == store.selectedCategory }?.name ?? "Channels"
        return HStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    Button { switchGroup(-1) } label: { Image(systemName: "chevron.left") }.buttonStyle(.plain)
                    Text("\(groupName.uppercased()) · \(list.count) CHANNELS")
                        .font(.system(size: 11, weight: .heavy)).tracking(1.4).lineLimit(1)
                        .foregroundStyle(.white.opacity(0.65))
                    Button { switchGroup(1) } label: { Image(systemName: "chevron.right") }.buttonStyle(.plain)
                }
                .foregroundStyle(Theme.cyan)
                .padding(.leading, 10)
                ScrollViewReader { proxy in
                    ScrollView(showsIndicators: false) {
                        LazyVStack(spacing: 4) {
                            ForEach(Array(list.enumerated()), id: \.element.id) { i, ch in
                                listRow(ch, selected: i == cursor, playing: ch.id == store.current?.id)
                                    .id(ch.id)
                                    .onTapGesture { cursor = i; store.play(ch) }
                                    .onAppear { store.loadEPG(ch) }
                            }
                        }
                        .padding(.vertical, 6).padding(.horizontal, 4)
                    }
                    .onChange(of: cursor) { _, c in
                        if list.indices.contains(c) { withAnimation(.easeOut(duration: 0.15)) { proxy.scrollTo(list[c].id, anchor: .center) } }
                    }
                    .onAppear { if list.indices.contains(cursor) { proxy.scrollTo(list[cursor].id, anchor: .center) } }
                }
                Text("↑ ↓ Browse   ← → Group   Return Watch   Esc Close")
                    .font(.system(size: 11)).foregroundStyle(.white.opacity(0.45)).padding(.leading, 10)
            }
            .frame(width: 430)
            .padding(.leading, 30).padding(.vertical, 30)
            Spacer(minLength: 0)
        }
        .background(
            LinearGradient(stops: [.init(color: Color(red: 0.02, green: 0.03, blue: 0.09).opacity(0.96), location: 0),
                                   .init(color: Color(red: 0.02, green: 0.03, blue: 0.09).opacity(0.85), location: 0.3),
                                   .init(color: .clear, location: 0.55)],
                           startPoint: .leading, endPoint: .trailing)
            .allowsHitTesting(false)
        )
    }

    private func listRow(_ ch: Channel, selected: Bool, playing: Bool) -> some View {
        let p = store.upcoming(ch.id).first
        return HStack(spacing: 12) {
            RemoteImage(url: ch.logo, maxPixel: 100)
                .padding(4)
                .frame(width: 46, height: 38)
                .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 9))
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text([ch.num, ch.name].filter { !$0.isEmpty && $0 != "0" }.joined(separator: "  "))
                        .font(.system(size: 14, weight: .bold)).lineLimit(1)
                    if library.isFavorite(ch.id) { Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(.yellow) }
                    if let q = store.quality[ch.id] { QualityBadge(stats: q) }
                }
                Text(p?.title ?? " ").font(.system(size: 12)).foregroundStyle(.white.opacity(0.68)).lineLimit(1)
                HStack(spacing: 6) {
                    if playing { LiveBadge() }
                    if let p { Text("\(Fmt.time(p.start)) – \(Fmt.time(p.end))").font(.system(size: 10.5).monospacedDigit()).foregroundStyle(.white.opacity(0.45)) }
                }
                if let p { GradientBar(value: p.progress, height: 3).frame(width: 200) }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 10).padding(.vertical, 8)
        .background {
            if selected {
                RoundedRectangle(cornerRadius: 14).fill(Color(red: 0.05, green: 0.1, blue: 0.24).opacity(0.85))
            }
        }
        .overlay {
            if selected { RoundedRectangle(cornerRadius: 14).stroke(Theme.cyan, lineWidth: 2) }
        }
        .contentShape(Rectangle())
    }

    // MARK: Bottom bar

    private var bottomChrome: some View {
        let ch = store.current
        let epg = store.upcoming(ch?.id)
        let p = epg.first, next = epg.dropFirst().first
        return VStack(spacing: 0) {
            topStatus(ch)
            Spacer()
            VStack(spacing: 14) {
                HStack(alignment: .bottom) {
                    if let ch { nowCard(ch, p, next) }
                    Spacer()
                    controlButtons(ch)
                }
                LiveProgress(player: store.player) { progressRow(p) }
            }
            .padding(.horizontal, 30).padding(.bottom, 26).padding(.top, 60)
            .background(LinearGradient(colors: [.clear, Color(red: 0.02, green: 0.03, blue: 0.08).opacity(0.88)],
                                       startPoint: .top, endPoint: .bottom))
        }
    }

    private func topStatus(_ ch: Channel?) -> some View {
        HStack(spacing: 10) {
            Spacer()
            StatsPill(player: store.player)
            if let ch, let ms = store.probes[ch.id] { PingPill(ms: ms) }
            TimelineView(.everyMinute) { ctx in
                Text(Fmt.time(ctx.date)).font(.system(size: 16, weight: .bold).monospacedDigit())
            }
        }
        .padding(.horizontal, 28).padding(.top, 20)
        .frame(maxWidth: .infinity)
        .background(LinearGradient(colors: [.black.opacity(0.55), .clear], startPoint: .top, endPoint: .bottom))
    }

    private func nowCard(_ ch: Channel, _ p: Programme?, _ next: Programme?) -> some View {
        let name = [ch.num, ch.name].filter { !$0.isEmpty && $0 != "0" }.joined(separator: "  ")
        return HStack(spacing: 12) {
            RemoteImage(url: ch.logo, maxPixel: 100)
                .padding(5).frame(width: 52, height: 42)
                .background(.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 10))
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(name).font(.system(size: 15, weight: .bold))
                    if library.isFavorite(ch.id) { Image(systemName: "star.fill").font(.system(size: 10)).foregroundStyle(.yellow) }
                }
                Text(p?.title ?? "Live").font(.system(size: 13)).foregroundStyle(.white.opacity(0.75)).lineLimit(1)
                HStack(spacing: 6) {
                    LiveOrBehind(player: store.player)
                    if let p { Text("\(Fmt.time(p.start)) – \(Fmt.time(p.end))") }
                    if let next { Text("·  Next: \(next.title)").lineLimit(1) }
                }
                .font(.system(size: 11).monospacedDigit()).foregroundStyle(.white.opacity(0.5))
            }
        }
        .padding(.leading, 12).padding(.trailing, 20).padding(.vertical, 12)
        .frame(minWidth: 380, alignment: .leading)
        .background(Color(red: 0.04, green: 0.06, blue: 0.15).opacity(0.72), in: RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(.white.opacity(0.1)))
    }

    private func controlButtons(_ ch: Channel?) -> some View {
        HStack(spacing: 10) {
            LiveTransport(player: store.player) { behind, paused in
                roundButton("Back \(AppSettings.shared.seekBack)s", "gobackward") { skip(-1) }
                roundButton(paused ? "Play" : "Pause", paused ? "play.fill" : "pause.fill") { pause() }
                if behind {
                    roundButton("Forward \(AppSettings.shared.seekForward)s", "goforward") { skip(1) }
                    roundButton("Go to live", "forward.end.fill") { store.player.goLive(); hoverButton = nil }
                }
            }
            roundButton("Channels", "list.bullet") { openList(store.visible(favorites: library.favorites)) }
            roundButton("Audio", "headphones") { toast = store.player.cycleAudio() }
            roundButton("Subtitles", "captions.bubble") { toast = store.player.cycleSubtitles() }
            roundButton("Multiview", "rectangle.split.2x2") { onMultiview() }
            if let ch {
                let fav = library.isFavorite(ch.id)
                roundButton(fav ? "Unfavourite" : "Favourite", fav ? "star.fill" : "star") { toast = library.toggleFavoriteWithMessage(ch) }
            }
            roundButton("Last channel", "arrow.uturn.backward") { store.lastChannel() }
            roundButton("Exit full screen", "arrow.down.right.and.arrow.up.left") { exit() }
        }
    }

    private func progressRow(_ p: Programme?) -> some View {
        HStack(spacing: 12) {
            Text(p.map { Fmt.time($0.start) } ?? "").font(.system(size: 11.5).monospacedDigit()).foregroundStyle(.white.opacity(0.6))
            GradientBar(value: p?.progress ?? 1, height: 4)
            HStack(spacing: 6) {
                if let p { Text(Fmt.time(p.end)).foregroundStyle(.white.opacity(0.6)) }
                LiveBadge()
            }
            .font(.system(size: 11.5).monospacedDigit())
        }
    }

    private func roundButton(_ title: String, _ icon: String, action: @escaping () -> Void) -> some View {
        Button { action(); poke() } label: {
            Image(systemName: icon).font(.system(size: 15, weight: .semibold))
                .frame(width: 44, height: 44)
                .background(hoverButton == title ? AnyShapeStyle(Theme.gradient) : AnyShapeStyle(Color(red: 0.04, green: 0.06, blue: 0.15).opacity(0.7)),
                            in: Circle())
                .overlay(Circle().stroke(.white.opacity(0.14)))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        // Keyboard focus stays on the player, so Return can never press a button (e.g. Multiview) by accident.
        .focusable(false)
        .help(title)
        .onHover { h in hoverButton = h ? title : (hoverButton == title ? nil : hoverButton) }
        .overlay(alignment: .top) {
            if hoverButton == title {
                Text(title).font(.system(size: 11, weight: .semibold)).fixedSize()
                    .padding(.horizontal, 8).padding(.vertical, 4)
                    .background(.black.opacity(0.6), in: Capsule())
                    .offset(y: -30)
            }
        }
    }

    // MARK: Actions

    private func pause() { if let m = store.player.pauseLive() { toast = m }; poke() }
    private func skip(_ d: Double) {
        let st = AppSettings.shared
        if let m = store.player.skipLive(d < 0 ? -Double(st.seekBack) : Double(st.seekForward)) { toast = m }
        poke()
    }

    private func poke() {
        chrome = true
        hideTask?.cancel()
        hideTask = Task {
            try? await Task.sleep(for: .seconds(3))
            if !Task.isCancelled && hoverButton == nil && !store.player.paused { chrome = false }
        }
    }

    private func openList(_ list: [Channel]) {
        cursor = list.firstIndex { $0.id == store.current?.id } ?? 0
        withAnimation(.snappy(duration: 0.25)) { listOpen = true }
    }

    private func closeList() {
        withAnimation(.snappy(duration: 0.25)) { listOpen = false }
        poke()
    }

    private func moveCursor(_ d: Int, _ list: [Channel]) {
        guard !list.isEmpty else { return }
        cursor = min(max(cursor + d, 0), list.count - 1)
    }

    private func switchGroup(_ d: Int) {
        let g = groups
        guard !g.isEmpty else { return }
        let i = g.firstIndex { $0.id == store.selectedCategory } ?? 0
        store.selectedCategory = g[(i + d + g.count) % g.count].id
        let list = store.visible(favorites: library.favorites)
        cursor = list.firstIndex { $0.id == store.current?.id } ?? 0
    }

    private func exit() { withAnimation(.snappy) { store.fullScreen = false } }
}

/// Spinner while buffering, message when a stream fails.
struct PlayerStatus: View {
    @ObservedObject var player: MPVPlayer
    var body: some View {
        ZStack {
            if player.buffering && player.error == nil {
                ProgressView().controlSize(.large).tint(.white)
            }
            if let err = player.error {
                VStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle").font(.title)
                    Text(err).multilineTextAlignment(.center)
                }
                .foregroundStyle(.white.opacity(0.85)).padding(20)
                .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 14))
            }
        }
        .allowsHitTesting(false)
    }
}

// The parts of full-screen live TV that follow the player closely. Views of their own, so its updates
// (several a second) redraw only these.

/// Pause and skip buttons.
private struct LiveTransport<Content: View>: View {
    @ObservedObject var player: MPVPlayer
    @ViewBuilder let content: (_ behind: Bool, _ paused: Bool) -> Content
    var body: some View { content(player.behindLive, player.paused) }
}

/// The programme's progress; while behind live, how far back there is to go and where the picture is.
private struct LiveProgress<Normal: View>: View {
    @ObservedObject var player: MPVPlayer
    @ViewBuilder let normal: () -> Normal
    @State private var scrubbing: Double?

    var body: some View {
        if player.behindLive, let r = player.rewind {
            HStack(spacing: 12) {
                Text("−" + PlayerOverlay.fmt(r.live - r.start)).foregroundStyle(.white.opacity(0.6))
                SeekBar(position: r.at - r.start, loaded: r.live - r.start, duration: r.live - r.start, scrubbing: $scrubbing) {
                    player.seekLive(to: r.start + $0)
                }
                LiveOrBehind(player: player)
            }
            .font(.system(size: 11.5).monospacedDigit())
        } else { normal() }
    }
}

/// "● LIVE", or how far behind live the picture is.
private struct LiveOrBehind: View {
    @ObservedObject var player: MPVPlayer
    var body: some View {
        if player.behindLive {
            HStack(spacing: 4) {
                if player.paused { Image(systemName: "pause.fill").font(.system(size: 8)) }
                Text((player.paused ? "PAUSED " : "") + "−" + PlayerOverlay.fmt(player.rewind?.behind ?? 0))
                    .font(.system(size: 10, weight: .heavy).monospacedDigit())
            }
            .foregroundStyle(Theme.cyan)
        } else { LiveBadge() }
    }
}

/// "FHD · 1920×1080 · 50 fps · H.264"
struct StatsPill: View {
    @ObservedObject var player: MPVPlayer
    var body: some View {
        if player.stats.hasVideo {
            Text(player.stats.detail).font(.system(size: 12, weight: .medium).monospacedDigit())
                .padding(.horizontal, 12).padding(.vertical, 6)
                .background(.black.opacity(0.45), in: Capsule())
        }
    }
}

/// Small red "● LIVE".
struct LiveBadge: View {
    var body: some View {
        HStack(spacing: 4) {
            Circle().fill(Color(red: 1, green: 0.3, blue: 0.39)).frame(width: 6, height: 6)
            Text("LIVE").font(.system(size: 10, weight: .heavy))
        }
        .foregroundStyle(Color(red: 1, green: 0.3, blue: 0.39))
    }
}
